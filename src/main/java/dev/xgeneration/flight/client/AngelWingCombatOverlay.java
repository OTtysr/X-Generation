package dev.xgeneration.flight.client;

import com.google.gson.*;
import dev.xgeneration.angel.AngelCombat.Cue;
import org.joml.Quaternionf;

import java.io.Reader;
import java.util.*;

/**
 * White Angel's transient combat pose, in the same local bone basis as the authored wings.
 * It consumes the server's cue and the mesh renderer's already-evaluated locomotion pose.
 * It never advances an attack clock, changes a flight snapshot or rotates the player/camera.
 */
public final class AngelWingCombatOverlay {
    private static final float D2R=(float)(Math.PI/180), HZ=40;
    private enum ClipId {
        WING_SLASH_LEFT_GROUND, WING_SLASH_LEFT_AIR, WING_SLASH_RIGHT_GROUND, WING_SLASH_RIGHT_AIR,
        WING_HEAVY, WING_GUARD, DIVE_READY, DIVE_IMPACT, CHARGE_DRAW, CHARGE_HOLD, CHARGE_RELEASE;
        final String key=name().toLowerCase(Locale.ROOT);
    }
    /** Which authored wing bones this clip is permitted to drive. */
    private enum WingMask { BOTH, LEFT, RIGHT; boolean includes(String bone,boolean left){return this==BOTH||left==(this==LEFT);} }
    private static final class Clip {
        final Quaternionf[][] keys; final float length;
        Clip(Quaternionf[][] keys,float length){this.keys=keys;this.length=length;}
        void get(int b,float sec,Quaternionf into){
            Quaternionf[] f=keys[b];
            float t=Math.max(0,Math.min(f.length-1,sec*HZ)); int i=(int)t;
            into.set(f[i]); if(i+1<f.length && t>i) into.slerp(f[i+1],t-i);
        }
    }
    public static final class Library {
        private final String[] names;
        private final EnumMap<ClipId,Clip> clips;
        private final Quaternionf foldedInner;
        private Library(String[] n,EnumMap<ClipId,Clip> c,Quaternionf foldedInner){
            this.names=n;this.clips=c;this.foldedInner=new Quaternionf(foldedInner);
        }
    }

