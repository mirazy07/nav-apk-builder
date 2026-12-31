package com.mirazy.navbridge;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;

import com.amap.api.services.core.LatLonPoint;
import com.amap.api.services.core.PoiItem;
import com.amap.api.services.poisearch.PoiResult;
import com.amap.api.services.poisearch.PoiSearch;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/** 前台导航服务：持有定位与推送循环，导航核心与传输解耦（BLE 主用 / WiFi 备用） */
public class BridgeService extends Service {
    public static final String EXTRA_IP = "board_ip";
    public static final String EXTRA_TRANSPORT = "transport";

    public static final String ACTION_SCAN_BT = "com.mirazy.navbridge.SCAN_BT";
    public static final String ACTION_DISCONNECT_BT = "com.mirazy.navbridge.DISCONNECT_BT";
    public static final String ACTION_SET_TRANSPORT = "com.mirazy.navbridge.SET_TRANSPORT";
    public static final String ACTION_BEGIN_SESSION = "com.mirazy.navbridge.BEGIN_SESSION";
    public static final String ACTION_STOP_SESSION = "com.mirazy.navbridge.STOP_SESSION";
    public static final String ACTION_REFRESH_WEATHER = "com.mirazy.navbridge.REFRESH_WEATHER";
    public static final String ACTION_OPEN_WEATHER = "com.mirazy.navbridge.OPEN_WEATHER";
    public static final String ACTION_CLOSE_WEATHER = "com.mirazy.navbridge.CLOSE_WEATHER";
    public static final String ACTION_PUSH_MAP_NOW = "com.mirazy.navbridge.PUSH_MAP_NOW";
    public static final String ACTION_DEMO_MAP = "com.mirazy.navbridge.DEMO_MAP";
    public static final String ACTION_PUSH_CFG = "com.mirazy.navbridge.PUSH_CFG";
    public static final String ACTION_WAKE_ONLY = "com.mirazy.navbridge.WAKE_ONLY";
    public static final String ACTION_AI_ALERT_DONE = "com.mirazy.navbridge.AI_ALERT_DONE";
    public static final String ACTION_AI_PICK = "com.mirazy.navbridge.AI_PICK";

    private static final String CH_ID = "nav_bridge_silent_min_v2";
    private static final String NAV_GUIDE_CH = "nav_guidance_low_v1"; // v3.32 导航指路专用静默渠道
    private static final int NAV_GUIDE_ID = 4107; // v3.32 换全新渠道 ID 以突破系统已锁定的旧 LOW 重要性
    private static final int NOTIF_ID = 2002;

    /** 当前激活的路线推进器（由 MainActivity 算路成功后注入，服务循环内读取） */
    public static volatile AmapNav.Tracker currentTracker = null;

    private ScheduledExecutorService pushExec;
    private ScheduledExecutorService loopCtrl;
    private ExecutorService netExec;
    private PowerManager.WakeLock wakeLock;

    private volatile String boardIp = "192.168.88.181";
    private volatile int boardPort = 8080;
    private static volatile int sBoardPortStatic = 8080;
    private volatile String transport = "ble";

    public static volatile BridgeService activeInstance = null;
    private BleClient bleClient;
    private volatile double tempC = 0;
    private volatile boolean hasTemp = false;
    private volatile float smoothMpp = 2.2f;
    private static volatile JSONArray g_areasCache = new JSONArray();
    private volatile long lastTempFetch = 0L;
    private long lastRerouteAttemptMs = 0L;

