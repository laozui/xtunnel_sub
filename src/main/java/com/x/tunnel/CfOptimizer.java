package com.x.tunnel;

import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cloudflare 本地动态优选 IP 引擎 (小羊弹性质量评分算法移植版)
 *
 * 核心机制：
 * 1. 纯原生高精度 TCP 握手探针 (System.nanoTime 纳秒单调时钟)
 * 2. 两级漏斗机制：初筛并发淘汰不可达节点 -> 12强入围节点三轮抖动采样
 * 3. 小羊弹性质量综合打分模型：
 *    Score = p50 * (1.0 + 1.5 * CV) + 0.8 * (p95 - p50) + 15.0 * loss_pct
 * 4. 自动选取 Top N 最优 IP（N = 节点并发连接数），持久化写入配置
 * 5. 若 VPN 正在运行，通过 TProxyService ACTION_SWITCH 实现无感平滑热重载 (钥匙不闪断)
 *
 * 候选池来源（v2.10 起）：优先读取 {@link CfIpPool} 的三分区本地 IP 池（WiFi / 卡槽1 / 卡槽2 合并），
 * 本地池为空时退回内置种子库兜底。
 */
public class CfOptimizer {
    private static final String TAG = "CfOptimizer";
    private static final int PROBE_PORT = 443;
    /* 【提速】超时由 1200ms 收紧到 900ms：配合 32 路并发，实测端到端由 25~35 秒降到 5 秒内 */
    private static final int PROBE_TIMEOUT_MS = 900;
    /* 入围精测的最小候选数；实际取 max(该值, 目标并发数 × 3)，保证 Top N 有足够选择余地 */

    /* 【提速】初筛并发度。原实现线程池只有 6 个线程，36 个候选要排 6 轮，
       是耗时的主要来源（且注释写着"非阻塞并发"，实为低并发）。
       提到 32 后 36 个候选 1~2 轮即可铺完，与桌面端保持一致的最佳拐点。 */
    private static final int PROBE_CONCURRENCY = 32;
    /* 入围精测的候选数 */
    private static final int REFINE_TOP_N = 12;
    /* 每个入围 IP 的重复采样次数（保持 3 次：并发下成本极低，
       但丢包率/抖动判定精度远好于 2 次，避免"半丢包 IP"混入 Top5） */
    private static final int REFINE_SAMPLES = 3;

    /* 丢包硬过滤阈值（%）。握手快 ≠ 扛得住持续传输：有的 IP 握手 35ms、
       实跑丢包 33%，进榜就占掉一条并发通道的名额。精测后按真实丢包率剔除；
       只有健康候选填不满名额时才网开一面。 */
    private static final float LOSS_REJECT_PCT = 20.0f;

    /* 内置优质 Cloudflare 跨运营商种子 IP 库 */
    private static final String[] BUILTIN_CF_IPS = {
        "104.16.0.0", "104.17.0.0", "104.18.0.0", "104.19.0.0", "104.20.0.0",
        "104.21.0.0", "104.22.0.0", "104.24.0.0", "104.25.0.0", "104.26.0.0",
        "104.27.0.0", "104.28.0.0", "172.64.0.0", "172.67.0.0", "108.162.192.0",
        "141.101.64.0", "162.158.0.0", "198.41.128.0", "197.234.240.0", "188.114.96.0",
        "108.162.192.42", "172.67.182.112", "104.21.58.12", "104.19.34.8", "104.16.132.22",
        "162.159.192.1", "162.159.193.1", "162.159.195.1", "104.17.209.9", "104.18.21.22",
        "172.64.150.1", "172.64.155.1", "104.26.12.1", "104.27.144.1", "104.22.8.1",
        "104.25.7.1"
    };

    public static final int STATUS_IDLE = 0;
    public static final int STATUS_RUNNING = 1;
    public static final int STATUS_SUCCESS = 2;
    public static final int STATUS_FAILED = 3;

    private static volatile int currentStatus = STATUS_IDLE;
    private static final AtomicBoolean isRunning = new AtomicBoolean(false);
    private static final ExecutorService workerPool = Executors.newFixedThreadPool(PROBE_CONCURRENCY);
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final Handler schedulerHandler = new Handler(Looper.getMainLooper());

    private static Runnable schedulerRunnable = null;
    private static OptimizerCallback activeCallback = null;

    public interface OptimizerCallback {
        void onStatusChanged(int status, String message);
        void onComplete(boolean success, String topIps, String summary);
    }

    public static void setCallback(OptimizerCallback callback) {
        activeCallback = callback;
    }

    public static int getStatus() {
        return currentStatus;
    }

    public static boolean isRunning() {
        return isRunning.get();
    }

    public static boolean isOptimizing() {
        return isRunning.get();
    }

    /**
     * 单次 TCP 握手探测 (单调纳秒时钟)
     */
    public static float probeTcpHandshake(String ip, int port, int timeoutMs) {
        return probeTcpHandshake(ip, port, timeoutMs, null);
    }

