package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/** Single ice-blue manual spray guide; no secondary ring, targeting, or world effect. */
final class IceFocusReticles {
    private static final long ROTATION_PERIOD = 14_000_000_000L;
    private static final int SEGMENTS = 96;

    // One rotating ring with the same irregular breaks as the solar single-stroke guide.
    private static final float[] ARCS = {5, 50, 67, 135, 151, 216, 234, 306, 320, 350};

    private IceFocusReticles() {}

    private static float sizeProgress(float radius) {
        return Mth.clamp((radius - 9f) / 25f, 0, 1);
    }

    static float extent(float radius) {
        return radius + 1.45f + .36f * sizeProgress(radius);
    }

    /** Caller supplies the GUI transform, position-color shader and standard alpha blend. */
    static void draw(Matrix4f matrix, float cx, float cy, float radius, float opacity, long frameNs) {
        if (!(opacity > 0.0025f) || !(radius > 0) || !Float.isFinite(cx) || !Float.isFinite(cy)) return;
        opacity = Math.min(1, opacity);
        float edge = extent(radius);
        var win = Minecraft.getInstance().getWindow();
        if (cx + edge < 0 || cx - edge > win.getGuiScaledWidth()
                || cy + edge < 0 || cy - edge > win.getGuiScaledHeight()) return;

        float size = sizeProgress(radius);
        float emphasis = (float) Math.sqrt(size);
        float bold = .82f * size + .64f * emphasis;
        float outline = .42f * emphasis;
        float center = radius - bold - outline;
        var mesh = Tesselator.getInstance().getBuilder();
        mesh.begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        // Dark backing sits immediately under the icy stroke, not at a second radius.
        // The single rim becomes bolder inward as the focus opens, never a concentric ring.
        band(mesh, matrix, cx, cy, center, 1.45f + .36f * size + bold + outline, 0, Mth.TWO_PI,
                0x16374e, alpha(Math.round(170 + 62 * emphasis), opacity), true);
        brokenBand(mesh, matrix, cx, cy, center, .66f + .33f * size + bold,
                phase(frameNs, ROTATION_PERIOD), ARCS, 0xb5ebff, alpha(241, opacity));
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
