package vn.shopbuyer;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.c2s.play.ClickSlotC2SPacket;
import net.minecraft.network.packet.c2s.play.CloseHandledScreenC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Một lượt mua đầy kho cho 1 module. Chạy hoàn toàn theo GÓI MẠNG (trên luồng mạng, không chờ tick/khung hình):
 * /shop -> bấm GEAR -> bấm món -> bấm số lượng -> XÁC NHẬN -> (server mở lại GEAR) -> lặp.
 * Sau khi học được vị trí các nút ở lượt đầu, các lượt sau được GỬI DỒN (đoán trước syncId của menu kế) rồi mới chờ xác nhận.
 */
public final class ShopRun {

    public static volatile ShopRun cur;

    private static final ScheduledExecutorService SCHED = Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "shopbuyer"); t.setDaemon(true); return t; });
    static final int STACK = 64;
    static final long STALL_MS = 800, BURST_STALL_MS = 600, TOTAL_MS = 20000;

    final Module mod;
    final long started = System.currentTimeMillis();
    final int startCount;
    final int wanted;                           // số item muốn mua (đầy kho)
    int remaining;
    int round;

    private final Map<Integer, String> titles = new ConcurrentHashMap<>();
    private final Set<Integer> acted = ConcurrentHashMap.newKeySet();
    private volatile long lastProgress = System.currentTimeMillis();
    private volatile int lastSync = -1, lastRev;
    private volatile List<ItemStack> lastContents = List.of();
    private int burstExpect = -1;
    private int retries;
    private boolean finished;
    private int cycles;
    private int shopTries;
    private boolean buyPending;                 // đã bấm mua nhưng server chưa mở lại GEAR
    private int lastBuyGot;
    private String stage = "bắt đầu";

    // đã học
    private int gearSlot = -1, itemSlot = -1, confirmSlot = -1;
    private int[] qtySlots;
    private int learnedQ = -1;

    private ShopRun(Module mod, int wanted, int startCount) {
        this.mod = mod; this.wanted = wanted; this.remaining = wanted; this.startCount = startCount;
    }

    // ---------------------------------------------------------------- khởi động / dừng (luồng chính)

    public static void start(MinecraftClient mc, Module m) {
        if (ShopConfig.nightMode) { NightShop.start(mc, m); return; }
        if (cur != null) { stop(mc, "Đã dừng mua " + cur.mod.label + "."); return; }
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        int cap = capacity(mc, m);
        if (ShopConfig.amount(m) > 0) cap = Math.min(cap, ShopConfig.amount(m));
        if (cap <= 0) { say(mc, "Kho đã đầy " + m.label + " – không cần mua."); return; }
        ShopRun r = new ShopRun(m, cap, count(mc, m));
        cur = r;
        r.sendShop(mc);                                  // việc ĐẦU TIÊN: gõ /shop
        say(mc, "§7/shop§r → mua " + cap + " " + m.label + " (đầy kho)...");
    }

    /** Gõ /shop (sau độ trễ khởi động nếu có). */
    private void sendShop(MinecraftClient mc) {
        lastProgress = System.currentTimeMillis() + ShopConfig.startDelayMs;
        Runnable go = () -> mc.execute(() -> {
            if (cur == this && mc.getNetworkHandler() != null) {
                lastProgress = System.currentTimeMillis();
                typeCommand(mc, (shopTries++ % 2 == 0) ? "/shop open gear" : "/shop");
            }
        });
        if (ShopConfig.startDelayMs > 0) SCHED.schedule(go, ShopConfig.startDelayMs, TimeUnit.MILLISECONDS);
        else go.run();
    }

    /** Giả lập đúng như người chơi: mở khung chat, gõ lệnh, bấm Enter (đi qua ChatScreen của game, có lưu lịch sử chat). */
    private static void typeCommand(MinecraftClient mc, String text) {
        net.minecraft.client.gui.screen.Screen before = mc.currentScreen;
        try {
            net.minecraft.client.gui.screen.ChatScreen cs = new net.minecraft.client.gui.screen.ChatScreen(text);
            mc.setScreen(cs);
            cs.sendMessage(text, true);
            if (mc.currentScreen == cs) mc.setScreen(before);
        } catch (Throwable t) {
            if (mc.currentScreen instanceof net.minecraft.client.gui.screen.ChatScreen) mc.setScreen(before);
            if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatCommand(text.substring(1));
        }
    }

    public static void stop(MinecraftClient mc, String why) {
        if (NightShop.active()) { NightShop.stop(mc); return; }
        ShopRun r = cur;
        cur = null;
        if (r != null && r.lastSync > 0 && mc.getNetworkHandler() != null) mc.getNetworkHandler().sendPacket(new CloseHandledScreenC2SPacket(r.lastSync));
        if (why != null) say(mc, why);
    }

    /** Gọi mỗi tick (luồng chính): giám sát kẹt/quá giờ. */
    public static void tick(MinecraftClient mc) {
        ShopRun r = cur;
        if (r == null) return;
        r.watchdog(mc);
    }

    // ---------------------------------------------------------------- gói mạng (luồng mạng)

    public static boolean active() { return cur != null; }

    public static void onOpen(int syncId, String title) {
        ShopRun r = cur;
        if (r == null) return;
        r.titles.put(syncId, Text2.norm(title));
        r.dbg("mở menu #" + syncId + " \"" + Text2.norm(title) + "\"");
        r.lastSync = syncId;
    }

    /** Trả về true nếu đã xử lý (mixin sẽ không cho client mở GUI). */
    public static boolean onContents(int syncId, int rev, List<ItemStack> contents) {
        ShopRun r = cur;
        if (r == null || syncId == 0) return false;
        synchronized (r) { return r.handle(syncId, rev, contents); }
    }

    private boolean handle(int syncId, int rev, List<ItemStack> contents) {
        if (finished) return true;
        lastProgress = System.currentTimeMillis();
        lastSync = syncId; lastRev = rev; lastContents = contents;
        if (burstExpect != -1) {
            if (syncId != burstExpect) return true;     // đang chạy loạt: bỏ qua màn trung gian
            burstExpect = -1;
        }
        if (!acted.add(syncId)) return true;           // mỗi menu chỉ phản ứng 1 lần (server gửi lại nội dung sau mỗi cú bấm)
        String t = titles.getOrDefault(syncId, "");
        int box = contents.size() - 36;
        dbg("nhận #" + syncId + " (" + box + " ô) " + dump(contents, box));
        if (box <= 0) return true;
        Runnable act = () -> {
            try {
                if (t.startsWith("mua")) buy(syncId, contents, box);
                else if (find(contents, box, mod.nameKey) >= 0 || (t.contains("gear") && !t.startsWith("mua"))) gear(syncId, contents, box);
                else if (find(contents, box, "gear") >= 0 || t.contains("shop")) menu(syncId, contents, box);
                else if (find(contents, box, "xac nhan") >= 0) buy(syncId, contents, box);
                else {
                    StringBuilder cp = new StringBuilder();
                    for (char ch : t.toCharArray()) cp.append(String.format("%04x ", (int) ch));
                    fail("Menu lạ \"" + t + "\" [" + cp.toString().trim() + "] – dừng. " + dump(contents, box));
                }
            } catch (Throwable e) { fail("Lỗi: " + e); }
        };
        if (ShopConfig.delayMs > 0) {
            SCHED.schedule(() -> { synchronized (this) { if (!finished && cur == this) { lastProgress = System.currentTimeMillis(); act.run(); } } },
                    ShopConfig.delayMs, TimeUnit.MILLISECONDS);
        } else act.run();
        return true;
    }

    private void menu(int sync, List<ItemStack> c, int box) {
        stage = "menu SHOP";
        int s = find(c, box, "gear");
        if (s < 0) s = findItem(c, box, net.minecraft.item.Items.TOTEM_OF_UNDYING);
        if (s < 0) { fail("Không thấy nút GEAR trong menu /shop. " + dump(c, box)); return; }
        gearSlot = s;
        click(sync, lastRev, s);
    }

    private void gear(int sync, List<ItemStack> c, int box) {
        stage = "menu GEAR";
        buyPending = false;
        if (remaining <= 0) { finish(sync); return; }
        int s = find(c, box, mod.nameKey);
        if (s < 0) s = findItem(c, box, mod.item);
        if (s < 0) { int fx = mod.gearSlot; if (fx < box && !c.get(fx).isEmpty()) s = fx; }   // vị trí cố định
        if (s < 0) { fail("Không thấy " + mod.label + " trong SHOP->GEAR. " + dump(c, box)); return; }
        itemSlot = s;
        // đã học xong vị trí nút -> gửi dồn nhiều lượt mua
        if (ShopConfig.chunk > 1 && qtySlots != null && confirmSlot >= 0 && learnedQ == STACK && remaining >= STACK) {
            int n = Math.min(ShopConfig.chunk, remaining / STACK);
            int g = sync;
            for (int i = 0; i < n; i++) {
                int b = next(g);
                click(g, 0, itemSlot);
                for (int q : qtySlots) click(b, 0, q);
                click(b, 0, confirmSlot);
                g = next(b);
            }
            remaining -= n * STACK;
            cycles += n;
            burstExpect = g;
            return;
        }
        click(sync, lastRev, s);
    }

    private int lastN, lastPer;
    private boolean persist = true;                 // menu mua giữ nguyên sau khi XÁC NHẬN (bấm xác nhận liên tục được)
    private long doneMs;

    private void buy(int sync, List<ItemStack> c, int box) {
        stage = "menu mua";
        if (buyPending) {                           // server mở lại menu mua => nó KHÔNG giữ nguyên: chỉ lượt bấm đầu có hiệu lực
            persist = false;
            int lost = lastN > 1 ? (lastN - 1) * lastPer : lastPer;
            remaining += lost; cycles -= Math.max(1, lastN - 1);
        }
        TreeMap<Integer, Integer> set = new TreeMap<>(), add = new TreeMap<>();
        int confirm = -1;
        for (int i = 0; i < box; i++) {
            ItemStack st = c.get(i);
            if (st.isEmpty()) continue;
            String n = Text2.norm(st.getName().getString());
            if (confirm < 0 && (n.contains("xac nhan") || n.contains("confirm"))) confirm = i;
            else if (n.contains("dat thanh")) { int v = Text2.firstInt(n); if (v > 0) set.put(v, i); }
            else if (n.contains("them") || n.startsWith("+")) { int v = Text2.firstInt(n); if (v > 0) add.put(v, i); }
        }
        if (confirm < 0 && box > 23 && !c.get(23).isEmpty()) confirm = 23;      // vị trí cố định của nút xác nhận
        if (confirm < 0) { fail("Không thấy nút XÁC NHẬN. " + dump(c, box)); return; }

        List<Integer> clicks = new ArrayList<>();
        int rem = remaining, curQ = 1, n = 0, total = 0;
        int maxN = persist ? 80 : 1;
        while (rem > 0 && n < maxN) {
            int q = Math.min(STACK, rem);
            if (n == 0 || (!set.isEmpty() && q != curQ)) {
                int have = 1;
                List<Integer> seq = new ArrayList<>();
                Integer sv = set.floorKey(q);
                if (sv != null) { seq.add(set.get(sv)); have = sv; }
                int need = q - have;
                for (Integer v : add.descendingKeySet()) while (need >= v) { seq.add(add.get(v)); need -= v; }
                curQ = q - need;
                clicks.addAll(seq);
            }
            if (curQ <= 0) break;
            clicks.add(confirm);
            rem -= curQ; total += curQ; n++;
        }
        if (n == 0) { fail("Không tính được lượt mua. " + dump(c, box)); return; }
        dbg("bấm #" + sync + " ô " + clicks);
        for (int s : clicks) click(sync, lastRev, s);
        qtySlots = null; learnedQ = -1;
        remaining = rem;
        cycles += n;
        buyPending = true; lastN = n; lastPer = Math.max(1, total / n);
        if (remaining <= 0 && persist) finish(sync);
    }

    private void finish(int sync) {
        finished = true;
        doneMs = System.currentTimeMillis() - started;
        ClientPlayNetworkHandler h = MinecraftClient.getInstance().getNetworkHandler();
        if (h != null) h.sendPacket(new CloseHandledScreenC2SPacket(sync));
        MinecraftClient mc = MinecraftClient.getInstance();
        SCHED.schedule(() -> mc.execute(() -> verify(mc, -1, 0)), 400, TimeUnit.MILLISECONDS);
    }

    private void fail(String msg) {
        finished = true;
        MinecraftClient mc = MinecraftClient.getInstance();
        int sync = lastSync;
        ClientPlayNetworkHandler h = mc.getNetworkHandler();
        if (h != null && sync > 0) h.sendPacket(new CloseHandledScreenC2SPacket(sync));
        mc.execute(() -> { cur = null; say(mc, "§c" + msg); });
    }

    /** Nhật ký chẩn đoán: in từng bước ra chat để biết mod kẹt ở đâu. */
    private void dbg(String m) { if (ShopConfig.debug) say("§8» " + m); }

    private void say(String m) { MinecraftClient mc = MinecraftClient.getInstance(); mc.execute(() -> say(mc, m)); }

    // ---------------------------------------------------------------- kiểm tra cuối / giám sát (luồng chính)

    /** Đợi số item trong kho ổn định (server đồng bộ kho sau khi đóng menu) rồi mới kết luận. */
    private void verify(MinecraftClient mc, int prev, int waits) {
        if (cur != this || mc.player == null) return;
        int now = count(mc, mod);
        if (now != prev && waits < 6) {
            SCHED.schedule(() -> mc.execute(() -> verify(mc, now, waits + 1)), 200, TimeUnit.MILLISECONDS);
            return;
        }
        int gained = now - startCount;
        int cap = Math.min(capacity(mc, mod), wanted - gained);
        if (cap >= (mod == Module.TOTEM || ShopConfig.amount(mod) > 0 ? 1 : STACK) && round < 2 && gained < wanted) {
            ShopRun r = new ShopRun(mod, cap, now);
            r.round = round + 1;
            cur = r;
            say(mc, "Còn thiếu " + cap + " – mua tiếp...");
            r.sendShop(mc);
            return;
        }
        cur = null;
        say(mc, "§aXong: +" + gained + " " + mod.label + " – gửi xong sau " + doneMs + " ms (" + cycles + " lượt mua).");
    }

    private synchronized void watchdog(MinecraftClient mc) {
        if (finished || cur != this) return;
        long now = System.currentTimeMillis();
        if (now - started > TOTAL_MS) { stop(mc, "§cQuá giờ – dừng mua."); return; }
        long lim = (burstExpect != -1 ? BURST_STALL_MS : STALL_MS) + 3L * ShopConfig.delayMs;
        if (now - lastProgress < lim) return;
        lastProgress = now;
        if (++retries > 8) { stop(mc, "§cServer không phản hồi (kẹt ở: " + stage + ", menu \"" + titles.getOrDefault(lastSync, "?") + "\") – dừng."); return; }
        // kẹt: bỏ loạt đang chờ, tính lại số cần mua theo kho thật
        burstExpect = -1;
        remaining = Math.max(0, capacity(mc, mod));
        buyPending = false;
        int s = lastSync;
        if (retries % 3 != 0 && s > 0 && !lastContents.isEmpty()) {
            acted.remove(s);                                  // lần 1,2: bấm lại menu đang mở
            handle(s, lastRev, lastContents);
        } else {
            // lần 3,6: đóng hẳn rồi gõ lại /shop từ đầu
            if (s > 0 && mc.getNetworkHandler() != null) mc.getNetworkHandler().sendPacket(new CloseHandledScreenC2SPacket(s));
            lastSync = -1; lastContents = List.of();
            sendShop(mc);
        }
    }

    // ---------------------------------------------------------------- tiện ích

    static int next(int sync) { return sync % 100 + 1; }

    private static int find(List<ItemStack> c, int box, String key) {
        for (int i = 0; i < box; i++) {
            ItemStack st = c.get(i);
            if (!st.isEmpty() && Text2.norm(st.getName().getString()).contains(key)) return i;
        }
        return -1;
    }

    private static int findItem(List<ItemStack> c, int box, net.minecraft.item.Item item) {
        for (int i = 0; i < box; i++) if (c.get(i).isOf(item)) return i;
        return -1;
    }

    private static String dump(List<ItemStack> c, int box) {
        StringBuilder sb = new StringBuilder("Các ô: ");
        for (int i = 0; i < box; i++) {
            ItemStack st = c.get(i);
            if (st.isEmpty()) continue;
            sb.append(i).append('=').append(st.getName().getString()).append(" | ");
            if (sb.length() > 600) break;
        }
        return sb.toString();
    }

    private static void click(int sync, int rev, int slot) {
        ClientPlayNetworkHandler h = MinecraftClient.getInstance().getNetworkHandler();
        if (h == null) return;
        h.sendPacket(new ClickSlotC2SPacket(sync, rev, (short) slot, (byte) 0, SlotActionType.PICKUP,
                new Int2ObjectOpenHashMap<>(), net.minecraft.screen.sync.ItemStackHash.EMPTY));
    }

    static int count(MinecraftClient mc, Module m) {
        int n = 0;
        PlayerInventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) { ItemStack s = inv.getStack(i); if (s.isOf(m.item)) n += s.getCount(); }
        return n;
    }

    /** Số item còn nhét thêm được vào 36 ô kho (ô trống + chỗ trống của stack cùng loại). */
    static int capacity(MinecraftClient mc, Module m) {
        int max = new ItemStack(m.item).getMaxCount(), cap = 0;
        PlayerInventory inv = mc.player.getInventory();
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) cap += max;
            else if (s.isOf(m.item)) cap += Math.max(0, max - s.getCount());
        }
        return cap;
    }

    static void say(MinecraftClient mc, String msg) {
        if (mc.player != null) mc.player.sendMessage(Text.literal("§b[ShopBuyer]§r " + msg), false);
    }
}
