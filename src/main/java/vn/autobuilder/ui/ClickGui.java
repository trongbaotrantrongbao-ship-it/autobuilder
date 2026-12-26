package vn.autobuilder.ui;

import vn.autobuilder.ui.Model.*;
import vn.autobuilder.ui.Model.Module;

import java.util.*;

/**
 * ClickGui: thanh danh mục kiểu "cao su", lưới thẻ module, ô tìm kiếm, sao yêu thích, gán phím, cài đặt xổ xuống,
 * danh sách chọn + bảng màu nổi, nền sóng và tên mod động. Hỗ trợ cảm ứng: vuốt để cuộn, giữ lâu để mở cài đặt.
 */
public final class ClickGui {

    public interface Host {
        void close();
        int bind(String id);
        void bind(String id, int key);
        String keyName(int key);
        boolean favorite(String id);
        void toggleFavorite(String id);
        boolean compact();
        void compact(boolean v);
        int accentIndex();
        void accentIndex(int i);
        boolean waves();
    }

    private static final int WHITE = 0xFFF7F4EC, TEXT = 0xFFD9D5C9, MUTED = 0xFF8D8E89, PANEL = 0xF70F0F0F;
    private static final int ON_ACCENT = 0xFF221820;
    public static final int[] ACCENTS = {0xFFFF8FB9, 0xFFFFBDD4, 0xFF82B4FF, 0xFF7FE0A7, 0xFFFFC86B, 0xFFB9A0FF};
    private static final float DW = 720, DH = 400;
    private static final int KEY_ESC = 256, KEY_ENTER = 257, KEY_BACKSPACE = 259, KEY_DELETE = 261, KEY_RSHIFT = 344;

    // trạng thái giữ qua các lần mở menu
    private static int category;
    private static final Set<String> expanded = new HashSet<>();
    private static final float[] scrolls = new float[8];

    private final List<Category> categories;
    private final Host host;
    private final Waves waves = new Waves();
    private final TechTitle title = new TechTitle();
    private final Map<String, Float> anims = new HashMap<>();

    // đầu vào
    private float mx = -1, my = -1, pressX, pressY;
    private boolean down, pressedEdge, releasedEdge, longFired;
    private int button;
    private long pressAt;
    private float wheel;

    // trạng thái giao diện
    private boolean tap, tapRight, longPress, blocked, moved, pressFrame;
    private float sliderX;
    private Object captured;
    private boolean searchFocused, activeFirst, favoritesOnly;
    private String search = "";
    private Module binding;
    private String toast = "";
    private float toastTime;

    private float scrollTarget, scrollShown, maxScroll, scrollStart, velocity, lastDragY;
    private boolean scrollable, scrolling;

    // bảng nổi
    private Choice openChoice;
    private ColorValue openColor;
    private float popX, popY, popW, popH, anchorX, anchorY, anchorW, anchorH;
    private boolean popupKnown;

    // thanh danh mục
    private float segL = Float.NaN, segR, segGrab, segVel, segLastX;
    private boolean segHeld, segDragging, segOnThumb;

    // hình học
    private float s, px, py, pw, ph, screenW, screenH;
    private int accent;

    public ClickGui(List<Category> categories, Host host) {
        this.categories = categories;
        this.host = host;
        category = Math.max(0, Math.min(category, categories.size() - 1));
        scrollTarget = scrollShown = scrolls[category];
    }

    // ================================================================= đầu vào

    public void mouseDown(float x, float y, int btn) {
        mx = x; my = y; pressX = x; pressY = y; button = btn;
        down = true; pressedEdge = true; moved = false; longFired = false;
        pressAt = System.currentTimeMillis();
    }

    public void mouseMove(float x, float y) {
        mx = x; my = y;
        if (down && Math.hypot(x - pressX, y - pressY) > 7 * Math.max(1, s)) moved = true;
    }

    public void mouseUp(float x, float y) {
        mouseMove(x, y);
        if (down) { down = false; releasedEdge = true; }
    }

    public void scroll(float amount) { wheel += amount; }

    public void toast(String msg) { toast = msg; toastTime = 4; }

    public boolean key(int key) {
        if (binding != null) {
            Module m = binding;
            binding = null;
            if (key == KEY_ESC || key == KEY_RSHIFT) return true;
            host.bind(m.id, key == KEY_BACKSPACE || key == KEY_DELETE ? 0 : key);
            return true;
        }
        if (searchFocused) {
            if (key == KEY_BACKSPACE) {
                if (!search.isEmpty()) search = search.substring(0, search.offsetByCodePoints(search.length(), -1));
                scrollTarget = scrollShown = 0;
                return true;
            }
            if (key == KEY_ENTER || key == KEY_ESC) { searchFocused = false; return true; }
        }
        if (key == KEY_ESC && (openChoice != null || openColor != null)) { closePopups(); return true; }
        return false;
    }

    public boolean typed(int codepoint) {
        if (!searchFocused || codepoint < 32 || codepoint == 127 || search.length() >= 28) return false;
        search += new String(Character.toChars(codepoint));
        scrollTarget = scrollShown = 0;
        return true;
    }

    // ================================================================= vẽ

