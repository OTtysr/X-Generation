package dev.xgeneration.deadpool.engine;

import dev.xgengine.action.EngineActionTimeline;
import dev.xgengine.action.EngineFxGraph;
import dev.xgengine.action.EngineFxGraphAsset;
import dev.xgengine.action.EngineMotionAsset;
import dev.xgengine.core.EngineId;
import dev.xgengine.motion.EngineMotionTrajectory;
import dev.xgengine.motion.EnginePoseSearchDatabase;
import dev.xgengine.motion.EnginePoseSearchSpec;
import dev.xgengine.sound.EngineSoundSpec;
import dev.xgengine.sound.EngineSoundSpecAsset;
import dev.xgengine.ui.EngineUiAsset;
import dev.xgengine.ui.EngineUiDocument;
import dev.xgeneration.combat.ActionLibrary;
import dev.xgeneration.r6.R6Bone;
import dev.xgeneration.r6.R6Clip;
import dev.xgeneration.r6.R6Socket;
import dev.xgeneration.r6.R6Transform;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Bundled, version-locked XG ModEngine 0.26.0 resource graph for Deadpool (deadpool26).
 * Resolves all 6 abilities, 4 Flow v2 graphs, 13 unified timelines, 21 R6 adaptive clips,
 * Steve & Alex PoseSearch databases, 5 FX graphs, 7 spatial sound specs, and the Morphe HUD document.
 */
public final class DeadpoolKit {
    public static final String KIT = "deadpool26";

    // --- Abilities (ordinal matches network encoding) ---
    public static final EngineId ABILITY_KATANA_COMBO = id("katana_combo");
    public static final EngineId ABILITY_KATANA_DEFLECT = id("katana_deflect");
    public static final EngineId ABILITY_COMBAT_ROLL = id("combat_roll");
    public static final EngineId ABILITY_DUAL_GUN = id("dual_gun_burst");
    public static final EngineId ABILITY_RACK_DRAW = id("rack_draw");
    public static final EngineId ABILITY_FAST_HEAL = id("fast_heal");

    public static final List<EngineId> ABILITY_ORDER = List.of(
        ABILITY_KATANA_COMBO,
        ABILITY_KATANA_DEFLECT,
        ABILITY_COMBAT_ROLL,
        ABILITY_DUAL_GUN,
        ABILITY_RACK_DRAW,
        ABILITY_FAST_HEAL
    );

    public static final Set<EngineId> FLOW_ABILITIES = Set.of(
        ABILITY_KATANA_COMBO,
        ABILITY_KATANA_DEFLECT,
        ABILITY_DUAL_GUN,
        ABILITY_RACK_DRAW
    );

    // --- Trusted Server Flow & Schedule Tags ---
    public static final EngineId TAG_DUAL_KATANA = tag("deadpool_dual_katana");
    public static final EngineId TAG_DEFLECT_PARRIED = tag("deadpool_deflect_parried");
    public static final EngineId TAG_REQUEST_RELOAD = tag("deadpool_request_reload");
    public static final EngineId TAG_RACK_HOLSTER = tag("deadpool_rack_holster");
    public static final EngineId TAG_DOWNED = tag("deadpool_downed");
    public static final EngineId TAG_IFRAME = tag("deadpool_iframe");

    // --- Unified Action Timelines ---
    public static final EngineId ACT_KATANA_SLASH_1 = id("katana_slash_1");
    public static final EngineId ACT_KATANA_SLASH_2 = id("katana_slash_2");
    public static final EngineId ACT_KATANA_SLASH_3 = id("katana_slash_3");
    public static final EngineId ACT_KATANA_FINISHER = id("katana_finisher");
    public static final EngineId ACT_KATANA_RECOVER = id("katana_recover");
    public static final EngineId ACT_KATANA_DEFLECT = id("katana_deflect");
    public static final EngineId ACT_KATANA_RIPOSTE = id("katana_riposte");
    public static final EngineId ACT_COMBAT_ROLL = id("combat_roll");
    public static final EngineId ACT_DUAL_PISTOL_FIRE = id("dual_pistol_fire");
    public static final EngineId ACT_DUAL_PISTOL_RELOAD = id("dual_pistol_reload");
    public static final EngineId ACT_RACK_BACK = id("rack_reach_back");
    public static final EngineId ACT_RACK_HOLSTER = id("rack_reach_holster");
    public static final EngineId ACT_FAST_HEAL = id("fast_heal_focus");

