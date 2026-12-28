package com.mirazy.navbridge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/**
 * 天气引擎：默认 Open-Meteo 免费免 Key（温/湿/风/气压/体感/高低温/未来5小时/15~60分钟降水/AQI），
 * 可选填入和风 API Host + Key 后叠加官方逐小时、空气质量与官方气象预警。抓完主动经 BLE / WiFi 推副屏。
 */
public class WeatherBridge {
    public static volatile WeatherData latest = new WeatherData();
    public static volatile String lastError = "";

    private static final ExecutorService exec = Executors.newSingleThreadExecutor();
    private static volatile long lastFetchMs = 0L;
    private static volatile long lastAttemptMs = 0L;
    private static volatile long lastBlePushMs = 0L;
    private static volatile long lastWifiPushMs = 0L;

    private WeatherBridge() {}

    /** 在 BridgeService 1Hz 循环里调用：自动 5 分钟拉一次，每 30 秒向副屏同步一次最新天气缓存 */
    public static void tick(Context ctx, boolean transportBle) {
        long now = System.currentTimeMillis();
        if (now - lastAttemptMs > 5 * 60 * 1000L && now - lastFetchMs > 20 * 1000L) {
            requestRefresh(ctx, false);
        }
        WeatherData d = latest;
        if (!d.valid) return;
        if ((d.loc == null || !locHasCjk(d.loc)) && ctx != null) {
            try {
                SharedPreferences sp = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
                String cl = sp.getString("w_loc", "");
                if (locHasCjk(cl)) d.loc = cl;
            } catch (Throwable ignored) {}
        }
        if (!locHasCjk(d.loc)) d.loc = "";
        if (lmkIsJunk(d.lmk, d.loc)) d.lmk = "";
        // 只要 BLE 在线，每 30 秒都经 BLE 同步一份天气+位置：在外连手机热点时即使副屏局域网 IP 变了也能收到手机 GPS 位置；
        // BLE 实际未就绪时自动回退 WiFi 通道，避免传输模式选 BLE 后天气停在旧值
        BridgeService bs = BridgeService.activeInstance;
        boolean bleSent = false;
        if (bs != null && now - lastBlePushMs > 30 * 1000L) {
            lastBlePushMs = now;
            bleSent = bs.sendWeatherBleOnly(d);
        }
        if ((!transportBle || !bleSent) && now - lastWifiPushMs > 30 * 1000L) {
            lastWifiPushMs = now;
            if (bs != null) bs.sendWeatherWifiOnly(d);
        }
    }

    /** 和风 Host+Key 导入/保存后立即强制重拉，绕开 5 秒节流 */
    public static void forceRefresh(final Context ctx) {
        lastAttemptMs = 0L;
        requestRefresh(ctx, true);
    }

    public static void requestRefresh(final Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        long minGap = force ? 5000L : 20000L;
        if (now - lastAttemptMs < minGap) return;
        lastAttemptMs = now;
        final Context app = ctx.getApplicationContext();
        exec.submit(new Runnable() {
            @Override public void run() {
                try {
                    WeatherData d = fetchAll(app);
                    lastFetchMs = System.currentTimeMillis();
                    latest = d;
                    BridgeService bs = BridgeService.activeInstance;
                    if (bs != null) bs.pushWeatherNow(d);
                    else pushWifiStandalone(app, d);
                    String tc = String.format(Locale.US, "%.1f", d.tempC10 / 10.0);
                    NavStore.weatherSummary = d.cond + " " + tc + "°C · " + WeatherData.windDirText(d.windDirDeg)
                            + d.windLevel + "级 · 湿度" + d.humidity + "% · AQI " + (d.aqi < 0 ? "--" : String.valueOf(d.aqi))
                            + " · 未来5小时已就绪 [" + d.source + "]"
                            + (d.loc != null && d.loc.length() > 0 ? " · 位置:" + d.loc + (d.lmk != null && d.lmk.length() > 0 ? "·" + d.lmk : "") : "");
                    lastError = "";
                } catch (Throwable t) {
                    lastError = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                    NavStore.weatherSummary = "天气拉取失败：" + lastError + "（稍后自动重试）";
                }
            }
        });
    }

