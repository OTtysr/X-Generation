package dev.xgeneration.iceman;

import com.google.common.collect.MapMaker;
import java.util.Map;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

/** Human form trick: prepare the right fist, then spend the charge on a real empty-handed melee hit. */
public final class IceHumanFist {
    static final int CHARGE_COST=12, CHARGE_LIFE=240, REARM=25, FREEZE_DELAY=6;
    // Entity equality is network-ID based; respawn can reuse that ID. A fist, strike
    // or delayed freeze belongs only to the actual entity instance that earned it.
    private static final Map<ServerPlayer,Charge> CHARGES=new MapMaker().weakKeys().makeMap();
    private static final Map<ServerPlayer,Strike> STRIKES=new MapMaker().weakKeys().makeMap();
    private static final Map<LivingEntity,Frost> FROST=new MapMaker().weakKeys().makeMap();
    private static final class Charge {
        long until=-1, requested=-1, ready, lastAdvertised;
        boolean resolving;
        final ResourceKey<Level> world;
        Charge(ServerPlayer p){world=p.level().dimension();}
    }
    private record Strike(LivingEntity target,Vec3 direction,long tick) {}
    private record Frost(java.lang.ref.WeakReference<ServerPlayer> caster,ResourceKey<Level> world,long at) {}
    private IceHumanFist() {}

    private static boolean human(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !Iceman.iceForm(p) && Iceman.powered(p);
    }
    private static boolean readyHands(ServerPlayer p) {
        return p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty() && !p.isUsingItem();
    }

    /** Form/life transitions may end an old charge immediately, before server tick cleanup. */
    static void clear(ServerPlayer p,boolean notify) {
        Charge old=CHARGES.remove(p);
        STRIKES.remove(p);
        if (notify && old!=null && old.until>=0 && p.connection!=null && !p.hasDisconnected())
            IceStatus.fist(p,0);
    }

    static int remaining(ServerPlayer p) {
        Charge s=CHARGES.get(p);
        if (s==null || p.isRemoved() || !human(p) || s.world!=p.level().dimension()) return 0;
        return (int)Mth.clamp(s.until-p.level().getGameTime(),0L,CHARGE_LIFE);
    }

    static void request(ServerPlayer p) {
        if (!human(p) || !readyHands(p) || p.isPassenger() || p.isSleeping()) return;
        var s=CHARGES.get(p);
        if (s==null || s.world!=p.level().dimension()){
            s=new Charge(p);
            CHARGES.put(p,s);
        }
        long now=p.level().getGameTime();
        if (s.until>now) {
            // A repeated request cannot charge twice. It can recover a missed visual sync.
            if (now-s.lastAdvertised>=4) {
                IceStatus.fist(p,(int)(s.until-now));
                s.lastAdvertised=now;
            }
            return;
        }
        if (s.resolving || s.ready>now || Iceman.cold(p)<CHARGE_COST) return;
        // Physical sneak is server-authoritative. Give the vanilla sneak packet a
        // few ticks to arrive if shift and use were pressed in the same client tick.
        if (p.isShiftKeyDown()) arm(p,s,now);
        else s.requested=now+4;
    }

