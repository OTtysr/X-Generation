package dev.xgeneration.compat.rei;

import dev.xgeneration.compat.recipe.RecipeCatalog;
import dev.xgeneration.compat.recipe.RecipeCatalog.Category;
import dev.xgeneration.compat.recipe.RecipeCatalog.RecipeView;
import dev.xgeneration.feral.AlloyScreen;
import dev.xgeneration.feral.ImplantScreen;
import dev.xgeneration.genetics.GeneScreen;
import dev.xgeneration.genetics.Genetics;
import me.shedaniel.math.Point;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.gui.Renderer;
import me.shedaniel.rei.api.client.gui.widgets.Widget;
import me.shedaniel.rei.api.client.gui.widgets.Widgets;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.category.CategoryRegistry;
import me.shedaniel.rei.api.client.registry.display.DisplayCategory;
import me.shedaniel.rei.api.client.registry.display.DisplayRegistry;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.client.registry.screen.ScreenRegistry;
import me.shedaniel.rei.api.common.category.CategoryIdentifier;
import me.shedaniel.rei.api.common.display.Display;
import me.shedaniel.rei.api.common.entry.EntryIngredient;
import me.shedaniel.rei.api.common.entry.comparison.ItemComparatorRegistry;
import me.shedaniel.rei.api.common.util.EntryIngredients;
import me.shedaniel.rei.api.common.util.EntryStacks;
import me.shedaniel.rei.forge.REIPluginClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Forge's client-only REI entrypoint. Never referenced by the common mod
 * initializer or gameplay code, and never installs a recipe transfer handler. */
@REIPluginClient
public final class XGenerationReiPlugin implements REIClientPlugin {
    private static final int WIDTH=184, HEIGHT=112;
    private static final int IN_X=9, OUT_X=151, SLOT_STEP=19;

    private static CategoryIdentifier<CatalogDisplay> id(Category category) {
        return CategoryIdentifier.of(category.id());
    }

    private static Component text(String name,Object... args) {
        return Component.translatable("recipe.xgeneration.browser."+name,args);
    }

    @Override public void registerCategories(CategoryRegistry registry) {
        for (Category category:Category.values()) {
            var identifier=id(category);
            registry.add(new CatalogCategory(category));
            var station=category.station();
            if(!station.isEmpty())registry.addWorkstations(identifier,EntryStacks.of(station));
            // These are informational displays for custom machine/character operations.
            // Inventory transfer would incorrectly bypass their server-side workflow.
            registry.removePlusButton(identifier);
        }
    }

    @Override public void registerDisplays(DisplayRegistry registry) {
        for (RecipeView recipe:RecipeCatalog.recipes()) registry.add(new CatalogDisplay(recipe));
    }

    @Override public void registerItemComparators(ItemComparatorRegistry registry) {
        // Match the same real gene-profile identity used by the other viewers.
        // Purity and implant metadata are not an independent machine recipe.
        registry.register((context,stack)->{
            String subtype=RecipeCatalog.geneStorageSubtype(stack);
            long hash=0xcbf29ce484222325L;
            for(int i=0;i<subtype.length();i++)hash=(hash^subtype.charAt(i))*0x100000001b3L;
            return hash;
        },Genetics.STORAGE.get());
    }

    @Override public void registerEntries(EntryRegistry registry) {
        // Some REI configurations hide variants not present in the creative list.
        // Only add the real catalogued storage variants that REI actually lacks.
        for(var stack:RecipeCatalog.geneStorageVariants()) {
            var entry=EntryStacks.of(stack.copy());
            if(!registry.alreadyContain(entry))registry.addEntry(entry);
        }
    }

    @Override public void registerScreens(ScreenRegistry registry) {
        // Read-only recipe launch areas corresponding to the machine title/progress
        // regions, not actual machine operation buttons or inventory slots.
        registry.registerContainerClickArea(new Rectangle(32,81,136,4),AlloyScreen.class,id(Category.ALLOY));
        registry.registerContainerClickArea(new Rectangle(32,59,114,12),ImplantScreen.class,id(Category.IMPLANT));
        registry.registerContainerClickArea(new Rectangle(12,3,110,14),GeneScreen.class,
                id(Category.GENE_EDITOR),id(Category.GENE_STORAGE));
    }

    private static final class CatalogDisplay implements Display {
        private final RecipeView recipe;
        private final List<EntryIngredient> inputs,outputs;
        private final List<Boolean> catalysts;

