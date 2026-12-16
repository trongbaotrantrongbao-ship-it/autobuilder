package vn.autobuilder;

import net.minecraft.item.Item;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;

/** Menu AutoBuilder – mở bằng Shift phải. */
public class MenuScreen extends Screen {

    // ---- bảng màu
    private static final int BG        = 0xF0101319;
    private static final int PANEL     = 0xFF171B23;
    private static final int PANEL_HI  = 0xFF1F2530;
    private static final int BORDER    = 0xFF2A3140;
    private static final int TEXT      = 0xFFE6EAF2;
    private static final int MUTED     = 0xFF8B94A7;
    private static final int ACCENT    = 0xFF4C8DFF;
    private static final int ACCENT_HI = 0xFF6FA3FF;
    private static final int GREEN     = 0xFF2FD07A;
    private static final int RED       = 0xFFFF5C5C;
    private static final int AMBER     = 0xFFFFB84D;

    private static final String[] TABS = {"Điều khiển", "Tốc độ", "Kho rương", "Tùy chọn", "Phạm vi", "Vật liệu"};

    private static final class Hit {
        int x, y, w, h;
        Runnable click;
        DoubleConsumer drag; // nhận tỉ lệ 0..1 theo chiều ngang
        boolean canvas;
        boolean in(double mx, double my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }

    private final List<Hit> hits = new ArrayList<>();
    private Hit active;
    private int tab = 0;
    private int quoteScroll = 0;
    
    private int cutRel = 100000;
    private String toast = "";
    private int toastTicks = 0;

    private int mouseX, mouseY;

    public MenuScreen() { super(Text.literal("ALICE AUTOBUILD PLUS")); }

    @Override public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        Builder b = AutoBuilderMod.BUILDER;
        if (b.scanner.st == Scanner.St.IDLE && b.scanner.version == 0) b.requestScan(MinecraftClient.getInstance());
    }

    @Override
    public void removed() { Config.save(); }

    // ================================================================= vẽ

    @Override
    public void render(DrawContext c, int mx, int my, float delta) {
        mouseX = mx; mouseY = my;
        hits.clear();
        if (toastTicks > 0) toastTicks--;

        int pw = Math.min(width - 10, 430), ph = Math.min(height - 10, 262);
        int px = (width - pw) / 2, py = (height - ph) / 2;

        c.fill(0, 0, width, height, 0x55000000);
        c.fill(px - 1, py - 1, px + pw + 1, py + ph + 1, BORDER);
        c.fill(px, py, px + pw, py + ph, BG);

        // header
        c.fillGradient(px, py, px + pw, py + 24, 0xFF1B2433, 0xFF141A24);
        c.fill(px, py + 24, px + pw, py + 25, ACCENT);
        c.drawTextWithShadow(textRenderer, "ALICE AUTOBUILD PLUS", px + 10, py + 8, TEXT);
        c.drawTextWithShadow(textRenderer, "v" + net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("autobuilder").map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse(""), px + 10 + textRenderer.getWidth("ALICE AUTOBUILD PLUS ") + 2, py + 8, MUTED);

        Builder b = AutoBuilderMod.BUILDER;
        String st; int stc;
        if (b.isEnabled() && b.paused) { st = "TẠM DỪNG"; stc = AMBER; }
        else if (b.isEnabled()) { st = "ĐANG XÂY"; stc = GREEN; }
        else if (b.scanner.st == Scanner.St.RUNNING) { st = "ĐANG QUÉT " + (int) (b.scanner.progress() * 100) + "%"; stc = AMBER; }
        else { st = "ĐÃ DỪNG"; stc = MUTED; }
        int sw = textRenderer.getWidth(st);
        c.drawTextWithShadow(textRenderer, st, px + pw - sw - 28, py + 8, stc);
        button(c, px + pw - 20, py + 5, 14, 14, "x", RED, true, this::close);

        // sidebar
        int sbw = pw < 340 ? 70 : 92;
        c.fill(px, py + 25, px + sbw, py + ph, PANEL);
        c.fill(px + sbw, py + 25, px + sbw + 1, py + ph, BORDER);
        for (int i = 0; i < TABS.length; i++) {
            int ty = py + 30 + i * 22;
            boolean sel = tab == i;
            Hit h = hit(px + 5, ty, sbw - 10, 19);
            final int idx = i;
            h.click = () -> { tab = idx; quoteScroll = 0; };
            boolean hov = h.in(mx, my);
            c.fill(h.x, h.y, h.x + h.w, h.y + h.h, sel ? ACCENT : (hov ? PANEL_HI : PANEL));
            if (sel) c.fill(h.x, h.y, h.x + 2, h.y + h.h, 0xFFFFFFFF);
            c.drawTextWithShadow(textRenderer, TABS[i], h.x + 8, h.y + 6, sel ? 0xFFFFFFFF : TEXT);
        }

        int cx = px + sbw + 10, cy = py + 33, cw = pw - sbw - 20, ch = ph - 40;
        switch (tab) {
            case 0 -> tabControl(c, cx, cy, cw, ch);
            case 1 -> tabSpeed(c, cx, cy, cw, ch);
            case 2 -> tabChests(c, cx, cy, cw, ch);
            case 3 -> tabOptions(c, cx, cy, cw, ch);
            case 4 -> tabRange(c, cx, cy, cw, ch);
            default -> tabMaterials(c, cx, cy, cw, ch);
        }

        if (toastTicks > 0) {
            int tw = textRenderer.getWidth(toast) + 12;
            int tx = px + (pw - tw) / 2, ty = py + ph - 18;
            c.fill(tx, ty, tx + tw, ty + 14, 0xF0000000);
            c.drawTextWithShadow(textRenderer, toast, tx + 6, ty + 3, AMBER);
        }
    }

