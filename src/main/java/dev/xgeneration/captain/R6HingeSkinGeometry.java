// XG ModEngine SDK 0.10.0 Forge skin adapter, scoped to shield users.
package dev.xgeneration.captain;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Exact face/UV extraction from the actual baked vanilla cuboid, then a planar rigid split. */
final class R6HingeSkinGeometry {
    record Vertex(float x,float y,float z,float u,float v) {
        Vertex shiftY(float offset) {return new Vertex(x,y-offset,z,u,v);}
    }
    record Quad(List<Vertex> vertices,float nx,float ny,float nz,boolean cap) {
        Quad {vertices=List.copyOf(vertices);}
        Quad shiftY(float offset) {
            return new Quad(vertices.stream().map(v->v.shiftY(offset)).toList(),nx,ny,nz,cap);
        }
    }
    record Split(List<Quad> upper,List<Quad> lower) {}
    record Source(ModelPart.Cube cube,List<Quad> quads) {}
    private R6HingeSkinGeometry() {}

    static Source capture(ModelPart part) {
        // Vanilla player skin parts have one leaf cuboid; unknown modified model layouts fall back.
        if(part.getAllParts().count()!=1) throw new IllegalArgumentException("Non-leaf skin part");
        List<ModelPart.Cube> cubes=new ArrayList<>();
        part.visit(new PoseStack(),(ignored,path,index,cube)->cubes.add(cube));
        if(cubes.size()!=1) throw new IllegalArgumentException("Not one skin cuboid");
        ModelPart.Cube cube=cubes.get(0);
        Capture capture=new Capture();
        cube.compile(new PoseStack().last(),capture,0,0,1,1,1,1);
        if(capture.quads.size()!=6 || !capture.current.isEmpty())
            throw new IllegalArgumentException("Expected six skin faces");
        for(Quad q:capture.quads) {
            float normals=Math.abs(q.nx)+Math.abs(q.ny)+Math.abs(q.nz);
            if(Math.abs(normals-1)>1e-6 || q.vertices.size()!=4)
                throw new IllegalArgumentException("Not an axis-aligned skin face");
        }
        return new Source(cube,List.copyOf(capture.quads));
    }

    /** Geometry cut in ORIGINAL part-local pixels; result vertices rebased to new hinge pivots. */
    static Split split(Source source,float cutY,float upperPivotY,float lowerPivotY) {
        if(!(source.cube.minY<cutY && cutY<source.cube.maxY))
            throw new IllegalArgumentException("Joint is outside original cuboid");
        List<Quad> upper=new ArrayList<>(), lower=new ArrayList<>();
        Quad top=null,bottom=null,front=null;
        for(Quad q:source.quads) {
            if(q.ny<-.9f){top=q;upper.add(q.shiftY(upperPivotY));}
            else if(q.ny>.9f){bottom=q;lower.add(q.shiftY(lowerPivotY));}
            else {
                if(q.nz<-.9f) front=q;
                upper.add(clipSide(q,cutY,true).shiftY(upperPivotY));
                lower.add(clipSide(q,cutY,false).shiftY(lowerPivotY));
            }
        }
        if(upper.size()!=5 || lower.size()!=5 || top==null || bottom==null || front==null)
            throw new IllegalArgumentException("Unexpected face arrangement");
        // The original skin has no internal joint texels. Borrow the nearest front-face
        // texel row on each segment; keep its alpha and do not repaint original UV rectangles.
        upper.add(cap(bottom,front,cutY,cutY-.5f).shiftY(upperPivotY));
        lower.add(cap(top,front,cutY,cutY+.5f).shiftY(lowerPivotY));
        return new Split(List.copyOf(upper),List.copyOf(lower));
    }

    private static Quad clipSide(Quad face,float y,boolean upper) {
        List<Vertex> out=new ArrayList<>(4);
        for(Vertex v:face.vertices) {
            if(upper ? v.y<=y : v.y>=y) {out.add(v);continue;}
            Vertex mate=face.vertices.stream().filter(p->p.x==v.x && p.z==v.z && p.y!=v.y).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("Skin side is not rectangular"));
            out.add(interpolate(v,mate,y));
        }
        return new Quad(out,face.nx,face.ny,face.nz,false);
    }

    private static Vertex interpolate(Vertex a,Vertex b,float y) {
        float t=(y-a.y)/(b.y-a.y);
        return new Vertex(a.x,y,a.z,a.u+t*(b.u-a.u),a.v+t*(b.v-a.v));
    }

    private static Quad cap(Quad original,Quad front,float y,float sampleY) {
        List<Vertex> out=new ArrayList<>(4);
        for(Vertex v:original.vertices) {
            var edge=front.vertices.stream().filter(p->p.x==v.x).toList();
            if(edge.size()!=2 || edge.get(0).y==edge.get(1).y)
                throw new IllegalArgumentException("Cannot sample skin seam");
            Vertex uv=interpolate(edge.get(0),edge.get(1),sampleY);
            out.add(new Vertex(v.x,y,v.z,uv.u,uv.v));
        }
        return new Quad(out,original.nx,original.ny,original.nz,true);
    }

    static void draw(List<Quad> quads,boolean caps,PoseStack.Pose pose,VertexConsumer sink,
                     int light,int overlay,float r,float g,float b,float a) {
        for(Quad face:quads) {
            if(face.cap && !caps) continue; // Avoid coplanar internal faces on straight joints.
            Vector3f normal=pose.normal().transform(new Vector3f(face.nx,face.ny,face.nz));
            for(Vertex v:face.vertices) {
                Vector3f pos=pose.pose().transformPosition(new Vector3f(v.x/16f,v.y/16f,v.z/16f));
                sink.vertex(pos.x,pos.y,pos.z,r,g,b,a,v.u,v.v,overlay,light,normal.x,normal.y,normal.z);
            }
        }
    }

    private static final class Capture implements VertexConsumer {
        final List<Quad> quads=new ArrayList<>();
        final List<Vertex> current=new ArrayList<>(4);
        @Override public void vertex(float x,float y,float z,float r,float g,float b,float a,float u,float v,
                                     int overlay,int light,float nx,float ny,float nz) {
            current.add(new Vertex(x*16,y*16,z*16,u,v));
            if(current.size()==4){quads.add(new Quad(current,nx,ny,nz,false));current.clear();}
        }
        @Override public VertexConsumer vertex(double x,double y,double z){throw new UnsupportedOperationException();}
        @Override public VertexConsumer color(int r,int g,int b,int a){return this;}
        @Override public VertexConsumer uv(float u,float v){return this;}
        @Override public VertexConsumer overlayCoords(int u,int v){return this;}
        @Override public VertexConsumer uv2(int u,int v){return this;}
        @Override public VertexConsumer normal(float x,float y,float z){return this;}
        @Override public void endVertex(){throw new UnsupportedOperationException();}
        @Override public void defaultColor(int r,int g,int b,int a){}
        @Override public void unsetDefaultColor(){}
    }
}
