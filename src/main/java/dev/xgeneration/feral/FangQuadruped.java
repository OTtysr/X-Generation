package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import dev.xgeneration.storm.StormParalysis;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

/** Opt-in Fang ground gait. Client key intent is a short lease, not a motion or
 * velocity packet. The authoritative modifier affects ordinary vanilla travel only. */
public final class FangQuadruped {
    public static final int LEASE_TICKS=12, REFRESH_TICKS=4;
    public static final int AIRBORNE=1, LANDING=2, LAND_TICKS=6, MAX_AIR_TICKS=80;
    private static final int ARM_TICKS=4;
    private static final double HIGH_JUMP=.51, FORWARD_BOUND=.80, SIDE_LIMIT=.20;
    public static final double EXTRA_SPEED=.30, SPEED_FACTOR=1.30*(1.0+EXTRA_SPEED);
    private static final int HEARTBEAT=8;
    private static final AttributeModifier BOOST=new AttributeModifier(
        UUID.fromString("f6ae95a6-c88f-4d02-8c45-13ec5551701b"),
        "Fang quadrupedal run", EXTRA_SPEED, AttributeModifier.Operation.MULTIPLY_TOTAL);
    private static final Map<ServerPlayer,Lease> ACTIVE=new WeakHashMap<>();
    private static final Map<ServerPlayer,JumpArm> ARMED=new WeakHashMap<>();
    private static final Map<ServerPlayer,Flight> FLIGHTS=new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("fang_quadruped"),()->"2","2"::equals,"2"::equals);

    private FangQuadruped(){}

    private static final class Lease {
        final ServerLevel world;
        long until,lastBroadcast,forwardAt=Long.MIN_VALUE;
        double x,z;
        int contraryTicks;
        Lease(ServerPlayer player,long now){
            world=player.serverLevel();
            until=now+LEASE_TICKS;
            lastBroadcast=now;
            x=player.getX();
            z=player.getZ();
        }
    }

    // The marker is merely an intent recorded while actually running on the ground.
    // No client packet can launch or apply a velocity. Only the native jump edge can consume it.
    private record JumpArm(Lease lease,ServerLevel world,long accepted,long until,double x,double y,double z) {}

    private static final class Flight {
        final ServerLevel world;
        final long launch;
        long phaseStart,lastBroadcast;
        int phase=AIRBORNE;
        boolean seenAir;
        Flight(ServerPlayer p,long now){
            world=p.serverLevel();
            launch=phaseStart=lastBroadcast=now;
        }
    }

    static void register(){
        CHANNEL.registerMessage(0, Intent.class, Intent::encode, Intent::decode, Intent::receive,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, State.class, State::encode, State::decode, State::receive,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, JumpIntent.class, JumpIntent::encode, JumpIntent::decode, JumpIntent::receive,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(3, FlightState.class, FlightState::encode, FlightState::decode, FlightState::receive,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FangQuadruped::tick);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,FangQuadruped::jump);
        MinecraftForge.EVENT_BUS.addListener(FangQuadruped::tracking);
        MinecraftForge.EVENT_BUS.addListener(FangQuadruped::logout);
        MinecraftForge.EVENT_BUS.addListener(FangQuadruped::dimension);
        MinecraftForge.EVENT_BUS.addListener(FangQuadruped::clonePlayer);
    }

    /** Pure physical/power gate shared by client input and authority.
     * Raw W, sprint and sneak keys are not independently visible to the server. */
    public static boolean eligible(Player p){
        if(p==null || p.isRemoved() || !p.isAlive() || p.isSpectator() || p.isSleeping()
            || !p.onGround() || p.horizontalCollision && !p.minorHorizontalCollision || p.isPassenger()
            || p.isInWaterOrBubble() || p.isSwimming() || p.isInLava()
            || p.onClimbable() || p.getAbilities().flying || p.isFallFlying() || p.isVisuallyCrawling()
            || p.isUsingItem() || !p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty()
            || FeralDowned.isDown(p) || StormParalysis.active(p)
            || p.hasEffect(MobEffects.BLINDNESS) || p.getFoodData().getFoodLevel()<=6 && !p.getAbilities().mayfly)return false;
        // This is the actual enabled rend/claw state, not a key press or a lingering
        // cosmetic extension. No attack cooldown or mastery gate is involved.
        return FangCombat.canSlash(p);
    }

    private static boolean valid(ServerPlayer p){
        return eligible(p) && p.isShiftKeyDown() && p.containerMenu==p.inventoryMenu
            && !FeralClimb.gripping(p) && !FeralPounce.active(p) && !FeralSpin.active(p);
    }

    public static boolean active(ServerPlayer p){
        if(p==null)return false;
        var state=ACTIVE.get(p);
        return state!=null && state.world==p.serverLevel() && p.serverLevel().getGameTime()<state.until && valid(p);
    }

    /** Native movement sample: actual displacement, not the sprint-jump impulse. */
    public static boolean forwardTravel(double dx,double dz,float yaw){
        double d2=dx*dx+dz*dz;
        if(!Double.isFinite(d2) || d2<.0016 || d2>4.0 || !Float.isFinite(yaw))return false;
        double angle=Math.toRadians(yaw);
        return (dx*-Math.sin(angle)+dz*Math.cos(angle))/Math.sqrt(d2)>=.10;
    }

    /** Vanilla .42 yields ~1.25 blocks; .51 gives ~1.77 with ordinary gravity/drag.
     * Preserve any stronger existing jump effect rather than stacking another increment. */
    public static double jumpVelocity(double vanillaY){
        return Double.isFinite(vanillaY) && vanillaY>0 ? Math.max(vanillaY,HIGH_JUMP) : vanillaY;
    }

    /** Native feline bound: one forward-directed launch, preserving the stronger
     * original movement of other effects rather than stacking a fixed boost.
     * Both local prediction and the server's verified grounded edge use this same
     * function. This is not the separate aimed pounce, and has no midair thrust. */
    public static Vec3 leapVelocity(Vec3 nativeVelocity,float yaw){
        if(nativeVelocity==null || !Float.isFinite(yaw) || !Double.isFinite(nativeVelocity.x)
            || !Double.isFinite(nativeVelocity.y) || !Double.isFinite(nativeVelocity.z)
            || nativeVelocity.y<=0)return nativeVelocity;
        double angle=Math.toRadians(yaw);
        double fx=-Math.sin(angle),fz=Math.cos(angle);
        double rx=Math.cos(angle),rz=Math.sin(angle);
        double forward=nativeVelocity.x*fx+nativeVelocity.z*fz;
        double side=nativeVelocity.x*rx+nativeVelocity.z*rz;
        double speed=Math.hypot(nativeVelocity.x,nativeVelocity.z);
        double y=jumpVelocity(nativeVelocity.y);
        // A normal sprint-jump already contributes its own .2 impulse. Raise the
        // forward component to the target instead of adding another fixed impulse.
        // Keep stronger native/external knockback velocities untouched.
        if(forward>=FORWARD_BOUND || speed>=.85)
            return new Vec3(nativeVelocity.x,y,nativeVelocity.z);
        double lateral=Math.max(-SIDE_LIMIT,Math.min(SIDE_LIMIT,side));
        return new Vec3(fx*FORWARD_BOUND+rx*lateral,y,fz*FORWARD_BOUND+rz*lateral);
    }

    /** Sustained travel away from forward intent, not tiny residual momentum or teleports. */
    static boolean contrary(double dx,double dz,float yaw){
        double d2=dx*dx+dz*dz;
        if(!Double.isFinite(d2) || d2<.0016 || d2>4.0 || !Float.isFinite(yaw))return false;
        double angle=Math.toRadians(yaw);
        return (dx*-Math.sin(angle)+dz*Math.cos(angle))/Math.sqrt(d2)<.10;
    }

    private static void modifier(ServerPlayer p,boolean add){
        var attr=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(attr==null)return;
        if(add && !attr.hasModifier(BOOST))attr.addTransientModifier(BOOST);
        else if(!add && attr.hasModifier(BOOST))attr.removeModifier(BOOST);
    }

    private static void speed(ServerPlayer p){
        // Vanilla's sprint owns its usual +30%; our separate +30% then
        // gives 1.69x the walking attribute without duplicating sprint.
        if(!p.isSprinting())p.setSprinting(true);
        modifier(p,true);
    }

    private static void publish(ServerPlayer p,boolean on){
        if(p.connection!=null && !p.isRemoved())
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new State(p.getId(),p.getUUID(),on));
    }

    private static void stop(ServerPlayer p){
        boolean running=ACTIVE.remove(p)!=null;
        modifier(p,false);
        if(running){
            if(p.isShiftKeyDown() && p.isSprinting())p.setSprinting(false);
            publish(p,false);
        }
    }

    private static boolean recentlyForward(Lease lease,long now){
        return lease!=null && lease.forwardAt!=Long.MIN_VALUE && now>=lease.forwardAt && now-lease.forwardAt<=3;
    }

    private static boolean flightValid(ServerPlayer p){
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isSleeping()
            && !p.isPassenger() && !p.getAbilities().flying && !p.isFallFlying()
            && !p.isInWaterOrBubble() && !p.isSwimming() && !p.isInLava()
            && !p.onClimbable() && !p.isUsingItem() && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()
            && !FeralDowned.isDown(p) && !StormParalysis.active(p)
            && FangCombat.canSlash(p) && !FeralClimb.gripping(p)
            && !FeralPounce.active(p) && !FeralSpin.active(p);
    }

    public static int flightPhase(ServerPlayer p){
        if(p==null)return 0;
        var flight=FLIGHTS.get(p);
        return flight!=null && flight.world==p.serverLevel() && flightValid(p)?flight.phase:0;
    }

    public static int flightAge(ServerPlayer p){
        var flight=FLIGHTS.get(p);
        return flightPhase(p)!=0?(int)Math.max(0,Math.min(MAX_AIR_TICKS,p.serverLevel().getGameTime()-flight.phaseStart)):0;
    }

    private static void broadcastFlight(ServerPlayer p,int phase,int age){
        if(p.connection!=null && !p.isRemoved())CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new FlightState(p.getId(),p.getUUID(),phase,age));
    }

    private static void clearFlight(ServerPlayer p){
        ARMED.remove(p);
        if(FLIGHTS.remove(p)!=null)broadcastFlight(p,0,0);
    }

    private static void tickFlight(ServerPlayer p,long now){
        var arm=ARMED.get(p);
        if(arm!=null && (arm.world!=p.serverLevel() || now>=arm.until || !flightValid(p)))ARMED.remove(p);
        var flight=FLIGHTS.get(p);
        if(flight==null)return;
        if(flight.world!=p.serverLevel() || !flightValid(p) || now-flight.launch>=MAX_AIR_TICKS){
            clearFlight(p);
            return;
        }
        if(flight.phase==AIRBORNE){
            if(!p.onGround())flight.seenAir=true;
            else if(flight.seenAir || now-flight.launch>=3){
                flight.phase=LANDING;
                flight.phaseStart=flight.lastBroadcast=now;
                broadcastFlight(p,LANDING,0);
                return;
            }
        }else if(!p.onGround() || now-flight.phaseStart>=LAND_TICKS){
            clearFlight(p);
            return;
        }
        if(now-flight.lastBroadcast>=HEARTBEAT){
            flight.lastBroadcast=now;
            broadcastFlight(p,flight.phase,flightAge(p));
        }
    }

    private static void jump(LivingJumpEvent event){
        if(!(event.getEntity() instanceof ServerPlayer p))return;
        var arm=ARMED.remove(p);
        if(arm==null)return;
        long now=p.serverLevel().getGameTime();
        var lease=ACTIVE.get(p);
        // ServerGamePacketListenerImpl calls native jumpFromGround on the upward packet,
        // with the previous grounded flag still set. A prior release packet may have
        // removed the running lease; allow a very short accepted marker edge only.
        boolean current=lease==arm.lease && active(p);
        boolean edge=lease==null && now-arm.accepted<=2;
        if(!(current||edge) || arm.world!=p.serverLevel() || now>=arm.until
            || now<arm.accepted || !valid(p) || flightPhase(p)==AIRBORNE
            || Math.abs(p.getY()-arm.y)>1.25
            || Math.hypot(p.getX()-arm.x,p.getZ()-arm.z)>3)return;
        var velocity=p.getDeltaMovement();
        if(!Double.isFinite(velocity.y) || velocity.y<=0)return;
        // This event occurs once per grounded native jump, after vanilla's impulse.
        // No motion-packet replay to the owner: client prediction uses the same bound.
        p.setDeltaMovement(leapVelocity(velocity,p.getYRot()));
        FLIGHTS.put(p,new Flight(p,now));
        broadcastFlight(p,AIRBORNE,0);
    }

    private static void tick(TickEvent.PlayerTickEvent event){
        if(!(event.player instanceof ServerPlayer p))return;
        if(event.phase==TickEvent.Phase.END)tickFlight(p,p.serverLevel().getGameTime());
        var lease=ACTIVE.get(p);
        if(lease==null){
            if(event.phase==TickEvent.Phase.END)modifier(p,false);
            return;
        }
        var now=p.serverLevel().getGameTime();
        // Check at both sides of a player tick so changing pose/movement state
        // won't leave the boost active after stepping off a ledge or entering water.
        if(lease.world!=p.serverLevel() || now>=lease.until || !valid(p)){
            stop(p);
            return;
        }
        speed(p);
        if(event.phase!=TickEvent.Phase.END)return;
        double dx=p.getX()-lease.x,dz=p.getZ()-lease.z;
        lease.x=p.getX();
        lease.z=p.getZ();
        if(forwardTravel(dx,dz,p.getYRot()))lease.forwardAt=now;
        lease.contraryTicks=contrary(dx,dz,p.getYRot())?lease.contraryTicks+1:0;
        // Allow brief old movement momentum when turning, but never sustain the
        // requested forward sprint in a clearly lateral or backwards direction.
        if(lease.contraryTicks>=3){
            stop(p);
            return;
        }
        if(now-lease.lastBroadcast>=HEARTBEAT){
            lease.lastBroadcast=now;
            publish(p,true);
        }
    }

    private static void tracking(PlayerEvent.StartTracking event){
        if(event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer target){
            CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),new State(target.getId(),target.getUUID(),active(target)));
            CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),
                new FlightState(target.getId(),target.getUUID(),flightPhase(target),flightAge(target)));
        }
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent event){
        if(event.getEntity() instanceof ServerPlayer p){stop(p);clearFlight(p);}
    }

    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent event){
        if(event.getEntity() instanceof ServerPlayer p){stop(p);clearFlight(p);}
    }

    private static void clonePlayer(PlayerEvent.Clone event){
        if(event.getOriginal() instanceof ServerPlayer original){stop(original);clearFlight(original);}
        if(event.getEntity() instanceof ServerPlayer replacement){stop(replacement);clearFlight(replacement);}
    }

    static void send(boolean held){CHANNEL.sendToServer(new Intent(held));}
    static void sendJump(){CHANNEL.sendToServer(new JumpIntent());}

    private record JumpIntent(){
        void encode(FriendlyByteBuf b){}
        static JumpIntent decode(FriendlyByteBuf b){return new JumpIntent();}
        static void receive(JumpIntent msg,Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{
                long now=p.serverLevel().getGameTime();
                var lease=ACTIVE.get(p);
                if(!active(p) || flightPhase(p)==AIRBORNE)return;
                // The preceding native move packet can be queued in this same game tick;
                // count its observed position as well as the last END sample.
                if(!recentlyForward(lease,now)
                    && !forwardTravel(p.getX()-lease.x,p.getZ()-lease.z,p.getYRot()))return;
                var prior=ARMED.get(p);
                // An accepted marker cannot be renewed by a stream of jump packets.
                if(prior!=null && prior.world==p.serverLevel() && now<prior.until)return;
                ARMED.put(p,new JumpArm(lease,p.serverLevel(),now,now+ARM_TICKS,p.getX(),p.getY(),p.getZ()));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record FlightState(int entityId,UUID who,int phase,int age){
        void encode(FriendlyByteBuf b){b.writeVarInt(entityId);b.writeUUID(who);b.writeByte(phase);b.writeVarInt(age);}
        static FlightState decode(FriendlyByteBuf b){return new FlightState(b.readVarInt(),b.readUUID(),b.readUnsignedByte(),b.readVarInt());}
        static void receive(FlightState msg,Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                ()->()->FangQuadrupedClient.acceptFlight(msg.entityId,msg.who,msg.phase,msg.age)));
            ctx.setPacketHandled(true);
        }
    }

    private record Intent(boolean held){
        void encode(FriendlyByteBuf b){b.writeBoolean(held);}
        static Intent decode(FriendlyByteBuf b){return new Intent(b.readBoolean());}
        static void receive(Intent msg,Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{
                if(!msg.held || !valid(p)){
                    stop(p);
                    return;
                }
                var now=p.serverLevel().getGameTime();
                var lease=ACTIVE.get(p);
                if(lease!=null && (lease.world!=p.serverLevel() || now>=lease.until)){
                    stop(p);
                    lease=null;
                }
                boolean started=lease==null;
                if(started){
                    lease=new Lease(p,now);
                    ACTIVE.put(p,lease);
                }else lease.until=now+LEASE_TICKS;
                speed(p);
                if(started)publish(p,true);
            });
            ctx.setPacketHandled(true);
        }
    }

    private record State(int entityId,UUID who,boolean running){
        void encode(FriendlyByteBuf b){b.writeVarInt(entityId);b.writeUUID(who);b.writeBoolean(running);}
        static State decode(FriendlyByteBuf b){return new State(b.readVarInt(),b.readUUID(),b.readBoolean());}
        static void receive(State msg,Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                ()->()->FangQuadrupedClient.accept(msg.entityId,msg.who,msg.running)));
            ctx.setPacketHandled(true);
        }
    }
}
