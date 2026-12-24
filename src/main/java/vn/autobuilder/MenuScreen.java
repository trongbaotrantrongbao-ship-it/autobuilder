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

    private static final String[] TABS = {"Điều khiển", "Tốc độ", "Kho rương", "Tùy chọn", "Phạm vi", "Vật liệu", "Printer", "Đào", "Đào·Cài đặt", "Bắc cầu", "Radar", "Tiện ích"};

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
        int step = Math.min(20, (ph - 32) / TABS.length);
        for (int i = 0; i < TABS.length; i++) {
            int ty = py + 30 + i * step;
            boolean sel = tab == i;
            Hit h = hit(px + 5, ty, sbw - 10, step - 2);
            final int idx = i;
            h.click = () -> { tab = idx; quoteScroll = 0; };
            boolean hov = h.in(mx, my);
            c.fill(h.x, h.y, h.x + h.w, h.y + h.h, sel ? ACCENT : (hov ? PANEL_HI : PANEL));
            if (sel) c.fill(h.x, h.y, h.x + 2, h.y + h.h, 0xFFFFFFFF);
            c.drawTextWithShadow(textRenderer, TABS[i], h.x + 8, h.y + (h.h - 7) / 2, sel ? 0xFFFFFFFF : TEXT);
        }

        int cx = px + sbw + 10, cy = py + 33, cw = pw - sbw - 20, ch = ph - 40;
        switch (tab) {
            case 0 -> tabControl(c, cx, cy, cw, ch);
            case 1 -> tabSpeed(c, cx, cy, cw, ch);
            case 2 -> tabChests(c, cx, cy, cw, ch);
            case 3 -> tabOptions(c, cx, cy, cw, ch);
            case 4 -> tabRange(c, cx, cy, cw, ch);
            case 6 -> tabPrinter(c, cx, cy, cw, ch);
            case 7 -> tabDig(c, cx, cy, cw, ch);
            case 8 -> tabDigSettings(c, cx, cy, cw, ch);
            case 9 -> tabBridge(c, cx, cy, cw, ch);
            case 10 -> tabRadar(c, cx, cy, cw, ch);
            case 11 -> tabExtras(c, cx, cy, cw, ch);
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

    // ----------------------------------------------------------------- tab Printer
    private void tabPrinter(DrawContext c, int x, int y, int w, int h) {
        Builder b = AutoBuilderMod.BUILDER;
        MinecraftClient mc = MinecraftClient.getInstance();
        button(c, x, y, w, 22, b.printerOn ? "PRINTER: ĐANG BẬT (bấm để tắt)" : "PRINTER: TẮT (bấm để bật)", b.printerOn ? GREEN : ACCENT, true,
                () -> b.setPrinter(mc, !b.printerOn));
        y += 28;
        toggle(c, x, y, w, "Show Status Message (dòng trên hotbar)", Config.printerStatus, v -> Config.printerStatus = v); y += 18;
        toggle(c, x, y, w, "Chat Feedback (thông báo trong chat)", Config.chatMessages, v -> Config.chatMessages = v); y += 18;
        toggle(c, x, y, w, "Xoay đầu theo MỖI block đặt", Config.headFollow, v -> { Config.headFollow = v; if (v) Config.rotateHead = true; }); y += 18;
        toggle(c, x, y, w, "Smart Placement: hướng tự do (piston/observer...)", Config.freeRotation, v -> Config.freeRotation = v); y += 22;
        slider(c, x, y, w, "Aura Range (tối đa 4 block)", 1.0, 4.0, Config.printerRange, String.format("%.1f", Config.printerRange),
                v -> Config.printerRange = Math.round(v * 10) / 10.0);
        y += 24;
        slider(c, x, y, w, "Aura Delay (tick giữa 2 đợt đặt)", 0, 10, Config.printerDelay, Config.printerDelay + " tick",
                v -> Config.printerDelay = (int) Math.round(v));
        y += 28;
        line(c, x, y, "Schematic Only: luôn bật (không tự đi / giàn giáo / mua / đào).", MUTED); y += 12;
        line(c, x, y, "Hopper Force Facing: luôn đúng hướng (đặt đúng 100% state).", MUTED); y += 12;
        line(c, x, y, "Luôn cần điểm tựa thật, không xuyên tường, tầm ≤ 4 block.", MUTED); y += 12;
        line(c, x, y, "Bật Printer thì tự tắt Auto Build và Printer ngoài (tránh đặt trùng).", MUTED);
    }

    // ----------------------------------------------------------------- tab Đào
    private void tabDig(DrawContext c, int x, int y, int w, int h) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (Digger.on) {
            button(c, x, y, w, 22, "DỪNG ĐÀO", RED, true, () -> Digger.stop(mc, "§cĐÃ DỪNG§r đào base."));
        } else {
            button(c, x, y, w, 22, "BẮT ĐẦU ĐÀO BASE", GREEN, true, () -> {
                String err = Digger.start(mc);
                if (err != null) toast(err); else close();
            });
        }
        y += 28;
        int bw = (w - 8) / 2;
        button(c, x, y, bw, 18, "Góc 1: block đang nhìn", ACCENT, true, () -> Digger.setCorner(mc, 1));
        button(c, x + bw + 8, y, bw, 18, "Góc 2: block đang nhìn", ACCENT, true, () -> Digger.setCorner(mc, 2));
        y += 22;
        line(c, x, y, "Góc 1: " + (Config.digHasC1 ? Config.digC1X + " " + Config.digC1Y + " " + Config.digC1Z : "chưa chọn"), MUTED); y += 11;
        line(c, x, y, "Góc 2: " + (Config.digHasC2 ? Config.digC2X + " " + Config.digC2Y + " " + Config.digC2Z : "chưa chọn"), MUTED); y += 14;
        button(c, x, y, bw, 18, "Xóa 2 góc", AMBER, true, () -> Digger.clearCorners(mc));
        button(c, x + bw + 8, y, bw, 18, "Reset Clear", AMBER, true, () -> { Digger.resetClear(mc); toast("Đã xóa tiến độ"); });
        y += 22;
        int[] r = Digger.activeBox() != null ? Digger.activeBox() : Digger.regionFromConfig(mc);
        if (r != null) line(c, x, y, "Vùng: " + (r[3] - r[0] + 1) + " × " + (r[4] - r[1] + 1) + " × " + (r[5] - r[2] + 1) + "   Y " + r[4] + " → " + r[1], TEXT);
        else line(c, x, y, "Chưa có vùng đào.", AMBER);
        y += 12;
        if (Digger.on || Digger.phase() == Digger.Phase.DONE) {
            line(c, x, y, Digger.phaseText() + " · Y=" + Digger.hudLayer() + " · còn " + Digger.remainingBlocks() + " block", GREEN); y += 11;
            if (!Digger.why().isEmpty()) line(c, x, y, textRenderer.trimToWidth("Lý do: " + Digger.why(), w), AMBER);
        } else {
            line(c, x, y, "Chọn 2 góc (như Excavator) rồi bấm bắt đầu – mod tự đi tới. Phím tắt: Controls > AutoBuilder.", MUTED);
        }
    }

    private int radarScroll;

    private void tabRadar(DrawContext c, int x, int y, int w, int h) {
        final int top = y;
        int bw = (w - 8) / 2;
        toggle(c, x, y, bw, "Bật radar", Config.radarOn, v -> Config.radarOn = v);
        toggle(c, x + bw + 8, y, bw, "Báo chat", Config.radarChat, v -> Config.radarChat = v); y += 17;
        toggle(c, x, y, bw, "Âm báo", Config.radarSound, v -> Config.radarSound = v);
        toggle(c, x + bw + 8, y, bw, "Bảng HUD", Config.radarHud, v -> Config.radarHud = v); y += 17;
        toggle(c, x, y, bw, "Khung ESP", Config.radarEsp, v -> Config.radarEsp = v);
        toggle(c, x + bw + 8, y, bw, "Ghi file log", Config.radarLog, v -> Config.radarLog = v); y += 20;
        java.util.List<Radar.Entry> list = Radar.list();
        line(c, x, y, "Trong vùng: " + Radar.inRangeCount() + " · Đã ghi: " + list.size() + " · Quét: " + Radar.scannedCount(), TEXT);
        button(c, x + w - 94, y - 3, 22, 14, "▲", PANEL_HI, true, () -> radarScroll = Math.max(0, radarScroll - 3));
        button(c, x + w - 70, y - 3, 22, 14, "▼", PANEL_HI, true, () -> radarScroll += 3);
        button(c, x + w - 44, y - 3, 44, 14, "Xóa", AMBER, true, () -> { Radar.clear(); radarScroll = 0; });
        y += 16;
        int rows = Math.min(12, Math.max(3, (h - (y - top) - 12) / 11));
        radarScroll = Math.max(0, Math.min(radarScroll, Math.max(0, list.size() - rows)));
        if (list.isEmpty()) line(c, x, y, "Chưa thấy ai. (Chỉ thấy người mà server gửi cho bạn.)", MUTED);
        for (int i = 0; i < rows && radarScroll + i < list.size(); i++) {
            Radar.Entry e = list.get(radarScroll + i);
            String tag = (e.invisible ? " [TÀNG HÌNH]" : e.invisibleEver ? " [từng ẩn]" : "") + (e.listed ? "" : " [không có trong tab]");
            String right = e.inRange ? (int) e.dist + "m · chunk " + ((int) Math.floor(e.x) >> 4) + "," + ((int) Math.floor(e.z) >> 4) : "rời " + Radar.ago(e.lastSeen) + " trước";
            int rw = textRenderer.getWidth(right);
            String left = textRenderer.trimToWidth((e.inRange ? "● " : "○ ") + e.name + tag, w - rw - 8);
            line(c, x, y, left, e.invisible ? RED : e.inRange ? GREEN : MUTED);
            line(c, x + w - rw, y, right, MUTED);
            y += 11;
        }
        if (list.size() > rows) line(c, x, y, "Cuộn chuột để xem thêm (" + (radarScroll + 1) + "-" + Math.min(list.size(), radarScroll + rows) + "/" + list.size() + ")", MUTED);
    }

    private void tabBridge(DrawContext c, int x, int y, int w, int h) {
        MinecraftClient mc = MinecraftClient.getInstance();
        button(c, x, y, w, 22, Bridge.on ? "BẮC CẦU: ĐANG BẬT (bấm để tắt)" : "BẮC CẦU: TẮT (bấm để bật rồi đóng menu)", Bridge.on ? GREEN : ACCENT, true, () -> {
            boolean was = Bridge.on;
            Bridge.toggle(mc);
            if (!was && Bridge.on) close();
        });
        y += 28;
        slider(c, x, y, w, "Số block tối đa (0 = không giới hạn)", 0, 200, Config.bridgeMax, String.valueOf(Config.bridgeMax), v -> Config.bridgeMax = (int) Math.round(v));
        y += 28;
        line(c, x, y, "Đứng trên mặt đất, nhìn về hướng muốn bắc cầu, rồi bật.", TEXT); y += 12;
        line(c, x, y, "Mod tự ngồi (sneak), đi lùi ra sát mép, đặt block vào", MUTED); y += 11;
        line(c, x, y, "mặt bên của mép rồi đi tiếp. Không bao giờ rơi.", MUTED); y += 11;
        line(c, x, y, "Dùng block đặc trong túi (không cát/sỏi/rương).", MUTED); y += 11;
        line(c, x, y, "Phím tắt: Controls > AutoBuilder. Lệnh: /autobuilder bridge", MUTED);
    }

    private static final String[] SHAPES = {"Mặt (lưới)", "Viền", "Cả hai"};
    private static final int[] LINE_COLORS = {0xFFE040FB, 0xFF00E5FF, 0xFF30D158, 0xFFFFD60A, 0xFFFF5C5C, 0xFFFFFFFF};

    private void tabExtras(DrawContext c, int x, int y, int w, int h) {
        toggle(c, x, y, w, "Tự chạy nhanh khi đi tới", Config.autoSprint, v -> Config.autoSprint = v); y += 18;
        toggle(c, x, y, w, "Sáng tối đa (Full Brightness)", Config.fullBright, v -> Config.fullBright = v); y += 24;
        line(c, x, y, "Chạy nhanh tạm nghỉ khi đang đào / xây / bắc cầu.", MUTED); y += 11;
        line(c, x, y, "Lệnh: /autobuilder sprint, /autobuilder bright", MUTED);
    }

    private void tabDigSettings(DrawContext c, int x, int y, int w, int h) {
        toggle(c, x, y, w, "Dùng Baritone để đi bộ (lỗi thì tự đi bộ của mod)", Config.digBaritone, v -> Config.digBaritone = v); y += 18;
        toggle(c, x, y, w, "Tự bắc cầu (của mod) khi chỗ đứng cách xa / không có nền", Config.digBridge, v -> Config.digBridge = v); y += 18;
        toggle(c, x, y, w, "Góc xuống tầng mới: dùng Góc 2 (tắt = Góc 1)", Config.digEntryC2, v -> Config.digEntryC2 = v); y += 22;
        slider(c, x, y, w, "Được đào quá vùng tối đa", 0, 1, Config.digOvershoot, Config.digOvershoot + " block", v -> Config.digOvershoot = (int) Math.round(v)); y += 24;
        slider(c, x, y, w, "Độ bền tối thiểu (dừng để sửa / đổi cúp)", 0, 200, Config.digDurability, String.valueOf(Config.digDurability), v -> Config.digDurability = (int) Math.round(v)); y += 24;
        toggle(c, x, y, w, "Tự sửa cúp bằng chai EXP (Mending)", Config.digMend, v -> Config.digMend = v); y += 18;
        toggle(c, x, y, w, "Sửa cả cúp không có Mending", Config.digMendForce, v -> Config.digMendForce = v); y += 18;
        toggle(c, x, y, w, "Auto Eat (tự ăn)", Config.autoEat, v -> Config.autoEat = v); y += 18;
        toggle(c, x, y, w, "Handle Gravel (chờ cát/sỏi rồi quét lại)", Config.digGravel, v -> Config.digGravel = v); y += 18;
        toggle(c, x, y, w, "Không phá rương / lò / redstone", Config.digProtect, v -> Config.digProtect = v); y += 18;
        toggle(c, x, y, w, "Chat Feedback", Config.digChat, v -> Config.digChat = v); y += 18;
        toggle(c, x, y, w, "Render Box (vẽ hộp vùng đào)", Config.digRenderBox, v -> Config.digRenderBox = v); y += 20;
        int bw = (w - 8) / 2;
        button(c, x, y, bw, 16, "Shape: " + SHAPES[Config.digShapeMode], PANEL_HI, true, () -> Config.digShapeMode = (Config.digShapeMode + 1) % 3);
        button(c, x + bw + 8, y, bw, 16, "Màu viền (đổi)", Config.digLineColor, true, () -> {
            int i = 0;
            for (int k = 0; k < LINE_COLORS.length; k++) if (LINE_COLORS[k] == Config.digLineColor) i = k;
            Config.digLineColor = LINE_COLORS[(i + 1) % LINE_COLORS.length];
            Config.digSideColor = (Config.digLineColor & 0xFFFFFF) | 0x60000000;
        });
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
        line(c, x, y, "Tốc độ đặt / xoay đầu / quét: LUÔN ở mức tối đa (đã bỏ các thanh chỉnh).", GREEN); y += 14;
        line(c, x, y, "Mod vẫn tuân thủ: tầm với ≤ 4 block, không đặt xuyên tường.", TEXT); y += 20;
        slider(c, x, y, w, "Bán kính đặt (hình cầu, tối đa 4)", 2.5, 4.0, Config.reach, String.format("%.1f block", Config.reach),
                v -> Config.reach = Math.round(v * 10) / 10.0);
        y += 24;
        slider(c, x, y, w, "Độ trễ xem /ah (chỉ ảnh hưởng việc mua đồ)", 0, 40, Config.ahDelayTicks, Config.ahDelayTicks + " tick",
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
        if (tab == 10) { radarScroll -= (int) Math.signum(v) * 2; return true; }
        return super.mouseScrolled(mx, my, h, v);
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_RIGHT_SHIFT) { close(); return true; }
        return super.keyPressed(input);
    }
}
