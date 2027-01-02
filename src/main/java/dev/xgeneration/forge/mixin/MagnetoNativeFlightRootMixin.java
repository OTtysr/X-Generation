package dev.xgeneration.forge.mixin;

import dev.xgeneration.magneto.client.MagnetoLevitationPose;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.threetag.palladium.client.model.animation.FlightAnimation;
import net.threetag.palladium.client.model.animation.PalladiumAnimation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read the finished native root, without recomputing its animation or modifying its transforms. */
@Mixin(value=FlightAnimation.class,remap=false)
public abstract class MagnetoNativeFlightRootMixin {
    @Inject(method="animate",at=@At("RETURN"),remap=false)
    private void xgeneration$readNativeRoot(PalladiumAnimation.Builder b,AbstractClientPlayer actor,HumanoidModel<?> model,
                                           PalladiumAnimation.FirstPersonContext first,float partial,CallbackInfo ci){
        if(!first.firstPerson())MagnetoLevitationPose.captureNativeRoot(actor,b,partial);
    }
}
