package dev.xgeneration.deadpool;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 死侍六槽武器挂架的离线自检：不启动游戏客户端，不访问存档或键鼠。
 *
 * <p>覆盖：六槽布局与几何投影/拾取不变量、服务端槽位搬移与空槽/越界/非死侍反例、
 * 动画弹簧/轨迹/惯性/悬停/脉冲数学，以及技能 JSON、中英文翻译键与战衣双刀骨骼资源。</p>
 */
public final class DeadpoolRackChecks {
    private static int assertions;
    private static String section = "";

    private DeadpoolRackChecks() {}

    public static void main(String[] args) {
        checkLayout();
        checkServerRules();
        checkAnimation();
        checkResources();
        System.out.println("DeadpoolRackChecks: ALL PASS (" + assertions + " assertions)");
    }

    private static void begin(String name) {
        section = name;
        System.out.println("[section] " + name);
    }

    private static void expect(boolean condition, String message) {
        assertions++;
        if (!condition) throw new AssertionError(section + ": " + message);
    }

    private static void expectNear(float actual, float expected, float epsilon, String message) {
        expect(Math.abs(actual - expected) <= epsilon,
            message + " expected=" + expected + " actual=" + actual);
    }

    private static void expectArrayNear(float[] actual, float[] expected, float epsilon, String message) {
        expect(actual != null && expected != null && actual.length == expected.length,
            message + " length mismatch");
        for (int i = 0; i < expected.length; i++) {
            expectNear(actual[i], expected[i], epsilon, message + "[" + i + "]");
        }
    }

