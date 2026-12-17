package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Procedural pressure waves and cooling fragments. Render-only, no world or gameplay state. */
final class PhoenixCrossWave {
    private static final double TAU = Math.PI * 2;
    private static final float WHITE_U = .50390625f, WHITE_V = .37890625f;
    // Cross-section: low outer leading lip, tall forward face, down the back,
    // and under the pressure body to the leading lip again.
    private static final double[] SIDE = { 1, .49, -.16, -1, -.56 };
    private static final double[] LIFT = { .07, .90, 1, .15, .01 };
    private static final int[] FACE_COLOR = {0xff9a29, 0xffd374, 0xff9c29, 0xc93616, 0xff5c20};
    private static final double[] FACE_ALPHA = {.55,.81,.60,.35,.36};

    private PhoenixCrossWave() {}

    /** Positions are world-space, age is the fractional number of ticks after eruption. */
    static void draw(VertexConsumer vc, Matrix4f mat, Matrix3f norm,
                     Vec3 at, Vec3 eye, float age, boolean isIntersection) {
        if (at==null || eye==null || !Float.isFinite(age) || age<0 || age>=24) return;
        double range=at.distanceToSqr(eye);
        if (range>120*120) return;
        boolean lod=range>38*38;
        Paint p=new Paint(vc,mat,norm,eye);
        Vec3 ground=at.add(0,.026,0);
        double size=isIntersection?1:.55;
        long seed=(Double.doubleToLongBits(at.x*1.133)
            ^ Long.rotateLeft(Double.doubleToLongBits(at.z*1.071),17)) * 0x9e3779b97f4a7c15L;
        double phase=TAU*noise(seed,0);
        primary(p,ground,age,size,phase,lod ? 26 : 46);
        aftershock(p,ground,age-2.7,size,phase+.42,lod ? 4 : 6,false);
        if(isIntersection) aftershock(p,ground,age-6.2,size,phase+1.32,lod ? 3 : 5,true);
        embers(p,ground,age,size,phase,seed,lod ? (isIntersection?12:6) : (isIntersection?25:10));
    }

    private static void primary(Paint p, Vec3 center, double age, double size, double phase, int steps) {
        if(age>=16.8)return;
        double t=age/16.8;
        double power=Math.pow(1-t,1.45)*(.56+.44*Math.min(1,age*1.45));
        double radius=(.38+8.25*ease(t))*size;
        double width=(.22+.40*Math.exp(-age*.16))*size;
        double height=(.075+.57*Math.exp(-age*.139))*size;
        // Full closed five-sided torus, pitched inward like a rolling pressure front.
        arc(p,center,radius,width,height,phase,phase+TAU,steps,power,phase,.34,false);
    }

    private static void aftershock(Paint p, Vec3 center, double age, double size, double phase,
                                   int pieces, boolean late) {
        double lifespan=late?13.4:17.2;
        if(age<0 || age>=lifespan)return;
        double t=age/lifespan, strength=(late?.42:.66)*Math.pow(1-t,1.3)*Math.min(1,age*.67+.18);
        double radius=(.82+(late?4.45:6.98)*ease(t))*size;
        double width=(.16+.21*Math.exp(-age*.10))*size;
        double height=(.055+(late?.14:.29)*Math.exp(-age*.18))*size;
        double interval=TAU/pieces;
        for(int i=0;i<pieces;i++){
            double q=phase+interval*i + .15*Math.sin(i*2.7);
            double length=interval*(.55+.23*Math.sin(i*2.2+phase));
            arc(p,center,radius,width,height,q,q+length,6,strength,phase,late?.78:.57,true);
        }
    }

    private static void arc(Paint p, Vec3 center, double radius, double width, double height,
                            double start, double end, int steps, double alpha,
                            double phase, double grain, boolean capped) {
        Section prev=null, first=null, second=null, beforeLast=null;
        for(int i=0;i<=steps;i++){
            double t=i/(double)steps, angle=start+(end-start)*t;
            double x=Math.cos(angle),z=Math.sin(angle);
            double harmonics = Math.sin(angle*7+phase) + .55*Math.sin(angle*13-phase*.7);
            double tip = capped ? .12+.88*Math.pow(Math.max(0,Math.sin(Math.PI*t)),.62) : 1;
            double r=radius + width*harmonics*grain*.34;
            double w=width*tip;
            double h=height*tip*(1+.14*harmonics);
            Vec3[] points=new Vec3[SIDE.length];
            for(int j=0;j<points.length;j++){
                double rr=r+SIDE[j]*w;
                points[j]=center.add(x*rr,LIFT[j]*h,z*rr);
            }
            Vec3 mid=center.add(x*r,h*.38,z*r);
            Section next=new Section(mid,points,tip);
            if(i==0)first=next;
            if(i==1)second=next;
            if(prev!=null){
                Vec3 axis=prev.mid.lerp(mid,.5);
                double variation=.90+.10*Math.sin(angle*5+phase*.81);
                for(int j=0;j<points.length;j++){
                    int k=(j+1)%points.length;
                    Vec3 a=prev.points[j], b=points[j], c=points[k], d=prev.points[k];
                    Vec3 outward=a.add(b).add(c).add(d).scale(.25).subtract(axis);
                    p.quad(a,b,c,d,outward,FACE_COLOR[j],
                        alpha*prev.tip*FACE_ALPHA[j]*variation,alpha*next.tip*FACE_ALPHA[j]*variation);
                }
                beforeLast=prev;
            }
            prev=next;
        }
        if(capped && first!=null && second!=null && prev!=null && beforeLast!=null){
            cap(p,first,first.mid.subtract(second.mid),alpha);
            cap(p,prev,prev.mid.subtract(beforeLast.mid),alpha);
        }
    }

