package dev.xgeneration.quicksilver;

import net.minecraft.client.renderer.MultiBufferSource;

import com.mojang.blaze3d.vertex.BufferBuilder;

import dev.xgeneration.client.ShaderCompat;
import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * 3D visual effects engine for Quicksilver:
 *  - Real 3D translucent silver-cyan player afterimage silhouettes (using player's own skin!)
 *  - Volumetric Blitz lightning streaks, spinning Sonic Vortex cyclones, expanding Mach cones,
 *    Bullet Time freeze dome pulses, and delayed detonation shockwaves
 *  - Native Photon Unreal Bloom silver-cyan sonic sparks
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverVfx {
    private static final MultiBufferSource.BufferSource WORLD_BUFFERS = MultiBufferSource.immediate(new BufferBuilder(32768));
    private static final ResourceLocation TEX_RING = ResourceLocation.fromNamespaceAndPath("photon", "textures/particle/ring.png");
    private static final ResourceLocation FALLBACK_SKIN = ResourceLocation.fromNamespaceAndPath("minecraft", "textures/entity/player/wide/steve.png");

    private static final List<ActiveFx> FX = new ArrayList<>();
    private static final List<Afterimage> GHOSTS = new ArrayList<>();
    private static PlayerModel<AbstractClientPlayer> ghostModelWide;
    private static PlayerModel<AbstractClientPlayer> ghostModelSlim;

    private record ActiveFx(QuicksilverFx.FxKind kind, ResourceLocation dim, int ownerId, Vec3 pos, Vec3 endPos,
                            float yaw, float radius, long startTick, int duration) {}

    private record Afterimage(ResourceLocation dim, ResourceLocation skin, boolean slim, boolean showHat, Vec3 pos, float bodyYaw,
                              float headYaw, float headPitch, float limbSwing, float limbAmt, long startTick, int duration) {}

    private QuicksilverVfx() {}

    static void clear() {
        FX.clear();
        GHOSTS.clear();
    }

    static void onFx(QuicksilverFx.EventFxPacket pkt) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(pkt.dim())) return;
        long now = level.getGameTime();

        if (pkt.kind() == QuicksilverFx.FxKind.AFTERIMAGE) {
            ResourceLocation skin = FALLBACK_SKIN;
            boolean slim = false, showHat = true;
            float bodyYaw = pkt.yaw();
            float headYaw = 0f;
            float headPitch = 0f;
            float limbSwing = 0f, limbAmt = 0.6f;
            Vec3 spawnPos = pkt.pos();
            Entity ent = level.getEntity(pkt.ownerId());
            if (ent instanceof AbstractClientPlayer acp) {
                skin = acp.getSkinTextureLocation();
                slim = "slim".equals(acp.getModelName());
                showHat = acp.isModelPartShown(net.minecraft.world.entity.player.PlayerModelPart.HAT)
                    && !dev.xgeneration.clothing.SuitHeadCoverage.hidesHat(acp);
                bodyYaw = acp.yBodyRot;
                headYaw = Mth.wrapDegrees(acp.yHeadRot - acp.yBodyRot);
                headPitch = acp.getXRot();
                limbSwing = acp.walkAnimation.position();
                limbAmt = Math.min(1.0f, acp.walkAnimation.speed());
                // Match exact client-side water-running surface height when trailing local player
                if (acp == Minecraft.getInstance().player && spawnPos.distanceToSqr(acp.position()) < 4.5) {
                    spawnPos = new Vec3(spawnPos.x, Math.max(spawnPos.y, acp.getY()), spawnPos.z);
                }
            }
            if (GHOSTS.size() >= 24) GHOSTS.remove(0);
            GHOSTS.add(new Afterimage(pkt.dim(), skin, slim, showHat, spawnPos, bodyYaw, headYaw, headPitch,
                limbSwing, limbAmt, now, Math.max(6, pkt.durationTicks())));
            return;
        }

        if (FX.size() >= 32) FX.remove(0);
        FX.add(new ActiveFx(pkt.kind(), pkt.dim(), pkt.ownerId(), pkt.pos(), pkt.endPos(),
            pkt.yaw(), pkt.radius(), now, Math.max(8, pkt.durationTicks())));

        // Fire Photon Unreal Bloom silver-cyan burst accents for major sonic skills!
        try {
            switch (pkt.kind()) {
                case MACH_CONES -> spawnPhotonSonicBurst(level, pkt.pos().add(0, 0.8, 0), pkt.radius() * 0.14f, 36);
                case BULLET_FREEZE -> spawnPhotonSonicBurst(level, pkt.pos(), 0.72f, 28);
                case DELAYED_DETONATION -> spawnPhotonSonicBurst(level, pkt.pos(), 0.55f, 18);
                case DEFLECT_SPARK -> spawnPhotonSonicBurst(level, pkt.pos(), 0.35f, 10);
                default -> {}
            }
        } catch (Throwable ignored) {
            // Safe graceful fallback if Photon emitter context is unavailable
        }
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        clear();
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        if (FX.isEmpty() && GHOSTS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        long now = level.getGameTime();
        float pt = e.getPartialTick();
        ResourceLocation curDim = level.dimension().location();

        FX.removeIf(f -> !f.dim.equals(curDim) || now - f.startTick >= f.duration);
        GHOSTS.removeIf(g -> !g.dim.equals(curDim) || now - g.startTick >= g.duration);
        if (FX.isEmpty() && GHOSTS.isEmpty()) return;

        Vec3 cam = e.getCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        var buffers = WORLD_BUFFERS;

        // 1. Render 1:1 Full-Size Adult Translucent Silver-Cyan Afterimage Silhouettes (wide & slim support!)
        if (!GHOSTS.isEmpty()) {
            if (ghostModelWide == null) {
                ghostModelWide = new PlayerModel<>(mc.getEntityModels().bakeLayer(ModelLayers.PLAYER), false);
                ghostModelWide.young = false;
            }
            if (ghostModelSlim == null) {
                ghostModelSlim = new PlayerModel<>(mc.getEntityModels().bakeLayer(ModelLayers.PLAYER_SLIM), true);
                ghostModelSlim.young = false;
            }
            boolean firstPerson = mc.options.getCameraType().isFirstPerson();
            for (Afterimage g : GHOSTS) {
                if (firstPerson && g.pos.add(0, 1.4, 0).distanceToSqr(cam) < 1.35 * 1.35) continue;
                float age = (now - g.startTick) + pt;
                float prog = Mth.clamp(age / g.duration, 0f, 1f);
                float alpha = (1.0f - prog) * 0.44f;
                if (alpha <= 0.02f) continue;

                PlayerModel<AbstractClientPlayer> model = g.slim ? ghostModelSlim : ghostModelWide;
                model.young = false;

                pose.pushPose();
                pose.translate(g.pos.x - cam.x, g.pos.y - cam.y, g.pos.z - cam.z);
                pose.mulPose(Axis.YP.rotationDegrees(180.0f - g.bodyYaw));
                // Whole-body forward tilt around feet (-X rotates +Y toward -Z = forward; zero detached head!)
                pose.mulPose(Axis.XP.rotationDegrees(-14.0f * g.limbAmt));
                pose.scale(-0.9375f, -0.9375f, 0.9375f);
                pose.translate(0.0, -1.501, 0.0);

                // Keep all humanoid pivots at exact vanilla offsets so every joint stays 100% attached
                model.setAllVisible(true);
                model.hat.visible = g.showHat;
                model.head.setPos(0f, 0f, 0f);
                model.head.xRot = (g.headPitch + 12.0f * g.limbAmt) * Mth.DEG_TO_RAD;
                model.head.yRot = g.headYaw * Mth.DEG_TO_RAD;
                model.head.zRot = 0f;
                model.body.setPos(0f, 0f, 0f);
                model.body.xRot = 0f;
                model.body.yRot = 0f;
                model.body.zRot = 0f;

                float swing = Mth.cos(g.limbSwing * 0.6662f) * g.limbAmt;
                model.rightLeg.setPos(-1.9f, 12.0f, 0f);
                model.rightLeg.xRot = swing * 1.0f;
                model.rightLeg.yRot = 0f;
                model.rightLeg.zRot = 0f;
                model.leftLeg.setPos(1.9f, 12.0f, 0f);
                model.leftLeg.xRot = -swing * 1.0f;
                model.leftLeg.yRot = 0f;
                model.leftLeg.zRot = 0f;

                model.rightArm.setPos(-5.0f, 2.0f, 0f);
                model.rightArm.xRot = -swing * 0.95f - 0.28f * g.limbAmt;
                model.rightArm.yRot = 0f;
                model.rightArm.zRot = 0.08f * g.limbAmt;
                model.leftArm.setPos(5.0f, 2.0f, 0f);
                model.leftArm.xRot = swing * 0.95f - 0.28f * g.limbAmt;
                model.leftArm.yRot = 0f;
                model.leftArm.zRot = -0.08f * g.limbAmt;

                model.hat.copyFrom(model.head);
                model.jacket.copyFrom(model.body);
                model.rightSleeve.copyFrom(model.rightArm);
                model.leftSleeve.copyFrom(model.leftArm);
                model.rightPants.copyFrom(model.rightLeg);
                model.leftPants.copyFrom(model.leftLeg);

                VertexConsumer vc = buffers.getBuffer(RenderType.entityTranslucent(g.skin));
                model.renderToBuffer(pose, vc, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY,
                    0.56f, 0.84f, 1.0f, alpha);
                pose.popPose();
            }
            buffers.endBatch();
        }

        // 2. Render Volumetric 3D Sonic Geometry (Blitz Streaks, Vortex Cyclones, Mach Cones, Bullet Time Dome)
        if (!FX.isEmpty()) {
            VertexConsumer vc = ShaderCompat.lightBuffer(buffers);
            pose.pushPose();
            pose.translate(-cam.x, -cam.y, -cam.z);
            Matrix4f mat = pose.last().pose();
            float time = now + pt;
            Vec3 up = new Vec3(0, 1, 0);

            for (ActiveFx fx : FX) {
                float age = (now - fx.startTick) + pt;
                float prog = Mth.clamp(age / fx.duration, 0f, 1f);
                float fade = 1.0f - prog * prog;

                switch (fx.kind) {
                    case BLITZ_STREAK -> {
                        drawCylinder(mat, vc, fx.pos, fx.endPos, fx.radius * 0.85f * (1f - prog * 0.5f),
                            0.45f, 0.86f, 1.0f, 0.58f * fade);
                        drawCylinder(mat, vc, fx.pos, fx.endPos, fx.radius * 0.32f,
                            0.94f, 0.98f, 1.0f, 0.94f * fade);
                    }
                    case VORTEX_CYCLONE -> {
                        Entity owner = level.getEntity(fx.ownerId);
                        Vec3 c = owner != null && owner.isAlive() ? owner.getPosition(pt) : fx.pos;
                        double rot = time * 0.55;
                        for (int i = 0; i < 4; i++) {
                            double yOff = 0.25 + i * 0.78;
                            float r = Mth.lerp(i / 3.0f, 1.8f, fx.radius * 0.92f);
                            Vec3 n = new Vec3(0.22 * Math.cos(rot + i * 1.4), 0.96, 0.22 * Math.sin(rot + i * 1.4));
                            drawRing(mat, vc, c.add(0, yOff, 0), n, r, 0.24f,
                                0.65f, 0.90f, 1.0f, (0.72f - i * 0.10f) * fade);
                        }
                        drawRing(mat, vc, c.add(0, 0.45, 0), up, fx.radius * 0.55f, 0.16f,
                            0.95f, 0.98f, 1.0f, 0.78f * fade);
                    }
                    case MACH_CONES -> {
                        float r = Mth.lerp((float) Math.sqrt(prog), 0.7f, fx.radius);
                        drawRing(mat, vc, fx.pos.add(0, 0.22, 0), up, r, 0.45f, 0.52f, 0.88f, 1.0f, 0.86f * fade);
                        drawRing(mat, vc, fx.pos.add(0, 0.55, 0), up, r * 0.82f, 0.28f, 0.94f, 0.98f, 1.0f, 0.92f * fade);
                        drawRing(mat, vc, fx.pos.add(0, 1.05, 0), new Vec3(0.28, 0.94, 0.18), r * 0.70f, 0.20f,
                            0.35f, 0.78f, 1.0f, 0.68f * fade);
                    }
                    case BULLET_FREEZE -> {
                        float r = Mth.lerp((float) Math.sqrt(prog), 1.0f, fx.radius);
                        drawRing(mat, vc, fx.pos, up, r, 0.36f, 0.76f, 0.90f, 1.0f, 0.82f * fade);
                        drawRing(mat, vc, fx.pos.add(0, 1.2, 0), up, r * 0.88f, 0.18f, 0.42f, 0.80f, 1.0f, 0.62f * fade);
                    }
                    case DELAYED_DETONATION -> {
                        float r = Mth.lerp(prog, 0.35f, fx.radius);
                        drawRing(mat, vc, fx.pos, up, r, 0.32f, 0.42f, 0.88f, 1.0f, 0.92f * fade);
                        drawRing(mat, vc, fx.pos, new Vec3(1, 0.3, 0), r * 0.82f, 0.18f, 0.96f, 0.99f, 1.0f, 0.85f * fade);
                    }
                    case DEFLECT_SPARK -> {
                        float r = Mth.lerp(prog, 0.2f, fx.radius);
                        drawRing(mat, vc, fx.pos, fx.endPos.subtract(fx.pos), r, 0.14f, 0.98f, 0.94f, 0.55f, 0.95f * fade);
                        drawCylinder(mat, vc, fx.pos, fx.endPos, 0.09f, 0.65f, 0.95f, 1.0f, 0.88f * fade);
                    }
                    case AFTERIMAGE -> {}
                }
            }

            pose.popPose();
            buffers.endBatch(ShaderCompat.lightning());
        }
    }

    private static void spawnPhotonSonicBurst(ClientLevel level, Vec3 center, float speed, int count) {
        ParticleEmitter pe = new ParticleEmitter();
        ParticleConfig cfg = pe.config;
        cfg.setDuration(10);
        cfg.setLooping(false);
        cfg.setMaxParticles(Math.max(32, count * 2));
        cfg.setStartLifetime(new RandomConstant(10, 18, false));
        cfg.setStartSpeed(new RandomConstant(speed * 0.65f, speed * 1.35f, true));
        cfg.setStartSize(new NumberFunction3(
            new RandomConstant(0.16f, 0.34f, true),
            new RandomConstant(0.16f, 0.34f, true),
            new RandomConstant(0.16f, 0.34f, true)));
        cfg.setStartColor(new Color(0xFF9EE8FF));
        cfg.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(count));
        burst.cycles = 1;
        burst.probability = 1.0f;
        cfg.emission.setBursts(List.of(burst));

        Sphere sp = new Sphere();
        sp.setRadius(0.35f);
        sp.setRadiusThickness(0.4f);
        cfg.shape.setShape(sp);

        cfg.colorOverLifetime.setEnable(true);
        cfg.colorOverLifetime.setColor(gradient(0xFFFFFFFF, 0xCC74D8FF, 0x002266AA));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(TEX_RING));
        setAdditive(cfg.material);

        IEffect fx = new IEffect() {
            @Override public Level getLevel() { return level; }
            @Override public void updateFXObjectFrame(IFXObject fxObject, float partialTicks) {}
            @Override public void updateFXObjectTick(IFXObject fxObject) {}
        };
        pe.emmit(fx, new Vector3f((float) center.x, (float) center.y, (float) center.z), null, null);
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

    private static NumberFunction gradient(int... argb) {
        Gradient g = new Gradient();
        GradientColor gc = g.getGradientColor();
        gc.getAP().clear();
        gc.getRP().clear();
        gc.getGP().clear();
        gc.getBP().clear();
        int n = Math.max(1, argb.length);
        for (int i = 0; i < n; i++) {
            float t = n == 1 ? 0.0f : (float) i / (n - 1);
            int c = argb[i];
            gc.addAlpha(t, ((c >>> 24) & 0xFF) / 255.0f);
            gc.addRGB(t, ((c >>> 16) & 0xFF) / 255.0f, ((c >>> 8) & 0xFF) / 255.0f, (c & 0xFF) / 255.0f);
        }
        return g;
    }

    private static void drawCylinder(Matrix4f mat, VertexConsumer vc, Vec3 a, Vec3 b,
                                     float radius, float r, float g, float bl, float alpha) {
        Vec3 delta = b.subtract(a);
        if (delta.lengthSqr() < 1e-5 || radius <= 1e-4f || alpha <= 1e-3f) return;
        Vec3 axis = delta.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize().scale(radius);
        Vec3 v = axis.cross(u).normalize().scale(radius);
        int sides = 8;
        for (int i = 0; i < sides; i++) {
            double a0 = (Math.PI * 2.0 * i) / sides;
            double a1 = (Math.PI * 2.0 * (i + 1)) / sides;
            Vec3 o0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 o1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            drawQuad(mat, vc, a.add(o0), a.add(o1), b.add(o1), b.add(o0), r, g, bl, alpha);
        }
    }

    private static void drawRing(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 normal,
                                 float radius, float thick, float r, float g, float bl, float alpha) {
        if (radius <= 0.05f || alpha <= 1e-3f) return;
        Vec3 axis = normal.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : normal.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize();
        Vec3 v = axis.cross(u).normalize();
        float inner = Math.max(0.02f, radius - thick);
        int segs = 20;
        for (int i = 0; i < segs; i++) {
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            drawQuad(mat, vc,
                center.add(d0.scale(inner)), center.add(d0.scale(radius)),
                center.add(d1.scale(radius)), center.add(d1.scale(inner)),
                r, g, bl, alpha);
        }
    }

    private static void drawQuad(Matrix4f mat, VertexConsumer vc, Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                 float r, float g, float bl, float a) {
        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, a).endVertex();
        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, a).endVertex();
    }
}
