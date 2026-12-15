package dev.xgeneration.scarletwitch;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.SuperpowerUtil;

/** Scarlet Witch (Wanda Maximoff) — Flagship Omega-level Chaos Magic & Reality Warping X-Gene. */
public final class ScarletWitch {
    public static final ResourceLocation POWER_ID = XGeneration.id("scarlet_witch");
    public static final ResourceKey<DamageType> CHAOS_DAMAGE =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("chaos_magic"));

    private ScarletWitch() {}

    public static void init(IEventBus bus) {
        ScarletWitchAbility.init(bus);
    }

    public static boolean worn(LivingEntity entity) {
        return entity != null && !dev.xgeneration.RetiredCharacters.power(POWER_ID)
            && SuperpowerUtil.hasSuperpower(entity, POWER_ID);
    }
}
