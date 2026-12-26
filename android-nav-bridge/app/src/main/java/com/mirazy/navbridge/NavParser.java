package com.mirazy.navbridge;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 高德/百度等导航通知解析器（兼容普通文本通知与自定义 RemoteViews 多控件拆分通知）：
 * 支持「300米后左转」「左转 | 300米」「[dist_view]300米 | [turn]左转」、资源ID图标转向、靠左/匝道/环岛/到达；
 * 严格过滤加油/优惠/订单广告；无可靠转向或距离证据时返回 null，绝不编造 300 米。
 */
public class NavParser {
    public static class Result {
        public String turn = "straight"; // left / right / straight / uturn / arrive
        public int dist = -1;            // 米；未知时为 -1（UI 显示 --，不造 300 假数）
        public boolean distKnown = false;
        public boolean turnKnown = false;
        public String road = "";         // 中文路名
        public String eta = "";          // HH:MM
        public String pkg = "";
        public String raw = "";
        public long ts = 0L;
    }

    private static final String TURN_WORDS =
            "向左前方|向右前方|左前方|右前方|左转进入|右转进入|左转|右转|向左转|向右转|掉头|调头|靠左|靠右|直行|直走|进入环岛|驶入环岛|到达终点|到达目的地|即将到达";

    private static final Pattern P_BRACKET = Pattern.compile("\\[([^\\]]{1,48})\\]");
    private static final Pattern P_D_THEN_T = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(公里|千米|km|KM|Km|米|m|M)\\s*(?:之后|以后|后|，|,|、|：|:|\\||-)?\\s*(.{0,16}?(?:" + TURN_WORDS + "))");
    private static final Pattern P_T_THEN_D = Pattern.compile(
            "(" + TURN_WORDS + ")(?:[^0-9]{0,14}?)(\\d+(?:\\.\\d+)?)\\s*(公里|千米|km|KM|Km|米|m|M)");
    private static final Pattern P_QIANFANG_DIST = Pattern.compile(
            "(?:前方|距离|距|距路口约?|路口约)\\s*[^0-9]{0,4}?(\\d+(?:\\.\\d+)?)\\s*(公里|千米|km|KM|Km|米|m|M)");
    private static final Pattern P_TURN_ANY = Pattern.compile("(" + TURN_WORDS + ")");
    private static final Pattern P_ROAD1 = Pattern.compile(
            "(?:进入|驶入|转入|行驶至|沿|沿着|走)\\s*([\\u4e00-\\u9fa5A-Za-z0-9]{1,12}(?:路|街|大道|巷|桥|高速|公路|环线|隧道|辅路|道))");
    private static final Pattern P_ROAD2 = Pattern.compile(
            "([\\u4e00-\\u9fa5]{2,10}(?:路|街|大道|巷|高速|环线|隧道|大桥))");
    private static final Pattern P_TIME = Pattern.compile("(?<!\\d)([01]?\\d|2[0-3]):([0-5]\\d)(?!\\d)");
    private static final Pattern P_AD = Pattern.compile(
            "加油|优惠|充值|红包|立减|满\\d+减|免费领|点击领取|领券|优惠券|订单|打车券|酒店|门票|抽奖|福利|直播|附近美食|拼团|借款|理财|保险|洗车");

    private static final Pattern P_DIST_ANY = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(公里|千米|km|KM|Km|米|m|M)");
    private static final Pattern P_DIST_ANY = Pattern.compile(
            "(\\d+(?:\\.\\d+)?)\\s*(公里|千米|km|KM|Km|米|m|M)");
    private static final Pattern P_NAV_KEYWORD = Pattern.compile(
            "(\\d+\\s*(?:米|m|公里|km)[^0-9]{0,12}(?:左转|右转|掉头|靠左|靠右|直行|前方))|(" + TURN_WORDS + ")|前方\\s*\\d+|预计.{0,8}到达|剩余.{0,6}公里.*导航");

