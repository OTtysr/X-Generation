package dev.xgeneration.compat.recipe;

import dev.xgeneration.XGeneration;
import dev.xgeneration.beast.BeastHuman;
import dev.xgeneration.beast.BeastSuits;
import dev.xgeneration.feral.AlloyFurnace;
import dev.xgeneration.feral.FeralImplants;
import dev.xgeneration.feral.ImplantChamber;
import dev.xgeneration.genetics.GeneSurvey;
import dev.xgeneration.genetics.Genetics;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.registries.ForgeRegistries;

/** Viewer-only descriptions of real non-RecipeManager machine actions. No optional mod types,
 * no synthetic gameplay recipes, fake donor IDs, or simulated player rewards. Build after registries/tags load. */
public final class RecipeCatalog {
    private RecipeCatalog() {}

    public enum Category {
        ALLOY("alloy"),GENE_EDITOR("gene_editor"),GENE_STORAGE("gene_storage"),IMPLANT("implant"),FOSSIL("fossil"),KATANA_FORGE("katana_forge");
        private final String path;
        Category(String path){this.path=path;}
        public ResourceLocation id(){return XGeneration.id(path);}
        public Component title(){return Component.translatable("recipe.xgeneration.category."+path);}
        public ItemStack station(){return stack(switch(this){
            case ALLOY -> AlloyFurnace.FURNACE_ITEM.get();
            case GENE_EDITOR,GENE_STORAGE -> Genetics.BLOCK_ITEM.get();
            case IMPLANT -> ImplantChamber.ITEM.get();
            case FOSSIL -> GeneSurvey.FOSSIL_ITEM.get();
            case KATANA_FORGE -> Items.SMITHING_TABLE;
        });}
    }

    /** Alternatives are one input group (OR, not a pile of simultaneously required items).
     * Catalysts are real non-consumed tools or worn equipment. */
    public record Input(List<ItemStack> alternatives,boolean catalyst){
        public Input { alternatives=copyStacks(alternatives); }
    }

    /** Item outputs are real output types; an example NBT stack is explicitly described by its notes.
     * An empty output list means a player-state or in-place editing action, not a missing recipe.
     * Ticks/FE report the known phase's real duration/cost; zero is not applicable or variable. */
    public record RecipeView(ResourceLocation id,Category category,List<Input> inputs,List<ItemStack> outputs,
                             List<FluidStack> fluids,int ticks,int energy,List<Component> notes){
        public RecipeView {
            inputs=inputs.stream().map(in->new Input(in.alternatives(),in.catalyst())).toList();
            outputs=copyStacks(outputs);
            fluids=fluids.stream().map(FluidStack::copy).toList();
            notes=List.copyOf(notes);
        }
    }

    private static List<ItemStack> copyStacks(List<ItemStack> items){return items.stream().map(ItemStack::copy).toList();}
    private static ItemStack stack(Item item){return new ItemStack(item);}
    private static Input input(ItemStack stack){return new Input(List.of(stack),false);}
    private static Input catalyst(ItemStack stack){return new Input(List.of(stack),true);}
    private static Component note(String key,Object... args){return Component.translatable("recipe.xgeneration.note."+key,args);}
    private static ItemStack emptyCell(){return stack(Genetics.STORAGE.get());}

    /** Actual pre-filled stacks only: same immutable profile list as the creative tab. */
    public static List<ItemStack> geneStorageVariants(){return Genetics.creativeGeneSamples();}
    public static String geneStorageSubtype(ItemStack cell){
        ResourceLocation profile=Genetics.storageDisplayProfile(cell);
        // A stored Wolverine's original material may differ; all such real cells share the
        // same gene profile for lookup, rather than manufacturing fictitious material variants.
        return profile==null?"empty":profile.toString();
    }

    private static RecipeView row(Category category,String path,List<Input> inputs,List<ItemStack> outputs,
                                  List<FluidStack> fluids,int ticks,int energy,Component... notes){
        return new RecipeView(XGeneration.id(category.path+"/"+path),category,inputs,outputs,fluids,ticks,energy,List.of(notes));
    }
    private static List<FluidStack> brewWater(){return List.of(new FluidStack(Fluids.WATER,Genetics.BREW_WATER));}

