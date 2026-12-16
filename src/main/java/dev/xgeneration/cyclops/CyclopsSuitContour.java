package dev.xgeneration.cyclops;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;

/** A continuous pixel-UV shell, not bulk armor layered over the bodysuit. */
final class CyclopsSuitContour extends HumanoidModel<LivingEntity>{
    private final EquipmentSlot slot;
    private final boolean slim;
    private final CyclopsSuits.Style style;
    private boolean vanillaContour;

    CyclopsSuitContour(ModelPart root,EquipmentSlot slot,boolean slim,CyclopsSuits.Style style){
        super(root);this.slot=slot;this.slim=slim;this.style=style;
    }

    void vanillaContour(boolean use){vanillaContour=use;}

    @Override public void renderToBuffer(PoseStack poses,VertexConsumer out,int light,int overlay,
                                          float r,float g,float b,float a){
        if(young||vanillaContour||slot==EquipmentSlot.HEAD){
            super.renderToBuffer(poses,out,light,overlay,r,g,b,a);return;
        }
        switch(slot){
            case CHEST -> {
                draw(body,new Slice(16,16,8,12,4,-4,0,-2,0),poses,out,light,overlay,r,g,b,a);
                sleeve(true,poses,out,light,overlay,r,g,b,a);
                sleeve(false,poses,out,light,overlay,r,g,b,a);
            }
            case LEGS -> {
                draw(body,new Slice(72,84,8,2,4,-4,10,-2,3),poses,out,light,overlay,r,g,b,a);
                draw(rightLeg,new Slice(0,73,4,8,4,-2,0,-2,3),poses,out,light,overlay,r,g,b,a);
                draw(leftLeg,new Slice(24,73,4,8,4,-2,0,-2,3),poses,out,light,overlay,r,g,b,a);
            }
            case FEET -> {
                draw(rightLeg,new Slice(0,96,4,4,4,-2,8,-2,4),poses,out,light,overlay,r,g,b,a);
                draw(leftLeg,new Slice(24,96,4,4,4,-2,8,-2,4),poses,out,light,overlay,r,g,b,a);
            }
            default -> { }
        }
    }

    void sleeve(boolean right,PoseStack poses,VertexConsumer out,int light,int overlay,float r,float g,float b,float a){
        int w=slim?3:4;
        int u=slim?(right?64:88):(right?40:32),v=slim?24:(right?16:48);
        draw(right?rightArm:leftArm,new Slice(u,v,w,12,4,right?1-w:-1,-2,-2,right?1:2),poses,out,light,overlay,r,g,b,a);
    }

    private record Slice(int u,int v,int w,int h,int d,float x,float y,float z,int shape){}
    private record P(float x,float y,float z,float u,float v){}
    private static final int[][] NORMAL={{-1,0,0},{0,0,-1},{1,0,0},{0,0,1},{0,-1,0},{0,1,0}};

    private void draw(ModelPart part,Slice s,PoseStack poses,VertexConsumer out,int light,int overlay,
                      float red,float green,float blue,float alpha){
        if(!part.visible)return;
        dev.xgeneration.colossus.ColossusAutoArmor.enterProcedural(part,poses,out);
        poses.pushPose();
        try{
            part.translateAndRotate(poses);
            poses.scale(.0625f,.0625f,.0625f);
            var pose=poses.last();
            int u=s.u,v=s.v,w=s.w,h=s.h,d=s.d;
            int[][] uv={{u,v+d,d,h},{u+d,v+d,w,h},{u+d+w,v+d,d,h},{u+2*d+w,v+d,w,h},
                {u+d,v,w,d},{u+d+w,v,w,d}};
            for(int face=0;face<6;face++){
                var tile=uv[face];
                int cols=tile[2],rows=tile[3];
                // Geometry is curved every two texels; the UV is still the original pixel atlas.
                for(int j=0;j<rows;j+=2)for(int i=0;i<cols;i+=2){
                    int ii=Math.min(cols,i+2),jj=Math.min(rows,j+2);
                    P p=point(s,face,tile,i,j),q=point(s,face,tile,ii,j);
                    P r=point(s,face,tile,ii,jj),t=point(s,face,tile,i,jj);
                    float ax=q.x-p.x,ay=q.y-p.y,az=q.z-p.z,bx=t.x-p.x,by=t.y-p.y,bz=t.z-p.z;
                    float nx=ay*bz-az*by,ny=az*bx-ax*bz,nz=ax*by-ay*bx;
                    var n=NORMAL[face];
                    boolean flipped=nx*n[0]+ny*n[1]+nz*n[2]<0;
                    float length=(float)Math.sqrt(nx*nx+ny*ny+nz*nz);
                    if(length<.00001f)continue;
                    float mul=(flipped?-1:1)/length;nx*=mul;ny*=mul;nz*=mul;
                    vertex(out,pose,p,light,overlay,red,green,blue,alpha,nx,ny,nz);
                    vertex(out,pose,flipped?t:q,light,overlay,red,green,blue,alpha,nx,ny,nz);
                    vertex(out,pose,r,light,overlay,red,green,blue,alpha,nx,ny,nz);
                    vertex(out,pose,flipped?q:t,light,overlay,red,green,blue,alpha,nx,ny,nz);
                }
            }
        }finally{poses.popPose();dev.xgeneration.colossus.ColossusAutoArmor.exit(part,out);}
    }

