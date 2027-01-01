package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import static dev.xgeneration.magneto.MagnetoFlightKinematics.*;

/** Magnetic lift is an owner-validated survival ability, never a grant of creative or vanilla mayfly. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoFlightController {
    private MagnetoFlightController() {}
    private static final int TIMEOUT=14, LEVEL_TWO_LOST=60, SNAPSHOT=16, SUPPORT_TICKS=12;
    private static final Map<UUID,Lease> leases=new HashMap<>();
    private static final class Lease {
        final ServerLevel world; final int id;final long birth;
        int mode,mask,remainder,forwardTicks,rank;
        boolean ownsSprint,neutralIntent;
        long input,lastStep=Long.MIN_VALUE,hover=Long.MIN_VALUE,publication;
        Vec3 command,measuredPos;
        MobEffectInstance support;
        Lease(ServerPlayer p,long now,int rank){
            world=p.serverLevel();id=p.getId();birth=input=now;this.rank=rank;command=p.getDeltaMovement();
        }
        boolean advanced(){return rank>=2;}
    }
    private static boolean current(ServerPlayer p,Lease s){return s!=null&&p.serverLevel()==s.world&&p.getId()==s.id;}
    public static int mode(ServerPlayer p){var s=leases.get(p.getUUID());return current(p,s)?s.mode:OFF;}
    public static int remaining(ServerPlayer p){
        var s=leases.get(p.getUUID());
        return !current(p,s)||s.mode==GLIDE?0:s.advanced()?-1:(int)Math.max(0,LIFE-(s.world.getGameTime()-s.birth));
    }
    private static boolean phys(ServerPlayer p){
        return p.isAlive()&&!p.isRemoved()&&!p.isCreative()&&!p.isSpectator()&&!p.isPassenger()&&!p.isVehicle()
                &&!p.isSleeping()&&!p.isFallFlying()&&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.onClimbable()
                &&!p.getAbilities().mayfly&&!p.getAbilities().flying&&!MagnetoPalladiumBoost.foreignActive(p)
                &&!dev.xgeneration.storm.StormParalysis.active(p)
                &&!dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p)
                &&!dev.xgeneration.jeangrey.JeanGreyPsychicSkills.isGravitySuppressed(p);
    }
    private static boolean registered(ServerPlayer p){return p.server!=null&&p.connection!=null
        &&p.server.getPlayerList().getPlayer(p.getUUID())==p&&MagnetoPreview.hasMagneticPower(p);}
    private static boolean blocked(ServerPlayer p){return p.containerMenu!=p.inventoryMenu||MagneticGather.bankingMovementLocked(p);}
    public static void input(ServerPlayer p,int mask){
        if(p==null||(mask&~255)!=0)return;
        var s=leases.get(p.getUUID());long now=p.level().getGameTime();
        boolean begin=(mask&128)!=0&&(mask&1)!=0;
        if(!current(p,s)){if(!begin||!registered(p)||!phys(p)||blocked(p)||p.hasEffect(MobEffects.LEVITATION)||MagneticReserve.amount(p)<=0)return;
            s=new Lease(p,now,MagnetoProgression.level(p));
            leases.put(p.getUUID(),s);
            s.command=new Vec3(s.command.x,Math.max(-.06,Math.min(.40,s.command.y)),s.command.z);
            // A fast first/second jump can reach the server before a positional lift; use a single launch impulse.
            if(p.onGround())s.command=new Vec3(s.command.x,.22,s.command.z);
            p.setDeltaMovement(s.command);p.connection.send(new ClientboundSetEntityMotionPacket(p.getId(),s.command));
            p.fallDistance=0;s.mask=mask&127;publish(p,s,RISE,now);
            return;
        }
        if(s.mode==GLIDE){
            if(!begin||!registered(p)||!phys(p)||blocked(p)||!s.advanced()&&now-s.birth>=LIFE||MagneticReserve.amount(p)<=0)return;
            // Midair re-entry never resets the original level-one deadline.
            s.command=p.getDeltaMovement();s.hover=Long.MIN_VALUE;publish(p,s,RISE,now);
        }
        // Only a real game control message may resume an existing neutral channel. Containers
        // never forward steering, even across a reordered click/release or a custom client.
        boolean bank=MagneticGather.bankingMovementLocked(p);
        if(bank||p.containerMenu!=p.inventoryMenu){
            if(s.mode!=GLIDE&&(bank||s.advanced()))neutral(p);
            return;
        }
        s.input=now;s.mask=mask&127;s.neutralIntent=false;
    }
    /** Attention/channel heartbeat: only preserves already active support; no takeoffs, steering or glide escape. */
    public static void neutral(ServerPlayer p){
        if(p==null)return;
        var s=leases.get(p.getUUID());
        if(!current(p,s)||s.mode==GLIDE)return;
        boolean bank=MagneticGather.bankingMovementLocked(p);
        if(!bank&&!s.advanced())return; // Level one cannot claim free hovering via an empty GUI heartbeat.
        long now=p.level().getGameTime();
        if(!s.advanced()&&now-s.birth>=LIFE||now-s.input>(s.advanced()?LEVEL_TWO_LOST:TIMEOUT))return;
        s.input=now;s.mask=s.forwardTicks=0;s.neutralIntent=!bank;
        if(bank)onBanking(p);
    }
    public static void stopInput(ServerPlayer p){
        var s=leases.get(p.getUUID());if(current(p,s)&&s.mode!=GLIDE)glide(p,s,p.level().getGameTime());
    }
    private static boolean canHoldBank(ServerPlayer p,Lease s) {
        if(!current(p,s)||s.mode==OFF||s.mode==GLIDE||p.onGround())return false;
        long now=s.world.getGameTime();
        return (s.advanced()||now-s.birth<LIFE)&&now-s.input<=(s.advanced()?LEVEL_TWO_LOST:TIMEOUT)
                &&registered(p)&&phys(p)&&(!p.hasEffect(MobEffects.LEVITATION)||ourSupport(p,s))
                &&MagneticGather.bankingMovementLocked(p)&&MagneticReserve.amount(p)>0;
    }
    /** Pure query for the bank's vertical movement lock. Never creates, renews, or pays a flight. */
    public static boolean bankHovering(ServerPlayer p) {
        if(p==null)return false;
        var s=leases.get(p.getUUID());
        return s!=null&&s.mode==HOVER&&canHoldBank(p,s);
    }
    /** Immediately brake an existing valid airborne lease when material is redirected to the personal reserve. */
    public static void onBanking(ServerPlayer p){
        if(p==null)return;
        var s=leases.get(p.getUUID());
        if(!canHoldBank(p,s))return;
        long now=s.world.getGameTime();
        if(s.mode!=HOVER)publish(p,s,HOVER,now); // relinquish native boost before zeroing the old thrust
        s.command=Vec3.ZERO;s.mask=s.forwardTicks=0;s.hover=now;s.measuredPos=p.position();s.neutralIntent=false;
        p.setDeltaMovement(Vec3.ZERO);
        // Deliberately leave s.input, birth and fractional cost untouched: real key packets keep the lease alive.
    }
    private static boolean movingForward(ServerPlayer p,Lease s){
        var pos=p.position();var prev=s.measuredPos;s.measuredPos=pos;
        if(prev==null)return false;
        var d=pos.subtract(prev);double h=Math.sqrt(d.horizontalDistanceSqr());
        if(h<.035||h>1.3)return false;
        var look=Vec3.directionFromRotation(0,p.getYRot());
        return d.x*look.x+d.z*look.z >= h*.70;
    }
    private static void endBoost(ServerPlayer p,Lease s){
        MagnetoPalladiumBoost.end(p);s.forwardTicks=0;
        if(s.ownsSprint&&!MagnetoPalladiumBoost.foreignActive(p))p.setSprinting(false);
        s.ownsSprint=false;
    }
    private static void publish(ServerPlayer p,Lease s,int next,long now){
        if(s.mode==BOOST&&next!=BOOST){endBoost(p,s);s.command=p.getDeltaMovement();}
        s.mode=next;s.publication=now;MagnetoFlightSync.publish(p,next,s.rank);
    }
    // Each pearl of reserve buys 20 cost units. Settle the remaining fraction exactly once when support is released.
    private static boolean charge(ServerPlayer p,Lease s){
        if(MagneticReserve.amount(p)<=0)return false;
        s.remainder+=cost(s.rank);
        if(s.remainder>=20){
            if(MagneticReserve.spend(p,1)!=1)return false;
            s.remainder-=20;
        }
        return MagneticReserve.amount(p)>0;
    }
    private static void settle(ServerPlayer p,Lease s){
        if(s.remainder>0){s.remainder=0;MagneticReserve.spend(p,1);}
    }
    // A short, real vanilla levitation lease is recognized by a survival server with flight disabled.
    // It naturally expires before renewal, avoiding a persistent effect/long-distance levitation advancement.
    // There is no packet-validator hook, allow-flight change, no-gravity flag, or replacement of another potion.
    private static boolean ourSupport(ServerPlayer p,Lease s){
        var e=p.getEffect(MobEffects.LEVITATION);
        return e!=null&&e==s.support&&e.getDuration()<=SUPPORT_TICKS&&!e.isInfiniteDuration()&&e.getAmplifier()==0
                &&!e.isAmbient()&&!e.isVisible()&&!e.showIcon();
    }
    private static boolean support(ServerPlayer p,Lease s){
        if(p.hasEffect(MobEffects.LEVITATION))return ourSupport(p,s);
        var e=new MobEffectInstance(MobEffects.LEVITATION,SUPPORT_TICKS,0,false,false,false);
        if(!p.addEffect(e))return false;
        s.support=e;
        return ourSupport(p,s);
    }
    private static void releaseSupport(ServerPlayer p,Lease s){
        if(ourSupport(p,s))p.removeEffect(MobEffects.LEVITATION);
        s.support=null;
    }
    private static void glide(ServerPlayer p,Lease s,long now){
        if(s.mode==GLIDE)return;
        settle(p,s);releaseSupport(p,s);
        publish(p,s,GLIDE,now);
        s.command=p.getDeltaMovement();s.mask=0;s.neutralIntent=false;s.hover=Long.MIN_VALUE;
    }
    private static void clear(ServerPlayer p,boolean notify){
        var s=leases.remove(p.getUUID());if(s==null)return;
        settle(p,s);releaseSupport(p,s);
        if(s.mode==BOOST)endBoost(p,s);
        if(notify&&p.connection!=null)MagnetoFlightSync.publish(p,OFF,0);
    }
    private static void tick(ServerPlayer p,Lease s,long now){
        if(s.lastStep==now)return;s.lastStep=now;
        if(!current(p,s)||!phys(p)||!registered(p)||(p.hasEffect(MobEffects.LEVITATION)&&!ourSupport(p,s))
                ||p.onGround()&&now-s.birth>=3){clear(p,true);return;}
        int rank=MagnetoProgression.level(p); boolean changedRank=rank!=s.rank;s.rank=rank; boolean a=s.advanced();
        boolean menu=p.containerMenu!=p.inventoryMenu,banking=MagneticGather.bankingMovementLocked(p);
        long silent=now-s.input;
        if(banking&&p.onGround()){clear(p,true);return;}
        if(s.mode!=GLIDE&&(!a&&(menu||s.neutralIntent&&!banking||now-s.birth>=LIFE)
                ||silent>(a?LEVEL_TWO_LOST:TIMEOUT)||!charge(p,s)))glide(p,s,now);
        boolean quiet=s.mode!=GLIDE&&(banking||a&&(menu||s.neutralIntent||silent>TIMEOUT));
        if(quiet){s.neutralIntent=!banking;s.mask=s.forwardTicks=0;}
        if(s.mode!=GLIDE){
            if(!support(p,s)){clear(p,true);return;}
            // The mapped key is authoritative for steering. A delayed vanilla SHIFT pose from a closed
            // screen must not restart descent on a fresh empty controls packet.
            boolean down=!quiet&&((s.mask&2)!=0||!a&&p.isShiftKeyDown()),rise=!quiet&&(s.mask&1)!=0;
            boolean moved=movingForward(p,s);
            boolean intent=!quiet&&a&&!p.onGround()&&!p.isUsingItem()&&!down&&(s.mask&(64|4|8))==(64|4);
            s.forwardTicks=intent&&moved?Math.min(2,s.forwardTicks+1):0;
            // Ordinary magnetic input is not vanilla sprinting; require a real forward displacement instead.
            boolean wantsBoost=intent&&(s.mode==BOOST||s.forwardTicks>=2);
            int next;
            if(banking){next=HOVER;s.hover=now;} // Both levels hold their current Y; the level-one deadline never changes.
            else if(wantsBoost&&MagnetoPalladiumBoost.begin(p,s.rank)){
                if(!p.isSprinting()){p.setSprinting(true);s.ownsSprint=true;}
                next=BOOST;s.hover=Long.MIN_VALUE;
            }else if(down){next=DESCEND;s.hover=Long.MIN_VALUE;}
            else if(rise){next=RISE;s.hover=Long.MIN_VALUE;}
            else{
                if(s.hover==Long.MIN_VALUE)s.hover=now;
                next=releasedMode(a,now-s.hover);
            }
            if(s.mode!=next||changedRank)publish(p,s,next,now);
        }
        if(s.mode!=BOOST){
            int keys=s.mode==GLIDE?(p.isShiftKeyDown()?2:0):s.mask|(!a&&p.isShiftKeyDown()?2:0);
            s.command=quiet?Vec3.ZERO:step(s.command,p.getYRot(),keys,s.mode,s.rank);
            if(banking)s.command=new Vec3(0,Math.min(0,s.command.y),0);
            p.setDeltaMovement(s.command);
        }
        p.fallDistance=0;
        if(changedRank&&s.mode==GLIDE||now-s.publication>=SNAPSHOT)publish(p,s,s.mode,now);
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||leases.isEmpty())return;
        for(var id:List.copyOf(leases.keySet())){
            var s=leases.get(id);if(s==null||s.world.getServer()!=e.getServer())continue;
            var p=e.getServer().getPlayerList().getPlayer(id);
            if(p==null){leases.remove(id);continue;}
            tick(p,s,s.world.getGameTime());
        }
    }
    @SubscribeEvent public static void watch(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer viewer&&e.getTarget() instanceof ServerPlayer p){
            var s=leases.get(p.getUUID());
            if(current(p,s))MagnetoFlightSync.sendTo(viewer,p,s.mode,s.rank);
        }
    }
    @SubscribeEvent public static void death(LivingDeathEvent e){if(e.getEntity() instanceof ServerPlayer p)clear(p,true);}
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p)clear(p,false);}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p)clear(p,true);}
    @SubscribeEvent public static void stop(ServerStoppingEvent e){
        for(var p:e.getServer().getPlayerList().getPlayers())clear(p,false);
    }
}
