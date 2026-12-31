package com.mirazy.navbridge;

import android.graphics.Bitmap;
import org.json.JSONArray;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/** 与副屏 nav_ble.cc 一一对应的 BLE 二进制显示投影编码（little-endian + CRC16-CCITT-FALSE） */
public class BleProtocol {
    public static final String SERVICE_UUID_STR = "7e57b000-b50c-4b6a-9c57-40a54e8e1000";
    public static final String RX_UUID_STR      = "7e57b001-b50c-4b6a-9c57-40a54e8e1001";
    public static final String TX_UUID_STR      = "7e57b002-b50c-4b6a-9c57-40a54e8e1002";
    public static final String CCC_UUID_STR     = "00002902-0000-1000-8000-00805f9b34fb";
    public static final String DEV_NAME         = "Nav35B";

    public static final byte TYPE_CONN = 0x01;
    public static final byte TYPE_HB   = 0x02;
    public static final byte TYPE_SNAP = 0x10;
    public static final byte TYPE_ROUTE= 0x11;
    public static final byte TYPE_MAP  = 0x14;
    public static final byte TYPE_MUSIC = 0x15;   // 手机 -> 副屏：歌曲信息/封面/歌词
    public static final byte TYPE_MUSIC_CMD = 0x15; // 副屏 -> 手机：播放控制 1=上一曲 2=播放/暂停 3=下一曲
    public static final byte TYPE_AREAS = 0x17;   // 手机 -> 副屏：水系/绿地/建筑多边形
    public static final byte TYPE_WEATHER = 0x18; // 手机 -> 副屏：完整天气/降水/AQI/预警
    public static final byte TYPE_UI = 0x19;   // 页面控制：0关天气 1开天气 2切子页 4开仪表 5关仪表 6=手机显式唤醒导航页(第一优先级，固件v41.67/v3.38)
    public static final byte TYPE_MEDIA_STATE = (byte) 0x1A; // 手机 -> 副屏：媒体进度/时长/音量
    public static final byte TYPE_BOARD_CFG = (byte) 0x1B;   // 手机 -> 副屏：显示配置（主题/亮度/北朝上/走过路线/图层）      // 手机 -> 副屏：页面控制（0关天气 1开天气 2切子页）
    public static final byte TYPE_PANEL_REQ = (byte) 0x20;   // 副屏 -> 手机：UTF-8 短指令 POI|关键词 / SEL|i / START|i|m / MODE|m
    public static final byte TYPE_ROUTE_OPTS = (byte) 0x21;  // 手机 -> 副屏：选路线候选包（4 + count*18B + 可选目的地名尾段）
    public static final byte TYPE_POI_LIST = (byte) 0x23;    // 手机 -> 副屏：选路线具体目的地候选列表（最多 4 项）
    public static final byte TYPE_RP_STATUS = (byte) 0x24;   // 手机 -> 副屏：选路线状态文本 UTF-8（BLE 直达，免依赖 Wi-Fi HTTP）
    public static final byte TYPE_LANE_INFO = (byte) 0x25;   // 手机 -> 副屏：车道级引导 [count, code|rec<<7 ...]（最多 6 车道）
    public static final byte TYPE_RADIO_CMD = (byte) 0x26;   // v3.34/3.35 手机 -> 副屏：收音机控制 [cmd, arg]（1开页 2播放 3暂停 4关闭 5下一台 6上一台 7切换 8菜单 9选台 10音量+ 11音量-）
    public static final byte TYPE_AI_ALERT = (byte) 0x27;    // v41.65/v3.37 副屏 -> 手机：AI 待确认/完成事件 [state, pct, seq u32]（省电事件唤醒，收到立即拉 /aistate）
    public static final byte TYPE_APP_MODE = (byte) 0x28;    // v41.65/v3.37 手机 -> 副屏：[active] 手机 APP 是否前台/活跃（0/1，板端据此空闲时把心跳降到 4 秒）

    public static int crc16(byte[] data, int off, int len) {
        int crc = 0xFFFF;
        for (int i = 0; i < len; i++) {
            crc ^= (data[off + i] & 0xff) << 8;
            for (int b = 0; b < 8; b++) {
                if ((crc & 0x8000) != 0) crc = ((crc << 1) ^ 0x1021) & 0xffff;
                else crc = (crc << 1) & 0xffff;
            }
        }
        return crc & 0xffff;
    }

