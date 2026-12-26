package com.mirazy.navbridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/** 手机端本地 OSM 矢量瓦片地图库：下载一次周边 3x3 瓦片，之后纯内存裁剪发给副屏（参考 moto-gps 架构） */
public class MvtMap {
    private static final MvtMap INSTANCE = new MvtMap();
    public static MvtMap getInstance() { return INSTANCE; }
    private MvtMap() {}

    private static final int MVT_Z = 14;
    private static final String TILE_HOST = "https://tiles.versatiles.org/tiles/osm/";
    private static final String OFM_TILEJSON = "https://tiles.openfreemap.org/planet";
    private volatile String ofmTemplate = "";
    private volatile long ofmTplTry = 0L;
    private final Map<String, List<RoadSeg>> mvtMem = new ConcurrentHashMap<>();
    private final Map<String, List<RoadSeg>> areaMem = new ConcurrentHashMap<>();
    private final Map<String, Boolean> mvtPending = new ConcurrentHashMap<>();
    private final ExecutorService tilePool = Executors.newFixedThreadPool(3);

    public static class RoadSeg {
        public int cls;
        public String name;
        public double[][] pts; // [lon, lat]
    }

    private static class LineFeature {
        Map<String, String> props = new HashMap<>();
        List<double[][]> parts = new ArrayList<>();
    }

    private static class LayerData {
        String name = "";
        List<LineFeature> lines = new ArrayList<>();
        List<LineFeature> polys = new ArrayList<>();
    }

    private static class St {
        int pos;
    }

    private static long varint(byte[] b, St st) {
        long val = 0;
        int shift = 0;
        while (st.pos < b.length && shift < 64) {
            int x = b[st.pos++] & 0xff;
            val |= (long) (x & 0x7f) << shift;
            if ((x & 0x80) == 0) return val;
            shift += 7;
        }
        return val;
    }

    private static void skipWire(byte[] b, St st, int wt) {
        if (wt == 0) varint(b, st);
        else if (wt == 2) { int n = (int) varint(b, st); st.pos += n; }
        else if (wt == 5) st.pos += 4;
        else if (wt == 1) st.pos += 8;
        else st.pos = b.length;
        if (st.pos > b.length) st.pos = b.length;
    }

    private static int zigzag(long n) {
        return (int) ((n >>> 1) ^ (-(n & 1)));
    }

    private static String utf8(byte[] b, int from, int len) {
        return new String(b, from, len, StandardCharsets.UTF_8);
    }

    private static String readValueString(byte[] b, int from, int end) {
        St st = new St();
        st.pos = from;
        while (st.pos < end) {
            long tag = varint(b, st);
            int fn = (int) (tag >>> 3), wt = (int) (tag & 7);
            if (fn == 1 && wt == 2) {
                int n = (int) varint(b, st);
                if (n >= 0 && st.pos + n <= b.length) return utf8(b, st.pos, n);
                return "";
            } else {
                skipWire(b, st, wt);
            }
        }
        return "";
    }

