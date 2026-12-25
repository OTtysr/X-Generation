package dev.xgeneration.quicksilver.client;

import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamConfig;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Clean, bright, airy natural whirlwind VFX + Photon wind streamlines for Quicksilver:
 * - Skill 2 Tornado: slender twisting translucent white-silver mist funnel (Gaussian wisps, zero bubble rims,
 *   zero black soot, no bloated mushroom cap) wrapped by 8 crisp fast-spiraling Photon white wind streamlines.
 * - Right-Click Cyclone: soft translucent white air-mist puffs + 4 sleek Photon wind streamlines blasting ahead.
 * - Skill 3 Bullet Time & Gear 2+ Wall-Run: Photon BeamEmitter ribbons.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPhotonVfx {
    private static final ResourceLocation CLOUD_PUFF = XGeneration.id("textures/vfx/quicksilver_cloud_puff.png");
    private static final ResourceLocation WIND_MIST = XGeneration.id("textures/vfx/quicksilver_wind_mist.png");
    private static final ResourceLocation WHITE_BEAM = XGeneration.id("textures/vfx/quicksilver_white_beam.png");

    private static final int BT_RING_SEGS = 24;
    private static final int WALL_STRANDS = 2;
    private static final int TORNADO_STREAMS = 4, TORNADO_STREAM_SEGS = 30;
    private static final int CONE_STREAMS = 3, CONE_STREAM_SEGS = 22; // per hand -> 6 total for twin Flash funnels

    private static ClientLevel lastLevel;
    private static final List<BeamEmitter> BT_RING_BEAMS = new ArrayList<>();
    // Per-player Photon beam pools (entity id -> beams) so OTHER players' wall-run streams & right-click twin funnels are visible too
    private static final Map<Integer, List<BeamEmitter>> WALL_BEAMS = new HashMap<>();
    private static final Map<Integer, List<BeamEmitter>> CONE_BEAMS = new HashMap<>();
    private static final Map<Integer, TornadoRig> TORNADO_RIGS = new HashMap<>();
    private static final List<Puff> CONE_PUFFS = initConePuffs();

    private record Puff(int layer, double hFrac, double baseAngle, double radialJitter, double speedMul,
                        float size, float spinSpeed, float baseRoll, float r, float g, float b, float alpha) {}

    private record Billboard(double x, double y, double z, double distSq, float halfSize, float roll,
                             float r, float g, float b, float a) {}

    private static final class TornadoRig {
        Vec3 center;
        int ticksLeft;
        float targetScale, scale;
        final List<Puff> puffs;
        final List<BeamEmitter> streams = new ArrayList<>();
        TornadoRig(int seed, Vec3 center, int ticksLeft, float scale) {
            this.center = center;
            this.ticksLeft = ticksLeft;
            this.targetScale = this.scale = scale;
            this.puffs = initTornadoPuffs(seed);
        }
    }

    private QuicksilverPhotonVfx() {}

    /** Builds a dense, continuous, bright natural tornado cloud funnel (320 overlapping Gaussian mist puffs). */
    private static List<Puff> initTornadoPuffs(int seed) {
        Random rng = new Random(seed * 31337L + 7);
        List<Puff> list = new ArrayList<>(320);
        // Layer 0: Dense swirling ground dust & mist base (55 puffs, y = 0..2.8)
        for (int i = 0; i < 55; i++) {
            double h = rng.nextDouble();
            float tone = 0.84f + rng.nextFloat() * 0.12f;
            list.add(new Puff(0, h, rng.nextDouble() * Math.PI * 2.0,
                    0.55 + rng.nextDouble() * 0.65, 0.90 + rng.nextDouble() * 0.45,
                    1.15f + rng.nextFloat() * 0.85f, (rng.nextBoolean() ? 1f : -1f) * 0.18f,
                    rng.nextFloat() * 6.28f, tone, tone * 0.98f, tone * 0.94f, 0.28f + rng.nextFloat() * 0.14f));
        }
        // Layer 1: Continuous dense cloud-white inner funnel column (185 puffs, y = 0.2..14.8)
        for (int i = 0; i < 185; i++) {
            double h = (i + rng.nextDouble()) / 185.0; // stratified height -> ZERO sparse gaps anywhere!
            float tone = (float) (0.85 + 0.13 * (1.0 - h * 0.35) + rng.nextDouble() * 0.04);
            list.add(new Puff(1, h, rng.nextDouble() * Math.PI * 2.0,
                    0.30 + rng.nextDouble() * 0.68, 0.85 + rng.nextDouble() * 0.40,
                    (float) (1.15 + h * 1.65 + rng.nextDouble() * 0.50),
                    (rng.nextBoolean() ? 1f : -1f) * 0.14f,
                    rng.nextFloat() * 6.28f, tone * 0.96f, tone * 0.98f, tone, 0.28f + rng.nextFloat() * 0.16f));
        }
        // Layer 2: Soft billowing outer cloud sheath (80 puffs, y = 0.6..15.2)
        for (int i = 0; i < 80; i++) {
            double h = (i + rng.nextDouble()) / 80.0;
            float tone = 0.93f + rng.nextFloat() * 0.07f;
            list.add(new Puff(2, h, rng.nextDouble() * Math.PI * 2.0,
                    0.75 + rng.nextDouble() * 0.50, 0.65 + rng.nextDouble() * 0.35,
                    (float) (1.35 + h * 1.85 + rng.nextDouble() * 0.55),
                    (rng.nextBoolean() ? 1f : -1f) * 0.10f,
                    rng.nextFloat() * 6.28f, tone * 0.97f, tone * 0.99f, tone, 0.15f + rng.nextFloat() * 0.10f));
        }
        return list;
    }

    /** Flash-style twin long hand-funnels: 90 puffs per hand (layer 0 = left hand, layer 1 = right hand). */
    private static List<Puff> initConePuffs() {
        Random rng = new Random(90210L);
        List<Puff> list = new ArrayList<>(180);
        for (int hand = 0; hand < 2; hand++) {
            for (int i = 0; i < 90; i++) {
                double h = (i + rng.nextDouble()) / 90.0;
                float tone = 0.91f + rng.nextFloat() * 0.09f;
                list.add(new Puff(hand, h, rng.nextDouble() * Math.PI * 2.0,
                        0.32 + rng.nextDouble() * 0.65, 0.85 + rng.nextDouble() * 0.45,
                        0.45f + (float) h * 0.72f + rng.nextFloat() * 0.25f,
                        (hand == 0 ? 1f : -1f) * 0.24f,
                        rng.nextFloat() * 6.28f, tone * 0.97f, tone * 0.99f, tone, 0.22f + rng.nextFloat() * 0.13f));
            }
        }
        return list;
    }

    public static void syncTornado(int id, double x, double y, double z, int ticksLeft, float scale) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (ticksLeft <= 0) { removeTornado(id); return; }
        float sc = Mth.clamp(scale, 0.5f, 2.5f);
        TornadoRig rig = TORNADO_RIGS.get(id);
        if (rig == null) {
            rig = new TornadoRig(id, new Vec3(x, y, z), ticksLeft, sc);
            TORNADO_RIGS.put(id, rig);
            spawnTornadoStreams(mc.level, id, rig);
        } else {
            rig.center = new Vec3(x, y, z);
            rig.ticksLeft = ticksLeft;
            rig.targetScale = sc;
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) { clearAll(); return; }
        if (mc.level != lastLevel) { clearAll(); lastLevel = mc.level; }

        // Every player (local + remote) with an active state gets their own Photon wind ribbons
        for (AbstractClientPlayer pl : mc.level.players()) {
            int id = pl.getId();
            if (QuicksilverPowersClient.isArmVortexing(pl) && !CONE_BEAMS.containsKey(id)) {
                CONE_BEAMS.put(id, spawnConeStreams(mc.level, id));
            }
            if (QuicksilverPowersClient.isWallRunning(pl) && !WALL_BEAMS.containsKey(id)) {
                WALL_BEAMS.put(id, spawnWallBeams(mc.level, id));
            }
        }
        prunePools(mc.level, CONE_BEAMS, true);
        prunePools(mc.level, WALL_BEAMS, false);

        togglePool(QuicksilverPowersClient.isBulletTimeActive(), BT_RING_BEAMS, () -> spawnBulletTimeRing(mc.level, mc.player.getId()));

        Iterator<Map.Entry<Integer, TornadoRig>> it = TORNADO_RIGS.entrySet().iterator();
        while (it.hasNext()) {
            TornadoRig rig = it.next().getValue();
            rig.scale = Mth.lerp(0.18f, rig.scale, rig.targetScale);
            if (--rig.ticksLeft <= 0) { destroyBeams(rig.streams); it.remove(); }
        }
    }

    private static void prunePools(ClientLevel level, Map<Integer, List<BeamEmitter>> pools, boolean armVortex) {
        Iterator<Map.Entry<Integer, List<BeamEmitter>>> it = pools.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, List<BeamEmitter>> en = it.next();
            boolean keep = level.getEntity(en.getKey()) instanceof AbstractClientPlayer pl
                    && (armVortex ? QuicksilverPowersClient.isArmVortexing(pl) : QuicksilverPowersClient.isWallRunning(pl));
            if (!keep) {
                destroyBeams(en.getValue());
                it.remove();
            }
        }
    }

    /** Renders bright, airy Gaussian mist wisps (matches MC sky brightness, zero dark smoke!). */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        List<AbstractClientPlayer> vortexers = new ArrayList<>();
        for (AbstractClientPlayer pl : mc.level.players()) {
            if (QuicksilverPowersClient.isArmVortexing(pl)) vortexers.add(pl);
        }
        if (vortexers.isEmpty() && TORNADO_RIGS.isEmpty()) return;

        float pt = e.getPartialTick();
        double time = mc.level.getGameTime() + pt;
        // Scale cloud brightness cleanly with time of day (bright white in daytime, natural moonlit gray at night)
        float skyBright = Mth.clamp(1.0f - mc.level.getSkyDarken() * 0.045f, 0.55f, 1.0f);
        Camera cam = mc.gameRenderer.getMainCamera();
        Vec3 camPos = cam.getPosition();
        var camLeft = cam.getLeftVector();
        var camUp = cam.getUpVector();
        var camLook = cam.getLookVector();
        Vec3 cRight = new Vec3(-camLeft.x(), -camLeft.y(), -camLeft.z());
        Vec3 cUp = new Vec3(camUp.x(), camUp.y(), camUp.z());

        List<Billboard> billboards = new ArrayList<>(240);

        for (TornadoRig rig : TORNADO_RIGS.values()) {
            if (rig.ticksLeft <= 0) continue;
            float fade = Mth.clamp(rig.ticksLeft / 12.0f, 0f, 1f);
            float sc = rig.scale;
            Vec3 c = rig.center;
            for (Puff pf : rig.puffs) {
                double h = (pf.hFrac + time * 0.022 * pf.speedMul) % 1.0;
                double y, r;
                if (pf.layer == 0) {
                    y = (0.2 + h * 2.5) * sc;
                    r = (2.1 - h * 1.1) * pf.radialJitter * sc;
                } else if (pf.layer == 1) {
                    y = (0.3 + h * 13.8) * sc;
                    r = (0.42 + Math.pow(h, 1.45) * 2.35) * pf.radialJitter * sc;
                } else {
                    y = (0.7 + h * 14.0) * sc;
                    r = (0.85 + Math.pow(h, 1.40) * 3.10) * pf.radialJitter * sc;
                }
                double bendT = Mth.clamp(h, 0.0, 1.0);
                double sx = Math.sin(h * 3.6 + time * 0.065) * 0.55 * sc * bendT;
                double sz = Math.cos(h * 3.2 + time * 0.058) * 0.55 * sc * bendT;
                double ang = pf.baseAngle + time * 0.44 * pf.speedMul + h * 3.9;
                double px = c.x + sx + Math.cos(ang) * r;
                double py = c.y + y;
                double pz = c.z + sz + Math.sin(ang) * r;

                float env = (float) (Mth.clamp(h / 0.14, 0.0, 1.0) * Mth.clamp((1.0 - h) / 0.20, 0.0, 1.0));
                float a = pf.alpha * env * fade;
                if (a < 0.015f) continue;

                float shade = 0.78f + 0.22f * (float) Math.cos(ang - 0.9);
                float mul = skyBright * shade;
                billboards.add(new Billboard(px, py, pz, camPos.distanceToSqr(px, py, pz),
                        pf.size * sc * (0.75f + 0.25f * fade), (float) (pf.baseRoll + time * pf.spinSpeed),
                        pf.r * mul, pf.g * mul, pf.b * mul, a));
            }
        }

        // Flash-style Twin Long Hand Tornadoes: every arm-vortexing player (local + remote) blasts two 14-block funnels!
        for (AbstractClientPlayer p : vortexers) {
            Vec3 eye = p.getEyePosition(pt).add(0.0, -0.28, 0.0);
            Vec3 look = p.getViewVector(pt);
            look = look.lengthSqr() < 1e-6 ? new Vec3(0, 0, 1) : look.normalize();
            Vec3 right = look.cross(new Vec3(0, 1, 0));
            right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
            Vec3 up = right.cross(look).normalize();

            for (Puff pf : CONE_PUFFS) {
                double handSign = (pf.layer == 0) ? -1.0 : 1.0; // -1 = left hand, +1 = right hand
                double t = (pf.hFrac + time * 0.068 * pf.speedMul) % 1.0;
                double dist = 0.55 + t * 13.8; // long 14-block Flash twin vortexes
                // Slight outward splay from each shoulder/hand as the twin funnels lengthen
                double lateral = handSign * (0.48 + t * 0.78);
                double rad = (0.14 + Math.pow(t, 1.25) * 1.15) * pf.radialJitter;
                double ang = pf.baseAngle + handSign * (time * 0.65 * pf.speedMul + t * 12.0);
                // Gentle natural whip-sway along each long funnel
                double swayU = Math.sin(t * 5.0 + time * 0.14 + handSign) * 0.22 * t;
                Vec3 axisPt = eye.add(look.scale(dist)).add(right.scale(lateral)).add(up.scale(swayU));
                Vec3 pos = axisPt.add(right.scale(Math.cos(ang) * rad)).add(up.scale(Math.sin(ang) * rad));
                float a = pf.alpha * (float) (Mth.clamp(t / 0.08, 0.0, 1.0) * Mth.clamp((1.0 - t) / 0.18, 0.0, 1.0));
                if (a < 0.015f) continue;
                float shade = 0.80f + 0.20f * (float) Math.sin(ang);
                float mul = skyBright * shade;
                billboards.add(new Billboard(pos.x, pos.y, pos.z, camPos.distanceToSqr(pos),
                        pf.size * (0.55f + (float) t * 1.10f), (float) (pf.baseRoll + time * pf.spinSpeed),
                        pf.r * mul, pf.g * mul, pf.b * mul, a));
            }
        }

        if (billboards.isEmpty()) return;
        billboards.sort(Comparator.comparingDouble(Billboard::distSq).reversed());

        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        // Use beaconBeam translucent shader: ZERO entity directional shadow darkening -> pure luminous cloud-white!
        RenderType rt = RenderType.beaconBeam(CLOUD_PUFF, true);
        VertexConsumer vc = buffers.getBuffer(rt);

        pose.pushPose();
        pose.translate(-camPos.x, -camPos.y, -camPos.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        for (Billboard b : billboards) {
            float cos = Mth.cos(b.roll), sin = Mth.sin(b.roll);
            double rx = (cRight.x * cos + cUp.x * sin) * b.halfSize;
            double ry = (cRight.y * cos + cUp.y * sin) * b.halfSize;
            double rz = (cRight.z * cos + cUp.z * sin) * b.halfSize;
            double ux = (-cRight.x * sin + cUp.x * cos) * b.halfSize;
            double uy = (-cRight.y * sin + cUp.y * cos) * b.halfSize;
            double uz = (-cRight.z * sin + cUp.z * cos) * b.halfSize;

            vc.vertex(mat, (float) (b.x - rx - ux), (float) (b.y - ry - uy), (float) (b.z - rz - uz))
                    .color(b.r, b.g, b.b, b.a).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
            vc.vertex(mat, (float) (b.x + rx - ux), (float) (b.y + ry - uy), (float) (b.z + rz - uz))
                    .color(b.r, b.g, b.b, b.a).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
            vc.vertex(mat, (float) (b.x + rx + ux), (float) (b.y + ry + uy), (float) (b.z + rz + uz))
                    .color(b.r, b.g, b.b, b.a).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
            vc.vertex(mat, (float) (b.x - rx + ux), (float) (b.y - ry + uy), (float) (b.z - rz + uz))
                    .color(b.r, b.g, b.b, b.a).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
        }

        pose.popPose();
        buffers.endBatch(rt);
    }

    /** 8 sleek, thin translucent white Photon wind streamlines spiraling rapidly up the whirlwind. */
    private static void spawnTornadoStreams(ClientLevel level, int tornadoId, TornadoRig rig) {
        for (int s = 0; s < TORNADO_STREAMS; s++) {
            for (int seg = 0; seg < TORNADO_STREAM_SEGS; seg++) {
                BeamEmitter beam = createMistRibbon(0.11f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                beam.emmit(new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        TornadoRig cur = TORNADO_RIGS.get(tornadoId);
                        if (cur == null || cur.ticksLeft <= 0) { hideBeam(obj, beam); return; }
                        double time = level.getGameTime() + pt;
                        double p0 = (double) segment / TORNADO_STREAM_SEGS, p1 = (double) (segment + 1) / TORNADO_STREAM_SEGS;
                        float sc = cur.scale;
                        setSegment(obj, beam, streamPoint(cur.center, sc, time, strand, p0), streamPoint(cur.center, sc, time, strand, p1));
                        double pm = (p0 + p1) * 0.5;
                        float fade = Mth.clamp(cur.ticksLeft / 12.0f, 0f, 1f);
                        w.setNumber((float) ((0.30 + 0.55 * pm) * sc * fade));
                        int alpha = Mth.clamp((int) (85.0 * Math.sin(pm * Math.PI) * fade), 0, 255);
                        c.setNumber((alpha << 24) | 0x00F4F7FA);
                    }
                }, toVec3f(rig.center), null, null);
                rig.streams.add(beam);
            }
        }
    }

    private static Vec3 streamPoint(Vec3 center, float sc, double time, int strand, double p) {
        double h = (0.35 + p * 14.2) * sc;
        double r = (0.65 + Math.pow(p, 1.45) * 3.15 + (strand % 2 == 0 ? 0.0 : 0.35)) * sc;
        double sx = Math.sin(p * 3.6 + time * 0.065) * 0.55 * sc * p;
        double sz = Math.cos(p * 3.2 + time * 0.058) * 0.55 * sc * p;
        double ang = time * 0.68 + p * 5.2 + strand * (Math.PI * 2.0 / TORNADO_STREAMS);
        return new Vec3(center.x + sx + Math.cos(ang) * r, center.y + h, center.z + sz + Math.sin(ang) * r);
    }

    /** Flash-style Twin Long Hand Tornadoes: 3 soft wind ribbons per hand (counter-rotating, 14 blocks long). */
    private static List<BeamEmitter> spawnConeStreams(ClientLevel level, int playerId) {
        List<BeamEmitter> out = new ArrayList<>();
        for (int hand = 0; hand < 2; hand++) {
            final double handSign = (hand == 0) ? -1.0 : 1.0;
            for (int s = 0; s < CONE_STREAMS; s++) {
                for (int seg = 0; seg < CONE_STREAM_SEGS; seg++) {
                    BeamEmitter beam = createMistRibbon(0.18f);
                    Constant w = (Constant) beam.getConfig().getWidth();
                    Color c = (Color) beam.getConfig().getColor();
                    final int strand = s, segment = seg;
                    beam.emmit(new IEffect() {
                        @Override public Level getLevel() { return level; }
                        @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                            if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)
                                    || !QuicksilverPowersClient.isArmVortexing(p)) { hideBeam(obj, beam); return; }
                            Vec3 eye = p.getEyePosition(pt).add(0.0, -0.28, 0.0);
                            Vec3 look = p.getViewVector(pt);
                            look = look.lengthSqr() < 1e-6 ? new Vec3(0, 0, 1) : look.normalize();
                            Vec3 right = look.cross(new Vec3(0, 1, 0));
                            right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
                            Vec3 up = right.cross(look).normalize();
                            double t = (level.getGameTime() + pt) * 0.82;
                            double p0 = (double) segment / CONE_STREAM_SEGS, p1 = (double) (segment + 1) / CONE_STREAM_SEGS;
                            setSegment(obj, beam,
                                    coneStreamPoint(eye, look, right, up, handSign, t, strand, p0),
                                    coneStreamPoint(eye, look, right, up, handSign, t, strand, p1));
                            double pm = (p0 + p1) * 0.5;
                            w.setNumber((float) (0.14 + 0.30 * Math.sin(pm * Math.PI)));
                            c.setNumber((Mth.clamp((int) (82.0 * Math.sin(pm * Math.PI)), 0, 255) << 24) | 0x00F4F8FC);
                        }
                    }, new Vector3f(0, -1000, 0), null, null);
                    out.add(beam);
                }
            }
        }
        return out;
    }

    private static Vec3 coneStreamPoint(Vec3 eye, Vec3 look, Vec3 right, Vec3 up, double handSign, double t, int strand, double p) {
        double dist = 0.55 + p * 13.8;
        double lateral = handSign * (0.48 + p * 0.78);
        double rad = 0.16 + Math.pow(p, 1.25) * 1.20;
        double swayU = Math.sin(p * 5.0 + t * 0.18 + handSign) * 0.22 * p;
        double ang = handSign * (t + p * 7.2) + strand * (Math.PI * 2.0 / CONE_STREAMS);
        return eye.add(look.scale(dist)).add(right.scale(lateral + Math.cos(ang) * rad)).add(up.scale(swayU + Math.sin(ang) * rad));
    }

    private static void togglePool(boolean active, List<BeamEmitter> pool, Runnable spawner) {
        if (active && pool.isEmpty()) spawner.run();
        else if (!active && !pool.isEmpty()) destroyBeams(pool);
    }

    private static void spawnBulletTimeRing(ClientLevel level, int playerId) {
        for (int seg = 0; seg < BT_RING_SEGS; seg++) {
            boolean white = (seg % 2 == 0);
            BeamEmitter beam = createGlowRibbon(0.14f);
            Constant w = (Constant) beam.getConfig().getWidth();
            Color c = (Color) beam.getConfig().getColor();
            final int segment = seg;
            beam.emmit(new IEffect() {
                @Override public Level getLevel() { return level; }
                @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                    if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)
                            || !QuicksilverPowersClient.isBulletTimeActive()) { hideBeam(obj, beam); return; }
                    float alpha01 = QuicksilverPowersClient.bulletTimeAlpha();
                    double r = QuicksilverPowersClient.bulletTimeRadius();
                    Vec3 base = p.getPosition(pt);
                    double spin = (level.getGameTime() + pt) * 0.012;
                    double a0 = spin + (Math.PI * 2.0 * segment) / BT_RING_SEGS;
                    double a1 = spin + (Math.PI * 2.0 * (segment + 1)) / BT_RING_SEGS;
                    setSegment(obj, beam,
                            new Vec3(base.x + Math.cos(a0) * r, base.y + 0.45, base.z + Math.sin(a0) * r),
                            new Vec3(base.x + Math.cos(a1) * r, base.y + 0.45, base.z + Math.sin(a1) * r));
                    w.setNumber(0.16f * alpha01);
                    c.setNumber((Mth.clamp((int) (175 * alpha01), 0, 255) << 24) | (white ? 0x00D8F2FF : 0x007AC8FF));
                }
            }, new Vector3f(0, -1000, 0), null, null);
            BT_RING_BEAMS.add(beam);
        }
    }

    private static List<BeamEmitter> spawnWallBeams(ClientLevel level, int playerId) {
        List<BeamEmitter> out = new ArrayList<>();
        for (int s = 0; s < WALL_STRANDS; s++) {
            BeamEmitter beam = createMistRibbon(0.12f);
            final int side = s == 0 ? -1 : 1;
            beam.emmit(new IEffect() {
                @Override public Level getLevel() { return level; }
                @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                    if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)) { hideBeam(obj, beam); return; }
                    Direction face = QuicksilverPowersClient.wallRunFace(p);
                    if (face == null) { hideBeam(obj, beam); return; }
                    Vec3 pos = p.getPosition(pt);
                    Vec3 n = new Vec3(face.getStepX(), 0, face.getStepZ());
                    Vec3 t = new Vec3(-n.z, 0, n.x);
                    Vec3 head = pos.add(n.scale(0.32)).add(t.scale(side * 0.25)).add(0, 0.45, 0);
                    setSegment(obj, beam, head, head.add(0, -2.4, 0));
                }
            }, new Vector3f(0, -1000, 0), null, null);
            out.add(beam);
        }
        return out;
    }

    private static BeamEmitter createMistRibbon(float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(1.8f));
        cfg.setColor(new Color(0x88F0F4F8));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(false);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(WIND_MIST));
        setNormalAlpha(cfg.material);
        return beam;
    }

    private static BeamEmitter createGlowRibbon(float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(2.0f));
        cfg.setColor(new Color(0xAA90D8FF));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setBloomColor(0xFF4FAEFF);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(WHITE_BEAM));
        setAdditive(cfg.material);
        return beam;
    }

    private static void setNormalAlpha(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static void setAdditive(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static void setSegment(IFXObject obj, BeamEmitter beam, Vec3 a, Vec3 b) {
        obj.updatePos(toVec3f(a));
        beam.getConfig().getEnd().set((float) (b.x - a.x), (float) (b.y - a.y), (float) (b.z - a.z));
    }

    private static void hideBeam(IFXObject obj, BeamEmitter beam) {
        obj.updatePos(new Vector3f(0, -1000, 0));
        beam.getConfig().getEnd().set(0, 0, 0);
    }

    private static void removeTornado(int id) {
        TornadoRig rig = TORNADO_RIGS.remove(id);
        if (rig != null) destroyBeams(rig.streams);
    }

    private static void clearAll() {
        for (List<BeamEmitter> pool : CONE_BEAMS.values()) destroyBeams(pool);
        CONE_BEAMS.clear();
        destroyBeams(BT_RING_BEAMS);
        for (List<BeamEmitter> pool : WALL_BEAMS.values()) destroyBeams(pool);
        WALL_BEAMS.clear();
        for (TornadoRig rig : TORNADO_RIGS.values()) destroyBeams(rig.streams);
        TORNADO_RIGS.clear();
    }

    private static void destroyBeams(List<BeamEmitter> beams) {
        for (BeamEmitter b : beams) {
            if (b != null) try { b.remove(true); } catch (RuntimeException ignored) {}
        }
        beams.clear();
    }

    private static Vector3f toVec3f(Vec3 v) { return new Vector3f((float) v.x, (float) v.y, (float) v.z); }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clearAll(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { clearAll(); }
}
