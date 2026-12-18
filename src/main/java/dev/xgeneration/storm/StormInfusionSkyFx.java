package dev.xgeneration.storm;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.Random;

/** Thunderfall with airborne precursors, a forked leader and broken crawling discharge. */
final class StormInfusionSkyFx {
    private static final int AZURE=0x43b8ff, CYAN=0x97eeff, WHITE=0xeafcff;
    private static final double GOLDEN_ANGLE=2.399963229728653;

    private StormInfusionSkyFx() {}

    static void accept(StormInfusionFx.Cue cue) {
        var mc=Minecraft.getInstance();
        if (mc.level==null || mc.player==null) return;
        var hit=mc.level.clip(new ClipContext(cue.a().add(0,.32,0),cue.a().add(0,-2.6,0),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,mc.player));
        // Keep the strike on its actual target when in mid-air. Place marks just above solid ground when close.
        var point=cue.a();
        var ground=hit.getType()==HitResult.Type.BLOCK
                ? new Vec3(point.x,hit.getLocation().y+.055,point.z) : point.add(0,.065,0);
        float strength=Mth.clamp(cue.strength(),0,1);
        long seed=mc.level.getGameTime()*457L+cue.entity()*103L
                +Double.doubleToLongBits(point.x*.21+point.z*.37);
        switch(cue.kind()) {
            case SKY_CHARGE -> charge(ground,strength,mc.level.getGameTime()*.138);
            case SKY_STRIKE -> strike(point,ground,strength,seed);
            default -> {}
        }
    }

    private static void charge(Vec3 at,float strength,double phase) {
        StormInfusionVisuals.add(5,(p,t)->{
            float fade=(float)((1-t)*(1-t)*(.58+.38*strength));
            double height=2.1+2.8*strength;
            // Uneven, drifting precursor channels converge toward the strike point in mid-air.
            // There is deliberately no decal, floor glyph or circular footprint.
            for(int k=0;k<5;k++){
                double angle=phase+k*GOLDEN_ANGLE;
                double reach=(.54+.32*(k%3)+strength*.45)*(1-.26*t);
                Vec3 tip=polar(at,angle,reach,height*(.55+.11*k));
                Vec3 fork=polar(at,angle+.47,reach*.71,height*(.38+.07*k));
                Vec3 kink=polar(at,angle-.46,reach*.49,height*(.22+.047*k));
                Vec3 low=polar(at,angle+.10,reach*.15,.32+.14*(k%3));
                p.glow(tip,fork,.24,AZURE,fade*.28f);
                p.segment(tip,fork,.032,AZURE,fade*.80f);
                p.segment(fork,kink,.047,CYAN,fade);
                p.segment(kink,low,.025,WHITE,fade*.85f);
                if(k%2==0) {
                    Vec3 side=polar(kink,angle+1.2,.40+.30*strength,-.25);
                    p.segment(kink,side,.019,CYAN,fade*.71f);
                }
            }
            Vec3 focus=at.add(0,.33,0);
            p.glow(focus,focus.add(.08,.84+strength*.32,-.06),.71,AZURE,fade*.32f);
        });
    }

