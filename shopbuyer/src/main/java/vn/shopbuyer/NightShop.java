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
    private static int startCount, wanted;
    private static long started;

    public static boolean active() { return state != State.IDLE; }

    public static void start(MinecraftClient mc, Module m) {
        if (state != State.IDLE) { abort(mc, "Đã dừng mua."); return; }
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        int cap = ShopRun.capacity(mc, m);
        if (cap <= 0) { ShopRun.say(mc, "Kho đã đầy " + m.label + " – không cần mua."); return; }
        mode = m;
        wanted = cap;
        startCount = ShopRun.count(mc, m);
        remaining = m == Module.TOTEM ? cap : (cap + 63) / 64;     // totem: mỗi lần xác nhận 1 cái; còn lại: số stack
        ticks = 0; timeoutTicks = 0; quantitySet = false;
        started = System.currentTimeMillis();
        sendShopCommand(mc);
        state = State.WAIT_SHOP;
        ShopRun.say(mc, "§7[Night] /shop open gear§r → mua " + cap + " " + m.label + " (đầy kho)...");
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
                click(mc, mode == Module.TOTEM ? SLOT_ITEM_TOTEM : mode == Module.CRYSTAL ? SLOT_ITEM_CRYSTAL : SLOT_ITEM_OBSIDIAN);
                state = State.DECIDE;
            }
            case DECIDE -> {
                if (remaining <= 0) { finish(mc); return; }
                if (mode == Module.TOTEM) { state = State.CONFIRM; break; }
                state = quantitySet ? State.CONFIRM : State.SET_11;
            }
            case SET_11 -> {
                click(mc, SLOT_SET_11);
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
