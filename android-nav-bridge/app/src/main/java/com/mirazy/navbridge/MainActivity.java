package com.mirazy.navbridge;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Proxy;
import java.net.URL;
import java.net.URLEncoder;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private SharedPreferences sp;
    private TextView wHeaderChip;
    private EditText ipInput, keyInput, destInput, qwHostInput, qwKeyInput;
    private Button btnAutoMpp;
    private LinearLayout poisBox;
    private TextView statusText, selectedPoiText;
    private Button btnBle, btnWifi, btnBike, btnCar, btnWalk, btnMotor, btnMirror;
    private TextView mirrorDiagText;
    private UiKit.MarioDashView marioDash;

    private String mode = "car";
    private LinearLayout root0, root1, root2, cDev;
    private LinearLayout aiAlertCard;
    private TextView aiAlertTitle, aiAlertBody;
    private long aiAlertDismissedSeq = 0L;
    private long aiAlertBuiltSeq = -1L;
    private ScrollView sv0, sv1, sv2;
    private View[] tabPills = new View[3];
    private TextView[] tabLabels = new TextView[3];
    private SettingWidgets.TabIconView[] tabIcons = new SettingWidgets.TabIconView[3];
    private int currentTab = 0;
    private View[] themeCards = new View[12];
    private TextView briValueLbl;
    private SeekBar briSeek;
    private final Runnable cfgPushDebounced = new Runnable() {
        @Override public void run() {
            sendServiceAction(BridgeService.ACTION_PUSH_CFG, null, false);
        }
    };
    private AmapNav.Poi selectedPoi = null;
    private AmapShare.Route shareRoute = null;
    private volatile boolean busy = false;

    // 电子徽章（StopWatch 风格 6 槽位）：APP 端选图、Zoom、背景色、拖动位置烘进 240x240 JPEG 再上传
    private static final int REQ_BADGE_IMG = 7201;
    private Bitmap badgeSrcBitmap = null;
    private Bitmap badgeCanvasBmp = null;
    private Canvas badgeCanvas = null;
    private ImageView badgePreviewIv = null;
    private TextView badgeZoomLbl = null, badgeInfo = null, badgeUploadBtn = null;
    private TextView badgeFileName = null;
    private Bitmap badgeRoundBmp = null;
    private final Button[] badgeSlotBtns = new Button[6];
    private final Button[] badgeBgBtns = new Button[8];
    private int badgeSlot = 1;       // 1..6
    private int badgeZoomPct = 100;  // 50..220
    private float badgePanX = 0f, badgePanY = 0f;
    private int badgeBgColor = Color.rgb(16, 20, 28);
    private int badgeMask = 0;
    private boolean badgeSd = false, badgeUploading = false, badgeSlideOn = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // StopWatch 借鉴扩展卡片（内嵌地图 / 多候选路线 / 巡航与镜像 / 收音机播客 / 来电与轨迹）
    private com.amap.api.maps.MapView sdkMapView = null;
    private com.amap.api.maps.AMap sdkAMap = null;
    private EditText extraDestInput, sdkKeyInput, rssInput, mp3UrlInput;
    private LinearLayout extraPoiBox, candListBox, rideListBox;
    private TextView candSummaryText, sdkEngineText, mirrorExtraText, radioPodStatusText, callRideStatusText, mapHintText;
    private Button btnCandModeCar, btnCandModeBike, btnCandModeWalk, btnCallToggle, btnRideToggle, btnCruiseToggle;
    private String extraCandMode = "car";
    private boolean hasSelDest = false;
    private double selDestLonGcj = 0, selDestLatGcj = 0;
    private String selDestName = "";

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
            refreshStopWatchExtrasStatus();
            uiHandler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        sp = getSharedPreferences("navbridge", MODE_PRIVATE);
        mode = sp.getString("mode", "car");
        // v3.8 起面向驾车用户：旧版本默认保存的 bike/motor 一次性迁移为 car（用户手动再选其他模式仍尊重）
        if (!sp.getBoolean("mode_car_v38", false)) {
            mode = "car";
            sp.edit().putString("mode", "car").putBoolean("mode_car_v38", true).apply();
        }
        NavStore.mirrorAmapEnabled = sp.getBoolean("mirror_amap", false);

        // StopWatch 风格固定底部三 Tab 壳：上方 3 个独立 ScrollView 保留各自滚动位置，下方固定三 Tab 栏
        FrameLayout worldRoot = new FrameLayout(this);
        worldRoot.addView(new UiKit.MarioBgView(this), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(Color.TRANSPARENT);
        FrameLayout pageBox = new FrameLayout(this);
        shell.addView(pageBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        makeTabPage(pageBox, 0);
        makeTabPage(pageBox, 1);
        makeTabPage(pageBox, 2);
        sv1.setVisibility(View.GONE);
        sv2.setVisibility(View.GONE);

        View hair = new View(this);
        hair.setBackgroundColor(0xFF43B01B);
        shell.addView(hair, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setGravity(Gravity.CENTER_VERTICAL);
        tabBar.setBackgroundColor(0xFF2A1608);
        tabBar.setPadding(dp(10), dp(7), dp(10), dp(10));
        String[] tabNames = {"闯关导航", "副屏道具", "高德与地图"};
        for (int ti = 0; ti < 3; ti++) {
            final int idx = ti;
            LinearLayout pill = new LinearLayout(this);
            pill.setOrientation(LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER);
            pill.setPadding(dp(4), dp(11), dp(4), dp(11));
            pill.setClickable(true);
            SettingWidgets.TabIconView icon = new SettingWidgets.TabIconView(this, ti);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(19), dp(19));
            ilp.rightMargin = dp(5);
            icon.setLayoutParams(ilp);
            pill.addView(icon);
            TextView lbl = new TextView(this);
            lbl.setText(tabNames[ti]);
            lbl.setTextSize(13);
            lbl.setTypeface(UiKit.font(true));
            pill.addView(lbl);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            plp.leftMargin = dp(3);
            plp.rightMargin = dp(3);
            tabBar.addView(pill, plp);
            tabPills[ti] = pill;
            tabLabels[ti] = lbl;
            tabIcons[ti] = icon;
            pill.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { selectTab(idx); }
            });
        }
        shell.addView(tabBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        worldRoot.addView(shell, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(worldRoot);
        try {
            getWindow().setStatusBarColor(0xFFB51E1A);
            getWindow().setNavigationBarColor(0xFF2A1608);
        } catch (Throwable ignored) {}

        LinearLayout root = root0;

        // 顶部超级马里奥场景头图（红帽横幅 + 右侧水管/问号砖/金币，绝不显示版本号）
        FrameLayout headerBox = new FrameLayout(this);
        headerBox.setMinimumHeight(dp(156));
        headerBox.setPadding(dp(16), dp(14), dp(16), dp(16));
        LinearLayout.LayoutParams hblp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hblp.leftMargin = dp(2); hblp.rightMargin = dp(4); hblp.bottomMargin = dp(4);
        headerBox.setLayoutParams(hblp);
        root.addView(headerBox);

        // AI 任务提醒反推卡片：副屏收到待确认/完成时，APP 首页同步显示橙色/绿色醒目卡
        aiAlertCard = new LinearLayout(this);
        aiAlertCard.setOrientation(LinearLayout.VERTICAL);
        aiAlertCard.setPadding(dp(14), dp(11), dp(14), dp(11));
        aiAlertCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        acLp.leftMargin = dp(2); acLp.rightMargin = dp(4); acLp.topMargin = dp(4); acLp.bottomMargin = dp(8);
        aiAlertCard.setLayoutParams(acLp);
        aiAlertTitle = new TextView(this);
        aiAlertTitle.setTextSize(16.5f);
        aiAlertTitle.setTypeface(UiKit.font(true));
        aiAlertCard.addView(aiAlertTitle);
        aiAlertBody = new TextView(this);
        aiAlertBody.setTextSize(13.5f);
        aiAlertBody.setTextColor(Color.rgb(40, 44, 52));
        aiAlertBody.setPadding(0, dp(5), 0, dp(4));
        aiAlertCard.addView(aiAlertBody);
        LinearLayout acRow = new LinearLayout(this);
        acRow.setGravity(Gravity.END);
        Button bAcOk = mkBtn("知道了", Color.rgb(80, 90, 105), 12);
        acRow.addView(bAcOk, new LinearLayout.LayoutParams(dp(104), ViewGroup.LayoutParams.WRAP_CONTENT));
        aiAlertCard.addView(acRow);
        bAcOk.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                aiAlertDismissedSeq = BridgeService.aiAlertCardSeq;
                aiAlertCard.setVisibility(View.GONE);
                try {
                    android.app.NotificationManager nmgr = (android.app.NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nmgr != null) { nmgr.cancel(4101); nmgr.cancel(4102); }
                } catch (Throwable ignored) {}
            }
        });
        root.addView(aiAlertCard);
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                try { updateAiAlertCard(); } catch (Throwable ignored) {}
                if (!isFinishing()) uiHandler.postDelayed(this, 850L);
            }
        }, 1200L);
        UiKit.MarioHeaderView headerArt = new UiKit.MarioHeaderView(this);
        headerBox.addView(headerArt, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.rightMargin = dp(140);
        hlp.leftMargin = dp(72);
        headerBox.addView(header, hlp);

        // APP 内左上角：马里奥头像（桌面 ic_launcher 与状态栏通知 ic_stat_nav 同为马里奥）
        try {
            ImageView marioAv = new ImageView(this);
            marioAv.setImageResource(R.drawable.mario_avatar);
            marioAv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            marioAv.setBackground(UiKit.shapeStroke(UiKit.COIN_GOLD, 0xFF5A1108, dp(14), 2));
            marioAv.setClipToOutline(true);
            marioAv.setPadding(dp(2), dp(2), dp(2), dp(2));
            FrameLayout.LayoutParams malp = new FrameLayout.LayoutParams(dp(62), dp(62));
            malp.leftMargin = dp(0);
            malp.topMargin = dp(8);
            marioAv.setLayoutParams(malp);
            headerBox.addView(marioAv);
        } catch (Throwable ignored) {}

        TextView badgeM = new TextView(this);
        badgeM.setText("★ 超级马里奥 ★");
        badgeM.setTextSize(12);
        badgeM.setTypeface(UiKit.font(true));
        badgeM.setTextColor(UiKit.COIN_GOLD);
        header.addView(badgeM);

        TextView title = new TextView(this);
        title.setText("探路先锋");
        title.setTextSize(25);
        title.setTypeface(UiKit.font(true));
        title.setTextColor(Color.WHITE);
        title.setShadowLayer(3, 2, 2, 0xFF5A1108);
        header.addView(title);

        TextView sub = new TextView(this);
        sub.setText("高德同步 · 3D立体地图 · AI用量");
        sub.setTextSize(11.5f);
        sub.setTypeface(UiKit.font(false));
        sub.setTextColor(0xFFFFE8B3);
        sub.setPadding(0, dp(4), 0, 0);
        attachDevTap(sub);
        header.addView(sub);

        wHeaderChip = new TextView(this);
        wHeaderChip.setText("  天气同步中…  ");
        wHeaderChip.setTextSize(12);
        wHeaderChip.setTypeface(UiKit.font(true));
        wHeaderChip.setTextColor(UiKit.TEXT_HI);
        wHeaderChip.setBackground(UiKit.shapeStroke(UiKit.COIN_GOLD, UiKit.INK_BORDER, dp(8), 2));
        wHeaderChip.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams wclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wclp.topMargin = dp(8);
        wclp.rightMargin = dp(4);
        header.addView(wHeaderChip, wclp);
        UiKit.enter(headerBox, 0);

        // ① 通道与副屏连接
        LinearLayout c1 = UiKit.card(this, root, "连接副屏 · 默认蓝牙直推", 1);

        LinearLayout chRow = new LinearLayout(this);
        chRow.setOrientation(LinearLayout.HORIZONTAL);
        btnBle = mkBtn("蓝牙 BLE（主用）", UiKit.ACCENT, 14);
        btnWifi = mkBtn("WiFi（备用）", UiKit.GLASS, 14);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        half.rightMargin = dp(6);
        chRow.addView(btnBle, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        half2.leftMargin = dp(6);
        chRow.addView(btnWifi, half2);
        c1.addView(chRow);

        btnBle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setTransport("ble"); }
        });
        btnWifi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setTransport("wifi"); }
        });

        LinearLayout btRow = new LinearLayout(this);
        btRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bScan = mkBtn("扫描并连接副屏蓝牙", UiKit.GLASS, 14);
        LinearLayout.LayoutParams br1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2);
        br1.rightMargin = dp(6);
        btRow.addView(bScan, br1);
        Button bDisc = mkBtn("断开蓝牙", UiKit.GLASS, 14);
        btRow.addView(bDisc, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c1.addView(btRow);

        bScan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startBleFlow(); }
        });
        bDisc.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendServiceAction(BridgeService.ACTION_DISCONNECT_BT, null, false); }
        });

        LinearLayout ipRow = new LinearLayout(this);
        ipRow.setOrientation(LinearLayout.HORIZONTAL);
        ipRow.setGravity(Gravity.CENTER_VERTICAL);
        ipInput = UiKit.input(this, "WiFi 备用时的副屏 IP", sp.getString("board_ip", "192.168.88.181"));
        ipInput.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ipRow.addView(ipInput);
        Button bPing = mkBtn("测副屏 WiFi", UiKit.ACCENT, 14);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.leftMargin = dp(8);
        plp.topMargin = 0;
        bPing.setLayoutParams(plp);
        ipRow.addView(bPing);
        c1.addView(ipRow);
        bPing.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pingBoardStatus(); }
        });

        // 金币仪表盘：四宫格像素徽章实时展示副屏通道 / GPS / 高德监听 / 推送帧数
        LinearLayout cDash = UiKit.card(this, root, "金币仪表 · 实时状态面板", 2);
        marioDash = new UiKit.MarioDashView(this);
        cDash.addView(marioDash);
        cDash.addView(UiKit.hint(this, "金币提示：第一次使用请依次点「扫描并连接副屏蓝牙」→「开始导航」；想直接镜像高德 App 导航就开启下方的「高德App同步」。"));

        // ② 高德 Key（归入「导航设置」Tab）
        root = root2;
        pageHeaderWithDev(root, "导航设置", "高德算路 Key · 地图画布 · 三页天气 · 图层与走过路线");
        LinearLayout c2 = UiKit.card(this, root, "高德 Web 服务 Key · 仅存本机", 2);
        keyInput = UiKit.input(this, "粘贴 Key（32位字符）", sp.getString("amap_key", ""));
        c2.addView(keyInput);

        LinearLayout kRow = new LinearLayout(this);
        Button bSaveKey = mkBtn("保存 Key", UiKit.GLASS, 14);
        kRow.addView(bSaveKey);
        kRow.addView(mkBtn("权限与省电设置", UiKit.GLASS, 14), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View permBtn = kRow.getChildAt(1);
        permBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openPermAndBattery(); }
        });
        LinearLayout.LayoutParams ksp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        ksp.leftMargin = dp(8);
        kRow.getChildAt(0).setLayoutParams(ksp);
        bSaveKey.setLayoutParams(ksp);
        c2.addView(kRow);
        bSaveKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString("amap_key", keyInput.getText().toString().trim()).apply();
                Toast.makeText(MainActivity.this, "Key 已保存到本机", Toast.LENGTH_SHORT).show();
            }
        });

        c2.addView(UiKit.hint(this, "免费申请：电脑打开 lbs.amap.com → 控制台 → 应用管理 → 创建应用 → 添加 Key → 服务平台选「Web服务」。注意不要选成「Web端(JS API)」或「Android平台」。"));

        // ③ 目的地与开始导航（归入「导航」Tab）
        root = root0;
        LinearLayout c3 = UiKit.card(this, root, "一键导航 · 高德算路推副屏", 3);
        LinearLayout mRow = new LinearLayout(this);
        btnCar = mkBtn("驾车", UiKit.GLASS, 13);
        btnWalk = mkBtn("步行", UiKit.GLASS, 13);
        btnBike = mkBtn("骑行", UiKit.GLASS, 13);
        btnMotor = mkBtn("摩托", UiKit.GLASS, 13);
        mRow.addView(btnCar, weightLp());
        mRow.addView(btnWalk, weightLp());
        mRow.addView(btnBike, weightLp());
        mRow.addView(btnMotor, weightLp());
        c3.addView(mRow);
        c3.addView(UiKit.hint(this, "默认驾车优先；算路失败可自动降级摩托/自行车，也可点上方手动指定出行方式。"));
        btnBike.setVisibility(View.VISIBLE);
        btnMotor.setVisibility(View.VISIBLE);
        refreshModeButtons();
        btnBike.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMode("bike"); } });
        btnCar.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMode("car"); } });
        btnWalk.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMode("walk"); } });
        btnMotor.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { setMode("motor"); } });

        btnMirror = mkBtn("", UiKit.GLASS, 14);
        btnMirror.setLayoutParams(fullLp());
        c3.addView(btnMirror);
        refreshMirrorBtn();
        btnMirror.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMirrorAmap(!NavStore.mirrorAmapEnabled); }
        });

        // 高德 App 同步「补给站」自检面板：四步状态 + 一键修复 + 离线格式自检
        LinearLayout mirrorBox = new LinearLayout(this);
        mirrorBox.setOrientation(LinearLayout.VERTICAL);
        mirrorBox.setBackground(UiKit.shapeStroke(0xFFFFFBEB, UiKit.BORDER, dp(8), 2));
        mirrorBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams mbl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbl.topMargin = dp(10); mbl.rightMargin = dp(3);
        mirrorBox.setLayoutParams(mbl);
        c3.addView(mirrorBox);

        mirrorDiagText = new TextView(this);
        mirrorDiagText.setTextSize(11.5f);
        mirrorDiagText.setTypeface(UiKit.font(false));
        mirrorDiagText.setTextColor(UiKit.TEXT_HI);
        mirrorDiagText.setLineSpacing(0, 1.3f);
        mirrorBox.addView(mirrorDiagText);

        LinearLayout mrRow1 = new LinearLayout(this);
        Button bFixMirror = mkBtn("一键修复同步", UiKit.GREEN, 13);
        Button bReadNow = mkBtn("读取当前高德通知", UiKit.GLASS, 13);
        mrRow1.addView(bFixMirror, weightLp());
        mrRow1.addView(bReadNow, weightLp());
        mirrorBox.addView(mrRow1);
        bFixMirror.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { repairMirrorSync(); }
        });
        bReadNow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean conn = NavNotificationListener.rebindAndScan(MainActivity.this);
                NavStore.amapNotifPresent = NavNotificationListener.pollAmapNotifPresent();
                refreshStatus();
                toast((conn ? "监听服务在线：" : "已请求系统重新绑定监听服务：") + NavStore.mirrorDiag);
            }
        });
        Button bSelfTest = mkBtn("离线解析自检（9种高德格式 + 广告过滤）", UiKit.COIN_GOLD, 13);
        bSelfTest.setLayoutParams(fullLp());
        mirrorBox.addView(bSelfTest);
        bSelfTest.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String rep = NavParser.selfTestReport();
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("? 高德通知解析自检")
                        .setMessage(rep + "\n若全部通过但仍抓不到高德，请用「读取当前高德通知」看是否被系统拦截或通知未开启。")
                        .setPositiveButton("知道了", null)
                        .show();
            }
        });

        LinearLayout dRow = new LinearLayout(this);
        dRow.setOrientation(LinearLayout.HORIZONTAL);
        dRow.setGravity(Gravity.CENTER_VERTICAL);
        destInput = UiKit.input(this, "目的地名称，如：广州塔", "");
        dRow.addView(destInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button bSearch = mkBtn("搜索地点", UiKit.ACCENT, 14);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.leftMargin = dp(8);
        bSearch.setLayoutParams(slp);
        dRow.addView(bSearch);
        c3.addView(dRow);
        bSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchPoiAsync(); }
        });

        Button bShare = mkBtn("粘贴高德路线分享 → 映射到副屏", UiKit.ACCENT, 14);
        bShare.setLayoutParams(fullLp());
        c3.addView(bShare);
        bShare.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { promptAmapShare(); }
        });

        selectedPoiText = new TextView(this);
        selectedPoiText.setTextSize(14);
        selectedPoiText.setTypeface(UiKit.font(true));
        selectedPoiText.setTextColor(UiKit.GREEN);
        selectedPoiText.setPadding(0, dp(6), 0, dp(2));
        c3.addView(selectedPoiText);

        poisBox = new LinearLayout(this);
        poisBox.setOrientation(LinearLayout.VERTICAL);
        c3.addView(poisBox);

        Button bAmapApp = mkBtn("一键用高德 App 导航（拉起高德并同步副屏）", Color.rgb(22, 132, 232), 15);
        bAmapApp.setLayoutParams(fullLp());
        c3.addView(bAmapApp);
        Button bAmapPlan = mkBtn("高德路线预览（带起终点/模式反推到高德选路）", Color.rgb(34, 156, 128), 14);
        bAmapPlan.setLayoutParams(fullLp());
        c3.addView(bAmapPlan);
        bAmapPlan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapInternal(true); }
        });
        bAmapApp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapAppDirect(); }
        });

        Button bStart = mkBtn("开始导航（彩色地图 + 转向 + 温度海拔）", Color.rgb(26, 127, 75), 16);
        bStart.setLayoutParams(fullLp());
        c3.addView(bStart);
        bStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startNavAsync(); }
        });

        Button bStop = mkBtn("结束导航（副屏回横屏桌面）", Color.rgb(176, 48, 44), 14);
        bStop.setLayoutParams(fullLp());
        c3.addView(bStop);
        bStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NavStore.mirrorAmapEnabled = false;
                sp.edit().putBoolean("mirror_amap", false).apply();
                refreshMirrorBtn();
                sendServiceAction(BridgeService.ACTION_STOP_SESSION, null, false);
                Toast.makeText(MainActivity.this, "已结束导航，副屏退回横屏桌面", Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout quickRow = new LinearLayout(this);
        Button bPush3D = mkBtn("推周边3D立体地图", UiKit.ACCENT, 13);
        Button bOpenAi = mkBtn("副屏打开AI用量监控", UiKit.GREEN, 13);
        quickRow.addView(bPush3D, weightLp());
        quickRow.addView(bOpenAi, weightLp());
        c3.addView(quickRow);
        bPush3D.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendServiceAction(BridgeService.ACTION_PUSH_MAP_NOW, null, true);
                toast("正在拉取周边道路与建筑多边形（最多22栋立体楼块）推送副屏，看「离线演示」也可立即验看");
            }
        });
        bOpenAi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openBoardHttp("/applaunch?id=5", "已请求副屏打开 AI/Agent 用量监控页（电脑需运行 8765 桥接）");
            }
        });

        // ④ 地图画布增强（真实水系/绿地/建筑多边形 + 随速缩放）
        root = root2;
        LinearLayout cMap = UiKit.card(this, root, "地图画布增强 · 彩色多边形与比例尺", 4);
        btnAutoMpp = mkBtn("", UiKit.ACCENT, 14);
        btnAutoMpp.setLayoutParams(fullLp());
        cMap.addView(btnAutoMpp);
        refreshAutoMppBtn();
        btnAutoMpp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !sp.getBoolean("auto_mpp", true);
                sp.edit().putBoolean("auto_mpp", on).apply();
                refreshAutoMppBtn();
                toast(on ? "已开启随车速自动缩放比例尺" : "已固定为 2.2 m/px 比例尺");
            }
        });

        LinearLayout mapBtnRow = new LinearLayout(this);
        Button bMapNow = mkBtn("推周边真实彩色地图", UiKit.ACCENT, 13);
        Button bMapDemo = mkBtn("离线演示彩色地图", UiKit.GLASS, 13);
        mapBtnRow.addView(bMapNow, weightLp());
        mapBtnRow.addView(bMapDemo, weightLp());
        cMap.addView(mapBtnRow);
        bMapNow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendServiceAction(BridgeService.ACTION_PUSH_MAP_NOW, null, true);
                toast("正在拉取周边 OSM 水系/绿地/建筑并推送（约3秒），副屏将切到彩色地图页");
            }
        });
        bMapDemo.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendServiceAction(BridgeService.ACTION_DEMO_MAP, null, true);
                toast("已下发离线彩色演示地图，副屏立刻显示色块与路线");
            }
        });
        cMap.addView(UiKit.hint(this, "地图保留水系蓝、公园绿、建筑灰、分级道路与发光路线，并跟随板端 8 套主题换色。点「离线演示彩色地图」可在家里无导航时立即验看效果。红绿灯图标需高德 Android SDK 位图渲染，当前矢量通道不含红绿灯点位。"));

        // ⑤ 天气 · 短时降水 · AQI · 官方预警
        LinearLayout cW = UiKit.card(this, root, "天气与空气质量 · 三页天气屏", 5);
        qwHostInput = UiKit.input(this, "和风 API Host（选填，如 xxxx.re.qweatherapi.com）", sp.getString("qw_host", ""));
        qwKeyInput = UiKit.input(this, "和风 API Key（选填，不填则用免费 Open-Meteo 全量天气）", sp.getString("qw_key", ""));
        cW.addView(qwHostInput);
        cW.addView(qwKeyInput);

        LinearLayout wSaveRow = new LinearLayout(this);
        Button bSaveQw = mkBtn("保存和风配置", UiKit.GLASS, 14);
        Button bRefreshW = mkBtn("立即拉取天气并推副屏", UiKit.GREEN, 14);
        wSaveRow.addView(bSaveQw, weightLp());
        wSaveRow.addView(bRefreshW, weightLp());
        cW.addView(wSaveRow);
        bSaveQw.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString("qw_host", qwHostInput.getText().toString().trim())
                        .putString("qw_key", qwKeyInput.getText().toString().trim()).apply();
                toast("和风配置已保存到本机");
            }
        });
        bRefreshW.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sendServiceAction(BridgeService.ACTION_REFRESH_WEATHER, null, true);
                WeatherBridge.requestRefresh(MainActivity.this, true);
                toast("正在拉取温度/湿度/风/未来5小时/短时降水/AQI 并推送副屏…");
            }
        });

        LinearLayout wOpenRow = new LinearLayout(this);
        Button bOpenW = mkBtn("打开副屏天气页", UiKit.ACCENT, 14);
        Button bCloseW = mkBtn("退回副屏桌面", UiKit.GLASS, 14);
        wOpenRow.addView(bOpenW, weightLp());
        wOpenRow.addView(bCloseW, weightLp());
        cW.addView(wOpenRow);
        bOpenW.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendServiceAction(BridgeService.ACTION_OPEN_WEATHER, null, true); }
        });
        bCloseW.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendServiceAction(BridgeService.ACTION_CLOSE_WEATHER, null, true); }
        });
        cW.addView(UiKit.hint(this, "不填任何 Key 也有完整天气：Open-Meteo 免 Key 提供温湿度、风向风力、体感、高低温、未来5小时逐小时预报、15~60分钟短时降水与 AQI。填和风 Host+Key 后额外叠加官方气象预警。板端操作：桌面下滑（或点这里打开天气页）进入，轻点屏幕在「天气主页 → 降水+AQI → 官方预警」三页循环切换，下滑或点「桌面」返回。"));

        // ⑥ 音乐显示与遥控 + 副屏显示配置（归入「副屏设置」Tab）
        root = root1;
        pageHeaderWithDev(root, "副屏设置", "亮度 · 12 套主题色块 · 地图图层 · 走过路线 · 音乐遥控（只借鉴交互，保留曜石黑微光风格）");
        buildBoardConfigCard();
        LinearLayout cMu = UiKit.card(this, root, "音乐遥控 · 副屏只显示与遥控，喇叭不放歌", 6);
        Button bMusicPerm = mkBtn("开启音乐读取权限（通知使用权，听歌名封面必开）", UiKit.ACCENT, 14);
        bMusicPerm.setLayoutParams(fullLp());
        cMu.addView(bMusicPerm);
        bMusicPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openNotifAccessSettings(); }
        });

        Button bMusicTest = mkBtn("立即读取手机当前歌曲（自测歌名封面歌词）", UiKit.GREEN, 14);
        bMusicTest.setLayoutParams(fullLp());
        cMu.addView(bMusicTest);
        bMusicTest.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MediaBridge.refresh(MainActivity.this, new android.content.ComponentName(MainActivity.this, NavNotificationListener.class));
                if (NavStore.musicTitle.length() > 0) {
                    toast("读到歌曲：" + NavStore.musicTitle + " - " + NavStore.musicArtist + (NavStore.musicPlaying ? "（播放中）" : "（暂停）"));
                } else {
                    toast("未读到歌曲：" + MediaBridge.lastDiag);
                }
                refreshStatus();
            }
        });

        Button bMusicPushWake = mkBtn("推送当前歌曲到副屏并强制唤醒音乐页", Color.rgb(22,132,232), 14);
        bMusicPushWake.setLayoutParams(fullLp());
        cMu.addView(bMusicPushWake);
        bMusicPushWake.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MediaBridge.refresh(MainActivity.this, new android.content.ComponentName(MainActivity.this, NavNotificationListener.class));
                BridgeService.pushMusicOverWifiNow(MainActivity.this, true);
                BridgeService.ensureServiceAwake(MainActivity.this);
                if (NavStore.musicTitle.length() > 0) {
                    toast("正在推送到副屏并唤醒：" + NavStore.musicTitle + "\n" + BridgeService.lastMusicWifiDiag);
                } else {
                    toast("暂未读到歌曲名：" + MediaBridge.lastDiag + "\n若手机正在放歌，请先开启「通知使用权」或打开一次音乐App");
                }
            }
        });

        LinearLayout muCtlRow = new LinearLayout(this);
        Button bPrev = mkBtn("上一首", UiKit.GLASS, 13);
        Button bTog = mkBtn("播放/暂停", UiKit.ACCENT, 13);
        Button bNext = mkBtn("下一首", UiKit.GLASS, 13);
        muCtlRow.addView(bPrev, weightLp());
        muCtlRow.addView(bTog, weightLp());
        muCtlRow.addView(bNext, weightLp());
        cMu.addView(muCtlRow);
        bPrev.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_PREV); } });
        bTog.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_TOGGLE); } });
        bNext.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_NEXT); } });

        Button bOpenPlayer = mkBtn("拉起手机当前音乐 App（副屏点封面也可触发）", UiKit.GLASS, 13);
        bOpenPlayer.setLayoutParams(fullLp());
        cMu.addView(bOpenPlayer);
        bOpenPlayer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_OPEN_APP); }
        });
        LinearLayout volRow = new LinearLayout(this);
        Button bVolDown = mkBtn("音量 -（调手机）", UiKit.GLASS, 13);
        Button bVolUp = mkBtn("音量 +（调手机）", UiKit.GLASS, 13);
        volRow.addView(bVolDown, weightLp());
        volRow.addView(bVolUp, weightLp());
        cMu.addView(volRow);
        bVolDown.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_VOL_DOWN); } });
        bVolUp.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_VOL_UP); } });
        cMu.addView(UiKit.hint(this, "音乐只从手机或车载蓝牙发声，副屏喇叭不外放歌曲（避免小喇叭音质差）。副屏只同步显示封面/歌名/歌手/歌词/进度并遥控：三个圆钮上一首/播放暂停/下一首，左右滑封面切歌，点封面播放暂停，点歌名/歌手反向拉起手机播放器；音量 +/- 与底部音量条直接调「手机媒体音量」，副屏弹出中央毛玻璃音量表盘。歌词来自媒体会话或通知栏歌词行（QQ音乐/网易云可在设置里开启「通知栏歌词」）。"));

        // ⑦ 实时运行状态
        LinearLayout cSt = UiKit.card(this, root, "实时运行状态", 7);
        statusText = new TextView(this);
        statusText.setTextSize(12.5f);
        statusText.setTypeface(UiKit.font(false));
        statusText.setLineSpacing(0, 1.25f);
        statusText.setTextColor(UiKit.TEXT_MID);
        statusText.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
        statusText.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusText.setLayoutParams(fullLp());
        cSt.addView(statusText);

        // 开发者选项卡（连点任意页面副标题 5 次显隐）
        root = root2;
        cDev = UiKit.card(this, root, "开发者选项 · 诊断与调试", 9);
        cDev.addView(UiKit.hint(this, "此卡默认隐藏：在 2 秒内连续点击页面副标题 5 次即可切换显示/隐藏。"));
        Button bDiagBle = mkBtn("测试板端 /status（HTTP 直连）", UiKit.GLASS, 13);
        bDiagBle.setLayoutParams(fullLp());
        cDev.addView(bDiagBle);
        bDiagBle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pingBoardStatus(); }
        });
        Button bCopyDiag = mkBtn("复制完整诊断信息到剪贴板", UiKit.ACCENT, 13);
        bCopyDiag.setLayoutParams(fullLp());
        cDev.addView(bCopyDiag);
        bCopyDiag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                refreshStatus();
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("nav_diag", statusText.getText().toString()
                            + "\nBLE MTU=" + NavStore.bleMtu + " transport=" + NavStore.transport));
                    toast("已复制诊断信息到剪贴板");
                }
            }
        });
        if (sp.getBoolean("dev_mode", false)) cDev.setVisibility(View.VISIBLE);
        else cDev.setVisibility(View.GONE);

        NavStore.callShowEnabled = sp.getBoolean("call_show", true);
        buildStopWatchExtras();
        selectTab(0);
        requestPermissionsIfNeeded();
        setTransport(sp.getString("transport", "ble"));
        sendServiceAction(BridgeService.ACTION_REFRESH_WEATHER, null, true);
        Intent in = getIntent();
        if (in != null && Intent.ACTION_SEND.equals(in.getAction())) {
            String shared = in.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && shared.length() > 0) { selectTab(0); applyShare(shared); }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && shared.length() > 0) { selectTab(0); applyShare(shared); }
        }
        if (intent != null && intent.getBooleanExtra("open_plan", false)) {
            selectTab(0);
            if (sv0 != null) sv0.post(new Runnable() {
                @Override public void run() { if (sv0 != null) sv0.fullScroll(View.FOCUS_UP); }
            });
            if (destInput != null) destInput.post(new Runnable() {
                @Override public void run() {
                    if (destInput != null) { destInput.requestFocus(); destInput.setSelection(destInput.getText().length()); }
                }
            });
            toast("请在手机选择目的地与路线，选定后自动推副屏");
        }
    }

    private LinearLayout.LayoutParams weightLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        return lp;
    }

    private TextView sectionTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTypeface(UiKit.font(true));
        t.setTextColor(UiKit.ICE);
        t.setPadding(0, dp(14), 0, dp(2));
        return t;
    }

    private LinearLayout.LayoutParams fullLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        return lp;
    }

    private void refreshAutoMppBtn() {
        if (btnAutoMpp == null) return;
        boolean on = sp.getBoolean("auto_mpp", true);
        recolorButton(btnAutoMpp, on ? "随车速自动缩放比例尺：开（车速越快视野越广）" : "随车速自动缩放比例尺：关（固定 2.2 m/px）",
                on ? UiKit.ACCENT : UiKit.GLASS);
    }

    private void testMusicCmd(int cmd) {
        MediaBridge.sendCommand(MainActivity.this,
                new android.content.ComponentName(MainActivity.this, NavNotificationListener.class), cmd);
        refreshStatus();
    }

    private Button mkBtn(String text, int color, int textSize) {
        return UiKit.button(this, text, UiKit.toneOf(color), textSize);
    }

    private void recolorButton(Button b, String text, int color) {
        if (b == null) return;
        UiKit.styleButton(b, text, UiKit.toneOf(color), this);
    }

    private void setTransport(String tr) {
        NavStore.transport = tr;
        sp.edit().putString("transport", tr).apply();
        recolorButton(btnBle, "蓝牙 BLE（主用）", "ble".equals(tr) ? Color.rgb(31, 111, 235) : Color.rgb(150, 158, 170));
        recolorButton(btnWifi, "WiFi（备用）", "wifi".equals(tr) ? Color.rgb(31, 111, 235) : Color.rgb(150, 158, 170));
        sendServiceAction(BridgeService.ACTION_SET_TRANSPORT, tr, false);
    }

    /** 一键通过高德地图 App 导航：优先候选目的地精确坐标，其次选中路线终点，再次关键词拉起；自动开启副屏镜像同步 */
    private void launchAmapAppDirect() {
        launchAmapInternal(false);
    }

    private void launchAmapInternal(boolean routePreview) {
        try {
            double lat = NavStore.candDestLatGcj, lon = NavStore.candDestLonGcj;
            boolean isGcj = true;
            String name = destInput != null ? destInput.getText().toString().trim() : "";
            if (name.length() == 0 && selectedPoiText != null) name = selectedPoiText.getText().toString().trim();
            if (lat == 0 || lon == 0) {
                java.util.List<AmapNav.RoutePlan> cs = NavStore.candidates;
                int idx = NavStore.selectedCandIdx;
                if (cs != null && !cs.isEmpty()) {
                    if (idx < 0 || idx >= cs.size()) idx = 0;
                    AmapNav.RoutePlan rp = cs.get(idx);
                    if (rp != null && rp.lats != null && rp.lons != null
                            && rp.lats.length > 0 && rp.lons.length > 0
                            && rp.lats.length == rp.lons.length) {
                        // 候选路线折线内部统一为 WGS-84（见 AmapSdkEngine），先转 GCJ 再传 dev=0
                        lat = rp.lats[rp.lats.length - 1];
                        lon = rp.lons[rp.lons.length - 1];
                        isGcj = false;
                        if ((name.length() == 0) && rp.name != null) name = rp.name;
                    }
                }
            }
            if (!isGcj) {
                double[] g = ChinaCoord.wgsToGcj(lon, lat);
                lon = g[0]; lat = g[1];
            }
            String encName = java.net.URLEncoder.encode(name.length() > 0 ? name : "目的地", "UTF-8");
            String uri = null;
            if (routePreview) {
                // amapuri://route/plan：在高德内展示起终点候选路线（用户可在高德大屏里再切换方案后一键开始）
                StringBuilder sb = new StringBuilder("amapuri://route/plan/?sourceApplication=com.mirazy.navbridge&dev=0");
                int t = "walk".equals(mode) ? 2 : ("bike".equals(mode) ? 3 : 0);
                sb.append("&t=").append(t);
                if (NavStore.hasGps && NavStore.lat != 0) {
                    double[] sg = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                    sb.append("&slat=").append(sg[1]).append("&slon=").append(sg[0]).append("&sname=").append(java.net.URLEncoder.encode("我的位置", "UTF-8"));
                }
                if (lat != 0 && lon != 0) {
                    sb.append("&dlat=").append(lat).append("&dlon=").append(lon).append("&dname=").append(encName);
                } else if (name.length() > 0) {
                    sb.append("&dname=").append(encName);
                } else {
                    toast("请先选择目的地"); return;
                }
                uri = sb.toString();
            } else {
                // androidamap://navi 直接开导航；坐标统一为 GCJ-02 并传 dev=0（不再重复偏移导致偏几百米）
                if (lat != 0 && lon != 0) {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&poiname="
                            + encName + "&lat=" + lat + "&lon=" + lon + "&dev=0&style=2";
                } else if (name.length() > 0) {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&keyword="
                            + encName + "&dev=0&style=2";
                } else {
                    toast("请先输入或搜索选择目的地，再点一键高德导航");
                    if (destInput != null) destInput.requestFocus();
                    return;
                }
            }
            try {
                android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(uri));
                it.setPackage("com.autonavi.minimap");
                it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } catch (android.content.ActivityNotFoundException nf) {
                // 部分高德版本不响应 navi 时自动降级路线规划页
                String fb = (lat != 0 && lon != 0)
                        ? "amapuri://route/plan/?sourceApplication=com.mirazy.navbridge&dev=0&dlat=" + lat + "&dlon=" + lon + "&dname=" + encName + "&t=0"
                        : uri;
                android.content.Intent it2 = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(fb));
                it2.setPackage("com.autonavi.minimap");
                it2.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it2);
            }
            if (!NavStore.mirrorAmapEnabled) setMirrorAmap(true);
            toast(routePreview ? "已在高德打开路线预览，选好路线开始后会自动同步副屏" : "已拉起高德导航并开启副屏镜像同步");
        } catch (Throwable e) {
            toast("拉起高德失败：请确认手机已安装高德地图（" + e.getClass().getSimpleName() + "）");
        }
    }

    private void setMode(String m) {
        shareRoute = null;
        mode = m;
        sp.edit().putString("mode", m).apply();
        refreshModeButtons();
    }

    private void refreshModeButtons() {
        recolorButton(btnBike, "骑行", "bike".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        recolorButton(btnCar, "驾车", "car".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        recolorButton(btnWalk, "步行", "walk".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        if (btnMotor != null) recolorButton(btnMotor, "摩托", "motor".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private boolean pendingBleScan = false;

    private boolean blePermsGranted() {
        if (Build.VERSION.SDK_INT >= 31) {
            return checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
        }
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void startBleFlow() {
        Toast.makeText(this, "正在准备蓝牙连接…", Toast.LENGTH_SHORT).show();
        if (!blePermsGranted()) {
            pendingBleScan = true;
            NavStore.bleStatus = "等待蓝牙权限授予（请在弹窗点「允许」）…";
            refreshStatus();
            if (Build.VERSION.SDK_INT >= 31) {
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, 42);
            } else {
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 42);
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try { requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43); } catch (Throwable ignored) {}
        }
        startBleScanNow();
    }

    private volatile boolean permSettingsPending = false;

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 43) {
            BridgeService.refreshCallWatcherStatic(this);
            toast("权限结果已返回，来电监听状态已刷新");
            refreshStopWatchExtrasStatus();
            return;
        }
        if (requestCode != 42) return;
        boolean ok = blePermsGranted();
        pendingBleScan = false;
        if (ok) {
            startBleScanNow();
            return;
        }
        boolean canAskAgain = Build.VERSION.SDK_INT < 31
                || shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT);
        if (!canAskAgain) {
            NavStore.bleStatus = "蓝牙权限被系统关闭（未弹窗）：请在系统设置中允许「附近的设备/蓝牙」";
            refreshStatus();
            new AlertDialog.Builder(this)
                    .setTitle("需要允许蓝牙权限")
                    .setMessage("系统已拒绝弹窗授权（可能勾选了不再询问）。\n\n点「去开启」后进入应用详情页 → 权限 → 开启「附近的设备/蓝牙」，返回本 App 会自动继续扫描副屏。")
                    .setPositiveButton("去开启", new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface d, int which) {
                            permSettingsPending = true;
                            try {
                                Intent it = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:" + getPackageName()));
                                startActivity(it);
                            } catch (Exception e) {
                                toast("无法打开系统设置：" + e.getMessage());
                            }
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            NavStore.bleStatus = "蓝牙权限被拒绝：请再点一次「扫描并连接副屏蓝牙」并点「允许」";
            refreshStatus();
        }
    }

    private void startBleScanNow() {
        if (!ensureBluetoothOn()) return;
        setTransport("ble");
        NavStore.bleStatus = "正在启动扫描 Nav35B（若搜不到请确认副屏已通电）…";
        refreshStatus();
        sendServiceAction(BridgeService.ACTION_SCAN_BT, "ble", true);
        try {
            if (BridgeService.activeInstance != null) BridgeService.activeInstance.kickBleScan();
        } catch (Throwable t) {
            Toast.makeText(this, "启动扫描异常: " + t.getMessage(), Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "已开始扫描副屏蓝牙 Nav35B，看下方【蓝牙状态】", Toast.LENGTH_SHORT).show();
    }

    private void requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 23) {
            java.util.List<String> need = new java.util.ArrayList<>();
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.ACCESS_FINE_LOCATION);
                need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            }
            if (Build.VERSION.SDK_INT >= 31) {
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_SCAN);
                if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.POST_NOTIFICATIONS);
            }
            if (need.size() > 0) requestPermissions(need.toArray(new String[0]), 42);
        }
    }

    private boolean ensureBluetoothOn() {
        try {
            BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
            if (a == null) { Toast.makeText(this, "这台手机不支持蓝牙", Toast.LENGTH_LONG).show(); return false; }
            if (!a.isEnabled()) {
                startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
                Toast.makeText(this, "请允许开启蓝牙后，再点一次「扫描并连接副屏蓝牙」", Toast.LENGTH_LONG).show();
                return false;
            }
            return true;
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开蓝牙: " + t.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void openPermAndBattery() {
        requestPermissionsIfNeeded();
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) {}
        try {
            Intent bi = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()));
            startActivity(bi);
        } catch (Exception ignored) {}
    }

    private void sendServiceAction(String action, String transport, boolean foreground) {
        Intent i = new Intent(this, BridgeService.class);
        i.setAction(action);
        i.putExtra(BridgeService.EXTRA_IP, ipInput.getText().toString().trim());
        if (transport != null) i.putExtra(BridgeService.EXTRA_TRANSPORT, transport);
        try {
            if (foreground && Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        } catch (Throwable t) {
            try { startService(i); } catch (Throwable ignored) {}
        }
    }

    private void pingBoardStatus() {
        final String raw = ipInput.getText().toString().trim();
        sp.edit().putString("board_ip", raw).apply();
        NavStore.lastBoardPing = "测试中…";
        new Thread(new Runnable() {
            @Override public void run() {
                String h = raw.replace("http://", "").replace("https://", "");
                int slash = h.indexOf('/');
                if (slash >= 0) h = h.substring(0, slash);
                String base = h.contains(":") ? h : (h + ":8080");
                long t0 = System.currentTimeMillis();
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + base + "/status").openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(3500);
                    c.setReadTimeout(3500);
                    int code = c.getResponseCode();
                    java.io.InputStream in = c.getInputStream();
                    byte[] buf = new byte[2048];
                    int r = in.read(buf);
                    in.close();
                    String txt = r > 0 ? new String(buf, 0, r, java.nio.charset.StandardCharsets.UTF_8) : "";
                    long ms = System.currentTimeMillis() - t0;
                    NavStore.lastBoardPing = code == 200 ? ("副屏在线（HTTP 200，" + ms + "ms）") : ("异常 HTTP " + code);
                    NavStore.lastBoardStatusJson = txt;
                } catch (Exception e) {
                    NavStore.lastBoardPing = "WiFi 连接失败: " + e.getMessage();
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }).start();
    }

    /** 粘贴高德路线分享文本/链接：优先直接读取剪贴板解析，为空再弹框手动输入 */
    private void promptAmapShare() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).getText();
                String clip = cs != null ? cs.toString().trim() : "";
                if (clip.length() > 0) {
                    toast("正在解析剪贴板里的高德分享…");
                    applyShare(clip);
                    return;
                }
            }
        } catch (Exception ignored) {}

        final EditText box = new EditText(this);
        box.setHint("粘贴高德分享的链接或整段文字");
        box.setMinLines(2);
        new AlertDialog.Builder(this)
                .setTitle("高德路线分享 → 副屏")
                .setMessage("在高德里点「分享 → 复制链接」后回到这里点蓝色按钮即可自动读取。注意：微信里转发的小程序卡片不含坐标，需在高德 App 内复制链接。")
                .setView(box)
                .setPositiveButton("解析并下发", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        applyShare(box.getText().toString());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void applyShare(final String text) {
        if (busy) return;
        busy = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final AmapShare.Route r = AmapShare.parse(text);
                    if (r == null) {
                        final String brief = text == null ? "(空)"
                                : text.trim().substring(0, Math.min(36, text.trim().length()));
                        final boolean miniProg = text != null && text.contains("小程序://");
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                toast(miniProg
                                        ? "这是微信小程序卡片，不含坐标链接；请在高德App内点「分享→复制链接」"
                                        : "没识别到链接坐标，收到的是：「" + brief + "…」");
                            }
                        });
                        return;
                    }
                    shareRoute = r;
                    selectedPoi = null;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            // 驾车铁律：分享链接即使带骑行/摩托模式也不切换，仅保留步行特例，其余一律驾车
                            mode = "walk".equals(r.mode) ? "walk" : "car";
                            selectTab(0);
                            refreshModeButtons();
                            destInput.setText(r.toName.length() > 0 ? r.toName
                                    : String.format(java.util.Locale.US, "%.6f,%.6f", r.toLon, r.toLat));
                            selectedPoiText.setText("高德分享已解析："
                                    + (r.fromName.length() > 0 ? r.fromName : "起点")
                                    + " → "                                     + (r.toName.length() > 0 ? r.toName : "终点")
                                    + "（" + mode + "）");
                            toast("高德分享已解析，正在算路并下发副屏…");
                            startNavAsync();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("分享解析失败：" + e.getMessage()); }
                    });
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    private void searchPoiAsync() {
        shareRoute = null;
        final String key = keyInput.getText().toString().trim();
        final String kw = destInput.getText().toString().trim();
        if (key.length() == 0) { toast("请先填入并保存高德 Web 服务 Key"); return; }
        if (kw.length() == 0) { toast("请先输入目的地名称"); return; }
        sp.edit().putString("amap_key", key).apply();
        NavStore.lastAmapMsg = "正在搜索「" + kw + "」…";
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final List<AmapNav.Poi> list = AmapNav.searchPoi(key, kw);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            poisBox.removeAllViews();
                            selectedPoi = null;
                            selectedPoiText.setText("");
                            if (list.isEmpty()) {
                                NavStore.lastAmapMsg = "没有搜到「" + kw + "」相关地点";
                                toast("没搜到相关地点，换个关键词试试");
                                return;
                            }
                            NavStore.lastAmapMsg = "搜到 " + list.size() + " 个候选地点，点选其中一个（或直接点下方开始自动取第1个）";
                            for (int i = 0; i < list.size() && i < 6; i++) {
                                final AmapNav.Poi p = list.get(i);
                                Button b = mkBtn(p.name + "（" + shortAddr(p.addr) + "）", UiKit.GLASS, 13);
                                b.setTextColor(UiKit.TEXT_HI);
                                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                lp.topMargin = dp(6);
                                b.setLayoutParams(lp);
                                b.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        selectedPoi = p;
                                        selectedPoiText.setText("已选目的地：" + p.name + "（" + p.addr + "）");
                                        poisBox.removeAllViews();
                                    }
                                });
                                poisBox.addView(b);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            NavStore.lastAmapMsg = e.getMessage();
                            toast(e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private static String shortAddr(String s) {
        if (s == null || s.length() == 0) return "";
        return s.length() > 14 ? s.substring(0, 14) + "…" : s;
    }

    private void refreshMirrorBtn() {
        if (btnMirror == null) return;
        boolean on = NavStore.mirrorAmapEnabled;
        recolorButton(btnMirror, on ? "高德App同步：开（去高德地图导航即可）" : "高德App同步：关（点开启，不用算路直接跟高德）",
                on ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
    }

    private void openNotifAccessSettings() {
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean has = flat != null && flat.contains(getPackageName());
        if (has) {
            // 即使系统记录里已有权限，监听服务也可能掉绑；主动重绑并始终打开设置页供用户“关开一次”强制恢复
            NavNotificationListener.rebindAndScan(this);
            toast("通知使用权已勾选，正在重绑监听；若仍读不到歌，请在列表中把「探路先锋」关一次再打开");
            try {
                startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
                return;
            } catch (Throwable ignored) {}
        }
        try {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            toast("请在列表中找到「探路先锋」并打开开关（如弹确认框请点允许）");
        } catch (Throwable t) {
            try {
                Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(it);
                toast("请在应用详情里找到「通知使用权/特殊权限」并开启");
            } catch (Throwable t2) {
                toast("请手动到 系统设置→应用→特殊应用权限→通知使用权 中勾选「探路先锋」");
            }
        }
    }

    private void setMirrorAmap(boolean on) {
        NavStore.mirrorAmapEnabled = on;
        sp.edit().putBoolean("mirror_amap", on).apply();
        refreshMirrorBtn();
        if (!on) {
            sendServiceAction(BridgeService.ACTION_STOP_SESSION, null, false);
            toast("已关闭高德App同步");
            return;
        }
        requestPermissionsIfNeeded();
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean hasNotif = flat != null && flat.contains(getPackageName());
        if ("ble".equals(NavStore.transport)) ensureBluetoothOn();
        sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
        if (hasNotif) NavNotificationListener.rebindAndScan(this);
        if (!hasNotif) {
            toast("请勾选「探路先锋」的通知使用权（高德通知同步和音乐封面/切歌都需要）");
            try {
                startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            } catch (Throwable t) {
                toast("未找到通知使用权设置页，请在系统设置→应用→特殊权限里手动开启");
            }
        } else {
            toast("已开启高德App同步：现在直接在高德地图里开始导航即可");
        }
    }

    private void startNavAsync() {
        if (busy) return;
        NavStore.mirrorAmapEnabled = false;
        sp.edit().putBoolean("mirror_amap", false).apply();
        refreshMirrorBtn();
        final String key = keyInput.getText().toString().trim();
        final String destText = destInput.getText().toString().trim();
        boolean coordOrShareNoKey = shareRoute != null || parseLonLat(destText) != null;
        if (key.length() == 0 && !coordOrShareNoKey) {
            toast("直接输地名搜索需有效 Web服务 Key；粘贴高德分享链接或填“经度,纬度”可免 Key 导航");
            return;
        }
        if (selectedPoi == null && destText.length() == 0) { toast("请先输入目的地"); return; }

        sp.edit().putString("amap_key", key).apply();
        requestPermissionsIfNeeded();

        if ("ble".equals(NavStore.transport)) {
            if (!ensureBluetoothOn()) return;
        }
        busy = true;
        NavStore.lastAmapMsg = "正在准备定位并规划路线…";

        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    // 1) 确定终点（GCJ-02）
                    final double dLonGcj, dLatGcj;
                    final String dName;
                    if (shareRoute != null) {
                        dLonGcj = shareRoute.toLon; dLatGcj = shareRoute.toLat;
                        dName = shareRoute.toName.length() > 0 ? shareRoute.toName : "高德分享目的地";
                    } else if (selectedPoi != null && destText.equals(selectedPoi.name)) {
                        dLonGcj = selectedPoi.lonGcj; dLatGcj = selectedPoi.latGcj; dName = selectedPoi.name;
                    } else {
                        // 尝试解析经纬度 "lon,lat"
                        double[] manual = parseLonLat(destText);
                        if (manual != null) {
                            dLonGcj = manual[0]; dLatGcj = manual[1]; dName = destText;
                        } else {
                            List<AmapNav.Poi> found = AmapNav.searchPoi(key, destText);
                            if (found.isEmpty()) throw new Exception("没搜到目的地「" + destText + "」");
                            AmapNav.Poi p = found.get(0);
                            dLonGcj = p.lonGcj; dLatGcj = p.latGcj; dName = p.name;
                        }
                    }

                    // 2) 起点多候选 + 骑行/步行/驾车自动降级：任一可用即算路成功并立刻下发
                    final StringBuilder failLog = new StringBuilder();
                    final double[] dw = ChinaCoord.gcjToWgs(dLonGcj, dLatGcj);
                    java.util.List<double[]> origins = new java.util.ArrayList<double[]>();
                    java.util.List<String> originNames = new java.util.ArrayList<String>();
                    if (shareRoute != null && shareRoute.fromLon > 0 && shareRoute.fromLat > 0) {
                        // 分享里带起点：优先用分享起点
                        origins.add(new double[]{shareRoute.fromLon, shareRoute.fromLat});
                        originNames.add("高德分享起点");
                        // 若分享起点离手机当前位置很远（例如在外地提前规划路线），同时补充手机定位起点候选
                        double[] gpsExtra = getOriginLocation(3);
                        if (gpsExtra != null) { origins.add(gpsExtra); originNames.add("手机定位"); }
                    } else {
                        double[] gpsOrigin = getOriginLocation(4);
                        if (gpsOrigin != null) { origins.add(gpsOrigin); originNames.add("手机定位"); }
                        double[] ipo = ipOrigin(key);
                        if (ipo != null) { origins.add(ipo); originNames.add("高德IP定位"); }
                        double[][] offs = {{0.010, 0.010}, {-0.010, 0.010}, {0.010, -0.010},
                                           {-0.010, -0.010}, {0.030, 0.0}};
                        for (double[] o : offs) {
                            origins.add(new double[]{dw[1] + o[0], dw[0] + o[1]});
                            originNames.add("目的地附近起点");
                        }
                    }
                    java.util.List<String> modeList = new java.util.ArrayList<String>();
                    // 驾车用户：始终优先用户在 APP 选定的出行方式（默认 car）；car 失败只重试 car，不降级步行/骑行
                    String firstMode = ("walk".equals(mode) || "car".equals(mode)) ? mode : "car";
                    modeList.add(firstMode);

                    AmapNav.RoutePlan rp = null;
                    String originSrc = "";
                    String usedMode = mode;
                    double chosenLat = 0, chosenLon = 0;
                    outer:
                    for (int oi = 0; oi < origins.size(); oi++) {
                        double[] o = origins.get(oi);
                        String on = originNames.get(oi);
                        if ("手机定位".equals(on) && (Math.abs(o[0] - dw[1]) > 2.5 || Math.abs(o[1] - dw[0]) > 2.5)) {
                            failLog.append("[手机定位漂移已跳过] ");
                            continue;
                        }
                        for (String m : modeList) {
                            try {
                                NavStore.lastAmapMsg = "起点(" + on + ") " + String.format(java.util.Locale.US, "%.4f, %.4f", o[0], o[1])
                                        + " → 终点「" + dName + "」，请求高德" + m + "路线中…";
                                rp = AmapNav.planRoute(key, m, o[0], o[1], dLonGcj, dLatGcj, dName);
                                originSrc = on; usedMode = m; chosenLat = o[0]; chosenLon = o[1];
                                break outer;
                            } catch (Exception e) {
                                failLog.append("[").append(on).append("/").append(m).append("] ")
                                        .append(e.getMessage()).append("；");
                            }
                        }
                    }
                    if (rp == null) throw new Exception("算路失败：" + failLog.toString());
                    BridgeService.currentTracker = new AmapNav.Tracker(rp);
                    NavStore.lat = chosenLat; NavStore.lon = chosenLon;
                    NavStore.hasGps = "手机定位".equals(originSrc);
                    NavStore.lastGpsTs = System.currentTimeMillis();
                    NavStore.lastAmapMsg = "算路成功(" + originSrc + "/" + usedMode + ")：到「" + rp.name + "」全程 "
                            + String.format(java.util.Locale.US, "%.1f", rp.totalM / 1000.0)
                            + "km（约 " + Math.max(1, rp.totalDurS / 60) + " 分钟，" + rp.steps.size() + " 个导航路段）"
                            + (failLog.length() > 0 ? " · 自动降级：" + failLog : "");
                    final String originSrcFinal = originSrc;
                    sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast("路线已下发副屏（起点：" + originSrcFinal + "）！GPS 恢复后会自动切到真实位置");
                        }
                    });
                } catch (final Exception e) {
                    NavStore.lastAmapMsg = e.getMessage();
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast(e.getMessage()); }
                    });
                } finally {
                    busy = false;
                }
            }
        }).start();
    }

    private static double[] parseLonLat(String s) {
        try {
            String[] p = s.replace('，', ',').split(",");
            if (p.length != 2) return null;
            double lon = Double.parseDouble(p[0].trim()), lat = Double.parseDouble(p[1].trim());
            if (lon < 70 || lon > 140 || lat < 15 || lat > 55) return null;
            return new double[]{lon, lat};
        } catch (Exception e) { return null; }
    }

    /** 返回 [latWgs, lonWgs] */
    private double[] getOriginLocation(int timeoutSec) {
        try {
            final LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            if (lm == null || (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)) return null;

            Location best = null;
            String[] provs = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER};
            long now = System.currentTimeMillis();
            for (String pr : provs) {
                try {
                    Location l = lm.getLastKnownLocation(pr);
                    if (l != null && now - l.getTime() < 30 * 60 * 1000L) {
                        if (best == null || l.getTime() > best.getTime()) best = l;
                    }
                } catch (Exception ignored) {}
            }
            if (best != null) return new double[]{best.getLatitude(), best.getLongitude()};

            final Location[] result = new Location[1];
            final CountDownLatch latch = new CountDownLatch(1);
            LocationListener oneShot = new LocationListener() {
                @Override public void onLocationChanged(Location loc) {
                    if (loc == null) return;
                    synchronized (result) {
                        if (result[0] == null) { result[0] = loc; latch.countDown(); }
                    }
                }
                @Override public void onStatusChanged(String provider, int status, android.os.Bundle extras) {}
                @Override public void onProviderEnabled(String provider) {}
                @Override public void onProviderDisabled(String provider) {}
            };
            try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, oneShot); } catch (Exception ignored) {}
            try { lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 1000L, 0f, oneShot); } catch (Exception ignored) {}
            try { lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 500L, 0f, oneShot); } catch (Exception ignored) {}
            latch.await(timeoutSec, TimeUnit.SECONDS);
            lm.removeUpdates(oneShot);
            synchronized (result) {
                return result[0] != null ? new double[]{result[0].getLatitude(), result[0].getLongitude()} : null;
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** 高德 IP 定位取 rectangle 中心，返回 [latWgs, lonWgs]；失败返回 null */
    private static double[] ipOrigin(String key) {
        HttpURLConnection c = null;
        try {
            String u = "https://restapi.amap.com/v3/ip?key=" + URLEncoder.encode(key, "UTF-8");
            c = (HttpURLConnection) new URL(u).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(4000); c.setReadTimeout(4000);
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[2048]; int r;
            while ((r = in.read(buf)) != -1) bos.write(buf, 0, r);
            in.close();
            JSONObject j = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
            if (!"1".equals(j.optString("status"))) return null;
            String rect = j.optString("rectangle", "");
            String[] p = rect.split(",");
            if (p.length != 4) return null;
            double lon1 = Double.parseDouble(p[0]), lat1 = Double.parseDouble(p[1]);
            double lon2 = Double.parseDouble(p[2]), lat2 = Double.parseDouble(p[3]);
            double[] w = ChinaCoord.gcjToWgs((lon1 + lon2) / 2.0, (lat1 + lat2) / 2.0);
            return new double[]{w[1], w[0]};
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void toast(String s) {
        String t = s == null ? "未知提示" : (s.length() > 120 ? s.substring(0, 120) : s);
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }

    private static String localPhoneIp() {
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
                        if (ni.getName() != null && ni.getName().startsWith("wlan")) return ip;
                        if (fallback.length() == 0) fallback = ip;
                    }
                }
            }
            return fallback;
        } catch (Throwable t) { return ""; }
    }

    private static String subnet3(String ip) {
        if (ip == null) return "";
        String[] p = ip.trim().split("\\.");
        return p.length >= 3 ? p[0] + "." + p[1] + "." + p[2] : "";
    }

    private void refreshStatus() {
        if (wHeaderChip != null) {
            WeatherData wd = WeatherBridge.latest;
            if (wd.valid) {
                wHeaderChip.setText("  " + wd.cond + "  " + String.format(java.util.Locale.US, "%.1f", wd.tempC10 / 10.0)
                        + "°C  ·  湿度" + wd.humidity + "%  ·  AQI " + (wd.aqi < 0 ? "--" : String.valueOf(wd.aqi)) + "  ");
            } else {
                wHeaderChip.setText("  实时天气同步中（免 Key 自动拉取）…  ");
            }
        }
        StringBuilder sb = new StringBuilder();
        String tr = NavStore.transport;
        sb.append("【推送通道】").append("ble".equals(tr) ? "蓝牙 BLE 直推" : "WiFi 网络备用").append('\n');
        sb.append("【蓝牙状态】").append(NavStore.bleStatus);
        if (NavStore.bleConnected && System.currentTimeMillis() - NavStore.bleLastHbTs > 5000 && NavStore.bleLastHbTs > 0) {
            sb.append("（注意：5秒未收到副屏心跳）");
        }
        sb.append('\n');
        if ("wifi".equals(tr)) {
            String pip = localPhoneIp();
            String raw = ipInput.getText().toString().trim().replace("http://", "").replace("https://", "");
            String pSub = subnet3(pip), bSub = subnet3(raw);
            sb.append("【WiFi 状态】").append(NavStore.lastBoardPing).append('\n');
            if (pip.length() > 0 && bSub.length() > 0 && !pSub.equals(bSub)) {
                sb.append("⚠ 网段不一致：手机 ").append(pip).append("，副屏在 ").append(raw).append("（请连同一 WiFi）\n");
            }
            if (NavStore.lastBoardStatusJson.length() > 0) sb.append("副屏状态回报：").append(NavStore.lastBoardStatusJson).append('\n');
        }
        sb.append('\n');
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean hasNotif = flat != null && flat.contains(getPackageName());
        sb.append("【通知使用权】").append(hasNotif ? "已开启" : "未开启（不开读不到音乐歌名封面！点上方「开启音乐读取权限」胶囊开启）")
          .append(" · 监听服务").append(NavNotificationListener.isServiceConnected() ? "已连接" : "未绑定").append('\n');
        sb.append("【音乐读取诊断】").append(MediaBridge.lastDiag).append('\n');
        sb.append("【天气状态】").append(NavStore.weatherSummary).append('\n');
        sb.append("【地图色块】").append(NavStore.mapPreviewMsg).append('\n');
        if (NavStore.musicVolPct >= 0) {
            sb.append("【手机媒体音量】").append(NavStore.musicVolPct).append("%（副屏加减/音量条可调）\n");
        }
        if (NavStore.musicTitle.length() > 0) {
            sb.append("【手机音乐】").append(NavStore.musicTitle).append(" - ").append(NavStore.musicArtist)
              .append(NavStore.musicPlaying ? "（播放中，已推副屏）" : "（已暂停）");
            if (NavStore.musicDurMs > 0) {
                sb.append(" · ").append(fmtDur(NavStore.musicPosMs)).append("/").append(fmtDur(NavStore.musicDurMs));
            }
            sb.append('\n');
            sb.append("【封面/歌词】").append(MediaBridge.lastDiag)
              .append(NavStore.musicLyric.length() > 0 ? " · 歌词：" + NavStore.musicLyric : "").append('\n');
        } else {
            sb.append("【手机音乐】未读到歌曲：").append(MediaBridge.lastDiag).append('\n');
        }
        if (MediaBridge.lastCmdDiag.length() > 0) {
            sb.append("【音乐控制】").append(MediaBridge.lastCmdDiag).append('\n');
        }
        sb.append('\n');
        sb.append("【推送统计】成功 ").append(NavStore.pushOk).append(" / 失败 ").append(NavStore.pushFail).append('\n');
        sb.append(NavStore.lastPushMsg).append("\n");
        if (NavStore.bleConnected && NavStore.pushOk == 0) {
            sb.append("【说明】蓝牙通道已通（副屏正在收心跳）。填好 Key、输入目的地、点上方绿色「开始导航」算路成功后会立刻下发白线/转向/温度/海拔。\n");
        }
        sb.append('\n');
        sb.append("【路线与推进】\n").append(NavStore.navSummary).append("\n\n");
        sb.append("【高德接口】\n").append(NavStore.lastAmapMsg).append("\n\n");
        sb.append("【手机 GPS】\n").append(NavStore.gpsText);
        statusText.setText(sb.toString());
        if (mirrorDiagText != null) {
            String flat2 = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            boolean permOk = flat2 != null && flat2.contains(getPackageName());
            StringBuilder md = new StringBuilder();
            md.append(permOk ? "① 通知使用权：已开启\n" : "① 通知使用权：未开启（请点下方按钮去授权）\n");
            md.append(NavStore.listenerConnected ? "② 监听服务：已连接系统\n" : "② 监听服务：未绑定（点「一键修复同步」）\n");
            md.append("③ 高德镜像开关：").append(NavStore.mirrorAmapEnabled ? "已开启" : "未开启").append('\n');
            md.append("④ ").append(NavStore.mirrorDiag);
            mirrorDiagText.setText(md.toString());
        }
        if (marioDash != null) marioDash.invalidate();
    }

    /** 一键修复高德 App 同步：权限检查 → requestRebind + 活跃通知回扫 → 开启镜像会话 → 推送3D地图 */
    private void repairMirrorSync() {
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean permOk = flat != null && flat.contains(getPackageName());
        if (!permOk) {
            toast("第一步：请在列表里勾选「探路先锋导航与高德同步」的通知使用权");
            openNotifAccessSettings();
            return;
        }
        NavNotificationListener.rebindAndScan(this);
        NavStore.amapNotifPresent = NavNotificationListener.pollAmapNotifPresent();
        if (!NavStore.mirrorAmapEnabled) {
            setMirrorAmap(true);
        } else {
            sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
        }
        sendServiceAction(BridgeService.ACTION_PUSH_MAP_NOW, null, true);
        if ("ble".equals(NavStore.transport) && !NavStore.bleConnected) {
            toast("已修复高德监听；副屏蓝牙尚未连接，正在尝试扫描 Nav35B…");
            startBleFlow();
        } else {
            toast("高德同步已开启！最近状态：" + NavStore.mirrorDiag);
        }
        refreshStatus();
    }

    private void openBoardHttp(final String path, final String okMsg) {
        final String raw = ipInput.getText().toString().trim().replace("http://", "").replace("https://", "");
        final String host = raw.contains(":") ? raw : (raw + ":8080");
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + host + path).openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(3500);
                    c.setReadTimeout(3500);
                    int code = c.getResponseCode();
                    final boolean ok = (code == 200);
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast(ok ? okMsg : "副屏返回 HTTP 状态异常，请确认同一 WiFi"); }
                    });
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("连不上副屏 WiFi（蓝牙模式下此功能需同一 WiFi）：" + e.getMessage()); }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }).start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        try { if (sdkMapView != null) sdkMapView.onResume(); } catch (Throwable ignored) {}
        uiHandler.removeCallbacks(ticker);
        uiHandler.post(ticker);
        if (permSettingsPending) {
            permSettingsPending = false;
            if (blePermsGranted()) {
                toast("蓝牙权限已开启，正在自动扫描 Nav35B…");
                pendingBleScan = true;
                startBleFlow();
            }
        }
    }

    private void makeTabPage(FrameLayout parent, int idx) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.TRANSPARENT);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(12), dp(10), dp(12), dp(76));
        sv.addView(r);
        parent.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (idx == 0) { sv0 = sv; root0 = r; }
        else if (idx == 1) { sv1 = sv; root1 = r; }
        else { sv2 = sv; root2 = r; }
    }

    private void selectTab(int idx) {
        if (idx < 0 || idx > 2) return;
        currentTab = idx;
        sv0.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        sv1.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        sv2.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < 3; i++) {
            if (i == idx) {
                tabPills[i].setBackground(UiKit.shapeStroke(UiKit.PIPE_GREEN, UiKit.PIPE_DARK, dp(7), 2));
                tabLabels[i].setTextColor(Color.WHITE);
                tabIcons[i].setColor(Color.WHITE);
            } else {
                tabPills[i].setBackground(UiKit.shape(Color.TRANSPARENT, 0xFF2A1608, dp(7)));
                tabLabels[i].setTextColor(0xFFFFD23F);
                tabIcons[i].setColor(0xFFFFD23F);
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (currentTab != 0) selectTab(0);
        else super.onBackPressed();
    }

    private void pageHeaderWithDev(LinearLayout parent, String title, String subtitle) {
        TextView s = SettingWidgets.pageHeader(this, parent, title, subtitle);
        attachDevTap(s);
    }

    private long devTapFirstTs = 0L;
    private int devTapCount = 0;
    private void attachDevTap(final TextView tv) {
        if (tv == null) return;
        tv.setClickable(true);
        tv.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                long now = System.currentTimeMillis();
                if (now - devTapFirstTs > 2000L) { devTapFirstTs = now; devTapCount = 0; }
                devTapCount++;
                if (devTapCount >= 5) {
                    devTapCount = 0;
                    boolean on = !sp.getBoolean("dev_mode", false);
                    sp.edit().putBoolean("dev_mode", on).apply();
                    if (cDev != null) cDev.setVisibility(on ? View.VISIBLE : View.GONE);
                    toast(on ? "开发者选项已开启（在「导航设置」底部）" : "开发者选项已隐藏");
                }
            }
        });
    }

    private void scheduleCfgPush(int debounceMs) {
        uiHandler.removeCallbacks(cfgPushDebounced);
        uiHandler.postDelayed(cfgPushDebounced, debounceMs);
    }

    private void pushCfgImmediate() {
        uiHandler.removeCallbacks(cfgPushDebounced);
        sendServiceAction(BridgeService.ACTION_PUSH_CFG, null, false);
    }

    private void updateAiAlertCard() {
        if (aiAlertCard == null) return;
        int st = BridgeService.aiAlertState;
        long seq = BridgeService.aiAlertCardSeq;
        long now = System.currentTimeMillis();
        boolean show = (st == 1 || st == 3) && seq > 0L && seq != aiAlertDismissedSeq;
        if (show && st == 3 && now - seq > 90_000L) show = false;
        if (!show) { aiAlertCard.setVisibility(View.GONE); return; }
        if (aiAlertBuiltSeq != seq) {
            aiAlertBuiltSeq = seq;
            if (st == 1) {
                aiAlertCard.setBackground(UiKit.shapeStroke(Color.rgb(255, 244, 222), Color.rgb(240, 126, 6), dp(14), 3));
                aiAlertTitle.setTextColor(Color.rgb(196, 82, 0));
                aiAlertTitle.setText("● AI 任务需要你来确认");
            } else {
                aiAlertCard.setBackground(UiKit.shapeStroke(Color.rgb(228, 249, 235), Color.rgb(26, 176, 86), dp(14), 3));
                aiAlertTitle.setTextColor(Color.rgb(16, 128, 58));
                aiAlertTitle.setText("● AI 任务已完成");
            }
        }
        String nm = BridgeService.aiAlertName.length() > 0 ? BridgeService.aiAlertName : "当前任务";
        String md = BridgeService.aiAlertModel.length() > 0 ? BridgeService.aiAlertModel : "WorkBuddy";
        aiAlertBody.setText(nm + "\n模型：" + md + "    进度：" + BridgeService.aiAlertPct + "%");
        aiAlertCard.setVisibility(View.VISIBLE);
    }

    private static String fmtDur(long ms) {
        long s = ms / 1000L;
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    // 与固件 kMapPresets 完全一致的 12 套主题参数
    private static final String[] THEME_NAMES = {"极简夜", "罪恶都市", "VICE日", "GTA暗夜", "霓虹夜", "极简日", "蓝图", "雷达夜", "黑白极简", "洛圣都", "赛博脉冲", "高德经典"};
    private static final int[][] THEME_COLORS = {
        {0xFF101418, 0xFF181C29, 0xFF182431, 0xFF0865FF, 0xFF39455A},
        {0xFF211839, 0xFF104139, 0xFF08455A, 0xFFF749C6, 0xFF634D8C},
        {0xFFE7DBCE, 0xFF73C36B, 0xFF4AC7DE, 0xFFF749C6, 0xFF313039},
        {0xFF101818, 0xFF102C18, 0xFF102039, 0xFFAD65FF, 0xFF5A5D6B},
        {0xFF000408, 0xFF002018, 0xFF180839, 0xFFFF00AD, 0xFF0096B5},
        {0xFFF7FBFF, 0xFFE7EFF7, 0xFFDEE7F7, 0xFF0865FF, 0xFFC6CFDE},
        {0xFF001839, 0xFF10305A, 0xFF184984, 0xFFFFD339, 0xFFADC7EF},
        {0xFF001808, 0xFF003018, 0xFF001021, 0xFF52FF84, 0xFF086931},
        {0xFFE6E5E2, 0xFFB8D4C8, 0xFFA6C8EA, 0xFFE65AB8, 0xFF1B1C1E},
        {0xFF252628, 0xFF3F5149, 0xFF42535E, 0xFFA45CFF, 0xFF9EA2A8},
        {0xFF0D101A, 0xFF102D2E, 0xFF101D37, 0xFFFF3D9A, 0xFF2D6E70},
        {0xFFDCE3ED, 0xFFBEE8B8, 0xFFA8D8F0, 0xFF1A66FF, 0xFFC2CAD8}
    };

    private class ThemeSwatchView extends View {
        private final int themeIdx;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        ThemeSwatchView(android.content.Context ctx, int idx) { super(ctx); themeIdx = idx; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            int[] cc = THEME_COLORS[themeIdx];
            boolean darkBg = ((cc[0] >> 16 & 255) + (cc[0] >> 8 & 255) + (cc[0] & 255)) < 360;
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(cc[0]); c.drawRect(0, 0, w, h, paint);
            // 水系河道与公园
            paint.setColor(cc[2]); paint.setAlpha(220);
            c.drawCircle(w * 0.86f, h * 0.82f, w * 0.22f, paint);
            paint.setAlpha(255);
            paint.setColor(cc[1]);
            c.drawCircle(w * 0.18f, h * 0.24f, w * 0.18f, paint);
            // 微缩 3D 楼块（顶面亮色 + 侧面暗色）
            float[][] blds = {{0.24f, 0.58f, 0.11f}, {0.66f, 0.44f, 0.12f}, {0.52f, 0.78f, 0.10f}};
            for (float[] b : blds) {
                float bx = w * b[0], by = h * b[1], r = w * b[2];
                paint.setColor(darkBg ? blendHex(cc[4], 0xFFFFFFFF, 45) : blendHex(cc[4], 0xFF888888, 55));
                c.drawRect(bx - r, by - r * 0.6f, bx + r, by + r * 0.7f, paint);
                paint.setColor(darkBg ? blendHex(cc[4], 0xFFFFFFFF, 110) : 0xFFFFFFFF);
                c.drawRect(bx - r, by - r * 1.05f, bx + r, by - r * 0.1f, paint);
            }
            // 道路（路肩 + 路芯）
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setColor(darkBg ? 0xFF0B0F16 : 0xFFB8C0CC);
            paint.setStrokeWidth(h * 0.11f);
            c.drawLine(0, h * 0.78f, w, h * 0.22f, paint);
            c.drawLine(w * 0.62f, 0, w * 0.38f, h, paint);
            paint.setColor(cc[4]);
            paint.setStrokeWidth(h * 0.075f);
            c.drawLine(0, h * 0.78f, w, h * 0.22f, paint);
            c.drawLine(w * 0.62f, 0, w * 0.38f, h, paint);
            // 主路线：外描边 + 主题色内芯 + 流光白点
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(w * 0.14f, h * 0.92f);
            path.lineTo(w * 0.40f, h * 0.62f);
            path.lineTo(w * 0.58f, h * 0.32f);
            path.lineTo(w * 0.88f, h * 0.14f);
            paint.setStrokeWidth(h * 0.11f);
            paint.setColor(darkBg ? 0xFF090D14 : 0xFF3A2C40);
            c.drawPath(path, paint);
            paint.setStrokeWidth(h * 0.075f);
            paint.setColor(cc[3]);
            c.drawPath(path, paint);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(w * 0.40f, h * 0.62f, h * 0.045f, paint);
            c.drawCircle(w * 0.53f, h * 0.42f, h * 0.045f, paint);
            // 终点星标 / 雷达环
            if (themeIdx == 7) {
                paint.setStyle(android.graphics.Paint.Style.STROKE);
                paint.setColor(cc[3]); paint.setAlpha(110); paint.setStrokeWidth(2f);
                c.drawCircle(w * 0.5f, h * 0.5f, w * 0.22f, paint);
                c.drawCircle(w * 0.5f, h * 0.5f, w * 0.4f, paint);
                paint.setAlpha(255);
            } else {
                paint.setStyle(android.graphics.Paint.Style.FILL);
                paint.setColor(cc[3]);
                c.drawCircle(w * 0.88f, h * 0.14f, h * 0.12f, paint);
                paint.setColor(0xFFFFFFFF);
                c.drawCircle(w * 0.88f, h * 0.14f, h * 0.05f, paint);
            }
            // 自车小箭头
            paint.setColor(0xFFFFFFFF);
            android.graphics.Path tri = new android.graphics.Path();
            tri.moveTo(w * 0.14f, h * 0.76f); tri.lineTo(w * 0.10f, h * 0.93f); tri.lineTo(w * 0.18f, h * 0.93f); tri.close();
            c.drawPath(tri, paint);
        }
        private int blendHex(int a, int b, int t) {
            float f = t / 255f, g = 1f - f;
            return 0xFF000000 | ((int) (((a >> 16) & 255) * g + ((b >> 16) & 255) * f)) << 16
                    | ((int) (((a >> 8) & 255) * g + ((b >> 8) & 255) * f)) << 8
                    | (int) (((a & 255) * g + (b & 255) * f));
        }
    }

    private void refreshThemeSelection() {
        int cur = sp.getInt("cfg_theme", -1);
        for (int i = 0; i < 8; i++) {
            if (themeCards[i] == null) continue;
            if (i == cur) themeCards[i].setBackground(UiKit.shapeStroke(UiKit.COIN_GOLD, UiKit.BRICK_RED, dp(8), 3));
            else themeCards[i].setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
        }
    }

    private void buildBoardConfigCard() {
        LinearLayout cCfg = UiKit.card(this, root1, "副屏显示与地图设置 · 即时生效", 0);
        // 1. 亮度
        int savedBr = sp.getInt("cfg_bri", -1);
        briValueLbl = new TextView(this);
        briValueLbl.setText(savedBr >= 10 ? ("副屏背光亮度：" + savedBr + "%（拖动滑条实时预览）") : "副屏背光亮度：跟随板端（拖动或点档位立即设置）");
        briValueLbl.setTextSize(13.5f);
        briValueLbl.setTypeface(UiKit.font(false));
        briValueLbl.setTextColor(UiKit.TEXT_HI);
        cCfg.addView(briValueLbl);

        briSeek = new SeekBar(this);
        briSeek.setMax(90); // 10..100%
        briSeek.setProgress(savedBr >= 10 ? Math.min(90, savedBr) - 10 : 70);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);
        briSeek.setLayoutParams(slp);
        cCfg.addView(briSeek);
        briSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                int pct = progress + 10;
                sp.edit().putInt("cfg_bri", pct).apply();
                briValueLbl.setText("副屏背光亮度：" + pct + "%（实时预览中）");
                scheduleCfgPush(140);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                int pct = seekBar.getProgress() + 10;
                sp.edit().putInt("cfg_bri", pct).apply();
                briValueLbl.setText("副屏背光亮度：" + pct + "%（已下发）");
                pushCfgImmediate();
            }
        });
        LinearLayout briBtns = new LinearLayout(this);
        int[] presets = {25, 50, 75, 100};
        for (int i = 0; i < presets.length; i++) {
            final int val = presets[i];
            Button b = mkBtn(val + "%", UiKit.GLASS, 12);
            b.setPadding(dp(4), dp(7), dp(4), dp(7));
            briBtns.addView(b, weightLp());
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    sp.edit().putInt("cfg_bri", val).apply();
                    briSeek.setProgress(val - 10);
                    briValueLbl.setText("副屏背光亮度：" + val + "%（已下发）");
                    pushCfgImmediate();
                }
            });
        }
        cCfg.addView(briBtns);

        SettingWidgets.divider(cCfg);
        // 2. 8 套主题色块选择
        SettingWidgets.subhead(cCfg, "地图风格 12 套（手机端选择并渲染预览，点击立即下发到开发板）");
        int selTh = sp.getInt("cfg_theme", -1);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 6; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int col = 0; col < 2; col++) {
                final int idx = r * 2 + col;
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(7), dp(7), dp(7), dp(7));
                card.setClickable(true);
                card.setBackground(UiKit.shapeStroke(idx == selTh ? UiKit.COIN_GOLD : UiKit.CREAM_LIGHT,
                        idx == selTh ? UiKit.BRICK_RED : UiKit.BORDER, dp(8), 2));
                ThemeSwatchView sw = new ThemeSwatchView(this, idx);
                LinearLayout.LayoutParams swlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
                card.addView(sw, swlp);
                TextView tn = new TextView(this);
                tn.setText(THEME_NAMES[idx]);
                tn.setTextSize(11.5f);
                tn.setTypeface(UiKit.font(true));
                tn.setTextColor(UiKit.TEXT_HI);
                tn.setGravity(Gravity.CENTER);
                tn.setPadding(0, dp(5), 0, 0);
                card.addView(tn);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                clp.leftMargin = dp(4); clp.rightMargin = dp(4); clp.topMargin = dp(4);
                row.addView(card, clp);
                card.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        sp.edit().putInt("cfg_theme", idx).apply();
                        refreshThemeSelection();
                        pushCfgImmediate();
                        toast("已下发主题「" + THEME_NAMES[idx] + "」到副屏");
                    }
                });
                themeCards[idx] = card;
            }
            grid.addView(row);
        }
        cCfg.addView(grid);

        SettingWidgets.divider(cCfg);
        SettingWidgets.subhead(cCfg, "地图视角（开发板实时渲染，手机选择 3D / 2D 与俯仰角）");
        SettingWidgets.segmented(cCfg, new String[]{"3D 立体透视", "2D 平面经典"},
                sp.getInt("cfg_m3d", 1) != 0 ? 0 : 1, new SettingWidgets.OnSeg() {
                    @Override public void onSelect(int idx) {
                        sp.edit().putInt("cfg_m3d", idx == 0 ? 1 : 0).apply();
                        pushCfgImmediate();
                        toast(idx == 0 ? "已下发 3D 立体透视" : "已下发 2D 平面地图");
                    }
                });
        final int[] pitchVals = {35, 48, 60, 70};
        int curP = sp.getInt("cfg_pitch", 48), pIdx = 1;
        for (int i = 0; i < pitchVals.length; i++) if (pitchVals[i] == curP) pIdx = i;
        SettingWidgets.segmented(cCfg, new String[]{"35° 远景", "48° 标准", "60° 俯瞰", "70° 高俯"},
                pIdx, new SettingWidgets.OnSeg() {
                    @Override public void onSelect(int idx) {
                        int pv = pitchVals[idx];
                        sp.edit().putInt("cfg_pitch", pv).putInt("cfg_m3d", 1).apply();
                        pushCfgImmediate();
                        toast("已下发俯仰角 " + pv + "°（3D 透视）");
                    }
                });

        SettingWidgets.divider(cCfg);
        // 3. 方向、走过路线、清爽模式
        SettingWidgets.toggle(cCfg, "北朝上（关闭为车头朝上）", "与板端罗盘切换一致，默认开启", sp.getInt("cfg_north", 1) != 0,
                new SettingWidgets.OnToggle() {
                    @Override public void onToggle(boolean on) {
                        sp.edit().putInt("cfg_north", on ? 1 : 0).apply();
                        pushCfgImmediate();
                    }
                });
        SettingWidgets.divider(cCfg);
        TextView trailTitle = new TextView(this);
        trailTitle.setText("走过路线显示方式");
        trailTitle.setTextSize(14.5f);
        trailTitle.setTypeface(UiKit.font(false));
        trailTitle.setTextColor(UiKit.TEXT_HI);
        trailTitle.setPadding(0, dp(8), 0, 0);
        cCfg.addView(trailTitle);
        SettingWidgets.segmented(cCfg, new String[]{"变灰（保留全程轨迹）", "擦除（只留前方亮线）"},
                sp.getInt("cfg_trail", 0), new SettingWidgets.OnSeg() {
                    @Override public void onSelect(int idx) {
                        sp.edit().putInt("cfg_trail", idx).apply();
                        pushCfgImmediate();
                    }
                });
        SettingWidgets.divider(cCfg);
        SettingWidgets.toggle(cCfg, "清爽模式", "隐藏海拔卡、温度卡与地图上的主题切换胶囊，画面更干净", sp.getInt("cfg_clean", 0) != 0,
                new SettingWidgets.OnToggle() {
                    @Override public void onToggle(boolean on) {
                        sp.edit().putInt("cfg_clean", on ? 1 : 0).apply();
                        pushCfgImmediate();
                    }
                });

        SettingWidgets.subhead(cCfg, "彩色多边形图层开关");
        final int am0 = sp.getInt("cfg_area_mask", 15);
        final String[] layerNames = {"建筑轮廓（楼块灰色多边形）", "水系河流（蓝色水面）", "公园绿地（绿色植被）", "街区色块（底色街区）"};
        final String[] layerSubs = {"对应地图建筑图层", "对应地图水系图层", "对应地图绿地图层", "对应地图街区底色图层"};
        for (int i = 0; i < 4; i++) {
            final int bit = 1 << i;
            final boolean on0 = (am0 & bit) != 0;
            SettingWidgets.toggle(cCfg, layerNames[i], layerSubs[i], on0, new SettingWidgets.OnToggle() {
                @Override public void onToggle(boolean on) {
                    int am = sp.getInt("cfg_area_mask", 15);
                    am = on ? (am | bit) : (am & ~bit);
                    sp.edit().putInt("cfg_area_mask", am & 15).apply();
                    pushCfgImmediate();
                }
            });
            if (i < 3) SettingWidgets.divider(cCfg);
        }

        Button bSyncCfg = mkBtn("把当前 APP 全部设置同步到副屏（板端重启后点这里恢复）", UiKit.ACCENT, 13);
        bSyncCfg.setLayoutParams(fullLp());
        cCfg.addView(bSyncCfg);
        bSyncCfg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                pushCfgImmediate();
                toast("已通过蓝牙 BLE 与 WiFi 双通道下发亮度/主题/图层配置");
            }
        });
        cCfg.addView(UiKit.hint(this, "所有开关、分段项、亮度与主题均真实写入副屏并保存在板端 NVS（断电重启不丢），也可在本页一键恢复。BLE 与 WiFi 双通道同时尝试下发，走当前通道或备用通道都能生效。"));
    }

    // ================= StopWatch 借鉴扩展功能区（无收藏 / 无版本号 / 默认驾车） =================

    private LinearLayout.LayoutParams rowLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        return lp;
    }

    private TextView swInfo(LinearLayout parent, String txt, int color) {
        TextView t = new TextView(this);
        t.setText(txt);
        t.setTextSize(12.5f);
        t.setTypeface(UiKit.font(false));
        t.setTextColor(color);
        t.setLineSpacing(0, 1.25f);
        t.setPadding(0, dp(7), 0, dp(2));
        parent.addView(t);
        return t;
    }

    private Button swBtn(LinearLayout parent, String txt, int color, float weight) {
        Button b = mkBtn(txt, color, 12);
        if (weight > 0) parent.addView(b, weightLp());
        else {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = dp(3); lp.rightMargin = dp(3);
            parent.addView(b, lp);
        }
        return b;
    }

    private void repositionCard(LinearLayout body, LinearLayout root, int idx) {
        try {
            View outer = (View) body.getParent();
            if (outer != null && outer.getParent() == root) {
                root.removeView(outer);
                root.addView(outer, Math.min(idx, root.getChildCount()));
            }
        } catch (Throwable ignored) {}
    }

    private static void setTextIfDiff(TextView tv, String s) {
        if (tv != null && s != null && !s.contentEquals(tv.getText())) tv.setText(s);
    }

    private void copyToClip(String label, String val) {
        android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(android.content.ClipData.newPlainText(label, val));
            toast("已复制" + label + "：" + val);
        }
    }

    private void buildStopWatchExtras() {
        // ---------- 1. 多候选路线与选路线（Tab0 闯关导航，插到页首） ----------
        LinearLayout cCand = UiKit.card(this, root0, "多候选路线与选路线（可推到副屏选路线页）", 1);
        cCand.addView(UiKit.hint(this, "默认驾车算路，绝不降级摩托；可显式切骑行或步行。算好后可推送到副屏「选路线」面板挑选，也可直接导航或内嵌 SDK 导航/模拟/巡航。"));
        LinearLayout modeRow = new LinearLayout(this);
        btnCandModeCar = swBtn(modeRow, "驾车（默认）", UiKit.ACCENT, 1);
        btnCandModeBike = swBtn(modeRow, "骑行", UiKit.GLASS, 1);
        btnCandModeWalk = swBtn(modeRow, "步行", UiKit.GLASS, 1);
        cCand.addView(modeRow, rowLp());
        View.OnClickListener modeClick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (v == btnCandModeBike) extraCandMode = "bike";
                else if (v == btnCandModeWalk) extraCandMode = "walk";
                else extraCandMode = "car";
                BridgeService.panelModeCode = RouteCandidates.modeCode(extraCandMode);
                refreshCandModeBtns();
            }
        };
        btnCandModeCar.setOnClickListener(modeClick);
        btnCandModeBike.setOnClickListener(modeClick);
        btnCandModeWalk.setOnClickListener(modeClick);
        refreshCandModeBtns();

        extraDestInput = UiKit.input(this, "目的地名称，如：广州塔（也可直接在「高德与地图」内嵌地图上点终点）", "");
        cCand.addView(extraDestInput);
        LinearLayout poBtnRow = new LinearLayout(this);
        Button bFindPoi = swBtn(poBtnRow, "搜地点选终点", UiKit.GLASS, 1);
        Button bCalcCand = swBtn(poBtnRow, "算 3 条候选路线", UiKit.ACCENT, 1);
        cCand.addView(poBtnRow, rowLp());
        bFindPoi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchDestForCandidates(); }
        });
        bCalcCand.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { computeCandidatesForCurrentTarget(); }
        });
        extraPoiBox = new LinearLayout(this);
        extraPoiBox.setOrientation(LinearLayout.VERTICAL);
        cCand.addView(extraPoiBox);
        candListBox = new LinearLayout(this);
        candListBox.setOrientation(LinearLayout.VERTICAL);
        cCand.addView(candListBox);
        candSummaryText = swInfo(cCand, RouteCandidates.lastComputeMsg, UiKit.TEXT_MID);

        LinearLayout pushRow = new LinearLayout(this);
        Button bPushBoard = swBtn(pushRow, "推候选到副屏选路线页", UiKit.GREEN, 1);
        Button bStartTracker = swBtn(pushRow, "开始导航（选中路线）", UiKit.ACCENT, 1);
        cCand.addView(pushRow, rowLp());
        bPushBoard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pushCandidatesNow(true); }
        });
        bStartTracker.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startTrackerCandidateNav(); }
        });

        LinearLayout sdkNavRow = new LinearLayout(this);
        Button bSdkGps = swBtn(sdkNavRow, "SDK GPS 导航", UiKit.GLASS, 1);
        Button bSdkEmu = swBtn(sdkNavRow, "模拟导航", UiKit.GLASS, 1);
        Button bSdkStop = swBtn(sdkNavRow, "停止 SDK", UiKit.GLASS, 1);
        cCand.addView(sdkNavRow, rowLp());
        bSdkGps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startSdkNavFromCandidates(false); }
        });
        bSdkEmu.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startSdkNavFromCandidates(true); }
        });
        bSdkStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { AmapSdkEngine.get(MainActivity.this).stopAll(); } catch (Throwable ignored) {}
                NavStore.sdkNavActive = false; NavStore.cruiseActive = false;
                toast("已停止内嵌 SDK 导航与巡航");
            }
        });

        LinearLayout cruiseRow = new LinearLayout(this);
        btnCruiseToggle = swBtn(cruiseRow, "开启智能巡航", UiKit.GLASS, 1);
        Button bOpenRouteBoard = swBtn(cruiseRow, "打开副屏选路线页", UiKit.GLASS, 1);
        cCand.addView(cruiseRow, rowLp());
        btnCruiseToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleSdkCruise(); }
        });
        bOpenRouteBoard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BridgeService.ensureServiceAwake(MainActivity.this);
                BridgeService bs = BridgeService.activeInstance;
                if (bs != null) bs.openRoutePickerOnBoard(); else openBoardHttp("/routeopts?open=1", "已请求副屏打开选路线页");
                toast("已请求副屏打开「选路线」面板（未算路时可用周边快捷钮）");
            }
        });
        sdkEngineText = swInfo(cCand, "", UiKit.TEXT_HI);
        repositionCard(cCand, root0, 1);

        // ---------- 2. 收音机与 MP3 播客（Tab1 副屏道具，插到页首） ----------
        LinearLayout cRad = UiKit.card(this, root1, "收音机与 MP3 播客（副屏本机拉流外放）", 2);
        cRad.addView(UiKit.hint(this, "音频由副屏本机 Wi-Fi 直连拉流并经 ES8311 喇叭外放，不走手机蓝牙转发。仅播放时外放，退出收音机页、暂停或语音唤醒立即停流让出音频通道。控制与推 RSS 需手机与副屏在同一 Wi-Fi。"));
        LinearLayout rRow1 = new LinearLayout(this);
        addRadioBtn(rRow1, "打开收音机页", "/radio?cmd=open", "副屏已打开收音机页");
        addRadioBtn(rRow1, "播放", "/radio?cmd=play", "已发送播放");
        addRadioBtn(rRow1, "暂停", "/radio?cmd=pause", "已暂停收音机");
        addRadioBtn(rRow1, "退出停音", "/radio?cmd=close", "已退出收音机并停音");
        cRad.addView(rRow1, rowLp());
        LinearLayout rRow2 = new LinearLayout(this);
        addRadioBtn(rRow2, "上一台", "/radio?cmd=prev", "已切上一台");
        addRadioBtn(rRow2, "下一台", "/radio?cmd=next", "已切下一台");
        addRadioBtn(rRow2, "Menu 选台", "/radio?cmd=menu&cat=0", "副屏已打开选台菜单");
        addRadioBtn(rRow2, "播客列表页", "/radio?cmd=menu&cat=4", "副屏已切到播客列表");
        cRad.addView(rRow2, rowLp());

        SettingWidgets.subhead(cRad, "内置台快速试听（亦可直接在副屏点台卡）");
        String[] stNames = {"中文即时新闻", "宝岛联播网", "城市广播网", "NPR 英语新闻", "亚洲热歌台", "华语流行台"};
        int[] stIdx = {1, 2, 3, 16, 19, 20};
        LinearLayout stRow1 = new LinearLayout(this);
        LinearLayout stRow2 = new LinearLayout(this);
        for (int i = 0; i < stNames.length; i++) {
            final int idx = stIdx[i];
            Button b = mkBtn(stNames[i], UiKit.GLASS, 11);
            b.setTextColor(UiKit.TEXT_HI);
            if (i < 3) stRow1.addView(b, weightLp()); else stRow2.addView(b, weightLp());
            final String p = "/radio?cmd=idx&i=" + idx;
            final String okm = "正在切换到「" + stNames[i] + "」";
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { doBoardGet(p, okm); }
            });
        }
        cRad.addView(stRow1, rowLp());
        cRad.addView(stRow2, rowLp());

        SettingWidgets.divider(cRad);
        SettingWidgets.subhead(cRad, "MP3 播客：RSS 订阅列表推送 或 单集直链即点即播");
        rssInput = UiKit.input(this, "RSS 地址（解析 MP3 单集，不支持 m3u8 / m4a）", sp.getString("pod_rss", "https://feeds.npr.org/510289/podcast.xml"));
        cRad.addView(rssInput);
        Button bRss = mkBtn("拉取 RSS 并推到副屏播客列表", UiKit.ACCENT, 13);
        bRss.setLayoutParams(fullLp());
        cRad.addView(bRss);
        bRss.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String url = rssInput.getText().toString().trim();
                if (!url.startsWith("http")) { toast("请输入以 http 开头的 RSS 地址"); return; }
                sp.edit().putString("pod_rss", url).apply();
                BridgeService.ensureServiceAwake(MainActivity.this);
                radioPodStatusText.setText("正在拉取 RSS（仅提取 MP3 enclosure）…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final List<PodcastBridge.Episode> eps = PodcastBridge.fetchRss(url, 16);
                            final String json = PodcastBridge.toBoardJson(eps, true);
                            final String okm = "已解析并推送 " + eps.size() + " 集 MP3 到副屏播客页";
                            postJsonToBoard("/radio", json, okm);
                        } catch (final Exception e) {
                            final String err = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    PodcastBridge.statusText = "RSS 拉取失败：" + err;
                                    setTextIfDiff(radioPodStatusText, PodcastBridge.statusText + "（手机需能访问该 RSS 地址；首版仅支持 MP3）");
                                    toast("RSS 拉取失败：" + err);
                                }
                            });
                        }
                    }
                }, "pod-rss-fetch").start();
            }
        });
        mp3UrlInput = UiKit.input(this, "单集 MP3 直链 URL（http/https 开头，.mp3 或音频流）", "");
        cRad.addView(mp3UrlInput);
        Button bMp3 = mkBtn("直接播放这个 MP3 链接（断点续播）", UiKit.GREEN, 13);
        bMp3.setLayoutParams(fullLp());
        cRad.addView(bMp3);
        bMp3.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String u = mp3UrlInput.getText().toString().trim();
                if (!u.startsWith("http")) { toast("请输入以 http 开头的 MP3 链接"); return; }
                BridgeService.ensureServiceAwake(MainActivity.this);
                try {
                    String tail = u.substring(u.lastIndexOf('/') + 1);
                    if (tail.length() > 36) tail = tail.substring(0, 36);
                    String json = PodcastBridge.playSingleJson(u, tail.length() > 0 ? tail : "MP3 单集");
                    postJsonToBoard("/radio", json, "已把 MP3 链接推给副屏播放");
                } catch (Exception e) {
                    toast("生成播客指令失败：" + e.getMessage());
                }
            }
        });
        radioPodStatusText = swInfo(cRad, PodcastBridge.statusText, UiKit.TEXT_HI);
        repositionCard(cRad, root1, 1);
        buildBadgeCard();

        // ---------- 3. 巡航、高德镜像与周边快捷（Tab1） ----------
        LinearLayout cMir = UiKit.card(this, root1, "巡航 · 高德镜像多数据源与周边找点", 3);
        LinearLayout mRow1 = new LinearLayout(this);
        Button bMirrorTg = swBtn(mRow1, "切换高德App同步", UiKit.GLASS, 1);
        Button bMirrorFix = swBtn(mRow1, "一键修复高德同步", UiKit.ACCENT, 1);
        cMir.addView(mRow1, rowLp());
        bMirrorTg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setMirrorAmap(!NavStore.mirrorAmapEnabled); }
        });
        bMirrorFix.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { repairMirrorSync(); }
        });
        LinearLayout a11yRow = new LinearLayout(this);
        Button bA11y = swBtn(a11yRow, "去开启无障碍读屏（高德同步第二数据源）", UiKit.GREEN, 1);
        cMir.addView(a11yRow, rowLp());
        bA11y.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    toast("请在无障碍列表找到「马里奥无障碍读屏」并打开，返回后 1.5s 节流读高德控件");
                } catch (Throwable t) {
                    toast("请手动进入系统设置 → 无障碍，开启「马里奥无障碍读屏」");
                }
            }
        });
        SettingWidgets.subhead(cMir, "周边快捷找点（手机搜附近并算路线推到副屏选路线页，非收藏）");
        String[] poiKws = {"加油站", "服务区", "停车场", "洗手间"};
        LinearLayout pRow1 = new LinearLayout(this);
        LinearLayout pRow2 = new LinearLayout(this);
        for (int i = 0; i < poiKws.length; i++) {
            final String kw = poiKws[i];
            Button b = mkBtn(kw, UiKit.GLASS, 12);
            b.setTextColor(UiKit.TEXT_HI);
            if (i < 2) pRow1.addView(b, weightLp()); else pRow2.addView(b, weightLp());
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    BridgeService.runPanelCommand(MainActivity.this, "POI|" + kw);
                    toast("正在搜索附近「" + kw + "」并计算候选路线推到副屏…");
                }
            });
        }
        cMir.addView(pRow1, rowLp());
        cMir.addView(pRow2, rowLp());
        mirrorExtraText = swInfo(cMir, "", UiKit.TEXT_MID);

        // ---------- 4. 来电提醒与骑行轨迹 GPX（Tab1） ----------
        LinearLayout cCall = UiKit.card(this, root1, "来电横幅提醒与骑行轨迹 GPX", 4);
        LinearLayout cRow1 = new LinearLayout(this);
        btnCallToggle = swBtn(cRow1, "来电横幅：开", UiKit.GREEN, 1);
        Button bCallPerm = swBtn(cRow1, "授予电话/通讯录权限", UiKit.GLASS, 1);
        cCall.addView(cRow1, rowLp());
        btnCallToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                NavStore.callShowEnabled = !sp.getBoolean("call_show", true);
                sp.edit().putBoolean("call_show", NavStore.callShowEnabled).apply();
                if (!NavStore.callShowEnabled) NavStore.callBanner = "";
                BridgeService.refreshCallWatcherStatic(MainActivity.this);
                refreshCallRideButtons();
                toast(NavStore.callShowEnabled ? "已开启来电副屏顶部横幅（需授予电话权限）" : "已关闭来电横幅提醒");
            }
        });
        bCallPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    if (Build.VERSION.SDK_INT >= 23) {
                        requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE,
                                Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS}, 43);
                    }
                } catch (Throwable t) {
                    toast("请在系统设置 → 应用权限中手动允许电话与通讯录权限");
                }
            }
        });
        cCall.addView(UiKit.hint(this, "授权后手机响铃时副屏顶部弹出红底来电横幅，接听/挂断自动清除。轨迹记录在手机移动速度 ≥4km/h 时自动开录、静止 3 分钟自动收尾，不打扰导航。"));

        LinearLayout cRow2 = new LinearLayout(this);
        btnRideToggle = swBtn(cRow2, "轨迹自动记录：开", UiKit.GREEN, 1);
        Button bRideStop = swBtn(cRow2, "结束当前段", UiKit.GLASS, 1);
        Button bRideRefresh = swBtn(cRow2, "刷新轨迹", UiKit.GLASS, 1);
        cCall.addView(cRow2, rowLp());
        btnRideToggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                RideRecorder.init(MainActivity.this);
                boolean on = !RideRecorder.isEnabled();
                RideRecorder.setEnabled(MainActivity.this, on);
                refreshCallRideButtons();
                toast(on ? "已开启速度触发行程自动记录" : "已关闭自动记录（当前段会保存）");
            }
        });
        bRideStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Thread(new Runnable() {
                    @Override public void run() {
                        RideRecorder.stopRide();
                        runOnUiThread(new Runnable() {
                            @Override public void run() { refreshRideList(); toast("当前轨迹段已收尾保存"); }
                        });
                    }
                }, "ride-stop").start();
            }
        });
        bRideRefresh.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refreshRideList(); toast("轨迹列表已刷新"); }
        });
        rideListBox = new LinearLayout(this);
        rideListBox.setOrientation(LinearLayout.VERTICAL);
        cCall.addView(rideListBox);
        callRideStatusText = swInfo(cCall, "", UiKit.TEXT_MID);
        refreshCallRideButtons();
        refreshRideList();

        // ---------- 5. 高德 Android Key 与内嵌地图（Tab2 高德与地图） ----------
        LinearLayout cMap = UiKit.card(this, root2, "高德 Android Key 与内嵌地图（多候选画线 + 点图选终点）", 5);
        cMap.addView(UiKit.hint(this, "Android Key 用于高德 Android SDK（内嵌地图/定位/内嵌导航算路），和上方「Web 服务 Key」（REST 搜索算路）是两种 Key，请分别填写。去高德开放平台创建「Android 平台」应用时填入下方包名与签名 SHA1。"));
        String realSha1 = Keys.signSha1(this);
        mapHintText = swInfo(cMap, "固定包名：" + Keys.FIXED_PKG + "\n固定签名 SHA1：" + Keys.EXPECTED_SHA1
                + "\n当前安装包实测 SHA1：" + realSha1
                + (Keys.EXPECTED_SHA1.equals(realSha1) ? "（与固定签名一致）" : "（注意：当前不是固定签名包！若已装旧临时签名版请先卸载再装固定签名版，或先用实测 SHA1 申请）")
                + "\n" + Keys.applyInfo, UiKit.TEXT_HI);
        LinearLayout kCopyRow = new LinearLayout(this);
        Button bCopyPkg = swBtn(kCopyRow, "复制包名", UiKit.GLASS, 1);
        Button bCopySha = swBtn(kCopyRow, "复制实测签名 SHA1", UiKit.GLASS, 1);
        cMap.addView(kCopyRow, rowLp());
        bCopyPkg.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClip("包名", Keys.FIXED_PKG); }
        });
        bCopySha.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { copyToClip("签名 SHA1", Keys.signSha1(MainActivity.this)); }
        });

        sdkKeyInput = UiKit.input(this, "粘贴高德 Android 平台 Key（32 位左右）", Keys.userSdkKey(this));
        cMap.addView(sdkKeyInput);
        LinearLayout kSaveRow = new LinearLayout(this);
        Button bSaveSdkKey = swBtn(kSaveRow, "保存 Android Key", UiKit.GREEN, 1);
        Button bSaveRestart = swBtn(kSaveRow, "保存并重启 APP", UiKit.ACCENT, 1);
        cMap.addView(kSaveRow, rowLp());
        bSaveSdkKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String k = sdkKeyInput.getText().toString().trim();
                boolean changed = Keys.saveSdkKey(MainActivity.this, k);
                Keys.apply(MainActivity.this);
                toast(changed ? "Android Key 已保存（重启 APP 后地图与 SDK 干净生效）" : "Android Key 已保存，内容未变化");
            }
        });
        bSaveRestart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Keys.saveSdkKey(MainActivity.this, sdkKeyInput.getText().toString().trim());
                Keys.restartApp(MainActivity.this);
            }
        });

        if (Keys.hasSdkKey(this)) {
            try {
                Keys.apply(this);
                sdkMapView = new com.amap.api.maps.MapView(this);
                sdkMapView.onCreate(new Bundle());
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
                mlp.topMargin = dp(10);
                cMap.addView(sdkMapView, mlp);
                sdkAMap = sdkMapView.getMap();
                if (sdkAMap != null) {
                    sdkAMap.setTrafficEnabled(true);
                    sdkAMap.setOnMapClickListener(new com.amap.api.maps.AMap.OnMapClickListener() {
                        @Override public void onMapClick(com.amap.api.maps.model.LatLng latLng) {
                            if (latLng != null) computeCandidatesForGcj(latLng.longitude, latLng.latitude, "地图选点");
                        }
                    });
                    double[] gcj = ChinaCoord.wgsToGcj(116.397, 39.908);
                    if (NavStore.hasGps) gcj = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                    sdkAMap.moveCamera(com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(
                            new com.amap.api.maps.model.LatLng(gcj[1], gcj[0]), 12.0f));
                }
                cMap.addView(UiKit.hint(this, "点地图任意位置即可作为终点立即计算最多 3 条候选路线并画线（红线为选中路线，灰线为备选），选好可切回「闯关导航」页发起导航。"));
            } catch (Throwable t) {
                sdkAMap = null;
                cMap.addView(UiKit.hint(this, "内嵌地图初始化异常：" + t.getClass().getSimpleName() + " " + t.getMessage() + "（请核对 Android Key 包名与 SHA1 绑定）"));
            }
        } else {
            cMap.addView(UiKit.hint(this, "尚未填写 Android Key，地图未加载。填入 Android Key 并点「保存并重启 APP」后，这里会出现可交互的高德地图。上方「Web 服务 Key」算路功能不受影响。"));
        }
        repositionCard(cMap, root2, 2);
    }

    private void addRadioBtn(LinearLayout row, String text, final String path, final String okMsg) {
        Button b = mkBtn(text, UiKit.GLASS, 11);
        b.setTextColor(UiKit.TEXT_HI);
        row.addView(b, weightLp());
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet(path, okMsg); }
        });
    }

    private void refreshCandModeBtns() {
        recolorButton(btnCandModeCar, "驾车（默认）", "car".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
        recolorButton(btnCandModeBike, "骑行", "bike".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
        recolorButton(btnCandModeWalk, "步行", "walk".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
    }

    private void searchDestForCandidates() {
        final String key = keyInput.getText().toString().trim();
        final String kw = extraDestInput.getText().toString().trim();
        if (key.length() == 0) { toast("按地名搜索终点需上方 Web 服务 Key；也可以直接在下方内嵌地图点选终点（需 Android Key）"); return; }
        if (kw.length() == 0) { toast("请输入目的地名称"); return; }
        sp.edit().putString("amap_key", key).apply();
        setTextIfDiff(candSummaryText, "正在搜索「" + kw + "」…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    final List<AmapNav.Poi> list = AmapNav.searchPoi(key, kw);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            extraPoiBox.removeAllViews();
                            if (list == null || list.isEmpty()) {
                                setTextIfDiff(candSummaryText, "未搜到「" + kw + "」，请换个关键词");
                                return;
                            }
                            for (int i = 0; i < list.size() && i < 6; i++) {
                                final AmapNav.Poi p = list.get(i);
                                Button b = mkBtn(p.name + "（" + shortAddr(p.addr) + "）", UiKit.GLASS, 12);
                                b.setTextColor(UiKit.TEXT_HI);
                                b.setLayoutParams(fullLp());
                                extraPoiBox.addView(b);
                                b.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        hasSelDest = true;
                                        selDestLonGcj = p.lonGcj; selDestLatGcj = p.latGcj; selDestName = p.name;
                                        extraPoiBox.removeAllViews();
                                        computeCandidatesForGcj(p.lonGcj, p.latGcj, p.name);
                                    }
                                });
                            }
                            setTextIfDiff(candSummaryText, "搜到 " + list.size() + " 个候选地点，点上方一个立即算 3 条候选路线");
                        }
                    });
                } catch (final Exception e) {
                    final String err = e.getMessage() != null ? e.getMessage() : "搜索异常";
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setTextIfDiff(candSummaryText, "搜索失败：" + err);
                            toast(err);
                        }
                    });
                }
            }
        }, "cand-poi-search").start();
    }

    private void computeCandidatesForCurrentTarget() {
        if (hasSelDest) {
            computeCandidatesForGcj(selDestLonGcj, selDestLatGcj, selDestName);
        } else if (selectedPoi != null) {
            computeCandidatesForGcj(selectedPoi.lonGcj, selectedPoi.latGcj, selectedPoi.name);
        } else {
            double[] xy = parseLonLat(extraDestInput.getText().toString().trim());
            if (xy != null) computeCandidatesForGcj(xy[0], xy[1], "坐标终点");
            else toast("请先点「搜地点选终点」选一个地点，或在「高德与地图」内嵌地图上点选终点");
        }
    }

    private void computeCandidatesForGcj(final double dLonGcj, final double dLatGcj, final String dName) {
        final String webKey = keyInput.getText().toString().trim();
        if (webKey.length() > 0) sp.edit().putString("amap_key", webKey).apply();
        final String mMode = extraCandMode;
        BridgeService.ensureServiceAwake(this);
        setTextIfDiff(candSummaryText, "正在获取手机定位并计算到「" + dName + "」的候选路线…");
        new Thread(new Runnable() {
            @Override public void run() {
                double[] origin = null;
                if (NavStore.hasGps && NavStore.lat != 0) origin = new double[]{NavStore.lat, NavStore.lon};
                if (origin == null) origin = getOriginLocation(6);
                if (origin == null || origin[0] == 0) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setTextIfDiff(candSummaryText, "尚未获取到手机 GPS 定位，请开启定位权限后重试（搜索与算路都需要起点坐标）");
                            toast("请先开启手机定位权限并确保 GPS 可用");
                        }
                    });
                    return;
                }
                RouteCandidates.computeAsync(MainActivity.this, webKey, mMode, origin[0], origin[1], dLonGcj, dLatGcj, dName,
                        Keys.hasSdkKey(MainActivity.this), new RouteCandidates.RouteComputeListener() {
                            @Override public void onDone(final List<AmapNav.RoutePlan> plans, final String msg) {
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        renderCandidateButtons(msg);
                                        drawCandidatesOnMap();
                                    }
                                });
                            }
                        });
            }
        }, "cand-origin").start();
    }

    private void renderCandidateButtons(String msg) {
        if (candListBox == null) return;
        candListBox.removeAllViews();
        List<AmapNav.RoutePlan> list = NavStore.candidates;
        int sel = NavStore.selectedCandIdx;
        if (list != null) {
            for (int i = 0; i < list.size() && i < 3; i++) {
                AmapNav.RoutePlan r = list.get(i);
                final int idx = i;
                String label = (i + 1) + ". " + Math.max(1, r.totalDurS / 60) + "分钟 · "
                        + String.format(java.util.Locale.US, "%.1f", r.totalM / 1000.0) + "km"
                        + (r.lights >= 0 ? " · 灯" + r.lights : "")
                        + (r.labelTag != null && r.labelTag.length() > 0 ? " · " + r.labelTag : "")
                        + (i == sel ? "  [当前选中]" : "");
                Button b = mkBtn(label, i == sel ? UiKit.ACCENT : UiKit.GLASS, 12);
                b.setTextColor(i == sel ? Color.WHITE : UiKit.TEXT_HI);
                b.setLayoutParams(fullLp());
                candListBox.addView(b);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { selectCandidate(idx); }
                });
            }
        }
        setTextIfDiff(candSummaryText, msg + (NavStore.candDestName.length() > 0 ? "\n目的地：" + NavStore.candDestName + "（点路线可切换选中）" : ""));
    }

    private void selectCandidate(int i) {
        List<AmapNav.RoutePlan> list = NavStore.candidates;
        if (list == null || i < 0 || i >= list.size()) return;
        NavStore.selectedCandIdx = i;
        renderCandidateButtons(RouteCandidates.lastComputeMsg);
        drawCandidatesOnMap();
        pushCandidatesNow(false);
        BridgeService.runPanelCommand(this, "SEL|" + i);
    }

    private void drawCandidatesOnMap() {
        if (sdkAMap == null) return;
        try {
            sdkAMap.clear();
            List<AmapNav.RoutePlan> list = NavStore.candidates;
            int sel = NavStore.selectedCandIdx;
            if (list != null && !list.isEmpty()) {
                int[] order = new int[3];
                int k = 0;
                for (int pass = 0; pass < 2; pass++) {
                    for (int i = 0; i < list.size() && i < 3; i++) {
                        if ((i == sel) == (pass == 1)) order[k++] = i;
                    }
                }
                for (int oi = 0; oi < k; oi++) {
                    int i = order[oi];
                    AmapNav.RoutePlan r = list.get(i);
                    if (r.lats == null || r.lats.length < 2) continue;
                    com.amap.api.maps.model.PolylineOptions po = new com.amap.api.maps.model.PolylineOptions();
                    po.width(i == sel ? 10f : 5f);
                    po.color(i == sel ? 0xFFE52521 : 0x886B7280);
                    int n = r.lats.length;
                    int step = Math.max(1, n / 160);
                    for (int j = 0; j < n; j += step) {
                        double[] g = ChinaCoord.wgsToGcj(r.lons[j], r.lats[j]);
                        po.add(new com.amap.api.maps.model.LatLng(g[1], g[0]));
                    }
                    double[] ge = ChinaCoord.wgsToGcj(r.lons[n - 1], r.lats[n - 1]);
                    po.add(new com.amap.api.maps.model.LatLng(ge[1], ge[0]));
                    sdkAMap.addPolyline(po);
                }
                com.amap.api.maps.model.LatLng endLL = new com.amap.api.maps.model.LatLng(NavStore.candDestLatGcj, NavStore.candDestLonGcj);
                sdkAMap.addMarker(new com.amap.api.maps.model.MarkerOptions().position(endLL).title(NavStore.candDestName));
                sdkAMap.moveCamera(com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(endLL, 12.5f));
            }
        } catch (Throwable t) {
            toast("地图画线异常：" + t.getMessage());
        }
    }

    private void pushCandidatesNow(boolean openPage) {
        if (NavStore.candidates == null || NavStore.candidates.isEmpty()) {
            toast("当前还没有候选路线，请先算 3 条候选路线");
            return;
        }
        BridgeService.ensureServiceAwake(this);
        final byte[] pkt = RouteCandidates.packForBoard(NavStore.candidates, NavStore.selectedCandIdx,
                RouteCandidates.modeCode(extraCandMode));
        BridgeService bs = BridgeService.activeInstance;
        if (bs != null) {
            bs.pushRouteOptionsBinary(pkt, openPage);
            toast("已通过 BLE + WiFi 下发候选到副屏" + (openPage ? "并打开选路线页" : "（选中项已同步）"));
        } else {
            postBytesToBoard(openPage ? "/routeopts?open=1" : "/routeopts", pkt);
            toast("已通过 WiFi 下发候选到副屏");
        }
    }

    private void startTrackerCandidateNav() {
        List<AmapNav.RoutePlan> list = NavStore.candidates;
        if (list == null || list.isEmpty()) { toast("请先算候选路线"); return; }
        int idx = NavStore.selectedCandIdx;
        if (idx < 0 || idx >= list.size()) idx = 0;
        final AmapNav.RoutePlan rp = list.get(idx);
        NavStore.mirrorAmapEnabled = false;
        sp.edit().putBoolean("mirror_amap", false).apply();
        refreshMirrorBtn();
        BridgeService.ensureServiceAwake(this);
        uiHandler.post(new Runnable() {
            private int tries = 0;
            @Override public void run() {
                BridgeService s = BridgeService.activeInstance;
                if (s != null) {
                    s.startCandidateTrackerNav(rp);
                    toast("已开始导航到「" + rp.name + "」（由 Tracker 推送转向与 3D 路线到副屏）");
                } else if (++tries < 10) {
                    uiHandler.postDelayed(this, 250);
                } else {
                    toast("后台推送服务未就绪，请重试");
                }
            }
        });
    }

    private void startSdkNavFromCandidates(final boolean emulator) {
        if (!Keys.hasSdkKey(this)) { toast("SDK 导航需先在「高德与地图」填 Android Key 并重启 APP"); return; }
        List<AmapNav.RoutePlan> list = NavStore.candidates;
        if (list == null || list.isEmpty()) { toast("请先算候选路线（有 Android Key 时优先走 SDK 算路）"); return; }
        int idx = NavStore.selectedCandIdx;
        if (idx < 0 || idx >= list.size()) idx = 0;
        final AmapNav.RoutePlan rp = list.get(idx);
        NavStore.mirrorAmapEnabled = false;
        sp.edit().putBoolean("mirror_amap", false).apply();
        refreshMirrorBtn();
        BridgeService.notifySdkNavStarted(this);
        toast("正在启动内嵌 SDK " + (emulator ? "模拟导航" : "GPS 导航") + "…");
        new Thread(new Runnable() {
            @Override public void run() {
                final String err = AmapSdkEngine.get(MainActivity.this).startNavigation(rp, emulator);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        toast(err == null ? (emulator ? "SDK 模拟导航已启动（结果同步推副屏）" : "SDK GPS 导航已启动（结果同步推副屏）")
                                : "SDK 导航启动失败：" + err);
                    }
                });
            }
        }, "sdk-start-nav").start();
    }

    private void toggleSdkCruise() {
        if (NavStore.cruiseActive) {
            AmapSdkEngine.get(this).stopAll();
            NavStore.cruiseActive = false;
            NavStore.sdkNavActive = false;
            toast("已停止智能巡航");
            refreshCallRideButtons();
            return;
        }
        if (!Keys.hasSdkKey(this)) { toast("智能巡航需先填 Android Key 并重启 APP"); return; }
        NavStore.mirrorAmapEnabled = false;
        sp.edit().putBoolean("mirror_amap", false).apply();
        refreshMirrorBtn();
        BridgeService.notifySdkNavStarted(this);
        new Thread(new Runnable() {
            @Override public void run() {
                AmapSdkEngine.get(MainActivity.this).startCruise();
                try { Thread.sleep(400); } catch (InterruptedException ignored) {}
                runOnUiThread(new Runnable() {
                    @Override public void run() { toast("已请求开启智能巡航：" + AmapSdkEngine.statusText); }
                });
            }
        }, "sdk-cruise").start();
    }

    private static final int[] BADGE_BG_COLORS = {
        Color.rgb(16, 20, 28), Color.rgb(255, 255, 255), Color.rgb(255, 246, 229), Color.rgb(27, 58, 92),
        Color.rgb(247, 198, 217), Color.rgb(255, 199, 44), Color.rgb(28, 78, 56), Color.rgb(43, 30, 75)
    };
    private static final String[] BADGE_BG_NAMES = {"曜石黑", "纯白", "奶白", "冰蓝", "樱花粉", "问号金", "森林绿", "星空紫"};

    private void buildBadgeCard() {
        LinearLayout cBadge = UiKit.card(this, root1, "电子徽章（手机选图上传到副屏 6 槽位）", 1);
        cBadge.addView(UiKit.hint(this, "流程：选槽位 1~6 → 从相册选图 → 调缩放或直接拖动图片调位置、选背景色 → 点「上传」。APP 会把当前预览按 480×480 高清 JPEG 发给副屏，所见即所得。插 TF 卡自动存卡断电不丢；未插 TF 卡仅存在内存里、断电清空。上传/控制需手机与副屏连同一 Wi-Fi。"));

        // StopWatch 电子徽章风格：圆形大预览居顶，所见即所得
        LinearLayout ivWrap = new LinearLayout(this);
        ivWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        badgePreviewIv = new ImageView(this);
        badgePreviewIv.setLayoutParams(new LinearLayout.LayoutParams(dp(260), dp(260)));
        android.graphics.drawable.GradientDrawable bdShape = new android.graphics.drawable.GradientDrawable();
        bdShape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        bdShape.setColor(Color.TRANSPARENT);
        bdShape.setStroke(dp(2), UiKit.BORDER);
        badgePreviewIv.setBackground(bdShape);
        badgePreviewIv.setScaleType(ImageView.ScaleType.FIT_XY);
        ivWrap.addView(badgePreviewIv);
        cBadge.addView(ivWrap, fullLp());
        cBadge.addView(UiKit.hint(this, "在圆形预览图上按住拖动即可微调人物/主体位置；Zoom 与背景色实时烘进 480×480 高清图，副屏 320×320 全屏 1:1 显示。"));

        SettingWidgets.subhead(cBadge, "Upload To Selected Slot · 目标槽位（* 表示副屏该槽已有图）");
        LinearLayout slotRow = new LinearLayout(this);
        for (int i = 0; i < 6; i++) {
            final int sIdx = i + 1;
            Button b = mkBtn(String.valueOf(sIdx), i == 0 ? UiKit.ACCENT : UiKit.GLASS, 14);
            badgeSlotBtns[i] = b;
            slotRow.addView(b, weightLp());
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { badgeSlot = sIdx; refreshBadgeSlotBtns(); }
            });
        }
        cBadge.addView(slotRow, rowLp());

        LinearLayout zRow = new LinearLayout(this);
        zRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bZOut = mkBtn("－", UiKit.GLASS, 15);
        Button bZIn = mkBtn("＋", UiKit.GLASS, 15);
        SeekBar zSeek = new SeekBar(this);
        zSeek.setMax(170); // 50..220
        zSeek.setProgress(badgeZoomPct - 50);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        slp.leftMargin = dp(6); slp.rightMargin = dp(6);
        zRow.addView(bZOut, weightLp());
        zRow.addView(zSeek, slp);
        zRow.addView(bZIn, weightLp());
        cBadge.addView(zRow, rowLp());
        badgeZoomLbl = swInfo(cBadge, "缩放 100%（背景色会填充留白）", UiKit.TEXT_HI);

        bZOut.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setBadgeZoom(badgeZoomPct - 10); }
        });
        bZIn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setBadgeZoom(badgeZoomPct + 10); }
        });
        zSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (fromUser) setBadgeZoom(progress + 50);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        badgePreviewIv.setOnTouchListener(new View.OnTouchListener() {
            float lastX = 0f, lastY = 0f;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (badgeSrcBitmap == null) return true;
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    lastX = e.getX(); lastY = e.getY(); return true;
                } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    float k = v.getWidth() > 0 ? (240f / v.getWidth()) : 1f;
                    badgePanX = Math.max(-120f, Math.min(120f, badgePanX + (e.getX() - lastX) * k));
                    badgePanY = Math.max(-120f, Math.min(120f, badgePanY + (e.getY() - lastY) * k));
                    lastX = e.getX(); lastY = e.getY();
                    renderBadgePreview();
                    return true;
                }
                return true;
            }
        });

        SettingWidgets.subhead(cBadge, "留白背景色（与缩放逐像素烘进图片）");
        for (int r = 0; r < 2; r++) {
            LinearLayout bgRow = new LinearLayout(this);
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                final int col = BADGE_BG_COLORS[idx];
                Button b = new Button(this);
                b.setText(BADGE_BG_NAMES[idx]);
                b.setTextSize(12);
                b.setTypeface(UiKit.font(true));
                b.setTextColor(idx == 1 || idx == 2 || idx == 4 || idx == 5 ? Color.rgb(40, 30, 20) : Color.WHITE);
                b.setMinHeight(dp(38));
                b.setPadding(0, 0, 0, 0);
                badgeBgBtns[idx] = b;
                bgRow.addView(b, weightLp());
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { badgeBgColor = col; refreshBadgeBgBtns(); renderBadgePreview(); }
                });
            }
            cBadge.addView(bgRow, rowLp());
        }

        LinearLayout pickRow = new LinearLayout(this);
        Button bPick = mkBtn("选择文件", UiKit.ACCENT, 14);
        Button bReset = mkBtn("复位", UiKit.GLASS, 13);
        pickRow.addView(bPick, weightLp());
        pickRow.addView(bReset, weightLp());
        cBadge.addView(pickRow, rowLp());
        badgeFileName = swInfo(cBadge, "选择文件 · 尚未选择图片", UiKit.TEXT_MID);
        bPick.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent it = new Intent(Intent.ACTION_GET_CONTENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("image/*");
                    startActivityForResult(Intent.createChooser(it, "选择电子徽章图片"), REQ_BADGE_IMG);
                } catch (Throwable t) {
                    toast("无法打开相册：" + t.getMessage());
                }
            }
        });
        bReset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                badgeZoomPct = 100; badgePanX = 0f; badgePanY = 0f;
                badgeZoomLbl.setText("缩放 100%（背景色会填充留白）");
                renderBadgePreview();
            }
        });

        badgeUploadBtn = mkBtn("Upload To Selected Slot · 槽位 1", UiKit.GREEN, 14);
        badgeUploadBtn.setLayoutParams(fullLp());
        cBadge.addView(badgeUploadBtn);
        badgeUploadBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { uploadBadgeToBoard(); }
        });

        LinearLayout opRow1 = new LinearLayout(this);
        Button bShowSlot = mkBtn("切到本槽", UiKit.GLASS, 11);
        Button bOpenBadge = mkBtn("打开徽章页", UiKit.GLASS, 11);
        Button bSlide = mkBtn("轮播开/关", UiKit.GLASS, 11);
        Button bDone = mkBtn("Done", UiKit.ACCENT, 12);
        opRow1.addView(bShowSlot, weightLp());
        opRow1.addView(bOpenBadge, weightLp());
        opRow1.addView(bSlide, weightLp());
        opRow1.addView(bDone, weightLp());
        cBadge.addView(opRow1, rowLp());
        bDone.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet("/api/badge?op=open&slot=" + badgeSlot, "徽章已上屏（滑动切换 / 轮播保持开启）"); refreshBadgeStatusSoon(); }
        });
        bShowSlot.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet("/api/badge?op=slot&slot=" + badgeSlot + "&open=1", "副屏已切到徽章槽位 " + badgeSlot); refreshBadgeStatusSoon(); }
        });
        bOpenBadge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet("/api/badge?op=open&slot=" + badgeSlot, "已请求副屏打开电子徽章页"); refreshBadgeStatusSoon(); }
        });
        bSlide.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet("/api/badge?op=slide", "已切换徽章轮播开关"); refreshBadgeStatusSoon(); }
        });

        LinearLayout opRow2 = new LinearLayout(this);
        Button bRefr = mkBtn("刷新槽位占用状态", UiKit.GLASS, 12);
        Button bDel = mkBtn("删除副屏本槽图片", UiKit.COIN_GOLD, 12);
        opRow2.addView(bRefr, weightLp());
        opRow2.addView(bDel, weightLp());
        cBadge.addView(opRow2, rowLp());
        bRefr.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { refreshBadgeStatus(); }
        });
        bDel.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("删除徽章槽位 " + badgeSlot)
                        .setMessage("确定清空副屏第 " + badgeSlot + " 号槽位的图片吗？（若插了 TF 卡，卡内 slot" + badgeSlot + ".jpg 也会一并删除）")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                doBoardGet("/api/badge?op=del&slot=" + badgeSlot, "已删除槽位 " + badgeSlot);
                                refreshBadgeStatusSoon();
                            }
                        }).show();
            }
        });

        badgeInfo = swInfo(cBadge, "尚未查询槽位状态（点「刷新槽位占用状态」或上传后自动刷新）", UiKit.TEXT_MID);
        refreshBadgeBgBtns();
        refreshBadgeSlotBtns();
        renderBadgePreview();
        repositionCard(cBadge, root1, 1);
    }

    private void setBadgeZoom(int z) {
        if (z < 50) z = 50;
        if (z > 220) z = 220;
        badgeZoomPct = z;
        if (badgeZoomLbl != null) badgeZoomLbl.setText("缩放 " + badgeZoomPct + "%（50% ~ 220%）");
        renderBadgePreview();
    }

    private void refreshBadgeBgBtns() {
        for (int i = 0; i < badgeBgBtns.length; i++) {
            Button b = badgeBgBtns[i];
            if (b == null) continue;
            int col = BADGE_BG_COLORS[i];
            boolean sel = (col == badgeBgColor);
            b.setBackground(UiKit.shapeStroke(col, sel ? Color.rgb(255, 183, 3) : UiKit.BORDER, dp(6), sel ? 3 : 1));
        }
    }

    private void refreshBadgeSlotBtns() {
        for (int i = 0; i < badgeSlotBtns.length; i++) {
            Button b = badgeSlotBtns[i];
            if (b == null) continue;
            boolean sel = (i + 1 == badgeSlot);
            boolean has = (badgeMask & (1 << i)) != 0;
            recolorButton(b, (i + 1) + (has ? "*" : ""), sel ? UiKit.ACCENT : (has ? UiKit.GREEN : UiKit.GLASS));
        }
        if (badgeUploadBtn != null) badgeUploadBtn.setText("Upload To Selected Slot · 槽位 " + badgeSlot);
    }

    private Bitmap drawBadgeToBitmap() {
        // 480x480 高清烘图：副屏 320x320 全屏 1:1 清晰显示，拖动/缩放仍沿用 240 逻辑坐标（乘 2 映射）
        if (badgeCanvasBmp == null || badgeCanvasBmp.getWidth() != 480) {
            badgeCanvasBmp = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888);
            badgeCanvas = new Canvas(badgeCanvasBmp);
        }
        badgeCanvas.drawColor(badgeBgColor);
        if (badgeSrcBitmap != null) {
            int sw = badgeSrcBitmap.getWidth(), sh = badgeSrcBitmap.getHeight();
            float base = Math.min(480f / sw, 480f / sh);
            float sc = base * (badgeZoomPct / 100f);
            float dw = sw * sc, dh = sh * sc;
            float cx = 240f + badgePanX * 2f, cy = 240f + badgePanY * 2f;
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            badgeCanvas.drawBitmap(badgeSrcBitmap, null, new RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), p);
        } else {
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.rgb(150, 162, 180));
            tp.setTextSize(30f);
            tp.setTextAlign(Paint.Align.CENTER);
            badgeCanvas.drawText("点下方「从相册选图」", 240f, 224f, tp);
            badgeCanvas.drawText("高清 480x480 → 副屏 320x320", 240f, 268f, tp);
        }
        return badgeCanvasBmp;
    }

    private void renderBadgePreview() {
        if (badgePreviewIv == null) return;
        Bitmap b = drawBadgeToBitmap();
        if (badgeRoundBmp == null || badgeRoundBmp.getWidth() != 480) {
            badgeRoundBmp = Bitmap.createBitmap(480, 480, Bitmap.Config.ARGB_8888);
        }
        Canvas rc = new Canvas(badgeRoundBmp);
        rc.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR);
        android.graphics.Paint mp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        mp.setColor(Color.WHITE);
        rc.drawCircle(240f, 240f, 238f, mp);
        mp.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN));
        rc.drawBitmap(b, 0f, 0f, mp);
        mp.setXfermode(null);
        badgePreviewIv.setImageBitmap(badgeRoundBmp);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_BADGE_IMG) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        toast("正在读取图片…");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    BitmapFactory.Options bounds = new BitmapFactory.Options();
                    bounds.inJustDecodeBounds = true;
                    InputStream in1 = getContentResolver().openInputStream(uri);
                    if (in1 == null) throw new RuntimeException("读不到图片流");
                    BitmapFactory.decodeStream(in1, null, bounds);
                    try { in1.close(); } catch (Throwable ignored) {}
                    int sample = 1;
                    while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2;
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inSampleSize = sample;
                    InputStream in2 = getContentResolver().openInputStream(uri);
                    if (in2 == null) throw new RuntimeException("读不到图片流");
                    final Bitmap bmp = BitmapFactory.decodeStream(in2, null, opts);
                    try { in2.close(); } catch (Throwable ignored) {}
                    if (bmp == null) throw new RuntimeException("图片解码失败");
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            badgeSrcBitmap = bmp;
                            badgeZoomPct = 100; badgePanX = 0f; badgePanY = 0f;
                            String nm = uri.getLastPathSegment();
                            if (nm == null || nm.length() > 40) nm = "已选图片";
                            if (badgeFileName != null) badgeFileName.setText("选择文件  " + nm + "  (" + bmp.getWidth() + "x" + bmp.getHeight() + ")");
                            if (badgeZoomLbl != null) badgeZoomLbl.setText("缩放 100%（背景色会填充留白）");
                            renderBadgePreview();
                            toast("已载入图片（" + bmp.getWidth() + "x" + bmp.getHeight() + "），可拖动调位置后上传");
                        }
                    });
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("读取图片失败：" + t.getMessage()); }
                    });
                }
            }
        }, "badge-load-img").start();
    }

    private void uploadBadgeToBoard() {
        if (badgeUploading) { toast("上一张图片还在上传中，请稍候"); return; }
        if (badgeSrcBitmap == null) { toast("请先点「从相册选图」选择一张图片"); return; }
        final int slot = badgeSlot;
        Bitmap flat = drawBadgeToBitmap();
        final byte[][] holder = new byte[1][];
        int[] quals = {98, 92, 84, 74};
        for (int q : quals) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            flat.compress(Bitmap.CompressFormat.JPEG, q, bos);
            byte[] arr = bos.toByteArray();
            holder[0] = arr;
            if (arr.length <= 260000) break;
        }
        final byte[] jpg = holder[0];
        badgeUploading = true;
        badgeUploadBtn.setText("正在上传到槽位 " + slot + "（解码约需 1~3 秒）…");
        setTextIfDiff(badgeInfo, "正在通过 Wi-Fi 发送 " + (jpg.length / 1024) + "KB JPEG 到副屏槽位 " + slot + " …");
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardHost() + "/api/badge?slot=" + slot + "&open=1").openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(6000);
                    c.setReadTimeout(16000);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(jpg.length);
                    c.setRequestProperty("Content-Type", "image/jpeg");
                    OutputStream os = c.getOutputStream();
                    os.write(jpg);
                    os.flush();
                    os.close();
                    int code = c.getResponseCode();
                    InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    if (in != null) {
                        byte[] buf = new byte[1024]; int r;
                        while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                    }
                    final String body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            badgeUploading = false;
                            refreshBadgeSlotBtns();
                            try {
                                JSONObject jo = new JSONObject(body);
                                if (jo.optBoolean("ok", false)) {
                                    badgeMask = jo.optInt("mask", badgeMask);
                                    badgeSd = jo.optInt("sd", 0) == 1;
                                    refreshBadgeSlotBtns();
                                    String msg = "槽位 " + slot + " 上传成功！副屏已切到电子徽章页。" +
                                            (badgeSd ? "已同步保存到 TF 卡（断电不丢）。" : "当前未插 TF 卡：图片仅在内存中，副屏断电/重启后会清空。");
                                    setTextIfDiff(badgeInfo, msg + "\n已占用槽位掩码：" + occupiedText(badgeMask));
                                    toast("徽章上传成功 → 槽位 " + slot);
                                } else {
                                    String err = jo.optString("err", "unknown");
                                    setTextIfDiff(badgeInfo, "上传被副屏拒绝（HTTP " + code + "）：" + err);
                                    toast("上传失败：" + err);
                                }
                            } catch (Exception e) {
                                setTextIfDiff(badgeInfo, "上传响应异常（HTTP " + code + "）：" + body);
                                toast("上传失败 HTTP " + code);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            badgeUploading = false;
                            refreshBadgeSlotBtns();
                            setTextIfDiff(badgeInfo, "连不上副屏 Wi-Fi（请确认手机与副屏同一局域网，且 IP 框地址正确）：" + e.getMessage());
                            toast("连不上副屏：" + e.getMessage());
                        }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }, "badge-upload").start();
    }

    private static String occupiedText(int mask) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            if ((mask & (1 << i)) != 0) {
                if (sb.length() > 0) sb.append("、");
                sb.append(i + 1).append(" 号");
            }
        }
        return sb.length() > 0 ? sb.toString() : "暂无已占用槽位";
    }

    private void refreshBadgeStatusSoon() {
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() { refreshBadgeStatus(); }
        }, 900);
    }

    private void refreshBadgeStatus() {
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardHost() + "/api/badge").openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(4000);
                    c.setReadTimeout(5000);
                    int code = c.getResponseCode();
                    InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    if (in != null) {
                        byte[] buf = new byte[1024]; int r;
                        while ((r = in.read(buf)) > 0 && bos.size() < 8192) bos.write(buf, 0, r);
                    }
                    final String body = new String(bos.toByteArray(), StandardCharsets.UTF_8);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            try {
                                JSONObject jo = new JSONObject(body);
                                badgeMask = jo.optInt("mask", 0);
                                badgeSd = jo.optInt("sd", 0) == 1;
                                badgeSlideOn = jo.optInt("slide", 0) == 1;
                                int act = jo.optInt("active", 1);
                                refreshBadgeSlotBtns();
                                setTextIfDiff(badgeInfo, "存储模式：" + (badgeSd ? "TF 卡持久保存（断电不丢）" : "内存模式（未插 TF 卡，断电清空）") +
                                        "\n已占用：" + occupiedText(badgeMask) + "\n副屏当前显示槽位：" + act + " · 轮播：" + (badgeSlideOn ? "开" : "关"));
                            } catch (Exception e) {
                                setTextIfDiff(badgeInfo, "查询槽位状态返回非 JSON（HTTP 状态见响应）");
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { setTextIfDiff(badgeInfo, "查询副屏失败（需同一 Wi-Fi）：" + e.getMessage()); }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }, "badge-status").start();
    }

    private String boardHost() {
        String raw = ipInput != null ? ipInput.getText().toString().trim() : "";
        if (raw.length() == 0) raw = sp.getString("board_ip", "192.168.88.181");
        raw = raw.replace("http://", "").replace("https://", "");
        return raw.contains(":") ? raw : (raw + ":8080");
    }

    private void doBoardGet(final String path, final String okMsg) {
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardHost() + path).openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(3500);
                    c.setReadTimeout(4000);
                    int code = c.getResponseCode();
                    InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
                    StringBuilder sb = new StringBuilder();
                    if (in != null) {
                        byte[] buf = new byte[2048];
                        int r;
                        while ((r = in.read(buf)) > 0 && sb.length() < 16000) sb.append(new String(buf, 0, r, StandardCharsets.UTF_8));
                    }
                    final int fcode = code;
                    final String body = sb.toString();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (fcode != 200) {
                                setTextIfDiff(radioPodStatusText, "副屏返回 HTTP " + fcode);
                                toast("副屏返回异常 HTTP " + fcode);
                                return;
                            }
                            String info = okMsg;
                            try {
                                JSONObject o = new JSONObject(body);
                                if (o.has("name")) {
                                    info = "副屏电台：" + o.optString("name") + "（" + o.optString("status") + "）"
                                            + (o.optInt("kbps", 0) > 0 ? " · " + o.optInt("kbps") + " kbps" : "")
                                            + (o.optInt("open", 0) == 1 ? " · 收音机页已开" : " · 收音机页未开");
                                }
                            } catch (Throwable ignored) {}
                            setTextIfDiff(radioPodStatusText, info);
                            toast(okMsg);
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setTextIfDiff(radioPodStatusText, "连不上副屏 WiFi：" + e.getMessage() + "（收音机远程控制需同一局域网 Wi-Fi）");
                            toast("连不上副屏 WiFi（确认同一 Wi-Fi）：" + e.getMessage());
                        }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }, "board-get-http").start();
    }

    private void postJsonToBoard(final String path, final String json, final String okMsg) {
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    c = (HttpURLConnection) new URL("http://" + boardHost() + path).openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(4000);
                    c.setReadTimeout(5000);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(body.length);
                    c.setRequestProperty("Content-Type", "application/json;charset=UTF-8");
                    java.io.OutputStream os = c.getOutputStream();
                    os.write(body); os.close();
                    final int code = c.getResponseCode();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (code == 200) {
                                PodcastBridge.statusText = okMsg;
                                setTextIfDiff(radioPodStatusText, okMsg + "（若未自动跳转，可在副屏收音机页点 Menu → 播客）");
                                toast(okMsg);
                            } else {
                                setTextIfDiff(radioPodStatusText, "推送失败，副屏返回 HTTP " + code);
                                toast("推送失败 HTTP " + code);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setTextIfDiff(radioPodStatusText, "推送失败：" + e.getMessage() + "（手机与副屏需同一 Wi-Fi）");
                            toast("推送播客失败（确认手机与副屏同一 Wi-Fi）：" + e.getMessage());
                        }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }, "board-post-json").start();
    }

    private void postBytesToBoard(final String path, final byte[] data) {
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardHost() + path).openConnection(Proxy.NO_PROXY);
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(3500);
                    c.setReadTimeout(4000);
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(data.length);
                    c.setRequestProperty("Content-Type", "application/octet-stream");
                    java.io.OutputStream os = c.getOutputStream();
                    os.write(data); os.close();
                    final int code = c.getResponseCode();
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            toast(code == 200 ? "已推送到副屏选路线页" : "副屏返回 HTTP " + code);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("推候选失败（确认同一 Wi-Fi）"); }
                    });
                } finally {
                    if (c != null) c.disconnect();
                }
            }
        }, "board-post-bin").start();
    }

    private void refreshCallRideButtons() {
        if (btnCallToggle != null) {
            String t = NavStore.callShowEnabled ? "来电横幅：开" : "来电横幅：关";
            if (!t.contentEquals(btnCallToggle.getText())) btnCallToggle.setText(t);
        }
        if (btnRideToggle != null) {
            String t = RideRecorder.isEnabled() ? "轨迹自动记录：开" : "轨迹自动记录：关";
            if (!t.contentEquals(btnRideToggle.getText())) btnRideToggle.setText(t);
        }
        if (btnCruiseToggle != null) {
            String t = NavStore.cruiseActive ? "关闭智能巡航（当前开启中）" : "开启智能巡航";
            if (!t.contentEquals(btnCruiseToggle.getText())) btnCruiseToggle.setText(t);
        }
    }

    private void refreshRideList() {
        if (rideListBox == null) return;
        rideListBox.removeAllViews();
        RideRecorder.init(this);
        final List<RideRecorder.Ride> rides = RideRecorder.listRides();
        if (rides.isEmpty()) {
            rideListBox.addView(UiKit.hint(this, "暂无已完成的轨迹记录。开启定位权限并在室外移动（车速 ≥4km/h 自动开录）后，行程会自动保存在这里。"));
            return;
        }
        for (int i = 0; i < rides.size() && i < 8; i++) {
            final RideRecorder.Ride r = rides.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView tv = new TextView(this);
            tv.setText(r.label());
            tv.setTextSize(11.5f);
            tv.setTextColor(UiKit.TEXT_HI);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button b = mkBtn("导出 GPX", UiKit.GLASS, 11);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(6);
            row.addView(b, blp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    new Thread(new Runnable() {
                        @Override public void run() {
                            try {
                                final String res = RideRecorder.exportGpx(MainActivity.this, r);
                                runOnUiThread(new Runnable() {
                                    @Override public void run() {
                                        RideRecorder.statusText = "GPX 已导出：" + res;
                                        toast(res);
                                    }
                                });
                            } catch (final Exception e) {
                                runOnUiThread(new Runnable() {
                                    @Override public void run() { toast("导出 GPX 失败：" + e.getMessage()); }
                                });
                            }
                        }
                    }, "gpx-export").start();
                }
            });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(5);
            rideListBox.addView(row, rlp);
        }
    }

    private void refreshStopWatchExtrasStatus() {
        if (sdkEngineText != null) {
            String s = "内嵌引擎：" + AmapSdkEngine.statusText + (NavStore.sdkNavActive
                    ? ("（" + NavStore.sdkTurn + " " + NavStore.sdkDist + "m · " + NavStore.sdkRoad + "）") : "")
                    + "\n选路联动：" + NavStore.lastPanelCmdMsg;
            if (NavStore.lastPoiResultText != null && NavStore.lastPoiResultText.length() > 0) s += "\n周边结果：" + NavStore.lastPoiResultText;
            setTextIfDiff(sdkEngineText, s);
        }
        if (mirrorExtraText != null) {
            String s = "无障碍读屏：" + AmapScreenReader.permStatus(this)
                    + "\n车机广播：" + AmapCarBroadcast.bcDiag
                    + "\n通知镜像：" + (NavStore.mirrorDiag.length() > 160 ? NavStore.mirrorDiag.substring(0, 160) : NavStore.mirrorDiag);
            setTextIfDiff(mirrorExtraText, s);
        }
        if (callRideStatusText != null) {
            String s = "来电监听：" + CallWatcher.statusText
                    + (NavStore.callBanner != null && NavStore.callBanner.length() > 0 ? "（当前横幅：" + NavStore.callBanner + "）" : "")
                    + "\n轨迹状态：" + RideRecorder.statusText;
            setTextIfDiff(callRideStatusText, s);
        }
        refreshCallRideButtons();
    }

    @Override
    protected void onDestroy() {
        try { if (sdkMapView != null) sdkMapView.onDestroy(); } catch (Throwable ignored) {}
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        try { if (sdkMapView != null) sdkMapView.onPause(); } catch (Throwable ignored) {}
        uiHandler.removeCallbacks(ticker);
        super.onPause();
    }
}
