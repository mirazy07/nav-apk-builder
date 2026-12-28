package com.mirazy.navbridge;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 超级马里奥主题视觉体系（纯原生 Android API，无外部依赖）：
 * 蓝天背景 + 奶油砖块卡（深棕描边 + 像素硬阴影）+ 问号砖 / 金币 / 绿水管按钮。
 * 保留原 UiKit 全部静态方法签名，MainActivity 与 SettingWidgets 直接沿用。
 */
public final class UiKit {
    // 马里奥调色板
    public static final int SKY = 0xFF5C94FC;
    public static final int BRICK_RED = 0xFFE52521;
    public static final int BRICK_DARK = 0xFFA8120E;
    public static final int PIPE_GREEN = 0xFF27AE27;
    public static final int PIPE_DARK = 0xFF0F4D14;
    public static final int COIN_GOLD = 0xFFFFD23F;
    public static final int COIN_DARK = 0xFF9C6500;
    public static final int BRICK_BROWN = 0xFFC84C0C;
    public static final int INK_BORDER = 0xFF4A2812;
    public static final int CREAM = 0xFFFFF6DE;
    public static final int CREAM_LIGHT = 0xFFFFFDF4;

    // 兼容旧字段名（含义映射到马里奥主题）
    public static final int BG = SKY;
    public static final int CARD = 0xFFFFF6DE;
    public static final int CARD_SOLID = 0xFFFFF6DE;
    public static final int BORDER = 0xFF7A4B26;
    public static final int ICE = 0xFFD21F1A;
    public static final int ACCENT = 0xFFE52521;
    public static final int ACCENT_DARK = 0xFFB51E1A;
    public static final int GREEN = 0xFF1E8E22;
    public static final int GREEN_DARK = 0xFF27AE27;
    public static final int RED = 0xFFE52521;
    public static final int RED_DARK = 0xFFB51E1A;
    public static final int GLASS = 0xFFFFFDF4;
    public static final int GLASS_PRESSED = 0xFFFFD23F;
    public static final int TEXT_HI = 0xFF2F1B0C;
    public static final int TEXT_MID = 0xFF5A3E25;
    public static final int TEXT_QUIET = 0xFF7A5B3E;

    public static final int TONE_ACCENT = 1;
    public static final int TONE_GLASS = 2;
    public static final int TONE_GREEN = 3;
    public static final int TONE_RED = 4;

    private UiKit() {}

