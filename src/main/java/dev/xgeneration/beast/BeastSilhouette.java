package dev.xgeneration.beast;

import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Beast-specific breadth; doesn't change collision, reach or limb lengths. */
public final class BeastSilhouette {
    public static final float MUSCLE_BLEND=.725f;
    private BeastSilhouette(){}

    public static final class Fit {
        private final ModelPart[] parts;
        private final float[][] previous;
        private Fit(ModelPart... parts){
            this.parts=parts;
            this.previous=new float[parts.length][];
            for(int i=0;i<parts.length;i++){
                ModelPart p=parts[i];
                previous[i]=new float[]{p.x,p.z,p.xScale,p.zScale};
            }
        }
        public void restore(){
            for(int i=0;i<parts.length;i++){
                ModelPart p=parts[i];float[] v=previous[i];
                p.x=v[0];p.z=v[1];p.xScale=v[2];p.zScale=v[3];
            }
        }
    }

    public static Fit apply(PlayerModel<?> m,Player p){
        if(!Beast.appearance(p)||p.isInvisible())return null;
        Fit saved=new Fit(m.head,m.hat,m.body,m.jacket,m.rightArm,m.rightSleeve,
            m.leftArm,m.leftSleeve,m.rightLeg,m.rightPants,m.leftLeg,m.leftPants);
        // Forge copies these transforms from the player onto worn humanoid models.
        for(ModelPart b:new ModelPart[]{m.head,m.hat})scale(b,.945f,.97f);
        boolean blue=Beast.blue(p);
        for(ModelPart b:new ModelPart[]{m.body,m.jacket})scale(b,blue?1.21f:1.19f,blue?1.29f:1.26f);
        spread(m.rightArm,m.rightSleeve,-1,m.body.yRot,blue);
        spread(m.leftArm,m.leftSleeve,1,m.body.yRot,blue);
        for(ModelPart b:new ModelPart[]{m.rightLeg,m.rightPants})b.x-=blue?.16f:.14f;
        for(ModelPart b:new ModelPart[]{m.leftLeg,m.leftPants})b.x+=blue?.16f:.14f;
        return saved;
    }

    public static Fit applyHuman(PlayerModel<?> model,Player p){
        if(!BeastHuman.appearance(p))return null;
        var saved=new Fit(model.body,model.jacket,model.rightArm,model.rightSleeve,model.leftArm,model.leftSleeve,
            model.rightLeg,model.rightPants,model.leftLeg,model.leftPants);
        for(var part:new ModelPart[]{model.body,model.jacket})scale(part,1.025f,1.045f);
        for(var part:new ModelPart[]{model.rightArm,model.rightSleeve,model.leftArm,model.leftSleeve})scale(part,1.115f,1.105f);
        for(var part:new ModelPart[]{model.rightLeg,model.rightPants,model.leftLeg,model.leftPants})scale(part,1.055f,1.085f);
        return saved;
    }

    private static void spread(ModelPart arm,ModelPart sleeve,int side,float yaw,boolean blue){
        float shift=(blue?.70f:.64f)*side;
        for(ModelPart b:new ModelPart[]{arm,sleeve}){
            b.x+=Mth.cos(yaw)*shift;
            b.z-=Mth.sin(yaw)*shift;
            scale(b,1.18f,1.24f);
        }
    }

    private static void scale(ModelPart p,float x,float z){p.xScale*=x;p.zScale*=z;}

    /** Vanilla armor sleeves are transparent below the shoulder / upper arm. */
    public static boolean vanillaOpenArms(net.minecraft.world.item.ItemStack stack){
        if(!(stack.getItem() instanceof net.minecraft.world.item.ArmorItem armor)
            ||armor.getEquipmentSlot()!=net.minecraft.world.entity.EquipmentSlot.CHEST)return false;
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(armor).getNamespace().equals("minecraft");
    }

    public static float smooth(float y,float start,float stop){
        float t=Mth.clamp((y-start)/(stop-start),0,1);
        return t*t*(3-2*t);
    }
    /** Shared by the bare torso and every fitted garment. The lower ribs stay broad. */
    public static float waistScale(float y,float phase){
        return 1f+phase*(.097f*smooth(y,9.55f,12.25f)-.065f*smooth(y,4.6f,9.6f));
    }
    public static float waistDepthScale(float y,float phase){
        return 1f+.085f*phase*smooth(y,5.8f,11.6f);
    }
    public static float thigh(float y){return 1-smooth(y,2,6.7f);}
    public static float paw(float y){return smooth(y,9.1f,11.1f);}
    public static float legX(float y){return 1+.225f*thigh(y)+.18f*paw(y);}
    public static float legZ(float y,int face){return 2+.28f*thigh(y)+(face<0?.79f:.20f)*paw(y);}
}
