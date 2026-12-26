package vn.autobuilder;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Cấu hình lưu ở config/autobuilder.properties (UTF-8). Mọi field public static được tự lưu/nạp. */
public final class Config {
    // ---- phạm vi quét
    public static int scanRadius = 32;        // nửa cạnh vùng quét (X/Z)
    public static int scanUp = 24;            // quét lên trên bao nhiêu block
    public static int scanDown = 8;           // quét xuống dưới bao nhiêu block
    public static boolean scanWholeSchematic = true; // quét TOÀN BỘ vùng schematic của Litematica (không phụ thuộc vị trí người chơi)
    public static boolean lockAnchor = false; // khóa tâm vùng quét tại một điểm
    public static int anchorX = 0, anchorY = 64, anchorZ = 0;
    public static boolean showHud = true;     // bảng ALICE AUTOBUILD PLUS trên màn hình
    public static boolean autoEat = true;     // tự ăn khi đói
    public static int eatBelow = 6;           // ăn khi thanh đói <= số này (6 = sắp không chạy nhanh được)
    public static boolean showFrame = true;   // hiện khung phạm vi trong thế giới

    // ---- tốc độ
    public static int delayTicks = 3;         // delay giữa 2 lần đặt block (tick, 20 tick = 1 giây)
    public static int adjustDelayTicks = 4;   // delay giữa các lần chỉnh (repeater, comparator...)
    public static int ahDelayTicks = 6;       // chậm lại mỗi bước khi xem/mua ở /ah (tick; càng lớn càng chậm)
    public static int ackTicks = 8;           // chờ server phản hồi sau mỗi lần đặt
    public static int maxAttempts = 4;

    // ---- hành vi
    public static int aimSpeed = 25;          // tốc độ xoay đầu (độ / tick)
    public static int aimSettleTicks = 2;     // đợi đầu đứng yên bao nhiêu tick rồi mới đặt
    public static boolean freeRotation = true;    // đặt hướng tự do kiểu EasyRedstone (piston/observer... đúng chiều dù đứng đâu)
    public static boolean chatMessages = true;    // thông báo của mod trong chat (tắt được)
    public static boolean actionBar = true;       // dòng trạng thái phía trên thanh hotbar
    public static boolean progressChat = true;    // báo tiến độ trong chat mỗi 10%
    public static boolean fixWrong = true;        // block sai: tự đào bỏ rồi đặt lại đúng
    public static boolean showWrong = true;       // vẽ viền đỏ quanh block sai
    public static boolean scaffoldGlass = true;   // ưu tiên kính làm giàn giáo (nếu có trong kho)
    public static boolean useChests = true;       // lấy đồ từ rương đã nhớ trước khi mua
    public static int chestRadius = 48;           // bán kính tìm rương
    public static int chestDelayTicks = 2;        // nhịp mở rương / lấy đồ
    public static boolean fastMode = true;    // đặt nhanh kiểu "Easy Place": nhiều block / tick, không chờ xoay đầu
    public static int printerDelay = 1;       // Printer: nghỉ giữa 2 đợt đặt (tick)
    public static double printerRange = 4.0;  // Printer: bán kính đặt (tối đa 4)
    public static boolean printerStatus = true; // Printer: hiện dòng trạng thái trên hotbar
    public static boolean gapJump = false;    // cho phép nhảy qua chỗ trống (mặc định TẮT: dễ rơi / mất totem)
    public static boolean sweepAim = true;    // đặt kiểu người chơi: tâm ngắm lướt thật nhanh qua từng block, đặt đúng điểm tâm đang chỉ
    public static int placePerTick = 4;       // số block tối đa mỗi tick ở chế độ nhanh (kiểu Nuker: quét hết block trong bán kính, đặt nhiều block mỗi tick)
    public static double fastRange = 4.0;     // bán kính đặt nhanh quanh mắt (tối đa 4 block)
    public static int blocksPerSecond = 13;   // tốc độ đặt trung bình (block/giây); >= 60 = không giới hạn. 13 ≈ 10 block trong 0,75 giây như video
    public static int fastDelayTicks = 1;     // nghỉ giữa 2 đợt đặt ở chế độ nhanh
    public static int scanMsPerTick = 15;     // thời gian quét tối đa mỗi tick (ms) – càng cao quét càng nhanh
    public static int approachMode = 0;       // góc đặt: 0 tự động, 1 cao, 2 thấp, 3 phải, 4 trái, 5 chéo, 6 ngẫu nhiên
    public static int layerRetries = 3;       // số lần thử lại các block lỗi trong tầng trước khi bỏ qua
    public static boolean rotateHead = true;  // xoay đầu thật theo hướng đặt
    public static boolean usePrinter = true;  // nếu đã cài Litematica Printer: để nó lo việc đặt block
    public static boolean headFollow = true;  // sau mỗi block vừa đặt, đầu xoay mượt về phía block đó (cả khi đặt nhanh / vừa đi)
    public static boolean noGui = true;       // khi đang xây: chặn client mở GUI của hopper/rương/lò... (xóa GUI bên client, đóng lại phía server)
    public static boolean sneakEdge = true;   // tự ngồi (sneak) khi đứng/đi gần mép để không bị rơi
    public static boolean autoMove = true;    // tự đi tới block cần đặt
    public static boolean autoBuy = true;     // tự mua đồ thiếu qua /ah (sau khi đã đồng ý báo giá)
    public static double reach = 4.0;          // tối đa 4 block (không đặt xa hơn)
    public static int swapHotbarSlot = 8;


