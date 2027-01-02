package dev.xgeneration.forge.mixin;
import dev.xgeneration.sunspot.SolarAerobatics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class SunspotVectorFlightMixin {
    @Inject(method="travel(Lnet/minecraft/world/phys/Vec3;)V",at=@At("HEAD"),cancellable=true)
    private void xgeneration$flightTravel(Vec3 input,CallbackInfo ci){
        if((Object)this instanceof LocalPlayer p && SolarAerobatics.travel(p))ci.cancel();
    }
}
