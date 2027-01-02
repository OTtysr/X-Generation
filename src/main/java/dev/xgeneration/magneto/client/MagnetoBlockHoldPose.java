package dev.xgeneration.magneto.client;

import com.mojang.math.Axis;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagnetoFlightSync;
import dev.xgeneration.forge.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Only the arms follow a confirmed block hold. No changes to root, camera, flight, inventory or movement. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT)
public final class MagnetoBlockHoldPose {
    private static final ResourceLocation TRACK = XGeneration.id("magneto_block_hold");
    private MagnetoBlockHoldPose() {}
    @Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT, bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        // Forge keys handlers by package, simple class name, method and event. Avoid GatherPose's Setup name collision.
        @SubscribeEvent public static void registerMagnetoBlockHoldPose(FMLClientSetupEvent e) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(TRACK, 48, Gesture::new);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGH)
    public static void hand(RenderHandEvent e) {
        Minecraft mc = Minecraft.getInstance();
        var p = mc.player;
        if (p == null || p != mc.getCameraEntity() || !mc.options.getCameraType().isFirstPerson() || mc.options.hideGui
                || p.isInvisible() || e.getHand() != InteractionHand.MAIN_HAND || !e.getItemStack().isEmpty()
                || FirstPersonMode.isFirstPersonPass()) return;
        var anim = PlayerAnimationAccess.getPlayerAssociatedData(p).get(TRACK);
        if (!(anim instanceof Gesture pose) || !pose.usable()) return;
        float t = e.getPartialTick(), w = pose.weight(t);
        if (w < .005f || (!pose.holding() && MagnetoGatherPose.weight(p,t) > .005f)) return;
        var stack = e.getPoseStack();
        HumanoidArm arm = p.getMainArm();
        int side = arm == HumanoidArm.RIGHT ? 1 : -1;
        e.setCanceled(true);
        stack.pushPose();
        try {
            // Lift from the side of the screen; leave the crosshair and the suspended blocks unobscured.
            float boost=MagnetoLevitationPose.boostArmGate(p,t);
            stack.translate(-side*.085f*w,(.25f+.06f*boost)*w,-(.06f+.12f*boost)*w);
            stack.translate(side*.52f,-.56f,-.70f);
            stack.mulPose(Axis.ZP.rotationDegrees(side*11f*w));
            stack.mulPose(Axis.XP.rotationDegrees(-16f*w));
            stack.translate(-side*.52f,.56f,.70f);
            ((VanillaHandInvoker)mc.getEntityRenderDispatcher().getItemInHandRenderer()).xgeneration$renderPlayerArm(
                    stack,e.getMultiBufferSource(),e.getPackedLight(),e.getEquipProgress()*(1f-.55f*w),
                    e.getSwingProgress()*(1f-w),arm);
        } finally { stack.popPose(); }
    }

    static float grip(AbstractClientPlayer p,float t) {
        var anim=PlayerAnimationAccess.getPlayerAssociatedData(p).get(TRACK);
        return anim instanceof Gesture pose && pose.usable()?pose.weight(t):0;
    }
    private static final class Gesture implements IAnimation {
        private final AbstractClientPlayer p;
        private float old, current;
        Gesture(AbstractClientPlayer p) { this.p=p; }
        boolean usable() {
            return p.isAlive() && !p.isRemoved() && !p.isSpectator() && !p.isSleeping() && !p.isSwimming()
                    && !p.isFallFlying() && !p.isPassenger() && !p.isUsingItem();
        }
        boolean holding() { return usable() && MagnetoBlockControlClient.isHolding(p); }
        @Override public boolean isActive() { return usable() && (old>0 || current>0 || holding()); }
        @Override public void tick() {
            old=current;
            current=holding()?Math.min(1f,current+.19f):Math.max(0f,current-.21f);
        }
        float weight(float t) {
            float w=Mth.lerp(Mth.clamp(t,0,1),old,current);
            return w*w*(3-2*w);
        }
        @Override public void setupAnim(float t) {}
        @Override public FirstPersonMode getFirstPersonMode(float t) { return FirstPersonMode.VANILLA; }
        @Override public Vec3f get3DTransform(String bone, TransformType type, float t, Vec3f base) {
            if (!usable() || FirstPersonMode.isFirstPersonPass()) return base;
            boolean right="rightArm".equals(bone);
            if (!right && !"leftArm".equals(bone)) return base;
            boolean lead=right==(p.getMainArm()==HumanoidArm.RIGHT);
            float side=right?1f:-1f, w=weight(t);
            if (!lead && !p.getOffhandItem().isEmpty()) return base;
            if (type==TransformType.BEND) return new Vec3f(Mth.lerp(w,base.getX(),0),
                    Mth.lerp(w,base.getY(),lead?-.22f:-.46f),base.getZ());
            if (type!=TransformType.ROTATION || w<=0) return base;
            float aim=Mth.clamp(p.getViewXRot(t)*Mth.DEG_TO_RAD,-1f,1f);
            float breath=Mth.sin((p.tickCount+t)*.13f)*.012f;
            int mode=MagnetoFlightSync.clientMode(p);
            if(mode>0 && mode!=5){
                return new Vec3f(Mth.lerp(w,base.getX(),(lead?-1.55f:-1.07f)+aim*(lead?.8f:.45f)+breath),
                        Mth.lerp(w,base.getY(),side*(lead?.08f:-.12f)),
                        Mth.lerp(w,base.getZ(),side*(lead?.22f:.64f)));
            }
            // Open leading palm toward the cluster; the lower, braced support arm never mirrors a punch.
            return new Vec3f(Mth.lerp(w,base.getX(), (lead?-1.37f:-.61f) + aim*(lead?.46f:.16f) + breath),
                    Mth.lerp(w,base.getY(),side*(lead?.02f:-.15f)),
                    Mth.lerp(w,base.getZ(),side*(lead?.30f:.55f)));
        }
    }
}
