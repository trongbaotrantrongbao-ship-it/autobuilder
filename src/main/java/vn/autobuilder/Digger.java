package vn.autobuilder;

import net.minecraft.block.BlockState;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.*;

/**
 * ĐÀO BASE (Auto Base Mining): đào vùng chọn từ TẦNG TRÊN CÙNG xuống tầng dưới cùng bằng cuốc 3x3 kiểu KingSMP.
 *
 * Cách làm (cuốc 3x3 phá MẶT PHẲNG vuông góc hướng nhìn): chia vùng thành các DẢI 3 tầng đi từ trên xuống. Trong mỗi dải, người chơi
 * đứng trong chỗ đã đào, nhìn NGANG vào block GIỮA của bức tường 3x3 rồi đào – 8 block quanh vỡ theo; tiến dần từng lớp (hàng rắn),
 * luôn đứng sau mặt phẳng vừa đào xong nên không cần nền mới. Đầu mỗi dải: đào hố 3x3x3 ở góc (nhìn xuống, phá mặt phẳng ngang) để xuống
 * hàng đứng, rồi một "đường hầm đầu" theo trục ngang để mở mặt đầu. Sau mỗi lần đào luôn kiểm tra lại block trong thế giới.
 * Đi tới chỗ đứng (và bắc cầu nếu thiếu nền) bằng Baritone đã nhúng sẵn; thiếu Baritone thì dùng đường BFS cũ.
 * Không đào: rương/lò/redstone (ô 3x3 có chúng bị bỏ), block cạnh nước/lava, block không phá được.
 */
public final class Digger {

    public enum Phase { OFF, SCAN, SELECT, MOVE, AIM, BREAK, VERIFY, SETTLE, LAYER_CHECK, DONE }

    public static boolean on;
    private static Phase phase = Phase.OFF;
    private static String why = "";
    private static int whyTick;

    // ---- vùng đào
    private static int x0, y0, z0, x1, y1, z1;
    private static int layer;                    // y của tầng đang đào
    private static int[] layerCount;             // số block cần đào mỗi tầng (index = y - y0), đếm lúc quét
    private static int scanLayer, totalStart;
    private static int belowTotal;               // số block cần đào ở các tầng DƯỚI tầng hiện tại
    private static final Set<Long> rem = new HashSet<>();      // block cần đào còn lại của tầng hiện tại
    private static final Set<Long> skipped = new HashSet<>();  // block phải bỏ qua của tầng hiện tại
    private static int skippedTotal, skipProtected, skipLiquid, skipOther;
    private record P(BlockPos c, Direction f, boolean any) {}
    private static List<P> plan = new ArrayList<>();
    private static int pi, replans;
    // ---- hình học dải: trục sâu / trục ngang, hướng đi, đầu vào
    private static Direction.Axis depthAxis = Direction.Axis.Z;
    private static int dlo, dhi, llo, lhi, dd = 1, ld = 1, hdc, cornerX, cornerZ, descendTo = Integer.MIN_VALUE, descFail, bandIdx;
    private static Direction depthDir = Direction.SOUTH, latDir = Direction.EAST, curF;
    private static List<Integer> bandCenters = new ArrayList<>();
    private static boolean moveOnly;
    private static final Set<Long> badStand = new HashSet<>();   // chỗ đứng đã đi thử mà kẹt: không chọn lại tới khi có tiến triển
    private static BlockPos bGoal;                                 // đích của Baritone (null = đang đi bằng Mover)
    private static double bpx, bpz;
    private static final Map<Long, Integer> fails = new HashMap<>();

    // ---- việc đang làm
    private static BlockPos curC;
    private static Stand stand;
    private static List<BlockPos> snap = List.of();
    private static boolean approach, useB, bConf, fineMove, moverFallback;
    private static int bTries, stage;
    private static int phaseTicks, aimTicks, breakTicks, verifyTicks, settleTicks, tick, noStand, resumeAt;
    private static float aimYaw, aimPitch;
    private static final Mover mover = new Mover();
    private static double lastX, lastY, lastZ;
    private static boolean wasMending, wasEating, lowHp;

    // ---- nhận biết cuốc 3x3
    private static boolean autoThree = true, toolKnown;
    private static int adBreaks, adExpected, adCleared;

    // ---- thống kê
    private static int doneBlocks, breaks;
    private static final ArrayDeque<int[]> rate = new ArrayDeque<>();
    private static double bps;
    private static long startMs;
    private static int lastPct = -1, doneShow;
    private static Item prefPick;

    private record Stand(BlockPos node, List<BlockPos> path, boolean self, BlockPos bridgeFrom, boolean xFirst, double cost) {}

    // ================================================================== truy vấn cho HUD / menu / khung vẽ

    public static Phase phase() { return phase; }
    public static String why() { return tick - whyTick < 200 ? why : ""; }
    public static boolean hudVisible() { return on || doneShow > 0; }
    public static int hudLayer() { return layer; }
    public static int layersDone() { return Math.max(0, y1 - Math.min(y1, layer + 1)); }
    public static String bandText() { return "Tầng " + (Math.min(bandCenters.size(), bandIdx + 1)) + "/" + bandCenters.size() + "  Y=" + Math.min(y1, layer + 1) + "→" + Math.max(y0, layer - 1); }
    public static int layersTotal() { return y1 - y0 + 1; }
    public static int remainingBlocks() { return on || phase == Phase.DONE ? rem.size() + belowTotal : 0; }
    public static int totalBlocks() { return totalStart; }
    public static int layerRemaining() { return rem.size(); }
    public static int skippedCount() { return skippedTotal + skipped.size(); }
    public static double blocksPerSecond() { return bps; }
    public static int[] activeBox() { return on || phase == Phase.DONE ? new int[]{x0, y0, z0, x1, y1, z1} : null; }
    /** Hộp {minX,minY,minZ,maxX,maxY,maxZ} của mặt phẳng đang phá (để vẽ). */
    public static int[] currentPatchBox() {
        if (!(on && curC != null && stand != null && (phase == Phase.AIM || phase == Phase.BREAK || phase == Phase.VERIFY))) return null;
        int[] h = half(curF, effectiveThree(), stand.self());
        return new int[]{curC.getX() - h[0], curC.getY() - h[1], curC.getZ() - h[2], curC.getX() + h[0], curC.getY() + h[1], curC.getZ() + h[2]};
    }
    public static boolean threeByThree() { return effectiveThree(); }
    public static String toolText() {
        return autoThree ? "3x3 (tự nhận)" : "1x1 (tự nhận)";
    }
    public static long elapsedSeconds() { return on ? (System.currentTimeMillis() - startMs) / 1000 : 0; }

    public static String phaseText() {
        return switch (phase) {
            case OFF -> "TẮT";
            case SCAN -> "Đang quét vùng";
            case SELECT -> "Chọn ô tiếp theo";
            case MOVE -> "Đang đi tới chỗ đứng";
            case AIM -> "Đang ngắm";
            case BREAK -> "Đang đào";
            case VERIFY -> "Kiểm tra kết quả";
            case SETTLE -> "Chờ ổn định";
            case LAYER_CHECK -> "Kiểm tra lại tầng";
            case DONE -> "HOÀN THÀNH";
        };
    }

    /** Hộp vùng theo cấu hình hiện tại (để vẽ xem trước khi chưa bắt đầu). null nếu chưa đủ dữ liệu. */
    public static int[] regionFromConfig(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return null;
        int bottom = mc.world.getBottomY(), top = bottom + mc.world.getHeight() - 1;
        if (!(Config.digHasC1 && Config.digHasC2)) return null;
        int ax = Math.min(Config.digC1X, Config.digC2X), bx = Math.max(Config.digC1X, Config.digC2X);
        int ay = Math.min(Config.digC1Y, Config.digC2Y), by = Math.max(Config.digC1Y, Config.digC2Y);
        int az = Math.min(Config.digC1Z, Config.digC2Z), bz = Math.max(Config.digC1Z, Config.digC2Z);
        ay = Math.max(bottom, ay);
        by = Math.min(top, by);
        if (ay > by) return null;
        return new int[]{ax, ay, az, bx, by, bz};
    }

    // ================================================================== điều khiển

