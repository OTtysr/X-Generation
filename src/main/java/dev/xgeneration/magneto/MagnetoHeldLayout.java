package dev.xgeneration.magneto;

import net.minecraft.world.phys.Vec3;

/** One stable camera-relative berth used by both sides. Only the field effects pulse. */
public final class MagnetoHeldLayout {
    private MagnetoHeldLayout() {}
    public static Vec3 slot(Vec3 eye,Vec3 look,float yaw,int i) {
        Vec3 forward=look.normalize();
        double angle=Math.toRadians(yaw);
        Vec3 right=new Vec3(-Math.cos(angle),0,-Math.sin(angle));
        Vec3 up=right.cross(forward).normalize();
        if (i>=5) {
            int ring=i<15?0:1,index=i-(ring==0?5:15),n=ring==0?10:17;
            double a=2*Math.PI*index/n+(ring==0?.16:.34),r=ring==0?.72:1.04;
            return eye.add(forward.scale(ring==0?1.62:1.84)).add(right.scale(Math.cos(a)*r))
                .add(up.scale(-.03+Math.sin(a)*r));
        }
        int lane=switch(i) { case 1->-1; case 2->1; case 3->-2; case 4->2; default->0; };
        return eye.add(forward.scale(1.40-.055*Math.abs(lane))).add(right.scale(.32*lane)).add(up.scale(-.18+.065*lane*lane));
    }
}
