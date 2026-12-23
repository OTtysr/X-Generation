package dev.xgeneration.magneto;

/** Pure scalar rules shared by grab budgeting and continuous swept block-body contacts. */
final class MagnetoControlMath {
    private MagnetoControlMath() {}
    // Broadening the targeting ray cannot enlarge the captive-entity grip.
    static int selectionRange(int rank){return rank>=3?48:24;}
    static int maxBlockHoldDistance(int rank){return rank>=3?24:12;}
    static int blockHoldTether(int rank){return maxBlockHoldDistance(rank)+6;}
    static int width(int requested,int rank){return Math.max(1,Math.min(rank>=2?7:3,requested))|1;}
    static int unitCost(int remaining){return 1+(int)Math.min(4,(Math.max(1L,remaining)+119)/120);}
    static int charge(long elapsed){return (int)Math.max(0,Math.min(40,elapsed));}
    static double range(int ticks){return 8+34*charge(ticks)/40d;}
    static double speed(int ticks){return .65+charge(ticks)/40d;}
    private static double unit(double value){return Math.max(0,Math.min(1,value));}
    /** Mass of a depleted material cannot be conjured back by transforming or lifting the assembly. */
    static double gravity(double meanRemaining,double denseFraction,double meanIntegrity){
        return .010+.040*unit(denseFraction)+.036*unit(meanRemaining/300d)+.006*unit(meanIntegrity);
    }
    static float damage(int count,double meanRemaining,int ticks,double speed){
        return (float)Math.min(15,3.1+.70*Math.sqrt(Math.max(1,count))
            +2.2*unit(meanRemaining/300d)+2.4*charge(ticks)/40d+2.1*unit(speed/2.2));
    }
    /** Wear comes only from real block-body/terrain contacts, never from a visual frame. */
    static int wear(float hardness,int remaining,int capacity,int charge,double speed,double separation,
                    double density,long seed){
        if(remaining<=0 || capacity<=0 || !Double.isFinite(speed) || speed<=.00001)return 0;
        if(remaining<=Math.max(1,(int)Math.ceil(capacity*.04)))return remaining;
        if(shatters(hardness,remaining,capacity,charge,speed,separation,density,seed))return remaining;
        double h=Float.isFinite(hardness)?Math.max(0,hardness):10;
        double integrity=unit(remaining/(double)capacity);
        double force=(.014+.08*unit(speed/2.5)+.08*charge(charge)/40d+.025*unit(density))
            *(1.25-.75*unit(h/8))*(1+.4*(1-integrity))/(1+.075*Math.max(0,separation));
        return Math.max(1,Math.min(remaining,(int)Math.ceil(capacity*force)));
    }
    static double ease(double u){u=unit(u);return u*u*(3-2*u);}
    static boolean shatters(float nativeHardness,int remaining,int capacity,int ticks,double speed,
                            double contactDistance,double density,long materialSeed){
        // Stable variation only distinguishes otherwise equivalent cells. Reloading or repeating the same
        // contact cannot reroll the result. Health-loss & Forge claim checks precede calling this function.
        long x=materialSeed;
        x^=x>>>30;x*=0xbf58476d1ce4e5b9L;x^=x>>>27;x*=0x94d049bb133111ebL;x^=x>>>31;
        double variation=((x>>>11)*0x1.0p-53-.5)*.12;
        double strain=.16+.64*charge(ticks)/40d+.18*unit((speed-.45)/1.55)
            +.13/(1+Math.max(0,contactDistance)*.55)+.045*unit(density)+variation;
        double hardness=Math.max(0,Float.isFinite(nativeHardness)?nativeHardness:30);
        double integrity=unit(remaining/(double)Math.max(1,capacity));
        double resistance=.20+.48*unit(hardness/6d)*(.4+.6*integrity)
            +.31*integrity+.14*unit(remaining/300d);
        return strain>=resistance;
    }
    /** Intersection of a segment with an already volume-expanded box; returns 2 for a miss.
     *  Tangency while moving parallel/away must not glue a carried wall to a floor or ceiling. */
    static double contact(double x,double y,double z,double dx,double dy,double dz,
                          double minX,double minY,double minZ,double maxX,double maxY,double maxZ){
        double lo=0,hi=1;
        if(Math.abs(dx)<1e-12){if(x<=minX||x>=maxX)return 2;}
        else {double a=(minX-x)/dx,b=(maxX-x)/dx;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));}
        if(Math.abs(dy)<1e-12){if(y<=minY||y>=maxY)return 2;}
        else {double a=(minY-y)/dy,b=(maxY-y)/dy;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));}
        if(Math.abs(dz)<1e-12){if(z<=minZ||z>=maxZ)return 2;}
        else {double a=(minZ-z)/dz,b=(maxZ-z)/dz;lo=Math.max(lo,Math.min(a,b));hi=Math.min(hi,Math.max(a,b));}
        return lo<=hi && hi>1e-12?lo:2;
    }
}
