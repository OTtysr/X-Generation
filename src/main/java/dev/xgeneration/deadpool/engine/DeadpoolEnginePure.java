package dev.xgeneration.deadpool.engine;

import dev.xgengine.action.EngineActionSession;
import dev.xgengine.action.EngineFxGraph;
import dev.xgengine.core.EngineId;
import dev.xgengine.motion.EnginePoseSearchDatabase;
import dev.xgengine.ui.EngineUiDocument;
import dev.xgengine.ui.morphe.MorpheHudDrawPlan;
import dev.xgeneration.r6.R6BoneCollider;
import dev.xgeneration.r6.R6FoldRig;
import dev.xgeneration.r6.R6Pose;
import dev.xgeneration.r6.R6Transform;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure, zero-Minecraft-dependency XG ModEngine 0.26.0 math & evaluation helpers for Deadpool.
 * Shared identically by live Forge server/client runtime and headless JDK 17 offline regression suites.
 */
public final class DeadpoolEnginePure {
    public static final double UNITS_PER_PIXEL = 1.0 / 16.0;
    private static final int[] HORIZONS = {3, 6, 10};

    public static final Map<EngineId, Set<EngineId>> ALLOWED_FX_BACKENDS = Map.of(
        EngineId.parse("minecraft:particles"),
        Set.of(
            EngineId.parse("minecraft:crit"),
            EngineId.parse("minecraft:sweep_attack"),
            EngineId.parse("minecraft:electric_spark"),
            EngineId.parse("minecraft:cloud"),
            EngineId.parse("minecraft:heart")
        )
    );

    private static volatile EngineUiDocument.Resolved resolvedHud;

    private DeadpoolEnginePure() {}

    /** Builds authoritative server ActorState (model root at y + 1.50, aligned to body yaw, +Y down in model space). */
    public static EngineActionSession.ActorState actorState(
        double x, double y, double z, float bodyYawDeg, R6FoldRig.Profile profile
    ) {
        // Minecraft bodyYaw=0 faces +Z, right=-X; model space has +Y down, forward=-Z, right=-X.
        // flipY (180° around X) maps (x, y, z) -> (x, -y, -z): feet y=24 -> world y=0, forward -Z -> world +Z!
        // Rotating around world +Y by -bodyYawDeg maps (0, 0, +1) -> (-sin(yaw), 0, cos(yaw)) = exact MC forward.
        double rad = Math.toRadians(-bodyYawDeg);
        R6Transform yaw = R6Transform.axisAngle(0, 1, 0, rad);
        R6Transform flipY = R6Transform.axisAngle(1, 0, 0, Math.PI);
        R6Transform root = yaw.compose(flipY).withTranslation(x, y + 1.50, z);
        return new EngineActionSession.ActorState(root, UNITS_PER_PIXEL, profile, R6Pose.IDENTITY);
    }

    /** Pure SAT OBB-vs-AABB narrowphase intersection check. */
    public static boolean intersectsAny(List<R6BoneCollider.Obb> boxes, R6BoneCollider.Aabb target) {
        for (R6BoneCollider.Obb box : boxes) {
            if (R6BoneCollider.intersects(box, target)) return true;
        }
        return false;
    }

    /** Tests whether an incoming bullet/point intersects any active sword-guard OBB. */
    public static boolean guardBlocksPoint(List<R6BoneCollider.Obb> guardBoxes, double x, double y, double z, double pad) {
        if (guardBoxes == null || guardBoxes.isEmpty()) return false;
        R6BoneCollider.Aabb probe = new R6BoneCollider.Aabb(x - pad, y - pad, z - pad, x + pad, y + pad, z + pad);
        return intersectsAny(guardBoxes, probe);
    }