    private static void arm(ServerPlayer p,Charge s,long now) {
        s.requested=-1;
        if (CHARGES.get(p)!=s || s.world!=p.level().dimension() || s.until>now || s.ready>now || s.resolving ||
                !human(p) || !readyHands(p) || !p.isShiftKeyDown() || p.isPassenger() || p.isSleeping() ||
                !Iceman.useCombatCold(p,CHARGE_COST)) return;
        s.until=now+CHARGE_LIFE;
        s.lastAdvertised=now;
        IceStatus.fist(p,CHARGE_LIFE);
        Vec3 look=Vec3.directionFromRotation(0,p.getYRot());
        Vec3 side=new Vec3(-look.z,0,look.x);
        Vec3 palm=p.position().add(side.scale(.34)).add(look.scale(.30)).add(0,p.getBbHeight()*.46,0);
        p.level().playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,.52f,1.36f);
        IceStatus.sendFX(p.serverLevel(),14,palm,palm.add(look),true,p.getId(),.4f);
    }

    static boolean chargedReady(ServerPlayer p,LivingEntity target) {
        var s=CHARGES.get(p);
        return s!=null && !s.resolving && s.world==p.level().dimension() && s.until>p.level().getGameTime() &&
            !p.isSleeping() && readyHands(p) && human(p) && target.level()==p.level() &&
            !target.isSpectator() && IceCombat.canDamage(p,target);
    }

    static boolean chargedHit(ServerPlayer p,LivingEntity target,DamageSource source,float damage) {
        var s=CHARGES.get(p);
        if (s==null || !chargedReady(p,target) || source.getEntity()!=p || source.getDirectEntity()!=p ||
                !Float.isFinite(damage) || damage<=0) return target.hurt(source,damage);
        // Damage hooks may trigger another attack or end the player's form/life.
        // Only this exact still-live charge can be spent by its accepted primary hit.
        long armedUntil=s.until;
        float before=target.getHealth()+target.getAbsorptionAmount();
        boolean accepted;
        s.resolving=true;
        try {
            accepted=target.hurt(source,damage);
        } finally {
            s.resolving=false;
        }
        if (!accepted || target.getHealth()+target.getAbsorptionAmount()>=before ||
                CHARGES.get(p)!=s || s.until!=armedUntil || !human(p) ||
                s.world!=p.level().dimension() || target.level()!=p.level()) return accepted;
        long now=p.level().getGameTime();
        s.until=-1;
        s.ready=now+REARM;
        s.requested=-1;
        IceStatus.fist(p,0);
        Vec3 dir=target.position().subtract(p.position()).multiply(1,0,1).normalize();
        if (dir.lengthSqr()<.001) dir=Vec3.directionFromRotation(0,p.getYRot());
        STRIKES.put(p,new Strike(target,dir,now));
        return accepted;
    }

    /** Runs after the actual vanilla melee, including any sprint knockback. */
    public static void finish(Player actor,Entity attacked) {
        if (!(actor instanceof ServerPlayer p)) return;
        var strike=STRIKES.get(p);
        if (strike==null) return;
        if (strike.tick!=p.level().getGameTime()) {
            STRIKES.remove(p,strike);
            return;
        }
        // A nested, unrelated attack must never finalize the intended primary hit.
        if (strike.target!=attacked || !STRIKES.remove(p,strike)) return;
        LivingEntity target=strike.target;
        if (target.level()!=p.level()) return;
        if (target.isAlive()) {
            double resist=1-Mth.clamp(target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE),0,1);
            if (resist>0) {
                target.push(strike.direction.x*.86*resist,.12*resist,strike.direction.z*.86*resist);
                target.hurtMarked=true;
                if(target instanceof ServerPlayer pushed && pushed.connection!=null && !pushed.hasDisconnected())
                    pushed.connection.send(new ClientboundSetEntityMotionPacket(pushed));
            }
            if(target.canFreeze()) FROST.put(target,new Frost(new java.lang.ref.WeakReference<>(p),
                p.level().dimension(),p.level().getGameTime()+FREEZE_DELAY));
        }
        Vec3 at=target.position().add(0,target.getBbHeight()*.60,0);
        p.level().playSound(null,target.blockPosition(),SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,.94f,.96f);
        IceStatus.sendFX(p.serverLevel(),15,at,at.add(strike.direction),true,target.getId(),
            Mth.clamp(target.getBbWidth(),.70f,1.40f));
    }

    static void tick(TickEvent.ServerTickEvent e) {
        if(e.phase!=TickEvent.Phase.END) return;
        STRIKES.entrySet().removeIf(entry -> {
            var p=entry.getKey();
            return p==null || p.isRemoved() || entry.getValue().tick!=p.level().getGameTime();
        });
        CHARGES.entrySet().removeIf(entry -> {
            var p=entry.getKey();
            var s=entry.getValue();
            if (p==null || p.isRemoved() || p.hasDisconnected()) return true;
            if (!human(p) || p.level().dimension()!=s.world) {
                if(s.until>=0) IceStatus.fist(p,0);
                return true;
            }
            long now=p.level().getGameTime();
            if(s.requested>=now && p.isShiftKeyDown() && s.ready<=now && readyHands(p)) arm(p,s,now);
            else if(s.requested<now) s.requested=-1;
            if(s.until>=0 && s.until<=now){
                s.until=-1;
                IceStatus.fist(p,0);
            } else if(s.until>now && now-s.lastAdvertised>=48) {
                IceStatus.fist(p,(int)(s.until-now));
                s.lastAdvertised=now;
            }
            return s.until<0 && s.requested<0 && s.ready<=now;
        });
        FROST.entrySet().removeIf(entry -> {
            var target=entry.getKey();
            var frost=entry.getValue();
            if(target==null || !target.isAlive() || !target.canFreeze() || target.level().dimension()!=frost.world) return true;
            if (target.level().getGameTime()<frost.at) return false;
            var p=frost.caster.get();
            if(p!=null && p.isAlive() && !p.isRemoved() && !p.hasDisconnected() && p.level()==target.level() && Iceman.powered(p) &&
                    IceCombat.canDamage(p,target)) {
                target.setTicksFrozen(Math.max(target.getTicksFrozen(),target.getTicksRequiredToFreeze()));
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,36,6),p);
                IceShatter.coat(p,target);
            }
            return true;
        });
    }
}