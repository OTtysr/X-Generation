package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.FeralPickup;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Conflict-free @Inject scope tracker for ground item pickups (compatible with Chrono API and any other @Redirect mods).
 */
@Mixin(ItemEntity.class)
abstract class FeralItemPickupMixin {
    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At("HEAD"))
    private void xgeneration$beginTouch(Player player, CallbackInfo ci) {
        FeralPickup.beginTouch();
    }

    @Inject(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V", at = @At("RETURN"))
    private void xgeneration$endTouch(Player player, CallbackInfo ci) {
        FeralPickup.endTouch();
    }
}
