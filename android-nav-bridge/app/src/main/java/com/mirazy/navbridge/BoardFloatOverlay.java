package com.mirazy.navbridge;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;

/** 仅在板子连上 / AI 提醒（APP 在后台）时短暂弹出的像素马里奥悬浮卡片，自动收起、点按直达或关闭。 */
public class BoardFloatOverlay {
    private static View sWin = null;
    private static Runnable sHideRun = null;
    private static final Handler sMainH = new Handler(Looper.getMainLooper());
    private static boolean sWasBoardConn = false;
    private static int sConnFailStreak = 0;
    private static long sLoopStartMs = System.currentTimeMillis();
    private static long sLastConnPopMs = 0L;

    private static final String[] MARIO_STAND = {
            "......RRRRR.....",
            ".....RRRRRRRRR..",
            ".....NNNSSSKS...",
            "....NSNSSSSKS...",
            "....NNSSSSS.....",
            "......RRRRR.....",
            "....RRRRRRRRR...",
            "...RRRRBBRRRR...",
            "...RRRBBBBRRR...",
            "....RRBBBBRR....",
            ".....BBYYBB.....",
            ".....BBBBBB.....",
            "....NNNNNNNN....",
            "...NNNNNNNNNN...",
            "...KKKKKKKKKK...",
            "................"
    };

    private static final String[] MARIO_JUMP = {
            "...RRRRRR.......",
            "..RRRRRRRRR.....",
            "..NNNSSSKS......",
            ".NSNSSSSKS......",
            ".NNSSSSS........",
            "...RRRRRRR..RRR.",
            "..RRRRRRRRRRRR..",
            "..RRRRBBRRRRR...",
            "...RRRBBBBR.....",
            "....RRBBBBB.....",
            "....BBYYBBBB....",
            "....BBBBBB......",
            "...NNNNNNNN.....",
            "..NNNNNNNNNN....",
            "..KKKKKKKKK.....",
            "................"
    };