    private static void putU32(byte[] b, int off, long v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
        b[off + 2] = (byte) ((v >> 16) & 0xff);
        b[off + 3] = (byte) ((v >> 24) & 0xff);
    }

    private static void putU16(byte[] b, int off, int v) {
        b[off] = (byte) (v & 0xff);
        b[off + 1] = (byte) ((v >> 8) & 0xff);
    }

    /** 单帧封装 */
    public static byte[] makeFrame(byte type, int flags, int seq, int offset, int totalLen,
                                   byte[] src, int srcOff, int len) {
        byte[] f = new byte[10 + len + 2];
        f[0] = (byte) 0xB7;
        f[1] = 1;
        f[2] = type;
        f[3] = (byte) flags;
        putU16(f, 4, seq);
        putU16(f, 6, offset);
        putU16(f, 8, totalLen);
        if (len > 0) System.arraycopy(src, srcOff, f, 10, len);
        int crc = crc16(f, 0, 10 + len);
        putU16(f, 10 + len, crc);
        return f;
    }

    public static int turnCode(String turn) {
        if ("left".equals(turn)) return 1;
        if ("right".equals(turn)) return 2;
        if ("uturn".equals(turn)) return 3;
        if ("arrive".equals(turn)) return 4;
        if ("slight_left".equals(turn)) return 5;
        if ("slight_right".equals(turn)) return 6;
        if ("hard_left".equals(turn)) return 7;
        if ("hard_right".equals(turn)) return 8;
        if ("uturn_right".equals(turn)) return 9;
        if ("roundabout".equals(turn)) return 10;
        if ("merge_left".equals(turn)) return 11;
        if ("merge_right".equals(turn)) return 12;
        if ("waypoint".equals(turn)) return 13;
        if ("tollgate".equals(turn)) return 14;
        if ("sapa".equals(turn)) return 15;
        if ("tunnel".equals(turn)) return 16;
        return 0;
    }

    /** Snapshot payload: 16B 固定头 + road UTF-8（与固件 nav_ble.cc 0x10 完全一致） */
    public static byte[] packSnapshot(String turn, int dist, int speed, int alt, int temp,
                                      boolean hasTemp, float hdg, float mpp, String road, boolean stop) {
        String rs = road == null ? "" : road;
        byte[] rb = rs.getBytes(StandardCharsets.UTF_8);
        int charCut = rs.length();
        while (rb.length > 60 && charCut > 0) {
            charCut--;
            rb = rs.substring(0, charCut).getBytes(StandardCharsets.UTF_8);
        }
        byte[] p = new byte[16 + rb.length];
        p[0] = 1;
        p[1] = (byte) turnCode(turn);
        int flags = (hasTemp ? 1 : 0) | (stop ? 2 : 0);
        p[2] = (byte) flags;
        putU16(p, 3, Math.max(0, Math.min(65535, dist)));
        putU16(p, 5, Math.max(0, Math.min(65535, speed)));
        putU16(p, 7, alt & 0xffff);
        putU16(p, 9, temp & 0xffff);
        int hc = ((Math.round(hdg * 100)) % 36000 + 36000) % 36000;
        putU16(p, 11, hc);
        int mp = Math.round(mpp * 100);
        putU16(p, 13, mp);
        p[15] = (byte) rb.length;
        System.arraycopy(rb, 0, p, 16, rb.length);
        return p;
    }

