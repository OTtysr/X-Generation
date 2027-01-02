package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.colossus.ColossusAutoArmor;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ModelPart.class)
abstract class ColossusAutoArmorPartMixin {
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V",at=@At("HEAD"))
    private void xgeneration$enterArmorPart(PoseStack pose,VertexConsumer output,int light,int overlay,float r,float g,float b,float a,CallbackInfo ci){
        ColossusAutoArmor.enter((ModelPart)(Object)this,pose,output);
    }
    @Inject(method="render(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;IIFFFF)V",at=@At("RETURN"))
    private void xgeneration$leaveArmorPart(PoseStack pose,VertexConsumer output,int light,int overlay,float r,float g,float b,float a,CallbackInfo ci){
        ColossusAutoArmor.exit((ModelPart)(Object)this,output);
    }
}
