package vn.autobuilder.ui;

/** Tên mod dạng "kỹ thuật": chữ nhiễu ngẫu nhiên, khung chọn chạy theo con trỏ, kéo được từng chữ rồi bật về. */
final class TechTitle {
    private static final String TITLE = "ALICE AutoBuild";
    private static final String GLITCH = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private final Glyph[] glyphs = new Glyph[TITLE.length()];
    private float lastSize, lastCenter, sweep, lensX;
    private int grabbed = -1;
    private float grabX, grabY;

    TechTitle() { for (int i = 0; i < glyphs.length; i++) glyphs[i] = new Glyph(TITLE.substring(i, i + 1), i); }

    /** Trả về true nếu cú nhấn bắt được một chữ. */
    boolean draw(Canvas c, float cx, float cy, float size, float mx, float my, boolean down, boolean pressed, float dt) {
        layout(c, cx, size);
        float left = glyphs[0].x, right = glyphs[glyphs.length - 1].x + glyphs[glyphs.length - 1].width;
        boolean inside = mx >= left - size * .4f && mx <= right + size * .4f && my >= cy - size && my <= cy + size;
        boolean took = false;
        if (pressed && inside) {
            int f = nearest(mx);
            if (f >= 0) { grabbed = f; grabX = mx - glyphs[f].dx; grabY = my - glyphs[f].dy; took = true; }
        }
        if (!down) grabbed = -1;
        if (grabbed >= 0) {
            Glyph g = glyphs[grabbed];
            float k = 1 - (float) Math.exp(-dt / .03f);
            g.dx += (mx - grabX - g.dx) * k;
            g.dy += (my - grabY - g.dy) * k;
            g.vx = g.vy = 0;
        }
        for (int i = 0; i < glyphs.length; i++) {
            if (i == grabbed) continue;
            Glyph g = glyphs[i];
            g.vx += (-320 * g.dx - 22 * g.vx) * dt;
            g.vy += (-320 * g.dy - 22 * g.vy) * dt;
            g.dx += g.vx * dt; g.dy += g.vy * dt;
            if (Math.abs(g.dx) + Math.abs(g.dy) + Math.abs(g.vx) + Math.abs(g.vy) < .4f) g.dx = g.dy = g.vx = g.vy = 0;
        }
        sweep += dt;
        float target = inside ? mx : left + (right - left) * (.5f - .5f * (float) Math.cos(sweep * .45f));
        lensX += (target - lensX) * (1 - (float) Math.exp(-dt / (inside ? .05f : .22f)));
        int focus = grabbed >= 0 ? grabbed : nearest(lensX);
        float t = Math.max(1, size / 26f);
        for (int i = 0; i < glyphs.length; i++) {
            Glyph g = glyphs[i];
            if (g.text.isBlank()) continue;
            String shown = scrambled(g, sweep);
            float dw = shown.equals(g.text) ? g.width : c.textWidth(shown, size, true);
            float x = g.x + g.dx + (g.width - dw) * .5f;
            g.highlight += ((i == focus ? 1 : 0) - g.highlight) * (1 - (float) Math.exp(-dt / .09f));
            if (Math.abs(g.dx) + Math.abs(g.dy) > 2) {
                c.text(g.x, cy, size, 0x55FFFFFF, g.text, true);
                c.line(g.x + g.width * .5f, cy, g.x + g.width * .5f + g.dx, cy + g.dy, t, 0x77FFFFFF);
            }
            c.text(x, cy + g.dy, size, alpha(1 - .5f * g.highlight), shown, true);
            if (g.highlight > .05f) dashed(c, g.x + g.dx - t * 2, cy + g.dy - size * .62f, g.width + t * 4, size * 1.24f, t * 4, t, alpha(g.highlight * .7f));
        }
        if (focus >= 0) {
            Glyph g = glyphs[focus];
            float x = g.x + g.dx - t * 6, y = cy + g.dy - size * .74f, w = g.width + t * 12, h = size * 1.48f;
            c.box(x, y, w, h, t, alpha(.4f));
            float k = t * 2;
            float[][] corners = {{x, y}, {x + w, y}, {x + w, y + h}, {x, y + h}};
            for (float[] p : corners) c.rect(p[0] - k, p[1] - k, k * 2, k * 2, alpha(.86f));
            float per = 2 * (w + h);
            for (int n = 0; n < 12; n++) {
                float phase = sweep / (.5f + noise(focus + 1, n, 11) * 1.2f) + noise(focus + 1, n, 17);
                float life = phase - (float) Math.floor(phase);
                if (life > .7f) continue;
                float[] p = point(x, y, w, h, noise(focus + 1, n, (int) phase) * per);
                float out = (3 + noise(focus + 1, n, 29) * 8) * t;
                c.rect(p[0] + p[2] * out, p[1] + p[3] * out, t * 1.5f, t * 1.5f, alpha((1 - life) * .62f));
            }
            float[] pulse = point(x, y, w, h, (sweep * .42f * per) % per);
            c.rect(pulse[0] - t, pulse[1] - t, t * 3, t * 3, alpha(.9f));
        }
        return took;
    }

