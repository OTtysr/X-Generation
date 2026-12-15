package dev.xgeneration.mixin;

import dev.xgeneration.beast.Beast;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(LivingEntity.class)
abstract class BeastClimbMixin {
    @Inject(method="onClimbable", at=@At("RETURN"), cancellable=true)
    private void xgeneration$beastClawGrip(CallbackInfoReturnable<Boolean> ci) {
        if (!ci.getReturnValue() && (Object)this instanceof Player p && Beast.canClimb(p)) {
            ci.setReturnValue(true);
        }
    }
}

