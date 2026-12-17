package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Occupies the intersection in world space: fluted flame leaves, hot inner ridges and ascending embers. */
public final class PhoenixCrossCorona {
    private static final int CRIMSON = 0xe53c16, COPPER = 0xee6125, GOLD = 0xffbb46, IVORY = 0xffefb0;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final double TURN = Math.PI * 2.0;
    private static final float LIFE = 25f;
    // Constant opaque white sample inside the existing 128x128 energy_beam.png.
    private static final float U = 64.5f / 128f, V = 48.5f / 128f;

    private PhoenixCrossCorona() {}

    /** mat already includes the camera-relative translation; at and eye are world positions. */
    public static void draw(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 at, Vec3 eye,
                            float age, boolean isIntersection) {
        render(new Draw(vc, mat, norm, eye, false), at, age, isIntersection);
    }

    /** Use when the caller's draw matrix has not had the camera subtracted. */
    public static void drawCameraLocal(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 at, Vec3 eye,
                                       float age, boolean isIntersection) {
        render(new Draw(vc, mat, norm, eye, true), at, age, isIntersection);
    }

    private static void render(Draw draw, Vec3 at, float age, boolean major) {
        if (at == null || !Float.isFinite(age) || age < 0 || age >= (major ? LIFE : 16f)
            || draw.eye.distanceToSqr(at) > 112 * 112) return;
        final float open = smooth(age / (major ? 7f : 4.5f));
        final float ignite = smooth((age + .30f) / 1.35f);
        final float decay = 1f - smooth((age - (major ? 7f : 4f)) / (major ? 18f : 12f));
        if (decay <= .002f) return;
        final double size = major ? 1 : .46;
        final double heading = TURN * fraction(Math.sin(at.x * .37 + at.z * .77) * 108.13);
        final Vec3 origin = at.add(0, .13 + open * .17, 0);

        if (major) {
            // Rotate the secondary tier 45° so the ivory roots stay readable from the side.
            for (int i = 0; i < 4; i++) {
                leaf(draw, origin, heading + i * TURN / 4, age, size, 1f, ignite * decay, false, (i & 1) == 0);
                leaf(draw, origin.add(0, .13, 0), heading + (i + .5) * TURN / 4,
                    Math.max(0, age - .75f), size, .67f, ignite * decay * .72f, true, (i & 1) != 0);
            }
            float heart = ignite * (float) Math.exp(-age * .19f) * decay;
            crystal(draw, origin.add(0, .45 + open * .54, 0), heading + age * .13,
                .24 + .22 * open, .72 + open * .60, heart);
            flareCrest(draw, at, heading, age, open, ignite * decay);
        } else {
            for (int i = 0; i < 3; i++) {
                leaf(draw, origin, heading + i * TURN / 3, age, size, .84f, ignite * decay * .64f, false, (i & 1) == 0);
            }
        }
        flecks(draw, origin, heading, age, size, decay * ignite * (major ? 1f : .55f), major ? 15 : 5);
    }

    private static void leaf(Draw draw, Vec3 origin, double heading, float age, double size, float length,
                             float opacity, boolean inset, boolean clockwise) {
        float grow = smooth(age / (inset ? 6.8f : 6f));
        float bend = (float) Math.sin(age * .25 + heading) * .09f * grow;
        double stretch = (.23 + grow * (inset ? 1.15 : 1.70)) * length * size;
        double rise = (.52 + grow * (inset ? 2.85 : 2.40)) * length * size;
        double turn = clockwise ? .82 : -.82;
        int steps = inset ? 6 : 8;
        Section last = section(origin, heading, stretch, rise, turn, size, bend, 0);
        for (int j = 1; j <= steps; j++) {
            float t = (float) j / steps;
            Section next = section(origin, heading, stretch, rise, turn, size, bend, t);
            float volume = (1f - .46f * t) * opacity;
            // Fold a diamond section around the swept centerline for real thickness at side angles.
            draw.face(last.rimL, next.rimL, next.front, last.front, inset ? COPPER : GOLD, volume * .68f);
            draw.face(last.front, next.front, next.rimR, last.rimR, COPPER, volume * .60f);
            draw.face(last.rimR, next.rimR, next.rear, last.rear, CRIMSON, volume * .41f);
            draw.face(last.rear, next.rear, next.rimL, last.rimL, GOLD, volume * .48f);
            // Narrow hot spine on raised facet; <20% of the outer sheet width.
            if (j <= steps - 1) {
                Vec3 a = last.front.lerp(last.rimL, .19).add(last.faceNormal.scale(.012 * size));
                Vec3 b = next.front.lerp(next.rimL, .19).add(next.faceNormal.scale(.012 * size));
                Vec3 c = next.front.lerp(next.rimR, .09).add(next.faceNormal.scale(.012 * size));
                Vec3 d = last.front.lerp(last.rimR, .09).add(last.faceNormal.scale(.012 * size));
                draw.face(a, b, c, d, inset ? GOLD : IVORY,
                    opacity * (.72f - .37f * t) * (1f - .45f * smooth((age - 10f) / 10f)));
            }
            last = next;
        }
    }

    private record Section(Vec3 rimL, Vec3 front, Vec3 rimR, Vec3 rear, Vec3 faceNormal) {}

