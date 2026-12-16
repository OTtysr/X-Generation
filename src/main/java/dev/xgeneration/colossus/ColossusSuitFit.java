package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.util.Mth;
import java.util.Arrays;

/** Dresses the steel musculature rather than inflating the entire garment. */
final class ColossusSuitFit extends HumanoidModel<LivingEntity> {
    private static final int[][] NORMAL={{-1,0,0},{0,0,-1},{1,0,0},{0,0,1},{0,-1,0},{0,1,0}};
    private final ColossusSuitShapes.Slice[] pieces;
    private final boolean slim,skinTight;
    private float phase, wear;

    ColossusSuitFit(ModelPart root,ColossusSuits.Style style,EquipmentSlot slot,boolean slim){
        super(root);
        this.slim=slim;
        this.skinTight=style==ColossusSuits.Style.NAVY_SASH;
        int id=slot==EquipmentSlot.CHEST?0:slot==EquipmentSlot.LEGS?1:2;
        pieces=Arrays.stream(ColossusSuitShapes.slices(style)).filter(s->s.slot()==id)
                    .toArray(ColossusSuitShapes.Slice[]::new);
    }

    ColossusSuitFit phase(float value,float wear){
        phase=Mth.clamp((value-.20f)/.80f,0,1);
        this.wear=wear;
        return this;
    }

