package dev.xgeneration.mixin;

import dev.xgeneration.feral.FeralPickup;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(ItemEntity.class)
abstract class FeralItemPickupMixin {
    @Redirect(method = "playerTouch(Lnet/minecraft/world/entity/player/Player;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;add(Lnet/minecraft/world/item/ItemStack;)Z"))
    private boolean xgeneration$addPickup(Inventory inventory, ItemStack stack) {
        return FeralPickup.add(inventory, stack);
    }
}
