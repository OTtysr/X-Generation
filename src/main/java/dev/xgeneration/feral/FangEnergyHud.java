package dev.xgeneration.feral;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;
import net.threetag.palladium.power.PowerUtil;

/** Owner-only mirror of Fang stamina. No client action can assign or spend it. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class FangEnergyHud {
    private static WeakReference<LocalPlayer> owner=new WeakReference<>(null);
    private static int balance=-1;
    private FangEnergyHud(){}

    static void accept(ResourceLocation world,int actor,UUID uuid,int value){
        var mc=Minecraft.getInstance();var p=mc.player;
        if(p==null || p.level()!=mc.level || p.getId()!=actor || !p.getUUID().equals(uuid)
                || !p.level().dimension().location().equals(world) || value< -1 || value>FangEnergy.CAP)return;
        owner=new WeakReference<>(p);
        balance=value;
    }

    private static boolean current(LocalPlayer p){
        var mc=Minecraft.getInstance();
        return p!=null && p==owner.get() && p==mc.player && p.level()==mc.level
                && PowerUtil.hasPower(p,FangCombat.POWER);
    }

    private static void clear(){owner.clear();balance=-1;}

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut ignored){clear();}

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase==TickEvent.Phase.END && !current(Minecraft.getInstance().player))clear();
    }

    @SubscribeEvent
    public static void render(RenderGuiOverlayEvent.Post e){
        if(e.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
        var mc=Minecraft.getInstance();var p=mc.player;
        if(!current(p) || balance<0 || !p.isAlive() || p.isSpectator() || mc.options.hideGui || mc.screen!=null)return;
        var pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(pos==Position.HIDDEN)return;
        boolean top=pos==Position.TOP_LEFT || pos==Position.TOP_RIGHT;
        int sw=e.getWindow().getGuiScaledWidth(),sh=e.getWindow().getGuiScaledHeight();
        int h=Math.min(110,sh-58),w=5;
        if(h<10)return;
        int y=top?29:sh-27-h;
        int x=HudEnergyAnchor.rightX(sw,sh,y-1,h+2,w+2,sw-34)+1;
        var g=e.getGuiGraphics();
        g.fill(x-1,y-1,x+w+1,y+h+1,0xdd866b38);
        g.fill(x,y,x+w,y+h,0xea322615);
        if(balance>0){
            int filled=Math.max(1,Math.round(h*balance/(float)FangEnergy.CAP));
            int surface=y+h-filled;
            g.fillGradient(x,surface,x+w,y+h,0xfff0cf72,0xffa96c28);
            g.fill(x,surface,x+w,surface+1,0xffffe2a4);
        }
    }
}
