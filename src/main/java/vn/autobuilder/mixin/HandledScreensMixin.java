package vn.autobuilder.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreens;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.screen.ScreenHandlerType;
import net.minecraft.text.Text;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vn.autobuilder.AutoBuilderMod;

/** Khi AutoBuilder đang xây: không mở GUI (hopper, rương, lò...) trên client, báo server đóng ngay. */
@Mixin(HandledScreens.class)
public class HandledScreensMixin {
    @Inject(method = "open", at = @At("HEAD"), cancellable = true, require = 0)
    private static void autobuilder_noGui(ScreenHandlerType<?> type, MinecraftClient client, int id, Text title, CallbackInfo ci) {
        if (AutoBuilderMod.BUILDER.guiSuppressed() && client.getNetworkHandler() != null) {
            ci.cancel();
            client.getNetworkHandler().sendPacket(new CloseHandledScreenC2SPacket(id));
        }
    }
}
