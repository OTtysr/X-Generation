package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** The hand moves an existing mob, never a copy. Its AI, gravity and fuse keep ticking. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticHand {
    private static final int CHARGE = 6, MAX_HOLD = 100, TAP_CD = 60, THROW_CD = 140;
    private static final String TIMER = "XGenerationMagnetoHandUntil";
    private static final DustParticleOptions STEEL = new DustParticleOptions(new Vector3f(.72f,.65f,.87f), 1.4f);
    private static final DustParticleOptions ARC = new DustParticleOptions(new Vector3f(.73f,.10f,.88f), 1.1f);
    private static final Map<ServerPlayer, State> ACTIVE = new WeakHashMap<>();

    private MagneticHand() {}

    private static final class State {
        final ResourceKey<Level> dimension;
        final long pressed;
        UUID held, thrown;
        long expires;
        Vec3 previous;
        int movedAt;
        State(ServerPlayer p) {
            dimension = p.level().dimension();
            pressed = p.level().getGameTime();
        }
    }

    static int remaining(ServerPlayer p) {
        return (int)Math.min(THROW_CD, Math.max(0L,
                p.getPersistentData().getLong(TIMER) - p.level().getGameTime()));
    }

    private static void cooldown(ServerPlayer p, int ticks) {
        p.getPersistentData().putLong(TIMER, p.level().getGameTime() + ticks);
    }

    static void press(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || remaining(p) > 0 || ACTIVE.containsKey(p)) return;
        ACTIVE.put(p, new State(p));
    }

    static void tick(ServerPlayer p) {
        State s = ACTIVE.get(p);
        if (s == null) return;
        if (!p.isAlive() || p.isSpectator() || p.level().dimension() != s.dimension) { clear(p); return; }
        long now = p.level().getGameTime();
        if (s.thrown != null) {
            impactTick(p, s, now);
        } else if (s.held != null) {
            Mob m = resolve(p, s.held);
            if (now >= s.expires || m == null || boss(m) || m.distanceToSqr(p) > 10 * 10
                    || !p.hasLineOfSight(m) || !position(p, m)) {
                clear(p);
                return;
            }
            if ((now & 3) == 0) fingers(p, m.getBoundingBox().getCenter(), true);
        } else if (now - s.pressed >= CHARGE) {
            if (now - s.pressed >= CHARGE + MAX_HOLD) { clear(p); return; }
            catchTarget(p, s, now);
        }
    }

    static void release(ServerPlayer p) {
        State s = ACTIVE.get(p);
        if (s == null || s.thrown != null) return;
        if (!p.isAlive() || p.isSpectator() || s.dimension != p.level().dimension()) { clear(p); return; }
        long now = p.level().getGameTime();
        if (now - s.pressed < CHARGE) {
            ACTIVE.remove(p);
            slap(p);
            return;
        }
        // The release packet can precede the tick callback on the threshold tick.
        if (s.held == null && now - s.pressed < CHARGE + MAX_HOLD) catchTarget(p, s, now);
        if (s.held == null) { ACTIVE.remove(p); return; }
        Mob m = resolve(p, s.held);
        if (m == null || boss(m) || now >= s.expires || !p.hasLineOfSight(m)
                || p.distanceToSqr(m) > 10 * 10) { clear(p); return; }
        Vec3 v = p.getLookAngle().scale(1.85).add(0, .22, 0);
        if (!loaded(p, m.getBoundingBox().move(v))) { clear(p); return; }
        cooldown(p, THROW_CD);
        s.held = null;
        track(s, m);
        s.expires = now + 40;
        impulse(m, v);
        sound(p, m.position(), SoundEvents.TRIDENT_THROW, .75f);
    }

    static void clear(ServerPlayer p) {
        State s = ACTIVE.remove(p);
        if (s != null && s.held != null) cooldown(p, THROW_CD);
        // No persistent gravity, AI, flight, team, or collision flags to restore.
    }

    static boolean holding(Entity e) {
        for (State s : ACTIVE.values())
            if (s.dimension == e.level().dimension() && e.getUUID().equals(s.held)) return true;
        return false;
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth() >= 150
                || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static boolean enemy(ServerPlayer p, Mob m) {
        return m.isAlive() && !m.isSpectator() && !m.isInvulnerable() && !MagneticCurtain.controls(m)
                && (m instanceof Enemy || m.getTarget() == p || boss(m))
                && !m.isPassenger() && !m.isVehicle() && !p.isAlliedTo(m) && !m.isAlliedTo(p)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID() != null)
                && !m.getPersistentData().contains("VenomMinion");
    }

    private static Mob resolve(ServerPlayer p, UUID id) {
        return p.serverLevel().getEntity(id) instanceof Mob m && enemy(p,m) ? m : null;
    }

    private static void slap(ServerPlayer p) {
        Vec3 eye = p.getEyePosition(), dir = p.getLookAngle();
        Vec3 end = eye.add(dir.scale(9));
        var list = p.serverLevel().getEntitiesOfClass(Mob.class, new AABB(eye, end).inflate(2.5),
                m -> enemy(p,m) && !holding(m) && p.hasLineOfSight(m));
        list.sort(Comparator.comparingDouble(m -> m.distanceToSqr(p)));
        int count = 0;
        for (Mob m : list) {
            Vec3 delta = m.getBoundingBox().getCenter().subtract(eye);
            double along = delta.dot(dir);
            if (along < 0 || along > 9 || delta.lengthSqr() - along * along > 6.25) continue;
            if (m.isBlocking()) m.stopUsingItem();
            hit(p, m, 14);
            if (!boss(m) && m.isAlive()) {
                MagneticZone.free(m);
                impulse(m, dir.scale(1.65).add(0, .36, 0));
            }
            if (++count == 12) break;
        }
        cooldown(p, TAP_CD);
        fingers(p, eye.add(dir.scale(2.5)), false);
        sound(p, p.position(), SoundEvents.PLAYER_ATTACK_SWEEP, .65f);
    }

    private static void catchTarget(ServerPlayer p, State s, long now) {
        Vec3 eye = p.getEyePosition(), dir = p.getLookAngle();
        int reach = 20;
        for (int i = 1; i <= reach; i++) {
            if (!p.level().hasChunkAt(BlockPos.containing(eye.add(dir.scale(i))))) { reach = i - 1; break; }
        }
        Vec3 end = p.level().clip(new ClipContext(eye, eye.add(dir.scale(reach)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getLocation();
        var result = ProjectileUtil.getEntityHitResult(p.level(), p, eye, end,
                new AABB(eye, end).inflate(1), e -> e instanceof Mob m && enemy(p,m) && !holding(m));
        if (result != null && result.getEntity() instanceof Mob m && p.hasLineOfSight(m)) {
            if (boss(m)) {
                ACTIVE.remove(p);
                cooldown(p, THROW_CD);
                hit(p, m, 32);
                burst(p, m.getBoundingBox().getCenter());
                return;
            }
            if (position(p, m)) {
                s.held = m.getUUID();
                s.expires = now + MAX_HOLD;
                fingers(p, m.getBoundingBox().getCenter(), true);
                sound(p, m.position(), SoundEvents.BEACON_POWER_SELECT, 1.35f);
                return;
            }
        }
        ACTIVE.remove(p);
        p.displayClientMessage(Component.literal("磁铸巨手：瞄准 20 格内的敌人，留出抓取空间"), true);
    }

    private static boolean loaded(ServerPlayer p, AABB box) {
        Level l = p.level();
        return box.minY >= l.getMinBuildHeight() && box.maxY <= l.getMaxBuildHeight()
                && l.getWorldBorder().isWithinBounds(box)
                && l.hasChunkAt(BlockPos.containing(box.minX, box.minY, box.minZ))
                && l.hasChunkAt(BlockPos.containing(box.maxX, box.minY, box.maxZ))
                && l.hasChunkAt(BlockPos.containing(box.minX, box.minY, box.maxZ))
                && l.hasChunkAt(BlockPos.containing(box.maxX, box.minY, box.minZ));
    }

    /** Trace the mob's full volume, not just the crosshair ray, and shorten the grip near walls. */
    private static boolean position(ServerPlayer p, Mob m) {
        Vec3 eye = p.getEyePosition(), dir = p.getLookAngle();
        AABB box = m.getBoundingBox().deflate(.001);
        for (double reach = 3.1; reach >= 1.1; reach -= .4) {
            Vec3 at = eye.add(dir.scale(reach)).add(0, -m.getBbHeight() * .5, 0);
            Vec3 delta = at.subtract(m.position());
            AABB dest = box.move(delta);
            if (dest.intersects(p.getBoundingBox()) || !loaded(p, dest)
                    || !p.level().noCollision(m, dest)) continue;
            if (!p.level().getEntities(m, dest, e -> e instanceof net.minecraft.world.entity.LivingEntity
                    && e.isAlive() && !e.isSpectator()).isEmpty()) continue;
            int n = Math.max(1, (int)Math.ceil(delta.length() / .25));
            if (n > 100) return false;
            for (int i = 1; i <= n; i++) {
                AABB segment = box.move(delta.scale((i - 1.0) / n)).expandTowards(delta.scale(1.0 / n));
                if (!loaded(p, segment) || p.level().getBlockCollisions(m, segment).iterator().hasNext()) return false;
            }
            if (!holding(m)) MagneticZone.free(m);
            m.getNavigation().stop();
            m.setPos(at);
            impulse(m, Vec3.ZERO);
            return true;
        }
        return false;
    }

    private static void impulse(Mob m, Vec3 v) {
        m.setDeltaMovement(v);
        m.hurtMarked = true;
        m.fallDistance = 0;
    }

    private static void hit(ServerPlayer p, Mob m, float damage) {
        Vec3 old = m.getDeltaMovement();
        m.hurt(p.damageSources().indirectMagic(p,p), damage);
        if (boss(m)) { m.setDeltaMovement(old); m.hurtMarked = true; }
    }

    private static void track(State s, Mob m) {
        s.thrown = m.getUUID();
        s.previous = m.getBoundingBox().getCenter();
        s.movedAt = m.tickCount;
    }

    /** A swap keeps the trajectory at its old location. Transfer the hit record, not the mob's state. */
    static void swapped(ServerPlayer p, Entity a, Entity b) {
        State s = ACTIVE.get(p);
        if (s == null || s.thrown == null) return;
        Entity next = s.thrown.equals(a.getUUID()) ? b : s.thrown.equals(b.getUUID()) ? a : null;
        if (next == null) return;
        if (next instanceof Mob m && enemy(p,m) && !boss(m)) track(s, m);
        else ACTIVE.remove(p);
    }

    private static void impactTick(ServerPlayer p, State s, long now) {
        Mob m = resolve(p, s.thrown);
        if (m == null || boss(m) || now >= s.expires || holding(m)) { ACTIVE.remove(p); return; }
        if (m.tickCount == s.movedAt) return;
        Vec3 from = s.previous, to = m.getBoundingBox().getCenter();
        if (from.distanceToSqr(to) > 25) { ACTIVE.remove(p); return; }
        double w = m.getBbWidth() * .5, h = m.getBbHeight() * .5;
        Mob first = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (Mob other : p.serverLevel().getEntitiesOfClass(Mob.class,
                new AABB(from, to).inflate(w, h, w), x -> x != m && enemy(p,x) && !holding(x))) {
            AABB body = other.getBoundingBox().inflate(w, h, w);
            Vec3 at = body.contains(from) ? from : body.clip(from, to).orElse(null);
            if (at == null || !m.hasLineOfSight(other)) continue;
            double dist = from.distanceToSqr(at);
            if (dist < nearest) { first = other; nearest = dist; }
        }
        if (first != null || m.horizontalCollision || m.verticalCollision || m.onGround()) {
            ACTIVE.remove(p);
            hit(p, m, 18);
            if (first != null) hit(p, first, 24);
            burst(p, to);
        } else {
            track(s,m);
        }
    }

    /** Guard only a direct hit intersecting the held body; explosions, rear attacks and magic pass. */
    @SubscribeEvent
    public static void guard(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator()) return;
        State s = ACTIVE.get(p);
        if (s == null || s.held == null || s.dimension != p.level().dimension()
                || p.level().getGameTime() >= s.expires || event.getAmount() <= 0) return;
        var source = event.getSource();
        if (source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypeTags.BYPASSES_SHIELD)
                || !(source.getEntity() instanceof Mob attacker) || !enemy(p, attacker)) return;
        Mob shield = resolve(p, s.held);
        if (shield == null || !p.hasLineOfSight(shield) || shield.distanceToSqr(p) > 25) return;
        Entity direct = source.getDirectEntity();
        Vec3 to = p.getBoundingBox().getCenter();
        Vec3 from;
        if (direct instanceof Projectile projectile && source.is(DamageTypeTags.IS_PROJECTILE)) {
            // Actual travelled segment only: never block a shot which started in front of the shield.
            from = new Vec3(projectile.xOld, projectile.yOld, projectile.zOld);
            Vec3 motion = projectile.getDeltaMovement();
            if (motion.lengthSqr() < .001 || motion.dot(to.subtract(from)) <= 0) return;
            to = from.add(motion);
            var victimHit = p.getBoundingBox().inflate(.15).clip(from, to);
            if (victimHit.isEmpty()) return;
            to = victimHit.get();
        } else if (direct == attacker && (source.is(DamageTypes.MOB_ATTACK)
                || source.is(DamageTypes.MOB_ATTACK_NO_AGGRO))) {
            if (attacker == shield) { event.setCanceled(true); return; }
            from = attacker.getEyePosition();
        } else return;
        AABB body = shield.getBoundingBox().inflate(.05);
        if (!body.contains(from) && body.clip(from, to).isEmpty()) return;
        if (shield.getBoundingBox().getCenter().subtract(p.getEyePosition()).dot(p.getLookAngle()) <= 0) return;
        event.setCanceled(true);
        shield.hurt(source, event.getAmount());
        sound(p, shield.position(), SoundEvents.SHIELD_BLOCK, 1.3f);
    }

    private static void sound(ServerPlayer p, Vec3 pos, net.minecraft.sounds.SoundEvent sound, float pitch) {
        p.serverLevel().playSound(null, pos.x, pos.y, pos.z, sound, SoundSource.PLAYERS, .75f, pitch);
    }

    private static void burst(ServerPlayer p, Vec3 pos) {
        p.serverLevel().sendParticles(ParticleTypes.CRIT, pos.x, pos.y, pos.z, 24, .5, .5, .5, .12);
        sound(p, pos, SoundEvents.ANVIL_LAND, 1.25f);
    }

    /** A broad palm with four articulated finger tips and a shorter thumb. */
    private static void fingers(ServerPlayer p, Vec3 center, boolean gripping) {
        Vec3 forward = p.getLookAngle();
        Vec3 right = forward.cross(new Vec3(0,1,0));
        if (right.lengthSqr() < .001) right = new Vec3(1,0,0);
        right = right.normalize();
        Vec3 up = right.cross(forward).normalize();
        Vec3 palm = center.subtract(forward.scale(.57)).add(up.scale(-.4));
        for (int i = 0; i < 4; i++) {
            Vec3 base = palm.add(right.scale((i - 1.5) * .38));
            for (int j = 0; j < 3; j++) {
                Vec3 tip = base.add(up.scale(j * .56)).add(forward.scale(gripping ? .26 * j * j : .08 * j));
                p.serverLevel().sendParticles(j == 2 ? ARC : STEEL, tip.x, tip.y, tip.z, 3, .09, .12, .09, .01);
            }
        }
        Vec3 thumb = palm.add(right.scale(-.88)).add(forward.scale(.72));
        p.serverLevel().sendParticles(ARC, thumb.x, thumb.y, thumb.z, 5, .12, .14, .12, .01);
    }
}
