package com.touchguard.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「选格模式」：**1:1 铺满整屏**的坏区编辑覆盖层。
 *
 * <p>三条硬约束决定了这个设计：
 * <ol>
 *   <li><b>必须 1:1</b>：只有网格和真实屏幕等大，「第 13 行」才是屏幕上看得见的那条线。
 *       缩略图上的编号没法验证。</li>
 *   <li><b>不能靠点格子</b>：坏区正好落在屏幕中间，要选的那几格就压在坏屏上，点了也没用。
 *       所以改成<b>光标 + 控制条按钮</b>，控制条固定贴在屏幕<b>安全区</b>（顶/底，自动避开坏区），
 *       另外支持<b>音量键</b>移动光标（物理按键，屏幕坏了也一定好使）。</li>
 *   <li><b>网格区域完全不响应触摸</b>：坏区上点了没用，而且鬼触会乱改配置。</li>
 * </ol>
 *
 * <p><b>保留拖动</b>：一个可拖动的「范围框」——四角/四边都能拖，<b>亚格精度</b>。
 * 最终屏蔽区 = 选格 ∩ 范围框，所以「拖小框」就等于「缩小屏蔽范围」。
 * 想直接得到一个精确矩形：拖好框 → 点「框内全选」→ 交集正好就是那个矩形。
 * 拖不动也没关系，`框↑↓←→` 四个按钮一样能收边。
 */
public class MaskEditorOverlay extends View {

    public interface Callback {
        /** 每次改动都会回调（调用方应立即落盘）。 */
        void onChange(GridMask mask, NormRect clip);

        /** 用户点「完成」或按返回键。 */
        void onDone();
    }

    private static final int ID_UP = 1, ID_DOWN = 2, ID_LEFT = 3, ID_RIGHT = 4, ID_DONE = 5;
    private static final int ID_CELL = 6, ID_ROW = 7, ID_COL = 8, ID_FILL_CLIP = 9, ID_UNDO = 10;
    private static final int ID_CLIP_TOP = 11, ID_CLIP_BOTTOM = 12, ID_CLIP_LEFT = 13,
            ID_CLIP_RIGHT = 14, ID_CLIP_NEW = 15, ID_CLEAR = 16;

    /** 范围框每次收边的步长（比例）。 */
    private static final float CLIP_STEP = 0.01f;
    private static final float CLIP_MIN = 0.02f;
    /** 把手/边缘的抓取厚度。 */
    private static final float GRAB_DP = 46f;

    private static final int MODE_NONE = 0;
    private static final int MODE_DRAG_TOP = 1, MODE_DRAG_BOTTOM = 2,
            MODE_DRAG_LEFT = 3, MODE_DRAG_RIGHT = 4;

    private final Paint scrimPaint = new Paint();
    private final Paint minorGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint majorGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint maskFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint suggestPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostHalo = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelOutline = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorRowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorColPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorCellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clipPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint clipHandlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnPressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnPrimaryPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint btnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint statusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF tmp = new RectF();

    private GridMask mask = GridMask.empty();
    private NormRect clip;
    private GridMask snapshot = GridMask.empty();
    private NormRect clipSnapshot;
    private GridMask suggested;
    private List<float[]> ghostPoints = new ArrayList<>();

    private int cursorCol = GridMask.COLS / 2;
    private int cursorRow = GridMask.ROWS / 2;

    private boolean barAtTop = true;
    private float barH;
    private float statusH;
    private float btnH;
    private float gap;
    private final List<Btn> buttons = new ArrayList<>();
    private int pressedId = 0;
    private String msg = "";

    private int dragMode = MODE_NONE;
    private float dragStartU, dragStartV;
    private NormRect dragStartClip;

    private Callback callback;

    private static final class Btn {
        final int id;
        final String label;
        final RectF rect = new RectF();

        Btn(int id, String label) {
            this.id = id;
            this.label = label;
        }
    }

