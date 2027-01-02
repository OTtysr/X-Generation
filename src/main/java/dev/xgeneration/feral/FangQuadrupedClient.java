package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import dev.xgeneration.r6.R6Pose;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The cat run reads the player's configured controls. No position/rotation, pose or
 * synthetic key writes: actual movement is vanilla travel with the accepted server bonus. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class FangQuadrupedClient {
    private FangQuadrupedClient() {}
    private static final int SNAPSHOT_TIMEOUT=18;
    private record Snapshot(int id,long expires) {}
    private static final Map<UUID,Snapshot> ACCEPTED=new HashMap<>();
    private static final int PREDICTION_TIMEOUT=8;
    private record Flight(int id,int phase,long started,long expires,boolean predicted) {}
    private static final Map<UUID,Flight> FLIGHTS=new HashMap<>();
    private static double lastX,lastZ;
    private static int lastMotionTick=Integer.MIN_VALUE,recentForwardTick=Integer.MIN_VALUE,lastJumpTick=Integer.MIN_VALUE;

    private static ClientLevel world;
    private static LocalPlayer owner;
    private static int lastSent;
    private static boolean requested,override;

    private static void reset(){
        ACCEPTED.clear();FLIGHTS.clear();world=null;owner=null;requested=false;override=false;lastSent=Integer.MIN_VALUE;
        lastMotionTick=recentForwardTick=lastJumpTick=Integer.MIN_VALUE;
    }
    private static void observe(Minecraft mc){
        if(mc.level!=world){
            reset();world=mc.level;
        }
        if(owner!=mc.player){
            if(owner!=null){
                ACCEPTED.remove(owner.getUUID());
                FLIGHTS.remove(owner.getUUID());
            }
            owner=mc.player;requested=false;override=false;lastSent=Integer.MIN_VALUE;
            lastMotionTick=recentForwardTick=lastJumpTick=Integer.MIN_VALUE;
        }
    }

    /** True only while the configured forward+sprint+sneak chord is actually held.
     * Read the bindings, not vanilla's isSprinting (which starts suppressed by sneak). */
    private static boolean wants(Minecraft mc,LocalPlayer p){
        if(p==null || mc.level!=p.level() || mc.screen!=null || mc.isPaused()
                || mc.getConnection()==null || !FangQuadruped.eligible(p)
                || !FangCombat.canSlash(p) || !FangClaws.fullyExtended(p)
                || FeralTraversalClient.wallVisual(p))return false;
        float pounce=FeralCombatClient.fangPounceFrame(p,0);
        if(pounce>=0 && pounce<1)return false;
        if(mc.gameMode!=null && mc.gameMode.isDestroying())return false;
        var o=mc.options;
        return o.keyUp.isDown() && !o.keyDown.isDown() && o.keySprint.isDown() && o.keyShift.isDown();
    }

    /** Packet comes from the server. Validate the tracked identity again when sampling
     * so an early tracking packet can be accepted without applying to a reused entity ID. */
    static void accept(int entityId,UUID uuid,boolean running){
        var mc=Minecraft.getInstance();
        observe(mc);
        if(world==null)return;
        var entity=world.getEntity(entityId);
        if(entity!=null && (!(entity instanceof Player p)||!p.getUUID().equals(uuid)))return;
        if(running && (!(entity instanceof Player p)||FangCombat.canSlash(p)))
            ACCEPTED.put(uuid,new Snapshot(entityId,world.getGameTime()+SNAPSHOT_TIMEOUT));
        else ACCEPTED.computeIfPresent(uuid,(key,prior)->prior.id()==entityId?null:prior);
    }

    /** Flight confirmation is independent of the ground-run lease. Delayed heartbeat
     * timestamps cannot move a visible leap backwards or restart its anticipation. */
    static void acceptFlight(int entityId,UUID uuid,int phase,int ageTicks){
        var mc=Minecraft.getInstance();
        observe(mc);
        if(world==null || phase<0 || phase>2 || ageTicks<0 || ageTicks>200)return;
        var entity=world.getEntity(entityId);
        if(entity!=null && (!(entity instanceof Player p)||!p.getUUID().equals(uuid)))return;
        if(phase==0){
            FLIGHTS.computeIfPresent(uuid,(key,prior)->prior.id()==entityId?null:prior);
            return;
        }
        if(entity instanceof Player p&&!FangCombat.canSlash(p)){
            FLIGHTS.remove(uuid);return;
        }
        long now=world.getGameTime();
        long start=now-ageTicks;
        var old=FLIGHTS.get(uuid);
        if(old!=null && old.id()==entityId && old.phase()==phase && old.expires()>now)
            start=Math.min(start,old.started());
        FLIGHTS.put(uuid,new Flight(entityId,phase,start,now+SNAPSHOT_TIMEOUT,false));
    }

    private static Flight flight(Player p){
        if(p==null || world==null || p.level()!=world || Minecraft.getInstance().level!=world
                || p.isRemoved() || !p.isAlive() || p.isSpectator() || FeralDowned.isDown(p))return null;
        if(!FangCombat.canSlash(p)){
            FLIGHTS.remove(p.getUUID());return null;
        }
        var state=FLIGHTS.get(p.getUUID());
        long now=world.getGameTime();
        if(state==null || state.id()!=p.getId() || state.expires()<=now)return null;
        if(state.predicted() && p.onGround() && now-state.started()>2)return null;
        return state;
    }

    static int flightPhase(Player p){
        var state=flight(p);return state==null?0:state.phase();
    }
    static float flightAge(Player p,float partial){
        var state=flight(p);
        return state==null?0:(float)Math.max(0,world.getGameTime()-state.started()+Mth.clamp(partial,0f,1f));
    }

    private static void observeForward(LocalPlayer p){
        double dx=p.getX()-lastX,dz=p.getZ()-lastZ;
        if(!active(p))recentForwardTick=Integer.MIN_VALUE;
        else if(lastMotionTick!=Integer.MIN_VALUE && p.tickCount-lastMotionTick==1 && p.onGround()
                && FangQuadruped.forwardTravel(dx,dz,p.getYRot()))
            recentForwardTick=p.tickCount;
        lastX=p.getX();lastZ=p.getZ();lastMotionTick=p.tickCount;
    }

    /** Actual vanilla local jump, not a synthetic keyboard or position operation.
     * The server consumes its marker only on a matching verified grounded jump. */
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void jump(LivingJumpEvent e){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || e.getEntity()!=p || !active(p) || !mc.options.keyJump.isDown()
                || p.tickCount==lastJumpTick || recentForwardTick==Integer.MIN_VALUE
                || p.tickCount-recentForwardTick<0 || p.tickCount-recentForwardTick>3)return;
        var movement=p.getDeltaMovement();
        if(!Double.isFinite(movement.y) || movement.y<=0)return;
        lastJumpTick=p.tickCount;
        FangQuadruped.sendJump();
        p.setDeltaMovement(FangQuadruped.leapVelocity(movement,p.getYRot()));
        long now=world.getGameTime();
        FLIGHTS.put(p.getUUID(),new Flight(p.getId(),1,now,now+PREDICTION_TIMEOUT,true));
    }

    public static boolean active(Player p){
        if(p==null || p.level()!=world || !p.isAlive() || p.isRemoved() || p.isSpectator() || FeralDowned.isDown(p))return false;
        if(!FangCombat.canSlash(p)){
            ACCEPTED.remove(p.getUUID());return false;
        }
        var mc=Minecraft.getInstance();
        if(mc.level!=world)return false;
        var state=ACCEPTED.get(p.getUUID());
        if(state==null || state.id()!=p.getId() || state.expires()<=world.getGameTime())return false;
        return p!=mc.player || wants(mc,mc.player);
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        observe(mc);
        var p=mc.player;
        if(world==null || p==null || mc.getConnection()==null)return;
        ACCEPTED.entrySet().removeIf(entry->entry.getValue().expires()<=world.getGameTime());
        FLIGHTS.entrySet().removeIf(entry->entry.getValue().expires()<=world.getGameTime());
        if(!FangCombat.canSlash(p))FLIGHTS.remove(p.getUUID());
        observeForward(p);

        boolean wanted=wants(mc,p);
        if(wanted!=requested || wanted && (lastSent==Integer.MIN_VALUE
                || p.tickCount-lastSent>=FangQuadruped.REFRESH_TICKS)){
            FangQuadruped.send(wanted);requested=wanted;lastSent=p.tickCount;
            if(!wanted)ACCEPTED.remove(p.getUUID());
        }
        if(!wanted && override){
            if(p.isShiftKeyDown())p.setSprinting(false);
            override=false;
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void movement(MovementInputUpdateEvent e){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || e.getEntity()!=p)return;
        var input=e.getInput();
        if(!active(p) || !input.up || input.down || !input.shiftKeyDown || input.forwardImpulse<=0){
            if(override && input.shiftKeyDown)p.setSprinting(false);
            override=false;
            return;
        }
        // Undo only the exact KeyboardInput sneak multiplier (including Swift Sneak).
        // Never manufacture positive input if a different movement hook blocked it.
        if(p.isMovingSlowly()){
            float factor=Mth.clamp(.3f+EnchantmentHelper.getSneakingSpeedBonus(p),0f,1f);
            if(factor>0f){
                input.forwardImpulse=Mth.clamp(input.forwardImpulse/factor,0f,1f);
                input.leftImpulse=Mth.clamp(input.leftImpulse/factor,-1f,1f);
            }
        }
        // Keep vanilla's sprint modifier aligned with the authoritative extra +30%.
        p.setSprinting(true);
        override=true;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){reset();}

    static R6Pose hands(LocalPlayer p,float partial,R6Pose base){
        return FangQuadrupedHands.sample(p,partial,base);
    }
}
