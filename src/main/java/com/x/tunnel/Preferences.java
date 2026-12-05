/*
 ============================================================================
 Name        : Perferences.java
 Author      : hev <r@hev.cc>
 Copyright   : Copyright (c) 2023 xyz
 Description : Perferences
 ============================================================================
 */

package com.x.tunnel;

import java.util.Set;
import java.util.HashSet;
import android.content.Context;
import android.content.SharedPreferences;

public class Preferences
{
        public static final String PREFS_NAME = "SocksPrefs";
        public static final String SOCKS_ADDR = "SocksAddr";
        public static final String SOCKS_UDP_ADDR = "SocksUdpAddr";
        public static final String SOCKS_PORT = "SocksPort";
        public static final String SOCKS_USER = "SocksUser";
        public static final String SOCKS_PASS = "SocksPass";
        public static final String DNS_IPV4 = "DnsIpv4";
        public static final String DNS_IPV6 = "DnsIpv6";
        public static final String IPV4 = "Ipv4";
        public static final String IPV6 = "Ipv6";
        public static final String GLOBAL = "Global";
        public static final String UDP_IN_TCP = "UdpInTcp";
        public static final String REMOTE_DNS = "RemoteDNS";
        public static final String APPS = "Apps";
        public static final String ENABLE = "Enable";

        public static final String WSS_ADDR = "WssAddr";
        public static final String ECH_DNS = "EchDns";
        public static final String ECH_DOMAIN = "EchDomain";
        public static final String PREF_IP = "PrefIp";
        public static final String IPS_PREF = "IpsPref";
        public static final String UDP_BLOCK_PORTS = "UdpBlockPorts";
        public static final String INSECURE = "Insecure";
        public static final String TOKEN = "Token";
        public static final String WS_CONN = "WsConn";
        public static final String GLOBAL_WS_CONN = "GlobalWsConn";
        public static final String DISABLE_ECH = "DisableEch";
        
        public static final String CURRENT_PROFILE_ID = "CurrentProfileId";
        public static final String PROFILES = "Profiles";
        public static final String PROFILE_NAME_PREFIX = "ProfileName_";

        public static final String SUB_URL = "SubUrl";
        public static final String PROFILE_ORDER = "ProfileOrder";
        public static final String SUB_SYNC_INTERVAL = "SubSyncInterval";
        public static final String SUB_LAST_SYNC_TIME = "SubLastSyncTime";
        public static final String PROFILE_IS_SUB_PREFIX = "ProfileIsSub_";
        public static final String PROFILE_LATENCY_PREFIX = "ProfileLatency_";

        public static final String CF_OPT_ENABLED = "CfOptEnabled";
        public static final String CF_OPT_INTERVAL = "CfOptInterval";
        public static final String CF_OPT_APPLY_ALL = "CfOptApplyAll";
        public static final String CF_OPT_LAST_TIME = "CfOptLastTime";
        public static final String CF_OPT_TOP_IPS = "CfOptTopIps";
        /**
         * 展示专用：带落地 POP 标签的黄金 IP 串（如 172.64.53.1(NRT)）。
         * ★ 严禁用于连接参数或写入节点 ip —— 内核会把 "(NRT)" 当成域名解析，导致全线不可用。
         */
        public static final String CF_OPT_TOP_DISPLAY = "CfOptTopDisplay";
        public static final String CF_OPT_SUMMARY = "CfOptSummary";

        /* 本地可用 IP 池（按网络分区：wifi / sim1 / sim2，每池上限 50） */
        public static final String CF_POOL_PREFIX = "CfPool_";
        public static final String CF_POOL_TIME_PREFIX = "CfPoolTime_";
        public static final String CF_POOL_DATE_PREFIX = "CfPoolDate_";
        public static final int CF_POOL_CAPACITY = 200;

