package dev.xgeneration.deadpool.engine;

import dev.xgengine.action.EngineActionSession;
import dev.xgengine.core.EngineId;
import dev.xgeneration.combat.SkeletalContact;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.r6.R6BoneCollider;
import dev.xgeneration.r6.R6FoldRig;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import dev.xgeneration.weapon.DeadpoolKatana;
import dev.xgeneration.weapon.DeadpoolKatanaFeel;
import dev.xgeneration.weapon.DeadpoolKatanaNet;
import dev.xgeneration.weapon.KatanaForge;
import dev.xgeneration.weapon.KatanaVibration;
import java.util.List;
import java.util.Set;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Authoritative server skeletal OBB contact resolution for Deadpool 0.26.0.
 * Evaluates real bone-anchored HIT and GUARD OBBs from EngineActionSession WorldFrames
 * using SAT OBB-vs-AABB intersection (SkeletalContact + R6BoneCollider.intersects).
 */
public final class DeadpoolCombat {
    public static final double UNITS_PER_PIXEL = 1.0 / 16.0;
    public static final float ROLL_ENERGY_COST = 18.0F;
    private static final DustParticleOptions BLOOD_SLASH =
        new DustParticleOptions(new Vector3f(0.68F, 0.04F, 0.04F), 1.05F);

    private DeadpoolCombat() {}

    /** Builds authoritative server ActorState (model-root aligned to body yaw, +Y down in model space). */
    public static EngineActionSession.ActorState actorState(ServerPlayer player) {
        return actorState(player.getX(), player.getY(), player.getZ(), player.yBodyRot, R6FoldRig.Profile.STEVE);
    }

    /** Pure geometry constructor used by both live server and headless offline regression checks. */
    public static EngineActionSession.ActorState actorState(
        double x, double y, double z, float bodyYawDeg, R6FoldRig.Profile profile
    ) {
        return DeadpoolEnginePure.actorState(x, y, z, bodyYawDeg, profile);
    }

    /** Phase damage multiplier keyed strictly by authoritative server action ID. */
    public static float phaseDamageMultiplier(EngineId actionId) {
        if (DeadpoolKit.ACT_KATANA_SLASH_2.equals(actionId)) return 1.05F;
        if (DeadpoolKit.ACT_KATANA_SLASH_3.equals(actionId)) return 1.25F;
        if (DeadpoolKit.ACT_KATANA_FINISHER.equals(actionId)) return 1.55F;
        if (DeadpoolKit.ACT_KATANA_RIPOSTE.equals(actionId)) return 1.45F;
        return 1.00F;
    }

    public static int comboIndexForAction(EngineId actionId) {
        if (DeadpoolKit.ACT_KATANA_SLASH_1.equals(actionId)) return 0;
        if (DeadpoolKit.ACT_KATANA_SLASH_2.equals(actionId)) return 1;
        if (DeadpoolKit.ACT_KATANA_SLASH_3.equals(actionId)) return 2;
        if (DeadpoolKit.ACT_KATANA_FINISHER.equals(actionId)) return 3;
        if (DeadpoolKit.ACT_KATANA_RIPOSTE.equals(actionId)) return 2;
        return 0;
    }

    /**
     * Resolves server bone-anchored HIT OBBs from the current authoritative WorldFrame against real entities.
     * Each target is hit at most once per phase (tracked in {@code hitIds}).
     */
    public static void resolveHitFrame(
        ServerPlayer player,
        EngineActionSession.WorldFrame frame,
        boolean leftHanded,
        Set<Integer> hitIds
    ) {
        List<R6BoneCollider.Obb> hitBoxes = SkeletalContact.boxes(frame, R6BoneCollider.Role.HIT, leftHanded);
        if (hitBoxes.isEmpty()) return;

        R6BoneCollider.Aabb union = null;
        for (R6BoneCollider.Obb obb : hitBoxes) {
            R6BoneCollider.Aabb b = R6BoneCollider.bounds(obb);
            union = union == null ? b : new R6BoneCollider.Aabb(
                Math.min(union.minX(), b.minX()), Math.min(union.minY(), b.minY()), Math.min(union.minZ(), b.minZ()),
                Math.max(union.maxX(), b.maxX()), Math.max(union.maxY(), b.maxY()), Math.max(union.maxZ(), b.maxZ())
            );
        }
        if (union == null) return;

        ServerLevel level = player.serverLevel();
        AABB broad = new AABB(union.minX(), union.minY(), union.minZ(), union.maxX(), union.maxY(), union.maxZ()).inflate(0.25);
        EngineId actionId = frame.action();
        boolean physicalRight = !DeadpoolKit.ACT_KATANA_SLASH_2.equals(actionId);
        if (leftHanded) physicalRight = !physicalRight;

        InteractionHand hand = DeadpoolKatana.handForPhysicalSide(player, physicalRight);
        ItemStack weapon = player.getItemInHand(hand);
        if (!DeadpoolKatana.isKatana(weapon)) {
            hand = InteractionHand.MAIN_HAND;
            weapon = player.getMainHandItem();
        }
        int alloyBonus = DeadpoolKatana.isKatana(weapon) ? KatanaForge.bonus(weapon) : 0;
        float vibrationCharge = DeadpoolKatana.isKatana(weapon) ? KatanaVibration.charge(weapon, level.getGameTime()) : 0.0F;
        int combo = comboIndexForAction(actionId);
        boolean critical = player.fallDistance > 0.0F && !player.onGround() && !player.onClimbable() && !player.isInWater();
        float baseDamage = DeadpoolKatanaFeel.damage(Math.min(2, combo), critical, alloyBonus) * phaseDamageMultiplier(actionId);

        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F);
        Vec3 knockDir = new Vec3(look.x, 0.0, look.z);
        if (knockDir.lengthSqr() > 1.0E-6) knockDir = knockDir.normalize();