    public static final List<EngineId> ACTION_ORDER = List.of(
        ACT_KATANA_SLASH_1, ACT_KATANA_SLASH_2, ACT_KATANA_SLASH_3, ACT_KATANA_FINISHER, ACT_KATANA_RECOVER,
        ACT_KATANA_DEFLECT, ACT_KATANA_RIPOSTE, ACT_COMBAT_ROLL,
        ACT_DUAL_PISTOL_FIRE, ACT_DUAL_PISTOL_RELOAD,
        ACT_RACK_BACK, ACT_RACK_HOLSTER, ACT_FAST_HEAL
    );

    // --- Locomotion & PoseSearch ---
    public static final List<String> LOCO_CLIPS = List.of(
        "idle", "walk", "run", "backward", "strafe_left", "strafe_right", "crouch_idle"
    );
    public static final EngineId CLIP_DOWNED_PRONE = id("downed_prone");
    public static final List<EngineId> ROLL_CLIP_IDS = List.of(
        id("combat_roll"),
        id("combat_roll_fr"),
        id("combat_roll_r"),
        id("combat_roll_br"),
        id("combat_roll_b"),
        id("combat_roll_bl"),
        id("combat_roll_l"),
        id("combat_roll_fl")
    );
    public static final EngineId POSE_SEARCH_STEVE = id("steve");
    public static final EngineId POSE_SEARCH_ALEX = id("alex");

    // --- FX Graphs, Sounds & Morphe HUD ---
    public static final EngineId FX_SLASH_ARC = id("katana_slash_arc");
    public static final EngineId FX_CROSS_CLEAVE = id("katana_cross_cleave");
    public static final EngineId FX_DEFLECT_SPARKS = id("deflect_spark_burst");
    public static final EngineId FX_ROLL_DUST = id("roll_dust_trail");
    public static final EngineId FX_REGEN_MIST = id("regen_mist_aura");

    public static final List<EngineId> FX_ORDER = List.of(
        FX_SLASH_ARC, FX_CROSS_CLEAVE, FX_DEFLECT_SPARKS, FX_ROLL_DUST, FX_REGEN_MIST
    );

    public static final List<EngineId> SOUND_ORDER = List.of(
        id("katana_slash_1_sfx"),
        id("katana_slash_2_sfx"),
        id("katana_slash_3_sfx"),
        id("katana_finisher_sfx"),
        id("katana_deflect_sfx"),
        id("combat_roll_sfx"),
        id("fast_heal_sfx")
    );

    public static final EngineId HUD_DOC_ID = id("combat_hud");

    // --- HUD State Keys ---
    public static final EngineId UI_VISIBLE = tag("deadpool_hud_visible");
    public static final EngineId UI_COMBO_1 = tag("deadpool_combo_1");
    public static final EngineId UI_COMBO_2 = tag("deadpool_combo_2");
    public static final EngineId UI_COMBO_3 = tag("deadpool_combo_3");
    public static final EngineId UI_COMBO_4 = tag("deadpool_combo_4");
    public static final EngineId UI_DEFLECT_READY = tag("deadpool_deflect_ready");
    public static final EngineId UI_ROLL_READY = tag("deadpool_roll_ready");