    private static List<LayerData> decodeMvt(byte[] u8, int z, int tx, int ty) {
        List<LayerData> out = new ArrayList<>();
        St st = new St();
        st.pos = 0;
        while (st.pos < u8.length) {
            long tag = varint(u8, st);
            int fn = (int) (tag >>> 3), wt = (int) (tag & 7);
            if (fn != 3 || wt != 2) { skipWire(u8, st, wt); continue; }

            int llen = (int) varint(u8, st);
            int lStart = st.pos, lEnd = lStart + llen;
            if (lEnd > u8.length) break;

            String lName = "";
            int extent = 4096;
            List<String> keys = new ArrayList<>();
            List<String> vals = new ArrayList<>();
            List<Map<String, Object>> raw = new ArrayList<>();

            while (st.pos < lEnd) {
                long ltag = varint(u8, st);
                int lfn = (int) (ltag >>> 3), lwt = (int) (ltag & 7);
                if (lfn == 1 && lwt == 2) {
                    int n = (int) varint(u8, st);
                    lName = utf8(u8, st.pos, n); st.pos += n;
                } else if (lfn == 3 && lwt == 2) {
                    int n = (int) varint(u8, st);
                    keys.add(utf8(u8, st.pos, n)); st.pos += n;
                } else if (lfn == 4 && lwt == 2) {
                    int n = (int) varint(u8, st);
                    vals.add(readValueString(u8, st.pos, st.pos + n)); st.pos += n;
                } else if (lfn == 5 && lwt == 0) {
                    extent = (int) varint(u8, st);
                } else if (lfn == 2 && lwt == 2) {
                    int n = (int) varint(u8, st);
                    int fEnd = st.pos + n;
                    int ftype = 0;
                    List<Integer> tags = new ArrayList<>();
                    List<Integer> geom = new ArrayList<>();
                    while (st.pos < fEnd) {
                        long ftag = varint(u8, st);
                        int ff = (int) (ftag >>> 3), fwt = (int) (ftag & 7);
                        if (ff == 2 && fwt == 2) {
                            int len = (int) varint(u8, st);
                            int e2 = st.pos + len;
                            while (st.pos < e2) tags.add((int) varint(u8, st));
                        } else if (ff == 3 && fwt == 0) {
                            ftype = (int) varint(u8, st);
                        } else if (ff == 4 && fwt == 2) {
                            int len = (int) varint(u8, st);
                            int e2 = st.pos + len;
                            while (st.pos < e2) geom.add((int) varint(u8, st));
                        } else {
                            skipWire(u8, st, fwt);
                        }
                    }
                    st.pos = fEnd;
                    Map<String, Object> m = new HashMap<>();
                    m.put("type", ftype);
                    m.put("tags", tags);
                    m.put("geom", geom);
                    raw.add(m);
                } else {
                    skipWire(u8, st, lwt);
                }
            }
            st.pos = lEnd;

            LayerData layer = new LayerData();
            layer.name = lName;
            double nTiles = Math.pow(2, z);
            for (Map<String, Object> rf : raw) {
                int ftype = (Integer) rf.get("type");
                if (ftype != 2 && ftype != 3) continue; // LineString 或 Polygon
                LineFeature lf = new LineFeature();
                @SuppressWarnings("unchecked")
                List<Integer> tags = (List<Integer>) rf.get("tags");
                for (int k = 0; k + 1 < tags.size(); k += 2) {
                    int ki = tags.get(k), vi = tags.get(k + 1);
                    if (ki >= 0 && ki < keys.size() && vi >= 0 && vi < vals.size()) {
                        lf.props.put(keys.get(ki), vals.get(vi));
                    }
                }
                @SuppressWarnings("unchecked")
                List<Integer> geom = (List<Integer>) rf.get("geom");
                List<List<double[]>> partsList = new ArrayList<>();
                List<double[]> cur = null;
                long x = 0, y = 0;
                int i = 0;
                while (i < geom.size()) {
                    int cmdWord = geom.get(i++);
                    int cmd = cmdWord & 7, cnt = cmdWord >>> 3;
                    if (cmd == 1) {
                        for (int c = 0; c < cnt; c++) {
                            if (i + 1 >= geom.size()) break;
                            x += zigzag(geom.get(i++)); y += zigzag(geom.get(i++));
                            double lon = ((tx + x / (double) extent) / nTiles) * 360.0 - 180.0;
                            double yy = Math.PI * (1.0 - 2.0 * ((ty + y / (double) extent) / nTiles));
                            double lat = Math.toDegrees(Math.atan(Math.sinh(yy)));
                            cur = new ArrayList<>();
                            cur.add(new double[]{lon, lat});
                            partsList.add(cur);
                        }
                    } else if (cmd == 2) {
                        if (cur == null) {
                            cur = new ArrayList<>();
                            partsList.add(cur);
                        }
                        for (int c = 0; c < cnt; c++) {
                            if (i + 1 >= geom.size()) break;
                            x += zigzag(geom.get(i++)); y += zigzag(geom.get(i++));
                            double lon = ((tx + x / (double) extent) / nTiles) * 360.0 - 180.0;
                            double yy = Math.PI * (1.0 - 2.0 * ((ty + y / (double) extent) / nTiles));
                            double lat = Math.toDegrees(Math.atan(Math.sinh(yy)));
                            cur.add(new double[]{lon, lat});
                        }
                    } else if (cmd == 7) {
                        // ClosePath：命令字之后不跟坐标参数，仅结束当前环
                        cur = null;
                    } else {
                        i += cnt * 2;
                    }
                }
                int minPts = (ftype == 3) ? 3 : 2;
                for (List<double[]> part : partsList) {
                    if (part.size() >= minPts) {
                        double[][] arr = new double[part.size()][];
                        for (int k = 0; k < part.size(); k++) arr[k] = part.get(k);
                        lf.parts.add(arr);
                    }
                }
                if (lf.parts.size() > 0) {
                    if (ftype == 3) layer.polys.add(lf); else layer.lines.add(lf);
                }
            }
            out.add(layer);
        }
        return out;
    }