    private void layout(Canvas c, float center, float size) {
        if (size == lastSize && center == lastCenter) return;
        lastSize = size; lastCenter = center;
        float width = 0;
        for (Glyph g : glyphs) { g.width = g.text.isBlank() ? size * .33f : c.textWidth(g.text, size, true); width += g.width; }
        float x = center - width * .5f;
        for (Glyph g : glyphs) { g.x = x; x += g.width; }
        lensX = center;
    }

    private int nearest(float x) {
        int best = -1;
        float dist = Float.MAX_VALUE;
        for (int i = 0; i < glyphs.length; i++) {
            Glyph g = glyphs[i];
            if (g.text.isBlank()) continue;
            float lo = g.x + g.dx, hi = lo + g.width, d = x < lo ? lo - x : x > hi ? x - hi : 0;
            if (d < dist) { dist = d; best = i; }
        }
        return best;
    }

    private static String scrambled(Glyph g, float time) {
        float len = 3.2f;
        int cycle = (int) (time / len);
        float phase = time - cycle * len;
        if (phase > .85f) return g.text;
        if (noise(cycle, g.index, 42) > .25f) return g.text;
        int frame = (int) (phase / .09f);
        int chosen = Math.min(GLITCH.length() - 1, (int) (noise(cycle * 67 + frame, g.index, 91) * GLITCH.length()));
        return GLITCH.substring(chosen, chosen + 1);
    }

    private static float[] point(float x, float y, float w, float h, float d) {
        if (d < w) return new float[]{x + d, y, 0, -1};
        d -= w;
        if (d < h) return new float[]{x + w, y + d, 1, 0};
        d -= h;
        if (d < w) return new float[]{x + w - d, y + h, 0, 1};
        d -= w;
        return new float[]{x, y + h - d, -1, 0};
    }

    private static void dashed(Canvas c, float x, float y, float w, float h, float dash, float t, int color) {
        for (float dx = 0; dx < w; dx += dash * 1.5f) { float l = Math.min(dash, w - dx); c.rect(x + dx, y, l, t, color); c.rect(x + dx, y + h - t, l, t, color); }
        for (float dy = 0; dy < h; dy += dash * 1.5f) { float l = Math.min(dash, h - dy); c.rect(x, y + dy, t, l, color); c.rect(x + w - t, y + dy, t, l, color); }
    }

    private static float noise(int a, int b, int c) { int h = a * 73856093 ^ b * 19349663 ^ c * 83492791; h ^= h >>> 16; return (h & 0x7FFFFFFF) / (float) Integer.MAX_VALUE; }
    private static int alpha(float a) { return 0xFFFFFF | (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24); }

    private static final class Glyph {
        final String text; final int index; float x, width, dx, dy, vx, vy, highlight;
        Glyph(String text, int index) { this.text = text; this.index = index; }
    }
}