    // ----------------------------------------------------------------- tab 0
    private void tabControl(DrawContext c, int x, int y, int w, int h) {
        Builder b = AutoBuilderMod.BUILDER;
        MinecraftClient mc = MinecraftClient.getInstance();

        boolean on = b.isEnabled();
        if (on) {
            int half = (w - 6) / 2;
            button(c, x, y, half, 22, b.paused ? "TIẾP TỤC" : "TẠM DỪNG", AMBER, true, () -> b.setPaused(mc, !b.paused));
            button(c, x + half + 6, y, half, 22, "DỪNG XÂY", RED, true, () -> b.setEnabled(mc, false));
        } else {
            button(c, x, y, w, 22, "BẮT ĐẦU XÂY", GREEN, true, () -> {
                String err = b.startBuild(mc);
                if (err != null) toast(err); else close();
            });
        }
        y += 28;

        button(c, x, y, w, 16, "Góc đặt block: " + Planner.Approach.NAMES[Math.floorMod(Config.approachMode, Planner.Approach.NAMES.length)]
                + "  (bấm để đổi)", PANEL_HI, true,
                () -> Config.approachMode = (Config.approachMode + 1) % Planner.Approach.NAMES.length);
        y += 22;

        int col = w >= 250 ? (w - 8) / 2 : w;
        int x2 = w >= 250 ? x + col + 8 : x;
        toggle(c, x, y, col, "Xoay đầu theo hướng đặt", Config.rotateHead, v -> Config.rotateHead = v);
        if (w >= 250) toggle(c, x2, y, col, "Tự di chuyển", Config.autoMove, v -> Config.autoMove = v);
        y += 18;
        if (w < 250) { toggle(c, x, y, col, "Tự di chuyển", Config.autoMove, v -> Config.autoMove = v); y += 18; }
        String[] names = {"Tự mua đồ qua /ah", "Auto Eat (tự ăn)", "Bảng ALICE trên màn hình", "Lướt tâm đặt nhanh", "Hiện khung phạm vi"};
        boolean[] vals = {Config.autoBuy, Config.autoEat, Config.showHud, Config.sweepAim, Config.showFrame};
        java.util.function.Consumer<Boolean>[] sets = new java.util.function.Consumer[]{
                (java.util.function.Consumer<Boolean>) v -> Config.autoBuy = v, (java.util.function.Consumer<Boolean>) v -> Config.autoEat = v,
                (java.util.function.Consumer<Boolean>) v -> Config.showHud = v, (java.util.function.Consumer<Boolean>) v -> Config.sweepAim = v,
                (java.util.function.Consumer<Boolean>) v -> Config.showFrame = v};
        for (int k = 0; k < names.length; k++) {
            boolean right = w >= 250 && (k % 2 == 1);
            toggle(c, right ? x2 : x, y, col, names[k], vals[k], sets[k]::accept);
            if (!(w >= 250) || right || k == names.length - 1) y += 18;
        }
        y += 6;

        if (b.hasLayer()) { line(c, x, y, "Đang xây tầng Y=" + b.layerY() + "  (còn " + b.layerLeft() + " block trong tầng)", GREEN); y += 12; }
        if (b.isEnabled() || b.placed() > 0) { line(c, x, y, "Tiến độ: " + b.percent() + "%   ·   đã đặt " + b.placed() + " block", GREEN); y += 12; }
        line(c, x, y, "Còn lại: " + b.remaining() + " vị trí   Bỏ qua: " + b.skipped(), TEXT); y += 12;
        line(c, x, y, "Đã chi: " + Util.money(b.spentSinceStart()), MUTED);
    }

