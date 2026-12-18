package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;

import java.util.List;

/** Đi theo đường BFS từng điểm một: quay đầu mượt, nhảy khi cần, phát hiện kẹt. */
public final class Mover {
    private List<BlockPos> path;
    private int idx;
    private boolean arrived, failed;
    private boolean pressedFwd, pressedBack, pressedLeft, pressedRight, pressedJump, pressedSprint;
    private BlockPos startPos;

    /** true = KHÔNG tự xoay đầu: đi tới điểm bằng phím tiến/lùi/trái/phải theo hướng đầu hiện tại (đầu đang nhìn block vừa đặt). */
    public boolean lockYaw;
    private int stuckTicks;
    private double lastX, lastZ;

    /** Đoạn đường hiện tại là nhảy qua chỗ trống (>= 2 ô, cùng độ cao). */
    public boolean gapSegment() {
        if (!busy()) return false;
        BlockPos wp = path.get(Math.min(idx, path.size() - 1));
        BlockPos prev = idx > 0 ? path.get(idx - 1) : startPos;
        return prev != null && wp.getY() == prev.getY() && Math.max(Math.abs(wp.getX() - prev.getX()), Math.abs(wp.getZ() - prev.getZ())) >= 2;
    }

    public boolean busy() { return path != null && !arrived && !failed; }
    public boolean arrived() { return arrived; }
    public boolean failed() { return failed; }

    public void follow(List<BlockPos> p) {
        path = p;
        startPos = MinecraftClient.getInstance().player != null ? MinecraftClient.getInstance().player.getBlockPos() : null;
        idx = 0;
        arrived = p == null || p.isEmpty();
        failed = false;
        stuckTicks = 0;
    }

    /** Các ô sắp đi qua (n điểm tiếp theo) – không đặt block vào đây kẻo tự chặn đường rồi nhảy/giật. */
    public java.util.List<BlockPos> ahead(int n) {
        if (path == null || arrived || failed) return java.util.List.of();
        return path.subList(Math.max(0, idx - 1), Math.min(path.size(), idx + n));
    }

    /** Waypoint kế tiếp thấp hơn chỗ đang đứng (đang bước xuống) -> không được ngồi, kẻo bị chặn ở mép. */
    public boolean descending(ClientPlayerEntity p) {
        if (!busy()) return false;
        return path.get(Math.min(idx, path.size() - 1)).getY() < p.getBlockPos().getY();
    }

    public void stop(MinecraftClient mc) {
        path = null;
        arrived = failed = false;
        releaseKeys(mc);
    }

    public void holdJump(MinecraftClient mc, boolean on) {
        if (mc.options == null) return;
        mc.options.jumpKey.setPressed(on);
        pressedJump = on;
    }

    private void releaseKeys(MinecraftClient mc) {
        if (mc.options == null) return;
        if (pressedFwd) { mc.options.forwardKey.setPressed(false); pressedFwd = false; }
        if (pressedBack) { mc.options.backKey.setPressed(false); pressedBack = false; }
        if (pressedLeft) { mc.options.leftKey.setPressed(false); pressedLeft = false; }
        if (pressedRight) { mc.options.rightKey.setPressed(false); pressedRight = false; }
        if (pressedJump) { mc.options.jumpKey.setPressed(false); pressedJump = false; }
        if (pressedSprint) { mc.options.sprintKey.setPressed(false); pressedSprint = false; }
    }

    public void tick(MinecraftClient mc) {
        if (!busy() || mc.player == null) return;
        ClientPlayerEntity p = mc.player;
        BlockPos wp = path.get(idx);
        boolean last = idx == path.size() - 1;

        double cx = wp.getX() + 0.5, cz = wp.getZ() + 0.5;
        double dx = cx - p.getX(), dz = cz - p.getZ();
        double hd = Math.sqrt(dx * dx + dz * dz);
        double tol = last ? 0.25 : 0.5;

        if (hd <= tol && Math.abs(p.getY() - wp.getY()) < 1.0) {
            idx++;
            if (idx >= path.size()) { arrived = true; releaseKeys(mc); return; }
            return;
        }

        // kẹt: gần như không dịch chuyển trong 2 giây
        if (++stuckTicks % 40 == 0) {
            if (Math.hypot(p.getX() - lastX, p.getZ() - lastZ) < 0.15) { failed = true; releaseKeys(mc); return; }
            lastX = p.getX(); lastZ = p.getZ();
        }
        if (stuckTicks == 1) { lastX = p.getX(); lastZ = p.getZ(); }

        float want = (float) (MathHelper.atan2(dz, dx) * 57.2957795 - 90.0);
        float diff = MathHelper.wrapDegrees(want - p.getYaw());
        boolean fwd, back = false, left = false, right = false;
        if (lockYaw && !gapSegment()) {
            // đầu đang bận nhìn block vừa đặt -> đi ngang/lùi theo hướng đầu, không giật đầu về phía đường đi
            double rad = Math.toRadians(diff);
            double f = Math.cos(rad), sd = Math.sin(rad);
            fwd = f > 0.38; back = f < -0.38; right = sd > 0.38; left = sd < -0.38;
            if (last && hd < 0.45) { fwd = back = left = right = false; }
        } else {
            p.setYaw(p.getYaw() + MathHelper.clamp(diff, -40f, 40f));
            fwd = Math.abs(diff) < 60 && !(last && hd < 0.45);
        }
        boolean jump = p.isOnGround() && (wp.getY() > p.getBlockPos().getY() || (p.horizontalCollision && stuckTicks % 40 > 12));   // chỉ nhảy khi phải bước lên bậc (hoặc đang kẹt thật)
        boolean gap = gapSegment();
        if (gap) {                                   // nhảy qua chỗ trống: chạy nước rút, bật nhảy sát mép ô đang đứng
            BlockPos prev = idx > 0 ? path.get(idx - 1) : startPos;
            int span = Math.max(Math.abs(wp.getX() - prev.getX()), Math.abs(wp.getZ() - prev.getZ()));
            fwd = true;
            if (p.isOnGround() && hd <= span - 0.35 && hd > 0.9) jump = true;
            mc.options.sprintKey.setPressed(true); pressedSprint = true;
        } else if (pressedSprint) { mc.options.sprintKey.setPressed(false); pressedSprint = false; }
        mc.options.forwardKey.setPressed(fwd); pressedFwd = fwd;
        mc.options.backKey.setPressed(back);   pressedBack = back;
        mc.options.leftKey.setPressed(left);   pressedLeft = left;
        mc.options.rightKey.setPressed(right); pressedRight = right;
        mc.options.jumpKey.setPressed(jump);   pressedJump = jump;
    }
}
