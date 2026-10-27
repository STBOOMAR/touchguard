package com.touchguard.app;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.util.DisplayMetrics;
import android.view.WindowManager;

/** 取屏幕真实像素尺寸（含状态栏/导航栏），供比例↔像素换算使用。 */
public final class ScreenInfo {

    private ScreenInfo() {
    }

    public static int[] size(Context c) {
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return new int[]{1080, 1920};

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Rect b = wm.getCurrentWindowMetrics().getBounds();
                if (b.width() > 0 && b.height() > 0) {
                    return new int[]{b.width(), b.height()};
                }
            } catch (Throwable ignored) {
                // 部分上下文（如 Application）不支持 WindowMetrics，回退到旧 API。
            }
        }

        DisplayMetrics dm = new DisplayMetrics();
        //noinspection deprecation
        wm.getDefaultDisplay().getRealMetrics(dm);
        if (dm.widthPixels <= 0 || dm.heightPixels <= 0) {
            return new int[]{1080, 1920};
        }
        return new int[]{dm.widthPixels, dm.heightPixels};
    }

    /**
     * 屏幕当前旋转，取值 0/1/2/3，对应 {@code Surface.ROTATION_0/90/180/270}。
     *
     * <p>约定（见 {@code Display#getRotation()} 文档）：返回值是**画面被旋转的角度**，
     * 与设备物理旋转方向**相反**。设备物理逆时针转 90° ⇒ 返回 ROTATION_90
     * （因为画面要顺时针转 90° 来补偿）。
     *
     * <p>为什么需要它：坏区固定在玻璃上，内容转了，屏蔽区要在屏幕坐标里跟着转。
     */
    @SuppressWarnings("deprecation")
    public static int rotation(Context c) {
        WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) return 0;
        try {
            return wm.getDefaultDisplay().getRotation();
        } catch (Throwable t) {
            return 0;
        }
    }
}
