package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.item.Item;
import vn.autobuilder.ui.Model.*;
import vn.autobuilder.ui.Model.Module;

import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Nối ClickGui với các chức năng thật của mod. */
final class GuiModel {
    /** Những gì một nút trong menu cần làm với chính menu. */
    interface Ctl { void close(); void toast(String msg); }

    private static final int TEXT = 0xFFD9D5C9, MUTED = 0xFF8D8E89, GOOD = 0xFF7FE0A7, WARN = 0xFFFFC86B, BAD = 0xFFFF7A7A;
    private static final int RED = 0xFFE57373, GREEN = 0xFF7FE0A7, AMBER = 0xFFFFC86B, BLUE = 0xFF82B4FF;

    /** Bật/tắt module bằng phím đã gán (khi không mở menu nào). */
    static void toggle(MinecraftClient mc, String id) {
        Ctl ctl = new Ctl() {
            @Override public void close() {}
            @Override public void toast(String msg) { Util.chat(mc, msg); }
        };
        for (Category cat : build(mc, ctl))
            for (Module m : cat.modules())
                if (m.id.equals(id) && m.toggle != null) {
                    m.toggle.run();
                    Config.save();
                    if (mc.player != null) Util.status(mc, m.name + ": " + (m.on() ? "§aBẬT" : "§cTẮT"));
                    return;
                }
    }

    private static Module flag(String id, String name, String desc, BooleanSupplier get, Consumer<Boolean> set) {
        return new Module(id, name, desc, get, () -> set.accept(!get.getAsBoolean()));
    }

    private static Toggle opt(String name, String hint, BooleanSupplier get, Consumer<Boolean> set) { return new Toggle(name, hint, get, set); }

    private static Action action(String label, int color, Runnable run) { return new Action(() -> label, color, run); }

    private static Info info(Supplier<List<Line>> lines) { return new Info(lines); }

    /** Danh sách dòng tính lại tối đa 2 lần mỗi giây (dùng cho các danh sách tốn công). */
    private static Info cached(Supplier<List<Line>> lines) {
        List<Line> cache = new ArrayList<>();
        long[] at = {0};
        return new Info(() -> {
            long now = System.currentTimeMillis();
            if (now - at[0] > 500) { at[0] = now; cache.clear(); cache.addAll(lines.get()); }
            return cache;
        });
    }

    private static Info note(String... text) {
        List<Line> l = new ArrayList<>();
        for (String t : text) l.add(new Line(t, MUTED));
        return new Info(() -> l);
    }

    static List<Category> build(MinecraftClient mc, Ctl ctl) {
        return List.of(building(mc, ctl), digging(mc, ctl), movement(mc, ctl), display(mc), misc(mc, ctl));
    }