    private static boolean skipKind(String k) {
        if (k == null) return true;
        return k.matches("^(subway|rail|railway|tram|narrow_gauge|light_rail|monorail|funicular|footway|steps|path|track|platform|ferry|cycleway|corridor|elevator|bridleway|ski)$");
    }

    private static int kindCls(String k) {
        String s = k == null ? "" : k.toLowerCase();
        if (s.matches("^(motorway|trunk|primary).*")) return 4;
        if (s.matches("^(secondary|tertiary).*")) return 3;
        if (s.matches("^(residential|unclassified|living_street|pedestrian|road|minor|service).*")) return 2;
        return 1;
    }

    private static int[] lonLatToTile(double lon, double lat, int z) {
        double n = Math.pow(2, z);
        int x = (int) Math.floor((lon + 180.0) / 360.0 * n);
        double lr = Math.toRadians(lat);
        int y = (int) Math.floor((1.0 - Math.log(Math.tan(lr) + 1.0 / Math.cos(lr)) / Math.PI) / 2.0 * n);
        return new int[]{x, y};
    }

    private String resolveOfmTemplate() {
        long now = System.currentTimeMillis();
        if (ofmTemplate.length() > 0) return ofmTemplate;
        if (now - ofmTplTry < 10 * 60 * 1000L) return "";
        ofmTplTry = now;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(OFM_TILEJSON).openConnection();
            c.setConnectTimeout(6000);
            c.setReadTimeout(8000);
            c.setRequestProperty("User-Agent", "NavBridge/3.8 android-map");
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
            in.close();
            JSONObject tj = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            JSONArray ts = tj.optJSONArray("tiles");
            if (ts != null && ts.length() > 0) ofmTemplate = ts.getString(0);
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return ofmTemplate;
    }

