package dev.xgeneration.feral;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Native skin and equipment anchors: no replacement skin, procedural claws or limb geometry. */
public final class FangBodyFit {
    private FangBodyFit(){}

    public static final class Fit {
        private final ModelPart[] parts;
        private final float[][] previous;
        private Fit(ModelPart... parts){
            this.parts=parts;
            this.previous=new float[parts.length][];
            for(int i=0;i<parts.length;i++){
                var p=parts[i];
                previous[i]=new float[]{p.x,p.y,p.z,p.xScale,p.yScale,p.zScale};
            }
        }
        public void restore(){
            for(int i=0;i<parts.length;i++){
                var p=parts[i];var old=previous[i];
                p.x=old[0];p.y=old[1];p.z=old[2];p.xScale=old[3];p.yScale=old[4];p.zScale=old[5];
            }
        }
    }

    public static Fit apply(PlayerModel<?> m,Player player){
        if(!FangPhysique.appearance(player))return null;
        boolean hand=WolverineHandRenderScope.active();
        if(hand){
            // Native isolated hand rendering does not use PlayerRenderer's third-person root scale.
            // Scale once here, and avoid moving the first-person shoulder pivot across the screen.
            var fit=new Fit(m.rightArm,m.rightSleeve,m.leftArm,m.leftSleeve);
            float width=FangPhysique.sized(player)?FangPhysique.WIDTH:1;
            float height=FangPhysique.sized(player)?FangPhysique.HEIGHT:1;
            for(var p:new ModelPart[]{m.rightArm,m.rightSleeve,m.leftArm,m.leftSleeve})
                scale(p,FangPhysique.ARM_X*width,height,FangPhysique.ARM_Z*width);
            return fit;
        }
        var fit=new Fit(m.head,m.hat,m.body,m.jacket,m.rightArm,m.rightSleeve,m.leftArm,m.leftSleeve,
                m.rightLeg,m.rightPants,m.leftLeg,m.leftPants);
        for(var p:new ModelPart[]{m.head,m.hat})scale(p,FangPhysique.HEAD_X,FangPhysique.HEAD_Y,FangPhysique.HEAD_Z);
        for(var p:new ModelPart[]{m.body,m.jacket})scale(p,FangPhysique.BODY_X,1,FangPhysique.BODY_Z);
        limb(m.rightArm,m.rightSleeve,-1,m.body.yRot,FangPhysique.ARM_SPREAD,FangPhysique.ARM_X,FangPhysique.ARM_Z);
        limb(m.leftArm,m.leftSleeve,1,m.body.yRot,FangPhysique.ARM_SPREAD,FangPhysique.ARM_X,FangPhysique.ARM_Z);
        limb(m.rightLeg,m.rightPants,-1,m.body.yRot,FangPhysique.LEG_SPREAD,FangPhysique.LEG_X,FangPhysique.LEG_Z);
        limb(m.leftLeg,m.leftPants,1,m.body.yRot,FangPhysique.LEG_SPREAD,FangPhysique.LEG_X,FangPhysique.LEG_Z);
        return fit;
    }

    private static void limb(ModelPart part,ModelPart overlay,int side,float yaw,float spread,float x,float z){
        float shift=side*spread;
        for(var p:new ModelPart[]{part,overlay}){
            p.x+=Mth.cos(yaw)*shift;
            p.z-=Mth.sin(yaw)*shift;
            scale(p,x,1,z);
        }
    }

    private static void scale(ModelPart p,float x,float y,float z){
        p.xScale*=x;p.yScale*=y;p.zScale*=z;
    }
}