    public static int dp(Context ctx, int v) {
        return (int) (v * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static Typeface font(boolean bold) {
        return Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    /** 把旧版颜色映射到马里奥四套按钮语义 */
    public static int toneOf(int legacyColor) {
        int r = (legacyColor >> 16) & 0xff, g = (legacyColor >> 8) & 0xff, b = legacyColor & 0xff;
        if (r > 140 && g < 110 && b < 110) return TONE_RED;
        if (g > 100 && g > r + 30 && b < 160) return TONE_GREEN;
        if (b > 120 && b > r + 40) return TONE_ACCENT;
        return TONE_GLASS;
    }

    public static GradientDrawable shape(int bg, int border, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(2, border);
        return gd;
    }

    public static GradientDrawable shapeStroke(int bg, int border, int radiusPx, int strokePx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(Math.max(1, strokePx), border);
        return gd;
    }

    /** 像素硬阴影方块：右上错位一层深色块，还原马里奥砖块的立体感 */
    public static LayerDrawable blockBg(int bg, int border, int radiusPx, int offsetPx, int shadowColor) {
        GradientDrawable sh = new GradientDrawable();
        sh.setColor(shadowColor);
        sh.setCornerRadius(radiusPx);
        GradientDrawable fg = shape(bg, border, radiusPx);
        LayerDrawable ld = new LayerDrawable(new Drawable[]{sh, fg});
        ld.setLayerInset(0, 0, 0, offsetPx, offsetPx);
        ld.setLayerInset(1, 0, 0, offsetPx, offsetPx);
        return ld;
    }

    private static Drawable buttonBg(int tone, Context ctx) {
        int bg, border, pbg, pborder;
        switch (tone) {
            case TONE_ACCENT: bg = BRICK_RED; border = 0xFF4A1408; pbg = 0xFFFF5148; pborder = 0xFF4A1408; break;
            case TONE_GREEN:  bg = PIPE_GREEN; border = PIPE_DARK; pbg = 0xFF43D143; pborder = PIPE_DARK; break;
            case TONE_RED:    bg = 0xFFC62828; border = 0xFF4A0E0E; pbg = 0xFFE53935; pborder = 0xFF4A0E0E; break;
            default:          bg = CREAM_LIGHT; border = BORDER; pbg = COIN_GOLD; pborder = COIN_DARK; break;
        }
        int off = dp(ctx, 3), rad = dp(ctx, 8);
        int shCol = (tone == TONE_GLASS) ? 0x887A4B26 : 0xAA2A1206;
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, blockBg(pbg, pborder, rad, off, shCol));
        sld.addState(new int[]{}, blockBg(bg, border, rad, off, shCol));
        return sld;
    }

    /** 马里奥方块按钮：按下时下移嵌入像素砖块 */
    public static Button button(Context ctx, String text, int tone, int sizeSp) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextSize(sizeSp);
        b.setTypeface(font(true));
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setSingleLine(true);
        b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 8), 0, dp(ctx, 8), dp(ctx, 3));
        styleButton(b, null, tone, ctx);
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent ev) {
                int a = ev.getAction();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.animate().translationY(dp(v.getContext(), 3)).scaleX(0.99f).setDuration(60).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.animate().translationY(0).scaleX(1f).setDuration(90).start();
                }
                return false;
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 44));
        lp.topMargin = dp(ctx, 8);
        b.setLayoutParams(lp);
        return b;
    }

    public static void styleButton(Button b, String text, int tone, Context ctx) {
        if (text != null) b.setText(text);
        b.setBackground(buttonBg(tone, ctx));
        b.setTextColor(tone == TONE_GLASS ? TEXT_HI : Color.WHITE);
        b.setTypeface(font(true));
    }

    /** 马里奥奶油砖块卡片：深棕描边 + 硬阴影，卡头带黄色问号砖小徽章 */
    public static LinearLayout card(Context ctx, LinearLayout parent, String title, int order) {
        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(blockBg(CREAM, BORDER, dp(ctx, 10), dp(ctx, 4), 0x664A2812));
        int p = dp(ctx, 12);
        outer.setPadding(p, p, p + dp(ctx, 2), p + dp(ctx, 2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 10);
        lp.leftMargin = dp(ctx, 2);
        lp.rightMargin = dp(ctx, 4);
        outer.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        CoinBadgeView q = new CoinBadgeView(ctx);
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(ctx, 26), dp(ctx, 24));
        head.addView(q, qlp);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(14.5f);
        t.setTypeface(font(true));
        t.setTextColor(ICE);
        t.setPadding(dp(ctx, 8), 0, 0, 0);
        head.addView(t);
        outer.addView(head);

        View line = new View(ctx);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 2));
        llp.topMargin = dp(ctx, 6);
        llp.bottomMargin = dp(ctx, 4);
        line.setLayoutParams(llp);
        line.setBackgroundColor(0xFFE5D2A8);
        outer.addView(line);

        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        outer.addView(body);
        parent.addView(outer);
        enter(outer, order * 40);
        return body;
    }

    public static EditText input(Context ctx, String hint, String value) {
        EditText e = new EditText(ctx);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setTextSize(14);
        e.setTypeface(font(false));
        e.setTextColor(TEXT_HI);
        e.setHintTextColor(TEXT_QUIET);
        e.setBackground(shapeStroke(Color.WHITE, BORDER, dp(ctx, 8), 2));
        e.setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 44));
        lp.topMargin = dp(ctx, 8);
        lp.bottomMargin = dp(ctx, 2);
        lp.rightMargin = dp(ctx, 3);
        e.setLayoutParams(lp);
        return e;
    }

    public static TextView hint(Context ctx, String text) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(font(false));
        t.setTextColor(TEXT_MID);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(0, dp(ctx, 6), 0, dp(ctx, 2));
        return t;
    }

    public static int lerpColor(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int aa = (a >>> 24) & 0xff, ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int ba = (b >>> 24) & 0xff, br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        int oa = (int) (aa + (ba - aa) * t + 0.5f);
        int ob = (int) (ab + (bb - ab) * t + 0.5f);
        int og = (int) (ag + (bg - ag) * t + 0.5f);
        int or = (int) (ar + (br - ar) * t + 0.5f);
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }

    public static void enter(View v, int delayMs) {
        if (v == null) return;
        v.setAlpha(1f);
        v.setTranslationY(0f);
    }

    // ======================= 马里奥自绘装饰组件 =======================

    private static void drawPixelCloud(Canvas c, Paint p, float x, float y, float s) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFFFFFFFF);
        c.drawRect(x, y + 8 * s, x + 44 * s, y + 24 * s, p);
        c.drawRect(x + 8 * s, y, x + 30 * s, y + 24 * s, p);
        c.drawRect(x - 4 * s, y + 13 * s, x + 50 * s, y + 24 * s, p);
        p.setColor(0xFFD5E7FF);
        c.drawRect(x - 4 * s, y + 21 * s, x + 50 * s, y + 25 * s, p);
    }

    private static void drawCoin(Canvas c, Paint p, float cx, float cy, float r) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF7A4B00);
        c.drawOval(new RectF(cx - r, cy - r * 1.2f, cx + r, cy + r * 1.2f), p);
        p.setColor(COIN_GOLD);
        c.drawOval(new RectF(cx - r + 2, cy - r * 1.2f + 2, cx + r - 2, cy + r * 1.2f - 2), p);
        p.setColor(0xFFB87A00);
        c.drawRect(cx - r * 0.16f, cy - r * 0.6f, cx + r * 0.16f, cy + r * 0.6f, p);
        p.setColor(0xFFFFF4B8);
        c.drawRect(cx - r * 0.45f, cy - r * 0.75f, cx - r * 0.2f, cy + r * 0.3f, p);
    }

    private static void drawQuestionBlock(Canvas c, Paint p, float x, float y, float s) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(INK_BORDER);
        c.drawRect(x, y, x + s, y + s, p);
        p.setColor(0xFFF8B800);
        c.drawRect(x + 2, y + 2, x + s - 2, y + s - 3, p);
        p.setColor(0xFFFFE066);
        c.drawRect(x + 2, y + 2, x + s - 2, y + s * 0.28f, p);
        p.setColor(0xFF7A4B00);
        float d = Math.max(2f, s * 0.07f);
        c.drawCircle(x + s * 0.18f, y + s * 0.18f, d, p);
        c.drawCircle(x + s * 0.82f, y + s * 0.18f, d, p);
        c.drawCircle(x + s * 0.18f, y + s * 0.82f, d, p);
        c.drawCircle(x + s * 0.82f, y + s * 0.82f, d, p);
        // 像素问号
        p.setColor(0xFFFFFFFF);
        float u = s * 0.085f;
        float qx = x + s * 0.32f, qy = y + s * 0.22f;
        c.drawRect(qx, qy, qx + u * 4, qy + u, p);
        c.drawRect(qx - u, qy + u, qx, qy + u * 3, p);
        c.drawRect(qx + u * 3, qy + u, qx + u * 4, qy + u * 4, p);
        c.drawRect(qx + u, qy + u * 4, qx + u * 4, qy + u * 5, p);
        c.drawRect(qx + u, qy + u * 5, qx + u * 2, qy + u * 7, p);
        c.drawRect(qx + u, qy + u * 8.2f, qx + u * 2, qy + u * 9.2f, p);
    }

    private static void drawPipe(Canvas c, Paint p, float x, float y, float w, float h) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(INK_BORDER);
        c.drawRect(x - 5, y - 5, x + w + 5, y + h + 5, p);
        p.setColor(PIPE_GREEN);
        c.drawRect(x, y, x + w, y + h, p);
        // 高光条与暗面
        p.setColor(0xFF7BE05A);
        c.drawRect(x + w * 0.16f, y, x + w * 0.36f, y + h, p);
        p.setColor(0xFF177A1B);
        c.drawRect(x + w * 0.75f, y, x + w, y + h, p);
        // 管口边缘
        p.setColor(INK_BORDER);
        c.drawLine(x, y + h * 0.32f, x + w, y + h * 0.32f, p);
        p.setColor(0xFF7BE05A);
        c.drawLine(x + 3, y + h * 0.32f + 2, x + w * 0.6f, y + h * 0.32f + 2, p);
    }

    /** 全屏背景：蓝天白云、远山绿草、底部像素砖地（位于卡片下方，不干扰文字阅读） */
    /** 马里奥金币小徽章：替代旧版黄色问号砖，圆形金币 + 深金描边 + 中间竖槽。 */
    public static class CoinBadgeView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        public CoinBadgeView(Context ctx) { super(ctx); }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float pad = dp(getContext(), 2);
            rf.set(pad, pad, w - pad - dp(getContext(), 2), h - pad);
            p.setColor(COIN_GOLD);
            c.drawOval(rf, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(getContext(), 2));
            p.setColor(0xFFB86B00);
            c.drawOval(rf, p);
            p.setStyle(Paint.Style.FILL);
            float cw = dp(getContext(), 3);
            float cx = rf.centerX();
            float top = rf.top + dp(getContext(), 4);
            float bot = rf.bottom - dp(getContext(), 4);
            rf.set(cx - cw / 2f, top, cx + cw / 2f, bot);
            p.setColor(0xFFB86B00);
            c.drawRoundRect(rf, cw / 2f, cw / 2f, p);
        }
    }

    public static class MarioBgView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        public MarioBgView(Context ctx) { super(ctx); }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            c.drawColor(SKY);
            // 远景浅蓝渐变
            p.setShader(new LinearGradient(0, 0, 0, h, 0xFF6AA0FF, 0xFF9CCBFF, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);

            drawPixelCloud(c, p, w * 0.06f, h * 0.16f, 1.1f);
            drawPixelCloud(c, p, w * 0.68f, h * 0.32f, 1.25f);
            drawPixelCloud(c, p, w * 0.38f, h * 0.56f, 0.95f);

            // 远景山丘
            Path hill = new Path();
            hill.moveTo(-20, h);
            hill.lineTo(-20, h - 110);
            hill.quadTo(w * 0.18f, h - 230, w * 0.42f, h - 110);
            hill.quadTo(w * 0.66f, h - 210, w + 30, h - 120);
            hill.lineTo(w + 30, h);
            hill.close();
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF6DC847);
            c.drawPath(hill, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(4);
            p.setColor(0xFF3E8A24);
            c.drawPath(hill, p);

            // 底部草地与像素砖块地带
            float groundH = dp(getContext(), 54);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF43B01B);
            c.drawRect(0, h - groundH, w, h - groundH + 12, p);
            p.setColor(0xFFC84C0C);
            c.drawRect(0, h - groundH + 12, w, h, p);
            p.setColor(0xFF6B2B0B);
            int bw = dp(getContext(), 36);
            for (int x = 0; x < w + bw; x += bw) {
                c.drawLine(x, h - groundH + 12, x, h, p);
                c.drawLine(x + bw / 2, h - groundH + 28, x + bw / 2, h - groundH + 44, p);
            }
            c.drawLine(0, h - groundH + 12, w, h - groundH + 12, p);
            c.drawLine(0, h - groundH + 28, w, h - groundH + 28, p);
        }
    }

    /** 顶部马里奥场景头图：红帽主横幅 + 右侧水管/问号砖/金币 */
    public static class MarioHeaderView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        public MarioHeaderView(Context ctx) { super(ctx); }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            // 外框硬阴影
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x66351508);
            c.drawRoundRect(new RectF(4, 5, w, h), 18, 18, p);
            p.setShader(new LinearGradient(0, 0, 0, h, 0xFFFF4B3E, 0xFFD91C16, Shader.TileMode.CLAMP));
            p.setColor(BRICK_RED);
            c.drawRoundRect(new RectF(0, 0, w - 5, h - 6), 16, 16, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3);
            p.setColor(0xFF5A1108);
            c.drawRoundRect(new RectF(1.5f, 1.5f, w - 6.5f, h - 7.5f), 15, 15, p);

            // 右上像素云
            drawPixelCloud(c, p, w - dp(getContext(), 128), dp(getContext(), 14), 0.72f);
            // 金币、问号砖、水管集中在右侧
            drawCoin(c, p, w - dp(getContext(), 124), dp(getContext(), 66), dp(getContext(), 9));
            drawCoin(c, p, w - dp(getContext(), 98), dp(getContext(), 56), dp(getContext(), 10));
            drawQuestionBlock(c, p, w - dp(getContext(), 80), dp(getContext(), 24), dp(getContext(), 38));
            drawPipe(c, p, w - dp(getContext(), 48), dp(getContext(), 62), dp(getContext(), 36), dp(getContext(), 48));

            // 底部草地条
            float gy = h - dp(getContext(), 12);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFF43B01B);
            c.drawRect(3, gy - dp(getContext(), 6), w - 7, gy, p);
        }
    }

    /** 四宫格金币仪表盘：实时显示通道 / GPS / 高德监听 / 推送统计 */
    public static class MarioDashView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);

        public MarioDashView(Context ctx) {
            super(ctx);
            setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 118)));
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float pad = dp(getContext(), 4), gap = dp(getContext(), 8);
            float tw = (w - pad * 2 - gap) / 2f, th = (h - gap * 2 - pad) / 2f;

            String tr = "ble".equals(NavStore.transport) ? "蓝牙" : "WiFi";
            String s1 = NavStore.bleConnected ? (tr + "已连副屏") : (NavStore.bleScanning ? "蓝牙扫描中…" : (tr + "待连接"));
            boolean ok1 = NavStore.bleConnected;
            String s2 = NavStore.hasGps ? (String.format(java.util.Locale.US, "%.0f km/h 已定位", NavStore.speedKmh)) : "GPS 定位中…";
            String s3 = NavStore.listenerConnected ? (NavStore.amapNotifPresent ? "已连接·导航中" : "已连接·待导航") : "服务未连接";
            boolean ok3 = NavStore.listenerConnected;
            String s4 = "成功 " + NavStore.pushOk + " · 败 " + NavStore.pushFail;

            drawTile(c, 0, pad, pad, tw, th, "副屏通道", s1, ok1 ? PIPE_GREEN : 0xFFE08A00, 0);
            drawTile(c, 1, pad * 2 + tw + gap, pad, tw, th, "手机 GPS", s2, NavStore.hasGps ? PIPE_GREEN : 0xFFE08A00, 1);
            drawTile(c, 2, pad, pad * 2 + th, tw, th, "高德同步监听", s3, ok3 ? PIPE_GREEN : BRICK_RED, 2);
            drawTile(c, 3, pad * 2 + tw + gap, pad * 2 + th, tw, th, "推送计数", s4, PIPE_GREEN, 3);
        }

        private void drawTile(Canvas c, int idx, float x, float y, float w, float h, String label, String val, int accent, int icon) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x553B2314);
            c.drawRoundRect(new RectF(x + 3, y + 4, x + w + 3, y + h + 4), 8, 8, p);
            p.setColor(idx == 0 ? 0xFFFFF3C4 : 0xFFFFFBEB);
            c.drawRoundRect(new RectF(x, y, x + w, y + h), 7, 7, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setColor(BORDER);
            c.drawRoundRect(new RectF(x + 1, y + 1, x + w - 1, y + h - 1), 7, 7, p);

            // 左侧像素徽章方块
            float bx = x + 8, by = y + h * 0.5f - 15, bs = 30;
            p.setStyle(Paint.Style.FILL);
            p.setColor(accent);
            c.drawRoundRect(new RectF(bx, by, bx + bs, by + bs), 5, 5, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setColor(INK_BORDER);
            c.drawRoundRect(new RectF(bx, by, bx + bs, by + bs), 5, 5, p);

            // 徽章内部白色像素图形
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            float cx = bx + bs / 2, cy = by + bs / 2;
            if (icon == 0) { // 蓝牙符文
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.2f);
                c.drawLine(cx, cy - 10, cx, cy + 10, p);
                Path bp = new Path();
                bp.moveTo(cx - 6, cy - 5); bp.lineTo(cx, cy - 10); bp.lineTo(cx + 6, cy - 4); bp.lineTo(cx - 6, cy + 4);
                bp.moveTo(cx, cy + 10); bp.lineTo(cx + 6, cy + 4); bp.lineTo(cx, cy - 4);
                c.drawPath(bp, p);
            } else if (icon == 1) { // 定位图钉
                c.drawCircle(cx, cy - 3, 7, p);
                c.drawRect(cx - 3, cy, cx + 3, cy + 9, p);
                p.setColor(accent);
                c.drawCircle(cx, cy - 3, 3, p);
            } else if (icon == 2) { // 铃铛/同步箭头
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(2.2f);
                c.drawCircle(cx, cy, 8, p);
                p.setStyle(Paint.Style.FILL);
                Path tp = new Path();
                tp.moveTo(cx + 7, cy - 6); tp.lineTo(cx + 11, cy); tp.lineTo(cx + 3, cy);
                tp.close(); c.drawPath(tp, p);
            } else { // 金币堆
                c.drawCircle(cx, cy, 8, p);
                p.setColor(accent);
                c.drawRect(cx - 2, cy - 5, cx + 2, cy + 5, p);
            }

            t.setTypeface(UiKit.font(false));
            t.setTextSize(10.5f * getResources().getDisplayMetrics().scaledDensity);
            t.setColor(TEXT_MID);
            c.drawText(label, bx + bs + 8, y + h * 0.36f, t);
            t.setTypeface(UiKit.font(true));
            t.setTextSize(12f * getResources().getDisplayMetrics().scaledDensity);
            t.setColor(accent == BRICK_RED ? BRICK_RED : (accent == PIPE_GREEN ? 0xFF147518 : TEXT_HI));
            c.drawText(val, bx + bs + 8, y + h * 0.72f, t);
        }
    }
}