    private static WeatherData fetchAll(Context ctx) throws Exception {
        SharedPreferences sp = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
        double lat = NavStore.hasGps ? NavStore.lat : 0;
        double lon = NavStore.hasGps ? NavStore.lon : 0;
        if (lat == 0 && lon == 0) {
            lat = Double.parseDouble(sp.getString("w_lat", "0"));
            lon = Double.parseDouble(sp.getString("w_lon", "0"));
        } else {
            sp.edit().putString("w_lat", String.valueOf(lat)).putString("w_lon", String.valueOf(lon)).apply();
        }
        boolean fromGps = NavStore.hasGps && (NavStore.lat != 0 || NavStore.lon != 0);
        String ipCity = "";
        // 无实时 GPS 时优先用 ipwho.is(lang=zh-CN) 中文 IP 定位（比陈旧缓存坐标更贴合当前所在城市，且直接返回简体中文城市名）
        if (!fromGps) {
            try {
                JSONObject ij = new JSONObject(new String(httpGet("https://ipwho.is/?lang=zh-CN", null, 3500, 4500), StandardCharsets.UTF_8));
                String ic = ij.optString("city", "").trim();
                if (locHasCjk(ic)) {
                    if (ic.endsWith("市") && ic.length() > 2) ic = ic.substring(0, ic.length() - 1);
                    ipCity = capChars(ic, 8);
                    lat = ij.optDouble("latitude", lat);
                    lon = ij.optDouble("longitude", lon);
                }
            } catch (Throwable ignored) {}
        }
        if ((lat == 0 && lon == 0) && !fromGps) {
            try {
                SharedPreferences sp2 = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
                lat = Double.parseDouble(sp2.getString("w_lat", "0"));
                lon = Double.parseDouble(sp2.getString("w_lon", "0"));
            } catch (Throwable ignored) {}
        }
        String amapKey = sp.getString("amap_key", "").trim();
        if (lat == 0 && amapKey.length() > 0) {
            try {
                JSONObject ipj = new JSONObject(new String(httpGet("https://restapi.amap.com/v3/ip?key=" + amapKey, null), StandardCharsets.UTF_8));
                String rect = ipj.optString("rectangle", "");
                String[] c = rect.split(";")[0].split(",");
                if (c.length == 2) {
                    lon = Double.parseDouble(c[0]);
                    lat = Double.parseDouble(c[1]);
                }
            } catch (Throwable ignored) {}
        }
        if (lat == 0 && lon == 0) throw new Exception("尚未获取到手机位置（请先开定位或等 GPS 几秒）");

        String qs = String.format(Locale.US,
                "?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,relative_humidity_2m,apparent_temperature,is_day,precipitation,weather_code,wind_speed_10m,wind_direction_10m,surface_pressure" +
                "&hourly=temperature_2m,precipitation_probability,weather_code" +
                "&minutely_15=precipitation" +
                "&daily=temperature_2m_max,temperature_2m_min" +
                "&forecast_days=2&timezone=auto", lat, lon);
        JSONObject om = new JSONObject(new String(httpGet("https://api.open-meteo.com/v1/forecast" + qs, null), StandardCharsets.UTF_8));
        WeatherData d = new WeatherData();
        d.valid = true;
        d.updateMs = System.currentTimeMillis();
        d.elev = om.optDouble("elevation", Double.NaN);
        JSONObject cur = om.getJSONObject("current");
        double t = cur.getDouble("temperature_2m");
        d.tempC10 = (int) Math.round(t * 10);
        d.feelsC10 = (int) Math.round(cur.optDouble("apparent_temperature", t) * 10);
        d.humidity = clamp(cur.optInt("relative_humidity_2m", 0), 0, 100);
        d.windMs10 = (int) Math.round(cur.optDouble("wind_speed_10m", 0) * 10 / 3.6); // km/h -> m/s*10
        d.windDirDeg = cur.optInt("wind_direction_10m", 0);
        d.windLevel = beaufort(d.windMs10 / 10.0);
        d.pressureHpa = (int) Math.round(cur.optDouble("surface_pressure", 1013));
        d.precipMm10 = (int) Math.round(cur.optDouble("precipitation", 0) * 10);
        int wcode = cur.optInt("weather_code", 0);
        boolean isDay = cur.optInt("is_day", 1) == 1;
        d.icon = wmoIcon(wcode, isDay);
        d.cond = wmoText(wcode);

        JSONArray dailyMax = om.optJSONObject("daily") != null ? om.optJSONObject("daily").optJSONArray("temperature_2m_max") : null;
        JSONArray dailyMin = om.optJSONObject("daily") != null ? om.optJSONObject("daily").optJSONArray("temperature_2m_min") : null;
        d.highC10 = dailyMax != null && dailyMax.length() > 0 ? (int) Math.round(dailyMax.optDouble(0, t) * 10) : d.tempC10;
        d.lowC10 = dailyMin != null && dailyMin.length() > 0 ? (int) Math.round(dailyMin.optDouble(0, t) * 10) : d.tempC10;

        JSONObject hourly = om.optJSONObject("hourly");
        if (hourly != null) {
            JSONArray times = hourly.optJSONArray("time");
            JSONArray ht = hourly.optJSONArray("temperature_2m");
            JSONArray hp = hourly.optJSONArray("precipitation_probability");
            JSONArray hc = hourly.optJSONArray("weather_code");
            if (times != null && ht != null) {
                int curHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
                int start = 0;
                for (int i = 0; i < times.length(); i++) {
                    String ts = times.optString(i, "");
                    if (ts.length() >= 13 && Integer.parseInt(ts.substring(11, 13)) >= curHour) { start = i; break; }
                }
                for (int k = 0; k < 5 && start + k < times.length() && start + k < ht.length(); k++) {
                    String ts = times.optString(start + k, "");
                    int hh = ts.length() >= 13 ? Integer.parseInt(ts.substring(11, 13)) : ((curHour + k) % 24);
                    d.hHour[k] = hh;
                    d.hTempC10[k] = (int) Math.round(ht.optDouble(start + k, t) * 10);
                    d.hProb[k] = hp != null ? clamp(hp.optInt(start + k, 0), 0, 100) : 0;
                    int hcode = hc != null ? hc.optInt(start + k, wcode) : wcode;
                    d.hIcon[k] = wmoIcon(hcode, hh >= 7 && hh < 19);
                    d.precipProb = Math.max(d.precipProb, d.hProb[k]);
                }
            }
        }

        JSONArray mp = om.optJSONObject("minutely_15") != null ? om.optJSONObject("minutely_15").optJSONArray("precipitation") : null;
        if (mp != null) {
            double nextHourMm = 0;
            for (int i = 0; i < 4; i++) {
                double mm = i < mp.length() ? mp.optDouble(i, 0) : 0;
                d.minMm10[i] = clamp((int) Math.round(mm * 10), 0, 500);
                nextHourMm += mm;
            }
            if (nextHourMm > 0.05 && d.precipProb < 45) d.precipProb = 60;
        }

        // AQI（Open-Meteo 免费空气质量接口，独立异常隔离）
        try {
            JSONObject aq = new JSONObject(new String(httpGet(String.format(Locale.US,
                    "https://air-quality-api.open-meteo.com/v1/air-quality?latitude=%.4f&longitude=%.4f&current=us_aqi,pm2_5,pm10&timezone=auto", lat, lon), null), StandardCharsets.UTF_8));
            JSONObject ac = aq.optJSONObject("current");
            if (ac != null) {
                d.aqi = (int) Math.round(ac.optDouble("us_aqi", -1));
                d.pm25 = clamp((int) Math.round(ac.optDouble("pm2_5", 0)), 0, 999);
                d.pm10 = clamp((int) Math.round(ac.optDouble("pm10", 0)), 0, 999);
            }
        } catch (Throwable ignored) {}

        d.alertTitle = "本地气象提示（非官方预警）";
        d.alertText = localAdvice(d);
        d.source = "Open-Meteo";

        // 可选：和风天气叠加（官方实况/24h/AQI/官方预警）
        String qwKey = sp.getString("qw_key", "").trim();
        if (qwKey.length() > 0) {
            String host = sp.getString("qw_host", "").trim();
            if (host.length() == 0) host = "devapi.qweather.com";
            host = host.replace("https://", "").replace("http://", "");
            while (host.endsWith("/")) host = host.substring(0, host.length() - 1);
            try {
                mergeQWeather(d, host, qwKey, lat, lon);
            } catch (Throwable qe) {
                d.source = "Open-Meteo(和风未连通)";
            }
        }

        if (!Double.isNaN(d.elev) && d.elev > -500 && !NavStore.hasAlt) {
            NavStore.alt = (float) d.elev;
        }
        try { fillPlaceAndLandmark(sp, d, lat, lon, fromGps, ipCity); } catch (Throwable ignored) {}
        return d;
    }

