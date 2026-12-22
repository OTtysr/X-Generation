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
    private static boolean burstQueued;
    private static int ticksSinceSync;

    private FlightClientState() {}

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
        }

        FlightInput input = CONTROLS.read(mc, player, local.isFlying(), burstQueued);
        burstQueued = false;

        boolean inFluid = player.isInWater() || player.isInLava() || player.isSwimming();
        AeroPhysicsSolver.StepResult result = AeroPhysicsSolver.step(
                profile, local, player.getDeltaMovement(), input,
                player.onGround(), inFluid, mode, 0.05f
        );

        FlightSnapshot previousTick = local;
        local = result.snapshot();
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
