package com.mirazy.navbridge;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析高德地图分享文本/链接，提取 GCJ-02 起终点与出行方式。
 * 覆盖：
 *  - uri.amap.com/navigation?from=lon,lat,name&to=lon,lat,name / marker?position=lon,lat,name
 *  - ditu.amap.com/dir?from[lnglat]=... / m.amap.com/navi?...
 *  - surl.amap.com 短链 302 → wb.amap.com/?r=纬度,经度,名称,纬度,经度,名称,...（二次 URL 编码）
 *  - m.amap.com/callAPP?android=...%26slat%3D...%26slon%3D...%26dlat%3D...%26dlon%3D...（多层嵌套编码）
 *  - amapuri://route/plan/?slat=...&slon=...&dlat=...&dlon=...
 * 只有终点时也允许返回（fromLon=0 表示由 App 用手机定位兜底起点）。
 */
public class AmapShare {
    public static class Route {
        public double fromLon, fromLat, toLon, toLat;
        public String fromName = "";
        public String toName = "";
        public String mode = "";   // car / bike / walk；空表示沿用用户在 App 里选的出行方式
        public int policy = 0;
        public String url = "";
    }

    private static final Pattern URL_PAT = Pattern.compile(
            "(?:https?|amapuri|amap)://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+");
    private static final String UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36";

    /** 从任意分享文本中解析高德路线；无法识别返回 null。需在后台线程调用。 */
    public static Route parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;

        List<String> candidates = new ArrayList<String>();
        candidates.add(text);

        // 1) 先不联网，直接从原文里的所有链接提取（含 r= / from= / to= / slat&slon 等）
        List<String> urls = new ArrayList<String>();
        Matcher m = URL_PAT.matcher(text);
        while (m.find()) {
            String u = cleanTail(m.group());
            if (!urls.contains(u)) urls.add(u);
        }
        for (String u : urls) {
            Route r = extractFromBlobs(u);
            if (r != null) { r.url = u; return r; }
        }

        // 2) 短链逐个展开：每一跳都尝试提取，拿到终点坐标立刻返回，避免掉进 callAPP 推广页
        for (String u : urls) {
            String cur = u;
            for (int hop = 0; hop < 6 && cur != null && cur.startsWith("http"); hop++) {
                HopResult hr = fetchOnce(cur);
                for (String loc : hr.locations) {
                    candidates.add(loc);
                    Route r = extractFromBlobs(loc);
                    if (r != null) { r.url = loc; return r; }
                }
                if (hr.finalUrl != null && !hr.finalUrl.equals(cur)) {
                    candidates.add(hr.finalUrl);
                    Route r = extractFromBlobs(hr.finalUrl);
                    if (r != null) { r.url = hr.finalUrl; return r; }
                }
                if (hr.bodyText != null && hr.bodyText.length() > 0) {
                    Route r = extractFromBlobs(hr.bodyText);
                    if (r != null) { r.url = cur; return r; }
                }
                if (hr.nextHttpUrl == null || hr.nextHttpUrl.equals(cur)) break;
                cur = hr.nextHttpUrl;
            }
        }

