package com.touchguard.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.Locale;

/** 设置界面：权限引导、总开关、坏区编辑（全屏 1:1 选格）、自动检测、选项、后台保活。 */
public class MainActivity extends Activity {

    private static final int REQ_OVERLAY = 100;
    private static final int REQ_NOTIF = 101;

    private Switch swEnable;
    private Switch swAutoPause;
    private Switch swTint;
    private Switch swBoot;
    /** 用无障碍窗口挂遮罩（能盖住系统设置等强制隐藏第三方悬浮窗的界面）。 */
    private Switch swA11y;
    /** 通知栏展开时自动收起。 */
    private Switch swCollapseShade;

    private Button btnGrant;
    private Button btnBattery;
    private Button btnOpenEditor;
    private Button btnUnlock;
    private Button btnA11ySettings;

    private TextView tvPermission;
    private TextView tvStatus;
    private TextView tvBattery;
    private TextView tvMaskInfo;
    private TextView tvDetectStats;
    private TextView tvLock;
    private TextView tvA11y;

    private DetectView detectView;
    private WindowManager detectWm;

    private MaskEditorOverlay maskEditor;
    private WindowManager editorWm;

    private String maskKey;
    private String clipKey;
    private GridMask mask = GridMask.empty();
    private NormRect clip;

    /** 打开界面时的快照，供「撤销」一键回到这里。 */
    private GridMask sessionMask;
    private NormRect sessionClip;

    /** 检测建议的选格（在选格模式里以蓝色虚线提示）。 */
    private GridMask suggested;

    /**
     * 编辑锁：默认**锁住**所有会改配置的控件。
     *
     * <p>为什么必须默认锁：坏区在屏幕中部，而设置页里「外扩/内缩/清空/开始检测」这些按钮
     * 就摊在屏幕中间——用户一进软件，鬼触随手一点就把调好的区域改烂了（用户实测反馈过）。
     * 锁栏固定在屏幕最顶端（安全区），必须**长按**才解锁；长按需要持续按压数百毫秒，
     * 鬼触的「瞬点」几乎不可能触发。
     */
    private boolean locked = true;

    /** 已收到解锁请求、等用户点一下确认。 */
    private boolean unlockPending = false;

    /** 解锁确认超时后自动收回，避免「确认」状态一直挂着被鬼触捡漏。 */
    private final Runnable cancelUnlock = () -> {
        unlockPending = false;
        if (locked) setLocked(true);
    };

