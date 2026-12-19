package vn.autobuilder;

import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.block.*;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemPlacementContext;
import net.minecraft.item.ItemStack;
import net.minecraft.state.property.Property;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import fi.dy.masa.litematica.world.SchematicWorldHandler;

import java.util.List;
import java.util.Set;

/**
 * Lập kế hoạch đặt/bấm block "như người chơi thật":
 *  - chỉ bấm vào điểm nhìn thấy thẳng từ mắt (tia không bị block nào chắn -> không xuyên tường),
 *  - khoảng cách mắt -> điểm bấm <= Config.reach (tối đa 4 block),
 *  - hướng nhìn = đúng hướng từ mắt tới điểm bấm; state sinh ra được mô phỏng bằng chính code vanilla.
 * Nếu từ chỗ đang đứng không được, tìm chỗ đứng khác (đi bộ tới được).
 */
public final class Planner {

    public record Plan(Vec3d eye, BlockPos clicked, Direction face, Vec3d hit, float yaw, float pitch) {
        public String key() { return clicked.asLong() + ":" + face.ordinal(); }
    }

    /** stand != null: phải đứng CHÌA ra mép block (ngồi, kiểu bắc cầu) đúng tại toạ độ chân này mới đặt được. */
    public record Found(Plan plan, List<BlockPos> path, double cost, Vec3d stand) {
        public Found(Plan plan, List<BlockPos> path, double cost) { this(plan, path, cost, null); }
    }

    public static final double OVERHANG = 0.72;
    public static final double SNEAK_EYE = 1.27;

    /**
     * Không có chỗ đứng bình thường nào đặt được (vd. block đầu tiên giữa trời: đứng giữa block thì mắt nằm "sau" mặt bên của nó):
     * thử đứng chìa ra mép block, ngồi (mắt thấp 1.27) – đúng cách người chơi bắc cầu. Chỗ chìa phải trống và chân vẫn còn tựa lên block.
     */
    private static Found overhangSearch(Nav nav, List<Nav.Node> nodes, Solver s, long deadline) {
        Found best = null;
        double bs = Double.MAX_VALUE;
        int checked = 0;
        for (Nav.Node n : nodes) {
            if (++checked > 200 || ((checked & 3) == 0 && System.nanoTime() > deadline)) break;
            for (Direction d : Direction.Type.HORIZONTAL) {
                BlockPos nb = n.pos.offset(d);
                if (!nav.passable(nb) || !nav.passable(nb.up())) continue;
                if (nav.solidFloor(nb.down())) continue;                 // có đất ở đó thì đi bình thường được, không cần chìa
                Vec3d feet = new Vec3d(n.pos.getX() + 0.5 + d.getOffsetX() * OVERHANG, n.pos.getY(), n.pos.getZ() + 0.5 + d.getOffsetZ() * OVERHANG);
                Vec3d eye = feet.add(0, SNEAK_EYE, 0);
                Plan pl = s.solve(eye, feet);
                if (pl == null) continue;
                if (n.cost < bs) { bs = n.cost; best = new Found(pl, n.path(), n.cost, feet); }
            }
        }
        return best;
    }

