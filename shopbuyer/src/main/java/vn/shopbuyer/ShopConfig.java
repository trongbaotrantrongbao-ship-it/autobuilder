package vn.shopbuyer;

import net.fabricmc.loader.api.FabricLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Properties;
import java.util.Set;

/** Lưu bật/tắt từng module (phím bấm do game tự lưu trong options.txt). */
public final class ShopConfig {
    private static final Set<Module> off = EnumSet.noneOf(Module.class);

    /** Độ trễ trước mỗi phản hồi của mod với 1 menu (ms). 0 = nhanh nhất. */
    public static int delayMs = 0;
    /** Số lượt mua gửi dồn mỗi đợt (1 = tắt gửi dồn, chạy từng bước một). */
    public static int chunk = 1;
    /** Chờ bao lâu rồi mới gõ /shop sau khi bật module (ms). */
    public static int startDelayMs = 0;
    /** Đang mở shop/kho mà nổ totem: tự đổi totem trong kho vào tay phụ. */
    public static boolean autoTotem = true;
    /** true = dùng bản chép AutoShop của Night; false = bản siêu tốc của mình (gói mạng). */
    public static boolean nightMode = true;
    public static int nightDelay = 4;   // số tick giữa 2 bước (như Night)
    public static boolean debug = false;
    // Phase (chép từ Night)
    public static boolean phaseEnabled = true, phaseCrawl = false, phaseAntiVoid = true, phaseDebug = false, phaseAutoRemove = true;
    public static String phaseLogic = "KingMC", phaseNcpItem = "FireCharge";

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("shopbuyer.properties"); }

    /** Số lượng mua mỗi lần cho từng module: 0 = đầy kho. */
    public static final int[] AMOUNTS = {0, 1, 5, 10, 16, 32, 64, 128, 256};
    private static final java.util.Map<Module, Integer> amounts = new java.util.EnumMap<>(Module.class);
    public static int amount(Module m) { return amounts.getOrDefault(m, 0); }
    public static void setAmount(Module m, int n) { amounts.put(m, n); }
    public static int nextAmount(Module m) {
        int cur = amount(m);
        for (int i = 0; i < AMOUNTS.length; i++) if (AMOUNTS[i] == cur) return AMOUNTS[(i + 1) % AMOUNTS.length];
        return AMOUNTS[0];
    }

    public static boolean enabled(Module m) { return !off.contains(m); }

    public static void toggle(Module m) {
        if (!off.remove(m)) off.add(m);
        save();
    }

    public static void load() {
        off.clear();
        try (InputStream in = Files.newInputStream(file())) {
            Properties p = new Properties();
            p.load(in);
            for (Module m : Module.values()) if ("false".equals(p.getProperty("enabled." + m.id))) off.add(m);
            for (Module m : Module.values()) amounts.put(m, geti(p, "amount." + m.id, 0, 0, 2304));
            phaseEnabled = !"false".equals(p.getProperty("phaseEnabled"));
            phaseCrawl = "true".equals(p.getProperty("phaseCrawl"));
            phaseAntiVoid = !"false".equals(p.getProperty("phaseAntiVoid"));
            phaseDebug = "true".equals(p.getProperty("phaseDebug"));
            phaseAutoRemove = !"false".equals(p.getProperty("phaseAutoRemove"));
            if (p.getProperty("phaseLogic") != null) phaseLogic = p.getProperty("phaseLogic");
            if (p.getProperty("phaseNcpItem") != null) phaseNcpItem = p.getProperty("phaseNcpItem");
            nightMode = !"false".equals(p.getProperty("nightMode"));
            nightDelay = geti(p, "nightDelay", nightDelay, 0, 20);
            autoTotem = !"false".equals(p.getProperty("autoTotem"));
            if ("3".equals(p.getProperty("cfgVer"))) {          // bỏ cấu hình tốc độ cũ (gây kẹt), dùng mặc định mới an toàn
                delayMs = geti(p, "delayMs", delayMs, 0, 1000);
                chunk = geti(p, "chunk", chunk, 1, 12);
                startDelayMs = geti(p, "startDelayMs", startDelayMs, 0, 3000);
            }
        } catch (Exception ignored) {}
    }

    private static int geti(Properties p, String k, int def, int lo, int hi) {
        try { return Math.max(lo, Math.min(hi, Integer.parseInt(p.getProperty(k)))); } catch (Exception e) { return def; }
    }

    public static void save() {
        Properties p = new Properties();
        for (Module m : Module.values()) p.setProperty("enabled." + m.id, String.valueOf(!off.contains(m)));
        for (Module m : Module.values()) p.setProperty("amount." + m.id, String.valueOf(amount(m)));
        p.setProperty("cfgVer", "3");
        p.setProperty("phaseEnabled", String.valueOf(phaseEnabled));
        p.setProperty("phaseCrawl", String.valueOf(phaseCrawl));
        p.setProperty("phaseAntiVoid", String.valueOf(phaseAntiVoid));
        p.setProperty("phaseDebug", String.valueOf(phaseDebug));
        p.setProperty("phaseAutoRemove", String.valueOf(phaseAutoRemove));
        p.setProperty("phaseLogic", phaseLogic);
        p.setProperty("phaseNcpItem", phaseNcpItem);
        p.setProperty("nightMode", String.valueOf(nightMode));
        p.setProperty("nightDelay", String.valueOf(nightDelay));
        p.setProperty("autoTotem", String.valueOf(autoTotem));
        p.setProperty("delayMs", String.valueOf(delayMs));
        p.setProperty("chunk", String.valueOf(chunk));
        p.setProperty("startDelayMs", String.valueOf(startDelayMs));
        try (OutputStream out = Files.newOutputStream(file())) { p.store(out, "ShopBuyer"); } catch (Exception ignored) {}
    }

    private ShopConfig() {}
}
