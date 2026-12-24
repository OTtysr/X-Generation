package dev.xgeneration.compat.emi;

import dev.emi.emi.api.EmiEntrypoint;
import dev.emi.emi.api.EmiPlugin;
import dev.emi.emi.api.EmiRegistry;
import dev.emi.emi.api.recipe.EmiRecipe;
import dev.emi.emi.api.recipe.EmiRecipeCategory;
import dev.emi.emi.api.stack.EmiIngredient;
import dev.emi.emi.api.stack.EmiStack;
import dev.emi.emi.api.forge.ForgeEmiStack;
import dev.emi.emi.api.stack.Comparison;
import dev.emi.emi.api.widget.WidgetHolder;
import dev.xgeneration.compat.recipe.RecipeCatalog;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** EMI discovers this entrypoint itself on the client. No common mod initialization
 * or other optional viewer may reference this class. */
@EmiEntrypoint
public final class XGenerationEmiPlugin implements EmiPlugin {
    @Override
    public void register(EmiRegistry registry) {
        // The exact profiles deliberately exposed by the item's own creative
        // catalog remain independently searchable instead of collapsing NBT.
        var geneStorageVariants = RecipeCatalog.geneStorageVariants();
        if (!geneStorageVariants.isEmpty()) {
            registry.setDefaultComparison(geneStorageVariants.get(0).getItem(),
                    ignored -> Comparison.compareData(stack ->
                            RecipeCatalog.geneStorageSubtype(stack.getItemStack())));
            for (ItemStack variant : geneStorageVariants)
                registry.addEmiStack(EmiStack.of(variant.copy()));
        }

        // EMI 1.1.24's JEI bridge already skips categories belonging to
        // native EMI plugin namespaces. No other viewer is disabled here.
        Map<RecipeCatalog.Category, EmiRecipeCategory> categories =
                new EnumMap<>(RecipeCatalog.Category.class);
        for (RecipeCatalog.RecipeView view : RecipeCatalog.recipes()) {
            EmiRecipeCategory category = categories.computeIfAbsent(view.category(), key -> {
                EmiStack workstation = EmiStack.of(key.station());
                EmiRecipeCategory result = new EmiRecipeCategory(key.id(), workstation, workstation) {
                    @Override public Component getName() { return key.title(); }
                };
                registry.addCategory(result);
                if (!workstation.isEmpty()) registry.addWorkstation(result, workstation);
                return result;
            });
            registry.addRecipe(new CatalogRecipe(category, view));
        }
    }

    private static final class CatalogRecipe implements EmiRecipe {
        private static final int WIDTH = 176;
        private static final int COLUMNS = 9, SLOT = 18;
        private static final String TEXT = "recipe.xgeneration.browser.";
        private final EmiRecipeCategory category;
        private final RecipeCatalog.RecipeView view;
        private final List<EmiIngredient> consumed, fluidInputs, catalysts, inputs;
        private final List<EmiStack> outputs;

        CatalogRecipe(EmiRecipeCategory category, RecipeCatalog.RecipeView view) {
            this.category = category;
            this.view = view;
            List<EmiIngredient> items = new ArrayList<>(), reusable = new ArrayList<>(), fluids = new ArrayList<>();
            for (RecipeCatalog.Input i : view.inputs()) {
                List<EmiIngredient> choices = new ArrayList<>();
                for (ItemStack stack : i.alternatives()) {
                    if (!stack.isEmpty()) choices.add(EmiStack.of(stack.copy()));
                }
                if (choices.isEmpty()) continue;
                // Each alternative retains its real item count and any sample NBT.
                EmiIngredient slot = choices.size() == 1 ? choices.get(0) : EmiIngredient.of(choices);
                (i.catalyst() ? reusable : items).add(slot);
            }
            for (FluidStack fluid : view.fluids()) {
                if (!fluid.isEmpty()) fluids.add(ForgeEmiStack.of(fluid.copy()));
            }
            consumed = List.copyOf(items);
            fluidInputs = List.copyOf(fluids);
            catalysts = List.copyOf(reusable);
            items.addAll(fluids);
            inputs = List.copyOf(items);
            outputs = view.outputs().stream().filter(stack -> !stack.isEmpty())
                    .map(stack -> EmiStack.of(stack.copy())).toList();
        }

        @Override public EmiRecipeCategory getCategory() { return category; }
        @Override public ResourceLocation getId() {
            // These are real machine actions but not registered vanilla/datapack recipes.
            // EMI reserves a leading slash for synthetic IDs.
            return new ResourceLocation(view.id().getNamespace(), "/" + view.id().getPath());
        }
        @Override public List<EmiIngredient> getInputs() { return inputs; }
        @Override public List<EmiIngredient> getCatalysts() { return catalysts; }
        @Override public List<EmiStack> getOutputs() { return outputs; }
        // Stateful cloning, mutation, exploration and conditional outcomes are
        // information pages, not deterministic craft plans.
        @Override public boolean supportsRecipeTree() {
            return view.category() == RecipeCatalog.Category.ALLOY && !outputs.isEmpty();
        }
        @Override public int getDisplayWidth() { return WIDTH; }
        @Override public int getDisplayHeight() {
            int height = 4 + blockHeight(consumed.size()) + blockHeight(catalysts.size())
                    + blockHeight(fluidInputs.size()) + blockHeight(outputs.size());
            if (outputs.isEmpty()) height += 12;
            if (view.ticks() > 0) height += 12;
            if (view.energy() > 0) height += 12;
            if (!view.notes().isEmpty()) height += 14;
            return Math.max(24, height);
        }

        private static int blockHeight(int count) {
            return count == 0 ? 0 : 13 + ((count + COLUMNS - 1) / COLUMNS) * SLOT;
        }

        private int slots(WidgetHolder widgets, List<? extends EmiIngredient> stacks,
                          String label, int y, boolean output) {
            if (stacks.isEmpty()) return y;
            widgets.addText(Component.translatable(TEXT + label), 2, y, 0x404040, false);
            y += 11;
            for (int i = 0; i < stacks.size(); i++) {
                var slot = widgets.addSlot(stacks.get(i), 2 + (i % COLUMNS) * SLOT,
                        y + (i / COLUMNS) * SLOT);
                if (output) slot.recipeContext(this);
                if ("catalysts".equals(label))
                    slot.catalyst(true);
            }
            return y + ((stacks.size() + COLUMNS - 1) / COLUMNS) * SLOT + 2;
        }

        @Override
        public void addWidgets(WidgetHolder widgets) {
            int y = 2;
            y = slots(widgets, consumed, "inputs", y, false);
            y = slots(widgets, catalysts, "catalysts", y, false);
            y = slots(widgets, fluidInputs, "fluids", y, false);
            y = slots(widgets, outputs, "outputs", y, true);
            if (outputs.isEmpty()) {
                widgets.addText(Component.translatable(TEXT + "player_result"), 2, y, 0x404040, false);
                y += 12;
            }
            if (view.ticks() > 0) {
                widgets.addText(Component.translatable(TEXT + "duration", view.ticks()), 2, y, 0x404040, false);
                y += 12;
            }
            if (view.energy() > 0) {
                widgets.addText(Component.translatable(TEXT + "energy", view.energy()), 2, y, 0x404040, false);
                y += 12;
            }
            if (!view.notes().isEmpty()) {
                widgets.addText(Component.translatable(TEXT + "more"), 2, y, 0x343f70, false);
                widgets.addTooltipText(view.notes(), 0, y - 1, WIDTH, 13);
            }
        }
    }
}