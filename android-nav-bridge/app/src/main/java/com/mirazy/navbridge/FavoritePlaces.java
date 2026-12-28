package com.mirazy.navbridge;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 移植自 MotoNav 开源项目 FavoritePlaces.kt（常用目的地）。
 * 逻辑保持一致：最多 50 个，15 米内视为同一地点（覆盖改名），名称/坐标校验，按最近添加排序。
 * 兼容旧版「地图收藏点」map_favs_v2（name/lat/lon）自动迁移。
 */
public final class FavoritePlaces {
    public static final int MAX = 50;
    private static final String PREF = "navbridge";
    private static final String KEY = "favorite_places_v1";
    private static final String OLD_KEY = "map_favs_v2";

    public static final class Place {
        public String id, name, addr;
        public double lat, lng;
        public Place(String id, String name, String addr, double lat, double lng) {
            this.id = id; this.name = name; this.addr = addr == null ? "" : addr;
            this.lat = lat; this.lng = lng;
        }
    }

    private FavoritePlaces() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Place> load(Context c) {
        List<Place> out = new ArrayList<>();
        try {
            SharedPreferences sp = prefs(c);
            String raw = sp.getString(KEY, null);
            if (raw == null) {
                // 旧版「地图收藏点」一次性迁移为常用目的地
                String old = sp.getString(OLD_KEY, "[]");
                JSONArray oa = new JSONArray(old);
                JSONArray na = new JSONArray();
                for (int i = 0; i < oa.length() && i < MAX; i++) {
                    JSONObject o = oa.optJSONObject(i);
                    if (o == null) continue;
                    double lat = o.optDouble("lat", 0), lon = o.optDouble("lon", 0);
                    String nm = o.optString("name", "").trim();
                    if (nm.length() == 0 || !RideTrackMath.valid(lat, lon)) continue;
                    JSONObject n = new JSONObject();
                    n.put("id", UUID.randomUUID().toString()).put("name", nm).put("addr", "")
                            .put("lat", lat).put("lng", lon);
                    na.put(n);
                }
                raw = na.toString();
                sp.edit().putString(KEY, raw).apply();
            }
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length() && out.size() < MAX; i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                String nm = o.optString("name", "").trim();
                double lat = o.optDouble("lat", 0), lng = o.optDouble("lng", 0);
                if (nm.length() == 0 || !RideTrackMath.valid(lat, lng)) continue;
                out.add(new Place(o.optString("id", UUID.randomUUID().toString()), nm,
                        o.optString("addr", ""), lat, lng));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static Place find(Context c, double lat, double lng) {
        for (Place p : load(c)) {
            if (RideTrackMath.distance(lat, lng, p.lat, p.lng) < 15.0) return p;
        }
        return null;
    }

    private static String write(Context c, List<Place> items) {
        try {
            JSONArray a = new JSONArray();
            for (Place p : items) {
                JSONObject o = new JSONObject();
                o.put("id", p.id).put("name", p.name).put("addr", p.addr).put("lat", p.lat).put("lng", p.lng);
                a.put(o);
            }
            if (!prefs(c).edit().putString(KEY, a.toString()).commit()) return "手机存储写入失败";
            return null;
        } catch (Throwable t) {
            return t.getMessage() == null ? "保存失败" : t.getMessage();
        }
    }

    /** 保存或覆盖 15 米内同名地点；返回 null 表示成功，否则为错误提示。 */
    public static synchronized String save(Context c, String name, String addr, double lat, double lng) {
        String nm = name == null ? "" : name.trim();
        if (nm.length() == 0) return "名称不能为空，请输入名称后再保存";
        if (!RideTrackMath.valid(lat, lng)) return "坐标无效：请重新选好终点（或输入有效经纬度）后再收藏";
        List<Place> old = load(c);
        Place existing = find(c, lat, lng);
        if (existing == null && old.size() >= MAX) return "最多保存 " + MAX + " 个常用目的地，请先删除不用的地点";
        if (nm.length() > 60) nm = nm.substring(0, 60);
        String ad = addr == null ? "" : addr.trim();
        if (ad.length() > 300) ad = ad.substring(0, 300);
        List<Place> next = new ArrayList<>();
        next.add(new Place(existing != null ? existing.id : UUID.randomUUID().toString(), nm, ad, lat, lng));
        for (Place p : old) {
            if (existing == null || !p.id.equals(existing.id)) next.add(p);
        }
        return write(c, next);
    }

    public static synchronized String remove(Context c, String id) {
        List<Place> next = new ArrayList<>();
        for (Place p : load(c)) if (!p.id.equals(id)) next.add(p);
        return write(c, next);
    }
}
