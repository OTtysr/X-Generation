package dev.xgeneration.mixin;

import dev.xgeneration.magneto.MagneticIntercept;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Vanilla turns a shaft toward its velocity every tick (even when it's zero); a held
 * shaft is positioned by the actual magnetic rack, not a flying or returning projectile. */
@Mixin({AbstractArrow.class,ThrownTrident.class})
abstract class MagnetoHeldArrowTickMixin {
    @Inject(method="tick",at=@At("HEAD"),cancellable=true)
    private void xgeneration$pauseParkedArrow(CallbackInfo ci) {
        var arrow=(AbstractArrow)(Object)this;
        if (MagneticIntercept.pausesNativeArrow(arrow)) ci.cancel();
    }
    @Inject(method="tick",at=@At("RETURN"))
    private void xgeneration$repairMidTickCapture(CallbackInfo ci) {
        var arrow=(AbstractArrow)(Object)this;
        if (MagneticIntercept.pausesNativeArrow(arrow)) MagneticIntercept.afterMidTickCapture(arrow);
    }
}