    public void render(Canvas c, float width, float height, float dt) {
        screenW = width; screenH = height;
        s = Math.max(.3f, Math.min(2.6f, Math.min(width * .97f / DW, height * .83f / DH)));
        pw = DW * s; ph = DH * s;
        px = Math.round((width - pw) / 2f);
        py = Math.round((height - ph) / 2f - Math.max(0, (height - ph) * .12f));
        accent = ACCENTS[Math.floorMod(host.accentIndex(), ACCENTS.length)];

        boolean pressed = pressedEdge, released = releasedEdge;
        pressedEdge = false; releasedEdge = false;
        pressFrame = pressed;
        tap = released && !moved && !longFired && button == 0;
        tapRight = released && !moved && button == 1;
        longPress = down && !moved && !longFired && captured == null && System.currentTimeMillis() - pressAt > 450;
        blocked = false;
        if (pressed) { captured = null; velocity = 0; }

        // đang mở bảng nổi: nhấn ra ngoài thì đóng và nuốt cú nhấn đó
        if ((openChoice != null || openColor != null) && popupKnown) {
            boolean onPop = in(pressX, pressY, popX, popY, popW, popH), onAnchor = in(pressX, pressY, anchorX, anchorY, anchorW, anchorH);
            if (pressed && !onPop && !onAnchor) { closePopups(); captured = this; }
            if (onPop) blocked = true;
        }
        if (captured == this) { tap = false; tapRight = false; longPress = false; }
        popupKnown = false;

        // nền
        if (host.waves()) waves.draw(c, width, height, mx, my, dt, px, py, pw, ph);
        else c.rect(0, 0, width, height, 0x90000000);
        shell(c, pressed, dt);
        topBar(c, pressed, dt);
        Category cat = categories.get(category);
        header(c, cat);
        grid(c, cat, pressed, released, dt);
        c.layer();
        popups(c, pressed);
        footer(c, pressed, dt);

        if (released) { captured = null; scrolling = false; }
    }

    private void shell(Canvas c, boolean pressed, float dt) {
        for (int i = 5; i > 0; i--) {
            float sp = i * 2.2f * s;
            c.round(px - sp, py - sp + 3 * s, pw + sp * 2, ph + sp * 2, 13 * s, 0x07000000);
        }
        c.panel(px, py, pw, ph, 10 * s, PANEL, 0xFF222222, Math.max(1, .8f * s));
        c.rect(px + 12 * s, py + 52 * s, pw - 24 * s, Math.max(1, .7f * s), 0xFF262626);
        float t = Math.max(1, .7f * s), k = 14 * s, ax = px - 5 * s, ay = py - 5 * s, bx = px + pw + 5 * s, by = py + ph + 5 * s;
        int mark = 0x608C7C5E;
        c.rect(ax, ay, k, t, mark); c.rect(ax, ay, t, k, mark);
        c.rect(bx - k, ay, k, t, mark); c.rect(bx - t, ay, t, k, mark);
        c.rect(ax, by - t, k, t, mark); c.rect(ax, by - k, t, k, mark);
        c.rect(bx - k, by - t, k, t, mark); c.rect(bx - t, by - k, t, k, mark);
    }

    private void footer(Canvas c, boolean pressed, float dt) {
        float below = screenH - (py + ph);
        if (below > 26) {
            float size = Math.min(26 * s, below * .52f);
            if (title.draw(c, px + pw / 2, py + ph + below / 2, size, mx, my, down, pressed, dt)) { captured = title; scrollable = false; }
        }
        if (toastTime > 0) {
            toastTime -= dt;
            float fs = 9 * s, w = c.textWidth(toast, fs, false) + 20 * s;
            float tx = px + (pw - w) / 2, ty = py + ph - 30 * s;
            c.panel(tx, ty, w, 22 * s, 6 * s, 0xF5050505, accent, Math.max(1, s * .6f));
            c.text(tx + 10 * s, ty + 11 * s, fs, WHITE, toast, false);
        }
    }

    // ---------------------------------------------------------------- thanh trên
    private void topBar(Canvas c, boolean pressed, float dt) {
        float cy = py + 27 * s;
        float logoX = px + 14 * s;
        c.round(logoX, py + 13 * s, 28 * s, 28 * s, 7 * s, accent);
        c.icon(logoX + 14 * s, cy, 18 * s, ON_ACCENT, "architecture");

        float right = px + pw - 14 * s;
        float themeX = right - 27 * s, quickX = themeX - 88 * s;
        segment(c, logoX + 38 * s, quickX - 10 * s, cy, pressed, dt);

        if (tapped(themeX, cy - 13 * s, 27 * s, 27 * s)) host.accentIndex(host.accentIndex() + 1);
        c.round(themeX, cy - 13 * s, 27 * s, 27 * s, 6 * s, accent);
        c.icon(themeX + 13.5f * s, cy, 13 * s, ON_ACCENT, "palette");
        String[] icons = {"star", "grid_view", "close"};
        boolean[] active = {favoritesOnly, host.compact(), false};
        for (int i = 0; i < 3; i++) {
            float x = quickX + i * 28 * s;
            boolean tapped = tapped(x, cy - 13 * s, 25 * s, 27 * s);
            c.panel(x, cy - 13 * s, 25 * s, 27 * s, 5 * s, hover(x, cy - 13 * s, 25 * s, 27 * s) ? 0xFF222222 : 0xFF171717, 0xFF262626, Math.max(1, .6f * s));
            c.icon(x + 12.5f * s, cy, 12 * s, active[i] ? accent : MUTED, icons[i]);
            if (!tapped) continue;
            if (i == 0) { favoritesOnly = !favoritesOnly; scrollTarget = scrollShown = 0; }
            else if (i == 1) host.compact(!host.compact());
            else host.close();
        }
    }

