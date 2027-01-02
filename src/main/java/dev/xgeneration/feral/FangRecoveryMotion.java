package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Clip;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import dev.xgengine.core.EngineId;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;

/** Visual-only receiver. Collapse/stand-up follow the existing server downed bit, never an estimated recovery delay. */
final class FangRecoveryMotion {
    private enum Phase {
        COLLAPSE("collapse"), DOWNED("downed"), REVIVE("revive"), ROAR("roar"), FRENZY("frenzy");
        final R6Clip clip;
        Phase(String name) {
            var id = new EngineId("xgeneration", "fang/" + name);
            clip = R6Clip.load(ActionLibrary.data("engine_motion", id));
            if (!clip.id().equals(id.toString()) || R6ClipSanitizer.audit(clip).hasSevereDiscontinuity()) {
                throw new IllegalStateException("Invalid Fang recovery clip: " + id);
            }
        }
        int ticks() { return (int) Math.round(clip.length() * 20); }
    }

    private static final class State {
        Phase phase;
        int start;
        boolean mastered;
        // For example: an instant heal may reverse the fall before the claws touch the floor.
        R6Pose interrupted;
        State(Phase phase, int start) { this.phase = phase; this.start = start; }
        boolean down() { return phase == Phase.COLLAPSE || phase == Phase.DOWNED; }
        boolean recovery() { return down() || phase == Phase.REVIVE; }
        void start(Phase next, int now) { phase = next; start = now; interrupted = null; }
    }

    // Keys are actor instances, not network ids, so no pose can cross recreation, dimensions, or an ID reuse.
    private static final Map<AbstractClientPlayer,State> STATES = new WeakHashMap<>();

    private FangRecoveryMotion() {}

    static void clear() { STATES.clear(); }
    static void forget(AbstractClientPlayer actor) { STATES.remove(actor); }
    static boolean active(AbstractClientPlayer actor) { return STATES.containsKey(actor); }
    static boolean downOrRising(AbstractClientPlayer actor) {
        var s = STATES.get(actor);
        return s != null && s.recovery();
    }

    static void tick(AbstractClientPlayer actor) {
        if (!actor.isAlive() || actor.isRemoved() || actor.isSpectator() || actor.isSleeping()) {
            forget(actor);
            return;
        }
        int now = actor.tickCount;
        var s = STATES.get(actor);
        if (FeralDowned.isDown(actor)) {
            if (s == null || !s.down()) {
                STATES.put(actor, new State(Phase.COLLAPSE, now));
            } else if (s.phase == Phase.COLLAPSE && now - s.start >= Phase.COLLAPSE.ticks()) {
                s.start(Phase.DOWNED, s.start + Phase.COLLAPSE.ticks());
            }
        } else if (s != null) {
            if (s.down()) {
                var old = raw(s, now);
                s.start(Phase.REVIVE, now);
                s.interrupted = old;
            } else if (now - s.start >= s.phase.ticks()) {
                forget(actor);
            }
        }
    }

    /** Called on the same tracking/self packet as the sound/VFX; the screen shake remains local. */
    static void social(int actorId, boolean frenzy, boolean levelTwo) {
        var world = Minecraft.getInstance().level;
        if (world == null || !(world.getEntity(actorId) instanceof AbstractClientPlayer actor)
                || !actor.isAlive() || actor.isRemoved() || actor.isSpectator()
                || actor.isSleeping() || FeralDowned.isDown(actor) || downOrRising(actor)) return;
        var s = new State(frenzy ? Phase.FRENZY : Phase.ROAR, actor.tickCount);
        s.mastered = levelTwo;
        STATES.put(actor, s);
    }

    private static double ease(double x) {
        x = Math.min(1, Math.max(0, x));
        return x*x*(3-2*x);
    }

    /** Absolute visual tick. Both cameras and every equipment pass can sample it without advancing state. */
    private static R6Pose raw(State s, double now) {
        double age = Math.max(0, now - s.start);
        // END tick dispatch and a render-frame callback can share the last partial tick.
        var pose = s.phase.clip.sampleCurved(age / 20);
        if (s.interrupted != null && age < 3) pose = s.interrupted.blend(pose, ease(age / 3));
        return pose;
    }

    static R6Pose sample(AbstractClientPlayer actor, float partial, R6Pose base) {
        var s = STATES.get(actor);
        if (s == null) return null;
        double now = actor.tickCount + partial, age = Math.max(0, now - s.start);
        var clip = raw(s, now);
        if (s.recovery()) {
            // Entity yaw, forced-crawl pitch and collision stay entirely with the original world-space path.
            double weight = s.phase == Phase.COLLAPSE ? ease(age / 2) :
                    s.phase == Phase.REVIVE ? ease((s.phase.ticks()-age) / 4) : 1;
            return base.blend(clip, weight);
        }
        // Roar opens the shoulders; frenzy coils then recoils. Preserve gaze and moving leg phases.
        double gain = s.mastered ? 1 : .82;
        var pose = base;
        for (var bone : SOCIAL_BONES) {
            pose = pose.with(bone, base.get(bone).compose(R6Transform.IDENTITY.interpolate(clip.get(bone), gain)));
        }
        return pose;
    }

    private static final R6Bone[] SOCIAL_BONES = {
        R6Bone.TORSO, R6Bone.HEAD, R6Bone.RIGHT_UPPER_ARM, R6Bone.LEFT_UPPER_ARM
    };

    /** First-person wrists use the same authored shoulder rhythm at a smaller camera-safe amplitude. */
    static R6Pose handPose(AbstractClientPlayer actor, float partial, R6Pose rest) {
        var s = STATES.get(actor);
        if (s == null) return null;
        double now = actor.tickCount + partial;
        var body = raw(s, now);
        var pose = rest;
        for (int side = 1; side >= -1; side -= 2) {
            var arm = side == 1 ? R6Bone.RIGHT_UPPER_ARM : R6Bone.LEFT_UPPER_ARM;
            var hand = body.get(arm);
            var delta = R6Transform.IDENTITY.interpolate(hand, s.recovery() ? .25 : s.mastered ? .42 : .36);
            // Derive reach from the authored quaternion rather than replaying a second hand clock.
            // Keep a stowed off-hand below frame at rest; no abrupt spawn at the start of a pose.
            double reach = ease(Math.abs(hand.qx()) * 2);
            var home = rest.get(arm);
            pose = pose.with(arm, home.compose(delta).withTranslation(home.tx()-side*.8*reach,
                    home.ty() + (s.recovery() ? 1.1 : 2.0)*reach, home.tz()-1.5*reach));
        }
        return pose;
    }
}
