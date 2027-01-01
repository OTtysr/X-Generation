package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.feral.FeralImplants;
import dev.xgeneration.feral.FeralWeight;
import com.google.gson.JsonObject;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.SmithingRecipe;
import net.minecraft.world.level.Level;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public record KatanaForge(ResourceLocation id, boolean blade) implements SmithingRecipe {
    private static final DeferredRegister<RecipeSerializer<?>> SERIALIZERS =
        DeferredRegister.create(ForgeRegistries.RECIPE_SERIALIZERS, XGeneration.ID);
    private static final RegistryObject<RecipeSerializer<KatanaForge>> SERIALIZER =
        SERIALIZERS.register("katana_smithing", Serializer::new);
    private static final String MATERIAL = "xgeneration.blade_material";
    private static final TagKey<Item> TITANIUM = TagKey.create(Registries.ITEM,
        ResourceLocation.tryParse("forge:ingots/titanium"));
    private static final TagKey<Item> ALLOYS = TagKey.create(Registries.ITEM, XGeneration.id("katana_alloys"));

    static void register(IEventBus bus) {
        SERIALIZERS.register(bus);
        KatanaTemplateLoot.register(bus);
    }

    @Override public ResourceLocation getId() { return id; }
    @Override public RecipeSerializer<?> getSerializer() { return SERIALIZER.get(); }
    @Override public boolean isSpecial() { return true; }

    @Override
    public boolean isTemplateIngredient(ItemStack stack) {
        return blade ? stack.is(DeadpoolKatana.TEMPLATE.get()) : stack.isEmpty();
    }

    @Override
    public boolean isBaseIngredient(ItemStack stack) {
        return blade ? stack.is(TITANIUM) : stack.is(DeadpoolKatana.BLADE.get());
    }

    @Override
    public boolean isAdditionIngredient(ItemStack stack) {
        if (!blade) return stack.is(DeadpoolKatana.HILT.get());
        return !stack.isEmpty() && !stack.is(TITANIUM) && (stack.is(ALLOYS) || FeralImplants.valid(stack));
    }

    @Override
    public boolean matches(Container input, Level level) {
        return isTemplateIngredient(input.getItem(0)) && isBaseIngredient(input.getItem(1))
            && isAdditionIngredient(input.getItem(2));
    }

    @Override
    public ItemStack getResultItem(RegistryAccess access) {
        return new ItemStack(blade ? DeadpoolKatana.BLADE.get() : DeadpoolKatana.ITEM.get());
    }

    @Override
    public ItemStack assemble(Container input, RegistryAccess access) {
        ItemStack result = getResultItem(access);
        Item alloy = blade ? input.getItem(2).getItem() : material(input.getItem(1));
        if (alloy != Items.AIR) result.getOrCreateTag().putString(MATERIAL, ForgeRegistries.ITEMS.getKey(alloy).toString());
        return result;
    }

    private static final class Serializer implements RecipeSerializer<KatanaForge> {
        @Override public KatanaForge fromJson(ResourceLocation id, JsonObject json) {
            return new KatanaForge(id, net.minecraft.util.GsonHelper.getAsBoolean(json, "blade"));
        }

        @Override public KatanaForge fromNetwork(ResourceLocation id, FriendlyByteBuf buf) {
            return new KatanaForge(id, buf.readBoolean());
        }

        @Override public void toNetwork(FriendlyByteBuf buf, KatanaForge recipe) {
            buf.writeBoolean(recipe.blade);
        }
    }

    public static int weight(ItemStack stack) {
        Item item = material(stack);
        return item == Items.AIR ? 4 : FeralWeight.weight(ForgeRegistries.ITEMS.getKey(item));
    }

    public static Item material(ItemStack stack) {
        var tag = stack.getTag();
        if (tag == null || !tag.contains(MATERIAL)) return Items.AIR;
        var id = ResourceLocation.tryParse(tag.getString(MATERIAL));
        return id != null && ForgeRegistries.ITEMS.containsKey(id) ? ForgeRegistries.ITEMS.getValue(id) : Items.AIR;
    }

    public static int bonus(ItemStack stack) {
        Item item = material(stack);
        if (item == Items.AIR) return 0;
        return switch (ForgeRegistries.ITEMS.getKey(item).getPath()) {
            case "copper_ingot", "gold_ingot", "lapis_lazuli" -> -1;
            case "diamond", "emerald", "steel_ingot" -> 1;
            case "netherite_ingot", "adamantium_ingot", "vibranium_ingot" -> 2;
            default -> Math.min(2, item.getDefaultInstance().getRarity().ordinal());
        };
    }
}
