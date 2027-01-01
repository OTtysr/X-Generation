package dev.xgeneration.motion;

import static dev.xgeneration.motion.MotionMixer.*;

/** Render-age driver. Inputs are sampled from the caller, never written to gameplay. */
public final class MotionTrack {
    private record Swap(boolean left,int region,double seconds) {}
    private MotionMixer mixer=new MotionMixer();
    private Input input;
    private double last=Double.NaN, remaining;
    private Swap pending;

    public MotionMixer mixer() { return mixer; }

    public void update(Input next) {
        if(input!=null) {
            if(input.air()>.1 && next.air()<=.1) mixer.land(input.air());
            if(input.right()<.95 && next.right()>=.95) mixer.play(Clip.CHECK,false);
            else if(input.left()<.95 && next.left()>=.95) mixer.play(Clip.CHECK,true);
        }
        input=next;
    }

    /** Coalesce a second selection during stow. Reject a switch during an attack lock. */
    public boolean swap(boolean fromLeft,int from,boolean toLeft,int to,double stow,double draw) {
        if(to<0 || to>2 || !(draw>0) || !Double.isFinite(draw))
            throw new IllegalArgumentException("draw");
        if(pending==null) {
            if(!mixer.reach(true,fromLeft,from,stow)) return false;
            remaining=stow;
        }
        pending=new Swap(toLeft,to,draw);
        return true;
    }

    public Pose sample(double ageTicks) {
        if(input==null || !Double.isFinite(ageTicks)) return null;
        if(Double.isNaN(last)) last=ageTicks;
        double dt=Math.max(0,(ageTicks-last)/20);
        last=Math.max(last,ageTicks);
        if(pending!=null) {
            if(!mixer.stowing()) pending=null;
            else if(dt>=remaining) {
                mixer.advance(remaining,input);
                dt-=remaining;
                mixer.reach(false,pending.left,pending.region,pending.seconds);
                pending=null;
            } else remaining-=dt;
        }
        return mixer.advance(dt,input);
    }
}
