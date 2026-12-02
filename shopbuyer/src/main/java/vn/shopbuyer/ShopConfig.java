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

    private static Path file() { return FabricLoader.getInstance().getConfigDir().resolve("shopbuyer.properties"); }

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
        } catch (Exception ignored) {}
    }

    private static void save() {
        Properties p = new Properties();
        for (Module m : Module.values()) p.setProperty("enabled." + m.id, String.valueOf(!off.contains(m)));
        try (OutputStream out = Files.newOutputStream(file())) { p.store(out, "ShopBuyer"); } catch (Exception ignored) {}
    }

    private ShopConfig() {}
}