    /** Optional combat resource; a missing/malformed pack must never disable the underlying wings. */
    public static Library read(Reader reader,Map<String,Quaternionf> foldedBase) {
        JsonObject animations=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("animations");
        String[] names=foldedBase.keySet().stream().filter(n->!n.equals("body_mount")).toArray(String[]::new);
        if(names.length!=34||foldedBase.get("left_inner")==null) throw new JsonParseException("Wrong base wing rig");
        EnumMap<ClipId,Clip> clips=new EnumMap<>(ClipId.class);
        decode(animations,names,clips,new ClipId[]{ClipId.WING_SLASH_LEFT_GROUND,ClipId.WING_SLASH_LEFT_AIR,
                ClipId.WING_SLASH_RIGHT_GROUND,ClipId.WING_SLASH_RIGHT_AIR,ClipId.WING_HEAVY,ClipId.WING_GUARD,ClipId.DIVE_READY,ClipId.DIVE_IMPACT});
        return new Library(names,clips,foldedBase.get("left_inner"));
    }
    public static Library withCharge(Library attacks,Reader reader){
        var clips=new EnumMap<>(attacks.clips);
        var animations=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonObject("animations");
        decode(animations,attacks.names,clips,new ClipId[]{ClipId.CHARGE_DRAW,ClipId.CHARGE_HOLD,ClipId.CHARGE_RELEASE});
        return new Library(attacks.names,clips,attacks.foldedInner);
    }
    private static void decode(JsonObject animations,String[] names,EnumMap<ClipId,Clip> clips,ClipId[] requested){
        for(ClipId c:requested){
            JsonObject data=animations.getAsJsonObject(c.key);
            if(data==null) throw new JsonParseException("Missing combat clip "+c.key);
            float length=data.get("animation_length").getAsFloat();
            if(!Float.isFinite(length)||length<=0||length>8||Math.abs(length*HZ-Math.round(length*HZ))>.001f)
                throw new JsonParseException("Invalid combat clip length: "+c.key);
            int count=1+Math.round(length*HZ);
            JsonObject bones=data.getAsJsonObject("bones");
            if(bones==null || bones.size()!=names.length)throw new JsonParseException("Wrong movable combat bone count: "+c.key);
            Quaternionf[][] keys=new Quaternionf[names.length][count];
            for(int b=0;b<names.length;b++){
                JsonObject node=bones.getAsJsonObject(names[b]);
                if(node==null)throw new JsonParseException("Missing combat bone "+names[b]);
                JsonObject track=node.getAsJsonObject("rotation");
                for(var e:track.entrySet()){
                    float frame=Float.parseFloat(e.getKey())*HZ; int k=Math.round(frame);
                    if(!Float.isFinite(frame)||k<0||k>=count||Math.abs(frame-k)>.001f||keys[b][k]!=null)
                        throw new JsonParseException("Off-grid or duplicate combat key "+c.key+"/"+names[b]);
                    JsonArray v=e.getValue().getAsJsonArray();
                    if(v.size()!=3)throw new JsonParseException("Combat rotation needs XYZ");
                    float x=v.get(0).getAsFloat(),y=v.get(1).getAsFloat(),z=v.get(2).getAsFloat();
                    if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))throw new JsonParseException("Non-finite attack pose");
                    keys[b][k]=new Quaternionf().rotationZYX(z*D2R,-y*D2R,-x*D2R);
                }
                for(Quaternionf q:keys[b])if(q==null)throw new JsonParseException("Missing 40 Hz key in "+c.key);
            }
            clips.put(c,new Clip(keys,length));
        }
    }

    private final Library lib;
    private Cue previous=Cue.NONE;
    private long previousSequence;
    private float lastActorAge=Float.NEGATIVE_INFINITY,lastCueAge;
    private Map<String,Quaternionf> lastBase, lastResult;
    // Local delta at a switch, NOT a frozen world pose: keep locomotion moving underneath.
    private Quaternionf[] entryDelta, touchdownDelta;
    private boolean wasGrounded;
    /** Light strikes alternate left, then right, one accepted sequence each. */
    private boolean nextStrikeRight,lastStrikeRight;
    private long lastStrikeSerial=Long.MIN_VALUE;
    private float touchdownAge=Float.NEGATIVE_INFINITY;

    public AngelWingCombatOverlay(Library library){this.lib=Objects.requireNonNull(library);}

    /** Age units are game ticks. Returned quaternions are read-only just like the original rig. */
    public Map<String,Quaternionf> apply(Map<String,Quaternionf> base,Cue cue,float attackAge,
                                           float actorAge,boolean onGround) {
        // Standalone callers can supply only these two clocks; their difference is the
        // action start in entity ticks. The runtime overload accepts the server's exact ID.
        return apply(base,cue,attackAge,actorAge,onGround,Math.round(actorAge-attackAge));
    }

    public Map<String,Quaternionf> apply(Map<String,Quaternionf> base,Cue cue,float attackAge,
                                          float actorAge,boolean onGround,long sequence) {
        if(cue==null||cue==Cue.NONE||!Float.isFinite(attackAge)||!Float.isFinite(actorAge)||attackAge<0||base.isEmpty()){
            previous=Cue.NONE;lastBase=lastResult=null;entryDelta=touchdownDelta=null;
            return base;
        }
        if(previous==cue && previousSequence==sequence && lastBase==base && actorAge==lastActorAge && attackAge==lastCueAge
                && onGround==wasGrounded) return lastResult;
        boolean changed=previous!=cue || previousSequence!=sequence || attackAge+.75f<lastCueAge || actorAge<lastActorAge;
        boolean isStrike=cue==Cue.BUFFET_GROUND||cue==Cue.BUFFET_AIR;
        if(isStrike && sequence!=lastStrikeSerial){
            lastStrikeRight=nextStrikeRight;
            nextStrikeRight=!nextStrikeRight;
            lastStrikeSerial=sequence;
        }
        boolean rightStrike=lastStrikeRight;
        boolean recent=actorAge>=lastActorAge && actorAge-lastActorAge<=3.5f;
        if(changed){
            entryDelta=recent && (((cue==Cue.DIVE_RECOVER||cue==Cue.DIVE_IMPACT) && previous==Cue.DIVE_READY)
                    || cue==Cue.DIVE_READY && previous==Cue.DASH_CHARGE) ? capture() : null;
            touchdownDelta=null;touchdownAge=Float.NEGATIVE_INFINITY;
        } else if(cue==Cue.BUFFET_AIR && onGround && !wasGrounded){
            // Never replay the air downstroke through the floor. Preserve the current recoil
            // briefly and let the untouched authored landing/takeoff carry the bird from here.
            touchdownDelta=recent?capture():null;touchdownAge=actorAge;
        }
        Map<String,Quaternionf> result;
        if(cue==Cue.DIVE_RECOVER)
            result=carry(base,entryDelta,1-ease(attackAge/6));
        else if(cue==Cue.BUFFET_AIR && (onGround||touchdownDelta!=null))
            result=carry(base,touchdownDelta,1-ease((actorAge-touchdownAge)/2f));
        else {
            ClipId id; float w; float t=attackAge*.05f, pre=0;
            switch(cue) {
                case BUFFET_GROUND,BUFFET_AIR -> {
                    boolean g=cue==Cue.BUFFET_GROUND;
                    id=g?(rightStrike?ClipId.WING_SLASH_RIGHT_GROUND:ClipId.WING_SLASH_LEFT_GROUND)
                         :(rightStrike?ClipId.WING_SLASH_RIGHT_AIR:ClipId.WING_SLASH_LEFT_AIR);
                    // Total server recovery is 12 ticks; the animation is already finished at tick 9.
                    // Each accepted strike alternates the side; the other wing keeps its locomotion pose.
                    w=ease(attackAge/1.85f)*(1-ease((attackAge-5.5f)/3.5f))*(g?.98f:.90f);
                }
                case HEAVY_SLASH -> {
                    // Full 1.0s two-wing sweep: windup -> impact around tick 10-11 -> smooth fold recovery.
                    id=ClipId.WING_HEAVY;
                    t=attackAge*.05f;
                    w=ease(attackAge/2.5f)*(1-ease((attackAge-18f)/4f))*.96f;
                }
                case DASH_CHARGE -> {
                    if(lib.clips.containsKey(ClipId.CHARGE_DRAW)){
                        // Keep the locomotion wingbeat visible beneath a tenser sweep/raise posture, plus a
                        // quick charge flutter so right-click hold still flaps but reads unlike normal flight.
                        float flutter=.5f+.5f*(float)Math.sin(attackAge*.70f);
                        if(attackAge<24f){
                            id=ClipId.CHARGE_DRAW;
                            w=(.34f+.16f*flutter)*ease(attackAge/4f);
                        }else{
                            id=ClipId.CHARGE_HOLD;
                            t=((attackAge-24f)*.05f)%lib.clips.get(id).length;
                            w=.30f+.18f*flutter;
                        }
                    }else{
                        id=ClipId.DIVE_READY;
                        w=.90f*ease(attackAge/3f);
                    }
                }
                case DIVE_READY -> {
                    if(lib.clips.containsKey(ClipId.CHARGE_RELEASE)){
                        id=ClipId.CHARGE_RELEASE;
                        float into=ease(attackAge/2f);
                        pre=1-into;w=into*.92f;
                    }else{id=ClipId.DIVE_READY;w=ease(attackAge/4f)*.84f;}
                    if(onGround)w*=openAmount(base);
                }
                case DIVE_IMPACT -> {
                    id=ClipId.DIVE_IMPACT;
                    // .10s corresponds to the authored impact fan, and the clip ends at .35s.
                    float into=ease(attackAge/2f);
                    w=into*(1-ease((attackAge-4f)/3f))*.94f;
                    if(onGround)w*=openAmount(base);
                    pre=1-into;
                }
                case WING_GUARD -> {
                    id=ClipId.WING_GUARD;
                    t=Math.min(attackAge*.05f,lib.clips.get(id).length);
                    // Lock both leading edges together once the entry blend ends, even during a downstroke.
                    w=ease(attackAge/3f);
                }
                default -> {id=null;w=0;}
            }
            Map<String,Quaternionf> active=pre>0?carry(base,entryDelta,pre):base;
            result=w>0 && id!=null?mix(active,lib.clips.get(id),t,w,maskFor(id)):active;
        }
        previous=cue;previousSequence=sequence;lastActorAge=actorAge;lastCueAge=attackAge;wasGrounded=onGround;
        lastBase=base;lastResult=result;return result;
    }
    private float openAmount(Map<String,Quaternionf> base){
        Quaternionf elbow=base.get("left_inner");
        if(elbow==null)return 0;
        return ease((.99f-Math.abs(elbow.dot(lib.foldedInner)))/.24f);
    }
    private Quaternionf[] capture(){
        if(lastBase==null || lastResult==null || lastBase==lastResult)return null;
        Quaternionf[] all=new Quaternionf[lib.names.length];Quaternionf inv=new Quaternionf();
        for(int i=0;i<all.length;i++){
            String n=lib.names[i];
            all[i]=new Quaternionf(lastResult.get(n)).mul(inv.set(lastBase.get(n)).conjugate()).normalize();
        }
        return all;
    }
    private Map<String,Quaternionf> carry(Map<String,Quaternionf> base,Quaternionf[] deltas,float w){
        if(deltas==null||w<=0)return base;
        var out=new LinkedHashMap<>(base); // "body_mount" is intentionally never touched
        for(int i=0;i<deltas.length;i++){
            String n=lib.names[i];out.put(n,new Quaternionf().slerp(deltas[i],w).mul(base.get(n)).normalize());
        }
        return Collections.unmodifiableMap(out);
    }
    private Map<String,Quaternionf> mix(Map<String,Quaternionf> base,Clip c,float sec,float w){
        return mix(base,c,sec,w,WingMask.BOTH);
    }
    private Map<String,Quaternionf> mix(Map<String,Quaternionf> base,Clip c,float sec,float w,WingMask mask){
        var out=new LinkedHashMap<>(base);Quaternionf target=new Quaternionf();
        for(int i=0;i<lib.names.length;i++){
            String n=lib.names[i];
            if(!mask.includes(n,n.startsWith("left_")))continue;
            c.get(i,Math.min(sec,c.length),target);
            out.put(n,new Quaternionf(base.get(n)).slerp(target,w).normalize());
        }
        return Collections.unmodifiableMap(out);
    }
    private static WingMask maskFor(ClipId id){
        return switch(id){
            case WING_SLASH_LEFT_GROUND,WING_SLASH_LEFT_AIR -> WingMask.LEFT;
            case WING_SLASH_RIGHT_GROUND,WING_SLASH_RIGHT_AIR -> WingMask.RIGHT;
            default -> WingMask.BOTH;
        };
    }
    private static float ease(float v){float x=Math.max(0,Math.min(1,v));return x*x*(3-2*x);}
}
