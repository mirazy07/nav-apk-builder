package com.mirazy.navbridge;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.amap.api.navi.AMapNavi;
import com.amap.api.navi.AMapNaviListener;
import com.amap.api.navi.AimlessModeListener;
import com.amap.api.navi.enums.NaviType;
import com.amap.api.navi.model.AMapCalcRouteResult;
import com.amap.api.navi.model.AMapNaviLink;
import com.amap.api.navi.model.AMapNaviLocation;
import com.amap.api.navi.model.AMapNaviPath;
import com.amap.api.navi.model.AMapNaviStep;
import com.amap.api.navi.model.NaviInfo;
import com.amap.api.navi.model.NaviLatLng;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 内嵌高德导航 SDK 引擎（借鉴 StopWatch NaviBridge.kt / LocalRouting.java）：
 * - AMapNaviListener / AimlessModeListener 用动态代理，兼容 jar 内 27 个抽象方法，不依赖具体签名顺序
 * - 算路支持驾车(多候选 strategyConvert(true,...,true))、骑行、步行；驾车始终 mode="car"
 * - 支持 GPS 导航(NaviType.GPS)、模拟导航(NaviType.EMULATOR)、巡航(NaviType.CRUISE / startAimlessMode(3))
 * - 坐标：高德返回 GCJ-02，RoutePlan 内部统一转 WGS84 供现有 Tracker / 地图推进器直接使用
 */
public final class AmapSdkEngine {
    public static volatile AmapSdkEngine sInstance = null;
    public static volatile boolean sdkCreated = false;
    public static volatile boolean sdkInitOk = false;
    public static volatile String statusText = "SDK 引擎未初始化";
    public static volatile String lastInfoTurnText = "";

    public interface CandidateCallback {
        void onCandidates(List<AmapNav.RoutePlan> plans, String msg);
    }

    private static volatile CandidateCallback sCandCallback = null;
    public static void setCandidateCallback(CandidateCallback cb) { sCandCallback = cb; }

    private final Context appCtx;
    private AMapNavi navi;
    private Object navListenerProxy;
    private Object aimlessListenerProxy;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private String pendingMode = "car";
    private String pendingDestName = "";
    private double pendStartLatGcj = 0, pendStartLonGcj = 0, pendEndLatGcj = 0, pendEndLonGcj = 0;
    private boolean calcPending = false;
    private boolean lastMultiRouteMode = true;
    private boolean aimlessAdded = false;

    private AmapSdkEngine(Context c) {
        this.appCtx = c.getApplicationContext();
    }

    public static synchronized AmapSdkEngine get(Context c) {
        if (sInstance == null) sInstance = new AmapSdkEngine(c.getApplicationContext());
        return sInstance;
    }

    public synchronized boolean ensureInit() {
        if (!Keys.hasSdkKey(appCtx)) {
            statusText = "未填写高德 Android Key（请到「高德与地图」卡填写并重启 APP）";
            NavStore.sdkNavSummary = statusText;
            return false;
        }
        if (navi != null && sdkCreated) return true;
        try {
            Keys.apply(appCtx);
            navi = AMapNavi.getInstance(appCtx);
            if (navi == null) {
                statusText = "AMapNavi.getInstance 返回空";
                NavStore.sdkNavSummary = statusText;
                return false;
            }
            sdkCreated = true;
            try { navi.setUseInnerVoice(false); } catch (Throwable ignored) {}
            try { navi.setTtsPlaying(false); } catch (Throwable ignored) {}
            installListeners(navi);
            sdkInitOk = true;
            statusText = "内嵌高德 SDK 已加载（version " + safeVersion(navi) + "）";
            NavStore.sdkNavSummary = statusText;
            return true;
        } catch (Throwable t) {
            sdkInitOk = false;
            statusText = "SDK 初始化失败（请核对 Android Key / 包名 / SHA1 是否绑定一致）: " + t.getClass().getSimpleName() + " " + t.getMessage();
            NavStore.sdkNavSummary = statusText;
            return false;
        }
    }

    private static String safeVersion(AMapNavi n) {
        try { return n.getVersion(); } catch (Throwable t) { return "?"; }
    }

