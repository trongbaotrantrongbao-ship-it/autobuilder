package vn.autobuilder;

import net.minecraft.block.*;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.state.property.Properties;
import net.minecraft.state.property.Property;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** So sánh block thật với block ảo của Litematica và quyết định cần làm gì. */
public final class StateDiff {

    public enum Act {
        DONE,          // đã khớp
        PLACE,         // cần đặt block
        PLACE_SLAB,    // slab đôi: cần đặt thêm nửa còn lại
        ADJUST,        // chỉnh bằng chuột phải (repeater, comparator, note block, trapdoor, fence gate)
        WATERLOG,      // cần đổ nước vào block
        WATER,         // schematic có khối nước nguồn: đặt bằng xô nước
        BLOCKED,       // có block sai chỗ / trạng thái không sửa được -> bỏ qua
        SKIP           // không xử lý (không khí, chất lỏng, nửa trên của block 2 ô...)
    }

    /** Thuộc tính do hệ thống/redstone quyết định, không cần khớp khi đặt. */
    private static final Set<String> IGNORED = Set.of(
            "waterlogged", "powered", "lit", "distance", "persistent",
            "triggered", "power", "stage", "enabled", "bites", "age",
            // do redstone / môi trường / hàng xóm quyết định, không phải do cách đặt
            "locked", "extended", "short", "snowy", "occupied", "moisture", "inverted", "bottom",
            "has_record", "has_book", "eye", "disarmed", "tilt", "signal_fire", "sculk_sensor_phase",
            "bloom", "shrieking", "can_summon", "dusted", "crafting", "ominous", "berries");

    /** Thuộc tính chỉnh được bằng chuột phải. */
    private static final Set<String> ADJUSTABLE = Set.of("delay", "mode", "note", "open");

    public static boolean isIgnored(Property<?> p, Block b) {
        if (IGNORED.contains(p.getName())) return true;
        return p.getName().equals("open") && b instanceof DoorBlock; // cửa 2 ô: bỏ qua trạng thái mở
    }

    public static List<Property<?>> diffProps(BlockState a, BlockState b) {
        List<Property<?>> out = new ArrayList<>();
        for (Property<?> p : b.getProperties()) {
            if (isIgnored(p, b.getBlock())) continue;
            if (!a.contains(p)) { out.add(p); continue; }
            Object x = a.get(p);
            Object y = b.get(p);
            if (!x.equals(y)) out.add(p);
        }
        return out;
    }

    private static final Set<String> SOFT = Set.of("shape", "north", "south", "east", "west", "up", "down", "hinge", "in_wall", "attached");

    /** Dây leo / địa y / sculk vein...: các mặt north..down là do cách đặt chọn, KHÔNG phải do hàng xóm. */
    private static boolean faceAttached(Block b) {
        String id = net.minecraft.registry.Registries.BLOCK.getId(b).getPath();
        return id.contains("vine") || id.contains("lichen") || id.contains("sculk_vein") || id.contains("resin_clump");
    }

    /** Thuộc tính này do hàng xóm tự cập nhật (hình dạng cầu thang, kết nối hàng rào/dây đá đỏ, kiểu rương đôi...)? */
    public static boolean isSoft(Property<?> p, Block b) {
        String n = p.getName();
        if (n.equals("type")) return b instanceof ChestBlock;     // rương đơn/đôi do rương bên cạnh quyết định
        if (!SOFT.contains(n)) return false;
        if (faceAttached(b) && !n.equals("shape")) return false;
        return true;
    }

    /**
     * Chỉ lệch các thuộc tính phụ thuộc hàng xóm -> vẫn coi là đúng (game tự cập nhật khi hàng xóm được đặt xong).
     * Trước đây các lệch này bị coi là "block sai" -> đào đi đặt lại vô ích rồi bỏ cuộc sau 2 lần.
     */
    public static boolean softOnly(List<Property<?>> d, Block b) {
        for (Property<?> p : d) if (!isSoft(p, b)) return false;
        return true;
    }

    public static boolean isDependentHalf(BlockState s) {
        if (s.contains(Properties.DOUBLE_BLOCK_HALF) && s.get(Properties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER)
            return true;
        return s.contains(Properties.BED_PART) && s.get(Properties.BED_PART) == BedPart.HEAD;
    }

    public static boolean isStillWater(BlockState s) {
        var f = s.getFluidState();
        return f.isStill() && f.isIn(net.minecraft.registry.tag.FluidTags.WATER);
    }

    public static Act diff(BlockState world, BlockState schem) {
        if (schem.getBlock() instanceof FluidBlock) {
            if (schem.isOf(Blocks.WATER) && schem.get(FluidBlock.LEVEL) == 0) {
                if (isStillWater(world)) return Act.DONE;
                if (world.isReplaceable()) return Act.WATER;
            }
            return Act.SKIP;
        }
        if (schem.isAir()) return Act.SKIP;
        if (isDependentHalf(schem) && world.getBlock() != schem.getBlock()) return Act.SKIP;

        if (world.getBlock() == schem.getBlock()) {
            if (schem.getBlock() instanceof SlabBlock
                    && schem.get(Properties.SLAB_TYPE) == SlabType.DOUBLE
                    && world.get(Properties.SLAB_TYPE) != SlabType.DOUBLE) {
                return Act.PLACE_SLAB;
            }
            List<Property<?>> d = diffProps(world, schem);
            if (d.isEmpty() || softOnly(d, schem.getBlock())) {
                if (schem.contains(Properties.WATERLOGGED) && schem.get(Properties.WATERLOGGED)
                        && world.contains(Properties.WATERLOGGED) && !world.get(Properties.WATERLOGGED)) {
                    return Act.WATERLOG;
                }
                return Act.DONE;
            }
            boolean adjustable = true;
            for (Property<?> p : d) {
                if (!ADJUSTABLE.contains(p.getName())) { adjustable = false; break; }
                if (p.getName().equals("open")
                        && !(schem.getBlock() instanceof TrapdoorBlock || schem.getBlock() instanceof FenceGateBlock)) {
                    adjustable = false; break;
                }
            }
            return adjustable ? Act.ADJUST : Act.BLOCKED;
        }
        if (world.isReplaceable()) return Act.PLACE;
        return Act.BLOCKED;
    }

    private StateDiff() {}
}
