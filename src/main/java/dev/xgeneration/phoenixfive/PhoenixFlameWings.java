package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Shoulder-rooted fire fans. Each entry is a single textured 3D strip, not a duplicated face. */
final class PhoenixFlameWings {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final int STEPS = 7;
    private record Feather(double x0, double y0, double z0, double x1, double y1, double z1,
                           double lift, double width, double bank, float phase, float opacity) {}

    // Flight feathers arc up and out first, then split into irregular, pointed trailing ends.
    private static final Feather[] FEATHERS = {
        new Feather(.02,.02,.08, 3.85, 2.65,.65, .33,.29,-.34, .0f,.94f),
        new Feather(.12,.12,.01, 4.38, 2.05,.88, .59,.32,-.19, .9f,.89f),
        new Feather(.18,.08,.15, 4.56, 1.40,1.20, .84,.34, .19,1.5f,.87f),
        new Feather(.20,.04,.29, 4.19,  .91,1.52, .89,.32, .38,2.7f,.85f),
        new Feather(.24,.02,.39, 4.28,  .18,1.67, .83,.31, .33, .5f,.85f),
        new Feather(.32,.00,.51, 3.69, -.23,1.84, .78,.34, .57,3.9f,.87f),
        new Feather(.27,-.07,.57,3.23, -.75,1.93, .64,.32, .36,5.1f,.90f),
        new Feather(.20,-.12,.49,2.66,-1.06,1.90, .46,.28, .57,1.1f,.86f),
        new Feather(.16,-.11,.33,2.04,-1.18,1.72, .33,.26, .70,1.7f,.85f),
        new Feather(.10,-.06,.22,1.47,-1.06,1.49, .25,.25, .74,2.4f,.82f),
        new Feather(.10,-.09,.18, .88, -.91,1.17, .24,.23, .88,3.0f,.81f),
        // Short coverts: separated in depth, giving the red/gold shoulder an overlapping crown.
        new Feather(.05,.04,-.04,2.70,1.86,.35, .47,.31,-.55,2.1f,.89f),
        new Feather(.11,.07,-.07,2.92,1.17,.53, .60,.32,-.43,3.4f,.89f),
        new Feather(.08,.04,-.07,2.46, .57,.66, .55,.31,-.35,4.0f,.86f),
        new Feather(.10,.03,-.05,1.94, .06,.71, .45,.29,-.59, .7f,.83f),
        new Feather(.05,-.03,-.03,1.38,-.30,.67,.33,.26, .69,2.2f,.81f)
    };

    private PhoenixFlameWings() {}

    static void draw(VertexConsumer vc, VertexConsumer glow, Matrix4f mat, Matrix3f norm, Vec3 root, Vec3 outward, Vec3 back,
                     Vec3 camera, float time, boolean wrath, boolean dark, boolean localBack, float sidePhase) {
        if (root.distanceToSqr(camera) > 64.0 * 64.0) return;
        double size = wrath ? 1.0 : .86;
        for (int k = 0; k < FEATHERS.length; k++) {
            Feather f = FEATHERS[k];
            double a = time * .19 + f.phase() + sidePhase;
            Vec3 prevHi = null, prevLo = null;
            Vec3 prevHotHi = null, prevHotLo = null;
            int row = (dark ? 2 : 0) + (k % 2);
            float v0 = (row * 32 + .5f) / 128f, v1 = (row * 32 + 31.5f) / 128f;
            float alpha = f.opacity() * (localBack ? .79f : .94f);
            float tint = k >= 11 ? 1f : .94f + .04f * Mth.sin((float) a);
            for (int i = 0; i <= STEPS; i++) {
                double u = i / (double) STEPS;
                double span = ease(u, .72);
                double lift = Math.sin(Math.PI * u);
                double flex = Math.sin(a - 3.15 * u) * (.035 * u + .105 * u * u);
                double x = mix(span, f.x0(), f.x1());
                double y = mix(u, f.y0(), f.y1()) + f.lift() * lift + flex;
                double z = mix(u * u, f.z0(), f.z1()) + .28 * lift + 1.15 * flex;
                Vec3 center = root.add(outward.scale(x * size)).add(0, y * size, 0).add(back.scale(z * size));
                // Perpendicular to the local curve in silhouette, banked independently into depth.
                double dx = (f.x1() - f.x0()) * (1.28 - .56 * u);
                double dy = f.y1() - f.y0() + f.lift() * Math.PI * Math.cos(Math.PI * u);
                double shape = (.30 + .99 * Math.pow(lift, .7)) * (1.0 - .90 * Math.pow(u, 2.0));
                double bank = f.bank() + .22 * Math.sin(a - u * 3) + .12 * u;
                Vec3 width = UP.scale(dx).add(outward.scale(-dy)).normalize().scale(Math.cos(bank))
                    .add(back.scale(Math.sin(bank))).scale(f.width() * shape * size);
                Vec3 hi = center.add(width), lo = center.subtract(width);
                // A feather-shaped hot filament, geometrically narrower than the warm orange shell.
                Vec3 hotCenter = center.add(camera.subtract(center).normalize().scale(.012));
                Vec3 hotWidth = width.scale((k < 5 ? .40 : .33) * (1 - .39 * u));
                Vec3 hotHi = hotCenter.add(hotWidth), hotLo = hotCenter.subtract(hotWidth);
                if (prevHi != null) {
                    // A collapsed third-person camera can land in a plume against a wall.
                    Vec3 middle = prevHi.add(prevLo).add(hi).add(lo).scale(.25);
                    float fade = Mth.clamp(((float) middle.distanceToSqr(camera) - .36f) / .85f, 0f, 1f);
                    float u0 = (i - 1) / (float) STEPS;
                    PhoenixFiveVfx.quadTex(vc, mat, norm, prevHi, hi, lo, prevLo, u0, v0, (float) u, v1,
                        tint, tint, tint, alpha * fade);
                    if (fade > 0f) {
                        float flamePulse = .83f + .12f * Mth.sin((float)a - (float)u * 4.2f);
                        // Sample the same feather's gold core rather than any bright white mask.
                        float vm = (v0 + v1) * .5f;
                        float hw = (v1 - v0) * .19f;
                        PhoenixFiveVfx.quadTex(glow, mat, norm, prevHotHi, hotHi, hotLo, prevHotLo,
                            u0, vm - hw, (float)u, vm + hw, 1f, .99f, .88f,
                            alpha * fade * flamePulse);
                    }
                }
                prevHi = hi;
                prevLo = lo;
                prevHotHi = hotHi;
                prevHotLo = hotLo;
            }
        }
    }

    private static double mix(double t, double a, double b) {
        return a + (b - a) * t;
    }

    private static double ease(double t, double amount) {
        return t + amount * .39 * t * (1.0 - t);
    }
}
