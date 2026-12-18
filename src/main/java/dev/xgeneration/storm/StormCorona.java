package dev.xgeneration.storm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/** Depth-tested, additive local light. Render after the opaque blue channel of every bolt. */
final class StormCorona {
    private static final int LIMIT=160, SIDES=12;
    private static final double[] X=new double[SIDES+1], Y=new double[SIDES+1];
    private static final MultiBufferSource.BufferSource LIGHTS=
            MultiBufferSource.immediate(new BufferBuilder(65536));

    static {
        for(int i=0;i<=SIDES;i++) {
            X[i]=Math.cos(i*Math.PI*2/SIDES);
            Y[i]=Math.sin(i*Math.PI*2/SIDES);
        }
    }

    private VertexConsumer out;
    private int count;

    void light(Matrix4f matrix,Vec3 relative,double radius,double squash,int color,double alpha,boolean cloud) {
        if(count>=LIMIT || alpha<.01 || radius<=0 || !StormInfusionFx.finite(relative))return;
        double distance=relative.length();
        if(distance<.55 || distance>48)return;
        int opacity=Mth.clamp((int)(alpha*255*Math.min(1,(distance-.55)*.64)),0,255);
        if(opacity<2)return;
        if(out==null)out=LIGHTS.getBuffer(RenderType.lightning());
        count++;
        Vec3 normal=cloud?new Vec3(0,-1,0):relative.scale(-1/distance);
        Vec3 side=Math.abs(normal.y)>.997?new Vec3(1,0,0):new Vec3(normal.z,0,-normal.x).normalize();
        Vec3 up=normal.cross(side).scale(radius*squash);
        side=side.scale(radius);
        Vec3 center=relative.add(normal.scale(cloud?.10:.045));
        double cx=center.x,cy=center.y,cz=center.z;
        double x=cx+side.x,y=cy+side.y,z=cz+side.z;
        for(int i=1;i<=SIDES;i++) {
            double nx=cx+side.x*X[i]+up.x*Y[i];
            double ny=cy+side.y*X[i]+up.y*Y[i];
            double nz=cz+side.z*X[i]+up.z*Y[i];
            vertex(matrix,cx,cy,cz,color,opacity);
            vertex(matrix,x,y,z,0,0);
            vertex(matrix,nx,ny,nz,0,0);
            vertex(matrix,cx,cy,cz,color,opacity);
            x=nx;y=ny;z=nz;
        }
    }

    private void vertex(Matrix4f m,double x,double y,double z,int color,int alpha) {
        out.vertex(m,(float)x,(float)y,(float)z)
                .color(color>>16&255,color>>8&255,color&255,alpha).endVertex();
    }

    void flush() {
        if(out==null)return;
        // Coplanar patches of light on the same cloud should add, never occlude each
        // other. Keep the depth test against terrain and the vanilla cloud surface.
        RenderSystem.depthMask(false);
        try {
            LIGHTS.endBatch(RenderType.lightning());
        } finally {
            RenderSystem.depthMask(true);
        }
    }
}
