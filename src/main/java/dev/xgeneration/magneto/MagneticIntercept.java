package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.forge.mixin.MagnetoLodgedArrowAccessor;
import dev.xgeneration.forge.mixin.MagnetoLodgedTridentAccessor;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.ThrownTrident;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-owned magnetic field for the original arrow entities. Ground retrieval moves existing entities; a body count can buy only a non-pickup arrow. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticIntercept {
    private static final double RANGE = 5.0, FRONT_DOT = .32, MIN_SPEED_SQR = .035 * .035;
    private static final int CAP = 5, LEVEL_TWO_CAP = 32, BASIC_HOLD_TICKS = 160, ADVANCED_HOLD_TICKS = 320, COOLDOWN_TICKS = 60, BURST_TICKS = 12;
    private static final String VIRTUAL = "xgeneration:magneto_body_arrow";
    private static final double RETRIEVE_RANGE = 8;
    private static final double RELEASE_SPEED = 2.35;
    private static final String SUSPENDED = "xgeneration:magneto_intercept_suspended";
    private static final String FIZZLED = "xgeneration:magneto_intercept_fizzled";
    private static final String REFLECTED = "xgeneration:magneto_intercept_reflected";
    private static final String FIVE = "xgeneration:magneto_five_shot";
    private static final String MODE_READY = "xgeneration:magneto_mode_ready";
    private static final int ORBIT_TRANSITION = 8, GROUP_SIZE = 5, SHOT_INTERVAL = 2;
    private static final String READY = "xgeneration:magneto_intercept_ready";
    private static final Map<UUID, Field> FIELDS = new LinkedHashMap<>();

    private static final class Field {
        final ServerLevel world;
        final long startedAt;
        int peakRank;
        final int casterId;
        final UUID casterUuid;
        Caught[] slots;
        long lastHoldTick, lastCaptureTick = Long.MIN_VALUE, nextBurst, nextRetrieve;
        final ArrayDeque<Pending> queued = new ArrayDeque<>(GROUP_SIZE);
        long nextShot, lastModeChange = Long.MIN_VALUE;
        boolean everCaught, orbit, groupCredited;

        Field(ServerPlayer actor) {
            casterId=actor.getId(); casterUuid=actor.getUUID();
            peakRank = MagnetoProgression.level(actor);
            slots = new Caught[peakRank>=2 ? LEVEL_TWO_CAP : CAP];
            world = actor.serverLevel();
            lastHoldTick = world.getGameTime();
            startedAt = lastHoldTick;
        }
    }

    // Pin the projectile as well as its slot: a later capture in a reused slot is never in this volley.
    private record Pending(int slot, UUID projectile) {}
    private record Caught(Projectile arrow, float phase, MagnetoTaCZ.Suspension bullet,boolean retrieved) {
        Caught(Projectile arrow,float phase,MagnetoTaCZ.Suspension bullet) { this(arrow,phase,bullet,false); }
    }
    private record Aim(Vec3 eye, Vec3 forward,float yaw,float pitch) {
        static Aim of(ServerPlayer actor) {
            return new Aim(actor.getEyePosition(),actor.getLookAngle(),actor.getYRot(),actor.getXRot());
        }
        Vec3 slot(int index,long unusedClock,float unusedSeed) {
            return MagnetoHeldLayout.slot(eye,forward,yaw,index);
        }
    }

    private MagneticIntercept() {}

    public static void begin(ServerPlayer actor) {
        if (usable(actor) && remainingCooldown(actor) == 0 && !FIELDS.containsKey(actor.getUUID())) {
            FIELDS.put(actor.getUUID(), new Field(actor));
            MagnetoHeldSync.sendMode(actor, fiveShot(actor));
        }
    }

    public static boolean fiveShot(ServerPlayer actor) {
        return actor.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getBoolean(FIVE);
    }

    /** Trusted Sprint+ability press edge. The preference never changes existing queued work. */
    public static boolean toggleVolleyMode(ServerPlayer actor) {
        if (!usable(actor) || actor.server.getPlayerList().getPlayer(actor.getUUID()) != actor) return false;
        long now = actor.server.overworld().getGameTime();
        var root = actor.getPersistentData();
        if (now < root.getLong(MODE_READY)) return false;
        var persisted = root.getCompound(Player.PERSISTED_NBT_TAG);
        boolean next = !persisted.getBoolean(FIVE);
        persisted.putBoolean(FIVE, next);
        root.put(Player.PERSISTED_NBT_TAG, persisted);
        root.putLong(MODE_READY, now + 4);
        MagnetoHeldSync.sendMode(actor, next);
        return true;
    }

    /** Turn only real suspended projectiles into an orbit. No magic area attack or extra ammunition. */
    public static boolean toggleOrbit(ServerPlayer actor) {
        Field f = FIELDS.get(actor.getUUID());
        if (f == null || !valid(actor, f) || MagnetoProgression.level(actor) < 3 || !actor.isShiftKeyDown()
                || heldCount(actor) == 0) return false;
        long now = f.world.getGameTime();
        if (expired(actor, f, now) || now - f.lastHoldTick > 1
                || (f.lastModeChange != Long.MIN_VALUE && now - f.lastModeChange < 6)) return false;
        setOrbit(f, !f.orbit, now);
        return true;
    }

    private static void setOrbit(Field field, boolean enabled, long now) {
        field.orbit = enabled;
        field.lastModeChange = now;
        for (int i = 0; i < field.slots.length; ++i) {
            Caught c = field.slots[i];
            if (c != null && !c.arrow().isRemoved()) bind(field, c.arrow(), i);
        }
    }

    private static void bind(Field field, Projectile projectile, int slot) {
        if (field.orbit)
            MagnetoHeldSync.bindOrbit(projectile, field.casterId, field.casterUuid, slot, field.lastModeChange);
        else MagnetoHeldSync.bind(projectile, field.casterId, field.casterUuid, slot);
    }

    private static Vec3 berth(ServerPlayer actor, Field f, Aim aim, int i, long time, float phase) {
        return f.orbit ? MagnetoInterceptPattern.orbitPosition(actor, i, time) : aim.slot(i, time, phase);
    }

    private static Vec3 movingBerth(ServerPlayer actor, Field f, Aim aim, int i, long time, Caught c) {
        Vec3 desired = berth(actor, f, aim, i, time, c.phase());
        if (f.lastModeChange == Long.MIN_VALUE) return desired;
        long age = time - f.lastModeChange;
        if (age >= ORBIT_TRANSITION || age < 0) return desired;
        return MagnetoInterceptPattern.transitionPosition(actor, c.arrow().position(), desired, i,
            Math.max(.24, 1.0 / (ORBIT_TRANSITION - age)));
    }

    public static void tick(ServerPlayer actor) {
        Field field = FIELDS.get(actor.getUUID());
        if (field == null) return; // Only another key press starts a fresh field after timeout.
        long now = field.world.getGameTime();
        if (!valid(actor, field) || expired(actor,field,now)) {
            cancel(actor);
            return;
        }
        field.lastHoldTick = now;
        if (field.lastCaptureTick == now) return;
        field.lastCaptureTick = now;
        if (field.orbit && (MagnetoProgression.level(actor) < 3 || heldCount(actor) == 0))
            setOrbit(field, false, now);
        Aim aim = Aim.of(actor);
        for (int i = 0; i < field.slots.length; i++) {
            Caught caught = field.slots[i];
            if (caught == null) continue;
            Projectile arrow = caught.arrow();
            if (arrow.isRemoved() || arrow.level() != field.world) {
                MagnetoHeldSync.clear(arrow);
                field.slots[i] = null;
                continue;
            }
            Vec3 point = movingBerth(actor, field, aim, i, now, caught);
            if (arrow.distanceToSqr(actor) > RANGE * RANGE * 2 || !slotClear(actor, arrow, aim, point)) {
                field.slots[i] = null;
                land(caught);
                continue;
            }
            park(arrow, aim, point);
            if (field.orbit) MagnetoHeldSync.orbitFrame(arrow,
                MagnetoInterceptPattern.orbitPosition(aim.eye(), i, (double)now), point);
            else MagnetoHeldSync.pulse(arrow);
            MagnetoFieldFx.hover(field.world, arrow);
            if (caught.bullet()!=null) MagnetoTaCZ.pingHeld(arrow);
        }

        runQueued(actor, field, now);
        if (field.orbit && heldCount(actor) == 0) setOrbit(field, false, now);
        if (freeSlot(field) == -1) return;
        AABB scan = actor.getBoundingBox().inflate(RANGE);
        List<Projectile> nearby = field.world.getEntitiesOfClass(Projectile.class, scan, MagneticIntercept::plainInFlight);
        // Nearest first, then entity ID; fixed order also keeps simultaneous hold/fan membership deterministic.
        nearby.sort(Comparator.comparingDouble((Projectile a) -> a.distanceToSqr(actor)).thenComparingInt(Entity::getId));
        for (Projectile arrow : nearby) {
            if (freeSlot(field) == -1) break;
            tryCatch(actor, field, aim, arrow, arrow.position(), false);
        }
    }

    public static int heldCount(ServerPlayer actor) {
        Field f = FIELDS.get(actor.getUUID());
        if (f == null) return 0;
        int n = 0;
        for (Caught shot : f.slots) if (shot != null && !shot.arrow().isRemoved()) n++;
        return n;
    }

    public static int remainingCooldown(ServerPlayer actor) {
        return (int)Math.max(0, Math.min(COOLDOWN_TICKS,
            actor.getPersistentData().getLong(READY) - actor.server.overworld().getGameTime()));
    }

    /** One verified use edge. The server owns every candidate, quota and line-of-sight test. */
    public static boolean retrieve(ServerPlayer actor) {
        Field f=FIELDS.get(actor.getUUID());
        if (f==null || !valid(actor,f) || f.slots.length<=CAP || MagnetoProgression.level(actor)<2 || freeSlot(f)<0)
            return false;
        long now=f.world.getGameTime();
        if(expired(actor,f,now) || now-f.lastHoldTick>1 || now<f.nextRetrieve) return false;
        f.nextRetrieve=now+5;
        Aim aim=Aim.of(actor);
        AABB scan=actor.getBoundingBox().inflate(RETRIEVE_RANGE);
        var loose=f.world.getEntitiesOfClass(AbstractArrow.class,scan,a->a.canUpdate() && !a.isRemoved() && !a.isNoPhysics() && !a.getPersistentData().contains(SUSPENDED)
                && !a.getPersistentData().getBoolean(VIRTUAL)
                && ((MagnetoLodgedArrowAccessor)a).xgeneration$isInGround()
                && a.distanceToSqr(actor)<=RETRIEVE_RANGE*RETRIEVE_RANGE);
        loose.sort(Comparator.comparingDouble((AbstractArrow a)->a.distanceToSqr(actor)).thenComparingInt(Entity::getId));
        int moved=0;
        for (AbstractArrow a:loose) {
            int i=freeSlot(f); if(i<0) break;
            if (!eligibleLodgedOwner(actor,a)) continue;
            Vec3 source=a.position();
            float phase=(a.getId()&31)*.41f;
            Vec3 dest=berth(actor,f,aim,i,now,phase);
            if (!f.world.mayInteract(actor,BlockPos.containing(source)) || !clearRetrieval(f.world,actor,a,source,dest)) continue;
            ((MagnetoLodgedArrowAccessor)a).xgeneration$setInGround(false);
            ((MagnetoLodgedArrowAccessor)a).xgeneration$setInGroundTime(0);
            if(a instanceof ThrownTrident t) ((MagnetoLodgedTridentAccessor)t).xgeneration$setDealtDamage(false);
            a.shakeTime=0;
            a.getPersistentData().remove(FIZZLED);
            a.getPersistentData().remove(REFLECTED);
            holdVanilla(f,i,aim,phase,a,dest,true);
            MagnetoFieldFx.retrieve(f.world,source,dest,a);
            moved++;
        }
        if(freeSlot(f)<0) return moved>0;
        var targets=f.world.getEntitiesOfClass(LivingEntity.class,scan,e->e.getArrowCount()>0 && e.distanceToSqr(actor)<=64
                && eligibleEmbedded(actor,e));
        targets.sort(Comparator.comparingDouble((LivingEntity e)->e.distanceToSqr(actor)).thenComparingInt(Entity::getId));
        for (LivingEntity target:targets) {
            if(freeSlot(f)<0) break;
            Vec3 source=target.position().add(0,target.getBbHeight()*.65,0);
            if (!clear(f.world,aim.eye(),source,actor) || !f.world.mayInteract(actor,target.blockPosition())) continue;
            int wanted=Math.min(target.getArrowCount(),f.slots.length-heldCount(actor));
            List<Arrow> staged=new ArrayList<>();
            // Prepare non-pickup visual arrows before debiting the body. If a mod denies spawn
            // or the single vanilla damage event, the count is unchanged and staged entities vanish.
            int slot=0;
            for(int k=0;k<wanted;k++) {
                while(slot<f.slots.length && f.slots[slot]!=null) slot++;
                if(slot>=f.slots.length) break;
                Arrow a=new Arrow(EntityType.ARROW,f.world);
                a.setPos(source);
                a.pickup=AbstractArrow.Pickup.DISALLOWED;
                a.getPersistentData().putBoolean(VIRTUAL,true);
                Vec3 dest=berth(actor,f,aim,slot,now,(a.getId()&31)*.41f); slot++;
                if(!clearRetrieval(f.world,actor,a,source,dest)) break;
                if (!f.world.addFreshEntity(a)) break;
                staged.add(a);
            }
            if(staged.isEmpty()) continue;
            float before=target.getHealth()+target.getAbsorptionAmount();
            DamageSource cause=actor.damageSources().playerAttack(actor);
            if(!target.hurt(cause,1f) || target.getHealth()+target.getAbsorptionAmount()>=before
                    || FIELDS.get(actor.getUUID())!=f || !valid(actor,f)) {
                staged.forEach(Entity::discard); continue;
            }
            for(Arrow a:staged) {
                int i=freeSlot(f); float phase=(a.getId()&31)*.41f;
                if(i<0 || a.isRemoved() || target.getArrowCount()<=0) {a.discard(); continue;}
                Vec3 dest=berth(actor,f,aim,i,now,phase);
                target.setArrowCount(target.getArrowCount()-1);
                holdVanilla(f,i,aim,phase,a,dest,true);
                MagnetoFieldFx.retrieve(f.world,source,dest,a);
                moved++;
            }
        }
        return moved>0;
    }

    private static boolean eligibleEmbedded(ServerPlayer caster,LivingEntity target) {
        if(target==caster || !target.isAlive() || target.isSpectator() || target.isInvulnerable()
                || caster.isAlliedTo(target) || target.isAlliedTo(caster) || MagnetoThrall.alliedTo(caster,target)
                || (target instanceof OwnableEntity pet && pet.getOwnerUUID()!=null)) return false;
        return !(target instanceof Player p) || (!p.isCreative() && mayFight(caster,p));
    }
    private static boolean eligibleLodgedOwner(ServerPlayer actor,AbstractArrow a) {
        Entity shooter=a.getOwner();
        if(a instanceof ThrownTrident) {
            // A trident is an actual item, often with Loyalty. Never appropriate another player's
            // trident even when its owner is disconnected or in another dimension.
            CompoundTag data=new CompoundTag();
            a.addAdditionalSaveData(data);
            return !data.hasUUID("Owner") || data.getUUID("Owner").equals(actor.getUUID());
        }
        if (shooter==null) {
            CompoundTag data=new CompoundTag(); a.addAdditionalSaveData(data);
            if(data.hasUUID("Owner")) return data.getUUID("Owner").equals(actor.getUUID());
        }
        return shooter==actor || !disallowedOwner(actor,a);
    }
    private static boolean clearRetrieval(ServerLevel world,ServerPlayer actor,AbstractArrow a,Vec3 source,Vec3 dest) {
        BlockPos at=BlockPos.containing(dest);
        if(!world.hasChunkAt(at) || !world.getWorldBorder().isWithinBounds(at)
                || !world.noCollision(null,a.getBoundingBox().move(dest.subtract(source)).deflate(.03))
                || !clear(world,actor.getEyePosition(),dest,actor)) return false;
        return visibleEnd(world,actor.getEyePosition(),source,actor) && visibleEnd(world,dest,source,actor);
    }
    private static boolean visibleEnd(ServerLevel level,Vec3 start,Vec3 end,Entity actor) {
        var hit=level.clip(new ClipContext(start,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
        // Vanilla embeds the shaft at the hit face; tolerate only its own face, not another block.
        return hit.getType()==HitResult.Type.MISS || (hit.getBlockPos().equals(BlockPos.containing(end))
                && hit.getLocation().distanceToSqr(end)<=.065*.065);
    }
    private static void holdVanilla(Field field,int i,Aim aim,float seed,AbstractArrow arrow,Vec3 point,boolean retrieved) {
        CompoundTag st = new CompoundTag();
        st.putBoolean("gravityOff",arrow.isNoGravity());
        st.putBoolean("critical",arrow.isCritArrow());
        st.putByte("pickup",(byte) arrow.pickup.ordinal());
        arrow.getPersistentData().put(SUSPENDED,st);
        arrow.pickup = AbstractArrow.Pickup.DISALLOWED;
        arrow.setCritArrow(false);
        // Vanilla treats NO_PHYSICS as "return to owner" for Loyalty tridents. Keep the
        // real stationary shaft physical and non-pickable until release.
        arrow.setNoPhysics(!(arrow instanceof ThrownTrident));
        arrow.setNoGravity(true);
        field.slots[i] = new Caught(arrow,seed,null,retrieved);
        field.everCaught = true;
        park(arrow, aim, point);
        arrow.hurtMarked=true;
        bind(field,arrow,i);
    }
    /** The ability key only stops the field. Firing is expressly a separate Attack click. */
    public static void release(ServerPlayer actor) { cancel(actor); }

    public static void cancel(ServerPlayer actor) {
        Field field = FIELDS.remove(actor.getUUID());
        if (field != null) close(actor, field);
    }

    /** Server entry point for one verified Attack input edge. No target or direction is supplied by the client. */
    public static boolean fireHeld(ServerPlayer actor) {
        Field field = FIELDS.get(actor.getUUID());
        if (field == null || !valid(actor, field)) return false;
        long now = field.world.getGameTime();
        if (expired(actor,field,now) || now - field.lastHoldTick > 1 || now < field.nextBurst) return false;
        if (!field.queued.isEmpty()) return false;
        Aim aim = Aim.of(actor);
        if (fiveShot(actor)) {
            for (int i = 0; i < field.slots.length && field.queued.size() < GROUP_SIZE; i++) {
                Caught c = field.slots[i];
                if (c != null && !c.arrow().isRemoved() && c.arrow().level() == field.world)
                    field.queued.addLast(new Pending(i, c.arrow().getUUID()));
            }
            if (field.queued.isEmpty()) return false;
            field.nextShot = now;
            field.nextBurst = now + BURST_TICKS;
            field.groupCredited = false;
            runQueued(actor, field, now); // shot one now; next four have real 2-tick gaps.
            return true;
        }
        Vec3 convergence = field.orbit ? sightPoint(actor, aim) : null;
        int released = 0;
        boolean intercepted = false;
        for (int i = 0; i < field.slots.length; i++) {
            Caught c = field.slots[i];
            if (c != null && launch(actor, field, aim, i, c, convergence)) {
                ++released;
                intercepted |= !c.retrieved();
            }
        }
        if (released == 0) return false;
        if (intercepted) MagnetoProgression.recordIntercept(actor);
        field.nextBurst = now + BURST_TICKS;
        MagnetoFieldFx.release(field.world, actor, aim.forward(), released);
        return true;
    }

    private static void runQueued(ServerPlayer actor, Field f, long now) {
        if (f.queued.isEmpty() || now < f.nextShot) return;
        Pending pending = f.queued.removeFirst();
        f.nextShot = now + SHOT_INTERVAL;
        Caught c = f.slots[pending.slot()];
        if (c == null || !pending.projectile().equals(c.arrow().getUUID())) return;
        Aim aim = Aim.of(actor);
        if (!launch(actor, f, aim, pending.slot(), c, f.orbit ? sightPoint(actor, aim) : null)) return;
        if (!c.retrieved() && !f.groupCredited) {
            f.groupCredited = true;
            MagnetoProgression.recordIntercept(actor);
        }
        MagnetoFieldFx.release(f.world, actor, aim.forward(), 1);
    }

    /** The exact unpadded crosshair ray. Only orbit shots converge, with no target lock or homing. */
    private static Vec3 sightPoint(ServerPlayer p, Aim aim) {
        ServerLevel world = p.serverLevel();
        Vec3 eye = aim.eye(), end = MagneticGather.loadedEnd(world, eye, aim.forward(), 48);
        var stop = world.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 closest = stop.getLocation();
        double best = closest.distanceToSqr(eye);
        if (best < 1e-6) return closest;
        for (LivingEntity e : world.getEntitiesOfClass(LivingEntity.class,
                new AABB(eye, closest).inflate(.01), e -> e != p && e.isAlive() && !e.isSpectator() && e.isPickable())) {
            var intersection = e.getBoundingBox().clip(eye, closest);
            if (intersection.isPresent()) {
                Vec3 at = intersection.get();
                double distance = at.distanceToSqr(eye);
                if (distance < best) { best = distance; closest = at; }
            }
        }
        return closest;
    }

    private static boolean launch(ServerPlayer actor, Field f, Aim aim, int slot, Caught caught, Vec3 convergence) {
        Projectile arrow = caught.arrow();
        f.slots[slot] = null;
        MagnetoHeldSync.clear(arrow);
        if (arrow.isRemoved() || arrow.level() != f.world) return false;
        long now = f.world.getGameTime();
        // Shoot from the *actual* orbit position, including partially blended/obstacle-adjusted slots.
        boolean transitioning = f.lastModeChange != Long.MIN_VALUE && now-f.lastModeChange < ORBIT_TRANSITION;
        Vec3 point = f.orbit || transitioning ? arrow.position() : aim.slot(slot, now, caught.phase());
        if (arrow.distanceToSqr(actor) > RANGE * RANGE * 2 || !slotClear(actor, arrow, aim, point)) {
            land(caught);
            return false;
        }
        Vec3 direction = aim.forward();
        if (convergence != null && point.distanceToSqr(convergence) > .0001)
            direction = convergence.subtract(point).normalize();
        if (caught.bullet() == null && arrow instanceof AbstractArrow vanilla) {
            AbstractArrow.Pickup originalPickup = restore(vanilla);
            if (vanilla instanceof ThrownTrident trident)
                ((MagnetoLodgedTridentAccessor)trident).xgeneration$setDealtDamage(false);
            vanilla.setOwner(actor);
            vanilla.pickup = originalPickup;
            place(vanilla,point);
            vanilla.shoot(direction.x,direction.y,direction.z,(float) RELEASE_SPEED,0);
        } else if (caught.bullet() != null) {
            arrow.setOwner(actor);
            park(arrow,aim,point);
            if (!MagnetoTaCZ.relaunch(arrow,caught.bullet(),point,direction)) {
                MagnetoTaCZ.extinguish(arrow);
                return false;
            }
        } else {
            double speed=resumeProjectile(arrow);
            arrow.setOwner(actor);
            place(arrow,point);
            arrow.shoot(direction.x,direction.y,direction.z,(float)Math.max(RELEASE_SPEED,speed),0);
            if (arrow instanceof net.minecraft.world.entity.projectile.AbstractHurtingProjectile fireball) {
                double power=new Vec3(fireball.xPower,fireball.yPower,fireball.zPower).length();
                fireball.xPower=direction.x*power;
                fireball.yPower=direction.y*power;
                fireball.zPower=direction.z*power;
            }
        }
        arrow.getPersistentData().putUUID(REFLECTED, actor.getUUID());
        arrow.hasImpulse = true;
        arrow.hurtMarked = true;
        return true;
    }

    private static void close(ServerPlayer actor, Field field) {
        field.queued.clear();
        if (actor != null && actor.connection != null) MagnetoHeldSync.sendMode(actor, fiveShot(actor));
        for (Caught caught : field.slots) {
            if (caught == null) continue;
            Projectile arrow = caught.arrow();
            if (!arrow.isRemoved() && arrow.level() == field.world) land(caught);
        }
        if (actor != null && (field.everCaught || expired(actor,field,field.world.getGameTime())))
            actor.getPersistentData().putLong(READY, actor.server.overworld().getGameTime() + MagnetoProgression.cooldownTicks(actor,COOLDOWN_TICKS));
    }

    private static boolean tryCatch(ServerPlayer actor, Field field, Aim aim, Projectile arrow, Vec3 probe, boolean contact) {
        int i = freeSlot(field);
        if (i < 0 || arrow.distanceToSqr(actor) > RANGE * RANGE * 4 || !plainInFlight(arrow) || disallowedOwner(actor, arrow)) return false;
        Vec3 velocity = arrow.getDeltaMovement();
        if (!approach(aim,velocity,probe)) return false;
        // Moving toward the body (or just clipping its immediate defensive envelope), not a passing
        // side shot. The impact fallback already knows the actual victim chosen by vanilla.
        if (!contact) {
            AABB guard = actor.getBoundingBox().inflate(.72);
            Vec3 here = arrow.position();
            if (!guard.contains(here) && guard.clip(here,here.add(velocity.normalize().scale(RANGE+1))).isEmpty())
                return false;
        }
        if (!clear(field.world,arrow.position(), aim.eye().add(0,-.25,0),arrow)) return false;
        float seed = (arrow.getId() & 31) * .41f;
        Vec3 point = berth(actor, field, aim, i, field.world.getGameTime(),seed);
        if (!slotClear(actor,arrow,aim,point)) return false;

        if (arrow instanceof AbstractArrow shaft) {
            holdVanilla(field,i,aim,seed,shaft,point,false);
        } else {
            // Pause native timers, homing and acceleration without replacing the mod's entity.
            var saved = new CompoundTag();
            saved.putBoolean("gravityOff",arrow.isNoGravity());
            saved.putDouble("speed",velocity.length());
            arrow.getPersistentData().put(SUSPENDED,saved);
            arrow.canUpdate(false);
            arrow.setNoGravity(true);
            field.slots[i] = new Caught(arrow,seed,null);
            field.everCaught = true;
            park(arrow,aim,point);
            arrow.hurtMarked=true;
            bind(field,arrow,i);
        }
        MagnetoFieldFx.catchProjectile(field.world,arrow);
        return true;
    }

    /** Called at the exact native TaCZ tick boundary, before its custom hit ray runs. */
    static boolean captureKinetic(Projectile bullet) {
        if (FIELDS.isEmpty() || bullet.isRemoved() || !(bullet.level() instanceof ServerLevel world)
                || !MagnetoTaCZ.eligible(bullet)) return false;
        Vec3 from = bullet.position(), motion = bullet.getDeltaMovement();
        double speedSqr = motion.lengthSqr();
        var candidates = new ArrayList<KineticCandidate>();
        for (var entry : FIELDS.entrySet()) {
            Field field = entry.getValue();
            long now = world.getGameTime();
            if (field.world != world || freeSlot(field) < 0 || now-field.lastHoldTick > 1) continue;
            ServerPlayer actor = world.getServer().getPlayerList().getPlayer(entry.getKey());
            if (actor == null || !valid(actor,field) || expired(actor,field,now) || disallowedOwner(actor,bullet)) continue;
            Aim aim = Aim.of(actor);
            Vec3 center = aim.eye().add(0,-.18,0), offset = from.subtract(center);
            double step = 0, sphere = RANGE-.025;
            if (offset.lengthSqr() > sphere*sphere) {
                double b = offset.dot(motion);
                double discriminant = b*b-speedSqr*(offset.lengthSqr()-sphere*sphere);
                if (b >= 0 || discriminant < 0) continue;
                step = (-b-Math.sqrt(discriminant))/speedSqr;
                if (!(step >= 0 && step <= 1)) continue;
            }
            Vec3 probe = from.add(motion.scale(step));
            if (!approach(aim,motion,probe)) continue;
            // Once inside the near field it may stop an incoming shot one tick before body contact.
            AABB guard = actor.getBoundingBox().inflate(.72);
            Vec3 end = step > 0 ? from.add(motion) : from.add(motion.normalize().scale(RANGE+1));
            if (!guard.contains(probe) && guard.clip(probe,end).isEmpty()) continue;
            candidates.add(new KineticCandidate(actor,field,aim,probe,step));
        }
        candidates.sort(Comparator.comparingDouble(KineticCandidate::step)
            .thenComparingDouble(c -> c.probe().distanceToSqr(c.aim().eye()))
            .thenComparingInt(c -> c.actor().getId()));
        for (KineticCandidate c : candidates) {
            int index = freeSlot(c.field());
            if (index < 0 || !clear(world,from,c.probe(),bullet)
                    || !clear(world,c.probe(),c.aim().eye().add(0,-.25,0),bullet)
                    || blockedBeforeField(world,bullet,from,c.probe(),c.actor())) continue;
            float seed = (bullet.getId() & 31)*.41f;
            Vec3 point = berth(c.actor(),c.field(),c.aim(),index,world.getGameTime(),seed);
            if (!slotClear(c.actor(),bullet,c.aim(),point)) continue;
            MagnetoTaCZ.Suspension original = MagnetoTaCZ.record(bullet,c.probe());
            if (original == null) continue;
            c.field().slots[index] = new Caught(bullet,seed,original);
            c.field().everCaught = true;
            park(bullet,c.aim(),point);
            MagnetoTaCZ.markHeld(bullet);
            bind(c.field(),bullet,index);
            MagnetoFieldFx.catchProjectile(world,bullet);
            return true;
        }
        return false;
    }

    private record KineticCandidate(ServerPlayer actor, Field field, Aim aim, Vec3 probe, double step) {}

    private static boolean blockedBeforeField(ServerLevel world, Projectile bullet, Vec3 from, Vec3 upTo, ServerPlayer catcher) {
        if (from.distanceToSqr(upTo) < 1e-6) return false;
        Entity source=bullet.getOwner();
        AABB swept = new AABB(from,upTo).inflate(.2);
        return world.getEntities(bullet,swept,e -> e != source && e != catcher && e.isAlive() && e.isPickable() && !e.isSpectator())
            .stream().anyMatch(e -> e.getBoundingBox().contains(from) || e.getBoundingBox().clip(from,upTo).isPresent());
    }

    private static boolean approach(Aim aim, Vec3 motion, Vec3 probe) {
        Vec3 relative=probe.subtract(aim.eye().add(0,-.18,0));
        double range=relative.length();
        if (range>RANGE) return false;
        if (range<=.07) return motion.normalize().dot(aim.forward())<=-FRONT_DOT;
        return relative.dot(aim.forward())>=range*FRONT_DOT && motion.dot(relative)<0;
    }

    public static boolean protectedKineticHit(Projectile bullet, Entity target) {
        if (!MagnetoTaCZ.matches(bullet) || !(bullet.level() instanceof ServerLevel world)) return false;
        return blocksReflectedHit(world,bullet,target);
    }

    private static boolean blocksReflectedHit(ServerLevel world, Projectile projectile, Entity target) {
        var tag=projectile.getPersistentData();
        if (!tag.hasUUID(REFLECTED)) return false;
        UUID id=tag.getUUID(REFLECTED);
        ServerPlayer caster=world.getServer().getPlayerList().getPlayer(id);
        if (target instanceof net.minecraftforge.entity.PartEntity<?> part) target=part.getParent();
        Entity ownerOrTarget=target instanceof OwnableEntity pet && pet.getOwner()!=null ? pet.getOwner() : target;
        return ownerOrTarget.getUUID().equals(id) || (caster!=null && (caster.isAlliedTo(ownerOrTarget)
                || (target instanceof LivingEntity living && MagnetoThrall.alliedTo(caster, living))))
            || (ownerOrTarget instanceof Player p && (caster==null || !mayFight(caster,p)));
    }

    private static boolean usable(ServerPlayer actor) {
        return actor.isAlive() && !actor.isSpectator() && MagnetoPreview.hasMagneticPower(actor);
    }
    /** Rank three has no hold timeout. A lost key heartbeat remains a separate fail-safe. */
    private static boolean expired(ServerPlayer actor, Field field, long now) {
        int rank = MagnetoProgression.level(actor);
        if (rank >= 3) return false;
        return now - field.startedAt >= (rank >= 2 ? ADVANCED_HOLD_TICKS : BASIC_HOLD_TICKS);
    }

    private static boolean valid(ServerPlayer actor, Field field) {
        // Upgrading extends a running hold immediately. A downgrade ends the old field so a
        // larger acquired inventory or a tier-three orbit cannot leak into a lower-tier hold.
        int rank = MagnetoProgression.level(actor);
        if (rank < field.peakRank) return false;
        if (field.peakRank < 2 && rank >= 2) field.slots = java.util.Arrays.copyOf(field.slots, LEVEL_TWO_CAP);
        field.peakRank = rank;
        return actor.getId() == field.casterId && actor.server.getPlayerList().getPlayer(field.casterUuid) == actor
            && actor.serverLevel() == field.world && usable(actor);
    }
    private static int freeSlot(Field f) {
        for (int i = 0; i < f.slots.length; i++) if (f.slots[i] == null) return i;
        return -1;
    }
    private static boolean plainInFlight(Projectile arrow) {
        if (arrow instanceof AbstractArrow shaft && (shaft.isNoPhysics() || shaft.shakeTime>0
                || ((MagnetoLodgedArrowAccessor)shaft).xgeneration$isInGround())) return false;
        return !MagnetoTaCZ.matches(arrow) && arrow.canUpdate() && !arrow.isRemoved()
            && arrow.getDeltaMovement().lengthSqr() > MIN_SPEED_SQR
            && !arrow.getPersistentData().contains(SUSPENDED,Tag.TAG_COMPOUND)
            && !arrow.getPersistentData().getBoolean(FIZZLED);
    }
    private static boolean disallowedOwner(ServerPlayer caster, Projectile arrow) {
        Entity shooter = arrow.getOwner();
        if (shooter instanceof OwnableEntity pet && pet.getOwner() != null) shooter = pet.getOwner();
        return shooter == caster || (shooter != null && caster.isAlliedTo(shooter))
            || (shooter instanceof LivingEntity living && MagnetoThrall.alliedTo(caster,living))
            || (shooter instanceof Player p && !mayFight(caster,p));
    }
    private static boolean mayFight(ServerPlayer caster, Player target) {
        return caster.server.isPvpAllowed() && target != caster && !caster.isAlliedTo(target)
            && caster.canHarmPlayer(target) && target.canHarmPlayer(caster);
    }
    private static boolean slotClear(ServerPlayer actor, Projectile arrow, Aim aim, Vec3 point) {
        var level = actor.serverLevel();
        var pos = BlockPos.containing(point);
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos)) return false;
        AABB box = arrow.getBoundingBox().move(point.subtract(arrow.position())).deflate(.03);
        return level.noCollision(null,box) && clear(level,aim.eye(),point,actor)
            && clear(level,arrow.position(),point,arrow);
    }
    private static boolean clear(ServerLevel level, Vec3 from, Vec3 to, Entity context) {
        return from.distanceToSqr(to) <= .000001 ||
            level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,context)).getType()
                == HitResult.Type.MISS;
    }
    public static boolean pausesNativeArrow(AbstractArrow arrow) {
        return !arrow.level().isClientSide && !arrow.isRemoved()
                && arrow.getPersistentData().contains(SUSPENDED,Tag.TAG_COMPOUND);
    }
    public static void afterMidTickCapture(AbstractArrow arrow) { MagnetoHeldSync.reparkAfterCapture(arrow); }

    private static void park(Projectile arrow,Aim aim,Vec3 point) {
        // The owner's yaw is defined even at straight up/down pitch. atan2(0,0) is not.
        pin(arrow,point,-aim.yaw(),-aim.pitch());
    }
    static void pin(Projectile arrow,Vec3 point,float yaw,float pitch) {
        // No velocity packet/forced teleport every stationary tick. Entity tracking owns
        // authoritative positions; the client interpolates the stationary local berth per frame.
        if (arrow.position().distanceToSqr(point)>1e-12) arrow.setPos(point);
        if (arrow.getDeltaMovement().lengthSqr()>0) arrow.setDeltaMovement(Vec3.ZERO);
        arrow.setYRot(yaw); arrow.setXRot(pitch);
        arrow.yRotO=yaw; arrow.xRotO=pitch;
    }
    private static void place(Projectile arrow, Vec3 point) {
        arrow.setPos(point.x,point.y,point.z);
        arrow.hasImpulse = true;
    }
    private static AbstractArrow.Pickup restore(AbstractArrow arrow) {
        var saved = arrow.getPersistentData().getCompound(SUSPENDED);
        arrow.getPersistentData().remove(SUSPENDED);
        arrow.setNoPhysics(false);
        arrow.setNoGravity(saved.getBoolean("gravityOff"));
        arrow.setCritArrow(saved.getBoolean("critical"));
        arrow.pickup = AbstractArrow.Pickup.byOrdinal(saved.getByte("pickup"));
        return arrow.pickup;
    }
    private static double resumeProjectile(Projectile shot) {
        var saved=shot.getPersistentData().getCompound(SUSPENDED);
        shot.getPersistentData().remove(SUSPENDED);
        shot.setNoGravity(saved.getBoolean("gravityOff"));
        shot.canUpdate(true);
        shot.hurtMarked=true;
        return saved.getDouble("speed");
    }

    private static void land(Caught caught) {
        MagnetoHeldSync.clear(caught.arrow());
        if (caught.bullet()!=null) MagnetoTaCZ.extinguish(caught.arrow());
        else if (caught.arrow() instanceof AbstractArrow arrow) quietlyLand(arrow);
        else resumeProjectile(caught.arrow());
    }
    private static void quietlyLand(AbstractArrow arrow) {
        if (arrow.getPersistentData().getBoolean(VIRTUAL)) {arrow.discard(); return;}
        restore(arrow);
        // A cancellation may never be used to drop harmful ammunition through an ally or a wall.
        // Let vanilla embed and handle any original permissible pickup as usual.
        arrow.getPersistentData().putBoolean(FIZZLED,true);
        arrow.getPersistentData().remove(REFLECTED);
        arrow.setNoGravity(false);
        arrow.setDeltaMovement(0,-.08,0);
        arrow.hasImpulse = true;
        arrow.hurtMarked = true;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void impact(ProjectileImpactEvent event) {
        Projectile arrow=event.getProjectile();
        if (event.getImpactResult() != ProjectileImpactEvent.ImpactResult.DEFAULT || MagnetoTaCZ.matches(arrow)
            || !(arrow.level() instanceof ServerLevel world) || !(event.getRayTraceResult() instanceof EntityHitResult hit))
            return;
        var tag = arrow.getPersistentData();
        if (tag.getBoolean(FIZZLED) || tag.contains(SUSPENDED,Tag.TAG_COMPOUND)) {
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
            return;
        }
        if (blocksReflectedHit(world,arrow,hit.getEntity())) {
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
            return;
        }
        if (!(hit.getEntity() instanceof ServerPlayer actor)) return;
        Field field = FIELDS.get(actor.getUUID());
        if (field == null || !valid(actor,field) || expired(actor,field,world.getGameTime())
            || world.getGameTime() - field.lastHoldTick > 1) return;
        // Fast projectiles can cross the entire defense radius between player ticks.
        // The authoritative hit location provides the approach direction on that exact tick.
        Vec3 probe = actor.getBoundingBox().inflate(.07)
            .clip(arrow.position(), arrow.position().add(arrow.getDeltaMovement())).orElse(hit.getLocation());
        if (tryCatch(actor,field,Aim.of(actor),arrow,probe,true))
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
    }

    @SubscribeEvent
    public static void recoverOnLoad(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof Projectile shot
                && shot.getPersistentData().contains(SUSPENDED,Tag.TAG_COMPOUND)) {
            if (shot instanceof AbstractArrow arrow) quietlyLand(arrow);
            else resumeProjectile(shot);
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) cancel(actor);
    }
    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) MagnetoHeldSync.sendMode(actor,fiveShot(actor));
    }
    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) {
            cancel(actor);
            MagnetoHeldSync.sendMode(actor,fiveShot(actor));
        }
    }
    @SubscribeEvent
    public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) cancel(actor);
    }
    @SubscribeEvent
    public static void watchdog(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || FIELDS.isEmpty()) return;
        MinecraftServer server = event.getServer();
        var expired = new ArrayList<UUID>();
        for (var entry : FIELDS.entrySet()) {
            Field field = entry.getValue();
            if (field.world.getServer() != server) continue;
            ServerPlayer actor = server.getPlayerList().getPlayer(entry.getKey());
            long now = field.world.getGameTime();
            if (actor == null || !valid(actor,field) || expired(actor,field,now) || now - field.lastHoldTick > 1)
                expired.add(entry.getKey());
        }
        for (UUID id : expired) {
            Field field = FIELDS.remove(id);
            if (field != null) close(server.getPlayerList().getPlayer(id),field);
        }
    }
    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        var it = FIELDS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (entry.getValue().world.getServer() != event.getServer()) continue;
            close(event.getServer().getPlayerList().getPlayer(entry.getKey()),entry.getValue());
            it.remove();
        }
    }
}