    // ================================================================= Xây dựng
    private static Category building(MinecraftClient mc, Ctl ctl) {
        Builder b = AutoBuilderMod.BUILDER;
        ChestManager cm = AutoBuilderMod.CHESTS;

        Module auto = new Module("autobuild", "Auto Build", "Tự xây theo schematic Litematica", b::isEnabled, () -> {
            if (b.isEnabled()) { b.setEnabled(mc, false); return; }
            String err = b.startBuild(mc);
            if (err != null) ctl.toast(err); else ctl.close();
        });
        auto.add(info(() -> {
            List<Line> l = new ArrayList<>();
            if (b.hasLayer()) l.add(new Line("Đang xây tầng Y=" + b.layerY() + " (còn " + b.layerLeft() + " block)", GOOD));
            if (b.isEnabled() || b.placed() > 0) l.add(new Line("Tiến độ " + b.percent() + "% · đã đặt " + b.placed(), GOOD));
            l.add(new Line("Còn " + b.remaining() + " vị trí · bỏ qua " + b.skipped(), TEXT));
            return l;
        }));
        auto.add(new Action(() -> b.paused ? "TIẾP TỤC" : "TẠM DỪNG", AMBER, () -> { if (b.isEnabled()) b.setPaused(mc, !b.paused); else ctl.toast("Chưa bắt đầu xây"); }));
        auto.add(new Choice("Góc đặt block", List.of(Planner.Approach.NAMES),
                () -> Math.floorMod(Config.approachMode, Planner.Approach.NAMES.length), i -> Config.approachMode = i));
        auto.add(opt("Xoay đầu theo hướng đặt", "", () -> Config.rotateHead, v -> Config.rotateHead = v));
        auto.add(opt("Tự di chuyển", "", () -> Config.autoMove, v -> Config.autoMove = v));
        auto.add(opt("Lướt tâm đặt nhanh", "", () -> Config.sweepAim, v -> Config.sweepAim = v));
        auto.add(opt("Đầu xoay theo block vừa đặt", "", () -> Config.headFollow, v -> Config.headFollow = v));
        auto.add(opt("Đặt hướng tự do", "Piston, observer... như EasyRedstone", () -> Config.freeRotation, v -> Config.freeRotation = v));
        auto.add(opt("Sửa block sai", "Đào bỏ rồi đặt lại", () -> Config.fixWrong, v -> Config.fixWrong = v));
        auto.add(opt("Viền đỏ quanh block sai", "", () -> Config.showWrong, v -> Config.showWrong = v));
        auto.add(opt("Giàn giáo bằng kính", "Nếu có trong túi", () -> Config.scaffoldGlass, v -> Config.scaffoldGlass = v));
        auto.add(opt("Tự ngồi gần mép", "Để không rơi", () -> Config.sneakEdge, v -> Config.sneakEdge = v));
        auto.add(opt("Dùng Litematica Printer", PrinterBridge.present() ? "Đã cài" : "Chưa cài mod", () -> Config.usePrinter, v -> Config.usePrinter = v));
        auto.add(new Slider("Bán kính đặt", "", 2.5, 4.0, () -> Config.reach, v -> Config.reach = Math.round(v * 10) / 10.0,
                v -> String.format(Locale.ROOT, "%.1f", v)));

        Module printer = new Module("printer", "Printer", "Đứng yên, đặt block schematic trong tầm",
                () -> b.printerOn, () -> b.setPrinter(mc, !b.printerOn));
        printer.add(opt("Dòng trạng thái trên hotbar", "", () -> Config.printerStatus, v -> Config.printerStatus = v));
        printer.add(opt("Xoay đầu theo MỖI block", "", () -> Config.headFollow, v -> { Config.headFollow = v; if (v) Config.rotateHead = true; }));
        printer.add(new Slider("Tầm đặt", "Tối đa 4 block", 1, 4, () -> Config.printerRange, v -> Config.printerRange = Math.round(v * 10) / 10.0,
                v -> String.format(Locale.ROOT, "%.1f", v)));
        printer.add(new Slider("Độ trễ", "Tick giữa 2 đợt đặt", 0, 10, () -> Config.printerDelay, v -> Config.printerDelay = (int) Math.round(v),
                v -> (int) Math.round(v) + " tick"));
        printer.add(note("Luôn cần điểm tựa thật, không xuyên tường.", "Bật Printer thì tự tắt Auto Build."));

        Module range = flag("frame", "Phạm vi quét", "Khung vùng xây và bán kính quét", () -> Config.showFrame, v -> Config.showFrame = v);
        range.add(new Slider("Bán kính (X/Z)", "", 4, 96, () -> Config.scanRadius, v -> {
            int n = (int) Math.round(v);
            if (n != Config.scanRadius) { Config.scanRadius = n; b.requestScan(mc); }
        }, v -> (int) Math.round(v) + " block"));
        range.add(new Slider("Quét lên trên", "", 0, 96, () -> Config.scanUp, v -> Config.scanUp = (int) Math.round(v), v -> (int) Math.round(v) + " block"));
        range.add(new Slider("Quét xuống dưới", "", 0, 96, () -> Config.scanDown, v -> Config.scanDown = (int) Math.round(v), v -> (int) Math.round(v) + " block"));
        range.add(opt("Quét TOÀN BỘ schematic", "Khuyên dùng", () -> Config.scanWholeSchematic, v -> { Config.scanWholeSchematic = v; b.requestScan(mc); }));
        range.add(action("Khóa tâm tại đây", BLUE, () -> { Region.lockHere(mc); b.requestScan(mc); ctl.toast("Đã khóa tâm vùng quét"); }));
        range.add(action("Quét lại", BLUE, () -> { b.requestScan(mc); ctl.toast("Đang quét..."); }));
        range.add(info(() -> {
            List<Line> l = new ArrayList<>();
            if (mc.player == null) return l;
            int[] bd = Region.bounds(mc);
            l.add(new Line("Vùng " + (bd[3] - bd[0] + 1) + "×" + (bd[4] - bd[1] + 1) + "×" + (bd[5] - bd[2] + 1) + " · Y " + bd[1] + " → " + bd[4], TEXT));
            if (b.scanner.st == Scanner.St.RUNNING) l.add(new Line("Đang quét " + (int) (b.scanner.progress() * 100) + "%", WARN));
            else if (b.scanner.snap != null) l.add(new Line(b.scanner.snap.total + " block ảo, " + b.scanner.found.size() + " cần xây", MUTED));
            return l;
        }));

        Module chests = flag("chests", "Kho rương", "Lấy đồ từ rương trước khi mua", () -> Config.useChests, v -> Config.useChests = v);
        chests.add(new Action(() -> cm.busy() ? "Đang chạy..." : "Quét rương kho", BLUE, () -> { if (!cm.busy()) { cm.startScan(mc); ctl.close(); } }));
        chests.add(action("Dừng", RED, () -> cm.cancel(mc)));
        chests.add(action("Xóa nhớ rương", AMBER, () -> { if (!cm.busy()) { cm.clear(mc); ctl.toast("Đã xóa nhớ rương"); } }));
        chests.add(new Slider("Bán kính tìm rương", "", 8, 128, () -> Config.chestRadius, v -> Config.chestRadius = (int) Math.round(v),
                v -> (int) Math.round(v) + " block"));
        chests.add(new Slider("Nhịp mở / lấy đồ", "", 1, 10, () -> Config.chestDelayTicks, v -> Config.chestDelayTicks = (int) Math.round(v),
                v -> (int) Math.round(v) + " tick"));
        chests.add(cached(() -> {
            List<Line> l = new ArrayList<>();
            if (mc.world == null) return l;
            int[] k = cm.counts(mc);
            l.add(new Line("Nhớ " + k[0] + " · quét " + k[1] + " · hết " + k[2] + " · lỗi " + k[3], TEXT));
            for (var e : cm.topItems(mc, 7)) l.add(new Line(Util.englishName(e.getKey()) + " ×" + e.getValue(), MUTED));
            return l;
        }));

        Module buy = flag("autobuy", "Tự mua /ah", "Thiếu vật liệu thì mua ở chợ", () -> Config.autoBuy, v -> Config.autoBuy = v);
        buy.add(new Slider("Độ trễ xem /ah", "", 0, 40, () -> Config.ahDelayTicks, v -> Config.ahDelayTicks = (int) Math.round(v),
                v -> (int) Math.round(v) + " tick"));
        buy.add(info(() -> List.of(new Line("Đã chi: " + Util.money(b.spentSinceStart()), MUTED))));

        Module mats = new Module("materials", "Vật liệu", "Cần gì, có gì, thiếu gì cho schematic", null, null);
        mats.add(cached(() -> materials(mc)));

        return new Category("Xây dựng", "construction", "Xây theo schematic, kho rương và vật liệu.", List.of(auto, printer, range, chests, buy, mats));
    }