    private void installListeners(final AMapNavi n) {
        if (navListenerProxy == null) {
            navListenerProxy = Proxy.newProxyInstance(
                    AMapNaviListener.class.getClassLoader(),
                    new Class<?>[]{AMapNaviListener.class},
                    new InvocationHandler() {
                        @Override public Object invoke(Object proxy, Method method, Object[] args) {
                            try { handleNaviCallback(method.getName(), args); } catch (Throwable ignored) {}
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return Boolean.FALSE;
                            if (rt == int.class || rt == long.class || rt == short.class || rt == byte.class) return Integer.valueOf(0);
                            return null;
                        }
                    });
            try { n.addAMapNaviListener((AMapNaviListener) navListenerProxy); } catch (Throwable ignored) {}
        }
        if (aimlessListenerProxy == null) {
            aimlessListenerProxy = Proxy.newProxyInstance(
                    AimlessModeListener.class.getClassLoader(),
                    new Class<?>[]{AimlessModeListener.class},
                    new InvocationHandler() {
                        @Override public Object invoke(Object proxy, Method method, Object[] args) {
                            if ("updateAimlessModeStatistics".equals(method.getName()) && args != null && args.length > 0 && args[0] != null) {
                                try {
                                    int speed = 0;
                                    Method ms = args[0].getClass().getMethod("getSpeed");
                                    Object sv = ms.invoke(args[0]);
                                    if (sv instanceof Integer) speed = (Integer) sv;
                                    if (speed > 0) { NavStore.sdkSpeedKmh = speed; NavStore.speedKmh = speed; }
                                } catch (Throwable ignored) {}
                            }
                            return null;
                        }
                    });
            try { n.addAimlessModeListener((AimlessModeListener) aimlessListenerProxy); aimlessAdded = true; } catch (Throwable ignored) {}
        }
    }

    private void handleNaviCallback(String name, Object[] args) {
        try {
            if ("onInitNaviSuccess".equals(name)) {
                sdkInitOk = true;
                statusText = "SDK 初始化成功";
                NavStore.sdkNavSummary = statusText;
            } else if ("onInitNaviFailure".equals(name)) {
                statusText = "SDK 引擎初始化失败（检查 Android Key 授权）";
                NavStore.sdkNavSummary = statusText;
            } else if ("onCalculateRouteSuccess".equals(name)) {
                List<AmapNav.RoutePlan> plans = collectPathsFromNavi();
                calcPending = false;
                if (plans.isEmpty()) {
                    String msg = "SDK 算路成功回调但未取到有效路径";
                    statusText = msg;
                    CandidateCallback cb = sCandCallback;
                    if (cb != null) cb.onCandidates(new ArrayList<AmapNav.RoutePlan>(), msg);
                } else {
                    String msg = "内嵌 SDK 算路成功：返回 " + plans.size() + " 条候选（" + modeCn(pendingMode) + "）";
                    statusText = msg;
                    NavStore.sdkNavSummary = msg;
                    CandidateCallback cb = sCandCallback;
                    if (cb != null) cb.onCandidates(plans, msg);
                }
            } else if ("onCalculateRouteFailure".equals(name)) {
                calcPending = false;
                String why = "SDK 算路失败";
                if (args != null && args.length > 0 && args[0] != null) {
                    if (args[0] instanceof Integer) why += " code=" + args[0];
                    else if (args[0] instanceof AMapCalcRouteResult) {
                        AMapCalcRouteResult r = (AMapCalcRouteResult) args[0];
                        why += " " + r.getErrorDescription() + " (code " + r.getErrorCode() + ")";
                    }
                }
                statusText = why;
                NavStore.sdkNavSummary = why;
                CandidateCallback cb = sCandCallback;
                if (cb != null) cb.onCandidates(new ArrayList<AmapNav.RoutePlan>(), why);
            } else if ("onNaviInfoUpdate".equals(name)) {
                if (args != null && args.length > 0 && args[0] instanceof NaviInfo) {
                    NaviInfo info = (NaviInfo) args[0];
                    String turn = iconToTurnStr(info.getIconType());
                    NavStore.sdkTurn = turn;
                    NavStore.sdkDist = Math.max(0, info.getCurStepRetainDistance());
                    String nr = info.getNextRoadName();
                    String cr = info.getCurrentRoadName();
                    NavStore.sdkRoad = (nr != null && nr.length() > 0) ? nr : (cr != null ? cr : "");
                    NavStore.sdkRemainM = Math.max(0, info.getPathRetainDistance());
                    NavStore.sdkRemainS = Math.max(0, info.getPathRetainTime());
                    NavStore.sdkSpeedKmh = info.getCurrentSpeed();
                    if (info.getCurrentSpeed() > 0) NavStore.speedKmh = info.getCurrentSpeed();
                    NavStore.sdkLightCount = info.getRouteRemainLightCount();
                    try {
                        NavStore.sdkEta = new SimpleDateFormat("HH:mm", Locale.CHINA)
                                .format(new Date(System.currentTimeMillis() + NavStore.sdkRemainS * 1000L));
                    } catch (Throwable ignored) {}
                    lastInfoTurnText = turn + " " + NavStore.sdkDist + "米 · 剩余" + (NavStore.sdkRemainM / 1000) + "km";
                    NavStore.sdkNavSummary = "SDK导航：" + lastInfoTurnText + (NavStore.sdkRoad.length() > 0 ? " · " + NavStore.sdkRoad : "");
                    NavStore.sdkNavActive = true;
                }
            } else if ("onLocationChange".equals(name)) {
                if (args != null && args.length > 0 && args[0] instanceof AMapNaviLocation) {
                    AMapNaviLocation loc = (AMapNaviLocation) args[0];
                    if (loc != null && loc.getCoord() != null) {
                        NaviLatLng c = loc.getCoord();
                        double[] w = ChinaCoord.gcjToWgs(c.getLongitude(), c.getLatitude());
                        NavStore.lat = w[1];
                        NavStore.lon = w[0];
                        NavStore.hasGps = true;
                        NavStore.lastGpsTs = System.currentTimeMillis();
                    }
                    if (loc != null && loc.getBearing() >= 0) NavStore.hdg = loc.getBearing();
                }
            } else if ("showLaneInfo".equals(name)) {
                handleLaneInfo(args);
            } else if ("onArriveDestination".equals(name)) {
                NavStore.sdkNavSummary = "已到达目的地";
            } else if ("onStartNavi".equals(name)) {
                statusText = "SDK 导航已开始（type=" + (args != null && args.length > 0 ? args[0] : "?") + "）";
            }
        } catch (Throwable t) {
            statusText = "SDK 回调处理异常: " + t.getMessage();
        }
    }

