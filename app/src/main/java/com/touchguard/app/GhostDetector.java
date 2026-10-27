package com.touchguard.app;

import java.util.ArrayList;
import java.util.List;

/**
 * 鬼触（幽灵触摸）检测核心：把「静置检测」期间采集到的触摸点，归纳成一块可疑区域。
 *
 * <p>纯逻辑，不 import 任何 Android 类，可在本地 JVM 上跑单元测试。
 *
 * <p>思路：把屏幕划成 {@link #COLS}×{@link #ROWS} 网格，统计每个格子的触摸次数。
 * 次数明显偏高的格子视为「热格」，把相邻热格连通成团，取点数最多的那一团的外接矩形，
 * 四边各外扩 {@link #MARGIN_COLS}/{@link #MARGIN_ROWS} 格作为安全边距。单点噪声
 * （&lt; {@link #MIN_HITS} 次）直接忽略——这能滤掉用户不小心碰到屏幕产生的一两下。
 *
 * <p>若这一团「又宽又薄」（横跨大半屏宽、纵向只有几格），则判为**横带**：鬼触会沿着
 * 整条线随机出现，只挡住检出的一小段没用，因此直接把建议区域扩到**全宽**。
 */
public final class GhostDetector {

    /** 横向格数。 */
    public static final int COLS = 24;
    /** 纵向格数。 */
    public static final int ROWS = 48;
    /** 一个格子至少要攒到多少次触摸才算「可疑」，用于滤掉偶然误触。 */
    public static final int MIN_HITS = 3;
    /**
     * 热格阈值相对最高格的比例。取得比较低（0.12）是刻意的：坏区往往是一条断续的线，
     * 阈值太高会把线上较稀疏的那几段切掉，导致建议区域只覆盖最密的一小截。
     */
    private static final float HOT_RATIO = 0.12f;
    /** 建议区域四边外扩的格数——鬼触落点有抖动，必须留安全边距（2 格 ≈ 横 8.3% / 纵 4.2%）。 */
    private static final int MARGIN_COLS = 2;
    private static final int MARGIN_ROWS = 2;
    /** 建议区域面积超过屏幕这个比例时，认为「太散了」，不像一块局部坏区。 */
    public static final float TOO_SPREAD_AREA = 0.60f;
    /** 判为「横带」的横向跨度下限（占屏宽比例）。 */
    private static final float BAND_MIN_WIDTH = 0.55f;
    /** 判为「横带」的纵向跨度上限（占屏高比例）。 */
    private static final float BAND_MAX_HEIGHT = 0.20f;

    public static final class Result {
        /** 建议区域；未检出时为 null。 */
        public final NormRect rect;
        /** 累计触摸总数。 */
        public final int total;
        /** 最大那一团里包含的触摸数。 */
        public final int clustered;
        /** 区域是否过大（太散），此时不建议直接采用。 */
        public final boolean tooSpread;
        /** 是否识别为「横带」（已扩到全宽）。 */
        public final boolean band;

        Result(NormRect rect, int total, int clustered, boolean tooSpread) {
            this(rect, total, clustered, tooSpread, false);
        }

        Result(NormRect rect, int total, int clustered, boolean tooSpread, boolean band) {
            this.rect = rect;
            this.total = total;
            this.clustered = clustered;
            this.tooSpread = tooSpread;
            this.band = band;
        }

        public boolean hasRegion() {
            return rect != null;
        }
    }

    private GhostDetector() {
    }

    public static int[] newGrid() {
        return new int[COLS * ROWS];
    }

    public static int gridTotal(int[] grid) {
        int t = 0;
        for (int v : grid) t += v;
        return t;
    }

    /** 把一批归一化触摸点（u,v ∈ 0..1）累加进网格。 */
    public static void addPoints(int[] grid, List<float[]> points) {
        if (grid == null || points == null) return;
        for (float[] p : points) {
            if (p == null || p.length < 2) continue;
            int c = (int) Math.floor(p[0] * COLS);
            int r = (int) Math.floor(p[1] * ROWS);
            if (c < 0) c = 0;
            if (c >= COLS) c = COLS - 1;
            if (r < 0) r = 0;
            if (r >= ROWS) r = ROWS - 1;
            grid[r * COLS + c]++;
        }
    }

