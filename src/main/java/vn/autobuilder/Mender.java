package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.ItemEnchantmentsComponent;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.screen.slot.SlotActionType;

/**
 * Tự sửa cúp bằng chai EXP (port ý tưởng AutoMend + EXPThrower của Meteor):
 * đưa cúp sang tay trái, cầm chai EXP ở tay phải, nhìn thẳng xuống chân và ném chai liên tục; EXP rơi vào người sẽ
 * hồi độ bền cho cúp (Mending áp dụng cho đồ ở tay trái). Sửa xong thì trả mọi thứ về đúng ô cũ.
 */
public final class Mender {
    private enum Ph { NONE, PICK_IN, BOTTLE_IN, THROW, WAIT_ORBS, BOTTLE_OUT, PICK_OUT }

    private static Ph ph = Ph.NONE;
    private static int pickInv = -1, bottleInv = -1, prevSel = -1, ticks, cd, total;
    private static boolean pickMoved, bottleMoved;
    private static String status = "", reason = "";
    private static boolean ok;

    public static boolean active() { return ph != Ph.NONE; }
    public static String status() { return status; }
    /** true nếu lần sửa gần nhất đạt mục tiêu. */
    public static boolean lastOk() { return ok; }

    // ------------------------------------------------------------------ tiện ích về cúp

    public static boolean isPick(ItemStack s) { return !s.isEmpty() && s.isIn(net.minecraft.registry.tag.ItemTags.PICKAXES); }

    /** Độ bền còn lại (món không có độ bền = rất lớn). */
    public static int remaining(ItemStack s) { return s.isDamageable() ? s.getMaxDamage() - s.getDamage() : Integer.MAX_VALUE; }

    public static boolean hasMending(ItemStack s) {
        ItemEnchantmentsComponent e = s.get(DataComponentTypes.ENCHANTMENTS);
        if (e == null) return false;
        for (RegistryEntry<Enchantment> en : e.getEnchantments()) if (en.matchesKey(Enchantments.MENDING)) return true;
        return false;
    }

    public static int findBottle(ClientPlayerEntity p) {
        var list = p.getInventory().getMainStacks();
        for (int i = 0; i < list.size() && i < 36; i++) if (list.get(i).isOf(Items.EXPERIENCE_BOTTLE)) return i;
        return -1;
    }

    public static int bottleCount(ClientPlayerEntity p) {
        int c = 0;
        var list = p.getInventory().getMainStacks();
        for (int i = 0; i < list.size() && i < 36; i++) if (list.get(i).isOf(Items.EXPERIENCE_BOTTLE)) c += list.get(i).getCount();
        return c;
    }

    private static int screenSlot(int inv) { return inv < 9 ? 36 + inv : inv; }

