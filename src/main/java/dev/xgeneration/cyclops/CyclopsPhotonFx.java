package dev.xgeneration.cyclops;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamConfig;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamEmitter;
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
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Dot;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Native Low-Drag-MC Photon VFX engine for Cyclops:
 *  - Unreal Bloom post-processing beams (scrolling laser.png + glowing outer aura + blazing core)
 *  - Live per-frame first-person & third-person origin tracking so beams are unmistakable straight ahead in 1st person
 *  - Photon ParticleEmitter bursts with TrailsSetting (ruby plasma sparks, bounce flashes, impact flares)
 *  - 360-degree spherical Thermal Vent steam & glowing ember burst (zero awkward thin lines!)
 *  - Wide-angle sweep energy spray, Kinetic Recoil blast cone, and Visor-Off full-power converging vortex + plasma storm
 */
public final class CyclopsPhotonFx {
    private static final ResourceLocation TEX_LASER = new ResourceLocation("photon", "textures/particle/laser.png");
    private static final ResourceLocation TEX_RING = new ResourceLocation("photon", "textures/particle/ring.png");
    private static final ResourceLocation TEX_SMOKE = new ResourceLocation("photon", "textures/particle/smoke.png");
    private static final ResourceLocation TEX_TAIL = new ResourceLocation("photon", "textures/particle/kila_tail.png");

    // Live sustained Photon beams keyed by ownerId so sustained firing smoothly updates without stacking
    private static final Map<Integer, SustainedBeam> SUSTAINED = new HashMap<>();

    private CyclopsPhotonFx() {}

    static void clear() {
        for (SustainedBeam sb : SUSTAINED.values()) {
            sb.destroy();
        }
        SUSTAINED.clear();
    }

    /** Computes an eye/visor origin that looks sleek & centered in both 1st person and 3rd person. */
    static Vec3 computeBeamOrigin(ClientLevel level, int ownerId, Vec3 fallback, float pt) {
        Entity owner = level.getEntity(ownerId);
        if (!(owner instanceof LivingEntity liv) || !liv.isAlive()) return fallback;
        Minecraft mc = Minecraft.getInstance();
        Vec3 eye = liv.getEyePosition(pt);
        Vec3 look = liv.getViewVector(pt).normalize();
        if (owner == mc.player && mc.options.getCameraType().isFirstPerson()) {
            Vec3 worldUp = Math.abs(look.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
            Vec3 right = look.cross(worldUp).normalize();
            Vec3 camUp = right.cross(look).normalize();
            return eye.add(look.scale(0.55)).subtract(camUp.scale(0.18));
        }
        return eye.add(look.scale(0.32)).add(0, -0.05, 0);
    }

    /** Sleek camera-distance width multiplier so 1st-person beams stay razor-sharp without filling the viewport. */
    private static float visualScaleFor(ClientLevel level, int ownerId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == ownerId && mc.options.getCameraType().isFirstPerson()) {
            return 0.42f;
        }
        return 0.85f;
    }

    /** Called when a BeamPacket arrives on the client. Spawns or updates Photon Unreal Bloom emitters. */
    static void onPacket(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        if (level == null || pkt.points().isEmpty()) return;
        try {
            switch (pkt.kind()) {
                case BEAM, VISOR_OFF -> handleSustainedBeam(level, pkt);
                case LANCE -> handleOneShotBeam(level, pkt, true);
                case RECOIL_PULSE -> handleRecoilBurst(level, pkt);
                case RICOCHET -> handleRicochet(level, pkt);
                case WIDE_SWEEP -> handleWideSweep(level, pkt);
                case VENT_RING -> handleThermalVent(level, pkt);
            }
        } catch (Throwable ignored) {
            // Never crash rendering if a third-party graphics context/shader pack interferes
        }
    }

