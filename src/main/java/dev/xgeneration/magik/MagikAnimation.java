package dev.xgeneration.magik;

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

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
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
    private static final ResourceLocation BC_SLASH_R = new ResourceLocation("bettercombat", "one_handed_slash_horizontal_right");
    private static final ResourceLocation BC_SLASH_L = new ResourceLocation("bettercombat", "one_handed_slash_horizontal_left");

    private record ComboCue(long start, int ticks, int interval) {}

    private static final class PlayerTrack {
        final ModifierLayer<IAnimation> layer;
        final MirrorModifier mirror;
        final SpeedModifier speed;
        boolean playingAction;
        int idleMode; // 0 = none, 1 = greatsword, 2 = longsword
        ComboCue combo;
        int lastComboStep = -1;

        PlayerTrack(ModifierLayer<IAnimation> layer, MirrorModifier mirror, SpeedModifier speed) {
            this.layer = layer;
            this.mirror = mirror;
            this.speed = speed;
        }
    }

    private static final Map<Integer, PlayerTrack> TRACKS = new HashMap<>();
    private static final Set<MagikMotion> OBSERVED = ConcurrentHashMap.newKeySet();
    private static volatile boolean rendererSeen;
    private static volatile boolean posedThird;
    private static volatile boolean posedFirst;
    private static ClientLevel world;

    private MagikAnimation() {}

    static boolean rendererSeen() { return rendererSeen; }
    static boolean posedThird() { return posedThird; }
    static boolean posedFirst() { return posedFirst; }
    static boolean observed(MagikMotion m) { return OBSERVED.contains(m); }

    static boolean hasCurves(MagikMotion m) {
        if (m == null || m == MagikMotion.STOP || m == MagikMotion.ARMOR_PULSE) return false;
        if (m == MagikMotion.COMBO) {
            return PlayerAnimationRegistry.getAnimation(animId(MagikMotion.LONG_CUT_A)) != null
                && PlayerAnimationRegistry.getAnimation(animId(MagikMotion.LONG_CUT_B)) != null;
        }
        return PlayerAnimationRegistry.getAnimation(animId(m)) != null;
    }

    private static ResourceLocation animId(MagikMotion m) {
        return XGeneration.id("magik_" + m.name().toLowerCase(Locale.ROOT));
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void client(FMLClientSetupEvent e) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(LAYER_ID, 42, player -> {
                ModifierLayer<IAnimation> layer = new ModifierLayer<>();
                MirrorModifier mirror = new MirrorModifier(false);
                SpeedModifier speed = new SpeedModifier(1.0f);
                layer.addModifierLast(mirror);
                layer.addModifierLast(speed);
                TRACKS.put(player.getId(), new PlayerTrack(layer, mirror, speed));
                return layer;
            });
        }
    }

    private static void checkWorld(ClientLevel level) {
        if (world != level) {
            TRACKS.clear();
            world = level;
        }
    }

    @SuppressWarnings("unchecked")
    private static PlayerTrack trackFor(AbstractClientPlayer p) {
        PlayerTrack t = TRACKS.get(p.getId());
        if (t != null) return t;
        IAnimation raw = PlayerAnimationAccess.getPlayerAssociatedData(p).get(LAYER_ID);
        if (raw instanceof ModifierLayer<?> ml) {
            ModifierLayer<IAnimation> layer = (ModifierLayer<IAnimation>) ml;
            MirrorModifier mirror = new MirrorModifier(p.getMainArm() == HumanoidArm.LEFT);
            SpeedModifier speed = new SpeedModifier(1.0f);
            layer.addModifierLast(mirror);
            layer.addModifierLast(speed);
            t = new PlayerTrack(layer, mirror, speed);
            TRACKS.put(p.getId(), t);
            return t;
        }
        return null;
    }

    static void accept(MagikNet.Motion packet) {
        ClientLevel lvl = Minecraft.getInstance().level;
        if (lvl == null || !lvl.dimension().location().equals(packet.dimension())) return;
        checkWorld(lvl);
        MagikMotion m = packet.motion();
        Entity ent = lvl.getEntity(packet.id());
        if (!(ent instanceof AbstractClientPlayer p)) return;
        PlayerTrack track = trackFor(p);
        if (track == null) return;

        if (m == MagikMotion.STOP) {
            track.combo = null;
            track.lastComboStep = -1;
            track.playingAction = false;
            track.idleMode = 0;
            track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.OUTSINE), null);
            return;
        }

        OBSERVED.add(m);
        if (m == MagikMotion.ARMOR_PULSE) return;
        // When Better Combat is installed, NEVER override Better Combat's own sword poses/swings/charges!
        if (MagikControls.betterCombat()) {
            switch (m) {
                case GREAT_SWEEP, LONG_CUT_A, LONG_CUT_B, GREAT_CHARGE, LONG_CHARGE,
                     DRAW_GREAT, DRAW_LONG, SHEATHE -> { return; }
                default -> {}
            }
        }

        track.mirror.setEnabled(p.getMainArm() == HumanoidArm.LEFT);

        if (m == MagikMotion.COMBO) {
            long start = lvl.getGameTime() - Math.max(0L, Math.min(2L, lvl.getGameTime() - packet.at()));
            track.combo = new ComboCue(start, Math.max(2, packet.duration()), Math.max(1, packet.interval()));
            track.lastComboStep = -1;
            triggerComboStep(track, 0, track.combo.interval());
            return;
        }

        track.combo = null;
        track.lastComboStep = -1;
        playAction(track, m, packet.duration());
    }

    private static void triggerComboStep(PlayerTrack track, int step, int interval) {
        KeyframeAnimation anim = null;
        if (MagikControls.betterCombat()) {
            anim = PlayerAnimationRegistry.getAnimation((step & 1) == 0 ? BC_SLASH_R : BC_SLASH_L);
        }
        if (anim == null) {
            MagikMotion cut = (step & 1) == 0 ? MagikMotion.LONG_CUT_A : MagikMotion.LONG_CUT_B;
            anim = PlayerAnimationRegistry.getAnimation(animId(cut));
        }
        if (anim == null) return;
        track.speed.speed = Mth.clamp(6.0f / Math.max(1, interval), 1.4f, 3.2f);
        KeyframeAnimationPlayer playerAnim = new KeyframeAnimationPlayer(anim)
            .setFirstPersonMode(FirstPersonMode.THIRD_PERSON_MODEL)
            .setFirstPersonConfiguration(new FirstPersonConfiguration(true, false, true, false));
        track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(1, Ease.OUTSINE), playerAnim);
        track.playingAction = true;
        track.idleMode = 0;
        track.lastComboStep = step;
        posedThird = true;
        posedFirst = true;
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
            float clipTicks = Math.max(4f, anim.endTick);
            float targetTicks = Math.max(4f, durationTicks);
            track.speed.speed = Mth.clamp(clipTicks / targetTicks, 0.55f, 2.6f);
        }

        boolean showLeftInFirstPerson = switch (m) {
            case GREAT_SWEEP, GREAT_CHARGE, GREAT_RELEASE, DRAW_GREAT,
                 SHEATHE, GATE_OPEN, GATE_STEP, GATE_DEMON, DEMON_CALL,
                 FORM_IN, FORM_OUT -> true;
            default -> false;
        };

        int fadeTicks = switch (m) {
            case GREAT_SWEEP, LONG_CUT_A, LONG_CUT_B, GREAT_RELEASE, DASH -> 1;
            default -> 3;
        };

        KeyframeAnimationPlayer playerAnim = new KeyframeAnimationPlayer(anim)
            .setFirstPersonMode(FirstPersonMode.THIRD_PERSON_MODEL)
            .setFirstPersonConfiguration(new FirstPersonConfiguration(true, showLeftInFirstPerson, true, false));

        track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(fadeTicks, Ease.OUTSINE), playerAnim);
        track.playingAction = true;
        track.idleMode = 0;
        posedThird = true;
        posedFirst = true;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        checkWorld(mc.level);
        if (world == null) return;
        long now = world.getGameTime();

        if (mc.player != null && !rendererSeen) {
            rendererSeen = !world.getEntitiesOfClass(Magik.Demon.class, mc.player.getBoundingBox().inflate(20),
                x -> mc.getEntityRenderDispatcher().getRenderer(x) instanceof MagikDemonRenderer).isEmpty();
        }

        for (AbstractClientPlayer p : world.players()) {
            PlayerTrack track = TRACKS.get(p.getId());
            boolean eligible = Magik.powered(p) && p.isAlive() && !p.isSleeping() && !p.isPassenger();
            int swordMode = eligible ? Magik.sword(p.getMainHandItem()) : 0;

            if (track == null) {
                if (swordMode > 0) track = trackFor(p);
                if (track == null) continue;
            }

            track.mirror.setEnabled(p.getMainArm() == HumanoidArm.LEFT);

            // Handle active multi-slash blink combo cadence
            if (track.combo != null) {
                long elapsed = now - track.combo.start();
                if (!eligible || elapsed >= track.combo.ticks()) {
                    track.combo = null;
                    track.lastComboStep = -1;
                } else {
                    int step = (int) (elapsed / Math.max(1, track.combo.interval()));
                    if (step != track.lastComboStep) {
                        triggerComboStep(track, step, track.combo.interval());
                    }
                    continue;
                }
            }

            // If an action animation is still running, let it finish cleanly
            if (track.playingAction) {
                IAnimation cur = track.layer.getAnimation();
                if (cur != null && cur.isActive() && eligible) {
                    continue;
                }
                track.playingAction = false;
            }

            // When Better Combat is installed, let Better Combat own Magik's sword idle guard stances!
            if (MagikControls.betterCombat()) {
                if (track.idleMode != 0 || (track.layer.getAnimation() != null && track.layer.getAnimation().isActive())) {
                    track.idleMode = 0;
                    track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(3, Ease.OUTSINE), null);
                }
                continue;
            }

            // Manage 3rd-person heroic idle guard stances (1st-person stays clean VANILLA!)
            if (swordMode > 0) {
                if (track.idleMode != swordMode || track.layer.getAnimation() == null || !track.layer.getAnimation().isActive()) {
                    KeyframeAnimation idleAnim = PlayerAnimationRegistry.getAnimation(swordMode == 1 ? IDLE_GREAT_ID : IDLE_LONG_ID);
                    if (idleAnim != null) {
                        track.speed.speed = 1.0f;
                        KeyframeAnimationPlayer idlePlayer = new KeyframeAnimationPlayer(idleAnim)
                            .setFirstPersonMode(FirstPersonMode.VANILLA);
                        track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(4, Ease.OUTSINE), idlePlayer);
                        track.idleMode = swordMode;
                        posedThird = true;
                    }
                }
            } else if (track.idleMode != 0 || (track.layer.getAnimation() != null && track.layer.getAnimation().isActive())) {
                track.idleMode = 0;
                track.layer.replaceAnimationWithFade(AbstractFadeModifier.standardFadeIn(4, Ease.OUTSINE), null);
            }
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut e) {
        checkWorld(null);
        OBSERVED.clear();
        rendererSeen = false;
        posedThird = false;
        posedFirst = false;
    }
}
