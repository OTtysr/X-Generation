package dev.xgeneration.storm;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** World-space ion wake, launch recoil and impact for Storm's Thunder Dash. */
final class StormInfusionDashFx {
    private static final Vec3 UP=new Vec3(0,1,0), NORTH=new Vec3(0,0,1), RIGHT=new Vec3(1,0,0);
    private static final int CYAN=0x41c8ff, ICE=0xa6ebff, WHITE=0xf2fdff, VIOLET=0x8270f8;
    private static final double TAU=Math.PI*2, MAX_DISTANCE=72;
    private static final int MAX_ACTORS=32;
    private static final Map<Integer,Trail> ACTORS=new HashMap<>();
    private static WeakReference<ClientLevel> world=new WeakReference<>(null);

    private record Trail(double distance,long seen) {}
    private record Wake(Vec3 a,Vec3 b,float strength,double distance,int entity) {}
    private record Burst(Vec3 origin,Vec3 axis,float strength,long tick,int entity) {}

    private StormInfusionDashFx() {}

    private static void switchLevel(ClientLevel current) {
        if(world.get()==current) return;
        world=new WeakReference<>(current);
        ACTORS.clear();
    }

    static void accept(StormInfusionFx.Cue cue) {
        ClientLevel level=Minecraft.getInstance().level;
        switchLevel(level);
        if(level==null || !finite(cue.a()) || !finite(cue.b()) || !Float.isFinite(cue.strength())) return;
        float strength=Mth.clamp(cue.strength(),0f,1f);
        long now=level.getGameTime();
        ACTORS.values().removeIf(trail->now-trail.seen>24);
        switch(cue.kind()) {
            case DASH_START -> {
                if(ACTORS.size()>=MAX_ACTORS) ACTORS.clear();
                ACTORS.put(cue.entity(),new Trail(0,now));
                burst(cue.a(),cue.b(),strength,now,cue.entity(),false);
            }
            case DASH_STEP -> {
                double len=cue.a().distanceTo(cue.b());
                if(len<.035 || len>4.8) return;
                if(ACTORS.size()>=MAX_ACTORS && !ACTORS.containsKey(cue.entity())) ACTORS.clear();
                Trail trail=ACTORS.get(cue.entity());
                double distance=trail==null?0:trail.distance;
                Wake wake=new Wake(cue.a(),cue.b(),strength,distance,cue.entity());
                StormInfusionVisuals.add(12,(paint,t)->{
                    if(wake.a.distanceToSqr(paint.camera())<MAX_DISTANCE*MAX_DISTANCE)
                        wake(paint,wake,t*12,ownFirstPerson(wake.entity));
                });
                ACTORS.put(cue.entity(),new Trail(distance+len,now));
            }
            case DASH_HIT -> {
                ACTORS.remove(cue.entity());
                burst(cue.a(),cue.b(),strength,now,cue.entity(),true);
            }
            default -> { }
        }
    }

    private static void burst(Vec3 origin,Vec3 dir,float strength,long tick,int entity,boolean impact) {
        Burst burst=new Burst(origin,dir.lengthSqr()>.001?dir.normalize():NORTH,strength,tick,entity);
        int life=impact?19:13;
        StormInfusionVisuals.add(life,(paint,t)->{
            if(burst.origin.distanceToSqr(paint.camera())>=MAX_DISTANCE*MAX_DISTANCE) return;
            if(impact) impact(paint,burst,t*life,ownFirstPerson(entity));
            else launch(paint,burst,t*life,ownFirstPerson(entity));
        });
    }

    private static boolean ownFirstPerson(int owner) {
        Minecraft mc=Minecraft.getInstance();
        return mc.player!=null && mc.player.getId()==owner && mc.options.getCameraType().isFirstPerson();
    }

    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static double unit(double value) { return Mth.clamp(value,0,1); }
    private static double fall(double time,double life) { return 1-unit(time/life); }
    private static double out(double x) { return 1-Math.pow(1-unit(x),3); }

    // Rolled orthogonal frame; a horizontal look and a vertical dive both get a valid cross section.
    private record Frame(Vec3 axis,Vec3 r,Vec3 u) {
        static Frame of(Vec3 dir) {
            Vec3 axis=dir.normalize(), r=axis.cross(Math.abs(axis.y)<.91?UP:RIGHT).normalize();
            return new Frame(axis,r,r.cross(axis).normalize());
        }
        Vec3 polarOffset(double angle,double x,double y) {
            return r.scale(Math.cos(angle)*x).add(u.scale(Math.sin(angle)*y));
        }
    }

