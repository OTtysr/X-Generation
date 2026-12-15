package dev.xgeneration.phoenixfive;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.threetag.palladium.client.model.animation.PalladiumAnimation;
import net.threetag.palladium.event.PalladiumClientEvents;
import net.threetag.palladium.util.Easing;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Exact Blockbench keyframe animation player for all 18 user-authored Phoenix Cyclops animations!
 * Loads assets/xgeneration/animations/phoenix_cyclops.json and evaluates Catmull-Rom / linear
 * bone channels with exact Waist -> Head/Body/Right Arm/Left Arm kinematic hierarchy and
 * dynamic speed scaling (Rage & Dark Phoenix windup/recovery speed bonus!).
 */
public final class PhoenixFiveAnimation extends PalladiumAnimation {
    private record Keyframe(float t, String interp, float x, float y, float z) {}

    private static final class BoneTrack {
        final List<Keyframe> rot = new ArrayList<>();
        final List<Keyframe> pos = new ArrayList<>();
    }

    private static final class Clip {
        final float length;
        final boolean loop;
        final Map<String, BoneTrack> bones = new HashMap<>();

        Clip(float length, boolean loop) {
            this.length = Math.max(0.05f, length);
            this.loop = loop;
        }
    }

    private static final class ActiveAnim {
        final String name;
        final float speedMult;
        final long startTick;
        final int durationTicks; // < 0 means hold/loop until cleared

        ActiveAnim(String name, float speedMult, long startTick, int durationTicks) {
            this.name = name;
            this.speedMult = Math.max(0.25f, speedMult);
            this.startTick = startTick;
            this.durationTicks = durationTicks;
        }
    }

    private static final Map<Integer, ActiveAnim> ACTIVE = new HashMap<>();
    private static Map<String, Clip> clips;

    // Standard Minecraft HumanoidModel pivots relative to Waist (0, 12, 0) in MC pixel space (Y-down, right=-X)
    private static final Vector3f OFF_HEAD = new Vector3f(0f, -12f, 0f);
    private static final Vector3f OFF_BODY = new Vector3f(0f, -12f, 0f);
    private static final Vector3f OFF_RARM = new Vector3f(-5f, -10f, 0f);
    private static final Vector3f OFF_LARM = new Vector3f(5f, -10f, 0f);

    private PhoenixFiveAnimation() {
        super(50);
    }

    static void register() {
        loadClips();
        PalladiumClientEvents.REGISTER_ANIMATIONS.register(registry ->
            registry.accept(XGeneration.id("phoenix_cyclops_bb_anims"), new PhoenixFiveAnimation()));
    }

    static void clear() {
        ACTIVE.clear();
    }

    static void onAnim(PhoenixFiveFx.AnimPacket pkt) {
        var lvl = Minecraft.getInstance().level;
        if (lvl == null) return;
        if (pkt.animName() == null || pkt.animName().isEmpty() || pkt.durationTicks() == 0) {
            ACTIVE.remove(pkt.entityId());
            return;
        }
        ActiveAnim cur = ACTIVE.get(pkt.entityId());
        if (!pkt.forceRestart() && cur != null && cur.name.equals(pkt.animName()) && cur.durationTicks == pkt.durationTicks()) {
            return;
        }
        ACTIVE.put(pkt.entityId(), new ActiveAnim(pkt.animName(), pkt.speedMult(), lvl.getGameTime(), pkt.durationTicks()));
    }

    private static Map<String, Clip> loadClips() {
        if (clips != null) return clips;
        Map<String, Clip> map = new HashMap<>();
        try (var stream = PhoenixFiveAnimation.class.getResourceAsStream("/assets/xgeneration/animations/phoenix_cyclops.json")) {
            if (stream != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
                for (var entry : root.entrySet()) {
                    JsonObject obj = entry.getValue().getAsJsonObject();
                    float len = obj.get("length").getAsFloat();
                    boolean loop = "loop".equals(obj.get("loop").getAsString());
                    Clip clip = new Clip(len, loop);
                    JsonObject bonesObj = obj.getAsJsonObject("bones");
                    for (var bEntry : bonesObj.entrySet()) {
                        BoneTrack bt = new BoneTrack();
                        JsonObject chObj = bEntry.getValue().getAsJsonObject();
                        readChannel(chObj, "rotation", bt.rot);
                        readChannel(chObj, "position", bt.pos);
                        clip.bones.put(bEntry.getKey(), bt);
                    }
                    map.put(entry.getKey(), clip);
                }
            }
        } catch (Throwable ignored) {}
        clips = map;
        return clips;
    }

    private static void readChannel(JsonObject chObj, String key, List<Keyframe> out) {
        if (!chObj.has(key)) return;
        for (JsonElement el : chObj.getAsJsonArray(key)) {
            JsonObject k = el.getAsJsonObject();
            var arr = k.getAsJsonArray("v");
            out.add(new Keyframe(
                k.get("t").getAsFloat(),
                k.has("i") ? k.get("i").getAsString() : "linear",
                arr.get(0).getAsFloat(),
                arr.get(1).getAsFloat(),
                arr.get(2).getAsFloat()
            ));
        }
    }

