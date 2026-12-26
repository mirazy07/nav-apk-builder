package com.mirazy.navbridge;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashSet;
import java.util.Set;

public class NavNotificationListener extends NotificationListenerService {
    private static volatile NavNotificationListener sInstance = null;
    private static volatile long sLastMediaNotifPushMs = 0L;
    private static volatile long sLastMusSvcWakeMs = 0L;

    /** 无需预先匹配 musicPkg 的媒体通知元数据抓取（解决 MediaSession 未就绪时的鸡生蛋问题） */
    private void captureMediaLoose(StatusBarNotification sbn, Notification n, long now) {
        Bundle ex = n.extras;
        if (ex == null) return;
        CharSequence t = ex.getCharSequence(Notification.EXTRA_TITLE);
        String title = t != null ? t.toString().trim() : "";
        if (title.length() > 0) {
            NavStore.notifMediaTitle = title;
            NavStore.notifMediaTs = now;
        }
        CharSequence a = ex.getCharSequence(Notification.EXTRA_SUB_TEXT);
        if (a == null) a = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (a != null) {
            String art = a.toString().trim();
            if (art.length() > 0 && !art.equals(title) && art.length() < 60) NavStore.notifMediaArtist = art;
        }
        android.graphics.Bitmap bmp = null;
        Object pic = ex.get(Notification.EXTRA_PICTURE);
        if (pic instanceof android.graphics.Bitmap) bmp = (android.graphics.Bitmap) pic;
        if (bmp == null) {
            try {
                android.graphics.drawable.Drawable d = n.getLargeIcon() != null ? n.getLargeIcon().loadDrawable(this) : null;
                if (d instanceof android.graphics.drawable.BitmapDrawable) bmp = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            } catch (Throwable ignored) {}
        }
        if (bmp != null && bmp.getWidth() > 32) {
            NavStore.notifCover = bmp;
            NavStore.notifCoverTs = now;
        }
    }
    private static volatile long sLastMediaNotifPushMs = 0L;
    private static volatile long sLastMusSvcWakeMs = 0L;

    /** 无需预先匹配 musicPkg 的媒体通知元数据抓取（解决 MediaSession 未就绪时的鸡生蛋问题） */
    private void captureMediaLoose(StatusBarNotification sbn, Notification n, long now) {
        Bundle ex = n.extras;
        if (ex == null) return;
        CharSequence t = ex.getCharSequence(Notification.EXTRA_TITLE);
        String title = t != null ? t.toString().trim() : "";
        if (title.length() > 0) {
            NavStore.notifMediaTitle = title;
            NavStore.notifMediaTs = now;
        }
        CharSequence a = ex.getCharSequence(Notification.EXTRA_SUB_TEXT);
        if (a == null) a = ex.getCharSequence(Notification.EXTRA_TEXT);
        if (a != null) {
            String art = a.toString().trim();
            if (art.length() > 0 && !art.equals(title) && art.length() < 60) NavStore.notifMediaArtist = art;
        }
        android.graphics.Bitmap bmp = null;
        Object pic = ex.get(Notification.EXTRA_PICTURE);
        if (pic instanceof android.graphics.Bitmap) bmp = (android.graphics.Bitmap) pic;
        if (bmp == null) {
            try {
                android.graphics.drawable.Drawable d = n.getLargeIcon() != null ? n.getLargeIcon().loadDrawable(this) : null;
                if (d instanceof android.graphics.drawable.BitmapDrawable) bmp = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            } catch (Throwable ignored) {}
        }
        if (bmp != null && bmp.getWidth() > 32) {
            NavStore.notifCover = bmp;
            NavStore.notifCoverTs = now;
        }
    }

    public static boolean isServiceConnected() {
        return sInstance != null && NavStore.listenerConnected;
    }

