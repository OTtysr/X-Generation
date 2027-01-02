package dev.xgeneration.forge.mixin;

import dev.xgeneration.flight.client.AngelBodyPose;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// Base pose before the default-priority IceSpray tail, but after vanilla gait & layer copying.
@Mixin(value=PlayerModel.class,priority=1100)
abstract class AngelPlayerLimbsPoseMixin {
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void xgeneration$angelAirborneLimbs(LivingEntity entity,float walk,float stride,float age,float yaw,float pitch,CallbackInfo ci){
        if(entity instanceof AbstractClientPlayer p)
            AngelBodyPose.applyLimbs((PlayerModel<?>)(Object)this,p,Minecraft.getInstance().getFrameTime());
    }
}