    private static void say(MinecraftClient mc, String msg) {
        if (Config.digChat && mc.player != null) mc.player.sendMessage(Text.literal("§5[ALICE]§r §d[Đào base]§r " + msg), false);
    }

    private static void why(String s) { why = s; whyTick = tick; }

    public static void toggle(MinecraftClient mc) {
        if (on) stop(mc, "§cĐÃ DỪNG§r đào base.");
        else {
            String err = start(mc);
            if (err != null) say(mc, "§e" + err);
        }
    }

    /** Đặt góc kiểu Excavator: lần 1 = góc 1, lần 2 = góc 2 (vùng thành 2 góc), lần 3 = chọn lại từ góc 1. */
    public static void selectCorner(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;
        BlockPos p = null;
        if (mc.crosshairTarget instanceof BlockHitResult br && br.getType() == HitResult.Type.BLOCK) p = br.getBlockPos();
        if (p == null) p = mc.player.getBlockPos().down();
        if (!Config.digHasC1 || (Config.digHasC1 && Config.digHasC2)) {
            Config.digC1X = p.getX(); Config.digC1Y = p.getY(); Config.digC1Z = p.getZ();
            Config.digHasC1 = true; Config.digHasC2 = false;
            say(mc, "Góc 1: §b" + p.getX() + " " + p.getY() + " " + p.getZ() + "§r – bấm tiếp để chọn góc 2.");
        } else {
            Config.digC2X = p.getX(); Config.digC2Y = p.getY(); Config.digC2Z = p.getZ();
            Config.digHasC2 = true;
            int[] b = regionFromConfig(mc);
            say(mc, "Góc 2: §b" + p.getX() + " " + p.getY() + " " + p.getZ() + "§r"
                    + (b == null ? "" : " – vùng " + (b[3] - b[0] + 1) + "×" + (b[4] - b[1] + 1) + "×" + (b[5] - b[2] + 1) + " (X×Y×Z)."));
        }
        Config.save();
    }

    public static void setCorner(MinecraftClient mc, int which) {
        if (mc.player == null) return;
        BlockPos p = null;
        if (mc.crosshairTarget instanceof BlockHitResult br && br.getType() == HitResult.Type.BLOCK) p = br.getBlockPos();
        if (p == null) p = mc.player.getBlockPos().down();
        if (which == 1) { Config.digC1X = p.getX(); Config.digC1Y = p.getY(); Config.digC1Z = p.getZ(); Config.digHasC1 = true; }
        else { Config.digC2X = p.getX(); Config.digC2Y = p.getY(); Config.digC2Z = p.getZ(); Config.digHasC2 = true; }
        Config.save();
        say(mc, "Góc " + which + ": §b" + p.getX() + " " + p.getY() + " " + p.getZ());
    }

    public static void clearCorners(MinecraftClient mc) {
        Config.digHasC1 = Config.digHasC2 = false;
        Config.save();
        say(mc, "Đã xóa 2 góc – chọn lại góc 1 và góc 2.");
    }

    /** "Reset Clear": xóa tiến độ / thống kê, trả vùng về chế độ đi theo người chơi. */
    public static void resetClear(MinecraftClient mc) {
        if (on) stop(mc, "Đã dừng để xóa tiến độ.");
        rem.clear(); skipped.clear(); plan.clear(); layerCount = null;
        totalStart = doneBlocks = breaks = 0; belowTotal = 0; skippedTotal = 0; doneShow = 0;
        phase = Phase.OFF;
        autoThree = true; toolKnown = false; adBreaks = adExpected = adCleared = 0;
        Config.save();
        say(mc, "Đã xóa tiến độ (giữ nguyên 2 góc).");
    }

    private static boolean effectiveThree() { return autoThree; }

    public static String start(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w == null || mc.interactionManager == null) return "Chưa vào thế giới.";
        if (on) return null;
        Builder b = AutoBuilderMod.BUILDER;
        if (b.isEnabled() || b.printerOn) return "Hãy tắt Auto Build / Printer trước khi đào.";
        if (!(Config.digHasC1 && Config.digHasC2)) return "Chưa chọn đủ 2 góc (nhìn vào block rồi bấm phím Chọn góc, hoặc nút trong menu).";
        int[] r = regionFromConfig(mc);
        if (r == null) return "Vùng đào không hợp lệ.";
        long vol = (long) (r[3] - r[0] + 1) * (r[4] - r[1] + 1) * (r[5] - r[2] + 1);
        if (vol > 3_000_000L) return "Vùng quá lớn (" + vol + " block). Thu nhỏ lại.";
        for (int cx : new int[]{r[0] >> 4, r[3] >> 4}) for (int cz : new int[]{r[2] >> 4, r[5] >> 4}) {
            if (!w.isChunkLoaded(cx, cz)) return "Vùng đào vượt quá khoảng cách tải chunk – đứng gần giữa vùng hoặc tăng Render Distance.";
        }
        double dx = Math.max(Math.max(r[0] - p.getX(), p.getX() - (r[3] + 1)), 0);
        double dz = Math.max(Math.max(r[2] - p.getZ(), p.getZ() - (r[5] + 1)), 0);
        useB = Config.digBaritone && BaritoneLink.available() && BaritoneLink.configure(false);
        bConf = useB;
        if (Math.max(dx, dz) > 14) return "Bạn đứng quá xa vùng đào (>14 block). Hãy đi tới gần mép vùng.";
        if (findPick(p, false) < 0) return "Trong túi không có cúp.";
        ItemStack held = p.getInventory().getMainStacks().get(p.getInventory().getSelectedSlot());
        prefPick = Mender.isPick(held) ? held.getItem() : null;