        boolean hitAny = false;
        boolean killedAny = false;
        LivingEntity firstHit = null;

        boolean heavyAction = DeadpoolKit.ACT_KATANA_FINISHER.equals(actionId) || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(actionId);
        double maxReach = heavyAction ? 3.35 : 3.0;
        double maxReachSqr = maxReach * maxReach;

        for (Entity e : level.getEntities(player, broad,
            ent -> ent instanceof LivingEntity && ent != player && ent.isAlive() && ent.isPickable() && !ent.isSpectator())) {
            if (hitIds.contains(e.getId()) || hitIds.size() >= DeadpoolKatanaFeel.MAX_TARGETS) continue;
            LivingEntity target = (LivingEntity) e;
            AABB mcBox = target.getBoundingBox().inflate(0.05);
            R6BoneCollider.Aabb targetAabb = new R6BoneCollider.Aabb(
                mcBox.minX, mcBox.minY, mcBox.minZ, mcBox.maxX, mcBox.maxY, mcBox.maxZ
            );
            if (!intersectsAny(hitBoxes, targetAabb)) continue;
            Vec3 hitPos = mcBox.getCenter();
            if (eye.distanceToSqr(hitPos) > maxReachSqr) continue;
            if (!hasLineOfSight(level, player, eye, hitPos)) continue;

            hitIds.add(target.getId());
            // Clear i-frames between distinct combo stages so rapid alternating blades land cleanly.
            if (target.invulnerableTime > 2) target.invulnerableTime = 0;
            float strike = !hitAny ? Math.min(18.0F, baseDamage + vibrationCharge) : baseDamage;
            if (!target.hurt(player.damageSources().playerAttack(player), strike)) continue;

            if (!hitAny) firstHit = target;
            hitAny = true;
            player.setLastHurtMob(target);
            if (knockDir.lengthSqr() > 1.0E-6) {
                boolean heavy = DeadpoolKit.ACT_KATANA_FINISHER.equals(actionId) || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(actionId);
                double kb = heavy ? 0.58 : (combo >= 2 ? 0.44 : 0.28);
                target.push(knockDir.x * kb, heavy ? 0.22 : 0.10, knockDir.z * kb);
            }
            if (target.isDeadOrDying() || !target.isAlive()) killedAny = true;
        }

        if (hitAny) {
            if (DeadpoolKatana.isKatana(weapon) && firstHit != null) {
                KatanaVibration.hit(player, hand, weapon, firstHit);
            }
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.72F, 1.18F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.22F, 1.88F);
            for (ServerPlayer viewer : level.players()) {
                if (viewer.distanceToSqr(player) <= 48.0 * 48.0) {
                    DeadpoolKatanaNet.sendBroadcast(viewer, player.getId(), physicalRight, Math.min(2, combo), true, killedAny);
                }
            }
        }
    }

    /** Pure SAT narrowphase test: does any active OBB intersect the target AABB? */
    public static boolean intersectsAny(List<R6BoneCollider.Obb> boxes, R6BoneCollider.Aabb target) {
        for (R6BoneCollider.Obb box : boxes) {
            if (R6BoneCollider.intersects(box, target)) return true;
        }
        return false;
    }

    /** Tests whether an incoming bullet/point intersects any active sword-guard OBB. */
    public static boolean guardBlocksPoint(List<R6BoneCollider.Obb> guardBoxes, double x, double y, double z, double pad) {
        if (guardBoxes == null || guardBoxes.isEmpty()) return false;
        R6BoneCollider.Aabb probe = new R6BoneCollider.Aabb(x - pad, y - pad, z - pad, x + pad, y + pad, z + pad);
        return intersectsAny(guardBoxes, probe);
    }

    /** Applies acrobatic 8-directional combat-roll horizontal burst on server when roll enters tick 0. */
    public static void applyRollImpulse(ServerPlayer player, int dir8) {
        double[] xz = DeadpoolEnginePure.rollDirectionXZ(player.getYRot(), dir8 & 7);
        double speed = player.onGround() ? 0.96 : 0.68;
        player.setDeltaMovement(xz[0] * speed, Math.max(player.getDeltaMovement().y, 0.14), xz[1] * speed);
        player.hurtMarked = true;
    }

    public static boolean isLeftHanded(ServerPlayer player) {
        return player != null && player.getMainArm() == HumanoidArm.LEFT;
    }

    private static boolean hasLineOfSight(ServerLevel level, ServerPlayer player, Vec3 start, Vec3 end) {
        BlockHitResult clip = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return clip.getType() == HitResult.Type.MISS || clip.getLocation().distanceToSqr(start) >= start.distanceToSqr(end) - 0.16;
    }
}
