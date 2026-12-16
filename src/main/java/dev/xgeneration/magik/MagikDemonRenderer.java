package dev.xgeneration.magik;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import java.util.WeakHashMap;

/** Articulated Limbo summon with an opaque main pass and an eye/seam-only fullbright pass. */
public final class MagikDemonRenderer extends EntityRenderer<Magik.Demon> {
    private static final ResourceLocation ATLAS=XGeneration.id("textures/entity/magik/demon.png");
    private static final ResourceLocation GLOW=XGeneration.id("textures/entity/magik/demon_glow.png");
    private final ModelPart root = make();
    private final WeakHashMap<Magik.Demon, Motion> motions = new WeakHashMap<>();
    private static final class Motion {int state=-1; float began;}
    public MagikDemonRenderer(EntityRendererProvider.Context ctx) {
        super(ctx); shadowRadius=.25f;
    }

    private static PartDefinition bone(PartDefinition p,String n,float x,float y,float z){
        return p.addOrReplaceChild(n,CubeListBuilder.create(),PartPose.offset(x,y,z));
    }
    private static void cube(PartDefinition p,String n,int u,int v,float x,float y,float z,float w,float h,float d,float rz){
        p.addOrReplaceChild(n,CubeListBuilder.create().texOffs(u,v)
            .addBox(-w*.5f,-h*.5f,-d*.5f,w,h,d),PartPose.offsetAndRotation(x,y,z,0,0,rz));
    }
    private static ModelPart make(){
        var mesh = new MeshDefinition();
        var root = mesh.getRoot();
        var body = bone(root,"body",0.00000f,-8.00000f,0.00000f);
        var head = bone(body,"head",0.00000f,-6.80000f,-0.25000f);
        var left_arm = bone(body,"left_arm",3.20000f,-5.30000f,0.00000f);
        var right_arm = bone(body,"right_arm",-3.20000f,-5.30000f,0.00000f);
        var left_claw = bone(left_arm,"left_claw",0.00000f,5.30000f,0.00000f);
        var right_claw = bone(right_arm,"right_claw",0.00000f,5.30000f,0.00000f);
        var left_leg = bone(root,"left_leg",1.37000f,-7.80000f,0.00000f);
        var right_leg = bone(root,"right_leg",-1.37000f,-7.80000f,0.00000f);
        var tail = bone(body,"tail",0.00000f,-0.70000f,2.00000f);
        cube(body,"obsidian torso",1,1,0.00000f,-3.65000f,0.00000f,5.80000f,5.40000f,4.30000f,-0.00000f);
        cube(body,"rib armor",39,12,0.00000f,-4.20000f,-2.00000f,4.80000f,3.80000f,0.85000f,-0.00000f);
        cube(body,"waist",101,1,0.00000f,-0.90000f,0.00000f,4.30000f,2.10000f,3.25000f,-0.00000f);
        cube(body,"heart seal",59,19,0.00000f,-3.70000f,-2.46000f,1.15000f,1.15000f,0.18000f,-0.78540f);
        cube(body,"rib_-1",121,9,-1.62000f,-3.35000f,-2.49000f,0.33000f,2.30000f,0.14000f,0.29671f);
        cube(body,"rib_1",17,14,1.62000f,-3.35000f,-2.49000f,0.33000f,2.30000f,0.14000f,-0.29671f);
        cube(head,"cranium",53,1,0.00000f,-1.40000f,-0.15000f,4.40000f,3.40000f,3.50000f,-0.00000f);
        cube(head,"jaw",99,18,0.00000f,0.18000f,-0.77000f,3.24000f,1.35000f,2.60000f,-0.00000f);
        cube(head,"brow",15,25,0.00000f,-1.81000f,-1.86000f,4.46000f,0.70000f,0.60000f,-0.00000f);
        cube(head,"eye_-1",91,24,-0.97000f,-1.34000f,-1.99000f,1.22000f,0.48000f,0.18000f,0.15708f);
        cube(head,"cheek_-1",67,19,-1.84000f,-0.51000f,-1.68000f,0.65000f,1.28000f,0.57000f,0.20944f);
        cube(head,"tusk_-1",29,25,-0.96000f,-0.24000f,-2.09000f,0.26000f,0.55000f,0.26000f,0.15708f);
        cube(head,"horn_heel_-1",117,15,-1.71000f,-2.93000f,0.45000f,1.27000f,1.33000f,1.27000f,-0.47124f);
        cube(head,"horn_sweep_-1",73,19,-2.30000f,-3.73000f,0.45000f,0.88000f,1.85000f,0.95000f,-0.54105f);
        cube(head,"horn_tip_-1",79,19,-2.72000f,-4.78000f,0.45000f,0.46000f,1.13000f,0.54000f,0.24435f);
        cube(head,"eye_1",35,25,0.97000f,-1.34000f,-1.99000f,1.22000f,0.48000f,0.18000f,-0.15708f);
        cube(head,"cheek_1",85,19,1.84000f,-0.51000f,-1.68000f,0.65000f,1.28000f,0.57000f,-0.20944f);
        cube(head,"tusk_1",43,25,0.96000f,-0.24000f,-2.09000f,0.26000f,0.55000f,0.26000f,-0.15708f);
        cube(head,"horn_heel_1",39,19,1.71000f,-2.93000f,0.45000f,1.27000f,1.33000f,1.27000f,0.47124f);
        cube(head,"horn_sweep_1",91,19,2.30000f,-3.73000f,0.45000f,0.88000f,1.85000f,0.95000f,0.54105f);
        cube(head,"horn_tip_1",17,20,2.72000f,-4.78000f,0.45000f,0.46000f,1.13000f,0.54000f,-0.24435f);
        cube(left_arm,"left upper arm",73,1,0.49000f,1.81000f,0.00000f,2.05000f,4.15000f,2.53000f,-0.00000f);
        cube(left_arm,"left pauldron",101,10,0.30000f,-0.01000f,0.14000f,2.78000f,1.99000f,3.05000f,0.20944f);
        cube(left_arm,"left pauldron fang",23,20,1.56000f,-0.26000f,0.42000f,0.65000f,1.18000f,0.92000f,0.48869f);
        cube(left_claw,"left palm",53,11,0.28000f,0.96000f,-0.27000f,2.54000f,2.47000f,2.55000f,-0.00000f);
        cube(left_claw,"left knuckle slit",49,25,0.28000f,0.59000f,-1.59000f,1.74000f,0.32000f,0.19000f,-0.00000f);
        cube(left_claw,"left claw 0",29,20,-0.59000f,2.43000f,-0.95000f,0.52000f,1.23000f,0.65000f,0.12217f);
        cube(left_claw,"left claw 1",115,21,0.22000f,2.54000f,-0.95000f,0.52000f,1.23000f,0.65000f,-0.00000f);
        cube(left_claw,"left claw 2",121,21,1.03000f,2.43000f,-0.95000f,0.52000f,1.23000f,0.65000f,-0.12217f);
        cube(left_leg,"left shin",25,1,0.03000f,3.15000f,0.12000f,2.18000f,5.60000f,2.99000f,-0.08727f);
        cube(left_leg,"left knee",1,22,0.08000f,2.08000f,-1.34000f,1.82000f,1.65000f,0.72000f,-0.00000f);
        cube(left_leg,"left taloned foot",67,11,0.08000f,6.22000f,-0.67000f,2.39000f,1.56000f,3.56000f,-0.00000f);
        cube(left_leg,"left toe",99,25,0.08000f,6.58000f,-2.42000f,1.54000f,0.61000f,0.57000f,-0.00000f);
        cube(right_arm,"right upper arm",87,1,-0.49000f,1.81000f,0.00000f,2.05000f,4.15000f,2.53000f,-0.00000f);
        cube(right_arm,"right pauldron",83,11,-0.30000f,-0.01000f,0.14000f,2.78000f,1.99000f,3.05000f,-0.20944f);
        cube(right_arm,"right pauldron fang",9,22,-1.56000f,-0.26000f,0.42000f,0.65000f,1.18000f,0.92000f,-0.48869f);
        cube(right_claw,"right palm",25,12,-0.28000f,0.96000f,-0.27000f,2.54000f,2.47000f,2.55000f,-0.00000f);
        cube(right_claw,"right knuckle slit",107,25,-0.28000f,0.59000f,-1.59000f,1.74000f,0.32000f,0.19000f,-0.00000f);
        cube(right_claw,"right claw 0",59,24,0.59000f,2.43000f,-0.95000f,0.52000f,1.23000f,0.65000f,-0.12217f);
        cube(right_claw,"right claw 1",65,24,-0.22000f,2.54000f,-0.95000f,0.52000f,1.23000f,0.65000f,-0.00000f);
        cube(right_claw,"right claw 2",71,24,-1.03000f,2.43000f,-0.95000f,0.52000f,1.23000f,0.65000f,0.12217f);
        cube(right_leg,"right shin",39,1,-0.03000f,3.15000f,0.12000f,2.18000f,5.60000f,2.99000f,0.08727f);
        cube(right_leg,"right knee",77,24,-0.08000f,2.08000f,-1.34000f,1.82000f,1.65000f,0.72000f,-0.00000f);
        cube(right_leg,"right taloned foot",1,14,-0.08000f,6.22000f,-0.67000f,2.39000f,1.56000f,3.56000f,-0.00000f);
        cube(right_leg,"right toe",115,26,-0.08000f,6.58000f,-2.42000f,1.54000f,0.61000f,0.57000f,-0.00000f);
        cube(tail,"tail root",121,1,0.00000f,1.30000f,0.45000f,0.85000f,3.70000f,1.40000f,-0.00000f);
        cube(tail,"tail spine",49,19,0.00000f,2.45000f,1.91000f,0.70000f,0.92000f,2.70000f,-0.00000f);
        cube(tail,"tail barb",85,24,0.00000f,2.00000f,3.27000f,0.60000f,1.45000f,0.75000f,-0.00000f);
        return LayerDefinition.create(mesh,128,128).bakeRoot();
    }
    private static float ease(float a){a=Mth.clamp(a,0,1);return a*a*(3-2*a);}
    @Override public ResourceLocation getTextureLocation(Magik.Demon e){return ATLAS;}