    @Override
    public void animate(Builder builder, AbstractClientPlayer player, HumanoidModel<?> model,
                        FirstPersonContext firstPerson, float partialTicks) {
        var lvl = Minecraft.getInstance().level;
        if (lvl == null || !PhoenixFive.worn(player)) return;
        ActiveAnim active = ACTIVE.get(player.getId());
        if (active == null) return;

        Clip clip = loadClips().get(active.name);
        if (clip == null) return;

        float ageTicks = (lvl.getGameTime() - active.startTick) + partialTicks;
        if (active.durationTicks > 0 && ageTicks > active.durationTicks) {
            ACTIVE.remove(player.getId());
            return;
        }

        // Convert elapsed ticks -> clip seconds scaled by Rage / Dark Phoenix windup speed!
        float rawSec = (ageTicks / 20.0f) * active.speedMult;
        float tSec = clip.loop ? (rawSec % clip.length) : Mth.clamp(rawSec, 0f, clip.length);
        float blend = Mth.clamp(ageTicks / 2.5f, 0f, 1f);
        if (active.durationTicks > 0 && active.durationTicks - ageTicks < 3.0f) {
            blend = Math.min(blend, Mth.clamp((active.durationTicks - ageTicks) / 3.0f, 0f, 1f));
        }
        if (blend <= 0.01f) return;

        // Evaluate Blockbench bones (converting BB coords -> MC HumanoidModel coords: rx=-bbRx, ry=-bbRy, rz=+bbRz; dx=-bbDx, dy=-bbDy, dz=+bbDz)
        Vector3f wRotBB = sample(clip, "Waist", true, tSec);
        Vector3f wPosBB = sample(clip, "Waist", false, tSec);
        Vector3f bRotBB = sample(clip, "Body", true, tSec);
        Vector3f hRotBB = sample(clip, "Head", true, tSec);
        Vector3f raRotBB = sample(clip, "Right Arm", true, tSec);
        Vector3f laRotBB = sample(clip, "Left Arm", true, tSec);
        Vector3f rlRotBB = sample(clip, "Right Leg", true, tSec);
        Vector3f rlPosBB = sample(clip, "Right Leg", false, tSec);
        Vector3f llRotBB = sample(clip, "Left Leg", true, tSec);
        Vector3f llPosBB = sample(clip, "Left Leg", false, tSec);

        // First-person arm emphasis for punchy melee/skill feedback
        if (firstPerson.firstPerson()) {
            applyPart(builder, PlayerModelPart.RIGHT_ARM,
                -raRotBB.x * 0.55f, -raRotBB.y * 0.55f, raRotBB.z * 0.55f, 0f, 0f, 0f, blend);
            applyPart(builder, PlayerModelPart.LEFT_ARM,
                -laRotBB.x * 0.55f, -laRotBB.y * 0.55f, laRotBB.z * 0.55f, 0f, 0f, 0f, blend);
            return;
        }

        // Exact Waist quaternion in MC ModelPart space (Z * Y * X order)
        Quaternionf qWaist = mcQuat(-wRotBB.x, -wRotBB.y, wRotBB.z);
        Vector3f waistPosMc = new Vector3f(-wPosBB.x, -wPosBB.y, wPosBB.z);

        // Apply Waist-parented upper body parts using ABSOLUTE standing pivots + Blockbench delta
        // so holding Sneak (vanilla crouch offsets!) NEVER distorts the Blockbench animation!
        applyChildOfWaist(builder, PlayerModelPart.CHEST, qWaist, waistPosMc, OFF_BODY,
            0f, 0f, 0f, -bRotBB.x, -bRotBB.y, bRotBB.z, blend);
        applyChildOfWaist(builder, PlayerModelPart.HEAD, qWaist, waistPosMc, OFF_HEAD,
            0f, 0f, 0f, -hRotBB.x, -hRotBB.y, hRotBB.z, blend);
        applyChildOfWaist(builder, PlayerModelPart.RIGHT_ARM, qWaist, waistPosMc, OFF_RARM,
            -5f, 2f, 0f, -raRotBB.x, -raRotBB.y, raRotBB.z, blend);
        applyChildOfWaist(builder, PlayerModelPart.LEFT_ARM, qWaist, waistPosMc, OFF_LARM,
            5f, 2f, 0f, -laRotBB.x, -laRotBB.y, laRotBB.z, blend);

        // Root-level legs (absolute standing hip pivots +/-1.9, 12.0, 0.0 -> overrides crouch leg shift!)
        applyPart(builder, PlayerModelPart.RIGHT_LEG,
            -rlRotBB.x, -rlRotBB.y, rlRotBB.z, -1.9f - rlPosBB.x, 12.0f - rlPosBB.y, rlPosBB.z, blend);
        applyPart(builder, PlayerModelPart.LEFT_LEG,
            -llRotBB.x, -llRotBB.y, llRotBB.z, 1.9f - llPosBB.x, 12.0f - llPosBB.y, llPosBB.z, blend);
    }

