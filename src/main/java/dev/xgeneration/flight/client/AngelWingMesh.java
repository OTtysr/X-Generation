package dev.xgeneration.flight.client;

import com.google.gson.*;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.io.Reader;
import java.util.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Immutable, reload-time bake of this rig's per-face Bedrock cuboids into player-model space. */
public final class AngelWingMesh {
    private static final float UNIT=1f/16, DEG=(float)(Math.PI/180);
    private static final String[] FACES={"north","south","east","west","up","down"};
    // Game-space UL,UR,LR,LL from the author's Blockbench face frame, with X,Y,Z as bits 0,1,2.
    private static final int[][] CORNERS={{4,5,7,6},{1,0,2,3},{0,4,6,2},{5,1,3,7},{5,4,0,1},{3,2,6,7}};
    private static final int[][] NORMALS={{0,0,1},{0,0,-1},{-1,0,0},{1,0,0},{0,-1,0},{0,1,0}};
    private static final int STRIDE=8;
    private record Bone(String name,float dx,float dy,float dz,Quaternionf rest,float[] vertices,Bone[] children){}
    private final Bone root;
    private AngelWingMesh(Bone root){this.root=root;}

    static AngelWingMesh read(Reader reader){ return read(reader,"body_mount"); }
    public static AngelWingMesh read(Reader reader,String rootName){
        JsonObject geo=JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject desc=geo.getAsJsonObject("description");
        int w=desc.get("texture_width").getAsInt(), h=desc.get("texture_height").getAsInt();
        if(w<=0||h<=0)throw new IllegalArgumentException("Invalid wing texture dimensions");
        Map<String,JsonObject> nodes=new LinkedHashMap<>();
        Map<String,List<String>> children=new HashMap<>();
        for(var element:geo.getAsJsonArray("bones")){
            JsonObject b=element.getAsJsonObject(); String name=b.get("name").getAsString();
            if(nodes.putIfAbsent(name,b)!=null)throw new IllegalArgumentException("Duplicate wing bone "+name);
            if(b.has("parent"))children.computeIfAbsent(b.get("parent").getAsString(),k->new ArrayList<>()).add(name);
        }
        Set<String> seen=new HashSet<>();
        Bone root=build(rootName,new Vector3f(),nodes,children,seen,w,h);
        if(seen.size()!=nodes.size()) throw new IllegalArgumentException("Unreachable wing bones");
        return new AngelWingMesh(root);
    }
    private static Bone build(String name,Vector3f parent,Map<String,JsonObject> nodes,Map<String,List<String>> children,
                              Set<String> seen,int w,int h){
        JsonObject b=nodes.get(name); if(b==null||!seen.add(name))throw new IllegalArgumentException("Invalid wing tree at "+name);
        Vector3f pivot=point(vec(b,"pivot"));
        JsonArray cubes=b.getAsJsonArray("cubes");int capacity=cubes==null?0:cubes.size()*24*STRIDE,idx=0;
        float[] vertices=new float[capacity];
        if(cubes!=null)for(var el:cubes)idx=bakeCube(el.getAsJsonObject(),pivot,vertices,idx,w,h);
        List<String> kids=children.getOrDefault(name,List.of());Bone[] bones=new Bone[kids.size()];
        for(int i=0;i<bones.length;i++)bones[i]=build(kids.get(i),pivot,nodes,children,seen,w,h);
        Quaternionf rest=b.has("rotation")?rotation(vec(b,"rotation")):null;
        return new Bone(name,pivot.x-parent.x,pivot.y-parent.y,pivot.z-parent.z,rest,
                idx==capacity?vertices:Arrays.copyOf(vertices,idx),bones);
    }
    private static Vector3f vec(JsonObject obj,String key){
        var a=obj.getAsJsonArray(key);
        return new Vector3f(a.get(0).getAsFloat(),a.get(1).getAsFloat(),a.get(2).getAsFloat());
    }
    // Geo has ALREADY mirrored X compared with BB. Convert +up/-back to vanilla +down/+back once.
    // All positions including bone pivots use absolute player coordinates before subtracting their parent.
    private static Vector3f point(Vector3f v){return v.set(v.x*UNIT,(24-v.y)*UNIT,-v.z*UNIT);}
    private static Quaternionf rotation(Vector3f geo){
        // Bedrock exports cube Euler [-BB.x,-BB.y,BB.z]. For this art all 174 fixed rotations are pure Z.
        return new Quaternionf().rotationZYX(geo.z*DEG,-geo.y*DEG,-geo.x*DEG);
    }
    private static int bakeCube(JsonObject c,Vector3f bone,float[] out,int idx,int w,int h){
        Vector3f orig=vec(c,"origin"),size=vec(c,"size");
        Vector3f a=point(new Vector3f(orig)), b=point(orig.add(size,new Vector3f()));
        float x0=Math.min(a.x,b.x), x1=Math.max(a.x,b.x), y0=Math.min(a.y,b.y), y1=Math.max(a.y,b.y),
              z0=Math.min(a.z,b.z), z1=Math.max(a.z,b.z);
        Vector3f pin=c.has("pivot")?point(vec(c,"pivot")):new Vector3f();
        Quaternionf q=c.has("rotation")?rotation(vec(c,"rotation")):null;
        JsonObject uvs=c.getAsJsonObject("uv");
        for(int f=0;f<6;f++){
            JsonObject uv=uvs.getAsJsonObject(FACES[f]); if(uv==null)continue;
            var tex=uv.getAsJsonArray("uv");var sz=uv.getAsJsonArray("uv_size");
            float u0=tex.get(0).getAsFloat()/w,v0=tex.get(1).getAsFloat()/h;
            float u1=u0+sz.get(0).getAsFloat()/w,v1=v0+sz.get(1).getAsFloat()/h;
            // Bedrock reverses BOTH UV dimensions for caps; preserve signed widths of mirrored plumage sides.
            if(f>=4){float t=u0;u0=u1;u1=t;t=v0;v0=v1;v1=t;}
            Vector3f n=new Vector3f(NORMALS[f][0],NORMALS[f][1],NORMALS[f][2]);if(q!=null)q.transform(n);
            for(int i=0;i<4;i++){
                int bits=CORNERS[f][i];var p=new Vector3f((bits&1)!=0?x1:x0,(bits&2)!=0?y1:y0,(bits&4)!=0?z1:z0);
                if(q!=null){p.sub(pin);q.transform(p);p.add(pin);}p.sub(bone);
                out[idx++]=p.x;out[idx++]=p.y;out[idx++]=p.z;out[idx++]=(i==1||i==2)?u1:u0;out[idx++]=i>=2?v1:v0;
                out[idx++]=n.x;out[idx++]=n.y;out[idx++]=n.z;
            }
        }
        return idx;
    }

