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

    private FangClaws(PlayerRenderer renderer){super(renderer);}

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
        hand(pose,buffers,light,p,getParentModel().rightArm,true);
        hand(pose,buffers,light,p,getParentModel().leftArm,false);
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer p,ModelPart arm,boolean right){
        Hands hands=HANDS.get(p);
        if(hands==null || !arm.visible || p.isInvisible() || p.isSpectator())return;
        int index=right?0:1;
        float progress=net.minecraft.util.Mth.lerp(net.minecraft.client.Minecraft.getInstance().getFrameTime(),
                hands.previous[index],hands.length[index]);
        if(progress==0)return;
        boolean slim="slim".equals(p.getModelName());
        int overlay=LivingEntityRenderer.getOverlayCoords(p,0);
        var vertices=buffers.getBuffer(HORN);
        pose.pushPose();
        arm.translateAndRotate(pose);
        // Four fingertips along the outside edge; the thumb is on the inward-front corner.
        // Both vanilla hands end at y=10, with four pixels of depth and an inner edge at x=+/-1.
        float edge=(right?-1f:1f)*((slim?2f:3f)-.65f);
        for(int i=0;i<5;i++){
            boolean thumb=i==4;
            float finger=thumb?0f:i-1.5f;
            float t=net.minecraft.util.Mth.clamp((progress-.09f*Math.abs(finger))/.82f,0,1);
            if(t<=0)continue;
            float length=t*t*(3-2*t);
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
