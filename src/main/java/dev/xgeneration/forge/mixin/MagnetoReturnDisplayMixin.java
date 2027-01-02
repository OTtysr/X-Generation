package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.magneto.client.MagnetoHeldClient;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderDispatcher.class)
abstract class MagnetoReturnDisplayMixin {
    // Inside vanilla's pushPose/popPose. Only the original entity's one render call is shifted.
    @Inject(method="render(Lnet/minecraft/world/entity/Entity;DDDFFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
        at=@At(value="INVOKE",target="Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V",ordinal=0,shift=At.Shift.AFTER))
    private void xgeneration$magneticReturn(Entity entity,double x,double y,double z,float yaw,float partial,
                PoseStack pose,MultiBufferSource buffers,int light,CallbackInfo callback){
        if(entity instanceof Projectile item)MagnetoHeldClient.apply(item,partial,pose);
    }
}
