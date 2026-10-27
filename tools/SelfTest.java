package com.touchguard.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 纯逻辑自检（不依赖 JUnit / Android）。把几何与配置序列化的核心逻辑单独拉出来跑，
 * 保证「比例↔像素」「越界夹紧」「命中判定」这些最容易出错的算术是对的。
 *
 * <p>运行：
 * <pre>
 *   javac -d out app/src/main/java/com/touchguard/app/NormRect.java tools/SelfTest.java
 *   java -cp out com.touchguard.app.SelfTest
 * </pre>
 */
public final class SelfTest {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        // --- clamp ---
        eq("clamp low", NormRect.clamp(-1f, 0f, 1f), 0f);
        eq("clamp high", NormRect.clamp(2f, 0f, 1f), 1f);
        eq("clamp mid", NormRect.clamp(0.5f, 0f, 1f), 0.5f);

        // --- contains ---
        NormRect r = new NormRect(0.2f, 0.3f, 0.4f, 0.2f); // x:[0.2,0.6] y:[0.3,0.5]
        is("contains inside", r.contains(0.4f, 0.4f));
        is("contains on left edge", r.contains(0.2f, 0.4f));
        is("contains on right edge", r.contains(0.6f, 0.4f));
        is("not contains left-out", !r.contains(0.19f, 0.4f));
        is("not contains below", !r.contains(0.4f, 0.51f));

        // --- clamped：越界要被拉回，且尺寸不越界 ---
        NormRect over = new NormRect(0.8f, 0.9f, 0.5f, 0.5f).clamped();
        is("clamped keeps x+w<=1", over.x + over.w <= 1.0001f);
        is("clamped keeps y+h<=1", over.y + over.h <= 1.0001f);
        is("clamped keeps >=0", over.x >= -0.0001f && over.y >= -0.0001f);
        eq("clamped keeps width", over.w, 0.5f);

        NormRect neg = new NormRect(-0.5f, -0.5f, 0.3f, 0.3f).clamped();
        eq("clamped negative x -> 0", neg.x, 0f);
        eq("clamped negative y -> 0", neg.y, 0f);

        // --- isEmpty ---
        is("zero width is empty", NormRect.empty().isEmpty());
        is("zero height is empty", new NormRect(0.1f, 0.1f, 0.2f, 0f).isEmpty());
        is("normal is not empty", !r.isEmpty());

        // --- areaFraction ---
        eq("area 0.4x0.2", r.areaFraction(), 0.08f);

        // --- encode / decode 往返 ---
        NormRect round = NormRect.decode(r.encode(), null);
        is("decode roundtrip same", r.sameAs(round));

        NormRect dflt = new NormRect(0.1f, 0.1f, 0.1f, 0.1f);
        is("decode null -> default", NormRect.decode(null, dflt) == dflt);
        is("decode garbage -> default", NormRect.decode("abc", dflt) == dflt);
        is("decode short -> default", NormRect.decode("1,2,3", dflt) == dflt);
        is("decode NaN -> default", NormRect.decode("NaN,0.1,0.2,0.3", dflt) == dflt);

        NormRect decodedOutOfRange = NormRect.decode("2,2,5,5", dflt);
        is("decode clamps out-of-range", decodedOutOfRange.x + decodedOutOfRange.w <= 1.0001f
                && decodedOutOfRange.y + decodedOutOfRange.h <= 1.0001f);

        // --- sameAs 容差 ---
        is("sameAs within tolerance", r.sameAs(new NormRect(0.20001f, 0.3f, 0.4f, 0.2f)));
        is("sameAs outside tolerance", !r.sameAs(new NormRect(0.21f, 0.3f, 0.4f, 0.2f)));

        // --- expand / shrink（外扩/内缩按钮的核心算术） ---
        NormRect base = new NormRect(0.4f, 0.4f, 0.2f, 0.2f);
        NormRect ex = base.expand(0.05f, 0.05f);
        eq("expand x", ex.x, 0.35f);
        eq("expand y", ex.y, 0.35f);
        eq("expand w", ex.w, 0.3f);
        eq("expand h", ex.h, 0.3f);

        NormRect exEdge = new NormRect(0.01f, 0.01f, 0.2f, 0.2f).expand(0.05f, 0.05f);
        eq("expand clamps at 0", exEdge.x, 0f);
        is("expand stays in screen", exEdge.x + exEdge.w <= 1.0001f);

        NormRect sh = base.shrink(0.05f, 0.05f, 0.04f, 0.04f);
        eq("shrink x", sh.x, 0.45f);
        eq("shrink w", sh.w, 0.1f);
        eq("shrink h", sh.h, 0.1f);

