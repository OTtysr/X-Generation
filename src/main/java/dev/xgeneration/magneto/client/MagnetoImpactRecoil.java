package dev.xgeneration.magneto.client;

import dev.xgeneration.XGeneration;
import java.lang.ref.WeakReference;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Render-only impact pulse for the caster. Never changes the player, aim or movement. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoImpactRecoil {
    private static final float MOB_WINDOW=5f;
    private static Pulse pulse;

    private record Pulse(WeakReference<ClientLevel> level,UUID caster,double start,float gain,float window,float curve) {}

    private MagnetoImpactRecoil() {}

    static void play(ClientLevel level,Player caster,int mass,int capacity,boolean block,float firmness) {
        Minecraft mc=Minecraft.getInstance();
        if(mass<=0||capacity<=0||level==null||level!=mc.level||caster!=mc.player||!allowed(mc))return;
        if(active(mc)!=null)return; // Nearby shots must not stack or extend a shake.
        float fill=Mth.clamp(mass/(float)capacity,0,1);
        float hardness=Float.isFinite(firmness)?Mth.clamp(firmness,0,1):0;
        // Dirt absorbs the impulse; hard material returns it as a sharper, shorter kick.
        // A confirmed entity hit keeps the original 0.22..0.67 degree, five-tick nudge.
        float gain=block?(0.11f+0.54f*hardness)*(.57f+.43f*fill):.22f+.45f*fill;
        float window=block?4.7f-1.8f*hardness+.3f*fill:MOB_WINDOW;
        float curve=block?.95f-.5f*hardness:.66f;
        double start=level.getGameTime()+(double)Mth.clamp(mc.getFrameTime(),0f,1f);
        pulse=new Pulse(new WeakReference<>(level),caster.getUUID(),start,gain,window,curve);
    }

    @SubscribeEvent
    public static void camera(ViewportEvent.ComputeCameraAngles event) {
        Minecraft mc=Minecraft.getInstance();
        Pulse present=active(mc);
        if(present==null||event.getCamera().getEntity()!=mc.player)return;
        float age=Mth.clamp(((float)(mc.level.getGameTime()-present.start())
            +(float)event.getPartialTick())/present.window(),0,1);
        // Quick onset and smooth return. Render-only, pitch only: no aim or translation drift.
        float phase=(float)Math.pow(age,present.curve());
        float envelope=Mth.sin(Mth.PI*phase)*(1f-.22f*age);
        float nudge=Math.min(Math.max(0,event.getPitch()+90),present.gain()*envelope*scale(mc));
        if(nudge>0)event.setPitch(event.getPitch()-nudge);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if(event.phase==TickEvent.Phase.END&&pulse!=null)active(Minecraft.getInstance());
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event){pulse=null;}

    private static Pulse active(Minecraft mc) {
        Pulse present=pulse;
        if(present==null)return null;
        if(!allowed(mc)||present.level().get()!=mc.level||!present.caster().equals(mc.player.getUUID())){
            pulse=null;
            return null;
        }
        double age=mc.level.getGameTime()-present.start();
        if(age< -1||age>=present.window()){pulse=null;return null;}
        return present;
    }

    private static float scale(Minecraft mc) {
        return (float)(Mth.clamp(mc.options.screenEffectScale().get(),0,1)
            *Mth.clamp(mc.options.damageTiltStrength().get(),0,1));
    }

    private static boolean allowed(Minecraft mc) {
        return mc.level!=null&&mc.player!=null&&mc.getCameraEntity()==mc.player&&mc.player.isAlive()
            &&!mc.player.isSpectator()&&!mc.options.hideGui&&!mc.isPaused()&&mc.screen==null&&scale(mc)>0;
    }
}
