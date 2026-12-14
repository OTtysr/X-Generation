package dev.xgeneration.mutant;

import dev.xgeneration.XGeneration;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraftforge.common.ForgeSpawnEggItem;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.event.entity.SpawnPlacementRegisterEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class MutantMobs {
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);

    public static final RegistryObject<EntityType<MutantMob.MagnetoMob>> MAGNETO = ENTITIES.register("magneto",
        () -> EntityType.Builder.<MutantMob.MagnetoMob>of(MutantMob.MagnetoMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.85f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("magneto").toString()));

    public static final RegistryObject<EntityType<MutantMob.XavierMob>> XAVIER = ENTITIES.register("xavier",
        () -> EntityType.Builder.<MutantMob.XavierMob>of(MutantMob.XavierMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.80f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("xavier").toString()));

    public static final RegistryObject<EntityType<MutantMob.ApocalypseMob>> APOCALYPSE = ENTITIES.register("apocalypse",
        () -> EntityType.Builder.<MutantMob.ApocalypseMob>of(MutantMob.ApocalypseMob::new, MobCategory.CREATURE)
            .sized(0.66f, 1.95f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("apocalypse").toString()));

    public static final RegistryObject<EntityType<MutantMob.CyclopsMob>> CYCLOPS = ENTITIES.register("cyclops",
        () -> EntityType.Builder.<MutantMob.CyclopsMob>of(MutantMob.CyclopsMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.85f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("cyclops").toString()));

    public static final RegistryObject<EntityType<MutantMob.QuicksilverMob>> QUICKSILVER = ENTITIES.register("quicksilver",
        () -> EntityType.Builder.<MutantMob.QuicksilverMob>of(MutantMob.QuicksilverMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.85f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("quicksilver").toString()));

    public static final RegistryObject<EntityType<MutantMob.BlackBoltMob>> BLACK_BOLT = ENTITIES.register("black_bolt",
        () -> EntityType.Builder.<MutantMob.BlackBoltMob>of(MutantMob.BlackBoltMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.85f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("black_bolt").toString()));

    public static final RegistryObject<EntityType<MutantMob.ScarletWitchMob>> SCARLET_WITCH = ENTITIES.register("scarlet_witch",
        () -> EntityType.Builder.<MutantMob.ScarletWitchMob>of(MutantMob.ScarletWitchMob::new, MobCategory.CREATURE)
            .sized(0.60f, 1.85f).clientTrackingRange(10).updateInterval(2).build(XGeneration.id("scarlet_witch").toString()));

    public static final RegistryObject<Item> MAGNETO_EGG = ITEMS.register("magneto_spawn_egg",
        () -> new ForgeSpawnEggItem(MAGNETO, 0x8E1B3B, 0x6A3F9B, new Item.Properties()));
    public static final RegistryObject<Item> XAVIER_EGG = ITEMS.register("xavier_spawn_egg",
        () -> new ForgeSpawnEggItem(XAVIER, 0x2E3A59, 0xD8B36A, new Item.Properties()));
    public static final RegistryObject<Item> APOCALYPSE_EGG = ITEMS.register("apocalypse_spawn_egg",
        () -> new ForgeSpawnEggItem(APOCALYPSE, 0x4C608A, 0x9E82D6, new Item.Properties()));
    public static final RegistryObject<Item> CYCLOPS_EGG = ITEMS.register("cyclops_spawn_egg",
        () -> new ForgeSpawnEggItem(CYCLOPS, 0x1B4E8A, 0xE2AE3C, new Item.Properties()));
    public static final RegistryObject<Item> QUICKSILVER_EGG = ITEMS.register("quicksilver_spawn_egg",
        () -> new ForgeSpawnEggItem(QUICKSILVER, 0xB8C7D9, 0x38A6E8, new Item.Properties()));
    public static final RegistryObject<Item> BLACK_BOLT_EGG = ITEMS.register("black_bolt_spawn_egg",
        () -> new ForgeSpawnEggItem(BLACK_BOLT, 0x161B2A, 0x8EC8E8, new Item.Properties()));
    public static final RegistryObject<Item> SCARLET_WITCH_EGG = ITEMS.register("scarlet_witch_spawn_egg",
        () -> new ForgeSpawnEggItem(SCARLET_WITCH, 0x6A0F24, 0xFF2A54, new Item.Properties()));

    private MutantMobs() {}

    public static void register(IEventBus bus) {
        ENTITIES.register(bus);
        ITEMS.register(bus);
        bus.addListener((EntityAttributeCreationEvent e) -> {
            e.put(MAGNETO.get(), MutantMob.MagnetoMob.attributes().build());
            e.put(XAVIER.get(), MutantMob.XavierMob.attributes().build());
            e.put(APOCALYPSE.get(), MutantMob.ApocalypseMob.attributes().build());
            e.put(CYCLOPS.get(), MutantMob.CyclopsMob.attributes().build());
            e.put(QUICKSILVER.get(), MutantMob.QuicksilverMob.attributes().build());
            e.put(BLACK_BOLT.get(), MutantMob.BlackBoltMob.attributes().build());
            e.put(SCARLET_WITCH.get(), MutantMob.ScarletWitchMob.attributes().build());
        });
        bus.addListener((SpawnPlacementRegisterEvent e) -> {
            e.register(MAGNETO.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(XAVIER.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(APOCALYPSE.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(CYCLOPS.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(QUICKSILVER.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(BLACK_BOLT.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
            e.register(SCARLET_WITCH.get(), SpawnPlacements.Type.ON_GROUND, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                MutantMob::canSpawn, SpawnPlacementRegisterEvent.Operation.REPLACE);
        });
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(MAGNETO_EGG.get());
        out.accept(XAVIER_EGG.get());
        out.accept(APOCALYPSE_EGG.get());
        out.accept(CYCLOPS_EGG.get());
        out.accept(QUICKSILVER_EGG.get());
        out.accept(BLACK_BOLT_EGG.get());
        out.accept(SCARLET_WITCH_EGG.get());
    }
}
