package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6AdaptiveRig;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6ClipSanitizer;
import dev.xgeneration.r6.R6Curve;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import dev.xgengine.core.EngineId;

import static dev.xgeneration.r6.R6Bone.*;

/** Visual-only, right-authored claw sweeps. The server's existing swing selects the hand
 * and latches the gait. Never start an attack, advance combo count, or move a player here. */
final class FangCombatMotion {
    private FangCombatMotion() {}

    enum Move {
        SLASH("slash"), RUSH("rush"), CROSS("cross"), QUAD_SLASH("quad_slash");
        final String path;
        Move(String path) { this.path = path; }
    }

    // Lazy holders: no resource reads at registration, on dedicated servers or when
    // playing another hero. Decode and validate each asset pair exactly once.
    private static class Ground { static final ActionLibrary.Take TAKE = load(Move.SLASH); }
    private static class Sprint { static final ActionLibrary.Take TAKE = load(Move.RUSH); }

    private static class Cross { static final ActionLibrary.Take TAKE = load(Move.CROSS); }
    private static class Quad { static final ActionLibrary.Take TAKE = load(Move.QUAD_SLASH); }

    private static ActionLibrary.Take load(Move move) {
        var take = ActionLibrary.take(new EngineId("xgeneration", "fang/" + move.path));
        take.verifyVisual();
        if (take.clip().loop() || R6ClipSanitizer.audit(take.clip()).hasSevereDiscontinuity()) {
            throw new IllegalStateException("Invalid Fang strike clip: " + move.path);
        }
        return take;
    }

    private static ActionLibrary.Take take(Move move) {
        return switch(move) { case SLASH -> Ground.TAKE; case RUSH -> Sprint.TAKE; case CROSS -> Cross.TAKE; case QUAD_SLASH -> Quad.TAKE; };
    }

    static void validate() { for (var move : Move.values()) take(move); }
    static int ticks(Move move) { return take(move).action().durationTicks(); }

    static R6Pose body(Move move, boolean right, double tick, R6Pose base) {
        return body(move, right, tick, base, false);
    }

    static R6Pose body(Move move, boolean right, double tick, R6Pose base, boolean crouching) {
        if(move==Move.QUAD_SLASH)return quadBody(move,right,tick,base,base,false);
        var action = take(move).action();
        if (!Double.isFinite(tick) || tick <= 0 || tick >= action.durationTicks()) return base;
        // Preserve native look rotation rather than copying an already torso-relative
        // head onto a new chest orientation. The crouched cut only tucks the chin
        // gently through the swing; there is no fixed head pose or camera change.
        var input = right ? base : mirror(base);
        var authored = action.sampleCurved(tick, input, R6Curve.LINEAR);
        var target = right ? authored : mirror(authored);
        // Strike takes animate rotations, not the vanilla crouch-height offset.
        var chest = base.get(TORSO);
        target = target.with(TORSO, target.get(TORSO).withTranslation(chest.tx(), chest.ty(), chest.tz()));
        double tuck = crouching ? Math.toRadians(3) * Math.sin(Math.PI * tick / action.durationTicks()) : 0;
        return FangHeadPose.track(base, target, tuck);
    }

    /** Quadruped swipe target lives in horizontal actor space, then counter-rotates
     * the chest. The already-authored gallop/bound supplies body, head and all feet;
     * we only retarget the selected claw and blend the other arm to a ground support.
     * Both endpoints return the moving background exactly, including fast reversal. */
    static R6Pose quadBody(Move move,boolean right,double tick,R6Pose nativeBase,R6Pose quadBackground,boolean grounded) {
        if(move!=Move.QUAD_SLASH)return body(move,right,tick,quadBackground);
        var action=take(move).action();
        if(!Double.isFinite(tick) || tick<=0 || tick>=action.durationTicks())return quadBackground;
        var sample=action.sampleCurved(tick,R6Pose.IDENTITY,R6Curve.LINEAR);
        double envelope=R6Curve.SMOOTHERSTEP.evalClamped(Math.min(tick/1.45,(action.durationTicks()-tick)/2.1));
        var active=right?RIGHT_UPPER_ARM:LEFT_UPPER_ARM;
        var fore=right?RIGHT_LOWER_ARM:LEFT_LOWER_ARM;
        var palm=right?RIGHT_HAND:LEFT_HAND;
        // During a ground strike settle briefly into a genuine stance phase of the
        // current gallop. Its body height, hips, rear legs and opposite shoulder were
        // authored together with a planted palm. Forcing only the other arm from a
        // suspended gait phase could leave it floating well above the floor.
        // A bound in the air keeps its original moving background instead.
        var stance=grounded?FangQuadrupedMotion.pose(nativeBase,quadBackground,right?.305:.20,1):quadBackground;
        var torsoInverse=rotation(R6AdaptiveRig.bodyFit(stance).sourceWorldRotation()).inverse();
        var swing=sample.get(RIGHT_UPPER_ARM);
        var bend=sample.get(RIGHT_LOWER_ARM);
        if(!right){swing=reflected(swing);bend=reflected(bend);}
        var target=stance.with(active,rotatedAt(stance.get(active),torsoInverse.compose(rotation(swing))))
            .with(fore,rotatedAt(stance.get(fore),bend))
            .with(palm,rotatedAt(stance.get(palm),R6Transform.IDENTITY));
        var mixed=quadBackground.blend(target,envelope);
        return FangHeadPose.track(nativeBase,mixed,Math.toRadians(2)*envelope);
    }

    private static R6Transform rotation(R6Transform t){return t.withTranslation(0,0,0);}
    private static R6Transform rotatedAt(R6Transform previous,R6Transform authored){
        return authored.withTranslation(previous.tx(),previous.ty(),previous.tz());
    }

    private static R6Pose mirror(R6Pose p) {
        return p.with(TORSO, reflected(p.get(TORSO)))
                .with(RIGHT_UPPER_ARM, reflected(p.get(LEFT_UPPER_ARM)))
                .with(LEFT_UPPER_ARM, reflected(p.get(RIGHT_UPPER_ARM)));
    }

    private static R6Transform reflected(R6Transform t) {
        return new R6Transform(-t.tx(), t.ty(), t.tz(), t.qx(), -t.qy(), -t.qz(), t.qw());
    }
}
