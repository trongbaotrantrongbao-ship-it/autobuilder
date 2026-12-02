package vn.shopbuyer.mixin;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.InventoryS2CPacket;
import net.minecraft.network.packet.s2c.play.OpenScreenS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import vn.shopbuyer.ShopRun;

/**
 * Khi đang mua: đọc gói mở menu / nội dung menu NGAY trên luồng mạng (không đợi khung hình/tick) rồi phản hồi luôn,
 * và không cho client mở GUI (nhanh hơn, không nháy màn hình).
 */
@Mixin(ClientPlayNetworkHandler.class)
public class ClientPlayNetworkHandlerMixin {

    @Inject(method = "onOpenScreen", at = @At("HEAD"), cancellable = true)
    private void shopbuyer_open(OpenScreenS2CPacket packet, CallbackInfo ci) {
        if (!ShopRun.active() || MinecraftClient.getInstance().isOnThread()) return;
        ShopRun.onOpen(packet.getSyncId(), packet.getName().getString());
        ci.cancel();
    }

    @Inject(method = "onInventory", at = @At("HEAD"), cancellable = true)
    private void shopbuyer_inv(InventoryS2CPacket packet, CallbackInfo ci) {
        if (!ShopRun.active() || MinecraftClient.getInstance().isOnThread() || packet.getSyncId() == 0) return;
        if (ShopRun.onContents(packet.getSyncId(), packet.getRevision(), packet.getContents())) ci.cancel();
    }
}
