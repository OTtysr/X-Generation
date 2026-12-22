package dev.xgeneration.flight.client;

import com.google.gson.*;
import dev.xgeneration.flight.FlightSnapshot;
import dev.xgeneration.flight.FlightState;
import org.joml.Quaternionf;

import java.io.Reader;
import java.util.*;

/**
 * Plays the artist's local rotations, not another simulation. One immutable library per
 * resource generation, one small playback cursor per actor. Times for clips are seconds;
 * actorAgeTicks is an absolute client age that runs even when the flight solver is idle.
 */
public final class AngelWingSampler {
    private static final int HZ = 40;
    private static final float RAD = (float)(Math.PI / 180.0);
    private enum Motion { IDLE_FOLDED, TAKEOFF, HOVER, POWERED_FLIGHT, CLIMB, GLIDE,
        SPRINT_FLIGHT, BANK_LEFT, BANK_RIGHT, DIVE, PULL_UP, BRAKE, STALL, LANDING, BURST;
        final String key = name().toLowerCase(Locale.ROOT);
    }
    private static final Motion[] MOTIONS = Motion.values();
    // body_mount has no track by design. The existing body renderer owns actor orientation.
    private static final List<String> BONES = names();
    private static List<String> names() {
        List<String> n = new ArrayList<>();
        for (String side : List.of("left_", "right_")) {
            for(String joint : List.of("shoulder", "inner", "outer", "fan")) n.add(side+joint);
            for(int i=0;i<7;i++) n.add(side+"primary_"+i);
            for(int i=0;i<5;i++) n.add(side+"secondary_"+i);
            n.add(side+"mantle");
        }
        return List.copyOf(n);
    }
    private static final class Clip {
        final float length;
        final Quaternionf[][] tracks;
        Clip(float length, Quaternionf[][] tracks) { this.length=length; this.tracks=tracks; }
        Quaternionf at(int bone, float seconds, Quaternionf out) {
            Quaternionf[] keys=tracks[bone];
            float f=clamp(seconds*HZ,0,keys.length-1);
            int i=(int)f;
            out.set(keys[i]);
            if (i+1<keys.length && f>i) out.slerp(keys[i+1],f-i);
            return out;
        }
    }
    public static final class Library {
        private final Clip[] clips;
        private Library(Clip[] clips) { this.clips=clips; }
        private Clip get(Motion m) { return clips[m.ordinal()]; }

        /** Exact local author pose, clamped to the clip including its final keyed frame. */
        public Map<String,Quaternionf> sampleClip(String name,float seconds) {
            Clip clip=get(Motion.valueOf(name.toUpperCase(Locale.ROOT)));
            if (!Float.isFinite(seconds)) throw new IllegalArgumentException("Non-finite sample time");
            Quaternionf[] pose=new Quaternionf[BONES.size()];
            for(int i=0;i<pose.length;i++) pose[i]=clip.at(i,seconds,new Quaternionf());
            return result(pose);
        }
    }

