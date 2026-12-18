package dev.xgeneration.mixin;

import dev.xgeneration.magik.Magik;
import net.threetag.palladium.network.AbilityKeyPressedMessage;
import net.threetag.palladium.power.ability.AbilityReference;
import net.threetag.palladiumcore.network.MessageContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value=AbilityKeyPressedMessage.class,remap=false)
abstract class MagikGripAbilityMixin {
    @Shadow @Final private AbilityReference reference;
    @Shadow @Final private boolean pressed;

    @Inject(method="handle",at=@At("HEAD"),cancellable=true,remap=false)
    private void xgeneration$blockGrippedAbility(MessageContext context,CallbackInfo ci){
        var p=context.getPlayer();
        if(p==null)return;
        if(dev.xgeneration.storm.StormParalysis.active(p) || dev.xgeneration.storm.StormChargeLock.active(p)) {
            if(pressed)ci.cancel();
            return;
        }
        if(!pressed||!Magik.gripped(p))return;
        // Leave key-up events alone so already-held actions can release. Teleport skills can break the grip.
        String ability=reference.abilityId().toLowerCase(java.util.Locale.ROOT);
        if(!(ability.contains("teleport")||ability.equals("blink")||ability.endsWith("_blink")))ci.cancel();
    }
}
