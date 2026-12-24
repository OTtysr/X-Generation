package dev.xgeneration.compat.jei;

import dev.xgeneration.XGeneration;
import dev.xgeneration.compat.recipe.RecipeCatalog;
import dev.xgeneration.compat.recipe.RecipeCatalog.Category;
import dev.xgeneration.compat.recipe.RecipeCatalog.RecipeView;
import dev.xgeneration.feral.AlloyScreen;
import dev.xgeneration.feral.ImplantScreen;
import dev.xgeneration.genetics.GeneScreen;
import dev.xgeneration.genetics.Genetics;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.ingredients.subtypes.IIngredientSubtypeInterpreter;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.registration.IGuiHandlerRegistration;
import mezz.jei.api.registration.IRecipeCatalystRegistration;
import mezz.jei.api.registration.IRecipeCategoryRegistration;
import mezz.jei.api.registration.IRecipeRegistration;
import mezz.jei.api.registration.ISubtypeRegistration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** JEI discovers this class only when JEI is installed. No mandatory linkage
 * from the common mod entrypoint, and no separate machine recipe implementation. */
@JeiPlugin
public final class XGenerationJeiPlugin implements IModPlugin {
    private static final Map<Category,RecipeType<RecipeView>> TYPES=types();

    private static Map<Category,RecipeType<RecipeView>> types() {
        var types=new EnumMap<Category,RecipeType<RecipeView>>(Category.class);
        for(Category category:Category.values())
            types.put(category,new RecipeType<>(category.id(),RecipeView.class));
        return Map.copyOf(types);
    }

    private static RecipeType<RecipeView> type(Category c) { return TYPES.get(c); }

    @Override public ResourceLocation getPluginUid() {
        return XGeneration.id("jei_recipe_catalog");
    }

    @Override public void registerItemSubtypes(ISubtypeRegistration registration) {
        // Only the stored profile on an actual storage item distinguishes its
        // crafting/use identity. Variable specimen purity is not a fixed subtype.
        registration.registerSubtypeInterpreter(Genetics.STORAGE.get(),
                (IIngredientSubtypeInterpreter<ItemStack>)(stack,context)->RecipeCatalog.geneStorageSubtype(stack));
    }

    @Override public void registerCategories(IRecipeCategoryRegistration registration) {
        var gui=registration.getJeiHelpers().getGuiHelper();
        for(Category c:Category.values())
            registration.addRecipeCategories(new CatalogCategory(c,type(c),gui));
    }

    @Override public void registerRecipes(IRecipeRegistration registration) {
        // Rebuild after normal recipe/tag synchronization. Do not cache vanilla
        // registry objects before game setup or duplicate machine balance values.
        List<RecipeView> rows=RecipeCatalog.recipes();
        for(Category c:Category.values())
            registration.addRecipes(type(c),rows.stream().filter(row->row.category()==c).toList());
    }

    @Override public void registerRecipeCatalysts(IRecipeCatalystRegistration registration) {
        for(Category c:Category.values()) {
            var station=c.station();
            if(!station.isEmpty())registration.addRecipeCatalyst(station,type(c));
        }
    }

    @Override public void registerGuiHandlers(IGuiHandlerRegistration registration) {
        // Existing passive UI areas: no inventory, operation button, or machine
        // action is intercepted by opening the recipe viewer.
        registration.addRecipeClickArea(AlloyScreen.class,32,81,136,4,type(Category.ALLOY));
        registration.addRecipeClickArea(ImplantScreen.class,32,59,114,12,type(Category.IMPLANT));
        registration.addRecipeClickArea(GeneScreen.class,12,3,110,14,
                type(Category.GENE_EDITOR),type(Category.GENE_STORAGE));
    }
}
