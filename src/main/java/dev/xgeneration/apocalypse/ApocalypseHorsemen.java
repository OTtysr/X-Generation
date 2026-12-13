package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.*;

/** Four temporary bonds. Never replace a mob, disable its AI, rewrite its team or edit its equipment. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ApocalypseHorsemen {
    private static final String TIMER = "XGenerationApocalypseBlessUntil";
    private static final String OWNER = "XGenerationHorsemanArrow";
    private static final int LIMIT = 4, RANGE = 30;
    private static final DustParticleOptions GOLD = new DustParticleOptions(new Vector3f(1f,.69f,.16f),1.05f);
    private static final DustParticleOptions BLUE = new DustParticleOptions(new Vector3f(.14f,.45f,1f),1.25f);
    private static final Map<UUID, Bond> BONDS = new HashMap<>();
    private static final Map<UUID, List<Bond>> SQUADS = new HashMap<>();

    private ApocalypseHorsemen() {}

    private static final class Bond {
        final ServerPlayer owner;
        final Mob mob;
        final String spell;
        long nextAttack;
        Bond(ServerPlayer owner, Mob mob) {
            this.owner = owner;
            this.mob = mob;
            this.spell = mob instanceof AbstractSkeleton ? "volley" : mob instanceof Zombie ? "charge"
                    : mob instanceof Spider ? "venom" : "storm";
            this.nextAttack = owner.level().getGameTime() + 6;
        }
    }

    static boolean isHorseman(Entity e) {
        if (e == null || !e.isAlive()) return false;
        Bond b = BONDS.get(e.getUUID());
        return b != null && b.mob == e && b.owner.level() == e.level();
    }

    // The owner can be at 0 HP inside LivingDeathEvent; ritual consumption must still work there.
    static boolean isHorseman(ServerPlayer p, Entity e) {
        return isHorseman(e) && BONDS.get(e.getUUID()).owner == p;
    }

    static Mob nearest(ServerPlayer p, double maxDistance) {
        Mob nearest = null;
        double best = maxDistance * maxDistance;
        for (Bond b : SQUADS.getOrDefault(p.getUUID(), List.of())) {
            if (!isHorseman(p, b.mob)) continue;
            double d = p.distanceToSqr(b.mob);
            if (d <= best) { best = d; nearest = b.mob; }
        }
        return nearest;
    }

    /** Removes only the bond. Ritual performs its own discard after a successful exchange. */
    static String consume(ServerPlayer p, Mob m) {
        if (!isHorseman(p,m)) return null;
        Bond b = BONDS.get(m.getUUID());
        unbind(b);
        return b.spell;
    }

    static int remaining(ServerPlayer p) {
        return (int)Math.max(0, Math.min(20, p.getPersistentData().getLong(TIMER) - p.level().getGameTime()));
    }

    static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || remaining(p) > 0) return false;
        Mob m = aim(p, true);
        if (m == null) return hint(p,"horsemen_invalid");
        if (isHorseman(p,m)) {
            consume(p,m);
            hint(p,"horsemen_free",m.getDisplayName());
        } else {
            if (SQUADS.getOrDefault(p.getUUID(),List.of()).size() >= LIMIT) return hint(p,"horsemen_full");
            if (!bless(p,m)) return hint(p,"horsemen_invalid");
            hint(p,"horsemen_bound",m.getDisplayName(),SQUADS.get(p.getUUID()).size());
        }
        p.getPersistentData().putLong(TIMER,p.level().getGameTime()+20);
        return true;
    }

    private static boolean hint(ServerPlayer p, String id, Object... args) {
        String fallback = switch (id) {
            case "horsemen_bound" -> "天启赐福：%s · %s/4";
            case "horsemen_free" -> "已解除%s的赐福";
            case "horsemen_full" -> "骑士已满四名，瞄准一位骑士再次使用可解除赐福";
            default -> "请瞄准30格内未被控制的普通生物";
        };
        p.displayClientMessage(Component.translatableWithFallback("message.xgeneration.apocalypse."+id,fallback,args),true);
        return false;
    }

    private static Mob aim(ServerPlayer p, boolean blessing) {
        Vec3 start = p.getEyePosition(), finish = start.add(p.getLookAngle().scale(RANGE));
        ServerLevel level = p.serverLevel();
        // Stay in loaded chunks, including when a view crosses the edge of the dimension.
        Vec3 end = start;
        for (int i=1; i<=RANGE; i++) {
            Vec3 next = start.lerp(finish,i/(double)RANGE);
            BlockPos at = BlockPos.containing(next);
            if (!level.hasChunkAt(at) || !level.getWorldBorder().isWithinBounds(at)) break;
            end = next;
        }
        end = level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(level,p,start,end,new AABB(start,end).inflate(1),
                e -> e instanceof Mob m && (blessing ? m.isAlive() : hostile(p,m)));
        return hit != null && hit.getEntity() instanceof Mob m && p.hasLineOfSight(m) ? m : null;
    }

    static boolean bless(ServerPlayer p, Mob m) {
        if (!p.isAlive() || p.isSpectator() || p.level()!=m.level() || !eligible(p,m)
                || p.distanceToSqr(m)>RANGE*RANGE || !p.hasLineOfSight(m)
                || BONDS.containsKey(m.getUUID())) return false;
        List<Bond> squad = SQUADS.computeIfAbsent(p.getUUID(), k -> new ArrayList<>(LIMIT));
        if (squad.size() >= LIMIT) return false;
        Bond b = new Bond(p,m);
        BONDS.put(m.getUUID(),b);
        squad.add(b);
        m.setTarget(null);
        m.getNavigation().stop();
        trail(p.serverLevel(),p.getEyePosition(),m.getBoundingBox().getCenter(),GOLD);
        p.serverLevel().playSound(null,m.blockPosition(),SoundEvents.BEACON_ACTIVATE,SoundSource.PLAYERS,.65f,1.5f);
        return true;
    }

    private static boolean protectedMob(ServerPlayer p, Mob m) {
        return !m.isAlive() || m.isSpectator() || m.isInvulnerable() || m.isPassenger() || m.isVehicle()
                || ApocalypsePossession.occupied(m)
                || m.isAlliedTo(p) || p.isAlliedTo(m) || m instanceof AbstractVillager
                || m instanceof AbstractHorse horse && horse.isTamed()
                || m instanceof OwnableEntity pet && pet.getOwnerUUID()!=null
                || m.getPersistentData().contains("VenomMinion");
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth()>=150 || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static boolean eligible(ServerPlayer p, Mob m) {
        // Exclude explosives and custom summons. Ordinary livestock are eligible for storm.
        return !protectedMob(p,m) && !boss(m) && !(m instanceof Creeper) && !(m instanceof Evoker)
                && !(m instanceof Blaze) && !(m instanceof Witch)
                && (m instanceof Monster || m instanceof Animal)
                && "minecraft".equals(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getNamespace());
    }

    private static boolean hostile(ServerPlayer p, Mob m) {
        return !protectedMob(p,m) && !isHorseman(m) && (m instanceof Enemy || m.getTarget()==p);
    }

    static void tick(ServerPlayer p) {
        List<Bond> squad = SQUADS.get(p.getUUID());
        if (squad == null) return;
        if (!p.isAlive() || p.isSpectator()) { clear(p); return; }
        long now = p.level().getGameTime();
        for (Bond b : List.copyOf(squad)) {
            Mob m = b.mob;
            if (!isHorseman(p,m) || !eligible(p,m) || p.serverLevel().getEntity(m.getUUID()) != m) {
                unbind(b); continue;
            }
            if ((now+m.getId())%8==0) {
                Vec3 crown = m.position().add(0,m.getBbHeight()+.18,0);
                spark(p.serverLevel(),crown,GOLD,4);
                steer(p,m);
            }
            if (now < b.nextAttack) continue;
            Mob target = focus(p,m);
            if (target == null) { b.nextAttack=now+8; continue; }
            b.nextAttack = now + switch (b.spell) {
                case "volley" -> 42;
                case "charge" -> 50;
                case "venom" -> 64;
                default -> 58;
            };
            perform(p,m,target,b.spell);
        }
    }

    private static Mob focus(ServerPlayer p, Mob from) {
        if (from.distanceToSqr(p)>36*36) return null;
        LivingEntity last = p.getLastHurtMob();
        if (last instanceof Mob m && hostile(p,m) && m.distanceToSqr(from)<24*24 && from.hasLineOfSight(m)) return m;
        if (from.getTarget() instanceof Mob m && hostile(p,m) && m.distanceToSqr(from)<24*24
                && from.hasLineOfSight(m)) return m;
        return p.serverLevel().getEntitiesOfClass(Mob.class,from.getBoundingBox().inflate(18),
                e -> e!=from && hostile(p,e) && from.distanceToSqr(e)<18*18 && from.hasLineOfSight(e))
                .stream().min(Comparator.comparingDouble(e -> from.distanceToSqr(e))).orElse(null);
    }

    private static void steer(ServerPlayer p, Mob m) {
        Mob target = focus(p,m);
        if (m.getTarget()!=target) m.setTarget(target);
        if (target == null) {
            if (m.distanceToSqr(p)>36) m.getNavigation().moveTo(p,1.35);
        } else {
            m.getLookControl().setLookAt(target,40,40);
            if (!(m instanceof AbstractSkeleton) && m.distanceToSqr(target)>9)
                m.getNavigation().moveTo(target,1.25);
        }
    }

    /** A ritual uses the same empowered spell, never recreates or duplicates the sacrificed creature. */
    static boolean replay(ServerPlayer p, String skill) {
        if (skill==null || !p.isAlive() || p.isSpectator()) return false;
        Mob target = aim(p,false);
        if (target == null) return false;
        return perform(p,p,target,skill);
    }

    private static boolean perform(ServerPlayer p, LivingEntity caster, Mob target, String skill) {
        ServerLevel level = p.serverLevel();
        Vec3 from = caster.getEyePosition(), to = target.getBoundingBox().getCenter();
        switch (skill) {
            case "volley" -> {
                // The leading arrow splits into three server-owned projectiles on the unobstructed aim line.
                Vec3 branch = from.lerp(to,.28);
                trail(level,from,branch,GOLD);
                List<Mob> secondary = new ArrayList<>(level.getEntitiesOfClass(Mob.class,target.getBoundingBox().inflate(6),
                        m -> m!=target && hostile(p,m) && caster.hasLineOfSight(m) && target.hasLineOfSight(m)));
                secondary.sort(Comparator.comparingDouble(m -> target.distanceToSqr(m)));
                for (int i=0;i<3;i++) {
                    Mob goal = i==0 || i>secondary.size() ? target : secondary.get(i-1);
                    Vec3 delta = goal.getBoundingBox().getCenter().subtract(branch);
                    double offset = i==0 || goal!=target ? 0 : i==1 ? .065 : -.065;
                    Arrow arrow = new Arrow(level,caster);
                    arrow.setPos(branch);
                    arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
                    arrow.setBaseDamage(4.5);
                    arrow.getPersistentData().putUUID(OWNER,p.getUUID());
                    arrow.shoot(delta.x-offset*delta.z,delta.y+delta.horizontalDistance()*.035,
                            delta.z+offset*delta.x,2.4f,.2f);
                    level.addFreshEntity(arrow);
                }
                level.playSound(null,caster.blockPosition(),SoundEvents.ARROW_SHOOT,SoundSource.HOSTILE,.65f,1.3f);
            }
            case "charge" -> {
                Vec3 facing = to.subtract(from).multiply(1,0,1).normalize();
                if (facing.lengthSqr()<.01) facing=Vec3.directionFromRotation(0,caster.getYRot());
                Vec3 foot=caster.position().add(0,.55,0);
                Vec3 tip=level.clip(new ClipContext(foot,foot.add(facing.scale(Math.min(12,from.distanceTo(to)+2))),
                        ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster)).getLocation();
                Vec3 side = new Vec3(-facing.z,0,facing.x);
                trail(level,foot,tip,BLUE);
                trail(level,foot.add(side),tip.add(side),GOLD);
                trail(level,foot.subtract(side),tip.subtract(side),GOLD);
                // Short collision-aware lunge, not a teleport. Replaying it never takes over the player's controls.
                if (caster instanceof Mob && !caster.isPassenger() && foot.distanceToSqr(tip)>1) {
                    caster.setDeltaMovement(facing.scale(1.25).add(0,.17,0));
                    caster.hurtMarked=true;
                }
                int count=0;
                for (Mob m : level.getEntitiesOfClass(Mob.class,new AABB(foot,tip).inflate(2,1.6,2),
                        mob -> hostile(p,mob) && caster.hasLineOfSight(mob))) {
                    Vec3 relative=m.position().subtract(caster.position());
                    double along = relative.dot(facing);
                    if (along<0 || along>foot.distanceTo(tip)+.7 || Math.abs(relative.dot(side))>2.1) continue;
                    if (++count>12) break;
                    if (strike(p,caster,m,15) && !boss(m) && m.isAlive()) {
                        m.setDeltaMovement(facing.scale(1.45).add(0,.47,0));
                        m.hurtMarked=true;
                    }
                }
                level.playSound(null,caster.blockPosition(),SoundEvents.IRON_GOLEM_ATTACK,SoundSource.HOSTILE,.9f,.7f);
            }
            case "venom", "storm" -> {
                boolean toxic=skill.equals("venom");
                trail(level,from,to,toxic?GOLD:BLUE);
                if (!toxic) trail(level,to.add(0,4,0),to,BLUE);
                List<Mob> nearby = new ArrayList<>(level.getEntitiesOfClass(Mob.class,target.getBoundingBox().inflate(4),
                        m -> m!=target && hostile(p,m) && caster.hasLineOfSight(m) && target.hasLineOfSight(m)));
                nearby.sort(Comparator.comparingDouble(m -> target.distanceToSqr(m)));
                nearby.add(0,target);
                int limit=Math.min(nearby.size(),toxic?7:4);
                for (int i=0;i<limit;i++) {
                    Mob m=nearby.get(i);
                    Vec3 point=m.getBoundingBox().getCenter();
                    if (i>0) trail(level,to,point,toxic?GOLD:BLUE);
                    if (strike(p,caster,m,toxic?8f:i==0?16f:10f) && toxic && !boss(m)) {
                        m.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,65,3));
                        m.addEffect(new MobEffectInstance(MobEffects.POISON,65,1));
                    }
                    level.sendParticles(toxic?ParticleTypes.SNEEZE:ParticleTypes.ELECTRIC_SPARK,
                            point.x,point.y,point.z,10,.4,.4,.4,.035);
                }
                level.playSound(null,target.blockPosition(),toxic?SoundEvents.SPIDER_AMBIENT:SoundEvents.TRIDENT_THUNDER,
                        SoundSource.HOSTILE,.55f,1.6f);
            }
            default -> { return false; }
        }
        return true;
    }

    private static boolean strike(ServerPlayer p, LivingEntity caster, Mob m, float amount) {
        Vec3 old=m.getDeltaMovement();
        boolean damaged=m.hurt(p.damageSources().indirectMagic(caster,p),amount);
        if (boss(m)) { m.setDeltaMovement(old); m.hurtMarked=true; }
        return damaged;
    }

    @SubscribeEvent public static void protectTarget(LivingChangeTargetEvent e) {
        if (!(e.getEntity() instanceof Mob m) || !isHorseman(m) || e.getNewTarget()==null) return;
        Bond b=BONDS.get(m.getUUID());
        if (!(e.getNewTarget() instanceof Mob target) || !hostile(b.owner,target)) e.setNewTarget(null);
    }

    @SubscribeEvent public static void protectAllies(LivingAttackEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel)) return;
        Entity attacker=e.getSource().getEntity();
        if (attacker!=null && isHorseman(attacker)) {
            ServerPlayer owner=BONDS.get(attacker.getUUID()).owner;
            if (!(e.getEntity() instanceof Mob m) || !hostile(owner,m)) e.setCanceled(true);
        }
    }

    @SubscribeEvent public static void harden(LivingHurtEvent e) {
        if (e.getEntity().level() instanceof ServerLevel && isHorseman(e.getEntity())
                && !e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) e.setAmount(e.getAmount()*.45f);
    }

    @SubscribeEvent public static void arrowImpact(ProjectileImpactEvent e) {
        if (!(e.getProjectile() instanceof Arrow arrow) || !(arrow.level() instanceof ServerLevel level)) return;
        if (!arrow.getPersistentData().hasUUID(OWNER)) return;
        ServerPlayer p=level.getServer().getPlayerList().getPlayer(arrow.getPersistentData().getUUID(OWNER));
        if (p==null || p.level()!=level || !(e.getRayTraceResult() instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof Mob m) || !hostile(p,m)) {
            e.setCanceled(true);
            arrow.discard();
        }
    }

    @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
        if (!(e.getLevel() instanceof ServerLevel)) return;
        Bond b=BONDS.get(e.getEntity().getUUID());
        if (b!=null && b.mob==e.getEntity()) unbind(b);
    }

    private static void unbind(Bond b) {
        if (!BONDS.remove(b.mob.getUUID(),b)) return;
        List<Bond> squad=SQUADS.get(b.owner.getUUID());
        if (squad!=null) {
            squad.remove(b);
            if (squad.isEmpty()) SQUADS.remove(b.owner.getUUID());
        }
        if (b.mob.isAlive() && !b.mob.isRemoved()) {
            b.mob.setTarget(null);
            b.mob.getNavigation().stop();
        }
    }

    static void clear(ServerPlayer p) {
        List<Bond> squad=SQUADS.get(p.getUUID());
        if (squad!=null) for (Bond b : List.copyOf(squad)) unbind(b);
    }

    private static void spark(ServerLevel level,Vec3 at,DustParticleOptions color,int count) {
        level.sendParticles(color,at.x,at.y,at.z,count,.23,.10,.23,0);
    }

    private static void trail(ServerLevel level,Vec3 start,Vec3 end,DustParticleOptions color) {
        int n=Math.min(24,1+(int)(start.distanceTo(end)*1.4));
        for (int i=0;i<=n;i++) {
            Vec3 at=start.lerp(end,i/(double)n);
            level.sendParticles(color,at.x,at.y,at.z,1,.025,.025,.025,0);
        }
    }
}
