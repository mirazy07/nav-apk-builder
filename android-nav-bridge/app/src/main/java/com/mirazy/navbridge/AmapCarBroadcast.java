package com.mirazy.navbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;

import java.util.Set;

/**
 * 借鉴 StopWatch AmapProbe.kt 第三条来源：高德车机版标准广播 AUTONAVI_STANDARD_BROADCAST_SEND。
 * 免权限接收。手机版高德通常不发这个广播（装了高德车机版的设备上会自动激活），收不到不影响其它通道。
 */
public class AmapCarBroadcast extends BroadcastReceiver {
    public static volatile int bcCount = 0;
    public static volatile long lastBcTs = 0L;
    public static volatile String bcDiag = "未收到车机版广播（普通手机版高德不发此广播，仅装了高德车机版时生效）";
    private BroadcastReceiver receiver = null;

    public synchronized void start(Context c) {
        if (receiver != null) return;
        final Context app = c.getApplicationContext();
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent i) {
                handleIntent(i);
            }
        };
        try {
            IntentFilter f = new IntentFilter("AUTONAVI_STANDARD_BROADCAST_SEND");
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, f, Context.RECEIVER_EXPORTED);
            else app.registerReceiver(receiver, f);
            bcDiag = "广播监听已注册（等待 AUTONAVI_STANDARD_BROADCAST_SEND）";
        } catch (Throwable t) {
            bcDiag = "注册失败: " + t.getMessage();
        }
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        Bundle ex = i.getExtras();
        if (ex == null) return;
        bcCount++;
        lastBcTs = System.currentTimeMillis();
        Object kt = ex.get("KEY_TYPE");
        // KEY_TYPE 常见：10001=开始导航/路线, 10002=结束导航, 10017=巡航/信息更新（各车机版本略有差异），全部内容交给 NavParser 试解析
        StringBuilder sb = new StringBuilder();
        Set<String> keys = ex.keySet();
        for (String k : keys) {
            Object v = ex.get(k);
            if (v instanceof String || v instanceof Integer || v instanceof Long || v instanceof Float) {
                String sv = String.valueOf(v);
                if (k.contains("ROAD") || k.contains("DISTANCE") || k.contains("REMAIN") || sv.contains("米") || sv.contains("公里")) {
                    sb.append(k).append(' ').append(sv).append(' ');
                }
            }
        }
        // 常见标准键直接拼装（不同车机固件键名有差异时上面的全量扫描也能兜住）
        String nextRoad = ex.getString("NEXT_ROAD_NAME", "");
        String nextSegDist = String.valueOf(ex.get("SEG_REMAIN_DISTANCE"));
        StringBuilder text = new StringBuilder();
        if (nextSegDist.matches("\\d+")) text.append("前方").append(nextSegDist).append("米 ");
        if (nextRoad.length() > 0) text.append("进入").append(nextRoad);
        if (text.length() == 0) text = new StringBuilder(sb.toString());
        String raw = text.toString().trim();
        if (raw.length() > 0) {
            NavParser.Result r = NavParser.parse("com.autonavi.amapauto", raw);
            if (r != null && (r.turnKnown || r.distKnown || (r.road != null && r.road.length() > 0))) {
                r.pkg = "carbc";
                r.raw = raw;
                r.ts = System.currentTimeMillis();
                NavStore.carBcNav = r;
                NavStore.carBcTs = r.ts;
                bcDiag = "已接收车机广播 KEY_TYPE=" + kt + " · 解析出 " + (r.turnKnown ? r.turn + " " : "")
                        + (r.distKnown ? r.dist + "米 " : "") + (r.road != null ? r.road : "");
                NavStore.screenDiag = NavStore.screenDiag; // 保持兼容
                return;
            }
        }
        bcDiag = "收到车机广播 KEY_TYPE=" + kt + "（extras " + keys.size() + " 项，非转向包）";
    }
}