    public MaskEditorOverlay(Context c) {
        super(c);

        scrimPaint.setColor(0x8C000000);          // 半透明压暗，底下的界面还能隐约看见
        minorGrid.setStyle(Paint.Style.STROKE);
        minorGrid.setStrokeWidth(dp(0.7f));
        minorGrid.setColor(0x59FFFFFF);
        majorGrid.setStyle(Paint.Style.STROKE);
        majorGrid.setStrokeWidth(dp(1.2f));
        majorGrid.setColor(0x99FFFFFF);

        maskFill.setStyle(Paint.Style.FILL);
        maskFill.setColor(0x99E53935);            // 已选：红（中国习惯：红=注意/警示）

        suggestPaint.setStyle(Paint.Style.STROKE);
        suggestPaint.setStrokeWidth(dp(2f));
        suggestPaint.setColor(0xFF64B5F6);
        suggestPaint.setPathEffect(new android.graphics.DashPathEffect(new float[]{dp(10), dp(6)}, 0));

        ghostHalo.setStyle(Paint.Style.FILL);
        ghostHalo.setColor(0x55FF1744);
        ghostCore.setStyle(Paint.Style.FILL);
        ghostCore.setColor(0xFFFF1744);

        labelText.setColor(0xFFFFFFFF);
        labelText.setTextSize(dp(12));
        labelText.setTextAlign(Paint.Align.CENTER);
        labelText.setFakeBoldText(true);
        labelOutline.set(labelText);
        labelOutline.setStyle(Paint.Style.STROKE);
        labelOutline.setStrokeWidth(dp(2.5f));
        labelOutline.setColor(0xCC000000);

        cursorRowPaint.setStyle(Paint.Style.STROKE);
        cursorRowPaint.setStrokeWidth(dp(3));
        cursorRowPaint.setColor(0xFFFFEB3B);
        cursorColPaint.setStyle(Paint.Style.STROKE);
        cursorColPaint.setStrokeWidth(dp(3));
        cursorColPaint.setColor(0xFFFFEB3B);
        cursorCellPaint.setStyle(Paint.Style.STROKE);
        cursorCellPaint.setStrokeWidth(dp(4));
        cursorCellPaint.setColor(0xFFFFFFFF);

        clipPaint.setStyle(Paint.Style.STROKE);
        clipPaint.setStrokeWidth(dp(3));
        clipPaint.setColor(0xFF00E5FF);
        clipHandlePaint.setStyle(Paint.Style.FILL);
        clipHandlePaint.setColor(0xFF00E5FF);

        // 控制条底板刻意留一点透明度：它总要盖住屏幕的一头，
        // 透一点网格出来，被盖住的那几行至少还能看出格子在哪。
        barPaint.setColor(0xC01A1A1A);
        btnPaint.setColor(0xFF333333);
        btnPressedPaint.setColor(0xFF5A5A5A);
        btnPrimaryPaint.setColor(0xFF1E6B2E);
        btnTextPaint.setColor(0xFFFFFFFF);
        btnTextPaint.setTextAlign(Paint.Align.CENTER);
        btnTextPaint.setFakeBoldText(true);

        statusPaint.setColor(0xFFE0E0E0);
        statusPaint.setTextAlign(Paint.Align.LEFT);
        hintPaint.setColor(0xFFBFBFBF);
        hintPaint.setTextAlign(Paint.Align.CENTER);

        setFocusable(true);              // 要收音量键 / 返回键，必须可获焦
        setFocusableInTouchMode(true);
    }

    public void setCallback(Callback cb) {
        this.callback = cb;
    }

    /** 打开覆盖层：1:1 铺满整屏、可获焦（收音量键）。 */
    public static MaskEditorOverlay show(Context ctx, WindowManager wm, int[] screenSize,
                                         GridMask mask, NormRect clip, GridMask suggested,
                                         List<float[]> ghostPoints, Callback cb) {
        MaskEditorOverlay v = new MaskEditorOverlay(ctx);
        v.mask = (mask == null ? GridMask.empty() : mask.copy());
        v.snapshot = v.mask.copy();
        v.clip = (clip == null || clip.isEmpty()) ? null : clip.clamped();
        v.clipSnapshot = v.clip == null ? null : v.clip.copy();
        v.suggested = (suggested == null ? null : suggested.copy());
        v.ghostPoints = (ghostPoints == null) ? new ArrayList<>() : new ArrayList<>(ghostPoints);
        v.cursorRow = v.pickStartRow();
        v.setCallback(cb);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        // 刻意不设 FLAG_NOT_FOCUSABLE：需要收到音量键与返回键。
        int flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                Math.max(1, screenSize[0]), Math.max(1, screenSize[1]),
                type, flags, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;
        lp.setTitle("TouchGuardMaskEditor");
        wm.addView(v, lp);
        v.requestFocus();
        return v;
    }

