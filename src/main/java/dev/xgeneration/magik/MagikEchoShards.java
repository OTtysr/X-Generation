package dev.xgeneration.magik;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.SplittableRandom;

/** Real, faceted world-space crystal shards. No Photon bloom or screen-space effects. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class MagikEchoShards {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final RenderType CRYSTAL = RenderType.entityTranslucentEmissive(
            new ResourceLocation("minecraft", "textures/misc/white.png"), false);
    private static final MultiBufferSource.BufferSource BUFFER = MultiBufferSource.immediate(new BufferBuilder(4096));
    private static final ArrayDeque<Burst> ACTIVE = new ArrayDeque<>();
    private static final int MAX_BURSTS = 10;
    private static final double MAX_DISTANCE_SQR = 56.0 * 56.0;
    // A triangular bipyramid: two tips and three girdle vertices, six true facets.
    private static final float[][] FORM = {
            {0.00f, 1.00f, 0.00f}, {0.08f, -0.76f, -0.07f},
            {0.43f, 0.03f, 0.00f}, {-0.22f, -0.04f, 0.35f}, {-0.21f, 0.08f, -0.36f}
    };
    private static final int[][] FACES = {{0,2,3}, {0,3,4}, {0,4,2}, {1,3,2}, {1,4,3}, {1,2,4}};

    private record Seed(float along, float phase, float speed, float size, float lift, float spin,
                        float tilt, float width, float delay) {}
    private record Burst(ClientLevel level, Vec3 center, Vec3 forward, Vec3 right, long start,
                         boolean release, boolean dark, int variant, Seed[] pieces) {
        int life() { return release ? 14 : 15; }
    }

    private MagikEchoShards() {}

    /** Called once per received echo phase. Origin is the snapshotted feet location. */
    static void add(ClientLevel level, Vec3 origin, Vec3 forward, boolean release, boolean dark, int variant) {
        Minecraft mc = Minecraft.getInstance();
        if (level == null || mc.level != level || !finite(origin)) return;
        if (mc.getCameraEntity() != null && mc.getCameraEntity().distanceToSqr(origin) > MAX_DISTANCE_SQR) return;
        ACTIVE.removeIf(x -> x.level != level || level.getGameTime() - x.start >= x.life());
        if (ACTIVE.size() >= MAX_BURSTS) ACTIVE.removeFirst();
        Vec3 axis = horizontal(forward);
        long seed = Double.doubleToLongBits(origin.x) ^ Long.rotateLeft(Double.doubleToLongBits(origin.y), 17)
                ^ Long.rotateLeft(Double.doubleToLongBits(origin.z), 39)
                ^ Long.rotateLeft(Double.doubleToLongBits(axis.x), 21) ^ Double.doubleToLongBits(axis.z)
                ^ 0x9E3779B97F4A7C15L * (1L + variant + (release ? 7 : 0) + (dark ? 13 : 0));
        SplittableRandom rng = new SplittableRandom(seed);
        int count = release ? (variant == 1 ? 12 : variant == 2 ? 20 : 17) : 11;
        Seed[] pieces = new Seed[count];
        for (int i = 0; i < count; i++) {
            float t = (i + 0.5f) / count * 2 - 1;
            pieces[i] = new Seed(t, sample(rng, 0, 6.2832f), sample(rng, 0.68f, 1.35f),
                    sample(rng, 0.065f, release ? 0.205f : 0.17f), sample(rng, -0.12f, 0.27f),
                    sample(rng, -2.5f, 2.5f), sample(rng, -0.95f, 0.95f),
                    sample(rng, 0.70f, 1.35f), release ? (t + 1.0f) * 0.85f : 0);
        }
        ACTIVE.addLast(new Burst(level, origin.add(0, 1.02, 0), axis, axis.cross(UP),
                level.getGameTime(), release, dark, variant, pieces));
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ACTIVE.isEmpty()) return;
        ClientLevel world = Minecraft.getInstance().level;
        if (world == null) {
            ACTIVE.clear();
            return;
        }
        long ticks = world.getGameTime();
        ACTIVE.removeIf(x -> x.level != world || ticks - x.start >= x.life());
        if (ACTIVE.isEmpty()) return;
        Vec3 camera = event.getCamera().getPosition();
        Matrix4f position = event.getPoseStack().last().pose();
        Matrix3f normal = event.getPoseStack().last().normal();
        VertexConsumer vc = BUFFER.getBuffer(CRYSTAL);
        try {
            for (Burst burst : ACTIVE) {
                if (burst.center.distanceToSqr(camera) > MAX_DISTANCE_SQR) continue;
                float age = (ticks - burst.start) + event.getPartialTick();
                Vec3 relative = burst.center.subtract(camera);
                for (Seed piece : burst.pieces) draw(vc, position, normal, burst, piece, relative, age);
            }
        } finally {
            BUFFER.endBatch(CRYSTAL);
        }
    }

    @SubscribeEvent
    public static void leave(ClientPlayerNetworkEvent.LoggingOut event) {
        ACTIVE.clear();
    }

    private static void draw(VertexConsumer vc, Matrix4f pos, Matrix3f norm, Burst burst, Seed seed,
                             Vec3 relative, float castAge) {
        float age = castAge - seed.delay;
        if (age < 0 || age >= burst.life()) return;
        float life = age / burst.life();
        float opening = Math.min(1.0f, age / (burst.release ? 1.5f : 2.5f));
        float fade = (float) Math.pow(1.0f - life, burst.release ? 1.45 : 1.05);
        float turn = seed.phase + age * (0.16f + 0.038f * seed.speed);
        double side, depth, y;
        if (!burst.release) {
            double radius = (0.25 + 0.16 * opening) * seed.width;
            side = Math.sin(turn) * radius + seed.along * 0.14;
            depth = Math.cos(turn) * radius + 0.08;
            y = seed.along * 0.94 + 0.15 * Math.sin(turn * 1.2) + age * 0.010;
        } else {
            double t = seed.along;
            double bend = Math.cos(t * 1.30) - Math.cos(1.30);
            double drift = (0.30 + life * 0.57) * seed.speed;
            if (burst.variant == 2) {
                side = (0.42 * bend + 0.16 * t) + Math.sin(turn) * drift * 0.20;
                depth = 0.85 + 0.59 * bend + drift * 0.61;
                y = 0.14 + 0.99 * t + seed.lift + drift * 0.25;
            } else {
                side = (burst.variant == 1 ? 0.77 : 1.38) * t + drift * t * 0.34;
                depth = 0.56 + bend * 0.72 + drift * 0.63;
                y = 0.32 * t + 0.34 * bend + seed.lift + drift * (0.17 + 0.10 * Math.sin(turn));
            }
        }
        Vec3 where = relative.add(burst.right.scale(side)).add(burst.forward.scale(depth)).add(0, y, 0);
        double near = where.length();
        float alpha = 0.91f * opening * fade * (float) Math.max(0, Math.min(1, (near - 0.34) / 0.55));
        if (alpha < 0.019f) return; // Tiny near-camera crystals fade rather than filling the view.
        float size = seed.size * (0.65f + 0.35f * opening) * (1.0f - life * 0.24f);
        Quaternionf q = new Quaternionf().rotationXYZ(seed.tilt + turn * 0.69f,
                seed.phase + age * seed.spin * 0.14f, 0.43f * (float) Math.sin(turn) + seed.tilt);
        Vector3f[] v = new Vector3f[FORM.length];
        for (int i = 0; i < FORM.length; i++) {
            float[] f = FORM[i];
            v[i] = q.transform(new Vector3f(f[0] * size * seed.width, f[1] * size * 1.42f, f[2] * size));
        }
        int core = !burst.release ? (burst.dark ? 0xF28DFF : 0xD5A0FF)
                : burst.variant == 1 ? (burst.dark ? 0xB29AFF : 0x8FEAFF)
                : (burst.dark ? 0xFFCE9A : 0xFFE58A);
        int shade = !burst.release ? 0x6A42C5 : burst.variant == 1 ? 0x307DC7 : 0xC17435;
        for (int i = 0; i < FACES.length; i++) {
            int[] face = FACES[i];
            Vector3f a = v[face[0]], b = v[face[1]], c = v[face[2]];
            Vector3f n = new Vector3f(b).sub(a).cross(new Vector3f(c).sub(a)).normalize();
            float light = 0.25f + 0.66f * Math.max(0, 0.28f * n.x + 0.64f * n.y + 0.58f * n.z)
                    + (i % 3 == 0 ? 0.10f : 0);
            int color = mix(shade, core, Math.min(1, light));
            int point = mix(color, 0xFFF3F7, i < 3 ? 0.52f : 0.14f);
            vertex(vc, pos, norm, where, a, n, point, alpha);
            vertex(vc, pos, norm, where, b, n, color, alpha);
            vertex(vc, pos, norm, where, c, n, color, alpha);
            vertex(vc, pos, norm, where, c, n, color, alpha); // QUADS layer: second triangle degenerates.
        }
    }

    private static void vertex(VertexConsumer vc, Matrix4f pos, Matrix3f norm, Vec3 p,
                               Vector3f v, Vector3f n, int color, float alpha) {
        vc.vertex(pos, (float) p.x + v.x, (float) p.y + v.y, (float) p.z + v.z)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, (int) (255 * alpha))
                .uv(0.5f, 0.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(norm, n.x, n.y, n.z).endVertex();
    }

    private static int mix(int a, int b, float t) {
        int r = (int) ((a >> 16 & 255) * (1 - t) + (b >> 16 & 255) * t);
        int g = (int) ((a >> 8 & 255) * (1 - t) + (b >> 8 & 255) * t);
        int bl = (int) ((a & 255) * (1 - t) + (b & 255) * t);
        return r << 16 | g << 8 | bl;
    }

    private static double unit(double a, double b) {
        return a == 0 && b == 0 ? 0 : Math.hypot(a, b);
    }

    private static Vec3 horizontal(Vec3 d) {
        if (!finite(d)) return new Vec3(0, 0, 1);
        double length = unit(d.x, d.z);
        return length < 1.0e-4 ? new Vec3(0, 0, 1) : new Vec3(d.x / length, 0, d.z / length);
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static float sample(SplittableRandom rng, float lo, float hi) {
        return lo + (float) rng.nextDouble() * (hi - lo);
    }
}
