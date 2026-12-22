package dev.xgeneration.magneto;

import java.util.Optional;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

/** Used by both rendering and hit checks: a finite convex disk, not a sphere or an all-direction shield. */
public final class MagnetoShieldGeometry {
    private static final double EPS=1e-8;
    public static final double EYE_OFFSET=1.38, LOWER_OFFSET=.20, MIN_RADIUS=.42, MAX_RADIUS=1.35, SAG_RATIO=.22;

    private MagnetoShieldGeometry() {}

    public static Disc of(LivingEntity actor,float partial,int mass,int capacity) {
        return of(actor.getEyePosition(partial),actor.getViewVector(partial),actor.getViewYRot(partial),mass,capacity);
    }

    static Disc of(Vec3 eye,Vec3 look,float yaw,int mass,int capacity) {
        Vec3 normal=look.normalize();
        double angle=Math.toRadians(yaw);
        // The horizontal screen axis is still well-defined when aiming straight above/below.
        Vec3 right=new Vec3(-Math.cos(angle),0,-Math.sin(angle));
        Vec3 up=right.cross(normal).normalize();
        right=normal.cross(up).normalize();
        // Effective area (pi*r^2), not just its diameter, tracks remaining metal linearly.
        // Same number of metal units means the same area on both tiers, including after damage.
        int stock=Math.max(1,Math.min(mass,Math.min(capacity,600)));
        double ratio=(stock-1.)/299.;
        double radius=Math.sqrt(MIN_RADIUS*MIN_RADIUS+(MAX_RADIUS*MAX_RADIUS-MIN_RADIUS*MIN_RADIUS)*ratio);
        Vec3 center=eye.add(normal.scale(EYE_OFFSET)).subtract(up.scale(LOWER_OFFSET));
        return new Disc(center,normal,right,up,radius,radius*SAG_RATIO);
    }

    /** center is the shield's frontmost point; u and v are offsets in blocks, not normalized UVs. */
    public record Disc(Vec3 center,Vec3 normal,Vec3 right,Vec3 up,double radius,double sag) {
        public Vec3 point(double u,double v) {
            return center.add(right.scale(u)).add(up.scale(v))
                .subtract(normal.scale(sag*(u*u+v*v)/(radius*radius)));
        }

        /** Only the leading inward crossing counts; projectiles coming from behind remain untouched. */
        public Optional<Vec3> firstFrontContact(Vec3 start,Vec3 end) {
            if(start==null || end==null || !Double.isFinite(start.lengthSqr()) || !Double.isFinite(end.lengthSqr()))
                return Optional.empty();
            Vec3 origin=start.subtract(center), dir=end.subtract(start);
            double u=origin.dot(right), v=origin.dot(up), w=origin.dot(normal);
            double du=dir.dot(right), dv=dir.dot(up), dw=dir.dot(normal);
            double r2=radius*radius, k=sag/r2;
            // Signed front distance: F(t)=w(t)+k*(u(t)^2+v(t)^2). Solve F=0.
            double a=k*(du*du+dv*dv), b=dw+2*k*(u*du+v*dv), c=w+k*(u*u+v*v);
            if(b>=-EPS || c< -EPS || w< -sag-EPS)return Optional.empty();
            double disc=b*b-4*a*c;
            if(disc<=EPS*EPS)return Optional.empty(); // tangency isn't entering
            // Stable smaller root, including perpendicular rays where a==0.
            double t=2*c/(-b+Math.sqrt(disc));
            if(t< -EPS || t>1+EPS)return Optional.empty();
            t=Math.max(0,Math.min(1,t));
            double hitU=u+du*t, hitV=v+dv*t;
            return hitU*hitU+hitV*hitV<=r2+EPS?Optional.of(start.add(dir.scale(t))):Optional.empty();
        }
    }
}
