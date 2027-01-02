package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class FangClaws extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final RenderType HORN=RenderType.entityCutoutNoCull(
            new net.minecraft.resources.ResourceLocation("minecraft","textures/block/white_concrete.png"));
    private static final ModelPart ROOT=segment(.86f,1.22f,.94f);
    private static final ModelPart BLADE=segment(.65f,1.38f,.70f);
    private static final ModelPart TIP=segment(.36f,1.07f,.42f);

    private static final java.util.Map<AbstractClientPlayer,Hands> HANDS=new java.util.WeakHashMap<>();
    private static final class Hands {
        final float[] length=new float[2];
        final float[] previous=new float[2];
    }

    static void tick(AbstractClientPlayer p){
        boolean active=FangCombat.extended(p);
        if(!active && !HANDS.containsKey(p))return;
        Hands hands=HANDS.computeIfAbsent(p,key->new Hands());
        for(int i=0;i<2;i++){
            boolean main=(i==0)==(p.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT);
            boolean extend=active && (main?p.getMainHandItem():p.getOffhandItem()).isEmpty();
            hands.previous[i]=hands.length[i];
            hands.length[i]=net.minecraft.util.Mth.clamp(hands.length[i]+(extend?.1f:-.2f),0,1);
        }
        if(!active && hands.previous[0]==0 && hands.previous[1]==0)HANDS.remove(p);
    }

    /** Reversible normalized deploy time used by both the first-person hand and the nail mesh. */
    static float changing(AbstractClientPlayer p,boolean right,float partial){
        var h=HANDS.get(p);
        if(h==null)return -1;
        int i=right?0:1;
        if(h.previous[i]==h.length[i])return -1;
        return net.minecraft.util.Mth.lerp(partial,h.previous[i],h.length[i]);
    }

    /** Body and view gesture share the nail phase, including mid-deploy reversal.
     * -1 means neither hand is moving. Never fabricate a transition by reading a button. */
    static float transitionPhase(AbstractClientPlayer p,float partial){
        float right=changing(p,true,partial),left=changing(p,false,partial);
        return right<0?left:left<0?right:(right+left)*.5f;
    }

    /** Continuous visual ownership even when the claws are stationary or retracting. */
    static float presence(AbstractClientPlayer p,float partial){
        var h=HANDS.get(p);
        if(h==null)return 0;
        float t=net.minecraft.util.Mth.clamp(partial,0,1);
        return Math.max(net.minecraft.util.Mth.lerp(t,h.previous[0],h.length[0]),
                        net.minecraft.util.Mth.lerp(t,h.previous[1],h.length[1]));
    }

    /** Both visible hands have completed the claw-draw transition. The server still
     * validates the real active rend ability, never this cosmetic state. */
    static boolean fullyExtended(AbstractClientPlayer p){
        var h=HANDS.get(p);
        return h!=null&&h.length[0]>=.99f&&h.length[1]>=.99f;
    }

    private FangClaws(PlayerRenderer renderer){super(renderer);}

    private static final class Deployment {
        static final int STEPS=128;
        static final float[] VALUE=new float[STEPS+1];
        static {
            for(int i=0;i<=STEPS;i++)
                VALUE[i]=(float)FangHands.deploy((double)i/STEPS).get(dev.xgeneration.r6.R6Bone.RIGHT_HAND).ty();
        }
    }

    static float deployment(float t){
        if(t<=0)return 0;
        if(t>=1)return 1;
        float f=t*Deployment.STEPS;
        int i=(int)f;
        return net.minecraft.util.Mth.lerp(f-i,Deployment.VALUE[i],Deployment.VALUE[i+1]);
    }

    private static ModelPart segment(float width,float length,float depth){
        MeshDefinition mesh=new MeshDefinition();
        mesh.getRoot().addOrReplaceChild("claw",CubeListBuilder.create().texOffs(0,0)
                .addBox(-width/2,-.16f,-depth/2,width,length,depth),PartPose.ZERO);
        return LayerDefinition.create(mesh,16,16).bakeRoot();
    }

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){
        for(String skin:event.getSkins())if(event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new FangClaws(renderer));
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 float gait,float strength,float partial,float age,float yaw,float pitch){
        drawHand(pose,buffers,light,p,getParentModel().rightArm,true,partial);
        drawHand(pose,buffers,light,p,getParentModel().leftArm,false,partial);
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart arm,boolean right){
        // Isolated camera-space hand already has its own wrist animation.
        drawHand(pose,buffers,light,p,arm,right,net.minecraft.client.Minecraft.getInstance().getFrameTime());
    }

    private static void drawHand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,
                                 ModelPart arm,boolean right,float partial){
        Hands hands=HANDS.get(p);
        if(hands==null || !arm.visible || p.isInvisible() || p.isSpectator())return;
        int index=right?0:1;
        float progress=Mth.lerp(Mth.clamp(partial,0f,1f),hands.previous[index],hands.length[index]);
        if(progress==0)return;
        boolean slim="slim".equals(p.getModelName());
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        var vertices=buffers.getBuffer(HORN);
        pose.pushPose();
        // Both cameras and every Fang action use the already-authored native arm.
        // The claws remain attached to its real hand, like Wolverine's wall claws;
        // no world-aligned nail or replacement palm may steer independently.
        arm.translateAndRotate(pose);
        // Four fingertips along the outside edge; the thumb is on the inward-front corner.
        // Both vanilla hands end at y=10, with four pixels of depth and an inner edge at x=+/-1.
        float edge=(right?-1f:1f)*((slim?2f:3f)-.65f);
        for(int i=0;i<5;i++){
            boolean thumb=i==4;
            float finger=thumb?0f:i-1.5f;
            float t=net.minecraft.util.Mth.clamp((progress-.09f*Math.abs(finger))/.82f,0,1);
            if(t<=0)continue;
            // The clip's normalized right-hand Y channel is nail deployment, not world motion.
            // The same take is played backward to retract. Preserve the five individual roots.
            float length=deployment(t);
            pose.pushPose();
            if(thumb){
                pose.translate((right?.35f:-.35f)/16f,10f/16f,-.95f/16f);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(right?-90:90));
            }else{
                pose.translate(edge/16f,10f/16f,0);
                pose.mulPose(com.mojang.math.Axis.YP.rotationDegrees(right?90:-90));
                pose.translate(finger/16f,0,0);
            }
            // Shorter nail projections, retaining the three original curved segments.
            float projection=length*(thumb?.62f:.72f);
            pose.scale(.78f,projection,projection);
            pose.mulPose(com.mojang.math.Axis.ZP.rotation(-finger*.095f));
            if(Math.abs(finger)>1)pose.scale(1,.8f,.92f);
            pose.mulPose(com.mojang.math.Axis.XP.rotation(-.42f));
            ROOT.render(pose,vertices,light,overlay,.26f,.19f,.16f,1);
            pose.translate(0,.92/16,0);
            pose.mulPose(com.mojang.math.Axis.XP.rotation(.45f));
            BLADE.render(pose,vertices,light,overlay,.73f,.56f,.36f,1);
            pose.translate(0,1.12/16,0);
            pose.mulPose(com.mojang.math.Axis.XP.rotation(.72f));
            TIP.render(pose,vertices,light,overlay,1,.91f,.71f,1);
            pose.popPose();
        }
        pose.popPose();
    }
}
