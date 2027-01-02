package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.WolverineHandRenderScope;
import dev.xgeneration.iceman.client.IceSprayPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
abstract class IceSprayPoseMixin {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void xgeneration$poseIcemanSpray(LivingEntity entity, float limbSwing, float limbAmount,
            float age, float yaw, float pitch, CallbackInfo ci) {
        // PlayerRenderer#renderHand also calls setupAnim. It has its own first-person transform.
        if (!WolverineHandRenderScope.active() && entity instanceof Player player) {
            IceSprayPose.apply((PlayerModel<?>) (Object) this, player, Minecraft.getInstance().getFrameTime());
        }
    }
}
