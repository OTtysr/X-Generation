package dev.xgeneration.jean;
import dev.xgeneration.SuitRig;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.*;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class JeanNpcRenderer extends MobRenderer<JeanMob,JeanNpcRenderer.Model> {
    private static final ModelLayerLocation LAYER=new ModelLayerLocation(XGeneration.id("jean_grey"),"main");
    private static final ResourceLocation GREEN=XGeneration.id("textures/armor/phoenix.png"),
        RED=XGeneration.id("textures/armor/phoenix_red.png");
    JeanNpcRenderer(EntityRendererProvider.Context ctx){super(ctx,new Model(ctx.bakeLayer(LAYER)),.34f);}
    @SubscribeEvent public static void layer(EntityRenderersEvent.RegisterLayerDefinitions e){
        e.registerLayerDefinition(LAYER,()->SuitRig.bake(XGeneration.ID,"phoenix"));
    }
    @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e){
        e.registerEntityRenderer(JeanNpc.TYPE.get(),JeanNpcRenderer::new);
    }
    @Override public ResourceLocation getTextureLocation(JeanMob mob){return mob.isPhoenix()?RED:GREEN;}
    static final class Model extends HumanoidModel<JeanMob>{
        Model(ModelPart root){super(root);}
        @Override public void setupAnim(JeanMob e,float swing,float amount,float age,float yaw,float pitch){
            super.setupAnim(e,swing,amount,age,yaw,pitch);
            int cast=e.getCastKind();if(cast==0)return;
            float pulse=Mth.sin(age*.29f)*.06f;
            if(cast==4||cast==5||cast==6||cast==8){
                rightArm.xRot=leftArm.xRot=(cast==5?-1.63f:cast==4?-1.04f:-1.32f)+pulse;
                rightArm.zRot=cast==5?-.78f:-.28f;
                leftArm.zRot=-rightArm.zRot;
                rightArm.yRot=cast==4?-.30f:0;leftArm.yRot=-rightArm.yRot;
            }else{
                rightArm.xRot=-1.48f+head.xRot*.55f+pulse;rightArm.yRot=head.yRot*.55f-.10f;rightArm.zRot=-.13f;
                leftArm.xRot=(cast>=6?-1.15f:-.53f)-pulse;
            }
        }
    }
}
