package com.mirazy.navbridge;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 借鉴 StopWatch RideRecorder.kt / RideHistoryActivity.kt：行程轨迹记录、历史摘要与 GPX 导出。
 * 在 BridgeService 的 onLocationChanged 里喂点；为省空间每条记录单独存一个 CSV 点文件 + 一个 JSON 索引。
 */
public final class RideRecorder {
    public static class Ride {
        public String id, mode, title;
        public long start, end;
        public double meters, maxKmh;
        public int points;
        public String label() {
            String km = meters < 1000 ? String.valueOf((int) meters + "米") : String.format(Locale.US, "%.2f公里", meters / 1000.0);
            long mins = Math.max(0, (end - start) / 60000L);
            return title + " · " + km + " · " + mins + "分钟 · 最高" + (int) maxKmh + "km/h";
        }
    }

    private static volatile boolean enabled = true;
    private static volatile File dir = null;
    private static BufferedWriter writer = null;
    private static String curId = null, curTitle = "", curMode = "car";
    private static long curStart = 0L, curEnd = 0L;
    private static double curMeters = 0, curMaxKmh = 0;
    private static int curPoints = 0;
    private static double lastLat = Double.NaN, lastLon = Double.NaN;
    private static long lastPointWall = 0L;
    public static volatile String statusText = "轨迹自动记录已开启";

    public static void init(Context c) {
        try {
            File base = c.getApplicationContext().getNoBackupFilesDir();
            dir = new File(base, "ride_tracks");
            if (!dir.exists()) dir.mkdirs();
            enabled = c.getApplicationContext().getSharedPreferences("navbridge", 0).getBoolean("record_rides", true);
            statusText = enabled ? "轨迹自动记录已开启（导航或巡航时自动写入）" : "轨迹记录已关闭";
        } catch (Throwable ignored) {}
    }

    public static boolean isEnabled() { return enabled; }

    public static void setEnabled(Context c, boolean on) {
        enabled = on;
        c.getApplicationContext().getSharedPreferences("navbridge", 0).edit().putBoolean("record_rides", on).apply();
        if (!on) stopRide();
        statusText = on ? "轨迹自动记录已开启" : "轨迹记录已关闭";
    }

    public static void startRide(String mode, String title) {
        stopRide();
        curMode = mode != null ? mode : "car";
        curTitle = title != null && title.length() > 0 ? title : "行程";
        curId = null; // 首个有效点时懒创建文件
        curStart = curEnd = System.currentTimeMillis();
        curMeters = curMaxKmh = 0; curPoints = 0;
        lastLat = lastLon = Double.NaN;
    }

