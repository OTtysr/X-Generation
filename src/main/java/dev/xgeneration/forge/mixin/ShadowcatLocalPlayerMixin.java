package dev.xgeneration.forge.mixin;

import dev.xgeneration.shadowcat.Shadowcat;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
abstract class ShadowcatLocalPlayerMixin {
    @Inject(method={"moveTowardsClosestSpace(DD)V","m_108704_(DD)V"},at=@At("HEAD"),cancellable=true,remap=false)
    private void xgeneration$phaseNoPush(double x,double z,CallbackInfo ci) {
        if (Shadowcat.active((LocalPlayer)(Object)this)) ci.cancel();
    }
}
