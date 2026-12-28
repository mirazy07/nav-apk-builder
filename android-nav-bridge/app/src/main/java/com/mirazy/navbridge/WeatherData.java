package com.mirazy.navbridge;

import org.json.JSONObject;

/** 副屏三页天气屏统一数据模型（Open-Meteo 免 Key 全量 + 可选和风官方天气/预警合并） */
public class WeatherData {
    public boolean valid = false;
    public long updateMs = 0L;
    public int icon = 0;          // 0晴昼 1晴夜 2多云间晴 3阴/多云 4雾霾 5雨 6雷暴 7雪
    public int tempC10 = 0;
    public int feelsC10 = 0;
    public int highC10 = 0;
    public int lowC10 = 0;
    public int humidity = 0;
    public int windDirDeg = 0;
    public int windMs10 = 0;      // 0.1 m/s
    public int windLevel = 0;     // 蒲福风级
    public int pressureHpa = 0;
    public int aqi = -1;
    public int pm25 = 0;
    public int pm10 = 0;
    public int precipProb = 0;    // 未来1h最大降水概率 %
    public int precipMm10 = 0;    // 当前降水量 mm/h * 10
    public int[] minMm10 = new int[]{0, 0, 0, 0}; // 未来 15/30/45/60 分钟降水量（0.1mm）
    public int[] hHour = new int[]{-1, -1, -1, -1, -1};
    public int[] hIcon = new int[5];
    public int[] hTempC10 = new int[5];
    public int[] hProb = new int[5];
    public int alertLvl = 0;      // 0 无官方预警 1蓝 2黄 3橙 4红
    public String cond = "--";
    public String loc = "";
    public String lmk = "";
    public String alertTitle = "";
    public String alertText = "";
    public String source = "Open-Meteo";
    public double elev = Double.NaN;
    public double wlat = 0, wlon = 0;

    public static String windDirText(int deg) {
        int d = ((deg % 360) + 360) % 360;
        String[] names = {"北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风"};
        return names[(d + 22) / 45 % 8];
    }

    public static String aqiLevelText(int aqi) {
        if (aqi < 0) return "--";
        if (aqi <= 50) return "优";
        if (aqi <= 100) return "良";
        if (aqi <= 150) return "轻度污染";
        if (aqi <= 200) return "中度污染";
        if (aqi <= 300) return "重度污染";
        return "严重污染";
    }

    public JSONObject toWifiJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("wi", icon);
            o.put("wt", tempC10);
            o.put("wf", feelsC10);
            o.put("wH", highC10);
            o.put("wL", lowC10);
            o.put("wh", humidity);
            o.put("wd", windDirDeg);
            o.put("wm", windMs10);
            o.put("wl", windLevel);
            o.put("wp", pressureHpa);
            o.put("wa", aqi);
            o.put("p25", pm25);
            o.put("p10", pm10);
            o.put("pp", precipProb);
            o.put("pm", precipMm10);
            for (int i = 0; i < 4; i++) o.put("m" + i, minMm10[i]);
            for (int i = 0; i < 5; i++) {
                o.put("ht" + i, hTempC10[i]);
                o.put("hk" + i, (Math.max(0, hHour[i]) << 8) | (hIcon[i] & 0xff));
                o.put("hp" + i, hProb[i]);
            }
            o.put("al", alertLvl);
            o.put("cond", cond == null ? "" : cond);
            o.put("loc", loc == null ? "" : loc);
            o.put("lmk", lmk == null ? "" : lmk);
            o.put("at", alertTitle == null ? "" : alertTitle);
            o.put("ax", alertText == null ? "" : alertText);
            if (!Double.isNaN(elev)) o.put("welev", (int) Math.round(elev));
            if (wlat != 0 || wlon != 0) {
                o.put("wlat", Math.round(wlat * 100000.0) / 100000.0);
                o.put("wlon", Math.round(wlon * 100000.0) / 100000.0);
            }
        } catch (Throwable ignored) {}
        return o;
    }
}
