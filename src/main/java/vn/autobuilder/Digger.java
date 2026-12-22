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
 * Cách làm: mỗi lần "bấm" đào 1 block ở tâm ô 3x3, đứng cách tâm >= 2 ô và nhìn xuống (mặt trên) để server phá cả
 * mặt phẳng NGANG 3x3 (1 tầng). Các ô 3x3 xếp kín tầng (chồng nhau khi cần, không lố ra ngoài vùng) và đi theo hình rắn;
 * mỗi ô được đào từ chỗ đứng trên block CHƯA đào của ô kế bên. Ô cuối cùng của tầng đào ngay dưới chân rồi rơi xuống
 * tầng kế. Sau mỗi lần đào luôn kiểm tra lại block trong thế giới (không tin dự đoán của client).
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
    private static List<BlockPos> plan = new ArrayList<>();
    private static int pi, replans;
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

    private record Stand(BlockPos node, List<BlockPos> path, boolean self, BlockPos bridgeFrom, boolean xFirst) {}

    // ================================================================== truy vấn cho HUD / menu / khung vẽ

    public static Phase phase() { return phase; }
    public static String why() { return tick - whyTick < 200 ? why : ""; }
    public static boolean hudVisible() { return on || doneShow > 0; }
    public static int hudLayer() { return layer; }
    public static int layersDone() { return Math.max(0, y1 - layer); }
    public static int layersTotal() { return y1 - y0 + 1; }
    public static int remainingBlocks() { return on || phase == Phase.DONE ? rem.size() + belowTotal : 0; }
    public static int totalBlocks() { return totalStart; }
    public static int layerRemaining() { return rem.size(); }
    public static int skippedCount() { return skippedTotal + skipped.size(); }
    public static double blocksPerSecond() { return bps; }
    public static int[] activeBox() { return on || phase == Phase.DONE ? new int[]{x0, y0, z0, x1, y1, z1} : null; }
    public static BlockPos currentPatch() { return on && (phase == Phase.AIM || phase == Phase.BREAK || phase == Phase.VERIFY) ? curC : null; }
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
        rem.clear(); skipped.clear(); plan = new ArrayList<>(); fails.clear();
        skippedTotal = skipProtected = skipLiquid = skipOther = 0;
        doneBlocks = breaks = 0; adBreaks = adExpected = adCleared = 0; toolKnown = false; autoThree = true;
        bps = 0; rate.clear(); lastPct = -1; doneShow = 0; why = ""; replans = 0; noStand = 0; resumeAt = 0;
        approach = false; fineMove = false; moverFallback = false; stage = 0; bTries = 0; curC = null; stand = null; wasMending = wasEating = lowHp = false;
        startMs = System.currentTimeMillis();
        tick = 0;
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

    private static List<BlockPos> cells(BlockPos c, boolean three) {
        if (!three) return List.of(c);
        List<BlockPos> l = new ArrayList<>(9);
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) l.add(c.add(dx, 0, dz));
        return l;
    }

    /** 0 = đào được; 1 = có rương/redstone trong ô 3x3; 2 = có nước/lava sát bên. */
    private static int blockReason(ClientWorld w, BlockPos c, boolean three) {
        if (Config.digProtect) for (BlockPos q : cells(c, three)) if (protectedAt(w, q)) return 1;
        int r = three ? 2 : 1;
        for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) for (int dy = 0; dy <= 1; dy++) {
            if (!w.getBlockState(c.add(dx, dy, dz)).getFluidState().isEmpty()) return 2;
        }
        return 0;
    }

    private static boolean allowedCenter(BlockPos c, boolean three) {
        if (!three) return c.getX() >= x0 && c.getX() <= x1 && c.getZ() >= z0 && c.getZ() <= z1;
        int ox = Math.max(0, Math.max(x0 - (c.getX() - 1), (c.getX() + 1) - x1));
        int oz = Math.max(0, Math.max(z0 - (c.getZ() - 1), (c.getZ() + 1) - z1));
        return ox <= Config.digOvershoot && oz <= Config.digOvershoot
                && c.getX() >= x0 - 1 && c.getX() <= x1 + 1 && c.getZ() >= z0 - 1 && c.getZ() <= z1 + 1;
    }

    private static int useful(BlockPos c, boolean three) {
        int n = 0;
        for (BlockPos q : cells(c, three)) if (rem.contains(q.asLong())) n++;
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

    private static void noteSkip(int reason) {
        if (reason == 1) skipProtected++; else if (reason == 2) skipLiquid++; else skipOther++;
    }

    /** Tâm thật để cuốc cho ô lưới c: tâm phải là block còn đào được; nếu không thì chọn tâm khác trong 3x3 quanh nó. */
    private static BlockPos resolveCenter(ClientWorld w, BlockPos c, boolean three) {
        if (useful(c, three) == 0) return null;
        if (rem.contains(c.asLong()) && fails.getOrDefault(c.asLong(), 0) < 3 && allowedCenter(c, three) && blockReason(w, c, three) == 0) return c;
        if (!three) return null;
        BlockPos best = null;
        int bu = 0;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            BlockPos a = c.add(dx, 0, dz);
            if (!rem.contains(a.asLong()) || fails.getOrDefault(a.asLong(), 0) >= 3 || !allowedCenter(a, true) || blockReason(w, a, true) != 0) continue;
            int u = useful(a, true);
            if (u > bu) { bu = u; best = a; }
        }
        return best;
    }

    private static List<BlockPos> makePlan(ClientWorld w, boolean three) {
        List<Integer> xs = axis(x0, x1, three), zs = axis(z0, z1, three);
        List<BlockPos> out = new ArrayList<>();
        boolean flip = false;
        for (int z : zs) {
            List<BlockPos> row = new ArrayList<>();
            for (int x : xs) row.add(new BlockPos(x, layer, z));
            if (flip) Collections.reverse(row);
            flip = !flip;
            for (BlockPos c : row) if (useful(c, three) > 0) out.add(c);
        }
        return out;
    }

    /** Kế hoạch bù cho các block còn sót: mỗi block chọn tâm 3x3 tốt nhất (không có thì bỏ qua và ghi lý do). */
    private static List<BlockPos> greedyPlan(ClientWorld w, boolean three) {
        List<BlockPos> list = new ArrayList<>();
        for (long k : rem) list.add(BlockPos.fromLong(k));
        list.sort((a, b) -> a.getZ() != b.getZ() ? Integer.compare(a.getZ(), b.getZ())
                : ((a.getZ() & 1) == 0 ? Integer.compare(a.getX(), b.getX()) : Integer.compare(b.getX(), a.getX())));
        Set<Long> covered = new HashSet<>();
        List<BlockPos> out = new ArrayList<>();
        List<BlockPos> unresolved = new ArrayList<>();
        for (BlockPos r : list) {
            if (covered.contains(r.asLong())) continue;
            BlockPos best = null;
            int bs = 0, wr = 0;
            int span = three ? 1 : 0;
            for (int dx = -span; dx <= span; dx++) for (int dz = -span; dz <= span; dz++) {
                BlockPos c = r.add(dx, 0, dz);
                if (!rem.contains(c.asLong()) || fails.getOrDefault(c.asLong(), 0) >= 3 || !allowedCenter(c, three)) continue;
                int br = blockReason(w, c, three);
                if (br != 0) { wr = br; continue; }
                int sc = 0;
                for (BlockPos q : cells(c, three)) if (rem.contains(q.asLong()) && !covered.contains(q.asLong())) sc++;
                if (sc > bs) { bs = sc; best = c; }
            }
            if (best == null) { unresolved.add(r); covered.add(r.asLong()); noteSkip(wr); continue; }
            out.add(best);
            for (BlockPos q : cells(best, three)) covered.add(q.asLong());
        }
        for (BlockPos r : unresolved) { rem.remove(r.asLong()); skipped.add(r.asLong()); }
        return out;
    }

    private static void fillRem(ClientWorld w) {
        rem.clear();
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++) {
            BlockPos pos = new BlockPos(x, layer, z);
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

    private static void startLayer(MinecraftClient mc, int L) {
        layer = L;
        skipped.clear();
        fails.clear();
        replans = 0;
        belowTotal = 0;
        for (int y = y0; y < L; y++) belowTotal += layerCount[y - y0];
        fillRem(mc.world);
        plan = makePlan(mc.world, effectiveThree());
        pi = 0;
        noStand = 0;
        curC = null; stand = null; approach = false;
        phase = Phase.SELECT;
        say(mc, "Tầng Y=§b" + L + "§r (" + (y1 - L + 1) + "/" + (y1 - y0 + 1) + ") – " + rem.size() + " block.");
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
        int first = y1;
        while (first > y0 && layerCount[first - y0] == 0) first--;   // bỏ qua các tầng đã trống
        startLayer(mc, first);
    }

    // ---------------------------------------------------------------- chọn ô + chỗ đứng
    private static int remainingPatches(ClientWorld w, boolean three) {
        int n = 0;
        for (int k = pi; k < plan.size(); k++) if (useful(plan.get(k), three) > 0) n++;
        return n;
    }

    private static void selectStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        boolean three = effectiveThree();
        while (pi < plan.size() && useful(plan.get(pi), three) == 0) pi++;
        if (pi >= plan.size()) { setPhase(Phase.LAYER_CHECK); return; }
        if (rem.isEmpty()) { setPhase(Phase.LAYER_CHECK); return; }

        BlockPos start = BlockPos.ofFloored(p.getX(), p.getY() + 0.05, p.getZ());
        List<Nav.Node> nodes = new Nav(mc, null).reachable(start, 14, 900, System.nanoTime() + 6_000_000L);
        Map<Long, Nav.Node> nmap = new HashMap<>();
        for (Nav.Node n : nodes) nmap.putIfAbsent(n.pos.asLong(), n);

        boolean last = remainingPatches(w, three) == 1;
        int tried = 0;
        for (int k = pi; k < plan.size() && tried < 10; k++) {
            BlockPos grid = plan.get(k);
            BlockPos c = resolveCenter(w, grid, three);
            if (c == null) continue;
            tried++;
            Stand s = findStand(mc, nodes, nmap, c, three, false);
            if (s == null && last && k == pi) s = findStand(mc, nodes, nmap, c, three, true);
            if (s != null) { begin(mc, c, s, three); return; }
        }

        // không ô nào có chỗ đứng hợp lệ: ghi lỗi ô đầu tiên rồi xét ô kế
        BlockPos gf = plan.get(pi);
        BlockPos tg = resolveCenter(w, gf, three);
        if (tg != null) fails.merge(tg.asLong(), 1, Integer::sum);
        why("Không có chỗ đứng hợp lệ để đào ô " + gf.getX() + "," + gf.getZ() + " (bị chắn phía trên / quá xa nền" + (Config.digBridge ? "" : "; đang tắt bắc cầu") + ")");
        pi++;
    }

    private static boolean passable(ClientWorld w, BlockPos q) {
        BlockState st = w.getBlockState(q);
        return st.getCollisionShape(w, q).isEmpty() && st.getFluidState().isEmpty();
    }

    /** Đi theo đường chữ L từ a tới b (cùng độ cao) có bắc cầu được không: thân/đầu thoáng, nền là block đặc hoặc ô trống đặt được. */
    private static boolean routeOk(ClientWorld w, BlockPos a, BlockPos b, boolean xFirst) {
        int x = a.getX(), z = a.getZ(), y = b.getY();
        for (int phase = 0; phase < 2; phase++) {
            boolean doX = (phase == 0) == xFirst;
            int target = doX ? b.getX() : b.getZ();
            int cur = doX ? x : z;
            while (cur != target) {
                cur += Integer.signum(target - cur);
                BlockPos q = doX ? new BlockPos(cur, y, z) : new BlockPos(x, y, cur);
                if (!passable(w, q) || !passable(w, q.up())) return false;
                BlockPos fl = q.down();
                BlockState fs = w.getBlockState(fl);
                boolean solid = !fs.getCollisionShape(w, fl).isEmpty() && fs.getFluidState().isEmpty();
                if (!solid && !fs.isAir()) return false;
                if (solid && Config.digProtect && (fs.hasBlockEntity() || Nav.redstoneish(fs))) { /* đứng lên được, không phá */ }
            }
            if (doX) x = cur; else z = cur;
        }
        return true;
    }

    /**
     * Chỗ đứng quanh tâm c đủ điều kiện ngắm. Ưu tiên chỗ đi bộ tới được; nếu không có thì chọn chỗ phải BẮC CẦU
     * (đi bộ tới ô gần nhất rồi bắc cầu của mod theo đường chữ L, tối đa 12 ô).
     */
    private static Stand findStand(MinecraftClient mc, List<Nav.Node> nodes, Map<Long, Nav.Node> nmap, BlockPos c, boolean three, boolean self) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        Stand best = null;
        double bestCost = Double.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
            int cd = Math.max(Math.abs(dx), Math.abs(dz));
            if (self) { if (dx != 0 || dz != 0) continue; }
            else if (cd < (three ? 2 : 1)) continue;
            BlockPos f = new BlockPos(c.getX() + dx, layer + 1, c.getZ() + dz);
            if (!passable(w, f) || !passable(w, f.up())) continue;
            BlockPos floor = f.down();
            BlockState fs = w.getBlockState(floor);
            boolean solid = !fs.getCollisionShape(w, floor).isEmpty() && fs.getFluidState().isEmpty();
            if (!solid && !fs.isAir()) continue;
            if (aimAt(w, p, Planner.eyeAt(f), c, three, self) == null) continue;
            Nav.Node tn = nmap.get(f.asLong());
            Stand st;
            double cost;
            if (tn != null) { st = new Stand(f, tn.path(), self, null, false); cost = tn.cost; }
            else if (Config.digBridge) {
                Nav.Node bn = null;
                int bd = Integer.MAX_VALUE;
                for (Nav.Node n : nodes) {
                    if (n.pos.getY() != f.getY()) continue;
                    int d = Math.abs(n.pos.getX() - f.getX()) + Math.abs(n.pos.getZ() - f.getZ());
                    if (d < bd) { bd = d; bn = n; }
                }
                if (bn == null || bd > 12) continue;
                boolean xf = Math.abs(f.getX() - bn.pos.getX()) >= Math.abs(f.getZ() - bn.pos.getZ());
                if (!routeOk(w, bn.pos, f, xf)) { xf = !xf; if (!routeOk(w, bn.pos, f, xf)) continue; }
                st = new Stand(f, bn.path(), self, bn.pos, xf);
                cost = bn.cost + bd * 3 + 20;
            } else continue;
            if (!solid) cost += 8;
            if (cost < bestCost) { bestCost = cost; best = st; }
        }
        return best;
    }

    /** {yaw, pitch} để tâm ngắm trúng mặt TRÊN của block c từ vị trí mắt eye; null nếu quá tầm / bị chắn / cúi chưa đủ sâu. */
    private static float[] aimAt(ClientWorld w, ClientPlayerEntity p, Vec3d eye, BlockPos c, boolean three, boolean self) {
        double cx = c.getX() + 0.5, cz = c.getZ() + 0.5;
        double ox = self ? 0 : MathHelper.clamp(eye.x - cx, -0.35, 0.35);
        double oz = self ? 0 : MathHelper.clamp(eye.z - cz, -0.35, 0.35);
        Vec3d pt = new Vec3d(cx + ox, c.getY() + 1.0, cz + oz);
        if (pt.distanceTo(eye) > Config.digReach) return null;
        float[] r = Planner.rot(eye, pt);
        if (Math.abs(eye.x - pt.x) < 1e-3 && Math.abs(eye.z - pt.z) < 1e-3) r[0] = p.getYaw();
        if (three && r[1] < Config.digMinPitch) return null;
        Vec3d end = eye.add(Vec3d.fromPolar(r[1], r[0]).multiply(Config.digReach + 0.5));
        BlockHitResult hr = w.raycast(new RaycastContext(eye, end, RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p));
        if (hr.getType() != HitResult.Type.BLOCK || !hr.getBlockPos().equals(c)) return null;
        if (three && hr.getSide() != Direction.UP) return null;
        return r;
    }

    private static void begin(MinecraftClient mc, BlockPos c, Stand s, boolean three) {
        curC = c;
        stand = s;
        approach = false;
        noStand = 0;
        snap = new ArrayList<>();
        for (BlockPos q : cells(c, three)) if (rem.contains(q.asLong())) snap.add(q);
        fineMove = false; moverFallback = false; bTries = 0; stage = 0;
        BlockPos wt = s.bridgeFrom() != null ? s.bridgeFrom() : s.node();
        if (useB) {
            if (!BaritoneLink.goTo(wt)) { useB = false; mover.follow(s.path()); }
        } else mover.follow(s.path());
        aimTicks = breakTicks = verifyTicks = 0;
        why("");
        setPhase(Phase.MOVE);
    }

    // ---------------------------------------------------------------- đi
    private static void moveStep(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (stage == 1) {                                   // bắc cầu bằng module của mod
            Bridge.R r = Bridge.driveAuto(mc);
            why("Đang bắc cầu tới chỗ đứng (" + Bridge.placed() + " block)");
            if (r == Bridge.R.DONE) { Bridge.endAuto(mc); stage = 0; setPhase(Phase.AIM); return; }
            if (r == Bridge.R.FAIL) { String m = Bridge.autoMsg(); Bridge.endAuto(mc); failMove(mc, "Bắc cầu thất bại: " + m); return; }
            if (phaseTicks > 1200) failMove(mc, "bắc cầu quá lâu");
            return;
        }
        BlockPos wt = fineMove ? stand.node() : (stand.bridgeFrom() != null ? stand.bridgeFrom() : stand.node());
        if (useB && !fineMove && !moverFallback) {
            double hx = Math.abs(p.getX() - (wt.getX() + 0.5)), hz = Math.abs(p.getZ() - (wt.getZ() + 0.5));
            boolean at = hx < 0.6 && hz < 0.6 && Math.abs(p.getY() - wt.getY()) < 0.6 && p.isOnGround();
            if (at) { BaritoneLink.cancel(); walkArrived(mc); return; }
            why(BaritoneLink.busy() ? "Baritone đang đi tới chỗ đứng" : "Baritone không đi – chuyển sang đi bộ của mod");
            if (!BaritoneLink.busy() && phaseTicks > 10) {   // Baritone không chạy: tự đi bằng đường của mod
                BaritoneLink.cancel();
                moverFallback = true;
                mover.follow(stand.path());
                phaseTicks = 0;
            } else if (phaseTicks > 600) failMove(mc, "đi tới chỗ đứng quá lâu");
            return;
        }
        mover.tick(mc);
        if (mover.arrived()) { mover.stop(mc); walkArrived(mc); return; }
        if (mover.failed() || phaseTicks > 240) failMove(mc, "Không đi tới được chỗ đứng – chọn lại");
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
        setPhase(Phase.AIM);
    }

    private static void failMove(MinecraftClient mc, String reason) {
        haltMove(mc);
        fineMove = false; stage = 0;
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
        float[] r = aimAt(w, p, p.getEyePos(), curC, three, stand.self());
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
                for (BlockPos q : cells(curC, three)) if (rem.contains(q.asLong())) snap.add(q);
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
        if (hr.getType() != HitResult.Type.BLOCK || !hr.getBlockPos().equals(curC) || (three && hr.getSide() != Direction.UP)) {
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
        why("");

        if (!toolKnown && three && snap.size() >= 5) {   // tự nhận biết cuốc có phá 3x3 thật không
            adBreaks++; adExpected += snap.size(); adCleared += cleared;
            if (adBreaks >= 4) {
                if (adCleared < adBreaks * 1.6) {
                    autoThree = false;
                    plan = makePlan(w, false);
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
            say(mc, "§eTầng Y=" + layer + ": bỏ qua " + rem.size() + " block không đào được§r (không tới được / bị từ chối).");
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
        int next = layer - 1;
        while (next >= y0 && layerCount[next - y0] == 0 && countLayer(mc.world, next) == 0) next--;   // tầng trống thì nhảy qua
        if (next < y0) { finishAll(mc, null); return; }
        startLayer(mc, next);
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