    /** Các toạ độ chân "chìa mép" quanh ô đứng: chỉ hướng nào bên cạnh trống sàn (không có đất ở cùng mức). */
    private static List<Vec3d> edgeFeet(Nav nav, BlockPos pos) {
        List<Vec3d> out = null;
        if (!nav.solidFloor(pos.down())) return List.of();
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos nb = pos.offset(d);
            if (!nav.passable(nb) || !nav.passable(nb.up())) continue;
            if (nav.solidFloor(nb.down())) continue;
            if (out == null) out = new java.util.ArrayList<>(4);
            out.add(new Vec3d(pos.getX() + 0.5 + d.getOffsetX() * OVERHANG, pos.getY(), pos.getZ() + 0.5 + d.getOffsetZ() * OVERHANG));
        }
        return out == null ? List.of() : out;
    }

    // ---- sàn đường thẳng (Builder cập nhật): đứng ở ô thứ 5 tính từ mép trái/phải (hoặc giữa nếu hẹp hơn 9)
    public static boolean roadActive;
    public static boolean roadAlongX;
    public static int[] roadLats = new int[0];

    static double roadPenalty(BlockPos p) {
        if (!roadActive || roadLats.length == 0) return 0;
        int lat = roadAlongX ? p.getZ() : p.getX(), best = 99;
        for (int l : roadLats) best = Math.min(best, Math.abs(lat - l));
        return best * 0.6;
    }

    public interface Solver { Plan solve(Vec3d eye, Vec3d feet); }

    private static final double[] G = {0.2, 0.5, 0.8};

    /** Hướng nhìn "ảo" thử khi hướng nhìn thật không cho ra đúng state: 4 hướng ngang + nhìn lên/xuống (kèm 4 yaw). */
    private static final float[][] SPOOF = {
            {0, 0}, {90, 0}, {180, 0}, {270, 0},
            {0, -90}, {0, 90}, {90, -90}, {180, -90}, {270, -90}, {90, 90}, {180, 90}, {270, 90}};

    /** Kế hoạch này dùng hướng nhìn khác hướng thật tới điểm bấm (đặt kiểu EasyRedstone)? */
    public static boolean isSpoofed(Plan pl) {
        float[] r = rot(pl.eye(), pl.hit());
        return Math.abs(MathHelper.wrapDegrees(pl.yaw() - r[0])) > 2.0f || Math.abs(pl.pitch() - r[1]) > 2.0f;
    }

    public static Vec3d eyeAt(BlockPos feet) { return new Vec3d(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5); }
    public static Vec3d feetAt(BlockPos feet) { return new Vec3d(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5); }

    // ------------------------------------------------------------------ tìm chỗ đứng

    public static Found find(MinecraftClient mc, WorldSchematic sw, Vec3d focus, Solver s) {
        return find(mc, sw, focus, s, null);
    }

    /** Góc tiếp cận do người dùng chọn: 0 tự động, 1 cao, 2 thấp, 3 phải, 4 trái, 5 chéo, 6 ngẫu nhiên (rand = góc 0..2π). */
    public record Approach(int mode, float refYaw, double rand) {
        public static final String[] NAMES = {"Tự động", "Cao", "Thấp", "Phải", "Trái", "Chéo", "Ngẫu nhiên"};

        /** 0 = đúng ý muốn, lớn = lệch ý muốn (so sánh vị trí mắt với tâm block cần đặt). */
        public double penalty(Vec3d eye, Vec3d t) {
            double dx = eye.x - t.x, dy = eye.y - t.y, dz = eye.z - t.z;
            double h = Math.sqrt(dx * dx + dz * dz);
            double yaw = Math.toRadians(refYaw);
            double rx = -Math.cos(yaw), rz = -Math.sin(yaw);     // hướng "phải" khi nhìn theo refYaw
            double fx = -Math.sin(yaw), fz = Math.cos(yaw);      // hướng "trước"
            double hh = Math.max(h, 0.3);
            return switch (mode) {
                case 1 -> -dy / 2.0;                                              // đứng càng cao càng tốt
                case 2 -> dy / 2.0;                                               // đứng càng thấp càng tốt
                case 3 -> -(dx * rx + dz * rz) / hh;                              // đứng bên phải
                case 4 -> (dx * rx + dz * rz) / hh;                               // đứng bên trái
                case 5 -> h < 0.3 ? 1.0 : Math.abs(Math.abs(dx * rx + dz * rz) - Math.abs(dx * fx + dz * fz)) / h; // chéo 45°
                case 6 -> 1.0 - (dx * Math.cos(rand) + dz * Math.sin(rand)) / hh; // hướng ngẫu nhiên
                default -> 0;
            };
        }
    }

    private static final double APPROACH_W = 4.0;

    /** Hộp XZ của tầng đang xây {minX, maxX, minZ, maxZ} (Builder cập nhật); null = không giới hạn. */
    public static int[] workBox;

    /** Các block của tầng đang xây còn cần đặt (gần mục tiêu) – dùng chọn chỗ đứng đặt được NHIỀU block nhất. Builder cập nhật. */
    public static List<Vec3d> pending = List.of();

    private static int reachableCount(Vec3d eye) {
        int n = 0;
        double r2 = (Config.reach - 0.15) * (Config.reach - 0.15);
        for (Vec3d v : pending) if (v.squaredDistanceTo(eye) <= r2) n++;
        return Math.min(n, 60);
    }

    /** Khoảng cách ngang tới tâm vùng xây (đứng gần giữa tiện đặt hơn, đỡ phải đi vòng rìa). */
    public static double centerDist(BlockPos p) {
        int[] w = workBox;
        if (w == null) return 0;
        double cx = (w[0] + w[1]) / 2.0, cz = (w[2] + w[3]) / 2.0;
        return Math.min(40, Math.hypot(p.getX() - cx, p.getZ() - cz));
    }

    public static boolean outsideWork(BlockPos p) {
        int[] w = workBox;
        return w != null && (p.getX() < w[0] - 1 || p.getX() > w[1] + 1 || p.getZ() < w[2] - 1 || p.getZ() > w[3] + 1);
    }

    /** Các ô giàn giáo hiện có (Builder cập nhật) – block cần bám không được dựa vào giàn giáo vì sẽ rơi khi phá giàn. */
    public static Set<BlockPos> scaffoldCells = Set.of();

    /** Các ô từng bị đặt sai nhiều lần: chỉ dùng hướng nhìn THẬT (không dùng hướng nhìn ảo). Builder cập nhật. */
    public static Set<BlockPos> realOnly = Set.of();

    /** Tìm chỗ đứng. Nếu ap != null và mode != 0: chọn chỗ đứng hợp góc muốn (cân bằng với quãng đường đi). */
    public static Found find(MinecraftClient mc, WorldSchematic sw, Vec3d focus, Solver s, Approach ap) {
        ClientPlayerEntity p = mc.player;
        boolean pick = ap != null && ap.mode() != 0;
        Plan cur = s.solve(p.getEyePos(), Util.pos(p));
        Found best = null, curFound = null;
        double bestScore = Double.MAX_VALUE, insideBase = Double.MAX_VALUE;
        if (cur != null) {
            if (!pick) {
                return new Found(cur, List.of(), 0);               // đặt được ngay từ chỗ đang đứng thì đặt luôn, không đi tìm chỗ "tốt hơn"
            } else {
                double pen = ap.penalty(p.getEyePos(), focus);
                if (pen <= 0.15) return new Found(cur, List.of(), 0);
                best = new Found(cur, List.of(), 0);
                bestScore = pen * APPROACH_W;
            }
        }

        Nav nav = new Nav(mc, sw);
        if (cur == null) {                      // ô cần đặt nằm cạnh mép chỗ đang đứng: chìa mép ngồi đặt luôn, khỏi đi tìm chỗ khác
            for (Vec3d ft : edgeFeet(nav, p.getBlockPos())) {
                Plan q = s.solve(ft.add(0, SNEAK_EYE, 0), ft);
                if (q != null) return new Found(q, List.of(), 0, ft);
            }
        }
        long deadline = System.nanoTime() + 40_000_000L;      // tối đa ~25ms mỗi lần tìm chỗ đứng: không bao giờ làm đứng hình game
        // pha 1: quanh người chơi; pha 2 (khi mục tiêu ở xa): tìm đường đi bộ tới tận chỗ có block cần đặt
        int[][] phases = {{8, 1500, 400}, {40, 6000, 500}};
        List<Nav.Node> firstNodes = null;
        for (int[] ph : phases) {
            if (best != null || System.nanoTime() > deadline) break;
            List<Nav.Node> nodes = nav.reachable(p.getBlockPos(), ph[0], ph[1], deadline);
            if (firstNodes == null) firstNodes = nodes;
            int checked = 0, feasible = 0;
            Found inside = null; double insideScore = insideBase;
            for (Nav.Node n : nodes) {
                if (n.pos.equals(p.getBlockPos())) continue;
                if ((checked & 7) == 7 && System.nanoTime() > deadline) break;
                Vec3d eye = eyeAt(n.pos);
                if (eye.distanceTo(focus) > Config.reach + 1.2) continue;
                if (++checked > ph[2]) break;
                Plan pl = s.solve(eye, feetAt(n.pos));
                Vec3d stand = null;
                double extra = roadPenalty(n.pos);
                if (pl == null && n.cost <= 10) {                 // không đặt được từ giữa ô: thử chìa mép ngồi (bắc cầu)
                    for (Vec3d ft : edgeFeet(nav, n.pos)) {
                        Plan q = s.solve(ft.add(0, SNEAK_EYE, 0), ft);
                        if (q != null) { pl = q; stand = ft; extra += 0.5; break; }
                    }
                }
                if (pl == null) continue;
                double sc = extra + n.cost * 0.7 + (pick ? ap.penalty(eye, focus) * APPROACH_W : 0) + (outsideWork(n.pos) ? 6.0 : 0) + centerDist(n.pos) * 0.35 - (n.pos.getY() > p.getBlockPos().getY() ? 0.5 : 0) - reachableCount(eye) * 0.4;
                if (!pick) {      // chọn trong vài chỗ đứng khả thi đầu tiên, ưu tiên chỗ nằm TRONG vùng xây (đi vào giữa, không đứng rìa)
                    if (sc < insideScore) { insideScore = sc; inside = new Found(pl, n.path(), n.cost, stand); }
                    if (++feasible >= 60) break;
                    continue;
                }
                if (sc < bestScore) { bestScore = sc; best = new Found(pl, n.path(), n.cost, stand); }
                if (++feasible >= 80) break;
            }
            if (!pick && inside != null) return inside;
        }
        if (best == null && curFound == null && firstNodes != null) {
            Found oh = overhangSearch(nav, firstNodes, s, System.nanoTime() + 40_000_000L);
            if (oh != null) return oh;
        }
        return best != null ? best : curFound;
    }

    // ------------------------------------------------------------------ đặt block

    /** Các block do mod đã đặt: ưu tiên dựa vào chúng làm điểm tựa (thay vì block đất có sẵn). Builder cập nhật. */
    public static Set<BlockPos> placedSupport = Set.of();
    /** Block mod vừa đặt nhưng server chưa xác nhận: không được dùng làm điểm tựa. */
    public static Set<BlockPos> unconfirmed = Set.of();

    public static Plan solvePlace(MinecraftClient mc, Vec3d eye, Vec3d feet, BlockPos target, BlockState want,
                                  Item item, Set<BlockPos> extra, Set<String> banned) {
        return solvePlace(mc, eye, feet, target, want, item, extra, banned, null);
    }

    /** forced != null: chỉ thử đúng hướng nhìn {yaw, pitch} này (hướng server đang thấy / hướng ảo đã gắn vào gói di chuyển). */
    /** true: dừng ngay khi có 1 mặt tựa cho ra đúng state (không so điểm hết 6 mặt). Printer bật để nhẹ CPU. */
    public static boolean quick;

    public static Plan solvePlace(MinecraftClient mc, Vec3d eye, Vec3d feet, BlockPos target, BlockState want,
                                  Item item, Set<BlockPos> extra, Set<String> banned, float[] forced) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        if (hitsPlayer(w, target, want, feet)) return null;

        WorldSchematic sws = SchematicWorldHandler.getSchematicWorld();
        Block wantBlock = want.getBlock();
        Block simBlock = item instanceof BlockItem bi ? bi.getBlock() : wantBlock;
        ItemStack stack = new ItemStack(item);

        Plan best = null;
        double bestScore = Double.MAX_VALUE;
        float oldYaw = p.getYaw(), oldPitch = p.getPitch();
        try {
            for (Direction d : Direction.values()) {
                BlockPos x = target.offset(d);
                boolean hyp = extra.contains(x);
                BlockState xs = w.getBlockState(x);
                if (!hyp && unconfirmed.contains(x)) continue;      // block vừa đặt mà server chưa xác nhận: chưa phải điểm tựa thật (có thể là block ma)
                if (!hyp && (xs.isReplaceable() || xs.getCollisionShape(w, x).isEmpty())) continue;   // block có GUI vẫn dùng làm điểm tựa được (ngồi khi bấm)
                Direction face = d.getOpposite();
                if (banned.contains(key(x, face))) continue;

                for (double a : G) for (double b : G) {
                    Vec3d pt = facePoint(x, face, a, b);
                    double d0 = eye.distanceTo(pt);
                    if (d0 > Config.reach || !outer(eye, pt, face)) continue;

                    Vec3d hit;
                    BlockHitResult r = ray(w, p, eye, pt);
                    if (hyp) {
                        if (r != null && r.getPos().distanceTo(eye) < d0 - 0.03) continue; // có gì chắn trước điểm bấm
                        hit = pt;
                    } else {
                        if (r == null || !r.getBlockPos().equals(x) || r.getSide() != face) continue; // phải thấy thẳng mặt này
                        hit = r.getPos();
                    }
                    double dh = eye.distanceTo(hit);
                    if (dh > Config.reach) continue;

                    float[] real = rot(eye, hit);

                    // thử hướng nhìn thật trước; không ra đúng state thì thử các hướng "ảo" (kiểu EasyRedstone):
                    // piston/observer/dispenser... xoay đúng chiều dù đứng ở đâu (vẫn phải thấy thẳng điểm bấm, trong 4 block)
                    float[] usedRot = null;
                    double bonus = 0;
                    float[] softRot = null;       // phương án "lệch thuộc tính phụ thuộc hàng xóm" – chỉ dùng nếu không có phương án khớp 100%
                    double softBonus = 0;
                    int nrot = forced != null ? 1 : Config.freeRotation && !realOnly.contains(target) ? 1 + SPOOF.length : 1;
                    for (int ri = 0; ri < nrot; ri++) {
                        float[] rr = forced != null ? forced : ri == 0 ? real : SPOOF[ri - 1];
                        p.setYaw(rr[0]);
                        p.setPitch(rr[1]);
                        ItemPlacementContext ctx = new ItemPlacementContext(p, Hand.MAIN_HAND, stack,
                                new BlockHitResult(hit, face, x, false));
                        if (!ctx.canPlace()) break;

                        BlockState got = simBlock.getPlacementState(ctx);
                        if ((got == null || got.getBlock() != wantBlock) && simBlock != wantBlock)
                            got = wantBlock.getPlacementState(ctx);

                        double add = ri == 0 || forced != null ? 0 : 0.3;
                        boolean soft = false;
                        if (hyp) {
                            if (got == null || got.getBlock() != wantBlock) continue;
                            // block cần bám (đuốc, nút...) không được dựa vào giàn giáo: phá giàn là rơi
                            if (sws != null && !got.canPlaceAt(sws, target)) continue;
                            // giàn giáo chỉ có ý nghĩa nếu đặt lên nó RA ĐÚNG state (hopper/observer... đúng hướng)
                            List<Property<?>> hd = StateDiff.diffProps(got, want);
                            if (!hd.isEmpty()) {
                                if (!StateDiff.softOnly(hd, wantBlock)) continue;
                                soft = true;
                            }
                        } else {
                            if (got == null || got.getBlock() != wantBlock) continue;
                            if (!got.canPlaceAt(w, target)) continue;
                            if (sws != null && scaffoldCells.contains(x) && !got.canPlaceAt(sws, target)) continue;
                            List<Property<?>> diff = StateDiff.diffProps(got, want);
                            if (!diff.isEmpty()) {
                                if (!StateDiff.softOnly(diff, wantBlock)) continue;
                                soft = true;
                            }
                        }
                        if (soft) {
                            if (softRot == null) { softRot = rr; softBonus = add + 0.5; }
                            continue;                 // thử tiếp các hướng nhìn khác để tìm phương án khớp 100%
                        }
                        usedRot = rr;
                        bonus = add;
                        break;
                    }
                    if (usedRot == null && softRot != null) { usedRot = softRot; bonus = softBonus; }
                    if (usedRot == null) continue;

                    double score = dh + bonus;
                    if (!hyp) {   // dựa vào block vừa đặt / block của công trình, hạn chế bấm xuống đất có sẵn
                        if (placedSupport.contains(x)) score -= 0.3;
                        if (isInteractive(xs)) score += 0.4;      // ưu tiên block thường, nhưng hopper hướng vào rương thì phải bấm vào rương
                        // tự nhiên như người chơi: tựa lên mặt TRÊN của block bên dưới trước, rồi tới mặt bên; bấm vào trần (mặt dưới) là cuối cùng
                        if (face == Direction.UP) score -= 0.6;
                        else if (face == Direction.DOWN) score += 1.2;
                    }
                    if (score < bestScore) {
                        bestScore = score;
                        best = new Plan(eye, x, face, hit, usedRot[0], usedRot[1]);
                    }
                }
                if (quick && best != null) break;       // thứ tự DOWN, UP, ...: mặt trên của block bên dưới được thử trước
            }
        } finally {
            p.setYaw(oldYaw);
            p.setPitch(oldPitch);
        }
        return best;
    }

    /** Đổ nước nguồn vào ô target bằng xô: bấm vào mặt của block đặc kế bên (nhìn thấy thẳng, trong tầm), hướng nhìn THẬT. */
    public static Plan solveWater(MinecraftClient mc, Vec3d eye, Vec3d feet, BlockPos target, Set<String> banned) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        Plan best = null;
        double bestD = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            BlockPos x = target.offset(d);
            BlockState xs = w.getBlockState(x);
            if (xs.isReplaceable() || xs.getCollisionShape(w, x).isEmpty() || xs.getBlock() instanceof FluidFillable) continue;
            Direction face = d.getOpposite();
            if (banned.contains(key(x, face))) continue;
            for (double a : G) for (double b : G) {
                Vec3d pt = facePoint(x, face, a, b);
                if (eye.distanceTo(pt) > Config.reach || !outer(eye, pt, face)) continue;
                BlockHitResult r = ray(w, p, eye, pt);
                if (r == null || !r.getBlockPos().equals(x) || r.getSide() != face) continue;
                double dh = eye.distanceTo(r.getPos());
                if (dh > Config.reach || dh >= bestD) continue;
                float[] rot = rot(eye, r.getPos());
                bestD = dh;
                best = new Plan(eye, x, face, r.getPos(), rot[0], rot[1]);
            }
        }
        return best;
    }

    private static String dirName(Direction d) {
        return switch (d) { case UP -> "trên"; case DOWN -> "dưới"; case NORTH -> "bắc"; case SOUTH -> "nam"; case WEST -> "tây"; case EAST -> "đông"; };
    }

    /** Giải thích vì sao không đặt được block ở target từ vị trí mắt eye: từng hướng kế bên có làm điểm tựa được không. */
    public static String explain(MinecraftClient mc, Vec3d eye, BlockPos target, BlockState want, Item item) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        StringBuilder sb = new StringBuilder();
        float oy = p.getYaw(), op = p.getPitch();
        try {
            for (Direction d : Direction.values()) {
                BlockPos x = target.offset(d);
                BlockState xs = w.getBlockState(x);
                sb.append(sb.length() > 0 ? "; " : "").append(dirName(d)).append(": ");
                if (xs.isReplaceable() || xs.getCollisionShape(w, x).isEmpty()) { sb.append("trống"); continue; }
                Direction face = d.getOpposite();
                boolean inRange = false, vis = false;
                Vec3d hit = null;
                for (double a : G) for (double b : G) {
                    if (vis) break;
                    Vec3d pt = facePoint(x, face, a, b);
                    if (eye.distanceTo(pt) > Config.reach) continue;
                    inRange = true;
                    if (!outer(eye, pt, face)) continue;
                    BlockHitResult r = ray(w, p, eye, pt);
                    if (r != null && r.getBlockPos().equals(x) && r.getSide() == face) { vis = true; hit = r.getPos(); }
                }
                if (!inRange) { sb.append("xa quá 4 block"); continue; }
                if (!vis) { sb.append("không thấy thẳng mặt này"); continue; }
                float[] rr = rot(eye, hit);
                p.setYaw(rr[0]); p.setPitch(rr[1]);
                Block sim = item instanceof BlockItem bi ? bi.getBlock() : want.getBlock();
                ItemPlacementContext ctx = new ItemPlacementContext(p, Hand.MAIN_HAND, new ItemStack(item), new BlockHitResult(hit, face, x, false));
                if (!ctx.canPlace()) { sb.append("không đặt được vào ô này"); continue; }
                BlockState got = sim.getPlacementState(ctx);
                if (got == null) { sb.append("game không cho đặt"); continue; }
                List<Property<?>> df = StateDiff.diffProps(got, want);
                if (df.isEmpty() || StateDiff.softOnly(df, want.getBlock())) sb.append("ĐƯỢC");
                else { sb.append("ra sai ["); for (Property<?> pr : df) sb.append(pr.getName()).append(' '); sb.append("]"); }
            }
        } finally {
            p.setYaw(oy); p.setPitch(op);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ bấm vào 1 block có sẵn (chỉnh, xô nước, đập)

    public static Plan solveClick(MinecraftClient mc, Vec3d eye, Vec3d feet, BlockPos x, Direction needFace, Set<String> banned) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        Plan best = null;
        double bestD = Double.MAX_VALUE;
        Direction[] faces = needFace != null ? new Direction[]{needFace} : Direction.values();
        for (Direction face : faces) {
            for (double a : G) for (double b : G) {
                Vec3d pt = facePoint(x, face, a, b);
                if (eye.distanceTo(pt) > Config.reach || !outer(eye, pt, face)) continue;
                BlockHitResult r = ray(w, p, eye, pt);
                if (r == null || !r.getBlockPos().equals(x)) continue;
                if (needFace != null && r.getSide() != needFace) continue;
                if (banned.contains(key(x, r.getSide()))) continue;
                double dh = eye.distanceTo(r.getPos());
                if (dh > Config.reach || dh >= bestD) continue;
                float[] rot = rot(eye, r.getPos());
                bestD = dh;
                best = new Plan(eye, x, r.getSide(), r.getPos(), rot[0], rot[1]);
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ tiện ích

    /** Kiểm tra điểm bấm vẫn nhìn thấy thẳng từ mắt hiện tại (không xuyên tường, trong tầm). */
    public static boolean stillValid(MinecraftClient mc, Plan pl) {
        Vec3d eye = mc.player.getEyePos();
        if (eye.distanceTo(pl.hit()) > Config.reach) return false;
        BlockHitResult r = ray(mc.world, mc.player, eye, pl.hit());
        return r != null && r.getBlockPos().equals(pl.clicked());
    }

    public static String key(BlockPos x, Direction f) { return x.asLong() + ":" + f.ordinal(); }

    public static float[] rot(Vec3d eye, Vec3d to) {
        Vec3d d = to.subtract(eye);
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        float yaw = (float) (MathHelper.atan2(d.z, d.x) * 57.2957795 - 90.0);
        float pitch = (float) -(MathHelper.atan2(d.y, flat) * 57.2957795);
        return new float[]{yaw, pitch};
    }

    /** Điểm tâm ngắm đang chỉ vào (đúng như vanilla): null nếu không chạm block nào trong tầm với. */
    public static BlockHitResult crosshair(MinecraftClient mc, Vec3d eye, float yaw, float pitch) {
        Vec3d end = eye.add(Vec3d.fromPolar(pitch, yaw).multiply(Config.reach + 0.6));
        BlockHitResult r = mc.world.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, mc.player));
        if (r.getType() != HitResult.Type.BLOCK || r.getPos().distanceTo(eye) > Config.reach) return null;
        return r;
    }

    /**
     * Đặt "đúng tâm": tâm ngắm (hướng cam) đang chỉ vào mặt nào thì bấm đúng điểm đó. Chỉ trả về kế hoạch khi mặt đó
     * kế bên target và đặt ra ĐÚNG state (mô phỏng bằng code vanilla với đúng hướng nhìn cam). Ngược lại null.
     */
    public static Plan solveCrosshair(MinecraftClient mc, Vec3d eye, Vec3d feet, BlockPos target, BlockState want,
                                      Item item, Set<String> banned, float[] cam) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        if (hitsPlayer(w, target, want, feet)) return null;
        BlockHitResult ch = crosshair(mc, eye, cam[0], cam[1]);
        if (ch == null) return null;
        BlockPos x = ch.getBlockPos();
        Direction face = ch.getSide();
        if (!x.offset(face).equals(target)) return null;
        if (unconfirmed.contains(x) || banned.contains(key(x, face))) return null;
        BlockState xs = w.getBlockState(x);
        if (xs.isReplaceable() || xs.getCollisionShape(w, x).isEmpty()) return null;

        Block wantBlock = want.getBlock();
        Block simBlock = item instanceof BlockItem bi ? bi.getBlock() : wantBlock;
        WorldSchematic sws = SchematicWorldHandler.getSchematicWorld();
        float oy = p.getYaw(), op = p.getPitch();
        try {
            p.setYaw(cam[0]);
            p.setPitch(cam[1]);
            ItemPlacementContext ctx = new ItemPlacementContext(p, Hand.MAIN_HAND, new ItemStack(item),
                    new BlockHitResult(ch.getPos(), face, x, false));
            if (!ctx.canPlace()) return null;
            BlockState got = simBlock.getPlacementState(ctx);
            if ((got == null || got.getBlock() != wantBlock) && simBlock != wantBlock) got = wantBlock.getPlacementState(ctx);
            if (got == null || got.getBlock() != wantBlock || !got.canPlaceAt(w, target)) return null;
            if (sws != null && scaffoldCells.contains(x) && !got.canPlaceAt(sws, target)) return null;
            List<Property<?>> diff = StateDiff.diffProps(got, want);
            if (!diff.isEmpty() && !StateDiff.softOnly(diff, wantBlock)) return null;
        } finally {
            p.setYaw(oy);
            p.setPitch(op);
        }
        return new Plan(eye, x, face, ch.getPos(), cam[0], cam[1]);
    }

    private static BlockHitResult ray(ClientWorld w, ClientPlayerEntity p, Vec3d eye, Vec3d pt) {
        Vec3d dir = pt.subtract(eye);
        double len = dir.length();
        if (len < 1e-4) return null;
        Vec3d end = pt.add(dir.multiply(0.1 / len));
        BlockHitResult r = w.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, p));
        return r.getType() == HitResult.Type.BLOCK ? r : null;
    }

    private static boolean outer(Vec3d eye, Vec3d pt, Direction face) {
        Vec3d n = new Vec3d(face.getOffsetX(), face.getOffsetY(), face.getOffsetZ());
        return eye.subtract(pt).dotProduct(n) > 0.01;
    }

    private static Vec3d facePoint(BlockPos x, Direction face, double a, double b) {
        double bx = x.getX(), by = x.getY(), bz = x.getZ();
        return switch (face.getAxis()) {
            case Y -> new Vec3d(bx + a, by + (face == Direction.UP ? 1 : 0), bz + b);
            case X -> new Vec3d(bx + (face == Direction.EAST ? 1 : 0), by + a, bz + b);
            default -> new Vec3d(bx + a, by + b, bz + (face == Direction.SOUTH ? 1 : 0));
        };
    }

    private static boolean hitsPlayer(ClientWorld w, BlockPos target, BlockState want, Vec3d feet) {
        Box pb = new Box(feet.x - 0.55, feet.y - 0.05, feet.z - 0.55, feet.x + 0.55, feet.y + 2.0, feet.z + 0.55);   // chừa biên: server thấy vị trí trễ 1 tick, tránh block đè lên người -> bị đẩy/kéo lại
        for (Box b : want.getCollisionShape(w, target).getBoundingBoxes()) {
            if (b.offset(target).intersects(pb)) return true;
        }
        return false;
    }

    /** Block bấm vào sẽ mở giao diện/đổi trạng thái -> không dùng làm điểm tựa (tránh phải ngồi xổm). */
    public static boolean isInteractive(BlockState s) {
        Block b = s.getBlock();
        return s.hasBlockEntity() || b instanceof CraftingTableBlock || b instanceof AnvilBlock || b instanceof BedBlock
                || b instanceof DoorBlock || b instanceof TrapdoorBlock || b instanceof FenceGateBlock
                || b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof AbstractRedstoneGateBlock
                || b instanceof NoteBlock || b instanceof DaylightDetectorBlock || b instanceof CakeBlock;
    }

    private Planner() {}
}
