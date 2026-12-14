package dev.xgeneration.feral;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class FeralPickup {
    private FeralPickup() {}

    // Called only at the vanilla ground-pickup insertion, after delay, ownership and Forge's pre-event.
    public static boolean add(Inventory inventory, ItemStack stack) {
        if (!FeralAbility.clawsOut(inventory.player)) return inventory.add(stack);
        int reserved = inventory.selected;
        int before = stack.getCount();

        if (!stack.isDamaged()) {
            // Vanilla merges into existing stacks (including offhand) before using empty slots.
            int slot;
            while (!stack.isEmpty() && (slot = inventory.getSlotWithRemainingSpace(stack)) >= 0) {
                if (slot == reserved || !inventory.add(slot, stack)) break;
            }
        }
        for (int slot = 0; slot < inventory.items.size() && !stack.isEmpty(); slot++) {
            if (slot != reserved && inventory.items.get(slot).isEmpty()) inventory.add(slot, stack);
        }
        return stack.getCount() < before;
    }
}
