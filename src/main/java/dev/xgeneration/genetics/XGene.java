package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import dev.xgeneration.RetiredCharacters;
import dev.xgeneration.mutant.MutantNpc;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.TagLoader;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.AddReloadListenerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.SuperpowerUtil;

/** Shared server-side eligibility rules for mutations; does not grant or copy powers. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class XGene {
    public static final ResourceLocation ID = XGeneration.id("x_gene");
    public static final TagKey<EntityType<?>> ENTITY_TYPES = TagKey.create(Registries.ENTITY_TYPE, ID);
    private static volatile Set<ResourceLocation> taggedPowers = Set.of();

    private XGene() {}

    @SubscribeEvent
    public static void registerReload(AddReloadListenerEvent event) {
        event.addListener(new SimplePreparableReloadListener<Set<ResourceLocation>>() {
            @Override
            protected Set<ResourceLocation> prepare(ResourceManager resources, ProfilerFiller profiler) {
                // Palladium power IDs are not in a Minecraft registry. Resolve them at query time,
                // after both reload listeners complete, rather than depending on listener order.
                var loader = new TagLoader<ResourceLocation>(Optional::of, "tags/palladium/powers");
                Collection<ResourceLocation> values = loader.loadAndBuild(resources).getOrDefault(ID, List.of());
                return Set.copyOf(values);
            }

            @Override
            protected void apply(Set<ResourceLocation> loaded, ResourceManager resources, ProfilerFiller profiler) {
                taggedPowers = loaded;
            }
        });
    }

    public static boolean isXGenePower(ResourceLocation powerId) {
        return !RetiredCharacters.power(powerId) && taggedPowers.contains(powerId);
    }

    public static List<ResourceLocation> availablePowers(ServerLevel level){
        var manager=PowerManager.getInstance(level);
        return taggedPowers.stream().filter(id->!id.equals(dev.xgeneration.beast.BeastHuman.ID)&&!id.equals(dev.xgeneration.beast.Beast.GRAY_ID)&&!RetiredCharacters.power(id)&&manager.getPower(id)!=null).sorted().toList();
    }

    public static boolean hasXGene(LivingEntity entity) {
        return entity.getType().is(ENTITY_TYPES) || !copyablePowers(entity).isEmpty();
    }

    /**
     * Only the donor's currently held X-gene powers, plus the innate lineage of a tagged NPC.
     * Does not include a gene sample in the inventory or a power merely available in the pack.
     */
    public static List<ResourceLocation> copyablePowers(LivingEntity donor) {
        if (!(donor.level() instanceof ServerLevel level)) return List.of();
        var ids = new TreeSet<>(SuperpowerUtil.getSuperpowerIds(donor));
        if (donor.getType().is(ENTITY_TYPES) && donor instanceof MutantNpc mutant && mutant.geneLineage() != null) {
            ids.add(mutant.geneLineage().power);
        }
        var snapshot = taggedPowers;
        var manager = PowerManager.getInstance(level);
        ids.removeIf(id -> RetiredCharacters.power(id) || !snapshot.contains(id) || manager.getPower(id) == null);
        return List.copyOf(ids);
    }
}
