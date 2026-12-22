package dev.xgeneration.magneto.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoFlightSync;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Visual-only, paid-source steering. No local scans, client-authoritative inputs or pose writes. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoBankSourceAim {
    private static final int SOURCE_TICKS=12, RETIRE_TICKS=22, MAX_EVENTS=32, MAX_CASTERS=256;
    private static final Map<UUID,Track> TRACKS=new HashMap<>();
    private static WeakReference<ClientLevel> scene=new WeakReference<>(null);

    /** Anatomical left/right, up positive, down negative. Zero means use the default open-handed pose. */
    public record Aim(float left,float right) {
        public float amount(HumanoidArm side){return side==HumanoidArm.LEFT?left:right;}
    }
    private static final Aim REST=new Aim(0,0);
    record Pulse(Vec3 at,int paid,long tick) {}
    private static final class Track {
        final int entityId;
        final ArrayDeque<Pulse> pulses=new ArrayDeque<>();
        Aim previous=REST,current=REST;
        long latest,stepped=Long.MIN_VALUE;
        Track(int id){entityId=id;}
    }
    private MagnetoBankSourceAim(){}

    private static void world(ClientLevel level) {
        if(scene.get()!=level || level==null&&!TRACKS.isEmpty()) {
            TRACKS.clear();scene=new WeakReference<>(level);
        }
    }
    private static boolean live(ClientLevel level,Player p) {
        return level!=null && p!=null && p.level()==level && p.isAlive() && !p.isRemoved()
            && level.getEntity(p.getId())==p;
    }
    private static boolean airborneBank(Player p) {
        Form f=MagnetoGatherOrbClient.form(p);
        if(f!=Form.GATHERING && f!=Form.BANK_WITH_ORB)return false;
        int mode=MagnetoFlightSync.clientMode(p);
        return mode==1 || mode==2 || mode==3 || mode==5;
    }

    /** Called on the client thread only for an authoritative world-source -> airborne personal reserve receipt. */
    public static void paid(Player actor,Vec3 source,int paidMass) {
        var level=Minecraft.getInstance().level;world(level);
        if(!live(level,actor) || source==null || paidMass<=0 || !Double.isFinite(source.lengthSqr())
            || source.distanceToSqr(actor.position())>16*16)return;
        long now=level.getGameTime();
        UUID id=actor.getUUID();Track t=TRACKS.get(id);
        if(t==null || t.entityId!=actor.getId() || now<t.latest) {
            if(t==null && TRACKS.size()>=MAX_CASTERS)return;
            t=new Track(actor.getId());TRACKS.put(id,t);
        }
        if(t.pulses.size()>=MAX_EVENTS)t.pulses.removeFirst();
        t.pulses.addLast(new Pulse(source,Math.min(127,paidMass),now));t.latest=now;
    }

    /** One source -> one visual sand stream; soft center influences both arms, but the stream needs one endpoint. */
    public static HumanoidArm sourceHand(Player actor,Vec3 source) {
        if(actor==null||source==null)return HumanoidArm.RIGHT;
        double side=sideOffset(source.x-actor.getX(),source.z-actor.getZ(),actor.yBodyRot);
        if(Math.abs(side)>.04)return side>0?HumanoidArm.LEFT:HumanoidArm.RIGHT;
        int hash=31*(31*Mth.floor(source.x)+Mth.floor(source.y))+Mth.floor(source.z);
        return (hash&1)==0?HumanoidArm.LEFT:HumanoidArm.RIGHT;
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();var level=mc.level;world(level);
        if(level==null||mc.isPaused()||TRACKS.isEmpty())return;
        long now=level.getGameTime();
        TRACKS.entrySet().removeIf(entry->{
            Track t=entry.getValue();var entity=level.getEntity(t.entityId);
            if(!(entity instanceof Player actor)||!live(level,actor)||!entry.getKey().equals(actor.getUUID())
                || now<t.latest||now-t.latest>RETIRE_TICKS)return true;
            // The paid cue can reach a tracker just before its form snapshot. Do not pose until both agree.
            if(!airborneBank(actor))return now-t.latest>1 || t.stepped!=Long.MIN_VALUE;
            if(t.stepped!=now){
                t.stepped=now;
                while(!t.pulses.isEmpty() && now-t.pulses.peekFirst().tick>=SOURCE_TICKS)t.pulses.removeFirst();
                double shoulderY=actor.getEyeY()-.24;
                t.previous=t.current;
                Aim target=target(t.pulses,now,actor.getX(),shoulderY,actor.getZ(),actor.yBodyRot);
                t.current=new Aim(slew(t.current.left,target.left),slew(t.current.right,target.right));
            }
            return false;
        });
    }

    /** Idempotent per-frame query: the same value drives local hands, remote models and both particle endpoints. */
    public static Aim sample(Player actor,float partialTick) {
        var level=Minecraft.getInstance().level;
        if(scene.get()!=level || !live(level,actor) || !airborneBank(actor))return REST;
        Track t=TRACKS.get(actor.getUUID());
        if(t==null || t.entityId!=actor.getId() || level.getGameTime()-t.latest>RETIRE_TICKS)return REST;
        float f=Mth.clamp(partialTick,0f,1f);
        return new Aim(Mth.lerp(f,t.previous.left,t.current.left),Mth.lerp(f,t.previous.right,t.current.right));
    }

    /** At yaw=0 (+Z forward), +X is the actor's physical left. Pitch never changes anatomical sides. */
    static double sideOffset(double dx,double dz,float yaw) {
        double radians=Math.toRadians(yaw);
        return dx*Math.cos(radians)+dz*Math.sin(radians);
    }
    static Aim target(Iterable<Pulse> pulses,long now,double x,double shoulderY,double z,float yaw) {
        double ls=0,rs=0,lw=0,rw=0,sum=0;
        long newest=SOURCE_TICKS;
        for(Pulse pulse:pulses) {
            long age=now-pulse.tick;
            if(age<0||age>=SOURCE_TICKS||pulse.paid<=0)continue;
            double dx=pulse.at.x-x,dz=pulse.at.z-z,dy=pulse.at.y-shoulderY;
            double horiz=Math.hypot(dx,dz);
            double pitch=Math.atan2(dy,Math.max(.7,horiz))/Math.toRadians(53);
            pitch=Mth.clamp(pitch,-1d,1d);
            // Smooth, scale-aware center band. A lateral source does not steal the unrelated arm.
            double side=sideOffset(dx,dz,yaw)/(.36+.12*horiz);
            double l=Mth.clamp(.5+.5*side,0d,1d);l=l*l*(3-2*l);
            double weight=pulse.paid*(SOURCE_TICKS-age)/(double)SOURCE_TICKS;
            double wl=weight*l,wr=weight*(1-l);
            ls+=wl*pitch;rs+=wr*pitch;lw+=wl;rw+=wr;sum+=weight;newest=Math.min(newest,age);
        }
        if(sum<=0)return REST;
        // No pulse chatter at the regular four-tick cadence. An offside hand tapers to rest across the midline.
        double freshness=Mth.clamp((SOURCE_TICKS-newest)/8d,0d,1d);
        return new Aim((float)(freshness*ls/Math.max(lw,sum*.30)),(float)(freshness*rs/Math.max(rw,sum*.30)));
    }
    static float slew(float current,float target) {
        float next=current+Mth.clamp((target-current)*.40f,-.24f,.24f);
        return Math.abs(next-target)<.003f?target:next;
    }
}
