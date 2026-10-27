package com.touchguard.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

import java.util.ArrayList;
import java.util.List;

/**
 * 配置读写：屏蔽开关、竖屏/横屏两套**选格位图**、检测档案、各项选项。
 *
 * <p>v1.3 起屏蔽区域从「单个归一化矩形」改成 {@link GridMask}（12×24 选格位图）。
 * 旧版的 {@code region_*} 键保留只读，用于**自动迁移**（第一次读 mask 时把旧矩形转成选格）。
 */
public final class Prefs {

    private static final String FILE = "touchguard";

    private static final String K_ENABLED = "enabled";
    private static final String K_TINT = "show_tint";
    private static final String K_AUTO_PAUSE = "auto_pause_on_lock";
    private static final String K_BOOT = "boot_autostart";
    /** v1.4.0：用无障碍窗口挂遮罩（能盖住系统设置等强制隐藏第三方悬浮窗的界面）。 */
    private static final String K_A11Y_OVERLAY = "a11y_overlay";
    /** v1.4.0：通知栏一展开就自动收起（通知栏层级高于第三方窗口，盖不住）。 */
    private static final String K_AUTO_COLLAPSE_SHADE = "auto_collapse_shade";

    /** 旧版（v1.2 及以前）的单矩形区域键；仅用于迁移。 */
    public static final String K_REGION_PORTRAIT = "region_portrait";
    public static final String K_REGION_LANDSCAPE = "region_landscape";

    /** v1.3 起的选格位图键。 */
    public static final String K_MASK_PORTRAIT = "mask_portrait";
    public static final String K_MASK_LANDSCAPE = "mask_landscape";

    /** v1.3.1 起的「范围框」键（可拖到亚格精度的裁剪框；空字符串 = 无框）。 */
    public static final String K_CLIP_PORTRAIT = "clip_portrait";
    public static final String K_CLIP_LANDSCAPE = "clip_landscape";

    private static final String K_GHOST_GRID = "ghost_grid";
    private static final String K_GHOST_POINTS = "ghost_points";
    private static final String K_DETECT_MS = "detect_duration_ms";

    /** 累计保存的原始故障点上限（超出丢最早的），避免配置无限膨胀。 */
    private static final int MAX_POINTS = 1500;

    /** 默认静置检测时长。 */
    public static final long DEFAULT_DETECT_MS = 20_000L;

    /** 首次使用的默认坏区：屏幕中部、几乎通屏宽的一条横带（「中间那一块」的常见情况）。 */
    public static final NormRect DEFAULT_REGION = new NormRect(0.02f, 0.40f, 0.96f, 0.18f);

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ---------- 开关 ----------

    public static boolean isEnabled(Context c) {
        return sp(c).getBoolean(K_ENABLED, false);
    }

    public static void setEnabled(Context c, boolean v) {
        sp(c).edit().putBoolean(K_ENABLED, v).apply();
    }

    // ---------- 选项 ----------

    public static boolean isShowTint(Context c) {
        return sp(c).getBoolean(K_TINT, false);
    }

    public static void setShowTint(Context c, boolean v) {
        sp(c).edit().putBoolean(K_TINT, v).apply();
    }

    public static boolean isAutoPauseOnLock(Context c) {
        return sp(c).getBoolean(K_AUTO_PAUSE, true);
    }

    public static void setAutoPauseOnLock(Context c, boolean v) {
        sp(c).edit().putBoolean(K_AUTO_PAUSE, v).apply();
    }

    public static boolean isBootAutostart(Context c) {
        return sp(c).getBoolean(K_BOOT, false);
    }

    public static void setBootAutostart(Context c, boolean v) {
        sp(c).edit().putBoolean(K_BOOT, v).apply();
    }

    /**
     * 是否用无障碍窗口挂遮罩。
     *
     * <p>系统设置 / 安装器 / 权限页持有 {@code HIDE_NON_SYSTEM_OVERLAY_WINDOWS}，
     * 会把 {@code TYPE_APPLICATION_OVERLAY} 强制隐藏；换成无障碍窗口才盖得住。
     * 默认关：多数界面用普通悬浮窗就够，少一个重权限。
     */
    public static boolean isA11yOverlay(Context c) {
        return sp(c).getBoolean(K_A11Y_OVERLAY, false);
    }

