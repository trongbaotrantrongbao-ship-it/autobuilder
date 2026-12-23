package vn.autobuilder;

import net.minecraft.block.BlockState;
import net.minecraft.block.FallingBlock;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/**
 * BẮC CẦU kiểu "ninja bridge": ngồi xuống (sneak), đi LÙI ra sát mép block cuối rồi đặt block vào mặt bên của mép đó.
 * Ngồi nên không bao giờ rơi; hướng cầu = hướng nhìn ngang lúc bật; tự giữ thẳng hàng. Chỉ dùng block đặc (không cát/sỏi/rương).
 */
public final class Bridge {
    public static boolean on;
    private static Direction dir = Direction.NORTH;
    private static BlockPos origin = BlockPos.ORIGIN;
    private static int baseY, placed, cd, tick, waitVerify, fails, idle;
    private static BlockPos pending;
    private static String status = "";

    // ---- chế độ TỰ LÁI tới đích (do Digger gọi): bắc cầu theo hình chữ L tới ô đứng, không phụ thuộc Baritone
    public enum R { RUN, DONE, FAIL }
    private static boolean auto, xFirst;
    private static BlockPos goal = BlockPos.ORIGIN;
    private static R autoR = R.RUN;
    private static String autoMsg = "";

    public static String autoMsg() { return autoMsg; }

    public static void startAuto(MinecraftClient mc, BlockPos g, boolean xf) {
        ClientPlayerEntity p = mc.player;
        goal = g; xFirst = xf; auto = true; autoR = R.RUN; autoMsg = "";
        BlockPos f = BlockPos.ofFloored(p.getX(), p.getY() + 0.01, p.getZ());
        origin = f; baseY = f.getY();
        placed = 0; cd = 0; tick = 0; waitVerify = 0; fails = 0; idle = 0; pending = null;
        int dx = g.getX() - f.getX(), dz = g.getZ() - f.getZ();
        boolean useX = xf ? dx != 0 : dz == 0;
        dir = useX ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    public static R driveAuto(MinecraftClient mc) {
        if (!auto) return R.FAIL;
        core(mc);
        return autoR;
    }

    public static void endAuto(MinecraftClient mc) {
        if (!auto) return;
        auto = false;
        release(mc);
    }

    /** Kết thúc có lỗi: chế độ tự lái chỉ báo FAIL cho Digger; chế độ tay thì tắt hẳn. */
    private static void end(MinecraftClient mc, String msg) {
        if (auto) { autoR = R.FAIL; autoMsg = msg; release(mc); }
        else stop(mc, msg);
    }

    public static String status() { return status; }
    public static int placed() { return placed; }

    public static void toggle(MinecraftClient mc) {
        if (on) stop(mc, "§cĐÃ TẮT§r bắc cầu (đã đặt " + placed + " block).");
        else {
            String err = start(mc);
            if (err != null) Util.chat(mc, "§e" + err);
        }
    }

    public static String start(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) return "Chưa vào thế giới.";
        if (Digger.on || AutoBuilderMod.BUILDER.isEnabled() || AutoBuilderMod.BUILDER.printerOn) return "Hãy tắt Đào base / Auto Build / Printer trước khi bắc cầu.";
        if (!p.isOnGround()) return "Hãy đứng trên mặt đất rồi bật bắc cầu.";
        if (pickItem(p) == null) return "Không có block đặc nào trong túi để bắc cầu.";
        dir = p.getHorizontalFacing();
        origin = p.getBlockPos();
        baseY = origin.getY();
        placed = 0; cd = 0; tick = 0; waitVerify = 0; fails = 0; idle = 0; pending = null;
        on = true;
        status = "ĐANG BẮC CẦU";
        Util.chat(mc, "§aBẮT ĐẦU BẮC CẦU§r hướng §b" + dir.asString() + "§r – ngồi, đi lùi ra mép và đặt block.");
        return null;
    }

