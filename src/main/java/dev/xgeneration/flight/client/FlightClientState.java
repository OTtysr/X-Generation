package dev.xgeneration.flight.client;

import dev.xgeneration.flight.AeroPhysicsSolver;
import dev.xgeneration.flight.FlightInput;
import dev.xgeneration.flight.FlightMode;
import dev.xgeneration.flight.FlightNetwork;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import dev.xgeneration.flight.FlightSnapshot;
import dev.xgeneration.flight.FlightState;
import java.util.Map;
import java.util.UUID;
import com.google.common.collect.MapMaker;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * Client-side runtime state for local aerodynamic prediction and remote player interpolation.
 */
public final class FlightClientState {
    private record RemoteSample(ResourceLocation profile, FlightSnapshot prev, FlightSnapshot next, long updatedAtNanos) {}

    // All calls are on the client game/render thread. A freshly tracked, respawned or new-world
    // player must never inherit the previous entity's interpolation just because its UUID matches.
    private static final Map<Player, RemoteSample> REMOTE = new MapMaker().weakKeys().makeMap();
    private static LocalPlayer owner;
    private static ClientLevel world;
    private static FlightSnapshot local = FlightSnapshot.IDLE;
    // Render history only. Physics and the network always use the completed raw tick.
    private static FlightSnapshot previousVisual = FlightSnapshot.IDLE;
    private static ResourceLocation visualProfile;
    private static FlightMode visualMode;
    private static FlightSnapshot lastSent = FlightSnapshot.IDLE;
    private static FlightMode mode = FlightMode.COMBAT_STABLE;
    private static final FlightControlInputs CONTROLS = new FlightControlInputs();
    private static final int POISED_WINDOW_TICKS = 20;
    private static boolean burstQueued;
    private static int ticksSinceSync;
    private static int poisedTicks;
    private static float poisedSpeed;
    private static boolean featherFalling;

    private FlightClientState() {}

    public static boolean isPoised(LocalPlayer player) {
        return player != null && player == owner && Minecraft.getInstance().level == world
                && poisedTicks > 0 && !local.isFlying() && player.onGround();
    }

    public static int poisedTicks(LocalPlayer player) {
        return isPoised(player) ? poisedTicks : 0;
    }

    public static FlightMode mode() {
        return mode;
    }

    public static void setMode(FlightMode next) {
        if (next != null) mode = next;
    }

    public static FlightMode toggleMode() {
        mode = mode.next();
        return mode;
    }

    public static void queueBurst() {
        burstQueued = true;
    }

    public static FlightSnapshot localSnapshot(LocalPlayer player) {
        if (player == null || player != owner || Minecraft.getInstance().level != world) {
            return FlightSnapshot.IDLE;
        }
        FlightProfile resolved = FlightRegistry.activeProfile(player);
        return resolved != null && resolved.id().equals(visualProfile) ? local : FlightSnapshot.IDLE;
    }

    public static FlightSnapshot snapshotFor(Player player) {
        if (player == null) return FlightSnapshot.IDLE;
        Minecraft mc = Minecraft.getInstance();
        if (player == mc.player && player instanceof LocalPlayer lp) {
            if (lp != owner || mc.level != world) return FlightSnapshot.IDLE;
            FlightProfile p = FlightRegistry.activeProfile(lp);
            if (p == null || !p.id().equals(visualProfile)) return FlightSnapshot.IDLE;
            // A camera-mode change keeps the last authoritative pose, never a blend from the old mode.
            if (mode != visualMode) return local;
            return FlightSnapshot.lerp(previousVisual, local, mc.getFrameTime());
        }
        RemoteSample sample = REMOTE.get(player);
        if (sample == null) return FlightSnapshot.IDLE;
        FlightProfile profile = FlightRegistry.activeProfile(player);
        if (profile == null || !sample.profile().equals(profile.id())) {
            REMOTE.remove(player);
            return FlightSnapshot.IDLE;
        }
        float elapsed = (System.nanoTime() - sample.updatedAtNanos) * 1.0e-9f;
        float t = Math.min(1f, elapsed / 0.08f);
        return FlightSnapshot.lerp(sample.prev, sample.next, t);
    }

    public static void applyRemote(UUID playerId, FlightSnapshot snap) {
        var level = Minecraft.getInstance().level;
        if (level == null) return;
        Player player = level.getPlayerByUUID(playerId);
        if (player == null) return;
        FlightProfile profile = FlightRegistry.activeProfile(player);
        if (profile == null) {
            REMOTE.remove(player);
            return;
        }
        RemoteSample existing = REMOTE.get(player);
        FlightSnapshot prev = existing != null && existing.profile().equals(profile.id()) ? existing.next : snap;
        REMOTE.put(player, new RemoteSample(profile.id(), prev, snap, System.nanoTime()));
    }

    private static void forgetVisualHistory() {
        previousVisual = FlightSnapshot.IDLE;
        visualProfile = null;
        visualMode = null;
    }

