package dev.xgeneration.magneto.client;

import dev.xgeneration.magneto.MagnetoPhotonFxSync;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;

/** Offsets the one vanilla rendered projectile, never its entity position or server/hit state. */
public final class MagnetoReturnRender {
    private static final Map<Integer,Lane> LANES=new HashMap<>();
    private static WeakReference<ClientLevel> world=new WeakReference<>(null);
    private static final class Lane{
        final Vec3 start,slot;
        final double birth;
        UUID identity;
        boolean berthed;
        Lane(Vec3 start,Vec3 slot,double birth){this.start=start;this.slot=slot;this.birth=birth;}
    }
    private MagnetoReturnRender(){}
    static void remember(ClientLevel level,List<MagnetoPhotonFxSync.Cue> cues){
        if(world.get()!=level){LANES.clear();world=new WeakReference<>(level);}
        double now=level.getGameTime()+(double)Mth.clamp(Minecraft.getInstance().getFrameTime(),0,1);
        LANES.values().removeIf(x->now-x.birth>7||now<x.birth-1);
        for(var cue:cues){
            if(LANES.size()>=96&&!LANES.containsKey(cue.id()))break;
            var f=new Lane(cue.a(),cue.b(),now);
            var present=level.getEntity(cue.id());
            if(present!=null&&!(present instanceof Projectile))continue;
            if(present!=null)f.identity=present.getUUID();
            LANES.put(cue.id(),f);
        }
    }

    static boolean has(Projectile item){
        return item.level()==world.get() && LANES.containsKey(item.getId());
    }
    static void forget(int id,UUID identity){
        Lane f=LANES.get(id);
        if(f!=null&&(f.identity==null||f.identity.equals(identity)))LANES.remove(id);
    }
    public static Vec3 offset(Projectile item,float partial){
        Vec3 raw=MagnetoHeldClient.vanillaPosition(item,partial);
        return display(item,partial,raw,MagnetoHeldClient.position(item,partial)).subtract(raw);
    }

    static Vec3 display(Projectile item,float partial,Vec3 raw,Vec3 held){
        Vec3 fallback=held==null?raw:held;
        if(!has(item))return fallback;
        Lane f=LANES.get(item.getId());
        double age=item.level().getGameTime()+(double)Mth.clamp(partial,0,1)-f.birth;
        boolean near=item.distanceToSqr(f.slot)<2.25;
        boolean moving=item.getDeltaMovement().lengthSqr()>.055;
        if((f.identity!=null&&!f.identity.equals(item.getUUID()))||age>=5.35||age< -1||item.isRemoved()
                ||held==null&&f.berthed&&(moving||!near)){
            LANES.remove(item.getId());return fallback;
        }
        if(held==null&&moving)return raw;
        f.identity=item.getUUID();
        if(near||held!=null)f.berthed=true;
        double t=Mth.clamp(age/5.35,0,1),ease=t*t*(3-2*t);
        Vec3 end=held!=null?held:near?f.slot.lerp(raw,ease):f.slot;
        return f.start.lerp(end,ease);
    }
}
