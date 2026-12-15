package dev.xgeneration.colossus;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** A short squat, high knee, planted stomp, then a weighted recovery. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class ColossusStompPose {
    private static final Map<Integer,Long> START=new HashMap<>();
    private static ClientLevel current;
    private ColossusStompPose(){}

    static void play(ResourceLocation dimension,int id,long serverTick){
        var world=Minecraft.getInstance().level;
        if(world==null||!world.dimension().location().equals(dimension))return;
        if(world!=current){START.clear();current=world;}
        START.put(id,Math.min(world.getGameTime()+1,serverTick));
    }
    @SubscribeEvent public static void clear(ClientPlayerNetworkEvent.LoggingOut e){START.clear();current=null;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var world=Minecraft.getInstance().level;
        if(world!=current){START.clear();current=world;return;}
        if(world!=null)START.values().removeIf(start->world.getGameTime()-start>20);
    }
    public static float elapsed(Player p,float partial){
        if(p.level()!=current)return -1;
        Long start=START.get(p.getId());
        return start==null?-1:p.level().getGameTime()-start+partial;
    }
    public static void apply(PlayerModel<?> m,Player p){
        if(p.isPassenger()||p.isFallFlying()||p.isVisuallySwimming())return;
        float time=elapsed(p,Minecraft.getInstance().getFrameTime());
        if(time<0||time>=18)return;
        float load=smooth(time/6), lift=load*(1-smooth((time-6)/2));
        float impact=smooth((time-6)/2)*(1-smooth((time-8)/7));
        float braced=load*(1-smooth((time-10)/8));
        m.rightLeg.xRot=Mth.lerp(braced,m.rightLeg.xRot,-1.34f*lift+.21f*impact);
        m.leftLeg.xRot=Mth.lerp(braced,m.leftLeg.xRot,.17f*lift-.13f*impact);
        m.rightLeg.zRot+=.10f*lift;
        m.leftLeg.zRot-=.08f*braced;
        m.body.xRot+=.09f*lift+.48f*impact;
        m.head.xRot-=.15f*impact;
        m.hat.copyFrom(m.head);
        m.rightArm.xRot=Mth.lerp(braced,m.rightArm.xRot,-.53f*lift+.52f*impact);
        m.leftArm.xRot=Mth.lerp(braced,m.leftArm.xRot,.36f*lift+.61f*impact);
        m.rightArm.zRot+=.14f*braced;
        m.leftArm.zRot-=.14f*braced;
        m.jacket.copyFrom(m.body);
        m.rightSleeve.copyFrom(m.rightArm);m.leftSleeve.copyFrom(m.leftArm);
        m.rightPants.copyFrom(m.rightLeg);m.leftPants.copyFrom(m.leftLeg);
    }
    private static float smooth(float t){
        t=Mth.clamp(t,0,1);
        return t*t*(3-2*t);
    }
}