    private void segment(Canvas c, float lo, float hi, float cy, boolean pressed, float dt) {
        int n = categories.size();
        float slot = Math.min(84 * s, (hi - lo - 5 * s) / n);
        float x = lo + Math.max(0, hi - lo - (n * slot + 5 * s)) * .5f + 2.5f * s;
        float trackY = cy - 15 * s, trackH = 30 * s;
        float target = x + category * slot;
        if (Float.isNaN(segL)) { segL = target; segR = target + slot; }
        if (pressed && !blocked && captured == null && in(mx, my, x - 3 * s, trackY, n * slot + 6 * s, trackH)) {
            captured = categories; segHeld = true; segDragging = false;
            segOnThumb = mx >= segL && mx <= segR;
            segGrab = mx - segL; segVel = 0; segLastX = mx;
        }
        if (segHeld && down && segOnThumb) {
            if (dt > 0) segVel = segVel * .6f + (mx - segLastX) / dt * .4f;
            segLastX = mx;
            if (moved) segDragging = true;
            if (segDragging) {
                float raw = mx - segGrab, max = x + (n - 1) * slot;
                if (raw < x) { segL = x; segR = x + slot - rubber(x - raw, slot); }
                else if (raw > max) { segR = max + slot; segL = max + rubber(raw - max, slot); }
                else { segL = raw; segR = raw + slot; }
            }
        }
        if (segHeld && !down) {
            segHeld = false;
            int next = category;
            if (segDragging) {
                float projected = (segL + segR) / 2 + Math.max(-slot * 1.5f, Math.min(slot * 1.5f, segVel * .075f));
                next = Math.round((projected - x - slot / 2) / slot);
            } else next = (int) ((pressX - x) / slot);
            segDragging = false;
            select(Math.max(0, Math.min(n - 1, next)));
        }
        if (!segDragging) {
            float tl = x + category * slot, tr = tl + slot;
            boolean rightward = tl > segL;
            segL += (tl - segL) * (1 - (float) Math.exp(-(rightward ? 10 : 19) * dt));
            segR += (tr - segR) * (1 - (float) Math.exp(-(rightward ? 19 : 10) * dt));
        }
        c.round(x - 2.5f * s, trackY, n * slot + 5 * s, trackH, 10 * s, 0xFF1A1A1A);
        for (int i = 0; i < n; i++) segLabel(c, categories.get(i), x + i * slot, slot, cy, hover(x + i * slot, trackY, slot, trackH) ? WHITE : TEXT);
        c.round(segL, trackY + 2.5f * s, Math.max(s, segR - segL), trackH - 5 * s, 8 * s, accent);
        float left = segL, width = segR - segL;
        segLabel(c, categories.get(category), left + (width - slot) / 2, slot, cy, ON_ACCENT);
    }

    private void segLabel(Canvas c, Category cat, float x, float slot, float cy, int color) {
        float fs = 8.4f * s, tw = c.textWidth(cat.name(), fs, true);
        float start = x + (slot - tw - 15 * s) / 2;
        c.icon(start + 5 * s, cy, 11 * s, color, cat.icon());
        c.text(start + 14 * s, cy, fs, color, cat.name(), true);
    }

    private void select(int i) {
        if (i == category) return;
        scrolls[category] = scrollTarget;
        category = i;
        scrollTarget = scrollShown = scrolls[i];
        velocity = 0;
        closePopups();
    }