    public static boolean isEnabled(Context ctx) {
        if (ctx == null) return false;
        return ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE).getBoolean("float_anim_enabled", true);
    }

    public static void setEnabled(Context ctx, boolean on) {
        if (ctx != null) ctx.getSharedPreferences("navbridge", Context.MODE_PRIVATE).edit().putBoolean("float_anim_enabled", on).apply();
    }

    public static boolean hasOverlayPermission(Context ctx) {
        if (ctx == null) return false;
        try {
            return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(ctx);
        } catch (Throwable t) {
            return false;
        }
    }

    public static Intent overlayPermIntent(Context ctx) {
        Intent it = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.getPackageName()));
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return it;
    }

    /** 由 BridgeService 的 /aistate 2 秒轮询回调：连续 3 次失败才算断开，避免瞬时抖动误报。 */
    public static void onBoardReachability(final Context ctx, boolean ok) {
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (ok) {
            sConnFailStreak = 0;
            if (!sWasBoardConn) {
                sWasBoardConn = true;
                // v3.32 只保留 AI 与导航重要提醒：连接报到不再自动弹悬浮卡片
                sLastConnPopMs = now;
            }
        } else {
            sConnFailStreak++;
            if (sConnFailStreak >= 3) sWasBoardConn = false;
        }
    }

    public static void showConnectAuto(Context ctx) {
        if (!isEnabled(ctx) || NavStore.appInForeground) return;
        String sub = "副屏在线 · 与手机连接已就绪";
        showInternal(ctx, false, 1, "探路先锋已连接", sub, "马里奥顶了个金币报到，点我看副屏", "点击查看副屏控制", false);
    }

    public static void showAiAuto(Context ctx, int st, String name, String model, String opts) {
        if (!isEnabled(ctx) || NavStore.appInForeground) return;
        String title = (name != null && name.trim().length() > 0 && !name.equals("暂无进行中的任务")) ? name.trim() : (st == 3 ? "AI 完成提醒" : "AI 等待你确认");
        String line1 = (model != null && model.length() > 0 ? ("模型 " + model + " · ") : "") + (st == 3 ? "任务有新结果" : "电脑弹窗选项已同步");
        String line2 = "打开电脑弹窗同款选项，点这里处理";
        if (opts != null && opts.trim().length() > 0) {
            String first = opts.split("\\n")[0].trim();
            if (first.length() > 0) line2 = first;
        }
        showInternal(ctx, false, 2, cut(title, 18), cut(line1, 24), cut(line2, 24), "点击去手机确认选项 →", false);
    }

    public static void showPreview(Context ctx) {
        showInternal(ctx, true, 2, "马里奥悬浮提醒预览", "任务：副屏导航固件联调", "1. 同意按推荐方案继续并推送手机", "点击跳回 APP 确认页", true);
    }

    private static String cut(String s, int n) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() > n ? t.substring(0, n - 1) + "…" : t;
    }

    private static void showInternal(final Context ctx, final boolean force, final int kind, final String title,
                                     final String l1, final String l2, final String hint, final boolean darkBg) {
        if (ctx == null) return;
        final Context app = ctx.getApplicationContext();
        sMainH.post(new Runnable() {
            @Override public void run() {
                try {
                    if (!hasOverlayPermission(app)) return;
                    if (!force && NavStore.appInForeground) return;
                    dismissNow();
                    WindowManager wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
                    if (wm == null) return;
                    int sw = app.getResources().getDisplayMetrics().widthPixels;
                    float dens = app.getResources().getDisplayMetrics().density;
                    int w = (int) Math.min(sw - 32 * dens, 336 * dens);
                    int h = (int) (132 * dens);
                    MarioCardView card = new MarioCardView(app, kind, title, l1, l2, hint);
                    card.wDp = w / dens;
                    card.hDp = h / dens;
                    WindowManager.LayoutParams lp = new WindowManager.LayoutParams();
                    lp.type = Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
                    lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
                    lp.format = android.graphics.PixelFormat.TRANSLUCENT;
                    lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                    int sbh = 0;
                    int resId = app.getResources().getIdentifier("status_bar_height", "dimen", "android");
                    if (resId > 0) sbh = app.getResources().getDimensionPixelSize(resId);
                    lp.y = sbh + (int) (10 * dens);
                    lp.width = w;
                    lp.height = h;
                    wm.addView(card, lp);
                    sWin = card;
                    card.startLoop();
                    final ValueAnimator inAnim = ValueAnimator.ofFloat(0f, 1f);
                    inAnim.setDuration(320L);
                    inAnim.setInterpolator(new DecelerateInterpolator());
                    inAnim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(ValueAnimator animation) {
                            float f = (Float) animation.getAnimatedValue();
                            card.setAlpha(f);
                            card.setTranslationY((f - 1f) * 50f * dens);
                        }
                    });
                    inAnim.start();
                    sHideRun = new Runnable() {
                        @Override public void run() { dismissSmooth(); }
                    };
                    long life = kind == 1 ? 4600L : 12000L;
                    sMainH.postDelayed(sHideRun, life);
                } catch (Throwable ignored) {}
            }
        });
    }

    public static void dismissSmooth() {
        sMainH.post(new Runnable() {
            @Override public void run() {
                final View v = sWin;
                sWin = null;
                if (sHideRun != null) { sMainH.removeCallbacks(sHideRun); sHideRun = null; }
                if (v == null) return;
                if (v instanceof MarioCardView) ((MarioCardView) v).stopLoop();
                try {
                    ValueAnimator out = ValueAnimator.ofFloat(1f, 0f);
                    out.setDuration(200L);
                    out.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                        @Override public void onAnimationUpdate(ValueAnimator animation) {
                            float f = (Float) animation.getAnimatedValue();
                            v.setAlpha(f);
                        }
                    });
                    out.addListener(new android.animation.AnimatorListenerAdapter() {
                        @Override public void onAnimationEnd(android.animation.Animator animation) {
                            removeViewSafe(v);
                        }
                    });
                    out.start();
                } catch (Throwable t) {
                    removeViewSafe(v);
                }
            }
        });
    }

    private static void dismissNow() {
        final View v = sWin;
        sWin = null;
        if (sHideRun != null) { sMainH.removeCallbacks(sHideRun); sHideRun = null; }
        if (v != null) {
            if (v instanceof MarioCardView) ((MarioCardView) v).stopLoop();
            removeViewSafe(v);
        }
    }

    private static void removeViewSafe(View v) {
        try {
            Context c = v.getContext().getApplicationContext();
            WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) wm.removeViewImmediate(v);
        } catch (Throwable ignored) {}
    }

    private static int spriteColor(char c) {
        switch (c) {
            case 'R': return 0xFFE52521;
            case 'B': return 0xFF2455D6;
            case 'S': return 0xFFFFC08C;
            case 'N': return 0xFF6E390F;
            case 'Y': return 0xFFFFD32A;
            case 'K': return 0xFF1B1B1B;
            default: return 0;
        }
    }

    private static void drawSprite(Canvas canvas, Paint paint, String[] grid, float left, float top, float px) {
        for (int r = 0; r < grid.length; r++) {
            String row = grid[r];
            int n = Math.min(16, row.length());
            for (int x = 0; x < n; x++) {
                int col = spriteColor(row.charAt(x));
                if (col == 0) continue;
                paint.setColor(col);
                canvas.drawRect(left + x * px, top + r * px, left + (x + 1) * px + 0.4f, top + (r + 1) * px + 0.4f, paint);
            }
        }
    }

    private static class MarioCardView extends View {
        private final int kind;
        private final String title, l1, l2, hint;
        private float wDp = 320f, hDp = 132f;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final GradientDrawable bg;
        private boolean looping = false;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                if (!looping) return;
                invalidate();
                postDelayed(this, 33L);
            }
        };

        MarioCardView(Context ctx, int kind, String title, String l1, String l2, String hint) {
            super(ctx);
            this.kind = kind;
            this.title = title == null ? "" : title;
            this.l1 = l1 == null ? "" : l1;
            this.l2 = l2 == null ? "" : l2;
            this.hint = hint == null ? "" : hint;
            bg = new GradientDrawable();
            bg.setCornerRadius(dp(20));
            bg.setColor(0xF20D1420);
            bg.setStroke((int) Math.max(2, dp(1.5f)), kind == 1 ? 0x6638BDF8 : 0x77F59E0B);
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

        void startLoop() {
            looping = true;
            removeCallbacks(tick);
            post(tick);
        }

        void stopLoop() {
            looping = false;
            removeCallbacks(tick);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float d = getResources().getDisplayMetrics().density;
            int W = getWidth(), H = getHeight();
            canvas.save();
            canvas.scale(W / (wDp * d), H / (hDp * d));
            float bw = wDp * d, bh = hDp * d;
            bg.setBounds(0, 0, (int) bw, (int) bh);
            bg.draw(canvas);

            long now = SystemClock.uptimeMillis();
            float cycle = (now % 1100L) / 1100f;
            float jumpOff = 0f;
            boolean apex = false;
            if (cycle < 0.62f) {
                float u = cycle / 0.62f;
                jumpOff = (float) Math.sin(u * Math.PI) * 30f * d;
                apex = jumpOff > 25f * d;
            }

            // 地面
            p.setColor(0xFF243046);
            canvas.drawRect(dp(12), dp(120), dp(94), dp(123), p);

            // ? 砖块（被顶到时上弹）
            float blockY = dp(20) - (apex ? dp(3) : 0f);
            float bx = dp(38), bs = dp(24);
            p.setColor(0xFF6B340B);
            canvas.drawRect(bx - dp(1.5f), blockY - dp(1.5f), bx + bs + dp(1.5f), blockY + bs + dp(1.5f), p);
            p.setColor(0xFFE08624);
            canvas.drawRect(bx, blockY, bx + bs, blockY + bs, p);
            p.setColor(0xFFF7C56B);
            float rv = dp(1.6f);
            canvas.drawRect(bx + dp(2), blockY + dp(2), bx + dp(2) + rv, blockY + dp(2) + rv, p);
            canvas.drawRect(bx + bs - dp(2) - rv, blockY + dp(2), bx + bs - dp(2), blockY + dp(2) + rv, p);
            canvas.drawRect(bx + dp(2), blockY + bs - dp(2) - rv, bx + dp(2) + rv, blockY + bs - dp(2), p);
            canvas.drawRect(bx + bs - dp(2) - rv, blockY + bs - dp(2) - rv, bx + bs - dp(2), blockY + bs - dp(2), p);
            // ? 问号像素
            p.setColor(0xFFFFF6DC);
            float qx = bx + dp(9), qy = blockY + dp(5), qp = dp(1.4f);
            canvas.drawRect(qx, qy, qx + qp * 3, qy + qp, p);
            canvas.drawRect(qx + qp * 2, qy + qp, qx + qp * 3, qy + qp * 2, p);
            canvas.drawRect(qx + qp, qy + qp * 2, qx + qp * 2, qy + qp * 3, p);
            canvas.drawRect(qx + qp, qy + qp * 4, qx + qp * 2, qy + qp * 5, p);

            // 顶出金币（命中后从砖块上方冒出并旋转上升）
            if (cycle > 0.30f && cycle < 0.88f) {
                float cu = (cycle - 0.30f) / 0.58f;
                float coinCy = blockY - dp(4) - cu * dp(28);
                float spin = Math.max(0.22f, Math.abs((float) Math.cos(cu * Math.PI * 3)));
                float coinR = dp(6.5f);
                p.setAlpha((int) (255 * (1f - cu * cu)));
                p.setColor(0xFFB87812);
                canvas.drawOval(new RectF(bx + bs / 2f - coinR * spin - dp(1.5f), coinCy - coinR - dp(1.5f),
                        bx + bs / 2f + coinR * spin + dp(1.5f), coinCy + coinR + dp(1.5f)), p);
                p.setColor(0xFFFFD32A);
                canvas.drawOval(new RectF(bx + bs / 2f - coinR * spin, coinCy - coinR,
                        bx + bs / 2f + coinR * spin, coinCy + coinR), p);
                p.setColor(0xFFFFF1A8);
                canvas.drawRect(bx + bs / 2f - dp(0.8f) * spin, coinCy - coinR * 0.55f,
                        bx + bs / 2f + dp(0.8f) * spin, coinCy + coinR * 0.55f, p);
                p.setTextSize(dp(11));
                p.setFakeBoldText(true);
                canvas.drawText(kind == 1 ? "+100" : "!", bx + bs + dp(6), coinCy + dp(4), p);
                p.setFakeBoldText(false);
                p.setAlpha(255);
            }

            // 马里奥像素本体（3dp 一格）
            float px = dp(3);
            float mx = dp(26) + (cycle < 0.62f ? dp(4) * (cycle / 0.62f) : dp(4) * (1f - (cycle - 0.62f) / 0.38f));
            float my = dp(120) - 16f * px - jumpOff;
            drawSprite(canvas, p, jumpOff > dp(3) ? MARIO_JUMP : MARIO_STAND, mx, my, px);

            // 右上关闭按钮
            float cx = W - dp(22) / (bw / wDp), cy = dp(20);
            float realCx = wDp * d - dp(22);
            p.setColor(0x2EFFFFFF);
            canvas.drawCircle(realCx, cy, dp(11), p);
            p.setColor(0xFFE2E8F0);
            p.setStrokeWidth(dp(1.8f));
            canvas.drawLine(realCx - dp(4), cy - dp(4), realCx + dp(4), cy + dp(4), p);
            canvas.drawLine(realCx - dp(4), cy + dp(4), realCx + dp(4), cy - dp(4), p);
            p.setStrokeWidth(0);

            // 文字区（右半部，严格限定宽度不压马里奥/关闭键）
            float tx = dp(106);
            float maxTw = (realCx - dp(14)) - tx;
            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextSize(dp(15.5f));
            p.setColor(0xFFFFFFFF);
            canvas.drawText(ellipsize(p, title, maxTw), tx, dp(30), p);

            p.setTypeface(android.graphics.Typeface.DEFAULT);
            p.setTextSize(dp(12f));
            p.setColor(0xFF94A3B8);
            canvas.drawText(ellipsize(p, l1, maxTw + dp(8)), tx, dp(53), p);

            p.setColor(0x2838BDF8);
            canvas.drawRect(tx, dp(62), realCx - dp(4), dp(63), p);

            p.setTextSize(dp(12.5f));
            p.setColor(0xFFE2E8F0);
            canvas.drawText(ellipsize(p, l2, maxTw + dp(10)), tx, dp(84), p);

            p.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            p.setTextSize(dp(12.5f));
            p.setColor(kind == 1 ? 0xFF38BDF8 : 0xFFFBBF24);
            canvas.drawText(ellipsize(p, hint, maxTw + dp(10)), tx, dp(115), p);
            p.setTypeface(android.graphics.Typeface.DEFAULT);
            canvas.restore();
        }

        private String ellipsize(Paint paint, String s, float maxW) {
            if (s == null) return "";
            if (paint.measureText(s) <= maxW) return s;
            String t = s;
            while (t.length() > 1 && paint.measureText(t + "…") > maxW) t = t.substring(0, t.length() - 1);
            return t + "…";
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) return true;
            if (event.getAction() == MotionEvent.ACTION_UP) {
                float closeZoneX = getWidth() - dp(46);
                if (event.getX() >= closeZoneX && event.getY() <= dp(46)) {
                    dismissSmooth();
                    return true;
                }
                Context ctx = getContext().getApplicationContext();
                try {
                    Intent it = new Intent(ctx, MainActivity.class);
                    if (kind != 1) it.putExtra("open_ai_alert", true);
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    ctx.startActivity(it);
                } catch (Throwable ignored) {}
                dismissSmooth();
                return true;
            }
            return false;
        }
    }
}
