package dev.xgeneration.weapon;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.xgeneration.XGeneration;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraftforge.common.loot.IGlobalLootModifier;
import net.minecraftforge.common.loot.LootModifier;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;

final class KatanaTemplateLoot extends LootModifier {
    private static final Codec<KatanaTemplateLoot> CODEC = RecordCodecBuilder.create(
        instance -> codecStart(instance).apply(instance, KatanaTemplateLoot::new));

    static void register(IEventBus bus) {
        DeferredRegister<Codec<? extends IGlobalLootModifier>> modifiers =
            DeferredRegister.create(ForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS, XGeneration.ID);
        modifiers.register("katana_template", () -> CODEC);
        modifiers.register(bus);
    }

    private KatanaTemplateLoot(LootItemCondition[] conditions) {
        super(conditions);
    }

    @Override
    protected ObjectArrayList<ItemStack> doApply(ObjectArrayList<ItemStack> loot, LootContext context) {
        loot.add(new ItemStack(DeadpoolKatana.TEMPLATE.get()));
        return loot;
    }

    @Override public Codec<KatanaTemplateLoot> codec() { return CODEC; }
}
