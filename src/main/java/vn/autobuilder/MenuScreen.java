package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.CharInput;
import net.minecraft.client.input.KeyInput;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import vn.autobuilder.ui.ClickGui;
import vn.autobuilder.ui.McCanvas;

import java.util.*;

/** Menu ClickGui của mod – mở bằng Shift phải. Phần vẽ nằm trong gói {@code ui}. */
public class MenuScreen extends Screen implements ClickGui.Host, GuiModel.Ctl {
    private ClickGui gui;
    private long lastFrame = System.nanoTime();
    private boolean held;

    public MenuScreen() { super(Text.literal("ALICE AUTOBUILD PLUS")); }

    @Override public boolean shouldPause() { return false; }

    @Override
    protected void init() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (gui == null) gui = new ClickGui(GuiModel.build(mc, this), this);
        Builder b = AutoBuilderMod.BUILDER;
        if (b.scanner.st == Scanner.St.IDLE && b.scanner.version == 0) b.requestScan(mc);
    }

    @Override
    public void removed() { Config.save(); }

    private static float guiScale() { return (float) MinecraftClient.getInstance().getWindow().getScaleFactor(); }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {}   // nền do ClickGui tự vẽ

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        float dt = Math.min(.05f, (now - lastFrame) / 1_000_000_000f);
        lastFrame = now;
        float k = guiScale();
        if (!held) gui.mouseMove(mouseX * k, mouseY * k);
        McCanvas canvas = McCanvas.begin(context, k);
        try { gui.render(canvas, width * k, height * k, dt); }
        finally { canvas.end(); }
    }

    // ================================================================= nhập liệu

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (click.button() != 0 && click.button() != 1) return false;
        float k = guiScale();
        held = true;
        gui.mouseDown((float) click.x() * k, (float) click.y() * k, click.button());
        return true;
    }

    @Override
    public boolean mouseDragged(Click click, double dx, double dy) {
        float k = guiScale();
        gui.mouseMove((float) click.x() * k, (float) click.y() * k);
        return true;
    }

    @Override
    public boolean mouseReleased(Click click) {
        float k = guiScale();
        held = false;
        gui.mouseUp((float) click.x() * k, (float) click.y() * k);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        gui.scroll((float) vertical);
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (gui.key(input.key())) return true;
        if (input.key() == GLFW.GLFW_KEY_RIGHT_SHIFT) { close(); return true; }
        return super.keyPressed(input);
    }

    @Override
    public boolean charTyped(CharInput input) {
        return gui.typed(input.codepoint()) || super.charTyped(input);
    }

    // ================================================================= ClickGui.Host

    @Override public void toast(String msg) { gui.toast(msg.replaceAll("§.", "")); }

    @Override public int bind(String id) { return Binds.get(id); }

    @Override public void bind(String id, int key) { Binds.set(id, key); }

    @Override
    public String keyName(int key) {
        return InputUtil.Type.KEYSYM.createFromCode(key).getLocalizedText().getString().toUpperCase(Locale.ROOT);
    }

    private static Set<String> favorites() {
        Set<String> out = new LinkedHashSet<>(Arrays.asList(Config.guiFavorites.split(",")));
        out.remove("");
        return out;
    }

    @Override public boolean favorite(String id) { return favorites().contains(id); }

    @Override
    public void toggleFavorite(String id) {
        Set<String> f = favorites();
        if (!f.remove(id)) f.add(id);
        Config.guiFavorites = String.join(",", f);
        Config.save();
    }

    @Override public boolean compact() { return Config.guiCompact; }
    @Override public void compact(boolean v) { Config.guiCompact = v; }
    @Override public int accentIndex() { return Config.guiAccent; }
    @Override public void accentIndex(int i) { Config.guiAccent = Math.floorMod(i, ClickGui.ACCENTS.length); }
    @Override public boolean waves() { return Config.guiWaves; }
}
