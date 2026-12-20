package com.x.tunnel;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 第三方优选种子池（老豆 2026-12-20）。
 *
 * <p>名单放在服务器 {@code https://cc.meetmeag.com/3rdoptip.txt}：一行一个 IPv4，
 * {@code #} 开头为注释。每次优选前后台拉取最新名单，写进本地缓存
 * {@code cf_3rd_seed.txt}，再合并进候选集一起测。拉不到（无网/服务器挂）时
 * 继续用上次缓存；缓存也没有就返回空表，完全不影响原有段池/锁定段/兜底逻辑。
 *
 * <p>名单增删只需改服务器文件，客户端不用更新。文件格式与 Windows 端
 * {@code cf_3rd_seed.txt} 一致，方便两边互拷。
 */
public class ThirdPartySeed {
    private static final String TAG = "ThirdPartySeed";
    public static final int MAX = 200;
    public static final String URL = "https://cc.meetmeag.com/3rdoptip.txt";
    private static final int TIMEOUT_MS = 4000;

    private static File file(Context ctx) {
        return new File(ctx.getFilesDir(), "cf_3rd_seed.txt");
    }

    /** 读本地缓存（最常用的是优选合并时调这个）。 */
    public static synchronized List<String> load(Context ctx) {
        List<String> out = new ArrayList<>();
        File f = file(ctx);
        if (!f.exists()) return out;
        FileInputStream in = null;
        try {
            in = new FileInputStream(f);
            BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String ip = line.trim();
                if (!ip.isEmpty() && !ip.startsWith("#")
                        && ip.length() >= 7 && ip.indexOf('.') > 0
                        && !out.contains(ip)) {
                    out.add(ip);
                    if (out.size() >= MAX) break;
                }
            }
            br.close();
        } catch (Throwable t) {
            Log.w(TAG, "读第三方种子缓存失败: " + t.getMessage());
        } finally {
            try { if (in != null) in.close(); } catch (Throwable ignored) { }
        }
        Log.i(TAG, "第三方种子缓存: " + out.size() + " 个");
        return out;
    }

    /**
     * 后台线程调用：拉远程名单 → 写缓存 → 返回本次名单。
     * 拉取失败返回空表（调用方应回退到 load 的缓存结果）。
     */
    public static synchronized List<String> refresh(Context ctx) {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(URL).openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "PAT-ThirdPartySeed/1.0");
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Log.w(TAG, "拉第三方名单失败: HTTP " + code);
                return out;
            }
            BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            String line;
            while ((line = br.readLine()) != null) {
                String ip = line.trim();
                if (!ip.isEmpty() && !ip.startsWith("#")
                        && ip.length() >= 7 && ip.indexOf('.') > 0
                        && !out.contains(ip)) {
                    out.add(ip);
                    if (out.size() >= MAX) break;
                }
            }
            br.close();
        } catch (Throwable t) {
            Log.w(TAG, "拉第三方名单失败: " + t.getMessage());
            return out;
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (out.isEmpty()) return out;
        save(ctx, out);
        Log.i(TAG, "第三方种子已刷新: " + out.size() + " 个（" + URL + "）");
        return out;
    }

    private static void save(Context ctx, List<String> list) {
        FileOutputStream os = null;
        try {
            os = new FileOutputStream(file(ctx));
            for (String ip : list) {
                os.write((ip + "\n").getBytes("UTF-8"));
            }
            os.flush();
        } catch (Throwable t) {
            Log.w(TAG, "写第三方种子缓存失败: " + t.getMessage());
        } finally {
            try { if (os != null) os.close(); } catch (Throwable ignored) { }
        }
    }
}
