package dev.xgeneration.angel.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.AngelFlightGene;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import dev.xgeneration.flight.FlightState;
import dev.xgeneration.flight.client.FlightClientState;
import dev.xgeneration.vfx.airflow.GroundAirflowEngine;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

/**
 * Wing-driven ground airflow for the angel.
 *
 * <p>This is now only the Minecraft adapter around {@link GroundAirflowEngine}, a generic
 * shallow-layer fluid/dust solver. The adapter does three jobs:</p>
 * <ol>
 *   <li>feeds the solver a local terrain map (height, material erodibility, saltation threshold,
 *       colour) around the player;</li>
 *   <li>converts the real wing pose (spread, flap phase/velocity, hover, brake, tuck, altitude
 *       above ground, flight velocity) into physical boundary forcings: downward wing jets, a
 *       poised ground-effect pulsing jet, impact rings on take-off/touch-down, and the apparent
 *       wind that leaves a wake behind a moving flyer;</li>
 *   <li>raymarches the solver's dust density as a continuous 3D volume. The cloud is not a set of
 *       billboards or separate metaballs: density is produced wherever surface wind exceeds the
 *       material's saltation threshold and is transported by the same incompressible velocity
 *       field, so it stretches into connected rolls, strands and rings instead of dots.</li>
 * </ol>
 *
 * <p>Everything the solver needs from Minecraft is measured in blocks (metres) and ticks
 * (1/20 s), so other abilities can drive the same engine with a different set of emitters.</p>
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class AngelGroundWashFx {
    private static final double TAU = Math.PI * 2;
    private static final GroundAirflowEngine ENGINE = new GroundAirflowEngine();
    private static final Map<Long, Column> COLUMNS = new HashMap<>();
    private static final int PROBES_PER_TICK = 120;
    private static final double PROBE_DEPTH = 10.5;

    private static final int VOL_NX = 48, VOL_NY = 24, VOL_NZ = 48;
    private static final int VOL_COLS = 8, VOL_ATLAS_W = 384, VOL_ATLAS_H = 144;
    private static final int[] VOL_PIXELS = new int[VOL_NX * VOL_NY * VOL_NZ];
    private static final float[] XZ_DENS = new float[VOL_NX * VOL_NZ];
    private static final float[] XZ_GROUND = new float[VOL_NX * VOL_NZ];
    private static final float[] XZ_SPEED = new float[VOL_NX * VOL_NZ];

    private static ClientLevel world;
    private static DynamicTexture volTex;
    private static NativeImage volImage;

    private static long lastTick = Long.MIN_VALUE;
    private static long lastTerrain = Long.MIN_VALUE;
    private static int probeBudget;
    private static double probeTop = Double.NaN;
    private static double lastGroundY = Double.NaN;
    private static double prevFlapPhase;
    private static double prevVy;
    private static boolean wasAirborne;
    private static float turbulence;

    private AngelGroundWashFx() {}

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    private static void reset() {
        world = null;
        COLUMNS.clear();
        ENGINE.clear();
        lastTick = Long.MIN_VALUE;
        lastTerrain = Long.MIN_VALUE;
        probeTop = Double.NaN;
        lastGroundY = Double.NaN;
        prevFlapPhase = 0;
        prevVy = 0;
        wasAirborne = false;
        turbulence = 0;
    }

    // ---------------------------------------------------------------------------------------
    // Simulation tick
    // ---------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.player == null) { reset(); return; }
        if (mc.isPaused()) return;
        if (world != level) { reset(); world = level; }

        long now = level.getGameTime();
        if (now == lastTick) return;
        lastTick = now;
        probeBudget = PROBES_PER_TICK;
        if (now % 80 == 0) COLUMNS.clear();

        AbstractClientPlayer actor = mc.player;
        if (!eligible(actor)) {
            // Let any existing dust settle instead of freezing it on screen.
            ENGINE.step(0.05, now / 20.0, 0.25f);
            wasAirborne = false;
            return;
        }

        double dt = 0.05;
        FlightSnapshot snap = FlightClientState.snapshotFor(actor);
        Vec3 feet = actor.position();
        Vec3 motion = actor.getDeltaMovement();

        // Rebuild the local terrain at 5 Hz, or at 10 Hz when moving fast so the emitter stays well
        // inside the window. Shifting the window preserves world-space dust, so a forward wake is
        // left physically behind the flyer without needing a scripted apparent wind.
        double horiz2 = motion.x * motion.x + motion.z * motion.z;
        long rebuildEvery = horiz2 > 0.04 ? 2 : 4;
        if (lastTerrain == Long.MIN_VALUE || now - lastTerrain >= rebuildEvery) {
            rebuildTerrain(level, actor, now);
            lastTerrain = now;
        }
        float under = ENGINE.sampleGround(feet.x, feet.z);
        if (!Float.isNaN(under) && under > 0) lastGroundY = under;
        double groundY = Double.isNaN(lastGroundY) ? feet.y - 0.05 : lastGroundY;
        double agl = Math.max(0, feet.y - groundY);
        double clearance = smooth(Mth.clamp(1.0 - agl / 4.6, 0, 1));

        double rawSpread = Mth.clamp(snap.spread(), 0, 1);
        double open = smooth(rawSpread);
        double tuck = Mth.clamp(snap.sweepBack(), 0, 1);
        double brake = Mth.clamp(snap.brakeBlend(), 0, 1);
        double hover = Mth.clamp(snap.hoverBlend(), 0, 1);
        double pulse = Mth.clamp(snap.flapPulse(), 0, 1);
        double speedN = Mth.clamp(snap.speed() / 0.85, 0, 1.3);
        double descent = Mth.clamp(-snap.verticalSpeed() / 0.40, 0, 1.2);

        double phase = snap.flapPhase();
        double dPhase = phase - prevFlapPhase;
        if (dPhase < -0.5) dPhase += 1.0;
        if (dPhase > 0.5) dPhase -= 1.0;
        prevFlapPhase = phase;
        double stroke = Mth.clamp(dPhase * 20.0 / 2.2, 0, 1);

        Vec3 forward = Vec3.directionFromRotation(0, snap.yawDeg());
        forward = new Vec3(forward.x, 0, forward.z);
        forward = forward.lengthSqr() > 1e-6 ? forward.normalize() : new Vec3(0, 0, 1);
        Vec3 right = new Vec3(-forward.z, 0, forward.x);
        double wingHalf = 0.42 + 0.52 * open;

        boolean onGround = actor.onGround();
        boolean airborne = snap.isFlying() || !onGround;
        double impactScale = 1.0;

        // Ground-effect take-off / touch-down: inject a coherent ring before continuous forcing.
        if (!wasAirborne && airborne && open > 0.14) {
            double takeoff = 1.15 + 0.55 * open;
            ENGINE.addImpact(feet.x, feet.z, 1.05, takeoff);
        }
        if (wasAirborne && onGround) {
            double impact = Mth.clamp(0.72 - prevVy * 0.85 + brake * 0.65, 0.75, 2.05) * impactScale;
            ENGINE.addImpact(feet.x, feet.z, 1.05, impact);
        }

        if (onGround && !snap.isFlying()) {
            // Poised wings on the ground already push air: a gentle continuous wash with a
            // ~0.7 s breathing pulse, so rings exist before take-off and do not "pop" only once.
            double ready = Mth.clamp((rawSpread - 0.16) / 0.24, 0, 1);
            if (ready > 0.04) {
                double wave = 0.5 + 0.5 * Math.sin(now * (TAU / 14.0) - 0.65);
                double env = 0.42 + 1.05 * wave * wave;
                double strength = ready * env * 1.65;
                ENGINE.addDownwash(feet.x - forward.x * 0.08, feet.z - forward.z * 0.08, 0.95, strength * 0.55);
                for (int side = -1; side <= 1; side += 2) {
                    double wx = feet.x + right.x * wingHalf * side - forward.x * 0.12;
                    double wz = feet.z + right.z * wingHalf * side - forward.z * 0.12;
                    ENGINE.addDownwash(wx, wz, 0.78, strength * 0.95);
                }
            }
        } else {
            // In flight / jump: wing beat, hover support, flare braking and low forward speed all
            // contribute, but only while the ground is close enough to feel the jet.
            double active = open * (1 - 0.7 * tuck) * (0.55 * stroke + 0.55 * pulse);
            double steady = open * (1 - 0.55 * tuck)
                    * (0.13 + 0.42 * Math.min(1, speedN) + 0.55 * brake * descent);
            double hoverDrive = hover * open * (0.62 + 0.24 * pulse);
            double drive = (active * 1.55 + steady * 0.95 + hoverDrive * 1.08) * clearance;
            if (drive > 0.015) {
                double strength = drive * 0.66;
                double radius = 0.82 + 0.32 * open;
                ENGINE.addDownwash(feet.x - forward.x * 0.10, feet.z - forward.z * 0.10, 1.05, strength * 0.42);
                for (int side = -1; side <= 1; side += 2) {
                    double wx = feet.x + right.x * wingHalf * side - forward.x * 0.14;
                    double wz = feet.z + right.z * wingHalf * side - forward.z * 0.14;
                    ENGINE.addDownwash(wx, wz, radius * (side < 0 ? 0.94 : 1.02), strength);
                }
            }
        }

        turbulence = (float) (0.28 + 0.42 * Math.min(1, speedN) + 0.32 * open + 0.16 * clearance);
        ENGINE.step(dt, now / 20.0, turbulence);
        spawnDebris(level, mc, now);

        wasAirborne = airborne;
        prevVy = snap.verticalSpeed();
    }

    private static boolean eligible(AbstractClientPlayer actor) {
        if (!actor.isAlive() || actor.isRemoved() || actor.isInvisible() || actor.isSpectator()
                || actor.isPassenger() || actor.isInWaterOrBubble() || actor.isInLava()) return false;
        var profile = FlightRegistry.appearanceProfile(actor);
        if (profile == null) return false;
        var id = profile.id();
        if (!AngelFlightGene.hasGene(actor)) return false;
        return AngelFlightGene.ID.equals(id) || XGeneration.id("archangel").equals(id);
    }

    // ---------------------------------------------------------------------------------------
    // Terrain sampling (cached vertical ray casts per block column)
    // ---------------------------------------------------------------------------------------

    private static void rebuildTerrain(ClientLevel level, AbstractClientPlayer actor, long now) {
        Vec3 feet = actor.position();
        double top = feet.y + 1.0;
        if (Double.isNaN(probeTop) || Math.abs(top - probeTop) > 0.65) {
            COLUMNS.clear();
            probeTop = top;
        }
        ENGINE.beginTerrain(feet.x, feet.z, feet.y);
        int n = ENGINE.size();
        Map<Long, Column> local = new HashMap<>();
        for (int iz = 0; iz < n; iz++) {
            double wz = ENGINE.worldZ(iz);
            int bz = Mth.floor(wz);
            for (int ix = 0; ix < n; ix++) {
                double wx = ENGINE.worldX(ix);
                int bx = Mth.floor(wx);
                long lk = (((long) bx) << 32) ^ (bz & 0xffffffffL);
                Column col = local.get(lk);
                if (col == null) {
                    col = COLUMNS.get(lk);
                    if ((col == null || now - col.checked > 12) && probeBudget > 0) {
                        probeBudget--;
                        col = probeColumn(level, bx, bz, top, now);
                        COLUMNS.put(lk, col);
                    }
                    local.put(lk, col);
                }
                if (col != null && col.valid) {
                    ENGINE.setTerrainCell(ix, iz, true, col.top, col.erode, col.threshold, col.color);
                } else {
                    ENGINE.setTerrainCell(ix, iz, false, 0, 0, 0, 0);
                }
            }
        }
        ENGINE.finishTerrain();
    }

    private static Column probeColumn(ClientLevel level, int bx, int bz, double top, long now) {
        Minecraft mc = Minecraft.getInstance();
        Vec3 from = new Vec3(bx + 0.5, top, bz + 0.5);
        Vec3 to = new Vec3(bx + 0.5, top - PROBE_DEPTH, bz + 0.5);
        BlockHitResult hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.ANY, mc.player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP) {
            return Column.INVALID;
        }
        BlockPos pos = hit.getBlockPos();
        BlockState state = level.getBlockState(pos);
        if (state.isAir() || !level.getFluidState(pos).isEmpty()) return Column.INVALID;
        double y = hit.getLocation().y;
        int map = state.getMapColor(level, pos).col;
        int color;
        float erode, threshold;
        if (state.is(Blocks.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW)
                || state.is(BlockTags.SNOW)) {
            color = 0xF2F5FA; erode = 1.10f; threshold = 0.30f;
        } else if (state.is(BlockTags.ICE) || state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE)
                || state.is(Blocks.BLUE_ICE) || state.is(Blocks.FROSTED_ICE)) {
            color = 0xE1ECF7; erode = 1.00f; threshold = 0.32f;
        } else if (state.is(BlockTags.SAND) || state.is(Blocks.GRAVEL)) {
            color = mixRgb(map, 0xE3D2AE, 0.55); erode = 1.00f; threshold = 0.36f;
        } else if (state.is(BlockTags.DIRT) || state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.MOSS_BLOCK)) {
            color = mixRgb(map, 0xDCCBAA, 0.60); erode = 0.82f; threshold = 0.45f;
        } else if (state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS)) {
            color = mixRgb(map, 0xC9B18A, 0.55); erode = 0.55f; threshold = 0.55f;
        } else if (state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.STONE) || state.is(Blocks.DEEPSLATE)
                || state.is(Blocks.COBBLESTONE) || state.is(Blocks.COBBLED_DEEPSLATE)) {
            color = mixRgb(map, 0xD9D0C2, 0.62); erode = 0.64f; threshold = 0.60f;
        } else {
            color = mixRgb(map, 0xE2D7C4, 0.65); erode = 0.68f; threshold = 0.50f;
        }
        return new Column(true, y, color, erode, threshold, now);
    }

    private static int mixRgb(int a, int b, double t) {
        int ar = (a >> 16) & 255, ag = (a >> 8) & 255, ab = a & 255;
        int br = (b >> 16) & 255, bg = (b >> 8) & 255, bb = b & 255;
        int r = (int) Math.round(ar + (br - ar) * t);
        int g = (int) Math.round(ag + (bg - ag) * t);
        int bl = (int) Math.round(ab + (bb - ab) * t);
        return (Mth.clamp(r, 0, 255) << 16) | (Mth.clamp(g, 0, 255) << 8) | Mth.clamp(bl, 0, 255);
    }

    private record Column(boolean valid, double top, int color, float erode, float threshold, long checked) {
        private static final Column INVALID = new Column(false, 0, 0, 0, 0, 0);
    }

    // ---------------------------------------------------------------------------------------
    // Vanilla debris kicked up wherever the surface wind is strong
    // ---------------------------------------------------------------------------------------

    private static void spawnDebris(ClientLevel level, Minecraft mc, long now) {
        if (mc.options.particles().get() == ParticleStatus.MINIMAL) return;
        if (ENGINE.totalDust() < 0.02) return;
        int attempts = mc.options.particles().get() == ParticleStatus.DECREASED ? 4 : 10;
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int n = ENGINE.size();
        for (int k = 0; k < attempts; k++) {
            int ix = rng.nextInt(n), iz = rng.nextInt(n);
            if (!ENGINE.valid(ix, iz)) continue;
            float d = ENGINE.densityAt(ix, iz);
            float sp = ENGINE.speedAt(ix, iz);
            if (d < 0.42f || sp < 0.55f) continue;
            double wx = ENGINE.worldX(ix), wz = ENGINE.worldZ(iz);
            float gy = ENGINE.groundAt(ix, iz);
            BlockPos pos = BlockPos.containing(wx, gy - 0.15, wz);
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) continue;
            double vx = ENGINE.velocityXAt(ix, iz) * 0.12 + (rng.nextDouble() - 0.5) * 0.10;
            double vz = ENGINE.velocityZAt(ix, iz) * 0.12 + (rng.nextDouble() - 0.5) * 0.10;
            if (state.is(BlockTags.SNOW) || state.is(Blocks.SNOW_BLOCK) || state.is(Blocks.POWDER_SNOW)
                    || state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE)) {
                level.addParticle(ParticleTypes.SNOWFLAKE, wx, gy + 0.10, wz, vx, 0.08 + rng.nextDouble() * 0.14, vz);
            } else {
                level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state),
                        wx, gy + 0.12, wz, vx, 0.10 + rng.nextDouble() * 0.16, vz);
            }
            if (rng.nextInt(3) == 0) break;
        }
    }

    // ---------------------------------------------------------------------------------------
    // Rendering: one continuous volume raymarched by the angel_wash core shader
    // ---------------------------------------------------------------------------------------

    @SubscribeEvent
    public static void onRenderStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_WEATHER) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        if (world != level) { reset(); world = level; }
        if (ENGINE.totalDust() < 0.004) return;
        var washShader = AngelWashShader.get();
        if (washShader == null) return;

        ensureVolumeTexture();
        double half = ENGINE.extent() * 0.5 - 0.12;
        double gMin = ENGINE.minGround();
        double gMax = ENGINE.maxGround();
        if (Double.isNaN(gMin) || Double.isNaN(gMax)) return;
        double minX = ENGINE.centerX() - half, maxX = ENGINE.centerX() + half;
        double minZ = ENGINE.centerZ() - half, maxZ = ENGINE.centerZ() + half;
        double minY = gMin - 0.12;
        double maxY = Math.max(minY + 1.8, Math.min(gMax + 1.8, minY + 3.1));
        double sx = maxX - minX, sy = maxY - minY, sz = maxZ - minZ;

        Vec3 eye = event.getCamera().getPosition();
        float partial = event.getPartialTick();
        float timeSec = (float) ((level.getGameTime() + partial) / 20.0);
        Vector3f forward3 = event.getCamera().getLookVector();
        Vector3f left = event.getCamera().getLeftVector(), up3 = event.getCamera().getUpVector();
        Vec3 forward = new Vec3(forward3.x, forward3.y, forward3.z);
        Vec3 right = new Vec3(-left.x, -left.y, -left.z);
        Vec3 up = new Vec3(up3.x, up3.y, up3.z);
        Matrix4f proj = event.getProjectionMatrix();

        fillVolumeTexture(minX, minY, minZ, maxX, maxY, maxZ, timeSec);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(true);
        RenderSystem.disableCull();
        var previousShader = RenderSystem.getShader();
        RenderSystem.setShader(() -> washShader);
        RenderSystem.setShaderTexture(0, volTex.getId());
        RenderSystem.activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        RenderSystem.bindTexture(volTex.getId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        washShader.apply();
        washShader.safeGetUniform("ProjMat").set(proj);
        washShader.safeGetUniform("InvProjMat").set(new Matrix4f(proj).invert());
        washShader.safeGetUniform("CamForward").set((float) forward.x, (float) forward.y, (float) forward.z, 0f);
        washShader.safeGetUniform("CamRight").set((float) right.x, (float) right.y, (float) right.z, 0f);
        washShader.safeGetUniform("CamUp").set((float) up.x, (float) up.y, (float) up.z, 0f);
        washShader.safeGetUniform("WashMin").set(
                (float) (minX - eye.x), (float) (minY - eye.y), (float) (minZ - eye.z), 0f);
        washShader.safeGetUniform("WashMax").set(
                (float) (maxX - eye.x), (float) (maxY - eye.y), (float) (maxZ - eye.z), 2.15f);
        washShader.safeGetUniform("WashParams").set(timeSec, 1.0f, 0f, 0f);
        int rgb = ENGINE.averageColor();
        washShader.safeGetUniform("WashColor").set(
                (rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f, 1f);

        BufferBuilder b = Tesselator.getInstance().getBuilder();
        b.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX);
        b.vertex(-1, -1, 0).uv(0, 0).endVertex();
        b.vertex(1, -1, 0).uv(1, 0).endVertex();
        b.vertex(1, 1, 0).uv(1, 1).endVertex();
        b.vertex(-1, 1, 0).uv(0, 1).endVertex();
        Tesselator.getInstance().end();
        washShader.clear();
        RenderSystem.setShader(() -> previousShader);
        RenderSystem.disableBlend();
        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.defaultBlendFunc();
    }

    private static void ensureVolumeTexture() {
        if (volTex != null) return;
        volImage = new NativeImage(NativeImage.Format.RGBA, VOL_ATLAS_W, VOL_ATLAS_H, false);
        volImage.fillRect(0, 0, VOL_ATLAS_W, VOL_ATLAS_H, 0xFF808000);
        volTex = new DynamicTexture(volImage);
        volTex.setFilter(true, false);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE);
    }

    private static void fillVolumeTexture(double minX, double minY, double minZ,
                                          double maxX, double maxY, double maxZ, float timeSec) {
        double sx = maxX - minX, sy = maxY - minY, sz = maxZ - minZ;
        double invX = 1.0 / (VOL_NX - 1), invY = 1.0 / (VOL_NY - 1), invZ = 1.0 / (VOL_NZ - 1);
        for (int iz = 0; iz < VOL_NZ; iz++) {
            double wz = minZ + sz * iz * invZ;
            for (int ix = 0; ix < VOL_NX; ix++) {
                double wx = minX + sx * ix * invX;
                int p = ix + iz * VOL_NX;
                XZ_DENS[p] = ENGINE.sampleDensity(wx, wz);
                XZ_GROUND[p] = ENGINE.sampleGround(wx, wz);
                XZ_SPEED[p] = ENGINE.sampleSpeed(wx, wz);
            }
        }
        double t = timeSec;
        for (int iz = 0; iz < VOL_NZ; iz++) {
            int slice = iz * VOL_NX * VOL_NY;
            for (int iy = 0; iy < VOL_NY; iy++) {
                int row = slice + iy * VOL_NX;
                double wy = minY + sy * iy * invY;
                for (int ix = 0; ix < VOL_NX; ix++) {
                    int pi = ix + iz * VOL_NX;
                    float dens = XZ_DENS[pi];
                    float gy = XZ_GROUND[pi];
                    int idx = row + ix;
                    if (dens < 0.010f || Float.isNaN(gy)) {
                        VOL_PIXELS[idx] = (255 << 24) | (190 << 16) | (128 << 8);
                        continue;
                    }
                    double wx = minX + sx * ix * invX;
                    double wz = minZ + sz * iz * invZ;
                    double h = wy - gy;
                    if (h < -0.02 || h > 1.75) {
                        VOL_PIXELS[idx] = (255 << 24) | (190 << 16) | (128 << 8);
                        continue;
                    }
                    double spd = XZ_SPEED[pi];
                    double norm = Mth.clamp((spd - 0.22) / 2.0, 0, 1);
                    double thick = 0.24 + 0.20 * norm;
                    double groundLayer = Math.exp(-Math.max(0, h) / thick) * smooth(Mth.clamp((h + 0.02) / 0.12, 0, 1));
                    double centre = 0.42 + 0.34 * norm;
                    double sigma = 0.24 + 0.16 * norm;
                    double lifted = 0.24 * norm * Math.exp(-Math.pow((h - centre) / sigma, 2));
                    double profile = groundLayer + lifted;
                    double n = fbm3(wx * 1.08 + t * 0.14, wy * 2.35 - t * 0.26, wz * 1.08 - t * 0.09);
                    double clump = 0.05 + 1.32 * smooth((n - 0.32) / 0.38);
                    double d = dens * 1.05 * profile * clump;
                    if (d < 0.010) {
                        VOL_PIXELS[idx] = (255 << 24) | (190 << 16) | (128 << 8);
                        continue;
                    }
                    int r = Mth.clamp((int) (d * 1.22 * 255.0), 0, 255);
                    int g = Mth.clamp((int) (n * 255.0), 0, 255);
                    VOL_PIXELS[idx] = (255 << 24) | (190 << 16) | (g << 8) | r;
                }
            }
        }
        for (int iz = 0; iz < VOL_NZ; iz++) {
            int ox = (iz % VOL_COLS) * VOL_NX;
            int oy = (iz / VOL_COLS) * VOL_NY;
            int sliceBase = iz * VOL_NX * VOL_NY;
            for (int iy = 0; iy < VOL_NY; iy++) {
                int py = oy + iy;
                for (int ix = 0; ix < VOL_NX; ix++) {
                    volImage.setPixelRGBA(ox + ix, py, VOL_PIXELS[sliceBase + iy * VOL_NX + ix]);
                }
            }
        }
        volTex.upload();
    }

    // ---------------------------------------------------------------------------------------
    // Small helpers
    // ---------------------------------------------------------------------------------------

    private static double smooth(double x) {
        double c = Mth.clamp(x, 0, 1);
        return c * c * (3 - 2 * c);
    }

    private static double fbm3(double x, double y, double z) {
        double a = noise3(x, y, z);
        double b = noise3(x * 1.93 + 13.1, y * 3.05 + 5.7, z * 1.93 + 4.3);
        return Mth.clamp(0.64 * a + 0.36 * b, 0, 1);
    }

    private static double noise3(double x, double y, double z) {
        int xi = Mth.floor(x), yi = Mth.floor(y), zi = Mth.floor(z);
        double tx = x - xi, ty = y - yi, tz = z - zi;
        tx = tx * tx * (3 - 2 * tx);
        ty = ty * ty * (3 - 2 * ty);
        tz = tz * tz * (3 - 2 * tz);
        double c000 = hash3(xi, yi, zi), c100 = hash3(xi + 1, yi, zi);
        double c010 = hash3(xi, yi + 1, zi), c110 = hash3(xi + 1, yi + 1, zi);
        double c001 = hash3(xi, yi, zi + 1), c101 = hash3(xi + 1, yi, zi + 1);
        double c011 = hash3(xi, yi + 1, zi + 1), c111 = hash3(xi + 1, yi + 1, zi + 1);
        double x00 = c000 + (c100 - c000) * tx;
        double x10 = c010 + (c110 - c010) * tx;
        double x01 = c001 + (c101 - c001) * tx;
        double x11 = c011 + (c111 - c011) * tx;
        double y0 = x00 + (x10 - x00) * ty;
        double y1 = x01 + (x11 - x01) * ty;
        return y0 + (y1 - y0) * tz;
    }

    private static double hash3(int x, int y, int z) {
        int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0xFFFFFF) / 16777216.0;
    }
}