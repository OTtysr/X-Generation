package dev.xgeneration.flight.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.xgeneration.flight.client.WingRigAdapter.WingPose;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import java.util.Objects;

/** Opt-in three-segment feather attachment. Never attached simply because a hero can fly. */
final class FeatheredFlightWings implements FlightVisuals.Attachment {
    private static final float EDGE_UV = 0.5f / 16f;
    private final ResourceLocation texture;
    FeatheredFlightWings(ResourceLocation texture) { this.texture=Objects.requireNonNull(texture); }

    @Override public void render(FlightVisuals.Frame ctx, PoseStack pose, MultiBufferSource buffers,
                                 int packedLight, PlayerModel<AbstractClientPlayer> model) {
        WingPose left=WingPose.fromSnapshot(ctx.snapshot(),true);
        WingPose right=WingPose.fromSnapshot(ctx.snapshot(),false);
        VertexConsumer vc=buffers.getBuffer(RenderType.entityCutoutNoCull(texture));
        pose.pushPose();
        model.body.translateAndRotate(pose);
        pose.translate(0.0,0.14,0.16);
        renderWing(pose,vc,packedLight,true,left);
        renderWing(pose,vc,packedLight,false,right);
        pose.popPose();
    }

    private static void renderWing(
            PoseStack pose, VertexConsumer vc, int light,
            boolean left, WingPose wp
    ) {
        float dir = left ? -1f : 1f;
        pose.pushPose();
        // Shoulder anchor
        pose.translate(dir * 0.16, 0.0, 0.0);
        pose.mulPose(Axis.YP.rotation(wp.shoulderYaw()));
        pose.mulPose(Axis.XP.rotation(wp.shoulderPitch()));
        pose.mulPose(Axis.ZP.rotation(wp.shoulderRoll()));

        // Segment 1: shoulder / upper arm feather block
        drawBox(pose, vc, light, dir * 0.30f, 0.0f, 0.0f, 0.32f, 0.10f, 0.05f, false);
        drawFeatherRow(pose, vc, light, dir, 0.16f, 0.44f, 4, 0.36f, 0.07f);

        // Segment 2: inner wing with bend
        pose.translate(dir * 0.62, 0.0, 0.0);
        pose.mulPose(Axis.YP.rotation(wp.innerBend() * 0.35f));
        pose.mulPose(Axis.ZP.rotation(wp.innerBend() * 0.55f));
        drawBox(pose, vc, light, dir * 0.34f, 0.0f, 0.0f, 0.36f, 0.085f, 0.045f, false);
        drawFeatherRow(pose, vc, light, dir, 0.10f, 0.62f, 5, 0.52f, 0.075f);

        // Segment 3: outer wing & primaries with wave lag
        pose.translate(dir * 0.70, 0.0, 0.0);
        pose.mulPose(Axis.YP.rotation(wp.outerLagBend() * 0.40f));
        pose.mulPose(Axis.ZP.rotation(wp.outerLagBend() * 0.65f));
        // A narrow spine connects all six outer primaries to the animated wrist.
        drawBox(pose, vc, light, dir * 0.405f, 0f, 0f, 0.405f, 0.04f, 0.026f, false);
        drawFeatherRow(pose, vc, light, dir, 0.04f, 0.76f, 6, 0.66f, 0.068f);

        pose.popPose();
    }

    private static void drawFeatherRow(
            PoseStack pose, VertexConsumer vc, int light, float dir,
            float startX, float endX, int count, float length, float width
    ) {
        for (int i = 0; i < count; i++) {
            float t = count <= 1 ? 0.5f : (float) i / (count - 1);
            float x = dir * (startX + (endX - startX) * t);
            float len = length * (0.72f + 0.38f * (1f - Math.abs(t - 0.45f) * 1.6f));
            pose.pushPose();
            pose.translate(x, 0.0, -0.004f * i);
            pose.mulPose(Axis.ZP.rotationDegrees(-dir * (12f + 18f * t)));
            drawBox(pose, vc, light, 0f, len * 0.48f, 0f, width, len * 0.5f, 0.018f, true);
            pose.popPose();
        }
    }

    private static void drawBox(
            PoseStack pose, VertexConsumer vc, int light,
            float cx, float cy, float cz, float hx, float hy, float hz,
            boolean feather
    ) {
        Matrix4f m = pose.last().pose();
        Matrix3f n = pose.last().normal();
        float x0 = cx - hx, x1 = cx + hx;
        float y0 = cy - hy, y1 = cy + hy;
        float z0 = cz - hz, z1 = cz + hz;
        // Front / Back
        quad(vc, m, n, x0, y0, z1, x1, y0, z1, x1, y1, z1, x0, y1, z1, 0, 0, 1, feather, light);
        quad(vc, m, n, x1, y0, z0, x0, y0, z0, x0, y1, z0, x1, y1, z0, 0, 0, -1, feather, light);
        // Top / Bottom
        quad(vc, m, n, x0, y1, z1, x1, y1, z1, x1, y1, z0, x0, y1, z0, 0, 1, 0, false, light);
        quad(vc, m, n, x0, y0, z0, x1, y0, z0, x1, y0, z1, x0, y0, z1, 0, -1, 0, false, light);
        // Sides
        quad(vc, m, n, x1, y0, z1, x1, y0, z0, x1, y1, z0, x1, y1, z1, 1, 0, 0, false, light);
        quad(vc, m, n, x0, y0, z0, x0, y0, z1, x0, y1, z1, x0, y1, z0, -1, 0, 0, false, light);
    }

    private static void quad(
            VertexConsumer vc, Matrix4f m, Matrix3f n,
            float x0, float y0, float z0,
            float x1, float y1, float z1,
            float x2, float y2, float z2,
            float x3, float y3, float z3,
            float nx, float ny, float nz,
            boolean useWholeFeather, int light
    ) {
        float lo = useWholeFeather ? 0f : EDGE_UV;
        float hi = useWholeFeather ? 1f : EDGE_UV;
        // Entity model Y grows downward: the first two vertices form the feather root.
        vc.vertex(m, x0, y0, z0).color(255, 255, 255, 255).uv(lo, lo).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n, nx, ny, nz).endVertex();
        vc.vertex(m, x1, y1, z1).color(255, 255, 255, 255).uv(hi, lo).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n, nx, ny, nz).endVertex();
        vc.vertex(m, x2, y2, z2).color(255, 255, 255, 255).uv(hi, hi).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n, nx, ny, nz).endVertex();
        vc.vertex(m, x3, y3, z3).color(255, 255, 255, 255).uv(lo, hi).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n, nx, ny, nz).endVertex();
    }

}
