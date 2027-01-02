package dev.xgeneration.forge.mixin;

import dev.xgeneration.flight.client.FlightClientState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Delegates local player movement to the reusable aero flight engine only when
 * an active {@link dev.xgeneration.flight.FlightProfile} is registered for the player.
 */
@Mixin(Player.class)
abstract class AeroFlightTravelMixin {
    @Inject(method = "travel(Lnet/minecraft/world/phys/Vec3;)V", at = @At("HEAD"), cancellable = true)
    private void xgeneration$aeroFlightTravel(Vec3 input, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer p && FlightClientState.travel(p)) {
            ci.cancel();
        }
    }
}
