package dev.xgeneration.flight.client;

import dev.xgeneration.angel.AngelCombat;
import dev.xgeneration.angel.AngelCombat.Cue;
import dev.xgeneration.flight.*;
import java.nio.file.*;
import java.util.*;
import org.joml.Quaternionf;

/** Offline regression through real authored tracks and the production combat mixer. No game or display. */
public final class AngelHeldOverlayRegression {
    static AngelWingSampler.Library baseClips;
    static AngelWingCombatOverlay.Library combatClips;
    static void check(boolean x,String msg){if(!x)throw new AssertionError(msg);}
    static int bits(float f){return Float.floatToRawIntBits(f);}
    static boolean exact(Map<String,Quaternionf>a,Map<String,Quaternionf>b) {
        for(var e:a.entrySet()){
            var p=e.getValue();var q=b.get(e.getKey());
            if(bits(p.x)!=bits(q.x)||bits(p.y)!=bits(q.y)||bits(p.z)!=bits(q.z)||bits(p.w)!=bits(q.w))return false;
        }
        return true;
    }
    static float difference(Map<String,Quaternionf>a,Map<String,Quaternionf>b) {
        float max=0;
        for(var e:a.entrySet())max=Math.max(max,1-Math.abs(e.getValue().dot(b.get(e.getKey()))));
        return max;
    }
    static FlightSnapshot signal(FlightState state,float age){
        boolean airborne=state!=FlightState.GROUND, dive=state==FlightState.DIVE;
        return new FlightSnapshot(state,dive?1.35f:.73f,dive?-.83f:.03f,dive?57f:2f,0,
                32*(float)Math.sin(age*.035),age*.0801f%1f,airborne?.91f:0f,dive?.82f:.15f,0,0,.87f,0,0,0,0,0,(int)age);
    }
    static void heldBuffet(Cue cue) {
        var baseline=new AngelWingSampler(baseClips);var flight=new AngelWingSampler(baseClips);
        var mixer=new AngelWingCombatOverlay(combatClips);int peaks=0;
        int duration=AngelCombat.BUFFET_CD, stop=duration*7;
        for(int i=0;i<4*(stop+duration);i++){
            float time=i*.25f; boolean down=time<stop;float age=time%duration;
            boolean grounded=cue==Cue.BUFFET_GROUND;
            var s=signal(grounded?FlightState.GROUND:FlightState.POWERED,time);
            var base=flight.sample(s,time);var reference=baseline.sample(s,time);
            var q=mixer.apply(base,down?cue:Cue.NONE,age,time,grounded);
            if(down && age==4){check(difference(q,base)>.001,"missing held buffet peak "+time+" for "+cue);peaks++;}
            if(!down || age==0 || age>=9)check(q==base,"held buffet overlay failed to clear");
            check(exact(base,reference),"base locomotion changed");
            check(q.get("body_mount")==base.get("body_mount"),"attack rotated body/root");
        }
        check(peaks==7,"unexpected repeat count");
    }
    static void sustainedDive(){
        var mixer=new AngelWingCombatOverlay(combatClips);
        var flight=new AngelWingSampler(baseClips);var baseline=new AngelWingSampler(baseClips);
        int cd=AngelCombat.DIVE_CD,ready=0,impact=0,finish=0;
        for(int i=0;i<4*(cd*6+10);i++){
            float time=i*.25f, within=time%cd;
            int cycle=(int)(time/cd);
            boolean held=cycle<6, hit=cycle%2==0;
            Cue cue=!held?Cue.NONE:within<5?Cue.DIVE_READY:within<5+(hit?8:6)?hit?Cue.DIVE_IMPACT:Cue.DIVE_RECOVER:Cue.NONE;
            float age=cue==Cue.DIVE_READY?within:Math.max(0,within-5);
            var s=signal(FlightState.DIVE,time);var base=flight.sample(s,time);var ref=baseline.sample(s,time);
            var q=mixer.apply(base,cue,age,time,false);
            if(cue==Cue.DIVE_READY && age==4){check(difference(q,base)>.004,"held dive never readied");ready++;}
            if(cue==Cue.DIVE_IMPACT && age==2){check(difference(q,base)>.035,"held dive failed to flare");impact++;}
            if(!held || cue==Cue.NONE || cue==Cue.DIVE_IMPACT&&age>=7 || cue==Cue.DIVE_RECOVER&&age>=6)check(q==base,"dive stuck after release");
            if(held&&within==15)finish++;
            check(exact(base,ref),"dive attack restarted flap phase");
        }
        check(ready==6 && impact==3 && finish==6,"dive replay count");
    }
    static void missedCooldownBetweenRenderPasses(){
        var flight=new AngelWingSampler(baseClips); var mixer=new AngelWingCombatOverlay(combatClips);
        var first=flight.sample(signal(FlightState.POWERED,4),4);
        mixer.apply(first,Cue.BUFFET_AIR,4,4,false);
        var touchdown=flight.sample(signal(FlightState.GROUND,4.5f),4.5f);
        mixer.apply(touchdown,Cue.BUFFET_AIR,4.5f,4.5f,true);
        // No draw while offscreen. Next rendered frame is the next air-buffet, EXACTLY
        // the same server-relative age: only an action identity/start test can distinguish it.
        float t=AngelCombat.BUFFET_CD+4.5f;
        for(int k=5;k<t;k++)flight.advance(signal(FlightState.POWERED,k),k);
        var next=flight.sample(signal(FlightState.POWERED,t),t);
        var visible=mixer.apply(next,Cue.BUFFET_AIR,4.5f,t,false);
        var fresh=new AngelWingCombatOverlay(combatClips);
        fresh.apply(first,Cue.BUFFET_AIR,4,4,false);
        var expected=fresh.apply(next,Cue.BUFFET_AIR,4.5f,t,false);
        check(exact(visible,expected)&&difference(visible,next)>.01,
                "new air buffet wrongly inherited last action's touchdown fade after missing a cooldown");
    }
    static void heavySlash(){
        var flight=new AngelWingSampler(baseClips);var baseline=new AngelWingSampler(baseClips);
        var mixer=new AngelWingCombatOverlay(combatClips);
        boolean peaked=false;
        for(int i=0;i<=4*24;i++){
            float t=i*.25f;Cue c=t<22?Cue.HEAVY_SLASH:Cue.NONE;
            var s=signal(FlightState.GROUND,t);var base=flight.sample(s,t);var ref=baseline.sample(s,t);
            var q=mixer.apply(base,c,t,t,true,99L);
            if(t==10f){
                check(1-Math.abs(q.get("left_inner").dot(base.get("left_inner")))>.02,"heavy missing left wing peak");
                check(1-Math.abs(q.get("right_inner").dot(base.get("right_inner")))>.02,"heavy missing right wing peak");
                peaked=true;
            }
            if(c==Cue.NONE||t>=22f)check(q==base,"heavy slash overlay failed to clear at "+t);
            check(exact(base,ref),"heavy slash mutated base locomotion");
            check(q.get("body_mount")==base.get("body_mount"),"heavy slash rotated body_mount");
        }
        check(peaked,"heavy slash peak not reached");
    }
    static void wingGuard(){
        Map<String,Quaternionf> held=null;
        for(var state:List.of(FlightState.GROUND,FlightState.HOVER,FlightState.POWERED)){
            var flight=new AngelWingSampler(baseClips);
            var baseline=new AngelWingSampler(baseClips);
            var mixer=new AngelWingCombatOverlay(combatClips);
            for(int i=0;i<=80;i++){
                float t=i*.25f;
                var s=signal(state,t);
                var base=flight.sample(s,t);
                var pose=mixer.apply(base,Cue.WING_GUARD,t,t,state==FlightState.GROUND,99L);
                check(exact(base,baseline.sample(s,t)),"guard mutated locomotion");
                check(pose.get("body_mount")==base.get("body_mount"),"guard rotated mount");
                if(t<8f)continue;
                if(held==null)held=pose;
                check(difference(held,pose)<1e-5f,"guard drift at "+state+" tick "+t);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        Path dir=args.length==0?Path.of("src/main/resources/assets/xgeneration/animations/angel"):Path.of(args[0]);
        try(var r=Files.newBufferedReader(dir.resolve("angel_wings.animation.json"))){baseClips=AngelWingSampler.read(r);}
        try(var r=Files.newBufferedReader(dir.resolve("angel_attacks.animation.json"))){
            combatClips=AngelWingCombatOverlay.read(r,baseClips.sampleClip("idle_folded",0));
        }
        try(var r=Files.newBufferedReader(dir.resolve("angel_charge.animation.json"))){
            combatClips=AngelWingCombatOverlay.withCharge(combatClips,r);
        }
        for(int held:new int[]{1,12,24,40}){
            var original=new AngelWingSampler(baseClips);var display=new AngelWingSampler(baseClips);
            var attack=new AngelWingCombatOverlay(combatClips);
            Map<String,Quaternionf> capture=null;
            for(int i=0;i<=4*(held+13);i++){
                float t=i*.25f;Cue c=t<held?Cue.DASH_CHARGE:t<held+4?Cue.DIVE_READY:t<held+12?Cue.DIVE_IMPACT:Cue.NONE;
                float age=c==Cue.DASH_CHARGE?t:c==Cue.DIVE_READY?t-held:Math.max(0,t-held-4);
                var f=signal(FlightState.POWERED,t);var base=display.sample(f,t);var reference=original.sample(f,t);
                var pose=attack.apply(base,c,age,t,false,c.ordinal());
                check(exact(base,reference),"charge locomotion mutation at "+t);
                if(t==held&&capture!=null)check(difference(pose,capture)<.008,"snap on release of "+held+" tick charge");
                if(t==held+4&&capture!=null)check(difference(pose,capture)<.008,"snap on charge hit");
                if(c==Cue.NONE||c==Cue.DIVE_IMPACT&&age>=7)check(pose==base,"charge pose left residual after impact");
                capture=pose;
            }
        }
        heldBuffet(Cue.BUFFET_GROUND);heldBuffet(Cue.BUFFET_AIR);sustainedDive();missedCooldownBetweenRenderPasses();heavySlash();wingGuard();
        System.out.println("PASS 7 ground+7 air alternating buffets, heavy slash, 6 dive entries (3 hits/3 misses), release, bit-identical base locomotion and offscreen same-age re-entry");
    }
}