    /** 从累计网格里给出建议区域。 */
    public static Result suggest(int[] grid) {
        if (grid == null || grid.length != COLS * ROWS) {
            return new Result(null, 0, 0, false);
        }

        int max = 0;
        int total = 0;
        for (int v : grid) {
            total += v;
            if (v > max) max = v;
        }
        if (max < MIN_HITS) {
            return new Result(null, total, 0, false);
        }

        int hotThresh = Math.max(MIN_HITS, (int) Math.ceil(max * HOT_RATIO));
        boolean[] hot = new boolean[grid.length];
        for (int i = 0; i < grid.length; i++) hot[i] = grid[i] >= hotThresh;

        boolean[] seen = new boolean[grid.length];
        int bestCount = 0;
        int bestC0 = 0, bestR0 = 0, bestC1 = 0, bestR1 = 0;

        int[] stack = new int[grid.length];
        for (int start = 0; start < grid.length; start++) {
            if (!hot[start] || seen[start]) continue;

            int top = 0;
            stack[top++] = start;
            seen[start] = true;

            int count = 0;
            int c0 = COLS, r0 = ROWS, c1 = -1, r1 = -1;

            while (top > 0) {
                int cur = stack[--top];
                int r = cur / COLS;
                int c = cur % COLS;
                count += grid[cur];
                if (c < c0) c0 = c;
                if (c > c1) c1 = c;
                if (r < r0) r0 = r;
                if (r > r1) r1 = r;

                if (c > 0) top = push(stack, top, hot, seen, cur - 1);
                if (c < COLS - 1) top = push(stack, top, hot, seen, cur + 1);
                if (r > 0) top = push(stack, top, hot, seen, cur - COLS);
                if (r < ROWS - 1) top = push(stack, top, hot, seen, cur + COLS);
            }

            if (count > bestCount) {
                bestCount = count;
                bestC0 = c0;
                bestR0 = r0;
                bestC1 = c1;
                bestR1 = r1;
            }
        }

        if (bestC1 < 0) {
            return new Result(null, total, 0, false);
        }

        int spanCols = bestC1 - bestC0 + 1;
        int spanRows = bestR1 - bestR0 + 1;

        // 又宽又薄 → 横带：鬼触沿整条线随机出现，只挡检出的一段没用，直接扩到全宽。
        boolean band = spanCols >= COLS * BAND_MIN_WIDTH && spanRows <= ROWS * BAND_MAX_HEIGHT;

        // 四边外扩作为安全边距（鬼触落点有抖动，贴着热区画会漏掉边上的）。
        float u0 = (bestC0 - MARGIN_COLS) / (float) COLS;
        float v0 = (bestR0 - MARGIN_ROWS) / (float) ROWS;
        float u1 = (bestC1 + 1 + MARGIN_COLS) / (float) COLS;
        float v1 = (bestR1 + 1 + MARGIN_ROWS) / (float) ROWS;
        if (band) {
            u0 = 0f;
            u1 = 1f;
        }
        NormRect rect = new NormRect(u0, v0, u1 - u0, v1 - v0).clamped();

        return new Result(rect, total, bestCount, rect.areaFraction() > TOO_SPREAD_AREA, band);
    }

    private static int push(int[] stack, int top, boolean[] hot, boolean[] seen, int idx) {
        if (hot[idx] && !seen[idx]) {
            seen[idx] = true;
            stack[top++] = idx;
        }
        return top;
    }

    // ---------------- 持久化（累计检测档案） ----------------

    /** 网格序列化成 "n,n,n,..."（24×48=1152 个数）。 */
    public static String encodeGrid(int[] grid) {
        if (grid == null) return "";
        StringBuilder sb = new StringBuilder(grid.length * 2);
        for (int i = 0; i < grid.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(grid[i]);
        }
        return sb.toString();
    }

    public static int[] decodeGrid(String s) {
        int[] grid = newGrid();
        if (s == null || s.isEmpty()) return grid;
        String[] parts = s.split(",");
        int n = Math.min(parts.length, grid.length);
        for (int i = 0; i < n; i++) {
            try {
                grid[i] = Integer.parseInt(parts[i].trim());
            } catch (NumberFormatException e) {
                return newGrid();
            }
        }
        return grid;
    }

    /** 便于测试/展示：列出非零格子的 (列,行,次数)。 */
    public static List<int[]> hotCells(int[] grid, int minCount) {
        List<int[]> out = new ArrayList<>();
        if (grid == null) return out;
        for (int i = 0; i < grid.length; i++) {
            if (grid[i] >= minCount) out.add(new int[]{i % COLS, i / COLS, grid[i]});
        }
        return out;
    }
}
