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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.UseAnim;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** One third-person upper-arm gesture for a confirmed wind curtain, not a new power state. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class StormWindCurtainPose {
    static final ResourceLocation LAYER_ID = XGeneration.id("storm_wind_curtain_pose");
    private static final float HOLD_END = 7.3f;
    private static final int RELEASE_TICKS = 3;

    private StormWindCurtainPose() {}

    @SubscribeEvent
    public static void setup(FMLClientSetupEvent event) {
        // Flight is 40 and elemental cast is 41. Their untouched joints still pass through this layer.
        PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 42, Gesture::new);
    }

    static float animationAge(AbstractClientPlayer player, float delta) {
        var layer = PlayerAnimationAccess.getPlayerAssociatedData(player).get(LAYER_ID);
        return layer instanceof Gesture gesture ? gesture.age(delta) : -1;
    }

    private static final class Gesture implements IAnimation {
        private final AbstractClientPlayer owner;
        private boolean confirmed;
        private long start = Long.MIN_VALUE;
        private long release = Long.MIN_VALUE;

        private Gesture(AbstractClientPlayer owner) {
            this.owner = owner;
        }

        private boolean eligible() {
            return owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && !owner.isSleeping()
                    && !owner.isPassenger() && !owner.isSwimming() && !owner.isFallFlying();
        }

        @Override
        public boolean isActive() {
            // AnimationStack only ticks active layers: a positive authoritative timer starts it;
            // keep one extra tick after expiry to observe the falling edge.
            return eligible() && (confirmed || StormControls.curtainTicks(owner) > 0);
        }

        @Override
        public void tick() {
            long now = owner.level().getGameTime();
            if (StormControls.curtainTicks(owner) > 0) {
                // A renewed lease is not a new cast; a momentary dropped snapshot only fades/rejoins.
                if (!confirmed || (release != Long.MIN_VALUE && now - release >= RELEASE_TICKS)) {
                    confirmed = true;
                    start = now;
                }
                release = Long.MIN_VALUE;
            } else if (confirmed) {
                if (release == Long.MIN_VALUE) release = now;
                if (now - release >= RELEASE_TICKS) {
                    confirmed = false;
                    start = Long.MIN_VALUE;
                }
            }
        }

        private float age(float delta) {
            if (!confirmed || start == Long.MIN_VALUE) return -1;
            return owner.level().getGameTime() - start + Mth.clamp(delta, 0f, 1f);
        }

        @Override public void setupAnim(float delta) {}
        @Override public FirstPersonMode getFirstPersonMode(float delta) { return FirstPersonMode.VANILLA; }

        private boolean busy(boolean right, float delta) {
            InteractionHand hand = right == (owner.getMainArm() == HumanoidArm.RIGHT)
                    ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (owner.swingingArm == hand && (owner.swinging || owner.getAttackAnim(delta) > .045f)) return true;
            int cast = StormCastAnimation.animationPhase(owner);
            if (cast >= 0 && (cast < 4 || right)) return true;
            if (!owner.isUsingItem()) return false;
            UseAnim use = owner.getUseItem().getUseAnimation();
            return owner.getUsedItemHand() == hand || use == UseAnim.BOW || use == UseAnim.CROSSBOW;
        }

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            if (type != TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()) return base;
            boolean right = "rightArm".equals(part);
            if (!right && !"leftArm".equals(part) || busy(right, delta)) return base;
            float time = age(delta);
            if (time < 0) return base;
            float sign = right ? 1 : -1;
            float weight = release == Long.MIN_VALUE ? 1
                    : 1 - smooth((owner.level().getGameTime() - release + delta) / RELEASE_TICKS);
            // Readable from behind: spread briefly, push both hands forward/out, and keep them braced.
            if (time < 2.7f) {
                return blend(base, weight * smooth(time / 2.7f), -.53f, .10f * sign, .82f * sign);
            }
            if (time < 5.1f) {
                float push = smooth((time - 2.7f) / 2.4f);
                return blend(base, weight, Mth.lerp(push, -.53f, -1.47f), Mth.lerp(push, .10f, .26f) * sign,
                        Mth.lerp(push, .82f, .36f) * sign);
            }
            if (time < HOLD_END) {
                float settle = smooth((time - 5.1f) / (HOLD_END - 5.1f));
                return blend(base, weight, Mth.lerp(settle, -1.47f, -1.31f), Mth.lerp(settle, .26f, .20f) * sign,
                        Mth.lerp(settle, .36f, .43f) * sign);
            }
            return blend(base, weight, -1.31f, .20f * sign, .43f * sign);
        }
    }

    private static float smooth(float progress) {
        float t = Mth.clamp(progress, 0f, 1f);
        return t * t * (3 - 2 * t);
    }

    private static Vec3f blend(Vec3f base, float weight, float x, float y, float z) {
        return new Vec3f(Mth.lerp(weight, base.getX(), x), Mth.lerp(weight, base.getY(), y),
                Mth.lerp(weight, base.getZ(), z));
    }
}