    private static void handleSustainedBeam(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        if (pkt.points().size() < 2) return;
        boolean ult = pkt.kind() == CyclopsFx.Kind.VISOR_OFF;
        int ownerId = pkt.ownerId();
        Vec3 to = pkt.points().get(1);
        float radius = pkt.radius();
        int dur = Math.max(4, pkt.durationTicks() + 1);
        long expireAt = level.getGameTime() + dur;

        SustainedBeam existing = SUSTAINED.get(ownerId);
        if (existing != null && existing.isAlive() && existing.ult == ult) {
            existing.refresh(to, radius, expireAt);
        } else {
            if (existing != null) existing.destroy();
            SustainedBeam created = new SustainedBeam(level, ownerId, pkt.points().get(0), to, radius, expireAt, ult);
            created.start();
            SUSTAINED.put(ownerId, created);
        }

        // Periodic impact plasma sparks & muzzle flare via Photon
        if ((level.getGameTime() & 1) == 0) {
            spawnImpactBurst(level, to, ult ? radius * 1.45f : radius * 0.95f, ult ? 18 : 8, ult);
            Vec3 muzzle = computeBeamOrigin(level, ownerId, pkt.points().get(0), 1.0f);
            spawnMuzzleFlare(level, muzzle, ult ? 0.55f : Math.max(0.22f, radius * 0.65f), ult);
        }
    }

    private static void handleOneShotBeam(ClientLevel level, CyclopsFx.BeamPacket pkt, boolean lance) {
        if (pkt.points().size() < 2) return;
        Vec3 from = computeBeamOrigin(level, pkt.ownerId(), pkt.points().get(0), 1.0f);
        Vec3 to = pkt.points().get(1);
        int dur = Math.max(8, pkt.durationTicks());

        // Keep Photon's Unreal Bloom aura sleek along the flat slit beam so it never looks like a round tube
        float vs = visualScaleFor(level, pkt.ownerId());
        emitTrackingBeam(level, pkt.ownerId(), from, to, pkt.radius() * vs * (lance ? 0.72f : 0.85f), dur,
            0xCCFF1A94, 0xFFFF249C, 2.5f, true);
        emitTrackingBeam(level, pkt.ownerId(), from, to, pkt.radius() * vs * (lance ? 0.30f : 0.36f), dur,
            0xFFFFECFA, 0xFFFF78CC, 3.6f, true);

        spawnMuzzleFlare(level, from, lance ? 0.62f : 0.36f, lance);
        spawnImpactBurst(level, to, lance ? 1.35f : 0.85f, lance ? 26 : 14, lance);
        spawnShockRing(level, to, lance ? 2.4f : 1.4f, 10, 0xFFFF2CA4);
    }

    private static void handleRecoilBurst(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        if (pkt.points().size() < 2) return;
        Vec3 from = computeBeamOrigin(level, pkt.ownerId(), pkt.points().get(0), 1.0f);
        Vec3 to = pkt.points().get(1);
        int dur = Math.max(8, pkt.durationTicks());
        float vs = visualScaleFor(level, pkt.ownerId());
        emitTrackingBeam(level, pkt.ownerId(), from, to, pkt.radius() * vs * 0.85f, dur, 0xDDFF209C, 0xFFFF249E, 2.6f, false);
        emitTrackingBeam(level, pkt.ownerId(), from, to, pkt.radius() * vs * 0.36f, dur, 0xFFFFEEFA, 0xFFFF84D2, 3.6f, false);

        // Explosive impact shock ring + upward-rebounding plasma embers
        spawnImpactBurst(level, to, 1.35f, 22, true);
        spawnShockRing(level, to, 2.8f, 12, 0xFFFF28A2);
        spawnConeBlast(level, from, to.subtract(from).normalize(), 16, 0.7f);
    }

    private static void handleRicochet(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        List<Vec3> pts = pkt.points();
        if (pts.size() < 2) return;
        int dur = Math.max(12, pkt.durationTicks());
        for (int i = 0; i < pts.size() - 1; i++) {
            Vec3 a = (i == 0) ? computeBeamOrigin(level, pkt.ownerId(), pts.get(0), 1.0f) : pts.get(i);
            Vec3 b = pts.get(i + 1);
            float mult = 1.0f + i * 0.18f;
            emitStaticBeam(level, a, b, pkt.radius() * 2.2f * mult, dur, 0xEEFF209C, 0xFFFF249E, 1.9f);
            emitStaticBeam(level, a, b, pkt.radius() * 0.92f * mult, dur, 0xFFFFECFA, 0xFFFF84D0, 2.8f);
            // Dazzling bounce flare + shockwave ring at every wall reflection node!
            spawnImpactBurst(level, b, 0.95f * mult, 16, i >= 1);
            spawnShockRing(level, b, 1.65f * mult, 10, 0xFFFF38AE);
        }
    }

