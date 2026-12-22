package vn.autobuilder;

import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayers;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Vẽ khung phạm vi quét (và block đang xây) trong thế giới. */
public final class FrameRenderer {

    public static void register() {
        WorldRenderEvents.AFTER_ENTITIES.register(FrameRenderer::render);
    }

    private static void render(WorldRenderContext ctx) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        boolean menu = mc.currentScreen instanceof MenuScreen;
        boolean frame = Config.showFrame || menu;
        int[] dbox = Config.digRenderBox ? (Digger.activeBox() != null ? Digger.activeBox() : Digger.regionFromConfig(mc)) : null;
        boolean esp = Config.radarOn && Config.radarEsp && Radar.inRangeCount() > 0;
        if (!frame && !Config.showWrong && dbox == null && !esp) return;

        Vec3d cam = mc.gameRenderer.getCamera().getCameraPos();
        VertexConsumer vc = ctx.consumers().getBuffer(RenderLayers.lines());
        MatrixStack.Entry e = ctx.matrices().peek();

        if (Config.showWrong) {                       // block sai so với Litematica: viền ĐỎ
            var sw = fi.dy.masa.litematica.world.SchematicWorldHandler.getSchematicWorld();
            if (sw != null) {
                int n = 0;
                for (BlockPos q : AutoBuilderMod.BUILDER.scanner.wrong) {
                    if (n >= 1500) break;
                    double dx = q.getX() + 0.5 - cam.x, dy = q.getY() + 0.5 - cam.y, dz = q.getZ() + 0.5 - cam.z;
                    if (dx * dx + dy * dy + dz * dz > 96 * 96) continue;
                    if (StateDiff.diff(mc.world.getBlockState(q), sw.getBlockState(q)) != StateDiff.Act.BLOCKED) continue;
                    box(vc, e, cam, q.getX() - 0.01, q.getY() - 0.01, q.getZ() - 0.01, q.getX() + 1.01, q.getY() + 1.01, q.getZ() + 1.01, 0xFFFF2D2D, 3f);
                    n++;
                }
            }
        }
        if (dbox != null) digBox(vc, e, cam, dbox);
        if (esp) {
            for (var pl : Radar.nearby(mc)) {
                var bb = pl.getBoundingBox();
                box(vc, e, cam, bb.minX, bb.minY, bb.minZ, bb.maxX, bb.maxY, bb.maxZ, pl.isInvisible() ? 0xFFFF2D2D : 0xFFFFC857, pl.isInvisible() ? 3f : 2f);
            }
        }
        if (!frame) return;

        int[] b = Region.bounds(mc);
        int color;
        if (AutoBuilderMod.BUILDER.scanner.st == Scanner.St.RUNNING) color = 0xFFFFD60A;   // vàng: đang quét
        else if (Config.lockAnchor) color = 0xFFFF9F0A;                                  // cam: đã khóa tâm
        else color = 0xFF00E5FF;                                                         // xanh: theo người chơi
        box(vc, e, cam, b[0], b[1], b[2], b[3] + 1, b[4] + 1, b[5] + 1, color, 2.5f);

        BlockPos f = AutoBuilderMod.BUILDER.focus;
        if (f != null && AutoBuilderMod.BUILDER.isEnabled()) {
            box(vc, e, cam, f.getX(), f.getY(), f.getZ(), f.getX() + 1, f.getY() + 1, f.getZ() + 1, 0xFF30D158, 3f);
        }
    }

    /** Hộp vùng đào: viền = cạnh hộp; mặt = lưới trên mặt tầng đang đào + 4 mặt bên (thưa). Ô cuốc hiện tại tô xanh. */
    private static void digBox(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam, int[] b) {
        int mode = Config.digShapeMode;
        int lc = Config.digLineColor, sc = Config.digSideColor | 0xFF000000;
        int sideA = (Config.digSideColor >>> 24) == 0 ? 0x66000000 : (Config.digSideColor & 0xFF000000);
        sc = (sideA & 0xFF000000) | (Config.digSideColor & 0xFFFFFF);
        if (mode != 0) box(vc, e, cam, b[0], b[1], b[2], b[3] + 1, b[4] + 1, b[5] + 1, lc, 2.5f);
        if (mode != 1) {
            int ly = Digger.on ? Digger.hudLayer() : b[4];
            double y = ly + 1.0;
            int step = Math.max(1, Math.max(b[3] - b[0], b[5] - b[2]) / 60);
            for (int x = b[0]; x <= b[3] + 1; x += step) line(vc, e, cam, x, y, b[2], x, y, b[5] + 1, sc, 1f);
            for (int z = b[2]; z <= b[5] + 1; z += step) line(vc, e, cam, b[0], y, z, b[3] + 1, y, z, sc, 1f);
        }
        BlockPos cp = Digger.currentPatch();
        if (cp != null) {
            int r = Digger.threeByThree() ? 1 : 0;
            box(vc, e, cam, cp.getX() - r, cp.getY(), cp.getZ() - r, cp.getX() + r + 1, cp.getY() + 1, cp.getZ() + r + 1, 0xFF30D158, 3f);
        }
    }

    private static void box(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam,
                            double x0, double y0, double z0, double x1, double y1, double z1, int c, float w) {
        // 4 cạnh dưới, 4 cạnh trên, 4 cạnh đứng
        line(vc, e, cam, x0, y0, z0, x1, y0, z0, c, w); line(vc, e, cam, x1, y0, z0, x1, y0, z1, c, w);
        line(vc, e, cam, x1, y0, z1, x0, y0, z1, c, w); line(vc, e, cam, x0, y0, z1, x0, y0, z0, c, w);
        line(vc, e, cam, x0, y1, z0, x1, y1, z0, c, w); line(vc, e, cam, x1, y1, z0, x1, y1, z1, c, w);
        line(vc, e, cam, x1, y1, z1, x0, y1, z1, c, w); line(vc, e, cam, x0, y1, z1, x0, y1, z0, c, w);
        line(vc, e, cam, x0, y0, z0, x0, y1, z0, c, w); line(vc, e, cam, x1, y0, z0, x1, y1, z0, c, w);
        line(vc, e, cam, x1, y0, z1, x1, y1, z1, c, w); line(vc, e, cam, x0, y0, z1, x0, y1, z1, c, w);
    }

    private static void line(VertexConsumer vc, MatrixStack.Entry e, Vec3d cam,
                             double x1, double y1, double z1, double x2, double y2, double z2, int c, float w) {
        float dx = (float) (x2 - x1), dy = (float) (y2 - y1), dz = (float) (z2 - z1);
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (len == 0) return;
        dx /= len; dy /= len; dz /= len;
        vc.vertex(e, (float) (x1 - cam.x), (float) (y1 - cam.y), (float) (z1 - cam.z)).color(c).normal(e, dx, dy, dz).lineWidth(w);
        vc.vertex(e, (float) (x2 - cam.x), (float) (y2 - cam.y), (float) (z2 - cam.z)).color(c).normal(e, dx, dy, dz).lineWidth(w);
    }

    private FrameRenderer() {}
}
