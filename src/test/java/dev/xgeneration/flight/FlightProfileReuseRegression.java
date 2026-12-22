package dev.xgeneration.flight;

import java.io.DataOutputStream;
import java.lang.reflect.RecordComponent;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/** Standalone simulation test. Test profiles have no registration, file assets, power or network session. */
public final class FlightProfileReuseRegression {
    private static ResourceLocation id(String path) { return ResourceLocation.fromNamespaceAndPath("xgen_qa", path); }
    private static void check(boolean ok, String why) { if (!ok) throw new AssertionError(why); }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--trace".equals(args[0])) {
            try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                for (FlightProfile p : new FlightProfile[]{FlightProfile.angel(), FlightProfile.archangel()})
                    for (int exercise = 0; exercise < 8; ++exercise) trace(out,p,exercise);
            }
            System.out.println("TRACE 2 characters x 8 exercises x 192 ticks = 3072 complete ticks");
            return;
        }
        validateCopy();
        FlightProfile base=FlightProfile.angel(), custom=base.derive(id("quiet_glider"))
                .cruiseSpeed(0.48).maxDiveSpeed(1.0).steering(3.6,0.013,0.011)
                .allowBurst(false).allowUpdraft(false).build();
        check(custom.id().equals(id("quiet_glider")) && !base.id().equals(custom.id()),"separate identity");
        check(base.allowBurst() && base.allowUpdraft() && base.cruiseSpeed()==0.72, "original immutable");
        double fast=cruise(base), slow=cruise(custom);
        check(fast>slow*1.35 && slow>0.35 && slow<=0.48,"independent cruise");
        FlightInput burst=new FlightInput(false,false,false,true,0,0,false,false,0,0);
        var airborne=FlightSnapshot.IDLE.withAngleAndState(FlightState.GLIDE,.48f,0,0,0,0,0,.8f,0,0,0,0);
        check(step(base,airborne,new Vec3(0,0,.48),burst,false,false).triggeredBurst(),"base burst");
        check(!step(custom,airborne,new Vec3(0,0,.48),burst,false,false).triggeredBurst(),"custom burst off");
        FlightInput launch=new FlightInput(true,true,true,false,0,0,true,false,0,0);
        check(step(base,FlightSnapshot.IDLE,Vec3.ZERO,launch,true,false).triggeredUpdraft(),"base launch");
        check(!step(custom,FlightSnapshot.IDLE,Vec3.ZERO,launch,true,false).triggeredUpdraft(),"custom launch off");
        System.out.printf(java.util.Locale.ROOT,
                "PASS all %d components; third profile cruise %.4f vs Angel %.4f, burst and updraft independently disabled%n",
                FlightProfile.class.getRecordComponents().length,slow,fast);
    }

    private static void validateCopy() throws Exception {
        RecordComponent[] fields=FlightProfile.class.getRecordComponents();
        Class<?>[] types=new Class<?>[fields.length];
        Object[] values=new Object[fields.length];
        FlightProfile angel=FlightProfile.angel();
        for (int i=0;i<fields.length;i++) {
            Class<?> t=types[i]=fields[i].getType();
            Object ref=fields[i].getAccessor().invoke(angel);
            if (t==ResourceLocation.class) values[i]=id("all_fields");
            else if (t==double.class) values[i]=0.113579+i*.000991;
            else if (t==float.class) values[i]=(float)(0.5173+i*.002);
            else if (t==int.class) values[i]=591+i;
            else if (t==boolean.class) values[i]=!(Boolean)ref;
            else throw new AssertionError("Add regression sentinel for "+t);
        }
        FlightProfile src=FlightProfile.class.getDeclaredConstructor(types).newInstance(values);
        FlightProfile copy=src.derive(id("copy")).build();
        for (RecordComponent f : fields) {
            Object wanted=f.getName().equals("id") ? id("copy") : f.getAccessor().invoke(src);
            check(wanted.equals(f.getAccessor().invoke(copy)),"copy lost "+f.getName());
        }
        for (FlightProfile p : new FlightProfile[]{angel,FlightProfile.archangel()})
            check(p.derive(id("new")).build().derive(p.id()).build().equals(p),"published preset round trip");
    }

    private static double cruise(FlightProfile p) {
        FlightSnapshot s=FlightSnapshot.IDLE; Vec3 v=Vec3.ZERO;
        for(int i=0;i<120;i++) {
            var input=new FlightInput(i==0,i==0,false,false,1,0,false,false,0,0);
            var next=step(p,s,v,input,false,false); s=next.snapshot();v=next.velocity();
        }
        return v.length();
    }
    private static AeroPhysicsSolver.StepResult step(FlightProfile p,FlightSnapshot s,Vec3 v,FlightInput in,boolean g,boolean water){
        return AeroPhysicsSolver.step(p,s,v,in,g,water,FlightMode.COMBAT_STABLE,.05f);
    }

    // Reusable byte-level oracle: same compiled test on the accepted and candidate engines.
    // Includes the full snapshot, vector, action flags and integrated position for every tick.
    private static void trace(DataOutputStream out, FlightProfile p,int track) throws Exception {
        var s=FlightSnapshot.IDLE; Vec3 v=Vec3.ZERO,pos=Vec3.ZERO; boolean wasHeld=false;
        java.util.Random rng=new java.util.Random(0x6c195L+track);
        for(int t=0;t<192;t++) {
            int f=t%96;
            boolean g=t==0||t==96, water=track==7 && f>=83&&f<89;
            boolean held=f<5 || track==0 && f<66 || track==6&&rng.nextInt(17)==0;
            boolean brake=g || track==4&&f>26&&f<78 || track==6&&rng.nextInt(13)==0;
            boolean burst=track==5&&(f==16||f==17||f==48||f==70);
            float forward=track<=2||track==5 ? 1 : track==4&&f>54 ? 1 : track==6 ? rng.nextInt(3)-1 : 0;
            float strafe=track==2||track==4 ? (f<28 ? -1 : f<62 ? 1 : 0) : track==6 ? rng.nextInt(3)-1 : 0;
            float pitch=track==3 ? (f<42 ? 65 : -65) : track==4 ? 42 : track==6 ? rng.nextInt(139)-69 : 0;
            float yaw=track==2 ? (f<22 ? 1 : f<55 ? 96 : -127) : track==6 ? rng.nextInt(360)-180 : 0;
            boolean sprint=(track==1||track==5)&&f>=30;
            var in=new FlightInput(held&&!wasHeld,held,brake,burst,forward,strafe,brake,sprint,yaw,pitch);
            wasHeld=held;
            var next=AeroPhysicsSolver.step(p,s,v,in,g,water,
                    (t<96 ? FlightMode.COMBAT_STABLE : FlightMode.AEROBATIC_ROLL), .05f);
            s=next.snapshot(); v=next.velocity();
            if(track==5 && (f==20||f==62)) {
                Vec3 displaced=(f==20 ? new Vec3(v.x,0,v.z) : new Vec3(0,v.y,v.z));
                pos=pos.add(displaced); v=AeroPhysicsSolver.clampBlockedVelocity(v,displaced,p);
                s=s.withAngleAndState(s.state(),(float)v.length(),(float)v.y,s.pitchDeg(),s.yawDeg(),s.bankDeg(),
                        s.flapPhase(),s.spread(),s.sweepBack(),s.brakeBlend(),s.hoverBlend(),s.flapPulse());
            } else pos=pos.add(v);
            for(RecordComponent c:FlightSnapshot.class.getRecordComponents()) {
                Object val=c.getAccessor().invoke(s);
                if(val instanceof Float x)out.writeInt(Float.floatToRawIntBits(x));
                else if(val instanceof Integer x)out.writeInt(x);
                else if(val instanceof FlightState x)out.writeInt(x.ordinal());
                else throw new AssertionError(c);
            }
            for(double d:new double[]{v.x,v.y,v.z,pos.x,pos.y,pos.z})out.writeLong(Double.doubleToRawLongBits(d));
            out.writeBoolean(next.triggeredFlap());out.writeBoolean(next.triggeredUpdraft());out.writeBoolean(next.triggeredBrake());
            out.writeBoolean(next.triggeredBurst());out.writeBoolean(next.suppressFallDamage());
        }
    }
}
