package dev.xgeneration.deadpool.client;

import dev.xgengine.action.EngineFxGraph;
import dev.xgengine.core.EngineId;
import dev.xgeneration.deadpool.engine.DeadpoolKit;
import dev.xgeneration.r6.R6Transform;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Evaluates bundled {@link EngineFxGraph} definitions on the client tick clock,
 * spawning deterministic world-space particle commands anchored to the player or bone sockets.
 * Compatible with Photon & shaders without requiring external .fx files at runtime.
 */
public final class DeadpoolPhoton {
    private static final Map<EngineId, Set<EngineId>> ALLOWED_BACKENDS = Map.of(
        EngineId.parse("minecraft:particles"),
        Set.of(
            EngineId.parse("minecraft:crit"),
            EngineId.parse("minecraft:sweep_attack"),
            EngineId.parse("minecraft:electric_spark"),
            EngineId.parse("minecraft:cloud"),
            EngineId.parse("minecraft:heart")
        )
    );

    private static final class ActiveGraph {
        final int entityId;
        final EngineFxGraph.Resolved resolved;
        final String socket;
        final double fallbackX, fallbackY, fallbackZ;
        final long seed;
        int tick;

        ActiveGraph(int entityId, EngineFxGraph.Resolved resolved, String socket, double x, double y, double z, long seed) {
            this.entityId = entityId;
            this.resolved = resolved;
            this.socket = socket;
            this.fallbackX = x;
            this.fallbackY = y;
            this.fallbackZ = z;
            this.seed = seed;
        }
    }

    private static final List<ActiveGraph> ACTIVE = new ArrayList<>();
    private static long seedCounter = 1L;

    private DeadpoolPhoton() {}

    /** Starts an authoritative server-cued FX graph instance on the client. */
    public static void trigger(int entityId, EngineId fxId, String socket, double x, double y, double z) {
        EngineFxGraph graph = DeadpoolKit.get().fxGraphs.get(fxId);
        if (graph == null) return;
        EngineFxGraph.Resolved resolved = graph.resolve(ALLOWED_BACKENDS);
        if (ACTIVE.size() >= 32) ACTIVE.remove(0);
        ACTIVE.add(new ActiveGraph(entityId, resolved, socket, x, y, z, ++seedCounter * 0x9E3779B97F4A7C15L));
    }

    /** Steps all active EngineFxGraph instances once per client tick. */
    public static void tick(Minecraft mc) {
        if (ACTIVE.isEmpty()) return;
        ClientLevel level = mc.level;
        if (level == null) {
            ACTIVE.clear();
            return;
        }
        Iterator<ActiveGraph> it = ACTIVE.iterator();
        while (it.hasNext()) {
            ActiveGraph ag = it.next();
            if (ag.tick >= ag.resolved.graph().durationTicks()) {
                it.remove();
                continue;
            }
            Entity ent = level.getEntity(ag.entityId);
            R6Transform worldAnchor = resolveWorldAnchor(ent, ag);
            EngineFxGraph.Frame frame = ag.resolved.sample(ag.tick, ag.seed, 64, anchor -> worldAnchor);
            for (EngineFxGraph.Command cmd : frame.commands()) {
                spawnCommand(level, cmd);
            }
            ag.tick++;
        }
    }

    public static void clear() {
        ACTIVE.clear();
    }

    /** Pure headless evaluation helper used by offline tests. */
    public static EngineFxGraph.Frame sampleHeadless(EngineId fxId, int tick) {
        EngineFxGraph graph = DeadpoolKit.get().fxGraphs.get(fxId);
        if (graph == null) throw new IllegalArgumentException("Unknown FX graph: " + fxId);
        return graph.resolve(ALLOWED_BACKENDS).sample(tick, 42L, 128, anchor -> R6Transform.IDENTITY);
    }

    private static R6Transform resolveWorldAnchor(Entity ent, ActiveGraph ag) {
        if (ent == null) {
            return R6Transform.translation(ag.fallbackX, ag.fallbackY, ag.fallbackZ);
        }
        double yawRad = Math.toRadians(-ent.getYRot());
        Vec3 forward = ent.getViewVector(1.0F);
        double ox = ent.getX();
        double oy = ent.getY() + 1.05;
        double oz = ent.getZ();
        if ("right_hand".equals(ag.socket) || "left_hand".equals(ag.socket)) {
            double side = "right_hand".equals(ag.socket) ? 1.0 : -1.0;
            double rYaw = Math.toRadians(ent.getYRot());
            ox += -Math.cos(rYaw) * 0.36 * side + forward.x * 0.45;
            oy += forward.y * 0.30;
            oz += -Math.sin(rYaw) * 0.36 * side + forward.z * 0.45;
        } else if ("pelvis".equals(ag.socket)) {
            oy = ent.getY() + 0.45;
        }
        return R6Transform.axisAngle(0, 1, 0, yawRad).withTranslation(ox, oy, oz);
    }

    private static void spawnCommand(ClientLevel level, EngineFxGraph.Command cmd) {
        String path = cmd.resource().path();
        ParticleOptions particle = switch (path) {
            case "sweep_attack" -> ParticleTypes.SWEEP_ATTACK;
            case "electric_spark" -> ParticleTypes.ELECTRIC_SPARK;
            case "cloud" -> ParticleTypes.CLOUD;
            case "heart" -> new DustParticleOptions(
                new Vector3f((float) cmd.color().r(), (float) cmd.color().g(), (float) cmd.color().b()),
                Math.max(0.5F, (float) cmd.size()));
            default -> {
                // Use crimson-tinted dust for colored slash/cleave accents alongside crisp steel crits
                if (cmd.color().r() > 0.8 && cmd.color().g() < 0.3) {
                    yield new DustParticleOptions(
                        new Vector3f((float) cmd.color().r(), (float) cmd.color().g(), (float) cmd.color().b()),
                        Math.max(0.65F, (float) cmd.size()));
                }
                yield ParticleTypes.CRIT;
            }
        };
        level.addParticle(
            particle,
            cmd.position().x(), cmd.position().y(), cmd.position().z(),
            cmd.velocity().x(), cmd.velocity().y(), cmd.velocity().z()
        );
    }
}
