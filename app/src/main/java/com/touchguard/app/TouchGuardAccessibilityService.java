package com.touchguard.app;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

/**
 * 只为一个目的存在的无障碍服务：**让屏蔽窗口能盖住「系统设置」这类界面**。
 *
 * <p>背景（真机实测）：系统设置、安装器、权限管理页等持有
 * {@code android.permission.HIDE_NON_SYSTEM_OVERLAY_WINDOWS}，一旦它们在前台，
 * WindowManager 会把所有第三方 {@code TYPE_APPLICATION_OVERLAY} 窗口**强制隐藏**
 * （{@code WindowState.mForceHideNonSystemOverlayWindow=true}），
 * 于是「设置里屏蔽不生效」。该策略只匹配 {@code TYPE_APPLICATION_OVERLAY}，
 * 无障碍服务添加的 {@code TYPE_ACCESSIBILITY_OVERLAY} 不在其列，层级也远高于普通界面。
 *
 * <p>⚠️ 本服务**不读屏、不代操作**：{@code canRetrieveWindowContent=false}，
 * 只在窗口状态变化时看一眼包名/类名（用于可选的通知栏自动收起），不取任何界面内容。
 */
public final class TouchGuardAccessibilityService extends AccessibilityService
        implements OverlayController.Host {

    /** 已连接的服务实例；为 null 表示无障碍未开启 / 已断开。 */
    private static volatile TouchGuardAccessibilityService instance;

    public static boolean isConnected() {
        return instance != null;
    }

    /** 供 {@link OverlayController} 使用的宿主；未连接时返回 null。 */
    public static OverlayController.Host host() {
        return instance;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        // 让正在运行的屏蔽服务换用无障碍窗口重挂一遍。
        BlockerService.requestRefresh(this);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        // 用户关掉无障碍：先清实例，再让屏蔽服务退回普通悬浮窗——
        // ⭐ 绝不能因为无障碍掉了就没有遮罩。
        instance = null;
        BlockerService.requestRefresh(this);
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        if (!Prefs.isAutoCollapseShade(this)) return;

        CharSequence pkg = event.getPackageName();
        if (pkg == null || !"com.android.systemui".contentEquals(pkg)) return;

        // 通知栏层级（实测 mBaseLayer=171000）高于任何第三方窗口，盖不住，
        // 只能「展开就收」。仅在用户显式开启该选项时生效——否则会干扰正常下拉。
        CharSequence cls = event.getClassName();
        String name = cls == null ? "" : cls.toString();
        if (name.contains("NotificationShade")) {
            collapseShade();
        }
    }

    private void collapseShade() {
        // ⚠️ 不能用 StatusBarManager.collapsePanels()：那是 @hide/@SystemApi，
        // 不在公开 SDK 里，反射调用在 Android 9+ 会被 hidden-API 限制拦掉。
        // 无障碍自带的 GLOBAL_ACTION_BACK 在通知栏展开时等价于「收起」——这是公开 API。
        // 代价：若误判（通知栏其实没开），BACK 会退掉当前页面，所以调用前必须确认状态。
        try {
            performGlobalAction(GLOBAL_ACTION_BACK);
        } catch (Throwable ignored) {
            // 部分 ROM 禁用了该动作：静默跳过。
        }
    }

    @Override
    public void onInterrupt() {
        // 不需要中断处理。
    }

    // ---------------- OverlayController.Host ----------------

    @Override
    public WindowManager wm() {
        // ⭐ 必须是无障碍服务自己的 WindowManager：TYPE_ACCESSIBILITY_OVERLAY
        // 只认无障碍服务的窗口令牌，用 Application context 添加会被系统拒绝。
        return getSystemService(WindowManager.class);
    }

    @Override
    public int windowType() {
        return WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY;
    }
}
