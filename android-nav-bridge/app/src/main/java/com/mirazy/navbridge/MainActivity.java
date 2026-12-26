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
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private ScrollView sv0, sv1, sv2;
    private View[] tabPills = new View[3];
    private TextView[] tabLabels = new TextView[3];
    private SettingWidgets.TabIconView[] tabIcons = new SettingWidgets.TabIconView[3];
    private int currentTab = 0;
    private View[] themeCards = new View[8];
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
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            refreshStatus();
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
        UiKit.MarioHeaderView headerArt = new UiKit.MarioHeaderView(this);
        headerBox.addView(headerArt, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.rightMargin = dp(140);
        headerBox.addView(header, hlp);

        TextView badgeM = new TextView(this);
        badgeM.setText("★ 超级马里奥 ★");
        badgeM.setTextSize(12);
        badgeM.setTypeface(UiKit.font(true));
        badgeM.setTextColor(UiKit.COIN_GOLD);
        header.addView(badgeM);

        TextView title = new TextView(this);
        title.setText("副屏导航舱");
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
        btnCar = mkBtn("🚗 驾车导航", UiKit.GLASS, 14);
        btnWalk = mkBtn("步行", UiKit.GLASS, 13);
        btnBike = mkBtn("骑行", UiKit.GLASS, 13);
        btnMotor = mkBtn("摩托", UiKit.GLASS, 13);
        mRow.addView(btnCar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3));
        mRow.addView(btnWalk, weightLp());
        c3.addView(mRow);
        c3.addView(UiKit.hint(this, "默认按驾车路线规划（支持高速、高架与机动车道），不会自动套用骑行或摩托路线。"));
        btnBike.setVisibility(View.GONE);
        btnMotor.setVisibility(View.GONE);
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
        pageHeaderWithDev(root, "副屏设置", "亮度 · 8 套主题色块 · 地图图层 · 走过路线 · 音乐遥控（只借鉴交互，保留曜石黑微光风格）");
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

    private void setMode(String m) {
        shareRoute = null;
        mode = m;
        sp.edit().putString("mode", m).apply();
        refreshModeButtons();
    }

    private void refreshModeButtons() {
        recolorButton(btnBike, "骑行", "bike".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        recolorButton(btnCar, "🚗 驾车导航", "car".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        recolorButton(btnWalk, "步行", "walk".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
        if (btnMotor != null) recolorButton(btnMotor, "摩托·网页", "motor".equals(mode) ? Color.rgb(26, 127, 75) : Color.rgb(90, 100, 115));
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
            toast("通知使用权已开启！请确保手机音乐App正在播放歌曲。");
            return;
        }
        try {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            toast("请在列表中找到「副屏导航」并打开开关（如弹确认框请点允许）");
        } catch (Throwable t) {
            try {
                Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + getPackageName()));
                startActivity(it);
                toast("请在应用详情里找到「通知使用权/特殊权限」并开启");
            } catch (Throwable t2) {
                toast("请手动到 系统设置→应用→特殊应用权限→通知使用权 中勾选「副屏导航」");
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
            toast("请勾选「副屏导航」的通知使用权（高德通知同步和音乐封面/切歌都需要）");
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
        sb.append("【通知使用权】").append(hasNotif ? "已开启" : "未开启（不开读不到音乐歌名封面！点上方「开启音乐读取权限」胶囊开启）").append('\n');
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
            toast("第一步：请在列表里勾选「马里奥副屏导航与高德同步」的通知使用权");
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

    private static String fmtDur(long ms) {
        long s = ms / 1000L;
        return String.format(java.util.Locale.US, "%02d:%02d", s / 60, s % 60);
    }

    // 与固件 kMapPresets 完全一致的 8 套主题参数
    private static final String[] THEME_NAMES = {"极简夜", "罪恶都市", "VICE日", "GTA暗夜", "霓虹夜", "极简日", "蓝图", "雷达夜"};
    private static final int[][] THEME_COLORS = {
        {0xFF101418, 0xFF181C29, 0xFF182431, 0xFF0865FF, 0xFF39455A},
        {0xFF211839, 0xFF104139, 0xFF08455A, 0xFFF749C6, 0xFF634D8C},
        {0xFFE7DBCE, 0xFF73C36B, 0xFF4AC7DE, 0xFFF749C6, 0xFF313039},
        {0xFF101818, 0xFF102C18, 0xFF102039, 0xFFAD65FF, 0xFF5A5D6B},
        {0xFF000408, 0xFF002018, 0xFF180839, 0xFFFF00AD, 0xFF0096B5},
        {0xFFF7FBFF, 0xFFE7EFF7, 0xFFDEE7F7, 0xFF0865FF, 0xFFC6CFDE},
        {0xFF001839, 0xFF10305A, 0xFF184984, 0xFFFFD339, 0xFFADC7EF},
        {0xFF001808, 0xFF003018, 0xFF001021, 0xFF52FF84, 0xFF086931}
    };

    private class ThemeSwatchView extends View {
        private final int themeIdx;
        private final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        ThemeSwatchView(android.content.Context ctx, int idx) { super(ctx); themeIdx = idx; }
        @Override protected void onDraw(android.graphics.Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            int[] cc = THEME_COLORS[themeIdx];
            paint.setStyle(android.graphics.Paint.Style.FILL);
            paint.setColor(cc[0]); c.drawRect(0, 0, w, h, paint);
            // 公园绿地多边形 + 水系河道 + 道路 + 发光主路线
            paint.setColor(cc[1]);
            c.drawCircle(w * 0.22f, h * 0.28f, w * 0.2f, paint);
            c.drawCircle(w * 0.84f, h * 0.72f, w * 0.24f, paint);
            paint.setColor(cc[4]);
            paint.setStrokeWidth(h * 0.07f);
            c.drawLine(0, h * 0.78f, w, h * 0.22f, paint);
            paint.setColor(cc[2]);
            paint.setStrokeWidth(h * 0.13f);
            c.drawLine(w * 0.6f, 0, w * 0.35f, h, paint);
            // 主路线折线
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(w * 0.12f, h * 0.9f);
            path.lineTo(w * 0.42f, h * 0.62f);
            path.lineTo(w * 0.58f, h * 0.28f);
            path.lineTo(w * 0.88f, h * 0.12f);
            paint.setColor(cc[3]);
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeWidth(h * 0.09f);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            c.drawPath(path, paint);
            paint.setStyle(android.graphics.Paint.Style.FILL);
            c.drawCircle(w * 0.42f, h * 0.62f, h * 0.085f, paint);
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
        SettingWidgets.subhead(cCfg, "地图主题（与副屏 kMapPresets 一一对应，点色块立即切换）");
        int selTh = sp.getInt("cfg_theme", -1);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        for (int r = 0; r < 4; r++) {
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

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(ticker);
        super.onPause();
    }
}
