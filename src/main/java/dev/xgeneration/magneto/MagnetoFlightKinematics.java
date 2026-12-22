package dev.xgeneration.magneto;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The server and the owning player's prediction run the same tick ramp; none of these functions move the hitbox. */
public final class MagnetoFlightKinematics {
    private MagnetoFlightKinematics() {}
    public static final int OFF=0, RISE=1, HOVER=2, DESCEND=3, GLIDE=4, BOOST=5;
    public static final int LIFE=400, HOVER_TICKS=30;
    public static int cost(boolean advanced){return advanced?2:3;}
    // Idle level-two flight keeps holding altitude; the server still checks its input lease and reserve.
    static int releasedMode(boolean advanced,long releasedTicks){return advanced||releasedTicks<HOVER_TICKS?HOVER:DESCEND;}
    static double approach(double v,double goal,double step){return v<goal?Math.min(v+step,goal):Math.max(v-step,goal);}
    public static Vec3 step(Vec3 previousCommanded,float yaw,int mask,int mode,boolean advanced){
        if(mode==OFF||mode==BOOST)return previousCommanded;
        double angle=Math.toRadians(yaw),side=((mask&32)!=0?1:0)-((mask&16)!=0?1:0);
        double front=((mask&4)!=0?1:0)-((mask&8)!=0?1:0),length=Math.hypot(front,side);
        double speed=advanced?.34:.21;
        if(mode==GLIDE || length==0){front=side=0;}else{front=front/length*speed;side=side/length*speed;}
        // Minecraft yaw zero faces +Z; a right step points toward -X.
        double x=-Math.sin(angle)*front-Math.cos(angle)*side,z=Math.cos(angle)*front-Math.sin(angle)*side;
        // Keep a little momentum on entry or after a native sprint handoff, without adding speed each frame.
        double px=Mth.clamp(previousCommanded.x,-1,1),pz=Mth.clamp(previousCommanded.z,-1,1);
        double dx=x-px,dz=z-pz,h=Math.hypot(dx,dz),hStep=mode==GLIDE?.08:advanced?.080:.055;
        if(h>hStep){dx*=hStep/h;dz*=hStep/h;}
        double y=mode==RISE?(advanced?.42:.22):mode==HOVER?0:(mask&2)!=0?(advanced?-.56:-.35):mode==GLIDE?-.15:advanced?-.16:-.12;
        double oldY=Mth.clamp(previousCommanded.y,-.65,.60);
        double yStep=mode==GLIDE?.075:mode==HOVER||oldY*y<0?.11:advanced?.094:.061;
        return new Vec3(px+dx,approach(oldY,y,yStep),pz+dz);
    }
}