    /** Parse on resource reload; all 40 Hz tracks are resolved once, including the helper bones. */
    public static Library read(Reader reader) {
        JsonElement root=JsonParser.parseReader(reader);
        if(!root.isJsonObject() || !root.getAsJsonObject().has("animations"))
            throw new JsonParseException("Missing wing animations");
        JsonObject tracks=root.getAsJsonObject().getAsJsonObject("animations");
        Clip[] clips=new Clip[MOTIONS.length];
        for(Motion m:MOTIONS) {
            if(!tracks.has(m.key)) throw new JsonParseException("Missing clip "+m.key);
            JsonObject clip=tracks.getAsJsonObject(m.key);
            float len=clip.get("animation_length").getAsFloat();
            if(!Float.isFinite(len) || len<=0 || len>15 || Math.abs(len*HZ-Math.round(len*HZ))>.003f)
                throw new JsonParseException("Invalid wing duration: "+m.key);
            int frames=1+Math.round(len*HZ);
            Quaternionf[][] baked=new Quaternionf[BONES.size()][frames];
            JsonObject bones=clip.getAsJsonObject("bones");
            for(int i=0;i<BONES.size();i++) {
                String name=BONES.get(i);
                if(!bones.has(name)) throw new JsonParseException("Missing wing track "+m.key+"/"+name);
                JsonObject keys=bones.getAsJsonObject(name).getAsJsonObject("rotation");
                for(var entry:keys.entrySet()) {
                    float f=Float.parseFloat(entry.getKey())*HZ;
                    int k=Math.round(f);
                    if(!Float.isFinite(f)||k<0||k>=frames||Math.abs(f-k)>.003f||baked[i][k]!=null)
                        throw new JsonParseException("Off-grid/duplicate key "+m.key+"/"+name);
                    JsonArray v=entry.getValue().getAsJsonArray();
                    if(v.size()!=3) throw new JsonParseException("Expected XYZ: "+name);
                    float x=v.get(0).getAsFloat(),y=v.get(1).getAsFloat(),z=v.get(2).getAsFloat();
                    if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))
                        throw new JsonParseException("Non-finite wing angle: "+name);
                    // Source BB local degrees. Match the actual model basis, not vanilla ModelPart YXZ.
                    baked[i][k]=new Quaternionf().rotationZYX(z*RAD,-y*RAD,-x*RAD);
                }
                for(Quaternionf q:baked[i]) if(q==null) throw new JsonParseException("Missing 40 Hz key: "+m.key+"/"+name);
            }
            clips[m.ordinal()]=new Clip(len,baked);
        }
        return new Library(clips);
    }

    private final Library lib;
    private final float[] weights=new float[MOTIONS.length], goal=new float[MOTIONS.length];
    private FlightSnapshot last;
    private FlightState locomotion=FlightState.GLIDE;
    private float lastAge, idleOrigin, brakeOrigin, bank, divePeak;
    private float diveSeen=Float.NEGATIVE_INFINITY, burstOrigin=Float.NEGATIVE_INFINITY;
    private boolean pullConsumed;
    private Motion event;
    private float eventOrigin, eventOffset;
    private Quaternionf[] entry;
    private FlightSnapshot cachedSignal;
    private float cachedAge=Float.NaN;
    private Map<String,Quaternionf> cached;

    public AngelWingSampler(Library lib) { this.lib=Objects.requireNonNull(lib); }

    /** Lightweight tick route for off-screen actors. A pose is needed only at rare transition edges. */
    public void advance(FlightSnapshot s,float age) {
        Objects.requireNonNull(s);
        if(!Float.isFinite(age)) throw new IllegalArgumentException("Non-finite actor age");
        if(last==null) {
            last=s; lastAge=idleOrigin=brakeOrigin=age;
            locomotion=s.state()==FlightState.BURST ? FlightState.POWERED : s.state();
            goals(s); System.arraycopy(goal,0,weights,0,weights.length);
            bank=s.bankDeg()/51f;
            if(s.state()==FlightState.TAKEOFF) start(Motion.TAKEOFF,age,0,null);
            if(s.state()==FlightState.BURST) burstOrigin=age;
            if(s.state()==FlightState.DIVE) { diveSeen=age; divePeak=s.pitchDeg(); }
            return;
        }
        if(age<lastAge || age==lastAge && s.equals(last)) return;
        float dt=age-lastAge;
        FlightState prev=last.state(), next=s.state();
        boolean reverseFold=event==Motion.LANDING && next.isAirborne()
                || event==Motion.TAKEOFF && !next.isAirborne();
        Motion trigger=null;
        if(!prev.isAirborne() && next.isAirborne()) trigger=Motion.TAKEOFF;
        else if(prev.isAirborne() && !next.isAirborne()) trigger=Motion.LANDING;

        // A dive is armed by actual descending velocity; pitch can start recovering *before*
        // leaving DIVE. Cruise/stall flapping at a high angle must not restart the clip.
        if(next==FlightState.DIVE) {
            if(prev!=FlightState.DIVE) { divePeak=s.pitchDeg(); pullConsumed=false; }
            divePeak=Math.max(divePeak,s.pitchDeg()); diveSeen=age;
        }
        if(trigger==null && !pullConsumed && age-diveSeen<=8 && s.isFlying()
                && next!=FlightState.STALL && next!=FlightState.BRAKE && next!=FlightState.HOVER
                && divePeak-s.pitchDeg()>=9 && pathPitch(s)-s.pitchDeg()>=6 && s.speed()>.35f) {
            trigger=Motion.PULL_UP; pullConsumed=true;
        }
        if(!s.isFlying() || next==FlightState.STALL || next==FlightState.HOVER || next==FlightState.BRAKE)
            diveSeen=Float.NEGATIVE_INFINITY;
        if(trigger!=null) {
            Quaternionf[] old=evaluate(last,lastAge);
            float offset=trigger==Motion.LANDING && prev==FlightState.BRAKE ? .14f : 0f;
            if(reverseFold) offset=closest(lib.get(trigger),old);
            start(trigger,age,offset,old);
        }
        if(next==FlightState.BRAKE && prev!=next) brakeOrigin=age;
        if(next==FlightState.BURST && prev!=next) burstOrigin=age;
        if(next!=FlightState.BURST) locomotion=next; // overlay the running underlying wingbeat
        goals(s);
        float a = blendRate(dt,next==FlightState.STALL || prev==FlightState.STALL ? 1.55f : 1.0f);
        for(int i=0;i<weights.length;i++) weights[i]+=(goal[i]-weights[i])*a;
        bank+=(clamp(s.bankDeg()/51f,-1,1)-bank)*blendRate(dt,1.15f);
        if(event!=null && eventSeconds(age)>=lib.get(event).length) {
            if(event==Motion.LANDING) idleOrigin=eventOrigin+(lib.get(event).length-eventOffset)*20f;
            event=null; entry=null;
        }
        last=s; lastAge=age;
        cached=null;
    }
    private void start(Motion m,float age,float offset,Quaternionf[] old) {
        event=m; eventOrigin=age; eventOffset=offset; entry=old;
    }
    // Interrupted landing/takeoff: re-enter the opposite AUTHORED path near the current
    // folded pose, instead of drawing a direct chord from -186 degrees to an open wing.
    private static float closest(Clip clip,Quaternionf[] pose) {
        int[] primary={0,1,2,3,10,17,18,19,20,27};
        float best=Float.POSITIVE_INFINITY; int idx=0;
        for(int k=0;k<clip.tracks[0].length;k++) {
            float error=0;
            for(int b:primary) error+=1-Math.min(1,Math.abs(pose[b].dot(clip.tracks[b][k])));
            if(error<best){ best=error; idx=k; }
        }
        return (float)idx/HZ;
    }
    private float eventSeconds(float age) { return eventOffset+Math.max(0,age-eventOrigin)*.05f; }
    private static float pathPitch(FlightSnapshot s) {
        if(s.speed()<.001f) return 0;
        return (float)-Math.toDegrees(Math.asin(clamp(s.verticalSpeed()/s.speed(),-1,1)));
    }
    private void goals(FlightSnapshot s) {
        Arrays.fill(goal,0);
        switch(locomotion) {
            case GROUND -> goal[Motion.IDLE_FOLDED.ordinal()]=1;
            case HOVER -> { float h=.88f+.12f*unit(s.hoverBlend()); goal[Motion.HOVER.ordinal()]=h; goal[Motion.GLIDE.ordinal()]=1-h; }
            case BRAKE -> goal[Motion.BRAKE.ordinal()]=1;
            case STALL -> goal[Motion.STALL.ordinal()]=1;
            case DIVE -> { float w=.78f+.22f*unit(s.sweepBack());goal[Motion.DIVE.ordinal()]=w;goal[Motion.GLIDE.ordinal()]=1-w; }
            case POWERED, SPRINT, TAKEOFF, BURST -> {
                float driven=.86f+.14f*unit(s.flapPulse());
                float climb=smooth((s.verticalSpeed()-.06f)/.24f)*smooth((-s.pitchDeg()+8)/31f);
                float fast=locomotion==FlightState.SPRINT ? .80f+.20f*smooth((s.speed()-.45f)/.55f) : 0;
                goal[Motion.GLIDE.ordinal()]=1-driven;
                goal[Motion.SPRINT_FLIGHT.ordinal()]=driven*fast;
                goal[Motion.CLIMB.ordinal()]=driven*(1-fast)*climb;
                goal[Motion.POWERED_FLIGHT.ordinal()]=driven*(1-fast)*(1-climb);
            }
            default -> goal[Motion.GLIDE.ordinal()]=1;
        }
    }

    /** Returned map and its quaternions are read-only to renderers. No timer is advanced per draw. */
    public Map<String,Quaternionf> sample(FlightSnapshot s,float actorAgeTicks) {
        advance(s,actorAgeTicks);
        if(actorAgeTicks<lastAge){s=last; actorAgeTicks=lastAge;}
        if(cached!=null && cachedAge==actorAgeTicks && s.equals(cachedSignal)) return cached;
        cached=result(evaluate(s,actorAgeTicks)); cachedAge=actorAgeTicks; cachedSignal=s;
        return cached;
    }
    private static Map<String,Quaternionf> result(Quaternionf[] pose) {
        Map<String,Quaternionf> map=new LinkedHashMap<>(48);
        map.put("body_mount",new Quaternionf());
        for(int i=0;i<pose.length;i++) map.put(BONES.get(i),pose[i]);
        return Collections.unmodifiableMap(map);
    }
    private Quaternionf[] evaluate(FlightSnapshot s,float age) {
        float phase=fract(s.flapPhase());
        float[] times=new float[MOTIONS.length];
        for(Motion m:MOTIONS) times[m.ordinal()]=phase*lib.get(m).length;
        times[Motion.IDLE_FOLDED.ordinal()]=fract((age-idleOrigin)*.05f/lib.get(Motion.IDLE_FOLDED).length)*lib.get(Motion.IDLE_FOLDED).length;
        times[Motion.BRAKE.ordinal()]=Math.max(0,(age-brakeOrigin)*.05f);

        Motion turn=bank<0 ? Motion.BANK_LEFT : Motion.BANK_RIGHT;
        // Vanilla rightArm is -X. The artist's geo names that same side "left".
        // Solver D/right has negative bank: depress the -X (geo-left) wing.
        float turnW=unit(Math.abs(bank))*unit(s.spread())*(1-.75f*unit(s.brakeBlend()));
        float burstSec=(age-burstOrigin)*.05f;
        float burstW=burstSec>=0 && burstSec<lib.get(Motion.BURST).length && s.isFlying()
                ? smooth((s.spread()-.40f)/.32f)*(1-smooth((Math.abs(bank)-.30f)/.54f))
                    *(1-weights[Motion.DIVE.ordinal()])*(1-unit(s.brakeBlend())) : 0;
        float eventT=event==null?0:eventSeconds(age);
        float intro=entry==null?1:smooth((age-eventOrigin)/2.1f);
        float exit=event==null || event==Motion.LANDING?0:smooth((eventT-(lib.get(event).length-.13f))/.13f);
        Quaternionf[] out=new Quaternionf[BONES.size()];
        Quaternionf q=new Quaternionf(),delta=new Quaternionf(),aux=new Quaternionf();
        for(int b=0;b<out.length;b++) {
            Quaternionf dst=new Quaternionf(); float total=0;
            for(Motion m:MOTIONS) {
                float w=weights[m.ordinal()];
                // Folded/open never crossfade directly: explicit authored transitions span them.
                if(m==Motion.IDLE_FOLDED && s.isFlying() || m!=Motion.IDLE_FOLDED && !s.isFlying()) continue;
                if(w<.0001f) continue;
                lib.get(m).at(b,times[m.ordinal()],q);
                if(total==0) dst.set(q); else dst.slerp(q,w/(total+w));
                total+=w;
            }
            if(total==0) (s.isFlying()?lib.get(Motion.GLIDE):lib.get(Motion.IDLE_FOLDED)).at(b,0,dst);
            if(s.isFlying() && turnW>.0001f) {
                lib.get(turn).at(b,times[turn.ordinal()],delta);
                lib.get(Motion.GLIDE).at(b,times[Motion.GLIDE.ordinal()],q).conjugate();
                delta.mul(q); aux.identity().slerp(delta,turnW); dst.premul(aux);
            }
            if(burstW>.0001f) {
                lib.get(Motion.BURST).at(b,burstSec,q);
                aux.identity().slerp(q,burstW); dst.premul(aux);
            }
            if(event!=null) {
                lib.get(event).at(b,eventT,q);
                if(entry!=null && intro<1) aux.set(entry[b]).slerp(q,intro); else aux.set(q);
                if(exit<1) dst.set(aux.slerp(dst,exit));
            }
            out[b]=dst.normalize();
        }
        return out;
    }
    private static float blendRate(float dt,float timeConstant) {return (float)(1-Math.exp(-Math.max(dt,0)/timeConstant));}
    private static float clamp(float x,float a,float b){ return Math.max(a,Math.min(b,x)); }
    private static float unit(float x){return clamp(x,0,1);}
    private static float smooth(float x){float t=unit(x);return t*t*(3-2*t);}
    private static float fract(float x){return x-(float)Math.floor(x);}
}
