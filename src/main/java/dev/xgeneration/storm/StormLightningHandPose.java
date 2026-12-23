package dev.xgeneration.storm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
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
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** Read-only samples of the animated palm, not the gameplay ray origin. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormLightningHandPose {
    private static final float PIXEL=1f/16f, PALM_Y=9.8f*PIXEL, ELBOW=4*PIXEL;
    private static final Map<AbstractClientPlayer,Palm> WORLD_PALMS=new IdentityHashMap<>();
    private static final Matrix4f INVERSE_WORLD_POSE=new Matrix4f();
    private static ClientLevel scene;
    private static long frame, inverseFrame=-1;
    private static Vec3 sampledCamera=Vec3.ZERO;
    private static ScreenPalm firstPersonPalm, absorptionLeft, absorptionRight;

    private record Palm(HumanoidArm arm,Vector3f view,float partialTick) {}
    private record ScreenPalm(AbstractClientPlayer player,HumanoidArm arm,long frame,int width,int height,
                              float x,float y,float distance) {}

    private StormLightningHandPose() {}

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event) {
            for (String skin:event.getSkins()) if (event.getSkin(skin) instanceof PlayerRenderer renderer)
                renderer.addLayer(new Sampler(renderer));
        }
    }

    @SubscribeEvent
    public static void beginFrame(TickEvent.RenderTickEvent event) {
        if (event.phase!=TickEvent.Phase.START) return;
        var mc=Minecraft.getInstance();
        frame++;
        WORLD_PALMS.clear();
        if (scene!=mc.level || !mc.options.getCameraType().isFirstPerson() || mc.options.hideGui
                || mc.player!=mc.getCameraEntity()) firstPersonPalm=absorptionLeft=absorptionRight=null;
        scene=mc.level;
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void afterEntities(RenderLevelStageEvent event) {
        if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || ShaderCompat.shadowPass() || WORLD_PALMS.isEmpty()) return;
        INVERSE_WORLD_POSE.set(event.getPoseStack().last().pose()).invert();
        sampledCamera=event.getCamera().getPosition();
        inverseFrame=frame;
    }

    static Vec3 anchor(Entity caster,boolean firstPerson,RenderLevelStageEvent event) {
        if (!(caster instanceof AbstractClientPlayer player) || scene==null || player.level()!=scene) return null;
        var camera=event.getCamera();
        if (firstPerson) return screenAnchor(player,firstPersonPalm,player.getMainArm(),event);
        var sample=WORLD_PALMS.get(player);
        if (sample==null || inverseFrame!=frame || sample.arm!=player.getMainArm()
                || Math.abs(sample.partialTick-event.getPartialTick())>.006f
                || sampledCamera.distanceToSqr(camera.getPosition())>.0001) return null;
        var relative=INVERSE_WORLD_POSE.transformPosition(sample.view,new Vector3f());
        Vec3 world=sampledCamera.add(relative.x,relative.y,relative.z);
        return StormFx.finite(world) && world.distanceToSqr(player.getPosition(event.getPartialTick()))<9 ? world : null;
    }

    /** Only the actual dedicated first-person absorption pass may provide either palm. */
    static Vec3 absorptionPalm(AbstractClientPlayer player,boolean left,RenderLevelStageEvent event) {
        if (player==null || scene==null || player.level()!=scene) return null;
        return screenAnchor(player,left?absorptionLeft:absorptionRight,
                left?HumanoidArm.LEFT:HumanoidArm.RIGHT,event);
    }

    private static Vec3 screenAnchor(AbstractClientPlayer player,ScreenPalm sample,HumanoidArm arm,RenderLevelStageEvent event) {
        var camera=event.getCamera();
        if (sample==null || sample.player!=player || camera.getEntity()!=player || camera.isDetached()
                || sample.arm!=arm || sample.frame>frame || frame-sample.frame>1) return null;
        var window=Minecraft.getInstance().getWindow();
        if (sample.width!=window.getWidth() || sample.height!=window.getHeight()) return null;
        // Iris can draw opaque hands before particles. Reproject the most recent real
        // palm (including hand FOV, view bob and equip) into this frame's world view.
        var inverse=new Matrix4f(event.getProjectionMatrix())
                .mul(RenderSystem.getModelViewMatrix()).mul(event.getPoseStack().last().pose()).invert();
        var point=ShaderCompat.unprojectHand(event.getProjectionMatrix(),inverse,sample.x,sample.y,sample.distance);
        if (point==null) return null;
        Vec3 world=camera.getPosition().add(point.x,point.y,point.z);
        return StormFx.finite(world) && world.distanceToSqr(camera.getPosition())<9 ? world : null;
    }

    /** Called after vanilla has drawn the first-person palm with its final rig transforms. */
    public static void captureNativeHand(PoseStack stack,AbstractClientPlayer player,ModelPart arm,boolean right) {
        var mc=Minecraft.getInstance();
        if (player!=mc.player || mc.getCameraEntity()!=player || scene!=player.level() || ShaderCompat.shadowPass()
                || mc.options.hideGui || !mc.options.getCameraType().isFirstPerson() || !arm.visible) return;
        boolean absorption=StormRechargePose.renderingAbsorptionHands();
        HumanoidArm side=right ? HumanoidArm.RIGHT : HumanoidArm.LEFT;
        if (!absorption && (side!=player.getMainArm() || !StormControls.localLightningVisualAllowed())) return;
        var point=palm(stack,player,arm,right,false);
        Vector4f clip=RenderSystem.getModelViewMatrix().transform(
                new Vector4f(point.x,point.y,point.z,1),new Vector4f());
        RenderSystem.getProjectionMatrix().transform(clip);
        if (!Float.isFinite(clip.w) || clip.w<.1f) return;
        float x=clip.x/clip.w, y=clip.y/clip.w, z=clip.z/clip.w;
        if (Math.abs(x)>1.55f || Math.abs(y)>1.55f || !(z>=-1 && z<1)
                || !Float.isFinite(x) || !Float.isFinite(y)) return;
        var window=mc.getWindow();
        var sample=new ScreenPalm(player,side,frame,window.getWidth(),window.getHeight(),x,y,clip.w);
        if (!absorption) firstPersonPalm=sample;
        else if (right) absorptionRight=sample;
        else absorptionLeft=sample;
    }

    private static Vector3f palm(PoseStack stack,AbstractClientPlayer player,ModelPart arm,boolean right,boolean bend) {
        stack.pushPose();
        try {
            arm.translateAndRotate(stack);
            Matrix4f matrix=stack.last().pose();
            if (bend && Helper.isBendEnabled() && player instanceof IAnimatedPlayer animated) {
                var sampled=animated.playerAnimator_getAnimation().getBend(right?"rightArm":"leftArm");
                float axis=sampled.getLeft(), angle=sampled.getRight();
                if (Float.isFinite(axis) && Float.isFinite(angle))
                    matrix.translate(0,ELBOW,0).rotate(angle,Mth.cos(axis),0,-Mth.sin(axis)).translate(0,-ELBOW,0);
            }
            float x=(right?-1:1)*("slim".equals(player.getModelName())?.5f:1f)*PIXEL;
            return matrix.transformPosition(x,PALM_Y,0,new Vector3f());
        } finally {
            stack.popPose();
        }
    }

    private static final class Sampler extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        Sampler(PlayerRenderer renderer) { super(renderer); }

        @Override
        public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                           float swing,float amount,float delta,float age,float yaw,float pitch) {
            if (ShaderCompat.shadowPass()) return;
            if (player.level()!=scene || !player.isAlive() || player.isInvisible()
                    || FirstPersonMode.isFirstPersonPass() || !StormPhoton.channeling(player.getId())) return;
            var arm=player.getMainArm();
            boolean right=arm==HumanoidArm.RIGHT;
            var model=getParentModel();
            ModelPart part=right?model.rightArm:model.leftArm;
            if (part.visible) WORLD_PALMS.put(player,new Palm(arm,palm(stack,player,part,right,true),delta));
        }
    }
}
