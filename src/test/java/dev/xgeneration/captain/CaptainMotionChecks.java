package dev.xgeneration.captain;

import dev.xgeneration.r6.*;
import java.util.Arrays;
import static dev.xgeneration.r6.R6Bone.*;
import static dev.xgeneration.captain.CaptainAction.*;
import static dev.xgeneration.captain.ShieldControl.*;

public final class CaptainMotionChecks {
    private static int checks;
    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
        checks++;
    }
    private static void step(ShieldControl s, int tick, int keys, CaptainAction expected) {
        s.input(keys,tick);
        s.tick(tick);
        check(s.action()==expected, "tick "+tick+" expected "+expected+" got "+s.action());
    }
    private static void verifyRigid(CaptainAction action, double t, R6Pose body) {
        var parts = R6Rig.projectRigid(body);
        check(parts.size()==6,"six visible cuboids");
        for (var bone : new R6Bone[]{RIGHT_LOWER_ARM,LEFT_LOWER_ARM,RIGHT_LOWER_LEG,LEFT_LOWER_LEG,
                                    RIGHT_FOOT,LEFT_FOOT,LEFT_HAND}) {
            check(body.get(bone).equals(R6Transform.IDENTITY),"unexpected bend at "+bone);
        }
        var sockets = frames(body,false);
        var waist = sockets.anchor(PELVIS);
        var hips = R6Rig.forwardKinematics(body).get(PELVIS);
        check(Math.abs(waist.tx()-hips.tx()) + Math.abs(waist.ty()-hips.ty()) + Math.abs(waist.tz()-hips.tz()) < .06,
            "detached torso "+action+" "+t+" "+waist+" "+hips);
        if (action==AIM) {
            var arm = parts.get(RIGHT_UPPER_ARM).rotate(0,1,0);
            check(arm[2]>.4 && arm[0]<-.8,"throwing arm clears right shoulder");
            check(parts.get(LEFT_UPPER_ARM).rotate(0,1,0)[2]<-.87,"guide hand points forward");
        }
    }

    private static void same(R6Transform a, R6Transform b, String label) {
        var delta = a.inverse().compose(b);
        check(Math.abs(delta.tx())+Math.abs(delta.ty())+Math.abs(delta.tz()) < 1e-4
            && Math.abs(delta.qw())>.999999, label+" "+delta);
    }

    private static void seam(CaptainAction prev, double time, CaptainAction next) {
        var before = CaptainPose.sample(prev,time);
        var after = CaptainPose.sample(next,0);
        for (var bone : R6Bone.values())
            same(before.body().get(bone),after.body().get(bone),prev+" to "+next+" "+bone);
        same(before.view(),after.view(),prev+" to "+next+" first person");
        for (boolean slim : new boolean[]{false,true}) for (boolean left : new boolean[]{false,true})
            same(before.attachment(slim,left),after.attachment(slim,left),prev+" to "+next+" grip");
    }

    private static void guardOnly() {
        var s = new ShieldControl();
        // Stale sprint and wall flags cannot change guard or fake a block impact.
        step(s,0,4,READY);
        for (int t=1;t<=120;t++) step(s,t,BLOCK | 4 | 32,GUARD);
        s.impact();
        step(s,121,BLOCK,BRACE);
        step(s,121+BRACE.duration,BLOCK,GUARD);
        step(s,130,0,READY);
        check(s.disposable(130),"release clears guard");
    }

    public static void main(String[] args) throws Exception {
        guardOnly();
        seam(READY,0,WINDUP);
        seam(WINDUP,WINDUP.duration,AIM);
        seam(AIM,0,CAST);
        seam(CAST,CAST.duration,FLIGHT);
        seam(CUT,CUT.chainTick,REVERSE);
        seam(CATCH,CATCH.duration,READY);
        for (var a : CaptainAction.values()) {
            if (a.loop) seam(a, a.duration-1e-6, a);
            String path = a.timeline.asset().id().path()+".json";
            try (var canon = a.getClass().getResourceAsStream("/data/xgeneration/engine_motion/"+path);
                 var client = a.getClass().getResourceAsStream("/assets/xgeneration/r6/"+path)) {
                check(Arrays.equals(canon.readAllBytes(),client.readAllBytes()), "mirror "+a);
            }
            check(a.timeline.asset().poseMode()==mode(),"mode "+a);
            check(path.startsWith(rigid() ? "captain_r6/" : "captain/"),"wrong action set");
            if (a.attack()) {
                var events = a.timeline.asset().events().stream().filter(e -> e.id().path().endsWith("/contact")).toList();
                check(events.size()==1 && events.get(0).tick()<a.chainTick,"single contact before chain");
                int contact = a==BASH ? 3 : 2;
                check(events.get(0).tick()==contact && a.chainTick==(a==BASH?7:5),"combo beats");
                check(a.timeline.collidersAt(contact).size()==1 && a.timeline.collidersAt(contact+1).isEmpty(),"single rim tick");
            }
            for (double t=0; t<=a.duration; t+=.25) {
                var pose = CaptainPose.sample(a,t);
                if (rigid()) {
                    verifyRigid(a,t,pose.body());
                    if (a==WINDUP || a==AIM || a==CAST) {
                        var disc=pose.attachment(false,false);
                        var fk=frames(pose.body(),false);
                        check(disc.tx() < -8, "throw moves outside arm");
                        if (a==AIM || a==CAST) {
                            var head=fk.anchor(HEAD).inverse().compose(disc);
                            double clearance = Math.hypot(Math.max(0,Math.abs(head.tx())-4.5),
                                Math.max(0,Math.abs(head.tz())-4.5));
                            check(clearance>9.3,"rim crosses head "+a+" "+t+" "+clearance);
                        }
                    }
                }
                check(pose.view().tz()>9,"shield behind near plane");
                var torso = frames(pose.body(),false).anchor(TORSO);
                double incline = Math.acos(Math.min(1,torso.rotate(0,1,0)[1]));
                check(incline < Math.toRadians(a==BASH ? 6 : 4.5), "torso tilt "+a+" "+incline);
                if (a==READY || a==GUARD || a==AIM) check(incline<.001,"upright "+a);
                var turn = pose.view().inverse().compose(pose.firstPerson(false));
                same(turn,R6Transform.axisAngle(0,0,1,Math.PI/2),"quarter turn about grip");
                for (boolean left : new boolean[]{false,true}) {
                    var view = pose.firstPerson(left);
                    var handle = view.rotate(0,0,1);
                    if (a==READY) {
                        check(view.ty() < -7,"lowered hand");
                        check(handle[0]*(left?-1:1)<-.999999,"outside arm");
                    }
                    if (a==GUARD || a==BASH) {
                        var wrist = pose.firstPersonHand(left);
                        double inset = (wrist.tx()-view.tx())*handle[0] + (wrist.ty()-view.ty())*handle[1]
                            - (wrist.tz()-view.tz())*handle[2];
                        check(inset>2.3, "hand behind dish "+a+" "+t+" "+inset);
                    }
                    if (a==AIM || a==CAST || (a==WINDUP && t>=5) || (a==FLIGHT && t==0)) {
                        check(handle[1]<-.999999,"horizontal viewmodel");
                        var hand=pose.firstPersonHand(left);
                        check(Math.abs(Math.hypot(hand.tx()-view.tx(),hand.tz()-view.tz())-8*.87)<1e-5,
                            "first person fingers on rim");
                        double center = Math.atan2(view.tx(), view.tz());
                        double half = Math.asin(8*.87 / Math.hypot(view.tx(),view.tz()));
                        double middle = (Math.tan(center-half) + Math.tan(center+half)) / 2;
                        check(hand.tz() < view.tz() && Math.abs(hand.tx()/hand.tz()-middle)<1e-6,
                            "center of visible near rim "+a+" "+t+" left="+left);
                    }
                }
                for (boolean slim : new boolean[]{true,false}) {
                    var right=pose.attachment(slim,false);
                    var left=pose.attachment(slim,true);
                    check(right.tx()==-left.tx() && right.ty()==left.ty() && right.tz()==left.tz(),"left hand mirror");
                    var profile = slim ? R6FoldRig.Profile.ALEX : R6FoldRig.Profile.STEVE;
                    if (!rigid()) check(R15JointMiter.patches(pose.body(),profile).size()==5,"five joined seams");
                    if (a==READY) {
                        check(right.tx() < -9 && right.rotate(0,0,-1)[0]<-.999999,"outside right forearm "+a+" "+t+" "+right);
                        check(left.tx() > 9 && left.rotate(0,0,-1)[0]>.999999,"mirrored outside forearm "+a);
                    }
                    if (a==AIM || a==CAST) {
                        check(right.rotate(0,0,-1)[1]<-.999999 && left.rotate(0,0,-1)[1]<-.999999,"star faces up");
                        check(Math.hypot(right.tx(),right.tz())>11,"rim clearance "+a+" "+t+" "+right);
                    }
                    var wrist=frames(pose.body(),slim).anchor(RIGHT_HAND);
                    var hand=CaptainPose.fist(wrist,slim);
                    var gap=right.inverse().compose(hand);
                    if (a==AIM || a==CAST || (a==FLIGHT && t==0)) {
                        check(Math.abs(Math.hypot(gap.tx(),gap.ty())-CaptainPose.RIM_RADIUS)<1e-5 &&
                            Math.abs(gap.tz())<.5,"hand must straddle rim "+gap);
                    }
                    if (a==READY) {
                        check(gap.ty()>0 && Math.hypot(gap.tx(),gap.ty())>1.8 && Math.hypot(gap.tx(),gap.ty())<3.5,"hand beyond forearm bands "+gap);
                        check(gap.tz()>1.8 && gap.tz()<4.8,"forearm passes behind shield");
                    }
                    if (!slim) {
                        same(right,CaptainPose.socket(a,t,false),"server and third person");
                        same(left,CaptainPose.socket(a,t,true),"mirrored server and third person");
                    }
                }
            }
        }
        ShieldControl s = new ShieldControl();
        step(s,0,DOWN,WINDUP);
        step(s,1,0,CUT);
        step(s,2,DOWN,CUT);
        step(s,3,0,CUT);
        step(s,4,DOWN,CUT);
        step(s,5,0,CUT);
        for (int tick=6;tick<11;tick++) step(s,tick,0,REVERSE);
        for (int tick=11;tick<22;tick++) step(s,tick,0,BASH);
        step(s,22,0,READY);
        step(s,34,DOWN,WINDUP);
        step(s,40,DOWN,AIM);
        step(s,41,0,CAST);
        check(CAST.timeline.eventsBetween(2,3).stream().anyMatch(e -> e.id().path().equals("captain/release")), "throw marker");
        s.released(44);
        step(s,45,BLOCK,FLIGHT);
        s.caught(46);
        step(s,47,BLOCK,CATCH);
        step(s,48,BLOCK,GUARD);
        s.impact();
        step(s,49,BLOCK,BRACE);
        step(s,54,BLOCK,GUARD);
        step(s,56,BLOCK,GUARD);
        step(s,57,0,READY);
        step(s,58,DOWN,WINDUP);
        step(s,64,DOWN,AIM);
        step(s,65,CANCEL,READY);
        step(s,66,DOWN,WINDUP);
        step(s,67,BLOCK,GUARD);
        s.tick(78);
        check(s.action()==READY,"input timeout");
        check(s.disposable(78),"clean exit");
        System.out.println("CaptainMotionChecks "+mode().id()+" passed: "+checks);
    }
}
