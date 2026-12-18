package dev.xgeneration.iceman;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Shared geometry for a stationary disc oriented to the original casting ray. */
public final class RoundShieldGeometry {
    private static final double EPS=1e-9;

    private RoundShieldGeometry() {}

    /** Unit screen-right and in-plane up. A canonical tie-break keeps exact vertical casts finite. */
    public static Vec3 right(Vec3 normal) {
        double h=normal.horizontalDistanceSqr();
        return h<1e-12 ? new Vec3(1,0,0) : new Vec3(normal.z,0,-normal.x).scale(1/Math.sqrt(h));
    }

    public static Vec3 up(Vec3 normal) { return normal.cross(right(normal)).normalize(); }

    static AABB bounds(Vec3 center,Vec3 normal,double radius) {
        double hx=extent(normal.x,radius), hy=extent(normal.y,radius), hz=extent(normal.z,radius);
        return new AABB(center.x-hx,center.y-hy,center.z-hz,center.x+hx,center.y+hy,center.z+hz);
    }

    private static double extent(double n,double radius) {
        return radius*Math.sqrt(Math.max(0,1-n*n))+Math.abs(n)*IceWallEntity.SHIELD_HALF_DEPTH;
    }

    // Number each box corner by three coordinate bits. Clip each face to the thin
    // axial slab, then test the edges of that projected convex body against the rim.
    private static final int[][] FACES={{0,2,6,4},{1,3,7,5},{0,1,5,4},{2,3,7,6},{0,1,3,2},{4,5,7,6}};

    static boolean touches(Vec3 center,Vec3 normal,double radius,AABB box) {
        if (radius<=0) return false;
        double h=IceWallEntity.SHIELD_HALF_DEPTH;
        Vec3 d=box.getCenter().subtract(center);
        double reach=(box.getXsize()*Math.abs(normal.x)+box.getYsize()*Math.abs(normal.y)
                +box.getZsize()*Math.abs(normal.z))*.5;
        if (Math.abs(d.dot(normal))>=h+reach-EPS) return false;
        if (d.lengthSqr() < EPS || (Math.abs(d.dot(normal))<=h && d.cross(normal).lengthSqr()<radius*radius))
            return true;
        Vec3 a=center.subtract(normal.scale(h)), b=center.add(normal.scale(h));
        if (box.contains(a) || box.contains(b) || box.clip(a,b).isPresent()) return true;
        Vec3[] corners=new Vec3[8];
        for (int i=0;i<8;i++) corners[i]=new Vec3((i&1)==0?box.minX:box.maxX,
                (i&2)==0?box.minY:box.maxY,(i&4)==0?box.minZ:box.maxZ).subtract(center);
        for (int[] face:FACES) {
            List<Vec3> poly=List.of(corners[face[0]],corners[face[1]],corners[face[2]],corners[face[3]]);
            poly=withinPlane(withinPlane(poly,normal,h),normal.scale(-1),h);
            if (poly.isEmpty()) continue;
            Vec3 last=poly.get(poly.size()-1).cross(normal);
            for (Vec3 vertex:poly) {
                Vec3 next=vertex.cross(normal), edge=next.subtract(last);
                double t=edge.lengthSqr()<EPS*EPS ? 0 : Math.max(0,Math.min(1,-last.dot(edge)/edge.lengthSqr()));
                if (last.add(edge.scale(t)).lengthSqr()<radius*radius-EPS) return true;
                last=next;
            }
        }
        return false;
    }

    private static List<Vec3> withinPlane(List<Vec3> polygon,Vec3 n,double limit) {
        if (polygon.isEmpty()) return polygon;
        var result=new ArrayList<Vec3>(polygon.size()+2);
        Vec3 last=polygon.get(polygon.size()-1);
        double before=last.dot(n)-limit;
        for (Vec3 next:polygon) {
            double after=next.dot(n)-limit;
            if ((before<=0)!=(after<=0)) result.add(last.lerp(next,before/(before-after)));
            if (after<=0) result.add(next);
            last=next;
            before=after;
        }
        return result;
    }

