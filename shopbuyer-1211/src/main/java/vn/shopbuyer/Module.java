package vn.shopbuyer;

import net.minecraft.item.Item;
import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;

/** Mỗi món trong /shop là một module riêng: có phím riêng, bấm để bật (mua đầy kho) / bấm lại để dừng. */
public enum Module {
    TOTEM("totem", "Totem (Vật tố trường sinh)", "vat to truong sinh", Items.TOTEM_OF_UNDYING, GLFW.GLFW_KEY_J),
    CRYSTAL("crystal", "End Crystal (Pha Lê End)", "pha le end", Items.END_CRYSTAL, GLFW.GLFW_KEY_K),
    OBSIDIAN("obsidian", "Obsidian (Hắc diện thạch)", "hac dien thach", Items.OBSIDIAN, GLFW.GLFW_KEY_L);

    public final String id, label, nameKey;
    public final Item item;
    public final int defaultKey;

    Module(String id, String label, String nameKey, Item item, int defaultKey) {
        this.id = id; this.label = label; this.nameKey = nameKey; this.item = item; this.defaultKey = defaultKey;
    }
}