    public static void setA11yOverlay(Context c, boolean v) {
        sp(c).edit().putBoolean(K_A11Y_OVERLAY, v).apply();
    }

    /**
     * 通知栏展开时是否自动收起。
     *
     * <p>默认关：这会把你**自己**正常下拉通知栏也一并收掉，只在确实被鬼触反复
     * 拉通知栏时才值得开。
     */
    public static boolean isAutoCollapseShade(Context c) {
        return sp(c).getBoolean(K_AUTO_COLLAPSE_SHADE, false);
    }

    public static void setAutoCollapseShade(Context c, boolean v) {
        sp(c).edit().putBoolean(K_AUTO_COLLAPSE_SHADE, v).apply();
    }

    // ---------- 选格位图（按屏幕方向分别保存） ----------

    public static String maskKeyForOrientation(int orientation) {
        return orientation == Configuration.ORIENTATION_LANDSCAPE
                ? K_MASK_LANDSCAPE : K_MASK_PORTRAIT;
    }

    public static GridMask getMask(Context c, String key) {
        String s = sp(c).getString(key, null);
        if (s != null) return GridMask.decode(s);

        // 首次读取：**只有竖屏键**才从 v1.2 的旧单矩形迁移。
        //
        // ⚠️ 横屏键刻意**不做迁移**。旧数据 `region_landscape` 是 v1.2 按「当时的屏幕坐标」
        // 写死的一个横带；内容一转，它跟玻璃上的坏区就对不上了（用户实测反馈
        // 「屏蔽区域随着内容显示方向旋转」）。横屏屏蔽改为「把竖屏选格按显示旋转角转过去」，
        // 见 {@link #getMaskForDisplay}。
        if (!K_MASK_PORTRAIT.equals(key)) return GridMask.empty();
        NormRect legacy = NormRect.decode(sp(c).getString(K_REGION_PORTRAIT, null), DEFAULT_REGION);
        return fromRect(legacy);
    }

    public static void setMask(Context c, String key, GridMask m) {
        sp(c).edit().putString(key,
                m == null ? GridMask.empty().encode() : m.encode()).apply();
    }

    /**
     * **当前显示方向**下真正要屏蔽的选格。
     *
     * <p>坏区是**玻璃上固定的一块**，不随内容转动而移动。所以内容转了 90°，
     * 屏蔽区必须在屏幕坐标里也转 90°，才能继续盖在同一块玻璃上；否则横屏时
     * 屏蔽带会留在原处、**完全盖不到坏区**。
     *
     * <p>竖屏选格是唯一的「真相来源」——设置界面锁竖屏，用户只会编辑这一套。
     *
     * @param rotation {@code Display#getRotation()} 的返回值：0/1/2/3
     *                 （对应 ROTATION_0 / 90 / 180 / 270）
     */
    public static GridMask getMaskForDisplay(Context c, int rotation) {
        int q = ((rotation % 4) + 4) % 4;
        GridMask portrait = getMask(c, K_MASK_PORTRAIT);
        if (q == 0) return portrait;
        if (q == 2) return portrait.rotated(2);
        // 横屏（90/270）：用户若手工设过横屏选格就尊重它，否则把竖屏的转过来
        GridMask own = getMask(c, K_MASK_LANDSCAPE);
        return own.isEmpty() ? portrait.rotated(q) : own;
    }

    /**
     * 把归一化矩形转成选格。用于默认值与旧数据迁移。
     *
     * <p>按「格子与矩形的重叠」判定（不是格心），否则 4% 高的窄横带会一个格子都选不上——
     * 详见 {@link GridMask#fromRect}。
     */
    public static GridMask fromRect(NormRect r) {
        return GridMask.fromRect(r);
    }

    // ---------- 范围框（亚格精度的裁剪框，按方向分别保存） ----------

