package vn.shopbuyer;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Bản chép nguyên logic AutoShop của Night (chạy theo tick, dùng GUI thật, ô cố định, lệnh "/shop open gear"):
 * WAIT_SHOP -> CLICK_ITEM -> DECIDE -> (SET_11) -> CONFIRM -> DECIDE ... -> đóng menu.
 */
public final class NightShop {
    private enum State { IDLE, WAIT_SHOP, CLICK_ITEM, DECIDE, SET_11, CONFIRM }

    private static final int SLOT_ITEM_TOTEM = 13, SLOT_ITEM_CRYSTAL = 10, SLOT_ITEM_OBSIDIAN = 9;
    private static final int SLOT_SET_11 = 16, SLOT_CONFIRM = 23;

    private static State state = State.IDLE;
    private static Module mode;
    private static int remaining, ticks, timeoutTicks;
    private static boolean quantitySet;
    private static int startCount, wanted, per;
    private static java.util.List<Integer> setSeq;
    private static int setIdx;
    private static long started;

    public static boolean active() { return state != State.IDLE; }

    public static void start(MinecraftClient mc, Module m) {
        if (state != State.IDLE) { abort(mc, "Đã dừng mua."); return; }
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        int cap = ShopRun.capacity(mc, m);
        if (ShopConfig.amount(m) > 0) cap = Math.min(cap, ShopConfig.amount(m));
        if (cap <= 0) { ShopRun.say(mc, "Kho đã đầy " + m.label + " – không cần mua."); return; }
        mode = m;
        wanted = cap;
        startCount = ShopRun.count(mc, m);
        per = m == Module.TOTEM ? 1 : Math.min(64, cap);          // số item mỗi lần xác nhận (totem: 1 cái)
        remaining = (cap + per - 1) / per;                          // số lần xác nhận
        setSeq = null; setIdx = 0;
        ticks = 0; timeoutTicks = 0; quantitySet = false;
        started = System.currentTimeMillis();
        sendShopCommand(mc);
        state = State.WAIT_SHOP;
        ShopRun.say(mc, "§7[Night] /shop open gear§r → mua " + cap + " " + m.label + " (" + (ShopConfig.amount(m) > 0 ? "số lượng " + ShopConfig.amount(m) : "đầy kho") + ")...");
    }

    private static void sendShopCommand(MinecraftClient mc) {
        if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatCommand("shop open gear");
    }

    public static void stop(MinecraftClient mc) { if (state != State.IDLE) abort(mc, "Đã dừng mua."); }

    public static void tick(MinecraftClient mc) {
        if (state == State.IDLE) return;
        if (mc.player == null || mc.world == null) { state = State.IDLE; return; }
        // kho đầy (không còn chỗ nhét thêm món này) -> dừng ngay, đóng menu
        if ((state == State.DECIDE || state == State.SET_11 || state == State.CONFIRM) && ShopRun.capacity(mc, mode) <= 0) {
            long ms = System.currentTimeMillis() - started;
            state = State.IDLE;
            if (mc.player != null) mc.player.closeHandledScreen();
            ShopRun.say(mc, "§aKho đầy – dừng. Đã có " + (ShopRun.count(mc, mode) - startCount) + " " + mode.label + " mới trong " + ms + " ms.");
            return;
        }
        if (ticks < ShopConfig.nightDelay) { ticks++; return; }
        ticks = 0;
        Screen cs = mc.currentScreen;
        boolean screenOpen = cs instanceof HandledScreen<?> && !(cs instanceof InventoryScreen);
        if (state != State.WAIT_SHOP && !screenOpen) { abort(mc, "Menu shop bị đóng giữa chừng."); return; }
        switch (state) {
            case WAIT_SHOP -> {
                if (screenOpen) { state = State.CLICK_ITEM; timeoutTicks = 0; break; }
                timeoutTicks++;
                if (timeoutTicks % 20 == 0) sendShopCommand(mc);
                if (timeoutTicks > 100) abort(mc, "Menu shop không mở.");
            }
            case CLICK_ITEM -> {
                click(mc, mode.gearSlot);
                state = State.DECIDE;
            }
            case DECIDE -> {
                if (remaining <= 0) { finish(mc); return; }
                if (mode == Module.TOTEM) { state = State.CONFIRM; break; }
                state = quantitySet ? State.CONFIRM : State.SET_11;
            }
            case SET_11 -> {
                if (per == 64 || per == 1) {                         // như Night: 1 cú bấm ô "đặt số lượng" (hoặc để mặc định 1)
                    if (per == 64 && mode.setSlot >= 0) click(mc, mode.setSlot);
                    quantitySet = true;
                    state = State.CONFIRM;
                    break;
                }
                if (setSeq == null) {                                // số lượng tùy chọn: dò nút "đặt thành N"/"thêm N" trong menu mua
                    setSeq = plan(mc, per);
                    setIdx = 0;
                    if (setSeq == null) { abort(mc, "Không chỉnh được số lượng " + per + " (không thấy nút số lượng). " + dumpSlots(mc)); return; }
                }
                if (setIdx < setSeq.size()) { click(mc, setSeq.get(setIdx++)); break; }
                quantitySet = true;
                state = State.CONFIRM;
            }
            case CONFIRM -> {
                click(mc, SLOT_CONFIRM);
                remaining--;
                state = State.DECIDE;
            }
            default -> {}
        }
    }