    /**
     * Wide-Angle Sweep (广角横扫) Photon VFX:
     *  - ZERO multiple fork-like rays!
     *  - ONE single Unreal-Bloom beam that smoothly sweeps from -34 deg (left) to +34 deg (right)
     *    synchronized 1:1 with Cyclops's turning head, plus trailing plasma embers along the cut!
     */
    private static void handleWideSweep(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        if (pkt.points().size() < 2) return;
        Vec3 fallbackFrom = pkt.points().get(0);
        Vec3 from = computeBeamOrigin(level, pkt.ownerId(), fallbackFrom, 1.0f);
        Vec3 dir = pkt.points().get(1).subtract(fallbackFrom);
        double reach = Math.max(4.0, dir.length());
        Vec3 forward = dir.normalize();
        Vec3 worldUp = Math.abs(forward.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 right = forward.cross(worldUp).normalize();
        int dur = Math.max(10, pkt.durationTicks());
        long startTick = level.getGameTime();
        int ownerId = pkt.ownerId();
        float vs = visualScaleFor(level, ownerId);

        // ONE sweeping Unreal-Bloom outer glow + ONE hot inner core sweeping from -34° to +34°
        Vec3 startRay = forward.scale(Math.cos(Math.toRadians(-34.0)))
            .add(right.scale(Math.sin(Math.toRadians(-34.0)))).normalize();
        Vec3 startTip = from.add(startRay.scale(reach));

        BeamEmitter outer = makeBeamEmitter(from, startTip, 0.72f * vs, dur, 0xCCFF1E98, 0xFFFF229C, 3.0f, false);
        BeamEmitter core = makeBeamEmitter(from, startTip, 0.30f * vs, dur, 0xFFFFECFA, 0xFFFF7CD0, 4.2f, false);

        IEffect sweepEffect = new IEffect() {
            private long lastSparkTick = -1;

            @Override
            public Level getLevel() {
                return level;
            }

            @Override
            public void updateFXObjectFrame(IFXObject obj, float pt) {
                float age = (level.getGameTime() - startTick) + pt;
                float prog = Mth.clamp(age / dur, 0.0f, 1.0f);
                // Smooth cubic ease-in-out matching CyclopsAnimation.animateWideSweep (-34° -> +34°)
                float eased = prog < 0.5f ? 4f * prog * prog * prog : 1f - (float) Math.pow(-2f * prog + 2f, 3) / 2f;
                double angle = Math.toRadians(Mth.lerp(eased, -34.0f, 34.0f));
                Vec3 liveFrom = computeBeamOrigin(level, ownerId, fallbackFrom, pt);
                Vec3 ray = forward.scale(Math.cos(angle)).add(right.scale(Math.sin(angle))).normalize();
                Vec3 tip = liveFrom.add(ray.scale(reach));

                obj.updatePos(toVec3f(liveFrom));
                if (obj instanceof BeamEmitter be) {
                    be.getConfig().getEnd().set(
                        (float) (tip.x - liveFrom.x), (float) (tip.y - liveFrom.y), (float) (tip.z - liveFrom.z));
                }

                // Spawn glowing bloom spark trail along the sweeping cut once per tick
                long now = level.getGameTime();
                if (obj == core && now != lastSparkTick && prog < 0.95f) {
                    lastSparkTick = now;
                    spawnImpactBurst(level, liveFrom.add(ray.scale(reach * 0.55)), 0.65f, 6, true);
                    spawnImpactBurst(level, tip, 0.75f, 6, false);
                }
            }
        };

        Vector3f originVec = toVec3f(from);
        outer.emmit(sweepEffect, originVec, null, null);
        core.emmit(sweepEffect, originVec, null, null);
        spawnMuzzleFlare(level, from, 0.65f, true);
    }

    /**
     * Thermal Vent (散热排压) Photon VFX:
     *  - Zero weird polygonal lines!
     *  - Dense 360° spherical billowing white-warm steam cloud burst (smoke.png)
     *  - Radiant bloom glowing ruby-amber thermal embers with trails bursting outward from the player
     *  - Soft expanding crimson heat-haze flash at the core
     */
    private static void handleThermalVent(ClientLevel level, CyclopsFx.BeamPacket pkt) {
        Vec3 center = pkt.points().get(0);
        float radius = Mth.clamp(pkt.radius(), 4.0f, 10.0f);
        float speedScale = radius * 0.115f;

        // 1. Billowing white-warm pressurized steam sphere (soft translucent smoke.png)
        ParticleEmitter steam = new ParticleEmitter();
        ParticleConfig sc = steam.config;
        sc.setDuration(14);
        sc.setLooping(false);
        sc.setMaxParticles(120);
        sc.setStartLifetime(new RandomConstant(16, 26, false));
        sc.setStartSpeed(new RandomConstant(speedScale * 0.55f, speedScale * 1.15f, true));
        sc.setStartSize(new NumberFunction3(
            new RandomConstant(0.55f, 1.15f, true),
            new RandomConstant(0.55f, 1.15f, true),
            new RandomConstant(0.55f, 1.15f, true)));
        sc.setStartColor(new Color(0xCCFFE8F6));
        sc.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst steamBurst = new EmissionSetting.Burst();
        steamBurst.time = 0;
        steamBurst.setCount(new Constant(48));
        steamBurst.cycles = 1;
        steamBurst.probability = 1.0f;
        sc.emission.setBursts(List.of(steamBurst));

        Sphere steamSphere = new Sphere();
        steamSphere.setRadius(0.65f);
        steamSphere.setRadiusThickness(0.25f);
        sc.shape.setShape(steamSphere);

        sc.colorOverLifetime.setEnable(true);
        sc.colorOverLifetime.setColor(gradient(0xD8FFF0FA, 0xAAFF98D4, 0x00FF44AA));
        sc.lights.setEnable(true);
        sc.renderer.setBloomEffect(false);
        sc.renderer.setLayer(RendererSetting.Layer.Translucent);
        sc.material.setMaterial(new TextureMaterial(TEX_SMOKE));
        sc.material.setCull(false);
        sc.material.setDepthMask(false);
        setAlphaBlend(sc.material);
        emitAt(level, steam, center);

        // 2. Blazing Unreal-Bloom ruby-orange thermal embers with streaks radiating in 360°
        ParticleEmitter embers = new ParticleEmitter();
        ParticleConfig ec = embers.config;
        ec.setDuration(12);
        ec.setLooping(false);
        ec.setMaxParticles(96);
        ec.setStartLifetime(new RandomConstant(12, 22, false));
        ec.setStartSpeed(new RandomConstant(speedScale * 0.9f, speedScale * 1.65f, true));
        ec.setStartSize(new NumberFunction3(
            new RandomConstant(0.18f, 0.36f, true),
            new RandomConstant(0.18f, 0.36f, true),
            new RandomConstant(0.18f, 0.36f, true)));
        ec.setStartColor(new Color(0xFFFF42B0));
        ec.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst emberBurst = new EmissionSetting.Burst();
        emberBurst.time = 0;
        emberBurst.setCount(new Constant(56));
        emberBurst.cycles = 1;
        emberBurst.probability = 1.0f;
        ec.emission.setBursts(List.of(emberBurst));

        Sphere emberSphere = new Sphere();
        emberSphere.setRadius(0.45f);
        emberSphere.setRadiusThickness(0.15f);
        ec.shape.setShape(emberSphere);

        ec.colorOverLifetime.setEnable(true);
        ec.colorOverLifetime.setColor(gradient(0xFFFFF0FA, 0xFFFF28A2, 0x00B00068));
        ec.lights.setEnable(true);
        ec.trails.setEnable(true);
        ec.trails.setRatio(0.45f);
        ec.trails.setLifetime(new Constant(0.28f));
        ec.trails.setDieWithParticles(true);
        ec.trails.config.setWidthOverTrail(new Constant(0.10f));
        ec.trails.config.setColorOverTrail(gradient(0xEEFF44B4, 0x00FF148E));
        ec.trails.config.lights.setEnable(true);
        ec.trails.config.renderer.setBloomEffect(true);
        ec.trails.config.renderer.setBloomColor(0xFFFF28A2);
        ec.trails.config.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(ec.trails.config.material);

        ec.renderer.setBloomEffect(true);
        ec.renderer.setBloomColor(0xFFFF28A2);
        ec.renderer.setLayer(RendererSetting.Layer.Translucent);
        ec.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(ec.material);
        emitAt(level, embers, center);
    }

    /** Called during Visor-Off charge-up (0.45s) to spawn converging bloom plasma sparks into the visor. */
    static void spawnVisorChargeVortex(ClientLevel level, Vec3 eyePos) {
        try {
            ParticleEmitter emitter = new ParticleEmitter();
            ParticleConfig c = emitter.config;
            c.setDuration(4);
            c.setLooping(false);
            c.setMaxParticles(40);
            c.setStartLifetime(new RandomConstant(6, 10, false));
            c.setStartSpeed(new RandomConstant(-0.22f, -0.10f, true)); // Negative speed pulls inward to visor!
            c.setStartSize(new NumberFunction3(0.14f, 0.14f, 0.14f));
            c.setStartColor(new Color(0xFFFF38AE));
            c.emission.setEmissionRate(new Constant(0));
            EmissionSetting.Burst b = new EmissionSetting.Burst();
            b.time = 0;
            b.setCount(new Constant(12));
            b.cycles = 1;
            b.probability = 1.0f;
            c.emission.setBursts(List.of(b));

            Sphere s = new Sphere();
            s.setRadius(1.25f);
            s.setRadiusThickness(0.1f);
            c.shape.setShape(s);

            c.colorOverLifetime.setEnable(true);
            c.colorOverLifetime.setColor(gradient(0x40FF1E9A, 0xFFFFECFA, 0x00FF24A0));
            c.lights.setEnable(true);
            c.renderer.setBloomEffect(true);
            c.renderer.setBloomColor(0xFFFF209C);
            c.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.material);
            emitAt(level, emitter, eyePos);
        } catch (Throwable ignored) {}
    }