    private static List<Line> materials(MinecraftClient mc) {
        Builder b = AutoBuilderMod.BUILDER;
        List<Line> l = new ArrayList<>();
        if (b.scanner.st == Scanner.St.RUNNING) { l.add(new Line("Đang quét " + (int) (b.scanner.progress() * 100) + "%...", WARN)); return l; }
        List<Map.Entry<Item, Integer>> req = new ArrayList<>(b.scanner.required.entrySet());
        if (req.isEmpty() || mc.player == null) { l.add(new Line("Chưa có dữ liệu: nạp schematic rồi quét ở Phạm vi quét.", MUTED)); return l; }
        req.sort(Comparator.comparing(e -> Util.englishName(e.getKey())));
        List<Line> rows = new ArrayList<>();
        int types = 0, total = 0;
        for (Map.Entry<Item, Integer> e : req) {
            int have = Util.count(mc.player, e.getKey()) + (Config.useChests ? AutoBuilderMod.CHESTS.total(mc, e.getKey()) : 0);
            int miss = Math.max(0, e.getValue() - have);
            if (miss > 0) { types++; total += miss; }
            rows.add(new Line(Util.englishName(e.getKey()) + ": " + have + "/" + e.getValue() + (miss > 0 ? " · thiếu " + miss : " ✓"), miss > 0 ? WARN : GOOD));
        }
        l.add(new Line(req.size() + " loại · thiếu " + types + " loại (" + total + " cái)", types == 0 ? GOOD : WARN));
        l.addAll(rows);
        return l;
    }

