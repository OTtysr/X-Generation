package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.feral.FangBodyFit;
import java.util.ArrayDeque;
import java.util.Map;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Engine 0.28 samples native unscaled model anchors after setupAnim. Apply Fang's
 * wider silhouette only after that sample, across body AND equipment layers. */
@Mixin(LivingEntityRenderer.class)
abstract class FangLateBodyFitMixin {
    @Unique private final ArrayDeque<Map.Entry<LivingEntity,FangBodyFit.Fit>> xgeneration$fangFits=new ArrayDeque<>();

    @Inject(method="render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at=@At(value="INVOKE",target="Lnet/minecraft/client/renderer/entity/LivingEntityRenderer;getRenderType(Lnet/minecraft/world/entity/LivingEntity;ZZZ)Lnet/minecraft/client/renderer/RenderType;"))
    private void xgeneration$fitAfterEngine(LivingEntity entity,float yaw,float partial,PoseStack stack,
                                            MultiBufferSource buffer,int light,CallbackInfo ci){
        if(!(entity instanceof Player player))return;
        var renderer=(LivingEntityRenderer<?,?>)(Object)this;
        if(!(renderer.getModel() instanceof PlayerModel<?> model))return;
        var fit=FangBodyFit.apply(model,player);
        if(fit!=null)xgeneration$fangFits.push(Map.entry(entity,fit));
    }

    @Inject(method="render(Lnet/minecraft/world/entity/LivingEntity;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/PoseStack;popPose()V"))
    private void xgeneration$restoreBeforeEngineEnd(LivingEntity entity,float yaw,float partial,PoseStack stack,
                                                    MultiBufferSource buffer,int light,CallbackInfo ci){
        var pass=xgeneration$fangFits.peek();
        if(pass!=null && pass.getKey()==entity)xgeneration$fangFits.pop().getValue().restore();
    }
}