package dev.xgeneration.angel.client;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.angel.AngelCombat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * Sleek, Oculus/Iris-safe 3D aerodynamic wind-ribbon arcs rendered only while White-Wing Angel
 * is charging aerial dash (DASH_CHARGE). Keeps the first-person center completely unobstructed.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class AngelCombatVfx {
    private static final MultiBufferSource.BufferSource WIND = MultiBufferSource.immediate(new BufferBuilder(4096));
    private static final ResourceLocation TEX_RIBBON = XGeneration.id("textures/vfx/angel_wind_ribbon.png");

    private AngelCombatVfx() {}

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;

        float pt = e.getPartialTick();
        boolean anyCharging = false;
        for (AbstractClientPlayer pl : level.players()) {
            if (!pl.isInvisible() && AngelCombatClient.pose(pl, pt).cue() == AngelCombat.Cue.DASH_CHARGE) {
                anyCharging = true;
                break;
            }
        }
        if (!anyCharging) return;

        Vec3 cam = e.getCamera().getPosition();
        float time = level.getGameTime() + pt;
        PoseStack pose = e.getPoseStack();
        MultiBufferSource.BufferSource buffers = WIND;

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        Matrix3f norm = pose.last().normal();

        RenderType rt = RenderType.entityTranslucentEmissive(TEX_RIBBON, false);
        VertexConsumer vc = buffers.getBuffer(rt);
        for (AbstractClientPlayer pl : level.players()) {
            if (pl.isInvisible()) continue;
            if (AngelCombatClient.pose(pl, pt).cue() != AngelCombat.Cue.DASH_CHARGE) continue;

            float q = AngelCombatClient.charge(pl, pt);
            boolean first = pl == mc.player && mc.options.getCameraType().isFirstPerson();
            Vec3 look = pl.getViewVector(pt);
            if (look.lengthSqr() < 1e-5) look = new Vec3(0, 0, 1);
            look = look.normalize();
            Vec3 ref = Math.abs(look.y) > 0.94 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            Vec3 right = look.cross(ref).normalize();
            Vec3 up = right.cross(look).normalize();

            // Center sits around the player's torso in 3rd person, or frames the outer view in 1st person
            Vec3 center = first
                    ? pl.getEyePosition(pt).add(look.scale(1.55))
                    : pl.getPosition(pt).add(0, pl.getBbHeight() * 0.56, 0).add(look.scale(0.15));

            // 3 sleek, razor-thin 3D helical wind ribbons spiraling around the flight axis
            float baseRadius = first ? Mth.lerp(q, 1.38f, 0.92f) : Mth.lerp(q, 1.72f, 1.08f);
            float ribbonWidth = first ? 0.055f : 0.11f;
            float baseSpin = time * (0.26f + 0.20f * q);
            float arcSpan = Mth.lerp(q, 1.15f, 1.65f);
            float alpha = Mth.lerp(q, 0.42f, 0.86f);
            float rCol = Mth.lerp(q, 0.86f, 0.97f);
            float gCol = Mth.lerp(q, 0.95f, 0.99f);

            for (int k = 0; k < 3; k++) {
                float phase = baseSpin + k * (Mth.TWO_PI / 3f);
                float axialStart = first ? -0.35f : -0.65f;
                float axialEnd = first ? 0.20f : 0.55f;
                float radScale = 1.0f + 0.06f * Mth.sin(time * 0.35f + k * 2.1f);
                drawHelicalRibbon(vc, mat, norm, center, look, right, up,
                        baseRadius * radScale, baseRadius * radScale * 0.84f,
                        axialStart, axialEnd, phase, phase + arcSpan,
                        ribbonWidth, rCol, gCol, 1.0f, alpha);
            }

            // Crisp thin outer accent ring when charge > 75% to signal full charge cleanly
            if (q > 0.75f) {
                float pulse = (q - 0.75f) / 0.25f;
                float ringR = baseRadius * (1.02f - 0.08f * pulse);
                drawHelicalRibbon(vc, mat, norm, center.add(look.scale(first ? 0.05 : 0.35)),
                        look, right, up, ringR, ringR, 0f, 0f,
                        -baseSpin * 0.7f, -baseSpin * 0.7f + Mth.TWO_PI * 0.88f,
                        first ? 0.032f : 0.065f, 0.95f, 0.99f, 1.0f, 0.65f * pulse);
            }
        }
        buffers.endBatch(rt);
        pose.popPose();
    }

    /** Thin, tapered 3D aerodynamic wind-ribbon spiraling from (rStart, zStart, aStart) to (rEnd, zEnd, aEnd). */
    private static void drawHelicalRibbon(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                                          Vec3 center, Vec3 axis, Vec3 right, Vec3 up,
                                          float rStart, float rEnd, float zStart, float zEnd,
                                          float aStart, float aEnd, float width,
                                          float r, float g, float bl, float alpha) {
        int segs = 18;
        for (int i = 0; i < segs; i++) {
            float u0 = i / (float) segs;
            float u1 = (i + 1) / (float) segs;
            float a0 = Mth.lerp(u0, aStart, aEnd);
            float a1 = Mth.lerp(u1, aStart, aEnd);
            float rad0 = Mth.lerp(u0, rStart, rEnd);
            float rad1 = Mth.lerp(u1, rStart, rEnd);
            float z0 = Mth.lerp(u0, zStart, zEnd);
            float z1 = Mth.lerp(u1, zStart, zEnd);

            Vec3 radial0 = right.scale(Mth.cos(a0)).add(up.scale(Mth.sin(a0)));
            Vec3 radial1 = right.scale(Mth.cos(a1)).add(up.scale(Mth.sin(a1)));
            Vec3 c0 = center.add(axis.scale(z0)).add(radial0.scale(rad0));
            Vec3 c1 = center.add(axis.scale(z1)).add(radial1.scale(rad1));

            float w0 = width * (0.20f + 0.80f * Mth.sin(Mth.PI * u0));
            float w1 = width * (0.20f + 0.80f * Mth.sin(Mth.PI * u1));
            // Ribbon lies tangentially along the airflow cone (radial + slight axial bevel)
            Vec3 half0 = radial0.scale(w0 * 0.70f).add(axis.scale(w0 * 0.70f));
            Vec3 half1 = radial1.scale(w1 * 0.70f).add(axis.scale(w1 * 0.70f));

            quadTex(vc, mat, norm,
                    c0.add(half0), c1.add(half1),
                    c1.subtract(half1), c0.subtract(half0),
                    1f - u0, 0f, 1f - u1, 1f, r, g, bl, alpha);
        }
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
