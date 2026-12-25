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
            List<MediaController> ctrls = msm.getActiveSessions(listener);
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
                lastDiag = "未发现手机媒体会话（请先打开音乐App并播放一首歌）";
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
            if (md != null) {
                cover = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (cover == null) cover = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            }
            long now = System.currentTimeMillis();
            // MediaSession 元数据缺封面/歌词时，用通知栏兜底（NavNotificationListener 抓取）
            if (cover == null && now - NavStore.notifCoverTs < 180000L) cover = NavStore.notifCover;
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
                    ? "ok · " + (cover != null ? "有封面" : "无封面") + (lyric.length() > 0 ? " · 有歌词" : " · 无歌词")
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
            List<MediaController> ctrls = msm.getActiveSessions(listener);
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
            return cs == null ? "" : cs.toString().trim();
        } catch (Throwable t) {
            return "";
        }
    }
}
