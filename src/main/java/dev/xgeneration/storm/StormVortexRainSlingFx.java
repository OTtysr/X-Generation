package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayDeque;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Liquid shed from the curved surface of a live vortex under its owner's localized rain. */
final class StormVortexRainSlingFx {
    static final double VIEW_SQR = 46 * 46;
    private static final double TAU = Math.PI * 2;
    private static final int MAX_DROPS = 84, SPLASH_TICKS = 5;
    private static final int EDGE = 0x4381A4, BODY = 0x86C5E3, GLINT = 0xE0F4FA;
    private static final ArrayDeque<Drop> DROPS = new ArrayDeque<>();
    private static long lastTick = Long.MIN_VALUE;

    private record Flight(Vec3 at, Vec3 velocity, Vec3 centrifugal, double gravity) {
        Vec3 point(double t) {
            return at.add(velocity.scale(t)).add(centrifugal.scale(.5 * t * t)).add(0, -.5 * gravity * t * t, 0);
        }
    }
    private record Drop(Flight flight, long birth, double stop, int life, Vec3 landing, Vec3 normal, double width, long seed) {}

    private StormVortexRainSlingFx() {}

    static void clear() { DROPS.clear(); lastTick = Long.MIN_VALUE; }
    static boolean empty() { return DROPS.isEmpty(); }
    static boolean tick(long now) {
        if (now == lastTick) return false;
        if (now < lastTick) DROPS.clear();
        lastTick = now;
        DROPS.removeIf(d -> now - d.birth >= d.stop + (d.landing == null ? 0 : SPLASH_TICKS));
        return true;
    }

    /**
     * Runs only while the server-authored vortex and owned rain are both live on this client.
     * Returns true when a ray-trace budget was spent, even if terrain sheltered the wall.
     */
    static boolean tickZone(ClientLevel level, Entity viewer, int owner, long id, Vec3 anchor, double spin,
                            long birth, long end, int charge, boolean upgraded, long now, ParticleStatus detail) {
        long age = now - birth;
        int beat = detail == ParticleStatus.MINIMAL ? 5 : detail == ParticleStatus.DECREASED ? 4 : 3;
        if (age < 4 || end - now < 6 || Math.floorMod(now + 31L * owner + id, beat) != 0) return false;
        Vec3 rain = StormConductiveRainFx.Client.slingSource(level, owner, anchor, now);
        if (rain == null) return false;

        long seed = id * 595217L + owner * 18169L + now * 928543L;
        double rise = .10 + .90 * smooth(age / 13.0);
        double height = (.71 + 7.84 * rise) * (.74 + .26 * smooth((end - now) / 16.0));
        double sx = StormReverseVortexSize.radius(charge, upgraded) / StormReverseVortexSize.MODEL_RADIUS;
        double sy = StormReverseVortexSize.height(charge, upgraded) / StormReverseVortexSize.MODEL_HEIGHT;
        double bottom = Math.max(.13, (rain.y + .18 - anchor.y) / (height * sy));
        double top = Math.min(.68, (rain.y + StormConductiveRain.HEIGHT - .25 - anchor.y) / (height * sy));
        if (top - bottom < .04) return true;
        double spinAge = age * StormReverseVortexSize.spin(charge);
        double rainward = Math.atan2(rain.z - anchor.z, rain.x - anchor.x);
        int rays = detail == ParticleStatus.MINIMAL ? 2 : 3;
        for (int attempt = 0; attempt < rays; attempt++) {
            double heightNoise = noise(seed, 10 + attempt);
            double biased = heightNoise * (.60 + .40 * heightNoise);
            double u = Mth.lerp(biased, bottom, top);
            double theta = attempt == 0 ? spin + spinAge * .209 + TAU * noise(seed, 2)
                    : rainward + (noise(seed, 3 + attempt) - .5) * 3.2;
            Vec3 root = wetWall(anchor, age, spin, spinAge, theta, u, rise, height, sx, sy);
            if (!exposed(level, viewer, rain, root)) continue;

            int count = detail == ParticleStatus.MINIMAL ? 2 : detail == ParticleStatus.DECREASED ? 3 : 5;
            for (int i = 0; i < count; i++) {
                long grain = seed + 207509L * i;
                double yaw = theta + (noise(grain, 4) - .5) * .46;
                Vec3 radial = new Vec3(Math.cos(yaw), 0, Math.sin(yaw));
                Vec3 tangent = new Vec3(-radial.z, 0, radial.x);
                double lateral = .12 + .50 * noise(grain, 6);
                Vec3 at = root.add(tangent.scale((noise(grain, 1) - .5) * lateral))
                        .add(0, (noise(grain, 2) - .5) * .21, 0);
                double drag = (.9 + .12 * sx) * (1 + .31 * u);
                Vec3 speed = tangent.scale((.25 + .22 * noise(grain, 3)) * drag)
                        .add(radial.scale((.14 + .20 * noise(grain, 7)) * drag))
                        .add(0, .02 + .18 * noise(grain, 8), 0);
                Flight flight = new Flight(at, speed, radial.scale(.011 + .015 * noise(grain, 9)),
                        .054 + .020 * noise(grain, 11));
                int life = 11 + (int) (8 * noise(grain, 12));
                double width = (i < 2 ? .055 : .035) + .043 * noise(grain, 13);
                Drop drop = trace(level, viewer, flight, now, life, width, grain);
                if (drop == null) continue;
                while (DROPS.size() >= MAX_DROPS) DROPS.removeFirst();
                DROPS.addLast(drop);
            }
            break;
        }
        return true;
    }

