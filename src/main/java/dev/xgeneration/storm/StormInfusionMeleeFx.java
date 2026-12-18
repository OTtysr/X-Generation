package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/** Local, depth-tested meshes for the melee and one-hop chain, with no screen or shader pass. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormInfusionMeleeFx {
    private static final Vec3 UP = new Vec3(0,1,0);
    private static final Vec3 EAST = new Vec3(1,0,0);
    private static final int MAX_SHOTS=22, MAX_SPARKS_PER_TICK=46;
    private static final double VIEW_SQR=68*68;
    private static final int ICE=0x71eaff, WHITE=0xe6fcff, BLUE=0x357aff, VIOLET=0xb293ff;
    private static final DustParticleOptions CYAN_SPARK=new DustParticleOptions(new Vector3f(.30f,.85f,1f),.70f);
    private static final DustParticleOptions VIOLET_SPARK=new DustParticleOptions(new Vector3f(.59f,.45f,1f),.65f);
    private static final ArrayDeque<Shot> SHOTS=new ArrayDeque<>();
    private static ClientLevel world;
    private static long sparkTick=Long.MIN_VALUE;
    private static int sparks;

    private StormInfusionMeleeFx() {}

    private static final class Shot {
        final boolean chain, lance;
        final Vec3 a,b;
        final float power;
        final long start,seed;
        int sparksPhase;

        Shot(boolean chain,boolean lance,Vec3 a,Vec3 b,float power,long start,long seed) {
            this.chain=chain;
            this.lance=lance;
            this.a=a;
            this.b=b;
            this.power=power;
            this.start=start;
            this.seed=seed;
        }

        int life() { return lance ? 11 : chain ? 13 : 12; }
    }

    static void accept(StormInfusionFx.Cue cue) {
        boolean lance=cue.kind()==StormInfusionFx.Kind.THUNDER_LANCE;
        if (!lance && cue.kind()!=StormInfusionFx.Kind.MELEE && cue.kind()!=StormInfusionFx.Kind.CHAIN) return;
        var mc=Minecraft.getInstance();
        useWorld(mc.level);
        if (world==null || mc.player==null || !finite(cue.a()) || !finite(cue.b())
                || !Float.isFinite(cue.strength()) || cue.a().distanceToSqr(cue.b())>(lance ? 1296 : 144)
                || (mc.player.distanceToSqr(cue.a())>VIEW_SQR && mc.player.distanceToSqr(cue.b())>VIEW_SQR)) return;
        long tick=world.getGameTime();
        long seed=0x9e3779b97f4a7c15L*(tick+1)+57L*cue.entity()
                +Double.doubleToLongBits(cue.b().x*.31+cue.b().z*.83);
        if (SHOTS.size()>=MAX_SHOTS) SHOTS.removeFirst();
        Shot shot=new Shot(cue.kind()==StormInfusionFx.Kind.CHAIN,lance,cue.a(),cue.b(),
                Mth.clamp(cue.strength(),0,1),tick,seed);
        SHOTS.addLast(shot);
        StormInfusionVisuals.add(shot.life(),(layer,phase)->{
            var camera=layer.camera();
            if (shot.a.distanceToSqr(camera)>VIEW_SQR && shot.b.distanceToSqr(camera)>VIEW_SQR) return;
            var draw=new Draw(layer::quad,camera);
            double age=phase*shot.life();
            if (shot.lance) draw.lance(shot,age);
            else if (shot.chain) draw.chain(shot,age);
            else draw.slash(shot,age);
        });
    }

    private static boolean finite(Vec3 p) {
        return p!=null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private static void useWorld(ClientLevel level) {
        if (level!=world) {
            SHOTS.clear();
            sparkTick=Long.MIN_VALUE;
            world=level;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        useWorld(Minecraft.getInstance().level);
        if (world==null || SHOTS.isEmpty()) return;
        long time=world.getGameTime();
        SHOTS.removeIf(s->time-s.start>=s.life());
        if (sparkTick!=time) {
            sparkTick=time;
            sparks=0;
        }
        for (Shot shot:SHOTS) {
            long age=time-shot.start;
            if (shot.sparksPhase==0 && age>=(shot.chain ? 3 : 1)) {
                shot.sparksPhase=1;
                sparkBurst(shot.b,shot.seed,shot.power,shot.chain,shot.chain ? 13 : 14);
                if (shot.chain) sparkBurst(shot.a,shot.seed+43,shot.power,false,5);
            }
            if (shot.sparksPhase==1 && age>=7) {
                shot.sparksPhase=2;
                sparkBurst(shot.b,shot.seed+163,shot.power,shot.chain,5);
            }
        }
    }

    private static void sparkBurst(Vec3 center,long seed,float power,boolean chain,int count) {
        Random r=new Random(seed);
        for (int i=0;i<count && sparks<MAX_SPARKS_PER_TICK;i++,sparks++) {
            double a=r.nextDouble()*Math.PI*2, y=(r.nextDouble()-.26)*.18;
            Vec3 outward=new Vec3(Math.cos(a),0,Math.sin(a));
            Vec3 pos=center.add(outward.scale(.17+r.nextDouble()*.25)).add(0,y*2,0);
            Vec3 v=outward.scale((.075+r.nextDouble()*.17)*(.80+power*.35)).add(0,y,0);
            ParticleOptions particle=i%3==0 ? ParticleTypes.ELECTRIC_SPARK : chain ? VIOLET_SPARK : CYAN_SPARK;
            world.addParticle(particle,pos.x,pos.y,pos.z,v.x,v.y,v.z);
        }
    }

    @FunctionalInterface
    private interface Surface {
        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int rgb,float alphaA,float alphaB);
    }

    private record Draw(Surface surface, Vec3 camera) {
        private void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,int color,double near,double far) {
            if (near<=.5 && far<=.5 || a.distanceToSqr(camera)<.30 || b.distanceToSqr(camera)<.30
                    || c.distanceToSqr(camera)<.30 || d.distanceToSqr(camera)<.30) return;
            surface.quad(a,b,c,d,color,(float)Mth.clamp(near/255,0,1),(float)Mth.clamp(far/255,0,1));
        }

        private void filament(Vec3 a,Vec3 b,double w,int rgb,double alpha) {
            Vec3 along=b.subtract(a);
            if (alpha<1 || along.lengthSqr()<1.e-7) return;
            Vec3 side=along.cross(a.subtract(camera)).normalize();
            if (side.lengthSqr()<.0001) side=axis(along);
            side=side.scale(w);
            quad(a.add(side),a.subtract(side),b.subtract(side),b.add(side),rgb,alpha,alpha);
        }

        private void bevel(Vec3 a,Vec3 b,double width,int tint,double alpha) {
            filament(a,b,width*2.8,BLUE,alpha*.29);
            filament(a,b,width*1.4,tint,alpha*.85);
            filament(a,b,width*.54,WHITE,alpha);
        }

        private void slash(Shot s,double age) {
            Vec3 forward=s.b.subtract(s.a).normalize();
            if (forward.lengthSqr()<.0001) forward=new Vec3(0,0,1);
            var normal=axis(forward);
            var up=forward.cross(normal).normalize();
            double direction=(s.seed&1)==0 ? 1 : -1, roll=.34*direction;
            Vec3 across=normal.scale(Math.cos(roll)).add(up.scale(Math.sin(roll)));
            Vec3 depth=forward.cross(across).normalize();
            double radius=Mth.clamp(s.a.distanceTo(s.b)*.73,1.03,2.32)+age*.022;
            double head=smooth((age+.45)/3.1);
            double tail=smooth((age-3.2)/10.0)*.7;
            double fade=1-smooth((age-3)/9);
            Vec3 anchor=s.a.add(forward.scale(.22)).add(depth.scale(-.08));
            int steps=s.a.distanceToSqr(camera)>21*21 ? 14 : 26;
            for (int i=0;i<steps;i++) {
                double u=i/(double)steps, v=(i+1)/(double)steps;
                if (u>head || v<tail) continue;
                double a=-1.45+u*2.95, b=-1.45+v*2.95;
                Vec3 da=forward.scale(Math.cos(a)).add(across.scale(Math.sin(a)*direction));
                Vec3 db=forward.scale(Math.cos(b)).add(across.scale(Math.sin(b)*direction));
                double wa=.43*Math.pow(Math.sin(Math.PI*u),1.25)+.028;
                double wb=.43*Math.pow(Math.sin(Math.PI*v),1.25)+.028;
                double rx=radius*(.70+.30*Math.sin(Math.PI*(.15+.72*u)));
                double sx=radius*(.70+.30*Math.sin(Math.PI*(.15+.72*v)));
                Vec3 out1=anchor.add(da.scale(rx)).add(depth.scale(.20*Math.sin(u*5.4+age*.27)));
                Vec3 out2=anchor.add(db.scale(sx)).add(depth.scale(.20*Math.sin(v*5.4+age*.27)));
                Vec3 mid1=out1.subtract(da.scale(wa*.48)), mid2=out2.subtract(db.scale(wb*.48));
                Vec3 in1=out1.subtract(da.scale(wa)), in2=out2.subtract(db.scale(wb));
                double alpha=fade*(.65+.35*s.power)*(40+145*Math.sin(Math.PI*(u*.91+.04)));
                quad(out1,mid1,mid2,out2,ICE,alpha*.64,alpha*.64);
                quad(mid1,in1,in2,mid2,BLUE,alpha*.40,alpha*.32);
                Vec3 rev1=mid1.add(depth.scale(wa*.18)), rev2=mid2.add(depth.scale(wb*.18));
                quad(out1,rev1,rev2,out2,VIOLET,alpha*.20,alpha*.25);
                bevel(out1,out2,.014+wa*.048,ICE,alpha*1.22);
                if (i%3==1 && i>2 && i+2<steps) {
                    double jitter=Math.sin(i*23.9+s.seed*.0001+Math.floor(age));
                    filament(mid1.add(depth.scale(.018)),in2.add(depth.scale(jitter*.17)),.015,
                            i%2==1?ICE:VIOLET,alpha*.77);
                }
            }
            impact(s.b,depth,age-.85,s.power,s.seed,false);
        }

        private void chain(Shot s,double age) {
            Vec3 axis=s.b.subtract(s.a);
            if (axis.lengthSqr()<.005) return;
            double fwd=axis.length(), show=smooth((age+.3)/2.85);
            double fade=(1-smooth((age-2.7)/9.8))*(.67+s.power*.33);
            if (fade<.012) return;
            Vec3 side=axis(axis), up=axis.normalize().cross(side);
            int n=Mth.clamp((int)Math.round(fwd*3.2),7,19);
            double wave=Math.min(.92,.18+fwd*.143);
            Random r=new Random(s.seed);
            Vec3 last=s.a;
            for (int i=1;i<=n;i++) {
                double t=i/(double)n, amp=wave*Math.pow(Math.sin(t*Math.PI),.83);
                Vec3 next=s.a.lerp(s.b,t).add(side.scale((r.nextDouble()-.5)*amp*2.15))
                        .add(up.scale((r.nextDouble()-.5)*amp*1.6));
                if (t>show) next=last.lerp(next,Math.max(0,(show-(i-1)/(double)n)*n));
                int flicker=(i*31+(int)(age*.90))%5;
                double intensity=(flicker==0?179:242)*fade;
                bevel(last,next,.041+wave*.023,i%4==2?ICE:VIOLET,intensity);
                Vec3 echo=up.scale(.10*Math.sin(t*5.4+age*.55)).add(side.scale(.10*Math.sin(t*7+age*.27)));
                filament(last.add(echo),next.add(echo.scale(.82)),.022,ICE,intensity*.45);
                if (i%3==2 && i+2<n && t<=show && age<9.5) {
                    double len=.22+r.nextDouble()*(.40+fwd*.11);
                    double flip=(i%2==0?1:-1);
                    Vec3 elbow=next.add(side.scale(len*.68*flip)).add(up.scale(len*.51)).add(axis.normalize().scale(len*.30));
                    Vec3 tip=elbow.add(side.scale(len*.49*flip)).add(up.scale(-len*.15)).add(axis.normalize().scale(len*.40));
                    bevel(next,elbow,.020,VIOLET,intensity*.84);
                    filament(elbow,tip,.010,ICE,intensity*.62);
                    if (i%2==0) filament(elbow,elbow.add(up.scale(len*.38)).add(side.scale(-len*.18)),
                            .009,VIOLET,intensity*.58);
                }
                if (t>show) break;
                last=next;
            }
            impact(s.a,axis.normalize(),age-.15,.45+s.power*.2,s.seed+221,true);
            impact(s.b,axis.normalize(),age-2.05,s.power,s.seed+53,true);
        }

        private void lance(Shot s,double age) {
            Vec3 axis=s.b.subtract(s.a);
            double length=axis.length();
            if (length<.08) return;
            Vec3 forward=axis.scale(1/length), side=axis(forward), up=forward.cross(side);
            double progress=Mth.clamp(.31+age*.49,0,1);
            double fade=(1-smooth((age-1.9)/7.1))*(.62+s.power*.38);
            double r=.14+Math.min(.12,length*.015);
            int count=Mth.clamp((int)Math.round(length*2),8,25);
            Vec3 last=s.a;
            for (int i=1;i<=count;i++) {
                double t=i/(double)count;
                double u=Math.min(t,progress), envelope=Math.sin(u*Math.PI);
                double offset=r*.42*envelope;
                Vec3 point=s.a.lerp(s.b,u).add(side.scale(offset*Math.sin(91*u+(s.seed&15))))
                        .add(up.scale(offset*.63*Math.cos(110*u+(s.seed&23))));
                boolean tip=t>progress || i==count;
                bevel(last,point,(tip?.036:.026)+r*.07*envelope,ICE,fade*251);
                if (i%3!=0) {
                    double twist=19*u+age*.32;
                    Vec3 rail=point.add(side.scale(Math.cos(twist)*r*envelope)).add(up.scale(Math.sin(twist)*r*envelope));
                    Vec3 railStart=last.subtract(forward.scale(.08)).add(side.scale(Math.cos(twist-.6)*r*envelope))
                            .add(up.scale(Math.sin(twist-.6)*r*envelope));
                    filament(railStart,rail,.015,VIOLET,fade*(129+65*envelope));
                }
                if (i%4==0 && !tip && age<8) {
                    double sign=(i&4)==0 ? 1 : -1;
                    Vec3 elbow=point.add(side.scale(r*sign*1.4)).add(up.scale(r*.94)).add(forward.scale(.30));
                    Vec3 end=elbow.add(side.scale(r*.72*sign)).add(up.scale(-r*.20)).add(forward.scale(.55));
                    filament(point,elbow,.023,ICE,fade*171);
                    filament(elbow,end,.012,VIOLET,fade*139);
                }
                if (t>=progress) break;
                last=point;
            }
            impact(s.b,forward,age-1.3,s.power,s.seed,false);
            // The lance sheds a fan of unequal forward splinters, not a closed glyph.
            if (age>=1.25 && age<=6.7) {
                double opening=(age-1.25)/5.45, spread=.2+.58*smooth(opening);
                double opacity=196*(1-opening)*(.7+s.power*.3);
                Vec3 center=s.b.add(forward.scale((age-1.25)*.061));
                for (int i=0;i<5;i++) {
                    double slot=(i-1.4)*.31;
                    Vec3 root=center.add(side.scale(.14*slot)).add(up.scale((i%2==0?.07:-.04)*i));
                    Vec3 elbow=root.add(forward.scale(.16+.08*i)).add(side.scale(slot*spread))
                            .add(up.scale((i%2==0?.25:-.18)*spread));
                    Vec3 tip=elbow.add(forward.scale(.34+.17*(4-i))).add(side.scale(slot*.28));
                    bevel(root,elbow,.024,ICE,opacity);
                    filament(elbow,tip,.009,WHITE,opacity*.85);
                    if(i==1 || i==3) filament(elbow,elbow.add(forward.scale(.24)).add(up.scale(.21)),
                            .011,VIOLET,opacity*.67);
                }
            }
        }

        private void impact(Vec3 center,Vec3 direction,double age,double power,long seed,boolean chain) {
            if (age<0 || age>8.25) return;
            double fade=1-smooth((age-.75)/7.5);
            Vec3 side=axis(direction), up=direction.cross(side).normalize();
            int tint=chain ? VIOLET : ICE;
            Random rng=new Random(seed);
            // Point-of-contact spray: staggered, crooked splinters in different planes.
            // The directions are deliberately uneven, with no geometry joining neighbors.
            double reach=.14+age*.096, drift=age*.054;
            for(int i=0;i<(chain?8:11);i++) {
                double s=(rng.nextDouble()-.49)*2.2, h=(rng.nextDouble()-.31)*1.5;
                double f=(rng.nextDouble()-.25)*1.35, size=.45+rng.nextDouble()*.82;
                Vec3 ray=side.scale(s).add(up.scale(h)).add(direction.scale(f)).normalize();
                Vec3 origin=center.add(ray.scale(drift*(.29+size))).add(direction.scale(drift*.12));
                Vec3 knee=origin.add(ray.scale(reach*size*.76)).add(up.scale((i%2==0 ? .09 : -.044)*size));
                Vec3 tip=knee.add(ray.scale(reach*size*.58)).add(side.scale((i%3-1)*reach*.39));
                double alpha=fade*(.68+.32*power)*(i<3?234:158);
                bevel(origin,knee,i<3?.024:.013,tint,alpha);
                filament(knee,tip,i<3?.015:.008,i%3==0 ? WHITE : tint,alpha*.86);
                if(i<4 && age<6) {
                    Vec3 crumb=knee.add(up.scale(.06+reach*.26)).add(direction.scale(-reach*.29));
                    filament(knee,crumb,.009,i%2==0?ICE:VIOLET,alpha*.67);
                }
            }
        }

    }

    private static Vec3 axis(Vec3 direction) {
        return (Math.abs(direction.y)<direction.length()*.94 ? UP : EAST).cross(direction).normalize();
    }

    private static double smooth(double t) {
        t=Mth.clamp(t,0,1);
        return t*t*(3-2*t);
    }
}
