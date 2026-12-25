package com.mirazy.navbridge;

import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.app.Notification;

public class NavNotificationListener extends NotificationListenerService {

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            captureMediaExtras(sbn);
            String pkg = sbn.getPackageName();
            boolean knownMap = pkg.contains("autonavi") || pkg.contains("BaiduMap") || pkg.contains("baidu") || pkg.contains("tencent.map");
            Notification n = sbn.getNotification();
            Bundle ex = n.extras;
            StringBuilder sb = new StringBuilder();
            appendExtra(ex, Notification.EXTRA_TITLE, sb);
            appendExtra(ex, Notification.EXTRA_TEXT, sb);
            appendExtra(ex, Notification.EXTRA_BIG_TEXT, sb);
            appendExtra(ex, Notification.EXTRA_SUB_TEXT, sb);
            appendExtra(ex, Notification.EXTRA_INFO_TEXT, sb);
            appendExtra(ex, Notification.EXTRA_SUMMARY_TEXT, sb);
            CharSequence[] lines = ex.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
            if (lines != null) {
                for (CharSequence cs : lines) {
                    if (cs != null) sb.append(" | ").append(cs);
                }
            }
            // 自定义 RemoteViews 布局通知兜底：把内部 TextView 文字也抓出来
            StringBuilder rvSb = new StringBuilder();
            if (n.contentView != null) {
                try {
                    android.widget.FrameLayout tmp = new android.widget.FrameLayout(this);
                    android.view.View inflated = n.contentView.apply(this, tmp);
                    collectViewText(inflated, rvSb);
                } catch (Throwable ignored) {}
            }
            if (rvSb.length() > 0) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(rvSb);
            }

            String text = sb.toString();
            if (text.length() == 0) return;

            if (!knownMap && !NavParser.isNavigationText(text)) return;
            NavStore.lastAnyNotifTs = System.currentTimeMillis();

            if (NavParser.isNavigationText(text)) {
                NavParser.Result r = NavParser.parse(pkg, text);
                if (r != null && (NavParser.isNavigationText(text))) {
                    NavStore.latestNav = r;
                    NavStore.lastNotifSummary = appLabel(pkg) + "通知 → 解析：" + turnCn(r.turn) + " " + r.dist + "米"
                            + (r.road.length() > 0 ? " / " + r.road : "") + (r.eta.length() > 0 ? " / 预计" + r.eta : "")
                            + "\n原文：" + r.raw;
                }
            } else if (knownMap) {
                NavStore.lastNotifSummary = appLabel(pkg) + "通知（非转向内容）：" + (text.length() > 80 ? text.substring(0, 80) : text);
            }
        } catch (Throwable ignored) {
        }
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

    private static void collectViewText(android.view.View v, StringBuilder sb) {
        if (v == null) return;
        if (v instanceof android.widget.TextView) {
            CharSequence t = ((android.widget.TextView) v).getText();
            if (t != null && t.length() > 0) {
                if (sb.length() > 0) sb.append(" ");
                sb.append(t);
            }
        } else if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectViewText(g.getChildAt(i), sb);
        }
    }

    private static void appendExtra(Bundle ex, String key, StringBuilder sb) {
        CharSequence cs = ex.getCharSequence(key);
        if (cs == null) {
            Object o = ex.get(key);
            if (o instanceof String) cs = (String) o;
        }
        if (cs != null) {
            String s = cs.toString().trim();
            if (s.length() > 0) {
                if (sb.length() > 0) sb.append(" | ");
                sb.append(s);
            }
        }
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
