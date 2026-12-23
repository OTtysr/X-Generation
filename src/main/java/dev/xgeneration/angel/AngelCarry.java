package dev.xgeneration.angel;

import com.google.common.collect.MapMaker;
import java.util.Comparator;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Server-authoritative Aerial Carry for White-Wing Angel:
 * press Carry key (G) near an entity/ally to pick them up and fly with them; press again to release or hurl.
 */
final class AngelCarry {
    private static final double GRAB_RANGE = 3.5;
    private static final Map<ServerPlayer, CarryState> HELD = new MapMaker().weakKeys().makeMap();

    private static final class CarryState {
        final ServerLevel level;
        final LivingEntity target;
        Vec3 prevPos;

        CarryState(ServerLevel level, LivingEntity target, Vec3 pos) {
            this.level = level;
            this.target = target;
            this.prevPos = pos;
        }
    }

    private AngelCarry() {}

    static boolean isCarrying(ServerPlayer p) {
        return HELD.containsKey(p);
    }

    static boolean isCarriedBy(ServerPlayer p, LivingEntity e) {
        CarryState s = HELD.get(p);
        return s != null && s.target == e;
    }

    static boolean toggle(ServerPlayer p) {
        CarryState existing = HELD.get(p);
        if (existing != null) {
            release(p, true);
            return true;
        }
        if (!AngelCombat.authorized(p) || p.isInWaterOrBubble() || p.isInLava() || p.isPassenger()) return false;
        ServerLevel level = p.serverLevel();
        Vec3 origin = p.position().add(0, p.getBbHeight() * 0.55, 0);
        Vec3 look = p.getLookAngle().normalize();
        var candidates = level.getEntitiesOfClass(LivingEntity.class, new AABB(origin, origin).inflate(GRAB_RANGE), e -> eligible(p, e));
        if (candidates.isEmpty()) return false;
        candidates.sort(Comparator.comparingDouble(e -> {
            Vec3 d = e.getBoundingBox().getCenter().subtract(origin);
            double dist = d.length();
            double align = dist > 1e-4 ? d.normalize().dot(look) : 1.0;
            return dist - align * 1.4;
        }));
        LivingEntity target = candidates.get(0);
        HELD.put(p, new CarryState(level, target, p.position()));
        target.fallDistance = 0f;
        target.setNoGravity(true);
        if (target instanceof net.minecraft.world.entity.Mob mob) {
            mob.getNavigation().stop();
            mob.setTarget(null);
        }
        AngelCombat.setCarryCue(p, true);
        AngelCombatNetwork.broadcastCarry(p, target.getId());
        level.playSound(null, p.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.7f, 1.15f);
        return true;
    }

    static void tick(ServerPlayer p) {
        CarryState s = HELD.get(p);
        if (s == null) return;
        LivingEntity t = s.target;
        if (!AngelCombat.authorized(p) || p.serverLevel() != s.level || p.isRemoved() || !p.isAlive()
                || p.isInWaterOrBubble() || p.isInLava() || p.isPassenger()
                || t.isRemoved() || !t.isAlive() || t.level() != s.level || t.isPassenger()) {
            release(p, false);
            return;
        }
        Vec3 cur = p.position();
        Vec3 vel = cur.subtract(s.prevPos);
        if (vel.lengthSqr() > 9.0) vel = Vec3.ZERO;
        Vec3 fwd = new Vec3(p.getLookAngle().x, 0, p.getLookAngle().z);
        if (fwd.lengthSqr() > 1e-4) fwd = fwd.normalize();
        else fwd = new Vec3(0, 0, 1);

        // Place target's upper back/shoulders directly between Angel's outstretched hands,
        // leading by 1 tick of flight velocity so it never lags behind at high speed!
        double handY = p.onGround() ? 0.95 : 0.45;
        double feetY = handY - Math.min(1.25, t.getBbHeight() * 0.72);
        Vec3 anchor = cur.add(vel).add(fwd.scale(0.62)).add(0, feetY, 0);
        if (s.level.noCollision(t, t.getBoundingBox().move(anchor.subtract(t.position())))) {
            t.teleportTo(anchor.x, anchor.y, anchor.z);
        } else {
            Vec3 fallback = cur.add(fwd.scale(0.45)).add(0, 0.25, 0);
            t.teleportTo(fallback.x, fallback.y, fallback.z);
        }
        if (t instanceof net.minecraft.world.entity.Mob mob) {
            mob.getNavigation().stop();
            if (mob.getTarget() == p) mob.setTarget(null);
        }
        t.setDeltaMovement(vel);
        t.hurtMarked = true;
        t.fallDistance = 0f;
        s.prevPos = cur;
    }

    static void release(ServerPlayer p, boolean intentional) {
        CarryState s = HELD.remove(p);
        if (s == null) return;
        AngelCombat.setCarryCue(p, false);
        AngelCombatNetwork.broadcastCarry(p, -1);
        LivingEntity t = s.target;
        t.setNoGravity(false);
        if (t.isRemoved() || !t.isAlive() || t.level() != s.level) return;

        Vec3 vel = p.position().subtract(s.prevPos);
        double speed = vel.length();
        boolean friendly = (t instanceof Player) || p.isAlliedTo(t);

        if (intentional && !friendly && speed >= 0.45 && speed <= 3.5) {
            // High-speed aerial throw: hurl enemy forward along flight velocity!
            Vec3 launch = vel.scale(1.35).add(0, 0.18, 0);
            t.setDeltaMovement(launch);
            t.hurtMarked = true;
            s.level.playSound(null, p.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.85f, 0.78f);
        } else {
            // Safe drop (rescue teammate or gentle ground release): prevent fall damage!
            t.fallDistance = 0f;
            if (!p.onGround()) {
                t.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false, true));
            }
            t.setDeltaMovement(vel.scale(0.35));
            t.hurtMarked = true;
            s.level.playSound(null, p.blockPosition(), SoundEvents.PHANTOM_FLAP, SoundSource.PLAYERS, 0.55f, 1.25f);
        }
    }

    static void forget(ServerPlayer p) {
        release(p, false);
    }

    private static boolean eligible(ServerPlayer p, LivingEntity e) {
        if (e == p || !e.isAlive() || e.isRemoved() || e.isSpectator() || e.isPassenger()) return false;
        if (e instanceof ArmorStand || e instanceof EnderDragon || e instanceof WitherBoss) return false;
        if (e.getBbWidth() > 1.8f || e.getBbHeight() > 2.6f) return false;
        if (e instanceof Player other && other.isCreative()) return false;
        return true;
    }
}
