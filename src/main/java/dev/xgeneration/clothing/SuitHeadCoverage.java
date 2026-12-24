package dev.xgeneration.clothing;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** True only for actually worn headgear designed to cover the cosmetic skin hat. */
public final class SuitHeadCoverage {
    public static final TagKey<Item> SKIN_COVERING_HELMETS =
            TagKey.create(Registries.ITEM, XGeneration.id("skin_covering_helmets"));

    private SuitHeadCoverage() {}

    public static boolean hidesHat(LivingEntity wearer) {
        return !wearer.isSpectator() && hidesHat(wearer.getItemBySlot(EquipmentSlot.HEAD));
    }

    public static boolean hidesHat(ItemStack helmet) {
        return !helmet.isEmpty() && helmet.getItem() instanceof ArmorItem armor
                && armor.getType() == ArmorItem.Type.HELMET
                && helmet.is(SKIN_COVERING_HELMETS);
    }
}