    private static void cap(Paint p,Section section,Vec3 direction,double alpha){
        for(int i=0;i<section.points.length;i++){
            Vec3 a=section.points[i], b=section.points[(i+1)%section.points.length];
            p.quad(section.mid,a,b,b,direction,0xff9c29,alpha*section.tip*.47,alpha*section.tip*.47);
        }
    }

    private static void embers(Paint p, Vec3 center, double age, double size,
                               double phase, long seed, int count) {
        for(int i=0;i<count;i++){
            double t=age-(.13+2.5*noise(seed,i*6+1));
            double life=10+10*noise(seed,i*6+2);
            if(t<0||t>=life)continue;
            double angle=phase+i*2.399963229728653+.30*noise(seed,i*6+3);
            double ux=Math.cos(angle), uz=Math.sin(angle);
            double speed=.13+.29*noise(seed,i*6+4), vy=.105+.225*noise(seed,i*6+5);
            double reach=(.37+speed*t*(1-.013*t))*size;
            double y=Math.max(.024,vy*t-.018*t*t)*size;
            Vec3 middle=center.add(ux*reach,y,uz*reach);
            double tint=1-t/life;
            double w=(.032+.055*noise(seed,i*6+6))*size*(.64+.36*tint);
            double rot=angle+t*(.15+.031*(i%6));
            Vec3 arm=new Vec3(Math.cos(rot)*w,.22*w*Math.sin(t*.8+i),Math.sin(rot)*w);
            Vec3 head=new Vec3(ux*.39*w,(.86+.20*Math.sin(t*.49+i))*w,uz*.39*w);
            Vec3 a=middle.add(head.scale(1.55)), b=middle.subtract(head),
                 c=middle.add(arm),d=middle.subtract(arm).add(-uz*w*.32,0,ux*w*.32);
            double alpha=.73*tint*Math.min(1, t+.36);
            int warm=tint>.56 && (i%3==0) ? 0xffdec0 : tint>.31 ? 0xff9a42 : 0x9f4728;
            p.triangle(a,b,c,middle,warm,alpha);
            p.triangle(a,c,d,middle,warm,alpha*.80);
            p.triangle(a,d,b,middle,warm,alpha*.72);
            p.triangle(b,d,c,middle,warm,alpha*.60);
        }
    }

    private static double ease(double t) {return 1-Math.pow(1-t,2.14);}
    private static double noise(long seed,int index){
        long z=seed+0x9e3779b97f4a7c15L*(index+1L);
        z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;
        z=(z^(z>>>27))*0x94d049bb133111ebL;
        return ((z^(z>>>31))>>>11)*0x1.0p-53;
    }
    private static double clamp(double v){return Math.max(0,Math.min(1,v));}
    private record Section(Vec3 mid, Vec3[] points, double tip) {}

    private record Paint(VertexConsumer vc, Matrix4f mat, Matrix3f matrixNormal, Vec3 eye) {
        void triangle(Vec3 a,Vec3 b,Vec3 c,Vec3 center,int rgb,double alpha) {
            quad(a,b,c,c,a.add(b).add(c).scale(1.0/3).subtract(center),rgb,alpha,alpha);
        }

        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,Vec3 outward,int rgb,double start,double end) {
            if(Math.max(start,end)<.008)return;
            Vec3 n=b.subtract(a).cross(c.subtract(a));
            double q=n.lengthSqr();
            if(q<1e-20)return;
            n=n.scale(1/Math.sqrt(q));
            if(n.dot(outward)>=0){
                vertex(a,n,rgb,start);vertex(b,n,rgb,end);vertex(c,n,rgb,end);vertex(d,n,rgb,start);
            } else {
                n=n.scale(-1);
                vertex(a,n,rgb,start);vertex(d,n,rgb,start);vertex(c,n,rgb,end);vertex(b,n,rgb,end);
            }
        }

        private void vertex(Vec3 world,Vec3 normal,int rgb,double alpha){
            Vec3 p=world.subtract(eye);
            int a=(int)Math.round(255*Math.min(.82,alpha)*clamp((p.lengthSqr()-.49)/2.75));
            vc.vertex(mat,(float)p.x,(float)p.y,(float)p.z)
                .color(rgb>>16&255,rgb>>8&255,rgb&255,a).uv(WHITE_U,WHITE_V)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(matrixNormal,(float)normal.x,(float)normal.y,(float)normal.z).endVertex();
        }
    }
}