    public static synchronized void onFix(double lat, double lon, float speedKmh, long timeMs) {
        if (!enabled || dir == null || lat == 0 || lon == 0) return;
        if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
        // 只在没有主动行程时，速度 > 4km/h 持续移动也自动记一段（借鉴 StopWatch 自动静默记录）
        if (curStart == 0L) {
            if (speedKmh < 4.0f) return;
            startRide("car", "自动行程");
            curStart = timeMs;
        }
        if (timeMs - lastPointWall < 2000L) return;
        double d = 0;
        if (!Double.isNaN(lastLat)) {
            d = haversineMeters(lastLat, lastLon, lat, lon);
            if (d < 6.0 || d > 2000.0) {
                // 过近跳点不记，离群漂移点也不记
                if (d > 2000.0 && timeMs - lastPointWall < 60000L) return;
            }
        }
        if (d > 2000.0) d = 0;
        try {
            if (writer == null) {
                curId = String.valueOf(curStart);
                File f = new File(dir, curId + ".csv");
                writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8));
            }
            curMeters += d;
            curMaxKmh = Math.max(curMaxKmh, speedKmh);
            curPoints++;
            curEnd = timeMs;
            lastLat = lat; lastLon = lon; lastPointWall = timeMs;
            writer.write(String.format(Locale.US, "%.6f,%.6f,%d,%.1f\n", lat, lon, timeMs, speedKmh));
            if (curPoints % 5 == 0) writer.flush();
            statusText = String.format(Locale.US, "轨迹记录中 · %.2f 公里 · %d 点", curMeters / 1000.0, curPoints);
        } catch (Throwable t) {
            statusText = "轨迹写入异常: " + t.getMessage();
        }
    }

    public static synchronized void stopRide() {
        if (curStart > 0L && curPoints >= 5) {
            saveMeta();
            try { if (writer != null) { writer.flush(); writer.close(); } } catch (Throwable ignored) {}
        } else if (curId != null && dir != null) {
            try { new File(dir, curId + ".csv").delete(); } catch (Throwable ignored) {}
        }
        writer = null; curStart = curEnd = 0L; curId = null;
        lastLat = lastLon = Double.NaN;
    }

    private static void saveMeta() {
        if (dir == null) return;
        try {
            File mf = new File(dir, "index.json");
            JSONArray arr = mf.exists() ? new JSONArray(readSmall(mf)) : new JSONArray();
            // 去掉同 id 的旧索引再插入新记录
            JSONArray next = new JSONArray();
            JSONObject cur = new JSONObject();
            cur.put("id", curId).put("mode", curMode).put("title", curTitle)
                    .put("start", curStart).put("end", curEnd).put("meters", curMeters)
                    .put("maxKmh", curMaxKmh).put("points", curPoints);
            next.put(cur);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !curId.equals(o.optString("id"))) next.put(o);
            }
            while (next.length() > 100) {
                int last = next.length() - 1;
                String rid = next.optJSONObject(last).optString("id");
                new File(dir, rid + ".csv").delete();
                // 重建精简数组（JSONObject 删 key 后重序列化）
                JSONArray tmp = new JSONArray();
                for (int k = 0; k < last; k++) tmp.put(next.optJSONObject(k));
                next = tmp;
            }
            BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(mf), StandardCharsets.UTF_8));
            bw.write(next.toString()); bw.close();
        } catch (Throwable ignored) {}
    }

    private static String readSmall(File f) throws Exception {
        byte[] b = new byte[(int) Math.min(f.length(), 200000)];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int n = in.read(b); in.close();
        return new String(b, 0, Math.max(0, n), StandardCharsets.UTF_8);
    }

    public static List<Ride> listRides() {
        List<Ride> out = new ArrayList<>();
        try {
            if (dir == null) return out;
            File mf = new File(dir, "index.json");
            if (!mf.exists()) return out;
            JSONArray arr = new JSONArray(readSmall(mf));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Ride r = new Ride();
                r.id = o.optString("id"); r.mode = o.optString("mode", "car"); r.title = o.optString("title", "行程");
                r.start = o.optLong("start"); r.end = o.optLong("end"); r.meters = o.optDouble("meters");
                r.maxKmh = o.optDouble("maxKmh"); r.points = o.optInt("points");
                out.add(r);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /** 导出 GPX：Android 10+ 走 MediaStore 写入系统 Download/NavTracks（免权限），老系统写 App 外部目录。返回保存位置说明。 */
    public static String exportGpx(Context c, Ride r) throws Exception {
        if (dir == null) init(c);
        File csv = new File(dir, r.id + ".csv");
        if (!csv.exists()) throw new Exception("轨迹点文件不存在");
        StringBuilder gpx = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"NavBridge\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>")
                .append(xmlEsc(r.title)).append("</name><trkseg>\n");
        java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(csv));
        String line;
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        while ((line = br.readLine()) != null) {
            String[] p = line.split(",");
            if (p.length < 3) continue;
            long t = Long.parseLong(p[2]);
            gpx.append("<trkpt lat=\"").append(p[0]).append("\" lon=\"").append(p[1]).append("\"><time>")
                    .append(iso.format(new Date(t))).append("</time></trkpt>\n");
        }
        br.close();
        gpx.append("</trkseg></trk></gpx>\n");
        String name = "track_" + r.id + ".gpx";
        byte[] bytes = gpx.toString().getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, "application/gpx+xml");
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/NavTracks");
            Uri uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new Exception("MediaStore 写入失败");
            OutputStream os = c.getContentResolver().openOutputStream(uri);
            os.write(bytes); os.close();
            return "已导出到手机「下载/Download/NavTracks/" + name + "」";
        } else {
            File out = new File(c.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), name);
            FileOutputStream fo = new FileOutputStream(out);
            fo.write(bytes); fo.close();
            return "已导出：" + out.getAbsolutePath();
        }
    }

    private static String xmlEsc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double r = Math.toRadians(lat2 - lat1), c = Math.toRadians(lon2 - lon1);
        double a = Math.sin(r / 2) * Math.sin(r / 2) + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(c / 2) * Math.sin(c / 2);
        return 6371000.0 * 2.0 * Math.asin(Math.sqrt(Math.min(1.0, a)));
    }
}