    public static void clearAll() {
        forgetVisualHistory();
        owner = null;
        world = null;
        local = FlightSnapshot.IDLE;
        lastSent = FlightSnapshot.IDLE;
        CONTROLS.reset();
        burstQueued = false;
        ticksSinceSync = 0;
        poisedTicks = 0;
        poisedSpeed = 0f;
        featherFalling = false;
        REMOTE.clear();
    }

    /**
     * Invoked from {@code Player#travel(Vec3)} on the client via {@code AeroFlightTravelMixin}.
     * Returns {@code true} when the engine owns this tick's movement and vanilla travel should be skipped.
     */
    public static boolean travel(LocalPlayer player) {
        FlightProfile profile = FlightRegistry.activeProfile(player);
        Minecraft mc = Minecraft.getInstance();
        if (profile == null) {
            if (owner != null) {
                if (local.isFlying()) {
                    FlightNetwork.sendToServer(FlightSnapshot.IDLE, false, false, false);
                }
                forgetVisualHistory();
                owner = null;
                local = FlightSnapshot.IDLE;
                lastSent = FlightSnapshot.IDLE;
                CONTROLS.reset();
                burstQueued = false;
                poisedTicks = 0;
                poisedSpeed = 0f;
                featherFalling = false;
            }
            return false;
        }
        boolean handover = owner == player && world == mc.level && visualProfile != null
                && !visualProfile.equals(profile.id());
        if (owner != player || world != mc.level || handover) {
            if (handover && local.isFlying()) FlightNetwork.sendToServer(FlightSnapshot.IDLE, false, false, false);
            forgetVisualHistory();
            owner = player;
            world = mc.level;
            local = FlightSnapshot.IDLE;
            lastSent = FlightSnapshot.IDLE;
            CONTROLS.reset();
            if (handover) CONTROLS.ignoreHeldJumpEdge(mc, player);
            burstQueued = false;
            ticksSinceSync = 0;
            poisedTicks = 0;
            poisedSpeed = 0f;
            featherFalling = false;
        }

        if (dev.xgeneration.angel.client.AngelCombatClient.guarding(player)
                || dev.xgeneration.jeangrey.client.JeanGreyClient.isGravitySuppressed(player)) {
            // Wing Guard or Jean Grey's Gravity Well drops any active flight and suppresses launch edges.
            CONTROLS.ignoreHeldJumpEdge(mc, player);
            burstQueued = false;
            poisedTicks = 0;
            poisedSpeed = 0f;
            featherFalling = false;
            if (local.isFlying() || lastSent.isFlying()) {
                FlightNetwork.sendToServer(FlightSnapshot.IDLE, false, false, false);
                local = FlightSnapshot.IDLE;
                lastSent = FlightSnapshot.IDLE;
                previousVisual = FlightSnapshot.IDLE;
                visualProfile = profile.id();
                visualMode = mode;
                ticksSinceSync = 0;
            }
            return false;
        }

        FlightInput input = CONTROLS.read(mc, player, local.isFlying(), burstQueued);
        burstQueued = false;

        boolean inFluid = player.isInWater() || player.isInLava() || player.isSwimming();
        boolean wasFlying = local.isFlying();
        if (inFluid) {
            poisedTicks = 0;
            poisedSpeed = 0f;
            featherFalling = false;
        } else if ((wasFlying || featherFalling) && player.onGround()) {
            // Landing from flight or feather-fall enters a 1.0-second poised (ready-to-fly) state carrying momentum.
            poisedTicks = POISED_WINDOW_TICKS;
            poisedSpeed = net.minecraft.util.Mth.clamp(wasFlying ? local.speed() : 0.72f, 0.55f, 1.05f);
            featherFalling = false;
        }

        // Poised live-flight window: visually grounded for 1.0s, but flight stays live—
        // looking up (or pressing Jump) immediately lifts off along the look vector without takeoff startup.
        // Holding Sneak cleanly cancels the poised window to stay on the ground.
        if (!inFluid && !wasFlying && player.onGround() && poisedTicks > 0) {
            if (player.isShiftKeyDown()) {
                poisedTicks = 0;
                poisedSpeed = 0f;
            } else {
                boolean jumpLift = input.jumpPressed();
                boolean lookUpLift = player.getXRot() < -6f
                        && (input.forward() > 0.05f
                            || player.getDeltaMovement().horizontalDistanceSqr() > 0.015
                            || player.getXRot() < -14f);
                if (jumpLift || lookUpLift) {
                    poisedTicks = 0;
                    float launchPitch = Math.min(player.getXRot(), jumpLift ? -10f : -8f);
                    Vec3 forward = Vec3.directionFromRotation(launchPitch, player.getYRot()).normalize();
                    double launchSpd = Math.max(0.68, poisedSpeed * 0.92);
                    double minLiftY = jumpLift ? 0.38 : 0.24;
                    Vec3 launchVel = new Vec3(forward.x * launchSpd, Math.max(minLiftY, forward.y * launchSpd + 0.14), forward.z * launchSpd);
                    FlightState launchState = input.sprinting() && input.forward() > 0.1f ? FlightState.SPRINT : FlightState.POWERED;
                    FlightSnapshot previousTick = local;
                    local = local.withAngleAndState(
                            launchState, (float) launchVel.length(), (float) launchVel.y,
                            launchPitch, player.getYRot(), 0f,
                            local.flapPhase(), 0.92f, launchState == FlightState.SPRINT ? 0.45f : 0f,
                            0f, 0f, 1.0f
                    );
                    AngelAirborneGait.settle(player.walkAnimation, profile.id(), local.state());
                    player.fallDistance = 0f;
                    player.setDeltaMovement(launchVel);
                    player.move(MoverType.SELF, launchVel);
                    previousVisual = profile.id().equals(visualProfile) && mode == visualMode ? previousTick : local;
                    visualProfile = profile.id();
                    visualMode = mode;
                    FlightNetwork.sendToServer(local, true, true, false);
                    lastSent = local;
                    ticksSinceSync = 0;
                    return true;
                }
            }
        }

        AeroPhysicsSolver.StepResult result = AeroPhysicsSolver.step(
                profile, local, player.getDeltaMovement(), input,
                player.onGround(), inFluid, mode, 0.05f
        );

        FlightSnapshot previousTick = local;
        local = result.snapshot();
        if (local.isFlying()) {
            poisedTicks = 0;
            featherFalling = false;
        } else if (!player.onGround() && !inFluid && player.getDeltaMovement().y < -0.34) {
            // Feather Fall passive: instinctively spread wings to cushion free-falls and chain into poised landing.
            featherFalling = true;
            Vec3 dm = player.getDeltaMovement();
            player.setDeltaMovement(dm.x, Math.max(dm.y, -0.36), dm.z);
            player.fallDistance = 0f;
            local = local.withAngleAndState(
                    local.state(), local.speed(), (float) Math.max(dm.y, -0.36),
                    local.pitchDeg(), local.yawDeg(), local.bankDeg(),
                    local.flapPhase(), Math.max(local.spread(), 0.68f), local.sweepBack(),
                    local.brakeBlend(), local.hoverBlend(), local.flapPulse()
            );
        } else if (poisedTicks > 0 && player.onGround() && !inFluid) {
            if (!wasFlying) poisedTicks--;
            // Keep wings visibly half-poised during the 1-second ready-to-fly window.
            local = local.withAngleAndState(
                    local.state(), local.speed(), local.verticalSpeed(),
                    local.pitchDeg(), local.yawDeg(), local.bankDeg(),
                    local.flapPhase(), Math.max(local.spread(), 0.36f), local.sweepBack(),
                    local.brakeBlend(), local.hoverBlend(), local.flapPulse()
            );
        }
        boolean ownsMovement = local.isFlying() || result.triggeredUpdraft() || dev.xgeneration.angel.client.AngelDashClient.owns(player);

        if (ownsMovement) {
            AngelAirborneGait.settle(player.walkAnimation, profile.id(), local.state());
            Vec3 planned = dev.xgeneration.angel.client.AngelDashClient.motion(player, result.velocity());
            Vec3 start = player.position();
            if (result.suppressFallDamage()) {
                player.fallDistance = 0f;
            }
            player.setDeltaMovement(planned);
            player.move(MoverType.SELF, planned);
            Vec3 actualMoved = player.position().subtract(start);
            Vec3 clamped = AeroPhysicsSolver.clampBlockedVelocity(planned, actualMoved, profile);
            clamped = dev.xgeneration.angel.client.AngelDashClient.after(player, clamped, actualMoved);
            player.setDeltaMovement(clamped);
            local = local.withAngleAndState(
                    local.state(), (float) clamped.length(), (float) clamped.y,
                    local.pitchDeg(), local.yawDeg(), local.bankDeg(),
                    local.flapPhase(), local.spread(), local.sweepBack(),
                    local.brakeBlend(), local.hoverBlend(), local.flapPulse()
            );
        }

        // Cache only after collision clipping; a new identity must not reuse old wing history.
        previousVisual = profile.id().equals(visualProfile) && mode == visualMode ? previousTick : local;
        // Landing tick: ownsMovement is already false, so clear the fall distance here as well.
        if (wasFlying && result.suppressFallDamage()) player.fallDistance = 0f;
        visualProfile = profile.id();
        visualMode = mode;

        // Low-bandwidth sync: send on state change, event impulse, or meaningful orientation/speed delta.
        ticksSinceSync++;
        boolean event = result.triggeredFlap() || result.triggeredUpdraft() || result.triggeredBurst();
        boolean changedState = local.state() != lastSent.state();
        boolean delta = Math.abs(local.bankDeg() - lastSent.bankDeg()) > 1.5f
                || Math.abs(local.speed() - lastSent.speed()) > 0.06f
                || Math.abs(local.spread() - lastSent.spread()) > 0.08f;
        if (event || changedState || (local.isFlying() && (delta || ticksSinceSync >= 4))) {
            FlightNetwork.sendToServer(local, result.triggeredFlap(), result.triggeredUpdraft(), result.triggeredBurst());
            lastSent = local;
            ticksSinceSync = 0;
        } else if (!local.isFlying() && lastSent.state() != FlightState.GROUND) {
            FlightNetwork.sendToServer(local, false, false, false);
            lastSent = local;
            ticksSinceSync = 0;
        }

        return ownsMovement;
    }
}