    private static void spawnImpactBurst(ClientLevel level, Vec3 pos, float scale, int count, boolean withTrails) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(6);
        c.setLooping(false);
        c.setMaxParticles(Math.max(24, count * 2));
        c.setStartLifetime(new RandomConstant(7, 15, false));
        c.setStartSpeed(new RandomConstant(0.18f * scale, 0.52f * scale, true));
        float sz = Mth.clamp(0.14f * scale, 0.10f, 0.42f);
        c.setStartSize(new NumberFunction3(sz, sz, sz));
        c.setStartColor(new Color(0xFFFF4CB8));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Sphere sp = new Sphere();
        sp.setRadius(Math.max(0.12f, 0.25f * scale));
        c.shape.setShape(sp);

        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xFFFFF2FC, 0xFFFF24A0, 0x00A80066));
        c.lights.setEnable(true);
        if (withTrails) {
            c.trails.setEnable(true);
            c.trails.setRatio(0.45f);
            c.trails.setLifetime(new Constant(0.24f));
            c.trails.setDieWithParticles(true);
            c.trails.config.setWidthOverTrail(new Constant(sz * 0.55f));
            c.trails.config.setColorOverTrail(gradient(0xEEFF44B4, 0x00FF148E));
            c.trails.config.lights.setEnable(true);
            c.trails.config.renderer.setBloomEffect(true);
            c.trails.config.renderer.setBloomColor(0xFFFF249E);
            c.trails.config.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.trails.config.material);
        }
        c.renderer.setBloomEffect(true);
        c.renderer.setBloomColor(0xFFFF249E);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);
        emitAt(level, emitter, pos);
    }

    private static void spawnMuzzleFlare(ClientLevel level, Vec3 pos, float size, boolean intense) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(4);
        c.setLooping(false);
        c.setMaxParticles(8);
        c.setStartLifetime(new Constant(4));
        c.setStartSpeed(new Constant(0.01f));
        c.setStartSize(new NumberFunction3(size, size, size));
        c.setStartColor(new Color(intense ? 0xFFFFE4F8 : 0xEEFF3CB4));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(2));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        c.shape.setShape(new Dot());
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xFFFFECFA, 0xDDFF249E, 0x00FF0884));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(true);
        c.renderer.setBloomColor(0xFFFF249E);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_RING));
        setAdditive(c.material);
        emitAt(level, emitter, pos);
    }

    private static void spawnShockRing(ClientLevel level, Vec3 pos, float size, int lifetime, int bloomRgb) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(lifetime);
        c.setLooping(false);
        c.setMaxParticles(6);
        c.setStartLifetime(new Constant(lifetime));
        c.setStartSpeed(new Constant(0.0f));
        c.setStartSize(new NumberFunction3(size, size, size));
        c.setStartColor(new Color(0xFFFF3EB4));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(1));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        c.shape.setShape(new Dot());
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xFFFFE4F6, 0xDDFF24A0, 0x00B00068));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(true);
        c.renderer.setBloomColor(bloomRgb);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_RING));
        setAdditive(c.material);
        emitAt(level, emitter, pos);
    }

    private static void spawnConeBlast(ClientLevel level, Vec3 pos, Vec3 dir, int count, float scale) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(8);
        c.setLooping(false);
        c.setMaxParticles(count + 8);
        c.setStartLifetime(new RandomConstant(8, 14, false));
        c.setStartSpeed(new RandomConstant(0.45f * scale, 1.15f * scale, true));
        c.setStartSize(new NumberFunction3(0.22f * scale, 0.22f * scale, 0.22f * scale));
        c.setStartColor(new Color(0xFFFF38AE));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Cone cone = new Cone();
        cone.setRadius(0.25f);
        cone.setAngle(28.0f);
        c.shape.setShape(cone);

        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xFFFFECFA, 0xFFFF229C, 0x00A00060));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(true);
        c.renderer.setBloomColor(0xFFFF249E);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);

        // Align cone default +Y axis to fire direction
        org.joml.Quaternionf rot = new org.joml.Quaternionf().rotationTo(
            new Vector3f(0, 1, 0), new Vector3f((float) dir.x, (float) dir.y, (float) dir.z));
        IEffect eff = () -> level;
        emitter.emmit(eff, toVec3f(pos), rot, null);
    }

    private static BeamEmitter makeBeamEmitter(Vec3 from, Vec3 to, float width, int duration,
                                               int argb, int bloomArgb, float scrollRate, boolean looping) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(duration);
        cfg.setLooping(looping);
        cfg.getEnd().set((float) (to.x - from.x), (float) (to.y - from.y), (float) (to.z - from.z));
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(scrollRate));
        cfg.setColor(new Color(argb));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setBloomColor(bloomArgb);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(TEX_LASER));
        setAdditive(cfg.material);
        return beam;
    }

    private static void emitStaticBeam(ClientLevel level, Vec3 from, Vec3 to, float width, int duration,
                                       int argb, int bloomArgb, float scrollRate) {
        BeamEmitter beam = makeBeamEmitter(from, to, width, duration, argb, bloomArgb, scrollRate, false);
        IEffect eff = () -> level;
        beam.emmit(eff, toVec3f(from), null, null);
    }

    private static void emitTrackingBeam(ClientLevel level, int ownerId, Vec3 from, Vec3 to, float width, int duration,
                                         int argb, int bloomArgb, float scrollRate, boolean trackOrigin) {
        BeamEmitter beam = makeBeamEmitter(from, to, width, duration, argb, bloomArgb, scrollRate, false);
        IEffect eff = new IEffect() {
            @Override
            public Level getLevel() {
                return level;
            }

            @Override
            public void updateFXObjectFrame(IFXObject obj, float pt) {
                if (!trackOrigin) return;
                Vec3 liveFrom = computeBeamOrigin(level, ownerId, from, pt);
                obj.updatePos(toVec3f(liveFrom));
                beam.getConfig().getEnd().set(
                    (float) (to.x - liveFrom.x), (float) (to.y - liveFrom.y), (float) (to.z - liveFrom.z));
            }
        };
        beam.emmit(eff, toVec3f(from), null, null);
    }

    private static void emitAt(ClientLevel level, ParticleEmitter emitter, Vec3 pos) {
        IEffect eff = () -> level;
        emitter.emmit(eff, toVec3f(pos), null, null);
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

    private static void setAlphaBlend(MaterialSetting m) {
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

    private static Vector3f toVec3f(Vec3 v) {
        return new Vector3f((float) v.x, (float) v.y, (float) v.z);
    }

    /**
     * Live dual-rail + core Photon Unreal-Bloom enhancer aligned horizontally with Cyclops's visor slit.
     * Gives lush Unreal Bloom neon glow without turning the flat rectangular slit beam into a round cylinder!
     */
    private static final class SustainedBeam implements IEffect {
        private final ClientLevel level;
        private final int ownerId;
        private final Vec3 fallbackFrom;
        private final boolean ult;
        private Vec3 target;
        private float radius;
        private long expireTick;
        private BeamEmitter leftRail;
        private BeamEmitter rightRail;
        private BeamEmitter centerGlow;
        private boolean destroyed;

        SustainedBeam(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 target,
                      float radius, long expireTick, boolean ult) {
            this.level = level;
            this.ownerId = ownerId;
            this.fallbackFrom = fallbackFrom;
            this.target = target;
            this.radius = radius;
            this.expireTick = expireTick;
            this.ult = ult;
        }

        private Vec3 horizontalRight(Vec3 from) {
            Vec3 dir = target.subtract(from);
            if (dir.lengthSqr() < 1e-5) return new Vec3(1, 0, 0);
            Vec3 fwd = dir.normalize();
            Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
            return fwd.cross(worldUp).normalize();
        }

        void start() {
            Vec3 from = computeBeamOrigin(level, ownerId, fallbackFrom, 1.0f);
            float vs = visualScaleFor(level, ownerId);
            float railW = Math.max(0.08f, radius * vs * (ult ? 0.58f : 0.42f));
            float coreW = Math.max(0.10f, radius * vs * (ult ? 0.80f : 0.56f));

            // Left & right horizontal bloom edge rails + bright central pink plasma pulse (Oculus-safe bloom color!)
            leftRail = makeBeamEmitter(from, target, railW, 20, 0xAAFF1A94, 0xFFCC1078, ult ? 3.2f : 2.4f, true);
            rightRail = makeBeamEmitter(from, target, railW, 20, 0xAAFF1A94, 0xFFCC1078, ult ? 3.2f : 2.4f, true);
            centerGlow = makeBeamEmitter(from, target, coreW, 20, 0xDDFFECFA, 0xFFCC1480, ult ? 4.4f : 3.2f, true);

            Vector3f p = toVec3f(from);
            leftRail.emmit(this, p, null, null);
            rightRail.emmit(this, p, null, null);
            centerGlow.emmit(this, p, null, null);
        }

        void refresh(Vec3 newTarget, float newRadius, long newExpireTick) {
            this.target = newTarget;
            this.radius = newRadius;
            this.expireTick = newExpireTick;
            float vs = visualScaleFor(level, ownerId);
            float railW = Math.max(0.08f, radius * vs * (ult ? 0.58f : 0.42f));
            float coreW = Math.max(0.10f, radius * vs * (ult ? 0.80f : 0.56f));
            if (leftRail != null) leftRail.getConfig().setWidth(new Constant(railW));
            if (rightRail != null) rightRail.getConfig().setWidth(new Constant(railW));
            if (centerGlow != null) centerGlow.getConfig().setWidth(new Constant(coreW));
        }

        boolean isAlive() {
            return !destroyed && centerGlow != null && centerGlow.isAlive() && level.getGameTime() <= expireTick;
        }

        void destroy() {
            if (destroyed) return;
            destroyed = true;
            if (leftRail != null) leftRail.remove(true);
            if (rightRail != null) rightRail.remove(true);
            if (centerGlow != null) centerGlow.remove(true);
        }

        @Override
        public Level getLevel() {
            return level;
        }

        @Override
        public void updateFXObjectTick(IFXObject obj) {
            if (destroyed) return;
            Entity owner = level.getEntity(ownerId);
            if (level.getGameTime() > expireTick || !(owner instanceof LivingEntity liv) || !liv.isAlive()) {
                destroy();
                SUSTAINED.remove(ownerId, this);
            }
        }

        @Override
        public void updateFXObjectFrame(IFXObject obj, float pt) {
            if (destroyed) return;
            Vec3 from = computeBeamOrigin(level, ownerId, fallbackFrom, pt);
            Vec3 right = horizontalRight(from);
            float vs = visualScaleFor(level, ownerId);
            double startOff = Math.max(0.14, Math.min(0.32, radius * 0.35));
            double endOff = Math.max(0.22, radius * vs * (ult ? 1.15 : 0.92));

            Vec3 a = from;
            Vec3 b = target;
            if (obj == leftRail) {
                a = from.subtract(right.scale(startOff));
                b = target.subtract(right.scale(endOff));
            } else if (obj == rightRail) {
                a = from.add(right.scale(startOff));
                b = target.add(right.scale(endOff));
            }
            obj.updatePos(toVec3f(a));
            if (obj instanceof BeamEmitter be) {
                be.getConfig().getEnd().set(
                    (float) (b.x - a.x), (float) (b.y - a.y), (float) (b.z - a.z));
            }
        }
    }
}
