package vn.shopbuyer;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.client.gui.widget.SliderWidget;
import org.lwjgl.glfw.GLFW;
import java.util.function.IntConsumer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Menu chỉnh phím bật từng module, bật/tắt module, và mua ngay. */
public class MenuScreen extends Screen {
    private final Map<Module, KeyBinding> keys;
    private final KeyBinding cancel, menuKey, phaseKey;
    private KeyBinding listening;
    private final Map<KeyBinding, ButtonWidget> keyButtons = new HashMap<>();
    private final List<Object[]> labels = new ArrayList<>();   // {text, x, y}

    public MenuScreen(Map<Module, KeyBinding> keys, KeyBinding cancel, KeyBinding menuKey, KeyBinding phaseKey) {
        super(Text.literal("ShopBuyer"));
        this.keys = keys; this.cancel = cancel; this.menuKey = menuKey; this.phaseKey = phaseKey;
    }

    @Override
    protected void init() {
        keyButtons.clear();
        labels.clear();
        int w = Math.max(54, Math.min(100, (width - 24) / 4)), gap = 4;
        int tw = w * 4 + gap * 3;
        int x0 = width / 2 - tw / 2;
        int w3 = (tw - 2 * gap) / 3;
        int y = 28;
        for (Module m : Module.values()) {
            labels.add(new Object[]{m.label, x0, y});
            KeyBinding kb = keys.get(m);
            keyButtons.put(kb, addDrawableChild(ButtonWidget.builder(keyText(kb), b -> listen(kb)).dimensions(x0, y + 11, w, 20).build()));
            addDrawableChild(ButtonWidget.builder(enabledText(m), b -> { ShopConfig.toggle(m); b.setMessage(enabledText(m)); })
                    .dimensions(x0 + w + gap, y + 11, w, 20).build());
            addDrawableChild(ButtonWidget.builder(amountText(m), b -> { ShopConfig.setAmount(m, ShopConfig.nextAmount(m)); ShopConfig.save(); b.setMessage(amountText(m)); })
                    .dimensions(x0 + 2 * (w + gap), y + 11, w, 20).build());
            addDrawableChild(ButtonWidget.builder(Text.literal("MUA NGAY"), b -> { close(); ShopRun.start(client, m); })
                    .dimensions(x0 + 3 * (w + gap), y + 11, w, 20).build());
            y += 33;
        }
        labels.add(new Object[]{"Tốc độ (chế độ SIÊU TỐC): trễ mỗi bước / gửi dồn / trễ trước /shop", x0, y});
        addDrawableChild(new Slide(x0, y + 11, w3, "Trễ bước", 0, 500, ShopConfig.delayMs, " ms", v -> ShopConfig.delayMs = v));
        addDrawableChild(new Slide(x0 + w3 + gap, y + 11, w3, "Gửi dồn", 1, 12, ShopConfig.chunk, " lượt", v -> ShopConfig.chunk = v));
        addDrawableChild(new Slide(x0 + 2 * (w3 + gap), y + 11, w3, "Trễ /shop", 0, 2000, ShopConfig.startDelayMs, " ms", v -> ShopConfig.startDelayMs = v));
        y += 33;
        labels.add(new Object[]{"Tự đổi totem khi nổ  /  Chế độ mua  /  Trễ bước của Night (tick)", x0, y});
        addDrawableChild(ButtonWidget.builder(Text.literal(ShopConfig.autoTotem ? "Tự đổi totem: BẬT" : "Tự đổi totem: TẮT"), b -> {
            ShopConfig.autoTotem = !ShopConfig.autoTotem; ShopConfig.save();
            b.setMessage(Text.literal(ShopConfig.autoTotem ? "Tự đổi totem: BẬT" : "Tự đổi totem: TẮT"));
        }).dimensions(x0, y + 11, w3, 20).build());
        addDrawableChild(ButtonWidget.builder(modeText(), b -> { ShopConfig.nightMode = !ShopConfig.nightMode; ShopConfig.save(); b.setMessage(modeText()); })
                .dimensions(x0 + w3 + gap, y + 11, w3, 20).build());
        addDrawableChild(new Slide(x0 + 2 * (w3 + gap), y + 11, w3, "Night trễ", 0, 20, ShopConfig.nightDelay, " tick", v -> ShopConfig.nightDelay = v));
        y += 33;
        labels.add(new Object[]{"Phím dừng mua / Phím mở menu này / Cài đặt Phase (Esc = đóng menu)", x0, y});
        keyButtons.put(cancel, addDrawableChild(ButtonWidget.builder(keyText(cancel), b -> listen(cancel)).dimensions(x0, y + 11, w3, 20).build()));
        keyButtons.put(menuKey, addDrawableChild(ButtonWidget.builder(keyText(menuKey), b -> listen(menuKey)).dimensions(x0 + w3 + gap, y + 11, w3, 20).build()));
        addDrawableChild(ButtonWidget.builder(Text.literal("Phase ⚙"), b -> client.setScreen(new PhaseScreen(this, phaseKey))).dimensions(x0 + 2 * (w3 + gap), y + 11, w3, 20).build());
    }

