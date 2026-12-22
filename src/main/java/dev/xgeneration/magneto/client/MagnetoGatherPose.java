package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoGatherOrbSync.Form;
import dev.xgeneration.magneto.MagnetoFlightSync;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import dev.xgeneration.mixin.VanillaHandInvoker;
import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Smooth, visual-only gather stance. The actual rendered casting hand is the shared orb/particle anchor. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class MagnetoGatherPose {
    private static final ResourceLocation ID=XGeneration.id("magneto_gather_pose");
    private static final float PIXEL=1f/16f, ELBOW=4*PIXEL, TIP=9.65f*PIXEL;
    private static final class Hands<T> {
        T left,right;
        T get(boolean isRight){return isRight?right:left;}
        void put(boolean isRight,T value){if(isRight)right=value;else left=value;}
    }
    private static final Map<AbstractClientPlayer,Hands<Pair>> MODEL_HANDS=new IdentityHashMap<>();
    private static final Map<AbstractClientPlayer,Hands<Resolved>> WORLD_HANDS=new IdentityHashMap<>();
    private static WeakReference<ClientLevel> scene=new WeakReference<>(null);
    private static long frame;
    private static boolean nativeGatherArm,nativeBankArm;
    private static int bankHands;
    private static final Hands<ScreenHand> screen=new Hands<>();

    record Palm(Vec3 point,Vec3 outward) {}
    private record Pair(Vector3f at,Vector3f beyond) {}
    private record ScreenHand(AbstractClientPlayer owner,long frame,int width,int height,Vector3f at,Vector3f beyond) {}
    private record Resolved(Palm palm,long frame,boolean first,Vec3 actorPosition) {}

    private MagnetoGatherPose(){}

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void registerMagnetoGatherPose(FMLClientSetupEvent event){
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(ID,46,Gesture::new);
        }
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){
            for(String skin:event.getSkins())if(event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new PalmLayer(renderer));
        }
    }

    @SubscribeEvent public static void beginFrame(TickEvent.RenderTickEvent event) {
        if(event.phase!=TickEvent.Phase.START)return;
        frame++;
        bankHands=0;
        MODEL_HANDS.clear();
        Minecraft mc=Minecraft.getInstance();
        if(scene.get()!=mc.level){
            scene=new WeakReference<>(mc.level);screen.left=screen.right=null;WORLD_HANDS.clear();
        }
        var options=mc.options;
        if(options.hideGui||!options.getCameraType().isFirstPerson()||mc.player!=mc.getCameraEntity())screen.left=screen.right=null;
    }

    private static Gesture track(AbstractClientPlayer player) {
        var animation=PlayerAnimationAccess.getPlayerAssociatedData(player).get(ID);
        return animation instanceof Gesture pose?pose:null;
    }

    public static float weight(Player player,float partial){
        var track=player instanceof AbstractClientPlayer actor?track(actor):null;
        return track==null?0:track.weight(partial);
    }

    private static boolean bankMode(Player player) {
        var state=MagnetoGatherOrbClient.form(player);
        return state==Form.GATHERING || state==Form.BANK_WITH_ORB;
    }

    public static float bankSpread(Player p,float partial) {
        var gesture=p instanceof AbstractClientPlayer actor?track(actor):null;
        return gesture==null?0:gesture.spread(partial);
    }

    public static float airborneBank(Player p,float t){
        var g=p instanceof AbstractClientPlayer actor?track(actor):null;
        return g==null?0:g.air(t);
    }
    /** Anatomical side, shared with magnetic sand and palm arcs. Never send a left source to a right-hand/eye anchor. */
    public static Vec3 airBankPalm(Player player,boolean right,float partial){
        if(!(player instanceof AbstractClientPlayer actor)||!bankMode(actor)||actor.onGround())return null;
        float air=airborneBank(actor,partial);
        if(air<=.001f)return null;
        var actual=renderedHand(actor,right);
        if(actual!=null)return actual.point();
        // Between render passes (and for culled players), rebuild the forearm direction from the SAME
        // sampled source angle, relative body yaw and interpolated player position as the model.
        float t=Mth.clamp(partial,0,1),sign=right?1:-1,aim=sourceAim(actor,right,t,air);
        float rx=-.46f-.20f*air+.09f*aim,ry=sign*(.038f+.19f*air-.035f*aim);
        float rz=sign*(1.28f+.65f*air+sourceRoll(aim));
        Vector3f offset=new Vector3f(0,.59f,-.01f).rotateX(rx-.13f).rotateY(ry).rotateZ(rz);
        float yaw=Mth.rotLerp(t,actor.yBodyRotO,actor.yBodyRot)*Mth.DEG_TO_RAD;
        Vec3 forward=new Vec3(-Mth.sin(yaw),0,Mth.cos(yaw)),lateral=new Vec3(-Mth.cos(yaw),0,-Mth.sin(yaw));
        return actor.getPosition(t).add(lateral.scale(sign*.295f-offset.x)).add(0,1.39f-offset.y,0)
                .add(forward.scale(-offset.z));
    }
    private static float sourceAim(AbstractClientPlayer actor,boolean right,float partial,float air){
        if(air<=0||!bankMode(actor)||actor.onGround())return 0;
        var aim=MagnetoBankSourceAim.sample(actor,partial);
        float elevation=right?aim.right():aim.left();
        return Float.isFinite(elevation)?air*Mth.clamp(elevation,-1f,1f):0;
    }
    private static float sourceRoll(float aim){return aim*(aim>=0?.57f:1.02f);}
    public static int bankHandMask(Player p) {
        return p!=null && p==Minecraft.getInstance().player ? bankHands : 0;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void rootBankInput(MovementInputUpdateEvent event) {
        var mc=Minecraft.getInstance();
        if(mc.player==null || event.getEntity()!=mc.player || !bankMode(mc.player)
                || !MagnetoInterceptInput.holdingBankSlot(mc))return;
        var input=event.getInput();
        input.forwardImpulse=input.leftImpulse=0;
        input.up=input.down=input.left=input.right=input.jumping=false;
        if(mc.player.isSprinting())mc.player.setSprinting(false);
        // No KeyMapping writes, stance changes, velocity/position resets or camera adjustments.
    }

    public static boolean hasRenderedPalm(Player player){return renderedPalm(player)!=null;}

    static Palm renderedPalm(Player player) {
        return player instanceof AbstractClientPlayer actor?renderedHand(actor,actor.getMainArm()==HumanoidArm.RIGHT):null;
    }

    private static Palm renderedHand(AbstractClientPlayer actor,boolean right) {
        var mc=Minecraft.getInstance();
        var both=WORLD_HANDS.get(actor);
        Resolved found=both==null?null:both.get(right);
        boolean first=actor==mc.player&&actor==mc.getCameraEntity()&&mc.options.getCameraType().isFirstPerson();
        if(found==null||found.first()!=first||frame-found.frame()>1||scene.get()!=actor.level()
                || actor.position().distanceToSqr(found.actorPosition())>.72) return null;
        return found.palm();
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void worldCoordinates(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES)return;
        WORLD_HANDS.clear();
        var camera=event.getCamera();
        Vec3 eye=camera.getPosition();
        if(!MODEL_HANDS.isEmpty()){
            Matrix4f inverse=new Matrix4f(event.getPoseStack().last().pose()).invert();
            MODEL_HANDS.forEach((actor,hands)->{
                resolveModelHand(actor,false,hands.left,eye,inverse);
                resolveModelHand(actor,true,hands.right,eye,inverse);
            });
        }
        Minecraft mc=Minecraft.getInstance();
        var win=mc.getWindow();
        if(camera.isDetached()||camera.getEntity()!=mc.player||mc.player==null
                ||weight(mc.player,event.getPartialTick())<=.01f)return;
        // The vanilla arm goes in a later render pass with its own FOV/bob.
        // Reproject last frame's actual hand to this world's camera instead of estimating hand FOV.
        Matrix4f inverse=new Matrix4f(event.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix())
            .mul(event.getPoseStack().last().pose()).invert();
        resolveScreenHand(false,screen.left,mc,win.getWidth(),win.getHeight(),eye,inverse);
        resolveScreenHand(true,screen.right,mc,win.getWidth(),win.getHeight(),eye,inverse);
    }
    private static void resolveModelHand(AbstractClientPlayer actor,boolean right,Pair hand,Vec3 eye,Matrix4f inverse){
        if(hand!=null)resolve(actor,right,false,eye,inverse.transformPosition(hand.at(),new Vector3f()),
                inverse.transformPosition(hand.beyond(),new Vector3f()));
    }
    private static void resolveScreenHand(boolean right,ScreenHand f,Minecraft mc,int width,int height,Vec3 eye,Matrix4f inverse){
        if(f==null||frame-f.frame()!=1||f.owner()!=mc.player||f.width()!=width||f.height()!=height)return;
        Vector3f at=unproject(f.at(),inverse),beyond=unproject(f.beyond(),inverse);
        if(at!=null&&beyond!=null)resolve(f.owner(),right,true,eye,at,beyond);
    }

    private static void resolve(AbstractClientPlayer actor,boolean right,boolean first,Vec3 camera,Vector3f at,Vector3f beyond) {
        Vec3 point=camera.add(at.x,at.y,at.z);
        Vec3 direction=new Vec3(beyond.x-at.x,beyond.y-at.y,beyond.z-at.z);
        if(!finite(point)||!finite(direction)||direction.lengthSqr()<1e-5||point.distanceToSqr(actor.position())>12
                || first&&point.distanceToSqr(camera)>5) return;
        WORLD_HANDS.computeIfAbsent(actor,k->new Hands<>()).put(right,new Resolved(new Palm(point,direction.normalize()),frame,first,actor.position()));
    }

    @SubscribeEvent(priority=EventPriority.LOW)
    public static void firstPerson(RenderHandEvent event) {
        Minecraft mc=Minecraft.getInstance();
        var actor=mc.player;
        if(actor==null||actor!=mc.getCameraEntity()||!mc.options.getCameraType().isFirstPerson()||mc.options.hideGui
                ||actor.isInvisible()||actor.isUsingItem()||FirstPersonMode.isFirstPersonPass())return;
        float pt=event.getPartialTick(),blend=weight(actor,pt),spread=bankSpread(actor,pt);
        if(blend<=.006f && spread<=.006f)return;
        // The main event submits the empty support arm, even on clients which skip an empty offhand pass.
        // Keep equipped items and active use visible through the original renderer.
        if(event.getHand()!=InteractionHand.MAIN_HAND) {
            if(spread>.006f&&actor.getOffhandItem().isEmpty())event.setCanceled(true);
            return;
        }
        if(spread>.006f&&actor.getOffhandItem().isEmpty())
            drawOpenHand(mc,actor,event,actor.getMainArm().getOpposite(),false,spread,spread);
        if(!actor.getMainHandItem().isEmpty()||!event.getItemStack().isEmpty())return;
        event.setCanceled(true);
        drawOpenHand(mc,actor,event,actor.getMainArm(),true,blend,spread);
    }

    private static void drawOpenHand(Minecraft mc,AbstractClientPlayer actor,RenderHandEvent event,HumanoidArm arm,
                                     boolean main,float blend,float spread) {
        int side=arm==HumanoidArm.RIGHT?1:-1;
        float breath=Mth.sin((actor.tickCount+event.getPartialTick())*.18f);
        float guard=main?MagnetoGatherOrbClient.shieldBlend(actor,event.getPartialTick()):0;
        PoseStack stack=event.getPoseStack();
        stack.pushPose();
        nativeGatherArm=main;nativeBankArm=spread>.006f;
        try {
            float sideShift=Mth.lerp(spread,-.135f-.047f*guard,-.030f);
            float lift=Mth.lerp(spread,.40f-.054f*guard,.55f)+.009f*breath;
            float forward=Mth.lerp(spread,.13f+.12f*guard,.235f);
            float air=airborneBank(actor,event.getPartialTick());
            float elevation=sourceAim(actor,arm==HumanoidArm.RIGHT,event.getPartialTick(),air);
            lift+=.075f*air+elevation*(elevation>=0?.135f:.185f);
            sideShift+=.040f*air-.035f*Math.abs(elevation);forward+=.030f*air;
            stack.translate(side*sideShift*blend,lift*blend-(main?0:.88f*(1-spread)), -forward*blend);
            stack.translate(side*.52f,-.56f,-.70f);
            stack.mulPose(Axis.YP.rotationDegrees(-side*Mth.lerp(spread,9f,4f)*blend));
            stack.mulPose(Axis.XP.rotationDegrees(-Mth.lerp(spread,23f+10f*guard+breath,30f+.6f*breath)*blend));
            stack.mulPose(Axis.ZP.rotationDegrees(side*(Mth.lerp(spread,7f,-17f)-8f*air-8f*elevation)*blend));
            stack.translate(-side*.52f,.56f,.70f);
            ((VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer())
                .xgeneration$renderPlayerArm(stack,event.getMultiBufferSource(),event.getPackedLight(),
                    event.getEquipProgress()*(1-.84f*blend),main?event.getSwingProgress()*(1-blend):0,arm);
        } finally {
            nativeGatherArm=nativeBankArm=false;
            stack.popPose();
        }
    }
    /** Called from the existing native PlayerRenderer hand hook, after its actual arm draw. */
    public static void captureNativeHand(PoseStack pose,AbstractClientPlayer actor,ModelPart arm,boolean right) {
        if(nativeBankArm && arm.visible && actor==Minecraft.getInstance().player)bankHands|=right?1:2;
        if(!arm.visible||(!nativeBankArm&&(!nativeGatherArm||right!=(actor.getMainArm()==HumanoidArm.RIGHT))))return;
        Pair raw=sample(pose,actor,arm,right,false);
        Vector3f at=project(raw.at()),beyond=project(raw.beyond());
        if(at==null||beyond==null)return;
        var window=Minecraft.getInstance().getWindow();
        screen.put(right,new ScreenHand(actor,frame,window.getWidth(),window.getHeight(),at,beyond));
    }

    private static Vector3f project(Vector3f in) {
        var clip=RenderSystem.getModelViewMatrix().transform(new Vector4f(in.x,in.y,in.z,1),new Vector4f());
        RenderSystem.getProjectionMatrix().transform(clip);
        if(!Float.isFinite(clip.w)||clip.w<.08f)return null;
        var n=new Vector3f(clip.x/clip.w,clip.y/clip.w,clip.z/clip.w);
        return Float.isFinite(n.x)&&Float.isFinite(n.y)&&Float.isFinite(n.z)&&Math.abs(n.x)<=1.4f
            &&Math.abs(n.y)<=1.45f&&n.z>=-1&&n.z<1?n:null;
    }

    private static Vector3f unproject(Vector3f in,Matrix4f inverse) {
        var p=inverse.transform(new Vector4f(in.x,in.y,in.z,1));
        if(!Float.isFinite(p.w)||Math.abs(p.w)<1e-6f)return null;
        return new Vector3f(p.x/p.w,p.y/p.w,p.z/p.w);
    }

    private static Pair sample(PoseStack stack,AbstractClientPlayer player,ModelPart arm,boolean right,boolean optionalBend) {
        stack.pushPose();
        try {
            arm.translateAndRotate(stack);
            var model=stack.last().pose();
            if(optionalBend&&Helper.isBendEnabled()&&player instanceof IAnimatedPlayer animated) {
                var bend=animated.playerAnimator_getAnimation().getBend(right?"rightArm":"leftArm");
                float axis=bend.getLeft(),angle=bend.getRight();
                model.translate(0,ELBOW,0).rotate(angle,Mth.cos(axis),0,-Mth.sin(axis)).translate(0,-ELBOW,0);
            }
            float x=(right?-1:1)*("slim".equals(player.getModelName())?.5f:1f)*PIXEL;
            return new Pair(model.transformPosition(x,TIP,-.14f*PIXEL,new Vector3f()),
                model.transformPosition(x,TIP+2.4f*PIXEL,-.14f*PIXEL,new Vector3f()));
        } finally {stack.popPose();}
    }

    private static final class PalmLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        PalmLayer(PlayerRenderer renderer){super(renderer);}
        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                       float swing,float amount,float partial,float age,float yaw,float pitch) {
            if(FirstPersonMode.isFirstPersonPass()||weight(player,partial)<=.006f||player.isInvisible())return;
            boolean right=player.getMainArm()==HumanoidArm.RIGHT;
            var model=getParentModel();
            boolean two=airborneBank(player,partial)>.006f;
            var hands=MODEL_HANDS.computeIfAbsent(player,k->new Hands<>());
            if((two||right)&&model.rightArm.visible)hands.right=sample(stack,player,model.rightArm,true,true);
            if((two||!right)&&model.leftArm.visible)hands.left=sample(stack,player,model.leftArm,false,true);
        }
    }

    private static final class Gesture implements IAnimation {
        private final AbstractClientPlayer actor;
        private float before,amount,previousSpread,currentSpread,oldAir,air,oldOrbAir,orbAir;
        Gesture(AbstractClientPlayer actor){this.actor=actor;}
        private boolean eligible(){return actor.isAlive()&&!actor.isRemoved()&&!actor.isSpectator()
            &&!actor.isSleeping()&&!actor.isSwimming()&&!actor.isFallFlying()&&!actor.isPassenger();}
        private boolean gathering(){return eligible()&&(MagnetoGatherOrbClient.gathering(actor)
            ||MagnetoGatherOrbClient.controllable(actor));}
        @Override public boolean isActive(){return eligible()&&(gathering()||before>0||amount>0||currentSpread>0||previousSpread>0||air>0||oldAir>0||orbAir>0||oldOrbAir>0);}
        @Override public void tick(){
            before=amount;
            previousSpread=currentSpread;oldAir=air;oldOrbAir=orbAir;
            int flight=MagnetoFlightSync.clientMode(actor);
            boolean powered=eligible()&&!actor.onGround()&&(flight==1||flight==2||flight==3||flight==5);
            air=powered&&bankMode(actor)?Math.min(1,air+.125f):Math.max(0,air-.125f);
            boolean inOrb=powered&&MagnetoGatherOrbClient.form(actor)==Form.ORB_GATHERING;
            orbAir=inOrb?Math.min(1,orbAir+.125f):Math.max(0,orbAir-.125f);
            currentSpread=eligible()&&bankMode(actor)?Math.min(1,currentSpread+.16f):Math.max(0,currentSpread-.18f);
            amount=gathering()?Math.min(1,amount+.17f):Math.max(0,amount-.145f);
        }
        @Override public void setupAnim(float partial){}
        @Override public FirstPersonMode getFirstPersonMode(float partial){return FirstPersonMode.VANILLA;}
        float weight(float partial){
            if(!eligible())return 0;
            float f=Mth.lerp(Mth.clamp(partial,0,1),before,amount);
            return f*f*(3-2*f);
        }
        float spread(float partial) {
            if(!eligible())return 0;
            float f=Mth.lerp(Mth.clamp(partial,0,1),previousSpread,currentSpread);
            return f*f*(3-2*f);
        }

        private static float curve(float t,float old,float next){
            float a=Mth.lerp(Mth.clamp(t,0,1),old,next);return a*a*(3-2*a);
        }
        float air(float t){return eligible()?curve(t,oldAir,air):0;}
        @Override public Vec3f get3DTransform(String part,TransformType type,float partial,Vec3f original){
            if(FirstPersonMode.isFirstPersonPass())return original;
            float high=air(partial),charged=curve(partial,oldOrbAir,orbAir);
            // In midair the arms form a high, open V above still, close-set legs; the skull still follows vanilla gaze.
            if(high>0&&type==TransformType.ROTATION&&("rightLeg".equals(part)||"leftLeg".equals(part))){
                int leg="rightLeg".equals(part)?1:-1;
                return new Vec3f(Mth.lerp(high,original.getX(),.025f-.084f*leg),
                    Mth.lerp(high,original.getY(),.015f*leg),Mth.lerp(high,original.getZ(),-.022f*leg));
            }
            boolean right="rightArm".equals(part);
            if(!right&&!"leftArm".equals(part))return original;
            boolean primary=right==(actor.getMainArm()==HumanoidArm.RIGHT);
            float b=spread(partial),w=primary?weight(partial):Math.max(b,charged*.68f);
            // A retained orb/guard remains visible, but its straight casting arm must not punch ahead in propelled flight.
            w*=1f-MagnetoLevitationPose.boostArmGate(actor,partial);
            if(w<=0)return original;
            int sign=right?1:-1;
            float time=actor.tickCount+partial,breath=Mth.sin(time*.17f),swing=Mth.sin(time*.095f+.7f);
            float guard=MagnetoGatherOrbClient.shieldBlend(actor,partial);
            float openMix=primary?b:1;
            if(type==TransformType.BEND)
                return new Vec3f(Mth.lerp(w,original.getX(),0),Mth.lerp(w,original.getY(),
                    Mth.lerp(openMix,-.36f+.22f*guard+breath*.035f,-.16f-.135f*high+breath*.014f)),original.getZ());
            if(type!=TransformType.ROTATION)return original;
            float aim=Mth.clamp(actor.getViewXRot(partial)/90f,-1,1);
            // Model +Y goes down; mirrored shoulder Z opens OUT from the ribs. Negative X puts the
            // hands in front of the shoulder plane at every look pitch, not behind the character.
            float x=Mth.lerp(openMix,-1.26f-.16f*guard+aim*(.34f+.47f*guard)+breath*.038f,-.46f+breath*.022f);
            float y=sign*Mth.lerp(openMix,.17f+.087f*guard+.026f*swing,.038f);
            float z=sign*Mth.lerp(openMix,.168f+.026f*breath,1.28f+breath*.019f);
            float elevation=sourceAim(actor,right,partial,high);
            x+=high*(-.20f+.015f*swing)+.09f*elevation;
            y+=sign*(.19f*high-.035f*elevation);
            // An arm lifts in its own outward plane: +Z for the right shoulder, -Z for the left.
            // At rest this is the old 111-degree V. Real high/low feeds vary it only between 52 and 144 degrees.
            z+=sign*(.65f*high+sourceRoll(elevation));
            // Orb charging stays mobile; the support arm helps cradle material below the working palm.
            if(charged>0){
                x=Mth.lerp(charged,x,primary?-1.39f+aim*.28f:-.98f);
                y=Mth.lerp(charged,y,sign*(primary?.14f:-.15f));
                z=Mth.lerp(charged,z,sign*(primary?.32f:.54f));
            }
            return new Vec3f(Mth.lerp(w,original.getX(),x),Mth.lerp(w,original.getY(),y),Mth.lerp(w,original.getZ(),z));
        }
    }
    private static boolean finite(Vec3 p){return Double.isFinite(p.x)&&Double.isFinite(p.y)&&Double.isFinite(p.z);}
}
