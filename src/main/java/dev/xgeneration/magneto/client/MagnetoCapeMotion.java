package dev.xgeneration.magneto.client;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.world.entity.LivingEntity;

/**
 * Tick-sampled visual cloth dynamics in cape-local Minecraft model pixels (Y down, Z back).
 * The render pass only interpolates the cached tick endpoints; it never advances time.
 * All authored layers/faces use the same continuous displacement field.
 */
public final class MagnetoCapeMotion {
    /** open is fractional hem expansion; trail/lift/drift are relative pixel displacements. */
    public record State(float open, float trail, float lift, float drift, float turn,
                        float ripple, float rate, double wavePhase) {
        public static final State REST = new State(0f, .55f, 0f, 0f, 0f, .21f, .17f, 0);
    }

    private static final class History {
        final WeakReference<LivingEntity> owner;
        int tick;
        State previous, current;

        History(LivingEntity owner, int tick, State state) {
            this.owner = new WeakReference<>(owner);
            this.tick = tick;
            this.previous = this.current = state;
        }
    }

    private static final Map<LivingEntity, History> HISTORY = new WeakHashMap<>();

    private MagnetoCapeMotion() {}

    public static void clear() { HISTORY.clear(); }

    public static State sample(LivingEntity wearer, float partial) {
        if (wearer == null) return State.REST;
        final int tick = wearer.tickCount;
        History h = HISTORY.get(wearer);
        if (h == null || h.owner.get() != wearer || tick < h.tick || (long) tick - h.tick > 40L) {
            State initial = settle(MagnetoCapeFlightState.sample(wearer, 0f));
            // Distinct but deterministic phases for several wearers shown at the same time.
            initial = new State(initial.open, initial.trail, initial.lift, initial.drift, initial.turn,
                initial.ripple, initial.rate, wearer.getId()*0.617 + tick*initial.rate);
            h = new History(wearer, tick, initial);
            HISTORY.put(wearer, h);
        } else if (h.tick < tick) {
            var input = MagnetoCapeFlightState.sample(wearer, 0f);
            // Usually one step. When the player was briefly occluded, converge over skipped ticks.
            for (int n = tick - h.tick; n > 0; --n) {
                h.previous = h.current;
                h.current = advance(h.current, input);
            }
            h.tick = tick;
        }
        return interpolate(h.previous, h.current, partial);
    }

    /** Equilibrium from actual movement, never key presses. Flight state has already resolved sync/fallbacks. */
    public static State settle(MagnetoCapeFlightState.Sample input) {
        float speed = clamp(input.speed(), 0f, 2.2f);
        float walking = clamp(speed/.28f, 0f, 1f);
        float forward = clamp(input.forward()/.32f, 0f, 1f);
        float crouch = clamp(input.crouch(), 0f, 1f);
        float ascend = clamp(input.vertical()/.65f, -1f, 1f);
        float active = clamp(input.flightWeight(), 0f, 1f);

        // Ground: weight hangs downward, a little body clearance and bunched trailing fabric.
        float open = .07f * walking;
        float trail = .55f + 2.35f*walking + .85f*forward + 1.65f*crouch;
        float lift = .20f + .85f*walking + .50f*crouch;
        float ripple = .22f + .70f*walking;
        float rate = .17f + .16f*walking;

        float fo = .52f, ft = 5.6f, fl = 4.8f, fr = 1.22f, hz = .28f;
        switch (input.kind()) {
            case RISING -> { fo = .48f; ft = 5.3f + 2f*Math.max(0f,ascend); fl = 5.1f; fr = 1.40f; hz = .31f; }
            case HOVER -> { fo = .53f; ft = 5.4f + 1.1f*walking + 1.3f*forward; fl = 4.9f; fr = 1.24f; hz = .27f; }
            case DESCENDING -> { fo = .32f; ft = 6.2f; fl = 3.75f; fr = 1.25f; hz = .30f; }
            case GLIDE -> { fo = .26f; ft = 8.4f + 2.1f*walking; fl = 6.4f; fr = 1.30f; hz = .35f; }
            // The native propelled pose has already rotated the body toward horizontal.
            // Local +Y now points along the wake towards the feet, not down to the ground.
            // A large local +Z swing would point above the back like a rigid sail.
            case BOOST -> { fo = -.07f; ft = .65f + .50f*forward; fl = -1.65f-.75f*forward; fr = .55f+.08f*walking; hz = .44f; }
            case FALL -> { fo = .20f; ft = 4.1f + 2.25f*-Math.min(0f,ascend); fl = 3.5f; fr = 1.15f; hz = .31f; }
            case OTHER_FLIGHT -> { fo = .13f; ft = 6.0f + 4.2f*walking; fl = 4.4f + 2.3f*walking; fr = 1.20f; hz = .31f; }
            case GROUND -> active = 0f;
        }
        // A natural fall generates air without requiring a power; still subject to authoritative input kind.
        if (input.kind() == MagnetoCapeFlightState.Kind.FALL) active = Math.max(active,.75f);
        open = mix(open,fo,active);
        trail = mix(trail,ft,active);
        lift = mix(lift,fl,active);
        ripple = mix(ripple,fr,active);
        rate = mix(rate,hz,active);
        // Motion-relative inertia: left/right translation and yaw each pull the cloth opposite the turn.
        float turn = clamp(input.turn()/20f,-1f,1f);
        float drift = clamp(-5.25f * input.lateral() - 2.1f*turn,-3.4f,3.4f);
        // A tight streamlined cape follows quick yaw/slip, but never balloons sideways.
        if (input.kind() == MagnetoCapeFlightState.Kind.BOOST) {
            drift = clamp(drift,-1.8f,1.8f);
            turn = clamp(turn,-.32f,.32f);
        }
        return new State(open,trail,lift,drift,-turn,ripple,rate,0d);
    }

