package dev.xgeneration.feral;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class FeralPickup {
    private static final ThreadLocal<Integer> TOUCH_DEPTH = ThreadLocal.withInitial(() -> 0);
    private static final ThreadLocal<Boolean> REENTRANT = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private FeralPickup() {}

    public static void beginTouch() {
        TOUCH_DEPTH.set(TOUCH_DEPTH.get() + 1);
    }

    public static void endTouch() {
        int next = TOUCH_DEPTH.get() - 1;
        if (next <= 0) TOUCH_DEPTH.remove();
        else TOUCH_DEPTH.set(next);
    }

    private static boolean clawsExtended(Inventory inventory) {
        return FeralAbility.clawsOut(inventory.player) || FangCombat.extended(inventory.player);
    }

    public static boolean shouldIntercept(Inventory inventory) {
        return TOUCH_DEPTH.get() > 0 && !REENTRANT.get() && clawsExtended(inventory);
    }

    // Called only at vanilla ground-pickup insertion, skipping the active Wolverine or Fang claw hotbar slot.
    public static boolean add(Inventory inventory, ItemStack stack) {
        if (!clawsExtended(inventory)) return inventory.add(stack);
        REENTRANT.set(Boolean.TRUE);
        try {
            int reserved = inventory.selected;
            int before = stack.getCount();

            if (!stack.isDamaged()) {
                int slot;
                while (!stack.isEmpty() && (slot = inventory.getSlotWithRemainingSpace(stack)) >= 0) {
                    if (slot == reserved || !inventory.add(slot, stack)) break;
                }
            }
            for (int slot = 0; slot < inventory.items.size() && !stack.isEmpty(); slot++) {
                if (slot != reserved && inventory.items.get(slot).isEmpty()) inventory.add(slot, stack);
            }
            return stack.getCount() < before;
        } finally {
            REENTRANT.remove();
        }
    }
}
