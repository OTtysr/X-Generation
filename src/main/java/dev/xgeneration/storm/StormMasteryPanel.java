package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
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

/** Mastery counters in the Powers header: no overlap with Palladium's full-height ability list. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormMasteryPanel {
    private static final String TEXT="gui.xgeneration.storm.mastery.";
    private static final int BORDER=0xff355b71, PANEL=0xff233b4d, TRACK=0xff151f2f;
    private static final int[] ACCENTS={0xff7ce7ff,0xff9de2cf,0xffffdc83};
    private static final int LEVEL_TINT=0xfff2e7cd, COMPLETE=0xffabf0bd;

    private StormMasteryPanel() {}

    @SubscribeEvent
    public static void register(FMLClientSetupEvent event) {
        event.enqueueWork(()->PalladiumClientEvents.RENDER_POWER_SCREEN.register(StormMasteryPanel::render));
    }

    private static void render(PowersScreen screen,GuiGraphics g,int mouseX,int mouseY,
                               float partialTick,ResourceLocation selectedPower) {
        if (!Storm.ID.equals(selectedPower) || !(screen.selectedTab instanceof ListPowerTab)
                || screen.overlayScreen!=null) return;
        Minecraft mc=Minecraft.getInstance();
        if (mc.player==null || !Storm.powered(mc.player)) return;
        var progress=StormProgression.progress(mc.player);
        int x=(screen.width-PowersScreen.WINDOW_WIDTH)/2+79;
        int y=(screen.height-PowersScreen.WINDOW_HEIGHT)/2+5;
        int width=PowersScreen.WINDOW_WIDTH-87, height=12;
        g.fill(x,y,x+width,y+height,BORDER);
        g.fill(x+1,y+1,x+width-1,y+height-1,PANEL);

        int level=progress.level();
        int overflow=progress.overflowPoints(), target=StormProgression.OVERLOAD_POINTS;
        text(g,mc.font,Component.translatable(TEXT+"level",level),x+4,y+2,26,
                level>=2 ? COMPLETE : LEVEL_TINT);
        int room=width-34;
        int sparks=StormControls.sparkFxTicks(mc.player);
        int sparkSeconds=(sparks+19)/20;
        if (level==1) {
            int each=room/3;
            meter(g,mc.font,"flight",0,progress.seconds(),StormProgression.FLIGHT_SECONDS,x+30,y+2,each);
            meter(g,mc.font,"wind",1,progress.wind(),StormProgression.WIND_HITS,x+30+each,y+2,each);
            meter(g,mc.font,"lightning",2,progress.lightning(),StormProgression.LIGHTNING_HITS,x+30+2*each,y+2,each);
        } else if (sparks>0) {
            text(g,mc.font,Component.translatable(TEXT+"sparking",sparkSeconds),x+31,y+2,room-3,ACCENTS[2]);
            track(g,2,sparks,StormProgression.SPARKING_TICKS,x+30,y+2,room);
        } else {
            meter(g,mc.font,"overflow",2,overflow,target,x+30,y+2,room);
        }

        if (mouseX>=x && mouseX<x+width && mouseY>=y && mouseY<y+height) {
            Component title=Component.translatable(TEXT+"title",level);
            List<Component> lines=level==1
                    ? List.of(title,
                            Component.translatable(TEXT+"flight_full",progress.seconds(),StormProgression.FLIGHT_SECONDS),
                            Component.translatable(TEXT+"wind_full",progress.wind(),StormProgression.WIND_HITS),
                            Component.translatable(TEXT+"lightning_full",progress.lightning(),StormProgression.LIGHTNING_HITS),
                            Component.translatable(TEXT+"hint"))
                    : List.of(title,
                            sparks>0 ? Component.translatable(TEXT+"sparking",sparkSeconds)
                                    : Component.translatable(TEXT+"overflow_full",overflow,target),
                            Component.translatable(TEXT+"cost_discount"),
                            Component.translatable(TEXT+(sparks>0 ? "sparking_active" : "overflow_hint")),
                            level==2 ? Component.translatable(TEXT+"unlock_three",target)
                                    : Component.translatable(TEXT+"sparking_repeat",target));
            g.renderComponentTooltip(mc.font,lines,mouseX,mouseY);
        }
    }

    private static void meter(GuiGraphics g,Font font,String label,int tint,int amount,int cap,int x,int y,int width) {
        text(g,font,Component.translatable(TEXT+label,amount,cap),x+1,y,width-3,ACCENTS[tint]);
        track(g,tint,amount,cap,x,y,width);
    }

    private static void track(GuiGraphics g,int tint,int amount,int cap,int x,int y,int width) {
        int interior=width-4, length=Mth.clamp(amount*interior/cap,0,interior);
        g.fill(x+1,y+7,x+1+interior,y+8,TRACK);
        if (length>0) g.fill(x+1,y+7,x+1+length,y+8,amount>=cap ? COMPLETE : ACCENTS[tint]);
    }

    private static void text(GuiGraphics g,Font font,Component text,int x,int y,int width,int color) {
        float scale=Math.min(.82f,(float)width/Math.max(1,font.width(text)));
        var stack=g.pose();
        stack.pushPose();
        stack.translate(x,y,0);
        stack.scale(scale,scale,1);
        g.drawString(font,text,0,0,color,false);
        stack.popPose();
    }
}
