package dev.xgeneration.forge.mixin;

import dev.xgeneration.motion.PlayerMotion;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=PlayerModel.class,priority=1200)
abstract class PlayerMotionMixin {
    @Unique private Runnable xgeneration$restoreMotion;

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("HEAD"))
    private void xgeneration$resetMotion(LivingEntity entity,float walk,float stride,float age,
                                         float yaw,float pitch,CallbackInfo ci) {
        if(xgeneration$restoreMotion!=null) {
            xgeneration$restoreMotion.run();
            xgeneration$restoreMotion=null;
        }
    }

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void xgeneration$addMotion(LivingEntity entity,float walk,float stride,float age,
                                       float yaw,float pitch,CallbackInfo ci) {
        // Vanilla PlayerRenderer.renderHand supplies zero age.
        if(age>0 && entity instanceof AbstractClientPlayer player)
            xgeneration$restoreMotion=PlayerMotion.apply((PlayerModel<?>)(Object)this,player,age);
    }
}
