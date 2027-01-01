package dev.xgeneration.motion;

import static java.lang.Math.*;

/** One client-side mixer per actor. Time in seconds, angles in radians, right side positive. */
public final class MotionMixer {
    public enum Clip {
        LOOK(1.6,1), SHRUG(.85,1), CHECK(.8,1), SELECT(.32,2),
        DRAW(.28,3), STOW(.42,3), LIGHT(.38,4), HEAVY(.76,4), THROW(.95,4), HIT(.34,5);
        final double duration;
        final int priority;
        Clip(double duration, int priority) { this.duration=duration; this.priority=priority; }
    }
    public enum Grip {
        FREE(0,0,0), SINGLE(1.1,0,.13), DOUBLE(1.22,1.08,.12),
        PISTOL(1.18,0,.23), SMG(1.05,.92,.10), SHOTGUN(1.19,1.32,.33), ROTARY(.92,.87,.07);
        final double main, support, kick;
        Grip(double main,double support,double kick) { this.main=main; this.support=support; this.kick=kick; }
    }
    /** speed, crouch, air, menu and usable limb fractions in [0,1], turn in [-1,1]. */
    public record Input(double speed,double turn,double crouch,double air,double menu,
                        double right,double left,Grip grip,boolean leftHanded) {}
    public record Pose(double nod,double look,double lean,double twist,double roll,
                       double rightPitch,double rightYaw,double rightRoll,
                       double leftPitch,double leftYaw,double leftRoll,double stride) {}
    private final double[] pose=new double[12], target=new double[12];
    private Clip active;
    private int side, region;
    private double brake, bank, hitFront, recovery;
    private double elapsed, duration, speed, impact, recoil, clock;

    boolean stowing() { return active==Clip.STOW; }
    public boolean play(Clip clip, boolean left) {
        return start(clip,left,0,clip.duration);
    }
    /** Caller owns slot mapping and equipment timing. Region 0 shoulder, 1 waist, 2 thigh. */
    public boolean reach(boolean stow,boolean left,int region,double seconds) {
        if(region<0 || region>2 || !(seconds>0) || !Double.isFinite(seconds))
            throw new IllegalArgumentException("reach");
        return start(stow ? Clip.STOW : Clip.DRAW,left,region,seconds);
    }
    private boolean start(Clip next,boolean left,int region,double seconds) {
        if(active!=null && next!=Clip.HIT && (next.priority<active.priority && elapsed<duration*.82 ||
                next.priority==active.priority && elapsed<duration*.58)) return false;
        if(next==Clip.HIT) hitFront=0;
        active=next;
        elapsed=0;
        duration=seconds;
        side=left ? -1 : 1;
        this.region=region;
        return true;
    }
    /** Local hit direction, positive forward, left flag controls lateral sign. */
    public void hit(boolean left,double forward) {
        play(Clip.HIT,left);
        hitFront=max(-1,min(1,forward));
    }
    public void land(double strength) { impact=max(impact,unit(strength)); }
    public void fire() { recoil=min(1.4,recoil+1); }
    private static double unit(double x) { return max(0,min(1,x)); }
    private static double smooth(double x) { x=unit(x); return x*x*(3-2*x); }

