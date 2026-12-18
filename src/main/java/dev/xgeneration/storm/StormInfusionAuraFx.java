package dev.xgeneration.storm;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** Short world-space reveal for Thunder Infusion; the persistent flight aura remains separate. */
final class StormInfusionAuraFx {
    private static final Vec3 UP=new Vec3(0,1,0);
    private static final int BLUE=0x418bff, CYAN=0x70deff, WHITE=0xe4fbff, GOLD=0xffda91;
    private static final int LIFE=22;

    private StormInfusionAuraFx() {}

    static void accept(StormInfusionFx.Cue cue) {
        if (cue.kind()!=StormInfusionFx.Kind.AURA_ON) return;
        Vec3 origin=cue.a();
        Vec3 look=cue.b();
        Vec3 forward=new Vec3(look.x,0,look.z).normalize();
        final Vec3 f=forward.lengthSqr()<.1 ? new Vec3(0,0,1) : forward;
        Vec3 right=new Vec3(f.z,0,-f.x);
        double strength=.84+.24*clamp(cue.strength());
        int seed=cue.entity()*1103515245;
        StormInfusionVisuals.add(LIFE,(p,t)-> {
            var level=Minecraft.getInstance().level;
            if(level!=null && level.getEntity(cue.entity()) instanceof Player player
                    && StormControls.rechargeAction(player)) return;
            double age=t*LIFE;
            boolean close=p.camera().distanceToSqr(origin.add(0,1.55,0))<2.05;
            // Uneven forks shoot outward from the shoulders and shear upward behind the player.
            // Every branch is an open fracture; there are no loops, floor decals or glyphs.
            for(int j=0;j<4;j++) {
                double u=(age-.72-j*.81)/11.5;
                if(u<=0 || u>=1) continue;
                double sign=j%2==0 ? 1 : -1;
                double progress=ease(clamp(2.7*u));
                double fade=Math.pow(Math.sin(u*Math.PI),.74)*(close?.53:1);
                Vec3 last=origin.add(right.scale(sign*(.31+j*.036)))
                        .subtract(f.scale(close?.56:.23)).add(0,.60+j*.17,0);
                for(int n=1;n<=9;n++) {
                    double v=n/9.0;
                    if(v>progress+.11) break;
                    double q=Math.min(progress,v);
                    double spread=.36+strength*(1.48*q+.18*j*q);
                    double jitter=(noise(seed+j*29+n*773)-.5)*.34;
                    Vec3 next=origin.add(right.scale(sign*spread))
                            .subtract(f.scale(.22+(close?.47:0)+q*.85+jitter))
                            .add(0,.58+j*.18+q*(.99+j*.15)+q*q*.78+jitter*.65,0);
                    double edge=fade*(1-.53*q);
                    p.segment(last,next,.090,BLUE,(float)(.28*edge));
                    p.segment(last,next,.044,CYAN,(float)(.85*edge));
                    p.segment(last,next,.016,WHITE,(float)(.97*edge));
                    if(n==3 || n==5 || n==7) {
                        Vec3 fork=next.add(right.scale(sign*.18)).subtract(f.scale(.12+jitter)).add(0,.32,0);
                        Vec3 tip=fork.add(right.scale(sign*.24)).subtract(f.scale(.16)).add(0,.24+j*.024,0);
                        p.segment(next,fork,.022,n==5?GOLD:CYAN,(float)(.76*edge));
                        p.segment(fork,tip,.012,WHITE,(float)(.63*edge));
                    }
                    last=next;
                }
            }

            // The lower prongs are offset and tilted up and back, never laid out on the ground.
            for(int j=0;j<5;j++) {
                double u=(age-2.1-j*.64)/9.5;
                if(u<=0 || u>=1) continue;
                double fade=Math.pow(Math.sin(u*Math.PI),.85)*(close?.59:1);
                double side=(j%2==0?1:-1)*(.49+.11*j);
                Vec3 dir=right.scale(side).subtract(f.scale(.76+.13*j)).normalize();
                Vec3 cross=dir.cross(UP);
                Vec3 last=origin.add(dir.scale(1.42*strength)).add(0,.18,0);
                double draw=clamp(3.25*u);
                for(int n=1;n<=7;n++) {
                    double v=n/7.0;
                    if(v>draw+.14) break;
                    double q=Math.min(draw,v);
                    double jitter=(noise(seed+j*71+n*193)-.5)*.32*(1-q);
                    Vec3 next=origin.add(dir.scale(strength*(1.40-.79*q+.33*q*q)))
                            .add(cross.scale(jitter))
                            .add(0,.18+q*(2.07+Math.sin(j*1.65)*.42),0);
                    p.segment(last,next,.079,BLUE,(float)(.22*fade));
                    p.segment(last,next,.022,WHITE,(float)(.96*fade));
                    if(n==4 || n==6) {
                        Vec3 fork=next.add(dir.scale(.18)).add(cross.scale(.14*(j%2==0?-1:1))).add(0,.16,0);
                        Vec3 end=fork.add(dir.scale(.29)).subtract(cross.scale(.12)).add(0,.14,0);
                        p.segment(next,fork,.019,j%3==1?GOLD:CYAN,(float)(.78*fade));
                        p.segment(fork,end,.010,CYAN,(float)(.48*fade));
                    }
                    last=next;
                }
            }

            // A few high contrast embers carry the motion away after the sharp arcs collapse.
            for(int j=0;j<22;j++) {
                int key=seed+j*13499;
                double u=(age-4-noise(key)*5)/13;
                if(u<=0 || u>=1) continue;
                double side=(j%2==0?1:-1)*(.48+noise(key+23));
                Vec3 dir=right.scale(side).subtract(f.scale(.12+noise(key+53)*1.02)).normalize();
                double distance=(1.58+noise(key+11)*1.8)*strength;
                double height=.72+noise(key+31)*1.53;
                Vec3 head=spark(origin,dir,u,distance,height);
                if(head.distanceToSqr(p.camera())<.46) continue;
                Vec3 tail=spark(origin,dir,Math.max(0,u-.088),distance,height);
                float fade=(float)(Math.sin(Math.PI*u)*(.78-noise(key+2)*.15));
                p.segment(tail,head,.030,BLUE,.32f*fade);
                p.segment(tail,head,.012,j%4==0?GOLD:WHITE,fade);
            }
        });
    }

    private static Vec3 spark(Vec3 origin,Vec3 dir,double u,double span,double height) {
        return origin.add(dir.scale(.49+span*ease(u))).add(0,.50+height*u-.67*u*u,0);
    }

    private static double clamp(double a) { return Math.max(0,Math.min(1,a)); }
    private static double ease(double a) { return 1-(1-a)*(1-a); }
    private static double noise(int a) {
        a^=a>>>16;
        a*=0x7feb352d;
        a^=a>>>15;
        a*=0x846ca68b;
        a^=a>>>16;
        return Integer.toUnsignedLong(a)*0x1.0p-32;
    }
}
