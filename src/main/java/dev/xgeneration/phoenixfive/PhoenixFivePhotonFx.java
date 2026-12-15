package dev.xgeneration.phoenixfive;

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
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Oculus/Iris-safe Native Low-Drag-MC Photon 3D VFX engine for Phoenix Cyclops:
 *  - Balanced saturated Hot-Pink bloom (NEVER whites-out the screen under shader packs!)
 *  - Twin-eye sustained live-tracking Photon BeamEmitters for Continuous Laser (Left Eye + Right Eye)
 *  - Focused core Photon BeamEmitter + high-speed plasma spark trails + cone shockwaves for Phoenix's Wrath & Charged Laser Cannon
 *    (paired with true textured 3D volumetric cylinders/cones in PhoenixFiveVfx for colossal 4-5 block width!)
 *  - Single dynamic horizontal sweeping BeamEmitter + pink spark trail for Suppressing Laser Sweep
 *  - Chain-ricochet BeamEmitters + bounce shock rings at every refracted entity
 */
public final class PhoenixFivePhotonFx {
    private static final ResourceLocation TEX_LASER = new ResourceLocation("photon", "textures/particle/laser.png");
    private static final ResourceLocation TEX_RING = new ResourceLocation("photon", "textures/particle/ring.png");
    private static final ResourceLocation TEX_TAIL = new ResourceLocation("photon", "textures/particle/kila_tail.png");

    // Rich saturated Neon/Hot-Pink palette (tuned to glow vividly pink WITHOUT white-out under Oculus shaders!)
    private static final int PINK_OUTER = 0xAAFF1A8E;
    private static final int PINK_MID = 0xCCFF42AE;
    private static final int PINK_CORE = 0xEEFFE4F6;
    private static final int PINK_BLOOM = 0xFFCC1078;

    // Electric Hyper-Pink Palette for Dark Phoenix Form
    private static final int DARK_PINK_OUTER = 0xBBFF14B4;
    private static final int DARK_PINK_MID = 0xDDFF4ED6;
    private static final int DARK_PINK_CORE = 0xEEFFEEFF;
    private static final int DARK_PINK_BLOOM = 0xFFC810A4;

    private static final Map<Integer, TwinEyeSustained> TWIN_SUSTAINED = new HashMap<>();
    private static final Map<Integer, WrathCoreSustained> WRATH_SUSTAINED = new HashMap<>();

    private PhoenixFivePhotonFx() {}

    static void clear() {
        for (TwinEyeSustained s : TWIN_SUSTAINED.values()) s.destroy();
        for (WrathCoreSustained s : WRATH_SUSTAINED.values()) s.destroy();
        TWIN_SUSTAINED.clear();
        WRATH_SUSTAINED.clear();
    }

    /** Computes anatomical left & right eye world positions (clean in both 1st & 3rd person). */
    static Vec3[] computeEyeOrigins(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 target, float pt) {
        Entity owner = ownerId >= 0 ? level.getEntity(ownerId) : null;
        if (owner instanceof LivingEntity liv && liv.isAlive()) {
            Minecraft mc = Minecraft.getInstance();
            Vec3 eye = liv.getEyePosition(pt);
            Vec3 fwd = liv.getViewVector(pt).normalize();
            Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
            Vec3 right = fwd.cross(worldUp).normalize();
            Vec3 camUp = right.cross(fwd).normalize();
            if (owner == mc.player && mc.options.getCameraType().isFirstPerson()) {
                Vec3 center = eye.add(fwd.scale(0.46)).subtract(camUp.scale(0.11));
                return new Vec3[] {
                    center.subtract(right.scale(0.165)),
                    center.add(right.scale(0.165))
                };
            }
            Vec3 center = eye.add(fwd.scale(0.28)).add(0, -0.04, 0);
            return new Vec3[] {
                center.subtract(right.scale(0.145)),
                center.add(right.scale(0.145))
            };
        }
        Vec3 dir = target.subtract(fallbackFrom);
        Vec3 fwd = dir.lengthSqr() > 1e-5 ? dir.normalize() : new Vec3(0, 0, 1);
        Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
        Vec3 right = fwd.cross(worldUp).normalize();
        return new Vec3[] {
            fallbackFrom.subtract(right.scale(0.145)),
            fallbackFrom.add(right.scale(0.145))
        };
    }