    // ================================================================= Đào
    private static Category digging(MinecraftClient mc, Ctl ctl) {
        Module dig = new Module("dig", "Đào Base", "Đào vùng chọn theo tầng bằng cúp 3x3", () -> Digger.on, () -> {
            if (Digger.on) { Digger.stop(mc, "§cĐÃ DỪNG§r đào base."); return; }
            String err = Digger.start(mc);
            if (err != null) ctl.toast(err); else ctl.close();
        });
        dig.add(info(() -> {
            List<Line> l = new ArrayList<>();
            l.add(new Line("Góc 1: " + (Config.digHasC1 ? Config.digC1X + " " + Config.digC1Y + " " + Config.digC1Z : "chưa chọn"), TEXT));
            l.add(new Line("Góc 2: " + (Config.digHasC2 ? Config.digC2X + " " + Config.digC2Y + " " + Config.digC2Z : "chưa chọn"), TEXT));
            int[] r = Digger.activeBox() != null ? Digger.activeBox() : Digger.regionFromConfig(mc);
            if (r != null) l.add(new Line("Vùng " + (r[3] - r[0] + 1) + "×" + (r[4] - r[1] + 1) + "×" + (r[5] - r[2] + 1) + " · Y " + r[4] + " → " + r[1], TEXT));
            else l.add(new Line("Chưa có vùng đào.", WARN));
            if (Digger.on || Digger.phase() == Digger.Phase.DONE) {
                l.add(new Line(Digger.phaseText() + " · Y=" + Digger.hudLayer() + " · còn " + Digger.remainingBlocks(), GOOD));
                if (!Digger.why().isEmpty()) l.add(new Line("Lý do: " + Digger.why(), WARN));
            }
            return l;
        }));
        dig.add(action("Góc 1 = block đang nhìn", BLUE, () -> Digger.setCorner(mc, 1)));
        dig.add(action("Góc 2 = block đang nhìn", BLUE, () -> Digger.setCorner(mc, 2)));
        dig.add(action("Xóa 2 góc", AMBER, () -> Digger.clearCorners(mc)));
        dig.add(action("Reset tiến độ", AMBER, () -> { Digger.resetClear(mc); ctl.toast("Đã xóa tiến độ"); }));
        dig.add(opt("Xuống tầng ở Góc 2", "Tắt = xuống ở Góc 1", () -> Config.digEntryC2, v -> Config.digEntryC2 = v));
        dig.add(opt("Đi bộ bằng Baritone", "Lỗi thì tự đi bộ của mod", () -> Config.digBaritone, v -> Config.digBaritone = v));
        dig.add(opt("Tự bắc cầu", "Khi chỗ đứng xa hoặc không có nền", () -> Config.digBridge, v -> Config.digBridge = v));
        dig.add(opt("Chờ cát / sỏi rơi", "", () -> Config.digGravel, v -> Config.digGravel = v));
        dig.add(opt("Không phá rương, lò, redstone", "", () -> Config.digProtect, v -> Config.digProtect = v));
        dig.add(opt("Thông báo trong chat", "", () -> Config.digChat, v -> Config.digChat = v));
        dig.add(new Slider("Được đào quá vùng", "", 0, 1, () -> Config.digOvershoot, v -> Config.digOvershoot = (int) Math.round(v),
                v -> (int) Math.round(v) + " block"));
        dig.add(new Slider("Độ bền cúp tối thiểu", "Dừng để sửa / đổi cúp", 0, 200, () -> Config.digDurability, v -> Config.digDurability = (int) Math.round(v),
                v -> String.valueOf((int) Math.round(v))));

        Module mend = flag("mend", "Tự sửa cúp", "Dùng chai EXP cho cúp Mending", () -> Config.digMend, v -> Config.digMend = v);
        mend.add(opt("Sửa cả cúp không có Mending", "Cho server tùy biến", () -> Config.digMendForce, v -> Config.digMendForce = v));

        Module box = flag("digbox", "Khung vùng đào", "Vẽ hộp quanh vùng đang đào", () -> Config.digRenderBox, v -> Config.digRenderBox = v);
        box.add(new Choice("Kiểu vẽ", List.of("Mặt (lưới)", "Viền", "Cả hai"), () -> Math.floorMod(Config.digShapeMode, 3), i -> Config.digShapeMode = i));
        box.add(new ColorValue("Màu viền", () -> Config.digLineColor, v -> Config.digLineColor = v));
        box.add(new ColorValue("Màu mặt", () -> Config.digSideColor, v -> Config.digSideColor = v));

        return new Category("Đào", "hardware", "Đào base theo tầng và dụng cụ.", List.of(dig, mend, box));
    }