    // ---------------------------------------------------------------- tiêu đề danh mục + tìm kiếm
    private void header(Canvas c, Category cat) {
        float cy = py + 75 * s, x = px + 17 * s;
        c.icon(x + 11 * s, cy, 21 * s, accent, cat.icon());
        String name = cat.name();
        c.text(x + 29 * s, cy - 6 * s, 11.5f * s, WHITE, name, true);
        long enabled = cat.modules().stream().filter(Module::on).count();
        float bx = x + 29 * s + c.textWidth(name, 11.5f * s, true) + 7 * s;
        String a = enabled + " bật", b = cat.modules().size() + " module";
        float aw = c.textWidth(a, 7 * s, true) + 10 * s, bw = c.textWidth(b, 7 * s, false) + 10 * s;
        c.round(bx, cy - 12 * s, aw, 13 * s, 4 * s, 0xFF292318);
        c.centered(bx + aw / 2, cy - 5.5f * s, 7 * s, accent, a, true);
        c.round(bx + aw + 3 * s, cy - 12 * s, bw, 13 * s, 4 * s, 0xFF242424);
        c.centered(bx + aw + 3 * s + bw / 2, cy - 5.5f * s, 7 * s, TEXT, b, false);

        float searchW = 160 * s, searchX = px + pw - 16 * s - searchW, top = cy - 12 * s;
        float sortW = 100 * s, sortX = searchX - sortW - 6 * s, favX = sortX - 29 * s, allX = favX - 29 * s;
        c.text(x + 29 * s, cy + 10 * s, 7.6f * s, MUTED, fit(c, cat.description(), 7.6f * s, allX - x - 34 * s, false), false);

        if (tap && !blocked) searchFocused = in(mx, my, searchX, top, searchW, 24 * s);
        if (searchFocused) tapped(searchX, top, searchW, 24 * s);
        c.panel(searchX, top, searchW, 24 * s, 5 * s, 0xFF181818, searchFocused ? accent : 0xFF292929, Math.max(1, .6f * s));
        c.icon(searchX + searchW - 11 * s, cy, 12 * s, MUTED, "search");
        String shown = search.isEmpty() ? "Tìm module..." : search;
        if (searchFocused && (System.currentTimeMillis() / 500) % 2 == 0) shown += "_";
        c.text(searchX + 9 * s, cy, 8 * s, search.isEmpty() ? MUTED : TEXT, fit(c, shown, 8 * s, searchW - 28 * s, false), false);

        if (tapped(sortX, top, sortW, 24 * s)) activeFirst = !activeFirst;
        c.panel(sortX, top, sortW, 24 * s, 5 * s, 0xFF181818, 0xFF292929, Math.max(1, .6f * s));
        c.text(sortX + 9 * s, cy, 7.8f * s, TEXT, activeFirst ? "Đang bật trước" : "Thứ tự gốc", false);
        c.icon(sortX + sortW - 10 * s, cy, 11 * s, MUTED, "expand_more");

        if (tapped(allX, top, 24 * s, 24 * s)) {
            boolean any = cat.modules().stream().anyMatch(m -> !m.settings.isEmpty() && !expanded.contains(m.id));
            for (Module m : cat.modules()) if (!m.settings.isEmpty()) { if (any) expanded.add(m.id); else expanded.remove(m.id); }
        }
        c.round(allX, top, 24 * s, 24 * s, 5 * s, accent);
        c.icon(allX + 12 * s, cy, 14 * s, ON_ACCENT, "unfold_more");
        if (tapped(favX, top, 24 * s, 24 * s)) { favoritesOnly = !favoritesOnly; scrollTarget = scrollShown = 0; }
        c.panel(favX, top, 24 * s, 24 * s, 5 * s, 0xFF181818, 0xFF292929, Math.max(1, .6f * s));
        c.icon(favX + 12 * s, cy, 13 * s, favoritesOnly ? accent : MUTED, "star");
    }

    // ---------------------------------------------------------------- lưới thẻ
    private void grid(Canvas c, Category cat, boolean pressed, boolean released, float dt) {
        List<Module> visible = new ArrayList<>();
        String q = search.toLowerCase(Locale.ROOT).trim();
        if (q.isEmpty()) visible.addAll(cat.modules());
        else for (Category source : categories) for (Module m : source.modules())
            if (m.name.toLowerCase(Locale.ROOT).contains(q) || m.description.toLowerCase(Locale.ROOT).contains(q)) visible.add(m);
        if (favoritesOnly) visible.removeIf(m -> !host.favorite(m.id));
        if (activeFirst) visible.sort((a, b) -> Boolean.compare(b.on(), a.on()));

        float mainX = px + 14 * s, mainW = pw - 30 * s, top = py + 97 * s, bottom = py + ph - 8 * s, viewH = bottom - top;
        boolean inView = in(mx, my, mainX, top, mainW + 12 * s, viewH);

        // cuộn: con lăn hoặc vuốt
        if (wheel != 0) { scrollTarget -= wheel * 40 * s; wheel = 0; closePopups(); }
        if (pressed) { scrollable = !blocked && captured == null && inView; scrollStart = scrollTarget; lastDragY = my; }
        if (down && scrollable && moved && !scrolling && (captured == null)) { scrolling = true; closePopups(); }
        if (scrolling && down) {
            scrollTarget = scrollStart - (my - pressY);
            if (dt > 0) velocity = velocity * .5f + (lastDragY - my) / dt * .5f;
            lastDragY = my;
            scrollShown = scrollTarget;
        } else if (!down && Math.abs(velocity) > 20) {
            scrollTarget += velocity * dt;
            velocity *= (float) Math.exp(-5 * dt);
        }
        scrollTarget = Math.max(0, Math.min(maxScroll, scrollTarget));
        scrollShown += (scrollTarget - scrollShown) * Math.min(1, dt * 18);
        scrolls[category] = scrollTarget;

        int columns = host.compact() ? 2 : 3;
        float gap = 7 * s, colW = (mainW - gap * (columns - 1)) / columns;
        float[] ys = new float[columns];
        Arrays.fill(ys, top + 3 * s - Math.round(scrollShown));
        c.clip(mainX - s, top, mainW + 2 * s, viewH);
        for (int index = 0; index < visible.size(); index++) {
            Module m = visible.get(index);
            int col = index % columns;                      // cột cố định: mở cài đặt không làm thẻ nhảy chỗ
            float x = mainX + col * (colW + gap), y = ys[col];
            ys[col] += card(c, m, x, y, colW, inView, top, bottom, dt) + gap;
        }
        float contentBottom = 0;
        for (float v : ys) contentBottom = Math.max(contentBottom, v);
        maxScroll = Math.max(0, contentBottom + Math.round(scrollShown) - bottom);
        c.unclip();
        if (visible.isEmpty()) c.centered(mainX + mainW / 2, py + ph * .6f, 10 * s, MUTED,
                favoritesOnly ? "Chưa gắn sao module nào" : "Không tìm thấy module", false);
        if (maxScroll > 1) {
            float th = Math.max(18 * s, viewH * viewH / (viewH + maxScroll)), bx = mainX + mainW + 6 * s;
            c.round(bx, top, 3 * s, viewH, 1.5f * s, 0xFF2A2B2B);
            c.round(bx, top + (viewH - th) * Math.min(1, scrollShown / maxScroll), 3 * s, th, 1.5f * s, 0xFFB4B7B6);
        }
    }

