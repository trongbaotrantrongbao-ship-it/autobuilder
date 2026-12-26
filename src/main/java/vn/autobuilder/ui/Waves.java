package vn.autobuilder.ui;

/** Nền lưới hình khối (vuông / tròn / tam giác) có sóng lan theo con trỏ. */
final class Waves {
    private static final float STEP = 1f / 60f, WAVE_SPEED = .42f, FRICTION = .94f, DECAY = .972f;
    private int cols, rows;
    private float cell, gridY, screenW, screenH;
    private float[] heights, previous, next, tones, jitter;
    private float intro, backlog, lastX = Float.NaN, lastY = Float.NaN;
    private boolean active;

    /** hx..hh: hộp bị bảng menu che, không cần vẽ. */
    void draw(Canvas c, float width, float height, float mx, float my, float dt, float hx, float hy, float hw, float hh) {
        c.rect(0, 0, width, height, 0xF2120F17);
        if (width <= 0 || height <= 0) return;
        configure(width, height);
        intro = Math.min(1.6f, intro + dt);
        if (mx >= 0 && mx < width && my >= 0 && my < height) {
            if (!Float.isFinite(lastX) || Math.hypot(mx - lastX, my - lastY) > 1) {
                float dist = Float.isFinite(lastX) ? (float) Math.hypot(mx - lastX, my - lastY) : 0;
                float vel = dist / Math.max(dt, .008f) / (cell / 12f);
                splash(mx, my, .4f * Math.min(1, .22f + vel * .0006f));
                lastX = mx; lastY = my;
            }
        } else lastX = lastY = Float.NaN;

        backlog = Math.min(backlog + dt, STEP * 3);
        while (active && backlog >= STEP) {
            backlog -= STEP;
            boolean moving = false;
            for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
                int id = row * cols + col;
                int left = row * cols + Math.max(0, col - 1), right = row * cols + Math.min(cols - 1, col + 1);
                int up = Math.max(0, row - 1) * cols + col, down = Math.min(rows - 1, row + 1) * cols + col;
                float h = heights[id];
                float lap = heights[left] + heights[right] + heights[up] + heights[down] - 4 * h;
                float v = (h + (h - previous[id]) * FRICTION + WAVE_SPEED * lap) * DECAY;
                next[id] = Math.abs(v) < .0002f ? 0 : v;
                if (Math.abs(next[id]) > .01f) moving = true;
            }
            float[] old = previous; previous = heights; heights = next; next = old;
            if (!moving) {
                java.util.Arrays.fill(heights, 0); java.util.Arrays.fill(previous, 0);
                active = false; backlog = 0;
            }
        }

        float progress = intro / 1.6f;
        for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
            int id = row * cols + col;
            float x = (col + .5f) * cell, y = gridY + (row + .5f) * cell;
            if (x > hx + cell && x < hx + hw - cell && y > hy + cell && y < hy + hh - cell) continue;
            float ux = x / width * 2 - 1, uy = y / height * 2 - 1;
            float edge = (float) Math.pow(Math.pow(Math.abs(ux), 2.5) + Math.pow(Math.abs(uy), 2.5), 1 / 2.5);
            float fade = 1 - smooth(.55f, 1.15f, edge);
            float radial = (float) Math.sqrt(ux * ux + uy * uy) * .62f;
            float reveal = smooth(radial + jitter[id] - .1f, radial + jitter[id] + .12f, progress * 1.55f);
            float charge = clamp(heights[id], 0, 1);
            float alpha = (.10f + tones[id] * .20f) * fade * reveal + charge * .48f;
            if (alpha < .02f) continue;
            int band = Math.min(2, (int) (tones[id] * 3));
            int shape = 2 - (band + (int) (Math.min(charge, .999f) * 3)) % 3;
            float size = cell * .36f * (1 + charge * .22f) * (.55f + .45f * reveal);
            int rgb = mix(0x929292, 0xFFFFFF, smooth(.15f, .85f, charge));
            int color = ((int) (clamp(alpha, 0, .88f) * 255) << 24) | rgb;
            if (shape == 0) c.rect(x - size, y - size, size * 2, size * 2, color);
            else if (shape == 1) c.circle(x, y, size, color);
            else c.triangle(x, y, size, color);
        }
    }

    private void configure(float width, float height) {
        if (width == screenW && height == screenH) return;
        screenW = width; screenH = height;
        cell = Math.max(14f, height / 26f);
        cols = Math.max(1, Math.round(width / cell)); cell = width / cols;
        rows = Math.max(1, (int) (height / cell));
        gridY = (height - rows * cell) * .5f;
        int n = cols * rows;
        heights = new float[n]; previous = new float[n]; next = new float[n]; tones = new float[n]; jitter = new float[n];
        for (int row = 0; row < rows; row++) for (int col = 0; col < cols; col++) {
            int id = row * cols + col;
            tones[id] = clamp((noise(col / 9f, row / 9f) - .54f) * 2.8f + .5f, 0, 1);
            jitter[id] = (hash(col, row) - .5f) * .16f;
        }
        intro = 0; backlog = 0; active = false; lastX = lastY = Float.NaN;
    }

    private void splash(float mx, float my, float strength) {
        float cc = mx / cell - .5f, cr = (my - gridY) / cell - .5f;
        float sigma = 1.3f, reach = sigma * 2.5f;
        for (int row = Math.max(0, (int) (cr - reach)); row <= Math.min(rows - 1, (int) (cr + reach)); row++)
            for (int col = Math.max(0, (int) (cc - reach)); col <= Math.min(cols - 1, (int) (cc + reach)); col++) {
                float dx = col - cc, dy = row - cr;
                int id = row * cols + col;
                heights[id] = Math.min(1.2f, heights[id] + strength * (float) Math.exp(-(dx * dx + dy * dy) / (2 * sigma * sigma)));
                active = true;
            }
    }

    private static float noise(float x, float y) {
        int ix = (int) Math.floor(x), iy = (int) Math.floor(y);
        float fx = x - ix, fy = y - iy;
        fx = fx * fx * (3 - 2 * fx); fy = fy * fy * (3 - 2 * fy);
        float a = lerp(hash(ix, iy), hash(ix + 1, iy), fx), b = lerp(hash(ix, iy + 1), hash(ix + 1, iy + 1), fx);
        return lerp(a, b, fy);
    }
    private static float hash(int x, int y) {
        int h = x * 0x9E3779B9 + y * 0x85EBCA6B + 0x6D2B79F5;
        h ^= h >>> 16; h *= 0x7FEB352D; h ^= h >>> 15;
        return (h & 0x7FFFFFFF) / (float) Integer.MAX_VALUE;
    }
    private static int mix(int from, int to, float t) {
        int r = Math.round(((from >> 16) & 255) * (1 - t) + ((to >> 16) & 255) * t);
        int g = Math.round(((from >> 8) & 255) * (1 - t) + ((to >> 8) & 255) * t);
        int b = Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return (r << 16) | (g << 8) | b;
    }
    private static float smooth(float a, float b, float x) { float v = clamp((x - a) / (b - a), 0, 1); return v * v * (3 - 2 * v); }
    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }
    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }
}
