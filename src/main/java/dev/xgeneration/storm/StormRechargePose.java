package dev.xgeneration.storm;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Suspended third-person charge pose driven by the server-confirmed Storm state. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormRechargePose {
    private static final ResourceLocation ID=XGeneration.id("storm_thunder_recharge_pose");
    // Overrides regular casts and hover without taking priority over the dash exit blend.
    private static final int PRIORITY=56;
    private static final float ENTER_STEP=.34f, EXIT_STEP=.22f;
    private static final float PIXEL=1f/16f, HAND_TIP=10*PIXEL, ELBOW=4*PIXEL, SHOULDER_LIFT=2.9f;
    private static Matrix4f inverseView=new Matrix4f();
    private static Vec3 renderCamera=Vec3.ZERO;
    private static long renderPass;

    private StormRechargePose() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(ID,PRIORITY,ChargePose::new);
    }

    @SubscribeEvent
    public static void layers(EntityRenderersEvent.AddLayers event) {
        for (String skin:event.getSkins()) if (event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new PalmSampler(renderer));
    }

    private static ChargePose track(AbstractClientPlayer player) {
        var animation=PlayerAnimationAccess.getPlayerAssociatedData(player).get(ID);
        return animation instanceof ChargePose pose ? pose : null;
    }

    static boolean rendered(AbstractClientPlayer player) {
        var pose=track(player);
        return pose!=null && pose.weight(1)>.03f && pose.renderTick>=player.tickCount-1;
    }

    static float weight(AbstractClientPlayer player,float partialTick) {
        var pose=track(player);
        return pose==null ? 0 : pose.weight(partialTick);
    }

    /** World-space center of the gloved hand, using the same frame as the character rendering. */
    static Vec3 palm(AbstractClientPlayer player,boolean left,float partialTick) {
        var pose=track(player);
        var sample=pose==null?null:pose.palms;
        if (sample!=null && sample.pass()==renderPass-1 && sample.tick()==player.tickCount
                && Math.abs(sample.partialTick()-partialTick)<.003f) {
            var point=inverseView.transformPosition(left?sample.left():sample.right(),new Vector3f());
            Vec3 world=renderCamera.add(point.x,point.y,point.z);
            if (world.distanceToSqr(player.position())<10) return world;
        }
        // The local player has no entity render in first person. Use the same pose math there.
        float delta=Mth.clamp(partialTick,0f,1f);
        float weight=pose==null?0:pose.weight(delta);
        float pulse=tremor(player.tickCount+delta);
        float spread=left?-.29f:.29f;
        var angles=armAngles(left,pulse);
        float x=Mth.lerp(weight,-.15f,angles.getX());
        float y=weight*angles.getY(), z=Mth.lerp(weight,spread,angles.getZ());
        boolean slim="slim".equals(player.getModelName());
        var palm=new Matrix4f().rotateZYX(z,y,x);
        if (Helper.isBendEnabled()) bendPalm(palm,0,weight*armBend(left,pulse));
        var model=palm.transformPosition(palmX(left,slim),HAND_TIP,0,new Vector3f());
        float yaw=Mth.rotLerp(delta,player.yBodyRotO,player.yBodyRot)*Mth.DEG_TO_RAD;
        double lateral=(model.x+(left?5:-5)*PIXEL)*.9375;
        double height=(1.501-model.y-((slim?2.5:2)-SHOULDER_LIFT*weight)*PIXEL)*.9375;
        double forward=-model.z*.9375;
        return player.getPosition(delta).add(lateral*Mth.cos(yaw)-forward*Mth.sin(yaw),height,
                lateral*Mth.sin(yaw)+forward*Mth.cos(yaw));
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class CaptureWorldMatrix {
        @SubscribeEvent
        public static void afterEntities(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
            // Undo only the level transform, not the renderer's entity and pose transforms.
            inverseView.set(event.getPoseStack().last().pose()).invert();
            renderCamera=event.getCamera().getPosition();
            renderPass++;
        }
    }

    private record PalmSample(Vector3f left,Vector3f right,long pass,int tick,float partialTick) {}

    private static final class PalmSampler extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
        PalmSampler(PlayerRenderer renderer) { super(renderer); }

        @Override public void render(PoseStack stack,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                float swing,float amount,float delta,float age,float yaw,float pitch) {
            var pose=track(player);
            if (pose==null || !pose.isActive() || FirstPersonMode.isFirstPersonPass()) return;
            var model=getParentModel();
            pose.palms=new PalmSample(viewPalm(stack,player,model.leftArm,true),
                    viewPalm(stack,player,model.rightArm,false),renderPass,player.tickCount,delta);
        }

        private static Vector3f viewPalm(PoseStack stack,AbstractClientPlayer player,ModelPart arm,boolean left) {
            stack.pushPose();
            try {
                arm.translateAndRotate(stack);
                var matrix=stack.last().pose();
                if (Helper.isBendEnabled() && player instanceof IAnimatedPlayer animated) {
                    var bend=animated.playerAnimator_getAnimation().getBend(left?"leftArm":"rightArm");
                    bendPalm(matrix,bend.getLeft(),bend.getRight());
                }
                return matrix.transformPosition(palmX(left,"slim".equals(player.getModelName())),HAND_TIP,0,
                        new Vector3f());
            } finally {
                stack.popPose();
            }
        }
    }

    private static float palmX(boolean left,boolean slim) {
        return (left?1:-1)*(slim?.5f:1f)*PIXEL;
    }

    private static void bendPalm(Matrix4f matrix,float axis,float angle) {
        // PlayerAnimator's held-item elbow pivot matches the bent forearm anchor.
        matrix.translate(0,ELBOW,0).rotate(angle,Mth.cos(axis),0,-Mth.sin(axis)).translate(0,-ELBOW,0);
    }

    private static Vec3f armAngles(boolean left,float pulse) {
        return left ? new Vec3f(-2.91f-pulse,-.10f,.42f+pulse*.54f)
                : new Vec3f(-2.88f+pulse,.10f,-.40f+pulse*.59f);
    }

    private static float armBend(boolean left,float pulse) {
        return left ? -.34f-pulse : -.38f+pulse;
    }

    private static float tremor(float clock) {
        return Mth.sin(clock*2.38f)*.020f+Mth.sin(clock*1.71f)*.009f;
    }

    private static final class ChargePose implements IAnimation {
        private final AbstractClientPlayer player;
        private float previous, amount;
        private int renderTick=Integer.MIN_VALUE;
        private PalmSample palms;

        ChargePose(AbstractClientPlayer player) {
            this.player=player;
        }

        private boolean eligible() {
            return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                    && !player.isSleeping() && !player.isPassenger() && !player.isFallFlying()
                    && !player.isSwimming();
        }

        @Override public boolean isActive() {
            // An active state wakes the track; keep one final frame for interpolation on release.
            return eligible() && (StormControls.rechargeAction(player) || amount>0 || previous>0);
        }

        @Override public void tick() {
            previous=amount;
            amount=StormControls.rechargeAction(player)
                    ? Math.min(1f,amount+ENTER_STEP) : Math.max(0f,amount-EXIT_STEP);
        }

        @Override public void setupAnim(float delta) {}

        @Override public FirstPersonMode getFirstPersonMode(float delta) {
            return FirstPersonMode.VANILLA;
        }

        float weight(float delta) {
            if (!eligible()) return 0f;
            float t=Mth.lerp(Mth.clamp(delta,0f,1f),previous,amount);
            return t*t*(3f-2f*t);
        }

        @Override
        public Vec3f get3DTransform(String part,TransformType type,float delta,Vec3f base) {
            if (FirstPersonMode.isFirstPersonPass()) return base;
            float w=weight(delta);
            if (w<=0) return base;
            float clock=player.tickCount+delta;
            float breath=Mth.sin(clock*.37f);
            float pulse=tremor(clock);

            if (type==TransformType.POSITION && ("rightArm".equals(part) || "leftArm".equals(part))) {
                // The vanilla pivot is below the head; lift the shoulders so the hands clear it.
                return new Vec3f(base.getX(),base.getY()-SHOULDER_LIFT*w,base.getZ());
            }
            if (type==TransformType.BEND) {
                // Optional PlayerAnimator bends add elbows/knees; the rotations below
                // also read cleanly on an unbent vanilla cuboid rig.
                return switch(part) {
                    case "rightArm","leftArm" -> blend(base,w,0,armBend("leftArm".equals(part),pulse),0);
                    case "rightLeg" -> blend(base,w,0,.75f,0);
                    case "leftLeg" -> blend(base,w,0,.58f,0);
                    default -> base;
                };
            }
            if (type!=TransformType.ROTATION) return base;
            return switch(part) {
                case "body" -> {
                    renderTick=player.tickCount;
                    yield blend(base,w,-.052f-breath*.018f,0,pulse*.34f);
                }
                // Lift both hands above the head, with an open V and small elbow flex.
                case "rightArm","leftArm" -> {
                    var arm=armAngles("leftArm".equals(part),pulse);
                    yield blend(base,w,arm.getX(),arm.getY(),arm.getZ());
                }
                // Both thighs lift and the lower legs trail, with one knee slightly higher.
                case "rightLeg" -> blend(base,w,-.44f,-.14f,.30f);
                case "leftLeg" -> blend(base,w,-.27f,.19f,-.29f);
                // Keep a little player look yaw without changing the actual camera.
                case "head" -> blend(base,w,-.12f-breath*.038f,base.getY()*.35f,-pulse*.30f);
                default -> base;
            };
        }

        private static Vec3f blend(Vec3f base,float weight,float x,float y,float z) {
            return new Vec3f(Mth.lerp(weight,base.getX(),x),Mth.lerp(weight,base.getY(),y),
                    Mth.lerp(weight,base.getZ(),z));
        }
    }
}
