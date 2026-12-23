package dev.xgeneration.magneto;

import dev.xgeneration.colossus.Colossus;
import dev.xgeneration.feral.FeralImplants;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/** Magnetic load on the target now. It is not raw material reserves or ordinary body weight. */
final class MagnetoTargetMass {
    private static final EquipmentSlot[] WORN = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET
    };

    private MagnetoTargetMass() {}

    /** 0..11: bonded skeleton/organic steel (0..7), plus one per worn magnetic armor piece. */
    static int weight(LivingEntity target) {
        int worn = 0;
        for (EquipmentSlot slot : WORN) {
            ItemStack stack = target.getItemBySlot(slot);
            // Native and Forge equipment slots, never a carried item, inventory stack or costume tag alone.
            if (!stack.isEmpty() && LivingEntity.getEquipmentSlotForItem(stack) == slot && MagnetoMetal.isMetal(stack))
                worn++;
        }
        if (target instanceof Player player) {
            return combine(FeralImplants.activeImplantWeight(player), Colossus.steel(player) && Colossus.powered(player), worn);
        }
        return combine(0, false, worn);
    }

    static int combine(int implant, boolean steelBody, int wornArmor) {
        int skeleton = Math.max(0, Math.min(FeralImplants.MAX_IMPLANT_WEIGHT, implant));
        return (steelBody ? FeralImplants.MAX_IMPLANT_WEIGHT : skeleton) + Math.max(0, Math.min(4, wornArmor));
    }
}
