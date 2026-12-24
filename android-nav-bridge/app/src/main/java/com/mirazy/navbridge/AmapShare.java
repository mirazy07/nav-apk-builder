package com.mirazy.navbridge;

import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLDecoder;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析高德地图路线分享文本/链接，提取 GCJ-02 起终点与出行方式。
 * 支持 uri.amap.com/navigation、ditu.amap.com/dir、m.amap.com/navi 及短链跳转。
 * 分享链接只携带起终点和策略，不含高德 App 内已选的完整路线几何，
 * 因此下发到副屏时按相同起终点与方式重新算路。
 */
public class AmapShare {
    public static class Route {
        public double fromLon, fromLat, toLon, toLat;
        public String fromName = "";
        public String toName = "";
        public String mode = "car";   // car / bike / walk
        public int policy = 0;
        public String url = "";
    }

    private static final Pattern URL_PAT = Pattern.compile(
            "https?://[A-Za-z0-9._~:/?#\\[\\]@!$&'()*+,;=%-]+");

    /** 从任意分享文本中解析高德路线；无法识别返回 null。需在后台线程调用（短链会请求网络）。 */
    public static Route parse(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        Matcher m = URL_PAT.matcher(text);
        if (!m.find()) return null;
        String url = m.group();
        while (url.endsWith("。") || url.endsWith("）") || url.endsWith(")")) {
            url = url.substring(0, url.length() - 1);
        }
        String expanded = expandShortLink(url);
        Map<String, String> q = parseQuery(expanded);
        Route r = new Route();
        r.url = expanded;

        // 1) uri.amap.com/navigation?from=lon,lat,name&to=lon,lat,name
        double[] from = coord(q.get("from"), q.get("from[lnglat]"), q.get("start"), q.get("origin"));
        double[] to = coord(q.get("to"), q.get("to[lnglat]"), q.get("dest"), q.get("destination"));
        r.fromName = firstNonEmpty(q.get("from[name]"), nameFromPart(q.get("from")),
                q.get("startname"), q.get("originname"));
        r.toName = firstNonEmpty(q.get("to[name]"), nameFromPart(q.get("to")), q.get("destname"));

        // 2) ditu.amap.com/dir?from[lnglat]=...&to[lnglat]=...  (已被上面覆盖)

        if (from == null || to == null) return null;
        if (!plausible(from[0], from[1]) || !plausible(to[0], to[1])) return null;
        r.fromLon = from[0]; r.fromLat = from[1];
        r.toLon = to[0]; r.toLat = to[1];

        String mode = firstNonEmpty(q.get("mode"), q.get("naviBy"), q.get("type"));
        if (mode != null) {
            String ml = mode.toLowerCase(java.util.Locale.US);
            if (ml.contains("bike") || ml.contains("ride") || ml.contains("bicycl")) r.mode = "bike";
            else if (ml.contains("walk")) r.mode = "walk";
            else if (ml.contains("car") || ml.contains("drive")) r.mode = "car";
        }
        try {
            String p = q.get("policy");
            if (p != null) r.policy = Integer.parseInt(p.trim());
        } catch (Exception ignored) {}
        return r;
    }

    private static boolean plausible(double lon, double lat) {
        return lon >= 70.0 && lon <= 140.0 && lat >= 15.0 && lat <= 55.0;
    }

    private static double[] coord(String... candidates) {
        for (String s : candidates) {
            if (s == null) continue;
            String[] p = s.replace('，', ',').split(",");
            if (p.length < 2) continue;
            try {
                double lon = Double.parseDouble(p[0].trim());
                double lat = Double.parseDouble(p[1].trim());
                if (plausible(lon, lat)) return new double[]{lon, lat};
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static String nameFromPart(String s) {
        if (s == null) return "";
        String[] p = s.replace('，', ',').split(",", 3);
        return p.length >= 3 ? p[2].trim() : "";
    }

    private static String firstNonEmpty(String... vals) {
        for (String v : vals) if (v != null && v.trim().length() > 0) return v.trim();
        return "";
    }

    private static Map<String, String> parseQuery(String url) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        int qi = url.indexOf('?');
        if (qi < 0) return out;
        String q = url.substring(qi + 1);
        int hash = q.indexOf('#');
        if (hash >= 0) q = q.substring(0, hash);
        for (String part : q.split("&")) {
            int eq = part.indexOf('=');
            String k = eq >= 0 ? part.substring(0, eq) : part;
            String v = eq >= 0 ? part.substring(eq + 1) : "";
            try {
                k = URLDecoder.decode(k, "UTF-8");
                v = URLDecoder.decode(v, "UTF-8");
            } catch (Exception ignored) {}
            if (k.length() > 0) out.put(k, v);
        }
        return out;
    }

    /** 短链（s.amap.com 等）跟随重定向展开；完整链接直接返回，不发起网络请求。 */
    private static String expandShortLink(String url) {
        try {
            Map<String, String> q = parseQuery(url);
            if (q.containsKey("to") || q.containsKey("to[lnglat]") || q.containsKey("dest")) return url;
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(6000);
            conn.setRequestMethod("GET");
            conn.getResponseCode();
            String finalUrl = conn.getURL().toString();
            conn.disconnect();
            return finalUrl != null && finalUrl.length() > 0 ? finalUrl : url;
        } catch (Exception e) {
            return url;
        }
    }
}
