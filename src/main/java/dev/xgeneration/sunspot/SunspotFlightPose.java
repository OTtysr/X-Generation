package dev.xgeneration.sunspot;

import java.util.Map;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.animation.IBendHelper;
import dev.xgeneration.feral.WolverineHandRenderScope;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Flight arcs on the existing player rig. Body, skin overlays, suit and VFX share the rendered pose. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class SunspotFlightPose {
    private static final Map<AbstractClientPlayer,State> STATES=SunspotLifeState.newMap();
    private static final Vec3f ZERO=new Vec3f(0,0,0);
    private static final float DEG=Mth.DEG_TO_RAD;

    private static final class State {
        private int mode,expire;
        private Signals previous=Signals.REST,current=Signals.REST;
        private ThrustLean previousThrust=ThrustLean.NONE,currentThrust=ThrustLean.NONE;
    }
    private record ThrustLean(float forward,float side){
        private static final ThrustLean NONE=new ThrustLean(0,0);

        static ThrustLean sample(float forward,float side,float amount){
            float x=axis(forward),z=axis(side);
            float scale=unit(amount)/Math.max(1f,(float)Math.hypot(x,z));
            return new ThrustLean(x*scale,z*scale);
        }
        ThrustLean advance(ThrustLean to){
            return new ThrustLean(ease(forward,to.forward,.34f),ease(side,to.side,.34f));
        }
        ThrustLean between(ThrustLean to,float tick){
            return new ThrustLean(Mth.lerp(tick,forward,to.forward),Mth.lerp(tick,side,to.side));
        }
        boolean active(){return forward!=0 || side!=0;}
    }
    private record Signals(float weight,float sprint,float forward,float side,float vertical,float speed,
                           float forwardLaunch,float recovery){
        private static final Signals REST=new Signals(0,0,0,0,0,0,0,0);
        private static final Signals HOVER=new Signals(1,0,0,0,0,0,0,0);

        Signals advance(Signals to){
            // Intent arrives at game-tick rate. Ease into the silhouette, then release a little
            // faster, especially at touchdown; render interpolation fills the interval.
            return new Signals(ease(weight,to.weight,to.weight>weight?.25f:.39f),
                    ease(sprint,to.sprint,to.sprint>sprint?.27f:.34f),
                    ease(forward,to.forward,.29f),ease(side,to.side,.30f),ease(vertical,to.vertical,.37f),
                    ease(speed,to.speed,.36f),ease(forwardLaunch,to.forwardLaunch,.64f),ease(recovery,to.recovery,.47f));
        }
        Signals between(Signals to,float tick){
            return new Signals(Mth.lerp(tick,weight,to.weight),Mth.lerp(tick,sprint,to.sprint),
                    Mth.lerp(tick,forward,to.forward),Mth.lerp(tick,side,to.side),
                    Mth.lerp(tick,vertical,to.vertical),Mth.lerp(tick,speed,to.speed),
                    Mth.lerp(tick,forwardLaunch,to.forwardLaunch),Mth.lerp(tick,recovery,to.recovery));
        }
    }
    private record Frame(float weight,float dive,float pitch,float offsetY,boolean leaning,Signals motion,float bank,
                         Quaternionf rotation){}
    private SunspotFlightPose(){}

    static void receive(int id,int mode){
        var level=Minecraft.getInstance().level;
        if(level==null || !(level.getEntity(id) instanceof AbstractClientPlayer p))return;
        if(mode==0 && !STATES.containsKey(p))return;
        State s=STATES.computeIfAbsent(p,k->new State());
        s.mode=Mth.clamp(mode,0,2);s.expire=p.tickCount+26;
    }

    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof AbstractClientPlayer p))return;
        if(excluded(p)){STATES.remove(p);return;}
        State s=STATES.get(p);
        Signals target;
        PalmThrust thrust=SolarFireClient.absorbing(p)?PalmThrust.OFF:PalmThrustClient.current(p);
        ThrustLean thrustLean=ThrustLean.sample(thrust.forward(),thrust.side(),1);
        if(p instanceof LocalPlayer local){
            var m=SolarAerobatics.samplePose(local);
            target=m.flying()?new Signals(1,m.sprinting()?1:0,axis(m.forward()),axis(m.strafe()),
                    axis(m.vertical()),unit(m.speed()),unit(m.launch()),unit(m.recovery())):Signals.REST;
        }else{
            // Actual draw and an accepted remote flight lease replace stale sprint
            // packets with a neutral hovering root while the charge pose takes over.
            target=absorbingHover(p)?Signals.HOVER:s==null?Signals.REST:remoteSignals(p,s);
        }
        if(s==null){
            if(target.weight==0 && !thrustLean.active())return;
            s=new State();
            STATES.put(p,s);
        }
        s.previous=s.current;
        s.current=s.current.advance(target);
        s.previousThrust=s.currentThrust;
        s.currentThrust=s.currentThrust.advance(thrustLean);
        if(target.weight==0 && s.previous.weight==0 && s.current.weight==0
                && !s.previousThrust.active() && !s.currentThrust.active()
                && (s.mode==0 || p.tickCount>s.expire))STATES.remove(p);
    }

    static boolean absorbingHover(AbstractClientPlayer p){
        if(!SolarFireClient.absorbing(p) || p.onGround() || excluded(p))return false;
        if(p instanceof LocalPlayer)return SolarFlight.activeHover(p);
        State s=STATES.get(p);
        // Other players' vanilla mayfly/flying flags are not reliably replicated.
        return s!=null && s.mode!=0 && p.tickCount<=s.expire;
    }

    private static Signals remoteSignals(AbstractClientPlayer p,State s){
        if(s.mode==0 || p.tickCount>s.expire || p.onGround())return Signals.REST;
        Vec3 velocity=p.position().subtract(p.xOld,p.yOld,p.zOld);
        double speed=velocity.length();
        if(!Double.isFinite(speed) || speed>2.5)
            return new Signals(1,s.mode==2?1:0,s.current.forward,s.current.side,s.current.vertical,s.current.speed,0,0);
        double yaw=p.getYRot()*DEG,cos=Math.cos(yaw),sin=Math.sin(yaw);
        boolean sprint=s.mode==2;
        double plane=Math.max(sprint?.36:.22,velocity.horizontalDistance());
        float forward=axis((float)((velocity.z*cos-velocity.x*sin)/plane));
        float side=axis((float)((-velocity.x*cos-velocity.z*sin)/plane));
        // Very small positional updates are not an intentional remote strafe.
        if(Math.abs(forward)<.035f)forward=0;
        if(Math.abs(side)<.035f)side=0;
        float vertical=axis((float)(velocity.y/(sprint?.50:.25)));
        if(Math.abs(vertical)<.04f)vertical=0;
        float forwardLaunch=sprint && forward>.5f?(s.current.sprint<.12f?1f:s.current.forwardLaunch*.62f):0;
        float recovery=!sprint && s.current.sprint>.65f ? s.current.sprint : s.current.recovery*.66f;
        return new Signals(1,sprint?1:0,forward,side,vertical,unit((float)speed),forwardLaunch,recovery);
    }
    private static boolean excluded(AbstractClientPlayer p){
        return !p.isAlive() || p.isPassenger() || p.isSpectator() || p.isFallFlying() || p.isSwimming() || p.isSleeping();
    }
    private static float axis(float v){return Float.isFinite(v)?Mth.clamp(v,-1,1):0;}
    private static float unit(float v){return Float.isFinite(v)?Mth.clamp(v,0,1):0;}
    private static float ease(float now,float target,float alpha){
        return Math.abs(target-now)<.003f?target:Mth.lerp(alpha,now,target);
    }
    private static float smooth(float u){return u*u*(3-2*u);}

    private static Frame frame(AbstractClientPlayer p, State s, float yaw,float partial){
        Signals f=s.previous.between(s.current,unit(partial));
        float weight=smooth(f.weight);
        float viewPitch=Mth.clamp(p.getViewXRot(partial),-90,90);
        float age=p.tickCount+partial;
        // A genuine forward boost is the streamlined pose; vertical and pure lateral
        // propulsion never force a horizontal nose dive. Diagonal flight blends both arcs.
        float forward=Math.max(0,f.forward), reverse=Math.min(0,f.forward);
        float forwardFraction=forward/Math.max(1f,(float)Math.hypot(f.forward,f.side));
        float dive=smooth(f.sprint)*smooth(forwardFraction)*(.87f+.13f*f.speed);
        float calm=1-smooth(unit(f.speed*2.4f));
        float breath=Mth.sin(age*.165f)*1.25f*calm;
        float rise=Math.max(0,f.vertical), sink=Math.max(0,-f.vertical);
        // Chest leads a cruise. During reverse movement shoulders open and the center
        // of weight settles behind the hips; an upward jet stays near upright.
        float cruise=1.5f+19f*forward+15f*reverse-6f*rise+9f*sink+breath;
        float launch=f.forwardLaunch*forwardFraction;
        float braking=f.recovery*forwardFraction;
        cruise+=4f*launch-7f*braking;
        // Leave room for the head to follow the gaze without being forced behind the neck.
        float stream=Mth.clamp(72f+viewPitch+3f*launch-4f*braking,-17f,139f);
        float pitch=Mth.lerp(dive,cruise,stream);
        // Shoulders and hips bank together. A/D reversal passes naturally through neutral;
        // forward diagonals keep a restrained banking angle while pure strafe is visible.
        float bank=f.side*(14f+7f*smooth(f.sprint))*(1-dive*.50f);
        bank+=Mth.sin(age*.12f+.6f)*.85f*calm;
        float lookYaw=Mth.wrapDegrees(p.getViewYRot(partial)-yaw)*DEG;
        Quaternionf rotation=new Quaternionf().rotateY(-lookYaw*weight)
                .rotateZ(-bank*weight*DEG).rotateX(-pitch*weight*DEG);
        ThrustLean thrustLean=s.previousThrust.between(s.currentThrust,unit(partial));
        if(thrustLean.active()){
            // Tilt around the current movement axis without changing heading, displacement,
            // walking/airborne limb motion, or the independently aiming spray arms.
            // Outside flight a palm push carries its own weight. In powered flight
            // intent has already entered the main lean, so add only a small follow-through.
            float scale=1-.68f*weight;
            float thrustLeanPitch=thrustLean.forward*(thrustLean.forward>=0?10f:7f)*scale*DEG;
            float thrustLeanBank=thrustLean.side*11f*scale*DEG;
            rotation=new Quaternionf().rotateY(-lookYaw).rotateZ(-thrustLeanBank)
                    .rotateX(-thrustLeanPitch).rotateY(lookYaw).mul(rotation);
        }
        float bob=Mth.sin(age*.136f)*.045f*calm*weight
                + .028f*f.forwardLaunch*weight-.022f*f.recovery*weight;
        return new Frame(weight,dive,pitch*weight,bob,thrustLean.active(),f,bank*weight,rotation);
    }

    public static void applyTilt(AbstractClientPlayer p,PoseStack stack,float bodyYaw,float partial){
        if(FirstPersonMode.isFirstPersonPass() || excluded(p))return;
        if(SolarCombatClient.overrideTilt(p,stack,bodyYaw,partial))return;
        State s=STATES.get(p);if(s==null)return;
        Frame f=frame(p,s,bodyYaw,partial);
        if(f.weight<=0 && !f.leaning)return;
        float hip=p.getBbHeight()*.49f;
        stack.translate(0,hip+f.offsetY,0);
        stack.mulPose(f.rotation);
        stack.translate(0,-hip,0);
        if(f.weight>0)SunspotFlightQa.renderedPose(p,f.pitch);
    }

    /** Convert a world-space aim to the same local root space that rendered the body. */
    private static Vector3f localAim(AbstractClientPlayer p,Vec3 world,float delta){
        float yaw=Mth.rotLerp(delta,p.yBodyRotO,p.yBodyRot);
        Vector3f local=world.toVector3f().rotateY((yaw-180f)*DEG);
        State s=STATES.get(p);
        if(s!=null && !FirstPersonMode.isFirstPersonPass() && !excluded(p) && !SolarCombatClient.meteorDiving(p))
            frame(p,s,yaw,delta).rotation.transformInverse(local);
        return local;
    }

    static Vec3f aimArm(AbstractClientPlayer p,Vec3 world,float delta){
        var local=localAim(p,world,delta);
        double plane=Math.hypot(local.x,local.z);
        return new Vec3f((float)Math.atan2(-local.y,plane)-Mth.HALF_PI,
                plane<1e-5?0:(float)Math.atan2(local.x,-local.z),0);
    }

    private static Vec3f aimHead(AbstractClientPlayer p,Frame frame,float bodyYaw,float delta,Vec3f base){
        // Hold the head level under a bank, without cutting view pitch off as the rig tilts.
        Quaternionf local=new Quaternionf(frame.rotation).conjugate()
                .rotateY(Mth.wrapDegrees(bodyYaw-p.getViewYRot(delta))*DEG)
                .rotateX(-p.getViewXRot(delta)*DEG);
        // The entity pose's vanilla (-1,-1,1) scale is a half-turn around Z in model space.
        Quaternionf model=new Quaternionf(-local.x,-local.y,local.z,local.w);
        Vector3f euler=new Quaternionf().rotateZYX(base.getZ(),base.getY(),base.getX())
                .slerp(model,frame.weight).getEulerAnglesZYX(new Vector3f());
        // Deep dives used to over-crank the neck when the body was nearly prone.
        // Aim the head as far as the rigid Minecraft shoulder/neck silhouette permits.
        float neck=Mth.lerp(frame.dive,89f,75f)*DEG;
        return new Vec3f(Mth.clamp(euler.x,-neck,neck),
                Mth.clamp(euler.y,-82f*DEG,82f*DEG),Mth.clamp(euler.z,-48f*DEG,48f*DEG));
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void setup(FMLClientSetupEvent event){
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(XGeneration.id("sunspot_flight_pose"),43,Limbs::new);
        }
    }

    private static Vec3f limb(String name, Frame f, float age){
        boolean right=name.startsWith("right");
        float sign=right?1:-1;
        Signals motion=f.motion;
        float advancing=Math.max(0,motion.forward), reversing=Math.max(0,-motion.forward);
        float rise=Math.max(0,motion.vertical),sink=Math.max(0,-motion.vertical);
        float lead=Mth.clamp(sign*motion.side,-1,1);
        float calm=1-smooth(unit(motion.speed*2.4f));
        float sway=Mth.sin(age*.17f+sign*.8f)*calm*(1-f.dive)*2f;
        // As takeoff eases in, keep the hands and legs open in balance. At full weight
        // the same animation settles directly into the current motion, not a fixed pose.
        float arrival=4f*f.weight*(1-f.weight);
        if(name.endsWith("Arm")){
            // Open, relaxed palms around the hips in hover. Lead-side arm extends
            // slightly to balance a bank, while the other trails. Braking brings both
            // shoulders forward; neither hand is artificially fixed in front.
            float cruisePitch=7f+sign*3f+sway+14f*advancing-19f*reversing
                    +6f*rise-5f*sink-7f*lead-9f*motion.recovery+3f*arrival;
            float cruiseSpread=21f+sign*2f+sway*.45f-6f*advancing+4f*reversing
                    +5f*rise-3f*sink+5f*lead+4f*motion.recovery+4f*arrival;
            float pitch=Mth.lerp(f.dive,cruisePitch,14f+sign*2.0f+3f*motion.forwardLaunch);
            float spread=Mth.lerp(f.dive,cruiseSpread,5.5f+2f*lead);
            float twist=Mth.lerp(f.dive,4f+3f*lead,2.0f);
            return new Vec3f(pitch*DEG,-sign*twist*DEG,sign*spread*DEG);
        }
        // Rigid leg blocks keep their hip pivots. A natural uneven stance is clear
        // in hover, then gradually gathers to a narrow silhouette during boost.
        float cruisePitch=(right?-12f:6.5f)+sway+10f*advancing-7f*reversing
                +7f*rise-6f*sink-6f*lead-5f*motion.recovery+sign*4f*arrival;
        float pitch=Mth.lerp(f.dive,cruisePitch,3.5f+sign*2.5f);
        float cruiseSpread=4f+2.2f*Math.abs(motion.side)-1f*sink+1.8f*arrival;
        float spread=Mth.lerp(f.dive,cruiseSpread,1.8f);
        return new Vec3f(pitch*DEG,-sign*1.5f*DEG,sign*spread*DEG);
    }
    private static Vec3f mix(Vec3f from,Vec3f to,float w){
        return new Vec3f(Mth.lerp(w,from.getX(),to.getX()),Mth.lerp(w,from.getY(),to.getY()),
                Mth.lerp(w,from.getZ(),to.getZ()));
    }

    private static Vec3f mixAngles(Vec3f from,Vec3f to,float w){
        return new Vec3f(Mth.rotLerp(w,from.getX()*Mth.RAD_TO_DEG,to.getX()*Mth.RAD_TO_DEG)*DEG,
                Mth.rotLerp(w,from.getY()*Mth.RAD_TO_DEG,to.getY()*Mth.RAD_TO_DEG)*DEG,
                Mth.rotLerp(w,from.getZ()*Mth.RAD_TO_DEG,to.getZ()*Mth.RAD_TO_DEG)*DEG);
    }

    /**
     * PlayerAnimator's ROTATION layer can be masked by a later model setup. Apply the
     * flight baseline at the same proven PlayerModel tail as the spray and combat
     * overrides, so the actual rendered body, armor, and palm VFX share these limbs.
     */
    public static void applyModelPose(PlayerModel<?> model, AbstractClientPlayer p){
        if(FirstPersonMode.isFirstPersonPass() || WolverineHandRenderScope.active()
                || excluded(p) || SolarCombatClient.state(p)!=null)return;
        State state=STATES.get(p);
        if(state==null)return;
        float partial=Minecraft.getInstance().getFrameTime();
        float yaw=Mth.rotLerp(partial,p.yBodyRotO,p.yBodyRot);
        Frame sampled=frame(p,state,yaw,partial);
        float w=sampled.weight;
        if(w<=0)return;
        float age=p.tickCount+partial;
        setAngles(model.body,mixAngles(partAngles(model.body),ZERO,w));
        model.jacket.copyFrom(model.body);
        setAngles(model.head,aimHead(p,sampled,yaw,partial,partAngles(model.head)));
        model.hat.copyFrom(model.head);
        applyLimb(model.rightLeg,model.rightPants,"rightLeg",sampled,age,w);
        applyLimb(model.leftLeg,model.leftPants,"leftLeg",sampled,age,w);
        applyArm(p,model.rightArm,model.rightSleeve,model.rightArmPose,"rightArm",sampled,age,w,partial);
        applyArm(p,model.leftArm,model.leftSleeve,model.leftArmPose,"leftArm",sampled,age,w,partial);
    }

    private static Vec3f partAngles(ModelPart part){
        return new Vec3f(part.xRot,part.yRot,part.zRot);
    }

    private static void setAngles(ModelPart part,Vec3f angles){
        part.setRotation(angles.getX(),angles.getY(),angles.getZ());
    }

    private static void applyLimb(ModelPart part,ModelPart overlay,String bone,Frame sampled,float age,float w){
        setAngles(part,mixAngles(partAngles(part),limb(bone,sampled,age),w));
        overlay.copyFrom(part);
        if(Helper.isBendEnabled()){
            IBendHelper.INSTANCE.bend(part,0f,0f);
            IBendHelper.INSTANCE.bend(overlay,0f,0f);
        }
    }

    private static void applyArm(AbstractClientPlayer p,ModelPart part,ModelPart overlay,
                                 HumanoidModel.ArmPose itemPose,String bone,Frame sampled,float age,float w,float pt){
        // Real item use keeps its original pose. Empty firing/thrust hands get a
        // stable flight baseline before SolarFireClient's aim/release interpolation.
        if(!SolarFireClient.flightArmBusy(p,bone,pt)
                && (p.isUsingItem() || p.swinging || itemPose!=HumanoidModel.ArmPose.EMPTY))return;
        applyLimb(part,overlay,bone,sampled,age,w);
    }

    // Keep the Animator entry only for the bend channel read by the aura/armor
    // renderer. ROTATION is owned exclusively by applyModelPose, never blended twice.
    private record Limbs(AbstractClientPlayer player) implements IAnimation {
        public boolean isActive(){
            State s=STATES.get(player);
            return s!=null && (s.previous.weight>0 || s.current.weight>0);
        }
        public void setupAnim(float delta){}
        public Vec3f get3DTransform(String name,TransformType type,float delta,Vec3f base){
            State s=STATES.get(player);
            if(s==null || FirstPersonMode.isFirstPersonPass() || excluded(player)
                    || SolarCombatClient.state(player)!=null)return base;
            boolean arm=name.endsWith("Arm"),leg=name.endsWith("Leg");
            // The higher-priority spray layer owns only the firing arm. Keep a stable flight
            // base here so its release pulse can blend back to the flight pose, not vanilla.
            boolean sprays=arm && SolarFireClient.flightArmBusy(player,name,delta);
            if(arm && !sprays && (player.isUsingItem() || player.swinging))return base;
            if(type!=TransformType.BEND || (!arm && !leg))return base;
            float w=smooth(Mth.lerp(unit(delta),s.previous.weight,s.current.weight));
            return w<=0?base:mix(base,ZERO,w);
        }
    }
}