    // ------------------------------------------------------------------ 布局与几何
    private static void checkLayout() {
        begin("layout");
        expect(DeadpoolRackLayout.SLOT_COUNT == 6, "six slots");
        Set<String> keys = new HashSet<>();
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            String key = DeadpoolRackLayout.slotKey(slot);
            expect(key != null && !key.isBlank(), "slot key non-empty " + slot);
            expect(keys.add(key), "slot key unique " + key);
            expect(DeadpoolRackLayout.slotTranslationKey(slot)
                .equals("hud.xgeneration.deadpool.rack.slot." + key), "slot translation key " + slot);
            float[] anchor = DeadpoolRackLayout.anchorPx(slot);
            float[] rotation = DeadpoolRackLayout.itemRotation(slot);
            float[] tip = DeadpoolRackLayout.hitTipPx(slot);
            expect(anchor.length == 3 && rotation.length == 3 && tip.length == 3, "vector lengths " + slot);
            for (float value : anchor) expect(Float.isFinite(value), "finite anchor " + slot);
            for (float value : rotation) expect(Float.isFinite(value), "finite rotation " + slot);
            for (float value : tip) expect(Float.isFinite(value), "finite hit tip " + slot);
            float scale = DeadpoolRackLayout.itemScale(slot);
            expect(scale > 0.3F && scale < 1.2F, "sane item scale slot " + slot);
            // 返回副本，修改不影响内部表
            anchor[0] = 999.0F;
            expect(DeadpoolRackLayout.anchorPx(slot)[0] != 999.0F, "anchor defensive copy " + slot);
            // 命中线段长度等于该槽位定义长度
            double length = Math.hypot(tip[0] - DeadpoolRackLayout.anchorPx(slot)[0],
                tip[1] - DeadpoolRackLayout.anchorPx(slot)[1]);
            expect(length > 6.0D && length < 16.0D, "hit segment length slot " + slot + " = " + length);
        }
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            expect(!DeadpoolRackLayout.defaultKatana(slot), "slot " + slot + " no default katana");
        }
        expect(DeadpoolRackLayout.defaultKatanaBone(0).equals("katana_right"), "right katana bone");
        expect(DeadpoolRackLayout.defaultKatanaBone(1).equals("katana_left"), "left katana bone");
        expect(DeadpoolRackLayout.parentPart(0) == DeadpoolRackLayout.PARENT_BODY, "slot 0 parent body");
        expect(DeadpoolRackLayout.parentPart(1) == DeadpoolRackLayout.PARENT_BODY, "slot 1 parent body");
        expect(DeadpoolRackLayout.parentPart(2) == DeadpoolRackLayout.PARENT_BODY, "slot 2 parent body");
        expect(DeadpoolRackLayout.parentPart(3) == DeadpoolRackLayout.PARENT_BODY, "slot 3 parent body");
        expect(DeadpoolRackLayout.parentPart(4) == DeadpoolRackLayout.PARENT_RIGHT_LEG, "slot 4 parent right leg");
        expect(DeadpoolRackLayout.parentPart(5) == DeadpoolRackLayout.PARENT_LEFT_LEG, "slot 5 parent left leg");
        // 左右成对对称：挂点 x/z 镜像、Z 旋转相反、缩放一致
        int[][] pairs = {{0, 1}, {2, 3}, {4, 5}};
        for (int[] pair : pairs) {
            float[] a = DeadpoolRackLayout.anchorPx(pair[0]);
            float[] b = DeadpoolRackLayout.anchorPx(pair[1]);
            expectNear(a[0], -b[0], 0.001F, "mirror anchor x pair " + pair[0]);
            expectNear(a[1], b[1], 0.001F, "mirror anchor y pair " + pair[0]);
            // 原版交叉双刀左右 z 深度略有错位避免穿插（约 0.35px），新增腰部/大腿挂点严格镜像。
            expectNear(a[2], b[2], pair[0] <= 1 ? 0.4F : 0.001F, "mirror anchor z pair " + pair[0]);
            expectNear(DeadpoolRackLayout.itemRotation(pair[0])[2],
                -DeadpoolRackLayout.itemRotation(pair[1])[2], 0.001F, "mirror rz pair " + pair[0]);
            expectNear(DeadpoolRackLayout.itemScale(pair[0]),
                DeadpoolRackLayout.itemScale(pair[1]), 0.001F, "mirror scale pair " + pair[0]);
        }
        // 挂点应位于身体外侧/背后：后背 z>0，腰部 z>0，大腿 z≈0
        expect(DeadpoolRackLayout.anchorPx(0)[2] > 1.5F && DeadpoolRackLayout.anchorPx(1)[2] > 1.5F, "back z");
        expect(DeadpoolRackLayout.anchorPx(2)[2] > 1.0F && DeadpoolRackLayout.anchorPx(3)[2] > 1.0F, "hip z");
        expect(Math.abs(DeadpoolRackLayout.anchorPx(4)[2]) < 0.5F, "thigh z");

        // 背面法线与遮挡：背视全可见，正视仅腿槽可见
        expectNear(DeadpoolRackLayout.backFacing(180.0F, 0.0F, 0.0F), 1.0F, 0.001F, "back facing at 180");
        expectNear(DeadpoolRackLayout.backFacing(0.0F, 0.0F, 0.0F), -1.0F, 0.001F, "back facing at 0");
        expect(DeadpoolRackLayout.backVisible(0, 1.0F), "back slot visible from back");
        expect(!DeadpoolRackLayout.backVisible(0, -1.0F), "back slot hidden from front");
        expect(DeadpoolRackLayout.backVisible(4, -1.0F), "leg slot visible from front");
        expect(!DeadpoolRackLayout.backVisible(0, -0.251F), "occlusion threshold below");
        expect(DeadpoolRackLayout.backVisible(0, -0.25F), "occlusion threshold exactly visible");

        // 投影：中心对称、有限、与默认参数一致
        float cx = 320.0F;
        float cy = 210.0F;
        float scale = 72.0F;
        float[] a0 = DeadpoolRackLayout.project(DeadpoolRackLayout.anchorPx(0), scale, cx, cy, 180.0F, 0.0F, 0.0F);
        float[] a1 = DeadpoolRackLayout.project(DeadpoolRackLayout.anchorPx(1), scale, cx, cy, 180.0F, 0.0F, 0.0F);
        expect(a0[0] < cx && a1[0] > cx, "back slot x mirrored around center");
        expectNear(a0[0] + a1[0], 2.0F * cx, 0.01F, "back anchors symmetric x");
        expect(Float.isFinite(a0[0]) && Float.isFinite(a0[1]), "project finite");
        // 点 (0,16,0) 换算后应落在角色躯干附近而非屏幕无穷远
        float[] mid = DeadpoolRackLayout.project(new float[]{0.0F, 16.0F, 0.0F}, scale, cx, cy, 180.0F, 0.0F, 0.0F);
        expect(Math.abs(mid[0] - cx) < 0.01F, "center x projection");
        expect(Math.abs(mid[1] - cy) < scale, "center y projection sane");

        // 拾取：命中挂点-刀尖线段、空槽/未占用不误判、正面遮挡、越界返回 -1
        float[] anchor0 = DeadpoolRackLayout.anchorPx(0);
        float[] tip0 = DeadpoolRackLayout.hitTipPx(0);
        float[] pA = DeadpoolRackLayout.project(anchor0, scale, cx, cy, 180.0F, 0.0F, 0.0F);
        float[] pB = DeadpoolRackLayout.project(tip0, scale, cx, cy, 180.0F, 0.0F, 0.0F);
        double mx = (pA[0] + pB[0]) * 0.5D;
        double my = (pA[1] + pB[1]) * 0.5D;
        expect(DeadpoolRackLayout.pickSlot(mx, my, cx, cy, scale, 180.0F, 0.0F, 0.0F, 1, true) == 0,
            "pick occupied back right");
        expect(DeadpoolRackLayout.pickSlot(mx, my, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0, false) == -1,
            "empty slot not picked when defaults excluded");
        expect(DeadpoolRackLayout.pickSlot(mx, my, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0, true) == -1,
            "empty slot 0 has no default katana");
        expect(DeadpoolRackLayout.pickSlot(mx, my, cx, cy, scale, 0.0F, 0.0F, 0.0F, 1, true) == -1,
            "back slot occluded from front view");
        float[] thighTip = DeadpoolRackLayout.project(DeadpoolRackLayout.modelHitTipPx(5), scale, cx, cy, 0.0F, 0.0F, 0.0F);
        float[] thighAnchor = DeadpoolRackLayout.project(DeadpoolRackLayout.modelAnchorPx(5), scale, cx, cy, 0.0F, 0.0F, 0.0F);
        expect(DeadpoolRackLayout.pickSlot((thighAnchor[0] + thighTip[0]) * 0.5D, (thighAnchor[1] + thighTip[1]) * 0.5D,
            cx, cy, scale, 0.0F, 0.0F, 0.0F, 1 << 5, true) == 5, "pick visible thigh slot from front");
        float[] hipA = DeadpoolRackLayout.project(DeadpoolRackLayout.anchorPx(2), scale, cx, cy, 180.0F, 0.0F, 0.0F);
        float[] hipB = DeadpoolRackLayout.project(DeadpoolRackLayout.hitTipPx(2), scale, cx, cy, 180.0F, 0.0F, 0.0F);
        double hipMidX = (hipA[0] + hipB[0]) * 0.5D;
        double hipMidY = (hipA[1] + hipB[1]) * 0.5D;
        int hipPicked = DeadpoolRackLayout.pickSlot(hipMidX, hipMidY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 1 << 2, true);
        expect(hipPicked == 2, "pick occupied hip slot");
        expect(DeadpoolRackLayout.pickSlot(hipMidX, hipMidY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0, false) == -1,
            "empty non-default hip slot not picked");
        expect(DeadpoolRackLayout.pickSlot(hipMidX, hipMidY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0, true) == -1,
            "empty slots not picked without stored items");
        // 严格几何重叠：取默认刀槽 0 与真实占用后腰槽 2 两条命中线段的实际交点，而非近似中点。
        double r0x = pB[0] - pA[0];
        double r0y = pB[1] - pA[1];
        double r2x = hipB[0] - hipA[0];
        double r2y = hipB[1] - hipA[1];
        double cross = r0x * r2y - r0y * r2x;
        expect(Math.abs(cross) > 1.0E-4D, "overlap regression lines not parallel");
        double qx = hipA[0] - pA[0];
        double qy = hipA[1] - pA[1];
        double t0 = (qx * r2y - qy * r2x) / cross;
        double t2 = (qx * r0y - qy * r0x) / cross;
        expect(t0 > 0.0D && t0 < 1.0D && t2 > 0.0D && t2 < 1.0D,
            "overlap regression intersection inside both segments t0=" + t0 + " t2=" + t2);
        double overlapX = pA[0] + r0x * t0;
        double overlapY = pA[1] + r0y * t0;
        expect(DeadpoolRackLayout.distanceToSegment(overlapX, overlapY, pA[0], pA[1], pB[0], pB[1]) < 0.001D,
            "overlap point strictly on default katana hit segment");
        expect(DeadpoolRackLayout.distanceToSegment(overlapX, overlapY, hipA[0], hipA[1], hipB[0], hipB[1]) < 0.001D,
            "overlap point strictly on occupied hip hit segment");
        expect(DeadpoolRackLayout.pickSlot(overlapX, overlapY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 1 << 2, true) == 2,
            "occupied item beats overlapping empty default katana");
        expect(DeadpoolRackLayout.pickSlot(overlapX, overlapY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 1 << 2, false) == 2,
            "occupied item still picked when defaults excluded");
        expect(DeadpoolRackLayout.pickSlot(overlapX, overlapY, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0, true) == -1,
            "empty slots not picked at overlap when no slot occupied");
        expect(DeadpoolRackLayout.pickSlot(-9999.0D, -9999.0D, cx, cy, scale, 180.0F, 0.0F, 0.0F, 0x3F, true) == -1,
            "far mouse misses");
        expect(DeadpoolRackLayout.pickSlot(mx, my, cx, cy, 0.0F, 180.0F, 0.0F, 0.0F, 0x3F, true) == -1,
            "non-positive scale misses");
        // 点到线段距离
        expectNear((float) DeadpoolRackLayout.distanceToSegment(5, 3, 0, 0, 10, 0), 3.0F, 0.001F, "segment distance");
        expectNear((float) DeadpoolRackLayout.distanceToSegment(0, 0, 0, 0, 0, 0), 0.0F, 0.001F, "degenerate segment");
    }

    // ------------------------------------------------------------------ 服务端规则反例
    private static void checkServerRules() {
        begin("server-rules");
        expect(DeadpoolRack.firstEmptySlot(0) == 0, "empty mask first empty 0");
        expect(DeadpoolRack.firstEmptySlot(0b101011) == 2, "mask 101011 first empty 2");
        expect(DeadpoolRack.firstEmptySlot(0b111110) == 0, "mask 111110 first empty 0");
        expect(DeadpoolRack.firstEmptySlot(0b111111) == -1, "full mask no empty slot");
        // 手枪优先大腿外侧（4 -> 5 -> 后腰 2/3 -> 背部 0/1），手雷优先后腰（2 -> 3），长武器优先背部（0 -> 1）
        expect(DeadpoolRack.preferredEmptySlot(0, DeadpoolRack.SlotPreference.HANDGUN) == 4, "handgun prefers right thigh");
        expect(DeadpoolRack.preferredEmptySlot(1 << 4, DeadpoolRack.SlotPreference.HANDGUN) == 5, "second handgun prefers left thigh");
        expect(DeadpoolRack.preferredEmptySlot((1 << 4) | (1 << 5), DeadpoolRack.SlotPreference.HANDGUN) == 2, "handgun falls back to hip");
        expect(DeadpoolRack.preferredEmptySlot(0, DeadpoolRack.SlotPreference.GRENADE) == 2, "grenade prefers right hip");
        expect(DeadpoolRack.preferredEmptySlot(0, DeadpoolRack.SlotPreference.BACK_WEAPON) == 0, "back weapon prefers back");
        expect(DeadpoolRack.preferredEmptySlot(0b111111, DeadpoolRack.SlotPreference.HANDGUN) == -1, "handgun full mask");

        expect(DeadpoolRack.classifyStore(0, false) == DeadpoolRack.Transfer.STORE, "store into empty rack");
        expect(DeadpoolRack.classifyStore(0b111110, false) == DeadpoolRack.Transfer.STORE, "store into last slot");
        expect(DeadpoolRack.classifyStore(0, true) == DeadpoolRack.Transfer.REJECT, "store with empty hand rejected");
        expect(DeadpoolRack.classifyStore(0b111111, false) == DeadpoolRack.Transfer.REJECT, "store when full rejected");
        expect(DeadpoolRack.classifyStore(0b111111, true) == DeadpoolRack.Transfer.REJECT, "store full+empty hand rejected");

        expect(DeadpoolRack.classifyTake(false, true) == DeadpoolRack.Transfer.TAKE, "take into empty hand");
        expect(DeadpoolRack.classifyTake(false, false) == DeadpoolRack.Transfer.SWAP, "take swaps with full hand");
        expect(DeadpoolRack.classifyTake(true, true) == DeadpoolRack.Transfer.REJECT, "take from empty slot rejected");
        expect(DeadpoolRack.classifyTake(true, false) == DeadpoolRack.Transfer.STORE, "empty slot + full hand stores into slot");

        // 槽位边界：0~5 合法，负数与 6+ 一律拒绝
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            expect(DeadpoolRack.isValidSlot(slot), "valid slot " + slot);
            expect(DeadpoolRack.classifyTakeSlot(slot, false, true) == DeadpoolRack.Transfer.TAKE,
                "valid slot take " + slot);
            expect(DeadpoolRack.classifyTakeSlot(slot, true, false) == DeadpoolRack.Transfer.STORE,
                "valid slot store into empty " + slot);
            expect(DeadpoolRack.classifyTakeSlot(slot, true, true) == DeadpoolRack.Transfer.REJECT,
                "valid slot empty + empty hand reject " + slot);
        }
        int[] badSlots = {-2147483648, -100, -1, 6, 7, 99, Integer.MAX_VALUE};
        for (int slot : badSlots) {
            expect(!DeadpoolRack.isValidSlot(slot), "invalid slot " + slot);
            expect(DeadpoolRack.classifyTakeSlot(slot, false, true) == DeadpoolRack.Transfer.REJECT,
                "out-of-range take rejected " + slot);
            expect(DeadpoolRack.classifyTakeSlot(slot, false, false) == DeadpoolRack.Transfer.REJECT,
                "out-of-range swap rejected " + slot);
        }

        // 非死侍 / 旁观 / 死亡 / 未穿死侍套装反例：必须全部满足才允许操作
        expect(DeadpoolRack.canUseState(true, false, false, false, true), "belt alone grants rack access");
        expect(!DeadpoolRack.canUseState(true, true, false, false, true), "belt cannot bypass spectator restriction");
        expect(!DeadpoolRack.canUseState(false, false, true, true, true), "belt cannot bypass death restriction");
        expect(DeadpoolRack.canUseState(true, false, true, true), "alive non-spectator powered full suit allowed");
        expect(!DeadpoolRack.canUseState(true, false, true, false), "powered without Deadpool suit denied");
        expect(!DeadpoolRack.canUseState(true, false, false, true), "non-Deadpool denied even with suit");
        expect(!DeadpoolRack.canUseState(true, false, false), "non-Deadpool denied");
        expect(!DeadpoolRack.canUseState(true, true, true), "spectator denied even if powered");
        expect(!DeadpoolRack.canUseState(false, false, true), "dead player denied");
        expect(!DeadpoolRack.canUseState(false, false, false), "dead non-Deadpool denied");
        expect(!DeadpoolRack.canUseState(true, true, false), "spectator non-Deadpool denied");
        expect(DeadpoolRack.ACTION_KIND_COUNT == DeadpoolRack.ActionKind.values().length, "action kind count in sync");
        expect(DeadpoolRack.ActionKind.byId(0) == DeadpoolRack.ActionKind.STOW, "action kind stow id");
        expect(DeadpoolRack.ActionKind.byId(1) == DeadpoolRack.ActionKind.DRAW, "action kind draw id");
        expect(DeadpoolRack.ActionKind.byId(2) == DeadpoolRack.ActionKind.SWAP, "action kind swap id");
        expect(DeadpoolRack.ActionKind.byId(-1) == DeadpoolRack.ActionKind.STOW, "bad action id falls back stow");
        expect(DeadpoolRack.ActionKind.byId(99) == DeadpoolRack.ActionKind.STOW, "huge action id falls back stow");
        expect("xgeneration.deadpool.rack".equals(DeadpoolRack.DATA_KEY), "persistent NBT key stable");
        expect("weapon_rack".equals(DeadpoolRack.ABILITY), "ability id stable");
    }

    // ------------------------------------------------------------------ 动画数学
    private static void checkAnimation() {
        begin("animation-springs");
        // 展开弹簧：2% 左右轻微过冲后落位，不持续振荡
        float pos = 0.0F;
        float vel = 0.0F;
        float maxOpen = 0.0F;
        for (int i = 0; i < 200; i++) {
            var next = DeadpoolRackAnim.stepOpen(pos, vel, true, 0.016F);
            pos = next.position();
            vel = next.velocity();
            maxOpen = Math.max(maxOpen, pos);
        }
        expect(pos > 0.97F && pos < 1.06F, "open spring settles near 1, got " + pos);
        expect(maxOpen > 1.003F && maxOpen < 1.07F, "open spring has subtle overshoot, got " + maxOpen);
        expect(Math.abs(vel) < 0.08F, "open spring velocity settles, got " + vel);

        // 收束弹簧：临界阻尼附近不回弹，快速归零
        pos = 1.0F;
        vel = 0.0F;
        float minClose = 1.0F;
        for (int i = 0; i < 120; i++) {
            var next = DeadpoolRackAnim.stepOpen(pos, vel, false, 0.016F);
            pos = next.position();
            vel = next.velocity();
            minClose = Math.min(minClose, pos);
        }
        expect(Math.abs(pos) < 0.01F && Math.abs(vel) < 0.05F, "close spring returns to 0, got " + pos);
        expect(minClose >= -0.002F, "close spring does not visibly undershoot, got " + minClose);

        // 帧率无关：16ms 与 50ms 步长在 1 秒后位置差足够小
        float p16 = 0.0F, v16 = 0.0F;
        float p50 = 0.0F, v50 = 0.0F;
        for (int i = 0; i < 62; i++) {
            var n = DeadpoolRackAnim.stepOpen(p16, v16, true, 0.016F);
            p16 = n.position();
            v16 = n.velocity();
        }
        for (int i = 0; i < 20; i++) {
            var n = DeadpoolRackAnim.stepOpen(p50, v50, true, 0.05F);
            p50 = n.position();
            v50 = n.velocity();
        }
        expect(Math.abs(p16 - p50) < 0.02F, "spring frame-rate independent: " + p16 + " vs " + p50);
        expect(DeadpoolRackAnim.stepSpring(0.3F, 0.0F, 1.0F, 0.0F, 210.0F, 23.0F).position() == 0.3F,
            "zero dt spring unchanged");

        // 悬停弹簧柔和过渡
        float hp = 0.0F, hv = 0.0F;
        float firstStep = 0.0F;
        for (int i = 0; i < 120; i++) {
            var n = DeadpoolRackAnim.stepHover(hp, hv, 1.0F, 0.016F);
            hp = n.position();
            hv = n.velocity();
            if (i == 0) firstStep = hp;
        }
        expect(firstStep > 0.0F && firstStep < 0.2F, "hover spring eased first step, got " + firstStep);
        expect(hp > 0.99F && hp < 1.02F, "hover spring settles near 1, got " + hp);
        for (int i = 0; i < 120; i++) {
            var n = DeadpoolRackAnim.stepHover(hp, hv, 0.0F, 0.016F);
            hp = n.position();
            hv = n.velocity();
        }
        expect(Math.abs(hp) < 0.01F, "hover spring returns to 0, got " + hp);

        begin("animation-inertia");
        var inertia = new DeadpoolRackAnim.Inertia(100.0F, 300.0F);
        float maxSpeed = Math.abs(inertia.velocity());
        for (int i = 0; i < 400; i++) {
            var next = DeadpoolRackAnim.stepInertia(inertia.value(), inertia.velocity(), -1.0E7F, 1.0E7F, 4.2F, 0.016F);
            expect(Math.abs(next.velocity()) <= maxSpeed + 0.001F, "inertia speed non-increasing");
            maxSpeed = Math.max(maxSpeed, Math.abs(next.velocity()));
            inertia = next;
        }
        expect(inertia.value() > 100.0F, "inertia rotates forward, got " + inertia.value());
        expect(inertia.velocity() == 0.0F, "inertia stops after friction, got " + inertia.velocity());
        float finalValue = inertia.value();
        inertia = DeadpoolRackAnim.stepInertia(inertia.value(), inertia.velocity(), -1.0E7F, 1.0E7F, 4.2F, 0.016F);
        expect(inertia.value() == finalValue && inertia.velocity() == 0.0F, "stopped inertia stays put");
        // 边界钳制并清零速度
        var bounded = DeadpoolRackAnim.stepInertia(4.9F, 500.0F, -35.0F, 5.0F, 4.8F, 0.05F);
        expect(bounded.value() <= 5.0F && bounded.value() >= 4.9F, "inertia clamped to upper bound");
        expect(bounded.velocity() == 0.0F, "inertia velocity zeroed at bound");
        var zero = DeadpoolRackAnim.stepInertia(12.0F, 0.0F, -35.0F, 35.0F, 4.8F, 0.05F);
        expect(zero.value() == 12.0F && zero.velocity() == 0.0F, "zero velocity stays");

        begin("animation-trajectory");
        float[] start = {0.2F, 0.4F, -0.3F};
        float[] end = {0.6F, -0.1F, 0.5F};
        expectArrayNear(DeadpoolRackAnim.stowPosition(start, end, 0.0F), start, 1.0E-5F, "stow start exact");
        expectArrayNear(DeadpoolRackAnim.stowPosition(start, end, 1.0F), end, 1.0E-5F, "stow end exact");
        expectArrayNear(DeadpoolRackAnim.drawPosition(start, end, 0.0F), start, 1.0E-5F, "draw start exact");
        expectArrayNear(DeadpoolRackAnim.drawPosition(start, end, 1.0F), end, 1.0E-5F, "draw end exact");
        float[] stowMid = DeadpoolRackAnim.stowPosition(start, end, 0.5F);
        float[] drawMid = DeadpoolRackAnim.drawPosition(start, end, 0.5F);
        expect(stowMid[2] > 0.1F, "stow midpoint arcs behind body, got z=" + stowMid[2]);
        expect(drawMid[2] > 0.1F, "draw midpoint arcs behind body, got z=" + drawMid[2]);
        expect(Math.abs(stowMid[1] - 0.15F) > 0.04F, "stow midpoint lifts arc");
        // 起点终点之间运动连续：时间相近采样位移小
        float[] sA = DeadpoolRackAnim.stowPosition(start, end, 0.31F);
        float[] sB = DeadpoolRackAnim.stowPosition(start, end, 0.32F);
        expect(Math.abs(sA[0] - sB[0]) + Math.abs(sA[1] - sB[1]) + Math.abs(sA[2] - sB[2]) < 0.08F,
            "stow path continuous");

        expectNear(DeadpoolRackAnim.travelScale(0.0F, false), 0.55F, 1.0E-5F, "stow scale start");
        expectNear(DeadpoolRackAnim.travelScale(1.0F, false), 1.0F, 1.0E-5F, "stow scale end");
        float stowPeak = 0.0F;
        for (int i = 0; i <= 100; i++) stowPeak = Math.max(stowPeak, DeadpoolRackAnim.travelScale(i / 100.0F, false));
        expect(stowPeak > 1.01F && stowPeak < 1.15F, "stow scale overshoot rebound, got " + stowPeak);
        expectNear(DeadpoolRackAnim.travelScale(0.0F, true), 1.0F, 1.0E-5F, "draw scale start");
        expectNear(DeadpoolRackAnim.travelScale(1.0F, true), 0.7F, 1.0E-5F, "draw scale end");
        expect(DeadpoolRackAnim.travelScale(0.4F, true) < DeadpoolRackAnim.travelScale(0.2F, true),
            "draw scale shrinks smoothly");

        expectNear(DeadpoolRackAnim.travelSpin(0.0F, false), -85.0F, 1.0E-4F, "stow spin start");
        expectNear(DeadpoolRackAnim.travelSpin(1.0F, false), 0.0F, 1.0E-4F, "stow spin end");
        expectNear(DeadpoolRackAnim.travelSpin(0.0F, true), 70.0F, 1.0E-4F, "draw spin start");
        expectNear(DeadpoolRackAnim.travelSpin(1.0F, true), 0.0F, 1.0E-4F, "draw spin end");
        expect(Math.abs(DeadpoolRackAnim.travelSpin(0.5F, false)) < 85.0F, "stow spin decays");

        begin("animation-pose-and-feedback");
        expectNear(DeadpoolRackAnim.smoothstep(0.0F), 0.0F, 1.0E-6F, "smoothstep 0");
        expectNear(DeadpoolRackAnim.smoothstep(1.0F), 1.0F, 1.0E-6F, "smoothstep 1");
        expectNear(DeadpoolRackAnim.smoothstep(0.5F), 0.5F, 1.0E-6F, "smoothstep mid");
        expectNear(DeadpoolRackAnim.smoothstep(-2.0F), 0.0F, 1.0E-6F, "smoothstep clamps low");
        expectNear(DeadpoolRackAnim.smoothstep(3.0F), 1.0F, 1.0E-6F, "smoothstep clamps high");
        expectNear(DeadpoolRackAnim.easeOutCubic(0.0F), 0.0F, 1.0E-6F, "easeOutCubic 0");
        expectNear(DeadpoolRackAnim.easeOutCubic(1.0F), 1.0F, 1.0E-6F, "easeOutCubic 1");
        expect(DeadpoolRackAnim.easeOutCubic(0.5F) > 0.5F, "easeOutCubic fast start");
        expectNear(DeadpoolRackAnim.easeInOutCubic(0.0F), 0.0F, 1.0E-6F, "easeInOutCubic 0");
        expectNear(DeadpoolRackAnim.easeInOutCubic(1.0F), 1.0F, 1.0E-6F, "easeInOutCubic 1");
        expectNear(DeadpoolRackAnim.easeInOutCubic(0.5F), 0.5F, 1.0E-6F, "easeInOutCubic mid");
        expectNear(DeadpoolRackAnim.easeOutBack(0.0F, 1.35F), 0.0F, 1.0E-6F, "easeOutBack 0");
        expectNear(DeadpoolRackAnim.easeOutBack(1.0F, 1.35F), 1.0F, 1.0E-6F, "easeOutBack 1");
        expect(DeadpoolRackAnim.easeOutBack(0.65F, 1.35F) > 1.0F, "easeOutBack overshoots mid");

        expectNear(DeadpoolRackAnim.armReachWeight(0.0F), 0.0F, 1.0E-6F, "arm weight start 0");
        expectNear(DeadpoolRackAnim.armReachWeight(1.0F), 0.0F, 1.0E-6F, "arm weight end 0");
        float armPeak = 0.0F;
        for (int i = 0; i <= 100; i++) armPeak = Math.max(armPeak, DeadpoolRackAnim.armReachWeight(i / 100.0F));
        expect(armPeak > 0.98F && armPeak <= 1.0001F, "arm weight reaches full reach, got " + armPeak);
        float armEarly = DeadpoolRackAnim.armReachWeight(0.1F);
        expect(armEarly > 0.3F && armEarly < 0.5F, "arm rises quickly from start, got " + armEarly);
        expect(DeadpoolRackAnim.armReachWeight(0.24F) > 0.99F, "arm reaches full extension by 24%");
        expect(DeadpoolRackAnim.armReachWeight(0.58F) > 0.99F, "arm holds extension until 58%");
        expect(DeadpoolRackAnim.armReachWeight(0.75F) < DeadpoolRackAnim.armReachWeight(0.58F),
            "arm retreats after hold");
        expect(DeadpoolRackAnim.armReachWeight(0.9F) > 0.0F && DeadpoolRackAnim.armReachWeight(0.9F) < 0.4F,
            "arm returns near end");

        expectNear(DeadpoolRackAnim.hoverLift(0.0F), 0.0F, 1.0E-6F, "hover lift zero");
        expectNear(DeadpoolRackAnim.hoverLift(1.0F), 0.045F, 1.0E-5F, "hover lift max");
        expect(DeadpoolRackAnim.hoverLift(0.5F) > 0.0F && DeadpoolRackAnim.hoverLift(0.5F) < 0.045F,
            "hover lift monotonic mid");
        expectNear(DeadpoolRackAnim.hoverScale(0.0F, 1.7F), 1.0F, 1.0E-6F, "hover scale idle");
        float hs = DeadpoolRackAnim.hoverScale(1.0F, 0.7F);
        expect(hs > 1.05F && hs < 1.11F, "hover scale breathing bounded, got " + hs);
        expect(DeadpoolRackAnim.hoverScale(1.0F, 0.1F) > DeadpoolRackAnim.hoverScale(0.5F, 0.1F),
            "hover scale grows with hover");

        expect(DeadpoolRackAnim.slotPulse(-0.1F) == 0.0F && DeadpoolRackAnim.slotPulse(0.0F) == 0.0F,
            "slot pulse starts at 0");
        expect(DeadpoolRackAnim.slotPulse(DeadpoolRackAnim.SLOT_PULSE_SECONDS) == 0.0F, "slot pulse ends at 0");
        expect(DeadpoolRackAnim.slotPulse(DeadpoolRackAnim.SLOT_PULSE_SECONDS + 1.0F) == 0.0F,
            "slot pulse stays 0 after end");
        float pulsePeak = 0.0F;
        for (int i = 1; i < 60; i++) {
            float p = DeadpoolRackAnim.slotPulse(i * 0.01F);
            expect(p >= 0.0F && p <= 1.0F, "slot pulse bounded");
            pulsePeak = Math.max(pulsePeak, p);
        }
        expect(pulsePeak > 0.3F, "slot pulse visible, got " + pulsePeak);
        expect(DeadpoolRackAnim.slotPulse(0.1F) > DeadpoolRackAnim.slotPulse(0.42F), "slot pulse decays");

        expectNear(DeadpoolRackAnim.wrapDegrees(190.0F), -170.0F, 1.0E-4F, "wrap 190");
        expectNear(DeadpoolRackAnim.wrapDegrees(-190.0F), 170.0F, 1.0E-4F, "wrap -190");
        expectNear(DeadpoolRackAnim.wrapDegrees(360.0F), 0.0F, 1.0E-4F, "wrap 360");
        expectNear(DeadpoolRackAnim.wrapDegrees(540.0F), -180.0F, 1.0E-4F, "wrap 540");
        expectNear(DeadpoolRackAnim.wrapDegrees(-180.0F), -180.0F, 1.0E-4F, "wrap -180");
        for (float angle = -1000.0F; angle <= 1000.0F; angle += 37.5F) {
            float wrapped = DeadpoolRackAnim.wrapDegrees(angle);
            expect(wrapped >= -180.0F && wrapped < 180.0F, "wrapped range " + angle);
            expectNear(DeadpoolRackAnim.wrapDegrees(angle + 360.0F), wrapped, 1.0E-3F, "wrap period " + angle);
        }
    }

    // ------------------------------------------------------------------ 资源与翻译
    private static void checkResources() {
        begin("resources");
        JsonObject power = readJson("data/xgeneration/palladium/powers/deadpool.json");
        JsonObject abilities = power.getAsJsonObject("abilities");
        expect(abilities != null && abilities.has("limb_fast_heal"), "palladium deadpool limb_fast_heal kept");
        expect(abilities != null && abilities.has("weapon_rack"), "palladium deadpool weapon_rack added");
        JsonObject ability = abilities.getAsJsonObject("weapon_rack");
        expect("palladium:dummy".equals(ability.get("type").getAsString()), "weapon_rack type dummy");
        expect(ability.get("list_index").getAsInt() == 1, "weapon_rack list_index 1");
        expect(abilities.getAsJsonObject("limb_fast_heal").get("list_index").getAsInt() == 0,
            "limb_fast_heal remains list_index 0");
        expect("ability.xgeneration.deadpool.weapon_rack".equals(
            ability.getAsJsonObject("title").get("translate").getAsString()), "weapon_rack title key");
        expect("ability.xgeneration.deadpool.weapon_rack.desc".equals(
            ability.getAsJsonObject("description").get("translate").getAsString()), "weapon_rack desc key");
        JsonArray unlocking = ability.getAsJsonObject("conditions").getAsJsonArray("unlocking");
        expect(unlocking != null && unlocking.size() == 1
            && "xgeneration:deadpool_suit".equals(unlocking.get(0).getAsJsonObject().get("type").getAsString()),
            "weapon_rack requires deadpool_suit unlocking");
        JsonArray enabling = ability.getAsJsonObject("conditions").getAsJsonArray("enabling");
        expect(enabling.size() == 1
            && "palladium:held".equals(enabling.get(0).getAsJsonObject().get("type").getAsString())
            && "key_bind".equals(enabling.get(0).getAsJsonObject().get("key_type").getAsString()),
            "weapon_rack held key_bind enabling");
        expect(abilities.getAsJsonObject("limb_fast_heal").getAsJsonObject("icon").get("texture").getAsString()
            .equals("xgeneration:textures/gui/deadpool/fast_heal.png"), "limb_fast_heal custom icon");
        expect(ability.getAsJsonObject("icon").get("texture").getAsString()
            .equals("xgeneration:textures/gui/deadpool/weapon_rack.png"), "weapon_rack custom icon");
        expect(DeadpoolRackChecks.class.getClassLoader()
            .getResourceAsStream("assets/xgeneration/textures/gui/deadpool/fast_heal.png") != null,
            "fast_heal.png exists");
        expect(DeadpoolRackChecks.class.getClassLoader()
            .getResourceAsStream("assets/xgeneration/textures/gui/deadpool/weapon_rack.png") != null,
            "weapon_rack.png exists");

        List<String> requiredKeys = new ArrayList<>();
        requiredKeys.add("ability.xgeneration.deadpool.weapon_rack");
        requiredKeys.add("ability.xgeneration.deadpool.weapon_rack.desc");
        requiredKeys.add("ability.xgeneration.deadpool.limb_fast_heal");
        requiredKeys.add("ability.xgeneration.deadpool.limb_fast_heal.desc");
        for (int slot = 0; slot < DeadpoolRackLayout.SLOT_COUNT; slot++) {
            requiredKeys.add(DeadpoolRackLayout.slotTranslationKey(slot));
        }
        requiredKeys.add("hud.xgeneration.deadpool.rack.default_katana");
        requiredKeys.add("hud.xgeneration.deadpool.rack.stored");
        requiredKeys.add("hud.xgeneration.deadpool.rack.taken");
        requiredKeys.add("hud.xgeneration.deadpool.rack.swapped");
        requiredKeys.add("hud.xgeneration.deadpool.rack.full");
        requiredKeys.add("hud.xgeneration.deadpool.rack.empty_hand");
        requiredKeys.add("hud.xgeneration.deadpool.rack.empty_slot");
        requiredKeys.add("hud.xgeneration.deadpool.rack.denied");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.title");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.subtitle");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.slot_empty");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.draw");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.default_hint");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.hint_controls");
        requiredKeys.add("hud.xgeneration.deadpool.rack.ui.hint_click");

        JsonObject zh = readJson("assets/xgeneration/lang/zh_cn.json");
        JsonObject en = readJson("assets/xgeneration/lang/en_us.json");
        for (String key : requiredKeys) {
            expect(hasNonBlank(zh, key), "zh_cn missing/blank key " + key);
            expect(hasNonBlank(en, key), "en_us missing/blank key " + key);
            expect(!zh.get(key).getAsString().equals(en.get(key).getAsString()),
                "zh_cn/en_us not accidentally identical for " + key);
        }
        // 反馈格式串占位符一致性
        expect(countPlaceholders(zh, "hud.xgeneration.deadpool.rack.stored") == 2, "zh stored placeholders");
        expect(countPlaceholders(en, "hud.xgeneration.deadpool.rack.stored") == 2, "en stored placeholders");
        expect(countPlaceholders(zh, "hud.xgeneration.deadpool.rack.taken") == 2, "zh taken placeholders");
        expect(countPlaceholders(en, "hud.xgeneration.deadpool.rack.taken") == 2, "en taken placeholders");
        expect(countPlaceholders(zh, "hud.xgeneration.deadpool.rack.swapped") == 2, "zh swapped placeholders");
        expect(countPlaceholders(en, "hud.xgeneration.deadpool.rack.swapped") == 2, "en swapped placeholders");

        // 战衣几何：原双刀已拆成 body 下的左右独立骨骼，空槽默认刀与新挂架共用
        JsonObject geo = readJson("assets/xgeneration/geo/armor/deadpool/mcu.geo.json");
        JsonArray bones = geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject()
            .getAsJsonArray("bones");
        boolean rightFound = false;
        boolean leftFound = false;
        boolean oldSingleFound = false;
        for (var element : bones) {
            JsonObject bone = element.getAsJsonObject();
            String name = bone.get("name").getAsString();
            if ("katana_right".equals(name) || "katana_left".equals(name)) {
                expect(bone.has("parent") && "body".equals(bone.get("parent").getAsString()),
                    name + " parent body");
                expect(bone.getAsJsonArray("cubes").size() > 0, name + " has cubes");
                if ("katana_right".equals(name)) rightFound = true;
                if ("katana_left".equals(name)) leftFound = true;
            }
            if ("katanas".equals(name)) oldSingleFound = true;
        }
        expect(rightFound && leftFound, "mcu.geo has katana_right/katana_left");
        expect(!oldSingleFound, "single old katanas bone removed");

        // 静态守卫：不得出现硬编码模组武器白名单，不得触碰肢体破坏实现文件
        String layerSource = readTextSource("dev/xgeneration/deadpool/client/DeadpoolRackLayer.java");
        expect(layerSource != null && !layerSource.contains("desert_eagle")
            && !layerSource.contains("DesertEagle"), "rack layer has no hardcoded weapon whitelist");
        expect(layerSource != null && layerSource.contains("ItemDisplayContext.FIXED")
            && layerSource.contains("renderStatic"), "rack layer renders real item models");
    }

    private static JsonObject readJson(String resourcePath) {
        InputStream stream = DeadpoolRackChecks.class.getClassLoader().getResourceAsStream(resourcePath);
        expect(stream != null, "resource missing: " + resourcePath);
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (Exception e) {
            throw new AssertionError("invalid JSON resource " + resourcePath + ": " + e.getMessage(), e);
        }
    }

    private static boolean hasNonBlank(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive()
            && !object.get(key).getAsString().isBlank();
    }

    private static int countPlaceholders(JsonObject object, String key) {
        if (!object.has(key)) return -1;
        String text = object.get(key).getAsString();
        int count = 0;
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) == '%' && text.charAt(i + 1) == 's') count++;
        }
        return count;
    }

    private static String readTextSource(String relativeClassPath) {
        InputStream stream = DeadpoolRackChecks.class.getClassLoader().getResourceAsStream(relativeClassPath);
        if (stream == null) {
            // 测试运行时主资源目录包含 Java 源码之外的资源；源码文件从项目目录回退读取。
            try {
                java.nio.file.Path path = java.nio.file.Path.of("src/main/java", relativeClassPath);
                if (java.nio.file.Files.isRegularFile(path)) {
                    return java.nio.file.Files.readString(path, StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
                return null;
            }
            return null;
        }
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            StringBuilder builder = new StringBuilder();
            char[] buffer = new char[2048];
            int read;
            while ((read = reader.read(buffer)) >= 0) builder.append(buffer, 0, read);
            return builder.toString();
        } catch (Exception e) {
            return null;
        }
    }
}