    /**
     * 单次 TCP 握手探测，可绑定到指定底层网络。
     *
     * 为什么需要 bindNetwork：VPN 建立后进程默认流量全部进入 tun，
     * 此时直接 new Socket() 探测 104.x 实际走的是「隧道」而非「本地宽带 → Cloudflare」，
     * 测出来的延迟并不能代表本地线路的真实质量，会污染 IP 池。
     * 绑定到 WiFi/蜂窝底层 Network 后，socket 直发本地网卡，测的才是真实路径。
     */
    public static float probeTcpHandshake(String ip, int port, int timeoutMs, Network bindNetwork) {
        long startNano = System.nanoTime();
        Socket socket = null;
        try {
            socket = new Socket();
            socket.setTcpNoDelay(true);
            if (bindNetwork != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    bindNetwork.bindSocket(socket);
                } catch (Throwable ignored) {
                    /* 绑定失败则退回默认路由，不影响主流程 */
                }
            }
            socket.connect(new InetSocketAddress(ip, port), timeoutMs);
            long endNano = System.nanoTime();
            return (endNano - startNano) / 1000000.0f;
        } catch (Throwable t) {
            return -1.0f;
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Throwable ignored) {}
            }
        }
    }

    public static class CandidateItem {
        public String ip;
        public float firstLatency = 9999.0f;
        public boolean firstSuccess = false;

        public float[] samples = new float[3];
        public int successCount = 0;

        public float p50 = 0.0f;
        public float p95 = 0.0f;
        public float mean = 0.0f;
        public float stddev = 0.0f;
        public float cv = 0.0f;
        public float jitter = 0.0f;
        public float lossPct = 100.0f;
        public float elasticScore = 99999.0f;

        public CandidateItem(String ip) {
            this.ip = ip;
        }

        public void computeMetricsAndScore() {
            List<Float> validSamples = new ArrayList<>();
            for (float s : samples) {
                if (s > 0.0f) validSamples.add(s);
            }

            if (validSamples.isEmpty()) {
                this.lossPct = 100.0f;
                this.elasticScore = 99999.0f;
                return;
            }

            this.lossPct = ((3 - validSamples.size()) / 3.0f) * 100.0f;

            Collections.sort(validSamples);
            int n = validSamples.size();
            this.p50 = validSamples.get(n / 2);
            this.p95 = validSamples.get(n - 1);

            float sum = 0.0f;
            for (float v : validSamples) sum += v;
            this.mean = sum / n;

            float varSum = 0.0f;
            for (float v : validSamples) {
                float diff = v - this.mean;
                varSum += diff * diff;
            }
            this.stddev = (float) Math.sqrt(varSum / n);
            this.cv = (this.mean > 0.001f) ? (this.stddev / this.mean) : 0.0f;

            // RFC 3550 Jitter
            float curJitter = 0.0f;
            for (int i = 1; i < n; i++) {
                float diff = Math.abs(validSamples.get(i) - validSamples.get(i - 1));
                curJitter += (diff - curJitter) / 16.0f;
            }
            this.jitter = curJitter;

            // 小羊弹性质量评分公式
            this.elasticScore = this.p50 * (1.0f + 1.5f * this.cv)
                    + 0.8f * (this.p95 - this.p50)
                    + 15.0f * this.lossPct;
        }
    }

    /**
     * 启动本地动态优选
     */
    public static void startOptimize(final Context context, final boolean manual) {
        if (!isRunning.compareAndSet(false, true)) {
            Log.w(TAG, "CfOptimizer 任务已在运行中，跳过重复调用");
            return;
        }

        currentStatus = STATUS_RUNNING;
        notifyStatus(STATUS_RUNNING, manual ? "开始本地测速打分..." : "15分钟自适应巡检中...");

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    doOptimizeWorkflow(context, manual);
                } catch (Throwable t) {
                    Log.e(TAG, "CfOptimizer 运行异常", t);
                    currentStatus = STATUS_FAILED;
                    notifyStatus(STATUS_FAILED, "优选测速发生异常: " + t.getMessage());
                } finally {
                    isRunning.set(false);
                }
            }
        }, "cf-optimizer-worker").start();
    }

    private static void doOptimizeWorkflow(final Context context, boolean manual) {
        final Preferences prefs = new Preferences(context);
        final long tStartMs = System.currentTimeMillis();   /* 全流程计时，便于验证提速效果 */

        // 目标数量 N = 当前节点的并发连接数（1~32，默认 3）
        final int targetN = Math.max(1, Math.min(32, prefs.getWsConn()));
        Log.i(TAG, "目标优选数量 N = " + targetN + "（取自当前节点并发连接数）");

        /* VPN 在线时探测必须绑定底层网络，否则 socket 会落进 tun 隧道，
           测到的是隧道质量而不是本地宽带 → Cloudflare 的真实路径质量。 */
        final Network bindNet = CfIpPool.getUnderlyingNetwork(context);

        // 1. 准备候选池：优先【段池实时优选】
        //    段池每段只测 1 个代表 IP，2~5 秒就能按当前真实网络重排一次，
        //    不存在「IP 池是几小时前的快照」这个问题。识别出的运营商会决定
        //    去日本 NRT / 香港 HKG / 日港双区域里取。
        List<String> pool = new ArrayList<>();
        String slot = CfIpPool.detectSlot(context);
        String[] carrierOut = new String[1];
        int want = Math.max(12, targetN * 4);

        /* ★★ 锁定段模式（老豆 2026-11-22）：该槽手动锁了电信/移动，
           本地池里的 200 个就是刚才穷举锁定的 IP —— 直接置顶作为候选池主力，
           不让段库实时候选把它们挤掉（段库是自动检测产物，锁定模式下不可信）。 */
        boolean locked = LockedCidrPool.shouldLock(prefs, slot);
        final String lockedCarrier = locked ? prefs.getSlotCarrier(slot) : null;
        if (locked) {
            /* ★★ 修复（老豆 2026-11-22 反馈 v2.10.16 bug）：只用【当前槽专属池】。
               旧版用 getMergedPool 把三槽池合并——WiFi 锁电信时，卡槽2 的移动段 IP
               会被塞进候选池，于是枚举出 1778 个（移动段数量）而非电信的 2540。
               锁定模式 = 该槽完全独立，绝不跨槽混合。 */
            String slotCsv = prefs.getCfPool(slot);
            if (slotCsv != null && !slotCsv.isEmpty()) {
                for (String ip : slotCsv.split(",")) {
                    ip = ip.trim();
                    if (!ip.isEmpty() && !pool.contains(ip)) pool.add(ip);
                }
            }
            Log.i(TAG, "候选池来源: ★锁定段本地池(仅 " + slot + ") " + pool.size() + " 个（不跨槽混合）");
            carrierOut[0] = lockedCarrier;
        }

        List<String> picked = CfCidrLib.pickTop(context, slot, want, bindNet, carrierOut);
        /* ★★ 修复：pickTop 内部会把自动检测的运营商写进 carrierOut[0]，
           锁定模式下必须改回手动锁定的值，否则界面「线路」会显示自动检测的"中国移动"。 */
        if (locked) carrierOut[0] = lockedCarrier;
        if (!picked.isEmpty()) {
            // 锁定模式：段库候选只是备用，最多补 20 个置后；非锁定模式照旧全量合并。
            int addLimit = locked ? Math.min(20, picked.size()) : picked.size();
            for (int i = 0; i < addLimit; i++) {
                if (!pool.contains(picked.get(i))) pool.add(picked.get(i));
            }
            try {
                prefs.setWanCarrier(carrierOut[0]);
            } catch (Throwable ignored) { }
            Log.i(TAG, "候选池来源: 段池实时优选（"
                    + CarrierDetect.summary(carrierOut[0]) + "）本轮取 " + addLimit + " 个");
        } else if (locked) {
            // 段库没产出时也把手动锁定运营商写回，保证界面「线路」显示一致
            try { prefs.setWanCarrier(lockedCarrier); } catch (Throwable ignored) { }
        }
        /* ★ 非锁定模式才做「合并」兜底（老豆 2026-11-22 定式）
           旧逻辑：段池只要产出 1~2 个，就直接拿去精测，完全忽略本地那 200 个 IP 表。
           新逻辑：离线池 + 本地 IP 池（已按目标区域兜底补足到 200）一律合并进来。
           ★ 锁定模式跳过这一步——否则会把其他槽的 IP 混进来，破坏"该槽专属段"语义。 */
        final int poolTarget = Math.max(want, 60);
        if (!locked) {
            /* 离线池（历史长期优选留下的最佳 50 个）合并补足 */
            List<String> offline = OfflinePool.load(context);
            int offAdded = 0;
            for (String ip : offline) {
                if (pool.size() >= poolTarget) break;
                if (!pool.contains(ip)) { pool.add(ip); offAdded++; }
            }
            if (offAdded > 0) Log.i(TAG, "候选池合并: 离线兜底池新增 " + offAdded + " 个");
            /* 本地 IP 池（三分区合并，含区域兜底）合并补足 */
            List<String> localPool = CfIpPool.getMergedPool(context, prefs);
            int localAdded = 0;
            for (String ip : localPool) {
                if (pool.size() >= poolTarget) break;
                if (!pool.contains(ip)) { pool.add(ip); localAdded++; }
            }
            if (localAdded > 0) Log.i(TAG, "候选池合并: 本地 IP 池新增 " + localAdded + " 个（目标区域兜底）");
        }
        // 一个都没有（首次安装 / 从未更新过 / 段库未生成）时，退回内置种子库兜底
        if (pool.isEmpty()) {
            for (String ip : BUILTIN_CF_IPS) {
                if (!pool.contains(ip)) pool.add(ip);
            }
            Log.i(TAG, "候选池来源: 内置种子库（本地 IP 池为空，建议先在设置页更新一次 IP 池）共 " + pool.size() + " 个");
        }

        // 2. 第一轮初筛：非阻塞并发快速探测
        Log.i(TAG, "候选池就绪: 共 " + pool.size() + " 个 IP，"
                + PROBE_CONCURRENCY + " 路并发初筛（超时 " + PROBE_TIMEOUT_MS + "ms）...");
        final List<CandidateItem> items = new ArrayList<>();
        for (String ip : pool) items.add(new CandidateItem(ip));

        final CountDownLatch latch1 = new CountDownLatch(items.size());
        for (final CandidateItem item : items) {
            workerPool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        float lat = probeTcpHandshake(item.ip, PROBE_PORT, PROBE_TIMEOUT_MS, bindNet);
                        if (lat > 0.0f) {
                            item.firstLatency = lat;
                            item.firstSuccess = true;
                        } else {
                            item.firstLatency = 9999.0f;
                            item.firstSuccess = false;
                        }
                    } finally {
                        latch1.countDown();
                    }
                }
            });
        }

        try {
            latch1.await(15, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Log.e(TAG, "初筛等待超时", e);
        }

        // 按初筛延迟排序
        Collections.sort(items, new Comparator<CandidateItem>() {
            @Override
            public int compare(CandidateItem a, CandidateItem b) {
                return Float.compare(a.firstLatency, b.firstLatency);
            }
        });

        int validInitial = 0;
        for (CandidateItem it : items) {
            if (it.firstSuccess && it.firstLatency < 600.0f) validInitial++;
        }

        if (validInitial == 0) {
            Log.w(TAG, "当前本地网络下所有候选 IP 均未能握手成功，请检查网络！");
            currentStatus = STATUS_FAILED;
            notifyStatus(STATUS_FAILED, "未测得可用节点，请检查网络");
            notifyComplete(false, "", "所有节点握手超时");
            return;
        }

        // 3. 第二轮精测：【提速】12 路并发，每个入围节点内部串行采样 3 次。
        //    原实现是整个双层循环串行执行（12 节点 × 3 次 = 36 次探测排队跑），
        //    是整个优选流程最慢的一段；改为并发后仅需约 3 次探测的时间。
        int refineCount = Math.min(validInitial, Math.max(REFINE_TOP_N, targetN * 3));
        final List<CandidateItem> topCandidates = new ArrayList<>(items.subList(0, refineCount));
        Log.i(TAG, "初筛完成，入围 " + refineCount + " 个节点，开始 " + REFINE_SAMPLES + " 次并发采样...");

        final CountDownLatch latch2 = new CountDownLatch(refineCount);
        for (final CandidateItem item : topCandidates) {
            workerPool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        item.successCount = 0;
                        for (int s = 0; s < REFINE_SAMPLES; s++) {
                            float lat = probeTcpHandshake(item.ip, PROBE_PORT, PROBE_TIMEOUT_MS, bindNet);
                            item.samples[s] = lat;
                            if (lat > 0.0f) item.successCount++;
                        }
                        item.computeMetricsAndScore();
                    } finally {
                        latch2.countDown();
                    }
                }
            });
        }
        try {
            latch2.await(12, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Log.e(TAG, "精测等待超时", e);
        }

        // 按小羊弹性得分升序排列 (分数越低越优)
        Collections.sort(topCandidates, new Comparator<CandidateItem>() {
            @Override
            public int compare(CandidateItem a, CandidateItem b) {
                return Float.compare(a.elasticScore, b.elasticScore);
            }
        });

        /* 3.5 丢包硬过滤：初筛只看「握手成没成」，握手快不代表扛得住持续传输 ——
           有的 IP 握手 35ms、真跑起来丢包 33%，进榜就占掉一条并发通道的名额。
           判据用精测出来的真实丢包率；只有健康候选 ≥ 目标名额时才敢剔，
           否则宁可要个 30% 丢包的，也比留个空位强。 */
        {
            int healthy = 0;
            for (CandidateItem it : topCandidates) {
                if (it.firstSuccess && it.lossPct < LOSS_REJECT_PCT) healthy++;
            }
            if (healthy >= targetN && healthy < topCandidates.size()) {
                int dropped = 0;
                for (int i = topCandidates.size() - 1; i >= 0; i--) {
                    if (topCandidates.get(i).lossPct >= LOSS_REJECT_PCT) {
                        topCandidates.remove(i);
                        dropped++;
                    }
                }
                Log.i(TAG, "丢包硬过滤：剔除 " + dropped + " 个丢包 ≥" + (int) LOSS_REJECT_PCT
                        + "% 的 IP，保留 " + topCandidates.size() + " 个健康候选");
            } else if (healthy < targetN) {
                Log.i(TAG, "健康候选仅 " + healthy + " 个（不足目标 " + targetN + " 个），本轮不做丢包过滤，避免留空位");
            }
        }

        /* 3.6 把本轮最佳 IP 推进离线兜底池。放在排序之后 —— 即便榜单保持不动，
           最佳 IP 也会被刷新到队尾（LRU：一直好用的 IP 永远不会被淘汰）。 */
        if (!topCandidates.isEmpty()) {
            boolean grew = OfflinePool.push(context, topCandidates.get(0).ip);
            if (grew) {
                Log.i(TAG, "离线兜底池已收录新 IP " + topCandidates.get(0).ip
                        + "（" + OfflinePool.count(context) + "/" + OfflinePool.MAX + "）");
            }
        }

        // 4. 选取 Top N 最优 IP（N = 当前节点并发连接数，由目标并发决定实际需要的 IP 条数）
        int pickCount = Math.min(topCandidates.size(), targetN);
        StringBuilder sbTop = new StringBuilder();
        for (int i = 0; i < pickCount; i++) {
            if (i > 0) sbTop.append(",");
            sbTop.append(topCandidates.get(i).ip);
        }
        final String newTopIps = sbTop.toString();

        // ★ 展示串：带落地 POP 标签（如 172.64.53.1(NRT)），只给界面看。
        //   绝不能写回 prefs.getCfOptTopIps() 或节点 ip —— 那会直接喂给内核当连接地址，
        //   内核会把 "(NRT)" 当域名做 DNS 解析，导致全部通道 no such host。
        StringBuilder sbDisp = new StringBuilder();
        if (pickCount > 0) {
            java.util.List<String> ips = new ArrayList<String>(pickCount);
            for (int i = 0; i < pickCount; i++) ips.add(topCandidates.get(i).ip);
            // ★ 绑定底层网络查落地：VPN 在线时不走隧道，避免黄金 IP 误显示 LAX/无标识
            String[] colos = CfIpPool.colosOf(ips, bindNet);
            for (int i = 0; i < pickCount; i++) {
                if (i > 0) sbDisp.append(",");
                sbDisp.append(ips.get(i));
                String colo = (colos != null && i < colos.length) ? colos[i] : null;
                if (colo != null && !colo.isEmpty()) sbDisp.append("(").append(colo).append(")");
            }
        }
        final String newTopDisplay = sbDisp.toString();

        CandidateItem best = topCandidates.get(0);
        final String summary = String.format(Locale.getDefault(),
                "最低 %.1fms / 抖动 %.1fms (CV: %.2f)", best.p50, best.jitter, best.cv);

        String nowStr = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());

        // 5. 持久化存盘
        boolean ipChanged = !newTopIps.equals(prefs.getCfOptTopIps());
        prefs.setCfOptTopIps(newTopIps);
        prefs.setCfOptTopDisplay(newTopDisplay);   /* 展示串单独存，绝不参与连接 */
        prefs.setCfOptLastTime(nowStr);
        prefs.setCfOptSummary(summary);

        /* ★★ 每槽缓存（老豆 2026-12-05 · 切网秒切的根）：
           本轮优选是绑定【当前底层网络】探测出来的，结果天然属于当前槽。
           存一份到该槽缓存，下次切到这个槽时就能直接用它秒切，不用再等 20 秒。
           ★ 只存纯 IP 串（newTopIps），展示串单独存，绝不混用。 */
        String resultSlot = CfIpPool.detectSlot(context);
        prefs.setSlotTopResult(resultSlot, newTopIps, newTopDisplay, nowStr);
        Log.i(TAG, "★已缓存 [" + resultSlot + "] 槽最优 IP（" + targetN + " 个），供切网秒切使用");

        // 应用到节点
        boolean applyAll = prefs.getCfOptApplyAll();
        if (applyAll) {
            Set<String> allIds = prefs.getProfileIds();
            for (String pid : allIds) {
                prefs.setPrefIp(pid, newTopIps);
            }
            Log.i(TAG, "已将 Top " + targetN + " 优选 IP 同步应用到全部 " + allIds.size() + " 个节点: " + newTopIps);
        } else {
            String currentId = prefs.getCurrentProfileId();
            if (!TextUtils.isEmpty(currentId)) {
                prefs.setPrefIp(currentId, newTopIps);
                Log.i(TAG, "已将 Top " + targetN + " 优选 IP 应用到当前节点 [" + currentId + "]: " + newTopIps);
            }
        }

        // 6. 若 VPN 正在运行，执行毫秒级平滑热生效 (钥匙不闪断)
        if (prefs.getEnable()) {
            if (ipChanged || manual) {
                Log.i(TAG, "正在平滑热重启代理内核，使最优 IP 立即生效...");
                String currentId = prefs.getCurrentProfileId();
                Intent switchIntent = new Intent(context, TProxyService.class);
                switchIntent.setAction(TProxyService.ACTION_SWITCH);
                switchIntent.putExtra(TProxyService.EXTRA_PROFILE_ID, currentId);
                switchIntent.putExtra(TProxyService.EXTRA_PREF_IP, newTopIps);
                context.startService(switchIntent);
            } else {
                Log.i(TAG, "最优 IP 集合保持稳定，维持现有连接不闪断。");
            }
        }

        currentStatus = STATUS_SUCCESS;
        final long elapsedMs = System.currentTimeMillis() - tStartMs;
        Log.i(TAG, String.format(Locale.getDefault(),
                "全流程耗时 %.2f 秒（候选池 %d 个，%d 路并发初筛 + %d 路并发精测）",
                elapsedMs / 1000.0, pool.size(), PROBE_CONCURRENCY, REFINE_TOP_N));
        /* 界面展示用：带上实际耗时，便于直观确认提速效果
           （存盘用的 summary 保持"最低/抖动"原格式不变） */
        final String displaySummary = String.format(Locale.getDefault(),
                "已完成 · 耗时 %.1f 秒 · 最低 %.1fms", elapsedMs / 1000.0, best.p50);
        notifyStatus(STATUS_SUCCESS, displaySummary);
        notifyComplete(true, newTopIps, displaySummary);
    }

    private static void notifyStatus(final int status, final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (activeCallback != null) {
                    activeCallback.onStatusChanged(status, message);
                }
            }
        });
    }

    private static void notifyComplete(final boolean success, final String topIps, final String summary) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (activeCallback != null) {
                    activeCallback.onComplete(success, topIps, summary);
                }
            }
        });
    }

    private static ConnectivityManager.NetworkCallback networkCallback = null;
    private static String lastNetworkType = "";
    private static long lastTriggerTime = 0;

    /* ==================== 周期性重新优选（防 IP 老化） ====================
     *
     * 为什么需要它：
     *   原来只有三个入口会跑优选 —— 启动预热、切网、手动点。只要你不切网、
     *   不重开 App，它可以一整天一次都不重新选。而选出来的那 N 个 IP 是会老的：
     *   CF 边缘调度会变、你从城西走到城东基站换了、拥堵时段也变了。
     *   通道层的降权只能在「已有这几个 IP」之间避让，如果这几个 IP 本身集体变差，
     *   它换无可换 —— 只能在不都不好的通道之间轮着用，表现就是"能连但慢"，
     *   而且很难判断原因，容易被当成"今天网络不好"。
     *
     * 这里补的就是那个缺失的触发器：按用户选的周期，在后台安静地重选一次。
     * 优选完若 Top N 变了，现有的 ACTION_SWITCH 平滑热重启逻辑会自动生效（不闪断）；
     * 若没变，代码里本来就有"最优 IP 集合保持稳定，维持现有连接不闪断"的分支，
     * 所以白跑一轮也不会有副作用。
     *
     * 为什么用「自排下一次」而不是固定间隔 postDelayed：
     *   优选本身耗时不固定（几秒到几十秒），用固定节拍会有漂移累积；
     *   每次跑完再排下一次，节拍永远按"上一次结束"算，长跑更稳。
     */

    /** 周期重选任务句柄。null 表示当前没有排程（自适应/仅手动模式下就是 null）。 */
    private static Runnable periodicRunnable = null;

    /** 周期重选允许的最小间隔，防呆用（用户乱传 0 或负数不至于把电耗光）。 */
    private static final long PERIODIC_MIN_INTERVAL_MS = 10 * 60 * 1000;

    /* ---------- 周期模式的哨兵值（Preferences.CF_OPT_INTERVAL 的取值约定） ----------
     *
     * 这个字段在 v2.10 之前就存在：界面上有下拉框、值也存进配置了，
     * 但**后端从来没有读过它来调度** —— 一个只做了一半的功能，选了不生效。
     * 这里把语义补全，让它变成真功能：
     *
     *   INTERVAL_AUTO   = -1  → 自适应模式（推荐）：只靠启动 + 切网触发，不排固定周期
     *   INTERVAL_MANUAL = -2  → 仅手动触发：连启动预热都不跑
     *   正数（30/60/120/360 分钟）→ 每 N 分钟后台巡检一次
     *
     * 这样既保留老值（正数）的含义，又能表达两个非周期模式。
     */
    public static final int INTERVAL_AUTO = -1;
    public static final int INTERVAL_MANUAL_ONLY = -2;

    /**
     * 排下一次周期重选。
     *
     * @param delayMs 距下一次执行的毫秒数
     */
    private static void scheduleNextPeriodic(final Context context, long delayMs) {
        if (periodicRunnable != null) {
            schedulerHandler.removeCallbacks(periodicRunnable);
            periodicRunnable = null;
        }
        if (delayMs < PERIODIC_MIN_INTERVAL_MS) {
            delayMs = PERIODIC_MIN_INTERVAL_MS;
        }
        periodicRunnable = () -> {
            periodicRunnable = null;
            try {
                Preferences p = new Preferences(context);
                /* 用户中途关掉优选、或改成自适应/仅手动，就不再重排。 */
                if (!p.getCfOptEnabled()) {
                    return;
                }
                /* 只在"要固定周期巡检"的模式下才真的跑。
                   注意 getCfOptInterval() 返回的是分钟数，<0 是我们约定的
                   "自适应/仅手动"哨兵值（见 Preferences 注释）。 */
                long intervalMs = currentPeriodicIntervalMs(p);
                if (intervalMs <= 0) {
                    return;
                }
                /* 正在优选就跳过这一拍，等下一拍 —— 绝不叠加两个优选任务并发跑。 */
                if (!isRunning.get()) {
                    Log.i(TAG, "周期巡检到点，后台重新优选一次（对抗 IP 老化）");
                    startOptimize(context, false);
                } else {
                    Log.i(TAG, "周期巡检到点，但优选正在进行中，跳过本拍");
                }
                /* 不管这拍跑没跑，都把下一拍排上，保持节拍。 */
                scheduleNextPeriodic(context, intervalMs);
            } catch (Throwable t) {
                Log.w(TAG, "周期巡检异常: " + t.getMessage());
                /* 出错也别让链条断掉 —— 否则一次异常就永久失去自愈能力。 */
                scheduleNextPeriodic(context, PERIODIC_MIN_INTERVAL_MS);
            }
        };
        schedulerHandler.postDelayed(periodicRunnable, delayMs);
    }

    /**
     * 把用户选的周期换算成毫秒；返回 0 表示「不需要固定周期巡检」。
     *
     * 取值约定（与 Settings 下拉框的语义对齐）：
     *   -1 / 0 → 自适应模式：只靠启动 + 切网触发，不排固定周期
     *   -2     → 仅手动触发：连启动预热都不该跑（由调用方判断）
     *   >0     → 每 N 分钟巡检一次
     */
    private static long currentPeriodicIntervalMs(Preferences p) {
        int minutes = p.getCfOptInterval();
        if (minutes <= 0) {
            return 0;
        }
        return (long) minutes * 60 * 1000;
    }

    /**
     * 启动自适应网络事件感知优化器
     * - 规则：
     *   1. 启动时执行一次预热优选 (免外部依赖，纯本地高质种子池)
     *   2. 监听系统网络变化 (WiFi <-> 5G/4G 切换时防抖触发)
     *   3. 若用户选了固定周期，则按周期后台静默巡检一次（对抗 IP 老化）
     */
    public static synchronized void startScheduler(final Context context) {
        stopScheduler();

        final Context appContext = context.getApplicationContext();
        Preferences prefs = new Preferences(appContext);
        if (!prefs.getCfOptEnabled()) return;

        /* 「仅手动触发」模式下不该有启动预热，也不排周期。
           约定：getCfOptInterval() < 0 表示非固定周期模式（详见 Preferences）。 */
        final int intervalMin = prefs.getCfOptInterval();
        final boolean manualOnly = (intervalMin == INTERVAL_MANUAL_ONLY);

        // 1. 启动时延迟 2 秒预热优选一次
        if (!manualOnly) {
            schedulerHandler.postDelayed(() -> {
                Preferences p = new Preferences(appContext);
                if (p.getCfOptEnabled()) {
                    Log.i(TAG, "CfOptimizer: 启动预热优选触发...");
                    startOptimize(appContext, false);
                }
            }, 2000);
        }

        // 1.5 延迟 8 秒检查段池是否已生成。段池只在**首次**自动生成一次，
        //     之后不再自动更新（只手动更新）—— 建完库顺手补跑一轮优选，把新扫到的优质 IP 用起来。
        //     「仅手动」模式下不做这件事：那个模式承诺了不自动干活。
        if (!manualOnly) {
            schedulerHandler.postDelayed(() -> {
                Preferences p = new Preferences(appContext);
                if (!p.getCfOptEnabled()) return;
                if (p.getCfOptInterval() == INTERVAL_MANUAL_ONLY) return;
                CfIpPool.maybeInitialUpdate(appContext, (success, slot, poolSize, message) -> {
                    Log.i(TAG, "段池首次建库结果: " + message);
                    if (success) {
                        Preferences p2 = new Preferences(appContext);
                        if (p2.getCfOptEnabled()) {
                            startOptimize(appContext, false);
                        }
                    }
                });
            }, 8000);
        }

        // 2. 注册系统网络变更感知 (WiFi <-> 5G 切换监听)
        registerNetworkWatcher(appContext);

        /* 3. 若选了固定周期，排上第一拍。
              第一拍不用等满整个周期 —— 启动预热刚刚跑过一轮，等于"已经跑过一次"，
              所以直接从"一个完整周期后"开始排；这样表现为「每 N 分钟一次」而不是
              「启动后 N 分钟又一次」的叠加。
              自适应模式下 currentPeriodicIntervalMs 返回 0，这里什么都不会排。 */
        long intervalMs = currentPeriodicIntervalMs(prefs);
        if (!manualOnly && intervalMs > 0) {
            scheduleNextPeriodic(appContext, intervalMs);
            Log.i(TAG, "CfOptimizer: 已开启周期巡检（每 " + (intervalMs / 60000)
                    + " 分钟重新优选一次，对抗 IP 老化）");
        } else {
            Log.i(TAG, "CfOptimizer: 自适应事件驱动优化器已激活 (启动 + 切网触发，稳定期间静默)");
        }
    }

    private static synchronized void registerNetworkWatcher(final Context context) {
        try {
            /* 幂等保护：startScheduler 现在会被 MainActivity 和 TProxyService 各调一次，
               而每次调用都会 new 一个 callback 覆盖掉旧引用 —— 旧的回调就再也反注册不掉了，
               系统里会一直挂着若干个僵尸监听。已经注册过就直接返回。 */
            if (networkCallback != null) {
                Log.i(TAG, "网络变更监听已存在，跳过重复注册");
                return;
            }
            final ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;

            networkCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                    handleNetworkChange(context, capabilities);
                }

                @Override
                public void onAvailable(Network network) {
                    if (cm != null) {
                        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                        handleNetworkChange(context, caps);
                    }
                }

                @Override
                public void onLost(Network network) {
                    /* ★ v2.10.19：补上 onLost。
                       以前只有 onAvailable / onCapabilitiesChanged，遇到「先断后连」
                       的切网（飞行模式、电梯出信号、双卡重注册）时，VPN 在线会让
                       onAvailable 不来或来得很晚，优选感知就整个漏掉。 */
                    handleNetworkChange(context, null);
                }
            };

            NetworkRequest request = new NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build();
            cm.registerNetworkCallback(request, networkCallback);
        } catch (Throwable t) {
            Log.w(TAG, "注册网络监听失败: " + t.getMessage());
        }
    }

    private static void handleNetworkChange(final Context context, NetworkCapabilities caps) {
        /* 变更指纹 = 网络分区（wifi / 卡槽1 / 卡槽2）。
           VPN 在线时回调给出的 caps 只带 TRANSPORT_VPN，据此判不出线路，
           因此统一交给 CfIpPool.detectSlot 回溯真实底层承载网络。 */
        String slot = CfIpPool.detectSlot(context);
        String curType = CfIpPool.SLOT_WIFI.equals(slot) ? "WIFI" : "CELLULAR";
        String curKey = curType + ":" + slot;

        boolean typeChanged = !curKey.equals(lastNetworkType) && !lastNetworkType.isEmpty();
        lastNetworkType = curKey;

        long now = System.currentTimeMillis();
        // 防抖保护：5 秒内不重复触发
        if (typeChanged && (now - lastTriggerTime > 5000)) {
            lastTriggerTime = now;
            Log.i(TAG, "感知到网络环境变更 -> " + curKey + "，延迟 2.5 秒自适应优选...");
            schedulerHandler.postDelayed(() -> {
                Preferences p = new Preferences(context);
                if (p.getCfOptEnabled()) {
                    /* 「仅手动触发」模式下，切网也不该偷偷跑优选 —— 用户明确说了要自己控制。
                       否则省电省流的选项就形同虚设。 */
                    if (p.getCfOptInterval() == INTERVAL_MANUAL_ONLY) {
                        Log.i(TAG, "网络已变更，但当前为「仅手动触发」模式，跳过自动优选");
                        return;
                    }
                    /* 换到新分区（比如 WiFi 切到移动卡）时，该分区可能还没有段库 ——
                       有就正常优选；没有才自动建一次库（之后只手动更新）。 */
                    CfIpPool.maybeInitialUpdate(context, (success, s, size, message) -> {
                        Preferences p2 = new Preferences(context);
                        if (success && p2.getCfOptEnabled()) {
                            startOptimize(context, false);
                        }
                    });
                    startOptimize(context, false);

                    /* 切网等于刚刚优选过一轮，所以周期节拍要从现在重新算。
                       否则会出现"切网优选完刚 10 秒，周期又到点"—— 白跑一轮白耗流量。
                       自适应模式下这里不排任何东西（intervalMs 为 0）。 */
                    long intervalMs = currentPeriodicIntervalMs(p);
                    if (intervalMs > 0) {
                        scheduleNextPeriodic(context, intervalMs);
                    }
                }
            }, 2500);
        }
    }

    /**
     * 停止调度器与反注册网络监听
     */
    public static synchronized void stopScheduler(final Context context) {
        if (context != null && networkCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.unregisterNetworkCallback(networkCallback);
                }
            } catch (Throwable ignored) {}
            networkCallback = null;
        }
        stopScheduler();
    }

    public static synchronized void stopScheduler() {
        if (periodicRunnable != null) {
            schedulerHandler.removeCallbacks(periodicRunnable);
            periodicRunnable = null;
        }
        if (schedulerRunnable != null) {
            schedulerHandler.removeCallbacks(schedulerRunnable);
            schedulerRunnable = null;
        }
        schedulerHandler.removeCallbacksAndMessages(null);
    }
}
