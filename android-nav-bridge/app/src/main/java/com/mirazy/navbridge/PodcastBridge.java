package com.mirazy.navbridge;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * MP3 播客桥（复用收音机链路）：
 * - 解析 RSS 订阅源（XML Pull Parser，兼容 <itunes:duration> 与 <enclosure url="..." type="audio/mpeg">）
 * - 或直接把单集 MP3 直链生成 JSON
 * - 副屏拿到 URL 后本机 Wi-Fi 直连拉流 + Range 断点续播，不经手机转发音频
 * 首版仅支持 MP3 流（不支持 m3u8 与 AAC/m4a）。
 */
public final class PodcastBridge {
    public static class Episode {
        public String title = "";
        public String url = "";
        public int durS = 0;
    }

    public static volatile String statusText = "尚未拉取播客 RSS";

    private PodcastBridge() {}

    public static List<Episode> fetchRss(String rssUrl, int maxItems) throws Exception {
        String u = rssUrl == null ? "" : rssUrl.trim();
        if (u.length() == 0) throw new Exception("请填写播客 RSS 地址");
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        HttpURLConnection c = null;
        String xml;
        try {
            c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(9000);
            c.setReadTimeout(15000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 NavBridge-Podcast/1.0");
            int code = c.getResponseCode();
            InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
            if (in == null) throw new Exception("RSS HTTP " + code);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int r;
            while ((r = in.read(buf)) != -1) {
                bos.write(buf, 0, r);
                if (bos.size() > 4 * 1024 * 1024) break;
            }
            in.close();
            xml = new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            if (c != null) c.disconnect();
        }
        List<Episode> list = parseRssXml(xml, maxItems);
        statusText = "RSS 解析成功：拿到 " + list.size() + " 集 MP3";
        return list;
    }

    public static List<Episode> parseRssXml(String xml, int maxItems) throws Exception {
        if (maxItems <= 0) maxItems = 16;
        List<Episode> out = new ArrayList<>();
        XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
        factory.setNamespaceAware(true);
        XmlPullParser p = factory.newPullParser();
        p.setInput(new StringReader(xml));

        Episode cur = null;
        boolean inItem = false;
        String tagText = "";
        int event = p.getEventType();
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                String name = p.getName();
                tagText = "";
                if ("item".equals(name) || "entry".equals(name)) {
                    inItem = true;
                    cur = new Episode();
                } else if (inItem && cur != null && "enclosure".equals(name)) {
                    String eu = p.getAttributeValue(null, "url");
                    String type = p.getAttributeValue(null, "type");
                    if (eu != null && eu.length() > 0 && (type == null || type.indexOf("mpeg") >= 0 || eu.indexOf(".mp3") >= 0)) {
                        if (cur.url.length() == 0) cur.url = eu.trim();
                    }
                } else if (inItem && cur != null && "duration".equals(name)) {
                    // itunes:duration 可能在命名空间下名为 duration
                    tagText = "";
                }
            } else if (event == XmlPullParser.TEXT) {
                tagText += p.getText();
            } else if (event == XmlPullParser.END_TAG) {
                String name = p.getName();
                if (inItem && cur != null) {
                    String t = tagText == null ? "" : tagText.trim();
                    if ("title".equals(name) && cur.title.length() == 0) cur.title = t;
                    else if ("duration".equals(name)) cur.durS = parseDuration(t);
                    else if ("link".equals(name) && cur.url.length() == 0 && t.startsWith("http") && t.indexOf(".mp3") > 0) cur.url = t;
                }
                if ("item".equals(name) || "entry".equals(name)) {
                    if (inItem && cur != null && cur.url.length() > 0) {
                        if (!looksAacOrM3u8(cur.url)) {
                            if (cur.title.length() == 0) cur.title = "播客单集";
                            out.add(cur);
                        }
                    }
                    cur = null;
                    inItem = false;
                    if (out.size() >= maxItems) break;
                }
                tagText = "";
            }
            event = p.next();
        }
        if (out.isEmpty()) throw new Exception("RSS 中未找到 MP3 enclosure（首版只支持 MP3 格式单集）");
        return out;
    }

    private static boolean looksAacOrM3u8(String u) {
        String s = u.toLowerCase();
        return s.contains("m3u8") || s.endsWith(".m4a") || s.endsWith(".aac");
    }

    static int parseDuration(String s) {
        if (s == null || s.length() == 0) return 0;
        try {
            if (s.indexOf(':') < 0) return Integer.parseInt(s.trim());
            String[] p = s.trim().split(":");
            int sec = 0;
            for (String x : p) sec = sec * 60 + Integer.parseInt(x.trim());
            return sec;
        } catch (Exception e) {
            return 0;
        }
    }

    public static List<Episode> singleMp3(String url, String title) {
        List<Episode> list = new ArrayList<>();
        Episode e = new Episode();
        e.url = url.trim();
        e.title = title != null && title.trim().length() > 0 ? title.trim() : "播客单集";
        list.add(e);
        return list;
    }

    /** 生成 POST /radio 的 JSON：{episodes:[{url,name,dur}], open:1, podtab:1} */
    public static String toBoardJson(List<Episode> eps, boolean openMenuTab) throws Exception {
        JSONObject root = new JSONObject();
        JSONArray arr = new JSONArray();
        for (Episode e : eps) {
            JSONObject o = new JSONObject();
            o.put("url", e.url);
            o.put("name", e.title.length() > 40 ? e.title.substring(0, 40) : e.title);
            o.put("dur", e.durS);
            arr.put(o);
        }
        root.put("episodes", arr);
        if (openMenuTab) root.put("podtab", 1);
        return root.toString();
    }

    /** 推送单集并立即在副屏播放 */
    public static String playSingleJson(String url, String title) throws Exception {
        JSONObject root = new JSONObject();
        root.put("cmd", "play");
        root.put("url", url.trim());
        root.put("name", title != null ? title : "播客单集");
        root.put("pod", true);
        return root.toString();
    }
}
