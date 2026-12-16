package vn.autobuilder;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.math.BlockPos;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collection;

/** Vùng quét: mặc định = hộp bao toàn bộ schematic Litematica đang bật; nếu không đọc được thì dùng cửa sổ quanh người chơi / điểm khóa. */
public final class Region {

    private static int[] cache;
    private static long cacheAt;

    /** {minX, minY, minZ, maxX, maxY, maxZ} (bao gồm). */
    public static int[] bounds(MinecraftClient mc) {
        int bottom = mc.world != null ? mc.world.getBottomY() : -64;
        int top = mc.world != null ? mc.world.getBottomY() + mc.world.getHeight() - 1 : 319;
        if (Config.scanWholeSchematic) {
            int[] s = schematicBox();
            if (s != null) return new int[]{s[0], Math.max(bottom, s[1]), s[2], s[3], Math.min(top, s[4]), s[5]};
        }
        int cx, cy, cz;
        if (Config.lockAnchor) { cx = Config.anchorX; cy = Config.anchorY; cz = Config.anchorZ; }
        else {
            BlockPos p = mc.player != null ? mc.player.getBlockPos() : BlockPos.ORIGIN;
            cx = p.getX(); cy = p.getY(); cz = p.getZ();
        }
        int r = Config.scanRadius;
        return new int[]{cx - r, Math.max(bottom, cy - Config.scanDown), cz - r,
                cx + r, Math.min(top, cy + Config.scanUp), cz + r};
    }

    /** true nếu đang dùng hộp bao schematic (không phải cửa sổ quanh người chơi). */
    public static boolean usingSchematic() { return Config.scanWholeSchematic && schematicBox() != null; }

    /** Hộp bao của mọi placement Litematica đang bật (đọc bằng reflection, lưu đệm 1 giây). */
    private static int[] schematicBox() {
        long now = System.currentTimeMillis();
        if (now - cacheAt < 1000) return cache;
        cacheAt = now;
        cache = null;
        try {
            Class<?> dm = Class.forName("fi.dy.masa.litematica.data.DataManager");
            Object mgr = dm.getMethod("getSchematicPlacementManager").invoke(null);
            Object all = mgr.getClass().getMethod("getAllSchematicsPlacements").invoke(mgr);
            int[] u = null;
            for (Object pl : (Collection<?>) all) {
                Boolean en = callBool(pl, "isEnabled");
                if (en != null && !en) continue;
                Object box = call(pl, "getEclosingBox");
                if (box == null) box = call(pl, "getEnclosingBox");
                if (box == null) continue;
                Integer a = geti(box, "minX"), b = geti(box, "minY"), c = geti(box, "minZ");
                Integer d = geti(box, "maxX"), e = geti(box, "maxY"), f = geti(box, "maxZ");
                if (a == null || b == null || c == null || d == null || e == null || f == null) continue;
                if (u == null) u = new int[]{a, b, c, d, e, f};
                else {
                    u[0] = Math.min(u[0], a); u[1] = Math.min(u[1], b); u[2] = Math.min(u[2], c);
                    u[3] = Math.max(u[3], d); u[4] = Math.max(u[4], e); u[5] = Math.max(u[5], f);
                }
            }
            if (u != null) {
                long vol = (long) (u[3] - u[0] + 1) * (u[4] - u[1] + 1) * (u[5] - u[2] + 1);
                if (vol > 0 && vol <= 60_000_000L) cache = u;
            }
        } catch (Throwable ignored) {}
        return cache;
    }

    private static String nameCache = "";
    private static long nameAt;

    /** Tên schematic đang bật trong Litematica (nếu đọc được). */
    public static String schematicName() {
        long now = System.currentTimeMillis();
        if (now - nameAt < 2000) return nameCache;
        nameAt = now;
        try {
            Class<?> dm = Class.forName("fi.dy.masa.litematica.data.DataManager");
            Object mgr = dm.getMethod("getSchematicPlacementManager").invoke(null);
            Object all = mgr.getClass().getMethod("getAllSchematicsPlacements").invoke(mgr);
            for (Object pl : (Collection<?>) all) {
                Boolean en = callBool(pl, "isEnabled");
                if (en != null && !en) continue;
                Object n = call(pl, "getName");
                if (n != null && !n.toString().isBlank()) { nameCache = n.toString(); return nameCache; }
            }
        } catch (Throwable ignored) {}
        return nameCache;
    }

    private static Object call(Object o, String m) {
        try { return o.getClass().getMethod(m).invoke(o); } catch (Throwable t) { return null; }
    }

    private static Boolean callBool(Object o, String m) {
        Object r = call(o, m);
        return r instanceof Boolean b ? b : null;
    }

    private static Integer geti(Object o, String n) {
        try {
            Field f = o.getClass().getField(n);
            Object v = f.get(o);
            if (v instanceof Number x) return x.intValue();
        } catch (Throwable ignored) {}
        for (String m : new String[]{n, "get" + Character.toUpperCase(n.charAt(0)) + n.substring(1)}) {
            try {
                Method me = o.getClass().getMethod(m);
                Object v = me.invoke(o);
                if (v instanceof Number x) return x.intValue();
            } catch (Throwable ignored) {}
        }
        return null;
    }

    public static void lockHere(MinecraftClient mc) {
        BlockPos p = mc.player.getBlockPos();
        Config.anchorX = p.getX(); Config.anchorY = p.getY(); Config.anchorZ = p.getZ();
        Config.lockAnchor = true;
    }

    private Region() {}
}
