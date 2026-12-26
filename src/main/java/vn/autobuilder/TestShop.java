package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * Module "Test": tự mua đồ trong /shop, lấy từ mod ShopBuyer (chế độ NIGHT) và tự đổi totem vào tay phụ.
 * Chạy theo tick qua GUI thật của server: WAIT_SHOP -> CLICK_ITEM -> DECIDE -> (SET_AMOUNT) -> CONFIRM -> ...
 */
public final class TestShop {
    /** Món mua được. gearSlot = ô trong SHOP->GEAR, setSlot = ô "đặt 64" trong menu mua (-1 = không có). */
    public enum Product {
        TOTEM("Totem bất tử", Items.TOTEM_OF_UNDYING, 13, -1),
        CRYSTAL("Pha lê End", Items.END_CRYSTAL, 10, 16),
        OBSIDIAN("Hắc diện thạch", Items.OBSIDIAN, 9, 16),
        PEARL("Ngọc Ender", Items.ENDER_PEARL, 14, 15),
        EXP("Bình kinh nghiệm", Items.EXPERIENCE_BOTTLE, 16, 16);

        public final String label;
        final Item item;
        final int gearSlot, setSlot;

        Product(String label, Item item, int gearSlot, int setSlot) {
            this.label = label; this.item = item; this.gearSlot = gearSlot; this.setSlot = setSlot;
        }
    }

    /** 0 = mua đầy kho. */
    public static final int[] AMOUNTS = {0, 1, 5, 10, 16, 32, 64, 128, 256};

    private enum State { IDLE, WAIT_SHOP, CLICK_ITEM, DECIDE, SET_AMOUNT, CONFIRM }

    private static final int SLOT_CONFIRM = 23;

    private static State state = State.IDLE;
    private static Product product;
    private static int confirmsLeft, ticks, waitTicks, gearSync, per, startCount, wanted, setIndex;
    private static boolean amountSet;
    private static List<Integer> setClicks;
    private static long lastSwap;

    public static boolean active() { return state != State.IDLE; }

    public static Product selected() {
        return Product.values()[Math.floorMod(Config.testItem, Product.values().length)];
    }

    public static void toggle(MinecraftClient mc) {
        if (active()) stop(mc, "Đã dừng mua.");
        else {
            String err = start(mc);
            if (err != null) say(mc, "§c" + err);
        }
    }

    /** @return null nếu đã bắt đầu, ngược lại là lý do không bắt đầu được. */
    public static String start(MinecraftClient mc) {
        if (active()) return null;
        if (mc.player == null || mc.getNetworkHandler() == null) return "Chưa vào server.";
        // các module này tự mở menu / tự đi, chạy chung sẽ bấm nhầm
        if (AutoBuilderMod.BUILDER.isEnabled() || AutoBuilderMod.BUILDER.printerOn || Digger.on || Bridge.on)
            return "Tắt Auto Build, Printer, Đào Base và Bắc cầu trước.";
        Product p = selected();
        int cap = capacity(mc, p);
        if (Config.testAmount > 0) cap = Math.min(cap, Config.testAmount);
        if (cap <= 0) return "Kho đã đầy " + p.label + ".";
        product = p;
        wanted = cap;
        startCount = count(mc, p);
        per = p == Product.TOTEM ? 1 : Math.min(64, cap);   // số item mỗi lần xác nhận
        confirmsLeft = (cap + per - 1) / per;
        setClicks = null; setIndex = 0; amountSet = false;
        ticks = 0; waitTicks = 0;
        state = State.WAIT_SHOP;
        openShop(mc);
        say(mc, "Mua " + cap + " " + p.label + "...");
        return null;
    }

    public static void stop(MinecraftClient mc, String why) {
        if (active()) end(mc, "§c" + why);
    }