        NormRect shMin = new NormRect(0.4f, 0.4f, 0.05f, 0.05f).shrink(0.1f, 0.1f, 0.04f, 0.04f);
        eq("shrink respects min width", shMin.w, 0.04f);
        eq("shrink respects min height", shMin.h, 0.04f);

        ghostDetector();
        gridMask();
        clipAndDescribe();
        gridRotate();

        System.out.println();
        System.out.println("SelfTest: " + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    private static void ghostDetector() {
        // 空网格
        is("ghost: empty grid -> no region", !GhostDetector.suggest(GhostDetector.newGrid()).hasRegion());

        // 不足 MIN_HITS
        int[] g = GhostDetector.newGrid();
        List<float[]> pts = new ArrayList<>();
        pts.add(new float[]{0.5f, 0.5f});
        pts.add(new float[]{0.5f, 0.5f});
        GhostDetector.addPoints(g, pts);
        is("ghost: 2 hits < MIN_HITS -> no region", !GhostDetector.suggest(g).hasRegion());

        // 同一点攒够次数 -> 应定位到那里
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int i = 0; i < 5; i++) pts.add(new float[]{0.5f, 0.5f});
        GhostDetector.addPoints(g, pts);
        GhostDetector.Result res = GhostDetector.suggest(g);
        is("ghost: 5 hits -> region found", res.hasRegion());
        is("ghost: region contains the spot", res.rect.contains(0.5f, 0.5f));
        is("ghost: region is small", res.rect.areaFraction() < 0.10f);
        is("ghost: not too spread", !res.tooSpread);
        is("ghost: total counted", res.total == 5);

        // 两团：取点数更多的那团
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int i = 0; i < 3; i++) pts.add(new float[]{0.2f, 0.2f});
        for (int i = 0; i < 9; i++) pts.add(new float[]{0.8f, 0.8f});
        GhostDetector.addPoints(g, pts);
        res = GhostDetector.suggest(g);
        is("ghost: picks bigger cluster",
                res.rect.contains(0.8f, 0.8f) && !res.rect.contains(0.2f, 0.2f));

