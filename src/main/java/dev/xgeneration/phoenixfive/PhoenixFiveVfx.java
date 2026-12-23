package dev.xgeneration.phoenixfive;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/** Textured 3D effects, with isolated buffers and bounded first-person compositing. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class PhoenixFiveVfx {
    private static final ResourceLocation TEX_BEAM = XGeneration.id("textures/vfx/energy_beam.png");
    private static final ResourceLocation TEX_RING = XGeneration.id("textures/vfx/shock_ring.png");
    private static final ResourceLocation TEX_WING = XGeneration.id("textures/vfx/phoenix_wing_fringe.png");
    private static final ResourceLocation TEX_WING_VOLUME = XGeneration.id("textures/vfx/phoenix_wing_volume.png");

    // BufferSource's fallback is shared; holding references across type switches corrupts batches.
    private static final RenderType BEAM = RenderType.entityTranslucent(TEX_BEAM, false);
    private static final RenderType RING = RenderType.entityTranslucent(TEX_RING, false);
    private static final RenderType WING = RenderType.entityTranslucentEmissive(TEX_WING_VOLUME, false);
    private static final RenderType BEAM_GLOW = RenderType.entityTranslucentEmissive(TEX_BEAM, false);
    private static final RenderType WING_GLOW = RenderType.entityTranslucentEmissive(TEX_WING, false);
    private static final MultiBufferSource.BufferSource FX_BUFFERS = createBuffers();
    private static final int EFFECT_LIGHT = LightTexture.pack(12, 13);
    private static boolean softComposite;
    private static VertexConsumer glowBeamVertices;
    private static VertexConsumer glowWingVertices;

    private static MultiBufferSource.BufferSource createBuffers() {
        Map<RenderType, BufferBuilder> layers = new LinkedHashMap<>();
        layers.put(BEAM, new BufferBuilder(32768));
        layers.put(RING, new BufferBuilder(16384));
        layers.put(WING, new BufferBuilder(16384));
        layers.put(BEAM_GLOW, new BufferBuilder(16384));
        layers.put(WING_GLOW, new BufferBuilder(16384));
        return MultiBufferSource.immediateWithBuffers(layers, new BufferBuilder(256));
    }


    private static final class ActiveBeam {
        final PhoenixFiveFx.BeamType type;
        final int ownerId;
        final Vec3 from;
        final Vec3 to;
        Vec3 previousTo;
        final float scale;
        final boolean dark;
        final int maxAge;
        int age;

        ActiveBeam(PhoenixFiveFx.BeamType type, int ownerId, Vec3 from, Vec3 to, float scale, boolean dark, int maxAge) {
            this.type = type;
            this.ownerId = ownerId;
            this.from = from;
            this.to = to;
            this.previousTo = to;
            this.scale = scale;
            this.dark = dark;
            this.maxAge = maxAge;
        }

        Vec3 renderTarget(float partial) {
            return PhoenixLiveAim.smoothTarget(previousTo, to, age + partial);
        }
    }

    private static final List<ActiveBeam> BEAMS = new ArrayList<>();

    private PhoenixFiveVfx() {}

    static void clear() {
        BEAMS.clear();
        PhoenixFivePhotonFx.clear();
    }

    static void onBeam(PhoenixFiveFx.BeamPacket pkt) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level != null && !ShaderCompat.shaderPackActive()) {
            PhoenixFivePhotonFx.onBeam(level, pkt);
        }

        Vec3 previousTo = null;
        if (sustained(pkt.type())) {
            var it = BEAMS.iterator();
            while (it.hasNext()) {
                ActiveBeam old = it.next();
                if (old.ownerId == pkt.ownerId() && sustained(old.type)) {
                    if (old.type == pkt.type()) previousTo = old.renderTarget(0);
                    it.remove();
                }
            }
        }

        int life = switch (pkt.type()) {
            case CONTINUOUS_LASER, WRATH_CONTINUOUS_LASER -> 6;
            case RICOCHET_ARC -> 8;
            case CHARGED_CANNON -> 26;
            case SUPPRESS_SWEEP -> 14;
            case FIRE_FINISHER -> 16;
            case COCOON_BURST -> 18;
            case EMBRACE_LIFT, WRATH_ASCEND -> 26;
            case DARK_TRANSFORM -> 32;
            case SUMMON_PILLAR -> 65;
        };
        ActiveBeam beam = new ActiveBeam(
            pkt.type(),
            pkt.ownerId(),
            new Vec3(pkt.x1(), pkt.y1(), pkt.z1()),
            new Vec3(pkt.x2(), pkt.y2(), pkt.z2()),
            pkt.scale(),
            pkt.darkPhoenix(),
            life
        );
        if (previousTo != null) beam.previousTo = previousTo;
        BEAMS.add(beam);
    }

    private static boolean sustained(PhoenixFiveFx.BeamType type) {
        return type == PhoenixFiveFx.BeamType.CONTINUOUS_LASER
            || type == PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER;
    }

    /** Remote Photon cores use exactly the endpoint interpolation of their geometric beam. */
    static Vec3 sustainedTarget(int ownerId, Vec3 fallback, float partial, boolean wrath) {
        PhoenixFiveFx.BeamType type = wrath ? PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER
            : PhoenixFiveFx.BeamType.CONTINUOUS_LASER;
        for (ActiveBeam beam : BEAMS) {
            if (beam.ownerId == ownerId && beam.type == type) return beam.renderTarget(partial);
        }
        return fallback;
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Iterator<ActiveBeam> it = BEAMS.iterator();
        while (it.hasNext()) {
            ActiveBeam b = it.next();
            b.age++;
            if (b.age >= b.maxAge) it.remove();
        }
        Minecraft mc = Minecraft.getInstance();
        if (ShaderCompat.shaderPackActive()) {
            PhoenixFivePhotonFx.clear();
        } else if (mc.level != null && (mc.level.getGameTime() % 3) == 0) {
            for (Player pl : mc.level.players()) {
                PhoenixFiveClient.ClientStatus st = PhoenixFiveClient.activeStatuses().get(pl.getId());
                if (st != null && st.chargeRatio > 0.04f && PhoenixFive.worn(pl)) {
                    Vec3 eye = pl.getEyePosition().add(pl.getViewVector(1.0f).scale(0.65));
                    PhoenixFivePhotonFx.spawnChargeVortex(mc.level, eye, st.chargeRatio, st.darkPhoenix);
                }
            }
        }
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES
            || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        boolean hasActiveSkillAuras = false;
        for (var st : PhoenixFiveClient.activeStatuses().values()) {
            if (st.cocoonTicks > 0 || st.embraceTicks > 0 || st.wrathTicks > 0 || st.chargeRatio > 0.01f) {
                hasActiveSkillAuras = true;
                break;
            }
        }
        if (BEAMS.isEmpty() && !hasActiveSkillAuras && level.players().stream().noneMatch(pl -> PhoenixCrossClient.showWings(pl.getId()))) return;

        Vec3 cam = e.getCamera().getPosition();
        float pt = e.getPartialTick();
        float time = level.getGameTime() + pt;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = FX_BUFFERS;
        softComposite = ShaderCompat.shaderPackActive();

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        // The thin cores are self-lit, but still standard alpha (not the additive eyes pipeline).
        VertexConsumer vcBody = buffers.getBuffer(BEAM);
        VertexConsumer vcRing = buffers.getBuffer(RING);
        VertexConsumer vcWing = buffers.getBuffer(WING);
        VertexConsumer vcCore = glowBeamVertices = buffers.getBuffer(BEAM_GLOW);
        VertexConsumer vcWingGlow = glowWingVertices = buffers.getBuffer(WING_GLOW);

        // 1. Render True 3D Textured Pink Beams, Mega Cannons, Sweeps, Ricochets & Pillars
        for (ActiveBeam b : BEAMS) {
            float t = Mth.clamp((b.age + pt) / b.maxAge, 0f, 1f);
            boolean liveSustained = sustained(b.type);
            // Keep streaming opacity steady between regular server packets; fade only at expiry.
            float fade = liveSustained ? Mth.clamp((b.age + pt - 3f) / 3f, 0f, 1f) : t;
            float alpha = 1.0f - fade * fade;
            boolean fpOwner = mc.player != null && mc.player.getId() == b.ownerId && mc.options.getCameraType().isFirstPerson();

            // Rich Neon Hot-Pink / Electric Hyper-Pink Palette
            float rOuter = b.dark ? 0.94f : 1.00f;
            float gOuter = b.dark ? 0.06f : 0.10f;
            float bOuter = b.dark ? 0.72f : 0.56f;

            float rMid   = b.dark ? 1.00f : 1.00f;
            float gMid   = b.dark ? 0.30f : 0.30f;
            float bMid   = b.dark ? 0.86f : 0.74f;

            float rCore = 1.0f;
            float gCore = b.dark ? 0.59f : 0.56f;
            float bCore = b.dark ? 0.91f : 0.80f;

            boolean localOwner = mc.player != null && mc.player.getId() == b.ownerId;
            PhoenixLiveAim.Frame local = liveSustained && localOwner
                ? PhoenixLiveAim.localFrame(level, mc.player, pt,
                    b.type == PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER, b.dark)
                : null;
            if (local != null && local.distance() < (fpOwner ? 0.70 : 0.45)) continue;

            switch (b.type) {
                case CONTINUOUS_LASER -> {
                    // TWIN-EYE 3D SCROLLING PINK PLASMA BEAMS (Left Eye + Right Eye!)
                    Vec3 target = local != null ? local.target() : b.renderTarget(pt);
                    Vec3[] eyes = local != null ? new Vec3[] {local.leftEye(), local.rightEye()}
                        : PhoenixFivePhotonFx.computeEyeOrigins(level, b.ownerId, b.from, target, pt);
                    Vec3 dir = target.subtract(eyes[0].add(eyes[1]).scale(0.5));
                    Vec3 fwd = local != null ? local.direction()
                        : (dir.lengthSqr() > 1e-5 ? dir.normalize() : new Vec3(0, 0, 1));
                    Vec3 worldUp = Math.abs(fwd.y) > 0.96 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
                    Vec3 right = local != null ? local.right() : fwd.cross(worldUp).normalize();

                    float pulse = 1.0f + 0.07f * Mth.sin(time * 2.2f);
                    float rStart = (fpOwner ? 0.036f : 0.048f) * b.scale * pulse;
                    float rEnd = (fpOwner ? 0.068f : 0.088f) * b.scale * pulse;

                    for (int side = 0; side < 2; side++) {
                        Vec3 eyeStart = eyes[side];
                        Vec3 eyeEnd = local != null ? target
                            : (side == 0 ? target.subtract(right.scale(0.055)) : target.add(right.scale(0.055)));
                        drawTexturedCylinder(vcBody, mat, norm, eyeStart, eyeEnd, rStart * 1.9f, rEnd * 2.1f, 10,
                            time * 0.22f, 0.30f, rOuter, gOuter, bOuter, 0.48f * alpha);
                        drawTexturedCylinder(vcBody, mat, norm, eyeStart, eyeEnd, rStart * 1.1f, rEnd * 1.2f, 10,
                            -time * 0.32f, 0.40f, rMid, gMid, bMid, 0.78f * alpha);
                        drawTexturedCylinder(vcCore, mat, norm, eyeStart, eyeEnd, rStart * 0.48f, rEnd * 0.52f, 8,
                            time * 0.45f, 0.50f, rCore, gCore, bCore, 0.92f * alpha);
                    }
                    // Soft textured impact ring at convergence point
                    drawTexturedRingQuad(vcRing, mat, norm, target, fwd, rEnd * 4.5f, rMid, gMid, bMid, 0.72f * alpha);
                }

                case WRATH_CONTINUOUS_LASER -> {
                    // PHOENIX'S WRATH: TWO-STAGE FLARED NOZZLE -> ULTRA-THICK 3D SCROLLING PINK PLASMA COLUMN (~3.2 BLOCKS WIDE!)
                    Vec3 origin = local != null ? local.muzzle()
                        : PhoenixFivePhotonFx.computeCenterOrigin(level, b.ownerId, b.from, pt);
                    Vec3 target = local != null ? local.target() : b.renderTarget(pt);
                    float pulse = 1.0f + 0.06f * Mth.sin(time * 2.6f);
                    float rThroat = (fpOwner ? 0.10f : 0.16f) * pulse;
                    float rCol = (fpOwner ? 1.15f : 1.55f) * pulse; // ~3.1 blocks wide diameter!

                    if (fpOwner && local != null) {
                        drawFirstPersonWrath(vcBody, vcCore, vcRing, mat, norm, local, origin, target,
                            rCol, time, alpha, rOuter, gOuter, bOuter, rMid, gMid, bMid, rCore, gCore, bCore);
                    } else {
                        drawMegaPlasmaColumn(vcBody, vcCore, vcRing, mat, norm, origin, target,
                            rThroat, rCol, 2.2, time, alpha,
                            rOuter, gOuter, bOuter, rMid, gMid, bMid, rCore, gCore, bCore, 6, false);
                    }
                }

                case CHARGED_CANNON -> {
                    // CHARGED LASER CANNON: TWO-STAGE FLARED NOZZLE -> COLOSSAL TITAN 3D PINK CANNON (4.5+ BLOCKS WIDE AT 5s!)
                    Vec3 origin = PhoenixFivePhotonFx.computeCenterOrigin(level, b.ownerId, b.from, pt);
                    float expand = 1.0f - 0.22f * t;
                    float power = Mth.clamp(b.scale, 1.0f, 2.8f); // 1.0 min -> 2.6 full 5s charge
                    float rThroat = (fpOwner ? 0.12f : 0.20f) * expand;
                    float rCol = (fpOwner ? 0.72f : 0.90f) * power * expand; // Up to 2.34 radius (~4.7 blocks wide!)

                    drawMegaPlasmaColumn(vcBody, vcCore, vcRing, mat, norm, origin, b.to,
                        rThroat, rCol, 2.5, time, alpha,
                        rOuter, gOuter, bOuter, rMid, gMid, bMid, rCore, gCore, bCore, 8, true);
                }

                case RICOCHET_ARC -> {
                    float rad = 0.085f * b.scale;
                    drawTexturedCylinder(vcBody, mat, norm, b.from, b.to, rad * 1.85f, rad * 1.85f, 8,
                        time * 0.28f, 0.35f, rOuter, gOuter, bOuter, 0.56f * alpha);
                    drawTexturedCylinder(vcBody, mat, norm, b.from, b.to, rad * 1.05f, rad * 1.05f, 8,
                        -time * 0.38f, 0.45f, rMid, gMid, bMid, 0.82f * alpha);
                    drawTexturedCylinder(vcCore, mat, norm, b.from, b.to, rad * 0.45f, rad * 0.45f, 6,
                        time * 0.50f, 0.55f, rCore, gCore, bCore, 0.95f * alpha);
                    Vec3 d = b.to.subtract(b.from);
                    if (d.lengthSqr() > 1e-4) {
                        drawTexturedRingQuad(vcRing, mat, norm, b.to, d.normalize(), rad * 5.2f, rMid, gMid, bMid, 0.80f * alpha);
                    }
                }

                case SUPPRESS_SWEEP -> {
                    Vec3 origin = PhoenixFivePhotonFx.computeCenterOrigin(level, b.ownerId, b.from, pt);
                    Vec3 dir = b.to.subtract(b.from);
                    double len = Math.max(4.0, dir.length());
                    Vec3 fwd = dir.normalize();
                    Vec3 right = fwd.cross(new Vec3(0, 1, 0));
                    if (right.lengthSqr() < 1e-4) right = new Vec3(1, 0, 0);
                    right = right.normalize();

                    float sweep = Mth.clamp(t / 0.72f, 0f, 1f);
                    float startAng = -0.78f;
                    float curAng = Mth.lerp(sweep, -0.78f, 0.78f);

                    int trailSegs = 14;
                    float ribbonStart = Math.max(startAng, curAng - 0.95f);
                    Vec3 upOff = new Vec3(0, 0.30, 0);
                    for (int i = 0; i < trailSegs; i++) {
                        float f0 = i / (float) trailSegs;
                        float f1 = (i + 1) / (float) trailSegs;
                        float a0 = Mth.lerp(f0, ribbonStart, curAng);
                        float a1 = Mth.lerp(f1, ribbonStart, curAng);
                        Vec3 d0 = fwd.scale(Mth.cos(a0)).add(right.scale(Mth.sin(a0))).normalize();
                        Vec3 d1 = fwd.scale(Mth.cos(a1)).add(right.scale(Mth.sin(a1))).normalize();
                        float segA = f1 * f1 * 0.52f * alpha;
                        Vec3 p0Near = origin.add(d0.scale(0.6)), p0Far = origin.add(d0.scale(len));
                        Vec3 p1Near = origin.add(d1.scale(0.6)), p1Far = origin.add(d1.scale(len));
                        quadTex(vcBody, mat, norm, p0Near, p0Far, p1Far, p1Near, f0, 0f, f1, 1f, rOuter, gOuter, bOuter, segA);
                        quadTex(vcBody, mat, norm, p0Far.subtract(upOff), p0Far.add(upOff), p1Far.add(upOff), p1Far.subtract(upOff),
                            f0, 0f, f1, 1f, rMid, gMid, bMid, segA * 1.25f);
                    }

                    Vec3 curDir = fwd.scale(Mth.cos(curAng)).add(right.scale(Mth.sin(curAng))).normalize();
                    Vec3 tip = origin.add(curDir.scale(len));
                    drawTexturedCylinder(vcBody, mat, norm, origin, tip, 0.10f, 0.42f, 10,
                        time * 0.30f, 0.30f, rOuter, gOuter, bOuter, 0.62f * alpha);
                    drawTexturedCylinder(vcBody, mat, norm, origin, tip, 0.06f, 0.24f, 10,
                        -time * 0.40f, 0.40f, rMid, gMid, bMid, 0.84f * alpha);
                    drawTexturedCylinder(vcCore, mat, norm, origin, tip, 0.03f, 0.11f, 8,
                        time * 0.50f, 0.50f, rCore, gCore, bCore, 0.96f * alpha);
                }

                case FIRE_FINISHER, COCOON_BURST -> {
                    float r = b.scale * (0.40f + 0.85f * t);
                    drawTexturedRingQuad(vcRing, mat, norm, b.to.add(0, 0.15, 0), new Vec3(0, 1, 0), r * 2.2f, rOuter, gOuter, bOuter, (fpOwner ? 0.27f : 0.48f) * alpha);
                    if (!fpOwner) {
                        drawTexturedRingQuad(vcRing, mat, norm, b.to.add(0, 0.55, 0), new Vec3(0, 1, 0), r * 1.5f, rCore, gCore, bCore, 0.37f * alpha);
                    }
                }

                case EMBRACE_LIFT, WRATH_ASCEND, DARK_TRANSFORM -> {
                    float rad = 1.05f * b.scale;
                    // Do not place a translucent tube around the local first-person camera.
                    if (!fpOwner && cam.distanceToSqr(b.from) > 2.25) {
                        drawTexturedCylinder(vcBody, mat, norm, b.from, b.to, rad * 0.85f, rad * 0.85f, 12,
                            time * 0.15f, 0.25f, rOuter, gOuter, bOuter, 0.20f * alpha);
                    }
                    for (int k = 0; k < 4; k++) {
                        double yOff = ((t * 10.0 + k * 2.8) % Math.max(4.0, b.to.y - b.from.y));
                        Vec3 ring = b.from.add(0, yOff, 0);
                        if (cam.distanceToSqr(ring) > (fpOwner ? 5.0 : 1.4)) {
                            drawTexturedRingQuad(vcRing, mat, norm, ring, new Vec3(0, 1, 0),
                                rad * (2.2f + k * 0.45f), rMid, gMid, bMid, (fpOwner ? 0.27f : 0.52f) * alpha);
                        }
                    }
                }

                case SUMMON_PILLAR -> {
                    float rad = 0.85f * b.scale * (1.0f - 0.25f * t);
                    drawTexturedCylinder(vcBody, mat, norm, b.from, b.to, rad * 1.6f, rad * 1.6f, 12,
                        time * 0.20f, 0.25f, 1.0f, 0.36f, 0.08f, 0.42f * alpha);
                    drawTexturedCylinder(vcCore, mat, norm, b.from, b.to, rad * 0.75f, rad * 0.75f, 10,
                        -time * 0.30f, 0.35f, 1.0f, 0.82f, 0.30f, 0.72f * alpha);
                    for (int k = 0; k < 3; k++) {
                        double yOff = ((t * 14.0 + k * 4.5) % Math.max(4.0, b.to.y - b.from.y));
                        drawTexturedRingQuad(vcRing, mat, norm, b.from.add(0, yOff, 0), new Vec3(0, 1, 0),
                            rad * (3.2f + k * 0.55f), 1.0f, 0.70f, 0.20f, 0.72f * alpha);
                    }
                }
            }
        }

        // 2. Live 3D Skill Geometry: Charge Orb, Flame Cocoon, & Sculpted Curved 3D Phoenix Flame Wings!
        for (Player pl : level.players()) {
            PhoenixFiveClient.ClientStatus st = PhoenixFiveClient.activeStatuses().get(pl.getId());
            if (st == null || !PhoenixFive.worn(pl)) continue;
            Vec3 pos = pl.getPosition(pt);
            boolean localFirstPerson = pl == mc.getCameraEntity() && mc.options.getCameraType().isFirstPerson();
            float pTime = pl.tickCount + pt;
            float r = st.darkPhoenix ? 1.00f : 1.00f;
            float g = st.darkPhoenix ? 0.28f : 0.22f;
            float bl = st.darkPhoenix ? 0.86f : 0.66f;

            // Charging 3D textured pink plasma orb + 2 orbiting shock rings in front of visor!
            if (st.chargeRatio > 0.02f) {
                Vec3 fwd = pl.getViewVector(pt).normalize();
                Vec3 eye = pl.getEyePosition(pt).add(fwd.scale(0.68));
                float sz = (0.12f + 0.36f * st.chargeRatio) * (1.0f + 0.07f * Mth.sin(pTime * 1.8f));
                drawTexturedSphere(vcBody, mat, norm, eye, sz * 1.15f, 8, 12, pTime * 0.15f, r, g, bl, 0.58f);
                drawTexturedSphere(vcCore, mat, norm, eye, sz * 0.62f, 6, 10, -pTime * 0.22f, 1.0f, 0.88f, 0.96f, 0.90f);
                drawTexturedRingQuad(vcRing, mat, norm, eye, fwd, sz * 3.2f, r, g, bl, 0.78f);
                Vec3 tilt = new Vec3(Math.sin(pTime * 0.32), 0.80, Math.cos(pTime * 0.32)).normalize();
                drawTexturedRingQuad(vcRing, mat, norm, eye, tilt, sz * 2.6f, 1.0f, 0.72f, 0.92f, 0.72f);
            }

            // Skill 3 Normal: Phoenix's Gentleness 3D Flame Cocoon!
            if (st.cocoonTicks > 0) {
                float cr = st.darkPhoenix ? 0.96f : 1.0f;
                float cg = st.darkPhoenix ? 0.30f : 0.48f;
                float cb = st.darkPhoenix ? 0.86f : 0.14f;
                // Keep the world readable from inside the cocoon: draw only the low boundary there.
                if (localFirstPerson || cam.distanceToSqr(pos.add(0, 1.05, 0)) < 2.9) {
                    drawTexturedRingQuad(vcRing, mat, norm, pos.add(0, 0.18, 0), new Vec3(0, 1, 0),
                        2.5f, cr, cg, cb, 0.38f);
                } else {
                    drawTexturedSphere(vcBody, mat, norm, pos.add(0, 1.05, 0), 1.15f, 10, 14, pTime * 0.08f, cr, cg, cb, 0.30f);
                    for (int k = 0; k < 3; k++) {
                        double y = 0.35 + k * 0.58 + Math.sin(pTime * 0.2 + k) * 0.08;
                        drawTexturedRingQuad(vcRing, mat, norm, pos.add(0, y, 0), new Vec3(0, 1, 0),
                            2.5f - k * 0.2f, cr, cg, cb, 0.46f);
                    }
                }
            }

            // Embrace and Wrath use a shoulder-rooted 3D fan; never draw local wings in first person.
            if ((st.embraceTicks > 0 || st.wrathTicks > 0 || PhoenixCrossClient.showWings(pl.getId())) && !localFirstPerson) {
                boolean localBack = pl == mc.player && mc.options.getCameraType() == net.minecraft.client.CameraType.THIRD_PERSON_BACK;
                float yawRad = Mth.rotLerp(pt, pl.yBodyRotO, pl.yBodyRot) * Mth.DEG_TO_RAD;
                Vec3 back = new Vec3(Mth.sin(yawRad), 0, -Mth.cos(yawRad));
                Vec3 right = new Vec3(-Mth.cos(yawRad), 0, -Mth.sin(yawRad));
                Vec3 shoulders = pos.add(0, 1.43, 0).add(back.scale(0.27));
                for (int side = -1; side <= 1; side += 2) {
                    Vec3 outward = right.scale(side);
                    PhoenixFlameWings.draw(vcWing, vcWingGlow, mat, norm, shoulders.add(outward.scale(0.21)), outward, back,
                        cam, pTime, st.wrathTicks > 0 || PhoenixCrossClient.showWings(pl.getId()), st.darkPhoenix, localBack, side * 0.28f);
                }
            }
        }

        pose.popPose();
        buffers.endBatch();
        glowBeamVertices = null;
        glowWingVertices = null;
        softComposite = false;
    }

    /** Keep nearby glare out of the first-person camera; the volume opens farther ahead. */
    private static void drawFirstPersonWrath(VertexConsumer body, VertexConsumer core, VertexConsumer ring,
                                             Matrix4f mat, Matrix3f norm, PhoenixLiveAim.Frame frame,
                                             Vec3 origin, Vec3 target, float radius, float time, float alpha,
                                             float ro, float go, float bo, float rm, float gm, float bm,
                                             float rc, float gc, float bc) {
        Vec3 travel = target.subtract(origin);
        double length = travel.length();
        if (length <= .25) return;
        Vec3 forward = travel.scale(1.0 / length);
        Vec3 join = origin.add(forward.scale(Math.min(3.4, length * .66)));
        // Two saturated light rails lead out of the visor without putting a bright surface on the camera.
        for (int side = -1; side <= 1; side += 2) {
            Vec3 eye = side < 0 ? frame.leftEye() : frame.rightEye();
            Vec3 near = eye.add(frame.right().scale(side * .035));
            Vec3 joint = join.add(frame.right().scale(side * .19));
            drawTexturedCylinder(body, mat, norm, near, joint, .060f, .14f, 8,
                time * .29f, .36f, 1f, .17f, .51f, .66f * alpha);
            drawTexturedCylinder(core, mat, norm, near, joint, .036f, .075f, 8,
                time * .47f, .43f, 1f, .84f, .94f, .94f * alpha);
            if (length > 1.8) {
                Vec3 tip = target.add(frame.right().scale(side * .055));
                drawTexturedCylinder(core, mat, norm, joint, tip, .075f, .086f, 8,
                    time * .41f, .26f, rc, gc, bc, .78f * alpha);
            }
        }
        if (length > 2.4) {
            // Long-range shell still shows the huge Wrath beam externally; no rings around the player.
            Vec3 shoulder = origin.add(forward.scale(Math.min(7.0, length * .84)));
            drawTexturedCylinder(body, mat, norm, join, shoulder, .22f, radius * .92f, 12,
                time * .25f, .22f, ro, go, bo, .40f * alpha);
            drawTexturedCylinder(body, mat, norm, shoulder, target, radius * .92f, radius, 12,
                time * .25f, .20f, rm, gm, bm, .49f * alpha);
            drawTexturedRingQuad(ring, mat, norm, target, forward, radius * 2.5f, rm, gm, bm, .45f * alpha);
        }
    }

    /**
     * Two-stage colossal 3D textured plasma column:
     *  - Stage 1 (0 -> flareLen): Flared plasma nozzle cone (tight visor throat -> massive column width, zero camera obstruction!)
     *  - Stage 2 (flareLen -> end): Full-width scrolling 3D 16-sided plasma column + double 3D helices + feathered Mach shock rings!
     */
    private static void drawMegaPlasmaColumn(VertexConsumer vcBody, VertexConsumer vcCore, VertexConsumer vcRing,
                                             Matrix4f mat, Matrix3f norm, Vec3 origin, Vec3 to,
                                             float rThroat, float rCol, double flareLen, float time, float alpha,
                                             float rOuter, float gOuter, float bOuter,
                                             float rMid, float gMid, float bMid,
                                             float rCore, float gCore, float bCore,
                                             int ringCount, boolean cannon) {
        Vec3 dir = to.subtract(origin);
        double len = dir.length();
        if (len < 0.25) return;
        Vec3 fwd = dir.scale(1.0 / len);

        double actualFlare = Math.min(flareLen, len * 0.45);
        Vec3 flarePos = origin.add(fwd.scale(actualFlare));
        float rFar = rCol * (cannon ? 1.18f : 1.08f);

        // Stage 1: Sleek flared plasma nozzle cone (origin -> flarePos)
        drawTexturedCylinder(vcBody, mat, norm, origin, flarePos, rThroat * 1.6f, rCol * 1.26f, 16,
            time * 0.28f, 0.25f, rOuter, gOuter, bOuter, 0.46f * alpha);
        drawTexturedCylinder(vcBody, mat, norm, origin, flarePos, rThroat * 1.05f, rCol * 0.86f, 16,
            -time * 0.36f, 0.32f, rMid, gMid, bMid, 0.74f * alpha);
        drawTexturedCylinder(vcCore, mat, norm, origin, flarePos, rThroat * 0.55f, rCol * 0.44f, 12,
            time * 0.48f, 0.40f, rCore, gCore, bCore, 0.90f * alpha);

        // Stage 2: Colossal full-width 3D scrolling plasma column (flarePos -> to)
        if (len > actualFlare + 0.1) {
            drawTexturedCylinder(vcBody, mat, norm, flarePos, to, rCol * 1.26f, rFar * 1.26f, 16,
                time * 0.28f, 0.14f, rOuter, gOuter, bOuter, 0.48f * alpha);
            drawTexturedCylinder(vcBody, mat, norm, flarePos, to, rCol * 0.86f, rFar * 0.86f, 16,
                -time * 0.36f, 0.18f, rMid, gMid, bMid, 0.76f * alpha);
            drawTexturedCylinder(vcCore, mat, norm, flarePos, to, rCol * 0.44f, rFar * 0.44f, 12,
                time * 0.48f, 0.22f, rCore, gCore, bCore, 0.92f * alpha);
        }

        // Double 3D crackling textured helical plasma ribbons spiraling around the colossal column!
        drawTexturedHelix(vcCore, mat, norm, flarePos, to, rCol * 1.10f, rFar * 1.15f, 0.22f, 3.5f, time * 0.55f,
            rMid, gMid, bMid, 0.80f * alpha);
        drawTexturedHelix(vcCore, mat, norm, flarePos, to, rCol * 1.10f, rFar * 1.15f, 0.15f, 3.5f, time * 0.55f + (float) Math.PI,
            rCore, gCore, bCore, 0.86f * alpha);

        // Traveling feathered 3D Mach shockwave rings (shock_ring.png — zero flat plastic donuts!)
        if (len > 2.2) {
            for (int k = 0; k < ringCount; k++) {
                double phase = ((time * 0.11 + (double) k / ringCount) % 1.0);
                double d = actualFlare * 0.8 + phase * Math.min(len - actualFlare * 0.8, 46.0);
                float ringDia = Mth.lerp((float) phase, rCol * 2.5f, rFar * 3.6f);
                float ringA = (float) Math.sin(phase * Math.PI) * 0.80f * alpha;
                drawTexturedRingQuad(vcRing, mat, norm, origin.add(fwd.scale(d)), fwd, ringDia, rMid, gMid, bMid, ringA);
            }
        }

        // Massive 3D glowing impact plasma sphere at target (far from player camera -> epic explosion, zero white-out!)
        drawTexturedSphere(vcBody, mat, norm, to, rFar * 1.25f, 8, 12, time * 0.18f, rOuter, gOuter, bOuter, 0.52f * alpha);
        drawTexturedSphere(vcCore, mat, norm, to, rFar * 0.65f, 8, 10, -time * 0.24f, rCore, gCore, bCore, 0.85f * alpha);
    }

    /** True 3D N-sided volumetric frustum/cylinder with scrolling UV energy texture. */
    private static void drawTexturedCylinder(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                             Vec3 a, Vec3 b, float rStart, float rEnd, int sides,
                                             float vScroll, float vTilePerBlock,
                                             float r, float g, float bl, float alpha) {
        if (alpha <= 1e-3f) return;
        Vec3 dir = b.subtract(a);
        double len = dir.length();
        if (len < 1e-4) return;
        Vec3 fwd = dir.scale(1.0 / len);
        Vec3 ref = Math.abs(fwd.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 uAxis = fwd.cross(ref).normalize();
        Vec3 vAxis = fwd.cross(uAxis).normalize();

        float v0 = vScroll;
        float v1 = vScroll + (float) (len * vTilePerBlock);

        for (int i = 0; i < sides; i++) {
            float u0 = i / (float) sides;
            float u1 = (i + 1) / (float) sides;
            double a0 = u0 * Math.PI * 2.0;
            double a1 = u1 * Math.PI * 2.0;
            Vec3 n0 = uAxis.scale(Math.cos(a0)).add(vAxis.scale(Math.sin(a0)));
            Vec3 n1 = uAxis.scale(Math.cos(a1)).add(vAxis.scale(Math.sin(a1)));
            quadTex(vc, mat, norm,
                a.add(n0.scale(rStart)), a.add(n1.scale(rStart)),
                b.add(n1.scale(rEnd)), b.add(n0.scale(rEnd)),
                u0, v0, u1, v1, r, g, bl, alpha);
        }
    }

    /** True 3D UV-Sphere with scrolling energy plasma texture. */
    private static void drawTexturedSphere(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                           Vec3 center, float radius, int latSteps, int lonSteps, float scroll,
                                           float r, float g, float bl, float alpha) {
        if (radius <= 0.005f || alpha <= 1e-3f) return;
        for (int lat = 0; lat < latSteps; lat++) {
            float v0 = (lat / (float) latSteps) + scroll;
            float v1 = ((lat + 1) / (float) latSteps) + scroll;
            double phi0 = -Math.PI * 0.5 + (Math.PI * lat) / latSteps;
            double phi1 = -Math.PI * 0.5 + (Math.PI * (lat + 1)) / latSteps;
            double y0 = Math.sin(phi0) * radius;
            double y1 = Math.sin(phi1) * radius;
            double r0 = Math.cos(phi0) * radius;
            double r1 = Math.cos(phi1) * radius;
            for (int lon = 0; lon < lonSteps; lon++) {
                float u0 = lon / (float) lonSteps;
                float u1 = (lon + 1) / (float) lonSteps;
                double t0 = (Math.PI * 2.0 * lon) / lonSteps;
                double t1 = (Math.PI * 2.0 * (lon + 1)) / lonSteps;
                Vec3 p00 = center.add(Math.cos(t0) * r0, y0, Math.sin(t0) * r0);
                Vec3 p01 = center.add(Math.cos(t1) * r0, y0, Math.sin(t1) * r0);
                Vec3 p11 = center.add(Math.cos(t1) * r1, y1, Math.sin(t1) * r1);
                Vec3 p10 = center.add(Math.cos(t0) * r1, y1, Math.sin(t0) * r1);
                quadTex(vc, mat, norm, p00, p01, p11, p10, u0, v0, u1, v1, r, g, bl, alpha);
            }
        }
    }

    /** True 3D spiraling textured ribbon wrapping around colossal beams. */
    private static void drawTexturedHelix(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                          Vec3 a, Vec3 b, float rStart, float rEnd, float ribbonW,
                                          float turns, float phaseOffset,
                                          float r, float g, float bl, float alpha) {
        if (alpha <= 1e-3f) return;
        Vec3 dir = b.subtract(a);
        double len = dir.length();
        if (len < 1.0) return;
        Vec3 fwd = dir.scale(1.0 / len);
        Vec3 ref = Math.abs(fwd.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 uAxis = fwd.cross(ref).normalize();
        Vec3 vAxis = fwd.cross(uAxis).normalize();

        int steps = Math.min(40, Math.max(14, (int) (len * 1.2)));
        Vec3 prevIn = null, prevOut = null;
        float prevF = 0f;
        for (int i = 0; i <= steps; i++) {
            float f = i / (float) steps;
            double ang = f * turns * Math.PI * 2.0 - phaseOffset;
            float rad = Mth.lerp(f, rStart, rEnd);
            Vec3 radial = uAxis.scale(Math.cos(ang)).add(vAxis.scale(Math.sin(ang)));
            Vec3 center = a.add(fwd.scale(len * f));
            Vec3 pIn = center.add(radial.scale(Math.max(0.05f, rad - ribbonW * 0.5f)));
            Vec3 pOut = center.add(radial.scale(rad + ribbonW * 0.5f));
            if (prevIn != null) {
                float segA = alpha * Mth.sin(f * Mth.PI);
                quadTex(vc, mat, norm, prevIn, prevOut, pOut, pIn, 0f, prevF * 3f, 1f, f * 3f, r, g, bl, segA);
            }
            prevIn = pIn;
            prevOut = pOut;
            prevF = f;
        }
    }

    /** Feathered 3D shockwave ring quad perpendicular to `axis` (uses shock_ring.png!). */
    private static void drawTexturedRingQuad(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                             Vec3 center, Vec3 axis, float diameter,
                                             float r, float g, float bl, float alpha) {
        if (diameter <= 0.02f || alpha <= 1e-3f) return;
        Vec3 n = axis.lengthSqr() < 1e-6 ? new Vec3(0, 1, 0) : axis.normalize();
        Vec3 ref = Math.abs(n.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = n.cross(ref).normalize().scale(diameter * 0.5);
        Vec3 v = n.cross(u.normalize()).normalize().scale(diameter * 0.5);
        quadTex(vc, mat, norm,
            center.subtract(u).subtract(v),
            center.add(u).subtract(v),
            center.add(u).add(v),
            center.subtract(u).add(v),
            0f, 0f, 1f, 1f, r, g, bl, alpha);
    }

    /** The no-cull alpha layer draws both sides of one quad; do not blend it twice. */
    static void quadTex(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                float u0, float v0, float u1, float v1,
                                float r, float g, float b, float a) {
        boolean glowing = vc == glowBeamVertices || vc == glowWingVertices;
        float tint = glowing ? 1.0f : (softComposite ? 0.87f : 1.0f);
        int light = glowing ? LightTexture.FULL_BRIGHT : EFFECT_LIGHT;
        int ir = Mth.clamp((int) (r * tint * 255f), 0, 255);
        int ig = Mth.clamp((int) (g * tint * 255f), 0, 255);
        int ib = Mth.clamp((int) (b * tint * 255f), 0, 255);
        // Real emission only on low-area features; ordinary transmittance and a hard ceiling keep the scene visible.
        float boundedAlpha = vc == glowWingVertices ? Math.min(a * .985f, .95f)
            : glowing ? Math.min(a * .84f, softComposite ? .66f : .72f)
            : a * (softComposite ? .68f : .86f);
        int ia = Mth.clamp((int)(boundedAlpha * 255f), 0, 255);
        if (ia <= 1) return;
        Vec3 n = p1.subtract(p0).cross(p3.subtract(p0)).normalize();
        if (n.lengthSqr() < 1e-4) return;
        float nx = (float)n.x, ny = (float)n.y, nz = (float)n.z;
        vc.vertex(mat, (float)p0.x, (float)p0.y, (float)p0.z).color(ir, ig, ib, ia).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(norm, nx, ny, nz).endVertex();
        vc.vertex(mat, (float)p1.x, (float)p1.y, (float)p1.z).color(ir, ig, ib, ia).uv(u1, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(norm, nx, ny, nz).endVertex();
        vc.vertex(mat, (float)p2.x, (float)p2.y, (float)p2.z).color(ir, ig, ib, ia).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(norm, nx, ny, nz).endVertex();
        vc.vertex(mat, (float)p3.x, (float)p3.y, (float)p3.z).color(ir, ig, ib, ia).uv(u0, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(norm, nx, ny, nz).endVertex();
    }
    /** Triangulated flame silhouettes share the standard, non-additive glow state. */
    static void triTex(VertexConsumer vc, Matrix4f mat, Matrix3f norm, Vec3 a, Vec3 b, Vec3 c,
                       float u0,float v0,float u1,float v1,float u2,float v2,
                       float r,float g,float bl,float alpha) {
        boolean glow = vc == glowWingVertices;
        float tint = glow ? 1f : (softComposite ? .87f : 1f);
        int ir=(int)(r*tint*255), ig=(int)(g*tint*255), ib=(int)(bl*tint*255);
        int ia=(int)((glow ? Math.min(alpha*.985f,.95f) : alpha*(softComposite?.68f:.86f))*255);
        if(ia<=1)return;
        Vec3 n=b.subtract(a).cross(c.subtract(a)).normalize();
        if(n.lengthSqr()<1e-5)return;
        int light=glow?LightTexture.FULL_BRIGHT:EFFECT_LIGHT;
        triVertex(vc,mat,norm,a,n,u0,v0,ir,ig,ib,ia,light);
        triVertex(vc,mat,norm,b,n,u1,v1,ir,ig,ib,ia,light);
        triVertex(vc,mat,norm,c,n,u2,v2,ir,ig,ib,ia,light);
        triVertex(vc,mat,norm,c,n,u2,v2,ir,ig,ib,ia,light);
    }

    private static void triVertex(VertexConsumer vc,Matrix4f mat,Matrix3f norm,Vec3 p,Vec3 n,
                                  float u,float v,int r,int g,int b,int a,int light) {
        vc.vertex(mat,(float)p.x,(float)p.y,(float)p.z).color(r,g,b,a).uv(u,v)
            .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
            .normal(norm,(float)n.x,(float)n.y,(float)n.z).endVertex();
    }
}
