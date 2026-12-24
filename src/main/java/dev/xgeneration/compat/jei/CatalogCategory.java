package dev.xgeneration.compat.jei;

import dev.xgeneration.compat.recipe.RecipeCatalog.Category;
import dev.xgeneration.compat.recipe.RecipeCatalog.RecipeView;
import java.util.ArrayList;
import java.util.List;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;

/** Real item / alternative / fluid slots, with read-only process information.
 * Player-state operations deliberately have no invented item result. */
final class CatalogCategory implements IRecipeCategory<RecipeView> {
    private static final int WIDTH=166,HEIGHT=134,STEP=19;
    private static final int IN_X=7,OUT_X=117,SLOT_Y=19;
    private static final int TEXT=0x263746,DETAIL=0x44596A;
    private static final String KEY="recipe.xgeneration.browser.";
    private final Category category;
    private final RecipeType<RecipeView> type;
    private final IDrawable background,icon,slotOutline;

    CatalogCategory(Category category,RecipeType<RecipeView> type,IGuiHelper gui) {
        this.category=category;
        this.type=type;
        background=gui.createBlankDrawable(WIDTH,HEIGHT);
        var station=category.station();
        icon=station.isEmpty()?gui.createBlankDrawable(16,16):
                gui.createDrawableIngredient(VanillaTypes.ITEM_STACK,station);
        slotOutline=gui.getSlotDrawable();
    }

    @Override public RecipeType<RecipeView> getRecipeType(){return type;}
    @Override public Component getTitle(){return category.title();}
    @Override public IDrawable getBackground(){return background;}
    @Override public IDrawable getIcon(){return icon;}
    @Override public ResourceLocation getRegistryName(RecipeView recipe){return recipe.id();}

    @Override public void setRecipe(IRecipeLayoutBuilder recipe,RecipeView row,IFocusGroup focuses) {
        int inputSlot=0;
        for(var in:row.inputs()) {
            var alternatives=in.alternatives().stream().filter(stack->!stack.isEmpty()).toList();
            if(alternatives.isEmpty())continue;
            var slot=recipe.addSlot(in.catalyst()?RecipeIngredientRole.CATALYST:RecipeIngredientRole.INPUT,
                    IN_X+STEP*(inputSlot%4),SLOT_Y+STEP*(inputSlot/4));
            slot.setBackground(slotOutline,-1,-1).addItemStacks(alternatives);
            if(in.catalyst()) slot.addTooltipCallback((view,tooltip)->tooltip.add(Component.translatable(KEY+"catalyst")));
            inputSlot++;
        }
        for(var fluid:row.fluids()) {
            if(fluid.isEmpty())continue;
            var slot=recipe.addSlot(RecipeIngredientRole.INPUT,IN_X+STEP*(inputSlot%4),SLOT_Y+STEP*(inputSlot/4));
            slot.setBackground(slotOutline,-1,-1)
                    .setFluidRenderer(fluid.getAmount(),true,16,16)
                    .addFluidStack(fluid.getFluid(),fluid.getAmount(),fluid.getTag());
            inputSlot++;
        }
        int outSlot=0;
        for(var stack:row.outputs()){
            if(stack.isEmpty())continue;
            recipe.addSlot(RecipeIngredientRole.OUTPUT,OUT_X+STEP*(outSlot%2),SLOT_Y+STEP*(outSlot/2))
                    .setBackground(slotOutline,-1,-1).addItemStack(stack);
            outSlot++;
        }
    }

    private int detailsY(RecipeView row) {
        long inputs=row.inputs().stream().filter(i->i.alternatives().stream().anyMatch(s->!s.isEmpty())).count()+
                row.fluids().stream().filter(f->!f.isEmpty()).count();
        long outputs=row.outputs().stream().filter(s->!s.isEmpty()).count();
        int slotRows=(int)Math.max(1,Math.max((inputs+3)/4,(outputs+1)/2));
        return Math.max(47,SLOT_Y+slotRows*STEP+8);
    }

    private static List<Component> details(RecipeView row) {
        var lines=new ArrayList<Component>();
        if(row.ticks()>0)lines.add(Component.translatable(KEY+"duration",row.ticks()));
        if(row.energy()>0)lines.add(Component.translatable(KEY+"energy",row.energy()));
        if(row.outputs().stream().noneMatch(s->!s.isEmpty()))
            lines.add(Component.translatable(KEY+"player_result"));
        lines.addAll(row.notes());
        return List.copyOf(lines);
    }

    @Override public void draw(RecipeView row,IRecipeSlotsView slots,GuiGraphics g,double mouseX,double mouseY) {
        var font=Minecraft.getInstance().font;
        g.drawString(font,Component.translatable(KEY+"inputs"),IN_X,5,TEXT,false);
        g.drawString(font,Component.translatable(KEY+"outputs"),OUT_X,5,TEXT,false);
        // Small unobtrusive directional arrow, independent of optional textures.
        g.fill(88,25,104,29,0xff799aaf);
        for(int i=0;i<6;i++)g.fill(101+i,21+i/2,102+i,33-i/2,0xff799aaf);
        if(row.outputs().stream().noneMatch(s->!s.isEmpty())) {
            g.drawString(font,"–",OUT_X+4,SLOT_Y+4,DETAIL,false);
        }
        int y=detailsY(row);
        g.fill(5,y-3,WIDTH-5,y-2,0xff9ab4c2);
        var all=new ArrayList<FormattedCharSequence>();
        for(Component line:details(row))all.addAll(font.split(line,WIDTH-12));
        int count=Math.max(0,(HEIGHT-y-5)/font.lineHeight);
        int visible=Math.min(all.size(),count);
        boolean clipped=all.size()>count;
        if(clipped)visible=Math.max(0,visible-1);
        for(int i=0;i<visible;i++)g.drawString(font,all.get(i),6,y+i*font.lineHeight,DETAIL,false);
        if(clipped&&count>0)
            g.drawString(font,Component.translatable(KEY+"more"),6,y+visible*font.lineHeight,0xff526e85,false);
    }

    @Override public List<Component> getTooltipStrings(RecipeView row,IRecipeSlotsView slots,double x,double y) {
        return x>=4 && x<WIDTH-4 && y>=detailsY(row)-3 && y<HEIGHT ? details(row) : List.of();
    }
}