    /** 把 AMapNavi.getNaviPaths() 中所有候选转成 RoutePlan（保持 SDK 算路时的顺序，映射 HashMap 的 key 为 pathId） */
    private List<AmapNav.RoutePlan> collectPathsFromNavi() {
        List<AmapNav.RoutePlan> out = new ArrayList<>();
        try {
            HashMap map = navi.getNaviPaths();
            if (map == null || map.isEmpty()) {
                AMapNaviPath cur = navi.getNaviPath();
                if (cur != null) {
                    AmapNav.RoutePlan r = convertPath(cur, pendingMode, pendingDestName);
                    if (r != null) out.add(r);
                }
                return out;
            }
            for (Object k : map.keySet()) {
                if (out.size() >= 5) break;
                Object v = map.get(k);
                if (!(v instanceof AMapNaviPath)) continue;
                AMapNaviPath p = (AMapNaviPath) v;
                AmapNav.RoutePlan r = convertPath(p, pendingMode, pendingDestName);
                if (r == null) continue;
                if (k instanceof Integer) r.sdkPathId = ((Integer) k).intValue();
                else if (k instanceof Long) r.sdkPathId = ((Long) k).longValue();
                out.add(r);
            }
        } catch (Throwable t) {
            statusText = "解析候选路线异常: " + t.getMessage();
        }
        return out;
    }

