package vn.shopbuyer;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Cài đặt module Phase (chép từ Night): phím, bật/tắt, logic, crawl, antivoid, vật phẩm NCP, tự gỡ, debug. */
public class PhaseScreen extends Screen {
    private final Screen parent;
    private final KeyBinding phaseKey;
    private boolean listening;
    private ButtonWidget keyButton;
    private final List<Object[]> labels = new ArrayList<>();

    public PhaseScreen(Screen parent, KeyBinding phaseKey) {
        super(Text.literal("Phase"));
        this.parent = parent; this.phaseKey = phaseKey;
    }

    private static final String[] LOGICS = {"KingMC", "Grim", "NCP"};
    private static final String[] NCP_ITEMS = {"FireCharge", "FlintAndSteel", "Cobweb"};

    private static String next(String[] arr, String cur) {
        for (int i = 0; i < arr.length; i++) if (arr[i].equalsIgnoreCase(cur)) return arr[(i + 1) % arr.length];
        return arr[0];
    }

    private ButtonWidget toggle(int x, int y, int w, String name, Supplier<Boolean> get, Runnable flip) {
        return addDrawableChild(ButtonWidget.builder(label(name, get.get()), b -> { flip.run(); ShopConfig.save(); b.setMessage(label(name, get.get())); })
                .dimensions(x, y, w, 20).build());
    }

    private static Text label(String name, boolean on) { return Text.literal(name + ": " + (on ? "BẬT" : "TẮT")); }

    @Override
    protected void init() {
        labels.clear();
        int w = Math.max(100, Math.min(150, (width - 20) / 2)), gap = 6;
        int x0 = width / 2 - (w * 2 + gap) / 2, x1 = x0 + w + gap;
        int y = 40;
        labels.add(new Object[]{"Phím Phase (bấm = ném pearl chui vào block)  /  bật tắt module", x0, y - 12});
        keyButton = addDrawableChild(ButtonWidget.builder(keyText(), b -> { listening = true; keyButton.setMessage(Text.literal("> bấm phím <")); })
                .dimensions(x0, y, w, 20).build());
        toggle(x1, y, w, "Module", () -> ShopConfig.phaseEnabled, () -> ShopConfig.phaseEnabled = !ShopConfig.phaseEnabled);
        y += 36;
        labels.add(new Object[]{"Logic (KingMC / Grim / NCP)  /  Crawl", x0, y - 12});
        addDrawableChild(ButtonWidget.builder(Text.literal("Logic: " + ShopConfig.phaseLogic), b -> {
            ShopConfig.phaseLogic = next(LOGICS, ShopConfig.phaseLogic); ShopConfig.save(); b.setMessage(Text.literal("Logic: " + ShopConfig.phaseLogic));
        }).dimensions(x0, y, w, 20).build());
        toggle(x1, y, w, "Crawl", () -> ShopConfig.phaseCrawl, () -> ShopConfig.phaseCrawl = !ShopConfig.phaseCrawl);
        y += 36;
        labels.add(new Object[]{"AntiVoid (không chui vào chỗ dẫn xuống void)  /  Debug (in số liệu mỗi lần ném)", x0, y - 12});
        toggle(x0, y, w, "AntiVoid", () -> ShopConfig.phaseAntiVoid, () -> ShopConfig.phaseAntiVoid = !ShopConfig.phaseAntiVoid);
        toggle(x1, y, w, "Debug", () -> ShopConfig.phaseDebug, () -> ShopConfig.phaseDebug = !ShopConfig.phaseDebug);
        y += 36;
        labels.add(new Object[]{"Chỉ cho Logic NCP: vật phẩm bypass  /  tự gỡ sau khi chui", x0, y - 12});
        addDrawableChild(ButtonWidget.builder(Text.literal("Vật phẩm: " + ShopConfig.phaseNcpItem), b -> {
            ShopConfig.phaseNcpItem = next(NCP_ITEMS, ShopConfig.phaseNcpItem); ShopConfig.save(); b.setMessage(Text.literal("Vật phẩm: " + ShopConfig.phaseNcpItem));
        }).dimensions(x0, y, w, 20).build());
        toggle(x1, y, w, "Tự gỡ", () -> ShopConfig.phaseAutoRemove, () -> ShopConfig.phaseAutoRemove = !ShopConfig.phaseAutoRemove);
        y += 36;
        addDrawableChild(ButtonWidget.builder(Text.literal("PHASE NGAY"), b -> { close(); if (client != null) Phase.run(client); }).dimensions(x0, y, w, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Xong"), b -> close()).dimensions(x1, y, w, 20).build());
    }

    private Text keyText() { return Text.literal("Phím: ").append(phaseKey.getBoundKeyLocalizedText()); }

    private void bound(InputUtil.Key key) {
        phaseKey.setBoundKey(key);
        KeyBinding.updateKeysByCode();
        client.options.write();
        keyButton.setMessage(keyText());
        listening = false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (listening) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { listening = false; keyButton.setMessage(keyText()); }
            else if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) bound(InputUtil.UNKNOWN_KEY);
            else bound(InputUtil.fromKeyCode(keyCode, scanCode));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (listening && button >= 2) { bound(InputUtil.Type.MOUSE.createFromCode(button)); return true; }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void close() { if (client != null) client.setScreen(parent); }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("Phase – ném ender pearl để chui vào block (chép từ Night)"), width / 2, 12, 0xFFFFFF);
        for (Object[] l : labels) ctx.drawTextWithShadow(textRenderer, Text.literal((String) l[0]), (int) l[1], (int) l[2], 0xFFFFAA);
    }
}
