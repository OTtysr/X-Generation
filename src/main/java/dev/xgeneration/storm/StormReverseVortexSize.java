package dev.xgeneration.storm;

/** Shared sizing for both the real wind volume and its appearance. */
final class StormReverseVortexSize {
    static final int MAX_CHARGE=400;  // 20 seconds at 20 ticks/sec
    static final double MODEL_RADIUS=7.5, MODEL_HEIGHT=8.5;
    static final double MIN_RADIUS=11.0, MAX_RADIUS=17.0, MAX_RADIUS_TWO=20.0;
    static final double MIN_HEIGHT=8.5, MAX_HEIGHT=14.5, MAX_HEIGHT_TWO=18.0;

    private StormReverseVortexSize() {}

    static int ticks(long elapsed) { return (int)Math.max(0,Math.min(elapsed,MAX_CHARGE)); }

    static double radius(double elapsed) { return radius(elapsed,false); }

    static double radius(double elapsed,boolean upgraded) {
        return linear(elapsed,MIN_RADIUS,upgraded ? MAX_RADIUS_TWO : MAX_RADIUS);
    }

    static double height(double elapsed) { return height(elapsed,false); }

    static double height(double elapsed,boolean upgraded) {
        return linear(elapsed,MIN_HEIGHT,upgraded ? MAX_HEIGHT_TWO : MAX_HEIGHT);
    }

    static final int MIN_DURATION=200, MAX_DURATION=360, MAX_DURATION_TWO=400;
    static final int MIN_COST=22, MAX_COST=40;
    static final int ELECTRIC_TICKS=40, ELECTRIC_RECHARGE_TICKS=20;

    static int duration(double elapsed) { return duration(elapsed,false); }

    static int duration(double elapsed,boolean upgraded) {
        return (int)Math.round(linear(elapsed,MIN_DURATION,upgraded ? MAX_DURATION_TWO : MAX_DURATION));
    }

    static int cost(double elapsed) { return (int)Math.round(linear(elapsed,MIN_COST,MAX_COST)); }

    static double spin(double elapsed) { return linear(elapsed,1,1.65); }

    static double modelWall(double u) {
        return 1.28+3.55*Math.pow(u,1.75)+.64*Math.exp(-8*u)+.16*Math.sin(12*u);
    }

    static double modelSpineX(double seed,double age,double u) {
        return u*u*(.88*Math.sin(seed+.055*age+u*2.46)+.46*Math.sin(u*5.2-age*.035));
    }

    static double modelSpineZ(double seed,double age,double u) {
        return u*u*(.82*Math.cos(seed+.049*age+u*2.10)+.39*Math.sin(u*4.5+age*.029));
    }

    static double seedAngle(int owner,long start) {
        long hash=start*1140071481932319845L+(long)owner*293526911L;
        return (hash>>>48)*(Math.PI*2/65536.0);
    }

    private static double linear(double elapsed,double base,double full) {
        double ratio=Math.max(0,Math.min(elapsed,MAX_CHARGE))/MAX_CHARGE;
        return base+(full-base)*ratio;
    }
}