    private static Vec3 wetWall(Vec3 anchor, double age, double spin, double spinAge, double theta, double u,
                                double rise, double height, double sx, double sy) {
        // Same warped outer envelope, bend and actual scaling as the wind renderer.
        double p = theta - spin - spinAge * .209;
        double swell = .57 * Math.sin(3 * p - u * 6.25 + .77 * Math.sin(5 * p + u * 14.1))
                + .27 * Math.sin(5 * p + u * 16.1 + age * .044)
                + .14 * Math.sin(8 * p - u * 20.2 + Math.sin(6 * p + u * 5.0));
        double radius = (StormReverseVortexSize.modelWall(u) + .77 * swell + .41) * (.50 + .50 * rise);
        double y = .078 + height * u + (.028 + .29 * u * u) * Math.sin(3 * p - u * 8.4 + 1);
        return anchor.add(sx * (StormReverseVortexSize.modelSpineX(spin, age, u) + Math.cos(theta) * radius),
                y * sy, sx * (StormReverseVortexSize.modelSpineZ(spin, age, u) + Math.sin(theta) * radius));
    }

    private static boolean exposed(ClientLevel level, Entity viewer, Vec3 rain, Vec3 root) {
        double dx = root.x - rain.x, dz = root.z - rain.z;
        double top = rain.y + StormConductiveRain.HEIGHT;
        if (root.y < rain.y || root.y >= top || dx * dx + dz * dz > StormConductiveRain.RADIUS * StormConductiveRain.RADIUS
                || !loaded(level, root)) return false;
        Vec3 canopy = new Vec3(root.x, top, root.z);
        return level.clip(new ClipContext(canopy, root, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, viewer))
                .getType() == HitResult.Type.MISS;
    }

