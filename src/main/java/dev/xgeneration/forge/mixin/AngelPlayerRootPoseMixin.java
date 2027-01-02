package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.flight.client.AngelBodyPose;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class AngelPlayerRootPoseMixin {
    @Inject(method="setupRotations(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;FFF)V",at=@At("TAIL"))
    private void xgeneration$angelBodyRoot(AbstractClientPlayer p,PoseStack pose,float age,float bodyYaw,float partial,CallbackInfo ci){
        AngelBodyPose.applyRoot(p,pose,bodyYaw,partial);
    }
}

