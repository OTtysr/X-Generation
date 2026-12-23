package dev.xgeneration.magneto;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The server and the owning player's prediction run the same tick ramp; none of these functions move the hitbox. */
public final class MagnetoFlightKinematics {
    private MagnetoFlightKinematics() {}
    public static final int OFF=0, RISE=1, HOVER=2, DESCEND=3, GLIDE=4, BOOST=5;
    public static final int LIFE=400, HOVER_TICKS=30;
    public static int cost(boolean advanced){return advanced?2:3;}
    public static int cost(int rank){return rank>=3?1:cost(rank>=2);}
    // Idle level-two flight keeps holding altitude; the server still checks its input lease and reserve.
    static int releasedMode(boolean advanced,long releasedTicks){return advanced||releasedTicks<HOVER_TICKS?HOVER:DESCEND;}
    static double approach(double v,double goal,double step){return v<goal?Math.min(v+step,goal):Math.max(v-step,goal);}
    public static Vec3 step(Vec3 previousCommanded,float yaw,int mask,int mode,boolean advanced){
        return step(previousCommanded,yaw,mask,mode,advanced?2:1);
    }
    /** Rank is assigned by the server and then mirrored by client prediction. */
    public static Vec3 step(Vec3 previousCommanded,float yaw,int mask,int mode,int rank){
        boolean advanced=rank>=2,mastered=rank>=3;
        if(mode==OFF||mode==BOOST)return previousCommanded;
        double angle=Math.toRadians(yaw),side=((mask&32)!=0?1:0)-((mask&16)!=0?1:0);
        double front=((mask&4)!=0?1:0)-((mask&8)!=0?1:0),length=Math.hypot(front,side);
        double speed=mastered?.44:advanced?.34:.21;
        if(mode==GLIDE || length==0){front=side=0;}else{front=front/length*speed;side=side/length*speed;}
        // Minecraft yaw zero faces +Z; a right step points toward -X.
        double x=-Math.sin(angle)*front-Math.cos(angle)*side,z=Math.cos(angle)*front-Math.sin(angle)*side;
        // Keep a little momentum on entry or after a native sprint handoff, without adding speed each frame.
        double limit=mastered?1.65:1;
        double px=Mth.clamp(previousCommanded.x,-limit,limit),pz=Mth.clamp(previousCommanded.z,-limit,limit);
        if(mastered){
            // The native sprint handoff can carry 1.6 blocks/tick. Preserve the heading and
            // decelerate the entire horizontal vector rather than clipping it to the old speed.
            double magnitude=Math.hypot(px,pz);
            if(magnitude>limit){px*=limit/magnitude;pz*=limit/magnitude;}
        }
        double dx=x-px,dz=z-pz,h=Math.hypot(dx,dz);
        double hStep=mastered?(Math.hypot(px,pz)>.58?.15:mode==GLIDE?.08:.104):mode==GLIDE?.08:advanced?.080:.055;
        if(h>hStep){dx*=hStep/h;dz*=hStep/h;}
        double y=mode==RISE?(mastered?.55:advanced?.42:.22):mode==HOVER?0:(mask&2)!=0?(mastered?-.72:advanced?-.56:-.35):mode==GLIDE?-.15:advanced?-.16:-.12;
        double oldY=Mth.clamp(previousCommanded.y,mastered?-.82:-.65,mastered?.78:.60);
        double yStep=mode==GLIDE?.075:mode==HOVER||oldY*y<0?(mastered?.14:.11):mastered?.122:advanced?.094:.061;
        return new Vec3(px+dx,approach(oldY,y,yStep),pz+dz);
    }
}
