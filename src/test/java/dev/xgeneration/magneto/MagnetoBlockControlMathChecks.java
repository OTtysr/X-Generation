package dev.xgeneration.magneto;

public final class MagnetoBlockControlMathChecks {
    private static int checks;
    private static void near(double actual,double expected,String name){
        checks++;if(Math.abs(actual-expected)>1e-8)throw new AssertionError(name+": "+actual+" != "+expected);
    }
    public static void main(String[] args){
        for(int i=-4;i<=42;i++){
            near(MagnetoControlMath.width(i,1),(Math.max(1,Math.min(i,3))|1),"tier1 width");
            near(MagnetoControlMath.width(i,2),(Math.max(1,Math.min(i,7))|1),"tier2 width");
        }
        for(int i=1;i<=601;i++)near(MagnetoControlMath.unitCost(i),1+Math.min(4,(i-1)/120+1),"unit price");
        near(MagnetoControlMath.unitCost(Integer.MAX_VALUE),5,"overflow");
        for(int i=1;i<=49;i++){
            if(MagnetoControlMath.damage(i,300,40,2)>15 || MagnetoControlMath.damage(i,1,0,.65)<=0)throw new AssertionError("force budget");
            if(i>1 && MagnetoControlMath.damage(i,60,10,1)<MagnetoControlMath.damage(i-1,60,10,1))throw new AssertionError("mass monotonicity");
        }
        for(int seed=-100;seed<=100;seed++){
            if(MagnetoControlMath.shatters(5,300,300,4,.75,0,1,seed))throw new AssertionError("near/full diamond resists short throw");
            if(MagnetoControlMath.shatters(1.5f,4,4,4,.75,0,.01,seed))throw new AssertionError("short throw stone intact");
            if(!MagnetoControlMath.shatters(1.5f,4,4,40,1.65,0,.01,seed))throw new AssertionError("charged stone shatters");
            if(!MagnetoControlMath.shatters(5,1,300,40,1.65,0,.01,seed))throw new AssertionError("drained diamond shatters");
            checks+=4;
        }
        for(int high=0;high<=20;high++){
            double f=high/20d,g=MagnetoControlMath.gravity(3+297*f,f,.90);
            if(high>0 && !(g>MagnetoControlMath.gravity(3+297*(f-.05),f-.05,.90)))throw new AssertionError("monotone increasing fall with heavy fraction incl 60%");
            near(g,.010+.040*f+.036*(3+297*f)/300+.006*.9,"linear gravity");
        }
        near(MagnetoControlMath.contact(0,0,0,3,0,0,1,-1,-1,1.04,1,1),1./3,"thin wall swept through");
        near(MagnetoControlMath.contact(0,1,0,3,0,0,1,-1,-1,1.04,1,1),2,"parallel grazing");
        near(MagnetoControlMath.contact(1,0,0,-3,0,0,1,-1,-1,2,1,1),2,"away from wall");
        near(MagnetoControlMath.contact(1,0,0,3,0,0,1,-1,-1,2,1,1),0,"into wall");
        near(MagnetoControlMath.contact(2.5,0,0,-3,0,0,1,-1,-1,2,1,1),1./6,"negative axis");
        near(MagnetoControlMath.contact(1.5,0,0,-3,0,0,1,-1,-1,2,1,1),0,"starts in occupied box");
        near(MagnetoControlMath.contact(0,0,0,1,1,1,1,1,1,2,2,2),1,"diagonal");
        near(MagnetoControlMath.contact(0,0,0,1,.5,1,1,1,1,2,2,2),2,"short diagonal");
        for(int ticks=-2;ticks<=64;ticks++){
            double range=MagnetoControlMath.range(ticks),speed=MagnetoControlMath.speed(ticks),travelled=0;
            near(range,8+Math.max(0,Math.min(40,ticks))*.85,"linear range");
            near(speed,.65+Math.max(0,Math.min(40,ticks))*.025,"linear speed");
            for(int t=0;t<80 && travelled<range;t++)travelled+=Math.min(speed,range-travelled);
            near(travelled,range,"final segment capped (not rounded tick count)");
        }
        for(int seed=-32;seed<=32;seed++){
            int wall=MagnetoControlMath.wear(5,223,300,4,.74,0,.6,seed);
            if(wall<1||wall>=223)throw new AssertionError("surviving hard wall impact wears");
            if(MagnetoControlMath.wear(5,1,300,0,.07,4,.6,seed)!=1)throw new AssertionError("near-empty shatters on ground/side/body contact");
            if(MagnetoControlMath.wear(5,223,300,4,0,0,.6,seed)!=0)throw new AssertionError("no contact no wear");
            checks+=3;
        }
        near(MagnetoControlMath.ease(0),0,"lift start");near(MagnetoControlMath.ease(1),1,"lift finish");
        near(MagnetoControlMath.ease(.5),.5,"lift midpoint");
        double radius=.495;
        near(MagnetoControlMath.contact(0,.6,0,2,0,0,1-radius,-.1-radius,-1-radius,1.01+radius,.2+radius,1+radius),
            (1-radius)/2,"block rim collision even on centerline miss");
        System.out.println("PASS "+checks+" scalar assertions, plus 49 damage ceiling checks");
    }
}
