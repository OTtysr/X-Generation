package dev.xgeneration.magik;

import dev.xgeneration.client.ShaderCompat;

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
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Shader-Safe True 3D Textured Volumetric + Photon VFX for Magik (秘客):
 *  - Strictly separated MultiBufferSource passes (getBuffer -> emit -> endBatch per RenderType!)
 *    so each texture (magik_slash, magik_portal, magik_rune, shock_ring) binds cleanly under Vanilla & Oculus.
 *  - True 3D beveled curved anime slash crescents with animated leading head & trailing tail.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagikVfx {
    private static final ResourceLocation TEX_SLASH = XGeneration.id("textures/vfx/magik_slash.png");
    private static final ResourceLocation TEX_PORTAL = XGeneration.id("textures/vfx/magik_portal.png");
    private static final ResourceLocation TEX_RUNE = XGeneration.id("textures/vfx/magik_rune.png");
    private static final ResourceLocation TEX_RING = XGeneration.id("textures/vfx/shock_ring.png");

    private static final class ActiveFx {
        final MagikNet.VfxKind kind;
        final Vec3 p1, p2;
        final float scale;
        final boolean dark;
        final int variant;
        final int maxAge;
        int age;

        ActiveFx(MagikNet.VfxKind kind, Vec3 p1, Vec3 p2, float scale, boolean dark, int variant, int maxAge) {
            this.kind = kind;
            this.p1 = p1;
            this.p2 = p2;
            this.scale = scale;
            this.dark = dark;
            this.variant = variant;
            this.maxAge = maxAge;
        }
    }

    private static final class ActivePortal {
        final Vec3 a, b, axis;
        final boolean dark;
        final int maxAge;
        int age;

        ActivePortal(Vec3 a, Vec3 b, Vec3 axis, boolean dark, int maxAge) {
            this.a = a;
            this.b = b;
            this.axis = axis;
            this.dark = dark;
            this.maxAge = maxAge;
        }
    }

    private static final List<ActiveFx> FX = new ArrayList<>();
    private static final Map<Integer, ActivePortal> PORTALS = new HashMap<>();

    private MagikVfx() {}

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        FX.clear();
        PORTALS.clear();
    }

    static void onVfx(MagikNet.Vfx pkt) {
        ClientLevel lvl = Minecraft.getInstance().level;
        if (lvl == null || !lvl.dimension().location().equals(pkt.dimension())) return;
        // Echo uses its own optional channel and its own render path.
        if(pkt.kind()==MagikNet.VfxKind.ECHO_RIFT||pkt.kind()==MagikNet.VfxKind.ECHO_CUT) return;
        MagikPhotonFx.onVfx(lvl, pkt);
        // Native cuts leave their ribbon on the held model, including during a miss.
        // Better Combat owns its own swing state. Keep its existing impact fallback.
        if (!MagikControls.betterCombat() && (pkt.kind() == MagikNet.VfxKind.GREAT_SWEEP
                || pkt.kind() == MagikNet.VfxKind.LONG_CUT)) return;

        int life = switch (pkt.kind()) {
            case GREAT_SWEEP -> 10;
            case GREAT_WAVE -> 8;
            case LONG_CUT -> 7;
            case DASH_TRAIL -> 11;
            case PORTAL_STEP -> 14;
            case DEMON_SUMMON -> 24;
            case DEMON_SLAM -> 14;
            case DEMON_GRIP -> 16;
            case DARKCHYLDE_BURST -> 28;
            case ECHO_RIFT,ECHO_CUT -> 0;
        };
        if (FX.size() > 64) FX.remove(0);
        FX.add(new ActiveFx(pkt.kind(),
            new Vec3(pkt.x1(), pkt.y1(), pkt.z1()),
            new Vec3(pkt.x2(), pkt.y2(), pkt.z2()),
            pkt.scale(), pkt.dark(), pkt.variant(), life));
    }

    static void onPortal(MagikNet.PortalSync pkt) {
        ClientLevel lvl = Minecraft.getInstance().level;
        if (lvl == null || !lvl.dimension().location().equals(pkt.dimension())) return;
        if (!pkt.active() || pkt.duration() <= 0) {
            PORTALS.remove(pkt.ownerId());
            return;
        }
        Vec3 axis = new Vec3(pkt.axisX(), 0, pkt.axisZ());
        if (axis.lengthSqr() < 1e-4) axis = new Vec3(0, 0, 1);
        PORTALS.put(pkt.ownerId(), new ActivePortal(
            new Vec3(pkt.ax(), pkt.ay(), pkt.az()),
            new Vec3(pkt.bx(), pkt.by(), pkt.bz()),
            axis.normalize(), pkt.dark(), pkt.duration() + 2));
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        ClientLevel lvl = Minecraft.getInstance().level;
        Iterator<ActiveFx> it = FX.iterator();
        while (it.hasNext()) {
            ActiveFx f = it.next();
            f.age++;
            if (f.age >= f.maxAge) it.remove();
        }
        Iterator<Map.Entry<Integer, ActivePortal>> pit = PORTALS.entrySet().iterator();
        while (pit.hasNext()) {
            ActivePortal p = pit.next().getValue();
            p.age++;
            if (lvl != null && (p.age % 6) == 0) {
                MagikPhotonFx.spawnPortalAmbient(lvl, p.a);
                MagikPhotonFx.spawnPortalAmbient(lvl, p.b);
            }
            if (p.age >= p.maxAge) pit.remove();
        }
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel lvl = mc.level;
        if (lvl == null) return;

        List<Magik.Demon> demons = mc.player != null
            ? lvl.getEntitiesOfClass(Magik.Demon.class, mc.player.getBoundingBox().inflate(48))
            : List.of();
        boolean hasDarkPlayer = false;
        for (Player pl : lvl.players()) {
            if (Magik.darkchylde(pl)) { hasDarkPlayer = true; break; }
        }
        if (FX.isEmpty() && PORTALS.isEmpty() && demons.isEmpty() && !hasDarkPlayer) return;

        Vec3 cam = e.getCamera().getPosition();
        float pt = e.getPartialTick();
        float time = lvl.getGameTime() + pt;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        // === PASS 1: Limbo Stepping Disc Portals (magik_portal.png) ===
        if (!PORTALS.isEmpty()) {
            RenderType rtPortal = RenderType.entityTranslucentEmissive(TEX_PORTAL, false);
            VertexConsumer vc = buffers.getBuffer(rtPortal);
            for (ActivePortal p : PORTALS.values()) {
                float prog = Mth.clamp((p.age + pt) / p.maxAge, 0f, 1f);
                float pop = Mth.clamp((p.age + pt) / 4.0f, 0f, 1f);
                float fade = prog > 0.85f ? (1f - prog) / 0.15f : 1f;
                float alpha = pop * fade;
                float size = (2.15f + 0.12f * Mth.sin(time * 0.25f)) * (0.45f + 0.55f * pop);
                float spin = time * 0.08f;
                float pr = 1.0f, pg = p.dark ? 0.55f : 1.0f, pb = p.dark ? 0.85f : 1.0f;
                drawRotatedQuad(vc, mat, norm, p.a.add(0, 1.15, 0), p.axis, size, spin, pr, pg, pb, 0.92f * alpha);
                drawRotatedQuad(vc, mat, norm, p.b.add(0, 1.15, 0), p.axis, size, -spin, pr, pg, pb, 0.92f * alpha);
            }
            buffers.endBatch(rtPortal);
        }

        // === PASS 2: Limbo Demonic Summoning Runes (magik_rune.png) ===
        {
            RenderType rtRune = RenderType.entityTranslucentEmissive(TEX_RUNE, false);
            VertexConsumer vc = buffers.getBuffer(rtRune);
            for (ActivePortal p : PORTALS.values()) {
                float prog = Mth.clamp((p.age + pt) / p.maxAge, 0f, 1f);
                float pop = Mth.clamp((p.age + pt) / 4.0f, 0f, 1f);
                float fade = prog > 0.85f ? (1f - prog) / 0.15f : 1f;
                float alpha = pop * fade;
                float size = (2.15f + 0.12f * Mth.sin(time * 0.25f)) * (0.45f + 0.55f * pop);
                float spin = time * 0.08f;
                drawRotatedQuad(vc, mat, norm, p.a.add(0, 0.06, 0), new Vec3(0, 1, 0), size * 0.95f, spin * 0.7f, 1.0f, 0.72f, 0.28f, 0.65f * alpha);
                drawRotatedQuad(vc, mat, norm, p.b.add(0, 0.06, 0), new Vec3(0, 1, 0), size * 0.95f, -spin * 0.7f, 0.82f, 0.28f, 1.0f, 0.65f * alpha);
            }
            for (Magik.Demon d : demons) {
                if (!d.isAlive() || d.isInvisible()) continue;
                Vec3 dp = d.getPosition(pt);
                boolean trap = d.animationState() == 3 || d.animationState() == 4;
                float dia = trap ? 5.6f : 1.85f;
                float spin = time * (trap ? 0.07f : 0.10f);
                drawRotatedQuad(vc, mat, norm, dp.add(0, 0.06, 0), new Vec3(0, 1, 0), dia, spin,
                    trap ? 1.0f : 0.88f, trap ? 0.34f : 0.18f, trap ? 0.16f : 0.96f, trap ? 0.78f : 0.62f);
            }
            for (Player pl : lvl.players()) {
                if (!Magik.darkchylde(pl) || pl.isInvisible()) continue;
                Vec3 pp = pl.getPosition(pt);
                drawRotatedQuad(vc, mat, norm, pp.add(0, 0.05, 0), new Vec3(0, 1, 0), 2.55f, time * 0.06f, 1.0f, 0.18f, 0.56f, 0.58f);
            }
            for (ActiveFx f : FX) {
                float t = Mth.clamp((f.age + pt) / f.maxAge, 0f, 1f);
                float alpha = 1.0f - t * t;
                if (f.kind == MagikNet.VfxKind.DEMON_SUMMON) {
                    float dia = (1.6f + 2.4f * (1f - (1f - t) * (1f - t))) * f.scale;
                    drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.08, 0), new Vec3(0, 1, 0), dia, time * 0.14f, 1.0f, 0.38f, 0.16f, 0.88f * alpha);
                } else if (f.kind == MagikNet.VfxKind.DEMON_SLAM) {
                    float dia = f.scale * (0.55f + 1.65f * t);
                    drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.08, 0), new Vec3(0, 1, 0), dia * 0.92f, -time * 0.10f, 1.0f, 0.76f, 0.28f, 0.74f * alpha);
                } else if (f.kind == MagikNet.VfxKind.DARKCHYLDE_BURST) {
                    float dia = 2.2f + 6.5f * t;
                    drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.08, 0), new Vec3(0, 1, 0), dia, time * 0.12f, 1.0f, 0.16f, 0.54f, 0.90f * alpha);
                }
            }
            buffers.endBatch(rtRune);
        }

        // === PASS 3: Shockwave & Dimensional Rings (shock_ring.png) ===
        if (!FX.isEmpty()) {
            RenderType rtRing = RenderType.entityTranslucentEmissive(TEX_RING, false);
            VertexConsumer vc = buffers.getBuffer(rtRing);
            for (ActiveFx f : FX) {
                float t = Mth.clamp((f.age + pt) / f.maxAge, 0f, 1f);
                float alpha = 1.0f - t * t;
                switch (f.kind) {
                    case PORTAL_STEP -> {
                        float dia = 1.4f + 2.2f * t;
                        drawRotatedQuad(vc, mat, norm, f.p2.add(0, 0.95, 0), new Vec3(0, 1, 0), dia, time * 0.12f, 0.92f, 0.36f, 1.0f, 0.78f * alpha);
                    }
                    case DEMON_SUMMON -> {
                        float dia = (1.6f + 2.4f * (1f - (1f - t) * (1f - t))) * f.scale;
                        drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.35 + t * 1.4, 0), new Vec3(0, 1, 0), dia * 0.85f, -time * 0.16f, 1.0f, 0.72f, 0.24f, 0.72f * alpha);
                    }
                    case DEMON_SLAM -> {
                        float dia = f.scale * (0.55f + 1.65f * t);
                        drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.12, 0), new Vec3(0, 1, 0), dia, time * 0.12f,
                            1.0f, f.dark ? 0.18f : 0.42f, f.dark ? 0.56f : 0.14f, 0.88f * alpha);
                    }
                    case DEMON_GRIP -> {
                        float dia = 1.65f - 0.35f * t;
                        drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.95, 0), new Vec3(0, 1, 0), dia, time * 0.18f, 0.88f, 0.22f, 1.0f, 0.82f * alpha);
                    }
                    case DARKCHYLDE_BURST -> {
                        float dia = 2.2f + 6.5f * t;
                        drawRotatedQuad(vc, mat, norm, f.p1.add(0, 0.5 + t * 3.2, 0), new Vec3(0, 1, 0), dia * 0.95f, -time * 0.16f, 1.0f, 0.52f, 0.80f, 0.82f * alpha);
                        drawRotatedQuad(vc, mat, norm, f.p1.add(0, 1.2 + t * 5.0, 0), new Vec3(0, 1, 0), dia * 0.65f, time * 0.20f, 1.0f, 0.86f, 0.94f, 0.76f * alpha);
                    }
                    default -> {}
                }
            }
            buffers.endBatch(rtRing);
        }

        // === PASS 4: Unified Single-Mesh 3D Volumetric Sword-Slash Crescents & Dash Trails (magik_slash.png) ===
        // Single pass only (magik_slash.png already carries its own white-hot razor core -> plasma tail gradient),
        // eliminating any pink/white double-layer split from front/side angles!
        if (!FX.isEmpty()) {
            RenderType rtSlash = RenderType.entityTranslucentEmissive(TEX_SLASH, false);
            VertexConsumer vc = buffers.getBuffer(rtSlash);
            emitSlashes(vc, mat, norm, pt);
            buffers.endBatch(rtSlash);
        }

        pose.popPose();
    }

    private static void emitSlashes(VertexConsumer vc, Matrix4f mat, Matrix3f norm, float pt) {
        for (ActiveFx f : FX) {
            float t = Mth.clamp((f.age + pt) / f.maxAge, 0f, 1f);
            float alpha = 1.0f - t * t;

            switch (f.kind) {
                case GREAT_SWEEP -> {
                    Vec3 fwd = f.p2.lengthSqr() > 1e-4 ? new Vec3(f.p2.x, 0, f.p2.z) : new Vec3(0, 0, 1);
                    if (fwd.lengthSqr() < 1e-4) fwd = new Vec3(0, 0, 1);
                    fwd = fwd.normalize();
                    Vec3 origin = f.p1.add(fwd.scale(0.32)).add(0, -0.18, 0);
                    float baseRad = f.dark ? 3.10f : 2.35f;
                    float rad = baseRad * (0.88f + 0.16f * t);

                    float headProg = Mth.clamp(t * 3.1f, 0.18f, 1.0f);
                    float tailProg = Mth.clamp((t - 0.16f) * 1.15f, 0.0f, 0.72f);
                    float headAng = Mth.lerp(headProg, 0.45f, -1.32f);
                    float tailAng = Mth.lerp(tailProg, 1.32f, -0.45f);

                    float r1 = 1.00f, g1 = f.dark ? 0.34f : 0.76f, b1 = f.dark ? 0.68f : 0.24f;
                    float thick = rad * 0.48f;
                    drawSlashArc3D(vc, mat, norm, origin, fwd, rad, thick, tailAng, headAng, 0.08f, thick * 0.45f, r1, g1, b1, 0.96f * alpha);
                }
                case GREAT_WAVE -> {
                    Vec3 fwd = f.p2.lengthSqr() > 1e-4 ? f.p2.normalize() : new Vec3(0, 0, 1);
                    float rad = Mth.clamp(f.scale, 1.15f, 2.25f) * 1.15f;
                    float r1 = 1.00f, g1 = f.dark ? 0.34f : 0.76f, b1 = f.dark ? 0.68f : 0.24f;
                    float thick = rad * 0.54f;
                    drawSlashArc3D(vc, mat, norm, f.p1, fwd, rad, thick, 1.22f, -1.22f, Mth.HALF_PI, thick * 0.42f, r1, g1, b1, 0.96f * alpha);
                }
                case LONG_CUT -> {
                    Vec3 fwd = f.p2.lengthSqr() > 1e-4 ? f.p2.normalize() : new Vec3(0, 0, 1);
                    boolean finisher = f.variant == 2;
                    boolean rev = (f.variant & 1) == 1;
                    float dir = rev ? -1.0f : 1.0f;
                    float headProg = Mth.clamp(t * 3.4f, 0.22f, 1.0f);
                    float tailProg = Mth.clamp((t - 0.14f) * 1.25f, 0.0f, 0.70f);
                    float tailA = dir * Mth.lerp(tailProg, 1.08f, -0.35f);
                    float headA = dir * Mth.lerp(headProg, 0.35f, -1.08f);
                    float tilt = dir * 0.52f;
                    float rad = (finisher ? 2.15f : 1.75f) * Mth.clamp(f.scale, 0.9f, 1.35f);
                    Vec3 origin = f.p1.subtract(fwd.scale(0.35));

                    float r1 = finisher ? 1.00f : (f.dark ? 1.00f : 0.52f);
                    float g1 = finisher ? 0.36f : (f.dark ? 0.36f : 0.90f);
                    float b1 = finisher ? 0.80f : (f.dark ? 0.74f : 1.00f);
                    float thick = rad * 0.44f;
                    drawSlashArc3D(vc, mat, norm, origin, fwd, rad, thick, tailA, headA, tilt, thick * 0.45f, r1, g1, b1, 0.95f * alpha);
                    if (finisher) {
                        drawSlashArc3D(vc, mat, norm, origin, fwd, rad * 0.96f, thick * 0.92f, -tailA, -headA, -tilt, thick * 0.42f, 1.0f, 0.62f, 0.94f, 0.88f * alpha);
                    }
                }
                case DASH_TRAIL -> {
                    Vec3 d = f.p2.subtract(f.p1);
                    if (d.lengthSqr() > 0.04) {
                        Vec3 fwd = d.normalize();
                        Vec3 side = fwd.cross(new Vec3(0, 1, 0));
                        if (side.lengthSqr() < 1e-4) side = new Vec3(1, 0, 0);
                        side = side.normalize().scale(0.42 * (1f - 0.5f * t));
                        float r1 = f.dark ? 1.0f : 0.72f, g1 = f.dark ? 0.34f : 0.54f, b1 = f.dark ? 0.76f : 1.0f;
                        quadTex(vc, mat, norm, f.p1.subtract(side), f.p2.subtract(side), f.p2.add(side), f.p1.add(side),
                            0f, 0f, 1f, 1f, r1, g1, b1, 0.88f * alpha);
                    }
                }
                default -> {}
            }
        }
    }

    /**
     * Curved 3D beveled anime sword-slash crescent ribbon centered at `center`, facing `fwd`,
     * tilted by `rollRad`, with `bevelLift` vertical thickness so it is ALWAYS volumetric from 1st & 3rd person!
     */
    private static void drawSlashArc3D(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                       Vec3 center, Vec3 fwd, float outerR, float thickness,
                                       float startAng, float endAng, float rollRad, float bevelLift,
                                       float r, float g, float bl, float alpha) {
        if (alpha <= 1e-3f || Math.abs(endAng - startAng) <= 0.04f) return;
        Vec3 worldUp = Math.abs(fwd.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 rawRight = fwd.cross(worldUp).normalize();
        Vec3 rawUp = rawRight.cross(fwd).normalize();
        float cr = Mth.cos(rollRad), sr = Mth.sin(rollRad);
        Vec3 right = rawRight.scale(cr).add(rawUp.scale(sr)).normalize();
        Vec3 up = right.cross(fwd).normalize();

        int segs = 18;
        float innerR = Math.max(0.20f, outerR - thickness);
        for (int i = 0; i < segs; i++) {
            float u0 = i / (float) segs;
            float u1 = (i + 1) / (float) segs;
            float a0 = Mth.lerp(u0, startAng, endAng);
            float a1 = Mth.lerp(u1, startAng, endAng);
            // Smooth crescent width taper at tail & tip
            float taper0 = Mth.sin(Mth.PI * u0);
            float taper1 = Mth.sin(Mth.PI * u1);
            float rIn0 = Mth.lerp(0.30f + 0.70f * taper0, outerR * 0.96f, innerR);
            float rIn1 = Mth.lerp(0.30f + 0.70f * taper1, outerR * 0.96f, innerR);
            Vec3 lift0 = up.scale(bevelLift * (0.35f + 0.65f * taper0));
            Vec3 lift1 = up.scale(bevelLift * (0.35f + 0.65f * taper1));

            Vec3 d0 = fwd.scale(Mth.cos(a0)).add(right.scale(Mth.sin(a0)));
            Vec3 d1 = fwd.scale(Mth.cos(a1)).add(right.scale(Mth.sin(a1)));
            quadTex(vc, mat, norm,
                center.add(d0.scale(outerR)).add(lift0),
                center.add(d1.scale(outerR)).add(lift1),
                center.add(d1.scale(rIn1)),
                center.add(d0.scale(rIn0)),
                u0, 0f, u1, 1f, r, g, bl, alpha);
        }
    }

    /** Textured double-sided rotating quad perpendicular to `axis` (used for Stepping Disc portals, runes & shock rings). */
    private static void drawRotatedQuad(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                        Vec3 center, Vec3 axis, float diameter, float rotRad,
                                        float r, float g, float bl, float alpha) {
        if (diameter <= 0.02f || alpha <= 1e-3f) return;
        Vec3 n = axis.lengthSqr() < 1e-6 ? new Vec3(0, 1, 0) : axis.normalize();
        Vec3 ref = Math.abs(n.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 baseU = n.cross(ref).normalize();
        Vec3 baseV = n.cross(baseU).normalize();
        float c = Mth.cos(rotRad), s = Mth.sin(rotRad);
        Vec3 u = baseU.scale(c).add(baseV.scale(s)).scale(diameter * 0.5);
        Vec3 v = baseV.scale(c).subtract(baseU.scale(s)).scale(diameter * 0.5);
        quadTex(vc, mat, norm,
            center.subtract(u).subtract(v),
            center.add(u).subtract(v),
            center.add(u).add(v),
            center.subtract(u).add(v),
            0f, 0f, 1f, 1f, r, g, bl, alpha);
    }

    private static void quadTex(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                float u0, float v0, float u1, float v1,
                                float r, float g, float b, float a) {
        int ir = Mth.clamp((int) (r * 255f), 0, 255);
        int ig = Mth.clamp((int) (g * 255f), 0, 255);
        int ib = Mth.clamp((int) (b * 255f), 0, 255);
        int ia = Mth.clamp((int) (a * 255f), 0, 255);
        if (ia <= 1) return;

        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(ir, ig, ib, ia).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(ir, ig, ib, ia).uv(u1, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(ir, ig, ib, ia).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();
        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(ir, ig, ib, ia).uv(u0, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, 1f, 0f).endVertex();

        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(ir, ig, ib, ia).uv(u0, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, -1f, 0f).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(ir, ig, ib, ia).uv(u1, v1).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, -1f, 0f).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(ir, ig, ib, ia).uv(u1, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, -1f, 0f).endVertex();
        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(ir, ig, ib, ia).uv(u0, v0).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(norm, 0f, -1f, 0f).endVertex();
    }
}
