package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.List;

/** A continuous fire sheet that breaks into individual trailing flames at the edges. */
final class PhoenixFlameWings {
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final int TRAIL_STEPS = 7, SUBDIVISIONS = 3;
    private static final double HOOK_TOP = 1.76, HOOK_EDGE = 1.64;
    private record Point(double x, double y) {
        Point mix(Point b, double t) { return new Point(x+(b.x-x)*t,y+(b.y-y)*t); }
    }
    private record Triangle(Point a, Point b, Point c) {}
    // Counterclockwise lower edge -> outward crest -> hooked inner edge.
    // The hook reverses toward the head, then curls away below its tip, leaving real negative space.
    private static final Point[] OUTLINE = {
        new Point(.02,-.20), new Point(.46,-.54), new Point(.89,-.87), new Point(1.44,-1.07),
        new Point(2.03,-1.19), new Point(2.54,-1.13), new Point(3.12,-.91), new Point(3.70,-.44),
        new Point(4.20,.15), new Point(4.82,.92), new Point(5.36,1.76), new Point(5.91,2.40),
        new Point(5.20,2.70), new Point(4.51,2.91), new Point(3.74,2.95), new Point(2.97,2.82),
        new Point(2.25,2.61), new Point(1.88,2.10), new Point(HOOK_EDGE,HOOK_TOP),
        new Point(.06,HOOK_TOP), // level shoulder of the inward hook, then the open inner notch below it
        new Point(.58,1.52), new Point(.97,1.47), new Point(1.20,1.29), new Point(1.26,1.04),
        new Point(1.12,.78), new Point(.91,.55), new Point(.58,.35), new Point(.28,.22), new Point(.04,.10)
    };
    private static final double[][] LOWER = {
        {0,-.20},{.46,-.54},{.89,-.87},{1.44,-1.07},{2.03,-1.19},{2.54,-1.13},
        {3.12,-.91},{3.70,-.44},{4.20,.15},{4.82,.92},{5.36,1.76},{5.91,2.40}
    };
    private static final List<Triangle> SURFACE = triangulate();

    private static final float MAP = 256f;
    private record Tail(double u, double v, double length, double drop, double width, float phase, boolean crest) {}
    private static final Tail[] TAILS = {
        new Tail(.26,.90,1.18,1.36,.17, .1f,false),
        new Tail(.34,.96,1.48,1.83,.20, 2.0f,false),
        new Tail(.41,.91,1.64,1.46,.17, 3.3f,false),
        new Tail(.48,.95,1.91,1.90,.24, 1.0f,false),
        new Tail(.55,.92,1.72,1.50,.20, 4.9f,false),
        new Tail(.62,.94,2.16,1.47,.27, 2.7f,false),
        new Tail(.70,.92,2.11,1.01,.19, 4.0f,false),
        new Tail(.77,.87,2.16, .73,.24, 0.3f,false),
        new Tail(.83,.81,2.03, .64,.18, 5.0f,false),
        new Tail(.88,.59,1.61, .31,.19, 2.6f,false),
        new Tail(.76,.30,2.05,-.18,.19, 1.6f,true),
        new Tail(.82,.13,1.86,-.42,.15, 3.9f,true),
        new Tail(.92,.12,1.29,-.12,.13, 5.6f,true)
    };

    private PhoenixFlameWings() {}

    static void draw(VertexConsumer body, VertexConsumer glow, Matrix4f mat, Matrix3f norm, Vec3 root,
                     Vec3 outward, Vec3 back, Vec3 camera, float time, boolean wrath, boolean dark,
                     boolean localBack, float sidePhase) {
        if (root.distanceToSqr(camera) > 64.0 * 64.0) return;
        double size = wrath ? 1.0 : .87;
        double phase = time * .19 + sidePhase;
        float gain = localBack ? .88f : 1f;
        for (Triangle t : SURFACE) {
            Vec3 a = world(root, outward, back, t.a(), phase, size);
            Vec3 b = world(root, outward, back, t.b(), phase, size);
            Vec3 c = world(root, outward, back, t.c(), phase, size);
            float alpha = clearance(camera,a.add(b).add(c).scale(1.0/3.0))*gain;
            if (alpha<.01f) continue;
            float u0=texU(t.a()), v0=texV(t.a()), u1=texU(t.b()), v1=texV(t.b()), u2=texU(t.c()), v2=texV(t.c());
            Vec3 behind = back.scale(.22).subtract(UP.scale(.14));
            PhoenixFiveVfx.triTex(body,mat,norm,a.add(behind),b.add(behind),c.add(behind),u0,v0,u1,v1,u2,v2,
                1f,dark?.46f:.53f,.32f,alpha*.56f);
            PhoenixFiveVfx.triTex(glow,mat,norm,a,b,c,u0,v0,u1,v1,u2,v2,
                1f,dark?.93f:.98f,dark?.80f:.92f,alpha);
        }
        for (int k=0;k<TAILS.length;k++) {
            Tail tail = TAILS[k];
            drawTail(body, glow, mat, norm, root, outward, back, camera, time, phase, size, gain, dark, tail, k);
        }
        drawEmbers(glow, mat, norm, root, outward, back, camera, time, phase, size, gain);
    }

