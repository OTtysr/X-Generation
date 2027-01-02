package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.deadpool.client.DeadpoolDamageRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在实体姿态 MatrixStack 出栈前、全部盔甲层之后叠加死侍伤口与断端，
 * 确保第三人称叠加层与玩家位置/朝向精确对齐且不被战衣盖住。
 */
@Mixin(LivingEntityRenderer.class)
abstract class DeadpoolLimbOverlayMixin {
    @Inject(method = "render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;popPose:()V", shift = At.Shift.BEFORE))
    private void xgeneration$deadpoolOverlay(LivingEntity entity, float yaw, float partial,
                                             PoseStack pose, MultiBufferSource buffers, int light,
                                             CallbackInfo ci) {
        if (!(entity instanceof AbstractClientPlayer player)) return;
        var model = ((LivingEntityRenderer<?, ?>) (Object) this).getModel();
        if (model instanceof PlayerModel<?> playerModel) {
            @SuppressWarnings("unchecked")
            PlayerModel<AbstractClientPlayer> cast = (PlayerModel<AbstractClientPlayer>) playerModel;
            DeadpoolDamageRenderer.renderPlayerOverlay(player, cast, pose, buffers, light, partial);
        }
    }
}
