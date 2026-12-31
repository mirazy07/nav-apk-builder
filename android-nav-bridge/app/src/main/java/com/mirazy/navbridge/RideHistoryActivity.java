package com.mirazy.navbridge;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 移植自 MotoNav 开源项目 RideHistoryActivity.kt（骑行轨迹 → 出行轨迹 / 行程记录）。
 * 功能：自动记录开关、实时状态、历史行程列表、点击查看轨迹示意（无底图）、导出 GPX、删除。
 * 视觉沿用本 APP 马里奥奶油砖块卡风格（UiKit）。
 */
public class RideHistoryActivity extends Activity {
    private static final int REQ_EXPORT_GPX = 9101;
    private LinearLayout items;
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private String exportId = null;
    private int generation = 0;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (status != null) status.setText(RideRecorder.status());
            handler.postDelayed(this, 1000);
        }
    };

    private int dp(int v) { return UiKit.dp(this, v); }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RideRecorder.init(this);
        if (savedInstanceState != null) exportId = savedInstanceState.getString("export_id");
        try { getWindow().setStatusBarColor(0xFFB51E1A); } catch (Throwable ignored) {}

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(12), dp(10), dp(12), dp(28));

        Button back = UiKit.button(this, "‹ 返回探路先锋", UiKit.GLASS, 14);
        back.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        back.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { finish(); } });
        content.addView(back);

        // v3.36 标题改为深棕字（原白字在蓝天背景上重合看不清）
        TextView title = new TextView(this);
        title.setText("出行轨迹 · 行程记录");
        title.setTextSize(21);
        title.setTypeface(UiKit.font(true));
        title.setTextColor(UiKit.TEXT_HI);
        title.setPadding(dp(4), dp(10), 0, dp(4));
        content.addView(title);
        LinearLayout cTop = UiKit.card(this, content, "自动记录与状态", 0);
        final Button toggle = UiKit.button(this, RideRecorder.isEnabled() ? "自动记录真实导航与巡航：开" : "自动记录真实导航与巡航：关",
                RideRecorder.isEnabled() ? UiKit.GREEN : UiKit.GLASS, 14);
        toggle.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        cTop.addView(toggle);
        status = new TextView(this);
        status.setTextSize(13.5f);
        status.setTypeface(UiKit.font(true));
        status.setTextColor(UiKit.GREEN);
        status.setPadding(0, dp(8), 0, dp(2));
        status.setText(RideRecorder.status());
        cTop.addView(status);
        cTop.addView(UiKit.hint(this, "轨迹保存在本机，不主动上传；模拟导航不记录，卸载会清除记录，重要轨迹请导出 GPX 保存。"));
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !RideRecorder.isEnabled();
                RideRecorder.setEnabled(RideHistoryActivity.this, on);
                toggle.setText(on ? "自动记录真实导航与巡航：开" : "自动记录真实导航与巡航：关");
                UiKit.styleButton(toggle, null, on ? UiKit.GREEN : UiKit.GLASS, RideHistoryActivity.this);
                status.setText(RideRecorder.status());
            }
        });
        Button bRefresh = UiKit.button(this, "刷新记录", UiKit.ACCENT, 14);
        bRefresh.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        cTop.addView(bRefresh);
        bRefresh.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { load(); } });

        LinearLayout cList = UiKit.card(this, content, "行程记录（点击查看轨迹 / 导出 GPX / 删除）", 1);
        items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        cList.addView(items);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(UiKit.SKY);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        setContentView(scroll);
        load();
    }

    @Override protected void onResume() { super.onResume(); handler.post(refresh); load(); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onDestroy() { generation++; handler.removeCallbacksAndMessages(null); super.onDestroy(); }
    @Override protected void onSaveInstanceState(Bundle outState) {
        outState.putString("export_id", exportId);
        super.onSaveInstanceState(outState);
    }

    private void load() {
        final int token = ++generation;
        RideRecorder.history(new RideRecorder.HistoryCallback() {
            @Override public void onDone(List<RideRecorder.RideSummary> all, String error) {
                if (isFinishing() || token != generation) return;
                items.removeAllViews();
                if (error != null) {
                    items.addView(UiKit.hint(RideHistoryActivity.this, "读取失败：" + error));
                    return;
                }
                if (all.isEmpty()) {
                    items.addView(UiKit.hint(RideHistoryActivity.this, "还没有轨迹。开始真实导航或巡航，收到有效定位后会自动记录。"));
                    return;
                }
                TextView cnt = new TextView(RideHistoryActivity.this);
                cnt.setText("共 " + all.size() + " 条记录" + (all.size() > 100 ? "，显示最近 100 条" : ""));
                cnt.setTextSize(12.5f);
                cnt.setTextColor(UiKit.TEXT_HI);
                cnt.setPadding(0, dp(4), 0, dp(2));
                items.addView(cnt);
                for (int i = 0; i < all.size() && i < 100; i++) {
                    final RideRecorder.RideSummary s = all.get(i);
                    LinearLayout box = new LinearLayout(RideHistoryActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(12), dp(10), dp(12), dp(10));
                    box.setBackground(UiKit.shapeStroke(UiKit.CREAM_LIGHT, UiKit.BORDER, dp(8), 2));
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.topMargin = dp(8);
                    box.setLayoutParams(blp);
                    box.setClickable(true);

                    TextView t = new TextView(RideHistoryActivity.this);
                    t.setText(s.title);
                    t.setTextSize(15);
                    t.setTypeface(UiKit.font(true));
                    t.setTextColor(UiKit.TEXT_HI);
                    t.setMaxLines(2);
                    box.addView(t);

                    String date = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new Date(s.start));
                    TextView sub = new TextView(RideHistoryActivity.this);
                    sub.setText(date + " · " + modeText(s.mode) + (s.active ? " · 记录中" : (s.interrupted ? " · 中断后已恢复" : "")));
                    sub.setTextSize(12);
                    sub.setTextColor(UiKit.TEXT_MID);
                    sub.setPadding(0, dp(3), 0, 0);
                    box.addView(sub);

                    TextView dist = new TextView(RideHistoryActivity.this);
                    dist.setText(RideRecorder.distanceText(s.meters) + " · " + RideRecorder.durationText(s.end - s.start));
                    dist.setTextSize(14.5f);
                    dist.setTypeface(UiKit.font(true));
                    dist.setTextColor(UiKit.GREEN);
                    dist.setPadding(0, dp(4), 0, 0);
                    box.addView(dist);

                    TextView meta = new TextView(RideHistoryActivity.this);
                    meta.setText("最高 " + ((int) s.maxKmh) + " km/h · " + s.points + " 个点 · 点此查看");
                    meta.setTextSize(12);
                    meta.setTextColor(UiKit.TEXT_QUIET);
                    meta.setPadding(0, dp(3), 0, 0);
                    box.addView(meta);

                    box.setOnClickListener(new View.OnClickListener() {
                        @Override public void onClick(View v) { detail(s); }
                    });
                    items.addView(box);
                }
            }
        });
    }

    private static String modeText(String m) {
        if ("bike".equals(m)) return "骑行";
        if ("walk".equals(m)) return "步行";
        return "驾车";
    }

    private void detail(final RideRecorder.RideSummary s) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), 0, dp(12), 0);
        TextView tip = new TextView(this);
        tip.setText("轨迹示意（无底图）\n粉色为轨迹，绿色为起点，橙色为终点。定位中断处不连线。");
        tip.setTextSize(12);
        tip.setTextColor(UiKit.TEXT_MID);
        tip.setPadding(0, dp(8), 0, dp(8));
        box.addView(tip);
        final RidePreviewView preview = new RidePreviewView(this);
        box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(s.title)
                .setView(box)
                .setPositiveButton("导出 GPX", null)
                .setNegativeButton("关闭", null)
                .setNeutralButton("删除", null)
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                exportId = s.id;
                try {
                    String date = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(s.start));
                    Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    it.addCategory(Intent.CATEGORY_OPENABLE);
                    it.setType("application/gpx+xml");
                    it.putExtra(Intent.EXTRA_TITLE, "探路先锋-" + date + ".gpx");
                    startActivityForResult(it, REQ_EXPORT_GPX);
                } catch (Throwable t) {
                    toast("无法打开文件保存框：" + t.getMessage());
                }
            }
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                new AlertDialog.Builder(RideHistoryActivity.this)
                        .setTitle("删除这条轨迹？")
                        .setMessage("删除后无法恢复。")
                        .setPositiveButton("删除", new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int which) {
                                RideRecorder.delete(s.id, new RideRecorder.ErrorCallback() {
                                    @Override public void onDone(String err) {
                                        if (isFinishing()) return;
                                        if (err != null) toast(err);
                                        dialog.dismiss();
                                        load();
                                    }
                                });
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        RideRecorder.preview(s.id, new RideRecorder.PreviewCallback() {
            @Override public void onDone(List<RideRecorder.RidePoint> points, String error) {
                if (isFinishing() || !dialog.isShowing()) return;
                preview.points = points;
                preview.invalidate();
                if (error != null) toast("轨迹读取失败：" + error);
            }
        });
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_EXPORT_GPX) return;
        final String id = exportId;
        exportId = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null || id == null) return;
        final Uri uri = data.getData();
        toast("正在导出 GPX…");
        RideRecorder.export(id, uri, new RideRecorder.ErrorCallback() {
            @Override public void onDone(String error) {
                if (!isFinishing()) toast(error == null ? "GPX 已导出" : "导出失败：" + error);
            }
        });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    /** 轨迹示意画布：粉线轨迹、绿起点、橙终点，定位中断处断开。 */
    static class RidePreviewView extends View {
        List<RideRecorder.RidePoint> points = java.util.Collections.emptyList();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RidePreviewView(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(Color.rgb(14, 10, 20));
            float d = getResources().getDisplayMetrics().density;
            if (points == null || points.isEmpty()) {
                paint.setColor(Color.LTGRAY);
                paint.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
                canvas.drawText("等待轨迹数据…", 20 * d, getHeight() / 2f, paint);
                return;
            }
            double lat0 = 0, lng0 = 0;
            double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE, minLng = Double.MAX_VALUE, maxLng = -Double.MAX_VALUE;
            for (RideRecorder.RidePoint p : points) {
                lat0 += p.lat; lng0 += p.lng;
                if (p.lat < minLat) minLat = p.lat; if (p.lat > maxLat) maxLat = p.lat;
                if (p.lng < minLng) minLng = p.lng; if (p.lng > maxLng) maxLng = p.lng;
            }
            lat0 /= points.size(); lng0 /= points.size();
            double scaleX = Math.max(0.01, Math.cos(Math.toRadians(lat0)));
            double minX = minLng * scaleX, maxX = maxLng * scaleX;
            double pad = 24 * d;
            double w = Math.max(1.0, maxX - minX), h = Math.max(1.0, maxLat - minLat);
            double scale = Math.max(0.0, Math.min((getWidth() - 2 * pad) / w, (getHeight() - 2 * pad) / h));
            Path path = new Path();
            boolean first = true;
            for (RideRecorder.RidePoint p : points) {
                float x = (float) (getWidth() / 2.0 + (p.lng * scaleX - (minX + maxX) / 2) * scale);
                float y = (float) (getHeight() / 2.0 - (p.lat - (minLat + maxLat) / 2) * scale);
                if (first || p.segment) path.moveTo(x, y); else path.lineTo(x, y);
                first = false;
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3 * d);
            paint.setColor(Color.rgb(255, 79, 180));
            canvas.drawPath(path, paint);
            paint.setStyle(Paint.Style.FILL);
            RideRecorder.RidePoint p0 = points.get(0), p1 = points.get(points.size() - 1);
            float x0 = (float) (getWidth() / 2.0 + (p0.lng * scaleX - (minX + maxX) / 2) * scale);
            float y0 = (float) (getHeight() / 2.0 - (p0.lat - (minLat + maxLat) / 2) * scale);
            float x1 = (float) (getWidth() / 2.0 + (p1.lng * scaleX - (minX + maxX) / 2) * scale);
            float y1 = (float) (getHeight() / 2.0 - (p1.lat - (minLat + maxLat) / 2) * scale);
            paint.setColor(Color.rgb(61, 220, 132));
            canvas.drawCircle(x0, y0, 6 * d, paint);
            paint.setColor(Color.rgb(255, 181, 71));
            canvas.drawCircle(x1, y1, 4 * d, paint);
        }
    }
}