    public static void stop(MinecraftClient mc, String msg) {
        boolean was = on;
        on = false;
        release(mc);
        status = "";
        if (was && msg != null) Util.chat(mc, msg);
    }

    private static void release(MinecraftClient mc) {
        if (mc.options == null) return;
        mc.options.sneakKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
    }

    private static boolean free(ClientWorld w, BlockPos pos) {
        BlockState s = w.getBlockState(pos);
        return s.isAir() || !s.getFluidState().isEmpty();
    }

    private static boolean usable(MinecraftClient mc, ItemStack s) {
        if (s.isEmpty() || !(s.getItem() instanceof BlockItem bi)) return false;
        BlockState st = bi.getBlock().getDefaultState();
        if (bi.getBlock() instanceof FallingBlock || st.hasBlockEntity() || Nav.redstoneish(st)) return false;
        return st.isFullCube(mc.world, BlockPos.ORIGIN);
    }

    private static Item pickItem(ClientPlayerEntity p) {
        MinecraftClient mc = MinecraftClient.getInstance();
        var inv = p.getInventory();
        ItemStack cur = inv.getMainStacks().get(inv.getSelectedSlot());
        if (usable(mc, cur)) return cur.getItem();
        var list = inv.getMainStacks();
        for (int i = 0; i < list.size() && i < 36; i++) if (usable(mc, list.get(i))) return list.get(i).getItem();
        return null;
    }

    public static void tick(MinecraftClient mc) {
        if (!on) return;
        core(mc);
    }

    private static void core(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w == null || mc.interactionManager == null) { on = false; auto = false; return; }
        if (!auto && (Digger.on || AutoBuilderMod.BUILDER.isEnabled() || AutoBuilderMod.BUILDER.printerOn)) { stop(mc, "Dừng bắc cầu vì module khác đang chạy."); return; }
        if (mc.currentScreen != null) { release(mc); return; }
        tick++;
        if (p.getY() < baseY - 0.6) { end(mc, "§eRơi khỏi cầu – đã dừng."); return; }
        if (!auto && Config.bridgeMax > 0 && placed >= Config.bridgeMax) { stop(mc, "Đã đặt đủ " + placed + " block – dừng."); return; }

        if (auto) {   // đổi hướng theo đường chữ L tới đích
            BlockPos f = BlockPos.ofFloored(p.getX(), p.getY() + 0.01, p.getZ());
            int dx = goal.getX() - f.getX(), dz = goal.getZ() - f.getZ();
            if (dx == 0 && dz == 0) {
                if (Math.abs(f.getY() - goal.getY()) > 1) { end(mc, "§eSai độ cao so với chỗ đứng – dừng bắc cầu."); return; }
                if (p.isOnGround()) { autoR = R.DONE; release(mc); }
                return;
            }
            boolean useX = xFirst ? dx != 0 : dz == 0;
            Direction want = useX ? (dx > 0 ? Direction.EAST : Direction.WEST) : (dz > 0 ? Direction.SOUTH : Direction.NORTH);
            if (want == dir.getOpposite()) { autoR = R.DONE; release(mc); return; }   // đã đi quá đích: coi như tới (Digger tự căn giữa), không quay đầu lại
            if (want != dir) { dir = want; origin = f; pending = null; cd = 0; idle = 0; }
        }

        Item item = pickItem(p);
        if (item == null) { end(mc, "§eHết block để bắc cầu."); return; }
        Util.Sel sel = Util.select(mc, item);
        if (sel == Util.Sel.WAIT) { release(mc); return; }
        if (sel == Util.Sel.MISSING) { end(mc, "§eHết block để bắc cầu."); return; }

        // luôn ngồi + đi lùi (quay lưng về hướng cầu) => mép chặn không cho rơi
        float yaw = (float) Math.toDegrees(Math.atan2(dir.getOffsetX(), -dir.getOffsetZ()));   // quay lưng về hướng cầu: hướng nhìn = ngược `dir`
        Vec3d eye = p.getEyePos();
        BlockPos feet = BlockPos.ofFloored(p.getX(), p.getY() + 0.01, p.getZ());
        BlockPos sup = feet.down();
        if (w.getBlockState(sup).getCollisionShape(w, sup).isEmpty()) sup = sup.offset(dir.getOpposite());   // đang chìa ra mép: block đỡ là ô phía sau
        BlockPos next = sup.offset(dir);

