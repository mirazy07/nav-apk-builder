package com.mirazy.navbridge;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * StopWatch 风格设置控件库（曜石黑微光配色）：
 * 24sp 粗体页标题+副标题、settingRow 开关行、segmented 分段胶囊、divider、subhead、底部 Tab 自绘矢量图标。
 * 纯原生 Android API，无外部依赖。
 */
public final class SettingWidgets {
    public interface OnToggle { void onToggle(boolean on); }
    public interface OnSeg { void onSelect(int idx); }

    private SettingWidgets() {}

    public static TextView pageHeader(Context ctx, LinearLayout parent, String title, String subtitle) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiKit.blockBg(UiKit.CREAM, UiKit.BORDER, UiKit.dp(ctx, 10), UiKit.dp(ctx, 4), 0x664A2812));
        box.setPadding(UiKit.dp(ctx, 14), UiKit.dp(ctx, 9), UiKit.dp(ctx, 14), UiKit.dp(ctx, 9));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.leftMargin = UiKit.dp(ctx, 2);
        blp.rightMargin = UiKit.dp(ctx, 4);
        blp.bottomMargin = UiKit.dp(ctx, 4);
        box.setLayoutParams(blp);

        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(21);
        t.setTypeface(UiKit.font(true));
        t.setTextColor(UiKit.ICE);
        box.addView(t);

        TextView s = new TextView(ctx);
        s.setText(subtitle);
        s.setTextSize(11.5f);
        s.setTypeface(UiKit.font(false));
        s.setTextColor(UiKit.TEXT_MID);
        s.setPadding(0, UiKit.dp(ctx, 4), 0, 0);
        box.addView(s);
        parent.addView(box);
        return s;
    }

    public static void subhead(LinearLayout parent, String text) {
        Context ctx = parent.getContext();
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(12);
        t.setTypeface(UiKit.font(true));
        t.setTextColor(UiKit.ICE);
        t.setPadding(0, UiKit.dp(ctx, 8), 0, UiKit.dp(ctx, 2));
        parent.addView(t);
    }

    public static void divider(LinearLayout parent) {
        Context ctx = parent.getContext();
        View v = new View(ctx);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(ctx, 2));
        lp.topMargin = UiKit.dp(ctx, 3);
        lp.bottomMargin = UiKit.dp(ctx, 2);
        v.setLayoutParams(lp);
        v.setBackgroundColor(0xFFE5D2A8);
        parent.addView(v);
    }

    public static LinearLayout settingRow(LinearLayout parent, String title, String sub, View rightView) {
        Context ctx = parent.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, UiKit.dp(ctx, 6), 0, UiKit.dp(ctx, 6));
        row.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(ctx);
        t.setText(title);
        t.setTextSize(14.5f);
        t.setTypeface(UiKit.font(false));
        t.setTextColor(UiKit.TEXT_HI);
        left.addView(t);
        if (sub != null && sub.length() > 0) {
            TextView s = new TextView(ctx);
            s.setText(sub);
            s.setTextSize(11.5f);
            s.setTypeface(UiKit.font(false));
            s.setTextColor(UiKit.TEXT_QUIET);
            s.setLineSpacing(0, 1.2f);
            s.setPadding(0, UiKit.dp(ctx, 3), 0, 0);
            left.addView(s);
        }
        row.addView(left, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (rightView != null) {
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.leftMargin = UiKit.dp(ctx, 10);
            row.addView(rightView, rlp);
        }
        parent.addView(row);
        return row;
    }

    /** 自定义胶囊开关（曜石轨道 + 滑动圆钮），不依赖系统 Switch 主题染色 */
    public static class TogglePill extends View {
        private boolean on;
        private float pos; // 0..1 动画位置
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator anim;

        public TogglePill(Context ctx, boolean initial) {
            super(ctx);
            on = initial;
            pos = on ? 1f : 0f;
            int w = UiKit.dp(ctx, 48), h = UiKit.dp(ctx, 28);
            setLayoutParams(new LinearLayout.LayoutParams(w, h));
        }

        public boolean isOn() { return on; }

        public void setOn(boolean v, boolean animate) {
            if (on == v && (animate == false)) { invalidate(); return; }
            on = v;
            if (anim != null) anim.cancel();
            if (!animate) { pos = on ? 1f : 0f; invalidate(); return; }
            anim = ValueAnimator.ofFloat(pos, on ? 1f : 0f);
            anim.setDuration(150);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override public void onAnimationUpdate(ValueAnimator a) {
                    pos = (Float) a.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            // v3.34 修复：自定义 View 默认 WRAP_CONTENT 在 ScrollView(UNSPECIFIED) 下会量成 0 或占满整行，
            // 导致开关行左侧文字被压成 0 宽（整块空白）。这里显式按 48x28dp 测量。
            int w = UiKit.dp(getContext(), 48), h = UiKit.dp(getContext(), 28);
            setMeasuredDimension(resolveSize(w, wSpec), resolveSize(h, hSpec));
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            float r = h / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiKit.lerpColor(0xFFD8C59A, UiKit.PIPE_GREEN, pos));
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(UiKit.dp(getContext(), 2));
            paint.setColor(UiKit.INK_BORDER);
            c.drawRoundRect(new RectF(1f, 1f, w - 1f, h - 1f), r, r, paint);
            float cr = r - UiKit.dp(getContext(), 3);
            float cx = cr + UiKit.dp(getContext(), 3) + pos * (w - 2 * (cr + UiKit.dp(getContext(), 3)));
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(UiKit.lerpColor(0xFFC9D4E8, Color.WHITE, pos));
            c.drawCircle(cx, r, cr, paint);
        }
    }

    public static TogglePill toggle(LinearLayout parent, String title, String sub, boolean initial, final OnToggle cb) {
        final TogglePill pill = new TogglePill(parent.getContext(), initial);
        pill.setClickable(true);
        pill.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean next = !pill.isOn();
                pill.setOn(next, true);
                if (cb != null) cb.onToggle(next);
            }
        });
        LinearLayout row = settingRow(parent, title, sub, pill);
        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { pill.performClick(); }
        });
        return pill;
    }

    /** 分段胶囊控件：深色外框 + 选中项冰蓝微光胶囊 */
    public static class SegCtl {
        private final String[] labels;
        private final TextView[] items;
        private int sel;
        private final OnSeg cb;

        SegCtl(final LinearLayout parent, final String[] labels, int initial, final OnSeg cb) {
            this.labels = labels;
            this.cb = cb;
            this.sel = initial;
            final Context ctx = parent.getContext();
            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setPadding(UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4), UiKit.dp(ctx, 4));
            box.setBackground(UiKit.shape(0xFFFFEDB8, UiKit.BORDER, UiKit.dp(ctx, 8)));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.topMargin = UiKit.dp(ctx, 8);
            box.setLayoutParams(blp);
            items = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                TextView t = new TextView(ctx);
                t.setText(labels[i]);
                t.setTextSize(13);
                t.setTypeface(UiKit.font(true));
                t.setGravity(Gravity.CENTER);
                t.setPadding(UiKit.dp(ctx, 6), UiKit.dp(ctx, 8), UiKit.dp(ctx, 6), UiKit.dp(ctx, 8));
                t.setClickable(true);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        setSelected(idx, true);
                    }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                lp.leftMargin = UiKit.dp(ctx, 2);
                lp.rightMargin = UiKit.dp(ctx, 2);
                box.addView(t, lp);
                items[i] = t;
            }
            parent.addView(box);
            refreshVisual();
        }

        public int getSelected() { return sel; }

        public void setSelected(int idx) { setSelected(idx, true); }

        public void setSelected(int idx, boolean notify) {
            if (idx < 0 || idx >= labels.length) return;
            boolean changed = (sel != idx);
            sel = idx;
            refreshVisual();
            if (notify && cb != null && changed) cb.onSelect(idx);
        }

        private void refreshVisual() {
            Context ctx = items[0].getContext();
            for (int i = 0; i < items.length; i++) {
                if (i == sel) {
                    items[i].setBackground(UiKit.shapeStroke(UiKit.BRICK_RED, 0xFF5A1108, UiKit.dp(ctx, 6), 2));
                    items[i].setTextColor(Color.WHITE);
                } else {
                    items[i].setBackgroundColor(Color.TRANSPARENT);
                    items[i].setTextColor(UiKit.TEXT_HI);
                }
            }
        }
    }

    public static SegCtl segmented(LinearLayout parent, String[] labels, int initial, OnSeg cb) {
        return new SegCtl(parent, labels, initial, cb);
    }

    /** 底部固定 Tab 图标（0=导航罗盘/箭头，1=副屏屏幕，2=设置滑杆/地图） */
    public static class TabIconView extends View {
        private final int kind;
        private int color = UiKit.TEXT_QUIET;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public TabIconView(Context ctx, int kind) {
            super(ctx);
            this.kind = kind;
            int sz = UiKit.dp(ctx, 20);
            setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        }

        public void setColor(int c) { color = c; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            float w = getWidth(), h = getHeight();
            paint.setColor(color);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            if (kind == 0) {
                // 导航箭头（指向右上）
                paint.setStyle(Paint.Style.FILL);
                Path p = new Path();
                p.moveTo(w * 0.86f, h * 0.14f);
                p.lineTo(w * 0.14f, h * 0.52f);
                p.lineTo(w * 0.46f, h * 0.58f);
                p.lineTo(w * 0.54f, h * 0.88f);
                p.close();
                c.drawPath(p, paint);
            } else if (kind == 1) {
                // 副屏圆角屏幕 + 底部支架
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.09f);
                c.drawRoundRect(new RectF(w * 0.1f, h * 0.14f, w * 0.9f, h * 0.72f), w * 0.14f, w * 0.14f, paint);
                paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(new RectF(w * 0.34f, h * 0.8f, w * 0.66f, h * 0.88f), w * 0.04f, w * 0.04f, paint);
                c.drawCircle(w * 0.3f, h * 0.43f, w * 0.06f, paint);
            } else {
                // 三根设置滑杆
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(w * 0.085f);
                float[] ys = {0.24f, 0.5f, 0.76f};
                float[] knobs = {0.64f, 0.32f, 0.7f};
                for (int i = 0; i < 3; i++) {
                    c.drawLine(w * 0.12f, h * ys[i], w * 0.88f, h * ys[i], paint);
                }
                paint.setColor(0xFF2A1608);
                for (int i = 0; i < 3; i++) {
                    c.drawCircle(w * knobs[i], h * ys[i], w * 0.15f, paint);
                }
                paint.setColor(color);
                for (int i = 0; i < 3; i++) {
                    c.drawCircle(w * knobs[i], h * ys[i], w * 0.1f, paint);
                }
            }
        }
    }
}
