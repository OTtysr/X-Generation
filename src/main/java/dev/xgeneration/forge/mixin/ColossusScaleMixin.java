package dev.xgeneration.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.colossus.Colossus;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class ColossusScaleMixin {
    @Inject(method="scale(Lnet/minecraft/client/player/AbstractClientPlayer;Lcom/mojang/blaze3d/vertex/PoseStack;F)V",at=@At("TAIL"))
    private void xgeneration$steelScale(AbstractClientPlayer p,PoseStack stack,float partial,CallbackInfo ci){
        float amount=Colossus.form(p,partial);
        if(amount>0)stack.scale(Colossus.scaleAt(Colossus.WIDTH,amount),Colossus.scaleAt(Colossus.HEIGHT,amount),Colossus.scaleAt(Colossus.WIDTH,amount));
        else if(dev.xgeneration.beast.Beast.appearance(p)){
            float width=dev.xgeneration.beast.Beast.WIDTH,height=dev.xgeneration.beast.Beast.HEIGHT;
            stack.scale(width,height,width);
        }else if(dev.xgeneration.feral.FangPhysique.appearance(p)&&dev.xgeneration.feral.FangPhysique.sized(p)){
            stack.scale(dev.xgeneration.feral.FangPhysique.WIDTH,dev.xgeneration.feral.FangPhysique.HEIGHT,
                    dev.xgeneration.feral.FangPhysique.WIDTH);
        }
    }
}
