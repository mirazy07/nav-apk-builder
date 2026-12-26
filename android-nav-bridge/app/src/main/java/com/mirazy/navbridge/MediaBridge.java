package com.mirazy.navbridge;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import java.util.List;

/**
 * 通过系统 MediaSession 读取当前播放器的歌名/歌手/封面/播放状态，并发送播放控制。
 * 使用 Android 原生 API（API 21+），无需 AndroidX/Support 库。
 * 歌词：系统媒体会话没有标准歌词字段，仅当播放器在 Metadata 中自定义 lyric 键时读取；
 * 若播放器不提供，则副屏只显示封面与歌名/歌手，不虚构歌词。
 */
public class MediaBridge {
    public static final int CMD_PREV = 1;
    public static final int CMD_TOGGLE = 2;
    public static final int CMD_NEXT = 3;
    public static final int CMD_OPEN_APP = 4;
    public static final int CMD_VOL_DOWN = 5;
    public static final int CMD_VOL_UP = 6;
    public static final int CMD_VOL_SET = 7;
    public static volatile String lastDiag = "尚未读取";
    public static volatile String lastCmdDiag = "";

    private static MediaSessionManager manager(Context ctx) {
        return (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    public static int readVolumePct(Context ctx) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return -1;
            int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            int cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (max <= 0) return -1;
            int pct = Math.round(cur * 100f / max);
            if (pct < 0) pct = 0;
            if (pct > 100) pct = 100;
            return pct;
        } catch (Throwable t) { return -1; }
    }