    private float card(Canvas c, Module m, float x, float y, float w, boolean inView, float top, float bottom, float dt) {
        boolean open = expanded.contains(m.id) && !m.settings.isEmpty();
        float baseH = 60 * s;
        float inner = w - 20 * s;
        float settingsH = 0;
        if (open) for (Setting st : m.settings) settingsH += row(c, m, st, 0, 0, inner, false, false, dt);
        if (open) settingsH += 8 * s;
        float h = baseH + settingsH;
        if (y > bottom || y + h < top) return h;          // ngoài màn hình: không vẽ

        boolean on = m.on();
        float glow = anim("card:" + m.id, on ? 1 : 0, dt, 12);
        c.panel(x, y, w, h, 7 * s, 0xFF141414, blend(0xFF252525, accent, glow * .55f), Math.max(1, .7f * s));

        boolean over = inView && in(mx, my, x, y, w, 30 * s);
        boolean starTap = inView && tapped(x + 3 * s, y + 4 * s, 22 * s, 24 * s);
        if (starTap) host.toggleFavorite(m.id);
        c.icon(x + 14 * s, y + 15 * s, 13 * s, host.favorite(m.id) ? accent : 0xFF55564F, host.favorite(m.id) ? "star" : "star_border");

        float right = x + w - 8 * s;
        if (m.enabled != null) right -= 24 * s;
        float gearX = right - 16 * s;
        boolean gearTap = !m.settings.isEmpty() && inView && tapped(gearX - 2 * s, y + 4 * s, 20 * s, 24 * s);
        c.text(x + 26 * s, y + 15 * s, 9.6f * s, over || on ? WHITE : TEXT,
                fit(c, m.name, 9.6f * s, (m.settings.isEmpty() ? right : gearX - 3 * s) - x - 26 * s, true), true);
        if (!m.settings.isEmpty()) c.icon(gearX + 8 * s, y + 15 * s, 12 * s, open ? accent : MUTED, "settings");
        if (m.enabled != null) {
            float t = anim("sw:" + m.id, on ? 1 : 0, dt, 18);
            float sx = x + w - 28 * s, sy = y + 9.5f * s;
            c.round(sx, sy, 20 * s, 11 * s, 5.5f * s, blend(0xFF2E2E2E, accent, t));
            c.circle(sx + (5.5f + 9 * t) * s, sy + 5.5f * s, 4 * s, blend(0xFF9A9A96, ON_ACCENT, t));
        }

        // hàng dưới: mô tả + gán phím
        float descW = w - 18 * s - (m.enabled != null ? 40 * s : 0);
        List<String> desc = wrap(c, m.description, 7.6f * s, descW, false, 2);
        for (int i = 0; i < desc.size(); i++) c.text(x + 9 * s, y + (desc.size() == 1 ? 44 : 39 + i * 10.5f) * s, 7.6f * s, MUTED, desc.get(i), false);
        boolean bindTap = false;
        if (m.enabled != null) {
            float bx = x + w - 44 * s, by = y + 37 * s;
            bindTap = inView && tapped(bx, by, 36 * s, 16 * s);
            boolean waiting = binding == m;
            int key = host.bind(m.id);
            c.panel(bx, by, 36 * s, 16 * s, 4 * s, 0xFF1D1D1D, waiting ? accent : 0xFF2C2C2C, Math.max(1, .6f * s));
            String label = waiting ? "..." : key > 0 ? host.keyName(key) : "PHÍM";
            c.centered(bx + 18 * s, by + 8 * s, 6.6f * s, waiting || key > 0 ? accent : MUTED, fit(c, label, 6.6f * s, 33 * s, true), true);
        }
        if (bindTap) { binding = binding == m ? null : m; searchFocused = false; }

        boolean headerHit = inView && !blocked && in(pressX, pressY, x, y, w, 32 * s) && in(mx, my, x, y, w, 32 * s);
        if (headerHit && longPress && !scrolling && !m.settings.isEmpty()) { longPress = false; longFired = true; flip(m.id); }
        else if (headerHit && tapRight && !m.settings.isEmpty()) { tapRight = false; flip(m.id); }
        else if (gearTap) flip(m.id);
        else if (!starTap && inView && tapped(x, y, w, 32 * s)) {
            if (m.toggle != null) m.toggle.run(); else flip(m.id);
        }

        if (open) {
            float ry = y + baseH;
            c.rect(x + 10 * s, ry - 2 * s, inner, Math.max(1, .6f * s), 0xFF2A2A2A);
            ry += 2 * s;
            for (Setting st : m.settings) {
                float rh = row(c, m, st, x + 10 * s, ry, inner, false, false, dt);
                if (ry + rh > top && ry < bottom) row(c, m, st, x + 10 * s, ry, inner, true, inView, dt);
                ry += rh;
            }
        }
        return h;
    }

