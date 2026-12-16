package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Short visual contacts, completely independent of the player's rotation and input. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
final class FeralWallCamera {
    private static final int SLOTS=4;
    private static final Pulse[] PULSES=new Pulse[SLOTS];
    private static LocalPlayer player;
    private static int cursor;
    private record Pulse(int tick,int hand,boolean heavy) {}

    static void contact(LocalPlayer p,int hand,boolean heavy){
        if(player!=p){clear();player=p;}
        PULSES[cursor]=new Pulse(p.tickCount,hand,heavy);
        cursor=(cursor+1)%SLOTS;
    }

    static void clear(){
        java.util.Arrays.fill(PULSES,null);
        player=null;cursor=0;
    }

    private static float smooth(float value) {
        float f=Mth.clamp(value,0,1);
        return f*f*(3-2*f);
    }
    private static float bump(float time,float start,float peak,float end) {
        if(time<=start||time>=end)return 0;
        return time<peak?smooth((time-start)/(peak-start)):1-smooth((time-peak)/(end-peak));
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles event){
        var mc=Minecraft.getInstance();
        if(player==null||player!=mc.player||mc.screen!=null||event.getCamera().getEntity()!=player
            ||dev.xgeneration.beast.Beast.appearance(player)||FeralDowned.isDown(player))return;
        float scale=(float)(double)mc.options.screenEffectScale().get();
        if(scale<=0)return;
        if(!mc.options.getCameraType().isFirstPerson())scale*=.50f;
        float pitch=0,roll=0;
        for(int i=0;i<SLOTS;i++){
            var hit=PULSES[i];if(hit==null)continue;
            float age=(float)(player.tickCount-hit.tick()+event.getPartialTick());
            if(age>=5){PULSES[i]=null;continue;}
            if(hit.heavy()){
                // Take the weight for a frame, then settle with one much smaller rebound.
                pitch+=2.15f*bump(age,0,.75f,2.45f)-.36f*bump(age,2.05f,2.95f,4.55f);
            }else{
                float weight=bump(age,0,.62f,2.65f);
                pitch+=.68f*weight;
                float side=mc.options.getCameraType()==net.minecraft.client.CameraType.THIRD_PERSON_FRONT?-1:1;
                roll+=side*hit.hand()*.90f*weight;
            }
        }
        event.setPitch(event.getPitch()+Mth.clamp(pitch,-.45f,2.25f)*scale);
        event.setRoll(event.getRoll()+Mth.clamp(roll,-.96f,.96f)*scale);
    }
}
