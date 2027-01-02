package dev.xgeneration.deadpool.engine;

import dev.xgengine.ability.AbilityController;
import dev.xgengine.ability.AbilitySpec;
import dev.xgengine.action.EngineAbilityActionRunner;
import dev.xgengine.action.EngineActionAsset;
import dev.xgengine.action.EngineActionSession;
import dev.xgengine.core.EngineId;
import dev.xgengine.sound.EngineSoundRuntime;
import dev.xgeneration.XGeneration;
import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.combat.SkeletalContact;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.r6.R6BoneCollider;
import dev.xgeneration.weapon.DeadpoolKatana;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * Authoritative server coordinator for Deadpool's full XG ModEngine 0.26.0 integration.
 * Runs one {@link ActionLibrary.Session} (AbilityController + EngineAbilityActionRunner) and
 * {@link EngineSoundRuntime} per active Deadpool player on a single server tick clock.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class DeadpoolEngine {
    private static final Map<UUID, ActorRuntime> ACTORS = new HashMap<>();

    private DeadpoolEngine() {}

    public static void init() {
        DeadpoolEngineNet.register();
    }

    /** Handles a verified C2S ability intent packet (client sends ONLY ability + PRESS/RELEASE/CANCEL + optional 8-way dir). */
    public static void handleClientIntent(ServerPlayer player, EngineId ability, AbilityController.Input input) {
        handleClientIntent(player, ability, input, 0);
    }

    public static void handleClientIntent(ServerPlayer player, EngineId ability, AbilityController.Input input, int dir8) {
        if (player == null || !player.isAlive() || player.isSpectator() || !Deadpool.powered(player)) return;
        if (Deadpool.isDowned(player)) return;
        ActorRuntime rt = runtimeFor(player);
        rt.handleInput(player, ability, input, dir8 & 7);
    }

    /** Server-side trigger for rack draw/stow animations (integrates DeadpoolRack with R6 V7.1 timeline). */
    public static void triggerRackAction(ServerPlayer player, boolean holsterSlot) {
        if (player == null || !player.isAlive() || !Deadpool.powered(player) || Deadpool.isDowned(player)) return;
        ActorRuntime rt = runtimeFor(player);
        rt.rackHolsterRequested = holsterSlot;
        rt.handleInput(player, DeadpoolKit.ABILITY_RACK_DRAW, AbilityController.Input.PRESS, 0);
    }

    /** Server-side trigger for directional fast-heal focus action + Photon mist + spatial audio. */
    public static void triggerFastHealAction(ServerPlayer player) {
        if (player == null || !player.isAlive() || !Deadpool.powered(player) || Deadpool.isDowned(player)) return;
        ActorRuntime rt = runtimeFor(player);
        rt.handleInput(player, DeadpoolKit.ABILITY_FAST_HEAL, AbilityController.Input.PRESS, 0);
    }

    /** Server-side trigger for dual-pistol gunfire or reload on the engine timeline. */
    public static void triggerDualGunAction(ServerPlayer player, boolean reload) {
        if (player == null || !player.isAlive() || !Deadpool.powered(player) || Deadpool.isDowned(player)) return;
        ActorRuntime rt = runtimeFor(player);
        rt.reloadRequested = reload;
        rt.handleInput(player, DeadpoolKit.ABILITY_DUAL_GUN, AbilityController.Input.PRESS, 0);
    }

    /**
     * Queries whether the player's authoritative katana GUARD OBBs deflect an incoming bullet at {@code hitPos}.
     * When deflected inside {@code katana_deflect}, sets server tag {@code deadpool_deflect_parried} so
     * Ability Flow v2 immediately branches at {@code cutAt: 5} into {@code katana_riposte}!
     */
    public static boolean tryDeflectWithGuardObb(ServerPlayer player, Vec3 hitPos) {
        if (player == null) return false;
        ActorRuntime rt = ACTORS.get(player.getUUID());
        if (rt == null || rt.activeGuardBoxes.isEmpty()) return false;
        Vec3 pos = hitPos != null ? hitPos : player.getEyePosition().add(player.getViewVector(1.0F).scale(0.65));
        if (!DeadpoolCombat.guardBlocksPoint(rt.activeGuardBoxes, pos.x, pos.y, pos.z, 0.55)) return false;
        rt.deflectParried = true;
        return true;
    }

    /** Returns true while Deadpool is inside the combat-roll i-frame window. */
    public static boolean hasRollIframe(ServerPlayer player) {
        if (player == null) return false;
        ActorRuntime rt = ACTORS.get(player.getUUID());
        return rt != null && rt.session.tags().contains(DeadpoolKit.TAG_IFRAME);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onAttackWhileRolling(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!Deadpool.powered(player) || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        if (hasRollIframe(player)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        ActorRuntime rt = ACTORS.get(player.getUUID());
        if (!Deadpool.powered(player) || !player.isAlive() || player.isSpectator()) {
            if (rt != null) {
                rt.closeAndClear(player);
                ACTORS.remove(player.getUUID());
            }
            return;
        }
        if (rt == null) return;
        if (Deadpool.isDowned(player)) {
            rt.closeAndClear(player);
            ACTORS.remove(player.getUUID());
            return;
        }
        rt.tick(player);
    }

    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer target) {
            ActorRuntime rt = ACTORS.get(target.getUUID());
            if (rt != null) {
                DeadpoolEngineNet.syncStateTo(viewer, rt.buildStatePacket(target));
            }
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ActorRuntime rt = ACTORS.remove(player.getUUID());
            if (rt != null) rt.closeSilently();
        }
    }

    @SubscribeEvent
    public static void onDimChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            ActorRuntime rt = ACTORS.remove(player.getUUID());
            if (rt != null) rt.closeSilently();
        }
    }

    private static ActorRuntime runtimeFor(ServerPlayer player) {
        return ACTORS.computeIfAbsent(player.getUUID(), id -> new ActorRuntime(player));
    }

    /** Per-player authoritative engine session + spatial sound scheduler. */
    private static final class ActorRuntime {
        private final DeadpoolKit dpKit = DeadpoolKit.get();
        private final ActionLibrary.Session session;
        private final EngineSoundRuntime soundRuntime;
        private ServerPlayer boundPlayer;

        private EngineId activeAction;
        private int activeActionTick;
        private int activeActionDuration;
        private int comboStage;
        private int activeRollDir;
        private boolean deflectParried;
        private boolean reloadRequested;
        private boolean rackHolsterRequested;
        private boolean comboRechainBuffered;
        private List<R6BoneCollider.Obb> activeGuardBoxes = List.of();
        private final Set<Integer> phaseHitIds = new HashSet<>();
        private EngineAbilityActionRunner.PhaseContext currentPhaseCtx;
        private EngineSoundRuntime.RunId activeSoundRun;
        private boolean dirtyState;

        ActorRuntime(ServerPlayer player) {
            this.boundPlayer = player;
            this.soundRuntime = new EngineSoundRuntime(dpKit.sounds, 0, 1, 16, sndId -> true);
            AbilityController.Authority authority = new AbilityController.Authority() {
                @Override public boolean canStart(UUID actor, AbilitySpec spec) {
                    return checkEligible(spec);
                }
                @Override public boolean remainsEligible(UUID actor, AbilitySpec spec) {
                    return checkEligible(spec);
                }
                @Override public boolean canCommit(UUID actor, AbilitySpec spec, int chargedTicks) {
                    if (DeadpoolKit.ABILITY_COMBAT_ROLL.equals(spec.id())) {
                        return boundPlayer != null && Deadpool.energy(boundPlayer) >= DeadpoolCombat.ROLL_ENERGY_COST;
                    }
                    return checkEligible(spec);
                }
                @Override public boolean trySpend(AbilityController.Spend transaction) {
                    return true;
                }
                @Override public Set<EngineId> flowTags(UUID actor, AbilitySpec spec) {
                    return currentFlowTags();
                }
            };

            EngineAbilityActionRunner.Host host = new EngineAbilityActionRunner.Host() {
                @Override public boolean allows(EngineAbilityActionRunner.PhaseContext ctx, EngineActionAsset asset) {
                    return boundPlayer != null && boundPlayer.isAlive() && !Deadpool.isDowned(boundPlayer) && Deadpool.powered(boundPlayer);
                }
                @Override public EngineActionSession.ActorState actorState(EngineAbilityActionRunner.PhaseContext ctx, long serverTick) {
                    return boundPlayer == null ? null : DeadpoolCombat.actorState(boundPlayer);
                }
                @Override public void onStep(EngineAbilityActionRunner.PhaseContext ctx, EngineActionSession.Step step) {
                    handleStep(ctx, step);
                }
                @Override public void onEnd(EngineAbilityActionRunner.PhaseContext ctx, EngineActionSession.End end) {
                    handlePhaseEnd(ctx, end);
                }
                @Override public void onActivationEnd(AbilityController.Transition terminal) {
                    if (activeSoundRun != null) {
                        dispatchSoundCommands(soundRuntime.cancelActivation(activeSoundRun, session.now()));
                        activeSoundRun = null;
                    }
                    activeAction = null;
                    activeActionTick = 0;
                    activeActionDuration = 0;
                    activeGuardBoxes = List.of();
                    deflectParried = false;
                    reloadRequested = false;
                    comboRechainBuffered = false;
                    dirtyState = true;
                }
            };

            this.session = new ActionLibrary.Session(dpKit.kit, player.getUUID(), authority, host, Map.of());
        }

        private boolean checkEligible(AbilitySpec spec) {
            if (boundPlayer == null || !boundPlayer.isAlive() || boundPlayer.isSpectator()) return false;
            if (!Deadpool.powered(boundPlayer) || Deadpool.isDowned(boundPlayer)) return false;
            EngineId id = spec.id();
            if (DeadpoolKit.ABILITY_KATANA_COMBO.equals(id) || DeadpoolKit.ABILITY_KATANA_DEFLECT.equals(id)) {
                return DeadpoolKatana.isHoldingAny(boundPlayer);
            }
            return true;
        }

        private Set<EngineId> currentFlowTags() {
            Set<EngineId> tags = new HashSet<>();
            if (boundPlayer == null) return tags;
            if (Deadpool.isDowned(boundPlayer)) tags.add(DeadpoolKit.TAG_DOWNED);
            if (DeadpoolKatana.isDualWielding(boundPlayer)) tags.add(DeadpoolKit.TAG_DUAL_KATANA);
            if (deflectParried) tags.add(DeadpoolKit.TAG_DEFLECT_PARRIED);
            if (reloadRequested) tags.add(DeadpoolKit.TAG_REQUEST_RELOAD);
            if (rackHolsterRequested) tags.add(DeadpoolKit.TAG_RACK_HOLSTER);
            return tags;
        }

        void handleInput(ServerPlayer player, EngineId ability, AbilityController.Input input, int dir8) {
            this.boundPlayer = player;
            // Support seamless continuous katana combo looping: pressing during finisher or recover
            // buffers/triggers immediate zero-cooldown CANCEL + PRESS back into slash_1 at finisher tick 11+.
            if (DeadpoolKit.ABILITY_KATANA_COMBO.equals(ability) && input == AbilityController.Input.PRESS) {
                if (DeadpoolKit.ACT_KATANA_RECOVER.equals(activeAction)) {
                    rechainKatanaCombo();
                    return;
                }
                if (DeadpoolKit.ACT_KATANA_FINISHER.equals(activeAction)) {
                    if (activeActionTick >= 11) {
                        rechainKatanaCombo();
                    } else if (activeActionTick >= 3) {
                        comboRechainBuffered = true;
                    }
                    return;
                }
            }
            boolean accepted = session.input(ability, input);
            if (accepted && DeadpoolKit.ABILITY_COMBAT_ROLL.equals(ability) && input == AbilityController.Input.PRESS) {
                activeRollDir = dir8 & 7;
                if (Deadpool.spendEnergy(player, DeadpoolCombat.ROLL_ENERGY_COST)) {
                    DeadpoolCombat.applyRollImpulse(player, activeRollDir);
                }
            }
            if (accepted) {
                dirtyState = true;
            }
        }

        private void rechainKatanaCombo() {
            comboRechainBuffered = false;
            session.input(DeadpoolKit.ABILITY_KATANA_COMBO, AbilityController.Input.CANCEL);
            session.input(DeadpoolKit.ABILITY_KATANA_COMBO, AbilityController.Input.PRESS);
            dirtyState = true;
        }

        void tick(ServerPlayer player) {
            this.boundPlayer = player;
            if (comboRechainBuffered && DeadpoolKit.ACT_KATANA_FINISHER.equals(activeAction) && activeActionTick >= 11) {
                rechainKatanaCombo();
            }
            session.advance();
            session.finishTick();
            dispatchSoundCommands(soundRuntime.tick(session.now()));
            if (dirtyState || activeAction != null || (player.tickCount & 7) == 0) {
                DeadpoolEngineNet.broadcastState(player, buildStatePacket(player));
                dirtyState = false;
            }
        }

        private void handleStep(EngineAbilityActionRunner.PhaseContext ctx, EngineActionSession.Step step) {
            if (boundPlayer == null) return;
            boolean newPhase = currentPhaseCtx == null
                || !currentPhaseCtx.activation().equals(ctx.activation())
                || currentPhaseCtx.phaseIndex() != ctx.phaseIndex();
            if (newPhase) {
                currentPhaseCtx = ctx;
                phaseHitIds.clear();
                activeSoundRun = new EngineSoundRuntime.RunId(
                    ctx.activation().actor(), ctx.activation().session(), ctx.activation().serial(), ctx.phaseIndex(), ctx.action());
                dispatchSoundCommands(soundRuntime.begin(activeSoundRun, session.now()));
            }

            EngineActionSession.WorldFrame frame = step.frame();
            boolean left = DeadpoolCombat.isLeftHanded(boundPlayer);
            activeAction = ctx.action();
            activeActionTick = frame.actionTick();
            activeActionDuration = ctx.durationTicks();
            comboStage = computeComboStage(ctx.action());
            dirtyState = true;

            // 1. Authoritative skeletal HIT & GUARD OBB resolution
            DeadpoolCombat.resolveHitFrame(boundPlayer, frame, left, phaseHitIds);
            activeGuardBoxes = SkeletalContact.boxes(frame, R6BoneCollider.Role.GUARD, left);

            // 2. Dispatch timeline markers to EngineSoundRuntime & FX cues to clients
            EngineActionSession.Step mirroredStep = left ? SkeletalContact.mirrorCues(step) : step;
            List<EngineId> markers = new ArrayList<>();
            for (EngineActionAsset.ActionEvent ev : mirroredStep.events()) {
                if (ev.kind() == EngineActionAsset.EventKind.MARKER) {
                    markers.add(ev.id());
                } else if (ev.kind() == EngineActionAsset.EventKind.FX) {
                    int fxIdx = DeadpoolKit.fxIndex(ev.id());
                    if (fxIdx >= 0) {
                        DeadpoolEngineNet.broadcastFx(boundPlayer, new DeadpoolEngineNet.FxCuePacket(
                            boundPlayer.getId(), (byte) fxIdx, ev.socket(),
                            boundPlayer.getX(), boundPlayer.getY() + 1.0, boundPlayer.getZ()
                        ));
                    }
                }
            }
            if (!markers.isEmpty() && activeSoundRun != null) {
                dispatchSoundCommands(soundRuntime.markers(activeSoundRun, frame.actionTick(), markers, session.now()));
            }
        }

        private void handlePhaseEnd(EngineAbilityActionRunner.PhaseContext ctx, EngineActionSession.End end) {
            if (activeSoundRun != null) {
                boolean graceful = end.reason() == EngineActionSession.EndReason.NATURAL;
                dispatchSoundCommands(soundRuntime.end(activeSoundRun, session.now(), graceful));
            }
            activeGuardBoxes = List.of();
            phaseHitIds.clear();
            currentPhaseCtx = null;
            dirtyState = true;
        }

        private void dispatchSoundCommands(List<EngineSoundRuntime.Command> commands) {
            if (boundPlayer == null || commands.isEmpty()) return;
            ServerLevel level = boundPlayer.serverLevel();
            for (EngineSoundRuntime.Command cmd : commands) {
                if (cmd.type() != EngineSoundRuntime.Type.START) continue;
                EngineId sndId = cmd.spec().sound();
                ResourceLocation rl = ResourceLocation.tryBuild(sndId.namespace(), sndId.path());
                if (rl == null) continue;
                SoundEvent sound = ForgeRegistries.SOUND_EVENTS.getValue(rl);
                if (sound == null) continue;
                level.playSound(null, boundPlayer.getX(), boundPlayer.getY() + 1.0, boundPlayer.getZ(),
                    sound, SoundSource.PLAYERS, (float) cmd.volume(), (float) cmd.pitch());
            }
        }

        private int computeComboStage(EngineId actionId) {
            if (DeadpoolKit.ACT_KATANA_SLASH_1.equals(actionId)) return 1;
            if (DeadpoolKit.ACT_KATANA_SLASH_2.equals(actionId)) return 2;
            if (DeadpoolKit.ACT_KATANA_SLASH_3.equals(actionId)) return 3;
            if (DeadpoolKit.ACT_KATANA_FINISHER.equals(actionId) || DeadpoolKit.ACT_KATANA_RIPOSTE.equals(actionId)) return 4;
            return 0;
        }

        DeadpoolEngineNet.StatePacket buildStatePacket(ServerPlayer player) {
            int actionIdx = DeadpoolKit.actionIndex(activeAction);
            int rollCd = (int) Math.min(Integer.MAX_VALUE, session.cooldown(DeadpoolKit.ABILITY_COMBAT_ROLL));
            boolean deflecting = !activeGuardBoxes.isEmpty() || DeadpoolKit.ACT_KATANA_DEFLECT.equals(activeAction);
            return new DeadpoolEngineNet.StatePacket(
                player.getId(),
                (byte) actionIdx,
                activeActionTick,
                activeActionDuration,
                (byte) comboStage,
                deflecting,
                rollCd,
                (byte) (activeRollDir & 7),
                DeadpoolCombat.isLeftHanded(player),
                session.now()
            );
        }

        void closeAndClear(ServerPlayer player) {
            closeSilently();
            activeAction = null;
            activeActionTick = 0;
            activeActionDuration = 0;
            comboStage = 0;
            activeGuardBoxes = List.of();
            DeadpoolEngineNet.broadcastState(player, buildStatePacket(player));
        }

        void closeSilently() {
            try {
                session.close();
            } finally {
                soundRuntime.clear(session.now());
            }
        }
    }
}
