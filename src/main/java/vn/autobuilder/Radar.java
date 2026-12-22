package vn.autobuilder;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.sound.PositionedSoundInstance;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * RADAR người chơi: quét mọi người chơi mà máy bạn đang nhận từ server (tức là trong các chunk / vùng tải được),
 * kể cả người đang TÀNG HÌNH (server vẫn gửi thực thể, chỉ là không vẽ ra). Ghi tên vào danh sách, báo trong mod.
 * Giới hạn: chỉ thấy người mà server gửi thực thể cho bạn; người bị plugin "vanish" ẩn khỏi client thì không thể thấy.
 */
public final class Radar {

    public static final class Entry {
        public String name;
        public UUID uuid;
        public long firstSeen, lastSeen, enteredAt;
        public double x, y, z, dist;
        public boolean invisible, invisibleEver, inRange, listed;
        public float health;
        public int times;
        public String dim = "";
    }

    private static final LinkedHashMap<UUID, Entry> map = new LinkedHashMap<>();
    private static int tick, scanned;
    private static final DateTimeFormatter TF = DateTimeFormatter.ofPattern("HH:mm:ss");

    private Radar() {}

    public static int scannedCount() { return scanned; }
    public static int totalCount() { return map.size(); }

    public static int inRangeCount() {
        int n = 0;
        for (Entry e : map.values()) if (e.inRange) n++;
        return n;
    }

    /** Danh sách: đang trong vùng trước (gần nhất trước), rồi người đã rời (mới thấy gần nhất trước). */
    public static List<Entry> list() {
        List<Entry> l = new ArrayList<>(map.values());
        l.sort((a, b) -> {
            if (a.inRange != b.inRange) return a.inRange ? -1 : 1;
            if (a.inRange) return Double.compare(a.dist, b.dist);
            return Long.compare(b.lastSeen, a.lastSeen);
        });
        return l;
    }

    public static List<AbstractClientPlayerEntity> nearby(MinecraftClient mc) {
        if (mc.world == null || mc.player == null) return List.of();
        List<AbstractClientPlayerEntity> out = new ArrayList<>();
        for (AbstractClientPlayerEntity p : mc.world.getPlayers()) if (p != mc.player) out.add(p);
        return out;
    }

    public static void clear() { map.clear(); scanned = 0; }

    public static void tick(MinecraftClient mc) {
        if (!Config.radarOn || mc.player == null || mc.world == null) return;
        if (++tick % 4 != 0) return;
        long now = System.currentTimeMillis();
        Set<UUID> seen = new HashSet<>();
        String dim = mc.world.getRegistryKey().getValue().toString();
        var handler = mc.getNetworkHandler();
        scanned = 0;
        for (AbstractClientPlayerEntity p : nearby(mc)) {
            scanned++;
            UUID id = p.getUuid();
            seen.add(id);
            Entry e = map.get(id);
            boolean fresh = e == null;
            boolean returned = e != null && !e.inRange && now - e.lastSeen > 10_000;
            if (fresh) {
                if (map.size() >= 300) { UUID first = map.keySet().iterator().next(); map.remove(first); }
                e = new Entry();
                e.uuid = id;
                e.firstSeen = now;
                map.put(id, e);
            }
            e.name = p.getName().getString();
            e.x = p.getX(); e.y = p.getY(); e.z = p.getZ();
            e.dist = Math.sqrt(p.squaredDistanceTo(mc.player));
            e.invisible = p.isInvisible();
            if (e.invisible) e.invisibleEver = true;
            e.health = p.getHealth();
            e.dim = dim;
            try { e.listed = handler != null && handler.getPlayerListEntry(id) != null; } catch (Throwable t) { e.listed = true; }
            if (fresh || returned) { e.times++; e.enteredAt = now; alert(mc, e, fresh); }
            e.inRange = true;
            e.lastSeen = now;
        }
        for (Entry e : map.values()) if (!seen.contains(e.uuid)) e.inRange = false;
    }

