package dev.xgeneration.deadpool.client;

import dev.xgengine.action.EngineActionTimeline;
import dev.xgengine.action.EnginePoseLayerMixer;
import dev.xgengine.core.EngineId;
import dev.xgengine.motion.EngineMotionMatchingController;
import dev.xgengine.motion.EnginePoseSearchDatabase;
import dev.xgeneration.combat.SkeletalContact;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.deadpool.engine.DeadpoolSpring;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import java.util.List;
import java.util.Set;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Per-player Motion Matching + Hybrid Pose Layering + Continuous C2 {@code so(3)} Spring Solver for Deadpool 0.26.0.
 * Preserves upright, symmetric Vanilla Minecraft idle/walk/run/strafe while giving every motion,
 * jump/landing, 8-way combat roll, and UE4 dual-katana combo silky curved spline momentum and Q-elastic bounce.
 */
public final class DeadpoolMotion {
    private static final int[] HORIZONS = {3, 6, 10};
    private static final EngineId TAG_GROUND = EngineId.parse("xgeneration:ground");
    private static final EngineId TAG_CROUCH = EngineId.parse("xgeneration:crouch");
    private static final double NANOS_PER_TICK = 50_000_000.0;
    private static final double TAIL_SOFT_BLEND_TICKS = 3.0;

    private static final Set<R6Bone> UPPER_MASK = Set.of(
        R6Bone.TORSO, R6Bone.HEAD,
        R6Bone.RIGHT_UPPER_ARM, R6Bone.RIGHT_LOWER_ARM, R6Bone.RIGHT_HAND,
        R6Bone.LEFT_UPPER_ARM, R6Bone.LEFT_LOWER_ARM, R6Bone.LEFT_HAND
    );

    private static final EngineMotionMatchingController.Settings SETTINGS =
        new EngineMotionMatchingController.Settings(2, 6, 4, 3, 24, 0.08, 0.05, 1000.0);

    private final boolean slim;
    private final EngineMotionMatchingController locomotion;
    private final DeadpoolSpring spring = new DeadpoolSpring();
    private long tickClock;
    private EngineId activeAction;
    private int actionDuration;
    private int rollDir;
    private boolean leftHanded;

    // Monotonic client-side playback clock (eliminates 20 Hz server packet sawtooth jitter!)
    private long actionStartNanos;
    private double actionStartTick;
    private double lastRenderedTick;
    private long lastRenderNanos;

    // Jump / landing bounce detection for Q-elastic squash & rebound
    private boolean wasOnGround = true;
    private double peakFallSpeed;

    public DeadpoolMotion(boolean slim) {
        this.slim = slim;
        DeadpoolKit kit = DeadpoolKit.get();
        this.locomotion = new EngineMotionMatchingController(slim ? kit.alexDb : kit.steveDb, SETTINGS);
    }

    public boolean isSlim() {
        return slim;
    }

    public EngineMotionMatchingController controller() {
        return locomotion;
    }

    /** Updates the authoritative server action state for this actor without introducing 20 Hz sawtooth jitter. */
    public void syncAction(EngineId actionId, int tick, int duration, int rollDir, boolean leftHanded) {
        long now = System.nanoTime();
        boolean changed = (this.activeAction == null ? actionId != null : !this.activeAction.equals(actionId));
        if (changed) {
            EngineId prev = this.activeAction;
            this.activeAction = actionId;
            this.actionDuration = Math.max(0, duration);
            this.rollDir = rollDir & 7;
            this.leftHanded = leftHanded;
            this.actionStartNanos = now;
            this.actionStartTick = Math.max(0, tick);
            this.lastRenderedTick = this.actionStartTick;

            // Inject juicy Q-elastic athletic rebound impulse when popping back up from a roll or finisher!
            if (actionId == null && (DeadpoolKit.ACT_COMBAT_ROLL.equals(prev) || DeadpoolKit.ACT_KATANA_FINISHER.equals(prev))) {
                spring.addImpulse(R6Bone.PELVIS, 0.0, -24.0, 0.0, -1.6, 0.0, 0.0);
                spring.addImpulse(R6Bone.TORSO, 0.0, 0.0, 0.0, 1.4, 0.0, 0.0);
                spring.addImpulse(R6Bone.RIGHT_UPPER_ARM, 0.0, 0.0, 0.0, 0.0, 0.0, 2.4);
                spring.addImpulse(R6Bone.LEFT_UPPER_ARM, 0.0, 0.0, 0.0, 0.0, 0.0, -2.4);
            }
            return;
        }

        // Same active action: keep monotonic clock silky smooth; only softly absorb large lag spikes (>1.75t).
        this.actionDuration = Math.max(0, duration);
        this.rollDir = rollDir & 7;
        this.leftHanded = leftHanded;
        if (actionId != null) {
            double curT = actionStartTick + Math.max(0L, now - actionStartNanos) / NANOS_PER_TICK;
            double drift = tick - curT;
            if (drift > 1.75) {
                this.actionStartTick += drift * 0.45;
            } else if (drift < -2.5) {
                this.actionStartTick = Math.max(lastRenderedTick, tick);
                this.actionStartNanos = now;
            }
        }
    }

