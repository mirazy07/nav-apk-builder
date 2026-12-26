package com.mirazy.navbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.ContactsContract;
import android.telephony.TelephonyManager;

/**
 * 借鉴 StopWatch CallWatcher.kt：监听手机来电广播，把来电号码/联系人推给副屏弹横幅提醒。
 * 权限：READ_PHONE_STATE（必需），READ_CALL_LOG（安卓 9+ 拿号码用，可选），READ_CONTACTS（查姓名，可选）。
 */
public class CallWatcher {
    public static volatile String statusText = "来电提醒未启动";
    private BroadcastReceiver receiver = null;

    public synchronized void start(Context c) {
        if (receiver != null) return;
        final Context app = c.getApplicationContext();
        if (app.checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            statusText = "未授予电话权限（在「副屏道具」里点开启来电提醒授权）";
            return;
        }
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (intent == null || !TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) return;
                String st = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
                if (TelephonyManager.EXTRA_STATE_RINGING.equals(st)) {
                    boolean en = app.getSharedPreferences("navbridge", 0).getBoolean("call_show", NavStore.callShowEnabled);
                    if (!en) return;
                    String num = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
                    String label = num != null && num.length() > 0 ? num : "未知号码";
                    String nm = lookupName(app, num);
                    NavStore.callBanner = (nm != null && nm.length() > 0 ? nm + " " : "") + label;
                    statusText = "正在来电：" + NavStore.callBanner;
                } else {
                    if (NavStore.callBanner.length() > 0) NavStore.callBanner = "";
                    statusText = "来电提醒监听中（接听/挂断已恢复副屏画面）";
                }
            }
        };
        try {
            IntentFilter f = new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(receiver, f);
            statusText = "来电提醒已开启（手机响铃时副屏顶部弹出来电横幅）";
        } catch (Throwable t) {
            statusText = "来电监听启动失败: " + t.getMessage();
        }
    }

    private static String lookupName(Context c, String num) {
        if (num == null || num.length() == 0) return null;
        if (c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
        Cursor cur = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num));
            cur = c.getContentResolver().query(uri, new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Throwable ignored) {} finally {
            if (cur != null) try { cur.close(); } catch (Throwable ignored) {}
        }
        return null;
    }
}
