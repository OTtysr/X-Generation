package dev.xgeneration.combat;

import dev.xgengine.ability.*;
import dev.xgengine.action.*;
import dev.xgengine.core.EngineId;
import dev.xgeneration.r6.R6Clip;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;

/**
 * Common bootstrap for bundled, version-locked combat kits. Resolve the whole graph
 * before publishing it. Neither packet IDs nor client resource packs select server files.
 */
public final class ActionLibrary {
    private ActionLibrary() {}

    public static byte[] bytes(String domain, String type, EngineId id) {
        String file = "/" + domain + "/" + id.namespace() + "/" + type + "/" + id.path() + ".json";
        try (var in = ActionLibrary.class.getResourceAsStream(file)) {
            if (in == null) throw new FileNotFoundException(file);
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static StringReader data(String type, EngineId id) {
        return new StringReader(new String(bytes("data", type, id), StandardCharsets.UTF_8));
    }

    public record Take(EngineActionTimeline action, R6Clip clip, String fingerprint) {
        /** A mismatched client must never display a different strike than the one being tested. */
        public void verifyVisual() {
            var id = action.asset().id();
            var clipId = action.asset().tracks().get(0).clip();
            var visual = EngineMotionAsset.decode(clipId, bytes("assets", "r6", clipId));
            var key = EngineActionFingerprint.compute(bytes("assets", "engine_action", id), Map.of(clipId, visual.sha256()));
            if (!fingerprint.equals(key)) throw new IllegalArgumentException("Action mirror mismatch: " + id);
        }
    }

    public static Take take(EngineId id) {
        var source = bytes("data", "engine_action", id);
        var asset = EngineActionAsset.load(id, new StringReader(new String(source, StandardCharsets.UTF_8)));
        // Several phases can address consecutive time ranges of one take.
        // The trusted action resource supplies the clip id in both domains.
        var clipId = asset.tracks().get(0).clip();
        var motion = EngineMotionAsset.decode(clipId, bytes("data", "engine_motion", clipId));
        return new Take(asset.resolve(key -> clipId.equals(key) ? motion.clip() : null), motion.clip(),
            EngineActionFingerprint.compute(source, Map.of(clipId, motion.sha256())));
    }

    public record Kit(List<AbilitySpec> specs, Map<EngineId, AbilityScheduleSpec> schedules,
                      Map<EngineId, AbilityFlowSpec.Resolved> flows,
                      List<EngineAbilityActionBinding.Resolved> bindings) {
        public Kit {
            specs = List.copyOf(specs);
            schedules = Map.copyOf(schedules);
            flows = Map.copyOf(flows);
            bindings = List.copyOf(bindings);
        }
    }

    public static Kit kit(Collection<EngineId> ids, Set<EngineId> branching,
                          Function<EngineId, EngineActionTimeline> actions) {
        var specs = new ArrayList<AbilitySpec>();
        var schedules = new HashMap<EngineId, AbilityScheduleSpec>();
        var flows = new HashMap<EngineId, AbilityFlowSpec.Resolved>();
        var bindings = new ArrayList<EngineAbilityActionBinding.Resolved>();
        for (var id : ids) {
            var spec = AbilitySpecAsset.load(id, data("engine_ability", id));
            var schedule = AbilityScheduleSpecAsset.load(id, data("engine_ability_schedule", id));
            if (!schedule.ability().equals(id) || schedules.put(id, schedule) != null)
                throw new IllegalArgumentException("Schedule owner mismatch: " + id);
            specs.add(spec);
            bindings.add(EngineAbilityActionBinding.load(id, data("engine_ability_action", id)).resolve(spec, actions));
            if (branching.contains(id)) {
                flows.put(id, AbilityFlowSpecAsset.load(id, data("engine_ability_flow", id)).resolve(spec));
            }
        }
        if (!flows.keySet().equals(branching)) throw new IllegalArgumentException("Unknown flow");
        return new Kit(specs, schedules, flows, bindings);
    }

    /** One actor, one fixed clock. Every accepted transition reaches the runner exactly once. */
    public static final class Session implements AutoCloseable {
        private final AbilityController controller;
        private final EngineAbilityActionRunner runner;
        private long tick, sequence;

        public Session(Kit kit, UUID actor, AbilityController.Authority authority,
                       EngineAbilityActionRunner.Host host, Map<EngineId, Long> cooldowns) {
            controller = new AbilityController(actor, UUID.randomUUID(), 0, kit.specs(), authority,
                cooldowns, kit.flows().values(), kit.schedules());
            runner = new EngineAbilityActionRunner(actor, 0, kit.bindings(), host, kit.flows());
        }

        public long now() { return tick; }
        public AbilityController.Snapshot snapshot() { return controller.snapshot(); }
        public long cooldown(EngineId id) { return controller.remainingCooldown(id); }
        public Set<EngineId> tags() { return controller.activeTags(); }

        public void advance() {
            tick++;
            deliver(controller.advance());
        }

        public boolean input(EngineId id, AbilityController.Input input) {
            var result = controller.handle(new AbilityController.Intent(++sequence, id, input));
            deliver(result.transitions());
            return result.status() == AbilityController.Status.ACCEPTED;
        }

        public void finishTick() { check(runner.tick(tick)); }

        private void deliver(List<AbilityController.Transition> transitions) {
            if (!transitions.isEmpty()) check(runner.accept(tick, transitions));
        }

        private static void check(EngineAbilityActionRunner.Report report) {
            if (report.failure() != null) throw report.failure();
            if (report.status() != EngineAbilityActionRunner.Status.ACCEPTED)
                throw new IllegalStateException("Unexpected action clock status " + report.status());
        }

        @Override public void close() {
            try {
                if (!runner.isFaulted() && !runner.isClosed()) deliver(controller.forceCancel());
            } finally {
                runner.abort();
            }
        }
    }
}