    private static Section section(Vec3 origin, double heading, double stretch, double rise, double turn,
                                   double size, float bend, double t) {
        double twist = heading + turn * t * t + bend * Math.sin(t * Math.PI);
        Vec3 radial = heading(twist);
        Vec3 side = UP.cross(radial);
        double swept = stretch * (.11 + .98 * Math.pow(t, 1.32));
        double h = rise * (.17 * t + .83 * Math.pow(t, 1.16));
        Vec3 center = origin.add(radial.scale(swept)).add(0, h, 0);
        double shape = Math.sin(Math.PI * (.12 + .88 * t));
        double width = (.205 + .068 * bend) * shape * (1.20 - .46 * t) * size + .005 * size;
        double depth = width * (.48 + .15 * (1 - t));
        return new Section(center.subtract(side.scale(width)), center.add(radial.scale(depth)),
            center.add(side.scale(width)), center.subtract(radial.scale(depth)), radial);
    }

    private static void crystal(Draw draw, Vec3 middle, double heading, double r, double h, float flash) {
        if (flash < .025f) return;
        Vec3 top = middle.add(0, h, 0), bottom = middle.add(0, -.44 * h, 0);
        for (int i = 0; i < 5; i++) {
            Vec3 a = middle.add(heading(heading + TURN * i / 5).scale(r));
            Vec3 b = middle.add(heading(heading + TURN * (i + 1) / 5).scale(r));
            draw.face(a, b, top, top, i % 2 == 0 ? IVORY : GOLD, .78f * flash);
            draw.face(b, a, bottom, bottom, i % 2 == 0 ? GOLD : COPPER, .62f * flash);
        }
    }

    private static void flareCrest(Draw draw, Vec3 ground, double theta, float age, float open, float opacity) {
        // Interrupted low coronet around the base: curved 3D bevel strips, no full-screen light sheet.
        double radius = .30 + (1 - Math.exp(-age * .25)) * 2.45;
        double height = .09 + .17 * open;
        float alpha = opacity * (1f - .7f * smooth(age / 17f));
        for (int i = 0; i < 8; i++) {
            double a0 = theta + TURN * i / 8 + age * .022;
            for (int j = 0; j < 4; j++) {
                double a = a0 + j * .133, b = a + .133;
                double wa = (.055 + .12 * Math.sin(j * Math.PI / 4)) * (1 - .40 * open);
                double wb = (.055 + .12 * Math.sin((j + 1) * Math.PI / 4)) * (1 - .40 * open);
                Vec3 vx = heading(a), vz = heading(b);
                Vec3 u = ground.add(vx.scale(radius)).add(0, height, 0);
                Vec3 v = ground.add(vz.scale(radius)).add(0, height, 0);
                Vec3 p = u.add(vx.scale(wa)).add(0, -.045, 0);
                Vec3 q = v.add(vz.scale(wb)).add(0, -.045, 0);
                Vec3 r = v.subtract(vz.scale(wb)).add(0, .025, 0);
                Vec3 s = u.subtract(vx.scale(wa)).add(0, .025, 0);
                draw.face(p, q, v, u, CRIMSON, .55f * alpha);
                draw.face(u, v, r, s, GOLD, .76f * alpha);
            }
        }
    }

    private static void flecks(Draw draw, Vec3 origin, double heading, float age, double size, float opacity, int count) {
        for (int i = 0; i < count; i++) {
            double t = Math.max(0f, age - (i % 5) * .48f);
            if (t <= .1) continue;
            Vec3 axis = heading(heading + i * 2.399963);
            double radial = (.23 + (.070 + (i % 7) * .008) * t) * size;
            double y = (.26 + (.11 + (i % 4) * .026) * t - .0020 * t * t) * size;
            Vec3 mid = origin.add(axis.scale(radial)).add(0, y, 0);
            Vec3 side = UP.cross(axis).scale((.023 + (i % 3) * .011) * size);
            double tall = (.075 + .014 * t) * size;
            Vec3 top = mid.add(axis.scale(.08 * size)).add(0, tall, 0),
                tail = mid.subtract(axis.scale(.035 * size)).add(0, -tall * .6, 0);
            float gain = opacity * (i % 3 == 0 ? .86f : .63f);
            draw.face(mid.subtract(side), tail, mid.add(side), top, i % 5 == 0 ? IVORY : GOLD, gain);
            draw.face(mid.subtract(side), mid.add(axis.scale(.038 * size)), mid.add(side), top, COPPER, gain * .65f);
        }
    }

    private static Vec3 heading(double d) { return new Vec3(Math.cos(d), 0, Math.sin(d)); }
    private static double fraction(double d) { return d - Math.floor(d); }
    private static float smooth(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private record Draw(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 eye, boolean cameraLocal) {
        void face(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int rgb, float alpha) {
            Vec3 n = b.subtract(a).cross(c.subtract(a)).normalize();
            if (n.lengthSqr() < 1e-8 || alpha < .004f) return;
            vertex(a, n, rgb, alpha); vertex(b, n, rgb, alpha);
            vertex(c, n, rgb, alpha); vertex(d, n, rgb, alpha);
        }
        void vertex(Vec3 p, Vec3 n, int rgb, float alpha) {
            Vec3 local = p.subtract(eye);
            float near = smooth(((float) local.lengthSqr() - .70f) / 4.6f);
            int a = Math.round(Math.min(.78f, alpha) * near * 255f);
            Vec3 v = cameraLocal ? local : p;
            vc.vertex(mat, (float) v.x, (float) v.y, (float) v.z).color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, a)
                .uv(U, V).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(norm, (float) n.x, (float) n.y, (float) n.z).endVertex();
        }
    }
}
