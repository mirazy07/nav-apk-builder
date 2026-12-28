package com.mirazy.navbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.AtomicFile;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlSerializer;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 直接移植 MotoNav 开源项目 RideRecorder.kt（骑行轨迹 / 行程记录）：
 * 私有追加式轨迹文件（noBackupFilesDir/ride_tracks，元数据 .json + 轨迹点 .jsonl），
 * 全部磁盘与生命周期事件共用单线程 FIFO worker；支持历史列表、轨迹预览、删除、GPX 导出、崩溃恢复。
 */
public final class RideRecorder {
    public static class RideSummary {
        public String id, title, mode;
        public long start, end;
        public double meters, maxKmh;
        public int points;
        public boolean active, interrupted;

        public JSONObject json() throws Exception {
            return new JSONObject().put("version", 1).put("id", id).put("title", title).put("mode", mode)
                    .put("start", start).put("end", end).put("meters", meters).put("points", points)
                    .put("maxKmh", maxKmh).put("active", active).put("interrupted", interrupted);
        }

        public static RideSummary from(JSONObject o) throws Exception {
            RideSummary s = new RideSummary();
            s.id = o.getString("id"); s.title = o.optString("title", "行程"); s.mode = o.optString("mode", "car");
            s.start = o.getLong("start"); s.end = o.getLong("end");
            s.meters = o.optDouble("meters", 0); s.points = o.optInt("points", 0);
            s.maxKmh = o.optDouble("maxKmh", 0); s.active = o.optBoolean("active", false);
            s.interrupted = o.optBoolean("interrupted", false);
            return s;
        }

        public RideSummary copy() {
            RideSummary s = new RideSummary();
            s.id = id; s.title = title; s.mode = mode; s.start = start; s.end = end; s.meters = meters;
            s.points = points; s.maxKmh = maxKmh; s.active = active; s.interrupted = interrupted;
            return s;
        }
    }

    public static class RidePoint {
        public double lat, lng;
        public long time;
        public boolean segment;
        public RidePoint(double lat, double lng, long time, boolean segment) {
            this.lat = lat; this.lng = lng; this.time = time; this.segment = segment;
        }
    }

    public interface HistoryCallback { void onDone(List<RideSummary> list, String error); }
    public interface PreviewCallback { void onDone(List<RidePoint> points, String error); }
    public interface ErrorCallback { void onDone(String error); }

    private static Context context;
    private static File directory;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile boolean enabled = true;
    private static volatile RideSummary live = null;
    private static volatile String requestedLabel = null;
    private static volatile String error = null;
    private static String[] request = null; // worker 线程内访问
    private static RideTrackMath.Gate gate = new RideTrackMath.Gate();
    private static BufferedWriter writer = null;
    private static RideSummary session = null;
    private static long lastMetadataAt = 0L;
    private static boolean failed = false;
    public static volatile String statusText = "轨迹自动记录已开启";

    private RideRecorder() {}

    private static SharedPreferences prefs() {
        return context.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
    }

