package dev.xgeneration.deadpool;

import dev.xgengine.ability.AbilityController;
import dev.xgengine.ability.AbilitySpec;
import dev.xgengine.action.EngineAbilityActionRunner;
import dev.xgengine.action.EngineActionAsset;
import dev.xgengine.action.EngineActionSession;
import dev.xgengine.action.EngineFxGraph;
import dev.xgengine.core.EngineId;
import dev.xgengine.motion.EngineMotionMatchingController;
import dev.xgengine.sound.EngineSoundRuntime;
import dev.xgengine.ui.morphe.MorpheHudDrawPlan;
import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.combat.SkeletalContact;
import dev.xgeneration.deadpool.engine.DeadpoolEnginePure;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.deadpool.engine.DeadpoolSpring;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6BoneCollider;
import dev.xgeneration.r6.R6FoldRig;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Offline JDK 17 verification suite for Deadpool's full XG ModEngine 0.26.0 integration.
 * Exercises real bundled assets, Flow v2 cutAt checkpoints, priority preemption,
 * skeletal SAT OBB contact, Steve & Alex Motion Matching, EngineFxGraph,
 * EngineSoundRuntime, and Morphe vanilla HUD draw planning.
 */
public final class DeadpoolEngineChecks {
    private static int assertions;

    private DeadpoolEngineChecks() {}

    public static void main(String[] args) {
        DeadpoolKit kit = DeadpoolKit.get();
        checkBundledKitAndMirrors(kit);
        checkKatanaFlowV2Checkpoints(kit);
        checkDeflectPreemptAndRiposte(kit);
        checkRollPriorityAndUncancelable(kit);
        checkRackHolsterFlow(kit);
        checkSkeletalObbContactAndMirror(kit);
        checkMotionMatchingSteveAndAlex();
        checkEightWayRollAndTwinSwordQuality(kit);
        checkSpringCurvedDynamics();
        checkFxGraphsAndSpatialSound(kit);
        checkMorpheVanillaHud();
        System.out.println("DeadpoolEngineChecks PASS (" + assertions + " assertions).");
    }

    private static void checkBundledKitAndMirrors(DeadpoolKit kit) {
        assertEq(6, kit.kit.specs().size(), "ability count");
        assertEq(6, kit.kit.schedules().size(), "schedule count");
        assertEq(6, kit.kit.bindings().size(), "binding count");
        assertEq(4, kit.kit.flows().size(), "flow v2 count");
        assertEq(13, kit.takes.size(), "timeline take count");
        assertEq(5, kit.fxGraphs.size(), "fx graph count");
        assertEq(7, kit.sounds.size(), "sound spec count");
        assertTrue(kit.steveDb.frameCount() > 60, "steve pose search db populated");
        assertTrue(kit.alexDb.frameCount() > 60, "alex pose search db populated");
        kit.verifyAllVisualMirrors();
        assertions++;
    }