    public static boolean isNavigationText(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String clean = cleanTags(text);
        if (P_AD.matcher(clean).find() && !P_D_THEN_T.matcher(clean).find() && !P_T_THEN_D.matcher(clean).find()) {
            return false;
        }
        if (P_NAV_KEYWORD.matcher(clean).find()) return true;
        // 资源 ID / ImageView contentDescription 中的转向图标线索
        String tags = tagText(text).toLowerCase();
        boolean icon = tags.contains("turn_left") || tags.contains("turn_right") || tags.contains("uturn")
                || tags.contains("icon_left") || tags.contains("icon_right") || tags.contains("maneuver")
                || tags.contains("navi") || tags.contains("arrow") || tags.contains("dir");
        if (icon && P_DIST_ANY.matcher(clean).find()) return true;
        return icon;
    }

    private static String cleanTags(String s) {
        String c = s.replaceAll("\\[[^\\]]{1,48}\\]", " | ");
        return c.replaceAll("[ \\t]+", " ").replaceAll("(?:\\s*\\|\\s*)+", " | ").trim();
    }

    private static String tagText(String s) {
        StringBuilder sb = new StringBuilder();
        Matcher m = P_BRACKET.matcher(s);
        while (m.find()) sb.append(' ').append(m.group(1)).append(' ');
        return sb.toString();
    }

    private static int toMeters(double v, String unit) {
        boolean km = unit.startsWith("公") || unit.equalsIgnoreCase("km") || unit.equals("千米");
        return (int) Math.round(km ? v * 1000.0 : v);
    }