    /** Advances Motion Matching and detects jump/landing impact for Q-elastic spring impulses. */
    public void tick(AbstractClientPlayer player) {
        tickClock++;
        if (player == null || !player.isAlive() || player.isPassenger() || player.isSleeping()
            || player.isFallFlying() || player.isSwimming()) {
            locomotion.update(tickClock, R6Pose.IDENTITY, predictTrajectory(0, 0, 0), Set.of(), Set.of(), false);
            wasOnGround = true;
            peakFallSpeed = 0.0;
            return;
        }

        Vec3 delta = player.getDeltaMovement();
        boolean onGround = player.onGround();
        if (!onGround) {
            if (delta.y < -0.05) {
                peakFallSpeed = Math.max(peakFallSpeed, -delta.y);
            }
            if (wasOnGround && delta.y > 0.16 && activeAction == null) {
                // Jump launch: juicy Q-elastic upward stretch + light arm lift!
                spring.addImpulse(R6Bone.PELVIS, 0.0, -28.0, 0.0, -1.8, 0.0, 0.0);
                spring.addImpulse(R6Bone.RIGHT_UPPER_ARM, 0.0, 0.0, 0.0, -2.0, 0.0, 3.0);
                spring.addImpulse(R6Bone.LEFT_UPPER_ARM, 0.0, 0.0, 0.0, -2.0, 0.0, -3.0);
            }
        } else if (!wasOnGround && activeAction == null) {
            // Ground landing: juicy Q-elastic squash-dip & spring rebound!
            double impact = Math.max(0.65, Math.min(1.65, peakFallSpeed * 2.2));
            spring.addImpulse(R6Bone.PELVIS, 0.0, 48.0 * impact, 0.0, 2.2 * impact, 0.0, 0.0);
            spring.addImpulse(R6Bone.TORSO, 0.0, 0.0, 0.0, 2.0 * impact, 0.0, 0.0);
            spring.addImpulse(R6Bone.HEAD, 0.0, 0.0, 0.0, -1.6 * impact, 0.0, 0.0);
            spring.addImpulse(R6Bone.RIGHT_UPPER_ARM, 0.0, 0.0, 0.0, 1.0 * impact, 0.0, 3.4 * impact);
            spring.addImpulse(R6Bone.LEFT_UPPER_ARM, 0.0, 0.0, 0.0, 1.0 * impact, 0.0, -3.4 * impact);
            peakFallSpeed = 0.0;
        }
        wasOnGround = onGround;

        double vx = delta.x * 20.0;
        double vz = delta.z * 20.0;
        List<EnginePoseSearchDatabase.FuturePoint> traj = predictTrajectory(vx, vz, player.yBodyRot);
        Set<EngineId> required = player.isCrouching() ? Set.of(TAG_GROUND, TAG_CROUCH) : Set.of(TAG_GROUND);
        Set<EngineId> forbidden = player.isCrouching() ? Set.of() : Set.of(TAG_CROUCH);
        locomotion.update(tickClock, R6Pose.IDENTITY, traj, required, forbidden, true);
    }

