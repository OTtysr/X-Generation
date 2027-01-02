package dev.xgeneration.genetics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;

/** Live plate just inside the angled chamber glass. Uses the same persisted graph as the terminal. */
final class GeneSpecimenRenderer {
    private static final RenderType GLOW=RenderType.entityTranslucent(XGeneration.id("textures/misc/feral_pixel.png"));
    private static final int GREEN=0x9affb7, AMBER=0xffb36a, BLUE=0x76c7f4;
    private static final float GRAPH_INSET=.105f;
    private GeneSpecimenRenderer(){}
    static void render(Genetics.StorageBay bay,float partial,PoseStack pose,MultiBufferSource buffers){
        var mesh=new Plate(pose.last(),buffers.getBuffer(GLOW));
        float water=bay.displayWaterMb(partial)/Genetics.WATER_CAPACITY;
        if(water>0)mesh.water(water);
        var sample=bay.get(Genetics.LAB_BAY);
        if(!GeneSurvey.canAnalyse(sample))return;
        var a=GeneAnalysis.read(sample);
        boolean blood=BloodSyringe.filled(sample);
        float t=(bay.getLevel().getGameTime()%12000)+partial;
        if(a.scanned()){
            for(var e:a.spine())if(a.alive(e[0])&&a.alive(e[1])){
                int col=blood?(GeneAnalysis.BLOOD_FACTOR_LIGHT[GeneAnalysis.bloodFactorOfNode(e[0])]&0xFFFFFF)
                    :(e[0]<GeneAnalysis.GREEN?GREEN:AMBER);
                connect(mesh,a,e,col,t);
            }
            for(int i=0;i<GeneAnalysis.LINKS;i++)if(a.linked(i))
                connect(mesh,a,a.edge(i),a.bypass(i)?BLUE:AMBER,t);
            for(int i=0;i<GeneAnalysis.NODES;i++)if(a.alive(i)){
                boolean orange=i>=GeneAnalysis.GREEN;
                int col=blood?(GeneAnalysis.BLOOD_FACTOR_LIGHT[GeneAnalysis.bloodFactorOfNode(i)]&0xFFFFFF)
                    :(orange?AMBER:GREEN);
                mesh.halo(x(a,i),y(a,i),radius(i),col,t,i,orange);
            }
        }else{
            mesh.halo(-.07f,1.11f,.018f,BLUE,t,1,false);
            mesh.halo(.03f,1.23f,.014f,BLUE,t,2,false);
            mesh.halo(.09f,1.04f,.012f,BLUE,t,3,false);
        }
        var spheres=mesh.out();
        if(!a.scanned()){
            sphere(pose.last(),spheres,-.07f,1.11f,.018f,BLUE,pulse(t,1,false));
            sphere(pose.last(),spheres,.03f,1.23f,.014f,BLUE,pulse(t,2,false));
            sphere(pose.last(),spheres,.09f,1.04f,.012f,BLUE,pulse(t,3,false));
            return;
        }
        for(int i=0;i<GeneAnalysis.NODES;i++)if(a.alive(i)){
            boolean orange=i>=GeneAnalysis.GREEN;
            int col=blood?(GeneAnalysis.BLOOD_FACTOR_LIGHT[GeneAnalysis.bloodFactorOfNode(i)]&0xFFFFFF)
                :(orange?AMBER:GREEN);
            sphere(pose.last(),spheres,x(a,i),y(a,i),radius(i),col,pulse(t,i,orange));
        }
    }
    private static float radius(int i){return i==0?.023f:i>=GeneAnalysis.GREEN?.017f:.019f;}
    private static float pulse(float t,int i,boolean unstable){
        float angle=t*(unstable?.23f:.14f)+i*2.4f;
        return .9f+.1f*Mth.sin(angle);
    }
    private static float x(GeneAnalysis a,int id){return -.002f-.445f*(a.pointX(id)-102)/164f;}
    private static float y(GeneAnalysis a,int id){return 1.12f+.45f*(145-a.pointY(id))/78f;}
    private static float glassDepth(float y){return -.5f+.1484f+(y-.7083f)*.4663f;}
    private static float depth(float y){return glassDepth(y)+GRAPH_INSET;}
    private static void connect(Plate m,GeneAnalysis a,int[] e,int color,float t){
        m.line(x(a,e[0]),y(a,e[0]),x(a,e[1]),y(a,e[1]),color,t,e[0]*.37f+e[1]*.61f);
    }
    private static void sphere(PoseStack.Pose pose,VertexConsumer out,float x,float y,float r,int rgb,float pulse){
        float z=depth(y); final int rings=7, sides=12;
        for(int h=0;h<rings;h++)for(int k=0;k<sides;k++){
            vertexSphere(pose,out,x,y,z,r,rgb,pulse,h,k,rings,sides);
            vertexSphere(pose,out,x,y,z,r,rgb,pulse,h+1,k,rings,sides);
            vertexSphere(pose,out,x,y,z,r,rgb,pulse,h+1,k+1,rings,sides);
            vertexSphere(pose,out,x,y,z,r,rgb,pulse,h,k+1,rings,sides);
        }
    }
    private static void vertexSphere(PoseStack.Pose pose,VertexConsumer out,float x,float y,float z,float r,int color,
                                     float pulse,int h,int k,int rings,int sides){
        float lat=Mth.PI*(h/(float)rings-.5f), lon=Mth.TWO_PI*k/sides;
        float nx=Mth.cos(lat)*Mth.cos(lon),ny=Mth.sin(lat),nz=Mth.cos(lat)*Mth.sin(lon);
        // Colored shell with a small bright core, specular spot and dark far side.
        float front=Math.max(0,-.30f*nx+.37f*ny-.88f*nz);
        float diffuse=pulse*(.37f+.63f*front);
        float core=(float)Math.pow(front,8)*.55f;
        out.vertex(pose.pose(),x+r*nx,y+r*ny,z+r*nz)
            .color(channel(color>>16,diffuse,core),channel(color>>8,diffuse,core),channel(color,diffuse,core),255)
            .uv(.5f,.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
            .normal(pose.normal(),nx,ny,nz).endVertex();
    }
    private static int channel(int c,float shade,float core){
        return (int)Mth.lerp(core,(c&255)*shade,255f);
    }
    private record Plate(PoseStack.Pose pose,VertexConsumer out) {
        void vertex(float x,float y,float bias,int color,float alpha,float u,float v){
            // The OBJ pane is z=.1484 at y=.7083 and rises at a slope of .4663.
            float z=glassDepth(y)+bias;
            out.vertex(pose.pose(),x,y,z)
                .color((color>>16)&255,(color>>8)&255,color&255,(int)(alpha*255))
                .uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.normal(),0,.42f,-.91f).endVertex();
        }
        void quad(float ax,float ay,float bx,float by,float cx,float cy,float dx,float dy,float bias,int color,float a){
            vertex(ax,ay,bias+GRAPH_INSET,color,a,0,0);vertex(bx,by,bias+GRAPH_INSET,color,a,1,0);
            vertex(cx,cy,bias+GRAPH_INSET,color,a,1,1);vertex(dx,dy,bias+GRAPH_INSET,color,a,0,1);
        }
        void waterFace(float left,float right,float base,float top,float inset,int color,float alpha){
            vertex(left,base,inset,color,alpha,0,0);vertex(left,top,inset,color,alpha,0,1);
            vertex(right,top,inset,color,alpha,1,1);vertex(right,base,inset,color,alpha,1,0);
        }
        void water(float fraction){
            final float left=-.298f,right=.298f,base=.720f;
            float top=Mth.lerp(fraction,base,1.488f);
            // Horizontal surface with a visible front meniscus. At 50% it reaches the exact vertical midpoint.
            waterFace(left,right,base,top,.019f,0x287ec0,.31f);
            float lip=Math.min(.009f,top-base);
            waterFace(left,right,top-lip,top,.016f,0x9ae9ff,.72f);
            vertex(left,top,.019f,0x77d9f5,.46f,0,0);
            vertex(left,top,.151f,0x4793c3,.32f,0,1);
            vertex(right,top,.151f,0x4793c3,.32f,1,1);
            vertex(right,top,.019f,0x77d9f5,.46f,1,0);
        }
        void line(float x,float y,float x2,float y2,int color,float t,float phase){
            stroke(x,y,x2,y2,.005f,color,.31f,.009f);
            stroke(x,y,x2,y2,.0016f,color,.85f,.007f);
            float speed=color==AMBER?.019f:color==BLUE?.037f:.027f;
            float head=t*speed+phase;
            head-=(float)Math.floor(head);
            float tail=Math.max(0,head-.16f);
            float hx=Mth.lerp(head,x,x2),hy=Mth.lerp(head,y,y2);
            stroke(Mth.lerp(tail,x,x2),Mth.lerp(tail,y,y2),hx,hy,.0028f,0xd6fff5,.73f,.004f);
        }
        void stroke(float x,float y,float x2,float y2,float width,int color,float alpha,float bias){
            float dx=x2-x,dy=y2-y;
            float half=width/(float)Math.max(.001,Math.hypot(dx,dy));
            float nx=-dy*half,ny=dx*half;
            quad(x+nx,y+ny,x2+nx,y2+ny,x2-nx,y2-ny,x-nx,y-ny,bias,color,alpha);
        }
        void halo(float x,float y,float r,int color,float t,int id,boolean unstable){
            float phase=t*(unstable?.20f:.12f)+id*1.73f;
            float wave=.5f+.5f*Mth.sin(phase);
            float edge=r*(1.24f+.14f*wave);
            band(x,y,r*.91f,edge+.004f,0,Mth.TWO_PI,16,color,.19f+.08f*wave,.012f);
            band(x,y,edge,edge+.002f,phase,unstable?1.45f:2.75f,10,color,.62f,.009f);
            band(x,y,edge,edge+.0015f,phase+Mth.PI,1.18f,6,color,.42f,.009f);
            if(id==0)band(x,y,edge+.004f,edge+.005f,-phase*.7f,1.8f,8,color,.4f,.01f);
        }
        void band(float x,float y,float inner,float outer,float from,float span,int steps,int color,float alpha,float bias){
            for(int i=0;i<steps;i++){
                float a=from+span*i/steps,b=from+span*(i+1)/steps;
                float ca=Mth.cos(a),sa=Mth.sin(a),cb=Mth.cos(b),sb=Mth.sin(b);
                quad(x+inner*ca,y+inner*sa,x+outer*ca,y+outer*sa,
                     x+outer*cb,y+outer*sb,x+inner*cb,y+inner*sb,bias,color,alpha);
            }
        }
    }
}