    // 和风天气 v1（2026 新接口：经度→纬度改为 纬度/纬度路径，X-QW-Api-Key 认证，官方已弃用 v7）
    private static JSONObject qwGetV1(String host, String path, String key) throws Exception {
        byte[] raw = httpGet("https://" + host + path, key);
        String txt = new String(raw, StandardCharsets.UTF_8).trim();
        if (txt.length() == 0 || txt.charAt(0) != '{') return null;
        JSONObject j = new JSONObject(txt);
        return j.has("error") ? null : j;
    }

    private static void mergeQWeather(WeatherData d, String host, String key, double lat, double lon) throws Exception {
        String loc = String.format(Locale.US, "%.2f/%.2f", lat, lon); // v1 路径：纬度在前、经度在后，两位小数
        JSONObject nowR = qwGetV1(host, "/weather/v1/current/" + loc + "?lang=zh&localTime=true", key);
        if (nowR != null) {
            JSONObject cond = nowR.optJSONObject("condition");
            JSONObject temp = nowR.optJSONObject("temperature");
            JSONObject feel = nowR.optJSONObject("feelsLike");
            JSONObject wind = nowR.optJSONObject("wind");
            JSONObject pres = nowR.optJSONObject("pressure");
            double t = temp != null ? temp.optDouble("value", d.tempC10 / 10.0) : d.tempC10 / 10.0;
            d.tempC10 = (int) Math.round(t * 10);
            if (feel != null) d.feelsC10 = (int) Math.round(feel.optDouble("value", t) * 10);
            d.humidity = clamp((int) Math.round(nowR.optDouble("humidity", d.humidity / 100.0) * 100), 0, 100);
            if (wind != null) {
                JSONObject spd = wind.optJSONObject("speed");
                double wsp = spd != null ? spd.optDouble("value", 0) : 0; // v1 单位 m/s
                d.windMs10 = (int) Math.round(wsp * 10);
                d.windLevel = clamp(wind.optInt("scale", beaufort(wsp)), 0, 18);
                JSONObject dir = wind.optJSONObject("direction");
                d.windDirDeg = dir != null ? dir.optInt("degree", d.windDirDeg) : d.windDirDeg;
            }
            if (pres != null) d.pressureHpa = (int) Math.round(pres.optDouble("value", d.pressureHpa));
            String txt = cond != null ? cond.optString("text", "") : "";
            if (txt.length() > 0) {
                d.cond = txt;
                d.icon = qwTextIcon(txt, d.icon == 1);
            }
            d.source = "和风天气";
        }
        try {
            JSONObject h24 = qwGetV1(host, "/weather/v1/hourly/" + loc + "?lang=zh&localTime=true", key);
            JSONArray hs = h24 != null ? h24.optJSONArray("hours") : null;
            if (hs != null && hs.length() > 0) {
                for (int k = 0; k < 5 && k < hs.length(); k++) {
                    JSONObject h = hs.getJSONObject(k);
                    String fx = h.optString("forecastTime", "");
                    int hh = fx.length() >= 13 ? Integer.parseInt(fx.substring(11, 13)) : d.hHour[k];
                    d.hHour[k] = hh;
                    JSONObject tp = h.optJSONObject("temperature");
                    d.hTempC10[k] = (int) Math.round((tp != null ? tp.optDouble("value", d.tempC10 / 10.0) : d.tempC10 / 10.0) * 10);
                    JSONObject pr = h.optJSONObject("precipitation");
                    double prob = pr != null ? pr.optDouble("probability", -1) : -1;
                    d.hProb[k] = prob >= 0 ? clamp((int) Math.round(prob), 0, 100) : d.hProb[k];
                    JSONObject cd = h.optJSONObject("condition");
                    d.hIcon[k] = qwTextIcon(cd != null ? cd.optString("text", "") : "", hh < 7 || hh >= 19);
                }
            }
        } catch (Throwable ignored) {}
        try {
            JSONObject air = qwGetV1(host, "/airquality/v1/current/" + loc + "?lang=zh", key);
            JSONArray idx = air != null ? air.optJSONArray("indexes") : null;
            if (idx != null) {
                JSONObject pick = null;
                for (int i = 0; i < idx.length(); i++) {
                    JSONObject o = idx.optJSONObject(i);
                    if (o != null && ("cn-mee".equals(o.optString("code")) || "qaqi".equals(o.optString("code")))) { pick = o; break; }
                }
                if (pick == null && idx.length() > 0) pick = idx.optJSONObject(0);
                if (pick != null) {
                    d.aqi = clamp(pick.optInt("aqi", d.aqi), 0, 500);
                    JSONArray pols = air.optJSONArray("pollutants");
                    if (pols != null) for (int i = 0; i < pols.length(); i++) {
                        JSONObject po = pols.optJSONObject(i);
                        if (po == null) continue;
                        String pc = po.optString("code");
                        JSONObject cc = po.optJSONObject("concentration");
                        if (cc == null) continue;
                        if ("pm2p5".equals(pc)) d.pm25 = (int) Math.round(cc.optDouble("value", d.pm25));
                        else if ("pm10".equals(pc)) d.pm10 = (int) Math.round(cc.optDouble("value", d.pm10));
                    }
                }
            }
        } catch (Throwable ignored) {}
        try {
            JSONObject wr = qwGetV1(host, "/weatheralert/v1/current/" + loc + "?lang=zh&localTime=true", key);
            JSONArray warns = wr != null ? wr.optJSONArray("alerts") : null;
            if (warns != null && warns.length() > 0) {
                JSONObject w0 = warns.optJSONObject(0);
                if (w0 != null) {
                    String title = w0.optString("title", "气象预警");
                    String sev = w0.optString("severity", "");
                    String scol = w0.optString("severityColor", "");
                    int al = 1;
                    if (sev.contains("红") || sev.contains("严重") || "red".equalsIgnoreCase(scol)) al = 4;
                    else if (sev.contains("橙") || sev.contains("重度") || "orange".equalsIgnoreCase(scol)) al = 3;
                    else if (sev.contains("黄") || sev.contains("中度") || "yellow".equalsIgnoreCase(scol)) al = 2;
                    d.alertLvl = al;
                    d.alertTitle = title.length() > 20 ? title.substring(0, 20) : title;
                    String wtext = w0.optString("text", w0.optString("description", ""));
                    if (wtext.length() > 55) wtext = wtext.substring(0, 55) + "…";
                    d.alertText = wtext + "（和风官方预警）";
                }
            }
        } catch (Throwable ignored) {}
    }

