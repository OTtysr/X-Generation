package dev.xgeneration.captain;

import dev.xgengine.action.EngineActionAsset;
import dev.xgengine.action.EngineActionTimeline;
import dev.xgengine.action.EngineActionFingerprint;
import dev.xgengine.action.EngineMotionAsset;
import java.util.Map;
import dev.xgengine.core.EngineId;
import dev.xgeneration.r6.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import static dev.xgeneration.r6.R6Bone.*;

/** Immutable, mod-bundled Action Studio timelines. Both sides use the same logical tick clock. */
enum CaptainAction {
    READY(3), WINDUP(1), CUT(1.35), REVERSE(1.5), BASH(1.8), AIM(1),
    CAST(1), FLIGHT(0), CATCH(0), GUARD(2.6), BRACE(0.65);

    final double blendTicks;
    final EngineActionTimeline timeline;
    final boolean loop;
    final String fingerprint;
    final int duration;
    final int chainTick;

    // Resolve one rig per process. The optional comparison build uses the same
    // setting on the dedicated server and clients (checked at channel login).
    private static final class Rig {
        static final R6PoseMode MODE = "r15".equals(System.getProperty("xgeneration.captain.pose"))
            ? R6PoseMode.R15 : R6PoseMode.RIGID;
        static final String FOLDER = MODE == R6PoseMode.RIGID ? "captain_r6/" : "captain/";
    }

    static R6PoseMode mode() { return Rig.MODE; }
    static boolean rigid() { return mode() == R6PoseMode.RIGID; }

    CaptainAction(double blendTicks) {
        this.blendTicks = blendTicks;
        String path = Rig.FOLDER + name().toLowerCase(Locale.ROOT);
        EngineId id = new EngineId("xgeneration", path);
        try {
            var bytes = bytes("data/xgeneration/engine_action/", path);
            var motion = EngineMotionAsset.decode(id, bytes("data/xgeneration/engine_motion/", path));
            var clip = motion.clip();
            fingerprint = EngineActionFingerprint.compute(bytes, Map.of(id, motion.sha256()));
            var action = EngineActionAsset.load(id, new StringReader(new String(bytes, StandardCharsets.UTF_8)));
            if (action.poseMode() != mode())
                throw new IllegalArgumentException("Expected " + mode().id() + " for " + id);
            timeline = action.resolve(key -> key.equals(id) ? clip : null);
            loop = clip.loop();
            duration = timeline.durationTicks();
            chainTick = timeline.asset().events().stream()
                .filter(e -> e.id().path().equals("captain/chain"))
                .mapToInt(EngineActionAsset.ActionEvent::tick).findFirst().orElse(duration);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static byte[] bytes(String folder, String path) throws IOException {
        String file = "/" + folder + path + ".json";
        try (var stream = CaptainAction.class.getResourceAsStream(file)) {
            if (stream == null) throw new FileNotFoundException(file);
            return stream.readAllBytes();
        }
    }

    /** The camera clip frames the actual held item. No camera channel is ever used for gameplay. */
    R6Clip cameraClip() {
        String path = Rig.FOLDER + "view/" + name().toLowerCase(Locale.ROOT);
        try {
            // Never replay server sound/damage events on the presentation side.
            var id = timeline.asset().id();
            var visual = EngineMotionAsset.decode(id, bytes("assets/xgeneration/r6/", id.path()));
            var mirror = bytes("assets/xgeneration/engine_action/", id.path());
            if (!fingerprint.equals(EngineActionFingerprint.compute(mirror, Map.of(id, visual.sha256()))))
                throw new IllegalArgumentException("Action and motion mirror differ: " + id);
            var clip = EngineMotionAsset.decode(new EngineId("xgeneration", path), bytes("assets/xgeneration/r6/", path)).clip();
            if (!clip.id().equals("xgeneration:" + path) || clip.loop() != loop || clip.length() != duration / 20.0)
                throw new IllegalArgumentException("Camera timing differs from " + path);
            return clip;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    boolean attack() { return this == CUT || this == REVERSE || this == BASH; }
    boolean guarding() { return this == GUARD || this == BRACE; }

    // Half-open SDK tracks return identity at duration. Hold the last authored pose for one-shots.
    double phase(double age) {
        double tick = Math.max(0, age);
        return loop ? tick % duration : Math.min(tick, Math.nextDown((double) duration));
    }

    R6Pose body(double age) { return timeline.sample(phase(age)); }

    static R6Transform mirror(R6Transform t) {
        return new R6Transform(-t.tx(), t.ty(), t.tz(), t.qx(), -t.qy(), -t.qz(), t.qw());
    }

    static R6BoneCollider.Frames frames(R6Pose body, boolean slim) {
        return R6BoneCollider.project(body, mode(), slim ? R6FoldRig.Profile.ALEX : R6FoldRig.Profile.STEVE);
    }

    static double ease(double t) {
        t = Math.max(0, Math.min(t, 1));
        return t * t * (3 - 2 * t);
    }
}
