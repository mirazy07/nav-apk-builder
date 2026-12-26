package com.mirazy.navbridge;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 借鉴 StopWatch AmapProbe.kt 中的 AmapScreenReader：
 * 作为「高德通知监听」之外的第二数据源——1.5 秒节流遍历 com.autonavi 前台/悬浮窗控件树，
 * 收集 text、contentDescription 与 viewIdResourceName（图标类 ImageView 靠资源 ID 也能识别转向），
 * 再交给 NavParser 统一解析并汇入镜像推送。
 */
public class AmapScreenReader extends AccessibilityService {
    public static volatile AmapScreenReader sInstance = null;
    public static volatile long lastReadTs = 0L;
    public static volatile int readCount = 0;
    public static volatile int parseHits = 0;
    public static volatile String screenDiag = "无障碍服务未连接（在系统设置开启「马里奥无障碍读屏」后自动运行）";
    public static volatile String lastRawSnippet = "";

    private long lastAtMs = 0L;
    private final List<String> out = new ArrayList<>();
    private int nodeBudget = 0;

    /** 由 BridgeService 镜像循环主动调用，不依赖 AccessibilityEvent 触发 */
    public static void scanNow() {
        if (!NavStore.mirrorAmapEnabled) return;  // 仅高德镜像导航时扫描，避免空耗电
        AmapScreenReader s = sInstance;
        if (s != null) s.scanActiveWindow();
    }

    /** 由 BridgeService 镜像循环主动调用，不依赖 AccessibilityEvent 触发 */
    public static void scanNow() {
        if (!NavStore.mirrorAmapEnabled) return;  // 仅高德镜像导航时扫描，避免空耗电
        AmapScreenReader s = sInstance;
        if (s != null) s.scanActiveWindow();
    }

    public static boolean isEnabledInSettings(Context c) {
        String v = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return v != null && v.contains(c.getPackageName() + "/");
    }

