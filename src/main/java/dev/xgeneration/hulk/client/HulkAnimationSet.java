package dev.xgeneration.hulk.client;

import dev.xgeneration.hulk.Hulk;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;

import javax.annotation.Nullable;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析并按 Catmull-Rom 样条实时采样 Blockbench 导出的基岩版动画文件（{@code hulk.animation.json}）。
 *
 * <p>零外部动画库依赖，支持循环与单次播放、按骨骼分通道（位置/旋转）采样以及跨动画平滑混合；
 * 仅在客户端资源重载时解析一次。
 */
final class HulkAnimationSet {
    /**
     * 浩克骨骼顺序索引：{@code root, body, head, right_arm, left_arm, right_leg, left_leg}。
     */
    static final int BONE_ROOT = 0;
    static final int BONE_BODY = 1;
    static final int BONE_HEAD = 2;
    static final int BONE_RIGHT_ARM = 3;
    static final int BONE_LEFT_ARM = 4;
    static final int BONE_RIGHT_LEG = 5;
    static final int BONE_LEFT_LEG = 6;
    static final int BONE_COUNT = 7;

    private static final String[] BONE_NAMES = {
        "root", "body", "head", "right_arm", "left_arm", "right_leg", "left_leg"
    };

    private final Map<String, Clip> clips;

    private HulkAnimationSet(Map<String, Clip> clips) {
        this.clips = clips;
    }

