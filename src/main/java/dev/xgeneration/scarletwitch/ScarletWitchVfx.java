package dev.xgeneration.scarletwitch;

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
 * Cinema-grade 3D Volumetric Geometry + Photon Unreal Bloom VFX for Scarlet Witch:
 *  - Rotating 3D Crimson Floor Rune Circle & 6-point Hex Star beneath levitating Wanda
 *  - 3D Frontal Rotating Hex Shield barrier while holding Runic Ward
 *  - Twin counter-rotating Telekinetic crimson rings orbiting every grabbed enemy
 *  - Giant 22-block 3D Crimson Hexagonal Dome ("The Hex") with meridian ribs & pulsing zenith crest
 *  - Double-helix spiraling crimson chaos beams, curving chaos bolts, jagged black-crimson Reality Rift & "No More..." Finale!
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ScarletWitchVfx {
    private static final ResourceLocation TEX_RING = ResourceLocation.fromNamespaceAndPath("photon", "textures/particle/ring.png");
    private static final ResourceLocation TEX_LASER = ResourceLocation.fromNamespaceAndPath("photon", "textures/particle/laser.png");
    private static final List<ActiveVfx> EFFECTS = new ArrayList<>();

    private record ActiveVfx(ScarletWitchFx.VfxKind kind, ResourceLocation dim, int ownerId,
                             Vec3 origin, Vec3 target, float radius, long startTick, int duration) {}

    private ScarletWitchVfx() {}

    static void clear() {
        EFFECTS.clear();
    }

    static void onVfx(ScarletWitchFx.VfxPacket pkt) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(pkt.dim())) return;
        if (EFFECTS.size() >= 36) EFFECTS.remove(0);
        EFFECTS.add(new ActiveVfx(pkt.kind(), pkt.dim(), pkt.ownerId(), pkt.origin(), pkt.target(),
            pkt.radius(), level.getGameTime(), Math.max(8, pkt.durationTicks())));

        try {
            switch (pkt.kind()) {
                case CHAOS_BOLT -> spawnPhotonBurst(level, pkt.target(), 0.45f, 18, 0xFFFF2448, TEX_RING);
                case SPIRAL_BEAM -> {
                    spawnPhotonBurst(level, pkt.origin(), 0.35f, 14, 0xFFFF4268, TEX_RING);
                    spawnPhotonBurst(level, pkt.target(), 0.65f, 26, 0xFFFF1838, TEX_RING);
                }
                case TELEKINESIS_SLAM -> spawnPhotonBurst(level, pkt.target(), 0.72f, 28, 0xFFFF2044, TEX_RING);
                case REALITY_CRUSH -> spawnPhotonBurst(level, pkt.origin(), 0.85f, 40, 0xFFE80C32, TEX_RING);
                case WARD_PULSE -> spawnPhotonBurst(level, pkt.origin(), 0.80f, 32, 0xFFFF3860, TEX_RING);
                case REALITY_RIFT -> {
                    spawnPhotonBurst(level, pkt.origin(), 0.90f, 46, 0xFFD80828, TEX_RING);
                    spawnPhotonBurst(level, pkt.origin(), 0.65f, 24, 0xFFFF7294, TEX_LASER);
                }
                case REALITY_EXECUTE -> spawnPhotonBurst(level, pkt.origin(), 1.05f, 50, 0xFFFF1844, TEX_RING);
                case HEX_ASCEND_PILLAR -> {
                    spawnPhotonBurst(level, pkt.origin().add(0, 1.5, 0), 1.20f, 60, 0xFFFF1E42, TEX_RING);
                    spawnPhotonBurst(level, pkt.origin().add(0, 7.0, 0), 0.95f, 40, 0xFFFF5C80, TEX_RING);
                }
                case HEX_FINALE -> {
                    spawnPhotonBurst(level, pkt.origin().add(0, 2.0, 0), 1.65f, 80, 0xFFFF143A, TEX_RING);
                    spawnPhotonBurst(level, pkt.origin().add(0, 4.0, 0), 1.35f, 50, 0xFFFF88A4, TEX_LASER);
                }
            }
        } catch (Throwable ignored) {}
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        clear();
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        long now = level.getGameTime();
        float pt = e.getPartialTick();
        float time = now + pt;
        ResourceLocation curDim = level.dimension().location();
        EFFECTS.removeIf(v -> !v.dim.equals(curDim) || now - v.startTick >= v.duration);

        var statuses = ScarletWitchClient.activeStatuses();
        if (EFFECTS.isEmpty() && statuses.isEmpty()) return;

        Vec3 cam = e.getCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = ShaderCompat.lightBuffer(buffers);

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();

        // ===== 1. PERSISTENT STATUS VFX (Levitation Floor Rune, Hex Shield, Telekinesis Rings, The Hex 22m Dome!) =====
        for (var entry : statuses.entrySet()) {
            Entity owner = level.getEntity(entry.getKey());
            var st = entry.getValue();
            if (owner != null && owner.isAlive()) {
                Vec3 pos = owner.getPosition(pt);
                // 1a. Rotating 3D Crimson Floor Rune Circle while Levitating or in Chaos Form!
                if (st.flying || st.chaosForm) {
                    float r = st.chaosForm ? 1.85f : 1.35f;
                    Vec3 floor = pos.add(0, 0.08, 0);
                    float rot = time * 0.045f;
                    drawRing(mat, vc, floor, new Vec3(0, 1, 0), r, 0.09f, 1.0f, 0.14f, 0.30f, 0.85f);
                    drawRing(mat, vc, floor, new Vec3(0, 1, 0), r * 0.72f, 0.05f, 1.0f, 0.56f, 0.68f, 0.90f);
                    drawHexStar(mat, vc, floor, new Vec3(0, 1, 0), r * 0.92f, rot, 0.055f, 1.0f, 0.22f, 0.38f, 0.88f);
                    if (st.chaosForm) {
                        drawHexStar(mat, vc, floor.add(0, 0.05, 0), new Vec3(0, 1, 0), r * 0.68f, -rot * 1.4f, 0.045f, 1.0f, 0.72f, 0.80f, 0.82f);
                    }
                }

                // 1b. Frontal 3D Rotating Hex Shield while holding Runic Ward!
                if (st.shieldActive) {
                    Vec3 look = owner.getViewVector(pt).normalize();
                    Vec3 sc = owner.getEyePosition(pt).add(look.scale(1.55)).add(0, -0.15, 0);
                    float rot = time * 0.08f;
                    drawRing(mat, vc, sc, look, 1.85f, 0.14f, 1.0f, 0.12f, 0.28f, 0.85f);
                    drawRing(mat, vc, sc, look, 1.30f, 0.08f, 1.0f, 0.62f, 0.74f, 0.88f);
                    drawHexStar(mat, vc, sc, look, 1.72f, rot, 0.07f, 1.0f, 0.20f, 0.38f, 0.92f);
                    drawHexStar(mat, vc, sc, look, 1.18f, -rot * 1.5f, 0.05f, 1.0f, 0.76f, 0.84f, 0.82f);
                }
            }

            // 1c. Twin Counter-Rotating Crimson Telekinesis Rings orbiting EVERY grabbed enemy!
            if (st.heldIds != null) {
                for (int hid : st.heldIds) {
                    Entity target = level.getEntity(hid);
                    if (target == null || !target.isAlive()) continue;
                    Vec3 tc = target.getPosition(pt).add(0, target.getBbHeight() * 0.52, 0);
                    float tr = Math.max(0.75f, target.getBbWidth() * 0.95f);
                    double a = time * 0.12;
                    Vec3 tilt1 = new Vec3(Math.cos(a) * 0.45, 1.0, Math.sin(a) * 0.45).normalize();
                    Vec3 tilt2 = new Vec3(-Math.sin(a) * 0.55, 1.0, Math.cos(a) * 0.55).normalize();
                    drawRing(mat, vc, tc, tilt1, tr, 0.08f, 1.0f, 0.12f, 0.28f, 0.92f);
                    drawRing(mat, vc, tc, tilt2, tr * 1.18f, 0.06f, 1.0f, 0.58f, 0.70f, 0.86f);
                }
            }

            // 1d. THE HEX — Giant 22-block 3D Translucent Crimson Hexagonal Dome!
            if (st.hexTicks > 0 && st.hexCenter != null) {
                float fade = st.hexTicks < 24 ? st.hexTicks / 24.0f : 1.0f;
                drawHexDome(mat, vc, st.hexCenter, ScarletWitchAbility.HEX_RADIUS, time, fade);
            }
        }

        // ===== 2. TRANSIENT BURST & BEAM VFX =====
        for (ActiveVfx v : EFFECTS) {
            float age = (now - v.startTick) + pt;
            float prog = Mth.clamp(age / v.duration, 0f, 1f);
            float fade = 1.0f - prog * prog;

            switch (v.kind) {
                case CHAOS_BOLT -> drawChaosBolt(mat, vc, v.origin, v.target, prog, fade, time);
                case SPIRAL_BEAM -> drawDoubleHelixBeam(mat, vc, v.origin, v.target, prog, fade, time);
                case TELEKINESIS_SLAM -> {
                    float r = Mth.lerp((float) Math.sqrt(prog), 0.6f, v.radius * 1.35f);
                    drawRing(mat, vc, v.target, new Vec3(0, 1, 0), r, 0.24f, 1.0f, 0.14f, 0.30f, 0.90f * fade);
                    drawHexStar(mat, vc, v.target.add(0, 0.12, 0), new Vec3(0, 1, 0), r * 0.88f, time * 0.09f, 0.10f, 1.0f, 0.60f, 0.72f, 0.85f * fade);
                }
                case REALITY_CRUSH -> {
                    // Imploding rings followed by explosive crimson shock!
                    float rIn = Mth.lerp(Math.min(1f, prog * 2.1f), v.radius, 0.18f);
                    drawRing(mat, vc, v.origin, new Vec3(0, 1, 0), rIn, 0.20f, 0.90f, 0.05f, 0.22f, 0.92f * fade);
                    drawRing(mat, vc, v.origin, new Vec3(1, 0.35, 0).normalize(), rIn * 0.9f, 0.16f, 1.0f, 0.45f, 0.60f, 0.90f * fade);
                    drawRing(mat, vc, v.origin, new Vec3(0, 0.35, 1).normalize(), rIn * 0.9f, 0.16f, 1.0f, 0.16f, 0.34f, 0.88f * fade);
                    if (prog > 0.38f) {
                        float outP = (prog - 0.38f) / 0.62f;
                        float rOut = Mth.lerp(outP, 0.4f, v.radius * 1.45f);
                        drawRing(mat, vc, v.origin, new Vec3(0, 1, 0), rOut, 0.18f, 1.0f, 0.20f, 0.38f, 0.85f * (1f - outP));
                    }
                }
                case WARD_PULSE -> {
                    float r = Mth.lerp((float) Math.sqrt(prog), 0.9f, v.radius);
                    drawRing(mat, vc, v.origin, new Vec3(0, 1, 0), r, 0.26f, 1.0f, 0.14f, 0.32f, 0.88f * fade);
                    drawRing(mat, vc, v.origin, new Vec3(0, 1, 0), r * 0.82f, 0.10f, 1.0f, 0.68f, 0.78f, 0.92f * fade);
                    drawHexStar(mat, vc, v.origin, new Vec3(0, 1, 0), r * 0.90f, time * 0.08f, 0.11f, 1.0f, 0.24f, 0.44f, 0.85f * fade);
                }
                case REALITY_RIFT -> drawRealityRift(mat, vc, v.origin, v.target, v.radius, prog, fade, time);
                case REALITY_EXECUTE -> {
                    float r = Mth.lerp(prog, 0.35f, v.radius * 1.3f);
                    drawRing(mat, vc, v.origin, new Vec3(0, 1, 0), r, 0.22f, 1.0f, 0.10f, 0.28f, 0.95f * fade);
                    drawHexStar(mat, vc, v.origin, new Vec3(0, 1, 0), r * 1.05f, time * 0.14f, 0.14f, 1.0f, 0.74f, 0.84f, 0.95f * fade);
                    drawCylinder(mat, vc, v.origin.add(0, -1.8, 0), v.origin.add(0, 3.8, 0), 0.35f * fade, 1.0f, 0.22f, 0.42f, 0.80f * fade);
                }
                case HEX_ASCEND_PILLAR -> {
                    // Towering skyward scarlet pillar + 3 rising giant rune rings!
                    float rad = Mth.lerp(prog, 1.8f, 0.45f);
                    drawCylinder(mat, vc, v.origin, v.target, rad, 0.95f, 0.08f, 0.24f, 0.48f * fade);
                    drawCylinder(mat, vc, v.origin, v.target, rad * 0.42f, 1.0f, 0.68f, 0.78f, 0.82f * fade);
                    for (int i = 0; i < 3; i++) {
                        float phase = Mth.clamp(prog * 1.45f - i * 0.16f, 0f, 1f);
                        if (phase <= 0.01f) continue;
                        Vec3 rc = v.origin.add(0, 0.4 + phase * 10.0, 0);
                        float rr = Mth.lerp(phase, 2.2f, 10.5f);
                        drawRing(mat, vc, rc, new Vec3(0, 1, 0), rr, 0.24f, 1.0f, 0.16f, 0.34f, 0.88f * (1f - phase * 0.6f) * fade);
                        drawHexStar(mat, vc, rc, new Vec3(0, 1, 0), rr * 0.90f, time * 0.07f * (i % 2 == 0 ? 1 : -1), 0.10f, 1.0f, 0.56f, 0.70f, 0.82f * fade);
                    }
                }
                case HEX_FINALE -> {
                    float r = Mth.lerp((float) Math.sqrt(prog), 1.5f, v.radius * 1.15f);
                    drawRing(mat, vc, v.origin.add(0, 1.2, 0), new Vec3(0, 1, 0), r, 0.55f, 1.0f, 0.10f, 0.26f, 0.94f * fade);
                    drawRing(mat, vc, v.origin.add(0, 1.2, 0), new Vec3(0, 1, 0), r * 0.85f, 0.24f, 1.0f, 0.74f, 0.82f, 0.96f * fade);
                    drawHexStar(mat, vc, v.origin.add(0, 1.4, 0), new Vec3(0, 1, 0), r * 0.92f, time * 0.10f, 0.22f, 1.0f, 0.24f, 0.44f, 0.90f * fade);
                }
            }
        }

        pose.popPose();
        buffers.endBatch(ShaderCompat.lightning());
    }

    // ==================== SIGNATURE SCARLET WITCH GEOMETRY ====================
    private static void drawHexDome(Matrix4f mat, VertexConsumer vc, Vec3 center, float R, float time, float fade) {
        // 1. Ground-level glowing boundary ring + slowly rotating floor hex inscription
        float pulse = 0.85f + 0.15f * Mth.sin(time * 0.14f);
        drawRing(mat, vc, center.add(0, 0.15, 0), new Vec3(0, 1, 0), R, 0.35f, 1.0f, 0.10f, 0.26f, 0.78f * pulse * fade);
        drawRing(mat, vc, center.add(0, 0.20, 0), new Vec3(0, 1, 0), R - 0.55f, 0.12f, 1.0f, 0.62f, 0.74f, 0.72f * fade);

        // 2. 4 glowing latitude rings rising up the dome hemisphere
        float[] elevs = { 0.18f, 0.42f, 0.66f, 0.88f };
        for (int i = 0; i < elevs.length; i++) {
            float sinE = elevs[i];
            float cosE = (float) Math.sqrt(Math.max(0.01f, 1f - sinE * sinE));
            float lr = R * cosE;
            float ly = R * sinE;
            float alpha = (0.34f + 0.08f * (i == 0 ? 1 : 0)) * pulse * fade;
            drawRing(mat, vc, center.add(0, ly, 0), new Vec3(0, 1, 0), lr, 0.18f, 1.0f, 0.12f, 0.28f, alpha);
        }

        // 3. 12 glowing meridian ribs arching from ground to zenith (gives iconic Hex energy-wall silhouette!)
        int meridians = 12;
        int arcSteps = 8;
        float rot = time * 0.008f;
        for (int m = 0; m < meridians; m++) {
            double ang = rot + (Math.PI * 2.0 * m) / meridians;
            double cx = Math.cos(ang), cz = Math.sin(ang);
            double tx = -cz * 0.11, tz = cx * 0.11;
            for (int s = 0; s < arcSteps; s++) {
                double e0 = (Math.PI * 0.5 * s) / arcSteps;
                double e1 = (Math.PI * 0.5 * (s + 1)) / arcSteps;
                Vec3 p0 = center.add(cx * R * Math.cos(e0), R * Math.sin(e0), cz * R * Math.cos(e0));
                Vec3 p1 = center.add(cx * R * Math.cos(e1), R * Math.sin(e1), cz * R * Math.cos(e1));
                Vec3 side = new Vec3(tx, 0, tz);
                drawQuad(mat, vc, p0.subtract(side), p0.add(side), p1.add(side), p1.subtract(side),
                    1.0f, 0.14f, 0.30f, 0.30f * pulse * fade);
            }
        }

        // 4. Translucent crimson energy shimmer shell around lower dome belt (subtle so world stays crystal clear!)
        int beltSegs = 24;
        float beltH = R * 0.34f;
        float rTop = (float) Math.sqrt(R * R - beltH * beltH);
        for (int i = 0; i < beltSegs; i++) {
            double a0 = (Math.PI * 2.0 * i) / beltSegs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / beltSegs;
            Vec3 b0 = center.add(Math.cos(a0) * R, 0.1, Math.sin(a0) * R);
            Vec3 b1 = center.add(Math.cos(a1) * R, 0.1, Math.sin(a1) * R);
            Vec3 t1 = center.add(Math.cos(a1) * rTop, beltH, Math.sin(a1) * rTop);
            Vec3 t0 = center.add(Math.cos(a0) * rTop, beltH, Math.sin(a0) * rTop);
            drawQuad(mat, vc, b0, b1, t1, t0, 0.92f, 0.06f, 0.22f, 0.11f * pulse * fade);
        }

        // 5. Rotating Hex Star crown floating at the dome zenith
        drawHexStar(mat, vc, center.add(0, R * 0.94, 0), new Vec3(0, 1, 0), 5.5f, time * 0.04f, 0.18f, 1.0f, 0.42f, 0.58f, 0.65f * fade);
    }

    private static void drawChaosBolt(Matrix4f mat, VertexConsumer vc, Vec3 origin, Vec3 target, float prog, float fade, float time) {
        Vec3 delta = target.subtract(origin);
        double dist = delta.length();
        if (dist < 0.2) return;
        Vec3 dir = delta.normalize();
        Vec3 ref = Math.abs(dir.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(ref).normalize();
        Vec3 v = dir.cross(u).normalize();

        // Swirling curved chaos ribbon from hand to target
        int steps = 14;
        Vec3 prev = origin;
        for (int i = 1; i <= steps; i++) {
            float f = (float) i / steps;
            double swirl = Math.sin(f * Math.PI) * 0.35;
            double ang = f * 8.0 + time * 0.45;
            Vec3 cur = origin.lerp(target, f).add(u.scale(Math.cos(ang) * swirl)).add(v.scale(Math.sin(ang) * swirl));
            drawCylinder(mat, vc, prev, cur, 0.11f * (1f - prog * 0.35f), 1.0f, 0.14f, 0.32f, 0.85f * fade);
            drawCylinder(mat, vc, prev, cur, 0.045f, 1.0f, 0.82f, 0.88f, 0.96f * fade);
            prev = cur;
        }
        // Impact crimson hex-star burst
        float ir = Mth.lerp(prog, 0.45f, 1.75f);
        drawRing(mat, vc, target, dir, ir, 0.14f, 1.0f, 0.16f, 0.34f, 0.88f * fade);
        drawHexStar(mat, vc, target, dir, ir * 0.92f, time * 0.16f, 0.07f, 1.0f, 0.66f, 0.78f, 0.90f * fade);
    }

    private static void drawDoubleHelixBeam(Matrix4f mat, VertexConsumer vc, Vec3 origin, Vec3 tip, float prog, float fade, float time) {
        Vec3 delta = tip.subtract(origin);
        double dist = delta.length();
        if (dist < 0.2) return;
        Vec3 dir = delta.normalize();
        Vec3 ref = Math.abs(dir.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(ref).normalize();
        Vec3 v = dir.cross(u).normalize();

        // Radiant crimson core beam
        drawCylinder(mat, vc, origin, tip, 0.28f * (1f - prog * 0.3f), 0.96f, 0.10f, 0.26f, 0.62f * fade);
        drawCylinder(mat, vc, origin, tip, 0.11f, 1.0f, 0.86f, 0.90f, 0.96f * fade);

        // Twin intertwining 3D scarlet chaos helices!
        int segs = Math.min(34, Math.max(12, (int) (dist * 1.4)));
        for (int strand = 0; strand < 2; strand++) {
            double phaseOff = strand * Math.PI + time * 0.55;
            Vec3 prev = null;
            for (int i = 0; i <= segs; i++) {
                double f = (double) i / segs;
                double ang = f * dist * 1.15 + phaseOff;
                double hr = 0.46 * (0.4 + 0.6 * Math.sin(f * Math.PI));
                Vec3 pt = origin.lerp(tip, f).add(u.scale(Math.cos(ang) * hr)).add(v.scale(Math.sin(ang) * hr));
                if (prev != null) {
                    drawCylinder(mat, vc, prev, pt, 0.085f, 1.0f, 0.22f, 0.42f, 0.88f * fade);
                }
                prev = pt;
            }
        }
        // 4 expanding scarlet rune rings along beam
        for (int i = 0; i < 4; i++) {
            float f = (prog * 1.2f + i / 4.0f) % 1.0f;
            Vec3 rc = origin.lerp(tip, f);
            drawRing(mat, vc, rc, dir, 0.72f + f * 0.45f, 0.10f, 1.0f, 0.18f, 0.38f, 0.82f * fade);
        }
    }

    private static void drawRealityRift(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 lookDir, float radius,
                                        float prog, float fade, float time) {
        Vec3 normal = lookDir.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : new Vec3(lookDir.x, 0, lookDir.z).normalize();
        if (normal.lengthSqr() < 1e-4) normal = new Vec3(0, 0, 1);
        Vec3 right = normal.cross(new Vec3(0, 1, 0)).normalize();
        Vec3 up = new Vec3(0, 1, 0);

        float open = prog < 0.18f ? prog / 0.18f : (prog > 0.82f ? (1f - prog) / 0.18f : 1f);
        float halfH = 3.6f * open;
        float halfW = 1.05f * open;

        // 1. Jagged dark-crimson obsidian space tear diamond!
        Vec3 top = center.add(up.scale(halfH));
        Vec3 bot = center.add(up.scale(-halfH));
        Vec3 lMid = center.add(right.scale(-halfW)).add(up.scale(0.35 * Mth.sin(time * 0.4f)));
        Vec3 rMid = center.add(right.scale(halfW)).add(up.scale(-0.35 * Mth.sin(time * 0.4f)));

        // Outer glowing scarlet rift rim
        drawQuad(mat, vc, top, rMid.add(right.scale(0.35)), bot, lMid.add(right.scale(-0.35)), 1.0f, 0.10f, 0.28f, 0.85f * fade);
        // Inner blinding magenta-white reality seam (offset slightly along normal to eliminate any z-fighting!)
        Vec3 nOff = normal.scale(0.03);
        Vec3 iTop = top.add(up.scale(-0.35)), iBot = bot.add(up.scale(0.35));
        Vec3 iR = rMid.scale(0.55).add(center.scale(0.45)), iL = lMid.scale(0.55).add(center.scale(0.45));
        drawQuad(mat, vc, iTop.add(nOff), iR.add(nOff), iBot.add(nOff), iL.add(nOff), 1.0f, 0.84f, 0.92f, 0.94f * fade);
        drawQuad(mat, vc, iTop.subtract(nOff), iR.subtract(nOff), iBot.subtract(nOff), iL.subtract(nOff), 1.0f, 0.84f, 0.92f, 0.94f * fade);

        // 2. Contracting suction rune rings pulling air & enemies inward!
        for (int i = 0; i < 4; i++) {
            float phase = (prog * 2.2f + i / 4.0f) % 1.0f;
            float r = Mth.lerp(phase, radius, 0.65f);
            drawRing(mat, vc, center, normal, r, 0.14f, 0.95f, 0.12f, 0.30f, 0.78f * (1f - phase * 0.35f) * fade);
            if (i % 2 == 0) {
                drawHexStar(mat, vc, center, normal, r * 0.88f, time * 0.09f * (i == 0 ? 1 : -1), 0.08f, 1.0f, 0.54f, 0.68f, 0.75f * fade);
            }
        }
    }

    // ==================== PHOTON UNREAL BLOOM & PRIMITIVES ====================
    private static void spawnPhotonBurst(ClientLevel level, Vec3 center, float speed, int count, int startArgb, ResourceLocation tex) {
        ParticleEmitter pe = new ParticleEmitter();
        ParticleConfig cfg = pe.config;
        cfg.setDuration(10);
        cfg.setLooping(false);
        cfg.setMaxParticles(Math.max(36, count * 2));
        cfg.setStartLifetime(new RandomConstant(10, 20, false));
        cfg.setStartSpeed(new RandomConstant(speed * 0.55f, speed * 1.40f, true));
        cfg.setStartSize(new NumberFunction3(
            new RandomConstant(0.20f, 0.44f, true),
            new RandomConstant(0.20f, 0.44f, true),
            new RandomConstant(0.20f, 0.44f, true)));
        cfg.setStartColor(new Color(startArgb));
        cfg.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(count));
        burst.cycles = 1;
        burst.probability = 1.0f;
        cfg.emission.setBursts(List.of(burst));

        Sphere sp = new Sphere();
        sp.setRadius(0.45f);
        sp.setRadiusThickness(0.45f);
        cfg.shape.setShape(sp);

        cfg.colorOverLifetime.setEnable(true);
        cfg.colorOverLifetime.setColor(gradient(0xFFFFD8E4, startArgb, 0x00600018));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(tex));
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

    private static void drawHexStar(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 normal,
                                    float radius, float rot, float stroke, float r, float g, float bl, float alpha) {
        if (radius <= 0.1f || alpha <= 1e-3f) return;
        Vec3 axis = normal.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : normal.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize();
        Vec3 v = axis.cross(u).normalize();
        // Two overlapping equilateral triangles forming a classic 6-pointed scarlet hex sigil!
        for (int tri = 0; tri < 2; tri++) {
            double base = rot + tri * (Math.PI / 3.0);
            for (int k = 0; k < 3; k++) {
                double a0 = base + k * (Math.PI * 2.0 / 3.0);
                double a1 = base + (k + 1) * (Math.PI * 2.0 / 3.0);
                Vec3 p0 = center.add(u.scale(Math.cos(a0) * radius)).add(v.scale(Math.sin(a0) * radius));
                Vec3 p1 = center.add(u.scale(Math.cos(a1) * radius)).add(v.scale(Math.sin(a1) * radius));
                Vec3 edge = p1.subtract(p0);
                if (edge.lengthSqr() < 1e-5) continue;
                Vec3 perp = edge.cross(axis).normalize().scale(stroke);
                drawQuad(mat, vc, p0.subtract(perp), p0.add(perp), p1.add(perp), p1.subtract(perp), r, g, bl, alpha);
            }
        }
    }

    private static void drawCylinder(Matrix4f mat, VertexConsumer vc, Vec3 a, Vec3 b,
                                     float radius, float r, float g, float bl, float alpha) {
        Vec3 delta = b.subtract(a);
        if (delta.lengthSqr() < 1e-5 || radius <= 1e-4f || alpha <= 1e-3f) return;
        Vec3 axis = delta.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize().scale(radius);
        Vec3 v = axis.cross(u).normalize().scale(radius);
        int sides = 12;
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
