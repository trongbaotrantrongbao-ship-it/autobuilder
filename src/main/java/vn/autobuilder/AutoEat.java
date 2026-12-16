package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.FoodComponent;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.SlotActionType;

import java.util.List;

/**
 * Tự ăn khi đói tới mức không chạy nhanh được (thanh đói <= 6): chọn đồ ăn đang có trong túi (ưu tiên đồ thường,
 * để đồ quý như táo vàng đến cuối), giữ chuột phải tới khi ăn xong rồi trả ô đang cầm. Builder tạm nghỉ khi đang ăn.
 */
public final class AutoEat {
    private static boolean eating, started;
    private static int ticks, prevSelected = -1, swapInvSlot = -1, swapHotbar = -1, cooldown;
    private static String status = "";

    public static String status() {
        if (!Config.autoEat) return "TẮT";
        return status.isEmpty() ? "BẬT" : status;
    }

    public static boolean isEating() { return eating; }

    private static boolean precious(String id) { return id.equals("golden_apple") || id.equals("enchanted_golden_apple"); }
    private static boolean bad(String id) {
        return id.equals("rotten_flesh") || id.equals("spider_eye") || id.equals("poisonous_potato") || id.equals("pufferfish") || id.equals("chicken");
    }
    private static boolean forbidden(String id) { return id.equals("chorus_fruit") || id.equals("suspicious_stew"); }  // dịch chuyển / hiệu ứng lạ

    /** @return true nếu đang ăn (Builder nên đứng yên). */
    public static boolean tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null) return false;
        if (!Config.autoEat) { if (eating) finish(mc, false); status = ""; return false; }
        if (cooldown > 0) cooldown--;
        if (eating) {
            ticks++;
            mc.options.useKey.setPressed(true);
            if (p.isUsingItem()) started = true;
            if ((started && !p.isUsingItem()) || ticks > 90 || mc.currentScreen != null) finish(mc, started);
            return eating;
        }
        if (mc.currentScreen != null || cooldown > 0) return false;
        if (p.getHungerManager().getFoodLevel() > Config.eatBelow) { status = ""; return false; }

        PlayerInventory inv = p.getInventory();
        List<ItemStack> main = inv.getMainStacks();
        int best = -1, bestRank = Integer.MAX_VALUE, bestNut = -1;
        for (int i = 0; i < main.size() && i < 36; i++) {
            ItemStack s = main.get(i);
            if (s.isEmpty()) continue;
            FoodComponent f = s.get(DataComponentTypes.FOOD);
            if (f == null) continue;
            String id = Registries.ITEM.getId(s.getItem()).getPath();
            if (forbidden(id)) continue;
            int rank = precious(id) ? 2 : bad(id) ? 1 : 0;
            if (rank < bestRank || (rank == bestRank && f.nutrition() > bestNut)) { best = i; bestRank = rank; bestNut = f.nutrition(); }
        }
        if (best < 0) { status = "HẾT ĐỒ ĂN"; cooldown = 100; return false; }

        prevSelected = inv.getSelectedSlot();
        swapInvSlot = swapHotbar = -1;
        int hot = best;
        if (best >= 9) {                       // đồ ăn nằm trong túi -> đổi vào ô hotbar của mod
            hot = Config.swapHotbarSlot;
            mc.interactionManager.clickSlot(0, best, hot, SlotActionType.SWAP, p);
            swapInvSlot = best; swapHotbar = hot;
        }
        inv.setSelectedSlot(hot);
        eating = true; started = false; ticks = 0;
        status = "ĐANG ĂN";
        return true;
    }

    private static void finish(MinecraftClient mc, boolean ok) {
        eating = false;
        mc.options.useKey.setPressed(false);
        ClientPlayerEntity p = mc.player;
        if (p != null) {
            if (swapInvSlot >= 0 && mc.currentScreen == null) mc.interactionManager.clickSlot(0, swapInvSlot, swapHotbar, SlotActionType.SWAP, p);
            if (prevSelected >= 0) p.getInventory().setSelectedSlot(prevSelected);
        }
        swapInvSlot = swapHotbar = prevSelected = -1;
        cooldown = ok ? 10 : 100;
        status = ok ? "" : "KHÔNG ĂN ĐƯỢC";
    }

    public static void reset(MinecraftClient mc) { if (eating) finish(mc, false); status = ""; }

    private AutoEat() {}
}