        CatalogDisplay(RecipeView recipe) {
            this.recipe=recipe;
            List<EntryIngredient> ingredients=new ArrayList<>();
            List<Boolean> tools=new ArrayList<>();
            for(var input:recipe.inputs()) {
                var entries=EntryIngredients.ofItemStacks(input.alternatives());
                if(entries.isEmpty())continue;
                if(input.catalyst()) {
                    entries=entries.map(entry->entry.copy().tooltip(text("catalyst")));
                }
                ingredients.add(entries);
                tools.add(input.catalyst());
            }
            for(var fluid:recipe.fluids()) {
                if(fluid.isEmpty())continue;
                // REI's Forge fluid units are mB. Keep capacity and the actual fluid
                // identity, instead of displaying a fabricated required water/lava bucket.
                ingredients.add(EntryIngredients.of(fluid.getFluid(),(long)fluid.getAmount()));
                tools.add(false);
            }
            this.inputs=List.copyOf(ingredients);
            this.catalysts=List.copyOf(tools);
            this.outputs=recipe.outputs().stream().filter(stack->!stack.isEmpty())
                    .map(EntryIngredients::of).toList();
        }

        @Override public List<EntryIngredient> getInputEntries(){return inputs;}
        @Override public List<EntryIngredient> getOutputEntries(){return outputs;}
        @Override public CategoryIdentifier<CatalogDisplay> getCategoryIdentifier(){return id(recipe.category());}
        @Override public Optional<ResourceLocation> getDisplayLocation(){return Optional.of(recipe.id());}
    }

    private static final class CatalogCategory implements DisplayCategory<CatalogDisplay> {
        private final Category category;
        CatalogCategory(Category category){this.category=category;}
        @Override public CategoryIdentifier<CatalogDisplay> getCategoryIdentifier(){return id(category);}
        @Override public Component getTitle(){return category.title();}
        @Override public Renderer getIcon(){return EntryStacks.of(category.station());}
        @Override public int getDisplayHeight(){return HEIGHT;}
        @Override public int getDisplayWidth(CatalogDisplay display){return WIDTH;}

        @Override public List<Widget> setupDisplay(CatalogDisplay display,Rectangle bounds) {
            final int x=bounds.x,y=bounds.y;
            List<Widget> widgets=new ArrayList<>();
            widgets.add(Widgets.createRecipeBase(bounds));
            widgets.add(Widgets.createLabel(new Point(x+IN_X,y+7),text("inputs")).leftAligned().noShadow());
            widgets.add(Widgets.createLabel(new Point(x+OUT_X+8,y+7),text("outputs")).centered().noShadow());
            for(int i=0;i<display.inputs.size();i++) {
                int sx=x+IN_X+SLOT_STEP*i;
                var slot=Widgets.createSlot(new Point(sx,y+20)).entries(display.inputs.get(i)).markInput();
                widgets.add(slot);
                if(display.catalysts.get(i)) {
                    widgets.add(Widgets.createLabel(new Point(sx+14,y+19),Component.literal("*"))
                            .centered().noShadow().tooltip(text("catalyst")));
                }
            }
            widgets.add(Widgets.createArrow(new Point(x+116,y+20)));
            for(int i=0;i<display.outputs.size();i++) {
                widgets.add(Widgets.createSlot(new Point(x+OUT_X+SLOT_STEP*i,y+20))
                        .entries(display.outputs.get(i)).markOutput());
            }

            List<Component> notes=new ArrayList<>();
            if(display.outputs.isEmpty())notes.add(text("player_result"));
            if(display.recipe.ticks()>0)notes.add(text("duration",display.recipe.ticks()));
            if(display.recipe.energy()>0)notes.add(text("energy",display.recipe.energy()));
            notes.addAll(display.recipe.notes());
            if(notes.isEmpty())return widgets;

            // Keep conditions legible in the card itself, including Chinese line breaks.
            // All full, localized notes remain available by hovering any visible note or heading.
            Component[] tooltip=notes.toArray(Component[]::new);
            widgets.add(Widgets.createLabel(new Point(x+IN_X,y+43),text("details"))
                    .leftAligned().noShadow().tooltip(tooltip));
            var splitter=Minecraft.getInstance().font.getSplitter();
            List<FormattedText> lines=new ArrayList<>();
            for(Component note:notes)lines.addAll(splitter.splitLines(note,bounds.width-18,Style.EMPTY));
            final int maxLines=5, firstY=y+55, lineStep=10;
            int shown=Math.min(lines.size(),maxLines);
            for(int i=0;i<shown;i++) {
                boolean overflow=i==maxLines-1&&lines.size()>maxLines;
                var label=Widgets.createLabel(new Point(x+IN_X,firstY+i*lineStep),
                        overflow?text("more"):Component.empty()).leftAligned().noShadow().tooltip(tooltip);
                if(!overflow)label.message(lines.get(i));
                widgets.add(label);
            }
            return widgets;
        }
    }
}
