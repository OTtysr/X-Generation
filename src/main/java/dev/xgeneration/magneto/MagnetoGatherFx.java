package dev.xgeneration.magneto;

import java.util.Map;
import java.util.UUID;
import dev.xgeneration.magneto.MagnetoPhotonFxSync.FlightCue;
import dev.xgeneration.magneto.MagnetoPhotonFxSync.FlightKind;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Presentation only: the controller determines which sources drain and where the discharge hits. */
public final class MagnetoGatherFx {
    private static final Vec3 UP = new Vec3(0,1,0);
    private static final Map<ServerPlayer,Display> ACTIVE = new WeakHashMap<>();

    private static long formationSerial;
    private static final class Display {
        long formation;
        long feedTick = Long.MIN_VALUE, pullTick = Long.MIN_VALUE, endTick = Long.MIN_VALUE, orbTick = Long.MIN_VALUE, naturalTick = Long.MIN_VALUE;
        int mass, capacity, pullsInPulse, endsInPulse, shieldPeak;
        ServerLevel orbLevel;
        MagnetoGatherOrbSync.Form form;
    }

    // Kept apart from the orb display cache: switching between storing and direct charging
    // may clear/rebuild that display and must not reset the sound throttle.
    private static final Map<ServerPlayer,BankAudio> BANK_AUDIO = new WeakHashMap<>();
    private static final class BankAudio {
        ServerLevel world;
        long formed = Long.MIN_VALUE, injected = Long.MIN_VALUE;
    }

    private MagnetoGatherFx() {}

    private static BankAudio bankAudio(ServerPlayer actor) {
        BankAudio state=BANK_AUDIO.computeIfAbsent(actor,ignored->new BankAudio());
        if(state.world!=actor.serverLevel()) {
            state.world=actor.serverLevel(); state.formed=Long.MIN_VALUE; state.injected=Long.MIN_VALUE;
        }
        return state;
    }
    /** Actual first material makes a single metallic snap; merely pressing either key is silent. */
    public static void formFromBank(ServerPlayer actor) {
        var stamp=bankAudio(actor);
        long now=actor.serverLevel().getGameTime();
        if(stamp.formed!=Long.MIN_VALUE && now-stamp.formed<6) return;
        stamp.formed=now; stamp.injected=now;
        Vec3 hand=palm(actor,1);
        actor.serverLevel().playSound(null,hand.x,hand.y,hand.z,SoundEvents.ARMOR_EQUIP_IRON,
                SoundSource.PLAYERS,.34f,1.24f);
    }
    /** A quieter, higher tone marks reserve -> orb transfer, never source -> reserve absorption. */
    public static void injectBank(ServerPlayer actor,int amount) {
        if(amount<=0) return;
        var stamp=bankAudio(actor);
        long now=actor.serverLevel().getGameTime();
        if(stamp.injected!=Long.MIN_VALUE && now-stamp.injected<16) return;
        stamp.injected=now;
        Vec3 hand=palm(actor,1);
        actor.serverLevel().playSound(null,hand.x,hand.y,hand.z,SoundEvents.AMETHYST_BLOCK_HIT,
                SoundSource.PLAYERS,.15f+.015f*Math.min(amount,3),1.10f+.07f*Math.min(amount,3));
    }