    public static void tick(MinecraftClient mc) {
        swapTotem(mc);
        if (state == State.IDLE) return;
        if (mc.player == null || mc.world == null) { state = State.IDLE; return; }
        if ((state == State.DECIDE || state == State.SET_AMOUNT || state == State.CONFIRM) && capacity(mc, product) <= 0) {
            end(mc, "§aKho đầy, đã dừng. Mới có thêm " + (count(mc, product) - startCount) + " " + product.label + ".");
            return;
        }
        if (ticks < Config.testDelay) { ticks++; return; }
        ticks = 0;
        Screen screen = mc.currentScreen;
        boolean shopOpen = screen instanceof HandledScreen<?> && !(screen instanceof InventoryScreen);
        if (state != State.WAIT_SHOP && !shopOpen) { end(mc, "§cMenu shop bị đóng giữa chừng."); return; }
        switch (state) {
            case WAIT_SHOP -> {
                if (shopOpen) { state = State.CLICK_ITEM; break; }
                waitTicks += Config.testDelay + 1;
                if (waitTicks > 100) end(mc, "§cMenu shop không mở.");
                else if (waitTicks % 20 <= Config.testDelay) openShop(mc);
            }
            case CLICK_ITEM -> {
                // ô cố định có thể khác trên server khác: kiểm tra đúng món rồi mới bấm
                int slot = shopSlot(mc, product);
                if (slot < 0) {                                        // nội dung menu có thể chưa về kịp
                    if (timedOut()) end(mc, "§cKhông thấy " + product.label + " trong menu shop.");
                    return;
                }
                gearSync = mc.player.currentScreenHandler.syncId;
                click(mc, slot);
                waitTicks = 0;
                state = State.DECIDE;
            }
            case DECIDE -> {
                if (confirmsLeft <= 0) {
                    end(mc, "§aXong: đã gửi mua " + wanted + " " + product.label + ".");
                    return;
                }
                state = product == Product.TOTEM || amountSet ? State.CONFIRM : State.SET_AMOUNT;
            }
            case SET_AMOUNT -> {
                if (per == 64 || per == 1) {
                    if (per == 64 && product.setSlot >= 0) click(mc, product.setSlot);
                    amountSet = true;
                    state = State.CONFIRM;
                    break;
                }
                if (setClicks == null) {
                    setClicks = plan(mc, per);
                    setIndex = 0;
                    if (setClicks == null) { end(mc, "§cKhông chỉnh được số lượng " + per + "."); return; }
                }
                if (setIndex < setClicks.size()) { click(mc, setClicks.get(setIndex++)); break; }
                amountSet = true;
                state = State.CONFIRM;
            }
            case CONFIRM -> {
                int confirm = confirmSlot(mc);
                if (confirm < 0) {                                     // mạng chậm: menu mua chưa mở, không bấm mò
                    if (timedOut()) end(mc, "§cKhông thấy nút XÁC NHẬN.");
                    return;
                }
                waitTicks = 0;
                click(mc, confirm);
                confirmsLeft--;
                state = State.DECIDE;
            }
            default -> {}
        }
    }

    private static boolean timedOut() {
        waitTicks += Config.testDelay + 1;
        return waitTicks > 100;
    }

    /** Nút "Xác nhận" theo tên; không có tên thì dùng ô cố định, chỉ khi đã sang menu khác menu GEAR. -1 = chưa có. */
    private static int confirmSlot(MinecraftClient mc) {
        var handler = mc.player.currentScreenHandler;
        int box = handler.slots.size() - 36;
        for (int i = 0; i < box; i++) {
            ItemStack st = handler.slots.get(i).getStack();
            if (st.isEmpty()) continue;
            String name = norm(st.getName().getString());
            if (name.contains("xac nhan") || name.contains("confirm")) return i;
        }
        boolean newMenu = handler.syncId != gearSync;
        return newMenu && SLOT_CONFIRM < box && !handler.slots.get(SLOT_CONFIRM).getStack().isEmpty() ? SLOT_CONFIRM : -1;
    }

    /** Đang mở shop / rương mà tay phụ trống (totem vừa nổ): đưa 1 totem trong kho vào tay phụ. */
    private static void swapTotem(MinecraftClient mc) {
        if (!Config.testAutoTotem || mc.player == null || mc.interactionManager == null) return;
        ClientPlayerEntity p = mc.player;
        ScreenHandler h = p.currentScreenHandler;
        if (h == null || h == p.playerScreenHandler || !p.getOffHandStack().isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastSwap < 120) return;                       // chờ server cập nhật
        Slot best = null;
        for (Slot s : h.slots) {
            if (s.inventory != p.getInventory() || s.getIndex() >= 36) continue;
            if (!s.getStack().isOf(Items.TOTEM_OF_UNDYING)) continue;
            if (best == null || (best.getIndex() < 9 && s.getIndex() >= 9)) best = s;
        }
        if (best == null) return;
        lastSwap = now;
        mc.interactionManager.clickSlot(h.syncId, best.id, 40, SlotActionType.SWAP, p);
    }