    private static void wake(StormInfusionVisuals.Painter draw,Wake w,double age,boolean first) {
        if(age<0 || age>=12) return;
        Vec3 delta=w.b.subtract(w.a);
        double len=delta.length();
        Frame f=Frame.of(delta);
        double near=w.a.distanceToSqr(draw.camera());
        double strength=.65+w.strength*.35, fade=fall(age,12);
        double expansion=1+.55*(1-fade);
        int steps=near>28*28?3:5, strands=near>33*33?2:3;
        // The analytic centerline lingers in world space. A longer apparent braid emerges
        // from continuous local phase rather than a short light streak restarted each packet.
        draw.glow(w.a,w.b,.68*strength,CYAN,(float)((first?.09:.32)*fade*fade));
        light(draw,w.a,w.b,.093*strength,0.75*fade*fade,first,ICE);
        for(int lane=0;lane<strands;lane++) {
            Vec3 last=null;
            double phase=lane*TAU/3+w.entity*.23-age*.23;
            for(int i=0;i<=steps;i++) {
                double t=i/(double)steps;
                double travel=w.distance+len*t;
                double angle=phase+.57*Math.sin(travel*.49+lane*.88)+.13*Math.sin(travel*2.4+lane*1.3);
                double breathing=.80+.20*Math.cos(2.3*travel+lane*1.9);
                double ir=.43*strength*breathing*expansion;
                Vec3 point=w.a.add(delta.scale(t)).add(f.polarOffset(angle,ir,ir*.77));
                if(last!=null) {
                    double pulse=.78+.22*Math.sin(travel*6.3-lane*1.7+age*.35);
                    double opacity=fade*fade*pulse;
                    light(draw,last,point,.054*strength,opacity*.96,first,lane==2?VIOLET:CYAN);
                }
                last=point;
            }
        }
        // Short slips peel off either edge, instead of filling the whole wake with fog.
        if(near<24*24 && age<8) {
            for(int i=0;i<2;i++){
                double angle=(w.distance*.82+w.entity*.87+i*2.1)%TAU;
                Vec3 offset=f.polarOffset(angle,.2+age*.044,.18+age*.035);
                Vec3 p=w.a.lerp(w.b,.25+i*.45).add(offset).subtract(f.axis.scale(age*.06));
                Vec3 q=p.add(offset.scale(.44)).subtract(f.axis.scale(.22+age*.046));
                light(draw,p,q,.018,fall(age,8)*.55,first,i==0?ICE:VIOLET);
            }
        }
    }

    private static void launch(StormInfusionVisuals.Painter draw,Burst b,double age,boolean first) {
        if(age<0 || age>=13) return;
        Frame f=Frame.of(b.axis);
        double strength=.72+b.strength*.48;
        double p=out(age/9);
        Vec3 rear=b.origin.subtract(b.axis.scale(.1+p*.8));
        flare(draw,f,b,age,9.8,strength,first,false);
        if(age>=1.25) flare(draw,f,b,age-1.25,9.5,strength*.71,first,false);
        // A white engine core stays confined to the take-off direction.
        light(draw,b.origin.add(b.axis.scale(.38)),rear.subtract(b.axis.scale(.30+.65*p)),
                .118*strength,fall(age,7)*.91,first,CYAN);
        draw.glow(b.origin,b.origin.subtract(b.axis.scale(.9+1.1*p)),.76,CYAN,
                (float)((first?.09:.37)*fall(age,9)));
        rays(draw,f,b,b.origin,age,12,10,.86,false,first);
    }

    private static void impact(StormInfusionVisuals.Painter draw,Burst b,double age,boolean first) {
        if(age<0 || age>=19) return;
        Frame f=Frame.of(b.axis);
        double strength=.78+.44*b.strength;
        flare(draw,f,b,age,13.6,strength,first,true);
        if(age>=2.3) flare(draw,f,b,age-2.3,13.2,strength*.64,first,true);
        if(age<7) {
            // Tiny white crack at the contact point followed by a brief axial flare.
            double f0=fall(age,7), length=.2+.74*out(age/5);
            light(draw,b.origin.subtract(f.axis.scale(length*.72)),b.origin.add(f.axis.scale(length)),
                    .142*strength,f0*.93,first,ICE);
            light(draw,b.origin.subtract(f.u.scale(length*.45)),b.origin.add(f.u.scale(length*.55)),
                    .068*strength,f0*.84,first,CYAN);
        }
        draw.glow(b.origin.subtract(f.axis.scale(.48)),b.origin.add(f.axis.scale(1.20)),1.07,CYAN,
                (float)((first?.12:.45)*fall(age,7)));
        rays(draw,f,b,b.origin,age,17,16,1.55,true,first);
    }

