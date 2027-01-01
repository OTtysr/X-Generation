// XG ModEngine SDK 0.10.0 Forge skin adapter, scoped to shield users.
package dev.xgeneration.captain;

import dev.xgeneration.r6.R15JointMiter;
import dev.xgeneration.r6.R6Transform;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * A single miter ring replaces the existing cut-edge vertices on both skin sections.
 * No filler, cap or additional independent geometry; the original UV of each vertex
 * is retained. All emitted positions are model-space, so the shared edge uses the
 * exact same floats instead of two separately transformed/reprojected vertices.
 */
final class R15MiterSkinGeometry {
    record Joined(List<R6HingeSkinGeometry.Quad> upper,List<R6HingeSkinGeometry.Quad> lower,
                  List<R15JointMiter.Point> ring) {
        Joined {upper=List.copyOf(upper);lower=List.copyOf(lower);ring=List.copyOf(ring);}
    }
    private static final float NORMAL_EPS=1e-10f;
    private R15MiterSkinGeometry(){}

    static Joined join(List<R6HingeSkinGeometry.Quad> upper,List<R6HingeSkinGeometry.Quad> lower,
                       R6Transform upperFrame,R6Transform lowerFrame) {
        // The legacy cap's vertices are only the cached geometry of the cut plane;
        // neither its cap texels nor its face ever enter the R15 render output.
        var top=cap(upper);var bottom=cap(lower);
        List<R6HingeSkinGeometry.Vertex> a=top.vertices();
        List<R6HingeSkinGeometry.Vertex> b=new ArrayList<>(4);
        for(var v:a) {
            var match=bottom.vertices().stream().filter(w->w.x()==v.x()&&w.z()==v.z()).findFirst()
                    .orElseThrow(()->new IllegalArgumentException("Nonmatching native skin cut corners"));
            b.add(match);
        }
        var parent=a.stream().map(v->point(v,upperFrame)).toList();
        var child=b.stream().map(v->point(v,lowerFrame)).toList();
        var ring=R15JointMiter.miter(parent,child).vertices();
        return new Joined(move(upper,a,ring,upperFrame),move(lower,b,ring,lowerFrame),ring);
    }

    private static R6HingeSkinGeometry.Quad cap(List<R6HingeSkinGeometry.Quad> quads) {
        return quads.stream().filter(R6HingeSkinGeometry.Quad::cap).findFirst()
                .orElseThrow(()->new IllegalArgumentException("Missing cached native joint plane"));
    }
    private static R15JointMiter.Point point(R6HingeSkinGeometry.Vertex v,R6Transform t) {
        var xyz=t.rotate(v.x(),v.y(),v.z());
        return new R15JointMiter.Point(t.tx()+xyz[0],t.ty()+xyz[1],t.tz()+xyz[2]);
    }
    private static Vector3f vec(R6HingeSkinGeometry.Vertex v){return new Vector3f(v.x(),v.y(),v.z());}
    private static Vector3f cross(List<R6HingeSkinGeometry.Vertex> v,int i,int j,int k) {
        return vec(v.get(j)).sub(vec(v.get(i))).cross(vec(v.get(k)).sub(vec(v.get(i))));
    }
    private static Vector3f declared(R6HingeSkinGeometry.Quad face,R6Transform t) {
        var n=t.rotate(face.nx(),face.ny(),face.nz());
        return new Vector3f((float)n[0],(float)n[1],(float)n[2]).normalize();
    }
    private static Vector3f normal(Vector3f cross,float winding,Vector3f fallback) {
        if(cross.lengthSquared()<=NORMAL_EPS||!cross.isFinite())return new Vector3f(fallback);
        return cross.normalize().mul(winding);
    }
    private static R6HingeSkinGeometry.Quad quad(List<R6HingeSkinGeometry.Vertex> vertices,Vector3f n){
        return new R6HingeSkinGeometry.Quad(vertices,n.x,n.y,n.z,false);
    }
    private static R6HingeSkinGeometry.Quad triangle(List<R6HingeSkinGeometry.Vertex> vs,int i,int j,int k,
                                                    float winding,Vector3f fallback) {
        var a=vs.get(i);var b=vs.get(j);var c=vs.get(k);
        // Minecraft's vertex format uses QUADS: one real triangle and one degenerate
        // triangle. This is a diagonal of the existing nonplanar side, not a filler.
        return quad(List.of(a,b,c,c),normal(cross(vs,i,j,k),winding,fallback));
    }

    private static List<R6HingeSkinGeometry.Quad> move(List<R6HingeSkinGeometry.Quad> faces,
              List<R6HingeSkinGeometry.Vertex> edge,List<R15JointMiter.Point> ring,R6Transform t) {
        var out=new ArrayList<R6HingeSkinGeometry.Quad>();
        for(var face:faces) {
            if(face.cap())continue;
            var vertices=new ArrayList<R6HingeSkinGeometry.Vertex>(4);
            int moved=0;
            for(var v:face.vertices()) {
                R15JointMiter.Point p=null;
                for(int i=0;i<4;i++){
                    var c=edge.get(i);
                    if(c.x()==v.x()&&c.y()==v.y()&&c.z()==v.z()){p=ring.get(i);moved++;break;}
                }
                if(p==null)p=point(v,t);
                vertices.add(new R6HingeSkinGeometry.Vertex((float)p.x(),(float)p.y(),(float)p.z(),v.u(),v.v()));
            }
            var origNormal=declared(face,t);
            if(moved==0){out.add(quad(vertices,origNormal));continue;} // terminal exterior unchanged
            if(moved!=2)throw new IllegalArgumentException("Expected a native side with exactly two cut vertices");
            var original=face.vertices();
            float winding=cross(original,0,1,2).dot(face.nx(),face.ny(),face.nz())>=0?1:-1;
            var c1=cross(vertices,0,1,2);var c2=cross(vertices,0,2,3);
            float s1=c1.lengthSquared(),s2=c2.lengthSquared();
            // Near-neutral poses and pure planar miters should retain one quad.
            // A nonplanar/concave/bow-tie side receives independent flat triangles.
            if(s1>NORMAL_EPS&&s2>NORMAL_EPS&&c1.dot(c2)>0) {
                var n1=new Vector3f(c1).normalize();var n2=new Vector3f(c2).normalize();
                // Tight enough to show no smoothing, loose enough to ignore float noise.
                if(n1.dot(n2)>=1-1e-6f){
                    out.add(quad(vertices,normal(c1,winding,origNormal)));
                    continue;
                }
            }
            // Choose the stable diagonal with largest minimum triangle area.
            // Each triangle follows original face order, and retains original UV corners.
            float alternate=Math.min(cross(vertices,0,1,3).lengthSquared(),cross(vertices,1,2,3).lengthSquared());
            if(alternate>Math.min(s1,s2)) {
                out.add(triangle(vertices,0,1,3,winding,origNormal));
                out.add(triangle(vertices,1,2,3,winding,origNormal));
            }else{
                out.add(triangle(vertices,0,1,2,winding,origNormal));
                out.add(triangle(vertices,0,2,3,winding,origNormal));
            }
        }
        return List.copyOf(out);
    }
}
