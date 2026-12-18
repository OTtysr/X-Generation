package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Layered, depth-tested cloud volume for the travelling storm: no additive outlines or flat discs. */
final class StormAvatarWeatherMesh {
    private static final double TAU=2*Math.PI;
    // This vanilla pass is sorted, depth-tested and color-write-only. Charcoal
    // vertex colors keep it non-luminous even though no world lightmap is sampled.
    private static final RenderType CLOUD=RenderType.entityTranslucentEmissive(
            XGeneration.id("textures/vfx/storm_avatar_vortex.png"),false);
    private static final MultiBufferSource.BufferSource BUFFER=MultiBufferSource.immediate(new BufferBuilder(131072));
    private record Node(Vec3 world,float u,float v,int color,int alpha,float nx,float nz) {}

    private StormAvatarWeatherMesh() {}

    static int draw(PoseStack.Pose pose,Vec3 camera,Vec3 base,double height,double radius,double phase,float opacity) {
        if(!StormInfusionFx.finite(camera) || !StormInfusionFx.finite(base)
                || !Double.isFinite(height) || !Double.isFinite(radius) || !Double.isFinite(phase)
                || !Float.isFinite(opacity) || height<.25 || radius<.25 || opacity<.008f)return 0;
        double distance=Math.sqrt(base.add(0,height*.36,0).distanceToSqr(camera));
        if(distance>116)return 0;
        int slices=distance<40?24:distance<76?17:12;
        int rows=distance<40?15:distance<76?12:9;
        double eyeFraction=Mth.clamp((camera.y-base.y)/height,0,1);
        boolean inside=camera.y>=base.y+.15 && camera.y<=base.y+height*.98
                && camera.subtract(base).horizontalDistance()<radius*width(eyeFraction)*.85;
        float view=(float)(Mth.clamp(opacity,0,1)*(inside?.60:1)*smooth((116-distance)/18));

        int count=0;
        var out=BUFFER.getBuffer(CLOUD);
        try {
            count+=shell(out,pose,camera,base,height,radius,phase,view,0,slices,rows,0,1);
            count+=shell(out,pose,camera,base,height,radius,phase,view,1,slices,rows,0,1);
            if(distance<89) {
                // A ragged scarf blends into the high mouth, not a hard circular cap.
                count+=shell(out,pose,camera,base,height,radius,phase,view,2,slices,
                        Math.max(5,rows/2),.48,1);
            }
        } finally {
            BUFFER.endBatch(CLOUD);
        }
        return count;
    }

    private static int shell(VertexConsumer out,PoseStack.Pose pose,Vec3 camera,Vec3 base,
                             double height,double radius,double clock,float opacity,int layer,
                             int slices,int rows,double low,double high) {
        int drawn=0;
        Node[] lower=row(camera,base,height,radius,clock,opacity,layer,slices,low);
        for(int i=1;i<=rows;i++) {
            double t=Mth.lerp(i/(double)rows,low,high);
            Node[] upper=row(camera,base,height,radius,clock,opacity,layer,slices,t);
            for(int j=0;j<slices;j++) {
                Node a=lower[j],b=lower[j+1],c=upper[j+1],d=upper[j];
                if(Math.max(Math.max(a.alpha,b.alpha),Math.max(c.alpha,d.alpha))<2)continue;
                vertex(out,pose,camera,a);vertex(out,pose,camera,b);
                vertex(out,pose,camera,c);vertex(out,pose,camera,d);
                drawn++;
            }
            lower=upper;
        }
        return drawn;
    }

    private static Node[] row(Vec3 camera,Vec3 base,double height,double radius,double clock,float opacity,
                              int layer,int slices,double t) {
        var result=new Node[slices+1];
        double sway=Math.pow(t,1.27)*radius;
        double windX=sway*(.12*Math.sin(t*2.0+clock*.024)+.045*Math.sin(clock*.039-t*4.4));
        double windZ=sway*(.10*Math.cos(t*2.2+clock*.024)+.035*Math.sin(clock*.047+t*5.2));
        double twist=clock*(.15-.062*t)+t*(1.78+layer*.20)+layer*1.08;
        double falloff=smooth(t/.09)*(1-smooth((t-.83)/.17));
        if(layer==2)falloff*=smooth((t-.48)/.14);
        double outerScale=switch(layer) { case 0 -> .69; case 1 -> 1.00; default -> 1.16; };
        double coverage=switch(layer) { case 0 -> .98; case 1 -> .87; default -> .40; };
        int dark=switch(layer) { case 0 -> 0x20242a; case 1 -> 0x3d4249; default -> 0x62666c; };

        for(int j=0;j<=slices;j++) {
            double theta=j*TAU/slices;
            double angle=theta+twist;
            double turbulence=1+.115*Math.sin(theta*2+t*7.4+clock*.058)
                    +.091*Math.sin(theta*5-t*10.2-clock*.049)
                    +.056*Math.sin(theta*8+t*17.4+clock*.079+layer*.62);
            double outward=radius*width(t)*outerScale*turbulence;
            double highWobble=height*.045*smooth((t-.58)/.42)*Math.sin(theta*3-clock*.079+t*6.4+layer);
            Vec3 point=base.add(windX+Math.cos(angle)*outward,.07+t*height+highWobble,
                    windZ+Math.sin(angle)*outward);
            double rippling=.70+.30*smooth(.52+.36*Math.sin(theta*3.0+t*13.0-clock*.096+layer*.97)
                    +.24*Math.sin(theta*7.0-t*6.2+clock*.074));
            // The fringe dissolves into patches, with no bright concentric rim.
            if(layer==2)rippling*=smooth(.58+.40*Math.sin(theta*4-t*10.6+clock*.050)
                    +.26*Math.sin(theta*9+t*16.7-clock*.053));
            float near=(float)smooth((point.distanceTo(camera)-.60)/2.25);
            int alpha=Mth.clamp((int)(255*opacity*coverage*falloff*near*rippling),0,252);
            double light=.90+.21*t+.14*Math.sin(angle*2+t*7.2+layer)
                    +.10*Math.cos(theta*4.0+t*9.0-clock*.081);
            float u=(float)(j/(double)slices+layer*.29+t*.30-clock*.0073);
            float v=(float)(t*1.55+layer*.18-clock*.0082);
            result[j]=new Node(point,u,v,tone(dark,light),alpha,
                    (float)Math.cos(angle),(float)Math.sin(angle));
        }
        return result;
    }

    private static double width(double t) {
        // A narrow ground contact grows into a deep, broad mouth; subtle low
        // bulge makes the wind mass feel joined to the ground rather than floating.
        return .135+.73*Math.pow(t,1.11)+.19*smooth((t-.70)/.28)
                +.056*Math.exp(-Math.pow((t-.095)/.087,2));
    }

    private static double smooth(double n) {
        double t=Mth.clamp(n,0,1);
        return t*t*(3-2*t);
    }

    private static int tone(int rgb,double shade) {
        return (int)Mth.clamp((rgb>>16&255)*shade,0,255)<<16
                | (int)Mth.clamp((rgb>>8&255)*shade,0,255)<<8
                | (int)Mth.clamp((rgb&255)*shade,0,255);
    }

    private static void vertex(VertexConsumer out,PoseStack.Pose pose,Vec3 camera,Node node) {
        Vec3 p=node.world.subtract(camera);
        out.vertex(pose.pose(),(float)p.x,(float)p.y,(float)p.z)
                .color(node.color>>16&255,node.color>>8&255,node.color&255,node.alpha)
                .uv(node.u,node.v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                .normal(pose.normal(),node.nx,0,node.nz).endVertex();
    }
}
