package com.x.tunnel;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.HapticFeedbackConstants;
import android.view.MenuItem;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {
    private Preferences prefs;
    private ProfileAdapter adapter;

    /* ★ v2.10.19：底部四栏导航与页面容器（原顶部 2 个 TabLayout 已退休） */
    private static final int TAB_CONNECT = 0;
    private static final int TAB_CONFIG = 1;
    private static final int TAB_OPTIMIZE = 2;
    private static final int TAB_SETTINGS = 3;
    private int currentTab = TAB_CONNECT;
    private View[] tabPages;
    private View[] navItems;
    private View[] navWraps;
    private ImageView[] navIcons;
    private TextView[] navLabels;

    /* 连接页仪表盘：所有数值都来自真实数据源，没有占位假数字 */
    private static final String DASH_SP = "pat_dashboard";
    private static final String K_TOTAL_TX = "total_tx";
    private static final String K_TOTAL_RX = "total_rx";
    private static final String K_LAST_TX = "last_tx";
    private static final String K_LAST_RX = "last_rx";
    private static final String K_SINCE = "since";
    private static final String K_SESSION_TX = "session_tx";
    private static final String K_SESSION_RX = "session_rx";
    private static final String K_SOURCE_VER = "source_ver";
    private static final int SOURCE_VER = 2;   /* 2 = Android TrafficStats 系统计数 */
    private View statusDot;
    private TextView textDashNodeCount;
    private TextView textDashPoolInfo;
    private TextView textDashLatency;
    private TextView textDashNodes;
    private TextView textDashUpload;
    private TextView textDashDownload;
    private TextView textTotalUpload;
    private TextView textTotalDownload;
    private TextView textDashFooter;
    private View layoutTrafficCard;
    private TextView textDashUploadUnit;
    private TextView textDashDownloadUnit;
    private TextView textDashLive;
    private TextView textDashDiag;
    private long lastSampleMs = 0L;
    private long prevTx = 0L;
    private long prevRx = 0L;
    private final Handler dashHandler = new Handler(Looper.getMainLooper());
    private boolean dashTicking = false;
    private final Runnable dashTick = new Runnable() {
        @Override
        public void run() {
            if (!dashTicking) return;
            /* 始终采样累计流量（切到别的栏目也不漏算），UI 只在连接页刷新 */
            refreshDashboard();
            dashHandler.postDelayed(this, 1000);
        }
    };

    // 节点页控件
    private TextView textStatusValue;
    private TextView textActiveProfile;
    private TextView textModeValue;
    private TextView textProfileCount;
    private MaterialSwitch switchGlobal;
    private MaterialButton buttonManageApps;
    private MaterialButton buttonNewProfile;
    private MaterialButton buttonEditCurrent;
    private MaterialButton buttonControl;
    private MaterialButton buttonTestAll;
    private boolean isTestingAll = false;
    private TextInputEditText inputSearchProfile;
    private String currentSearchQuery = "";

    // 订阅页控件
    private TextInputEditText inputSubUrl;
    private MaterialButton buttonPasteSubUrl;
    private AutoCompleteTextView dropdownSyncInterval;
    private TextView textLastSyncTime;
    private TextView textSubTotalNodes;
    private MaterialButton buttonSyncSub;
    private MaterialButton buttonClearSubNodes;
    private boolean isSyncing = false;

    // 订阅并发连接数控件
    private TextInputEditText inputGlobalConn;
    private MaterialButton buttonConnMinus;
    private MaterialButton buttonConnPlus;
    private MaterialButton buttonApplyConn;

    // 动态优选 IP (小羊算法) 控件
    private MaterialSwitch switchCfOptEnable;
    private AutoCompleteTextView dropdownCfOptInterval;
    private AutoCompleteTextView dropdownCfOptScope;
    private TextView textCfOptStatus;
    private TextView textCfOptLastTime;
    private TextView textCfOptTopIps;
    private TextView textCfOptSummary;
    private MaterialButton buttonRunCfOpt;

    // 本地可用 IP 池（三网络分区）控件
    private TextView textCfPoolNetwork;
    private TextView textCfPoolWifi;
    private TextView textCfPoolSim1;
    private TextView textCfPoolSim2;
    private MaterialButton buttonUpdateCfPool;
    // 每槽运营商锁定（老豆 2026-11-22）
    private Spinner spinnerCarrierWifi;
    private Spinner spinnerCarrierSim1;
    private Spinner spinnerCarrierSim2;
    // 每槽手动入口地域（老豆 2026-12-01）：手动优先、自动兜底
    private Spinner spinnerRegionWifi;
    private Spinner spinnerRegionSim1;
    private Spinner spinnerRegionSim2;
    private Button buttonResetSlotLock;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        final Thread.UncaughtExceptionHandler defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                java.io.File f = new java.io.File(getFilesDir(), "crash.log");
                java.io.FileWriter w = new java.io.FileWriter(f, false);
                java.io.PrintWriter pw = new java.io.PrintWriter(w);
                e.printStackTrace(pw);
                pw.flush();
                pw.close();
            } catch (Throwable ignored) {}
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(t, e);
            }
        });

        setContentView(R.layout.main);

        prefs = new Preferences(this);

        // ★ v2.10.19：绑定四栏页面容器与底部导航
        tabPages = new View[]{
                findViewById(R.id.layout_tab_connect),
                findViewById(R.id.layout_tab_config),
                findViewById(R.id.layout_tab_optimize),
                findViewById(R.id.layout_tab_settings)
        };
        navItems = new View[]{
                findViewById(R.id.nav_connect), findViewById(R.id.nav_config),
                findViewById(R.id.nav_optimize), findViewById(R.id.nav_settings)
        };
        navWraps = new View[]{
                findViewById(R.id.nav_wrap_connect), findViewById(R.id.nav_wrap_config),
                findViewById(R.id.nav_wrap_optimize), findViewById(R.id.nav_wrap_settings)
        };
        navIcons = new ImageView[]{
                findViewById(R.id.nav_icon_connect), findViewById(R.id.nav_icon_config),
                findViewById(R.id.nav_icon_optimize), findViewById(R.id.nav_icon_settings)
        };
        navLabels = new TextView[]{
                findViewById(R.id.nav_label_connect), findViewById(R.id.nav_label_config),
                findViewById(R.id.nav_label_optimize), findViewById(R.id.nav_label_settings)
        };

        // 连接页仪表盘控件
        statusDot = findViewById(R.id.status_dot);
        textDashNodeCount = findViewById(R.id.text_dash_node_count);
        textDashPoolInfo = findViewById(R.id.text_dash_pool_info);
        textDashLatency = findViewById(R.id.text_dash_latency);
        textDashNodes = findViewById(R.id.text_dash_nodes);
        textDashUpload = findViewById(R.id.text_dash_upload);
        textDashDownload = findViewById(R.id.text_dash_download);
        textTotalUpload = findViewById(R.id.text_total_upload);
        textTotalDownload = findViewById(R.id.text_total_download);
        textDashFooter = findViewById(R.id.text_dash_footer);
        textDashUploadUnit = findViewById(R.id.text_dash_upload_unit);
        textDashDownloadUnit = findViewById(R.id.text_dash_download_unit);
        textDashLive = findViewById(R.id.text_dash_live);
        textDashDiag = findViewById(R.id.text_dash_diag);
        layoutTrafficCard = findViewById(R.id.layout_traffic_card);

        // 绑定节点页控件
        textStatusValue = findViewById(R.id.text_status_value);
        textActiveProfile = findViewById(R.id.text_active_profile);
        textModeValue = findViewById(R.id.text_mode_value);
        textProfileCount = findViewById(R.id.text_profile_count);
        switchGlobal = findViewById(R.id.switch_global);
        buttonManageApps = findViewById(R.id.button_manage_apps);
        buttonNewProfile = findViewById(R.id.button_new_profile);
        buttonEditCurrent = findViewById(R.id.button_edit_current);
        buttonControl = findViewById(R.id.button_control);
        buttonTestAll = findViewById(R.id.button_test_all);
        buttonTestAll.setOnClickListener(v -> testAllProfiles());
        inputSearchProfile = findViewById(R.id.input_search_profile);

        // 绑定订阅页控件
        inputSubUrl = findViewById(R.id.input_sub_url);
        buttonPasteSubUrl = findViewById(R.id.button_paste_sub_url);
        dropdownSyncInterval = findViewById(R.id.dropdown_sync_interval);
        textLastSyncTime = findViewById(R.id.text_last_sync_time);
        textSubTotalNodes = findViewById(R.id.text_sub_total_nodes);
        buttonSyncSub = findViewById(R.id.button_sync_sub);
        buttonClearSubNodes = findViewById(R.id.button_clear_sub_nodes);

        inputGlobalConn = findViewById(R.id.input_global_conn);
        buttonConnMinus = findViewById(R.id.button_conn_minus);
        buttonConnPlus = findViewById(R.id.button_conn_plus);
        buttonApplyConn = findViewById(R.id.button_apply_conn);

        // 绑定动态优选 IP 控件
        switchCfOptEnable = findViewById(R.id.switch_cf_opt_enable);
        dropdownCfOptInterval = findViewById(R.id.dropdown_cf_opt_interval);
        dropdownCfOptScope = findViewById(R.id.dropdown_cf_opt_scope);
        textCfOptStatus = findViewById(R.id.text_cf_opt_status);
        textCfOptLastTime = findViewById(R.id.text_cf_opt_last_time);
        textCfOptTopIps = findViewById(R.id.text_cf_opt_top_ips);
        textCfOptSummary = findViewById(R.id.text_cf_opt_summary);
        buttonRunCfOpt = findViewById(R.id.button_run_cf_opt);

        // 绑定本地可用 IP 池控件
        textCfPoolNetwork = findViewById(R.id.text_cf_pool_network);
        textCfPoolWifi = findViewById(R.id.text_cf_pool_wifi);
        textCfPoolSim1 = findViewById(R.id.text_cf_pool_sim1);
        textCfPoolSim2 = findViewById(R.id.text_cf_pool_sim2);
        buttonUpdateCfPool = findViewById(R.id.button_update_cf_pool);
        spinnerCarrierWifi = findViewById(R.id.spinner_carrier_wifi);
        spinnerCarrierSim1 = findViewById(R.id.spinner_carrier_sim1);
        spinnerCarrierSim2 = findViewById(R.id.spinner_carrier_sim2);
        spinnerRegionWifi = findViewById(R.id.spinner_region_wifi);
        spinnerRegionSim1 = findViewById(R.id.spinner_region_sim1);
        spinnerRegionSim2 = findViewById(R.id.spinner_region_sim2);
        buttonResetSlotLock = findViewById(R.id.button_reset_slot_lock);

        setupBottomNav();
        setupDashboardUi();
        setupSubscriptionUi();
        setupCfPoolUi();
        setupCfOptimizerUi();
        setupSearchUi();

        // 延迟请求读取电话状态（仅用于识别卡槽 1 / 卡槽 2，拒绝也不影响功能）
        new Handler(Looper.getMainLooper()).postDelayed(this::requestPhoneStatePermissionIfNeeded, 1500);

        // 独立原生 RecyclerView 列表配置
        RecyclerView recyclerProfiles = findViewById(R.id.recycler_profiles);
        recyclerProfiles.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ProfileAdapter();
        recyclerProfiles.setAdapter(adapter);

        // 节点长按拖拽排序与持久化
        ItemTouchHelper itemTouchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP | ItemTouchHelper.DOWN, 0) {
            private int dragFrom = -1;
            private int dragTo = -1;

            @Override
            public boolean isLongPressDragEnabled() {
                // 如果当前处于搜索过滤状态，禁用长按拖拽，避免局部过滤破坏全局排序
                return currentSearchQuery == null || currentSearchQuery.isEmpty();
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder, @NonNull RecyclerView.ViewHolder target) {
                int fromPos = viewHolder.getAdapterPosition();
                int toPos = target.getAdapterPosition();
                if (fromPos < 0 || toPos < 0 || fromPos == toPos) {
                    return false;
                }
                if (dragFrom == -1) {
                    dragFrom = fromPos;
                }
                dragTo = toPos;
                adapter.onItemMove(fromPos, toPos);
                return true;
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
                // 不启用滑动删除，防误触
            }

            @Override
            public void onSelectedChanged(RecyclerView.ViewHolder viewHolder, int actionState) {
                super.onSelectedChanged(viewHolder, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    viewHolder.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    viewHolder.itemView.animate().scaleX(1.02f).scaleY(1.02f).setDuration(150).start();
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                viewHolder.itemView.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start();

                // 拖拽完成松手，持久化新的自定义节点排序
                if (dragFrom != -1 && dragTo != -1 && dragFrom != dragTo) {
                    List<String> newOrder = adapter.getProfileIdsOrder();
                    prefs.setProfileOrder(newOrder);
                }
                dragFrom = -1;
                dragTo = -1;
            }
        });
        itemTouchHelper.attachToRecyclerView(recyclerProfiles);

        switchGlobal.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isPressed()) {
                return;
            }
            if (prefs.getEnable()) {
                syncGlobalSwitch();
                Toast.makeText(this, R.string.toast_profile_running_locked, Toast.LENGTH_SHORT).show();
                return;
            }
            prefs.setGlobal(isChecked);
            updateModeUi();
        });

        buttonManageApps.setOnClickListener(v -> startActivity(new Intent(this, AppListActivity.class)));
        buttonNewProfile.setOnClickListener(v -> openProfileEditor(null));
        buttonEditCurrent.setOnClickListener(v -> openProfileEditor(prefs.getCurrentProfileId()));
        buttonControl.setOnClickListener(v -> toggleConnection());
        buttonControl.setOnLongClickListener(v -> {
            try {
                // 读取 Go 侧写入的诊断文件
                java.io.File f = new java.io.File(getFilesDir(), "xtunnel_status.log");
                String status = "(暂无诊断数据，请先开启连接等待数秒)";
                if (f.exists()) {
                    java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) { sb.append(line).append("\n"); }
                    r.close();
                    if (sb.length() > 0) status = sb.toString();
                }

                // 检查是否有崩溃日志
                java.io.File crashF = new java.io.File(getFilesDir(), "crash.log");
                if (crashF.exists()) {
                    java.io.BufferedReader cr = new java.io.BufferedReader(new java.io.FileReader(crashF));
                    StringBuilder csb = new StringBuilder();
                    String cline;
                    while ((cline = cr.readLine()) != null) { csb.append(cline).append("\n"); }
                    cr.close();
                    if (csb.length() > 0) {
                        status = "===== 最近崩溃记录 =====\n" + csb.toString() + "\n=====================\n" + status;
                    }
                }

                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("隧道诊断")
                        .setMessage(status)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            } catch (Throwable t) {
                Toast.makeText(MainActivity.this, "诊断暂不可用: " + t.getMessage(), Toast.LENGTH_SHORT).show();
            }
            return true;
        });

        updateUi();

        Intent intent = VpnService.prepare(this);
        if (intent != null) {
            startActivityForResult(intent, 0);
        } else {
            onActivityResult(0, RESULT_OK, null);
        }
    }

    /* ==================== 底部四栏导航（v2.10.19） ==================== */
    private void setupBottomNav() {
        for (int i = 0; i < navItems.length; i++) {
            final int idx = i;
            navItems[i].setOnClickListener(v -> switchTab(idx));
        }
        switchTab(TAB_CONNECT);
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabPages.length; i++) {
            tabPages[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
        }
        int accent = ContextCompat.getColor(this, R.color.xt_accent);
        int inactive = ContextCompat.getColor(this, R.color.xt_nav_inactive);
        for (int i = 0; i < navItems.length; i++) {
            boolean on = (i == idx);
            navWraps[i].setBackgroundResource(on ? R.drawable.nav_selected_bg : 0);
            navIcons[i].setColorFilter(on ? accent : inactive, PorterDuff.Mode.SRC_IN);
            navLabels[i].setTextColor(on ? accent : inactive);
        }
        if (idx == TAB_CONFIG) updateProfileList();
        if (idx == TAB_OPTIMIZE) updateCfPoolUi();
        if (idx == TAB_SETTINGS) updateSubscriptionUi();
        if (idx == TAB_CONNECT) refreshDashboard();
    }

    /* ==================== 连接页仪表盘 ====================
       真实数据源：TProxyService.nativeStats() -> [tx包, tx字节, rx包, rx字节]、
       Preferences 节点延迟/节点数、CfIpPool.poolSize、TunnelWatchdog.getTotalHeals。
       原生层重启后计数会归零，所以累计值按「增量」持久化累加，不虚增也不漏太多。 */
    private android.content.SharedPreferences dashSp() {
        return getSharedPreferences(DASH_SP, MODE_PRIVATE);
    }

    private void setupDashboardUi() {
        android.content.SharedPreferences sp = dashSp();
        /* 数据源从「原生 TUN 统计」换成「Android 系统计数」时，必须把旧的
           last/total 清零，否则第一次采样会把系统计数自开机以来的总量
           当成新增流量，累计卡片瞬间虚增几百 MB。设备重启后计数变小也
           走同一套逻辑自动重建基线。 */
        long[] s0 = readSystemTraffic();
        long bTx = s0[0] >= 0 ? s0[0] : (s0[2] >= 0 ? s0[2] : 0L);
        long bRx = s0[1] >= 0 ? s0[1] : (s0[3] >= 0 ? s0[3] : 0L);
        if (sp.getInt(K_SOURCE_VER, 0) != SOURCE_VER || sp.getLong(K_SINCE, 0L) == 0L) {
            sp.edit().putInt(K_SOURCE_VER, SOURCE_VER)
                    .putLong(K_TOTAL_TX, 0L).putLong(K_TOTAL_RX, 0L)
                    .putLong(K_LAST_TX, -1L).putLong(K_LAST_RX, -1L)
                    .putLong(K_SESSION_TX, bTx).putLong(K_SESSION_RX, bRx)
                    .putLong(K_SINCE, System.currentTimeMillis()).apply();
        }
        layoutTrafficCard.setOnLongClickListener(v -> {
            long[] cur = readSystemTraffic();
            long cTx = cur[0] >= 0 ? cur[0] : (cur[2] >= 0 ? cur[2] : 0L);
            long cRx = cur[1] >= 0 ? cur[1] : (cur[3] >= 0 ? cur[3] : 0L);
            /* 清零必须同步重置 last 与会话基线，否则下一秒会把清零前的增量又加回来 */
            dashSp().edit()
                    .putLong(K_TOTAL_TX, 0L).putLong(K_TOTAL_RX, 0L)
                    .putLong(K_LAST_TX, cTx).putLong(K_LAST_RX, cRx)
                    .putLong(K_SESSION_TX, cTx).putLong(K_SESSION_RX, cRx)
                    .putLong(K_SINCE, System.currentTimeMillis()).apply();
            Toast.makeText(this, R.string.dash_traffic_cleared, Toast.LENGTH_SHORT).show();
            refreshDashboard();
            return true;
        });
        refreshDashboard();
    }

    /* Android 内核维护的字节计数：不依赖 JNI、不依赖 App 是否在前台。
       返回 [本进程UID_tx, 本进程UID_rx, 设备总量_tx, 设备总量_rx]，不支持时为 -1。
       PAT 的隧道出口（Go 内核 / hev）都是本进程 socket，UID 计数最贴近真实代理流量。 */
    private long[] readSystemTraffic() {
        long uidTx = -1L, uidRx = -1L, allTx = -1L, allRx = -1L;
        try {
            int uid = android.os.Process.myUid();
            uidTx = android.net.TrafficStats.getUidTxBytes(uid);
            uidRx = android.net.TrafficStats.getUidRxBytes(uid);
        } catch (Throwable ignored) {}
        try {
            allTx = android.net.TrafficStats.getTotalTxBytes();
            allRx = android.net.TrafficStats.getTotalRxBytes();
        } catch (Throwable ignored) {}
        return new long[]{uidTx, uidRx, allTx, allRx};
    }

    private static String fmtShort(long b) {
        return b < 0 ? "-" : formatBytes(b).replace(" ", "");
    }

    private void accumulateTraffic(long tx, long rx) {
        android.content.SharedPreferences sp = dashSp();
        long lastTx = sp.getLong(K_LAST_TX, -1L);
        long lastRx = sp.getLong(K_LAST_RX, -1L);
        long totalTx = sp.getLong(K_TOTAL_TX, 0L);
        long totalRx = sp.getLong(K_TOTAL_RX, 0L);
        if (lastTx >= 0) {
            if (tx == lastTx && rx == lastRx) return;   /* 没流量就别写盘 */
            /* tx 变小说明原生层重启过、计数从 0 重来，这一轮的 tx 本身就是增量 */
            totalTx += (tx >= lastTx) ? (tx - lastTx) : tx;
            totalRx += (rx >= lastRx) ? (rx - lastRx) : rx;
        }
        sp.edit().putLong(K_TOTAL_TX, totalTx).putLong(K_TOTAL_RX, totalRx)
                .putLong(K_LAST_TX, tx).putLong(K_LAST_RX, rx).apply();
    }

    private void refreshDashboard() {
        if (textDashUpload == null || prefs == null) return;

        /* 原生 TUN 统计只作诊断对照 —— 有用户的链路上它始终返回 0，
           之前把它当唯一数据源，导致界面永远是 0。 */
        long[] jni = null;
        String jniErr = null;
        try {
            jni = TProxyService.nativeStats();
        } catch (Throwable t) {
            jniErr = t.getClass().getSimpleName();
        }

        long[] sys = readSystemTraffic();
        boolean useUid = sys[0] >= 0 && sys[1] >= 0;
        long tx = useUid ? sys[0] : (sys[2] >= 0 ? sys[2] : 0L);
        long rx = useUid ? sys[1] : (sys[3] >= 0 ? sys[3] : 0L);
        String src = useUid ? getString(R.string.dash_src_uid)
                : (sys[2] >= 0 ? getString(R.string.dash_src_all)
                               : getString(R.string.dash_src_none));

        /* 系统计数是自开机累计值：哪怕 App 在后台一小时完全没采样，
           切回来的这一轮 (tx - lastTx) 也会把整段增量一次性补回来。 */
        accumulateTraffic(tx, rx);

        long now = System.currentTimeMillis();
        double upRate = 0, downRate = 0;
        if (lastSampleMs > 0 && tx >= prevTx && rx >= prevRx && now > lastSampleMs) {
            double sec = (now - lastSampleMs) / 1000.0;
            upRate = (tx - prevTx) / sec;
            downRate = (rx - prevRx) / sec;
        }
        lastSampleMs = now;
        prevTx = tx;
        prevRx = rx;

        /* 不在连接页时只采样、不刷 UI，省电 */
        if (currentTab != TAB_CONNECT) return;

        android.content.SharedPreferences sp = dashSp();
        /* 设备重启后系统计数会归零，此时重建会话基线，避免大卡片永远显示 0 */
        long bTx = sp.getLong(K_SESSION_TX, tx);
        long bRx = sp.getLong(K_SESSION_RX, rx);
        if (tx < bTx || rx < bRx) {
            bTx = Math.min(bTx, tx);
            bRx = Math.min(bRx, rx);
            sp.edit().putLong(K_SESSION_TX, bTx).putLong(K_SESSION_RX, bRx).apply();
        }
        String[] up = splitBytes(Math.max(0L, tx - bTx));
        String[] down = splitBytes(Math.max(0L, rx - bRx));
        textDashUpload.setText(up[0]);
        textDashUploadUnit.setText(up[1]);
        textDashDownload.setText(down[0]);
        textDashDownloadUnit.setText(down[1]);

        textTotalUpload.setText(formatBytes(sp.getLong(K_TOTAL_TX, 0L)));
        textTotalDownload.setText(formatBytes(sp.getLong(K_TOTAL_RX, 0L)));

        Set<String> ids = prefs.getProfileIds();
        int nodeCount = (ids == null) ? 0 : ids.size();
        textDashNodes.setText(String.valueOf(nodeCount));
        textDashNodeCount.setText(getString(R.string.dash_node_count_fmt, nodeCount));

        String curId = prefs.getCurrentProfileId();
        int lat = (curId == null || curId.isEmpty()) ? -1 : prefs.getProfileLatency(curId);
        textDashLatency.setText(lat > 0 ? String.valueOf(lat) : getString(R.string.dash_no_data));

        int pool = 0;
        try {
            pool = CfIpPool.poolSize(prefs, CfIpPool.detectSlot(this));
        } catch (Throwable ignored) {}
        int heals = TunnelWatchdog.getTotalHeals();
        textDashPoolInfo.setText(getString(R.string.dash_pool_info_fmt, pool, heals));

        long since = sp.getLong(K_SINCE, System.currentTimeMillis());
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date(since));
        textDashFooter.setText(getString(R.string.dash_footer_fmt, date, heals));

        if (textDashLive != null) {
            String clock = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date(now));
            textDashLive.setText(getString(R.string.dash_live_fmt,
                    formatRate(upRate), formatRate(downRate), src, clock));
        }
        if (textDashDiag != null) {
            /* v2.10.21 已定性：原生统计正常返回但恒为 0（非异常），
               系统计数工作正常。诊断行默认隐藏，只有 JNI 真出异常才亮出来。 */
            if (jniErr != null || jni == null) {
                String j = jniErr != null ? ("JNI 异常 " + jniErr) : "JNI null";
                textDashDiag.setText(j + " · UID " + fmtShort(sys[0]) + "/" + fmtShort(sys[1])
                        + " · 设备 " + fmtShort(sys[2]) + "/" + fmtShort(sys[3])
                        + " · 连接 " + (prefs.getEnable() ? "开" : "关"));
                textDashDiag.setVisibility(View.VISIBLE);
            } else {
                textDashDiag.setVisibility(View.GONE);
            }
        }
    }

    /** 本次会话字节数拆成「数字 + 单位」，小流量也能看见跳动，不再固定 MB 一位小数。 */
    private static String[] splitBytes(long b) {
        if (b < 1024L) return new String[]{String.valueOf(b), "B"};
        if (b < 1048576L) return new String[]{String.format(Locale.US, "%.1f", b / 1024.0), "KB"};
        if (b < 1073741824L) return new String[]{String.format(Locale.US, "%.1f", b / 1048576.0), "MB"};
        return new String[]{String.format(Locale.US, "%.2f", b / 1073741824.0), "GB"};
    }

    private static String formatRate(double bps) {
        if (bps < 1024.0) return String.format(Locale.US, "%.0f B", bps);
        if (bps < 1048576.0) return String.format(Locale.US, "%.1f KB", bps / 1024.0);
        return String.format(Locale.US, "%.1f MB", bps / 1048576.0);
    }

    private static String formatBytes(long b) {
        if (b < 1024L) return b + " B";
        if (b < 1048576L) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        if (b < 1073741824L) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
    }

    private void startDashTicker() {
        if (dashTicking) return;
        dashTicking = true;
        dashHandler.removeCallbacks(dashTick);
        dashHandler.post(dashTick);
    }

    private void stopDashTicker() {
        dashTicking = false;
        dashHandler.removeCallbacks(dashTick);
    }

    private void setupSearchUi() {
        inputSearchProfile.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                currentSearchQuery = s != null ? s.toString().trim().toLowerCase() : "";
                updateProfileList();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUi();
        startDashTicker();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopDashTicker();
    }

    @Override
    public void onBackPressed() {
        // 不在连接页：先回到连接页，而不是直接退出（原来是两个 tab，现在是四栏）
        if (currentTab != TAB_CONNECT) {
            switchTab(TAB_CONNECT);
            return;
        }
        // 在连接页按返回键：退到后台保持常驻，防误杀 VPN 隧道
        moveTaskToBack(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode == RESULT_OK && prefs.getEnable()) {
            startService(new Intent(this, TProxyService.class).setAction(TProxyService.ACTION_CONNECT));
        }
    }

    private void toggleConnection() {
        if (prefs.getEnable()) {
            prefs.setEnable(false);
            updateUi();
            startService(new Intent(this, TProxyService.class).setAction(TProxyService.ACTION_DISCONNECT));
            return;
        }

        if (prefs.getWssAddr().trim().isEmpty()) {
            Toast.makeText(this, R.string.toast_server_required, Toast.LENGTH_SHORT).show();
            return;
        }

        prefs.setEnable(true);
        updateUi();
        startService(new Intent(this, TProxyService.class).setAction(TProxyService.ACTION_CONNECT));
    }

    private void updateUi() {
        syncGlobalSwitch();
        updateStatusUi();
        updateModeUi();
        updateProfileList();
        updateSubscriptionUi();
        updateCfOptimizerUi();
        refreshDashboard();

        boolean editable = !prefs.getEnable();
        buttonNewProfile.setEnabled(editable);
        buttonEditCurrent.setEnabled(editable);
        buttonSyncSub.setEnabled(!isSyncing);
        buttonClearSubNodes.setEnabled(editable);
        if (buttonTestAll != null) {
            buttonTestAll.setEnabled(!isTestingAll);
        }
    }

    private void setupSubscriptionUi() {
        // 绑定输入框初始值与监听
        inputSubUrl.setText(prefs.getSubUrl());
        inputSubUrl.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                prefs.setSubUrl(s != null ? s.toString().trim() : "");
            }
        });

        // 剪贴板一键粘贴
        buttonPasteSubUrl.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                ClipData.Item item = cm.getPrimaryClip().getItemAt(0);
                CharSequence text = item.getText();
                if (text != null && text.length() > 0) {
                    inputSubUrl.setText(text.toString().trim());
                    Toast.makeText(this, "已粘贴订阅地址", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(this, R.string.toast_clipboard_empty, Toast.LENGTH_SHORT).show();
        });

        // 绑定同步间隔下拉
        String[] intervals = getResources().getStringArray(R.array.sub_sync_interval_entries);
        ArrayAdapter<String> intervalAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, intervals);
        dropdownSyncInterval.setAdapter(intervalAdapter);
        int currentInterval = prefs.getSubSyncInterval();
        if (currentInterval >= 0 && currentInterval < intervals.length) {
            dropdownSyncInterval.setText(intervals[currentInterval], false);
        }
        dropdownSyncInterval.setOnItemClickListener((parent, view, position, id) -> {
            prefs.setSubSyncInterval(position);
        });

        buttonSyncSub.setOnClickListener(v -> syncSubscription(false));

        buttonClearSubNodes.setOnClickListener(v -> {
            int subCount = prefs.getSubProfileCount();
            if (subCount == 0) {
                Toast.makeText(this, "当前没有订阅节点", Toast.LENGTH_SHORT).show();
                return;
            }
            if (prefs.getEnable()) {
                Toast.makeText(this, R.string.toast_profile_running_locked, Toast.LENGTH_SHORT).show();
                return;
            }
            new AlertDialog.Builder(this)
                    .setTitle(R.string.sub_clear_confirm_title)
                    .setMessage(R.string.sub_clear_confirm_msg)
                    .setPositiveButton(R.string.ok, (dialog, which) -> {
                        int cleared = prefs.clearAllSubProfiles();
                        updateUi();
                        Toast.makeText(this, "已清空 " + cleared + " 个订阅节点", Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton(R.string.cancel, null)
                    .show();
        });

        // 绑定节点并发连接数设置
        if (inputGlobalConn != null) {
            inputGlobalConn.setText(String.valueOf(prefs.getGlobalWsConn()));
            if (buttonConnMinus != null) {
                buttonConnMinus.setOnClickListener(v -> {
                    int c = parseConnInput();
                    if (c > 1) {
                        inputGlobalConn.setText(String.valueOf(c - 1));
                    }
                });
            }
            if (buttonConnPlus != null) {
                buttonConnPlus.setOnClickListener(v -> {
                    int c = parseConnInput();
                    if (c < 32) {
                        inputGlobalConn.setText(String.valueOf(c + 1));
                    }
                });
            }
            if (buttonApplyConn != null) {
                buttonApplyConn.setOnClickListener(v -> {
                    int conn = parseConnInput();
                    if (conn < 1 || conn > 32) {
                        Toast.makeText(this, R.string.toast_conn_invalid, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.setGlobalWsConn(conn);
                    for (String id : prefs.getProfileIds()) {
                        prefs.setWsConn(id, conn);
                    }
                    if (prefs.getEnable()) {
                        String curId = prefs.getCurrentProfileId();
                        if (curId != null) {
                            sendSwitchIntent(curId, prefs.getProfileName(curId));
                        }
                    }
                    updateProfileList();
                    Toast.makeText(this, getString(R.string.toast_conn_applied, conn), Toast.LENGTH_SHORT).show();
                });
            }
        }

        checkAutoSync();
    }

    /**
     * 本地可用 IP 池（WiFi / 卡槽1 / 卡槽2 三分区）界面初始化。
     */
    /** 运营商偏好字符串 ↔ Spinner 位置：0=auto 1=telecom 2=mobile 3=other */
    private static int carrierPos(String c) {
        if (LockedCidrPool.CARRIER_TELECOM.equals(c)) return 1;
        if (LockedCidrPool.CARRIER_MOBILE.equals(c)) return 2;
        if (LockedCidrPool.CARRIER_OTHER.equals(c)) return 3;
        return 0;
    }
    private static String carrierVal(int pos) {
        switch (pos) {
            case 1: return LockedCidrPool.CARRIER_TELECOM;
            case 2: return LockedCidrPool.CARRIER_MOBILE;
            case 3: return LockedCidrPool.CARRIER_OTHER;
            default: return LockedCidrPool.CARRIER_AUTO;
        }
    }

    /** 地域码 ↔ Spinner 位置：0=auto 1=jp 2=hk 3=sg 4=us 5=kr 6=tw */
    private static final String[] REGION_VALS = {
            CarrierDetect.REGION_AUTO, CarrierDetect.REGION_JP, CarrierDetect.REGION_HK,
            CarrierDetect.REGION_SG, CarrierDetect.REGION_US, CarrierDetect.REGION_KR,
            CarrierDetect.REGION_TW
    };
    private static int regionPos(String r) {
        for (int i = 0; i < REGION_VALS.length; i++) if (REGION_VALS[i].equals(r)) return i;
        return 0;
    }
    private static String regionVal(int pos) {
        return (pos >= 0 && pos < REGION_VALS.length) ? REGION_VALS[pos] : CarrierDetect.REGION_AUTO;
    }

    /** 三个槽的手动入口地域 Spinner（老豆 2026-12-01：手动优先、自动兜底） */
    private void setupSlotRegionSpinners() {
        try {
            String[] labels = getResources().getStringArray(R.array.slot_region_entries);
            final android.widget.Spinner[] spinners = {spinnerRegionWifi, spinnerRegionSim1, spinnerRegionSim2};
            final String[] slots = {CfIpPool.SLOT_WIFI, CfIpPool.SLOT_SIM1, CfIpPool.SLOT_SIM2};
            for (int i = 0; i < spinners.length; i++) {
                ArrayAdapter<String> ad = new ArrayAdapter<String>(this,
                        android.R.layout.simple_spinner_item, labels);
                ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                spinners[i].setAdapter(ad);
                spinners[i].setSelection(regionPos(prefs.getSlotRegion(slots[i])));
            }
            AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    int idx = -1;
                    if (parent == spinnerRegionWifi) idx = 0;
                    else if (parent == spinnerRegionSim1) idx = 1;
                    else if (parent == spinnerRegionSim2) idx = 2;
                    if (idx < 0) return;
                    String region = regionVal(pos);
                    if (region.equals(prefs.getSlotRegion(slots[idx]))) return; // 初始化回调不写
                    prefs.setSlotRegion(slots[idx], region);
                    String msg = CarrierDetect.hasManualRegion(region)
                            ? ("已设 " + CfIpPool.slotDisplayName(slots[idx]) + " 入口 → "
                               + CarrierDetect.regionName(region) + "，点「更新 IP 池」生效")
                            : ("已设 " + CfIpPool.slotDisplayName(slots[idx]) + " 入口 → 自动（按运营商）");
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            };
            for (Spinner s : spinners) s.setOnItemSelectedListener(listener);
        } catch (Throwable t) {
            android.util.Log.w("MainActivity", "地域选择初始化失败: " + t.getMessage());
        }
    }

    /** 三个槽的运营商锁定 Spinner + 恢复出厂按钮（老豆 2026-11-22 定式） */
    private void setupSlotCarrierSpinners() {
        try {
            String[] labels = getResources().getStringArray(R.array.slot_carrier_entries);
            final android.widget.Spinner[] spinners = {spinnerCarrierWifi, spinnerCarrierSim1, spinnerCarrierSim2};
            final String[] slots = {CfIpPool.SLOT_WIFI, CfIpPool.SLOT_SIM1, CfIpPool.SLOT_SIM2};
            for (int i = 0; i < spinners.length; i++) {
                ArrayAdapter<String> ad = new ArrayAdapter<String>(this,
                        android.R.layout.simple_spinner_item, labels);
                ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                spinners[i].setAdapter(ad);
                spinners[i].setSelection(carrierPos(prefs.getSlotCarrier(slots[i])));
            }
            AdapterView.OnItemSelectedListener listener = new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                    int idx = -1;
                    if (parent == spinnerCarrierWifi) idx = 0;
                    else if (parent == spinnerCarrierSim1) idx = 1;
                    else if (parent == spinnerCarrierSim2) idx = 2;
                    if (idx < 0) return;
                    String carrier = carrierVal(pos);
                    /* ★ 修复初始化时序：Spinner 在 setAdapter/setSelection 时会立即回调一次
                       onItemSelected；旧版靠 boolean 标志拦截，但该回调可能异步到达、标志
                       已被重置 → 用"值是否真的变化"判断，值没变就绝不写、绝不弹 Toast。 */
                    if (carrier.equals(prefs.getSlotCarrier(slots[idx]))) return;
                    prefs.setSlotCarrier(slots[idx], carrier);
                    // 选定电信/移动即自动启用该槽锁定；选自动/其他则关闭锁定走原逻辑
                    boolean lock = LockedCidrPool.CARRIER_TELECOM.equals(carrier)
                                || LockedCidrPool.CARRIER_MOBILE.equals(carrier);
                    prefs.setSlotLockEnable(slots[idx], lock);
                    String msg = lock
                            ? ("已锁定 " + CfIpPool.slotDisplayName(slots[idx]) + " → " + (pos == 1 ? "电信NRT段" : "移动HKG段") + "，点「更新 IP 池」生效")
                            : ("已设为 " + labels[pos] + "（自动检测）");
                    Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            };
            for (Spinner s : spinners) s.setOnItemSelectedListener(listener);

            buttonResetSlotLock.setOnClickListener(v ->
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("恢复出厂")
                    .setMessage("清除三个卡槽的运营商锁定、入口地域和自动积累的 colo 段，回到初始种子段。确定吗？")
                    .setPositiveButton("确定", (d, w) -> {
                        for (String slot : slots) prefs.resetSlotLock(slot);
                        for (int i = 0; i < spinners.length; i++) {
                            spinners[i].setSelection(0);
                        }
                        // 入口地域一并回到自动
                        spinnerRegionWifi.setSelection(0);
                        spinnerRegionSim1.setSelection(0);
                        spinnerRegionSim2.setSelection(0);
                        Toast.makeText(MainActivity.this, R.string.toast_slot_reset, Toast.LENGTH_SHORT).show();
                    })
                    .setNegativeButton("取消", null)
                    .show());
        } catch (Throwable t) {
            android.util.Log.w("MainActivity", "运营商选择初始化失败: " + t.getMessage());
        }
    }

    private void setupCfPoolUi() {
        setupSlotCarrierSpinners();
        setupSlotRegionSpinners();
        buttonUpdateCfPool.setOnClickListener(v -> {
            if (CfIpPool.isScanning()) {
                Toast.makeText(this, "段池正在更新中，请稍候…", Toast.LENGTH_SHORT).show();
                return;
            }
            /* 段池只在首次安装时自动生成，之后全靠手动 —— 加一道确认，
               避免误点后白等几分钟（而且使用正常时更新它通常只会引入波动）。 */
            new AlertDialog.Builder(this)
                    .setTitle("更新 IP 段池")
                    .setMessage("IP 段池仅在首次安装时自动生成，之后不再自动更新。\n\n"
                            + "使用正常时，不建议更新 IP 池 —— 重新扫描不会让当前表现变好，反而可能引入波动。\n\n"
                            + "确定要重新扫描吗？（约 1~3 分钟，耗电与流量会明显增加）")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("继续更新", (d, which) -> startManualPoolUpdate())
                    .show();
        });
        updateCfPoolUi();
    }

    private void startManualPoolUpdate() {
        Toast.makeText(this, R.string.toast_cf_pool_started, Toast.LENGTH_SHORT).show();
        buttonUpdateCfPool.setEnabled(false);
        buttonUpdateCfPool.setText(R.string.cf_pool_updating);

        CfIpPool.updateCurrentPoolAsync(this, true, new CfIpPool.PoolCallback() {
            @Override
            public void onProgress(int done, int total, String hint) {
                runOnUiThread(() -> {
                    if (buttonUpdateCfPool != null) {
                        buttonUpdateCfPool.setText("扫描中 " + done + "/" + total);
                    }
                });
            }

            @Override
            public void onFinish(boolean success, String slot, int poolSize, String message) {
                runOnUiThread(() -> {
                    buttonUpdateCfPool.setEnabled(true);
                    buttonUpdateCfPool.setText(R.string.cf_pool_update_btn);
                    updateCfPoolUi();
                    if (success) {
                        Toast.makeText(MainActivity.this,
                                getString(R.string.toast_cf_pool_done, CfIpPool.slotDisplayName(slot), poolSize),
                                Toast.LENGTH_LONG).show();
                        // 池子刚更新完，立刻用新池跑一次优选，让效果马上生效
                        if (prefs.getCfOptEnabled() && !CfOptimizer.isOptimizing()) {
                            CfOptimizer.startOptimize(MainActivity.this, true);
                        }
                    } else {
                        Toast.makeText(MainActivity.this,
                                getString(R.string.toast_cf_pool_failed, message),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    /**
     * 卡槽识别需要 READ_PHONE_STATE 才能拿到 simSlotIndex（区分卡槽1 / 卡槽2）。
     * 未授权时 CfIpPool 有稳定兜底方案，功能不受影响，只是分区标签可能不够精确。
     */
    private void requestPhoneStatePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return;
        try {
            if (checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE)
                    == PackageManager.PERMISSION_GRANTED) {
                return;
            }
            requestPermissions(new String[]{android.Manifest.permission.READ_PHONE_STATE}, 1201);
        } catch (Throwable ignored) {
        }
    }

    private void updateCfPoolUi() {        if (textCfPoolNetwork == null) return;
        try {
            String current = CfIpPool.detectSlot(this);
            textCfPoolNetwork.setText(getString(R.string.cf_pool_current_net, CfIpPool.slotLabel(this, current)));
            textCfPoolWifi.setText(buildPoolLine(CfIpPool.SLOT_WIFI, R.string.cf_pool_line_wifi));
            textCfPoolSim1.setText(buildPoolLine(CfIpPool.SLOT_SIM1, R.string.cf_pool_line_sim1));
            textCfPoolSim2.setText(buildPoolLine(CfIpPool.SLOT_SIM2, R.string.cf_pool_line_sim2));
        } catch (Throwable t) {
            android.util.Log.w("MainActivity", "刷新 IP 池状态失败: " + t.getMessage());
        }
    }

    private String buildPoolLine(String slot, int labelRes) {
        int size = CfIpPool.poolSize(prefs, slot);
        if (size <= 0) {
            return getString(labelRes, getString(R.string.cf_pool_never));
        }
        String time = prefs.getCfPoolTime(slot);
        String tail = (time == null || time.isEmpty()) ? (size + " 个") : (size + " 个 · " + time);
        return getString(labelRes, tail);
    }

    private void setupCfOptimizerUi() {
        switchCfOptEnable.setChecked(prefs.getCfOptEnabled());
        switchCfOptEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            prefs.setCfOptEnabled(isChecked);
            if (isChecked) {
                CfOptimizer.startScheduler(MainActivity.this);
                Toast.makeText(this, "已启用智能优选 (启动及WiFi/5G切换自适应，省电零干扰)", Toast.LENGTH_SHORT).show();
            } else {
                CfOptimizer.stopScheduler(MainActivity.this);
                Toast.makeText(this, "已停用本地智能优选", Toast.LENGTH_SHORT).show();
            }
        });

        // 周期选项与取值必须严格一一对应（顺序即索引）：
        //   自适应模式(推荐) → -1：只靠启动 + 切网触发，不排固定周期
        //   仅手动触发       → -2：连启动预热都不跑
        //   1 小时巡检       → 60 分钟
        //   6 小时巡检       → 360 分钟
        // 之前这里是 {30,60,120,360}，和文案（自适应/每次启动/仅手动/1小时）完全错配，
        // 而且后端从未读取该值 —— 选了等于没选。这次一并修正。
        final String[] intervals = getResources().getStringArray(R.array.cf_opt_interval_entries);
        final int[] intervalValues = {
                CfOptimizer.INTERVAL_AUTO,
                CfOptimizer.INTERVAL_MANUAL_ONLY,
                60,
                360
        };
        ArrayAdapter<String> intervalAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, intervals);
        dropdownCfOptInterval.setAdapter(intervalAdapter);

        int currentInterval = prefs.getCfOptInterval();
        int selectedIndex = 0; // 默认「自适应模式」（推荐）
        boolean matched = false;
        for (int i = 0; i < intervalValues.length; i++) {
            if (intervalValues[i] == currentInterval) {
                selectedIndex = i;
                matched = true;
                break;
            }
        }
        /* 老版本可能存过 30 / 120 这类已不在选项里的值（当年那个下拉框是摆设，
           存了也不生效）。这里把它归一化：既改显示，也把配置真正写成 -1，
           否则会出现"显示自适应、实际却在按旧值巡检"的鬼影。 */
        if (!matched) {
            prefs.setCfOptInterval(CfOptimizer.INTERVAL_AUTO);
            selectedIndex = 0;
        }
        dropdownCfOptInterval.setText(intervals[selectedIndex], false);
        dropdownCfOptInterval.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < intervalValues.length) {
                prefs.setCfOptInterval(intervalValues[position]);
                /* 立刻重排调度：startScheduler 内部会先 stopScheduler 再按新周期排。 */
                if (prefs.getCfOptEnabled()) {
                    CfOptimizer.startScheduler(MainActivity.this);
                }
                Toast.makeText(this, "优选周期已设为：" + intervals[position], Toast.LENGTH_SHORT).show();
            }
        });

        // 生效范围选项
        final String[] scopes = getResources().getStringArray(R.array.cf_opt_scope_entries);
        ArrayAdapter<String> scopeAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, scopes);
        dropdownCfOptScope.setAdapter(scopeAdapter);
        int scopeIndex = prefs.getCfOptApplyAll() ? 0 : 1;
        dropdownCfOptScope.setText(scopes[scopeIndex], false);
        dropdownCfOptScope.setOnItemClickListener((parent, view, position, id) -> {
            prefs.setCfOptApplyAll(position == 0);
        });

        // 手动立即优选按钮
        buttonRunCfOpt.setOnClickListener(v -> {
            if (CfOptimizer.isOptimizing()) {
                Toast.makeText(this, "优选测速正在运行中，请稍候...", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, R.string.toast_cf_opt_started, Toast.LENGTH_SHORT).show();
            buttonRunCfOpt.setEnabled(false);
            buttonRunCfOpt.setText(R.string.cf_opt_running);
            textCfOptStatus.setText(R.string.cf_opt_status_running);
            textCfOptStatus.setTextColor(ContextCompat.getColor(this, R.color.xt_status_starting));
            CfOptimizer.startOptimize(MainActivity.this, true);
        });

        // 注册回调
        CfOptimizer.setCallback(new CfOptimizer.OptimizerCallback() {
            @Override
            public void onStatusChanged(int status, String message) {
                runOnUiThread(() -> {
                    if (status == CfOptimizer.STATUS_RUNNING) {
                        buttonRunCfOpt.setEnabled(false);
                        buttonRunCfOpt.setText(R.string.cf_opt_running);
                        textCfOptStatus.setText(R.string.cf_opt_status_running);
                        textCfOptStatus.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_status_starting));
                    }
                });
            }

            @Override
            public void onComplete(boolean success, String topIps, String summary) {
                runOnUiThread(() -> {
                    buttonRunCfOpt.setEnabled(true);
                    buttonRunCfOpt.setText(R.string.cf_opt_run_btn);
                    if (success) {
                        /* 优先展示带实际耗时的结果文案（由 CfOptimizer 生成），
                           便于直观确认提速效果；无内容时回退到默认空闲文案 */
                        if (summary != null && !summary.isEmpty()) {
                            textCfOptStatus.setText(summary);
                        } else {
                            textCfOptStatus.setText(R.string.cf_opt_status_idle);
                        }
                        textCfOptStatus.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_status_running));
                        updateCfOptimizerUi();
                        updateUi();
                        Toast.makeText(MainActivity.this, R.string.toast_cf_opt_done, Toast.LENGTH_SHORT).show();
                    } else {
                        textCfOptStatus.setText("❌ 优选失败");
                        textCfOptStatus.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_status_stopped));
                        Toast.makeText(MainActivity.this, "本地优选未测得可用节点，请检查网络", Toast.LENGTH_LONG).show();
                    }
                });
            }
        });

        // 启动后台定时巡检调度器
        CfOptimizer.startScheduler(this);
    }

    private void updateCfOptimizerUi() {
        String lastTime = prefs.getCfOptLastTime();
        if (lastTime == null || lastTime.isEmpty()) {
            textCfOptLastTime.setText(R.string.cf_opt_never_run);
        } else {
            textCfOptLastTime.setText(getString(R.string.cf_opt_last_time, lastTime));
        }

        /* ★★ 按当前线路显示（老豆 2026-12-06 · 修 v2.10.27 显示层漏洞）：
           三张槽缓存表（wifi/sim1/sim2）一直在存，但这里以前只读全局最后一轮串，
           导致切回 WiFi 后连接层已秒切日本 IP、界面却还显示上一轮的香港 —— 看着像没切。
           现在：优先读【当前线路自己缓存的】优选串 + 时间，并标出线路，一眼看清属于哪条线。 */
        String curSlot = CfIpPool.detectSlot(this);
        String slotDisplay = prefs.getSlotTopDisplay(curSlot);
        String slotTime = prefs.getSlotTopTime(curSlot);
        String slotCarrier = prefs.getSlotCarrier(curSlot);
        String lineName = CfIpPool.slotDisplayName(curSlot);
        String carrierLabel = (slotCarrier != null && !slotCarrier.isEmpty()
                && !"auto".equals(slotCarrier)) ? " · " + slotCarrier.toUpperCase() : "";
        String topDisplay;
        String topIps;
        boolean fromSlot = slotDisplay != null && !slotDisplay.isEmpty();
        if (fromSlot) {
            topDisplay = slotDisplay;
            topIps = prefs.getSlotTopIps(curSlot);
        } else {
            /* 该槽还没单独优选过：回退全局串，但明确标注，避免误以为是本线路结果 */
            topDisplay = prefs.getCfOptTopDisplay();
            topIps = prefs.getCfOptTopIps();
        }
        StringBuilder ipBlock = new StringBuilder();
        if (fromSlot) {
            String when = (slotTime != null && slotTime.length() >= 16)
                    ? slotTime.substring(5, 16) : (slotTime == null ? "" : slotTime);
            ipBlock.append("◉ 当前线路：").append(lineName).append(carrierLabel)
                    .append("  ·  优选 ").append(when).append("\n");
            ipBlock.append(topDisplay != null && !topDisplay.isEmpty()
                    ? topDisplay.replace(",", "\n")
                    : (topIps != null ? topIps.replace(",", "\n") : ""));
        } else if (topDisplay != null && !topDisplay.isEmpty()) {
            ipBlock.append("○ 本线路暂未单独优选，显示上次结果：").append(lineName).append("\n")
                    .append(topDisplay.replace(",", "\n"));
        } else if (topIps != null && !topIps.isEmpty()) {
            ipBlock.append(topIps.replace(",", "\n"));
        } else {
            ipBlock.append(getString(R.string.cf_opt_top_ips_none));
        }
        textCfOptTopIps.setText(ipBlock.toString());

        // 运营商 + 区域提示（决定段池去哪个区域取 IP），和性能摘要并排显示
        String carrier = prefs.getWanCarrier();
        String summary = prefs.getCfOptSummary();
        StringBuilder optInfo = new StringBuilder();
        if (carrier != null && !carrier.isEmpty()) {
            optInfo.append("线路: ").append(CarrierDetect.summary(carrier)).append("  ");
        }
        if (summary != null && !summary.isEmpty()) {
            optInfo.append("⚡ ").append(summary);
        }
        /* 离线兜底池存量（历史最优 50 个，段池失效时顶上）*/
        try {
            int offN = OfflinePool.count(this);
            if (optInfo.length() > 0) optInfo.append("  ");
            optInfo.append("离线池 ").append(offN).append("/").append(OfflinePool.MAX);
        } catch (Throwable ignored) { }
        if (optInfo.length() == 0) {
            textCfOptSummary.setVisibility(View.GONE);
        } else {
            textCfOptSummary.setVisibility(View.VISIBLE);
            textCfOptSummary.setText(optInfo.toString());
        }

        // 顺带刷新三分区 IP 池状态（当前网络可能在页面停留期间发生了变化）
        updateCfPoolUi();
    }

    private int parseConnInput() {
        if (inputGlobalConn == null || inputGlobalConn.getText() == null) {
            return prefs.getGlobalWsConn();
        }
        try {
            return Integer.parseInt(inputGlobalConn.getText().toString().trim());
        } catch (Exception e) {
            return prefs.getGlobalWsConn();
        }
    }

    private void updateSubscriptionUi() {
        long lastTime = prefs.getSubLastSyncTime();
        if (lastTime <= 0) {
            textLastSyncTime.setText(R.string.sub_never_synced);
        } else {
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
            textLastSyncTime.setText(getString(R.string.sub_last_sync, sdf.format(new Date(lastTime))));
        }

        int subCount = prefs.getSubProfileCount();
        textSubTotalNodes.setText(getString(R.string.sub_total_nodes, subCount));

        if (inputGlobalConn != null && !inputGlobalConn.hasFocus()) {
            inputGlobalConn.setText(String.valueOf(prefs.getGlobalWsConn()));
        }
    }

    private void checkAutoSync() {
        String url = prefs.getSubUrl();
        if (url == null || url.isEmpty()) {
            return;
        }
        int interval = prefs.getSubSyncInterval();
        long lastTime = prefs.getSubLastSyncTime();
        long now = System.currentTimeMillis();

        boolean needSync = false;
        if (interval == SubConfig.INTERVAL_ON_LAUNCH) {
            needSync = true;
        } else if (interval == SubConfig.INTERVAL_6_HOURS) {
            if (now - lastTime > 6 * 3600 * 1000L) {
                needSync = true;
            }
        } else if (interval == SubConfig.INTERVAL_DAILY) {
            if (now - lastTime > 24 * 3600 * 1000L) {
                needSync = true;
            }
        }

        if (needSync) {
            syncSubscription(true);
        }
    }

    private void syncSubscription(boolean silent) {
        String url = prefs.getSubUrl();
        if (url == null || url.trim().isEmpty()) {
            if (!silent) {
                Toast.makeText(this, "请先输入订阅地址", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        isSyncing = true;
        buttonSyncSub.setEnabled(false);
        buttonSyncSub.setText(R.string.sub_syncing);

        SubscriptionManager.fetchAndUpdate(prefs, url, new SubscriptionManager.Callback() {
            @Override
            public void onSuccess(SubscriptionManager.ApplyResult result) {
                runOnUiThread(() -> {
                    isSyncing = false;
                    buttonSyncSub.setEnabled(true);
                    buttonSyncSub.setText(R.string.sub_sync_now);
                    updateUi();

                    if (prefs.getEnable()) {
                        // 运行状态下：发送 ACTION_SWITCH 无缝热重连，使最新节点或参数即时生效
                        sendSwitchIntent(result.currentProfileId, result.currentProfileName);
                        if (result.currentProfileChanged) {
                            Toast.makeText(MainActivity.this, "订阅已更新，原节点已失效，已平滑切换至: " + result.currentProfileName, Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(MainActivity.this, "订阅已更新（共 " + result.count + " 个节点），继续使用: " + result.currentProfileName, Toast.LENGTH_SHORT).show();
                        }
                    } else {
                        if (result.currentProfileChanged) {
                            Toast.makeText(MainActivity.this, "订阅已更新，已切换至第1个节点: " + result.currentProfileName, Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(MainActivity.this, "订阅同步成功，已更新 " + result.count + " 个节点", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    isSyncing = false;
                    buttonSyncSub.setEnabled(true);
                    buttonSyncSub.setText(R.string.sub_sync_now);
                    if (!silent) {
                        Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void syncGlobalSwitch() {
        switchGlobal.setChecked(prefs.getGlobal());
    }

    private void updateStatusUi() {
        boolean enabled = prefs.getEnable();
        textStatusValue.setText(enabled ? R.string.status_connected : R.string.status_disconnected);
        textStatusValue.setTextColor(ContextCompat.getColor(this, enabled ? R.color.xt_success : R.color.xt_text_primary));
        /* 大标题只放节点名，别再拼「配置节点：」前缀，否则一行放不下 */
        textActiveProfile.setText(prefs.getProfileName(prefs.getCurrentProfileId()));
        buttonControl.setText(enabled ? R.string.control_disable : R.string.control_enable);
        if (statusDot != null && statusDot.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) statusDot.getBackground()).setColor(ContextCompat.getColor(
                    this, enabled ? R.color.xt_success : R.color.xt_status_stopped));
        }
    }

    private void updateModeUi() {
        boolean global = prefs.getGlobal();
        textModeValue.setText(global ? R.string.mode_global_summary : R.string.mode_app_summary);
        boolean editable = !prefs.getEnable();
        switchGlobal.setEnabled(editable);
        buttonManageApps.setEnabled(editable && !global);
    }

    private void updateProfileList() {
        List<ProfileItem> allItems = getSortedProfileItems();
        List<ProfileItem> displayItems = new ArrayList<>();

        if (currentSearchQuery.isEmpty()) {
            displayItems.addAll(allItems);
            textProfileCount.setText(getString(R.string.profile_count, allItems.size()));
        } else {
            for (ProfileItem it : allItems) {
                if (it.name.toLowerCase().contains(currentSearchQuery) ||
                        it.summary.toLowerCase().contains(currentSearchQuery)) {
                    displayItems.add(it);
                }
            }
            textProfileCount.setText(displayItems.size() + " / " + allItems.size());
        }

        adapter.setItems(displayItems, prefs.getCurrentProfileId(), prefs.getEnable());
    }

    private List<ProfileItem> getSortedProfileItems() {
        Set<String> allIds = prefs.getProfileIds();
        List<String> savedOrder = prefs.getProfileOrder();
        List<String> finalOrder = new ArrayList<>();

        // 1. 先保留 savedOrder 中仍存在于 allIds 的节点自定义顺序
        for (String id : savedOrder) {
            if (allIds.contains(id) && !finalOrder.contains(id)) {
                finalOrder.add(id);
            }
        }
        // 2. 将未包含在 savedOrder 中的新节点追加到末尾
        for (String id : allIds) {
            if (!finalOrder.contains(id)) {
                finalOrder.add(id);
            }
        }
        // 3. 同步回写最新的完整排序
        if (finalOrder.size() != savedOrder.size() || !finalOrder.equals(savedOrder)) {
            prefs.setProfileOrder(finalOrder);
        }

        List<ProfileItem> items = new ArrayList<>();
        for (String id : finalOrder) {
            items.add(new ProfileItem(id, prefs.getProfileName(id), buildProfileSummary(id), prefs.isSubProfile(id), prefs.getProfileLatency(id)));
        }
        return items;
    }

    private String buildProfileSummary(String profileId) {
        String server = prefs.getWssAddr(profileId).trim();
        if (server.isEmpty()) {
            server = getString(R.string.profile_empty_server);
        }
        String secure = prefs.getInsecure(profileId) ? getString(R.string.profile_summary_insecure) : getString(R.string.profile_summary_secure);
        String wsConn = getString(R.string.profile_summary_ws_conn, prefs.clampWsConn(prefs.getWsConn(profileId)));
        return getString(R.string.profile_summary_template, server, wsConn, secure);
    }

    private void openProfileEditor(String profileId) {
        if (prefs.getEnable()) {
            Toast.makeText(this, R.string.toast_profile_running_locked, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent intent = new Intent(this, ProfileEditActivity.class);
        if (profileId != null) {
            intent.putExtra(ProfileEditActivity.EXTRA_PROFILE_ID, profileId);
        }
        startActivity(intent);
    }

    private void sendSwitchIntent(String profileId, String profileName) {
        Intent intent = new Intent(this, TProxyService.class);
        intent.setAction(TProxyService.ACTION_SWITCH);
        intent.putExtra(TProxyService.EXTRA_PROFILE_ID, profileId);
        intent.putExtra(TProxyService.EXTRA_PROFILE_NAME, profileName);
        intent.putExtra(TProxyService.EXTRA_WSS_ADDR, prefs.getWssAddr(profileId));
        intent.putExtra(TProxyService.EXTRA_WS_CONN, prefs.clampWsConn(prefs.getWsConn(profileId)));
        intent.putExtra(TProxyService.EXTRA_UDP_BLOCK_PORTS, prefs.getUdpBlockPorts(profileId));
        intent.putExtra(TProxyService.EXTRA_ECH_DNS, prefs.getEchDns(profileId));
        intent.putExtra(TProxyService.EXTRA_ECH_DOMAIN, prefs.getEchDomain(profileId));
        intent.putExtra(TProxyService.EXTRA_PREF_IP, prefs.getPrefIp(profileId));
        intent.putExtra(TProxyService.EXTRA_TOKEN, prefs.getToken(profileId));
        intent.putExtra(TProxyService.EXTRA_DISABLE_ECH, prefs.getDisableEch(profileId));
        intent.putExtra(TProxyService.EXTRA_IPS_PREF, prefs.getIpsPref(profileId));
        intent.putExtra(TProxyService.EXTRA_INSECURE, prefs.getInsecure(profileId));
        startService(intent);
    }

    /**
     * 选择/切换配置
     * - 稳健且顺滑原则（Hot Switch）：
     *   1) 停用状态下：即时切换当前节点并刷新界面高亮；
     *   2) 运行状态下：点击其他节点即时触发无缝热切换（Hot Switch），
     *      无需手动停用再启用，系统 VPN 隧道保持连通，后台平滑重连至新节点内核！
     */
    private void selectProfile(ProfileItem item) {
        if (item.id.equals(prefs.getCurrentProfileId())) {
            if (prefs.getEnable()) {
                Toast.makeText(this, R.string.toast_already_running, Toast.LENGTH_SHORT).show();
            }
            return;
        }

        if (prefs.getWssAddr(item.id).trim().isEmpty()) {
            Toast.makeText(this, R.string.toast_server_required, Toast.LENGTH_SHORT).show();
            return;
        }

        // 立即更新当前选中节点并刷新界面高亮
        prefs.setCurrentProfileId(item.id);
        updateUi();

        if (prefs.getEnable()) {
            // 运行状态下：发送 ACTION_SWITCH 执行无缝热切换
            Toast.makeText(this, getString(R.string.toast_switching_profile, item.name), Toast.LENGTH_SHORT).show();
            sendSwitchIntent(item.id, item.name);
        } else {
            // 停用状态下：普通切换
            Toast.makeText(this, getString(R.string.toast_select_profile_saved) + ": " + item.name, Toast.LENGTH_SHORT).show();
        }

        /* 切换节点【不再】触发优选（老豆 2026-11-11 定调）。
           黄金 IP 管「客户端 → CF 边缘」，节点管「CF 边缘 → 源站」，两段正交；
           且优选结果默认已同步到全部节点，切节点再跑一遍只会写回配置、
           热切换内核，打断正在使用的连接。
           保留：启动预热 / 切网(WiFi↔SIM) / 手动立即优选 / 手动更新 IP 池。 */
    }

    private void showProfileMenu(View anchor, ProfileItem item) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (!prefs.getEnable()) {
            menu.getMenu().add(0, 1, 0, R.string.menu_edit);
            menu.getMenu().add(0, 2, 1, R.string.menu_copy);
            menu.getMenu().add(0, 3, 2, R.string.menu_rename);
            menu.getMenu().add(0, 4, 3, R.string.menu_delete);
        }
        menu.getMenu().add(0, 5, 4, R.string.action_test_single);
        menu.setOnMenuItemClickListener(menuItem -> handleProfileMenu(item, menuItem));
        menu.show();
    }

    private boolean handleProfileMenu(ProfileItem item, MenuItem menuItem) {
        switch (menuItem.getItemId()) {
            case 1:
                openProfileEditor(item.id);
                return true;
            case 2:
                copyProfile(item.id);
                return true;
            case 3:
                renameProfile(item.id);
                return true;
            case 4:
                deleteProfile(item.id);
                return true;
            case 5:
                testSingleProfile(item.id);
                return true;
            default:
                return false;
        }
    }

    /**
     * 一键测试全部节点可用性与延迟（并发探测）
     */
    private void testAllProfiles() {
        if (isTestingAll) {
            return;
        }
        List<ProfileItem> items = getSortedProfileItems();
        if (items.isEmpty()) {
            Toast.makeText(this, "暂无节点可测试", Toast.LENGTH_SHORT).show();
            return;
        }

        isTestingAll = true;
        buttonTestAll.setEnabled(false);
        buttonTestAll.setText(R.string.action_testing);
        Toast.makeText(this, R.string.toast_testing_started, Toast.LENGTH_SHORT).show();

        List<String> ids = new ArrayList<>();
        for (ProfileItem item : items) {
            ids.add(item.id);
            prefs.setProfileLatency(item.id, ServerTester.LATENCY_TESTING);
        }
        updateProfileList();

        boolean testCurrentTunnel = prefs.getEnable();
        ServerTester.testAllProfiles(prefs, ids, testCurrentTunnel, new ServerTester.TestCallback() {
            @Override
            public void onProgress(String profileId, int latencyMs) {
                prefs.setProfileLatency(profileId, latencyMs);
                updateProfileList();
            }

            @Override
            public void onComplete(int totalCount, int availableCount, int failCount, int currentConnLatency) {
                isTestingAll = false;
                if (buttonTestAll != null) {
                    buttonTestAll.setEnabled(true);
                    buttonTestAll.setText(R.string.action_test_all);
                }
                updateProfileList();

                if (currentConnLatency > 0) {
                    Toast.makeText(MainActivity.this,
                            getString(R.string.test_all_done_with_current, availableCount, failCount, currentConnLatency),
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(MainActivity.this,
                            getString(R.string.test_all_done, availableCount, failCount),
                            Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /**
     * 测试单个节点的连通性与延迟
     */
    private void testSingleProfile(String profileId) {
        prefs.setProfileLatency(profileId, ServerTester.LATENCY_TESTING);
        updateProfileList();
        new Thread(() -> {
            String wssAddr = prefs.getWssAddr(profileId);
            String token = prefs.getToken(profileId);
            String prefIp = prefs.getPrefIp(profileId);
            boolean insecure = prefs.getInsecure(profileId);
            int latency = ServerTester.testProfile(wssAddr, token, prefIp, insecure);
            runOnUiThread(() -> {
                prefs.setProfileLatency(profileId, latency);
                updateProfileList();
                String name = prefs.getProfileName(profileId);
                if (latency > 0) {
                    Toast.makeText(MainActivity.this, "[" + name + "] 可用 (" + latency + " ms)", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(MainActivity.this, "[" + name + "] 超时或不可用", Toast.LENGTH_SHORT).show();
                }
            });
        }).start();
    }

    private void copyProfile(String sourceId) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(buildCopyName(prefs.getProfileName(sourceId) + "_副本"));

        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_copy)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.toast_name_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (prefs.hasProfileName(name, null)) {
                        Toast.makeText(this, R.string.toast_profile_exists, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    String newId = UUID.randomUUID().toString();
                    prefs.addProfile(newId, name);
                    prefs.copyProfile(sourceId, newId);
                    prefs.setCurrentProfileId(newId);
                    updateUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void renameProfile(String profileId) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(prefs.getProfileName(profileId));
        input.setSelection(input.getText().length());

        new AlertDialog.Builder(this)
                .setTitle(R.string.menu_rename)
                .setView(input)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        Toast.makeText(this, R.string.toast_name_empty, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (prefs.hasProfileName(name, profileId)) {
                        Toast.makeText(this, R.string.toast_profile_exists, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    prefs.setProfileName(profileId, name);
                    updateUi();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private void deleteProfile(String profileId) {
        if (prefs.getProfileIds().size() <= 1) {
            Toast.makeText(this, R.string.toast_cannot_delete_last, Toast.LENGTH_SHORT).show();
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle(R.string.dialog_title_delete)
                .setPositiveButton(R.string.ok, (dialog, which) -> {
                    prefs.removeProfile(profileId);
                    if (profileId.equals(prefs.getCurrentProfileId())) {
                        List<ProfileItem> items = getSortedProfileItems();
                        if (!items.isEmpty()) {
                            prefs.setCurrentProfileId(items.get(0).id);
                        }
                    }
                    updateUi();
                    Toast.makeText(this, R.string.toast_profile_deleted, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String buildCopyName(String baseName) {
        String candidate = baseName;
        int idx = 2;
        while (prefs.hasProfileName(candidate, null)) {
            candidate = baseName + idx;
            idx++;
        }
        return candidate;
    }

    private static final class ProfileItem {
        final String id;
        final String name;
        final String summary;
        final boolean isSub;
        final int latency;

        ProfileItem(String id, String name, String summary, boolean isSub, int latency) {
            this.id = id;
            this.name = name;
            this.summary = summary;
            this.isSub = isSub;
            this.latency = latency;
        }
    }

    private final class ProfileAdapter extends RecyclerView.Adapter<ProfileViewHolder> {
        private final List<ProfileItem> items = new ArrayList<>();
        private String currentProfileId;
        private boolean isRunning;

        void setItems(List<ProfileItem> newItems, String selectedId, boolean running) {
            items.clear();
            items.addAll(newItems);
            currentProfileId = selectedId;
            isRunning = running;
            notifyDataSetChanged();
        }

        void onItemMove(int fromPosition, int toPosition) {
            if (fromPosition < 0 || toPosition < 0 || fromPosition >= items.size() || toPosition >= items.size()) {
                return;
            }
            if (fromPosition < toPosition) {
                for (int i = fromPosition; i < toPosition; i++) {
                    Collections.swap(items, i, i + 1);
                }
            } else {
                for (int i = fromPosition; i > toPosition; i--) {
                    Collections.swap(items, i, i - 1);
                }
            }
            notifyItemMoved(fromPosition, toPosition);
        }

        List<String> getProfileIdsOrder() {
            List<String> ids = new ArrayList<>();
            for (ProfileItem item : items) {
                ids.add(item.id);
            }
            return ids;
        }

        @NonNull
        @Override
        public ProfileViewHolder onCreateViewHolder(@NonNull android.view.ViewGroup parent, int viewType) {
            View view = getLayoutInflater().inflate(R.layout.item_profile, parent, false);
            return new ProfileViewHolder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull ProfileViewHolder holder, int position) {
            ProfileItem item = items.get(position);
            boolean selected = item.id.equals(currentProfileId);
            boolean running = selected && isRunning;

            holder.name.setText(item.name);
            holder.summary.setText(item.summary);
            holder.subBadge.setVisibility(item.isSub ? View.VISIBLE : View.GONE);

            // 连通性 / 延迟徽章显示
            if (item.latency == 0) {
                holder.latencyBadge.setVisibility(View.GONE);
            } else if (item.latency == ServerTester.LATENCY_TESTING) {
                holder.latencyBadge.setText(R.string.latency_testing);
                holder.latencyBadge.setBackgroundResource(R.drawable.latency_testing_badge);
                holder.latencyBadge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_latency_testing_text));
                holder.latencyBadge.setVisibility(View.VISIBLE);
            } else if (item.latency == ServerTester.LATENCY_TIMEOUT) {
                holder.latencyBadge.setText(R.string.latency_timeout);
                holder.latencyBadge.setBackgroundResource(R.drawable.latency_bad_badge);
                holder.latencyBadge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_latency_bad_text));
                holder.latencyBadge.setVisibility(View.VISIBLE);
            } else {
                holder.latencyBadge.setText(item.latency + " ms");
                if (item.latency < 200) {
                    holder.latencyBadge.setBackgroundResource(R.drawable.latency_good_badge);
                    holder.latencyBadge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_latency_good_text));
                } else if (item.latency < 400) {
                    holder.latencyBadge.setBackgroundResource(R.drawable.latency_medium_badge);
                    holder.latencyBadge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_latency_medium_text));
                } else {
                    holder.latencyBadge.setBackgroundResource(R.drawable.latency_bad_badge);
                    holder.latencyBadge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_latency_bad_text));
                }
                holder.latencyBadge.setVisibility(View.VISIBLE);
            }

            // 强视觉高亮与徽章
            if (running) {
                // 运行中：翡翠绿卡片边框、浅绿雅致微底色、● 运行中绿色徽章
                holder.card.setCardBackgroundColor(ContextCompat.getColor(MainActivity.this, R.color.xt_running_card_bg));
                holder.card.setStrokeColor(ContextCompat.getColor(MainActivity.this, R.color.xt_success));
                holder.card.setStrokeWidth(dpToPx(2));
                holder.badge.setText(R.string.status_running_badge);
                holder.badge.setBackgroundResource(R.drawable.profile_running_badge_background);
                holder.badge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_running_text));
                holder.badge.setVisibility(View.VISIBLE);
            } else if (selected) {
                // 已选中未运行：科技蓝边框、淡蓝微底色、已选择蓝色徽章
                holder.card.setCardBackgroundColor(ContextCompat.getColor(MainActivity.this, R.color.xt_selected_card_bg));
                holder.card.setStrokeColor(ContextCompat.getColor(MainActivity.this, R.color.xt_accent));
                holder.card.setStrokeWidth(dpToPx(2));
                holder.badge.setText(R.string.status_selected_badge);
                holder.badge.setBackgroundResource(R.drawable.profile_badge_background);
                holder.badge.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.xt_accent));
                holder.badge.setVisibility(View.VISIBLE);
            } else {
                // 未选中：标准卡片背景、普通边框、不显示徽章
                holder.card.setCardBackgroundColor(ContextCompat.getColor(MainActivity.this, R.color.xt_surface));
                holder.card.setStrokeColor(ContextCompat.getColor(MainActivity.this, R.color.xt_border));
                holder.card.setStrokeWidth(dpToPx(1));
                holder.badge.setVisibility(View.GONE);
            }

            // 无论何时，所有卡片均保持 1.0f 完全可用，可随时点击切换！
            holder.selectArea.setAlpha(1.0f);
            holder.selectArea.setOnClickListener(v -> selectProfile(item));
            holder.editButton.setOnClickListener(v -> openProfileEditor(item.id));
            holder.moreButton.setOnClickListener(v -> showProfileMenu(v, item));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        private int dpToPx(int dp) {
            return (int) (dp * getResources().getDisplayMetrics().density + 0.5f);
        }
    }

    private static final class ProfileViewHolder extends RecyclerView.ViewHolder {
        final com.google.android.material.card.MaterialCardView card;
        final View selectArea;
        final TextView name;
        final TextView summary;
        final TextView badge;
        final TextView subBadge;
        final TextView latencyBadge;
        final MaterialButton editButton;
        final View moreButton;

        ProfileViewHolder(@NonNull View itemView) {
            super(itemView);
            card = (com.google.android.material.card.MaterialCardView) itemView;
            selectArea = itemView.findViewById(R.id.profile_select_area);
            name = itemView.findViewById(R.id.text_profile_name);
            summary = itemView.findViewById(R.id.text_profile_summary);
            badge = itemView.findViewById(R.id.text_profile_badge);
            subBadge = itemView.findViewById(R.id.text_profile_sub_badge);
            latencyBadge = itemView.findViewById(R.id.text_profile_latency);
            editButton = itemView.findViewById(R.id.button_profile_edit);
            moreButton = itemView.findViewById(R.id.button_profile_more);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        CfOptimizer.setCallback(null);
    }
}
