package dev.xgeneration.magneto;
import net.minecraft.world.phys.Vec3;
import static dev.xgeneration.magneto.MagnetoFlightKinematics.*;
public final class MagnetoFlightChecks {
    static void req(boolean b){if(!b)throw new AssertionError();}
    static boolean close(double a,double b){return Math.abs(a-b)<1e-8;}
    public static void main(String... ignored){
        int samples=0;
        req(LIFE==400&&HOVER_TICKS==30);
        for(boolean level:new boolean[]{false,true}){
            int total=0,remainder=0;for(int t=0;t<400;t++){remainder+=cost(level);total+=remainder/20;remainder%=20;}
            req(total==(level?40:60)&&remainder==0);
            for(int yaw=-180;yaw<180;yaw+=15)for(int mask=0;mask<128;mask++)for(int mode=1;mode<=4;mode++){
                Vec3 v=new Vec3(.45,-.60,-.23);
                for(int t=0;t<30;t++)v=step(v,yaw,mask,mode,level);
                double expected=mode==RISE?(level?.42:.22):mode==HOVER?0:(mask&2)!=0?(level?-.56:-.35):mode==GLIDE?-.15:level?-.16:-.12;
                req(close(v.y,expected));
                req(v.horizontalDistanceSqr()<=Math.pow(level?.34:.21,2)+1e-8);
                if(mode==GLIDE)req(v.horizontalDistanceSqr()<1e-12);
                samples++;
            }
        }
        var forward=Vec3.ZERO;var right=Vec3.ZERO;
        for(int i=0;i<30;i++){forward=step(forward,0,4,HOVER,false);right=step(right,0,32,HOVER,false);}
        req(forward.z>.20&&right.x<-.20);
        System.out.println("OK "+samples+" magnetic movement cases, cardinal directions, levels, exact 20s costs, lift/hover/descend/glide.");
    }
}
