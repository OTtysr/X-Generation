package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.FeralCombatClient;
import dev.xgeneration.feral.FeralTraversalClient;
import dev.xgeneration.feral.WolverineHandRenderScope;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HumanoidModel.class)
abstract class FeralAttackPoseMixin {
    @Unique private FeralCombatClient.UpperBodyOffsets xgeneration$upperOffsets;

    @Inject(method="setupAttackAnimation",at=@At("HEAD"),cancellable=true)
    private void xgeneration$alternateClaws(LivingEntity entity,float age,CallbackInfo ci){
        if(WolverineHandRenderScope.active())return;
        if(FeralCombatClient.poseAlternateClaw((HumanoidModel<?>)(Object)this,entity,
            Minecraft.getInstance().getFrameTime()))ci.cancel();
    }

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("HEAD"))
    private void xgeneration$resetRunningClawLean(LivingEntity entity,float limbSwing,float limbAmount,float age,
                                                  float yaw,float pitch,CallbackInfo ci){
        if(xgeneration$upperOffsets!=null){
            xgeneration$upperOffsets.restore();
            xgeneration$upperOffsets=null;
        }
    }

    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void xgeneration$runningClawLean(LivingEntity entity,float limbSwing,float limbAmount,float age,
                                             float yaw,float pitch,CallbackInfo ci){
        var model=(HumanoidModel<?>)(Object)this;
        if(WolverineHandRenderScope.active())return;
        FeralCombatClient.poseFang(model,entity,Minecraft.getInstance().getFrameTime());
        xgeneration$upperOffsets=FeralTraversalClient.poseClimbBody(model,entity);
        if(xgeneration$upperOffsets==null)xgeneration$upperOffsets=FeralCombatClient.poseRunningClawLean(model,entity,
            Minecraft.getInstance().getFrameTime());
    }
}