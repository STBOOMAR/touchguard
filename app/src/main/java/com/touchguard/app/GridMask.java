package com.touchguard.app;

import java.util.ArrayList;
import java.util.List;

/**
 * 屏幕「选格位图」：把屏幕划成 {@link #COLS}×{@link #ROWS} 个格子，用户点选格子来拼出不规则屏蔽区域。
 *
 * <p>为什么用格子而不是多边形：在触摸失灵的设备上**拖控制点会被鬼触打断**，而点一下格子是一瞬间的动作。
 * 而且格子法可以**完全确定地**落到「若干个矩形窗口」上，不依赖任何未验证的系统行为。
 *
 * <p>本类是纯逻辑，不 import 任何 Android 类，可在本地 JVM 上跑单元测试。
 */
public final class GridMask {

    /** 横向格数。 */
    public static final int COLS = 12;
    /** 纵向格数。 */
    public static final int ROWS = 24;

    /**
     * 光栅化容差。区间端点常常「理论上正好落在格边界上」，但 float 算出来会差一点点
     * （实测：{@code 0.6666666 × 24 = 15.999998}，直接 floor 会少算一整行，
     * 导致「第 3 列全高转 90°」得到 36 格而不是 24 格）。
     */
    private static final float EPS = 1e-4f;

    private final boolean[] cells = new boolean[COLS * ROWS];

    public static GridMask empty() {
        return new GridMask();
    }

    public boolean get(int c, int r) {
        if (c < 0 || c >= COLS || r < 0 || r >= ROWS) return false;
        return cells[r * COLS + c];
    }

    public void set(int c, int r, boolean v) {
        if (c < 0 || c >= COLS || r < 0 || r >= ROWS) return;
        cells[r * COLS + c] = v;
    }

    public void toggle(int c, int r) {
        if (c < 0 || c >= COLS || r < 0 || r >= ROWS) return;
        cells[r * COLS + c] = !cells[r * COLS + c];
    }

    public void clear() {
        java.util.Arrays.fill(cells, false);
    }

    public int count() {
        int n = 0;
        for (boolean b : cells) if (b) n++;
        return n;
    }

    public boolean isEmpty() {
        return count() == 0;
    }

    public GridMask copy() {
        GridMask m = new GridMask();
        System.arraycopy(cells, 0, m.cells, 0, cells.length);
        return m;
    }

    /** 全选。 */
    public void selectAll() {
        java.util.Arrays.fill(cells, true);
    }

