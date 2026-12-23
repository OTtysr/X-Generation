package dev.xgeneration.magneto;

import net.minecraft.world.phys.Vec3;

/** No world/client required. Pixel mesh and server contact share this analytic surface. */
public final class MagnetoShieldGeometryChecks {
    static void check(boolean ok,String msg) { if(!ok)throw new AssertionError(msg); }
    public static void main(String... args) {
        int shots=0;
        for(int yaw:new int[]{0,35,90,180,-160}) for(int pitch:new int[]{-90,-35,0,32,90})
            for(int mass:new int[]{1,145,300}) {
                double y=Math.toRadians(yaw), p=Math.toRadians(pitch);
                var n=new Vec3(-Math.sin(y)*Math.cos(p),-Math.sin(p),Math.cos(y)*Math.cos(p));
                var s=MagnetoShieldGeometry.of(new Vec3(3201.3,55,-721.4),n,yaw,mass,300);
                for(double u:new double[]{0,.7*s.radius(),-s.radius()}) {
                    double v=u==0?.15*s.radius():0;
                    Vec3 actual=s.point(u,v), a=actual.add(n.scale(40)), b=actual.subtract(n.scale(3));
                    check(s.firstFrontContact(a,b).orElseThrow().distanceTo(actual)<1e-7,"wrong surface");
                    check(s.firstFrontContact(b,a).isEmpty(),"blocked back");
                    check(s.firstFrontContact(a,a.lerp(actual,.8)).isEmpty(),"infinite ray");
                    shots++;
                }
                Vec3 outside=s.point(s.radius()*1.03,0);
                check(s.firstFrontContact(outside.add(n),outside.subtract(n)).isEmpty(),"outside radius");
                Vec3 from=s.center().add(n.scale(2)).add(s.right().scale(.8));
                var diagonal=s.firstFrontContact(from,s.center().subtract(n.scale(2))).orElseThrow();
                Vec3 diff=diagonal.subtract(s.center());
                check(s.point(diff.dot(s.right()),diff.dot(s.up())).distanceTo(diagonal)<1e-7,"angled ray");
            }
        Vec3 n=new Vec3(0,0,1);
        var full=MagnetoShieldGeometry.of(Vec3.ZERO,n,0,300,300);
        var depleted=MagnetoShieldGeometry.of(Vec3.ZERO,n,0,1,300);
        double a=Math.pow(depleted.radius(),2), b=Math.pow(full.radius(),2);
        check(Math.abs(depleted.radius()-.42)<1e-9 && Math.abs(full.radius()-1.35)<1e-9,"radius limits");
        for(int mass=1;mass<=300;mass++){
            var disk=MagnetoShieldGeometry.of(Vec3.ZERO,n,0,mass,300);
            check(Math.abs(disk.radius()*disk.radius()-(a+(b-a)*(mass-1)/299.))<1e-9,"nonlinear area");
        }
        Vec3 edge=full.point(1.08,0);
        check(full.firstFrontContact(edge.add(n),edge.subtract(n)).isPresent()
            && depleted.firstFrontContact(edge.add(n),edge.subtract(n)).isEmpty(),"lost blocking area");
        System.out.println("OK: "+shots+" front/back/finite segment sets, all view angles plus rim and diagonal checks");
    }
}
