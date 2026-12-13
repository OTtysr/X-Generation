package dev.xgeneration.jean;
import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.event.entity.SpawnPlacementRegisterEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public final class JeanNpc {
    private static final DeferredRegister<EntityType<?>> ENTITIES=DeferredRegister.create(ForgeRegistries.ENTITY_TYPES,XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    public static final RegistryObject<EntityType<JeanMob>> TYPE=ENTITIES.register("jean_grey",
        ()->EntityType.Builder.<JeanMob>of(JeanMob::new,MobCategory.CREATURE)
            .sized(.60f,1.80f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("jean_grey").toString()));
    public static final RegistryObject<Item> EGG=ITEMS.register("jean_grey_spawn_egg",
        ()->new ForgeSpawnEggItem(TYPE,0x215d4a,0xc68042,new Item.Properties()));
    public static void register(IEventBus bus){
        ENTITIES.register(bus);ITEMS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e)->e.put(TYPE.get(),JeanMob.attributes().build()));
        bus.addListener((SpawnPlacementRegisterEvent e)->e.register(TYPE.get(), SpawnPlacements.Type.ON_GROUND,
            Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,JeanMob::canSpawn,SpawnPlacementRegisterEvent.Operation.REPLACE));
    }
    public static void fillTab(CreativeModeTab.Output out){out.accept(EGG.get());}
}
