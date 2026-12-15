package dev.xgeneration.mixin;

import dev.xgeneration.colossus.ColossusSkin;
import dev.xgeneration.colossus.Colossus;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayer.class)
abstract class ColossusSkinMixin {
    @Inject(method="getSkinTextureLocation",at=@At("RETURN"),cancellable=true)
    private void xgeneration$steelSkin(CallbackInfoReturnable<ResourceLocation> ci){
        var player=(AbstractClientPlayer)(Object)this;
        if(Colossus.form(player,1)>=.20f)
            ci.setReturnValue(ColossusSkin.steel(ci.getReturnValue()));
        else if(dev.xgeneration.beast.Beast.appearance(player))
            ci.setReturnValue(dev.xgeneration.XGeneration.id("textures/entity/beast/"+("slim".equals(player.getModelName())?"slim.png":"classic.png")));
        else if(dev.xgeneration.nightcrawler.Nightcrawler.powered(player))
            ci.setReturnValue(ColossusSkin.nightcrawler(ci.getReturnValue(),"slim".equals(player.getModelName())));
    }
}