    /** 光标默认落在当前选区中间；没选过就落在屏幕中部（坏区常见位置）。 */
    private int pickStartRow() {
        if (!mask.isEmpty()) {
            NormRect b = mask.bounds();
            return Math.min(GridMask.ROWS - 1, GridMask.rowAt(b.y + b.h / 2f));
        }
        return GridMask.ROWS / 2;
    }

    /**
     * 控制条贴顶还是贴底。**默认贴底**，只有选区已经落到屏幕下段时才翻到顶部。
     *
     * <p>为什么默认贴底：顶部本来就压着系统状态栏，而**列号就画在最上面**——
     * 控制条一上去就把 1–12 列号整排盖掉（实测截图里只剩左上角一个「1」）。
     * 贴底则只遮住最后两行左右，行号在左边缘始终可见。
     */
    private void decideBarSide(float h) {
        float selBottom = 0.5f;
        if (!mask.isEmpty()) {
            NormRect b = mask.bounds();
            selBottom = b.y + b.h;
        } else if (clip != null) {
            selBottom = clip.y + clip.h;
        }
        barAtTop = selBottom > 0.65f;
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    // ---------------- 布局 ----------------

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);

        gap = dp(5);
        btnH = dp(46);
        statusH = dp(24);
        barH = statusH + gap + 3 * btnH + 2 * gap + gap;

