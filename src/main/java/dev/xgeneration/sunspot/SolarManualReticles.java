package dev.xgeneration.sunspot;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** Solar spray HUD, independent of aim angles, range and world rendering. */
final class SolarManualReticles {
    private static final long LEFT_PERIOD = 14_000_000_000L;
    private static final long RED_PERIOD = 9_000_000_000L;
    private static final long GOLD_PERIOD = 17_000_000_000L;
    private static final int SEGMENTS = 96;

    // Original irregular dark breaks make it easy to follow a given section of the ring.
    private static final float[] LEFT_ARCS = {5, 50, 67, 135, 151, 216, 234, 306, 320, 350};
    private static final float[] RED_ARCS = {8, 72, 90, 139, 157, 224, 243, 311, 328, 355};
    private static final float[] GOLD_ARCS = {1, 43, 61, 117, 131, 186, 204, 270, 285, 343};

    private SolarManualReticles() {}

    private static float sizeProgress(float radius) {
        return Mth.clamp((radius - 9f) / 25f, 0, 1);
    }

    // The caller keeps its original targeting radius; this changes only the HUD's outline.
    private static float visualRadius(float radius, float size) {
        return radius - 4f * size * size;
    }

    private static float redRadius(float radius) {
        return radius + Mth.clamp(radius * 0.045f, 0.75f, 1.25f);
    }

    private static float goldRadius(float radius, float size) {
        return redRadius(radius) + Mth.clamp(radius * 0.067f, 1.65f, 2.25f) + 0.62f * size;
    }

    static float extent(float radius, int slot) {
        float size = sizeProgress(radius);
        float visual = visualRadius(radius, size);
        return slot == 1 ? goldRadius(visual, size) + 0.72f + 0.28f * size
                : visual + 1.45f + 0.36f * size;
    }

    /** Caller supplies the GUI transform, position-color shader and standard alpha blend. */
    static void draw(Matrix4f matrix, float cx, float cy, float radius, float opacity, int slot, long frameNs) {
        if (!(opacity > 0.0025f) || !(radius > 0) || !Float.isFinite(cx) || !Float.isFinite(cy)) return;
        opacity = Math.min(1, opacity);
        float edge = extent(radius, slot);
        var win = Minecraft.getInstance().getWindow();
        if (cx + edge < 0 || cx - edge > win.getGuiScaledWidth()
                || cy + edge < 0 || cy - edge > win.getGuiScaledHeight()) return;

        float size = sizeProgress(radius);
        float emphasis = (float) Math.sqrt(size);
        float visual = visualRadius(radius, size);
        var mesh = Tesselator.getInstance().getBuilder();
        mesh.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        if (slot == 1) {
            // Both strokes grow inwards. Moving red behind the inner edge of gold
            // keeps the two colored strokes separate and the outer diameter fixed.
            float redBold = .62f * size + .47f * emphasis;
            float goldBold = .54f * size + .41f * emphasis;
            float redOutline = .33f * emphasis, goldOutline = .32f * emphasis;
            float red = redRadius(visual) - redBold - redOutline - 2 * (goldBold + goldOutline);
            float gold = goldRadius(visual, size) - goldBold - goldOutline;
            band(mesh, matrix, cx, cy, red, .91f + .34f * size + redBold + redOutline, 0, Mth.TWO_PI,
                    0x3e1219, alpha(Math.round(185 + 48 * emphasis), opacity), true);
            band(mesh, matrix, cx, cy, gold, .72f + .28f * size + goldBold + goldOutline, 0, Mth.TWO_PI,
                    0x442c0b, alpha(Math.round(180 + 50 * emphasis), opacity), true);
            brokenBand(mesh, matrix, cx, cy, red, .56f + .24f * size + redBold,
                    phase(frameNs, RED_PERIOD), RED_ARCS, 0xff4755, alpha(244, opacity));
            brokenBand(mesh, matrix, cx, cy, gold, .48f + .21f * size + goldBold,
                    phase(frameNs, GOLD_PERIOD), GOLD_ARCS, 0xfac55c, alpha(242, opacity));
        } else {
            float leftBold = .82f * size + .64f * emphasis;
            float leftOutline = .42f * emphasis;
            float left = visual - leftBold - leftOutline;
            band(mesh, matrix, cx, cy, left, 1.45f + .36f * size + leftBold + leftOutline, 0, Mth.TWO_PI,
                    0x1c120a, alpha(Math.round(170 + 62 * emphasis), opacity), true);
            brokenBand(mesh, matrix, cx, cy, left, .66f + .33f * size + leftBold,
                    phase(frameNs, LEFT_PERIOD), LEFT_ARCS, 0xffe0a7, alpha(241, opacity));
        }
        BufferUploader.drawWithShader(mesh.end());
    }

    private static int alpha(int alpha, float opacity) {
        return Math.round(alpha * opacity);
    }

    private static float phase(long now, long period) {
        return (float) (Math.floorMod(now, period) * (Mth.TWO_PI / (double) period));
    }

    private static void brokenBand(BufferBuilder mesh, Matrix4f matrix, float cx, float cy, float radius,
                                   float width, float phase, float[] arcs, int rgb, int alpha) {
        for (int i = 0; i < arcs.length; i += 2) {
            band(mesh, matrix, cx, cy, radius, width, phase + arcs[i] * Mth.DEG_TO_RAD,
                    phase + arcs[i + 1] * Mth.DEG_TO_RAD, rgb, alpha, false);
        }
    }

    private static void band(BufferBuilder mesh, Matrix4f matrix, float cx, float cy, float radius,
                             float width, float start, float end, int rgb, int alpha, boolean closed) {
        if (alpha == 0) return;
        int segments = Math.max(1, Mth.ceil((end - start) * (SEGMENTS / Mth.TWO_PI)));
        float inner = radius - width, outer = radius + width;
        float firstX = Mth.cos(start), firstY = Mth.sin(start);
        float ax = firstX, ay = firstY;
        for (int i = 1; i <= segments; i++) {
            float b = Mth.lerp(i / (float) segments, start, end);
            boolean close = closed && i == segments;
            float bx = close ? firstX : Mth.cos(b), by = close ? firstY : Mth.sin(b);
            vertex(mesh, matrix, cx + ax * outer, cy + ay * outer, rgb, alpha);
            vertex(mesh, matrix, cx + ax * inner, cy + ay * inner, rgb, alpha);
            vertex(mesh, matrix, cx + bx * outer, cy + by * outer, rgb, alpha);
            vertex(mesh, matrix, cx + bx * outer, cy + by * outer, rgb, alpha);
            vertex(mesh, matrix, cx + ax * inner, cy + ay * inner, rgb, alpha);
            vertex(mesh, matrix, cx + bx * inner, cy + by * inner, rgb, alpha);
            ax = bx;
            ay = by;
        }
    }

    private static void vertex(BufferBuilder mesh, Matrix4f matrix, float x, float y, int rgb, int alpha) {
        mesh.vertex(matrix, x, y, 0).color(rgb >>> 16, rgb >>> 8 & 255, rgb & 255, alpha).endVertex();
    }
}
