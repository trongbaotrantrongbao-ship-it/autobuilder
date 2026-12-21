package vn.autobuilder;

import fi.dy.masa.litematica.world.SchematicWorldHandler;
import fi.dy.masa.litematica.world.WorldSchematic;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.enums.SlabType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.Registries;
import net.minecraft.state.property.Properties;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.util.*;

/**
 * Bộ điều khiển chính. Mỗi block là 1 "nhiệm vụ" chạy theo các pha:
 *   PLAN (lập kế hoạch) -> MOVE (đi tới chỗ đứng) -> AIM (quay đầu nhìn vào điểm bấm) -> bấm -> VERIFY (kiểm tra đã đặt chưa).
 * Nếu chưa đặt được: ghi nhớ cách đã thử hỏng và tự tìm cách khác (mặt/điểm bấm khác, chỗ đứng khác,
 * giàn giáo làm điểm tựa, hoặc dựng cột để leo lên).
 */
public final class Builder {

    public final Scanner scanner = new Scanner();
    public final Quoter quoter = new Quoter();
    public final AuctionBuyer buyer = new AuctionBuyer();
    public final Mover mover = new Mover();

    public BlockPos focus;

    private enum Kind { PLACE, CLICK, BUCKET, WATER }
    private enum Phase { PLAN, MOVE, AIM, VERIFY, PILLAR }

    private static final class Task {
        Kind kind;
        BlockPos pos;
        BlockState want;
        Item item;
        boolean scaffold;
        int depth;
        Direction needFace;
        Phase phase = Phase.PLAN;
        Planner.Found found;
        Planner.Plan last;
        final Set<String> banned = new HashSet<>();
        int fails, replans, planWait, waitUntil;
        boolean climbed;
        int standTicks, advances, chain;
        Nav.Node hub;
        int deadline;
        int aimSettle;
        BlockState before;
        Planner.Approach ap;
        // cột leo
        BlockPos pBase;
        int pH, pK, pStage, pStart;
    }

    private boolean enabled, approved, quoteWhenScanned, cleaningUp, cleanFinal;
    private int cleanedForLayer = Integer.MIN_VALUE;

    // đặt nhanh: block vừa đặt, chờ server xác nhận
    private final Map<BlockPos, Integer> recent = new HashMap<>();
    private final Map<BlockPos, String> recentKey = new HashMap<>();
    private final Map<BlockPos, Integer> fastFails = new HashMap<>();
    private final Map<BlockPos, Set<String>> fastBanned = new HashMap<>();
    // block bị bỏ qua vì thiếu đồ -> nhặt được đồ thì tự làm lại
    private final Map<Item, Set<BlockPos>> skippedPos = new HashMap<>();

    // thoát khi bị kẹt
    private boolean escaping, escWalking;
    private List<Nav.RStep> escape;
    private int escIdx, escDeadline, escFails, escapeCount;

    // tiến độ
    private final Set<BlockPos> placedPos = new HashSet<>();
    private int workTotal, pendingNow, lastPct;

    // sửa block sai (bền bỉ: nhớ cách đã hỏng, đổi cách, thử lại cuối cùng)
    private final Map<BlockPos, Integer> fixTries = new HashMap<>();      // số lần block do MÌNH đặt ra bị sai
    private final Map<BlockPos, Integer> digFails = new HashMap<>();      // số lần không đào tới / không đào được block sai
    private final Map<BlockPos, Integer> digDone = new HashMap<>();       // số lần đào bỏ block sai ở ô này (chống vòng lặp nếu server hoàn lại block)
    private final Map<BlockPos, String> lastKey = new HashMap<>();        // cách đặt gần nhất của từng ô
    private final Map<BlockPos, Set<String>> badKeys = new HashMap<>();   // cách đặt đã cho ra block sai/không đặt được -> cấm cho ô này
    private final Set<BlockPos> strictReal = new HashSet<>();             // ô từng sai >= 2 lần: chỉ đặt bằng hướng nhìn thật, đường chậm
    private final Set<BlockPos> wrongDig = new HashSet<>();               // block sai đang chờ đào
    private final Set<BlockPos> giveUp = new LinkedHashSet<>();           // ô bỏ cuộc -> thử lại lần cuối khi xây xong
    private int reviveRounds;
    private boolean idleWait, endChecked, waitFinal, finished;
    private static final int FIX_MAX = 6, DIG_MAX = 4;

    // đầu xoay theo block vừa đặt
    private Vec3d lookPoint;
    private int lookUntil, lookStamp = -1;
    private Set<BlockPos> prevPlace = new HashSet<>();
    private double rejectScore;
    private boolean layerCheckPending;
    private double tokens = 2;
    private final List<BlockPos> lastNewly = new ArrayList<>();
    private int layerCheckedFor = Integer.MIN_VALUE;
    private List<Cand> lastCollect;
    private int lastCollectTick = -1;
    private long tSlowAt;

    // chống kẹt
    private boolean wandering;
    private int lastPlaced = -1, lastProgress, nextBurstTick;
    private Vec3d lastPos = Vec3d.ZERO;

    // rương
    private final Set<Item> chestTried = new HashSet<>();
    private Item chestItem;
    private boolean chestWasBusy;

    private double budgetCap, spentAtStart;
    private int tick, rescanIn, nextActionTick;

    // thứ tự xây theo tầng
    private final Set<BlockPos> deferred = new HashSet<>();   // block lỗi, thử lại sau khi xong phần còn lại của tầng
    private int curLayer = Integer.MIN_VALUE, layerLeft, layerRound;
    private int sweepMinZ, sweepMaxZ;
    private boolean sweepZFlip, sweepXFlip;
    private float refYaw;
    private final Random rng = new Random();

    private List<BlockPos> targets = new ArrayList<>();
    private final Map<BlockPos, Integer> targetFails = new HashMap<>();
    private final Set<BlockPos> blacklist = new HashSet<>();
    private final Set<BlockPos> badSpots = new HashSet<>();
    private final LinkedHashSet<BlockPos> scaffolds = new LinkedHashSet<>();
    private final Deque<Task> stack = new ArrayDeque<>();
    private final Map<Item, Integer> buyTries = new HashMap<>();
    private final Set<Item> unobtainable = new HashSet<>();
    private final Map<Item, Integer> skippedByItem = new LinkedHashMap<>(); // vị trí bị bỏ qua vì thiếu món này

    // dọn giàn giáo
    private BlockPos cleanTarget;
    private Planner.Found cleanFound;
    private int cleanDeadline;

    public Builder() { Planner.scaffoldCells = scaffolds; Planner.realOnly = strictReal; Planner.placedSupport = placedPos; Planner.unconfirmed = recent.keySet(); }

    // ---- ALICE: dữ liệu cho bảng HUD, tạm dừng, đếm tốc độ
    public boolean paused;
    private int placeCount, lastHudCount, lastHudTick, layerTotal, hudTick;
    private double bps;
    private net.minecraft.world.World supW;
    private final Map<BlockPos, Boolean> supMemo = new HashMap<>();
    private int supTick = -1;

    public record HudMat(Item item, String name, int need, int have, int missing) {}

    public static final class HudData {
        public volatile boolean visible;
        public volatile String why = "", diag = "", state = "IDLE", name = "-", region = "-", scan = "-", eat = "-";
        public volatile int total, done, pct, layer = Integer.MIN_VALUE, layerTotal, layerLeft, invUsed, glass, fps, missTypes;
        public volatile double bps;
        public volatile List<HudMat> mats = List.of();
    }

    public final HudData hud = new HudData();

    public void setPaused(MinecraftClient mc, boolean p) {
        if (!enabled || p == paused) return;
        paused = p;
        if (p) { mover.stop(mc); if (sneakHeld) { mc.options.sneakKey.setPressed(false); sneakHeld = false; } mc.options.jumpKey.setPressed(false); }
        Util.chat(mc, p ? "§eTẠM DỪNG§r – bấm lại để tiếp tục (tiến độ vẫn giữ nguyên)." : "§aTIẾP TỤC XÂY§r.");
    }

    // ---- Module PRINTER: đứng yên, tự đặt MỌI block ảo trong tầm (đúng 100% state, đầu xoay theo từng block), bạn tự đi
    public boolean printerOn;
    private int printerNext, printerPlaced, printerStatTick;
    private String printerInfo = "";
    /** Ô chưa có cách đặt từ chỗ đứng này (khuất / chạm người...): thử lại sau vài tick, không tính lại mỗi lượt. */
    private final Map<BlockPos, Integer> printSkip = new HashMap<>();
    private int pInRange, pNoItem, pNoHotbar, pNoSup, pNoPlan, pFailed, pWait;
    private String pMiss = "", pMissHot = "";

    public void setPrinter(MinecraftClient mc, boolean on) {
        if (on == printerOn) return;
        if (on) {
            if (SchematicWorldHandler.getSchematicWorld() == null) { Util.chat(mc, "§eChưa nạp schematic trong Litematica."); return; }
            if (enabled) setEnabled(mc, false);
            printerOn = true;
            zones = false; road = false; strips = false;
            recent.clear(); recentKey.clear(); fastFails.clear(); fastBanned.clear(); strictReal.clear(); printSkip.clear();
            lastCollectTick = -1; placedPos.clear(); cleaningUp = false; escaping = false; wandering = false; printerPlaced = 0; printerNext = 0; lookPoint = null; mover.stop(mc);
            Spoofer.cancel();
            PrinterBridge.apply(false);                 // Printer ngoài (nếu có) tắt đi để không đặt trùng
            Util.chat(mc, "§aPRINTER BẬT§r – đứng yên, tự đặt mọi block ảo trong " + String.format("%.1f", Config.printerRange)
                    + " block quanh bạn, đúng state (hướng nhìn ảo kiểu EasyRedstone, không cần xoay đầu hay đi). Bạn tự đi tới chỗ cần xây.");
        } else {
            printerOn = false;
            Spoofer.cancel();
            lookPoint = null;
            mover.lockYaw = false;
            Util.chat(mc, "§cPRINTER TẮT§r (đã đặt " + printerPlaced + " block).");
        }
    }

