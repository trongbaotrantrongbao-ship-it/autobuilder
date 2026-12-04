package vn.shopbuyer;

import net.minecraft.block.Blocks;
import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityPose;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.HandSwingC2SPacket;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/**
 * Chép logic module Phase của Night: ném ender pearl vào đúng điểm để chui vào block.
 * Logic: KingMC (bedrock = kiểu Grim, Crawl = bò rồi ném) / Grim (8 sector) / NCP (dùng thêm FireCharge/FlintAndSteel/Cobweb).
 * Lưu ý: chỉ tìm pearl trong hotbar, đổi ô kiểu thường (không "silent"/alt-swap).
 */
public final class Phase {
    private static int attempt;

    private static void say(MinecraftClient mc, String m) { ShopRun.say(mc, "§d[Phase]§r " + m); }

    // ---- tương thích phiên bản
    private static int selected(ClientPlayerEntity p) { return p.getInventory().getSelectedSlot(); }
    private static void select(ClientPlayerEntity p, int i) { p.getInventory().setSelectedSlot(i); }
    private static boolean cooling(ClientPlayerEntity p) { return p.getItemCooldownManager().isCoolingDown(new net.minecraft.item.ItemStack(Items.ENDER_PEARL)); }

    private static boolean isIn(Entity e, net.minecraft.block.Block b) {
        if (e.getBlockStateAtPos().isOf(b)) return true;
        var bb = e.getBoundingBox();
        for (BlockPos pos : BlockPos.iterate(BlockPos.ofFloored(bb.minX, bb.minY, bb.minZ), BlockPos.ofFloored(bb.maxX, bb.maxY, bb.maxZ)))
            if (e.getWorld().getBlockState(pos).isOf(b)) return true;
        return false;
    }

    private static boolean crawling(ClientPlayerEntity p) {
        return p.getPose() == EntityPose.SWIMMING || p.isCrawling() || (p.getEyeY() - p.getY()) <= 1.0;
    }