        // 3) 聚合兜底（跨多跳参数合并查找一次）
        for (String c : candidates) {
            Route r = extractFromBlobs(c);
            if (r != null) return r;
        }
        return null;
    }

    private static class HopResult {
        String finalUrl;
        String nextHttpUrl;
        String bodyText;
        List<String> locations = new ArrayList<String>();
    }

    private static HopResult fetchOnce(String urlStr) {
        HopResult out = new HopResult();
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            conn = (HttpURLConnection) u.openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Referer", "https://www.amap.com/");
            int code = conn.getResponseCode();
            String loc = conn.getHeaderField("Location");
            out.finalUrl = conn.getURL() != null ? conn.getURL().toString() : urlStr;
            if (loc != null && loc.length() > 0) {
                out.locations.add(loc);
                String abs = loc;
                if (loc.startsWith("/")) {
                    try {
                        abs = new URL(u, loc).toString();
                    } catch (Exception ignored) {}
                }
                if (abs.startsWith("http://") || abs.startsWith("https://")) out.nextHttpUrl = abs;
            } else if (code >= 200 && code < 300) {
                out.nextHttpUrl = out.finalUrl;
                String ct = conn.getContentType();
                if (ct == null || ct.contains("text") || ct.contains("html") || ct.contains("json")) {
                    InputStream in = conn.getInputStream();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n, total = 0;
                    while ((n = in.read(buf)) > 0 && total < 160000) {
                        bos.write(buf, 0, n);
                        total += n;
                    }
                    in.close();
                    out.bodyText = new String(bos.toByteArray(), "UTF-8");
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    /** 从任意字符串（URL、Location、HTML、多层编码参数）里尽力提取坐标。 */
    private static Route extractFromBlobs(String raw) {
        if (raw == null || raw.length() == 0) return null;

        List<String> blobs = new ArrayList<String>();
        blobs.add(raw);
        String dec = raw;
        for (int i = 0; i < 3; i++) {
            String next = urlDecode(dec);
            if (next.equals(dec)) break;
            blobs.add(next);
            dec = next;
        }

        // 收集所有解码层里的 key=value 参数到一个合并 map（后面的不覆盖已有非空值）
        Map<String, String> kv = new HashMap<String, String>();
        for (String b : blobs) {
            collectPairs(b, kv);
            // 把嵌在参数值里的 & 分隔串也再拆一层
            List<String> vals = new ArrayList<String>(kv.values());
            for (String v : vals) collectPairs(v, kv);
        }

        double[] from = coordFromKeys(kv, "from", "from[lnglat]", "start", "origin", "sname_pos");
        double[] to = coordFromKeys(kv, "to", "to[lnglat]", "dest", "destination", "position", "end");

        String fromName = decodeName(firstNonEmpty(kv.get("from[name]"), nameFromPart(firstNonEmptyStr(kv.get("from"))),
                kv.get("startname"), kv.get("sname"), kv.get("originname")));
        String toName = decodeName(firstNonEmpty(kv.get("to[name]"), nameFromPart(firstNonEmptyStr(kv.get("to"))),
                kv.get("destname"), kv.get("dname"), kv.get("name")));

        // slat/slon、dlat/dlon 形式（lat 在前）
        if (from == null) {
            double[] s = latLonPair(kv.get("slat"), kv.get("slon"), true);
            if (s != null) from = s;
        }
        if (to == null) {
            double[] d = latLonPair(kv.get("dlat"), kv.get("dlon"), true);
            if (d != null) to = d;
        }
        if (from == null) {
            double[] s = latLonPair(kv.get("fromlat"), kv.get("fromlon"), false);
            if (s != null) from = s;
        }
        if (to == null) {
            double[] d = latLonPair(kv.get("tolat"), kv.get("tolon"), false);
            if (d != null) to = d;
        }

        // r 参数：lat,lon,name,lat,lon,name,...（wb.amap.com 分享主力格式）
        if (to == null || from == null) {
            for (String b : blobs) {
                int idx = indexParam(b, "r");
                if (idx < 0) continue;
                String rraw = substringParam(b, idx);
                for (int i = 0; i < 3; i++) {
                    String decR = urlDecode(rraw);
                    String[] parts = decR.replace('，', ',').split(",");
                    List<double[]> pairs = new ArrayList<double[]>();
                    List<String> names = new ArrayList<String>();
                    for (int p = 0; p + 1 < parts.length; p++) {
                        Double a = parseDoubleSafe(parts[p]);
                        Double c = parseDoubleSafe(parts[p + 1]);
                        if (a != null && c != null) {
                            double[] xy = autoOrderLonLat(a, c);
                            if (xy != null) {
                                pairs.add(xy);
                                String nm = (p + 2 < parts.length) ? decodeName(parts[p + 2].trim()) : "";
                                names.add(nm);
                                p += 1;
                            }
                        }
                    }
                    if (pairs.size() >= 1) {
                        if (from == null && pairs.size() >= 2) {
                            from = pairs.get(0);
                            if (fromName.length() == 0) fromName = names.get(0);
                        }
                        if (to == null) {
                            to = pairs.get(pairs.size() - 1);
                            if (toName.length() == 0) toName = names.get(names.size() - 1);
                        }
                        break;
                    }
                    rraw = decR;
                }
            }
        }

        // 最后兜底：在解码文本里直接找中国境内经纬度对（优先带 position/to 上下文）
        if (to == null) {
            for (String b : blobs) {
                Matcher cm = Pattern.compile("(?<![0-9.])(\\d{2,3}\\.\\d{3,})\\s*[,，]\\s*(\\d{2}\\.\\d{3,})(?![0-9.])").matcher(b);
                while (cm.find()) {
                    double a = Double.parseDouble(cm.group(1));
                    double c = Double.parseDouble(cm.group(2));
                    double[] xy = autoOrderLonLat(a, c);
                    if (xy != null) {
                        int posStart = Math.max(0, cm.start() - 24);
                        String ctx = b.substring(posStart, cm.start()).toLowerCase(Locale.US);
                        if (ctx.contains("lon") || ctx.contains("lat")) {
                            // lon=...,lat=... 拆开单独匹配时跳过纯 lat/lon 标签误配
                            if (ctx.matches(".*(slat|slon|dlat|dlon|fromlat|fromlon|tolat|tolon)\\s*=\\s*$")) continue;
                        }
                        to = xy;
                        break;
                    }
                }
                if (to != null) break;
            }
        }

        if (to == null) return null;
        if (!plausible(to[0], to[1])) return null;

        Route r = new Route();
        r.toLon = to[0]; r.toLat = to[1]; r.toName = cleanPoiName(toName);
        if (from != null && plausible(from[0], from[1])) {
            r.fromLon = from[0]; r.fromLat = from[1]; r.fromName = cleanPoiName(fromName);
        }

        String mstr = firstNonEmpty(kv.get("mode"), kv.get("naviBy"), kv.get("m"), kv.get("type"), "");
        if (mstr != null && mstr.length() > 0) {
            String ml = mstr.toLowerCase(Locale.US).trim();
            if (ml.contains("bike") || ml.contains("ride") || ml.contains("bicycl")) r.mode = "bike";
            else if (ml.contains("walk")) r.mode = "walk";
            else if (ml.contains("car") || ml.contains("drive")) r.mode = "car";
        }
        return r;
    }

    private static void collectPairs(String s, Map<String, String> kv) {
        if (s == null) return;
        // 先按 ? 或 & 或 ; 切段，再找 key=value
        String norm = s.replace('？', '?').replace('；', ';').replace('；', '&');
        String[] segs = norm.split("[?&;\\n\\s\"'<>\\\\]+");
        for (String seg : segs) {
            int eq = seg.indexOf('=');
            if (eq <= 0 || eq >= seg.length() - 1) continue;
            String k = seg.substring(0, eq).trim();
            String v = seg.substring(eq + 1).trim();
            // key 里若带路径前缀只取最后一段（如 ?dlon= 或 "dlon=）
            int cut = Math.max(Math.max(k.lastIndexOf('?'), k.lastIndexOf('&')), k.lastIndexOf('/'));
            if (cut >= 0 && cut + 1 < k.length()) k = k.substring(cut + 1);
            if (!k.matches("[A-Za-z_][A-Za-z0-9_\\[\\]]*")) continue;
            String decV = decodeName(v);
            if (!kv.containsKey(k) || kv.get(k) == null || kv.get(k).length() == 0) {
                kv.put(k, decV);
            }
            // 大小写兼容的小写键（仅限非 lnglat 组合键）
            if (!kv.containsKey(k.toLowerCase(Locale.US))) kv.put(k.toLowerCase(Locale.US), decV);
        }
    }

    private static int indexParam(String s, String key) {
        String p1 = "?" + key + "=";
        int i = s.indexOf(p1);
        if (i >= 0) return i + 1;
        String p2 = "&" + key + "=";
        i = s.indexOf(p2);
        if (i >= 0) return i + 1;
        return -1;
    }

    private static String substringParam(String s, int startIdx) {
        String sub = s.substring(startIdx);
        int eq = sub.indexOf('=');
        if (eq >= 0) sub = sub.substring(eq + 1);
        int amp = sub.indexOf('&');
        if (amp > 0) sub = sub.substring(0, amp);
        int hash = sub.indexOf('#');
        if (hash > 0) sub = sub.substring(0, hash);
        return sub;
    }

    private static double[] coordFromKeys(Map<String, String> kv, String... keys) {
        for (String k : keys) {
            double[] c = coord(kv.get(k));
            if (c != null) return c;
        }
        return null;
    }

    private static double[] coord(String s) {
        if (s == null) return null;
        String[] p = decodeName(s).replace('，', ',').split(",");
        for (int i = 0; i + 1 < p.length; i++) {
            Double a = parseDoubleSafe(p[i]);
            Double c = parseDoubleSafe(p[i + 1]);
            if (a != null && c != null) {
                double[] xy = autoOrderLonLat(a, c);
                if (xy != null) return xy;
            }
        }
        return null;
    }

    private static double[] latLonPair(String s1, String s2, boolean latFirst) {
        Double a = parseDoubleSafe(s1);
        Double b = parseDoubleSafe(s2);
        if (a == null || b == null) return null;
        if (latFirst) return autoOrderLonLat(a, b);
        return plausible(a, b) ? new double[]{a, b} : null;
    }

    /** 自动判断 (a,b) 是 (lon,lat) 还是 (lat,lon)，统一返回 [lon,lat]。 */
    private static double[] autoOrderLonLat(double a, double b) {
        if (a >= 70.0 && a <= 140.0 && b >= 15.0 && b <= 55.0) return new double[]{a, b};
        if (b >= 70.0 && b <= 140.0 && a >= 15.0 && a <= 55.0) return new double[]{b, a};
        return null;
    }

    private static Double parseDoubleSafe(String s) {
        if (s == null) return null;
        try {
            String t = s.trim();
            if (t.length() == 0 || t.length() > 24) return null;
            return Double.parseDouble(t);
        } catch (Exception e) {
            return null;
        }
    }

    private static String cleanTail(String url) {
        String u = url;
        while (u.endsWith("。") || u.endsWith("）") || u.endsWith(")")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String decodeName(String s) {
        if (s == null) return "";
        String cur = s;
        for (int i = 0; i < 3 && cur.contains("%"); i++) {
            String next = urlDecode(cur);
            if (next.equals(cur)) break;
            cur = next;
        }
        return cur.replace('+', ' ').trim();
    }

    private static String cleanPoiName(String s) {
        if (s == null) return "";
        String t = s.trim();
        // 截掉混进来的下一个参数尾巴
        int q = t.indexOf("&");
        if (q >= 0) t = t.substring(0, q);
        if (t.length() > 40) t = t.substring(0, 40);
        return t;
    }

    private static String nameFromPart(String s) {
        if (s == null) return "";
        String[] p = decodeName(s).replace('，', ',').split(",", 3);
        if (p.length < 3) return "";
        // 标准 from=lon,lat,name 时 p[0] 是 lon；若 p[0] 是纬度 lat 也一样取 p[2]
        return p[2].trim();
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && v.trim().length() > 0) return v.trim();
        return "";
    }

    private static String firstNonEmptyStr(String v) {
        return v != null ? v : "";
    }

    private static boolean plausible(double lon, double lat) {
        return lon >= 70.0 && lon <= 140.0 && lat >= 15.0 && lat <= 55.0;
    }
}
