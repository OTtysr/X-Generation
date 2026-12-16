package dev.xgeneration.magik;

import dev.xgeneration.XGeneration;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagikControls {
    private static long frame,pressed=-1,portal,demon,form,active,followup;
    private static boolean left;
    static boolean betterCombat(){return ModList.get().isLoaded("bettercombat");}
    static void status(MagikNet.Status m){
        portal=frame+m.portal();demon=frame+m.demon();form=frame+m.form();
        active=frame+m.active();followup=frame+m.followup();
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static class Register{
        @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e){
            e.registerEntityRenderer(Magik.DEMON.get(),MagikDemonRenderer::new);
        }
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        frame++;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null){pressed=-1;left=false;portal=demon=form=active=followup=0;return;}
        boolean magik=Magik.powered(p),held=magik&&Magik.sword(p.getMainHandItem())!=0;
        if(mc.screen!=null||!mc.isWindowActive()||p.isSpectator()||Magik.gripped(p)){
            if(pressed>=0||left)MagikNet.input(Magik.ABORT);
            pressed=-1;left=false;return;
        }
        boolean bc=betterCombat();
        boolean nowLeft=magik&&((!bc&&held)||followup>frame)&&mc.options.keyAttack.isDown();
        if(nowLeft&&(!left||frame%4==0))MagikNet.input(Magik.LEFT);
        if(!nowLeft&&left)MagikNet.input(Magik.STOP_LEFT);
        left=nowLeft;
        boolean right=held&&mc.options.keyUse.isDown();
        if(right){
            if(pressed<0){pressed=frame;MagikNet.input(Magik.CHARGE);}
            else if((frame-pressed)%4==0)MagikNet.input(Magik.CHARGE);
        }else if(pressed>=0){
            MagikNet.input(held?Magik.RELEASE:Magik.ABORT);pressed=-1;
        }
    }
    @SubscribeEvent public static void interact(InputEvent.InteractionKeyMappingTriggered e){
        var p=Minecraft.getInstance().player;if(p==null)return;
        boolean equipped=Magik.sword(p.getMainHandItem())!=0;
        boolean bc=betterCombat();
        boolean interceptAttack=e.isAttack()&&(followup>frame||(!bc&&equipped));
        if(Magik.gripped(p)||interceptAttack||(equipped&&e.isUseItem())){
            if(!Magik.gripped(p)&&interceptAttack&&Magik.powered(p)){
                // Immediately dispatch single-tap left-clicks so fast taps are never dropped between ticks!
                MagikNet.input(Magik.LEFT);
            }
            e.setCanceled(true);e.setSwingHand(false);
        }
    }
    @SubscribeEvent public static void dashLock(MovementInputUpdateEvent e){
        if(Magik.gripped(e.getEntity())){e.getInput().forwardImpulse=0;e.getInput().leftImpulse=0;e.getInput().jumping=false;}
    }
    private static String time(long deadline){return String.format(Locale.ROOT,"%.1fs",Math.max(0,deadline-frame)/20.0);}
    @SubscribeEvent public static void hud(RenderGuiOverlayEvent.Post e){
        if(e.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null||p.isSpectator()||!Magik.powered(p)||mc.options.hideGui)return;
        var g=e.getGuiGraphics();
        int x=7,y=e.getWindow().getGuiScaledHeight()-55;
        Component row=Component.translatable("hud.xgeneration.magik.timers",time(portal),time(demon),time(form));
        g.fill(x-3,y-4,x+mc.font.width(row)+4,y+14,0xa8181026);
        g.drawString(mc.font,row,x,y,0xffe5b9fb,true);
        if(pressed>=0){
            int w=90,m=e.getWindow().getGuiScaledWidth()/2-w/2,bar=e.getWindow().getGuiScaledHeight()/2+14;
            double percent=Math.min(1,(frame-pressed)/(double)Magik.MAX_CHARGE);
            g.fill(m,bar,m+w,bar+4,0x801c1224);g.fill(m,bar,m+(int)(w*percent),bar+4,percent==1?0xffffe0a0:0xffdc89e9);
        }
        if(followup>frame)g.drawString(mc.font,Component.translatable("hud.xgeneration.magik.followup",time(followup)),x,y-12,0xffffe5ba,true);
        else if(active>frame)g.drawString(mc.font,Component.translatable("hud.xgeneration.magik.form",time(active)),x,y-12,0xffff9b8c,true);
    }
}
