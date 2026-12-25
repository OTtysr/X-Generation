package dev.xgeneration.angel;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.AngelFlightGene;
import dev.xgeneration.flight.FlightRegistry;
import java.util.Comparator;
import java.util.Map;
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
    public enum Action { BUFFET, CHARGE_BEGIN, CHARGE_RELEASE, CHARGE_CANCEL, HEAVY_SLASH, GUARD_BEGIN, GUARD_END, CARRY_TOGGLE, GUST_DEFLECT }
    public enum Cue {
        NONE(0), BUFFET_GROUND(12), BUFFET_AIR(12), DIVE_READY(12), DIVE_IMPACT(8), DIVE_RECOVER(6), DASH_CHARGE(Integer.MAX_VALUE), HEAVY_SLASH(22), WING_GUARD(Integer.MAX_VALUE), CARRY_HOLD(Integer.MAX_VALUE);
        public final int duration;
        Cue(int duration){ this.duration=duration; }
    }
    public static final int BUFFET_CD=12,DIVE_CD=24,HEAVY_CD=36,HEAVY_IMPACT=11,MAX_CHARGE=16;
    private static final double REACH=3.5, COS55=Math.cos(Math.toRadians(55));
    private static final double HEAVY_REACH=5.2, HEAVY_COS=Math.cos(Math.toRadians(75));
    private static final double RAM_MIN_SPEED=0.72, RAM_MAX_SPEED=3.5, PREDICT_MIN_SPEED=0.48;
    private static final int RAM_HIT_CD=14, RAM_IMMUNE_TICKS=10;
    private static final Map<ServerPlayer,Runtime> ACTORS=new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,RamState> RAM_STATE=new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,long[]> LAST_REQUEST=new MapMaker().weakKeys().makeMap();
    private static long nextSerial;

    private record DeferredHit(java.util.UUID attackerUuid, net.minecraft.world.damagesource.DamageSource source, float amount, long expireTick) {}

    private static final class RamState {
        ServerLevel level;
        Vec3 prevPos=Vec3.ZERO, lastVel=Vec3.ZERO;
        long prevTick=Long.MIN_VALUE;
        boolean prevGuard,prevGust,prevCarry,replayingDeferred;
        final java.util.HashMap<Integer,Long> hitUntil=new java.util.HashMap<>();
        final java.util.HashMap<java.util.UUID,Long> ramImmuneUntil=new java.util.HashMap<>();
        final java.util.ArrayList<DeferredHit> deferredHits=new java.util.ArrayList<>();
    }

    private static final class Runtime {
        ServerLevel level;
        long lastTick=Long.MIN_VALUE,buffetReady,diveReady,heavyReady,start,serial,dashToken;
        Cue cue=Cue.NONE;
        boolean delivered,gustOnly;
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

    /** Ordinary Angel owns bare-handed combat buttons; holding tools/items/blocks keeps full vanilla mining & use. */
    public static boolean ownsWorldInput(Player p){
        if(p==null || p.isRemoved() || !p.isAlive() || p.isSpectator() || !AngelFlightGene.hasGene(p)) return false;
        if(!p.getMainHandItem().isEmpty()) return false;
        var appearance=FlightRegistry.appearanceProfile(p);
        if(appearance==null || !AngelFlightGene.ID.equals(appearance.id()))return false;
        return !dev.xgeneration.hulk.GammaCombat.isFullyTransformed(p) && !dev.xgeneration.beast.Beast.appearance(p)
                && !net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,SUNSPOT,"black_form")
                && !net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,FERAL,"claws");
    }
    public static boolean freeToAttack(Player p){
        return ownsWorldInput(p) && authorized(p) && !p.isUsingItem() && !p.isSleeping() && !p.isSwimming()
                && !p.isInWaterOrBubble() && !p.isInLava() && !dev.xgeneration.storm.StormParalysis.active(p)
                && !dev.xgeneration.xavier.XavierAbility.restricted(p)
                && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p);
    }

    // Only suppress vanilla bare-handed entity punch so wing slashes don't double-hit;
    // block mining, breaking, and block/item/entity interactions stay fully usable.
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void vanillaAttack(net.minecraftforge.event.entity.player.AttackEntityEvent e){
        if(ownsWorldInput(e.getEntity()))e.setCanceled(true);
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
                &&p.containerMenu==p.inventoryMenu;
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
        if(action==Action.GUARD_END){
            if(r==null||r.cue!=Cue.WING_GUARD)return false;
            cue(p,r,Cue.NONE,now);return true;
        }
        if(action==Action.CARRY_TOGGLE){
            return AngelCarry.toggle(p);
        }
        if(!freeToAttack(p)&&action!=Action.GUARD_BEGIN&&action!=Action.GUST_DEFLECT || p.containerMenu!=p.inventoryMenu)return reject(p,r,action,now,"not-controllable/menu");
        if(action==Action.GUARD_BEGIN&&(!authorized(p)||!p.onGround()||p.isInWaterOrBubble()||p.isInLava()||p.isSwimming()))return false;
        if(action==Action.GUST_DEFLECT&&(!authorized(p)||p.isInWaterOrBubble()||p.isInLava()||p.isSwimming()))return false;
        if(r==null){r=new Runtime(p,now);ACTORS.put(p,r);}
        if(r.level!=p.serverLevel())return false;
        if(action==Action.GUARD_BEGIN){
            if(r.cue==Cue.DIVE_READY||r.cue==Cue.DASH_CHARGE)return false;
            if(r.cue!=Cue.WING_GUARD){
                r.charge=0;r.direction=Vec3.ZERO;
                cue(p,r,Cue.WING_GUARD,now);
                p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,0.55f,0.92f);
            }
            return true;
        }
        if(action==Action.GUST_DEFLECT){
            if(now<r.heavyReady)return false;
            r.heavyReady=now+24;r.delivered=false;r.gustOnly=true;
            r.direction=p.getLookAngle().normalize();
            cue(p,r,Cue.HEAVY_SLASH,now);
            p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,0.85f,0.65f);
            return true;
        }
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
        if(action==Action.HEAVY_SLASH){
            if(now<r.heavyReady||!p.onGround()||wingborne(p,8))return reject(p,r,action,now,now<r.heavyReady?"heavy-cooldown":"heavy-not-grounded");
            r.heavyReady=now+HEAVY_CD;r.delivered=false;r.gustOnly=false;
            r.direction=p.getLookAngle().normalize();
            cue(p,r,Cue.HEAVY_SLASH,now);
            p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,.85f,.62f);
            return true;
        }
        if(now<r.diveReady||!wingborne(p,8))return reject(p,r,action,now,now<r.diveReady?"cooldown":"begin-not-wingborne");
        LOG.info("[AngelDash] server charge actor={} tick={} pose={}",p.getId(),now,reported(p,8));
        cue(p,r,Cue.DASH_CHARGE,now);return true;
    }
    static void setCarryCue(ServerPlayer p,boolean carrying){
        long now=p.serverLevel().getGameTime();
        Runtime r=ACTORS.computeIfAbsent(p,k->new Runtime(p,now));
        if(carrying){
            if(r.cue==Cue.NONE||r.cue==Cue.CARRY_HOLD)cue(p,r,Cue.CARRY_HOLD,now);
        }else if(r.cue==Cue.CARRY_HOLD){
            cue(p,r,Cue.NONE,now);
        }
    }
    private static void cue(ServerPlayer p,Runtime r,Cue cue,long now){cueWithSerial(p,r,cue,now,++nextSerial);}
    private static void cueWithSerial(ServerPlayer p,Runtime r,Cue cue,long now,long serial){
        r.cue=cue;r.start=now;r.serial=serial;
        AngelCombatNetwork.broadcast(p,cue,r.serial,now,r.charge,r.direction);
    }
    private static void stopRun(ServerPlayer p,Runtime r){
        if(r.dashToken!=0){long token=r.dashToken;r.dashToken=0;AngelDashMotion.stop(p);AngelCombatNetwork.dash(p,token,2,p.position());}
    }
    /** Prevent a carried entity from attacking Angel, and apply per-entity ±0.5s ramming immunity (with predictive pre-impact deferral). */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
    public static void onCarriedAttack(net.minecraftforge.event.entity.living.LivingAttackEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p))return;
        if(e.getSource().is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))return;
        LivingEntity attacker=e.getSource().getEntity() instanceof LivingEntity le?le
                :(e.getSource().getDirectEntity() instanceof LivingEntity de?de:null);
        if(attacker==null || attacker==p)return;
        if(AngelCarry.isCarriedBy(p,attacker)){
            e.setCanceled(true);
            return;
        }
        if(!authorized(p))return;
        RamState s=RAM_STATE.computeIfAbsent(p,k->new RamState());
        if(s.replayingDeferred)return;
        long now=p.serverLevel().getGameTime();
        Long immuneUntil=s.ramImmuneUntil.get(attacker.getUUID());
        if(immuneUntil!=null && immuneUntil>=now){
            e.setCanceled(true);
            return;
        }
        if(predictCollision(p,s,attacker)){
            s.deferredHits.add(new DeferredHit(attacker.getUUID(),e.getSource(),e.getAmount(),now+RAM_IMMUNE_TICKS));
            e.setCanceled(true);
        }
    }

    /** Record a confirmed ram/dash impact: forgive any pre-impact deferred hits from target and grant 0.5s post-impact immunity against target only. */
    private static void onRamImpact(RamState s,LivingEntity target,long now){
        var uuid=target.getUUID();
        s.ramImmuneUntil.put(uuid,now+RAM_IMMUNE_TICKS);
        if(!s.deferredHits.isEmpty())s.deferredHits.removeIf(h->h.attackerUuid().equals(uuid));
    }

    /** Predict whether Angel's current high-speed flight or dash trajectory will collide with attacker within the next 0.5s (10 ticks). */
    private static boolean predictCollision(ServerPlayer p,RamState s,LivingEntity attacker){
        if(!enemy(p,attacker))return false;
        if(p.onGround()||p.isInWaterOrBubble()||p.isInLava()||p.isSwimming()||p.isPassenger())return false;
        Runtime r=ACTORS.get(p);
        Vec3 vel;
        if(r!=null && r.cue==Cue.DIVE_READY && r.direction.lengthSqr()>0.25){
            vel=r.direction.normalize().scale(1.65);
        } else {
            vel=s.lastVel;
            if(vel.lengthSqr()<PREDICT_MIN_SPEED*PREDICT_MIN_SPEED)return false;
        }
        Vec3 start=p.getBoundingBox().getCenter();
        Vec3 end=start.add(vel.scale(RAM_IMMUNE_TICKS));
        AABB inflated=attacker.getBoundingBox().inflate(p.getBbWidth()*0.65+0.85,p.getBbHeight()*0.5+0.65,p.getBbWidth()*0.65+0.85);
        if(inflated.contains(start))return true;
        if(inflated.clip(start,end).isPresent())return true;
        Vec3 toTarget=attacker.getBoundingBox().getCenter().subtract(start);
        return toTarget.lengthSqr()<=9.0 && toTarget.dot(vel)>0;
    }

    /** Wing Guard frontal damage reduction (72% reduction within 110-deg frontal cone; flank/back bypasses). */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGH)
    public static void onGuardHurt(net.minecraftforge.event.entity.living.LivingHurtEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p) || !isGuarding(p))return;
        var src=e.getSource();
        if(src.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY))return;
        Vec3 from=src.getSourcePosition();
        if(from!=null){
            Vec3 toSrc=from.subtract(p.position());
            Vec3 look=p.getLookAngle();
            Vec3 flatLook=new Vec3(look.x,0,look.z);
            Vec3 flatSrc=new Vec3(toSrc.x,0,toSrc.z);
            if(flatLook.lengthSqr()>1e-4 && flatSrc.lengthSqr()>1e-4
                    && flatLook.normalize().dot(flatSrc.normalize()) < Math.cos(Math.toRadians(60))){
                return; // Behind or flanked: wings only guard the front!
            }
        }
        e.setAmount(e.getAmount()*0.28f);
        p.level().playSound(null,p.blockPosition(),SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,0.75f,1.25f);
    }

    /** Wing Guard blocks frontal projectiles (arrows, fireballs, tridents, etc.). */
    @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGH)
    public static void onGuardProjectile(net.minecraftforge.event.entity.ProjectileImpactEvent e){
        if(!(e.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult hit))return;
        if(!(hit.getEntity() instanceof ServerPlayer p) || !isGuarding(p))return;
        var proj=e.getProjectile();
        Vec3 toProj=proj.position().subtract(p.position());
        Vec3 flatLook=new Vec3(p.getLookAngle().x,0,p.getLookAngle().z);
        Vec3 flatProj=new Vec3(toProj.x,0,toProj.z);
        if(flatLook.lengthSqr()>1e-4 && flatProj.lengthSqr()>1e-4
                && flatLook.normalize().dot(flatProj.normalize()) < Math.cos(Math.toRadians(65)))return;
        e.setCanceled(true);
        Vec3 bounce=p.getLookAngle().normalize().scale(Math.max(0.65,proj.getDeltaMovement().length()*0.75));
        proj.setDeltaMovement(bounce.x,Math.max(0.15,bounce.y),bounce.z);
        proj.hurtMarked=true;
        p.level().playSound(null,p.blockPosition(),SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,0.85f,1.15f);
    }

    public static boolean isGuarding(ServerPlayer p){
        Runtime r=ACTORS.get(p);
        return r!=null && r.cue==Cue.WING_GUARD && authorized(p) && !p.isInWaterOrBubble() && !p.isInLava();
    }

    /** Abort an inherited shield/bow without releasing it, poll Palladium ability slots, and evaluate feather fall, carry, and ramming. */
    @SubscribeEvent public static void playerItem(TickEvent.PlayerTickEvent e){
        if(e.phase==TickEvent.Phase.END && e.player instanceof ServerPlayer p){
            if(p.isUsingItem() && ownsWorldInput(p))p.stopUsingItem();
            if(authorized(p)){
                // Feather Fall passive: White-Wing Angel never takes lethal fall damage when able to spread wings.
                if(!p.onGround() && !p.isInWaterOrBubble() && !p.isInLava() && !p.isSwimming()){
                    p.fallDistance=0f;
                }
                pollPalladiumAbilities(p);
            }
            AngelCarry.tick(p);
            ramTick(p);
        }
    }
    private static void pollPalladiumAbilities(ServerPlayer p){
        RamState s=RAM_STATE.computeIfAbsent(p,k->new RamState());
        boolean guardNow=net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,AngelFlightGene.ID,"wing_guard");
        boolean gustNow=net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,AngelFlightGene.ID,"wing_gust");
        boolean carryNow=net.threetag.palladium.power.ability.AbilityUtil.isEnabled(p,AngelFlightGene.ID,"aerial_carry");
        if(guardNow && !s.prevGuard) request(p,Action.GUARD_BEGIN);
        else if(!guardNow && s.prevGuard) request(p,Action.GUARD_END);
        if(gustNow && !s.prevGust) request(p,Action.GUST_DEFLECT);
        if(carryNow && !s.prevCarry) request(p,Action.CARRY_TOGGLE);
        s.prevGuard=guardNow; s.prevGust=gustNow; s.prevCarry=carryNow;
    }
    /** High-speed flight collision damage: once flight speed exceeds RAM_MIN_SPEED, ramming enemies deals speed-scaled damage. */
    private static void ramTick(ServerPlayer p){
        if(!authorized(p)){RAM_STATE.remove(p);return;}
        var level=p.serverLevel();
        long now=level.getGameTime();
        RamState s=RAM_STATE.computeIfAbsent(p,k->new RamState());
        Vec3 cur=p.position();
        boolean airborne=!p.onGround()&&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.isSwimming()&&!p.isPassenger();
        Runtime r=ACTORS.get(p);
        boolean inDash=r!=null&&r.cue==Cue.DIVE_READY;
        if(s.level==level && s.prevTick==now-1){
            s.lastVel=cur.subtract(s.prevPos);
        } else {
            s.lastVel=Vec3.ZERO;
        }
        if(airborne && !inDash && s.level==level && s.prevTick==now-1){
            Vec3 step=s.lastVel;
            double speed=step.length();
            if(speed>=RAM_MIN_SPEED && speed<=RAM_MAX_SPEED){
                Vec3 dir=step.scale(1.0/speed);
                float dmg=(float)Mth.clamp(3.0+(speed-RAM_MIN_SPEED)*10.0,3.0,14.0);
                double kb=Mth.clamp(0.45+(speed-RAM_MIN_SPEED)*0.85,0.45,1.35);
                AABB sweep=p.getBoundingBox().expandTowards(step.scale(-1.0)).inflate(0.35);
                var victims=level.getEntitiesOfClass(LivingEntity.class,sweep,e->enemy(p,e));
                if(!s.hitUntil.isEmpty())s.hitUntil.values().removeIf(t->t<=now);
                boolean hitAny=false;
                for(var target:victims){
                    onRamImpact(s,target,now);
                    Long until=s.hitUntil.get(target.getId());
                    if(until!=null && until>now)continue;
                    if(target.hurt(p.damageSources().playerAttack(p),dmg)){
                        s.hitUntil.put(target.getId(),now+RAM_HIT_CD);
                        knock(target,dir,kb);
                        target.push(0,Mth.clamp(0.14+(speed-RAM_MIN_SPEED)*0.22,0.14,0.34),0);
                        hitAny=true;
                    }
                }
                if(hitAny){
                    level.playSound(null,p.blockPosition(),
                            speed>=1.15?SoundEvents.PLAYER_ATTACK_CRIT:SoundEvents.PLAYER_ATTACK_KNOCKBACK,
                            SoundSource.PLAYERS,0.85f,(float)Mth.clamp(0.85+(speed-RAM_MIN_SPEED)*0.35,0.85,1.35));
                }
            }
        }
        if(!s.ramImmuneUntil.isEmpty())s.ramImmuneUntil.values().removeIf(t->t<now);
        if(!s.deferredHits.isEmpty()){
            var it=s.deferredHits.iterator();
            while(it.hasNext()){
                var h=it.next();
                if(now>=h.expireTick()){
                    it.remove();
                    if(p.isAlive() && !p.isRemoved() && s.level==level){
                        s.replayingDeferred=true;
                        try{ p.hurt(h.source(),h.amount()); }
                        finally{ s.replayingDeferred=false; }
                    }
                }
            }
        }
        s.level=level;s.prevPos=cur;s.prevTick=now;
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
        if(r.cue==Cue.WING_GUARD){
            if(wingborne(p,8)||p.isInWaterOrBubble()||p.isInLava()||p.isSwimming()||p.containerMenu!=p.inventoryMenu){
                cue(p,r,Cue.NONE,now);
            }
            return;
        }
        if(r.cue==Cue.CARRY_HOLD){
            if(!AngelCarry.isCarrying(p))cue(p,r,Cue.NONE,now);
            return;
        }
        if(!freeToAttack(p)||p.containerMenu!=p.inventoryMenu){if(r.cue==Cue.DASH_CHARGE||r.cue==Cue.DIVE_READY)LOG.info("[AngelDash] server cancel actor={} tick={} cue={} reason=control/menu {}",p.getId(),now,r.cue,gates(p));stopRun(p,r);cue(p,r,Cue.NONE,now);return;}
        if(r.cue==Cue.DASH_CHARGE){
            if(!wingborne(p,24)||age>=Cue.DASH_CHARGE.duration){
                if(age>=2 && !p.isInWaterOrBubble() && !p.isInLava()){
                    r.charge=(int)Mth.clamp(age,0L,(long)MAX_CHARGE);
                    r.direction=p.getLookAngle().normalize();long token=++nextSerial;
                    var plan=AngelDashMotion.start(p,r.charge,token); r.launch=p.position();r.range=plan.range();r.firstStep=true;
                    r.dashToken=token;r.diveReady=now+DIVE_CD;
                    cueWithSerial(p,r,Cue.DIVE_READY,now,token);
                    AngelCombatNetwork.dash(p,token,0,p.position());
                    p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,.55f,.78f);
                } else {
                    LOG.info("[AngelDash] server cancel actor={} tick={} held={} reason=lost-flight {}",p.getId(),now,age,gates(p));r.charge=0;cue(p,r,Cue.NONE,now);
                }
            }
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
                if(hit!=null && enemy(p,hit))onRamImpact(RAM_STATE.computeIfAbsent(p,k->new RamState()),hit,now);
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
        if(r.cue==Cue.HEAVY_SLASH&&!r.delivered&&age>=HEAVY_IMPACT-1&&age<r.cue.duration){
            r.delivered=true;
            if(r.gustOnly){
                Vec3 aim=p.getLookAngle();
                wingGust(p,aim.lengthSqr()>0.25?aim.normalize():r.direction);
                p.level().playSound(null,p.blockPosition(),SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,1.0f,0.72f);
            } else {
                heavySlash(p,r.direction);
            }
        }
        if(age>=r.cue.duration)r.cue=Cue.NONE;
    }
    private static boolean enemy(ServerPlayer p,LivingEntity e){
        if(e==p || AngelCarry.isCarriedBy(p,e) || !e.isAlive() || e.isRemoved() || e.isSpectator() || !e.isPickable() || e.isInvulnerable()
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
    }
    /** Heavy two-wing slash + physical Wing Gust: broad frontal sweep, deflects projectiles, extinguishes fire. */
    private static void heavySlash(ServerPlayer p,Vec3 cachedLook){
        var level=p.serverLevel();
        Vec3 aim=p.getLookAngle();
        if(!Double.isFinite(aim.lengthSqr())||aim.lengthSqr()<.5)aim=cachedLook;
        final Vec3 look=aim.normalize();
        Vec3 origin=p.position().add(0,p.getBbHeight()*.63,0);
        var targets=level.getEntitiesOfClass(LivingEntity.class,new AABB(origin,origin).inflate(HEAVY_REACH),e->{
            if(!enemy(p,e))return false;
            var contact=nearest(e.getBoundingBox(),origin);var offset=contact.subtract(origin);
            return offset.lengthSqr()<=HEAVY_REACH*HEAVY_REACH
                    && (offset.lengthSqr()<.01||offset.normalize().dot(look)>=HEAVY_COS)&&visible(p,origin,contact);
        });
        targets.sort(Comparator.comparingDouble((LivingEntity e)->nearest(e.getBoundingBox(),origin).distanceToSqr(origin)).thenComparingInt(LivingEntity::getId));
        int hits=0;
        for(var target:targets){
            if(hits==8)break;
            if(target.hurt(p.damageSources().playerAttack(p),5.5f)){
                hits++;var d=target.getBoundingBox().getCenter().subtract(origin);
                knock(target,d.horizontalDistanceSqr()<.001?look:d,1.05);
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,22,1,false,false,true),p);
            }
        }
        wingGust(p,look);
        level.playSound(null,p.blockPosition(),hits==0?SoundEvents.PHANTOM_FLAP:SoundEvents.PLAYER_ATTACK_STRONG,SoundSource.PLAYERS,.95f,.72f);
    }

    /** Physical Wing Gust: strongly blows back ALL movable entities (mobs, players, items, boats, TNT, projectiles) and extinguishes fire. */
    private static void wingGust(ServerPlayer p,Vec3 look){
        var level=p.serverLevel();
        Vec3 origin=p.position().add(0,p.getBbHeight()*.63,0);
        double gustRange=7.0, gustCos=Math.cos(Math.toRadians(85));
        int deflected=0;
        var entities=level.getEntities(p,new AABB(origin,origin).inflate(gustRange),
                e->e.isAlive() && !e.isRemoved() && !e.isSpectator()
                        && !(e instanceof net.minecraft.world.entity.decoration.HangingEntity)
                        && !(e instanceof LivingEntity le && AngelCarry.isCarriedBy(p,le)));
        for(var entity:entities){
            Vec3 off=entity.getBoundingBox().getCenter().subtract(origin);
            if(off.lengthSqr()>gustRange*gustRange)continue;
            if(off.lengthSqr()>0.04 && off.normalize().dot(look)<gustCos)continue;
            if(entity instanceof net.minecraft.world.entity.projectile.Projectile proj){
                double spd=Math.max(1.25,proj.getDeltaMovement().length()*1.35);
                proj.setOwner(p);
                proj.setDeltaMovement(look.scale(spd));
                proj.hurtMarked=true;
                deflected++;
            } else {
                Vec3 pushDir=off.horizontalDistanceSqr()>1e-4?off.normalize():look;
                double falloff=1.0-0.35*(off.length()/gustRange);
                Vec3 blast=new Vec3(pushDir.x*1.45*falloff,Math.max(0.32,0.42*falloff),pushDir.z*1.45*falloff);
                entity.setDeltaMovement(entity.getDeltaMovement().scale(0.25).add(blast));
                entity.hurtMarked=true;
            }
        }
        if(deflected>0){
            level.playSound(null,p.blockPosition(),SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,0.85f,1.35f);
        }
        // Extinguish fire blocks in front of the player
        var center=net.minecraft.core.BlockPos.containing(origin.add(look.scale(2.5)));
        boolean putOut=false;
        for(int dx=-2;dx<=2;dx++)for(int dy=-1;dy<=2;dy++)for(int dz=-2;dz<=2;dz++){
            var bp=center.offset(dx,dy,dz);
            var bs=level.getBlockState(bp);
            if(bs.is(net.minecraft.world.level.block.Blocks.FIRE)||bs.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)){
                level.removeBlock(bp,false);
                putOut=true;
            }
        }
        if(p.isOnFire()){p.clearFire();putOut=true;}
        if(putOut){
            level.playSound(null,p.blockPosition(),SoundEvents.FIRE_EXTINGUISH,SoundSource.PLAYERS,0.65f,1.2f);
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
    private static void forget(ServerPlayer p){var r=ACTORS.remove(p);if(r!=null)stopRun(p,r);LAST_REQUEST.remove(p);RAM_STATE.remove(p);AngelCarry.forget(p);}
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p)forget(p);}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p)forget(p);}
    @SubscribeEvent public static void clone(PlayerEvent.Clone e){if(e.getOriginal() instanceof ServerPlayer p)forget(p);}
}