    /** Pure trajectory predictor in R6 actor-local space (-Z forward, +X left). Reusable in offline tests. */
    public static List<EnginePoseSearchDatabase.FuturePoint> predictTrajectory(double vxBlocksPerSec, double vzBlocksPerSec, float bodyYawDeg) {
        double yaw = Math.toRadians(bodyYawDeg);
        double forward = -vxBlocksPerSec * Math.sin(yaw) + vzBlocksPerSec * Math.cos(yaw);
        double left = vxBlocksPerSec * Math.cos(yaw) + vzBlocksPerSec * Math.sin(yaw);
        double localVx = Math.max(-12.0, Math.min(12.0, left));
        double localVz = Math.max(-12.0, Math.min(12.0, -forward));
        return List.of(
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[0], localVx * (HORIZONS[0] / 20.0), localVz * (HORIZONS[0] / 20.0), 0.0),
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[1], localVx * (HORIZONS[1] / 20.0), localVz * (HORIZONS[1] / 20.0), 0.0),
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[2], localVx * (HORIZONS[2] / 20.0), localVz * (HORIZONS[2] / 20.0), 0.0)
        );
    }

    /**
     * Locomotion pose source for {@code R6RenderBridge.bindLocomotion}.
     * Drives R6 {@code downed_prone} when downed; otherwise returns {@code null} so {@code R6RenderBridge.bindLayeredAction}
     * feeds upright, symmetric {@code vanillaBase(model)} directly into our continuous C2 spring solver!
     */
    public R6Pose sampleLocomotion(AbstractClientPlayer player, float partialTick) {
        if (player == null) return null;
        if (DeadpoolDamageRenderer.isDowned(player)) {
            // Pose.SWIMMING 已将玩家整体水平放倒 90°；若再叠加 downed_prone 的 86° 骨盆前倾与下沉，
            // 会导致叠加旋转近 180°（头朝下插进土里、双脚朝天）。
            if (player.getPose() == net.minecraft.world.entity.Pose.SWIMMING
                    || player.getSwimAmount(partialTick) > 0.05F) {
                return null;
            }
            double t = ((player.tickCount + partialTick) / 20.0) % DeadpoolKit.get().downedProneClip.length();
            return DeadpoolKit.get().downedProneClip.sample(t);
        }
        return null;
    }

    /**
     * Continuous C2 curved spring layered pose source registered via {@code R6RenderBridge.bindLayeredAction}.
     * Runs ONE uninterrupted Lie-algebra {@code so(3)} second-order spring across idle, walk/run,
     * jump/landing, 8-way combat roll, and UE4 dual-katana combos -> silky curved motion + Q-elastic bounce
     * with ZERO 1-frame snap and 100% upright symmetric vanilla movement!
     */
    public R6Pose sampleAction(AbstractClientPlayer player, float partialTick, R6Pose basePose) {
        if (player == null || DeadpoolDamageRenderer.isDowned(player)) return null;
        if (player.isPassenger() || player.isSleeping() || player.isFallFlying() || player.isSwimming()) {
            spring.reset();
            lastRenderNanos = 0L;
            return null;
        }

        R6Pose base = (basePose != null) ? basePose : R6Pose.IDENTITY;
        long now = System.nanoTime();
        double dt = (lastRenderNanos == 0L) ? (1.0 / 60.0) : Math.max(0.0, (now - lastRenderNanos) / 1_000_000_000.0);
        lastRenderNanos = now;

        if (activeAction == null) {
            // Upright, symmetric vanilla target + subtle silky breathing float when standing still
            R6Pose target = applyGentleIdleBreath(player, base, now);
            return spring.step(target, dt, false);
        }

        EngineActionTimeline timeline = DeadpoolKit.get().action(activeAction);
        double maxTicks = Math.max(0.0, timeline.asset().durationTicks());
        double rawT = actionStartTick + Math.max(0L, now - actionStartNanos) / NANOS_PER_TICK;
        double t = Math.max(lastRenderedTick, Math.min(maxTicks, rawT));
        lastRenderedTick = t;

        // Organic curved spline time-warp for snappy anticipation -> whip -> smooth ease-out!
        double sampleTick = t;
        if (maxTicks > 1.0 && usesCurvedTiming(activeAction)) {
            double u = t / maxTicks;
            sampleTick = DeadpoolSpring.curvedActionPhase(u) * maxTicks;
        }

        R6Pose actionPose;
        if (DeadpoolKit.ACT_COMBAT_ROLL.equals(activeAction)) {
            var clip = DeadpoolKit.get().rollClip(rollDir);
            double sec = Math.max(0.0, Math.min(clip.length(), sampleTick / 20.0));
            actionPose = clip.sample(sec);
        } else {
            actionPose = timeline.sample(sampleTick, base);
        }
        if (leftHanded && !DeadpoolKit.ACT_COMBAT_ROLL.equals(activeAction)) {
            actionPose = SkeletalContact.mirror(actionPose);
        }

        boolean fullBody = isFullBodyAction(activeAction);
        Set<R6Bone> mask = fullBody ? EnginePoseLayerMixer.allBones() : UPPER_MASK;
        R6Pose target = EnginePoseLayerMixer.compose(base, List.of(
            new EnginePoseLayerMixer.PoseLayer(activeAction, 100, EnginePoseLayerMixer.Mode.OVERRIDE, 1.0, mask, actionPose)
        ));

        // Soft pre-blend in the final ~3 ticks of terminal actions directly into live upright base
        // so the spring carries smoothly right back into standing/walking with elastic momentum!
        if (isTerminalStandupAction(activeAction) && maxTicks > TAIL_SOFT_BLEND_TICKS) {
            double remaining = maxTicks - t;
            if (remaining < TAIL_SOFT_BLEND_TICKS) {
                double u = Math.max(0.0, Math.min(1.0, (TAIL_SOFT_BLEND_TICKS - remaining) / TAIL_SOFT_BLEND_TICKS));
                double ease = u * u * (3.0 - 2.0 * u) * 0.65;
                target = target.blend(base, ease);
            }
        }

        return spring.step(target, dt, true);
    }

    /** Adds an ultra-clean, upright, symmetric curved breathing float when standing still (zero hunch!). */
    private static R6Pose applyGentleIdleBreath(AbstractClientPlayer player, R6Pose base, long nowNanos) {
        Vec3 d = player.getDeltaMovement();
        double speed = Math.hypot(d.x, d.z);
        if (speed > 0.04 || !player.onGround()) {
            return base;
        }
        double sec = nowNanos / 1_000_000_000.0;
        double wave = Math.sin(sec * 2.4);
        double calm = Math.max(0.0, 1.0 - speed / 0.04);
        double bobPx = 0.22 * wave * calm;
        double armSwayRad = Math.toRadians(1.6 * wave * calm);
        double chestRad = Math.toRadians(0.9 * wave * calm);

        R6Transform pel = base.get(R6Bone.PELVIS);
        R6Transform tor = base.get(R6Bone.TORSO);
        R6Transform rArm = base.get(R6Bone.RIGHT_UPPER_ARM);
        R6Transform lArm = base.get(R6Bone.LEFT_UPPER_ARM);
        return base
            .with(R6Bone.PELVIS, pel.withTranslation(pel.tx(), pel.ty() + bobPx, pel.tz()))
            .with(R6Bone.TORSO, tor.compose(R6Transform.axisAngle(1.0, 0.0, 0.0, chestRad)))
            .with(R6Bone.RIGHT_UPPER_ARM, rArm.compose(R6Transform.axisAngle(0.0, 0.0, 1.0, armSwayRad)))
            .with(R6Bone.LEFT_UPPER_ARM, lArm.compose(R6Transform.axisAngle(0.0, 0.0, 1.0, -armSwayRad)));
    }

    /** Returns true ONLY while a live authoritative action is actively executing. */
    public boolean hasActiveAction() {
        return activeAction != null;
    }

    public void clear() {
        locomotion.clear();
        spring.reset();
        activeAction = null;
        actionStartTick = 0.0;
        lastRenderedTick = 0.0;
        lastRenderNanos = 0L;
        wasOnGround = true;
        peakFallSpeed = 0.0;
    }

    private static boolean usesCurvedTiming(EngineId id) {
        return DeadpoolKit.ACT_COMBAT_ROLL.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_1.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_2.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_3.equals(id)
            || DeadpoolKit.ACT_KATANA_FINISHER.equals(id)
            || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(id);
    }

    private static boolean isTerminalStandupAction(EngineId id) {
        return DeadpoolKit.ACT_COMBAT_ROLL.equals(id)
            || DeadpoolKit.ACT_KATANA_RECOVER.equals(id)
            || DeadpoolKit.ACT_KATANA_FINISHER.equals(id)
            || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(id);
    }

    private static boolean isFullBodyAction(EngineId id) {
        return DeadpoolKit.ACT_COMBAT_ROLL.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_1.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_2.equals(id)
            || DeadpoolKit.ACT_KATANA_SLASH_3.equals(id)
            || DeadpoolKit.ACT_KATANA_FINISHER.equals(id)
            || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(id);
    }
}
