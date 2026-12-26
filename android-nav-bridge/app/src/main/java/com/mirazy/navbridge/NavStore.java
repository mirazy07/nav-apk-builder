package com.mirazy.navbridge;

/** 跨服务共享的最新状态（内存 volatile） */
public class NavStore {
    public static final String APP_VER = "3.11"; // 仅供内部日志识别，界面不展示版本号
    public static volatile String weatherSummary = "尚未拉取天气（默认 Open-Meteo 免 Key）";

    // 高德通知监听诊断（供 APP 自检面板与镜像推送判断真实状态）
    public static volatile boolean listenerConnected = false;
    public static volatile long listenerConnectedTs = 0L;
    public static volatile boolean amapNotifPresent = false;
    public static volatile String mirrorDiag = "尚未抓取到地图导航通知";
    public static volatile String mirrorRaw = "";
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

    public static volatile String lastAmapMsg = "高德接口：未请求";
    public static volatile String phoneIpv4 = "";

    // 当前媒体播放信息（由 MediaBridge 从系统 MediaSession 读取）
    public static volatile String musicTitle = "";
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
}