        // vật cản phía trước (thân / đầu)
        BlockPos bodyAhead = next.up();
        if (!w.getBlockState(bodyAhead).getCollisionShape(w, bodyAhead).isEmpty() || !w.getBlockState(bodyAhead.up()).getCollisionShape(w, bodyAhead.up()).isEmpty()) {
            end(mc, "§eGặp vật cản phía trước – dừng bắc cầu.");
            return;
        }

        boolean needPlace = free(w, next);
        float pitch = 80f;
        boolean canPlace = false;
        Vec3d pt = null;
        if (needPlace) {
            pt = new Vec3d(sup.getX() + 0.5 + dir.getOffsetX() * 0.5, sup.getY() + 0.5, sup.getZ() + 0.5 + dir.getOffsetZ() * 0.5);
            double beyond = (eye.x - pt.x) * dir.getOffsetX() + (eye.z - pt.z) * dir.getOffsetZ();   // mắt đã ra ngoài mặt bên chưa
            if (beyond > 0.03) {
                float[] r = Planner.rot(eye, pt);
                Vec3d end = eye.add(Vec3d.fromPolar(r[1], r[0]).multiply(Config.reach + 0.5));
                BlockHitResult hr = w.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
                if (hr.getType() == HitResult.Type.BLOCK && hr.getBlockPos().equals(sup) && hr.getSide() == dir) {
                    pitch = MathHelper.clamp(r[1], 45f, 89f);
                    canPlace = true;
                }
            }
        }
        // xoay đầu (yaw cố định, cúi xuống)
        p.setYaw(yaw);
        p.setPitch(pitch);

        // phím: ngồi + lùi; giữ thẳng hàng bằng phím ngang
        mc.options.sneakKey.setPressed(true);
        boolean back = true;
        if (needPlace && canPlace) back = false;                 // tới mép rồi: đứng yên đặt block
        if (pending != null) back = false;                       // đang chờ server xác nhận block vừa đặt
        double fx = -Math.sin(Math.toRadians(yaw)), fz = Math.cos(Math.toRadians(yaw));
        double rx = -fz, rz = fx;                                // vectơ "bên phải" theo hướng nhìn
        double ox = p.getX() - (origin.getX() + 0.5), oz = p.getZ() - (origin.getZ() + 0.5);
        double lat = dir.getAxis() == Direction.Axis.X ? oz : ox;       // lệch ngang so với trục cầu
        double side = (dir.getAxis() == Direction.Axis.X ? rz : rx);
        double off = lat * Math.signum(side);                    // >0: đang lệch về bên phải
        mc.options.leftKey.setPressed(off > 0.3);
        mc.options.rightKey.setPressed(off < -0.3);
        mc.options.backKey.setPressed(back);

        if (pending != null) {
            if (!free(w, pending)) { placed++; pending = null; fails = 0; cd = 1; }
            else if (--waitVerify <= 0) {
                pending = null;
                if (++fails >= 6) { end(mc, "§eServer không cho đặt block (đã thử " + fails + " lần) – dừng."); return; }
                cd = 3;
            }
            return;
        }
        if (cd > 0) { cd--; return; }
        if (needPlace && canPlace) {
            BlockHitResult hit = new BlockHitResult(pt, dir, sup, false);
            Util.place(mc, hit);
            pending = next;
            waitVerify = 6 + 2;
            idle = 0;
        } else if (!needPlace) idle = 0;
        else if (++idle > 200) { end(mc, "§eKhông ra được tới mép để đặt – dừng."); }
        status = "BẮC CẦU · đã đặt " + placed;
        if (!auto && tick % 20 == 0) Util.status(mc, status);
    }

    private Bridge() {}
}