    public static AmapNav.RoutePlan convertPath(AMapNaviPath p, String mode, String destLabel) {
        try {
            List coords = p.getCoordList();
            if (coords == null || coords.size() < 2) return null;
            int n = coords.size();
            AmapNav.RoutePlan rp = new AmapNav.RoutePlan();
            rp.mode = mode; // 铁律：驾车 mode="car"
            rp.name = destLabel != null && destLabel.length() > 0 ? destLabel : "目的地";
            rp.lats = new double[n];
            rp.lons = new double[n];
            rp.cum = new double[n];
            for (int i = 0; i < n; i++) {
                NaviLatLng nl = (NaviLatLng) coords.get(i);
                double[] w = ChinaCoord.gcjToWgs(nl.getLongitude(), nl.getLatitude());
                rp.lons[i] = w[0];
                rp.lats[i] = w[1];
                if (i > 0) {
                    double ml = 111320.0 * Math.cos(Math.toRadians(rp.lats[0]));
                    rp.cum[i] = rp.cum[i - 1] + Math.hypot((rp.lons[i] - rp.lons[i - 1]) * ml, (rp.lats[i] - rp.lats[i - 1]) * 110574.0);
                }
            }
            rp.totalM = p.getAllLength() > 0 ? p.getAllLength() : rp.cum[n - 1];
            rp.totalDurS = p.getAllTime() > 0 ? p.getAllTime() : (int) Math.max(60, rp.totalM / 8.0);
            rp.lights = p.getTrafficLightCount();
            String lb = p.getLabels();
            rp.labelTag = (lb != null && lb.trim().length() > 0 && lb.length() <= 20) ? lb.trim() : "";
            rp.sdkPathId = p.getPathid();

            List gl = p.getNaviGuideList();
            double acc = 0;
            if (gl != null) {
                for (int i = 0; i < gl.size(); i++) {
                    Object o = gl.get(i);
                    if (!(o instanceof AMapNaviStep)) continue;
                    AMapNaviStep st = (AMapNaviStep) o;
                    int len = st.getLength();
                    acc += len;
                    AmapNav.StepInfo si = new AmapNav.StepInfo();
                    si.turnType = iconToTurnType(st.getIconType());
                    si.turnStr = iconToTurnStr(st.getIconType());
                    String rd = "";
                    List links = st.getLinks();
                    if (links != null) {
                        for (int j = 0; j < links.size(); j++) {
                            if (links.get(j) instanceof AMapNaviLink) {
                                String r0 = ((AMapNaviLink) links.get(j)).getRoadName();
                                if (r0 != null && r0.length() > 0) { rd = r0; break; }
                            }
                        }
                    }
                    si.road = rd;
                    si.endM = Math.min(rp.totalM, acc);
                    rp.steps.add(si);
                }
            }
            if (rp.steps.isEmpty()) {
                AmapNav.StepInfo si = new AmapNav.StepInfo(); si.turnType = 4; si.endM = rp.totalM; rp.steps.add(si);
            } else {
                rp.steps.get(rp.steps.size() - 1).endM = rp.totalM;
            }
            return rp;
        } catch (Throwable t) {
            return null;
        }
    }

    public static int iconToTurnType(int icon) {
        switch (icon) {
            case 2: case 6: case 21: case 4: case 65: return 1;
            case 3: case 7: case 22: case 5: case 66: return 2;
            case 8: case 19: case 24: return 3;
            case 15: return 4;
            default: return 0;
        }
    }

    public static String iconToTurnStr(int icon) {
        // 严格对应高德官方 IconType 枚举（com.amap.api.navi.enums.IconType）
        switch (icon) {
            case 2: return "left";
            case 3: return "right";
            case 4: return "slight_left";
            case 5: return "slight_right";
            case 6: return "hard_left";
            case 7: return "hard_right";
            case 8: return "uturn";
            case 10: return "waypoint";
            case 11: case 12: case 17: case 18: case 21: case 22:
            case 23: case 24: case 25: case 26: case 27: case 28: return "roundabout";
            case 13: return "sapa";
            case 14: return "tollgate";
            case 15: return "arrive";
            case 16: return "tunnel";
            case 19: return "uturn_right";
            case 65: return "merge_left";
            case 66: return "merge_right";
            case 9: case 20: case 1: default: return "straight";
        }
    }

