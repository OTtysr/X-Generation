package dev.xgeneration.colossus;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.world.entity.EquipmentSlot;

/** The armor silhouettes are genuine separate boxes around the stock humanoid joints. */
final class ColossusSuitShapes {
    private static final String[] PARTS={"body","right_arm","left_arm","right_leg","left_leg"};
    record Slice(int slot,int bone,int u,int v,float x,float y,float z,int w,int h,int d,float grow){}
    private ColossusSuitShapes(){}
    static Slice[] slices(ColossusSuits.Style style) {
        return switch(style) {
        case CLASSIC -> new Slice[]{
            new Slice(0,0,0,51,-4f,0f,-2f,8,12,4,0.22f),
            new Slice(0,1,26,51,-3f,-2.15f,-2f,4,3,4,0.36f),
            new Slice(0,1,44,51,-3f,4f,-2f,4,5,4,0.017f),
            new Slice(1,3,62,51,-2f,0f,-2f,4,3,4,0.15f),
            new Slice(2,3,80,51,-2f,6f,-2f,4,6,4,0.22f),
            new Slice(0,2,98,51,-1f,-2.15f,-2f,4,3,4,0.36f),
            new Slice(0,2,0,68,-1f,4f,-2f,4,5,4,0.017f),
            new Slice(1,4,18,68,-2f,0f,-2f,4,3,4,0.15f),
            new Slice(2,4,36,68,-2f,6f,-2f,4,6,4,0.22f)
        };
        case NAVY_SASH -> new Slice[]{
            new Slice(0,0,0,51,-4f,0f,-2f,8,12,4,0.033f),
            new Slice(0,1,26,51,-3f,-2f,-2f,4,4,4,0.031f),
            new Slice(0,1,44,51,-3f,6f,-2f,4,4,4,0.017f),
            new Slice(1,3,62,51,-2f,0f,-2f,4,6,4,0.025f),
            new Slice(2,3,80,51,-2f,6f,-2f,4,6,4,0.038f),
            new Slice(0,2,98,51,-1f,-2f,-2f,4,4,4,0.031f),
            new Slice(0,2,0,68,-1f,6f,-2f,4,4,4,0.017f),
            new Slice(1,4,18,68,-2f,0f,-2f,4,6,4,0.025f),
            new Slice(2,4,36,68,-2f,6f,-2f,4,6,4,0.038f)
        };
        case MODERN -> new Slice[]{
            new Slice(0,0,0,51,-4f,0f,-2f,8,12,4,0.22f),
            new Slice(0,1,26,51,-3f,4f,-2f,4,5,4,0.017f),
            new Slice(1,3,44,51,-2f,0f,-2f,4,6,4,0.15f),
            new Slice(2,3,62,51,-2f,6f,-2f,4,6,4,0.22f),
            new Slice(0,2,80,51,-1f,4f,-2f,4,5,4,0.017f),
            new Slice(1,4,98,51,-2f,0f,-2f,4,6,4,0.15f),
            new Slice(2,4,0,68,-2f,6f,-2f,4,6,4,0.22f)
        };
        case PHOENIX -> new Slice[]{
            new Slice(0,0,0,51,-4f,0f,-2f,8,12,4,0.22f),
            new Slice(0,1,26,51,-3f,-2.15f,-2f,4,3,4,0.43f),
            new Slice(0,1,44,51,-3f,4f,-2f,4,5,4,0.017f),
            new Slice(1,3,62,51,-2f,0f,-2f,4,3,4,0.15f),
            new Slice(2,3,80,51,-2f,5.3f,-2f,4,6,4,0.22f),
            new Slice(0,2,98,51,-1f,-2.15f,-2f,4,3,4,0.43f),
            new Slice(0,2,0,68,-1f,4f,-2f,4,5,4,0.017f),
            new Slice(1,4,18,68,-2f,0f,-2f,4,3,4,0.15f),
            new Slice(2,4,36,68,-2f,5.3f,-2f,4,6,4,0.22f)
        };
        case FILM -> new Slice[]{
            new Slice(0,0,0,51,-4f,0f,-2f,8,12,4,0.22f),
            new Slice(1,3,26,51,-2f,0f,-2f,4,6,4,0.15f),
            new Slice(2,3,44,51,-2f,6f,-2f,4,6,4,0.22f),
            new Slice(1,4,62,51,-2f,0f,-2f,4,6,4,0.15f),
            new Slice(2,4,80,51,-2f,6f,-2f,4,6,4,0.22f)
        };
        };
    }
    static LayerDefinition bake(ColossusSuits.Style style,EquipmentSlot slot,boolean slim){
        int id=slot==EquipmentSlot.CHEST?0:slot==EquipmentSlot.LEGS?1:2;
        var mesh=HumanoidModel.createMesh(CubeDeformation.NONE,0f);
        var root=mesh.getRoot();
        root.addOrReplaceChild("head",CubeListBuilder.create(),PartPose.ZERO);
        root.addOrReplaceChild("hat",CubeListBuilder.create(),PartPose.ZERO);
        Slice[] pieces=slices(style);
        for(int bone=0;bone<PARTS.length;bone++){
            boolean arm=bone==1||bone==2,right=bone==1||bone==3;
            float shift=arm&&slim?(right?.47f:-.47f):0;
            var cubes=CubeListBuilder.create();
            for(Slice box:pieces)if(box.slot()==id&&box.bone()==bone)
                cubes.texOffs(box.u(),box.v()).addBox(box.x()+shift,box.y(),box.z(),box.w(),box.h(),box.d(),new CubeDeformation(box.grow()));
            var pivot=bone==0?PartPose.ZERO:arm?PartPose.offset(right?-5:5,slim?2.5f:2f,0):PartPose.offset(right?-1.9f:1.9f,12,0);
            root.addOrReplaceChild(PARTS[bone],cubes,pivot);
        }
        return LayerDefinition.create(mesh,128,128);
    }
}