    private static void checkKatanaFlowV2Checkpoints(DeadpoolKit kit) {
        // 1. Single press -> slash_1 (10t) -> recover (7t) -> IDLE
        Harness h1 = new Harness(kit);
        assertTrue(h1.press(DeadpoolKit.ABILITY_KATANA_COMBO), "slash_1 accepted");
        h1.runTicks(20);
        assertEq(List.of("slash_1", "recover"), h1.visitedPhases, "single press routes slash_1 -> recover");
        assertEq(AbilityController.State.IDLE, h1.session.snapshot().state(), "returns to idle after recover");
        h1.close();

        // 2. Full 4-hit dual katana combo via Flow v2 cutAt checkpoints (slash_1@6 -> slash_2@6 -> slash_3@8 -> finisher)
        Harness h2 = new Harness(kit);
        h2.tags.add(DeadpoolKit.TAG_DUAL_KATANA);
        assertTrue(h2.press(DeadpoolKit.ABILITY_KATANA_COMBO), "combo start");
        h2.runTicks(2); // inside slash_1 pressWindow [1,5]
        assertTrue(h2.press(DeadpoolKit.ABILITY_KATANA_COMBO), "buffer slash_2");
        h2.runTicks(6); // cutAt=6 enters slash_2, now at slash_2 tick ~2
        assertTrue(h2.press(DeadpoolKit.ABILITY_KATANA_COMBO), "buffer slash_3");
        h2.runTicks(7); // cutAt=6 enters slash_3, now at slash_3 tick ~3
        assertTrue(h2.press(DeadpoolKit.ABILITY_KATANA_COMBO), "buffer finisher");
        h2.runTicks(26);
        assertEq(List.of("slash_1", "slash_2", "slash_3", "finisher"), h2.visitedPhases, "4-stage dual combo via cutAt");
        assertTrue(h2.phaseTicks.get("slash_1") == 6, "slash_1 cut early at tick 6 (not 10)");
        assertTrue(h2.phaseTicks.get("slash_2") == 6, "slash_2 cut early at tick 6 (not 10)");
        assertTrue(h2.phaseTicks.get("slash_3") == 8, "slash_3 cut early at tick 8 (not 12)");
        h2.close();

        // 3. Continuous infinite combo loop: zero-cooldown CANCEL+PRESS at finisher tick 11 chains straight back into slash_1 -> slash_2!
        Harness hLoop = new Harness(kit);
        hLoop.tags.add(DeadpoolKit.TAG_DUAL_KATANA);
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "loop start");
        hLoop.runTicks(2);
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "loop -> slash_2");
        hLoop.runTicks(6);
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "loop -> slash_3");
        hLoop.runTicks(7);
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "loop -> finisher");
        hLoop.runTicks(17); // now past finisher tick 11 (all hit frames finished)
        assertTrue(hLoop.session.input(DeadpoolKit.ABILITY_KATANA_COMBO, AbilityController.Input.CANCEL), "finisher cancelable for rechain");
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "zero-cooldown rechain into slash_1");
        hLoop.runTicks(2);
        assertTrue(hLoop.press(DeadpoolKit.ABILITY_KATANA_COMBO), "loop -> continuous slash_2");
        hLoop.runTicks(24);
        assertEq(List.of("slash_1", "slash_2", "slash_3", "finisher", "slash_1", "slash_2", "recover"),
            hLoop.visitedPhases, "continuous combo loops seamlessly without pause");
        hLoop.close();

        // 4. Single katana (no dual tag): slash_3 must route to recover, never finisher
        Harness h3 = new Harness(kit);
        assertTrue(h3.press(DeadpoolKit.ABILITY_KATANA_COMBO), "single katana start");
        h3.runTicks(2);
        h3.press(DeadpoolKit.ABILITY_KATANA_COMBO);
        h3.runTicks(6);
        h3.press(DeadpoolKit.ABILITY_KATANA_COMBO);
        h3.runTicks(7);
        h3.press(DeadpoolKit.ABILITY_KATANA_COMBO);
        h3.runTicks(22);
        assertEq(List.of("slash_1", "slash_2", "slash_3", "recover"), h3.visitedPhases, "single katana routes to recover");
        h3.close();
    }

    private static void checkDeflectPreemptAndRiposte(DeadpoolKit kit) {
        Harness h = new Harness(kit);
        assertTrue(h.press(DeadpoolKit.ABILITY_KATANA_COMBO), "start combo");
        h.runTicks(2);
        // Priority 35 katana_deflect (canPreempt=true) preempts priority 20 katana_combo
        assertTrue(h.press(DeadpoolKit.ABILITY_KATANA_DEFLECT), "deflect preempts combo");
        h.runTicks(3);
        assertTrue(!h.lastGuardBoxes.isEmpty(), "guard OBB active during deflect");
        // Simulate server bullet deflection setting trusted tag -> Flow v2 cutAt=5 jumps to riposte!
        h.tags.add(DeadpoolKit.TAG_DEFLECT_PARRIED);
        h.runTicks(15);
        assertTrue(h.visitedPhases.contains("guard") && h.visitedPhases.contains("riposte"),
            "deflect parried tag triggers cutAt riposte branch");
        assertTrue(h.phaseTicks.get("guard") == 5, "guard cut early at tick 5 into riposte");
        h.close();
    }

    private static void checkRollPriorityAndUncancelable(DeadpoolKit kit) {
        Harness h = new Harness(kit);
        assertTrue(h.press(DeadpoolKit.ABILITY_KATANA_COMBO), "start combo");
        h.runTicks(2);
        // Priority 45 combat_roll preempts combo and cannot be interrupted by combo
        assertTrue(h.press(DeadpoolKit.ABILITY_COMBAT_ROLL), "roll preempts combo");
        h.runTicks(2);
        assertTrue(h.session.tags().contains(DeadpoolKit.TAG_IFRAME), "roll grants iframe tag");
        assertTrue(!h.press(DeadpoolKit.ABILITY_KATANA_COMBO), "combo cannot interrupt uncancelable roll");
        h.runTicks(17);
        assertEq(AbilityController.State.IDLE, h.session.snapshot().state(), "roll completes cleanly");
        assertTrue(h.session.cooldown(DeadpoolKit.ABILITY_COMBAT_ROLL) > 0, "roll cooldown active");

        // Downed tag blocks starting any ability
        h.tags.add(DeadpoolKit.TAG_DOWNED);
        assertTrue(!h.press(DeadpoolKit.ABILITY_KATANA_COMBO), "downed tag blocks combo");
        h.close();
    }

    private static void checkRackHolsterFlow(DeadpoolKit kit) {
        Harness h = new Harness(kit);
        h.tags.add(DeadpoolKit.TAG_RACK_HOLSTER);
        assertTrue(h.press(DeadpoolKit.ABILITY_RACK_DRAW), "rack draw starts");
        h.runTicks(12);
        assertEq(List.of("reach_back", "reach_holster"), h.visitedPhases, "holster tag cuts at tick 1 into reach_holster");
        h.close();
    }

    private static void checkSkeletalObbContactAndMirror(DeadpoolKit kit) {
        Harness h = new Harness(kit);
        assertTrue(h.press(DeadpoolKit.ABILITY_KATANA_COMBO), "slash for OBB check");
        h.runTicks(4); // ticks 2..4 have active right_blade_arc HIT OBB
        assertTrue(!h.lastHitBoxes.isEmpty(), "HIT OBB projected on active slash frame");

        // Actor is at (0, 0, 0) facing yaw=0 (+Z in Minecraft world). Target 1.1 blocks ahead (+Z) must intersect!
        R6BoneCollider.Aabb frontTarget = new R6BoneCollider.Aabb(-0.5, 0.0, 0.6, 0.5, 1.8, 1.6);
        R6BoneCollider.Aabb farBehind = new R6BoneCollider.Aabb(-0.5, 0.0, -6.0, 0.5, 1.8, -5.0);
        assertTrue(DeadpoolEnginePure.intersectsAny(h.lastHitBoxes, frontTarget), "blade OBB hits target in front");
        assertTrue(!DeadpoolEnginePure.intersectsAny(h.lastHitBoxes, farBehind), "blade OBB misses target behind");

        // Left-handed mirror flips X cleanly across actor root
        R6Pose mirrored = SkeletalContact.mirror(h.lastFrame.pose());
        assertTrue(mirrored != null, "left-handed pose mirror valid");
        List<R6BoneCollider.Obb> leftBoxes = SkeletalContact.boxes(h.lastFrame, R6BoneCollider.Role.HIT, true);
        assertEq(h.lastHitBoxes.size(), leftBoxes.size(), "mirrored HIT OBB count matches");
        h.close();
    }

    private static void checkMotionMatchingSteveAndAlex() {
        DeadpoolKit kit = DeadpoolKit.get();
        EngineMotionMatchingController.Settings settings =
            new EngineMotionMatchingController.Settings(2, 6, 4, 3, 24, 0.08, 0.05, 1000.0);
        for (boolean slim : new boolean[]{false, true}) {
            EngineMotionMatchingController ctrl = new EngineMotionMatchingController(slim ? kit.alexDb : kit.steveDb, settings);
            long t = 0;
            EngineId ground = EngineId.parse("xgeneration:ground");
            EngineId crouch = EngineId.parse("xgeneration:crouch");

            // Sprint forward (+Z at yaw=0 -> local -Z)
            EngineMotionMatchingController.Snapshot sprint = null;
            for (int i = 0; i < 8; i++) {
                sprint = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(0, 6.0, 0), Set.of(ground), Set.of(crouch), true);
            }
            assertTrue(sprint != null && sprint.matching() && sprint.clip().path().endsWith("/run"),
                (slim ? "alex" : "steve") + " sprint matches run clip, got " + (sprint == null ? "null" : sprint.clip()));

            // Walk forward
            EngineMotionMatchingController.Snapshot walk = null;
            for (int i = 0; i < 8; i++) {
                walk = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(0, 3.6, 0), Set.of(ground), Set.of(crouch), true);
            }
            assertTrue(walk != null && walk.matching() && walk.clip().path().endsWith("/walk"),
                (slim ? "alex" : "steve") + " walk matches walk clip, got " + (walk == null ? "null" : walk.clip()));

            // Strafe left (+X at yaw=0)
            EngineMotionMatchingController.Snapshot strafe = null;
            for (int i = 0; i < 8; i++) {
                strafe = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(3.8, 0, 0), Set.of(ground), Set.of(crouch), true);
            }
            assertTrue(strafe != null && strafe.matching() && strafe.clip().path().endsWith("/strafe_left"),
                (slim ? "alex" : "steve") + " strafe matches strafe_left clip, got " + (strafe == null ? "null" : strafe.clip()));

            // Backward (-Z at yaw=0)
            EngineMotionMatchingController.Snapshot back = null;
            for (int i = 0; i < 8; i++) {
                back = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(0, -3.4, 0), Set.of(ground), Set.of(crouch), true);
            }
            assertTrue(back != null && back.matching() && back.clip().path().endsWith("/backward"),
                (slim ? "alex" : "steve") + " backpedal matches backward clip, got " + (back == null ? "null" : back.clip()));

            // Idle
            EngineMotionMatchingController.Snapshot idle = null;
            for (int i = 0; i < 10; i++) {
                idle = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(0, 0, 0), Set.of(ground), Set.of(crouch), true);
            }
            assertTrue(idle != null && idle.matching() && idle.clip().path().endsWith("/idle"),
                (slim ? "alex" : "steve") + " stand matches idle clip, got " + (idle == null ? "null" : idle.clip()));

            // Crouch idle
            EngineMotionMatchingController.Snapshot crouched = null;
            for (int i = 0; i < 10; i++) {
                crouched = ctrl.update(++t, R6Pose.IDENTITY, DeadpoolEnginePure.predictTrajectory(0, 0, 0), Set.of(ground, crouch), Set.of(), true);
            }
            assertTrue(crouched != null && crouched.matching() && crouched.clip().path().endsWith("/crouch_idle"),
                (slim ? "alex" : "steve") + " crouch matches crouch_idle clip");
        }
    }

    private static void checkEightWayRollAndTwinSwordQuality(DeadpoolKit kit) {
        // 1. Verify all 8 directional UE4 TwinSword roll clips load & quantize/velocity cover all 8 octants
        assertEq(8, kit.rollClips.length, "8 directional roll clips loaded");
        assertEq(0, DeadpoolEnginePure.quantizeRollDirection(0, 0), "neutral -> forward (0)");
        assertEq(0, DeadpoolEnginePure.quantizeRollDirection(1, 0), "W -> 0");
        assertEq(1, DeadpoolEnginePure.quantizeRollDirection(1, -1), "W+D -> 1 (NE)");
        assertEq(2, DeadpoolEnginePure.quantizeRollDirection(0, -1), "D -> 2 (E)");
        assertEq(3, DeadpoolEnginePure.quantizeRollDirection(-1, -1), "S+D -> 3 (SE)");
        assertEq(4, DeadpoolEnginePure.quantizeRollDirection(-1, 0), "S -> 4 (S)");
        assertEq(5, DeadpoolEnginePure.quantizeRollDirection(-1, 1), "S+A -> 5 (SW)");
        assertEq(6, DeadpoolEnginePure.quantizeRollDirection(0, 1), "A -> 6 (W)");
        assertEq(7, DeadpoolEnginePure.quantizeRollDirection(1, 1), "W+A -> 7 (NW)");
        for (int dir = 0; dir < 8; dir++) {
            assertTrue(kit.rollClip(dir) != null && kit.rollClip(dir).length() >= 0.6, "roll clip valid dir=" + dir);
            double[] xz = DeadpoolEnginePure.rollDirectionXZ(0.0F, dir);
            double norm = Math.hypot(xz[0], xz[1]);
            assertTrue(Math.abs(norm - 1.0) < 1e-6, "unit roll direction dir=" + dir);
        }
        // Forward (yaw=0, dir=0) must be (0, +1); Right (yaw=0, dir=2) must be (-1, 0); Back (dir=4) -> (0, -1); Left (dir=6) -> (+1, 0)
        assertTrue(DeadpoolEnginePure.rollDirectionXZ(0.0F, 0)[1] > 0.99, "dir 0 faces +Z");
        assertTrue(DeadpoolEnginePure.rollDirectionXZ(0.0F, 2)[0] < -0.99, "dir 2 faces -X (right)");
        assertTrue(DeadpoolEnginePure.rollDirectionXZ(0.0F, 4)[1] < -0.99, "dir 4 faces -Z (back)");
        assertTrue(DeadpoolEnginePure.rollDirectionXZ(0.0F, 6)[0] > 0.99, "dir 6 faces +X (left)");

        // 2. Verify every UE4 TwinSword katana attack uses its dedicated visually-audited clip and maintains wide dual-hand separation
        for (EngineId aid : List.of(
            DeadpoolKit.ACT_KATANA_SLASH_1,
            DeadpoolKit.ACT_KATANA_SLASH_2,
            DeadpoolKit.ACT_KATANA_SLASH_3,
            DeadpoolKit.ACT_KATANA_FINISHER,
            DeadpoolKit.ACT_KATANA_DEFLECT,
            DeadpoolKit.ACT_KATANA_RIPOSTE
        )) {
            var tl = kit.action(aid);
            var tr = tl.asset().tracks().get(0);
            assertEq(aid, tr.clip(), "dedicated UE4 TwinSword clip bound: " + aid);
            int dur = tl.asset().durationTicks();
            int start = Math.max(1, tr.blendInTicks());
            int end = Math.min(dur - 1, dur - tr.blendOutTicks());
            double minSep = Double.MAX_VALUE;
            double sumSep = 0.0;
            int samples = 0;
            // Sample full-weight clip ticks (excluding blend-in/out ramps toward neutral IDENTITY=10.0px)
            for (int tick = start; tick <= end; tick++) {
                R6Pose pose = tl.sample(tick, R6Pose.IDENTITY);
                var solved = R6FoldRig.forwardKinematics(pose, R6FoldRig.Profile.STEVE);
                var rh = solved.get(dev.xgeneration.r6.R6Bone.RIGHT_HAND);
                var lh = solved.get(dev.xgeneration.r6.R6Bone.LEFT_HAND);
                double sep = Math.hypot(Math.hypot(rh.tx() - lh.tx(), rh.ty() - lh.ty()), rh.tz() - lh.tz());
                if (sep < minSep) minSep = sep;
                sumSep += sep;
                samples++;
            }
            double avgSep = sumSep / Math.max(1, samples);
            assertTrue(minSep >= 8.5 && avgSep >= 16.0,
                "dual-sword hands stay widely separated (no kendo clumping) in " + aid + " minSep=" + minSep + " avgSep=" + avgSep);
        }
    }

    private static void checkSpringCurvedDynamics() {
        DeadpoolSpring sp = new DeadpoolSpring();
        sp.snap(R6Pose.IDENTITY);

        // 1. Step toward a 90-deg right arm raise: underdamped spring must overshoot gently (Q-elastic!) then converge
        R6Pose target = R6Pose.IDENTITY.with(R6Bone.RIGHT_UPPER_ARM, R6Transform.axisAngle(1.0, 0.0, 0.0, -Math.PI * 0.5));
        double maxAngle = 0.0;
        R6Pose cur = R6Pose.IDENTITY;
        for (int i = 0; i < 120; i++) {
            cur = sp.step(target, 1.0 / 60.0, true);
            R6Transform rt = cur.get(R6Bone.RIGHT_UPPER_ARM);
            double norm = Math.sqrt(rt.qx() * rt.qx() + rt.qy() * rt.qy() + rt.qz() * rt.qz() + rt.qw() * rt.qw());
            assertTrue(Math.abs(norm - 1.0) < 1e-4, "spring quaternion remains unit length");
            double ang = 2.0 * Math.acos(Math.min(1.0, Math.abs(rt.qw())));
            if (ang > maxAngle) maxAngle = ang;
        }
        assertTrue(maxAngle > Math.PI * 0.52 && maxAngle < Math.PI * 0.68,
            "spring delivers crisp Q-elastic overshoot (not flat linear, not wild): maxAngle=" + maxAngle);
        R6Transform finalArm = cur.get(R6Bone.RIGHT_UPPER_ARM);
        R6Transform tgtArm = target.get(R6Bone.RIGHT_UPPER_ARM);
        double finalDot = Math.abs(finalArm.qx() * tgtArm.qx() + finalArm.qy() * tgtArm.qy()
            + finalArm.qz() * tgtArm.qz() + finalArm.qw() * tgtArm.qw());
        assertTrue(finalDot > 0.999, "spring converges cleanly to target pose: dot=" + finalDot);

        // 2. Landing impulse must produce elastic downward dip then smooth rebound back to 0
        sp.snap(R6Pose.IDENTITY);
        sp.addImpulse(R6Bone.PELVIS, 0.0, 28.0, 0.0, 0.0, 0.0, 0.0);
        double maxDip = 0.0;
        double minRebound = 0.0;
        for (int i = 0; i < 90; i++) {
            cur = sp.step(R6Pose.IDENTITY, 1.0 / 60.0, false);
            double ty = cur.get(R6Bone.PELVIS).ty();
            if (ty > maxDip) maxDip = ty;
            if (ty < minRebound) minRebound = ty;
        }
        assertTrue(maxDip > 0.45 && minRebound < -0.02,
            "landing impulse creates genuine squash dip & elastic rebound: dip=" + maxDip + " rebound=" + minRebound);

        // 3. Large lag spike (dt=0.25s) must stay finite & stable
        R6Pose lag = sp.step(target, 0.25, true);
        assertTrue(Double.isFinite(lag.get(R6Bone.PELVIS).ty()) && Double.isFinite(lag.get(R6Bone.RIGHT_UPPER_ARM).qw()),
            "spring remains unconditionally stable under lag spike");
    }

    private static void checkFxGraphsAndSpatialSound(DeadpoolKit kit) {
        for (EngineId fxId : DeadpoolKit.FX_ORDER) {
            EngineFxGraph.Frame frame = DeadpoolEnginePure.sampleHeadlessFx(fxId, 0);
            assertTrue(!frame.commands().isEmpty(), "FX graph emits on tick 0: " + fxId);
        }

        EngineSoundRuntime sound = new EngineSoundRuntime(kit.sounds, 0, 1, 16, id -> true);
        EngineSoundRuntime.RunId run = new EngineSoundRuntime.RunId(
            UUID.randomUUID(), UUID.randomUUID(), 1L, 0, DeadpoolKit.ACT_KATANA_SLASH_1);
        sound.begin(run, 0);
        List<EngineSoundRuntime.Command> startCmds = sound.markers(run, 0, List.of(EngineId.parse("xgeneration:deadpool_slash_1_start")), 0);
        assertTrue(startCmds.stream().anyMatch(c -> c.type() == EngineSoundRuntime.Type.START),
            "sound runtime starts spatial voice on timeline marker");
        assertEq(1, sound.activeVoiceCount(), "one active spatial sound voice");
        List<EngineSoundRuntime.Command> cancelCmds = sound.cancelActivation(run, 2);
        assertTrue(cancelCmds.stream().anyMatch(c -> c.type() == EngineSoundRuntime.Type.STOP),
            "sound runtime stops voice on cancelActivation");
        assertEq(0, sound.activeVoiceCount(), "zero active voices after cancel");
    }

    private static void checkMorpheVanillaHud() {
        List<MorpheHudDrawPlan.Command> full = DeadpoolEnginePure.planHud(427, 240, true, 4, true, 1.0F);
        List<MorpheHudDrawPlan.Command> hidden = DeadpoolEnginePure.planHud(427, 240, false, 0, false, 0.0F);
        assertTrue(full.size() >= 8, "Morphe vanilla HUD emits pixel fills for frame + 4 combo pips + deflect + bar");
        assertTrue(full.stream().allMatch(c -> c instanceof MorpheHudDrawPlan.Fill),
            "Deadpool HUD obeys AGENTS.md fill-only rule (no numeric text)");
        assertTrue(hidden.isEmpty(), "Morphe HUD emits zero commands when hidden");
    }

    private static final class Harness {
        final ActionLibrary.Session session;
        final Set<EngineId> tags = new HashSet<>();
        final List<String> visitedPhases = new ArrayList<>();
        final java.util.Map<String, Integer> phaseTicks = new java.util.HashMap<>();
        List<R6BoneCollider.Obb> lastHitBoxes = List.of();
        List<R6BoneCollider.Obb> lastGuardBoxes = List.of();
        EngineActionSession.WorldFrame lastFrame;

        Harness(DeadpoolKit kit) {
            UUID actor = UUID.randomUUID();
            AbilityController.Authority auth = new AbilityController.Authority() {
                @Override public boolean canStart(UUID a, AbilitySpec s) { return !tags.contains(DeadpoolKit.TAG_DOWNED); }
                @Override public boolean remainsEligible(UUID a, AbilitySpec s) { return !tags.contains(DeadpoolKit.TAG_DOWNED); }
                @Override public boolean canCommit(UUID a, AbilitySpec s, int c) { return !tags.contains(DeadpoolKit.TAG_DOWNED); }
                @Override public boolean trySpend(AbilityController.Spend tx) { return true; }
                @Override public Set<EngineId> flowTags(UUID a, AbilitySpec s) { return Set.copyOf(tags); }
            };
            EngineAbilityActionRunner.Host host = new EngineAbilityActionRunner.Host() {
                @Override public boolean allows(EngineAbilityActionRunner.PhaseContext ctx, EngineActionAsset asset) { return true; }
                @Override public EngineActionSession.ActorState actorState(EngineAbilityActionRunner.PhaseContext ctx, long tick) {
                    return DeadpoolEnginePure.actorState(0, 0, 0, 0, R6FoldRig.Profile.STEVE);
                }
                @Override public void onStep(EngineAbilityActionRunner.PhaseContext ctx, EngineActionSession.Step step) {
                    if (step.frame().actionTick() == 0) {
                        visitedPhases.add(ctx.phase());
                    }
                    if (!step.terminal()) {
                        phaseTicks.merge(ctx.phase(), 1, Integer::sum);
                    }
                    lastFrame = step.frame();
                    List<R6BoneCollider.Obb> hits = SkeletalContact.boxes(step.frame(), R6BoneCollider.Role.HIT, false);
                    if (!hits.isEmpty()) lastHitBoxes = hits;
                    List<R6BoneCollider.Obb> guards = SkeletalContact.boxes(step.frame(), R6BoneCollider.Role.GUARD, false);
                    if (!guards.isEmpty()) lastGuardBoxes = guards;
                }
            };
            this.session = new ActionLibrary.Session(kit.kit, actor, auth, host, Map.of());
        }

        boolean press(EngineId ability) {
            return session.input(ability, AbilityController.Input.PRESS);
        }

        void runTicks(int count) {
            for (int i = 0; i < count; i++) {
                session.advance();
                session.finishTick();
            }
        }

        void close() {
            session.close();
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAIL: " + msg);
        assertions++;
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError("FAIL (" + msg + "): expected=" + expected + " actual=" + actual);
        }
        assertions++;
    }
}
