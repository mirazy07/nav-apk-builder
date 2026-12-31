package com.mirazy.navbridge;

/** 跨服务共享的最新状态（内存 volatile） */
public class NavStore {
    public static volatile String aiAlertDiag = "尚未拉取";
    
    // ===== v3.40 AI 对话镜像（BLE 0x29/0x2A 近场 + MQTT 远程都能收）=====
    public static final java.util.ArrayList<String[]> aiChatLog = new java.util.ArrayList<>(); // [role, text, time]
    public static long aiChatSeq = 0;          // 递增驱动 UI 刷新
    public static String aiEmotion = "";       // 最近表情
    public static String aiMqttTopic = "";     // 远程通道话题基串 navai/<mac>/<tok>
    public static String aiMqttDiag = "";      // 远程通道诊断
public static final String APP_VER = "3.40"; // 仅供内部日志识别，界面不展示版本号
    public static volatile String notifMediaTitle = "";
    public static volatile String notifMediaArtist = "";
    public static volatile long notifMediaTs = 0L;
    public static volatile String weatherSummary = "尚未拉取天气（默认 Open-Meteo 免 Key）";

    // 高德同步第二/第三数据源（无障碍读屏、车机版广播）
    public static volatile NavParser.Result screenNav = null;
    public static volatile long screenNavTs = 0L;
    public static volatile String screenRaw = "";
    public static volatile String screenDiag = "无障碍读屏未连接";
    public static volatile NavParser.Result carBcNav = null;
    public static volatile long carBcTs = 0L;
    public static volatile boolean mirrorScreenPreferred = true; // 无障碍前台读屏补充优先

    // 来电提醒（推副屏横幅）
    public static volatile boolean callShowEnabled = true;
    public static volatile String callBanner = ""; // 非空表示正在来电提示，内容为显示文字

    // SDK / 巡航 / 选路线面板状态
    public static volatile String sdkNavSummary = "SDK 引擎未开启";
    public static volatile boolean cruiseActive = false;
    public static volatile int routeCandCount = 0;
    public static volatile java.util.List<AmapNav.RoutePlan> candidates = new java.util.ArrayList<>();
    public static volatile int selectedCandIdx = 0;
    public static volatile String candDestName = "";
    public static volatile double candDestLonGcj = 0, candDestLatGcj = 0;
    public static volatile boolean sdkNavActive = false;
    public static volatile String sdkTurn = "straight";
    public static volatile int sdkDist = 0;
    public static volatile String sdkRoad = "";
    public static volatile String sdkEta = "";
    public static volatile int sdkRemainM = 0, sdkRemainS = 0, sdkLightCount = 0, sdkSpeedKmh = 0;
    public static volatile String lastPanelCmdMsg = "副屏选路指令：无";
    public static volatile String lastPoiResultText = "";

