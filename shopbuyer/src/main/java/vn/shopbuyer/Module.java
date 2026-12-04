package vn.shopbuyer;

import net.minecraft.item.Item;
import net.minecraft.item.Items;
import org.lwjgl.glfw.GLFW;

/** Mỗi món trong /shop là một module riêng: có phím riêng, bấm để bật (mua đầy kho) / bấm lại để dừng. */
public enum Module {
    TOTEM("totem", "Totem (Vật tố trường sinh)", "vat to truong sinh", Items.TOTEM_OF_UNDYING, GLFW.GLFW_KEY_J, 13, -1),
    CRYSTAL("crystal", "End Crystal (Pha Lê End)", "pha le end", Items.END_CRYSTAL, GLFW.GLFW_KEY_K, 10, 16),
    OBSIDIAN("obsidian", "Obsidian (Hắc diện thạch)", "hac dien thach", Items.OBSIDIAN, GLFW.GLFW_KEY_L, 9, 16),
    PEARL("pearl", "Ender Pearl (Ngọc Ender)", "ngoc ender", Items.ENDER_PEARL, GLFW.GLFW_KEY_UNKNOWN, 14, 15),
    EXP("exp", "Bình Kinh Nghiệm", "kinh nghiem", Items.EXPERIENCE_BOTTLE, GLFW.GLFW_KEY_UNKNOWN, 16, 16);

    public final String id, label, nameKey;
    public final Item item;
    public final int defaultKey;
    /** Ô món trong SHOP->GEAR và ô "đặt số lượng" trong menu mua (theo AutoShop của Night); -1 = không có. */
    public final int gearSlot, setSlot;

    Module(String id, String label, String nameKey, Item item, int defaultKey, int gearSlot, int setSlot) {
        this.id = id; this.label = label; this.nameKey = nameKey; this.item = item; this.defaultKey = defaultKey;
        this.gearSlot = gearSlot; this.setSlot = setSlot;
    }
}
