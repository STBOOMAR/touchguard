package com.touchguard.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * 「静置检测」全屏遮罩视图。
 *
 * <p>测试期间请用户不要碰屏幕：此时收到的**任何**触摸都必然是坏区自己冒出来的鬼触，
 * 于是可以精确定位坏区（并天然排除用户的正常操作）。
 *
 * <p>安全兜底：① 屏幕上始终有一个「停止」按钮；② 到时间自动结束；
 * ③ 系统导航栏层级比本窗口高，所以 Home/返回键始终可用。
 */
public class DetectView extends View {

    public interface Callback {
        /** points 为归一化坐标 (u,v)；aborted=true 表示用户手动停止。 */
        void onFinished(List<float[]> points, boolean aborted);
    }

    private final long durationMs;
    private final long startAt = System.currentTimeMillis();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<float[]> points = new ArrayList<>();

    private Callback callback;
    private boolean finished = false;

    private final Paint bgPaint = new Paint();
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridMinor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridMajor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelOutline = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF stopRect = new RectF();
    private final float dotRadius;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (finished) return;
            if (System.currentTimeMillis() - startAt >= durationMs) {
                finish(false);
                return;
            }
            invalidate();
            handler.postDelayed(this, 100);
        }
    };

    public DetectView(Context c, long durationMs) {
        super(c);
        this.durationMs = durationMs;
        dotRadius = dp(6);

        bgPaint.setColor(0xE6101010);

        dotPaint.setColor(0xFFFF5252);
        dotHaloPaint.setColor(0x55FF1744);

        textPaint.setColor(0xFFFFFFFF);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(dp(40));
        textPaint.setFakeBoldText(true);

        subPaint.setColor(0xFFCFCFCF);
        subPaint.setTextAlign(Paint.Align.CENTER);
        subPaint.setTextSize(dp(15));

        btnPaint.setColor(0xFF3A3A3A);

        btnTextPaint.setColor(0xFFFFFFFF);
        btnTextPaint.setTextAlign(Paint.Align.CENTER);
        btnTextPaint.setTextSize(dp(17));

        // 网格 + 行号/列号：检测时当场就能看出故障点落在第几行，
        // 而不是事后拿着一张没标号的图猜。
        gridMinor.setStyle(Paint.Style.STROKE);
        gridMinor.setStrokeWidth(dp(0.7f));
        gridMinor.setColor(0x33FFFFFF);
        gridMajor.setStyle(Paint.Style.STROKE);
        gridMajor.setStrokeWidth(dp(1.2f));
        gridMajor.setColor(0x66FFFFFF);

        labelPaint.setColor(0xFFFFFFFF);
        labelPaint.setTextSize(dp(12));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setFakeBoldText(true);
        labelOutline.set(labelPaint);
        labelOutline.setStyle(Paint.Style.STROKE);
        labelOutline.setStrokeWidth(dp(2.5f));
        labelOutline.setColor(0xCC000000);

        setFocusable(false);
        handler.postDelayed(tick, 100);
    }

    public void setCallback(Callback cb) {
        this.callback = cb;
    }

    /** 主动结束（例如界面被切走时）。 */
    public void cancel() {
        finish(true);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float bw = dp(150);
        float bh = dp(52);
        float cx = w / 2f;
        float bottom = h - dp(160);
        stopRect.set(cx - bw / 2f, bottom - bh, cx + bw / 2f, bottom);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();

        canvas.drawRect(0, 0, w, h, bgPaint);

        // 12×24 网格 + 标号（1:1 铺满整屏，与「选格模式」同一套坐标）
        GridRender.drawGrid(canvas, w, h, gridMinor, gridMajor);

        // 已记录的触摸点（带光晕，密集处一眼看出哪一行最烫）
        for (float[] p : points) {
            canvas.drawCircle(p[0] * w, p[1] * h, dotRadius * 2.2f, dotHaloPaint);
            canvas.drawCircle(p[0] * w, p[1] * h, dotRadius, dotPaint);
        }

        GridRender.drawRowLabels(canvas, w, h, labelPaint, labelOutline);
        // 列号避开系统状态栏，否则会被压在状态栏底下看不见
        GridRender.drawColLabels(canvas, w, h, GridRender.statusBarHeight(getContext()),
                labelPaint, labelOutline);

        long left = Math.max(0, durationMs - (System.currentTimeMillis() - startAt));
        int secs = (int) Math.ceil(left / 1000.0);

        canvas.drawText(String.valueOf(secs), w / 2f, h * 0.30f, textPaint);
        canvas.drawText("请勿触摸屏幕，让手机自己「抖」", w / 2f, h * 0.30f + dp(44), subPaint);
        canvas.drawText("红点 = 检测到的异常触摸；行号/列号 = 屏幕上的真实位置", w / 2f, h * 0.30f + dp(68), subPaint);
        canvas.drawText("已捕获 " + points.size() + " 次" + hottestRowText(), w / 2f, h * 0.30f + dp(92), subPaint);

        // 停止按钮
        canvas.drawRoundRect(stopRect, dp(26), dp(26), btnPaint);
        float ty = stopRect.centerY() - (btnTextPaint.descent() + btnTextPaint.ascent()) / 2f;
        canvas.drawText("停止", stopRect.centerX(), ty, btnTextPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (finished) return true;

        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            if (stopRect.contains(e.getX(), e.getY())) {
                finish(true);
                return true;
            }
            int w = Math.max(1, getWidth());
            int h = Math.max(1, getHeight());
            points.add(new float[]{e.getX() / w, e.getY() / h});
            invalidate();
        }
        // 全部消费掉：测试期间不让触摸漏到底下的应用
        return true;
    }

    /** 实时提示「最密的那一行」，让用户当场就知道坏区落在第几行。 */
    private String hottestRowText() {
        if (points.isEmpty()) return "";
        int[] perRow = new int[GridMask.ROWS];
        for (float[] p : points) {
            if (p == null || p.length < 2) continue;
            perRow[GridMask.rowAt(p[1])]++;
        }
        int best = 0;
        for (int r = 1; r < perRow.length; r++) {
            if (perRow[r] > perRow[best]) best = r;
        }
        return "　·　最密：第 " + (best + 1) + " 行（共 " + GridMask.ROWS + " 行）";
    }

    private void finish(boolean aborted) {
        if (finished) return;
        finished = true;
        handler.removeCallbacks(tick);
        if (callback != null) {
            callback.onFinished(new ArrayList<>(points), aborted);
        }
    }
}
