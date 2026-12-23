package dev.xgeneration.magneto;

import net.minecraft.world.phys.Vec3;

/** Standalone pure-geometry checks, with no client, world or registered powers. */
public final class MagnetoInterceptPatternChecks {
    private static void require(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }
    public static void main(String[] args) {
        Vec3 eye = new Vec3(100.25, 72.6, -240.5);
        int pairs = 0;
        for (int frame=0; frame<56*4; ++frame) {
            double t = 970000000000L + frame*.25;
            Vec3[] p = new Vec3[32];
            for (int s=0; s<32; ++s) {
                p[s] = MagnetoInterceptPattern.orbitPosition(eye, s, t);
                var delta = p[s].subtract(eye);
                require(Math.hypot(delta.x,delta.z) > 1.58, "crosses body");
                require(delta.y > -1.20 && delta.y < .44, "height tier");
                require(p[s].distanceToSqr(MagnetoInterceptPattern.orbitPosition(eye,s,t+56)) < 1e-15, "period");
                double tick = p[s].distanceTo(MagnetoInterceptPattern.orbitPosition(eye,s,t+1));
                require(tick>.16 && tick<.24, "storm speed/step discontinuity");
                for(int i=0;i<s;++i) {
                    require(p[s].distanceTo(p[i]) > .45, "overlapping orbit slots"); pairs++;
                }
            }
        }
        var a=eye.add(1.6,-.65,0); var b=eye.add(-1.7,-.45,0);
        for(int slot=0;slot<2;++slot) {
            var prev=a;
            for(int i=0;i<90;i++) {
                Vec3 next=MagnetoInterceptPattern.transitionPosition(eye,prev,b,slot,.24);
                require(Math.hypot(next.x-eye.x,next.z-eye.z)>=1.58, "cuts across chest");
                if(i==0) require((slot==0 ? next.z>eye.z : next.z<eye.z), "antipodal turn not stable");
                prev=next;
            }
            require(prev.distanceTo(b)<1e-6,"does not converge");
        }
        System.out.println("OK: all 32 slots, 56-tick period, sub-tick continuity, "+pairs+" pair separations, arc transitions");
    }
}
