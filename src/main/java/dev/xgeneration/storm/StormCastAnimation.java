package dev.xgeneration.storm;

import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.api.layered.modifier.MirrorModifier;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** A per-player, third-person arm layer for the server-confirmed Storm cast. */
final class StormCastAnimation {
    static final ResourceLocation LAYER_ID = XGeneration.id("storm_cast_anim");
    private static final ResourceLocation START_CLIP = XGeneration.id("storm_cast_start");
    private static final ResourceLocation HOLD_CLIP = XGeneration.id("storm_cast_hold");
    private static final ResourceLocation RELEASE_CLIP = XGeneration.id("storm_cast_release");
    private static final ResourceLocation LEFT_START_CLIP = XGeneration.id("storm_cast_left_start");
    private static final ResourceLocation LEFT_HOLD_CLIP = XGeneration.id("storm_cast_left_hold");
    private static final ResourceLocation LEFT_RELEASE_CLIP = XGeneration.id("storm_cast_left_release");
    private static final ResourceLocation LEFT_PULSE_CLIP = XGeneration.id("storm_cast_left_pulse");
    private static final int IDLE = -1, START = 0, HOLD = 1, RELEASE = 2, CANCEL = 3;
    private static final int LEFT_START = 4, LEFT_HOLD = 5, LEFT_RELEASE = 6, LEFT_CANCEL = 7, LEFT_PULSE = 8;
    private static final int START_TICKS = 8, RELEASE_TICKS = 9, LEFT_PULSE_TICKS = 12;

