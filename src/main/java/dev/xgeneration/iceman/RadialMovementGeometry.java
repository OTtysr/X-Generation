package dev.xgeneration.iceman;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Movement geometry for the exact individually rendered ice shards. Each narrow
 * height band is covered by small strips of its swept convex footprint, not a
 * single oversized rectangular collision. No artificial field or target lock.
 */
final class RadialMovementGeometry {
    static final double HEIGHT_STEP=.16, STRIP_STEP=.10;
    // Adapt resolution rather than omitting high sections. Four shards each
    // have at most 40 bands, each at most 12 strips: a hard cap of 1920 boxes.
    static final int MAX_BANDS_PER_SHARD=40, MAX_STRIPS_PER_BAND=12;
    private static final double EPS=1e-7;
    private record Point(double x,double z) {}
    /** Boxes are height-cached; unmodified VoxelShapes are cached lazily on contact. */
    static final class Strip {
        final AABB box;
        private VoxelShape shape;
        Strip(AABB box){this.box=box;}
        VoxelShape shape(){
            if(shape==null)shape=Shapes.create(box);
            return shape;
        }
    }
    private RadialMovementGeometry() {}

    /** The section vertices travel linearly between these lower/upper samples. */
    static void addBand(List<Strip> out,Vec3[] lower,Vec3[] upper) {
        double bottom=lower[0].y, top=upper[0].y;
        if(top-bottom<=EPS)return;
        var points=new ArrayList<Point>(lower.length+upper.length);
        for(Vec3 p:lower)points.add(new Point(p.x,p.z));
        for(Vec3 p:upper)points.add(new Point(p.x,p.z));
        List<Point> hull=hull(points);
        if(hull.size()<3)return;
        double minZ=Double.POSITIVE_INFINITY,maxZ=Double.NEGATIVE_INFINITY;
        for(Point p:hull){minZ=Math.min(minZ,p.z);maxZ=Math.max(maxZ,p.z);}
        if(maxZ-minZ<=EPS)return;
        int strips=Math.max(1,Math.min(MAX_STRIPS_PER_BAND,(int)Math.ceil((maxZ-minZ)/STRIP_STEP)));
        for(int s=0;s<strips;s++){
            double lo=minZ+(maxZ-minZ)*s/strips;
            double hi=minZ+(maxZ-minZ)*(s+1)/strips;
            double minX=Double.POSITIVE_INFINITY,maxX=Double.NEGATIVE_INFINITY;
            for(int i=0;i<hull.size();i++){
                Point a=hull.get(i),b=hull.get((i+1)%hull.size());
                if(a.z>=lo-EPS && a.z<=hi+EPS){minX=Math.min(minX,a.x);maxX=Math.max(maxX,a.x);}
                if(Math.abs(b.z-a.z)<=EPS)continue;
                if(lo>=Math.min(a.z,b.z) && lo<=Math.max(a.z,b.z)){
                    double x=a.x+(b.x-a.x)*(lo-a.z)/(b.z-a.z);
                    minX=Math.min(minX,x);maxX=Math.max(maxX,x);
                }
                if(hi>=Math.min(a.z,b.z) && hi<=Math.max(a.z,b.z)){
                    double x=a.x+(b.x-a.x)*(hi-a.z)/(b.z-a.z);
                    minX=Math.min(minX,x);maxX=Math.max(maxX,x);
                }
            }
            if(maxX-minX>EPS)out.add(new Strip(new AABB(minX,bottom,lo,maxX,top,hi)));
        }
    }

    /** Small monotone-chain hull; a collapsing apex may contain repeated vertices. */
    private static List<Point> hull(List<Point> points) {
        points.sort(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::z));
        var distinct=new ArrayList<Point>(points.size());
        for(Point p:points) {
            if(distinct.isEmpty()){distinct.add(p);continue;}
            Point last=distinct.get(distinct.size()-1);
            if(Math.abs(last.x-p.x)>EPS || Math.abs(last.z-p.z)>EPS)distinct.add(p);
        }
        if(distinct.size()<3)return distinct;
        var result=new ArrayList<Point>(distinct.size()*2);
        for(Point p:distinct){
            while(result.size()>=2 && cross(result.get(result.size()-2),result.get(result.size()-1),p)<=EPS*EPS)
                result.remove(result.size()-1);
            result.add(p);
        }
        int lower=result.size();
        for(int i=distinct.size()-2;i>=0;i--){
            Point p=distinct.get(i);
            while(result.size()>lower && cross(result.get(result.size()-2),result.get(result.size()-1),p)<=EPS*EPS)
                result.remove(result.size()-1);
            result.add(p);
        }
        result.remove(result.size()-1);
        return result;
    }

    private static double cross(Point o,Point a,Point b){
        return (a.x-o.x)*(b.z-o.z)-(a.z-o.z)*(b.x-o.x);
    }

    /**
     * For a living body already intersected by ice growth, preserve the volume
     * it actually occupies. It may retreat into any real opening, but cannot
     * acquire extra ice volume by clipping through an already-overlapping box.
     * This is purely shape subtraction; no forced movement or position update.
     */
    static void append(Strip strip,AABB volume,AABB occupied,List<VoxelShape> shapes){
        AABB ice=strip.box;
        if(!ice.intersects(volume))return;
        if(occupied==null || !ice.intersects(occupied)){
            shapes.add(strip.shape());return;
        }
        double x0=Math.max(ice.minX,occupied.minX),x1=Math.min(ice.maxX,occupied.maxX);
        double y0=Math.max(ice.minY,occupied.minY),y1=Math.min(ice.maxY,occupied.maxY);
        double z0=Math.max(ice.minZ,occupied.minZ),z1=Math.min(ice.maxZ,occupied.maxZ);
        // Six non-overlapping slabs are the exact difference of two AABBs.
        part(shapes,volume,ice.minX,ice.minY,ice.minZ,x0,ice.maxY,ice.maxZ);
        part(shapes,volume,x1,ice.minY,ice.minZ,ice.maxX,ice.maxY,ice.maxZ);
        part(shapes,volume,x0,ice.minY,ice.minZ,x1,y0,ice.maxZ);
        part(shapes,volume,x0,y1,ice.minZ,x1,ice.maxY,ice.maxZ);
        part(shapes,volume,x0,y0,ice.minZ,x1,y1,z0);
        part(shapes,volume,x0,y0,z1,x1,y1,ice.maxZ);
    }

    private static void part(List<VoxelShape> out,AABB volume,double x0,double y0,double z0,
                             double x1,double y1,double z1){
        if(x1-x0<=EPS || y1-y0<=EPS || z1-z0<=EPS)return;
        AABB box=new AABB(x0,y0,z0,x1,y1,z1);
        if(box.intersects(volume))out.add(Shapes.create(box));
    }
}
