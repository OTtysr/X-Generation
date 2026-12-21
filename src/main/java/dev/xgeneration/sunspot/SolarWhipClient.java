package dev.xgeneration.sunspot;

import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Renders Solar Whip swept plasma blades and lingering residual flame arcs
 * using the same black-body fire palette and Photon spark texture as SolarPlume.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
final class SolarWhipClient {
    private SolarWhipClient() {}

    private static final ResourceLocation SPARK = ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
    private static final int MAX_CLIENT_ARCS = 240;
    private static final int[] TEMPERATURE = {0x6f1d0b, 0xbd3609, 0xf36616, 0xffa635, 0xffe39a, 0xffffdd};
    private static final BufferBuilder ALPHA_BUF = new BufferBuilder(262144);
    private static final BufferBuilder GLOW_BUF = new BufferBuilder(131072);

    private static final class Arc {
        final Level level;
        final int ownerId;
        final int slot;
        final Vec3 a;
        final Vec3 b;
        final Vec3 origin;
        final float prevReach;
        final float currReach;
        final float focus;
        final long bornTick;
        final int lifetime;
        final float intensity;
        final int seed;

        Arc(Level level, int ownerId, int slot, Vec3 a, Vec3 b, Vec3 origin,
            float prevReach, float currReach, float focus, long bornTick,
            int lifetime, float intensity, int seed) {
            this.level = level;
            this.ownerId = ownerId;
            this.slot = slot;
            this.a = a;
            this.b = b;
            this.origin = origin;
            this.prevReach = prevReach;
            this.currReach = currReach;
            this.focus = focus;
            this.bornTick = bornTick;
            this.lifetime = lifetime;
            this.intensity = intensity;
            this.seed = seed;
        }
    }

    private static final Deque<Arc> ARCS = new ArrayDeque<>();
    private static int seedSeq = 1;