    // ================================================================= Di chuyển
    private static Category movement(MinecraftClient mc, Ctl ctl) {
        Module sprint = flag("sprint", "Tự chạy nhanh", "Cứ đi tới là chạy, không cần bấm nút", () -> Config.autoSprint, v -> Config.autoSprint = v);

        Module bridge = new Module("bridge", "Bắc cầu", "Ngồi, đi lùi và tự đặt block", () -> Bridge.on, () -> {
            boolean was = Bridge.on;
            Bridge.toggle(mc);
            if (!was && Bridge.on) ctl.close();
        });
        bridge.add(new Slider("Số block tối đa", "0 = không giới hạn", 0, 200, () -> Config.bridgeMax, v -> Config.bridgeMax = (int) Math.round(v),
                v -> String.valueOf((int) Math.round(v))));
        bridge.add(note("Đứng trên đất, nhìn hướng muốn bắc rồi bật. Dùng block đặc trong túi."));

        Module eat = flag("autoeat", "Auto Eat", "Tự ăn khi đói", () -> Config.autoEat, v -> Config.autoEat = v);

        return new Category("Di chuyển", "directions_run", "Chạy, bắc cầu và ăn uống.", List.of(sprint, bridge, eat));
    }

    // ================================================================= Hiển thị
    private static Category display(MinecraftClient mc) {
        Module bright = flag("fullbright", "Full Brightness", "Nhìn rõ trong hang tối", () -> Config.fullBright, v -> Config.fullBright = v);

        Module radar = flag("radar", "Radar", "Báo người chơi xuất hiện, kể cả tàng hình", () -> Config.radarOn, v -> Config.radarOn = v);
        radar.add(opt("Báo trong chat", "", () -> Config.radarChat, v -> Config.radarChat = v));
        radar.add(opt("Âm báo", "", () -> Config.radarSound, v -> Config.radarSound = v));
        radar.add(opt("Bảng trên màn hình", "", () -> Config.radarHud, v -> Config.radarHud = v));
        radar.add(opt("Khung ESP", "", () -> Config.radarEsp, v -> Config.radarEsp = v));
        radar.add(opt("Ghi file log", "", () -> Config.radarLog, v -> Config.radarLog = v));
        radar.add(action("Xóa danh sách", AMBER, Radar::clear));
        radar.add(cached(() -> {
            List<Line> l = new ArrayList<>();
            List<Radar.Entry> list = Radar.list();
            l.add(new Line("Trong vùng " + Radar.inRangeCount() + " · đã ghi " + list.size(), TEXT));
            if (list.isEmpty()) l.add(new Line("Chưa thấy ai. Chỉ thấy người mà server gửi cho bạn.", MUTED));
            for (int i = 0; i < Math.min(30, list.size()); i++) {
                Radar.Entry e = list.get(i);
                String tag = e.invisible ? " [TÀNG HÌNH]" : e.invisibleEver ? " [từng ẩn]" : "";
                String where = e.inRange ? (int) e.dist + "m" : "rời " + Radar.ago(e.lastSeen) + " trước";
                l.add(new Line((e.inRange ? "● " : "○ ") + e.name + tag + " · " + where, e.invisible ? BAD : e.inRange ? GOOD : MUTED));
            }
            return l;
        }));

        Module hud = flag("hud", "Bảng ALICE", "Bảng thông tin trên màn hình chơi", () -> Config.showHud, v -> Config.showHud = v);

        return new Category("Hiển thị", "visibility", "Độ sáng, radar và bảng HUD.", List.of(bright, radar, hud));
    }