    private static String s_geoKey = "";
    private static long s_geoAt = 0L;
    private static String s_geoLoc = "";
    private static String s_geoLmk = "";

    private static String firstNonEmpty(JSONObject o, String... keys) {
        if (o == null) return "";
        for (String k : keys) {
            String v = o.optString(k, "").trim();
            if (v.length() > 0 && !"null".equals(v)) return v;
        }
        return "";
    }

    private static String capChars(String s, int maxChars) {
        if (s == null) return "";
        s = s.trim().replace("\n", " ").replace("\r", " ");
        return s.length() > maxChars ? s.substring(0, maxChars) : s;
    }

    private static boolean looksLikeLandmark(String cat, String type, String name) {
        if (name == null || name.length() < 2 || name.length() > 14) return false;
        if (cat.equals("highway") || cat.equals("boundary") || cat.equals("landuse") || cat.equals("waterway")) return false;
        if (type.equals("bench") || type.equals("waste_basket") || type.equals("toilets") || type.equals("parking") || type.equals("parking_entrance")) return false;
        if (cat.equals("tourism") || cat.equals("historic") || cat.equals("leisure") || cat.equals("attraction")) return true;
        if (cat.equals("place") && (type.equals("square") || type.equals("plaza") || type.equals("neighbourhood"))) return true;
        if (cat.equals("amenity")) {
            for (String ok : new String[]{"theatre", "cinema", "university", "college", "townhall", "stadium", "place_of_worship", "marketplace", "bus_station", "arts_centre", "planetarium", "exhibition_centre"}) {
                if (type.equals(ok)) return true;
            }
        }
        if (cat.equals("railway") && (type.equals("station") || type.equals("halt")) && name.length() <= 10) return true;
        if (cat.equals("building") && !type.equals("apartments") && !type.equals("residential")) {
            if (!name.matches(".*\\d+.*") && !name.endsWith("栋") && !name.endsWith("号楼") && !name.endsWith("座")) return true;
        }
        return false;
    }