    /** 解析 AMapNaviListener.showLaneInfo(AMapLaneInfo[], ...)：反射读取字段/方法，兼容不同 SDK 版本签名 */
    private void handleLaneInfo(Object[] args) {
        if (args == null || args.length == 0 || args[0] == null) return;
        try {
            int n = java.lang.reflect.Array.getLength(args[0]);
            if (n <= 0) { BridgeService.pushLaneBle(new byte[]{0}); return; }
            if (n > 6) n = 6;
            byte[] out = new byte[1 + n];
            out[0] = (byte) n;
            boolean anyRec = false;
            for (int i = 0; i < n; i++) {
                Object el = java.lang.reflect.Array.get(args[0], i);
                int act = 0;
                boolean rec = false;
                if (el != null) {
                    try {
                        Method m = el.getClass().getMethod("getLaneTypeIdArray");
                        char[] ca = (char[]) m.invoke(el);
                        if (ca != null && ca.length > 0) act = (int) ca[0];
                    } catch (Throwable ignored) {}
                    if (act == 0 || act == 255) {
                        try {
                            int[] fl = (int[]) el.getClass().getField("frontLane").get(el);
                            if (fl != null && fl.length > 0) act = fl[0];
                        } catch (Throwable ignored) {}
                    }
                    try {
                        Method mr = el.getClass().getMethod("isRecommended");
                        Object rv = mr.invoke(el);
                        if (rv instanceof Boolean) rec = (Boolean) rv;
                    } catch (Throwable ignored) {}
                }
                int icon = laneIconCode(act);
                if (rec) { icon |= 0x80; anyRec = true; }
                out[1 + i] = (byte) icon;
            }
            if (!anyRec) out[1] = (byte) (out[1] | 0x80);
            BridgeService.pushLaneBle(out);
        } catch (Throwable ignored) {}
    }

    /** 高德官方 LaneAction 常量映射到副屏车道图标码（0直 1左 2右 3直左 4直右 5左掉头 6左右 7直左右 8右掉头 9直掉头 10特殊道） */
    public static int laneIconCode(int a) {
        switch (a) {
            case 1: return 1;
            case 3: return 2;
            case 2: case 13: case 16: case 20: return 3;
            case 4: case 17: case 19: return 4;
            case 5: case 11: case 14: return 5;
            case 6: return 6;
            case 7: return 7;
            case 8: case 12: case 18: return 8;
            case 9: case 10: return 9;
            case 21: case 23: case 24: case 25: return 10;
            default: return 0;
        }
    }

    private static String modeCn(String m) {
        if ("bike".equals(m)) return "骑行";
        if ("walk".equals(m)) return "步行";
        return "驾车";
    }

    /** 触发 SDK 算路（主线程执行）。多候选策略仅驾车有意义；步行/骑行用单线或 SDK 默认 */
    public void calculateRoute(final String mode, final double startLatWgs, final double startLonWgs,
                               final double endLonGcj, final double endLatGcj,
                               final String destLabel, final boolean multi) {
        mainHandler.post(new Runnable() {
            @Override public void run() {
                if (!ensureInit()) {
                    CandidateCallback cb = sCandCallback;
                    if (cb != null) cb.onCandidates(new ArrayList<AmapNav.RoutePlan>(), statusText);
                    return;
                }
                try {
                    String m = ("walk".equals(mode) || "bike".equals(mode)) ? mode : "car";
                    pendingMode = m;
                    pendingDestName = destLabel != null ? destLabel : "目的地";
                    double[] sG = ChinaCoord.wgsToGcj(startLonWgs, startLatWgs);
                    pendStartLatGcj = sG[1]; pendStartLonGcj = sG[0];
                    pendEndLatGcj = endLatGcj; pendEndLonGcj = endLonGcj;

                    navi.setMultipleRouteNaviMode(multi && "car".equals(m));
                    navi.setIsNaviTravelView(!"car".equals(m));
                    try { navi.setUseInnerVoice(false); } catch (Throwable ignored) {}

                    boolean accepted = false;
                    if ("walk".equals(m)) {
                        NaviLatLng from = new NaviLatLng(sG[1], sG[0]);
                        NaviLatLng to = new NaviLatLng(endLatGcj, endLonGcj);
                        accepted = navi.calculateWalkRoute(from, to);
                    } else if ("bike".equals(m)) {
                        NaviLatLng from = new NaviLatLng(sG[1], sG[0]);
                        NaviLatLng to = new NaviLatLng(endLatGcj, endLonGcj);
                        accepted = navi.calculateRideRoute(from, to);
                    } else {
                        boolean avoidHighway = getPrefsBool("avoid_highway", false);
                        int strategy;
                        try {
                            strategy = multi ? navi.strategyConvert(true, avoidHighway, false, false, true)
                                             : navi.strategyConvert(false, avoidHighway, false, false, false);
                        } catch (Throwable th) { strategy = 10; }
                        ArrayList<NaviLatLng> starts = new ArrayList<>();
                        starts.add(new NaviLatLng(sG[1], sG[0]));
                        ArrayList<NaviLatLng> ends = new ArrayList<>();
                        ends.add(new NaviLatLng(endLatGcj, endLonGcj));
                        ArrayList<NaviLatLng> vias = new ArrayList<>();
                        accepted = navi.calculateDriveRoute(starts, ends, vias, strategy);
                    }
                    calcPending = accepted;
                    if (!accepted) {
                        statusText = "SDK 拒绝算路请求（起点或终点超出当前地图服务区）";
                        NavStore.sdkNavSummary = statusText;
                        CandidateCallback cb = sCandCallback;
                        if (cb != null) cb.onCandidates(new ArrayList<AmapNav.RoutePlan>(), statusText);
                    } else {
                        statusText = "SDK 正在计算" + modeCn(m) + "候选路线…";
                        NavStore.sdkNavSummary = statusText;
                    }
                } catch (Throwable t) {
                    statusText = "SDK 算路异常: " + t.getMessage();
                    CandidateCallback cb = sCandCallback;
                    if (cb != null) cb.onCandidates(new ArrayList<AmapNav.RoutePlan>(), statusText);
                }
            }
        });
    }

