package vn.shopbuyer;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Đang mở shop / kho mà tay phụ hết totem (vừa nổ): tự lấy 1 totem trong kho đưa vào tay phụ
 * (giống rê chuột vào totem rồi bấm F). Lặp lại liên tục mỗi lần nổ.
 */
public final class TotemSwap {
    private static long last;

    public static void tick(MinecraftClient mc) {
        if (!ShopConfig.autoTotem || mc.player == null || mc.getNetworkHandler() == null) return;
        ClientPlayerEntity p = mc.player;
        ScreenHandler h = p.currentScreenHandler;
        boolean containerOpen = h != null && h != p.playerScreenHandler;
        if (!containerOpen && !(mc.currentScreen instanceof HandledScreen<?>)) return;
        if (!p.getOffHandStack().isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - last < 120) return;                       // chờ server cập nhật rồi mới thử lại
        Slot best = null;
        for (Slot s : h.slots) {
            if (s.inventory != p.getInventory() || s.getIndex() >= 36) continue;
            if (!s.getStack().isOf(Items.TOTEM_OF_UNDYING)) continue;
            if (best == null || (best.getIndex() < 9 && s.getIndex() >= 9)) best = s;   // ưu tiên totem ở kho hơn hotbar
        }
        if (best == null) return;
        last = now;
        mc.getNetworkHandler().sendPacket(new ClickSlotC2SPacket(h.syncId, h.getRevision(), (short) best.id, (byte) 40,
                SlotActionType.SWAP, new Int2ObjectOpenHashMap<>(), net.minecraft.screen.sync.ItemStackHash.EMPTY));
    }

    private TotemSwap() {}
}
