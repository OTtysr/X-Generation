package dev.xgeneration.magneto.client;

import java.util.List;
import net.minecraft.world.phys.Vec3;

/** Headless paid-source direction tests. No level, Minecraft client or world scan is necessary. */
public final class MagnetoBankSourceAimChecks {
    private static int tests;
    private static void check(boolean ok,String name){tests++;if(!ok)throw new AssertionError(name);}
    private static MagnetoBankSourceAim.Pulse p(double x,double y,double z,int paid,long t){return new MagnetoBankSourceAim.Pulse(new Vec3(x,y,z),paid,t);}
    public static void main(String[] args) {
        for(int deg=-360;deg<=360;deg+=5) {
            double a=Math.toRadians(deg);
            double x=Math.cos(a)*2,z=Math.sin(a)*2;
            var two=List.of(p(x,3,z,4,0),p(-x,-3,-z,2,0));
            var together=MagnetoBankSourceAim.target(two,0,0,0,0,deg);
            check(together.left()>.96f && together.right()<-.96f,"actor-relative separated sources "+deg);
            var one=MagnetoBankSourceAim.target(List.of(two.get(0)),0,0,0,0,deg);
            check(one.left()>.96f && one.right()==0,"physical opposite remains at rest "+deg);
            var central=MagnetoBankSourceAim.target(List.of(p(-z,3,x,1,0)),0,0,0,0,deg);
            check(central.left()>.96f && central.right()>.96f,"center contributes both "+deg);
        }
        var empty=MagnetoBankSourceAim.target(List.of(p(1,3,4,0,0),p(-2,-3,-2,2,-15)),0,0,0,0,0);
        check(empty.left()==0&&empty.right()==0,"unpaid and stale ignored");
        var weighted=MagnetoBankSourceAim.target(List.of(p(1,3,0,4,0),p(1,-3,0,2,0)),0,0,0,0,0);
        check(Math.abs(weighted.left()-1f/3)<.00001f && weighted.right()==0,"actual paid weight");
        float current=0;
        for(int i=0;i<32;i++) {
            float target=MagnetoBankSourceAim.target(List.of(p(0,3,0,4,0)),i,0,0,0,0).left();
            float next=MagnetoBankSourceAim.slew(current,target);
            check(next>=0&&next<=1&&Math.abs(next-current)<=.24001f,"bounded slew "+i);
            if(i==4)check(next>.85,"response to actual pulse");
            if(i==16)check(next<.027,"return after dry source");
            if(i==24)check(next==0,"no residual");
            current=next;
        }
        System.out.println("PASS "+tests+" paid source direction, continuity, weight and return checks.");
    }
}
