package dev.xgeneration.sunspot;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

final class SunspotOrbs {
    private static final RenderType TYPE=RenderType.entityTranslucentEmissive(
            ResourceLocation.tryParse("minecraft:textures/block/white_concrete.png"),false);
    private static final int[] COLORS={0x030204,0x060308,0xfffaad,0xffbb37,0xff620c,0xff5200};
    private static final int[] ALPHA={255,255,255,242,95,0};
    private static final float[] RADII={0,.79f,.86f,1,1.18f,1.76f};
    private static final int N=14;
    private static final float[] X=new float[N+1],Y=new float[N+1];
    static {
        for(int i=0;i<=N;i++){
            X[i]=Mth.cos(i*Mth.TWO_PI/N);
            Y[i]=Mth.sin(i*Mth.TWO_PI/N);
        }
    }

    static RenderType renderType() {
        return TYPE;
    }

    static void drawWorldOrb(VertexConsumer out, org.joml.Matrix4f view,
                             double relX, double relY, double relZ, float radius) {
        if (radius < 0.004f) return;
        Vector3f center = view.transformPosition((float) relX, (float) relY, (float) relZ, new Vector3f());
        if (center.z > -0.2f || center.lengthSquared() > 72 * 72) return;
        for (int ring = 1; ring < RADII.length; ring++) {
            for (int k = 0; k < N; k++) {
                vertex(out, center, radius, ring - 1, k);
                vertex(out, center, radius, ring, k);
                vertex(out, center, radius, ring, k + 1);
                vertex(out, center, radius, ring - 1, k + 1);
            }
        }
    }

    private static float sparkingDensity(float spark){
        // This is exactly the original transformation effect at zero: just
        // progressively admit more of the same blackbody particles during Sparking.
        return 26f+36f*Mth.clamp(spark,0f,1f);
    }

    static int sparkingOrbCount(float spark){
        return Mth.ceil(sparkingDensity(spark));
    }

    static void render(PoseStack pose,MultiBufferSource buffers,float time,float progress,boolean releasing,float spark){
        var out=buffers.getBuffer(TYPE);
        float scatter=releasing?1-progress:0;
        float density=sparkingDensity(spark);
        int count=sparkingOrbCount(spark);
        for(int i=0;i<count;i++){
            float life=(time/(32+i%9*3)+i*.618034f)%1;
            float angle=i*2.4f+time*(i%2==0?.029f:-.022f);
            float h=life*2.18f;
            float fade=Mth.sin(life*Mth.PI)*Mth.clamp((progress*2.45f-h+scatter*1.7f)*4,0,1)
                    *Math.min(1,progress*3);
            float radius=(.021f+.012f*(i%5))*fade;
            // Fractional density fades in/out only the additional orbs; the
            // first 26 keep their original size, animation, and exact palette.
            if(i>=26)radius*=Mth.clamp(density-i,0f,1f);
            if(radius<.004f)continue;
            float orbit=.48f+.14f*Mth.sin(i*3.7f+life*5)+scatter*(.4f+.15f*(i%4));
            Vector3f center=pose.last().pose().transformPosition(orbit*Mth.cos(angle),1.5f-h-scatter*.46f,
                    orbit*Mth.sin(angle),new Vector3f());
            if(center.z>-.4f || center.lengthSquared()>40*40)continue;
            // Screen-facing radial bands keep the charcoal core opaque from every direction.
            for(int ring=1;ring<RADII.length;ring++)for(int k=0;k<N;k++){
                vertex(out,center,radius,ring-1,k);
                vertex(out,center,radius,ring,k);
                vertex(out,center,radius,ring,k+1);
                vertex(out,center,radius,ring-1,k+1);
            }
        }
    }

    private static void vertex(VertexConsumer out,Vector3f c,float r,int band,int k){
        int color=COLORS[band];
        out.vertex(c.x+X[k]*r*RADII[band],c.y+Y[k]*r*RADII[band],c.z)
                .color(color>>16&255,color>>8&255,color&255,ALPHA[band]).uv(.5f,.5f)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT).normal(0,0,1).endVertex();
    }
}