    // ---- Đào base (Auto Base Mining): cuốc 3x3, từ tầng trên xuống tầng dưới
    public static boolean digHasC1 = false, digHasC2 = false;
    public static int digC1X, digC1Y, digC1Z, digC2X, digC2Y, digC2Z;
    public static boolean radarOn = true;          // quét người chơi (kể cả tàng hình) trong vùng tải được
    public static boolean radarChat = true, radarSound = true, radarHud = true, radarEsp = true, radarLog = true;
    public static int guiAccent = 0;               // ClickGui: màu nhấn
    public static boolean guiCompact = false;      // ClickGui: 2 cột thay vì 3
    public static boolean guiWaves = true;         // ClickGui: nền sóng
    public static String guiFavorites = "";        // id module gắn sao, cách nhau dấu phẩy
    public static String guiBinds = "";            // phím gán trong ClickGui: id=mã;id=mã
    public static int testItem = 0;               // module Test: món mua (xem TestShop.Product)
    public static int testAmount = 0;             // 0 = đầy kho
    public static int testDelay = 4;              // số tick giữa 2 bước
    public static boolean testAutoTotem = false;  // đang mở menu mà tay phụ trống: tự đưa totem vào
    public static boolean autoSprint = true;       // đi tới là tự chạy nhanh
    public static boolean fullBright = true;       // sáng tối đa (nhìn đêm phía client)
    public static boolean digBaritone = true;      // dùng Baritone (đã nhúng sẵn) để đi tới chỗ đứng
    public static boolean digEntryC2 = false;      // tầng mới luôn xuống từ góc: false = Góc 1, true = Góc 2 (góc đánh dấu bằng khối kim cương)
    public static boolean digBridge = true;        // bắc cầu bằng module Bắc cầu của mod (ngồi, đặt block vào mặt bên mép) khi chỗ đứng cách xa / không có nền
    public static int digOvershoot = 1;            // tối đa được đào lố ra ngoài vùng bao nhiêu block (0 hoặc 1)
    public static double digReach = 4.0;           // tầm với khi đào (tối đa 4)
    public static int digMinPitch = 30;            // góc cúi tối thiểu (độ) khi cuốc 3x3: đứng gần, nhìn xuống để mặt phẳng 3x3 nằm ngang
    public static int digDurability = 30;          // độ bền còn lại <= số này thì dừng đào để sửa / đổi cúp
    public static boolean digMend = true;          // tự sửa cúp bằng chai EXP (cúp ở tay trái, ném chai xuống chân)
    public static boolean digMendForce = false;    // sửa cả khi cúp không có Mending (server tùy biến)
    public static int digMendToPct = 100;          // sửa tới bao nhiêu % độ bền
    public static boolean digGravel = true;        // xử lý cát / sỏi rơi: chờ ổn định rồi kiểm tra lại tầng
    public static boolean digProtect = true;       // không phá rương / lò / redstone: bỏ ô 3x3 có chúng
    public static int digMinHealth = 8;            // máu <= số này thì tạm dừng đào
    public static boolean digChat = true;          // Chat Feedback của module đào
    public static boolean digRenderBox = true;     // vẽ hộp vùng đào
    public static int digShapeMode = 2;            // 0 mặt, 1 viền, 2 cả hai
    public static int digSideColor = 0x6038309A;   // ARGB
    public static int digLineColor = 0xFFE040FB;   // ARGB

