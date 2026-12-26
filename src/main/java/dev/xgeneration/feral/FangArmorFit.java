package dev.xgeneration.feral;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.world.entity.EquipmentSlot;

/** Narrow fallback for mods that return an unposed humanoid through getGenericArmorModel.
 * Ordinary Forge models and our authored suits already receive the native pose and never enter this pass. */
public final class FangArmorFit extends Model {
    private static final float EPS=.0001f;
    private final HumanoidModel<?> base;
    private final List<Anchor> missing;

    private record Pose(PartPose pose,float x,float y,float z){
        static Pose capture(ModelPart part){return new Pose(part.storePose(),part.xScale,part.yScale,part.zScale);}
        void apply(ModelPart part){
            part.loadPose(pose);
            part.xScale=x;part.yScale=y;part.zScale=z;
        }
    }
    private record Anchor(ModelPart part,Pose nativePose){}

    private FangArmorFit(HumanoidModel<?> base,List<Anchor> missing){
        super(base::renderType);
        this.base=base;
        this.missing=List.copyOf(missing);
    }

    private static boolean unit(ModelPart p){
        return Math.abs(p.xScale-1)<EPS && Math.abs(p.yScale-1)<EPS && Math.abs(p.zScale-1)<EPS;
    }

    private static void missing(List<Anchor> list,ModelPart selected,ModelPart nativePart){
        // Unit selected scale + fitted native scale is the unambiguously missing case. Don't
        // multiply native scaling twice or override a mod's intentionally non-unit rig.
        if(selected!=nativePart && selected.visible && nativePart.visible && unit(selected) && !unit(nativePart))
            list.add(new Anchor(selected,Pose.capture(nativePart)));
    }

    public static Model fit(HumanoidModel<?> selected,HumanoidModel<?> nativeModel,EquipmentSlot slot){
        if(selected==nativeModel)return selected;
        List<Anchor> list=new ArrayList<>(4);
        switch(slot){
            case HEAD -> {
                missing(list,selected.head,nativeModel.head);
                missing(list,selected.hat,nativeModel.hat);
            }
            case CHEST -> {
                missing(list,selected.body,nativeModel.body);
                missing(list,selected.rightArm,nativeModel.rightArm);
                missing(list,selected.leftArm,nativeModel.leftArm);
            }
            case LEGS -> {
                missing(list,selected.body,nativeModel.body);
                missing(list,selected.rightLeg,nativeModel.rightLeg);
                missing(list,selected.leftLeg,nativeModel.leftLeg);
            }
            case FEET -> {
                missing(list,selected.rightLeg,nativeModel.rightLeg);
                missing(list,selected.leftLeg,nativeModel.leftLeg);
            }
            default -> {}
        }
        return list.isEmpty()?selected:new FangArmorFit(selected,list);
    }

    @Override
    public void renderToBuffer(PoseStack pose,VertexConsumer output,int light,int overlay,float red,float green,float blue,float alpha){
        Pose[] before=new Pose[missing.size()];
        int applied=0;
        try{
            for(Anchor a:missing){
                before[applied]=Pose.capture(a.part);
                applied++;
                a.nativePose.apply(a.part);
            }
            // Preserve the selected armor's actual renderer, mesh, UV, trim, tint and glint.
            base.renderToBuffer(pose,output,light,overlay,red,green,blue,alpha);
        }finally{
            for(int i=applied-1;i>=0;i--)before[i].apply(missing.get(i).part);
        }
    }
}
