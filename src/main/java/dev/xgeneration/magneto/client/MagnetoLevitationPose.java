package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoFlightSync;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.client.model.animation.PalladiumAnimation;
import net.threetag.palladium.entity.FlightHandler;
import net.threetag.palladium.entity.PalladiumPlayerExtension;
import net.threetag.palladium.event.PalladiumClientEvents;
import net.threetag.palladium.util.Easing;
import net.minecraft.client.Minecraft;
import org.joml.Matrix3f;
import org.joml.Vector3f;

/** Upright magnetic levitation. Render rotations only: never change the camera, look vector or collision box. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoLevitationPose {
    private static final ResourceLocation TRACK=XGeneration.id("magnetic_levitation_pose");
    private MagnetoLevitationPose(){}
    @SubscribeEvent public static void setup(FMLClientSetupEvent event){
        // Gathering has priority 46, and Palladium owns the entire body in propelled flight.
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(TRACK,34,Pose::new);
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("magneto_boost_arms"),new SweptArms()));
    }
    /** Exact additional root rotation consumed by the renderer, not the torso ModelPart angles. */
    public static Vec3f rootRotation(AbstractClientPlayer player,float partial) {
        var anim=PlayerAnimationAccess.getPlayerAssociatedData(player).get(TRACK);
        if(!(anim instanceof Pose p)||!p.usable()||p.nativePose(partial))return Vec3f.ZERO;
        return p.root(Mth.clamp(partial,0,1));
    }
    /** Blend out held-orb posing during our native propulsion, never another character's flight. */
    static float boostArmGate(AbstractClientPlayer actor,float partial) {
        var anim=PlayerAnimationAccess.getPlayerAssociatedData(actor).get(TRACK);
        if(!(anim instanceof Pose p)||!p.usable())return 0;
        float t=Mth.clamp(partial,0,1),g=Mth.lerp(t,p.oldBoost,p.boost);
        // Own the arms on the same frame that nativePose stops the levitation layer.
        float control=MagnetoFlightSync.clientMode(actor)==5?1:g*g*(3-2*g);
        return control*(1-MagnetoGatherPose.bankSpread(actor,t));
    }
    /** Capture the actual rendered body rotation (including native pitch, turns, rolls and blended handoffs).
     * Merely copying eye pitch to a prone model would point a level crosshair into the ground. */
    public static void captureNativeRoot(AbstractClientPlayer actor,PalladiumAnimation.Builder builder,float partial){
        if(!(PlayerAnimationAccess.getPlayerAssociatedData(actor).get(TRACK) instanceof Pose pose)
                ||(MagnetoFlightSync.clientMode(actor)!=5&&pose.oldBoost<=0&&pose.boost<=0))return;
        var root=builder.getAnimationData().get(PalladiumAnimation.PlayerModelPart.BODY);
        pose.hasParent=root!=null;
        if(root==null)return;
        var result=new PalladiumAnimation.PoseStackResult();
        root.apply(result);
        var origin=new PoseStack();result.apply(origin);
        pose.inverseParent.set(origin.last().pose()).invert();
    }
    private static void trackGaze(PalladiumAnimation.Builder b,AbstractClientPlayer actor,float t,float weight){
        if(!(PlayerAnimationAccess.getPlayerAssociatedData(actor).get(TRACK) instanceof Pose pose)||!pose.hasParent)return;
        float body=Mth.rotLerp(t,actor.yBodyRotO,actor.yBodyRot);
        float head=actor==Minecraft.getInstance().player?actor.getViewYRot(t):Mth.rotLerp(t,actor.yHeadRotO,actor.yHeadRot);
        float y=Mth.clamp(Mth.wrapDegrees(head-body),-55f,55f)*Mth.DEG_TO_RAD,x=actor.getViewXRot(t)*Mth.DEG_TO_RAD,c=Mth.cos(x);
        // Renderer yaw followed by native root, then MC's (-X,-Y,+Z) model basis.
        var v=pose.inverseParent.transform(new Vector3f(Mth.sin(y)*c,-Mth.sin(x),-Mth.cos(y)*c)).normalize();
        if(!Float.isFinite(v.y))return;
        // In prone flight the gaze approaches the local vertical. Yaw is undefined at that pole.
        float pitch=(float)Math.asin(Mth.clamp(-v.y,-1f,1f));
        float yaw=(float)Math.atan2(v.x,Math.max(.32f,-v.z));
        yaw=Mth.clamp(yaw,-.65f,.65f);
        double now=actor.tickCount+(double)t;
        double dt=now-pose.gazeTime;
        if(dt>=0 && dt<3){
            float step=(float)dt*.25f;
            pitch=Mth.clamp(pitch,pose.neckPitch-step,pose.neckPitch+step);
            yaw=Mth.clamp(yaw,pose.neckYaw-step,pose.neckYaw+step);
        }
        pose.gazeTime=now;pose.neckPitch=pitch;pose.neckYaw=yaw;
        b.get(PalladiumAnimation.PlayerModelPart.HEAD).setXRotShortest(pitch).setYRotShortest(yaw)
            .setZRotShortestDegrees(0).multiplier(weight);
    }
    private static boolean propelled(FlightHandler.AnimationState state){
        return state!=null&&(state==FlightHandler.AnimationState.PROPELLED||state.isRolling());
    }
    /** Same animation pipeline as native Flight (-10), before Aim (+100); only third-person shoulders and gaze. */
    private static final class SweptArms extends PalladiumAnimation {
        SweptArms(){super(10);}
        @Override public void animate(Builder b,AbstractClientPlayer actor,HumanoidModel<?> model,
                                      FirstPersonContext first,float partial){
            if(first.firstPerson()||FirstPersonMode.isFirstPersonPass())return;
            float t=Mth.clamp(partial,0,1),gate=boostArmGate(actor,t);
            if(gate<=.001f||!(actor instanceof PalladiumPlayerExtension ext))return;
            var h=ext.palladium$getFlightHandler();
            if(h==null)return;
            float blend=Easing.OUTSINE.apply(h.getBlendProgress(t));
            float propelled=Mth.lerp(blend,propelled(h.getBlendFromState())?1f:0f,propelled(h.getAnimationState())?1f:0f);
            float nativeWeight=Mth.clamp(h.getHoveringAnimation(t)*propelled,0f,1f);
            float weight=gate;
            trackGaze(b,actor,t,weight);
            float legGate=gate*(1-nativeWeight);
            if(legGate>0){
                b.get(PlayerModelPart.RIGHT_LEG).setXRotShortestDegrees(-6).setYRotShortestDegrees(0)
                    .setZRotShortestDegrees(3).multiplier(legGate);
                b.get(PlayerModelPart.LEFT_LEG).setXRotShortestDegrees(2).setYRotShortestDegrees(0)
                    .setZRotShortestDegrees(-3).multiplier(legGate);
            }
            if(actor.isUsingItem())return;
            float grip=Math.max(MagnetoBlockHoldPose.grip(actor,t),MagnetoGatherPose.weight(actor,t));
            boolean right=actor.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT;
            // In the horizontal flight frame the forward palm points toward the head.
            // Interpolate between Magneto's two poses, never through the default flying arms.
            float sweep=nativeWeight*nativeWeight*(3-2*nativeWeight);
            float trail=Mth.lerp(sweep,-5f,17f),spread=Mth.lerp(sweep,24f,8f);
            float reach=Mth.lerp(grip,trail,-172),brace=Mth.lerp(grip,trail,-122);
            b.get(PlayerModelPart.RIGHT_ARM).setXRotShortestDegrees(right?reach:brace).setYRotShortestDegrees(0)
                .setZRotShortestDegrees(spread+grip*(right?4:20)).multiplier(weight);
            b.get(PlayerModelPart.LEFT_ARM).setXRotShortestDegrees(right?brace:reach).setYRotShortestDegrees(0)
                .setZRotShortestDegrees(-spread-grip*(right?20:4)).multiplier(weight);
        }
    }
    private static final class Pose implements IAnimation {
        final AbstractClientPlayer actor;
        final Matrix3f inverseParent=new Matrix3f();
        boolean hasParent;
        float w,oldW,fore,oldFore,left,oldLeft,descent,oldDescent,boost,oldBoost;
        double gazeTime=Double.NEGATIVE_INFINITY;
        float neckPitch,neckYaw;
        double sampleX,sampleZ;
        int lastSample=Integer.MIN_VALUE;
        Pose(AbstractClientPlayer actor){this.actor=actor;}
        boolean usable(){return actor.isAlive()&&!actor.isRemoved()&&!actor.isPassenger()&&!actor.isSleeping()
                &&!actor.isSwimming()&&!actor.isFallFlying()&&!actor.isSpectator();}
        private int phase(){return actor.onGround()?0:MagnetoFlightSync.clientMode(actor);}
        boolean nativePose(float pt){
            if(MagnetoFlightSync.clientMode(actor)==5)return true;
            if(!(actor instanceof PalladiumPlayerExtension ext))return false;
            var h=ext.palladium$getFlightHandler();
            return h!=null&&(h.getFlightType().isNotNull()||h.getHoveringAnimation(Mth.clamp(pt,0,1))>0f);
        }
        @Override public boolean isActive(){return usable()&&(phase()>0||w>0||oldW>0||boost>0||oldBoost>0);}
        @Override public void tick(){
            int phase=phase();
            oldBoost=boost;
            boost=phase==5&&MagnetoFlightSync.clientAdvanced(actor)?Math.min(1f,boost+.18f):Math.max(0f,boost-.16f);
            oldW=w;oldFore=fore;oldLeft=left;oldDescent=descent;
            double x=actor.getX(),z=actor.getZ();
            boolean continuous=actor.tickCount-lastSample==1;
            double dx=x-(continuous?sampleX:actor.xo),dz=z-(continuous?sampleZ:actor.zo);
            sampleX=x;sampleZ=z;lastSample=actor.tickCount;
            if(nativePose(1)){
                w=oldW=fore=oldFore=left=oldLeft=descent=oldDescent=0;return;
            }
            w=phase>0&&usable()?Math.min(1,w+.17f):Math.max(0,w-.18f);
            float f=0,l=0;
            // Project actual local OR replicated travel into the current rendered body's axes.
            // Keyboard intent alone would lean while pressing into a wall or when changing camera view.
            double speed=Math.hypot(dx,dz);
            if(phase>0&&speed>.012&&speed<1.4&&Float.isFinite(actor.yBodyRot)){
                float yaw=actor.yBodyRot*Mth.DEG_TO_RAD;
                double sn=Mth.sin(yaw),cs=Mth.cos(yaw);
                double full=MagnetoFlightSync.clientAdvanced(actor)?.31:.19;
                double strength=Mth.clamp((speed-.012)/(full-.012),0,1)/speed;
                if(phase==4)strength*=.42; // safe falling: residual movement only
                f=(float)((-dx*sn+dz*cs)*strength);
                l=(float)((dx*cs+dz*sn)*strength);
            }
            float rate=(f==0&&l==0)?.25f:.36f;
            fore=Mth.lerp(rate,fore,f);left=Mth.lerp(rate,left,l);
            descent=Mth.lerp(.23f,descent,phase==3||phase==4?1:0);
        }
        @Override public void setupAnim(float partial){}
        @Override public FirstPersonMode getFirstPersonMode(float partial){return FirstPersonMode.VANILLA;}
        float weight(float t){
            float a=Mth.lerp(t,oldW,w);
            return a*a*(3-2*a)*(1-MagnetoGatherPose.bankSpread(actor,t));
        }
        Vec3f root(float t){
            float f=Mth.lerp(t,oldFore,fore),l=Mth.lerp(t,oldLeft,left),a=weight(t);
            // PlayerRenderer applies this around the hips before the model scale: forward is -X
            // rotation; a left bank is +Z. Diagonals share one tilt budget, not two full tilts.
            float pitch=-f*(f>=0?.40f:.29f),roll=.36f*l;
            float magnitude=Mth.sqrt(pitch*pitch+roll*roll);
            if(magnitude>.42f)a*=.42f/magnitude;
            return new Vec3f(a*pitch,0,a*roll);
        }
        @Override public Vec3f get3DTransform(String part,TransformType type,float partial,Vec3f base){
            if(type!=TransformType.ROTATION||!usable()||FirstPersonMode.isFirstPersonPass()||nativePose(partial))return base;
            float t=Mth.clamp(partial,0,1),a=weight(t);
            if(a<=0)return base;
            if("body".equals(part)){
                var v=root(t);return new Vec3f(base.getX()+v.getX(),base.getY(),base.getZ()+v.getZ());
            }
            float f=Mth.lerp(t,oldFore,fore),l=Mth.lerp(t,oldLeft,left),d=Mth.lerp(t,oldDescent,descent);
            float breath=Mth.sin((actor.tickCount+t)*.085f)*.014f;
            boolean r="rightArm".equals(part)||"rightLeg".equals(part);
            int sign=r?1:-1;
            if("rightLeg".equals(part)||"leftLeg".equals(part))
                return blend(base,a,-.033f-.069f*sign+.13f*f+.065f*d-.048f*sign*l,0,sign*.057f-.07f*l);
            if((!"rightArm".equals(part)&&!"leftArm".equals(part))||actor.isUsingItem()||actor.swinging||actor.getAttackAnim(t)>.025f)return base;
            // Inside shoulder rises a little; both arms trail while moving forward, brace in reverse.
            return blend(base,a,-.205f+.19f*f+.062f*sign*l-.055f*d,.046f*sign,
                sign*(.46f-.073f*Math.max(f,0)+.052f*d+breath)-.135f*l);
        }
        private static Vec3f blend(Vec3f v,float a,float x,float y,float z){
            return new Vec3f(Mth.lerp(a,v.getX(),x),Mth.lerp(a,v.getY(),y),Mth.lerp(a,v.getZ(),z));
        }
    }
}
