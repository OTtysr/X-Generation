package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class SolarCamera {
    private static AbstractClientPlayer owner;
    private static int sprayAge;
    private static float prevSpray,spray;

    private static void select(AbstractClientPlayer p){
        if(p==owner)return;
        owner=p;sprayAge=0;prevSpray=spray=0;
    }

    static void sprayTick(AbstractClientPlayer p,boolean emitting){
        select(p);
        prevSpray=spray;
        sprayAge=emitting?Math.min(20_000,sprayAge+1):0;
        float desired=emitting?.055f+.66f*(float)-Math.expm1(-sprayAge/50.0):0;
        spray=Mth.lerp(emitting?.52f:.30f,spray,desired);
        if(spray<.002f)spray=0;
    }

    private static boolean viewAllowed(Minecraft mc){
        return mc.level!=null && mc.player!=null && mc.player==owner && mc.player.isAlive()
                && !SolarFlight.canBoost(mc.player) // Keep the sight line steady while flying.
                && !mc.isPaused() && mc.screen==null && mc.getCameraEntity()==mc.player;
    }

    @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles e){
        var mc=Minecraft.getInstance();
        if(mc.level==null || mc.player==null || mc.isPaused() || mc.screen!=null || mc.getCameraEntity()!=mc.player)return;
        if(e.getCamera().getEntity()!=mc.player)return;
        float scale=Mth.clamp(mc.options.screenEffectScale().get().floatValue(),0,1);
        if(scale<=0f)return;
        float pt=(float)e.getPartialTick(),clock=(mc.player.tickCount%24000+pt);
        if(!mc.options.getCameraType().isFirstPerson())scale*=.78f;
        float impact=SolarCombatClient.sampleShake(pt);
        if(impact>0.01f){
            e.setPitch(e.getPitch()+impact*1.6f*Mth.sin(clock*2.71f)*scale);
            e.setRoll(e.getRoll()+impact*1.2f*Mth.sin(clock*3.43f)*scale);
        }
        if(!viewAllowed(mc))return;
        float flame=Mth.lerp(pt,prevSpray,spray);
        e.setPitch(e.getPitch()+flame*.62f*Mth.sin(clock*1.67f)*scale);
        e.setRoll(e.getRoll()+flame*.46f*Mth.sin(clock*2.12f)*scale);
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){select(null);}
}
