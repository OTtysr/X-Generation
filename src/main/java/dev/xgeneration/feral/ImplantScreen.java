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
    private static final int DRAIN_X=28, DRAIN_Y=77, DRAIN_SIZE=10;
    private static final int ENERGY_X=151;
    private final dev.xgeneration.EnergyGaugeMotion energyGauge=new dev.xgeneration.EnergyGaugeMotion();
    private final dev.xgeneration.EnergyGaugeMotion waterGauge=new dev.xgeneration.EnergyGaugeMotion();
    private float displayedEnergy,displayedWater;
    private GlassButton start;
    private DrainButton drain;

    @Override protected void init() {
        super.init();
        start=addRenderableWidget(new GlassButton(leftPos+46,topPos+74,84,17,label("start"),
            b -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId,0)));
        drain=addRenderableWidget(new DrainButton(leftPos+DRAIN_X,topPos+DRAIN_Y,DRAIN_SIZE,DRAIN_SIZE,label("drain"),
            b -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId,1)));
    }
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
        start.active=menu.mode()==3 && menu.secondsLeft()==0;
        start.setMessage(menu.secondsLeft()>0 ? label("remaining",menu.secondsLeft()) : label("start"));
        drain.active=menu.mode()!=4 && (menu.water()>0 || menu.serumMb()>0 || menu.wasteMb()>0 || menu.poisonMb()>0);
        super.render(g, mx, my, partial);
        var material=menu.getSlot(0);
        boolean overMaterial=isHovering(material.x,material.y,16,16,mx,my);
        var amount=label("material",ImplantChamber.METAL);
        if (overMaterial && (!material.hasItem() || !menu.getCarried().isEmpty())) {
            g.renderTooltip(font,amount,mx,my);
        } else if(overMaterial){
            var stack=material.getItem();
            var id=net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem());
            var lines=new java.util.ArrayList<>(getTooltipFromContainerItem(stack));
            lines.add(amount);
            int load=FeralWeight.weight(id);
            lines.add(label("weight",load,FeralWeight.MAX).copy().withStyle(net.minecraft.ChatFormatting.GOLD));
            lines.add(label("ground_speed",FeralWeight.bonusPercent(load)).copy().withStyle(net.minecraft.ChatFormatting.AQUA));
            lines.add(label("swim_speed",FeralWeight.signedPercent(FeralWeight.swimPercent(load))).copy()
                .withStyle(net.minecraft.ChatFormatting.AQUA));
            g.renderComponentTooltip(font,lines,mx,my);
        } else renderTooltip(g,mx,my);
        if (isHovering(GAUGE_X, GAUGE_Y, GAUGE_W, GAUGE_H, mx, my)) {
            int total = Math.round(displayedWater);
            int serum = menu.serumMb();
            int waste = menu.wasteMb();
            int poison = menu.poisonMb();
            int plain = Math.max(0, menu.water() - serum - waste - poison);
            var lines = new java.util.ArrayList<Component>();
            lines.add(label("water_amount", total, ImplantChamber.CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.AQUA));
            if (plain > 0) {
                lines.add(label("fluid_water", plain).copy().withStyle(net.minecraft.ChatFormatting.BLUE));
                if (serum > 0 || waste > 0 || poison > 0) {
                    int reducePct = Math.round(60.0F * plain / ImplantChamber.CAPACITY);
                    if (reducePct > 0) {
                        lines.add(label("fluid_water_buffer", reducePct).copy().withStyle(net.minecraft.ChatFormatting.AQUA));
                    }
                }
            }
            if (poison > 0) {
                var tank = minecraft != null && minecraft.level != null
                    && minecraft.level.getBlockEntity(menu.pos()) instanceof ImplantChamber.Tank t ? t : null;
                var potions = tank != null ? tank.harmPotions() : java.util.Collections.<String, Integer>emptyMap();
                if (potions.isEmpty()) {
                    lines.add(label("fluid_poison", poison).copy().withStyle(net.minecraft.ChatFormatting.GREEN));
                } else {
                    for (var entry : potions.entrySet()) {
                        var id = net.minecraft.resources.ResourceLocation.tryParse(entry.getKey());
                        var eff = id != null ? net.minecraftforge.registries.ForgeRegistries.MOB_EFFECTS.getValue(id) : null;
                        Component name = eff != null ? eff.getDisplayName() : Component.literal(entry.getKey());
                        int rgb = eff != null ? (eff.getColor() & 0xFFFFFF) : 0x55FF55;
                        lines.add(label("fluid_potion_entry", name, entry.getValue())
                            .copy().withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(rgb)));
                    }
                }
                if (poison > ImplantChamber.POISON_SAFE_MB) {
                    lines.add(label("fluid_poison_high").copy().withStyle(net.minecraft.ChatFormatting.GOLD));
                }
            }
            if (serum > 0) {
                lines.add(label("fluid_serum", serum).copy().withStyle(net.minecraft.ChatFormatting.LIGHT_PURPLE));
                for (int i = 0; i < 4; i++) {
                    int pct = menu.serumFactor(i);
                    if (pct <= 0) continue;
                    int rgb = dev.xgeneration.genetics.BloodSyringe.factorColor(i);
                    lines.add(Component.translatable("gui.xgeneration.lab.serum_entry",
                        Component.translatable("gui.xgeneration.lab.factor_" + i), pct)
                        .withStyle(net.minecraft.network.chat.Style.EMPTY.withColor(rgb)));
                }
            }
            if (waste > 0) {
                lines.add(label("fluid_waste", waste).copy().withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            if ((serum > 0 || waste > 0) && poison == 0) {
                lines.add(label("fluid_need_harm").copy().withStyle(net.minecraft.ChatFormatting.RED));
            } else if (poison > 0 && serum == 0) {
                lines.add(label("fluid_need_serum").copy().withStyle(net.minecraft.ChatFormatting.RED));
            }
            if ((serum > 0 || waste > 0 || poison > 0) && menu.water() < ImplantChamber.CAPACITY) {
                lines.add(label("fluid_not_full").copy().withStyle(net.minecraft.ChatFormatting.GOLD));
            }
            g.renderComponentTooltip(font, lines, mx, my);
        } else if (isHovering(DRAIN_X, DRAIN_Y, DRAIN_SIZE, DRAIN_SIZE, mx, my))
            g.renderTooltip(font, label("drain"), mx, my);
        else if (isHovering(ENERGY_X, GAUGE_Y, GAUGE_W, GAUGE_H, mx, my))
            g.renderTooltip(font, label("energy_amount", Math.round(displayedEnergy), ImplantChamber.ENERGY_CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.GOLD), mx, my);
        else if (!menu.getSlot(ImplantChamber.WATER_SLOT).hasItem() && isHovering(menu.getSlot(ImplantChamber.WATER_SLOT).x, 41, 16, 16, mx, my))
            g.renderTooltip(font, label("water_input"), mx, my);
    }
    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, title, 8, 7, INK, false);
        drawCentered(g,label("water"),116,26,INK);
        g.drawString(font,playerInventoryTitle,8,inventoryLabelY,INK,false);
    }
    @Override protected void renderBg(GuiGraphics g, float f, int x, int y) {
        glass(g,x,y);
        card(g,5,24,166,68);
        card(g,5,105,166,80);
        drawSlots(g,x,y,-1);
        fluidGaugeColored(g,GAUGE_X,GAUGE_Y,GAUGE_W,GAUGE_H,displayedWater,ImplantChamber.CAPACITY,menu.fluidColor());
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

    /** 10×10 磨砂玻璃风格排空按钮：与面板槽位/窗口控件同套配色，内置极简斜倾倒水图标。 */
    private static final class DrainButton extends net.minecraft.client.gui.components.Button {
        DrainButton(int x,int y,int w,int h,Component title,OnPress press){
            super(x,y,w,h,title,press,DEFAULT_NARRATION);
        }
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial){
            boolean hover=active && isHoveredOrFocused();
            int fill=hover?0xffe2f1ff:(active?0xddedf4fa:0x88e6ecf2);
            int frame=hover?BLUE:(active?0x9699adbc:0x6699adbc);
            int x=getX(), y=getY(), w=getWidth(), h=getHeight();
            g.fill(x,y,x+w,y+h,frame);
            g.fill(x+1,y+1,x+w-1,y+h-1,fill);
            int cup=hover?INK:(active?MUTED:0xff9aa6b2);
            int drop=hover?BLUE:(active?0xff2c9be8:0xffaeb9c4);
            // 极简线框斜倾小杯（左上向右下倾倒）
            g.fill(x+3,y+2,x+5,y+3,cup);
            g.fill(x+2,y+3,x+3,y+5,cup);
            g.fill(x+5,y+3,x+6,y+4,cup);
            g.fill(x+3,y+5,x+5,y+6,cup);
            // 倾倒出的小水滴
            g.fill(x+6,y+4,x+7,y+6,drop);
            g.fill(x+7,y+6,x+8,y+8,drop);
            g.fill(x+6,y+7,x+7,y+8,drop);
        }
    }
}
