package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** Closed, tapered wing sections in the same pose space as the traced flame fringe. */
final class PhoenixWingVolume {
    @FunctionalInterface
    interface Surface { Vec3 at(double u, double v); }

    private static final float WHITE_U = .50390625f, WHITE_V = .37890625f;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final double TAU = Math.PI * 2;
    // u, upper edge v, lower edge v, depth radius. The inner-most lower
    // shoulder begins below the notch; the top lip is a separate closed crest.
    private static final double[][] FRAME = {
        {.020,.255,.365,.28}, {.060,.248,.453,.34}, {.105,.239,.520,.38},
        {.151,.228,.565,.37}, {.190,.212,.599,.34}, {.220,.184,.622,.31},
        {.249,.105,.630,.285}, {.290,.066,.638,.260}, {.345,.056,.638,.235},
        {.417,.051,.621,.210}, {.499,.048,.580,.172}, {.588,.047,.522,.143},
        {.675,.045,.461,.112}, {.763,.045,.378,.084}, {.846,.046,.293,.060},
        {.915,.046,.217,.040}, {.960,.049,.147,.021}, {.979,.055,.087,.007}
    };
    // The front upper edge stays effectively flat, as in the traced lip. Its
    // thin inner point is physically independent from the low root shoulder.
    private static final double[][] CREST = {
        {.142,.046,.052,.008}, {.168,.046,.066,.026}, {.206,.044,.084,.061},
        {.249,.042,.108,.100}, {.316,.040,.112,.120}, {.428,.035,.106,.105},
        {.561,.032,.092,.083}, {.692,.031,.083,.062}, {.808,.034,.068,.043},
        {.904,.039,.068,.021}, {.958,.047,.057,.005}
    };
    // start, hooked mid-point, tip, cross-section width in UV, depth radius, bank.
    // Ends fan outward and down; multiple strands on different depth planes keep
    // the rear and profile readable without drawing a plane billboard.
    private static final double[][] VANES = {
        {.274,.158, .575,.154, .980,.162, .048,.181, .18},
        {.256,.227, .579,.191, .961,.219, .047,.173,-.08},
        {.213,.284, .549,.251, .974,.307, .049,.166, .13},
        {.183,.326, .517,.292, .940,.382, .046,.160,-.10},
        {.161,.376, .481,.364, .927,.475, .044,.143, .13},
        {.139,.409, .441,.416, .867,.564, .044,.132,-.06},
        {.124,.444, .382,.486, .729,.652, .042,.127, .11},
        {.125,.470, .431,.524, .813,.886, .031,.101, .09},
        {.143,.500, .343,.590, .631,.967, .034,.094,-.06},
        {.120,.512, .283,.640, .424,.985, .032,.092, .10},
        {.095,.463, .199,.568, .195,.898, .022,.077,-.06}
    };
    // Hot narrow cores protrude from each side of the thicker feathers.
    private static final double[][] VEINS = {
        {.109,.275, .406,.226, .825,.125, .016,.048, .31},
        {.177,.315, .503,.260, .931,.245, .014,.052,-.23},
        {.123,.348, .386,.335, .819,.411, .015,.049, .29},
        {.139,.430, .418,.472, .779,.590, .013,.046,-.23},
        {.132,.486, .310,.578, .590,.894, .012,.046, .20}
    };

    private PhoenixWingVolume() {}

    static void draw(VertexConsumer out, Matrix4f mat, Matrix3f normal,
                     Vec3 back, Vec3 camera, double phase, double size,
                     float gain, boolean dark, Surface surface) {
        boolean distant = surface.at(.17,.38).distanceToSqr(camera) > 32*32;
        Painter p = new Painter(out, mat, normal, back.normalize(), camera, gain, dark);
        sectionShell(p, surface, FRAME, phase, size, distant ? 6 : 10, .085, false);
        sectionShell(p, surface, CREST, phase, size, 6, .11, true);
        for (int i=0; i<VANES.length; i++) {
            if (distant && (i & 1) != 0) continue;
            feather(p, surface, VANES[i], phase + i*.73, size,
                    distant ? 5 : 8, distant ? 5 : 6, false);
        }
        if (!distant) for (int i=0; i<VEINS.length; i++) {
            feather(p, surface, VEINS[i], phase + i*.52, size, 6, 5, true);
        }
    }

    private static void sectionShell(Painter p, Surface surface, double[][] slices,
                                     double phase, double size, int sides, double bank, boolean crest) {
        Ring prev = null, first = null, penultimate = null, second = null;
        for (int i=0;i<slices.length;i++) {
            double[] f = slices[i];
            double u=f[0], v0=f[1], v1=f[2];
            double bend = bank + .065*u*Math.sin(phase - u*3.7);
            Vec3 center = surface.at(u,(v0+v1)*.5).add(p.back.scale(bend*size));
            Vec3[] points = new Vec3[sides];
            for(int j=0;j<sides;j++) {
                double a=TAU*j/sides;
                double v=(v0+v1)*.5 + Math.sin(a)*(v1-v0)*.5;
                points[j]=surface.at(u,v).add(p.back.scale((bend+Math.cos(a)*f[3])*size));
            }
            Ring current=new Ring(center,points);
            if (first==null) first=current;
            if (i==1) second=current;
            if (prev!=null) {
                connect(p, prev, current, (float)(.5+.5*Math.sin(phase*.7 + u*17)), crest ? 2 : 0);
                penultimate=prev;
            }
            prev=current;
        }
        if(first!=null && second!=null && prev!=null && penultimate!=null) {
            cap(p,first,first.center.subtract(second.center),crest?2:0);
            cap(p,prev,prev.center.subtract(penultimate.center),crest?2:0);
        }
    }

