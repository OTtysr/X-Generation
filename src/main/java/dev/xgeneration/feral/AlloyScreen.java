package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class AlloyScreen extends MachineGlassScreen<AlloyFurnace.Menu>{
    private static final int GAUGE_X=12, GAUGE_Y=29, GAUGE_W=13, GAUGE_H=54;
    private final dev.xgeneration.EnergyGaugeMotion lavaGauge=new dev.xgeneration.EnergyGaugeMotion();
    private float shownLava;
    public AlloyScreen(AlloyFurnace.Menu menu,Inventory inv,Component title){
        super(menu,inv,title);imageHeight=183;inventoryLabelY=88;
    }
    @SubscribeEvent public static void setup(FMLClientSetupEvent e){
        e.enqueueWork(()->MenuScreens.register(AlloyFurnace.MENU.get(),AlloyScreen::new));
    }
    private static Component label(String name,Object... args){return Component.translatable("screen.xgeneration.alloy_furnace."+name,args);}
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        shownLava=lavaGauge.sample(menu.lava(),System.nanoTime());
        super.render(g,x,y,partial);renderTooltip(g,x,y);
        if(isHovering(GAUGE_X,GAUGE_Y,GAUGE_W,GAUGE_H,x,y))
            g.renderTooltip(font,label("lava_amount",(int)shownLava,AlloyFurnace.LAVA_CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.GOLD),x,y);
        for(int i=0;i<AlloyFurnace.SIZE;i++){
            var slot=menu.getSlot(i);
            if(i!=AlloyFurnace.FUEL&&!slot.hasItem()&&isHovering(slot.x,slot.y,16,16,x,y))
                g.renderTooltip(font,label(new String[]{"alien","iron","vibranium",null,"result"}[i]),x,y);
        }
    }
    @Override protected void renderLabels(GuiGraphics g,int mx,int my){
        g.drawString(font,title,8,7,INK,false);
        g.drawCenteredString(font,label("inputs"),71,31,INK);
        g.drawCenteredString(font,label("fuel"),129,31,MUTED);
        g.drawCenteredString(font,label("output"),158,31,INK);
        var status=menu.busy()?label("running",(menu.time()+19)/20)
            :menu.exported()>0?label("generating",menu.exported()):label("idle");
        g.drawString(font,status,99-font.width(status)/2,70,menu.busy()||menu.exported()>0?BLUE:MUTED,false);
        g.drawString(font,playerInventoryTitle,8,inventoryLabelY,INK,false);
    }
    @Override protected void renderBg(GuiGraphics g,float partial,int mx,int my){
        glass(g,mx,my);
        card(g,5,25,166,62);
        card(g,5,98,166,80);
        drawSlots(g,mx,my,menu.busy()?AlloyFurnace.FUEL:
            menu.getSlot(AlloyFurnace.OUT).hasItem()?AlloyFurnace.OUT:-1);
        fluidGauge(g,GAUGE_X,GAUGE_Y,GAUGE_W,GAUGE_H,shownLava,AlloyFurnace.LAVA_CAPACITY,true);
        int x=leftPos,y=topPos;
        g.fill(x+32,y+81,x+168,y+85,0xffc5cdd6);
        if(menu.busy())g.fill(x+32,y+81,x+32+(AlloyFurnace.TIME-menu.time())*136/AlloyFurnace.TIME,y+85,BLUE);
    }
}