        // 满屏连续铺满 -> 判为太散（说明检测期间有人碰屏）
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < GhostDetector.COLS; i++) {
                for (int j = 0; j < GhostDetector.ROWS; j++) {
                    pts.add(new float[]{(i + 0.5f) / GhostDetector.COLS, (j + 0.5f) / GhostDetector.ROWS});
                }
            }
        }
        GhostDetector.addPoints(g, pts);
        is("ghost: scattered -> tooSpread", GhostDetector.suggest(g).tooSpread);

        // 一整条横带（用户实际的坏区形态）不应被判为太散
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < GhostDetector.COLS; i++) {
                for (int j = 18; j < 32; j++) {
                    pts.add(new float[]{(i + 0.5f) / GhostDetector.COLS, (j + 0.5f) / GhostDetector.ROWS});
                }
            }
        }
        GhostDetector.addPoints(g, pts);
        GhostDetector.Result band = GhostDetector.suggest(g);
        is("ghost: full-width band -> region found", band.hasRegion());
        is("ghost: full-width band not too spread", !band.tooSpread);
        is("ghost: full-width band covers band", band.rect.contains(0.5f, 0.5f));

        // 网格序列化往返
        int[] round = GhostDetector.decodeGrid(GhostDetector.encodeGrid(g));
        is("ghost: grid roundtrip", Arrays.equals(g, round));
        is("ghost: decode garbage -> empty", GhostDetector.gridTotal(GhostDetector.decodeGrid("x,y,z")) == 0);
        is("ghost: decode null -> empty", GhostDetector.gridTotal(GhostDetector.decodeGrid(null)) == 0);

        // 边界点不应越界
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        pts.add(new float[]{1.0f, 1.0f});
        pts.add(new float[]{-0.5f, 2.0f});
        GhostDetector.addPoints(g, pts);
        is("ghost: out-of-range points clamped", GhostDetector.gridTotal(g) == 2);

        // 又宽又薄的一条横线（用户实际形态）-> 判为横带，并自动扩到全宽
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int k = 0; k < 3; k++) {
            for (int i = 0; i < GhostDetector.COLS; i++) {
                for (int j = 24; j <= 25; j++) {
                    pts.add(new float[]{(i + 0.5f) / GhostDetector.COLS, (j + 0.5f) / GhostDetector.ROWS});
                }
            }
        }
        GhostDetector.addPoints(g, pts);
        GhostDetector.Result thin = GhostDetector.suggest(g);
        is("ghost: thin wide line -> detected", thin.hasRegion());
        is("ghost: thin wide line -> band", thin.band);
        is("ghost: band spans full width",
                thin.rect.x <= 0.001f && thin.rect.x + thin.rect.w >= 0.999f);
        is("ghost: band covers the line", thin.rect.contains(0.5f, 25.5f / GhostDetector.ROWS));
        is("ghost: band not too spread", !thin.tooSpread);

        // 边距必须留够：5 次点打在同一格，建议区域应明显大于那一格
        g = GhostDetector.newGrid();
        pts = new ArrayList<>();
        for (int i = 0; i < 5; i++) pts.add(new float[]{0.5f, 0.5f});
        GhostDetector.addPoints(g, pts);
        GhostDetector.Result one = GhostDetector.suggest(g);
        is("ghost: margin applied (region wider than one cell)",
                one.rect.w > 1.5f / GhostDetector.COLS && one.rect.h > 1.5f / GhostDetector.ROWS);
        is("ghost: not a band", !one.band);
    }

    private static void gridMask() {
        // --- 基本读写 ---
        GridMask m = GridMask.empty();
        is("mask: empty", m.isEmpty() && m.count() == 0);
        is("mask: default not selected", !m.get(0, 0));

        m.set(3, 5, true);
        is("mask: set/get", m.get(3, 5) && !m.get(5, 3));
        is("mask: count", m.count() == 1);
        m.toggle(3, 5);
        is("mask: toggle off", !m.get(3, 5));

        m.set(-1, -1, true);
        m.set(GridMask.COLS, GridMask.ROWS, true);
        is("mask: out-of-range ignored", m.isEmpty());

        // --- 编码往返 ---
        m = GridMask.empty();
        m.set(0, 0, true);
        m.set(GridMask.COLS - 1, GridMask.ROWS - 1, true);
        m.set(5, 12, true);
        GridMask rt = GridMask.decode(m.encode());
        boolean same = true;
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int c = 0; c < GridMask.COLS; c++) {
                if (m.get(c, r) != rt.get(c, r)) same = false;
            }
        }
        is("mask: encode/decode roundtrip", same);
        is("mask: decode null -> empty", GridMask.decode(null).isEmpty());
        is("mask: decode garbage -> empty", GridMask.decode("zz-yy").isEmpty());

        // --- 矩形合并 ---
        m = GridMask.empty();
        for (int r = 4; r < 8; r++) for (int c = 2; c < 6; c++) m.set(c, r, true);
        List<NormRect> rects = m.toRects();
        is("mask: solid block -> 1 rect", rects.size() == 1);
        is("mask: block rect geometry",
                rects.get(0).x == 2f / GridMask.COLS && rects.get(0).y == 4f / GridMask.ROWS
                        && rects.get(0).w == 4f / GridMask.COLS && rects.get(0).h == 4f / GridMask.ROWS);

        m = GridMask.empty();
        for (int c = 0; c < GridMask.COLS; c++) m.set(c, 10, true);
        is("mask: full row -> 1 rect", m.toRects().size() == 1);

        m = GridMask.empty();
        for (int c = 0; c < 4; c++) m.set(c, 0, true);
        for (int r = 1; r < 4; r++) m.set(0, r, true);
        is("mask: L shape -> 2 rects", m.toRects().size() == 2);

        // 关键不变量：矩形必须覆盖全部选中格，且不能包含任何未选中的格
        // （矩形窗口会屏蔽矩形内的一切，多出一点就会误挡正常区域）
        m = GridMask.empty();
        m.set(1, 1, true); m.set(2, 1, true); m.set(1, 2, true);
        m.set(7, 9, true); m.set(8, 9, true); m.set(9, 9, true); m.set(9, 10, true);
        for (int c = 0; c < GridMask.COLS; c++) m.set(c, 20, true);
        rects = m.toRects();
        is("mask: rects cover all selected", coversAll(m, rects));
        is("mask: rects contain no unselected", containsNoExtra(m, rects));

        // --- 外扩 / 内缩 / 平移 ---
        m = GridMask.empty();
        m.set(5, 10, true);
        GridMask ex = m.expand(1);
        is("mask: expand 1 -> 9 cells", ex.count() == 9);
        is("mask: expand keeps center", ex.get(5, 10));
        is("mask: expand reaches neighbors", ex.get(4, 9) && ex.get(6, 11));
        is("mask: shrink back to 1", ex.shrink(1).count() == 1);
        is("mask: shrink single -> empty", m.shrink(1).isEmpty());

        GridMask sh = m.shift(0, 1);
        is("mask: shift down", sh.get(5, 11) && !sh.get(5, 10));
        is("mask: shift of empty stays empty", GridMask.empty().shift(1, 1).isEmpty());

        // --- 与检测热力网格联动 ---
        int[] heat = GhostDetector.newGrid();
        List<float[]> pts = new ArrayList<>();
        for (int i = 0; i < 5; i++) pts.add(new float[]{0.5f, 0.5f});
        GhostDetector.addPoints(heat, pts);
        GridMask fm = GridMask.fromHeat(heat, GhostDetector.COLS, GhostDetector.ROWS, 1);
        is("mask: fromHeat selects the hot cell", fm.get(6, 12));
        is("mask: fromHeat count", fm.count() == 1);
        is("mask: fromHeat high threshold -> empty",
                GridMask.fromHeat(heat, GhostDetector.COLS, GhostDetector.ROWS, 99).isEmpty());
        is("mask: fromHeat bad input -> empty",
                GridMask.fromHeat(null, 24, 48, 1).isEmpty());

        // --- 命中换算（编辑器点击 → 格子）---
        is("mask: colAt 0 -> 0", GridMask.colAt(0f) == 0);
        is("mask: colAt 1 -> last", GridMask.colAt(1f) == GridMask.COLS - 1);
        is("mask: colAt beyond clamps", GridMask.colAt(1.5f) == GridMask.COLS - 1);
        is("mask: colAt negative clamps", GridMask.colAt(-0.3f) == 0);
        is("mask: rowAt mid", GridMask.rowAt(0.5f) == GridMask.ROWS / 2);
        is("mask: rowAt beyond clamps", GridMask.rowAt(9f) == GridMask.ROWS - 1);

        // 命中与绘制必须互逆：格中心反算回来还是同一格
        boolean hitInverse = true;
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int c = 0; c < GridMask.COLS; c++) {
                if (GridMask.colAt((c + 0.5f) / GridMask.COLS) != c) hitInverse = false;
                if (GridMask.rowAt((r + 0.5f) / GridMask.ROWS) != r) hitInverse = false;
            }
        }
        is("mask: cell center maps back to same cell", hitInverse);

        // --- 整行 / 整列 ---
        m = GridMask.empty();
        m.setRow(3, true);
        is("mask: setRow selects whole row", m.count() == GridMask.COLS && m.anyInRow(3));
        is("mask: other rows untouched", !m.anyInRow(2) && !m.anyInRow(4));
        m.setCol(2, true);
        is("mask: setCol selects whole column", m.anyInCol(2));
        is("mask: setCol adds to existing", m.count() == GridMask.COLS + GridMask.ROWS - 1);
        m.setRow(3, false);
        // 清掉第 3 行后，第 2 列在该行的那一格也一并没了 → 24 - 1 = 23
        is("mask: setRow false clears row", !m.anyInRow(3) && m.count() == GridMask.ROWS - 1);
        m.setRow(-1, true);
        m.setCol(GridMask.COLS, true);
        is("mask: setRow/setCol out-of-range ignored", m.count() == GridMask.ROWS - 1);

        // --- 框选 ---
        m = GridMask.empty();
        m.setRect(new NormRect(0f, 0f, 2f / GridMask.COLS, 2f / GridMask.ROWS), true);
        is("mask: setRect selects 2x2 cells", m.count() == 4);
        is("mask: setRect covers top-left", m.get(0, 0) && m.get(1, 1));
        is("mask: setRect stops at edge", !m.get(2, 0) && !m.get(0, 2));
        m.setRect(new NormRect(0f, 0f, 1f, 1f), false);
        is("mask: setRect false clears all", m.isEmpty());
        m.setRect(null, true);
        is("mask: setRect null is no-op", m.isEmpty());

        // --- 外接矩形 ---
        is("mask: bounds of empty is empty", GridMask.empty().bounds().isEmpty());
        m = GridMask.empty();
        m.set(2, 3, true);
        m.set(5, 7, true);
        NormRect b = m.bounds();
        is("mask: bounds geometry",
                Math.abs(b.x - 2f / GridMask.COLS) < 1e-5f
                        && Math.abs(b.y - 3f / GridMask.ROWS) < 1e-5f
                        && Math.abs(b.w - 4f / GridMask.COLS) < 1e-5f
                        && Math.abs(b.h - 5f / GridMask.ROWS) < 1e-5f);
        is("mask: bounds contains all selected", b.contains(2.5f / GridMask.COLS, 3.5f / GridMask.ROWS)
                && b.contains(5.5f / GridMask.COLS, 7.5f / GridMask.ROWS));

        // --- 并集 / 相等 ---
        GridMask a1 = GridMask.empty();
        a1.set(0, 0, true);
        GridMask a2 = GridMask.empty();
        a2.set(1, 1, true);
        is("mask: union keeps both", a1.union(a2).count() == 2 && a1.union(a2).get(0, 0) && a1.union(a2).get(1, 1));
        is("mask: union does not mutate source", a1.count() == 1);
        is("mask: union null is copy", a1.union(null).equalsMask(a1));
        is("mask: equalsMask same", a1.equalsMask(a1.copy()));
        is("mask: equalsMask different", !a1.equalsMask(a2));
        is("mask: equalsMask null", !a1.equalsMask(null));

        // --- 碎格收敛：棋盘格必须被收敛到窗口上限以内 ---
        m = GridMask.empty();
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int c = 0; c < GridMask.COLS; c++) {
                if (((r + c) & 1) == 0) m.set(c, r, true);
            }
        }
        is("mask: checkerboard explodes rect count", m.toRects().size() > 24);
        GridMask co = m.coarsenTo(24, 3);
        is("mask: coarsenTo brings rect count under limit", co.toRects().size() <= 24);
        is("mask: coarsenTo only grows", co.count() >= m.count());
        // 已经是整块时不应被改动
        GridMask row = GridMask.empty();
        row.setRow(10, true);
        is("mask: coarsenTo no-op when already fine", row.coarsenTo(24, 3).equalsMask(row));

        // --- fromRect（旧版单矩形 → 选格的迁移路径）---
        GridMask fr = GridMask.fromRect(new NormRect(0.02f, 0.40f, 0.96f, 0.18f));
        is("mask: fromRect selects something", !fr.isEmpty());
        is("mask: fromRect covers rect center", fr.get(6, 11));
        is("mask: fromRect null/empty -> empty",
                GridMask.fromRect(null).isEmpty() && GridMask.fromRect(NormRect.empty()).isEmpty());

        // ⭐ 回归：设备上真实的旧配置是一条 **4% 高**的横带（0.0,0.521,1.0,0.04），
        // 恰好落在两行「格心」之间。按格心判定会一个格子都选不上 → 迁移后屏蔽静默失效。
        GridMask thin = GridMask.fromRect(new NormRect(0f, 0.521f, 1f, 0.04f));
        is("mask: fromRect thin band not empty", !thin.isEmpty());
        is("mask: fromRect thin band spans full width", thin.count() % GridMask.COLS == 0);
        is("mask: fromRect thin band covers the line",
                thin.get(0, 12) || thin.get(0, 13));

        // 重叠判定不能把相邻格子误选进来：正好一格宽的矩形只应选中那一列
        GridMask one = GridMask.fromRect(new NormRect(3f / GridMask.COLS, 5f / GridMask.ROWS,
                1f / GridMask.COLS, 1f / GridMask.ROWS));
        is("mask: fromRect exact cell -> 1 cell", one.count() == 1 && one.get(3, 5));
    }

    /**
     * 「范围框」（{@code toRects(clip)}）与「人话摘要」（{@code describe()}）。
     *
     * <p>范围框是「缩小屏蔽范围」的唯一手段：最终屏蔽区 = 选格 ∩ 范围框。
     * 它一旦算错，用户看到的就是「拖小了却还是被挡」或者「拖完一片空白」。
     */
    private static void clipAndDescribe() {
        // --- 无框 / 整屏框 / 空框：三种都应当等于「不裁剪」 ---
        GridMask band = GridMask.empty();
        for (int r = 10; r < 14; r++) {
            for (int c = 0; c < GridMask.COLS; c++) band.set(c, r, true);
        }
        List<NormRect> raw = band.toRects();
        is("clip: null clip == no clip", band.toRects(null).size() == raw.size());
        is("clip: null clip keeps geometry", band.toRects(null).get(0).sameAs(raw.get(0)));
        is("clip: full-screen clip == no clip",
                band.toRects(new NormRect(0f, 0f, 1f, 1f)).size() == raw.size());
        is("clip: empty clip == no clip",
                band.toRects(NormRect.empty()).size() == raw.size());

        // --- 纵向裁剪：只留 y>=0.5 的部分 ---
        List<NormRect> cut = band.toRects(new NormRect(0f, 0.5f, 1f, 0.5f));
        is("clip: vertical cut keeps something", !cut.isEmpty());
        is("clip: vertical cut stays inside clip", allInside(cut, new NormRect(0f, 0.5f, 1f, 0.5f)));
        is("clip: vertical cut actually shrank something",
                cut.get(0).h < raw.get(0).h - 1e-5f || cut.get(0).y > raw.get(0).y + 1e-5f);

        // --- 横向裁剪：只留左边 3 列 ---
        NormRect left3 = new NormRect(0f, 0f, 3f / GridMask.COLS, 1f);
        List<NormRect> left = band.toRects(left3);
        is("clip: column cut keeps something", !left.isEmpty());
        is("clip: column cut stays inside clip", allInside(left, left3));

        // --- 交空 → 一个矩形都不剩（此时遮罩会被整个撤掉）---
        is("clip: disjoint clip -> no rects",
                band.toRects(new NormRect(0f, 0f, 1f, 0.2f)).isEmpty());

        // --- 越界的框必须先夹紧，不能裁出屏幕外的窗口 ---
        List<NormRect> over = band.toRects(new NormRect(0.9f, 0.9f, 0.5f, 0.5f));
        is("clip: out-of-range clip clamped", allInside(over, new NormRect(0f, 0f, 1f, 1f)));

        // ⭐「框内全选」的核心承诺：空选格 ∪ fromRect(框)，再按框裁剪 → 恰好就是那个框本身。
        // 也就是「拖出一个矩形 → 一键精确圈选」这条路径必须逐位精确。
        NormRect box = new NormRect(0.25f, 0.3f, 0.5f, 0.4f);
        GridMask filled = GridMask.empty().union(GridMask.fromRect(box));
        List<NormRect> got = filled.toRects(box);
        is("clip: fill-clip yields exactly the box", got.size() == 1 && got.get(0).sameAs(box));

        // 同一份选格，换个更小的框 → 结果必须严格更小（这就是「缩小范围」）
        NormRect smaller = new NormRect(0.35f, 0.4f, 0.2f, 0.1f);
        List<NormRect> small = filled.toRects(smaller);
        is("clip: smaller box -> smaller result",
                small.size() == 1 && small.get(0).sameAs(smaller)
                        && small.get(0).areaFraction() < got.get(0).areaFraction());

        // 裁剪后的矩形仍必须「不越出选格」：多出来的部分会误挡正常区域
        is("clip: clipped rects contain no unselected", containsNoExtra(band, cut));

        // --- describe()：人话摘要 ---
        is("describe: empty says so", GridMask.empty().describe().contains("未选择"));

        GridMask oneRow = GridMask.empty();
        oneRow.setRow(12, true);
        String rowText = oneRow.describe();
        is("describe: full row -> 全宽", rowText.contains("全宽"));
        is("describe: full row -> 第 13 行", rowText.contains("第 13 行"));
        is("describe: full row -> 12 格", rowText.contains("12 格"));
        is("describe: full row not treated as partial", !oneRow.hasPartialRows());

        GridMask twoRows = GridMask.empty();
        twoRows.setRow(12, true);
        twoRows.setRow(13, true);
        String twoText = twoRows.describe();
        is("describe: consecutive rows merged", twoText.contains("第 13") && twoText.contains("14 行"));
        is("describe: consecutive rows -> 24 格", twoText.contains("24 格"));

        GridMask oneCol = GridMask.empty();
        oneCol.setCol(2, true);
        String colText = oneCol.describe();
        is("describe: full col -> 全高", colText.contains("全高"));
        is("describe: full col -> 第 3 列", colText.contains("第 3 列"));
        is("describe: full col not treated as partial", !oneCol.hasPartialCols());

        // 一整行 + 一整列 → 行列都「有选中但不满」，走逐行明细分支，不应崩也不应空
        GridMask cross = GridMask.empty();
        cross.setRow(5, true);
        cross.setCol(5, true);
        is("describe: cross is partial both ways", cross.hasPartialRows() && cross.hasPartialCols());
        is("describe: cross not empty text", cross.describe().length() > 4);

        GridMask irr = GridMask.empty();
        for (int c = 2; c <= 4; c++) irr.set(c, 5, true);
        irr.set(2, 9, true);
        String irrText = irr.describe();
        is("describe: irregular lists row 6", irrText.contains("第 6 行"));
        is("describe: irregular lists row 10", irrText.contains("第 10 行"));
        is("describe: irregular lists col range", irrText.contains("第 3") && irrText.contains("5 列"));
        is("describe: irregular counts 4", irrText.contains("4 格"));

        // 行数很多时不能无限长（摘要要能塞进界面）
        GridMask many = GridMask.empty();
        for (int r = 0; r < GridMask.ROWS; r++) many.set(0, r, true);
        is("describe: many rows truncated", many.describe().length() < 200);

        // --- isRowFull / isColFull 的边界 ---
        is("rowFull: out of range -> false", !oneRow.isRowFull(-1) && !oneRow.isRowFull(GridMask.ROWS));
        is("colFull: out of range -> false", !oneCol.isColFull(-1) && !oneCol.isColFull(GridMask.COLS));
        is("rowFull: empty row -> false", !GridMask.empty().isRowFull(3));
        is("colFull: empty col -> false", !GridMask.empty().isColFull(3));
    }

    /** 所有矩形都完全落在 {@code box} 内（允许 1e-5 的浮点误差）。 */
    private static boolean allInside(List<NormRect> rects, NormRect box) {
        for (NormRect n : rects) {
            if (n.x < box.x - 1e-5f || n.y < box.y - 1e-5f) return false;
            if (n.x + n.w > box.x + box.w + 1e-5f) return false;
            if (n.y + n.h > box.y + box.h + 1e-5f) return false;
        }
        return true;
    }

    /** 所有选中格都被某个矩形覆盖。 */
    private static boolean coversAll(GridMask m, List<NormRect> rects) {
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int c = 0; c < GridMask.COLS; c++) {
                if (!m.get(c, r)) continue;
                boolean hit = false;
                for (NormRect n : rects) {
                    if (n.contains((c + 0.5f) / GridMask.COLS, (r + 0.5f) / GridMask.ROWS)) hit = true;
                }
                if (!hit) return false;
            }
        }
        return true;
    }

    /** 每个矩形内部都不含未选中的格（否则会多屏蔽一块正常区域）。 */
    private static boolean containsNoExtra(GridMask m, List<NormRect> rects) {
        for (NormRect n : rects) {
            for (int r = 0; r < GridMask.ROWS; r++) {
                for (int c = 0; c < GridMask.COLS; c++) {
                    if (m.get(c, r)) continue;
                    if (n.contains((c + 0.5f) / GridMask.COLS, (r + 0.5f) / GridMask.ROWS)) return false;
                }
            }
        }
        return true;
    }

    /**
     * 旋转：坏区固定在**玻璃**上，屏幕内容转了 90°，屏蔽区必须在屏幕坐标里也转 90°，
     * 否则横屏时屏蔽带会留在原处、完全盖不到坏区（用户实测反馈）。
     *
     * <p>角度约定与 Android 一致：{@code Display.getRotation()} 返回的是**画面**被旋转的角度，
     * 与设备物理旋转方向相反。q=1 即 ROTATION_90，映射 (x,y) → (1-y, x)。
     */
    private static void gridRotate() {
        // ---------- NormRect ----------
        NormRect band = new NormRect(0f, 0.5f, 1f, 0.25f);   // y:[0.5,0.75] 全宽
        // ⭐ ROTATION_90 = 设备顶部朝屏幕**左侧**（挖孔实测）⇒ 玻璃「上→下」= 屏幕「左→右」
        NormRect r1 = band.rotated(1);
        eq("rect rot1 x", r1.x, 0.5f);
        eq("rect rot1 y", r1.y, 0f);
        eq("rect rot1 w", r1.w, 0.25f);
        eq("rect rot1 h", r1.h, 1f);

        // ROTATION_270 = 设备顶部朝右 ⇒ 玻璃「上→下」= 屏幕「右→左」
        NormRect r3 = band.rotated(3);
        eq("rect rot3 x", r3.x, 0.25f);
        eq("rect rot3 y", r3.y, 0f);
        eq("rect rot3 w", r3.w, 0.25f);
        eq("rect rot3 h", r3.h, 1f);

        NormRect r2 = band.rotated(2);
        eq("rect rot2 x", r2.x, 0f);
        eq("rect rot2 y", r2.y, 0.25f);

        is("rect rot0 == self", band.rotated(0).sameAs(band));
        is("rect rot4 == self", band.rotated(4).sameAs(band));
        is("rect rot-1 == rot3", band.rotated(-1).sameAs(band.rotated(3)));
        is("rect rot1 then rot3 == self", band.rotated(1).rotated(3).sameAs(band));
        is("rect rot2 then rot2 == self", band.rotated(2).rotated(2).sameAs(band));

        // ---------- GridMask ----------
        is("mask rot1 of empty stays empty", GridMask.empty().rotated(1).isEmpty());

        GridMask all = GridMask.empty();
        all.selectAll();
        is("mask rot1 of full == full", all.rotated(1).equalsMask(all));
        is("mask rot3 of full == full", all.rotated(3).equalsMask(all));
        is("mask rot2 of full == full", all.rotated(2).equalsMask(all));

        // 用户当前那套：第 13–14 行（0-indexed 12..13）全宽 —— 一条横带
        GridMask bandMask = GridMask.empty();
        bandMask.setRow(12, true);
        bandMask.setRow(13, true);
        eq("band mask count", bandMask.count(), 24);

        // 横带转 90° → 一条**竖带**，且正好 24 格（不能多也不能少）
        GridMask q1 = bandMask.rotated(1);
        eq("band rot1 count", q1.count(), 24);
        is("band rot1 -> col7 full (0-idx 6)", q1.isColFull(6));

        GridMask q3 = bandMask.rotated(3);
        eq("band rot3 count", q3.count(), 24);
        is("band rot3 -> col6 full (0-idx 5)", q3.isColFull(5));

        // 转 180° → 还是横带，但跑到对称位置（第 11–12 行）
        GridMask q2 = bandMask.rotated(2);
        eq("band rot2 count", q2.count(), 24);
        is("band rot2 -> row11 full (0-idx 10)", q2.isRowFull(10));
        is("band rot2 -> row12 full (0-idx 11)", q2.isRowFull(11));

        // 竖带转 90° → 横带（1/12 宽 = 2 行高）
        GridMask col = GridMask.empty();
        col.setCol(3, true);
        GridMask colR = col.rotated(1);
        eq("col rot1 count", colR.count(), 24);
        eq("col rot1 -> 2 full rows", fullRowCount(colR), 2);

        // 重叠语义的下界：每个选中格「格心」映射过去必须落在结果里
        is("rot1 covers mapped centers", coversMappedCenters(bandMask, 1));
        is("rot3 covers mapped centers", coversMappedCenters(bandMask, 3));
        is("rot2 covers mapped centers", coversMappedCenters(bandMask, 2));

        // 旋转不丢格：结果格数 >= 原格数（重叠语义只会变多，不会变少）
        is("rot never loses cells", bandMask.rotated(1).count() >= bandMask.count());

        // ⭐⭐ 回归（v1.3.4）：这次修的就是「q=1 与 q=3 的公式写反」。
        // 挖孔实测：ROTATION_90 时挖孔落在屏幕**左边缘** ⇒ 设备顶部朝左
        // ⇒ 玻璃上「中偏下」的坏区（y≈0.5~0.583）横屏时必须落在屏幕**中偏右**。
        // 修 bug 前它落在中偏左（x≈0.417~0.5），正是用户看到的「搞反了」。
        NormRect lowBand = new NormRect(0f, 0.5f, 1f, 1f / 12f);
        is("ROTATION_90: lower band -> RIGHT half", lowBand.rotated(1).x >= 0.5f);
        is("ROTATION_270: lower band -> LEFT half", lowBand.rotated(3).x < 0.5f);
        is("mask rot1 band -> RIGHT half", q1.bounds().x >= 0.5f);
        is("mask rot3 band -> LEFT half", q3.bounds().x < 0.5f);
    }

    private static int fullRowCount(GridMask m) {
        int n = 0;
        for (int r = 0; r < GridMask.ROWS; r++) {
            if (m.isRowFull(r)) n++;
        }
        return n;
    }

    /** 每个选中格的格心映射过去，必须落在旋转结果里。 */
    private static boolean coversMappedCenters(GridMask src, int q) {
        GridMask dst = src.rotated(q);
        for (int r = 0; r < GridMask.ROWS; r++) {
            for (int c = 0; c < GridMask.COLS; c++) {
                if (!src.get(c, r)) continue;
                float x = (c + 0.5f) / GridMask.COLS;
                float y = (r + 0.5f) / GridMask.ROWS;
                float u, v;
                if (q == 1) {
                    u = y; v = 1f - x;
                } else if (q == 2) {
                    u = 1f - x; v = 1f - y;
                } else {
                    u = 1f - y; v = x;
                }
                int cc = Math.min(GridMask.COLS - 1, (int) Math.floor(u * GridMask.COLS));
                int rr = Math.min(GridMask.ROWS - 1, (int) Math.floor(v * GridMask.ROWS));
                if (!dst.get(cc, rr)) return false;
            }
        }
        return true;
    }

    private static void eq(String name, float actual, float expected) {
        boolean ok = Math.abs(actual - expected) < 1e-5f;
        report(name, ok, "expected=" + expected + " actual=" + actual);
    }

    private static void is(String name, boolean cond) {
        report(name, cond, "");
    }

    private static void report(String name, boolean ok, String extra) {
        if (ok) {
            passed++;
            System.out.println("  PASS  " + name);
        } else {
            failed++;
            System.out.println("  FAIL  " + name + (extra.isEmpty() ? "" : "  (" + extra + ")"));
        }
    }

    private SelfTest() {
    }
}
