package dev.xgeneration.mutant;

import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.GeneSurvey;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.EnumSet;

/** Character-specific retaliation AI for Magneto, Professor X, and Apocalypse NPCs. */
final class MutantCombat extends Goal {
    private static final int CLOSE = 1, CONTROL = 2, RANGED = 3, SHIELD = 4, TRANSFORM = 5;
    private static final ResourceKey<DamageType> MENTAL =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("mental_damage"));
    private static final DustParticleOptions MAG_RED = new DustParticleOptions(new Vector3f(0.82f, 0.16f, 0.35f), 1.2f);
    private static final DustParticleOptions MAG_PURPLE = new DustParticleOptions(new Vector3f(0.58f, 0.32f, 0.85f), 1.1f);
    private static final DustParticleOptions XAVIER_CYAN = new DustParticleOptions(new Vector3f(0.52f, 0.86f, 0.96f), 1.15f);
    private static final DustParticleOptions APOC_GOLD = new DustParticleOptions(new Vector3f(0.76f, 0.56f, 0.96f), 1.35f);

    private final MutantMob actor;
    private LivingEntity foe;
    private int windup, recovery, age, nextShield, nextControl, nextClose, nextPunch;
    private boolean strafeLeft;

    MutantCombat(MutantMob actor) {
        this.actor = actor;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    private boolean valid(LivingEntity target) {
        return target != null && target != actor && target.isAlive() && !target.isRemoved()
            && target.level() == actor.level() && !target.isSpectator()
            && !(target instanceof Player player && player.isCreative())
            && !actor.isAlliedTo(target) && actor.canAttack(target);
    }

    @Override public boolean canUse() { return valid(actor.getTarget()); }
    @Override public boolean canContinueToUse() { return foe == actor.getTarget() && valid(foe); }
    @Override public boolean requiresUpdateEveryTick() { return true; }

    @Override
    public void start() {
        foe = actor.getTarget();
        age = windup = nextClose = nextPunch = 0;
        nextControl = 36;
        nextShield = 64;
        recovery = 10;
        actor.setCastKind(0);
        strafeLeft = actor.getRandom().nextBoolean();
    }

    @Override
    public void stop() {
        actor.getNavigation().stop();
        actor.setCastKind(0);
        if (!valid(actor.getTarget()) && actor.supportsAlternateForm()) {
            actor.setAlternate(false);
        }
        foe = null;
    }

    @Override
    public void tick() {
        if (!canContinueToUse()) return;
        age++;
        actor.getLookControl().setLookAt(foe, 35, 30);
        double distance = actor.distanceTo(foe);
        boolean duel = dev.xgeneration.xavier.XavierAbility.inDuel(actor, foe);
        boolean visible = actor.hasLineOfSight(foe);
        float hp = actor.getHealth() / actor.getMaxHealth();

        if (actor.supportsAlternateForm()) {
            if (actor.isAlternate() && hp >= 0.75f) {
                actor.setAlternate(false);
                actor.setCastKind(0);
                windup = 0;
            }
            if (!duel && !actor.isAlternate() && hp <= 0.45f && actor.getCastKind() != TRANSFORM) {
                begin(TRANSFORM, 16);
                return;
            }
        }

        if (windup > 0) {
            int kind = actor.getCastKind();
            boolean self = kind == TRANSFORM || kind == SHIELD;
            if (self && duel) {
                windup = 0;
                actor.setCastKind(0);
                return;
            }
            if (!self && !visible) {
                windup = 0;
                recovery = 8;
                actor.setCastKind(0);
            } else if (--windup == 0) {
                if (self || distance <= reach(kind)) resolve(kind);
                actor.setCastKind(0);
                recovery = self ? 10 : (actor.isAlternate() ? 22 : 28);
            }
            return;
        }

        if (recovery > 0) recovery--;
        if (!visible || distance > 13) {
            if (age % 10 == 1 || (actor.getNavigation().isDone() && age % 5 == 0)) {
                actor.getNavigation().moveTo(foe, 1.1);
            }
            if (!visible || distance > 18) return;
        } else {
            actor.getNavigation().stop();
            if (age % 40 == 0) strafeLeft = !strafeLeft;
            if (actor.onGround() && distance < 10) {
                actor.getMoveControl().strafe(distance < 5 ? -0.6f : 0.0f, strafeLeft ? 0.3f : -0.3f);
            }
        }

        if (recovery > 0) {
            if (!duel && distance < 2.2 && age >= nextPunch) {
                nextPunch = age + 30;
                actor.doHurtTarget(foe);
            }
            return;
        }

        if (distance < 5.5 && age >= nextClose) {
            begin(CLOSE, 10);
        } else if (!duel && age >= nextShield && (hp < 0.80f || actor.hurtTime > 0)) {
            begin(SHIELD, 8);
        } else if (age >= nextControl && distance <= 15) {
            begin(CONTROL, 13);
        } else {
            begin(RANGED, 14);
        }
    }

    private double reach(int kind) {
        return switch (kind) {
            case CLOSE -> 6.5;
            case CONTROL -> 16.0;
            default -> 20.0;
        };
    }

    private void begin(int kind, int ticks) {
        actor.getNavigation().stop();
        actor.setCastKind(kind);
        windup = ticks;
        actor.playSound(SoundEvents.EVOKER_PREPARE_ATTACK, 0.55f, kind == TRANSFORM ? 0.7f : 1.25f);
    }

    private void resolve(int kind) {
        if (!(actor.level() instanceof ServerLevel level)) return;
        GeneSurvey.Lineage lineage = actor.geneLineage();

        if (kind == TRANSFORM) {
            actor.setAlternate(true);
            actor.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 40, 1, false, false));
            actor.playSound(SoundEvents.WITHER_SPAWN, 0.7f, 0.65f);
            level.sendParticles(APOC_GOLD, actor.getX(), actor.getY() + 1.4, actor.getZ(), 28, 0.8, 1.1, 0.8, 0.05);
            return;
        }
        if (kind == SHIELD) {
            nextShield = age + 180;
            actor.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, 60, 1, false, false));
            actor.playSound(lineage == GeneSurvey.Lineage.MAGNETO ? SoundEvents.ANVIL_LAND : SoundEvents.AMETHYST_BLOCK_CHIME, 0.6f, 1.2f);
            ParticleOptions p = lineage == GeneSurvey.Lineage.MAGNETO ? MAG_PURPLE
                : lineage == GeneSurvey.Lineage.XAVIER ? XAVIER_CYAN : APOC_GOLD;
            ring(level, actor.position().add(0, 1.0, 0), 1.3, p, 18);
            return;
        }

        Vec3 away = foe.position().subtract(actor.position()).multiply(1, 0, 1);
        away = away.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : away.normalize();

        switch (lineage) {
            case MAGNETO -> resolveMagneto(level, kind, away);
            case XAVIER -> resolveXavier(level, kind, away);
            case APOCALYPSE -> resolveApocalypse(level, kind, away);
            case CYCLOPS -> resolveCyclops(level, kind, away);
            case QUICKSILVER -> resolveQuicksilver(level, kind, away);
            case BLACK_BOLT -> resolveBlackBolt(level, kind, away);
            case SCARLET_WITCH -> resolveScarletWitch(level, kind, away);
            default -> hit(3.0f, false);
        }
    }

    private void resolveCyclops(ServerLevel level, int kind, Vec3 away) {
        Vec3 eye = actor.getEyePosition();
        Vec3 targetPos = foe.getBoundingBox().getCenter();
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 50;
                dev.xgeneration.cyclops.CyclopsFx.broadcastMobBeam(actor, eye, targetPos, 0.55f, 8);
                actor.playSound(SoundEvents.WARDEN_SONIC_BOOM, 0.65f, 1.35f);
                if (hit(4.5f, false)) push(away.scale(1.15), 0.34);
            }
            case CONTROL -> {
                nextControl = age + 100;
                dev.xgeneration.cyclops.CyclopsFx.broadcastMobBeam(actor, eye, targetPos, 0.42f, 10);
                actor.playSound(SoundEvents.BLAZE_SHOOT, 0.8f, 0.95f);
                if (hit(5.0f, false)) push(away.scale(0.85), 0.22);
            }
            default -> {
                dev.xgeneration.cyclops.CyclopsFx.broadcastMobBeam(actor, eye, targetPos, 0.28f, 7);
                actor.playSound(SoundEvents.BLAZE_SHOOT, 0.65f, 1.2f);
                hit(3.5f, false);
            }
        }
    }

    private void resolveQuicksilver(ServerLevel level, int kind, Vec3 away) {
        actor.setAlternate(true);
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 34;
                ring(level, actor.position().add(0, 0.9, 0), 2.4, XAVIER_CYAN, 20);
                actor.playSound(SoundEvents.GENERIC_EXPLODE, 0.55f, 1.55f);
                if (hit(4.5f, false)) push(away.scale(1.15), 0.36);
            }
            case CONTROL -> {
                nextControl = age + 70;
                Vec3 dash = foe.position().subtract(away.scale(1.4));
                beam(level, actor.position().add(0, 1.0, 0), foe.position().add(0, 1.0, 0), XAVIER_CYAN, 16);
                if (level.isEmptyBlock(net.minecraft.core.BlockPos.containing(dash.x, dash.y + 0.5, dash.z))) {
                    actor.teleportTo(dash.x, dash.y, dash.z);
                }
                actor.playSound(SoundEvents.ENDERMAN_TELEPORT, 0.75f, 1.85f);
                if (hit(5.5f, false)) push(away.scale(0.95), 0.28);
            }
            default -> {
                beam(level, actor.position().add(0, 1.0, 0), foe.position().add(0, 1.0, 0), XAVIER_CYAN, 12);
                actor.playSound(SoundEvents.PLAYER_ATTACK_SWEEP, 0.75f, 1.65f);
                hit(3.8f, false);
            }
        }
    }

    private void resolveBlackBolt(ServerLevel level, int kind, Vec3 away) {
        Vec3 eye = actor.getEyePosition();
        Vec3 dir = foe.getBoundingBox().getCenter().subtract(eye);
        dir = dir.lengthSqr() < 1e-4 ? away : dir.normalize();
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 50;
                dev.xgeneration.blackbolt.BlackBoltFx.broadcastWave(
                    level, dev.xgeneration.blackbolt.BlackBoltFx.WaveKind.KINGS_FIST_SHOCK,
                    actor.getId(), eye.add(dir.scale(2.0)), dir, 4.0f, 3.6f, 14);
                actor.playSound(SoundEvents.GENERIC_EXPLODE, 0.7f, 1.35f);
                if (hit(5.5f, false)) push(away.scale(1.25), 0.42);
            }
            case CONTROL -> {
                nextControl = age + 95;
                dev.xgeneration.blackbolt.BlackBoltFx.broadcastWave(
                    level, dev.xgeneration.blackbolt.BlackBoltFx.WaveKind.WHISPER_CONE,
                    actor.getId(), eye.add(dir.scale(0.6)), dir, 15.0f, 3.4f, 16);
                actor.playSound(SoundEvents.WARDEN_SONIC_BOOM, 0.85f, 1.25f);
                if (hit(6.0f, false)) push(away.scale(1.45), 0.44);
            }
            default -> {
                float reach = (float) Math.min(24.0, Math.max(2.0, eye.distanceTo(foe.getBoundingBox().getCenter())));
                dev.xgeneration.blackbolt.BlackBoltFx.broadcastWave(
                    level, dev.xgeneration.blackbolt.BlackBoltFx.WaveKind.FORK_BEAM,
                    actor.getId(), eye.add(0, 0.12, 0), dir, reach, 0.36f, 12);
                actor.playSound(SoundEvents.BEACON_ACTIVATE, 0.75f, 1.75f);
                hit(4.5f, false);
            }
        }
    }

    private void resolveScarletWitch(ServerLevel level, int kind, Vec3 away) {
        actor.setAlternate(true);
        Vec3 eye = actor.getEyePosition();
        Vec3 target = foe.getBoundingBox().getCenter();
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 48;
                dev.xgeneration.scarletwitch.ScarletWitchFx.broadcastVfx(
                    level, dev.xgeneration.scarletwitch.ScarletWitchFx.VfxKind.REALITY_CRUSH,
                    actor.getId(), target, target, 2.8f, 14);
                actor.playSound(SoundEvents.WITHER_BREAK_BLOCK, 0.8f, 0.75f);
                if (hit(6.0f, false)) push(away.scale(1.35), 0.45);
            }
            case CONTROL -> {
                nextControl = age + 90;
                dev.xgeneration.scarletwitch.ScarletWitchFx.broadcastVfx(
                    level, dev.xgeneration.scarletwitch.ScarletWitchFx.VfxKind.SPIRAL_BEAM,
                    actor.getId(), eye, target, 0.50f, 14);
                actor.playSound(SoundEvents.BEACON_POWER_SELECT, 0.85f, 1.45f);
                if (hit(6.5f, false)) {
                    foe.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 26, 1, false, false));
                }
            }
            default -> {
                dev.xgeneration.scarletwitch.ScarletWitchFx.broadcastVfx(
                    level, dev.xgeneration.scarletwitch.ScarletWitchFx.VfxKind.CHAOS_BOLT,
                    actor.getId(), eye, target, 1.5f, 11);
                actor.playSound(SoundEvents.EVOKER_CAST_SPELL, 0.75f, 1.25f);
                hit(5.0f, false);
            }
        }
    }

    private void resolveMagneto(ServerLevel level, int kind, Vec3 away) {
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 54;
                ring(level, actor.position().add(0, 1.0, 0), 2.2, MAG_RED, 22);
                actor.playSound(SoundEvents.IRON_GOLEM_ATTACK, 0.85f, 0.8f);
                if (hit(4.0f, false)) push(away.scale(1.05), 0.34);
            }
            case CONTROL -> {
                nextControl = age + 120;
                beam(level, actor.getEyePosition(), foe.getEyePosition(), MAG_PURPLE, 14);
                actor.playSound(SoundEvents.ANVIL_PLACE, 0.65f, 1.35f);
                if (hit(3.0f, false)) {
                    foe.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 18, 1, false, false));
                    push(away.scale(-0.75), 0.28);
                }
            }
            default -> {
                beam(level, actor.getEyePosition(), foe.getEyePosition(), MAG_RED, 16);
                actor.playSound(SoundEvents.TRIDENT_THROW, 0.7f, 1.15f);
                hit(4.0f, false);
            }
        }
    }

    private void resolveXavier(ServerLevel level, int kind, Vec3 away) {
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 52;
                ring(level, actor.position().add(0, 1.1, 0), 2.5, XAVIER_CYAN, 26);
                actor.playSound(SoundEvents.AMETHYST_BLOCK_RESONATE, 0.8f, 1.4f);
                if (hit(3.5f, true)) push(away.scale(0.92), 0.30);
            }
            case CONTROL -> {
                nextControl = age + 115;
                beam(level, actor.getEyePosition(), foe.getEyePosition(), XAVIER_CYAN, 16);
                actor.playSound(SoundEvents.BEACON_DEACTIVATE, 0.65f, 1.5f);
                if (hit(3.0f, true)) {
                    foe.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 45, 3, false, false));
                }
            }
            default -> {
                beam(level, actor.getEyePosition(), foe.getEyePosition(), ParticleTypes.END_ROD, 14);
                actor.playSound(SoundEvents.AMETHYST_CLUSTER_HIT, 0.7f, 1.3f);
                hit(3.5f, true);
            }
        }
    }

    private void resolveApocalypse(ServerLevel level, int kind, Vec3 away) {
        boolean giant = actor.isAlternate();
        switch (kind) {
            case CLOSE -> {
                nextClose = age + 56;
                var sand = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.SANDSTONE.defaultBlockState());
                ring(level, actor.position().add(0, 0.25, 0), giant ? 3.2 : 2.3, sand, 28);
                actor.playSound(SoundEvents.GENERIC_EXPLODE, 0.65f, 0.85f);
                if (hit(giant ? 6.0f : 4.5f, false)) push(away.scale(giant ? 1.15 : 0.88), giant ? 0.48 : 0.36);
            }
            case CONTROL -> {
                nextControl = age + 125;
                var sand = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.SAND.defaultBlockState());
                beam(level, actor.position().add(0, 0.4, 0), foe.position().add(0, 0.5, 0), sand, 18);
                actor.playSound(SoundEvents.SAND_BREAK, 0.9f, 0.75f);
                if (hit(giant ? 4.0f : 3.0f, false)) {
                    foe.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 4, false, false));
                }
            }
            default -> {
                beam(level, actor.getEyePosition(), foe.getEyePosition(), APOC_GOLD, 20);
                actor.playSound(SoundEvents.BEACON_ACTIVATE, 0.7f, 0.85f);
                hit(giant ? 5.5f : 4.0f, false);
            }
        }
    }

    private boolean hit(float damage, boolean mental) {
        if (dev.xgeneration.xavier.XavierAbility.inDuel(actor, foe)) {
            dev.xgeneration.xavier.XavierAbility.opponentSpell(actor, foe, damage);
            return false;
        }
        if (mental) {
            var holder = actor.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolder(MENTAL);
            if (holder.isPresent()) {
                return foe.hurt(new DamageSource(holder.get(), actor), damage);
            }
        }
        return foe.hurt(actor.damageSources().mobAttack(actor), damage);
    }

    private void push(Vec3 horizontal, double lift) {
        foe.push(horizontal.x, lift, horizontal.z);
        foe.hurtMarked = true;
    }

    private static void ring(ServerLevel level, Vec3 center, double radius, ParticleOptions particle, int count) {
        for (int i = 0; i < count; i++) {
            double a = (Math.PI * 2.0 * i) / count;
            level.sendParticles(particle, center.x + Math.cos(a) * radius, center.y, center.z + Math.sin(a) * radius, 1, 0, 0, 0, 0);
        }
    }

    private static void beam(ServerLevel level, Vec3 from, Vec3 to, ParticleOptions particle, int steps) {
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            Vec3 p = from.lerp(to, t);
            level.sendParticles(particle, p.x, p.y, p.z, 1, 0.04, 0.04, 0.04, 0);
        }
    }
}