    private static int findHotbar(ClientPlayerEntity p, Item item) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getStack(i).isOf(item)) return i;
        return -1;
    }

    /** Chạy 1 lần Phase (như bật module Night rồi nó tự tắt). */
    public static void run(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null || mc.getNetworkHandler() == null) return;

        // gỡ scaffolding đang đứng trong
        for (BlockPos sp : new BlockPos[]{p.getBlockPos(), p.getBlockPos().down()}) {
            if (!mc.world.getBlockState(sp).isOf(Blocks.SCAFFOLDING)) continue;
            mc.interactionManager.attackBlock(sp, Direction.UP);
            mc.getNetworkHandler().sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
        }

        boolean isKingMC = "KingMC".equalsIgnoreCase(ShopConfig.phaseLogic);
        boolean swimPose = crawling(p);
        if (!ShopConfig.phaseCrawl && swimPose && !isKingMC) return;
        boolean isCrawling = ShopConfig.phaseCrawl && swimPose;
        boolean inCobweb = isIn(p, Blocks.COBWEB);
        boolean inLadder = isIn(p, Blocks.LADDER);
        if (!(isCrawling || inCobweb || inLadder || mc.world.getBlockState(p.getBlockPos()).isReplaceable())) return;
        if (p.isSneaking()) return;
        if (cooling(p)) return;

        int slot = findHotbar(p, Items.ENDER_PEARL);
        int prevSlot = selected(p);
        boolean didPlaceBypass = false;
        if (slot == -1) { say(mc, "Không có ender pearl trong hotbar."); return; }

        float prevYaw = p.getYaw(), prevPitch = p.getPitch();
        BlockPos down = p.getBlockPos().down();
        float rawYaw = MathHelper.wrapDegrees(phaseYaw(mc));
        float mod90 = (rawYaw % 90.0f + 90.0f) % 90.0f;
        boolean nearCardinal = Math.min(mod90, 90.0f - mod90) < 22.5f;
        boolean onBedrock = onBedrock(mc);
        boolean isGrim = "Grim".equalsIgnoreCase(ShopConfig.phaseLogic);
        Vec3d target;
        if (isKingMC && !onBedrock) target = isCrawling ? kingCrawl(mc, rawYaw) : kingStanding(mc, rawYaw);
        else if (isGrim) target = grimSector(mc);
        else target = nearCardinal ? boundary(mc, rawYaw) : cornerTarget(mc);

        if (ShopConfig.phaseAntiVoid && voidHazard(mc, target, rawYaw)) { say(mc, "Hủy Phase để khỏi rơi xuống void."); return; }

        float yaw = calcYaw(mc, target), pitch = solvePitch(mc, target);
        if (ShopConfig.phaseDebug) {
            attempt++;
            say(mc, String.format("#%d [%s%s] pos=(%.4f, %.4f, %.4f) yaw=%.2f pitch=%.2f target=(%.4f, %.4f, %.4f) sector=%s", attempt, ShopConfig.phaseLogic,
                    isKingMC && onBedrock ? "/Bedrock" : (isKingMC && isCrawling ? "/Crawl" : (isKingMC ? "/Standing" : "")),
                    p.getX(), p.getY(), p.getZ(), yaw, pitch, target.x, target.y, target.z, nearCardinal ? "straight" : "corner"));
        }

        // NCP: đặt vật phẩm bypass (lửa/mạng nhện) dưới chân trước khi ném
        if ("NCP".equalsIgnoreCase(ShopConfig.phaseLogic) && (mc.world.getBlockState(p.getBlockPos()).isAir() || inCobweb || inLadder)
                && !mc.world.getBlockState(down).isReplaceable()) {
            Item item = switch (ShopConfig.phaseNcpItem) { case "FlintAndSteel" -> Items.FLINT_AND_STEEL; case "Cobweb" -> Items.COBWEB; default -> Items.FIRE_CHARGE; };
            int bs = findHotbar(p, item);
            if (bs != -1) {
                p.setYaw(yaw); p.setPitch(90.0f);
                select(p, bs);
                mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, new BlockHitResult(Vec3d.ofCenter(down).add(0.0, 1.0, 0.0), Direction.UP, down, false));
                mc.getNetworkHandler().sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
                select(p, prevSlot);
                didPlaceBypass = true;
            }
        }

        // ném pearl theo góc đã tính (gói xoay + gói dùng vật phẩm do interactItem gửi)
        p.setYaw(yaw); p.setPitch(pitch);
        select(p, slot);
        mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        mc.getNetworkHandler().sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
        select(p, prevSlot);
        p.setYaw(prevYaw); p.setPitch(prevPitch);

        if (didPlaceBypass && ShopConfig.phaseAutoRemove) {
            mc.interactionManager.attackBlock(p.getBlockPos(), Direction.UP);
            mc.getNetworkHandler().sendPacket(new HandSwingC2SPacket(Hand.MAIN_HAND));
        }
    }

    // ------------------------------------------------------------------ chọn hướng / điểm ném

    private static float phaseYaw(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        float realYaw = p.getYaw();
        int inputX = (mc.options.rightKey.isPressed() ? 1 : 0) - (mc.options.leftKey.isPressed() ? 1 : 0);
        int inputZ = (mc.options.forwardKey.isPressed() ? 1 : 0) - (mc.options.backKey.isPressed() ? 1 : 0);
        if (inputX != 0 || inputZ != 0) {
            float moveAngle = (float) Math.toDegrees(Math.atan2(inputX, inputZ));
            return MathHelper.wrapDegrees(realYaw + moveAngle);
        }
        return realYaw;
    }

    private static boolean onBedrock(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        double minY = p.getBoundingBox().minY;
        BlockPos below = BlockPos.ofFloored(p.getX(), minY - 0.1, p.getZ());
        if (mc.world.getBlockState(below).isOf(Blocks.BEDROCK)) return true;
        if (mc.world.getBlockState(p.getBlockPos().down()).isOf(Blocks.BEDROCK)) return true;
        return mc.world.getBlockState(p.getBlockPos()).isOf(Blocks.BEDROCK);
    }

    private static Vec3d kingStanding(MinecraftClient mc, float rawYaw) {
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        double yawRad = Math.toRadians(rawYaw);
        Vec3d look = new Vec3d(-Math.sin(yawRad), 0.0, Math.cos(yawRad)).normalize();
        float mod90 = (rawYaw % 90.0f + 90.0f) % 90.0f;
        boolean nearCardinal = Math.min(mod90, 90.0f - mod90) < 22.5f;
        if (nearCardinal) {
            boolean zAxis = Math.abs(look.z) > Math.abs(look.x);
            if (zAxis) {
                double bz = look.z > 0.0 ? Math.floor(pz) + 1.0 : Math.floor(pz);
                return new Vec3d(px, py, look.z > 0.0 ? bz - 0.165 : bz + 0.165);
            }
            double bx = look.x > 0.0 ? Math.floor(px) + 1.0 : Math.floor(px);
            return new Vec3d(look.x > 0.0 ? bx - 0.165 : bx + 0.165, py, pz);
        }
        double bx = look.x > 0.0 ? Math.floor(px) + 1.0 : Math.floor(px);
        double bz = look.z > 0.0 ? Math.floor(pz) + 1.0 : Math.floor(pz);
        return new Vec3d(look.x > 0.0 ? bx - 0.165 : bx + 0.165, py, look.z > 0.0 ? bz - 0.165 : bz + 0.165);
    }

    private static Vec3d eyePos(MinecraftClient mc) {
        return new Vec3d(mc.player.getX(), mc.player.getEyeY() - 0.1, mc.player.getZ());
    }

    private static BlockHitResult clip(MinecraftClient mc, Vec3d from, Vec3d to) {
        return mc.world.raycast(new RaycastContext(from, to, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
    }

    private static Vec3d kingCrawl(MinecraftClient mc, float rawYaw) {
        Vec3d eye = eyePos(mc);
        float cameraYaw = mc.player.getYaw();
        double camRad = Math.toRadians(cameraYaw);
        Vec3d camLook = new Vec3d(-Math.sin(camRad), 0.0, Math.cos(camRad)).normalize();
        BlockHitResult hit = clip(mc, eye, eye.add(camLook.multiply(4.0)));
        Vec3d lookDir;
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            rawYaw = cameraYaw;
            lookDir = camLook;
        } else {
            double yawRad = Math.toRadians(rawYaw);
            lookDir = new Vec3d(-Math.sin(yawRad), 0.0, Math.cos(yawRad)).normalize();
            hit = clip(mc, eye, eye.add(lookDir.multiply(4.0)));
        }
        BlockPos targetBlock;
        Direction hitSide;
        Vec3d hitPos = null;
        if (hit != null && hit.getType() == HitResult.Type.BLOCK) {
            targetBlock = hit.getBlockPos();
            hitSide = hit.getSide();
            hitPos = hit.getPos();
        } else {
            Direction facing = Direction.fromHorizontalDegrees(rawYaw);
            targetBlock = mc.player.getBlockPos().offset(facing, 1);
            hitSide = facing.getOpposite();
        }
        double targetY = targetBlock.getY() + 0.52;
        float mod90 = (rawYaw % 90.0f + 90.0f) % 90.0f;
        boolean nearCardinal = Math.min(mod90, 90.0f - mod90) < 22.5f;
        if (nearCardinal && hitSide != null && hitSide.getAxis().isHorizontal()) {
            double tx, tz;
            if (hitSide.getAxis() == Direction.Axis.Z) {
                tz = hitSide == Direction.NORTH ? targetBlock.getZ() : targetBlock.getZ() + 1.0;
                tx = hitPos != null && Math.abs(hitPos.x - Math.round(hitPos.x)) < 0.25 ? Math.round(hitPos.x) : targetBlock.getX() + 0.5;
            } else {
                tx = hitSide == Direction.WEST ? targetBlock.getX() : targetBlock.getX() + 1.0;
                tz = hitPos != null && Math.abs(hitPos.z - Math.round(hitPos.z)) < 0.25 ? Math.round(hitPos.z) : targetBlock.getZ() + 0.5;
            }
            return new Vec3d(tx, targetY, tz);
        }
        double seamX, seamZ;
        if (hitPos != null) { seamX = Math.round(hitPos.x); seamZ = Math.round(hitPos.z); }
        else { seamX = Math.round(mc.player.getX() + lookDir.x); seamZ = Math.round(mc.player.getZ() + lookDir.z); }
        return new Vec3d(seamX, targetY, seamZ);
    }

    private static double baseY(MinecraftClient mc) {
        return ShopConfig.phaseCrawl && crawling(mc.player) ? mc.player.getBlockPos().down().getY() : mc.player.getY() - 0.5;
    }

    private static Vec3d cornerTarget(MinecraftClient mc) {
        double px = mc.player.getX(), pz = mc.player.getZ();
        double y = baseY(mc);
        double nx = Math.round(px), nz = Math.round(pz);
        double dx = nx - px, dz = nz - pz;
        if (Math.abs(dx) <= 0.5 && Math.abs(dz) <= 0.5)
            return new Vec3d(px + MathHelper.clamp(dx, -0.5, 0.5), y, pz + MathHelper.clamp(dz, -0.5, 0.5));
        double A = 0.241660973353061, B = 0.7853981633974483;
        double x = px + MathHelper.clamp(toClosest(px, Math.floor(px) + A, Math.floor(px) + B) - px, -0.2, 0.2);
        double z = pz + MathHelper.clamp(toClosest(pz, Math.floor(pz) + A, Math.floor(pz) + B) - pz, -0.2, 0.2);
        return new Vec3d(x, y, z);
    }

    private static double toClosest(double num, double min, double max) { return num - min > max - num ? max : min; }

    private static Vec3d grimSector(MinecraftClient mc) {
        double px = mc.player.getX(), pz = mc.player.getZ();
        double y = baseY(mc);
        double fx = Math.floor(px), fz = Math.floor(pz);
        double cz = fz + 0.5, cx = fx + 0.5;
        double angle = Math.toDegrees(Math.atan2(pz - cz, px - cx));
        if (angle < 0.0) angle += 360.0;
        int sector = (int) Math.floor((angle + 22.5) / 45.0) & 7;
        double x1 = fx + 1.0, z1 = fz + 1.0;
        return switch (sector) {
            case 0 -> new Vec3d(x1, y, cz);
            case 1 -> new Vec3d(x1, y, z1);
            case 2 -> new Vec3d(cx, y, z1);
            case 3 -> new Vec3d(fx, y, z1);
            case 4 -> new Vec3d(fx, y, cz);
            case 5 -> new Vec3d(fx, y, fz);
            case 6 -> new Vec3d(cx, y, fz);
            default -> new Vec3d(x1, y, fz);
        };
    }

    private static Vec3d boundary(MinecraftClient mc, float yawDeg) {
        double px = mc.player.getX(), pz = mc.player.getZ();
        double y = baseY(mc);
        double rad = Math.toRadians(yawDeg);
        Vec3d look = new Vec3d(-Math.sin(rad), 0.0, Math.cos(rad)).normalize();
        if (Math.abs(look.z) > Math.abs(look.x)) return new Vec3d(px, y, look.z > 0.0 ? Math.floor(pz) + 1.0 : Math.floor(pz));
        return new Vec3d(look.x > 0.0 ? Math.floor(px) + 1.0 : Math.floor(px), y, pz);
    }

    // ------------------------------------------------------------------ tính góc ném

    private static float calcYaw(MinecraftClient mc, Vec3d target) {
        Vec3d diff = target.subtract(eyePos(mc));
        return (float) Math.toDegrees(Math.atan2(-diff.x, diff.z));
    }

    private static float solvePitch(MinecraftClient mc, Vec3d target) {
        Vec3d eye = eyePos(mc);
        double d = Math.hypot(target.x - eye.x, target.z - eye.z);
        double dy = target.y - eye.y;
        if (d < 1.0E-4) return dy < 0.0 ? 85.0f : -85.0f;
        double lo = -85.0, hi = 89.9;
        for (int i = 0; i < 30; i++) {
            double mid = (lo + hi) * 0.5;
            if (simulate(mid, d) < dy) hi = mid; else lo = mid;
        }
        return (float) ((lo + hi) * 0.5);
    }

    private static double simulate(double pitchDeg, double dist) {
        double p = Math.toRadians(pitchDeg);
        double vh = 1.5 * Math.cos(p), vy = -1.5 * Math.sin(p);
        double x = 0.0, y = 0.0;
        for (int i = 0; i < 100; i++) {
            double px = x, py = y;
            x += vh; y += vy;
            if (x >= dist) {
                double f = (dist - px) / (x - px);
                return py + (y - py) * f;
            }
            vh *= 0.99;
            vy = vy * 0.99 - 0.03;
        }
        return y;
    }

    // ------------------------------------------------------------------ chống rơi void

    private static boolean floorVoid(MinecraftClient mc, double x, double y, double z) {
        int minY = mc.world.getBottomY();
        int startY = (int) Math.floor(y);
        if (startY < minY) return true;
        for (int cy = startY; cy >= minY; cy--) {
            BlockPos pos = BlockPos.ofFloored(x, cy, z);
            BlockState s = mc.world.getBlockState(pos);
            if (s.isAir() || s.getCollisionShape(mc.world, pos).isEmpty()) continue;
            return false;
        }
        return true;
    }

    private static boolean voidHazard(MinecraftClient mc, Vec3d target, float rawYaw) {
        double px = mc.player.getX(), py = mc.player.getY(), pz = mc.player.getZ();
        if (py < mc.world.getBottomY()) return true;
        double rad = Math.toRadians(rawYaw);
        Vec3d look = new Vec3d(-Math.sin(rad), 0.0, Math.cos(rad)).normalize();
        BlockPos tp = BlockPos.ofFloored(target.x, target.y, target.z);
        BlockPos dp = BlockPos.ofFloored(px + look.x * 0.5, py, pz + look.z * 0.5);
        boolean targetFloor = !floorVoid(mc, tp.getX() + 0.5, target.y, tp.getZ() + 0.5);
        boolean destFloor = !floorVoid(mc, dp.getX() + 0.5, py, dp.getZ() + 0.5);
        return !targetFloor && !destFloor;
    }

    private Phase() {}
}
