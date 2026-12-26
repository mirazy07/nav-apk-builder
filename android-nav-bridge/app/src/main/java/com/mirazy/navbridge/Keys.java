package com.mirazy.navbridge;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;

import com.amap.api.location.AMapLocationClient;
import com.amap.api.maps.MapsInitializer;
import com.amap.api.services.core.ServiceSettings;

import java.lang.reflect.Method;
import java.security.MessageDigest;

/**
 * 借鉴 StopWatch Keys.kt：内嵌高德 SDK 的「Android 平台 Key」由用户在 App 里填写并保存在手机，
 * 不在包里硬编码任何 Key。与「Web 服务 Key」（REST 搜索/算路用的 amap_key）分开存，互不污染。
 */
public final class Keys {
    public static final String FIXED_PKG = "com.mirazy.navbridge";
    public static final String EXPECTED_SHA1 = "33:B1:59:9C:CF:3E:B9:01:8E:33:E5:6C:BD:E4:FF:E3:A7:40:F8:A5";

    private static final String PREFS = "keys";
    private static final String K_SDK = "amap_sdk_android_key";

    public static volatile String appliedAmap = "";
    public static volatile String applyInfo = "尚未初始化高德 SDK Key";
    public static volatile String sdkInitDetail = "";

    private Keys() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String userSdkKey(Context c) {
        return prefs(c).getString(K_SDK, "").trim();
    }

    public static String sdkKey(Context c) {
        String k = userSdkKey(c);
        return k.length() > 0 ? k : "";
    }

    public static boolean hasSdkKey(Context c) {
        return sdkKey(c).length() > 0;
    }

    public static String mask(String k) {
        if (k == null || k.length() == 0) return "未填写";
        if (k.length() <= 10) return "已填写";
        return "已填 " + k.substring(0, 4) + "…" + k.substring(k.length() - 4);
    }

    /** 返回 true 表示 Key 发生变化、建议重启 App 让所有高德子 SDK 干净生效 */
    public static boolean saveSdkKey(Context c, String k) {
        String old = sdkKey(c);
        prefs(c).edit().putString(K_SDK, k == null ? "" : k.trim()).apply();
        return !sdkKey(c).equals(old);
    }

    /** 在任何高德 SDK 调用之前执行。反射兼容部分子模块缺失，不抛异常不闪退。 */
    public static synchronized void apply(Context c) {
        Context app = c.getApplicationContext();
        String k = sdkKey(app);
        appliedAmap = k;
        StringBuilder ok = new StringBuilder(), bad = new StringBuilder();
        if (k.length() == 0) {
            applyInfo = "高德 Android Key 未填写（内嵌地图/SDK算路未激活，免Key算路与高德App镜像仍可用）";
            return;
        }
        try { MapsInitializer.setApiKey(k); MapsInitializer.initialize(app); ok.append("地图 "); }
        catch (Throwable t) { bad.append("地图:").append(t.getClass().getSimpleName()).append(' '); }
        try { AMapLocationClient.setApiKey(k); ok.append("定位 "); }
        catch (Throwable t) { bad.append("定位 ").append(t.getClass().getSimpleName()).append(' '); }
        try { ServiceSettings.updatePrivacyShow(app, true, true); ServiceSettings.updatePrivacyAgree(app, true); } catch (Throwable ignored) {}
        try { ServiceSettings.getInstance().setApiKey(k); ok.append("搜索 "); }
        catch (Throwable t) { bad.append("搜索 ").append(t.getClass().getSimpleName()).append(' '); }
        try {
            Class<?> cls = Class.forName("com.amap.api.navi.AMapNavi");
            Method m = cls.getMethod("setApiKey", Context.class, String.class);
            m.invoke(null, app, k);
            ok.append("导航");
        } catch (Throwable t) {
            bad.append("导航:").append(t.getClass().getSimpleName());
        }
        applyInfo = "Android Key " + mask(k) + " 已交给【" + ok.toString().trim() + "】"
                + (bad.length() > 0 ? "；未生效：" + bad.toString() : "");
    }

    public static String signSha1(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            byte[] sigBytes = null;
            if (Build.VERSION.SDK_INT >= 28) {
                android.content.pm.PackageInfo info = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
                if (info.signingInfo != null && info.signingInfo.getApkContentsSigners() != null
                        && info.signingInfo.getApkContentsSigners().length > 0) {
                    sigBytes = info.signingInfo.getApkContentsSigners()[0].toByteArray();
                }
            } else {
                android.content.pm.PackageInfo info = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNATURES);
                if (info.signatures != null && info.signatures.length > 0) sigBytes = info.signatures[0].toByteArray();
            }
            if (sigBytes == null) return "读不到";
            byte[] dg = MessageDigest.getInstance("SHA1").digest(sigBytes);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < dg.length; i++) {
                if (i > 0) sb.append(':');
                String h = Integer.toHexString(dg[i] & 0xff).toUpperCase();
                if (h.length() < 2) sb.append('0');
                sb.append(h);
            }
            return sb.toString();
        } catch (Exception e) {
            return "读不到(" + e.getClass().getSimpleName() + ")";
        }
    }

    public static void restartApp(Activity a) {
        Intent launch = a.getPackageManager().getLaunchIntentForPackage(a.getPackageName());
        if (launch == null) return;
        Intent i = Intent.makeRestartActivityTask(launch.getComponent());
        a.startActivity(i);
        Runtime.getRuntime().exit(0);
    }
}