    /** Computes forward visor muzzle origin (offset slightly forward so mega beams never swallow the player's head!). */
    static Vec3 computeCenterOrigin(ClientLevel level, int ownerId, Vec3 fallbackFrom, float pt) {
        Entity owner = ownerId >= 0 ? level.getEntity(ownerId) : null;
        if (!(owner instanceof LivingEntity liv) || !liv.isAlive()) return fallbackFrom;
        Minecraft mc = Minecraft.getInstance();
        Vec3 eye = liv.getEyePosition(pt);
        Vec3 fwd = liv.getViewVector(pt).normalize();
        if (owner == mc.player && mc.options.getCameraType().isFirstPerson()) {
            Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
            Vec3 right = fwd.cross(worldUp).normalize();
            Vec3 camUp = right.cross(fwd).normalize();
            return eye.add(fwd.scale(0.65)).subtract(camUp.scale(0.16));
        }
        return eye.add(fwd.scale(0.42)).add(0, -0.04, 0);
    }

    private static boolean isLocalOwner(int ownerId) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getId() == ownerId;
    }

    private static boolean isLocalFirstPerson(int ownerId) {
        return isLocalOwner(ownerId) && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    static void onBeam(ClientLevel level, PhoenixFiveFx.BeamPacket pkt) {
        if (level == null) return;
        try {
            Vec3 from = new Vec3(pkt.x1(), pkt.y1(), pkt.z1());
            Vec3 to = new Vec3(pkt.x2(), pkt.y2(), pkt.z2());
            boolean dark = pkt.darkPhoenix();
            switch (pkt.type()) {
                case CONTINUOUS_LASER -> handleTwinContinuous(level, pkt.ownerId(), from, to, pkt.scale(), dark);
                case WRATH_CONTINUOUS_LASER -> handleWrathMega(level, pkt.ownerId(), from, to, pkt.scale(), dark);
                case CHARGED_CANNON -> handleChargedCannon(level, pkt.ownerId(), from, to, pkt.scale(), dark);
                case RICOCHET_ARC -> handleRicochet(level, from, to, pkt.scale(), dark);
                case SUPPRESS_SWEEP -> handleSuppressSweep(level, pkt.ownerId(), from, to, dark);
                case FIRE_FINISHER, COCOON_BURST -> {
                    spawnImpactBurst(level, to, Math.max(0.85f, pkt.scale() * 0.35f), 20, true, dark);
                    spawnShockRing(level, to, Math.max(1.6f, pkt.scale() * 0.65f), 10, dark);
                }
                case EMBRACE_LIFT, WRATH_ASCEND, DARK_TRANSFORM, SUMMON_PILLAR -> {
                    spawnImpactBurst(level, from.add(0, 1.0, 0), 1.05f, 22, true, dark);
                }
            }
        } catch (Throwable ignored) {}
    }

    /** Twin-eye sustained Photon beams (Left Eye + Right Eye) with clean non-blinding bloom. */
    private static void handleTwinContinuous(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 to, float scale, boolean dark) {
        long expire = level.getGameTime() + 6;
        WrathCoreSustained oldWrath = WRATH_SUSTAINED.remove(ownerId);
        if (oldWrath != null) oldWrath.destroy();

        // The local geometric beam is frame-predicted. Keeping a second packet-aimed beam
        // leaves a conspicuous trailing line on every mouse turn.
        if (isLocalOwner(ownerId)) {
            TwinEyeSustained old = TWIN_SUSTAINED.remove(ownerId);
            if (old != null) old.destroy();
            return;
        }

        TwinEyeSustained existing = TWIN_SUSTAINED.get(ownerId);
        if (existing != null && existing.isAlive() && existing.dark == dark) {
            existing.refresh(to, scale, expire);
        } else {
            if (existing != null) existing.destroy();
            TwinEyeSustained created = new TwinEyeSustained(level, ownerId, fallbackFrom, to, scale, expire, dark);
            created.start();
            TWIN_SUSTAINED.put(ownerId, created);
        }
        if ((level.getGameTime() % 3) == 0) {
            spawnImpactBurst(level, to, 0.58f * scale, 7, false, dark);
        }
    }

    /** Phoenix's Wrath sustained Photon core stream + plasma trail sparks (zero screen white-out!). */
    private static void handleWrathMega(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 to, float scale, boolean dark) {
        long expire = level.getGameTime() + 6;
        TwinEyeSustained oldTwin = TWIN_SUSTAINED.remove(ownerId);
        if (oldTwin != null) oldTwin.destroy();

        if (isLocalOwner(ownerId)) {
            WrathCoreSustained old = WRATH_SUSTAINED.remove(ownerId);
            if (old != null) old.destroy();
            return;
        }

        WrathCoreSustained existing = WRATH_SUSTAINED.get(ownerId);
        if (existing != null && existing.isAlive() && existing.dark == dark) {
            existing.refresh(to, scale, expire);
        } else {
            if (existing != null) existing.destroy();
            WrathCoreSustained created = new WrathCoreSustained(level, ownerId, fallbackFrom, to, scale, expire, dark);
            created.start();
            WRATH_SUSTAINED.put(ownerId, created);
        }
        if ((level.getGameTime() % 3) == 0) {
            spawnImpactBurst(level, to, 1.35f, 14, true, dark);
            Vec3 muzzle = computeCenterOrigin(level, ownerId, fallbackFrom, 1.0f);
            Vec3 dir = to.subtract(muzzle);
            if (dir.lengthSqr() > 1.0) {
                spawnConeBlast(level, muzzle.add(dir.normalize().scale(0.8)), dir.normalize(), 8, 0.85f, dark);
            }
        }
    }

    /** Charged Laser Cannon Photon core stream + muzzle cone blast + explosive impact plasma trails! */
    private static void handleChargedCannon(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 to, float scale, boolean dark) {
        Vec3 from = computeCenterOrigin(level, ownerId, fallbackFrom, 1.0f);
        int dur = 24;
        float fpMult = isLocalFirstPerson(ownerId) ? 0.55f : 1.0f;
        float midW = (0.55f + 0.35f * scale) * fpMult;
        float coreW = midW * 0.48f;

        int midC = dark ? DARK_PINK_MID : PINK_MID;
        int coreC = dark ? DARK_PINK_CORE : PINK_CORE;
        int bloomC = dark ? DARK_PINK_BLOOM : PINK_BLOOM;

        // Crisp scrolling Photon core streams (outer colossal 3D plasma cylinder is rendered by PhoenixFiveVfx!)
        emitTrackingBeam(level, ownerId, from, to, midW, dur, midC, bloomC, 3.4f, false);
        emitTrackingBeam(level, ownerId, from, to, coreW, dur, coreC, bloomC, 4.8f, true);

        spawnImpactBurst(level, to, 1.25f + 0.45f * scale, 32, true, dark);
        spawnShockRing(level, to, 2.2f + 0.8f * scale, 14, dark);
        Vec3 dir = to.subtract(from);
        if (dir.lengthSqr() > 1.0) {
            spawnConeBlast(level, from.add(dir.normalize().scale(0.75)), dir.normalize(), 20, 0.85f + 0.30f * scale, dark);
        }
    }

    private static void handleRicochet(ClientLevel level, Vec3 from, Vec3 to, float scale, boolean dark) {
        int dur = 8;
        int midC = dark ? DARK_PINK_MID : PINK_MID;
        int coreC = dark ? DARK_PINK_CORE : PINK_CORE;
        int bloomC = dark ? DARK_PINK_BLOOM : PINK_BLOOM;

        emitStaticBeam(level, from, to, 0.28f * scale, dur, midC, bloomC, 2.6f, false);
        emitStaticBeam(level, from, to, 0.12f * scale, dur, coreC, bloomC, 3.6f, true);
        spawnImpactBurst(level, to, 0.58f * scale, 9, false, dark);
        spawnShockRing(level, to, 1.05f * scale, 7, dark);
    }

    private static void handleSuppressSweep(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 to, boolean dark) {
        Vec3 from = computeCenterOrigin(level, ownerId, fallbackFrom, 1.0f);
        Vec3 dir = to.subtract(fallbackFrom);
        double reach = Math.max(4.0, dir.length());
        Vec3 fwd = dir.normalize();
        Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 right = fwd.cross(worldUp).normalize();
        int dur = 14;
        long startTick = level.getGameTime();
        float fpMult = isLocalFirstPerson(ownerId) ? 0.52f : 1.0f;

        Vec3 startRay = fwd.scale(Math.cos(-0.78)).add(right.scale(Math.sin(-0.78))).normalize();
        Vec3 startTip = from.add(startRay.scale(reach));

        int outerC = dark ? DARK_PINK_OUTER : PINK_OUTER;
        int coreC = dark ? DARK_PINK_CORE : PINK_CORE;
        int bloomC = dark ? DARK_PINK_BLOOM : PINK_BLOOM;

        BeamEmitter outer = makeBeamEmitter(from, startTip, 0.55f * fpMult, dur, outerC, bloomC, 3.2f, false, false);
        BeamEmitter core = makeBeamEmitter(from, startTip, 0.24f * fpMult, dur, coreC, bloomC, 4.4f, false, true);

        IEffect sweepEffect = new IEffect() {
            private long lastSparkTick = -1;

            @Override
            public Level getLevel() {
                return level;
            }

            @Override
            public void updateFXObjectFrame(IFXObject obj, float pt) {
                float age = (level.getGameTime() - startTick) + pt;
                float sweep = Mth.clamp((age / dur) / 0.72f, 0f, 1f);
                float curAng = Mth.lerp(sweep, -0.78f, 0.78f);
                Vec3 liveFrom = computeCenterOrigin(level, ownerId, fallbackFrom, pt);
                Vec3 ray = fwd.scale(Mth.cos(curAng)).add(right.scale(Mth.sin(curAng))).normalize();
                Vec3 tip = liveFrom.add(ray.scale(reach));
                obj.updatePos(toVec3f(liveFrom));
                if (obj instanceof BeamEmitter be) {
                    be.getConfig().getEnd().set(
                        (float) (tip.x - liveFrom.x), (float) (tip.y - liveFrom.y), (float) (tip.z - liveFrom.z));
                }
                long now = level.getGameTime();
                if (obj == core && now != lastSparkTick && sweep < 0.98f) {
                    lastSparkTick = now;
                    spawnImpactBurst(level, liveFrom.add(ray.scale(reach * 0.55)), 0.65f, 6, true, dark);
                    spawnImpactBurst(level, tip, 0.72f, 6, false, dark);
                }
            }
        };

        Vector3f originVec = toVec3f(from);
        outer.emmit(sweepEffect, originVec, null, null);
        core.emmit(sweepEffect, originVec, null, null);
    }

    /** Inward-pulling pink plasma vortex while charging Charged Laser Cannon. */
    static void spawnChargeVortex(ClientLevel level, Vec3 eyePos, float chargeRatio, boolean dark) {
        try {
            ParticleEmitter emitter = new ParticleEmitter();
            ParticleConfig c = emitter.config;
            c.setDuration(4);
            c.setLooping(false);
            c.setMaxParticles(36);
            c.setStartLifetime(new RandomConstant(6, 10, false));
            c.setStartSpeed(new RandomConstant(-0.24f - 0.12f * chargeRatio, -0.10f, true));
            float sz = 0.12f + 0.08f * chargeRatio;
            c.setStartSize(new NumberFunction3(sz, sz, sz));
            c.setStartColor(new Color(dark ? DARK_PINK_MID : PINK_MID));
            c.emission.setEmissionRate(new Constant(0));
            EmissionSetting.Burst b = new EmissionSetting.Burst();
            b.time = 0;
            b.setCount(new Constant(8 + Math.round(10 * chargeRatio)));
            b.cycles = 1;
            b.probability = 1.0f;
            c.emission.setBursts(List.of(b));

            Sphere s = new Sphere();
            s.setRadius(0.95f + 0.75f * chargeRatio);
            s.setRadiusThickness(0.12f);
            c.shape.setShape(s);

            c.colorOverLifetime.setEnable(true);
            c.colorOverLifetime.setColor(gradient(
                dark ? 0x44FF18BE : 0x44FF1A94,
                0xDDFFDCF6,
                dark ? 0x00C0109A : 0x00B8106C));
            c.lights.setEnable(true);
            c.renderer.setBloomEffect(false);
            c.renderer.setLayer(RendererSetting.Layer.Translucent);
            c.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.material);
            emitAt(level, emitter, eyePos);
        } catch (Throwable ignored) {}
    }

    private static void spawnImpactBurst(ClientLevel level, Vec3 pos, float scale, int count, boolean withTrails, boolean dark) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(7);
        c.setLooping(false);
        c.setMaxParticles(Math.max(20, count * 2));
        c.setStartLifetime(new RandomConstant(8, 15, false));
        c.setStartSpeed(new RandomConstant(0.18f * scale, 0.50f * scale, true));
        float sz = Mth.clamp(0.13f * scale, 0.10f, 0.36f);
        c.setStartSize(new NumberFunction3(sz, sz, sz));
        c.setStartColor(new Color(dark ? DARK_PINK_MID : PINK_MID));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Sphere sp = new Sphere();
        sp.setRadius(Math.max(0.12f, 0.24f * scale));
        c.shape.setShape(sp);

        int bloom = dark ? DARK_PINK_BLOOM : PINK_BLOOM;
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xEEFFE8F8, dark ? 0xDDFF2EC4 : 0xDDFF2496, 0x00A0005C));
        c.lights.setEnable(true);
        if (withTrails) {
            c.trails.setEnable(true);
            c.trails.setRatio(0.45f);
            c.trails.setLifetime(new Constant(0.26f));
            c.trails.setDieWithParticles(true);
            c.trails.config.setWidthOverTrail(new Constant(sz * 0.50f));
            c.trails.config.setColorOverTrail(gradient(dark ? 0xCCFF40CC : 0xCCFF38A2, 0x00A80060));
            c.trails.config.lights.setEnable(true);
            c.trails.config.renderer.setBloomEffect(false);
            c.trails.config.material.setMaterial(new TextureMaterial(TEX_TAIL));
            setAdditive(c.trails.config.material);
        }
        c.renderer.setBloomEffect(true);
        c.renderer.setBloomColor(bloom);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);
        emitAt(level, emitter, pos);
    }

    private static void spawnShockRing(ClientLevel level, Vec3 pos, float size, int lifetime, boolean dark) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(lifetime);
        c.setLooping(false);
        c.setMaxParticles(4);
        c.setStartLifetime(new Constant(lifetime));
        c.setStartSpeed(new Constant(0.0f));
        c.setStartSize(new NumberFunction3(size, size, size));
        c.setStartColor(new Color(dark ? DARK_PINK_MID : PINK_MID));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(1));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        c.shape.setShape(new Dot());
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xCCFFE0F4, dark ? 0xAAFF24BC : 0xAAFF2090, 0x00A0005C));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_RING));
        setAdditive(c.material);
        emitAt(level, emitter, pos);
    }

    private static void spawnConeBlast(ClientLevel level, Vec3 pos, Vec3 dir, int count, float scale, boolean dark) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(8);
        c.setLooping(false);
        c.setMaxParticles(count + 6);
        c.setStartLifetime(new RandomConstant(7, 13, false));
        c.setStartSpeed(new RandomConstant(0.45f * scale, 1.15f * scale, true));
        c.setStartSize(new NumberFunction3(0.20f * scale, 0.20f * scale, 0.20f * scale));
        c.setStartColor(new Color(dark ? DARK_PINK_MID : PINK_MID));
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = 0;
        b.setCount(new Constant(count));
        b.cycles = 1;
        b.probability = 1.0f;
        c.emission.setBursts(List.of(b));

        Cone cone = new Cone();
        cone.setRadius(0.24f * scale);
        cone.setAngle(28.0f);
        c.shape.setShape(cone);

        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(0xDDFFE4F6, dark ? 0xCCFF24BC : 0xCCFF1E8E, 0x00980054));
        c.lights.setEnable(true);
        c.renderer.setBloomEffect(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.material.setMaterial(new TextureMaterial(TEX_TAIL));
        setAdditive(c.material);

        Quaternionf rot = new Quaternionf().rotationTo(
            new Vector3f(0, 1, 0), new Vector3f((float) dir.x, (float) dir.y, (float) dir.z));
        IEffect eff = () -> level;
        emitter.emmit(eff, toVec3f(pos), rot, null);
    }

    private static BeamEmitter makeBeamEmitter(Vec3 from, Vec3 to, float width, int duration,
                                               int argb, int bloomArgb, float scrollRate, boolean looping, boolean bloom) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(duration);
        cfg.setLooping(looping);
        cfg.getEnd().set((float) (to.x - from.x), (float) (to.y - from.y), (float) (to.z - from.z));
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(scrollRate));
        cfg.setColor(new Color(argb));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(bloom);
        if (bloom) cfg.renderer.setBloomColor(bloomArgb);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(TEX_LASER));
        setAdditive(cfg.material);
        return beam;
    }

    private static void emitStaticBeam(ClientLevel level, Vec3 from, Vec3 to, float width, int duration,
                                       int argb, int bloomArgb, float scrollRate, boolean bloom) {
        BeamEmitter beam = makeBeamEmitter(from, to, width, duration, argb, bloomArgb, scrollRate, false, bloom);
        IEffect eff = () -> level;
        beam.emmit(eff, toVec3f(from), null, null);
    }

    private static void emitTrackingBeam(ClientLevel level, int ownerId, Vec3 from, Vec3 to, float width, int duration,
                                         int argb, int bloomArgb, float scrollRate, boolean bloom) {
        BeamEmitter beam = makeBeamEmitter(from, to, width, duration, argb, bloomArgb, scrollRate, false, bloom);
        IEffect eff = new IEffect() {
            @Override
            public Level getLevel() {
                return level;
            }

            @Override
            public void updateFXObjectFrame(IFXObject obj, float pt) {
                Vec3 liveFrom = computeCenterOrigin(level, ownerId, from, pt);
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

    /** Live sustained Twin-Eye Photon beams (Left Eye + Right Eye firing simultaneously!). */
    private static final class TwinEyeSustained implements IEffect {
        private final ClientLevel level;
        private final int ownerId;
        private final Vec3 fallbackFrom;
        private final boolean dark;
        private Vec3 target;
        private float scale;
        private long expireTick;
        private BeamEmitter leftCore, rightCore;
        private boolean destroyed;

        TwinEyeSustained(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 target,
                         float scale, long expireTick, boolean dark) {
            this.level = level;
            this.ownerId = ownerId;
            this.fallbackFrom = fallbackFrom;
            this.target = target;
            this.scale = scale;
            this.expireTick = expireTick;
            this.dark = dark;
        }

        void start() {
            Vec3[] eyes = computeEyeOrigins(level, ownerId, fallbackFrom, target, 1.0f);
            float fpMult = isLocalFirstPerson(ownerId) ? 0.55f : 1.0f;
            float w = 0.14f * scale * fpMult;
            int coreC = dark ? DARK_PINK_CORE : PINK_CORE;
            int bloomC = dark ? DARK_PINK_BLOOM : PINK_BLOOM;

            leftCore = makeBeamEmitter(eyes[0], target, w, 20, coreC, bloomC, 3.6f, true, true);
            rightCore = makeBeamEmitter(eyes[1], target, w, 20, coreC, bloomC, 3.6f, true, true);
            leftCore.emmit(this, toVec3f(eyes[0]), null, null);
            rightCore.emmit(this, toVec3f(eyes[1]), null, null);
        }

        void refresh(Vec3 newTarget, float newScale, long newExpire) {
            this.target = newTarget;
            this.scale = newScale;
            this.expireTick = newExpire;
        }

        boolean isAlive() {
            return !destroyed && leftCore != null && leftCore.isAlive() && level.getGameTime() <= expireTick;
        }

        void destroy() {
            if (destroyed) return;
            destroyed = true;
            if (leftCore != null) leftCore.remove(true);
            if (rightCore != null) rightCore.remove(true);
        }

        @Override
        public Level getLevel() {
            return level;
        }

        @Override
        public void updateFXObjectTick(IFXObject obj) {
            if (destroyed) return;
            Entity owner = ownerId >= 0 ? level.getEntity(ownerId) : null;
            if (level.getGameTime() > expireTick || (ownerId >= 0 && (!(owner instanceof LivingEntity liv) || !liv.isAlive()))) {
                destroy();
                TWIN_SUSTAINED.remove(ownerId, this);
            }
        }

        @Override
        public void updateFXObjectFrame(IFXObject obj, float pt) {
            if (destroyed) return;
            Vec3 renderTarget = PhoenixFiveVfx.sustainedTarget(ownerId, target, pt, false);
            Vec3[] eyes = computeEyeOrigins(level, ownerId, fallbackFrom, renderTarget, pt);
            Vec3 dir = renderTarget.subtract(eyes[0].add(eyes[1]).scale(0.5));
            Vec3 fwd = dir.lengthSqr() > 1e-5 ? dir.normalize() : new Vec3(0, 0, 1);
            Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
            Vec3 right = fwd.cross(worldUp).normalize();
            boolean isLeft = (obj == leftCore);
            Vec3 start = isLeft ? eyes[0] : eyes[1];
            Vec3 end = isLeft ? renderTarget.subtract(right.scale(0.055)) : renderTarget.add(right.scale(0.055));
            obj.updatePos(toVec3f(start));
            if (obj instanceof BeamEmitter be) {
                be.getConfig().getEnd().set(
                    (float) (end.x - start.x), (float) (end.y - start.y), (float) (end.z - start.z));
            }
        }
    }

    /** Live sustained Phoenix's Wrath sleek Photon core beam (starts ahead of visor -> zero camera white-out!). */
    private static final class WrathCoreSustained implements IEffect {
        private final ClientLevel level;
        private final int ownerId;
        private final Vec3 fallbackFrom;
        private final boolean dark;
        private Vec3 target;
        private float scale;
        private long expireTick;
        private BeamEmitter coreBeam;
        private boolean destroyed;

        WrathCoreSustained(ClientLevel level, int ownerId, Vec3 fallbackFrom, Vec3 target,
                           float scale, long expireTick, boolean dark) {
            this.level = level;
            this.ownerId = ownerId;
            this.fallbackFrom = fallbackFrom;
            this.target = target;
            this.scale = scale;
            this.expireTick = expireTick;
            this.dark = dark;
        }

        void start() {
            Vec3 from = computeCenterOrigin(level, ownerId, fallbackFrom, 1.0f);
            float fpMult = isLocalFirstPerson(ownerId) ? 0.55f : 1.0f;
            int coreC = dark ? DARK_PINK_CORE : PINK_CORE;
            int bloomC = dark ? DARK_PINK_BLOOM : PINK_BLOOM;
            coreBeam = makeBeamEmitter(from, target, 0.55f * fpMult, 20, coreC, bloomC, 4.8f, true, true);
            coreBeam.emmit(this, toVec3f(from), null, null);
        }

        void refresh(Vec3 newTarget, float newScale, long newExpire) {
            this.target = newTarget;
            this.scale = newScale;
            this.expireTick = newExpire;
        }

        boolean isAlive() {
            return !destroyed && coreBeam != null && coreBeam.isAlive() && level.getGameTime() <= expireTick;
        }

        void destroy() {
            if (destroyed) return;
            destroyed = true;
            if (coreBeam != null) coreBeam.remove(true);
        }

        @Override
        public Level getLevel() {
            return level;
        }

        @Override
        public void updateFXObjectTick(IFXObject obj) {
            if (destroyed) return;
            Entity owner = ownerId >= 0 ? level.getEntity(ownerId) : null;
            if (level.getGameTime() > expireTick || (ownerId >= 0 && (!(owner instanceof LivingEntity liv) || !liv.isAlive()))) {
                destroy();
                WRATH_SUSTAINED.remove(ownerId, this);
            }
        }

        @Override
        public void updateFXObjectFrame(IFXObject obj, float pt) {
            if (destroyed) return;
            Vec3 from = computeCenterOrigin(level, ownerId, fallbackFrom, pt);
            Vec3 renderTarget = PhoenixFiveVfx.sustainedTarget(ownerId, target, pt, true);
            obj.updatePos(toVec3f(from));
            if (obj instanceof BeamEmitter be) {
                be.getConfig().getEnd().set(
                    (float) (renderTarget.x - from.x), (float) (renderTarget.y - from.y), (float) (renderTarget.z - from.z));
            }
        }
    }
}
