package dev.xgeneration.storm;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Server-side right-click scheduling. The client sends input edges, never targets or charge ages. */
final class StormRight {
    private static final int KEEP_TIMEOUT = 12;
    static final int THUNDER_LIMIT = 60;
    private static final int ANIMATION_HEARTBEAT = 16;
    private static final int ANIM_START = 0, ANIM_HELD = 1, ANIM_RELEASE = 2, ANIM_CANCEL = 3;
    private static final Map<ServerPlayer, State> STATES = new WeakHashMap<>();

    private StormRight() {}

    private static final class State {
        private final ResourceKey<Level> dimension;
        private Storm.Weather held;
        private long started, pulse, inputTick = Long.MIN_VALUE;
        private int pressedThisTick;

        private State(ServerPlayer p) {
            dimension = p.level().dimension();
        }
    }

    static boolean ready(ServerPlayer p) {
        return p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty()
                && !p.isUsingItem() && !p.isSleeping();
    }

    static Vec3 aim(ServerPlayer p) {
        return Storm.windGoal(p, p.getEyePosition(), p.getLookAngle());
    }

    static void handle(ServerPlayer p, Storm.Weather mode, int cmd) {
        State state = STATES.get(p);
        if (!Storm.powered(p)) {
            clear(p);
            return;
        }
        if (state != null && !state.dimension.equals(p.level().dimension())) {
            clear(p);
            state = null;
        }
        if (cmd == Storm.RIGHT_CANCEL || !ready(p) || StormParalysis.active(p)) {
            if (state != null) finish(p, state, false);
            return;
        }
        long now = p.serverLevel().getGameTime();
        if (cmd == Storm.RIGHT_PRESS) {
            if (state == null) {
                state = new State(p);
                STATES.put(p, state);
            }
            if (state.held != null) return;
            // Ignore repeated copies of the same edge queued within one server tick.
            // A new press can always start next tick; no ability has a cooldown.
            if (state.inputTick != now) {
                state.inputTick = now;
                state.pressedThisTick = 0;
            }
            int modeBit = 1 << mode.ordinal();
            if ((state.pressedThisTick & modeBit) != 0) return;
            state.pressedThisTick |= modeBit;
            Vec3 center = aim(p);
            if ((mode!=Storm.Weather.INFUSED && !p.serverLevel().hasChunkAt(BlockPos.containing(center)))
                    || !StormEnergy.spend(p,mode==Storm.Weather.INFUSED ? 2 : 3)) return;
            state.held = mode;
            state.started = state.pulse = now;
            switch (mode) {
                case FROST -> Blizzard.cast(p, center);
                case WIND -> Tornado.start(p);
                case LIGHTNING -> Thunderfall.charge(p, center, 0);
                case INFUSED -> { /* The right-click HUD shows charge. */ }
            }
            StormCastNet.signal(p, ANIM_START);
            return;
        }
        if (state == null || state.held == null) return;
        if (now - state.pulse > KEEP_TIMEOUT) {
            finish(p, state, false);
            return;
        }
        if (cmd == Storm.RIGHT_KEEP && mode == state.held) state.pulse = now;
        else if (cmd == Storm.RIGHT_RELEASE) finish(p, state, true);
    }

    private static void finish(ServerPlayer p, State state, boolean release) {
        Storm.Weather held = state.held;
        if (held == null) return;
        state.held = null;
        if (held == Storm.Weather.INFUSED) {
            if (release && age(p,state)>0 && !p.isShiftKeyDown() && StormEnergy.spend(p,5))
                release=StormThunderDash.start(p,age(p,state));
            else release=false;
        } else if (held == Storm.Weather.FROST) {
            Blizzard.clear(p);
        } else if (held == Storm.Weather.WIND) {
            if (release && StormEnergy.spend(p,3)) Tornado.release(p);
            else Tornado.cancel(p);
        } else if (held == Storm.Weather.LIGHTNING && release && StormEnergy.spend(p,8)) {
            Vec3 center = aim(p);
            if (p.serverLevel().hasChunkAt(BlockPos.containing(center))) {
                int age = (int)Math.min(THUNDER_LIMIT, Math.max(0, p.serverLevel().getGameTime() - state.started));
                Thunderfall.cast(p, center, age);
            }
        }
        StormCastNet.signal(p, release ? ANIM_RELEASE : ANIM_CANCEL);
    }

    private static int age(ServerPlayer p,State state) {
        return (int)Math.min(THUNDER_LIMIT,Math.max(0,p.serverLevel().getGameTime()-state.started));
    }

    static void interrupt(ServerPlayer p) {
        State state=STATES.get(p);
        if (state!=null) finish(p,state,false);
    }

    static void tick(ServerPlayer p) {
        State state = STATES.get(p);
        if (state == null) return;
        if (!Storm.powered(p) || !state.dimension.equals(p.level().dimension())) {
            clear(p);
            return;
        }
        long now = p.serverLevel().getGameTime();
        if (state.held != null) {
            long age = now - state.started;
            double drain=switch (state.held) {
                case FROST -> .27;
                case WIND -> .23;
                case INFUSED, LIGHTNING -> .12;
            };
            if (!ready(p) || StormParalysis.active(p) || now - state.pulse > KEEP_TIMEOUT
                    || (age>0 && !StormEnergy.spend(p,drain))) finish(p, state, false);
            else if (state.held == Storm.Weather.LIGHTNING && age > 0 && age % 4 == 0) {
                Vec3 center = aim(p);
                if (p.serverLevel().hasChunkAt(BlockPos.containing(center))) {
                    Thunderfall.charge(p, center, (int)Math.min(age, THUNDER_LIMIT));
                }
            }
            // A low-rate signal lets clients that begin tracking mid-hold join the animation.
            if (state.held != null && age > 0 && age % ANIMATION_HEARTBEAT == 0) {
                StormCastNet.signal(p, ANIM_HELD);
            }
        }
        Blizzard.tick(p);
        Tornado.tick(p, state.held == Storm.Weather.WIND);
        Thunderfall.tick(p);
    }

    static void mark(ServerPlayer p, LivingEntity e) {
        if (!Storm.powered(p) || !Storm.valid(p, e)) return;
        State state = STATES.get(p);
        if (state != null && !state.dimension.equals(p.level().dimension())) {
            clear(p);
            state = null;
        }
        if (state == null) STATES.put(p, new State(p));
        Thunderfall.mark(p, e);
    }

    static void clear(ServerPlayer p) {
        State state = STATES.remove(p);
        if (state == null) return;
        Blizzard.clear(p);
        Tornado.clear(p);
        Thunderfall.clear(p);
        if (state.held != null) StormCastNet.signal(p, ANIM_CANCEL);
    }
}
