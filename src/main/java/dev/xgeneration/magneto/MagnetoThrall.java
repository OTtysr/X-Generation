package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.apocalypse.Apocalypse;
import dev.xgeneration.sentinel.HeavySentinel;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.ForgeHooks;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.power.PowerManager;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/** Server-only temporary allegiance. Never change NoAI, owner tags, teams, loot, or serialized goals. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoThrall {
    static final int DURATION = 600, LIMIT = 3, RECOVERY = 200;
    private static final Map<Mob,Lease> ACTIVE = new HashMap<>();
    private static final Map<Mob,Long> RECOVERING = new WeakHashMap<>();
    private static final Map<Projectile,UUID> SHOTS = new WeakHashMap<>();
    private static final TagKey<EntityType<?>> IMMUNE = TagKey.create(Registries.ENTITY_TYPE, XGeneration.id("magnetic_control_immune"));
    private static final TagKey<EntityType<?>> COMMON_BOSSES = TagKey.create(Registries.ENTITY_TYPE, new ResourceLocation("c", "bosses"));
    private static final DustParticleOptions MAGENTA = new DustParticleOptions(new Vector3f(.76f,.37f,1f),.78f);
    private MagnetoThrall() {}

    private static final class Lease {
        final ServerPlayer owner;
        final Mob mob;
        final ServerLevel level;
        final LivingEntity before;
        final long end;
        final boolean brain;
        final LivingEntity oldBrainTarget;
        final long oldBrainUntil;
        final UUID anger;
        final int angerTime;
        LivingEntity focus;
        Lease(ServerPlayer p, Mob m) {
            owner=p; mob=m; level=p.serverLevel(); before=m.getTarget(); end=level.getGameTime()+DURATION;
            brain=m.getBrain().checkMemory(MemoryModuleType.ATTACK_TARGET,MemoryStatus.REGISTERED);
            oldBrainTarget=brain?m.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null):null;
            oldBrainUntil=oldBrainTarget==null?0:m.getBrain().getTimeUntilExpiry(MemoryModuleType.ATTACK_TARGET);
            anger=m instanceof NeutralMob n?n.getPersistentAngerTarget():null;
            angerTime=m instanceof NeutralMob n?n.getRemainingPersistentAngerTime():0;
        }
    }

    private static boolean unlocked(ServerPlayer p) {
        return p!=null && p.isAlive() && !p.isSpectator() && !p.isRemoved()
            && MagnetoProgression.level(p)>=3
            && PowerManager.getPowerHandler(p).map(h->h.getPowerHolders().get(MagnetoPreview.POWER_ID))
                .filter(h->!h.isInvalid()).map(h->h.getAbilities().get("magnetic_thrall"))
                .map(a->a.isUnlocked() && !PalladiumConfig.Server.isAbilityDisabled(a.getReference())).orElse(false);
    }
    private static boolean friendly(Entity a, Entity b) {
        return a==b || a.isAlliedTo(b) || b.isAlliedTo(a);
    }
    /** True only for this power's already-bonded allies, including a teammate's thralls. */
    public static boolean alliedTo(ServerPlayer owner, LivingEntity target) {
        if (owner==null || !(target instanceof Mob m)) return false;
        Lease b=ACTIVE.get(m);
        return b!=null && friendly(owner,b.owner);
    }

    private static boolean reserved(Mob m) {
        return m.isNoAi() || m.isInvulnerable() || m.isPassenger() || m.isVehicle() || m.isLeashed()
            || (m instanceof OwnableEntity original && original.getOwnerUUID()!=null)
            || (m instanceof AbstractHorse h && h.isTamed())
            || m.getPersistentData().contains("VenomMinion") || m.getPersistentData().contains("XG_XavierAstralReturn")
            || Apocalypse.externallyControlled(m) || MagneticHand.holding(m) || MagneticCurtain.controls(m);
    }
    private static boolean eligibleBody(Mob m) {
        if (m.getType().is(Tags.EntityTypes.BOSSES) || m.getType().is(COMMON_BOSSES) || m.getType().is(IMMUNE)
                || m instanceof EnderDragon || m instanceof WitherBoss) return false;
        return m instanceof IronGolem || (m instanceof HeavySentinel s && s.availableForMagneto())
                || m.getMobType()==MobType.UNDEAD;
    }
    public static boolean canConvert(ServerPlayer owner, LivingEntity target) {
        if (!(target instanceof Mob m) || m.level()!=ownerLevel(owner) || !m.isAlive() || m.isRemoved()
                || m.isSpectator() || !eligibleBody(m) || ACTIVE.containsKey(m)
                || RECOVERING.getOrDefault(m,0L)>m.level().getGameTime() || !unlocked(owner)
                || friendly(owner,m) || reserved(m)) return false;
        int count=0;
        for (Lease b:ACTIVE.values()) if (b.owner==owner && ++count>=LIMIT) return false;
        return true;
    }
    private static ServerLevel ownerLevel(ServerPlayer owner) { return owner==null?null:owner.serverLevel(); }

    /** Called only from a non-cancelled, direct body hit of the real Skill 2 orb. Never refresh an existing lease. */
    public static boolean tryConvert(ServerPlayer owner, LivingEntity target) {
        if (!canConvert(owner,target)) return false;
        Mob m=(Mob)target;
        Lease b=new Lease(owner,m);
        ACTIVE.put(m,b);
        m.setTarget(null);
        if (b.brain) m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        m.getNavigation().stop();
        if (m instanceof HeavySentinel s) s.setMagneticallyCommanded(true);
        chooseFocus(b);
        b.level.sendParticles(MAGENTA,m.getX(),m.getY(.8),m.getZ(),9,m.getBbWidth()*.35,.25,m.getBbWidth()*.35,.015);
        b.level.playSound(null,m.blockPosition(),SoundEvents.AMETHYST_BLOCK_RESONATE,
                SoundSource.PLAYERS,.7f,.75f);
        return true;
    }
    private static boolean possibleEnemy(ServerPlayer p, LivingEntity x) {
        if (x==null || x.level()!=p.level() || !x.isAlive() || x.isRemoved() || x.isSpectator() || x.isInvulnerable()
                || friendly(p,x) || alliedTo(p,x)) return false;
        if (x instanceof ServerPlayer other) {
            return !other.isCreative() && p.serverLevel().getServer().isPvpAllowed() && p.canHarmPlayer(other);
        }
        if (x instanceof Mob mob && (Apocalypse.externallyControlled(mob) || mob.getPersistentData().contains("VenomMinion"))) return false;
        return !(x instanceof OwnableEntity pet && pet.getOwnerUUID()!=null)
                && !(x instanceof AbstractHorse h && h.isTamed());
    }
    private static boolean near(Lease b, LivingEntity x) {
        return x!=b.mob && possibleEnemy(b.owner,x) && b.mob.distanceToSqr(x)<=32*32
            && b.owner.distanceToSqr(x)<=48*48 && !friendly(b.mob,x);
    }
    private static boolean defending(ServerPlayer p, LivingEntity x) {
        return (p.getLastHurtByMob()==x && p.tickCount-p.getLastHurtByMobTimestamp()<100)
            || (p.getLastHurtMob()==x && p.tickCount-p.getLastHurtMobTimestamp()<100);
    }
    private static boolean intended(Lease b, LivingEntity x) {
        return near(b,x) && (defending(b.owner,x) || (x instanceof Mob m && (m instanceof Enemy || m.getTarget()==b.owner)));
    }
    private static void chooseFocus(Lease b) {
        Mob m=b.mob;
        LivingEntity victim=b.owner.getLastHurtByMob();
        if (!near(b,victim) || !defending(b.owner,victim)) victim=b.owner.getLastHurtMob();
        if (!near(b,victim) || !defending(b.owner,victim)) {
            victim=null;
            double best=20*20;
            for (Mob other:b.level.getEntitiesOfClass(Mob.class,m.getBoundingBox().inflate(20),x->x!=m && intended(b,x))) {
                double d=m.distanceToSqr(other);
                if (d<best && m.hasLineOfSight(other)) { best=d; victim=other; }
            }
        }
        b.focus=victim;
        if (m.getTarget()!=victim) m.setTarget(victim);
        // Brain-driven undead (e.g. zoglins) don't use the ordinary target field for combat.
        if (b.brain && m.getBrain().getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null)!=victim) {
            var change=ForgeHooks.onLivingChangeTarget(m,victim,LivingChangeTargetEvent.LivingTargetType.BEHAVIOR_TARGET);
            if (!change.isCanceled()) {
                if (victim!=null && change.getNewTarget()==victim) m.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET,victim);
                else m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
            }
        }
    }
    private static void release(Lease b) {
        if (!ACTIVE.remove(b.mob,b)) return;
        Mob m=b.mob;
        if (m instanceof HeavySentinel s) s.setMagneticallyCommanded(false);
        long elapsed=Math.max(0L,b.level.getGameTime()-(b.end-DURATION));
        if (b.brain) {
            LivingEntity prev=b.oldBrainTarget;
            if (prev!=null && prev.isAlive() && !prev.isRemoved() && prev.level()==m.level() && b.oldBrainUntil>elapsed) {
                if (b.oldBrainUntil==Long.MAX_VALUE) m.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET,prev);
                else m.getBrain().setMemoryWithExpiry(MemoryModuleType.ATTACK_TARGET,prev,b.oldBrainUntil-elapsed);
            } else m.getBrain().eraseMemory(MemoryModuleType.ATTACK_TARGET);
        }
        if (m instanceof NeutralMob n) {
            int left=(int)Math.max(0,b.angerTime-elapsed);
            n.setPersistentAngerTarget(left==0?null:b.anger);
            n.setRemainingPersistentAngerTime(left);
        }
        if (m.isRemoved() || !m.isAlive()) return;
        RECOVERING.put(m,b.level.getGameTime()+RECOVERY);
        m.getNavigation().stop();
        if (m.getTarget()==b.focus || m.getTarget()==null) {
            LivingEntity prev=b.before;
            m.setTarget(prev!=null && !prev.isRemoved() && prev.isAlive() && prev.level()==m.level() ? prev : null);
        }
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent e) {
        if (e.phase!=TickEvent.Phase.START || !(e.level instanceof ServerLevel level) || ACTIVE.isEmpty()) return;
        for (Lease b:List.copyOf(ACTIVE.values())) {
            if (b.level!=level) continue;
            Mob m=b.mob; long now=level.getGameTime();
            if (b.end<=now || !m.isAlive() || m.isRemoved() || !unlocked(b.owner)
                    || b.owner.level()!=level || reserved(m) || !eligibleBody(m)
                    || level.getServer().getPlayerList().getPlayer(b.owner.getUUID())!=b.owner) {
                release(b); continue;
            }
            if ((now+m.getId())%6==0) {
                chooseFocus(b);
                if (b.focus==null && m.distanceToSqr(b.owner)>7*7 && m.distanceToSqr(b.owner)<40*40) {
                    m.getNavigation().moveTo(b.owner,1.05);
                }
            }
            // Undead horses have no attack goal or guaranteed ATTACK_DAMAGE attribute.
            if (m instanceof AbstractHorse && b.focus!=null && m.getTarget()==b.focus && intended(b,b.focus)) {
                if (now%6==0) m.getNavigation().moveTo(b.focus,1.1);
                if ((now+m.getId())%24==0 && m.distanceToSqr(b.focus)<6 && m.hasLineOfSight(b.focus)) {
                    if (m.getAttribute(Attributes.ATTACK_DAMAGE)!=null) m.doHurtTarget(b.focus);
                    else b.focus.hurt(m.damageSources().mobAttack(m),3f);
                }
            }
            if ((now+m.getId())%20==0) level.sendParticles(MAGENTA,m.getX(),m.getY(.9)+.1,m.getZ(),3,.25,.10,.25,.01);
        }
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void changeTarget(LivingChangeTargetEvent e) {
        if (!(e.getEntity() instanceof Mob m) || !(m.level() instanceof ServerLevel)) return;
        Lease b=ACTIVE.get(m); LivingEntity x=e.getNewTarget();
        if (b!=null && x!=null && (x!=b.focus || !intended(b,x))) {
            if (b.focus!=null && intended(b,b.focus)) e.setNewTarget(b.focus);
            else e.setCanceled(true);
        }
    }
    @SubscribeEvent public static void projectile(EntityJoinLevelEvent e) {
        if (!(e.getLevel() instanceof ServerLevel) || !(e.getEntity() instanceof Projectile shot) || !(shot.getOwner() instanceof Mob m)) return;
        Lease b=ACTIVE.get(m);
        if (b!=null) SHOTS.put(shot,b.owner.getUUID());
    }
    @SubscribeEvent(priority=EventPriority.HIGH) public static void protect(LivingAttackEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel level)) return;
        Lease b=e.getSource().getEntity() instanceof Mob m ? ACTIVE.get(m) : null;
        UUID arrowOwner=e.getSource().getDirectEntity() instanceof Projectile arrow ? SHOTS.get(arrow) : null;
        if (b==null && arrowOwner==null) return;
        ServerPlayer p=arrowOwner==null?b.owner:level.getServer().getPlayerList().getPlayer(arrowOwner);
        LivingEntity victim=e.getEntity();
        if (p==null || !possibleEnemy(p,victim) || (b!=null && (b.mob==victim || !intended(b,victim)))
                || (victim instanceof ServerPlayer && !defending(p,victim))
                || MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p,victim))) e.setCanceled(true);
    }
    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if (!(e.getLevel() instanceof ServerLevel)) return;
        if (e.getEntity() instanceof Mob m) {
            Lease b=ACTIVE.get(m); if (b!=null) release(b);
            RECOVERING.remove(m);
        } else if (e.getEntity() instanceof ServerPlayer p) {
            for (Lease b:List.copyOf(ACTIVE.values())) if (b.owner==p) release(b);
        } else if (e.getEntity() instanceof Projectile shot) SHOTS.remove(shot);
    }
    @SubscribeEvent(priority=EventPriority.LOWEST) public static void death(LivingDeathEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel)) return;
        if (e.getEntity() instanceof Mob m) {
            Lease b=ACTIVE.get(m); if (b!=null) release(b);
        } else if (e.getEntity() instanceof ServerPlayer p) {
            for (Lease b:List.copyOf(ACTIVE.values())) if (b.owner==p) release(b);
        }
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent e) {
        for (Lease b:List.copyOf(ACTIVE.values())) release(b);
        RECOVERING.clear(); SHOTS.clear();
    }
}