    public void render(PoseStack stack,VertexConsumer sink,int light,Map<String,Quaternionf> rotations){
        render(stack,sink,light,rotations,Set.of());
    }
    public void render(PoseStack stack,VertexConsumer sink,int light,Map<String,Quaternionf> rotations,Set<String> hidden){
        emit(root,stack,sink,light,rotations,hidden);
    }
    private static void emit(Bone b,PoseStack s,VertexConsumer sink,int light,Map<String,Quaternionf> rotations,Set<String> hidden){
        if(hidden.contains(b.name))return;
        s.pushPose();s.translate(b.dx,b.dy,b.dz);
        if(b.rest!=null)s.mulPose(b.rest);
        Quaternionf authored=rotations.get(b.name);if(authored!=null)s.mulPose(authored);
        var frame=s.last();Matrix4f m=frame.pose();Matrix3f n=frame.normal();float[] v=b.vertices;
        for(int i=0;i<v.length;i+=STRIDE){
            sink.vertex(m,v[i],v[i+1],v[i+2]).color(255,255,255,255).uv(v[i+3],v[i+4])
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light).normal(n,v[i+5],v[i+6],v[i+7]).endVertex();
        }
        for(var child:b.children)emit(child,s,sink,light,rotations,hidden);
        s.popPose();
    }
}
