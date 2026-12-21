package dev.xgeneration.storm;

import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Vec3f;
import net.minecraft.util.Mth;

/** Pose-only continuity shared by stationary and moving fan casts of the reverse vortex. */
final class StormVortexGesture {
    static final int IDLE=-1;
    private static final int GATHER=0, HOLD=1, PUSH=2, CANCEL=3;
    private static final int GATHER_TICKS=8, PUSH_TICKS=4, RECOIL_TICKS=3, RECOVER_TICKS=10, CANCEL_TICKS=6;
    private static final Arm REST=new Arm(0,0,0,0);
    private static final Frame NONE=new Frame(REST,REST,0);
    private static final Frame GATHERED=new Frame(arm(-81,20,15,-.40f),arm(-79,-20,-15,-.43f),1);
    private static final Frame LAUNCHED=new Frame(arm(-101,6,8,-.055f),arm(-99,-6,-8,-.065f),1);
    private static final Frame RECOILED=new Frame(arm(-90,12,11,-.17f),arm(-88,-12,-11,-.18f),1);
    private Frame previous=NONE, current=NONE, from=NONE;
    private int phase=IDLE, age;

    private record Arm(float pitch,float yaw,float roll,float elbow) {
        Arm mix(Arm to,float t) {
            return new Arm(Mth.lerp(t,pitch,to.pitch),Mth.lerp(t,yaw,to.yaw),
                    Mth.lerp(t,roll,to.roll),Mth.lerp(t,elbow,to.elbow));
        }
        Arm breathe(float pitchOffset,float rollOffset) {
            return new Arm(pitch+pitchOffset,yaw,roll+rollOffset,elbow+pitchOffset*.76f);
        }
    }

    private record Frame(Arm right,Arm left,float weight) {
        Frame mix(Frame to,float t) {
            return new Frame(right.mix(to.right,t),left.mix(to.left,t),Mth.lerp(t,weight,to.weight));
        }
        Frame weight(float w) { return new Frame(right,left,w); }
    }

    private static Arm arm(float pitch,float yaw,float roll,float elbow) {
        return new Arm(pitch*Mth.DEG_TO_RAD,yaw*Mth.DEG_TO_RAD,roll*Mth.DEG_TO_RAD,elbow);
    }

    int animationPhase() { return phase==IDLE && active() ? CANCEL : phase; }
    boolean active() { return phase!=IDLE || current.weight>0 || previous.weight>0; }

    boolean receive(int cue) {
        switch (cue) {
            case GATHER -> {
                if (phase==GATHER || phase==HOLD) return false;
                enter(GATHER);
            }
            case HOLD -> {
                if (phase!=IDLE) return false;
                // Late tracking can join from whatever vanilla gesture is already on screen.
                enter(GATHER);
            }
            case PUSH -> {
                if (phase==PUSH) return false;
                enter(PUSH);
            }
            case CANCEL -> {
                return cancel();
            }
            default -> { return false; }
        }
        return true;
    }

    boolean cancel() {
        if (phase==IDLE || phase==CANCEL) return false;
        enter(CANCEL);
        return true;
    }

    private void enter(int next) {
        // Don't overwrite either interpolation endpoint when a network cue arrives between ticks.
        // The very same sampled pose becomes the new transition start on the next model tick.
        from=current;
        phase=next;
        age=0;
    }

    void tick() {
        previous=current;
        if (phase==IDLE) {
            current=NONE;
            return;
        }
        age++;
        if (phase==GATHER) {
            current=from.mix(GATHERED,ease(age/(float)GATHER_TICKS));
            if (age>=GATHER_TICKS) enter(HOLD);
        } else if (phase==HOLD) {
            // Smooth periodic motion with zero derivative at both joins. Heartbeats never reset it.
            float breath=(1f-Mth.cos((age%32)*(2f*Mth.PI/32f)))*.5f;
            current=new Frame(GATHERED.right.breathe(-.028f*breath,.020f*breath),
                    GATHERED.left.breathe(.019f*breath,-.017f*breath),1);
        } else if (phase==PUSH) {
            if (age<=PUSH_TICKS) {
                current=from.mix(LAUNCHED,ease(age/(float)PUSH_TICKS));
            } else if (age<=PUSH_TICKS+RECOIL_TICKS) {
                current=LAUNCHED.mix(RECOILED,ease((age-PUSH_TICKS)/(float)RECOIL_TICKS));
            } else {
                int recovering=age-PUSH_TICKS-RECOIL_TICKS;
                // Fade into the live base: a moving player doesn't need to pass through a fake bind pose.
                current=RECOILED.weight(1-ease(recovering/(float)RECOVER_TICKS));
                if (recovering>=RECOVER_TICKS) phase=IDLE;
            }
        } else {
            current=from.weight(from.weight*(1-ease(age/(float)CANCEL_TICKS)));
            if (age>=CANCEL_TICKS) phase=IDLE;
        }
    }

    Vec3f transform(boolean left,TransformType type,float delta,Vec3f base) {
        if (!active()) return base;
        float t=Mth.clamp(delta,0f,1f);
        float w=Mth.lerp(t,previous.weight,current.weight);
        if (w<=0) return base;
        Arm from=left?previous.left:previous.right, to=left?current.left:current.right;
        Arm arm=from.mix(to,t);
        if (type==TransformType.ROTATION)
            return new Vec3f(Mth.rotLerp(w,base.getX()*Mth.RAD_TO_DEG,arm.pitch*Mth.RAD_TO_DEG)*Mth.DEG_TO_RAD,
                    Mth.rotLerp(w,base.getY()*Mth.RAD_TO_DEG,arm.yaw*Mth.RAD_TO_DEG)*Mth.DEG_TO_RAD,
                    Mth.rotLerp(w,base.getZ()*Mth.RAD_TO_DEG,arm.roll*Mth.RAD_TO_DEG)*Mth.DEG_TO_RAD);
        if (type==TransformType.BEND)
            return new Vec3f(Mth.lerp(w,base.getX(),0),Mth.lerp(w,base.getY(),arm.elbow),base.getZ());
        return base;
    }

    private static float ease(float x) {
        float t=Mth.clamp(x,0f,1f);
        return t*t*t*(t*(t*6f-15f)+10f);
    }
}
