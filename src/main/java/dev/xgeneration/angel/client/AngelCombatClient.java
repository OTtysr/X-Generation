package dev.xgeneration.angel.client;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.angel.AngelCombat;
import dev.xgeneration.angel.AngelCombatNetwork;
import net.minecraft.world.phys.Vec3;
import dev.xgeneration.flight.client.FlightClientState;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Exclusive white-wing world input: Forge suppresses vanilla actions, held mappings drive discrete intents. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class AngelCombatClient {
    public record Pose(AngelCombat.Cue cue,float age) {}
    private record Stamp(AngelCombat.Cue cue,long serial,long start,int held,Vec3 direction){}
    private static final Pose NONE=new Pose(AngelCombat.Cue.NONE,0);
    private static final Map<Player,Stamp> STAMPS=new MapMaker().weakKeys().makeMap();
    private static final AngelHeldInput HELD=new AngelHeldInput();
    private static ClientLevel world;
    private static LocalPlayer owner;
    private static boolean owned;
    private static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();
    private static long nextBeginLog,traceToken=Long.MIN_VALUE;private static boolean firstStep;
    private AngelCombatClient(){}

    public static Pose pose(Player player,float partial){
        if(player==null||world==null||player.level()!=world)return NONE;
        var s=STAMPS.get(player);if(s==null||s.cue==AngelCombat.Cue.NONE)return NONE;
        float age=Math.max(0,world.getGameTime()-s.start+Math.max(0,Math.min(1,partial)));
        return age>=s.cue.duration||!AngelCombat.authorized(player)?NONE:new Pose(s.cue,age);
    }
    public static long sequence(Player player){var s=STAMPS.get(player);return s==null?0:s.serial;}
    public static boolean guarding(Player player){
        if(player==null||world==null||player.level()!=world||!AngelCombat.authorized(player))return false;
        var s=STAMPS.get(player);
        return s!=null&&s.cue==AngelCombat.Cue.WING_GUARD&&world.getGameTime()-s.start<AngelCombat.Cue.WING_GUARD.duration;
    }
    public static float charge(Player player,float partial){
        var s=STAMPS.get(player);if(s==null)return 0;
        float n=s.cue==AngelCombat.Cue.DASH_CHARGE ? pose(player,partial).age():s.held;
        return Math.max(0f,Math.min(1f,n/AngelCombat.MAX_CHARGE));
    }
    public static Vec3 direction(Player player){var s=STAMPS.get(player);return s==null?Vec3.ZERO:s.direction;}
    public static void receive(AngelCombatNetwork.Motion m){
        var mc=Minecraft.getInstance();current(mc);
        if(world==null||!world.dimension().location().equals(m.dimension())||m.cue()<0||m.cue()>=AngelCombat.Cue.values().length)return;
        if(!(world.getEntity(m.entityId()) instanceof AbstractClientPlayer p)||!p.getUUID().equals(m.uuid()))return;
        var previous=STAMPS.get(p);if(previous!=null&&previous.serial>=m.serial())return;
        var cue=AngelCombat.Cue.values()[m.cue()];
        STAMPS.put(p,new Stamp(cue,m.serial(),m.start(),m.held(),new Vec3(m.dx(),m.dy(),m.dz())));
        if(p==owner){HELD.confirm(cue,m.start(),world.getGameTime());
            if(cue==AngelCombat.Cue.DASH_CHARGE||cue==AngelCombat.Cue.DIVE_READY||cue==AngelCombat.Cue.DIVE_IMPACT||cue==AngelCombat.Cue.DIVE_RECOVER||cue==AngelCombat.Cue.NONE&&previous!=null&&previous.cue==AngelCombat.Cue.DASH_CHARGE)
                LOG.info("[AngelDash] client cue={} seq={} held={} dir={} gameTick={}",cue,m.serial(),m.held(),direction(owner),world.getGameTime());}
        AngelCombatPhotonFx.onCue(p,cue,m.serial(),m.start());
    }
    public static void dash(AngelCombatNetwork.DashFrame m){
        var mc=Minecraft.getInstance();current(mc);
        if(world!=null&&owner!=null&&world.dimension().location().equals(m.dimension())&&m.stage()>=0&&m.stage()<=2
                && Double.isFinite(m.x())&&Double.isFinite(m.y())&&Double.isFinite(m.z()))
        {
            var pos=new Vec3(m.x(),m.y(),m.z());
            if(m.stage()==0){traceToken=m.token();firstStep=true;}
            if(m.stage()!=1 || firstStep&&m.token()==traceToken){
                LOG.info("[AngelDash] client path stage={} token={} actual-position={} server-target={}",m.stage(),m.token(),owner.position(),pos);
                if(m.stage()==1)firstStep=false;
            }
            AngelDashClient.accept(owner,m.token(),m.stage(),pos);
        }
    }
    private static void current(Minecraft mc){
        if(world!=mc.level){clear();world=mc.level;}
        if(owner!=mc.player){owner=mc.player;owned=false;HELD.reset();}
    }
    private static void clear(){world=null;owner=null;owned=false;nextBeginLog=0;traceToken=Long.MIN_VALUE;firstStep=false;HELD.reset();STAMPS.clear();}
    private static boolean owns(){return owner!=null&&AngelCombat.ownsWorldInput(owner);}
    private static void suspend(Minecraft mc){
        if(HELD.suspend(mc.options.keyAttack.isDown(),mc.options.keyUse.isDown()) && world!=null && mc.getConnection()!=null){
            LOG.info("[AngelDash] client explicit-cancel screen={} focused={} paused={} eligible={} local={}",
                    mc.screen==null?"none":mc.screen.getClass().getSimpleName(),mc.isWindowActive(),mc.isPaused(),
                    owner!=null&&AngelCombat.freeToAttack(owner),owner==null?"no-player":FlightClientState.localSnapshot(owner).state());
            AngelCombatNetwork.request(AngelCombat.Action.CHARGE_CANCEL);
        }
    }
    private static void poll(Minecraft mc,boolean attack,boolean use){
        if(!mc.isWindowActive()||mc.isPaused()||!AngelCombat.freeToAttack(owner)){suspend(mc);return;}
        boolean airborne=!owner.onGround()&&!owner.isInWaterOrBubble()&&!owner.isInLava()&&!owner.isSwimming()&&!owner.onClimbable();
        var a=HELD.poll(world.getGameTime(),attack,use,airborne);
        if(a!=null){
            if(a!=AngelCombat.Action.BUFFET){
                var state=FlightClientState.localSnapshot(owner);
                if(a!=AngelCombat.Action.CHARGE_BEGIN||world.getGameTime()>=nextBeginLog){
                    if(a==AngelCombat.Action.CHARGE_BEGIN)nextBeginLog=world.getGameTime()+20;
                    LOG.info("[AngelDash] client input={} tick={} local={} grounded={} yaw={} pitch={} dir={}",a,world.getGameTime(),state.state(),owner.onGround(),owner.getYRot(),owner.getXRot(),owner.getLookAngle());
                }
                // Flush the current accepted input edge before its intent, even if the usual four-tick heartbeat
                // was delayed by a stalled renderer. Never keep an old airborne state alive on landing.
                if((a==AngelCombat.Action.CHARGE_BEGIN||a==AngelCombat.Action.CHARGE_RELEASE)&&state.isFlying()&&!owner.onGround())
                    dev.xgeneration.flight.FlightNetwork.sendToServer(state,false,false,false);
            }
            // A release edge can occur before LocalPlayer's normal end-of-tick movement packet.
            // Flush the actual camera rotation through vanilla; the combat request still contains no aim, distance or target.
            if(a==AngelCombat.Action.CHARGE_RELEASE)
                owner.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Rot(
                        owner.getYRot(),owner.getXRot(),owner.onGround()));
            AngelCombatNetwork.request(a);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void input(InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();current(mc);
        if(!(e.isAttack()||e.isUseItem())||mc.screen!=null||!owns())return;
        boolean lookingAtBlock=mc.hitResult!=null&&mc.hitResult.getType()==HitResult.Type.BLOCK;
        // Let vanilla handle block mining (left-click block) and ground block interaction (right-click chest/door/etc.).
        if(e.isAttack()&&lookingAtBlock)return;
        if(e.isUseItem()&&owner.onGround()&&lookingAtBlock)return;
        e.setSwingHand(false);e.setCanceled(true);
        if(e.getHand()==InteractionHand.MAIN_HAND)
            poll(mc,e.isAttack()||mc.options.keyAttack.isDown(),e.isUseItem()||mc.options.keyUse.isDown());
    }
    @SubscribeEvent public static void lockGuardInput(MovementInputUpdateEvent e){
        var mc=Minecraft.getInstance();
        if(mc.player!=null && e.getEntity()==mc.player && guarding(mc.player)) e.getInput().jumping=false;
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();current(mc);
        boolean next=owns();
        if(owned&&!next)suspend(mc);
        owned=next;
        if(!owned)return;
        if(mc.screen!=null || !mc.isWindowActive() || mc.isPaused()){suspend(mc);return;}
        boolean lookingAtBlock=mc.hitResult!=null&&mc.hitResult.getType()==HitResult.Type.BLOCK;
        boolean mining=mc.gameMode!=null&&mc.gameMode.isDestroying();
        boolean attackDown=mc.options.keyAttack.isDown()&&!mining&&!lookingAtBlock;
        boolean useDown=mc.options.keyUse.isDown()&&!(owner.onGround()&&lookingAtBlock);
        poll(mc,attackDown,useDown);
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e){
        if(e.getEntity() instanceof AbstractClientPlayer p){STAMPS.remove(p);if(p==owner){owner=null;owned=false;HELD.reset();}}
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){clear();}
    @SubscribeEvent public static void unload(LevelEvent.Unload e){if(e.getLevel()==world)clear();}
}
