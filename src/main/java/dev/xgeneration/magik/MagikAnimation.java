package dev.xgeneration.magik;

import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonConfiguration;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;
import dev.kosmx.playerAnim.api.layered.ModifierLayer;
import dev.kosmx.playerAnim.api.layered.modifier.AbstractFadeModifier;
import dev.kosmx.playerAnim.api.layered.modifier.MirrorModifier;
import dev.kosmx.playerAnim.api.layered.modifier.SpeedModifier;
import dev.kosmx.playerAnim.core.data.KeyframeAnimation;
import dev.kosmx.playerAnim.core.util.Ease;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationAccess;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationRegistry;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * playerAnimator-powered 1st & 3rd person skeletal animation controller for Magik (秘客).
 *
 * Uses assets/xgeneration/player_animation/magik.json (GeckoLib / Blockbench standard format)
 * with independent `rightItem` wrist bone, dynamic `torso` twist, smooth `AbstractFadeModifier`
 * blending, `SpeedModifier` attack-speed scaling, left-hand `MirrorModifier`, and native
 * `FirstPersonMode.THIRD_PERSON_MODEL` (Better Combat 1.6+ style 1st-person sword slashes!).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class MagikAnimation {
    private static final ResourceLocation LAYER_ID = XGeneration.id("magik_anim");
    private static final ResourceLocation IDLE_GREAT_ID = XGeneration.id("magik_idle_great");
    private static final ResourceLocation IDLE_LONG_ID = XGeneration.id("magik_idle_long");
    private static final ResourceLocation BC_SLAM = new ResourceLocation("bettercombat", "two_handed_slam");
    private static final ResourceLocation BC_STAB = new ResourceLocation("bettercombat", "one_handed_stab");

    // PlayerAnimator owns this layer for the lifetime of exactly one player model.
    // A respawn or a preview entity can reuse a numeric entity ID.
    private static final class PlayerTrack extends ModifierLayer<IAnimation> {
        final AbstractClientPlayer owner;
        final MirrorModifier mirror = new MirrorModifier(false);
        final SpeedModifier speed = new SpeedModifier(1f);
        boolean playingAction;
        int idleMode;
        long comboUntil;

        PlayerTrack(AbstractClientPlayer owner) {
            this.owner = owner;
            addModifierLast(mirror);
            addModifierLast(speed);
        }

        @Override public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            // At the layer boundary this is the pose calculated by vanilla / lower layers.
            // A standing torso track with crouched hips can split the waist. Keep the full
            // sneak skeleton, including shoulder pivots, and layer only the grip and swing.
            if (owner.isCrouching() && !FirstPersonMode.isFirstPersonPass() && keepCrouchBase(part, type)) {
                return base;
            }
            return super.get3DTransform(part, type, delta, base);
        }
    }

    private static final Set<MagikMotion> OBSERVED = ConcurrentHashMap.newKeySet();
    private static volatile boolean rendererSeen;
    private static volatile boolean posedThird;
    private static volatile boolean posedFirst;

    static boolean keepCrouchBase(String part, TransformType type) {
        return switch (part) {
            case "rightArm", "leftArm" -> type != TransformType.ROTATION && type != TransformType.BEND;
            case "rightItem", "leftItem" -> false;
            default -> true;
        };
    }

    private MagikAnimation() {}

    static boolean rendererSeen() { return rendererSeen; }
    static boolean posedThird() { return posedThird; }
    static boolean posedFirst() { return posedFirst; }
    static boolean observed(MagikMotion m) { return OBSERVED.contains(m); }

    static boolean hasCurves(MagikMotion m) {
        if (m == null || m == MagikMotion.STOP || m == MagikMotion.ARMOR_PULSE) return false;
        if (swordAction(m) && PlayerAnimationRegistry.getAnimation(cameraId(m)) == null) return false;
        return PlayerAnimationRegistry.getAnimation(animId(m)) != null;
    }

    private static ResourceLocation animId(MagikMotion m) {
        return XGeneration.id("magik_" + m.name().toLowerCase(Locale.ROOT));
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent e) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 42, PlayerTrack::new);
        }
    }

    private static PlayerTrack trackFor(AbstractClientPlayer player) {
        IAnimation raw = PlayerAnimationAccess.getPlayerAssociatedData(player).get(LAYER_ID);
        return raw instanceof PlayerTrack track ? track : null;
    }

    static void accept(MagikNet.Motion packet) {
        ClientLevel lvl = Minecraft.getInstance().level;
        if (lvl == null || !lvl.dimension().location().equals(packet.dimension())) return;
        MagikMotion m = packet.motion();
        Entity ent = lvl.getEntity(packet.id());
        if (!(ent instanceof AbstractClientPlayer p)) return;
        PlayerTrack track = trackFor(p);
        if (track == null) return;

        if (m == MagikMotion.STOP) {
            track.comboUntil = 0;
            track.playingAction = false;
            track.idleMode = 0;
            track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.OUTSINE), null);
            return;
        }

        OBSERVED.add(m);
        if (m == MagikMotion.ARMOR_PULSE) return;
        // When Better Combat is installed, NEVER override Better Combat's own sword poses/swings/charges!
        if (MagikControls.betterCombat()) {
            switch (m) {
                case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, LONG_CUT_A, LONG_CUT_B, LONG_THRUST, LONG_LOW_CUT,
                     GREAT_CHARGE, LONG_CHARGE, DRAW_GREAT, DRAW_LONG, SHEATHE -> { return; }
                default -> {}
            }
        }

        track.mirror.setEnabled(p.getMainArm() == HumanoidArm.LEFT);

        int duration = packet.duration();
        track.comboUntil = 0;
        if (m == MagikMotion.COMBO) {
            // Two cuts per loop. Magik adds three ticks of recovery to the packet.
            duration = Math.max(1, packet.interval()) * 2;
            track.comboUntil = lvl.getGameTime() + Math.max(1, packet.duration() - 3);
        }
        playAction(track, m, duration);
    }

    private static boolean swordAction(MagikMotion motion) {
        return switch (motion) {
            case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, GREAT_CHARGE, GREAT_RELEASE,
                 LONG_CUT_A, LONG_CUT_B, LONG_THRUST, LONG_LOW_CUT, LONG_CHARGE, DASH, COMBO -> true;
            default -> false;
        };
    }

    private static ResourceLocation cameraId(MagikMotion motion) {
        return XGeneration.id(animId(motion).getPath() + "_fp");
    }

    private static final class SwordPlayer extends KeyframeAnimationPlayer {
        private final KeyframeAnimationPlayer view;
        private final MagikBladeTrail trail;

        SwordPlayer(KeyframeAnimation animation, MagikMotion motion) {
            super(animation);
            trail = switch (motion) {
                case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, GREAT_RELEASE,
                     LONG_CUT_A, LONG_CUT_B, LONG_THRUST, LONG_LOW_CUT, COMBO, DASH -> new MagikBladeTrail(motion);
                default -> null;
            };
            KeyframeAnimation fp = PlayerAnimationRegistry.getAnimation(cameraId(motion));
            view = fp == null ? null : new KeyframeAnimationPlayer(fp);
        }

        // Both clips advance even when hidden, so switching F5 mid-swing keeps the same phase.
        @Override public void tick() {
            super.tick();
            if (view != null) view.tick();
        }

        @Override public void setupAnim(float delta) {
            super.setupAnim(delta);
            if (view != null) view.setupAnim(delta);
            if (trail != null) trail.phase = getCurrentTick() + delta;
        }

        @Override
        public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            if (view != null && FirstPersonMode.isFirstPersonPass())
                return view.get3DTransform(part, type, delta, base);
            return super.get3DTransform(part, type, delta, base);
        }
    }

    static MagikBladeTrail trail(AbstractClientPlayer player) {
        PlayerTrack layer = trackFor(player);
        if (layer == null || !layer.playingAction || !(layer.getAnimation() instanceof SwordPlayer action)
                || !action.isActive()) return null;
        return action.trail;
    }

    private static void playAction(PlayerTrack track, MagikMotion m, int durationTicks) {
        KeyframeAnimation anim = null;
        if (MagikControls.betterCombat()) {
            if (m == MagikMotion.GREAT_RELEASE) anim = PlayerAnimationRegistry.getAnimation(BC_SLAM);
            else if (m == MagikMotion.DASH) anim = PlayerAnimationRegistry.getAnimation(BC_STAB);
        }
        if (anim == null) anim = PlayerAnimationRegistry.getAnimation(animId(m));
        if (anim == null) return;

        boolean isCharge = (m == MagikMotion.GREAT_CHARGE || m == MagikMotion.LONG_CHARGE);
        if (isCharge) {
            track.speed.speed = 1.0f;
        } else {
            // GeckoLib one-shots expose their last playable index, not their total ticks.
            // The normal sword contact keys are at tick 6 / tick 2 (22 / 9 tick clips).
            boolean normalCut = switch (m) {
                case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, LONG_CUT_A, LONG_CUT_B, LONG_THRUST, LONG_LOW_CUT -> true;
                default -> false;
            };
            float clipTicks = Math.max(4f, anim.endTick + (normalCut ? 1 : 0));
            float targetTicks = Math.max(2f, durationTicks);
            track.speed.speed = Mth.clamp(clipTicks / targetTicks, 0.55f, 2.6f);
        }

        boolean showLeftInFirstPerson = switch (m) {
            case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, GREAT_CHARGE, GREAT_RELEASE, DRAW_GREAT,
                 SHEATHE, GATE_OPEN, GATE_STEP, GATE_DEMON, DEMON_CALL,
                 FORM_IN, FORM_OUT -> true;
            default -> false;
        };

        int fadeTicks = switch (m) {
            case GREAT_SWEEP, GREAT_RETURN, GREAT_OVERHEAD, LONG_CUT_A, LONG_CUT_B, LONG_THRUST, LONG_LOW_CUT,
                 GREAT_RELEASE, DASH, COMBO -> 1;
            default -> 3;
        };

        KeyframeAnimationPlayer playerAnim = swordAction(m) && anim == PlayerAnimationRegistry.getAnimation(animId(m))
                ? new SwordPlayer(anim, m) : new KeyframeAnimationPlayer(anim);
        playerAnim.setFirstPersonMode(FirstPersonMode.THIRD_PERSON_MODEL)
            .setFirstPersonConfiguration(new FirstPersonConfiguration(true, showLeftInFirstPerson, true, false));

        track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), playerAnim);
        track.playingAction = true;
        track.idleMode = 0;
        posedThird = true;
        posedFirst = true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel world = mc.level;
        if (world == null) return;
        long now = world.getGameTime();

        if (mc.player != null && !rendererSeen) {
            rendererSeen = !world.getEntitiesOfClass(Magik.Demon.class, mc.player.getBoundingBox().inflate(20),
                x -> mc.getEntityRenderDispatcher().getRenderer(x) instanceof MagikDemonRenderer).isEmpty();
        }

        for (AbstractClientPlayer p : world.players()) {
            PlayerTrack track = trackFor(p);
            if (track == null) continue;
            boolean eligible = Magik.powered(p) && p.isAlive() && !p.isSleeping() && !p.isPassenger();
            int swordMode = eligible ? Magik.sword(p.getMainHandItem()) : 0;

            track.mirror.setEnabled(p.getMainArm() == HumanoidArm.LEFT);

            // Vanilla allows the shoulders to trail the look direction while standing
            // still. The first-person player model inherits that offset and can swing
            // entirely off-screen after turning. Only align the visual body, never the camera.
            if (eligible && swordMode != 0 && track.playingAction && track.getAnimation() instanceof SwordPlayer) {
                p.yBodyRot = p == mc.player ? p.getYRot() : p.yHeadRot;
            }

            if (track.comboUntil != 0) {
                if (eligible && swordMode == 2 && now < track.comboUntil) continue;
                track.comboUntil = 0;
                track.playingAction = false;
                track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(2, Ease.OUTSINE), null);
            }

            // If an action animation is still running, let it finish cleanly
            if (track.playingAction) {
                IAnimation cur = track.getAnimation();
                if (cur != null && cur.isActive() && eligible) {
                    continue;
                }
                track.playingAction = false;
            }

            // When Better Combat is installed, let Better Combat own Magik's sword idle guard stances!
            if (MagikControls.betterCombat()) {
                if (track.idleMode != 0 || (track.getAnimation() != null && track.getAnimation().isActive())) {
                    track.idleMode = 0;
                    track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.OUTSINE), null);
                }
                continue;
            }

            // Manage 3rd-person heroic idle guard stances (1st-person stays clean VANILLA!)
            if (swordMode > 0) {
                if (track.idleMode != swordMode || track.getAnimation() == null || !track.getAnimation().isActive()) {
                    KeyframeAnimation idleAnim = PlayerAnimationRegistry.getAnimation(swordMode == 1 ? IDLE_GREAT_ID : IDLE_LONG_ID);
                    if (idleAnim != null) {
                        track.speed.speed = 1.0f;
                        KeyframeAnimationPlayer idlePlayer = new KeyframeAnimationPlayer(idleAnim)
                            .setFirstPersonMode(FirstPersonMode.VANILLA);
                        track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(4, Ease.OUTSINE), idlePlayer);
                        track.idleMode = swordMode;
                        posedThird = true;
                    }
                }
            } else if (track.idleMode != 0 || (track.getAnimation() != null && track.getAnimation().isActive())) {
                track.idleMode = 0;
                track.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(4, Ease.OUTSINE), null);
            }
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        OBSERVED.clear();
        rendererSeen = false;
        posedThird = false;
        posedFirst = false;
    }
}
