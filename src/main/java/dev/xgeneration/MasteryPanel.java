package dev.xgeneration;

import dev.xgeneration.iceman.client.IceMasteryPanel;
import dev.xgeneration.magneto.client.MagnetoMasteryPanel;
import dev.xgeneration.nightcrawler.NightcrawlerMasteryPanel;
import dev.xgeneration.shadowcat.client.ShadowcatMasteryPanel;
import dev.xgeneration.storm.StormMasteryPanel;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.screen.power.ListPowerTab;
import net.threetag.palladium.client.screen.power.PowersScreen;
import net.threetag.palladium.event.PalladiumClientEvents;

/** One header for all mastery tracks. Providers read existing client state only. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MasteryPanel {
    @FunctionalInterface
    public interface Provider {
        Progress progress(LocalPlayer player);
    }
    public record Progress(int level, int maxLevel, List<Meter> meters, List<Component> tooltip) {}
    public record Meter(Component label, int value, int goal) {
        public static Meter count(String key,int value,int goal) {
            return new Meter(Component.translatable(key,value,goal),value,goal);
        }
    }

    private static final Map<ResourceLocation,Provider> PROVIDERS=Map.of(
        XGeneration.id("magneto"),MagnetoMasteryPanel::progress,
        XGeneration.id("storm"),StormMasteryPanel::progress,
        XGeneration.id("sunspot"),dev.xgeneration.sunspot.SolarFireClient::progress,
        XGeneration.id("iceman"),IceMasteryPanel::progress,
        XGeneration.id("shadowcat"),ShadowcatMasteryPanel::progress,
        XGeneration.id("nightcrawler"),NightcrawlerMasteryPanel::progress,
        XGeneration.id("fang"),dev.xgeneration.feral.FangMasteryPanel::progress);
    private static final int[] COLORS={0xffe8add8,0xffb5c8f9,0xffffdc83};

    private MasteryPanel() {}
    @SubscribeEvent public static void register(FMLClientSetupEvent event){
        event.enqueueWork(()->PalladiumClientEvents.RENDER_POWER_SCREEN.register(MasteryPanel::render));
    }

    private static void render(PowersScreen s,GuiGraphics g,int mx,int my,float partial,ResourceLocation selected){
        if(selected==null||!(s.selectedTab instanceof ListPowerTab)||s.overlayScreen!=null)return;
        var mc=Minecraft.getInstance();
        var provider=PROVIDERS.get(selected);
        if(mc.player==null||provider==null)return;
        var p=provider.progress(mc.player);
        if(p==null)return;
        int x=(s.width-PowersScreen.WINDOW_WIDTH)/2+79,y=(s.height-PowersScreen.WINDOW_HEIGHT)/2+5;
        int w=PowersScreen.WINDOW_WIDTH-87;
        g.fill(x,y,x+w,y+12,0xff7b4768);
        g.fill(x+1,y+1,x+w-1,y+11,0xff302236);
        text(g,mc.font,Component.translatable("gui.xgeneration.mastery.level",p.level()),x+3,y+2,26,
            p.level()>=p.maxLevel()?0xffd1ecb9:0xfff1dbd6);
        int width=(w-31)/p.meters().size();
        for(int i=0;i<p.meters().size();i++){
            var meter=p.meters().get(i);
            int left=x+31+i*width,room=width-4,color=COLORS[i];
            text(g,mc.font,meter.label(),left,y+2,width-3,color);
            g.fill(left,y+9,left+room,y+10,0xff443a4e);
            int fill=room*Mth.clamp(meter.value(),0,meter.goal())/meter.goal();
            if(fill>0)g.fill(left,y+9,left+fill,y+10,color);
        }
        if(mx>=x&&mx<x+w&&my>=y&&my<y+12)g.renderComponentTooltip(mc.font,p.tooltip(),mx,my);
    }

    private static void text(GuiGraphics g,Font f,Component t,int x,int y,int w,int color){
        float scale=Math.min(.82f,w/(float)Math.max(1,f.width(t)));
        var pose=g.pose();pose.pushPose();pose.translate(x,y,0);pose.scale(scale,scale,1);
        g.drawString(f,t,0,0,color,false);pose.popPose();
    }
}
