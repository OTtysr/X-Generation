package dev.xgeneration.client;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class PlayerHalo {
    private PlayerHalo() {}

    private static final int[][] FACES={{0,2,3,1},{4,5,7,6},{0,1,5,4},{2,6,7,3},{0,4,6,2},{1,3,7,5}};

    // Offset the expanded silhouette behind the opaque skin along each eye ray.
    // Perspective stays fixed and the scene depth buffer still hides occluded limbs.
    public static void shell(VertexConsumer out,Matrix4f pose,ModelPart.Cube box,float pad,int alpha,int color,float fraction) {
        shell(out,pose,box,pad,alpha,color,fraction,.62f);
    }

    private static void shell(VertexConsumer out,Matrix4f pose,ModelPart.Cube box,float pad,int alpha,int color,float fraction,float depth) {
        if(fraction<=0)return;
        float top=box.maxY-(box.maxY-box.minY)*fraction;
        Vector3f[] v=new Vector3f[8];
        for (int i=0;i<8;i++) {
            Vector3f p=pose.transformPosition((i&1)==0?box.minX/16-pad:box.maxX/16+pad,
                    (i&2)==0?top/16-pad:box.maxY/16+pad,
                    (i&4)==0?box.minZ/16-pad:box.maxZ/16+pad,new Vector3f());
            if (p.z>-.15f) return;
            v[i]=p.mul(1-depth/p.z);
        }
        for (int[] face:FACES) for (int i:face)
            out.vertex(v[i].x,v[i].y,v[i].z).color(color>>16&255,color>>8&255,color&255,alpha).endVertex();
    }

    // Three cross-sections follow the same pivot and bend plane as the rendered limb.
    // The middle section uses half the bend, so adjacent sections share an edge.
    public static void articulatedShell(VertexConsumer out,Matrix4f pose,ModelPart.Cube box,
            float pad,int alpha,int color,float fraction,float axis,float bend,float depth) {
        if(fraction<=0)return;
        if(Math.abs(bend)<.012f){shell(out,pose,box,pad,alpha,color,fraction,depth);return;}
        float min=box.minY/16f,max=box.maxY/16f;
        float hinge=(min+max)*.5f;
        float x=(box.minX+box.maxX)/32f,z=(box.minZ+box.maxZ)/32f;
        float top=max-(max-min)*fraction-pad;
        float[] y={top,Math.max(top,hinge),max+pad};
        int[] order={0,1,3,2};
        var vertices=new Vector3f[3][4];
        float ax=(float)Math.cos(axis),az=(float)Math.sin(axis);
        for(int i=0;i<3;i++){
            float t=i==2?1f:i==1?.5f:top>=hinge?1f:0f;
            if(i==1 && top>=hinge)t=1f;
            var rotation=new Quaternionf().rotationAxis(t*bend,ax,0,az);
            for(int j=0;j<4;j++){
                int corner=order[j];
                float vx=(corner&1)==0?box.minX/16f-pad:box.maxX/16f+pad;
                float vz=(corner&2)==0?box.minZ/16f-pad:box.maxZ/16f+pad;
                var v=new Vector3f(vx-x,y[i]-hinge,vz-z);
                rotation.transform(v);
                pose.transformPosition(v.add(x,hinge,z));
                if(v.z>-.15f)return;
                vertices[i][j]=v.mul(1-depth/v.z);
            }
        }
        for(int j=0;j<4;j++){
            int n=(j+1)&3;
            if(top<hinge)quad(out,vertices[0][j],vertices[0][n],vertices[1][n],vertices[1][j],color,alpha);
            quad(out,vertices[1][j],vertices[1][n],vertices[2][n],vertices[2][j],color,alpha);
        }
        quad(out,vertices[0][3],vertices[0][2],vertices[0][1],vertices[0][0],color,alpha);
        quad(out,vertices[2][0],vertices[2][1],vertices[2][2],vertices[2][3],color,alpha);
    }

    private static void quad(VertexConsumer out,Vector3f a,Vector3f b,Vector3f c,Vector3f d,int rgb,int alpha){
        vertex(out,a,rgb,alpha);vertex(out,b,rgb,alpha);vertex(out,c,rgb,alpha);vertex(out,d,rgb,alpha);
    }
    private static void vertex(VertexConsumer out,Vector3f v,int rgb,int alpha){
        out.vertex(v.x,v.y,v.z).color(rgb>>16&255,rgb>>8&255,rgb&255,alpha).endVertex();
    }
}