    private static Vec3 world(Vec3 root, Vec3 out, Vec3 back, Point p, double phase, double size) {
        double u = p.x()/5.91, v = (p.y()+1.20)/4.15;
        // Keep the short hook-top ledge level even during wing motion and under perspective projection.
        double rail = (1 - Mth.clamp(Math.abs(p.y()-HOOK_TOP)/.26, 0, 1))
            * (1 - Mth.clamp((p.x()-HOOK_EDGE)/.39, 0, 1));
        double lift = (1-rail)*u*(.18*Math.sin(phase-u*5.1+v*2.1)+.06*Math.sin(phase*1.3-v*4));
        double movingDepth = .08 + 1.43*u*u + .39*Math.sin(v*Math.PI)*Math.sin(Math.PI*u)
            + .21*Math.sin(phase-u*5.2)*u - .25*v*u;
        double depth = Mth.lerp(rail,movingDepth,.23);
        return root.add(out.scale((p.x()+lift*.13)*size)).add(0,(p.y()+lift)*size,0).add(back.scale(depth*size));
    }

    private static double lowerAt(double x) {
        for(int n=1;n<LOWER.length;n++){
            if(x<=LOWER[n][0]){
                double[] a=LOWER[n-1],b=LOWER[n];
                return Mth.lerp((x-a[0])/(b[0]-a[0]),a[1],b[1]);
            }
        }
        return LOWER[LOWER.length-1][1];
    }

    private static Vec3 surface(Vec3 root, Vec3 outward, Vec3 back, double u, double v, double phase, double size) {
        double x=5.49*u;
        double y=v>=.50 ? lowerAt(x)+.38+.19*(1-v)
            : .82+1.88*Math.sin(u*Math.PI*.53)-.39*v;
        return world(root,outward,back,new Point(x,y),phase,size);
    }

    private static float texU(Point p) {
        return (.5f + 255f*(float)(p.x()/5.91))/MAP;
    }
    private static float texV(Point p) {
        return (.5f + 127f*(float)Mth.clamp((2.95-p.y())/4.17,0,1))/MAP;
    }

    // Ear clipping preserves the concave inner opening; no rectangular feather sheet covers it.
    private static List<Triangle> triangulate() {
        List<Point> points = new ArrayList<>(List.of(OUTLINE));
        List<Triangle> mesh = new ArrayList<>();
        final double eps=1.e-8;
        while(points.size()>3) {
            boolean cut=false;
            for(int i=0;i<points.size();i++) {
                Point a=points.get(Math.floorMod(i-1,points.size())), b=points.get(i), c=points.get((i+1)%points.size());
                if(cross(a,b,c)<=eps) continue;
                boolean occupied=false;
                for(Point p:points) {
                    if(p==a||p==b||p==c) continue;
                    if(cross(a,b,p)>=-eps && cross(b,c,p)>=-eps && cross(c,a,p)>=-eps){occupied=true;break;}
                }
                if(occupied) continue;
                subdivide(mesh,a,b,c);
                points.remove(i);
                cut=true;
                break;
            }
            if(!cut) throw new IllegalStateException("Self-intersecting Phoenix wing contour");
        }
        subdivide(mesh, points.get(0),points.get(1),points.get(2));
        return List.copyOf(mesh);
    }