    /** Open asymmetric forks: all branches follow the engine or impact direction, never close. */
    private static void flare(StormInfusionVisuals.Painter draw,Frame f,Burst b,double age,double life,
                              double scale,boolean first,boolean forward) {
        double fade=fall(age,life);
        if(fade<=0) return;
        double spread=.30+.70*out(age/8);
        for(int i=0;i<(forward?7:5);i++) {
            double delay=(i%3)*.33, t=age-delay;
            if(t<0 || t>=life) continue;
            double jitter=Math.sin(i*7.28+b.entity*.61+b.tick*.31);
            double side=(i%2==0?1:-1)*(.29+(i/2)*.24+Math.abs(jitter)*.38);
            double lift=Math.sin(i*2.44+b.entity*.19)*.59+(forward?.26:.05);
            double reach=(forward?1.54:-1.62)*(i%3==0?1.18:.81)+jitter*.34;
            Vec3 root=b.origin.add(f.r.scale(side*.10)).add(f.u.scale(lift*.11));
            Vec3 knee=root.add(f.axis.scale(reach*spread*scale*.43))
                    .add(f.r.scale(side*spread*scale*.72)).add(f.u.scale(lift*spread*scale*.38));
            Vec3 nick=knee.add(f.axis.scale(reach*spread*scale*.20))
                    .subtract(f.r.scale(side*spread*scale*.13)).add(f.u.scale(lift*spread*scale*.27));
            Vec3 tip=root.add(f.axis.scale(reach*spread*scale))
                    .add(f.r.scale(side*spread*scale*1.20)).add(f.u.scale(lift*spread*scale));
            double width=(.044+Math.abs(jitter)*.023)*scale*fade;
            int tint=i%3==0?VIOLET:CYAN;
            light(draw,root,knee,width,fade*.84,first,tint);
            light(draw,knee,nick,width*.68,fade*.97,first,tint);
            light(draw,nick,tip,width*.33,fade*.91,first,ICE);
            Vec3 fork=nick.add(f.r.scale(side*spread*scale*.37))
                    .add(f.axis.scale(reach*spread*scale*.14))
                    .subtract(f.u.scale(lift*spread*scale*.29));
            light(draw,nick,fork,width*.36,fade*.62,first,tint);
        }
    }

    /** Ballistic luminous needles and forked after-sparks; all points remain depth tested. */
    private static void rays(StormInfusionVisuals.Painter draw,Frame f,Burst b,Vec3 center,double age,int life,int count,
                             double scale,boolean forward,boolean first) {
        for(int i=0;i<count;i++) {
            double delay=i%4*.36, t=age-delay;
            if(t<0 || t>=life) continue;
            double angle=i*2.399963+b.entity*.062+Math.floorMod(b.tick,17L)*.17;
            double seed=unit(.5+.5*Math.cos(i*3.137+b.entity*.37));
            Vec3 burst=f.polarOffset(angle,.48+seed*.37,.38+seed*.27)
                    .add(f.axis.scale((forward? .72:-.95)+(seed-.5)*.58)).normalize();
            double dist=scale*(.12+out(t/life)*(.9+1.45*seed));
            double length=scale*(.05+.28*(1-t/life))*(.72+seed*.68);
            double fade=fall(t,life);
            Vec3 tip=center.add(burst.scale(dist+length)).add(0,-.0018*t*t,0);
            Vec3 tail=tip.subtract(burst.scale(length));
            light(draw,tail,tip,.021+.016*seed,fade*.96,first,i%4==0?VIOLET:ICE);
            if(i%3==0 && t<8) {
                Vec3 fork=tail.add(f.polarOffset(angle+.72,.17,.16)).add(f.axis.scale(.05));
                light(draw,tail,fork,.022,fade*.69,first,CYAN);
            }
        }
    }

    private static void light(StormInfusionVisuals.Painter draw,Vec3 a,Vec3 b,double width,
                              double intensity,boolean first,int tint) {
        if(b.distanceToSqr(a)<.00001) return;
        // Fade nearby geometry, not the screen. Leave the first-person aim unobstructed.
        double distance=a.lerp(b,.5).distanceTo(draw.camera()), limit=first?1.20:.52;
        intensity*=unit((distance-.23)/limit);
        if(intensity<.017) return;
        draw.segment(a,b,width*1.65,tint,(float)(intensity*.61));
        draw.segment(a,b,width*.36,WHITE,(float)(intensity*.87));
    }
}