    public static String clipKeyForOrientation(int orientation) {
        return orientation == Configuration.ORIENTATION_LANDSCAPE
                ? K_CLIP_LANDSCAPE : K_CLIP_PORTRAIT;
    }

    /** 读范围框；没设过返回 null（= 不裁剪）。 */
    public static NormRect getClip(Context c, String key) {
        String s = sp(c).getString(key, null);
        if (s == null || s.isEmpty()) return null;
        NormRect r = NormRect.decode(s, null);
        return (r == null || r.isEmpty()) ? null : r;
    }

    public static void setClip(Context c, String key, NormRect clip) {
        sp(c).edit().putString(key,
                (clip == null || clip.isEmpty()) ? "" : clip.clamped().encode()).apply();
    }

    /** 当前方向生效的范围框；本方向没有就沿用另一方向的。 */
    public static NormRect getClipForDisplay(Context c, int rotation) {
        int q = ((rotation % 4) + 4) % 4;
        NormRect portrait = getClip(c, K_CLIP_PORTRAIT);
        if (q == 0) return portrait;
        if (q == 2) return portrait == null ? null : portrait.rotated(2);
        NormRect own = getClip(c, K_CLIP_LANDSCAPE);
        if (own != null) return own;
        return portrait == null ? null : portrait.rotated(q);
    }

    // ---------- 旧版单矩形接口（仅供迁移/兼容） ----------

    public static NormRect getRegion(Context c, String key) {
        NormRect def = K_REGION_LANDSCAPE.equals(key) ? NormRect.empty() : DEFAULT_REGION;
        return NormRect.decode(sp(c).getString(key, null), def);
    }

    public static void setRegion(Context c, String key, NormRect r) {
        sp(c).edit().putString(key, r == null ? NormRect.empty().encode() : r.clamped().encode()).apply();
    }

    // ---------- 鬼触检测（累计档案） ----------

    /** 累计的鬼触热力网格（跨多次检测累加，越用越准）。 */
    public static int[] getGhostGrid(Context c) {
        return GhostDetector.decodeGrid(sp(c).getString(K_GHOST_GRID, null));
    }

    public static void setGhostGrid(Context c, int[] grid) {
        sp(c).edit().putString(K_GHOST_GRID, GhostDetector.encodeGrid(grid)).apply();
    }

    /** 累计的**原始故障点**（归一化坐标），用于在预览里精确显示故障位置。 */
    public static List<float[]> getGhostPoints(Context c) {
        List<float[]> out = new ArrayList<>();
        String s = sp(c).getString(K_GHOST_POINTS, null);
        if (s == null || s.isEmpty()) return out;
        for (String p : s.split(";")) {
            String[] ab = p.split(",");
            if (ab.length != 2) continue;
            try {
                out.add(new float[]{Float.parseFloat(ab[0].trim()), Float.parseFloat(ab[1].trim())});
            } catch (NumberFormatException ignored) {
                // 跳过坏点，不因一个脏数据丢掉全部
            }
        }
        return out;
    }

    public static void addGhostPoints(Context c, List<float[]> pts) {
        if (pts == null || pts.isEmpty()) return;
        List<float[]> all = getGhostPoints(c);
        all.addAll(pts);
        int from = Math.max(0, all.size() - MAX_POINTS);   // 超限丢最早的
        StringBuilder sb = new StringBuilder(all.size() * 14);
        for (int i = from; i < all.size(); i++) {
            if (sb.length() > 0) sb.append(';');
            sb.append(all.get(i)[0]).append(',').append(all.get(i)[1]);
        }
        sp(c).edit().putString(K_GHOST_POINTS, sb.toString()).apply();
    }

    public static void clearGhostData(Context c) {
        sp(c).edit().remove(K_GHOST_GRID).remove(K_GHOST_POINTS).apply();
    }

    public static long getDetectDurationMs(Context c) {
        return sp(c).getLong(K_DETECT_MS, DEFAULT_DETECT_MS);
    }

    public static void setDetectDurationMs(Context c, long ms) {
        sp(c).edit().putLong(K_DETECT_MS, ms).apply();
    }
}