    /** 开启镜像/自检时调用：服务未绑定则 requestRebind，已绑定则立即回扫当前所有活跃通知 */
    public static boolean rebindAndScan(Context ctx) {
        try {
            ComponentName cn = new ComponentName(ctx, NavNotificationListener.class);
            if (sInstance == null) {
                try { requestRebind(cn); } catch (Throwable ignored) {}
                return false;
            }
            sInstance.scanActiveNow();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 从活跃媒体通知携带的 MediaSession.Token 直接构造 MediaController：
     *  在部分国产 ROM 上 getActiveSessions 抛 SecurityException 或返回空时的可靠兜底（含真实播放态与歌名）。 */
    public static android.media.session.MediaController findMediaControllerFromNotif(Context ctx) {
        try {
            if (sInstance == null) return null;
            StatusBarNotification[] arr = sInstance.getActiveNotifications();
            if (arr == null) return null;
            for (StatusBarNotification sbn : arr) {
                if (sbn == null || sbn.getNotification() == null) continue;
                Bundle ex = sbn.getNotification().extras;
                if (ex == null) continue;
                Object tok = ex.get("android.mediaSession");
                if (tok instanceof android.media.session.MediaSession.Token) {
                    android.media.session.MediaController mc =
                            new android.media.session.MediaController(ctx, (android.media.session.MediaSession.Token) tok);
                    if (mc.getMetadata() != null) return mc;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    /** 主动拉取当前高德/百度/腾讯地图是否还有导航中通知（避免固定15秒无文本刷新就把副屏踢回主页） */
    public static boolean pollAmapNotifPresent() {
        try {
            if (sInstance == null) return NavStore.amapNotifPresent;
            sInstance.scanActiveNow();
            return NavStore.amapNotifPresent;
        } catch (Throwable t) {
            return NavStore.amapNotifPresent;
        }
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        sInstance = this;
        NavStore.listenerConnected = true;
        NavStore.listenerConnectedTs = System.currentTimeMillis();
        scanActiveNow();
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        NavStore.listenerConnected = false;
        try {
            requestRebind(new ComponentName(this, NavNotificationListener.class));
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        NavStore.listenerConnected = false;
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    public void scanActiveNow() {
        boolean amapAlive = false;
        try {
            StatusBarNotification[] arr = getActiveNotifications();
            if (arr != null) {
                for (StatusBarNotification sbn : arr) {
                    if (sbn == null) continue;
                    String pkg = sbn.getPackageName();
                    boolean mapPkg = pkg != null && (pkg.contains("autonavi") || pkg.contains("amap")
                            || pkg.contains("BaiduMap") || pkg.contains("tencent.map"));
                    if (!mapPkg) continue;
                    String t = extractAllText(sbn.getNotification(), false);
                    if (NavParser.isNavigationText(t)) amapAlive = true;
                    onNotificationPosted(sbn);
                }
            }
        } catch (Throwable ignored) {}
        NavStore.amapNotifPresent = amapAlive;
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        try {
            String pkg = sbn != null ? sbn.getPackageName() : "";
            if (pkg != null && pkg.contains("autonavi")) {
                // 稍后复核一次，排除高德内部刷新通知导致的瞬时移除
                scanActiveNow();
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            if (sbn == null) return;
            captureMediaExtras(sbn);
            String pkg = sbn.getPackageName();
            if (pkg == null || getPackageName().equals(pkg)) return;
            Notification ntf = sbn.getNotification();
            boolean isMediaNotif = Notification.CATEGORY_TRANSPORT.equals(ntf.category)
                    || (ntf.extras != null && ntf.extras.get("android.mediaSession.Token") != null);
            if (isMediaNotif) {
                long nowM = System.currentTimeMillis();
                try { captureMediaLoose(sbn, ntf, nowM); } catch (Throwable ignored) {}
                if (nowM - sLastMediaNotifPushMs >= 1600L) {
                    sLastMediaNotifPushMs = nowM;
                    try { BridgeService.pushMusicOverWifiNow(this, false); } catch (Throwable ignored) {}
                }
                if (nowM - sLastMusSvcWakeMs >= 30000L) {
                    sLastMusSvcWakeMs = nowM;
                    try { BridgeService.ensureServiceAwake(this); } catch (Throwable ignored) {}
                }
            }
            boolean knownMap = pkg.contains("autonavi") || pkg.contains("amap") || pkg.contains("BaiduMap") || pkg.contains("baidu") || pkg.contains("tencent.map");
            String text = extractAllText(sbn.getNotification(), true);
            if (text.length() == 0) return;

            if (knownMap) {
                NavStore.lastAnyNotifTs = System.currentTimeMillis();
                boolean navText = NavParser.isNavigationText(text);
                NavParser.Result r = navText ? NavParser.parse(pkg, text) : null;
                String prevRaw = NavStore.mirrorRaw;
                if (navText && r != null) {
                    NavStore.latestNav = r;
                    NavStore.mirrorParseCount++;
                    NavStore.amapNotifPresent = true;
                    NavStore.mirrorRaw = r.raw;
                    NavStore.mirrorDiag = "解析成功：" + turnCn(r.turn) + (r.distKnown ? " " + r.dist + "米" : "（距离未读出）")
                            + (r.road.length() > 0 ? " · " + r.road : "")
                            + (r.eta.length() > 0 ? " · 预计" + r.eta : "");
                    NavStore.lastNotifSummary = appLabel(pkg) + " → " + turnCn(r.turn)
                            + (r.distKnown ? " " + r.dist + "米" : "") + "\n原文：" + r.raw;
                } else {
                    // 未识别为导航（可能是启动页/推荐/普通消息），如实记录原文供自检面板展示
                    String shortTxt = text.length() > 110 ? text.substring(0, 110) : text;
                    NavStore.mirrorRaw = shortTxt;
                    NavStore.mirrorDiag = "收到" + appLabel(pkg) + "通知但未解析出转向/距离"
                            + (navText ? "（缺少转向或距离证据）" : "（非导航转向文本）") + "：" + shortTxt;
                    NavStore.lastNotifSummary = NavStore.mirrorDiag;
                    // 避免同一条非导航通知高频重复刷屏
                    if (prevRaw != null && prevRaw.equals(shortTxt)) return;
                }
            }
        } catch (Throwable t) {
            NavStore.mirrorDiag = "通知解析异常：" + t.getClass().getSimpleName();
        }
    }

    private String extractAllText(Notification n, boolean dedupe) {
        Bundle ex = n.extras;
        StringBuilder sb = new StringBuilder();
        Set<String> seen = dedupe ? new HashSet<String>() : null;
        appendExtra(ex, Notification.EXTRA_TITLE, sb, seen);
        appendExtra(ex, Notification.EXTRA_TEXT, sb, seen);
        appendExtra(ex, Notification.EXTRA_BIG_TEXT, sb, seen);
        appendExtra(ex, Notification.EXTRA_SUB_TEXT, sb, seen);
        appendExtra(ex, Notification.EXTRA_INFO_TEXT, sb, seen);
        appendExtra(ex, Notification.EXTRA_SUMMARY_TEXT, sb, seen);
        CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) {
            for (CharSequence cs : lines) {
                if (cs != null) appendUnique(cs.toString(), sb, seen);
            }
        }
        // 1) 自定义 RemoteViews：bigContentView 优先，再 contentView，再用 recoverBuilder 兜底
        StringBuilder rvSb = new StringBuilder();
        if (n.bigContentView != null) applyRemoteViews(n.bigContentView, rvSb, seen);
        if (n.contentView != null) applyRemoteViews(n.contentView, rvSb, seen);
        if (rvSb.length() == 0) {
            try {
                Notification rebuilt = Notification.Builder.recoverBuilder(this, n).build();
                if (rebuilt.bigContentView != null) applyRemoteViews(rebuilt.bigContentView, rvSb, seen);
                if (rebuilt.contentView != null) applyRemoteViews(rebuilt.contentView, rvSb, seen);
            } catch (Throwable ignored) {}
        }
        if (rvSb.length() > 0) {
            if (sb.length() > 0) sb.append(" | ");
            sb.append(rvSb);
        }
        return sb.toString().trim();
    }

    private void applyRemoteViews(android.widget.RemoteViews rv, StringBuilder out, Set<String> seen) {
        try {
            android.widget.FrameLayout parent = new android.widget.FrameLayout(this);
            android.view.View inflated = rv.apply(this, parent);
            collectViewText(this, inflated, out, seen, 0);
        } catch (Throwable ignored) {}
    }

    private static void collectViewText(Context ctx, android.view.View v, StringBuilder sb, Set<String> seen, int depth) {
        if (v == null || depth > 12) return;
        String tag = null;
        try {
            if (v.getId() != android.view.View.NO_ID && v.getId() != 0) {
                String entry = v.getResources().getResourceEntryName(v.getId());
                if (entry != null && entry.length() > 0) tag = entry;
            }
        } catch (Throwable ignored) {}
        CharSequence cd = null;
        try { cd = v.getContentDescription(); } catch (Throwable ignored) {}

        if (v instanceof android.widget.TextView) {
            CharSequence t = ((android.widget.TextView) v).getText();
            String s = t != null ? t.toString().trim() : "";
            if (s.length() > 0) appendTagged(tag, s, sb, seen);
        } else if (v instanceof android.widget.ImageView || (cd != null && cd.length() > 0)) {
            // 高德转向箭头常为 ImageView：contentDescription 或资源名含 left/right/turn
            String desc = cd != null ? cd.toString().trim() : "";
            String tagLow = tag != null ? tag.toLowerCase() : "";
            if ((tagLow.matches(".*(turn|left|right|uturn|icon|navi|dir|arrow|maneuver).*") && tag != null)) {
                appendTagged(null, "[" + tag + "]", sb, null);
            } else if (desc.length() > 0 && desc.length() < 40) {
                appendTagged(tag, desc, sb, seen);
            }
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectViewText(ctx, g.getChildAt(i), sb, seen, depth + 1);
        }
    }

    private static void appendTagged(String tag, String s, StringBuilder sb, Set<String> seen) {
        if (s == null || s.length() == 0) return;
        String key = (tag != null ? "[" + tag + "]" : "") + s;
        if (seen != null && !seen.add(key)) return;
        if (sb.length() > 0) sb.append(" | ");
        sb.append(key);
    }

    private static void appendUnique(String s, StringBuilder sb, Set<String> seen) {
        if (s == null) return;
        String t = s.trim();
        if (t.length() == 0) return;
        if (seen != null && !seen.add(t)) return;
        if (sb.length() > 0) sb.append(" | ");
        sb.append(t);
    }

    private static void appendExtra(Bundle ex, String key, StringBuilder sb, Set<String> seen) {
        if (ex == null) return;
        CharSequence cs = ex.getCharSequence(key);
        if (cs == null) {
            Object o = ex.get(key);
            if (o instanceof String) cs = (String) o;
        }
        if (cs != null) appendUnique(cs.toString(), sb, seen);
    }

    /** 媒体通知兜底：抓通知栏封面大图与逐句歌词行（仅同一包名正在播放时生效） */
    private void captureMediaExtras(StatusBarNotification sbn) {
        try {
            String pkg = sbn.getPackageName();
            String active = NavStore.musicPkg;
            if (active == null || active.length() == 0 || !active.equals(pkg)) return;
            Notification n = sbn.getNotification();
            Bundle ex = n.extras;
            long now = System.currentTimeMillis();
            android.graphics.Bitmap bmp = null;
            Object pic = ex.get(Notification.EXTRA_PICTURE);
            if (pic instanceof android.graphics.Bitmap) bmp = (android.graphics.Bitmap) pic;
            if (bmp == null && n.getLargeIcon() != null) {
                try {
                    android.graphics.drawable.Drawable d = n.getLargeIcon().loadDrawable(this);
                    if (d instanceof android.graphics.drawable.BitmapDrawable) {
                        bmp = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
                    }
                } catch (Throwable ignored) {}
            }
            if (bmp != null) {
                NavStore.notifCover = bmp;
                NavStore.notifCoverTs = now;
            }
            java.util.List<String> cands = new java.util.ArrayList<String>();
            addLine(ex, Notification.EXTRA_INFO_TEXT, cands);
            addLine(ex, Notification.EXTRA_BIG_TEXT, cands);
            addLine(ex, Notification.EXTRA_TEXT, cands);
            CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                for (CharSequence cs : lines) if (cs != null) addLineText(cs.toString(), cands);
            }
            for (String s : cands) {
                String title = NavStore.musicTitle;
                String artist = NavStore.musicArtist;
                if (title.length() > 0 && s.contains(title)) continue;
                if (artist.length() > 0 && s.contains(artist)) continue;
                if (s.matches("[\\s\\p{Punct}]+")) continue;
                if (!s.matches(".*[\\p{L}\\p{N}].*")) continue;
                NavStore.notifLyric = s;
                NavStore.notifLyricTs = now;
                break;
            }
        } catch (Throwable ignored) {
        }
    }

    private static void addLine(Bundle ex, String key, java.util.List<String> out) {
        if (ex == null) return;
        CharSequence cs = ex.getCharSequence(key);
        if (cs == null) {
            Object o = ex.get(key);
            if (o instanceof String) cs = (String) o;
        }
        if (cs != null) addLineText(cs.toString(), out);
    }

    private static void addLineText(String s, java.util.List<String> out) {
        if (s == null) return;
        String t = s.trim();
        if (t.length() >= 2 && t.length() <= 120) out.add(t);
    }

    private static String appLabel(String pkg) {
        if (pkg.contains("autonavi")) return "高德";
        if (pkg.toLowerCase().contains("baidu")) return "百度";
        if (pkg.contains("tencent")) return "腾讯地图";
        return pkg;
    }

    private static String turnCn(String t) {
        if ("left".equals(t)) return "左转";
        if ("right".equals(t)) return "右转";
        if ("uturn".equals(t)) return "掉头";
        if ("arrive".equals(t)) return "到达";
        return "直行";
    }
}
