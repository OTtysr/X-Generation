package dev.xgeneration.sunspot;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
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
    private static final WeakHashMap<AbstractClientPlayer,State> STATES=new WeakHashMap<>();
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

        Signals advance(Signals to){
            return new Signals(ease(weight,to.weight,.50f),ease(sprint,to.sprint,.54f),
                    ease(forward,to.forward,.53f),ease(side,to.side,.34f),ease(vertical,to.vertical,.42f),
                    ease(speed,to.speed,.42f),ease(forwardLaunch,to.forwardLaunch,.68f),ease(recovery,to.recovery,.45f));
        }
        Signals between(Signals to,float tick){
            return new Signals(Mth.lerp(tick,weight,to.weight),Mth.lerp(tick,sprint,to.sprint),
                    Mth.lerp(tick,forward,to.forward),Mth.lerp(tick,side,to.side),
                    Mth.lerp(tick,vertical,to.vertical),Mth.lerp(tick,speed,to.speed),
                    Mth.lerp(tick,forwardLaunch,to.forwardLaunch),Mth.lerp(tick,recovery,to.recovery));
        }
    }
    private record Frame(float weight,float dive,float pitch,float offsetY,boolean leaning,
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
        PalmThrust thrust=PalmThrustClient.current(p);
        ThrustLean thrustLean=ThrustLean.sample(thrust.forward(),thrust.side(),1);
        if(p instanceof LocalPlayer local){
            var m=SolarAerobatics.sample(local);
            target=m.flying()?new Signals(1,m.sprinting()?1:0,axis(m.forward()),axis(m.strafe()),
                    axis(m.vertical()),unit(m.speed()),unit(m.launch()),unit(m.recovery())):Signals.REST;
        }else{
            target=s==null?Signals.REST:remoteSignals(p,s);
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

    private static Signals remoteSignals(AbstractClientPlayer p,State s){
        if(s.mode==0 || p.tickCount>s.expire || p.onGround())return Signals.REST;
        Vec3 velocity=p.position().subtract(p.xOld,p.yOld,p.zOld);
        double speed=velocity.length();
        if(!Double.isFinite(speed) || speed>2.5)
            return new Signals(1,s.mode==2?1:0,s.current.forward,s.current.side,s.current.vertical,s.current.speed,0,0);
        double yaw=p.getYRot()*DEG,cos=Math.cos(yaw),sin=Math.sin(yaw);
        double plane=Math.max(.14,velocity.horizontalDistance());
        float forward=axis((float)((velocity.z*cos-velocity.x*sin)/plane));
        float side=axis((float)((-velocity.x*cos-velocity.z*sin)/plane));
        float oldSprint=s.current.sprint;
        boolean sprint=s.mode==2;
        float forwardLaunch=sprint && forward>.5f?(oldSprint<.12f?1f:s.current.forwardLaunch*.62f):0;
        return new Signals(1,sprint?1:0,forward,side,axis((float)(velocity.y/.35)),unit((float)speed),forwardLaunch,0);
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
        // Forward boost lengthens the silhouette along the sightline. Pure strafing stays upright.
        float forward=Math.max(0,f.forward);
        float forwardFraction=forward/Math.max(1f,(float)Math.hypot(f.forward,f.side));
        float dive=smooth(f.sprint)*forwardFraction*(.89f+.11f*f.speed);
        float reverse=Math.min(0,f.forward);
        float breath=Mth.sin(age*.165f)*1.35f*(1-f.speed*.70f);
        float cruise=2.0f+f.forward*5.5f+f.vertical*4.0f+reverse*3.0f+breath;
        // A little separation from the sight ray keeps the shoulders and torso visible
        // from the regular rear camera, rather than just the soles of both boots.
        float pitch=Mth.lerp(dive,cruise,Mth.clamp(67f+viewPitch+f.forwardLaunch*4f,-23f,159f));
        pitch-=f.recovery*1.5f*forwardFraction*(1-dive);
        // Lateral flight has one steady lean; changing A/D simply blends to the opposite side.
        float bank=f.side*(4.25f+f.sprint)*(1-dive*.65f);
        bank+=Mth.sin(age*.12f+.6f)*.72f*(1-f.speed);
        float lookYaw=Mth.wrapDegrees(p.getViewYRot(partial)-yaw)*DEG;
        Quaternionf rotation=new Quaternionf().rotateY(-lookYaw*weight)
                .rotateZ(-bank*weight*DEG).rotateX(-pitch*weight*DEG);
        ThrustLean thrustLean=s.previousThrust.between(s.currentThrust,unit(partial));
        if(thrustLean.active()){
            // Tilt around the current movement axis without changing heading, displacement,
            // walking/airborne limb motion, or the independently aiming spray arms.
            float scale=1-.42f*dive;
            float thrustLeanPitch=thrustLean.forward*(thrustLean.forward>=0?8f:5.5f)*scale*DEG;
            float thrustLeanBank=thrustLean.side*7.5f*scale*DEG;
            rotation=new Quaternionf().rotateY(-lookYaw).rotateZ(-thrustLeanBank)
                    .rotateX(-thrustLeanPitch).rotateY(lookYaw).mul(rotation);
        }
        float bob=Mth.sin(age*.136f)*.024f*(1-f.speed*.88f)*weight;
        return new Frame(weight,dive,pitch*weight,bob,thrustLean.active(),rotation);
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
        if(s!=null && !FirstPersonMode.isFirstPersonPass() && !excluded(p))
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
        return new Vec3f(euler.x,euler.y,euler.z);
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
        float sway=Mth.sin(age*.17f+sign*.8f)*(1-f.dive)*1.6f;
        if(name.endsWith("Arm")){
            // Arms hang open in hover and fall behind the shoulders under forward thrust.
            float pitch=Mth.lerp(f.dive,3f+sign*2f+sway,10f+sign*6.5f);
            float spread=Mth.lerp(f.dive,12.5f+sway*.42f,4.5f);
            return new Vec3f(pitch*DEG,-sign*(2f+f.dive*1.3f)*DEG,sign*spread*DEG);
        }
        // Barely stagger the straight legs; no knee fold or elbow bend is introduced.
        float pitch=Mth.lerp(f.dive,(right?-8.5f:-1.5f)+sway,2.5f+sign*4.3f);
        float spread=Mth.lerp(f.dive,2.4f,1.1f);
        return new Vec3f(pitch*DEG,-sign*1.1f*DEG,sign*spread*DEG);
    }
    private static Vec3f mix(Vec3f from,Vec3f to,float w){
        return new Vec3f(Mth.lerp(w,from.getX(),to.getX()),Mth.lerp(w,from.getY(),to.getY()),
                Mth.lerp(w,from.getZ(),to.getZ()));
    }

    private record Limbs(AbstractClientPlayer player) implements IAnimation {
        public boolean isActive(){
            State s=STATES.get(player);
            return s!=null && (s.previous.weight>0 || s.current.weight>0);
        }
        public void setupAnim(float delta){}
        public Vec3f get3DTransform(String name,TransformType type,float delta,Vec3f base){
            State s=STATES.get(player);
            if(s==null || FirstPersonMode.isFirstPersonPass() || excluded(player)
                    || SolarCombatClient.actionActive(player))return base;
            boolean arm=name.endsWith("Arm"),leg=name.endsWith("Leg");
            // The higher-priority spray layer owns only the firing arm. Keep a stable flight
            // base here so its release pulse can blend back to the flight pose, not vanilla.
            boolean sprays=arm && SolarFireClient.flightArmBusy(player,name,delta);
            if(arm && !sprays && (player.isUsingItem() || player.swinging))return base;
            if(type!=TransformType.ROTATION && type!=TransformType.BEND)return base;
            float w=smooth(Mth.lerp(unit(delta),s.previous.weight,s.current.weight));
            if(w<=0)return base;
            if(type==TransformType.BEND)return arm || leg?mix(base,ZERO,w):base;
            if("torso".equals(name))return mix(base,ZERO,w);
            boolean head="head".equals(name);
            if(!arm && !leg && !head)return base;
            float yaw=Mth.rotLerp(delta,player.yBodyRotO,player.yBodyRot);
            Frame sampled=frame(player,s,yaw,delta);
            return head?aimHead(player,sampled,yaw,delta,base)
                    :mix(base,limb(name,sampled,player.tickCount+delta),w);
        }
    }
}