    @Override public void render(Magik.Demon e,float yaw,float partial,PoseStack stack, MultiBufferSource out,int light){
        super.render(e,yaw,partial,stack,out,light);
        if(e.isInvisible())return;
        float age=e.tickCount+partial;
        Motion m=motions.computeIfAbsent(e,k->new Motion());
        int state=e.animationState();
        if(state!=m.state){m.state=state;m.began=age;}
        float t=age-m.began;
        var torso=root.getChild("body");
        var head=torso.getChild("head");
        var la=torso.getChild("left_arm");var ra=torso.getChild("right_arm");
        var lc=la.getChild("left_claw");var rc=ra.getChild("right_claw");
        var ll=root.getChild("left_leg");var rl=root.getChild("right_leg");
        var tail=torso.getChild("tail");
        root.getAllParts().forEach(ModelPart::resetPose);
        float bob=Mth.sin(age*.25f);
        float drop=0;
        head.xRot=bob*.055f;
        tail.yRot=Mth.sin(age*.19f)*.34f;
        ra.zRot=.12f;la.zRot=-.12f;
        torso.y-=bob*.13f;
        if(state==1){
            float a=Mth.sin(age*.49f);
            la.xRot=a*.59f;ra.xRot=-a*.59f;ll.xRot=-a*.79f;rl.xRot=a*.79f;
            drop=-Math.abs(Mth.sin(age*.49f))*.053f;
            torso.xRot=.12f;
        }else if(state==2){
            // Both palms visibly open, reach in, and hold for the grab.
            float wind=ease(t/3), hit=ease((t-3)/3);
            la.xRot=ra.xRot=Mth.lerp(hit,.72f*wind,-1.17f);
            la.yRot=Mth.lerp(hit,-.35f,.39f);ra.yRot=-la.yRot;
            la.zRot=Mth.lerp(hit,-.60f,-.12f);ra.zRot=-la.zRot;
            lc.xRot=rc.xRot=-.31f*hit;torso.xRot=.24f*hit;head.xRot=-.16f;
        }else if(state==3||state==4){
            float cycle=t%8;
            float rise=ease(cycle/2.5f);float slam=ease((cycle-2.5f)/2.1f);
            float recover=ease((cycle-4.6f)/3.4f);
            float force=state==4?slam*(1-recover):0;
            float lift=state==4?rise*(1-slam):0;
            la.xRot=ra.xRot=-.59f-2.02f*lift+.87f*force;
            lc.xRot=rc.xRot=-.27f-.34f*force;
            la.zRot=-.31f-.22f*lift;ra.zRot=-la.zRot;
            torso.xRot=-.16f*lift+.45f*force;head.xRot=.28f*force;
            ll.xRot=rl.xRot=-.15f-.38f*force;
            drop=-.09f*force+.056f*lift;
        }
        stack.pushPose();
        stack.translate(0,drop,0);
        stack.mulPose(Axis.YP.rotationDegrees(180-yaw));
        stack.scale(.90f,-.90f,.90f);
        root.render(stack,out.getBuffer(RenderType.entityCutoutNoCull(ATLAS)),light,OverlayTexture.NO_OVERLAY);
        stack.scale(1.001f,1.001f,1.001f);
        root.render(stack,out.getBuffer(RenderType.eyes(GLOW)),LightTexture.FULL_BRIGHT,OverlayTexture.NO_OVERLAY);
        stack.popPose();
    }
}