    private boolean getPrefsBool(String k, boolean def) {
        try { return appCtx.getSharedPreferences("navbridge", 0).getBoolean(k, def); } catch (Throwable t) { return def; }
    }

    /** 在 SDK 内选中某条候选路径并启动 GPS 导航或模拟导航（返回错误信息，null 为成功） */
    public String startNavigation(final AmapNav.RoutePlan plan, final boolean emulator) {
        if (!ensureInit()) return statusText;
        final String errHolder[] = new String[1];
        final boolean done[] = new boolean[1];
        mainHandler.post(new Runnable() {
            @Override public void run() {
                try {
                    stopAllInternal();
                    if (plan.sdkPathId != 0) {
                        try { navi.selectRouteId((int) plan.sdkPathId); } catch (Throwable ignored) {}
                    }
                    if (emulator) navi.setEmulatorNaviSpeed(60);
                    BridgeService.notifySdkNavStarted(appCtx);
                    boolean ok = navi.startNavi(emulator ? NaviType.EMULATOR : NaviType.GPS);
                    errHolder[0] = ok ? null : "AMapNavi.startNavi 返回 false";
                } catch (Throwable t) {
                    errHolder[0] = t.getMessage();
                } finally {
                    done[0] = true;
                }
            }
        });
        long t0 = System.currentTimeMillis();
        while (!done[0] && System.currentTimeMillis() - t0 < 2500L) {
            try { Thread.sleep(25); } catch (InterruptedException ignored) {}
        }
        NavStore.cruiseActive = false;
        if (errHolder[0] == null) {
            NavStore.sdkNavActive = true;
            statusText = emulator ? "SDK 模拟导航运行中" : "SDK GPS 导航运行中";
            NavStore.sdkNavSummary = statusText;
        }
        return errHolder[0];
    }

    /** 开启智能巡航（借鉴 StopWatch NaviBridge：startAimlessMode(3)） */
    public String startCruise() {
        if (!ensureInit()) return statusText;
        mainHandler.post(new Runnable() {
            @Override public void run() {
                try {
                    try { navi.stopNavi(); } catch (Throwable ignored) {}
                    navi.startAimlessMode(3);
                    NavStore.cruiseActive = true;
                    BridgeService.notifySdkNavStarted(appCtx);
                    NavStore.sdkNavActive = false;
                    statusText = "SDK 巡航已开启（startAimlessMode(3)）";
                    NavStore.sdkNavSummary = statusText;
                } catch (Throwable t) {
                    statusText = "开启巡航失败: " + t.getMessage();
                    NavStore.sdkNavSummary = statusText;
                }
            }
        });
        return null;
    }

    public void stopAll() {
        mainHandler.post(new Runnable() {
            @Override public void run() { stopAllInternal(); }
        });
    }

    private void stopAllInternal() {
        try { if (navi != null) navi.stopNavi(); } catch (Throwable ignored) {}
        try { if (navi != null) navi.stopAimlessMode(); } catch (Throwable ignored) {}
        calcPending = false;
        NavStore.cruiseActive = false;
        NavStore.sdkNavActive = false;
        statusText = "SDK 导航/巡航已停止";
        NavStore.sdkNavSummary = statusText;
    }
}
