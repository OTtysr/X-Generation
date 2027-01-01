package dev.xgeneration.mixin;

import dev.xgeneration.feral.WolverineHandRenderScope;
import dev.xgeneration.weapon.client.WeaponThirdPerson;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 在 PlayerModel.setupAnim 末尾叠加五把武器的第三人称持握/瞄准/后坐/换弹/投掷姿势（不扩展原版 ArmPose 枚举）。 */
@Mixin(PlayerModel.class)
abstract class WeaponThirdPersonMixin {
    @org.spongepowered.asm.mixin.Unique private Runnable xgeneration$restoreShield;

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("HEAD"))
    private void xgeneration$clearShield(LivingEntity entity, float walk, float stride, float age, float yaw, float pitch, CallbackInfo ci) {
        if (xgeneration$restoreShield != null) {
            xgeneration$restoreShield.run();
            xgeneration$restoreShield = null;
        }
    }

    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void xgeneration$poseWeapons(LivingEntity entity, float limbSwing, float limbAmount,
                                         float age, float yaw, float pitch, CallbackInfo ci) {
        if (!WolverineHandRenderScope.active() && entity instanceof Player player) {
            WeaponThirdPerson.apply((PlayerModel<?>) (Object) this, player);
            xgeneration$restoreShield = dev.xgeneration.captain.CaptainClient.pose((PlayerModel<?>) (Object) this, player, age, limbSwing, limbAmount);
        }
    }
}
