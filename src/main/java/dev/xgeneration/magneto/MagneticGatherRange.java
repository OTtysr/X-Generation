package dev.xgeneration.magneto;

/** The one source sphere for both self-banking and gathering an orb. Does not set throw distance. */
final class MagneticGatherRange {
    static final double SCAN_PADDING = .8;
    private MagneticGatherRange() {}

    static double radius(int rank) { return rank >= 3 ? 9.0 : 4.5; }

    static double distanceSqr(double x,double y,double z,double sx,double sy,double sz) {
        double dx=sx-x, dy=sy-y, dz=sz-z;
        return dx*dx+dy*dy+dz*dz;
    }

    static boolean contains(double range,double x,double y,double z,double sx,double sy,double sz) {
        return distanceSqr(x,y,z,sx,sy,sz)<=range*range;
    }

    // For a sphere padded by .8 around the scan center, a center displacement
    // <=.8 guarantees the entire actual (unpadded) sphere is still represented.
    static boolean cacheCovers(double x,double y,double z,double sx,double sy,double sz) {
        return contains(SCAN_PADDING,x,y,z,sx,sy,sz);
    }
}