        /* ★ 每槽运营商偏好（老豆 2026-11-22 定式，三槽各记各的）：
           auto=自动识别 / telecom=电信(硬锁NRT段) / mobile=移动(硬锁HKG段) / other=其他。
           手动选定后无视本机落地检测结果，强行用所选运营商的锁定段集穷举优选。
           每槽还有一份自己攒的 colo 段集（落地验证命中累计），只增不减，可一键恢复出厂。 */
        public static final String SLOT_CARRIER_PREFIX = "SlotCarrier_";   // + slot
        public static final String SLOT_COLO_CIDRS_PREFIX = "SlotColoCIDRs_"; // + slot, CSV of /24
        public static final String SLOT_LOCK_ENABLE_PREFIX = "SlotLockEnable_"; // + slot, boolean
        /* ★ 每槽手动地域偏好（老豆 2026-12-01 定式）：
           auto=沿用运营商自动推断 / jp/hk/sg/us/kr/tw=手动指定落地入口区域。
           手动优先、自动兜底：非 auto 时覆盖运营商映射，直接按该区域的 colo 筛入口。 */
        public static final String SLOT_REGION_PREFIX = "SlotRegion_";   // + slot
        /* ★ 每槽最优 IP 缓存（老豆 2026-12-05 定式 · 切网秒切）：
           每个槽记住自己在自己网络下优选出的 Top IP 串 + 展示串 + 时间戳。
           切网时先读目标槽的缓存做秒级热切换（不断线），后台再真优选刷新。
           ★ 缓存只是「连接用的 IP 串」，绝不能把带 (NRT) 的展示串写进来。 */
        public static final String SLOT_TOP_IPS_PREFIX = "SlotTopIps_";    // + slot, CSV of best IPs
        public static final String SLOT_TOP_DISPLAY_PREFIX = "SlotTopDisplay_"; // + slot, 展示专用
        public static final String SLOT_TOP_TIME_PREFIX = "SlotTopTime_";  // + slot, 优选完成时间

        private SharedPreferences prefs;
        private String currentProfileId;

