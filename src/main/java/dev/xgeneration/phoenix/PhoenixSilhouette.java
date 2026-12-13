package dev.xgeneration.phoenix;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Compute the exterior of the union of all projected posed armor cubes, not their individual edges. */
final class PhoenixSilhouette {
    private record P(double x,double y,float w,Vector3f p){}
    private record Hull(List<P> h,double x0,double y0,double x1,double y1){}
    record Span(double from,double to){}
    static int drawn, suppressed;

    static void render(PoseStack pose,VertexConsumer out,int alpha,ModelPart... parts){
        var projection=new Matrix4f(RenderSystem.getProjectionMatrix());
        var inverse=new Matrix4f(projection).invert();
        var win=Minecraft.getInstance().getWindow();
        // Work in aspect-correct NDC so the offset is the same width on vertical and horizontal edges.
        var aspect=(double)Math.max(1,win.getWidth())/Math.max(1,win.getHeight());
        var epsilon=1.35/Math.max(1,win.getHeight());
        List<Hull> all=new ArrayList<>(34);
        var collector=new Corners(projection,aspect);
        for(var part:parts){
            if(!part.visible||part.skipDraw)continue;
            part.visit(pose,(p,path,index,cube)->{
                collector.points.clear();collector.tooNear=false;
                cube.compile(p,collector,0,0,1,1,1,1);
                if(!collector.tooNear)addHull(collector.points,all,aspect);
            });
        }
        union(out,alpha,projection,inverse,aspect,epsilon,all);
    }