    /** 四边各向外扩 n 圈（形态学膨胀）；用于「外扩」按钮。 */
    public GridMask expand(int n) {
        if (n <= 0) return copy();
        GridMask m = new GridMask();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (!cells[r * COLS + c]) continue;
                for (int dr = -n; dr <= n; dr++) {
                    for (int dc = -n; dc <= n; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr < 0 || rr >= ROWS || cc < 0 || cc >= COLS) continue;
                        m.cells[rr * COLS + cc] = true;
                    }
                }
            }
        }
        return m;
    }

    /** 四边各向内收 n 圈（形态学腐蚀）；用于「内缩」按钮。越界一侧视为不阻挡。 */
    public GridMask shrink(int n) {
        if (n <= 0) return copy();
        GridMask m = new GridMask();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (!cells[r * COLS + c]) continue;
                boolean keep = true;
                for (int dr = -n; dr <= n && keep; dr++) {
                    for (int dc = -n; dc <= n && keep; dc++) {
                        int rr = r + dr, cc = c + dc;
                        if (rr < 0 || rr >= ROWS || cc < 0 || cc >= COLS) continue;
                        if (!cells[rr * COLS + cc]) keep = false;
                    }
                }
                if (keep) m.cells[r * COLS + c] = true;
            }
        }
        return m;
    }

    /** 上下左右整体平移 n 格（正数 = 右 / 下）。 */
    public GridMask shift(int dc, int dr) {
        GridMask m = new GridMask();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (!cells[r * COLS + c]) continue;
                int rr = r + dr, cc = c + dc;
                if (rr < 0 || rr >= ROWS || cc < 0 || cc >= COLS) continue;
                m.cells[rr * COLS + cc] = true;
            }
        }
        return m;
    }

    /** 并集（把另一份选格并进来）。用于「把检测建议加进当前选择」。 */
    public GridMask union(GridMask o) {
        GridMask m = copy();
        if (o == null) return m;
        for (int i = 0; i < cells.length; i++) if (o.cells[i]) m.cells[i] = true;
        return m;
    }

    /** 两份选格是否逐格相同。 */
    public boolean equalsMask(GridMask o) {
        if (o == null) return false;
        for (int i = 0; i < cells.length; i++) if (cells[i] != o.cells[i]) return false;
        return true;
    }

    /**
     * 反复外扩直到矩形数降到 {@code maxRects} 以内（或到达迭代上限）。
     *
     * <p>为什么要这个：选格太碎（例如隔一格选一格）会分解出几十个矩形，也就是几十个遮罩窗口。
     * 系统对每个进程的悬浮窗数量有限制，超了就会有一部分窗口加不上——表现为「明明选了却还是被抢」。
     * 与其静默失败，不如把碎格自动「长胖」成几块连通的区域。
     */
    public GridMask coarsenTo(int maxRects, int maxIter) {
        GridMask cur = copy();
        for (int i = 0; i < maxIter; i++) {
            if (cur.toRects().size() <= maxRects) return cur;
            cur = cur.expand(1);
        }
        return cur;
    }

    // ---------------- 命中与批量操作（编辑器交互用） ----------------

    /** 归一化横坐标 → 列号（自动夹紧，永不越界）。 */
    public static int colAt(float u) {
        int c = (int) Math.floor(u * COLS);
        return c < 0 ? 0 : (c >= COLS ? COLS - 1 : c);
    }

    /** 归一化纵坐标 → 行号（自动夹紧，永不越界）。 */
    public static int rowAt(float v) {
        int r = (int) Math.floor(v * ROWS);
        return r < 0 ? 0 : (r >= ROWS ? ROWS - 1 : r);
    }

    public void setRow(int r, boolean v) {
        if (r < 0 || r >= ROWS) return;
        for (int c = 0; c < COLS; c++) cells[r * COLS + c] = v;
    }

    public void setCol(int c, boolean v) {
        if (c < 0 || c >= COLS) return;
        for (int r = 0; r < ROWS; r++) cells[r * COLS + c] = v;
    }

    public boolean anyInRow(int r) {
        if (r < 0 || r >= ROWS) return false;
        for (int c = 0; c < COLS; c++) if (cells[r * COLS + c]) return true;
        return false;
    }

    public boolean anyInCol(int c) {
        if (c < 0 || c >= COLS) return false;
        for (int r = 0; r < ROWS; r++) if (cells[r * COLS + c]) return true;
        return false;
    }

    /** 把归一化矩形覆盖到的格子整体置为 v（框选）。按格子中心判定，适合「拖过哪些格就刷哪些格」。 */
    public void setRect(NormRect n, boolean v) {
        if (n == null) return;
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (n.contains((c + 0.5f) / COLS, (r + 0.5f) / ROWS)) cells[r * COLS + c] = v;
            }
        }
    }

    /**
     * 由归一化矩形生成选格，**按「格子与矩形的重叠」判定：只要压到一点就选中**。
     *
     * <p>⚠️ 这里刻意**不用**「格子中心是否落在矩形内」——旧版（v1.2）的坏区是一条 **4% 高**的横带，
     * 恰好落在两行格心之间，中心判定会**一个格子都不选**，迁移过去等于把屏蔽悄悄关掉（实测踩到过）。
     * 按重叠判定则会把被压到的两行都选上。
     */
    public static GridMask fromRect(NormRect n) {
        GridMask m = new GridMask();
        if (n == null || n.isEmpty()) return m;
        NormRect r = n.clamped();
        for (int row = 0; row < ROWS; row++) {
            float v0 = row / (float) ROWS;
            float v1 = (row + 1) / (float) ROWS;
            if (overlap(v0, v1, r.y, r.y + r.h) <= 0f) continue;
            for (int col = 0; col < COLS; col++) {
                float u0 = col / (float) COLS;
                float u1 = (col + 1) / (float) COLS;
                if (overlap(u0, u1, r.x, r.x + r.w) > 0f) m.cells[row * COLS + col] = true;
            }
        }
        return m;
    }

    private static float overlap(float a0, float a1, float b0, float b1) {
        return Math.min(a1, b1) - Math.max(a0, b0);
    }

    /**
     * 把整份选格旋转 {@code quarterTurns} 个 90°（与 {@code Surface.ROTATION_*} 同义），
     * 返回旋转后在**当前屏幕坐标**里的选格。
     *
     * <p>**为什么需要它**：坏区是**玻璃上固定的一块**，屏幕内容转了，坏区在屏幕坐标里的
     * 位置也跟着转。若屏蔽区不跟着转，横屏时屏蔽带就会留在原处、**盖不到坏区**——
     * 用户会看到「屏蔽区域随着内容显示方向变了」（实测反馈）。
     *
     * <p>**为什么不是简单的下标互换**：网格固定 12×24，转 90° 后是 24×12，装不下，
     * 而且竖屏格与横屏格的宽高比不同，无法逐格对应。所以这里按**归一化坐标**做光栅化：
     * 每个选中格先映射成旋转后的矩形，再把它**压到的所有目标格**都选上。
     *
     * <p>⭐ **角度约定（真机实测钉死）**：{@code ROTATION_90} = **设备顶部在屏幕左侧**。
     * 实测依据：横屏时 {@code displayCutout} boundingRect 落在**屏幕左边缘**中央
     * （竖屏时在屏幕顶部中央），挖孔永远在手机顶部那一侧。
     * 映射同 {@link NormRect#rotated(int)}：q=1 是 {@code sx=gy, sy=1-gx}。
     *
     * <p>⚠️ 判定用**重叠**（压到就选），与 {@link #fromRect} 同一套语义——
     * 若按「格心落在内」判定，8.3% 宽的一条竖带会**一格都选不上**（历史踩过同样的坑）。
     *
     * <p>纯逻辑，可单测。
     */
    public GridMask rotated(int quarterTurns) {
        int q = ((quarterTurns % 4) + 4) % 4;
        if (q == 0) return copy();

        GridMask m = new GridMask();
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (!cells[r * COLS + c]) continue;

                float x0 = c / (float) COLS, x1 = (c + 1) / (float) COLS;
                float y0 = r / (float) ROWS, y1 = (r + 1) / (float) ROWS;
                float u0, u1, v0, v1;
                if (q == 1) {
                    // ROTATION_90：顶部朝左 ⇒ u = gy, v = 1 - gx
                    u0 = y0; u1 = y1; v0 = 1f - x1; v1 = 1f - x0;
                } else if (q == 2) {
                    u0 = 1f - x1; u1 = 1f - x0; v0 = 1f - y1; v1 = 1f - y0;
                } else {
                    // ROTATION_270：顶部朝右 ⇒ u = 1 - gy, v = gx
                    u0 = 1f - y1; u1 = 1f - y0; v0 = x0; v1 = x1;
                }

                int cA = clampIndex((int) Math.floor(u0 * COLS + EPS), COLS);
                int cB = clampIndex((int) Math.ceil(u1 * COLS - EPS) - 1, COLS);
                int rA = clampIndex((int) Math.floor(v0 * ROWS + EPS), ROWS);
                int rB = clampIndex((int) Math.ceil(v1 * ROWS - EPS) - 1, ROWS);
                for (int rr = rA; rr <= rB; rr++) {
                    for (int cc = cA; cc <= cB; cc++) {
                        m.cells[rr * COLS + cc] = true;
                    }
                }
            }
        }
        return m;
    }

    private static int clampIndex(int v, int n) {
        return v < 0 ? 0 : (v >= n ? n - 1 : v);
    }

    /** 所有选中格的外接矩形；没有选中格时返回空矩形。 */
    public NormRect bounds() {
        int c0 = COLS, r0 = ROWS, c1 = -1, r1 = -1;
        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                if (!cells[r * COLS + c]) continue;
                if (c < c0) c0 = c;
                if (c > c1) c1 = c;
                if (r < r0) r0 = r;
                if (r > r1) r1 = r;
            }
        }
        if (c1 < 0) return NormRect.empty();
        return new NormRect(c0 / (float) COLS, r0 / (float) ROWS,
                (c1 - c0 + 1) / (float) COLS, (r1 - r0 + 1) / (float) ROWS);
    }

    /** 该行是否整行选中（12 格全选）。 */
    public boolean isRowFull(int r) {
        if (r < 0 || r >= ROWS) return false;
        for (int c = 0; c < COLS; c++) if (!cells[r * COLS + c]) return false;
        return true;
    }

    /** 该列是否整列选中（24 格全选）。 */
    public boolean isColFull(int c) {
        if (c < 0 || c >= COLS) return false;
        for (int r = 0; r < ROWS; r++) if (!cells[r * COLS + c]) return false;
        return true;
    }

    /** 是否存在「选了但没选满一行」的格子。 */
    public boolean hasPartialRows() {
        for (int r = 0; r < ROWS; r++) {
            int n = 0;
            for (int c = 0; c < COLS; c++) if (cells[r * COLS + c]) n++;
            if (n > 0 && n < COLS) return true;
        }
        return false;
    }

    /** 是否存在「选了但没选满一列」的格子。 */
    public boolean hasPartialCols() {
        for (int c = 0; c < COLS; c++) {
            int n = 0;
            for (int r = 0; r < ROWS; r++) if (cells[r * COLS + c]) n++;
            if (n > 0 && n < ROWS) return true;
        }
        return false;
    }

    // ---------------- 人话描述（界面摘要用） ----------------

    /**
     * 把选格说成人话，例：{@code 第 13–14 行（全宽）· 24 格}、
     * {@code 第 5 行：第 2–4 列 · 3 格}。
     *
     * <p>纯逻辑，可单测。
     */
    public String describe() {
        if (isEmpty()) return "未选择任何格子";
        String body;
        if (!hasPartialRows()) {
            body = rangesText(true);
        } else if (!hasPartialCols()) {
            body = rangesText(false);
        } else {
            body = rowDetailText(2);
        }
        return body + " · " + count() + " 格";
    }

    /** 整行（或整列）选中时，把连续区间写成「第 13–14 行」。 */
    private String rangesText(boolean byRow) {
        int n = byRow ? ROWS : COLS;
        List<int[]> runs = new ArrayList<>();
        int start = -1;
        for (int i = 0; i <= n; i++) {
            boolean on = i < n && (byRow ? anyInRow(i) : anyInCol(i));
            if (on && start < 0) start = i;
            if (!on && start >= 0) {
                runs.add(new int[]{start, i - 1});
                start = -1;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.size() && i < 3; i++) {
            int[] q = runs.get(i);
            if (sb.length() > 0) sb.append('、');
            sb.append(rangeText(byRow ? "行" : "列", q[0], q[1]));
        }
        if (runs.size() > 3) sb.append("…");
        return sb.append(byRow ? "（全宽）" : "（全高）").toString();
    }

    /** 形状不规则时，逐行列出列区间（最多 maxRows 行）。 */
    private String rowDetailText(int maxRows) {
        StringBuilder sb = new StringBuilder();
        int shown = 0;
        for (int r = 0; r < ROWS; r++) {
            if (!anyInRow(r)) continue;
            if (shown >= maxRows) {
                sb.append("…");
                break;
            }
            if (sb.length() > 0) sb.append('、');
            sb.append("第 ").append(r + 1).append(" 行：");
            int start = -1;
            boolean first = true;
            for (int c = 0; c <= COLS; c++) {
                boolean on = c < COLS && get(c, r);
                if (on && start < 0) start = c;
                if (!on && start >= 0) {
                    if (!first) sb.append('、');
                    sb.append(rangeText("列", start, c - 1));
                    first = false;
                    start = -1;
                }
            }
            shown++;
        }
        return sb.toString();
    }

    private static String rangeText(String unit, int a, int b) {
        return a == b
                ? "第 " + (a + 1) + " " + unit
                : "第 " + (a + 1) + "–" + (b + 1) + " " + unit;
    }

    // ---------------- 矩形合并（决定开几个遮罩窗口） ----------------

    /**
     * 把选中的格子合并成**尽量少**的归一化矩形——贪心最大矩形分解：
     * 从上到下、从左到右找第一个未覆盖的选中格，先尽量向右扩宽，再尽量向下扩高，标记覆盖，重复。
     *
     * <p>一块矩形坏区 → 1 个矩形；一整条横带 → 1 个矩形；不规则形状 → 若干矩形。
     * 每个矩形对应一个吞触摸窗口，所以这一步直接决定窗口数量。
     */
    public List<NormRect> toRects() {
        return toRects(null);
    }

    /**
     * 同 {@link #toRects()}，但把每个矩形**再与 {@code clip} 求交**，丢掉交空的。
     *
     * <p>这就是「缩小范围」的实现：选格决定大形状（可能不规则），范围框是一把**可拖到亚格精度**的剪刀。
     * 想要一个精确的矩形时，把框拖到位再点「框内全选」，交集正好就是那个矩形本身。
     *
     * @param clip 归一化裁剪框；传 null 或空表示不裁剪
     */
    public List<NormRect> toRects(NormRect clip) {
        List<NormRect> out = new ArrayList<>();
        boolean cut = clip != null && !clip.isEmpty();
        NormRect c = cut ? clip.clamped() : null;

        for (NormRect r : toRectsRaw()) {
            if (!cut) {
                out.add(r);
                continue;
            }
            float x0 = Math.max(r.x, c.x);
            float y0 = Math.max(r.y, c.y);
            float x1 = Math.min(r.x + r.w, c.x + c.w);
            float y1 = Math.min(r.y + r.h, c.y + c.h);
            if (x1 - x0 <= 1e-6f || y1 - y0 <= 1e-6f) continue;   // 交空了
            out.add(new NormRect(x0, y0, x1 - x0, y1 - y0));
        }
        return out;
    }

    private List<NormRect> toRectsRaw() {
        boolean[] used = new boolean[cells.length];
        List<NormRect> out = new ArrayList<>();

        for (int r = 0; r < ROWS; r++) {
            for (int c = 0; c < COLS; c++) {
                int idx = r * COLS + c;
                if (!cells[idx] || used[idx]) continue;

                // 向右扩宽
                int w = 0;
                while (c + w < COLS) {
                    int i2 = r * COLS + c + w;
                    if (!cells[i2] || used[i2]) break;
                    w++;
                }
                if (w == 0) continue;

                // 向下扩高（要求整行 w 格都可用）
                int h = 1;
                while (r + h < ROWS) {
                    boolean ok = true;
                    for (int k = 0; k < w; k++) {
                        int i2 = (r + h) * COLS + c + k;
                        if (!cells[i2] || used[i2]) {
                            ok = false;
                            break;
                        }
                    }
                    if (!ok) break;
                    h++;
                }

                for (int rr = r; rr < r + h; rr++) {
                    for (int cc = c; cc < c + w; cc++) {
                        used[rr * COLS + cc] = true;
                    }
                }

                out.add(new NormRect(
                        c / (float) COLS, r / (float) ROWS,
                        w / (float) COLS, h / (float) ROWS));
            }
        }
        return out;
    }

    // ---------------- 与检测结果联动 ----------------

    /**
     * 由累计热力网格（{@code heatCols}×{@code heatRows} 的计数）生成选格：
     * 某个选格覆盖范围内触摸次数之和 ≥ {@code minHits} 就选中它。
     *
     * <p>这就是「选择所有包含故障点的格子」——{@code minHits = 1} 表示只要出现过故障点就选。
     */
    public static GridMask fromHeat(int[] heat, int heatCols, int heatRows, int minHits) {
        GridMask m = new GridMask();
        if (heat == null || heatCols <= 0 || heatRows <= 0
                || heat.length != heatCols * heatRows) {
            return m;
        }
        for (int r = 0; r < ROWS; r++) {
            int r0 = r * heatRows / ROWS;
            int r1 = Math.max(r0 + 1, (r + 1) * heatRows / ROWS);
            for (int c = 0; c < COLS; c++) {
                int c0 = c * heatCols / COLS;
                int c1 = Math.max(c0 + 1, (c + 1) * heatCols / COLS);
                int sum = 0;
                for (int rr = r0; rr < r1 && rr < heatRows; rr++) {
                    for (int cc = c0; cc < c1 && cc < heatCols; cc++) {
                        sum += heat[rr * heatCols + cc];
                    }
                }
                if (sum >= minHits) m.cells[r * COLS + c] = true;
            }
        }
        return m;
    }

    // ---------------- 序列化 ----------------

    /** 每行 COLS 位压成一个十六进制数，行间用 '-' 连接（12×24 → 约 72 字符）。 */
    public String encode() {
        StringBuilder sb = new StringBuilder(ROWS * 4);
        for (int r = 0; r < ROWS; r++) {
            int v = 0;
            for (int c = 0; c < COLS; c++) {
                if (cells[r * COLS + c]) v |= (1 << c);
            }
            if (r > 0) sb.append('-');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    public static GridMask decode(String s) {
        GridMask m = new GridMask();
        if (s == null || s.isEmpty()) return m;
        String[] rows = s.split("-");
        int n = Math.min(rows.length, ROWS);
        for (int r = 0; r < n; r++) {
            int v;
            try {
                v = (int) Long.parseLong(rows[r].trim(), 16);
            } catch (NumberFormatException e) {
                return new GridMask();  // 格式坏了就整份丢弃，避免半截脏数据
            }
            for (int c = 0; c < COLS; c++) {
                if ((v & (1 << c)) != 0) m.cells[r * COLS + c] = true;
            }
        }
        return m;
    }

    @Override
    public String toString() {
        return "GridMask{" + count() + "/" + (COLS * ROWS) + "}";
    }
}
