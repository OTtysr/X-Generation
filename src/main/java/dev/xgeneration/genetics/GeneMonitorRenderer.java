package dev.xgeneration.genetics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.client.ShaderCompat;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;

/** Pixel display flush with the terminal glass; the baked face is blank when off. */
final class GeneMonitorRenderer {
    private static final int GLASS=0x142a34, DIM=0x244852, TEAL=0x57bcb3, BRIGHT=0xa4e8d8;
    private GeneMonitorRenderer(){}

    static void render(Genetics.StorageBay bay,float partial,PoseStack pose,MultiBufferSource buffers){
        int boot=bay.bootRemaining();
        if(!bay.online()&&boot<=0)return;
        if (ShaderCompat.shadowPass()) return; // LCD pixels do not cast a second shadow over the terminal.
        boolean textured=ShaderCompat.shaderPackActive();
        var screen=new Screen(pose.last(),buffers.getBuffer(textured
                ? RenderType.entityCutoutNoCull(ShaderCompat.COLOR_TEXTURE) : RenderType.debugQuads()),textured);
        screen.rect(1,1,23,19,GLASS);
        if(boot>0){
            float progress=Mth.clamp((Genetics.BOOT_TICKS-boot+partial)/Genetics.BOOT_TICKS,0f,1f);
            screen.rect(3,5,21,6,DIM);
            screen.rect(3,5,3+18*progress,6,TEAL);
            screen.rect(3,8,6,9,BRIGHT);
            if(progress>.25f)screen.rect(3,10,13,11,DIM);
            if(progress>.55f)screen.rect(3,12,10,13,DIM);
            if(progress>.8f)screen.rect(3,14,7,15,TEAL);
            return;
        }
        screen.rect(3,3,21,4,TEAL);
        screen.rect(3,6,12,7,DIM);
        screen.rect(3,8,10,9,DIM);
        screen.rect(3,11,21,12,DIM);
        screen.rect(3,13,21,14,DIM);
        screen.rect(3,16,21,17,DIM);
        if(bay.energyStored()>0&&(bay.getLevel().getGameTime()%24)<17)screen.rect(19,6,21,8,BRIGHT);
        if(GeneSurvey.canAnalyse(bay.get(Genetics.LAB_BAY))){
            screen.rect(5,13,9,14,TEAL);
            screen.rect(8,12,10,13,TEAL);
            screen.rect(10,11,13,12,BRIGHT);
            screen.rect(13,12,15,13,TEAL);
            screen.rect(15,13,19,14,TEAL);
        }
    }

    private record Screen(PoseStack.Pose pose,VertexConsumer out,boolean textured) {
        // Monitor front quad: OBJ x=-.15625..-.53125, y=.671875..984375, z=.4125.
        // Renderer pose is already centered on the master block; +x is screen-left.
        void rect(float x,float y,float r,float b,int rgb){
            if(r<=x||b<=y)return;
            // Keep the solid lit background behind the thinner display graphics.
            float z=rgb==GLASS?-.089f:rgb==DIM?-.090f:-.091f;
            point(x,y,z,rgb);point(x,b,z,rgb);point(r,b,z,rgb);point(r,y,z,rgb);
        }
        void point(float x,float y,float z,int rgb){
            out.vertex(pose.pose(),-.65625f-x/64f,.984375f-y/64f,z)
                .color((rgb>>16)&255,(rgb>>8)&255,rgb&255,255);
            if(textured) out.uv(.5f,.5f).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(LightTexture.FULL_BRIGHT)
                    .normal(pose.normal(),0,0,-1);
            out.endVertex();
        }
    }
}