    private void flip(String id) {
        if (!expanded.remove(id)) expanded.add(id);
        closePopups();
    }

    /** Một dòng cài đặt; draw=false chỉ đo chiều cao. */
    private float row(Canvas c, Module m, Setting setting, float x, float y, float w, boolean draw, boolean live, float dt) {
        float nameFs = 8.4f * s, hintFs = 7.2f * s;
        String key = m.id + ':' + System.identityHashCode(setting);
        if (setting instanceof Toggle t) {
            List<String> name = wrap(c, t.name(), nameFs, w - 17 * s, true, 3);
            List<String> hint = wrap(c, t.hint(), hintFs, w - 17 * s, false, 3);
            float h = (9 + name.size() * 11 + hint.size() * 9.5f) * s;
            if (draw) {
                if (live && tapped(x, y, w, h)) t.set().accept(!t.get().getAsBoolean());
                boolean on = t.get().getAsBoolean();
                float ty = y + 10 * s;
                for (String line : name) { c.text(x, ty, nameFs, TEXT, line, true); ty += 11 * s; }
                for (String line : hint) { c.text(x, ty, hintFs, MUTED, line, false); ty += 9.5f * s; }
                float p = anim(key, on ? 1 : 0, dt, 20);
                c.round(x + w - 12 * s, y + 4 * s, 12 * s, 12 * s, 3.5f * s, blend(0xFF2B2B2B, accent, p));
                if (p > .5f) c.icon(x + w - 6 * s, y + 10 * s, 10 * s, ON_ACCENT, "check");
            }
            return h;
        }
        if (setting instanceof Slider sl) {
            float valW = c.textWidth(sl.format().apply(sl.get().getAsDouble()), 7.4f * s, true);
            List<String> name = wrap(c, sl.name(), nameFs, w - valW - 6 * s, true, 3);
            List<String> hint = wrap(c, sl.hint(), hintFs, w, false, 3);
            float h = (20 + name.size() * 11 + hint.size() * 9.5f) * s;
            if (draw) {
                float ty = y + 10 * s;
                float barY = y + h - 8 * s;
                boolean grab = live && !blocked && captured == null && (pressFrame || tap) && in(pressX, pressY, x - 4 * s, barY - 8 * s, w + 8 * s, 16 * s);
                if (grab) { captured = key; scrollable = false; }
                if (key.equals(captured) && (down || tap) && (grab || mx != sliderX)) {
                    sliderX = mx;
                    double f = Math.max(0, Math.min(1, (mx - x) / w));
                    sl.set().accept(sl.min() + (sl.max() - sl.min()) * f);
                }
                c.right(x + w, ty, 7.4f * s, WHITE, sl.format().apply(sl.get().getAsDouble()), true);
                for (String line : name) { c.text(x, ty, nameFs, TEXT, line, true); ty += 11 * s; }
                for (String line : hint) { c.text(x, ty, hintFs, MUTED, line, false); ty += 9.5f * s; }
                float p = anim(key, (float) ((sl.get().getAsDouble() - sl.min()) / (sl.max() - sl.min())), dt, 24);
                p = Math.max(0, Math.min(1, p));
                c.round(x, barY - 1.8f * s, w, 3.6f * s, 1.8f * s, 0xFF343434);
                c.round(x, barY - 1.8f * s, Math.max(3.6f * s, w * p), 3.6f * s, 1.8f * s, accent);
                c.circle(x + w * p, barY, 4 * s, accent);
            }
            return h;
        }
        if (setting instanceof Choice ch) {
            List<String> name = wrap(c, ch.name(), nameFs, w, true, 3);
            float h = (30 + name.size() * 11) * s;
            if (draw) {
                float ty = y + 10 * s;
                for (String line : name) { c.text(x, ty, nameFs, TEXT, line, true); ty += 11 * s; }
                float by = y + h - 25 * s;
                if (live && tapped(x, by, w, 21 * s)) { boolean was = openChoice == ch; closePopups(); openChoice = was ? null : ch; }
                c.round(x, by, w, 21 * s, 5 * s, 0xFF242424);
                c.text(x + 7 * s, by + 10.5f * s, 7.6f * s, TEXT, fit(c, ch.values().get(ch.get().getAsInt()), 7.6f * s, w - 24 * s, false), false);
                c.icon(x + w - 9 * s, by + 10.5f * s, 11 * s, openChoice == ch ? accent : MUTED, openChoice == ch ? "expand_less" : "expand_more");
                if (openChoice == ch) anchor(x, by, w, 21 * s);
            }
            return h;
        }
        if (setting instanceof Action a) {
            float h = 27 * s;
            if (draw) {
                if (live && tapped(x, y + 3 * s, w, 22 * s)) a.run().run();
                int base = a.color() == 0 ? 0xFF262626 : a.color();
                c.round(x, y + 3 * s, w, 22 * s, 5 * s, live && hover(x, y + 3 * s, w, 22 * s) ? blend(base, 0xFFFFFFFF, .12f) : base);
                String label = fit(c, a.label().get(), 8 * s, w - 8 * s, true);
                c.centered(x + w / 2, y + 14 * s, 8 * s, a.color() == 0 ? TEXT : ON_ACCENT, label, true);
            }
            return h;
        }
        if (setting instanceof Info info) {
            float ty = y + 8 * s, h = 4 * s;
            for (Line line : info.lines().get()) {
                for (String part : wrap(c, line.text(), 7.4f * s, w, false, 4)) {
                    if (draw) c.text(x, ty, 7.4f * s, line.color(), part, false);
                    ty += 10 * s; h += 10 * s;
                }
            }
            return h;
        }
        ColorValue col = (ColorValue) setting;
        float h = 24 * s;
        if (draw) {
            if (live && tapped(x, y, w, h)) { boolean was = openColor == col; closePopups(); openColor = was ? null : col; }
            c.text(x, y + 11 * s, nameFs, TEXT, col.name(), true);
            c.round(x + w - 15 * s, y + 4 * s, 15 * s, 14 * s, 4 * s, openColor == col ? WHITE : 0x55FFFFFF);
            c.round(x + w - 14 * s, y + 5 * s, 13 * s, 12 * s, 3 * s, col.get().getAsInt());
            if (openColor == col) anchor(x, y, w, h);
        }
        return h;
    }

