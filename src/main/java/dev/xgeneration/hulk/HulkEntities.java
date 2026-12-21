package dev.xgeneration.hulk;

import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * 注册浩克技能使用的独立实体类型（被抓起与投掷的方块/树木残片）。
 */
public final class HulkEntities {
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);

    public static final RegistryObject<EntityType<HulkThrownEntity>> HULK_THROWN =
        ENTITIES.register(
            "hulk_thrown",
            () -> EntityType.Builder.<HulkThrownEntity>of(HulkThrownEntity::new, MobCategory.MISC)
                .sized(1.4F, 1.4F)
                .clientTrackingRange(10)
                .updateInterval(1)
                .build("hulk_thrown")
        );

    private HulkEntities() {
    }

    static void register(IEventBus modBus) {
        ENTITIES.register(modBus);
    }
}