    public static Result parse(String pkg, String text) {
        if (text == null) return null;
        String rawNorm = text.replaceAll("\\s+", " ").trim();
        if (!isNavigationText(rawNorm)) return null;
        String clean = cleanTags(rawNorm);
        if (P_AD.matcher(clean).find() && !P_D_THEN_T.matcher(clean).find() && !P_T_THEN_D.matcher(clean).find()) {
            return null;
        }

        Result r = new Result();
        r.pkg = pkg == null ? "" : pkg;
        r.ts = System.currentTimeMillis();
        r.raw = rawNorm.length() > 160 ? rawNorm.substring(0, 160) : rawNorm;

        // 1) 距离 + 转向 组合匹配
        Matcher m = P_D_THEN_T.matcher(clean);
        if (m.find()) {
            r.dist = Math.min(99999, Math.max(0, toMeters(Double.parseDouble(m.group(1)), m.group(2))));
            r.distKnown = true;
            r.turn = maneuverToTurn(m.group(3));
            r.turnKnown = true;
        } else {
            // 2) 转向在前 + 距离在后（自定义多 TextView 布局常见）
            Matcher m2 = P_T_THEN_D.matcher(clean);
            if (m2.find()) {
                r.turn = maneuverToTurn(m2.group(1));
                r.turnKnown = true;
                r.dist = Math.min(99999, Math.max(0, toMeters(Double.parseDouble(m2.group(2)), m2.group(3))));
                r.distKnown = true;
            }
        }

        // 3) 未命中组合时分别提取转向与「前方/距X」距离
        if (!r.turnKnown) {
            String t1 = detectTurnKeyword(clean);
            if (t1 != null) { r.turn = t1; r.turnKnown = true; }
        }
        if (!r.distKnown) {
            Matcher q = P_QIANFANG_DIST.matcher(clean);
            if (q.find()) {
                r.dist = Math.min(99999, Math.max(0, toMeters(Double.parseDouble(q.group(1)), q.group(2))));
                r.distKnown = true;
            }
        }

        // 4) 资源ID/图标描述兜底转向（如 [turn_left_iv] 或 contentDescription）
        if (!r.turnKnown) {
            String tags = tagText(rawNorm).toLowerCase();
            if (tags.contains("uturn") || tags.contains("fanzhuan")) { r.turn = "uturn"; r.turnKnown = true; }
            else if (tags.contains("left") || tags.contains("zuozhuan")) { r.turn = "left"; r.turnKnown = true; }
            else if (tags.contains("right") || tags.contains("youzhuan")) { r.turn = "right"; r.turnKnown = true; }
            else if (tags.contains("arrive") || tags.contains("finish")) { r.turn = "arrive"; r.turnKnown = true; }
        }

        // 3.5) 高德状态栏/无障碍控件常见「转向图标标签 + 125米」分离布局：补提纯距离与图标转向
        if (!r.distKnown) {
            Matcher dm = P_DIST_ANY.matcher(clean);
            if (dm.find()) {
                r.dist = Math.min(99999, Math.max(0, toMeters(Double.parseDouble(dm.group(1)), dm.group(2))));
                r.distKnown = true;
            }
        }
        if (!r.turnKnown) {
            String tags = tagText(rawNorm).toLowerCase();
            if (tags.contains("uturn") || tags.contains("fanzhuan")) { r.turn = "uturn"; r.turnKnown = true; }
            else if (tags.contains("left") || tags.contains("zuozhuan")) { r.turn = "left"; r.turnKnown = true; }
            else if (tags.contains("right") || tags.contains("youzhuan")) { r.turn = "right"; r.turnKnown = true; }
            else if (tags.contains("arrive") || tags.contains("finish")) { r.turn = "arrive"; r.turnKnown = true; }
        }
        // 3.5) 高德状态栏/无障碍控件常见「转向图标标签 + 125米」分离布局：补提纯距离与图标转向
        if (!r.distKnown) {
            Matcher dm = P_DIST_ANY.matcher(clean);
            if (dm.find()) {
                r.dist = Math.min(99999, Math.max(0, toMeters(Double.parseDouble(dm.group(1)), dm.group(2))));
                r.distKnown = true;
            }
        }
        if (!r.turnKnown) {
            String tags = tagText(rawNorm).toLowerCase();
            if (tags.contains("uturn") || tags.contains("fanzhuan")) { r.turn = "uturn"; r.turnKnown = true; }
            else if (tags.contains("left") || tags.contains("zuozhuan")) { r.turn = "left"; r.turnKnown = true; }
            else if (tags.contains("right") || tags.contains("youzhuan")) { r.turn = "right"; r.turnKnown = true; }
            else if (tags.contains("arrive") || tags.contains("finish")) { r.turn = "arrive"; r.turnKnown = true; }
        }
        if (!r.turnKnown && !r.distKnown) return null;

        // 5) 路名：优先动宾句式，其次按 | 分段的独立路名控件，最后兜底正则
        Matcher mr = P_ROAD1.matcher(clean);
        if (mr.find()) r.road = cleanRoad(mr.group(1));
        if (r.road.isEmpty()) {
            String[] segs = clean.split("\\|");
            for (String seg : segs) {
                String t = seg.trim();
                if (t.matches("[\\u4e00-\\u9fa5A-Za-z0-9]{2,12}(路|街|大道|巷|桥|隧道|环线)") && !isBadRoad(t)) {
                    r.road = cleanRoad(t);
                    break;
                }
            }
        }
        if (r.road.isEmpty()) {
            Matcher mr2 = P_ROAD2.matcher(clean);
            while (mr2.find()) {
                String cand = cleanRoad(mr2.group(1));
                if (!isBadRoad(cand)) { r.road = cand; break; }
            }
        }

        // 6) 预计到达时间 HH:MM
        Matcher mt = P_TIME.matcher(clean);
        if (mt.find()) r.eta = String.format(java.util.Locale.US, "%02d:%s", Integer.parseInt(mt.group(1)), mt.group(2));
        return r;
    }

    private static String maneuverToTurn(String s) {
        if (s == null) return "straight";
        if (s.contains("右后")) return "hard_right";
        if (s.contains("左后")) return "hard_left";
        if (s.contains("右前")) return "slight_right";
        if (s.contains("左前")) return "slight_left";
        if (s.contains("右掉") || s.contains("向右调")) return "uturn_right";
        if (s.contains("掉头") || s.contains("调头")) return "uturn";
        if (s.contains("环岛")) return "roundabout";
        if (s.contains("收费站")) return "tollgate";
        if (s.contains("服务区")) return "sapa";
        if (s.contains("隧道")) return "tunnel";
        if (s.contains("途经")) return "waypoint";
        if (s.contains("靠左")) return "merge_left";
        if (s.contains("靠右")) return "merge_right";
        if (s.contains("到达")) return "arrive";
        if (s.contains("左转") || s.contains("向左")) return "left";
        if (s.contains("右转") || s.contains("向右")) return "right";
        return "straight";
    }