    /**
     * Vanilla axis movement uses voxel boxes. Build overlapping, inscribed short
     * chord samples, avoiding every invisible corner of the broad-phase AABB.
     * Projectile selection uses the exact finite cylinder below instead.
     */
    static List<AABB> chordBoxes(Vec3 center,Vec3 normal,double radius) {
        if (radius<=0) return List.of();
        if (Math.abs(normal.y)>1e-8) return tiltedBoxes(center,normal,radius);
        var boxes=new ArrayList<AABB>();
        Vec3 tangent=right(normal);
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

    /**
     * Voxelize an oblique disc along its dominant axis. Every box corner must lie
     * in both the slab and the circular rim; taking the common interval of its
     * four projected corner rays leaves no invisible axis-aligned cage.
     */
    private static List<AABB> tiltedBoxes(Vec3 center,Vec3 normal,double radius) {
        double[] n={normal.x,normal.y,normal.z};
        int k=Math.abs(n[0])>=Math.abs(n[1])?0:1;
        if (Math.abs(n[2])>Math.abs(n[k])) k=2;
        int u=(k+1)%3, v=(k+2)%3;
        double hu=extent(n[u],radius), hv=extent(n[v],radius);
        double step=Math.min(.13,radius*.33);
        int cols=Math.max(1,(int)Math.ceil(2*hu/step)), rows=Math.max(1,(int)Math.ceil(2*hv/step));
        double[] lo=new double[3], hi=new double[3];
        var boxes=new ArrayList<AABB>();
        for (int i=0;i<cols;i++) for (int j=0;j<rows;j++) {
            lo[u]=-hu+2*hu*i/cols; hi[u]=-hu+2*hu*(i+1)/cols;
            lo[v]=-hv+2*hv*j/rows; hi[v]=-hv+2*hv*(j+1)/rows;
            double lower=Double.NEGATIVE_INFINITY, upper=Double.POSITIVE_INFINITY;
            for (int mask=0;mask<4 && lower<upper;mask++) {
                double a=(mask&1)==0 ? lo[u]:hi[u], b=(mask&2)==0 ? lo[v]:hi[v];
                double s=n[u]*a+n[v]*b, nk=n[k], depth=IceWallEntity.SHIELD_HALF_DEPTH/Math.abs(nk);
                lower=Math.max(lower,-s/nk-depth); upper=Math.min(upper,-s/nk+depth);
                // |p|² - (p·n)² <= r², solved for p[k].
                double qa=n[u]*n[u]+n[v]*n[v], qb=-s*nk, qc=a*a+b*b-s*s-radius*radius;
                if (qa<1e-12) { if (qc>0) lower=Double.POSITIVE_INFINITY; }
                else {
                    double det=qb*qb-qa*qc;
                    if (det<0) { lower=Double.POSITIVE_INFINITY; break; }
                    double root=Math.sqrt(det);
                    lower=Math.max(lower,(-qb-root)/qa); upper=Math.min(upper,(-qb+root)/qa);
                }
            }
            if (upper-lower<1e-6) continue;
            lo[k]=lower; hi[k]=upper;
            boxes.add(new AABB(center.x+lo[0],center.y+lo[1],center.z+lo[2],
                    center.x+hi[0],center.y+hi[1],center.z+hi[2]));
        }
        return List.copyOf(boxes);
    }

    static AABB projectileBox(Vec3 center,Vec3 normal,double radius) {
        return new ProjectileDisc(bounds(center,normal,radius),center,normal,radius);
    }

    /** Retain vanilla hit candidate ordering and replace only this entity's ray primitive. */
    private static final class ProjectileDisc extends AABB {
        private final Vec3 center, normal;
        private final double radius;

        ProjectileDisc(AABB broad,Vec3 center,Vec3 normal,double radius) {
            super(broad.minX,broad.minY,broad.minZ,broad.maxX,broad.maxY,broad.maxZ);
            this.center=center;
            this.normal=normal;
            this.radius=radius;
        }

        // The vanilla 0.3-block targeting halo would otherwise block arrows beyond the visible rim.
        @Override public AABB inflate(double margin) { return this; }

        @Override public boolean contains(Vec3 point) { return contains(point.x,point.y,point.z); }

        @Override public boolean contains(double x,double y,double z) {
            Vec3 d=new Vec3(x-center.x,y-center.y,z-center.z);
            return Math.abs(d.dot(normal))<=IceWallEntity.SHIELD_HALF_DEPTH+EPS &&
                    d.cross(normal).lengthSqr()<=radius*radius+EPS;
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
            Vec3 side=d.cross(normal), speed=velocity.cross(normal);
            double a=speed.lengthSqr(), b=side.dot(speed), c=side.lengthSqr()-radius*radius;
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
