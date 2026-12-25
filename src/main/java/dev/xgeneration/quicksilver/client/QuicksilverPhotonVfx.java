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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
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
 * Realistic 3D volumetric storm tornadoes + Photon (com.lowdragmc.photon) ribbons for Quicksilver:
 * - Skill 2 Tornado: 4-shell volumetric churning storm-cloud funnel (dense trunk, outer condensation sheath,
 *   ground dust/debris skirt, dark upper storm-cloud anvil) + Photon outer wind-shear ribbons.
 * - Right-Click Cyclone: 2-shell horizontal 3D volumetric swirling wind funnel blasting from hands.
 * - Skill 3 Bullet Time: 24-segment Photon horizon ring (caster-only).
 * - Gear 2+ Wall-Running: Photon vertical wall-slipstream ribbons.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPhotonVfx {
    private static final ResourceLocation TORNADO_CLOUD = XGeneration.id("textures/vfx/quicksilver_tornado_cloud.png");
    private static final ResourceLocation WIND_MIST = XGeneration.id("textures/vfx/quicksilver_wind_mist.png");
    private static final ResourceLocation WHITE_BEAM = XGeneration.id("textures/vfx/quicksilver_white_beam.png");

    private static final int BT_RING_SEGS = 24;
    private static final int WALL_STRANDS = 2;
    private static final int TORNADO_SHEAR_STRANDS = 4, TORNADO_SHEAR_SEGS = 10;
    private static final int RADIAL_SIDES = 20;
    private static final int LIGHT_STORM = LightTexture.pack(11, 13);

    private static ClientLevel lastLevel;
    private static final List<BeamEmitter> BT_RING_BEAMS = new ArrayList<>();
    private static final List<BeamEmitter> WALL_BEAMS = new ArrayList<>();
    private static final Map<Integer, TornadoRig> TORNADO_RIGS = new HashMap<>();

    private static final class TornadoRig {
        Vec3 center;
        int ticksLeft;
        final List<BeamEmitter> shearBeams = new ArrayList<>();
        TornadoRig(Vec3 center, int ticksLeft) { this.center = center; this.ticksLeft = ticksLeft; }
    }

    private QuicksilverPhotonVfx() {}

    public static void syncTornado(int id, double x, double y, double z, int ticksLeft) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (ticksLeft <= 0) { removeTornado(id); return; }
        TornadoRig rig = TORNADO_RIGS.get(id);
        if (rig == null) {
            rig = new TornadoRig(new Vec3(x, y, z), ticksLeft);
            TORNADO_RIGS.put(id, rig);
            spawnTornadoShearBeams(mc.level, id, rig);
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
            TornadoRig rig = it.next().getValue();
            if (--rig.ticksLeft <= 0) { destroyBeams(rig.shearBeams); it.remove(); }
        }
    }

    /** Renders true 3D volumetric storm-cloud funnels for Skill 2 Tornado and Right-Click Cyclone. */
    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        boolean renderCone = QuicksilverPowersClient.isArmVortexing(mc.player);
        if (!renderCone && TORNADO_RIGS.isEmpty()) return;

        float pt = e.getPartialTick();
        double time = mc.level.getGameTime() + pt;
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(RenderType.entityTranslucent(TORNADO_CLOUD));

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        // 1. Skill 2 Realistic 4-Shell Natural Tornadoes
        for (TornadoRig rig : TORNADO_RIGS.values()) {
            if (rig.ticksLeft <= 0) continue;
            float fade = Mth.clamp(rig.ticksLeft / 12.0f, 0f, 1f);
            Vec3 c = rig.center;
            // Shell 1: Dense storm-gray inner vortex trunk (16 blocks tall)
            renderVerticalFunnel(vc, mat, norm, c, time, 16, 0.0, 16.0, 0.55, 3.6, 1.55, 0.17, 0.045,
                    0.56f, 0.59f, 0.63f, 0.90f * fade, false);
            // Shell 2: Churning outer condensation sheath
            renderVerticalFunnel(vc, mat, norm, c, time, 14, 0.4, 15.8, 0.95, 5.1, 1.45, 0.12, 0.032,
                    0.76f, 0.79f, 0.83f, 0.52f * fade, false);
            // Shell 3: Violent ground dust/debris collar hugging the ground
            renderVerticalFunnel(vc, mat, norm, c, time, 8, 0.0, 3.6, 3.8, 1.6, 0.85, 0.21, -0.04,
                    0.62f, 0.59f, 0.54f, 0.70f * fade, true);
            // Shell 4: Dark heavy upper storm-cloud wall / anvil collar
            renderVerticalFunnel(vc, mat, norm, c, time, 6, 11.8, 16.8, 3.2, 7.6, 1.15, 0.06, 0.015,
                    0.42f, 0.45f, 0.50f, 0.78f * fade, false);
        }

        // 2. Right-Click Realistic 2-Shell Horizontal Wind-Funnel Cyclone
        if (renderCone) {
            AbstractClientPlayer p = mc.player;
            Vec3 origin = p.getEyePosition(pt).add(0.0, -0.26, 0.0);
            Vec3 look = p.getViewVector(pt).normalize();
            renderHorizontalFunnel(vc, mat, norm, origin, look, time, 12, 0.45, 8.2, 0.24, 1.65, 0.30, 0.16,
                    0.74f, 0.77f, 0.81f, 0.56f);
            renderHorizontalFunnel(vc, mat, norm, origin, look, time, 12, 0.65, 8.6, 0.38, 2.35, 0.22, 0.11,
                    0.85f, 0.88f, 0.91f, 0.30f);
        }

        pose.popPose();
        buffers.endBatch(RenderType.entityTranslucent(TORNADO_CLOUD));
    }

    private static void renderVerticalFunnel(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 center, double time,
                                             int stacks, double yMin, double yMax, double rBot, double rTop, double curvePow,
                                             double spinSpeed, double riseSpeed, float rCol, float gCol, float bCol,
                                             float maxAlpha, boolean invertFade) {
        double spin = time * spinSpeed;
        double vScroll = time * riseSpeed;
        for (int i = 0; i < stacks; i++) {
            double t0 = (double) i / stacks, t1 = (double) (i + 1) / stacks;
            double y0 = Mth.lerp(t0, yMin, yMax), y1 = Mth.lerp(t1, yMin, yMax);
            double rad0 = rBot + Math.pow(t0, curvePow) * (rTop - rBot);
            double rad1 = rBot + Math.pow(t1, curvePow) * (rTop - rBot);
            // Subtle organic tornado S-sway
            double sx0 = Math.sin(y0 * 0.26 + time * 0.07) * 0.48 * t0;
            double sz0 = Math.cos(y0 * 0.23 + time * 0.06) * 0.48 * t0;
            double sx1 = Math.sin(y1 * 0.26 + time * 0.07) * 0.48 * t1;
            double sz1 = Math.cos(y1 * 0.23 + time * 0.06) * 0.48 * t1;

            float a0 = maxAlpha * ringEdgeAlpha(t0, invertFade);
            float a1 = maxAlpha * ringEdgeAlpha(t1, invertFade);
            float v0 = (float) (t0 * 2.2 - vScroll);
            float v1 = (float) (t1 * 2.2 - vScroll);

            for (int j = 0; j < RADIAL_SIDES; j++) {
                double ang0 = (Math.PI * 2.0 * j) / RADIAL_SIDES;
                double ang1 = (Math.PI * 2.0 * (j + 1)) / RADIAL_SIDES;
                double c0 = Math.cos(ang0), s0 = Math.sin(ang0);
                double c1 = Math.cos(ang1), s1 = Math.sin(ang1);
                float u0 = (float) ((double) j / RADIAL_SIDES * 2.0 + spin);
                float u1 = (float) ((double) (j + 1) / RADIAL_SIDES * 2.0 + spin);
                // Cylindrical 3D highlight/shadow shading
                float sh0 = 0.72f + 0.28f * (float) Math.cos(ang0 - 0.85);
                float sh1 = 0.72f + 0.28f * (float) Math.cos(ang1 - 0.85);

                double x00 = center.x + sx0 + c0 * rad0, z00 = center.z + sz0 + s0 * rad0;
                double x10 = center.x + sx0 + c1 * rad0, z10 = center.z + sz0 + s1 * rad0;
                double x11 = center.x + sx1 + c1 * rad1, z11 = center.z + sz1 + s1 * rad1;
                double x01 = center.x + sx1 + c0 * rad1, z01 = center.z + sz1 + s0 * rad1;

                // Front face + back face so funnel looks solid from outside & inside
                emitQuad(vc, mat, norm, x00, center.y + y0, z00, u0, v0, rCol * sh0, gCol * sh0, bCol * sh0, a0, (float) c0, 0f, (float) s0,
                        x10, center.y + y0, z10, u1, v0, rCol * sh1, gCol * sh1, bCol * sh1, a0, (float) c1, 0f, (float) s1,
                        x11, center.y + y1, z11, u1, v1, rCol * sh1, gCol * sh1, bCol * sh1, a1, (float) c1, 0f, (float) s1,
                        x01, center.y + y1, z01, u0, v1, rCol * sh0, gCol * sh0, bCol * sh0, a1, (float) c0, 0f, (float) s0);
            }
        }
    }

    private static void renderHorizontalFunnel(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 origin, Vec3 look,
                                               double time, int stacks, double dMin, double dMax, double rMin, double rMax,
                                               double spinSpeed, double flowSpeed, float rCol, float gCol, float bCol, float maxAlpha) {
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        Vec3 up = right.cross(look).normalize();
        double spin = time * spinSpeed;
        double flow = time * flowSpeed;

        for (int i = 0; i < stacks; i++) {
            double t0 = (double) i / stacks, t1 = (double) (i + 1) / stacks;
            double d0 = Mth.lerp(t0, dMin, dMax), d1 = Mth.lerp(t1, dMin, dMax);
            double rad0 = Mth.lerp(t0, rMin, rMax), rad1 = Mth.lerp(t1, rMin, rMax);
            Vec3 c0Pos = origin.add(look.scale(d0)), c1Pos = origin.add(look.scale(d1));

            float a0 = maxAlpha * (float) Math.sin(t0 * Math.PI);
            float a1 = maxAlpha * (float) Math.sin(t1 * Math.PI);
            float v0 = (float) (t0 * 2.4 - flow), v1 = (float) (t1 * 2.4 - flow);

            for (int j = 0; j < RADIAL_SIDES; j++) {
                double ang0 = (Math.PI * 2.0 * j) / RADIAL_SIDES;
                double ang1 = (Math.PI * 2.0 * (j + 1)) / RADIAL_SIDES;
                Vec3 dir0 = right.scale(Math.cos(ang0)).add(up.scale(Math.sin(ang0)));
                Vec3 dir1 = right.scale(Math.cos(ang1)).add(up.scale(Math.sin(ang1)));
                float u0 = (float) ((double) j / RADIAL_SIDES * 2.0 + spin);
                float u1 = (float) ((double) (j + 1) / RADIAL_SIDES * 2.0 + spin);
                float sh0 = 0.76f + 0.24f * (float) Math.sin(ang0);
                float sh1 = 0.76f + 0.24f * (float) Math.sin(ang1);

                Vec3 p00 = c0Pos.add(dir0.scale(rad0)), p10 = c0Pos.add(dir1.scale(rad0));
                Vec3 p11 = c1Pos.add(dir1.scale(rad1)), p01 = c1Pos.add(dir0.scale(rad1));
                emitQuad(vc, mat, norm, p00.x, p00.y, p00.z, u0, v0, rCol * sh0, gCol * sh0, bCol * sh0, a0, (float) dir0.x, (float) dir0.y, (float) dir0.z,
                        p10.x, p10.y, p10.z, u1, v0, rCol * sh1, gCol * sh1, bCol * sh1, a0, (float) dir1.x, (float) dir1.y, (float) dir1.z,
                        p11.x, p11.y, p11.z, u1, v1, rCol * sh1, gCol * sh1, bCol * sh1, a1, (float) dir1.x, (float) dir1.y, (float) dir1.z,
                        p01.x, p01.y, p01.z, u0, v1, rCol * sh0, gCol * sh0, bCol * sh0, a1, (float) dir0.x, (float) dir0.y, (float) dir0.z);
            }
        }
    }

    private static float ringEdgeAlpha(double t, boolean dustSkirt) {
        if (dustSkirt) return (float) Math.sin(Mth.clamp(t, 0.0, 1.0) * Math.PI * 0.85 + 0.15) * (float) (1.0 - t * 0.75);
        float bottom = (float) Mth.clamp(t / 0.12, 0.0, 1.0);
        float top = (float) Mth.clamp((1.0 - t) / 0.18, 0.0, 1.0);
        return bottom * top;
    }

    private static void emitQuad(VertexConsumer vc, Matrix4f m, Matrix3f n,
                                 double x0, double y0, double z0, float u0, float v0, float r0, float g0, float b0, float a0, float nx0, float ny0, float nz0,
                                 double x1, double y1, double z1, float u1, float v1, float r1, float g1, float b1, float a1, float nx1, float ny1, float nz1,
                                 double x2, double y2, double z2, float u2, float v2, float r2, float g2, float b2, float a2, float nx2, float ny2, float nz2,
                                 double x3, double y3, double z3, float u3, float v3, float r3, float g3, float b3, float a3, float nx3, float ny3, float nz3) {
        vc.vertex(m, (float) x0, (float) y0, (float) z0).color(r0, g0, b0, a0).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, nx0, ny0, nz0).endVertex();
        vc.vertex(m, (float) x1, (float) y1, (float) z1).color(r1, g1, b1, a1).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, nx1, ny1, nz1).endVertex();
        vc.vertex(m, (float) x2, (float) y2, (float) z2).color(r2, g2, b2, a2).uv(u2, v2).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, nx2, ny2, nz2).endVertex();
        vc.vertex(m, (float) x3, (float) y3, (float) z3).color(r3, g3, b3, a3).uv(u3, v3).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, nx3, ny3, nz3).endVertex();
        // Double-sided so inside walls remain visible
        vc.vertex(m, (float) x3, (float) y3, (float) z3).color(r3, g3, b3, a3).uv(u3, v3).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, -nx3, -ny3, -nz3).endVertex();
        vc.vertex(m, (float) x2, (float) y2, (float) z2).color(r2, g2, b2, a2).uv(u2, v2).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, -nx2, -ny2, -nz2).endVertex();
        vc.vertex(m, (float) x1, (float) y1, (float) z1).color(r1, g1, b1, a1).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, -nx1, -ny1, -nz1).endVertex();
        vc.vertex(m, (float) x0, (float) y0, (float) z0).color(r0, g0, b0, a0).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LIGHT_STORM).normal(n, -nx0, -ny0, -nz0).endVertex();
    }

    /** Subtle Photon outer wind-shear ribbons whipping around the volumetric tornado funnel. */
    private static void spawnTornadoShearBeams(ClientLevel level, int tornadoId, TornadoRig rig) {
        for (int s = 0; s < TORNADO_SHEAR_STRANDS; s++) {
            for (int seg = 0; seg < TORNADO_SHEAR_SEGS; seg++) {
                BeamEmitter beam = createMistRibbon(0.26f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                beam.emmit(new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        TornadoRig cur = TORNADO_RIGS.get(tornadoId);
                        if (cur == null || cur.ticksLeft <= 0) { hideBeam(obj, beam); return; }
                        double time = level.getGameTime() + pt;
                        double p0 = (double) segment / TORNADO_SHEAR_SEGS, p1 = (double) (segment + 1) / TORNADO_SHEAR_SEGS;
                        setSegment(obj, beam, shearPoint(cur.center, time, strand, p0), shearPoint(cur.center, time, strand, p1));
                        double pm = (p0 + p1) * 0.5;
                        float fade = Mth.clamp(cur.ticksLeft / 12.0f, 0f, 1f);
                        w.setNumber((float) ((0.18 + 0.25 * pm) * fade));
                        c.setNumber((Mth.clamp((int) (135.0 * Math.sin(pm * Math.PI) * fade), 0, 255) << 24) | 0x00CFD5DD);
                    }
                }, toVec3f(rig.center), null, null);
                rig.shearBeams.add(beam);
            }
        }
    }

    private static Vec3 shearPoint(Vec3 center, double time, int strand, double p) {
        double h = 0.5 + p * 14.5;
        double r = 1.45 + Math.pow(p, 1.4) * 5.3;
        double ang = time * 0.78 + p * 9.5 + strand * (Math.PI * 2.0 / TORNADO_SHEAR_STRANDS);
        return new Vec3(center.x + Math.cos(ang) * r, center.y + h, center.z + Math.sin(ang) * r);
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

    private static void removeTornado(int id) {
        TornadoRig rig = TORNADO_RIGS.remove(id);
        if (rig != null) destroyBeams(rig.shearBeams);
    }

    private static void clearAll() {
        destroyBeams(BT_RING_BEAMS);
        destroyBeams(WALL_BEAMS);
        for (TornadoRig rig : TORNADO_RIGS.values()) destroyBeams(rig.shearBeams);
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