    /** Snapshot v2：在原 16B 头后追加 10B（剩余米 u32、剩余秒 u32、进度%、到点时分）再接路名 */
    public static byte[] packSnapshotEx(String turn, int dist, int speed, int alt, int temp,
                                        boolean hasTemp, float hdg, float mpp, String road, boolean stop,
                                        int remM, int remS, int progress, int etaH, int etaM) {
        String rs = road == null ? "" : road;
        byte[] rb = rs.getBytes(StandardCharsets.UTF_8);
        int charCut = rs.length();
        while (rb.length > 60 && charCut > 0) {
            charCut--;
            rb = rs.substring(0, charCut).getBytes(StandardCharsets.UTF_8);
        }
        byte[] p = new byte[27 + rb.length];
        p[0] = 2;
        p[1] = (byte) turnCode(turn);
        p[2] = (byte) ((hasTemp ? 1 : 0) | (stop ? 2 : 0));
        putU16(p, 3, Math.max(0, Math.min(65535, dist)));
        putU16(p, 5, Math.max(0, Math.min(65535, speed)));
        putU16(p, 7, alt & 0xffff);
        putU16(p, 9, temp & 0xffff);
        int hc = ((Math.round(hdg * 100)) % 36000 + 36000) % 36000;
        putU16(p, 11, hc);
        putU16(p, 13, Math.round(mpp * 100));
        p[16] = (byte) (Math.max(0, remM) & 0xff);
        p[17] = (byte) ((Math.max(0, remM) >> 8) & 0xff);
        p[18] = (byte) ((Math.max(0, remM) >> 16) & 0xff);
        p[19] = (byte) ((Math.max(0, remM) >> 24) & 0xff);
        p[20] = (byte) (Math.max(0, remS) & 0xff);
        p[21] = (byte) ((Math.max(0, remS) >> 8) & 0xff);
        p[22] = (byte) ((Math.max(0, remS) >> 16) & 0xff);
        p[23] = (byte) ((Math.max(0, remS) >> 24) & 0xff);
        p[24] = (byte) Math.max(0, Math.min(100, progress));
        p[25] = (byte) Math.max(0, Math.min(23, etaH));
        p[26] = (byte) Math.max(0, Math.min(59, etaM));
        p[15] = (byte) rb.length;
        System.arraycopy(rb, 0, p, 27, rb.length);
        return p;
    }

    /** RouteGeometry payload: [rev, count, mpp_x100 u16, hdg_cdeg u16] + count 组 (i16 dx, i16 dy) */
    public static byte[] packRoute(int[] xyFlatPairs, int pairCount, float hdg, float mpp) {
        int cnt = Math.min(120, Math.max(0, pairCount));
        byte[] p = new byte[6 + cnt * 4];
        p[0] = 1;
        p[1] = (byte) cnt;
        putU16(p, 2, Math.round(mpp * 100));
        putU16(p, 4, ((Math.round(hdg * 100)) % 36000 + 36000) % 36000);
        for (int i = 0; i < cnt; i++) {
            putU16(p, 6 + i * 4, xyFlatPairs[i * 2] & 0xffff);
            putU16(p, 8 + i * 4, xyFlatPairs[i * 2 + 1] & 0xffff);
        }
        return p;
    }

    /** 精确版 MapScene 封装：[rev, road_cnt] + 有效道路 [cls, n, n 组 (i16 dx, i16 dy)] */
    public static byte[] packMapScene(JSONArray roadsJson) {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int count = 0;
        for (int r = 0; r < roadsJson.length() && count < 40; r++) {
            try {
                org.json.JSONObject obj = roadsJson.getJSONObject(r);
                JSONArray pArr = obj.optJSONArray("p");
                if (pArr == null) continue;
                int n = Math.min(56, pArr.length() / 2);
                if (n < 2) continue;
                int cls = Math.max(1, Math.min(4, obj.optInt("c", 1)));
                body.write(cls & 0xff);
                body.write(n & 0xff);
                for (int j = 0; j < n; j++) {
                    int x = pArr.getInt(j * 2);
                    int y = pArr.getInt(j * 2 + 1);
                    body.write(x & 0xff);
                    body.write((x >> 8) & 0xff);
                    body.write(y & 0xff);
                    body.write((y >> 8) & 0xff);
                }
                count++;
            } catch (Exception ignored) {}
        }
        bos.write(1);
        bos.write(count);
        byte[] bb = body.toByteArray();
        bos.write(bb, 0, bb.length);
        return bos.toByteArray();
    }