    /** Use the actual source block sprite rather than tinting every fragment iron-grey. */
    public static void pullBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,int remaining,int maximum) {
        pullBlock(level,caster,pos,state,remaining,maximum,currentOrbTarget(caster));
    }
    public static void pullBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,int remaining,int maximum,boolean toOrb) {
        pullBlock(level,caster,pos,state,remaining,maximum,toOrb,0);
    }
    public static void pullBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,int remaining,int maximum,boolean toOrb,int paidWeight) {
        if (pos==null || state==null || state.isAir()) return;
        Vec3 source=Vec3.atCenterOf(pos);
        float budget=allowPull(level,caster,source,remaining<=0);
        if (budget<=0) return;
        pullVisible(level,caster,source,Block.getId(state),remaining,maximum,false,toOrb,paidWeight);
    }

    /** A tiny passive trace has its own low-priority visual budget and is intentionally silent. */
    public static void pullNaturalBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,
                                        int remaining,int maximum) {
        pullNaturalBlock(level,caster,pos,state,remaining,maximum,currentOrbTarget(caster));
    }
    public static void pullNaturalBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,int remaining,int maximum,boolean toOrb) {
        pullNaturalBlock(level,caster,pos,state,remaining,maximum,toOrb,0);
    }
    public static void pullNaturalBlock(ServerLevel level,ServerPlayer caster,BlockPos pos,BlockState state,int remaining,int maximum,boolean toOrb,int paidWeight) {
        if(level!=caster.serverLevel()||pos==null||state==null||state.isAir()||maximum<=0) return;
        Vec3 source=Vec3.atCenterOf(pos);
        if(source.distanceToSqr(caster.position())>32*32) return;
        long now=level.getGameTime();
        Display display=ACTIVE.computeIfAbsent(caster,p -> new Display());
        if(display.naturalTick==now) return;
        display.naturalTick=now;
        float fraction=Mth.clamp(remaining/(float)maximum,0,1);
        MagnetoPhotonFxSync.pullNatural(level,source,collectPoint(caster,1,toOrb),Block.getId(state),caster.getId(),fraction,toOrb,paidWeight);
    }

    /** A visual copy of the actual item model, never a spawned item or a transfer to inventory. */
    public static void pullItem(ServerLevel level,ServerPlayer caster,Vec3 source,ItemStack stack,int remaining,int maximum) {
        pullItem(level,caster,source,stack,remaining,maximum,currentOrbTarget(caster));
    }
    public static void pullItem(ServerLevel level,ServerPlayer caster,Vec3 source,ItemStack stack,int remaining,int maximum,boolean toOrb) {
        if (stack==null || stack.isEmpty()) return;
        float budget=allowPull(level,caster,source,remaining<=0);
        if (budget<=0) return;
        pullVisible(level,caster,source,BuiltInRegistries.ITEM.getId(stack.getItem()),remaining,maximum,true,toOrb,0);
    }

    private static float allowPull(ServerLevel level,ServerPlayer caster,Vec3 source,boolean end) {
        if (level!=caster.serverLevel() || !finite(source) || source.distanceToSqr(caster.position())>32*32) return 0;
        long tick=level.getGameTime();
        Display d=ACTIVE.computeIfAbsent(caster,p -> new Display());
        long previous=end?d.endTick:d.pullTick;
        if (tick==previous) {
            int used=end?d.endsInPulse++:d.pullsInPulse++;
            return used<2?.64f:0;
        }
        if (previous!=Long.MIN_VALUE && tick>previous && tick-previous<3) return 0;
        if (end){d.endTick=tick;d.endsInPulse=1;}
        else {d.pullTick=tick;d.pullsInPulse=1;}
        return 1;
    }
    private static void pullVisible(ServerLevel level,ServerPlayer caster,Vec3 source,int material,
                                    int remaining,int maximum,boolean item,boolean toOrb,int paidWeight) {
        if (maximum <= 0 || material < 0) return;
        Vec3 hand = collectPoint(caster,1,toOrb);
        int retained = item ? 0 : 1;
        float fraction = Mth.clamp((remaining-retained)/(float)Math.max(1,maximum-retained),0f,1f);
        // The Photon client moves solid-block particles outside the visible face.
        // Keep the original server sound position/rhythm independent of the effect backend.
        MagnetoPhotonFxSync.pull(level,source,hand,material,caster.getId(),fraction,item,toOrb,paidWeight);
        Vec3 audio = source;
        if (!item) {
            Vec3 path = hand.subtract(source);
            double length = path.length();
            Vec3 axis = length>.04 ? path.scale(1/length) : UP;
            double major = Math.max(Math.abs(axis.x),Math.max(Math.abs(axis.y),Math.abs(axis.z)));
            audio = source.add(axis.scale(Math.min(.5/major+.055,length*.72)));
        }
        if (remaining<=0) {
            level.playSound(null,audio.x,audio.y,audio.z,SoundEvents.CHAIN_HIT,SoundSource.PLAYERS,item?.33f:.24f,item?1.16f:.74f);
        } else if (level.getGameTime()%9==0) {
            level.playSound(null,audio.x,audio.y,audio.z,SoundEvents.CHAIN_HIT,SoundSource.PLAYERS,item?.30f:.26f,1.13f);
        }
    }

    /** A single cosmetic fusion cue on successful arrival; normal entity tracking shows the actual flight. */
    public static void arriveItem(ServerLevel level, ServerPlayer caster, Vec3 orbCenter, ItemStack paid) {
        arriveItem(level,caster,orbCenter,paid,currentOrbTarget(caster));
    }
    public static void arriveItem(ServerLevel level,ServerPlayer caster,Vec3 orbCenter,ItemStack paid,boolean toOrb) {
        arriveItem(level,caster,orbCenter,paid,toOrb,orbCenter,0);
    }
    public static void arriveItem(ServerLevel level,ServerPlayer caster,Vec3 orbCenter,ItemStack paid,boolean toOrb,Vec3 originalCenter,int paidWeight) {
        if (paid == null || paid.isEmpty() || allowPull(level,caster,orbCenter,true)<=0) return;
        // A zero ITEM_PULL cue is an arrival, not a substitute flying sprite or another entity.
        // The existing arrival particle is still at b; a additionally identifies the original paid item's center.
        MagnetoPhotonFxSync.pull(level,paidWeight>0?originalCenter:orbCenter,orbCenter,BuiltInRegistries.ITEM.getId(paid.getItem()),caster.getId(),0,true,toOrb,paidWeight);
        level.playSound(null,orbCenter.x,orbCenter.y,orbCenter.z,SoundEvents.CHAIN_HIT,SoundSource.PLAYERS,.28f,1.45f);
    }

    /** Positive capacity denotes a live gathering pose, including before the first metal arrives. */
    public static void orb(ServerPlayer caster,int mass,int capacity) {
        orb(caster,mass,capacity,mass>0?MagnetoGatherOrbSync.Form.ORB_GATHERING:MagnetoGatherOrbSync.Form.GATHERING);
    }

    public static void orb(ServerPlayer caster,int mass,int capacity,MagnetoGatherOrbSync.Form form) {
        if (form==null || caster.connection==null) return;
        if (form==MagnetoGatherOrbSync.Form.CLEAR) { clear(caster); return; }
        if (capacity<=0 || capacity>4096 || (mass<=0 && !form.emptyAllowed()) || (mass!=0 && form==MagnetoGatherOrbSync.Form.GATHERING)) return;
        int charge=Mth.clamp(mass,0,capacity);
        long tick=caster.serverLevel().getGameTime();
        Display d=ACTIVE.computeIfAbsent(caster,p -> new Display());
        if (d.orbLevel==caster.serverLevel() && d.form==form && d.capacity>0 && d.orbTick!=Long.MIN_VALUE) {
            long since=tick-d.orbTick;
            // Shield wear comes directly from paid hits: forward the first change each
            // tick instead of delaying damage feedback like passive gathering updates.
            int minimum=form==MagnetoGatherOrbSync.Form.SHIELD?1:3;
            if (since>=0 && (since<minimum || (since<8 && charge==d.mass && capacity==d.capacity))) return;
        }
        if(d.orbLevel!=caster.serverLevel() || d.form!=form)MagnetoReserveSync.flushTransition(caster);
        if(d.orbLevel!=caster.serverLevel()) d.shieldPeak=0;
        if(form==MagnetoGatherOrbSync.Form.SHIELD) d.shieldPeak=Math.min(capacity,Math.max(charge,d.shieldPeak));
        d.orbTick=tick;
        d.orbLevel=caster.serverLevel();
        if(form==MagnetoGatherOrbSync.Form.SPIKES && d.form!=form){
            // The same seed is sent to late trackers and survives each keepalive; never roll per frame.
            d.formation=++formationSerial ^ (tick*0x9e3779b97f4a7c15L);
            if(d.formation==0)d.formation=++formationSerial;
        }
        d.form=form;
        d.mass=charge;
        d.capacity=capacity;
        MagnetoGatherOrbSync.publish(caster,charge,capacity,form,form==MagnetoGatherOrbSync.Form.SHIELD?d.shieldPeak:0);
    }

    public static long spikeSeed(ServerPlayer caster) {
        Display d=ACTIVE.get(caster);
        return d!=null&&d.orbLevel==caster.serverLevel()&&d.form==MagnetoGatherOrbSync.Form.SPIKES?d.formation:0;
    }

    static boolean hasDisplay(ServerPlayer caster) {
        Display d=ACTIVE.get(caster);
        return d!=null && d.capacity>0;
    }

    static void sendCurrent(ServerPlayer viewer,ServerPlayer caster) {
        Display d=ACTIVE.get(caster);
        if (d!=null && caster.isAlive() && d.orbLevel==caster.serverLevel() && d.form!=null && d.capacity>0) {
            long age=d.orbLevel.getGameTime()-d.orbTick;
            if(age>=0 && age<25)
                MagnetoGatherOrbSync.sendTo(viewer,caster,d.mass,d.capacity,d.form,
                    d.form==MagnetoGatherOrbSync.Form.SHIELD?d.shieldPeak:0);
        }
    }
    /** One brief silver-violet pulse. End accounts for the authoritative block/entity trace, not camera movement. */
    public static void burst(ServerLevel level,ServerPlayer caster,Vec3 origin,Vec3 end,int points,boolean hit) {
        if (points<=0 || !finite(origin) || !finite(end) || level!=caster.serverLevel()) return;
        Vec3 hand=palm(caster,1,false);
        Vec3 v=end.subtract(origin);
        Vec3 forward=v.lengthSqr()>.001?v.normalize():caster.getLookAngle();
        Vec3 target=v.lengthSqr()>32*32?origin.add(forward.scale(32)):end;
        double force=Mth.clamp(points/300.0,0,1);
        MagnetoPhotonFxSync.burst(level,hand,target,(float)force,hit);
        MagnetoImpactAudio.launch(level,hand,(float)force);
        clear(caster);
    }

    /** The same captured sphere leaves the last held center. No hit is shown or applied here. */
    public static void launch(ServerLevel level,ServerPlayer caster,int shotId,Vec3 start,int mass,int capacity) {
        if (level != caster.serverLevel()) return;
        var cue = new FlightCue(FlightKind.LAUNCH,shotId,caster.getId(),caster.getUUID(),start,start,Vec3.ZERO,
            mass,capacity,false,false);
        if (!cue.valid()) return;
        MagnetoPhotonFxSync.flight(level,cue);
        float force = Mth.clamp(mass/(float)capacity,0,1);
        MagnetoImpactAudio.launch(level,start,force);
        clear(caster);
    }

    public static void flightStep(ServerLevel level,int casterId,UUID caster,int shotId,Vec3 previous,Vec3 current,
                                  int mass,int capacity) {
        MagnetoPhotonFxSync.flight(level,new FlightCue(FlightKind.STEP,shotId,casterId,caster,previous,current,
            Vec3.ZERO,mass,capacity,false,false));
    }

    /** Exact terminal position from the server sweep. Range expiry has no contact sound. */
    public static void impact(ServerLevel level,int casterId,UUID caster,int shotId,Vec3 previous,Vec3 exactPos,
                              Vec3 incoming,int mass,int capacity,boolean contact,boolean paidHit,MagnetoImpactSurface surface) {
        if (!finite(incoming) || incoming.lengthSqr() < .0001) return;
        var cue = new FlightCue(FlightKind.IMPACT,shotId,casterId,caster,previous,exactPos,incoming.normalize(),
            mass,capacity,contact,paidHit,surface);
        if (!cue.valid()) return;
        MagnetoPhotonFxSync.flight(level,cue);
        if (!contact) return;
        MagnetoImpactAudio.impact(level,exactPos,mass/(float)capacity,paidHit,surface);
    }

    /** Dismisses only this ball, even when its owner disconnected or changed dimensions. */
    public static void cancelFlight(ServerLevel level,int casterId,UUID caster,int shotId,Vec3 lastPos,
                                    int mass,int capacity) {
        MagnetoPhotonFxSync.flight(level,new FlightCue(FlightKind.CANCEL,shotId,casterId,caster,lastPos,lastPos,
            Vec3.ZERO,mass,capacity,false,false));
    }

    public static void clear(ServerPlayer caster) {
        Display d=ACTIVE.remove(caster);
        if (d!=null && d.capacity>0) {
            MagnetoReserveSync.flushTransition(caster);
            MagnetoGatherOrbSync.publish(caster,0,0,MagnetoGatherOrbSync.Form.CLEAR,0);
        }
    }

    private static boolean currentOrbTarget(ServerPlayer caster) {
        Display d=ACTIVE.get(caster);
        return d!=null && d.form==MagnetoGatherOrbSync.Form.ORB_GATHERING;
    }

    /** Only invoked by the authoritative journal after real reserve was moved into the orb. */
    public static void bankFeed(ServerPlayer caster,int paid) {
        if(paid<1||!caster.isAlive())return;
        var level=caster.serverLevel();
        var display=ACTIVE.computeIfAbsent(caster,k->new Display());
        long now=level.getGameTime();
        if(display.feedTick!=Long.MIN_VALUE && now>=display.feedTick && now-display.feedTick<4)return;
        display.feedTick=now;
        MagnetoPhotonFxSync.bankFeed(level,collectPoint(caster,1,false),palm(caster,1),caster.getId(),paid);
    }

    /** Authoritative destination for the real attracted item and its cosmetic traces. */
    public static Vec3 collectPoint(LivingEntity actor,float partial,boolean toOrb) {
        if(toOrb)return palm(actor,partial);
        float yaw=actor.getViewYRot(partial)*Mth.DEG_TO_RAD;
        return actor.getEyePosition(partial).add(-.31*Mth.sin(yaw),-.50,.31*Mth.cos(yaw));
    }

    /** Shared by the client mesh and server FX so both converge on the same hand in either camera mode. */
    public static Vec3 palm(LivingEntity caster,float partialTick) {
        return palm(caster,partialTick,true);
    }

    private static Vec3 palm(LivingEntity caster,float partialTick,boolean gatherCenter) {
        float yaw=caster.getViewYRot(partialTick)*Mth.DEG_TO_RAD;
        Vec3 right=new Vec3(-Mth.cos(yaw),0,-Mth.sin(yaw));
        Vec3 forward=caster.getViewVector(partialTick);
        int arm=caster.getMainArm()==HumanoidArm.RIGHT?1:-1;
        Vec3 shoulderLine=caster.getEyePosition(partialTick).add(right.scale(.48*arm));
        if(!gatherCenter)return shoulderLine.add(forward.scale(.70)).add(0,-.34,0);
        // The animated arm tracks only part of vertical aim; its orb never travels into the floor
        // or over the head at steep pitch. Real flying items use this nominal, server-owned center.
        Vec3 horizontal=new Vec3(-Mth.sin(yaw),0,Mth.cos(yaw));
        return shoulderLine.add(horizontal.scale(.73))
            .add(0,-.36+.105*forward.y,0);
    }
    private static boolean finite(Vec3 p) {
        return p!=null&&Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);
    }
}