    public Pose advance(double seconds,Input input) {
        if(!Double.isFinite(seconds) || seconds<0) throw new IllegalArgumentException("time");
        // Bound catch-up after being off screen. Each substep samples the attack and release.
        for(double remaining=min(seconds,2);remaining>0;) {
            double dt=min(remaining,1.0/120);
            step(dt,input);
            remaining-=dt;
        }
        return new Pose(pose[0],pose[1],pose[2],pose[3],pose[4],pose[5],pose[6],
                        pose[7],pose[8],pose[9],pose[10],pose[11]);
    }
    private void step(double dt,Input i) {
        clock+=dt;
        brake=max(brake*exp(-8*dt),speed-i.speed);
        bank+=(i.turn*speed-bank)*(1-exp(-12*dt));
        recovery*=exp(-7*dt);
        speed+=(i.speed-speed)*(1-exp(-9*dt));
        double idle=(1-speed)*(1-i.air), breath=sin(clock*2.1)*idle;
        double[] t=target;
        t[0]=-.018*breath+.12*impact;
        t[1]=0;
        t[2]=.026*breath+.17*(i.speed-speed)+.09*speed+.07*i.crouch+.25*impact;
        t[2]-=.15*brake;
        t[2]-=.09*recovery;
        t[3]=.23*bank;
        t[4]=.034*sin(clock*1.24)*idle+.19*bank;
        t[11]=.34*i.air+.08*i.crouch+.16*brake;
        for(int s=-1;s<=1;s+=2) {
            boolean main=(s<0)==i.leftHanded;
            int a=s>0 ? 5 : 8;
            double grip=main ? i.grip.main : i.grip.support;
            // 左手持 Uzi（右利手玩家副手持枪）时枪身会横挡脸：主臂与支撑臂略降，让枪落在胸口。
            if(i.leftHanded && i.grip==Grip.SMG) grip*=main ? .64 : .68;
            t[a]=-grip-.025*breath-.24*i.air-(grip>0 ? recoil*i.grip.kick : 0);
            t[a+1]=grip>0 ? -s*(main ? .12 : i.grip==Grip.SMG ? .28 : .55) : 0;
            t[a+2]=s*(.06+.03*breath+.16*i.air+.15*brake);
            if(grip==0) t[a]+=.27*brake-.18*s*bank;
            t[a]+=(-1.05-t[a])*i.menu;
            t[a+1]+=s*.28*i.menu;
        }
        if(active!=null) {
            elapsed+=dt;
            double u=unit(elapsed/duration);
            double w=smooth(u/.22)*smooth((1-u)/.29);
            if(active.priority==1) w*=idle*(1-i.menu);
            action(t,u,w);
            if(u>=1) active=null;
        }
        for(int a=5;a<=8;a+=3) {
            double health=unit(a==5 ? i.right : i.left);
            t[a]=health*t[a]-.62*health*(1-health);
            t[a+1]*=health;
            t[a+2]*=health;
        }
        for(int k=0;k<t.length;k++) {
            boolean arm=k>=5 && k<=10;
            double delta=(t[k]-pose[k])*(1-exp(-dt*(arm ? 26 : 17)));
            double limit=dt*(arm ? 13 : 7);
            pose[k]+=max(-limit,min(limit,delta));
        }
        recoil*=exp(-15*dt);
        impact*=exp(-9*dt);
    }
    private void action(double[] t,double u,double w) {
        int a=side>0 ? 5 : 8, b=13-a;
        double sweep=smooth((u-.32)/.32);
        switch(active) {
            case LOOK -> t[1]+=.65*side*w;
            case SHRUG -> { t[0]-=.19*w; t[7]+=.68*w; t[10]-=.68*w; }
            case CHECK -> { t[0]+=.3*w; t[a]-=w; t[a+2]+=side*.32*sin(4*PI*u)*w; }
            case SELECT -> t[a]-=.36*w;
            case DRAW, STOW -> {
                double p=active==Clip.DRAW ? u : 1-u;
                double pitch=region==0 ? -2.36 : region==1 ? .63 : .06;
                t[a]+=w*(pitch+(-1.1-pitch)*smooth((p-.4)/.48)-t[a]);
                t[a+1]+=w*(side*(region==0 ? .68 : .23)-t[a+1]);
                t[a+2]+=side*w*(region==0 ? .28+.13*sin(PI*p) : .18+.45*sin(PI*p));
                t[b+2]-=side*.25*w;
                t[3]+=side*.22*w;
            }
            case LIGHT, HEAVY -> {
                boolean heavy=active==Clip.HEAVY;
                t[3]+=side*w*(.44-.92*sweep);
                t[a]+=w*((heavy ? -2.6 : -1.85)+1.18*sweep-t[a]);
                t[a+1]+=side*w*(.75-1.65*sweep);
                if(heavy) { t[b]+=w*(-2.2+1.2*sweep-t[b]); t[2]+=.25*w*sweep; }
            }
            case THROW -> {
                t[b]-=1.2*w*(1-sweep);
                t[b+1]+=side*.72*w*(1-sweep);
                t[a]+=w*(-1.1-1.6*smooth((u-.22)/.22)+2*smooth((u-.49)/.22)-t[a]);
                t[3]+=side*w*(.37-.8*sweep);
            }
            case HIT -> {
                double lateral=side*(1-abs(hitFront));
                t[4]+=lateral*.29*w;
                t[3]-=lateral*.32*w;
                t[2]-=.32*hitFront*w;
                t[0]-=.22*w;
                if(u<.5) recovery=hitFront*w;
                if(u>.55) t[2]+=.12*hitFront*sin(PI*(u-.55)/.45);
            }
        }
    }
}