    private static void openShop(MinecraftClient mc) {
        if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendChatCommand("shop open gear");
    }

    /** Ô của món trong menu đang mở: ưu tiên ô cố định, không đúng món thì tìm khắp menu. -1 = không có. */
    private static int shopSlot(MinecraftClient mc, Product p) {
        var slots = mc.player.currentScreenHandler.slots;
        int box = slots.size() - 36;
        if (p.gearSlot < box && slots.get(p.gearSlot).getStack().isOf(p.item)) return p.gearSlot;
        for (int i = 0; i < box; i++) if (slots.get(i).getStack().isOf(p.item)) return i;
        return -1;
    }

    /** Dãy ô cần bấm để đặt số lượng = q ("đặt thành N" lớn nhất <= q rồi "thêm N"). null nếu không đạt đúng q. */
    private static List<Integer> plan(MinecraftClient mc, int q) {
        var slots = mc.player.currentScreenHandler.slots;
        TreeMap<Integer, Integer> set = new TreeMap<>(), add = new TreeMap<>();
        for (int i = 0; i < slots.size() - 36; i++) {
            ItemStack st = slots.get(i).getStack();
            if (st.isEmpty()) continue;
            String name = norm(st.getName().getString());
            int v = firstInt(name);
            if (v <= 0) continue;
            if (name.contains("dat thanh")) set.put(v, i);
            else if (name.contains("them") || name.startsWith("+")) add.put(v, i);
        }
        List<Integer> seq = new ArrayList<>();
        int have = 1;
        Integer base = set.floorKey(q);
        if (base != null) { seq.add(set.get(base)); have = base; }
        int need = q - have;
        for (Integer v : add.descendingKeySet()) while (need >= v) { seq.add(add.get(v)); need -= v; }
        return need == 0 ? seq : null;
    }

    private static void click(MinecraftClient mc, int slot) {
        if (mc.interactionManager == null || mc.player == null) return;
        mc.interactionManager.clickSlot(mc.player.currentScreenHandler.syncId, slot, 0, SlotActionType.PICKUP, mc.player);
    }

    private static void end(MinecraftClient mc, String msg) {
        state = State.IDLE;
        if (mc.player != null) {
            if (mc.currentScreen instanceof HandledScreen<?> && !(mc.currentScreen instanceof InventoryScreen))
                mc.player.closeHandledScreen();
            say(mc, msg);
        }
    }

    private static int count(MinecraftClient mc, Product p) {
        PlayerInventory inv = mc.player.getInventory();
        int n = 0;
        for (int i = 0; i < 36; i++) if (inv.getStack(i).isOf(p.item)) n += inv.getStack(i).getCount();
        return n;
    }

    /** Số item còn nhét thêm được vào 36 ô kho. */
    private static int capacity(MinecraftClient mc, Product p) {
        PlayerInventory inv = mc.player.getInventory();
        int max = new ItemStack(p.item).getMaxCount(), cap = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = inv.getStack(i);
            if (s.isEmpty()) cap += max;
            else if (s.isOf(p.item)) cap += Math.max(0, max - s.getCount());
        }
        return cap;
    }

    /** Chữ nhỏ-hoa kiểu ꜱʜᴏᴘ mà nhiều server dùng (theo thứ tự a..z). */
    private static final String SMALLCAPS = "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u1D1B\u1D1C\u1D20\u1D21x\u028F\u1D22";

    /** Bỏ mã màu, chữ nhỏ-hoa và dấu tiếng Việt: "Đặt Thành 64" -> "dat thanh 64". */
    private static String norm(String s) {
        StringBuilder plain = new StringBuilder();
        for (char ch : s.replaceAll("§.", "").toCharArray()) {
            int k = SMALLCAPS.indexOf(ch);
            plain.append(k >= 0 && ch != 'x' ? (char) ('a' + k) : ch);
        }
        s = Normalizer.normalize(plain.toString(), Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        return s.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT).trim();
    }

    private static int firstInt(String s) {
        var m = java.util.regex.Pattern.compile("(\\d+)").matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static void say(MinecraftClient mc, String msg) { Util.chat(mc, "§b[Test]§r " + msg); }

    private TestShop() {}
}