    // MotoNav 式 10Hz 距离外推：1Hz 算路回调之间按车速平滑推进距离，HUD 数字连续跳动
    private long lastFullTickMs = 0L;
    private long lastMediaStateMs = 0L;
    private String lastMediaStateKey = "";
    private long lastListenerCheckMs = 0L;
    private int baseDist = 300;
    private long baseDistTs = 0L;
    private boolean smoothValid = false;
    private String smoothTurn = "straight";
    private String smoothRoad = "";
    private String smoothEta = "";
    private float smoothHdg = 0f;
    private int[] smoothRouteXY = new int[0];
    private int smoothRoutePairs = 0;
    private JSONArray smoothRoadsJson = new JSONArray();
    private int smoothRemM = 0, smoothRemS = 0, smoothProgress = 0, smoothEtaH = -1, smoothEtaM = -1;
    private String lastMusicSig = null;
    private long lastMusicBleHeartbeatMs = 0L;
    private String lastMusicSongKey = null;
    private Bitmap lastCoverSrc = null;
    private String lastCoverKey = "";
    private byte[] cachedCover565 = null;
    private boolean coverSentForSong = false;
    private boolean bleMusicSessionActive = false;
    private String lastWifiMusicSig = null;
    private String lastWifiMusicSongKey = null;
    private boolean wifiCoverSent = false;
    private long lastWifiMusicMs = 0L;

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(Location loc) {
            if (loc == null) return;
            long now = System.currentTimeMillis();
            long fixTs = loc.getTime() > 0L ? loc.getTime() : now;
            // 拒绝系统缓存的旧定位（如出差/旅行留下的外地定位），否则会把外地旧坐标当成当前 GPS 推给副屏
            if (Math.abs(now - fixTs) > 3 * 60 * 1000L) {
                NavStore.gpsText = "已忽略过旧缓存定位（" + ((now - fixTs) / 60000L) + "分钟前，" + loc.getProvider() + "），等待实时定位…";
                return;
            }
            NavStore.hasGps = true;
            NavStore.lat = loc.getLatitude();
            NavStore.lon = loc.getLongitude();
            if (loc.hasSpeed()) NavStore.speedKmh = loc.getSpeed() * 3.6f;
            else NavStore.speedKmh = Math.max(0f, NavStore.speedKmh * 0.8f);
            if (loc.hasAltitude()) { NavStore.alt = (float) loc.getAltitude(); NavStore.hasAlt = true; }
            if (loc.hasBearing() && NavStore.speedKmh > 2f) NavStore.hdg = loc.getBearing();
            NavStore.lastGpsTs = fixTs;
            NavStore.gpsText = String.format(java.util.Locale.US, "%.5f, %.5f（车速 %.0f km/h，海拔 %.0f m）",
                    NavStore.lat, NavStore.lon, NavStore.speedKmh, NavStore.alt);
            try {
                RideRecorder.onFix(NavStore.lat, NavStore.lon, NavStore.speedKmh,
                        loc.getTime() > 0 ? loc.getTime() : System.currentTimeMillis());
            } catch (Throwable ignored) {}
        }
        @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
        @Override public void onProviderEnabled(String provider) {}
        @Override public void onProviderDisabled(String provider) {}
    };

    @Override
    public void onCreate() {
        super.onCreate();
        boardIp = getSharedPreferences("navbridge", MODE_PRIVATE).getString("board_ip", "192.168.88.181");
        transport = getSharedPreferences("navbridge", MODE_PRIVATE).getString("transport", "ble");
        NavStore.transport = transport;
        applyBoardAddr(boardIp);
        netExec = Executors.newFixedThreadPool(2);
        activeInstance = this;
        sAppCtxStatic = getApplicationContext();
        sBoardPortStatic = boardPort;
        startFg("后台服务运行中");
        // v3.37 省电策略：不再常驻 PARTIAL_WAKE_LOCK（原 24h 持锁让 CPU 永不休眠）。
        // 仅导航/巡航/高德镜像期间按需持锁（updatePowerMode），其余时间 CPU 可进深度睡眠，靠 BLE 事件唤醒。
        ensureBleClient();
        NavStore.callShowEnabled = getSharedPreferences("navbridge", MODE_PRIVATE).getBoolean("call_show", true);
        try { RideRecorder.init(this); } catch (Throwable ignored) {}
        try { Keys.apply(this); } catch (Throwable ignored) {}
        try { callWatcher = new CallWatcher(); callWatcher.start(this); } catch (Throwable ignored) {}
        try { carBcReg = new AmapCarBroadcast(); carBcReg.start(this); } catch (Throwable ignored) {}
        try { startAiAlertLoop(); } catch (Throwable ignored) {}
        try { startLanDiscover(); } catch (Throwable ignored) {}
        try { // v3.40 恢复远程通道话题并重连
            String t = getSharedPreferences("navbridge", MODE_PRIVATE).getString("ai_mqtt_topic", "");
            if (t != null && t.length() > 0 && NavStore.aiMqttTopic.length() == 0) {
                NavStore.aiMqttTopic = t;
                startMqttMirrorStatic();
            }
        } catch (Throwable ignored) {}
    }

    // v3.30：UDP 自动发现副屏与电脑 8767 服务，换 WiFi / 换电脑网络无需改固件与手动 IP
    private void startLanDiscover() {
        new Thread(new Runnable() {
            @Override public void run() {
                while (true) {
                    try {
                        java.net.DatagramSocket ds = new java.net.DatagramSocket();
                        ds.setBroadcast(true);
                        ds.setSoTimeout(600);
                        byte[] q = "NAV_DISCOVER".getBytes(StandardCharsets.UTF_8);
                        java.net.InetAddress bcast = java.net.InetAddress.getByName("255.255.255.255");
                        ds.send(new java.net.DatagramPacket(q, q.length, bcast, 8769));
                        ds.send(new java.net.DatagramPacket(q, q.length, bcast, 8768));
                        long t0 = System.currentTimeMillis();
                        String board = null, svc = null;
                        while (System.currentTimeMillis() - t0 < 1500) {
                            try {
                                byte[] buf = new byte[256];
                                java.net.DatagramPacket p = new java.net.DatagramPacket(buf, buf.length);
                                ds.receive(p);
                                String s = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                                if (s.startsWith("NAV_BOARD=") && board == null) board = s.substring(10).trim();
                                else if (s.startsWith("NAV_SERVICE=") && svc == null) svc = s.substring(12).trim();
                            } catch (java.net.SocketTimeoutException te) { break; }
                        }
                        ds.close();
                        if (board != null && board.startsWith("http://") && !board.equals("http://" + boardIp + ":" + boardPort)) {
                            applyBoardAddr(board);
                            getSharedPreferences("navbridge", MODE_PRIVATE).edit().putString("board_ip", boardIp).apply();
                        }
                        if (svc != null && svc.startsWith("http://")) {
                            String target = board != null ? board : ("http://" + boardIp + ":" + boardPort);
                            String u = target + "/aiconfig?url=" + java.net.URLEncoder.encode(svc, "UTF-8");
                            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
                            c.setConnectTimeout(1200); c.setReadTimeout(1200);
                            c.getResponseCode();
                            c.disconnect();
                        }
                    } catch (Throwable ignored) {}
                    // v3.37 省电：APP 在前台时 60 秒补一次发现；后台/息屏降到 10 分钟一次（换网时前台打开 APP 会立即重发现）
                    try { Thread.sleep(NavStore.appInForeground ? 60000 : 600000); } catch (InterruptedException ie) { return; }
                }
            }
        }, "lan_disc").start();
    }

    private static volatile android.content.Context sAppCtxStatic = null;
    private CallWatcher callWatcher;
    private AmapCarBroadcast carBcReg;
    private String lastCallPushed = "";
    private long lastCallPushMs = 0L;
    private long lastFastMoveMs = 0L;
    private long lastExtrasSlowMs = 0L;
    private volatile long lastPoiReqSeqSeen = 0L;
    private volatile String lastPanelCmdKey = "";
    private volatile long lastPanelCmdTs = 0L;
    private volatile boolean routePollBusy = false;
    public static volatile int panelModeCode = 0; // 0 car / 1 bike / 2 walk，默认驾车
    private volatile String lastPoiKeyword = "";

    public void publicEnsureLoops() { ensureLoopsRunning(); }

    /** 确保前台服务已唤醒但不错误开启导航会话（供 APP 里收音机/选路线/推送候选等独立功能调用） */
    public static void ensureServiceAwake(Context c) {
        try {
            Intent i = new Intent(c.getApplicationContext(), BridgeService.class);
            i.setAction(ACTION_WAKE_ONLY);
            if (Build.VERSION.SDK_INT >= 26) c.getApplicationContext().startForegroundService(i);
            else c.getApplicationContext().startService(i);
        } catch (Throwable t) {
            try { c.getApplicationContext().startService(new Intent(c.getApplicationContext(), BridgeService.class).setAction(ACTION_WAKE_ONLY)); } catch (Throwable ignored) {}
        }
    }

    /** v3.38 / 固件 v41.69：手机显式唤醒副屏导航页（第一优先级，无条件解除回桌面锁存，可反复发起）。
     *  副屏回到桌面后除 AI 监测外绝不自主弹回唤醒界面，必须等手机显式唤醒或新会话首包；
     *  BLE TYPE_UI cmd=6 直达，Wi-Fi /nav/wake 同步兜底，不依赖 activeInstance 是否已就绪（服务冷启动时也能发出）。 */
    public static boolean wakePanelNavStatic(Context c) {
        try { ensureServiceAwake(c); } catch (Throwable ignored) {}
        BridgeService s = activeInstance;
        boolean sent = false;
        if (s != null && s.bleClient != null && s.bleClient.isReady()) {
            try { s.bleClient.sendUiCmd(6); sent = true; } catch (Throwable ignored) {}
        }
        // 无论 BLE 是否就绪、服务实例是否已创建，都用 Wi-Fi /nav/wake 异步兜底，手机发起始终为第一优先级
        if (sAppCtxStatic != null || c != null) {
            try {
                new Thread(new Runnable() {
                    @Override public void run() { httpGetBoardCodeStatic("/nav/wake"); }
                }, "nav-wake").start();
                sent = true;
            } catch (Throwable ignored) {}
        }
        return sent;
    }

    /** v3.39 / 固件 v41.70：手机显式唤醒副屏音乐页（第一优先级，无条件解除回桌面锁存，可反复发起）。
     *  BLE TYPE_UI cmd=7 直达（BLE-only、WiFi 推送失败也能强制唤醒），Wi-Fi /music?open=1 异步兜底。 */
    public static boolean wakePanelMusicStatic(Context c) {
        try { ensureServiceAwake(c); } catch (Throwable ignored) {}
        BridgeService s = activeInstance;
        boolean sent = false;
        if (s != null && s.bleClient != null && s.bleClient.isReady()) {
            try { s.bleClient.sendUiCmd(7); sent = true; } catch (Throwable ignored) {}
        }
        if (sAppCtxStatic != null || c != null) {
            try {
                new Thread(new Runnable() {
                    @Override public void run() { httpGetBoardCodeStatic("/music?open=1"); }
                }, "music-wake").start();
                sent = true;
            } catch (Throwable ignored) {}
        }
        return sent;
    }

    /** v3.34 收音机控制走蓝牙（手机负责指令、板子独立执行，无需同一 WiFi）；返回是否已发出。 */
    public static boolean sendRadioCmdStatic(Context c, int cmd, int arg) {
        try { ensureServiceAwake(c); } catch (Throwable ignored) {}
        BridgeService s = activeInstance;
        if (s != null && s.bleClient != null && s.bleClient.isReady()) {
            try {
                s.bleClient.sendTyped(BleProtocol.TYPE_RADIO_CMD, new byte[]{(byte) cmd, (byte) arg}, true);
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /** 推送候选路线二进制包到副屏（BLE 0x21 + 同 WiFi HTTP POST /routeopts 静默同步，绝不打开选路页） */
    public void pushRouteOptionsBinary(final byte[] pkt, final boolean openPage) {
        if (pkt == null) return;
        try {
            if (bleClient != null && bleClient.isReady()) {
                bleClient.sendTyped(BleProtocol.TYPE_ROUTE_OPTS, pkt, true);
            }
        } catch (Throwable ignored) {}
        if (netExec != null) {
            netExec.submit(new Runnable() {
                @Override public void run() {
                    postWifiBytesNow("/routeopts", pkt);  // 副屏不做选择，同步候选绝不带 open 参数
                }
            });
        }
    }

    public void openRoutePickerOnBoard() {
        // 产品铁律：副屏不做任何路线选择，只静默同步候选状态，绝不请求打开选路页
        pushCandidatesToBoard();
    }

    public static void pushCandidatesToBoard() {
        BridgeService s = activeInstance;
        if (s == null) return;
        final byte[] pkt = RouteCandidates.packForBoard(NavStore.candidates, NavStore.selectedCandIdx, panelModeCode);
        s.pushRouteOptionsBinary(pkt, false);
    }

    /** 供 APP 内按钮调用：先唤醒服务循环，再执行面板指令（如 POI|加油站），避免 activeInstance 为空丢指令 */
    public static void runPanelCommand(final Context c, final String cmd) {
        if (cmd == null || cmd.length() == 0) return;
        ensureServiceAwake(c);
        BridgeService s = activeInstance;
        if (s != null) { s.handlePanelCommandInternal(cmd); return; }
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override public void run() {
                BridgeService s2 = activeInstance;
                if (s2 != null) s2.handlePanelCommandInternal(cmd);
                else NavStore.lastPanelCmdMsg = "后台服务正在启动，请 2 秒后重试该按钮";
            }
        }, 1000L);
    }

    /** SDK GPS/模拟导航或巡航启动时：唤醒推送循环并清掉本地 Tracker，改由 SDK 回调驱动推送 */
    public static void notifySdkNavStarted(Context c) {
        ensureServiceAwake(c);
        BridgeService s = activeInstance;
        if (s != null) s.enterSdkNavMode();
        wakePanelNavStatic(c);
    }

    public void enterSdkNavMode() {
        currentTracker = null;
        clearNavGuideNotif();
        ensureLoopsRunning();
    }

    public void refreshCallWatcher() {
        if (callWatcher == null) callWatcher = new CallWatcher();
        callWatcher.start(this);
    }

    public static void refreshCallWatcherStatic(Context c) {
        BridgeService s = activeInstance;
        if (s != null) s.refreshCallWatcher();
        else ensureServiceAwake(c);
    }

    /** 把候选路线 WGS 折线抽稀投影为以手机当前位置为原点的米级 dx,dy（供 SDK 导航 3D 路线显示） */
    private static int[] projectRouteRelative(AmapNav.RoutePlan rp, double lat, double lon) {
        if (rp == null || rp.lats == null || rp.lats.length < 2 || lat == 0) return new int[0];
        int n = rp.lats.length;
        int cnt = Math.min(110, n);
        int[] out = new int[cnt * 2];
        double mLat = 111320.0, mLon = 111320.0 * Math.cos(Math.toRadians(lat));
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double d = Math.hypot((rp.lons[i] - lon) * mLon, (rp.lats[i] - lat) * mLat);
            if (d < bestD) { bestD = d; best = i; }
        }
        for (int k = 0; k < cnt; k++) {
            int idx = Math.min(n - 1, best + k * Math.max(1, (n - best) / cnt));
            out[k * 2] = (int) Math.round((rp.lons[idx] - lon) * mLon);
            out[k * 2 + 1] = (int) Math.round((rp.lats[idx] - lat) * mLat);
        }
        return out;
    }

    /** 副屏主动发来 0x20 UTF-8 指令（或 WiFi 轮询到 req_seq 变更） */
    /** 推送车道级引导包到副屏（BLE 0x25，手机端解析后即时下发） */
    public static void pushLaneBle(final byte[] payload) {
        BridgeService s = activeInstance;
        if (s == null || payload == null) return;
        try {
            if (s.bleClient != null && s.bleClient.isReady()) {
                s.bleClient.sendTyped(BleProtocol.TYPE_LANE_INFO, payload, true);
            }
        } catch (Throwable ignored) {}
    }

    public static void handlePanelCommand(String cmd) {
        if (cmd == null || cmd.length() == 0) return;
        BridgeService s = activeInstance;
        if (s != null) s.handlePanelCommandInternal(cmd);
    }

    private volatile String lastExecutedPanelCmd = "";
    private volatile long lastExecutedPanelCmdMs = 0L;

    private void handlePanelCommandInternal(final String cmd) {
        long now = System.currentTimeMillis();
        if (cmd.equals(lastPanelCmdKey) && now - lastPanelCmdTs < 3000L) return;
        lastPanelCmdKey = cmd; lastPanelCmdTs = now;
        lastExecutedPanelCmd = cmd;
        lastExecutedPanelCmdMs = now;
        NavStore.lastPanelCmdMsg = "副屏指令：" + cmd + "（处理中）";
        Thread t = new Thread(new Runnable() {
            @Override public void run() { execPanelCmdNow(cmd); }
        }, "panel-cmd");
        t.start();
    }

    // 仅保存在内存中的最近一次搜索结果（铁律：不做收藏/常用目的地持久化）
    private final List<AmapNav.Poi> lastPoiChoices = new ArrayList<>();
    private int lastPoiSelIdx = 0;
    private double lastDestLonGcj = 0, lastDestLatGcj = 0;
    private String lastDestName = "";

    /** 把状态文本回传副屏选路线页底部状态栏（BLE 0x24 直达为主 + Wi-Fi HTTP 双保险） */
    private void pushBoardStatus(String s) {
        final String txt = RouteCandidates.utf8Prefix(s, 84);
        NavStore.lastPanelCmdMsg = txt;
        if (txt.length() == 0) return;
        // 1) BLE 直达：手机不在副屏同一 Wi-Fi（用流量/不同网段/路由隔离）时也能秒回执，杜绝误报「手机未回应」
        try {
            if (bleClient != null && bleClient.isReady()) {
                bleClient.sendTyped(BleProtocol.TYPE_RP_STATUS, txt.getBytes(StandardCharsets.UTF_8), true);
            }
        } catch (Throwable ignored) {}
        if (netExec == null) return;
        netExec.submit(new Runnable() {
            @Override public void run() {
                httpGetBoardNow("/routeopts?msg=" + encodeUrl(txt));
            }
        });
    }

    private void pushPoiListToBoard(final List<AmapNav.Poi> pois, final int selIdx) {
        if (pois == null || pois.isEmpty()) return;
        double refLatGcj = 0, refLonGcj = 0;
        try {
            if (NavStore.lat != 0) {
                double[] gcj = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                refLonGcj = gcj[0]; refLatGcj = gcj[1];
            }
        } catch (Throwable ignored) {}
        final byte[] pkt = RouteCandidates.packPoisForBoard(pois, selIdx, refLatGcj, refLonGcj);
        try {
            if (bleClient != null && bleClient.isReady()) bleClient.sendTyped(BleProtocol.TYPE_POI_LIST, pkt, true);
        } catch (Throwable ignored) {}
        if (netExec != null) netExec.submit(new Runnable() {
            @Override public void run() { postWifiBytesNow("/poilist", pkt); }
        });
    }

    private List<AmapNav.Poi> searchPoisViaSdk(String kw, double latGcj, double lonGcj, boolean aroundBound, StringBuilder errOut) {
        List<AmapNav.Poi> out = new ArrayList<>();
        try {
            Keys.apply(this);
        } catch (Throwable ignored) {}
        for (int pass = 0; pass < 2 && out.isEmpty(); pass++) {
            try {
                PoiSearch.Query q = new PoiSearch.Query(kw, "", "");
                q.setPageSize(8);
                boolean useBound = (pass == 0 && aroundBound && latGcj != 0);
                if (useBound) {
                    LatLonPoint center = new LatLonPoint(latGcj, lonGcj);
                    q.setLocation(center);
                    q.setDistanceSort(true);
                } else {
                    q.setCityLimit(false);
                }
                PoiSearch ps = new PoiSearch(getApplicationContext(), q);
                if (useBound) {
                    ps.setBound(new PoiSearch.SearchBound(new LatLonPoint(latGcj, lonGcj), 10000, true));
                }
                PoiResult res = ps.searchPOI();
                List<PoiItem> arr = (res != null) ? res.getPois() : null;
                if (arr != null) {
                    for (PoiItem it : arr) {
                        if (it == null || it.getTitle() == null) continue;
                        LatLonPoint ll = it.getLatLonPoint();
                        if (ll == null) continue;
                        AmapNav.Poi p = new AmapNav.Poi();
                        p.name = it.getTitle();
                        p.addr = it.getSnippet() != null ? it.getSnippet() : "";
                        p.lonGcj = ll.getLongitude();
                        p.latGcj = ll.getLatitude();
                        out.add(p);
                        if (out.size() >= 8) break;
                    }
                }
            } catch (Throwable t) {
                if (errOut != null && errOut.length() == 0) errOut.append(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
        }
        return out;
    }

    private List<AmapNav.Poi> searchPoisForBoard(String kw, double gLat, double gLon, StringBuilder errOut) {
        String webKey = getSharedPreferences("navbridge", MODE_PRIVATE).getString("amap_key", "").trim();
        double[] gcj = ChinaCoord.wgsToGcj(gLon, gLat);
        List<AmapNav.Poi> merged = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String webErr = "";
        if (webKey.length() > 0) {
            try {
                List<AmapNav.Poi> a = AmapNav.searchPoiAround(webKey, kw, gcj[0], gcj[1], 5);
                if (a != null) for (AmapNav.Poi p : a) {
                    if (p != null && p.name != null && seen.add(p.name)) merged.add(p);
                }
            } catch (Exception e) { webErr = e.getMessage() != null ? e.getMessage() : "Web搜索异常"; }
            if (merged.size() < 4) {
                try {
                    List<AmapNav.Poi> b = AmapNav.searchPoi(webKey, kw);
                    if (b != null) for (AmapNav.Poi p : b) {
                        if (merged.size() >= 4) break;
                        if (p != null && p.name != null && seen.add(p.name)) merged.add(p);
                    }
                } catch (Exception e) { if (webErr.length() == 0) webErr = e.getMessage(); }
            }
        } else {
            webErr = "未填Web Key";
        }
        if (merged.size() == 0 && Keys.hasSdkKey(this)) {
            StringBuilder sdkErr = new StringBuilder();
            List<AmapNav.Poi> s = searchPoisViaSdk(kw, gcj[1], gcj[0], true, sdkErr);
            for (AmapNav.Poi p : s) {
                if (merged.size() >= 4) break;
                if (p.name != null && seen.add(p.name)) merged.add(p);
            }
            if (merged.isEmpty() && sdkErr.length() > 0 && errOut != null) errOut.append(sdkErr);
        }
        if (merged.isEmpty() && errOut != null && errOut.length() == 0 && webErr.length() > 0) errOut.append(webErr);
        if (merged.size() > 4) merged = new ArrayList<>(merged.subList(0, 4));
        return merged;
    }

    private void computeAndPushForDest(final double dLonGcj, final double dLatGcj, final String dName) {
        String webKey = getSharedPreferences("navbridge", MODE_PRIVATE).getString("amap_key", "").trim();
        lastDestLonGcj = dLonGcj; lastDestLatGcj = dLatGcj; lastDestName = dName;
        double gLat = NavStore.lat, gLon = NavStore.lon;
        if (!NavStore.hasGps || gLat == 0) {
            pushBoardStatus("手机 GPS 定位未就绪，无法算路");
            return;
        }
        final String cleanDest = RouteCandidates.utf8Prefix(dName, 45);
        pushBoardStatus("目的地：" + cleanDest + "，算路中…");
        RouteCandidates.computeAsync(this, webKey, RouteCandidates.modeStr(panelModeCode), gLat, gLon,
                dLonGcj, dLatGcj, cleanDest, true, new RouteCandidates.RouteComputeListener() {
                    @Override public void onDone(List<AmapNav.RoutePlan> plans, String msg) {
                        if (plans != null && !plans.isEmpty()) {
                            int sel = NavStore.selectedCandIdx;
                            byte[] pkt = RouteCandidates.packForBoard(plans, sel, panelModeCode, cleanDest);
                            pushRouteOptionsBinary(pkt, true);
                            pushBoardStatus("目的地：" + cleanDest + " · " + plans.size() + "条路线已出");
                        } else {
                            String m = msg != null ? msg : "算路失败";
                            pushBoardStatus("算路失败：" + m);
                        }
                    }
                });
    }

    private void execPanelCmdNow(String cmd) {
        try {
            String[] parts = cmd.split("\\|", -1);
            String head = parts[0].trim().toUpperCase(java.util.Locale.US);
            if ("POI".equals(head) || "DEST".equals(head)) {
                if (parts.length < 2 || parts[1].trim().length() == 0) return;
                String kw = parts[1].trim();
                lastPoiKeyword = kw;
                pushBoardStatus("手机正在搜索「" + kw + "」…");
                double gLat = NavStore.lat, gLon = NavStore.lon;
                boolean hasLoc = NavStore.hasGps || (System.currentTimeMillis() - NavStore.lastGpsTs < 600000L);
                if (!hasLoc) {
                    ensureLoopsRunning();
                    Thread.sleep(1500);
                    hasLoc = NavStore.hasGps;
                    gLat = NavStore.lat; gLon = NavStore.lon;
                }
                if (!hasLoc || gLat == 0) {
                    NavStore.lastPoiResultText = "尚未获取手机定位，无法搜「" + kw + "」";
                    pushBoardStatus("手机定位未就绪：请先开启手机定位/GPS");
                    return;
                }
                StringBuilder errOut = new StringBuilder();
                List<AmapNav.Poi> pois = searchPoisForBoard(kw, gLat, gLon, errOut);
                if (pois.isEmpty()) {
                    String em = errOut.length() > 0 ? "（" + RouteCandidates.utf8Prefix(errOut.toString(), 40) + "）" : "";
                    NavStore.lastPoiResultText = "未找到「" + kw + "」" + em;
                    pushBoardStatus("未找到「" + kw + "」" + em);
                    return;
                }
                synchronized (lastPoiChoices) {
                    lastPoiChoices.clear();
                    lastPoiChoices.addAll(pois);
                }
                lastPoiSelIdx = 0;
                pushPoiListToBoard(pois, 0);
                NavStore.lastPoiResultText = "找到 " + pois.size() + " 个候选目的地，副屏可切换";
                // 先立即给首选目的地的 3 条路线（绝不让用户干等），副屏同时弹出其它目的地供一键切换
                computeAndPushForDest(pois.get(0).lonGcj, pois.get(0).latGcj, pois.get(0).name);
            } else if ("GO".equals(head) || "POI_SEL".equals(head)) {
                int i = parts.length >= 2 ? Integer.parseInt(parts[1].trim()) : -1;
                AmapNav.Poi p = null;
                synchronized (lastPoiChoices) {
                    if (i >= 0 && i < lastPoiChoices.size()) p = lastPoiChoices.get(i);
                }
                if (p == null) {
                    pushBoardStatus("该目的地候选已过期，请重新搜索");
                    return;
                }
                lastPoiSelIdx = i;
                computeAndPushForDest(p.lonGcj, p.latGcj, p.name);
            } else if ("PLAN".equals(head)) {
                // 副屏「手机选路」：把手机拉到最前并聚焦目的地输入，全部路线选择在手机完成
                pushBoardStatus("请在手机选择目的地与路线…");
                try {
                    android.content.Intent it = new android.content.Intent(this, MainActivity.class);
                    it.putExtra("open_plan", true);
                    it.addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                    startActivity(it);
                } catch (Throwable ignored) {}
            } else if ("AMAP".equals(head)) {
                // 借鉴 esp32_Navigation AmapShare/RoutePlanActivity：反推高德 App 导航并开启同步镜像
                double dLat = NavStore.candDestLatGcj != 0 ? NavStore.candDestLatGcj : lastDestLatGcj;
                double dLon = NavStore.candDestLonGcj != 0 ? NavStore.candDestLonGcj : lastDestLonGcj;
                String dn = (dLat != 0 && NavStore.candDestName.length() > 0) ? NavStore.candDestName : lastDestName;
                if (dn.length() == 0) dn = "目的地";
                String uri;
                if (dLat != 0 && dLon != 0) {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&poiname="
                            + encodeUrl(dn) + "&lat=" + dLat + "&lon=" + dLon + "&dev=0&style=2";
                } else {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&keyword="
                            + encodeUrl(dn) + "&style=2";
                }
                try {
                    android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                            android.net.Uri.parse(uri));
                    it.setPackage("com.autonavi.minimap");
                    it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(it);
                    NavStore.mirrorAmapEnabled = true;
                    getSharedPreferences("navbridge", MODE_PRIVATE).edit().putBoolean("mirror_amap", true).apply();
                    pushBoardStatus("已拉起高德地图，同步已开启");
                } catch (Throwable e) {
                    pushBoardStatus("未安装高德地图或拉起失败");
                }
            } else if ("HELLO".equals(head)) {
                if (NavStore.candidates != null && !NavStore.candidates.isEmpty()) {
                    pushCandidatesToBoard();
                    pushBoardStatus("目的地：" + (NavStore.candDestName.length() > 0 ? NavStore.candDestName : "已选目的地"));
                } else {
                    pushBoardStatus("手机已连接：点上方分类搜周边，或在手机APP搜目的地");
                }
            } else if ("SEL".equals(head) && parts.length >= 2) {
                try {
                    int i = Integer.parseInt(parts[1].trim());
                    if (i >= 0 && i < NavStore.candidates.size()) {
                        NavStore.selectedCandIdx = i;
                        pushCandidatesToBoard();
                        pushBoardStatus("已选中第 " + (i + 1) + " 条路线，点右下角开始导航");
                    }
                } catch (Exception ignored) {}
            } else if ("MODE".equals(head) && parts.length >= 2) {
                int mc = 0;
                try { mc = Integer.parseInt(parts[1].trim()); } catch (Exception ignored) {}
                if (mc < 0 || mc > 2) mc = 0;
                panelModeCode = mc;
                String cn = mc == 1 ? "骑行" : (mc == 2 ? "步行" : "驾车");
                if (lastDestLonGcj != 0 && lastDestLatGcj != 0) {
                    pushBoardStatus("已切到" + cn + "，重算到「" + lastDestName + "」…");
                    computeAndPushForDest(lastDestLonGcj, lastDestLatGcj, lastDestName);
                } else {
                    pushBoardStatus("已切换" + cn + "模式，请选择目的地");
                    if (lastPoiKeyword.length() > 0) execPanelCmdNow("POI|" + lastPoiKeyword);
                }
            } else if ("START".equals(head) && parts.length >= 2) {
                int idx = 0;
                try { idx = Integer.parseInt(parts[1].trim()); } catch (Exception ignored) {}
                if (parts.length >= 3) {
                    try { panelModeCode = Integer.parseInt(parts[2].trim()); } catch (Exception ignored) {}
                }
                if (idx < 0 || idx >= NavStore.candidates.size()) idx = NavStore.selectedCandIdx;
                if (idx < 0 || idx >= NavStore.candidates.size()) {
                    pushBoardStatus("当前无候选路线，请先选择目的地");
                    return;
                }
                AmapNav.RoutePlan rp = NavStore.candidates.get(idx);
                NavStore.selectedCandIdx = idx;
                startCandidateTrackerNav(rp);
                String dn = NavStore.candDestName.length() > 0 ? NavStore.candDestName : lastDestName;
                pushBoardStatus("已开始导航到「" + (dn.length() > 0 ? dn : "目的地") + "」");
            }
        } catch (Throwable t) {
            pushBoardStatus("处理异常：" + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
        }
    }

    /** 将选中的候选路线注入现有 Tracker 推送循环（支持转向/3D路线/周边3D地图，纯蓝牙也能推） */
    public void startCandidateTrackerNav(final AmapNav.RoutePlan rp) {
        if (rp == null) return;
        // 副屏点“出发”或 APP 发起路线跟踪时，必须退出“高德App同步(镜像)”与巡航/导航回调，否则镜像分支会抢占推送通道
        if (NavStore.mirrorAmapEnabled) {
            NavStore.mirrorAmapEnabled = false;
            try {
                getSharedPreferences("navbridge", MODE_PRIVATE).edit().putBoolean("mirror_amap", false).apply();
            } catch (Throwable ignored) {}
        }
        NavStore.cruiseActive = false;
        NavStore.sdkNavActive = false;
        ensureLoopsRunning();
        currentTracker = new AmapNav.Tracker(rp);
        NavStore.navSessionActive = true;
        NavStore.lastPanelCmdMsg = "已开始导航到「" + rp.name + "」（" + rp.mode + " · 全程 "
                + String.format(java.util.Locale.US, "%.1f", rp.totalM / 1000.0) + "km）";
        NavStore.navSummary = NavStore.lastPanelCmdMsg;
    }

    private void tickExtras(long now) {
        // 1) 来电横幅双通道下发（节流，绝不阻塞 10Hz push 线程）
        final String cbNow = NavStore.callBanner != null ? NavStore.callBanner : "";
        boolean changed = !cbNow.equals(lastCallPushed);
        if (cbNow.length() > 0 && (changed || now - lastCallPushMs > 8000L) && netExec != null) {
            lastCallPushed = cbNow;
            lastCallPushMs = now;
            final byte[] raw = cbNow.getBytes(StandardCharsets.UTF_8);
            netExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        if (bleClient != null && bleClient.isReady()) {
                            bleClient.sendTyped((byte) 0x22, raw, true);
                        }
                    } catch (Throwable ignored) {}
                    httpGetBoardNow("/call?text=" + encodeUrl(cbNow));
                }
            });
        } else if (cbNow.length() == 0 && lastCallPushed.length() > 0 && netExec != null) {
            lastCallPushed = "";
            netExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        if (bleClient != null && bleClient.isReady()) {
                            bleClient.sendTyped((byte) 0x22, new byte[0], false);
                        }
                    } catch (Throwable ignored) {}
                    httpGetBoardNow("/call?clear=1");
                }
            });
        }

        // 2) 轨迹自动记录空闲收尾：连续 3 分钟低速/静止则结束上一段（下次移动 RideRecorder 自动再开）
        if (NavStore.speedKmh > 4f) lastFastMoveMs = now;
        if (now - lastExtrasSlowMs > 15000L) {
            lastExtrasSlowMs = now;
            if (lastFastMoveMs > 0 && now - lastFastMoveMs > 180000L && RideRecorder.isEnabled()) {
                netExec.submit(new Runnable() {
                    @Override public void run() { try { RideRecorder.stopRide(); } catch (Throwable ignored) {} }
                });
            }
        }

        // 3) 纯 WiFi 通道兜底：4 秒拉一次副屏 /routeopts 的 req_seq（BLE 0x20 为主通道，这里做备用）
        if (!routePollBusy && (now % 4000L) < 1100L) {
            routePollBusy = true;
            netExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        String body = httpGetBoardBodyNow("/routeopts");
                        if (body != null && body.contains("\"req_seq\"")) {
                            JSONObject o = new JSONObject(body);
                            long seq = o.optLong("req_seq", 0L);
                            String rq = o.optString("req", "");
                            if (seq > 0 && seq != lastPoiReqSeqSeen) {
                                lastPoiReqSeqSeen = seq;
                                // 若同一条指令刚通过 BLE 0x20 或本地按钮执行过（30s 窗口内），跳过 WiFi 兜底重放，防 START 重开
                                boolean dupRecent = rq.equals(lastExecutedPanelCmd)
                                        && (now - lastExecutedPanelCmdMs < 30000L);
                                if (rq.length() > 0 && !dupRecent) handlePanelCommandInternal(rq);
                            }
                        }
                    } catch (Throwable ignored) {} finally { routePollBusy = false; }
                }
            });
        }
    }

    private static String encodeUrl(String s) {
        try { return java.net.URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return ""; }
    }

    private String httpGetBoardBodyNow(String pathAndQuery) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + pathAndQuery).openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("GET");
            c.setConnectTimeout(1800);
            c.setReadTimeout(2200);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] b = new byte[2048];
            int r;
            while ((r = in.read(b)) != -1) { bos.write(b, 0, r); if (bos.size() > 65536) break; }
            in.close();
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public void kickBleScan() {
        transport = "ble";
        NavStore.transport = "ble";
        try { startFg("后台服务运行中"); } catch (Throwable ignored) {}
        ensureBleClient();
        if (bleClient != null) bleClient.forceRescan();
    }

    private void ensureBleClient() {
        if (bleClient == null) {
            try { bleClient = new BleClient(this); } catch (Throwable t) {
                NavStore.bleStatus = "蓝牙初始化失败: " + t.getMessage();
            }
        }
    }

    private void applyBoardAddr(String raw) {
        String h = raw == null ? "" : raw.trim().replace("http://", "").replace("https://", "");
        int slash = h.indexOf('/');
        if (slash >= 0) h = h.substring(0, slash);
        int port = 8080;
        int colon = h.indexOf(':');
        if (colon >= 0) {
            try { port = Integer.parseInt(h.substring(colon + 1).trim()); } catch (Exception ignored) {}
            h = h.substring(0, colon);
        }
        if (h.length() == 0) h = "192.168.88.181";
        boardIp = h;
        boardPort = port;
        sBoardPortStatic = port;
        // v3.32：自动发现/连接到的最新板子 IP 同步写回配置，供 MainActivity 收音机/徽章/远程按钮使用
        getSharedPreferences("navbridge", MODE_PRIVATE).edit().putString("board_ip", boardIp).apply();
    }

    public static String liveBoardIp(Context ctx) {
        BridgeService s = activeInstance;
        if (s != null && s.boardIp != null && s.boardIp.trim().length() > 0) return s.boardIp.trim();
        if (ctx != null) {
            String p = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE).getString("board_ip", "");
            if (p != null && p.trim().length() > 0) return p.trim();
        }
        return "192.168.88.181";
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        try {
            if (intent != null && intent.getStringExtra(EXTRA_IP) != null) {
                applyBoardAddr(intent.getStringExtra(EXTRA_IP));
                getSharedPreferences("navbridge", MODE_PRIVATE).edit().putString("board_ip", boardIp).apply();
            }
            if (intent != null && intent.getStringExtra(EXTRA_TRANSPORT) != null) {
                transport = intent.getStringExtra(EXTRA_TRANSPORT);
            }
            NavStore.transport = transport;
            getSharedPreferences("navbridge", MODE_PRIVATE).edit().putString("transport", transport).apply();

            if (ACTION_AI_ALERT_DONE.equals(action)) {
                markAiAlertHandledStatic(this);
                return START_NOT_STICKY;
            }
            if (ACTION_AI_PICK.equals(action)) {
                sendAiPickStatic(this, intent.getIntExtra("idx", -1), intent.getStringExtra("optsig"), intent.getStringExtra("label"));
                return START_NOT_STICKY;
            }
            if (ACTION_SCAN_BT.equals(action)) {
                kickBleScan();
                return START_STICKY;
            }
            if (ACTION_DISCONNECT_BT.equals(action)) {
                if (bleClient != null) bleClient.disconnectNow();
                return START_STICKY;
            }
            if (ACTION_SET_TRANSPORT.equals(action) || ACTION_WAKE_ONLY.equals(action)) {
                ensureLoopsRunning();
                return START_STICKY;
            }
            if (ACTION_STOP_SESSION.equals(action)) {
                stopSessionAndExit();
                return START_NOT_STICKY;
            }
            if (ACTION_REFRESH_WEATHER.equals(action)) {
                ensureLoopsRunning();
                WeatherBridge.requestRefresh(this, true);
                return START_STICKY;
            }
            if (ACTION_OPEN_WEATHER.equals(action)) {
                ensureLoopsRunning();
                openWeatherPageOnBoard(true);
                return START_STICKY;
            }
            if (ACTION_CLOSE_WEATHER.equals(action)) {
                openWeatherPageOnBoard(false);
                return START_STICKY;
            }
            if (ACTION_PUSH_MAP_NOW.equals(action) || ACTION_DEMO_MAP.equals(action)) {
                final boolean demo = ACTION_DEMO_MAP.equals(action);
                ensureLoopsRunning();
                netExec.submit(new Runnable() {
                    @Override public void run() { pushColorMapPreview(demo); }
                });
                return START_STICKY;
            }

            if (ACTION_PUSH_CFG.equals(action)) {
                // 显式分支：绝不能落入默认开启导航会话分支
                ensureLoopsRunning();
                netExec.submit(new Runnable() {
                    @Override public void run() { pushBoardCfgNow(); }
                });
                return START_STICKY;
            }

            // 默认与 ACTION_BEGIN_SESSION：手机发起导航会话，第一优先级唤醒副屏导航页（可反复发起）
            ensureLoopsRunning();
            NavStore.navSessionActive = true;
            wakePanelNavStatic(this);
        } catch (Throwable t) {
            NavStore.lastPushMsg = "服务异常: " + t.getClass().getSimpleName() + " " + t.getMessage();
        }
        return START_STICKY;
    }

    private void stopSessionAndExit() {
        // 只结束导航会话：保留前台服务、音乐/天气/AI推送循环、蓝牙连接与自动重连（此前整服被杀导致音乐不能唤醒、BLE掉线）
        try {
            byte[] stopSnap = BleProtocol.packSnapshot("straight", 0, 0, 0, 0, false, 0f, 2.2f, "", true);
            if (bleClient != null && bleClient.isReady()) bleClient.sendSnapshot(stopSnap);
        } catch (Throwable ignored) {}
        try { postWifiStop(); } catch (Throwable ignored) {}
        NavStore.navSessionActive = false;
        clearNavGuideNotif();
        NavStore.lastPushMsg = "导航已结束（副屏回横屏桌面；音乐与蓝牙后台继续运行）";
        currentTracker = null;
        smoothValid = false;
        try { NavStore.cruiseActive = false; NavStore.sdkNavActive = false; RideRecorder.stopRide(); } catch (Throwable ignored) {}
        ensureBleClient();
        if (bleClient != null && !"wifi".equals(transport)) {
            try { bleClient.startAutoConnect(); } catch (Throwable ignored) {}
        }
        ensureLoopsRunning();
    }

    // ================= AI 任务提醒反推到手机 APP（待确认高优通知 + 完成通知 + APP 首页提醒卡） =================
    public static volatile int aiAlertState = 0;
    public static volatile int aiAlertPct = 0;
    public static volatile String aiAlertName = "";
    public static volatile String aiAlertModel = "";
    public static volatile long aiAlertCardSeq = 0L;
    public static volatile String aiAlertDetail = "";
    public static volatile String aiAlertOpts = "";
    public static volatile String aiAlertOptSig = "";
    public static volatile String aiAlertPickPmsg = "";
    public static volatile long aiAlertPickSeq = 0L;
    public static volatile long aiAlertSeq = 0L;
    private static ScheduledExecutorService sAiAlertExec = null;
    private static final Object sAiLock = new Object();
    private static Context sAiAppCtx = null;
    private static long aiAlertLastSeq = -1L;
    private static long aiAlertLastNotifMs = 0L;
    private static String aiAlertLastNotifKey = "";
    private static int aiAlertLastState = -1;
    private static int aiAlertFailCount = 0;
    private static boolean aiAlertOfflineNotified = false;
    private static String aiAlertLastWorkNotifTask = "";
    private static long aiAlertLastWorkNotifMs = 0L;
    // v2 渠道：强制重建系统通知渠道，绕开 vivo 对旧渠道的静默/折叠缓存，保证 AI 确认/完成第一时间弹横幅
    private static final String AI_ALERT_CH = "ai_task_alert_ch_v2";
    private static final String AI_PROG_CH = "ai_task_progress_ch_v2";

    private void startAiAlertLoop() { startAiAlertLoopStatic(this); }

    /** Process-wide AI poller: survives BridgeService instance destroy / stopSelf; started by both Service & Activity. */
    public static void startAiAlertLoopStatic(Context ctx) {
        if (ctx == null) return;
        synchronized (sAiLock) {
            sAiAppCtx = ctx.getApplicationContext();
            if (sAiAlertExec != null && !sAiAlertExec.isShutdown()) return;
            sAiAlertExec = Executors.newSingleThreadScheduledExecutor();
            sAiAlertExec.scheduleWithFixedDelay(new Runnable() {
                @Override public void run() {
                    try { aiPollTick(); } catch (Throwable ignored) {}
                }
            }, 0, 1, TimeUnit.SECONDS);
        }
    }

    // ===== v3.37 省电：AI 状态事件驱动轮询（替代 2 秒常驻轮询，一天少 ~43000 次 HTTP） =====
    // 后台空闲（BLE 在线、无待确认任务、APP 不在前台）不主动轮询：副屏 AI 待确认/完成时用 BLE 0x27 事件唤醒（requestAiPollNow），
    // 仅在收到事件/重连/前台/待确认未决时才拉 /aistate；并留 5 分钟（BLE 在线）或 30 秒（无 BLE）兜底自愈。
    private static volatile long aiLastPollMs = 0L;
    private static volatile boolean aiPollNow = false;
    private static volatile long aiPendingSinceMs = 0L;

    /** 立即触发一次 /aistate 拉取（板端 BLE 0x27 事件 / APP 回前台 / BLE 重连 / 点选确认后回执同步）。 */
    public static void requestAiPollNow() {
        aiPollNow = true;
        ScheduledExecutorService ex = sAiAlertExec;
        if (ex != null && !ex.isShutdown()) {
            try {
                ex.execute(new Runnable() { @Override public void run() {
                    try { aiPollTick(); } catch (Throwable ignored) {}
                }});
            } catch (Throwable ignored) {}
        }
    }

    private static boolean aiPollDue(long now) {
        if (aiPollNow) return true;
        if (NavStore.appInForeground) return now - aiLastPollMs >= 2000L;
        if (aiAlertState == 1) {
            // 待确认未决：已点选等电脑端回执 10 秒一次；刚出现 2 分钟内 3 秒实时跟进；久悬未决降为 15 秒（仍会 20 秒重提醒）
            long age = aiPendingSinceMs > 0 ? (now - aiPendingSinceMs) : 0L;
            long iv = isAiPickedLocally() ? 10000L : (age < 120000L ? 3000L : 15000L);
            return now - aiLastPollMs >= iv;
        }
        boolean bleAlive = NavStore.bleConnected && NavStore.bleLastHbTs > 0 && (now - NavStore.bleLastHbTs) < 16000L;
        if (bleAlive) return now - aiLastPollMs >= 300000L; // BLE 在线：事件驱动，仅 5 分钟兜底
        return now - aiLastPollMs >= 30000L; // 无 BLE：30 秒兜底（WiFi 通道）
    }

    private static void aiPollTick() {
        long now = System.currentTimeMillis();
        if (!aiPollDue(now)) return;
        aiPollNow = false;
        aiLastPollMs = now;
        pollAiTaskAlertStatic();
    }

    /** 副屏 BLE 0x27 事件（AI 待确认/完成）：唤醒手机立即拉一次 /aistate 并弹重要通知。 */
    public static void onBoardAiAlertStatic(int st, long seq, int pct) {
        NavStore.aiAlertDiag = nowHms() + " 副屏BLE事件 st=" + st + " seq=" + seq + " pct=" + pct;
        requestAiPollNow();
    }

    /** BLE 重连/就绪：补拉一次 AI 状态（防断线期间漏掉事件），并刷新省电模式。 */
    public static void onBleReadyStatic() {
        requestAiPollNow();
        try { refreshPowerModeStatic(); } catch (Throwable ignored) {}
    }

    /** 高活动（前台/导航/镜像/待确认）→ 10Hz 外推、GPS、HIGH 连接参数、1s 心跳；否则全部降档省电。 */
    public static boolean isHighActivityStatic() {
        return NavStore.appInForeground || NavStore.navSessionActive || NavStore.mirrorAmapEnabled
                || NavStore.cruiseActive || NavStore.sdkNavActive || aiAlertState == 1;
    }

    public static void refreshPowerModeStatic() {
        if (activeInstance == null) return;
        try {
            // 统一切到主线程执行：定位监听/后台策略调用需主 Looper，且天然串行避免并发抖动
            new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() {
                    BridgeService s = activeInstance;
                    if (s != null) { try { s.updatePowerMode(); } catch (Throwable ignored) {} }
                }
            });
        } catch (Throwable ignored) {}
    }

    private static String nowHms() {
        return new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
    }

    private static String notifStatusText(Context ctx) {
        try {
            android.app.NotificationManager nmgr = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nmgr == null) return "服务异常";
            boolean en = true;
            if (Build.VERSION.SDK_INT >= 24) en = nmgr.areNotificationsEnabled();
            String perm = (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ? "权限未授予" : "权限OK";
            String chInfo = "";
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = nmgr.getNotificationChannel(AI_ALERT_CH);
                if (ch != null && ch.getImportance() <= NotificationManager.IMPORTANCE_LOW) chInfo = "渠道静默";
            }
            if (!en) return "系统通知已关闭";
            if ("权限未授予".equals(perm)) return perm;
            if (chInfo.length() > 0) return chInfo;
            return "通知可用";
        } catch (Throwable t) {
            return "通知状态异常";
        }
    }

    private static void pollAiTaskAlertStatic() {
        HttpURLConnection c = null;
        Context app = sAiAppCtx;
        if (app == null) return;
        String bip = "192.168.88.181";
        try {
            if (activeInstance != null && activeInstance.boardIp != null) bip = activeInstance.boardIp;
            bip = app.getSharedPreferences("navbridge", Context.MODE_PRIVATE).getString("board_ip", bip);
            if (bip != null) {
                bip = bip.replace("http://", "").replace("https://", "").trim();
                int sl = bip.indexOf('/');
                if (sl > 0) bip = bip.substring(0, sl);
                int col = bip.indexOf(':');
                if (col > 0) bip = bip.substring(0, col);
                if (bip.length() == 0) bip = "192.168.88.181";
            }
        } catch (Throwable ignored) {}
        try {
            URL u = new URL("http://" + bip + ":8080/aistate");
            c = (HttpURLConnection) u.openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(2200);
            c.setReadTimeout(2600);
            c.setUseCaches(false);
            int rc = c.getResponseCode();
            if (rc != 200) {
                noteAiPollFailureStatic(app, "拉取HTTP " + rc + " (" + bip + ")");
                return;
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            InputStream is = c.getInputStream();
            byte[] buf = new byte[512];
            int r;
            while (is != null && (r = is.read(buf)) > 0 && bos.size() < 8192) bos.write(buf, 0, r);
            aiAlertFailCount = 0;
            aiAlertOfflineNotified = false;
            try { BoardFloatOverlay.onBoardReachability(app, true); } catch (Throwable ignored) {}
            JSONObject j = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            long seq = j.optLong("seq", 0L);
            int st = j.optInt("state", 0);
            int pct = j.optInt("pct", 0);
            String nm = j.optString("name", "");
            String md = j.optString("model", "");
            String dt = j.optString("detail", "");
            aiAlertState = st; aiAlertPct = pct; aiAlertName = nm; aiAlertModel = md;
            aiAlertDetail = (dt != null) ? dt : "";
            aiAlertOpts = j.optString("opts", "");
            aiAlertOptSig = j.optString("optsig", "");
            String pm0 = j.optString("pmsg", "");
            aiAlertPickPmsg = (pm0 != null) ? pm0 : "";
            aiAlertPickSeq = j.optLong("pick_seq", 0L);
            aiAlertSeq = seq;
            // v3.40 同网段拉取时顺带拿远程通道话题（BLE 没连上时的兜底配置途径）
            String mqtop = j.optString("mqtop", "");
            if (mqtop.length() > 0 && !mqtop.equals(NavStore.aiMqttTopic)) {
                NavStore.aiMqttTopic = mqtop;
                startMqttMirrorStatic();
            }

            int prevSt = aiAlertLastState;
            boolean first = (aiAlertLastSeq < 0L);
            boolean seqNew = (aiAlertLastSeq != seq);
            boolean stateJump = (aiAlertLastState != st);
            aiAlertLastSeq = seq;
            aiAlertLastState = st;
            if (prevSt != st) { try { refreshPowerModeStatic(); } catch (Throwable ignored) {} }
            android.content.SharedPreferences sp = app.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
            long nowMs = System.currentTimeMillis();
            if (st == 1) { if (prevSt != 1 || aiPendingSinceMs == 0L) aiPendingSinceMs = nowMs; }
            else aiPendingSinceMs = 0L;

            // v3.34 用户点过选项后：同一任务(seq + optsig 未变)在电脑端处理完前，绝不重弹通知/悬浮窗/卡片
            // v3.37 增强：点选时若进程被系统回收（aiAlertSeq=0 来不及记录 seq），用 ai_picked_pending + optsig 兜底，首次拉取自动认领 seq
            long pickedSeq = sp.getLong("ai_picked_seq", -1L);
            String pickedSig = sp.getString("ai_picked_optsig", "");
            boolean pickedPending = sp.getBoolean("ai_picked_pending", false);
            boolean sigMatch = pickedSig != null && pickedSig.length() > 0 && pickedSig.equals(aiAlertOptSig);
            boolean sameTaskPicked = false;
            if (st == 1) {
                if ((pickedPending || (pickedSeq > 0L && pickedSeq == seq)) && sigMatch) {
                    sameTaskPicked = true;
                    if (pickedPending || pickedSeq != seq) {
                        sp.edit().putLong("ai_picked_seq", seq).putBoolean("ai_picked_pending", false).apply();
                    }
                } else if (pickedPending || pickedSeq > 0L) {
                    // 非同一任务或选项签名已变（新的确认/提问来了）：清掉旧标记，恢复正常提醒
                    sp.edit().remove("ai_picked_seq").remove("ai_picked_optsig").remove("ai_picked_pending").apply();
                }
            } else if (pickedSeq > 0L || pickedPending) {
                sp.edit().remove("ai_picked_seq").remove("ai_picked_optsig").remove("ai_picked_pending").apply();
            }
            if (sameTaskPicked && st == 1) {
                try {
                    android.app.NotificationManager nmp = (android.app.NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nmp != null) nmp.cancel(4101);
                } catch (Throwable ignored) {}
                NavStore.aiAlertDiag = nowHms() + " 本条选项已提交，窗口已关闭（等待电脑端处理回执）";
                return;
            }

            // 电脑端确认后副屏已回到进行中(2)/空闲(0)：立刻撤掉常驻「待确认」通知并重置重提醒节流
            if (prevSt == 1 && (st == 2 || st == 0)) {
                try {
                    android.app.NotificationManager nmc = (android.app.NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nmc != null) nmc.cancel(4101);
                } catch (Throwable ignored) {}
                aiAlertLastNotifKey = "";
                aiAlertLastNotifMs = 0L;
                aiAlertCardSeq = System.currentTimeMillis();
            }

            if (st != 1 && st != 3) {
                boolean notified = false;
                if (st == 2) {
                    boolean pushWorking = sp.getBoolean("ai_push_working", false);
                    String taskKey = nm != null ? nm : "";
                    if (pushWorking && (!taskKey.equals(aiAlertLastWorkNotifTask)) && (nowMs - aiAlertLastWorkNotifMs > 45000L)) {
                        aiAlertLastWorkNotifTask = taskKey;
                        aiAlertLastWorkNotifMs = nowMs;
                        String res = postAiCustomNotificationStatic(app, 4104, AI_PROG_CH, "AI 任务进度提醒", false,
                                "AI 开始处理任务", (nm != null && nm.length() > 0 ? nm : "任务进行中") + "（模型：" + md + "）", 0xFF3B82F6);
                        notified = true;
                        NavStore.aiAlertDiag = nowHms() + " 工作中提醒:" + res;
                    }
                } else if (st == 0) {
                    aiAlertLastWorkNotifTask = "";
                    boolean pushIdle = sp.getBoolean("ai_push_idle", false);
                    if (pushIdle && !first && prevSt == 2) {
                        String res = postAiCustomNotificationStatic(app, 4105, AI_PROG_CH, "AI 任务进度提醒", false,
                                "无进行中的 AI 任务", (nm != null && nm.length() > 0 && !nm.equals("暂无进行中的任务") ? nm : "AI 已空闲，当前未检测到运行中的任务"), 0xFF6B7280);
                        notified = true;
                        NavStore.aiAlertDiag = nowHms() + " 空闲提醒:" + res;
                    }
                }
                if (!notified) {
                    NavStore.aiAlertDiag = nowHms() + " 拉取OK st=" + st + " · " + notifStatusText(app);
                }
                return;
            }
            if (first || seqNew || stateJump) aiAlertCardSeq = System.currentTimeMillis();

            String key = st + "|" + nm + "|" + md + "|" + aiAlertOptSig;
            boolean want = false;
            if (first && st == 1) want = true;
            else if (stateJump) want = true;
            else if (!key.equals(aiAlertLastNotifKey)) want = true;
            // 待确认态持续未处理时每 20s 再提醒一次，避免系统折叠/静默导致漏掉
            else if (st == 1 && (nowMs - aiAlertLastNotifMs > 20000L)) want = true;
            if (want && (nowMs - aiAlertLastNotifMs > 3500L)) {
                aiAlertLastNotifKey = key;
                aiAlertLastNotifMs = nowMs;
                String res = postAiTaskNotificationStatic(app, st, pct, nm, md);
                try { BoardFloatOverlay.showAiAuto(app, st, nm, md, aiAlertOpts); } catch (Throwable ignored) {}
                NavStore.aiAlertDiag = nowHms() + " 触发提醒:" + res + " · st=" + st;
                if (!"已发出".equals(res)) {
                    // 系统通知被挡时兜底拉起 APP，让页内醒目 AI 提醒卡第一时间可见
                    try {
                        Intent fu = new Intent(app, MainActivity.class);
                        fu.putExtra("open_ai_alert", true);
                        fu.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                        app.startActivity(fu);
                    } catch (Throwable ignored) {}
                }
            } else {
                NavStore.aiAlertDiag = nowHms() + " 拉取OK st=" + st + " · " + notifStatusText(app);
            }
        } catch (Throwable t) {
            noteAiPollFailureStatic(app, "拉取失败:" + t.getMessage());
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** v3.34 点选选项后立即收掉手机端窗口/通知/悬浮卡（只清本地提醒，不动板端 state，电脑照常收到 pick_seq） */
    private static void dismissAiAlertPromptsLocal(Context app, String pickedSig) {
        try {
            android.app.NotificationManager nm = (android.app.NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(4101);
        } catch (Throwable ignored) {}
        try { BoardFloatOverlay.dismissSmooth(); } catch (Throwable ignored) {}
        try {
            app.getSharedPreferences("navbridge", Context.MODE_PRIVATE).edit()
                    .putLong("ai_picked_seq", aiAlertSeq)
                    .putString("ai_picked_optsig", pickedSig != null ? pickedSig : "")
                    .putBoolean("ai_picked_pending", true)
                    .apply();
        } catch (Throwable ignored) {}
        aiAlertLastNotifKey = "";
    }

    public static boolean isAiPickedLocally() {
        try {
            Context app = sAiAppCtx;
            if (app == null) return false;
            android.content.SharedPreferences sp = app.getSharedPreferences("navbridge", Context.MODE_PRIVATE);
            long ps = sp.getLong("ai_picked_seq", -1L);
            String psig = sp.getString("ai_picked_optsig", "");
            boolean pending = sp.getBoolean("ai_picked_pending", false);
            return aiAlertState == 1 && psig != null && psig.length() > 0 && psig.equals(aiAlertOptSig)
                    && (pending || (ps > 0L && ps == aiAlertSeq));
        } catch (Throwable t) { return false; }
    }

    // ===== v3.40 AI 对话镜像：BLE 近场入口 + MQTT 远程通道（不同 WiFi 也能收）=====
    /** BLE 0x29 对话重组完成：追加到滚动记录并驱动 UI 刷新 */
    public static void onBoardChatStatic(String role, String text) {
        if (role == null || text == null || text.length() == 0) return;
        synchronized (NavStore.aiChatLog) {
            NavStore.aiChatLog.add(new String[]{role, text, nowHms()});
            while (NavStore.aiChatLog.size() > 80) NavStore.aiChatLog.remove(0);
        }
        NavStore.aiChatSeq++;
    }

    /** BLE 0x2A / MQTT emo：AI 表情 */
    public static void onBoardEmotionStatic(String e) {
        if (e != null && e.length() > 0) NavStore.aiEmotion = e;
    }

    /** BLE 0x2B：副屏下发 MQTT 话题（含配对令牌），收到即启动远程通道 */
    public static void onBoardMqttCfgStatic(String json) {
        try {
            JSONObject j = new JSONObject(json);
            String q = j.optString("q", "");
            if (q.length() > 0 && !q.equals(NavStore.aiMqttTopic)) {
                NavStore.aiMqttTopic = q;
                NavStore.aiMqttDiag = nowHms() + " 已获取远程通道话题（BLE）";
                startMqttMirrorStatic();
            }
        } catch (Throwable ignored) {}
    }

    private static org.eclipse.paho.client.mqttv3.MqttClient sMqttCli;
    private static final Object sMqttLock = new Object();
    private static String sMqttCliTopic = "";

    /** 启动/重连 MQTT 远程通道：订阅 <topic>/up 接收对话与 AI 状态，发布 <topic>/down 回传点选 */
    public static void startMqttMirrorStatic() {
        final String topic = NavStore.aiMqttTopic;
        if (topic == null || topic.length() == 0) return;
        new Thread(new Runnable() {
            @Override public void run() {
                synchronized (sMqttLock) {
                    if (sMqttCli != null && sMqttCliTopic.equals(topic)) {
                        try { if (!sMqttCli.isConnected()) sMqttCli.reconnect(); } catch (Throwable ignored) {}
                        return;
                    }
                    try {
                        try { if (sMqttCli != null) sMqttCli.close(true); } catch (Throwable ignored) {}
                        sMqttCli = null;
                        String cid = topic + "-phone";
                        org.eclipse.paho.client.mqttv3.MqttClient cli =
                                new org.eclipse.paho.client.mqttv3.MqttClient("tcp://broker.emqx.io:1883", cid,
                                        new org.eclipse.paho.client.mqttv3.persist.MemoryPersistence());
                        org.eclipse.paho.client.mqttv3.MqttConnectOptions op = new org.eclipse.paho.client.mqttv3.MqttConnectOptions();
                        op.setKeepAliveInterval(30);
                        op.setCleanSession(true);
                        op.setConnectionTimeout(10);
                        op.setAutomaticReconnect(true);
                        cli.setCallback(new org.eclipse.paho.client.mqttv3.MqttCallbackExtended() {
                            @Override public void connectComplete(boolean reconnect, String serverURI) {
                                try {
                                    sMqttCli.subscribe(NavStore.aiMqttTopic + "/up", 1);
                                    NavStore.aiMqttDiag = nowHms() + " 远程通道已连接";
                                } catch (Throwable ignored) {}
                            }
                            @Override public void connectionLost(Throwable cause) {
                                NavStore.aiMqttDiag = nowHms() + " 远程通道断开，自动重连中";
                            }
                            @Override public void messageArrived(String t, org.eclipse.paho.client.mqttv3.MqttMessage m) {
                                try { onMirrorJsonStatic(new String(m.getPayload(), java.nio.charset.StandardCharsets.UTF_8)); }
                                catch (Throwable ignored) {}
                            }
                            @Override public void deliveryComplete(org.eclipse.paho.client.mqttv3.IMqttDeliveryToken token) {}
                        });
                        cli.connect(op);
                        sMqttCli = cli;
                        sMqttCliTopic = topic;
                        try {
                            android.content.Context ac = sAppCtxStatic;
                            if (ac != null) ac.getSharedPreferences("navbridge", android.content.Context.MODE_PRIVATE)
                                    .edit().putString("ai_mqtt_topic", topic).apply();
                        } catch (Throwable ignored) {}
                    } catch (Throwable t) {
                        NavStore.aiMqttDiag = nowHms() + " 远程通道连接失败:" + t.getClass().getSimpleName();
                    }
                }
            }
        }, "mqtt-mirror").start();
    }

    /** MQTT 上行 JSON 分发：chat/emo 追加对话记录；aistate 更新 AI 卡片字段 */
    private static void onMirrorJsonStatic(String json) {
        try {
            JSONObject j = new JSONObject(json);
            String t = j.optString("t", "");
            if ("chat".equals(t)) {
                onBoardChatStatic(j.optString("r", "system"), j.optString("x", ""));
            } else if ("emo".equals(t)) {
                onBoardEmotionStatic(j.optString("e", ""));
            } else if ("aistate".equals(t)) {
                aiAlertState = j.optInt("state", 0);
                aiAlertPct = j.optInt("pct", 0);
                aiAlertName = j.optString("name", "");
                aiAlertModel = j.optString("model", "");
                aiAlertDetail = j.optString("detail", "");
                aiAlertOpts = j.optString("opts", "");
                aiAlertOptSig = j.optString("optsig", "");
                aiAlertPickSeq = j.optLong("pick_seq", aiAlertPickSeq);
                aiAlertSeq = j.optLong("seq", aiAlertSeq);
                aiAlertCardSeq = System.currentTimeMillis(); // 驱动 UI 刷新
                NavStore.aiMqttDiag = nowHms() + " 收到AI状态镜像 state=" + aiAlertState;
            }
        } catch (Throwable ignored) {}
    }

    /** 远程点选：HTTP 不通（不在副屏网段）时走 MQTT 下行通道 */
    public static void mqttPickPublishStatic(int idx, String sig) {
        final int fIdx = idx;
        final String fSig = sig != null ? sig : "";
        final String topic = NavStore.aiMqttTopic;
        if (topic == null || topic.length() == 0) return;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    synchronized (sMqttLock) {
                        if (sMqttCli == null || !sMqttCli.isConnected()) return;
                        JSONObject j = new JSONObject();
                        j.put("t", "pick");
                        j.put("idx", fIdx);
                        j.put("sig", fSig);
                        org.eclipse.paho.client.mqttv3.MqttMessage msg =
                                new org.eclipse.paho.client.mqttv3.MqttMessage(j.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        msg.setQos(1);
                        sMqttCli.publish(topic + "/down", msg);
                        NavStore.aiMqttDiag = nowHms() + " 已经MQTT远程提交选项#" + fIdx;
                    }
                } catch (Throwable ignored) {}
            }
        }, "mqtt-pick").start();
    }

    public static void sendAiPickStatic(Context ctx, final int idx, final String sig, final String label) {
        if (ctx == null || idx < 0) return;
        final Context app = ctx.getApplicationContext();
        final String sSig = (sig != null && sig.length() > 0) ? sig : aiAlertOptSig;
        dismissAiAlertPromptsLocal(app, sSig);
        new Thread(new Runnable() {
            @Override public void run() {
                doSendAiPick(app, idx, sSig != null ? sSig : "", label);
            }
        }, "ai-opt-pick-send").start();
    }

    private static void doSendAiPick(Context app, int idx, String sig, String label) {
        HttpURLConnection cc = null;
        boolean httpOk = false;
        try {
            String bip = "192.168.88.181";
            if (app != null) {
                String raw = app.getSharedPreferences("navbridge", Context.MODE_PRIVATE).getString("board_ip", bip);
                if (raw != null && raw.trim().length() > 0) {
                    bip = raw.replace("http://", "").replace("https://", "").trim();
                    int sl = bip.indexOf('/');
                    if (sl > 0) bip = bip.substring(0, sl);
                    int col = bip.indexOf(':');
                    if (col > 0) bip = bip.substring(0, col);
                }
            }
            String q = "http://" + bip + ":8080/aitask?pick=" + idx
                    + "&optsig=" + java.net.URLEncoder.encode(sig != null ? sig : "", "UTF-8");
            cc = (HttpURLConnection) new URL(q).openConnection(Proxy.NO_PROXY);
            cc.setConnectTimeout(2500);
            cc.setReadTimeout(3000);
            cc.setUseCaches(false);
            cc.getResponseCode();
            httpOk = true;
            NavStore.aiAlertDiag = nowHms() + " 已提交AI选项#" + idx + (label != null && label.length() > 0 ? "(" + label + ")" : "");
        } catch (Throwable t) {
            NavStore.aiAlertDiag = nowHms() + " 选项回传失败:" + t.getMessage();
        } finally {
            if (cc != null) cc.disconnect();
            if (!httpOk) mqttPickPublishStatic(idx, sig); // v3.40 远程兜底
            // 点选后 2~3 秒再拉一次状态，尽快拿到电脑端回执 pmsg / 状态回落（避免空等）
            try { aiLastPollMs = 0L; requestAiPollNow(); } catch (Throwable ignored) {}
        }
    }

    /** 手机端完成本条 AI 提醒处理：清掉确认/完成/进度通知，并持久记录已处理的副屏事件 seq，防止卡片重启复弹。 */
    public static void markAiAlertHandledStatic(Context ctx) {
        if (ctx == null) return;
        try {
            android.app.NotificationManager nmgr = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nmgr != null) { nmgr.cancel(4101); nmgr.cancel(4102); nmgr.cancel(4104); nmgr.cancel(4105); }
        } catch (Throwable ignored) {}
        try {
            ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE).edit()
                    .putLong("ai_alert_dismiss_seq", aiAlertSeq)
                    .putInt("ai_alert_dismiss_st", aiAlertState).apply();
        } catch (Throwable ignored) {}
        NavStore.aiAlertDiag = nowHms() + " 已在手机上完成提醒处理 st=" + aiAlertState;
        // 用户已确认：立刻把副屏 AI 状态推回「进行中(2)」，APP 2s 内轮询同步回原状态
        String bipTmp = "192.168.88.181";
        try {
            String raw = ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE).getString("board_ip", "192.168.88.181");
            if (raw != null && raw.trim().length() > 0) bipTmp = raw.replace("http://", "").replace("https://", "").trim();
        } catch (Throwable ignored) {}
        final String bhost = bipTmp;
        final int pct = (aiAlertPct > 0 && aiAlertPct < 100) ? aiAlertPct : 50;
        final String nm = aiAlertName != null ? aiAlertName : "";
        final String md = aiAlertModel != null ? aiAlertModel : "";
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection cc = null;
                try {
                    String q = "http://" + bhost + ":8080/aitask?state=2&pct=" + pct
                            + "&name=" + java.net.URLEncoder.encode(nm, "UTF-8")
                            + "&model=" + java.net.URLEncoder.encode(md, "UTF-8");
                    cc = (HttpURLConnection) new URL(q).openConnection(Proxy.NO_PROXY);
                    cc.setConnectTimeout(1800);
                    cc.setReadTimeout(1800);
                    cc.setUseCaches(false);
                    cc.getResponseCode();
                    NavStore.aiAlertDiag = nowHms() + " 已确认并同步副屏回到进行中";
                } catch (Throwable ignored) {
                } finally { if (cc != null) cc.disconnect(); }
            }
        }, "ai-confirm-sync").start();
        try { aiLastPollMs = 0L; requestAiPollNow(); } catch (Throwable ignored) {}
    }

    /** 下拉通知左侧大图标：统一使用全彩马里奥桌面图标（圆角方形原图），杜绝状态/通知左侧不是马里奥。 */
    private static android.graphics.Bitmap aiMarioLargeIcon(Context ctx) {
        try {
            return android.graphics.BitmapFactory.decodeResource(ctx.getResources(), R.mipmap.ic_launcher);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String testAiNotificationNow(Context ctx) {
        startAiAlertLoopStatic(ctx);
        String res = postAiTaskNotificationStatic(ctx.getApplicationContext(), 1, 50, "这是一条测试提醒：副屏与手机通知已连通", "WorkBuddy");
        aiAlertState = 1; aiAlertPct = 50; aiAlertName = "这是一条测试提醒"; aiAlertModel = "WorkBuddy";
        aiAlertDetail = "这是一条测试提醒：副屏与手机通知已连通，确认问题与完成结果会完整显示在这里。";
        aiAlertCardSeq = System.currentTimeMillis();
        NavStore.aiAlertDiag = nowHms() + " 手动测试:" + res;
        return res;
    }

    private static void noteAiPollFailureStatic(Context app, String why) {
        if (app == null) return;
        aiAlertFailCount++;
        try { BoardFloatOverlay.onBoardReachability(app, false); } catch (Throwable ignored) {}
        NavStore.aiAlertDiag = nowHms() + " " + why + " (连续失败 " + aiAlertFailCount + ") · " + notifStatusText(app);
        if (aiAlertFailCount >= 8 && !aiAlertOfflineNotified) {
            aiAlertOfflineNotified = true;
            // v3.32 只保留重要 AI 确认/完成通知：副屏失联仅记诊断状态，不弹系统通知打扰
        }
    }

    private static String numberedOpts(String raw) {
        if (raw == null || raw.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        String[] arr = raw.split("\\|");
        for (int k = 0; k < arr.length && k < 6; k++) {
            String lb = arr[k] != null ? arr[k].trim() : "";
            if (lb.length() > 0) sb.append("\n").append(k + 1).append(". ").append(lb);
        }
        return sb.toString();
    }

    private static String postAiTaskNotificationStatic(Context ctx, int st, int pct, String nm, String md) {
        String title = (st == 1) ? "AI 待你确认 · 点击查看并处理" : "AI 任务已完成 · 查看结果";
        String shortNm = (nm != null && nm.length() > 0) ? nm : "当前任务";
        String full = (aiAlertDetail != null && aiAlertDetail.length() > 0) ? aiAlertDetail : shortNm;
        String mds = (md != null && md.length() > 0) ? md : "WorkBuddy";
        int color = (st == 1) ? 0xFFFF8A00 : 0xFF22C55E;
        String optTail = (st == 1 && aiAlertOpts != null && aiAlertOpts.length() > 0)
                ? "\n\n与电脑弹窗一致的选项：" + numberedOpts(aiAlertOpts)
                + "\n· 点下方选项按钮直接替你点击电脑弹窗对应项"
                + (aiAlertPickPmsg != null && aiAlertPickPmsg.length() > 0 ? "\n回执：" + aiAlertPickPmsg : "")
                : (st == 1 ? "\n· 点下方「标记已办」在手机完成提醒处理；电脑权限弹窗需在电脑前确认"
                           : "\n· 可点「标记已办」或进 APP「复制内容」在手机完成处理");
        String big = (st == 1 ? "确认/提问内容：\n" : "任务完成结论：\n") + full
                + "\n\n模型：" + mds + (st == 1 ? "" : (" · 进度 " + pct + "%")) + optTail;

        return postAiCustomNotificationStatic(ctx, st == 1 ? 4101 : 4102, AI_ALERT_CH, "AI 任务确认与完成提醒", true,
                title, shortNm, color, big);
    }

    private static String postAiCustomNotificationStatic(Context ctx, int notifId, String chId, String chName,
                                                          boolean highPriority, String title, String body, int color) {
        return postAiCustomNotificationStatic(ctx, notifId, chId, chName, highPriority, title, body, color, body);
    }

    private static String postAiCustomNotificationStatic(Context ctx, int notifId, String chId, String chName,
                                                          boolean highPriority, String title, String body, int color, String bigBody) {
        try {
            if (ctx == null) return "无上下文";
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return "通知权限未授予";
            android.app.NotificationManager nmgr = (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nmgr == null) return "NotificationManager为空";
            if (Build.VERSION.SDK_INT >= 24 && !nmgr.areNotificationsEnabled()) return "系统通知开关关闭";
            boolean isAiCardNotif = (notifId == 4101 || notifId == 4102);
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(chId, chName,
                        highPriority ? NotificationManager.IMPORTANCE_HIGH : NotificationManager.IMPORTANCE_DEFAULT);
                ch.enableVibration(highPriority);
                if (highPriority) {
                    try { ch.setVibrationPattern(new long[]{0, 260, 180, 360}); } catch (Throwable ignored) {}
                    try { ch.enableLights(true); ch.setLightColor(color); } catch (Throwable ignored) {}
                    try { ch.setBypassDnd(true); } catch (Throwable ignored) {}
                }
                ch.setShowBadge(true);
                ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
                nmgr.createNotificationChannel(ch);
                NotificationChannel got = nmgr.getNotificationChannel(chId);
                if (got != null && got.getImportance() <= NotificationManager.IMPORTANCE_LOW) return "渠道被设为静默(请到通知设置调高)";
            }
            Intent it = new Intent(ctx, MainActivity.class);
            if (isAiCardNotif) it.putExtra("open_ai_alert", true);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(ctx, notifId, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            Notification.Builder nb = (Build.VERSION.SDK_INT >= 26) ? new Notification.Builder(ctx, chId) : new Notification.Builder(ctx);
            nb.setSmallIcon(R.drawable.ic_stat_mario)
              .setLargeIcon(aiMarioLargeIcon(ctx))
              .setContentTitle(title)
              .setContentText(body != null ? body : "")
              .setStyle(new Notification.BigTextStyle().bigText(bigBody))
              .setPriority(highPriority ? Notification.PRIORITY_HIGH : Notification.PRIORITY_DEFAULT)
              .setColor(color)
              .setCategory(Notification.CATEGORY_REMINDER)
              .setAutoCancel(true)
              .setContentIntent(pi);
            if (Build.VERSION.SDK_INT < 26 && highPriority) nb.setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
            if (isAiCardNotif) {
                // AI 确认/完成：最高优先，横幅/锁屏/响铃震动全开，第一时间落到手机
                nb.setVisibility(Notification.VISIBILITY_PUBLIC);
                nb.setCategory(Notification.CATEGORY_ALARM);
                try { nb.setFullScreenIntent(pi, true); } catch (Throwable ignored) {}
                if (notifId == 4101) nb.setOngoing(true);
                Intent openIt = new Intent(ctx, MainActivity.class);
                openIt.putExtra("open_ai_alert", true);
                openIt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent openPi = PendingIntent.getActivity(ctx, notifId + 2000, openIt,
                        PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
                if (notifId == 4101 && aiAlertOpts != null && aiAlertOpts.length() > 0) {
                    String[] arr = aiAlertOpts.split("\\|");
                    int nOpt = Math.min(arr.length, 2);
                    for (int k = 0; k < nOpt; k++) {
                        String lb = arr[k] != null ? arr[k].trim() : "";
                        if (lb.length() == 0) continue;
                        if (lb.length() > 24) lb = lb.substring(0, 24);
                        Intent oi = new Intent(ctx, BridgeService.class);
                        oi.setAction(ACTION_AI_PICK);
                        oi.putExtra("idx", k);
                        oi.putExtra("optsig", aiAlertOptSig != null ? aiAlertOptSig : "");
                        PendingIntent opi = PendingIntent.getService(ctx, notifId + 3000 + k, oi,
                                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
                        nb.addAction(0, lb, opi);
                    }
                    nb.addAction(0, arr.length > 2 ? "进APP选全部" : "在手机上处理", openPi);
                } else {
                    Intent doneIt = new Intent(ctx, BridgeService.class);
                    doneIt.setAction(ACTION_AI_ALERT_DONE);
                    PendingIntent donePi = PendingIntent.getService(ctx, notifId + 1000, doneIt,
                            PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
                    nb.addAction(0, "标记已办", donePi);
                    nb.addAction(0, "在手机上处理", openPi);
                }

            }
            nmgr.notify(notifId, nb.build());
            return "已发出";
        } catch (Throwable t) {
            return "异常:" + t.getMessage();
        }
    }

    private long lastNavGuideMs = 0L;
    private boolean navGuideShowing = false;

    private void startFg(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26 && nm != null) {
                NotificationChannel fgCh = new NotificationChannel(CH_ID, "后台运行（静默保活）", NotificationManager.IMPORTANCE_MIN);
            fgCh.setShowBadge(false);
            nm.createNotificationChannel(fgCh);
            }
            Intent piIntent = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 0, piIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CH_ID) : new Notification.Builder(this);
            Notification n = b.setContentTitle("探路先锋 v" + NavStore.APP_VER)
                    .setContentText(text)
                    .setSmallIcon(R.drawable.ic_stat_mario)
                    .setLargeIcon(aiMarioLargeIcon(this))
                    .setContentIntent(pi)
                    .setOngoing(true)
                    .build();
            if (Build.VERSION.SDK_INT >= 29) {
                try { startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC); return; } catch (Throwable ignored) {}
            }
            try { startForeground(NOTIF_ID, n); } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
    }

    private void startLocationUpdates() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            NavStore.gpsText = "未授予定位权限（无法实时导航推进）";
            return;
        }
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null) return;
            lm.removeUpdates(locListener);
            String[] provs = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
            Location last = null;
            for (String pr : provs) {
                try { lm.requestLocationUpdates(pr, 1000L, 0f, locListener); } catch (Throwable ignored) {}
                try {
                    Location l = lm.getLastKnownLocation(pr);
                    if (l != null && (last == null || l.getTime() > last.getTime())) last = l;
                } catch (Throwable ignored) {}
            }
            if (last != null && System.currentTimeMillis() - last.getTime() <= 3 * 60 * 1000L) locListener.onLocationChanged(last);
        } catch (Throwable t) {
            NavStore.gpsText = "定位启动失败: " + t.getMessage();
        }
    }

    // v3.37 省电：定位只在「导航/巡航/高德镜像/APP 前台」时开启；后台空闲彻底停止 GPS（空闲不再每秒定位）
    private void stopLocationUpdates() {
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(locListener);
        } catch (Throwable ignored) {}
    }

    private boolean needLocation() {
        return NavStore.navSessionActive || NavStore.mirrorAmapEnabled || NavStore.cruiseActive
                || NavStore.sdkNavActive || NavStore.appInForeground;
    }

    private void ensureLoopsRunning() {
        startFg("后台服务运行中");
        NavStore.bridgeRunning = true;
        if ("ble".equals(transport)) {
            ensureBleClient();
            if (bleClient != null) bleClient.startAutoConnect();
        }
        if (pushExec == null || pushExec.isShutdown()) startPushLoop();
        updatePowerMode();
    }

    private int lastPowerKey = -1;

    private int curPowerKey() {
        int k = 0;
        if (NavStore.navSessionActive) k |= 1;
        if (NavStore.mirrorAmapEnabled) k |= 2;
        if (NavStore.cruiseActive) k |= 4;
        if (NavStore.sdkNavActive) k |= 8;
        if (NavStore.appInForeground) k |= 16;
        if (aiAlertState == 1) k |= 32;
        return k;
    }

    /** v3.37 省电总闸：按当前活动等级统一开关 WakeLock / GPS / BLE 连接参数 / 板端心跳档位；幂等。 */
    private void updatePowerMode() {
        boolean nav = NavStore.navSessionActive || NavStore.mirrorAmapEnabled || NavStore.cruiseActive || NavStore.sdkNavActive;
        try {
            if (nav) {
                if (wakeLock == null) {
                    PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (pm != null) wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "navbridge:nav");
                }
                if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(30 * 60 * 1000L);
            } else if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {}
        if (needLocation()) startLocationUpdates(); else stopLocationUpdates();
        try { if (bleClient != null) bleClient.applyConnPriority(); } catch (Throwable ignored) {}
        try {
            if (bleClient != null && bleClient.isReady()) {
                boolean active = NavStore.appInForeground || nav || aiAlertState == 1;
                bleClient.sendTyped(BleProtocol.TYPE_APP_MODE, new byte[]{(byte) (active ? 1 : 0)}, false);
            }
        } catch (Throwable ignored) {}
    }

    private boolean pushFastMode() {
        return NavStore.navSessionActive || NavStore.mirrorAmapEnabled || NavStore.cruiseActive
                || NavStore.sdkNavActive || NavStore.appInForeground;
    }

    private float curMpp() { return smoothMpp; }

    private void updateSmoothMpp() {
        boolean auto = getSharedPreferences("navbridge", MODE_PRIVATE).getBoolean("auto_mpp", true);
        if (!auto) { smoothMpp = smoothMpp * 0.7f + 2.2f * 0.3f; return; }
        float target = (float) Math.min(9.5, Math.max(1.5, 1.55 + NavStore.speedKmh * 0.062));
        smoothMpp = smoothMpp * 0.78f + target * 0.22f;
    }

    private void startPushLoop() {
        if (pushExec != null) pushExec.shutdownNow();
        pushExec = Executors.newSingleThreadScheduledExecutor();
        // v3.37 省电：活跃（导航/镜像/巡航/前台）100ms 10Hz 平滑外推；后台空闲 800ms（CPU 休眠时不产生唤醒）
        final Runnable tick = new Runnable() {
            @Override public void run() {
                try { tickPush(); }
                catch (Throwable t) {
                    NavStore.lastPushMsg = "推送异常: " + t.getClass().getSimpleName() + " " + t.getMessage();
                }
                try {
                    if (pushExec != null && !pushExec.isShutdown()) {
                        pushExec.schedule(this, pushFastMode() ? 100L : 800L, TimeUnit.MILLISECONDS);
                    }
                } catch (Throwable ignored) {}
            }
        };
        pushExec.schedule(tick, 0, TimeUnit.MILLISECONDS);
    }

    private int tickCounter = 0;
    private static volatile JSONArray g_roadsCache = new JSONArray();

    private boolean mirrorStopSent = false;
    private long lastMirrorPollMs = 0L;

    // 高德 App 通知镜像模式：直接在高德 App 里导航，通知栏实时映射到副屏，并同步下发周边真实道路/建筑供3D地图
    private void tickMirrorPush(long now) {
        if (now - lastMirrorPollMs >= 2000L) {
            lastMirrorPollMs = now;
            try { NavNotificationListener.pollAmapNotifPresent(); } catch (Throwable ignored) {}
            try { AmapScreenReader.scanNow(); } catch (Throwable ignored) {}
        }
        // 镜像模式同样维护周边道路与多边形（3D 楼块依赖 kind=3 建筑多边形）
        if (NavStore.hasGps && (tickCounter == 1 || tickCounter % 5 == 0)) {
            final double rLat = NavStore.lat, rLon = NavStore.lon;
            netExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        float m = curMpp();
                        g_roadsCache = MvtMap.getInstance().buildRoadsJson(rLat, rLon, m);
                        g_areasCache = MvtMap.getInstance().buildAreasJson(rLat, rLon, m);
                    } catch (Throwable ignored) {}
                }
            });
        }

        // 三数据源择优合并：无障碍前台读屏（5s 新鲜度内最准、1.5s 刷新）优先补充 → 车机广播（12s）→ 通知监听（常规窗口）
        NavParser.Result nr = NavStore.latestNav;
        String srcTag = "通知监听";
        String localEta = nr != null ? nr.eta : "";
        NavParser.Result sc = NavStore.screenNav;
        if (sc != null && NavStore.screenNavTs > 0 && (now - NavStore.screenNavTs) < 6000L && (sc.turnKnown || sc.distKnown)) {
            nr = sc;
            srcTag = "无障碍读屏";
            if (localEta == null || localEta.length() == 0) localEta = sc.eta;
        } else {
            NavParser.Result cb = NavStore.carBcNav;
            if (cb != null && (now - NavStore.carBcTs) < 12000L && (cb.turnKnown || cb.distKnown) && (nr == null || (now - nr.ts) > 12000L)) {
                nr = cb;
                srcTag = "车机广播";
                localEta = cb.eta;
            }
        }
        long age = nr != null ? (now - nr.ts) : Long.MAX_VALUE;
        if ("无障碍读屏".equals(srcTag)) age = now - NavStore.screenNavTs;
        long freshWindow = "无障碍读屏".equals(srcTag) ? 8000L : (NavStore.amapNotifPresent ? 120000L : 60000L);
        if (nr != null && age < freshWindow) {
            String mturn = nr.turn != null ? nr.turn : "straight";
            int mdist = nr.distKnown ? Math.max(0, nr.dist) : 0;
            String mroad = nr.road != null ? nr.road : "";
            float mhdg = NavStore.hdg;
            int eh = -1, em = 0;
            if (nr.eta != null) {
                String[] ep = nr.eta.split(":");
                if (ep.length == 2) {
                    try { eh = Integer.parseInt(ep[0].trim()); em = Integer.parseInt(ep[1].trim()); } catch (Throwable ignored) {}
                }
            }
            baseDist = mdist; baseDistTs = now; smoothValid = true;
            smoothTurn = mturn; smoothRoad = mroad; smoothHdg = mhdg;
            smoothEtaH = eh; smoothEtaM = em;
            smoothRemM = 0; smoothRemS = 0; smoothProgress = 0;
            // v3.38/固件 v41.69：仅「上一轮导航已结束 → 手机新发起导航」这一次跃迁发显式唤醒(cmd=6 + /nav/wake)，
            // BLE 与 Wi-Fi 双通道兜底；常驻导航心跳绝不重发，固件同会话心跳也不再解锁——回桌面不被数据翻转、手机发起才是第一优先级。
            boolean phoneNavWakeNow = mirrorStopSent;
            mirrorStopSent = false;
            if (phoneNavWakeNow) {
                if ("ble".equals(transport) && bleClient != null && bleClient.isReady()) {
                    try { bleClient.sendUiCmd(6); } catch (Throwable ignored) {}
                }
                netExec.submit(new Runnable() {
                    @Override public void run() { httpGetBoardCodeStatic("/nav/wake"); }
                });
            }

            JSONArray roadsNow = g_roadsCache != null ? g_roadsCache : new JSONArray();
            if ("ble".equals(transport)) {
                if (bleClient != null && bleClient.isReady()) {
                    byte[] snap = BleProtocol.packSnapshotEx(mturn, mdist,
                            (int) Math.round(NavStore.speedKmh), (int) Math.round(NavStore.alt),
                            (int) Math.round(tempC), hasTemp, mhdg, curMpp(), mroad, false,
                            0, 0, 0, Math.max(0, eh), Math.max(0, em));
                    bleClient.sendSnapshot(snap);
                    if (tickCounter % 3 == 0) {
                        try { bleClient.sendMapScene(BleProtocol.packMapScene(roadsNow)); } catch (Throwable ignored) {}
                    }
                    if (tickCounter % 6 == 0) {
                        try { bleClient.sendAreas(BleProtocol.packAreas(g_areasCache)); } catch (Throwable ignored) {}
                    }
                    NavStore.pushOk++;
                    NavStore.lastPushMsg = "高德App同步推送中（" + srcTag + " + 周边3D地图） · 成功 " + NavStore.pushOk;
                } else {
                    NavStore.lastPushMsg = "已收到高德通知 · 等待副屏 BLE 连接（可点扫描连接）";
                }
            } else {
                pushWifi(mturn, mdist, mroad, nr.eta != null ? nr.eta : "", mhdg, new int[0], 0, roadsNow, now);
            }
            NavStore.navSummary = "高德App同步（" + srcTag + "）：" + turnCn(mturn) + (nr.distKnown ? " " + mdist + "米" : "")
                    + (mroad.length() > 0 ? " · " + mroad : "")
                    + (localEta != null && localEta.length() > 0 ? " · 预计" + localEta : "");
        } else if (!mirrorStopSent) {
            mirrorStopSent = true;
            smoothValid = false;
            if ("ble".equals(transport)) {
                if (bleClient != null && bleClient.isReady()) {
                    bleClient.sendSnapshot(BleProtocol.packSnapshot("straight", 0, 0, (int) Math.round(NavStore.alt),
                            (int) Math.round(tempC), hasTemp, 0f, 2.2f, "", true));
                }
            } else {
                postWifiStop();
            }
            NavStore.navSummary = "高德App同步已开启：请在高德地图里开始导航（60秒无新转向通知自动回主页）";
        }
    }


    private void tickPush() {
        updatePhoneIp();
        long now = System.currentTimeMillis();
        // v3.37 省电：活动等级变化（进入/退出导航、切前后台、AI 待确认）即时同步 WakeLock/GPS/BLE 档位
        int pk = curPowerKey();
        if (pk != lastPowerKey) { lastPowerKey = pk; try { refreshPowerModeStatic(); } catch (Throwable ignored) {} }
        boolean fullTick = (now - lastFullTickMs >= 950L);

        // 10Hz 平滑帧：仅外推 SNAP 距离，不重算路线、不下发大地图包
        if (!fullTick) {
            if (!smoothValid || !"ble".equals(transport)) return;
            int smoothDist = baseDist - (int) Math.round((NavStore.speedKmh / 3.6f) * ((now - baseDistTs) / 1000.0f));
            if (smoothDist < 0) smoothDist = 0;
            if (bleClient != null && bleClient.isReady()) {
                byte[] snap = BleProtocol.packSnapshotEx(smoothTurn, smoothDist,
                        (int) Math.round(NavStore.speedKmh), (int) Math.round(NavStore.alt),
                        (int) Math.round(tempC), hasTemp, smoothHdg, curMpp(), smoothRoad, false,
                        smoothRemM, smoothRemS, smoothProgress, smoothEtaH, smoothEtaM);
                bleClient.sendSnapshot(snap);
                NavStore.pushOk++;
            }
            return;
        }
        lastFullTickMs = now;
        tickCounter++;
        tickExtras(now);
        updateSmoothMpp();
        WeatherData wdNow = WeatherBridge.latest;
        if (wdNow.valid) { tempC = wdNow.tempC10 / 10.0; hasTemp = true; }
        try { WeatherBridge.tick(this, "ble".equals(transport)); } catch (Throwable ignored) {}

        // 通知使用权已开但系统未绑定监听服务（重装/切后台后常见）时，每 15 秒自动尝试重绑恢复读歌
        if (now - lastListenerCheckMs >= 15000L) {
            lastListenerCheckMs = now;
            try {
                String en = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
                boolean perm = en != null && en.contains(getPackageName());
                NavStore.notifPermGranted = perm;
                if (perm && !NavNotificationListener.isServiceConnected()) {
                    NavNotificationListener.rebindAndScan(this);
                }
            } catch (Throwable ignored) {}
        }
        // 1Hz 读取系统媒体会话；歌曲/播放状态变化时经 BLE 下发音乐页（封面仅切歌/封面晚到/重连时发一次，歌词轻量帧保留封面）
        MediaBridge.refresh(this, new android.content.ComponentName(this, NavNotificationListener.class));
        boolean bleReady = (bleClient != null && bleClient.isReady());
        // 同步手机媒体进度与真实媒体音量到副屏：BLE 0x1A 轻量帧（替换未发旧帧）+ WiFi /mcstate 兜底
        try {
            long mNow = System.currentTimeMillis();
            long posNow = NavStore.musicPosMs;
            if (NavStore.musicPlaying && NavStore.musicPosTs > 0) posNow += (mNow - NavStore.musicPosTs);
            if (posNow < 0) posNow = 0;
            if (NavStore.musicDurMs > 0 && posNow > NavStore.musicDurMs) posNow = NavStore.musicDurMs;
            // v3.37 省电：媒体进度帧只在播放中（约 1Hz）或进度/音量变化时发送；暂停/空闲时不空发，避免每秒用 BLE 唤醒板端与手机
            String mdKey = posNow / 1000L + "|" + NavStore.musicDurMs + "|" + NavStore.musicVolPct + "|" + NavStore.musicPlaying + "|" + (bleReady ? 1 : 0);
            boolean mdChanged = !mdKey.equals(lastMediaStateKey);
            if (bleReady && (mdChanged || (NavStore.musicPlaying && mNow - lastMediaStateMs > 1500L))) {
                lastMediaStateKey = mdKey;
                lastMediaStateMs = mNow;
                bleClient.sendTyped(BleProtocol.TYPE_MEDIA_STATE,
                        BleProtocol.packMediaState(posNow, NavStore.musicDurMs, NavStore.musicVolPct), true);
            }
            if ((!bleReady || "wifi".equals(transport)) && (NavStore.musicTitle.length() > 0 || NavStore.musicVolPct >= 0)
                    && mNow - lastWifiMcMs > 1500L) {
                lastWifiMcMs = mNow;
                final long pSend = posNow, dSend = NavStore.musicDurMs;
                final int vSend = NavStore.musicVolPct;
                netExec.submit(new Runnable() {
                    @Override public void run() {
                        httpGetBoardNow("/mcstate?p=" + pSend + "&d=" + dSend + "&v=" + vSend);
                    }
                });
            }
        } catch (Throwable ignored) {}
        if (!bleReady) {
            bleMusicSessionActive = false;
            coverSentForSong = false;
        }
        String songKey = NavStore.musicTitle + "|" + NavStore.musicArtist;
        {
            if (!songKey.equals(lastCoverKey) || NavStore.musicCover != lastCoverSrc) {
                lastCoverKey = songKey;
                lastCoverSrc = NavStore.musicCover;
                cachedCover565 = BleProtocol.encodeCover565(NavStore.musicCover);
                // 新封面位图到达（含后台拉取高清 ART_URI 晚到）时，同歌也要重发一次封面
                coverSentForSong = false;
                wifiCoverSent = false;
            }
        }
        if (bleReady) {
            String msig = songKey + "|" + NavStore.musicPlaying + "|" + NavStore.musicLyric
                    + "|" + (cachedCover565 != null ? "c1" : "c0");
            boolean songChanged = !songKey.equals(lastMusicSongKey);
            boolean needSend = !msig.equals(lastMusicSig) || !bleMusicSessionActive || (songChanged && bleReady)
                    || (NavStore.musicTitle.length() > 0 && now - lastMusicBleHeartbeatMs >= 8000L);
            if (needSend && (NavStore.musicTitle.length() > 0 || bleMusicSessionActive)) {
                boolean wantCover = !NavStore.musicTitle.isEmpty()
                        && (songChanged || !coverSentForSong || !bleMusicSessionActive)
                        && cachedCover565 != null;
                try {
                    byte[] mp = BleProtocol.packMusic565(NavStore.musicTitle, NavStore.musicArtist,
                            NavStore.musicLyric, NavStore.musicPlaying, wantCover ? cachedCover565 : null);
                    bleClient.sendMusic(mp);
                    lastMusicBleHeartbeatMs = now;
                    lastMusicSig = msig;
                    lastMusicSongKey = songKey;
                    bleMusicSessionActive = true;
                    if (wantCover) coverSentForSong = true;
                } catch (Throwable ignored) {}
            } else if (NavStore.musicTitle.length() == 0 && !bleMusicSessionActive) {
                lastMusicSig = msig;
                lastMusicSongKey = songKey;
            }
        }

        // WiFi 通道（或 BLE 未就绪兜底）：统一走异步确认推送，HTTP 200 才记已发、失败自动重试
        if (now - lastWifiMusicMs >= 1200L) {
            lastWifiMusicMs = now;
            tryPushWifiMusic(false);
        }

        AmapNav.Tracker trTemp = currentTracker;
        final double tLat = NavStore.hasGps ? NavStore.lat : (trTemp != null && trTemp.plan != null && trTemp.plan.lats.length > 0 ? trTemp.plan.lats[0] : 0);
        final double tLon = NavStore.hasGps ? NavStore.lon : (trTemp != null && trTemp.plan != null && trTemp.plan.lons.length > 0 ? trTemp.plan.lons[0] : 0);
        if (tLat != 0 && (!hasTemp || now - lastTempFetch > 5 * 60 * 1000L) && now - lastTempFetch > 20000L) {
            lastTempFetch = now;
            netExec.submit(new Runnable() {
                @Override public void run() { fetchTemp(tLat, tLon); }
            });
        }

        if (NavStore.mirrorAmapEnabled) {
            tickMirrorPush(now);
            return;
        }

        if (NavStore.cruiseActive && currentTracker == null) {
            // SDK 智能巡航：推车速 + 巡航提示，10Hz 平滑帧复用 smooth* 变量
            String rtxt = NavStore.sdkRoad != null && NavStore.sdkRoad.length() > 0 ? NavStore.sdkRoad : "智能巡航中";
            baseDist = 0; baseDistTs = now; smoothValid = true;
            smoothTurn = "straight"; smoothRoad = rtxt; smoothEta = "";
            smoothHdg = NavStore.hdg; smoothRemM = 0; smoothRemS = 0; smoothProgress = 0; smoothEtaH = -1; smoothEtaM = -1;
            NavStore.navSummary = "智能巡航：车速 " + (int) NavStore.speedKmh + " km/h · " + rtxt;
            if ("wifi".equals(transport)) {
                pushWifi("straight", 0, rtxt, "", NavStore.hdg, new int[0], 0, new JSONArray(), now);
            } else {
                pushBle("straight", 0, rtxt, "", NavStore.hdg, new int[0], 0, g_roadsCache != null ? g_roadsCache : new JSONArray(), now);
            }
            return;
        }

        if (NavStore.sdkNavActive && currentTracker == null) {
            // 内嵌 SDK GPS / 模拟导航：由 onNaviInfoUpdate 回调的转向、距离、剩余时间驱动 10Hz 推送
            String sTurn = NavStore.sdkTurn != null && NavStore.sdkTurn.length() > 0 ? NavStore.sdkTurn : "straight";
            int sDist = Math.max(0, NavStore.sdkDist);
            String sRoad = NavStore.sdkRoad != null ? NavStore.sdkRoad : "";
            String sEta = NavStore.sdkEta != null ? NavStore.sdkEta : "";
            baseDist = sDist; baseDistTs = now; smoothValid = true;
            smoothTurn = sTurn; smoothRoad = sRoad; smoothEta = sEta;
            smoothHdg = NavStore.hdg; smoothRemM = Math.max(0, NavStore.sdkRemainM); smoothRemS = Math.max(0, NavStore.sdkRemainS);
            smoothProgress = 0; smoothEtaH = -1; smoothEtaM = -1;
            try {
                if (sEta.contains(":")) {
                    String[] em = sEta.split(":");
                    smoothEtaH = Integer.parseInt(em[0].trim());
                    smoothEtaM = Integer.parseInt(em[1].trim());
                }
            } catch (Exception ignored) {}
            NavStore.navSummary = NavStore.sdkNavSummary;
            int[] sRoute = (NavStore.hasGps && NavStore.candidates != null
                    && NavStore.selectedCandIdx >= 0 && NavStore.selectedCandIdx < NavStore.candidates.size())
                    ? projectRouteRelative(NavStore.candidates.get(NavStore.selectedCandIdx), NavStore.lat, NavStore.lon) : new int[0];
            JSONArray sRoads = g_roadsCache != null ? g_roadsCache : new JSONArray();
            if ("wifi".equals(transport)) {
                pushWifi(sTurn, sDist, sRoad, sEta, NavStore.hdg, sRoute, sRoute.length / 2, sRoads, now);
            } else {
                pushBle(sTurn, sDist, sRoad, sEta, NavStore.hdg, sRoute, sRoute.length / 2, sRoads, now);
            }
            return;
        }

        AmapNav.Tracker tr = currentTracker;
        String turn = "straight";
        int dist = 300;
        String road = "";
        String eta = "";
        float hdg = NavStore.hdg;
        int[] routeXY = new int[0];
        int routePairs = 0;

        if (tr != null && tr.plan != null) {
            boolean gpsOk = NavStore.hasGps;
            double useLat = gpsOk ? NavStore.lat : tr.plan.lats[0];
            double useLon = gpsOk ? NavStore.lon : tr.plan.lons[0];
            boolean hasBearing = gpsOk && NavStore.speedKmh > 2f;
            AmapNav.Tracker.Out out = tr.update(useLat, useLon, NavStore.hdg, hasBearing, NavStore.speedKmh);
            turn = out.turn;
            dist = out.dist;
            road = out.road != null ? out.road : "";
            eta = out.eta != null ? out.eta : "";
            hdg = out.hdg;
            routeXY = out.xy;
            routePairs = out.pairCount;
            smoothRemM = (int) Math.max(0, out.remainingM);
            smoothRemS = (tr.plan != null && tr.plan.totalM > 0 && tr.plan.totalDurS > 0)
                    ? (int) Math.round(tr.plan.totalDurS * (out.remainingM / tr.plan.totalM)) : 0;
            smoothProgress = (tr.plan != null && tr.plan.totalM > 0)
                    ? (int) Math.round(out.progressM / tr.plan.totalM * 100.0) : 0;
            smoothEtaH = -1; smoothEtaM = -1;
            try {
                String[] em = out.eta.split(":");
                if (em.length == 2) {
                    smoothEtaH = Integer.parseInt(em[0].trim());
                    smoothEtaM = Integer.parseInt(em[1].trim());
                }
            } catch (Exception ignored) {}
            NavStore.navSummary = String.format(java.util.Locale.US,
                    "路线「%s」· 已走 %.0fkm / 全程 %.1fkm · 剩余 %d 米 · 下一动作：%s %d米%s%s · 偏航重算 %d 次%s",
                    tr.plan.name, out.progressM / 1000.0, tr.plan.totalM / 1000.0,
                    (int) out.remainingM, turnCn(turn), dist,
                    road.length() > 0 ? " · " + road : "", out.arrived ? " · 即将到达" : "",
                    tr.rerouteCount, out.crossTrackM > 40 ? " · 当前离路线 " + (int) out.crossTrackM + "m" : "");
            if (gpsOk && out.crossTrackM > 5000.0) {
                NavStore.navSummary = String.format(java.util.Locale.US,
                        "[路线预览模式：手机 GPS 距该路线 %.0fkm，暂不跟车也不偏航重算；请到目的地附近] ",
                        out.crossTrackM / 1000.0) + NavStore.navSummary;
            } else if (!gpsOk) {
                NavStore.navSummary = "[已下发路线预览，正在等手机 GPS 跟车] " + NavStore.navSummary;
            }

            if (gpsOk && out.crossTrackM > 48.0 && out.crossTrackM < 5000.0
                    && tr.offRouteCount >= 5 && now - lastRerouteAttemptMs > 45000L) {
                lastRerouteAttemptMs = now;
                triggerReroute(tr);
            }
        } else {
            smoothValid = false;
            return; // 没有激活路线时不空推
        }

        // 保存本帧路线状态供 10Hz 平滑外推使用
        baseDist = dist;
        baseDistTs = now;
        smoothValid = true;
        smoothTurn = turn;
        smoothRoad = road;
        smoothEta = eta;
        smoothHdg = hdg;
        smoothRouteXY = routeXY;
        smoothRoutePairs = routePairs;
        // 周边道路裁剪放后台线程，推送循环只读内存缓存，绝不因瓦片下载阻塞 BLE 下发
        JSONArray roadsJson = g_roadsCache;
        if (roadsJson == null) roadsJson = new JSONArray();
        smoothRoadsJson = roadsJson;
        if (tickCounter == 1 || tickCounter % 5 == 0) {
            final double rLat = NavStore.hasGps ? NavStore.lat : (tr.plan != null && tr.plan.lats.length > 0 ? tr.plan.lats[0] : NavStore.lat);
            final double rLon = NavStore.hasGps ? NavStore.lon : (tr.plan != null && tr.plan.lons.length > 0 ? tr.plan.lons[0] : NavStore.lon);
            netExec.submit(new Runnable() {
                @Override public void run() {
                    try {
                        float m = curMpp();
                        g_roadsCache = MvtMap.getInstance().buildRoadsJson(rLat, rLon, m);
                        g_areasCache = MvtMap.getInstance().buildAreasJson(rLat, rLon, m);
                    } catch (Throwable ignored) {}
                }
            });
        }

        long t0 = System.currentTimeMillis();
        if ("wifi".equals(transport)) {
            pushWifi(turn, dist, road, eta, hdg, routeXY, routePairs, roadsJson, t0);
        } else {
            pushBle(turn, dist, road, eta, hdg, routeXY, routePairs, roadsJson, t0);
        }

        maybeUpdateNavGuide(tr, turn, dist, road, "arrive".equals(turn));
    }

    /** v3.32 只保留指路信息：导航到<目的地> · 前方多少米怎么转；不再出现蓝牙/推送次数。 */
    private void maybeUpdateNavGuide(AmapNav.Tracker tr, String turn, int dist, String road, boolean arrived) {
        if (!NavStore.navSessionActive || tr == null || tr.plan == null) {
            clearNavGuideNotif();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastNavGuideMs < 4000L) return;
        lastNavGuideMs = now;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(NAV_GUIDE_CH, "导航指路提醒", NotificationManager.IMPORTANCE_LOW);
                ch.setShowBadge(false);
                ch.enableVibration(false);
                ch.setSound(null, null);
                nm.createNotificationChannel(ch);
            }
            String dest = (tr.plan.name != null && tr.plan.name.trim().length() > 0) ? tr.plan.name.trim() : "目的地";
            String act = arrived ? "即将到达目的地" : ("前方 " + Math.max(0, dist) + " 米 " + turnCn(turn));
            String line = (road != null && road.length() > 0) ? (act + " · " + road) : act;
            String rem = smoothRemM > 0 ? (" · 全程剩余 " + String.format(java.util.Locale.US, "%.1f", smoothRemM / 1000.0) + " 公里") : "";
            Intent piIntent = new Intent(this, MainActivity.class);
            PendingIntent pi = PendingIntent.getActivity(this, 1, piIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, NAV_GUIDE_CH) : new Notification.Builder(this);
            Notification n = b.setContentTitle("导航到 " + dest)
                    .setContentText(line)
                    .setStyle(new Notification.BigTextStyle().bigText(line + rem))
                    .setSmallIcon(R.drawable.ic_stat_mario)
                    .setContentIntent(pi)
                    .setOnlyAlertOnce(true)
                    .setOngoing(true)
                    .build();
            nm.notify(NAV_GUIDE_ID, n);
            navGuideShowing = true;
        } catch (Throwable ignored) {}
    }

    private void clearNavGuideNotif() {
        if (!navGuideShowing) return;
        navGuideShowing = false;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NAV_GUIDE_ID);
        } catch (Throwable ignored) {}
    }

    private void pushBle(String turn, int dist, String road, String eta, float hdg,
                         int[] routeXY, int routePairs, JSONArray roadsJson, long t0) {
        if (bleClient == null || !bleClient.isReady()) {
            NavStore.lastPushMsg = "等待蓝牙连接副屏 Nav35B…（连接后自动下发，当前无需操作）";
            return;
        }
        try {
            float m = curMpp();
            byte[] snap = BleProtocol.packSnapshotEx(turn, dist, (int) Math.round(NavStore.speedKmh),
                    (int) Math.round(NavStore.alt), (int) Math.round(tempC), hasTemp, hdg, m, road, false,
                    smoothRemM, smoothRemS, smoothProgress, smoothEtaH, smoothEtaM);
            byte[] route = BleProtocol.packRoute(routeXY, routePairs, hdg, m);
            byte[] mapBin = (tickCounter == 1 || tickCounter % 3 == 0) ? BleProtocol.packMapScene(roadsJson) : null;
            bleClient.sendBatch(snap, route, mapBin);
            if (tickCounter == 1 || tickCounter % 6 == 0) {
                byte[] ab = BleProtocol.packAreas(g_areasCache);
                bleClient.sendAreas(ab);
            }

            NavStore.pushOk++;
            NavStore.lastPushMs = System.currentTimeMillis() - t0;
            NavStore.lastPushMsg = String.format(java.util.Locale.US,
                    "BLE 已下发投影（累计成功 %d / 失败 %d）· MTU %d · 白线 %d 点 · 周边路 %d 条 · 地图包 %dB",
                    NavStore.pushOk, NavStore.pushFail, NavStore.bleMtu, routePairs,
                    countValidRoads(roadsJson), mapBin != null ? mapBin.length : 0);
        } catch (Throwable t) {
            NavStore.pushFail++;
            NavStore.lastPushMsg = "BLE 下发异常: " + t.getMessage();
        }
    }

    private static int countValidRoads(JSONArray roadsJson) {
        int c = 0;
        for (int i = 0; i < roadsJson.length(); i++) {
            JSONArray p = roadsJson.optJSONObject(i) != null ? roadsJson.optJSONObject(i).optJSONArray("p") : null;
            if (p != null && p.length() >= 4) c++;
        }
        return c;
    }

    private void pushWifi(String turn, int dist, String road, String eta, float hdg,
                          int[] routeXY, int routePairs, JSONArray roadsJson, long t0) {
        try {
            JSONObject j = new JSONObject();
            j.put("turn", turn);
            j.put("dist", dist);
            j.put("road", road);
            if (eta.length() > 0) j.put("eta", eta);
            j.put("speed", Math.max(0, Math.round(NavStore.speedKmh)));
            // 仅在近期真实 GPS 带海拔时下发 alt，避免把旧海拔或默认 0 当成实时 GPS 海拔压过当地地形海拔
            if (NavStore.hasAlt && NavStore.gpsFresh(10 * 60 * 1000L)) j.put("alt", Math.round(NavStore.alt));
            if (hasTemp) j.put("temp", Math.round(tempC));
            j.put("hdg", ((Math.round(hdg) % 360) + 360) % 360);
            j.put("mpp", curMpp());
            j.put("manual", false);

            JSONArray routeArr = new JSONArray();
            for (int v : routeXY) routeArr.put(v); // 扁平 [dx1,dy1,...]
            j.put("route", routeArr);

            // 固件接收缓冲 32KB，这里把扁平道路裁剪到 12KB 以内
            int keep = roadsJson.length();
            while (keep > 4) {
                j.put("roads", sliceRoads(roadsJson, keep));
                if (j.toString().getBytes(StandardCharsets.UTF_8).length <= 11500) break;
                keep -= 4;
            }
            JSONArray sendRoads = sliceRoads(roadsJson, Math.max(0, keep));
            j.put("roads", sendRoads);

            // v3.30 副屏收藏点标记：下发相对当前车位的东/北米坐标（名字仍由手机编辑/反推导航）
            try {
                org.json.JSONArray favArr = new org.json.JSONArray();
                String favJson = getSharedPreferences("map_favs_v2", MODE_PRIVATE).getString("[]", "[]");
                org.json.JSONArray favs = new org.json.JSONArray(favJson);
                if (NavStore.hasGps && NavStore.lat != 0.0) {
                    double[] cg = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                    double clat = cg[1], clon = cg[0];
                    double mLon = 111320.0 * Math.cos(Math.toRadians(clat));
                    for (int k = 0; k < favs.length() && k < 8; k++) {
                        org.json.JSONObject o = favs.optJSONObject(k);
                        if (o == null) continue;
                        double dx = (o.optDouble("lon", 0.0) - clon) * mLon;
                        double dy = (o.optDouble("lat", 0.0) - clat) * 110574.0;
                        if (Math.abs(dx) > 4000 || Math.abs(dy) > 4000) continue;
                        org.json.JSONObject fo = new org.json.JSONObject();
                        fo.put("n", o.optString("name", "收藏"));
                        fo.put("x", Math.round(dx));
                        fo.put("y", Math.round(dy));
                        favArr.put(fo);
                    }
                }
                j.put("favs", favArr);
            } catch (Throwable ignored) {}

            if (tickCounter == 1 || tickCounter % 6 == 0) {
                final String ajs = g_areasCache.toString();
                if (ajs.length() < 22000) netExec.submit(new Runnable() {
                    @Override public void run() {
                        try { postWifiRawNow("{\"areas\":" + ajs + ",\"mpp\":" + curMpp() + "}"); } catch (Throwable ignored) {}
                    }
                });
            }

            byte[] body = j.toString().getBytes(StandardCharsets.UTF_8);
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + "/").openConnection(Proxy.NO_PROXY);
                c.setRequestMethod("POST");
                c.setConnectTimeout(2500);
                c.setReadTimeout(3500);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                c.setRequestProperty("Content-Type", "text/plain;charset=UTF-8");
                OutputStream os = c.getOutputStream();
                os.write(body);
                os.close();
                int code = c.getResponseCode();
                if (code >= 200 && code < 300) {
                    NavStore.pushOk++;
                    NavStore.lastPushMs = System.currentTimeMillis() - t0;
                    NavStore.lastPushMsg = String.format(java.util.Locale.US,
                            "WiFi 推送成功（%dms，%dKB）· 累计 %d 成 / %d 败 · 白线 %d 点 · 周边路 %d 条",
                            System.currentTimeMillis() - t0, body.length / 1024, NavStore.pushOk, NavStore.pushFail,
                            routePairs, countValidRoads(sendRoads));
                } else {
                    NavStore.pushFail++;
                    NavStore.lastPushMsg = "WiFi 推送 HTTP " + code;
                }
            } finally {
                if (c != null) c.disconnect();
            }
        } catch (Exception e) {
            NavStore.pushFail++;
            NavStore.lastPushMsg = "WiFi 推送失败: " + e.getClass().getSimpleName() + " " + e.getMessage() + "（确认手机与副屏同一 WiFi）";
        }
    }

    private static JSONArray sliceRoads(JSONArray arr, int n) {
        JSONArray out = new JSONArray();
        for (int i = 0; i < n && i < arr.length(); i++) out.put(arr.opt(i));
        return out;
    }

    private void postWifiStop() {
        netExec.submit(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + "/stop").openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(2000);
                    c.setReadTimeout(2000);
                    c.getResponseCode();
                } catch (Exception ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    private void triggerReroute(final AmapNav.Tracker oldTr) {
        final String key = getSharedPreferences("navbridge", MODE_PRIVATE).getString("amap_key", "").trim();
        if (oldTr.plan == null) return;
        // 从当前规划路线终点反推 GCJ 目标点
        int n = oldTr.plan.lons.length;
        if (n < 2) return;
        final double lastWgsLon = oldTr.plan.lons[n - 1], lastWgsLat = oldTr.plan.lats[n - 1];
        final double[] destGcj = ChinaCoord.wgsToGcj(lastWgsLon, lastWgsLat);
        final double oLat = NavStore.lat, oLon = NavStore.lon;
        netExec.submit(new Runnable() {
            @Override public void run() {
                try {
                    AmapNav.Tracker cur = currentTracker;
                    if (cur != oldTr) return;
                    AmapNav.RoutePlan np = AmapNav.planRoute(key, oldTr.plan.mode, oLat, oLon,
                            destGcj[0], destGcj[1], oldTr.plan.name);
                    AmapNav.Tracker nt = new AmapNav.Tracker(np);
                    nt.rerouteCount = oldTr.rerouteCount + 1;
                    currentTracker = nt;
                    NavStore.lastAmapMsg = "偏航已自动重算新路线（第 " + nt.rerouteCount + " 次）";
                } catch (Exception e) {
                    NavStore.lastAmapMsg = "偏航重算失败: " + e.getMessage();
                }
            }
        });
    }

    private void fetchTemp(double flat, double flon) {
        HttpURLConnection c = null;
        try {
            String u = "https://api.open-meteo.com/v1/forecast?latitude=" + flat + "&longitude=" + flon + "&current=temperature_2m";
            c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(4500);
            c.setReadTimeout(5000);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
            in.close();
            JSONObject root = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            tempC = root.getJSONObject("current").getDouble("temperature_2m");
            hasTemp = true;
            lastTempFetch = System.currentTimeMillis();
            double elev = root.optDouble("elevation", Double.NaN);
            if (!NavStore.hasAlt && !Double.isNaN(elev) && elev > -500) NavStore.alt = (float) elev;
            return;
        } catch (Exception e) {
            lastTempFetch = System.currentTimeMillis() - 5 * 60 * 1000L + 20000L; // 20秒后重试
        } finally {
            if (c != null) c.disconnect();
        }
        // 备用：高德天气（与算路共用 Web服务 Key，国内更稳）
        try {
            String key = getSharedPreferences("navbridge", MODE_PRIVATE).getString("amap_key", "").trim();
            if (key.length() > 0) {
                String rg = new String(httpGetShort("https://restapi.amap.com/v3/geocode/regeo?key=" + key + "&location=" + flon + "," + flat), StandardCharsets.UTF_8);
                JSONObject rj = new JSONObject(rg);
                if ("1".equals(rj.optString("status"))) {
                    String adcode = rj.getJSONObject("regeocode").optString("adcode", "");
                    if (adcode.length() > 0) {
                        String wr = new String(httpGetShort("https://restapi.amap.com/v3/weather/weatherInfo?city=" + adcode + "&extensions=base&key=" + key), StandardCharsets.UTF_8);
                        JSONArray lives = new JSONObject(wr).optJSONArray("lives");
                        if (lives != null && lives.length() > 0) {
                            tempC = lives.getJSONObject(0).optDouble("temperature", 0);
                            hasTemp = true;
                            lastTempFetch = System.currentTimeMillis();
                        }
                    }
                }
            }
        } catch (Exception ignored) {}
    }

    public boolean sendWeatherBleOnly(WeatherData d) {
        if (bleClient != null && bleClient.isReady()) {
            try { bleClient.sendWeather(BleProtocol.packWeather(d)); return true; } catch (Throwable ignored) {}
        }
        return false;
    }

    public void sendWeatherWifiOnly(final WeatherData d) {
        netExec.submit(new Runnable() {
            @Override public void run() {
                try { postWifiRawNow("{\"w\":" + d.toWifiJson().toString() + "}"); } catch (Throwable ignored) {}
            }
        });
    }

    public void pushWeatherNow(WeatherData d) {
        if (d != null && d.valid) { tempC = d.tempC10 / 10.0; hasTemp = true; }
        boolean bleOk = bleClient != null && bleClient.isReady();
        if (bleOk) sendWeatherBleOnly(d);
        // WiFi 天气包额外携带 wlat/wlon/welev，确保副屏地名、坐标、地形海拔同源
        sendWeatherWifiOnly(d);
    }

    public void openWeatherPageOnBoard(final boolean open) {
        if (bleClient != null && bleClient.isReady()) {
            try { bleClient.sendUiCmd(open ? 1 : 0); } catch (Throwable ignored) {}
        }
        netExec.submit(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + "/weather?open=" + (open ? 1 : 0)).openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(2500);
                    c.setReadTimeout(2500);
                    c.getResponseCode();
                } catch (Throwable ignored) {
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
        if (open) NavStore.weatherSummary = "已下发「打开副屏天气页」指令（桌面也可下滑进入，点屏循环3页）";
    }

    private volatile long lastWifiMcMs = 0L;

    /** 读取 APP 保存的板端显示配置并同时通过 BLE 0x1B 与 WiFi /cfg 下发（th/br 为 -1 时不改动板端对应项） */
    public void pushBoardCfgNow() {
        try {
            android.content.SharedPreferences sp = getSharedPreferences("navbridge", MODE_PRIVATE);
            final int th = sp.getInt("cfg_theme", -1);
            final int br = sp.getInt("cfg_bri", -1);
            final int nu = sp.getInt("cfg_north", 1);
            final int cl = sp.getInt("cfg_clean", 0);
            final int tm = sp.getInt("cfg_trail", 0);
            final int am = sp.getInt("cfg_area_mask", 15);
            final int m3d = sp.getInt("cfg_m3d", 1);
            final int pitch = sp.getInt("cfg_pitch", 48);
            int flags = (nu != 0 ? 1 : 0) | (cl != 0 ? 2 : 0);
            if (bleClient != null && bleClient.isReady()) {
                try { bleClient.sendTyped(BleProtocol.TYPE_BOARD_CFG, BleProtocol.packBoardCfg(th, br, flags, tm, am), true); } catch (Throwable ignored) {}
            }
            StringBuilder q = new StringBuilder("/cfg?nu=").append(nu)
                    .append("&cl=").append(cl).append("&tm=").append(tm).append("&am=").append(am)
                    .append("&m3d=").append(m3d).append("&pitch=").append(pitch);
            if (th >= 0) q.append("&th=").append(th);
            if (br >= 5) q.append("&br=").append(br);
            final String path = q.toString();
            netExec.submit(new Runnable() {
                @Override public void run() { httpGetBoardNow(path); }
            });
        } catch (Throwable ignored) {}
    }

    /** 向副屏 POST 二进制负载（用于 WiFi /music 帧），强制绕过代理 */

    // ================= 音乐 Wi-Fi 直推与强制唤醒（供服务循环、通知监听、APP 按钮三处共用） =================
    private static final Object sMusLock = new Object();
    private static final java.util.concurrent.atomic.AtomicBoolean sWifiMusBusy =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.concurrent.ExecutorService sMusHttpExec = Executors.newFixedThreadPool(2);
    private static volatile String sWifiMusSig = null;
    private static volatile String sWifiMusSong = null;
    private static volatile long sWifiMusFullOkMs = 0L;
    private static volatile boolean sWifiCovSent = false;
    private static volatile long sWifiMusLastMs = 0L;
    private static volatile long sWifiMusFailUntil = 0L;
    public static volatile String lastMusicWifiDiag = "尚未推送";

    public static void pushMusicOverWifiNow(final Context ctx, final boolean forceOpen) {
        try {
            sAppCtxStatic = ctx.getApplicationContext();
        } catch (Throwable ignored) {}
        sMusHttpExec.execute(new Runnable() {
            @Override public void run() {
                try {
                    MediaBridge.refresh(ctx.getApplicationContext(),
                            new android.content.ComponentName(ctx.getApplicationContext(), NavNotificationListener.class));
                } catch (Throwable ignored) {}
                tryPushWifiMusic(forceOpen);
            }
        });
    }

    private static void tryPushWifiMusic(final boolean forceOpen) {
        long now = System.currentTimeMillis();
        final String title = NavStore.musicTitle != null ? NavStore.musicTitle : "";
        final String artist = NavStore.musicArtist != null ? NavStore.musicArtist : "";
        final String lyric = NavStore.musicLyric != null ? NavStore.musicLyric : "";
        final boolean clearOnly = (title.length() == 0);
        final String songKey = title + "|" + artist;
        boolean hbOnlyLocal = false;
        synchronized (sMusLock) {
            if (sWifiMusBusy.get()) return;
            hbOnlyLocal = false;
            if (!forceOpen) {
                if (now - sWifiMusLastMs < 1300L || now < sWifiMusFailUntil) return;
                if (clearOnly && sWifiMusSig == null) return;
                String sig0 = songKey + "|" + NavStore.musicPlaying + "|" + lyric + "|"
                        + (NavStore.musicCover != null ? "c1" : "c0");
                if (!clearOnly && sig0.equals(sWifiMusSig)) {
                    if (now - sWifiMusFullOkMs < 10000L) return;
                    hbOnlyLocal = true; // 同曲超过10s低频心跳自愈重发文本帧（不带封面大图、保留板端封面）
                }
            } else {
                if (clearOnly) {
                    // v3.39：强制唤醒时若没有歌名，不推空包清掉已有缓存歌名，但显式唤醒音乐页仍要发出
                    wakePanelMusicStatic(sAppCtxStatic);
                    return;
                }
            }
            sWifiMusLastMs = now;
        }
        final boolean hbOnly = hbOnlyLocal;

        byte[] cov = null;
        if (!clearOnly && !hbOnly && NavStore.musicCover != null) {
            try { cov = BleProtocol.encodeCover565(NavStore.musicCover); } catch (Throwable ignored) {}
        }
        final boolean hasCov = (cov != null);
        final String sig = songKey + "|" + NavStore.musicPlaying + "|" + lyric + "|" + (hasCov ? "c1" : "c0");
        final byte[] pkt = BleProtocol.packMusic565(title, artist, lyric, NavStore.musicPlaying, cov);
        sWifiMusBusy.set(true);
        sMusHttpExec.execute(new Runnable() {
            @Override public void run() {
                try {
                    boolean ok = postWifiBytesRetStatic("/music", pkt);
                    synchronized (sMusLock) {
                        if (ok) {
                            if (clearOnly) sWifiMusSig = null;
                            else if (!hbOnly) sWifiMusSig = sig;
                            sWifiMusFullOkMs = System.currentTimeMillis();
                            sWifiMusSong = clearOnly ? null : songKey;
                            if (hasCov) sWifiCovSent = true;
                            lastMusicWifiDiag = clearOnly ? "已通知副屏清空歌曲"
                                    : ("WiFi 已推送「" + title + "」" + (hasCov ? "·含封面" : "")
                                       + (NavStore.musicPlaying ? "·播放中" : "·暂停"));
                        } else {
                            sWifiCovSent = false; // 失败必须重发封面
                            sWifiMusFailUntil = System.currentTimeMillis() + 1800L;
                            lastMusicWifiDiag = "WiFi 推送未收到 200，1.8s 后自动重试（请检查副屏IP/同一WiFi）";
                        }
                    }
                    if (forceOpen) {
                        // v3.39/固件 v41.70：手动强制唤醒按钮无论 WiFi 是否成功都发出显式唤醒——
                        // BLE cmd=7 + /music?open=1 双通道，BLE-only 场景也能强制唤醒音乐页；BLE 数据帧也无条件补发
                        wakePanelMusicStatic(sAppCtxStatic);
                        try {
                            BridgeService inst = activeInstance;
                            if (inst != null && inst.bleClient != null && inst.bleClient.isReady()) {
                                inst.bleClient.sendMusic(pkt);
                            }
                        } catch (Throwable ignored) {}
                    }
                } catch (Throwable t) {
                    sWifiCovSent = false;
                    sWifiMusFailUntil = System.currentTimeMillis() + 1800L;
                    lastMusicWifiDiag = "WiFi 推送异常：" + t.getClass().getSimpleName();
                } finally {
                    sWifiMusBusy.set(false);
                }
            }
        });
    }

    private static boolean postWifiBytesRetStatic(String path, byte[] payload) {
        HttpURLConnection c = null;
        try {
            String ip = "192.168.88.181";
            Context cx = sAppCtxStatic;
            if (cx != null) {
                String p = cx.getSharedPreferences("navbridge", MODE_PRIVATE).getString("board_ip", ip);
                if (p != null && p.trim().length() > 0) ip = p.trim();
            }
            c = (HttpURLConnection) new URL("http://" + ip + ":" + sBoardPortStatic + path).openConnection(java.net.Proxy.NO_PROXY);
            c.setRequestMethod("POST");
            c.setConnectTimeout(2500);
            c.setReadTimeout(3000);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(payload.length);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.close();
            return c.getResponseCode() == 200;
        } catch (Throwable t) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static int httpGetBoardCodeStatic(String path) {
        HttpURLConnection c = null;
        try {
            String ip = "192.168.88.181";
            Context cx = sAppCtxStatic;
            if (cx != null) {
                String p = cx.getSharedPreferences("navbridge", MODE_PRIVATE).getString("board_ip", ip);
                if (p != null && p.trim().length() > 0) ip = p.trim();
            }
            c = (HttpURLConnection) new URL("http://" + ip + ":" + sBoardPortStatic + path).openConnection(java.net.Proxy.NO_PROXY);
            c.setConnectTimeout(2000);
            c.setReadTimeout(2500);
            return c.getResponseCode();
        } catch (Throwable t) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void postWifiBytesNow(String path, byte[] payload) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + path).openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("POST");
            c.setConnectTimeout(3000);
            c.setReadTimeout(3500);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(payload.length);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            OutputStream os = c.getOutputStream();
            os.write(payload);
            os.close();
            c.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** 板端 HTTP GET（强制绕过代理，超时 2.5s，调用方须在工作线程） */
    private void httpGetBoardNow(String pathAndQuery) {
        HttpURLConnection c = null;
        try {
            String ip = boardIp;
            String port = String.valueOf(boardPort);
            c = (HttpURLConnection) new URL("http://" + ip + ":" + port + pathAndQuery).openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("GET");
            c.setConnectTimeout(2500);
            c.setReadTimeout(2500);
            int rc = c.getResponseCode();
            if (rc == 200) NavStore.lastBoardPing = "在线（配置/媒体同步正常）";
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** POST 文本（JSON/UTF-8）到副屏指定路径，强制绕过代理 */
    public void postBoardJsonAsync(final String path, final String json, final String okMsg) {
        ensureServiceAwake(this);
        if (netExec == null) return;
        netExec.submit(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + path).openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(3500);
                    c.setReadTimeout(5000);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(body.length);
                    c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                    OutputStream os = c.getOutputStream();
                    os.write(body); os.close();
                    int code = c.getResponseCode();
                    NavStore.lastPushMsg = (code == 200 ? okMsg : ("推送失败 HTTP " + code + "（确认副屏与手机在同一 WiFi）"));
                } catch (Throwable t) {
                    NavStore.lastPushMsg = "推送播客/收音机失败：" + t.getMessage() + "（RSS 与推送需手机与副屏同一局域网 WiFi）";
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    public void httpBoardGetAsync(final String path, final String okMsg) {
        ensureServiceAwake(this);
        if (netExec == null) return;
        netExec.submit(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + path).openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("GET");
                    c.setConnectTimeout(3000);
                    c.setReadTimeout(3500);
                    int code = c.getResponseCode();
                    NavStore.lastPushMsg = code == 200 ? okMsg : ("副屏返回 HTTP " + code);
                } catch (Throwable t) {
                    NavStore.lastPushMsg = "连不上副屏 WiFi：" + t.getMessage();
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        });
    }

    private void postWifiRawNow(String json) {
        HttpURLConnection c = null;
        try {
            byte[] body = json.getBytes(StandardCharsets.UTF_8);
            c = (HttpURLConnection) new URL("http://" + boardIp + ":" + boardPort + "/").openConnection(Proxy.NO_PROXY);
            c.setRequestMethod("POST");
            c.setConnectTimeout(3000);
            c.setReadTimeout(3500);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(body.length);
            c.setRequestProperty("Content-Type", "text/plain;charset=UTF-8");
            OutputStream os = c.getOutputStream();
            os.write(body);
            os.close();
            c.getResponseCode();
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private static int countAreaKind(JSONArray arr, int kind) {
        int c = 0;
        for (int i = 0; i < arr.length(); i++) {
            org.json.JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optInt("k", 0) == kind) c++;
        }
        return c;
    }

    private void pushColorMapPreview(boolean demo) {
        long t0 = System.currentTimeMillis();
        float m = Math.max(2.2f, curMpp());
        JSONArray rj = new JSONArray(), aj = new JSONArray();
        try {
            if (demo) {
                rj = syntheticRoads();
                aj = syntheticAreas();
            } else {
                SharedPreferences sp = getSharedPreferences("navbridge", MODE_PRIVATE);
                double lat = NavStore.hasGps ? NavStore.lat : Double.parseDouble(sp.getString("w_lat", "0"));
                double lon = NavStore.hasGps ? NavStore.lon : Double.parseDouble(sp.getString("w_lon", "0"));
                String where = "当前位置周边";
                if (lat == 0 && lon == 0) {
                    lat = 23.1291; lon = 113.2644; // 无定位时默认广州市中心演示
                    where = "广州市中心(未定位)";
                }
                MvtMap.getInstance().requestAreaTiles(lat, lon);
                try { Thread.sleep(2800L); } catch (InterruptedException ignored) {}
                rj = MvtMap.getInstance().buildRoadsJson(lat, lon, m);
                aj = MvtMap.getInstance().buildAreasJson(lat, lon, m);
                if (rj.length() == 0 && aj.length() == 0) {
                    rj = syntheticRoads(); aj = syntheticAreas();
                    where = "网络瓦片未就绪·内置演示";
                }
                NavStore.mapPreviewMsg = where + "：水系 " + countAreaKind(aj, 1) + " · 绿地 " + countAreaKind(aj, 2)
                        + " · 建筑 " + countAreaKind(aj, 3) + " · 道路 " + rj.length() + " 条";
            }
        } catch (Throwable t) {
            rj = syntheticRoads(); aj = syntheticAreas();
            NavStore.mapPreviewMsg = "预览异常改发内置演示：" + t.getMessage();
        }

        int[] routeXY = {0, 0, 0, 120, 0, 250, 75, 250, 160, 250};
        int routePairs = routeXY.length / 2;
        boolean bleSent = false;
        // 手机主动点「推周边3D立体地图」：第一优先级唤醒副屏导航页（可反复发起）
        wakePanelNavStatic(sAppCtxStatic);
        if (bleClient != null && bleClient.isReady()) {
            try {
                bleClient.sendMapScene(BleProtocol.packMapScene(rj));
                bleClient.sendAreas(BleProtocol.packAreas(aj));
                bleClient.sendRoute(BleProtocol.packRoute(routeXY, routePairs, NavStore.hdg, m));
                bleClient.sendSnapshot(BleProtocol.packSnapshotEx("right", 247, (int) Math.round(NavStore.speedKmh),
                        (int) Math.round(NavStore.alt), (int) Math.round(tempC), hasTemp, NavStore.hdg, m,
                        "彩色地图预览", false, 1200, 300, 35, 21, 45));
                if (WeatherBridge.latest.valid) bleClient.sendWeather(BleProtocol.packWeather(WeatherBridge.latest));
                bleSent = true;
            } catch (Throwable ignored) {}
        }
        if (!bleSent || "wifi".equals(transport)) {
            pushWifi("right", 247, "彩色地图预览", "", NavStore.hdg, routeXY, routePairs, rj, t0);
            try {
                String ajStr = aj.toString();
                if (ajStr.length() < 24000) postWifiRawNow("{\"areas\":" + ajStr + ",\"mpp\":" + m + "}");
            } catch (Throwable ignored) {}
        }
        if (demo) NavStore.mapPreviewMsg = "已推送离线彩色演示地图（水系/绿地/建筑色块+路线，247m）";
        NavStore.lastPushMsg = NavStore.mapPreviewMsg + (bleSent ? " · 已经 BLE 下发" : " · 已尝试 WiFi 下发");
    }

    private static JSONArray syntheticAreas() {
        JSONArray out = new JSONArray();
        try {
            String[][] polys = {
                    // kind 1 水系横带（S 弯）
                    {"1", "-700,80", "-350,110", "0,95", "350,140", "700,120", "700,210", "350,230", "0,185", "-350,200", "-700,170"},
                    // kind 2 公园绿地块
                    {"2", "-380,-40", "-170,-30", "-160,60", "-370,70"},
                    {"2", "120,260", "310,240", "330,380", "110,390"},
                    {"2", "-450,-360", "-250,-370", "-240,-200", "-440,-190"},
                    {"2", "180,-320", "380,-310", "370,-150", "170,-160"},
                    // kind 3 建筑街区
                    {"3", "30,40", "90,40", "90,75", "30,75"},
                    {"3", "-100,230", "-30,230", "-30,300", "-100,300"},
                    {"3", "120,40", "200,35", "205,75", "125,80"},
                    {"3", "-380,-160", "-290,-160", "-290,-90", "-380,-90"},
                    {"3", "60,-110", "140,-115", "145,-45", "65,-40"}
            };
            for (String[] row : polys) {
                JSONArray p = new JSONArray();
                for (int i = 1; i < row.length; i++) {
                    String[] xy = row[i].split(",");
                    p.put(Integer.parseInt(xy[0])); p.put(Integer.parseInt(xy[1]));
                }
                org.json.JSONObject o = new org.json.JSONObject();
                o.put("k", Integer.parseInt(row[0]));
                o.put("p", p);
                out.put(o);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static JSONArray syntheticRoads() {
        JSONArray out = new JSONArray();
        try {
            for (int i = -3; i <= 3; i++) {
                if (i == 0) continue;
                int off = i * 110;
                out.put(roadObj(1, new int[]{off, -600, off, 600}));
                out.put(roadObj(1, new int[]{-600, off, 600, off}));
            }
            out.put(roadObj(4, new int[]{-650, -10, -150, -15, 150, -5, 650, -20}));
            out.put(roadObj(4, new int[]{-20, -600, -15, 0, -25, 600}));
            out.put(roadObj(3, new int[]{-600, 420, 600, 400}));
            out.put(roadObj(3, new int[]{420, -600, 400, 600}));
        } catch (Throwable ignored) {}
        return out;
    }

    private static org.json.JSONObject roadObj(int c, int[] pts) throws Exception {
        JSONArray p = new JSONArray();
        for (int v : pts) p.put(v);
        org.json.JSONObject o = new org.json.JSONObject();
        o.put("c", c); o.put("p", p);
        return o;
    }

    private static byte[] httpGetShort(String u) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(4000); c.setReadTimeout(4000);
        InputStream in = c.getInputStream();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[2048]; int r;
        while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
        in.close(); c.disconnect();
        return bos.toByteArray();
    }

    private static String turnCn(String t) {
        if ("left".equals(t)) return "左转";
        if ("right".equals(t)) return "右转";
        if ("uturn".equals(t)) return "掉头";
        if ("arrive".equals(t)) return "到达";
        return "直行";
    }

    private static void updatePhoneIp() {
        long now = System.currentTimeMillis();
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            String fallback = "";
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (ni.isLoopback() || !ni.isUp()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (ni.getName() != null && ni.getName().startsWith("wlan")) { NavStore.phoneIpv4 = ip; return; }
                        if (fallback.length() == 0) fallback = ip;
                    }
                }
            }
            if (fallback.length() > 0) NavStore.phoneIpv4 = fallback;
        } catch (Throwable ignored) {}
    }

    @Override
    public void onDestroy() {
        if (activeInstance == this) activeInstance = null;
        NavStore.bridgeRunning = false;
        if (pushExec != null) pushExec.shutdownNow();
        // AI alert poller (sAiAlertExec) is process-wide static; intentionally keep running.
        if (loopCtrl != null) loopCtrl.shutdownNow();
        if (netExec != null) netExec.shutdownNow();
        try {
            LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm != null) lm.removeUpdates(locListener);
        } catch (Exception ignored) {}
        try { if (bleClient != null) { bleClient.shutdown(); bleClient = null; } } catch (Throwable ignored) {}
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) {}
        clearNavGuideNotif();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
