package vn.autobuilder;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;

public class AutoBuilderMod implements ClientModInitializer {

    public static final Builder BUILDER = new Builder();
    public static final ChestManager CHESTS = new ChestManager();

    private static KeyBinding menuKey, pauseKey, printerKey, digKey, digPosKey, digResetKey, bridgeKey;

    @Override
    public void onInitializeClient() {
        Config.load();
        CHESTS.load();

        KeyBinding.Category cat = KeyBinding.Category.create(Identifier.of("autobuilder", "main"));
        menuKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.menu", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_SHIFT, cat));

        pauseKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.pause", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        printerKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.printer", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        digKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.dig", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        digPosKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.digpos", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        digResetKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.digreset", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        bridgeKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.autobuilder.bridge", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, cat));
        FrameRenderer.register();
        AliceHud.register();

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (menuKey.wasPressed()) {
                if (mc.currentScreen == null && mc.player != null) mc.setScreen(new MenuScreen());
            }
            while (pauseKey.wasPressed()) BUILDER.setPaused(mc, !BUILDER.paused);
            while (printerKey.wasPressed()) BUILDER.setPrinter(mc, !BUILDER.printerOn);
            while (digKey.wasPressed()) Digger.toggle(mc);
            while (digPosKey.wasPressed()) Digger.selectCorner(mc);
            while (digResetKey.wasPressed()) Digger.clearCorners(mc);
            while (bridgeKey.wasPressed()) Bridge.toggle(mc);
            Spoofer.flush(mc);
            Extras.tick(mc);
            Binds.tick(mc);
            TestShop.tick(mc);
            Radar.tick(mc);
            Digger.tick(mc);
            Bridge.tick(mc);
            BUILDER.onTick(mc);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registry) ->
                dispatcher.register(ClientCommandManager.literal("autobuilder")
                        .then(ClientCommandManager.literal("start").executes(c -> { toggleOn(MinecraftClient.getInstance()); return 1; }))
                        .then(ClientCommandManager.literal("pause").executes(c -> { BUILDER.setPaused(MinecraftClient.getInstance(), !BUILDER.paused); return 1; }))
                        .then(ClientCommandManager.literal("printer").executes(c -> { MinecraftClient m = MinecraftClient.getInstance(); BUILDER.setPrinter(m, !BUILDER.printerOn); return 1; }))
                        .then(ClientCommandManager.literal("sprint").executes(c -> { Config.autoSprint = !Config.autoSprint; Config.save(); Util.chat(MinecraftClient.getInstance(), "Tự chạy nhanh: " + (Config.autoSprint ? "§aBẬT" : "§cTẮT")); return 1; }))
                        .then(ClientCommandManager.literal("bright").executes(c -> { Config.fullBright = !Config.fullBright; Config.save(); Util.chat(MinecraftClient.getInstance(), "Sáng tối đa: " + (Config.fullBright ? "§aBẬT" : "§cTẮT")); return 1; }))
                        .then(ClientCommandManager.literal("test").executes(c -> { TestShop.toggle(MinecraftClient.getInstance()); return 1; }))
                        .then(ClientCommandManager.literal("radar").executes(c -> { Radar.dump(MinecraftClient.getInstance()); return 1; }))
                        .then(ClientCommandManager.literal("bridge").executes(c -> { Bridge.toggle(MinecraftClient.getInstance()); return 1; }))
                        .then(ClientCommandManager.literal("dig")
                                .then(ClientCommandManager.literal("start").executes(c -> { Digger.toggle(MinecraftClient.getInstance()); return 1; }))
                                .then(ClientCommandManager.literal("stop").executes(c -> { Digger.stop(MinecraftClient.getInstance(), "§cĐÃ DỪNG§r đào base."); return 1; }))
                                .then(ClientCommandManager.literal("pos").executes(c -> { Digger.selectCorner(MinecraftClient.getInstance()); return 1; }))
                                .then(ClientCommandManager.literal("pos1").executes(c -> { Digger.setCorner(MinecraftClient.getInstance(), 1); return 1; }))
                                .then(ClientCommandManager.literal("pos2").executes(c -> { Digger.setCorner(MinecraftClient.getInstance(), 2); return 1; }))
                                .then(ClientCommandManager.literal("corners").executes(c -> { Digger.clearCorners(MinecraftClient.getInstance()); return 1; }))
                                .then(ClientCommandManager.literal("reset").executes(c -> { Digger.resetClear(MinecraftClient.getInstance()); return 1; })))
                        .then(ClientCommandManager.literal("stop").executes(c -> { BUILDER.setEnabled(MinecraftClient.getInstance(), false); return 1; }))
                        .then(ClientCommandManager.literal("menu").executes(c -> {
                            MinecraftClient mc = MinecraftClient.getInstance();
                            mc.send(() -> mc.setScreen(new MenuScreen())); return 1; }))
                        .then(ClientCommandManager.literal("status").executes(c -> { Util.chat(MinecraftClient.getInstance(), BUILDER.statusText()); return 1; }))
                        .then(ClientCommandManager.literal("reload").executes(c -> { Config.load(); Util.chat(MinecraftClient.getInstance(), "Đã nạp lại config."); return 1; }))
                        .then(ClientCommandManager.literal("radius")
                                .then(ClientCommandManager.argument("n", IntegerArgumentType.integer(4, 96))
                                        .executes(c -> {
                                            Config.scanRadius = IntegerArgumentType.getInteger(c, "n");
                                            Config.save();
                                            Util.chat(MinecraftClient.getInstance(), "Bán kính quét = " + Config.scanRadius);
                                            return 1; })))));
    }

    private static void toggleOn(MinecraftClient mc) {
        String err = BUILDER.startBuild(mc);
        if (err != null) Util.chat(mc, "§e" + err);
    }
}
