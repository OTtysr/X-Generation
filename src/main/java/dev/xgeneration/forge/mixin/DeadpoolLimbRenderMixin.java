package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 死侍肢体破坏的渲染挂钩：第三人称按残肢比例缩短四肢并叠加逐像素伤口与断面，
 * 第一人称对主手做同样处理，结束后还原共享骨骼缩放。仅对死侍生效。
 */
@Mixin(PlayerRenderer.class)
abstract class DeadpoolLimbRenderMixin {
    @Inject(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("HEAD"))
    private void xgeneration$deadpoolBeginPlayer(AbstractClientPlayer player, float yaw, float partial,
                                                 PoseStack pose, MultiBufferSource buffers, int light,
                                                 CallbackInfo ci) {
        DeadpoolDamageRenderer.beginPlayer(player, ((PlayerRenderer) (Object) this).getModel());
    }

    @Inject(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At("TAIL"))
    private void xgeneration$deadpoolEndPlayer(AbstractClientPlayer player, float yaw, float partial,
                                               PoseStack pose, MultiBufferSource buffers, int light,
                                               CallbackInfo ci) {
        DeadpoolDamageRenderer.endPlayer(((PlayerRenderer) (Object) this).getModel());
    }

    @Inject(method = "renderHand", at = @At("HEAD"))
    private void xgeneration$deadpoolBeginHand(PoseStack pose, MultiBufferSource buffers, int light,
                                               AbstractClientPlayer player, ModelPart hand, ModelPart sleeve,
                                               CallbackInfo ci) {
        boolean right = hand == ((PlayerRenderer) (Object) this).getModel().rightArm;
        DeadpoolDamageRenderer.beginHand(player, hand, sleeve, right);
    }

    @Inject(method = "renderHand", at = @At("TAIL"))
    private void xgeneration$deadpoolEndHand(PoseStack pose, MultiBufferSource buffers, int light,
                                             AbstractClientPlayer player, ModelPart hand, ModelPart sleeve,
                                             CallbackInfo ci) {
        boolean right = hand == ((PlayerRenderer) (Object) this).getModel().rightArm;
        DeadpoolDamageRenderer.endHand(player, pose, buffers, light, hand, sleeve, right);
    }
}
