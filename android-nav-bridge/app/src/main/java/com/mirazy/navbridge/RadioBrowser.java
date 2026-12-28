package com.mirazy.navbridge;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 开源网络电台目录 radio-browser.info（社区维护、源码开源、免费 API 无需 Key）检索。
 * 手机端联网搜索后把选中的 MP3 流地址推给副屏播放（副屏本身仍需 WiFi 拉流）。
 */
public final class RadioBrowser {
    public static class Station {
        public String name = "";
        public String url = "";
        public int bitrate = 0;
        public String country = "";
    }

    private static final String[] MIRRORS = {
            "https://de1.api.radio-browser.info",
            "https://at1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info"
    };

    private RadioBrowser() {}

    /** 按关键词搜索可播放的 MP3 电台；keyword 为空时返回高票中文区电台。 */
    public static List<Station> search(String keyword, int limit) throws Exception {
        if (limit <= 0) limit = 16;
        if (limit > 16) limit = 16;
        String kw = keyword == null ? "" : keyword.trim();
        StringBuilder qs = new StringBuilder("/json/stations/search?limit=32&codec=MP3&hidebroken=true&order=votes&reverse=true");
        if (kw.length() > 0) {
            qs.append("&name=").append(URLEncoder.encode(kw, "UTF-8"));
        } else {
            qs.append("&countrycode=CN");
        }
        Exception lastErr = null;
        for (String mirror : MIRRORS) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(mirror + qs).openConnection(Proxy.NO_PROXY);
                c.setConnectTimeout(7000);
                c.setReadTimeout(9000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", "NavBridge/3.35 (radio-browser client)");
                c.setRequestProperty("Accept", "application/json");
                int code = c.getResponseCode();
                if (code != 200) throw new Exception("HTTP " + code);
                InputStream in = c.getInputStream();
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int r;
                while ((r = in.read(buf)) != -1) {
                    bos.write(buf, 0, r);
                    if (bos.size() > 1024 * 1024) break;
                }
                in.close();
                List<Station> out = parse(bos.toString("UTF-8"), limit);
                if (!out.isEmpty()) return out;
                lastErr = new Exception("该关键词没有可播放的 MP3 电台");
            } catch (Exception e) {
                lastErr = e;
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw lastErr != null ? lastErr : new Exception("电台目录不可用");
    }

    private static List<Station> parse(String json, int limit) throws Exception {
        List<Station> out = new ArrayList<>();
        JSONArray arr = new JSONArray(json);
        for (int i = 0; i < arr.length() && out.size() < limit; i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String url = o.optString("url_resolved", "").trim();
            if (url.length() == 0) url = o.optString("url", "").trim();
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue;
            if (url.length() > 220) continue;
            if (o.optInt("hls", 0) != 0) continue;
            String codec = o.optString("codec", "");
            if (codec.length() > 0 && !"MP3".equalsIgnoreCase(codec)) continue;
            String nm = o.optString("name", "").trim();
            if (nm.length() == 0) continue;
            if (nm.length() > 24) nm = nm.substring(0, 24);
            Station s = new Station();
            s.name = nm;
            s.url = url;
            s.bitrate = o.optInt("bitrate", 0);
            s.country = o.optString("country", "");
            out.add(s);
        }
        return out;
    }
}
