package dev.xgeneration.feral;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Exercise the production sweep volume; no world, renderer, network or live entity needed. */
public final class FeralClawSweepChecks {
    private static int assertions;

    private static AABB box(Vec3 point, double width, double height) {
        return new AABB(point.x-width,point.y-height,point.z-width,
                point.x+width,point.y+height,point.z+width);
    }

    private static Vec3 point(Vec3 origin, float yaw, float pitch, double distance) {
        return origin.add(Vec3.directionFromRotation(pitch,yaw).scale(distance));
    }

    private static void expect(boolean expected, Vec3 origin, float yaw, float pitch, boolean right,
                               boolean running, boolean fang, AABB target, double reach, String label) {
        boolean actual = FeralClawSweep.inArc(origin,yaw,pitch,right,running,fang,target,reach);
        assertions++;
        if(actual!=expected)throw new AssertionError(label+": yaw="+yaw+", pitch="+pitch+", right="+right
                +", running="+running+", fang="+fang+", reach="+reach+", box="+target+", actual="+actual);
    }

    public static void main(String[] args) {
        for(Vec3 origin:new Vec3[]{new Vec3(0,1.4,0),new Vec3(3124.25,65.8,-4765.375)})
            for(float yaw:new float[]{-181,-137,-90,-45,0,37,90,179,359})
                for(float pitch:new float[]{-25,0,25})
                    for(boolean right:new boolean[]{false,true})
                        for(boolean running:new boolean[]{false,true})
                            for(boolean fang:new boolean[]{false,true}) {
                                double reach=fang?3.25:4.25;
                                for(float turn:new float[]{-30,0,30})
                                    expect(true,origin,yaw,pitch,right,running,fang,
                                            box(point(origin,yaw+turn,pitch,2),.025,.025),reach,"front sweep arc");
                                // Stay beyond even the widest sprinting cone, with the mirrored yaw bias.
                                for(float turn:new float[]{-150,-90,90,150,180})
                                    expect(false,origin,yaw,pitch,right,running,fang,
                                            box(point(origin,yaw+turn,pitch,2),.01,.01),reach,"outside or behind sweep arc");
                                expect(true,origin,yaw,pitch,right,running,fang,
                                        box(point(origin,yaw,pitch,reach-.10),.01,.01),reach,"just inside radial reach");
                                expect(false,origin,yaw,pitch,right,running,fang,
                                        box(point(origin,yaw,pitch,reach+.10),.01,.01),reach,"just outside radial reach");
                            }

        if(FeralClawSweep.halfAngle(true,false)!=52 || FeralClawSweep.halfAngle(true,true)!=52
                || FeralClawSweep.halfAngle(false,false)!=48 || FeralClawSweep.halfAngle(false,true)!=55)
            throw new AssertionError("unexpected sweep half-angle");
        assertions++;
        if(FeralClawSweep.FANG_REACH!=3.25 || FeralClawSweep.WOLF_REACH!=4.25)
            throw new AssertionError("role reach caps");
        assertions++;

        Vec3 origin=Vec3.ZERO;
        for(boolean right:new boolean[]{false,true})for(boolean running:new boolean[]{false,true})
            for(boolean fang:new boolean[]{false,true})for(float yaw:new float[]{0,90,180,-135}) {
                double half=fang?52:running?55:48;
                float centerYaw=yaw+(running?0:right?6:-6);
                for(int sign:new int[]{-1,1}) {
                    expect(true,origin,yaw,0,right,running,fang,
                            box(point(origin,centerYaw+sign*(float)(half-3),0,2.4),.01,.01),3.25,"inside side angle");
                    expect(false,origin,yaw,0,right,running,fang,
                            box(point(origin,centerYaw+sign*(float)(half+5),0,2.4),.01,.01),3.25,"outside side angle");
                }
                expect(true,origin,yaw,0,right,running,fang,
                        box(point(origin,centerYaw,0,3.24),.001,.001),3.25,"finite near radial boundary");
                expect(false,origin,yaw,0,right,running,fang,
                        box(point(origin,centerYaw,0,3.26),.001,.001),3.25,"finite far radial boundary");
                expect(false,origin,yaw,0,right,running,fang,
                        box(point(origin,centerYaw,0,1),.01,.01),0,"zero reach means no hit");
                for(float pitch:new float[]{-90,-56,72,90}) {
                    float clamped=Math.max(-56,Math.min(72,pitch));
                    expect(true,origin,yaw,pitch,right,running,fang,
                            box(point(origin,centerYaw,clamped,2),.02,.02),3.25,"clamped pitch follows up/down aim");
                }
            }
        for(boolean right:new boolean[]{false,true})for(boolean fang:new boolean[]{false,true}) {
            // A small creature on the true attack path and a tall creature crossing the same path.
            expect(true,origin,0,0,right,false,fang,new AABB(-.1,-.1,2.1,.1,.1,2.3),3.25,"small body hit");
            expect(true,origin,0,0,right,false,fang,new AABB(-.2,-1.5,2.1,.2,1.5,2.4),3.25,"tall body hit");
            // Large target has center beyond reach, but its front face intersects the sweep volume.
            expect(true,origin,0,0,right,false,fang,new AABB(-.35,-.35,2.95,.35,.35,3.7),3.25,"large body's near face within reach");
            expect(false,origin,0,0,right,false,fang,new AABB(-.35,-.35,3.35,.35,.35,4.1),3.25,"large body wholly beyond reach");
            // A wide target's center misses the angle; part of its near side intersects the front sector.
            expect(true,origin,0,0,right,false,fang,new AABB(1.2,-.22,1.2,3.6,.22,1.8),3.25,"wide body's near edge enters arc");
            expect(false,origin,0,0,right,false,fang,new AABB(-.6,-.5,-2.6,.6,.5,-1.6),3.25,"wide body wholly behind");
            expect(false,origin,0,0,right,false,fang,new AABB(-.1,4,.3,.1,4.5,.5),3.25,"whole body outside 3D reach");
            expect(false,origin,0,0,right,false,fang,new AABB(-.1,1.45,1.9,.1,1.65,2.1),3.25,"within radius but above sweep height");
            expect(true,origin,0,0,right,false,fang,new AABB(-.1,-.7,1.9,.1,-.5,2.1),3.25,"short mob below eye-level");
            // Extending reach is monotonic and must not enlarge a rear sector.
            AABB outer=box(new Vec3(0,0,3.75),.02,.02);
            expect(false,origin,0,0,right,false,fang,outer,3.25,"short radial range");
            expect(true,origin,0,0,right,true,fang,outer,4.25,"long radial range");
            expect(false,origin,0,0,right,true,fang,box(new Vec3(0,0,-3.75),.02,.02),4.25,"long range still rejects rear");
        }
        System.out.println("PASS: "+assertions+" sweep geometry checks for both feral roles");
    }
}
