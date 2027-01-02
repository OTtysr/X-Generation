package dev.xgeneration.forge.mixin;

import net.threetag.palladium.network.AbilityKeyPressedMessage;
import net.threetag.palladiumcore.network.MessageContext;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AbilityKeyPressedMessage.class, remap = false)
abstract class AbilityKeyGuardMixin {
    @Shadow @Final private boolean pressed;

    @Inject(method = "handle", at = @At("HEAD"), cancellable = true, remap = false)
    private void xgeneration$blockLockedAbility(MessageContext context, CallbackInfo ci) {
        var player = context.getPlayer();
        if (player == null || !pressed) return;
        if (dev.xgeneration.storm.StormParalysis.active(player)
                || dev.xgeneration.storm.StormChargeLock.active(player)) {
            // Leave key-up events alone so already-held actions can release.
            ci.cancel();
        }
    }
}