    /** AreaScene：[area_cnt u8] + 每条 [kind u8 (1水系 2绿地 3建筑), n u8, n 组 (i16 dx, i16 dy)] */
    public static byte[] packAreas(JSONArray areasJson) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        int count = 0;
        for (int r = 0; r < areasJson.length() && count < 38; r++) {
            try {
                org.json.JSONObject obj = areasJson.getJSONObject(r);
                JSONArray pArr = obj.optJSONArray("p");
                if (pArr == null) continue;
                int n = Math.min(22, pArr.length() / 2);
                if (n < 3) continue;
                int k = Math.max(1, Math.min(4, obj.optInt("k", 2)));
                body.write(k & 0xff);
                body.write(n & 0xff);
                for (int j = 0; j < n; j++) {
                    int x = pArr.getInt(j * 2);
                    int y = pArr.getInt(j * 2 + 1);
                    body.write(x & 0xff);
                    body.write((x >> 8) & 0xff);
                    body.write(y & 0xff);
                    body.write((y >> 8) & 0xff);
                }
                count++;
            } catch (Exception ignored) {}
        }
        byte[] out = new byte[1 + body.size()];
        out[0] = (byte) count;
        byte[] bb = body.toByteArray();
        System.arraycopy(bb, 0, out, 1, bb.length);
        return out;
    }

    private static void writeFixedStr(byte[] dst, int off, int cap, String s) {
        if (s == null) return;
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        int n = Math.min(cap - 1, b.length);
        System.arraycopy(b, 0, dst, off, n);
    }

    /** Weather payload：前 322 字节与旧版完全一致；偏移 322 起附加 loc[32] 与 lmk[36]（共 390 字节） */
    public static byte[] packWeather(WeatherData d) {
        byte[] p = new byte[390];
        int flags = (d.valid ? 1 : 0) | ((d.icon == 0 || d.icon == 2) ? 2 : 0);
        putU16(p, 0, (flags << 8) | 1);
        putU16(p, 2, d.icon);
        putU16(p, 4, d.tempC10 & 0xffff);
        putU16(p, 6, d.feelsC10 & 0xffff);
        putU16(p, 8, d.highC10 & 0xffff);
        putU16(p, 10, d.lowC10 & 0xffff);
        putU16(p, 12, Math.max(0, Math.min(100, d.humidity)));
        putU16(p, 14, ((d.windDirDeg % 360) + 360) % 360);
        putU16(p, 16, Math.max(0, Math.min(2000, d.windMs10)));
        putU16(p, 18, Math.max(0, Math.min(17, d.windLevel)));
        putU16(p, 20, Math.max(800, Math.min(1100, d.pressureHpa)));
        putU16(p, 22, d.aqi & 0xffff);
        putU16(p, 24, Math.max(0, Math.min(999, d.pm25)));
        putU16(p, 26, Math.max(0, Math.min(999, d.pm10)));
        putU16(p, 28, Math.max(0, Math.min(100, d.precipProb)));
        putU16(p, 30, Math.max(0, Math.min(500, d.precipMm10)) & 0xffff);
        for (int i = 0; i < 4; i++) putU16(p, 32 + i * 2, Math.max(0, Math.min(500, d.minMm10[i])));
        for (int i = 0; i < 5; i++) {
            int off = 40 + i * 4;
            p[off] = (byte) Math.max(0, d.hHour[i]);
            p[off + 1] = (byte) (d.hIcon[i] & 0xff);
            putU16(p, off + 2, d.hTempC10[i] & 0xffff);
        }
        putU16(p, 60, Math.max(0, Math.min(4, d.alertLvl)));
        writeFixedStr(p, 62, 16, d.cond);
        writeFixedStr(p, 78, 64, d.alertTitle);
        writeFixedStr(p, 142, 180, d.alertText);
        writeFixedStr(p, 322, 32, d.loc);
        writeFixedStr(p, 354, 36, d.lmk);
        return p;
    }

    private static byte[] truncUtf8(String s, int maxBytes) {
        if (s == null || s.length() == 0) return new byte[0];
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        int cut = s.length();
        while (b.length > maxBytes && cut > 0) {
            cut--;
            b = s.substring(0, cut).getBytes(StandardCharsets.UTF_8);
        }
        return b;
    }

    /** 封面源分辨率：144x144 RGB565（41472 字节 < 45056 上限），配合副屏双线性放大到 160x160 画布 */
    public static final int COVER_SIZE = 144;

    /** 把 Bitmap 居中裁方并以 ARGB_8888 高质量双线性缩放到 144x144，最后一次性量化 RGB565（避免中间低精度损失） */
    public static byte[] encodeCover565(Bitmap cover) {
        if (cover == null || cover.getWidth() <= 0 || cover.getHeight() <= 0) return null;
        try {
            Bitmap scaled = Bitmap.createBitmap(COVER_SIZE, COVER_SIZE, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(scaled);
            canvas.drawColor(android.graphics.Color.BLACK);
            android.graphics.Paint paint = new android.graphics.Paint(
                    android.graphics.Paint.FILTER_BITMAP_FLAG | android.graphics.Paint.ANTI_ALIAS_FLAG);
            float sw = cover.getWidth(), sh = cover.getHeight();
            float scale = Math.max(COVER_SIZE / sw, COVER_SIZE / sh);
            float dw = sw * scale, dh = sh * scale;
            android.graphics.RectF dst = new android.graphics.RectF(
                    (COVER_SIZE - dw) * 0.5f, (COVER_SIZE - dh) * 0.5f,
                    (COVER_SIZE + dw) * 0.5f, (COVER_SIZE + dh) * 0.5f);
            canvas.drawBitmap(cover, null, dst, paint);
            int[] px = new int[COVER_SIZE * COVER_SIZE];
            scaled.getPixels(px, 0, COVER_SIZE, 0, 0, COVER_SIZE, COVER_SIZE);
            byte[] out = new byte[COVER_SIZE * COVER_SIZE * 2];
            for (int i = 0; i < px.length; i++) {
                int c = px[i];
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                int v = ((r >> 3) << 11) | ((g >> 2) << 5) | (b >> 3);
                out[i * 2] = (byte) (v & 0xff);
                out[i * 2 + 1] = (byte) ((v >> 8) & 0xff);
            }
            scaled.recycle();
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 音乐信息：[ver, flags, title_len u16, artist_len u16, lyric_len u16] + 文本 + 可选 144x144 RGB565 封面 */
    public static byte[] packMusic(String title, String artist, String lyric,
                                   boolean playing, Bitmap cover) {
        return packMusic565(title, artist, lyric, playing, encodeCover565(cover));
    }

    /** 媒体进度与手机媒体音量 9B：[pos_ms u32, dur_ms u32, vol_pct u8]（vol<0 发 255 由副屏忽略保持） */
    public static byte[] packMediaState(long posMs, long durMs, int volPct) {
        byte[] p = new byte[9];
        if (posMs < 0) posMs = 0;
        if (durMs < 0) durMs = 0;
        putU32(p, 0, posMs);
        putU32(p, 4, durMs);
        p[8] = (byte) (volPct < 0 ? 255 : (volPct > 100 ? 100 : volPct));
        return p;
    }

    /** 板端显示配置 5B：[theme, bri, flags(bit0北朝上 bit1清爽), trail, area_mask]（th<0 或 br<0 用哨兵让副屏保持原值） */
    public static byte[] packBoardCfg(int th, int br, int flags, int tm, int am) {
        byte[] p = new byte[5];
        p[0] = (byte) (th >= 0 && th <= 11 ? th : 255);
        p[1] = (byte) (br >= 5 && br <= 100 ? br : 0);
        p[2] = (byte) (flags & 0xff);
        p[3] = (byte) (tm != 0 ? 1 : 0);
        p[4] = (byte) (am & 15);
        return p;
    }

    /** 直接使用预编码封面字节；cover565 为 null 时不带封面（固件端同歌名保留旧封面） */
    public static byte[] packMusic565(String title, String artist, String lyric,
                                      boolean playing, byte[] cover565) {
        String tClean = title == null ? "" : title.replace('\n', ' ').replace('\r', ' ').trim();
        String aClean = artist == null ? "" : artist.replace('\n', ' ').replace('\r', ' ').trim();
        byte[] tb = truncUtf8(tClean, 120);
        byte[] ab = truncUtf8(aClean, 60);
        byte[] lb = truncUtf8(lyric, 120);
        int covBytes = COVER_SIZE * COVER_SIZE * 2;
        boolean hasCover = cover565 != null && cover565.length == covBytes;
        byte[] p = new byte[8 + tb.length + ab.length + lb.length + (hasCover ? covBytes : 0)];
        p[0] = 1;
        p[1] = (byte) ((playing ? 1 : 0) | (hasCover ? 2 : 0) | (lb.length > 0 ? 4 : 0));
        putU16(p, 2, tb.length);
        putU16(p, 4, ab.length);
        putU16(p, 6, lb.length);
        int off = 8;
        System.arraycopy(tb, 0, p, off, tb.length); off += tb.length;
        System.arraycopy(ab, 0, p, off, ab.length); off += ab.length;
        System.arraycopy(lb, 0, p, off, lb.length); off += lb.length;
        if (hasCover) {
            System.arraycopy(cover565, 0, p, off, cover565.length);
        }
        return p;
    }
}
