package vn.autobuilder;

import net.fabricmc.loader.api.FabricLoader;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Cầu nối tới mod Litematica Printer (CC0) nếu bạn đã cài: bật/tắt "print mode" của nó cùng lúc với AutoBuilder,
 * để Printer lo việc ĐẶT block, còn AutoBuilder lo đi tới, giàn giáo, mua đồ, sửa block sai, xoay đầu.
 * Dùng reflection nên không bắt buộc phải có Printer.
 */
public final class PrinterBridge {
    private static final String CFG = "me.aleksilassila.litematica.printer.config.Configs";
    private static boolean on;

    public static boolean present() { return FabricLoader.getInstance().isModLoaded("litematica_printer"); }

    /** Printer đang đặt giúp (đã cài + bật trong tùy chọn + AutoBuilder đang chạy). */
    public static boolean active() { return on; }

    public static void apply(boolean enable) {
        on = false;
        if (!present()) return;
        try {
            Class<?> c = Class.forName(CFG);
            boolean want = enable && Config.usePrinter;
            set(c, "PRINT_MODE", "setBooleanValue", boolean.class, want);
            if (want) {
                set(c, "PRINT_IN_AIR", "setBooleanValue", boolean.class, false);   // luôn cần điểm tựa thật
                set(c, "PRINTING_RANGE", "setDoubleValue", double.class, Math.min(4.0, Config.fastRange));
                set(c, "PRINTING_INTERVAL", "setIntegerValue", int.class, 0);
            }
            on = want;
            gateState = want;
        } catch (Throwable ignored) {}
    }

    private static boolean gateState = true;

    /** Cho Printer đặt / tạm dừng đặt trong tick này (điều tiết tốc độ đặt, block/giây). */
    public static void gate(boolean allow) {
        if (!on || allow == gateState) return;
        gateState = allow;
        try { set(Class.forName(CFG), "PRINT_MODE", "setBooleanValue", boolean.class, allow); } catch (Throwable ignored) {}
    }

    private static void set(Class<?> c, String field, String method, Class<?> type, Object v) throws Exception {
        Field f = c.getField(field);
        Object cfg = f.get(null);
        Method m = cfg.getClass().getMethod(method, type);
        m.invoke(cfg, v);
    }

    private PrinterBridge() {}
}
