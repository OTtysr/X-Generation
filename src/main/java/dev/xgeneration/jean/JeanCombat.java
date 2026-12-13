package dev.xgeneration.jean;

import dev.xgeneration.phoenix.PhoenixMobFx;
import java.util.EnumSet;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Only the entity's retaliation logic may nominate an opponent. Never query nearby victims. */
public final class JeanCombat extends Goal {
    private static final int SHOVE=1, STASIS=2, BOLT=3, SHIELD=4, CHANGE=5,
            WAVE=6, BEAM=7, PULL=8;
    private final JeanMob actor;
    private LivingEntity foe;
    private int windup, recovery, age, nextShield, nextControl, nextClose, nextPunch;
    private boolean strafeLeft;

    public JeanCombat(JeanMob actor) {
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

    @Override public void start() {
        foe = actor.getTarget();
        age = windup = nextClose = nextPunch = 0;
        nextControl = 38;
        nextShield = 60;
        recovery = 10;
        actor.setCastKind(0);
        strafeLeft = actor.getRandom().nextBoolean();
    }

    @Override public void stop() {
        actor.getNavigation().stop();
        actor.setCastKind(0);
        if (!valid(actor.getTarget())) actor.setPhoenix(false);
        foe = null;
    }

    @Override public void tick() {
        if (!canContinueToUse()) return;
        age++;
        actor.getLookControl().setLookAt(foe, 35, 30);
        double distance = actor.distanceTo(foe);
        boolean duel=dev.xgeneration.xavier.XavierAbility.inDuel(actor,foe);
        boolean visible = actor.hasLineOfSight(foe);
        float hp = actor.getHealth() / actor.getMaxHealth();
        if (actor.isPhoenix() && hp >= .75f) {
            actor.setPhoenix(false);
            actor.setCastKind(0);
            windup = 0;
        }
        if (!duel && !actor.isPhoenix() && hp <= .45f && actor.getCastKind() != CHANGE) {
            begin(CHANGE, 16);
            return;
        }
        if (windup > 0) {
            int kind = actor.getCastKind();
            boolean self = kind == CHANGE || kind == SHIELD;
            if(self && duel){windup=0;actor.setCastKind(0);return;}
            if (!self && !visible) {
                windup = 0;
                recovery = 8;
                actor.setCastKind(0);
            } else if (--windup == 0) {
                if (self || distance <= reach(kind)) resolve(kind);
                actor.setCastKind(0);
                recovery = self ? 8 : actor.isPhoenix() ? 21 : 28;
            }
            return;
        }

        if (recovery > 0) recovery--;
        if (!visible || distance > 13) {
            if (age % 10 == 1 || actor.getNavigation().isDone() && age % 5 == 0)
                actor.getNavigation().moveTo(foe, 1.12);
            if (!visible || distance > 18) return;
        } else {
            actor.getNavigation().stop();
            if (age % 40 == 0) strafeLeft = !strafeLeft;
            if (actor.onGround() && distance < 10)
                actor.getMoveControl().strafe(distance < 5 ? -.65f : 0, strafeLeft ? .32f : -.32f);
        }
        if (recovery > 0) {
            if (!duel && distance < 2 && age >= nextPunch) {
                nextPunch = age + 30;
                actor.doHurtTarget(foe);
            }
            return;
        }
        if (distance < 5 && age >= nextClose) {
            begin(actor.isPhoenix() ? WAVE : SHOVE, 10);
        } else if (!duel && !actor.isPhoenix() && age >= nextShield && (hp < .80f || actor.hurtTime > 0)) {
            begin(SHIELD, 8);
        } else if (age >= nextControl && distance <= 14 && (!actor.isPhoenix() || distance > 6)) {
            begin(actor.isPhoenix() ? PULL : STASIS, 14);
        } else {
            begin(actor.isPhoenix() ? BEAM : BOLT, actor.isPhoenix() ? 18 : 14);
        }
    }

    private double reach(int kind) {
        return switch (kind) {
            case SHOVE, WAVE -> 6;
            case STASIS, PULL -> 15;
            default -> 19;
        };
    }

    private void begin(int kind, int ticks) {
        actor.getNavigation().stop();
        actor.setCastKind(kind);
        windup = ticks;
        actor.playSound(SoundEvents.EVOKER_PREPARE_ATTACK, .55f, kind >= CHANGE ? .95f : 1.5f);
    }

    private void resolve(int kind) {
        if (kind == CHANGE || kind == SHIELD) {
            if (kind == CHANGE) actor.setPhoenix(true);
            else nextShield = age + 180;
            actor.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE,
                    kind == CHANGE ? 30 : 60, 1, false, false));
            PhoenixMobFx.cast(actor, kind, null);
            return;
        }

        PhoenixMobFx.cast(actor, kind, foe);
        Vec3 away = foe.position().subtract(actor.position()).multiply(1, 0, 1).normalize();
        switch (kind) {
            case SHOVE, WAVE -> {
                nextClose = age + 56;
                if (hit(kind == WAVE ? 5 : 3)) {
                    if (kind == WAVE) foe.setSecondsOnFire(2);
                    push(away.scale(.88), .32);
                }
            }
            case STASIS -> {
                nextControl = age + 135;
                if (hit(2)) {
                    foe.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 36, 6, false, false));
                    foe.addEffect(new MobEffectInstance(MobEffects.LEVITATION, 20, 0, false, false));
                }
            }
            case PULL -> {
                nextControl = age + 110;
                if (hit(2)) push(away.scale(-1.12), .19);
            }
            case BEAM -> { if (hit(5)) foe.setSecondsOnFire(2); }
            case BOLT -> hit(3);
        }
    }

    private boolean hit(float damage) {
        if(dev.xgeneration.xavier.XavierAbility.inDuel(actor,foe)){
            dev.xgeneration.xavier.XavierAbility.opponentSpell(actor,foe,damage);return false;
        }
        return foe.hurt(actor.damageSources().mobAttack(actor), damage);
    }

    private void push(Vec3 horizontal, double lift) {
        foe.push(horizontal.x, lift, horizontal.z);
        foe.hurtMarked = true;
    }
}
