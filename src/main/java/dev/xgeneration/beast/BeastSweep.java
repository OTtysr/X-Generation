package dev.xgeneration.beast;

import java.util.Comparator;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

public final class BeastSweep extends Ability {
    public static final int COOLDOWN = 45;
    private static final String READY = "xgeneration.beast.sweep_ready";
    private static final double RANGE = 2.8;

    @Override
    public void firstTick(LivingEntity e, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if (enabled && e instanceof ServerPlayer p) sweep(p);
    }

    public static boolean sweep(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || !p.onGround() || p.isPassenger() || p.isSleeping()
                || p.getAbilities().flying || !p.getMainHandItem().isEmpty() || !p.getOffhandItem().isEmpty()
                || !Beast.powered(p)) return false;
        var level = p.serverLevel();
        long now = level.getGameTime();
        if (p.getPersistentData().getLong(READY) > now) return false;
        p.getPersistentData().putLong(READY, now + COOLDOWN);

        Vec3 forward = Vec3.directionFromRotation(0, p.getYRot());
        p.swing(InteractionHand.MAIN_HAND, true);
        BeastWallKick.pose(p,true);
        level.playSound(null, p, SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, .85f, 1.15f);
        level.sendParticles(ParticleTypes.SWEEP_ATTACK, p.getX() + forward.x, p.getY(.55),
                p.getZ() + forward.z, 1, 0, 0, 0, 0);
        var candidates = level.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(RANGE),
                target -> eligible(p, target, forward));
        candidates.sort(Comparator.comparingDouble(target -> p.distanceToSqr(target)));
        int hits = 0;
        for (LivingEntity target : candidates) {
            if (!target.hurt(p.damageSources().playerAttack(p), 7f)) continue;
            target.knockback(.67, p.getX() - target.getX(), p.getZ() - target.getZ());
            level.sendParticles(ParticleTypes.CRIT, target.getX(), target.getY(.55), target.getZ(),
                    8, .21, .28, .21, .11);
            if (++hits == 3) break;
        }
        if (hits > 0) level.playSound(null, p, SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, .7f, .9f);
        return true;
    }

    private static boolean eligible(ServerPlayer p, LivingEntity target, Vec3 forward) {
        if (target == p || !target.isAlive() || target.isSpectator() || p.isAlliedTo(target)
                || target.isAlliedTo(p) || p.distanceToSqr(target) > RANGE * RANGE) return false;
        if (target instanceof Player other) {
            if (other.isCreative() || !p.serverLevel().getServer().isPvpAllowed() || !p.canHarmPlayer(other)) return false;
        } else if (!(target instanceof Enemy)) return false;
        Vec3 offset = target.position().subtract(p.position()).multiply(1, 0, 1);
        return offset.normalize().dot(forward) >= .5 && p.hasLineOfSight(target);
    }
}