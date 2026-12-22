package dev.xgeneration.angel;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.AngelFlightGene;
import dev.xgeneration.flight.FlightRegistry;
import java.util.Comparator;
import java.util.Map;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** White-wing combat is an opt-in Angel gene feature, not an attack inherited by all flyers. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class AngelCombat {
    public enum Action { BUFFET, CHARGE_BEGIN, CHARGE_RELEASE, CHARGE_CANCEL }
    public enum Cue {
        NONE(0), BUFFET_GROUND(12), BUFFET_AIR(12), DIVE_READY(12), DIVE_IMPACT(8), DIVE_RECOVER(6), DASH_CHARGE(Integer.MAX_VALUE);
        public final int duration;
        Cue(int duration){ this.duration=duration; }
    }
    public static final int BUFFET_CD=12,DIVE_CD=30,MAX_CHARGE=24;
    private static final double REACH=3.5, COS55=Math.cos(Math.toRadians(55));
    private static final Map<ServerPlayer,Runtime> ACTORS=new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,long[]> LAST_REQUEST=new MapMaker().weakKeys().makeMap();
    private static long nextSerial;

    private static final class Runtime {
        ServerLevel level;
        long lastTick=Long.MIN_VALUE,buffetReady,diveReady,start,serial,dashToken;
        Cue cue=Cue.NONE;
        boolean delivered;
        int charge;
        Vec3 direction=Vec3.ZERO,launch=Vec3.ZERO;
        double range; boolean firstStep; long nextRejectLog;
        Runtime(ServerPlayer p,long now){level=p.serverLevel();}
    }
    private AngelCombat(){}
    public static boolean authorized(Player p) {
        if(p==null||!p.isAlive()||p.isSpectator()||p.isRemoved()||p.isPassenger()||!AngelFlightGene.hasGene(p)) return false;
        var profile=FlightRegistry.activeProfile(p);
        return profile!=null&&AngelFlightGene.ID.equals(profile.id());
    }
    private static final net.minecraft.resources.ResourceLocation FERAL=XGeneration.id("feral"), SUNSPOT=XGeneration.id("sunspot");

    /** Ordinary Angel owns world buttons even when an attack is temporarily illegal or on cooldown.
     * Real alternate forms retain their own controls. Inventory screens never pass through these events. */
    public static boolean ownsWorldInput(Player p){
        if(p==null || p.isRemoved() || !p.isAlive() || p.isSpectator() || !AngelFlightGene.hasGene(p)) return false;
        var appearance=FlightRegistry.appearanceProfile(p);
        if(appearance==null || !AngelFlightGene.ID.equals(appearance.id()))return false;
        return !dev.xgeneration.hulk.GammaCombat.isFullyTransformed(p) && !dev.xgeneration.beast.Beast.appearance(p)
                && !net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,SUNSPOT,"black_form")
                && !net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,FERAL,"claws");
    }
    public static boolean freeToAttack(Player p){
        return ownsWorldInput(p) && authorized(p) && !p.isUsingItem() && !p.isSleeping() && !p.isSwimming()
                && !p.isInWaterOrBubble() && !p.isInLava() && !dev.xgeneration.storm.StormParalysis.active(p)
                && !dev.xgeneration.magik.Magik.gripped(p) && !dev.xgeneration.xavier.XavierAbility.restricted(p)
                && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p);
    }

    // Common-side backstop for ordering, held items and a stale client's vanilla interaction packet.
    // Custom wing hits call LivingEntity.hurt directly and never enter vanilla Player.attack.
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void vanillaAttack(net.minecraftforge.event.entity.player.AttackEntityEvent e){
        if(ownsWorldInput(e.getEntity()))e.setCanceled(true);
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void mining(net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock e){
        // A previous form may already have begun mining. Allow vanilla's cancellation packet through.
        if(e.getAction()!=net.minecraftforge.event.entity.player.PlayerInteractEvent.LeftClickBlock.Action.ABORT && ownsWorldInput(e.getEntity()))e.setCanceled(true);
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void finishMining(net.minecraftforge.event.level.BlockEvent.BreakEvent e){
        if(ownsWorldInput(e.getPlayer()))e.setCanceled(true);
    }
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void useBlock(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickBlock e){vetoUse(e);}
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void useItem(net.minecraftforge.event.entity.player.PlayerInteractEvent.RightClickItem e){vetoUse(e);}
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void useEntity(net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteract e){vetoUse(e);}
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void useEntityAt(net.minecraftforge.event.entity.player.PlayerInteractEvent.EntityInteractSpecific e){vetoUse(e);}
    private static void vetoUse(net.minecraftforge.event.entity.player.PlayerInteractEvent e){
        if(ownsWorldInput(e.getEntity())){e.setCancellationResult(net.minecraft.world.InteractionResult.FAIL);e.setCanceled(true);}
    }
    static float diveDamage(double speed){return (float)(6+6*Mth.clamp((speed-1.5)/.40,0,1));}

    /** A recent accepted white-wing locomotion report is necessary but cannot supply range, aim or a target. */
    private static dev.xgeneration.flight.FlightState reported(ServerPlayer p,int maxAge){
        for(var state:dev.xgeneration.flight.FlightState.values())if(state.isAirborne()
                &&dev.xgeneration.flight.ServerFlightRelay.reportsRecentState(p,AngelFlightGene.ID,state,maxAge))return state;
        return dev.xgeneration.flight.FlightState.GROUND;
    }
    private static boolean wingborne(ServerPlayer p,int maxAge){
        return !p.onGround()&&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.isSwimming()&&!p.onClimbable()
                &&p.containerMenu==p.inventoryMenu&&reported(p,maxAge).isAirborne();
    }
    private static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();
    private static String gates(ServerPlayer p){
        return "ground="+p.onGround()+" water="+p.isInWaterOrBubble()+" lava="+p.isInLava()+" climb="+p.onClimbable()
                +" menu="+(p.containerMenu!=p.inventoryMenu)+" pose8="+reported(p,8)+" pose24="+reported(p,24);
    }
    private static boolean reject(ServerPlayer p,Runtime r,Action a,long now,String reason){
        if(a!=Action.BUFFET && r!=null && now>=r.nextRejectLog){
            r.nextRejectLog=now+20;
            LOG.info("[AngelDash] server reject actor={} tick={} input={} cue={} reason={} {}",p.getId(),now,a,r.cue,reason,gates(p));
        }
        return false;
    }
    public static boolean request(ServerPlayer p,Action action){
        if(p==null||action==null)return false;
        long now=p.serverLevel().getGameTime();
        // One of each edge per tick; a quick press+release is legitimately possible in one tick.
        long[] accepted=LAST_REQUEST.computeIfAbsent(p,k->{long[] a=new long[Action.values().length];java.util.Arrays.fill(a,Long.MIN_VALUE);return a;});
        if(accepted[action.ordinal()]==now)return false;
        accepted[action.ordinal()]=now;
        Runtime r=ACTORS.get(p);
        if(action==Action.CHARGE_CANCEL){
            if(r==null||r.cue!=Cue.DASH_CHARGE)return false;
            LOG.info("[AngelDash] server cancel actor={} tick={} reason=client-cancel held={}",p.getId(),now,now-r.start);
            r.charge=0;cue(p,r,Cue.NONE,now);return true;
        }
        if(!freeToAttack(p)||p.containerMenu!=p.inventoryMenu)return reject(p,r,action,now,"not-controllable/menu");
        if(r==null){r=new Runtime(p,now);ACTORS.put(p,r);}
        if(r.level!=p.serverLevel())return false;
        if(action==Action.CHARGE_RELEASE){
            if(r.cue!=Cue.DASH_CHARGE)return reject(p,r,action,now,"release-without-charge");
            if(!wingborne(p,8)||now-r.start>=Cue.DASH_CHARGE.duration){reject(p,r,action,now,"release-not-wingborne");r.charge=0;cue(p,r,Cue.NONE,now);return false;}
            r.charge=(int)Mth.clamp(now-r.start,0L,(long)MAX_CHARGE);
            r.direction=p.getLookAngle().normalize();long token=++nextSerial;
            var plan=AngelDashMotion.start(p,r.charge,token); r.launch=p.position();r.range=plan.range();r.firstStep=true;
            LOG.info("[AngelDash] server launch actor={} token={} tick={} held={} pose={} yaw={} pitch={} dir={} range={} from={}",p.getId(),token,now,r.charge,reported(p,8),p.getYRot(),p.getXRot(),plan.direction(),r.range,r.launch);
            r.dashToken=token;r.diveReady=now+DIVE_CD;
            cueWithSerial(p,r,Cue.DIVE_READY,now,token);
            AngelCombatNetwork.dash(p,token,0,p.position());
            p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,.55f,.78f);
            return true;
        }
        if(r.cue==Cue.DASH_CHARGE || r.cue==Cue.DIVE_READY || r.cue!=Cue.NONE && now-r.start<r.cue.duration)return false;
        r.charge=0;r.direction=Vec3.ZERO;
        if(action==Action.BUFFET){
            if(now<r.buffetReady)return false;
            r.buffetReady=now+BUFFET_CD;r.delivered=false;
            cue(p,r,p.onGround()?Cue.BUFFET_GROUND:Cue.BUFFET_AIR,now);return true;
        }
        if(now<r.diveReady||!wingborne(p,8))return reject(p,r,action,now,now<r.diveReady?"cooldown":"begin-not-wingborne");
        LOG.info("[AngelDash] server charge actor={} tick={} pose={}",p.getId(),now,reported(p,8));
        cue(p,r,Cue.DASH_CHARGE,now);return true;
    }
    private static void cue(ServerPlayer p,Runtime r,Cue cue,long now){cueWithSerial(p,r,cue,now,++nextSerial);}
    private static void cueWithSerial(ServerPlayer p,Runtime r,Cue cue,long now,long serial){
        r.cue=cue;r.start=now;r.serial=serial;
        AngelCombatNetwork.broadcast(p,cue,r.serial,now,r.charge,r.direction);
    }
    private static void stopRun(ServerPlayer p,Runtime r){
        if(r.dashToken!=0){long token=r.dashToken;r.dashToken=0;AngelDashMotion.stop(p);AngelCombatNetwork.dash(p,token,2,p.position());}
    }
    /** Abort an inherited shield/bow without releasing it. No attack motion or hit is run in player.doTick. */
    @SubscribeEvent public static void playerItem(TickEvent.PlayerTickEvent e){
        if(e.phase==TickEvent.Phase.END && e.player instanceof ServerPlayer p && p.isUsingItem() && ownsWorldInput(p))p.stopUsingItem();
    }
    /** Connection/player ticks temporarily simulate then restore a player's position; commit combat after that restore. */
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||ACTORS.isEmpty())return;
        for(ServerPlayer p:java.util.List.copyOf(ACTORS.keySet())){
            if(p.getServer()!=e.getServer())continue;
            if(p.isRemoved()){forget(p);continue;}
            tickPlayer(p);
        }
    }
    static void tickPlayer(ServerPlayer p){
        long now=p.serverLevel().getGameTime();
        Runtime r=ACTORS.get(p);
        if(r==null)return;
        if(r.level!=p.serverLevel() || !authorized(p)){
            if(r.cue==Cue.DASH_CHARGE||r.cue==Cue.DIVE_READY) LOG.info("[AngelDash] server cancel actor={} tick={} cue={} reason=world-or-authorization same-world={} {}",p.getId(),now,r.cue,r.level==p.serverLevel(),gates(p));
            stopRun(p,r);if(r.cue!=Cue.NONE)cue(p,r,Cue.NONE,now);ACTORS.remove(p);return;
        }
        if(r.lastTick==now)return;r.lastTick=now;
        if(r.cue==Cue.NONE)return;
        long age=now-r.start;
        if(!freeToAttack(p)||p.containerMenu!=p.inventoryMenu){if(r.cue==Cue.DASH_CHARGE||r.cue==Cue.DIVE_READY)LOG.info("[AngelDash] server cancel actor={} tick={} cue={} reason=control/menu {}",p.getId(),now,r.cue,gates(p));stopRun(p,r);cue(p,r,Cue.NONE,now);return;}
        if(r.cue==Cue.DASH_CHARGE){
            // A fully authorized charge survives a brief rendering/packet stall for the same lifetime as its flight session.
            // An explicit GROUND report removes that session immediately; hard physical gates still apply every tick.
            if(!wingborne(p,24)||age>=Cue.DASH_CHARGE.duration){LOG.info("[AngelDash] server cancel actor={} tick={} held={} reason=lost-flight {}",p.getId(),now,age,gates(p));r.charge=0;cue(p,r,Cue.NONE,now);}
            return;
        }
        if(r.cue==Cue.DIVE_READY){
            if(age<=0)return;
            var step=AngelDashMotion.step(p,e->enemy(p,e));
            if(step==null){stopRun(p,r);cue(p,r,Cue.DIVE_RECOVER,now);return;}
            boolean stop=step.done();
            if(r.firstStep){r.firstStep=false;LOG.info("[AngelDash] server first-step actor={} token={} actual={} goal-dir={}",p.getId(),r.dashToken,step.pos().subtract(r.launch),r.direction);}
            AngelCombatNetwork.dash(p,r.dashToken,stop?2:1,step.pos());
            if(stop){
                r.dashToken=0;
                var hit=step.hit();
                Vec3 displacement=step.pos().subtract(r.launch);
                LOG.info("[AngelDash] server end actor={} token={} reason={} moved={} length={} planned={}",p.getId(),step.token(),hit!=null?"entity:"+hit.getId():step.blocked()?"solid":displacement.length()+.02>=r.range?"range":"interrupted",displacement,displacement.length(),r.range);
                boolean hurt=hit!=null && enemy(p,hit) && hit.hurt(p.damageSources().playerAttack(p),diveDamage(step.speed()));
                cue(p,r,hurt||step.blocked()?Cue.DIVE_IMPACT:Cue.DIVE_RECOVER,now);
                if(hurt){
                    knock(hit,r.direction,.65);
                    p.level().playSound(null,hit.blockPosition(),SoundEvents.PLAYER_ATTACK_KNOCKBACK,SoundSource.PLAYERS,.8f,.8f);
                } else if(step.blocked())p.level().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_STRONG,SoundSource.PLAYERS,.55f,.88f);
            }
            return;
        }
        if((r.cue==Cue.BUFFET_GROUND||r.cue==Cue.BUFFET_AIR)&&!r.delivered&&age>=4&&age<r.cue.duration){
            r.delivered=true;buffet(p);
        }
        if(age>=r.cue.duration)r.cue=Cue.NONE;
    }
    private static boolean enemy(ServerPlayer p,LivingEntity e){
        if(e==p || !e.isAlive() || e.isRemoved() || e.isSpectator() || !e.isPickable() || e.isInvulnerable()
                || e instanceof ArmorStand || p.isAlliedTo(e) || e.isAlliedTo(p) || p.isPassengerOfSameVehicle(e)
                || e instanceof OwnableEntity pet && pet.getOwnerUUID()!=null && pet.getOwnerUUID().equals(p.getUUID()))return false;
        return !(e instanceof Player q) || (!q.isCreative() && p.server.isPvpAllowed() && p.canHarmPlayer(q));
    }
    private static Vec3 nearest(AABB box,Vec3 v){return new Vec3(Mth.clamp(v.x,box.minX,box.maxX),
            Mth.clamp(v.y,box.minY,box.maxY),Mth.clamp(v.z,box.minZ,box.maxZ));}
    private static boolean visible(ServerPlayer p,Vec3 a,Vec3 b){
        return p.level().clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    private static void knock(LivingEntity e,Vec3 dir,double strength){
        if(dir.horizontalDistanceSqr()>1e-6){e.knockback(strength,-dir.x,-dir.z);e.hurtMarked=true;}
    }
    private static void buffet(ServerPlayer p){
        var level=p.serverLevel();
        Vec3 origin=p.position().add(0,p.getBbHeight()*.63,0),look=p.getLookAngle().normalize();
        var victims=level.getEntitiesOfClass(LivingEntity.class,new AABB(origin,origin).inflate(REACH),e->{
            if(!enemy(p,e))return false;
            var contact=nearest(e.getBoundingBox(),origin);var offset=contact.subtract(origin);
            return offset.lengthSqr()<=REACH*REACH && (offset.lengthSqr()<.01||offset.normalize().dot(look)>=COS55)
                    && visible(p,origin,contact);
        });
        victims.sort(Comparator.comparingDouble((LivingEntity e)->nearest(e.getBoundingBox(),origin).distanceToSqr(origin)).thenComparingInt(LivingEntity::getId));
        int hits=0;
        for(var target:victims){
            if(hits==4)break;
            if(target.hurt(p.damageSources().playerAttack(p),2f)){
                hits++;var d=target.getBoundingBox().getCenter().subtract(origin);
                knock(target,d.horizontalDistanceSqr()<.001?look:d,.45);
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,10,0,false,false,true),p);
            }
        }
        level.playSound(null,p.blockPosition(),hits==0?SoundEvents.PHANTOM_FLAP:SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.65f,1.05f);
        Vec3 side=look.cross(new Vec3(0,1,0));
        if(side.lengthSqr()<.001)side=new Vec3(1,0,0);else side=side.normalize();
        for(int i=-2;i<=2;i++){
            Vec3 at=origin.add(look.scale(1.15-.12*Math.abs(i))).add(side.scale(i*.39));
            level.sendParticles(ParticleTypes.CLOUD,at.x,at.y,at.z,1,.06,.04,.06,.025);
        }
    }
    @SubscribeEvent public static void track(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer p){
            var r=ACTORS.get(p);
            if(r!=null && r.level==viewer.serverLevel() && r.cue!=Cue.NONE && authorized(p)
                    && r.level.getGameTime()-r.start<r.cue.duration)
                AngelCombatNetwork.sync(viewer,p,r.cue,r.serial,r.start,r.charge,r.direction);
        }
    }
    private static void forget(ServerPlayer p){var r=ACTORS.remove(p);if(r!=null)stopRun(p,r);LAST_REQUEST.remove(p);}
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p)forget(p);}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p)forget(p);}
    @SubscribeEvent public static void clone(PlayerEvent.Clone e){if(e.getOriginal() instanceof ServerPlayer p)forget(p);}
}
