package vn.autobuilder;

import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.item.ItemStack;

import java.util.List;

/** Bảng ALICE AUTOBUILD PLUS: nền tối, viền tím, chữ trắng; xanh = xong, đỏ = thiếu, vàng = cảnh báo. */
public final class AliceHud {
    private static final int BG = 0xE0141018, BORDER = 0xFF8A2BE2, TEXT = 0xFFFFFFFF, MUTED = 0xFFB9B0C4,
            GREEN = 0xFF4ADE80, RED = 0xFFFF5C5C, AMBER = 0xFFFFC857, BLUE = 0xFF4FC3F7, TRACK = 0xFF3A2A44, PURPLE = 0xFFB06CFF;

    public static void register() { HudRenderCallback.EVENT.register((ctx, tick) -> render(ctx)); }

    private static String num(int n) { return String.format("%,d", n).replace(',', '.'); }

    private static void bar(DrawContext c, int x, int y, int w, double frac, int color) {
        frac = Math.max(0, Math.min(1, frac));
        c.fill(x, y, x + w, y + 4, TRACK);
        c.fill(x, y, x + (int) Math.round(w * frac), y + 4, color);
    }

    public static void render(DrawContext c) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!Config.showHud || mc.player == null || mc.options.hudHidden || mc.currentScreen instanceof MenuScreen) return;
        Radar.renderHud(c, mc);
        if (Digger.hudVisible()) { renderDig(c, mc); return; }
        Builder.HudData h = AutoBuilderMod.BUILDER.hud;
        if (!h.visible) return;
        var tr = mc.textRenderer;
        int x = 4, y = 4, w = 214;
        List<Builder.HudMat> mats = h.mats;
        int rows = Math.min(3, mats.size());
        int ph = 174 + (mats.isEmpty() ? 12 : rows * 22) + 12;

        c.fill(x - 1, y - 1, x + w + 1, y + ph + 1, BORDER);
        c.fill(x, y, x + w, y + ph, BG);

        // tiêu đề + trạng thái
        c.drawTextWithShadow(tr, "ALICE", x + 6, y + 5, PURPLE);
        c.drawTextWithShadow(tr, "AUTOBUILD PLUS", x + 6 + tr.getWidth("ALICE "), y + 5, TEXT);
        int sc = h.state.equals("COMPLETED") ? GREEN : h.state.equals("PAUSED") ? AMBER : h.state.equals("BUILDING") ? GREEN : MUTED;
        c.drawTextWithShadow(tr, h.state, x + w - 6 - tr.getWidth(h.state), y + 5, sc);
        int cy = y + 18;
        c.drawTextWithShadow(tr, "Schematic: " + h.name, x + 6, cy, MUTED); cy += 11;
        c.drawTextWithShadow(tr, "Tầng " + (h.layer == Integer.MIN_VALUE ? "-" : String.valueOf(h.layer)) + "  ·  Khu vực: " + h.region, x + 6, cy, TEXT); cy += 13;

        c.drawTextWithShadow(tr, "Toàn schematic", x + 6, cy, TEXT);
        String t1 = num(h.done) + "/" + num(h.total) + " · " + h.pct + "%";
        c.drawTextWithShadow(tr, t1, x + w - 6 - tr.getWidth(t1), cy, h.pct >= 100 ? GREEN : TEXT); cy += 10;
        bar(c, x + 6, cy, w - 12, h.total <= 0 ? 0 : h.done / (double) h.total, h.pct >= 100 ? GREEN : BLUE); cy += 9;

        c.drawTextWithShadow(tr, "Tầng hiện tại", x + 6, cy, TEXT);
        int ld = Math.max(0, h.layerTotal - h.layerLeft);
        String t2 = num(ld) + "/" + num(h.layerTotal);
        c.drawTextWithShadow(tr, t2, x + w - 6 - tr.getWidth(t2), cy, TEXT); cy += 10;
        bar(c, x + 6, cy, w - 12, h.layerTotal <= 0 ? 0 : ld / (double) h.layerTotal, PURPLE); cy += 10;

        c.drawTextWithShadow(tr, "Túi " + h.invUsed + "/36 ô", x + 6, cy, MUTED);
        String gl = "Kính hỗ trợ: " + h.glass;
        c.drawTextWithShadow(tr, gl, x + w - 6 - tr.getWidth(gl), cy, h.glass > 0 ? AMBER : MUTED); cy += 11;
        c.drawTextWithShadow(tr, "Quét Litematica: " + h.scan, x + 6, cy, MUTED); cy += 11;
        int ec = h.eat.equals("ĐANG ĂN") ? AMBER : h.eat.equals("HẾT ĐỒ ĂN") ? RED : h.eat.equals("TẮT") ? MUTED : GREEN;
        c.drawTextWithShadow(tr, "Auto Eat: " + h.eat, x + 6, cy, ec); cy += 11;
        c.drawTextWithShadow(tr, "Tốc độ: " + String.format("%.1f", h.bps) + " block/giây  ·  FPS: " + h.fps, x + 6, cy, h.fps < 20 ? AMBER : MUTED); cy += 11;
        c.drawTextWithShadow(tr, "Đang: " + h.diag, x + 6, cy, MUTED); cy += 11;
        String why = h.why.isEmpty() ? "Lý do: -" : "Lý do: " + tr.trimToWidth(h.why, w - 12 - tr.getWidth("Lý do: "));
        c.drawTextWithShadow(tr, why, x + 6, cy, h.why.isEmpty() ? MUTED : AMBER); cy += 13;

        c.fill(x + 6, cy, x + w - 6, cy + 1, BORDER); cy += 4;
        if (mats.isEmpty()) {
            c.drawTextWithShadow(tr, "Đủ vật liệu", x + 6, cy, GREEN);
        } else {
            c.drawTextWithShadow(tr, "Vật liệu còn thiếu · " + h.missTypes + " loại", x + 6, cy, TEXT); cy += 12;
            for (int i = 0; i < rows; i++) {
                Builder.HudMat m = mats.get(i);
                c.drawItem(new ItemStack(m.item()), x + 6, cy - 2);
                c.drawTextWithShadow(tr, m.name(), x + 26, cy, TEXT);
                String miss = num(m.missing());
                c.drawTextWithShadow(tr, miss, x + w - 6 - tr.getWidth(miss), cy, RED);
                c.drawTextWithShadow(tr, "Túi " + num(m.have()) + " · cần " + num(m.need()), x + 26, cy + 9, MUTED);
                cy += 22;
            }
        }
    }

    private static void renderDig(DrawContext c, MinecraftClient mc) {
        var tr = mc.textRenderer;
        int x = 4, y = 4, w = 214, ph = 152;
        c.fill(x - 1, y - 1, x + w + 1, y + ph + 1, BORDER);
        c.fill(x, y, x + w, y + ph, BG);
        c.drawTextWithShadow(tr, "ALICE", x + 6, y + 5, PURPLE);
        c.drawTextWithShadow(tr, "ĐÀO BASE 3x3", x + 6 + tr.getWidth("ALICE "), y + 5, TEXT);
        String ph0 = Digger.phaseText();
        boolean done = Digger.phase() == Digger.Phase.DONE;
        c.drawTextWithShadow(tr, ph0, x + w - 6 - tr.getWidth(ph0), y + 5, done ? GREEN : Digger.on ? AMBER : MUTED);
        int cy = y + 18;
        int[] b = Digger.activeBox();
        if (b != null) c.drawTextWithShadow(tr, "Vùng " + (b[3] - b[0] + 1) + "×" + (b[4] - b[1] + 1) + "×" + (b[5] - b[2] + 1) + "  ·  Cuốc " + Digger.toolText(), x + 6, cy, MUTED);
        cy += 11;
        c.drawTextWithShadow(tr, "Tầng Y=" + Digger.hudLayer() + "  (" + Math.min(Digger.layersTotal(), Digger.layersDone() + 1) + "/" + Digger.layersTotal() + ")", x + 6, cy, TEXT); cy += 13;
        int total = Digger.totalBlocks(), left = Digger.remainingBlocks(), doneN = Math.max(0, total - left);
        int pct = total <= 0 ? 0 : (int) Math.min(100, doneN * 100L / total);
        c.drawTextWithShadow(tr, "Tiến độ", x + 6, cy, TEXT);
        String t1 = num(doneN) + "/" + num(total) + " · " + pct + "%";
        c.drawTextWithShadow(tr, t1, x + w - 6 - tr.getWidth(t1), cy, pct >= 100 ? GREEN : TEXT); cy += 10;
        bar(c, x + 6, cy, w - 12, total <= 0 ? 0 : doneN / (double) total, pct >= 100 ? GREEN : BLUE); cy += 10;
        c.drawTextWithShadow(tr, "Còn lại: " + num(left) + " block  (tầng này " + num(Digger.layerRemaining()) + ")", x + 6, cy, left == 0 ? GREEN : TEXT); cy += 11;
        var inv = mc.player.getInventory();
        var held = inv.getMainStacks().get(inv.getSelectedSlot());
        String tool = Mender.isPick(held) && held.isDamageable() ? "Cúp: còn " + (held.getMaxDamage() - held.getDamage()) + "/" + held.getMaxDamage() : "Cúp: -";
        boolean low = Mender.isPick(held) && Mender.remaining(held) <= Config.digDurability * 3;
        c.drawTextWithShadow(tr, tool, x + 6, cy, low ? AMBER : MUTED);
        String bt = "EXP: " + Mender.bottleCount(mc.player);
        c.drawTextWithShadow(tr, bt, x + w - 6 - tr.getWidth(bt), cy, MUTED); cy += 11;
        String ms = Mender.active() ? Mender.status() : (Config.digMend ? "sẵn sàng" : "TẮT");
        c.drawTextWithShadow(tr, "Tự sửa: " + ms + "  ·  Tự ăn: " + AutoEat.status(), x + 6, cy, Mender.active() ? AMBER : MUTED); cy += 11;
        c.drawTextWithShadow(tr, String.format("Tốc độ: %.1f block/giây  ·  FPS: %d", Digger.blocksPerSecond(), mc.getCurrentFps()), x + 6, cy, MUTED); cy += 11;
        if (Digger.skippedCount() > 0) { c.drawTextWithShadow(tr, "Bỏ qua: " + Digger.skippedCount() + " block", x + 6, cy, AMBER); cy += 11; }
        String why = Digger.why().isEmpty() ? "Lý do: -" : "Lý do: " + tr.trimToWidth(Digger.why(), w - 12 - tr.getWidth("Lý do: "));
        c.drawTextWithShadow(tr, why, x + 6, cy, Digger.why().isEmpty() ? MUTED : AMBER);
    }

    private AliceHud() {}
}
