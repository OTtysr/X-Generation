package dev.xgeneration.forge.mixin;

import dev.xgeneration.clothing.SuitHeadCoverage;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerRenderer.class)
abstract class CyclopsHoodMixin {
    @Inject(method="setModelProperties",at=@At("TAIL"))
    private void xgeneration$fitCyclopsHood(AbstractClientPlayer player,CallbackInfo ci){
        var model=((PlayerRenderer)(Object)this).getModel();
        dev.xgeneration.magneto.client.MagnetoSuitClient.coverSkinLayers(player,model);
        dev.xgeneration.feral.FangSuitClient.coverSkinLayers(player,model);
        dev.xgeneration.deadpool.client.DeadpoolSuitClient.coverSkinLayers(player,model);
        // After vanilla has reset every model-part selection for this exact wearer,
        // suppress only the cosmetic outer head. Never force it on when unequipped:
        // the vanilla setting (or spectator rendering) must be preserved. The same
        // renderer is reused for all players, hands and inventory previews.
        if(SuitHeadCoverage.hidesHat(player))model.hat.visible=false;
    }
}