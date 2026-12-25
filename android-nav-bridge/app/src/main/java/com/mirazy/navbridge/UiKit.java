package com.mirazy.navbridge;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
 * 与副屏 esp32_Navigation 一致的曜石黑微光视觉体系。
 * 纯原生 Android API 实现，无外部依赖；统一字重、圆角胶囊、玻璃卡片与 220ms 缓动。
 */
public final class UiKit {
    public static final int BG = 0xFF070B12;
    public static final int CARD = 0xEE0F1520;
    public static final int CARD_SOLID = 0xFF0F1520;
    public static final int BORDER = 0xFF263244;
    public static final int ICE = 0xFFB8EDF5;
    public static final int ACCENT = 0xFF2B7FFF;
    public static final int ACCENT_DARK = 0xFF162B4D;
    public static final int GREEN = 0xFF28D08A;
    public static final int GREEN_DARK = 0xFF102E26;
    public static final int RED = 0xFFFF4D6D;
    public static final int RED_DARK = 0xFF32151F;
    public static final int GLASS = 0xFF131B29;
    public static final int GLASS_PRESSED = 0xFF1C2A40;
    public static final int TEXT_HI = 0xFFF3F7FF;
    public static final int TEXT_MID = 0xFFB6C4DA;
    public static final int TEXT_QUIET = 0xFF6F7F99;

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

    /** 把旧版按钮颜色映射到四套语义色，保留原有调用点不变 */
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
        gd.setStroke(1, border);
        return gd;
    }

    private static StateListDrawable buttonBg(int tone, int radiusPx) {
        int bg, border, pbg, pborder;
        switch (tone) {
            case TONE_ACCENT: bg = ACCENT_DARK; border = ACCENT; pbg = ACCENT; pborder = ICE; break;
            case TONE_GREEN:  bg = GREEN_DARK;  border = GREEN;  pbg = GREEN;  pborder = ICE; break;
            case TONE_RED:    bg = RED_DARK;    border = RED;    pbg = RED;    pborder = ICE; break;
            default:          bg = GLASS;       border = BORDER; pbg = GLASS_PRESSED; pborder = ICE; break;
        }
        StateListDrawable sld = new StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed}, shape(pbg, pborder, radiusPx));
        sld.addState(new int[]{}, shape(bg, border, radiusPx));
        return sld;
    }

    /** 统一圆角胶囊按钮：固定字重/字号节奏，按下态微光 + 轻微缩放反馈 */
    public static Button button(Context ctx, String text, int tone, int sizeSp) {
        Button b = new Button(ctx);
        b.setText(text);
        b.setTextSize(sizeSp);
        b.setTypeface(font(true));
        b.setAllCaps(false);
        b.setMinHeight(dp(ctx, 42));
        b.setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9));
        styleButton(b, null, tone, ctx);
        b.setOnTouchListener(new View.OnTouchListener() {
            @Override public boolean onTouch(View v, MotionEvent ev) {
                int a = ev.getAction();
                if (a == MotionEvent.ACTION_DOWN) {
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(80).start();
                } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                    v.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
                }
                return false;
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 8);
        b.setLayoutParams(lp);
        return b;
    }

    public static void styleButton(Button b, String text, int tone, Context ctx) {
        if (text != null) b.setText(text);
        b.setBackground(buttonBg(tone, dp(ctx, 16)));
        b.setTextColor(TEXT_HI);
    }

    /** 曜石黑玻璃卡片，返回内容容器；卡片本身按 45ms 错峰 220ms 淡入上移 */
    public static LinearLayout card(Context ctx, LinearLayout parent, String title, int order) {
        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(shape(CARD, BORDER, dp(ctx, 20)));
        int p = dp(ctx, 14);
        outer.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 12);
        outer.setLayoutParams(lp);

        LinearLayout head = new LinearLayout(ctx);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(ctx);
        int ds = dp(ctx, 7);
        dot.setLayoutParams(new LinearLayout.LayoutParams(ds, ds));
        dot.setBackground(shape(ICE, ICE, ds / 2));
        head.addView(dot);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(13);
        t.setTypeface(font(true));
        t.setTextColor(ICE);
        t.setPadding(dp(ctx, 8), 0, 0, 0);
        head.addView(t);
        outer.addView(head);

        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        outer.addView(body);
        parent.addView(outer);
        enter(outer, order * 45);
        return body;
    }

    public static EditText input(Context ctx, String hint, String value) {
        EditText e = new EditText(ctx);
        e.setHint(hint);
        e.setText(value == null ? "" : value);
        e.setSingleLine(true);
        e.setTextSize(14);
        e.setTypeface(font(false));
        e.setTextColor(TEXT_HI);
        e.setHintTextColor(TEXT_QUIET);
        e.setBackground(shape(0xFF0B1019, BORDER, dp(ctx, 12)));
        e.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 8);
        e.setLayoutParams(lp);
        return e;
    }

    public static TextView hint(Context ctx, String text) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(font(false));
        t.setTextColor(TEXT_QUIET);
        t.setLineSpacing(0, 1.35f);
        t.setPadding(0, dp(ctx, 6), 0, dp(ctx, 2));
        return t;
    }

    /** 线性插值两个 ARGB 颜色（t=0 返回 a，t=1 返回 b），供开关滑块与微光渐变使用 */
    public static int lerpColor(int a, int b, float t) {
        if (t <= 0f) return a;
        if (t >= 1f) return b;
        int aa = (a >>> 24) & 0xff, ar = (a >> 16) & 0xff, ag = (a >> 8) & 0xff, ab = a & 0xff;
        int ba = (b >>> 24) & 0xff, br = (b >> 16) & 0xff, bg = (b >> 8) & 0xff, bb = b & 0xff;
        int oa = (int) (aa + (ba - aa) * t + 0.5f);
        int or = (int) (ar + (br - ar) * t + 0.5f);
        int og = (int) (ag + (bg - ag) * t + 0.5f);
        int ob = (int) (ab + (bb - ab) * t + 0.5f);
        return (oa << 24) | (or << 16) | (og << 8) | ob;
    }

    public static void enter(View v, int delayMs) {
        if (v == null) return;
        v.setAlpha(0f);
        v.setTranslationY(dp(v.getContext(), 12));
        v.animate().alpha(1f).translationY(0f).setDuration(220).setStartDelay(delayMs)
                .setInterpolator(new DecelerateInterpolator()).start();
    }
}