    // 高德通知监听诊断（供 APP 自检面板与镜像推送判断真实状态）
    public static volatile boolean listenerConnected = false;
    public static volatile long listenerConnectedTs = 0L;
    public static volatile boolean amapNotifPresent = false;
    public static volatile String mirrorDiag = "尚未抓取到地图导航通知";
    public static volatile String mirrorRaw = "";
    public static volatile String mirrorRawMeta = "";
    public static final java.util.ArrayDeque<String> mirrorRawHist = new java.util.ArrayDeque<String>();
    public static synchronized void recordMirrorRaw(String appName, String fullText, boolean ok, String verdict) {
        String t = fullText == null ? "" : fullText;
        if (t.length() > 800) t = t.substring(0, 800);
        mirrorRaw = t;
        String ts = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.CHINA).format(new java.util.Date());
        mirrorRawMeta = ts + " · " + appName + " · " + verdict;
        mirrorRawHist.addLast("[" + ts + " " + appName + " " + (ok ? "已解析" : "未解析") + "] " + verdict + "\n" + t);
        while (mirrorRawHist.size() > 5) mirrorRawHist.removeFirst();
    }
    public static synchronized java.util.List<String> snapshotMirrorRawHist() {
        return new java.util.ArrayList<String>(mirrorRawHist);
    }
    public static volatile int mirrorParseCount = 0;
    public static volatile String mapPreviewMsg = "尚未推送多边形地图预览";

    // 保留兼容字段（旧解析类引用，v2.0 主流程不依赖通知）
    public static volatile NavParser.Result latestNav = null;
    public static volatile long lastAnyNotifTs = 0L;
    public static volatile String lastNotifSummary = "";

    // 传输选择：ble（默认）/ wifi（备用）
    public static volatile String transport = "ble";

    // BLE 状态
    public static volatile boolean bleConnected = false;
    public static volatile boolean bleScanning = false;
    public static volatile int bleMtu = 23;
    public static volatile long bleLastHbTs = 0L;
    public static volatile long bleLastRxFrameTs = 0L;
    public static volatile String bleStatus = "未连接（点「扫描并连接副屏蓝牙」）";
    public static volatile String bleDeviceMac = "";

    // WiFi 状态
    public static volatile String lastBoardPing = "未测试";
    public static volatile String lastBoardStatusJson = "";

    // 导航会话与推送统计
    public static volatile boolean bridgeRunning = false;
    public static volatile boolean navSessionActive = false;
    public static volatile int pushOk = 0;
    public static volatile int pushFail = 0;
    public static volatile long lastPushMs = 0L;
    public static volatile String lastPushMsg = "尚未开始推送";
    public static volatile String navSummary = "尚未开始导航";

    // GPS
    public static volatile boolean hasGps = false;
    public static volatile double lat = 0.0;
    public static volatile double lon = 0.0;
    public static volatile float speedKmh = 0f;
    public static volatile float alt = 0f;
    public static volatile boolean hasAlt = false;
    public static volatile float hdg = 0f;
    public static volatile long lastGpsTs = 0L;
    public static volatile String gpsText = "尚未获取定位";
    public static volatile boolean appInForeground = false;
    public static boolean gpsFresh(long maxAgeMs) {
        long t = lastGpsTs;
        return hasGps && t > 0L && (System.currentTimeMillis() - t) < maxAgeMs;
    }

    public static volatile String lastAmapMsg = "高德接口：未请求";
    public static volatile String phoneIpv4 = "";

    // 当前媒体播放信息（由 MediaBridge 从系统 MediaSession 读取）
    public static volatile String musicTitle = "";
    public static volatile boolean notifPermGranted = false;
    public static volatile String musicArtist = "";
    public static volatile String musicLyric = "";
    public static volatile boolean musicPlaying = false;
    public static volatile android.graphics.Bitmap musicCover = null;
    public static volatile long musicTs = 0L;
    public static volatile long musicDurMs = 0L;
    public static volatile long musicPosMs = 0L;
    public static volatile long musicPosTs = 0L;
    public static volatile int musicVolPct = -1;
    public static volatile String musicPkg = "";
    // 通知栏兜底：部分音乐 App 不在 MediaSession 元数据给封面/歌词，但通知栏会带
    public static volatile android.graphics.Bitmap notifCover = null;
    public static volatile long notifCoverTs = 0L;
    public static volatile String notifLyric = "";
    public static volatile long notifLyricTs = 0L;

    // 测试模式截止时间（由电脑测试或内部调用使用）
    public static volatile boolean mirrorAmapEnabled = false;
    public static volatile long testModeUntil = 0L;

    /** 统一时长文案：>=60 分钟显示「X小时Y分」，不足 1 小时显示「Y分钟」 */
    public static String fmtDur(long durS) {
        long mins = Math.max(1, durS / 60);
        long hh = mins / 60, mm = mins % 60;
        return hh > 0 ? (hh + "小时" + mm + "分") : (mins + "分钟");
    }
}
