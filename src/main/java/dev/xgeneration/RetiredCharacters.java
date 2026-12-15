package dev.xgeneration;

import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.threetag.palladium.power.SuperpowerUtil;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/** Keep historical entity/item IDs readable without admitting retired characters to gameplay. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class RetiredCharacters {
    private static final Set<String> POWERS = Set.of(
        "apocalypse", "magneto", "phoenix", "xavier", "quicksilver", "scarlet_witch");
    private static final Set<String> ENTITIES = Set.of(
        "apocalypse", "magneto", "jean_grey", "xavier", "quicksilver", "scarlet_witch");

    private RetiredCharacters() {}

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