    private static boolean adjustPhoneVolume(Context ctx, int cmd, int arg) {
        android.media.AudioManager am = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) { lastCmdDiag = "音量调节失败：无音频服务"; return false; }
        int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        if (max <= 0) max = 15;
        if (cmd == CMD_VOL_SET) {
            int pct = arg < 0 ? 0 : (arg > 100 ? 100 : arg);
            int target = Math.round(pct * (float) max / 100f);
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0);
            NavStore.musicVolPct = readVolumePct(ctx);
            lastCmdDiag = "已设定手机媒体音量 " + NavStore.musicVolPct + "%（副屏不发声音）";
        } else {
            int dir = (cmd == CMD_VOL_UP) ? android.media.AudioManager.ADJUST_RAISE : android.media.AudioManager.ADJUST_LOWER;
            am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, 0);
            NavStore.musicVolPct = readVolumePct(ctx);
            lastCmdDiag = "已调" + (cmd == CMD_VOL_UP ? "大" : "小") + "手机媒体音量 → " + NavStore.musicVolPct + "%（手机发声）";
        }
        return true;
    }

    /** 刷新 NavStore 中的媒体状态；无播放会话时清空。 */
    public static void refresh(Context ctx, ComponentName listener) {
        try {
            NavStore.musicVolPct = readVolumePct(ctx);
            MediaSessionManager msm = manager(ctx);
            if (msm == null) return;
            List<MediaController> ctrls = null;
            try {
                ctrls = msm.getActiveSessions(listener);
            } catch (Throwable t1) {
                lastDiag = "会话接口受限，尝试通知媒体令牌兜底";
            }
            if (ctrls == null || ctrls.isEmpty()) {
                MediaController nc = NavNotificationListener.findMediaControllerFromNotif(ctx);
                if (nc != null) {
                    ctrls = new java.util.ArrayList<MediaController>();
                    ctrls.add(nc);
                }
            }
            MediaController best = null;
            if (ctrls != null) {
                for (MediaController c : ctrls) {
                    PlaybackState st = c.getPlaybackState();
                    MediaMetadata md = c.getMetadata();
                    if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                        best = c; break;
                    }
                    if (md != null && best == null) best = c;
                }
            }
            if (best == null) {
                long nowB = System.currentTimeMillis();
                if (nowB - NavStore.notifMediaTs < 12000L && NavStore.notifMediaTitle.length() > 0) {
                    NavStore.musicTitle = NavStore.notifMediaTitle;
                    NavStore.musicArtist = NavStore.notifMediaArtist;
                    if (NavStore.notifCover != null) NavStore.musicCover = NavStore.notifCover;
                    NavStore.musicPlaying = (nowB - NavStore.notifMediaTs < 4500L);
                    NavStore.musicPkg = "notif_fallback";
                    lastDiag = "通知媒体兜底：" + NavStore.musicTitle + (NavStore.musicPlaying ? "（触发唤醒）" : "");
                    return;
                }
                lastDiag = "未发现手机媒体会话（请确认已开通知使用权并在音乐App播放）";
                NavStore.musicTitle = "";
                NavStore.musicArtist = "";
                NavStore.musicLyric = "";
                NavStore.musicCover = null;
                NavStore.musicPlaying = false;
                NavStore.musicPkg = "";
                NavStore.musicDurMs = 0L;
                NavStore.musicPosMs = 0L;
                NavStore.musicPosTs = System.currentTimeMillis();
                return;
            }
            NavStore.musicPkg = best.getPackageName() == null ? "" : best.getPackageName();
            MediaMetadata md = best.getMetadata();
            PlaybackState st = best.getPlaybackState();
            String title = md != null ? text(md, MediaMetadata.METADATA_KEY_TITLE) : "";
            String artist = md != null ? text(md, MediaMetadata.METADATA_KEY_ARTIST) : "";
            String lyric = "";
            if (md != null) {
                for (String k : new String[]{"lyric", "android.media.metadata.LYRICS", "lyrics", "LRC"}) {
                    lyric = text(md, k);
                    if (lyric != null && lyric.trim().length() > 0) { lyric = lyric.trim(); break; }
                    lyric = "";
                }
            }
            Bitmap cover = null;
            String artUri = "";
            if (md != null) {
                // ART 与 ALBUM_ART 取像素更大的一张，避免播放器只填小缩略图
                cover = biggerBitmap(md.getBitmap(MediaMetadata.METADATA_KEY_ART),
                                     md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART));
                artUri = text(md, MediaMetadata.METADATA_KEY_ART_URI);
                if (artUri.length() == 0) artUri = text(md, MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
            }
            long now = System.currentTimeMillis();
            // 通知栏抓到的封面若分辨率更高也参与择优；歌词仅在通知栏较新时兜底
            if (now - NavStore.notifCoverTs < 180000L) cover = biggerBitmap(cover, NavStore.notifCover);
            if (artUri.length() > 0 && (cover == null || cover.getWidth() * cover.getHeight() < 256 * 256)) {
                Bitmap uriBmp = hiResArtForUri(ctx, artUri);
                if (uriBmp != null) cover = biggerBitmap(cover, uriBmp);
            }
            if (lyric.length() == 0 && now - NavStore.notifLyricTs < 15000L) lyric = NavStore.notifLyric;
            boolean playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
            NavStore.musicTitle = title;
            NavStore.musicArtist = artist;
            NavStore.musicLyric = lyric;
            NavStore.musicCover = cover;
            NavStore.musicPlaying = playing;
            long pos = 0L, dur = 0L;
            try {
                if (md != null) dur = md.getLong(MediaMetadata.METADATA_KEY_DURATION);
            } catch (Throwable ignored) {}
            if (st != null) {
                try { pos = st.getPosition(); } catch (Throwable ignored) {}
                if (pos < 0) pos = 0;
                if (playing && st.getLastPositionUpdateTime() > 0) {
                    long dt = android.os.SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime();
                    if (dt > 0 && dt < 30000L) pos += (long) (dt * st.getPlaybackSpeed());
                }
            }
            if (dur > 0 && pos > dur) pos = dur;
            NavStore.musicDurMs = dur;
            NavStore.musicPosMs = pos;
            NavStore.musicPosTs = now;
            NavStore.musicTs = now;
            lastDiag = title.length() > 0
                    ? "ok · " + (cover != null ? "封面" + cover.getWidth() + "x" + cover.getHeight() : "无封面") + (lyric.length() > 0 ? " · 有歌词" : " · 无歌词")
                    : "媒体会话无歌名（播放器未加载歌曲或隐藏元数据）";
        } catch (Throwable t) {
            String cn = t.getClass().getSimpleName();
            if (t instanceof SecurityException || cn.contains("Security")) {
                lastDiag = "无通知使用权权限（点上方蓝色按钮开启）";
            } else {
                lastDiag = "读取异常: " + cn;
            }
        }
    }

    /** 副屏按键回传的播放控制 */
    public static void sendCommand(Context ctx, ComponentName listener, int cmd) {
        sendCommand(ctx, listener, cmd, -1);
    }

    /** 带参数的控制指令：cmd=5/6/7 直接调手机媒体音量（不依赖活跃 MediaSession），1..4 控制当前播放器 */
    public static void sendCommand(Context ctx, ComponentName listener, int cmd, int arg) {
        try {
            if (cmd == CMD_VOL_DOWN || cmd == CMD_VOL_UP || cmd == CMD_VOL_SET) {
                if (adjustPhoneVolume(ctx, cmd, arg)) return;
            }
            MediaSessionManager msm = manager(ctx);
            if (msm == null) return;
            List<MediaController> ctrls = null;
            try { ctrls = msm.getActiveSessions(listener); } catch (Throwable ignored) {}
            if (ctrls == null || ctrls.isEmpty()) {
                MediaController nc = NavNotificationListener.findMediaControllerFromNotif(ctx);
                if (nc != null) { ctrls = new java.util.ArrayList<MediaController>(); ctrls.add(nc); }
            }
            if (ctrls == null || ctrls.isEmpty()) { lastCmdDiag = "控制失败：手机上没有活跃的音乐播放器"; return; }
            MediaController best = null;
            for (MediaController c : ctrls) {
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) { best = c; break; }
                if (best == null) best = c;
            }
            if (best == null) return;
            MediaController.TransportControls tc = best.getTransportControls();
            if (cmd == CMD_PREV) tc.skipToPrevious();
            else if (cmd == CMD_NEXT) tc.skipToNext();
            else if (cmd == CMD_TOGGLE) {
                PlaybackState st = best.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) tc.pause();
                else tc.play();
            } else if (cmd == CMD_OPEN_APP) {
                openPlayer(ctx, best);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 副屏点击封面/歌名：反向拉起当前正在播放的音乐 App 界面 */
    private static void openPlayer(Context ctx, MediaController c) {
        Throwable piErr = null;
        try {
            android.app.PendingIntent pi = c.getSessionActivity();
            if (pi != null) {
                pi.send();
                lastCmdDiag = "已拉起手机音乐播放器";
                return;
            }
        } catch (Throwable t) {
            piErr = t;
        }
        try {
            String pkg = c.getPackageName();
            android.content.Intent intent = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent != null) {
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
                ctx.startActivity(intent);
                lastCmdDiag = "已拉起手机音乐播放器: " + pkg;
                return;
            }
            lastCmdDiag = "拉起失败: 无启动入口 (" + pkg + ")";
        } catch (Throwable t) {
            lastCmdDiag = "拉起被系统拦截: " + t.getClass().getSimpleName()
                    + (piErr != null ? " / " + piErr.getClass().getSimpleName() : "");
        }
    }

    private static String text(MediaMetadata md, String key) {
        try {
            CharSequence cs = md.getText(key);
            return cs == null ? "" : cs.toString().replace('\n', ' ').trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static Bitmap biggerBitmap(Bitmap a, Bitmap b) {
        if (a == null || a.isRecycled()) return b;
        if (b == null || b.isRecycled()) return a;
        return (long) b.getWidth() * b.getHeight() > (long) a.getWidth() * a.getHeight() ? b : a;
    }

    private static final java.util.concurrent.ExecutorService ART_EXEC =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private static volatile String s_artCacheKey = "";
    private static volatile Bitmap s_artCacheBmp = null;
    private static volatile String s_artLoadingKey = "";
    private static volatile String s_artFailedKey = "";
    private static volatile long s_artFailedMs = 0L;

    /** 按封面 URI 异步拉取高清原图（HTTP 强制绕过代理；支持 content:// 与 file://），拉好后由下一次 refresh 自动择优采用 */
    private static Bitmap hiResArtForUri(final Context ctx, final String uri) {
        try {
            if (uri.equals(s_artCacheKey) && s_artCacheBmp != null && !s_artCacheBmp.isRecycled())
                return s_artCacheBmp;
            long now = System.currentTimeMillis();
            if (uri.equals(s_artFailedKey) && now - s_artFailedMs < 60000L) return null;
            if (uri.equals(s_artLoadingKey)) return null;
            s_artLoadingKey = uri;
            final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
            ART_EXEC.execute(new Runnable() {
                @Override public void run() {
                    Bitmap decoded = null;
                    java.io.InputStream in = null;
                    try {
                        if (uri.startsWith("http://") || uri.startsWith("https://")) {
                            java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                                    new java.net.URL(uri).openConnection(java.net.Proxy.NO_PROXY);
                            conn.setConnectTimeout(4000);
                            conn.setReadTimeout(6000);
                            conn.setInstanceFollowRedirects(true);
                            conn.setRequestProperty("User-Agent", "NavBridge-Cover/1.0");
                            if (conn.getResponseCode() == 200) in = conn.getInputStream();
                        } else if (uri.startsWith("content:")) {
                            in = appCtx.getContentResolver().openInputStream(android.net.Uri.parse(uri));
                        } else if (uri.startsWith("file:") || uri.startsWith("/")) {
                            String path = uri.startsWith("file:") ? android.net.Uri.parse(uri).getPath() : uri;
                            in = new java.io.FileInputStream(path);
                        }
                        if (in != null) decoded = decodeBoundedBitmap(in);
                    } catch (Throwable ignored) {
                    } finally {
                        try { if (in != null) in.close(); } catch (Throwable ignored) {}
                    }
                    if (decoded != null && decoded.getWidth() >= 120 && decoded.getHeight() >= 120) {
                        s_artCacheKey = uri;
                        s_artCacheBmp = decoded;
                    } else {
                        s_artFailedKey = uri;
                        s_artFailedMs = System.currentTimeMillis();
                    }
                    s_artLoadingKey = "";
                }
            });
        } catch (Throwable ignored) {
            s_artLoadingKey = "";
        }
        return null;
    }

    /** 限制原图解码尺寸与内存占用：最多读 8MB，最长边采样到约 512px */
    private static Bitmap decodeBoundedBitmap(java.io.InputStream in) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream(65536);
        byte[] tmp = new byte[16384];
        int n, total = 0;
        while ((n = in.read(tmp)) > 0) {
            total += n;
            if (total > 8388608) break;
            bos.write(tmp, 0, n);
        }
        byte[] raw = bos.toByteArray();
        android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
        int maxSide = Math.max(opts.outWidth, opts.outHeight);
        if (maxSide <= 0) return null;
        int sample = 1;
        while (maxSide / sample > 512) sample *= 2;
        opts = new android.graphics.BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
    }
}
