package com.touchguard.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

/**
 * 在指定屏幕区域上盖「完全透明但会吃掉触摸」的悬浮窗。
 *
 * <p>原理：窗口本身**可触摸**（不设 {@code FLAG_NOT_TOUCHABLE}），落在窗口内的触摸由
 * {@link BlockView#onTouchEvent} 返回 {@code true} 直接消费掉，因此不会传到下面的应用——
 * 鬼触/乱跳到此为止。窗口外的触摸用 {@code FLAG_NOT_TOUCH_MODAL} 正常透传给下层。
 *
 * <p><b>多窗口</b>：屏蔽区域是不规则形状（由 {@link GridMask} 的选格合并成若干矩形），
 * 每个矩形一个窗口。这样「矩形内屏蔽、矩形外透传」是**完全确定**的行为，
 * 不依赖「窗口内未消费的触摸会不会透传」这种未验证的系统行为。
 *
 * <p><b>两种宿主</b>（{@link Host}）：
 * <ul>
 *   <li>普通宿主：Application context + {@code TYPE_APPLICATION_OVERLAY}。
 *       系统设置等持有 {@code HIDE_NON_SYSTEM_OVERLAY_WINDOWS} 的界面会把它**强制隐藏**。</li>
 *   <li>无障碍宿主：{@code AccessibilityService} 的 context + {@code TYPE_ACCESSIBILITY_OVERLAY}。
 *       不受上述策略影响，能盖住设置界面。</li>
 * </ul>
 * 切换宿主时必须**先用旧宿主移除窗口**再重建，否则会留下无主窗口。
 *
 * <p>注意：Android 12 的「不受信任触摸」只拦**穿透**（透明度 &gt; 0.8 的窗口把触摸透给下层）。
 * 我们是主动消费，不涉及穿透，因此不受该限制影响。
 */
public final class OverlayController {

    /** 矩形窗口数量上限：选格太碎时兜底，避免开几十个窗口。 */
    public static final int MAX_WINDOWS = 24;

    /**
     * 窗口宿主：决定「用哪个 WindowManager、挂哪种窗口类型」。
     * 由 {@link BlockerService} 按当前权限与配置挑选。
     */
    public interface Host {
        WindowManager wm();

        int windowType();
    }

    private final Context appCtx;
    /** 普通悬浮窗宿主（始终可用，只要授予了悬浮窗权限）。 */
    private final Host normalHost;

    private Host host;

    private final List<View> views = new ArrayList<>();
    private final List<WindowManager.LayoutParams> params = new ArrayList<>();

    public OverlayController(Context context) {
        this.appCtx = context.getApplicationContext();
        final WindowManager appWm =
                (WindowManager) this.appCtx.getSystemService(Context.WINDOW_SERVICE);
        this.normalHost = new Host() {
            @Override
            public WindowManager wm() {
                return appWm;
            }

            @Override
            public int windowType() {
                return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE;
            }
        };
        this.host = normalHost;
    }

    public Host normalHost() {
        return normalHost;
    }

    /**
     * 切换宿主。若宿主真的变了，**先用旧宿主撤掉所有窗口**，再等下一次 {@link #show} 重建。
     * 直接改字段会让旧窗口失去引用，残留在屏幕上且无法移除。
     */
    public void setHost(Host newHost) {
        Host target = newHost != null ? newHost : normalHost;
        if (target == host) return;
        hide();
        host = target;
    }

    public boolean isAttached() {
        return !views.isEmpty() && views.get(0).getParent() != null;
    }

    /** 当前实际挂着的窗口数（供通知里显示）。 */
    public int windowCount() {
        return views.size();
    }

    /** 当前是否用无障碍窗口（供界面/通知显示状态）。 */
    public boolean isAccessibilityHost() {
        return host != normalHost;
    }

    /** 屏幕真实像素尺寸（含状态栏/导航栏），用于把比例换算成像素。 */
    public int[] screenSize() {
        return ScreenInfo.size(appCtx);
    }

    /** 显示/更新遮罩：每个归一化矩形对应一个吞触摸窗口。空列表等同隐藏。 */
    public void show(List<NormRect> rects, boolean showTint) {
        List<NormRect> list = new ArrayList<>();
        if (rects != null) {
            for (NormRect r : rects) {
                if (r == null) continue;
                NormRect c = r.clamped();
                if (c.isEmpty()) continue;
                list.add(c);
                if (list.size() >= MAX_WINDOWS) break;
            }
        }
        if (list.isEmpty()) {
            hide();
            return;
        }

        int[] size = screenSize();
        int sw = Math.max(1, size[0]);
        int sh = Math.max(1, size[1]);

        // 先把窗口数量对齐到矩形数量
        while (views.size() < list.size()) {
            views.add(new BlockView(appCtx));
            params.add(buildParams());
        }
        while (views.size() > list.size()) {
            int last = views.size() - 1;
            View v = views.remove(last);
            params.remove(last);
            try {
                if (v.getParent() != null) host.wm().removeView(v);
            } catch (Throwable ignored) {
            }
        }

        for (int i = 0; i < list.size(); i++) {
            NormRect r = list.get(i);

            int left = clampInt(Math.round(r.x * sw), 0, Math.max(0, sw - 1));
            int top = clampInt(Math.round(r.y * sh), 0, Math.max(0, sh - 1));
            int width = Math.max(1, Math.round(r.w * sw));
            int height = Math.max(1, Math.round(r.h * sh));
            if (left + width > sw) width = Math.max(1, sw - left);
            if (top + height > sh) height = Math.max(1, sh - top);

            WindowManager.LayoutParams lp = params.get(i);
            lp.x = left;
            lp.y = top;
            lp.width = width;
            lp.height = height;

            View v = views.get(i);
            v.setBackgroundColor(showTint ? 0x33E53935 : Color.TRANSPARENT);

            try {
                if (v.getParent() == null) {
                    host.wm().addView(v, lp);
                } else {
                    host.wm().updateViewLayout(v, lp);
                }
            } catch (Throwable t) {
                // 悬浮窗权限被撤销 / 无障碍服务已断开等情况下会抛异常：
                // 全部撤掉，等下次重试（下一次 refresh 会退回普通宿主重建）。
                hide();
                return;
            }
        }
    }

    public void hide() {
        WindowManager wm;
        try {
            wm = host.wm();
        } catch (Throwable t) {
            wm = null;
        }
        for (View v : views) {
            try {
                if (wm != null && v.getParent() != null) wm.removeView(v);
            } catch (Throwable ignored) {
            }
        }
        views.clear();
        params.clear();
    }

    private WindowManager.LayoutParams buildParams() {
        int type = host.windowType();
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE      // 不抢输入焦点
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL      // 窗口外的触摸照常透传
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN     // 坐标以整屏左上角为原点
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        // 注：曾试过 FLAG_WATCH_OUTSIDE_TOUCH 做「被动监听所有触摸」，实测 Android 12+
        // 会把 ACTION_OUTSIDE 的坐标清零（rawX/rawY 全为 0），只能拿到「有人碰了」拿不到「碰在哪」，
        // 因此放弃该方案，改用 DetectView 的「静置检测」。详见 docs/RESEARCH.md §6。
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                1, 1, type, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.setTitle("TouchGuardBlocker");
        return p;
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** 吞掉落进来的所有触摸——这就是「屏蔽」本身。 */
    private static final class BlockView extends View {
        BlockView(Context c) {
            super(c);
            setClickable(true);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return true;
        }
    }
}
