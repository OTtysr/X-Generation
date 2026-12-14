package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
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
    private Button start;
    private boolean confirmed;
    private int lastMode;
    public ImplantScreen(ImplantChamber.Menu m, Inventory inv, Component title) {
        super(m, inv, title);
        imageHeight = 190;
        inventoryLabelY = 96;
    }
    @SubscribeEvent
    public static void setup(FMLClientSetupEvent e) {
        e.enqueueWork(() -> MenuScreens.register(ImplantChamber.MENU.get(), ImplantScreen::new));
    }
    @Override protected void init() {
        super.init();
        start = addRenderableWidget(new GlassButton(leftPos+33, topPos+70, 110, 20, label("enter"), b -> {
            if (!confirmed) {
                confirmed = true;
                b.setMessage(label("confirm"));
            } else if (minecraft.gameMode != null) minecraft.gameMode.handleInventoryButtonClick(menu.containerId, ImplantChamber.BEGIN);
        }));
    }
    @Override protected void containerTick() {
        super.containerTick();
        int mode = menu.mode();
        if (mode != lastMode || confirmed && !menu.getCarried().isEmpty()) {
            confirmed = false;
            start.setMessage(label("enter"));
        }
        start.active = mode == 3 && menu.getCarried().isEmpty();
        lastMode = mode;
    }
    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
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
            g.renderTooltip(font, label("water_amount", menu.water(), ImplantChamber.CAPACITY).copy().withStyle(net.minecraft.ChatFormatting.AQUA), mx, my);
        else if (!menu.getSlot(ImplantChamber.WATER_SLOT).hasItem() && isHovering(menu.getSlot(ImplantChamber.WATER_SLOT).x, 41, 16, 16, mx, my))
            g.renderTooltip(font, label("water_input"), mx, my);
    }
    @Override protected void renderLabels(GuiGraphics g, int mx, int my) {
        g.drawString(font, title, 8, 7, INK, false);
        g.drawCenteredString(font,label("material",ImplantChamber.METAL),62,26,INK);
        g.drawCenteredString(font,label("water"),116,26,INK);
        var state = switch(menu.mode()) {
            case 1 -> label("no_gene");
            case 2 -> label("locked");
            case 3 -> label(confirmed ? "warning" : "ready");
            case 4 -> label("busy");
            default -> null;
        };
        if (state != null) g.drawCenteredString(font,state,95,59,confirmed ? AMBER : MUTED);
        g.drawString(font,playerInventoryTitle,8,inventoryLabelY,INK,false);
    }
    @Override protected void renderBg(GuiGraphics g, float f, int x, int y) {
        glass(g,x,y);
        card(g,5,24,166,68);
        card(g,5,105,166,80);
        drawSlots(g,x,y,confirmed?0:-1);
        fluidGauge(g,GAUGE_X,GAUGE_Y,GAUGE_W,GAUGE_H,menu.water(),ImplantChamber.CAPACITY,false);
    }
    private static Component label(String s,Object... args) {
        return Component.translatable("screen.xgeneration.implant."+s,args);
    }
}