    public static List<RecipeView> recipes(){
        ArrayList<RecipeView> rows=new ArrayList<>();
        // The actual furnace requires its exact Palladium ingredient. Never display AIR as substitute.
        if(ForgeRegistries.ITEMS.containsKey(AlloyFurnace.VIBRANIUM)){
            Item vibranium=ForgeRegistries.ITEMS.getValue(AlloyFurnace.VIBRANIUM);
            if(vibranium!=null&&vibranium!=Items.AIR) rows.add(row(Category.ALLOY,"adamantium",
                List.of(input(stack(AlloyFurnace.ALIEN.get())),input(stack(Items.IRON_INGOT)),input(stack(vibranium))),
                List.of(new ItemStack(ImplantChamber.ADAMANTIUM.get(),AlloyFurnace.YIELD)),
                List.of(new FluidStack(Fluids.LAVA,AlloyFurnace.LAVA_CAPACITY)),AlloyFurnace.TIME,0,note("alloy")));
        }
        rows.add(row(Category.FOSSIL,"collect",List.of(input(stack(GeneSurvey.FOSSIL_ITEM.get()))),
            List.of(stack(GeneSurvey.RAW_SAMPLE.get())),List.of(),0,0,note("fossil")));
        ItemStack raw=stack(GeneSurvey.RAW_SAMPLE.get()),fur=stack(BeastHuman.FUR_SAMPLE.get()),bottle=stack(Items.GLASS_BOTTLE);
        Input sample=new Input(List.of(raw,fur),false);
        rows.add(row(Category.GENE_EDITOR,"scan",List.of(sample),List.of(),List.of(),Genetics.SCAN_TICKS,Genetics.SCAN_COST,
            note("scan"),note("edit_cost",Genetics.EDIT_COST)));
        rows.add(row(Category.GENE_EDITOR,"rescan",List.of(sample),List.of(),List.of(),Genetics.SCAN_TICKS,Genetics.RESCAN_COST,
            note("rescan"),note("edit_cost",Genetics.EDIT_COST)));
        rows.add(row(Category.GENE_EDITOR,"activator",List.of(input(raw),input(bottle),input(stack(Items.AMETHYST_SHARD))),
            List.of(Genetics.activatorDose(1)),brewWater(),Genetics.BREW_TICKS,Genetics.BREW_ENERGY,
            note("activator_example",1),note("activator_random")));
        rows.add(row(Category.GENE_EDITOR,"activator_perfect",List.of(input(raw),input(bottle)),
            List.of(Genetics.activatorDose(100)),brewWater(),Genetics.BREW_TICKS,Genetics.BREW_ENERGY,
            note("activator_perfect"),note("activator_random")));
        // Generic item type only: the real brew creates donor-specific NBT from the patient's own fur.
        rows.add(row(Category.GENE_EDITOR,"beast_antidote",List.of(input(fur),input(bottle)),
            List.of(stack(BeastHuman.ANTIDOTE.get())),brewWater(),Genetics.BREW_TICKS,Genetics.BREW_ENERGY,
            note("beast_fur",Genetics.furAnalysisRounds()),note("beast_antidote")));
        List<ItemStack> coat=labPieces(EquipmentSlot.CHEST),goggles=labPieces(EquipmentSlot.HEAD);
        if(!coat.isEmpty()&&!goggles.isEmpty()) rows.add(row(Category.GENE_EDITOR,"beast_antidote_lab",
            List.of(input(fur),input(bottle),new Input(coat,true),new Input(goggles,true)),
            List.of(stack(BeastHuman.ANTIDOTE.get())),brewWater(),Genetics.LAB_BREW_TICKS,Genetics.BREW_ENERGY,
            note("beast_fur",Genetics.furAnalysisRounds()),note("beast_antidote"),note("beast_lab")));
        // Extraction requires the real active player gene; the viewer shows only the already
        // existing creative variants, not every possible random power or fabricated donor data.
        for(ResourceLocation profile:Genetics.CREATIVE_SAMPLE_POWERS){
            rows.add(row(Category.GENE_STORAGE,"extract/"+profile.getPath(),List.of(input(emptyCell())),
                List.of(Genetics.freshGeneSample(profile)),List.of(),0,Genetics.STORAGE_COST,note("storage_extract",Genetics.name(profile))));
        }
        Input filled=new Input(geneStorageVariants(),false);
        rows.add(row(Category.GENE_STORAGE,"apply",List.of(filled),List.of(emptyCell()),List.of(),0,Genetics.STORAGE_COST,note("storage_apply")));
        rows.add(row(Category.GENE_STORAGE,"swap",List.of(filled,input(emptyCell())),List.of(emptyCell()),List.of(),0,Genetics.STORAGE_COST,note("storage_swap")));
        List<ItemStack> materials=ForgeRegistries.ITEMS.getValues().stream().filter(item->item!=Items.AIR)
            .map(item->new ItemStack(item,ImplantChamber.METAL))
            .filter(material->material.getMaxStackSize()>=ImplantChamber.METAL&&FeralImplants.valid(material))
            .sorted(Comparator.comparing(material->String.valueOf(ForgeRegistries.ITEMS.getKey(material.getItem())))).toList();
        if(!materials.isEmpty()) rows.add(row(Category.IMPLANT,"surgery",List.of(new Input(materials,false)),List.of(),
            List.of(new FluidStack(Fluids.WATER,ImplantChamber.CAPACITY)),ImplantChamber.TOTAL_TICKS,ImplantChamber.SURGERY_FE,note("implant")));
        List<ItemStack> titaniums = ForgeRegistries.ITEMS.getValues().stream().filter(item -> item != Items.AIR)
            .map(RecipeCatalog::stack).filter(s -> s.is(dev.xgeneration.weapon.KatanaForge.TITANIUM))
            .sorted(Comparator.comparing(s -> String.valueOf(ForgeRegistries.ITEMS.getKey(s.getItem())))).toList();
        List<ItemStack> alloys = ForgeRegistries.ITEMS.getValues().stream().filter(item -> item != Items.AIR)
            .map(RecipeCatalog::stack)
            .filter(s -> !s.is(dev.xgeneration.weapon.KatanaForge.TITANIUM)
                && (s.is(dev.xgeneration.weapon.KatanaForge.ALLOYS) || FeralImplants.valid(s)))
            .sorted(Comparator.comparing(s -> String.valueOf(ForgeRegistries.ITEMS.getKey(s.getItem())))).toList();
        if (!titaniums.isEmpty() && !alloys.isEmpty()) {
            rows.add(row(Category.KATANA_FORGE, "blade",
                List.of(input(stack(dev.xgeneration.weapon.DeadpoolKatana.TEMPLATE.get())),
                    new Input(titaniums, false), new Input(alloys, false)),
                List.of(stack(dev.xgeneration.weapon.DeadpoolKatana.BLADE.get())),
                List.of(), 0, 0, note("katana_blade")));
        }
        rows.add(row(Category.KATANA_FORGE, "assemble",
            List.of(input(stack(dev.xgeneration.weapon.DeadpoolKatana.BLADE.get())),
                input(stack(dev.xgeneration.weapon.DeadpoolKatana.HILT.get()))),
            List.of(stack(dev.xgeneration.weapon.DeadpoolKatana.ITEM.get())),
            List.of(), 0, 0, note("katana_assemble")));
        return List.copyOf(rows);
    }

    private static List<ItemStack> labPieces(EquipmentSlot slot){
        return ForgeRegistries.ITEMS.getValues().stream()
            .filter(item->item instanceof ArmorItem armor&&armor.getEquipmentSlot()==slot)
            .map(RecipeCatalog::stack).filter(s->BeastSuits.is(s,BeastSuits.Style.LAB_COAT)).toList();
    }
}
