package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;

/** Tiện ích luôn chạy nền: tự chạy nhanh (sprint) và sáng tối đa (fullbright). */
public final class Extras {
    private static StatusEffectInstance mine;   // hiệu ứng nhìn đêm do mod tự thêm (chỉ trên máy mình)

    public static void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null) { mine = null; return; }
        fullBright(p);
        sprint(mc, p);
    }

    /** Nhìn đêm phía client: server không biết, không đổi gì trong thế giới. Không đụng vào nhìn đêm thật (thuốc, beacon). */
    private static void fullBright(ClientPlayerEntity p) {
        StatusEffectInstance cur = p.getStatusEffect(StatusEffects.NIGHT_VISION);
        if (Config.fullBright) {
            if (cur == null) {
                mine = new StatusEffectInstance(StatusEffects.NIGHT_VISION, StatusEffectInstance.INFINITE, 0, false, false, false);
                p.addStatusEffect(mine);
            }
        } else {
            if (mine != null && cur == mine) p.removeStatusEffect(StatusEffects.NIGHT_VISION);
            mine = null;
        }
    }

    /** Cứ đi tới là chạy nhanh. Tạm nghỉ khi đào / xây / bắc cầu để không làm lệch bước đi của các module đó. */
    private static void sprint(MinecraftClient mc, ClientPlayerEntity p) {
        if (!Config.autoSprint || mc.currentScreen != null) return;
        if (Digger.on || Bridge.on || AutoBuilderMod.BUILDER.isEnabled() || AutoBuilderMod.BUILDER.printerOn) return;
        if (!p.input.playerInput.forward() || p.isSneaking() || p.isUsingItem() || p.horizontalCollision) return;
        if (p.getHungerManager().getFoodLevel() <= 6 && !p.getAbilities().allowFlying) return;
        p.setSprinting(true);
    }

    private Extras() {}
}