    public static void init(Context c) {
        if (c == null) return;
        context = c.getApplicationContext();
        if (directory == null) directory = new File(context.getNoBackupFilesDir(), "ride_tracks");
        enabled = prefs().getBoolean("record_rides", true);
        statusText = status();
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    if (!directory.isDirectory()) directory.mkdirs();
                    recover();
                } catch (Throwable ignored) {}
            }
        });
    }

    public static boolean isEnabled() { return enabled; }

    public static void setEnabled(Context c, final boolean value) {
        if (context == null && c != null) init(c);
        enabled = value;
        statusText = status();
        if (context == null) return;
        final SharedPreferences sp = prefs();
        worker.execute(new Runnable() {
            @Override public void run() {
                try { sp.edit().putBoolean("record_rides", value).commit(); } catch (Throwable ignored) {}
                if (!value) finishSession();
                gate = new RideTrackMath.Gate(); failed = false; error = null;
                statusText = status();
            }
        });
    }

    /** 开始一段带标题的行程（真实导航/巡航）；首个有效定位到达后才创建文件。 */
    public static void startRide(final String mode, final String title) {
        final String m = (mode == null || mode.length() == 0) ? "car" : mode;
        String t = (title == null || title.length() == 0) ? "行程" : title;
        if (t.length() > 120) t = t.substring(0, 120);
        final String tt = t;
        requestedLabel = m;
        worker.execute(new Runnable() {
            @Override public void run() {
                finishSession();
                request = new String[]{m, tt};
                requestedLabel = m;
                gate = new RideTrackMath.Gate(); failed = false; error = null;
                statusText = status();
            }
        });
    }

    public static void stopRide() {
        requestedLabel = null;
        statusText = status();
        worker.execute(new Runnable() {
            @Override public void run() {
                request = null; requestedLabel = null;
                finishSession();
                statusText = status();
            }
        });
    }

    public static String status() {
        if (error != null) return "轨迹保存失败，请检查手机存储后重新开启记录";
        if (!enabled) return "轨迹记录已关闭";
        RideSummary s = live;
        if (s != null) return "轨迹记录中 · " + distanceText(s.meters) + " · " + s.points + " 个点";
        return requestedLabel != null ? "轨迹记录已开启 · 等待有效定位" : "轨迹自动记录已开启";
    }

    public static String distanceText(double m) {
        return m < 1000 ? ((int) m) + " 米" : String.format(Locale.CHINA, "%.2f 公里", m / 1000.0);
    }

    public static String durationText(long ms) {
        long m = Math.max(0, ms) / 60000L;
        return m < 60 ? m + " 分钟" : (m / 60) + " 小时 " + (m % 60) + " 分钟";
    }

    /** BridgeService 每收到一次定位调用；无主动行程时速度 ≥4km/h 自动开一段（沿用旧行为）。 */
    public static void onFix(final double lat, final double lon, final double speedKmh, final long timeMs) {
        if (!enabled || context == null || directory == null) return;
        final long received = System.currentTimeMillis();
        worker.execute(new Runnable() {
            @Override public void run() {
                try {
                    if (request == null && session == null) {
                        if (!(speedKmh >= 4.0)) return;
                        request = new String[]{"car", "自动行程"};
                        requestedLabel = "car";
                        gate = new RideTrackMath.Gate(); failed = false; error = null;
                    }
                    if (request == null || !enabled || failed) return;
                    int accepted = gate.offer(lat, lon, timeMs, received, 15.0);
                    if (accepted == 0) return;
                    long time = RideTrackMath.timestamp(timeMs, received);
                    if (session == null) {
                        RideSummary s = new RideSummary();
                        s.id = UUID.randomUUID().toString();
                        s.title = request[1] != null && request[1].trim().length() > 0 ? request[1] : request[0];
                        s.mode = request[0]; s.start = time; s.end = time; s.meters = 0; s.points = 0;
                        s.maxKmh = 0; s.active = true;
                        save(s); // 先写元数据：异常退出也能恢复
                        writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(pointsFile(s.id), true), StandardCharsets.UTF_8));
                        session = s;
                    }
                    RideSummary s = session;
                    double speed = (Double.isFinite(speedKmh) && speedKmh >= 0 && speedKmh <= 300) ? speedKmh : 0;
                    RideSummary next = s.copy();
                    next.end = time;
                    next.meters = s.meters + gate.addedMeters;
                    next.points = s.points + 1;
                    next.maxKmh = Math.max(s.maxKmh, speed);
                    JSONObject line = new JSONObject().put("lat", lat).put("lng", lon).put("time", time)
                            .put("segment", accepted == 2).put("meters", next.meters).put("maxKmh", next.maxKmh);
                    writer.write(line.toString()); writer.newLine(); writer.flush();
                    session = next; live = next;
                    if (time - lastMetadataAt >= 10000) { save(next); lastMetadataAt = time; }
                    statusText = status();
                } catch (Throwable t) {
                    error = "storage"; failed = true;
                    try { if (writer != null) writer.close(); } catch (Throwable ignored) {}
                    writer = null; session = null; live = null;
                    statusText = status();
                }
            }
        });
    }

    public static void history(final HistoryCallback cb) {
        worker.execute(new Runnable() {
            @Override public void run() {
                List<RideSummary> out = new ArrayList<>();
                String err = null;
                try {
                    out = summaries();
                    Collections.sort(out, new Comparator<RideSummary>() {
                        @Override public int compare(RideSummary a, RideSummary b) { return Long.compare(b.start, a.start); }
                    });
                } catch (Throwable t) { err = t.getMessage(); }
                final List<RideSummary> fout = out;
                final String ferr = err;
                main.post(new Runnable() { @Override public void run() { cb.onDone(fout, ferr); } });
            }
        });
    }

    public static void preview(final String id, final PreviewCallback cb) {
        worker.execute(new Runnable() {
            @Override public void run() {
                List<RidePoint> out = new ArrayList<>();
                String err = null;
                try {
                    File file = pointsFile(id);
                    int count = 0;
                    java.io.BufferedReader cr = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
                    String ln; while ((ln = cr.readLine()) != null) count++;
                    cr.close();
                    int stride = Math.max(1, (count + 2499) / 2500);
                    RidePoint last = null;
                    int index = 0;
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
                    while ((ln = br.readLine()) != null) {
                        try {
                            RidePoint p = point(new JSONObject(ln));
                            if (p.segment) {
                                if (last != null && (out.isEmpty() || out.get(out.size() - 1) != last)) out.add(last);
                                out.add(p);
                            } else if (index % stride == 0) {
                                out.add(p);
                            }
                            index++; last = p;
                        } catch (Throwable ignored) {}
                    }
                    br.close();
                    if (last != null && (out.isEmpty() || out.get(out.size() - 1) != last)) out.add(last);
                } catch (Throwable t) { err = t.getMessage(); }
                final List<RidePoint> fout = out;
                final String ferr = err;
                main.post(new Runnable() { @Override public void run() { cb.onDone(fout, ferr); } });
            }
        });
    }

    public static void delete(final String id, final ErrorCallback cb) {
        worker.execute(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    if (session != null && session.id.equals(id)) throw new Exception("这条轨迹仍在记录，请先结束导航或巡航");
                    File p = pointsFile(id), m = metaFile(id);
                    if (p.exists() && !p.delete()) throw new Exception("删除轨迹失败");
                    if (m.exists() && !m.delete()) throw new Exception("删除记录失败");
                } catch (Throwable t) { err = t.getMessage(); }
                final String ferr = err;
                main.post(new Runnable() { @Override public void run() { cb.onDone(ferr); } });
            }
        });
    }

    public static void export(final String id, final Uri uri, final ErrorCallback cb) {
        worker.execute(new Runnable() {
            @Override public void run() {
                String err = null;
                try {
                    if (writer != null) writer.flush();
                    RideSummary summary = readSummary(metaFile(id));
                    SimpleDateFormat utc = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
                    utc.setTimeZone(TimeZone.getTimeZone("UTC"));
                    OutputStream output = context.getContentResolver().openOutputStream(uri, "wt");
                    if (output == null) throw new Exception("无法写入所选文件");
                    XmlSerializer xml = Xml.newSerializer();
                    xml.setOutput(output, "UTF-8");
                    xml.startDocument("UTF-8", true);
                    xml.startTag(null, "gpx").attribute(null, "version", "1.1").attribute(null, "creator", "探路先锋")
                            .attribute(null, "xmlns", "http://www.topografix.com/GPX/1/1");
                    xml.startTag(null, "trk").startTag(null, "name").text(summary.title).endTag(null, "name");
                    boolean segmentOpen = false;
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(pointsFile(id)), StandardCharsets.UTF_8));
                    String ln;
                    while ((ln = br.readLine()) != null) {
                        RidePoint p;
                        try { p = point(new JSONObject(ln)); } catch (Throwable t) { continue; }
                        if (p.segment || !segmentOpen) {
                            if (segmentOpen) xml.endTag(null, "trkseg");
                            xml.startTag(null, "trkseg"); segmentOpen = true;
                        }
                        double[] wgs = ChinaCoord.gcjToWgs(p.lng, p.lat);
                        xml.startTag(null, "trkpt")
                                .attribute(null, "lat", String.format(Locale.US, "%.7f", wgs[1]))
                                .attribute(null, "lon", String.format(Locale.US, "%.7f", wgs[0]))
                                .startTag(null, "time").text(utc.format(new Date(p.time))).endTag(null, "time")
                                .endTag(null, "trkpt");
                    }
                    br.close();
                    if (segmentOpen) xml.endTag(null, "trkseg");
                    xml.endTag(null, "trk").endTag(null, "gpx");
                    xml.endDocument(); xml.flush();
                    output.close();
                } catch (Throwable t) { err = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage(); }
                final String ferr = err;
                main.post(new Runnable() { @Override public void run() { cb.onDone(ferr); } });
            }
        });
    }

    // ================= 内部实现（worker 线程） =================

    private static RidePoint point(JSONObject o) throws Exception {
        RidePoint p = new RidePoint(o.getDouble("lat"), o.getDouble("lng"), o.getLong("time"), o.optBoolean("segment", false));
        if (!RideTrackMath.valid(p.lat, p.lng) || p.time <= 0) throw new Exception("bad point");
        return p;
    }

    private static String safeId(String id) throws Exception {
        if (!UUID.fromString(id).toString().equals(id)) throw new Exception("bad id");
        return id;
    }

    private static File metaFile(String id) throws Exception {
        return new File(directory, safeId(id) + ".json");
    }

    private static File pointsFile(String id) throws Exception {
        return new File(directory, safeId(id) + ".jsonl");
    }

    private static RideSummary readSummary(File f) throws Exception {
        AtomicFile af = new AtomicFile(f);
        FileInputStream in = af.openRead();
        byte[] buf = new byte[(int) Math.min(in.available() + 64, 262144)];
        int n = 0, r;
        while ((r = in.read(buf, n, buf.length - n)) > 0) { n += r; if (n >= buf.length) break; }
        in.close();
        return RideSummary.from(new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8)));
    }

    private static List<RideSummary> summaries() {
        List<RideSummary> out = new ArrayList<>();
        if (directory == null || !directory.isDirectory()) return out;
        File[] files = directory.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (!f.getName().endsWith(".json")) continue;
            try {
                RideSummary s = readSummary(f);
                if (session != null && session.id.equals(s.id)) s = session;
                out.add(s);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    private static void save(RideSummary s) {
        try {
            AtomicFile file = new AtomicFile(metaFile(s.id));
            FileOutputStream out = file.startWrite();
            try {
                out.write(s.json().toString().getBytes(StandardCharsets.UTF_8));
                file.finishWrite(out);
            } catch (Exception e) {
                file.failWrite(out);
                throw e;
            }
        } catch (Throwable ignored) {}
    }

    private static void finishSession() {
        try { if (writer != null) writer.close(); } catch (Throwable ignored) {}
        writer = null;
        if (session != null) {
            RideSummary s = session.copy();
            s.active = false;
            save(s);
        }
        session = null; live = null; lastMetadataAt = 0;
        statusText = status();
    }

    private static void recover() {
        List<RideSummary> list = summaries();
        for (RideSummary s : list) {
            if (!s.active) continue;
            int count = 0; long end = s.start; double meters = 0, speed = 0;
            try {
                File file = pointsFile(s.id);
                if (file.exists()) {
                    java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8));
                    String ln;
                    while ((ln = br.readLine()) != null) {
                        try {
                            JSONObject o = new JSONObject(ln);
                            point(o);
                            count++;
                            end = o.getLong("time");
                            meters = o.optDouble("meters", meters);
                            speed = o.optDouble("maxKmh", speed);
                        } catch (Throwable ignored) {}
                    }
                    br.close();
                }
                if (count == 0) {
                    file.delete();
                    metaFile(s.id).delete();
                } else {
                    RideSummary n = s.copy();
                    n.points = count; n.end = end; n.meters = meters; n.maxKmh = speed;
                    n.active = false; n.interrupted = true;
                    save(n);
                }
            } catch (Throwable ignored) {}
        }
    }
}
