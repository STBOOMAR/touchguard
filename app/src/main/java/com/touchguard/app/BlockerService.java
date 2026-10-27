package com.touchguard.app;

import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Display;

import java.util.List;
import java.util.Locale;

/**
 * 常驻前台服务：持有遮罩窗口，并负责所有「安全关闭」逻辑。
 *
 * <p>遮罩只在以下条件全部满足时才显示：
 * <pre>
 *   Prefs.isEnabled()        // 用户总开关是开的
 *   &amp;&amp; !suppressed         // 没有因为锁屏 / 熄屏而自动暂停
 *   &amp;&amp; !activityVisible    // 本应用设置界面不在前台（否则挡住用户调区域）
 *   &amp;&amp; canDrawOverlays      // 悬浮窗权限还在
 *   &amp;&amp; 当前方向的区域非空
 * </pre>
 */
public class BlockerService extends Service {

    public static final String ACTION_START = "com.touchguard.app.action.START";
    public static final String ACTION_STOP = "com.touchguard.app.action.STOP";
    public static final String ACTION_REFRESH = "com.touchguard.app.action.REFRESH";

    private static final String CHANNEL_ID = "touchguard_status";
    private static final int NOTIF_ID = 1001;

    /** 服务是否在运行（供 Activity 判断要不要发刷新请求）。 */
    private static volatile boolean running = false;
    /** 本应用设置界面是否在前台（静态，避免为「隐藏遮罩」而把服务拉起来）。 */
    private static volatile boolean activityVisible = false;

    private OverlayController overlay;
    /** 因锁屏 / 熄屏而临时暂停（不改变用户开关）。 */
    private volatile boolean suppressed = false;
    private boolean receiverRegistered = false;

    private DisplayManager displayManager;
    private DisplayManager.DisplayListener displayListener;
    /** 上一次已按之重算过遮罩的屏幕旋转角，用于旋转过程中的回调去重。 */
    private int lastRotation = Integer.MIN_VALUE;

    // ---------------- 对外静态入口 ----------------

    public static boolean isRunning() {
        return running;
    }

    public static void setActivityVisible(boolean visible) {
        activityVisible = visible;
    }

    /** 打开屏蔽：置开关并启动服务。 */
    public static void enable(Context c) {
        Prefs.setEnabled(c, true);
        start(c);
    }

    /** 关闭屏蔽：置开关并停止服务（连通知一起撤掉）。 */
    public static void disable(Context c) {
        Prefs.setEnabled(c, false);
        // 服务没在跑就不必（也不该）去 startService——Android 8+ 后台起服务会被拦。
        if (!running) return;
        try {
            c.startService(new Intent(c, BlockerService.class).setAction(ACTION_STOP));
        } catch (Throwable ignored) {
        }
    }