    /**
     * 锁定时**变暗且拒绝执行**的控件。
     *
     * <p>只含两类：① 会改坏区配置的（选格 / 外扩 / 内缩 / 清空 / 删范围框）；
     * ② 会盖住全屏的（开始检测 / 重选 / 清数据）。
     *
     * <p>⚠️ **开关一律不在此列**。尤其是总开关「启用屏蔽」——它是安全阀：
     * 锁屏解不开、或者用户只想先关掉时，唯一能自救的地方就是它。
     * 把它也锁上等于把用户关在坏屏里（v1.3.1 就犯了这个错，用户反馈「屏蔽开关功能没了」）。
     */
    private static final int[] LOCKED_IDS = {
            R.id.btnOpenEditor, R.id.btnExpand, R.id.btnShrink,
            R.id.btnUndo, R.id.btnClearMask, R.id.btnDropClip,
            R.id.btnDetect, R.id.btnDetectSuggest, R.id.btnDetectClear,
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    /** 正在把配置回填到控件上（此时忽略 OnCheckedChange 回调，避免误触发副作用）。 */
    private boolean bindingUi = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        applyWindowInsets();

        int orientation = getResources().getConfiguration().orientation;
        maskKey = Prefs.maskKeyForOrientation(orientation);
        clipKey = Prefs.clipKeyForOrientation(orientation);

        swEnable = findViewById(R.id.swEnable);
        swAutoPause = findViewById(R.id.swAutoPause);
        swTint = findViewById(R.id.swTint);
        swBoot = findViewById(R.id.swBoot);
        swA11y = findViewById(R.id.swA11y);
        swCollapseShade = findViewById(R.id.swCollapseShade);
        btnGrant = findViewById(R.id.btnGrant);
        btnBattery = findViewById(R.id.btnBattery);
        btnOpenEditor = findViewById(R.id.btnOpenEditor);
        btnA11ySettings = findViewById(R.id.btnA11ySettings);
        tvPermission = findViewById(R.id.tvPermission);
        tvStatus = findViewById(R.id.tvStatus);
        tvBattery = findViewById(R.id.tvBattery);
        tvMaskInfo = findViewById(R.id.tvMaskInfo);
        tvDetectStats = findViewById(R.id.tvDetectStats);
        tvLock = findViewById(R.id.tvLock);
        tvA11y = findViewById(R.id.tvA11y);
        btnUnlock = findViewById(R.id.btnUnlock);

        // ---- 编辑锁：默认锁住；长按「请求解锁」→ 再点一下「确认」才真的解锁 ----
        // 两道关是刻意的：坏屏的鬼触有时是**持续按住**（不是瞬点），
        // 单靠长按有可能被一个卡住的触点蒙过去。要求「长按 + 抬手后再点一次」，
        // 两个动作必须跨越一次抬手，随机鬼触几乎不可能凑齐。
        btnUnlock.setOnLongClickListener(v -> {
            if (locked && !unlockPending) {
                unlockPending = true;
                btnUnlock.setText("点此确认解锁");
                tvLock.setText("⚠️ 已收到解锁请求 · 请点右侧按钮确认（5 秒内）");
                ui.removeCallbacks(cancelUnlock);
                ui.postDelayed(cancelUnlock, 5000);
            }
            return true;
        });
        btnUnlock.setOnClickListener(v -> {
            ui.removeCallbacks(cancelUnlock);
            if (unlockPending) {
                unlockPending = false;
                setLocked(false);
                toast("已解锁。改完请点「点此重锁」");
            } else if (locked) {
                toast("长按这个按钮才能解锁（防止鬼触改乱配置）");
            } else {
                setLocked(true);
                toast("已重新锁定");
            }
        });
        setLocked(true);

        mask = Prefs.getMask(this, maskKey);
        clip = Prefs.getClip(this, clipKey);
        sessionMask = mask.copy();
        sessionClip = clip == null ? null : clip.copy();

        // ---- 全屏 1:1 选格 ----
        btnOpenEditor.setOnClickListener(v -> openMaskEditor());
        findViewById(R.id.btnExpand).setOnClickListener(v -> nudge(+1));
        findViewById(R.id.btnShrink).setOnClickListener(v -> nudge(-1));
        findViewById(R.id.btnUndo).setOnClickListener(v -> revertToSession());
        findViewById(R.id.btnClearMask).setOnClickListener(v -> clearAll());
        findViewById(R.id.btnDropClip).setOnClickListener(v -> dropClip());

        // ---- 自动检测坏区 ----
        findViewById(R.id.btnDetect).setOnClickListener(v -> startDetect());
        findViewById(R.id.btnDetectSuggest).setOnClickListener(v -> suggestFromAccumulated());
        findViewById(R.id.btnDetectClear).setOnClickListener(v -> clearDetectData());

        // ---- 权限 ----
        btnGrant.setOnClickListener(v -> requestOverlayPermission());
        btnBattery.setOnClickListener(v -> requestIgnoreBatteryOptimizations());

        // ---- 总开关 ----
        swEnable.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (isChecked) {
                if (!Settings.canDrawOverlays(this)) {
                    buttonView.setChecked(false);
                    toast("请先授予「显示在其他应用上层」权限");
                    requestOverlayPermission();
                    return;
                }
                BlockerService.enable(this);
            } else {
                BlockerService.disable(this);
            }
            tvStatus.postDelayed(this::refreshStatus, 150);
        });

        // ---- 选项 ----
        swAutoPause.setOnCheckedChangeListener((b, v) -> {
            Prefs.setAutoPauseOnLock(this, v);
            BlockerService.requestRefresh(this);
        });
        swTint.setOnCheckedChangeListener((b, v) -> {
            Prefs.setShowTint(this, v);
            BlockerService.requestRefresh(this);
        });
        swBoot.setOnCheckedChangeListener((b, v) -> Prefs.setBootAutostart(this, v));

        // ---- 无障碍增强（覆盖系统设置界面） ----
        swA11y.setOnCheckedChangeListener((b, v) -> {
            if (bindingUi) return;
            Prefs.setA11yOverlay(this, v);
            BlockerService.requestRefresh(this);
            if (v && !TouchGuardAccessibilityService.isConnected()) {
                // 意图已记下，但服务没连上：直接带去开启，别让用户以为已经生效。
                toast("还差一步：在「无障碍」里开启「触控卫士 · 覆盖设置界面」");
                openAccessibilitySettings();
            }
            refreshA11yUi();
        });
        btnA11ySettings.setOnClickListener(v -> openAccessibilitySettings());

        swCollapseShade.setOnCheckedChangeListener((b, v) -> {
            if (bindingUi) return;
            Prefs.setAutoCollapseShade(this, v);
        });

        requestNotificationPermissionIfNeeded();

        if (Prefs.isEnabled(this)) {
            BlockerService.start(this);
        }

        updateMaskInfo();
    }

    @Override
    protected void onResume() {
        super.onResume();
        BlockerService.setActivityVisible(true);
        BlockerService.requestRefresh(this);
        refreshPermissionUi();
        refreshOptionUi();
        refreshBatteryUi();
        refreshStatus();
        refreshDetectStats();
        // 每次回到界面都重取一遍快照，「撤销」= 回到这次进来时的状态
        mask = Prefs.getMask(this, maskKey);
        clip = Prefs.getClip(this, clipKey);
        sessionMask = mask.copy();
        sessionClip = clip == null ? null : clip.copy();
        updateMaskInfo();
    }

    @Override
    protected void onPause() {
        // 切走时立刻撤掉检测遮罩与选格覆盖层，别把用户锁在覆盖层里。
        if (detectView != null) detectView.cancel();
        dismissMaskEditor();
        // 离开界面就自动重新上锁：解锁只是为了「当下改一次」，
        // 不该一直敞着口子等鬼触回来乱按。
        ui.removeCallbacks(cancelUnlock);
        unlockPending = false;
        setLocked(true);
        BlockerService.setActivityVisible(false);
        BlockerService.requestRefresh(this);
        super.onPause();
    }

    // ---------------- 状态栏 / 导航栏遮挡修复 ----------------

    /**
     * Android 15+（targetSdk 35+）强制 edge-to-edge，内容会一直画到状态栏底下，
     * 顶部的锁栏和功能键就会被系统状态栏压住。
     *
     * <p>这里手动把系统栏的 insets 变成根布局的 padding，把内容挤回安全区。
     * 低版本机型系统本来就会自动避让，此时 insets 为 0，加 0 的 padding 不会重复缩进。
     */
    private void applyWindowInsets() {
        View root = findViewById(R.id.root);
        if (root == null) return;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                int[] sb = InsetsCompat.systemBars(insets);
                l = sb[0];
                t = sb[1];
                r = sb[2];
                b = sb[3];
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, b);
            return insets;
        });
        root.requestApplyInsets();
    }

    /** API 30+ 的 insets 读取。单独放一个类里，避免低版本机型加载到不存在的类。 */
    private static final class InsetsCompat {
        static int[] systemBars(WindowInsets insets) {
            Insets b = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout());
            return new int[]{b.left, b.top, b.right, b.bottom};
        }
    }

    // ---------------- 选格（全屏 1:1 覆盖层） ----------------

    private void openMaskEditor() {
        if (!requireUnlocked()) return;
        if (maskEditor != null) return;
        if (!Settings.canDrawOverlays(this)) {
            toast("请先授予悬浮窗权限");
            requestOverlayPermission();
            return;
        }
        editorWm = (WindowManager) getSystemService(WINDOW_SERVICE);
        try {
            maskEditor = MaskEditorOverlay.show(this, editorWm, ScreenInfo.size(this),
                    mask, clip, suggested, Prefs.getGhostPoints(this),
                    new MaskEditorOverlay.Callback() {
                        @Override
                        public void onChange(GridMask m, NormRect c) {
                            mask = m;
                            clip = c;
                            Prefs.setMask(MainActivity.this, maskKey, mask);
                            Prefs.setClip(MainActivity.this, clipKey, clip);
                            updateMaskInfo();
                            BlockerService.requestRefresh(MainActivity.this);
                        }

                        @Override
                        public void onDone() {
                            dismissMaskEditor();
                            updateMaskInfo();
                            BlockerService.requestRefresh(MainActivity.this);
                        }
                    });
        } catch (Throwable t) {
            maskEditor = null;
            toast("无法打开选格界面（" + t.getClass().getSimpleName() + "）");
        }
    }

    private void dismissMaskEditor() {
        if (maskEditor == null) return;
        try {
            if (maskEditor.getParent() != null) editorWm.removeView(maskEditor);
        } catch (Throwable ignored) {
        }
        maskEditor = null;
    }

    /** 四边同时外扩（d&gt;0）或内缩（d&lt;0）n 圈。 */
    private void nudge(int n) {
        if (!requireUnlocked()) return;
        if (mask.isEmpty()) {
            toast("还没选格。点上面的大按钮进全屏选格界面，或用「开始检测」自动生成");
            return;
        }
        GridMask next = n > 0 ? mask.expand(n) : mask.shrink(n);
        if (next.isEmpty()) {
            toast("再缩就空了，已保持原样");
            return;
        }
        applyMask(next, clip);
        toast(n > 0 ? "已外扩一圈（屏蔽不彻底就多按几次）" : "已内缩一圈");
    }

    private void revertToSession() {
        if (!requireUnlocked()) return;
        applyMask(sessionMask == null ? GridMask.empty() : sessionMask.copy(),
                sessionClip == null ? null : sessionClip.copy());
        toast("已恢复到进入本界面时的状态");
    }

    private void clearAll() {
        if (!requireUnlocked()) return;
        applyMask(GridMask.empty(), null);
        toast("已清空选格与范围框");
    }

    private void dropClip() {
        if (!requireUnlocked()) return;
        if (clip == null) {
            toast("当前没有范围框");
            return;
        }
        applyMask(mask, null);
        toast("已删除范围框（屏蔽范围恢复为全部选格）");
    }

    private void applyMask(GridMask m, NormRect c) {
        mask = (m == null ? GridMask.empty() : m.copy());
        clip = (c == null || c.isEmpty()) ? null : c.clamped();
        Prefs.setMask(this, maskKey, mask);
        Prefs.setClip(this, clipKey, clip);
        updateMaskInfo();
        BlockerService.requestRefresh(this);
    }

    private void updateMaskInfo() {
        if (tvMaskInfo == null) return;
        if (mask.isEmpty()) {
            tvMaskInfo.setText("当前未选择任何格子 → 屏蔽不会生效。");
            return;
        }
        GridMask eff = mask.coarsenTo(OverlayController.MAX_WINDOWS, 3);
        int windows = eff.toRects(clip).size();
        StringBuilder sb = new StringBuilder();
        sb.append(mask.describe());
        if (clip != null) {
            sb.append(String.format(Locale.US, "\n范围框：左 %.0f%% 上 %.0f%% 宽 %.0f%% 高 %.0f%%（最终屏蔽区 = 选格 ∩ 范围框）",
                    clip.x * 100, clip.y * 100, clip.w * 100, clip.h * 100));
        }
        sb.append(String.format(Locale.US, "\n→ 实际生成 %d 个屏蔽块（上限 %d）", windows, OverlayController.MAX_WINDOWS));
        if (windows == 0) {
            sb.append("\n⚠️ 一个屏蔽块都没有：范围框可能把选格全裁掉了，点「删范围框」看看。");
        } else if (windows > OverlayController.MAX_WINDOWS) {
            sb.append("\n⚠️ 选得太碎，超上限的部分加不上。点「外扩一圈」几次把碎格连起来。");
        } else if (!eff.equalsMask(mask)) {
            sb.append("\n（已自动把碎格连成整块，实际屏蔽略大于选中范围）");
        }
        tvMaskInfo.setText(sb.toString());
    }

    // ---------------- 编辑锁 ----------------

    /**
     * 切换编辑锁。锁定时把 {@link #LOCKED_IDS} 里的控件变暗（而不是隐藏），
     * 这样布局不会跳动，用户也能看清「有哪些功能、只是现在锁着」。
     *
     * <p>刻意**不调用 {@code setEnabled(false)}**：禁用后点它毫无反应，
     * 用户会以为「这个功能没了」（v1.3.1 的真实反馈）。保持可点、在动作里拦截，
     * 才能弹出一句「已锁定，先长按解锁」，把状态说清楚。
     */
    private void setLocked(boolean v) {
        locked = v;
        if (btnUnlock != null) btnUnlock.setText(v ? "长按解锁" : "点此重锁");
        if (tvLock != null) {
            tvLock.setText(v
                    ? "🔒 已锁定（防鬼触改乱坏区配置）"
                    : "🔓 已解锁，可以改坏区了 · 改完点「点此重锁」");
        }
        for (int id : LOCKED_IDS) {
            View x = findViewById(id);
            if (x == null) continue;
            x.setAlpha(v ? 0.4f : 1f);
        }
    }

    /** 锁定时拦截「会改坏区配置」的动作，并给一句人话提示。 */
    private boolean requireUnlocked() {
        if (!locked) return true;
        toast("已锁定：长按顶部「长按解锁」按钮解锁后才能改坏区");
        return false;
    }

    // ---------------- 状态刷新 ----------------

    private void refreshPermissionUi() {
        boolean ok = Settings.canDrawOverlays(this);
        if (ok) {
            tvPermission.setText("✅ 已获得悬浮窗权限");
            btnGrant.setVisibility(View.GONE);
        } else {
            tvPermission.setText("❌ 未获得悬浮窗权限，屏蔽无法生效");
            btnGrant.setVisibility(View.VISIBLE);
        }
    }

    private void refreshOptionUi() {
        swEnable.setChecked(Prefs.isEnabled(this));
        // ⭐ 回填控件状态时会触发 OnCheckedChangeListener（CompoundButton.setChecked 也会回调），
        // 而 swA11y 的回调里有「跳无障碍设置」这类副作用，必须屏蔽掉这轮回填。
        bindingUi = true;
        try {
            swAutoPause.setChecked(Prefs.isAutoPauseOnLock(this));
            swTint.setChecked(Prefs.isShowTint(this));
            swBoot.setChecked(Prefs.isBootAutostart(this));
            swA11y.setChecked(Prefs.isA11yOverlay(this));
            swCollapseShade.setChecked(Prefs.isAutoCollapseShade(this));
        } finally {
            bindingUi = false;
        }
        refreshA11yUi();
    }

    /**
     * 无障碍相关状态：开关是「用户意图」，真正生效还要求服务已连接。
     * 两者分开显示——否则用户以为开了、其实系统没连上，又变成「屏蔽不生效」。
     */
    private void refreshA11yUi() {
        boolean want = Prefs.isA11yOverlay(this);
        boolean connected = TouchGuardAccessibilityService.isConnected();
        if (connected) {
            tvA11y.setText("✅ 无障碍已连接：系统设置、安装器、权限页也能屏蔽。");
            btnA11ySettings.setVisibility(View.GONE);
        } else if (want) {
            tvA11y.setText("⚠️ 开关已打开，但无障碍服务未连接 → 目前仍用普通悬浮窗，设置界面盖不住。点下面按钮去开启。");
            btnA11ySettings.setVisibility(View.VISIBLE);
        } else {
            tvA11y.setText("关闭时用普通悬浮窗：系统设置 / 安装器 / 权限页会强制隐藏它（Android 防覆盖攻击策略），那些界面屏蔽不了。");
            btnA11ySettings.setVisibility(View.GONE);
        }
    }

    private void openAccessibilitySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            toast("打不开无障碍设置，请手动到「设置 → 无障碍」里找「触控卫士」");
        }
    }

    private void refreshBatteryUi() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean ignored = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        tvBattery.setText(ignored
                ? "✅ 已加入电池优化白名单"
                : "⚠️ 未加入白名单：部分机型（小米/华为/OPPO 等）可能锁屏一段时间后杀掉后台。建议点上面的按钮。");
    }

    private void refreshStatus() {
        boolean enabled = Prefs.isEnabled(this);
        boolean running = BlockerService.isRunning();
        if (!enabled) {
            tvStatus.setText("当前状态：已关闭");
        } else if (!Settings.canDrawOverlays(this)) {
            tvStatus.setText("当前状态：已开启，但缺少悬浮窗权限");
        } else if (running) {
            tvStatus.setText("当前状态：屏蔽运行中（锁屏/熄屏时会自动暂停）");
        } else {
            tvStatus.setText("当前状态：已开启（服务可能被系统限制，稍后自动恢复）");
        }
    }

    // ---------------- 自动检测坏区（静置法） ----------------

    private void startDetect() {
        if (!requireUnlocked()) return;
        if (detectView != null) return;
        if (!Settings.canDrawOverlays(this)) {
            toast("请先授予悬浮窗权限");
            requestOverlayPermission();
            return;
        }

        detectWm = (WindowManager) getSystemService(WINDOW_SERVICE);
        int[] size = ScreenInfo.size(this);

        final DetectView v = new DetectView(this, Prefs.getDetectDurationMs(this));
        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                size[0], size[1], type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;

        v.setCallback((points, aborted) -> {
            removeDetectOverlay();
            onDetectFinished(points, aborted);
        });

        detectView = v;
        try {
            detectWm.addView(v, lp);
        } catch (Throwable t) {
            detectView = null;
            toast("无法显示检测遮罩（" + t.getClass().getSimpleName() + "）");
            return;
        }

        tvDetectStats.setText("检测中… 请把手指拿开，别碰屏幕");
    }

    private void removeDetectOverlay() {
        if (detectView != null) {
            try {
                if (detectView.getParent() != null) detectWm.removeView(detectView);
            } catch (Throwable ignored) {
            }
            detectView = null;
        }
    }

    private void onDetectFinished(List<float[]> points, boolean aborted) {
        if (aborted) {
            toast("已停止检测");
            refreshDetectStats();
            return;
        }
        if (points.isEmpty()) {
            toast("这段时间没检测到任何触摸——说明坏区没犯病。可以再测一轮，多攒几次。");
            refreshDetectStats();
            return;
        }

        // ① 原始故障点：存下来，在选格界面里以红点精确显示
        Prefs.addGhostPoints(this, points);

        // ② 热力网格：累计，用于归纳出「哪些格子有故障点」
        int[] grid = Prefs.getGhostGrid(this);
        GhostDetector.addPoints(grid, points);
        Prefs.setGhostGrid(this, grid);

        // ③ 建议选格 = 所有包含故障点的格子
        suggested = GridMask.fromHeat(grid, GhostDetector.COLS, GhostDetector.ROWS, 1);

        refreshDetectStats();
        offerSuggested(points.size(), grid);
    }

    private void suggestFromAccumulated() {
        if (!requireUnlocked()) return;
        int[] grid = Prefs.getGhostGrid(this);
        if (GhostDetector.gridTotal(grid) == 0) {
            toast("还没有累计数据，先跑一次检测。");
            return;
        }
        suggested = GridMask.fromHeat(grid, GhostDetector.COLS, GhostDetector.ROWS, 1);
        refreshDetectStats();
        offerSuggested(0, grid);
    }

    private void clearDetectData() {
        if (!requireUnlocked()) return;
        new AlertDialog.Builder(this)
                .setTitle("清空检测数据")
                .setMessage("会清掉累计的异常触摸记录与已保存的故障点（不影响已选好的屏蔽格子）。")
                .setPositiveButton("清空", (d, w) -> {
                    Prefs.clearGhostData(this);
                    suggested = null;
                    refreshDetectStats();
                    toast("已清空");
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 弹窗让用户决定要不要把「建议选格」变成真的屏蔽范围。 */
    private void offerSuggested(int newPoints, int[] grid) {
        if (suggested == null || suggested.isEmpty()) {
            toast("捕获到触摸，但还很零散，不足以定位。多测几轮会更准。");
            return;
        }
        final GridMask exact = suggested.copy();
        final GridMask padded = suggested.expand(1);

        int total = GhostDetector.gridTotal(grid);
        String msg = String.format(Locale.US,
                "%s累计异常触摸 %d 次，落在 %d 个格子里（%s）。\n\n"
                        + "采用后可以点「打开全屏选格」进去微调：里面能拖范围框，"
                        + "精确缩小屏蔽范围。\n\n采用哪种？",
                newPoints > 0 ? "本轮捕获 " + newPoints + " 次；" : "",
                total, exact.count(), exact.describe());

        new AlertDialog.Builder(this)
                .setTitle("检测结果 → 选格")
                .setMessage(msg)
                .setPositiveButton("采用（含故障点的格子）", (d, w) -> {
                    applyMask(exact, clip);
                    toast("已采用。点「打开全屏选格」可微调");
                })
                .setNeutralButton("采用并外扩一圈", (d, w) -> {
                    applyMask(padded, clip);
                    toast("已采用并外扩一圈");
                })
                .setNegativeButton("先不用", null)
                .show();
    }

    private void refreshDetectStats() {
        if (tvDetectStats == null) return;
        int[] grid = Prefs.getGhostGrid(this);
        int total = GhostDetector.gridTotal(grid);
        int pts = Prefs.getGhostPoints(this).size();
        if (total == 0) {
            tvDetectStats.setText("尚未采集到检测数据。");
            return;
        }
        String s = String.format(Locale.US, "累计捕获 %d 次异常触摸，保存故障点 %d 个。", total, pts);
        GridMask s2 = GridMask.fromHeat(grid, GhostDetector.COLS, GhostDetector.ROWS, 1);
        if (!s2.isEmpty()) {
            s += String.format(Locale.US, " 含故障点的格子共 %d 个（%s）。", s2.count(), s2.describe());
        }
        tvDetectStats.setText(s);
    }

    // ---------------- 权限请求 ----------------

    private void requestOverlayPermission() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivityForResult(i, REQ_OVERLAY);
        } catch (Throwable t) {
            toast("无法打开悬浮窗权限设置，请手动到系统设置里开启");
        }
    }

    private void requestIgnoreBatteryOptimizations() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())) {
            toast("已经在白名单里了");
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable t2) {
                toast("请手动到「电池 → 应用省电策略」里设为无限制");
            }
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY) {
            tvStatus.postDelayed(() -> {
                refreshPermissionUi();
                refreshStatus();
                BlockerService.requestRefresh(this);
            }, 300);
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}
