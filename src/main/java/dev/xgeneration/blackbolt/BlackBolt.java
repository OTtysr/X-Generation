package dev.xgeneration.blackbolt;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

/**
 * Core Black Bolt (Inhuman King) registry and helpers.
 * Pure Inhuman superpower awakened via Terrigenesis (or extracted/stored via Gene Editor);
 * preserves player skin & armor while projecting 3D forehead tuning fork & spread gliding wings.
 */
public final class BlackBolt {
    public static final ResourceKey<DamageType> QUASI_SONIC_DAMAGE =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("quasi_sonic"));

    private BlackBolt() {}

    public static void init(IEventBus bus) {
        BlackBoltAbility.init(bus);
    }

    public static boolean worn(LivingEntity entity) {
        if (entity == null) return false;
        var id = XGeneration.id("black_bolt");
        return PowerUtil.hasPower(entity, id) || SuperpowerUtil.getSuperpowerIds(entity).contains(id);
    }
}
