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
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.AdapterView;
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
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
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
    private TextView mirrorRawText;
    private Runnable repairVerifyTask;
    private AlertDialog repairDialog;
    private UiKit.MarioDashView marioDash;

    private String mode = "car";
    private LinearLayout root0, root1, root2, cDev;
    private LinearLayout aiAlertCard, cAiMon;
    private TextView aiAlertTitle, aiAlertBody;
    private LinearLayout aiOptRow;
    private String aiOptBuiltKey = "";
    private long aiAutoFocusSeq = -1L;
    private TextView aiDiagTv;
    private ImageView appMusicCoverIv = null;
    private TextView appMusicTitleTv = null, appMusicLyricTv = null;
    private String appMusicLastKey = "";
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
    private volatile boolean amapResolving = false;
    private Button btnAiPushWorking = null;
    private Button btnAiPushIdle = null;
    private AmapShare.Route shareRoute = null;
    private volatile boolean busy = false;

    // 电子徽章（8 槽位）：APP 端选图、Zoom、背景色、拖动位置烘进 320x320 JPEG 再上传；槽位 1~8 直接列出并显示已上传缩略图
    private static final int REQ_BADGE_IMG = 7201;
    private Bitmap badgeSrcBitmap = null;
    private Bitmap badgeCanvasBmp = null;
    private Canvas badgeCanvas = null;
    private ImageView badgePreviewIv = null;
    private TextView badgeZoomLbl = null, badgeInfo = null, badgeUploadBtn = null;
    private TextView badgeFileName = null;
    private Bitmap badgeRoundBmp = null;
    private final ImageView[] badgeThumbIvs = new ImageView[8];
    private final TextView[] badgeSlotLbls = new TextView[8];
    private final Bitmap[] badgeThumbBmps = new Bitmap[8];
    private Button badgeSlideBtn = null;
    private final Button[] badgeBgBtns = new Button[8];
    private int badgeSlot = 1;       // 1..8
    private int badgeZoomPct = 100;  // 50..220
    private float badgePanX = 0f, badgePanY = 0f;
    private int badgeBgColor = Color.rgb(16, 20, 28);
    private int badgeMask = 0;
    private boolean badgeSd = false, badgeUploading = false, badgeSlideOn = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    // StopWatch 借鉴扩展卡片（内嵌地图 / 多候选路线 / 高德镜像 / 收音机播客 / 来电与轨迹）
    private com.amap.api.maps.MapView sdkMapView = null;
    private com.amap.api.maps.AMap sdkAMap = null;
    private EditText extraDestInput, sdkKeyInput, rssInput, mp3UrlInput;
    private LinearLayout extraPoiBox, candListBox, rideListBox, mapOverviewBox, destCard;
    private TextView candSummaryText, sdkEngineText, mirrorExtraText, radioPodStatusText, callRideStatusText, mapHintText;
    private EditText radioSearchInput = null;
    private LinearLayout radioSearchBox = null;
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
        try { BridgeService.startAiAlertLoopStatic(getApplicationContext()); } catch (Throwable ignored) {}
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
        String[] tabNames = {"闯关导航", "其他功能", "导航设置"};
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
        headerBox.setMinimumHeight(dp(128));
        headerBox.setPadding(dp(12), dp(10), dp(12), dp(10));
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
        acRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bAiCopy = mkBtn("复制内容", UiKit.ACCENT, 13);
        Button bAiDone = mkBtn("标记已办", UiKit.GREEN, 13);
        acRow.addView(bAiCopy, weightLp());
        acRow.addView(bAiDone, weightLp());
        aiAlertCard.addView(acRow, rowLp());
        aiOptRow = new LinearLayout(this);
        aiOptRow.setOrientation(LinearLayout.VERTICAL);
        aiAlertCard.addView(aiOptRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bAiCopy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String nm = (BridgeService.aiAlertDetail != null && BridgeService.aiAlertDetail.length() > 0)
                        ? BridgeService.aiAlertDetail : BridgeService.aiAlertName;
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("AI任务内容", nm));
                    toast("已复制完整 AI 内容到剪贴板");
                } catch (Throwable t) { toast("复制失败"); }
            }
        });
        bAiDone.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (BridgeService.aiAlertOpts != null && BridgeService.aiAlertOpts.length() > 0) {
                    toast("请直接点击上方选项按钮完成确认");
                    return;
                }
                aiAlertDismissedSeq = BridgeService.aiAlertCardSeq;
                aiAlertCard.setVisibility(View.GONE);
                BridgeService.markAiAlertHandledStatic(MainActivity.this);
                toast("已在手机上完成本条 AI 提醒处理");
            }
        });
        root.addView(aiAlertCard);
        uiHandler.postDelayed(new Runnable() {
            @Override public void run() {
                try { updateAiAlertCard(); updateAiDiagView(); } catch (Throwable ignored) {}
                if (!isFinishing()) uiHandler.postDelayed(this, 850L);
            }
        }, 1200L);
        UiKit.MarioHeaderView headerArt = new UiKit.MarioHeaderView(this);
        headerBox.addView(headerArt, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.rightMargin = dp(10);
        hlp.leftMargin = dp(76);
        headerBox.addView(header, hlp);

        // APP 内左上角：马里奥头像（桌面 ic_launcher 与状态栏通知 ic_stat_nav 同为马里奥）
        try {
            ImageView marioAv = new ImageView(this);
            marioAv.setImageResource(R.drawable.mario_avatar);
            marioAv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            marioAv.setBackground(UiKit.shapeStroke(UiKit.COIN_GOLD, 0xFF5A1108, dp(14), 2));
            marioAv.setClipToOutline(true);
            marioAv.setPadding(dp(2), dp(2), dp(2), dp(2));
            FrameLayout.LayoutParams malp = new FrameLayout.LayoutParams(dp(56), dp(56));
            malp.leftMargin = dp(0);
            malp.topMargin = dp(12);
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
        title.setTextSize(22);
        title.setSingleLine(true);
        title.setTypeface(UiKit.font(true));
        title.setTextColor(Color.WHITE);
        title.setShadowLayer(3, 2, 2, 0xFF5A1108);
        header.addView(title);

        TextView sub = new TextView(this);
        sub.setText("高德同步 · 3D立体地图 · AI用量");
        sub.setTextSize(11);
        sub.setSingleLine(true);
        sub.setTypeface(UiKit.font(false));
        sub.setTextColor(0xFFFFE8B3);
        sub.setPadding(0, dp(2), 0, 0);
        attachDevTap(sub);
        header.addView(sub);

        wHeaderChip = new TextView(this);
        wHeaderChip.setText("  天气同步中…  ");
        wHeaderChip.setTextSize(11.5f);
        wHeaderChip.setSingleLine(true);
        wHeaderChip.setTypeface(UiKit.font(true));
        wHeaderChip.setTextColor(UiKit.TEXT_HI);
        wHeaderChip.setBackground(UiKit.shapeStroke(UiKit.COIN_GOLD, UiKit.INK_BORDER, dp(8), 2));
        wHeaderChip.setPadding(dp(8), dp(4), dp(8), dp(4));
        LinearLayout.LayoutParams wclp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wclp.topMargin = dp(6);
        wclp.rightMargin = dp(4);
        header.addView(wHeaderChip, wclp);
        UiKit.enter(headerBox, 0);

        // ① 通道与副屏连接
        LinearLayout c1 = UiKit.card(this, root, "连接副屏 · 默认蓝牙直推", 1);

        LinearLayout chRow = new LinearLayout(this);
        chRow.setOrientation(LinearLayout.HORIZONTAL);
        btnBle = mkBtn("蓝牙 BLE（主用）", UiKit.ACCENT, 14);
        btnWifi = mkBtn("WiFi（备用）", UiKit.GLASS, 14);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(44), 1);
        half.rightMargin = dp(6);
        chRow.addView(btnBle, half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0, dp(44), 1);
        half2.leftMargin = dp(6);
        chRow.addView(btnWifi, half2);
        c1.addView(chRow, rowLp());

        btnBle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setTransport("ble"); }
        });
        btnWifi.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { setTransport("wifi"); }
        });

        LinearLayout btRow = new LinearLayout(this);
        btRow.setOrientation(LinearLayout.HORIZONTAL);
        Button bScan = mkBtn("扫描并连接副屏蓝牙", UiKit.GLASS, 14);
        LinearLayout.LayoutParams br1 = new LinearLayout.LayoutParams(0, dp(44), 2);
        br1.rightMargin = dp(6);
        btRow.addView(bScan, br1);
        Button bDisc = mkBtn("断开蓝牙", UiKit.GLASS, 14);
        btRow.addView(bDisc, new LinearLayout.LayoutParams(0, dp(44), 1));
        c1.addView(btRow, rowLp());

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
        ipInput.setLayoutParams(new LinearLayout.LayoutParams(0, dp(44), 1));
        ipRow.addView(ipInput);
        Button bPing = mkBtn("测副屏 WiFi", UiKit.ACCENT, 14);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        plp.leftMargin = dp(8);
        plp.topMargin = 0;
        bPing.setLayoutParams(plp);
        ipRow.addView(bPing);
        c1.addView(ipRow, rowLp());
        bPing.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pingBoardStatus(); }
        });

        // 金币仪表盘：四宫格像素徽章实时展示副屏通道 / GPS / 高德监听 / 推送帧数
        LinearLayout cDash = UiKit.card(this, root, "金币仪表 · 实时状态面板", 2);
        marioDash = new UiKit.MarioDashView(this);
        cDash.addView(marioDash);
        cDash.addView(UiKit.hint(this, "金币提示：第一次使用请依次点「扫描并连接副屏蓝牙」→「开始导航」；想直接镜像高德 App 导航就开启下方的「高德App同步」。"));
        statusText = new TextView(this);
        statusText.setTextSize(12.5f);
        statusText.setTypeface(UiKit.font(false));
        statusText.setLineSpacing(0, 1.25f);
        statusText.setTextColor(UiKit.TEXT_MID);
        statusText.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
        statusText.setPadding(dp(12), dp(12), dp(12), dp(12));
        statusText.setLayoutParams(fullLp());
        cDash.addView(statusText);


        // ② 高德 Key（归入「导航设置」Tab）
        root = root2;
        pageHeaderWithDev(root, "导航设置", "高德算路 Key · 地图画布 · 三页天气 · 图层与走过路线");
        LinearLayout c2 = UiKit.card(this, root, "高德 Web 服务 Key · 仅存本机", 2);
        keyInput = UiKit.input(this, "粘贴 Key（32位字符）", sp.getString("amap_key", ""));
        c2.addView(keyInput);

        LinearLayout kRow = new LinearLayout(this);
        Button bSaveKey = mkBtn("保存 Key", UiKit.GLASS, 14);
        kRow.addView(bSaveKey, weightLp());
        Button permBtn = mkBtn("权限与省电设置", UiKit.GLASS, 14);
        kRow.addView(permBtn, weightLp());
        permBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openPermAndBattery(); }
        });
        c2.addView(kRow, rowLp());
        bSaveKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString("amap_key", keyInput.getText().toString().trim()).apply();
                Toast.makeText(MainActivity.this, "Key 已保存到本机", Toast.LENGTH_SHORT).show();
            }
        });

        c2.addView(UiKit.hint(this, "免费申请：电脑打开 lbs.amap.com → 控制台 → 应用管理 → 创建应用 → 添加 Key → 服务平台选「Web服务」。注意不要选成「Web端(JS API)」或「Android平台」。"));

        // ③ 目的地与开始导航（归入「导航」Tab）
        root = root0;
        LinearLayout c3 = UiKit.card(this, root, "高德同步与一键导航（已选终点直接可用）", 3);
        destCard = c3;
        c3.addView(UiKit.hint(this, "出行方式在首页「手机选路全览」统一选择；此处负责反推高德导航与高德 App 同步自检。"));
        btnMirror = mkBtn("", UiKit.GLASS, 14);
        btnMirror.setLayoutParams(btnLp());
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
        mbl.topMargin = dp(10); mbl.rightMargin = 0; mbl.leftMargin = 0;
        mirrorBox.setLayoutParams(mbl);
        c3.addView(mirrorBox);

        mirrorDiagText = new TextView(this);
        mirrorDiagText.setTextSize(11.5f);
        mirrorDiagText.setTypeface(UiKit.font(false));
        mirrorDiagText.setTextColor(UiKit.TEXT_HI);
        mirrorDiagText.setLineSpacing(0, 1.3f);
        mirrorBox.addView(mirrorDiagText);

        TextView rawHint = UiKit.hint(this, "抓不到转向距离时：先点「读取当前高德通知」，再点「分享通知原文」发到微信/QQ 给开发者按原文补规则：");
        mirrorBox.addView(rawHint);
        mirrorRawText = new TextView(this);
        mirrorRawText.setTextSize(12f);
        mirrorRawText.setTextColor(UiKit.TEXT_MID);
        mirrorRawText.setTypeface(UiKit.font(false));
        mirrorRawText.setLineSpacing(0, 1.25f);
        mirrorRawText.setTextIsSelectable(true);
        mirrorBox.addView(mirrorRawText);
        LinearLayout rawBtnRow = new LinearLayout(this);
        Button bCopyRaw = mkBtn("复制通知原文", UiKit.GLASS, 13);
        Button bShareRaw = mkBtn("分享通知原文", UiKit.ACCENT, 13);
        rawBtnRow.addView(bCopyRaw, weightLp());
        rawBtnRow.addView(bShareRaw, weightLp());
        mirrorBox.addView(rawBtnRow, rowLp());
        bCopyRaw.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("高德通知原文", buildMirrorRawReport()));
                    toast("已复制完整通知原文，可直接粘贴发给开发者");
                }
            }
        });
        bShareRaw.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    Intent send = new Intent(Intent.ACTION_SEND);
                    send.setType("text/plain");
                    send.putExtra(Intent.EXTRA_SUBJECT, "探路先锋·高德通知原文");
                    send.putExtra(Intent.EXTRA_TEXT, buildMirrorRawReport());
                    startActivity(Intent.createChooser(send, "发送高德通知原文"));
                } catch (Throwable e) {
                    toast("调起分享失败，请改用「复制通知原文」");
                }
            }
        });

        LinearLayout mrRow1 = new LinearLayout(this);
        Button bFixMirror = mkBtn("一键修复同步", UiKit.GREEN, 13);
        Button bReadNow = mkBtn("读取当前高德通知", UiKit.GLASS, 13);
        mrRow1.addView(bFixMirror, weightLp());
        mrRow1.addView(bReadNow, weightLp());
        mirrorBox.addView(mrRow1, rowLp());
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
        Button bSelfTest = mkBtn("离线解析自检（11种格式）", UiKit.COIN_GOLD, 13);
        bSelfTest.setLayoutParams(btnLp());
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
        destInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String cur = s != null ? s.toString().trim() : "";
                if (selectedPoi != null && !cur.equals(selectedPoi.name)) selectedPoi = null;
            }
        });
        dRow.addView(destInput, new LinearLayout.LayoutParams(0, dp(44), 1));
        Button bSearch = mkBtn("搜索地点", UiKit.ACCENT, 14);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
        slp.leftMargin = dp(8);
        bSearch.setLayoutParams(slp);
        dRow.addView(bSearch);
        c3.addView(dRow, rowLp());
        bSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { searchPoiAsync(); }
        });

        Button bShare = mkBtn("粘贴高德路线分享 → 映射到副屏", UiKit.ACCENT, 14);
        bShare.setLayoutParams(btnLp());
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

        Button bAmapApp = mkBtn("一键用高德 App 导航", Color.rgb(22, 132, 232), 14);
        bAmapApp.setLayoutParams(btnLp());
        c3.addView(bAmapApp);
        Button bAmapPlan = mkBtn("高德路线预览（反推到高德选路）", Color.rgb(34, 156, 128), 14);
        bAmapPlan.setLayoutParams(btnLp());
        c3.addView(bAmapPlan);
        bAmapPlan.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapInternal(true); }
        });
        bAmapApp.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapAppDirect(); }
        });

        Button bStart = mkBtn("开始导航（地图+转向推副屏）", Color.rgb(26, 127, 75), 14);
        bStart.setLayoutParams(btnLp());
        c3.addView(bStart);
        bStart.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startNavAsync(); }
        });

        Button bStop = mkBtn("结束导航（副屏回横屏桌面）", Color.rgb(176, 48, 44), 14);
        bStop.setLayoutParams(btnLp());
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

        // v3.38/固件 v41.67 用户定稿：手机上任何唤醒功能都是第一优先级；
        // 副屏回到桌面后不自主弹回，必须等手机发起才唤醒。
        Button bWakeNav = mkBtn("唤醒副屏导航（手机第一优先级）", Color.rgb(22, 132, 232), 14);
        bWakeNav.setLayoutParams(btnLp());
        c3.addView(bWakeNav);
        bWakeNav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean ok = BridgeService.wakePanelNavStatic(MainActivity.this);
                Toast.makeText(MainActivity.this, ok ? "已向副屏发出导航唤醒（第一优先级）" : "已通过 Wi-Fi 向副屏发出导航唤醒", Toast.LENGTH_SHORT).show();
            }
        });

        LinearLayout quickRow = new LinearLayout(this);
        Button bPush3D = mkBtn("推周边3D立体地图", UiKit.ACCENT, 13);
        Button bOpenAi = mkBtn("副屏打开AI用量监控", UiKit.GREEN, 13);
        quickRow.addView(bPush3D, weightLp());
        quickRow.addView(bOpenAi, weightLp());
        c3.addView(quickRow);
        LinearLayout a11yRow = new LinearLayout(this);
        Button bA11y = swBtn(a11yRow, "去开启无障碍读屏（高德同步第二数据源）", UiKit.GREEN, 1);
        c3.addView(a11yRow, rowLp());
        bA11y.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    toast("请在无障碍列表找到「探路先锋无障碍读屏」并打开，返回后 1.5s 节流读高德控件");
                } catch (Throwable t) {
                    toast("请手动进入系统设置 → 无障碍，开启「探路先锋无障碍读屏」");
                }
            }
        });
        mirrorExtraText = swInfo(c3, "", UiKit.TEXT_MID);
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
        btnAutoMpp.setLayoutParams(btnLp());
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
        Button bRefreshW = mkBtn("立即拉取天气", UiKit.GREEN, 14);
        wSaveRow.addView(bSaveQw, weightLp());
        wSaveRow.addView(bRefreshW, weightLp());
        cW.addView(wSaveRow);
        bSaveQw.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sp.edit().putString("qw_host", qwHostInput.getText().toString().trim())
                        .putString("qw_key", qwKeyInput.getText().toString().trim()).apply();
                WeatherBridge.forceRefresh(MainActivity.this); // 保存后立即生效，不等 5 分钟周期
                toast("和风配置已保存到本机，正在拉取官方天气与预警…");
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

        // ⑥ 收音机 / 电子徽章 / 来电提醒（归入「其他功能」Tab）
        root = root1;
        buildBoardConfigCard();
        root = root1;
        // AI 任务提醒自检（与 StopWatch 基座一致的 UiKit.card + mkBtn + weightLp，不自定义异色容器）
        cAiMon = UiKit.card(this, root1, "AI 任务提醒 · 状态自检", 0);
        aiDiagTv = new TextView(this);
        aiDiagTv.setTextSize(12.5f);
        aiDiagTv.setTextColor(UiKit.TEXT_MID);
        aiDiagTv.setTypeface(UiKit.font(false));
        aiDiagTv.setLineSpacing(0, 1.25f);
        cAiMon.addView(aiDiagTv);
        LinearLayout aiDiagRow = new LinearLayout(this);
        aiDiagRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bAiTestNotif = mkBtn("发送测试通知", UiKit.ACCENT, 14);
        Button bAiNotifSet = mkBtn("通知权限设置", UiKit.GLASS, 14);
        aiDiagRow.addView(bAiTestNotif, weightLp());
        aiDiagRow.addView(bAiNotifSet, weightLp());
        cAiMon.addView(aiDiagRow, rowLp());
        LinearLayout floatRow = new LinearLayout(this);
        Button btnFloatTog = mkBtn(BoardFloatOverlay.isEnabled(this) ? "马里奥悬浮提醒：开" : "马里奥悬浮提醒：关",
                BoardFloatOverlay.isEnabled(this) ? UiKit.GREEN : UiKit.GLASS, 13);
        Button btnFloatPerm = mkBtn("授权悬浮窗/试看动画", UiKit.ACCENT, 13);
        floatRow.addView(btnFloatTog, weightLp());
        floatRow.addView(btnFloatPerm, weightLp());
        cAiMon.addView(floatRow, rowLp());
        cAiMon.addView(UiKit.hint(this, "板子连上或 AI 有提醒/确认时（APP 在后台、其他应用上层）弹出像素马里奥顶金币/顶砖块悬浮卡片，几秒自动消失、点卡片直达确认、点右上角×关闭。首次使用需点右侧按钮授予「显示在其他应用上层」权限。"));
        btnFloatTog.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !BoardFloatOverlay.isEnabled(MainActivity.this);
                BoardFloatOverlay.setEnabled(MainActivity.this, on);
                Button b = (Button) v;
                b.setText(on ? "马里奥悬浮提醒：开" : "马里奥悬浮提醒：关");
                if (on && !BoardFloatOverlay.hasOverlayPermission(MainActivity.this)) {
                    try { startActivity(BoardFloatOverlay.overlayPermIntent(MainActivity.this)); } catch (Throwable ignored) {}
                    toast("请开启「显示在其他应用上层」权限");
                } else {
                    toast(on ? "已开启后台悬浮提醒动画" : "已关闭悬浮提醒动画");
                }
            }
        });
        btnFloatPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!BoardFloatOverlay.hasOverlayPermission(MainActivity.this)) {
                    try { startActivity(BoardFloatOverlay.overlayPermIntent(MainActivity.this)); } catch (Throwable t) { toast("请到系统设置开启悬浮窗权限"); }
                    toast("授权后回来再点「授权悬浮窗/试看动画」即可预览");
                } else {
                    BoardFloatOverlay.showPreview(MainActivity.this);
                    toast("悬浮动画已弹出；切到桌面可看到完整像素马里奥顶金币效果");
                }
            }
        });
        LinearLayout aiPushRow = new LinearLayout(this);
        btnAiPushWorking = mkBtn("开工推送：开", UiKit.GREEN, 13);
        btnAiPushIdle = mkBtn("无任务推送：开", UiKit.GREEN, 13);
        aiPushRow.addView(btnAiPushWorking, weightLp());
        aiPushRow.addView(btnAiPushIdle, weightLp());
        cAiMon.addView(aiPushRow, rowLp());
        cAiMon.addView(UiKit.hint(this, "待确认与完成始终高优先弹通知；上方两开关分别控制「AI 开始干活时推一次到手机」和「AI 结束进入空闲/无任务时提醒一次」（均去重防刷屏）。若连续约 40 秒拉不到副屏 AI 状态，也会自动发一条失联提醒。"));
        refreshAiPushBtns();
        btnAiPushWorking.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !sp.getBoolean("ai_push_working", false);
                sp.edit().putBoolean("ai_push_working", on).apply();
                refreshAiPushBtns();
            }
        });
        btnAiPushIdle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !sp.getBoolean("ai_push_idle", false);
                sp.edit().putBoolean("ai_push_idle", on).apply();
                refreshAiPushBtns();
            }
        });
        bAiTestNotif.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String res = BridgeService.testAiNotificationNow(MainActivity.this);
                toast("测试通知结果：" + res);
            }
        });
        bAiNotifSet.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 43);
                    }
                } catch (Throwable ignored) {}
                try {
                    Intent si = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                    si.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
                    startActivity(si);
                } catch (Throwable ignored) {}
            }
        });

        // 开发者选项卡（连点任意页面副标题 5 次显隐）
        root = root2;
        cDev = UiKit.card(this, root, "开发者选项 · 诊断与调试", 9);
        cDev.addView(UiKit.hint(this, "此卡默认隐藏：在 2 秒内连续点击页面副标题 5 次即可切换显示/隐藏。"));
        Button bDiagBle = mkBtn("测试板端 /status（HTTP 直连）", UiKit.GLASS, 13);
        bDiagBle.setLayoutParams(btnLp());
        cDev.addView(bDiagBle);
        bDiagBle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pingBoardStatus(); }
        });
        Button bCopyDiag = mkBtn("复制完整诊断信息到剪贴板", UiKit.ACCENT, 13);
        bCopyDiag.setLayoutParams(btnLp());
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

        // ======= 简洁模式：主入口全部展开，次要/重复入口收进标题下拉 =======
        setCardTitle(c1, "连接副屏 · 蓝牙 / WiFi"); makeDropdown(c1, true);
        setCardTitle(cDash, "金币仪表 · 实时状态"); makeDropdown(cDash, true);
        // v3.34 用户定稿去掉首页高德同步大卡片：仅移除界面外壳，底层高德通知读取/推送副屏逻辑照常运行
        try {
            View c3Outer = (View) c3.getParent();
            if (c3Outer != null) {
                c3Outer.setVisibility(View.GONE);
                if (c3Outer.getParent() instanceof ViewGroup) ((ViewGroup) c3Outer.getParent()).removeView(c3Outer);
            }
        } catch (Throwable ignored) {}
        setCardTitle(c2, "高德 Web 服务 Key（选填）"); makeDropdown(c2, true);
        setCardTitle(cW, "天气与空气质量 · 和风 API（选填）"); makeDropdown(cW, true);
        setCardTitle(cDev, "开发者选项 · 诊断与调试"); makeDropdown(cDev, true);
        setCardTitle(cAiMon, "AI 提醒 · 高级设置"); makeDropdown(cAiMon, true);
        LinearLayout cCfg = findCardBody(root2, "副屏显示与地图设置");
        if (cCfg != null) {
            setCardTitle(cCfg, "副屏显示与地图设置（风格 / 视角 / 走过的路线 / 图层）");
            makeDropdown(cCfg, true);
            repositionCard(cCfg, root2, 1); // 第三页「导航设置」：紧跟页标题
        }
        LinearLayout cRad = findCardBody(root1, "收音机与 MP3 播客");
        if (cRad != null) { setCardTitle(cRad, "收音机与 MP3 播客（副屏本机外放）"); makeDropdown(cRad, true); }
        LinearLayout cBadge = findCardBody(root1, "电子徽章");
        if (cBadge != null) { setCardTitle(cBadge, "电子徽章（1~8 槽位缩略图 / 背景 / 轮播）"); makeDropdown(cBadge, true); }
        LinearLayout cCall = findCardBody(root1, "来电横幅提醒与骑行轨迹 GPX");
        if (cCall != null) { setCardTitle(cCall, "来电横幅与骑行轨迹（少用）"); makeDropdown(cCall, true); }
        LinearLayout cMapCfg = findCardBody(root2, "高德 Android Key 与内嵌地图");
        if (cMapCfg != null) { setCardTitle(cMapCfg, "高德 Android Key 与内嵌地图"); makeDropdown(cMapCfg, true); }
        buildAppMusicCard();
        if (appMusicCardRef != null) makeDropdown(appMusicCardRef, true);
        // v3.34 恢复第三页「导航设置」：root2 独立成页，不再并入「其他功能」
        // AI 提醒卡与自检卡固定置顶「副屏道具」首行（第一优先，通知点开第一时间可见）
        try {
            if (cAiMon != null) repositionCard(cAiMon, root1, 0);
            if (aiAlertCard != null && root0 != null) {
                if (aiAlertCard.getParent() instanceof ViewGroup) ((ViewGroup) aiAlertCard.getParent()).removeView(aiAlertCard);
                root0.addView(aiAlertCard, Math.min(1, root0.getChildCount()));
            }
            if (appMusicCardRef != null && root1 != null) repositionCard(appMusicCardRef, root1, 1);
            if (root1 != null) {
                for (int i = 0; i < root1.getChildCount(); i++) {
                    View ch = root1.getChildAt(i);
                    if (ch != null) { ch.setAlpha(1f); ch.setTranslationY(0f); }
                }
            }
        } catch (Throwable ignored) {}
        selectTab(0);
        requestPermissionsIfNeeded();
        setTransport(sp.getString("transport", "ble"));
        sendServiceAction(BridgeService.ACTION_REFRESH_WEATHER, null, true);
        handleIncomingShare(getIntent());
        handleQwImportIntent(getIntent());
        handleOpenAiAlertIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShare(intent);
        handleQwImportIntent(intent); // APP 已在运行时扫码/点深链导入和风 Key 必须走 onNewIntent
        handleOpenAiAlertIntent(intent);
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
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        lp.topMargin = 0;
        lp.bottomMargin = 0;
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

    private LinearLayout.LayoutParams btnLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.topMargin = dp(8);
        lp.rightMargin = 0;
        lp.leftMargin = 0;
        return lp;
    }

    private void refreshAutoMppBtn() {
        if (btnAutoMpp == null) return;
        boolean on = sp.getBoolean("auto_mpp", true);
        recolorButton(btnAutoMpp, on ? "随车速缩放比例尺：开" : "随车速缩放比例尺：关",
                on ? UiKit.ACCENT : UiKit.GLASS);
    }

    private void refreshAiPushBtns() {
        boolean pw = sp.getBoolean("ai_push_working", false);
        boolean pi = sp.getBoolean("ai_push_idle", false);
        if (btnAiPushWorking != null) recolorButton(btnAiPushWorking, "开工推送：" + (pw ? "开" : "关"), pw ? UiKit.GREEN : UiKit.GLASS);
        if (btnAiPushIdle != null) recolorButton(btnAiPushIdle, "无任务推送：" + (pi ? "开" : "关"), pi ? UiKit.GREEN : UiKit.GLASS);
    }

    private void handleOpenAiAlertIntent(Intent in) {
        if (in == null || !in.getBooleanExtra("open_ai_alert", false)) return;
        try { in.removeExtra("open_ai_alert"); } catch (Throwable ignored) {}
        selectTab(0); // AI 确认选项卡在「闯关导航」首页首屏（马里奥头图正下方），点通知直达
        aiAlertDismissedSeq = 0L;
        try { sp.edit().putLong("ai_alert_dismiss_seq", -1L).apply(); } catch (Throwable ignored) {}
        updateAiAlertCard();
        if (aiAlertCard != null) {
            aiAlertCard.post(new Runnable() {
                @Override public void run() {
                    try {
                        if (sv0 != null) sv0.scrollTo(0, 0);
                        aiAlertCard.requestRectangleOnScreen(new android.graphics.Rect(0, 0, aiAlertCard.getWidth(), aiAlertCard.getHeight()), true);
                    } catch (Throwable ignored) {}
                }
            });
        }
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

    /** 一键高德导航：绝不把旧 candDest 坐标配新输入框名字；优先精确选中 POI -> 分享终点 -> 同名候选终点 -> 经纬度 -> 后台精确搜索 */
    private void launchAmapInternal(final boolean routePreview) {
        try {
            String inputName = destInput != null ? destInput.getText().toString().trim() : "";
            double lat = 0, lon = 0;
            String name = inputName;
            boolean hasCoord = false;

            if (selectedPoi != null && selectedPoi.lonGcj != 0 && selectedPoi.latGcj != 0
                    && (inputName.length() == 0 || inputName.equals(selectedPoi.name))) {
                lat = selectedPoi.latGcj; lon = selectedPoi.lonGcj; name = selectedPoi.name; hasCoord = true;
            } else if (shareRoute != null && shareRoute.toLat != 0 && shareRoute.toLon != 0
                    && (inputName.length() == 0 || inputName.equals(shareRoute.toName)
                        || inputName.equals(String.format(java.util.Locale.US, "%.6f,%.6f", shareRoute.toLon, shareRoute.toLat)))) {
                lat = shareRoute.toLat; lon = shareRoute.toLon;
                name = shareRoute.toName.length() > 0 ? shareRoute.toName : inputName;
                hasCoord = true;
            } else if (NavStore.candDestLatGcj != 0 && NavStore.candDestLonGcj != 0
                    && NavStore.candDestName.length() > 0
                    && (inputName.equals(NavStore.candDestName) || inputName.length() == 0)) {
                lat = NavStore.candDestLatGcj; lon = NavStore.candDestLonGcj; name = NavStore.candDestName; hasCoord = true;
            } else if (inputName.length() > 0) {
                double[] manual = parseLonLat(inputName);
                if (manual != null) {
                    lon = manual[0]; lat = manual[1]; name = "目的地"; hasCoord = true;
                }
            }

            if (hasCoord) {
                launchAmapWithTarget(routePreview, lat, lon, name);
                return;
            }
            if (name.length() == 0 && selectedPoiText != null) {
                String st = selectedPoiText.getText().toString().trim();
                if (st.startsWith("已选目的地：")) {
                    String tail = st.substring("已选目的地：".length());
                    int bar = tail.indexOf("（");
                    name = bar > 0 ? tail.substring(0, bar) : tail;
                }
            }
            if (name.length() == 0) {
                toast("请先输入或搜索选择目的地，再点一键高德导航");
                if (destInput != null) destInput.requestFocus();
                return;
            }
            final String targetName = name;
            String key = keyInput != null ? keyInput.getText().toString().trim() : "";
            if (key.length() == 0) key = sp.getString("amap_key", "");
            final String fKey = key;
            if (fKey.length() == 0) {
                // 没有 Web Key 时绝不用旧坐标，直接把终点名称交给高德按地名搜索
                launchAmapWithTarget(routePreview, 0, 0, targetName);
                toast("已按名称「" + targetName + "」拉起高德（未用旧坐标）");
                return;
            }
            if (amapResolving) { toast("正在解析终点坐标，请稍候…"); return; }
            amapResolving = true;
            toast("正在解析「" + targetName + "」精确坐标…");
            final String queryName = name;
            new Thread(new Runnable() {
                @Override public void run() {
                    AmapNav.Poi best = null;
                    try {
                        List<AmapNav.Poi> found = AmapNav.searchPoi(fKey, queryName);
                        if (found != null && !found.isEmpty()) best = found.get(0);
                    } catch (Throwable ignored) {}
                    final AmapNav.Poi pick = best;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            amapResolving = false;
                            if (pick != null && pick.latGcj != 0 && pick.lonGcj != 0) {
                                selectedPoi = pick;
                                if (selectedPoiText != null) selectedPoiText.setText("已定位终点：" + pick.name + "（" + pick.addr + "）");
                                launchAmapWithTarget(routePreview, pick.latGcj, pick.lonGcj, pick.name);
                            } else {
                                launchAmapWithTarget(routePreview, 0, 0, queryName);
                            }
                        }
                    });
                }
            }, "amap-exact-resolve").start();
        } catch (Throwable e) {
            toast("拉起高德失败：" + e.getMessage());
        }
    }

    private void launchAmapWithTarget(boolean routePreview, double lat, double lon, String name) {
        try {
            String nm = (name != null && name.length() > 0) ? name : "目的地";
            String encName = java.net.URLEncoder.encode(nm, "UTF-8");
            String uri = null;
            if (routePreview) {
                StringBuilder sb = new StringBuilder("amapuri://route/plan/?sourceApplication=com.mirazy.navbridge&dev=0");
                int t = "walk".equals(mode) ? 2 : ("bike".equals(mode) ? 3 : 0);
                sb.append("&t=").append(t);
                if (NavStore.hasGps && NavStore.lat != 0) {
                    double[] sg = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                    sb.append("&slat=").append(sg[1]).append("&slon=").append(sg[0]).append("&sname=").append(java.net.URLEncoder.encode("我的位置", "UTF-8"));
                }
                if (lat != 0 && lon != 0) {
                    sb.append("&dlat=").append(lat).append("&dlon=").append(lon).append("&dname=").append(encName);
                } else {
                    sb.append("&dname=").append(encName);
                }
                uri = sb.toString();
            } else {
                if (lat != 0 && lon != 0) {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&poiname="
                            + encName + "&lat=" + lat + "&lon=" + lon + "&dev=0&style=2";
                } else {
                    uri = "androidamap://navi?sourceApplication=com.mirazy.navbridge&keyword="
                            + encName + "&style=2";
                }
            }
            try {
                android.content.Intent it = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(uri));
                it.setPackage("com.autonavi.minimap");
                it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it);
            } catch (android.content.ActivityNotFoundException nf) {
                String fb = (lat != 0 && lon != 0)
                        ? "amapuri://route/plan/?sourceApplication=com.mirazy.navbridge&dev=0&dlat=" + lat + "&dlon=" + lon + "&dname=" + encName + "&t=0"
                        : "amapuri://route/plan/?sourceApplication=com.mirazy.navbridge&dev=0&dname=" + encName + "&t=0";
                android.content.Intent it2 = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(fb));
                it2.setPackage("com.autonavi.minimap");
                it2.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(it2);
            }
            enableMirrorForAmapLaunch();
            toast((routePreview ? "已在高德预览路线到「" : "已拉起高德导航到「") + nm + "」并开启副屏同步");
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
        if (btnBike != null) recolorButton(btnBike, "骑行", "bike".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        if (btnCar != null) recolorButton(btnCar, "驾车", "car".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        if (btnWalk != null) recolorButton(btnWalk, "步行", "walk".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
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
        // 权限一次开到最大：地图/GPS、蓝牙、通知、音乐封面、来电横幅，全部自动申请，不再让用户逐项点按钮
        if (Build.VERSION.SDK_INT >= 23) {
            java.util.List<String> need = new java.util.ArrayList<>();
            String[] all = {
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS
            };
            for (String p : all) {
                try { if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p); } catch (Throwable ignored) {}
            }
            if (Build.VERSION.SDK_INT >= 29) {
                try { if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION); } catch (Throwable ignored) {}
            }
            if (Build.VERSION.SDK_INT >= 31) {
                String[] b = {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE};
                for (String q : b) {
                    try { if (checkSelfPermission(q) != PackageManager.PERMISSION_GRANTED) need.add(q); } catch (Throwable ignored) {}
                }
            }
            if (Build.VERSION.SDK_INT >= 33) {
                try { if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS); } catch (Throwable ignored) {}
                try { if (checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_MEDIA_IMAGES); } catch (Throwable ignored) {}
            } else {
                try { if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.READ_EXTERNAL_STORAGE); } catch (Throwable ignored) {}
            }
            if (need.size() > 0) requestPermissions(need.toArray(new String[0]), 42);
        }
        // 通知使用权（音乐歌名/封面/歌词与高德镜像必需）与无障碍读屏：首次启动自动拉起系统授权页一次
        try {
            String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            if (flat == null || !flat.contains(getPackageName())) {
                if (!sp.getBoolean("nl_auto_prompted", false)) {
                    sp.edit().putBoolean("nl_auto_prompted", true).apply();
                    uiHandler.postDelayed(new Runnable() {
                        @Override public void run() {
                            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (Throwable ignored) {}
                        }
                    }, 2200L);
                }
            }
        } catch (Throwable ignored) {}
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
                                b.setLayoutParams(btnLp());
                                b.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        selectedPoi = p;
                                        destInput.setText(p.name);
                                        selectedPoiText.setText("已选目的地：" + p.name + "（" + p.addr + "）");
                                        NavStore.candDestName = p.name;
                                        NavStore.candDestLonGcj = p.lonGcj;
                                        NavStore.candDestLatGcj = p.latGcj;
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

    private void openNotifAccessDetailSettings() {
        // 实测本机 ROM 对 NOTIFICATION_LISTENER_DETAIL_SETTINGS 静默吞掉不弹页；优先直接打开通用通知使用权列表页
        try {
            Intent list = new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS);
            if (list.resolveActivity(getPackageManager()) == null) throw new RuntimeException("no resolve");
            startActivity(list);
            toast("请在列表找到「探路先锋导航与高德同步」，把开关关掉再打开一次");
            return;
        } catch (Throwable ignored) {}
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        } catch (Throwable ignored) {}
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {}
    }

    private void openNotifAccessSettings() {
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean has = flat != null && flat.contains(getPackageName());
        if (has) {
            NavNotificationListener.rebindAndScan(this);
            toast("权限已勾选；若监听仍未绑定，请在打开的页面把「探路先锋导航与高德同步」关掉再打开一次");
        } else {
            toast("请在列表中找到「探路先锋导航与高德同步」并打开开关");
        }
        openNotifAccessDetailSettings();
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
        boolean hasPerm = flat != null && flat.contains(getPackageName());
        boolean bound = hasPerm && NavNotificationListener.isServiceConnected();
        if ("ble".equals(NavStore.transport)) ensureBluetoothOn();
        sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
        if (hasPerm) NavNotificationListener.rebindAndScan(this);
        if (!bound) {
            // 以前只看系统字符串导致「显示已勾选但服务没绑定」仍误报成功，这是开启高德同步却推不动的根因
            toast("通知监听尚未连接：请在打开页面把「探路先锋导航与高德同步」关掉再打开一次");
            openNotifAccessSettings();
        } else {
            toast("已开启高德App同步（监听已连接）：直接在高德地图里开始导航即可");
        }
    }

    /** 反推拉起高德/自检修复专用：静默开启镜像与重绑监听，绝不打开系统设置页把刚拉起的高德盖到后台 */
    private void enableMirrorForAmapLaunch() {
        NavStore.mirrorAmapEnabled = true;
        try { sp.edit().putBoolean("mirror_amap", true).apply(); } catch (Throwable ignored) {}
        refreshMirrorBtn();
        if ("ble".equals(NavStore.transport)) ensureBluetoothOn();
        sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean hasPerm = flat != null && flat.contains(getPackageName());
        if (hasPerm) NavNotificationListener.rebindAndScan(this);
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
                            + "km（约 " + NavStore.fmtDur(rp.totalDurS) + "，" + rp.steps.size() + " 个导航路段）"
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
        if (NavStore.bleConnected && System.currentTimeMillis() - NavStore.bleLastHbTs > 16000 && NavStore.bleLastHbTs > 0) {
            // v3.37：APP 退后台空闲时板端心跳降为 4 秒一次，16 秒未收到才算异常
            sb.append("（注意：16秒未收到副屏心跳）");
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
        refreshMirrorBtn();
        if (mirrorDiagText != null) {
            String flat2 = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
            boolean permOk = flat2 != null && flat2.contains(getPackageName());
            StringBuilder md = new StringBuilder();
            md.append(permOk ? "① 通知使用权：已开启\n" : "① 通知使用权：未开启（请点下方按钮去授权）\n");
            md.append(NavNotificationListener.isServiceConnected() ? "② 监听服务：已连接系统\n" : "② 监听服务：未绑定（点「一键修复同步」）\n");
            md.append("③ 高德镜像开关：").append(NavStore.mirrorAmapEnabled ? "已开启" : "未开启").append('\n');
            md.append("④ ").append(NavStore.mirrorDiag).append('\n');
            md.append("⑤ 无障碍第二数据源：").append(AmapScreenReader.sInstance != null ? "已连接" : (AmapScreenReader.isEnabledInSettings(this) ? "已勾选待拉起" : "未开启（非必需，可辅助读屏）"));
            mirrorDiagText.setText(md.toString());
        }
        if (mirrorRawText != null) {
            String full = buildMirrorRawReport();
            String show = full.length() > 1800 ? (full.substring(0, 1800) + "\n…（完整原文请点下方「复制通知原文」或「分享通知原文」）") : full;
            if (!show.contentEquals(mirrorRawText.getText())) mirrorRawText.setText(show);
        }
        if (marioDash != null) marioDash.invalidate();
        refreshAppMusicCard();
    }

    /** 一键修复高德 App 同步：权限检查 → requestRebind + 活跃通知回扫 → 开启镜像会话 → 推送3D地图 */
    /** 一键修复高德 App 同步：未授权跳真设置页；已授权但掉绑则重绑并延时核验，失败明确引导关开开关（绝不谎报已修复） */
    private void repairMirrorSync() {
        if (repairVerifyTask != null) uiHandler.removeCallbacks(repairVerifyTask);
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean permOk = flat != null && flat.contains(getPackageName());
        if (!permOk) {
            NavStore.mirrorDiag = "通知使用权未开启：请在列表页勾选「探路先锋导航与高德同步」";
            refreshStatus();
            toast("第一步：请在通知使用权列表勾选「探路先锋导航与高德同步」");
            openNotifAccessDetailSettings();
            return;
        }
        NavNotificationListener.rebindAndScan(this);
        BridgeService.ensureServiceAwake(this);
        if (!NavStore.mirrorAmapEnabled) {
            enableMirrorForAmapLaunch();
        } else {
            sendServiceAction(BridgeService.ACTION_BEGIN_SESSION, NavStore.transport, true);
        }
        refreshStatus();
        toast("已获通知使用权，正在重绑监听服务并核验…");
        repairVerifyTask = new Runnable() {
            @Override public void run() {
                repairVerifyTask = null;
                boolean conn = NavNotificationListener.isServiceConnected();
                if (!conn) NavNotificationListener.rebindAndScan(MainActivity.this);
                conn = NavNotificationListener.isServiceConnected();
                if (conn) {
                    NavStore.amapNotifPresent = NavNotificationListener.pollAmapNotifPresent();
                    sendServiceAction(BridgeService.ACTION_PUSH_MAP_NOW, null, true);
                    refreshStatus();
                    toast("监听服务已绑定！现在在高德里开始导航即可同步副屏");
                    return;
                }
                NavStore.mirrorDiag = "已授权但监听服务未绑定：需在通知使用权列表把本应用关掉再打开一次";
                refreshStatus();
                if (repairDialog != null && repairDialog.isShowing()) repairDialog.dismiss();
                repairDialog = new AlertDialog.Builder(MainActivity.this)
                        .setTitle("监听服务掉绑：请关开一次开关")
                        .setMessage("系统里「通知使用权」已勾选，但国产系统挂起了监听服务，requestRebind 无法强制拉起。\n\n"
                                + "点「去开关页关开」后会打开系统通知使用权列表，请找到：\n"
                                + "「探路先锋导航与高德同步」（注意：不是无障碍）\n"
                                + "① 把它的开关关掉（确认框点允许/确定）\n"
                                + "② 再重新打开一次\n"
                                + "完成后返回 APP，自检面板②会变成「已连接系统」。")
                        .setPositiveButton("去开关页关开", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                openNotifAccessDetailSettings();
                            }
                        })
                        .setNegativeButton("知道了", null)
                        .show();
            }
        };
        uiHandler.postDelayed(repairVerifyTask, 1800L);
    }

    private String buildMirrorRawReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("【探路先锋·高德通知原文】\n");
        String flat = android.provider.Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean permOk = flat != null && flat.contains(getPackageName());
        sb.append("通知使用权:").append(permOk ? "已开启" : "未开启")
          .append(" 监听服务:").append(NavNotificationListener.isServiceConnected() ? "已绑定" : "未绑定").append('\n');
        if (NavStore.mirrorRawMeta.length() > 0) sb.append("最近抓取：").append(NavStore.mirrorRawMeta).append("\n");
        java.util.List<String> hist = NavStore.snapshotMirrorRawHist();
        if (hist.isEmpty()) {
            sb.append("\n（尚未抓到地图通知原文。请在手机系统设置里允许高德地图发送通知，并在高德保持导航中，再点「读取当前高德通知」。）\n");
        } else {
            sb.append("\n--- 最近 ").append(hist.size()).append(" 条地图通知原文 ---\n");
            for (int i = hist.size() - 1; i >= 0; i--) sb.append(hist.get(i)).append("\n\n");
        }
        String accRaw = AmapScreenReader.lastRawSnippet;
        if (accRaw != null && accRaw.length() > 0) {
            sb.append("--- 无障碍读屏最近原文（截取） ---\n").append(accRaw).append('\n');
        }
        return sb.toString();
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
        NavStore.appInForeground = true;
        try {
            if (ipInput != null && !ipInput.hasFocus()) {
                String freshIp = BridgeService.liveBoardIp(this);
                if (freshIp != null && freshIp.length() > 0 && !freshIp.equals(ipInput.getText().toString().trim())) {
                    ipInput.setText(freshIp);
                }
            }
        } catch (Throwable ignored) {}
        try { BridgeService.startAiAlertLoopStatic(getApplicationContext()); } catch (Throwable ignored) {}
        // v3.37 省电/实时：回前台立即拉一次 AI 状态并切回高活动档（GPS/BLE 参数/10Hz 外推）
        try { BridgeService.requestAiPollNow(); } catch (Throwable ignored) {}
        try { BridgeService.refreshPowerModeStatic(); } catch (Throwable ignored) {}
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

    private void updateAiDiagView() {
        if (aiDiagTv == null) return;
        String st;
        try { st = android.text.format.DateFormat.format("HH:mm:ss", new java.util.Date()).toString(); } catch (Throwable t) { st = ""; }
        aiDiagTv.setText("更新于 " + st + "：" + NavStore.aiAlertDiag + "\n若手机收不到提醒，先点下方「通知权限设置」开启通知；或点「发送测试通知」自检系统弹窗。");
    }

    private void updateAiAlertCard() {
        if (aiAlertCard == null) return;
        int st = BridgeService.aiAlertState;
        long seq = BridgeService.aiAlertCardSeq;
        boolean spDone = (BridgeService.aiAlertSeq > 0L
                && sp.getLong("ai_alert_dismiss_seq", -1L) == BridgeService.aiAlertSeq
                && sp.getInt("ai_alert_dismiss_st", -1) == st);
        boolean show = (st == 1 || st == 3) && seq > 0L && seq != aiAlertDismissedSeq && !spDone && !BridgeService.isAiPickedLocally();
        if (!show) { aiAlertCard.setVisibility(View.GONE); aiOptBuiltKey = ""; return; }
        if (aiAlertBuiltSeq != seq) {
            aiAlertBuiltSeq = seq;
            if (st == 1) {
                aiAlertCard.setBackground(UiKit.shapeStroke(Color.rgb(255, 244, 222), Color.rgb(240, 126, 6), dp(14), 3));
                aiAlertTitle.setTextColor(Color.rgb(196, 82, 0));
                aiAlertTitle.setText("● AI 待你确认 · 请在手机上处理");
            } else {
                aiAlertCard.setBackground(UiKit.shapeStroke(Color.rgb(228, 249, 235), Color.rgb(26, 176, 86), dp(14), 3));
                aiAlertTitle.setTextColor(Color.rgb(16, 128, 58));
                aiAlertTitle.setText("● AI 任务已完成 · 结果如下");
            }
        }
        String nm = (BridgeService.aiAlertDetail != null && BridgeService.aiAlertDetail.length() > 0)
                ? BridgeService.aiAlertDetail
                : (BridgeService.aiAlertName.length() > 0 ? BridgeService.aiAlertName : "当前任务");
        String md = BridgeService.aiAlertModel.length() > 0 ? BridgeService.aiAlertModel : "WorkBuddy";
        String opts = BridgeService.aiAlertOpts != null ? BridgeService.aiAlertOpts : "";
        String pmsg = BridgeService.aiAlertPickPmsg != null ? BridgeService.aiAlertPickPmsg : "";
        String txt;
        if (st == 1 && opts.length() > 0) {
            StringBuilder optLines = new StringBuilder();
            String[] arr0 = opts.split("\\|");
            for (int k = 0; k < arr0.length && k < 6; k++) {
                String lb = arr0[k] != null ? arr0[k].trim() : "";
                if (lb.length() > 0) optLines.append("\n").append(k + 1).append(". ").append(lb);
            }
            txt = nm + "\n模型：" + md
                    + "\n与电脑弹窗一致的选项：" + optLines.toString()
                    + (pmsg.length() > 0 ? "\n回执：" + pmsg : "")
                    + "\n点下方对应按钮即可在手机上替你确认电脑弹窗。";
        } else {
            txt = nm + "\n模型：" + md + "    进度：" + BridgeService.aiAlertPct + "%"
                    + (st == 1 ? "\n点「复制内容」复制全文，点「标记已办」在手机完成提醒处理（电脑权限弹窗需在电脑前确认）。"
                               : "\n点「复制内容」复制结果，点「标记已办」在手机完成处理。");
        }
        if (!txt.contentEquals(aiAlertBody.getText())) aiAlertBody.setText(txt);
        String okey = seq + "|" + st + "|" + opts;
        if (!okey.equals(aiOptBuiltKey) && aiOptRow != null) {
            aiOptBuiltKey = okey;
            aiOptRow.removeAllViews();
            if (st == 1 && opts.length() > 0) {
                String[] arr = opts.split("\\|");
                for (int k = 0; k < arr.length && k < 6; k++) {
                    final int pickIdx = k;
                    final String lab = arr[k] != null ? arr[k].trim() : "";
                    if (lab.length() == 0) continue;
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.topMargin = dp(5);
                    aiOptRow.addView(row, rlp);
                    // 单行完整显示真实姓名/完整选项，绝不按 12 字截断，与电脑端选项一一对应
                    Button ob = mkBtn((k + 1) + ". " + (lab.length() > 48 ? lab.substring(0, 48) : lab), UiKit.ACCENT, 13);
                    ob.setAllCaps(false);
                    ob.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            aiAlertDismissedSeq = BridgeService.aiAlertCardSeq;
                            aiAlertCard.setVisibility(View.GONE);
                            BridgeService.sendAiPickStatic(MainActivity.this, pickIdx, BridgeService.aiAlertOptSig, lab);
                            toast("已选择：" + lab);
                        }
                    });
                    row.addView(ob, weightLp());
                }
                // 新的待确认弹窗出现时，自动把 APP 带到确认卡，方便在手机上直接点选
                if (aiAutoFocusSeq != seq) {
                    aiAutoFocusSeq = seq;
                    selectTab(0);
                    aiAlertCard.post(new Runnable() {
                        @Override public void run() {
                            try { aiAlertCard.requestRectangleOnScreen(
                                    new android.graphics.Rect(0, 0, aiAlertCard.getWidth(), aiAlertCard.getHeight()), true);
                            } catch (Throwable ignored) {}
                        }
                    });
                }
            }
        }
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
        LinearLayout cCfg = UiKit.card(this, root2, "副屏显示与地图设置 · 即时生效", 0);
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
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            for (int col = 0; col < 3; col++) {
                final int idx = r * 3 + col;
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
        bSyncCfg.setLayoutParams(btnLp());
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
        lp.topMargin = dp(8);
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
        if (weight > 0) {
            parent.addView(b, weightLp());
        } else {
            parent.addView(b, btnLp());
        }
        return b;
    }

    // ================= 地图收藏点（可编辑名字/坐标/删除/反推高德导航） =================
    private static final String PREF_MAP_FAVS = "map_favs_v2";

    private org.json.JSONArray loadMapFavs() {
        try { return new org.json.JSONArray(sp.getString(PREF_MAP_FAVS, "[]")); }
        catch (Throwable t) { return new org.json.JSONArray(); }
    }

    private void saveMapFavs(org.json.JSONArray arr) {
        try { sp.edit().putString(PREF_MAP_FAVS, arr.toString()).apply(); }
        catch (Throwable t) { toast("保存收藏点失败：" + t.getMessage()); }
    }

    private void buildMapFavCard() {
        final LinearLayout body = UiKit.card(this, root0, "地图收藏点（可编辑名字 / 导航 / 删除）", 0);
        final EditText nameIn = UiKit.input(this, "收藏点名称（如：公司地库）", "");
        body.addView(nameIn);
        final EditText coordIn = UiKit.input(this, "可选高德坐标 纬度,经度（不填用当前 GPS）", "");
        body.addView(coordIn);
        LinearLayout addRow = new LinearLayout(this);
        Button bAddGps = mkBtn("＋收藏当前位置", UiKit.ACCENT, 13);
        Button bAddCoord = mkBtn("＋按坐标添加", UiKit.GLASS, 13);
        addRow.addView(bAddGps, weightLp());
        addRow.addView(bAddCoord, weightLp());
        body.addView(addRow, rowLp());
        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = new Runnable() {
            @Override public void run() {
                listBox.removeAllViews();
                final org.json.JSONArray arr = loadMapFavs();
                if (arr.length() == 0) {
                    TextView empty = new TextView(MainActivity.this);
                    empty.setText("暂无收藏点：填好名称后点「＋收藏当前位置」，或输入高德坐标添加。");
                    empty.setTextSize(13);
                    empty.setTextColor(UiKit.TEXT_MID);
                    empty.setPadding(0, dp(6), 0, dp(4));
                    listBox.addView(empty, rowLp());
                    return;
                }
                for (int i = 0; i < arr.length(); i++) {
                    final int idx = i;
                    org.json.JSONObject o;
                    try { o = arr.getJSONObject(i); } catch (Throwable t) { continue; }
                    final String nm = o.optString("name", "收藏点" + (i + 1));
                    final double lat = o.optDouble("lat", 0), lon = o.optDouble("lon", 0);
                    TextView tv = new TextView(MainActivity.this);
                    tv.setText((i + 1) + ". " + nm + "  ("
                            + String.format(java.util.Locale.US, "%.5f,%.5f", lat, lon) + ")");
                    tv.setTextSize(13);
                    tv.setTextColor(UiKit.TEXT_HI);
                    tv.setPadding(0, dp(8), 0, dp(2));
                    listBox.addView(tv, rowLp());
                    LinearLayout row = new LinearLayout(MainActivity.this);
                    Button bGo = mkBtn("导航", UiKit.GREEN, 12);
                    Button bRen = mkBtn("改名", UiKit.GLASS, 12);
                    Button bDel = mkBtn("删除", UiKit.GLASS, 12);
                    row.addView(bGo, weightLp()); row.addView(bRen, weightLp()); row.addView(bDel, weightLp());
                    listBox.addView(row, rowLp());
                    bGo.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            launchAmapWithTarget(false, lat, lon, nm);
                            toast("已反推到手机高德导航：" + nm);
                        }
                    });
                    bRen.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            final EditText ed = new EditText(MainActivity.this);
                            ed.setText(nm);
                            ed.setSingleLine(true);
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("修改收藏点名称")
                                    .setView(ed)
                                    .setPositiveButton("保存", new android.content.DialogInterface.OnClickListener() {
                                        @Override public void onClick(android.content.DialogInterface d, int which) {
                                            String s = ed.getText().toString().trim();
                                            if (s.length() == 0) { toast("名称不能为空"); return; }
                                            try { arr.getJSONObject(idx).put("name", s); saveMapFavs(arr); renderRef[0].run(); toast("已改名：" + s); }
                                            catch (Throwable t) { toast("改名失败"); }
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        }
                    });
                    bDel.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            try { arr.remove(idx); saveMapFavs(arr); renderRef[0].run(); toast("已删除：" + nm); }
                            catch (Throwable t) { toast("删除失败"); }
                        }
                    });
                }
            }
        };
        bAddGps.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String nm = nameIn.getText().toString().trim();
                if (nm.length() == 0) { toast("请先填收藏点名称"); return; }
                if (!(NavStore.hasGps && NavStore.lat != 0.0)) { toast("尚无 GPS 定位，请改用「按坐标添加」"); return; }
                double[] g = ChinaCoord.wgsToGcj(NavStore.lon, NavStore.lat);
                org.json.JSONArray arr = loadMapFavs();
                try {
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("name", nm).put("lat", g[1]).put("lon", g[0]);
                    arr.put(o); saveMapFavs(arr); nameIn.setText(""); coordIn.setText(""); renderRef[0].run();
                    toast("已收藏当前位置：" + nm);
                } catch (Throwable t) { toast("收藏失败"); }
            }
        });
        bAddCoord.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String nm = nameIn.getText().toString().trim();
                if (nm.length() == 0) { toast("请先填收藏点名称"); return; }
                String cs = coordIn.getText().toString().trim().replace("，", ",");
                String[] p = cs.split("[, ]+");
                if (p.length < 2) { toast("请输入高德坐标：纬度,经度"); return; }
                try {
                    double a = Double.parseDouble(p[0].trim()), b = Double.parseDouble(p[1].trim());
                    if (a < -90 || a > 90 || b < -180 || b > 180) { toast("坐标超出范围"); return; }
                    org.json.JSONArray arr = loadMapFavs();
                    org.json.JSONObject o = new org.json.JSONObject();
                    o.put("name", nm).put("lat", a).put("lon", b);
                    arr.put(o); saveMapFavs(arr); nameIn.setText(""); coordIn.setText(""); renderRef[0].run();
                    toast("已按坐标收藏：" + nm);
                } catch (Throwable t) { toast("坐标格式不对：纬度,经度"); }
            }
        });
        renderRef[0].run();
        repositionCard(body, root0, 2);
    }

    private TextView rideStatusText = null;

    private void buildRideCard() {
        RideRecorder.init(this);
        LinearLayout cRide = UiKit.card(this, root0, "出行轨迹 · 行程记录", 2);
        rideStatusText = new TextView(this);
        rideStatusText.setTextSize(13);
        rideStatusText.setTypeface(UiKit.font(true));
        rideStatusText.setTextColor(UiKit.GREEN);
        rideStatusText.setPadding(0, dp(4), 0, dp(2));
        rideStatusText.setText(RideRecorder.status());
        cRide.addView(rideStatusText);
        cRide.addView(UiKit.hint(this, "真实导航、巡航自动记录，模拟导航不记录；轨迹保存在本机，不主动上传，可查看轨迹示意并导出 GPX。"));
        Button bHistory = mkBtn("查看轨迹 / 行程记录", UiKit.ACCENT, 14);
        bHistory.setLayoutParams(btnLp());
        cRide.addView(bHistory);
        bHistory.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try { startActivity(new Intent(MainActivity.this, RideHistoryActivity.class)); }
                catch (Throwable t) { toast("打开行程记录失败：" + t.getMessage()); }
            }
        });
        repositionCard(cRide, root0, 2);
    }

    // ================= v3.34 常用目的地（移植 MotoNav FavoritePlaces，合并进「手机选路全览」） =================
    private LinearLayout favListBox = null;

    private void buildFavSection(final LinearLayout parent) {
        LinearLayout favBtnRow = new LinearLayout(this);
        Button bFav = swBtn(favBtnRow, "☆ 收藏到常用目的地", UiKit.ACCENT, 1);
        parent.addView(favBtnRow, rowLp());
        favListBox = new LinearLayout(this);
        favListBox.setOrientation(LinearLayout.VERTICAL);
        parent.addView(favListBox);
        bFav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!hasSelDest || selDestLonGcj == 0 || selDestLatGcj == 0) {
                    String kw = extraDestInput != null ? extraDestInput.getText().toString().trim() : "";
                    double[] xy = parseLonLat(kw);
                    if (xy != null) {
                        hasSelDest = true; selDestLonGcj = xy[0]; selDestLatGcj = xy[1]; selDestName = "坐标终点";
                    } else if (selectedPoi != null && selectedPoi.name != null && selectedPoi.name.equals(kw) && selectedPoi.lonGcj != 0) {
                        hasSelDest = true; selDestLonGcj = selectedPoi.lonGcj; selDestLatGcj = selectedPoi.latGcj; selDestName = selectedPoi.name;
                    } else {
                        toast("请先点「算路线看全览」或从列表/地图选好终点，再收藏");
                        return;
                    }
                }
                promptFavoriteSave(selDestName, "", selDestLatGcj, selDestLonGcj, false); // v3.35 修正经纬度传参顺序（原 lon/lat 互换导致“名称或坐标无效”）
            }
        });
        refreshFavList();
    }

    private void refreshFavList() {
        if (favListBox == null) return;
        favListBox.removeAllViews();
        final List<FavoritePlaces.Place> favs = FavoritePlaces.load(this);
        TextView head = new TextView(this);
        head.setText("★ 常用目的地（" + favs.size() + "/" + FavoritePlaces.MAX + "）");
        head.setTextSize(13.5f);
        head.setTypeface(UiKit.font(true));
        head.setTextColor(UiKit.TEXT_HI);
        head.setPadding(0, dp(8), 0, dp(2));
        favListBox.addView(head);
        if (favs.isEmpty()) {
            favListBox.addView(UiKit.hint(this, "选好终点后点上方「☆ 收藏到常用目的地」即可添加；点常用目的地可直接算路线。"));
            return;
        }
        for (int i = 0; i < favs.size() && i < 4; i++) {
            final FavoritePlaces.Place p = favs.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setClickable(true);
            row.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            row.setLayoutParams(rlp);
            TextView nm = new TextView(this);
            nm.setText(p.name);
            nm.setTextSize(14.5f);
            nm.setTypeface(UiKit.font(true));
            nm.setTextColor(UiKit.TEXT_HI);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(nm);
            if (p.addr != null && p.addr.length() > 0) {
                TextView ad = new TextView(this);
                ad.setText(p.addr);
                ad.setTextSize(11.5f);
                ad.setTextColor(UiKit.TEXT_QUIET);
                ad.setSingleLine(true);
                ad.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(ad);
            }
            row.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    syncDestInputs(p.name);
                    computeCandidatesForGcj(p.lng, p.lat, p.name);
                }
            });
            favListBox.addView(row);
        }
        Button bManage = mkBtn("管理常用目的地（改名 / 删除）", UiKit.GLASS, 12);
        bManage.setLayoutParams(btnLp());
        favListBox.addView(bManage);
        bManage.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showFavManageDialog(); }
        });
    }

    private void promptFavoriteSave(final String defaultName, final String addr, final double lat, final double lng, final boolean manageAfter) {
        final FavoritePlaces.Place old = FavoritePlaces.find(this, lat, lng);
        final EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setText(old != null ? old.name : (defaultName == null ? "" : defaultName));
        ed.setSelection(ed.getText().length());
        ed.setPadding(dp(20), dp(12), dp(20), dp(12));
        AlertDialog.Builder fb = new AlertDialog.Builder(this)
                .setTitle(old == null ? "收藏到常用目的地" : "修改常用目的地")
                .setView(ed)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null);
        if (old != null) fb.setNeutralButton("删除", null);
        final AlertDialog d = fb.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String err = FavoritePlaces.save(MainActivity.this, ed.getText().toString(), addr, lat, lng);
                if (err != null) { ed.setError(err); return; }
                d.dismiss();
                refreshFavList();
                toast("已保存到常用目的地");
            }
        });
        if (old != null) {
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("删除 " + old.name + "？")
                            .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                                @Override public void onClick(android.content.DialogInterface dd, int which) {
                                    String err = FavoritePlaces.remove(MainActivity.this, old.id);
                                    if (err != null) { toast(err); return; }
                                    d.dismiss();
                                    refreshFavList();
                                    toast("已删除常用目的地");
                                }
                            })
                            .setNegativeButton("取消", null)
                            .show();
                }
            });
        }
    }

    private void showFavManageDialog() {
        final List<FavoritePlaces.Place> favs = FavoritePlaces.load(this);
        if (favs.isEmpty()) { toast("还没有常用目的地，选好终点后点「☆ 收藏到常用目的地」即可添加"); return; }
        final String[] names = new String[favs.size()];
        for (int i = 0; i < favs.size(); i++) names[i] = favs.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("常用目的地（" + favs.size() + "/" + FavoritePlaces.MAX + "）")
                .setItems(names, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface dd, int which) {
                        final FavoritePlaces.Place p = favs.get(which);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle(p.name)
                                .setItems(new String[]{"规划路线", "改名 / 删除"}, new android.content.DialogInterface.OnClickListener() {
                                    @Override public void onClick(android.content.DialogInterface d2, int action) {
                                        if (action == 0) {
                                            syncDestInputs(p.name);
                                            computeCandidatesForGcj(p.lng, p.lat, p.name);
                                        } else {
                                            promptFavoriteSave(p.name, p.addr, p.lat, p.lng, true);
                                        }
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void repositionCard(LinearLayout body, LinearLayout root, int idx) {
        try {
            View outer = (View) body.getParent();
            if (outer != null && outer.getParent() != null) {
                ((ViewGroup) outer.getParent()).removeView(outer);
                root.addView(outer, Math.min(idx, root.getChildCount()));
                outer.setAlpha(1f);
                outer.setTranslationY(0f);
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
        LinearLayout cCand = UiKit.card(this, root0, "手机选路全览 · 选好直接推副屏", 1);
        cCand.addView(UiKit.hint(this, "在手机上输目的地或点下方地图选点，地图全览最多 3 条路线，点路线卡选定。副屏只显示结果、绝不做选路操作。默认驾车不降级摩托。"));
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
                mode = extraCandMode; // 统一出行方式：反推高德与多候选算路共用，避免重复按钮
                sp.edit().putString("mode", mode).apply();
                BridgeService.panelModeCode = RouteCandidates.modeCode(extraCandMode);
                refreshCandModeBtns();
            }
        };
        btnCandModeCar.setOnClickListener(modeClick);
        btnCandModeBike.setOnClickListener(modeClick);
        btnCandModeWalk.setOnClickListener(modeClick);
        refreshCandModeBtns();

        extraDestInput = UiKit.input(this, "输入目的地（如：成都天府广场），或点下方地图任意位置选终点", "");
        cCand.addView(extraDestInput);
        // 两个目的地输入框双向同步（不同才 setText，自动收敛无死循环），手动改字即失效旧坐标
        extraDestInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String cur = s != null ? s.toString() : "";
                if (destInput != null && destInput.getText() != null && !cur.contentEquals(destInput.getText())) {
                    destInput.setText(cur);
                }
                if (!cur.trim().equals(selDestName)) hasSelDest = false;
            }
        });
        if (destInput != null) destInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                String cur = s != null ? s.toString() : "";
                if (extraDestInput != null && extraDestInput.getText() != null && !cur.contentEquals(extraDestInput.getText())) {
                    extraDestInput.setText(cur);
                }
                if (!cur.trim().equals(selDestName)) hasSelDest = false;
            }
        });
        LinearLayout poBtnRow = new LinearLayout(this);
        Button bFindPoi = swBtn(poBtnRow, "选地点列表", UiKit.GLASS, 1);
        Button bCalcCand = swBtn(poBtnRow, "算路线看全览", UiKit.ACCENT, 1);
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
        mapOverviewBox = new LinearLayout(this);
        mapOverviewBox.setOrientation(LinearLayout.VERTICAL);
        cCand.addView(mapOverviewBox);
        candListBox = new LinearLayout(this);
        candListBox.setOrientation(LinearLayout.VERTICAL);
        cCand.addView(candListBox);
        candSummaryText = swInfo(cCand, RouteCandidates.lastComputeMsg, UiKit.TEXT_MID);

        LinearLayout pushRow = new LinearLayout(this);
        Button bPushBoard = swBtn(pushRow, "推送选中路线到副屏", UiKit.GREEN, 1);
        Button bStartTracker = swBtn(pushRow, "反推到高德导航", UiKit.ACCENT, 1);
        cCand.addView(pushRow, rowLp());
        bPushBoard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pushCandidatesNow(false); startTrackerCandidateNav(); }
        });
        bStartTracker.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapInternal(false); }
        });

        LinearLayout moreNav = new LinearLayout(this);
        moreNav.setOrientation(LinearLayout.VERTICAL);
        cCand.addView(moreNav, rowLp());
        final Button bMoreNav = mkBtn("更多导航模式（SDK GPS / 模拟 / 高德预览） ▸", UiKit.GLASS, 13);
        bMoreNav.setLayoutParams(btnLp());
        cCand.addView(bMoreNav, rowLp());
        LinearLayout sdkNavRow = new LinearLayout(this);
        Button bSdkGps = swBtn(sdkNavRow, "SDK GPS 导航", UiKit.GLASS, 1);
        Button bSdkEmu = swBtn(sdkNavRow, "模拟导航", UiKit.GLASS, 1);
        Button bSdkStop = swBtn(sdkNavRow, "停止 SDK", UiKit.GLASS, 1);
        moreNav.addView(sdkNavRow, rowLp());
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
                toast("已停止内嵌 SDK 导航");
            }
        });

        LinearLayout routeRow = new LinearLayout(this);
        Button bOpenRouteBoard = swBtn(routeRow, "高德路线预览", UiKit.GLASS, 1);
        moreNav.addView(routeRow, rowLp());
        bOpenRouteBoard.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchAmapInternal(true); }
        });
        sdkEngineText = swInfo(moreNav, "", UiKit.TEXT_HI);
        moreNav.setVisibility(View.GONE);
        bMoreNav.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = moreNav.getVisibility() == View.VISIBLE;
                moreNav.setVisibility(open ? View.GONE : View.VISIBLE);
                bMoreNav.setText(open ? "更多导航模式（SDK GPS / 模拟 / 高德预览） ▸"
                                      : "收起更多导航模式 ▾");
            }
        });
        repositionCard(cCand, root0, 1);
        buildFavSection(cCand); // v3.34 地图收藏点并入手机选路全览 → 常用目的地（移植 MotoNav FavoritePlaces）
        buildRideCard(); // v3.34 出行轨迹 / 行程记录（移植 MotoNav RideRecorder + RideHistoryActivity）

        // ---------- 2. 收音机与 MP3 播客（Tab1 副屏道具，插到页首） ----------
        LinearLayout cRad = UiKit.card(this, root1, "收音机与 MP3 播客（副屏本机拉流外放）", 2);
        LinearLayout radQuick = new LinearLayout(this);
        Button bRadPlay = swBtn(radQuick, "打开并播放", UiKit.GREEN, 1);
        Button bRadStop = swBtn(radQuick, "关闭收音机", UiKit.GLASS, 1);
        bRadPlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendRadioAction("/radio?cmd=play", "已打开收音机并开始播放"); }
        });
        bRadStop.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendRadioAction("/radio?cmd=close", "已关闭收音机并停止播放"); }
        });
        cRad.addView(radQuick, rowLp());
        cRad.addView(UiKit.hint(this, "音频由副屏本机 Wi-Fi 直连拉流并经 ES8311 喇叭外放，不走手机蓝牙转发。仅播放时外放：暂停只停声保留收音机页；「关闭收音机」= 停止播放并回桌面；语音唤醒也会立即停流让出音频通道。控制优先走蓝牙（无需同一 Wi-Fi），RSS/搜索播放需手机与副屏在同一 Wi-Fi。"));
        LinearLayout rRow1 = new LinearLayout(this);
        addRadioBtn(rRow1, "收音机页", "/radio?cmd=open", "副屏已打开收音机页");
        addRadioBtn(rRow1, "播放", "/radio?cmd=play", "已发送播放");
        addRadioBtn(rRow1, "暂停", "/radio?cmd=pause", "已暂停收音机");
        addRadioBtn(rRow1, "关闭收音机", "/radio?cmd=close", "已关闭收音机并停止播放");
        cRad.addView(rRow1, rowLp());
        LinearLayout rVolRow = new LinearLayout(this);
        addRadioBtn(rVolRow, "音量 -", "/radio?cmd=voldown", "副屏音量 -10%");
        addRadioBtn(rVolRow, "音量 +", "/radio?cmd=volup", "副屏音量 +10%");
        cRad.addView(rVolRow, rowLp());
        LinearLayout rRow2 = new LinearLayout(this);
        addRadioBtn(rRow2, "上一台", "/radio?cmd=prev", "已切上一台");
        addRadioBtn(rRow2, "下一台", "/radio?cmd=next", "已切下一台");
        addRadioBtn(rRow2, "选台菜单", "/radio?cmd=menu&cat=0", "副屏已打开选台菜单");
        addRadioBtn(rRow2, "播客列表", "/radio?cmd=menu&cat=4", "副屏已切到播客列表");
        cRad.addView(rRow2, rowLp());

        SettingWidgets.divider(cRad);
        SettingWidgets.subhead(cRad, "搜索更多电台（开源 radio-browser.info 电台库，免费无需 Key）");
        radioSearchInput = UiKit.input(this, "输入关键词搜索电台（如 音乐 / 新闻 / FM / 城市名；留空看高票中文台）", "");
        cRad.addView(radioSearchInput);
        Button bRadSearch = mkBtn("搜索电台（取前 16 个可播 MP3 台）", UiKit.ACCENT, 13);
        bRadSearch.setLayoutParams(btnLp());
        cRad.addView(bRadSearch);
        radioSearchBox = new LinearLayout(this);
        radioSearchBox.setOrientation(LinearLayout.VERTICAL);
        cRad.addView(radioSearchBox);
        bRadSearch.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String kw = radioSearchInput != null ? radioSearchInput.getText().toString().trim() : "";
                radioSearchBox.removeAllViews();
                radioSearchBox.addView(UiKit.hint(MainActivity.this, "正在搜索 radio-browser 电台库…"));
                new Thread(new Runnable() {
                    @Override public void run() {
                        try {
                            final List<RadioBrowser.Station> sts = RadioBrowser.search(kw, 16);
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    radioSearchBox.removeAllViews();
                                    if (sts.isEmpty()) {
                                        radioSearchBox.addView(UiKit.hint(MainActivity.this, "没有搜到可播放的 MP3 电台，换个关键词试试"));
                                        return;
                                    }
                                    for (int i = 0; i < sts.size(); i++) {
                                        final RadioBrowser.Station st = sts.get(i);
                                        Button sb = mkBtn("▶ " + st.name + (st.bitrate > 0 ? " · " + st.bitrate + "k" : ""), UiKit.GLASS, 12);
                                        sb.setTextColor(UiKit.TEXT_HI);
                                        sb.setLayoutParams(btnLp());
                                        sb.setOnClickListener(new View.OnClickListener() {
                                            @Override public void onClick(View v) {
                                                try {
                                                    JSONObject jo = new JSONObject();
                                                    jo.put("url", st.url);
                                                    jo.put("name", st.name);
                                                    jo.put("dur", 0);
                                                    jo.put("pod", 0);
                                                    postJsonToBoard("/radio", jo.toString(), "已让副屏播放：" + st.name);
                                                } catch (Throwable t) { toast("构造播放指令失败：" + t.getMessage()); }
                                            }
                                        });
                                        radioSearchBox.addView(sb);
                                    }
                                    radioSearchBox.addView(UiKit.hint(MainActivity.this, "点某台即让副屏直接拉流播放（需手机与副屏同一 Wi-Fi 下发地址；副屏需能访问该流地址）"));
                                }
                            });
                        } catch (final Exception e) {
                            runOnUiThread(new Runnable() {
                                @Override public void run() {
                                    radioSearchBox.removeAllViews();
                                    radioSearchBox.addView(UiKit.hint(MainActivity.this, "搜索失败：" + e.getMessage() + "（手机需联网访问 radio-browser.info）"));
                                }
                            });
                        }
                    }
                }, "radio-search").start();
            }
        });

        SettingWidgets.subhead(cRad, "内置台快速试听（亦可直接在副屏点台卡）");
        String[] stNames = {"中文新闻", "宝岛联播", "城市广播", "NPR英语", "亚洲热歌", "华语流行"};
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
                @Override public void onClick(View v) { sendRadioAction(p, okm); }
            });
        }
        cRad.addView(stRow1, rowLp());
        cRad.addView(stRow2, rowLp());

        SettingWidgets.divider(cRad);
        SettingWidgets.subhead(cRad, "MP3 播客：RSS 订阅列表推送 或 单集直链即点即播");
        rssInput = UiKit.input(this, "RSS 地址（解析 MP3 单集，不支持 m3u8 / m4a）", sp.getString("pod_rss", "https://feeds.npr.org/510289/podcast.xml"));
        cRad.addView(rssInput);
        Button bRss = mkBtn("拉取 RSS 并推到副屏播客列表", UiKit.ACCENT, 13);
        bRss.setLayoutParams(btnLp());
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
        bMp3.setLayoutParams(btnLp());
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
        LinearLayout radMore = new LinearLayout(this);
        radMore.setOrientation(LinearLayout.VERTICAL);
        for (int i = cRad.getChildCount() - 1; i >= 2; i--) {
            View mv = cRad.getChildAt(i);
            cRad.removeViewAt(i);
            radMore.addView(mv, 0);
        }
        cRad.addView(radMore, rowLp());
        final Button bRadMore = mkBtn("选台 / RSS 播客 / MP3 直链 ▸", UiKit.GLASS, 13);
        bRadMore.setLayoutParams(btnLp());
        cRad.addView(bRadMore, 2);
        radMore.setVisibility(View.GONE);
        bRadMore.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = radMore.getVisibility() == View.VISIBLE;
                radMore.setVisibility(open ? View.GONE : View.VISIBLE);
                bRadMore.setText(open ? "选台 / RSS 播客 / MP3 直链 ▸" : "收起选台与播客 ▾");
            }
        });
        repositionCard(cRad, root1, 1);
        buildBadgeCard();

        // ---------- 4. 来电横幅提醒（Tab1）；出行轨迹/行程记录已独立成卡（见 buildRideCard） ----------
        LinearLayout cCall = UiKit.card(this, root1, "来电横幅提醒", 4);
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
        cCall.addView(UiKit.hint(this, "授权后手机响铃时副屏顶部弹出红底来电横幅，接听/挂断自动清除。"));
        callRideStatusText = swInfo(cCall, "", UiKit.TEXT_MID);
        refreshCallRideButtons();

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
                LinearLayout mapHost = (mapOverviewBox != null) ? mapOverviewBox : cMap;
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300));
                mlp.topMargin = dp(8);
                mapHost.addView(sdkMapView, mlp);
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
                mapHost.addView(UiKit.hint(this, "点地图任意位置即选为终点并自动算 3 条路线（红线=当前选中，灰线=备选），镜头自动缩放至全览。点路线卡切换选中项。"));
            } catch (Throwable t) {
                sdkAMap = null;
                cMap.addView(UiKit.hint(this, "内嵌地图初始化异常：" + t.getClass().getSimpleName() + " " + t.getMessage() + "（请核对 Android Key 包名与 SHA1 绑定）"));
            }
        } else {
            if (mapOverviewBox != null) {
                mapOverviewBox.addView(UiKit.hint(this, "内嵌高德地图需先在「高德与地图」页填 Android Key 并保存重启（未填也能用上方 Web Key 搜地名算路，算好后路线照样可推副屏/反推高德）。"));
            }
            cMap.addView(UiKit.hint(this, "填入 Android Key 并保存重启后，可交互地图会显示在「闯关导航」首页的选路全览卡中。"));
        }
        cMap.addView(UiKit.hint(this, "提示：内嵌地图已移至「闯关导航」首页的「手机选路全览」卡内，选终点、看路线、选线、推送副屏无需再切页。"));
        repositionCard(cMap, root2, 2);
        // v3.34 c3（destCard）已移除，禁止 repositionCard 重新加回 root0
    }

    // ======= 简洁下拉壳：保留原卡片能力，把次要入口收进标题下拉，不删除任何功能 =======
    private LinearLayout findCardBody(LinearLayout root, String part) {
        if (root == null || part == null) return null;
        for (int i = 0; i < root.getChildCount(); i++) {
            View v = root.getChildAt(i);
            if (v instanceof LinearLayout) {
                LinearLayout outer = (LinearLayout) v;
                if (outer.getChildCount() >= 3 && outer.getChildAt(0) instanceof LinearLayout) {
                    StringBuilder hs = new StringBuilder();
                    LinearLayout head = (LinearLayout) outer.getChildAt(0);
                    for (int j = 0; j < head.getChildCount(); j++) {
                        View c = head.getChildAt(j);
                        if (c instanceof TextView) hs.append(((TextView) c).getText());
                    }
                    // UiKit.card 结构：child0=head, child1=分隔线 View, child2=body
                    if (hs.toString().contains(part)) {
                        for (int k = 1; k < outer.getChildCount(); k++) {
                            if (outer.getChildAt(k) instanceof LinearLayout) {
                                return (LinearLayout) outer.getChildAt(k);
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private void setCardTitle(LinearLayout body, String title) {
        if (body == null || title == null) return;
        View outer = (View) body.getParent();
        if (!(outer instanceof LinearLayout)) return;
        LinearLayout card = (LinearLayout) outer;
        if (card.getChildCount() == 0) return;
        View head = card.getChildAt(0);
        for (int i = 0; i < ((LinearLayout) head).getChildCount(); i++) {
            View c = ((LinearLayout) head).getChildAt(i);
            if (c instanceof TextView && ((TextView) c).getText().toString().length() > 2) {
                String old = ((TextView) c).getText().toString().replace(" ▾", "").replace(" ▸", "");
                ((TextView) c).setText(old.equals(title) ? old : title);
                return;
            }
        }
    }

    private void makeDropdown(LinearLayout body, boolean collapsed) {
        if (body == null) return;
        View outer = (View) body.getParent();
        if (!(outer instanceof LinearLayout)) return;
        final LinearLayout card = (LinearLayout) outer;
        final View head = card.getChildCount() > 0 ? card.getChildAt(0) : null;
        if (!(head instanceof LinearLayout)) return;
        body.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        final TextView titleTv = new TextView(this);
        titleTv.setTextSize(14.5f);
        titleTv.setTypeface(UiKit.font(true));
        titleTv.setTextColor(UiKit.TEXT_HI);
        for (int i = 0; i < ((LinearLayout) head).getChildCount(); i++) {
            View c = ((LinearLayout) head).getChildAt(i);
            if (c instanceof TextView && ((TextView) c).getText().toString().length() > 2) {
                titleTv.setText(((TextView) c).getText().toString().replace(" ▾", "").replace(" ▸", ""));
                ((TextView) c).setVisibility(View.GONE);
                break;
            }
        }
        if (titleTv.getText().length() == 0) return;
        ((LinearLayout) head).addView(titleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        titleTv.setText(titleTv.getText().toString() + (collapsed ? " ▸" : " ▾"));
        head.setClickable(true);
        head.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean open = body.getVisibility() == View.VISIBLE;
                body.setVisibility(open ? View.GONE : View.VISIBLE);
                if (head instanceof LinearLayout && ((LinearLayout) head).getChildCount() > 0) {
                    View badge = ((LinearLayout) head).getChildAt(0);
                    if (badge instanceof UiKit.CoinBadgeView) {
                        badge.setScaleX(0.25f);
                        badge.animate().scaleX(1f).setDuration(220).start();
                    }
                }
                String t = titleTv.getText().toString().replace(" ▾", "").replace(" ▸", "");
                titleTv.setText(t + (open ? " ▸" : " ▾"));
            }
        });
    }

    private LinearLayout appMusicCardRef = null;
    private LinearLayout buildAppMusicCard() {
        LinearLayout c = UiKit.card(this, root1, "正在播放 · 手机音乐（封面/歌名/作者/歌词）", 0);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        appMusicCoverIv = new ImageView(this);
        appMusicCoverIv.setLayoutParams(new LinearLayout.LayoutParams(dp(78), dp(78)));
        appMusicCoverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        appMusicCoverIv.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
        row.addView(appMusicCoverIv);
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        appMusicTitleTv = new TextView(this);
        appMusicTitleTv.setTextSize(14.5f);
        appMusicTitleTv.setTypeface(UiKit.font(true));
        appMusicTitleTv.setTextColor(UiKit.TEXT_HI);
        appMusicTitleTv.setText("未读到手机歌曲（开启通知使用权后自动同步）");
        info.addView(appMusicTitleTv);
        appMusicLyricTv = new TextView(this);
        appMusicLyricTv.setTextSize(12.5f);
        appMusicLyricTv.setTextColor(UiKit.TEXT_MID);
        appMusicLyricTv.setLineSpacing(0, 1.25f);
        info.addView(appMusicLyricTv);
        row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        c.addView(row, rowLp());
        Button bMusicPerm = mkBtn("开启音乐读取权限（通知使用权，听歌名封面必开）", UiKit.ACCENT, 14);
        bMusicPerm.setLayoutParams(btnLp());
        c.addView(bMusicPerm);
        bMusicPerm.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openNotifAccessSettings(); }
        });

        Button bMusicTest = mkBtn("立即读取手机当前歌曲（自测歌名封面歌词）", UiKit.GREEN, 14);
        bMusicTest.setLayoutParams(btnLp());
        c.addView(bMusicTest);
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
        bMusicPushWake.setLayoutParams(btnLp());
        c.addView(bMusicPushWake);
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
        c.addView(muCtlRow);
        bPrev.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_PREV); } });
        bTog.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_TOGGLE); } });
        bNext.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_NEXT); } });

        Button bOpenPlayer = mkBtn("拉起手机当前音乐 App（副屏点封面也可触发）", UiKit.GLASS, 13);
        bOpenPlayer.setLayoutParams(btnLp());
        c.addView(bOpenPlayer);
        bOpenPlayer.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_OPEN_APP); }
        });
        LinearLayout volRow = new LinearLayout(this);
        Button bVolDown = mkBtn("音量 -（调手机）", UiKit.GLASS, 13);
        Button bVolUp = mkBtn("音量 +（调手机）", UiKit.GLASS, 13);
        volRow.addView(bVolDown, weightLp());
        volRow.addView(bVolUp, weightLp());
        c.addView(volRow, rowLp());
        bVolDown.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_VOL_DOWN); } });
        bVolUp.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { testMusicCmd(MediaBridge.CMD_VOL_UP); } });
        c.addView(UiKit.hint(this, "音乐只从手机或车载蓝牙发声，副屏喇叭不外放歌曲（避免小喇叭音质差）。副屏只同步显示封面/歌名/歌手/歌词/进度并遥控：三个圆钮上一首/播放暂停/下一首，左右滑封面切歌，点封面播放暂停，点歌名/歌手反向拉起手机播放器；音量 +/- 与底部音量条直接调「手机媒体音量」，副屏弹出中央毛玻璃音量表盘。歌词来自媒体会话或通知栏歌词行（QQ音乐/网易云可在设置里开启「通知栏歌词」）。"));

        appMusicCardRef = c;
        return c;
    }

    private void refreshAppMusicCard() {
        if (appMusicTitleTv == null) return;
        String title = NavStore.musicTitle != null ? NavStore.musicTitle : "";
        String artist = NavStore.musicArtist != null ? NavStore.musicArtist : "";
        String lyric = NavStore.musicLyric != null ? NavStore.musicLyric : "";
        String key = title + "|" + artist + "|" + lyric + "|" + (NavStore.musicPlaying ? "1" : "0")
                + "|" + (NavStore.musicCover != null ? "c" : "n");
        if (key.contentEquals(appMusicLastKey)) return;
        appMusicLastKey = key;
        appMusicTitleTv.setText(title.length() > 0
                ? (NavStore.musicPlaying ? "♪ " : "‖ ") + title + (artist.length() > 0 ? "  ·  " + artist : "")
                : "未读到手机歌曲（开启通知使用权后自动同步）");
        appMusicLyricTv.setText(lyric.length() > 0 ? "歌词：" + lyric : MediaBridge.lastDiag);
        if (NavStore.musicCover != null) {
            try { appMusicCoverIv.setImageBitmap(NavStore.musicCover); } catch (Throwable ignored) {}
        } else {
            appMusicCoverIv.setImageDrawable(null);
        }
    }

    private void addRadioBtn(LinearLayout row, String text, final String path, final String okMsg) {
        Button b = mkBtn(text, UiKit.GLASS, 11);
        b.setTextColor(UiKit.TEXT_HI);
        row.addView(b, weightLp());
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { sendRadioAction(path, okMsg); }
        });
    }

    private void refreshCandModeBtns() {
        recolorButton(btnCandModeCar, "驾车（默认）", "car".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
        recolorButton(btnCandModeBike, "骑行", "bike".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
        recolorButton(btnCandModeWalk, "步行", "walk".equals(extraCandMode) ? UiKit.ACCENT : UiKit.GLASS);
    }

    private void searchDestForCandidates() { searchDestForCandidates(false); }

    private void searchDestForCandidates(final boolean autoCompute) {
        final String key = keyInput.getText().toString().trim();
        String kwTmp = extraDestInput.getText().toString().trim();
        if (kwTmp.length() == 0 && destInput != null) kwTmp = destInput.getText().toString().trim();
        final String kw = kwTmp;
        if (key.length() == 0) { toast("按地名搜索需有效 Web 服务 Key；也可直接点下方地图选终点（需 Android Key）"); return; }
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
                                setTextIfDiff(candSummaryText, "未搜到「" + kw + "」，请换个更精确的关键词或点地图选点");
                                return;
                            }
                            if (autoCompute) {
                                AmapNav.Poi p0 = list.get(0);
                                selectedPoi = p0;
                                if (selectedPoiText != null) selectedPoiText.setText("已选目的地：" + p0.name);
                                hasSelDest = true;
                                selDestLonGcj = p0.lonGcj; selDestLatGcj = p0.latGcj; selDestName = p0.name;
                                syncDestInputs(p0.name);
                                computeCandidatesForGcj(p0.lonGcj, p0.latGcj, p0.name);
                                return;
                            }
                            for (int i = 0; i < list.size() && i < 6; i++) {
                                final AmapNav.Poi p = list.get(i);
                                Button b = mkBtn(p.name + "（" + shortAddr(p.addr) + "）", UiKit.GLASS, 12);
                                b.setTextColor(UiKit.TEXT_HI);
                                b.setLayoutParams(btnLp());
                                extraPoiBox.addView(b);
                                b.setOnClickListener(new View.OnClickListener() {
                                    @Override public void onClick(View v) {
                                        selectedPoi = p;
                                        if (selectedPoiText != null) selectedPoiText.setText("已选目的地：" + p.name);
                                        hasSelDest = true;
                                        selDestLonGcj = p.lonGcj; selDestLatGcj = p.latGcj; selDestName = p.name;
                                        syncDestInputs(p.name);
                                        extraPoiBox.removeAllViews();
                                        computeCandidatesForGcj(p.lonGcj, p.latGcj, p.name);
                                    }
                                });
                            }
                            setTextIfDiff(candSummaryText, "搜到 " + list.size() + " 个地点，点上方一个立即算路线并全览");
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

    private void syncDestInputs(String txt) {
        if (txt == null) return;
        if (extraDestInput != null && (extraDestInput.getText() == null || !txt.contentEquals(extraDestInput.getText()))) {
            extraDestInput.setText(txt);
        }
        if (destInput != null && (destInput.getText() == null || !txt.contentEquals(destInput.getText()))) {
            destInput.setText(txt);
        }
    }

    private void computeCandidatesForCurrentTarget() {
        if (hasSelDest && selDestLonGcj != 0 && selDestLatGcj != 0) {
            computeCandidatesForGcj(selDestLonGcj, selDestLatGcj, selDestName);
            return;
        }
        String kw = extraDestInput != null ? extraDestInput.getText().toString().trim() : "";
        if (kw.length() == 0 && destInput != null) kw = destInput.getText().toString().trim();
        double[] xy = parseLonLat(kw);
        if (xy != null) { computeCandidatesForGcj(xy[0], xy[1], "坐标终点"); return; }
        if (selectedPoi != null && selectedPoi.name != null && selectedPoi.name.equals(kw) && selectedPoi.lonGcj != 0) {
            computeCandidatesForGcj(selectedPoi.lonGcj, selectedPoi.latGcj, selectedPoi.name);
            return;
        }
        if (kw.length() == 0) { toast("请先输入目的地名称，或直接点下方地图选终点"); return; }
        searchDestForCandidates(true);
    }

    private void computeCandidatesForGcj(final double dLonGcj, final double dLatGcj, final String dName) {
        hasSelDest = true;
        selDestLonGcj = dLonGcj; selDestLatGcj = dLatGcj;
        selDestName = (dName != null && dName.length() > 0) ? dName : "地图选点";
        shareRoute = null;
        NavStore.candDestLonGcj = dLonGcj; NavStore.candDestLatGcj = dLatGcj;
        NavStore.candDestName = selDestName;
        syncDestInputs(selDestName);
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
                String label = (i + 1) + ". " + NavStore.fmtDur(r.totalDurS) + " · "
                        + String.format(java.util.Locale.US, "%.1f", r.totalM / 1000.0) + "km"
                        + (r.lights >= 0 ? " · 灯" + r.lights : "")
                        + (r.labelTag != null && r.labelTag.length() > 0 ? " · " + r.labelTag : "")
                        + (i == sel ? "  [当前选中]" : "");
                Button b = mkBtn(label, i == sel ? UiKit.ACCENT : UiKit.GLASS, 12);
                b.setTextColor(i == sel ? Color.WHITE : UiKit.TEXT_HI);
                b.setLayoutParams(btnLp());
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
                try {
                    com.amap.api.maps.model.LatLngBounds.Builder bb = new com.amap.api.maps.model.LatLngBounds.Builder();
                    int bc = 0;
                    for (AmapNav.RoutePlan r : list) {
                        if (r == null || r.lats == null) continue;
                        int n = r.lats.length;
                        int st = Math.max(1, n / 120);
                        for (int j = 0; j < n; j += st) {
                            double[] g = ChinaCoord.wgsToGcj(r.lons[j], r.lats[j]);
                            bb.include(new com.amap.api.maps.model.LatLng(g[1], g[0]));
                            bc++;
                        }
                    }
                    bb.include(endLL);
                    bc++;
                    if (bc > 1) sdkAMap.animateCamera(com.amap.api.maps.CameraUpdateFactory.newLatLngBounds(bb.build(), 70));
                    else sdkAMap.moveCamera(com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(endLL, 12.5f));
                } catch (Throwable berr) {
                    sdkAMap.moveCamera(com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(endLL, 12.5f));
                }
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
            bs.pushRouteOptionsBinary(pkt, false);
        } else {
            postBytesToBoard("/routeopts", pkt);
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

    private static final int[] BADGE_BG_COLORS = {
        Color.rgb(16, 20, 28), Color.rgb(255, 255, 255), Color.rgb(255, 246, 229), Color.rgb(27, 58, 92),
        Color.rgb(247, 198, 217), Color.rgb(255, 199, 44), Color.rgb(28, 78, 56), Color.rgb(43, 30, 75)
    };
    private static final String[] BADGE_BG_NAMES = {"曜石黑", "纯白", "奶白", "冰蓝", "樱花粉", "问号金", "森林绿", "星空紫"};

    private void buildBadgeCard() {
        LinearLayout cBadge = UiKit.card(this, root1, "电子徽章（手机选图上传到副屏 8 槽位）", 1);
        cBadge.addView(UiKit.hint(this, "流程：点 1~8 选槽位 → 点「从相册选图」（或在手机相册/文件管理里直接「分享 → 探路先锋」）→ 调缩放、拖动位置、选背景色 → 点绿色「上传到副屏」。图片按副屏原生 320×320 JPEG 直传，解码成功率最高。1~8 槽位直接列出并显示手机上传过的缩略图。插 TF 卡自动存卡断电不丢；未插 TF 卡仅存内存、断电清空。"));

        // 方形预览（无边框，贴合板子方形屏）
        LinearLayout ivWrap = new LinearLayout(this);
        ivWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        badgePreviewIv = new ImageView(this);
        badgePreviewIv.setLayoutParams(new LinearLayout.LayoutParams(dp(260), dp(260)));
        android.graphics.drawable.GradientDrawable bdShape = new android.graphics.drawable.GradientDrawable();
        bdShape.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        bdShape.setCornerRadius(dp(6));
        bdShape.setColor(Color.TRANSPARENT);
        badgePreviewIv.setBackground(bdShape);
        badgePreviewIv.setScaleType(ImageView.ScaleType.FIT_XY);
        ivWrap.addView(badgePreviewIv);
        cBadge.addView(ivWrap, fullLp());
        cBadge.addView(UiKit.hint(this, "在方形预览图上按住拖动即可微调主体位置；缩放、位置与背景色会烘进 320×320 图，与副屏方形槽位 1:1 对应。"));

        // 1~8 槽位直接列在 UI 上（不走下拉），已上传的槽位显示微缩图
        SettingWidgets.subhead(cBadge, "槽位 1~8（点选；* 表示副屏已有图，缩略图为手机上传过的图）");
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            for (int c = 0; c < 4; c++) {
                final int idx = r * 4 + c;
                final int sIdx = idx + 1;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(4), dp(4), dp(4), dp(4));
                cell.setClickable(true);
                ImageView iv = new ImageView(this);
                iv.setLayoutParams(new LinearLayout.LayoutParams(dp(50), dp(52)));
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(6), 1));
                badgeThumbIvs[idx] = iv;
                cell.addView(iv);
                TextView lb = new TextView(this);
                lb.setText(String.valueOf(sIdx));
                lb.setTextSize(12.5f);
                lb.setTypeface(UiKit.font(true));
                lb.setTextColor(UiKit.TEXT_HI);
                lb.setGravity(Gravity.CENTER);
                badgeSlotLbls[idx] = lb;
                cell.addView(lb);
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { badgeSlot = sIdx; refreshBadgeSlotBtns(); }
                });
                row.addView(cell, weightLp());
            }
            cBadge.addView(row, rowLp());
        }

        LinearLayout zRow = new LinearLayout(this);
        zRow.setGravity(Gravity.CENTER_VERTICAL);
        Button bZOut = mkBtn("－", UiKit.GLASS, 15);
        Button bZIn = mkBtn("＋", UiKit.GLASS, 15);
        SeekBar zSeek = new SeekBar(this);
        zSeek.setMax(170); // 50..220
        zSeek.setProgress(badgeZoomPct - 50);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, dp(44), 1);
        slp.leftMargin = dp(6); slp.rightMargin = dp(6);
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(dp(56), dp(44));
        zRow.addView(bZOut, zlp);
        zRow.addView(zSeek, slp);
        LinearLayout.LayoutParams zlp2 = new LinearLayout.LayoutParams(dp(56), dp(44));
        zRow.addView(bZIn, zlp2);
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
                b.setTextSize(12.5f);
                b.setSingleLine(true);
                b.setTypeface(UiKit.font(true));
                b.setTextColor(idx == 1 || idx == 2 || idx == 4 || idx == 5 ? Color.rgb(40, 30, 20) : Color.WHITE);
                b.setGravity(Gravity.CENTER);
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
        Button bPick = mkBtn("从相册选图", UiKit.ACCENT, 14);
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

        badgeUploadBtn = mkBtn("上传到副屏 · 槽位 1", UiKit.GREEN, 14);
        badgeUploadBtn.setLayoutParams(btnLp());
        cBadge.addView(badgeUploadBtn);
        badgeUploadBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { uploadBadgeToBoard(); }
        });

        LinearLayout opRow = new LinearLayout(this);
        badgeSlideBtn = mkBtn("轮播：关", UiKit.GLASS, 13);
        Button bOpenBadge = mkBtn("打开徽章", UiKit.ACCENT, 13);
        opRow.addView(badgeSlideBtn, weightLp());
        opRow.addView(bOpenBadge, weightLp());
        cBadge.addView(opRow, rowLp());
        badgeSlideBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean want = !badgeSlideOn;
                badgeSlideOn = want;
                refreshBadgeSlotBtns();
                doBoardGet("/api/badge?op=slide&on=" + (want ? 1 : 0), want ? "已打开徽章轮播" : "已关闭徽章轮播");
                refreshBadgeStatusSoon();
            }
        });
        bOpenBadge.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { doBoardGet("/api/badge?op=open&slot=" + badgeSlot, "已请求副屏打开电子徽章页"); refreshBadgeStatusSoon(); }
        });

        LinearLayout opRow2 = new LinearLayout(this);
        Button bRefr = mkBtn("刷新占用状态", UiKit.GLASS, 13);
        Button bDel = mkBtn("删除本槽图片", UiKit.COIN_GOLD, 13);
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
                                clearBadgeThumb(badgeSlot);
                                refreshBadgeSlotBtns();
                                refreshBadgeStatusSoon();
                            }
                        }).show();
            }
        });

        badgeInfo = swInfo(cBadge, "尚未查询槽位状态（点「刷新占用状态」或上传后自动刷新）", UiKit.TEXT_MID);
        refreshBadgeBgBtns();
        refreshBadgeSlotBtns();
        renderBadgePreview();
        repositionCard(cBadge, root1, 1);
    }

    private File badgeThumbFile(int slot) {
        return new File(getFilesDir(), "badge_thumb_" + slot + ".jpg");
    }

    @SuppressWarnings("deprecation")
    private void saveBadgeThumb(int slot, Bitmap src) {
        if (slot < 1 || slot > 8 || src == null) return;
        try {
            Bitmap bm = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(src, null, new android.graphics.Rect(0, 0, 96, 96), p);
            FileOutputStream fos = new FileOutputStream(badgeThumbFile(slot));
            try { bm.compress(Bitmap.CompressFormat.JPEG, 88, fos); } finally { try { fos.close(); } catch (Throwable ignored) {} }
            badgeThumbBmps[slot - 1] = bm;
        } catch (Throwable ignored) {}
    }

    private Bitmap loadBadgeThumb(int slot) {
        if (slot < 1 || slot > 8) return null;
        if (badgeThumbBmps[slot - 1] != null) return badgeThumbBmps[slot - 1];
        File f = badgeThumbFile(slot);
        if (!f.isFile() || f.length() <= 0) return null;
        try {
            Bitmap bm = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (bm != null) badgeThumbBmps[slot - 1] = bm;
            return bm;
        } catch (Throwable ignored) { return null; }
    }

    private void clearBadgeThumb(int slot) {
        if (slot < 1 || slot > 8) return;
        badgeThumbBmps[slot - 1] = null;
        try { badgeThumbFile(slot).delete(); } catch (Throwable ignored) {}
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
        if (badgeSlot < 1) badgeSlot = 1;
        if (badgeSlot > 8) badgeSlot = 8;
        for (int i = 0; i < 8; i++) {
            boolean sel = (i + 1 == badgeSlot);
            boolean has = (badgeMask & (1 << i)) != 0;
            TextView lb = badgeSlotLbls[i];
            if (lb != null) {
                lb.setText((i + 1) + (has ? "*" : ""));
                lb.setTextColor(sel ? UiKit.ACCENT : (has ? UiKit.GREEN : UiKit.TEXT_HI));
            }
            ImageView iv = badgeThumbIvs[i];
            if (iv != null) {
                iv.setBackground(UiKit.shapeStroke(sel ? 0xFFFFE08A : UiKit.CREAM_LIGHT,
                        sel ? UiKit.ACCENT : UiKit.BORDER, dp(6), sel ? 3 : 1));
                Bitmap bm = loadBadgeThumb(i + 1);
                iv.setImageBitmap(bm);
            }
        }
        if (badgeSlideBtn != null) badgeSlideBtn.setText(badgeSlideOn ? "轮播：开" : "轮播：关");
        if (badgeUploadBtn != null) badgeUploadBtn.setText("上传到副屏 · 槽位 " + badgeSlot);
    }

    private Bitmap drawBadgeToBitmap() {
        // 副屏槽位原生 BD_W/BD_H = 320x320，直接出 320 图免板端二次缩放并大幅降低解码失败率；pan 仍沿用 240 逻辑坐标（乘 4/3）
        if (badgeCanvasBmp == null || badgeCanvasBmp.getWidth() != 320) {
            badgeCanvasBmp = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888);
            badgeCanvas = new Canvas(badgeCanvasBmp);
        }
        badgeCanvas.drawColor(badgeBgColor);
        if (badgeSrcBitmap != null) {
            int sw = badgeSrcBitmap.getWidth(), sh = badgeSrcBitmap.getHeight();
            float base = Math.min(320f / sw, 320f / sh);
            float sc = base * (badgeZoomPct / 100f);
            float dw = sw * sc, dh = sh * sc;
            float cx = 160f + badgePanX * (320f / 240f), cy = 160f + badgePanY * (320f / 240f);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            badgeCanvas.drawBitmap(badgeSrcBitmap, null, new RectF(cx - dw / 2f, cy - dh / 2f, cx + dw / 2f, cy + dh / 2f), p);
        } else {
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(Color.rgb(150, 162, 180));
            tp.setTextSize(20f);
            tp.setTextAlign(Paint.Align.CENTER);
            badgeCanvas.drawText("点下方「从相册选图」", 160f, 152f, tp);
            badgeCanvas.drawText("320x320 原生尺寸直传副屏", 160f, 182f, tp);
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
        android.graphics.Paint mp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        mp.setColor(Color.WHITE);
        // v3.34 方形预览：圆角矩形遮罩（贴合板子方形屏）
        rc.drawRoundRect(new android.graphics.RectF(2f, 2f, 478f, 478f), 18f, 18f, mp);
        mp.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN));
        rc.drawBitmap(b, null, new android.graphics.Rect(0, 0, 480, 480), mp);
        mp.setXfermode(null);
        badgePreviewIv.setImageBitmap(badgeRoundBmp);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_BADGE_IMG) return;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        loadBadgeImageFromUri(data.getData());
    }

    @SuppressWarnings("deprecation")
    // 和风 Host+Key 一键导入：navbridge://qweather?host=...&key=... 或分享「API Host / API Key」文本
    private void handleQwImportIntent(Intent in) {
        if (in == null) return;
        String host = "", key = "";
        android.net.Uri data = in.getData();
        if (data != null && "navbridge".equalsIgnoreCase(data.getScheme())
                && "qweather".equalsIgnoreCase(data.getHost())) {
            host = data.getQueryParameter("host");
            key = data.getQueryParameter("key");
        } else if (Intent.ACTION_SEND.equals(in.getAction())) {
            String txt = in.getStringExtra(Intent.EXTRA_TEXT);
            if (txt != null && (txt.contains("QW_HOST") || txt.contains("API Host"))) {
                java.util.regex.Matcher mh = java.util.regex.Pattern.compile("(?:QW_HOST|API Host)\\s*[:=]\\s*([A-Za-z0-9._-]+)").matcher(txt);
                java.util.regex.Matcher mk = java.util.regex.Pattern.compile("(?:QW_KEY|API Key)\\s*[:=]\\s*([A-Za-z0-9]+)").matcher(txt);
                if (mh.find()) host = mh.group(1);
                if (mk.find()) key = mk.group(1);
            }
        }
        if (host == null) host = "";
        if (key == null) key = "";
        host = host.trim(); key = key.trim();
        if (host.length() == 0 || key.length() == 0) return;
        sp.edit().putString("qw_host", host).putString("qw_key", key).apply();
        if (qwHostInput != null) qwHostInput.setText(host);
        if (qwKeyInput != null) qwKeyInput.setText(key);
        toast("和风 Host+Key 已一键导入本机，正在拉取官方天气与预警…");
        sendServiceAction(BridgeService.ACTION_REFRESH_WEATHER, null, true);
        WeatherBridge.forceRefresh(MainActivity.this);
    }

    private void handleIncomingShare(Intent in) {
        if (in == null || !Intent.ACTION_SEND.equals(in.getAction())) return;
        String pre = in.getStringExtra(Intent.EXTRA_TEXT);
        if (pre != null && (pre.contains("API Host :") || pre.contains("QW_HOST="))) {
            handleQwImportIntent(in);
            return;
        }
        try {
            Object extra = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (extra instanceof android.net.Uri) {
                android.net.Uri u = (android.net.Uri) extra;
                selectTab(1);
                loadBadgeImageFromUri(u);
                return;
            }
        } catch (Throwable ignored) {}
        String shared = in.getStringExtra(Intent.EXTRA_TEXT);
        if (shared != null && shared.length() > 0) { selectTab(0); applyShare(shared); }
    }

    private void loadBadgeImageFromUri(final Uri uri) {
        if (uri == null) return;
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
                            toast("已载入图片，可拖动调位置后点「上传到副屏」");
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

    private static class RawHttpResp {
        int code = 0;
        String body = "";
        String transportErr = null;
    }

    /** 原生 Socket 手写 HTTP/1.1 POST（固定 Content-Length、无 Expect 头、Connection: close），规避 HttpURLConnection 100-continue 延迟 */
    private RawHttpResp postJpegRawSocket(String hostPort, String pathQuery, byte[] jpg) {
        RawHttpResp out = new RawHttpResp();
        java.net.Socket sock = new java.net.Socket();
        try {
            String hp = hostPort.replace("http://", "").replace("https://", "");
            String host = hp;
            int port = 8080;
            int colon = hp.lastIndexOf(':');
            if (colon > 0 && colon < hp.length() - 1) {
                try { port = Integer.parseInt(hp.substring(colon + 1).trim()); host = hp.substring(0, colon); } catch (Throwable ignored) {}
            }
            int slash = host.indexOf('/');
            if (slash > 0) host = host.substring(0, slash);
            sock.setTcpNoDelay(true);
            sock.connect(new java.net.InetSocketAddress(host, port), 6000);
            sock.setSoTimeout(20000);
            OutputStream os = sock.getOutputStream();
            String hdr = "POST " + pathQuery + " HTTP/1.1\r\n"
                    + "Host: " + host + ":" + port + "\r\n"
                    + "Content-Type: image/jpeg\r\n"
                    + "Content-Length: " + jpg.length + "\r\n"
                    + "Connection: close\r\n\r\n";
            os.write(hdr.getBytes(StandardCharsets.ISO_8859_1));
            os.write(jpg);
            os.flush();

            InputStream is = sock.getInputStream();
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            int headerEnd = -1;
            int contentLen = -1;
            long deadline = System.currentTimeMillis() + 20000L;
            while (System.currentTimeMillis() < deadline) {
                int r = is.read(buf);
                if (r < 0) break;
                all.write(buf, 0, r);
                byte[] cur = all.toByteArray();
                if (headerEnd < 0) {
                    for (int i = 0; i + 3 < cur.length; i++) {
                        if (cur[i] == '\r' && cur[i + 1] == '\n' && cur[i + 2] == '\r' && cur[i + 3] == '\n') { headerEnd = i + 4; break; }
                    }
                    if (headerEnd >= 0) {
                        String hs = new String(cur, 0, headerEnd, StandardCharsets.ISO_8859_1);
                        for (String ln : hs.split("\r\n")) {
                            String low = ln.toLowerCase(java.util.Locale.US);
                            if (low.startsWith("content-length:")) {
                                try { contentLen = Integer.parseInt(ln.substring(15).trim()); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
                if (headerEnd >= 0 && contentLen >= 0 && cur.length - headerEnd >= contentLen) break;
            }
            byte[] respBytes = all.toByteArray();
            String raw = new String(respBytes, StandardCharsets.ISO_8859_1);
            int firstSp = raw.indexOf(' ');
            if (firstSp > 0 && firstSp + 4 <= raw.length()) {
                try { out.code = Integer.parseInt(raw.substring(firstSp + 1, firstSp + 4).trim()); } catch (Throwable ignored) {}
            }
            int hdrIdx = raw.indexOf("\r\n\r\n");
            if (hdrIdx >= 0) out.body = new String(respBytes, hdrIdx + 4, respBytes.length - (hdrIdx + 4), StandardCharsets.UTF_8).trim();
            if (out.code == 0 && out.body.length() == 0) out.transportErr = "empty_reply";
        } catch (Exception e) {
            out.transportErr = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            try { sock.close(); } catch (Throwable ignored) {}
        }
        return out;
    }

    private void uploadBadgeToBoard() {
        if (badgeUploading) { toast("上一张图片还在上传中，请稍候"); return; }
        if (badgeSrcBitmap == null) { toast("请先点「从相册选图」选择一张图片（或在相册里直接分享图片到探路先锋）"); return; }
        final int slot = badgeSlot;
        badgeUploading = true;
        badgeUploadBtn.setText("正在上传到槽位 " + slot + "…");
        setTextIfDiff(badgeInfo, "正在准备 320x320 最高质量 JPEG 并通过 Wi-Fi 上传到槽位 " + slot + " …");
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap flat = drawBadgeToBitmap();
                java.util.List<byte[]> tiers = new java.util.ArrayList<byte[]>();
                int[] quals = {98, 92, 84};
                for (int q : quals) {
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    flat.compress(Bitmap.CompressFormat.JPEG, q, bos);
                    byte[] arr = bos.toByteArray();
                    if (tiers.isEmpty() || arr.length < tiers.get(tiers.size() - 1).length - 512) tiers.add(arr);
                }
                int startIdx = tiers.size() - 1;
                for (int i = 0; i < tiers.size(); i++) {
                    // 副屏 /api/badge 上限 260000B，留 20KB 余量，优先最高质量 98 不降档
                    if (tiers.get(i).length <= 240000) { startIdx = i; break; }
                }
                String lastErr = "unknown";
                String lastDetail = "";
                boolean okDone = false;
                JSONObject lastJo = null;
                int attemptUsed = 0;

                for (int ti = startIdx; ti < tiers.size(); ti++) {
                    final byte[] jpg = tiers.get(ti);
                    attemptUsed++;
                    final int attShow = attemptUsed;
                    final int kb = jpg.length / 1024;
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            setTextIfDiff(badgeInfo, "第 " + attShow + " 次尝试上传（320x320，" + kb + "KB）到槽位 " + slot + " …");
                        }
                    });
                    RawHttpResp rr = postJpegRawSocket(boardHost(), "/api/badge?slot=" + slot + "&open=1", jpg);
                    if (rr.transportErr != null) {
                        lastErr = "network"; lastDetail = rr.transportErr;
                        break;
                    }
                    try {
                        lastJo = new JSONObject(rr.body);
                        if (lastJo.optBoolean("ok", false)) { okDone = true; break; }
                        String err = lastJo.optString("err", "unknown");
                        lastErr = err;
                        // decode_failed / bad_jpeg 时自动换更低一档压缩重试；busy/no_mem 也换更小图重试一次
                        if ("decode_failed".equals(err) || "bad_jpeg".equals(err) || "busy".equals(err) || "no_mem".equals(err)) continue;
                        break;
                    } catch (Exception pe) {
                        lastErr = "bad_resp"; lastDetail = "HTTP " + rr.code + " " + rr.body;
                        break;
                    }
                }

                final boolean okFinal = okDone;
                final JSONObject joFinal = lastJo;
                final String errFinal = lastErr;
                final String detFinal = lastDetail;
                final int kbFinal = tiers.get(Math.min(tiers.size() - 1, startIdx + attemptUsed - 1)).length / 1024;
                final int attFinal = attemptUsed;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        badgeUploading = false;
                        refreshBadgeSlotBtns();
                        if (okFinal && joFinal != null) {
                            badgeMask = joFinal.optInt("mask", badgeMask);
                            badgeSd = joFinal.optInt("sd", 0) == 1;
                            saveBadgeThumb(slot, badgeCanvasBmp != null ? badgeCanvasBmp : badgeSrcBitmap);
                            refreshBadgeSlotBtns();
                            String msg = "槽位 " + slot + " 上传成功（320×320 高清，" + kbFinal + "KB，尝试 " + attFinal + " 次）！副屏已切到电子徽章页。" +
                                    (badgeSd ? "已同步保存到 TF 卡（断电不丢）。" : "当前未插 TF 卡：图片仅存在内存中，副屏断电/重启会清空；插 TF 卡可持久保存。");
                            setTextIfDiff(badgeInfo, msg + "\n已占用槽位掩码：" + occupiedText(badgeMask));
                            toast("徽章上传成功 → 槽位 " + slot);
                        } else {
                            String human;
                            if ("decode_failed".equals(errFinal)) human = "副屏解码超时或内存不足（已自动降档重试仍失败）";
                            else if ("busy".equals(errFinal)) human = "副屏图片任务正忙，请 3 秒后再点上传";
                            else if ("no_mem".equals(errFinal)) human = "副屏可用内存不足，请重启副屏后重试";
                            else if ("network".equals(errFinal)) human = "网络/超时异常（" + detFinal + "）：请确认手机与副屏同一 Wi-Fi 且 IP 框地址正确";
                            else if ("bad_jpeg".equals(errFinal)) human = "副屏判定 JPEG 格式不符";
                            else human = "上传被副屏拒绝：" + errFinal + (detFinal.length() > 0 ? "（" + detFinal + "）" : "");
                            setTextIfDiff(badgeInfo, "上传失败：" + human + "\n排查：1) 手机与副屏同一 Wi-Fi；2) IP 框为副屏地址；3) 换槽位 1 试试。");
                            toast("上传失败：" + human);
                        }
                    }
                });
            }
        }, "badge-upload").start();
    }

    private static String occupiedText(int mask) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) {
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
        // v3.32 修收音机/远程按钮「连不上副屏 WiFi」：优先用 BridgeService 自动发现/正在连的真实板子 IP，
        // 不再死读 onCreate 时初始化后就过期的 ipInput 旧文本；同步刷新显示与持久化值。
        String raw = BridgeService.liveBoardIp(this);
        if (raw == null || raw.trim().length() == 0) raw = ipInput != null ? ipInput.getText().toString().trim() : "";
        raw = raw.replace("http://", "").replace("https://", "").trim();
        int slash = raw.indexOf('/');
        if (slash >= 0) raw = raw.substring(0, slash);
        final String hostOnly = raw;
        if (ipInput != null) {
            try {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!ipInput.hasFocus()) {
                            String cur = ipInput.getText().toString().trim();
                            if (!cur.equals(hostOnly) && !cur.equals(hostOnly + ":8080")) ipInput.setText(hostOnly);
                        }
                    }
                });
            } catch (Throwable ignored) {}
        }
        return hostOnly.contains(":") ? hostOnly : (hostOnly + ":8080");
    }

    /** v3.34 收音机指令：优先蓝牙直达副屏（不要求同一 WiFi），同时保留 HTTP 查询状态。 */
    private void sendRadioAction(final String path, final String okMsg) {
        int code = -1, arg = 0;
        try {
            if (path != null && path.startsWith("/radio?cmd=")) {
                String c = path.substring("/radio?cmd=".length());
                String q = "";
                int amp = c.indexOf('&');
                if (amp >= 0) { q = c.substring(amp + 1); c = c.substring(0, amp); }
                if ("open".equals(c)) code = 1;
                else if ("play".equals(c)) code = 2;
                else if ("pause".equals(c)) code = 3;
                else if ("close".equals(c)) code = 4;
                else if ("next".equals(c)) code = 5;
                else if ("prev".equals(c)) code = 6;
                else if ("toggle".equals(c)) code = 7;
                else if ("menu".equals(c)) {
                    code = 8;
                    int ci = q.indexOf("cat=");
                    if (ci >= 0) arg = Integer.parseInt(q.substring(ci + 4).replaceAll("[^0-9].*$", ""));
                } else if ("idx".equals(c)) {
                    code = 9;
                    int ii = q.indexOf("i=");
                    if (ii < 0) ii = q.indexOf("idx=");
                    if (ii >= 0) arg = Integer.parseInt(q.substring(ii).replaceAll("^[a-z]+=", "").replaceAll("[^0-9].*$", ""));
                } else if ("volup".equals(c)) code = 10;
                else if ("voldown".equals(c)) code = 11;
            }
        } catch (Throwable ignored) {}
        boolean bleSent = false;
        if (code > 0) {
            bleSent = BridgeService.sendRadioCmdStatic(this, code, arg);
            if (bleSent) BridgeService.ensureServiceAwake(this);
        }
        doBoardGet(path, okMsg, bleSent);
    }

    private void doBoardGet(final String path, final String okMsg) { doBoardGet(path, okMsg, false); }

    private void doBoardGet(final String path, final String okMsg, final boolean bleSent) {
        new Thread(new Runnable() {
            @Override public void run() {
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("http://" + boardHost() + path).openConnection(Proxy.NO_PROXY);
                    c.setConnectTimeout(4500);
                    c.setReadTimeout(6000);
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
                                if (bleSent) {
                                    setTextIfDiff(radioPodStatusText, okMsg + "（已通过蓝牙发送）");
                                    toast(okMsg + "（蓝牙）");
                                    return;
                                }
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
                            if (bleSent) {
                                setTextIfDiff(radioPodStatusText, okMsg + "（已通过蓝牙发送，无需同一 WiFi）");
                                toast(okMsg + "（蓝牙）");
                                return;
                            }
                            setTextIfDiff(radioPodStatusText, "连不上副屏 WiFi：" + e.getMessage() + "（收音机远程控制需同一局域网 Wi-Fi 或蓝牙已连接）");
                            toast("连不上副屏 WiFi（确认同一 Wi-Fi 或蓝牙已连接）：" + e.getMessage());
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
    }

    private void refreshRideList() {
        if (rideStatusText != null) setTextIfDiff(rideStatusText, RideRecorder.status());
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
        NavStore.appInForeground = false;
        // v3.37 省电：退后台立刻降档（停 GPS、BLE 低占空比、板端心跳 4 秒、AI 改事件驱动）
        try { BridgeService.refreshPowerModeStatic(); } catch (Throwable ignored) {}
        try { if (sdkMapView != null) sdkMapView.onPause(); } catch (Throwable ignored) {}
        uiHandler.removeCallbacks(ticker);
        super.onPause();
    }
}
