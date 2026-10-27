package com.touchguard.app;

/**
 * 归一化矩形：x / y / w / h 都是相对屏幕的 0..1 比例。
 *
 * <p>用比例而不是像素存，是为了「换分辨率、换显示大小、换机型」时区域不跑位。
 * 竖屏与横屏各存一份（见 {@link Prefs}）。
 *
 * <p>本类是纯逻辑，不 import 任何 Android 类，方便在本地 JVM 上跑单元测试。
 */
public final class NormRect {

    public float x;
    public float y;
    public float w;
    public float h;

    public NormRect(float x, float y, float w, float h) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    public static NormRect empty() {
        return new NormRect(0f, 0f, 0f, 0f);
    }

    public boolean isEmpty() {
        return w <= 0f || h <= 0f;
    }

    public NormRect copy() {
        return new NormRect(x, y, w, h);
    }

    /** 夹到 [0,1] 且不越界：先夹尺寸，再把位置限制在剩余空间内。 */
    public NormRect clamped() {
        float nw = clamp(w, 0f, 1f);
        float nh = clamp(h, 0f, 1f);
        float nx = clamp(x, 0f, 1f - nw);
        float ny = clamp(y, 0f, 1f - nh);
        return new NormRect(nx, ny, nw, nh);
    }

    /** 点 (u,v)（同样是 0..1 比例）是否落在矩形内。 */
    public boolean contains(float u, float v) {
        return u >= x && u <= x + w && v >= y && v <= y + h;
    }

    /** 四边各向外扩张 (dx, dy)（比例），结果夹紧在屏幕内。 */
    public NormRect expand(float dx, float dy) {
        float nx = clamp(x - dx, 0f, 1f);
        float ny = clamp(y - dy, 0f, 1f);
        float nx2 = clamp(x + w + dx, 0f, 1f);
        float ny2 = clamp(y + h + dy, 0f, 1f);
        return new NormRect(nx, ny, Math.max(0f, nx2 - nx), Math.max(0f, ny2 - ny));
    }

    /** 四边各向内收缩 (dx, dy)（比例），不会缩到比 (minW, minH) 更小。 */
    public NormRect shrink(float dx, float dy, float minW, float minH) {
        float nw = Math.max(minW, w - 2 * dx);
        float nh = Math.max(minH, h - 2 * dy);
        float nx = clamp(x + dx, 0f, 1f - nw);
        float ny = clamp(y + dy, 0f, 1f - nh);
        return new NormRect(nx, ny, nw, nh);
    }

    /** 面积占比（0..1），用于「别把整屏都盖住」这类安全检查。 */
    public float areaFraction() {
        return Math.max(0f, w) * Math.max(0f, h);
    }

    /**
     * 把矩形整体旋转 {@code quarterTurns} 个 90°（与 {@code Surface.ROTATION_*} 同义），
     * 返回旋转后在**当前屏幕坐标**里的外接矩形。
     *
     * <p>用途：坏区是**玻璃上固定的一块**，不随屏幕内容转动而移动。内容转了 90°，
     * 屏蔽区必须在屏幕坐标里也转 90°，才能继续盖在同一块玻璃上。
     *
     * <p>⭐ **角度约定（真机实测钉死，别再靠文档推）**：
     * {@code ROTATION_90} 表示**设备顶部在屏幕左侧**（设备逆时针转 90°）。
     * 实测依据：横屏时 {@code displayCutout} 的 boundingRect 落在**屏幕左边缘**中央
     * （{@code Rect(0,580-117,640)}，而竖屏时它在屏幕顶部中央 {@code Rect(580,0-640,117)}），
     * 挖孔永远在手机顶部那一侧，所以它指向哪边、设备顶部就在哪边。
     *
     * <p>于是玻璃坐标 (gx, gy) 到横屏屏幕坐标 (sx, sy) 的映射：
     * <ul>
     *   <li>q=1（ROTATION_90，顶部朝左）：{@code sx = gy}，{@code sy = 1 - gx}</li>
     *   <li>q=2（ROTATION_180，倒过来）：{@code sx = 1 - gx}，{@code sy = 1 - gy}</li>
     *   <li>q=3（ROTATION_270，顶部朝右）：{@code sx = 1 - gy}，{@code sy = gx}</li>
     * </ul>
     *
     * <p>纯逻辑，可单测。
     */
    public NormRect rotated(int quarterTurns) {
        int q = ((quarterTurns % 4) + 4) % 4;
        switch (q) {
            case 1:
                // ROTATION_90：设备顶部朝左 ⇒ 玻璃的「上→下」在屏幕上是「左→右」
                return new NormRect(y, 1f - (x + w), h, w);
            case 2:
                return new NormRect(1f - (x + w), 1f - (y + h), w, h);
            case 3:
                // ROTATION_270：设备顶部朝右 ⇒ 玻璃的「上→下」在屏幕上是「右→左」
                return new NormRect(1f - (y + h), x, h, w);
            default:
                return copy();
        }
    }

    public boolean sameAs(NormRect o) {
        if (o == null) return false;
        return Math.abs(x - o.x) < 1e-4f && Math.abs(y - o.y) < 1e-4f
                && Math.abs(w - o.w) < 1e-4f && Math.abs(h - o.h) < 1e-4f;
    }

    /** 序列化为 "x,y,w,h"。 */
    public String encode() {
        return x + "," + y + "," + w + "," + h;
    }

    /** 反序列化；解析失败或数值非法时返回 def（可能为 null）。 */
    public static NormRect decode(String s, NormRect def) {
        if (s == null) return def;
        String[] parts = s.split(",");
        if (parts.length != 4) return def;
        try {
            float nx = Float.parseFloat(parts[0].trim());
            float ny = Float.parseFloat(parts[1].trim());
            float nw = Float.parseFloat(parts[2].trim());
            float nh = Float.parseFloat(parts[3].trim());
            if (Float.isNaN(nx) || Float.isNaN(ny) || Float.isNaN(nw) || Float.isNaN(nh)) return def;
            return new NormRect(nx, ny, nw, nh).clamped();
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Override
    public String toString() {
        return "NormRect{" + x + "," + y + "," + w + "," + h + "}";
    }
}