    private static void alert(MinecraftClient mc, Entry e, boolean fresh) {
        String where = "chunk (" + ((int) Math.floor(e.x) >> 4) + ", " + ((int) Math.floor(e.z) >> 4) + ")";
        if (Config.radarChat) {
            mc.player.sendMessage(Text.literal("§5[ALICE]§r §c[Radar]§r §e" + e.name + "§r " + (fresh ? "xuất hiện" : "quay lại")
                    + (e.invisible ? " §c(TÀNG HÌNH)§r" : "") + (e.listed ? "" : " §7(không có trong tab)§r")
                    + " – cách §b" + (int) e.dist + "§r block, " + where), false);
        }
        if (Config.radarSound) {
            try { mc.getSoundManager().play(PositionedSoundInstance.master(SoundEvents.BLOCK_NOTE_BLOCK_PLING.value(), e.invisible ? 0.6f : 1.2f)); } catch (Throwable ignored) { }
        }
        if (Config.radarLog) log(e, fresh, where);
    }

    private static void log(Entry e, boolean fresh, String where) {
        try {
            Path f = FabricLoader.getInstance().getConfigDir().resolve("autobuilder-radar.txt");
            String line = LocalTime.now().format(TF) + " | " + e.name + " | " + (fresh ? "xuất hiện" : "quay lại")
                    + (e.invisible ? " | TÀNG HÌNH" : "") + " | " + e.dim + " | " + (int) e.x + " " + (int) e.y + " " + (int) e.z + " | " + where + System.lineSeparator();
            Files.writeString(f, line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Throwable ignored) { }
    }

    public static String ago(long ms) {
        long s = Math.max(0, (System.currentTimeMillis() - ms) / 1000);
        return s < 60 ? s + "s" : s < 3600 ? (s / 60) + "p" : (s / 3600) + "g";
    }

    /** Bảng nhỏ góc phải trên màn hình: người đang trong vùng quét. */
    public static void renderHud(DrawContext c, MinecraftClient mc) {
        if (!Config.radarOn || !Config.radarHud) return;
        List<Entry> in = new ArrayList<>();
        for (Entry e : list()) if (e.inRange) in.add(e);
        if (in.isEmpty()) return;
        var tr = mc.textRenderer;
        int rows = Math.min(6, in.size());
        int w = 150, h = 16 + rows * 10 + (in.size() > rows ? 10 : 0);
        int x = mc.getWindow().getScaledWidth() - w - 4, y = 30;
        c.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFFFF5C5C);
        c.fill(x, y, x + w, y + h, 0xE0141018);
        c.drawTextWithShadow(tr, "RADAR · " + in.size() + " người", x + 5, y + 4, 0xFFFF5C5C);
        int cy = y + 16;
        for (int i = 0; i < rows; i++) {
            Entry e = in.get(i);
            String d = (int) e.dist + "m";
            String name = tr.trimToWidth(e.name + (e.invisible ? " [ẨN]" : ""), w - 10 - tr.getWidth(d) - 4);
            c.drawTextWithShadow(tr, name, x + 5, cy, e.invisible ? 0xFFFF5C5C : 0xFFFFFFFF);
            c.drawTextWithShadow(tr, d, x + w - 5 - tr.getWidth(d), cy, 0xFFB9B0C4);
            cy += 10;
        }
        if (in.size() > rows) c.drawTextWithShadow(tr, "+" + (in.size() - rows) + " người nữa…", x + 5, cy, 0xFFB9B0C4);
    }

    /** In danh sách ra chat (lệnh /autobuilder radar). */
    public static void dump(MinecraftClient mc) {
        if (mc.player == null) return;
        List<Entry> l = list();
        mc.player.sendMessage(Text.literal("§5[ALICE]§r §c[Radar]§r " + inRangeCount() + " người trong vùng · đã ghi " + l.size() + "."), false);
        int n = 0;
        for (Entry e : l) {
            if (n++ >= 20) break;
            mc.player.sendMessage(Text.literal(" " + (e.inRange ? "§a●" : "§7○") + "§r " + e.name + (e.invisibleEver ? " §c[ẨN]§r" : "")
                    + " §7" + (e.inRange ? (int) e.dist + "m" : "rời " + ago(e.lastSeen) + " trước") + "§r"), false);
        }
    }
}