    // ---------------------------------------------------------------- bảng nổi
    private void anchor(float x, float y, float w, float h) { anchorX = x; anchorY = y; anchorW = w; anchorH = h; }

    private void closePopups() { openChoice = null; openColor = null; popupKnown = false; }

    private void popups(Canvas c, boolean pressed) {
        boolean wasBlocked = blocked;
        blocked = false;
        if (openChoice != null && anchorW > 0) {
            Choice ch = openChoice;
            float rowH = 19 * s, h = ch.values().size() * rowH + 6 * s;
            popW = anchorW; popH = h; popX = anchorX;
            popY = anchorY + anchorH + 2 * s;
            if (popY + h > py + ph - 4 * s) popY = anchorY - h - 2 * s;
            popupKnown = true;
            c.round(popX - s, popY - s, popW + 2 * s, popH + 2 * s, 6 * s, 0xFF4A3B45);
            c.round(popX, popY, popW, popH, 5 * s, 0xFF171717);
            for (int i = 0; i < ch.values().size(); i++) {
                float ry = popY + 3 * s + i * rowH;
                boolean sel = i == ch.get().getAsInt();
                if (tapped(popX, ry, popW, rowH)) { ch.set().accept(i); closePopups(); }
                if (sel || hover(popX, ry, popW, rowH)) c.round(popX + 2 * s, ry, popW - 4 * s, rowH, 3.5f * s, sel ? 0xFF3A2C34 : 0xFF292929);
                c.text(popX + 7 * s, ry + rowH / 2, 7.6f * s, sel ? WHITE : TEXT, fit(c, ch.values().get(i), 7.6f * s, popW - 22 * s, false), false);
                if (sel) c.icon(popX + popW - 9 * s, ry + rowH / 2, 9 * s, accent, "check");
            }
        } else if (openColor != null && anchorW > 0) {
            colorPicker(c, pressed);
        }
        blocked = wasBlocked;
    }

    private void colorPicker(Canvas c, boolean pressed) {
        ColorValue col = openColor;
        float w = 140 * s, h = 114 * s;
        float x = Math.max(px + 4 * s, Math.min(px + pw - w - 4 * s, anchorX + anchorW - w));
        float y = anchorY + anchorH + 2 * s;
        if (y + h > py + ph - 4 * s) y = anchorY - h - 2 * s;
        popX = x; popY = y; popW = w; popH = h; popupKnown = true;
        int argb = col.get().getAsInt();
        float[] hsb = hsb(argb);
        float alpha = (argb >>> 24) / 255f;
        float pad = 7 * s, sx = x + pad, sw = w - pad * 2, sbY = y + 18 * s, sbH = 50 * s, hueY = y + 74 * s, alphaY = y + 90 * s, barH = 8 * s;
        if (pressed && captured == null) {
            if (in(mx, my, sx, sbY, sw, sbH)) captured = "sb";
            else if (in(mx, my, sx, hueY - 3 * s, sw, barH + 6 * s)) captured = "hue";
            else if (in(mx, my, sx, alphaY - 3 * s, sw, barH + 6 * s)) captured = "alpha";
        }
        if (down || tap) {
            float f = Math.max(0, Math.min(1, (mx - sx) / sw));
            if ("sb".equals(captured)) col.set().accept(argb(alpha, hsb[0], f, 1 - Math.max(0, Math.min(1, (my - sbY) / sbH))));
            else if ("hue".equals(captured)) col.set().accept(argb(alpha, f, hsb[1], hsb[2]));
            else if ("alpha".equals(captured)) col.set().accept(argb(f, hsb[0], hsb[1], hsb[2]));
            argb = col.get().getAsInt(); hsb = hsb(argb); alpha = (argb >>> 24) / 255f;
        }
        c.round(x - s, y - s, w + 2 * s, h + 2 * s, 6 * s, 0xFF4A3B45);
        c.round(x, y, w, h, 5 * s, 0xFF171717);
        c.text(x + pad, y + 9 * s, 7.4f * s, WHITE, "Màu", true);
        c.right(x + w - pad, y + 9 * s, 7 * s, TEXT, String.format(Locale.ROOT, "#%08X", argb), false);
        int cols = 32;
        for (int i = 0; i < cols; i++)
            c.vgradient(sx + sw * i / cols, sbY, sw / cols + 1, sbH, argb(1, hsb[0], (i + .5f) / cols, 1), 0xFF000000);
        float cx = sx + sw * hsb[1], cy = sbY + sbH * (1 - hsb[2]);
        c.circle(cx, cy, 4 * s, WHITE);
        c.circle(cx, cy, 2.4f * s, 0xFF000000 | argb);
        int hues = 36;
        for (int i = 0; i < hues; i++) c.rect(sx + sw * i / hues, hueY, sw / hues + 1, barH, argb(1, (i + .5f) / hues, 1, 1));
        c.round(sx + sw * hsb[0] - 1.5f * s, hueY - 2 * s, 3 * s, barH + 4 * s, 1.5f * s, WHITE);
        for (int i = 0; i < 24; i++) c.rect(sx + sw * i / 24, alphaY, sw / 24 + 1, barH, (i & 1) == 0 ? 0xFF34363D : 0xFF1E2026);
        for (int i = 0; i < 24; i++) c.rect(sx + sw * i / 24, alphaY, sw / 24 + 1, barH, ((int) (255 * (i + .5f) / 24) << 24) | (argb & 0xFFFFFF));
        c.round(sx + sw * alpha - 1.5f * s, alphaY - 2 * s, 3 * s, barH + 4 * s, 1.5f * s, WHITE);
        c.text(sx, y + 106 * s, 6.4f * s, MUTED, "Độ đậm", false);
        c.right(sx + sw, y + 106 * s, 6.4f * s, TEXT, Math.round(alpha * 100) + "%", true);
    }

