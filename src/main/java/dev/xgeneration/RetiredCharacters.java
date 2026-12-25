package dev.xgeneration;

import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.threetag.palladium.power.SuperpowerUtil;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.MissingMappingsEvent;

/** Keep historical IDs readable; command-only previews stay outside the legacy survival pools. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class RetiredCharacters {
    private static final Set<String> POWERS = Set.of(
        "apocalypse", "phoenix", "xavier", "scarlet_witch", "magik", "phoenix_cyclops");
    private static final Set<String> ENTITIES = Set.of(
        "apocalypse", "magneto", "jean_grey", "xavier", "scarlet_witch");
    private static final Set<String> REMOVED_ITEMS = Set.of(
        "magik_greatsword", "magik_longsword", "cosmic_energy_core", "phoenix_force_spawn_egg",
        "phoenix_cyclops_helmet", "phoenix_cyclops_chestplate", "phoenix_cyclops_leggings",
        "phoenix_cyclops_boots");
    private static final Set<String> REMOVED_EFFECTS = Set.of("darkchylde", "limbo_grip", "suppressed");
    private static final Set<String> REMOVED_ENTITIES = Set.of("limbo_demon", "phoenix_force");

    private RetiredCharacters() {}

    @SubscribeEvent
    public static void ignoreRemovedContent(MissingMappingsEvent event) {
        for (var mapping : event.getMappings(Registries.ITEM, XGeneration.ID)) {
            if (REMOVED_ITEMS.contains(mapping.getKey().getPath())) mapping.ignore();
        }
        for (var mapping : event.getMappings(Registries.MOB_EFFECT, XGeneration.ID)) {
            if (REMOVED_EFFECTS.contains(mapping.getKey().getPath())) mapping.ignore();
        }
        for (var mapping : event.getMappings(Registries.ENTITY_TYPE, XGeneration.ID)) {
            if (REMOVED_ENTITIES.contains(mapping.getKey().getPath())) mapping.ignore();
        }
    }

    public static boolean power(ResourceLocation id) {
        return id != null && XGeneration.ID.equals(id.getNamespace()) && POWERS.contains(id.getPath());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void migratePlayer(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        var old = SuperpowerUtil.getSuperpowerIds(player);
        var retained = old.stream().filter(id -> !power(id)).toList();
        if (retained.size() != old.size()) {
            // Palladium's ordinary remove API requires a loaded definition, which is gone here.
            SuperpowerUtil.setSuperpowerIds(player, retained);
        }
    }

    @SubscribeEvent
    public static void blockRetiredNpc(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide) return;
        var id = ForgeRegistries.ENTITY_TYPES.getKey(event.getEntity().getType());
        if (id != null && XGeneration.ID.equals(id.getNamespace()) && ENTITIES.contains(id.getPath())) {
            event.setCanceled(true);
        }
    }
}