    /** Pure Motion Matching trajectory predictor in R6 actor-local space (-Z forward, +X left). */
    public static List<EnginePoseSearchDatabase.FuturePoint> predictTrajectory(
        double vxBlocksPerSec, double vzBlocksPerSec, float bodyYawDeg
    ) {
        double yaw = Math.toRadians(bodyYawDeg);
        double forward = -vxBlocksPerSec * Math.sin(yaw) + vzBlocksPerSec * Math.cos(yaw);
        double left = vxBlocksPerSec * Math.cos(yaw) + vzBlocksPerSec * Math.sin(yaw);
        double localVx = Math.max(-12.0, Math.min(12.0, left));
        double localVz = Math.max(-12.0, Math.min(12.0, -forward));
        return List.of(
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[0], localVx * (HORIZONS[0] / 20.0), localVz * (HORIZONS[0] / 20.0), 0.0),
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[1], localVx * (HORIZONS[1] / 20.0), localVz * (HORIZONS[1] / 20.0), 0.0),
            new EnginePoseSearchDatabase.FuturePoint(HORIZONS[2], localVx * (HORIZONS[2] / 20.0), localVz * (HORIZONS[2] / 20.0), 0.0)
        );
    }

    /**
     * Quantizes WASD impulses (forward > 0 = W, left > 0 = A) into 8 clockwise directions:
     * 0=N(F), 1=NE(FR), 2=E(R), 3=SE(BR), 4=S(B), 5=SW(BL), 6=W(L), 7=NW(FL). Neutral defaults to 0 (forward).
     */
    public static int quantizeRollDirection(float forwardImpulse, float leftImpulse) {
        if (Math.abs(forwardImpulse) < 0.1F && Math.abs(leftImpulse) < 0.1F) return 0;
        double right = -leftImpulse;
        double deg = Math.toDegrees(Math.atan2(right, forwardImpulse));
        return ((int) Math.floor((deg + 382.5) / 45.0)) & 7;
    }

    /** Computes unit horizontal world direction [dx, dz] for an 8-way combat roll relative to yawDeg. */
    public static double[] rollDirectionXZ(float yawDeg, int dir8) {
        double worldYawRad = Math.toRadians(yawDeg + (dir8 & 7) * 45.0);
        return new double[]{-Math.sin(worldYawRad), Math.cos(worldYawRad)};
    }

    /** Pure EngineFxGraph evaluation at a given tick with identity anchor. */
    public static EngineFxGraph.Frame sampleHeadlessFx(EngineId fxId, int tick) {
        EngineFxGraph graph = DeadpoolKit.get().fxGraphs.get(fxId);
        if (graph == null) throw new IllegalArgumentException("Unknown FX graph: " + fxId);
        return graph.resolve(ALLOWED_FX_BACKENDS).sample(tick, 42L, 128, anchor -> R6Transform.IDENTITY);
    }

    /** Pure Morphe VANILLA pixel HUD draw-plan evaluation. */
    public static List<MorpheHudDrawPlan.Command> planHud(
        int guiWidth, int guiHeight, boolean visible, int comboStage, boolean deflectActive, float rollReadyRatio
    ) {
        EngineUiDocument.Resolved doc = resolvedHud;
        if (doc == null) {
            doc = DeadpoolKit.get().hudDocument.resolve(Set.of(), Set.of());
            resolvedHud = doc;
        }
        double ratio = Math.max(0.0, Math.min(1.0, rollReadyRatio));
        EngineUiDocument.Snapshot snap = new EngineUiDocument.Snapshot(Map.of(
            DeadpoolKit.UI_VISIBLE, new EngineUiDocument.Bool(visible),
            DeadpoolKit.UI_COMBO_1, new EngineUiDocument.Bool(comboStage >= 1),
            DeadpoolKit.UI_COMBO_2, new EngineUiDocument.Bool(comboStage >= 2),
            DeadpoolKit.UI_COMBO_3, new EngineUiDocument.Bool(comboStage >= 3),
            DeadpoolKit.UI_COMBO_4, new EngineUiDocument.Bool(comboStage >= 4),
            DeadpoolKit.UI_DEFLECT_READY, new EngineUiDocument.Bool(deflectActive),
            DeadpoolKit.UI_ROLL_READY, new EngineUiDocument.Num(ratio)
        ));
        EngineUiDocument.Frame frame = doc.layout(Math.max(1, guiWidth), Math.max(1, guiHeight), snap);
        return MorpheHudDrawPlan.plan(frame, MorpheHudDrawPlan.Style.VANILLA);
    }
}