    private static String detectTurnKeyword(String s) {
        if (s == null) return null;
        if (s.contains("掉头") || s.contains("调头")) return "uturn";
        if (s.contains("到达目的地") || s.contains("到达终点") || s.contains("即将到达")) return "arrive";
        Matcher m = P_TURN_ANY.matcher(s);
        if (m.find()) return maneuverToTurn(m.group(1));
        if (s.contains("进入匝道") || s.contains("驶入匝道")) return "straight";
        return null;
    }

    private static boolean isBadRoad(String s) {
        if (s == null || s.length() < 2 || s.length() > 14) return true;
        return s.contains("公里") || s.contains("剩余") || s.contains("前方") || s.contains("大约")
                || s.contains("距离") || s.contains("左转") || s.contains("右转") || s.contains("掉头")
                || s.contains("到达") || s.contains("导航") || s.contains("高德") || s.contains("预计")
                || s.contains("方向") || s.contains("分钟") || s.contains("路口") || s.contains("进入") || s.contains("靠");
    }

    private static String cleanRoad(String s) {
        if (s == null) return "";
        String out = s.replace("行驶方向", "").trim();
        out = out.replaceAll("^(进入|驶入|转入|沿|沿着|前往|走)", "");
        if (isBadRoad(out)) return "";
        return out.length() > 14 ? out.substring(0, 14) : out;
    }

    /** 内置真实高德通知格式离线自检（供 APP「解析自检」按钮调用，不依赖网络/高德） */
    public static String selfTestReport() {
        String[][] cases = new String[][]{
            {"经典句式", "300米后左转进入天府大道，预计18:30到达", "left", "300"},
            {"管道分隔多控件", "右转 | 150米 | 人民南路", "right", "150"},
            {"带资源ID标签", "[dist_tv]0.8公里 | [turn_tv]左前方进入匝道 | 科华南路", "left", "800"},
            {"距离被管道隔断", "前方 260 米 | 靠左行驶 | 绕城高速", "left", "260"},
            {"转向在前距离在后", "掉头 80米后 | 天府三街", "uturn", "80"},
            {"右转英文单位", "120 m 后右转驶入益州大道", "right", "120"},
            {"直行提示", "500米后直行通过路口 | 天府大道", "straight", "500"},
            {"到达终点", "到达目的地，本次导航结束", "arrive", "-2"}
        };
        int pass = 0;
        StringBuilder sb = new StringBuilder();
        for (String[] c : cases) {
            boolean nav = isNavigationText(c[1]);
            Result r = nav ? parse("com.autonavi.minimap", c[1]) : null;
            boolean ok = false;
            if (r != null && r.turn.equals(c[2])) {
                if ("-2".equals(c[3])) ok = !r.distKnown;
                else ok = r.distKnown && r.dist == Integer.parseInt(c[3]);
            }
            if (ok) pass++;
            sb.append(ok ? "✔ " : "✘ ").append(c[0]).append(" → ")
              .append(r == null ? "未识别" : (turnCn(r.turn) + (r.distKnown ? " " + r.dist + "米" : "") + (r.road.length() > 0 ? " " + r.road : "")))
              .append('\n');
        }
        // 广告必须被拒绝
        String ad = "高德地图：加油满200减30优惠券已到账，点击领取";
        boolean adBlocked = parse("com.autonavi.minimap", ad) == null && !isNavigationText(ad);
        if (adBlocked) pass++;
        sb.append(adBlocked ? "✔ " : "✘ ").append("广告过滤 → ").append(adBlocked ? "已拦截" : "误识别").append('\n');
        return "自检通过 " + pass + "/9\n" + sb.toString();
    }

    private static String turnCn(String t) {
        if ("left".equals(t)) return "左转";
        if ("right".equals(t)) return "右转";
        if ("uturn".equals(t)) return "掉头";
        if ("arrive".equals(t)) return "到达";
        return "直行";
    }
}