    private P point(Slice s,int face,int[] t,int i,int j){
        float a=i/(float)t[2],b=j/(float)t[3];
        float yMargin=s.shape==4?.12f:s.shape==3?.075f:s.shape==0?.115f:.18f;
        float x0=s.x-.285f,x1=s.x+s.w+.285f,y0=s.y-yMargin,y1=s.y+s.h+yMargin,z0=s.z-.30f,z1=s.z+s.d+.30f;
        float x=switch(face){case 0->x0;case 2->x1;case 3->Mth.lerp(a,x1,x0);default->Mth.lerp(a,x0,x1);};
        float y=switch(face){case 4->y0;case 5->y1;default->Mth.lerp(b,y0,y1);};
        float z=switch(face){case 0->Mth.lerp(a,z1,z0);case 1->z0;case 2->Mth.lerp(a,z0,z1);case 3->z1;default->Mth.lerp(b,z1,z0);};
        if(s.shape==0){
            // High shoulders and chest taper into an uninterrupted natural waist.
            float high=bell(y,2.3f,5.9f);
            x*=1+.095f*high;
            float ribs=bell(y,3.0f,6.4f)*bell(Math.abs(x),1.9f,3.2f);
            z+=Math.copySign((z<0?.33f:.18f)*ribs*Math.abs(z)/2.3f,z);
        }else if(s.shape==1||s.shape==2){
            // The three costumes use the same fitted base but identifiable sleeve silhouettes.
            float side=s.shape==1?-1:1;
            float muscle=bell(y,1.2f,5.0f);
            float glove=bell(y,8.3f,3.0f);
            float shoulder=bell(y,-1.2f,2.6f);
            float cut=style==CyclopsSuits.Style.GOLD_X?.24f:style==CyclopsSuits.Style.CLASSIC?.13f:.07f;
            float outward=Mth.clamp((x*side+.42f)/(slim?2.7f:3.7f),0,1);
            x+=side*outward*(.23f*muscle+.11f*glove+cut*shoulder);
            z+=Math.copySign((.10f*muscle+.06f*glove)*Math.abs(z)/2.3f,z);
        }else if(s.shape==4){
            // A slight toe and boot collar, still continuous with the trouser shell.
            float collar=bell(y,8.0f,1.25f);
            x*=1+.062f*collar;
            z+=Math.copySign(.09f*collar*Math.abs(z)/2.3f,z);
            if(z<0)z-=.29f*Mth.clamp((y-10.45f)/1.65f,0,1)*Math.abs(z)/2.3f;
        }
        return new P(x,y,z,(t[0]+i)/128f,(t[1]+j)/128f);
    }

    private static float bell(float x,float mid,float width){
        float t=Mth.clamp(1-Math.abs(x-mid)/width,0,1);
        return t*t*(3-2*t);
    }

    private static void vertex(VertexConsumer out,PoseStack.Pose pose,P p,int light,int overlay,
                               float r,float g,float b,float a,float nx,float ny,float nz){
        out.vertex(pose.pose(),p.x,p.y,p.z).color(r,g,b,a).uv(p.u,p.v).overlayCoords(overlay).uv2(light)
            .normal(pose.normal(),nx,ny,nz).endVertex();
    }
}