        x0 = r[0]; y0 = r[1]; z0 = r[2]; x1 = r[3]; y1 = r[4]; z1 = r[5];
        layerCount = new int[y1 - y0 + 1];
        scanLayer = y1;
        totalStart = 0;
        rem.clear(); skipped.clear(); plan = new ArrayList<>(); fails.clear(); badStand.clear(); bGoal = null;
        skippedTotal = skipProtected = skipLiquid = skipOther = 0;
        doneBlocks = breaks = 0; adBreaks = adExpected = adCleared = 0; toolKnown = false; autoThree = true;
        bps = 0; rate.clear(); lastPct = -1; doneShow = 0; why = ""; replans = 0; noStand = 0; resumeAt = 0;
        approach = false; fineMove = false; moverFallback = false; moveOnly = false; stage = 0; bTries = 0; descendTo = Integer.MIN_VALUE; descFail = 0; bandIdx = 0; bandCenters = new ArrayList<>(); curF = null; curC = null; stand = null; wasMending = wasEating = lowHp = false;
        startMs = System.currentTimeMillis();
        tick = 0;
        try { if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("meteor-client")) say(mc, "§eMẹo: tắt Freecam / Free Look của Meteor khi đang đào (chúng chặn di chuyển và xoay đầu của nhân vật)."); } catch (Throwable ignored) { }
        haltMove(mc);
        Mender.cancel(mc);
        on = true;
        phase = Phase.SCAN;
        say(mc, "§aBẮT ĐẦU ĐÀO§r vùng " + (x1 - x0 + 1) + "×" + (y1 - y0 + 1) + "×" + (z1 - z0 + 1) + " (X×Y×Z), từ tầng Y=" + y1 + " xuống Y=" + y0
                + ". Di chuyển: " + (useB ? "Baritone" : "đi bộ của mod") + (Config.digBridge ? " + bắc cầu của mod" : "")
                + ", cuốc: " + toolText() + ", đào quá vùng tối đa " + Config.digOvershoot + " block.");
        return null;
    }

    public static void stop(MinecraftClient mc, String msg) {
        boolean was = on;
        on = false;
        if (phase != Phase.DONE) phase = Phase.OFF;
        haltMove(mc);
        if (bConf) { BaritoneLink.restore(); bConf = false; }
        useB = false;
        Mender.cancel(mc);
        AutoEat.reset(mc);
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        if (mc.options != null) { mc.options.attackKey.setPressed(false); mc.options.useKey.setPressed(false); }
        if (was && msg != null) say(mc, msg);
    }

    /** Dừng mọi chuyển động đang điều khiển (Mover và Baritone). */
    private static void haltMove(MinecraftClient mc) {
        mover.stop(mc);
        Bridge.endAuto(mc);
        bGoal = null;
        if (useB) BaritoneLink.cancel();
    }

    /** Dừng vì lý do an toàn (báo lý do + ghi vào HUD). */
    private static void abort(MinecraftClient mc, String reason) {
        why(reason);
        stop(mc, "§cĐÃ DỪNG§r – " + reason);
    }

    // ================================================================== tiện ích block

    private static boolean protectedAt(ClientWorld w, BlockPos pos) {
        BlockState s = w.getBlockState(pos);
        return !s.isAir() && (s.hasBlockEntity() || Nav.redstoneish(s));
    }

    private static boolean needs(ClientWorld w, BlockPos pos) {
        BlockState s = w.getBlockState(pos);
        if (s.isAir()) return false;
        if (!s.getFluidState().isEmpty()) return false;
        if (s.getHardness(w, pos) < 0) return false;
        if (Config.digProtect && (s.hasBlockEntity() || Nav.redstoneish(s))) return false;
        return true;
    }

    /** Nửa kích thước mặt phẳng phá theo 3 trục {x,y,z}: 3x3 ngang (nhìn xuống), 3x3 đứng (nhìn ngang vào tường) hoặc 1 block. */
    private static int[] half(Direction f, boolean three, boolean self) {
        if (!three) return new int[]{0, 0, 0};
        if (self) return new int[]{1, 0, 1};
        return f.getAxis() == Direction.Axis.X ? new int[]{0, 1, 1} : new int[]{1, 1, 0};
    }

    private static List<BlockPos> cells(BlockPos c, Direction f, boolean three, boolean self) {
        int[] h = half(f, three, self);
        List<BlockPos> l = new ArrayList<>(9);
        for (int dx = -h[0]; dx <= h[0]; dx++) for (int dy = -h[1]; dy <= h[1]; dy++) for (int dz = -h[2]; dz <= h[2]; dz++) l.add(c.add(dx, dy, dz));
        return l;
    }

    /** 0 = đào được; 1 = có rương/redstone trong vùng bị phá; 2 = có nước/lava sát bên. */
    private static int blockReason(ClientWorld w, BlockPos c, Direction f, boolean three, boolean self) {
        if (Config.digProtect) for (BlockPos q : cells(c, f, three, self)) if (protectedAt(w, q)) return 1;
        int[] h = half(f, three, self);
        for (int dx = -(h[0] + 1); dx <= h[0] + 1; dx++) for (int dy = -(h[1] + 1); dy <= h[1] + 1; dy++) for (int dz = -(h[2] + 1); dz <= h[2] + 1; dz++) {
            if (!w.getBlockState(c.add(dx, dy, dz)).getFluidState().isEmpty()) return 2;
        }
        return 0;
    }

    /** Tâm hợp lệ: mặt phẳng phá chỉ được lố ra ngoài vùng tối đa digOvershoot block ở mỗi trục. */
    private static boolean allowedCenter(BlockPos c, Direction f, boolean three, boolean self) {
        int[] h = half(f, three, self);
        int[] cc = {c.getX(), c.getY(), c.getZ()}, lo = {x0, y0, z0}, hi = {x1, y1, z1};
        for (int a = 0; a < 3; a++) {
            int o = Math.max(0, Math.max(lo[a] - (cc[a] - h[a]), (cc[a] + h[a]) - hi[a]));
            if (o > Config.digOvershoot) return false;
            if (cc[a] < lo[a] || cc[a] > hi[a]) return false;
        }
        return true;
    }

    private static int useful(BlockPos c, Direction f, boolean three, boolean self) {
        int n = 0;
        for (BlockPos q : cells(c, f, three, self)) if (rem.contains(q.asLong())) n++;
        return n;
    }

    private static List<Integer> axis(int lo, int hi, boolean three) {
        List<Integer> r = new ArrayList<>();
        if (!three) { for (int i = lo; i <= hi; i++) r.add(i); return r; }
        int len = hi - lo + 1;
        if (len < 3) { r.add(lo + len / 2); return r; }       // vùng hẹp: bắt buộc quá vùng (allowedCenter quyết định có được không)
        int c = lo + 1;
        r.add(c);
        while (c + 1 < hi) { c = Math.min(c + 3, hi - 1); r.add(c); }
        return r;
    }

    /** Tầng = 3 hàng, chia từ TRÊN xuống: số tầng = ceil(cao/3); tầng cuối (dưới cùng) có thể chỉ 1-2 hàng, không bỏ sót hàng nào.
     *  Tâm 3x3 của tầng cuối dời lên để mặt phẳng 3x3 chồng vào hàng đã đào xong (không đào quá đáy vùng). */
    private static List<Integer> tierCenters() {
        List<Integer> r = new ArrayList<>();
        int len = y1 - y0 + 1;
        if (len < 3) { r.add(y0 + len / 2); return r; }
        int c = y1 - 1;
        r.add(c);
        while (c - 1 > y0) { c = Math.max(c - 3, y0 + 1); r.add(c); }
        return r;
    }

    private static void noteSkip(int reason) {
        if (reason == 1) skipProtected++; else if (reason == 2) skipLiquid++; else skipOther++;
    }

    /** Hai trục trong mặt phẳng phá (để dịch tâm): với mặt phẳng đứng là {ngang, đứng}. */
    private static List<BlockPos> shifts(Direction f, boolean self) {
        List<BlockPos> l = new ArrayList<>();
        for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
            if (self) l.add(new BlockPos(a, 0, b));
            else if (f.getAxis() == Direction.Axis.X) l.add(new BlockPos(0, a, b));
            else l.add(new BlockPos(a, b, 0));
        }
        return l;
    }

    // ---- hình học của dải (3 tầng) đang đào
    private static BlockPos mk(int lat, int y, int dep) {
        return depthAxis == Direction.Axis.Z ? new BlockPos(lat, y, dep) : new BlockPos(dep, y, lat);
    }

    private static List<Integer> range(int lo, int hi, boolean asc) {
        List<Integer> r = new ArrayList<>();
        if (asc) for (int i = lo; i <= hi; i++) r.add(i); else for (int i = hi; i >= lo; i--) r.add(i);
        return r;
    }

    /** Kế hoạch bù cho các block còn sót: mỗi block chọn tâm 3x3 tốt nhất; hướng nhìn thử cả 4 hướng ngang khi chọn chỗ đứng. */
    private static List<P> greedyPlan(ClientWorld w, boolean three) {
        List<BlockPos> list = new ArrayList<>();
        for (long k : rem) list.add(BlockPos.fromLong(k));
        list.sort((a, b) -> a.getY() != b.getY() ? Integer.compare(b.getY(), a.getY()) : a.getZ() != b.getZ() ? Integer.compare(a.getZ(), b.getZ())
                : ((a.getZ() & 1) == 0 ? Integer.compare(a.getX(), b.getX()) : Integer.compare(b.getX(), a.getX())));
        Set<Long> covered = new HashSet<>();
        List<P> out = new ArrayList<>();
        List<BlockPos> unresolved = new ArrayList<>();
        for (BlockPos r : list) {
            if (covered.contains(r.asLong())) continue;
            BlockPos best = null;
            int bs = 0, wr = 0;
            for (BlockPos sh : shifts(depthDir, false)) {
                BlockPos c = r.add(three ? sh : BlockPos.ORIGIN);
                if (!rem.contains(c.asLong()) || fails.getOrDefault(c.asLong(), 0) >= 3 || !allowedCenter(c, depthDir, three, false)) continue;
                int br = blockReason(w, c, depthDir, three, false);
                if (br != 0) { wr = br; continue; }
                int sc = 0;
                for (BlockPos q : cells(c, depthDir, three, false)) if (rem.contains(q.asLong()) && !covered.contains(q.asLong())) sc++;
                if (sc > bs) { bs = sc; best = c; }
                if (!three) break;
            }
            if (best == null) { unresolved.add(r); covered.add(r.asLong()); noteSkip(wr); continue; }
            out.add(new P(best, depthDir, true));
            for (BlockPos q : cells(best, depthDir, three, false)) covered.add(q.asLong());
        }
        for (BlockPos r : unresolved) { rem.remove(r.asLong()); skipped.add(r.asLong()); }
        return out;
    }

    private static void fillRem(ClientWorld w) {
        rem.clear();
        for (int y = Math.max(y0, layer - 1); y <= Math.min(y1, layer + 1); y++)
            for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
                BlockPos pos = new BlockPos(x, y, z);
                if (skipped.contains(pos.asLong())) continue;
                if (needs(w, pos)) rem.add(pos.asLong());
            }
    }

    private static int countLayer(ClientWorld w, int y) {
        int n = 0;
        BlockPos.Mutable m = new BlockPos.Mutable();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) { m.set(x, y, z); if (needs(w, m)) n++; }
        return n;
    }

    /** Bắt đầu một dải 3 tầng có tâm ở hàng cy: chọn đầu vào gần người nhất, lập kế hoạch, và yêu cầu xuống tới hàng đứng của dải. */
    private static void startLayer(MinecraftClient mc, int cy) {
        layer = cy;
        skipped.clear();
        fails.clear();
        badStand.clear();
        replans = 0;
        belowTotal = 0;
        for (int y = y0; y < Math.max(y0, cy - 1); y++) belowTotal += layerCount[y - y0];
        fillRem(mc.world);
        if (rem.isEmpty()) {                                  // tầng đã xong sẵn (chạy lại sau khi bị ngắt): bỏ qua, không đi lại, không đào lặp
            say(mc, "Tầng " + (bandIdx + 1) + "/" + bandCenters.size() + " đã sạch – chuyển tầng.");
            nextLayer(mc);
            return;
        }
        BlockPos pp = mc.player.getBlockPos();
        int ecx = Config.digEntryC2 ? Config.digC2X : Config.digC1X, ecz = Config.digEntryC2 ? Config.digC2Z : Config.digC1Z;   // góc bạn chọn (khối đánh dấu): luôn xuống từ đây
        int dep = depthAxis == Direction.Axis.Z ? ecz : ecx, lat = depthAxis == Direction.Axis.Z ? ecx : ecz;
        dd = Math.abs(dep - dlo) <= Math.abs(dep - dhi) ? 1 : -1;
        ld = Math.abs(lat - llo) <= Math.abs(lat - lhi) ? 1 : -1;
        int dlen = dhi - dlo + 1;
        hdc = dlen < 3 ? dlo + dlen / 2 : (dd > 0 ? dlo + 1 : dhi - 1);
        depthDir = depthAxis == Direction.Axis.Z ? (dd > 0 ? Direction.SOUTH : Direction.NORTH) : (dd > 0 ? Direction.EAST : Direction.WEST);
        latDir = depthAxis == Direction.Axis.Z ? (ld > 0 ? Direction.EAST : Direction.WEST) : (ld > 0 ? Direction.SOUTH : Direction.NORTH);
        boolean three = effectiveThree();
        List<Integer> al = axis(llo, lhi, three);
        int lcorner = three ? (ld > 0 ? al.get(0) : al.get(al.size() - 1)) : (ld > 0 ? llo : lhi);
        BlockPos corner = mk(lcorner, 0, hdc);
        cornerX = corner.getX(); cornerZ = corner.getZ();
        descendTo = Math.max(y0, cy - 1);
        boolean shaftOpen = true;                              // hố ở góc đã đào sẵn (chạy lại giữa tầng): không đào lại
        for (int y = Math.max(y0, cy - 1); y <= Math.min(y1, cy + 1); y++) if (needs(mc.world, new BlockPos(cornerX, y, cornerZ))) shaftOpen = false;
        if (shaftOpen) descendTo = Integer.MIN_VALUE;
        descFail = 0;
        plan = new ArrayList<>();
        pi = 0;
        noStand = 0;
        curC = null; stand = null; approach = false; moveOnly = false;
        phase = Phase.SELECT;
        say(mc, "Dải " + (bandIdx + 1) + "/" + bandCenters.size() + ": Y=§b" + Math.min(y1, cy + 1) + "§r→§b" + Math.max(y0, cy - 1) + "§r – " + rem.size() + " block.");
    }

    // ================================================================== dụng cụ

    private static int findPick(ClientPlayerEntity p, boolean healthy) {
        var list = p.getInventory().getMainStacks();
        int best = -1;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < list.size() && i < 36; i++) {
            ItemStack s = list.get(i);
            if (!Mender.isPick(s)) continue;
            int rem = Mender.remaining(s);
            if (healthy && rem <= Config.digDurability) continue;
            long sc = (prefPick != null && s.getItem() == prefPick ? 1_000_000_000L : 0) + (Mender.hasMending(s) ? 100_000_000L : 0) + Math.min(rem, 90_000_000);
            if (i == p.getInventory().getSelectedSlot()) sc += 500_000_000L;
            if (sc > bestScore) { bestScore = sc; best = i; }
        }
        return best;
    }

    private static void selectIndex(MinecraftClient mc, int idx) {
        ClientPlayerEntity p = mc.player;
        PlayerInventory inv = p.getInventory();
        int hot = idx;
        if (idx >= 9) {
            hot = Config.swapHotbarSlot;
            mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, idx, hot, SlotActionType.SWAP, p);
        }
        inv.setSelectedSlot(hot);
        p.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(hot));
    }

    /** 0 = sẵn sàng; 1 = đang đổi/sửa cúp (chờ); 2 = đã dừng. */
    private static int ensureTool(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        PlayerInventory inv = p.getInventory();
        ItemStack main = inv.getMainStacks().get(inv.getSelectedSlot());
        if (Mender.isPick(main) && Mender.remaining(main) > Config.digDurability) return 0;

        int low = -1;                                    // cúp đang cầm (hoặc cúp ưa dùng) đã tới ngưỡng độ bền
        if (Mender.isPick(main)) low = inv.getSelectedSlot();
        else { int any = findPick(p, false); if (any >= 0) low = any; }
        if (low >= 0 && Mender.remaining(inv.getMainStacks().get(low)) <= Config.digDurability && Config.digMend) {
            ItemStack lp = inv.getMainStacks().get(low);
            if (Config.digMendForce || Mender.hasMending(lp)) {
                if (Mender.bottleCount(p) > 0) {
                    String err = Mender.start(mc, low);
                    if (err == null) { why("Cúp sắp hỏng (còn " + Mender.remaining(lp) + ") – đang sửa bằng EXP"); return 1; }
                    why("Không sửa được cúp: " + err);
                } else why("Hết chai EXP để sửa cúp");
            } else why("Cúp không có Mending");
        }
        int good = findPick(p, true);
        if (good >= 0) { selectIndex(mc, good); return 1; }
        ItemStack worst = low >= 0 ? inv.getMainStacks().get(low) : ItemStack.EMPTY;
        abort(mc, low < 0 ? "không có cúp trong túi" : "cúp sắp hỏng (còn " + Mender.remaining(worst) + " lần) và không có cách sửa / cúp khác");
        return 2;
    }

    // ================================================================== vòng lặp chính

    private static int pingTicks(MinecraftClient mc) {
        try {
            var h = mc.getNetworkHandler();
            var e = h == null || mc.player == null ? null : h.getPlayerListEntry(mc.player.getUuid());
            return e == null ? 0 : Math.min(20, e.getLatency() / 50);
        } catch (Throwable t) { return 0; }
    }

    private static void interrupt(MinecraftClient mc) {
        if (phase == Phase.MOVE) haltMove(mc);
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        if (phase == Phase.MOVE || phase == Phase.AIM || phase == Phase.BREAK) phase = Phase.SELECT;
    }

    public static void tick(MinecraftClient mc) {
        if (doneShow > 0) doneShow--;
        if (!on) return;
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (p == null || w == null || mc.interactionManager == null) { on = false; phase = Phase.OFF; return; }
        tick++;
        phaseTicks++;
        while (!rate.isEmpty() && tick - rate.peekFirst()[0] > 100) rate.pollFirst();
        { int s = 0; for (int[] a : rate) s += a[1]; bps = s / 5.0; }

        if (!p.isAlive()) { abort(mc, "nhân vật đã chết"); return; }
        if (mc.currentScreen != null) { interrupt(mc); return; }
        if (tick % 40 == 0) Util.status(mc, "Đào base · Y=" + layer + " · còn " + remainingBlocks() + " block · " + percent() + "%");

        // máu thấp -> tạm dừng (không bỏ tiến độ)
        if (p.getHealth() <= Config.digMinHealth) {
            if (!lowHp) { lowHp = true; say(mc, "§eMáu thấp (" + (int) p.getHealth() + ") – tạm dừng đào tới khi hồi máu."); }
            why("Máu thấp – đang chờ hồi");
            interrupt(mc);
            return;
        }
        lowHp = false;

        // đang sửa cúp bằng EXP
        if (Mender.active()) {
            interrupt(mc);
            haltMove(mc);
            Mender.tick(mc);
            wasMending = true;
            why(Mender.status());
            return;
        }
        if (wasMending) {
            wasMending = false;
            say(mc, "Sửa cúp: " + Mender.status());
        }
        // tự ăn
        if (AutoEat.tick(mc)) {
            interrupt(mc);
            haltMove(mc);
            wasEating = true;
            why("Đang ăn");
            return;
        }
        wasEating = false;

        boolean bMoving = phase == Phase.MOVE && stage == 1;   // đang bắc cầu: tay phải cầm block, không đổi sang cúp lúc này
        if (phase != Phase.SCAN && phase != Phase.DONE && !bMoving) {
            int t = ensureTool(mc);
            if (t != 0) { if (phase != Phase.AIM) interrupt(mc); return; }
        }

        // bị server kéo lại / hất đi bất ngờ
        double moved = Math.sqrt((p.getX() - lastX) * (p.getX() - lastX) + (p.getY() - lastY) * (p.getY() - lastY) + (p.getZ() - lastZ) * (p.getZ() - lastZ));
        lastX = p.getX(); lastY = p.getY(); lastZ = p.getZ();
        if (moved > 2.5 && tick > 3 && (phase == Phase.AIM || phase == Phase.BREAK || phase == Phase.VERIFY)) {
            why("Bị server kéo lại / dịch chuyển – tính lại");
            interrupt(mc);
            phase = Phase.SELECT;
            resumeAt = tick + 10;
        }
        if (tick < resumeAt) return;

        try {
            switch (phase) {
                case SCAN -> scanStep(mc);
                case SELECT -> selectStep(mc);
                case MOVE -> moveStep(mc);
                case AIM -> aimStep(mc);
                case BREAK -> breakStep(mc);
                case VERIFY -> verifyStep(mc);
                case SETTLE -> settleStep(mc);
                case LAYER_CHECK -> layerCheckStep(mc);
                default -> { }
            }
        } catch (RuntimeException ex) {                 // lỗi bất ngờ: không làm sập game, dừng an toàn
            abort(mc, "lỗi nội bộ (" + ex.getClass().getSimpleName() + ")");
        }
    }

    private static int percent() {
        return totalStart <= 0 ? 0 : (int) Math.max(0, Math.min(100, (totalStart - remainingBlocks()) * 100L / totalStart));
    }

    private static void setPhase(Phase ph) { phase = ph; phaseTicks = 0; }

    // ---------------------------------------------------------------- quét
    private static void scanStep(MinecraftClient mc) {
        long end = System.nanoTime() + 4_000_000L;
        while (scanLayer >= y0 && System.nanoTime() < end) {
            int n = countLayer(mc.world, scanLayer);
            layerCount[scanLayer - y0] = n;
            totalStart += n;
            scanLayer--;
        }
        int done = y1 - scanLayer, all = y1 - y0 + 1;
        why("Đang quét vùng " + (done * 100 / all) + "%");
        if (scanLayer >= y0) return;
        if (totalStart == 0) { finishAll(mc, "Vùng không có block nào cần đào."); return; }
        say(mc, "Quét xong: §b" + totalStart + "§r block cần đào.");
        // trục sâu = trục người chơi đang nhìn; các dải 3 tầng đi từ trên xuống (dải cuối chồng lên dải trên nếu chiều cao không chia hết cho 3)
        depthAxis = mc.player.getHorizontalFacing().getAxis() == Direction.Axis.X ? Direction.Axis.X : Direction.Axis.Z;
        if (depthAxis == Direction.Axis.Z) { dlo = z0; dhi = z1; llo = x0; lhi = x1; } else { dlo = x0; dhi = x1; llo = z0; lhi = z1; }
        bandCenters = tierCenters();
        bandIdx = 0;
        startLayer(mc, bandCenters.get(0));
    }

    // ---------------------------------------------------------------- chọn ô + chỗ đứng
    private static void selectStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        boolean three = effectiveThree();
        BlockPos feet = BlockPos.ofFloored(p.getX(), p.getY() + 0.05, p.getZ());

        // chưa xuống tới hàng đứng của dải: đi tới cột góc rồi đào hố xuống
        if (descendTo != Integer.MIN_VALUE) {
            if (feet.getY() <= descendTo) descendTo = Integer.MIN_VALUE;
            else { descentStep(mc, feet, three); return; }
        }

        if (rem.isEmpty()) { setPhase(Phase.LAYER_CHECK); return; }

        List<Nav.Node> nodes = new Nav(mc, null).reachable(feet, 14, 900, System.nanoTime() + 6_000_000L);
        Map<Long, Nav.Node> nmap = new HashMap<>();
        for (Nav.Node n : nodes) nmap.putIfAbsent(n.pos.asLong(), n);

        // 1) đào ngay phần tường lộ ra gần nhất (đứng trong chỗ đã đào, nhìn ngang vào block giữa)
        if (frontier(mc, nodes, three)) return;

        // 2) chưa có tường nào lộ ra trong tầm đi bộ: đi tới gần block còn lại gần nhất
        noStand++;
        if (noStand > 40) { why("Không đào tiếp được từ chỗ tới được – kiểm tra lại tầng"); setPhase(Phase.LAYER_CHECK); return; }
        BlockPos fp = idealStand(mc, feet);
        if (fp != null && !fp.equals(feet) && p.isOnGround() && travelTo(mc, feet, fp, nodes, nmap)) return;
        why("Chưa có ô nào đào được từ chỗ đứng này (" + rem.size() + " block còn lại)");
    }

    private record Cand(BlockPos c, Direction f, Nav.Node n, double score) {}

    /** Mặt phẳng phá có chạm block còn cần đào nhưng KHÔNG thuộc tầng này (tầng dưới / đã bỏ qua) không. */
    private static boolean hitsOtherTier(ClientWorld w, BlockPos c, Direction f, boolean three) {
        for (BlockPos q : cells(c, f, three, false)) {
            if (q.getX() < x0 || q.getX() > x1 || q.getY() < y0 || q.getY() > y1 || q.getZ() < z0 || q.getZ() > z1) continue;
            if (!rem.contains(q.asLong()) && needs(w, q)) return true;
        }
        return false;
    }

    /**
     * Chọn ô để đập: từ mỗi chỗ đứng đi bộ tới được, nhìn ngang 4 hướng, block GIỮA cách 1–3 ô còn cần đào. Ưu tiên mặt phẳng 3x3 vỡ nhiều block nhất, gần nhất.
     */
    private static boolean frontier(MinecraftClient mc, List<Nav.Node> nodes, boolean three) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        List<Cand> list = new ArrayList<>();
        for (Nav.Node n : nodes) {
            if (badStand.contains(n.pos.asLong())) continue;
            for (Direction f : Direction.Type.HORIZONTAL) for (int k = 1; k <= 3; k++) for (int dyc = 0; dyc <= 2; dyc++) {
                BlockPos c = n.pos.offset(f, k).up(dyc);
                if (!rem.contains(c.asLong()) || fails.getOrDefault(c.asLong(), 0) >= 3) continue;
                int u = useful(c, f, three, false);
                list.add(new Cand(c, f, n, u * 4.0 - n.cost * 0.35 - (k - 1) * 0.4 - dyc * 0.2));
            }
        }
        if (list.isEmpty()) return false;
        list.sort((a, b) -> Double.compare(b.score(), a.score()));
        int tested = 0;
        for (Cand cd : list) {
            if (++tested > 60) break;
            if (!allowedCenter(cd.c(), cd.f(), three, false) || blockReason(w, cd.c(), cd.f(), three, false) != 0 || hitsOtherTier(w, cd.c(), cd.f(), three)) continue;
            if (aimAt(w, p, Planner.eyeAt(cd.n().pos), cd.c(), cd.f(), three, false) == null) continue;
            Stand st = new Stand(cd.n().pos, cd.n().path(), false, null, false, cd.n().cost);
            descFail = 0; noStand = 0;
            begin(mc, cd.c(), cd.f(), st, three);
            return true;
        }
        return false;
    }

    /** Ô đứng được (nền đặc) cách block còn lại gần nhất ≤ 3 ô, gần người nhất. */
    private static BlockPos idealStand(MinecraftClient mc, BlockPos feet) {
        BlockPos tb = null;
        int td = Integer.MAX_VALUE;
        for (long k : rem) {
            BlockPos b = BlockPos.fromLong(k);
            int d = Math.abs(b.getX() - feet.getX()) + Math.abs(b.getZ() - feet.getZ()) + 2 * Math.abs(b.getY() - feet.getY());
            if (d < td) { td = d; tb = b; }
        }
        if (tb == null) return null;
        Nav nav = new Nav(mc, null);
        BlockPos best = null;
        int bd = Integer.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) for (int dy = -2; dy <= 0; dy++) {
            BlockPos fp = tb.add(dx, dy, dz);
            if (badStand.contains(fp.asLong()) || !nav.standable(fp)) continue;
            int d = Math.abs(fp.getX() - feet.getX()) + Math.abs(fp.getZ() - feet.getZ()) + 2 * Math.abs(fp.getY() - feet.getY()) + 2 * (Math.abs(dx) + Math.abs(dz));
            if (d < bd) { bd = d; best = fp; }
        }
        return best;
    }

    /** Đi tới t (có thể rất xa): đi bộ/bắc cầu nếu trong tầm; không thì Baritone đi thẳng, còn không thì nhảy từng chặng gần t nhất. */
    private static boolean travelTo(MinecraftClient mc, BlockPos feet, BlockPos t, List<Nav.Node> nodes, Map<Long, Nav.Node> nmap) {
        ClientWorld w = mc.world;
        Stand st = reach(w, nodes, nmap, t, false);
        if (st != null) { beginMove(mc, st, null); return true; }
        boolean bar = useB && new Nav(mc, null).standable(t);
        Nav.Node bn = null;
        int bd = Integer.MAX_VALUE, cur = Math.abs(feet.getX() - t.getX()) + Math.abs(feet.getZ() - t.getZ()) + 2 * Math.abs(feet.getY() - t.getY());
        for (Nav.Node n : nodes) {
            int d = Math.abs(n.pos.getX() - t.getX()) + Math.abs(n.pos.getZ() - t.getZ()) + 2 * Math.abs(n.pos.getY() - t.getY());
            if (d < bd) { bd = d; bn = n; }
        }
        if (bn != null && bd < cur && !bn.pos.equals(feet)) { beginMove(mc, new Stand(bn.pos, bn.path(), false, null, false, 0), bar ? t : null); return true; }
        if (bar) { beginMove(mc, new Stand(feet, List.of(), false, null, false, 0), t); return true; }
        return false;
    }

    /** Xuống hàng đứng của dải: đi tới cột góc, rồi đào dưới chân (mặt phẳng ngang 3x3, nhìn xuống) và rơi xuống, lặp tới khi tới nơi. */
    private static void descentStep(MinecraftClient mc, BlockPos feet, boolean three) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        if (feet.getX() != cornerX || feet.getZ() != cornerZ) {
            if (!p.isOnGround()) { why("Đợi đứng vững"); return; }
            List<Nav.Node> nodes = new Nav(mc, null).reachable(feet, 14, 900, System.nanoTime() + 6_000_000L);
            Map<Long, Nav.Node> nmap = new HashMap<>();
            for (Nav.Node n : nodes) nmap.putIfAbsent(n.pos.asLong(), n);
            BlockPos t = new BlockPos(cornerX, feet.getY(), cornerZ);
            if (++descFail > 25 || !travelTo(mc, feet, t, nodes, nmap)) { abort(mc, "không đi tới được góc bắt đầu của tầng (" + cornerX + "," + cornerZ + ") – hãy tắt Freecam/Free Look của Meteor nếu đang bật"); }
            return;
        }
        if (!p.isOnGround()) { why("Đợi rơi xuống"); return; }
        BlockPos under = feet.down();
        if (under.getY() > y1) { abort(mc, "hãy đứng ngay trên mặt trên cùng của vùng (Y=" + y1 + ")"); return; }
        if (!rem.contains(under.asLong())) {
            abort(mc, "không xuống được tầng kế: block dưới chân không đào được hoặc đã bị bỏ qua (Y=" + under.getY() + ")");
            return;
        }
        int br = blockReason(w, under, null, three, true);
        if (!allowedCenter(under, null, three, true) || br != 0) {
            abort(mc, "không xuống được tầng kế: ô dưới chân " + (br == 1 ? "sát rương/redstone" : br == 2 ? "sát nước/lava" : "nằm ngoài vùng"));
            return;
        }
        descFail = 0;
        begin(mc, under, null, new Stand(feet, List.of(), true, null, false, 0), three);
    }

    private static boolean passable(ClientWorld w, BlockPos q) {
        BlockState st = w.getBlockState(q);
        return st.getCollisionShape(w, q).isEmpty() && st.getFluidState().isEmpty();
    }

    /** Đường chữ L từ a tới b (cùng độ cao): -1 = không đi được; ngược lại = số ô nền còn TRỐNG phải đặt block. */
    private static int routeAir(ClientWorld w, BlockPos a, BlockPos b, boolean xFirst) {
        int x = a.getX(), z = a.getZ(), y = b.getY(), air = 0;
        for (int phase = 0; phase < 2; phase++) {
            boolean doX = (phase == 0) == xFirst;
            int target = doX ? b.getX() : b.getZ();
            int cur = doX ? x : z;
            while (cur != target) {
                cur += Integer.signum(target - cur);
                BlockPos q = doX ? new BlockPos(cur, y, z) : new BlockPos(x, y, cur);
                if (!passable(w, q) || !passable(w, q.up())) return -1;
                BlockPos fl = q.down();
                BlockState fs = w.getBlockState(fl);
                boolean solid = !fs.getCollisionShape(w, fl).isEmpty() && fs.getFluidState().isEmpty();
                if (!solid && !fs.isAir()) return -1;
                if (!solid) air++;
            }
            if (doX) x = cur; else z = cur;
        }
        return air;
    }

    /** Cách tới được ô đứng f: đi bộ nếu nằm trong tập ô tới được, nếu không thì đi tới ô gần nhất rồi bắc cầu (tối đa 12 ô). null nếu không được. */
    private static Stand reach(ClientWorld w, List<Nav.Node> nodes, Map<Long, Nav.Node> nmap, BlockPos f, boolean self) {
        Nav.Node tn = nmap.get(f.asLong());
        if (tn != null) return new Stand(f, tn.path(), self, null, false, tn.cost);
        if (!Config.digBridge) return null;
        Nav.Node bn = null;
        int bd = Integer.MAX_VALUE;
        for (Nav.Node n : nodes) {
            if (n.pos.getY() != f.getY()) continue;
            int d = Math.abs(n.pos.getX() - f.getX()) + Math.abs(n.pos.getZ() - f.getZ());
            if (d < bd) { bd = d; bn = n; }
        }
        if (bn == null || bd > 12) return null;
        boolean xf = Math.abs(f.getX() - bn.pos.getX()) >= Math.abs(f.getZ() - bn.pos.getZ());
        int air = routeAir(w, bn.pos, f, xf);
        if (air < 0) { xf = !xf; air = routeAir(w, bn.pos, f, xf); }
        if (air <= 0) return null;                        // đường có nền đặc sẵn thì đi bộ (travel), chỉ bắc cầu khi thật sự có ô trống
        return new Stand(f, bn.path(), self, bn.pos, xf, bn.cost + bd * 3 + 20);
    }

    /**
     * {yaw, pitch} để tâm ngắm trúng block c: self = mặt TRÊN (nhìn xuống, phá mặt phẳng ngang); còn lại = mặt trước hướng người chơi
     * (nhìn ngang, phá mặt phẳng đứng 3x3 vuông góc hướng nhìn). null nếu quá tầm / bị chắn / trúng sai mặt.
     */
    private static float[] aimAt(ClientWorld w, ClientPlayerEntity p, Vec3d eye, BlockPos c, Direction f, boolean three, boolean self) {
        Vec3d pt;
        if (self) {
            double cx = c.getX() + 0.5, cz = c.getZ() + 0.5;
            pt = new Vec3d(cx + MathHelper.clamp(eye.x - cx, -0.35, 0.35), c.getY() + 1.0, cz + MathHelper.clamp(eye.z - cz, -0.35, 0.35));
        } else {
            double cx = c.getX() + 0.5, cy = c.getY() + 0.5, cz = c.getZ() + 0.5;
            double vy = MathHelper.clamp(eye.y - cy, -0.35, 0.35);
            if (f.getAxis() == Direction.Axis.X) {
                pt = new Vec3d(cx - f.getOffsetX() * 0.5, cy + vy, cz + MathHelper.clamp(eye.z - cz, -0.35, 0.35));
            } else {
                pt = new Vec3d(cx + MathHelper.clamp(eye.x - cx, -0.35, 0.35), cy + vy, cz - f.getOffsetZ() * 0.5);
            }
        }
        if (pt.distanceTo(eye) > Config.digReach) return null;
        float[] r = Planner.rot(eye, pt);
        if (Math.abs(eye.x - pt.x) < 1e-3 && Math.abs(eye.z - pt.z) < 1e-3) r[0] = p.getYaw();
        Vec3d end = eye.add(Vec3d.fromPolar(r[1], r[0]).multiply(Config.digReach + 0.5));
        BlockHitResult hr = w.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
        if (hr.getType() != HitResult.Type.BLOCK || !hr.getBlockPos().equals(c)) return null;
        if (three && hr.getSide() != reqSide(f, self)) return null;
        return r;
    }

    private static Direction reqSide(Direction f, boolean self) { return self ? Direction.UP : f.getOpposite(); }

    private static void begin(MinecraftClient mc, BlockPos c, Direction f, Stand s, boolean three) {
        curC = c;
        curF = f;
        stand = s;
        approach = false;
        noStand = 0;
        moveOnly = false;
        snap = new ArrayList<>();
        for (BlockPos q : cells(c, f, three, s.self())) if (rem.contains(q.asLong())) snap.add(q);
        aimTicks = breakTicks = verifyTicks = 0;
        why("");
        if (s.self() || (s.path().isEmpty() && s.bridgeFrom() == null)) { fineMove = false; stage = 0; bGoal = null; setPhase(Phase.AIM); return; }   // đã đứng sẵn tại chỗ
        startMove(mc, s, null);
    }

    /** Chỉ đi tới chỗ đứng s (không đào): dùng khi đi tới cột góc. */
    private static void beginMove(MinecraftClient mc, Stand s, BlockPos goal) {
        curC = null;
        stand = s;
        moveOnly = true;
        why("Đang đi tới " + (goal != null ? goal : s.node()).toShortString());
        startMove(mc, s, goal);
    }

    private static void startMove(MinecraftClient mc, Stand s, BlockPos travelGoal) {
        fineMove = false; moverFallback = false; bTries = 0; stage = 0; bGoal = null;
        BlockPos wt = s.bridgeFrom() != null ? s.bridgeFrom() : s.node();
        BlockPos g = travelGoal != null ? travelGoal : (s.path().size() > 12 ? wt : null);   // đoạn ngắn: Mover của mod; đoạn dài: Baritone
        if (useB && g != null) {
            if (BaritoneLink.goTo(g)) { bGoal = g; bpx = mc.player.getX(); bpz = mc.player.getZ(); }
            else useB = false;
        }
        if (bGoal == null) mover.follow(s.path());
        setPhase(Phase.MOVE);
    }

    // ---------------------------------------------------------------- đi
    private static void moveStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (stage == 1) {                                   // bắc cầu bằng module của mod
            Bridge.R r = Bridge.driveAuto(mc);
            why("Đang bắc cầu tới chỗ đứng (" + Bridge.placed() + " block)");
            if (r == Bridge.R.DONE) { Bridge.endAuto(mc); stage = 0; afterMove(); return; }
            if (r == Bridge.R.FAIL) { String m = Bridge.autoMsg(); Bridge.endAuto(mc); failMove(mc, "Bắc cầu thất bại: " + m); return; }
            if (phaseTicks > 1200) failMove(mc, "bắc cầu quá lâu");
            return;
        }
        if (bGoal != null && !fineMove && !moverFallback) {
            double hx = Math.abs(p.getX() - (bGoal.getX() + 0.5)), hz = Math.abs(p.getZ() - (bGoal.getZ() + 0.5));
            boolean at = hx < 0.6 && hz < 0.6 && Math.abs(p.getY() - bGoal.getY()) < 0.6 && p.isOnGround();
            if (at) { BaritoneLink.cancel(); bGoal = null; walkArrived(mc); return; }
            why((BaritoneLink.busy() ? "Baritone đang đi tới " : "Baritone không đi – đi bộ của mod tới ") + bGoal.toShortString());
            boolean stuck = false;
            if (phaseTicks % 80 == 0) {                          // Baritone báo bận nhưng đứng yên
                stuck = Math.hypot(p.getX() - bpx, p.getZ() - bpz) < 0.4;
                bpx = p.getX(); bpz = p.getZ();
            }
            if ((!BaritoneLink.busy() && phaseTicks > 10) || stuck) {
                BaritoneLink.cancel();
                moverFallback = true;
                mover.follow(stand.path());
                phaseTicks = 0;
            } else if (phaseTicks > 1200) failMove(mc, "đi tới chỗ đứng quá lâu");
            return;
        }
        mover.tick(mc);
        if (mover.arrived()) { mover.stop(mc); walkArrived(mc); return; }
        if (mover.failed() || phaseTicks > 240) failMove(mc, "Không đi tới được " + stand.node().toShortString() + " – chọn chỗ khác");
    }

    /** Đi bộ xong: nếu còn đoạn phải bắc cầu thì chuyển sang bắc cầu, không thì ngắm. */
    private static void walkArrived(MinecraftClient mc) {
        if (fineMove) { fineMove = false; setPhase(Phase.AIM); return; }
        if (stand.bridgeFrom() != null) {
            stage = 1;
            Bridge.startAuto(mc, stand.node(), stand.xFirst());
            setPhase(Phase.MOVE);
            return;
        }
        afterMove();
    }

    /** Tới chỗ đứng: ô đào thì ngắm; còn đi tới cột góc thì quay lại chọn việc kế. */
    private static void afterMove() {
        if (moveOnly) { moveOnly = false; setPhase(Phase.SELECT); }
        else setPhase(Phase.AIM);
    }

    private static void failMove(MinecraftClient mc, String reason) {
        haltMove(mc);
        fineMove = false; stage = 0;
        if (moveOnly) noStand++;
        else if (stand != null && !stand.self()) badStand.add(stand.node().asLong());
        moveOnly = false;
        bGoal = null;
        if (curC != null) fails.merge(curC.asLong(), 1, Integer::sum);
        why(reason);
        approach = false;
        setPhase(Phase.SELECT);
    }

    // ---------------------------------------------------------------- ngắm
    private static void aimStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        boolean three = effectiveThree();
        if (curC == null || !rem.contains(curC.asLong())) { setPhase(Phase.SELECT); return; }
        BlockPos n = stand.node();
        double hx = Math.abs(p.getX() - (n.getX() + 0.5)), hz = Math.abs(p.getZ() - (n.getZ() + 0.5));
        if (hx > 0.45 || hz > 0.45 || p.getY() - n.getY() > 0.3 || p.getY() - n.getY() < -0.3) {   // trượt khỏi chỗ đứng
            if (phaseTicks > 30) { fails.merge(curC.asLong(), 1, Integer::sum); setPhase(Phase.SELECT); return; }
            if (phaseTicks == 1) { mover.follow(List.of(n)); fineMove = true; setPhase(Phase.MOVE); }
            return;
        }
        float[] r = aimAt(w, p, p.getEyePos(), curC, curF, three, stand.self());
        if (r == null) {
            fails.merge(curC.asLong(), 1, Integer::sum);
            why("Không còn ngắm trúng được ô – chọn lại");
            setPhase(Phase.SELECT);
            return;
        }
        aimYaw = r[0]; aimPitch = r[1];
        float dy = MathHelper.wrapDegrees(aimYaw - p.getYaw()), dp = aimPitch - p.getPitch();
        if (Math.abs(dy) <= 1.2f && Math.abs(dp) <= 1.2f) {
            p.setYaw(aimYaw); p.setPitch(aimPitch);
            if (++aimTicks >= 2) {                      // đợi hướng nhìn tới server rồi mới bắt đầu đào
                snap = new ArrayList<>();
                for (BlockPos q : cells(curC, curF, three, stand.self())) if (rem.contains(q.asLong())) snap.add(q);
                breakTicks = 0;
                setPhase(Phase.BREAK);
            }
            return;
        }
        aimTicks = 0;
        p.setYaw(p.getYaw() + MathHelper.clamp(dy, -50f, 50f));
        p.setPitch(MathHelper.clamp(p.getPitch() + MathHelper.clamp(dp, -50f, 50f), -90f, 90f));
    }

    // ---------------------------------------------------------------- đào
    private static void breakStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        boolean three = effectiveThree();
        BlockState st = w.getBlockState(curC);
        if (st.isAir()) { verifyTicks = 0; setPhase(Phase.VERIFY); return; }

        BlockHitResult hr = w.raycast(new RaycastContext(p.getEyePos(), p.getEyePos().add(Vec3d.fromPolar(p.getPitch(), p.getYaw()).multiply(Config.digReach + 0.5)),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
        if (hr.getType() != HitResult.Type.BLOCK || !hr.getBlockPos().equals(curC) || (three && hr.getSide() != reqSide(curF, stand.self()))) {
            aimTicks = 0;
            setPhase(Phase.AIM);
            return;
        }
        float delta = st.calcBlockBreakingDelta(p, w, curC);
        if (delta <= 0f) { failCurrent(mc, "block không đào được bằng cúp này"); return; }
        mc.interactionManager.updateBlockBreakingProgress(curC, hr.getSide());
        p.swingHand(Hand.MAIN_HAND);
        if (++breakTicks > Math.min(600, (int) (3.0f / delta) + 60)) failCurrent(mc, "đào quá lâu không xong");
    }

    private static void failCurrent(MinecraftClient mc, String reason) {
        mc.interactionManager.cancelBlockBreaking();
        int n = fails.merge(curC.asLong(), 1, Integer::sum);
        why("Ô " + curC.getX() + "," + curC.getZ() + ": " + reason + " (lần " + n + ")");
        resumeAt = tick + Math.min(40, 6 * n);
        setPhase(Phase.SELECT);
    }

    // ---------------------------------------------------------------- kiểm tra kết quả
    private static void verifyStep(MinecraftClient mc) {
        ClientWorld w = mc.world;
        boolean three = effectiveThree();
        verifyTicks++;
        int cleared = 0;
        for (BlockPos q : snap) if (!needs(w, q)) cleared++;
        boolean all = cleared == snap.size();
        int wait = 4 + pingTicks(mc) * 2 + 2;
        if (!all && verifyTicks < wait) return;
        boolean centerGone = !needs(w, curC);
        if (!centerGone) { failCurrent(mc, "server từ chối (block bị trả lại)"); return; }

        for (BlockPos q : snap) if (!needs(w, q)) { rem.remove(q.asLong()); doneBlocks++; }
        rate.addLast(new int[]{tick, cleared});
        breaks++;
        fails.remove(curC.asLong());
        badStand.clear();
        why("");

        if (!toolKnown && three && snap.size() >= 5) {   // tự nhận biết cuốc có phá 3x3 thật không
            adBreaks++; adExpected += snap.size(); adCleared += cleared;
            if (adBreaks >= 4) {
                if (adCleared < adBreaks * 1.6) {
                    autoThree = false;
                    pi = 0;
                    say(mc, "§eCuốc này chỉ phá ~1 block mỗi lần§r (" + adCleared + " block / " + adBreaks + " lần) → chuyển sang đào từng block (1x1).");
                } else {
                    toolKnown = true;
                    say(mc, "Đã nhận ra cuốc 3x3: trung bình §b" + String.format(Locale.ROOT, "%.1f", adCleared / (double) adBreaks) + "§r block / lần.");
                }
            }
        }
        int pct = percent();
        if (pct / 10 > lastPct / 10 && pct > 0) { lastPct = pct; say(mc, "Tiến độ §b" + pct + "%§r · còn " + remainingBlocks() + " block."); }
        else if (lastPct < 0) lastPct = pct;

        if (stand != null && stand.self()) { settleTicks = 0; setPhase(Phase.SETTLE); }
        else setPhase(Phase.SELECT);
    }

    private static void settleStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        settleTicks++;
        if ((p.isOnGround() && settleTicks >= 5) || settleTicks > 40) setPhase(Phase.SELECT);
    }

    // ---------------------------------------------------------------- kiểm tra tầng + chuyển tầng
    private static void layerCheckStep(MinecraftClient mc) {
        ClientWorld w = mc.world;
        int wait = Config.digGravel ? 20 + pingTicks(mc) : 5 + pingTicks(mc);
        if (phaseTicks < wait) { why("Chờ block rơi / server cập nhật rồi kiểm tra lại tầng"); return; }
        fillRem(w);                                          // đọc lại thế giới: không sót block, cát/sỏi rơi xuống cũng được tính
        if (rem.isEmpty()) { nextLayer(mc); return; }
        if (replans >= Math.max(1, Config.layerRetries)) {
            skippedTotal += rem.size();
            StringBuilder where = new StringBuilder();
            int shown = 0;
            for (long k : rem) { if (shown++ == 3) break; where.append(" [").append(BlockPos.fromLong(k).toShortString()).append(']'); }
            say(mc, "§eTầng Y=" + layer + ": bỏ qua " + rem.size() + " block không đào được§r (không tới được / bị từ chối), ví dụ:" + where);
            rem.clear();
            nextLayer(mc);
            return;
        }
        replans++;
        boolean three = effectiveThree();
        plan = greedyPlan(w, three);
        pi = 0;
        noStand = 0;
        if (plan.isEmpty()) { skippedTotal += skipped.size(); skipped.clear(); nextLayer(mc); return; }
        why("Còn " + rem.size() + " block sót – đào bù (lần " + replans + ")");
        setPhase(Phase.SELECT);
    }

    private static void nextLayer(MinecraftClient mc) {
        if (!skipped.isEmpty()) {
            skippedTotal += skipped.size();
            say(mc, "Tầng Y=" + layer + ": bỏ " + skipped.size() + " block (rương/redstone/nước/lava gần đó).");
            skipped.clear();
        }
        bandIdx++;
        if (bandIdx >= bandCenters.size()) { finishAll(mc, null); return; }
        startLayer(mc, bandCenters.get(bandIdx));
    }

    private static void finishAll(MinecraftClient mc, String msg) {
        on = false;
        phase = Phase.DONE;
        doneShow = 400;
        haltMove(mc);
        if (bConf) { BaritoneLink.restore(); bConf = false; }
        useB = false;
        AutoEat.reset(mc);
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        long sec = (System.currentTimeMillis() - startMs) / 1000;
        if (msg != null) say(mc, "§e" + msg);
        else say(mc, "§aHOÀN THÀNH§r – đã đào " + doneBlocks + " block trong " + (sec / 60) + " phút " + (sec % 60) + " giây"
                + (skippedCount() > 0 ? ", bỏ qua " + skippedCount() + " block (" + (skipProtected > 0 ? "gần rương/redstone " + skipProtected + " " : "")
                + (skipLiquid > 0 ? "gần nước/lava " + skipLiquid + " " : "") + ")" : "") + ".");
    }

    private Digger() {}
}
