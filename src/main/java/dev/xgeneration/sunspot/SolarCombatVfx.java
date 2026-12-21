package dev.xgeneration.sunspot;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Pure, clean Sunspot VFX powered by the character's signature black-core /
 * golden-corona orbs (SunspotOrbs) — zero stray white rectangles, ink smoke,
 * circuit glyphs, or cluttered ground rings.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class SolarCombatVfx {
    private SolarCombatVfx() {}

    private static final BufferBuilder ALPHA_BUF = new BufferBuilder(65536);
    private static final BufferBuilder GLOW_BUF = new BufferBuilder(65536);
    private static final Random RNG = new Random();

    /** Orbs gliding from an extinguished light source straight into Sunspot's chest. */
    private record DrainOrb(Level level, int playerId, Vec3 from, float arcSide, float arcUp,
                            float baseRadius, long born, int delay, int life) {}

    /** Free-flying signature Sunspot orbs for punches, wall-slams, leaps, dive wake, and meteor craters. */
    private static final class BurstOrb {
        final Level level;
        double x, y, z;
        double vx, vy, vz;
        final double drag;
        final double gravity;
        final float baseRadius;
        final long born;
        final int life;

        BurstOrb(Level level, Vec3 pos, Vec3 vel, double drag, double gravity,
                 float baseRadius, long born, int life) {
            this.level = level;
            this.x = pos.x;
            this.y = pos.y;
            this.z = pos.z;
            this.vx = vel.x;
            this.vy = vel.y;
            this.vz = vel.z;
            this.drag = drag;
            this.gravity = gravity;
            this.baseRadius = baseRadius;
            this.born = born;
            this.life = life;
        }
    }

    private record BurstRing(Level level, int kind, Vec3 pos, Vec3 dir, float strength, long born, int life) {}
    private record HopTile(BlockPos pos, BlockState state, double delay, float[] heights) {}
    private record MeteorWave(ClientLevel level, Vec3 origin, float radius, long born, double end, List<HopTile> tiles) {}
    private static final class ClientMiniSun {
        final int id;
        int ownerId;
        boolean charging;
        Vec3 pos;
        Vec3 prevPos;
        Vec3 vel;
        float radius;
        float charge;
        float intensity;
        long lastTick;

        ClientMiniSun(int id, int ownerId, boolean charging, Vec3 pos, Vec3 vel,
                      float radius, float charge, float intensity, long lastTick) {
            this.id = id;
            this.ownerId = ownerId;
            this.charging = charging;
            this.pos = pos;
            this.prevPos = pos;
            this.vel = vel;
            this.radius = radius;
            this.charge = charge;
            this.intensity = intensity;
            this.lastTick = lastTick;
        }
    }

    private static final Deque<DrainOrb> DRAIN_ORBS = new ArrayDeque<>();
    private static final Deque<BurstOrb> BURST_ORBS = new ArrayDeque<>();
    private static final Deque<BurstRing> RINGS = new ArrayDeque<>();
    private static final List<MeteorWave> WAVES = new ArrayList<>();
    private static final java.util.Map<Integer, ClientMiniSun> MINI_SUNS = new java.util.concurrent.ConcurrentHashMap<>();

    static void onMiniSunSync(int id, int ownerId, boolean alive, boolean charging,
                              Vec3 pos, Vec3 vel, float radius, float charge, float intensity) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) return;
        if (!alive) {
            MINI_SUNS.remove(id);
            return;
        }
        long now = level.getGameTime();
        ClientMiniSun sun = MINI_SUNS.get(id);
        if (sun == null) {
            MINI_SUNS.put(id, new ClientMiniSun(id, ownerId, charging, pos, vel, radius, charge, intensity, now));
        } else {
            sun.ownerId = ownerId;
            sun.charging = charging;
            sun.prevPos = sun.pos;
            sun.pos = pos;
            sun.vel = vel;
            sun.radius = radius;
            sun.charge = charge;
            sun.intensity = intensity;
            sun.lastTick = now;
        }
    }

    static void onMiniSunBurst(Vec3 origin, float radius, boolean superNova) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        long now = level.getGameTime();

        // Two crisp tilted golden-black shockwave rings + dense sphere of soaring SunspotOrbs!
        while (RINGS.size() >= 30) RINGS.pollFirst();
        float strength = Mth.clamp(radius / 3.0f, 1.2f, superNova ? 4.4f : 3.2f);
        RINGS.addLast(new BurstRing(level, SolarCombat.FX_WALL_SLAM, origin, new Vec3(0, 1, 0), strength, now, superNova ? 22 : 17));
        RINGS.addLast(new BurstRing(level, SolarCombat.FX_PUNCH, origin, new Vec3(0.45, 0.72, 0.52).normalize(), strength * 0.88f, now, superNova ? 19 : 14));
        spawnSphereOrbs(level, origin, superNova ? 72 : 48, superNova ? 0.54f : 0.42f, superNova ? 0.11f : 0.085f, 0.065f, 0.012, now);

        if (mc.player != null) {
            double dist = mc.player.position().distanceTo(origin);
            double maxShakeDist = superNova ? 42.0 : 30.0;
            if (dist <= maxShakeDist) {
                float s = (float) (1.0 - dist / maxShakeDist);
                SolarCombatClient.addShake((superNova ? 2.4f : 1.7f) * s);
            }
        }
    }

    static void onDimLight(long packedPos, int light, int originalLight, int durationTicks, int elapsedTicks) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level != null) {
            float nowTime = level.getGameTime() + mc.getFrameTime();
            SunspotDimming.receiveClientDim(level, BlockPos.of(packedPos),
                    light, originalLight, durationTicks, elapsedTicks, nowTime);
        }
    }

    static void onDrainFx(int playerId, List<Vec3> sources) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || sources.isEmpty()) return;
        long now = level.getGameTime();
        int max = Math.min(8, sources.size());
        for (int i = 0; i < max; i++) {
            Vec3 src = sources.get(i);
            for (int k = 0; k < 5; k++) {
                while (DRAIN_ORBS.size() >= 180) DRAIN_ORBS.pollFirst();
                Vec3 jitter = new Vec3(
                        (RNG.nextDouble() - 0.5) * 0.25,
                        (RNG.nextDouble() - 0.5) * 0.25,
                        (RNG.nextDouble() - 0.5) * 0.25);
                float side = (RNG.nextFloat() - 0.5f) * 0.9f;
                float up = 0.2f + RNG.nextFloat() * 0.55f;
                float r = 0.042f + RNG.nextFloat() * 0.036f;
                DRAIN_ORBS.addLast(new DrainOrb(level, playerId, src.add(jitter), side, up, r, now, k * 2, 13 + RNG.nextInt(5)));
            }
        }
    }

    static void onCombatFx(int playerId, int kind, Vec3 pos, Vec3 dir, float strength) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        long now = level.getGameTime();
        Vec3 nd = dir.lengthSqr() > 1e-4 ? dir.normalize() : new Vec3(0, 1, 0);

        int life = switch (kind) {
            case SolarCombat.FX_PUNCH -> 12;
            case SolarCombat.FX_WALL_SLAM -> 15;
            case SolarCombat.FX_LEAP -> 13;
            default -> 11;
        };
        while (RINGS.size() >= 32) RINGS.pollFirst();
        RINGS.addLast(new BurstRing(level, kind, pos, nd, strength, now, life));

        switch (kind) {
            case SolarCombat.FX_PUNCH -> spawnConeOrbs(level, pos, nd, 18, 0.24f * strength, 0.055f, 0.040f, now);
            case SolarCombat.FX_WALL_SLAM -> spawnSphereOrbs(level, pos, 22, 0.24f * strength, 0.055f, 0.042f, 0.015, now);
            case SolarCombat.FX_LEAP -> spawnSphereOrbs(level, pos, 16, 0.22f, 0.048f, 0.036f, -0.012, now);
            default -> spawnSphereOrbs(level, pos, 12, 0.18f, 0.044f, 0.032f, 0.010, now);
        }

        if (kind == SolarCombat.FX_WALL_SLAM && mc.player != null && mc.player.getId() == playerId) {
            SolarCombatClient.addShake(0.75f * Math.min(1.5f, strength));
        }
    }

    static void onMeteorWave(int playerId, Vec3 origin, float radius, float dropHeight) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        long now = level.getGameTime();

        BlockPos center = BlockPos.containing(origin.x, origin.y - 0.05, origin.z);
        int ir = Mth.clamp(Math.round(radius), 4, 8);
        List<HopTile> tiles = new ArrayList<>();
        double end = 34;

        for (int dz = -ir; dz <= ir; dz++) {
            for (int dx = -ir; dx <= ir; dx++) {
                double r = Math.hypot(dx, dz);
                if (r < 0.85 || r > radius) continue;
                BlockPos col = center.offset(dx, 0, dz);
                if (!level.hasChunkAt(col)) continue;
                for (int dy = 1; dy >= -2; dy--) {
                    BlockPos at = col.above(dy);
                    BlockState state = level.getBlockState(at);
                    if (state.getRenderShape() != RenderShape.MODEL || state.hasBlockEntity()
                            || !state.getFluidState().isEmpty()
                            || !Block.isShapeFullBlock(state.getCollisionShape(level, at))) continue;
                    if (!level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty()
                            || !level.getBlockState(at.above(2)).getCollisionShape(level, at.above(2)).isEmpty()) continue;
                    double delay = (r - 0.85) * 2.1;
                    float impulse = (float) Math.max(0.18, (0.46 + 0.01 * dropHeight) - 0.025 * r);
                    float[] heights = hop(impulse);
                    tiles.add(new HopTile(at, state, delay, heights));
                    end = Math.max(end, delay + heights.length);
                    break;
                }
            }
        }
        while (WAVES.size() >= 4) WAVES.remove(0);
        WAVES.add(new MeteorWave(level, origin, radius, now, end, tiles));

        // Explosive fountain of signature Sunspot orbs radiating outward & skyward!
        spawnSphereOrbs(level, origin.add(0, 0.5, 0), 46, 0.36f, 0.072f, 0.048f, 0.018, now);

        if (mc.player != null) {
            double dist = mc.player.position().distanceTo(origin);
            if (dist <= 22) {
                float s = (float) (1.0 - dist / 22.0);
                SolarCombatClient.addShake((mc.player.getId() == playerId ? 1.9f : 1.15f) * s);
            }
        }
    }

    private static void spawnConeOrbs(Level level, Vec3 pos, Vec3 dir, int count,
                                      float speed, float baseR, float randR, long now) {
        Vec3 ref = Math.abs(dir.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(ref).normalize();
        Vec3 v = dir.cross(u).normalize();
        for (int i = 0; i < count; i++) {
            while (BURST_ORBS.size() >= 280) BURST_ORBS.pollFirst();
            double a = RNG.nextDouble() * Math.PI * 2.0;
            double spread = 0.25 + RNG.nextDouble() * 0.55;
            Vec3 d = dir.add(u.scale(Math.cos(a) * spread)).add(v.scale(Math.sin(a) * spread)).normalize();
            double spd = speed * (0.45 + 0.95 * RNG.nextDouble());
            Vec3 offset = d.scale(RNG.nextDouble() * 0.25);
            BURST_ORBS.addLast(new BurstOrb(level, pos.add(offset), d.scale(spd),
                    0.90, 0.004, baseR + RNG.nextFloat() * randR, now, 12 + RNG.nextInt(10)));
        }
    }

    private static void spawnSphereOrbs(Level level, Vec3 pos, int count,
                                        float speed, float baseR, float randR, double gravity, long now) {
        for (int i = 0; i < count; i++) {
            while (BURST_ORBS.size() >= 280) BURST_ORBS.pollFirst();
            double theta = RNG.nextDouble() * Math.PI * 2.0;
            double phi = Math.acos(1.0 - 2.0 * RNG.nextDouble());
            Vec3 d = new Vec3(
                    Math.sin(phi) * Math.cos(theta),
                    Math.abs(Math.cos(phi)) * 0.85 + 0.15,
                    Math.sin(phi) * Math.sin(theta)).normalize();
            double spd = speed * (0.35 + 0.90 * RNG.nextDouble());
            BURST_ORBS.addLast(new BurstOrb(level, pos.add(d.scale(0.18)), d.scale(spd),
                    0.91, gravity, baseR + RNG.nextFloat() * randR, now, 16 + RNG.nextInt(14)));
        }
    }

    private static float[] hop(double impulse) {
        float[] path = new float[26];
        double y = 0, vel = impulse;
        for (int i = 1; i < path.length; i++) {
            vel -= 0.045;
            y += vel;
            vel *= 0.96;
            if (y <= 0) return Arrays.copyOf(path, i + 1);
            path[i] = (float) y;
        }
        return path;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        DRAIN_ORBS.clear();
        BURST_ORBS.clear();
        RINGS.clear();
        WAVES.clear();
        MINI_SUNS.clear();
        SunspotDimming.clearClient();
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null) {
            DRAIN_ORBS.clear();
            BURST_ORBS.clear();
            RINGS.clear();
            WAVES.clear();
            MINI_SUNS.clear();
            return;
        }
        long now = level.getGameTime();
        DRAIN_ORBS.removeIf(o -> o.level != level || now - o.born >= o.delay + o.life);
        RINGS.removeIf(r -> r.level != level || now - r.born >= r.life);
        WAVES.removeIf(w -> w.level != level || now - w.born >= w.end);
        MINI_SUNS.values().removeIf(s -> now - s.lastTick > 10);

        var it = BURST_ORBS.iterator();
        while (it.hasNext()) {
            BurstOrb o = it.next();
            if (o.level != level || now - o.born >= o.life) {
                it.remove();
                continue;
            }
            o.x += o.vx;
            o.y += o.vy;
            o.z += o.vz;
            o.vx *= o.drag;
            o.vy = o.vy * o.drag - o.gravity;
            o.vz *= o.drag;
        }

        // Ambient diving meteor orb wake.
        for (AbstractClientPlayer p : level.players()) {
            if (p.isInvisible()) continue;
            var cs = SolarCombatClient.state(p);
            if (cs != null && cs.action == SolarCombat.ACTION_METEOR_DIVE) {
                Vec3 center = p.position().add(0, p.getBbHeight() * 0.5, 0);
                spawnSphereOrbs(level, center, 4, 0.14f, 0.052f, 0.036f, -0.015, now);
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        float pt = event.getPartialTick();
        float time = level.getGameTime() + pt;
        Vec3 cam = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        Matrix4f view = pose.last().pose();
        var buffers = mc.renderBuffers().bufferSource();

        // 1. Radial hopping ground blocks for Meteor Drop craters.
        if (!WAVES.isEmpty()) {
            var blockRenderer = mc.getBlockRenderer();
            for (MeteorWave w : WAVES) {
                if (w.level != level) continue;
                double age = time - w.born;
                for (HopTile tile : w.tiles) {
                    double t = age - tile.delay;
                    if (t <= 0 || t >= tile.heights.length - 1) continue;
                    int idx = (int) t;
                    float frac = (float) (t - idx);
                    float yOff = Mth.lerp(frac, tile.heights[idx], tile.heights[idx + 1]);
                    if (yOff <= 0.01f) continue;
                    pose.pushPose();
                    pose.translate(tile.pos.getX() - cam.x, tile.pos.getY() + yOff - cam.y, tile.pos.getZ() - cam.z);
                    int light = LevelRenderer.getLightColor(level, tile.pos.above());
                    blockRenderer.renderSingleBlock(tile.state, pose, buffers, light, OverlayTexture.NO_OVERLAY);
                    pose.popPose();
                }
            }
            buffers.endBatch();
        }

        // 2. Render all signature SunspotOrbs (Blackout absorption streams, fist charge, grab palm, bursts)!
        boolean anyActivePlayer = false;
        for (AbstractClientPlayer p : level.players()) {
            if (!p.isInvisible() && (SolarFireClient.sunMode(p) != 0 || SolarCombatClient.state(p) != null)) {
                anyActivePlayer = true;
                break;
            }
        }
        if (!DRAIN_ORBS.isEmpty() || !BURST_ORBS.isEmpty() || !MINI_SUNS.isEmpty() || anyActivePlayer) {
            VertexConsumer orbOut = buffers.getBuffer(SunspotOrbs.renderType());

            // 2.0 Giant Mini-Sun / Spirit Bomb spheres + spiraling intake orbs!
            for (ClientMiniSun sun : MINI_SUNS.values()) {
                Vec3 pos;
                if (sun.charging && level.getEntity(sun.ownerId) instanceof AbstractClientPlayer owner) {
                    pos = owner.getPosition(pt).add(0, owner.getBbHeight() + 0.55 + sun.radius * 1.08, 0);
                } else {
                    pos = sun.prevPos.lerp(sun.pos, pt);
                }
                float pulse = 1.0f + 0.045f * Mth.sin(time * (sun.charging ? 0.55f + sun.charge * 0.45f : 0.72f)) * (0.6f + sun.intensity * 0.35f);
                float r = sun.radius * pulse;
                double rx = pos.x - cam.x;
                double ry = pos.y - cam.y;
                double rz = pos.z - cam.z;
                // Giant signature obsidian-black core with golden solar corona!
                SunspotOrbs.drawWorldOrb(orbOut, view, rx, ry, rz, r);

                // Spiraling satellite orbs rushing inward (charging) or whipping around the rim (flying)!
                int count = Mth.clamp(Math.round(8f + sun.intensity * 10f), 8, 28);
                float speedMul = 1.0f + sun.intensity * 0.55f;
                for (int i = 0; i < count; i++) {
                    float period = (16f + (i % 4) * 3f) / speedMul;
                    float cycle = (time / period + i * 0.618034f) % 1f;
                    float orbit = sun.charging
                            ? Mth.lerp(cycle * cycle, r + 2.2f, r * 0.75f)
                            : r * (1.28f + 0.65f * (i % 3) * 0.45f);
                    float theta = i * 2.39996f + time * (i % 2 == 0 ? 0.095f : -0.075f) * speedMul;
                    float elev = Mth.sin(i * 1.8f + time * 0.08f * speedMul) * (sun.charging ? orbit * 0.62f : r * 0.85f);
                    double ox = rx + Math.cos(theta) * orbit;
                    double oy = ry + elev;
                    double oz = rz + Math.sin(theta) * orbit;
                    float fade = sun.charging ? Mth.sin(cycle * Mth.PI) : 0.85f;
                    float sr = (0.036f + 0.022f * (i % 3)) * (0.7f + sun.radius * 0.55f) * fade;
                    SunspotOrbs.drawWorldOrb(orbOut, view, ox, oy, oz, sr);
                }
            }

            // 2a. Extinguished-source drain orbs gliding smoothly into Sunspot's chest.
            for (DrainOrb o : DRAIN_ORBS) {
                if (o.level != level) continue;
                float age = time - o.born - o.delay;
                if (age < 0f || age >= o.life) continue;
                if (!(level.getEntity(o.playerId) instanceof AbstractClientPlayer p)) continue;
                float u = age / o.life;
                float ease = u * u * (3f - 2f * u);
                Vec3 dest = p.getPosition(pt).add(0, p.getBbHeight() * 0.58, 0);
                Vec3 ab = dest.subtract(o.from);
                Vec3 perp = ab.cross(new Vec3(0, 1, 0));
                if (perp.lengthSqr() < 1e-4) perp = new Vec3(1, 0, 0);
                else perp = perp.normalize();
                float arch = Mth.sin(u * Mth.PI);
                Vec3 pos = o.from.lerp(dest, ease)
                        .add(perp.scale(o.arcSide * arch))
                        .add(0, o.arcUp * arch, 0);
                float fade = Mth.sin(u * Mth.PI);
                float boost = 1f + SolarFireClient.sunIntensity(p) * 0.45f;
                float r = o.baseRadius * (0.45f + 0.75f * fade) * boost;
                SunspotOrbs.drawWorldOrb(orbOut, view, pos.x - cam.x, pos.y - cam.y, pos.z - cam.z, r);
            }

            // 2b. Free-flying burst orbs (punch, wall-slam, leap, dive wake, meteor crater).
            for (BurstOrb o : BURST_ORBS) {
                if (o.level != level) continue;
                float age = time - o.born;
                if (age < 0f || age >= o.life) continue;
                float u = age / o.life;
                float fade = 1f - u * u;
                double px = o.x + o.vx * pt - cam.x;
                double py = o.y + o.vy * pt - cam.y;
                double pz = o.z + o.vz * pt - cam.z;
                SunspotOrbs.drawWorldOrb(orbOut, view, px, py, pz, o.baseRadius * fade);
            }

            // 2c. Per-player diegetic orbs: more numerous, larger, faster, and denser as charge builds!
            for (AbstractClientPlayer p : level.players()) {
                if (p.isInvisible() || p.distanceToSqr(cam) > 72 * 72) continue;
                Vec3 center = p.getPosition(pt).add(0, p.getBbHeight() * 0.56, 0);
                int sunMode = SolarFireClient.sunMode(p);
                float intensity = SolarFireClient.sunIntensity(p);

                if (sunMode == SolarAbsorption.ABSORB) {
                    // Blackout escalation: orb count 14 -> 58, size 0.03m -> 0.21m, radius 2.8m -> 5.0m, speed scales up!
                    int count = Mth.clamp(Math.round(14f + intensity * 22f), 14, 58);
                    float maxDist = 2.8f + Math.min(2.2f, intensity * 1.1f);
                    float sizeScale = 1.0f + intensity * 1.65f;
                    float speedMul = 1.0f + Math.min(1.6f, intensity * 0.75f);
                    for (int i = 0; i < count; i++) {
                        float period = (22f + (i % 5) * 4f) / speedMul;
                        float cycle = (time / period + i * 0.618034f) % 1f;
                        float dist = Mth.lerp(cycle * cycle, maxDist, 0.32f);
                        float theta = i * 2.39996f + time * (i % 2 == 0 ? 0.034f : -0.028f) * speedMul;
                        float elev = Mth.sin(i * 1.7f + time * 0.04f * speedMul) * (1.1f + intensity * 0.45f);
                        double ox = center.x + Math.cos(theta) * dist - cam.x;
                        double oy = center.y + elev * (1f - cycle * 0.65f) - cam.y;
                        double oz = center.z + Math.sin(theta) * dist - cam.z;
                        float fade = Mth.sin(cycle * Mth.PI);
                        float r = (0.028f + 0.014f * (i % 4)) * sizeScale * fade;
                        SunspotOrbs.drawWorldOrb(orbOut, view, ox, oy, oz, r);
                    }
                    // Heavy pulsing corona sentinel orbs orbiting close when overcharging — pure visual danger cue!
                    if (intensity > 0.55f) {
                        int heavy = Mth.clamp(Math.round((intensity - 0.45f) * 5f), 2, 7);
                        float pulse = 0.88f + 0.22f * Mth.sin(time * (0.28f + intensity * 0.14f));
                        float hOrbit = 0.95f + Math.min(0.65f, (intensity - 0.5f) * 0.45f);
                        float hRadius = (0.095f + Math.min(0.14f, (intensity - 0.5f) * 0.11f)) * pulse;
                        for (int i = 0; i < heavy; i++) {
                            float a = i * Mth.TWO_PI / heavy + time * (0.08f + intensity * 0.04f);
                            double ox = center.x + Math.cos(a) * hOrbit - cam.x;
                            double oy = center.y + Math.sin(a * 1.3f + time * 0.06f) * 0.55 - cam.y;
                            double oz = center.z + Math.sin(a) * hOrbit - cam.z;
                            SunspotOrbs.drawWorldOrb(orbOut, view, ox, oy, oz, hRadius);
                        }
                    }
                } else if (sunMode == SolarAbsorption.POWER && intensity > 0.02f) {
                    // Overdrive: radiant orbiting halo of blackbody orbs slowly thinning as the 5s window ends.
                    int count = Mth.clamp(Math.round(8f + intensity * 18f), 8, 30);
                    float orbit = 0.85f + 0.35f * Math.min(1f, intensity);
                    float flicker = SolarFireClient.sunRemaining(p) < 20 ? (0.65f + 0.35f * Mth.sin(time * 1.6f)) : 1f;
                    for (int i = 0; i < count; i++) {
                        float a = i * Mth.TWO_PI / count + time * (0.07f + 0.04f * intensity);
                        double ox = center.x + Math.cos(a) * orbit - cam.x;
                        double oy = center.y + Mth.sin(i * 1.9f + time * 0.10f) * 0.85 - cam.y;
                        double oz = center.z + Math.sin(a) * orbit - cam.z;
                        float r = (0.042f + 0.032f * Math.min(1.5f, intensity)) * flicker;
                        SunspotOrbs.drawWorldOrb(orbOut, view, ox, oy, oz, r);
                    }
                } else if (sunMode == SolarAbsorption.LEAK) {
                    // Energy leak: sparse sputtering orbs peeling slowly away and shrinking out.
                    for (int i = 0; i < 8; i++) {
                        float cycle = (time / 16f + i * 0.37f) % 1f;
                        float dist = Mth.lerp(cycle, 0.35f, 1.95f);
                        float a = i * 2.1f + time * 0.02f;
                        double ox = center.x + Math.cos(a) * dist - cam.x;
                        double oy = center.y + cycle * 0.65 - cam.y;
                        double oz = center.z + Math.sin(a) * dist - cam.z;
                        SunspotOrbs.drawWorldOrb(orbOut, view, ox, oy, oz, 0.036f * (1f - cycle));
                    }
                }

                SolarCombatClient.ClientState cs = SolarCombatClient.state(p);
                if (cs == null) continue;
                float yaw = Mth.rotLerp(pt, p.yRotO, p.getYRot());
                Vec3 right = SolarAim.screenRight(yaw);
                Vec3 fwd = Vec3.directionFromRotation(0, yaw);
                Vec3 look = p.getViewVector(pt);

                if (cs.action == SolarCombat.ACTION_HAYMAKER_CHARGE) {
                    float c = Mth.clamp((p.tickCount - cs.startTick + pt) / 14f, 0f, 1f);
                    Vec3 fist = center.add(right.scale(0.58)).add(fwd.scale(-0.32)).add(0, 0.08, 0);
                    drawOrbCluster(orbOut, view, fist, cam, time, 7, Mth.lerp(c, 0.42f, 0.14f), 0.032f + 0.026f * c);
                } else if (cs.action == SolarCombat.ACTION_GRAB_HOLD) {
                    // Right fist cocked behind shoulder condensed with Sunspot orbs + small orbs swirling on the grabbing LEFT hand!
                    Vec3 rightFist = center.add(right.scale(0.60)).add(fwd.scale(-0.36)).add(0, 0.08, 0);
                    drawOrbCluster(orbOut, view, rightFist, cam, time, 7, 0.22f, 0.048f);

                    Vec3 holdDir = new Vec3(look.x, Mth.clamp(look.y, -0.35, 0.72), look.z).normalize();
                    Vec3 leftPalm = p.getEyePosition(pt).add(0, -0.22, 0).add(right.scale(-0.30)).add(holdDir.scale(0.64));
                    drawOrbCluster(orbOut, view, leftPalm, cam, time * 1.25f, 4, 0.16f, 0.034f);
                }
            }

            buffers.endBatch(SunspotOrbs.renderType());
        }

        // 3. Linear block-dimming shroud (works in daylight/night/Embeddium/Oculus/modded lights) + shockwave rings.
        if (RINGS.isEmpty() && WAVES.isEmpty() && !SunspotDimming.hasClientDims()) return;
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try {
            if (SunspotDimming.hasClientDims()) {
                ALPHA_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                GLOW_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                List<BlockPos> doneSwaps = null;
                for (SunspotDimming.ClientDim d : SunspotDimming.clientDims()) {
                    BlockState st = level.getBlockState(d.pos);
                    if (st.isAir()) {
                        if (d.awaitingSwap) {
                            if (doneSwaps == null) doneSwaps = new ArrayList<>();
                            doneSwaps.add(d.pos);
                        }
                        continue;
                    }
                    float shroudFade = 1f;
                    if (d.awaitingSwap) {
                        if (time - d.swapStartTime > 30f) {
                            if (doneSwaps == null) doneSwaps = new ArrayList<>();
                            doneSwaps.add(d.pos);
                            continue;
                        }
                        if (d.swapConfirmedTime < 0f && st.getLightEmission(level, d.pos) == 0) {
                            d.swapConfirmedTime = time;
                            SunspotDimming.releaseClientLightOverride(level, d.pos);
                        }
                        if (d.swapConfirmedTime >= 0f) {
                            float sinceSwap = time - d.swapConfirmedTime;
                            // Wait 4 ticks so Embeddium's async chunk worker finishes meshing the unlit block, then fade out over 6 ticks.
                            if (sinceSwap >= 10f) {
                                if (doneSwaps == null) doneSwaps = new ArrayList<>();
                                doneSwaps.add(d.pos);
                                continue;
                            }
                            if (sinceSwap > 4f) {
                                shroudFade = 1f - (sinceSwap - 4f) / 6f;
                            }
                        }
                    }
                    if (d.pos.distToCenterSqr(cam.x, cam.y, cam.z) > 36 * 36) continue;
                    float progress;
                    if (d.light <= 0 || d.awaitingSwap) {
                        progress = 1f;
                    } else {
                        float base = Mth.clamp((float) d.elapsedTicks / d.durationTicks, 0f, 1f);
                        float since = Math.max(0f, Math.min(time - d.lastPacketTime, 2.2f));
                        progress = Mth.clamp(base + since / d.durationTicks, 0f, 1f);
                    }
                    float shroudAlpha = progress * 224f * shroudFade;
                    VoxelShape shape = st.getShape(level, d.pos);
                    List<AABB> boxes = shape.isEmpty() ? List.of(new AABB(0.06, 0.0, 0.06, 0.94, 0.88, 0.94)) : shape.toAabbs();
                    int glowRgb = isSoulLight(st) ? 0x46d8e8 : 0xffa62e;
                    float glowAlpha = (d.light <= 0 || d.awaitingSwap) ? 0f : (1f - progress) * 58f;
                    for (AABB box : boxes) {
                        emitDimBox(ALPHA_BUF, view, d.pos, cam, box, 0.004, 0x0c0b0e, shroudAlpha);
                        if (glowAlpha > 1.5f) {
                            emitDimBox(GLOW_BUF, view, d.pos, cam, box, 0.012, glowRgb, glowAlpha);
                        }
                    }
                }
                if (doneSwaps != null) {
                    for (BlockPos p : doneSwaps) SunspotDimming.removeClientDim(level, p);
                }
                RenderSystem.enableCull();
                ALPHA_BUF.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
                var shroudBatch = ALPHA_BUF.endOrDiscardIfEmpty();
                if (shroudBatch != null) BufferUploader.drawWithShader(shroudBatch);
                var glowShroudBatch = GLOW_BUF.endOrDiscardIfEmpty();
                if (glowShroudBatch != null) {
                    RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                            GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
                    BufferUploader.drawWithShader(glowShroudBatch);
                    RenderSystem.defaultBlendFunc();
                }
            }

            if (!RINGS.isEmpty() || !WAVES.isEmpty()) {
                ALPHA_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                GLOW_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
                RenderSystem.disableCull();
                for (BurstRing r : RINGS) {
                    if (r.level != level) continue;
                    float age = (time - r.born) / r.life;
                    if (age < 0f || age >= 1f) continue;
                    float fade = 1f - age;
                    float rad = (r.kind == SolarCombat.FX_PUNCH ? 0.42f : 0.55f) + 2.55f * r.strength * easeOutQuad(age);
                    Vec3 n = r.kind == SolarCombat.FX_PUNCH ? r.dir : new Vec3(0, 1, 0);
                    ringOriented(ALPHA_BUF, view, r.pos.subtract(cam), n, rad, 0.18f * fade + 0.05f, 0x0b050a, 145f * fade);
                    ringOriented(GLOW_BUF, view, r.pos.subtract(cam), n, rad * 0.95f, 0.10f * fade + 0.03f, 0xffbb37, 175f * fade);
                }
                for (MeteorWave w : WAVES) {
                    if (w.level != level) continue;
                    float age = time - w.born;
                    if (age < 24f) {
                        float t = age / 24f;
                        float rad = 0.9f + w.radius * 1.15f * easeOutQuad(t);
                        float a = (1f - t) * 185f;
                        Vec3 c = w.origin.subtract(cam).add(0, 0.14, 0);
                        ringOriented(ALPHA_BUF, view, c, new Vec3(0, 1, 0), rad, 0.42f, 0x0d060a, a * 0.78f);
                        ringOriented(GLOW_BUF, view, c, new Vec3(0, 1, 0), rad * 0.94f, 0.22f, 0xffbb37, a);
                    }
                }
                ALPHA_BUF.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
                var alphaBatch = ALPHA_BUF.endOrDiscardIfEmpty();
                if (alphaBatch != null) BufferUploader.drawWithShader(alphaBatch);
                var glowBatch = GLOW_BUF.endOrDiscardIfEmpty();
                if (glowBatch != null) {
                    RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                            GlStateManager.DestFactor.ONE, GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE);
                    BufferUploader.drawWithShader(glowBatch);
                }
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
        }
    }

    private static boolean isSoulLight(BlockState st) {
        Block b = st.getBlock();
        return b == Blocks.SOUL_TORCH || b == Blocks.SOUL_WALL_TORCH
                || b == Blocks.SOUL_LANTERN || b == Blocks.SOUL_FIRE || b == Blocks.SOUL_CAMPFIRE;
    }

    /** Outward CCW box faces so backface culling darkens each visible pixel exactly once (true linear fade). */
    private static void emitDimBox(VertexConsumer out, Matrix4f view, BlockPos pos, Vec3 cam,
                                   AABB box, double pad, int rgb, float alpha) {
        if (alpha < 1f) return;
        double x0 = pos.getX() + box.minX - pad - cam.x;
        double y0 = pos.getY() + box.minY - pad - cam.y;
        double z0 = pos.getZ() + box.minZ - pad - cam.z;
        double x1 = pos.getX() + box.maxX + pad - cam.x;
        double y1 = pos.getY() + box.maxY + pad - cam.y;
        double z1 = pos.getZ() + box.maxZ + pad - cam.z;
        // Top (+Y)
        emitRaw(out, view, x0, y1, z0, rgb, alpha); emitRaw(out, view, x0, y1, z1, rgb, alpha);
        emitRaw(out, view, x1, y1, z1, rgb, alpha); emitRaw(out, view, x1, y1, z0, rgb, alpha);
        // Bottom (-Y)
        emitRaw(out, view, x0, y0, z1, rgb, alpha); emitRaw(out, view, x0, y0, z0, rgb, alpha);
        emitRaw(out, view, x1, y0, z0, rgb, alpha); emitRaw(out, view, x1, y0, z1, rgb, alpha);
        // North (-Z)
        emitRaw(out, view, x1, y0, z0, rgb, alpha); emitRaw(out, view, x0, y0, z0, rgb, alpha);
        emitRaw(out, view, x0, y1, z0, rgb, alpha); emitRaw(out, view, x1, y1, z0, rgb, alpha);
        // South (+Z)
        emitRaw(out, view, x0, y0, z1, rgb, alpha); emitRaw(out, view, x1, y0, z1, rgb, alpha);
        emitRaw(out, view, x1, y1, z1, rgb, alpha); emitRaw(out, view, x0, y1, z1, rgb, alpha);
        // West (-X)
        emitRaw(out, view, x0, y0, z0, rgb, alpha); emitRaw(out, view, x0, y0, z1, rgb, alpha);
        emitRaw(out, view, x0, y1, z1, rgb, alpha); emitRaw(out, view, x0, y1, z0, rgb, alpha);
        // East (+X)
        emitRaw(out, view, x1, y0, z1, rgb, alpha); emitRaw(out, view, x1, y0, z0, rgb, alpha);
        emitRaw(out, view, x1, y1, z0, rgb, alpha); emitRaw(out, view, x1, y1, z1, rgb, alpha);
    }

    private static void emitRaw(VertexConsumer out, Matrix4f view, double x, double y, double z, int rgb, float alpha) {
        Vector3f v = view.transformPosition((float) x, (float) y, (float) z, new Vector3f());
        out.vertex(v.x, v.y, v.z)
                .color((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, Mth.clamp(Math.round(alpha), 0, 255))
                .endVertex();
    }

    private static void drawOrbCluster(VertexConsumer out, Matrix4f view, Vec3 center, Vec3 cam,
                                       float time, int count, float orbit, float radius) {
        for (int i = 0; i < count; i++) {
            float a = i * Mth.TWO_PI / count + time * 0.18f;
            float b = i * 1.9f + time * 0.13f;
            double ox = center.x + Math.cos(a) * orbit - cam.x;
            double oy = center.y + Math.sin(b) * orbit * 0.75 - cam.y;
            double oz = center.z + Math.sin(a) * orbit - cam.z;
            float r = radius * (0.72f + 0.35f * (i % 3) * 0.5f);
            SunspotOrbs.drawWorldOrb(out, view, ox, oy, oz, r);
        }
    }

    private static void ringOriented(VertexConsumer out, Matrix4f view, Vec3 center, Vec3 normal,
                                     float radius, float width, int rgb, float alpha) {
        if (alpha < 1f || radius <= 0.05f) return;
        Vec3 ref = Math.abs(normal.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = normal.cross(ref).normalize();
        Vec3 v = normal.cross(u).normalize();
        int segs = 28;
        float rIn = Math.max(0.02f, radius - width * 0.5f);
        float rOut = radius + width * 0.5f;
        for (int i = 0; i < segs; i++) {
            float a = i * Mth.TWO_PI / segs;
            float b = (i + 1) * Mth.TWO_PI / segs;
            Vec3 da = u.scale(Mth.cos(a)).add(v.scale(Mth.sin(a)));
            Vec3 db = u.scale(Mth.cos(b)).add(v.scale(Mth.sin(b)));
            emitVertex(out, view, center.add(da.scale(rIn)), rgb, 0f);
            emitVertex(out, view, center.add(db.scale(rIn)), rgb, 0f);
            emitVertex(out, view, center.add(db.scale(rOut)), rgb, alpha);
            emitVertex(out, view, center.add(da.scale(rOut)), rgb, alpha);
        }
    }

    private static void emitVertex(VertexConsumer out, Matrix4f view, Vec3 p, int rgb, float alpha) {
        Vector3f v = view.transformPosition((float) p.x, (float) p.y, (float) p.z, new Vector3f());
        out.vertex(v.x, v.y, v.z)
                .color((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, Mth.clamp(Math.round(alpha), 0, 255))
                .endVertex();
    }

    private static float easeOutQuad(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return 1f - (1f - x) * (1f - x);
    }
}
