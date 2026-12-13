package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class GeneScreen extends AbstractContainerScreen<Genetics.GeneMenu>{
    private int selected;
    private final Button[] sockets=new Button[2], genes=new Button[4];
    private Button apply, extract;
    public GeneScreen(Genetics.GeneMenu menu,Inventory inv,Component title){
        super(menu,inv,title);imageWidth=234;imageHeight=236;titleLabelX=14;titleLabelY=12;
    }
    @SubscribeEvent public static void setup(FMLClientSetupEvent e){e.enqueueWork(()->MenuScreens.register(Genetics.MENU.get(),GeneScreen::new));}
    private ItemStack cell(int i){
        if(minecraft.player==null)return ItemStack.EMPTY;
        var bay=menu.bay(minecraft.player);return bay==null?ItemStack.EMPTY:bay.get(i);
    }
    private void send(int action){
        if(minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,2*action+selected);
    }
    @Override protected void init(){
        super.init();
        if(cell(selected).isEmpty()&&!cell(1-selected).isEmpty())selected=1-selected;
        for(int i=0;i<2;i++){
            int index=i;
            sockets[i]=addRenderableWidget(Button.builder(Component.empty(),button->{selected=index;refresh();})
                .bounds(leftPos+14+105*i,topPos+36,100,20).build());
        }
        for(int i=0;i<Genetics.PROFILES.size();i++){
            int action=i;
            genes[i]=addRenderableWidget(Button.builder(Genetics.name(Genetics.PROFILES.get(i)),button->send(action))
                .bounds(leftPos+23,topPos+65+33*i,196,18).build());
        }
        apply=addRenderableWidget(Button.builder(Component.translatable("gui.xgeneration.storage.apply"),b->send(4))
            .bounds(leftPos+14,topPos+199,101,20).build());
        extract=addRenderableWidget(Button.builder(Component.translatable("gui.xgeneration.storage.extract"),b->send(5))
            .bounds(leftPos+119,topPos+199,100,20).build());
        refresh();
    }
    @Override protected void containerTick(){super.containerTick();refresh();}
    private void refresh(){
        if(minecraft.player==null||apply==null)return;
        for(int i=0;i<2;i++){
            var st=cell(i);var id=Genetics.Storage.sample(st);
            Component status=id!=null?Genetics.name(id):Component.translatable(st.isEmpty()?"gui.xgeneration.storage.vacant":"gui.xgeneration.storage.blank");
            sockets[i].setMessage(Component.translatable(i==selected?"gui.xgeneration.storage.selected":"gui.xgeneration.storage.socket",i+1,status));
        }
        var st=cell(selected);var id=Genetics.Storage.sample(st);
        for(int i=0;i<genes.length;i++)genes[i].active=Genetics.canCraft(minecraft.player,GeneSurvey.Lineage.values()[i],st);
        apply.active=id!=null&&!id.equals(Genetics.active(minecraft.player));
        extract.active=st.is(Genetics.STORAGE.get())&&id==null&&Genetics.active(minecraft.player)!=null;
    }
    @Override protected void renderBg(GuiGraphics g,float tick,int mx,int my){
        g.fill(leftPos,topPos,leftPos+imageWidth,topPos+imageHeight,0xFF0A131F);
        g.fill(leftPos+2,topPos+2,leftPos+imageWidth-2,topPos+imageHeight-2,0xFF1B3041);
        g.fillGradient(leftPos+4,topPos+4,leftPos+imageWidth-4,topPos+imageHeight-4,0xFF263D4D,0xFF121D2A);
        g.fill(leftPos+14,topPos+32,leftPos+imageWidth-14,topPos+33,0xFF5ADBCB);
        int[] colors={0xFF88A9E9,0xFFD162AA,0xFF57DCAB,0xFFE2BE7A};
        for(int i=0;i<Genetics.PROFILES.size();i++)g.fill(leftPos+15,topPos+65+33*i,leftPos+19,topPos+83+33*i,colors[i]);
    }
    @Override protected void renderLabels(GuiGraphics g,int mx,int my){
        g.drawString(font,title,titleLabelX,titleLabelY,0xFFE9FAFA,false);
        g.drawString(font,Component.translatable("gui.xgeneration.select_gene"),14,22,0xFF98BFCA,false);
        for(int i=0;i<Genetics.PROFILES.size();i++){
            var gene=GeneSurvey.Lineage.values()[i];
            g.drawString(font,Component.translatable("gui.xgeneration.ingredients",gene.primary.getDescription(),gene.secondary.getDescription()),
                23,85+33*i,0xFFB9D3D9,false);
        }
        g.drawString(font,Component.translatable("gui.xgeneration.single_gene"),14,221,0xFFC3CDD7,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float pt){renderBackground(g);super.render(g,mx,my,pt);}
}