    // ================================================================= tiện ích

    private boolean hover(float x, float y, float w, float h) { return !blocked && in(mx, my, x, y, w, h); }

    /** Một cú bấm (nhấn + nhả không kéo) trong hộp; mỗi cú bấm chỉ một nơi nhận. */
    private boolean tapped(float x, float y, float w, float h) {
        if (!tap || blocked || !in(mx, my, x, y, w, h) || !in(pressX, pressY, x, y, w, h)) return false;
        tap = false;
        return true;
    }

    private static boolean in(float mx, float my, float x, float y, float w, float h) { return mx >= x && mx < x + w && my >= y && my < y + h; }

    private float anim(String key, float target, float dt, float rate) {
        float v = anims.getOrDefault(key, target);
        v += (target - v) * (1 - (float) Math.exp(-rate * dt));
        if (Math.abs(target - v) < .002f) v = target;
        anims.put(key, v);
        return v;
    }

    private static float rubber(float over, float dim) { return over * dim * .55f / (dim + .55f * Math.abs(over)); }

    static String fit(Canvas c, String text, float size, float max, boolean bold) {
        if (c.textWidth(text, size, bold) <= max) return text;
        int n = text.length();
        while (n > 0 && c.textWidth(text.substring(0, n) + "…", size, bold) > max) n--;
        return text.substring(0, n) + "…";
    }

    static List<String> wrap(Canvas c, String text, float size, float max, boolean bold, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        String line = "";
        for (String word : text.split(" ")) {
            String next = line.isEmpty() ? word : line + " " + word;
            if (line.isEmpty() || c.textWidth(next, size, bold) <= max) { line = next; continue; }
            out.add(line);
            line = word;
        }
        out.add(line);
        if (out.size() > maxLines) {
            String rest = String.join(" ", out.subList(maxLines - 1, out.size()));
            out = new ArrayList<>(out.subList(0, maxLines - 1));
            out.add(rest);
        }
        out.replaceAll(l -> fit(c, l, size, max, bold));
        return out;
    }

    static int blend(int from, int to, float t) {
        t = Math.max(0, Math.min(1, t));
        int a = Math.round((from >>> 24) * (1 - t) + (to >>> 24) * t);
        int r = Math.round(((from >> 16) & 255) * (1 - t) + ((to >> 16) & 255) * t);
        int g = Math.round(((from >> 8) & 255) * (1 - t) + ((to >> 8) & 255) * t);
        int b = Math.round((from & 255) * (1 - t) + (to & 255) * t);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    private static float[] hsb(int argb) {
        float r = ((argb >> 16) & 255) / 255f, g = ((argb >> 8) & 255) / 255f, b = (argb & 255) / 255f;
        float max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min, h = 0;
        if (d > 0) {
            if (max == r) h = ((g - b) / d + 6) % 6;
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h /= 6;
        }
        return new float[]{h, max == 0 ? 0 : d / max, max};
    }

    private static int argb(float a, float h, float s, float v) {
        float hh = (h - (float) Math.floor(h)) * 6, f = hh - (int) hh;
        float p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
        float r, g, b;
        switch ((int) hh) {
            case 0 -> { r = v; g = t; b = p; }
            case 1 -> { r = q; g = v; b = p; }
            case 2 -> { r = p; g = v; b = t; }
            case 3 -> { r = p; g = q; b = v; }
            case 4 -> { r = t; g = p; b = v; }
            default -> { r = v; g = p; b = q; }
        }
        return (Math.round(a * 255) << 24) | (Math.round(r * 255) << 16) | (Math.round(g * 255) << 8) | Math.round(b * 255);
    }
}
