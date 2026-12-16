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

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ImplantScreen extends MachineGlassScreen<ImplantChamber.Menu> {
    private static final int GAUGE_X=12, GAUGE_Y=29, GAUGE_W=13, GAUGE_H=58;
    private static final int ENERGY_X=151;
    private final dev.xgeneration.EnergyGaugeMotion energyGauge=new dev.xgeneration.EnergyGaugeMotion();
    private final dev.xgeneration.EnergyGaugeMotion waterGauge=new dev.xgeneration.EnergyGaugeMotion();
    private float displayedEnergy,displayedWater;
    public ImplantScreen(ImplantChamber.Menu m, Inventory inv, Component title) {
        super(m, inv, title);
        imageHeight = 190;
        inventoryLabelY = 96;
    }
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> MenuScreens.register(ImplantChamber.MENU.get(), ImplantScreen::new));
    }
    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        long now=System.nanoTime();
        displayedEnergy=energyGauge.sample(menu.charge(),now);
        displayedWater=waterGauge.sample(menu.water(),now);
        super.render(g, mx, my, partial);
        var material=menu.getSlot(0);
        if(material.hasItem() && menu.getCarried().isEmpty() && isHovering(material.x,material.y,16,16,mx,my)){
            var stack=material.getItem();
            var id=net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
            var lines=new java.util.ArrayList<>(getTooltipFromContainerItem(stack));
            int load=FeralWeight.weight(id);
            lines.add(label("weight",load,FeralWeight.MAX).copy().withStyle(net.minecraft.ChatFormatting.GOLD));
            lines.add(label("ground_speed",FeralWeight.bonusPercent(load)).copy().withStyle(net.minecraft.ChatFormatting.AQUA));
             lines.add(label("swim_speed",FeralWeight.signedPercent(FeralWeight.swimPercent(load))).copy()
                 .withStyle(net.minecraft.ChatFormatting.AQUA));
            g.renderComponentTooltip(font,lines,mx,my);
        } else renderTooltip(g,mx,my);
        if (isHovering(GAUGE_X, GAUGE_Y, GAUGE_W, GAUGE_H, mx, my))
            g.renderTooltip(font, label("water_amount", Math.round(displayedWater), ImplantChamber.CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.AQUA), mx, my);
        else if (isHovering(ENERGY_X, GAUGE_Y, GAUGE_W, GAUGE_H, mx, my))
            g.renderTooltip(font, label("energy_amount", Math.round(displayedEnergy), ImplantChamber.ENERGY_CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.GOLD), mx, my);
        else if (!menu.getSlot(ImplantChamber.WATER_SLOT).hasItem() && isHovering(menu.getSlot(ImplantChamber.WATER_SLOT).x, 41, 16, 16, mx, my))
            g.renderTooltip(font, label("water_input"), mx, my);
    }
    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, title, 8, 7, INK, false);
        drawCentered(g,label("material",ImplantChamber.METAL),62,26,INK);
        drawCentered(g,label("water"),116,26,INK);
        var state = switch(menu.mode()) {
            case 1 -> label("no_gene");
            case 2 -> label("locked");
            case 3 -> label("ready").copy();
            case 4 -> label("busy");
            case 5 -> label("no_power");
            default -> null;
        };
        if (state != null) drawCenteredWrapped(g,state,59,menu.mode() == 3 ? AMBER : MUTED);
        drawCenteredWrapped(g,label("hatch_instruction"),73,MUTED);
        g.drawString(font,playerInventoryTitle,8,inventoryLabelY,INK,false);
    }
    @Override protected void renderBg(GuiGraphics g, float f, int x, int y) {
        glass(g,x,y);
        card(g,5,24,166,68);
        card(g,5,105,166,80);
        drawSlots(g,x,y,-1);
        fluidGauge(g,GAUGE_X,GAUGE_Y,GAUGE_W,GAUGE_H,displayedWater,ImplantChamber.CAPACITY,false);
        drawEnergyGauge(g);
    }
    private void drawCentered(GuiGraphics g, Component text, int x, int y, int color) {
        g.drawString(font,text,x-font.width(text)/2,y,color,false);
    }
    private void drawCenteredWrapped(GuiGraphics g, Component text, int y, int color) {
        for (var line : font.split(text, 114)) {
            g.drawString(font,line,88-font.width(line)/2,y,color,false);
            y+=font.lineHeight;
        }
    }
    private void drawEnergyGauge(GuiGraphics g) {
        int l=leftPos+ENERGY_X, t=topPos+GAUGE_Y, r=l+GAUGE_W, b=t+GAUGE_H;
        g.fill(l-1,t-1,r+1,b+1,0xff9e8458);
        g.fill(l,t,r,b,0xffe8dec7);
        g.fill(l+1,t+1,r-1,b-1,0xff4b4539);
        int inner=GAUGE_H-2;
        int filled=Math.round(displayedEnergy*inner/ImplantChamber.ENERGY_CAPACITY);
        if (filled>0) {
            g.fillGradient(l+1,b-1-filled,r-1,b-1,0xffffda73,0xffba762c);
            g.fill(l+2,b-1-filled,l+3,b-1,0x66fff4a4);
        }
        int required=b-1-(ImplantChamber.SURGERY_FE*inner/ImplantChamber.ENERGY_CAPACITY);
        g.fill(l+1,required,r-1,required+1,0xffe6bf68);
    }
    private static Component label(String s,Object... args) {
        return Component.translatable("screen.xgeneration.implant."+s,args);
    }
}