    @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,
                                          float r,float g,float b,float a){
        if(pieces.length==0||young){
            super.renderToBuffer(pose,out,light,overlay,r,g,b,a);
            return;
        }
        drawBone(0,body,pose,out,light,overlay,r,g,b,a);
        drawBone(1,rightArm,pose,out,light,overlay,r,g,b,a);
        drawBone(2,leftArm,pose,out,light,overlay,r,g,b,a);
        drawBone(3,rightLeg,pose,out,light,overlay,r,g,b,a);
        drawBone(4,leftLeg,pose,out,light,overlay,r,g,b,a);
    }

    void drawArm(boolean right,PoseStack pose,VertexConsumer out,int light){
        var part=right?rightArm:leftArm;
        drawBone(right?1:2,part,pose,out,light,net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY,1,1,1,1);
    }

    private void drawBone(int bone,ModelPart part,PoseStack pose,VertexConsumer out,int light,int overlay,
                          float red,float green,float blue,float alpha){
        if(!part.visible)return;
        ColossusAutoArmor.enterProcedural(part,pose,out);
        pose.pushPose();
        try{
            part.translateAndRotate(pose);
            pose.scale(.0625f,.0625f,.0625f);
            for(var s:pieces)if(s.bone()==bone)
                surface(s,bone,pose.last(),out,light,overlay,red,green,blue,alpha,phase,slim,128f,skinTight,0,wear,true,false);
        }finally{
            pose.popPose();
            ColossusAutoArmor.exit(part,out);
        }
    }

    static float sample(float[][] rows,float y,int channel){
        if(y<=rows[0][0])return rows[0][channel];
        for(int i=1;i<rows.length;i++){
            var prev=rows[i-1];var cur=rows[i];
            if(y<=cur[0])return Mth.lerp((y-prev[0])/(cur[0]-prev[0]),prev[channel],cur[channel]);
        }
        return rows[rows.length-1][channel];
    }

    static float chestAcross(float x){
        float[] xs=ColossusMuscles.X, profile=ColossusMuscles.PROFILE;
        if(x<=xs[0]||x>=xs[xs.length-1])return 0;
        for(int i=1;i<xs.length;i++)if(x<=xs[i])
            return Mth.lerp((x-xs[i-1])/(xs[i]-xs[i-1]),profile[i-1],profile[i]);
        return 0;
    }

    private record Point(float x,float y,float z,float u,float v){}
    private static Point point(int face,int bone,float x0,float y0,float z0,float x1,float y1,float z1,
                         float s,float t,float u,float v,boolean cap,boolean boot,boolean slim,float phase,float chestPhase,int marks,boolean steelBuild,boolean beastBuild){
        float x=switch(face){case 0->x0;case 2->x1;case 3->Mth.lerp(s,x1,x0);default->Mth.lerp(s,x0,x1);};
        float y=switch(face){case 4->y0;case 5->y1;default->Mth.lerp(t,y0,y1);};
        float z=switch(face){case 0->Mth.lerp(s,z1,z0);case 2->Mth.lerp(s,z0,z1);case 1->z0;case 3->z1;default->Mth.lerp(t,z1,z0);};
        if(bone==0){
            float amount=sample(ColossusMuscles.TORSO,y,z<0?1:2)*chestAcross(x);
            z+=Math.copySign(amount*chestPhase*Mth.clamp(Math.abs(z)/2f,0,1),z);
            if(beastBuild){
                x*=dev.xgeneration.beast.BeastSilhouette.waistScale(y,phase);
                z*=dev.xgeneration.beast.BeastSilhouette.waistDepthScale(y,phase);
            }else x*=1f-waist(y,steelBuild)*phase;
        }else if(bone<3){
            int side=bone==1?-1:1;
            float extent=Mth.clamp((x*side-.22f)/(slim?1.78f:2.78f),0,1);
            x+=side*sample(ColossusMuscles.ARM,y,1)*extent*phase;
            z+=Math.copySign(sample(ColossusMuscles.ARM,y,z<0?2:3)*Mth.clamp(Math.abs(z)/2f,0,1)*phase,z);
            if(beastBuild){
                float palm=dev.xgeneration.beast.BeastSilhouette.smooth(y,6.25f,9.2f);
                x+=side*.27f*extent*palm;
                z*=1+.18f*palm;
            }
            if(cap){
                float roll=Mth.clamp((1.5f-y)/3.6f,0,1);
                // One sloped shoulder shell. Mirror the same profile about the wearer.
                y+=extent*extent*roll*(.31f+.38f*phase);
                x+=side*extent*.11f*roll;
            }
        }else{
            if(beastBuild){
                var profile=dev.xgeneration.beast.BeastSilhouette.legX(y);
                x*=profile;
                z*=dev.xgeneration.beast.BeastSilhouette.legZ(y,z<0?-1:1)*.5f;
            }else if(steelBuild){
                // Add volume to the outer upper thigh only. The inner seam and lower leg do not move.
                float side=bone==3?-1:1;
                float across=Mth.clamp((x*side+.25f)/2.25f,0,1);
                x+=side*across*steelHip(y)*phase;
            }
            if(boot){
            // Single boot shell: collar and toe are shaped from the same continuous surface.
            float collar=Mth.clamp((7.4f-y)/1.8f,0,1);
            float toe=Mth.clamp((y-10.15f)/1.85f,0,1);
            x*=1+.068f*collar;
            if(z<0)z-=Mth.clamp(-z*.5f,0,1)*(.15f*collar+.51f*toe);
            else z*=1+.055f*collar;
            }
        }
        float dent=ColossusDamage.pit(marks,bone,face,x,y)*phase;
        z+=face==1?dent:face==3?-dent:0;
        return new Point(x,y,z,u,v);
    }

    private static void surface(ColossusSuitShapes.Slice s,int bone,PoseStack.Pose pose,VertexConsumer out,int light,int overlay,
                         float red,float green,float blue,float alpha,float phase,boolean slim,float texSize,boolean skinTight,int marks,float wear,boolean steelBuild,boolean beastBuild){
        boolean right=bone==1,arm=bone==1||bone==2;
        float x0=s.x()+(slim&&right?1:0)-s.grow();
        float x1=s.x()+s.w()-(slim&&arm&&!right?1:0)+s.grow();
        float vertical=bone>=3?0:s.grow();
        float y0=s.y()-vertical, y1=s.y()+s.h()+vertical;
        float z0=s.z()-s.grow(), z1=s.z()+s.d()+s.grow();
        int u=s.u(),v=s.v(),w=texSize==64f&&arm&&slim?3:s.w(),h=s.h(),d=s.d();
        int[][] uv={{u,v+d,d,h},{u+d,v+d,w,h},{u+d+w,v+d,d,h},
                    {u+2*d+w,v+d,w,h},{u+d,v,w,d},{u+d+w,v,w,d}};
        boolean cap=texSize>64f&&arm&&s.y()<-.5f&&!skinTight,boot=s.slot()==2&&!skinTight;
        // The fabric and skin share the waist profile even though the bare chest is less raised.
        float chestPhase=steelBuild&&bone==0&&texSize==64f
            ?Mth.clamp(((.2f+.8f*phase)*.90f-.2f)/.8f,0,1):phase;
        for(int face=0;face<6;face++){
            int[] tile=uv[face];
            // Subdivide to follow chest and arm cross-sections while retaining whole-pixel UVs.
            int cols=tile[2],rows=tile[3];
            for(int j=0;j<rows;j++)for(int i=0;i<cols;i++){
                float lx=i/(float)cols,rx=(i+1)/(float)cols,ty=j/(float)rows,by=(j+1)/(float)rows;
                Point p=point(face,bone,x0,y0,z0,x1,y1,z1,lx,ty,(tile[0]+i)/texSize,(tile[1]+j)/texSize,cap,boot,slim,phase,chestPhase,marks,steelBuild,beastBuild);
                Point q=point(face,bone,x0,y0,z0,x1,y1,z1,rx,ty,(tile[0]+i+1)/texSize,(tile[1]+j)/texSize,cap,boot,slim,phase,chestPhase,marks,steelBuild,beastBuild);
                Point r=point(face,bone,x0,y0,z0,x1,y1,z1,rx,by,(tile[0]+i+1)/texSize,(tile[1]+j+1)/texSize,cap,boot,slim,phase,chestPhase,marks,steelBuild,beastBuild);
                Point t=point(face,bone,x0,y0,z0,x1,y1,z1,lx,by,(tile[0]+i)/texSize,(tile[1]+j+1)/texSize,cap,boot,slim,phase,chestPhase,marks,steelBuild,beastBuild);
                float ax=q.x-p.x,ay=q.y-p.y,az=q.z-p.z,bx=t.x-p.x,by2=t.y-p.y,bz=t.z-p.z;
                float nx=ay*bz-az*by2,ny=az*bx-ax*bz,nz=ax*by2-ay*bx;
                var n=NORMAL[face];
                boolean flipped=nx*n[0]+ny*n[1]+nz*n[2]<0;
                float sign=flipped?-1:1,length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
                if(length<.0001f)continue;
                nx=nx*sign/length;ny=ny*sign/length;nz=nz*sign/length;
                float mark=ColossusDamage.pit(marks,bone,face,(p.x+r.x)*.5f,(p.y+r.y)*.5f)*phase;
                float scrape=ColossusDamage.abrasion(wear,bone*3+face,(lx+rx)*.5f,(ty+by)*.5f);
                float tint=scrape*(1-Math.min(.62f,mark*.61f));
                write(pose,out,p,nx,ny,nz,light,overlay,red*tint,green*tint,blue*tint,alpha);
                write(pose,out,flipped?t:q,nx,ny,nz,light,overlay,red*tint,green*tint,blue*tint,alpha);
                write(pose,out,r,nx,ny,nz,light,overlay,red*tint,green*tint,blue*tint,alpha);
                write(pose,out,flipped?q:t,nx,ny,nz,light,overlay,red*tint,green*tint,blue*tint,alpha);
            }
        }
    }

    static void skinTorso(ModelPart part,PoseStack pose,VertexConsumer out,int light,int overlay,float form,int marks,boolean steelBuild){
        if(!part.visible)return;
        pose.pushPose();
        part.translateAndRotate(pose);
        pose.scale(.0625f,.0625f,.0625f);
        surface(new ColossusSuitShapes.Slice(0,0,16,16,-4,0,-2,8,12,4,0),
            0,pose.last(),out,light,overlay,1,1,1,1,Mth.clamp((form-.20f)/.80f,0,1),false,64f,true,marks,0,steelBuild,!steelBuild);
        pose.popPose();
    }
    static void skinArm(ModelPart part,boolean right,boolean slim,PoseStack pose,VertexConsumer out,int light,int overlay,float form,int marks){
        skinArm(part,right,slim,pose,out,light,overlay,form,marks,false);
    }

    static void skinArm(ModelPart part,boolean right,boolean slim,PoseStack pose,VertexConsumer out,int light,int overlay,float form,int marks,boolean beastBuild){
        if(!part.visible)return;
        pose.pushPose();
        part.translateAndRotate(pose);
        pose.scale(.0625f,.0625f,.0625f);
        // Same continuous shape as the sleeves and gloves. A tiny inset avoids competing surfaces.
        surface(new ColossusSuitShapes.Slice(0,right?1:2,right?40:32,right?16:48,right?-3:-1,-2,-2,4,12,4,.003f),
            right?1:2,pose.last(),out,light,overlay,1,1,1,1,Mth.clamp((form-.20f)/.80f,0,1),slim,64f,true,marks,0,false,beastBuild);
        pose.popPose();
    }
    static void skinLeg(ModelPart part,boolean right,PoseStack pose,VertexConsumer out,int light,int overlay,float form,int marks){
        skinLeg(part,right,pose,out,light,overlay,form,marks,false);
    }

    static void skinLeg(ModelPart part,boolean right,PoseStack pose,VertexConsumer out,int light,int overlay,float form,int marks,boolean beastBuild){
        if(!part.visible)return;
        pose.pushPose();
        part.translateAndRotate(pose);
        pose.scale(.0625f,.0625f,.0625f);
        surface(new ColossusSuitShapes.Slice(1,right?3:4,right?0:16,right?16:48,-2,0,-2,4,12,4,0),
            right?3:4,pose.last(),out,light,overlay,1,1,1,1,Mth.clamp((form-.20f)/.80f,0,1),false,64f,true,marks,0,!beastBuild,beastBuild);
        pose.popPose();
    }

    static float steelHip(float y){
        float fade=Mth.clamp((y-1.5f)/4.75f,0,1);
        return .23f*(1-fade*fade*(3-2*fade));
    }

    static float waist(float y,boolean steelBuild){
        float up=Mth.clamp((y-4.0f)/5.5f,0,1);
        float hip=Mth.clamp((y-10.4f)/1.8f,0,1);
        float taper=up*up*(3-2*up), blend=hip*hip*(3-2*hip);
        // Keep a little waist definition, then widen the pelvis to meet the thighs.
        return steelBuild?.075f*taper-.087f*blend:.21f*taper-.105f*blend;
    }
    private static void write(PoseStack.Pose pose,VertexConsumer out,Point p,float nx,float ny,float nz,int light,int overlay,
                              float r,float g,float b,float a){
        out.vertex(pose.pose(),p.x,p.y,p.z).color(r,g,b,a).uv(p.u,p.v)
            .overlayCoords(overlay).uv2(light).normal(pose.normal(),nx,ny,nz).endVertex();
    }
}