    public static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, BlockerService.class).setAction(ACTION_START));
        } catch (Throwable t) {
            try {
                c.startService(new Intent(c, BlockerService.class).setAction(ACTION_START));
            } catch (Throwable ignored) {
            }
        }
    }

    /** 通知正在运行的服务「配置变了，重算一次遮罩」。 */
    public static void requestRefresh(Context c) {
        if (!running) return;
        try {
            c.startService(new Intent(c, BlockerService.class).setAction(ACTION_REFRESH));
        } catch (Throwable ignored) {
        }
    }

    // ---------------- 生命周期 ----------------

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        overlay = new OverlayController(this);
        createChannel();
        goForeground();
        registerScreenReceiver();
        registerDisplayListener();
        refreshOverlay();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;

        if (ACTION_STOP.equals(action)) {
            Prefs.setEnabled(this, false);
            stopSelf();
            return START_NOT_STICKY;
        }

        // 被系统以 START_STICKY 重启（intent 为 null）且用户已关闭 → 直接退出
        if (intent == null && !Prefs.isEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }

        goForeground();
        refreshOverlay();
        return START_STICKY;
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 旋转 / 改显示大小：换成对应方向的区域并重算像素。
        // ⚠️ 这条回调**只在 orientation 真的变化时才来**（portrait ↔ landscape）；
        // 「横屏 90° 转到横屏 270°」orientation 不变，它不会触发 —— 那一路由
        // registerDisplayListener() 兜底。
        refreshOverlay();
    }

    @Override
    public void onDestroy() {
        running = false;
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
        if (overlay != null) overlay.hide();
        unregisterDisplayListener();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ---------------- 内部逻辑 ----------------

    /**
     * 监听屏幕旋转。
     *
     * <p>⭐ **不能只靠 {@link #onConfigurationChanged}**：竖屏↔横屏会让
     * {@code Configuration.orientation} 变化，所以能收到回调；但**横屏 90° 转到横屏 270°**
     * （手机顶部从屏幕左侧换到右侧）时 orientation 仍然是 landscape，
     * **Configuration 根本没变**，回调不会来 —— 遮罩就会停在按旧方向算出的位置（实测踩过）。
     * {@code onDisplayChanged} 对任何旋转变化都会回调，才是可靠信号。
     */
    private void registerDisplayListener() {
        try {
            displayManager = (DisplayManager) getSystemService(Context.DISPLAY_SERVICE);
            if (displayManager == null) return;
            displayListener = new DisplayManager.DisplayListener() {
                @Override
                public void onDisplayAdded(int displayId) {
                }

                @Override
                public void onDisplayRemoved(int displayId) {
                }

                @Override
                public void onDisplayChanged(int displayId) {
                    if (displayId != Display.DEFAULT_DISPLAY) return;
                    int rot = ScreenInfo.rotation(BlockerService.this);
                    if (rot == lastRotation) return;   // 旋转过程中会连续回调，去重
                    lastRotation = rot;
                    refreshOverlay();
                }
            };
            displayManager.registerDisplayListener(displayListener, new Handler(Looper.getMainLooper()));
        } catch (Throwable ignored) {
            displayListener = null;
        }
    }

    private void unregisterDisplayListener() {
        if (displayManager != null && displayListener != null) {
            try {
                displayManager.unregisterDisplayListener(displayListener);
            } catch (Throwable ignored) {
            }
        }
        displayListener = null;
    }

    private void refreshOverlay() {
        if (overlay == null) return;

        boolean shouldShow = Prefs.isEnabled(this)
                && !suppressed
                && !activityVisible
                && Settings.canDrawOverlays(this);

        if (!shouldShow) {
            overlay.hide();
            updateNotification();
            return;
        }

        int rot = ScreenInfo.rotation(this);
        lastRotation = rot;
        // ⭐ 选宿主：系统设置 / 安装器 / 权限页持有 HIDE_NON_SYSTEM_OVERLAY_WINDOWS，
        // 会把 TYPE_APPLICATION_OVERLAY 强制隐藏（实测 mForceHideNonSystemOverlayWindow=true）。
        // 用户开了「覆盖系统设置界面」且无障碍服务已连接时，换成无障碍窗口才盖得住。
        // ⚠️ 无障碍没连上就自动退回普通悬浮窗——绝不能因为无障碍掉了就没有遮罩。
        OverlayController.Host a11yHost =
                Prefs.isA11yOverlay(this) && TouchGuardAccessibilityService.isConnected()
                        ? TouchGuardAccessibilityService.host() : null;
        overlay.setHost(a11yHost);
        // ⭐ 坏区是**玻璃上固定的一块**：屏幕内容转了，坏区在屏幕坐标里的位置也跟着转。
        // 所以这里必须用「按当前显示旋转角转过去」的选格，否则横屏时屏蔽带会留在原处、
        // 完全盖不到坏区（用户实测反馈「屏蔽区域随着内容显示方向旋转」）。
        GridMask mask = Prefs.getMaskForDisplay(this, rot);
        // 范围框同样要跟着转，否则横屏时它会把选格裁到错误的位置。
        NormRect clip = Prefs.getClipForDisplay(this, rot);
        // 选格 → 若干矩形 → 每个矩形一个吞触摸窗口。
        // coarsenTo 是兜底：选得太碎时会分解出几十个矩形，超出窗口上限就会有一部分加不上，
        // 表现为「明明选了却还被抢」。这里先把碎格自动长胖成几块连通区域。
        List<NormRect> rects = mask.coarsenTo(OverlayController.MAX_WINDOWS, 3).toRects(clip);
        overlay.show(rects, Prefs.isShowTint(this));
        updateNotification();
    }

    private boolean isKeyguardLocked() {
        KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    private void registerScreenReceiver() {
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screenReceiver, f);
        receiverRegistered = true;
    }

    /**
     * 锁屏 / 熄屏安全逻辑（核心诉求：绝不能因为遮罩盖住解锁界面而解不开锁）：
     * <ul>
     *   <li>熄屏 → 立刻撤掉遮罩</li>
     *   <li>亮屏 → 若已不在锁屏态则恢复；否则等解锁</li>
     *   <li>解锁完成 → 恢复遮罩</li>
     * </ul>
     * 用户关掉「锁屏时自动暂停」时不做这些处理。
     */
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (a == null) return;
            if (!Prefs.isAutoPauseOnLock(BlockerService.this)) return;

            if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                suppressed = true;
                refreshOverlay();
            } else if (Intent.ACTION_SCREEN_ON.equals(a)) {
                if (!isKeyguardLocked()) {
                    suppressed = false;
                    refreshOverlay();
                }
            } else if (Intent.ACTION_USER_PRESENT.equals(a)) {
                suppressed = false;
                refreshOverlay();
            }
        }
    };

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW);
        ch.setDescription(getString(R.string.notif_channel_desc));
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private void goForeground() {
        Notification n = buildNotification();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification());
    }

    private Notification buildNotification() {
        boolean on = Prefs.isEnabled(this) && !suppressed && !activityVisible;

        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        PendingIntent stopPi = PendingIntent.getService(
                this, 1,
                new Intent(this, BlockerService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Action stopAction = new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_tile),
                getString(R.string.action_stop),
                stopPi).build();

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle(getString(on ? R.string.notif_title_on : R.string.notif_title_paused))
                .setContentText(describeRegion())
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(contentPi)
                .addAction(stopAction)
                .build();
    }

    private String describeRegion() {
        int rot = ScreenInfo.rotation(this);
        GridMask m = Prefs.getMaskForDisplay(this, rot);
        if (m.isEmpty()) return "未设置屏蔽区域";
        NormRect clip = Prefs.getClipForDisplay(this, rot);
        int windows = Math.min(m.toRects(clip).size(), OverlayController.MAX_WINDOWS);
        String dir = (rot == 1 || rot == 3) ? "横屏" : "竖屏";
        return String.format(Locale.US, "%s 已选 %d 格 · %d 个屏蔽块%s",
                dir, m.count(), windows, clip == null ? "" : " · 含范围框");
    }
}
