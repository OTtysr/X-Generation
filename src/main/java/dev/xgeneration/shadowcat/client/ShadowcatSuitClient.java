package dev.xgeneration.shadowcat.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.shadowcat.ShadowcatSuits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

/** Worn slot models. Transparent coverage leaves the wearer's own face, hair and exposed skin intact. */
public final class ShadowcatSuitClient {
    private static final Map<Fit,HumanoidModel<LivingEntity>> ARMOR=new HashMap<>(), HAND=new HashMap<>();
    private static final float BADGE_HALF=1.45f, BADGE_CENTER_Y=9.55f, BADGE_CENTER_Z=-2.49f, BADGE_DEPTH=.27f;
    private record Fit(ShadowcatSuits.Style style, EquipmentSlot slot, boolean slim) {}
    private record Relief(String parent,String name,float width,float height,float depth) {}
    private ShadowcatSuitClient(){}

    public static boolean slim(Entity entity){
        return entity instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }
    public static String texture(ShadowcatSuits.Style style,Entity wearer,EquipmentSlot slot){
        String suffix=switch(slot) {
            case HEAD -> "_head";
            case LEGS -> "_leggings";
            case FEET -> "_boots";
            default -> slim(wearer)?"_slim":"_wide";
        };
        return XGeneration.ID+":textures/entity/shadowcat/suits/"+style.key+suffix+".png";
    }
    public static IClientItemExtensions extension(ShadowcatSuits.Piece piece){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,
                                                                    EquipmentSlot slot,HumanoidModel<?> original){
                return ARMOR.computeIfAbsent(new Fit(piece.style,slot,slim(wearer)),ShadowcatSuitClient::model);
            }
        };
    }
    private static HumanoidModel<LivingEntity> model(Fit fit){
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0);
        var root=mesh.getRoot();
        var slot=fit.slot();
        boolean ninja=fit.style()==ShadowcatSuits.Style.NINJA;
        var pieces=new ArrayList<Relief>();

        var mask=CubeListBuilder.create();
        // Sample only the conventional outer hat UV. Non-mask pixels are transparent;
        // nothing is substituted for either the underlying head or the wearer's hair layer.
        if(slot==EquipmentSlot.HEAD && ninja)
            mask.texOffs(32,0).addBox(-4,-8,-4,8,8,8,new CubeDeformation(.57f));
        root.addOrReplaceChild("head",mask,PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);

        var torso=CubeListBuilder.create();
        if(slot==EquipmentSlot.CHEST)
            torso.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.31f,.075f,.31f));
        else if(slot==EquipmentSlot.LEGS)
            torso.texOffs(16,16).addBox(-4,0,-2,8,12,4,new CubeDeformation(.245f,.04f,.245f));
        var body=root.addOrReplaceChild("body",torso,PartPose.ZERO);

        if(slot==EquipmentSlot.CHEST&&fit.style()==ShadowcatSuits.Style.CLASSIC){
            // Four flat gold sections butt together as a raised rectangular belt.
            // The outside corners meet at x+/-4.48, z+/-2.48 without overlapping exterior faces.
            float beltHeight=1.08f,beltThickness=.21f;
            trim(body,pieces,"body","classic_belt_front",true,0,BADGE_CENTER_Y,-2.375f,8.96f,beltHeight,beltThickness);
            trim(body,pieces,"body","classic_belt_back",true,0,BADGE_CENTER_Y, 2.375f,8.96f,beltHeight,beltThickness);
            trim(body,pieces,"body","classic_belt_right",true,-4.375f,BADGE_CENTER_Y,0,beltThickness,beltHeight,4.54f);
            trim(body,pieces,"body","classic_belt_left",true, 4.375f,BADGE_CENTER_Y,0,beltThickness,beltHeight,4.54f);
            // Separate muted-gold physical backing: the high-res X appears only on its front.
            trim(body,pieces,"body","square_badge_metal",false,0,BADGE_CENTER_Y,BADGE_CENTER_Z,
                2*BADGE_HALF,2*BADGE_HALF,BADGE_DEPTH);
        }
        if(slot==EquipmentSlot.CHEST&&ninja){
            trim(body,pieces,"body","collar_front",false,0,.54f,-2.331f,6.70f,1.04f,.15f);
            trim(body,pieces,"body","collar_back",false,0,.78f,2.35f,6.90f,1.55f,.17f);
            trim(body,pieces,"body","short_drape",false,-.19f,3.31f,2.39f,4.42f,4.36f,.17f);
            trim(body,pieces,"body","long_tail",true,-.82f,7.00f,2.476f,1.05f,3.88f,.13f);
            trim(body,pieces,"body","short_tail",false, .72f,6.40f,2.443f,1.12f,2.80f,.13f);
        }

        for(boolean right:new boolean[]{true,false}){
            String armName=right?"right_arm":"left_arm",legName=right?"right_leg":"left_leg";
            int width=fit.slim()?3:4;
            float armX=right?1-width:-1,armCenter=armX+width*.5f;
            var arm=CubeListBuilder.create();
            if(slot==EquipmentSlot.CHEST)
                arm.texOffs(right?40:32,right?16:48)
                    .addBox(armX,-2,-2,width,12,4,new CubeDeformation(.33f,.08f,.33f));
            var armPart=root.addOrReplaceChild(armName,arm,
                PartPose.offset(right?-5:5,fit.slim()?2.5f:2,0));
            if(slot==EquipmentSlot.CHEST){
                if(ninja){
                    trim(armPart,pieces,armName,"wrap_upper",true,armCenter,4.98f,-2.345f,width-.42f,.48f,.13f);
                    trim(armPart,pieces,armName,"wrap_lower",false,armCenter,6.84f,-2.347f,width-.31f,.53f,.15f);
                }else{
                    trim(armPart,pieces,armName,"shoulder_edge",true,armCenter,-2.112f,.03f,width-.15f,.11f,3.42f);
                    // A narrow raised lip marks the top of the painted gold gauntlet (arm row 8).
                    trim(armPart,pieces,armName,"classic_gauntlet_rim",true,armCenter,6.15f,0,width+.86f,.30f,4.86f);
                }
            }

            var leg=CubeListBuilder.create();
            if(slot==EquipmentSlot.LEGS||slot==EquipmentSlot.FEET){
                float bulk=slot==EquipmentSlot.FEET?.39f:.27f;
                leg.texOffs(right?0:16,right?16:48)
                    .addBox(-2,0,-2,4,12,4,new CubeDeformation(bulk,.045f,bulk));
            }
            var legPart=root.addOrReplaceChild(legName,leg,PartPose.offset(right?-1.9f:1.9f,12,0));
            if(slot==EquipmentSlot.FEET){
                if(ninja){
                    trim(legPart,pieces,legName,"calf_wrap",true,0,8.37f,-2.41f,3.52f,.50f,.13f);
                    trim(legPart,pieces,legName,"ankle_wrap",false,0,9.88f,-2.41f,3.60f,.43f,.13f);
                }
                trim(legPart,pieces,legName,"sole_edge",false,0,11.75f,-2.432f,3.74f,.31f,.15f);
            }
        }

        var baked=LayerDefinition.create(mesh,64,64).bakeRoot();
        for(var detail:pieces){
            var part=baked.getChild(detail.parent()).getChild(detail.name());
            part.xScale=detail.width();part.yScale=detail.height();part.zScale=detail.depth();
        }
        return slot==EquipmentSlot.CHEST&&fit.style()==ShadowcatSuits.Style.CLASSIC ? new BeltMarkModel(baked) : new HumanoidModel<>(baked);
    }
    private static void trim(PartDefinition part,List<Relief> pieces,String parent,String name,
                             boolean light,float x,float y,float z,float w,float h,float d){
        // Tiny atlas swatches are independently mapped to the raised cloth pieces.
        part.addOrReplaceChild(name,CubeListBuilder.create().texOffs(light?60:56,16)
            .addBox(-.5f,-.5f,-.5f,1,1,1),PartPose.offset(x,y,z));
        pieces.add(new Relief(parent,name,w,h,d));
    }

    /** One high-resolution badge face and a raised belt in the native armor pass. */
    private static final class BeltMarkModel extends HumanoidModel<LivingEntity>{
        private static final float CROUCH_BELT_LIFT=2.2f;
        private final List<ModelPart> beltParts;

        BeltMarkModel(ModelPart root){
            super(root);
            beltParts=List.of(body.getChild("classic_belt_front"),body.getChild("classic_belt_back"),
                body.getChild("classic_belt_right"),body.getChild("classic_belt_left"),
                body.getChild("square_badge_metal"));
        }

        @Override public void renderToBuffer(PoseStack pose,VertexConsumer out,int light,int overlay,
                                              float r,float g,float b,float a){
            // The native crouch leans the torso over the raised thighs. Lift the whole belt to
            // keep its front visible, and restore the standing pivots on this cached model.
            boolean lift=crouching&&!young&&body.visible;
            float beltY=BADGE_CENTER_Y-(lift?CROUCH_BELT_LIFT:0);
            if(lift) setBeltY(beltY);
            try {
                super.renderToBuffer(pose,out,light,overlay,r,g,b,a);
                if(young||!body.visible)return;
                pose.pushPose();
                try {
                    body.translateAndRotate(pose);
                    float half=(BADGE_HALF-.075f)/16f,mid=beltY/16f;
                    float z=(BADGE_CENTER_Z-BADGE_DEPTH*.5f-.009f)/16f;
                    // Slight sub-pixel atlas inset keeps nearest sampling on the decal tile.
                    float u0=56.125f/64f,u1=63.875f/64f,v0=20.125f/64f,v1=27.875f/64f;
                    badgeVertex(out,pose,-half,mid+half,z,u0,v1,r,g,b,a,light,overlay);
                    badgeVertex(out,pose, half,mid+half,z,u1,v1,r,g,b,a,light,overlay);
                    badgeVertex(out,pose, half,mid-half,z,u1,v0,r,g,b,a,light,overlay);
                    badgeVertex(out,pose,-half,mid-half,z,u0,v0,r,g,b,a,light,overlay);
                } finally {pose.popPose();}
            } finally {
                if(lift) setBeltY(BADGE_CENTER_Y);
            }
        }

        private void setBeltY(float y){
            for(ModelPart section:beltParts)section.y=y;
        }

        private static void badgeVertex(VertexConsumer out,PoseStack pose,float x,float y,float z,float u,float v,
                                         float r,float g,float b,float a,int light,int overlay){
            var matrices=pose.last();
            out.vertex(matrices.pose(),x,y,z).color(r,g,b,a).uv(u,v).overlayCoords(overlay)
                .uv2(light).normal(matrices.normal(),0,0,-1).endVertex();
        }
    }

    /** Vanilla's first-person arm has no armor layer; just add its matching sleeve part. */
    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                            ModelPart anchor,boolean right){
        if(!anchor.visible||player.isInvisible()
                ||!(player.getItemBySlot(EquipmentSlot.CHEST).getItem() instanceof ShadowcatSuits.Piece piece))return;
        var fitted=HAND.computeIfAbsent(new Fit(piece.style,EquipmentSlot.CHEST,slim(player)),ShadowcatSuitClient::model);
        var sleeve=right?fitted.rightArm:fitted.leftArm;
        sleeve.copyFrom(anchor);
        sleeve.visible=true;
        var atlas=ResourceLocation.parse(texture(piece.style,player,EquipmentSlot.CHEST));
        sleeve.render(pose,buffers.getBuffer(RenderType.entityCutoutNoCull(atlas)),light,OverlayTexture.NO_OVERLAY);
    }
}