    /**
     * 从资源管理器加载并解析指定的基岩版动画 JSON。
     *
     * @param resources 客户端资源管理器
     * @param id 动画资源路径（例如 {@code heroes:animations/hulk.animation.json}）
     * @return 解析完成的动画集合；读取或解析失败时返回 {@code null}
     */
    @Nullable
    static HulkAnimationSet load(ResourceManager resources, ResourceLocation id) {
        try (Reader reader = resources.openAsReader(id)) {
            JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
            JsonObject animations = root.getAsJsonObject("animations");
            if (animations == null) {
                return null;
            }
            Map<String, Clip> parsed = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : animations.entrySet()) {
                JsonObject obj = entry.getValue().getAsJsonObject();
                boolean loop = obj.has("loop") && obj.get("loop").isJsonPrimitive()
                    && obj.get("loop").getAsBoolean();
                float length = obj.has("animation_length") ? obj.get("animation_length").getAsFloat() : 1.0F;
                Track[] rotTracks = new Track[BONE_COUNT];
                Track[] posTracks = new Track[BONE_COUNT];
                JsonObject bonesObj = obj.getAsJsonObject("bones");
                if (bonesObj != null) {
                    for (int i = 0; i < BONE_COUNT; i++) {
                        JsonObject boneObj = bonesObj.getAsJsonObject(BONE_NAMES[i]);
                        if (boneObj == null) {
                            continue;
                        }
                        rotTracks[i] = parseTrack(boneObj.get("rotation"));
                        posTracks[i] = parseTrack(boneObj.get("position"));
                    }
                }
                parsed.put(entry.getKey(), new Clip(loop, Math.max(0.001F, length), rotTracks, posTracks));
            }
            return new HulkAnimationSet(parsed);
        } catch (Exception failure) {
            Hulk.LOGGER.error("无法加载红坦克动画文件 {}", id, failure);
            return null;
        }
    }

    /**
     * 获取指定动画片段；不存在时返回 {@code null}。
     */
    @Nullable
    Clip getClip(String name) {
        return clips.get(name);
    }

    /**
     * 将指定动画片段在 {@code timeSeconds} 时刻采样写入姿态缓冲区（旋转单位：弧度；位置单位：基岩像素且 Y 已翻为 MC 向下为正）。
     *
     * @param name 动画名（例如 {@code animation.hulk.walk}）
     * @param timeSeconds 当前播放时间（秒）
     * @param out 输出姿态缓冲区
     * @return 是否成功找到并采样该动画
     */
    boolean sample(String name, float timeSeconds, Pose out) {
        out.clear();
        Clip clip = clips.get(name);
        if (clip == null) {
            return false;
        }
        float t = clip.loop
            ? positiveMod(timeSeconds, clip.length)
            : Mth.clamp(timeSeconds, 0F, clip.length);
        for (int i = 0; i < BONE_COUNT; i++) {
            Track rot = clip.rotations[i];
            if (rot != null) {
                rot.sample(t, clip.loop, out.rot[i]);
                out.rot[i][0] *= Mth.DEG_TO_RAD;
                out.rot[i][1] *= Mth.DEG_TO_RAD;
                out.rot[i][2] *= Mth.DEG_TO_RAD;
            }
            Track pos = clip.positions[i];
            if (pos != null) {
                pos.sample(t, clip.loop, out.pos[i]);
                // Blockbench 基岩版 Y 向上为正；BedrockModelUtil 转换后的 ModelPart Y 向下为正，故仅翻转 Y 位移。
                out.pos[i][1] = -out.pos[i][1];
            }
        }
        return true;
    }

    /**
     * 按左右对称面镜像采样指定动画（交换左右臂/左右腿并翻转 X 位移及 Y/Z 旋转），
     * 无需改动原动画文件即可让二段连击自然左右交替出拳。
     */
    boolean sampleMirrored(String name, float timeSeconds, Pose out) {
        if (!sample(name, timeSeconds, out)) {
            return false;
        }
        swapAndMirror(out, BONE_RIGHT_ARM, BONE_LEFT_ARM);
        swapAndMirror(out, BONE_RIGHT_LEG, BONE_LEFT_LEG);
        mirrorInPlace(out, BONE_ROOT);
        mirrorInPlace(out, BONE_BODY);
        mirrorInPlace(out, BONE_HEAD);
        return true;
    }

    private static void swapAndMirror(Pose out, int a, int b) {
        float px = out.pos[a][0];
        float py = out.pos[a][1];
        float pz = out.pos[a][2];
        float rx = out.rot[a][0];
        float ry = out.rot[a][1];
        float rz = out.rot[a][2];
        out.pos[a][0] = -out.pos[b][0];
        out.pos[a][1] = out.pos[b][1];
        out.pos[a][2] = out.pos[b][2];
        out.rot[a][0] = out.rot[b][0];
        out.rot[a][1] = -out.rot[b][1];
        out.rot[a][2] = -out.rot[b][2];
        out.pos[b][0] = -px;
        out.pos[b][1] = py;
        out.pos[b][2] = pz;
        out.rot[b][0] = rx;
        out.rot[b][1] = -ry;
        out.rot[b][2] = -rz;
    }

    private static void mirrorInPlace(Pose out, int bone) {
        out.pos[bone][0] = -out.pos[bone][0];
        out.rot[bone][1] = -out.rot[bone][1];
        out.rot[bone][2] = -out.rot[bone][2];
    }

    @Nullable
    private static Track parseTrack(@Nullable JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        List<Keyframe> keys = new ArrayList<>();
        if (element.isJsonArray()) {
            float[] v = readVec(element.getAsJsonArray());
            keys.add(new Keyframe(0F, v[0], v[1], v[2], false));
        } else if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                float time = Float.parseFloat(entry.getKey());
                JsonElement val = entry.getValue();
                boolean catmull = false;
                float[] v;
                if (val.isJsonArray()) {
                    v = readVec(val.getAsJsonArray());
                } else {
                    JsonObject kf = val.getAsJsonObject();
                    catmull = kf.has("lerp_mode") && "catmullrom".equals(kf.get("lerp_mode").getAsString());
                    JsonElement post = kf.get("post");
                    if (post != null && post.isJsonObject() && post.getAsJsonObject().has("vector")) {
                        v = readVec(post.getAsJsonObject().getAsJsonArray("vector"));
                    } else if (post != null && post.isJsonArray()) {
                        v = readVec(post.getAsJsonArray());
                    } else if (kf.has("vector")) {
                        v = readVec(kf.getAsJsonArray("vector"));
                    } else {
                        v = new float[] {0F, 0F, 0F};
                    }
                }
                keys.add(new Keyframe(time, v[0], v[1], v[2], catmull));
            }
        }
        if (keys.isEmpty()) {
            return null;
        }
        keys.sort(Comparator.comparingDouble(k -> k.time));
        return new Track(keys.toArray(new Keyframe[0]));
    }

    private static float[] readVec(JsonArray array) {
        float x = array.size() > 0 ? array.get(0).getAsFloat() : 0F;
        float y = array.size() > 1 ? array.get(1).getAsFloat() : 0F;
        float z = array.size() > 2 ? array.get(2).getAsFloat() : 0F;
        return new float[] {x, y, z};
    }

    private static float positiveMod(float value, float modulus) {
        float m = value % modulus;
        return m < 0F ? m + modulus : m;
    }

    /**
     * 单个基岩版动画片段的元数据与分骨骼轨道。
     */
    record Clip(boolean loop, float length, Track[] rotations, Track[] positions) {
    }

    /**
     * 可复用的 7 骨骼姿态缓冲，避免每帧分配对象。
     */
    static final class Pose {
        final float[][] pos = new float[BONE_COUNT][3];
        final float[][] rot = new float[BONE_COUNT][3];

        void clear() {
            for (int i = 0; i < BONE_COUNT; i++) {
                pos[i][0] = 0F;
                pos[i][1] = 0F;
                pos[i][2] = 0F;
                rot[i][0] = 0F;
                rot[i][1] = 0F;
                rot[i][2] = 0F;
            }
        }

        void copyFrom(Pose other) {
            for (int i = 0; i < BONE_COUNT; i++) {
                System.arraycopy(other.pos[i], 0, pos[i], 0, 3);
                System.arraycopy(other.rot[i], 0, rot[i], 0, 3);
            }
        }

        void blendWith(Pose target, float weight) {
            float w = Mth.clamp(weight, 0F, 1.0F);
            for (int i = 0; i < BONE_COUNT; i++) {
                for (int a = 0; a < 3; a++) {
                    pos[i][a] = Mth.lerp(w, pos[i][a], target.pos[i][a]);
                    rot[i][a] = Mth.lerp(w, rot[i][a], target.rot[i][a]);
                }
            }
        }

        void blendBoneFrom(Pose target, int boneIndex, float weight) {
            float w = Mth.clamp(weight, 0F, 1.0F);
            for (int a = 0; a < 3; a++) {
                pos[boneIndex][a] = Mth.lerp(w, pos[boneIndex][a], target.pos[boneIndex][a]);
                rot[boneIndex][a] = Mth.lerp(w, rot[boneIndex][a], target.rot[boneIndex][a]);
            }
        }
    }

    private record Keyframe(float time, float x, float y, float z, boolean catmull) {
    }

    private static final class Track {
        private final Keyframe[] keys;

        private Track(Keyframe[] keys) {
            this.keys = keys;
        }

        private void sample(float time, boolean loop, float[] out) {
            int count = keys.length;
            if (count == 1 || time <= keys[0].time) {
                out[0] = keys[0].x;
                out[1] = keys[0].y;
                out[2] = keys[0].z;
                return;
            }
            if (time >= keys[count - 1].time) {
                Keyframe last = keys[count - 1];
                out[0] = last.x;
                out[1] = last.y;
                out[2] = last.z;
                return;
            }
            int idx = 0;
            for (int i = 0; i < count - 1; i++) {
                if (time >= keys[i].time && time <= keys[i + 1].time) {
                    idx = i;
                    break;
                }
            }
            Keyframe k1 = keys[idx];
            Keyframe k2 = keys[idx + 1];
            float span = Math.max(0.0001F, k2.time - k1.time);
            float u = Mth.clamp((time - k1.time) / span, 0F, 1.0F);
            if (!k1.catmull && !k2.catmull) {
                out[0] = Mth.lerp(u, k1.x, k2.x);
                out[1] = Mth.lerp(u, k1.y, k2.y);
                out[2] = Mth.lerp(u, k1.z, k2.z);
                return;
            }
            Keyframe k0 = idx > 0 ? keys[idx - 1] : (loop && count > 2 ? keys[count - 2] : k1);
            Keyframe k3 = idx + 2 < count ? keys[idx + 2] : (loop && count > 2 ? keys[1] : k2);
            out[0] = catmullRom(k0.x, k1.x, k2.x, k3.x, u);
            out[1] = catmullRom(k0.y, k1.y, k2.y, k3.y, u);
            out[2] = catmullRom(k0.z, k1.z, k2.z, k3.z, u);
        }

        private static float catmullRom(float p0, float p1, float p2, float p3, float t) {
            float t2 = t * t;
            float t3 = t2 * t;
            return 0.5F * ((2.0F * p1)
                + (-p0 + p2) * t
                + (2.0F * p0 - 5.0F * p1 + 4.0F * p2 - p3) * t2
                + (-p0 + 3.0F * p1 - 3.0F * p2 + p3) * t3);
        }
    }
}