    private static void select(MinecraftClient mc, int hotbar) {
        PlayerInventory inv = mc.player.getInventory();
        inv.setSelectedSlot(hotbar);
        mc.player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(hotbar));
    }

    // ------------------------------------------------------------------ điều khiển

    /** Bắt đầu sửa cúp ở ô kho pickIdx (0..35). Trả null nếu bắt đầu được, ngược lại là lý do. */
    public static String start(MinecraftClient mc, int pickIdx) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.interactionManager == null) return "chưa vào thế giới";
        if (active()) return null;
        ItemStack pick = p.getInventory().getMainStacks().get(pickIdx);
        if (!isPick(pick)) return "không phải cúp";
        if (!Config.digMendForce && !hasMending(pick)) return "cúp không có Mending";
        if (findBottle(p) < 0) return "hết chai EXP";
        pickInv = pickIdx;
        bottleInv = -1;
        prevSel = p.getInventory().getSelectedSlot();
        pickMoved = bottleMoved = false;
        ticks = 0; cd = 0; total = 0; ok = false;
        ph = Ph.PICK_IN;
        status = "ĐANG SỬA CÚP";
        return null;
    }

    private static int targetDamage(ItemStack s) {
        return (int) Math.floor(s.getMaxDamage() * (100 - Config.digMendToPct) / 100.0);
    }

    /** Chạy mỗi tick khi đang sửa. @return true nếu còn đang sửa (người gọi đứng yên, không đào). */
    public static boolean tick(MinecraftClient mc) {
        if (ph == Ph.NONE) return false;
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.interactionManager == null) { reset(); return false; }
        if (mc.currentScreen != null) return true;           // đang mở GUI: tạm nghỉ (không click kho khi GUI khác mở)
        total++;
        ticks++;
        int syncId = p.playerScreenHandler.syncId;
        switch (ph) {
            case PICK_IN -> {
                if (ticks == 1) {
                    mc.interactionManager.clickSlot(syncId, screenSlot(pickInv), 40, SlotActionType.SWAP, p);   // cúp <-> tay trái
                    pickMoved = true;
                } else if (isPick(p.getOffHandStack())) { ph = Ph.BOTTLE_IN; ticks = 0; }
                else if (ticks > 20) abort(mc, "không đưa được cúp sang tay trái");
            }
            case BOTTLE_IN -> {
                if (p.getMainHandStack().isOf(Items.EXPERIENCE_BOTTLE)) { ph = Ph.THROW; ticks = 0; cd = 2; break; }
                if (ticks == 1) {
                    int b = findBottle(p);
                    if (b < 0) { finish(mc, false, "hết chai EXP"); break; }
                    if (b < 9) select(mc, b);
                    else {
                        mc.interactionManager.clickSlot(syncId, b, Config.swapHotbarSlot, SlotActionType.SWAP, p);
                        bottleInv = b; bottleMoved = true;
                        select(mc, Config.swapHotbarSlot);
                    }
                } else if (ticks > 20) abort(mc, "không cầm được chai EXP");
            }
            case THROW -> {
                ItemStack off = p.getOffHandStack();
                if (!isPick(off)) { abort(mc, "cúp rời tay trái"); break; }
                if (off.getDamage() <= targetDamage(off)) { ph = Ph.WAIT_ORBS; ticks = 0; break; }
                if (p.getHealth() < 6f) { finish(mc, false, "máu thấp, dừng sửa"); break; }
                if (total > 4000) { finish(mc, false, "sửa quá lâu"); break; }
                if (!p.getMainHandStack().isOf(Items.EXPERIENCE_BOTTLE)) { ph = Ph.BOTTLE_IN; ticks = 0; break; }
                p.setPitch(90f);                                     // nhìn thẳng xuống chân
                if (ticks < 3) break;                                // chờ 2-3 tick để server nhận hướng nhìn
                if (--cd <= 0) { Util.useItem(mc); cd = 2; }
                status = "SỬA CÚP " + (100 - (int) (100.0 * off.getDamage() / Math.max(1, off.getMaxDamage()))) + "%";
            }
            case WAIT_ORBS -> {                                       // chờ các viên EXP đang bay tới người
                if (ticks >= 15) { ph = Ph.BOTTLE_OUT; ticks = 0; ok = true; }
            }
            case BOTTLE_OUT -> {
                if (bottleMoved) {
                    mc.interactionManager.clickSlot(syncId, bottleInv, Config.swapHotbarSlot, SlotActionType.SWAP, p);
                    bottleMoved = false;
                }
                ph = Ph.PICK_OUT; ticks = 0;
            }
            case PICK_OUT -> {
                if (pickMoved) {
                    mc.interactionManager.clickSlot(syncId, screenSlot(pickInv), 40, SlotActionType.SWAP, p);
                    pickMoved = false;
                }
                if (prevSel >= 0) select(mc, prevSel);
                status = ok ? "ĐÃ SỬA XONG" : "SỬA DỞ: " + reason;
                ph = Ph.NONE;
                return false;
            }
            default -> { }
        }
        return ph != Ph.NONE;
    }

    private static void abort(MinecraftClient mc, String why) { finish(mc, false, why); }

    private static void finish(MinecraftClient mc, boolean good, String why) {
        ok = good;
        reason = why;
        status = why;
        ph = Ph.BOTTLE_OUT;
        ticks = 0;
    }

    public static void reset() { ph = Ph.NONE; status = ""; }

    /** Dừng ngay và trả đồ về ô cũ (nếu được). */
    public static void cancel(MinecraftClient mc) {
        if (ph == Ph.NONE) return;
        ClientPlayerEntity p = mc.player;
        if (p != null && mc.interactionManager != null && mc.currentScreen == null) {
            int syncId = p.playerScreenHandler.syncId;
            if (bottleMoved) mc.interactionManager.clickSlot(syncId, bottleInv, Config.swapHotbarSlot, SlotActionType.SWAP, p);
            if (pickMoved) mc.interactionManager.clickSlot(syncId, screenSlot(pickInv), 40, SlotActionType.SWAP, p);
            if (prevSel >= 0) select(mc, prevSel);
        }
        bottleMoved = pickMoved = false;
        ph = Ph.NONE;
        status = "";
    }

    private Mender() {}
}