    static void addArc(int playerId, int slot, Vec3 a, Vec3 b, Vec3 origin,
                       float prevReach, float currReach, float focus,
                       int lifetime, float intensity) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) return;
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        if (cam.distanceToSqr(a) > 96 * 96 && cam.distanceToSqr(b) > 96 * 96) return;

        while (ARCS.size() >= MAX_CLIENT_ARCS) ARCS.pollFirst();
        int seed = seedSeq++ * 137 + slot * 53;
        Arc arc = new Arc(level, playerId, slot, a, b, origin, prevReach, currReach,
                focus, level.getGameTime(), Math.max(20, lifetime), Mth.clamp(intensity, 0.2f, 1.5f), seed);
        ARCS.addLast(arc);

        // Tangential Photon spark burst flung along the sweep direction.
        if (cam.distanceToSqr(a.add(b).scale(0.5)) <= 64 * 64) {
            spawnSweepSparks(level, a, b, arc.intensity);
        }
    }

    private static void spawnSweepSparks(Level level, Vec3 a, Vec3 b, float intensity) {
        Vec3 mid = a.add(b).scale(0.5);
        Vec3 dir = b.subtract(a);
        double len = dir.length();
        Vec3 tangent = len > 1e-4 ? dir.scale(1.0 / len) : new Vec3(0, 1, 0);
        int count = Mth.clamp(Math.round(3f + 4f * intensity), 3, 8);

        var emitter = new ParticleEmitter();
        var c = emitter.config;
        c.setDuration(2);
        c.setLooping(false);
        c.setSimulationSpace(ParticleConfig.Space.World);
        c.setMaxParticles(count + 1);
        c.setStartLifetime(new Constant(11));
        c.setStartSpeed(new Constant(1));
        c.setStartSize(new NumberFunction3(1, 1, 1));
        c.emission.setEmissionRate(new Constant(0));
        var burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(count));
        burst.cycles = 1;
        burst.probability = 1;
        c.emission.setBursts(List.of(burst));
        c.shape.setShape((particle, owner, pos, rotation, scale) -> {
            var rng = particle.getRandomSource();
            double t = rng.nextDouble() - 0.5;
            Vec3 offset = dir.scale(t).add(
                    (rng.nextDouble() - 0.5) * 0.24,
                    (rng.nextDouble() - 0.5) * 0.24,
                    (rng.nextDouble() - 0.5) * 0.24);
            particle.setLocalPos(offset.toVector3f(), true);
            Vec3 vel = tangent.scale(0.09 + 0.14 * rng.nextDouble() * intensity)
                    .add((rng.nextDouble() - 0.5) * 0.05,
                            0.04 + 0.09 * rng.nextDouble(),
                            (rng.nextDouble() - 0.5) * 0.05);
            particle.setInternalVelocity(vel.toVector3f());
            particle.setInitialScale(new Vector3f(0.020f + rng.nextFloat() * 0.036f));
        });
        c.lights.setEnable(true);
        c.trails.setEnable(true);
        c.trails.setRatio(0.65f);
        c.trails.setLifetime(new Constant(0.24f));
        c.trails.setDieWithParticles(true);
        c.trails.config.setWidthOverTrail(new Constant(0.055f));
        c.trails.config.setColorOverTrail(colors(0xe8ffd878, 0xc0ff7a18, 0x008a240c));
        c.trails.config.lights.setEnable(true);
        c.trails.config.renderer.setBloomEffect(false);
        c.trails.config.material.setMaterial(new TextureMaterial(SPARK));
        var tblend = c.trails.config.material.getBlendMode();
        tblend.setEnableBlend(true);
        tblend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        tblend.setDstColorFactor(GlStateManager.DestFactor.ONE);
        tblend.setBlendFunc(BlendMode.BlendFuc.ADD);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(SPARK));
        c.material.setCull(false);
        c.material.setDepthTest(true);
        c.material.setDepthMask(false);
        var blend = c.material.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(GlStateManager.DestFactor.ONE);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(colors(0xf5ffffdd, 0xdcffba54, 0x90d94b16, 0x00602010));
        emitter.emmit(() -> level, mid.toVector3f(), null, null);
    }

    private static void spawnResidualEmber(Level level, Vec3 at) {
        var emitter = new ParticleEmitter();
        var c = emitter.config;
        c.setDuration(2);
        c.setLooping(false);
        c.setSimulationSpace(ParticleConfig.Space.World);
        c.setMaxParticles(2);
        c.setStartLifetime(new Constant(13));
        c.setStartSpeed(new Constant(1));
        c.setStartSize(new NumberFunction3(1, 1, 1));
        c.emission.setEmissionRate(new Constant(0));
        var burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(1));
        burst.cycles = 1;
        burst.probability = 1;
        c.emission.setBursts(List.of(burst));
        c.shape.setShape((particle, owner, pos, rotation, scale) -> {
            var rng = particle.getRandomSource();
            particle.setLocalPos(new Vector3f(
                    (rng.nextFloat() - 0.5f) * 0.14f,
                    rng.nextFloat() * 0.08f,
                    (rng.nextFloat() - 0.5f) * 0.14f), true);
            particle.setInternalVelocity(new Vector3f(
                    (rng.nextFloat() - 0.5f) * 0.028f,
                    0.045f + rng.nextFloat() * 0.055f,
                    (rng.nextFloat() - 0.5f) * 0.028f));
            particle.setInitialScale(new Vector3f(0.014f + rng.nextFloat() * 0.022f));
        });
        c.lights.setEnable(true);
        c.trails.setEnable(true);
        c.trails.setRatio(0.65f);
        c.trails.setLifetime(new Constant(0.24f));
        c.trails.setDieWithParticles(true);
        c.trails.config.setWidthOverTrail(new Constant(0.055f));
        c.trails.config.setColorOverTrail(colors(0xe8ffd878, 0xc0ff7a18, 0x008a240c));
        c.trails.config.lights.setEnable(true);
        c.trails.config.renderer.setBloomEffect(false);
        c.trails.config.material.setMaterial(new TextureMaterial(SPARK));
        var tblend = c.trails.config.material.getBlendMode();
        tblend.setEnableBlend(true);
        tblend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        tblend.setDstColorFactor(GlStateManager.DestFactor.ONE);
        tblend.setBlendFunc(BlendMode.BlendFuc.ADD);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(SPARK));
        c.material.setCull(false);
        c.material.setDepthTest(true);
        c.material.setDepthMask(false);
        var blend = c.material.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(GlStateManager.DestFactor.ONE);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(colors(0xd8ffe39a, 0xb0f36616, 0x558a240c, 0x0040160c));
        emitter.emmit(() -> level, at.toVector3f(), null, null);
    }

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ARCS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            ARCS.clear();
            return;
        }
        long now = level.getGameTime();
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        int spawned = 0;

        Iterator<Arc> it = ARCS.iterator();
        while (it.hasNext()) {
            Arc arc = it.next();
            if (arc.level != level || now - arc.bornTick >= arc.lifetime) {
                it.remove();
                continue;
            }
            float age = (float) (now - arc.bornTick) / arc.lifetime;
            if (spawned < 10 && age < 0.72f && ((now + arc.seed) & 3) == 0) {
                float u = unit(arc.seed + (int) now * 31);
                Vec3 pos = arc.a.lerp(arc.b, u).add(0, age * age * 0.55, 0);
                if (cam.distanceToSqr(pos) <= 56 * 56) {
                    spawnResidualEmber(level, pos);
                    spawned++;
                }
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ARCS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            ARCS.clear();
            return;
        }

        float pt = event.getPartialTick();
        float time = level.getGameTime() + pt;
        Vec3 cam = event.getCamera().getPosition();
        Matrix4f view = event.getPoseStack().last().pose();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        int localId = mc.player == null ? -1 : mc.player.getId();

        ALPHA_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        GLOW_BUF.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);

        RenderSystem.enableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);

        try {
            for (Arc arc : ARCS) {
                if (arc.level != level) continue;
                float age = (time - arc.bornTick) / arc.lifetime;
                if (age < 0f || age >= 1f) continue;

                boolean selfFp = firstPerson && arc.ownerId == localId;
                float intensity = arc.intensity;

                // Phase 1: Blazing swept plasma fan sheet (early lifetime only).
                if (age < 0.30f) {
                    float slashFade = (1f - smooth(age / 0.30f)) * Mth.clamp(0.70f + 0.30f * intensity, 0.7f, 1.15f);
                    drawSweepFan(arc, cam, view, slashFade, selfFp, time);
                }

                // Phase 2: Lingering floating residual flame ribbon along a -> b.
                drawResidualRibbon(arc, cam, view, age, selfFp, time);
            }

            ALPHA_BUF.setQuadSorting(VertexSorting.DISTANCE_TO_ORIGIN);
            var alphaBatch = ALPHA_BUF.endOrDiscardIfEmpty();
            if (alphaBatch != null) BufferUploader.drawWithShader(alphaBatch);

            var glowBatch = GLOW_BUF.endOrDiscardIfEmpty();
            if (glowBatch != null) {
                RenderSystem.blendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                        GlStateManager.DestFactor.ONE,
                        GlStateManager.SourceFactor.ZERO,
                        GlStateManager.DestFactor.ONE);
                BufferUploader.drawWithShader(glowBatch);
            }
        } finally {
            RenderSystem.defaultBlendFunc();
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
        }
    }

    private static void drawSweepFan(Arc arc, Vec3 cam, Matrix4f view,
                                     float fade, boolean selfFp, float time) {
        if (fade < 0.02f) return;
        Vec3 o = arc.origin.subtract(cam);
        Vec3 va = arc.a.subtract(cam);
        Vec3 vb = arc.b.subtract(cam);

        // Keep the swept blade out of the player's face in 1st person.
        float innerFrac = selfFp ? 0.30f : 0.20f;
        float midFrac = 0.68f;
        float outerFrac = 1.0f;

        Vec3 ia = o.lerp(va, innerFrac);
        Vec3 ib = o.lerp(vb, innerFrac);
        Vec3 ma = o.lerp(va, midFrac);
        Vec3 mb = o.lerp(vb, midFrac);

        float alphaBase = fade * (selfFp ? 128f : 162f);
        float pulse = 0.88f + 0.12f * Mth.sin(time * 0.9f + arc.seed);

        int leadHot = temperature(0.95f);
        int midWarm = temperature(0.70f);
        int tailDim = temperature(0.36f);

        // Outer hot crescent (mid -> tip) in alpha pass.
        quad(ALPHA_BUF, view, ma, mb, vb, va,
                tailDim, midWarm, leadHot, tailDim,
                0f, alphaBase * 0.72f * pulse, alphaBase * pulse, 0f);
        // Inner soft shimmer (inner -> mid) in alpha pass.
        quad(ALPHA_BUF, view, ia, ib, mb, ma,
                tailDim, midWarm, midWarm, tailDim,
                0f, 0f, alphaBase * 0.42f * pulse, 0f);

        // Crisp additive leading plasma edge along the outer crescent.
        float glowA = fade * (selfFp ? 96f : 132f) * pulse;
        quad(GLOW_BUF, view, ma, mb, vb, va,
                midWarm, leadHot, 0xffffdd, midWarm,
                0f, glowA * 0.30f, glowA, 0f);
    }

    private static void drawResidualRibbon(Arc arc, Vec3 cam, Matrix4f view,
                                           float age, boolean selfFp, float time) {
        Vec3 ab = arc.b.subtract(arc.a);
        double len = ab.length();
        if (len < 0.08) return;

        Vec3 tangent = ab.scale(1.0 / len);
        Vec3 up = new Vec3(0, 1, 0);
        Vec3 side = tangent.cross(up);
        if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
        else side = side.normalize();
        Vec3 ribbonUp = side.cross(tangent).normalize();
        if (ribbonUp.y < 0) ribbonUp = ribbonUp.scale(-1);

        // Fade in very quickly, then cool smoothly into dying embers & faint smoke.
        float lifeFade = smooth(age / 0.06f) * (1f - smooth((age - 0.55f) / 0.45f));
        if (lifeFade < 0.015f) return;

        float buoyancy = age * age * 0.62f;
        float spread = (float) SolarFire.spread(arc.focus);
        float baseWidth = (0.14f + spread * 0.24f + 0.07f * arc.intensity) * (1f + 0.35f * age);
        float heat = Mth.clamp(0.92f - 0.72f * age + 0.08f * unit(arc.seed + 7), 0f, 1f);
        float baseAlpha = lifeFade * (selfFp ? 148f : 185f) * (0.75f + 0.25f * Math.min(1f, arc.intensity));

        int segments = Mth.clamp((int) Math.ceil(len / 0.75), 3, 8);
        // Crossed dual planes (vertical curtain + tilted flame sheet) so it reads richly from every angle.
        for (int plane = 0; plane < 2; plane++) {
            Vec3 normal = plane == 0 ? ribbonUp : side.scale(0.82).add(ribbonUp.scale(0.57)).normalize();
            float planeMul = plane == 0 ? 1.0f : 0.74f;
            Vec3 prevC = null;
            float prevHalf = 0f;
            float prevFade = 0f;
            int prevHot = 0;
            int prevEdge = 0;

            for (int i = 0; i <= segments; i++) {
                float u = (float) i / segments;
                // Gentle flicker ripple along the burning ribbon.
                float sway = Mth.sin(time * 0.45f + u * 6.2f + arc.seed * 0.13f) * (0.04f + 0.09f * age);
                float lift = buoyancy * (0.85f + 0.3f * Mth.sin(u * Mth.PI));
                Vec3 p = arc.a.lerp(arc.b, u).subtract(cam)
                        .add(0, lift, 0)
                        .add(side.scale(sway));
                float taper = 0.68f + 0.32f * Mth.sin(u * Mth.PI);
                float half = baseWidth * taper * (plane == 0 ? 1.0f : 0.78f);
                float segAlpha = baseAlpha * planeMul * (0.52f + 0.48f * taper);
                float segHeat = heat - 0.10f * (1f - u) * age;
                int hotCol = temperature(segHeat + 0.12f);
                int edgeCol = age > 0.50f
                        ? mix(temperature(segHeat - 0.25f), 0x4b3b32, smooth((age - 0.50f) / 0.45f))
                        : temperature(segHeat - 0.28f);

                if (prevC != null) {
                    Vec3 p0 = prevC.add(normal.scale(-prevHalf));
                    Vec3 p1 = prevC.add(normal.scale(prevHalf));
                    Vec3 p2 = p.add(normal.scale(half));
                    Vec3 p3 = p.add(normal.scale(-half));

                    // Main alpha flame ribbon (center hot, outer edges taper to 0).
                    quad(ALPHA_BUF, view, p0, prevC, p, p3,
                            prevEdge, prevHot, hotCol, edgeCol,
                            0f, prevFade, segAlpha, 0f);
                    quad(ALPHA_BUF, view, prevC, p1, p2, p,
                            prevHot, prevEdge, edgeCol, hotCol,
                            prevFade, 0f, 0f, segAlpha);

                    // Additive core streak while still hot.
                    if (age < 0.72f) {
                        float glowFade = (1f - smooth(age / 0.72f)) * 0.46f;
                        float coreH0 = prevHalf * 0.48f;
                        float coreH1 = half * 0.48f;
                        Vec3 c0 = prevC.add(normal.scale(-coreH0));
                        Vec3 c1 = prevC.add(normal.scale(coreH0));
                        Vec3 c2 = p.add(normal.scale(coreH1));
                        Vec3 c3 = p.add(normal.scale(-coreH1));
                        int coreCol = temperature(segHeat + 0.25f);
                        quad(GLOW_BUF, view, c0, c1, c2, c3,
                                hotCol, coreCol, coreCol, hotCol,
                                prevFade * glowFade * 0.5f, prevFade * glowFade,
                                segAlpha * glowFade, segAlpha * glowFade * 0.5f);
                    }
                }
                prevC = p;
                prevHalf = half;
                prevFade = segAlpha;
                prevHot = hotCol;
                prevEdge = edgeCol;
            }
        }
    }

    private static void quad(VertexConsumer out, Matrix4f view,
                             Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                             int c0, int c1, int c2, int c3,
                             float a0, float a1, float a2, float a3) {
        emitVertex(out, view, p0, c0, a0);
        emitVertex(out, view, p1, c1, a1);
        emitVertex(out, view, p2, c2, a2);
        emitVertex(out, view, p3, c3, a3);
    }

    private static void emitVertex(VertexConsumer out, Matrix4f view, Vec3 p, int rgb, float alpha) {
        Vector3f v = view.transformPosition((float) p.x, (float) p.y, (float) p.z, new Vector3f());
        int a = Mth.clamp(Math.round(alpha), 0, 255);
        out.vertex(v.x, v.y, v.z)
                .color((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, a)
                .endVertex();
    }

    private static float smooth(float x) {
        x = Mth.clamp(x, 0f, 1f);
        return x * x * (3f - 2f * x);
    }

    private static float unit(int seed) {
        int x = seed * 0x9e3779b9;
        x = (x ^ (x >>> 16)) * 0x7feb352d;
        x = (x ^ (x >>> 15)) * 0x846ca68b;
        return ((x ^ (x >>> 16)) & 0xffff) / 65535f;
    }

    private static int temperature(float heat) {
        float at = Mth.clamp(heat, 0f, 1f) * (TEMPERATURE.length - 1);
        int idx = Math.min(Mth.floor(at), TEMPERATURE.length - 2);
        return mix(TEMPERATURE[idx], TEMPERATURE[idx + 1], at - idx);
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255));
        int g = Math.round(Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255));
        int bl = Math.round(Mth.lerp(t, a & 255, b & 255));
        return (r << 16) | (g << 8) | bl;
    }

    private static Gradient colors(int... values) {
        var g = new Gradient();
        var curve = g.getGradientColor();
        curve.getAP().clear();
        curve.getRP().clear();
        curve.getGP().clear();
        curve.getBP().clear();
        for (int i = 0; i < values.length; i++) {
            float t = (float) i / (values.length - 1);
            int v = values[i];
            curve.addAlpha(t, (v >>> 24) / 255f);
            curve.addRGB(t, ((v >>> 16) & 255) / 255f, ((v >>> 8) & 255) / 255f, (v & 255) / 255f);
        }
        return g;
    }
}