    private byte[] httpGetBytes(String urlStr, int timeoutMs) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setRequestProperty("Accept-Encoding", "gzip");
        c.setRequestProperty("User-Agent", "NavBridge/3.8 android-map");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
            in.close();
            byte[] raw = bos.toByteArray();
            boolean gzHdr = c.getContentEncoding() != null && c.getContentEncoding().toLowerCase().contains("gzip");
            if (gzHdr || (raw.length > 2 && (raw[0] & 0xff) == 0x1f && (raw[1] & 0xff) == 0x8b)) {
                ByteArrayOutputStream un = new ByteArrayOutputStream();
                GZIPInputStream gin = new GZIPInputStream(new java.io.ByteArrayInputStream(raw));
                while ((r = gin.read(buf)) != -1) un.write(buf, 0, r);
                gin.close();
                return un.toByteArray();
            }
            return raw;
        } finally {
            c.disconnect();
        }
    }

    private void loadOneTile(final int z, final int x, final int y) {
        final String key = z + "/" + x + "/" + y;
        if (mvtMem.containsKey(key)) return;
        if (mvtPending.putIfAbsent(key, Boolean.TRUE) != null) return;
        tilePool.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    byte[] bytes = null;
                    String tpl = resolveOfmTemplate();
                    if (tpl.length() > 0) {
                        String u1 = tpl.replace("{z}", String.valueOf(z)).replace("{x}", String.valueOf(x)).replace("{y}", String.valueOf(y));
                        try { bytes = httpGetBytes(u1, 9000); } catch (Throwable ignored) {}
                    }
                    if (bytes == null) bytes = httpGetBytes(TILE_HOST + key, 10000);
                    List<LayerData> layers = decodeMvt(bytes, z, x, y);
                    LayerData streetsL = null, labelsL = null, transL = null, transNameL = null;
                    for (LayerData l : layers) {
                        if ("streets".equals(l.name)) streetsL = l;
                        if ("street_labels".equals(l.name)) labelsL = l;
                        if ("transportation".equals(l.name)) transL = l;
                        if ("transportation_name".equals(l.name)) transNameL = l;
                    }
                    if (streetsL == null && transL != null) streetsL = transL;
                    if (labelsL == null && transNameL != null) labelsL = transNameL;
                    List<double[]> labelPts = new ArrayList<>();
                    List<String> labelNames = new ArrayList<>();
                    if (labelsL != null) {
                        for (LineFeature lf : labelsL.lines) {
                            String kind = lf.props.get("kind");
                            if (kind != null && kind.matches(".*(subway|rail|tram).*")) continue;
                            String nm = lf.props.containsKey("name_zh") ? lf.props.get("name_zh") : lf.props.get("name");
                            if (nm == null || nm.length() == 0) nm = lf.props.get("name");
                            if (nm == null || !nm.matches(".*[\\u4e00-\\u9fa5].*")) continue;
                            for (double[][] part : lf.parts) {
                                for (double[] p : part) {
                                    labelPts.add(p);
                                    labelNames.add(nm);
                                }
                            }
                        }
                    }
                    List<RoadSeg> roads = new ArrayList<>();
                    if (streetsL != null) {
                        for (LineFeature lf : streetsL.lines) {
                            String k = lf.props.get("kind");
                            if (skipKind(k)) continue;
                            for (double[][] part : lf.parts) {
                                if (part.length < 2) continue;
                                double[] mid = part[part.length / 2];
                                String best = "";
                                double bestD2 = 0.00035 * 0.00035;
                                for (int j = 0; j < labelPts.size(); j++) {
                                    double[] lp = labelPts.get(j);
                                    double dx = lp[0] - mid[0], dy = lp[1] - mid[1];
                                    double d2 = dx * dx + dy * dy;
                                    if (d2 < bestD2) { bestD2 = d2; best = labelNames.get(j); }
                                }
                                RoadSeg rs = new RoadSeg();
                                rs.cls = kindCls(k);
                                rs.name = best;
                                rs.pts = part;
                                roads.add(rs);
                            }
                        }
                    }
                    List<RoadSeg> areas = new ArrayList<>();
                    for (LayerData l : layers) {
                        if (l.polys == null || l.polys.isEmpty()) continue;
                        int akind = polyLayerKind(l.name);
                        if (akind == -1) continue;
                        for (LineFeature lf : l.polys) {
                            int k;
                            if (akind == 0) k = landuseKindOf(lf.props, l.name);
                            else if (akind == 1 && "tunnel".equals(lf.props.get("brunnel"))) continue;
                            else if (akind == 3 && ("1".equals(lf.props.get("underground")) || "yes".equals(lf.props.get("underground")))) continue;
                            else k = akind;
                            if (k == 0) continue;
                            for (double[][] part : lf.parts) {
                                if (part.length < 3) continue;
                                RoadSeg rs = new RoadSeg();
                                rs.cls = k;
                                rs.pts = part;
                                areas.add(rs);
                            }
                        }
                    }
                    mvtMem.put(key, roads);
                    areaMem.put(key, areas);
                    if (mvtMem.size() > 45) {
                        String first = mvtMem.keySet().iterator().next();
                        mvtMem.remove(first);
                        areaMem.remove(first);
                    }
                } catch (Throwable ignored) {
                } finally {
                    mvtPending.remove(key);
                }
            }
        });
    }

    private static int polyLayerKind(String lname) {
        if (lname == null) return -1;
        if (lname.equals("water") || lname.equals("water_polygon") || lname.equals("water_polygons")) return 1;
        if (lname.equals("park")) return 2;
        if (lname.equals("landuse") || lname.equals("landcover") || lname.equals("leisure")) return 0; // 看属性细分
        if (lname.equals("building") || lname.equals("buildings")) return 3;
        return -1;
    }

    private static int landuseKindOf(Map<String, String> props, String lname) {
        String cls = firstProp(props, "class");
        if (cls == null) cls = firstProp(props, "kind");
        if (cls == null) cls = firstProp(props, "landuse");
        if (cls == null) cls = firstProp(props, "leisure");
        String s = cls != null ? cls.toLowerCase(java.util.Locale.US) : "";
        if (lname.equals("landcover")) {
            return s.matches("^(grass|wood|wetland|scrub)$") ? 2 : 0;
        }
        if (s.matches("^(residential|commercial|retail)$")) return 4; // 城市街区灰地块
        if (s.matches("^(grass|park|garden|pitch|playground|meadow|forest|wood|recreation_ground|village_green|golf_course|nature_reserve)$")) return 2;
        return parkKindOf(props);
    }

    private static int parkKindOf(Map<String, String> props) {
        String k = firstProp(props, "kind");
        if (k == null) k = firstProp(props, "class");
        if (k == null) k = firstProp(props, "landuse");
        if (k == null) k = firstProp(props, "leisure");
        if (k == null) k = firstProp(props, "landcover");
        if (k == null) return 2;
        String s = k.toLowerCase(java.util.Locale.US);
        // 明确排除非绿地的 landuse（住宅、商业、工业、道路、农田非公园等不涂成公园绿）
        if (s.matches("^(residential|commercial|industrial|retail|railway|highway|road|cemetery|quarry|farmland|farm|orchard|vineyard)$")) return 0;
        if (s.contains("park") || s.contains("forest") || s.contains("wood") || s.contains("grass")
                || s.contains("garden") || s.contains("meadow") || s.contains("leisure") || s.contains("recreation")
                || s.contains("pitch") || s.contains("golf") || s.contains("playground") || s.contains("green")
                || s.contains("scrub") || s.contains("heath") || s.contains("reserve") || s.contains("natural")) return 2;
        return 0;
    }

    private static String firstProp(Map<String, String> p, String k) {
        String v = p.get(k);
        return (v != null && v.length() > 0) ? v : null;
    }

    /** Sutherland–Hodgman 矩形多边形裁剪（保证自车在大公园/大湖内部时多边形仍能完整覆盖屏幕） */
    private static List<double[]> clipRingBox(List<double[]> in, double B) {
        List<double[]> cur = new ArrayList<>(in);
        double[] bounds = {-B, B};
        for (int axis = 0; axis < 2; axis++) {
            for (int bi = 0; bi < 2; bi++) {
                double lim = bounds[bi];
                boolean keepGreater = (bi == 0);
                List<double[]> out = new ArrayList<>();
                int n = cur.size();
                if (n == 0) return out;
                for (int i = 0; i < n; i++) {
                    double[] a = cur.get(i);
                    double[] b = cur.get((i + 1) % n);
                    boolean ain = keepGreater ? (a[axis] >= lim) : (a[axis] <= lim);
                    boolean bin = keepGreater ? (b[axis] >= lim) : (b[axis] <= lim);
                    if (ain) out.add(a);
                    if (ain != bin) {
                        double t = (lim - a[axis]) / (b[axis] - a[axis]);
                        double na = a[0] + t * (b[0] - a[0]);
                        double nb = a[1] + t * (b[1] - a[1]);
                        out.add(new double[]{na, nb});
                    }
                }
                cur = out;
            }
        }
        return cur;
    }

    private static double ringArea(List<double[]> r) {
        double s = 0;
        for (int i = 0; i < r.size(); i++) {
            double[] a = r.get(i), b = r.get((i + 1) % r.size());
            s += a[0] * b[1] - b[0] * a[1];
        }
        return Math.abs(s) * 0.5;
    }

    /** 纯内存裁剪周边真实水系(kind=1)、绿地公园(kind=2)、建筑轮廓(kind=3) 多边形 JSON */
    public JSONArray buildAreasJson(double lat, double lon, float mpp) {
        JSONArray outArr = new JSONArray();
        if (lat == 0 && lon == 0) return outArr;
        requestAreaTiles(lat, lon);
        double mLon = 111320 * Math.cos(Math.toRadians(lat));
        final double B = Math.min(1600.0, Math.max(520.0, 240.0 * mpp));
        class Item { int kind; List<int[]> pts; double dist; }
        List<Item> blocks = new ArrayList<>(), waters = new ArrayList<>(), parks = new ArrayList<>(), blds = new ArrayList<>();

        for (List<RoadSeg> list : areaMem.values()) {
            for (RoadSeg rs : list) {
                if (rs.pts == null || rs.pts.length < 3) continue;
                List<double[]> rawM = new ArrayList<>();
                double cx = 0, cy = 0;
                for (double[] p : rs.pts) {
                    double mx = (p[0] - lon) * mLon, my = (p[1] - lat) * 110574.0;
                    rawM.add(new double[]{mx, my});
                    cx += mx; cy += my;
                }
                cx /= rawM.size(); cy /= rawM.size();
                // 快速包围剔除离得特别远的多边形
                if (Math.abs(cx) > B + 900 || Math.abs(cy) > B + 900) continue;
                List<double[]> clipped = clipRingBox(rawM, B);
                if (clipped.size() < 3) continue;
                double area = ringArea(clipped);
                double minA = rs.cls == 3 ? 30.0 : (rs.cls == 4 ? 400.0 : 120.0);
                if (area < minA) continue;
                // 去重相邻近点并抽稀至 22 点以内
                List<double[]> clean = new ArrayList<>();
                for (double[] q : clipped) {
                    if (clean.isEmpty() || Math.hypot(q[0] - clean.get(clean.size() - 1)[0], q[1] - clean.get(clean.size() - 1)[1]) >= 2.0) clean.add(q);
                }
                if (clean.size() >= 3 && Math.hypot(clean.get(0)[0] - clean.get(clean.size() - 1)[0], clean.get(0)[1] - clean.get(clean.size() - 1)[1]) < 2.0) {
                    clean.remove(clean.size() - 1);
                }
                if (clean.size() < 3) continue;
                int targetN = 22;
                List<int[]> dec = new ArrayList<>();
                if (clean.size() <= targetN) {
                    for (double[] q : clean) dec.add(new int[]{(int) Math.round(q[0]), (int) Math.round(q[1])});
                } else {
                    for (int i = 0; i < targetN; i++) {
                        int idx = (int) Math.round(i * (clean.size() - 1) / (double) (targetN - 1));
                        double[] q = clean.get(idx);
                        int px = (int) Math.round(q[0]), py = (int) Math.round(q[1]);
                        if (dec.isEmpty()) dec.add(new int[]{px, py});
                        else {
                            int[] lp = dec.get(dec.size() - 1);
                            if (lp[0] != px || lp[1] != py) dec.add(new int[]{px, py});
                        }
                    }
                }
                if (dec.size() < 3) continue;
                Item it = new Item();
                it.kind = rs.cls; it.pts = dec; it.dist = cx * cx + cy * cy;
                if (it.kind == 1) waters.add(it);
                else if (it.kind == 2) parks.add(it);
                else if (it.kind == 4) blocks.add(it);
                else blds.add(it);
            }
        }
        java.util.Comparator<Item> cmp = new java.util.Comparator<Item>() {
            @Override public int compare(Item a, Item b) { return Double.compare(a.dist, b.dist); }
        };
        java.util.Collections.sort(blocks, cmp);
        java.util.Collections.sort(waters, cmp);
        java.util.Collections.sort(parks, cmp);
        java.util.Collections.sort(blds, cmp);
        // 3D 立体楼块优先下发：BLE packAreas 上限 38 条，建筑放最前确保不被水系/街区挤掉
        List<Item> chosen = new ArrayList<>();
        for (int i = 0; i < blds.size() && i < 22; i++) chosen.add(blds.get(i));
        for (int i = 0; i < waters.size() && i < 6; i++) chosen.add(waters.get(i));
        for (int i = 0; i < parks.size() && i < 5; i++) chosen.add(parks.get(i));
        for (int i = 0; i < blocks.size() && i < 5; i++) chosen.add(blocks.get(i));

        for (Item it : chosen) {
            try {
                JSONArray pr = new JSONArray();
                for (int[] q : it.pts) { pr.put(q[0]); pr.put(q[1]); }
                JSONObject obj = new JSONObject();
                obj.put("k", it.kind);
                obj.put("p", pr);
                outArr.put(obj);
            } catch (Exception ignored) {}
        }
        return outArr;
    }

    /** 异步确保周边 3x3 瓦片在拉取中（非阻塞，立即返回） */
    public void requestAreaTiles(double lat, double lon) {
        final int[] c = lonLatToTile(lon, lat, MVT_Z);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                loadOneTile(MVT_Z, c[0] + dx, c[1] + dy);
            }
        }
    }

    public int cachedRoadCount() {
        int n = 0;
        for (List<RoadSeg> l : mvtMem.values()) n += l.size();
        return n;
    }

    private static double[] clipSeg(double x0, double y0, double x1, double y1, double bx, double by) {
        double t0 = 0, t1 = 1;
        double dx = x1 - x0, dy = y1 - y0;
        double[] p = {-dx, dx, -dy, dy};
        double[] q = {x0 + bx, bx - x0, y0 + by, by - y0};
        for (int i = 0; i < 4; i++) {
            if (Math.abs(p[i]) < 1e-9) { if (q[i] < 0) return null; }
            else {
                double r = q[i] / p[i];
                if (p[i] < 0) { if (r > t1) return null; if (r > t0) t0 = r; }
                else { if (r < t0) return null; if (r < t1) t1 = r; }
            }
        }
        return new double[]{x0 + t0 * dx, y0 + t0 * dy, x0 + t1 * dx, y0 + t1 * dy};
    }

    private static double distSeg(double x1, double y1, double x2, double y2) {
        double dx = x2 - x1, dy = y2 - y1, l2 = dx * dx + dy * dy;
        if (l2 < 1e-6) return Math.hypot(x1, y1);
        double t = Math.max(0, Math.min(1, -(x1 * dx + y1 * dy) / l2));
        return Math.hypot(x1 + t * dx, y1 + t * dy);
    }

    private static class RunItem {
        int c;
        List<int[]> p;
        double d;
        boolean used = false;
    }

    /** 纯本地内存裁剪周边道路（零网络等待），输出给副屏的 roads JSON 数组 */
    public JSONArray buildRoadsJson(double lat, double lon, float mpp) {
        JSONArray outArr = new JSONArray();
        if (lat == 0 && lon == 0) return outArr;
        requestAreaTiles(lat, lon);

        double mLon = 111320 * Math.cos(Math.toRadians(lat));
        final double BX = Math.min(1600.0, Math.max(430.0, 195.0 * mpp));
        final double BY = Math.min(1600.0, Math.max(400.0, 205.0 * mpp));
        List<RunItem> runs = new ArrayList<>();
        String bestName = "";
        double bestNameD = 1e9;

        for (List<RoadSeg> list : mvtMem.values()) {
            for (RoadSeg w : list) {
                if (w.name != null && w.name.length() > 0) {
                    for (double[] p : w.pts) {
                        double d = Math.hypot((p[0] - lon) * mLon, (p[1] - lat) * 110574.0);
                        if (d < bestNameD) { bestNameD = d; bestName = w.name; }
                    }
                }
                double[][] loc = new double[w.pts.length][];
                for (int i = 0; i < w.pts.length; i++) {
                    loc[i] = new double[]{(w.pts[i][0] - lon) * mLon, (w.pts[i][1] - lat) * 110574.0};
                }
                List<int[]> run = null;
                double runLen = 0;
                for (int i = 0; i < loc.length - 1; i++) {
                    double[] a = loc[i], b = loc[i + 1];
                    if (Math.min(a[0], b[0]) > BX || Math.max(a[0], b[0]) < -BX || Math.min(a[1], b[1]) > BY || Math.max(a[1], b[1]) < -BY) {
                        run = null; runLen = 0; continue;
                    }
                    double[] c = clipSeg(a[0], a[1], b[0], b[1], BX, BY);
                    if (c == null) { run = null; runLen = 0; continue; }
                    int sx = (int) Math.round(c[0]), sy = (int) Math.round(c[1]);
                    int ex = (int) Math.round(c[2]), ey = (int) Math.round(c[3]);
                    if (run != null && run.size() > 0) {
                        int[] lp = run.get(run.size() - 1);
                        if (Math.hypot(lp[0] - sx, lp[1] - sy) <= 2.0) {
                            if (lp[0] != ex || lp[1] != ey) {
                                run.add(new int[]{ex, ey});
                                runLen += Math.hypot(ex - lp[0], ey - lp[1]);
                            }
                            continue;
                        }
                    }
                    if (run != null && runLen >= 22 && run.size() >= 2) {
                        double d = 1e9;
                        for (int k = 0; k < run.size() - 1; k++) {
                            d = Math.min(d, distSeg(run.get(k)[0], run.get(k)[1], run.get(k + 1)[0], run.get(k + 1)[1]));
                        }
                        RunItem ri = new RunItem(); ri.c = w.cls; ri.p = run; ri.d = d; runs.add(ri);
                    }
                    run = new ArrayList<>();
                    run.add(new int[]{sx, sy});
                    run.add(new int[]{ex, ey});
                    runLen = Math.hypot(ex - sx, ey - sy);
                }
                if (run != null && runLen >= 22 && run.size() >= 2) {
                    double d = 1e9;
                    for (int k = 0; k < run.size() - 1; k++) {
                        d = Math.min(d, distSeg(run.get(k)[0], run.get(k)[1], run.get(k + 1)[0], run.get(k + 1)[1]));
                    }
                    RunItem ri = new RunItem(); ri.c = w.cls; ri.p = run; ri.d = d; runs.add(ri);
                }
            }
        }

        if (bestNameD < 55 && bestName.length() > 0) lastNearbyRoadName = bestName;

        final int[] quota = {0, 12, 18, 10, 8}; // index by cls
        final int[] cntByCls = {0, 0, 0, 0, 0};
        List<RunItem> chosen = new ArrayList<>();
        for (int cls = 4; cls >= 1; cls--) {
            for (RunItem r : runs) {
                if (r.c != cls || r.used) continue;
                if (cntByCls[cls] < quota[cls]) { r.used = true; cntByCls[cls]++; chosen.add(r); }
            }
        }
        // 按距骑手距离补齐至 64
        List<RunItem> rest = new ArrayList<>();
        for (RunItem r : runs) if (!r.used) rest.add(r);
        java.util.Collections.sort(rest, new java.util.Comparator<RunItem>() {
            @Override public int compare(RunItem a, RunItem b) { return Double.compare(a.d, b.d); }
        });
        for (RunItem r : rest) {
            if (chosen.size() >= 40) break;
            chosen.add(r);
        }

        for (RunItem o : chosen) {
            try {
                List<int[]> src = o.p;
                List<int[]> dec = new ArrayList<>();
                if (src.size() <= 24) {
                    dec = src;
                } else {
                    int step = (int) Math.ceil(src.size() / 24.0);
                    for (int i = 0; i < src.size(); i++) {
                        if (i % step == 0 || i == src.size() - 1) dec.add(src.get(i));
                    }
                }
                JSONArray pr = new JSONArray();
                // 固件 parse_pairs 要求扁平数字数组 [x1,y1,x2,y2,...]
                for (int[] q : dec) {
                    pr.put(q[0]); pr.put(q[1]);
                }
                JSONObject obj = new JSONObject();
                obj.put("c", o.c);
                obj.put("p", pr);
                outArr.put(obj);
            } catch (Exception ignored) {}
        }
        return outArr;
    }

    public volatile String lastNearbyRoadName = "";
}
