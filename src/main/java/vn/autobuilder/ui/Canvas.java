package vn.autobuilder.ui;

/** Các lệnh vẽ mà ClickGui cần. Toạ độ là pixel thật của màn hình. Thuần Java để dựng được ảnh xem trước ngoài game. */
public interface Canvas {
    void rect(float x, float y, float w, float h, int color);
    void round(float x, float y, float w, float h, float r, int color);
    void vgradient(float x, float y, float w, float h, int top, int bottom);
    void circle(float cx, float cy, float r, int color);
    /** Tam giác cân đỉnh hướng lên, nửa cạnh = half. */
    void triangle(float cx, float cy, float half, int color);
    void line(float x1, float y1, float x2, float y2, float t, int color);
    /** Chữ canh trái, cy là đường giữa theo chiều dọc; size = cỡ chữ (px). */
    void text(float x, float cy, float size, int color, String s, boolean bold);
    float textWidth(String s, float size, boolean bold);
    void icon(float cx, float cy, float size, int color, String name);
    void clip(float x, float y, float w, float h);
    void unclip();
    /** Mọi thứ vẽ sau lệnh này nằm đè lên trên (cho bảng nổi). */
    default void layer() {}

    default void panel(float x, float y, float w, float h, float r, int fill, int border, float bw) {
        round(x, y, w, h, r, border);
        round(x + bw, y + bw, w - 2 * bw, h - 2 * bw, Math.max(0, r - bw), fill);
    }
    default void centered(float cx, float cy, float size, int color, String s, boolean bold) {
        text(cx - textWidth(s, size, bold) / 2f, cy, size, color, s, bold);
    }
    default void right(float rx, float cy, float size, int color, String s, boolean bold) {
        text(rx - textWidth(s, size, bold), cy, size, color, s, bold);
    }
    default void box(float x, float y, float w, float h, float t, int color) {
        rect(x, y, w, t, color);
        rect(x, y + h - t, w, t, color);
        rect(x, y + t, t, h - 2 * t, color);
        rect(x + w - t, y + t, t, h - 2 * t, color);
    }
}