    // ================================================================= Khác
    private static Category misc(MinecraftClient mc, Ctl ctl) {
        Module test = new Module("test", "Test", "Tự mua đồ trong /shop", TestShop::active, () -> {
            if (TestShop.active()) { TestShop.stop(mc, "Đã dừng mua."); return; }
            String err = TestShop.start(mc);
            if (err != null) ctl.toast(err); else ctl.close();
        });
        List<String> products = Arrays.stream(TestShop.Product.values()).map(p -> p.label).toList();
        test.add(new Choice("Món cần mua", products, () -> Math.floorMod(Config.testItem, products.size()), i -> Config.testItem = i));
        List<String> amounts = Arrays.stream(TestShop.AMOUNTS).mapToObj(n -> n == 0 ? "Đầy kho" : String.valueOf(n)).toList();
        test.add(new Choice("Số lượng", amounts, () -> {
            for (int i = 0; i < TestShop.AMOUNTS.length; i++) if (TestShop.AMOUNTS[i] == Config.testAmount) return i;
            return 0;
        }, i -> Config.testAmount = TestShop.AMOUNTS[i]));
        test.add(new Slider("Độ trễ", "Tick giữa 2 bước bấm", 0, 20, () -> Config.testDelay, v -> Config.testDelay = (int) Math.round(v),
                v -> (int) Math.round(v) + " tick"));
        test.add(opt("Tự đổi totem", "Đang mở menu mà tay phụ trống", () -> Config.testAutoTotem, v -> Config.testAutoTotem = v));
        test.add(note("Dùng lệnh /shop open gear của server.", "Tiêu tiền trong game, thử số lượng 1 trước."));

        Module chat = flag("chat", "Thông báo", "Tin nhắn của mod trong chat", () -> Config.chatMessages, v -> Config.chatMessages = v);
        chat.add(opt("Dòng trạng thái trên hotbar", "", () -> Config.actionBar, v -> Config.actionBar = v));
        chat.add(opt("Báo tiến độ mỗi 10%", "", () -> Config.progressChat, v -> Config.progressChat = v));

        Module look = new Module("gui", "Giao diện", "Màu nhấn, số cột và nền của menu", null, null);
        look.add(new Choice("Màu nhấn", List.of("Hồng", "Hồng nhạt", "Xanh dương", "Xanh lá", "Vàng", "Tím"),
                () -> Math.floorMod(Config.guiAccent, 6), i -> Config.guiAccent = i));
        look.add(opt("Nền sóng động", "Tắt nếu máy bị giật", () -> Config.guiWaves, v -> Config.guiWaves = v));
        look.add(opt("Thẻ rộng (2 cột)", "", () -> Config.guiCompact, v -> Config.guiCompact = v));

        return new Category("Khác", "more_horiz", "Test mua shop, thông báo và giao diện.", List.of(test, chat, look));
    }

    private GuiModel() {}
}