    private StormCastAnimation() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent event) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 41, PlayerTrack::new);
        }
    }

    private static PlayerTrack trackFor(AbstractClientPlayer player) {
        var raw = PlayerAnimationAccess.getPlayerAssociatedData(player).get(LAYER_ID);
        return raw instanceof PlayerTrack track ? track : null;
    }

    static int animationPhase(AbstractClientPlayer player) {
        PlayerTrack track = trackFor(player);
        return track == null ? IDLE : track.vortex.active() ? track.vortex.animationPhase() : track.phase;
    }

    // Called by the client packet handler after validating packet dimension, on the client thread.
    static void receive(int entityId, int phase) {
        var level = Minecraft.getInstance().level;
        if (level == null || !(level.getEntity(entityId) instanceof AbstractClientPlayer player)) return;
        PlayerTrack track = trackFor(player);
        if (track != null) track.receive(phase);
    }

    static void receiveVortex(int entityId,int motion) {
        var level=Minecraft.getInstance().level;
        if (level==null || !(level.getEntity(entityId) instanceof AbstractClientPlayer player)) return;
        PlayerTrack track=trackFor(player);
        if (track!=null) track.receiveVortex(motion);
    }

    private static final class PlayerTrack extends ModifierLayer<IAnimation> {
        private final AbstractClientPlayer owner;
        private final MirrorModifier mirror = new MirrorModifier(false);
        private final StormVortexGesture vortex = new StormVortexGesture();
        private int phase = IDLE;
        private int age;
        // Retain the arm mask through fade-out, after phase has returned to IDLE.
        private boolean rightArmOnly, mirroredLightning;

        PlayerTrack(AbstractClientPlayer owner) {
            this.owner = owner;
            addModifierLast(mirror);
        }

        private void updateLightningHand() {
            // Storm's left input normally uses a right-arm clip. Only a live lightning beam
            // mirrors that clip; right-click attacks and existing wind gestures stay authored.
            if ((phase == LEFT_START || phase == LEFT_HOLD) && StormPhoton.channeling(owner.getId())) {
                mirroredLightning = owner.getMainArm() == HumanoidArm.LEFT;
                mirror.setEnabled(mirroredLightning);
            }
        }

        private boolean eligible(boolean leftCast) {
            return owner.isAlive() && !owner.isRemoved() && !owner.isSpectator() && !owner.isSleeping()
                    && owner.getMainHandItem().isEmpty() && (leftCast || owner.getOffhandItem().isEmpty());
        }

        private boolean rightDominates() {
            // Finish both-arm poses and their short fade before adopting a one-arm pose.
            return vortex.active() || !rightArmOnly && (phase != IDLE || super.isActive());
        }

        void receiveVortex(int motion) {
            if (!eligible(false)) {
                vortex.cancel();
                return;
            }
            if (vortex.receive(motion) && motion!=CANCEL) fadeToBase();
        }

        void receive(int motion) {
            if (!eligible(motion >= LEFT_START)) {
                fadeToBase();
                return;
            }
            if (motion >= LEFT_START && motion <= LEFT_PULSE && rightDominates()) return;
            switch (motion) {
                case START -> {
                    vortex.cancel();
                    if (phase != START && !play(START, START_CLIP, 2)) play(HOLD, HOLD_CLIP, 2);
                }
                case HOLD -> {
                    // A heartbeat is also a snapshot for an observer who first tracks a held cast.
                    // Let it take priority over a left animation; don't restart a right animation.
                    if (phase == IDLE || rightArmOnly) play(HOLD, HOLD_CLIP, 2);
                }
                case RELEASE -> {
                    if (phase != RELEASE && !play(RELEASE, RELEASE_CLIP, 2)) fadeToBase();
                }
                case CANCEL -> {
                    if (!rightArmOnly) fadeToBase();
                }
                case LEFT_START -> {
                    if (phase != LEFT_START && !play(LEFT_START, LEFT_START_CLIP, 2))
                        play(LEFT_HOLD, LEFT_HOLD_CLIP, 2);
                }
                case LEFT_HOLD -> {
                    if (phase == IDLE) play(LEFT_HOLD, LEFT_HOLD_CLIP, 2);
                }
                case LEFT_RELEASE -> {
                    if (phase != LEFT_RELEASE && !play(LEFT_RELEASE, LEFT_RELEASE_CLIP, 2)) fadeToBase();
                }
                case LEFT_CANCEL -> {
                    if (rightArmOnly) fadeToBase();
                }
                case LEFT_PULSE -> play(LEFT_PULSE, LEFT_PULSE_CLIP, 1);
                default -> { }
            }
        }

        private boolean play(int motion, ResourceLocation clipId, int fadeTicks) {
            var clip = PlayerAnimationRegistry.getAnimation(clipId);
            if (clip == null) return false;
            if (motion != LEFT_RELEASE) {
                mirroredLightning = (motion == LEFT_START || motion == LEFT_HOLD) && StormPhoton.channeling(owner.getId())
                        && owner.getMainArm() == HumanoidArm.LEFT;
                mirror.setEnabled(mirroredLightning);
            }
            var animation = new KeyframeAnimationPlayer(clip).setFirstPersonMode(FirstPersonMode.VANILLA);
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), animation);
            phase = motion;
            rightArmOnly = motion >= LEFT_START;
            updateLightningHand();
            age = 0;
            return true;
        }

        private void fadeToBase() {
            if (phase == IDLE) return;
            phase = IDLE;
            age = 0;
            replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.OUTSINE), null);
        }

        @Override
        public boolean isActive() {
            // The authored clip can finish one tick before our scheduled phase transition.
            // Keep the track ticking until the transition, even if that clip is inactive.
            return vortex.active() || phase != IDLE || super.isActive();
        }

        @Override
        public void tick() {
            super.tick();
            if (vortex.active()) {
                if (!eligible(false)) vortex.cancel();
                vortex.tick();
            }
            if (phase == IDLE) return;
            if (!eligible(rightArmOnly)) {
                fadeToBase();
                return;
            }
            // Each finite clip advances the same age counter once per model tick.
            if (phase == START || phase == LEFT_START) {
                if (++age >= START_TICKS) {
                    if (phase == START) {
                        if (!play(HOLD, HOLD_CLIP, 1)) fadeToBase();
                    } else if (!play(LEFT_HOLD, LEFT_HOLD_CLIP, 1)) fadeToBase();
                }
            } else if (phase == RELEASE || phase == LEFT_RELEASE || phase == LEFT_PULSE) {
                if (++age >= (phase == LEFT_PULSE ? LEFT_PULSE_TICKS : RELEASE_TICKS)) fadeToBase();
            }
        }

        @Override
        public FirstPersonMode getFirstPersonMode(float delta) {
            return FirstPersonMode.VANILLA;
        }

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            // Keep the lower body, shoulder placement, camera and first person untouched.
            if (FirstPersonMode.isFirstPersonPass()) return base;
            boolean right = "rightArm".equals(part), left = "leftArm".equals(part);
            if (!right && !left) return base;
            if (type == TransformType.ROTATION) {
                updateLightningHand();
                if (!rightArmOnly || (mirroredLightning ? left : right))
                    base=super.get3DTransform(part,type,delta,base);
            } else if (type!=TransformType.BEND) return base;
            return vortex.transform(left,type,delta,base);
        }
    }
}
