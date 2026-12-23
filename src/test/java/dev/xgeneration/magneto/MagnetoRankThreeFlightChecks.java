package dev.xgeneration.magneto;

import net.minecraft.world.phys.Vec3;
import static dev.xgeneration.magneto.MagnetoFlightKinematics.*;

/** Checks rank-three normal velocity and transitions on the existing offline MC classpath. */
public final class MagnetoRankThreeFlightChecks {
    private static void check(boolean pass,String message){if(!pass)throw new AssertionError(message);}
    private static boolean close(double a,double b){return Math.abs(a-b)<1e-8;}

    public static void main(String... args){
        int samples=0;
        for(int rank=1;rank<=3;rank++){
            double h = rank==3?.44:rank==2?.34:.21;
            for(int yaw=-180;yaw<180;yaw+=15)for(int mask=0;mask<128;mask++)for(int phase=1;phase<=4;phase++){
                Vec3 v=new Vec3(.45,-.60,-.23);
                for(int tick=0;tick<32;tick++){
                    Vec3 next=step(v,yaw,mask,phase,rank);
                    check(Double.isFinite(next.x)&&Double.isFinite(next.y)&&Double.isFinite(next.z),"finite");
                    if(rank<3)check(next.equals(step(v,yaw,mask,phase,rank>=2)),"lower rank changed");
                    v=next;
                }
                double y=phase==RISE?(rank==3?.55:rank==2?.42:.22):phase==HOVER?0
                    :(mask&2)!=0?(rank==3?-.72:rank==2?-.56:-.35):phase==GLIDE?-.15:rank>=2?-.16:-.12;
                check(close(v.y,y),"vertical target rank "+rank+" phase "+phase+" got "+v.y);
                int front=((mask&4)!=0?1:0)-((mask&8)!=0?1:0);
                int side=((mask&32)!=0?1:0)-((mask&16)!=0?1:0);
                check(close(Math.sqrt(v.horizontalDistanceSqr()),phase==GLIDE||front==0&&side==0?0:h),"horizontal target");
                samples++;
            }
            int used=0,remainder=0;
            for(int t=0;t<400;t++){remainder+=cost(rank);used+=remainder/20;remainder%=20;}
            check(used==(rank==1?60:rank==2?40:20)&&remainder==0,"rank cost");
        }
        Vec3 prev=Vec3.ZERO;
        for(int t=0;t<8;t++){
            Vec3 next=step(prev,0,4,HOVER,3);
            check(Math.abs(next.z-prev.z)<=.1040001&&next.z>=prev.z&&next.z<=.4400001,"rank3 ramp");
            prev=next;
        }
        check(close(prev.z,.44),"steady rank3 forward");
        Vec3 lowered=step(prev,0,4,HOVER,2);
        check(lowered.z<prev.z&&lowered.z>=.34,"rank2 downward transition");
        Vec3 handoff=new Vec3(.8,0,Math.sqrt(1.6*1.6-.8*.8));
        check(step(handoff,0,4,BOOST,3).equals(handoff),"native boost must retain ownership");
        Vec3 brake=step(handoff,0,0,HOVER,3);
        check(brake.length()<handoff.length()&&handoff.distanceTo(brake)<=.1500001,"native handoff abrupt brake");
        for(int t=0;t<30;t++)brake=step(brake,0,0,HOVER,3);
        check(brake.length()<1e-8,"handoff settles hover");
        check(close(MagnetoPalladiumBoost.baseSpeed(2),.58)&&close(MagnetoPalladiumBoost.sprintSpeed(2),2.5),"rank2 native base");
        check(close(MagnetoPalladiumBoost.baseSpeed(3),.75)&&close(MagnetoPalladiumBoost.sprintSpeed(3),3.2),"rank3 native base");
        System.out.println("OK "+samples+" rank/yaw/input/phase cases; exact legacy ranks, Lv3 speed/cost/native speed attributes, ramp and handoff");
    }
}