    private static void feather(Painter p, Surface surface, double[] f, double phase,
                                double size, int steps, int sides, boolean vein) {
        Ring prev=null, first=null, penultimate=null, second=null;
        for(int i=0;i<=steps;i++) {
            double t=i/(double)steps, s=1-t;
            double u=s*s*f[0]+2*s*t*f[2]+t*t*f[4];
            double v=s*s*f[1]+2*s*t*f[3]+t*t*f[5];
            double du=2*(s*(f[2]-f[0])+t*(f[4]-f[2]));
            double dv=2*(s*(f[3]-f[1])+t*(f[5]-f[3]));
            double inv=1/Math.max(.001,Math.hypot(du,dv));
            double nu=-dv*inv,nv=du*inv;
            double wave=(vein?.007:.016)*t*t*Math.sin(phase-t*9.2);
            u+=nu*wave;v+=nv*wave;
            double bloom=.035+.965*Math.pow(s,.78) * (.57 + .53*Math.sin(Math.PI*t));
            double width=f[6]*bloom, thick=f[7]*bloom;
            double bank=f[8] + .11*t*Math.sin(phase*.83-t*6.8) + .16*t*t;
            Vec3 center=surface.at(u,v).add(p.back.scale(bank*size));
            Vec3[] points=new Vec3[sides];
            for(int j=0;j<sides;j++){
                double a=TAU*j/sides, w=width*Math.sin(a);
                points[j]=surface.at(u+nu*w,v+nv*w)
                    .add(p.back.scale((bank+thick*Math.cos(a))*size));
            }
            Ring now=new Ring(center,points);
            if(first==null)first=now;
            if(i==1)second=now;
            if(prev!=null) {
                connect(p,prev,now,(float)(.5+.5*Math.sin(phase*1.4-t*13.8)),vein ? 3 : 1);
                penultimate=prev;
            }
            prev=now;
        }
        if(first!=null && second!=null && prev!=null && penultimate!=null) {
            cap(p,first,first.center.subtract(second.center),vein?3:1);
            cap(p,prev,prev.center.subtract(penultimate.center),vein?3:1);
        }
    }

    private static void connect(Painter p, Ring from, Ring to, float heat, int part) {
        Vec3 center=from.center.lerp(to.center,.5);
        for(int j=0;j<from.points.length;j++) {
            int k=(j+1)%from.points.length;
            Vec3 a=from.points[j],b=to.points[j],c=to.points[k],d=from.points[k];
            Vec3 face = a.add(b).add(c).add(d).scale(.25);
            p.quad(a,b,c,d,face,face.subtract(center),heat,part);
        }
    }

    private static void cap(Painter p, Ring ring, Vec3 away, int part) {
        for(int j=0;j<ring.points.length;j++){
            Vec3 a=ring.points[j],b=ring.points[(j+1)%ring.points.length];
            Vec3 face=ring.center.add(a).add(b).scale(1.0/3.0);
            p.quad(ring.center,a,b,b,face,away,.43f,part);
        }
    }

    private record Ring(Vec3 center,Vec3[] points) {}

    private record Painter(VertexConsumer out, Matrix4f pose, Matrix3f normal, Vec3 back,
                           Vec3 camera, float gain, boolean dark) {
        void quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, Vec3 face, Vec3 outside, float heat, int part) {
            double dist=face.distanceToSqr(camera);
            double near=clamp((dist-.55)/1.5);
            if(near<.008)return;
            Vec3 n=b.subtract(a).cross(c.subtract(a));
            double normalSqr=n.lengthSqr();
            if(normalSqr<1e-20)return;
            n=n.scale(1.0/Math.sqrt(normalSqr));
            if(n.dot(outside)<0){
                n=n.scale(-1);
                Vec3 tmp=b;b=d;d=tmp;
            }
            double faceLit=.51*Math.abs(n.dot(back)) + .29*Math.max(0,n.dot(UP)) + .20*heat;
            double g,bv,luminousA;
            if(part==3){g=.74+.22*faceLit;bv=.34+.31*faceLit;luminousA=.40+.37*faceLit;}
            else if(part==2){g=.59+.30*faceLit;bv=.18+.29*faceLit;luminousA=.46+.35*faceLit;}
            else if(part==1){g=.33+.46*faceLit;bv=.07+.25*faceLit;luminousA=.39+.42*faceLit;}
            else {g=.25+.53*faceLit;bv=.05+.28*faceLit;luminousA=.55+.31*faceLit;}
            int red=channel(.92+.08*faceLit),green=channel(g+(dark?.035:0)),
                blue=channel(bv+(dark?.115:0)),alpha=channel(luminousA*gain*near);
            vertex(a,n,red,green,blue,alpha);
            vertex(b,n,red,green,blue,alpha);
            vertex(c,n,red,green,blue,alpha);
            vertex(d,n,red,green,blue,alpha);
        }

        private void vertex(Vec3 p, Vec3 n, int r, int g, int b, int a) {
            out.vertex(pose,(float)p.x,(float)p.y,(float)p.z).color(r,g,b,a)
                .uv(WHITE_U,WHITE_V).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(LightTexture.FULL_BRIGHT).normal(normal,(float)n.x,(float)n.y,(float)n.z).endVertex();
        }
    }

    private static double clamp(double f){return Math.max(0,Math.min(1,f));}
    private static int channel(double f){return (int)Math.round(255*clamp(f));}
}
