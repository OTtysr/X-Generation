package dev.xgeneration.nightcrawler;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class NightcrawlerControls {
    private static int grip,energy=-1,blinkCount;
    private static long pinnedUntil;
    private static float displayed=-1;
    private static boolean jumpHeld,rushHeld;
    private static net.minecraft.client.multiplayer.ClientLevel level;
    private NightcrawlerControls(){}

    static void sync(int kind,int value){
        var world=Minecraft.getInstance().level;
        if(level!=world){reset();level=world;}
        if(kind==0)energy=Mth.clamp(value,0,NightcrawlerProgress.MAX_CAP);
        else if(kind==1)grip=Mth.clamp(value,0,NightcrawlerAgility.FRONT);
        else if(kind==2)pinnedUntil=world==null||value==0?0:world.getGameTime()+value;
        else if(kind==3)blinkCount=Mth.clamp(value,0,NightcrawlerProgress.CAP_AT);
    }
    public static int syncedEnergy(){return energy;}
    public static int syncedBlinkCount(){return blinkCount;}
    public static int syncedEnergyCap(){return NightcrawlerProgress.capForCount(blinkCount);}
    public static int syncedGrip(){return grip;}
    private static void reset(){pinnedUntil=0;grip=0;energy=-1;blinkCount=0;displayed=-1;jumpHeld=false;rushHeld=false;}
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){reset();level=null;}

    @SubscribeEvent public static void use(InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p!=null&&mc.level!=null&&mc.level.getGameTime()<pinnedUntil){ e.setCanceled(true); e.setSwingHand(false); return; }
        if(!e.isUseItem()||p==null||mc.screen!=null||!p.isShiftKeyDown()
            ||!Nightcrawler.powered(p)||!NightcrawlerRush.handFree(p))return;
        if(rushHeld){e.setCanceled(true);e.setSwingHand(false);return;}
        if(e.getHand()!=InteractionHand.MAIN_HAND||NightcrawlerRush.target(p)==null)return;
        e.setCanceled(true);e.setSwingHand(false);
        rushHeld=true;NightcrawlerMotion.request(NightcrawlerMotion.RUSH);
    }

    @SubscribeEvent public static void move(MovementInputUpdateEvent e){
        var mc=Minecraft.getInstance();
        if(e.getEntity()!=mc.player||mc.player==null)return;
        if(mc.level!=null&&mc.level.getGameTime()<pinnedUntil){
            e.getInput().jumping=false; e.getInput().leftImpulse=0; e.getInput().forwardImpulse=0;
            return;
        }
        boolean pressing=mc.options.keyJump.isDown();
        if(grip!=0&&e.getInput().shiftKeyDown){
            if(pressing&&!jumpHeld)
                NightcrawlerMotion.request(NightcrawlerMotion.WALL_JUMP);
            e.getInput().jumping=false;
            e.getInput().leftImpulse=0;e.getInput().forwardImpulse=0;
        }
        jumpHeld=pressing;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        if(level!=mc.level){reset();level=mc.level;}
        if(!mc.options.keyUse.isDown())rushHeld=false;
        var p=mc.player;
        if(p!=null&&grip!=0&&p.isShiftKeyDown()&&!p.onGround()){
            p.setDeltaMovement(0,0,0);
            p.resetFallDistance();
        }
        if(energy>=0)displayed=displayed<0?energy:Mth.approach(displayed,energy,4);
    }

    @SubscribeEvent public static void hud(RenderGuiOverlayEvent.Post e){
        if(e.getOverlay()!=VanillaGuiOverlay.HOTBAR.type()||displayed<0)return;
        var mc=Minecraft.getInstance();
        if(mc.player==null||mc.player.isSpectator()||mc.options.hideGui||!Nightcrawler.powered(mc.player))return;
        var pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(pos==AbilityBarRenderer.Position.HIDDEN)return;
        boolean left=pos==AbilityBarRenderer.Position.BOTTOM_LEFT||pos==AbilityBarRenderer.Position.TOP_LEFT;
        boolean top=pos==AbilityBarRenderer.Position.TOP_LEFT||pos==AbilityBarRenderer.Position.TOP_RIGHT;
        int sw=e.getWindow().getGuiScaledWidth(),sh=e.getWindow().getGuiScaledHeight();
        int h=Math.min(61,sh-49),y=top?29:sh-28-h,w=6;
        if(h<10)return;
        int x=left?27:1+HudEnergyAnchor.rightX(sw,sh,y-1,h+2,w+2,sw-34);
        var g=e.getGuiGraphics();
        g.fill(x-1,y-1,x+w+1,y+h+1,0xD087679D);
        g.fill(x,y,x+w,y+h,0xE0261833);
        int filled=Mth.clamp(Math.round(h*displayed/syncedEnergyCap()),0,h);
        if(filled>0)g.fillGradient(x,y+h-filled,x+w,y+h,0xFFE8A2FF,0xFF8748B4);
        var label=Component.literal(energy+"/"+syncedEnergyCap());
        int tx=left?x+9:x-3-mc.font.width(label);
        g.drawString(mc.font,label,tx,y+h-9,0xFFE9CDFF,true);
        if(blinkCount<NightcrawlerProgress.CAP_AT){
            int goal=blinkCount<NightcrawlerProgress.TEAM_AT?NightcrawlerProgress.TEAM_AT:NightcrawlerProgress.CAP_AT;
            var practice=Component.translatable("hud.xgeneration.nightcrawler.practice",blinkCount,goal);
            int px=left?x+9:Math.max(2,x-3-mc.font.width(practice));
            g.drawString(mc.font,practice,px,y+h-20,0xFFD0B4EF,true);
        }
    }
}