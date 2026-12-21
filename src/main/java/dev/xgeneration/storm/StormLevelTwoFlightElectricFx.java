package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Short cosmetic electric wisps follow the wind under the boots in Lv2 Lightning flight only. */
final class StormLevelTwoFlightElectricFx {
    private static final int HALO=0x726DD7, BLUE=0x9CC8FF, WHITE=0xF0F8FF;
    private static final double TAU=Math.PI*2;

    private StormLevelTwoFlightElectricFx() {}

    /** foot is already camera-relative; caller owns the flight, Lightning, and visibility gates. */
    static void draw(VertexConsumer out,Matrix4f matrix,Vec3 foot,Vec3 back,double spin,double clock,
                     double height,double rim,int entityId,boolean reduced) {
        if (height<.12 || rim<.22) return;
        int period=15+Math.floorMod(entityId*13,7);
        int strands=reduced?1:2;
        Vec3 behind=new Vec3(back.x,0,back.z).normalize();
        double depth=Mth.clamp(height*.30,.075,.62), radius=Mth.clamp(rim*.72,.31,1.12);
        for(int strand=0;strand<strands;strand++) {
            double cycleTime=clock+Math.floorMod(entityId*17,period)+strand*period*.47;
            long cycle=(long)Math.floor(cycleTime/period);
            double tick=cycleTime-cycle*period, span=strand==0?4.8:3.7;
            if(tick<0 || tick>=span) continue;
            double t=tick/span;
            double envelope=Math.sin(Math.PI*t);
            int alpha=(int)((strand==0?180:135)*envelope);
            if(alpha<4) continue;
            double angle=spin+cycle*2.399963+strand*TAU*.42+.16*t;
            Vec3 radial=new Vec3(Math.cos(angle),0,Math.sin(angle));
            Vec3 tangent=new Vec3(-radial.z,0,radial.x);
            double sign=(cycle&1)==0?1:-1;
            Vec3 wake=behind.scale(.38).add(tangent.scale(.62*sign)).normalize();
            if(wake.lengthSqr()<.01) wake=tangent;
            // Remain off the body and above the funnel's nearest solid-ground contact.
            Vec3 a=foot.add(radial.scale(radius)).add(wake.scale(.16*t)).add(0,-.20*depth,0);
            Vec3 b=a.add(wake.scale(.17)).add(radial.scale(.06)).add(0,-.40*depth,0);
            Vec3 c=b.add(wake.scale(.19)).add(radial.scale(-.08)).add(0,.16*depth,0);
            Vec3 d=c.add(wake.scale(.18+.15*t)).add(radial.scale(.045)).add(0,-.32*depth,0);
            filament(out,matrix,a,b,.024,.034,0,alpha);
            filament(out,matrix,b,c,.034,.026,alpha,alpha*4/5);
            filament(out,matrix,c,d,.026,.009,alpha*4/5,0);
            if(!reduced && strand==0) {
                Vec3 split=b.add(wake.scale(.13)).add(radial.scale(.12)).add(0,-.19*depth,0);
                filament(out,matrix,b,split,.018,.006,alpha/2,0);
            }
        }
    }

    private static void filament(VertexConsumer out,Matrix4f m,Vec3 a,Vec3 b,double wa,double wb,int aa,int ab) {
        Vec3 edge=b.subtract(a).cross(a.add(b).scale(.5)).normalize();
        if(edge.lengthSqr()<.001) return;
        Vec3 e0=edge.scale(wa),e1=edge.scale(wb);
        vertex(out,m,a.subtract(e0),HALO,0);vertex(out,m,b.subtract(e1),HALO,0);
        vertex(out,m,b,BLUE,ab*3/4);vertex(out,m,a,BLUE,aa*3/4);
        vertex(out,m,a,BLUE,aa*3/4);vertex(out,m,b,BLUE,ab*3/4);
        vertex(out,m,b.add(e1),HALO,0);vertex(out,m,a.add(e0),HALO,0);
        e0=e0.scale(.35);e1=e1.scale(.35);
        vertex(out,m,a.subtract(e0),WHITE,aa);vertex(out,m,b.subtract(e1),WHITE,ab);
        vertex(out,m,b.add(e1),WHITE,ab);vertex(out,m,a.add(e0),WHITE,aa);
    }

    private static void vertex(VertexConsumer out,Matrix4f m,Vec3 p,int rgb,int alpha) {
        out.vertex(m,(float)p.x,(float)p.y,(float)p.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha).endVertex();
    }
}
