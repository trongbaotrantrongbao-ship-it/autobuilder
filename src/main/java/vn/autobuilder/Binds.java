package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import org.lwjgl.glfw.GLFW;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

/** Phím bật/tắt module gán trong ClickGui (lưu ở config guiBinds). */
public final class Binds {
    private static final Set<Integer> wasDown = new HashSet<>();

    static Map<String, Integer> all() {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : Config.guiBinds.split(";")) {
            int eq = part.indexOf('=');
            if (eq < 1) continue;
            try { out.put(part.substring(0, eq), Integer.parseInt(part.substring(eq + 1).trim())); }
            catch (NumberFormatException ignored) { }
        }
        return out;
    }

    static int get(String id) { return all().getOrDefault(id, 0); }

    /** key <= 0 = bỏ gán. Một phím chỉ thuộc một module. */
    static void set(String id, int key) {
        Map<String, Integer> m = all();
        if (key <= 0) m.remove(id);
        else {
            m.values().removeIf(v -> v == key);
            m.put(id, key);
        }
        StringBuilder sb = new StringBuilder();
        m.forEach((k, v) -> sb.append(k).append('=').append(v).append(';'));
        Config.guiBinds = sb.toString();
        Config.save();
        if (key > 0) wasDown.add(key);   // phím vừa gán còn đang giữ: không kích hoạt ngay
    }

    public static void tick(MinecraftClient mc) {
        if (Config.guiBinds.isEmpty() || mc.player == null || mc.getWindow() == null) return;
        long window = mc.getWindow().getHandle();
        for (Map.Entry<String, Integer> e : all().entrySet()) {
            int key = e.getValue();
            if (key <= GLFW.GLFW_KEY_SPACE - 1 || key > GLFW.GLFW_KEY_LAST) continue;
            boolean down = GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS;
            if (!down) wasDown.remove(key);
            else if (wasDown.add(key) && mc.currentScreen == null) GuiModel.toggle(mc, e.getKey());
        }
    }

    private Binds() {}
}
