package dev.xgeneration.colossus;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.util.Mth;
import org.joml.Vector3f;

/** Per-bone armor clearance around hulk.geo.json, in model pixels before the shared 1.20x player scale. */
final class JuggernautArmorFit {
    private JuggernautArmorFit(){}
    // -1 means child-only/procedural; fall back to its wearer's sleeve convention.
    private static final Map<HumanoidModel<?>,Integer> SLEEVES=new WeakHashMap<>();

    static boolean slimSleeves(HumanoidModel<?> model,boolean skinSlim){
        int span=SLEEVES.computeIfAbsent(model,key->{
            // Vanilla uses its 4px armor mesh even on Alex. Measure the actual uninflated
            // sleeve cube rather than deriving its center from the player's skin.
            int[] found={-1};
            key.rightArm.visit(new PoseStack(),(pose,path,index,cube)->{
                if(!path.isEmpty()||cube.maxY-cube.minY<7f)return;
                float w=cube.maxX-cube.minX;
                if(Math.abs(w-4)<.05f)found[0]=4;
                else if(found[0]<0&&Math.abs(w-3)<.05f)found[0]=3;
            });
            return found[0];
        });
        return span<0?skinSlim:span==3;
    }

    // Map the skin faces onto the rig; outside those faces preserve armor thickness
    // and custom protrusions in pixels instead of stretching buckles or shoulder pads.
    private static float shell(float v,float half,float negative,float positive){
        float a=Math.abs(v),extent=v<0?negative:positive;
        return Math.copySign(Math.min(a/half,1)*extent+Math.max(0,a-half),v);
    }
    private static float length(float v,float start,float end,float low,float high){
        return Mth.lerp(Mth.clamp((v-start)/(end-start),0f,1f),low,high)
                +Math.min(v-start,0f)+Math.max(v-end,0f);
    }
    private static float taper(float y,float start,float end){
        float f=Mth.clamp((y-start)/(end-start),0f,1f);
        return f*f*(3-2*f);
    }

    static void adapt(Vector3f p,int bone,float t,boolean slim){
        // GammaBodyClient already blends these per-bone scales onto Forge's armor model.
        // Divide them out of the target; never scale the model root or translation/rotation again.
        float x,y,z;
        if(bone==0){
            // Shoulder anchor at Y=27; body/waist run Y=28.04..12.50.
            // Chest is 12.24 wide, with separate pectorals extending to +4.09/-3.835 depth.
            float hip=taper(p.y,5.6f,8.4f),belt=taper(p.y,8.4f,11.2f);
            float hw=Mth.lerp(hip,6.25f,5.82f);
            x=shell(p.x,4,hw,hw)/1.34f;
            y=length(p.y,0,12,-1.16f,14.62f)/1.12f;
            z=shell(p.z,2,Mth.lerp(belt,4.24f,3.56f),Mth.lerp(hip,4.00f,3.10f))/1.48f;
        }else if(bone==1||bone==2){
            // The 5.24px fists center on the arm pivots. Vanilla sleeves instead
            // center 1px out (0.5px for native slim sleeves). Cancel only that local offset.
            float half=slim?1.5f:2f,center=(bone==1?-1:1)*(half-1f);
            float upper=1f-taper(p.y,4.2f,6.3f),hand=taper(p.y,6f,8.5f);
            float hw=2.66f+.09f*Math.max(upper,hand);
            x=shell(p.x-center,half,hw,hw)/1.28f;
            y=length(p.y,-2,10,-2.28f,14.42f)/1.24f;
            z=shell(p.z,2,2.85f+.60f*upper+.36f*hand,2.86f+.20f*upper)/1.28f;
        }else{
            // Thighs: 5.14 x 5.68; calves: 4.99 x 5.12; both legs are 14px long.
            float calf=taper(p.y,5.7f,7.7f);
            x=shell(p.x,2,Mth.lerp(calf,2.70f,2.63f),Mth.lerp(calf,2.70f,2.63f))/1.28f;
            y=length(p.y,0,12,-.10f,14.12f)/1.17f;
            float d=Mth.lerp(calf,2.97f,2.70f);
            z=shell(p.z,2,d,d)/1.30f;
        }
        p.set(Mth.lerp(t,p.x,x),Mth.lerp(t,p.y,y),Mth.lerp(t,p.z,z));
    }
}