    private static Drop trace(ClientLevel level, Entity viewer, Flight flight, long now, int life, double width, long seed) {
        Vec3 a = flight.at;
        if (!loaded(level, a)) return null;
        for (int i = 0; i < life; i += 2) {
            int next = Math.min(i + 2, life);
            Vec3 b = flight.point(next);
            if (!loaded(level, b)) {
                return i == 0 ? null : new Drop(flight, now, i, life, null, null, width, seed);
            }
            var hit = level.clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, viewer));
            if (hit.getType() == HitResult.Type.BLOCK) {
                if (hit.isInside()) return null;
                double ratio = Mth.clamp(a.distanceTo(hit.getLocation()) / Math.max(.001, a.distanceTo(b)), 0, 1);
                double at = i + (next - i) * ratio;
                if (at < .45) return null;
                Vec3 normal = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
                return new Drop(flight, now, at, life, hit.getLocation().add(normal.scale(.035)), normal, width, seed);
            }
            a = b;
        }
        return new Drop(flight, now, life, life, null, null, width, seed);
    }

    private static boolean loaded(ClientLevel level, Vec3 point) {
        return point.y >= level.getMinBuildHeight() && point.y < level.getMaxBuildHeight()
                && level.hasChunkAt(BlockPos.containing(point));
    }

    static void draw(VertexConsumer out, Vec3 camera, double now) {
        for (Drop d : DROPS) {
            double age = now - d.birth;
            if (age < 0 || age >= d.stop + SPLASH_TICKS || d.flight.at.distanceToSqr(camera) > VIEW_SQR) continue;
            if (age >= d.stop) {
                if (d.landing != null) splash(out, camera, d, (age - d.stop) / SPLASH_TICKS);
                continue;
            }
            Vec3 t = d.flight.point(Math.max(0, age - 1.22 - d.width * 6)).subtract(camera);
            Vec3 h = d.flight.point(age).subtract(camera);
            double alpha = .91 * smooth((age + .20) / 1.4) * smooth((d.life - age) / 5.4)
                    * smooth((h.length() - .38) / .76) * smooth((46 - h.length()) / 12);
            tear(out, t, h, d.width, alpha);
        }
    }

    private static void splash(VertexConsumer out, Vec3 camera, Drop d, double t) {
        Vec3 at = d.landing.subtract(camera);
        double alpha = .62 * Math.sin(t * Math.PI) * smooth((at.length() - .45) / .83);
        if (alpha < .016) return;
        Vec3 side = d.normal.cross(new Vec3(0, 1, 0));
        if (side.lengthSqr() < .01) side = new Vec3(1, 0, 0);
        Vec3 cross = d.normal.cross(side);
        double base = TAU * noise(d.seed, 15);
        for (int i = 0; i < 3; i++) {
            double turn = base + i * TAU / 3;
            Vec3 spread = side.scale(Math.cos(turn)).add(cross.scale(Math.sin(turn)));
            Vec3 b = at.add(spread.scale((.22 + .16 * noise(d.seed, i + 16)) * t))
                    .add(d.normal.scale(.032 + .17 * Math.sin(Math.PI * t)));
            Vec3 a = at.add(spread.scale(.12 * t)).add(d.normal.scale(.023));
            tear(out, a, b, d.width * .44, alpha);
        }
    }

    /** A tapered glossy water filament with a rounded shoulder, not a dust puff or ice sprite. */
    private static void tear(VertexConsumer out, Vec3 tail, Vec3 tip, double width, double alpha) {
        if (alpha < .018 || tip.distanceToSqr(tail) < .0006) return;
        Vec3 across = tip.subtract(tail).cross(tail.add(tip)).normalize();
        if (across.lengthSqr() < .01) return;
        Vec3 center = tail.lerp(tip, .74);
        Vec3 side = across.scale(width);
        Vec3 left = center.subtract(side), right = center.add(side);
        vertex(out, tail, EDGE, 0); vertex(out, left, EDGE, alpha * .66);
        vertex(out, tip, BODY, alpha * .55); vertex(out, right, EDGE, alpha * .66);
        vertex(out, tail.lerp(center, .51), BODY, alpha * .26);
        vertex(out, center.subtract(side.scale(.57)), BODY, alpha * .77);
        vertex(out, tip.lerp(center, .09), GLINT, alpha);
        vertex(out, center.add(side.scale(.41)), BODY, alpha * .88);
        Vec3 reflection = tail.lerp(tip, .85).subtract(side.scale(.17));
        vertex(out, tail.lerp(reflection, .72), GLINT, 0);
        vertex(out, reflection.subtract(side.scale(.18)), GLINT, alpha * .77);
        vertex(out, tip.lerp(reflection, .17), GLINT, alpha * .90);
        vertex(out, reflection.add(side.scale(.13)), GLINT, alpha * .78);
    }

    private static void vertex(VertexConsumer out, Vec3 v, int rgb, double alpha) {
        out.vertex(v.x, v.y, v.z).color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255,
                (int) (255 * Mth.clamp(alpha, 0, 1))).endVertex();
    }

    private static double smooth(double x) { double t = Mth.clamp(x, 0, 1); return t * t * (3 - 2 * t); }
    private static double noise(long seed, int i) {
        long s = seed + i * 0x9E3779B97F4A7C15L;
        s = (s ^ (s >>> 30)) * 0xBF58476D1CE4E5B9L;
        s = (s ^ (s >>> 27)) * 0x94D049BB133111EBL;
        return ((s ^ (s >>> 31)) >>> 11) * 0x1.0p-53;
    }
}
