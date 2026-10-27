package com.touchguard.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * 12×24 网格的绘制工具，**按 1:1 铺满整块屏幕**。
 *
 * <p>为什么必须 1:1：只有网格和真实屏幕等大，「第 13 行」才是用户屏幕上**看得见的那条线**，
 * 标号才有意义。缩略图上的第 13 行只是个抽象编号，用户没法验证它到底对着哪里。
 *
 * <p>选格覆盖层与检测遮罩共用这套画法，保证两边看到的格子位置完全一致。
 */
final class GridRender {

    private GridRender() {
    }

    /**
     * 状态栏高度（像素）。覆盖层是 {@code FLAG_LAYOUT_NO_LIMITS} 铺满整屏的，
     * 顶部那几十像素会被系统状态栏压住——列号画在那儿等于看不见，所以要往下让开。
     */
    static int statusBarHeight(Context c) {
        if (c != null) {
            int id = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
            if (id > 0) {
                int h = c.getResources().getDimensionPixelSize(id);
                if (h > 0) return h;
            }
        }
        float d = (c == null) ? 3f : c.getResources().getDisplayMetrics().density;
        return Math.round(24f * d);
    }

    /** 底部手势条的安全余量：按钮贴到最底会落进手势区，往回收一点。 */
    static int bottomSafe(Context c) {
        float d = (c == null) ? 3f : c.getResources().getDisplayMetrics().density;
        return Math.round(26f * d);
    }

    static float cellW(float w) {
        return w / GridMask.COLS;
    }

    static float cellH(float h) {
        return h / GridMask.ROWS;
    }

    /** 取某格在屏幕上的像素矩形。 */
    static void cellRect(RectF out, float w, float h, int col, int row) {
        float cw = cellW(w), ch = cellH(h);
        out.set(col * cw, row * ch, (col + 1) * cw, (row + 1) * ch);
    }

    /** 某行的像素矩形（整行，通屏宽）。 */
    static void rowRect(RectF out, float w, float h, int row) {
        float ch = cellH(h);
        out.set(0, row * ch, w, (row + 1) * ch);
    }

    /** 某列的像素矩形（整列，通屏高）。 */
    static void colRect(RectF out, float w, float h, int col) {
        float cw = cellW(w);
        out.set(col * cw, 0, (col + 1) * cw, h);
    }

    /** 网格线：每 3 格一条加粗线，方便数格子。 */
    static void drawGrid(Canvas c, float w, float h, Paint minor, Paint major) {
        float cw = cellW(w), ch = cellH(h);
        for (int i = 0; i <= GridMask.COLS; i++) {
            float x = i * cw;
            c.drawLine(x, 0, x, h, (i % 3 == 0) ? major : minor);
        }
        for (int i = 0; i <= GridMask.ROWS; i++) {
            float y = i * ch;
            c.drawLine(0, y, w, y, (i % 3 == 0) ? major : minor);
        }
    }

    /**
     * 行号（1–24），画在每一行的左端。
     *
     * <p>用带描边的文字而不是「白底 + 黑字」的色块：色块会盖住第 1 列，
     * 用户就看不出第 1 列有没有被选中了。
     */
    static void drawRowLabels(Canvas c, float w, float h, Paint text, Paint outline) {
        float ch = cellH(h);
        float cx = Math.max(14f, cellW(w) * 0.34f);
        for (int r = 0; r < GridMask.ROWS; r++) {
            String s = String.valueOf(r + 1);
            float cy = r * ch + ch / 2f - (text.ascent() + text.descent()) / 2f;
            if (outline != null) c.drawText(s, cx, cy, outline);
            c.drawText(s, cx, cy, text);
        }
    }

    /** 列号（1–12），画在每一列的上端。 */
    static void drawColLabels(Canvas c, float w, float h, float top, Paint text, Paint outline) {
        float cw = cellW(w);
        float cy = top + Math.max(16f, cellH(h) * 0.42f);
        for (int i = 0; i < GridMask.COLS; i++) {
            String s = String.valueOf(i + 1);
            float cx = i * cw + cw / 2f;
            if (outline != null) c.drawText(s, cx, cy, outline);
            c.drawText(s, cx, cy, text);
        }
    }

    /** 画选中的格子（红色半透明）。 */
    static void drawMask(Canvas c, float w, float h, GridMask mask, Paint fill) {
        if (mask == null || mask.isEmpty()) return;
        float cw = cellW(w), ch = cellH(h);
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int col = 0; col < GridMask.COLS; col++) {
                if (!mask.get(col, r)) continue;
                c.drawRect(col * cw, r * ch, (col + 1) * cw, (r + 1) * ch, fill);
            }
        }
    }

    /** 画一组归一化矩形（检测建议 / 范围框）。 */
    static void drawRects(Canvas c, float w, float h, java.util.List<NormRect> rects, Paint p) {
        if (rects == null) return;
        RectF rf = new RectF();
        for (NormRect n : rects) {
            if (n == null || n.isEmpty()) continue;
            rf.set(n.x * w, n.y * h, (n.x + n.w) * w, (n.y + n.h) * h);
            c.drawRect(rf, p);
        }
    }

    /** 画原始故障点。 */
    static void drawPoints(Canvas c, float w, float h, java.util.List<float[]> pts,
                           Paint halo, Paint core, float haloR, float coreR) {
        if (pts == null) return;
        for (float[] p : pts) {
            if (p == null || p.length < 2) continue;
            float x = p[0] * w, y = p[1] * h;
            if (halo != null) c.drawCircle(x, y, haloR, halo);
            c.drawCircle(x, y, coreR, core);
        }
    }
}
