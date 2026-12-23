package dev.xgeneration.magneto;

import java.util.HashSet;
import java.util.Set;

/** Pure numeric check for server source range and padded scan coverage. No game instance. */
public final class MagnetoGatherRangeChecks {
    public static void main(String[] args) {
        check(MagneticGatherRange.radius(1)==4.5,"level 1");
        check(MagneticGatherRange.radius(2)==4.5,"level 2");
        check(MagneticGatherRange.radius(3)==9,"level 3");
        check(!inside(2,7,0,0) && inside(3,7,0,0),"7 blocks rank boundary");
        check(inside(1,4.5,0,0) && !inside(2,4.500001,0,0),"lower inclusive boundary");
        check(inside(3,9,0,0) && !inside(3,9.000001,0,0),"upper inclusive boundary");
        check(inside(3,0,9,0) && !inside(3,0,9.01,0),"vertical spherical boundary");
        check(!inside(3,7,7,0) && inside(3,6,6,0),"diagonal is not cubic");
        check(inside(3,3,-4,7) && !inside(3,4,-5,7),"three dimensions");
        check(MagneticGatherRange.cacheCovers(0,0,0,.8,0,0),"padding inclusive");
        check(!MagneticGatherRange.cacheCovers(0,0,0,.8000001,0,0),"movement invalidation");
        check(!MagneticGatherRange.cacheCovers(0,0,0,.55,.55,.55),"diagonal movement invalidation");
        // The column-based cache visits exactly the same centers as a brute-force sphere,
        // including negative/chunk-edge coordinates and height-limited columns.
        for (int rank=1;rank<=3;rank++) for (double[] c : new double[][]{
                {0,.9,0},{-.65,.31,-.91},{15.99,63.3,16.01},{-16.001,-63.9,-.01},{300.37,319.99,20.45}}) {
            double radius=MagneticGatherRange.radius(rank)+MagneticGatherRange.SCAN_PADDING;
            check(columns(c,radius).equals(brute(c,radius)),"column sphere equals brute rank "+rank);
        }
        System.out.println("PASS: 27 gather rank/range/padding/column-sphere assertions");
    }
    private static boolean inside(int rank,double x,double y,double z) {
        return MagneticGatherRange.contains(MagneticGatherRange.radius(rank),0,0,0,x,y,z);
    }
    private record Cell(int x,int y,int z) {}
    private static Set<Cell> columns(double[] c,double r) {
        var cells = new HashSet<Cell>();
        int minX=(int)Math.ceil(c[0]-r-.5),maxX=(int)Math.floor(c[0]+r-.5);
        int minZ=(int)Math.ceil(c[2]-r-.5),maxZ=(int)Math.floor(c[2]+r-.5);
        for (int cx=minX>>4;cx<=maxX>>4;cx++) for (int cz=minZ>>4;cz<=maxZ>>4;cz++)
            for (int x=Math.max(minX,cx<<4);x<=Math.min(maxX,(cx<<4)+15);x++)
                for (int z=Math.max(minZ,cz<<4);z<=Math.min(maxZ,(cz<<4)+15);z++) {
                    double dx=x+.5-c[0],dz=z+.5-c[2];
                    double dySqr=r*r-dx*dx-dz*dz;
                    if (dySqr<0) continue;
                    double dy=Math.sqrt(dySqr);
                    for(int y=Math.max(-64,(int)Math.ceil(c[1]-dy-.5));y<=Math.min(319,(int)Math.floor(c[1]+dy-.5));y++)
                        check(cells.add(new Cell(x,y,z)),"no duplicated cache cell");
                }
        return cells;
    }
    private static Set<Cell> brute(double[] c,double r) {
        var cells=new HashSet<Cell>();
        int n=(int)Math.ceil(r+1);
        int ox=(int)Math.floor(c[0]),oy=(int)Math.floor(c[1]),oz=(int)Math.floor(c[2]);
        for (int x=ox-n;x<=ox+n;x++) for(int y=Math.max(-64,oy-n);y<=Math.min(319,oy+n);y++)
            for(int z=oz-n;z<=oz+n;z++)
                if (MagneticGatherRange.contains(r,c[0],c[1],c[2],x+.5,y+.5,z+.5)) cells.add(new Cell(x,y,z));
        return cells;
    }
    private static void check(boolean condition,String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}

