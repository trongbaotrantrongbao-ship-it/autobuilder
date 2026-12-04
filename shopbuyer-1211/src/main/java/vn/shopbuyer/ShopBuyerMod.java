package vn.shopbuyer;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.lwjgl.glfw.GLFW;

import java.util.EnumMap;
import java.util.Map;

public class ShopBuyerMod implements ClientModInitializer {
    private final Map<Module, KeyBinding> keys = new EnumMap<>(Module.class);
    private KeyBinding cancel, menu, phase;
    private boolean openMenu;

    @Override
    public void onInitializeClient() {
        for (Module m : Module.values())
            keys.put(m, KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shopbuyer." + m.id,
                    InputUtil.Type.KEYSYM, m.defaultKey, "key.categories.shopbuyer")));
        cancel = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shopbuyer.cancel",
                InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "key.categories.shopbuyer"));

        menu = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shopbuyer.menu",
                InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, "key.categories.shopbuyer"));
        phase = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.shopbuyer.phase",
                InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "key.categories.shopbuyer"));
        ShopConfig.load();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null) { ShopRun.cur = null; return; }
            if (NightShop.active() && mc.player == null) return;
            for (Map.Entry<Module, KeyBinding> e : keys.entrySet())
                while (e.getValue().wasPressed()) {
                    if (mc.currentScreen != null) { ShopRun.say(mc, "Phím " + e.getKey().label + " bị bỏ qua: đang mở màn hình khác."); continue; }
                    if (!ShopConfig.enabled(e.getKey())) { ShopRun.say(mc, e.getKey().label + ": module đang TẮT (bật lại trong menu)."); continue; }
                    ShopRun.start(mc, e.getKey());
                }
            while (phase.wasPressed()) {
                if (mc.currentScreen != null) continue;
                if (!ShopConfig.phaseEnabled) { ShopRun.say(mc, "Phase: module đang TẮT."); continue; }
                Phase.run(mc);
            }
            while (menu.wasPressed()) if (mc.currentScreen == null) openMenu = true;
            if (openMenu && mc.currentScreen == null) { openMenu = false; mc.setScreen(new MenuScreen(keys, cancel, menu, phase)); }
            while (cancel.wasPressed()) if (ShopRun.active() || NightShop.active()) ShopRun.stop(mc, "Đã dừng mua.");
            ShopRun.tick(mc);
            NightShop.tick(mc);
            TotemSwap.tick(mc);
        });

        // lệnh thay phím: /shopbuy totem | crystal | obsidian | stop
        ClientCommandRegistrationCallback.EVENT.register((d, reg) -> {
            var root = ClientCommandManager.literal("shopbuy");
            for (Module m : Module.values())
                root.then(ClientCommandManager.literal(m.id).executes(c -> { ShopRun.start(MinecraftClient.getInstance(), m); return 1; }));
            root.then(ClientCommandManager.literal("phase").executes(c -> { Phase.run(MinecraftClient.getInstance()); return 1; }));
            root.then(ClientCommandManager.literal("menu").executes(c -> { openMenu = true; return 1; }));
            root.then(ClientCommandManager.literal("stop").executes(c -> { ShopRun.stop(MinecraftClient.getInstance(), "Đã dừng mua."); return 1; }));
            d.register(root);
        });
    }
}