        public Preferences(Context context) {
                prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_MULTI_PROCESS);
                initProfiles();
        }

        private void initProfiles() {
            currentProfileId = prefs.getString(CURRENT_PROFILE_ID, null);
            Set<String> profiles = getProfileIds();
            if (profiles.isEmpty()) {
                addProfile("default", "默认节点");
                currentProfileId = "default";
                setCurrentProfileId(currentProfileId);
                return;
            }
            if (currentProfileId == null || !profiles.contains(currentProfileId)) {
                currentProfileId = profiles.iterator().next();
                setCurrentProfileId(currentProfileId);
            }
        }

        private String getKey(String key) {
            return getKey(key, currentProfileId);
        }

        private String getKey(String key, String profileId) {
            return key + "_" + profileId;
        }

        public Set<String> getProfileIds() {
            return prefs.getStringSet(PROFILES, new HashSet<String>());
        }
        
        public String getCurrentProfileId() {
            return currentProfileId;
        }

        public void setCurrentProfileId(String id) {
            this.currentProfileId = id;
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(CURRENT_PROFILE_ID, id);
            editor.commit();
        }

        public String getProfileName(String id) {
            if ("default".equals(id)) {
                return prefs.getString(PROFILE_NAME_PREFIX + "default", "默认节点");
            }
            return prefs.getString(PROFILE_NAME_PREFIX + id, "Node " + id);
        }

        public void setProfileName(String id, String name) {
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(PROFILE_NAME_PREFIX + id, name);
            editor.commit();
        }

        public boolean hasProfileName(String name, String excludeId) {
            if (name == null) {
                return false;
            }
            for (String id : getProfileIds()) {
                if (excludeId != null && excludeId.equals(id)) {
                    continue;
                }
                if (name.equals(getProfileName(id))) {
                    return true;
                }
            }
            return false;
        }

        public void addProfile(String id, String name) {
            Set<String> profiles = new HashSet<>(getProfileIds());
            profiles.add(id);
            
            SharedPreferences.Editor editor = prefs.edit();
            editor.putStringSet(PROFILES, profiles);
            editor.putString(PROFILE_NAME_PREFIX + id, name);
            editor.commit();
        }

        public void removeProfile(String id) {
            Set<String> profiles = new HashSet<>(getProfileIds());
            if (!profiles.contains(id)) return;

            profiles.remove(id);
            
            SharedPreferences.Editor editor = prefs.edit();
            editor.putStringSet(PROFILES, profiles);
            editor.remove(PROFILE_NAME_PREFIX + id);
            
            String[] keys = {WSS_ADDR, ECH_DNS, ECH_DOMAIN, PREF_IP, IPS_PREF, UDP_BLOCK_PORTS, INSECURE, TOKEN, WS_CONN, DISABLE_ECH};
            for (String k : keys) {
                editor.remove(k + "_" + id);
            }
            editor.remove(PROFILE_IS_SUB_PREFIX + id);
            editor.remove(PROFILE_LATENCY_PREFIX + id);
            editor.commit();

            java.util.List<String> order = getProfileOrder();
            if (order.remove(id)) {
                setProfileOrder(order);
            }
        }

        public void copyProfile(String fromId, String toId) {
            SharedPreferences.Editor editor = prefs.edit();
            editor.putString(WSS_ADDR + "_" + toId, prefs.getString(WSS_ADDR + "_" + fromId, ""));
            editor.putString(ECH_DNS + "_" + toId, prefs.getString(ECH_DNS + "_" + fromId, "https://doh.pub/dns-query"));
            editor.putString(ECH_DOMAIN + "_" + toId, prefs.getString(ECH_DOMAIN + "_" + fromId, "cloudflare-ech.com"));
            editor.putString(PREF_IP + "_" + toId, prefs.getString(PREF_IP + "_" + fromId, ""));
            editor.putString(IPS_PREF + "_" + toId, prefs.getString(IPS_PREF + "_" + fromId, ""));
            editor.putString(UDP_BLOCK_PORTS + "_" + toId, prefs.getString(UDP_BLOCK_PORTS + "_" + fromId, "443"));
            editor.putBoolean(INSECURE + "_" + toId, prefs.getBoolean(INSECURE + "_" + fromId, false));
            editor.putString(TOKEN + "_" + toId, prefs.getString(TOKEN + "_" + fromId, ""));
            editor.putInt(WS_CONN + "_" + toId, prefs.getInt(WS_CONN + "_" + fromId, 3));
            editor.putBoolean(DISABLE_ECH + "_" + toId, prefs.getBoolean(DISABLE_ECH + "_" + fromId, false));
            editor.commit();
        }

        public String getSocksAddress() {
                return "0.0.0.0";
        }

    public String getSocksUdpAddress() { return ""; }
    public void setSocksUdpAddress(String addr) { }

	public int getSocksPort() {
		return 1080;
	}

	public void setSocksPort(int port) {
	}

    public String getSocksUsername() { return ""; }
    public void setSocksUsername(String user) { }

    public String getSocksPassword() { return ""; }
    public void setSocksPassword(String pass) { }

    public String getDnsIpv4() { return ""; }
    public void setDnsIpv4(String addr) { }

    public String getDnsIpv6() { return ""; }
    public void setDnsIpv6(String addr) { }

	public String getMappedDns() {
		return "198.18.0.2";
	}

    public boolean getUdpInTcp() { return false; }
    public void setUdpInTcp(boolean enable) { }

    public boolean getRemoteDns() { return true; }
    public void setRemoteDns(boolean enable) { }

	public boolean getIpv4() {
		return true;
	}

	public void setIpv4(boolean enable) {
	}

	public boolean getIpv6() {
		return true;
	}

	public void setIpv6(boolean enable) {
	}

    public boolean getGlobal() { return prefs.getBoolean(GLOBAL, true); }

	public void setGlobal(boolean enable) {
		SharedPreferences.Editor editor = prefs.edit();
		editor.putBoolean(GLOBAL, enable);
		editor.commit();
	}

	public Set<String> getApps() {
		return prefs.getStringSet(APPS, new HashSet<String>());
	}

	public void setApps(Set<String> apps) {
		SharedPreferences.Editor editor = prefs.edit();
		editor.putStringSet(APPS, apps);
		editor.commit();
	}

	public boolean getEnable() {
		return prefs.getBoolean(ENABLE, false);
	}

	public void setEnable(boolean enable) {
		SharedPreferences.Editor editor = prefs.edit();
		editor.putBoolean(ENABLE, enable);
		editor.commit();
	}

	public int getTunnelMtu() {
		return 8500;
	}

	public String getTunnelIpv4Address() {
		return "198.18.0.1";
	}

	public int getTunnelIpv4Prefix() {
		return 32;
	}

	public String getTunnelIpv6Address() {
		return "fc00::1";
	}

	public int getTunnelIpv6Prefix() {
		return 128;
	}

        public int getTaskStackSize() {
                return 81920;
        }

        public String getWssAddr() {
                return prefs.getString(getKey(WSS_ADDR), "");
        }

        public String getWssAddr(String profileId) {
                return prefs.getString(getKey(WSS_ADDR, profileId), "");
        }

        public void setWssAddr(String addr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(WSS_ADDR), addr);
                editor.commit();
        }

        public void setWssAddr(String profileId, String addr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(WSS_ADDR, profileId), addr);
                editor.commit();
        }

        public String getEchDns() {
                return prefs.getString(getKey(ECH_DNS), "https://doh.pub/dns-query");
        }

        public String getEchDns(String profileId) {
                return prefs.getString(getKey(ECH_DNS, profileId), "https://doh.pub/dns-query");
        }

        public void setEchDns(String addr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(ECH_DNS), addr);
                editor.commit();
        }

        public void setEchDns(String profileId, String addr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(ECH_DNS, profileId), addr);
                editor.commit();
        }

        public String getEchDomain() {
                return prefs.getString(getKey(ECH_DOMAIN), "cloudflare-ech.com");
        }

        public String getEchDomain(String profileId) {
                return prefs.getString(getKey(ECH_DOMAIN, profileId), "cloudflare-ech.com");
        }

        public void setEchDomain(String d) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(ECH_DOMAIN), d);
                editor.commit();
        }

        public void setEchDomain(String profileId, String d) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(ECH_DOMAIN, profileId), d);
                editor.commit();
        }

        /**
         * 最后一道闸门：节点 IP 串是要直接交给内核的连接地址。
         * 剥掉 "(NRT)" 这类人类可读标签——CF 入口是裸 IPv4，出现括号一定是脏数据，
         * 原样交给内核只会得到 "lookup 1.2.3.4(NRT): no such host"，全线不可用。
         * 正常串里没有 '('，直接原样返回，零额外开销。
         */
        private static String sanitizeIps(String s) {
                if (s == null || s.indexOf('(') < 0) return s;
                StringBuilder b = new StringBuilder(s.length());
                for (int i = 0; i < s.length(); i++) {
                        char c = s.charAt(i);
                        if (c == '(') {
                                while (i < s.length() && s.charAt(i) != ')') i++;
                                continue;
                        }
                        b.append(c);
                }
                return b.toString().replace(", ", ",").replace(" ,", ",").trim();
        }

        public String getPrefIp() { return sanitizeIps(prefs.getString(getKey(PREF_IP), "")); }

        public String getPrefIp(String profileId) { return sanitizeIps(prefs.getString(getKey(PREF_IP, profileId), "")); }

        public void setPrefIp(String ip) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(PREF_IP), ip);
                editor.commit();
        }

        public void setPrefIp(String profileId, String ip) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(PREF_IP, profileId), ip);
                editor.commit();
        }

        public String getIpsPref() { return prefs.getString(getKey(IPS_PREF), ""); }

        public String getIpsPref(String profileId) { return prefs.getString(getKey(IPS_PREF, profileId), ""); }

        public void setIpsPref(String ips) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(IPS_PREF), ips);
                editor.commit();
        }

        public void setIpsPref(String profileId, String ips) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(IPS_PREF, profileId), ips);
                editor.commit();
        }

        public String getUdpBlockPorts() {
                return prefs.getString(getKey(UDP_BLOCK_PORTS), "443");
        }

        public String getUdpBlockPorts(String profileId) {
                return prefs.getString(getKey(UDP_BLOCK_PORTS, profileId), "443");
        }

        public void setUdpBlockPorts(String ports) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(UDP_BLOCK_PORTS), ports);
                editor.commit();
        }

        public void setUdpBlockPorts(String profileId, String ports) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(UDP_BLOCK_PORTS, profileId), ports);
                editor.commit();
        }

        public boolean getInsecure() {
                return prefs.getBoolean(getKey(INSECURE), false);
        }

        public boolean getInsecure(String profileId) {
                return prefs.getBoolean(getKey(INSECURE, profileId), false);
        }

        public void setInsecure(boolean enable) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(getKey(INSECURE), enable);
                editor.commit();
        }

        public void setInsecure(String profileId, boolean enable) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(getKey(INSECURE, profileId), enable);
                editor.commit();
        }

        public String getToken() { return prefs.getString(getKey(TOKEN), ""); }

        public String getToken(String profileId) { return prefs.getString(getKey(TOKEN, profileId), ""); }

        public void setToken(String t) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(TOKEN), t);
                editor.commit();
        }

        public void setToken(String profileId, String t) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(getKey(TOKEN, profileId), t);
                editor.commit();
        }

        public int getWsConn() {
                return prefs.getInt(getKey(WS_CONN), getGlobalWsConn());
        }

        public int getWsConn(String profileId) {
                return prefs.getInt(getKey(WS_CONN, profileId), getGlobalWsConn());
        }

        public int getGlobalWsConn() {
                return prefs.getInt(GLOBAL_WS_CONN, 3);
        }

        public void setGlobalWsConn(int n) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(GLOBAL_WS_CONN, clampWsConn(n));
                editor.commit();
        }

        public boolean hasCustomGlobalWsConn() {
                return prefs.contains(GLOBAL_WS_CONN);
        }

        public int clampWsConn(int n) {
                if (n < 1) return 1;
                if (n > 32) return 32;
                return n;
        }

        public void setWsConn(int n) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(getKey(WS_CONN), n);
                editor.commit();
        }

        public void setWsConn(String profileId, int n) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(getKey(WS_CONN, profileId), n);
                editor.commit();
        }

        public boolean getDisableEch() {
                return prefs.getBoolean(getKey(DISABLE_ECH), false);
        }

        public boolean getDisableEch(String profileId) {
                return prefs.getBoolean(getKey(DISABLE_ECH, profileId), false);
        }

        public void setDisableEch(boolean disable) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(getKey(DISABLE_ECH), disable);
                editor.commit();
        }

        public void setDisableEch(String profileId, boolean disable) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(getKey(DISABLE_ECH, profileId), disable);
                editor.commit();
        }

        // ================= 订阅相关配置 =================
        public String getSubUrl() {
                return prefs.getString(SUB_URL, "");
        }

        public void setSubUrl(String url) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(SUB_URL, url);
                editor.commit();
        }

        // ================= 本地动态优选 IP (小羊算法) =================
        public boolean getCfOptEnabled() {
                return prefs.getBoolean(CF_OPT_ENABLED, true);
        }

        public void setCfOptEnabled(boolean enabled) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(CF_OPT_ENABLED, enabled);
                editor.commit();
        }

        /**
         * 优选周期（分钟）。取值约定见 {@code CfOptimizer}：
         *   -1 = 自适应模式（推荐，只靠启动 + 切网触发）
         *   -2 = 仅手动触发
         *   正数 = 每 N 分钟后台巡检一次（60 / 360）
         *
         * ★ 默认值从 60 改为 -1：v2.10.11 之前这个值存了却没人读，
         *   老用户机器上可能残留 60（当年下拉框默认值）。如果默认仍给 60，
         *   新装用户会莫名进入"1 小时巡检"，而他们从没主动选过。
         *   自适应模式是新装用户最省电、最不容易出意外的起点。
         */
        public int getCfOptInterval() {
                return prefs.getInt(CF_OPT_INTERVAL, -1);
        }

        public void setCfOptInterval(int intervalMinutes) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(CF_OPT_INTERVAL, intervalMinutes);
                editor.commit();
        }

        public boolean getCfOptApplyAll() {
                return prefs.getBoolean(CF_OPT_APPLY_ALL, true);
        }

        public void setCfOptApplyAll(boolean applyAll) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(CF_OPT_APPLY_ALL, applyAll);
                editor.commit();
        }

        public String getCfOptLastTime() {
                return prefs.getString(CF_OPT_LAST_TIME, "");
        }

        public void setCfOptLastTime(String timeStr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_OPT_LAST_TIME, timeStr);
                editor.commit();
        }

        public String getCfOptTopIps() {
                return prefs.getString(CF_OPT_TOP_IPS, "");
        }

        public void setCfOptTopIps(String ips) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_OPT_TOP_IPS, ips);
                editor.commit();
        }

        /** 展示专用（带区域标签），只给界面读，绝不能喂给内核 */
        public String getCfOptTopDisplay() {
                return prefs.getString(CF_OPT_TOP_DISPLAY, "");
        }

        public void setCfOptTopDisplay(String display) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_OPT_TOP_DISPLAY, display);
                editor.commit();
        }

        /** 线路运营商（决定段池去哪个区域取 IP），仅供界面展示 */
        public String getWanCarrier() {
                return prefs.getString("WanCarrier", "");
        }

        public void setWanCarrier(String carrier) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString("WanCarrier", carrier == null ? "" : carrier);
                editor.commit();
        }

        public String getCfOptSummary() {
                return prefs.getString(CF_OPT_SUMMARY, "");
        }

        public void setCfOptSummary(String summary) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_OPT_SUMMARY, summary);
                editor.commit();
        }

        // ================= 本地可用 IP 池（三网络分区） =================
        /** 读取某个网络分区的 IP 池（逗号分隔，按优先级从前到后）。 */
        public String getCfPool(String slot) {
                return prefs.getString(CF_POOL_PREFIX + slot, "");
        }

        public void setCfPool(String slot, String ipsCsv) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_POOL_PREFIX + slot, ipsCsv);
                editor.commit();
        }

        /** 某分区的 IP 池最近一次更新时间（展示用）。 */
        public String getCfPoolTime(String slot) {
                return prefs.getString(CF_POOL_TIME_PREFIX + slot, "");
        }

        public void setCfPoolTime(String slot, String timeStr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_POOL_TIME_PREFIX + slot, timeStr);
                editor.commit();
        }

        /** 某分区最近一次更新日期（yyyy-MM-dd），用于「每天首次启动自动更新」判定。 */
        public String getCfPoolDate(String slot) {
                return prefs.getString(CF_POOL_DATE_PREFIX + slot, "");
        }

        public void setCfPoolDate(String slot, String dateStr) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(CF_POOL_DATE_PREFIX + slot, dateStr);
                editor.commit();
        }

        public int getSubSyncInterval() {
                return prefs.getInt(SUB_SYNC_INTERVAL, SubConfig.INTERVAL_ON_LAUNCH);
        }

        public void setSubSyncInterval(int interval) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(SUB_SYNC_INTERVAL, interval);
                editor.commit();
        }

        public long getSubLastSyncTime() {
                return prefs.getLong(SUB_LAST_SYNC_TIME, 0);
        }

        public void setSubLastSyncTime(long time) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putLong(SUB_LAST_SYNC_TIME, time);
                editor.commit();
        }

        public boolean isSubProfile(String profileId) {
                return prefs.getBoolean(PROFILE_IS_SUB_PREFIX + profileId, false);
        }

        public void setProfileIsSub(String profileId, boolean isSub) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putBoolean(PROFILE_IS_SUB_PREFIX + profileId, isSub);
                editor.commit();
        }

        public int clearAllSubProfiles() {
                Set<String> allIds = new HashSet<>(getProfileIds());
                int count = 0;
                for (String id : allIds) {
                        if (isSubProfile(id)) {
                                removeProfile(id);
                                count++;
                        }
                }
                if (getProfileIds().isEmpty()) {
                        addProfile("default", "默认节点");
                        setCurrentProfileId("default");
                } else if (!getProfileIds().contains(getCurrentProfileId())) {
                        setCurrentProfileId(getProfileIds().iterator().next());
                }

                java.util.List<String> order = getProfileOrder();
                order.retainAll(getProfileIds());
                setProfileOrder(order);

                return count;
        }

        public java.util.List<String> getProfileOrder() {
                String json = prefs.getString(PROFILE_ORDER, null);
                java.util.List<String> order = new java.util.ArrayList<>();
                if (json != null && !json.trim().isEmpty()) {
                        try {
                                org.json.JSONArray arr = new org.json.JSONArray(json);
                                for (int i = 0; i < arr.length(); i++) {
                                        order.add(arr.getString(i));
                                }
                        } catch (Exception ignored) {}
                }
                return order;
        }

        public void setProfileOrder(java.util.List<String> order) {
                org.json.JSONArray arr = new org.json.JSONArray();
                if (order != null) {
                        for (String id : order) {
                                if (id != null && !id.trim().isEmpty()) {
                                        arr.put(id);
                                }
                        }
                }
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(PROFILE_ORDER, arr.toString());
                editor.apply();
        }

        public int getSubProfileCount() {
                int count = 0;
                for (String id : getProfileIds()) {
                        if (isSubProfile(id)) count++;
                }
                return count;
        }

        public int getProfileLatency(String profileId) {
                return prefs.getInt(PROFILE_LATENCY_PREFIX + profileId, 0);
        }

        public void setProfileLatency(String profileId, int latency) {
                SharedPreferences.Editor editor = prefs.edit();
                editor.putInt(PROFILE_LATENCY_PREFIX + profileId, latency);
                editor.apply();
        }

        // ================= 每槽运营商偏好 + colo 段集（老豆 2026-11-22 锁定段方案） =================
        /** 运营商偏好：auto（默认）/ telecom / mobile / other */
        public String getSlotCarrier(String slot) {
                return prefs.getString(SLOT_CARRIER_PREFIX + slot, "auto");
        }

        public void setSlotCarrier(String slot, String carrier) {
                prefs.edit().putString(SLOT_CARRIER_PREFIX + slot, carrier == null ? "auto" : carrier).commit();
        }

        /** 每槽手动落地地域：auto（默认，沿用运营商推断）/ jp / hk / sg / us / kr / tw */
        public String getSlotRegion(String slot) {
                return prefs.getString(SLOT_REGION_PREFIX + slot, "auto");
        }

        public void setSlotRegion(String slot, String region) {
                prefs.edit().putString(SLOT_REGION_PREFIX + slot, region == null ? "auto" : region).commit();
        }

        // ============ 每槽最优 IP 缓存（切网秒切用，老豆 2026-12-05） ============
        /** 该槽上次优选出的 Top IP 串（纯 IP/逗号，直接可喂内核；空=该槽从没优选过） */
        public String getSlotTopIps(String slot) {
                return prefs.getString(SLOT_TOP_IPS_PREFIX + slot, "");
        }

        /** 展示专用（带区域标签），只给界面读，绝不能喂给内核 */
        public String getSlotTopDisplay(String slot) {
                return prefs.getString(SLOT_TOP_DISPLAY_PREFIX + slot, "");
        }

        public String getSlotTopTime(String slot) {
                return prefs.getString(SLOT_TOP_TIME_PREFIX + slot, "");
        }

        /** 保存某槽这一轮的优选成果，供下次切到该槽时秒切 */
        public void setSlotTopResult(String slot, String ips, String display, String timeStr) {
                SharedPreferences.Editor e = prefs.edit();
                e.putString(SLOT_TOP_IPS_PREFIX + slot, ips == null ? "" : ips);
                e.putString(SLOT_TOP_DISPLAY_PREFIX + slot, display == null ? "" : display);
                e.putString(SLOT_TOP_TIME_PREFIX + slot, timeStr == null ? "" : timeStr);
                e.commit();
        }

        /** 是否启用锁定段优选（关闭则走原来的自动检测+区域兜底） */
        public boolean getSlotLockEnable(String slot) {
                return prefs.getBoolean(SLOT_LOCK_ENABLE_PREFIX + slot, false);
        }

        public void setSlotLockEnable(String slot, boolean enable) {
                prefs.edit().putBoolean(SLOT_LOCK_ENABLE_PREFIX + slot, enable).commit();
        }

        /** 该槽自己攒的 colo 段集（逗号分隔的 /24）；空=还没有自动积累，用种子段 */
        public String getSlotColoCidrs(String slot) {
                return prefs.getString(SLOT_COLO_CIDRS_PREFIX + slot, "");
        }

        public void setSlotColoCidrs(String slot, String cidrsCsv) {
                prefs.edit().putString(SLOT_COLO_CIDRS_PREFIX + slot, cidrsCsv == null ? "" : cidrsCsv).commit();
        }

        /** 恢复出厂：清掉某槽的运营商偏好与自攒 colo 段集 */
        public void resetSlotLock(String slot) {
                SharedPreferences.Editor e = prefs.edit();
                e.remove(SLOT_CARRIER_PREFIX + slot);
                e.remove(SLOT_LOCK_ENABLE_PREFIX + slot);
                e.remove(SLOT_COLO_CIDRS_PREFIX + slot);
                e.remove(SLOT_REGION_PREFIX + slot);
                e.remove(SLOT_TOP_IPS_PREFIX + slot);
                e.remove(SLOT_TOP_DISPLAY_PREFIX + slot);
                e.remove(SLOT_TOP_TIME_PREFIX + slot);
                e.commit();
        }
}