    private static void strike(Vec3 impact,Vec3 ground,float strength,long seed) {
        final double height=13+7*strength, extent=2.4+3.12*strength;
        var random=new Random(seed);
        var spine=new Vec3[11];
        spine[0]=impact.add(0,.035,0);
        final double tiltX=.8+random.nextDouble(), tiltZ=random.nextDouble()-.5;
        for(int i=1;i<spine.length;i++) {
            double u=i/(double)(spine.length-1), spread=.45+u*.62;
            double dx=(random.nextDouble()-.5)*spread+tiltX*u;
            double dz=(random.nextDouble()-.5)*spread+tiltZ*u;
            spine[i]=impact.add(dx,u*height,dz);
        }
        var forks=new Vec3[7][];
        for(int k=0;k<forks.length;k++) {
            int node=3+k;
            Vec3 from=spine[node];
            double yaw=random.nextDouble()*.57+k*GOLDEN_ANGLE, span=2.25+random.nextDouble()*1.45+1.65*strength;
            var branch=new Vec3[4];
            branch[0]=from;
            for(int j=1;j<branch.length;j++) {
                double h=j*(.55+random.nextDouble()*.43);
                branch[j]=polar(from,yaw+(random.nextDouble()-.5)*.38,span*j/(branch.length-1),-h);
            }
            forks[k]=branch;
        }
        var sparks=new Vec3[15];
        for(int k=0;k<sparks.length;k++) {
            double angle=k*GOLDEN_ANGLE+random.nextDouble()*.31;
            sparks[k]=new Vec3(Math.cos(angle),.23+.73*random.nextDouble(),Math.sin(angle))
                    .scale(.54+.71*random.nextDouble());
        }
        double roll=random.nextDouble()*Math.PI*2;
        StormInfusionVisuals.add(16,(p,t)->{
            double age=16*t;
            float leader=(float)(Math.max(0,1-age/5.2)*.91);
            float returnStroke=(float)(Math.max(0,1-Math.abs(age-3.4)/1.6)*.28);
            float boltAlpha=Math.min(.96f,leader+returnStroke);
            if(boltAlpha>.02f) {
                // The leading edge moves from sky to impact on the first render tick.
                double tip=Math.max(0,(1-age/.72)*(spine.length-1));
                for(int i=1;i<spine.length;i++) {
                    if(i<=tip) continue;
                    var a=spine[i-1].lerp(spine[i],Math.max(0,tip-(i-1)));
                    var b=spine[i];
                    double width=(.205+.08*strength)*(1-(double)i*.045);
                    p.glow(a,b,width*5.65,AZURE,boltAlpha*.42f);
                    p.segment(a,b,width*1.5,AZURE,boltAlpha*.65f);
                    p.segment(a,b,width*.60,WHITE,boltAlpha);
                }
                for(int k=0;k<forks.length;k++) {
                    if(tip>3+k) continue;
                    var fork=forks[k];
                    for(int j=1;j<fork.length;j++) {
                        double width=.145/(j*.70+.58);
                        p.glow(fork[j-1],fork[j],width*5,AZURE,boltAlpha*.27f);
                        p.segment(fork[j-1],fork[j],width,AZURE,boltAlpha*.78f);
                        p.segment(fork[j-1],fork[j],width*.42,CYAN,boltAlpha*.95f);
                        if(j==2) {
                            Vec3 split=fork[j].add(fork[j].subtract(fork[j-1]).scale(.51))
                                    .add(0,-.68,.66*Math.sin(k*GOLDEN_ANGLE));
                            p.segment(fork[j],split,width*.43,CYAN,boltAlpha*.8f);
                        }
                    }
                }
            }
            if(age<.65) return;
            float ignition=(float)(Math.max(0,1-(age-.65)/5.9));
            if(ignition>.025f) {
                Vec3 center=ground.add(0,.06,0);
                p.glow(center,center.add(0,1.8+strength*.9,0),1.40,AZURE,ignition*.46f);
                // Short oblique upward spokes emphasize the strike point, separate from the outer rim.
                for(int i=0;i<11;i++){
                    double a=roll+i*GOLDEN_ANGLE, reach=(.48+(.76+.30*strength)*i/10)*(1+.16*age);
                    Vec3 knee=polar(center,a+.13,reach*.54,.15+.13*(i%3)+age*.10);
                    Vec3 tip=polar(center,a,reach,.25+.23*(i%4)+age*.15);
                    p.segment(center,knee,.049,CYAN,ignition*.91f);
                    p.segment(knee,tip,.025,i%3==0?WHITE:AZURE,ignition*.83f);
                }
            }
            // No shock ring: jagged lightning crawls along the surface in uneven branches.
            double ripple=Mth.clamp((age-.65)/10.2,0,1);
            double sweep=.74+extent*(1-Math.pow(1-ripple,2.45));
            float crawl=(float)(Math.max(0,1-(age-1)/7)*.92);
            if(crawl>.02f) for(int i=0;i<7;i++) {
                double a=roll+GOLDEN_ANGLE*i, r=sweep*(.46+.33*((i*5%7)/6D));
                Vec3 x=polar(ground,a,.18,.063);
                Vec3 y=polar(ground,a+.13,r*.39,.09);
                Vec3 z=polar(ground,a-.12,r*.68,.12);
                Vec3 w=polar(ground,a+.028,r,.07);
                p.segment(x,y,.032,CYAN,crawl);
                p.segment(y,z,.031,AZURE,crawl*.89f);
                p.segment(z,w,.016,WHITE,crawl*.64f);
            }
            // Glowing fragments use short directional dashes instead of opaque sprite squares.
            double travel=(age-1.05)*.16;
            float ember=(float)(Math.max(0,1-t)*.9);
            for(int i=0;i<sparks.length;i++) {
                var v=sparks[i];
                double y=Math.max(.035,v.y*travel-.087*travel*travel);
                Vec3 a=ground.add(v.x*travel,y,v.z*travel);
                Vec3 b=a.subtract(v.scale(.14)).add(0,.05,0);
                p.segment(a,b,i%4==0?.033:.018,i%3==0?WHITE:AZURE,ember);
            }
        });
    }

    private static Vec3 polar(Vec3 center,double angle,double radius,double y) {
        return center.add(Math.cos(angle)*radius,y,Math.sin(angle)*radius);
    }
}