    /** Exponential relaxation per 50 ms simulation tick; time is never counted in render calls. */
    public static State advance(State previous, MagnetoCapeFlightState.Sample input) {
        State goal = settle(input);
        float rate = mix(previous.rate, goal.rate,.22f);
        // Collapse the hover shape more promptly when propulsion begins. Actual pose
        // confinement below also covers a rendering/flight-sync transition between ticks.
        boolean boost = input.kind() == MagnetoCapeFlightState.Kind.BOOST;
        return new State(
            mix(previous.open,goal.open,boost?.32f:.19f),
            mix(previous.trail,goal.trail,boost?.36f:.20f),
            mix(previous.lift,goal.lift,boost?.34f:.18f),
            mix(previous.drift,goal.drift,.27f),
            mix(previous.turn,goal.turn,.24f),
            mix(previous.ripple,goal.ripple,.23f),
            rate,previous.wavePhase+(previous.rate+rate)*.5d);
    }

    public static State interpolate(State a, State b, float partial) {
        float t = clamp(partial,0f,1f);
        return new State(mix(a.open,b.open,t),mix(a.trail,b.trail,t),
            mix(a.lift,b.lift,t),mix(a.drift,b.drift,t),mix(a.turn,b.turn,t),
            mix(a.ripple,b.ripple,t),mix(a.rate,b.rate,t),
            a.wavePhase+(b.wavePhase-a.wavePhase)*t);
    }

    /**
     * Align the currently interpolated cloth with the actual rendered body axis.
     * Weight 0 leaves the upright dynamics unchanged; weight 1 confines the cape
     * to a streamlined horizontal wake. Only this returned render state is adjusted:
     * the per-wearer simulation is not modified and normal hover can recover smoothly.
     */
    public static State alignToFlight(State current, float horizontalWeight) {
        float t = clamp(horizontalWeight,0f,1f);
        if (t <= 0f) return current;
        float blend = t*t*(3f-2f*t);
        // Preserve the original cape geometry and clearance. Limit the additional
        // +Z deflection, keep its full longitudinal extent and a small live ripple.
        return new State(
            mix(current.open, Math.min(current.open,.10f), blend),
            mix(current.trail, Math.min(current.trail,1.15f), blend),
            mix(current.lift, Math.min(current.lift,-1.35f), blend),
            mix(current.drift, clamp(current.drift,-1.8f,1.8f), blend),
            mix(current.turn, clamp(current.turn,-.32f,.32f), blend),
            mix(current.ripple, Math.min(current.ripple,.65f), blend),
            current.rate, current.wavePhase);
    }

    /**
     * u: transverse normalized position (0=left mesh edge,1=right mesh edge).
     * v: longitudinal normalized position (0=fixed shoulder,1=longest hem).
     * x/y/z and dest: model pixels, in the same pre-armature local frame.
     * No texture coords, indices or part identifiers are used: touching surfaces stay joined.
     */
    public static void deform(State state,float x,float y,float z,float u,float v,float[] dest) {
        float t = clamp(v,0f,1f);
        if (t <= 0f) {
            dest[0]=x; dest[1]=y; dest[2]=z;
            return;
        }
        float s = 2f*clamp(u,0f,1f)-1f;
        float span = (float)Math.pow(t,1.53);
        float tail = (float)Math.pow(t,1.42);
        float height = (float)Math.pow(t,1.24);
        float fold = (float)Math.pow(t,1.75);
        double phase = state.wavePhase;
        // Travel down the cape (negative phase offset for later rows), opposing ripples at each hem edge.
        float wave = .68f*(float)Math.sin(phase - 5.15*t + 1.04f*s)
            + .32f*(float)Math.sin(.72*phase - 7.45*t - 1.48f*s+.3);
        float cross = (float)Math.sin(.86*phase-4.0*t + 1.8f*s);
        float wrinkle = state.ripple*fold;
        dest[0]=x*(1f+state.open*span)
            + state.drift*tail + .27f*wrinkle*cross;
        dest[1]=y-(state.lift*height + wrinkle*.40f*wave);
        // A positive rear clearance floor avoids folds sweeping through the torso/legs when reversing.
        float rear = state.trail*tail + state.turn*s*1.05f*fold;
        rear += wrinkle*(.62f+.55f*wave);
        dest[2]=z+Math.max(0f,rear);
    }

    private static float mix(float a,float b,float t) { return a+(b-a)*t; }
    private static float clamp(float x,float low,float high) {
        if (!Float.isFinite(x)) return low<=0f && high>=0f?0f:low;
        return Math.max(low,Math.min(high,x));
    }
}
