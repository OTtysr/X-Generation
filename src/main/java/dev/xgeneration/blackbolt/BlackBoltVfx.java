package dev.xgeneration.blackbolt;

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
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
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
 * 3D Volumetric + Photon Unreal Bloom VFX for Black Bolt:
 *  - Comic-accurate propagating concentric silver-indigo Quasi-Sonic ripple rings (Whisper / Roar / Chat Whisper)
 *  - Contracting silver-cyan suction rings during Destructive Roar inhale
 *  - Razor-sharp Forehead Electron Particle Beam + resonance rings
 *  - High-impact King's Fist electron burst
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class BlackBoltVfx {
    private static final ResourceLocation TEX_RING = ResourceLocation.fromNamespaceAndPath("photon", "textures/particle/ring.png");
    private static final List<ActiveWave> WAVES = new ArrayList<>();

    private record ActiveWave(BlackBoltFx.WaveKind kind, ResourceLocation dim, int ownerId, Vec3 origin, Vec3 dir,
                              float range, float radius, long startTick, int duration) {}

    private BlackBoltVfx() {}

    static void clear() {
        WAVES.clear();
    }

    static void onWave(BlackBoltFx.WavePacket pkt) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(pkt.dim())) return;
        if (WAVES.size() >= 28) WAVES.remove(0);
        WAVES.add(new ActiveWave(pkt.kind(), pkt.dim(), pkt.ownerId(), pkt.origin(), pkt.dir().normalize(),
            pkt.range(), pkt.radius(), level.getGameTime(), Math.max(8, pkt.durationTicks())));

        try {
            switch (pkt.kind()) {
                case WHISPER_CONE -> spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(1.6)), 0.55f, 22, 0xFFB8C8FF);
                case CHAT_WHISPER -> {
                    float scale = Mth.clamp((pkt.range() - 9.0f) / 19.0f, 0f, 1f);
                    int burstCount = Math.round(Mth.lerp(scale, 14f, 44f));
                    spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(1.8)), Mth.lerp(scale, 0.42f, 0.95f), burstCount, 0xFFC8D4FF);
                    if (scale >= 0.55f) {
                        spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(pkt.range() * 0.40)), 0.80f, 28, 0xFF88B4FF);
                    }
                }
                case KINGS_FIST_SHOCK -> spawnPhotonBurst(level, pkt.origin(), 0.72f, 34, 0xFF7DD8FF);
                case FORK_BEAM -> {
                    spawnPhotonBurst(level, pkt.origin(), 0.35f, 14, 0xFF9EE8FF);
                    spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(pkt.range())), 0.65f, 24, 0xFF70C8FF);
                }
                case ROAR_TORRENT -> {
                    spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(2.5)), 1.05f, 48, 0xFFD8D0FF);
                    spawnPhotonBurst(level, pkt.origin().add(pkt.dir().scale(10.0)), 0.95f, 36, 0xFF88B4FF);
                }
                default -> {}
            }
        } catch (Throwable ignored) {}
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        clear();
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || WAVES.isEmpty() || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        long now = level.getGameTime();
        float pt = e.getPartialTick();
        ResourceLocation curDim = level.dimension().location();
        WAVES.removeIf(w -> !w.dim.equals(curDim) || now - w.startTick >= w.duration);
        if (WAVES.isEmpty()) return;

        Vec3 cam = e.getCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = ShaderCompat.lightBuffer(buffers);

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();

        for (ActiveWave w : WAVES) {
            float age = (now - w.startTick) + pt;
            float prog = Mth.clamp(age / w.duration, 0f, 1f);
            float fade = 1.0f - prog * prog;

            switch (w.kind) {
                case WHISPER_CONE, CHAT_WHISPER -> {
                    float scale = Mth.clamp((w.range - 9.0f) / 19.0f, 0f, 1f);
                    int rings = w.kind == BlackBoltFx.WaveKind.CHAT_WHISPER
                        ? Math.round(Mth.lerp(scale, 4f, 10f))
                        : 7;
                    float spacing = Math.min(0.11f, 0.72f / Math.max(1, rings));
                    for (int i = 0; i < rings; i++) {
                        float p = Mth.clamp((prog * 1.45f) - i * spacing, 0f, 1f);
                        if (p <= 0.01f) continue;
                        Vec3 c = w.origin.add(w.dir.scale(0.8 + p * w.range));
                        float r = Mth.lerp(p, 0.42f + scale * 0.25f, w.radius);
                        float ringAlpha = (1f - p * 0.62f) * fade;
                        float thick = Mth.lerp(p, 0.12f + scale * 0.04f, 0.20f + scale * 0.10f);
                        drawRing(mat, vc, c, w.dir, r, thick, 0.52f, 0.68f, 1.0f, 0.80f * ringAlpha);
                        drawRing(mat, vc, c, w.dir, r * 0.89f, thick * 0.42f, 0.96f, 0.98f, 1.0f, 0.94f * ringAlpha);
                    }
                    if (w.kind == BlackBoltFx.WaveKind.CHAT_WHISPER && scale >= 0.50f) {
                        drawConeRibs(mat, vc, w.origin.add(w.dir.scale(0.8)), w.dir, w.range,
                            0.55f, w.radius * 0.90f, 0.68f, 0.82f, 1.0f, 0.36f * scale * fade);
                    }
                }
                case ROAR_INHALE -> {
                    for (int i = 0; i < 4; i++) {
                        float phase = (prog * 1.6f + i / 4.0f) % 1.0f;
                        float r = Mth.lerp(phase, w.radius, 0.30f);
                        Vec3 c = w.origin.add(w.dir.scale(Mth.lerp(phase, 3.6f, 0.15f)));
                        drawRing(mat, vc, c, w.dir, r, 0.12f, 0.55f, 0.86f, 1.0f, 0.78f * (1f - phase * 0.35f));
                    }
                }
                case ROAR_TORRENT -> {
                    // Comic-accurate propagating concentric silver-indigo quasi-sonic ripple corridor (no solid fog tunnel!)
                    for (int i = 0; i < 10; i++) {
                        float phase = (prog * 1.90f + i / 10.0f) % 1.0f;
                        Vec3 c = w.origin.add(w.dir.scale(1.1 + phase * w.range));
                        float r = Mth.lerp(phase, 0.75f, w.radius);
                        float thick = Mth.lerp(phase, 0.14f, 0.30f);
                        float ringAlpha = (1f - phase * 0.55f) * fade;
                        // Outer electric-indigo shock ring
                        drawRing(mat, vc, c, w.dir, r, thick, 0.48f, 0.62f, 1.0f, 0.80f * ringAlpha);
                        // Inner razor-bright silver-white sonic crest
                        drawRing(mat, vc, c, w.dir, r * 0.88f, thick * 0.40f, 0.95f, 0.98f, 1.0f, 0.95f * ringAlpha);
                    }
                    // 6 crisp conical radial shockwave ribs framing the sonic corridor
                    drawConeRibs(mat, vc, w.origin.add(w.dir.scale(0.8)), w.dir, w.range, 0.65f, w.radius * 0.92f,
                        0.68f, 0.82f, 1.0f, 0.42f * fade);
                }
                case KINGS_FIST_SHOCK -> {
                    float r = Mth.lerp((float) Math.sqrt(prog), 0.5f, w.radius);
                    drawRing(mat, vc, w.origin, w.dir, r, 0.36f, 0.46f, 0.86f, 1.0f, 0.90f * fade);
                    drawRing(mat, vc, w.origin, new Vec3(0, 1, 0), r * 0.95f, 0.26f, 0.86f, 0.94f, 1.0f, 0.82f * fade);
                }
                case FORK_BEAM -> {
                    Vec3 tip = w.origin.add(w.dir.scale(w.range));
                    drawCylinder(mat, vc, w.origin, tip, 0.36f * (1f - prog * 0.35f), 0.42f, 0.82f, 1.0f, 0.48f * fade);
                    drawCylinder(mat, vc, w.origin, tip, 0.14f, 0.96f, 0.99f, 1.0f, 0.96f * fade);
                    for (int i = 0; i < 4; i++) {
                        float p = (prog * 1.5f + i / 4.0f) % 1.0f;
                        Vec3 c = w.origin.add(w.dir.scale(1.0 + p * (w.range - 1.0)));
                        drawRing(mat, vc, c, w.dir, 0.65f + p * 0.35f, 0.10f, 0.62f, 0.90f, 1.0f, 0.75f * fade);
                    }
                }
            }
        }

        pose.popPose();
        buffers.endBatch(ShaderCompat.lightning());
    }

    private static void spawnPhotonBurst(ClientLevel level, Vec3 center, float speed, int count, int startArgb) {
        ParticleEmitter pe = new ParticleEmitter();
        ParticleConfig cfg = pe.config;
        cfg.setDuration(10);
        cfg.setLooping(false);
        cfg.setMaxParticles(Math.max(32, count * 2));
        cfg.setStartLifetime(new RandomConstant(10, 18, false));
        cfg.setStartSpeed(new RandomConstant(speed * 0.6f, speed * 1.35f, true));
        cfg.setStartSize(new NumberFunction3(
            new RandomConstant(0.18f, 0.38f, true),
            new RandomConstant(0.18f, 0.38f, true),
            new RandomConstant(0.18f, 0.38f, true)));
        cfg.setStartColor(new Color(startArgb));
        cfg.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(count));
        burst.cycles = 1;
        burst.probability = 1.0f;
        cfg.emission.setBursts(List.of(burst));

        Sphere sp = new Sphere();
        sp.setRadius(0.4f);
        sp.setRadiusThickness(0.4f);
        cfg.shape.setShape(sp);

        cfg.colorOverLifetime.setEnable(true);
        cfg.colorOverLifetime.setColor(gradient(0xFFFFFFFF, startArgb, 0x003848AA));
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
        int sides = 16;
        for (int i = 0; i < sides; i++) {
            double a0 = (Math.PI * 2.0 * i) / sides;
            double a1 = (Math.PI * 2.0 * (i + 1)) / sides;
            Vec3 o0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 o1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            drawQuad(mat, vc, a.add(o0), a.add(o1), b.add(o1), b.add(o0), r, g, bl, alpha);
        }
    }

    private static void drawConeRibs(Matrix4f mat, VertexConsumer vc, Vec3 origin, Vec3 dir, float range,
                                     float startR, float endR, float r, float g, float bl, float alpha) {
        if (alpha <= 1e-3f) return;
        Vec3 axis = dir.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize();
        Vec3 v = axis.cross(u).normalize();
        Vec3 tip = origin.add(axis.scale(range));
        int ribs = 6;
        for (int i = 0; i < ribs; i++) {
            double ang = (Math.PI * 2.0 * i) / ribs;
            Vec3 rad = u.scale(Math.cos(ang)).add(v.scale(Math.sin(ang)));
            Vec3 tan = u.scale(-Math.sin(ang)).add(v.scale(Math.cos(ang))).scale(0.08);
            Vec3 p0 = origin.add(rad.scale(startR));
            Vec3 p1 = tip.add(rad.scale(endR));
            drawQuad(mat, vc, p0.subtract(tan), p0.add(tan), p1.add(tan.scale(2.2)), p1.subtract(tan.scale(2.2)),
                r, g, bl, alpha);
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
        int segs = 36;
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
