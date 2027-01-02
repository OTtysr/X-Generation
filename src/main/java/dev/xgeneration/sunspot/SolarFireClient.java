package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.client.ShaderCompat;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.math.Axis;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import java.util.List;
import dev.xgeneration.MasteryPanel;
import net.minecraft.resources.ResourceLocation;
import net.threetag.palladium.power.SuperpowerUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.PlayerModel;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.animation.IBendHelper;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.xgeneration.feral.WolverineHandRenderScope;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.Util;
import net.minecraft.client.renderer.GameRenderer;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraft.world.entity.LivingEntity;
import org.joml.Matrix4f;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector4f;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.common.Mod;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class SolarFireClient {
    private static float focus=.5f,focusTarget=.5f,focusFrom=.5f;
    private static long focusStartNs;
    private static boolean tracking;
    private static int trainingHits,trainingKills;
    private static final ResourceLocation MODE_MANUAL=XGeneration.id("textures/gui/sunspot/mode_manual.png");
    private static final ResourceLocation MODE_TRACKING=XGeneration.id("textures/gui/sunspot/mode_tracking.png");
    private static final int MODE_GLYPH_SIZE=12, MODE_GLYPH_TEXTURE=16;
    // A synchronized mode belongs to the current local player object, not a reused entity ID.
    private static AbstractClientPlayer modeHudOwner;
    record ModeGlyph(int x,int y,int size,boolean tracking){}
    private static ModeGlyph lastModeGlyph;
    private static float manualFrom,manualTarget;
    private static long manualStartNs,manualCueStartNs,reticleFrameNs;
    private static boolean manualSizeCue;
    private static ManualFrame manualFrame;
    private static long splitChangedAt=-1;
    private static SolarAim.Plan plan;
    private static boolean planDual;
    private static int planHands;
    private static float planSplit,planSlope;
    private static Matrix4f worldToClip;
    private static Vec3 cameraPosition;
    private static AbstractClientPlayer frameOwner;
    private static net.minecraft.client.multiplayer.ClientLevel frameLevel;
    private static float framePartial,focalScale;
    private record Point(float x,float y){}
    private record ManualFrame(float angle,int hands,int width,int height,Point left,Point right,long ns){
        Point ring(int slot){return slot==0?left:right;}
    }
    private record ManualRing(Point point,float opacity){}
    private static final ManualFade MANUAL_FIRST_RIGHT=new ManualFade(),MANUAL_THIRD_RIGHT=new ManualFade();
    private static final ManualFade MANUAL_FIRST_TARGET=new ManualFade(),MANUAL_THIRD_TARGET=new ManualFade();
    private static final class ManualFade {
        private float from,target;
        private long start;
        private Point point;
        private float opacity(long now){
            float t=Mth.clamp((float)((now-start)/(target>0?130_000_000d:200_000_000d)),0,1);
            return Mth.lerp(t*t*(3-2*t),from,target);
        }
        ManualRing update(float shown,Point center,long now){
            if(center!=null)point=center;
            float next=center!=null?shown:0;
            if(next!=target){
                from=opacity(now);
                if(next>0)from=Math.min(from,next);
                target=next;
                start=now;
            }
            float alpha=opacity(now);
            if(alpha<=.001f && target==0){point=null;return null;}
            return point!=null && alpha>.001f?new ManualRing(point,alpha):null;
        }
        ManualRing immediate(Point center,long now){
            if(center==null){clear();return null;}
            from=target=1;start=now;point=center;
            return new ManualRing(center,1);
        }
        void clear(){from=target=0;start=0;point=null;}
    }
    private record RingGhost(Point point,long seen,float opacity,int style){}
    private static final RingGhost[] RING_GHOSTS=new RingGhost[2];
    private record ArmPulse(int tick,SolarFire.JetAim aim){}
    private record ModelPalm(Vector3f view,Vector3f axis,int tick,float pt){}
    private static final Map<AbstractClientPlayer,ArmPulse[]> PULSE=SunspotLifeState.newMap();
    private static final Map<AbstractClientPlayer,ModelPalm[]> MODEL_PALMS=SunspotLifeState.newMap();
    private record PalmMark(AbstractClientPlayer owner,float x,float y,int tick,long time){}
    private static final PalmMark[] PALMS=new PalmMark[2];
    private static int palmScope=-1;
    private static float palmWeight;
    private static long frameTime;
    private static AbstractClientPlayer lockOwner;
    private static final LockMotion[] LOCKS={new LockMotion(),new LockMotion()};
    private static final long SWAP_TIME=160;
    private static final class LockMotion {
        int id=-1;
        Vec3 from,last;
        long start,lost;
        Vec3 sample(Vec3 target,long now){
            if(from==null || now>=start+SWAP_TIME)return target;
            double t=Mth.clamp((now-start)/(double)SWAP_TIME,0,1);
            return from.lerp(target,t*t*(3-2*t));
        }
        void clear(){id=-1;from=null;last=null;start=0;lost=0;}
    }

    private static void clearLocks(){
        for(var lock:LOCKS)lock.clear();
        lockOwner=null;
    }

    private static Vec3 targetPoint(AbstractClientPlayer owner,int id,float partial){
        return id>=0 && owner.level().getEntity(id) instanceof LivingEntity target?SolarAim.point(target,partial):null;
    }

    private static void updateLocks(AbstractClientPlayer owner,SolarAim.Plan current){
        if(lockOwner!=owner){clearLocks();lockOwner=owner;}
        long now=Util.getMillis();
        for(int slot=0;slot<LOCKS.length;slot++){
            var lock=LOCKS[slot];
            int next=tracking?current.ray(slot).target():-1;
            Vec3 nextPoint=targetPoint(owner,next,1);
            if(nextPoint==null)next=-1;
            if(next!=lock.id){
                Vec3 old=targetPoint(owner,lock.id,1);
                Vec3 previous=lock.id>=0?lock.sample(old==null?lock.last:old,now)
                        :now-lock.lost<=220?lock.last:null;
                lock.id=next;
                lock.from=next>=0?previous:null;
                lock.start=now;
                lock.lost=next<0?now:0;
                lock.last=next>=0?nextPoint:previous;
            }else if(next>=0){
                lock.last=nextPoint;
            }
        }
    }

    static Vec3 shownTarget(AbstractClientPlayer owner,int slot,int id,float partial){
        Vec3 live=targetPoint(owner,id,partial);
        if(live==null)return null;
        var fire=FIRING.get(owner);
        if(fire!=null && fire.hands()==SolarFire.BOTH && fire.aim(0).target()==id && fire.aim(1).target()==id)return live;
        if(owner!=lockOwner || !tracking || (plan!=null && plan.shared() && plan.left().target()==id))return live;
        var lock=LOCKS[slot];
        if(lock.id!=id)return live;
        Vec3 eased=lock.sample(live,frameTime>0?frameTime:Util.getMillis());
        Vec3 relative=eased.subtract(owner.getEyePosition(partial));
        Vec3 view=owner.getViewVector(partial),right=SolarAim.screenRight(owner.getViewYRot(partial));
        return relative.dot(view)>.04 && (relative.dot(right)<0)==(slot==0)?eased:live;
    }

    static Vec3 shownDirection(AbstractClientPlayer owner,int slot,float partial,SolarFire.JetAim aim){
        if(aim!=null && aim.target()>=0){
            Vec3 point=shownTarget(owner,slot,aim.target(),partial);
            if(point!=null){
                Vec3 delta=point.subtract(owner.getEyePosition(partial));
                if(delta.lengthSqr()>1e-6)return delta.normalize();
            }
        }
        var frame=manualFrame;
        var mc=Minecraft.getInstance();
        if(!tracking && frame!=null && aim!=null && aim.manualSlope()>=0 && owner==mc.player
                && mc.getCameraEntity()==owner && mc.options.getCameraType().isFirstPerson()){
            // Vanilla's 20 Hz input packets use the same continuous curve, but the view
            // model may sample it at every rendered frame synchronously with the reticle.
            return SolarAim.manual(owner.getViewVector(partial),owner.getViewYRot(partial),slot,
                    frame.angle/90f);
        }
        return SolarAim.liveDirection(owner,slot,partial,aim);
    }
    private record Sun(int mode,long charge,int remaining,int tick){}
    private static final Map<AbstractClientPlayer,Sun> SUN=SunspotLifeState.newMap();
    private static final Map<AbstractClientPlayer,SparkVisual> SPARK_VISUALS=SunspotLifeState.newMap();

    private static final class SparkVisual {
        float priorSpark,spark,priorDanger,danger,priorPhase,phase;

        void tick(float targetSpark,float targetDanger) {
            priorSpark=spark;
            spark=approach(spark,targetSpark,targetSpark>spark?.27f:.18f);
            if(targetDanger<=0f){
                // No lingering false alarm when a source runs dry or a safe release succeeds.
                priorDanger=danger=priorPhase=phase=0f;
                return;
            }
            priorDanger=danger;
            danger=approach(danger,targetDanger,.30f);
            priorPhase=phase;
            // One continuous sine at a variable rate; no resetting phase, square wave,
            // full-screen flash or frequency above 1.9 Hz as overload approaches.
            float urgency=Mth.clamp((targetDanger-.40f)/.60f,0f,1f);
            phase+=Mth.TWO_PI*(.85f+1.05f*urgency)/20f;
            if(phase>Mth.TWO_PI){phase-=Mth.TWO_PI;priorPhase-=Mth.TWO_PI;}
        }

        boolean idle(){return spark==0f && priorSpark==0f && danger==0f;}
    }

    private static float approach(float from,float to,float alpha){
        return Math.abs(from-to)<.003f?to:Mth.lerp(alpha,from,to);
    }

    private static float sparkTarget(Sun s) {
        if(s==null)return 0f;
        if(s.mode==SolarAbsorption.SPARKING)
            return .78f+.22f*Mth.clamp(s.remaining/100f,0f,1f);
        if(s.mode!=SolarAbsorption.SPARK_ABSORB && s.mode!=SolarAbsorption.SPARK_WARNING)return 0f;
        // No invented reserve: the synced overcharge itself is the visual ramp.
        if(s.charge<SolarAbsorption.SPARK_THRESHOLD){
            float u=Mth.clamp(s.charge/(float)SolarAbsorption.SPARK_THRESHOLD,0f,1f);
            return .60f*u*u*(3f-2f*u);
        }
        float u=Mth.clamp((s.charge-SolarAbsorption.SPARK_THRESHOLD)
                /(float)(SolarAbsorption.SPARK_WARNING_THRESHOLD-SolarAbsorption.SPARK_THRESHOLD),0f,1f);
        return .60f+.40f*u;
    }

    private static float dangerTarget(Sun s) {
        if(s==null || s.mode!=SolarAbsorption.SPARK_WARNING)return 0f;
        float severity=Mth.clamp((s.charge-SolarAbsorption.SPARK_WARNING_THRESHOLD)
                /(float)(SolarAbsorption.SPARK_EXPLOSION_THRESHOLD-SolarAbsorption.SPARK_WARNING_THRESHOLD),0f,1f);
        return .40f+.60f*severity;
    }

    static float sparkAura(AbstractClientPlayer p,float pt){
        SparkVisual v=SPARK_VISUALS.get(p);
        return v==null || p==null || !p.isAlive() || p.isRemoved()?0f:
                Mth.lerp(Mth.clamp(pt,0f,1f),v.priorSpark,v.spark);
    }

    static float dangerAura(AbstractClientPlayer p,float pt){
        if(dangerTarget(state(p))<=0f)return 0f;
        SparkVisual v=SPARK_VISUALS.get(p);
        return v==null?0f:Mth.lerp(Mth.clamp(pt,0f,1f),v.priorDanger,v.danger);
    }

    static float dangerPulse(AbstractClientPlayer p,float pt){
        float amount=dangerAura(p,pt);
        SparkVisual v=SPARK_VISUALS.get(p);
        if(amount<=0f || v==null)return 0f;
        float phase=Mth.lerp(Mth.clamp(pt,0f,1f),v.priorPhase,v.phase);
        float wave=.5f+.5f*Mth.sin(phase);
        return amount*(.35f+.65f*wave);
    }

    static int sparkingColor(int from,int to,float amount){
        float a=Mth.clamp(amount,0f,1f);
        int color=0;
        for(int shift=0;shift<=24;shift+=8)
            color|=Math.round(Mth.lerp(a,(from>>>shift)&255,(to>>>shift)&255))<<shift;
        return color;
    }

    private static boolean drawingMode(int mode){
        return mode==SolarAbsorption.ABSORB || mode==SolarAbsorption.SPARK_ABSORB
                || mode==SolarAbsorption.SPARK_WARNING;
    }
    static void sun(int id,int mode,long charge,int remaining){
        var level=Minecraft.getInstance().level;
        if(level==null || !(level.getEntity(id) instanceof AbstractClientPlayer p))return;
        if(mode==0)SUN.remove(p);
        else SUN.put(p,new Sun(mode,charge,remaining,p.tickCount));
    }
    private static Sun state(AbstractClientPlayer p){
        Sun s=SUN.get(p);
        return s!=null && p.isAlive() && !p.isRemoved() && p.tickCount>=s.tick && p.tickCount-s.tick<12?s:null;
    }
    static boolean absorbing(AbstractClientPlayer p){
        Sun s=state(p);
        return s!=null && drawingMode(s.mode);
    }
    static float sunPower(AbstractClientPlayer p){
        Sun s=state(p);
        return s!=null && (s.mode==SolarAbsorption.POWER || s.mode==SolarAbsorption.SPARKING)?SolarAbsorption.gain(s.charge):0;
    }
    static int sunMode(AbstractClientPlayer p){
        Sun s=state(p);
        return s==null?0:s.mode;
    }
    static int sunRemaining(AbstractClientPlayer p){
        Sun s=state(p);
        return s==null?0:s.remaining;
    }
    /** Smooth diegetic intensity: ramps up with energy fill and escalates further as overcharge builds. */
    static float sunIntensity(AbstractClientPlayer p){
        Sun s=state(p);
        if(s==null)return 0f;
        float fill=(p==Minecraft.getInstance().player && energy>=0)?Mth.clamp(energy/(float)SolarFire.ENERGY_CAP,0f,1f):0.6f;
        float over=Math.min(1.6f,SolarAbsorption.gain(s.charge)*0.95f);
        if(drawingMode(s.mode))return 0.15f+0.35f*fill+over;
        if(s.mode==SolarAbsorption.SPARKING)
            return (.75f+over*1.15f)*(.78f+.22f*Mth.clamp(s.remaining/100f,0f,1f));
        if(s.mode==SolarAbsorption.POWER){
            float left=Mth.clamp(s.remaining/100f,0f,1f);
            return (0.4f+over*0.85f)*left;
        }
        return 0.25f*fill;
    }
    @SubscribeEvent public static void sunlight(TickEvent.PlayerTickEvent event){
        if(event.phase!=TickEvent.Phase.END || !(event.player instanceof AbstractClientPlayer p))return;
        if(!p.isAlive() || p.isRemoved() || p.isSpectator()){
            SPARK_VISUALS.remove(p);
            return;
        }
        Sun s=state(p);
        float target=sparkTarget(s), danger=dangerTarget(s);
        SparkVisual visual=SPARK_VISUALS.get(p);
        if(target>0f || danger>0f || visual!=null){
            if(visual==null){visual=new SparkVisual();SPARK_VISUALS.put(p,visual);}
            visual.tick(target,danger);
            if(visual.idle()){SPARK_VISUALS.remove(p);visual=null;}
        }
        if(p.isInvisible())return;
        // Sparking's primary particles are the actual black-core spherical meshes
        // rendered by SolarCombatVfx, not vanilla white sparks or orange flame puffs.
        // Preserve the ordinary pre-Sparking power/leak particles only.
        if(s==null || drawingMode(s.mode) || s.mode==SolarAbsorption.SPARKING
                || (visual!=null && visual.spark>.02f))return;
        var rng=p.getRandom();
        Vec3 center=p.position().add(0,1.25,0);
        for(int n=0;n<3;n++){
            Vec3 offset=new Vec3(rng.nextGaussian(),rng.nextGaussian(),rng.nextGaussian()).scale(.46);
            Vec3 start=center.add(offset);
            Vec3 v=offset.scale(.16);
            p.level().addParticle(net.minecraft.core.particles.ParticleTypes.SMALL_FLAME,
                    start.x,start.y,start.z,v.x,v.y,v.z);
        }
    }
    private static int energy=-1;
    private static final float IDLE_RING=.72f;
    private static long focusChangedAt=-1;

    private static boolean showFocus(AbstractClientPlayer p){
        return p!=null && p.isAlive() && !p.isSpectator() && SolarFire.blackForm(p);
    }

    private static Point crosshairCenter(int width,int height){
        return new Point((width-15)/2+7.5f,(height-15)/2+7.5f);
    }
    private static long lastReticleFrame=-1;
    private static float reticleMix;
    private static final float[] push=new float[2],previousPush=new float[2];
    private static final float[] raise=new float[2], previousRaise=new float[2];
    private static AbstractClientPlayer handsOwner;
    private static final SolarFire.JetAim[] lastPoseAim=new SolarFire.JetAim[2];
    private record Firing(int until,int hands,SolarFire.JetAim left,SolarFire.JetAim right){
        SolarFire.JetAim aim(int slot){return slot==0?left:right;}
    }
    private static final Map<AbstractClientPlayer,Firing> FIRING=SunspotLifeState.newMap();

    static boolean flightArmBusy(AbstractClientPlayer p,String part,float pt){
        int slot="leftArm".equals(part)?0:"rightArm".equals(part)?1:-1;
        if(slot<0)return false;
        if((activeHands(p)&(1<<slot))!=0)return true;
        var pulses=PULSE.get(p);
        return pulses!=null && armWeight(pulses[slot],p,pt)>.001f;
    }

    private static int activeHands(AbstractClientPlayer p){
        var state=FIRING.get(p);
        return state!=null && state.until>=p.tickCount && state.until-p.tickCount<=3 ? state.hands&SolarFire.availableHands(p) : 0;
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static class Setup {
        @SubscribeEvent public static void setup(net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent event){
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(XGeneration.id("solar_fire"),55,Aim::new);
        }
    }

    private record Aim(AbstractClientPlayer owner) implements IAnimation {
        public boolean isActive(){return activeHands(owner)!=0;}
        public void setupAnim(float delta){}
        public Vec3f get3DTransform(String part,TransformType type,float delta,Vec3f base){
            int hand="leftArm".equals(part)?SolarFire.LEFT:"rightArm".equals(part)?SolarFire.RIGHT:0;
            if(type!=TransformType.ROTATION || (activeHands(owner)&hand)==0)return base;
            int slot=hand==SolarFire.LEFT?0:1;
            Vec3 direction=shownDirection(owner,slot,delta,FIRING.get(owner).aim(slot));
            return SunspotFlightPose.aimArm(owner,direction,delta);
        }
    }

    private static float armWeight(ArmPulse pulse,AbstractClientPlayer p,float pt){
        if(pulse==null || p.tickCount<pulse.tick)return 0;
        float t=Mth.clamp((p.tickCount-pulse.tick+pt-1f)/5f,0f,1f);
        return 1f-t*t*(3-2*t);
    }

    // Cache the displayed rotation, so reversing or firing during a transition
    // starts at the current wrist pose instead of replaying a preset wind-up.
    private static final Map<AbstractClientPlayer,ArmBlend[]> BLENDS=SunspotLifeState.newMap();
    private static final class ArmBlend {
        final Quaternionf from=new Quaternionf(),shown=new Quaternionf();
        int mode;
        float start=-100,last=-100,duration;

        void apply(ModelPart arm,int next,float time){
            Quaternionf target=new Quaternionf().rotationZYX(arm.zRot,arm.yRot,arm.xRot);
            if(time-last>6 || time<last-.01f){
                shown.set(target);
                start=-100;
                mode=next;
            }
            if(next!=mode){
                from.set(shown);
                start=time;
                duration=next==0?4.5f:3.5f;
                mode=next;
            }
            last=time;
            float t=Mth.clamp((time-start)/Math.max(1,duration),0,1);
            if(t>=1){shown.set(target);return;}
            shown.set(from).slerp(target,t*t*(3-2*t));
            Vector3f angles=shown.getEulerAnglesZYX(new Vector3f());
            arm.setRotation(angles.x,angles.y,angles.z);
        }
    }

    public static void applySprayPose(PlayerModel<?> model,LivingEntity entity){
        if(!(entity instanceof AbstractClientPlayer p) || WolverineHandRenderScope.active()
                || FirstPersonMode.isFirstPersonPass() || !SolarFire.enabled(p)
                || SolarCombatClient.actionActive(p))return;
        var pulses=PULSE.get(p);
        PalmThrust thrust=PalmThrustClient.current(p);
        ArmBlend[] blends=BLENDS.computeIfAbsent(p,k->new ArmBlend[]{new ArmBlend(),new ArmBlend()});
        float pt=Minecraft.getInstance().getFrameTime();
        for(int slot=0;slot<2;slot++){
            ArmPulse pulse=pulses==null?null:pulses[slot];
            float w=thrust.uses(slot)?1:armWeight(pulse,p,pt);
            var arm=slot==0?model.leftArm:model.rightArm;
            var sleeve=slot==0?model.leftSleeve:model.rightSleeve;
            int mode=0;
            if(absorbing(p)){
                mode=50;
                arm.setRotation(-.28f,0,slot==0?-1.92f:1.92f);
            }else if(w>.001f){
                Vec3 direction=thrust.uses(slot)?thrust.exhaust(p,slot,pt):shownDirection(p,slot,pt,pulse.aim);
                var aim=SunspotFlightPose.aimArm(p,direction,pt);
                if(thrust.uses(slot)){
                    mode=14+thrust.forward()*9+thrust.side()*3+thrust.vertical();
                    // Swing the arm without introducing a wrist roll at the vertical pole.
                    Vector3f axis=new Vector3f(0,1,0).rotateX(aim.getX()).rotateY(aim.getY());
                    Vector3f angles=new Quaternionf().rotationTo(0,1,0,axis.x,axis.y,axis.z)
                            .getEulerAnglesZYX(new Vector3f());
                    arm.setRotation(angles.x,angles.y,angles.z);
                }else{
                    arm.xRot=Mth.lerp(w,arm.xRot,aim.getX());
                    arm.yRot+=Mth.wrapDegrees((aim.getY()-arm.yRot)*Mth.RAD_TO_DEG)*Mth.DEG_TO_RAD*w;
                    arm.zRot*=1f-w;
                }
                if(Helper.isBendEnabled()){
                    IBendHelper.INSTANCE.bend(arm,0f,0f);
                    IBendHelper.INSTANCE.bend(sleeve,0f,0f);
                }
            }
            blends[slot].apply(arm,mode,p.tickCount+pt);
            sleeve.copyFrom(arm);
        }
    }

    static void sampleModelPalms(PoseStack pose,AbstractClientPlayer p,PlayerModel<?> model,float pt){
        var pulses=PULSE.get(p);
        PalmThrust thrust=PalmThrustClient.current(p);
        if((pulses==null && !thrust.active()) || !SolarFire.enabled(p))return;
        var marks=MODEL_PALMS.computeIfAbsent(p,k->new ModelPalm[2]);
        for(int slot=0;slot<2;slot++){
            if(!thrust.uses(slot) && (pulses==null || armWeight(pulses[slot],p,pt)<=.001f)){marks[slot]=null;continue;}
            var arm=slot==0?model.leftArm:model.rightArm;
            float x=(slot==0?1f:-1f)*("slim".equals(p.getModelName())?.5f:1f)/16f;
            pose.pushPose();
            try{
                arm.translateAndRotate(pose);
                var view=pose.last().pose().transformPosition(x,10f/16f,0,new Vector3f());
                var axis=pose.last().pose().transformDirection(new Vector3f(0,1,0)).normalize();
                marks[slot]=new ModelPalm(view,axis,p.tickCount,pt);
                if(pulses!=null && (activeHands(p)&(1<<slot))!=0 && armWeight(pulses[slot],p,pt)>.8f){
                    SunspotFlightQa.renderedFlyingSpray(p);
                }
            }finally{pose.popPose();}
        }
    }

    static Vec3 modelExhaust(AbstractClientPlayer p,int slot,Matrix4f inverse){
        var mark=MODEL_PALMS.get(p)[slot];
        var axis=inverse.transformDirection(new Vector3f(mark.axis)).normalize();
        return new Vec3(axis.x,axis.y,axis.z);
    }

    static Vec3 modelPalm(AbstractClientPlayer p,int slot,Matrix4f inverse,float pt,Vec3 eye){
        var marks=MODEL_PALMS.get(p);
        var mark=marks==null?null:marks[slot];
        if(mark==null || mark.tick!=p.tickCount || Math.abs(pt-mark.pt)>.004f)return null;
        var point=inverse.transformPosition(new Vector3f(mark.view));
        Vec3 hand=new Vec3(point.x,point.y,point.z);
        double dist=hand.distanceToSqr(eye);
        return dist<4?hand:null;
    }

    @SubscribeEvent public static void scroll(InputEvent.MouseScrollingEvent event){
        var mc=Minecraft.getInstance();
        if(mc.screen!=null || !SolarFire.enabled(mc.player))return;
        long window=mc.getWindow().getWindow();
        if(!tracking && mc.options.keyShift.isDown()){
            event.setCanceled(true);
            PalmThrustClient.consumedSneakScroll();
            long now=System.nanoTime();
            manualCueStartNs=now;
            manualSizeCue=false;
            float target=Mth.clamp((float)(manualTarget-event.getScrollDelta()*7.5),0f,90f);
            if(target!=manualTarget){
                manualFrom=manualAngle(now);
                manualStartNs=now;
                manualTarget=target;
            }
            splitChangedAt=Util.getMillis();
            return;
        }
        if(!InputConstants.isKeyDown(window,GLFW.GLFW_KEY_LEFT_CONTROL)
                && !InputConstants.isKeyDown(window,GLFW.GLFW_KEY_RIGHT_CONTROL))return;
        event.setCanceled(true);
        SolarFlightClient.consumedControlScroll();
        long now=System.nanoTime();
        updateFocus(now);
        focusFrom=focus;
        focusTarget=Mth.clamp((float)(focusTarget-event.getScrollDelta()*.1),0,1);
        focusStartNs=now;
        if(!tracking){
            manualCueStartNs=System.nanoTime();
            manualSizeCue=true;
        }
        focusChangedAt=Util.getMillis();
    }

    private static boolean splitPreview(){
        return !tracking && splitChangedAt>=0 && Util.getMillis()-splitChangedAt<1200;
    }

    private static void updateFocus(long now){
        if(focusStartNs==0)return;
        float t=Mth.clamp((now-focusStartNs)/95_000_000f,0f,1f);
        focus=Mth.lerp(1-(1-t)*(1-t)*(1-t),focusFrom,focusTarget);
        if(t>=1)focusStartNs=0;
    }

    static int focusByte(){return Math.round(focus*255);}

    static int held(Minecraft mc){
        return (mc.options.keyAttack.isDown()?SolarFire.LEFT:0) | (mc.options.keyUse.isDown()?SolarFire.RIGHT:0);
    }

    private static float manualAngle(long now) {
        if(manualStartNs==0)return manualTarget;
        double elapsed=Math.max(0,now-manualStartNs);
        // Analytic 45 ms response: samples do not advance state or depend on render FPS.
        // Ignore the imperceptible tail so the endpoint is exactly 0 or 90, never asymptotic.
        float delta=(float)((manualFrom-manualTarget)*Math.exp(-elapsed/45_000_000d));
        return Math.abs(delta)<.018f?manualTarget:manualTarget+delta;
    }

    static boolean hasAdjustedManualAim(){
        return !tracking && (manualTarget>.018f || manualAngle(System.nanoTime())>.018f);
    }

    private static float manualOffset(float width,float focalScale,float angle){
        float fx=width*focalScale;
        if(!Float.isFinite(fx) || fx<=1)fx=width*.5f;
        // Cap only the offscreen coordinates, never the angle of the actual ray.
        float limit=width+SolarAim.radius(focus)+SolarAim.EDGE;
        if(angle>=90f)return limit;
        return Math.min(limit,fx*(float)Math.tan(Math.toRadians(angle)));
    }

    private static int manualDisplayedHands(Minecraft mc) {
        int available=SolarFire.availableHands(mc.player);
        int active=planHands&available;
        // With neither button held, Sneak+scroll can still preview the available sides.
        return active!=0?active:splitPreview()?available:0;
    }

    private static ManualFrame buildManualFrame(Minecraft mc,float angle,int hands,float scale,long ns) {
        var w=mc.getWindow();
        int width=w.getGuiScaledWidth(),height=w.getGuiScaledHeight();
        float cx=(width-15)/2+7.5f,cy=(height-15)/2+7.5f;
        // A hand always keeps its own side of the same setting, regardless of which buttons are held.
        float x=manualOffset(width,scale,angle);
        return new ManualFrame(angle,hands,width,height,new Point(cx-x,cy),new Point(cx+x,cy),ns);
    }

    @SubscribeEvent public static void beginManualFrame(TickEvent.RenderTickEvent event){
        if(event.phase!=TickEvent.Phase.START)return;
        var mc=Minecraft.getInstance();
        long now=System.nanoTime();
        updateFocus(now);
        reticleFrameNs=now;
        manualFrame=tracking || !showFocus(mc.player)?null
                :buildManualFrame(mc,manualAngle(now),manualDisplayedHands(mc),focalScale,now);
    }

    /** The displayed ring is shared by the world, the first-person hand and the HUD. */
    private static Point manualRingNdc(int slot) {
        var frame=manualFrame;
        if(frame==null || frame.width<=0 || frame.height<=0)return null;
        Point center=frame.ring(slot);
        float x=2f*center.x/frame.width-1,y=1-2f*center.y/frame.height;
        return Float.isFinite(x) && Float.isFinite(y)?new Point(x,y):null;
    }

    private static float manualArmGuide(Point ring,int slot) {
        var frame=manualFrame;
        if(frame==null)return 0;
        // The whole ring may leave the image. Fade the extra wrist orientation only
        // after its edge is gone instead of snapping back while the arm is still visible.
        float outside=Math.min(1.65f,1+2*SolarManualReticles.extent(SolarAim.radius(focus),slot)/frame.width);
        float t=Mth.clamp((Math.abs(ring.x)-outside)/.35f,0,1);
        return 1-t*t*(3-2*t);
    }

    private static boolean validRingNdc(float x,float y) {
        return Float.isFinite(x) && Float.isFinite(y) && Math.abs(x)<=1.25f && Math.abs(y)<=1.25f;
    }

    /** Intersect the displayed circle's world ray with the shot-end depth plane. */
    static Vec3 manualRingInWorld(int slot,Matrix4f worldProjection,Matrix4f inverse,Vec3 depthReference) {
        if(tracking)return null;
        Point ring=manualRingNdc(slot);
        if(ring==null || !validRingNdc(ring.x,ring.y))return null;
        var z=worldProjection.transform(new Vector4f((float)depthReference.x,(float)depthReference.y,
                (float)depthReference.z,1));
        if(z.w<=.05f || !Float.isFinite(z.z+z.w))return null;
        var hit=inverse.transform(new Vector4f(ring.x,ring.y,z.z/z.w,1));
        if(Math.abs(hit.w)<1e-5f || !Float.isFinite(hit.x+hit.y+hit.z+hit.w))return null;
        return new Vec3(hit.x/hit.w,hit.y/hit.w,hit.z/hit.w);
    }

    private static float effectiveSplit(Minecraft mc,float angle){
        float offset=manualOffset(mc.getWindow().getGuiScaledWidth(),focalScale,angle);
        return Math.min(SolarAim.MAX_SPLIT,offset/(SolarAim.radius(focus)+SolarAim.EDGE));
    }

    private static SolarAim.Plan resolve(AbstractClientPlayer p,int hands,boolean dual,float split,float slope){
        var mc=Minecraft.getInstance();
        boolean fresh=mc.getCameraEntity()==p && frameOwner==p && frameLevel==mc.level
                && frameTime>0 && Util.getMillis()-frameTime<=250;
        int width=mc.getWindow().getGuiScaledWidth(),height=mc.getWindow().getGuiScaledHeight();
        return SolarAim.resolve(p,focus,tracking,dual,split,slope,hands,
                plan==null?-1:plan.left().target(),plan==null?-1:plan.right().target(),
                target->fresh && visibleInView(p,target,width,height));
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST) public static void captureView(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || mc.getCameraEntity()!=mc.player || !showFocus(mc.player))return;
        frameOwner=mc.player;
        frameLevel=mc.level;
        frameTime=Util.getMillis();
        worldToClip=new Matrix4f(event.getProjectionMatrix()).mul(event.getPoseStack().last().pose());
        cameraPosition=event.getCamera().getPosition();
        framePartial=event.getPartialTick();
        focalScale=event.getProjectionMatrix().m00()*.5f;
        // Calibrate this view's projection without taking a second angle sample.
        var frame=manualFrame;
        if(!tracking && frame!=null)manualFrame=buildManualFrame(mc,frame.angle,frame.hands,focalScale,frame.ns);
    }

    private static Point project(Vec3 point,int width,int height){
        if(worldToClip==null || cameraPosition==null)return null;
        Vec3 v=point.subtract(cameraPosition);
        var clip=worldToClip.transform(new Vector4f((float)v.x,(float)v.y,(float)v.z,1));
        if(clip.w<=.001f)return null;
        return new Point((clip.x/clip.w*.5f+.5f)*width,(.5f-clip.y/clip.w*.5f)*height);
    }

    private static boolean visibleInView(AbstractClientPlayer p,LivingEntity target,int width,int height){
        Vec3 anchor=SolarAim.point(target,framePartial);
        Point point=project(anchor,width,height);
        if(point==null || !Float.isFinite(point.x) || !Float.isFinite(point.y)
                || point.x<0 || point.y<0 || point.x>=width || point.y>=height)return false;
        // A rear camera can see a different path around a corner than the firing player.
        // Keep the player-eye ray in SolarAim and require the same point visible to the camera.
        if(cameraPosition.distanceToSqr(p.getEyePosition(framePartial))<.01)return true;
        var hit=p.level().clip(new net.minecraft.world.level.ClipContext(cameraPosition,anchor,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        return hit.getType()==net.minecraft.world.phys.HitResult.Type.MISS;
    }

    @SubscribeEvent public static void attack(InputEvent.InteractionKeyMappingTriggered event){
        var mc=Minecraft.getInstance();
        int hand=event.isAttack()?SolarFire.LEFT:event.isUseItem()?SolarFire.RIGHT:0;
        int available=SolarFire.availableHands(mc.player);
        if((available&hand)==0 || mc.player.isUsingItem())return;
        int buttons=(held(mc)|hand)&available;
        float angle=manualAngle(System.nanoTime());
        float split=effectiveSplit(mc,angle);
        boolean dual=tracking||buttons==SolarFire.BOTH;
        if((event.isAttack() && mc.hitResult instanceof EntityHitResult)
                || (resolve(mc.player,buttons,dual,split,angle/90f).allowed()&hand)!=0){
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
        if(event.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        int available=SolarFire.availableHands(p);
        if(mc.screen!=null || (!mc.isWindowActive() && !SunspotFlightQa.driving(p)) || mc.isPaused() || available==0 || p.isUsingItem() || absorbing(p)){
            FIRING.remove(p);
            plan=null;
            clearLocks();
            SolarCamera.sprayTick(p,false);
            updateFirstPersonPose(p,0);
            return;
        }
        updateFocus(System.nanoTime());
        planHands=held(mc)&available;
        planDual=tracking||planHands==SolarFire.BOTH;
        float angle=manualAngle(System.nanoTime());
        planSplit=effectiveSplit(mc,angle);
        planSlope=angle/90f;
        plan=resolve(p,planHands,planDual,planSplit,planSlope);
        updateLocks(p,plan);
        int eligible=planHands&plan.allowed();
        if(eligible!=0)SolarFire.send(focus,tracking?eligible:planHands,planDual,planSplit,planSlope,plan);
        int emitting=SolarFire.affordableHands(eligible,energy);
        SolarCamera.sprayTick(p,emitting!=0);
        if(emitting!=0){
            emit(p,focus,emitting,SolarFire.jet(plan.left(),tracking,planSlope),
                    SolarFire.jet(plan.right(),tracking,planSlope));
        }else FIRING.remove(p);
        updateFirstPersonPose(p,emitting);
    }

    private static void updateFirstPersonPose(AbstractClientPlayer player,int hands){
        if(handsOwner!=player){
            handsOwner=player;
            java.util.Arrays.fill(push,0f);
            java.util.Arrays.fill(previousPush,0f);
            java.util.Arrays.fill(raise,0f);
            java.util.Arrays.fill(previousRaise,0f);
            java.util.Arrays.fill(lastPoseAim,null);
            java.util.Arrays.fill(PALMS,null);
        }
        var active=FIRING.get(player);
        PalmThrust thrust=player==null?PalmThrust.OFF:PalmThrustClient.current(player);
        for(int i=0;i<raise.length;i++){
            previousPush[i]=push[i];
            push[i]=Mth.clamp(push[i]+(thrust.uses(i)?.30f:-.24f),0,1);
            boolean firing=(hands&(1<<i))!=0 && active!=null;
            if(firing)lastPoseAim[i]=active.aim(i);
            previousRaise[i]=raise[i];
            raise[i]=Mth.clamp(raise[i]+(firing?.50f:-.34f),0f,1f);
            if(raise[i]==0 && previousRaise[i]==0)lastPoseAim[i]=null;
        }
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void firstPersonHand(RenderHandEvent event){
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || p!=handsOwner || p.isInvisible() || p.isUsingItem() || !event.getItemStack().isEmpty()
                || !SolarFire.enabled(p))return;
        HumanoidArm arm=event.getHand()==InteractionHand.MAIN_HAND?p.getMainArm():p.getMainArm().getOpposite();
        int i=arm==HumanoidArm.LEFT?0:1;
        float w=Mth.lerp(event.getPartialTick(),previousRaise[i],raise[i]);
        float drive=Mth.lerp(event.getPartialTick(),previousPush[i],push[i]);
        if(w<=.001f && drive<=.001f)return;
        w=w*w*(3f-2f*w);
        drive=drive*drive*(3f-2f*drive)*(1-w);
        int side=arm==HumanoidArm.RIGHT?1:-1;
        var pose=event.getPoseStack();
        var renderer=(VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
        event.setCanceled(true);
        pose.pushPose();
        try{
            // The vanilla renderer normally omits an empty offhand. Draw either physical arm
            // through the same skin/light path, mirrored upward and forward from its wrist.
            float pt=event.getPartialTick();
            Vec3 view=p.getViewVector(pt),right=SolarAim.screenRight(p.getViewYRot(pt));
            pose.translate(side*.09f*drive,-.12f*drive,.07f*drive);
            pose.mulPose(Axis.ZP.rotationDegrees(side*11f*drive));
            Vec3 direction=lastPoseAim[i]==null?view:shownDirection(p,i,pt,lastPoseAim[i]);
            double dx=direction.dot(right),dz=direction.dot(view),dy=direction.dot(right.cross(view));
            float yaw=(float)Math.toDegrees(Math.atan2(dx,dz));
            float pitch=(float)Math.toDegrees(Math.atan2(dy,Math.hypot(dx,dz)));
            pose.translate((-side*.19f+.17f*(float)dx)*w,(.29f+.22f*(float)dy)*w,-.22f*w);
            pose.translate(side*.64f,-.60f,-.76f);
            pose.mulPose(Axis.YP.rotationDegrees(-yaw*w));
            pose.mulPose(Axis.XP.rotationDegrees((pitch-18f)*w));
            pose.mulPose(Axis.YP.rotationDegrees(side*12f*w));
            pose.translate(-side*.64f,.60f,.76f);
            palmScope=i;
            palmWeight=w;
            renderer.xgeneration$renderPlayerArm(pose,event.getMultiBufferSource(),event.getPackedLight(),
                    event.getEquipProgress(),0,arm);
        }finally{
            palmScope=-1;
            pose.popPose();
        }
    }

    // The first-person item pass has its own projection and runs after the world.
    // Cache per-hand screen coordinates, not a stale world-space wrist position.
    public static void capturePalm(PoseStack pose,AbstractClientPlayer owner,ModelPart part,boolean right){
        int slot=right?1:0;
        if(palmScope!=slot || owner!=handsOwner)return;
        float x=(right?-1f:1f)*("slim".equals(owner.getModelName())?.5f:1f)/16f;
        if(palmWeight>.001f)alignMeshToRing(pose,owner,part,slot,x);
        pose.pushPose();
        try{
            part.translateAndRotate(pose);
            var point=new Vector4f(x,10f/16f,0,1);
            pose.last().pose().transform(point);
            RenderSystem.getModelViewMatrix().transform(point);
            RenderSystem.getProjectionMatrix().transform(point);
            if(point.w>.001f && Float.isFinite(point.x) && Float.isFinite(point.y)){
                PALMS[slot]=new PalmMark(owner,point.x/point.w,point.y/point.w,owner.tickCount,Util.getMillis());
            }
        }finally{
            pose.popPose();
        }
    }

    private static void alignMeshToRing(PoseStack pose,AbstractClientPlayer owner,ModelPart arm,int slot,float x){
        var aim=lastPoseAim[slot];
        if(aim==null)return;
        boolean manual=!tracking && aim.manualSlope()>=0;
        float rx,ry;
        float guide=1;
        if(manual){
            Point ring=manualRingNdc(slot);
            if(ring==null)return;
            guide=manualArmGuide(ring,slot);
            if(guide<=0)return;
            rx=ring.x;ry=ring.y;
        }else{
            if(!tracking || aim.target()<0 || worldToClip==null || cameraPosition==null)return;
            Vec3 target=shownTarget(owner,slot,aim.target(),framePartial);
            if(target==null)return;
            Vec3 relative=target.subtract(cameraPosition);
            var ring=worldToClip.transform(new Vector4f((float)relative.x,(float)relative.y,(float)relative.z,1));
            if(ring.w<=.001f)return;
            rx=ring.x/ring.w;ry=ring.y/ring.w;
            if(!validRingNdc(rx,ry))return;
        }

        Matrix4f mv=RenderSystem.getModelViewMatrix(), projection=RenderSystem.getProjectionMatrix();
        var matrix=new Matrix4f(mv);
        pose.pushPose();
        try{
            arm.translateAndRotate(pose);
            matrix.mul(pose.last().pose());
        }finally{pose.popPose();}
        var elbow=matrix.transformPosition(x,2f/16f,0,new Vector3f());
        var palm=matrix.transformPosition(x,10f/16f,0,new Vector3f());
        // Projective lines through the visible elbow and this virtual point also
        // pass through the HUD circle, even though the hand uses another FOV.
        var z=projection.transform(new Vector4f(0,0,-5,1));
        var virtual=new Matrix4f(projection).invert().transform(new Vector4f(rx,ry,z.z/z.w,1));
        if(Math.abs(virtual.w)<1e-5f)return;
        var before=new Vector3f(palm).sub(elbow);
        var desired=new Vector3f(virtual.x/virtual.w,virtual.y/virtual.w,virtual.z/virtual.w).sub(elbow);
        if(before.lengthSquared()<1e-5f || desired.lengthSquared()<1e-5f)return;
        before.normalize();desired.normalize();
        float theta=(float)Math.acos(Mth.clamp(before.dot(desired),-1f,1f));
        if(!Float.isFinite(theta) || theta<.003f)return;
        var q=new Quaternionf().rotationTo(before,desired);
        q=new Quaternionf().slerp(q,(manual?guide:Math.min(1f,1.25f/theta))*palmWeight);
        var cameraCorrection=new Matrix4f().translate(elbow).rotate(q).translate(-elbow.x,-elbow.y,-elbow.z);
        var correction=new Matrix4f(mv).invert().mul(cameraCorrection).mul(mv);
        pose.last().pose().set(new Matrix4f(correction).mul(pose.last().pose()));
        pose.last().normal().set(new Matrix3f(correction).mul(pose.last().normal()));
    }

    static Vec3 worldPalm(AbstractClientPlayer owner,int slot,Matrix4f worldProjection,Matrix4f inverse,
                          Vec3 nominal,int emissionTick){
        PalmMark mark=PALMS[slot];
        if(mark==null || mark.owner!=owner || mark.tick<emissionTick-2 || Util.getMillis()-mark.time>750)return null;
        var depth=worldProjection.transform(new Vector4f((float)nominal.x,(float)nominal.y,(float)nominal.z,1));
        if(depth.w<=.05f)return null;
        var point=inverse.transform(new Vector4f(mark.x,mark.y,depth.z/depth.w,1));
        if(Math.abs(point.w)<1e-5f || !Float.isFinite(point.x+point.y+point.z+point.w))return null;
        Vec3 palm=new Vec3(point.x/point.w,point.y/point.w,point.z/point.w);
        return palm.lengthSqr()<=4?palm:null;
    }

    static int currentEnergy(){return energy;}
    static boolean canStartBoost(){return energy>0;}

    public static MasteryPanel.Progress progress(net.minecraft.client.player.LocalPlayer player){
        if(energy<0 || player==null || player!=modeHudOwner
                || !SuperpowerUtil.hasSuperpower(player,XGeneration.id("sunspot")))return null;
        int level=SolarFire.sparkingUnlocked(trainingHits,trainingKills)?3:
                SolarFire.mastered(trainingHits,trainingKills)?2:1;
        int hitGoal=level>=2?SolarFire.SPARKING_HIT_GOAL:SolarFire.HIT_GOAL;
        int killGoal=level>=2?SolarFire.SPARKING_KILL_GOAL:SolarFire.KILL_GOAL;
        String key="gui.xgeneration.sunspot.";
        var goal=level==3?Component.translatable(key+"complete"):
                Component.translatable(key+(level==2?"unlock_three":"unlock"),hitGoal,killGoal);
        return new MasteryPanel.Progress(level,3,List.of(
                MasteryPanel.Meter.count(key+"hits",Mth.clamp(trainingHits,0,hitGoal),hitGoal),
                MasteryPanel.Meter.count(key+"kills",Mth.clamp(trainingKills,0,killGoal),killGoal)),
                List.of(Component.translatable(key+"progress",level),goal));
    }

    static void syncEnergy(int value,boolean mode,int hits,int kills){
        modeHudOwner=value>=0?Minecraft.getInstance().player:null;
        lastModeGlyph=null;
        trainingHits=hits;
        trainingKills=kills;
        SolarFlightClient.energyChanged(value);
        energy=value;
        if(mode!=tracking){
            clearLocks();
            java.util.Arrays.fill(RING_GHOSTS,null);
            plan=null;
            splitChangedAt=-1;
            manualFrom=manualTarget;
            manualStartNs=0;
            manualCueStartNs=0;
            manualSizeCue=false;
            manualFrame=null;
            clearFirstManualRings();
            clearThirdManualRings();
            focusChangedAt=mode?Util.getMillis():-1;
        }
        tracking=mode;
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event){
        energy=-1;
        modeHudOwner=null;
        lastModeGlyph=null;
        focusChangedAt=-1;
        lastReticleFrame=-1;
        reticleMix=0;
        tracking=false;
        trainingHits=trainingKills=0;
        manualFrom=manualTarget=0;
        manualStartNs=0;
        manualCueStartNs=0;
        manualSizeCue=false;
        manualFrame=null;
        splitChangedAt=-1;
        plan=null;
        worldToClip=null;
        cameraPosition=null;
        frameOwner=null;
        frameLevel=null;
        focalScale=0;
        frameTime=0;
        clearLocks();
        FIRING.clear();
        JET_LOOPS.clear();
        PULSE.clear();MODEL_PALMS.clear();BLENDS.clear();SUN.clear();SPARK_VISUALS.clear();
        java.util.Arrays.fill(RING_GHOSTS,null);
        java.util.Arrays.fill(THIRD_RINGS,null);
        clearFirstManualRings();
        clearThirdManualRings();
        updateFirstPersonPose(null,0);
    }

    private static boolean defaultManual(ManualFrame frame){
        return frame.angle<=.018f && manualTarget==0;
    }

    private static boolean nonDefaultManual(ManualFrame frame){
        return frame.angle>.018f && manualTarget>0;
    }

    private static float rightCueOpacity(ManualFrame frame){
        if(manualCueStartNs==0 || (!manualSizeCue && !nonDefaultManual(frame)))return 0;
        long elapsed=Math.max(0,frame.ns-manualCueStartNs);
        // Wheel adjustments briefly brighten the persistent guide.
        final long hold=200_000_000L,release=600_000_000L;
        if(elapsed<=hold)return 1;
        if(elapsed>=hold+release)return 0;
        float t=(elapsed-hold)/(float)release;
        return 1-t*t*(3-2*t);
    }

    private static ManualRing rightShotRing(ManualFade state,ManualFrame frame,Point shot){
        if(shot!=null && defaultManual(frame))return state.immediate(shot,frame.ns);
        // Passing no new point on release freezes the last firing location and fades only the HUD.
        return state.update(1,shot,frame.ns);
    }

    private static ManualRing rightAt(Point point,float opacity){
        return point==null || opacity<=.0025f?null:new ManualRing(point,opacity);
    }

    private static void clearFirstManualRings(){
        MANUAL_FIRST_RIGHT.clear();
        MANUAL_FIRST_TARGET.clear();
    }

    private static void clearThirdManualRings(){
        MANUAL_THIRD_RIGHT.clear();
        MANUAL_THIRD_TARGET.clear();
    }

    private static boolean manualRightHasTarget(AbstractClientPlayer player){
        return (SolarFire.availableHands(player)&SolarFire.RIGHT)!=0
                && plan!=null && plan.manualRightHit();
    }

    private static ManualRing strongerRing(ManualRing shot,ManualRing preview){
        return shot==null || (preview!=null && preview.opacity>shot.opacity)?preview:shot;
    }

    private static void drawManualRing(Matrix4f matrix,ManualRing ring,float radius,int slot,ManualFrame frame){
        if(ring==null)return;
        Point p=ring.point;
        float extent=SolarManualReticles.extent(radius,slot);
        if(p.x+extent<0 || p.x-extent>frame.width || p.y+extent<0 || p.y-extent>frame.height)return;
        SolarManualReticles.draw(matrix,p.x,p.y,radius,ring.opacity,slot,frame.ns);
    }

    private static void drawManualOverlay(net.minecraft.client.gui.GuiGraphics gui,ManualFrame frame,
                                          ManualRing left,ManualRing right){
        if(left==null && (right==null || right.point.x<0 || right.point.x>frame.width
                || right.point.y<0 || right.point.y>frame.height)){
            right=new ManualRing(crosshairCenter(frame.width,frame.height),IDLE_RING);
        }
        if(left!=null && right!=null && left.point.x==right.point.x && left.point.y==right.point.y)
            left=null; // Identical centers keep only the upper, right-hand marker.
        gui.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try{
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            var matrix=gui.pose().last().pose();
            float radius=SolarAim.radius(focus);
            drawManualRing(matrix,left,radius,0,frame);
            drawManualRing(matrix,right,radius,1,frame);
        }finally{
            RenderSystem.setShaderColor(1f,1f,1f,1f);
            RenderSystem.disableBlend();
        }
    }

    private static void drawFirstPersonManual(RenderGuiOverlayEvent.Pre event){
        var frame=manualFrame;
        if(frame==null){clearFirstManualRings();return;}
        var player=Minecraft.getInstance().player;
        int active=activeHands(player);
        boolean leftActive=(active&SolarFire.LEFT)!=0,rightFiring=(active&SolarFire.RIGHT)!=0;
        ManualRing left=leftActive?new ManualRing(frame.left,1):null;
        var rightShot=rightShotRing(MANUAL_FIRST_RIGHT,frame,rightFiring?frame.right:null);
        ManualRing preview=rightFiring?null:rightAt(frame.right,Math.max(active==0?IDLE_RING:0,rightCueOpacity(frame)));
        ManualRing target=MANUAL_FIRST_TARGET.update(1,
                active==0 && manualRightHasTarget(player)?frame.right:null,frame.ns);
        // The idle target layer (including its fading copy) cannot cover a real firing marker.
        if(active!=0)target=null;
        drawManualOverlay(event.getGuiGraphics(),frame,left,strongerRing(rightShot,strongerRing(preview,target)));
    }

    private static void drawThirdPersonManual(RenderGuiOverlayEvent.Post event,AbstractClientPlayer p,int hands){
        var frame=manualFrame;
        if(frame==null){clearThirdManualRings();return;}
        var fire=FIRING.get(p);
        boolean rightActive=(hands&SolarFire.RIGHT)!=0;
        Point left=(hands&SolarFire.LEFT)!=0 && fire!=null?manualWorldRing(p,fire.aim(0),0,frame):null;
        Point right=rightActive && fire!=null?manualWorldRing(p,fire.aim(1),1,frame):null;
        var rightShot=rightShotRing(MANUAL_THIRD_RIGHT,frame,right);
        boolean hasTarget=hands==0 && manualRightHasTarget(p);
        float previewOpacity=rightActive?0:Math.max(hands==0?IDLE_RING:0,rightCueOpacity(frame));
        Point projected=right;
        if(projected==null && (hasTarget || previewOpacity>.0025f)){
            Vec3 guide=SolarAim.manual(p.getViewVector(framePartial),p.getViewYRot(framePartial),1,frame.angle/90f);
            projected=manualWorldRing(p,guide,frame);
        }
        ManualRing preview=rightAt(projected,previewOpacity);
        ManualRing target=MANUAL_THIRD_TARGET.update(1,hasTarget?projected:null,frame.ns);
        if(hands!=0)target=null;
        var visibleRight=strongerRing(rightShot,strongerRing(preview,target));
        drawManualOverlay(event.getGuiGraphics(),frame,left==null?null:new ManualRing(left,1),visibleRight);
        if(left!=null || visibleRight!=null)SunspotSprayQa.sawRing(p,hands!=0);
    }

    private static Point manualWorldRing(AbstractClientPlayer p,SolarFire.JetAim beam,int slot,ManualFrame frame) {
        return beam==null?null:manualWorldRing(p,shownDirection(p,slot,framePartial,beam),frame);
    }

    private static Point manualWorldRing(AbstractClientPlayer p,Vec3 dir,ManualFrame frame) {
        // A third-person ring marks the existing world target or unobstructed ray.
        Vec3 eye=p.getEyePosition(framePartial);
        double range=SolarFire.range(focus);
        var hit=p.level().clip(new net.minecraft.world.level.ClipContext(eye,eye.add(dir.scale(range)),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,p));
        Vec3 anchor=hit.getType()==net.minecraft.world.phys.HitResult.Type.MISS
                ?eye.add(dir.scale(range*.55)):hit.getLocation();
        Point point=project(anchor,frame.width,frame.height);
        return point!=null && Float.isFinite(point.x+point.y)?point:null;
    }

    private static int preferredRingSlot(int firing,int available){
        if((firing&SolarFire.RIGHT)!=0)return 1;
        if((firing&SolarFire.LEFT)!=0)return 0;
        return (available&SolarFire.RIGHT)!=0?1:0;
    }

    private static int trackingRingStyle(int slot,int id,int active,int available){
        // A red/gold preview means this unique visible target can accept both beams.
        // Once a player commits input, the actual hand/share mask determines the style again.
        if(slot==0 && id>=0 && active==0 && planHands==0 && available==SolarFire.BOTH && energy>=2
                && plan!=null && plan.shareableTarget()==id)return 1;
        return slot;
    }

    private static int trackedMarkerTarget(Firing fire,int hands,int slot){
        var beam=fire!=null && (hands&(1<<slot))!=0?fire.aim(slot):null;
        return beam!=null?beam.target():plan!=null?plan.ray(slot).target():-1;
    }

    @SubscribeEvent public static void focusRing(RenderGuiOverlayEvent.Pre event){
        if(event.getOverlay()!=VanillaGuiOverlay.CROSSHAIR.type() || event.isCanceled())return;
        var mc=Minecraft.getInstance();
        boolean visible=showFocus(mc.player) && mc.getCameraEntity()==mc.player && mc.screen==null && !mc.options.hideGui;
        if(visible)event.setCanceled(true);
        if(!visible || !mc.options.getCameraType().isFirstPerson()){
            lastReticleFrame=-1;
            reticleMix=0;
            java.util.Arrays.fill(RING_GHOSTS,null);
            clearFirstManualRings();
            return;
        }
        if(!tracking){drawFirstPersonManual(event);return;}
        long now=Util.getMillis();
        boolean shared=plan!=null && plan.shared();
        int active=activeHands(mc.player),available=SolarFire.availableHands(mc.player);
        int preferred=preferredRingSlot(active,available);
        long ns=reticleFrameNs;
        boolean dual=plan!=null && !shared && plan.left().target()>=0 && plan.right().target()>=0;
        boolean onTarget=plan!=null && plan.locked();
        float dt=lastReticleFrame<0?0:Math.min(32,now-lastReticleFrame)/160f;
        lastReticleFrame=now;
        reticleMix=Mth.clamp(reticleMix+(onTarget?dt:-dt),0f,1f);
        float mix=reticleMix*reticleMix*(3f-2f*reticleMix);
        long elapsed=focusChangedAt<0?1050:now-focusChangedAt;
        float preview=Mth.clamp((1050-elapsed)/240f,IDLE_RING,1f);
        boolean fading=java.util.Arrays.stream(RING_GHOSTS).anyMatch(g->g!=null&&now-g.seen<160);
        float opacity=dual?1f:mix+(1f-mix)*preview;
        // Vanilla blits a 15x15 icon at integer (size - 15) / 2. Match its pixel center.
        int x=(event.getWindow().getGuiScaledWidth()-15)/2;
        int y=(event.getWindow().getGuiScaledHeight()-15)/2;
        var g=event.getGuiGraphics();
        g.flush();
        var matrix=g.pose().last().pose();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try{
            if(opacity>0 || fading){
                RenderSystem.setShader(GameRenderer::getPositionColorShader);
                float cx=x+7.5f,cy=y+7.5f;
                float radius=SolarAim.radius(focus);
                int width=event.getWindow().getGuiScaledWidth(),height=event.getWindow().getGuiScaledHeight();
                {
                    boolean didDraw=false;
                    for(int slot=0;slot<2;slot++){
                        if(shared && slot!=preferred){RING_GHOSTS[slot]=null;continue;}
                        Point point=ringPosition(slot,width,height);
                        if(point!=null){
                            int style=trackingRingStyle(slot,plan.ray(slot).target(),active,available);
                            RING_GHOSTS[slot]=new RingGhost(point,now,opacity,style);
                            if(opacity>0)drawRing(matrix,point,radius,opacity,style,ns);
                            didDraw=true;
                        }else{
                            RingGhost last=RING_GHOSTS[slot];
                            if(last!=null && now-last.seen<160){
                                float t=Mth.clamp((now-last.seen)/160f,0,1);
                                float alpha=last.opacity*(1-t*t*(3-2*t));
                                if(alpha>0)drawRing(matrix,last.point,radius,alpha,last.style,ns);
                                didDraw=true;
                            }else RING_GHOSTS[slot]=null;
                        }
                    }
                    if(!didDraw)drawRing(matrix,new Point(cx,cy),radius,preview,preferred,ns);
                }
            }
        }finally{
            RenderSystem.setShaderColor(1f,1f,1f,1f);
            RenderSystem.disableBlend();
        }
    }

    // The spray marker belongs to the target, not to the punch or the hand.
    // Third person has no vanilla crosshair pass; draw its markers after the hotbar.
    private static final RingGhost[] THIRD_RINGS=new RingGhost[2];

    @SubscribeEvent public static void thirdPersonSprayRings(RenderGuiOverlayEvent.Post event){
        if(event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
        var mc=Minecraft.getInstance();
        var p=mc.player;
        if(p==null || mc.getCameraEntity()!=p || mc.screen!=null || mc.options.hideGui
                || mc.options.getCameraType().isFirstPerson() || !showFocus(p)
               ){
            java.util.Arrays.fill(THIRD_RINGS,null);
            clearThirdManualRings();
            return;
        }
        long now=Util.getMillis();
        if(frameTime<=0 || now-frameTime>120)return;
        var fire=FIRING.get(p);
        int hands=activeHands(p);
        if(!tracking){drawThirdPersonManual(event,p,hands);return;}
        final int width=event.getWindow().getGuiScaledWidth(),height=event.getWindow().getGuiScaledHeight();
        final float radius=SolarAim.radius(focus);
        final Point[] points=new Point[2];
        final float[] opacity=new float[2];
        final int[] style={0,1};
        int available=SolarFire.availableHands(p);
        int leftId=trackedMarkerTarget(fire,hands,0),rightId=trackedMarkerTarget(fire,hands,1);
        boolean sharedLock=leftId>=0 && leftId==rightId;
        long ns=reticleFrameNs;
        for(int slot=0;slot<2;slot++){
            if(sharedLock && slot!=preferredRingSlot(hands,available)){THIRD_RINGS[slot]=null;continue;}
            int id=slot==0?leftId:rightId;
            Vec3 anchor=id>=0?shownTarget(p,slot,id,framePartial):null;
            if(anchor!=null){
                Point point=project(anchor,width,height);
                if(point==null || !Float.isFinite(point.x+point.y)){THIRD_RINGS[slot]=null;continue;}
                // Different targets keep both outlines, even when their projected centers are close.
                points[slot]=point;opacity[slot]=1;
                style[slot]=trackingRingStyle(slot,id,hands,available);
                THIRD_RINGS[slot]=new RingGhost(point,now,1,style[slot]);
            }else{
                RingGhost old=THIRD_RINGS[slot];
                if(old!=null && now-old.seen<160){
                    float t=(now-old.seen)/160f;
                    points[slot]=old.point;opacity[slot]=1-t*t*(3-2*t);style[slot]=old.style;
                }else THIRD_RINGS[slot]=null;
            }
        }
        if(points[0]==null && points[1]==null){
            int slot=preferredRingSlot(hands,available);
            points[slot]=crosshairCenter(width,height);
            opacity[slot]=IDLE_RING;
        }
        var gui=event.getGuiGraphics();
        gui.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        try{
            var matrix=gui.pose().last().pose();
            for(int slot=0;slot<2;slot++)if(points[slot]!=null)drawRing(matrix,points[slot],radius,opacity[slot],style[slot],ns);
            SunspotSprayQa.sawRing(p,hands!=0);
        }finally{
            RenderSystem.setShaderColor(1f,1f,1f,1f);
            RenderSystem.disableBlend();
        }
    }

    private static Point ringPosition(int slot,int width,int height){
        var mc=Minecraft.getInstance();
        if(tracking && plan!=null && mc.level!=null && plan.ray(slot).target()>=0
                && mc.level.getEntity(plan.ray(slot).target()) instanceof LivingEntity target){
            Vec3 shown=shownTarget(mc.player,slot,target.getId(),framePartial);
            Point point=shown==null?null:project(shown,width,height);
            if(point!=null && (plan.shared() || (point.x<width*.5f)==(slot==0))){
                float edge=SolarAim.radius(focus)+SolarAim.EDGE;
                return new Point(Mth.clamp(point.x,edge,width-edge),Mth.clamp(point.y,edge,height-edge));
            }
        }
        return null;
    }

    private static void drawRing(Matrix4f matrix,Point point,float radius,float opacity,int slot,long ns){
        SolarManualReticles.draw(matrix,point.x,point.y,radius,opacity,slot,ns);
    }

    @SubscribeEvent public static void energyBar(RenderGuiOverlayEvent.Post event){
        if(event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
        lastModeGlyph=null;
        if(energy<0)return;
        var mc=Minecraft.getInstance();
        if(mc.player==null || !mc.player.isAlive() || mc.player.isSpectator() || mc.options.hideGui || mc.screen!=null)return;
        var pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        if(pos==AbilityBarRenderer.Position.HIDDEN)return;
        int width=event.getWindow().getGuiScaledWidth(),height=event.getWindow().getGuiScaledHeight();
        boolean left=pos==AbilityBarRenderer.Position.TOP_LEFT || pos==AbilityBarRenderer.Position.BOTTOM_LEFT;
        boolean top=pos==AbilityBarRenderer.Position.TOP_LEFT || pos==AbilityBarRenderer.Position.TOP_RIGHT;
        // Same dimensions, gold edge and bottom-up fill as Wolverine's recovery meter.
        // Offset one rail inward when Wolverine is equipped as well.
        boolean shares=dev.xgeneration.deadpool.Deadpool.usesLimbRecovery(mc.player);
        int x=left?27:width-33,y=top?29:height-137,w=5,h=110;
        if(shares)x+=left?9:-9;
        ModeGlyph glyph=modeGlyphVisible(mc)?modeGlyphLayout(width,height,x,y,w,h,left,top,shares):null;
        if(glyph!=null && railOverlaps(glyph,x,y,w,h)){
            // Reserve the aligned glyph's space, keeping the energy rail's old bottom and width.
            int nextTop=glyph.y()+glyph.size()+2;
            h-=nextTop-y;
            y=nextTop;
        }
        var g=event.getGuiGraphics();
        float pt=event.getPartialTick();
        float spark=sparkAura(mc.player,pt), danger=dangerAura(mc.player,pt);
        float warning=danger>0f?.46f+.54f*dangerPulse(mc.player,pt):0f;
        int rim=sparkingColor(sparkingColor(0xd5786247,0xebffbf45,spark),0xffec3029,warning);
        int backing=sparkingColor(0xd32d251d,0xe2451b1c,danger*.60f);
        g.fill(x-1,y-1,x+w+1,y+h+1,rim);
        g.fill(x,y,x+w,y+h,backing);
        int filled=(h*energy+SolarFire.ENERGY_CAP-1)/SolarFire.ENERGY_CAP;
        if(filled>0){
            int surface=y+h-filled;
            boolean firing=activeHands(mc.player)!=0;
            int topColor=sparkingColor(sparkingColor(firing?0xffffbd53:0xffffe092,0xfffff6d4,spark),0xffff3b35,warning);
            int bottomColor=sparkingColor(sparkingColor(0xffac6421,0xffdf8f20,spark),0xff9c101b,warning);
            int surfaceColor=sparkingColor(sparkingColor(0xffffe9ab,0xffffffe7,spark),0xffff8370,warning);
            g.fillGradient(x,surface,x+w,y+h,topColor,bottomColor);
            g.fill(x,surface,x+w,surface+1,surfaceColor);
        }
        if(glyph!=null){
            g.blit(glyph.tracking()?MODE_TRACKING:MODE_MANUAL,glyph.x(),glyph.y(),glyph.size(),glyph.size(),0,0,
                    MODE_GLYPH_TEXTURE,MODE_GLYPH_TEXTURE,MODE_GLYPH_TEXTURE,MODE_GLYPH_TEXTURE);
            lastModeGlyph=glyph;
        }
    }

    private static boolean modeGlyphVisible(Minecraft mc){
        return energy>=0 && mc.player!=null && mc.player==modeHudOwner
                && mc.player.isAlive() && !mc.player.isSpectator()
                && !mc.options.hideGui && mc.screen==null
                && PalladiumConfig.Client.ABILITY_BAR_POSITION.get()!=AbilityBarRenderer.Position.HIDDEN
                && AbilityBarRenderer.getSelectedList()!=null
                && !(mc.options.renderDebug && (PalladiumConfig.Client.ABILITY_BAR_POSITION.get()==AbilityBarRenderer.Position.TOP_LEFT
                    || PalladiumConfig.Client.ABILITY_BAR_POSITION.get()==AbilityBarRenderer.Position.TOP_RIGHT))
                && SolarFire.mastered(trainingHits,trainingKills)
                && SuperpowerUtil.hasSuperpower(mc.player,XGeneration.id("sunspot"));
    }

    static ModeGlyph lastModeGlyph(){
        return modeGlyphVisible(Minecraft.getInstance()) && lastModeGlyph!=null
                && lastModeGlyph.tracking()==tracking?lastModeGlyph:null;
    }

    private static ModeGlyph modeGlyphLayout(int width,int height,int railX,int railY,int railWidth,int railHeight,
                                             boolean left,boolean top,boolean shares){
        int size=MODE_GLYPH_SIZE;
        var list=AbilityBarRenderer.getSelectedList();
        if(list==null || width<size+2 || height<size+2)return null;
        boolean compact=list.simple && AbilityBarRenderer.getAbilityLists().size()<=1;
        var abilities=list.getDisplayedAbilities();
        int first=0,limit=Math.min(abilities.length,compact?1:5);
        while(first<limit && abilities[first]==null)first++;
        if(first==limit)return null;

        // Palladium 4.5.x draws full 18px slots at stackOrigin+3+22*i:
        // full origin is 27 / (height-139); compact is 0 / (height-24).
        int stackOrigin=compact?(top?0:height-24):(top?27:height-139);
        int y=stackOrigin+12+22*first-size/2;
        if(y<1 || y+size>=height)return null;
        int centered=railX+Math.floorDiv(railWidth-size,2);
        // Stay centered above our rail where possible, clear the 24px skill stack,
        // and also leave a pixel clear of Wolverine's outer rail if both are present.
        int x=left?Math.max(centered,shares?railX-2:25):
                Math.min(centered,(shares?railX+7:width-25)-size);
        if(x<1 || x+size>=width)return null;
        ModeGlyph glyph=new ModeGlyph(x,y,size,tracking);
        // Other selected lists can start on a much lower numbered slot. Put the
        // glyph beside the rail in that case instead of reducing it to a stub.
        if(railOverlaps(glyph,railX,railY,railWidth,railHeight)
                && railY+railHeight-(y+size+2)<72){
            x=left?railX+railWidth+3:railX-size-3;
            if(x<1 || x+size>=width)return null;
            glyph=new ModeGlyph(x,y,size,tracking);
        }
        return glyph;
    }

    private static boolean railOverlaps(ModeGlyph glyph,int x,int y,int w,int h){
        return glyph.x()<x+w+1 && glyph.x()+glyph.size()>x-1
                && glyph.y()<y+h+1 && glyph.y()+glyph.size()>y-1;
    }

    static void receive(int id,float value,int hands,SolarFire.JetAim left,SolarFire.JetAim right){
        var mc=Minecraft.getInstance();
        if(mc.level!=null && mc.level.getEntity(id) instanceof AbstractClientPlayer p && p!=mc.player)
            emit(p,value,hands,left,right);
    }

    private static final Map<AbstractClientPlayer,JetLoop> JET_LOOPS=SunspotLifeState.newMap();
    private static final SoundEvent IGNITE=SoundEvent.createVariableRangeEvent(XGeneration.id("sunspot.ignite"));

    static void startJetSound(AbstractClientPlayer p){
        var mc=Minecraft.getInstance();
        JetLoop previous=JET_LOOPS.get(p);
        if(previous!=null && !previous.isStopped())return;
        var loop=new JetLoop(p);
        if(loop.isStopped())return;
        JET_LOOPS.put(p,loop);
        mc.getSoundManager().play(loop);
        p.level().playLocalSound(p.getX(),p.getEyeY(),p.getZ(),IGNITE,SoundSource.PLAYERS,.52f,1f,false);
    }

    private static final class JetLoop extends AbstractTickableSoundInstance {
        private static final SoundEvent JET=SoundEvent.createVariableRangeEvent(XGeneration.id("sunspot.jet"));
        private final AbstractClientPlayer caster;

        JetLoop(AbstractClientPlayer caster){
            super(JET,SoundSource.PLAYERS,RandomSource.create());
            this.caster=caster;
            looping=true;
            tick();
        }

        @Override public void tick(){
            PalmThrust thrust=PalmThrustClient.current(caster);
            int hands=activeHands(caster)|thrust.hands();
            if(hands==0 || caster.isRemoved() || caster.level()!=Minecraft.getInstance().level){
                JET_LOOPS.remove(caster,this);
                stop();
                return;
            }
            x=caster.getX();
            y=caster.getEyeY();
            z=caster.getZ();
            volume=hands==SolarFire.BOTH?.65f:.48f;
            pitch=thrust.active()?.88f:1f;
        }
    }

    private static void emit(AbstractClientPlayer p,float value,int hands,SolarFire.JetAim left,SolarFire.JetAim right){
        FIRING.put(p,new Firing(p.tickCount+3,hands,left,right));
        startJetSound(p);
        var pulses=PULSE.computeIfAbsent(p,k->new ArmPulse[2]);
        if((hands&SolarFire.LEFT)!=0)pulses[0]=new ArmPulse(p.tickCount,left);
        if((hands&SolarFire.RIGHT)!=0)pulses[1]=new ArmPulse(p.tickCount,right);
        SolarPlume.emit(p,value,hands,left,right);
    }
}