    public static int bridgeMax = 0;               // Bắc cầu: số block tối đa (0 = không giới hạn)

    // ---- /ah
    public static double maxPricePerListing = 5_000_000;
    public static double budgetFactor = 1.25; // cho phép chi vượt báo giá tối đa 25%
    public static int buyMaxTries = 3;
    public static boolean preferFullStack = true; // ưu tiên stack đầy (64); không thấy thì bấm mũi tên trang sau
    public static int maxPages = 8;               // tối đa số trang /ah được lật
    public static String ahCommand = "ah search %s";
    public static String resultTitle = "tìm kiếm";
    public static String confirmTitle = "xác nhận";
    public static String confirmButtonName = "đồng ý";
    public static String scaffoldItems = "minecraft:cobblestone,minecraft:dirt,minecraft:netherrack";

    private static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("autobuilder.properties");
    }

    public static void load() {
        Properties p = new Properties();
        Path f = file();
        if (Files.exists(f)) {
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) { p.load(r); } catch (IOException ignored) {}
        }
        for (Field fd : Config.class.getDeclaredFields()) {
            if (!Modifier.isStatic(fd.getModifiers()) || !Modifier.isPublic(fd.getModifiers())) continue;
            String v = p.getProperty(fd.getName());
            if (v == null) continue;
            try {
                Class<?> t = fd.getType();
                if (t == int.class) fd.setInt(null, Integer.parseInt(v.trim()));
                else if (t == double.class) fd.setDouble(null, Double.parseDouble(v.trim()));
                else if (t == boolean.class) fd.setBoolean(null, Boolean.parseBoolean(v.trim()));
                else if (t == String.class) fd.set(null, v);
            } catch (Exception ignored) {}
        }
        clamp();
        resultTitle = resultTitle.toLowerCase();
        confirmTitle = confirmTitle.toLowerCase();
        confirmButtonName = confirmButtonName.toLowerCase();
        save();
    }

    public static void clamp() {
        scanRadius = Math.max(4, Math.min(96, scanRadius));
        scanUp = Math.max(0, Math.min(96, scanUp));
        scanDown = Math.max(0, Math.min(96, scanDown));
        // tốc độ đặt LUÔN tối đa (đã bỏ các thanh chỉnh tốc độ): ghi đè cả giá trị cũ trong file cấu hình
        aimSpeed = 180;
        aimSettleTicks = 0;
        delayTicks = 0;
        adjustDelayTicks = 1;
        gapJump = false;
        printerDelay = Math.max(0, Math.min(10, printerDelay));
        printerRange = Math.max(1.0, Math.min(4.0, printerRange));
        fastMode = true;
        fastDelayTicks = 0;
        placePerTick = 9;
        blocksPerSecond = 60;
        scanMsPerTick = 90;
        digOvershoot = Math.max(0, Math.min(1, digOvershoot));
        digReach = Math.max(2.0, Math.min(4.0, digReach));
        digMinPitch = Math.max(10, Math.min(70, digMinPitch));
        digDurability = Math.max(0, Math.min(500, digDurability));
        digMendToPct = Math.max(10, Math.min(100, digMendToPct));
        digMinHealth = Math.max(0, Math.min(19, digMinHealth));
        digShapeMode = Math.max(0, Math.min(2, digShapeMode));
        bridgeMax = Math.max(0, Math.min(500, bridgeMax));
        testDelay = Math.max(0, Math.min(20, testDelay));
        testAmount = Math.max(0, Math.min(2304, testAmount));
        swapHotbarSlot = Math.max(0, Math.min(8, swapHotbarSlot));
        reach = Math.max(2.5, Math.min(4.0, reach));
        fastRange = Math.max(1.0, Math.min(4.0, fastRange));
        maxPages = Math.max(30, Math.min(200, maxPages));      // đủ trang để gom đủ số lượng cần
    }

    public static void save() {
        clamp();
        Properties p = new Properties();
        for (Field fd : Config.class.getDeclaredFields()) {
            if (!Modifier.isStatic(fd.getModifiers()) || !Modifier.isPublic(fd.getModifiers())) continue;
            try { p.setProperty(fd.getName(), String.valueOf(fd.get(null))); } catch (Exception ignored) {}
        }
        try (Writer w = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
            p.store(w, "AutoBuilder config");
        } catch (IOException ignored) {}
    }

    private Config() {}
}