    // ----------------------------------------------------------------- tab Kho rương
    private void tabChests(DrawContext c, int x, int y, int w, int h) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ChestManager cm = AutoBuilderMod.CHESTS;
        boolean busy = cm.busy();
        int bw = (w - 16) / 3;
        button(c, x, y, bw, 20, busy ? "Đang chạy..." : "Quét rương kho", ACCENT, !busy, () -> { cm.startScan(mc); close(); });
        button(c, x + bw + 8, y, bw, 20, "Dừng", RED, busy, () -> cm.cancel(mc));
        button(c, x + 2 * (bw + 8), y, bw, 20, "Xóa nhớ", AMBER, !busy, () -> { cm.clear(mc); toast("Đã xóa nhớ rương"); });
        y += 26;
        toggle(c, x, y, w, "Lấy đồ từ rương trước khi mua", Config.useChests, v -> Config.useChests = v);
        y += 20;
        slider(c, x, y, w, "Bán kính tìm rương", 8, 128, Config.chestRadius, Config.chestRadius + " block",
                v -> Config.chestRadius = (int) Math.round(v));
        y += 24;
        slider(c, x, y, w, "Nhịp mở / lấy đồ", 1, 10, Config.chestDelayTicks, Config.chestDelayTicks + " tick",
                v -> Config.chestDelayTicks = (int) Math.round(v));
        y += 26;
        if (mc.world != null) {
            int[] k = cm.counts(mc);
            line(c, x, y, "Rương nhớ: " + k[0] + "  ·  đã quét: " + k[1] + "  ·  hết đồ: " + k[2] + "  ·  không mở được: " + k[3], TEXT);
            y += 13;
            for (var e : cm.topItems(mc, 7)) {
                line(c, x, y, Util.englishName(e.getKey()) + " ×" + e.getValue(), MUTED);
                y += 11;
            }
        }
    }

    // ----------------------------------------------------------------- tab Tùy chọn
    private void tabOptions(DrawContext c, int x, int y, int w, int h) {
        toggle(c, x, y, w, "Thông báo của mod trong chat", Config.chatMessages, v -> Config.chatMessages = v); y += 20;
        toggle(c, x, y, w, "Dòng trạng thái trên hotbar", Config.actionBar, v -> Config.actionBar = v); y += 20;
        toggle(c, x, y, w, "Báo tiến độ trong chat mỗi 10%", Config.progressChat, v -> Config.progressChat = v); y += 20;
        toggle(c, x, y, w, PrinterBridge.present() ? "Dùng Litematica Printer để đặt (đã cài)" : "Dùng Litematica Printer (chưa cài mod)", Config.usePrinter, v -> Config.usePrinter = v); y += 20;
        toggle(c, x, y, w, "Đầu xoay theo block vừa đặt", Config.headFollow, v -> Config.headFollow = v); y += 20;
        toggle(c, x, y, w, "Đặt hướng tự do (piston/observer... như EasyRedstone)", Config.freeRotation, v -> Config.freeRotation = v); y += 20;
        toggle(c, x, y, w, "Sửa block sai: đào bỏ rồi đặt lại", Config.fixWrong, v -> Config.fixWrong = v); y += 20;
        toggle(c, x, y, w, "Viền đỏ quanh block sai", Config.showWrong, v -> Config.showWrong = v); y += 20;
        toggle(c, x, y, w, "Giàn giáo bằng kính (nếu có)", Config.scaffoldGlass, v -> Config.scaffoldGlass = v); y += 24;
        toggle(c, x, y, w, "Tự ngồi (sneak) gần mép để không rơi", Config.sneakEdge, v -> Config.sneakEdge = v);
    }

    // ----------------------------------------------------------------- tab Tốc độ
    private void tabSpeed(DrawContext c, int x, int y, int w, int h) {
        int bw = (w - 16) / 3;
        button(c, x, y, bw, 18, "Như video", GREEN, true, () -> {
            Config.fastMode = true; Config.placePerTick = 4; Config.blocksPerSecond = 13; Config.fastRange = 4.0; Config.fastDelayTicks = 0;
            Config.adjustDelayTicks = 1; Config.aimSettleTicks = 0; Config.aimSpeed = 90; toast("Đã chọn: như video (nhanh)");
        });
        button(c, x + bw + 8, y, bw, 18, "Vừa", ACCENT, true, () -> {
            Config.fastMode = false; Config.delayTicks = 2; Config.adjustDelayTicks = 3;
            Config.aimSpeed = 40; Config.aimSettleTicks = 1; toast("Đã chọn: vừa");
        });
        button(c, x + 2 * (bw + 8), y, bw, 18, "Chậm / an toàn", AMBER, true, () -> {
            Config.fastMode = false; Config.delayTicks = 6; Config.adjustDelayTicks = 6;
            Config.aimSpeed = 20; Config.aimSettleTicks = 3; toast("Đã chọn: chậm, an toàn");
        });
        y += 24;
        toggle(c, x, y, w, "Đặt nhanh (nhiều block/tick, không chờ xoay)", Config.fastMode, v -> Config.fastMode = v);
        y += 20;
        if (Config.fastMode) {
            slider(c, x, y, w, "Số block mỗi tick", 1, 30, Config.placePerTick, Config.placePerTick + " block/tick  (~" + (Config.placePerTick * 20) + "/s)",
                    v -> Config.placePerTick = (int) Math.round(v));
            y += 24;
            slider(c, x, y, w, "Bán kính đặt nhanh", 1, 4, Config.fastRange, String.format("%.1f block (tối đa 4)", Config.fastRange),
                    v -> Config.fastRange = Math.round(v * 2) / 2.0);
            y += 24;
            slider(c, x, y, w, "Tốc độ đặt", 1, 60, Config.blocksPerSecond, Config.blocksPerSecond >= 60 ? "không giới hạn" : Config.blocksPerSecond + " block/giây  (10 block ≈ " + String.format("%.2f", 10.0 / Config.blocksPerSecond) + "s)",
                    v -> Config.blocksPerSecond = (int) Math.round(v));
            y += 24;
        } else {
            slider(c, x, y, w, "Delay giữa các khối", 0, 20, Config.delayTicks,
                    Config.delayTicks + " tick  (" + String.format("%.2f", Config.delayTicks * 0.05) + "s)",
                    v -> Config.delayTicks = (int) Math.round(v));
            y += 24;
            slider(c, x, y, w, "Tốc độ xoay đầu", 5, 180, Config.aimSpeed, Config.aimSpeed + " độ/tick",
                    v -> Config.aimSpeed = (int) Math.round(v));
            y += 24;
        }
        slider(c, x, y, w, "Bán kính đặt (hình cầu, tối đa 4)", 2.5, 4.0, Config.reach, String.format("%.1f block", Config.reach),
                v -> Config.reach = Math.round(v * 10) / 10.0);
        y += 24;
        slider(c, x, y, w, "Delay khi chỉnh (repeater...)", 0, 20, Config.adjustDelayTicks,
                Config.adjustDelayTicks + " tick", v -> Config.adjustDelayTicks = (int) Math.round(v));
        y += 24;
        slider(c, x, y, w, "Tốc độ quét", 2, 45, Config.scanMsPerTick, Config.scanMsPerTick + " ms/tick",
                v -> Config.scanMsPerTick = (int) Math.round(v));
        y += 24;
        slider(c, x, y, w, "Độ trễ xem /ah", 0, 40, Config.ahDelayTicks, Config.ahDelayTicks + " tick",
                v -> Config.ahDelayTicks = (int) Math.round(v));
    }

    // ----------------------------------------------------------------- tab 1
    private void tabRange(DrawContext c, int x, int y, int w, int h) {
        Builder b = AutoBuilderMod.BUILDER;
        MinecraftClient mc = MinecraftClient.getInstance();

        slider(c, x, y, w, "Bán kính (X/Z)", 4, 96, Config.scanRadius, Config.scanRadius + " block  (" + (Config.scanRadius * 2 + 1) + " x " + (Config.scanRadius * 2 + 1) + ")",
                v -> { Config.scanRadius = (int) Math.round(v); b.requestScan(mc); });
        y += 24;
        slider(c, x, y, w, "Quét lên trên", 0, 96, Config.scanUp, Config.scanUp + " block",
                v -> { Config.scanUp = (int) Math.round(v); });
        y += 24;
        slider(c, x, y, w, "Quét xuống dưới", 0, 96, Config.scanDown, Config.scanDown + " block",
                v -> { Config.scanDown = (int) Math.round(v); });
        y += 28;

        toggle(c, x, y, w, "Hiện khung phạm vi trong thế giới", Config.showFrame, v -> Config.showFrame = v);
        y += 18;
        toggle(c, x, y, w, "Quét TOÀN BỘ schematic Litematica (khuyên dùng)", Config.scanWholeSchematic,
                v -> { Config.scanWholeSchematic = v; b.requestScan(mc); });
        y += 22;

        int bw = (w - 8) / 2;
        button(c, x, y, bw, 18, "Khóa tâm tại đây", ACCENT, true, () -> { Region.lockHere(mc); b.requestScan(mc); toast("Đã khóa tâm vùng quét"); });
        button(c, x + bw + 8, y, bw, 18, "Quét lại", ACCENT, true, () -> { b.requestScan(mc); toast("Đang quét..."); });
        y += 26;

        int[] bd = Region.bounds(mc);
        line(c, x, y, "Vùng: " + (bd[3] - bd[0] + 1) + " x " + (bd[4] - bd[1] + 1) + " x " + (bd[5] - bd[2] + 1)
                + "   Y " + bd[1] + " → " + bd[4], TEXT); y += 12;
        if (b.scanner.st == Scanner.St.RUNNING)
            line(c, x, y, "Đang quét " + (int) (b.scanner.progress() * 100) + "%", AMBER);
        else if (b.scanner.snap != null)
            line(c, x, y, "Có " + b.scanner.snap.total + " block ảo, " + b.scanner.found.size() + " cần xây", MUTED);
    }

    // ----------------------------------------------------------------- tab Vật liệu
    private void tabMaterials(DrawContext c, int x, int y, int w, int h) {
        Builder b = AutoBuilderMod.BUILDER;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (b.scanner.st == Scanner.St.RUNNING) { line(c, x, y, "Đang quét " + (int) (b.scanner.progress() * 100) + "%...", AMBER); return; }
        java.util.List<java.util.Map.Entry<Item, Integer>> req = new java.util.ArrayList<>(b.scanner.required.entrySet());
        if (req.isEmpty()) { line(c, x, y, "Chưa có dữ liệu – nạp schematic rồi bấm quét ở tab Phạm vi.", MUTED); return; }
        req.sort(java.util.Comparator.comparing(e -> Util.englishName(e.getKey())));
        int missingTypes = 0, missingTotal = 0;
        for (java.util.Map.Entry<Item, Integer> e : req) {
            int have = Util.count(mc.player, e.getKey()) + (Config.useChests ? AutoBuilderMod.CHESTS.total(mc, e.getKey()) : 0);
            int need = e.getValue() - have;
            if (need > 0) { missingTypes++; missingTotal += need; }
        }
        line(c, x, y, "Cần " + req.size() + " loại vật liệu · thiếu " + missingTypes + " loại (" + missingTotal + " cái)", missingTypes == 0 ? GREEN : AMBER);
        y += 14;
        int rowH = 12, visible = Math.max(1, (h - 20) / rowH), n = req.size();
        quoteScroll = Math.max(0, Math.min(quoteScroll, Math.max(0, n - visible)));
        for (int i = 0; i < visible && i + quoteScroll < n; i++) {
            java.util.Map.Entry<Item, Integer> e = req.get(i + quoteScroll);
            int have = Util.count(mc.player, e.getKey()) + (Config.useChests ? AutoBuilderMod.CHESTS.total(mc, e.getKey()) : 0);
            int need = e.getValue();
            int miss = Math.max(0, need - have);
            String name = Util.englishName(e.getKey());
            String right = "cần " + need + " · có " + have + (miss > 0 ? " · thiếu " + miss : " ✓");
            int rw = textRenderer.getWidth(right);
            c.drawTextWithShadow(textRenderer, textRenderer.trimToWidth(name, Math.max(20, w - rw - 12)), x + 2, y + i * rowH, TEXT);
            c.drawTextWithShadow(textRenderer, right, x + w - rw - 4, y + i * rowH, miss > 0 ? AMBER : GREEN);
        }
    }

    // ================================================================= widget

    private Hit hit(int x, int y, int w, int h) {
        Hit hh = new Hit();
        hh.x = x; hh.y = y; hh.w = w; hh.h = h;
        hits.add(hh);
        return hh;
    }

    private void line(DrawContext c, int x, int y, String s, int color) {
        c.drawTextWithShadow(textRenderer, s, x, y, color);
    }

    private void button(DrawContext c, int x, int y, int w, int h, String label, int color, boolean enabled, Runnable r) {
        Hit hh = hit(x, y, w, h);
        boolean hov = enabled && hh.in(mouseX, mouseY);
        if (enabled) hh.click = r;
        int base = enabled ? color : 0xFF3A404D;
        c.fill(x, y, x + w, y + h, hov ? lighten(base) : base);
        c.fill(x, y + h - 1, x + w, y + h, 0x55000000);
        int tw = textRenderer.getWidth(label);
        c.drawTextWithShadow(textRenderer, label, x + (w - tw) / 2, y + (h - 8) / 2, enabled ? 0xFFFFFFFF : MUTED);
    }

    private void toggle(DrawContext c, int x, int y, int w, String label, boolean val, Consumer<Boolean> set) {
        Hit hh = hit(x, y, w, 16);
        hh.click = () -> set.accept(!val);
        boolean hov = hh.in(mouseX, mouseY);
        c.fill(x, y, x + w, y + 16, hov ? PANEL_HI : PANEL);
        // công tắc
        int sx = x + w - 26, sy = y + 3;
        c.fill(sx, sy, sx + 22, sy + 10, val ? GREEN : 0xFF3A404D);
        int kx = val ? sx + 13 : sx + 1;
        c.fill(kx, sy + 1, kx + 8, sy + 9, 0xFFFFFFFF);
        String t = label;
        int maxw = w - 34;
        while (textRenderer.getWidth(t) > maxw && t.length() > 3) t = t.substring(0, t.length() - 1);
        c.drawTextWithShadow(textRenderer, t, x + 5, y + 4, TEXT);
    }

    private void slider(DrawContext c, int x, int y, int w, String label, double min, double max, double val,
                        String valText, DoubleConsumer set) {
        Hit hh = hit(x, y + 10, w, 10);
        hh.drag = t -> set.accept(min + (max - min) * Math.max(0, Math.min(1, t)));
        c.drawTextWithShadow(textRenderer, label, x, y, TEXT);
        int vw = textRenderer.getWidth(valText);
        c.drawTextWithShadow(textRenderer, valText, x + w - vw, y, ACCENT_HI);
        int by = y + 13;
        c.fill(x, by, x + w, by + 4, 0xFF2A3140);
        double t = (val - min) / (max - min);
        int fx = x + (int) (w * Math.max(0, Math.min(1, t)));
        c.fill(x, by, fx, by + 4, ACCENT);
        c.fill(fx - 2, by - 2, fx + 2, by + 6, 0xFFFFFFFF);
    }

    private static int lighten(int c) {
        int r = Math.min(255, ((c >> 16) & 255) + 24), g = Math.min(255, ((c >> 8) & 255) + 24), b = Math.min(255, (c & 255) + 24);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    private void toast(String s) { toast = s; toastTicks = 120; }

    // ================================================================= nhập liệu

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0) return false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (!h.in(click.x(), click.y())) continue;
            if (h.drag != null) { active = h; h.drag.accept((click.x() - h.x) / (double) h.w); return true; }
            if (h.click != null) { h.click.run(); return true; }
        }
        return super.mouseClicked(click, doubled);
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        if (active != null) { active.drag.accept((click.x() - active.x) / (double) active.w); return true; }
        return super.mouseDragged(click, dx, dy);
    }

    @Override
    public boolean mouseReleased(Click click) {
        active = null;
        return super.mouseReleased(click);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double h, double v) {
        if (tab == 5) { quoteScroll -= (int) Math.signum(v) * 2; return true; }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_RIGHT_SHIFT) { close(); return true; }
        return super.keyPressed(input);
    }
}
