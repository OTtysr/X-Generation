package dev.xgeneration.magik;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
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
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Cone;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;

/**
 * Oculus/Iris-safe Native Low-Drag-MC Photon 3D particle & trail bursts for Magik (秘客):
 *  - Golden-Amber & Limbo-Crimson Soulsword sparks with glowing trails
 *  - Violet-Gold Stepping Disc portal vortex sparks
 *  - Hellfire Demon summon & AoE slam eruptions
 *  - Darkchylde crimson-magenta transformation nova
 */
final class MagikPhotonFx {
    private static final ResourceLocation TEX_TAIL = new ResourceLocation("photon", "textures/particle/kila_tail.png");
    private static final ResourceLocation TEX_RING = new ResourceLocation("photon", "textures/particle/ring.png");

    private MagikPhotonFx() {}

    static void onVfx(ClientLevel level, MagikNet.Vfx pkt) {
        if (level == null) return;
        try {
            Vec3 p1 = new Vec3(pkt.x1(), pkt.y1(), pkt.z1());
            Vec3 p2 = new Vec3(pkt.x2(), pkt.y2(), pkt.z2());
            boolean dark = pkt.dark();
            switch (pkt.kind()) {
                case GREAT_SWEEP -> {
                    int mainC = dark ? 0xDDFF2872 : 0xDDFFAA2C;
                    int bloomC = dark ? 0xFFB81458 : 0xFFCC6E14;
                    spawnBurst(level, p1.add(p2.scale(1.8)), 0.72f * (dark ? 1.3f : 1.0f), dark ? 24 : 16, mainC, bloomC, true);
                }
                case GREAT_WAVE -> {
                    int mainC = dark ? 0xEEFF3484 : 0xEEFFC444;
                    int bloomC = dark ? 0xFFC01860 : 0xFFD07A18;
                    Vec3 dir = p2.lengthSqr() > 1e-4 ? p2.normalize() : new Vec3(0, 0, 1);
                    spawnCone(level, p1, dir, 14, 0.85f, mainC, bloomC);
                }
                case LONG_CUT -> {
                    int mainC = pkt.variant() == 2 ? 0xEEFF40A8 : (dark ? 0xDDFF3A88 : 0xDD7CE4FF);
                    int bloomC = pkt.variant() == 2 ? 0xFFC01878 : (dark ? 0xFFB81868 : 0xFF288CC8);
                    spawnBurst(level, p1, pkt.variant() == 2 ? 0.85f : 0.45f, pkt.variant() == 2 ? 18 : 8, mainC, bloomC, pkt.variant() == 2);
                }
                case DASH_TRAIL -> {
                    spawnBurst(level, p1, 0.55f, 14, dark ? 0xDDFF2E88 : 0xDDAA66FF, dark ? 0xFFB81860 : 0xFF7828C8, true);
                    spawnBurst(level, p2, 0.65f, 16, dark ? 0xEEFF4098 : 0xEE92E8FF, dark ? 0xFFC01868 : 0xFF3898D8, true);
                }
                case PORTAL_STEP -> {
                    spawnBurst(level, p1, 0.65f, 18, 0xDDFFB838, 0xFFAA24B8, true);
                    spawnBurst(level, p2, 0.70f, 20, 0xEECC44FF, 0xFFCC7818, true);
                }
                case DEMON_SUMMON -> {
                    spawnBurst(level, p1, 0.85f, 24, 0xEEFF5822, 0xFFB81858, true);
                }
                case DEMON_SLAM -> {
                    spawnBurst(level, p1, 1.05f, 28, dark ? 0xEEFF2678 : 0xEEFF6C24, dark ? 0xFFB81458 : 0xFFC83414, true);
                }
                case DEMON_GRIP -> {
                    spawnBurst(level, p1, 0.55f, 12, 0xDDCC32FF, 0xFF9618C0, false);
                }
                case DARKCHYLDE_BURST -> {
                    spawnBurst(level, p1, 1.35f, 44, 0xEEFF2478, 0xFFC01458, true);
                }
            }
        } catch (Throwable ignored) {}
    }

    static void spawnPortalAmbient(ClientLevel level, Vec3 pos) {
        try {
            spawnBurst(level, pos.add(0, 1.05, 0), 0.28f, 3, 0xBBFFB83C, 0xFF9C20B8, false);
        } catch (Throwable ignored) {}
    }

    private static void spawnBurst(ClientLevel level, Vec3 pos, float scale, int count, int mainArgb, int bloomRgb, boolean trails) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(8);
        c.setLooping(false);
        c.setMaxParticles(Math.max(16, count * 2));
        c.setStartLifetime(new RandomConstant(8, 16, false));
        c.setStartSpeed(new RandomConstant(0.16f * scale, 0.48f * scale, true));
        float sz = Mth.clamp(0.13f * scale, 0.09f, 0.30f);
        c.setStartSize(new NumberFunction3(sz, sz, sz));
        c.setStartColor(new Color(mainArgb));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Sphere sp = new Sphere();
        sp.setRadius(Math.max(0.12f, 0.28f * scale));
        c.shape.setShape(sp);

        int fadeEnd = mainArgb & 0x00FFFFFF;
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xEEFFF2E0, mainArgb, fadeEnd));
        c.lights.setEnable(true);
        if (trails) {
            c.trails.setEnable(true);
            c.trails.setRatio(0.45f);
            c.trails.setLifetime(new Constant(0.24f));
            c.trails.setDieWithParticles(true);
            c.trails.config.setWidthOverTrail(new Constant(sz * 0.48f));
            c.trails.config.setColorOverTrail(gradient(mainArgb, fadeEnd));
            c.trails.config.lights.setEnable(true);
            c.trails.config.renderer.setBloomEffect(false);
            c.trails.config.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.trails.config.material);
        }
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);
        IEffect eff = () -> level;
        emitter.emmit(eff, new Vector3f((float) pos.x, (float) pos.y, (float) pos.z), null, null);
    }

    private static void spawnCone(ClientLevel level, Vec3 pos, Vec3 dir, int count, float scale, int mainArgb, int bloomRgb) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(8);
        c.setLooping(false);
        c.setMaxParticles(count + 8);
        c.setStartLifetime(new RandomConstant(7, 13, false));
        c.setStartSpeed(new RandomConstant(0.42f * scale, 1.05f * scale, true));
        float sz = 0.18f * scale;
        c.setStartSize(new NumberFunction3(sz, sz, sz));
        c.setStartColor(new Color(mainArgb));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Cone cone = new Cone();
        cone.setRadius(0.22f);
        cone.setAngle(26.0f);
        c.shape.setShape(cone);

        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xEEFFF6E0, mainArgb, mainArgb & 0x00FFFFFF));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);

        Quaternionf rot = new Quaternionf().rotationTo(
            new Vector3f(0, 1, 0), new Vector3f((float) dir.x, (float) dir.y, (float) dir.z));
        IEffect eff = () -> level;
        emitter.emmit(eff, new Vector3f((float) pos.x, (float) pos.y, (float) pos.z), rot, null);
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
            float a = ((c >>> 24) & 0xFF) / 255.0f;
            float r = ((c >>> 16) & 0xFF) / 255.0f;
            float gr = ((c >>> 8) & 0xFF) / 255.0f;
            float b = (c & 0xFF) / 255.0f;
            gc.addAlpha(t, a);
            gc.addRGB(t, r, gr, b);
        }
        return g;
    }
}