    // --- Canonical R6 Sockets (model pixel offsets on adaptive 6-piece skeleton) ---
    public static final R6Socket SOCKET_RIGHT_BLADE = new R6Socket("right_blade", R6Bone.RIGHT_UPPER_ARM, R6Transform.translation(0, 10, -4));
    public static final R6Socket SOCKET_LEFT_BLADE = new R6Socket("left_blade", R6Bone.LEFT_UPPER_ARM, R6Transform.translation(0, 10, -4));
    public static final R6Socket SOCKET_BACK_LEFT = new R6Socket("back_left", R6Bone.TORSO, R6Transform.translation(2, 4, 2.5));
    public static final R6Socket SOCKET_BACK_RIGHT = new R6Socket("back_right", R6Bone.TORSO, R6Transform.translation(-2, 4, 2.5));
    public static final R6Socket SOCKET_HIP_LEFT = new R6Socket("hip_left", R6Bone.LEFT_UPPER_LEG, R6Transform.translation(2.2, 2.5, 0));
    public static final R6Socket SOCKET_HIP_RIGHT = new R6Socket("hip_right", R6Bone.RIGHT_UPPER_LEG, R6Transform.translation(-2.2, 2.5, 0));
    public static final R6Socket SOCKET_CALF_RIGHT = new R6Socket("calf_right", R6Bone.RIGHT_UPPER_LEG, R6Transform.translation(-2.2, 8.5, 0));

    private static volatile DeadpoolKit instance;

    public final Map<EngineId, ActionLibrary.Take> takes;
    public final ActionLibrary.Kit kit;
    public final Map<EngineId, EngineFxGraph> fxGraphs;
    public final List<EngineSoundSpec> sounds;
    public final EngineUiDocument hudDocument;
    public final R6Clip downedProneClip;
    public final R6Clip[] rollClips;
    public final EnginePoseSearchDatabase steveDb;
    public final EnginePoseSearchDatabase alexDb;

    private DeadpoolKit() {
        Map<EngineId, ActionLibrary.Take> loadedTakes = new LinkedHashMap<>();
        for (EngineId actionId : ACTION_ORDER) {
            loadedTakes.put(actionId, ActionLibrary.take(actionId));
        }
        this.takes = Map.copyOf(loadedTakes);

        this.kit = ActionLibrary.kit(ABILITY_ORDER, FLOW_ABILITIES, id -> {
            ActionLibrary.Take take = takes.get(id);
            return take == null ? null : take.action();
        });

        Map<EngineId, EngineFxGraph> loadedFx = new LinkedHashMap<>();
        for (EngineId fxId : FX_ORDER) {
            loadedFx.put(fxId, EngineFxGraphAsset.load(fxId, ActionLibrary.data("engine_fx_graph", fxId)));
        }
        this.fxGraphs = Map.copyOf(loadedFx);

        this.sounds = SOUND_ORDER.stream()
            .map(sndId -> EngineSoundSpecAsset.load(sndId, ActionLibrary.data("engine_sound", sndId)))
            .toList();

        this.hudDocument = EngineUiAsset.load(HUD_DOC_ID, ActionLibrary.data("engine_ui", HUD_DOC_ID));
        this.downedProneClip = EngineMotionAsset.decode(
            CLIP_DOWNED_PRONE, ActionLibrary.bytes("data", "engine_motion", CLIP_DOWNED_PRONE)).clip();
        this.rollClips = new R6Clip[ROLL_CLIP_IDS.size()];
        for (int i = 0; i < ROLL_CLIP_IDS.size(); i++) {
            EngineId rid = ROLL_CLIP_IDS.get(i);
            this.rollClips[i] = EngineMotionAsset.decode(rid, ActionLibrary.bytes("data", "engine_motion", rid)).clip();
        }

        Map<EngineId, EngineMotionAsset> locoMotions = new LinkedHashMap<>();
        Map<EngineId, EngineMotionTrajectory> locoTrajs = new LinkedHashMap<>();
        for (String name : LOCO_CLIPS) {
            EngineId clipId = id(name);
            EngineId trajId = id(name + "_path");
            locoMotions.put(clipId, EngineMotionAsset.decode(clipId, ActionLibrary.bytes("data", "engine_motion", clipId)));
            locoTrajs.put(trajId, EngineMotionTrajectory.decode(trajId, ActionLibrary.bytes("data", "engine_motion_trajectory", trajId)));
        }
        this.steveDb = EnginePoseSearchDatabase.build(
            EnginePoseSearchSpec.decode(POSE_SEARCH_STEVE, ActionLibrary.bytes("data", "engine_pose_search", POSE_SEARCH_STEVE)),
            locoMotions, locoTrajs);
        this.alexDb = EnginePoseSearchDatabase.build(
            EnginePoseSearchSpec.decode(POSE_SEARCH_ALEX, ActionLibrary.bytes("data", "engine_pose_search", POSE_SEARCH_ALEX)),
            locoMotions, locoTrajs);
    }