    private static Text amountText(Module m) {
        int a = ShopConfig.amount(m);
        return Text.literal(a == 0 ? "Mua: ĐẦY KHO" : "Mua: " + a);
    }

    private static Text modeText() { return Text.literal(ShopConfig.nightMode ? "Chế độ: NIGHT" : "Chế độ: SIÊU TỐC"); }

    private static class Slide extends SliderWidget {
        private final String name, unit;
        private final int min, max;
        private final IntConsumer set;

        Slide(int x, int y, int w, String name, int min, int max, int val, String unit, IntConsumer set) {
            super(x, y, w, 20, Text.empty(), (val - min) / (double) (max - min));
            this.name = name; this.unit = unit; this.min = min; this.max = max; this.set = set;
            updateMessage();
        }

        private int val() { return min + (int) Math.round(value * (max - min)); }

        @Override protected void updateMessage() { setMessage(Text.literal(name + ": " + val() + unit)); }

        @Override protected void applyValue() { set.accept(val()); ShopConfig.save(); }
    }

    private Text keyText(KeyBinding kb) {
        return Text.literal("Phím: ").append(kb.getBoundKeyLocalizedText());
    }

    private Text enabledText(Module m) {
        return Text.literal(ShopConfig.enabled(m) ? "Module: BẬT" : "Module: TẮT");
    }

    private void listen(KeyBinding kb) {
        if (listening != null) keyButtons.get(listening).setMessage(keyText(listening));
        listening = kb;
        keyButtons.get(kb).setMessage(Text.literal("> bấm phím <"));
    }

    private void bound(KeyBinding kb, InputUtil.Key key) {
        kb.setBoundKey(key);
        KeyBinding.updateKeysByCode();
        client.options.write();
        keyButtons.get(kb).setMessage(keyText(kb));
        listening = null;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (listening != null) {
            KeyBinding kb = listening;
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) { listening = null; keyButtons.get(kb).setMessage(keyText(kb)); }
            else if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) bound(kb, InputUtil.UNKNOWN_KEY);
            else bound(kb, InputUtil.fromKeyCode(keyCode, scanCode));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (listening != null && button >= 2) {          // nút giữa / nút phụ của chuột cũng gán được
            bound(listening, InputUtil.Type.MOUSE.createFromCode(button));
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("ShopBuyer – Phím / Module / Số lượng (bấm để đổi: đầy kho,1,5,10,16,32,64...) / MUA NGAY"), width / 2, 12, 0xFFFFFF);
        for (Object[] l : labels) ctx.drawTextWithShadow(textRenderer, Text.literal((String) l[0]), (int) l[1], (int) l[2], 0xFFFFAA);
    }
}
