package dev.xgeneration.feral;

import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.*;
import dev.xgengine.action.EngineMotionAsset;
import dev.xgengine.core.EngineId;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;


/** Runs headlessly from the project root. Tests bundled engine data, not Minecraft input or rendering. */
public final class FangMotionChecks {
    private static int clips, actions, frames, poses;
    private static final Map<String,R6Clip> motion = new TreeMap<>();
    private static final Path ROOT = Path.of("src/main/resources");
    private static final Path DATA = ROOT.resolve("data/xgeneration");
    private static final Path VISUAL = ROOT.resolve("assets/xgeneration");

    public static void main(String[] args) throws Exception {
        var dir = DATA.resolve("engine_motion/fang");
        require(Files.isDirectory(dir), "missing Fang engine motion directory");
        try (var paths = Files.walk(dir)) {
            for (Path file : paths.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                var name = dir.relativize(file).toString().replace('\\','/').replaceFirst("\\.json$", "");
                if (args.length == 2 && args[0].equals("--clips") && !name.startsWith(args[1])) continue;
                var id = id(name);
                var asset = EngineMotionAsset.decode(id, Files.readAllBytes(file));
                var visual = VISUAL.resolve("r6/fang").resolve(name + ".json");
                if (Files.exists(visual)) require(asset.matchesClient(Files.readAllBytes(visual)), "visual mirror " + id);
                require(motion.putIfAbsent(name, asset.clip()) == null, "duplicate id " + id);
                checkClip(asset.clip());
            }
        }
        if (args.length == 2 && args[0].equals("--clips")) {
            require(clips > 0,"no clips matching "+args[1]); System.out.println("Subset " + args[1] + ": " + clips + " clip(s), " + frames + " sampled frames."); return;
        }
        for (var name : List.of("slash","rush","cross","view_slash","view_rush","view_cross","claw_deploy","collapse","downed","revive","roar","frenzy")) required(name);
        for (var name : ("guard gait run leap wall_hold wall_stride wall_hang wall_slide wall_vault " +
                         "view_gait view_run view_leap view_wall_hold view_wall_stride view_wall_hang view_wall_slide view_wall_vault").split(" "))
            required("traversal/" + name);
        var deploy=required("claw_deploy");
        double last=-1, first=deploy.sample(0).get(R6Bone.RIGHT_HAND).ty();
        double end=deploy.sample(deploy.length()).get(R6Bone.RIGHT_HAND).ty();
        require(Math.abs(first)<.001 && Math.abs(end-1)<.001, "claw extension endpoints");
        for(int i=0;i<=100;i++){
            double t=deploy.sample(i*deploy.length()/100.0).get(R6Bone.RIGHT_HAND).ty();
            require(t>=last-.0001 && t<=1.001, "claw extension monotonic; reverse traversal retracts");
            last=t;
        }
        for(var bone:List.of(R6Bone.RIGHT_UPPER_ARM,R6Bone.LEFT_UPPER_ARM)) {
            close(deploy.sample(0).get(bone),R6Transform.IDENTITY,"rest arm "+bone);
            close(deploy.sample(deploy.length()).get(bone),R6Transform.IDENTITY,"deployed arm "+bone);
        }
        for(var n:List.of("slash","rush","cross")){
            require(Math.abs(required("view_"+n).length()-required(n).length())<.001,"FP/TP timing "+n);
        }
        var actionsDir = DATA.resolve("engine_action/fang");
        try (var paths = Files.walk(actionsDir)) {
            for (Path file : paths.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".json")).sorted().toList()) {
                var name = actionsDir.relativize(file).toString().replace('\\','/').replaceFirst("\\.json$", "");
                var take = ActionLibrary.take(id(name));
                require(take.action().durationTicks() > 0, "empty action " + name);
                take.verifyVisual();
                var expected = switch(name) { case "slash", "rush" -> 8; case "cross" -> 11; default -> -1; };
                require(expected < 0 || take.action().durationTicks() == expected, "timing " + name);
                for (double t=0; t<=take.action().durationTicks(); t+=.25) checkPose(take.action().sample(t), name);
                actions++;
            }
        }
        require(actions >= 3, "missing combat actions");
        var collapse=required("collapse"); var down=required("downed"); var revive=required("revive");
        closePose(collapse.sample(collapse.length()),down.sample(0),"collapse to downed");
        closePose(down.sample(0),revive.sample(0),"downed to revive");
        for (var n: List.of("revive","roar","frenzy")) {
            var c=required(n); closePose(c.sample(c.length()),R6Pose.IDENTITY,n+" exit to neutral");
        }
        System.out.printf(Locale.ROOT, "FangMotionChecks PASS: %d engine clips, %d action timelines, %d sampled motion frames, %d validated poses including both player rigs.%n",clips,actions,frames,poses);
    }
    private static R6Clip required(String n) { var c=motion.get(n); require(c!=null,"missing motion fang/"+n); return c; }
    private static EngineId id(String n) { return new EngineId("xgeneration", "fang/"+n); }
    private static void checkClip(R6Clip clip) {
        String id=clip.id();
        require(clip.length()>0 && !clip.trackBones().isEmpty(), "empty clip "+id);
        require(clip.isRootHorizontalInPlace(.001), "root moves actor horizontally " + id);
        var audit = R6ClipSanitizer.audit(clip);
        require(!audit.hasSevereDiscontinuity(), "discontinuity " + id + ": " + audit.findings());
        if (clip.loop()) {
            // Actual end keys, not sample(length): a looping sampler wraps length to zero.
            for(var bone:clip.trackBones()){
                var keys = clip.trackKeys(bone);
                close(keys.get(0).transform(),keys.get(keys.size()-1).transform(),id+" loop "+bone);
            }
        }
        int steps=Math.max(12,(int)Math.ceil(clip.length()*60));
        for (int i=0; i<=steps; i++) {
            var p=clip.sampleCurved(i*clip.length()/steps);
            checkPose(p,id);
            for(var rig:R6FoldRig.Profile.values()){
                var fk=R6FoldRig.forwardKinematics(p,rig);
                for(var bone:R6Bone.values()) finite(fk.get(bone),id);
                poses++;
            }
            frames++;
        }
        clips++;
    }
    private static void checkPose(R6Pose p,String id){for(var b:R6Bone.values()) finite(p.get(b),id); poses++;}
    private static void closePose(R6Pose a, R6Pose b, String label) { for(var bone:R6Bone.values()) close(a.get(bone),b.get(bone),label+" "+bone); }
    private static void close(R6Transform a, R6Transform b, String label) {
        require(Math.abs(a.tx()-b.tx())<.015 && Math.abs(a.ty()-b.ty())<.015 && Math.abs(a.tz()-b.tz())<.015 &&
            R6ClipSanitizer.geodesicAngleDeg(a,b)<.15, label);
    }
    private static void finite(R6Transform t,String id){
        require(t!=null && Double.isFinite(t.tx()) && Double.isFinite(t.ty()) && Double.isFinite(t.tz()) &&
            Math.abs(t.qx()*t.qx()+t.qy()*t.qy()+t.qz()*t.qz()+t.qw()*t.qw()-1)<.0002, "invalid folded transform "+id);
    }
    private static void require(boolean b,String label){if(!b)throw new AssertionError(label);}
}
