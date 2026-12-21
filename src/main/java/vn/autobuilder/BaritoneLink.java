package vn.autobuilder;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalBlock;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.util.math.BlockPos;

/**
 * Cầu nối tới Baritone (đã nhúng sẵn trong mod). Mọi lệnh gọi Baritone nằm ở đây; lớp này chỉ được nạp khi
 * {@link #available()} = true, nên thiếu Baritone cũng không làm crash. Baritone CHỈ dùng để ĐI / BẮC CẦU tới chỗ đứng;
 * việc ngắm + đào do Digger tự làm.
 */
final class BaritoneLink {
    private static boolean saved, broken;
    private static boolean oBreak, oPlace, oParkour, oParkourPlace, oParkourAscend, oAutoTool, oInventory, oChatControl;

    private BaritoneLink() {}

    static boolean available() {
        if (broken) return false;
        try { return FabricLoader.getInstance().isModLoaded("baritone"); } catch (Throwable t) { return false; }
    }

    private static IBaritone b() { return BaritoneAPI.getProvider().getPrimaryBaritone(); }

    /** Bật cấu hình an toàn cho việc đào: không phá block, không parkour, chỉ đặt block (bắc cầu) khi được phép. */
    static boolean configure(boolean bridge) {
        try {
            Settings s = BaritoneAPI.getSettings();
            if (!saved) {
                oBreak = s.allowBreak.value; oPlace = s.allowPlace.value; oParkour = s.allowParkour.value;
                oParkourPlace = s.allowParkourPlace.value; oParkourAscend = s.allowParkourAscend.value;
                oAutoTool = s.autoTool.value; oInventory = s.allowInventory.value; oChatControl = s.chatControl.value;
                saved = true;
            }
            s.allowBreak.value = false;
            s.allowPlace.value = bridge;
            s.allowParkour.value = false;
            s.allowParkourPlace.value = false;
            s.allowParkourAscend.value = false;
            s.autoTool.value = false;        // giữ nguyên cúp 3x3 đang cầm
            s.allowInventory.value = false;
            return b() != null;
        } catch (Throwable t) { broken = true; return false; }
    }

    static void restore() {
        if (!saved) return;
        try {
            Settings s = BaritoneAPI.getSettings();
            s.allowBreak.value = oBreak; s.allowPlace.value = oPlace; s.allowParkour.value = oParkour;
            s.allowParkourPlace.value = oParkourPlace; s.allowParkourAscend.value = oParkourAscend;
            s.autoTool.value = oAutoTool; s.allowInventory.value = oInventory; s.chatControl.value = oChatControl;
        } catch (Throwable ignored) { }
        saved = false;
    }

    /** Đi tới ô đứng (toạ độ chân). */
    static boolean goTo(BlockPos feet) {
        try { b().getCustomGoalProcess().setGoalAndPath(new GoalBlock(feet)); return true; }
        catch (Throwable t) { broken = true; return false; }
    }

    /** Baritone còn đang tính đường / đang đi? */
    static boolean busy() {
        try { return b().getPathingBehavior().isPathing() || b().getCustomGoalProcess().isActive(); }
        catch (Throwable t) { return false; }
    }

    static void cancel() {
        try { b().getPathingBehavior().cancelEverything(); } catch (Throwable ignored) { }
    }
}