    static void renderFacets(VertexConsumer out,int alpha,java.util.function.Consumer<net.minecraft.client.renderer.MultiBufferSource> render){
        var projection=new Matrix4f(RenderSystem.getProjectionMatrix());
        var win=Minecraft.getInstance().getWindow();
        var aspect=(double)Math.max(1,win.getWidth())/Math.max(1,win.getHeight());
        List<Hull> all=new ArrayList<>(96);
        var skip=new Corners(projection,aspect){@Override public VertexConsumer vertex(double x,double y,double z){return this;}};
        var quads=new Corners(projection,aspect){
            int index;
            @Override public void endVertex(){
                if(++index==4){
                    if(!tooNear&&all.size()<960)addHull(points,all,aspect);
                    points.clear();tooNear=false;index=0;
                }
            }
        };
        render.accept(type->type.mode()==com.mojang.blaze3d.vertex.VertexFormat.Mode.QUADS&&
                (type.format()==com.mojang.blaze3d.vertex.DefaultVertexFormat.NEW_ENTITY||
                 type.format()==com.mojang.blaze3d.vertex.DefaultVertexFormat.BLOCK)?quads:skip);
        union(out,alpha,projection,new Matrix4f(projection).invert(),aspect,2.15/Math.max(1,win.getHeight()),all);
    }
    private static void addHull(List<P> points,List<Hull> all,double aspect){
        var h=convex(points);
        if(h.size()<3)return;
        double x0=Double.POSITIVE_INFINITY,y0=x0,x1=Double.NEGATIVE_INFINITY,y1=x1;
        for(var v:h){x0=Math.min(x0,v.x);x1=Math.max(x1,v.x);y0=Math.min(y0,v.y);y1=Math.max(y1,v.y);}
        if(x0<aspect+1&&x1>-aspect-1&&y0<2&&y1>-2)all.add(new Hull(h,x0,y0,x1,y1));
    }
    private static void union(VertexConsumer out,int alpha,Matrix4f projection,Matrix4f inverse,
                              double aspect,double epsilon,List<Hull> all){
        // The inflated clothing shell normally fully contains its base cube; skip exact duplicates/inner hulls.
        boolean[] keep=new boolean[all.size()];java.util.Arrays.fill(keep,true);
        for(int i=0;i<all.size();i++){
            var a=all.get(i);
            for(int j=0;j<all.size()&&keep[i];j++){
                if(i==j||!keep[j])continue;
                var b=all.get(j);
                if(b.x0>a.x0||b.y0>a.y0||b.x1<a.x1||b.y1<a.y1)continue;
                if(a.h.stream().allMatch(v->inside(b.h,v.x,v.y)))keep[i]=false;
            }
        }
        List<Span> cut=new ArrayList<>();
        for(int k=0;k<all.size();k++){
            if(!keep[k])continue;
            var a=all.get(k).h;
            for(int i=0;i<a.size();i++){
                P p=a.get(i),q=a.get((i+1)%a.size());
                double dx=q.x-p.x,dy=q.y-p.y,len=Math.hypot(dx,dy);
                if(len<epsilon*.18)continue;
                double nx=dy/len,ny=-dx/len;
                double sx=p.x+nx*epsilon*.62,sy=p.y+ny*epsilon*.62;
                double ex=q.x+nx*epsilon*.62,ey=q.y+ny*epsilon*.62;
                cut.clear();
                for(int j=0;j<all.size();j++){
                    if(k==j||!keep[j])continue;
                    var b=all.get(j);
                    if(Math.min(sx,ex)>b.x1||Math.max(sx,ex)<b.x0||Math.min(sy,ey)>b.y1||Math.max(sy,ey)<b.y0)continue;
                    var span=covered(b.h,sx,sy,ex,ey);
                    if(span!=null){cut.add(span);suppressed++;}
                }
                cut.sort(Comparator.comparingDouble(Span::from));
                double start=0;
                for(Span c:cut){
                    if(c.from>start)edge(out,projection,inverse,p,q,start,c.from,nx,ny,aspect,epsilon,alpha);
                    start=Math.max(start,c.to);
                    if(start>=1)break;
                }
                if(start<1)edge(out,projection,inverse,p,q,start,1,nx,ny,aspect,epsilon,alpha);
            }
        }
    }
    private static List<P> convex(List<P> coords){
        var s=new ArrayList<>(coords);
        s.sort(Comparator.comparingDouble(P::x).thenComparingDouble(P::y).thenComparingDouble(P::w));
        var unique=new ArrayList<P>(s.size());
        for(var p:s){
            if(unique.isEmpty()){unique.add(p);continue;}
            var q=unique.get(unique.size()-1);
            if(Math.abs(p.x-q.x)>1e-8||Math.abs(p.y-q.y)>1e-8)unique.add(p);
        }
        if(unique.size()<3)return List.of();
        var h=new ArrayList<P>(unique.size()*2);
        for(var p:unique){
            while(h.size()>=2&&cross(h.get(h.size()-2),h.get(h.size()-1),p)<=1e-10)h.remove(h.size()-1);
            h.add(p);
        }
        int start=h.size()+1;
        for(int i=unique.size()-2;i>=0;i--){
            var p=unique.get(i);
            while(h.size()>=start&&cross(h.get(h.size()-2),h.get(h.size()-1),p)<=1e-10)h.remove(h.size()-1);
            h.add(p);
        }
        h.remove(h.size()-1);
        return h;
    }
    private static double cross(P a,P b,P c){return (b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x);}
    private static boolean inside(List<P> h,double x,double y){
        for(int i=0;i<h.size();i++){
            var a=h.get(i);var b=h.get((i+1)%h.size());
            if((b.x-a.x)*(y-a.y)-(b.y-a.y)*(x-a.x)<-1e-10)return false;
        }
        return true;
    }
    private static Span covered(List<P> h,double x,double y,double ex,double ey){
        double lo=0,hi=1;
        for(int j=0;j<h.size();j++){
            var a=h.get(j);var b=h.get((j+1)%h.size());
            double vx=b.x-a.x,vy=b.y-a.y;
            double c=vx*(y-a.y)-vy*(x-a.x);
            double d=vx*(ey-y)-vy*(ex-x);
            if(Math.abs(d)<1e-12){if(c<0)return null;continue;}
            double t=-c/d;
            if(d>0)lo=Math.max(lo,t);else hi=Math.min(hi,t);
            if(lo>=hi)return null;
        }
        return hi-lo>1e-7?new Span(lo,hi):null;
    }
    private static void edge(VertexConsumer out,Matrix4f pro,Matrix4f inv,P p,P q,double a,double b,
                             double nx,double ny,double aspect,double eps,int alpha){
        if(b-a<.002)return;
        // A depth-tested paper-thin exterior quad with a local alpha gradient
        // gives the contour a subpixel feather instead of the fixed GL line edge.
        Vector3f v=point(pro,inv,p,q,a,nx,ny,aspect,eps*.05);
        Vector3f w=point(pro,inv,p,q,b,nx,ny,aspect,eps*.05);
        Vector3f vv=point(pro,inv,p,q,a,nx,ny,aspect,eps*4.2);
        Vector3f ww=point(pro,inv,p,q,b,nx,ny,aspect,eps*4.2);
        if(v.distanceSquared(w)<1e-8)return;
        vertex(out,v,0,0,alpha);vertex(out,w,0,1,alpha);
        vertex(out,ww,1,1,alpha);vertex(out,vv,1,0,alpha);
        drawn++;
    }
    private static void vertex(VertexConsumer out,Vector3f v,int u,int uv,int alpha){
        out.vertex(v.x,v.y,v.z).color(99,252,228,alpha).uv(u,uv)
            .overlayCoords(net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY).uv2(0xf000f0)
            .normal(0,1,0).endVertex();
    }
    private static Vector3f point(Matrix4f pro,Matrix4f inv,P p,P q,double u,double nx,double ny,double aspect,double eps){
        float lambda=(float)(u*p.w/(q.w*(1-u)+p.w*u));
        var v=new Vector3f(p.p).lerp(q.p,lambda);
        var c=pro.transform(new Vector4f(v,1));
        c.x+=(float)(nx*eps*.66/aspect)*c.w;c.y+=(float)(ny*eps*.66)*c.w;
        var a=inv.transform(c);
        return new Vector3f(a.x/a.w,a.y/a.w,a.z/a.w);
    }
    private static class Corners implements VertexConsumer{
        final List<P> points=new ArrayList<>(24);
        final Matrix4f projection;final double aspect;boolean tooNear;
        Corners(Matrix4f p,double aspect){projection=p;this.aspect=aspect;}
        @Override public VertexConsumer vertex(double x,double y,double z){
            var p=new Vector3f((float)x,(float)y,(float)z);var c=projection.transform(new Vector4f(p,1));
            if(c.w<.045||!Float.isFinite(c.w)){tooNear=true;return this;}
            points.add(new P(c.x/c.w*aspect,c.y/c.w,c.w,p));return this;
        }
        @Override public VertexConsumer color(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer uv(float u,float v){return this;}
        @Override public VertexConsumer overlayCoords(int u,int v){return this;}
        @Override public VertexConsumer uv2(int u,int v){return this;}
        @Override public VertexConsumer normal(float x,float y,float z){return this;}
        @Override public void endVertex(){}
        @Override public void defaultColor(int r,int g,int b,int a){}
        @Override public void unsetDefaultColor(){}
    }
}
