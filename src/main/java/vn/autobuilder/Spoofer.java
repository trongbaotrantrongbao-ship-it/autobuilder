package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Đặt với hướng nhìn "ảo" theo kiểu EasyRedstone (CC0): KHÔNG gửi gói xoay đầu thừa.
 * Hướng ảo được gắn vào đúng gói di chuyển bình thường của game (mixin trong sendMovementPackets), sau đó trả lại hướng thật;
 * các lần bấm đặt được gửi SAU gói đó (cuối tick). Mỗi tick vẫn chỉ có 1 gói di chuyển -> server chống hack không kéo lại.
 */
public final class Spoofer {
    private record Pending(BlockHitResult hit, Item item) {}

    private static float yaw, pitch, realYaw, realPitch;
    private static boolean armed, applied, sent;
    private static int age;
    private static final List<Pending> queue = new ArrayList<>();

    /** Hướng nhìn server đang thấy (hướng trong gói di chuyển gần nhất). */
    public static float sentYaw, sentPitch;

    /** Đang chờ gói di chuyển mang hướng ảo đi (chưa đặt được thêm). */
    public static boolean busy() { return armed || !queue.isEmpty(); }

    public static void cancel() { armed = false; sent = false; queue.clear(); }

    /** Đặt hướng ảo cho gói di chuyển của tick kế tiếp. */
    public static void arm(float y, float p) {
        yaw = y; pitch = p;
        armed = true; sent = false; age = 0;
    }

    /** Xếp 1 lần bấm đặt, gửi ngay sau gói mang hướng ảo. Chỉ dùng sau arm(). */
    public static void add(BlockHitResult hit, Item item) { queue.add(new Pending(hit, item)); }

    public static float armedYaw() { return yaw; }
    public static float armedPitch() { return pitch; }
    public static boolean isArmed() { return armed; }

    // gọi từ mixin
    public static void beforeMove(ClientPlayerEntity p) {
        if (armed && !sent && !applied) {
            realYaw = p.getYaw(); realPitch = p.getPitch();
            p.setYaw(yaw); p.setPitch(pitch);
            applied = true;
        }
        sentYaw = p.getYaw(); sentPitch = p.getPitch();
    }

    public static void afterMove(ClientPlayerEntity p) {
        if (!applied) return;
        p.setYaw(realYaw); p.setPitch(realPitch);
        applied = false;
        sent = true;
    }

    /** Cuối mỗi tick: nếu gói mang hướng ảo đã đi thì bấm đặt các block đã xếp hàng. */
    public static void flush(MinecraftClient mc) {
        if (!armed) { queue.clear(); return; }
        if (!sent) {
            if (++age > 5) { armed = false; queue.clear(); }   // quá lâu (đang mở menu...) -> bỏ
            return;
        }
        armed = false;
        sent = false;
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.interactionManager == null) { queue.clear(); return; }
        for (Pending q : queue) {
            if (q.item() != null && !Util.selectNow(mc, q.item())) continue;   // không chọn được đúng món thì bỏ, không đặt nhầm món đang cầm
            Util.useBlockAs(mc, q.hit(), yaw, pitch);   // client mô phỏng đúng hướng ảo như server -> block hiện đúng state ngay
        }
        queue.clear();
    }

    private Spoofer() {}
}
