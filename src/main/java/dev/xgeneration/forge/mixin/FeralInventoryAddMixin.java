package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.FeralPickup;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Inventory.class)
abstract class FeralInventoryAddMixin {
    @Inject(method = "add(Lnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private void xgeneration$addExcludingClawSlot(ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        Inventory self = (Inventory) (Object) this;
        if (FeralPickup.shouldIntercept(self)) {
            cir.setReturnValue(FeralPickup.add(self, stack));
        }
    }
}
