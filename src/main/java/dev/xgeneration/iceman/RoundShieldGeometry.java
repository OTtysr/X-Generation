package dev.xgeneration.iceman;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Shared geometry for an upright, stationary disc. */
final class RoundShieldGeometry {
    private static final double EPS=1e-9;

    private RoundShieldGeometry() {}

    static Vec3 tangent(Vec3 normal) { return new Vec3(-normal.z,0,normal.x); }

    static AABB bounds(Vec3 center,Vec3 normal,double radius) {
        double half=IceWallEntity.SHIELD_HALF_DEPTH;
        double hx=Math.abs(normal.z)*radius+Math.abs(normal.x)*half;
        double hz=Math.abs(normal.x)*radius+Math.abs(normal.z)*half;
        return new AABB(center.x-hx,center.y-radius,center.z-hz,
                center.x+hx,center.y+radius,center.z+hz);
    }

    /** Safe conservative clearance: broad boxes in an empty corner do not obstruct the disc. */
    static boolean touches(Vec3 center,Vec3 normal,double radius,AABB box) {
        if (radius<=0) return false;
        Vec3 d=box.getCenter().subtract(center);
        double hx=box.getXsize()*.5, hz=box.getZsize()*.5;
        if (Math.abs(d.dot(normal))>=IceWallEntity.SHIELD_HALF_DEPTH+hx*Math.abs(normal.x)+hz*Math.abs(normal.z))
            return false;
        Vec3 t=tangent(normal);
        double u=Math.max(0,Math.abs(d.dot(t))-hx*Math.abs(t.x)-hz*Math.abs(t.z));
        double y=Math.max(0,Math.abs(d.y)-box.getYsize()*.5);
        return u*u+y*y<radius*radius-EPS;
    }

    /**
     * Vanilla axis movement uses voxel boxes. Build overlapping, inscribed short
     * chord samples, avoiding every invisible corner of the broad-phase AABB.
     * Projectile selection uses the exact finite cylinder below instead.
     */
    static List<AABB> chordBoxes(Vec3 center,Vec3 normal,double radius) {
        if (radius<=0) return List.of();
        var boxes=new ArrayList<AABB>();
        Vec3 tangent=tangent(normal);
        double axes=Math.abs(normal.x)+Math.abs(normal.z);
        int rows=Math.max(4,(int)Math.ceil(radius*2/.135));
        double row=radius*2/rows;
        for (int i=0;i<rows;i++) {
            double lo=-radius+i*row, hi=lo+row;
            double outer=Math.max(Math.abs(lo),Math.abs(hi));
            double chord=Math.sqrt(Math.max(0,radius*radius-outer*outer));
            if (chord<.008) continue;
            double half=Math.min(IceWallEntity.SHIELD_HALF_DEPTH,chord)/axes;
            double limit=Math.max(0,chord-half*axes);
            int spans=(int)Math.ceil(2*limit/(half*1.85));
            for (int k=0;k<=spans;k++) {
                double u=spans==0 ? 0 : -limit+2*limit*k/spans;
                double x=center.x+tangent.x*u, z=center.z+tangent.z*u;
                boxes.add(new AABB(x-half,center.y+lo,z-half,x+half,center.y+hi,z+half));
            }
        }
        return List.copyOf(boxes);
    }

    static AABB projectileBox(Vec3 center,Vec3 normal,double radius) {
        return new ProjectileDisc(bounds(center,normal,radius),center,normal,radius);
    }

    /** Retain vanilla hit candidate ordering and replace only this entity's ray primitive. */
    private static final class ProjectileDisc extends AABB {
        private final Vec3 center, normal, tangent;
        private final double radius;

        ProjectileDisc(AABB broad,Vec3 center,Vec3 normal,double radius) {
            super(broad.minX,broad.minY,broad.minZ,broad.maxX,broad.maxY,broad.maxZ);
            this.center=center;
            this.normal=normal;
            this.tangent=tangent(normal);
            this.radius=radius;
        }

        // The vanilla 0.3-block targeting halo would otherwise block arrows beyond the visible rim.
        @Override public AABB inflate(double margin) { return this; }

        @Override public boolean contains(Vec3 point) { return contains(point.x,point.y,point.z); }

        @Override public boolean contains(double x,double y,double z) {
            Vec3 d=new Vec3(x-center.x,y-center.y,z-center.z);
            double u=d.dot(tangent);
            return Math.abs(d.dot(normal))<=IceWallEntity.SHIELD_HALF_DEPTH+EPS &&
                    u*u+d.y*d.y<=radius*radius+EPS;
        }

        @Override public Optional<Vec3> clip(Vec3 from,Vec3 to) {
            Vec3 d=from.subtract(center), velocity=to.subtract(from);
            double low=0, high=1;
            double n=d.dot(normal), v=velocity.dot(normal), half=IceWallEntity.SHIELD_HALF_DEPTH;
            if (Math.abs(v)<EPS) {
                if (Math.abs(n)>half+EPS) return Optional.empty();
            } else {
                double first=(-half-n)/v, second=(half-n)/v;
                low=Math.max(low,Math.min(first,second));
                high=Math.min(high,Math.max(first,second));
                if (low>high) return Optional.empty();
            }
            double u=d.dot(tangent), du=velocity.dot(tangent), dy=velocity.y;
            double a=du*du+dy*dy, b=u*du+d.y*dy, c=u*u+d.y*d.y-radius*radius;
            if (a<EPS) {
                if (c>EPS) return Optional.empty();
            } else {
                double root=b*b-a*c;
                if (root<-EPS) return Optional.empty();
                double spread=Math.sqrt(Math.max(0,root));
                low=Math.max(low,(-b-spread)/a);
                high=Math.min(high,(-b+spread)/a);
            }
            return low<=high+EPS ? Optional.of(from.lerp(to,Math.max(0,Math.min(1,low)))) : Optional.empty();
        }
    }
}