    private static boolean locHasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '一' && c <= '鿿') return true;
        }
        return false;
    }

    private static boolean lmkIsJunk(String s, String loc) {
        if (s == null || s.length() < 2 || s.length() > 9) return true;
        String t = s.trim();
        if (!locHasCjk(t) || t.indexOf('/') >= 0 || t.contains("Asia") || t.contains("时区")) return true;
        if (t.equals("亚洲") || t.equals("中国") || t.equals("中华人民共和国") || t.equals("亚洲中国")) return true;
        if (loc != null && loc.length() > 0 && (t.equals(loc) || t.equals(loc + "市") || (loc.endsWith("市") && t.equals(loc.substring(0, loc.length() - 1))))) return true;
        return false;
    }

    /** 逆地理编码：优先 BigDataCloud zh-Hans（简体、0.3s，避免国内 Nominatim 超时与繁体区名）；无 GPS 时信 ipwho.is 中文城市 */
    private static String jsonStrField(JSONObject o, String k) {
        if (o == null) return "";
        Object v = o.opt(k);
        if (!(v instanceof String)) return "";
        String s = ((String) v).trim();
        if (s.startsWith("[") || s.equals("null")) return "";
        return s;
    }

    private static String joinCityDistrict(String city, String district, String province) {
        String c = locHasCjk(city) ? city : (locHasCjk(province) ? province : "");
        String d = locHasCjk(district) ? district : "";
        if (d.length() == 0) return c;
        if (c.length() == 0 || d.startsWith(c)) return d;
        return c + d;
    }

    private static void fillPlaceAndLandmark(SharedPreferences sp, WeatherData d, double lat, double lon,
                                             boolean fromGps, String ipCity) {
        String gk = "v2loc|" + String.format(Locale.US, "%.2f,%.2f,%b,%s", lat, lon, fromGps, ipCity == null ? "" : ipCity);
        long now = System.currentTimeMillis();
        String loc = "", lmk = "";
        if (gk.equals(s_geoKey) && now - s_geoAt < 15 * 60 * 1000L && s_geoLoc.length() > 0) {
            d.loc = s_geoLoc; d.lmk = s_geoLmk;
            return;
        }

        if (!fromGps && ipCity != null && locHasCjk(ipCity)) {
            loc = capChars(ipCity, 9);
        }

        // 优先高德逆地理编码：精确拼「城市+区/县」（如 成都市武侯区），直辖市 city 为 JSONArray 时取 province
        if (fromGps && loc.length() == 0) {
            String amapKey = "";
            try { amapKey = sp.getString("amap_key", "").trim(); } catch (Throwable ignored) {}
            if (amapKey.length() > 0) {
                try {
                    String u = String.format(Locale.US,
                            "https://restapi.amap.com/v3/geocode/regeo?location=%.5f,%.5f&extensions=base&key=", lon, lat) + amapKey;
                    JSONObject rj = new JSONObject(new String(httpGet(u, null, 3000, 3500), StandardCharsets.UTF_8));
                    JSONObject rg = rj.optJSONObject("regeocode");
                    if (rg != null) {
                        JSONObject ac = rg.optJSONObject("addressComponent");
                        if (ac != null) {
                            String cand = joinCityDistrict(jsonStrField(ac, "city"), jsonStrField(ac, "district"), jsonStrField(ac, "province"));
                            if (locHasCjk(cand)) loc = cand;
                        }
                        JSONArray pois = rg.optJSONArray("pois");
                        if (pois != null && pois.length() > 0) {
                            JSONObject p0 = pois.optJSONObject(0);
                            String nm = p0 != null ? jsonStrField(p0, "name") : "";
                            if (!lmkIsJunk(nm, loc)) lmk = nm;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        }

        if (fromGps || loc.length() == 0) {
            try {
                String u = String.format(Locale.US,
                        "https://api.bigdatacloud.net/data/reverse-geocode-client?latitude=%.5f&longitude=%.5f&localityLanguage=zh-Hans", lat, lon);
                JSONObject j = new JSONObject(new String(httpGet(u, null, 3000, 3500), StandardCharsets.UTF_8));
                if (loc.length() == 0) {
                    String cand = joinCityDistrict(jsonStrField(j, "city"), jsonStrField(j, "locality"), jsonStrField(j, "principalSubdivision"));
                    if (locHasCjk(cand)) loc = cand;
                }
                if (lmk.length() == 0) {
                    JSONObject li = j.optJSONObject("localityInfo");
                    JSONArray inf = li != null ? li.optJSONArray("informative") : null;
                    String best = "";
                    String kw = "塔|桥|公园|广场|山|湖|寺|庙|馆|中心|大厦|景区|地标|步行街|城楼|纪念碑";
                    if (inf != null) {
                        for (int i = 0; i < inf.length(); i++) {
                            JSONObject it = inf.optJSONObject(i);
                            if (it == null) continue;
                            String nm = it.optString("name", "").trim();
                            if (lmkIsJunk(nm, loc)) continue;
                            if (nm.endsWith("区") || nm.endsWith("县") || nm.endsWith("市") || nm.endsWith("街道") || nm.endsWith("镇")) continue;
                            if (nm.equals(j.optString("city", "")) || nm.equals(j.optString("principalSubdivision", ""))) continue;
                            if (nm.matches(".*(" + kw + ").*")) { best = nm; break; }
                        }
                    }
                    if (!lmkIsJunk(best, loc)) lmk = best;
                }
            } catch (Throwable ignored) {}
        }

        if (loc.length() == 0 && ipCity != null && locHasCjk(ipCity)) loc = ipCity;
        if (loc.length() == 0 && !locHasCjk(d.loc)) loc = sp.getString("w_loc_city", "");
        if (!locHasCjk(loc)) loc = locHasCjk(ipCity) ? ipCity : "";

        loc = capChars(loc, 9);
        lmk = lmkIsJunk(lmk, loc) ? "" : capChars(lmk, 9);
        d.loc = loc;
        d.lmk = lmk;
        s_geoKey = gk;
        s_geoAt = now;
        s_geoLoc = loc;
        s_geoLmk = lmk;
        try { sp.edit().putString("w_loc_city", loc).putString("w_loc", loc).putString("w_lmk", lmk).apply(); } catch (Throwable ignored) {}
    }

    private static JSONObject qwGet(String host, String path, String key) throws Exception {
        String base = "https://" + host + path;
        try {
            byte[] raw = httpGet(base, key);
            JSONObject j = new JSONObject(new String(raw, StandardCharsets.UTF_8));
            if ("200".equals(j.optString("code"))) return j;
        } catch (Throwable ignored) {}
        String sep = path.contains("?") ? "&" : "?";
        byte[] raw2 = httpGet(base + sep + "key=" + key, null);
        JSONObject j2 = new JSONObject(new String(raw2, StandardCharsets.UTF_8));
        return "200".equals(j2.optString("code")) ? j2 : null;
    }

    private static byte[] httpGet(String u, String qwKey) throws Exception {
        return httpGet(u, qwKey, 5000, 6000);
    }

    private static byte[] httpGet(String u, String qwKey, int connMs, int readMs) throws Exception {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(connMs);
            c.setReadTimeout(readMs);
            c.setRequestProperty("User-Agent", "NavBridgeAndroid/3.10 (weather reverse geocoding)");
            if (qwKey != null) {
                c.setRequestProperty("X-QW-Api-Key", qwKey);
                c.setRequestProperty("Accept-Encoding", "gzip");
            }
            InputStream in = c.getInputStream();
            String ce = c.getContentEncoding();
            if (ce != null && ce.toLowerCase(Locale.US).contains("gzip")) in = new GZIPInputStream(in);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
            in.close();
            return bos.toByteArray();
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static void pushWifiStandalone(Context ctx, WeatherData d) {
        HttpURLConnection c = null;
        try {
            SharedPreferences sp = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
            String raw = sp.getString("board_ip", "192.168.88.181").replace("http://", "").replace("https://", "").trim();
            if (raw.contains(":")) raw = raw.split(":")[0];
            URL url = new URL("http://" + raw + ":8080/");
            c = (HttpURLConnection) url.openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            byte[] body = ("{\"w\":" + d.toWifiJson().toString() + "}").getBytes(StandardCharsets.UTF_8);
            OutputStream os = c.getOutputStream();
            os.write(body);
            os.close();
            c.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    // 驾车行车安全提示（控制在 56 个汉字以内，适配副屏 alert_text[180] 字节容量）
    private static String localAdvice(WeatherData d) {
        StringBuilder sb = new StringBuilder();
        if (d.icon == 6) sb.append("有雷暴，驾车注意横风与积水，减速开灯。");
        else if (d.precipProb >= 50 || d.precipMm10 > 0)
            sb.append("降水概率").append(d.precipProb).append("%，路面湿滑，保持车距、开近光灯。");
        else sb.append("短时无明显降水，路况良好。");
        if (d.windLevel >= 6) sb.append(" 风力").append(d.windLevel).append("级注意横风，紧握方向盘、远离大货车。");
        if (d.tempC10 >= 350) sb.append(" 高温注意胎压与轮胎状态。");
        else if (d.tempC10 <= 0) sb.append(" 低温防道路结冰，缓踩油门。");
        if (d.aqi > 100) sb.append(" 空气差建议关窗开内循环。");
        return sb.toString();
    }

    private static int clamp(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

    private static int beaufort(double ms) {
        double[] th = {0.3, 1.6, 3.4, 5.5, 8.0, 10.8, 13.9, 17.2, 20.8, 24.5, 28.5, 32.7};
        for (int i = 0; i < th.length; i++) if (ms < th[i]) return i;
        return 12;
    }

    private static int qwDirDeg(String s) {
        if (s == null) return 0;
        String[] names = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        int[] degs = {0, 45, 90, 135, 180, 225, 270, 315};
        for (int i = 0; i < names.length; i++) if (s.contains(names[i]) && s.length() <= 3) return degs[i];
        for (int i = 1; i < names.length; i++) if (s.contains(names[i])) return degs[i];
        return 0;
    }

    private static int wmoIcon(int c, boolean day) {
        if (c == 0) return day ? 0 : 1;
        if (c == 1 || c == 2) return day ? 2 : (c == 1 ? 1 : 3);
        if (c == 3) return 3;
        if (c == 45 || c == 48) return 4;
        if (c >= 71 && c <= 77 || c == 85 || c == 86) return 7;
        if (c >= 95) return 6;
        return 5;
    }

    private static String wmoText(int c) {
        switch (c) {
            case 0: return "晴";
            case 1: return "少云";
            case 2: return "多云";
            case 3: return "阴";
            case 45: return "雾";
            case 48: return "雾凇";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: return "冻雨";
            case 61: case 80: return "小雨";
            case 63: return "中雨";
            case 65: case 81: case 82: return "大雨";
            case 66: case 67: return "冻雨";
            case 71: case 85: return "小雪";
            case 73: return "中雪";
            case 75: case 86: return "大雪";
            case 77: return "雪粒";
            case 95: return "雷暴";
            case 96: case 99: return "雷雨冰雹";
            default: return c >= 50 && c < 70 ? "降雨" : "多云";
        }
    }

    private static int qwTextIcon(String t, boolean night) {
        if (t == null || t.length() == 0) return night ? 1 : 0;
        if (t.contains("雷")) return 6;
        if (t.contains("雪") || t.contains("冰雹")) return 7;
        if (t.contains("雾") || t.contains("霾")) return 4;
        if (t.contains("雨") || t.contains("阵雨")) return 5;
        if (t.contains("阴")) return 3;
        if (t.contains("多云")) return night ? 3 : 2;
        return night ? 1 : 0;
    }
}