    private static void subdivide(List<Triangle> mesh, Point a, Point b, Point c) {
        int n=SUBDIVISIONS;
        for(int i=0;i<n;i++){
            for(int j=0;j<n-i;j++){
                Point p=sample(a,b,c,i,j,n), q=sample(a,b,c,i+1,j,n), r=sample(a,b,c,i,j+1,n);
                mesh.add(new Triangle(p,q,r));
                if(i+j<n-1) mesh.add(new Triangle(q,sample(a,b,c,i+1,j+1,n),r));
            }
        }
    }
    private static Point sample(Point a,Point b,Point c,int i,int j,int n){
        return new Point(a.x()+((b.x()-a.x())*i+(c.x()-a.x())*j)/n,
            a.y()+((b.y()-a.y())*i+(c.y()-a.y())*j)/n);
    }
    private static double cross(Point a, Point b, Point c) {
        return (b.x()-a.x())*(c.y()-a.y())-(b.y()-a.y())*(c.x()-a.x());
    }

    private static void drawTail(VertexConsumer body, VertexConsumer glow, Matrix4f mat, Matrix3f norm,
                                 Vec3 root, Vec3 right, Vec3 back, Vec3 camera, float time, double phase,
                                 double size, float gain, boolean dark, Tail tail, int index) {
        Vec3 start = surface(root,right,back,tail.u(),tail.v(),phase,size);
        Vec3 lastA=null,lastB=null;
        double angle=phase + tail.phase();
        float v0 = (index%4 == 1 ? 192.5f : 128.5f)/MAP;
        float v1 = (index%4 == 1 ? 223.5f : 191.5f)/MAP;
        for(int i=0;i<=TRAIL_STEPS;i++){
            double t = i/(double)TRAIL_STEPS;
            double xf = tail.length()*(.79*t+.21*t*t);
            double yf = (tail.crest() ? .40 : .16)*Math.sin(Math.PI*t) - tail.drop()*Math.pow(t,1.27)
                + (.07+.22*t)*Math.sin(angle-t*5.8)*t;
            double zf = (.34+.18*tail.u())*t+.42*t*t+.16*t*Math.cos(angle-5.9*t);
            Vec3 center=start.add(right.scale(xf*size)).add(0,yf*size,0).add(back.scale(zf*size));
            double width=(.79+.49*Math.sin(t*Math.PI))*tail.width()*Math.pow(1.015-t,.73)*size;
            Vec3 orth=UP.scale(1).add(right.scale(tail.drop()*.2)).add(back.scale(.29*Math.sin(angle+t*2.8))).normalize();
            Vec3 a=center.add(orth.scale(width)), b=center.subtract(orth.scale(width));
            if(lastA!=null) {
                float alpha = clearance(camera,center)*gain*(.94f-.41f*(float)t);
                if(alpha>.01f) {
                    float u0 = (.5f+255f*(i-1)/TRAIL_STEPS)/MAP, u1=(.5f+255f*i/TRAIL_STEPS)/MAP;
                    PhoenixFiveVfx.quadTex(index%3==2 && t>.54 ? body : glow, mat,norm,lastA,a,b,lastB,
                        u0,v0,u1,v1, 1f, dark?.93f:1f, dark?.86f:.98f,alpha);
                }
            }
            lastA=a;lastB=b;
        }
    }

    private static void drawEmbers(VertexConsumer glow, Matrix4f mat, Matrix3f norm, Vec3 root, Vec3 right,
                                   Vec3 back, Vec3 camera, float time, double phase, double size, float gain) {
        for(int i=0;i<9;i++){
            double age=(time*.035+i*.143+phase*.012)%1.0;
            if(age<0)age+=1;
            double u=.28+(i%7)*.095;
            Vec3 edge=surface(root,right,back,u, .91,phase,size);
            Vec3 center=edge.add(right.scale(size*(.22+1.69*age))).add(0,-size*(.10+age*age*1.05),0)
                .add(back.scale(.27+age*.55));
            Vec3 view=camera.subtract(center).normalize();
            Vec3 axis=view.cross(UP).normalize();
            if(axis.lengthSqr()<.01) axis=right;
            double sz = (.018+.026*(i%3))*size*(1.0-.6*age);
            Vec3 above=UP.scale(sz*.65), along=axis.scale(sz);
            float alpha=clearance(camera,center)*gain*(1f-(float)age)*.93f;
            PhoenixFiveVfx.quadTex(glow,mat,norm,center.subtract(along).add(above),center.add(along).add(above),
                center.add(along).subtract(above),center.subtract(along).subtract(above),
                .38f,224.5f/MAP,.62f,255.5f/MAP,1f,.96f,.72f,alpha);
        }
    }

    private static float clearance(Vec3 camera, Vec3 point) {
        return Mth.clamp(((float)point.distanceToSqr(camera)-.49f)/1.24f,0f,1f);
    }
}
