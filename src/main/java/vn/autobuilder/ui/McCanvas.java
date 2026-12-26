package vn.autobuilder.ui;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Style;
import net.minecraft.text.StyleSpriteSource;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import org.joml.Matrix3x2fStack;

/**
 * Vẽ Canvas bằng DrawContext của Minecraft. Vẽ theo pixel thật (bỏ GUI scale) để bo tròn mịn và chữ nét trên điện thoại.
 */
public final class McCanvas implements Canvas {
    /** Các mức oversample của font (khớp file assets/autobuilder/font/*_N.json). */
    private static final float[] SCALES = {1f, 1.25f, 1.5f, 1.75f, 2f, 2.25f, 2.5f, 2.75f, 3f, 3.5f, 4f, 4.5f, 5f};
    private static final Style[] MEDIUM = styles("medium"), BOLD = styles("bold");

    private static Style[] styles(String weight) {
        Style[] out = new Style[SCALES.length];
        for (int i = 0; i < out.length; i++)
            out[i] = Style.EMPTY.withFont(new StyleSpriteSource.Font(Identifier.of("autobuilder", weight + "_" + i)));
        return out;
    }

    private final DrawContext g;
    private final TextRenderer font = MinecraftClient.getInstance().textRenderer;
    private final float guiScale;

    private McCanvas(DrawContext g, float guiScale) { this.g = g; this.guiScale = guiScale; }

    /** Bắt đầu vẽ theo pixel thật; phải gọi {@link #end()} khi xong. */
    public static McCanvas begin(DrawContext g, float guiScale) {
        Matrix3x2fStack m = g.getMatrices();
        m.pushMatrix();
        m.scale(1f / guiScale, 1f / guiScale);
        return new McCanvas(g, guiScale);
    }

    public void end() { g.getMatrices().popMatrix(); }

    @Override
    public void rect(float x, float y, float w, float h, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int x0 = Math.round(x), y0 = Math.round(y);
        g.fill(x0, y0, Math.max(x0 + 1, Math.round(x + w)), Math.max(y0 + 1, Math.round(y + h)), color);
    }

    private void sprite(String name, int x, int y, float u, float v, int w, int h, int rw, int rh, int size, int color) {
        g.drawTexture(RenderPipelines.GUI_TEXTURED, Identifier.of("autobuilder", "textures/gui/" + name + ".png"),
                x, y, u, v, w, h, rw, rh, size, size, color);
    }

    private static int circleSize(float diameter) { return diameter <= 10 ? 8 : diameter <= 20 ? 16 : diameter <= 44 ? 32 : diameter <= 90 ? 64 : 128; }

    @Override
    public void round(float x, float y, float w, float h, float r, int color) {
        if (w <= 0 || h <= 0 || (color >>> 24) == 0) return;
        int x0 = Math.round(x), y0 = Math.round(y);
        int x1 = Math.max(x0 + 1, Math.round(x + w)), y1 = Math.max(y0 + 1, Math.round(y + h));
        int c = Math.min(Math.round(r), Math.min((x1 - x0) / 2, (y1 - y0) / 2));
        if (c < 2) { g.fill(x0, y0, x1, y1, color); return; }
        int size = circleSize(c * 2), half = size / 2;
        String tex = "circle" + size;
        sprite(tex, x0, y0, 0, 0, c, c, half, half, size, color);
        sprite(tex, x1 - c, y0, half, 0, c, c, half, half, size, color);
        sprite(tex, x0, y1 - c, 0, half, c, c, half, half, size, color);
        sprite(tex, x1 - c, y1 - c, half, half, c, c, half, half, size, color);
        g.fill(x0 + c, y0, x1 - c, y1, color);
        g.fill(x0, y0 + c, x0 + c, y1 - c, color);
        g.fill(x1 - c, y0 + c, x1, y1 - c, color);
    }

    @Override
    public void vgradient(float x, float y, float w, float h, int top, int bottom) {
        int x0 = Math.round(x), y0 = Math.round(y);
        g.fillGradient(x0, y0, Math.max(x0 + 1, Math.round(x + w)), Math.max(y0 + 1, Math.round(y + h)), top, bottom);
    }

    @Override
    public void circle(float cx, float cy, float r, int color) {
        int d = Math.max(2, Math.round(r * 2)), size = circleSize(d);
        sprite("circle" + size, Math.round(cx - d / 2f), Math.round(cy - d / 2f), 0, 0, d, d, size, size, size, color);
    }

    @Override
    public void triangle(float cx, float cy, float half, int color) {
        int d = Math.max(2, Math.round(half * 2));
        sprite("triangle", Math.round(cx - d / 2f), Math.round(cy - d / 2f), 0, 0, d, d, 32, 32, 32, color);
    }

    @Override
    public void line(float x1, float y1, float x2, float y2, float t, int color) {
        float len = (float) Math.hypot(x2 - x1, y2 - y1);
        if (len < 1) return;
        Matrix3x2fStack m = g.getMatrices();
        m.pushMatrix();
        m.translate(x1, y1);
        m.rotate((float) Math.atan2(y2 - y1, x2 - x1));
        int h = Math.max(1, Math.round(t));
        g.fill(0, -h / 2, Math.round(len), h - h / 2, color);
        m.popMatrix();
    }

    private static int scaleIndex(float size) {
        float k = size / 9f;
        int best = 0;
        for (int i = 1; i < SCALES.length; i++) if (Math.abs(SCALES[i] - k) < Math.abs(SCALES[best] - k)) best = i;
        return best;
    }

    private static Text styled(String s, int i, boolean bold) { return Text.literal(s).setStyle(bold ? BOLD[i] : MEDIUM[i]); }

    @Override
    public void text(float x, float cy, float size, int color, String s, boolean bold) {
        if (s.isEmpty() || (color >>> 24) < 8) return;
        int i = scaleIndex(size);
        float k = SCALES[i];
        Matrix3x2fStack m = g.getMatrices();
        m.pushMatrix();
        m.translate(Math.round(x), Math.round(cy - 3.9f * k));   // đường chân chữ ở y+7, chữ hoa cao ~6.3
        m.scale(k, k);
        g.drawText(font, styled(s, i, bold), 0, 0, color, false);
        m.popMatrix();
    }

    @Override
    public float textWidth(String s, float size, boolean bold) {
        int i = scaleIndex(size);
        return font.getWidth(styled(s, i, bold)) * SCALES[i];
    }

    @Override
    public void icon(float cx, float cy, float size, int color, String name) {
        int d = Math.max(4, Math.round(size)), tex = d <= 40 ? 32 : 64;
        sprite(name + "_" + tex, Math.round(cx - d / 2f), Math.round(cy - d / 2f), 0, 0, d, d, tex, tex, tex, color);
    }

    @Override
    public void clip(float x, float y, float w, float h) {
        Matrix3x2fStack m = g.getMatrices();
        m.pushMatrix();
        m.identity();
        g.enableScissor((int) Math.floor(x / guiScale), (int) Math.floor(y / guiScale),
                (int) Math.ceil((x + w) / guiScale), (int) Math.ceil((y + h) / guiScale));
        m.popMatrix();
    }

    @Override
    public void unclip() { g.disableScissor(); }

    @Override
    public void layer() { g.createNewRootLayer(); }
}