    public static DeadpoolKit get() {
        DeadpoolKit current = instance;
        if (current == null) {
            synchronized (DeadpoolKit.class) {
                current = instance;
                if (current == null) {
                    current = new DeadpoolKit();
                    instance = current;
                }
            }
        }
        return current;
    }

    /** Verifies every data <-> assets byte-exact mirror required by XG ModEngine 0.26.0. */
    public void verifyAllVisualMirrors() {
        for (ActionLibrary.Take take : takes.values()) {
            take.verifyVisual();
        }
        verifyExactMirror("engine_motion", "r6", CLIP_DOWNED_PRONE);
        for (EngineId rid : ROLL_CLIP_IDS) {
            verifyExactMirror("engine_motion", "r6", rid);
        }
        for (String name : LOCO_CLIPS) {
            verifyExactMirror("engine_motion", "r6", id(name));
            verifyExactMirror("engine_motion_trajectory", "engine_motion_trajectory", id(name + "_path"));
        }
        verifyExactMirror("engine_pose_search", "engine_pose_search", POSE_SEARCH_STEVE);
        verifyExactMirror("engine_pose_search", "engine_pose_search", POSE_SEARCH_ALEX);
        verifyExactMirror("engine_ui", "engine_ui", HUD_DOC_ID);
    }

    private static void verifyExactMirror(String dataType, String assetType, EngineId id) {
        byte[] d = ActionLibrary.bytes("data", dataType, id);
        byte[] a = ActionLibrary.bytes("assets", assetType, id);
        if (!Arrays.equals(d, a)) {
            throw new IllegalStateException("Data/Asset mirror mismatch for " + id);
        }
    }

    public R6Clip rollClip(int dir8) {
        return rollClips[dir8 & 7];
    }

    public EngineActionTimeline action(EngineId id) {
        ActionLibrary.Take take = takes.get(id);
        if (take == null) throw new IllegalArgumentException("Unknown deadpool26 action: " + id);
        return take.action();
    }

    public static int abilityIndex(EngineId id) {
        return id == null ? -1 : ABILITY_ORDER.indexOf(id);
    }

    public static EngineId abilityByIndex(int index) {
        return (index >= 0 && index < ABILITY_ORDER.size()) ? ABILITY_ORDER.get(index) : null;
    }

    public static int actionIndex(EngineId id) {
        return id == null ? -1 : ACTION_ORDER.indexOf(id);
    }

    public static EngineId actionByIndex(int index) {
        return (index >= 0 && index < ACTION_ORDER.size()) ? ACTION_ORDER.get(index) : null;
    }

    public static int fxIndex(EngineId id) {
        return id == null ? -1 : FX_ORDER.indexOf(id);
    }

    public static EngineId fxByIndex(int index) {
        return (index >= 0 && index < FX_ORDER.size()) ? FX_ORDER.get(index) : null;
    }

    public static EngineId id(String name) {
        return EngineId.parse("xgeneration:" + KIT + "/" + name);
    }

    public static EngineId tag(String name) {
        return EngineId.parse("xgeneration:" + name);
    }
}
