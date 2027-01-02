package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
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
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RenderHandEvent;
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
    private static final float LEVEL_TWO_ENTER=.18f, LEVEL_TWO_EXIT=.155f;
    private static final float PIXEL=1f/16f, HAND_TIP=10*PIXEL, ELBOW=4*PIXEL, SHOULDER_LIFT=2.9f;
    private static Matrix4f inverseView=new Matrix4f();
    private static Vec3 renderCamera=Vec3.ZERO;
    private static long renderPass;
    private static boolean renderingAbsorptionHands;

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

    static boolean charging(AbstractClientPlayer player) {
        return StormControls.rechargeAction(player) || StormLevelTwoWeatherFx.Client.absorbing(player);
    }

    static boolean primaryLeft(AbstractClientPlayer player) {
        return player.getMainArm()==HumanoidArm.LEFT;
    }

    static float weight(AbstractClientPlayer player,float partialTick) {
        var pose=track(player);
        return pose==null ? 0 : pose.weight(partialTick);
    }

    /** Use only the rendered arm for a visible third-person tether, never an inferred point. */
    static Vec3 renderedPalm(AbstractClientPlayer player,boolean left,float partialTick) {
        var pose=track(player);
        var sample=pose==null?null:pose.palms;
        if (sample==null || sample.pass()!=renderPass-1 || sample.tick()!=player.tickCount
                || Math.abs(sample.partialTick()-partialTick)>=.003f) return null;
        Vector3f hand=left ? sample.left() : sample.right();
        if (hand==null) return null;
        var point=inverseView.transformPosition(hand,new Vector3f());
        Vec3 world=renderCamera.add(point.x,point.y,point.z);
        return StormFx.finite(world) && world.distanceToSqr(player.position())<10 ? world : null;
    }

    /** Existing analytic fallback for legacy recharge effects and diagnostics, not new tethers. */
    static Vec3 palm(AbstractClientPlayer player,boolean left,float partialTick) {
        Vec3 rendered=renderedPalm(player,left,partialTick);
        if (rendered!=null) return rendered;
        var pose=track(player);
        float delta=Mth.clamp(partialTick,0f,1f);
        float spread=left?-.29f:.29f;
        ArmPose arm=pose==null ? legacyArm(left,player.tickCount+delta,0) : pose.arm(left,delta);
        float w=arm.weight;
        var angles=arm.angles;
        float x=Mth.lerp(w,-.15f,angles.getX());
        float y=w*angles.getY(), z=Mth.lerp(w,spread,angles.getZ());
        boolean slim="slim".equals(player.getModelName());
        var palm=new Matrix4f().rotateZYX(z,y,x);
        if (Helper.isBendEnabled()) bendPalm(palm,0,w*arm.bend);
        var model=palm.transformPosition(palmX(left,slim),HAND_TIP,0,new Vector3f());
        float yaw=Mth.rotLerp(delta,player.yBodyRotO,player.yBodyRot)*Mth.DEG_TO_RAD;
        double lateral=(model.x+(left?1:-1)*(5+arm.spread*w)*PIXEL)*.9375;
        double height=(1.501-model.y-((slim?2.5:2)-arm.lift*w)*PIXEL)*.9375;
        double forward=-model.z*.9375;
        return player.getPosition(delta).add(lateral*Mth.cos(yaw)-forward*Mth.sin(yaw),height,
                lateral*Mth.sin(yaw)+forward*Mth.cos(yaw));
    }

    static boolean renderingAbsorptionHands() { return renderingAbsorptionHands; }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class CaptureWorldMatrix {
        @SubscribeEvent
        public static void firstPersonHands(RenderHandEvent event) {
            var mc=Minecraft.getInstance();
            var actor=mc.player;
            if (actor==null || actor!=mc.getCameraEntity() || !mc.options.getCameraType().isFirstPerson()
                    || mc.options.hideGui || actor.isInvisible() || actor.isUsingItem()
                    || !actor.getMainHandItem().isEmpty() || !actor.getOffhandItem().isEmpty()
                    || FirstPersonMode.isFirstPersonPass()) return;
            var pose=track(actor);
            if (pose==null || !pose.levelTwoStyle) return;
            float delta=event.getPartialTick(), blend=pose.weight(delta);
            if (blend<=.006f) return;
            // Only the main-hand event submits the two empty arms; the off-hand event must not duplicate it.
            event.setCanceled(true);
            if (event.getHand()!=InteractionHand.MAIN_HAND) return;

            boolean isMainLeft=primaryLeft(actor);
            var renderer=(VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer();
            renderingAbsorptionHands=true;
            try {
                renderEmptyArm(renderer,event,actor,isMainLeft,true,blend);
                renderEmptyArm(renderer,event,actor,!isMainLeft,false,blend);
            } finally {
                renderingAbsorptionHands=false;
            }
        }

        private static void renderEmptyArm(VanillaHandInvoker renderer,RenderHandEvent event,AbstractClientPlayer actor,
                                           boolean left,boolean leading,float blend) {
            int side=left?-1:1;
            float time=actor.tickCount+event.getPartialTick();
            float breath=Mth.sin(time*.17f);
            var stack=event.getPoseStack();
            stack.pushPose();
            try {
                // Both palms rise into the upper side lanes, leaving the center of the view clear.
                // The offhand glides in and out from below, rather than popping into the first frame.
                stack.translate(-side*(.16f-(leading?.02f:0f))*blend,
                        (1.15f+(leading?.04f:-.016f)+breath*.008f)*blend-(leading?0:.69f*(1-blend)),
                        -(.24f+(leading?.022f:0f))*blend);
                stack.translate(side*.52f,-.56f,-.70f);
                stack.mulPose(Axis.YP.rotationDegrees(-side*13f*blend));
                stack.mulPose(Axis.XP.rotationDegrees(-(49f+(leading?3f:0f)+breath*1.3f)*blend));
                stack.mulPose(Axis.ZP.rotationDegrees(side*4f*blend));
                stack.translate(-side*.52f,.56f,.70f);
                renderer.xgeneration$renderPlayerArm(stack,event.getMultiBufferSource(),event.getPackedLight(),
                        event.getEquipProgress()*(1-blend),leading?event.getSwingProgress()*(1-blend):0f,
                        left ? HumanoidArm.LEFT : HumanoidArm.RIGHT);
            } finally {
                stack.popPose();
            }
        }

        @SubscribeEvent
        public static void afterEntities(RenderLevelStageEvent event) {
            if (event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES || ShaderCompat.shadowPass()) return;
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
            if (ShaderCompat.shadowPass()) return;
            var pose=track(player);
            if (pose==null || !pose.isActive() || FirstPersonMode.isFirstPersonPass()) return;
            var model=getParentModel();
            pose.palms=new PalmSample(model.leftArm.visible ? viewPalm(stack,player,model.leftArm,true) : null,
                    model.rightArm.visible ? viewPalm(stack,player,model.rightArm,false) : null,
                    renderPass,player.tickCount,delta);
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

    private record ArmPose(Vec3f angles,float bend,float lift,float spread,float weight) {}

    private static ArmPose legacyArm(boolean left,float clock,float weight) {
        float pulse=tremor(clock);
        return new ArmPose(armAngles(left,pulse),armBend(left,pulse),SHOULDER_LIFT,0,weight);
    }

    private static final class ChargePose implements IAnimation {
        private final AbstractClientPlayer player;
        private float previous, amount;
        private float lateral, priorLateral, lift=.72f, priorLift=.72f;
        private boolean levelTwoStyle;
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
            return eligible() && (charging(player) || amount>0 || previous>0);
        }

        @Override public void tick() {
            previous=amount;
            priorLateral=lateral;
            priorLift=lift;
            boolean absorbing=StormLevelTwoWeatherFx.Client.absorbing(player);
            if (absorbing) {
                levelTwoStyle=true;
                Vec3 cloud=StormLevelTwoWeatherFx.Client.chargeTarget(player);
                Vec3 direction=cloud==null ? player.getLookAngle()
                        : cloud.subtract(player.position().add(0,player.getBbHeight()*.86,0)).normalize();
                if (direction.lengthSqr()<.01) direction=player.getLookAngle();
                float yaw=player.yBodyRot*Mth.DEG_TO_RAD;
                float side=(float)(direction.x*Mth.cos(yaw)+direction.z*Mth.sin(yaw));
                lateral=Mth.lerp(.24f,lateral,Mth.clamp(side,-.70f,.70f));
                lift=Mth.lerp(.24f,lift,Mth.clamp((float)direction.y,.28f,1f));
            } else if (previous<=0 && amount<=0) {
                // Finish the current two-hand release before a different recharge clip can take over.
                levelTwoStyle=false;
            }
            boolean posing=absorbing || !levelTwoStyle && StormControls.rechargeAction(player);
            amount=posing ? Math.min(1f,amount+(levelTwoStyle ? LEVEL_TWO_ENTER : ENTER_STEP))
                    : Math.max(0f,amount-(levelTwoStyle ? LEVEL_TWO_EXIT : EXIT_STEP));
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

        ArmPose arm(boolean left,float delta) {
            float w=weight(delta), clock=player.tickCount+delta;
            if (!levelTwoStyle) return legacyArm(left,clock,w);
            float t=Mth.clamp(delta,0f,1f), side=Mth.lerp(t,priorLateral,lateral), up=Mth.lerp(t,priorLift,lift);
            float sign=left?1:-1;
            float breath=Mth.sin(clock*.17f);
            boolean leading=left==primaryLeft(player);
            // Hold a close U above the crown, not a wide V. Mild elbow flex and offset height keep
            // the silhouette alive, while narrow target tracking leaves both hands over the head.
            float pitch=-2.81f-.11f*up-(leading?.04f:0f)+.014f*breath;
            float yaw=-.14f*side+sign*(leading?.049f:.066f);
            float roll=sign*(.045f+(leading?.007f:0f)*breath)+.032f*side;
            float bend=-.245f-.055f*up-(leading?0f:.036f)+.018f*breath;
            return new ArmPose(new Vec3f(pitch,yaw,roll),bend,leading?3.38f:3.24f,.25f,w);
        }

        @Override
        public Vec3f get3DTransform(String part,TransformType type,float delta,Vec3f base) {
            if (FirstPersonMode.isFirstPersonPass()) return base;
            float w=weight(delta);
            if (w<=0) return base;
            if (levelTwoStyle) return levelTwoTransform(part,type,delta,base,w);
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

        private Vec3f levelTwoTransform(String part,TransformType type,float delta,Vec3f base,float w) {
            boolean left="leftArm".equals(part), arm=left || "rightArm".equals(part);
            if (arm) {
                ArmPose shape=arm(left,delta);
                if (type==TransformType.POSITION)
                    return new Vec3f(base.getX()+(left?1:-1)*shape.spread*shape.weight,
                            base.getY()-shape.lift*shape.weight,base.getZ());
                if (type==TransformType.BEND) return blend(base,shape.weight,0,shape.bend,0);
                if (type==TransformType.ROTATION) {
                    Vec3f a=shape.angles;
                    return blend(base,shape.weight,a.getX(),a.getY(),a.getZ());
                }
                return base;
            }

            float sign=primaryLeft(player)?1:-1;
            boolean trailing=(primaryLeft(player) && "rightLeg".equals(part))
                    || (!primaryLeft(player) && "leftLeg".equals(part));
            boolean leg="rightLeg".equals(part) || "leftLeg".equals(part);
            if (type==TransformType.BEND && leg) return blend(base,w,0,trailing?.27f:.05f,0);
            if (type!=TransformType.ROTATION) return base;
            float t=Mth.clamp(delta,0f,1f);
            float side=Mth.lerp(t,priorLateral,lateral), up=Mth.lerp(t,priorLift,lift);
            float breath=Mth.sin((player.tickCount+delta)*.14f);
            if ("body".equals(part)) {
                renderTick=player.tickCount;
                return blend(base,w,-.074f+.014f*breath,.070f*side,.053f*sign+.043f*side);
            }
            if ("head".equals(part))
                return blend(base,w,-.14f-.24f*up,.13f*side+base.getY()*.20f,-sign*.047f);
            if (leg) {
                float flare="leftLeg".equals(part)?-.065f:.065f;
                return blend(base,w,trailing?.215f+.027f*breath:-.055f-.018f*breath,
                        -.042f*sign,flare*(trailing?1.32f:.74f));
            }
            return base;
        }

        private static Vec3f blend(Vec3f base,float weight,float x,float y,float z) {
            return new Vec3f(Mth.lerp(weight,base.getX(),x),Mth.lerp(weight,base.getY(),y),
                    Mth.lerp(weight,base.getZ(),z));
        }
    }
}
