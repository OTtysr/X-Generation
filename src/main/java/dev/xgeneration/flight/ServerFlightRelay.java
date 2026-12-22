package dev.xgeneration.flight;

import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightNetwork.ServerboundFlightSync;
import java.util.Map;
import com.google.common.collect.MapMaker;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-owned relay of cosmetic wing snapshots; never applies position, velocity or a client-supplied fall distance. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ServerFlightRelay {
    private static final ServerboundFlightSync REST = new ServerboundFlightSync(FlightState.GROUND.ordinal(),
            0,0,0,0,0,0,0,0,0,0,0,false,false,false);
    // Snapshot heartbeat is at least once per four client ticks. Allow packet coalescing and short stalls.
    static final int TIMEOUT = 24;
    private static final Map<ServerPlayer, Session> SESSIONS = new MapMaker().weakKeys().makeMap();
    // Independent of pose lifetime: a rest marker can never reopen the same tick's update budget.
    private static final Map<ServerPlayer, Integer> LAST_AIR_TICK = new MapMaker().weakKeys().makeMap();
    private static final FlightState[] STATES = FlightState.values();

    private ServerFlightRelay() {}

    /**
     * Read-only corroboration for a character feature. This is the last accepted visual report,
     * not proof of speed, collision, damage, gene ownership or actual physical motion.
     */
    public static boolean reportsRecentState(ServerPlayer player, ResourceLocation profile, FlightState state, int maxAgeTicks) {
        if (player == null || profile == null || state == null || maxAgeTicks < 0) return false;
        Session s = SESSIONS.get(player);
        if (s == null || s.pose == null || !profile.equals(s.profile)) return false;
        int age = player.tickCount - s.lastTick;
        return age >= 0 && age <= Math.min(TIMEOUT, maxAgeTicks) && s.pose.stateOrdinal() == state.ordinal();
    }

    private static final class Session {
        final ResourceLocation profile;
        ServerboundFlightSync pose;
        int lastTick;
        Vec3 lastPosition;
        int landedTicks;
        Session(ServerPlayer p, ResourceLocation id) {
            profile = id;
            lastPosition = p.position();
        }
    }

    static void accept(ServerPlayer player, ServerboundFlightSync raw) {
        var session = SESSIONS.get(player);
        if (raw.stateOrdinal() == FlightState.GROUND.ordinal()) {
            // A final rest marker is useful even on the tick a gene was extracted.
            end(player);
            return;
        }
        var profile = FlightRegistry.activeProfile(player);
        if (profile == null || inFluid(player)) {
            end(player);
            return;
        }
        if (session != null && !session.profile.equals(profile.id())) {
            end(player);
            session = null;
        }
        Integer accepted = LAST_AIR_TICK.get(player);
        if (accepted != null && accepted == player.tickCount) return;
        var msg = checked(raw, profile);
        if (msg == null) return;
        LAST_AIR_TICK.put(player, player.tickCount);
        if (session == null) {
            session = new Session(player, profile.id());
            SESSIONS.put(player, session);
        }
        session.lastTick = player.tickCount;
        session.pose = msg;
        FlightNetwork.broadcast(player, msg);
    }

    // Discard invalid frames; legal but unbounded look yaw is reduced to an equivalent angle.
    static ServerboundFlightSync checked(ServerboundFlightSync m, FlightProfile p) {
        int n = m.stateOrdinal();
        if (n < 0 || n >= STATES.length) return null;
        if (STATES[n] == FlightState.GROUND) return REST;
        if (!Float.isFinite(m.speed()) || !Float.isFinite(m.verticalSpeed()) || !Float.isFinite(m.pitchDeg())
                || !Float.isFinite(m.yawDeg()) || !Float.isFinite(m.bankDeg())
                || !unit(m.flapPhase()) || !unit(m.spread()) || !unit(m.sweepBack()) || !unit(m.brakeBlend())
                || !unit(m.hoverBlend()) || !unit(m.flapPulse())) return null;
        if (STATES[n] == FlightState.HOVER && !p.allowHover() || STATES[n] == FlightState.BRAKE && !p.allowBrake()
                || STATES[n] == FlightState.BURST && !p.allowBurst()) return null;
        float cap = (float)Math.max(4, 2 * Math.max(p.maxDiveSpeed(), p.burstSpeed()));
        float bank = (float)p.bankLimitDeg();
        return new ServerboundFlightSync(n, Mth.clamp(m.speed(), 0, cap), Mth.clamp(m.verticalSpeed(), -cap, cap),
                Mth.clamp(m.pitchDeg(), -90, 90), Mth.wrapDegrees(m.yawDeg()), Mth.clamp(m.bankDeg(), -bank, bank),
                m.flapPhase(), m.spread(), m.sweepBack(), m.brakeBlend(), m.hoverBlend(), m.flapPulse(),
                m.flap() && p.allowFlap(), m.updraft() && p.allowUpdraft(), m.burst() && p.allowBurst());
    }

    private static boolean unit(float n) { return n >= 0f && n <= 1f; }
    private static boolean inFluid(ServerPlayer p) { return p.isInWaterOrBubble() || p.isInLava() || p.isSwimming(); }

    private static void end(ServerPlayer p) {
        if (SESSIONS.remove(p) != null) FlightNetwork.broadcast(p, REST);
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        Session s = SESSIONS.get(p);
        if (s == null) return;
        FlightProfile profile = FlightRegistry.activeProfile(p);
        s.landedTicks = p.onGround() ? s.landedTicks + 1 : 0;
        if (profile == null || !s.profile.equals(profile.id()) || inFluid(p)
                || s.landedTicks >= 3 || p.tickCount - s.lastTick > TIMEOUT) {
            end(p);
            return;
        }
        Vec3 observed = p.position().subtract(s.lastPosition);
        s.lastPosition = p.position();
        // Only corroborated, controlled movement arrests a fall. A snapshot by itself never grants landing immunity.
        if (!p.onGround() && controlledDescent(observed)) p.fallDistance = 0f;
    }

    static boolean controlledDescent(Vec3 observed) {
        double horizontal = observed.horizontalDistanceSqr(), dy = observed.y;
        double distanceSqr = horizontal + dy * dy;
        return distanceSqr > 1e-5 && distanceSqr < 16
                && (dy >= -0.24 || dy >= -0.9 && horizontal >= dy * dy);
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer subject) {
            var session = SESSIONS.get(subject);
            if (session != null) {
                FlightProfile profile = FlightRegistry.activeProfile(subject);
                FlightNetwork.syncTo(viewer, subject, profile != null && profile.id().equals(session.profile)
                        ? session.pose : REST);
            } else if (FlightRegistry.appearanceProfile(subject) != null) {
                FlightNetwork.syncTo(viewer, subject, REST);
            }
        }
    }

    @SubscribeEvent
    public static void stoppedTracking(PlayerEvent.StopTracking event) {
        // Returning to range must not resurrect an old airborne pose for an unpowered player.
        if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer subject
                && SESSIONS.containsKey(subject)) FlightNetwork.syncTo(viewer, subject, REST);
    }

    @SubscribeEvent
    public static void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) end(p);
    }

    @SubscribeEvent
    public static void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            SESSIONS.remove(p);
            LAST_AIR_TICK.remove(p);
        }
    }

    @SubscribeEvent
    public static void cloned(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer p) SESSIONS.remove(p);
    }
}
