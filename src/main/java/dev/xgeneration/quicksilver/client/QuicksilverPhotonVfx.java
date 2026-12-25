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
 * Weather2-inspired volumetric cloud-puff billboard tornadoes + Photon ribbons for Quicksilver:
 * - Skill 2 Tornado: ~260 large, soft-edged, individually spinning, depth-sorted cloud/dust puff billboards
 *   layered into 4 Weather2 storm zones (ground debris collar, dense core funnel, outer mist sheath, upper wall cloud)
 *   with randomized radial/angular scatter so it looks like a real churning natural storm (never a rigid cone!).
 * - Right-Click Cyclone: ~90 fast-swirling translucent mist-puff billboards jetting forward from spinning hands.
 * - Skill 3 Bullet Time & Gear 2+ Wall-Run: Photon BeamEmitter ribbons.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPhotonVfx {
    private static final ResourceLocation CLOUD_PUFF = XGeneration.id("textures/vfx/quicksilver_cloud_puff.png");
    private static final ResourceLocation WIND_MIST = XGeneration.id("textures/vfx/quicksilver_wind_mist.png");
    private static final ResourceLocation WHITE_BEAM = XGeneration.id("textures/vfx/quicksilver_white_beam.png");

    private static final int BT_RING_SEGS = 24;
    private static final int WALL_STRANDS = 2;
    private static final int LIGHT_STORM = LightTexture.pack(10, 12);

    private static ClientLevel lastLevel;
    private static final List<BeamEmitter> BT_RING_BEAMS = new ArrayList<>();
    private static final List<BeamEmitter> WALL_BEAMS = new ArrayList<>();
    private static final Map<Integer, TornadoRig> TORNADO_RIGS = new HashMap<>();
    private static final List<Puff> CONE_PUFFS = initConePuffs();

    /** Pre-seeded puff template for zero per-frame allocations & organic Weather2 scatter. */
    private record Puff(int layer, double hFrac, double baseAngle, double radialJitter, double speedMul,
                        float size, float spinSpeed, float baseRoll, float r, float g, float b, float alpha) {}

    /** Sortable render-frame billboard instance. */
    private record Billboard(double x, double y, double z, double distSq, float halfSize, float roll,
                             float r, float g, float b, float a) {}

    private static final class TornadoRig {
        Vec3 center;
        int ticksLeft;
        final List<Puff> puffs;
        TornadoRig(int seed, Vec3 center, int ticksLeft) {
            this.center = center;
            this.ticksLeft = ticksLeft;
            this.puffs = initTornadoPuffs(seed);
        }
    }

    private QuicksilverPhotonVfx() {}

    /** Builds Weather2's 4-zone volumetric cloud puff distribution (260 billowing puffs per tornado). */
    private static List<Puff> initTornadoPuffs(int seed) {
        Random rng = new Random(seed * 31337L + 7);
        List<Puff> list = new ArrayList<>(260);
        // Zone 0: Ground debris / churning dust collar (55 puffs, y = 0..3.4)
        for (int i = 0; i < 55; i++) {
            float tone = 0.42f + rng.nextFloat() * 0.16f;
            list.add(new Puff(0, rng.nextDouble(), rng.nextDouble() * Math.PI * 2.0,
                    0.75 + rng.nextDouble() * 0.65, 0.85 + rng.nextDouble() * 0.45,
                    1.25f + rng.nextFloat() * 1.15f, (rng.nextBoolean() ? 1f : -1f) * (0.14f + rng.nextFloat() * 0.12f),
                    rng.nextFloat() * 6.28f, tone * 1.06f, tone * 1.01f, tone * 0.93f, 0.56f + rng.nextFloat() * 0.22f));
        }
        // Zone 1: Dense core funnel column (115 puffs, y = 0.4..15.2)
        for (int i = 0; i < 115; i++) {
            double h = rng.nextDouble();
            float tone = (float) (0.46 + 0.18 * (1.0 - h * 0.4) + rng.nextDouble() * 0.12);
            list.add(new Puff(1, h, rng.nextDouble() * Math.PI * 2.0,
                    0.65 + rng.nextDouble() * 0.65, 0.80 + rng.nextDouble() * 0.45,
                    (float) (1.15 + h * 1.85 + rng.nextDouble() * 0.65),
                    (rng.nextBoolean() ? 1f : -1f) * (0.10f + rng.nextFloat() * 0.10f),
                    rng.nextFloat() * 6.28f, tone * 0.96f, tone * 0.99f, tone * 1.04f, 0.62f + rng.nextFloat() * 0.22f));
        }
        // Zone 2: Outer wispy condensation sheath (50 puffs, y = 1.2..15.8)
        for (int i = 0; i < 50; i++) {
            double h = rng.nextDouble();
            float tone = 0.68f + rng.nextFloat() * 0.18f;
            list.add(new Puff(2, h, rng.nextDouble() * Math.PI * 2.0,
                    0.95 + rng.nextDouble() * 0.55, 0.55 + rng.nextDouble() * 0.35,
                    (float) (1.55 + h * 1.95 + rng.nextDouble() * 0.70),
                    (rng.nextBoolean() ? 1f : -1f) * (0.07f + rng.nextFloat() * 0.08f),
                    rng.nextFloat() * 6.28f, tone * 0.97f, tone, tone * 1.04f, 0.30f + rng.nextFloat() * 0.18f));
        }
        // Zone 3: Upper dark wall cloud / storm collar (40 massive puffs, y = 12.2..17.5)
        for (int i = 0; i < 40; i++) {
            float tone = 0.34f + rng.nextFloat() * 0.14f;
            list.add(new Puff(3, rng.nextDouble(), rng.nextDouble() * Math.PI * 2.0,
                    0.60 + rng.nextDouble() * 0.80, 0.28 + rng.nextDouble() * 0.22,
                    2.6f + rng.nextFloat() * 2.1f, (rng.nextBoolean() ? 1f : -1f) * (0.04f + rng.nextFloat() * 0.04f),
                    rng.nextFloat() * 6.28f, tone * 0.94f, tone * 0.98f, tone * 1.05f, 0.65f + rng.nextFloat() * 0.20f));
        }
        return list;
    }

    /** Builds 90 swirling air/mist puffs for the Right-Click Arm-Spin Cyclone. */
    private static List<Puff> initConePuffs() {
        Random rng = new Random(90210L);
        List<Puff> list = new ArrayList<>(90);
        for (int i = 0; i < 90; i++) {
            float tone = 0.72f + rng.nextFloat() * 0.20f;
            list.add(new Puff(0, rng.nextDouble(), rng.nextDouble() * Math.PI * 2.0,
                    0.55 + rng.nextDouble() * 0.75, 0.85 + rng.nextDouble() * 0.45,
                    0.52f + rng.nextFloat() * 0.65f, (rng.nextBoolean() ? 1f : -1f) * (0.18f + rng.nextFloat() * 0.14f),
                    rng.nextFloat() * 6.28f, tone * 0.97f, tone, tone * 1.03f, 0.28f + rng.nextFloat() * 0.20f));
        }
        return list;
    }

    public static void syncTornado(int id, double x, double y, double z, int ticksLeft) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (ticksLeft <= 0) { TORNADO_RIGS.remove(id); return; }
        TornadoRig rig = TORNADO_RIGS.get(id);
        if (rig == null) {
            TORNADO_RIGS.put(id, new TornadoRig(id, new Vec3(x, y, z), ticksLeft));
        } else {
            rig.center = new Vec3(x, y, z);
            rig.ticksLeft = ticksLeft;
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) { clearAll(); return; }
        if (mc.level != lastLevel) { clearAll(); lastLevel = mc.level; }
        int pid = mc.player.getId();

        togglePool(QuicksilverPowersClient.isBulletTimeActive(), BT_RING_BEAMS, () -> spawnBulletTimeRing(mc.level, pid));
        togglePool(QuicksilverPowersClient.isWallRunning(mc.player), WALL_BEAMS, () -> spawnWallBeams(mc.level, pid));

        Iterator<Map.Entry<Integer, TornadoRig>> it = TORNADO_RIGS.entrySet().iterator();
        while (it.hasNext()) {
            if (--it.next().getValue().ticksLeft <= 0) it.remove();
        }
    }

    /** Renders Weather2-style back-to-front depth-sorted volumetric cloud-puff billboards. */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        boolean renderCone = QuicksilverPowersClient.isArmVortexing(mc.player);
        if (!renderCone && TORNADO_RIGS.isEmpty()) return;

        float pt = e.getPartialTick();
        double time = mc.level.getGameTime() + pt;
        Camera cam = mc.gameRenderer.getMainCamera();
        Vec3 camPos = cam.getPosition();
        var camLeft = cam.getLeftVector();
        var camUp = cam.getUpVector();
        var camLook = cam.getLookVector();
        Vec3 cRight = new Vec3(-camLeft.x(), -camLeft.y(), -camLeft.z());
        Vec3 cUp = new Vec3(camUp.x(), camUp.y(), camUp.z());

        List<Billboard> billboards = new ArrayList<>(320);

        // 1. Collect Skill 2 Weather2-style Tornado Puffs
        for (TornadoRig rig : TORNADO_RIGS.values()) {
            if (rig.ticksLeft <= 0) continue;
            float fade = Mth.clamp(rig.ticksLeft / 12.0f, 0f, 1f);
            Vec3 c = rig.center;
            for (Puff pf : rig.puffs) {
                double h = (pf.hFrac + time * (pf.layer == 3 ? 0.004 : 0.016) * pf.speedMul) % 1.0;
                double y, r;
                if (pf.layer == 0) { // Ground debris/dust collar
                    y = 0.25 + h * 3.4;
                    r = (2.8 - h * 1.3) * pf.radialJitter;
                } else if (pf.layer == 1) { // Dense core funnel
                    y = 0.4 + h * 15.0;
                    r = (0.45 + Math.pow(h, 1.50) * 3.55) * pf.radialJitter;
                } else if (pf.layer == 2) { // Outer condensation sheath
                    y = 1.0 + h * 15.0;
                    r = (1.15 + Math.pow(h, 1.45) * 4.65) * pf.radialJitter;
                } else { // Upper storm wall cloud
                    y = 12.6 + h * 4.8;
                    r = (2.6 + h * 5.2) * pf.radialJitter;
                }
                // Organic funnel S-bend sway
                double bendT = Mth.clamp(y / 16.0, 0.0, 1.0);
                double sx = Math.sin(y * 0.24 + time * 0.055) * 0.75 * bendT;
                double sz = Math.cos(y * 0.21 + time * 0.048) * 0.75 * bendT;
                double ang = pf.baseAngle + time * (pf.layer == 3 ? 0.09 : 0.34) * pf.speedMul + y * 0.22;
                double px = c.x + sx + Math.cos(ang) * r;
                double py = c.y + y;
                double pz = c.z + sz + Math.sin(ang) * r;

                float env = (pf.layer == 3) ? (float) Math.sin(h * Math.PI)
                        : (float) (Mth.clamp(h / 0.14, 0.0, 1.0) * Mth.clamp((1.0 - h) / 0.18, 0.0, 1.0));
                float a = pf.alpha * env * fade;
                if (a < 0.02f) continue;

                // Subtle directional storm lighting across the funnel
                float shade = 0.78f + 0.22f * (float) Math.cos(ang - 0.8);
                double distSq = camPos.distanceToSqr(px, py, pz);
                billboards.add(new Billboard(px, py, pz, distSq, pf.size * (0.75f + 0.25f * fade),
                        (float) (pf.baseRoll + time * pf.spinSpeed),
                        pf.r * shade, pf.g * shade, pf.b * shade, a));
            }
        }

        // 2. Collect Right-Click Arm-Spin Cyclone Swirling Mist Puffs
        if (renderCone) {
            AbstractClientPlayer p = mc.player;
            Vec3 origin = p.getEyePosition(pt).add(0.0, -0.26, 0.0);
            Vec3 look = p.getViewVector(pt).normalize();
            Vec3 right = look.cross(new Vec3(0, 1, 0));
            right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
            Vec3 up = right.cross(look).normalize();

            for (Puff pf : CONE_PUFFS) {
                double t = (pf.hFrac + time * 0.075 * pf.speedMul) % 1.0;
                double dist = 0.65 + t * 8.2;
                double rad = (0.20 + t * 1.95) * pf.radialJitter;
                double ang = pf.baseAngle + time * 0.55 * pf.speedMul + t * 7.5;
                Vec3 pos = origin.add(look.scale(dist))
                        .add(right.scale(Math.cos(ang) * rad))
                        .add(up.scale(Math.sin(ang) * rad));
                float a = pf.alpha * (float) Math.sin(t * Math.PI);
                if (a < 0.02f) continue;
                float size = pf.size * (0.55f + (float) t * 1.45f);
                billboards.add(new Billboard(pos.x, pos.y, pos.z, camPos.distanceToSqr(pos), size,
                        (float) (pf.baseRoll + time * pf.spinSpeed), pf.r, pf.g, pf.b, a));
            }
        }

        if (billboards.isEmpty()) return;

        // Sort strictly back-to-front for seamless fluffy volumetric alpha compositing
        billboards.sort(Comparator.comparingDouble(Billboard::distSq).reversed());

        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(RenderType.entityTranslucent(CLOUD_PUFF));

        pose.pushPose();
        pose.translate(-camPos.x, -camPos.y, -camPos.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();
        float nx = -camLook.x(), ny = -camLook.y(), nz = -camLook.z();

        for (Billboard b : billboards) {
            float cos = Mth.cos(b.roll), sin = Mth.sin(b.roll);
            double rx = (cRight.x * cos + cUp.x * sin) * b.halfSize;
            double ry = (cRight.y * cos + cUp.y * sin) * b.halfSize;
            double rz = (cRight.z * cos + cUp.z * sin) * b.halfSize;
            double ux = (-cRight.x * sin + cUp.x * cos) * b.halfSize;
            double uy = (-cRight.y * sin + cUp.y * cos) * b.halfSize;
            double uz = (-cRight.z * sin + cUp.z * cos) * b.halfSize;

            vc.vertex(mat, (float) (b.x - rx - ux), (float) (b.y - ry - uy), (float) (b.z - rz - uz))
                    .color(b.r, b.g, b.b, b.a).uv(0f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, (float) (b.x + rx - ux), (float) (b.y + ry - uy), (float) (b.z + rz - uz))
                    .color(b.r, b.g, b.b, b.a).uv(1f, 1f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, (float) (b.x + rx + ux), (float) (b.y + ry + uy), (float) (b.z + rz + uz))
                    .color(b.r, b.g, b.b, b.a).uv(1f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(norm, nx, ny, nz).endVertex();
            vc.vertex(mat, (float) (b.x - rx + ux), (float) (b.y - ry + uy), (float) (b.z - rz + uz))
                    .color(b.r, b.g, b.b, b.a).uv(0f, 0f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(norm, nx, ny, nz).endVertex();
        }

        pose.popPose();
        buffers.endBatch(RenderType.entityTranslucent(CLOUD_PUFF));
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

    private static void spawnWallBeams(ClientLevel level, int playerId) {
        for (int s = 0; s < WALL_STRANDS; s++) {
            BeamEmitter beam = createMistRibbon(0.14f);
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
            WALL_BEAMS.add(beam);
        }
    }

    private static BeamEmitter createMistRibbon(float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(1.6f));
        cfg.setColor(new Color(0x88C4CCD6));
        cfg.lights.setEnable(false);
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

    private static void clearAll() {
        destroyBeams(BT_RING_BEAMS);
        destroyBeams(WALL_BEAMS);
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
