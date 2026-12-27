package com.mirazy.navbridge;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 多候选路线协调器（借鉴 StopWatch RoutePicker 的多候选浮层思路，彻底去掉收藏夹）：
 * 优先级：① 内嵌高德 SDK（有 Android Key）→ ② 高德 Web 服务 REST 多策略（alternative_route=3）→ ③ 免 Key 网页兜底（1 条）
 * 把候选打包为 58B 内的二进制包通过 BLE 0x21 / HTTP POST /routeopts 下发到副屏选路线面板。
 */
public final class RouteCandidates {
    public static volatile String lastComputeMsg = "尚未计算多候选路线";

    private RouteCandidates() {}

    public static int modeCode(String mode) {
        if ("bike".equals(mode)) return 1;
        if ("walk".equals(mode)) return 2;
        if ("motor".equals(mode)) return 3;
        return 0; // car 默认，算路失败可降级 motor/bike
    }

    public static String modeStr(int code) {
        if (code == 1) return "bike";
        if (code == 2) return "walk";
        if (code == 3) return "motor";
        return "car";
    }

    /** 计算候选（阻塞网络请求在调用方工作线程执行；SDK 分支本身异步回调） */
    public static void computeAsync(final android.content.Context ctx, final String key, final String mode,
                                    final double oLatWgs, final double oLonWgs,
                                    final double dLonGcj, final double dLatGcj, final String destName,
                                    final boolean preferSdk, final RouteComputeListener listener) {
        // 先尝试 SDK：若 SDK 在超时内成功回调就用 SDK 结果，否则走 Web/免Key
        final int modeCode = modeCode(mode);
        final boolean canSdk = preferSdk && Keys.hasSdkKey(ctx);
        if (canSdk) {
            final Object lock = new Object();
            final List<AmapNav.RoutePlan> got = new ArrayList<>();
            final String[] msgHolder = new String[]{""};
            final boolean[] done = new boolean[]{false};
            AmapSdkEngine.setCandidateCallback(new AmapSdkEngine.CandidateCallback() {
                @Override public void onCandidates(List<AmapNav.RoutePlan> plans, String msg) {
                    synchronized (lock) {
                        if (done[0]) return;
                        if (plans != null && !plans.isEmpty()) {
                            got.clear();
                            got.addAll(plans);
                        }
                        msgHolder[0] = msg;
                        done[0] = true;
                        lock.notifyAll();
                    }
                }
            });
            AmapSdkEngine.get(ctx).calculateRoute(mode, oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName, modeCode == 0);
            Thread waiter = new Thread(new Runnable() {
                @Override public void run() {
                    synchronized (lock) {
                        long t0 = System.currentTimeMillis();
                        while (!done[0] && System.currentTimeMillis() - t0 < 12000L) {
                            try { lock.wait(400); } catch (InterruptedException ignored) {}
                        }
                    }
                    if (!got.isEmpty()) {
                        String m = modeStr(modeCode);
                        for (AmapNav.RoutePlan r : got) r.mode = m;
                        commitCandidates(got, destName, dLonGcj, dLatGcj, "SDK 多候选 " + got.size() + " 条");
                        if (listener != null) listener.onDone(got, lastComputeMsg);
                    } else {
                        computeWebFallback(ctx, key, modeStr(modeCode), oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName, msgHolder[0], listener);
                    }
                }
            }, "cand-wait");
            waiter.start();
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                computeWebFallback(ctx, key, modeStr(modeCode), oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName, "", listener);
            }
        }, "cand-web").start();
    }

    public interface RouteComputeListener {
        void onDone(List<AmapNav.RoutePlan> plans, String msg);
    }

    private static void computeWebFallback(android.content.Context ctx, String key, String mode,
                                           double oLatWgs, double oLonWgs, double dLonGcj, double dLatGcj,
                                           String destName, String sdkFailReason, RouteComputeListener listener) {
        List<AmapNav.RoutePlan> out = new ArrayList<>();
        String src = "";
        String wk = key != null ? key.trim() : "";
        if (wk.length() > 0) {
            try {
                out.addAll(AmapNav.planRestMulti(wk, mode, oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName));
                src = "Web 服务多策略 " + out.size() + " 条";
            } catch (Exception e) {
                src = "REST 多策略失败(" + e.getMessage() + ")";
            }
        }
        if (out.isEmpty()) {
            try {
                AmapNav.RoutePlan one = AmapNav.planRoute(wk, mode, oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName);
                if (one != null) { one.mode = mode; out.add(one); }
                if (!out.isEmpty()) src = (src.length() > 0 ? src + " → " : "") + "单路线兜底 1 条";
            } catch (Exception e) {
                src = "单路线失败(" + e.getMessage() + ")";
            }
        }
        // 借鉴 esp32_Navigation：驾车算路失败时允许降级摩托车/自行车，绝不直接失败
        if (out.isEmpty() && "car".equals(mode)) {
            String[] fallbacks = {"motor", "bike"};
            for (String fb : fallbacks) {
                try {
                    AmapNav.RoutePlan one = AmapNav.planRoute(wk, fb, oLatWgs, oLonWgs, dLonGcj, dLatGcj, destName);
                    if (one != null) {
                        one.mode = fb;
                        one.labelTag = "motor".equals(fb) ? "摩托车路线" : "自行车路线";
                        out.add(one);
                        src = (src.length() > 0 ? src + " → " : "") + "降级" + one.labelTag;
                        break;
                    }
                } catch (Exception ignored) {}
            }
        }
        if (out.isEmpty()) {
            lastComputeMsg = "算路失败: " + src + (sdkFailReason.length() > 0 ? " / SDK: " + sdkFailReason : "");
            if (listener != null) listener.onDone(new ArrayList<AmapNav.RoutePlan>(), lastComputeMsg);
            return;
        }
        for (AmapNav.RoutePlan r : out) {
            r.mode = mode;
            if (r.labelTag == null || r.labelTag.length() == 0) {
                String tag = "推荐方案";
                if (mode.equals("car")) tag = (r.lights >= 0 && r.lights < 12) ? "少红绿灯" : "推荐方案";
                r.labelTag = tag;
            }
        }
        commitCandidates(out, destName, dLonGcj, dLatGcj, src);
        if (listener != null) listener.onDone(out, lastComputeMsg);
    }

    public static synchronized void commitCandidates(List<AmapNav.RoutePlan> list, String destName,
                                                     double dLonGcj, double dLatGcj, String src) {
        List<AmapNav.RoutePlan> clean = new ArrayList<>();
        for (AmapNav.RoutePlan r : list) {
            if (r != null && r.lats != null && r.lats.length >= 2) clean.add(r);
            if (clean.size() >= 3) break;
        }
        NavStore.candidates = clean;
        NavStore.routeCandCount = clean.size();
        NavStore.selectedCandIdx = 0;
        NavStore.candDestName = destName != null ? destName : "";
        NavStore.candDestLonGcj = dLonGcj;
        NavStore.candDestLatGcj = dLatGcj;
        lastComputeMsg = "候选已生成（" + src + "），共 " + clean.size() + " 条，目的地：" + NavStore.candDestName;
        NavStore.mapPreviewMsg = lastComputeMsg;
        BridgeService.pushCandidatesToBoard();
    }

    /** 按 UTF-8 完整码点安全截断到 maxBytes 以内（不截出半个汉字） */
    public static String utf8Prefix(String s, int maxBytes) {
        if (s == null) return "";
        String t = s.replace('\r', ' ').replace('\n', ' ').replace('|', '/').trim();
        StringBuilder sb = new StringBuilder();
        int bytes = 0;
        for (int i = 0; i < t.length(); ) {
            int cp = t.codePointAt(i);
            int cl = Character.charCount(cp);
            String cs = new String(Character.toChars(cp));
            int bl = cs.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes + bl > maxBytes) break;
            sb.append(cs);
            bytes += bl;
            i += cl;
        }
        return sb.toString();
    }

    public static byte[] packForBoard(List<AmapNav.RoutePlan> list, int selIdx, int modeCodeVal) {
        return packForBoard(list, selIdx, modeCodeVal, NavStore.candDestName);
    }

    /**
     * 打包成副屏选路线面板约定的二进制格式：
     * [1, count, sel, mode] + count * 18B [time_min u16, dist_100m u16, lights u8, n u8, 6*(x,y) u8]
     * 尾部追加可选目的地名：[dest_len u8, dest_utf8(<=63B)]，旧固件忽略尾段完全兼容。
     */
    public static byte[] packForBoard(List<AmapNav.RoutePlan> list, int selIdx, int modeCodeVal, String destName) {
        int cnt = list == null ? 0 : Math.min(3, list.size());
        if (selIdx < 0) selIdx = 0;
        if (cnt > 0 && selIdx >= cnt) selIdx = 0;
        byte[] db = utf8Prefix(destName, 63).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] out = new byte[4 + cnt * 18 + 1 + db.length];
        out[0] = 1;
        out[1] = (byte) cnt;
        out[2] = (byte) selIdx;
        out[3] = (byte) modeCodeVal;
        out[4 + cnt * 18] = (byte) db.length;
        System.arraycopy(db, 0, out, 4 + cnt * 18 + 1, db.length);
        // 统一用所有候选路线的公共外接框归一化，保证副屏预览里多条路线在同一坐标系下对比形状与绕路幅度
        double minX = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, minY = Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        int n = 6;
        double[][] allXs = new double[cnt][n], allYs = new double[cnt][n];
        for (int i = 0; i < cnt; i++) {
            AmapNav.RoutePlan r = list.get(i);
            int np = r.lats.length;
            for (int k = 0; k < n; k++) {
                int idx = k * (np - 1) / (n - 1);
                double x = r.lons[idx], y = r.lats[idx];
                allXs[i][k] = x; allYs[i][k] = y;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }
        for (int i = 0; i < cnt; i++) {
            AmapNav.RoutePlan r = list.get(i);
            int mins = Math.max(1, (int) Math.round(r.totalDurS / 60.0));
            int d100 = Math.max(0, Math.min(65535, (int) Math.round(r.totalM / 100.0)));
            int lights = r.lights < 0 ? 0 : Math.min(255, r.lights);
            double[] xs = allXs[i], ys = allYs[i];
            double spanX = Math.max(1e-5, maxX - minX);
            double spanY = Math.max(1e-5, maxY - minY);
            int off = 4 + i * 18;
            out[off] = (byte) (mins & 0xff);
            out[off + 1] = (byte) ((mins >> 8) & 0xff);
            out[off + 2] = (byte) (d100 & 0xff);
            out[off + 3] = (byte) ((d100 >> 8) & 0xff);
            out[off + 4] = (byte) lights;
            out[off + 5] = (byte) n;
            for (int k = 0; k < n; k++) {
                int nx = (int) Math.round((xs[k] - minX) * 255.0 / spanX);
                int ny = (int) Math.round((1.0 - (ys[k] - minY) / spanY) * 255.0);
                out[off + 6 + k * 2] = (byte) Math.max(0, Math.min(255, nx));
                out[off + 7 + k * 2] = (byte) Math.max(0, Math.min(255, ny));
            }
        }
        return out;
    }

    /** 目的地候选列表打包：[1, sel, cnt] + cnt * ([dist_100m u16, name_len u8, name_utf8<=44B])，最多 4 项 */
    public static byte[] packPoisForBoard(List<AmapNav.Poi> pois, int selIdx, double refLatGcj, double refLonGcj) {
        int cnt = pois == null ? 0 : Math.min(4, pois.size());
        if (selIdx < 0 || selIdx >= cnt) selIdx = 0;
        byte[][] names = new byte[cnt][];
        int total = 3;
        for (int i = 0; i < cnt; i++) {
            names[i] = utf8Prefix(pois.get(i).name, 44).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            total += 3 + names[i].length;
        }
        byte[] out = new byte[total];
        out[0] = 1;
        out[1] = (byte) selIdx;
        out[2] = (byte) cnt;
        int off = 3;
        for (int i = 0; i < cnt; i++) {
            AmapNav.Poi p = pois.get(i);
            double mLat = 111320.0, mLon = 111320.0 * Math.cos(Math.toRadians(p.latGcj));
            double distM = (refLatGcj != 0) ? Math.hypot((p.lonGcj - refLonGcj) * mLon, (p.latGcj - refLatGcj) * mLat) : 0;
            int d100 = Math.max(0, Math.min(65535, (int) Math.round(distM / 100.0)));
            out[off] = (byte) (d100 & 0xff);
            out[off + 1] = (byte) ((d100 >> 8) & 0xff);
            out[off + 2] = (byte) names[i].length;
            System.arraycopy(names[i], 0, out, off + 3, names[i].length);
            off += 3 + names[i].length;
        }
        return out;
    }

    public static String describeList(List<AmapNav.RoutePlan> list) {
        StringBuilder sb = new StringBuilder();
        int i = 1;
        for (AmapNav.RoutePlan r : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(i++).append(". ").append(NavStore.fmtDur(r.totalDurS)).append(" · ")
                    .append(String.format(Locale.US, "%.1fkm", r.totalM / 1000.0));
            if (r.lights >= 0) sb.append(" · 灯").append(r.lights);
            if (r.labelTag != null && r.labelTag.length() > 0) sb.append(" · ").append(r.labelTag);
        }
        return sb.toString();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (byte[] p : parts) b.write(p, 0, p.length);
        return b.toByteArray();
    }
}