    private List<Cand> collectAura(MinecraftClient mc, WorldSchematic sw) {
        supW = mc.world;
        ClientWorld w = mc.world;
        Vec3d eye = mc.player.getEyePos();
        double lim = Math.min(Config.printerRange, Config.reach) + 0.9;
        int r = (int) Math.ceil(lim);
        BlockPos base = BlockPos.ofFloored(eye);
        BlockPos.Mutable m = new BlockPos.Mutable();
        List<Cand> out = new ArrayList<>();
        int inRange = 0, noSup = 0, noItem = 0, noHot = 0;
        Set<String> miss = new LinkedHashSet<>(), missHot = new LinkedHashSet<>();
        for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
            m.set(base.getX() + dx, base.getY() + dy, base.getZ() + dz);
            if (Vec3d.ofCenter(m).squaredDistanceTo(eye) > lim * lim) continue;
            BlockState schem = sw.getBlockState(m);
            if (schem.isAir()) continue;
            if (StateDiff.diff(w.getBlockState(m), schem) != StateDiff.Act.PLACE) continue;   // chỉ đặt vào ô trống; không đào / sửa block sai
            inRange++;
            Item it = itemOf(sw, m, schem);
            if (it == Items.AIR || Util.count(mc.player, it) <= 0) {
                noItem++;
                if (miss.size() < 3) miss.add(it == Items.AIR ? "?" : Util.englishName(it));
                continue;
            }
            if (!hotbarHas(mc.player, it)) {              // có trong túi nhưng không nằm trên hotbar: Printer chỉ đặt món đang ở hotbar
                noHot++;
                if (missHot.size() < 3) missHot.add(Util.englishName(it));
                continue;
            }
            Cand c = new Cand(m.toImmutable(), StateDiff.Act.PLACE, 0);
            if (!supported(c)) { noSup++; continue; }     // luôn cần điểm tựa thật
            out.add(c);
        }
        pInRange = inRange; pNoItem = noItem; pNoHotbar = noHot; pNoSup = noSup;
        pMiss = String.join(", ", miss); pMissHot = String.join(", ", missHot);
        return out;
    }

    private void printerTick(MinecraftClient mc, WorldSchematic sw) {
        if (sw == null || mc.currentScreen != null || mc.player == null) return;
        tick++;
        detectSetback(mc);
        lookPoint = null; mover.lockYaw = false;      // Printer dùng hướng ảo: KHÔNG bao giờ xoay camera của bạn (xoay đầu mỗi lần đặt là nguyên nhân giật)
        verifyRecent(mc, sw);
        if (tick % 200 == 0) fastFails.clear();
        if (printSkip.size() > 4000) printSkip.clear();
        if (!Spoofer.busy() && tick >= printerNext && tick >= burstPauseUntil) {   // đang chờ gói mang hướng ảo đi thì chưa xếp lượt mới
            int n = printerBurst(mc, sw);
            printerNext = tick + Math.max(0, Config.printerDelay) + (printerIdle ? 4 : 0);
            if (n > 0) lastCollectTick = -1;
        }
        printerPlaced = placedPos.size();
        if (Config.printerStatus && tick - printerStatTick >= 10) {
            printerStatTick = tick;
            Util.status(mc, "PRINTER · đã đặt " + printerPlaced + " · " + printerInfo);
        }
    }

    /**
     * Printer đứng yên, KHÔNG cần đi hay xoay đầu: mỗi lượt chọn 1 hướng nhìn "ảo" (kiểu EasyRedstone, đi cùng gói di chuyển của game)
     * rồi bấm đặt liền nhiều block ra đúng state với hướng đó. Block nào cần hướng khác thì lượt sau dùng hướng khác.
     * Ô nào không đặt được thì ghi rõ lý do lên status (thiếu đồ / ngoài hotbar / chưa có tựa / không có cách đặt / server từ chối).
     */
    private int printerBurst(MinecraftClient mc, WorldSchematic sw) {
        ClientPlayerEntity p = mc.player;
        List<Cand> cands = collect(mc, sw);
        if (cands == null) return 0;
        Vec3d eye = p.getEyePos(), feet = Util.pos(p);

        rejectScore *= 0.97;
        boolean calm = tick < calmUntil;       // vừa bị server kéo lại: đặt từng block một, thưa ra
        int max = calm ? 1 : Math.max(1, Math.min(Config.placePerTick, Config.placePerTick - (int) rejectScore));
        if (Config.blocksPerSecond < 60) max = Math.min(max, (int) Math.floor(Math.max(0, tokens)));
        int wait = pingTicks(mc);              // mạng chậm thì chờ server lâu hơn, không đặt đè lên ô đang chờ (đặt rồi bị trả lại = block chớp)

        pNoPlan = 0; pFailed = 0; pWait = 0;
        List<Cand> todo = new ArrayList<>();
        for (Cand c : cands) {
            if (recent.containsKey(c.pos())) { pWait++; continue; }                       // vừa đặt, đang chờ server xác nhận
            if (fastFails.getOrDefault(c.pos(), 0) >= 4) { pFailed++; continue; }           // server từ chối nhiều lần (xóa sau mỗi 10 giây)
            Integer sk = printSkip.get(c.pos());
            if (sk != null && sk > tick) { pNoPlan++; continue; }
            todo.add(c);
        }
        todo.sort(this::order);

        int placed = 0, solves = 0;
        float[] dir = null;                 // hướng ảo của lượt này (theo ô đầu tiên đặt được)
        boolean realDir = false;            // hướng này chính là hướng nhìn thẳng tới điểm bấm (không phải hướng ảo)
        long t0 = System.nanoTime();
        Planner.quick = true;               // chỉ cần 1 cách đặt đúng state, không dò hết mọi mặt/hướng (nhẹ hơn nhiều trên điện thoại)
        try {
            if (max >= 1) {
                for (Cand c : todo) {
                    if (placed >= max || solves >= 10 || System.nanoTime() - t0 > 3_000_000L) break;   // mỗi lượt tối đa ~3ms: không làm khựng khung hình
                    BlockState schem = fastItemCheck(mc, sw, c);
                    if (schem == null) continue;
                    Item item = itemOf(sw, c.pos(), schem);
                    if (!hotbarHas(p, item)) continue;
                    solves++;
                    Planner.Plan pl = Planner.solvePlace(mc, eye, feet, c.pos(), schem, item, Set.of(),
                            fastBanned.getOrDefault(c.pos(), Set.of()), dir);
                    if (pl == null) {
                        if (dir == null) { printSkip.put(c.pos(), tick + 10); pNoPlan++; }   // ô đầu lượt mà không có cách nào: nghỉ 10 tick rồi thử lại
                        continue;                                                              // còn lại: chắc chỉ khác hướng, lượt sau thử
                    }
                    if (dir == null) {
                        dir = new float[]{pl.yaw(), pl.pitch()};
                        realDir = !Planner.isSpoofed(pl);
                        Spoofer.arm(dir[0], dir[1]);
                    } else if (realDir) {
                        // hướng của lượt là hướng nhìn thật tới 1 điểm: chỉ gộp thêm ô nằm gần hướng đó (giống người chơi lướt tâm), không bắn hướng lạ
                        float[] rr = Planner.rot(eye, pl.hit());
                        if (Math.abs(MathHelper.wrapDegrees(rr[0] - dir[0])) > 35f || Math.abs(rr[1] - dir[1]) > 35f) continue;
                    }
                    Spoofer.add(new BlockHitResult(pl.hit(), pl.face(), pl.clicked(), false), item);
                    noteFast(c.pos(), pl, false, wait);   // chờ xác nhận (cấm dùng làm điểm tựa trong cùng lượt); KHÔNG xoay camera
                    placed++;
                }
            }
        } finally {
            Planner.quick = false;
        }
        tokens -= placed;
        printerIdle = placed == 0 && todo.isEmpty();     // không có việc: quét thưa ra, đỡ tốn CPU

        StringBuilder sb = new StringBuilder();
        sb.append(pInRange == 0 ? "không có block ảo cần đặt trong tầm" : pInRange + " ô trong tầm");
        if (pNoItem > 0) sb.append(" · thiếu đồ ").append(pNoItem).append(" (").append(pMiss).append(")");
        if (pNoHotbar > 0) sb.append(" · ngoài hotbar ").append(pNoHotbar).append(" (").append(pMissHot).append(")");
        if (pNoSup > 0) sb.append(" · chưa có điểm tựa ").append(pNoSup);
        if (pNoPlan > 0) sb.append(" · không có cách đặt ").append(pNoPlan);
        if (pFailed > 0) sb.append(" · server từ chối ").append(pFailed);
        if (pWait > 0) sb.append(" · chờ ").append(pWait);
        printerInfo = sb.toString();
        return placed;
    }

    private void markPlaced(BlockPos p) { if (placedPos.add(p)) placeCount++; }

    private int calmUntil;
    private boolean printerIdle;

    /** Độ trễ tới server (tick), để biết chờ xác nhận bao lâu mới kết luận là bị từ chối. */
    private int pingTicks(MinecraftClient mc) {
        try {
            var h = mc.getNetworkHandler();
            var e = h == null || mc.player == null ? null : h.getPlayerListEntry(mc.player.getUuid());
            return e == null ? 0 : Math.min(20, e.getLatency() / 50);
        } catch (Throwable t) { return 0; }
    }

    /** Cập nhật dữ liệu bảng HUD (nhẹ: tính mỗi 10 tick; danh sách vật liệu mỗi 40 tick). */
    private void refreshHud(MinecraftClient mc) {
        HudData h = hud;
        if (mc.player == null) return;
        boolean scanning = scanner.st == Scanner.St.RUNNING;
        h.visible = enabled || scanning;
        if (!h.visible) return;
        if (++hudTick % 10 != 1) return;
        h.state = !enabled ? "SCANNING" : paused ? "PAUSED" : (finished ? "COMPLETED" : "BUILDING");
        h.name = Region.schematicName().isEmpty() ? "-" : Region.schematicName();
        h.total = workTotal; h.done = Math.max(0, workTotal - pendingNow); h.pct = percent();
        h.layer = curLayer; h.layerLeft = layerLeft;
        layerTotal = Math.max(layerTotal, layerLeft);
        h.layerTotal = layerTotal; h.glass = scaffolds.size(); h.fps = mc.getCurrentFps();
        int used = 0;
        for (ItemStack s : mc.player.getInventory().getMainStacks()) if (!s.isEmpty()) used++;
        h.invUsed = used;
        h.scan = scanning ? "đang quét " + (int) (scanner.progress() * 100) + "%" : scanner.st == Scanner.St.DONE ? "xong · " + scanner.found.size() + " vị trí" : "chưa quét";
        h.eat = AutoEat.status();
        h.why = tick - whyTick < 300 ? whyText : "";
        h.diag = diag + (stack.isEmpty() ? "" : " · " + stack.peek().phase.name().toLowerCase());
        int[] b = scanner.bounds;
        if (b != null && curLayer != Integer.MIN_VALUE) {
            int height = b[4] - b[1] + 1, rel = curLayer - b[1];
            h.region = finished ? "Hoàn thiện" : rel == 0 ? "Nền móng" : rel >= height - Math.max(1, height / 6) ? "Mái" : "Thân (" + (rel + 1) + "/" + height + ")";
        } else h.region = finished ? "Hoàn thiện" : "-";
        if (zones && !finished && lastCollect != null) {
            int mz = Integer.MAX_VALUE;
            for (Cand c : lastCollect) mz = Math.min(mz, zoneRank(c.pos()));
            if (mz != Integer.MAX_VALUE) { zoneNow = mz; h.region = strips ? "Hàng " + (mz + 1) + "/" + stN + " (rộng " + roadW + ")" : "Khu " + (mz + 1) + "/" + (zNx * zNz) + " (9x9)"; }
        }
        if (road && !strips && !finished) h.region = "Đường " + roadW + "x" + roadL + " · đứng ô " + (roadW <= 9 ? (roadW + 1) / 2 : 5);
        int dt = tick - lastHudTick;
        if (dt >= 20) { bps = (placeCount - lastHudCount) * 20.0 / dt; lastHudCount = placeCount; lastHudTick = tick; }
        h.bps = bps;
        if (hudTick % 4 == 1 && scanner.st == Scanner.St.DONE) {
            List<HudMat> list = new ArrayList<>();
            int types = 0;
            for (Map.Entry<Item, Integer> e : scanner.required.entrySet()) {
                int have = Util.count(mc.player, e.getKey());
                int miss = Math.max(0, e.getValue() - have);
                if (miss > 0) { types++; list.add(new HudMat(e.getKey(), Util.englishName(e.getKey()), e.getValue(), have, miss)); }
            }
            list.sort((x, y) -> Integer.compare(y.missing(), x.missing()));
            h.mats = list; h.missTypes = types;
        }
    }

    public boolean isEnabled() { return enabled; }
    public boolean isApproved() { return approved; }
    public double budgetCap() { return budgetCap; }
    public double spentSinceStart() { return buyer.spent - spentAtStart; }
    public int remaining() { return targets.size(); }
    public int skipped() { return blacklist.size(); }
    public int placed() { return placedPos.size(); }
    public int workTotal() { return workTotal; }
    public int percent() { return workTotal <= 0 ? 0 : Math.max(0, Math.min(100, (int) ((workTotal - pendingNow) * 100L / workTotal))); }
    public boolean hasLayer() { return enabled && curLayer != Integer.MIN_VALUE; }
    public int layerY() { return curLayer; }
    public int layerLeft() { return layerLeft; }

    // ------------------------------------------------------------------ điều khiển

    public void requestScan(MinecraftClient mc) {
        if (scanner.st != Scanner.St.RUNNING) scanner.start(mc);
    }

    public Map<Item, Integer> missing(MinecraftClient mc) {
        Map<Item, Integer> out = new LinkedHashMap<>();
        for (Map.Entry<Item, Integer> e : scanner.required.entrySet()) {
            int need = e.getValue() - Util.count(mc.player, e.getKey())
                    - (Config.useChests ? AutoBuilderMod.CHESTS.total(mc, e.getKey()) : 0);
            if (need > 0) out.put(e.getKey(), need);
        }
        return out;
    }

    public void requestQuote(MinecraftClient mc) {
        if (enabled) return;
        quoter.reset();
        approved = false;
        if (scanner.st == Scanner.St.DONE) quoter.start(mc, scanner.required);
        else { quoteWhenScanned = true; requestScan(mc); }
    }

    public String tryStart(MinecraftClient mc, boolean viaQuote) {
        if (enabled) return null;
        if (SchematicWorldHandler.getSchematicWorld() == null) return "Chưa nạp schematic trong Litematica.";
        if (scanner.st != Scanner.St.DONE) { requestScan(mc); return "Đang quét block ảo, hãy bấm lại sau vài giây."; }
        Map<Item, Integer> miss = missing(mc);
        if (!miss.isEmpty() && !(viaQuote && quoter.st == Quoter.St.DONE))
            return "Còn thiếu " + miss.size() + " loại vật phẩm – mở tab Báo giá, kiểm tra giá rồi bấm Đồng ý.";
        approved = true;
        budgetCap = (quoter.st == Quoter.St.DONE ? quoter.total * Config.budgetFactor : 0) + 100_000;
        spentAtStart = buyer.spent;
        setEnabled(mc, true);
        return null;
    }

    /** Xây luôn: dùng đồ trong kho/rương; thiếu thì tự mua qua /ah (nếu bật), không cần báo giá hay đồng ý. */
    public String startBuild(MinecraftClient mc) {
        if (enabled) return null;
        if (SchematicWorldHandler.getSchematicWorld() == null) return "Chưa nạp schematic trong Litematica.";
        if (scanner.st != Scanner.St.DONE) { requestScan(mc); return "Đang quét block ảo, hãy bấm lại sau vài giây."; }
        approved = Config.autoBuy;
        budgetCap = Config.autoBuy ? 1e15 : 0;
        spentAtStart = buyer.spent;
        setEnabled(mc, true);
        return null;
    }

    /** Xây ngay bằng đồ có sẵn trong kho: không báo giá, không mua. Món nào thiếu thì bỏ qua vị trí cần nó. */
    public String startWithInventory(MinecraftClient mc) {
        if (enabled) return null;
        if (SchematicWorldHandler.getSchematicWorld() == null) return "Chưa nạp schematic trong Litematica.";
        if (scanner.st != Scanner.St.DONE) { requestScan(mc); return "Đang quét block ảo, hãy bấm lại sau vài giây."; }
        approved = false;
        budgetCap = 0;
        spentAtStart = buyer.spent;
        setEnabled(mc, true);
        return null;
    }

    public void setEnabled(MinecraftClient mc, boolean on) {
        if (on == enabled) return;
        if (on && printerOn) setPrinter(mc, false);
        enabled = on;
        if (on) {
            targets = new ArrayList<>(scanner.found);
            targetFails.clear(); blacklist.clear(); badSpots.clear(); stack.clear();
            buyTries.clear(); unobtainable.clear(); skippedByItem.clear(); rescanIn = 100; cleaningUp = false; cleanTarget = null;
            deferred.clear(); curLayer = Integer.MIN_VALUE; layerLeft = 0; layerRound = 0; restockItem = null; restockBusy = false;
            skippedPos.clear(); recent.clear(); recentKey.clear(); fastFails.clear(); fastBanned.clear(); hubBad.clear(); explained.clear(); unsupportedSkips = 0; hubNext = 0; escaping = false; escapeCount = 0; cleanFinal = false; cleanedForLayer = Integer.MIN_VALUE;
            refYaw = mc.player.getYaw(); layerCheckPending = false; layerCheckedFor = Integer.MIN_VALUE; lastCollectTick = -1; Planner.workBox = null;
            placedPos.clear(); fixTries.clear(); chestTried.clear(); wandering = false; lastPlaced = -1; lastProgress = tick;
            digFails.clear(); digDone.clear(); lastKey.clear(); badKeys.clear(); strictReal.clear(); wrongDig.clear(); giveUp.clear();
            PrinterBridge.apply(true); reviveRounds = 0; finished = false; idleWait = false; endChecked = false; waitFinal = false; lookPoint = null; mover.lockYaw = false;
            workTotal = Math.max(1, targets.size()); pendingNow = targets.size(); lastPct = 0;
            paused = false; placeCount = 0; lastHudCount = 0; lastHudTick = tick; layerTotal = 0; bps = 0;
            Util.chat(mc, "§aBẮT ĐẦU XÂY§r – " + targets.size() + " vị trí, từng tầng từ dưới lên"
                    + (approved ? "." : " (chỉ dùng đồ có sẵn trong kho)."));
        } else {
            paused = false;
            AutoEat.reset(mc);
            buyer.cancel(mc);
            AutoBuilderMod.CHESTS.cancel(mc);
            wandering = false;
            PrinterBridge.apply(false);
            if (sneakHeld) { mc.options.sneakKey.setPressed(false); sneakHeld = false; }
            lookPoint = null;
            mover.lockYaw = false;
            mover.stop(mc);
            mc.options.jumpKey.setPressed(false);
            stack.clear();
            focus = null;
            escaping = false;
            cleaningUp = false;
            curLayer = Integer.MIN_VALUE;
            Util.chat(mc, "§cĐÃ DỪNG§r.");
        }
    }

    public String statusText() {
        return "enabled=" + enabled + (hasLayer() ? ", tầng Y=" + curLayer + " còn " + layerLeft : "") + ", còn " + targets.size() + " vị trí (bỏ qua " + blacklist.size()
                + "), giàn giáo " + scaffolds.size();
    }

    // ------------------------------------------------------------------ tick

    public void onTick(MinecraftClient mc) {
        long t0 = System.nanoTime();
        onTick0(mc);
        refreshHud(mc);
        long ms = (System.nanoTime() - t0) / 1_000_000L;
        if (enabled && ms > 250 && tick - tSlowAt > 200) {     // chẩn đoán FPS: báo khi 1 tick của mod quá nặng
            tSlowAt = tick;
            Util.chat(mc, "§eMod vừa chạy nặng " + ms + "ms trong 1 tick (" + diag + ").");
        }
    }

    private String diag = "";
    private boolean sneakHeld;

    /** Ngồi (sneak) khi đứng/đi gần mép không có sàn để không rơi; không ngồi khi đang cố ý bước xuống, dựng cột hay thoát kẹt. */
    private void edgeSneak(MinecraftClient mc) {
        boolean want = false;
        ClientPlayerEntity p = mc.player;
        Task top = stack.peek();
        if (Config.sneakEdge && enabled && !escaping && !cleaningUp && p.isOnGround() && !p.isTouchingWater()
                && (top == null || top.phase != Phase.PILLAR) && !mover.descending(p) && !mover.gapSegment()
                && !mover.busy()) {   // chỉ ngồi khi đứng đặt block; đang đi thì không ngồi (ngồi đi rất chậm)
            ClientWorld w = mc.world;
            outer:
            for (double dx = -0.65; dx <= 0.65; dx += 0.65) for (double dz = -0.65; dz <= 0.65; dz += 0.65) {
                BlockPos below = BlockPos.ofFloored(p.getX() + dx, p.getY() - 0.5, p.getZ() + dz);
                if (w.getBlockState(below).getCollisionShape(w, below).isEmpty()
                        && w.getBlockState(below.down()).getCollisionShape(w, below.down()).isEmpty()) { want = true; break outer; }
            }
        }
        if (tick <= creepUntil) want = true;           // đang chìa mép: giữ ngồi
        if (want != sneakHeld) {
            mc.options.sneakKey.setPressed(want);
            sneakHeld = want;
        }
    }

    private void onTick0(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null) return;
        Nav.buildLayer = enabled ? curLayer : Integer.MIN_VALUE;
        tokens = Math.max(-3, Math.min(3.0, tokens + Config.blocksPerSecond / 20.0));

        WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
        if (scanner.st == Scanner.St.RUNNING) {
            if (sw == null) scanner.st = Scanner.St.IDLE;
            else {
                int ms = (!enabled && !printerOn) || waitFinal || layerCheckPending ? Config.scanMsPerTick : Math.max(1, Math.min(10, Config.scanMsPerTick / 3));
                scanner.tick(mc, sw, (long) ms * 1_000_000L);
                diag = "quét";
            }
        }
        if (scanner.consumeFresh()) {
            if (enabled) targets = new ArrayList<>(scanner.found);
            if (quoteWhenScanned) { quoteWhenScanned = false; quoter.start(mc, scanner.required); }
        }

        buyer.tick(mc);
        quoter.tick(mc, buyer);
        ChestManager chests = AutoBuilderMod.CHESTS;
        chests.tick(mc, sw);
        boolean cb = chests.busy();
        if (chestWasBusy && !cb) {
            if (chestItem != null && chests.lastTook() > 0) chestTried.remove(chestItem);   // còn lấy được -> lần sau lấy tiếp
            chestItem = null;
        }
        chestWasBusy = cb;

        if (printerOn && !enabled) { printerTick(mc, sw); return; }
        if (!enabled) { if (!Digger.on) AutoEat.reset(mc); return; }
        if (paused) { mover.stop(mc); lastProgress = tick; return; }
        if (buyer.busy() || cb) { mover.stop(mc); lastProgress = tick; return; }
        if (restockItem != null && mc.currentScreen == null) { mover.stop(mc); tick++; lastProgress = tick; restockStep(mc); return; }
        if (mc.currentScreen != null) return;
        if (sw == null) { Util.status(mc, "Chưa nạp schematic Litematica."); return; }
        if (AutoEat.tick(mc)) { mover.stop(mc); lastProgress = tick; Util.status(mc, "Đang ăn..."); return; }

        tick++;
        detectSetback(mc);
        headStep(mc);
        mover.tick(mc);
        edgeSneak(mc);
        if (--rescanIn <= 0 && scanner.st != Scanner.St.RUNNING) { scanner.startQuick(mc); rescanIn = 300; }
        if (tick % 20 == 0) recoverItems(mc);
        verifyRecent(mc, sw);
        if (tick % 40 == 0) { diag = "tiến độ"; updateProgress(mc, sw); }

        if (waitFinal) {                              // đang quét kiểm tra lần cuối trước khi báo hoàn thành
            if (scanner.st == Scanner.St.RUNNING) { Util.status(mc, "Quét kiểm tra lần cuối..."); return; }
            waitFinal = false;
        }
        if (layerCheckPending) {                      // quét lại toàn bộ block ảo trước khi lên tầng: không để sót block ở tầng dưới
            if (scanner.st == Scanner.St.RUNNING) { Util.status(mc, "Tầng Y=" + curLayer + " xong – quét kiểm tra 100% " + (int) (scanner.progress() * 100) + "%"); return; }
            layerCheckPending = false;
        }

        if (wandering) { if (mover.busy()) return; wandering = false; mover.stop(mc); }
        if (escaping) { escapeStep(mc, sw); return; }
        if (cleaningUp) { cleanupStep(mc); return; }
        watchdog(mc, sw);
        if (wandering || escaping) return;

        // vừa đi vừa đặt: mỗi tick đặt mọi block trong tầm với, kể cả khi đang di chuyển tới chỗ khác
        Task curTask = stack.peek();
        if ((Config.fastMode || PrinterBridge.active()) && tick >= nextBurstTick && tick >= burstPauseUntil && (curTask == null || curTask.phase == Phase.MOVE || curTask.phase == Phase.PLAN)) {
            diag = "đặt nhanh";
            int n = fastBurst(mc, sw);
            if (n > 0) { nextBurstTick = tick + Config.fastDelayTicks; lastCollectTick = -1; if (curTask == null) return; }
            else if (PrinterBridge.active()) nextBurstTick = tick + 2;   // Printer lo việc đặt: chỉ cần canh đầu, không quét lại mỗi tick
            if (cleaningUp || escaping) { stack.clear(); return; }
        }
        if (stack.isEmpty()) {
            if (tick < nextActionTick) return;       // delay giữa các block do người dùng chỉnh
            diag = "chọn việc";
            Task t = pickTask(mc, sw);
            if (t == null) {
                focus = null;
                if (cleaningUp) return;               // pickTask vừa yêu cầu dọn giàn giáo giữa các tầng
                if (idleWait) { idleWait = false; return; }          // còn block đang chờ server xác nhận: chưa kết luận gì
                if (!scaffolds.isEmpty()) { cleaningUp = true; cleanFinal = true; return; }
                if (finished) { Util.status(mc, "Đã xong việc – đang chờ block/đồ mới (tắt bằng menu hoặc /autobuilder stop)"); return; }
                finishOrRevive(mc);                    // thử lại ô bỏ cuộc / quét kiểm tra lần cuối / báo hoàn thành
                return;
            }
            endChecked = false;
            if (finished) { finished = false; reviveRounds = 0; Util.chat(mc, "Có việc mới – mod tự làm tiếp."); }
            stack.push(t);
        }
        diag = "lập kế hoạch/đi";
        runTask(mc, sw, stack.peek());
    }

    // ------------------------------------------------------------------ tiến độ + chống kẹt

    private void updateProgress(MinecraftClient mc, WorldSchematic sw) {
        int n = 0;
        for (BlockPos pos : targets) {
            if (blacklist.contains(pos)) continue;
            StateDiff.Act a = StateDiff.diff(mc.world.getBlockState(pos), sw.getBlockState(pos));
            if (a != StateDiff.Act.DONE && a != StateDiff.Act.SKIP) n++;
        }
        pendingNow = n;
        int pct = percent();
        Util.status(mc, (hasLayer() ? "Tầng Y=" + curLayer + " · " : "") + "đã đặt " + placedPos.size() + " · " + pct + "% (còn " + n + ")");
        if (Config.progressChat && pct / 10 > lastPct / 10) {
            Util.chat(mc, "Tiến độ §a" + pct + "%§r – đã đặt " + placedPos.size() + " block, còn " + n + ".");
        }
        lastPct = pct;
    }

    /** Lâu không đặt được gì và không nhúc nhích -> bỏ việc đang kẹt (để sau), thoát/đổi chỗ đứng rồi lập kế hoạch lại. */
    private void watchdog(MinecraftClient mc, WorldSchematic sw) {
        Vec3d pos = Util.pos(mc.player);
        if (placedPos.size() != lastPlaced || pos.squaredDistanceTo(lastPos) > 1.0 || tick < nextActionTick) {
            lastPlaced = placedPos.size();
            lastPos = pos;
            lastProgress = tick;
            return;
        }
        if (tick - lastProgress < 100) return;
        lastProgress = tick;

        Task cur = stack.peek();
        if (cur != null && !cur.scaffold) {
            deferred.add(cur.pos);
            targetFails.merge(cur.pos, 1, Integer::sum);
        }
        stack.clear();
        mover.stop(mc);
        mc.options.jumpKey.setPressed(false);
        badSpots.clear();
        lastCollectTick = -1;
        hubNext = 0;
        if (startEscape(mc, sw)) return;
        diag = "chọn lại chỗ đứng";          // không đi lang thang ngẫu nhiên nữa: lần chọn việc kế tiếp tự tìm chỗ đứng tối ưu
    }

    private boolean fixable(ClientWorld w, BlockPos pos) {
        BlockState s = w.getBlockState(pos);
        // block có dữ liệu (rương, phễu, dropper...) chỉ đào khi chính mình vừa đặt (còn trống); block lát nước (waterlogged) vẫn sửa được
        boolean mine = lastKey.containsKey(pos) || placedPos.contains(pos);
        return !s.isAir() && !(s.getBlock() instanceof net.minecraft.block.FluidBlock) && s.getHardness(w, pos) >= 0
                && (!s.hasBlockEntity() || mine);
    }

    private void banKey(BlockPos pos, String key) {
        if (key == null) return;
        badKeys.computeIfAbsent(pos, k -> new HashSet<>()).add(key);
        fastBanned.computeIfAbsent(pos, k -> new HashSet<>()).add(key);
    }

    /** Ô đã được làm đúng: quên mọi dấu vết sửa chữa. */
    private void settled(BlockPos pos) {
        fixTries.remove(pos); digFails.remove(pos); digDone.remove(pos); lastKey.remove(pos); badKeys.remove(pos);
        strictReal.remove(pos); giveUp.remove(pos); fastFails.remove(pos); fastBanned.remove(pos);
    }

    private void giveUpPos(MinecraftClient mc, BlockPos pos, String why) {
        blacklist.add(pos);
        wrongDig.remove(pos);
        scaffolds.remove(pos);
        giveUp.add(pos);
        String props = "";
        WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
        if (sw != null) {
            BlockState ws = mc.world.getBlockState(pos), ss = sw.getBlockState(pos);
            if (ws.getBlock() != ss.getBlock()) props = " – đang là " + ws.getBlock().getName().getString();
            else {
                StringBuilder sb = new StringBuilder();
                for (net.minecraft.state.property.Property<?> pr : StateDiff.diffProps(ws, ss)) sb.append(sb.length() == 0 ? "" : ", ").append(pr.getName());
                props = " – lệch: " + sb;
            }
        }
        Util.chat(mc, "§cChưa sửa được block sai§r ở " + pos.toShortString() + " (" + sw0Name(pos) + ")" + props + " (" + why + "). Sẽ thử lại lần cuối khi xây xong.");
    }

    private String sw0Name(BlockPos pos) {
        WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
        return sw == null ? "?" : sw.getBlockState(pos).getBlock().getName().getString();
    }

    /**
     * Hết việc: (1) còn ô bỏ cuộc thì thử lại (tối đa 2 vòng, đã dọn giàn giáo, hàng xóm đã đủ nên dễ hơn),
     * (2) quét kiểm tra lần cuối toàn vùng, nếu lòi ra block sai/thiếu thì làm tiếp, (3) mới báo hoàn thành.
     * Trả về true nếu chưa kết thúc.
     */
    private boolean finishOrRevive(MinecraftClient mc) {
        if (!giveUp.isEmpty() && reviveRounds < 2) {
            reviveRounds++;
            Util.chat(mc, "Thử sửa lại lần cuối " + giveUp.size() + " vị trí còn dang dở (vòng " + reviveRounds + ").");
            for (BlockPos q : new ArrayList<>(giveUp)) {
                blacklist.remove(q); deferred.remove(q); targetFails.remove(q);
                settled(q);
            }
            giveUp.clear();
            endChecked = false;
            scanner.startQuick(mc);                 // lấy lại danh sách vị trí còn thiếu
            waitFinal = true;
            return true;
        }
        if (!endChecked) {
            endChecked = true;
            scanner.startQuick(mc);
            waitFinal = true;
            return true;
        }
        StringBuilder left = new StringBuilder();
        int k = 0;
        for (BlockPos q : giveUp) {
            if (k++ < 5) left.append(k > 1 ? ", " : "").append(q.toShortString());
        }
        Util.chat(mc, "§aĐã xử lý hết việc hiện có§r – đã đặt " + placedPos.size() + " block. Bỏ qua " + blacklist.size() + " vị trí không xử lý được."
                + (k > 0 ? "\n§eCòn lỗi tại: " + left + (k > 5 ? " ..." : "") + " (xem viền đỏ / tự sửa tay)" : "") + missingSummary()
                + "\n§7Mod VẪN BẬT và tự làm tiếp nếu có block/đồ mới. Tắt bằng menu hoặc /autobuilder stop.");
        finished = true;
        rescanIn = 60;
        return false;
    }


    // ------------------------------------------------------------------ chống bị server kéo lại

    private Vec3d sbPos = Vec3d.ZERO;
    private int burstPauseUntil, sbCount;

    /** Vị trí nhảy bất thường giữa 2 tick (server kéo lại) -> dừng đặt ít tick, giảm tốc, đi/lập kế hoạch lại. */
    private void detectSetback(MinecraftClient mc) {
        Vec3d now = Util.pos(mc.player);
        double d = now.distanceTo(sbPos);
        Vec3d v = mc.player.getVelocity();
        if (sbPos != Vec3d.ZERO && d > 1.0 && d > 3 * Math.max(0.3, v.length())) {
            rejectScore += 4;
            burstPauseUntil = tick + 12;
            calmUntil = tick + 120;                    // 6 giây sau đó đặt từng block một
            mover.stop(mc);
            stack.clear();
            recent.clear(); recentKey.clear();
            Spoofer.cancel();
            if (++sbCount <= 3 || sbCount % 10 == 0)
                Util.chat(mc, "Server vừa kéo bạn lại – mod tự giảm tốc độ đặt (" + sbCount + " lần).");
        }
        sbPos = now;
    }

    // ------------------------------------------------------------------ đầu xoay theo block vừa đặt

    /** Từ giờ đầu xoay mượt về phía block vừa đặt (giữ vài tick sau lần đặt cuối). */
    private void faceBlock(BlockPos pos) { faceBlock(Vec3d.ofCenter(pos)); }

    private void faceBlock(Vec3d point) {
        if (!Config.rotateHead || !Config.headFollow) return;
        if (lookPoint != null && lookStamp == tick) return;       // 1 tick đặt nhiều block: chỉ nhìn block đầu tiên, tránh quay qua quay lại
        lookStamp = tick;
        lookPoint = point;
        lookUntil = tick + 8;
    }

    /** Mỗi tick: xoay camera về block vừa đặt; trong lúc đó Mover đi bằng phím ngang/lùi, không giật đầu. */
    private void headStep(MinecraftClient mc) {
        if (mover.gapSegment()) { lookPoint = null; mover.lockYaw = false; return; }
        if (lookPoint != null && (tick > lookUntil || !Config.rotateHead || !Config.headFollow)) lookPoint = null;
        mover.lockYaw = lookPoint != null;
        if (lookPoint == null) return;
        float[] r = Planner.rot(mc.player.getEyePos(), lookPoint);
        ClientPlayerEntity p = mc.player;
        float dy = MathHelper.wrapDegrees(r[0] - p.getYaw()), dp = r[1] - p.getPitch();
        float tol = Config.sweepAim ? 0.4f : 2f;
        if (Math.abs(dy) < tol && Math.abs(dp) < tol) return;       // đã nhìn gần đúng: giữ yên, không rung
        float cap = Math.max(Config.aimSpeed, Config.sweepAim ? 70f : 30f);   // tốc độ quét đầu theo thanh trượt (lướt tâm: tối thiểu 70°/tick)
        Util.look(mc, p.getYaw() + MathHelper.clamp(dy, -cap, cap),
                MathHelper.clamp(p.getPitch() + MathHelper.clamp(dp, -cap, cap), -90f, 90f));
    }

    // ------------------------------------------------------------------ đặt nhanh (kiểu Easy Place)

    /**
     * Đặt liền nhiều block trong 1 tick, ngay từ chỗ đang đứng: chỉ báo hướng nhìn cho server (không chờ xoay đầu),
     * vẫn dùng đúng bộ lập kế hoạch (nhìn thấy thẳng, trong 4 block, không xuyên tường). Block nào không đặt được từ
     * chỗ này thì dùng đường chậm (đi tới / giàn giáo / cột). Trả về số block đã đặt.
     */
    private int fastBurst(MinecraftClient mc, WorldSchematic sw) {
        ClientPlayerEntity p = mc.player;
        if (mover.gapSegment()) { lookPoint = null; return 0; }          // đang nhảy qua chỗ trống: không đặt block, không xoay đầu (tránh chậm / rơi)
        List<Cand> cands = collect(mc, sw);
        if (cands == null || cleaningUp) return 0;

        // mọi block của tầng đang xây nằm trong hình cầu bán kính tầm với quanh mắt, theo thứ tự xây
        Vec3d eye = p.getEyePos();
        double lim = Math.min(printerOn && !enabled ? Config.printerRange : Config.fastRange, Config.reach) + 0.9;
        List<Cand> near = new ArrayList<>();
        for (Cand c : cands) {
            if (recent.containsKey(c.pos()) || fastFails.getOrDefault(c.pos(), 0) >= 2 || strictReal.contains(c.pos())) continue;
            if (Vec3d.ofCenter(c.pos()).squaredDistanceTo(eye) <= lim * lim) near.add(c);
        }
        if (mover.busy()) {          // đang đi: không đặt block vào đường đi (tự chặn mình -> nhảy liên tục, giật)
            List<BlockPos> ahead = mover.ahead(6);
            near.removeIf(c -> { for (BlockPos a : ahead) if (c.pos().equals(a) || c.pos().equals(a.up()) || c.pos().equals(a.down())) return true; return false; });
        }
        if (near.isEmpty()) { if (PrinterBridge.active()) PrinterBridge.gate(true); return 0; }
        near.sort(this::order);

        if (PrinterBridge.active()) {      // Litematica Printer lo việc đặt; mình chỉ xoay đầu về block kế tiếp (đầu nhìn đúng chỗ nó sắp đặt)
            Set<BlockPos> curPlace = new LinkedHashSet<>();
            for (Cand c : near) if (c.act() == StateDiff.Act.PLACE) curPlace.add(c.pos());
            if (Config.rotateHead && Config.headFollow) {
                // block vừa được Printer đặt xong (có tick trước, hết tick này) -> đầu quét theo vùng đó như video
                double sx = 0, sy = 0, sz = 0; int n = 0;
                lastNewly.clear();
                for (BlockPos q : prevPlace) if (!curPlace.contains(q) && mc.world.getBlockState(q).getBlock() != net.minecraft.block.Blocks.AIR) {
                    Vec3d v = Vec3d.ofCenter(q); sx += v.x; sy += v.y; sz += v.z; n++; lastNewly.add(q);
                }
                if (n > 0) { lookPoint = new Vec3d(sx / n, sy / n, sz / n); lookUntil = tick + 6; }
                else if (!curPlace.isEmpty()) { lookPoint = Vec3d.ofCenter(curPlace.iterator().next()); lookUntil = tick + 4; }
            }
            prevPlace = curPlace;
            if (Config.blocksPerSecond < 60) {
                int placedNow = 0;
                for (BlockPos q : lastNewly) placedNow++;
                tokens -= placedNow;
                PrinterBridge.gate(tokens >= 1);
            } else PrinterBridge.gate(true);
            return 0;
        }

        if (Spoofer.busy()) return 0;                 // đang chờ gói di chuyển mang hướng ảo đi (không gửi gói thừa)

        rejectScore *= 0.97;
        int placed = 0, max = Math.max(1, Math.min(Config.placePerTick, Config.placePerTick - (int) rejectScore));
        if (Config.blocksPerSecond < 60) max = Math.min(max, (int) Math.floor(Math.max(0, tokens)));
        long t0 = System.nanoTime();
        float[] cam = {Spoofer.sentYaw, Spoofer.sentPitch};   // hướng nhìn server đang thấy
        Set<BlockPos> tried = new HashSet<>();
        Vec3d steer = null;

        sweepSteer = null;
        if (Config.sweepAim) {                         // đặt đúng tâm trước, rồi đặt tiếp mọi ô khác đang nằm trong hướng nhìn (nhiều block mỗi tick)
            placed += sweepStep(mc, sw, near, eye, cam, tried, max);
        }

        // A) đặt NGAY các block ra đúng state với hướng server đang thấy: không cần gói nào thêm
        boolean progress = true;
        while (progress && placed < max && System.nanoTime() - t0 < 9_000_000L) {
            progress = false;
            for (Cand c : near) {
                if (placed >= max || System.nanoTime() - t0 > 9_000_000L) break;
                if (tried.contains(c.pos()) || recent.containsKey(c.pos())) continue;
                BlockState schem = fastItemCheck(mc, sw, c);
                if (schem == null) continue;
                Item item = itemOf(sw, c.pos(), schem);
                Planner.Plan pl = Planner.solvePlace(mc, eye, Util.pos(p), c.pos(), schem, item, Set.of(),
                        fastBanned.getOrDefault(c.pos(), Set.of()), cam);
                if (pl == null) continue;
                // chỉ đặt khi ĐẦU đang thật sự nhìn vào điểm tựa (lệch tối đa 25°, đầu quét theo nên vẫn rất nhanh) – không đặt "ngoài tầm nhìn" / trên không trung
                float[] rr = Planner.rot(eye, pl.hit());
                if (Math.abs(MathHelper.wrapDegrees(rr[0] - cam[0])) > 30f || Math.abs(rr[1] - cam[1]) > 30f) {
                    if (steer == null && !Planner.isSpoofed(pl)) steer = pl.hit();
                    continue;
                }
                if (!Util.selectNow(mc, item)) { tried.add(c.pos()); continue; }
                Util.useBlockAs(mc, new BlockHitResult(pl.hit(), pl.face(), pl.clicked(), false), cam[0], cam[1]);
                noteFast(c.pos(), pl);
                placed++;
                progress = true;
            }
        }

        // chưa có block nào nằm trong hướng nhìn: xoay đầu mượt về điểm tựa của block kế tiếp (như người chơi ngắm rồi đặt)
        if (placed == 0 && steer == null && !Config.sweepAim) {
            for (Cand c : near) {
                if (tried.contains(c.pos()) || recent.containsKey(c.pos())) continue;
                BlockState schem = fastItemCheck(mc, sw, c);
                if (schem == null) continue;
                Item item = itemOf(sw, c.pos(), schem);
                Planner.Plan pl = Planner.solvePlace(mc, eye, Util.pos(p), c.pos(), schem, item, Set.of(),
                        fastBanned.getOrDefault(c.pos(), Set.of()), null);
                if (pl != null && !Planner.isSpoofed(pl)) { steer = pl.hit(); break; }
            }
        }
        if (placed == 0 && steer != null && Config.rotateHead && !Config.sweepAim) {
            lookPoint = steer;
            lookUntil = tick + 10;
        }
        if (Config.sweepAim && Config.rotateHead && sweepSteer != null && !recent.containsKey(sweepSteerPos)) {   // đặt thêm bằng hướng nhìn xong: tâm vẫn phải đi tới ô KẾ TIẾP, không quay lại nhìn ô vừa đặt
            lookPoint = sweepSteer;
            lookUntil = tick + 10;
            lookStamp = -1;
        }
        tokens -= placed;
        return placed;
    }

    /**
     * Đặt kiểu "lướt tâm": mỗi tick (1) nếu tâm ngắm đang chỉ đúng mặt cần bấm của 1 block cần đặt thì bấm đúng điểm tâm chỉ,
     * (2) rồi ngay lập tức quay tâm sang block kế tiếp theo thứ tự xây (quét theo hàng), để tick sau tâm đã nằm sẵn đó.
     * Không có đặt "lệch tâm" hay gửi gói xoay thừa: đúng thứ người chơi thật làm khi lướt chuột rất nhanh.
     */
    private int sweepStep(MinecraftClient mc, WorldSchematic sw, List<Cand> near, Vec3d eye, float[] cam, Set<BlockPos> tried, int max) {
        ClientPlayerEntity p = mc.player;
        long t0 = System.nanoTime();
        int placed = 0;
        BlockHitResult ch = Planner.crosshair(mc, eye, cam[0], cam[1]);
        if (ch != null && max >= 1) {
            BlockPos tgt = ch.getBlockPos().offset(ch.getSide());
            for (Cand c : near) {
                if (!c.pos().equals(tgt)) continue;
                if (recent.containsKey(tgt)) break;
                BlockState schem = fastItemCheck(mc, sw, c);
                if (schem == null) break;
                Item item = itemOf(sw, tgt, schem);
                Planner.Plan pl = Planner.solveCrosshair(mc, eye, Util.pos(p), tgt, schem, item, fastBanned.getOrDefault(tgt, Set.of()), cam);
                if (pl == null) { fastFails.merge(tgt, 1, Integer::sum); break; }   // tâm đúng mặt nhưng ra sai state: 2 lần thì chuyển đường chậm
                if (!Util.selectNow(mc, item)) break;
                Util.useBlockAs(mc, new BlockHitResult(pl.hit(), pl.face(), pl.clicked(), false), cam[0], cam[1]);
                noteFast(tgt, pl);
                lookPoint = null;
                tried.add(tgt);
                placed++;
                break;
            }
        }
        // quay tâm tới block kế tiếp (kể cả khi chưa đủ token: tâm cứ lướt trước)
        if (Config.rotateHead) {
            Vec3d steer = null;
            sweepSteerPos = null;
            for (Cand c : near) {
                if (System.nanoTime() - t0 > 8_000_000L) break;
                if (tried.contains(c.pos()) || recent.containsKey(c.pos())) continue;
                BlockState schem = fastItemCheck(mc, sw, c);
                if (schem == null) continue;
                Item item = itemOf(sw, c.pos(), schem);
                Planner.Plan pl = Planner.solvePlace(mc, eye, Util.pos(p), c.pos(), schem, item, Set.of(),
                        fastBanned.getOrDefault(c.pos(), Set.of()), null);
                if (pl != null && !Planner.isSpoofed(pl)) { steer = pl.hit(); sweepSteerPos = c.pos(); break; }
            }
            sweepSteer = steer;
            if (steer != null) { lookPoint = steer; lookUntil = tick + 10; lookStamp = -1; }
        }
        return placed;
    }

    /** Kiểm tra nhanh 1 ứng viên đặt nhanh: còn cần đặt và còn đồ. Trả về state ảo hoặc null. */
    private BlockState fastItemCheck(MinecraftClient mc, WorldSchematic sw, Cand c) {
        if (c.act() != StateDiff.Act.PLACE) return null;
        BlockState schem = sw.getBlockState(c.pos());
        if (!StateDiff.diff(mc.world.getBlockState(c.pos()), schem).equals(StateDiff.Act.PLACE)) return null;
        Item item = itemOf(sw, c.pos(), schem);
        if (item == Items.AIR || Util.count(mc.player, item) <= 0) return null;
        return schem;
    }

    private Item itemOf(WorldSchematic sw, BlockPos pos, BlockState schem) {
        ItemStack pk = schem.getPickStack(sw, pos, false);
        return pk.isEmpty() ? schem.getBlock().asItem() : pk.getItem();
    }

    private boolean hotbarHas(ClientPlayerEntity p, Item item) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getMainStacks().get(i).isOf(item)) return true;
        return false;
    }

    private void noteFast(BlockPos pos, Planner.Plan pl) { noteFast(pos, pl, true, 0); }

    private void noteFast(BlockPos pos, Planner.Plan pl, boolean look, int extraWait) {
        recent.put(pos, tick + Math.max(3, Config.ackTicks) + 2 + extraWait);
        recentKey.put(pos, pl.key());
        lastKey.put(pos, pl.key());
        if (look) faceBlock(pl.hit());             // đầu nhìn đúng điểm vừa bấm (mặt điểm tựa)
        endChecked = false;
        focus = pos;
    }

    /** Sau khi hết thời gian chờ: block nào vẫn chưa đúng thì cấm cách đặt đó; 2 lần hỏng thì chuyển sang đường chậm (kiểm tra kỹ). */
    private void verifyRecent(MinecraftClient mc, WorldSchematic sw) {
        Iterator<Map.Entry<BlockPos, Integer>> it = recent.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<BlockPos, Integer> e = it.next();
            if (e.getValue() > tick) continue;
            BlockPos pos = e.getKey();
            it.remove();
            String key = recentKey.remove(pos);
            StateDiff.Act a = StateDiff.diff(mc.world.getBlockState(pos), sw.getBlockState(pos));
            if (a == StateDiff.Act.DONE) { settled(pos); markPlaced(pos); continue; }
            if (a == StateDiff.Act.SKIP || a == StateDiff.Act.ADJUST || a == StateDiff.Act.WATERLOG
                    || a == StateDiff.Act.PLACE_SLAB) { fastFails.remove(pos); markPlaced(pos); continue; }
            int ff = fastFails.merge(pos, 1, Integer::sum);
            if (printerOn && !enabled) printSkip.put(pos, tick + 15 * ff);   // Printer: ô bị trả lại thì nghỉ lâu dần, không đặt lại liên tục (block chớp)
            if (a == StateDiff.Act.PLACE) rejectScore += 1.0;      // server từ chối -> tự giảm tốc độ đặt, đỡ bị giật
            banKey(pos, key);          // cách đặt này không ra đúng -> nhớ, không dùng lại cho ô này (kể cả đường chậm)
        }
    }

    /** Nhặt thêm được món từng bị coi là "không có" -> làm lại các vị trí đã bỏ qua vì nó. */
    private void recoverItems(MinecraftClient mc) {
        if (unobtainable.isEmpty()) return;
        Iterator<Item> it = unobtainable.iterator();
        while (it.hasNext()) {
            Item i = it.next();
            if (Util.count(mc.player, i) <= 0) continue;
            it.remove();
            Set<BlockPos> ps = skippedPos.remove(i);
            if (ps != null) blacklist.removeAll(ps);
            skippedByItem.remove(i);
            buyTries.remove(i);
        }
    }

    // ------------------------------------------------------------------ thoát khi bị kẹt

    /** Bị kẹt (cột giàn giáo, hộp kín...) -> tự tìm đường ra, đào những gì đào được (không động vào đá đỏ). */
    private boolean startEscape(MinecraftClient mc, WorldSchematic sw) {
        if (escapeCount >= 6) return false;
        BlockPos under = mc.player.getBlockPos().down();       // đang đứng trên chính công trình / sàn vừa xây: không phải "kẹt"
        if (!scaffolds.contains(under) && (placedPos.contains(under) || !sw.getBlockState(under).isAir())) return false;
        Nav nav = new Nav(mc, sw);
        List<Nav.RStep> path = nav.escape(mc.player.getBlockPos(), scaffolds, 4000);
        if (path == null || path.isEmpty()) return false;
        escape = path;
        escIdx = 0; escFails = 0; escWalking = false;
        escDeadline = tick + 60 * path.size() + 300;
        escaping = true;
        escapeCount++;
        stack.clear();
        mover.stop(mc);
        Util.chat(mc, "Đang bị kẹt – tự tìm đường thoát (" + path.size() + " bước).");
        return true;
    }

    private void escapeStep(MinecraftClient mc, WorldSchematic sw) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;
        lookPoint = null;
        if (escape == null || escIdx >= escape.size() || tick > escDeadline) { finishEscape(mc); return; }
        Nav.RStep s = escape.get(escIdx);
        focus = s.pos;

        for (BlockPos c : s.dig) {                       // đào những ô còn chắn
            if (!w.getBlockState(c).getCollisionShape(w, c).isEmpty()) {
                mover.stop(mc);
                escWalking = false;
                digCell(mc, c);
                return;
            }
        }
        mc.interactionManager.cancelBlockBreaking();

        if (s.down) {                                    // đã đào sàn: chờ rơi xuống
            if (p.getBlockPos().getY() <= s.pos.getY() && p.isOnGround()) { escIdx++; escWalking = false; }
            return;
        }
        if (!escWalking) { mover.follow(List.of(s.pos)); escWalking = true; return; }
        if (mover.failed()) {
            mover.stop(mc);
            escWalking = false;
            if (++escFails > 6) finishEscape(mc);
        } else if (mover.arrived()) {
            mover.stop(mc);
            escIdx++;
            escWalking = false;
        }
    }

    private void digCell(MinecraftClient mc, BlockPos c) {
        ClientPlayerEntity p = mc.player;
        Util.bestTool(mc, mc.world.getBlockState(c));
        Direction face = Direction.UP;
        Planner.Plan pl = Planner.solveClick(mc, p.getEyePos(), Util.pos(p), c, null, Set.of());
        if (pl != null) { Util.look(mc, pl.yaw(), pl.pitch()); face = pl.face(); }
        else Util.lookAt(mc, Vec3d.ofCenter(c));
        mc.interactionManager.updateBlockBreakingProgress(c, face);
        p.swingHand(Hand.MAIN_HAND);
    }

    private void finishEscape(MinecraftClient mc) {
        escaping = false;
        escape = null;
        mover.stop(mc);
        mc.options.jumpKey.setPressed(false);
        mc.interactionManager.cancelBlockBreaking();
        stack.clear();
        badSpots.clear();
    }

    // ------------------------------------------------------------------ chọn việc

    private record Cand(BlockPos pos, StateDiff.Act act, int prio) {}

    /**
     * Xây NGHIÊM NGẶT từng tầng, từ dưới lên: chỉ chọn việc ở tầng thấp nhất còn việc. Block lỗi được hoãn
     * và thử lại (tối đa Config.layerRetries lần) trước khi bị bỏ qua – nên không bao giờ nhảy lên tầng trên khi tầng dưới còn dở.
     * Trong 1 tầng: làm các block có thể đứng lên/đặt trước (prio 0), rồi tới đồ mảnh/chỉnh/nước (prio 1);
     * trong mỗi nhóm đi theo đường rắn (hàng này hết mới sang hàng kế) nên không bị lộn xộn.
     */
    private Task pickTask(MinecraftClient mc, WorldSchematic sw) {
        List<Cand> cands = collect(mc, sw);
        if (cands == null) return null;
        if (strips) {
            int mi = Integer.MAX_VALUE;
            for (Cand c : cands) if (supported(c)) mi = Math.min(mi, stripRank(c.pos()));
            if (mi == Integer.MAX_VALUE) for (Cand c : cands) mi = Math.min(mi, stripRank(c.pos()));
            if (mi != Integer.MAX_VALUE && mi != stripCur) { setStrip(mi); hubNext = 0; }
        }
        if (Config.autoMove) {
            Task ht = hubTask(mc, sw, cands);
            if (ht != null) return ht;
        }
        Cand best = null;
        nearPos = Util.pos(mc.player);
        for (Cand c : cands) if (best == null || (road ? order(c, best) : orderNear(c, best)) < 0) best = c;
        return makeTask(mc, sw, best);
    }

    private int hubNext;
    private final Map<BlockPos, Integer> hubBad = new HashMap<>();

    /**
     * Chọn CHỖ ĐỨNG TỐI ƯU: trong các ô đi bộ tới được, ô nào có nhiều block (đã có điểm tựa thật) nằm trong tầm với nhất
     * (trừ chút công đi bộ). Rồi đi tới đó và đặt hết cụm block quanh đó từ một chỗ. Chỉ xét block ĐÃ có điểm tựa nên công trình
     * lớn dần từ chỗ đã xây ra xung quanh, không chạy tới ô trơ trọi ở xa.
     */
    private Task hubTask(MinecraftClient mc, WorldSchematic sw, List<Cand> cands) {
        if (tick < hubNext) return null;
        hubNext = tick + 6;                       // không tính lại mỗi tick (đỡ tụt FPS)
        Map<Long, Cand> map = new HashMap<>();
        int minZone = Integer.MAX_VALUE;
        if (zones) for (Cand c : cands) if (c.act() == StateDiff.Act.PLACE && c.prio() == 0 && supported(c)) minZone = Math.min(minZone, zoneRank(c.pos()));
        for (Cand c : cands) {
            if (c.act() != StateDiff.Act.PLACE || c.prio() != 0 || !supported(c)) continue;
            if (zones && zoneRank(c.pos()) != minZone) continue;
            map.put(c.pos().asLong(), c);
        }
        if (map.isEmpty()) return null;
        long t0 = System.nanoTime();
        long dl = t0 + 30_000_000L;
        List<Nav.Node> nodes = new Nav(mc, sw).reachable(mc.player.getBlockPos(), 24, 3500, dl);
        double R = Config.reach - 0.2, R2 = R * R;
        int ri = (int) Math.ceil(R);
        BlockPos.Mutable m = new BlockPos.Mutable();
        List<Object[]> scored = new ArrayList<>();
        int checked = 0;
        for (Nav.Node n : nodes) {
            if ((++checked & 15) == 0 && System.nanoTime() > dl) break;
            if (hubBad.getOrDefault(n.pos, 0) > tick) continue;
            Vec3d eye = Planner.eyeAt(n.pos);
            int ex = MathHelper.floor(eye.x), ey = MathHelper.floor(eye.y), ez = MathHelper.floor(eye.z), cnt = 0;
            for (int dx = -ri; dx <= ri; dx++) for (int dy = -ri; dy <= ri; dy++) for (int dz = -ri; dz <= ri; dz++) {
                m.set(ex + dx, ey + dy, ez + dz);
                if (map.containsKey(m.asLong()) && Vec3d.ofCenter(m).squaredDistanceTo(eye) <= R2) cnt++;
            }
            if (cnt > 0) {
                // đi ít nhất có thể: đặt hết từ chỗ đang đứng trước, chỉ đi khi chỗ khác hơn rõ rệt; ưu tiên ô sát mép
                double sc = Math.min(cnt, 20) - n.cost * 0.6 - Planner.roadPenalty(n.pos) + (n.cost == 0 ? 2.0 : 0);
                if (nearEdge(mc, n.pos)) sc += 0.4;
                scored.add(new Object[]{n, cnt, sc});
            }
        }
        if (scored.isEmpty()) return null;
        // đang đứng ở chỗ có block đặt được thì ĐẶT LUÔN từ đây (đặt nhanh trước, sai chỗ nào mod tự sửa sau), không đi chỗ khác
        for (int k = 0; k < scored.size(); k++) if (((Nav.Node) scored.get(k)[0]).cost == 0) { Object[] root = scored.remove(k); scored.add(0, root); break; }
        boolean rootFirst = ((Nav.Node) scored.get(0)[0]).cost == 0;
        if (!rootFirst) scored.sort((a, b) -> Double.compare((double) b[2], (double) a[2]));
        long dl2 = System.nanoTime() + 25_000_000L;
        for (int k = 0; k < Math.min(8, scored.size()) && System.nanoTime() < dl2; k++) {
            Nav.Node n = (Nav.Node) scored.get(k)[0];
            Vec3d eye = Planner.eyeAt(n.pos);
            List<Cand> inReach = new ArrayList<>();
            for (Cand c : map.values()) if (Vec3d.ofCenter(c.pos()).squaredDistanceTo(eye) <= R2) inReach.add(c);
            inReach.sort(this::order);
            int tried = 0;
            for (Cand c : inReach) {
                if (++tried > 20) break;
                BlockState schem = sw.getBlockState(c.pos());
                Item item = itemOf(sw, c.pos(), schem);
                if (item == Items.AIR) continue;
                Planner.Plan pl = Planner.solvePlace(mc, eye, Planner.feetAt(n.pos), c.pos(), schem, item, Set.of(),
                        badKeys.getOrDefault(c.pos(), Set.of()), null);
                if (pl == null || Planner.isSpoofed(pl)) continue;
                Task t = makeTask(mc, sw, c);
                if (t != null) {
                    if (n.cost == 0) diag = "đặt ngay từ chỗ đang đứng (" + scored.get(k)[1] + " block)";
                    else { t.hub = n; diag = "đi tới chỗ đứng tối ưu (" + scored.get(k)[1] + " block)"; }
                }
                return t;
            }
            hubBad.put(n.pos, tick + 200);
        }
        return null;
    }

    /** Ô đứng nằm sát mép sàn (có ô bên cạnh không có nền) – chỗ đứng tốt để đặt tiếp ra ngoài. */
    private boolean nearEdge(MinecraftClient mc, BlockPos p) {
        for (Direction d : Direction.Type.HORIZONTAL) {
            BlockPos q = p.offset(d).down();
            if (mc.world.getBlockState(q).isAir()) return true;
        }
        return false;
    }

    /** Danh sách việc của tầng thấp nhất còn việc (null = hết việc, hoặc đang dọn giàn giáo giữa tầng). */
    private List<Cand> collect(MinecraftClient mc, WorldSchematic sw) {
        supW = mc.world;
        if (printerOn && !enabled) {
            if (lastCollectTick == tick && lastCollect != null) return lastCollect;
            lastCollect = collectAura(mc, sw);
            lastCollectTick = tick;
            return lastCollect;
        }
        if (lastCollectTick == tick && lastCollect != null) return lastCollect;   // 1 tick chỉ quét 1 lần
        List<Cand> r = collect0(mc, sw);
        lastCollect = r;
        lastCollectTick = r == null ? -1 : tick;
        return r;
    }

    private List<Cand> collect0(MinecraftClient mc, WorldSchematic sw) {
        ClientWorld w = mc.world;

        for (int attempt = 0; attempt < 2; attempt++) {
            Integer layer = null;
            List<Cand> cands = new ArrayList<>();
            boolean hadDeferred = false;
            int fixCount = 0, fixMax = 0;
            boolean waiting = false;
            idleWait = false;

            for (BlockPos pos : targets) {
                if (blacklist.contains(pos)) continue;
                if (layer != null && pos.getY() != layer) break;
                BlockState schem = sw.getBlockState(pos);
                StateDiff.Act act = StateDiff.diff(w.getBlockState(pos), schem);
                if (act == StateDiff.Act.DONE || act == StateDiff.Act.SKIP) continue;
                if (act == StateDiff.Act.BLOCKED) {
                    if (recent.containsKey(pos)) {          // vừa đặt, đang chờ server cập nhật -> chưa kết luận là sai
                        if (layer == null) layer = pos.getY();
                        waiting = true;
                        continue;
                    }
                    if (!Config.fixWrong || !fixable(w, pos)) { blacklist.add(pos); continue; }
                    if (layer == null) layer = pos.getY();
                    if (!wrongDig.contains(pos)) {
                        String k = lastKey.remove(pos);      // block này do MÌNH đặt mà vẫn sai -> cách đó hỏng
                        if (k != null) {
                            banKey(pos, k);
                            int n = fixTries.merge(pos, 1, Integer::sum);
                            if (n >= 2) strictReal.add(pos); // lần sau: hướng nhìn thật + đường chậm
                            if (n >= FIX_MAX) { giveUpPos(mc, pos, "đã sửa " + n + " lần vẫn sai"); continue; }
                        }
                        if (digFails.getOrDefault(pos, 0) >= DIG_MAX) { giveUpPos(mc, pos, "không đào tới được"); continue; }
                        if (digDone.getOrDefault(pos, 0) >= 8) { giveUpPos(mc, pos, "đào bỏ nhiều lần nhưng block sai cứ quay lại"); continue; }
                        wrongDig.add(pos);
                    }
                    scaffolds.add(pos);              // dọn như giàn giáo: đào bỏ block sai, sau đó vòng xây sẽ đặt lại đúng
                    fixMax = Math.max(fixMax, fixTries.getOrDefault(pos, 0));
                    fixCount++;
                    continue;
                }
                if (!unobtainable.isEmpty() && act == StateDiff.Act.PLACE) {   // món đã biết là không có -> bỏ qua êm
                    ItemStack pk = schem.getPickStack(sw, pos, false);
                    Item it = pk.isEmpty() ? schem.getBlock().asItem() : pk.getItem();
                    if (unobtainable.contains(it)) {
                        skippedByItem.merge(it, 1, Integer::sum);
                        skippedPos.computeIfAbsent(it, k -> new HashSet<>()).add(pos);
                        blacklist.add(pos);
                        continue;
                    }
                }
                if (layer == null) layer = pos.getY();
                if (deferred.contains(pos)) { hadDeferred = true; layerLeft++; continue; }
                int prio = act == StateDiff.Act.WATER ? 2 : (act == StateDiff.Act.PLACE || act == StateDiff.Act.PLACE_SLAB)
                        && !schem.getCollisionShape(sw, pos).isEmpty() ? 0 : 1;
                cands.add(new Cand(pos, act, prio));
            }

            if (fixCount > 0) {
                endChecked = false;
                Util.chat(mc, "Có §c" + fixCount + "§r block sai ở tầng Y=" + layer + " – đào bỏ rồi đặt lại đúng"
                        + (fixMax > 0 ? " (đã sửa " + fixMax + " lần, đổi cách đặt)." : "."));
                cleaningUp = true;
                cleanFinal = false;
                return null;
            }
            if (layer == null) { curLayer = Integer.MIN_VALUE; layerLeft = 0; return null; }   // xong hết
            if (layer != curLayer) {
                // lên tầng cao hơn: quét lại TOÀN BỘ block ảo một lần để chắc chắn tầng dưới không còn sót block nào
                if (curLayer != Integer.MIN_VALUE && layer > curLayer && layerCheckedFor != curLayer) {
                    layerCheckedFor = curLayer;
                    layerCheckPending = true;
                    scanner.startQuick(mc);
                    idleWait = true;
                    Util.chat(mc, "Tầng Y=" + curLayer + " đã xong – quét lại toàn bộ block ảo để chắc chắn không sót, rồi mới lên tầng Y=" + layer + ".");
                    return null;
                }
                // sang tầng mới: phá hết giàn giáo của tầng trước cho gọn (tự tìm đường thoát nếu bị kẹt)
                if (curLayer != Integer.MIN_VALUE && !scaffolds.isEmpty() && cleanedForLayer != layer) {
                    cleanedForLayer = layer;
                    cleaningUp = true;
                    cleanFinal = false;
                    return null;
                }
                startLayer(mc, layer, cands);
            }
            layerLeft = cands.size() + (hadDeferred ? countDeferred(layer) : 0);

            if (cands.isEmpty()) {
                if (!hadDeferred) { idleWait = waiting; return null; }
                deferred.clear();             // vòng thử lại các block lỗi của tầng này
                layerRound++;
                continue;
            }

            return cands;
        }
        return null;
    }

    private Task makeTask(MinecraftClient mc, WorldSchematic sw, Cand chosen) {
        ClientWorld w = mc.world;
        Util.status(mc, "Tầng Y=" + curLayer + " – còn " + layerLeft + " block" + (layerRound > 0 ? " (thử lại lần " + layerRound + ")" : ""));

        BlockPos best = chosen.pos();
        BlockState schem = sw.getBlockState(best);
        Task t = new Task();
        t.pos = best;
        t.want = schem;
        Set<String> bk = badKeys.get(best);
        if (bk != null) t.banned.addAll(bk);          // cách đã làm ra block sai ở ô này thì không dùng lại
        int ft = fixTries.getOrDefault(best, 0);
        t.ap = new Planner.Approach(ft >= 3 ? 6 : Config.approachMode, refYaw, rng.nextDouble() * Math.PI * 2);   // sai nhiều lần: đổi hẳn góc đứng
        switch (chosen.act()) {
            case PLACE -> {
                ItemStack pick = schem.getPickStack(sw, best, false);
                Item item = pick.isEmpty() ? schem.getBlock().asItem() : pick.getItem();
                if (item == Items.AIR) { blacklist.add(best); lastCollectTick = -1; return pickTask(mc, sw); }
                t.kind = Kind.PLACE; t.item = item;
            }
            case PLACE_SLAB -> {
                ItemStack pick = schem.getPickStack(sw, best, false);
                t.kind = Kind.CLICK; t.item = pick.getItem();
                boolean bottom = w.getBlockState(best).get(Properties.SLAB_TYPE) == SlabType.BOTTOM;
                t.needFace = bottom ? Direction.UP : Direction.DOWN;
            }
            case ADJUST -> { t.kind = Kind.CLICK; t.item = null; }
            case WATERLOG -> { t.kind = Kind.BUCKET; t.item = Items.WATER_BUCKET; }
            case WATER -> { t.kind = Kind.WATER; t.item = Items.WATER_BUCKET; }
            default -> { return null; }
        }
        return t;
    }

    private int countDeferred(int layer) {
        int n = 0;
        for (BlockPos p : deferred) if (p.getY() == layer && !blacklist.contains(p)) n++;
        return n;
    }

    /** Bắt đầu tầng mới: chọn góc quét gần người chơi nhất để đường đi liền mạch. */
    private void startLayer(MinecraftClient mc, int layer, List<Cand> cands) {
        curLayer = layer;
        layerTotal = cands.size();
        layerRound = 0;
        deferred.clear();
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPos p : targets) {
            if (p.getY() != layer) continue;
            minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
        }
        if (minX == Integer.MAX_VALUE) { minX = maxX = minZ = maxZ = 0; }
        Vec3d pp = Util.pos(mc.player);
        sweepMinZ = minZ; sweepMaxZ = maxZ;
        Planner.workBox = new int[]{minX, maxX, minZ, maxZ};
        sweepZFlip = Math.abs(pp.z - maxZ) < Math.abs(pp.z - minZ);
        sweepXFlip = Math.abs(pp.x - maxX) < Math.abs(pp.x - minX);

        // nhận diện SÀN ĐƯỜNG THẲNG: tầng là dải hẹp (<= 11) và dài (>= 2 lần bề rộng), kín phần lớn
        int cellsN = 0;
        for (BlockPos p : targets) if (p.getY() == layer) cellsN++;
        int dxn = maxX - minX + 1, dzn = maxZ - minZ + 1, wd = Math.min(dxn, dzn), ln = Math.max(dxn, dzn);
        road = cellsN > 0 && wd <= 11 && ln >= Math.max(3, 2 * wd) && cellsN >= wd * ln * 0.5;
        if (road) {
            roadX = dxn > dzn;
            roadW = wd; roadL = ln;
            int latMin = roadX ? minZ : minX, latMax = roadX ? maxZ : maxX;
            roadMin = roadX ? minX : minZ; roadMax = roadX ? maxX : maxZ;
            roadLats = wd <= 9 ? new int[]{latMin + (wd - 1) / 2} : new int[]{latMin + 4, latMax - 4};
            double pa = roadX ? pp.x : pp.z;
            roadFlip = Math.abs(pa - roadMax) < Math.abs(pa - roadMin);
        }
        strips = false;
        stripCur = -1;
        if (!road && cellsN >= 40 && wd > 11) {
            // sàn rộng: chia thành các HÀNG rộng 9 chạy dọc theo cạnh dài; mỗi hàng xử lý như sàn đường (đứng giữa hàng, đặt cả bề ngang 9 từ 1 chỗ),
            // xong hàng này mới sang hàng kế (đi rắn: hàng sau quay đầu ngược lại) -> ít đi lại nhất
            strips = true;
            roadX = dxn > dzn;
            roadL = ln;
            stLatMin = roadX ? minZ : minX; stLatMax = roadX ? maxZ : maxX;
            roadMin = roadX ? minX : minZ; roadMax = roadX ? maxX : maxZ;
            double pl = roadX ? pp.z : pp.x, pa = roadX ? pp.x : pp.z;
            stFlipLat = Math.abs(pl - stLatMax) < Math.abs(pl - stLatMin);
            stFlipAxis = Math.abs(pa - roadMax) < Math.abs(pa - roadMin);
            stN = (wd + 8) / 9;
            road = true;
            setStrip(0);
        }
        zones = strips || (!road && cellsN >= 40 && (dxn > ZONE || dzn > ZONE));
        if (zones && !strips) {
            zMinX = minX; zMinZ = minZ;
            zNx = (dxn + ZONE - 1) / ZONE; zNz = (dzn + ZONE - 1) / ZONE;
            zFlipX = Math.abs(pp.x - maxX) < Math.abs(pp.x - minX);
            zFlipZ = Math.abs(pp.z - maxZ) < Math.abs(pp.z - minZ);
        }
        zoneNow = -1;
        Planner.roadActive = road;
        Planner.roadAlongX = roadX;
        Planner.roadLats = road ? roadLats : new int[0];
    }

    // ---- chia KHU VỰC: tầng phẳng rộng chia ô 9x9, xây xong khu này mới sang khu kế (đi rắn theo khu)
    private static final int ZONE = 9;
    private boolean zones, zFlipX, zFlipZ;
    private int zMinX, zMinZ, zNx, zNz;
    private int zoneNow = -1;

    private boolean strips, stFlipLat, stFlipAxis;
    private int stLatMin, stLatMax, stN, stripCur = -1;

    private int stripRank(BlockPos p) {
        int lat = roadX ? p.getZ() : p.getX();
        int k = stFlipLat ? stLatMax - lat : lat - stLatMin;
        return Math.min(stN - 1, Math.max(0, k / 9));
    }

    /** Chuyển sang hàng i: cập nhật dòng đứng giữa hàng và chiều đi (rắn). */
    private void setStrip(int i) {
        stripCur = i;
        int lo, hi;
        if (!stFlipLat) { lo = stLatMin + 9 * i; hi = Math.min(stLatMax, lo + 8); }
        else { hi = stLatMax - 9 * i; lo = Math.max(stLatMin, hi - 8); }
        roadLats = new int[]{(lo + hi) / 2};
        roadW = hi - lo + 1;
        roadFlip = (i % 2 == 0) == stFlipAxis;
        Planner.roadLats = roadLats;
    }

    private int zoneRank(BlockPos p) {
        if (!zones) return 0;
        if (strips) return stripRank(p);
        int zx = Math.min(zNx - 1, Math.max(0, (p.getX() - zMinX) / ZONE)), zz = Math.min(zNz - 1, Math.max(0, (p.getZ() - zMinZ) / ZONE));
        if (zFlipX) zx = zNx - 1 - zx;
        if (zFlipZ) zz = zNz - 1 - zz;
        return zz * zNx + ((zz & 1) == 0 ? zx : zNx - 1 - zx);
    }

    private boolean road, roadX, roadFlip;
    private int roadW, roadL, roadMin, roadMax;
    private int[] roadLats = new int[0];
    private Vec3d nearPos = Vec3d.ZERO;

    private int roadRow(BlockPos p) { int a = roadX ? p.getX() : p.getZ(); return roadFlip ? roadMax - a : a - roadMin; }

    private int roadLat(BlockPos p) {
        int lat = roadX ? p.getZ() : p.getX(), best = 99;
        for (int l : roadLats) best = Math.min(best, Math.abs(lat - l));
        return best;
    }

    /** Thứ tự dự phòng khi không có chỗ đứng tối ưu: ô đã có điểm tựa, gần người chơi nhất (không chạy tới ô trơ trọi ở xa). */
    private int orderNear(Cand a, Cand b) {
        boolean sa = supported(a), sb = supported(b);
        if (sa != sb) return sa ? -1 : 1;
        if (zones) {
            int za = zoneRank(a.pos()), zb = zoneRank(b.pos());
            if (za != zb) return Integer.compare(za, zb);
        }
        if (a.prio() != b.prio()) return Integer.compare(a.prio(), b.prio());
        return Double.compare(Vec3d.ofCenter(a.pos()).squaredDistanceTo(nearPos), Vec3d.ofCenter(b.pos()).squaredDistanceTo(nearPos));
    }

    /** So sánh thứ tự xây: nhóm ưu tiên -> hàng (theo Z) -> theo X đảo chiều từng hàng (đường rắn). */
    /** Block đã có chỗ tựa (ít nhất 1 mặt giáp block thật) -> đặt được ngay mà không cần kính: xây từ rìa tựa dần vào giữa. */
    private boolean supported(Cand c) {
        if ((c.act() != StateDiff.Act.PLACE && c.act() != StateDiff.Act.WATER) || supW == null) return true;
        if (supTick != tick) { supMemo.clear(); supTick = tick; }
        Boolean m = supMemo.get(c.pos());
        if (m != null) return m;
        boolean ok = false;
        for (Direction d : Direction.values()) {
            BlockState s = supW.getBlockState(c.pos().offset(d));
            if (!s.isAir() && s.getFluidState().isEmpty()) { ok = true; break; }
        }
        supMemo.put(c.pos(), ok);
        return ok;
    }

    private int order(Cand a, Cand b) {
        boolean sa = supported(a), sb = supported(b);
        if (sa != sb) return sa ? -1 : 1;              // ô đã có điểm tựa luôn trước (ô chưa tựa được ở khu/hàng đầu không được chặn cả tầng)
        if (zones) {
            int za = zoneRank(a.pos()), zb = zoneRank(b.pos());
            if (za != zb) return Integer.compare(za, zb);
        }
        if (a.prio() != b.prio()) return Integer.compare(a.prio(), b.prio());
        if (road) {                                   // sàn đường thẳng: từng hàng ngang đường, từ giữa ra hai bên
            int qa = roadRow(a.pos()), qb = roadRow(b.pos());
            if (qa != qb) return Integer.compare(qa, qb);
            int la = roadLat(a.pos()), lb = roadLat(b.pos());
            if (la != lb) return Integer.compare(la, lb);
            return Long.compare(a.pos().asLong(), b.pos().asLong());
        }
        int ra = row(a.pos()), rb = row(b.pos());
        if (ra != rb) return Integer.compare(ra, rb);
        int ca = col(a.pos(), ra), cb = col(b.pos(), rb);
        if (ca != cb) return Integer.compare(ca, cb);
        return Long.compare(a.pos().asLong(), b.pos().asLong());
    }

    private int row(BlockPos p) { return sweepZFlip ? sweepMaxZ - p.getZ() : p.getZ() - sweepMinZ; }

    private int col(BlockPos p, int row) { return ((row & 1) == 0) != sweepXFlip ? p.getX() : -p.getX(); }

    // ------------------------------------------------------------------ chạy nhiệm vụ

    private void runTask(MinecraftClient mc, WorldSchematic sw, Task t) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        BlockState ws = w.getBlockState(t.pos);
        focus = t.pos;

        // không bao giờ đặt giàn giáo vào ô mà công trình cần cho block thật (ô chừa cho block chưa đặt)
        if (t.scaffold && !sw.getBlockState(t.pos).isAir()) {
            stack.remove(t);
            badSpots.add(t.pos);
            if (!stack.isEmpty()) stack.peek().phase = Phase.PLAN;
            return;
        }

        if (t.phase != Phase.PILLAR) {
            if (isDone(t, ws, sw)) { finish(mc, t, true); return; }
            if (isBlocked(t, ws, sw)) { finish(mc, t, false); return; }
        }

        switch (t.phase) {
            case PLAN -> plan(mc, sw, t);

            case MOVE -> {
                if (mover.failed()) {
                    mover.stop(mc);
                    if (++t.replans > 3) {
                        if (startEscape(mc, sw)) return;
                        fail(mc, t, "không đi tới được chỗ đứng");
                        return;
                    }
                    t.phase = Phase.PLAN;
                } else if (mover.arrived()) {
                    mover.stop(mc);
                    t.phase = Phase.AIM;
                } else if (!mover.busy()) {
                    t.phase = Phase.PLAN;          // mover không còn chạy (bị dừng giữa chừng) -> lập kế hoạch lại
                }
            }

            case AIM -> aim(mc, sw, t);

            case VERIFY -> {
                if (tick >= t.deadline) {            // chưa thấy block xuất hiện -> cách này không được
                    if (t.last != null) t.banned.add(t.last.key());
                    if (++t.fails >= Config.maxAttempts) fail(mc, t, "đặt không được sau nhiều cách");
                    else t.phase = Phase.PLAN;
                }
            }

            case PILLAR -> pillar(mc, sw, t);
        }
    }

    private boolean isDone(Task t, BlockState ws, WorldSchematic sw) {
        BlockState schem = sw.getBlockState(t.pos);
        return switch (t.kind) {
            case PLACE -> t.scaffold ? ws.getBlock() == t.want.getBlock() : ws.getBlock() == schem.getBlock();
            case CLICK -> t.before != null && !ws.equals(t.before);
            case BUCKET -> StateDiff.diff(ws, schem) == StateDiff.Act.DONE;
            case WATER -> StateDiff.isStillWater(ws);
        };
    }

    private boolean isBlocked(Task t, BlockState ws, WorldSchematic sw) {
        if (t.kind == Kind.PLACE) {
            Block expected = t.scaffold ? t.want.getBlock() : sw.getBlockState(t.pos).getBlock();
            return !ws.isReplaceable() && ws.getBlock() != expected;
        }
        if (t.kind == Kind.WATER) return !ws.isReplaceable() && !StateDiff.isStillWater(ws);
        return ws.getBlock() != sw.getBlockState(t.pos).getBlock();
    }

    private void finish(MinecraftClient mc, Task t, boolean ok) {
        stack.remove(t);
        mover.stop(mc);
        if (ok) {
            if (t.scaffold) scaffolds.add(t.pos);
            else {
                targetFails.remove(t.pos); deferred.remove(t.pos); badSpots.clear(); escapeCount = 0;
                if (t.kind == Kind.PLACE) {
                    markPlaced(t.pos);
                    if (t.last != null) {                 // chờ server cập nhật rồi kiểm tra lại trạng thái thật của block
                        recent.put(t.pos, tick + Math.max(3, Config.ackTicks));
                        recentKey.put(t.pos, t.last.key());
                    }
                    faceBlock(t.pos);
                }
            }
            nextActionTick = tick + (t.kind == Kind.CLICK ? Config.adjustDelayTicks : Config.delayTicks);
        } else {
            if (t.scaffold) badSpots.add(t.pos);
            else if (Config.fixWrong && fixable(mc.world, t.pos)) { /* có block khác chiếm ô: vòng sau coi là block sai và đào bỏ */ }
            else { blacklist.add(t.pos); giveUp.add(t.pos); }
        }
    }

    private void fail(MinecraftClient mc, Task t, String why) {
        mover.stop(mc);
        mc.options.jumpKey.setPressed(false);
        if (t.scaffold) {
            stack.remove(t);
            badSpots.add(t.pos);
            if (!stack.isEmpty()) stack.peek().phase = Phase.PLAN; // nhiệm vụ cha tìm cách khác
            return;
        }
        int n = targetFails.merge(t.pos, 1, Integer::sum);
        stack.clear();
        nextActionTick = Math.max(nextActionTick, tick + 2);     // lỗi liên tiếp không được làm mod chạy tìm đường nặng mỗi tick
        if (n >= Math.max(1, Config.layerRetries)) {
            blacklist.add(t.pos);
            giveUp.add(t.pos);             // cuối cùng sẽ thử lại một lần nữa
            deferred.remove(t.pos);
            Util.chat(mc, "§eBỏ qua " + t.pos.toShortString() + " (" + t.want.getBlock().getName().getString() + "): " + why);
        } else {
            deferred.add(t.pos);      // để sau, làm xong phần còn lại của tầng rồi thử lại
            badSpots.clear();
        }
    }

    // ------------------------------------------------------------------ PLAN

    private Planner.Solver solverFor(MinecraftClient mc, Task t, Set<BlockPos> extra) {
        return switch (t.kind) {
            case PLACE -> (eye, feet) -> Planner.solvePlace(mc, eye, feet, t.pos, t.want, t.item, extra, t.banned);
            case CLICK -> (eye, feet) -> Planner.solveClick(mc, eye, feet, t.pos, t.needFace, t.banned);
            case BUCKET -> (eye, feet) -> Planner.solveClick(mc, eye, feet, t.pos, null, t.banned);
            case WATER -> (eye, feet) -> Planner.solveWater(mc, eye, feet, t.pos, t.banned);
        };
    }

    /** Block kế bên vừa đặt (chờ server xác nhận) hoặc Printer đang đặt: chờ vài tick thay vì vội dựng giàn giáo kính. */
    private boolean waitForSupport(Task t) {
        if (t.planWait >= 8) return false;
        boolean pending = Spoofer.busy() || PrinterBridge.active();
        for (Direction d : Direction.values()) if (recent.containsKey(t.pos.offset(d))) pending = true;
        if (!pending) return false;
        t.planWait++;
        t.waitUntil = tick + 1;
        return true;
    }

    public boolean guiSuppressed() { return Config.noGui && enabled && !AutoBuilderMod.CHESTS.busy() && !buyer.busy(); }

    private void plan(MinecraftClient mc, WorldSchematic sw, Task t) {
        if (tick < t.waitUntil) return;
        if (t.item != null && !haveOrBuy(mc, t.item, t)) return;
        if (t.hub != null) {                       // đã chọn sẵn chỗ đứng tối ưu: đi thẳng tới đó
            Nav.Node hn = t.hub;
            t.hub = null;
            List<BlockPos> path = hn.path();
            if (!path.isEmpty()) { mover.follow(path); t.phase = Phase.MOVE; return; }
        }

        List<Vec3d> pend = new ArrayList<>();
        if (lastCollect != null) {
            Vec3d fc = Vec3d.ofCenter(t.pos);
            for (Cand c : lastCollect) {
                if (c.act() != StateDiff.Act.PLACE && c.act() != StateDiff.Act.PLACE_SLAB) continue;
                Vec3d v = Vec3d.ofCenter(c.pos());
                if (v.squaredDistanceTo(fc) <= 100) pend.add(v);
                if (pend.size() >= 400) break;
            }
        }
        Planner.pending = pend;
        // ô chưa có điểm tựa nào (kể cả ô vừa đặt chờ xác nhận): tìm đường / giàn giáo cũng vô ích -> không tính nặng, không chạy qua chạy lại.
        // Chỉ khi nó là cụm block LƠ LỬNG thật sự (cả cụm không dính block thật nào) mới bắc cầu kính; còn lại hoãn êm tới khi xây tới gần.
        if (t.kind == Kind.PLACE && !t.scaffold && !hasSupportNow(mc, t.pos)) {
            if (waitForSupport(t)) return;
            if (floatingGroup(mc, sw, t.pos) && trySupportChain(mc, sw, t)) return;
            unsupportedSkips++;
            if (explained.add(t.pos)) {
                whyText = t.pos.toShortString() + ": chưa có điểm tựa – xây tới gần sẽ tự làm";
                whyTick = tick;
            }
            if (layerRound >= Math.max(1, Config.layerRetries)) { fail(mc, t, "không có điểm tựa (các ô quanh nó không xây được)"); return; }   // đã thử lại nhiều vòng: bỏ qua, kẻo kẹt cả tầng
            deferred.add(t.pos);
            stack.clear();
            nextActionTick = Math.max(nextActionTick, tick + 1);
            return;
        }
        Planner.Found f = Planner.find(mc, sw, Vec3d.ofCenter(t.pos), solverFor(mc, t, Set.of()), t.ap);
        if (f != null) {
            t.found = f;
            if (f.path().isEmpty()) t.phase = Phase.AIM;
            else { mover.follow(f.path()); t.phase = Phase.MOVE; }
            return;
        }
        // ô cần đặt ở xa chỗ đi tới được: đi sát lại gần nhất có thể rồi lập kế hoạch lại (không đứng yên)
        if (advanceToward(mc, sw, t)) return;
        // không có cách trực tiếp -> thử giàn giáo làm điểm tựa, rồi dựng cột để leo
        if (t.kind == Kind.PLACE && !t.scaffold && waitForSupport(t)) return;
        // block lơ lửng (không có điểm tựa thật): bắc cầu kính từ chỗ có block thật tới sát nó rồi đặt
        if (t.kind == Kind.PLACE && !t.scaffold && floatingGroup(mc, sw, t.pos) && trySupportChain(mc, sw, t)) return;
        if (t.kind == Kind.PLACE && !t.scaffold && tryClimb(mc, sw, t)) return;
        if (t.kind == Kind.PLACE && trySupportScaffold(mc, sw, t)) return;
        if (tryPillar(mc, sw, t)) return;
        if (startEscape(mc, sw)) return;          // có thể đang bị kẹt trên cột / trong hộp kín
        if (t.kind == Kind.PLACE && !t.scaffold && explained.add(t.pos)) {
            // ô chưa đặt được lúc này (chưa có điểm tựa / ở xa): hoãn êm, làm các ô khác trước – không spam chat
            unsupportedSkips++;
            whyText = t.pos.toShortString() + ": " + Planner.explain(mc, mc.player.getEyePos(), t.pos, t.want, t.item);
            whyTick = tick;
            if (tick - lastExplainTick > 400) {
                lastExplainTick = tick;
                Util.chat(mc, "§7Đang hoãn " + unsupportedSkips + " ô chưa có điểm tựa/ở xa – xây tới gần sẽ tự làm tiếp. (ô đầu: "
                        + t.pos.toShortString() + ")");
            }
        }
        fail(mc, t, "không tìm được cách đặt hợp lệ (không xuyên tường, trong 4 block)");
    }

    private boolean advanceToward(MinecraftClient mc, WorldSchematic sw, Task t) {
        if (t.advances >= 5) return false;
        Vec3d tc = Vec3d.ofCenter(t.pos);
        double bd = mc.player.getEyePos().distanceTo(tc) - 1.5;
        Nav.Node best = null;
        for (Nav.Node n : new Nav(mc, sw).reachable(mc.player.getBlockPos(), 40, 6000, System.nanoTime() + 25_000_000L)) {
            if (n.cost == 0) continue;
            double d = Planner.eyeAt(n.pos).distanceTo(tc);
            if (d < bd) { bd = d; best = n; }
        }
        if (best == null || best.path().isEmpty()) return false;
        t.advances++;
        mover.follow(best.path());
        t.phase = Phase.MOVE;
        diag = "đi sát lại gần ô cần đặt";
        return true;
    }

    private final Set<BlockPos> explained = new HashSet<>();
    private int unsupportedSkips, lastExplainTick = -1000, whyTick = -1000;
    private String whyText = "";

    /**
     * Phần công trình đã xây nằm cao hơn mặt đất: dựng cột ngắn cạnh mép công trình rồi bước LÊN trên block đã đặt,
     * từ đó đi vào giữa mà xây (thay vì đi loanh quanh dưới đất). Mỗi mục tiêu chỉ thử 1 lần.
     */
    private boolean tryClimb(MinecraftClient mc, WorldSchematic sw, Task t) {
        if (t.climbed || curLayer == Integer.MIN_VALUE) return false;
        t.climbed = true;
        Item si = pickScaffoldItem(mc);
        if (si == null) return false;
        Nav nav = new Nav(mc, sw);
        long dl = System.nanoTime() + 60_000_000L;
        Nav.Node bestG = null;
        int bestH = 0;
        double bestC = Double.MAX_VALUE;
        for (Nav.Node g : nav.reachable(mc.player.getBlockPos(), 12, 2500, dl)) {
            for (Direction d : Direction.Type.HORIZONTAL) {
                BlockPos col = g.pos.offset(d);
                for (int dy = 2; dy <= 5; dy++) {
                    BlockPos feet = col.up(dy);
                    if (!nav.standable(feet) || !mc.world.getBlockState(feet.down()).isSolidBlock(mc.world, feet.down())) continue;
                    int h = dy - 1;
                    if (!columnFree(mc, sw, g.pos, h)) break;
                    double c = g.cost + dy * 2.0 + Planner.centerDist(feet) * 0.3;
                    if (c < bestC) { bestC = c; bestG = g; bestH = h; }
                    break;
                }
            }
            if (System.nanoTime() > dl) break;
        }
        if (bestG == null) return false;
        t.pBase = bestG.pos;
        t.pH = bestH;
        t.pK = 0;
        t.pStage = 0;
        t.phase = Phase.PILLAR;
        mover.follow(bestG.path());
        Util.chat(mc, "Trèo lên công trình: dựng cột " + bestH + " block cạnh mép để bước lên phần đã xây, rồi đi vào giữa.");
        return true;
    }

    /**
     * Block lơ lửng giữa không trung: tìm chuỗi ô trống ngắn nhất nối từ block thật tới sát ô cần đặt (ưu tiên đi ngang),
     * rồi đặt kính vào ô nằm sát block thật. Đặt xong gọi lại -> chuỗi ngắn đi 1 ô, cứ thế tới khi ô cần đặt có điểm tựa.
     * Kính là giàn giáo nên sau đó được dọn lại như bình thường.
     */
    private boolean trySupportChain(MinecraftClient mc, WorldSchematic sw, Task t) {
        if (t.chain >= 14) return false;
        ClientWorld w = mc.world;
        for (Direction d : Direction.values()) {            // đã có điểm tựa thật rồi -> không cần cầu
            BlockState ns = w.getBlockState(t.pos.offset(d));
            if (!ns.isAir() && ns.getFluidState().isEmpty()) return false;
        }
        Item si = pickScaffoldItem(mc);
        if (si == null) return false;

        // Dijkstra ngược từ ô cần đặt: đi ngang tốn 1, đi dọc tốn 3 (cầu ngang thì bước lên đi tiếp được)
        java.util.PriorityQueue<Object[]> pq = new java.util.PriorityQueue<>((a, b) -> Integer.compare((int) a[1], (int) b[1]));
        Map<BlockPos, BlockPos> from = new HashMap<>();
        Map<BlockPos, Integer> dist = new HashMap<>();
        pq.add(new Object[]{t.pos, 0});
        dist.put(t.pos, 0);
        BlockPos found = null;
        int guard = 0;
        while (!pq.isEmpty() && guard++ < 6000) {
            Object[] cur = pq.poll();
            BlockPos cp = (BlockPos) cur[0];
            int cd = (int) cur[1];
            if (cd > dist.getOrDefault(cp, Integer.MAX_VALUE)) continue;
            if (!cp.equals(t.pos)) {
                for (Direction d : Direction.values()) {
                    BlockPos q = cp.offset(d);
                    if (q.equals(t.pos)) continue;
                    BlockState qs = w.getBlockState(q);
                    if (!qs.isAir() && qs.getFluidState().isEmpty() && !from.containsKey(q)) { found = cp; break; }
                }
                if (found != null) break;
            }
            if (cd >= 40) continue;
            for (Direction d : Direction.values()) {
                BlockPos q = cp.offset(d);
                if (Math.abs(q.getX() - t.pos.getX()) > 14 || Math.abs(q.getZ() - t.pos.getZ()) > 14 || Math.abs(q.getY() - t.pos.getY()) > 10) continue;
                if (!w.getBlockState(q).isReplaceable() || !w.getBlockState(q).getFluidState().isEmpty()) continue;
                if (!sw.getBlockState(q).isAir() || blacklist.contains(q) || badSpots.contains(q)) continue;
                int nd = cd + (d.getAxis() == Direction.Axis.Y ? 3 : 1);
                if (nd < dist.getOrDefault(q, Integer.MAX_VALUE)) {
                    dist.put(q, nd);
                    from.put(q, cp);
                    pq.add(new Object[]{q, nd});
                }
            }
        }
        if (found == null || scaffoldOnStack(found)) return false;

        t.chain++;
        Task st = new Task();
        st.kind = Kind.PLACE;
        st.pos = found;
        st.want = ((BlockItem) si).getBlock().getDefaultState();
        st.item = si;
        st.scaffold = true;
        st.depth = 3;
        stack.push(st);
        diag = "bắc cầu kính tới block lơ lửng";
        return true;
    }

    private boolean hasSupportNow(MinecraftClient mc, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos q = pos.offset(d);
            if (recent.containsKey(q)) return true;
            BlockState st = mc.world.getBlockState(q);
            if (!st.isAir() && st.getFluidState().isEmpty()) return true;
        }
        return false;
    }

    /** Cụm block ảo dính liền với start (tối đa 150 ô) mà KHÔNG có ô nào chạm/đã là block thật -> thật sự lơ lửng, cần cầu. */
    private boolean floatingGroup(MinecraftClient mc, WorldSchematic sw, BlockPos start) {
        ArrayDeque<BlockPos> q = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
        q.add(start); seen.add(start);
        while (!q.isEmpty()) {
            BlockPos cur = q.poll();
            BlockState cw = mc.world.getBlockState(cur);
            if (!cw.isAir() && cw.getFluidState().isEmpty() && !scaffolds.contains(cur)) return false;
            for (Direction d : Direction.values()) {
                BlockPos n = cur.offset(d);
                if (seen.contains(n)) continue;
                if (!sw.getBlockState(n).isAir()) {
                    if (seen.size() >= 150) return false;
                    seen.add(n); q.add(n);
                    continue;
                }
                BlockState ws = mc.world.getBlockState(n);
                if (!ws.isAir() && ws.getFluidState().isEmpty() && !scaffolds.contains(n)) return false;
            }
        }
        return true;
    }

    private boolean trySupportScaffold(MinecraftClient mc, WorldSchematic sw, Task t) {
        if (t.depth >= 3) return false;
        Item si = pickScaffoldItem(mc);
        if (si == null) return false;

        BlockPos bestS = null;
        double bestC = Double.MAX_VALUE;
        for (Direction d : Direction.values()) {
            BlockPos s = t.pos.offset(d);
            if (badSpots.contains(s) || scaffoldOnStack(s)) continue;
            if (!mc.world.getBlockState(s).isReplaceable()) continue;
            if (!sw.getBlockState(s).isAir()) continue;               // không chiếm chỗ của block thật sau này
            Planner.Found f = Planner.find(mc, sw, Vec3d.ofCenter(t.pos), solverFor(mc, t, Set.of(s)));
            if (f == null) continue;
            double c = f.cost() + (d == Direction.DOWN ? 0 : 1) - 1.5 * pendingNeighbours(mc, sw, s, t.pos);
            if (c < bestC) { bestC = c; bestS = s; }
        }
        if (bestS == null) return false;

        Task st = new Task();
        st.kind = Kind.PLACE;
        st.pos = bestS;
        st.want = ((BlockItem) si).getBlock().getDefaultState();
        st.item = si;
        st.scaffold = true;
        st.depth = t.depth + 1;
        stack.push(st);
        return true;
    }

    /** Số block kế bên ô s còn cần xây (ngoài chính nó): giàn giáo đặt chỗ nhiều block cần tựa sẽ được dùng lại -> gọn hơn. */
    private int pendingNeighbours(MinecraftClient mc, WorldSchematic sw, BlockPos s, BlockPos self) {
        int n = 0;
        for (Direction d : Direction.values()) {
            BlockPos q = s.offset(d);
            if (q.equals(self) || sw.getBlockState(q).isAir() || blacklist.contains(q)) continue;
            StateDiff.Act a = StateDiff.diff(mc.world.getBlockState(q), sw.getBlockState(q));
            if (a == StateDiff.Act.PLACE || a == StateDiff.Act.PLACE_SLAB) n++;
        }
        return n;
    }

    private boolean scaffoldOnStack(BlockPos p) {
        for (Task x : stack) if (x.pos.equals(p)) return true;
        return false;
    }

    private boolean tryPillar(MinecraftClient mc, WorldSchematic sw, Task t) {
        Item si = pickScaffoldItem(mc);
        if (si == null) return false;
        Nav nav = new Nav(mc, sw);
        Vec3d center = Vec3d.ofCenter(t.pos);

        Nav.Node bestN = null;
        int bestH = 0;
        double bestC = Double.MAX_VALUE;
        int checked = 0;
        for (Nav.Node n : nav.reachable(mc.player.getBlockPos(), 8, 600)) {
            double hx = n.pos.getX() + 0.5 - center.x, hz = n.pos.getZ() + 0.5 - center.z;
            if (Math.sqrt(hx * hx + hz * hz) > Config.reach) continue;
            if (++checked > 60) break;
            for (int h = 1; h <= 8; h++) {
                if (!columnFree(mc, sw, n.pos, h)) break;
                BlockPos stand = n.pos.up(h);
                Vec3d eye = Planner.eyeAt(stand);
                if (eye.distanceTo(center) > Config.reach + 1.0) continue;
                if (solverFor(mc, t, Set.of()).solve(eye, Planner.feetAt(stand)) != null) {
                    double c = n.cost + h * 3.0;
                    if (c < bestC) { bestC = c; bestN = n; bestH = h; }
                    break;
                }
            }
        }
        if (bestN == null) return false;

        t.pBase = bestN.pos;
        t.pH = bestH;
        t.pK = 0;
        t.pStage = 0;
        t.phase = Phase.PILLAR;
        mover.follow(bestN.path());
        Util.chat(mc, "Dựng cột " + bestH + " block để leo tới " + t.pos.toShortString());
        return true;
    }

    private boolean columnFree(MinecraftClient mc, WorldSchematic sw, BlockPos base, int h) {
        for (int k = 0; k <= h + 1; k++) {
            BlockPos c = base.up(k);
            if (!mc.world.getBlockState(c).isReplaceable() && k > 0) return false;
            if (!sw.getBlockState(c).isAir()) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ AIM + bấm

    private Vec3d sweepSteer;
    private BlockPos sweepSteerPos;
    private int creepUntil;

    /** Bò chậm (ngồi) về phía (dx, dz) bằng phím tiến/lùi/trái/phải theo hướng đầu hiện tại. */
    private void creepTo(MinecraftClient mc, double dx, double dz) {
        ClientPlayerEntity p = mc.player;
        creepUntil = tick + 2;
        float want = (float) (MathHelper.atan2(dz, dx) * 57.2957795 - 90.0);
        double rad = Math.toRadians(MathHelper.wrapDegrees(want - p.getYaw()));
        double f = Math.cos(rad), sd = Math.sin(rad);
        mc.options.forwardKey.setPressed(f > 0.38);
        mc.options.backKey.setPressed(f < -0.38);
        mc.options.rightKey.setPressed(sd > 0.38);
        mc.options.leftKey.setPressed(sd < -0.38);
        mc.options.sneakKey.setPressed(true);
        sneakHeld = true;
    }

    private void creepStop(MinecraftClient mc) {
        mc.options.forwardKey.setPressed(false);
        mc.options.backKey.setPressed(false);
        mc.options.leftKey.setPressed(false);
        mc.options.rightKey.setPressed(false);
        creepUntil = tick + 40;          // giữ ngồi thêm một lúc để không tuột khỏi mép
    }

    private void aim(MinecraftClient mc, WorldSchematic sw, Task t) {
        ClientPlayerEntity p = mc.player;

        // chỗ đứng chìa mép (bắc cầu): bò từ từ (ngồi) tới đúng toạ độ rồi mới đặt
        if (t.found != null && t.found.stand() != null && t.standTicks >= 0) {
            Vec3d st = t.found.stand();
            double dx = st.x - p.getX(), dz = st.z - p.getZ();
            if (p.getY() < st.y - 0.6) t.standTicks = 100;        // tuột khỏi mép: bỏ kiểu chìa mép, lập kế hoạch lại
            if (Math.hypot(dx, dz) > 0.07 && ++t.standTicks < 80) { creepTo(mc, dx, dz); return; }
            creepStop(mc);
            t.standTicks = -1;
        }

        // tính lại kế hoạch từ vị trí mắt THỰC TẾ
        Planner.Plan pl = solverFor(mc, t, Set.of()).solve(p.getEyePos(), Util.pos(p));
        if (pl == null) {
            if (++t.replans > 4) { if (t.last != null) t.banned.add(t.last.key()); t.replans = 0; t.fails++; }
            if (t.fails >= Config.maxAttempts) fail(mc, t, "không còn cách nào nhìn thấy điểm bấm");
            else t.phase = Phase.PLAN;
            return;
        }

        if (t.item != null) {
            Util.Sel s = Util.select(mc, t.item);
            if (s == Util.Sel.WAIT) return;
            if (s == Util.Sel.MISSING) { t.phase = Phase.PLAN; return; }
        }

        boolean spoof = t.kind == Kind.PLACE && Planner.isSpoofed(pl);
        if (spoof && Spoofer.busy()) return;                    // chờ lần đặt ảo trước đi hết

        // quay đầu mượt về hướng điểm bấm, quay XONG và đứng yên rồi mới đặt
        if (Config.rotateHead) {
            lookPoint = null;                                  // đang tự canh hướng đặt, không để "đầu theo block" tranh quyền
            // luôn nhìn vào ĐIỂM TỰA (điểm bấm) trước khi đặt, kể cả khi hướng đặt gửi cho server là hướng ảo
            float[] tr = spoof ? Planner.rot(p.getEyePos(), pl.hit()) : new float[]{pl.yaw(), pl.pitch()};
            float dy = MathHelper.wrapDegrees(tr[0] - p.getYaw());
            float dp = tr[1] - p.getPitch();
            float step = Config.aimSpeed;
            if (Math.abs(dy) > 1.0f || Math.abs(dp) > 1.0f) {
                Util.look(mc, p.getYaw() + MathHelper.clamp(dy, -step, step),
                        p.getPitch() + MathHelper.clamp(dp, -step, step));
                t.aimSettle = 0;
                return;
            }
            Util.look(mc, tr[0], tr[1]);                      // khớp chính xác hướng nhìn
            if (t.aimSettle++ < Config.aimSettleTicks) return; // giữ yên vài tick cho server nhận hướng
        } else {
            Util.look(mc, pl.yaw(), pl.pitch());
        }
        t.aimSettle = 0;

        t.before = mc.world.getBlockState(t.pos);
        t.last = pl;
        if (t.kind == Kind.PLACE && !t.scaffold) lastKey.put(t.pos, pl.key());
        t.deadline = tick + Config.ackTicks;
        t.phase = Phase.VERIFY;
        BlockHitResult hit = new BlockHitResult(pl.hit(), pl.face(), pl.clicked(), false);
        if (t.kind == Kind.BUCKET || t.kind == Kind.WATER) Util.useItem(mc);
        else if (spoof) {
            Spoofer.arm(pl.yaw(), pl.pitch());                 // hướng ảo đi cùng gói di chuyển kế tiếp, bấm đặt ngay sau đó
            Spoofer.add(hit, t.item);
            t.deadline = tick + Config.ackTicks + 3;
            faceBlock(t.pos);
        }
        else Util.useBlock(mc, hit, t.kind == Kind.PLACE && Util.needsSneak(mc, hit.getBlockPos()));
    }

    // ------------------------------------------------------------------ dựng cột

    private void pillar(MinecraftClient mc, WorldSchematic sw, Task t) {
        ClientPlayerEntity p = mc.player;
        ClientWorld w = mc.world;

        if (t.pStage == 0) {
            if (mover.failed()) { mover.stop(mc); fail(mc, t, "không đi tới được chỗ dựng cột"); return; }
            if (mover.busy()) return;
            mover.stop(mc);
            t.pStage = 1;
            t.pStart = tick;
        }

        if (tick - t.pStart > 400) { mover.holdJump(mc, false); fail(mc, t, "dựng cột quá lâu"); return; }
        if (t.pK >= t.pH) { mover.holdJump(mc, false); t.phase = Phase.PLAN; t.pStage = 0; return; }

        Item si = pickScaffoldItem(mc);
        if (si == null || !haveOrBuy(mc, si, t)) { mover.holdJump(mc, false); return; }
        if (Util.select(mc, si) != Util.Sel.READY) { mover.holdJump(mc, false); return; }

        BlockPos cell = t.pBase.up(t.pK);
        if (!w.getBlockState(cell).isReplaceable()) {      // ô này đã có block -> sang ô kế
            scaffolds.add(cell);
            t.pK++;
            mover.holdJump(mc, false);
            return;
        }
        // đứng đúng cột
        if (Math.abs(p.getX() - (cell.getX() + 0.5)) > 0.35 || Math.abs(p.getZ() - (cell.getZ() + 0.5)) > 0.35) {
            Util.status(mc, "Đứng giữa cột để dựng...");
        }
        lookPoint = null;
        Util.look(mc, p.getYaw(), 90f);
        if (p.isOnGround()) {
            mover.holdJump(mc, true);
        } else if (p.getY() >= cell.getY() + 1.1) {         // đã lên đủ cao (chừa biên cho độ trễ server), ô dưới chân đã trống
            mover.holdJump(mc, false);
            Vec3d hit = new Vec3d(cell.getX() + 0.5, cell.getY(), cell.getZ() + 0.5);
            Util.useBlock(mc, new BlockHitResult(hit, Direction.UP, cell.down(), false), false);
        }
    }

    // ------------------------------------------------------------------ kho đồ + mua

    private boolean haveOrBuy(MinecraftClient mc, Item item, Task t) {
        if (Util.count(mc.player, item) > 0) return true;
        if (Config.useChests && !chestTried.contains(item) && AutoBuilderMod.CHESTS.hasStock(mc, item)) {
            chestTried.add(item);
            chestItem = item;
            AutoBuilderMod.CHESTS.startFetch(mc, item, Math.max(1, Math.min(remainingNeed(mc, item), Util.freeSpace(mc.player, item))));
            return false;
        }
        if (!Config.autoBuy || !approved || unobtainable.contains(item)) {
            skipMissing(mc, t, item);
            return false;
        }
        if (spentSinceStart() >= budgetCap) {
            Util.chat(mc, "§cĐã chạm ngân sách đã đồng ý (" + Util.money(budgetCap) + "). Dừng mua thêm.");
            Config.autoBuy = false;
            return false;
        }
        // bắt đầu nạp hàng: mua LIÊN TIẾP nhiều stack cho tới khi đủ số lượng còn cần (hoặc đầy kho) rồi mới làm tiếp
        restockItem = item;
        restockGoal = Math.max(1, Math.min(remainingNeed(mc, item), Util.freeSpace(mc.player, item)));
        restockFails = 0;
        restockWait = 0;
        restockBusy = buyer.start(mc, item);
        return false;
    }

    private int restockGoal, restockFails, restockWait;
    private boolean restockBusy;
    private Item restockItem;

    /** Mỗi tick khi đang nạp hàng: mua tiếp nếu chưa đủ; đủ rồi (hoặc hết cách) thì thôi. */
    private void restockStep(MinecraftClient mc) {
        if (restockBusy) {                      // vừa mua xong 1 lần
            if (buyer.busy()) return;
            if (restockWait == 0) restockWait = tick + 4;       // chờ server cập nhật kho
            if (tick < restockWait) return;
            restockBusy = false;
            if (buyer.lastSucceeded()) { restockFails = 0; buyTries.remove(restockItem); }
            else restockFails++;
        }
        int have = Util.count(mc.player, restockItem);
        Item it = restockItem;
        if (have >= restockGoal || Util.freeSpace(mc.player, it) <= 0) {
            Util.chat(mc, "Đã đủ §e" + Util.englishName(it) + "§r: có " + have + " (cần nạp " + restockGoal + ").");
            restockItem = null;
            return;
        }
        if (restockFails >= Math.max(1, Config.buyMaxTries)) {
            if (have <= 0) { unobtainable.add(it); }
            Util.chat(mc, "§eKhông mua thêm được §f" + Util.englishName(it) + "§e (có " + have + "/" + restockGoal + ").");
            restockItem = null;
            return;
        }
        if (spentSinceStart() >= budgetCap) {
            Util.chat(mc, "§cĐã chạm ngân sách đã đồng ý (" + Util.money(budgetCap) + "). Dừng mua thêm.");
            Config.autoBuy = false;
            restockItem = null;
            return;
        }
        restockWait = 0;
        restockBusy = buyer.start(mc, it);
    }

    /** Số cái của item còn cần cho các block chưa xây. */
    private int remainingNeed(MinecraftClient mc, Item item) {
        WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
        if (sw == null) return 1;
        int n = 0;
        for (BlockPos pos : targets) {
            if (blacklist.contains(pos)) continue;
            BlockState s = sw.getBlockState(pos);
            StateDiff.Act a = StateDiff.diff(mc.world.getBlockState(pos), s);
            if (item == Items.WATER_BUCKET) {
                if (a == StateDiff.Act.WATERLOG || a == StateDiff.Act.WATER
                        || (a == StateDiff.Act.PLACE && s.contains(Properties.WATERLOGGED) && s.get(Properties.WATERLOGGED))) n++;
                continue;
            }
            if (a != StateDiff.Act.PLACE && a != StateDiff.Act.PLACE_SLAB) continue;
            ItemStack pk = s.getPickStack(sw, pos, false);
            Item it = pk.isEmpty() ? s.getBlock().asItem() : pk.getItem();
            if (it == item) n++;
        }
        return Math.max(n, 1);
    }


    /** Thiếu vật phẩm mà không mua được: bỏ qua vị trí này, báo 1 lần cho mỗi loại, các vị trí khác cần nó sẽ bị bỏ qua êm. */
    private void skipMissing(MinecraftClient mc, Task t, Item item) {
        int n = skippedByItem.merge(item, 1, Integer::sum);
        if (n == 1) {
            Util.chat(mc, "§eKhông có §f" + Util.englishName(item) + "§e ("
                    + (approved && Config.autoBuy ? "hết hàng ở /ah hoặc không mua được" : "không có trong kho, đang ở chế độ không mua")
                    + ") – bỏ qua mọi vị trí cần nó.");
        }
        if (!approved || !Config.autoBuy) unobtainable.add(item);
        mover.stop(mc);
        mc.options.jumpKey.setPressed(false);
        if (t.scaffold) {
            stack.remove(t);
            badSpots.add(t.pos);
            if (!stack.isEmpty()) stack.peek().phase = Phase.PLAN;
        } else {
            stack.clear();
            blacklist.add(t.pos);
            skippedPos.computeIfAbsent(item, k -> new HashSet<>()).add(t.pos);
        }
    }

    private String missingSummary() {
        if (skippedByItem.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("\n§eCòn thiếu (cần tự kiếm): ");
        boolean first = true;
        for (Map.Entry<Item, Integer> e : skippedByItem.entrySet()) {
            if (!first) sb.append(", ");
            sb.append(Util.englishName(e.getKey())).append(" ×").append(e.getValue());
            first = false;
        }
        return sb.toString();
    }

    private Item pickScaffoldItem(MinecraftClient mc) {
        List<Item> list = new ArrayList<>();
        for (String s : Config.scaffoldItems.split(",")) {
            Item it = Registries.ITEM.get(Identifier.of(s.trim()));
            if (it instanceof BlockItem) list.add(it);
        }
        if (Config.scaffoldGlass && Util.count(mc.player, Items.GLASS) > 0) return Items.GLASS;   // kính: nhìn xuyên qua, đào là vỡ ngay
        if (list.isEmpty()) return null;
        for (Item it : list) if (Util.count(mc.player, it) > 0) return it;
        for (Item it : list) if (!unobtainable.contains(it)) return it;   // chưa có trong kho: thử mua (nếu được phép)
        return null;
    }

    // ------------------------------------------------------------------ dọn giàn giáo

    private int cleanDigStart = -1, cleanNull;

    /** Bỏ 1 ô khỏi danh sách đào (không đào tới được / quá lâu). Nếu là block sai thì ghi 1 lần thất bại để không lặp mãi. */
    private void digFail(BlockPos pos) {
        scaffolds.remove(pos);
        if (wrongDig.remove(pos)) digFails.merge(pos, 1, Integer::sum);
        cleanTarget = null;
        cleanDigStart = -1;
        cleanNull = 0;
        mover.stop(MinecraftClient.getInstance());
    }

    private void cleanupStep(MinecraftClient mc) {
        ClientWorld w = mc.world;
        ClientPlayerEntity p = mc.player;
        WorldSchematic sw0 = SchematicWorldHandler.getSchematicWorld();
        lookPoint = null;                                   // đang dọn/đào: tự canh hướng nhìn
        for (BlockPos q : wrongDig) if (w.getBlockState(q).isReplaceable()) digDone.merge(q, 1, Integer::sum);
        scaffolds.removeIf(sp -> w.getBlockState(sp).isReplaceable());
        if (sw0 != null) {
            // block sai đã tự đúng (server vừa cập nhật) -> khỏi đào
            scaffolds.removeIf(q -> wrongDig.contains(q)
                    && StateDiff.diff(w.getBlockState(q), sw0.getBlockState(q)) != StateDiff.Act.BLOCKED);
        }
        wrongDig.removeIf(q -> !scaffolds.contains(q));
        if (scaffolds.isEmpty()) {
            cleaningUp = false;
            cleanTarget = null;
            cleanDigStart = -1;
            mover.stop(mc);
            mc.interactionManager.cancelBlockBreaking();
            if (!cleanFinal) return;                 // dọn giữa các tầng: xong thì xây tiếp
            cleanFinal = false;
            finishOrRevive(mc);                      // hết giàn giáo: thử lại ô bỏ cuộc / quét kiểm tra lần cuối / báo hoàn thành
            return;
        }

        // đang đứng trên giàn giáo -> đào xuống (rơi xuống ô thấp hơn)
        BlockPos below = p.getBlockPos().down();
        if (p.isOnGround() && scaffolds.contains(below)) {
            mover.stop(mc);
            focus = below;
            if (!Util.turnTo(mc, p.getYaw(), 90f, Math.max(Config.aimSpeed, 35))) return;
            Util.bestTool(mc, w.getBlockState(below));
            mc.interactionManager.updateBlockBreakingProgress(below, Direction.UP);
            p.swingHand(Hand.MAIN_HAND);
            return;
        }

        if (cleanTarget == null || !scaffolds.contains(cleanTarget)) {
            BlockPos hi = null;
            for (BlockPos s : scaffolds) if (hi == null || s.getY() > hi.getY()) hi = s;
            WorldSchematic sw = SchematicWorldHandler.getSchematicWorld();
            final BlockPos hiF = hi;
            Planner.Found f = Planner.find(mc, sw, Vec3d.ofCenter(hiF), (eye, feet) -> Planner.solveClick(mc, eye, feet, hiF, null, Set.of()));
            if (f == null) {
                if (startEscape(mc, sw)) return;       // có thể đang kẹt: tự thoát rồi dọn tiếp
                Util.chat(mc, "§eKhông " + (wrongDig.contains(hi) ? "đào tới được block sai" : "dọn được giàn giáo") + " ở " + hi.toShortString());
                digFail(hi);
                return;
            }
            cleanTarget = hi;
            cleanFound = f;
            cleanDeadline = tick + 300;
            cleanDigStart = -1;
            if (!f.path().isEmpty()) mover.follow(f.path());
            return;
        }
        focus = cleanTarget;
        if (tick > cleanDeadline) { digFail(cleanTarget); return; }
        if (mover.busy()) return;
        if (mover.failed()) { mover.stop(mc); digFail(cleanTarget); return; }

        Planner.Plan pl = Planner.solveClick(mc, p.getEyePos(), Util.pos(p), cleanTarget, null, Set.of());
        if (pl == null) {                                      // từ chỗ này không thấy được: chọn lại, nhưng không lặp mãi
            if (++cleanNull > 30) digFail(cleanTarget); else cleanTarget = null;
            return;
        }
        cleanNull = 0;
        if (cleanDigStart < 0) { cleanDigStart = tick; cleanDeadline = tick + 400; }   // tới nơi: cho thêm thời gian đào (block cứng)
        if (!Util.turnTo(mc, pl.yaw(), pl.pitch(), Math.max(Config.aimSpeed, 35))) return;   // xoay đầu về block cần đào rồi mới đào
        Util.bestTool(mc, w.getBlockState(cleanTarget));
        mc.interactionManager.updateBlockBreakingProgress(cleanTarget, pl.face());
        p.swingHand(Hand.MAIN_HAND);
    }
}