    /** Dãy ô cần bấm để đặt số lượng = q (đặt thành N lớn nhất <= q rồi cộng thêm). null nếu không đạt đúng q. */
    private static java.util.List<Integer> plan(MinecraftClient mc, int q) {
        var slots = mc.player.currentScreenHandler.slots;
        int box = slots.size() - 36;
        java.util.TreeMap<Integer, Integer> set = new java.util.TreeMap<>(), add = new java.util.TreeMap<>();
        for (int i = 0; i < box; i++) {
            var st = slots.get(i).getStack();
            if (st.isEmpty()) continue;
            String nm = Text2.norm(st.getName().getString());
            if (nm.contains("dat thanh")) { int v = Text2.firstInt(nm); if (v > 0) set.put(v, i); }
            else if (nm.contains("them") || nm.startsWith("+")) { int v = Text2.firstInt(nm); if (v > 0) add.put(v, i); }
        }
        java.util.List<Integer> seq = new java.util.ArrayList<>();
        int have = 1;
        Integer sv = set.floorKey(q);
        if (sv != null) { seq.add(set.get(sv)); have = sv; }
        int need = q - have;
        for (Integer v : add.descendingKeySet()) while (need >= v) { seq.add(add.get(v)); need -= v; }
        return need == 0 ? seq : null;
    }

    private static String dumpSlots(MinecraftClient mc) {
        var slots = mc.player.currentScreenHandler.slots;
        StringBuilder sb = new StringBuilder("Các ô: ");
        for (int i = 0; i < slots.size() - 36; i++) {
            var st = slots.get(i).getStack();
            if (!st.isEmpty()) sb.append(i).append('=').append(st.getName().getString()).append(" | ");
            if (sb.length() > 500) break;
        }
        return sb.toString();
    }

    private static void click(MinecraftClient mc, int slot) {
        if (mc.interactionManager == null || mc.player == null) return;
        mc.interactionManager.clickSlot(mc.player.currentScreenHandler.syncId, slot, 0, SlotActionType.PICKUP, mc.player);
    }

    private static void finish(MinecraftClient mc) {
        long ms = System.currentTimeMillis() - started;
        state = State.IDLE;
        if (mc.player != null) mc.player.closeHandledScreen();
        ShopRun.say(mc, "§aXong (Night): đã gửi mua " + wanted + " " + mode.label + " trong " + ms + " ms.");
    }

    private static void abort(MinecraftClient mc, String why) {
        state = State.IDLE;
        if (mc.player != null) mc.player.closeHandledScreen();
        ShopRun.say(mc, "§c" + why);
    }

    private NightShop() {}
}