        decideBarSide(h);
        layoutButtons(w);
    }

    private void layoutButtons(int w) {
        buttons.clear();
        addRow(w, 0, new Btn[]{
                new Btn(ID_UP, "▲ 上"), new Btn(ID_DOWN, "▼ 下"),
                new Btn(ID_LEFT, "◀ 左"), new Btn(ID_RIGHT, "▶ 右"),
                new Btn(ID_DONE, "完成")});
        addRow(w, 1, new Btn[]{
                new Btn(ID_CELL, "本格"), new Btn(ID_ROW, "整行"), new Btn(ID_COL, "整列"),
                new Btn(ID_FILL_CLIP, "框内全选"), new Btn(ID_UNDO, "撤销")});
        addRow(w, 2, new Btn[]{
                new Btn(ID_CLIP_TOP, "框↑"), new Btn(ID_CLIP_BOTTOM, "框↓"),
                new Btn(ID_CLIP_LEFT, "框←"), new Btn(ID_CLIP_RIGHT, "框→"),
                new Btn(ID_CLIP_NEW, "新框"), new Btn(ID_CLEAR, "清空")});
    }

    private void addRow(int w, int rowIndex, Btn[] row) {
        float left = gap;
        float right = w - gap;
        float top = barTop() + statusH + gap + rowIndex * (btnH + gap);
        float cell = (right - left) / row.length;
        for (int i = 0; i < row.length; i++) {
            Btn b = row[i];
            float pad = dp(2);
            b.rect.set(left + i * cell + pad, top, left + (i + 1) * cell - pad, top + btnH);
            buttons.add(b);
        }
    }

    private float barTop() {
        if (barAtTop) return GridRender.statusBarHeight(getContext());
        // 贴底时往回收一点：最底下那条是系统手势区，按钮压上去不好点
        return getHeight() - barH - GridRender.bottomSafe(getContext());
    }

    /**
     * 选区一变就重新决定控制条贴顶还是贴底。
     *
     * <p>必须每次重算：控制条是不透明的，如果它压在正在编辑的那几行上，
     * 用户根本看不到自己选了什么。
     */
    private void relayoutBar() {
        boolean wasTop = barAtTop;
        decideBarSide(getHeight());
        layoutButtons(getWidth());
        if (wasTop != barAtTop) invalidate();
    }

    // ---------------- 绘制 ----------------

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawRect(0, 0, w, h, scrimPaint);

        GridRender.drawMask(canvas, w, h, mask, maskFill);

        if (suggested != null && !suggested.isEmpty()) {
            GridRender.drawRects(canvas, w, h, suggested.toRects(), suggestPaint);
        }

        GridRender.drawGrid(canvas, w, h, minorGrid, majorGrid);

        // 光标：整行 + 整列 + 当前格，三重描边，一眼能找到
        GridRender.rowRect(tmp, w, h, cursorRow);
        canvas.drawRect(tmp, cursorRowPaint);
        GridRender.colRect(tmp, w, h, cursorCol);
        canvas.drawRect(tmp, cursorColPaint);
        GridRender.cellRect(tmp, w, h, cursorCol, cursorRow);
        canvas.drawRect(tmp, cursorCellPaint);

        GridRender.drawPoints(canvas, w, h, ghostPoints, ghostHalo, ghostCore, dp(7), dp(3));

        // 范围框
        if (clip != null) {
            RectF r = new RectF(clip.x * w, clip.y * h, (clip.x + clip.w) * w, (clip.y + clip.h) * h);
            canvas.drawRect(r, clipPaint);
            float hs = dp(9);
            canvas.drawCircle(r.left, r.top, hs, clipHandlePaint);
            canvas.drawCircle(r.right, r.top, hs, clipHandlePaint);
            canvas.drawCircle(r.left, r.bottom, hs, clipHandlePaint);
            canvas.drawCircle(r.right, r.bottom, hs, clipHandlePaint);
        }

        GridRender.drawRowLabels(canvas, w, h, labelText, labelOutline);
        // 列号必须始终可见：默认贴底时它在状态栏下方；万一控制条翻到顶部，
        // 就把它顺到控制条下沿，至少别被整排盖掉。
        float colLabelTop = barAtTop
                ? (barTop() + barH)
                : GridRender.statusBarHeight(getContext());
        GridRender.drawColLabels(canvas, w, h, colLabelTop, labelText, labelOutline);

        drawControlBar(canvas, w, h);
    }

    private void drawControlBar(Canvas canvas, int w, int h) {
        float top = barTop();
        canvas.drawRect(0, top, w, top + barH, barPaint);

        // 状态行
        statusPaint.setTextSize(dp(11.5f));
        float sy = top + statusH * 0.72f;
        canvas.drawText(statusText(), dp(10), sy, statusPaint);
        if (!msg.isEmpty()) {
            float tw = statusPaint.measureText(statusText());
            Paint m = statusPaint;
            m.setColor(0xFFFFCC80);
            canvas.drawText("  " + msg, dp(10) + tw, sy, m);
            m.setColor(0xFFE0E0E0);
        }

        // 按钮
        btnTextPaint.setTextSize(dp(13.5f));
        for (Btn b : buttons) {
            Paint bg = (b.id == ID_DONE) ? btnPrimaryPaint
                    : (b.id == pressedId ? btnPressedPaint : btnPaint);
            canvas.drawRoundRect(b.rect, dp(8), dp(8), bg);
            float ty = b.rect.centerY() - (btnTextPaint.ascent() + btnTextPaint.descent()) / 2f;
            canvas.drawText(b.label, b.rect.centerX(), ty, btnTextPaint);
        }

        // 提示（贴控制条内侧，安全区内）
        hintPaint.setTextSize(dp(11));
        float hy = barAtTop ? (top + barH + dp(16)) : (top - dp(8));
        canvas.drawText("音量键 = 上下移光标 · 网格不响应触摸 · 想缩小范围：点「新框」再拖它的四边",
                w / 2f, hy, hintPaint);
    }

    private String statusText() {
        StringBuilder sb = new StringBuilder();
        sb.append("光标 ").append(cursorRow + 1).append("行 ").append(cursorCol + 1).append("列");
        sb.append(" · 已选 ").append(mask.count()).append(" 格");
        if (clip == null) {
            sb.append(" · 框：无");
        } else {
            sb.append(String.format(Locale.US, " · 框 %.0f%%/%.0f%% %.0f%%x%.0f%%",
                    clip.x * 100, clip.y * 100, clip.w * 100, clip.h * 100));
        }
        return sb.toString();
    }

    // ---------------- 触摸（只认控制条与范围框把手） ----------------

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int w = getWidth(), h = getHeight();
        float x = e.getX(), y = e.getY();

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                for (Btn b : buttons) {
                    if (b.rect.contains(x, y)) {
                        pressedId = b.id;
                        invalidate();
                        return true;
                    }
                }
                dragMode = hitClipHandle(x, y, w, h);
                if (dragMode != MODE_NONE) {
                    dragStartU = x / w;
                    dragStartV = y / h;
                    dragStartClip = clip.copy();
                    return true;
                }
                // 网格区域：什么都不做（坏屏上点了没用，也防鬼触乱改）
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (dragMode != MODE_NONE && dragStartClip != null) {
                    applyClipDrag(x / w, y / h);
                    return true;
                }
                return true;
            }
            case MotionEvent.ACTION_UP: {
                if (dragMode != MODE_NONE) {
                    dragMode = MODE_NONE;
                    dragStartClip = null;
                    fireChange();
                    return true;
                }
                int id = pressedId;
                pressedId = 0;
                if (id != 0) {
                    for (Btn b : buttons) {
                        if (b.id == id && b.rect.contains(x, y)) {
                            onButton(id);
                            break;
                        }
                    }
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                pressedId = 0;
                dragMode = MODE_NONE;
                dragStartClip = null;
                invalidate();
                return true;
            }
            default:
                return true;
        }
    }

    /** 命中范围框的哪条边/哪个角。 */
    private int hitClipHandle(float x, float y, int w, int h) {
        if (clip == null) return MODE_NONE;
        float grab = dp(GRAB_DP);
        float l = clip.x * w, t = clip.y * h;
        float r = (clip.x + clip.w) * w, b = (clip.y + clip.h) * h;

        boolean nearL = Math.abs(x - l) <= grab;
        boolean nearR = Math.abs(x - r) <= grab;
        boolean nearT = Math.abs(y - t) <= grab;
        boolean nearB = Math.abs(y - b) <= grab;
        boolean inX = x >= l - grab && x <= r + grab;
        boolean inY = y >= t - grab && y <= b + grab;
        if (!inX || !inY) return MODE_NONE;

        // 角优先：同时贴两条边时，按「离哪条更近」选，避免角落抢不到
        if (nearT && nearB) return (Math.abs(y - t) <= Math.abs(y - b)) ? MODE_DRAG_TOP : MODE_DRAG_BOTTOM;
        if (nearL && nearR) return (Math.abs(x - l) <= Math.abs(x - r)) ? MODE_DRAG_LEFT : MODE_DRAG_RIGHT;
        if (nearT) return MODE_DRAG_TOP;
        if (nearB) return MODE_DRAG_BOTTOM;
        if (nearL) return MODE_DRAG_LEFT;
        if (nearR) return MODE_DRAG_RIGHT;
        return MODE_NONE;
    }

    private void applyClipDrag(float u, float v) {
        float du = u - dragStartU;
        float dv = v - dragStartV;
        float x0 = dragStartClip.x, y0 = dragStartClip.y;
        float x1 = dragStartClip.x + dragStartClip.w, y1 = dragStartClip.y + dragStartClip.h;

        switch (dragMode) {
            case MODE_DRAG_TOP:
                y0 = NormRect.clamp(dragStartClip.y + dv, 0f, y1 - CLIP_MIN);
                break;
            case MODE_DRAG_BOTTOM:
                y1 = NormRect.clamp(dragStartClip.y + dragStartClip.h + dv, y0 + CLIP_MIN, 1f);
                break;
            case MODE_DRAG_LEFT:
                x0 = NormRect.clamp(dragStartClip.x + du, 0f, x1 - CLIP_MIN);
                break;
            case MODE_DRAG_RIGHT:
                x1 = NormRect.clamp(dragStartClip.x + dragStartClip.w + du, x0 + CLIP_MIN, 1f);
                break;
            default:
                return;
        }
        clip = new NormRect(x0, y0, Math.max(CLIP_MIN, x1 - x0), Math.max(CLIP_MIN, y1 - y0));
        invalidate();
    }

    // ---------------- 按钮行为 ----------------

    private void onButton(int id) {
        msg = "";
        switch (id) {
            case ID_UP:
                cursorRow = Math.max(0, cursorRow - 1);
                break;
            case ID_DOWN:
                cursorRow = Math.min(GridMask.ROWS - 1, cursorRow + 1);
                break;
            case ID_LEFT:
                cursorCol = Math.max(0, cursorCol - 1);
                break;
            case ID_RIGHT:
                cursorCol = Math.min(GridMask.COLS - 1, cursorCol + 1);
                break;
            case ID_CELL:
                mask.toggle(cursorCol, cursorRow);
                fireChange();
                break;
            case ID_ROW:
                mask.setRow(cursorRow, !mask.isRowFull(cursorRow));
                fireChange();
                break;
            case ID_COL:
                mask.setCol(cursorCol, !mask.isColFull(cursorCol));
                fireChange();
                break;
            case ID_FILL_CLIP:
                if (clip == null) {
                    msg = "先点「新框」拉一个范围框";
                } else {
                    mask = mask.union(GridMask.fromRect(clip));
                    fireChange();
                    msg = "已把框内格子全选上";
                }
                break;
            case ID_UNDO:
                mask = snapshot.copy();
                clip = (clipSnapshot == null) ? null : clipSnapshot.copy();
                fireChange();
                msg = "已恢复到打开时的状态";
                break;
            case ID_CLIP_NEW:
                if (mask.isEmpty()) {
                    // 还没选格子：给一个屏幕中部的起始框，拖到哪算哪
                    clip = new NormRect(0.05f, 0.45f, 0.90f, 0.10f);
                    msg = "已新建范围框，拖四边收小它";
                } else {
                    clip = mask.bounds();
                    msg = "框已设为选区外框，拖四边收小它";
                }
                fireChange();
                break;
            case ID_CLIP_TOP:
                if (clip == null) msg = "先点「新框」";
                else {
                    clip = shrinkEdge(clip, 0, CLIP_STEP);
                    fireChange();
                }
                break;
            case ID_CLIP_BOTTOM:
                if (clip == null) msg = "先点「新框」";
                else {
                    clip = shrinkEdge(clip, 1, CLIP_STEP);
                    fireChange();
                }
                break;
            case ID_CLIP_LEFT:
                if (clip == null) msg = "先点「新框」";
                else {
                    clip = shrinkEdge(clip, 2, CLIP_STEP);
                    fireChange();
                }
                break;
            case ID_CLIP_RIGHT:
                if (clip == null) msg = "先点「新框」";
                else {
                    clip = shrinkEdge(clip, 3, CLIP_STEP);
                    fireChange();
                }
                break;
            case ID_CLEAR:
                mask = GridMask.empty();
                clip = null;
                fireChange();
                msg = "已清空选格与范围框";
                break;
            case ID_DONE:
                if (callback != null) callback.onDone();
                return;
            default:
                break;
        }
        // 选区/范围框变了 → 控制条重新选边，别压住正在编辑的那几行
        relayoutBar();
        invalidate();
    }

    /** edge: 0=上 1=下 2=左 3=右；朝内收 step。 */
    private NormRect shrinkEdge(NormRect r, int edge, float step) {
        float x0 = r.x, y0 = r.y, x1 = r.x + r.w, y1 = r.y + r.h;
        switch (edge) {
            case 0:
                y0 = Math.min(y0 + step, y1 - CLIP_MIN);
                break;
            case 1:
                y1 = Math.max(y1 - step, y0 + CLIP_MIN);
                break;
            case 2:
                x0 = Math.min(x0 + step, x1 - CLIP_MIN);
                break;
            default:
                x1 = Math.max(x1 - step, x0 + CLIP_MIN);
                break;
        }
        return new NormRect(x0, y0, Math.max(CLIP_MIN, x1 - x0), Math.max(CLIP_MIN, y1 - y0));
    }

    private void fireChange() {
        if (callback != null) callback.onChange(mask.copy(), clip == null ? null : clip.copy());
    }

    // ---------------- 按键 ----------------

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_VOLUME_UP:
                cursorRow = Math.max(0, cursorRow - 1);
                msg = "";
                invalidate();
                return true;
            case KeyEvent.KEYCODE_VOLUME_DOWN:
                cursorRow = Math.min(GridMask.ROWS - 1, cursorRow + 1);
                msg = "";
                invalidate();
                return true;
            case KeyEvent.KEYCODE_BACK:
                if (callback != null) callback.onDone();
                return true;
            default:
                return super.onKeyDown(keyCode, event);
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return true;   // 吃掉，别弹音量条
        }
        return super.onKeyUp(keyCode, event);
    }
}
