package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Renders 3-layer volumetric 3D ruby-quartz optic beams, traveling shockwave rings,
 * bounce node bursts, wide-angle sweep fans, thermal vent rings, live ricochet previews,
 * and tactical lock brackets.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class CyclopsBeamRenderer {
    private static final int SIDES = 8;
    private static final List<ActiveBeam> BEAMS = new ArrayList<>();

    private record ActiveBeam(CyclopsFx.Kind kind, ResourceLocation dim, int ownerId, List<Vec3> points,
                              float radius, long startTick, int duration, int gearPercent) {}

    private CyclopsBeamRenderer() {}

    static void receive(CyclopsFx.BeamPacket pkt) {
        ClientLevel level = Minecraft.getInstance().level;
        if (level == null || !level.dimension().location().equals(pkt.dim())) return;
        // Replace previous sustained beam from the same owner to avoid double stacking
        if (pkt.kind() == CyclopsFx.Kind.BEAM || pkt.kind() == CyclopsFx.Kind.VISOR_OFF) {
            BEAMS.removeIf(b -> b.ownerId == pkt.ownerId() && b.kind == pkt.kind());
        }
        if (BEAMS.size() >= 48) BEAMS.remove(0);
        BEAMS.add(new ActiveBeam(pkt.kind(), pkt.dim(), pkt.ownerId(), pkt.points(),
            pkt.radius(), level.getGameTime(), Math.max(2, pkt.durationTicks()), pkt.gearPercent()));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        BEAMS.clear();
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        long now = level.getGameTime();
        float pt = e.getPartialTick();
        ResourceLocation curDim = level.dimension().location();

        Iterator<ActiveBeam> it = BEAMS.iterator();
        while (it.hasNext()) {
            ActiveBeam b = it.next();
            if (!b.dim.equals(curDim) || now - b.startTick >= b.duration) {
                it.remove();
            }
        }

        boolean showRicochetPreview = CyclopsClient.aimingRicochet && mc.player != null && Cyclops.hasVisor(mc.player);
        Entity lockedEnt = CyclopsClient.lockedEntityId > 0 ? level.getEntity(CyclopsClient.lockedEntityId) : null;
        if (BEAMS.isEmpty() && !showRicochetPreview && !(lockedEnt instanceof LivingEntity)) return;

        Vec3 cam = e.getCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(RenderType.lightning());

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        float time = now + pt;

        // 1. Active beams & VFX
        for (ActiveBeam b : BEAMS) {
            float age = (now - b.startTick) + pt;
            float prog = Mth.clamp(age / b.duration, 0.0f, 1.0f);
            float fade = b.kind == CyclopsFx.Kind.BEAM || b.kind == CyclopsFx.Kind.VISOR_OFF
                ? 1.0f - prog * 0.35f
                : 1.0f - prog * prog;

            switch (b.kind) {
                case BEAM, VISOR_OFF, LANCE, RECOIL_PULSE -> {
                    if (b.points.size() >= 2) {
                        Vec3 from = liveOrigin(level, b, pt);
                        Vec3 to = b.points.get(1);
                        float pulse = 1.0f + 0.08f * Mth.sin(time * 1.4f);
                        float r = b.radius * pulse;
                        drawRubyBeam(mat, vc, from, to, r, fade, time, b.kind == CyclopsFx.Kind.LANCE);
                        drawShockRings(mat, vc, from, to, r, fade, time, b.kind == CyclopsFx.Kind.VISOR_OFF ? 6 : 3);
                        drawRing(mat, vc, to, to.subtract(from).normalize(), r * (1.25f + prog * 0.9f), r * 0.32f, 1.0f, 0.20f, 0.28f, 0.65f * fade);
                    }
                }
                case RICOCHET -> {
                    for (int i = 0; i < b.points.size() - 1; i++) {
                        Vec3 a = b.points.get(i), c = b.points.get(i + 1);
                        float mult = 1.0f + i * 0.14f;
                        drawRubyBeam(mat, vc, a, c, b.radius * mult, fade, time + i * 2.0f, false);
                        Vec3 segDir = c.subtract(a).normalize();
                        drawRing(mat, vc, c, segDir, b.radius * (1.5f + prog), b.radius * 0.35f, 1.0f, 0.35f, 0.42f, 0.80f * fade);
                    }
                }
                case WIDE_SWEEP -> {
                    if (b.points.size() >= 2) {
                        drawWideSweepFan(mat, vc, b.points.get(0), b.points.get(1).subtract(b.points.get(0)), prog, fade);
                    }
                }
                case VENT_RING -> {
                    if (!b.points.isEmpty()) {
                        float rad = Math.max(0.6f, b.radius * (0.25f + 0.85f * prog));
                        drawRing(mat, vc, b.points.get(0), new Vec3(0, 1, 0), rad, 0.45f, 1.0f, 0.22f, 0.30f, 0.78f * fade);
                        drawRing(mat, vc, b.points.get(0), new Vec3(0, 1, 0), rad * 0.86f, 0.22f, 1.0f, 0.78f, 0.82f, 0.90f * fade);
                    }
                }
            }
        }

        // 2. Live 3D 3-bounce Ricochet Geometry Preview Polyline while holding Slot 3
        if (showRicochetPreview) {
            Vec3 eye = mc.player.getEyePosition(pt).add(mc.player.getViewVector(pt).scale(0.32));
            Vec3 look = mc.player.getViewVector(pt).normalize();
            LivingEntity locked = lockedEnt instanceof LivingEntity liv && liv.isAlive() ? liv : null;
            List<Vec3> preview = CyclopsAbility.computeRicochetPath(level, mc.player, eye, look, locked);
            float pulse = 0.50f + 0.20f * Mth.sin(time * 0.45f);
            for (int i = 0; i < preview.size() - 1; i++) {
                Vec3 a = preview.get(i), c = preview.get(i + 1);
                drawCylinder(mat, vc, a, c, 0.045f, 1.0f, 0.22f, 0.30f, 0.65f * pulse);
                drawCylinder(mat, vc, a, c, 0.020f, 1.0f, 0.85f, 0.88f, 0.90f * pulse);
                if (i < preview.size() - 2) {
                    drawRing(mat, vc, c, c.subtract(a).normalize(), 0.38f, 0.08f, 1.0f, 0.35f, 0.42f, 0.85f * pulse);
                }
            }
        }

        // 3. Tactical Lock 3D Ruby-Quartz Target Bracket
        if (lockedEnt instanceof LivingEntity liv && liv.isAlive()) {
            Vec3 center = liv.getPosition(pt).add(0, liv.getBbHeight() * 0.55, 0);
            float r = Math.max(0.65f, liv.getBbWidth() * 0.85f);
            float bob = Mth.sin(time * 0.22f) * 0.08f;
            drawRing(mat, vc, center.add(0, bob, 0), new Vec3(0, 1, 0), r, 0.09f, 1.0f, 0.16f, 0.26f, 0.88f);
            drawRing(mat, vc, center.add(0, bob, 0), new Vec3(0, 1, 0), r * 0.88f, 0.04f, 1.0f, 0.78f, 0.82f, 0.92f);
        }

        pose.popPose();
        buffers.endBatch(RenderType.lightning());
    }

    private static Vec3 liveOrigin(ClientLevel level, ActiveBeam b, float pt) {
        if (b.points.size() < 2) return Vec3.ZERO;
        Entity owner = level.getEntity(b.ownerId);
        if (owner instanceof LivingEntity liv && liv.isAlive()) {
            Vec3 eye = liv.getEyePosition(pt);
            Vec3 look = liv.getViewVector(pt).normalize();
            return eye.add(look.scale(0.32)).add(0, -0.06, 0);
        }
        return b.points.get(0);
    }

    private static void drawRubyBeam(Matrix4f mat, VertexConsumer vc, Vec3 from, Vec3 to,
                                     float radius, float fade, float time, boolean lance) {
        float flicker = 1.0f + 0.05f * Mth.sin(time * 2.2f);
        float r = radius * flicker;
        // Layer 1: Soft outer crimson glow sheath
        drawCylinder(mat, vc, from, to, r * (lance ? 1.85f : 1.48f), 0.90f, 0.06f, 0.14f, 0.28f * fade);
        // Layer 2: Vivid saturated ruby-quartz body
        drawCylinder(mat, vc, from, to, r * 0.94f, 1.00f, 0.16f, 0.25f, 0.68f * fade);
        // Layer 3: Blazing white-pink core
        drawCylinder(mat, vc, from, to, r * (lance ? 0.56f : 0.44f), 1.00f, 0.86f, 0.90f, 0.96f * fade);
    }

    private static void drawShockRings(Matrix4f mat, VertexConsumer vc, Vec3 from, Vec3 to,
                                       float radius, float fade, float time, int count) {
        Vec3 delta = to.subtract(from);
        double len = delta.length();
        if (len < 1.5) return;
        Vec3 axis = delta.scale(1.0 / len);
        for (int i = 0; i < count; i++) {
            double phase = ((time * 0.16 + (double) i / count) % 1.0);
            Vec3 pos = from.add(axis.scale(phase * Math.min(len, 42.0)));
            float ringR = radius * (1.25f + (float) phase * 0.65f);
            float alpha = (float) Math.sin(phase * Math.PI) * 0.62f * fade;
            drawRing(mat, vc, pos, axis, ringR, Math.max(0.06f, radius * 0.24f), 1.0f, 0.26f, 0.36f, alpha);
        }
    }

    private static void drawWideSweepFan(Matrix4f mat, VertexConsumer vc, Vec3 from, Vec3 dirVec, float prog, float fade) {
        double len = dirVec.length();
        if (len < 0.5) return;
        Vec3 forward = dirVec.scale(1.0 / len);
        Vec3 up = Math.abs(forward.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 right = forward.cross(up).normalize();
        double reach = len * (0.35 + 0.65 * prog);

        int ribs = 9;
        for (int i = 0; i < ribs; i++) {
            double frac = (double) i / (ribs - 1) * 2.0 - 1.0; // -1 .. +1
            double angle = Math.toRadians(frac * 32.0);
            Vec3 ray = forward.scale(Math.cos(angle)).add(right.scale(Math.sin(angle))).normalize();
            Vec3 end = from.add(ray.scale(reach));
            drawCylinder(mat, vc, from, end, 0.24f * (1.0f - prog * 0.3f), 1.0f, 0.15f, 0.24f, 0.55f * fade);
            drawCylinder(mat, vc, from, end, 0.10f * (1.0f - prog * 0.3f), 1.0f, 0.82f, 0.86f, 0.85f * fade);
        }
        // Sweeping front arc connecting the rib tips
        Vec3 prev = null;
        for (int i = 0; i < ribs; i++) {
            double frac = (double) i / (ribs - 1) * 2.0 - 1.0;
            double angle = Math.toRadians(frac * 32.0);
            Vec3 ray = forward.scale(Math.cos(angle)).add(right.scale(Math.sin(angle))).normalize();
            Vec3 tip = from.add(ray.scale(reach));
            if (prev != null) {
                drawCylinder(mat, vc, prev, tip, 0.42f, 1.0f, 0.18f, 0.28f, 0.68f * fade);
                drawCylinder(mat, vc, prev, tip, 0.18f, 1.0f, 0.85f, 0.90f, 0.92f * fade);
            }
            prev = tip;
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

        for (int i = 0; i < SIDES; i++) {
            double a0 = (Math.PI * 2.0 * i) / SIDES;
            double a1 = (Math.PI * 2.0 * (i + 1)) / SIDES;
            Vec3 o0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 o1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));

            Vec3 p00 = a.add(o0), p01 = a.add(o1);
            Vec3 p11 = b.add(o1), p10 = b.add(o0);

            vc.vertex(mat, (float) p00.x, (float) p00.y, (float) p00.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) p01.x, (float) p01.y, (float) p01.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) p11.x, (float) p11.y, (float) p11.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) p10.x, (float) p10.y, (float) p10.z).color(r, g, bl, alpha).endVertex();
        }
    }

    private static void drawRing(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 normal,
                                 float radius, float thickness, float r, float g, float bl, float alpha) {
        if (radius <= 0.02f || alpha <= 1e-3f) return;
        Vec3 axis = normal.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : normal.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize();
        Vec3 v = axis.cross(u).normalize();
        float inner = Math.max(0.01f, radius - thickness);
        int segs = 14;

        for (int i = 0; i < segs; i++) {
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));

            Vec3 in0 = center.add(d0.scale(inner)), out0 = center.add(d0.scale(radius));
            Vec3 out1 = center.add(d1.scale(radius)), in1 = center.add(d1.scale(inner));

            vc.vertex(mat, (float) in0.x, (float) in0.y, (float) in0.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) out0.x, (float) out0.y, (float) out0.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) out1.x, (float) out1.y, (float) out1.z).color(r, g, bl, alpha).endVertex();
            vc.vertex(mat, (float) in1.x, (float) in1.y, (float) in1.z).color(r, g, bl, alpha).endVertex();
        }
    }
}
