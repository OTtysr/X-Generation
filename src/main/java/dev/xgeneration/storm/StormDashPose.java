package dev.xgeneration.storm;

import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Third-person animation only: dashing is supplied by the authoritative Storm snapshot. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class StormDashPose {
    private static final ResourceLocation ID=XGeneration.id("storm_thunder_dash_pose");
    // Above both Storm's hover (40) and its release/casting arm layer (41).
    private static final int PRIORITY=58;
    private static final float ENTER_STEP=.5f, EXIT_STEP=.26f;

    private StormDashPose() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(ID,PRIORITY,DashAnimation::new);
    }

    private static DashAnimation track(AbstractClientPlayer player) {
        var animation=PlayerAnimationAccess.getPlayerAssociatedData(player).get(ID);
        return animation instanceof DashAnimation dash ? dash : null;
    }

    /** Used by the local render regression to distinguish a packet from an applied root pose. */
    static boolean rendered(AbstractClientPlayer player) {
        DashAnimation dash=track(player);
        return dash!=null && dash.weight(1)>.03f && dash.renderTick>=player.tickCount-1;
    }

    /** Positive applied forward pitch (degrees), only from an actual third-person render. */
    static float lastLean(AbstractClientPlayer player) {
        DashAnimation dash=track(player);
        return dash!=null && rendered(player) ? dash.appliedLean : 0;
    }

    static float weight(AbstractClientPlayer player,float partialTick) {
        DashAnimation dash=track(player);
        return dash==null ? 0 : dash.weight(partialTick);
    }

    private static final class DashAnimation implements IAnimation {
        private final AbstractClientPlayer player;
        private float previous, amount, appliedLean;
        private int renderTick=Integer.MIN_VALUE;

        DashAnimation(AbstractClientPlayer player) { this.player=player; }

        private boolean eligible() {
            return player.isAlive() && !player.isRemoved() && !player.isSpectator()
                    && !player.isSleeping() && !player.isPassenger() && !player.isFallFlying();
        }

        private boolean dashing() {
            return eligible() && StormControls.dashing(player);
        }

        @Override
        public boolean isActive() {
            // PlayerAnimator only ticks active tracks, so the incoming state must wake a
            // zero-weight layer and one last interpolation tick must be retained on exit.
            return eligible() && (dashing() || amount>0 || previous>0);
        }

        @Override
        public void tick() {
            previous=amount;
            amount=dashing() ? Math.min(1f,amount+ENTER_STEP) : Math.max(0f,amount-EXIT_STEP);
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
            if (type!=TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()) return base;
            float w=weight(delta);
            if (w<=0) return base;
            float pitch=player.getViewXRot(delta);
            if (!Float.isFinite(pitch)) return base;
            float lean=Mth.clamp(72f+.85f*pitch,10f,146f);
            float rhythm=Mth.sin((player.tickCount+delta)*.36f);
            return switch (part) {
                // PlayerAnimator's body is the whole-model root; its torso is a different bone.
                // The vanilla yaw transform is already on the stack, hence minus root angle.
                case "body" -> {
                    float bodyYaw=Mth.rotLerp(delta,player.yBodyRotO,player.yBodyRot);
                    float toward=Mth.wrapDegrees(player.getViewYRot(delta)-bodyYaw);
                    if (!Float.isFinite(toward)) toward=0;
                    renderTick=player.tickCount;
                    appliedLean=lean*w;
                    yield blend(base,w,-lean*Mth.DEG_TO_RAD,-toward*Mth.DEG_TO_RAD,0);
                }
                case "head" -> blend(base,w,Mth.clamp(pitch-lean*.84f,-66f,38f)*Mth.DEG_TO_RAD,0,0);
                case "rightArm" -> blend(base,w,.51f+rhythm*.025f,-.07f,.15f);
                case "leftArm" -> blend(base,w,.60f-rhythm*.025f,.08f,-.16f);
                case "rightLeg" -> blend(base,w,-.29f+rhythm*.026f,-.02f,.048f);
                case "leftLeg" -> blend(base,w,.20f-rhythm*.026f,.02f,-.055f);
                default -> base;
            };
        }

        private static Vec3f blend(Vec3f base,float weight,float x,float y,float z) {
            return new Vec3f(Mth.lerp(weight,base.getX(),x),Mth.lerp(weight,base.getY(),y),
                    Mth.lerp(weight,base.getZ(),z));
        }
    }
}