    private static void applyChildOfWaist(Builder builder, PlayerModelPart part,
                                          Quaternionf qWaist, Vector3f waistPosMc, Vector3f baseOff,
                                          float restX, float restY, float restZ,
                                          float localRxDeg, float localRyDeg, float localRzDeg, float blend) {
        Vector3f rotated = new Vector3f(baseOff).rotate(qWaist);
        float absX = restX + waistPosMc.x + (rotated.x - baseOff.x);
        float absY = restY + waistPosMc.y + (rotated.y - baseOff.y);
        float absZ = restZ + waistPosMc.z + (rotated.z - baseOff.z);

        Quaternionf qTotal = new Quaternionf(qWaist).mul(mcQuat(localRxDeg, localRyDeg, localRzDeg));
        Vector3f eulerDeg = toMcEulerZYXDegrees(qTotal);
        applyPart(builder, part, eulerDeg.x, eulerDeg.y, eulerDeg.z, absX, absY, absZ, blend);
    }

    private static void applyPart(Builder builder, PlayerModelPart part,
                                  float rxDeg, float ryDeg, float rzDeg,
                                  float absX, float absY, float absZ, float blend) {
        builder.get(part)
            .setXRotDegrees(rxDeg)
            .setYRotDegrees(ryDeg)
            .setZRotDegrees(rzDeg)
            .setX(absX)
            .setY(absY)
            .setZ(absZ)
            .animate(Easing.LINEAR, blend);
    }

    /** Builds quaternion matching Minecraft ModelPart's Z * Y * X Euler order. */
    private static Quaternionf mcQuat(float rxDeg, float ryDeg, float rzDeg) {
        return new Quaternionf()
            .rotateZ(rzDeg * Mth.DEG_TO_RAD)
            .rotateY(ryDeg * Mth.DEG_TO_RAD)
            .rotateX(rxDeg * Mth.DEG_TO_RAD);
    }

    /** Extracts (rx, ry, rz) degrees such that Rz(rz) * Ry(ry) * Rx(rx) == q. */
    private static Vector3f toMcEulerZYXDegrees(Quaternionf q) {
        Matrix3f m = new Matrix3f().rotation(q);
        float sinY = Mth.clamp(-m.m02, -1.0f, 1.0f);
        float ry = (float) Math.asin(sinY);
        float rx, rz;
        if (Math.abs(sinY) < 0.9999f) {
            rx = (float) Math.atan2(m.m12, m.m22);
            rz = (float) Math.atan2(m.m01, m.m00);
        } else {
            rx = (float) Math.atan2(-m.m21, m.m11);
            rz = 0f;
        }
        return new Vector3f(rx * Mth.RAD_TO_DEG, ry * Mth.RAD_TO_DEG, rz * Mth.RAD_TO_DEG);
    }

    private static Vector3f sample(Clip clip, String boneName, boolean isRot, float t) {
        BoneTrack bt = clip.bones.get(boneName);
        if (bt == null) return new Vector3f();
        List<Keyframe> list = isRot ? bt.rot : bt.pos;
        if (list.isEmpty()) return new Vector3f();
        if (list.size() == 1 || t <= list.get(0).t) {
            Keyframe k = list.get(0);
            return new Vector3f(k.x, k.y, k.z);
        }
        int last = list.size() - 1;
        if (t >= list.get(last).t) {
            Keyframe k = list.get(last);
            return new Vector3f(k.x, k.y, k.z);
        }
        int i = 0;
        while (i < last - 1 && list.get(i + 1).t < t) i++;
        Keyframe k1 = list.get(i);
        Keyframe k2 = list.get(i + 1);
        float span = Math.max(1e-4f, k2.t - k1.t);
        float u = Mth.clamp((t - k1.t) / span, 0f, 1f);

        if ("catmullrom".equals(k1.interp) || "catmullrom".equals(k2.interp)) {
            Keyframe k0 = list.get(Math.max(0, i - 1));
            Keyframe k3 = list.get(Math.min(last, i + 2));
            return new Vector3f(
                catmull(k0.x, k1.x, k2.x, k3.x, u),
                catmull(k0.y, k1.y, k2.y, k3.y, u),
                catmull(k0.z, k1.z, k2.z, k3.z, u)
            );
        }
        return new Vector3f(Mth.lerp(u, k1.x, k2.x), Mth.lerp(u, k1.y, k2.y), Mth.lerp(u, k1.z, k2.z));
    }

    private static float catmull(float p0, float p1, float p2, float p3, float t) {
        float t2 = t * t;
        float t3 = t2 * t;
        return 0.5f * ((2f * p1)
            + (-p0 + p2) * t
            + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2
            + (-p0 + 3f * p1 - 3f * p2 + p3) * t3);
    }
}
