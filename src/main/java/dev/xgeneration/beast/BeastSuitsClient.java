package dev.xgeneration.beast;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class BeastSuitsClient {
    private static final Map<ModelLayerLocation,Fit> ARMOR=new HashMap<>(),HAND=new HashMap<>();
    private BeastSuitsClient(){}

    static boolean slim(Entity wearer){return wearer instanceof AbstractClientPlayer p&&"slim".equals(p.getModelName());}
    private static ModelLayerLocation key(BeastSuits.Style style,EquipmentSlot slot,boolean slim){
        return new ModelLayerLocation(XGeneration.id("beast_"+style.key),slot.getName()+(slim?"_slim":""));
    }
    @SubscribeEvent public static void layers(EntityRenderersEvent.RegisterLayerDefinitions e){
        for(var style:BeastSuits.Style.values())for(var slot:new EquipmentSlot[]{EquipmentSlot.HEAD,EquipmentSlot.CHEST,EquipmentSlot.LEGS,EquipmentSlot.FEET})
            for(boolean slim:new boolean[]{false,true})e.registerLayerDefinition(key(style,slot,slim),()->bake(style,slot,slim));
    }
    private static Fit get(Map<ModelLayerLocation,Fit> cache,BeastSuits.Style style,EquipmentSlot slot,boolean slim){
        return cache.computeIfAbsent(key(style,slot,slim),k->new Fit(Minecraft.getInstance().getEntityModels().bakeLayer(k),
            style==BeastSuits.Style.LAB_COAT&&slot==EquipmentSlot.CHEST));
    }
    private static LayerDefinition bake(BeastSuits.Style style,EquipmentSlot slot,boolean slim){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        boolean chest=slot==EquipmentSlot.CHEST,coat=style==BeastSuits.Style.LAB_COAT;
        boolean trousers=style==BeastSuits.Style.FIELD_TROUSERS&&slot==EquipmentSlot.LEGS;
        boolean leg=slot==EquipmentSlot.LEGS||slot==EquipmentSlot.FEET||(chest&&coat);
        var head=CubeListBuilder.create();
        if(slot==EquipmentSlot.HEAD){
            // Thin wire rims, never an opaque square laid over the eyes.
            float z=-4.58f,y=-3.84f;
            for(int side:new int[]{-1,1}){
                float x=side*1.78f;
                head.texOffs(56,0)
                    .addBox(x-.83f,y-.82f,z,1.66f,.18f,.19f)
                    .addBox(x-.83f,y+.66f,z,1.66f,.18f,.19f)
                    .addBox(x-1.06f,y-.53f,z,.18f,1.06f,.19f)
                    .addBox(x+.88f,y-.53f,z,.18f,1.06f,.19f)
                    .addBox(x-.94f,y-.72f,z,.25f,.24f,.19f)
                    .addBox(x+.69f,y-.72f,z,.25f,.24f,.19f)
                    .addBox(x-.94f,y+.48f,z,.25f,.24f,.19f)
                    .addBox(x+.69f,y+.48f,z,.25f,.24f,.19f);
                float temple=side>0?2.83f:-4.11f;
                head.texOffs(56,0).addBox(temple,y-.12f,z,1.28f,.17f,.18f)
                    .addBox(side*4.10f-.10f,y-.12f,z,.20f,.17f,2.8f);
            }
            head.texOffs(56,0).addBox(-.74f,y-.18f,z,1.48f,.17f,.18f);
        }
        root.addOrReplaceChild("head",head,PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        var body=CubeListBuilder.create();
        if(chest)body.texOffs(16,16).addBox(-4,0,-2,8,12,4,(coat?new CubeDeformation(.28f,.16f,.27f):new CubeDeformation(.095f,.04f,.105f)));
        if(trousers)body.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.17f,.07f,.16f));
        root.addOrReplaceChild("body",body,PartPose.ZERO);
        for(boolean right:new boolean[]{true,false}){
            var arm=CubeListBuilder.create();
            int width=slim?3:4;
            if(chest)arm.texOffs(right?40:32,right?16:48).addBox(right?1-width:-1,-2,-2,width,12,4,(coat?new CubeDeformation(.24f,.17f,.25f):new CubeDeformation(.105f,.045f,.115f)));
            root.addOrReplaceChild(right?"right_arm":"left_arm",arm,PartPose.offset(right?-5:5,slim?2.5f:2,0));
            var lower=CubeListBuilder.create();
            if(leg)lower.texOffs(right?0:16,right?16:48).addBox(-2,0,-2,4,12,4,(coat?new CubeDeformation(.38f,.26f,.39f):slot==EquipmentSlot.FEET?new CubeDeformation(.14f,.06f,.16f):new CubeDeformation(.09f,.06f,.10f)));
            root.addOrReplaceChild(right?"right_leg":"left_leg",lower,PartPose.offset(right?-1.9f:1.9f,12,0));
        }
        return LayerDefinition.create(mesh,64,64);
    }
    private static final class Fit extends HumanoidModel<LivingEntity>{
        private final boolean tails;
        Fit(ModelPart root,boolean tails){super(root);this.tails=tails;}
        @Override public void renderToBuffer(PoseStack pose,VertexConsumer buffer,int light,int overlay,float r,float g,float b,float a){
            boolean left=leftLeg.visible,right=rightLeg.visible;
            if(tails&&body.visible){leftLeg.visible=true;rightLeg.visible=true;}
            try{super.renderToBuffer(pose,buffer,light,overlay,r,g,b,a);}
            finally{leftLeg.visible=left;rightLeg.visible=right;}
        }
    }
    static IClientItemExtensions extension(BeastSuits.Piece p){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> original){
                return get(ARMOR,p.style,slot,slim(wearer));
            }
        };
    }
    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,ModelPart anchor,boolean right){
        var stack=player.getItemBySlot(EquipmentSlot.CHEST);
        if(player.isInvisible()||!(stack.getItem() instanceof BeastSuits.Piece piece))return;
        var model=get(HAND,piece.style,EquipmentSlot.CHEST,slim(player));
        var arm=right?model.rightArm:model.leftArm;arm.copyFrom(anchor);
        arm.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(ResourceLocation.parse(
            piece.getArmorTexture(stack,player,EquipmentSlot.CHEST,null)))),light,OverlayTexture.NO_OVERLAY);
    }
}