    public static String permStatus(Context c) {
        if (sInstance != null) {
            return "已连接运行中 · " + screenDiag + "（读屏 " + readCount + " 次 / 成功提取 " + parseHits + " 次）";
        }
        return (isEnabledInSettings(c) ? "系统已勾选，服务待系统拉起（可重进高德界面）" : "未开启权限")
                + " · 建议开启，前台导航时 1.5 秒读一次控件树";
    }

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
        screenDiag = "无障碍读屏已连接（" + new SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(new Date()) + "）";
        NavStore.screenDiag = screenDiag;
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        sInstance = null;
        screenDiag = "无障碍读屏已断开";
        NavStore.screenDiag = screenDiag;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        sInstance = null;
        super.onDestroy();
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null || e.getPackageName() == null) return;
        String pkg = e.getPackageName().toString();
        if (!pkg.startsWith("com.autonavi")) return;
        scanActiveWindow();
    }

    public void scanActiveWindow() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastAtMs < 1200L) return;
        lastAtMs = now;
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        boolean sysUiAdded = false;
        try {
            List<AccessibilityWindowInfo> wins = getWindows();
            if (wins != null) {
                for (AccessibilityWindowInfo w : wins) {
                    if (w == null) continue;
                    AccessibilityNodeInfo r = w.getRoot();
                    if (r == null) continue;
                    String wp = r.getPackageName() != null ? r.getPackageName().toString() : "";
                    if (wp.startsWith("com.autonavi")) {
                        roots.add(r);
                    } else if (wp.contains("systemui") && !sysUiAdded) {
                        // 高德导航迷你条「125米 + 转向」常驻 SystemUI 状态栏，是通知之外的关键数据源
                        roots.add(r);
                        sysUiAdded = true;
                    }
                }
            }
        } catch (Throwable ignored) {}
        if (roots.isEmpty()) {
            try {
                AccessibilityNodeInfo r = getRootInActiveWindow();
                if (r != null) roots.add(r);
            } catch (Throwable ignored) {}
        }
        if (roots.isEmpty()) return;

        out.clear();
        nodeBudget = 400;
        for (AccessibilityNodeInfo r : roots) walk(r, 0);
        if (out.isEmpty()) {
            screenDiag = "高德在前台但控件树无文本（可能为纯自绘图层，切换无障碍/通知双通道）";
            NavStore.screenDiag = screenDiag;
            return;
        }
        readCount++;
        lastReadTs = System.currentTimeMillis();
        StringBuilder joined = new StringBuilder();
        for (String s : out) {
            if (joined.length() > 0) joined.append(" | ");
            if (joined.length() > 1800) break;
            joined.append(s);
        }
        String raw = joined.toString();
        lastRawSnippet = raw.length() > 500 ? raw.substring(0, 500) : raw;

        try {
            NavParser.Result r = NavParser.parse("com.autonavi.minimap", raw);
            if (r != null && (r.turnKnown || r.distKnown || (r.road != null && r.road.length() > 0))) {
                r.pkg = "screen";
                r.raw = raw;
                r.ts = System.currentTimeMillis();
                NavStore.screenNav = r;
                NavStore.screenNavTs = r.ts;
                NavStore.screenRaw = raw;
                parseHits++;
                screenDiag = "刚读取 " + out.size() + " 个控件："
                        + (r.turnKnown ? r.turn + " " : "") + (r.distKnown ? r.dist + "米" : "")
                        + (r.road != null && r.road.length() > 0 ? " · " + r.road : "");
                NavStore.screenDiag = screenDiag;
            } else {
                screenDiag = "读到 " + out.size() + " 个控件但未识别出转向/距离（高德可能不在导航态）";
                NavStore.screenDiag = screenDiag;
            }
        } catch (Throwable t) {
            screenDiag = "读屏解析异常: " + t.getMessage();
            NavStore.screenDiag = screenDiag;
        }
    }

    private void walk(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 32 || nodeBudget <= 0 || out.size() >= 180) return;
        nodeBudget--;
        try {
            CharSequence tc = n.getText();
            CharSequence dc = n.getContentDescription();
            String t = tc != null ? tc.toString().trim() : "";
            String d = dc != null ? dc.toString().trim() : "";
            String id = null;
            String rid = n.getViewIdResourceName();
            if (rid != null) {
                int idx = rid.lastIndexOf(":id/");
                id = idx >= 0 ? rid.substring(idx + 4) : rid;
            }
            // 过滤掉无关的大段噪声（整段网页/歌词）或超长字符串
            if (t.length() > 120) t = t.substring(0, 120);
            if (d.length() > 80) d = d.substring(0, 80);
            boolean navHint = (t.length() > 0 && t.length() <= 40 && t.matches(".*\\d+\\s*(米|m|公里|km).*"));
            if (!navHint && t.length() > 40) t = "";
            boolean navHint = (t.length() > 0 && t.length() <= 40 && t.matches(".*\\d+\\s*(米|m|公里|km).*"));
            if (!navHint && t.length() > 40) t = "";
            boolean hasIdHint = id != null && (id.contains("turn") || id.contains("dist") || id.contains("navi")
                    || id.contains("arrow") || id.contains("dir") || id.contains("road") || id.contains("route"));
            if (t.length() > 0 || d.length() > 0 || (hasIdHint && id != null)) {
                StringBuilder b = new StringBuilder();
                if (id != null) b.append('[').append(id).append(']');
                if (t.length() > 0) b.append(t);
                if (d.length() > 0) b.append("（说明:").append(d).append("）");
                String s = b.toString().trim();
                // 过滤纯时钟/状态栏重复噪声不必要——NavParser 自己有广告过滤
                if (!TextUtils.isEmpty(s) && !out.contains(s)) out.add(s);
            }
            int cc = n.getChildCount();
            for (int i = 0; i < cc && nodeBudget > 0; i++) {
                AccessibilityNodeInfo ch = null;
                try { ch = n.getChild(i); } catch (Throwable ignored) {}
                if (ch != null) walk(ch, depth + 1);
            }
        } catch (Throwable ignored) {}
    }
}
