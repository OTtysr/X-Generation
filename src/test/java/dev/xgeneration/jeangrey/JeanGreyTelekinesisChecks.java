package dev.xgeneration.jeangrey;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.xgeneration.PsychicShield;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * 琴·葛蕾念力核心数学、弹药掩码、伤害、弹道与动作曲线的离线回归断言检查。
 */
public final class JeanGreyTelekinesisChecks {
    private static int assertions;

    private JeanGreyTelekinesisChecks() {}

    private static void assertTrue(boolean condition, String message) {
        assertions++;
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void assertNear(double actual, double expected, double tolerance, String message) {
        assertions++;
        if (Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(message + "：实际 " + actual + "，期望 " + expected);
        }
    }

    /**
     * 执行全部离线数学断言。
     *
     * @param args 命令行参数（未使用）
     */
    public static void main(String[] args) throws IOException {
        checkHoldDistanceBounds();
        checkControlVelocityDamping();
        checkShardOriginSeparation();
        checkShardFlightAndPersistentHover();
        checkShardRotationVariation();
        checkAmmoMaskAndDamage();
        checkProjectileStepAndCastCurves();
        checkFullMotionCurves();
        checkTerrainPullLimits();
        checkFlightDirectionAndMirroring();
        checkStoredShardsAndStitchedAssembly();
        checkPsychicSkillsMathAndCounterplay();
        checkPlayerAnimationAssetContract();
        System.out.println("PASS JeanGreyTelekinesisChecks (" + assertions + " assertions)");
    }

    private static void checkHoldDistanceBounds() {
        assertNear(JeanGreyTelekinesisMath.clampHoldDistance(Double.NaN), 5.0, 1.0E-8, "NaN 距离应回退至默认值");
        assertNear(JeanGreyTelekinesisMath.clampHoldDistance(-10.0), 2.5, 1.0E-8, "过近距离应钳制到下限");
        assertNear(JeanGreyTelekinesisMath.clampHoldDistance(99.0), 18.0, 1.0E-8, "过远距离应钳制到上限");
        assertNear(JeanGreyTelekinesisMath.clampHoldDistance(9.25), 9.25, 1.0E-8, "合法中间距离应保持不变");
    }

    private static void checkControlVelocityDamping() {
        Vec3 current = new Vec3(0.0, 64.0, 0.0);
        Vec3 target = new Vec3(0.0, 64.0, 20.0);
        Vec3 vel = JeanGreyTelekinesisMath.computeControlVelocity(current, Vec3.ZERO, target);
        assertTrue(vel.z > 0.0, "应朝目标实体悬停点方向加速");
        assertTrue(vel.length() <= 1.25, "远程牵引速度应受上限约束避免穿墙");

        Vec3 hoverVel = JeanGreyTelekinesisMath.computeControlVelocity(current, Vec3.ZERO, current);
        assertTrue(hoverVel.y > 0.0 && hoverVel.y < 0.1, "到位悬停时应提供温和重力抵消");
        assertNear(hoverVel.x, 0.0, 1.0E-8, "水平到位时不应产生横向漂移");
        assertNear(hoverVel.z, 0.0, 1.0E-8, "纵深到位时不应产生前后漂移");
    }

    private static void checkShardOriginSeparation() {
        Vec3[] offsets = new Vec3[JeanGrey.SPLIT_SHARD_COUNT];
        for (int i = 0; i < JeanGrey.SPLIT_SHARD_COUNT; i++) {
            offsets[i] = JeanGreyTelekinesisMath.shardOriginOffset(i);
            assertTrue(offsets[i].length() > 0.2 && offsets[i].length() < 0.5, "初始分裂偏移应落在原方块内部");
        }
        for (int i = 0; i < offsets.length; i++) {
            for (int j = i + 1; j < offsets.length; j++) {
                assertTrue(offsets[i].distanceTo(offsets[j]) > 0.4, "4 块分裂碎片初始位置必须互不重合");
            }
        }
    }

    private static void checkShardFlightAndPersistentHover() {
        Vec3 blockCenter = new Vec3(10.5, 65.5, -4.5);
        Vec3 handAnchor = new Vec3(2.0, 66.2, 1.0);
        double duration = JeanGreyTelekinesisMath.flightDurationTicks(blockCenter.distanceTo(handAnchor));
        assertTrue(duration >= 10.0 && duration <= 18.0, "飞行时长应位于 10~18 刻区间");

        for (int i = 0; i < JeanGrey.SPLIT_SHARD_COUNT; i++) {
            Vec3 atStart = JeanGreyTelekinesisMath.shardWorldPosition(i, blockCenter, handAnchor, 0.0, duration, 100.0, 1.0);
            Vec3 expectedStart = blockCenter.add(JeanGreyTelekinesisMath.shardOriginOffset(i));
            assertNear(atStart.distanceTo(expectedStart), 0.0, 1.0E-8, "分裂 0 刻必须位于原方块对应象限");

            Vec3 mid = JeanGreyTelekinesisMath.shardWorldPosition(i, blockCenter, handAnchor, duration * 0.5, duration, 106.0, 1.0);
            assertTrue(mid.y > Math.min(blockCenter.y, handAnchor.y), "飞行中段应带温和上扬弧度");

            Vec3 later = JeanGreyTelekinesisMath.shardWorldPosition(i, blockCenter, handAnchor, 500.0, duration, 600.0, 1.0);
            double distToHand = later.distanceTo(handAnchor);
            assertTrue(distToHand > 0.14 && distToHand < 0.32, "松开右键后碎片仍应稳定环绕右手上方悬浮");

            Vec3 fpLater = JeanGreyTelekinesisMath.shardWorldPosition(i, blockCenter, handAnchor, 500.0, duration, 600.0, 0.65);
            assertTrue(fpLater.distanceTo(handAnchor) < distToHand, "第一人称轨道缩放应使悬停半径更紧凑");
        }
    }

    private static void checkShardRotationVariation() {
        float[] r0 = JeanGreyTelekinesisMath.shardRotationDegrees(0, 42.5);
        float[] r1 = JeanGreyTelekinesisMath.shardRotationDegrees(1, 42.5);
        assertTrue(r0.length == 3 && r1.length == 3, "自转角度数组长度必须为 3");
        assertTrue(Math.abs(r0[0] - r1[0]) > 1.0F && Math.abs(r0[1] - r1[1]) > 1.0F, "不同碎片的自转相位应相互错开");
    }

    private static void checkAmmoMaskAndDamage() {
        int mask = 0xF;
        for (int expectedSlot = 0; expectedSlot < JeanGrey.SPLIT_SHARD_COUNT; expectedSlot++) {
            int slot = JeanGreyTelekinesisMath.nextRemainingSlot(mask);
            assertTrue(slot == expectedSlot, "应按顺序消耗 0..3 槽位弹药");
            mask &= ~(1 << slot);
        }
        assertTrue(JeanGreyTelekinesisMath.nextRemainingSlot(mask) == -1, "弹药耗尽后应返回 -1");

        float softDamage = JeanGreyTelekinesisMath.calculateShardDamage(0.5F);
        float hardDamage = JeanGreyTelekinesisMath.calculateShardDamage(50.0F);
        assertTrue(softDamage >= 5.0F && softDamage < hardDamage && hardDamage <= 7.0F, "碎片伤害应随硬度递增且封顶 7.0");
    }

    private static void checkProjectileStepAndCastCurves() {
        Vec3 vel = new Vec3(0.0, 0.0, 1.75);
        Vec3 next = JeanGreyTelekinesisMath.projectileStepVelocity(vel);
        assertTrue(next.z > 1.7 && next.z < vel.z && next.y < 0.0, "弹幕速度步进应含轻微阻尼与重力");

        assertNear(JeanGreyTelekinesisMath.castSingleCurve(0.0F), 0.0, 1.0E-6, "单发动作起点应归零");
        assertNear(JeanGreyTelekinesisMath.castSingleCurve(2.5F), 1.0, 1.0E-6, "单发动作应在 2.5 刻到达峰值");
        assertNear(JeanGreyTelekinesisMath.castSingleCurve(10.0F), 0.0, 1.0E-6, "单发动作终点应平滑归零");

        float[] bMid = JeanGreyTelekinesisMath.castBarrageCurve(4.0F);
        float[] bEnd = JeanGreyTelekinesisMath.castBarrageCurve(17.0F);
        assertTrue(bMid[0] >= 0.99F && bMid[1] >= 0.99F, "连发中段应保持满架势与脉冲峰值");
        assertNear(bEnd[0], 0.0, 1.0E-6, "连发结束时架势权重应归零");
        assertNear(bEnd[1], 0.0, 1.0E-6, "连发结束时脉冲强度应归零");
    }

    private static void checkFullMotionCurves() {
        float breathPeak = JeanGreyTelekinesisMath.asymmetricBreathWave(1.2F);
        float breathNan = JeanGreyTelekinesisMath.asymmetricBreathWave(Float.NaN);
        assertTrue(breathPeak >= -1.0F && breathPeak <= 1.0F, "非对称呼吸波形必须严格位于 [-1, 1]");
        assertNear(breathNan, 0.0, 1.0E-6, "非有限相位应安全回退至 0");

        float[] grabStart = JeanGreyTelekinesisMath.castSplitGrabCurve(0.0F);
        float[] grabSnap = JeanGreyTelekinesisMath.castSplitGrabCurve(1.4F);
        float[] grabPull = JeanGreyTelekinesisMath.castSplitGrabCurve(4.8F);
        float[] grabEnd = JeanGreyTelekinesisMath.castSplitGrabCurve(12.0F);
        assertNear(grabStart[0], 0.0, 1.0E-6, "分裂抓取起点应归零");
        assertTrue(grabSnap[1] > 0.95F, "分裂抓取前段应出现裂解瞬发峰值");
        assertTrue(grabPull[2] > 0.95F, "分裂抓取中段应出现清晰回拉峰值");
        assertNear(grabEnd[0] + grabEnd[1] + grabEnd[2], 0.0, 1.0E-6, "分裂抓取终点应平滑归零");

        float[] singlePeak = JeanGreyTelekinesisMath.castSingleProfile(2.5F);
        float[] singleRecoil = JeanGreyTelekinesisMath.castSingleProfile(5.5F);
        float[] singleEnd = JeanGreyTelekinesisMath.castSingleProfile(10.0F);
        assertNear(singlePeak[0], 1.0, 1.0E-6, "单发动作曲线应在 2.5 刻达爆发峰值");
        assertTrue(singleRecoil[1] > 0.45F, "单发动作中后段应具备清晰后摇回弹");
        assertNear(singleEnd[0] + singleEnd[1] + singleEnd[2], 0.0, 1.0E-6, "单发动作终点应完全归零");

        float[] throwWind = JeanGreyTelekinesisMath.castEntityThrowCurve(1.4F);
        float[] throwPeak = JeanGreyTelekinesisMath.castEntityThrowCurve(4.5F);
        float[] throwEnd = JeanGreyTelekinesisMath.castEntityThrowCurve(14.0F);
        assertTrue(throwWind[1] > 0.95F, "发射受控实体前段应有明显蓄力后拉");
        assertNear(throwPeak[2], 1.0, 1.0E-6, "发射受控实体应在 4.5 刻到达重推峰值");
        assertNear(throwEnd[0] + throwEnd[1] + throwEnd[2] + throwEnd[3], 0.0, 1.0E-6, "实体发射动作终点应归零");

        float[] barrageBeat0 = JeanGreyTelekinesisMath.castBarrageProfile(0.9F, 4);
        float[] barrageBeat1 = JeanGreyTelekinesisMath.castBarrageProfile(3.9F, 4);
        float[] barrageFinal = JeanGreyTelekinesisMath.castBarrageProfile(9.9F, 4);
        float[] barrageShortEnd = JeanGreyTelekinesisMath.castBarrageProfile(12.0F, 2);
        assertTrue(barrageBeat0[2] > 0.9F && barrageBeat1[2] < -0.9F, "连发前两拍应形成左右交替节拍摆向");
        assertTrue(barrageFinal[3] > 0.95F, "连发最后一拍应触发终拍强化");
        assertNear(barrageShortEnd[0] + barrageShortEnd[1], 0.0, 1.0E-6, "仅剩 2 块碎片连发应在 12 刻提前收尾不空打");
    }

    private static void checkTerrainPullLimits() {
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(Double.NaN) == 0, "NaN 拖动位移应安全返回 0 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(-2.5) == 0, "向下拖动不应触发地形抬升");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(0.71) == 0, "小于 1 档阈值的轻微位移不应提前跳格");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(0.72) == 1, "跨过 0.72 格阈值应进入第 1 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(1.44) == 2, "继续上拉应进入第 2 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(2.16) == 3, "继续上拉应进入第 3 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(2.88) == JeanGrey.TERRAIN_PULL_MAX_HEIGHT, "拉升到达最大高度应进入上限档位");
        assertTrue(JeanGreyTelekinesisMath.terrainPullStep(25.0) == JeanGrey.TERRAIN_PULL_MAX_HEIGHT, "超大幅度拖动必须严格钳制在最大高度");

        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(0, 0, 0) == 0, "0 档中心列不应抬升");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(0, 0, 3) == 3, "中心列抬升格数应等于当前档位");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(1, 0, 3) == 2, "四邻域列应比中心列滞后 1 格");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(1, 1, 3) == 1, "对角列应比中心列滞后 2 格");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(2, 0, 4) == 0, "超出 3x3 范围的列不得被抬升");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetRise(1, -1, 1) == 0, "1 档时对角列不应提前抬升");

        int totalMaxLifts = 0;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                totalMaxLifts += JeanGreyTelekinesisMath.terrainColumnTargetRise(dx, dz, 99);
            }
        }
        assertTrue(totalMaxLifts == 24, "满档 3x3 阶梯地形单次最大总抬升格数应严格封顶为 24，实际: " + totalMaxLifts);

        // 双向有符号档位与 3D 任意轴向选轴断言
        assertTrue(JeanGreyTelekinesisMath.terrainPullSignedStep(-0.71) == 0, "反向未达 1 档阈值不应触发回缩");
        assertTrue(JeanGreyTelekinesisMath.terrainPullSignedStep(-0.72) == -1, "向下拖动跨过阈值应进入 -1 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullSignedStep(-1.44) == -2, "继续向下拖动应进入 -2 档");
        assertTrue(JeanGreyTelekinesisMath.terrainPullSignedStep(-12.0) == -JeanGrey.TERRAIN_PULL_MAX_HEIGHT, "负向大幅拖动必须钳制到 -4 档");
        assertTrue(JeanGreyTelekinesisMath.terrainDragAxis(new Vec3(0.20, 0.25, 0.15)) == null, "三轴均未跨过轻死区时不应锁定轴向");
        assertTrue(JeanGreyTelekinesisMath.terrainDragAxis(new Vec3(0.8, 0.3, -0.4)) == Direction.Axis.X, "横向 X 拖动主导时应锁定 X 轴");
        assertTrue(JeanGreyTelekinesisMath.terrainDragAxis(new Vec3(0.2, -0.9, 0.3)) == Direction.Axis.Y, "纵向 Y 拖动主导时应锁定 Y 轴");
        assertTrue(JeanGreyTelekinesisMath.terrainDragAxis(new Vec3(-0.3, 0.4, -1.1)) == Direction.Axis.Z, "前后 Z 拖动主导时应锁定 Z 轴");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetShift(0, 0, -3) == -3, "负向 3 档中心列应向内收缩 3 格");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetShift(1, 0, -3) == -2, "负向 3 档四邻域应向内收缩 2 格");
        assertTrue(JeanGreyTelekinesisMath.terrainColumnTargetShift(1, 1, -3) == -1, "负向 3 档对角列应向内收缩 1 格");

        // 平滑连续波浪、三次缓出与弹簧阻尼断言
        assertNear(JeanGreyTelekinesisMath.terrainColumnContinuousOffset(0, 0, 1.5), 1.5, 1.0E-8, "中心列连续偏移应实时跟手");
        assertNear(JeanGreyTelekinesisMath.terrainColumnContinuousOffset(1, 0, 1.5), 0.85, 1.0E-8, "四邻域列应滞后 0.65 格平滑跟进");
        assertNear(JeanGreyTelekinesisMath.terrainColumnContinuousOffset(1, 1, 1.5), 0.15, 1.0E-8, "对角列应滞后 1.35 格平滑起势");
        assertNear(JeanGreyTelekinesisMath.terrainColumnContinuousOffset(1, 0, -1.5), -0.85, 1.0E-8, "负向拖动时波浪偏移应保持对称");
        assertNear(JeanGreyTelekinesisMath.terrainEaseOutCubic(0.0F), 0.0, 1.0E-6, "缓出曲线起点应为 0");
        assertTrue(JeanGreyTelekinesisMath.terrainEaseOutCubic(0.5F) > 0.85F, "三次缓出中段应快速推进并柔和减速");
        assertNear(JeanGreyTelekinesisMath.terrainEaseOutCubic(1.0F), 1.0, 1.0E-6, "缓出曲线终点应精确归 1");
        assertNear(JeanGreyTelekinesisMath.terrainSmoothSpring(0.0, 2.0, 0.5), 1.0, 1.0E-8, "阻尼弹簧应按系数平滑逼近目标");

        // 点击面切向拖动映射断言（图一侧面上下左右 + 图二顶面往前/后/左/右）
        Vec3 sideUp = JeanGreyTelekinesisMath.resolveFaceDragVector(Direction.NORTH, Direction.SOUTH, 0.0, 1.5);
        assertNear(sideUp.y, 1.5, 1.0E-8, "点击侧面向上拖动应映射到 +Y 轴");
        assertNear(sideUp.z, 0.0, 1.0E-8, "点击南北面时不应产生法向 Z 分量");
        Vec3 sideRight = JeanGreyTelekinesisMath.resolveFaceDragVector(Direction.NORTH, Direction.SOUTH, 1.2, 0.0);
        assertNear(sideRight.x, -1.2, 1.0E-8, "面对北面向右拖动应映射到屏幕右侧（-X 西向）");
        Vec3 topForward = JeanGreyTelekinesisMath.resolveFaceDragVector(Direction.UP, Direction.EAST, 0.0, 1.8);
        assertNear(topForward.x, 1.8, 1.0E-8, "点击顶面向上拖动应沿玩家正前方（+X 东向）提拉");
        assertNear(topForward.y, 0.0, 1.0E-8, "点击顶面拖动不应产生竖直 Y 分量");
        Vec3 topRight = JeanGreyTelekinesisMath.resolveFaceDragVector(Direction.UP, Direction.EAST, 1.4, 0.0);
        assertNear(topRight.z, 1.4, 1.0E-8, "点击顶面向右拖动应映射到玩家右侧（+Z 南向）");

        // 起手手滑动态纠偏与拖动中途转向换轴断言
        assertTrue(JeanGreyTelekinesisMath.resolveTerrainDragAxis(new Vec3(0.35, 0.55, 0.0), Direction.Axis.X, false) == Direction.Axis.Y,
                "未提交前起手微滑偏到 X 后继续上拉，必须立刻纠偏切换回 Y 轴");
        assertTrue(JeanGreyTelekinesisMath.resolveTerrainDragAxis(new Vec3(0.40, 0.42, 0.0), Direction.Axis.X, false) == Direction.Axis.X,
                "未提交前接近对角线的微小抖动应保持原轴向防抖");
        assertTrue(JeanGreyTelekinesisMath.resolveTerrainDragAxis(new Vec3(0.80, 1.00, 0.0), Direction.Axis.X, true) == Direction.Axis.X,
                "已提交后轻微偏离不应误换轴");
        assertTrue(JeanGreyTelekinesisMath.resolveTerrainDragAxis(new Vec3(0.80, 1.65, 0.0), Direction.Axis.X, true) == Direction.Axis.Y,
                "已提交后明确向垂直方向大幅拖动时应允许平滑换轴");
    }

    private static void checkStoredShardsAndStitchedAssembly() {
        assertTrue(JeanGrey.MAX_STORED_SHARDS == 64, "储存弹药上限必须为 64");
        assertTrue(JeanGreyTelekinesisMath.addStoredShards(0, 4) == 4, "空池获取应变为 4");
        assertTrue(JeanGreyTelekinesisMath.addStoredShards(4, 4) == 8, "已有弹药再次获取必须叠加保留");
        assertTrue(JeanGreyTelekinesisMath.addStoredShards(60, 4) == 64, "60+4 应精确达到上限 64");
        assertTrue(JeanGreyTelekinesisMath.addStoredShards(62, 4) == 64, "62+4 应封顶为 64 不溢出");
        assertTrue(JeanGreyTelekinesisMath.addStoredShards(64, 4) == 64, "满 64 后再次追加仍应保持 64");

        int[] testCounts = {1, 2, 3, 4, 8, 16, 27, 64};
        for (int count : testCounts) {
            float ps = JeanGreyTelekinesisMath.assembledPieceScale(count);
            Vec3 centroid = Vec3.ZERO;
            Vec3[] offsets = new Vec3[count];
            for (int i = 0; i < count; i++) {
                offsets[i] = JeanGreyTelekinesisMath.assembledShardOffset(i, count, ps);
                centroid = centroid.add(offsets[i]);
            }
            centroid = centroid.scale(1.0 / count);
            assertNear(centroid.length(), 0.0, 1.0E-5, "拼接体 (" + count + " 块) 质心必须精确居中");
            for (int i = 0; i < count; i++) {
                for (int j = i + 1; j < count; j++) {
                    assertTrue(offsets[i].distanceTo(offsets[j]) >= ps * 0.95,
                            "拼接体 (" + count + " 块) 任意两块不得重叠");
                }
            }
            Vec3 ext = JeanGreyTelekinesisMath.assembledHalfExtents(count, ps);
            assertTrue(ext.x > 0.0 && ext.y > 0.0 && ext.z > 0.0, "拼接体半尺寸必须为正");
        }

        double r1 = JeanGreyTelekinesisMath.assembledHitRadius(1);
        double r4 = JeanGreyTelekinesisMath.assembledHitRadius(4);
        double r64 = JeanGreyTelekinesisMath.assembledHitRadius(64);
        assertTrue(r1 < r4 && r4 < r64, "拼接体命中半径应随块数单调递增");

        assertNear(JeanGreyTelekinesisMath.assembledSplashRadius(1), 0.0, 1.0E-8, "单块碎片不应有范围溅射");
        assertTrue(JeanGreyTelekinesisMath.assembledSplashRadius(4) >= 1.2
                && JeanGreyTelekinesisMath.assembledSplashRadius(64) <= 3.6
                && JeanGreyTelekinesisMath.assembledSplashRadius(64) > JeanGreyTelekinesisMath.assembledSplashRadius(4),
                "拼接体范围冲击半径应随块数平滑递增至 3.6 格");

        float d1 = JeanGreyTelekinesisMath.calculateAssembledDamage(1.5F, 1);
        float d4 = JeanGreyTelekinesisMath.calculateAssembledDamage(1.5F, 4);
        float d64 = JeanGreyTelekinesisMath.calculateAssembledDamage(1.5F, 64);
        assertTrue(d1 < d4 && d4 < d64, "拼接体直接伤害应随块数单调递增");

        for (int idx = 0; idx < JeanGrey.MAX_STORED_SHARDS; idx++) {
            Vec3 off = JeanGreyTelekinesisMath.storedShardHoverOffset(idx, 123.4, 1.0);
            assertTrue(Double.isFinite(off.x) && Double.isFinite(off.y) && Double.isFinite(off.z) && off.length() > 0.1,
                    "储存轨道第 " + idx + " 块偏移应有效且位于右手环带");
        }

        // 右键体素洪流分解数量、接触伤害、碰撞半径与追踪步进断言
        assertTrue(JeanGreyTelekinesisMath.voxelSwarmCount(0) == 0, "0 弹药时体素流数量应为 0");
        assertTrue(JeanGreyTelekinesisMath.voxelSwarmCount(1) == 12, "1 块碎片应分解为 12 个微体素");
        assertTrue(JeanGreyTelekinesisMath.voxelSwarmCount(4) == 48, "1 个完整方块（4 块碎片）应分解为 48 个微体素");
        assertTrue(JeanGreyTelekinesisMath.voxelSwarmCount(64) == 320, "满 64 块时体素流应封顶 320 个微体素");
        float sd4 = JeanGreyTelekinesisMath.calculateVoxelSwarmDamage(1.5F, 4);
        float sd64 = JeanGreyTelekinesisMath.calculateVoxelSwarmDamage(1.5F, 64);
        assertTrue(sd4 > 2.0F && sd64 > sd4 && sd64 < 12.0F, "体素流接触伤害应随块数平滑递增");
        assertTrue(JeanGreyTelekinesisMath.voxelSwarmHitRadius(64) > JeanGreyTelekinesisMath.voxelSwarmHitRadius(4),
                "体素流碰撞半径应随块数平滑扩大");
        Vec3 cur = new Vec3(0.0, 64.0, 0.0);
        Vec3 far = new Vec3(0.0, 64.0, 12.0);
        Vec3 stepped = JeanGreyTelekinesisMath.stepVoxelSwarmHead(cur, far);
        assertTrue(stepped.z > 0.5 && stepped.z <= 2.36, "体素流头节点应平滑追踪且受单步限速约束形成拖尾");

        // 形态二右键地形超拉碎形阈值断言
        assertTrue(!JeanGreyTelekinesisMath.isTerrainOverPulled(3.6, 3), "未到 4 格上限前不得提前触发超拉碎形");
        assertTrue(!JeanGreyTelekinesisMath.isTerrainOverPulled(3.0, 4), "刚到 4 格上限尚未继续超拉时不应急促碎形");
        assertTrue(!JeanGreyTelekinesisMath.isTerrainOverPulled(-3.8, 4), "反方向回拉不得误触发超拉碎形");
        assertTrue(JeanGreyTelekinesisMath.isTerrainOverPulled(3.55, 4), "正向拉满 4 格后继续超拉必须触发体素碎形");
        assertTrue(JeanGreyTelekinesisMath.isTerrainOverPulled(-3.55, -4), "负向拉满 -4 格后继续超拉必须触发体素碎形");

        // 形态二待机周身环绕微体素轨道断言（不贴脸穿模、分布均匀）
        for (int k = 0; k < 64; k++) {
            Vec3 bodyOff = JeanGreyTelekinesisMath.bodyOrbitVoxelOffset(k, 64, 88.5);
            double horiz = Math.hypot(bodyOff.x, bodyOff.z);
            assertTrue(Double.isFinite(bodyOff.x) && Double.isFinite(bodyOff.y) && Double.isFinite(bodyOff.z),
                    "周身微体素坐标必须有限");
            assertTrue(horiz >= 0.90 && horiz <= 1.80, "周身微体素水平距离应处于不贴脸环绕区间");
        }

        // 形态二周身体素阻挡投掷物判定与消耗断言
        assertTrue(JeanGreyTelekinesisMath.voxelShieldBlockCost(false) == 4, "普通投掷物应消耗 4 块储弹");
        assertTrue(JeanGreyTelekinesisMath.voxelShieldBlockCost(true) == 6, "重型投掷物应消耗 6 块储弹");
        Vec3 playerCenter = new Vec3(0.0, 65.0, 0.0);
        assertTrue(JeanGreyTelekinesisMath.shouldVoxelShieldIntercept(playerCenter, new Vec3(0.0, 65.0, 1.8), new Vec3(0.0, 0.0, -1.2)),
                "飞向玩家周身体素环的投掷物应被拦截");
        assertTrue(!JeanGreyTelekinesisMath.shouldVoxelShieldIntercept(playerCenter, new Vec3(0.0, 65.0, 1.8), new Vec3(0.0, 0.0, 1.2)),
                "背离玩家飞远的投掷物不应被误拦");
        assertTrue(!JeanGreyTelekinesisMath.shouldVoxelShieldIntercept(playerCenter, new Vec3(0.0, 65.0, 1.2), Vec3.ZERO),
                "静止插地箭矢不应被误拦");
        assertTrue(!JeanGreyTelekinesisMath.shouldVoxelShieldIntercept(playerCenter, new Vec3(0.0, 65.0, 4.0), new Vec3(0.0, 0.0, -1.2)),
                "超出周身护盾拦截半径的远距投掷物不应提前拦截");

        // 形态二右键主动曲面体素护盾坐标与消耗断言
        assertTrue(JeanGreyTelekinesisMath.voxelActiveShieldProjectileCost(false) == 2
                && JeanGreyTelekinesisMath.voxelActiveShieldProjectileCost(true) == 3,
                "主动体素护盾拦截投掷物消耗应低于被动周身星环");
        assertTrue(JeanGreyTelekinesisMath.voxelActiveShieldDamageCost(2.0F) == 2
                && JeanGreyTelekinesisMath.voxelActiveShieldDamageCost(8.0F) == 6
                && JeanGreyTelekinesisMath.voxelActiveShieldDamageCost(30.0F) == 10,
                "主动体素护盾近战/爆炸格挡消耗应位于 2..10 合理区间");
        for (int k = 0; k < 64; k++) {
            Vec3 sh = JeanGreyTelekinesisMath.voxelShieldLocalOffset(k, 64, 15.0);
            assertTrue(Double.isFinite(sh.x) && Double.isFinite(sh.y) && Double.isFinite(sh.z),
                    "体素护盾晶格坐标必须有限");
            assertTrue(sh.z <= 0.0 && sh.z >= -0.45, "体素护盾边缘应向玩家侧微弯包覆");
        }
    }

    private static void checkPlayerAnimationAssetContract() throws IOException {
        Path animPath = Path.of("src/main/resources/assets/xgeneration/player_animation/jean_grey.json");
        assertTrue(Files.isRegularFile(animPath), "必须存在琴·葛蕾 player_animation 关键帧资源文件");
        JsonObject root = JsonParser.parseString(Files.readString(animPath, StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue("1.8.0".equals(root.get("format_version").getAsString()), "动画文件格式版本必须为 1.8.0");
        JsonObject animations = root.getAsJsonObject("animations");

        String[] requiredClips = {
                "jean_grey_aim_hold",
                "jean_grey_shard_hold",
                "jean_grey_entity_control",
                "jean_grey_split_grab",
                "jean_grey_single_cast",
                "jean_grey_entity_throw",
                "jean_grey_barrage_cast"
        };
        for (String clipName : requiredClips) {
            assertTrue(animations.has(clipName), "缺少关键帧片段: " + clipName);
            JsonObject clip = animations.getAsJsonObject(clipName);
            assertTrue(clip.get("animation_length").getAsFloat() > 0.0F, "片段时长必须为正: " + clipName);
            JsonObject bones = clip.getAsJsonObject("bones");
            assertTrue(bones.has("rightArm"), "片段必须驱动右臂: " + clipName);
            assertTrue(!bones.has("head"), "头部骨骼必须保持解锁以跟随视角: " + clipName);
            assertTrue(!bones.has("body") && !bones.has("rightLeg") && !bones.has("leftLeg"),
                    "根骨骼与双腿必须保持解锁以兼容移动与潜行: " + clipName);
            if (bones.has("torso")) {
                assertTrue(!bones.getAsJsonObject("torso").has("position"),
                        "躯干不得写入位置关键帧以防潜行错位: " + clipName);
            }
            checkArmPositionBounds(bones, "rightArm", clipName, -0.1F, 0.35F);
            checkArmPositionBounds(bones, "leftArm", clipName, -0.35F, 0.1F);
        }

        JsonObject shardHoldBones = animations.getAsJsonObject("jean_grey_shard_hold").getAsJsonObject("bones");
        assertTrue(shardHoldBones.size() == 1 && shardHoldBones.has("rightArm"),
                "松键托浮片段必须仅驱动右臂以保证行走奔跑自然混合");

        JsonObject entityCtrlBones = animations.getAsJsonObject("jean_grey_entity_control").getAsJsonObject("bones");
        assertTrue(entityCtrlBones.has("rightArm") && entityCtrlBones.has("leftArm") && entityCtrlBones.has("torso"),
                "实体纯念力控制片段必须协同驱动双臂与躯干以区分托浮碎片状态");

        String[] requiredFlightClips = {
                "jean_grey_flight_hover",
                "jean_grey_flight_forward",
                "jean_grey_flight_backward",
                "jean_grey_flight_right",
                "jean_grey_flight_forward_right",
                "jean_grey_flight_backward_right"
        };
        for (String clipName : requiredFlightClips) {
            assertTrue(animations.has(clipName), "缺少飞行关键帧片段: " + clipName);
            JsonObject clip = animations.getAsJsonObject(clipName);
            float clipLen = clip.get("animation_length").getAsFloat();
            assertTrue(clipLen > 0.0F, "飞行片段时长必须为正: " + clipName);
            assertTrue(clip.has("loop") && clip.get("loop").getAsBoolean(), "飞行片段必须开启循环: " + clipName);
            JsonObject bones = clip.getAsJsonObject("bones");
            assertTrue(!bones.has("head"), "飞行片段头部骨骼必须保持解锁以跟随视角: " + clipName);
            assertTrue(bones.has("body") && bones.has("torso")
                            && bones.has("rightArm") && bones.has("leftArm")
                            && bones.has("rightLeg") && bones.has("leftLeg"),
                    "飞行片段必须完整驱动身体、躯干与四肢: " + clipName);
            assertTrue(!bones.getAsJsonObject("torso").has("position"),
                    "飞行片段躯干不得写入位置关键帧: " + clipName);
            assertTrue(!bones.getAsJsonObject("rightArm").has("position")
                            && !bones.getAsJsonObject("leftArm").has("position"),
                    "飞行片段双臂不得写入位置关键帧以确保与上层肩部增量零冲突: " + clipName);
            checkArmPositionBounds(bones, "rightArm", clipName, -0.1F, 0.35F);
            checkArmPositionBounds(bones, "leftArm", clipName, -0.35F, 0.1F);
            checkUprightFlightBounds(bones, clipName, clipLen);
        }

        // 校验悬停与前飞保持战斗蓄势：右手微前抬随时施法；全部 6 段飞行双腿前后完全对称、腰部零旋转错位。
        JsonObject hoverBones = animations.getAsJsonObject("jean_grey_flight_hover").getAsJsonObject("bones");
        checkBoneAxisSign(hoverBones, "rightArm", 0, -1, "悬停待机右臂应微前抬保持随时施法蓄势");
        checkBoneAxisSign(animations.getAsJsonObject("jean_grey_flight_forward").getAsJsonObject("bones"),
                "rightArm", 0, -1, "前飞右臂应保持前探战斗蓄势而非超人式向后甩平");

        // 校验全部 6 段飞行片段：torso 严格归零防腰腿错位，双腿 X 轴完全对称、Y 轴归零无扭胯。
        for (String clipName : requiredFlightClips) {
            JsonObject bones = animations.getAsJsonObject(clipName).getAsJsonObject("bones");
            checkBoneAxisRange(bones, "torso", 0, 0.0F, 0.0F, clipName + " 飞行躯干 X 旋转必须归零防腰腿错位");
            checkBoneAxisRange(bones, "torso", 1, 0.0F, 0.0F, clipName + " 飞行躯干 Y 旋转必须归零防腰腿错位");
            checkBoneAxisRange(bones, "torso", 2, 0.0F, 0.0F, clipName + " 飞行躯干 Z 旋转必须归零防腰腿错位");
            checkBoneAxisRange(bones, "rightLeg", 1, 0.0F, 0.0F, clipName + " 右腿 Y 旋转必须归零防髋部扭角");
            checkBoneAxisRange(bones, "leftLeg", 1, 0.0F, 0.0F, clipName + " 左腿 Y 旋转必须归零防髋部扭角");
            JsonObject rRot = bones.getAsJsonObject("rightLeg").getAsJsonObject("rotation");
            JsonObject lRot = bones.getAsJsonObject("leftLeg").getAsJsonObject("rotation");
            assertTrue(rRot.keySet().equals(lRot.keySet()), clipName + " 左右腿关键帧时刻必须完全对齐以保证对称");
            for (String key : rRot.keySet()) {
                var rv = rRot.getAsJsonObject(key).getAsJsonArray("vector");
                var lv = lRot.getAsJsonObject(key).getAsJsonArray("vector");
                assertNear(rv.get(0).getAsFloat(), lv.get(0).getAsFloat(), 1.0E-4,
                        clipName + " @" + key + " 左右腿前后俯仰角必须完全对称不许错开");
            }
        }

        // 校验悬停/前飞/后飞双腿并拢镜像对称（|z| <= 1.5° 且 rightLeg.z == -leftLeg.z）。
        for (String centeredClip : new String[] {
                "jean_grey_flight_hover",
                "jean_grey_flight_forward",
                "jean_grey_flight_backward"
        }) {
            JsonObject bones = animations.getAsJsonObject(centeredClip).getAsJsonObject("bones");
            checkBoneAxisRange(bones, "rightLeg", 2, 0.0F, 1.5F, centeredClip + " 右腿应紧贴中线不得外八劈叉");
            checkBoneAxisRange(bones, "leftLeg", 2, -1.5F, 0.0F, centeredClip + " 左腿应紧贴中线不得外八劈叉");
            JsonObject rRot = bones.getAsJsonObject("rightLeg").getAsJsonObject("rotation");
            JsonObject lRot = bones.getAsJsonObject("leftLeg").getAsJsonObject("rotation");
            for (String key : rRot.keySet()) {
                float rz = rRot.getAsJsonObject(key).getAsJsonArray("vector").get(2).getAsFloat();
                float lz = lRot.getAsJsonObject(key).getAsJsonArray("vector").get(2).getAsFloat();
                assertNear(rz, -lz, 1.0E-4, centeredClip + " @" + key + " 左右腿横向角度必须镜像对称");
            }
        }

        // 校验右向及右斜向飞行的物理侧倾方向（负 Z 向右压弯，双腿对称并拢平行顺惯性向左轻拖且无内侧穿模）。
        for (String rightClip : new String[] {
                "jean_grey_flight_right",
                "jean_grey_flight_forward_right",
                "jean_grey_flight_backward_right"
        }) {
            JsonObject bones = animations.getAsJsonObject(rightClip).getAsJsonObject("bones");
            checkBoneAxisSign(bones, "body", 2, -1, rightClip + " 向右移动时 body.z 必须为负以向右压弯");
            checkBoneAxisSign(bones, "rightLeg", 2, -1, rightClip + " 向右移动时右腿应同向顺惯性向左轻拖");
            checkBoneAxisSign(bones, "leftLeg", 2, -1, rightClip + " 向右移动时左腿必须顺惯性向左轻拖曳");
            float rZ0 = bones.getAsJsonObject("rightLeg").getAsJsonObject("rotation")
                    .getAsJsonObject("0.0").getAsJsonArray("vector").get(2).getAsFloat();
            float lZ0 = bones.getAsJsonObject("leftLeg").getAsJsonObject("rotation")
                    .getAsJsonObject("0.0").getAsJsonArray("vector").get(2).getAsFloat();
            assertTrue(lZ0 < rZ0 && (rZ0 - lZ0) <= 2.2F,
                    rightClip + " 双腿应保持紧凑平行轻拖（不劈叉也不内侧穿模），rZ=" + rZ0 + " lZ=" + lZ0);
        }
    }

    private static void checkUprightFlightBounds(JsonObject bones, String clipName, float clipLen) {
        JsonObject bodyRot = bones.getAsJsonObject("body").getAsJsonObject("rotation");
        assertTrue(bodyRot.size() >= 4, "站立战斗飞行应含多段错峰呼吸关键帧而非呆板两帧往返: " + clipName);
        for (var entry : bodyRot.entrySet()) {
            var vec = entry.getValue().getAsJsonObject().getAsJsonArray("vector");
            float pitch = vec.get(0).getAsFloat();
            float yaw = vec.get(1).getAsFloat();
            float roll = vec.get(2).getAsFloat();
            assertTrue(Math.abs(pitch) <= 12.0F,
                    "站立式飞行俯仰角必须保持挺拔克制（|pitch|<=12°），避免平躺俯冲: " + clipName + " @" + entry.getKey() + " pitch=" + pitch);
            assertTrue(Math.abs(yaw) <= 10.0F,
                    "站立式飞行身体偏航角应克制在 ±10° 内以保证瞄准稳固: " + clipName + " @" + entry.getKey() + " yaw=" + yaw);
            assertTrue(Math.abs(roll) <= 12.0F,
                    "站立式飞行侧倾角应克制在 ±12° 内保持站姿气场: " + clipName + " @" + entry.getKey() + " roll=" + roll);
        }

        // 检查全部 6 根飞行骨骼首尾关键帧无缝闭合，杜绝循环跳帧。
        for (String boneName : new String[] {"body", "torso", "rightArm", "leftArm", "rightLeg", "leftLeg"}) {
            JsonObject rot = bones.getAsJsonObject(boneName).getAsJsonObject("rotation");
            assertTrue(rot.has("0.0"), clipName + "." + boneName + " 缺少 0.0 首帧");
            String endKey = null;
            for (String key : rot.keySet()) {
                if (Math.abs(Float.parseFloat(key) - clipLen) < 1.0E-4F) {
                    endKey = key;
                    break;
                }
            }
            assertTrue(endKey != null, clipName + "." + boneName + " 缺少与 animation_length 对齐的尾帧");
            var firstVec = rot.getAsJsonObject("0.0").getAsJsonArray("vector");
            var lastVec = rot.getAsJsonObject(endKey).getAsJsonArray("vector");
            for (int axis = 0; axis < 3; axis++) {
                assertNear(lastVec.get(axis).getAsFloat(), firstVec.get(axis).getAsFloat(), 1.0E-4,
                        clipName + "." + boneName + " 循环首尾帧必须无缝闭合");
            }
        }
    }

    private static void checkBoneAxisSign(JsonObject bones, String boneName, int axis, int expectedSign, String message) {
        JsonObject rot = bones.getAsJsonObject(boneName).getAsJsonObject("rotation");
        for (var entry : rot.entrySet()) {
            float val = entry.getValue().getAsJsonObject().getAsJsonArray("vector").get(axis).getAsFloat();
            assertTrue(expectedSign < 0 ? val < 0.0F : val > 0.0F, message + " @" + entry.getKey() + " val=" + val);
        }
    }

    private static void checkBoneAxisRange(
            JsonObject bones, String boneName, int axis, float minVal, float maxVal, String message) {
        JsonObject rot = bones.getAsJsonObject(boneName).getAsJsonObject("rotation");
        for (var entry : rot.entrySet()) {
            float val = entry.getValue().getAsJsonObject().getAsJsonArray("vector").get(axis).getAsFloat();
            assertTrue(val >= minVal && val <= maxVal,
                    message + " @" + entry.getKey() + " val=" + val + " range=[" + minVal + "," + maxVal + "]");
        }
    }

    private static void checkFlightDirectionAndMirroring() {
        // 世界位移到角色局部水平坐标映射验证（yaw=0 朝南 +Z、右为西 -X；yaw=90 朝西 -X、右为北 -Z）
        double[] southFwd = JeanGreyTelekinesisMath.worldDeltaToLocalHorizontal(0.0, 0.3, 0.0F);
        assertNear(southFwd[0], 0.3, 1.0E-8, "朝南向 +Z 移动应为局部前向");
        assertNear(southFwd[1], 0.0, 1.0E-8, "朝南直飞不应产生局部侧向分量");
        double[] southRight = JeanGreyTelekinesisMath.worldDeltaToLocalHorizontal(-0.25, 0.0, 0.0F);
        assertNear(southRight[0], 0.0, 1.0E-8, "朝南向 -X 横移不应产生前向分量");
        assertNear(southRight[1], 0.25, 1.0E-8, "朝南向 -X 横移应为局部右向");
        double[] westRight = JeanGreyTelekinesisMath.worldDeltaToLocalHorizontal(0.0, -0.25, 90.0F);
        assertNear(westRight[1], 0.25, 1.0E-8, "朝西向 -Z 横移应为局部右向");

        // 8 向 + 悬停方向解析与镜像复用契约
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.01, 0.01, null) == JeanGreyTelekinesisMath.FlightDirection.HOVER,
                "微弱漂移应保持悬停态");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.3, 0.0, null) == JeanGreyTelekinesisMath.FlightDirection.FORWARD,
                "正前移动应解析为 FORWARD");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(-0.3, 0.0, null) == JeanGreyTelekinesisMath.FlightDirection.BACKWARD,
                "正后移动应解析为 BACKWARD");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.0, 0.3, null) == JeanGreyTelekinesisMath.FlightDirection.RIGHT,
                "正右移动应解析为 RIGHT");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.0, -0.3, null) == JeanGreyTelekinesisMath.FlightDirection.LEFT,
                "正左移动应解析为 LEFT");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.25, 0.25, null) == JeanGreyTelekinesisMath.FlightDirection.FORWARD_RIGHT,
                "右前斜飞应解析为 FORWARD_RIGHT");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(0.25, -0.25, null) == JeanGreyTelekinesisMath.FlightDirection.FORWARD_LEFT,
                "左前斜飞应解析为 FORWARD_LEFT");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(-0.25, 0.25, null) == JeanGreyTelekinesisMath.FlightDirection.BACKWARD_RIGHT,
                "右后斜飞应解析为 BACKWARD_RIGHT");
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(-0.25, -0.25, null) == JeanGreyTelekinesisMath.FlightDirection.BACKWARD_LEFT,
                "左后斜飞应解析为 BACKWARD_LEFT");

        // 镜像复用校验：左/左前/左后与右/右前/右后共享基础片段且开启镜像
        assertTrue(JeanGreyTelekinesisMath.FlightDirection.LEFT.mirrored()
                        && JeanGreyTelekinesisMath.FlightDirection.LEFT.clipName()
                        .equals(JeanGreyTelekinesisMath.FlightDirection.RIGHT.clipName()),
                "左飞应镜像复用右飞片段");
        assertTrue(JeanGreyTelekinesisMath.FlightDirection.FORWARD_LEFT.mirrored()
                        && JeanGreyTelekinesisMath.FlightDirection.FORWARD_LEFT.clipName()
                        .equals(JeanGreyTelekinesisMath.FlightDirection.FORWARD_RIGHT.clipName()),
                "左前飞应镜像复用右前飞片段");
        assertTrue(JeanGreyTelekinesisMath.FlightDirection.BACKWARD_LEFT.mirrored()
                        && JeanGreyTelekinesisMath.FlightDirection.BACKWARD_LEFT.clipName()
                        .equals(JeanGreyTelekinesisMath.FlightDirection.BACKWARD_RIGHT.clipName()),
                "左后飞应镜像复用右后飞片段");

        // 扇区边界防抖滞回校验（24° 仍留在 FORWARD，35° 明确切入 FORWARD_RIGHT）
        double rad24 = Math.toRadians(24.0);
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(Math.cos(rad24) * 0.3, Math.sin(rad24) * 0.3,
                        JeanGreyTelekinesisMath.FlightDirection.FORWARD) == JeanGreyTelekinesisMath.FlightDirection.FORWARD,
                "贴近 22.5° 边界的微幅偏转应由滞回防抖保持原方向");
        double rad35 = Math.toRadians(35.0);
        assertTrue(JeanGreyTelekinesisMath.resolveFlightDirection(Math.cos(rad35) * 0.3, Math.sin(rad35) * 0.3,
                        JeanGreyTelekinesisMath.FlightDirection.FORWARD) == JeanGreyTelekinesisMath.FlightDirection.FORWARD_RIGHT,
                "明确转向斜前方时应切入 FORWARD_RIGHT");

        // 骨骼镜像名称映射
        assertTrue("leftArm".equals(JeanGreyTelekinesisMath.mirrorBoneName("rightArm")), "rightArm 镜像应为 leftArm");
        assertTrue("rightArm".equals(JeanGreyTelekinesisMath.mirrorBoneName("leftArm")), "leftArm 镜像应为 rightArm");
        assertTrue("leftLeg".equals(JeanGreyTelekinesisMath.mirrorBoneName("rightLeg")), "rightLeg 镜像应为 leftLeg");
        assertTrue("rightLeg".equals(JeanGreyTelekinesisMath.mirrorBoneName("leftLeg")), "leftLeg 镜像应为 rightLeg");
        assertTrue("body".equals(JeanGreyTelekinesisMath.mirrorBoneName("body")), "body 镜像名称应保持不变");

        // 飞行自身发光描边平滑过渡曲线断言（起点柔和、中段连续递增、终点无突变）
        assertNear(JeanGreyTelekinesisMath.flightGlowTransition(0.0F), 0.0, 1.0E-6, "描边淡入起点必须为 0");
        assertNear(JeanGreyTelekinesisMath.flightGlowTransition(0.5F), 0.5, 1.0E-6, "描边淡入中点应对称穿过 0.5");
        assertNear(JeanGreyTelekinesisMath.flightGlowTransition(1.0F), 1.0, 1.0E-6, "描边淡入终点必须精确归 1");
        assertTrue(JeanGreyTelekinesisMath.flightGlowTransition(0.1F) > 0.0F
                        && JeanGreyTelekinesisMath.flightGlowTransition(0.1F) < 0.02F,
                "起飞初始 10% 应保持极柔和缓入而非生硬跳亮");
        assertTrue(JeanGreyTelekinesisMath.flightGlowTransition(0.9F) > 0.98F
                        && JeanGreyTelekinesisMath.flightGlowTransition(0.9F) < 1.0F,
                "接近满亮时应平滑收尾无硬截断");
        assertNear(JeanGreyTelekinesisMath.flightGlowPadScale(0.0F), 0.52, 1.0E-6, "描边初始外扩比例应为 0.52");
        assertNear(JeanGreyTelekinesisMath.flightGlowPadScale(1.0F), 1.0, 1.0E-6, "描边满亮外扩比例应为 1.0");
    }

    private static void checkArmPositionBounds(
            JsonObject bones, String armBone, String clipName, float minX, float maxX) {
        if (!bones.has(armBone)) {
            return;
        }
        JsonObject bone = bones.getAsJsonObject(armBone);
        if (!bone.has("position")) {
            return;
        }
        JsonObject posFrames = bone.getAsJsonObject("position");
        for (var entry : posFrames.entrySet()) {
            var vec = entry.getValue().getAsJsonObject().getAsJsonArray("vector");
            float x = vec.get(0).getAsFloat();
            float y = vec.get(1).getAsFloat();
            float z = vec.get(2).getAsFloat();
            assertTrue(x >= minX && x <= maxX,
                    armBone + " 横向位置位移越界易导致肩部脱臼: " + clipName + " @" + entry.getKey() + " x=" + x);
            assertTrue(y >= -0.35F && y <= 0.35F,
                    armBone + " 纵向位置位移越界易导致肩部悬空: " + clipName + " @" + entry.getKey() + " y=" + y);
            assertTrue(z >= -1.25F && z <= 0.85F,
                    armBone + " 前后位置位移越界易导致脱离肩窝: " + clipName + " @" + entry.getKey() + " z=" + z);
        }
    }

    private static void checkPsychicSkillsMathAndCounterplay() throws IOException {
        // 1. 心灵错乱：快捷栏滑槽必定切换至不同合法槽位（0..8）
        for (int cur = 0; cur < 9; cur++) {
            for (int seed = -25; seed <= 25; seed++) {
                int next = JeanGreyTelekinesisMath.pickSlippedHotbarSlot(cur, seed);
                assertTrue(next >= 0 && next < 9, "快捷栏错位结果必须落在 0..8");
                assertTrue(next != cur, "快捷栏错位必须与当前槽位不同");
            }
        }

        // 2. 心灵错乱：镜头微倾角克制在 ±3.5° 内且无强度时归零
        assertNear(JeanGreyTelekinesisMath.mindScrambleCameraRollDeg(100.0, 0.0F), 0.0, 1.0E-6, "强度 0 时镜头倾角必须归零");
        assertNear(JeanGreyTelekinesisMath.mindScrambleCameraRollDeg(Double.NaN, 1.0F), 0.0, 1.0E-6, "NaN 时间必须安全归零");
        for (int t = 0; t < 200; t++) {
            float roll = JeanGreyTelekinesisMath.mindScrambleCameraRollDeg(t * 0.5, 1.0F);
            assertTrue(Math.abs(roll) <= 3.55F, "心灵错乱镜头倾斜不得超出 ±3.55° 防止晕眩");
        }

        // 3. 跨角色反制：万磁王/红坦克头盔识别与普通头盔反例
        assertTrue(PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "magneto_suit_97_helmet")),
                "万磁王 97 头盔应被识别为防心灵头盔");
        assertTrue(PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "magneto_suit_movie_helmet")),
                "万磁王电影头盔应被识别为防心灵头盔");
        assertTrue(PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "magneto_head")),
                "万磁王磁屏头盔应被识别为防心灵头盔");
        assertTrue(PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "juggernaut_round_cube_helmet")),
                "红坦克圆盔应被识别为防心灵头盔");
        assertTrue(PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "juggernaut_dmc_helmet")),
                "红坦克 DMC 头盔应被识别为防心灵头盔");
        assertTrue(!PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "magneto_suit_97_chestplate")),
                "万磁王胸甲不得误判为防心灵头盔");
        assertTrue(!PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("xgeneration", "deadpool_suit_mcu_helmet")),
                "死侍面罩不应免疫心灵错乱");
        assertTrue(!PsychicShield.isMindShieldHelmetId(ResourceLocation.fromNamespaceAndPath("minecraft", "diamond_helmet")),
                "原版钻石头盔不应免疫心灵错乱");
        assertTrue(!PsychicShield.isMindShieldHelmetId(null), "null 物品 ID 应安全返回 false");

        // 4. 念力重压场：圆柱覆盖判定、压飞下坠速度与淡入淡出曲线
        Vec3 wellCenter = new Vec3(10.0, 64.0, -5.0);
        assertTrue(JeanGreyTelekinesisMath.isInsideGravityWell(
                        wellCenter, new Vec3(10.0, 64.0, -5.0), JeanGrey.GRAVITY_WELL_RADIUS, -1.5, 10.5),
                "重压场中心地面目标应在作用范围内");
        assertTrue(JeanGreyTelekinesisMath.isInsideGravityWell(
                        wellCenter, new Vec3(13.0, 72.0, -2.0), JeanGrey.GRAVITY_WELL_RADIUS, -1.5, 10.5),
                "重压场上空 8 格飞行目标应在作用范围内");
        assertTrue(!JeanGreyTelekinesisMath.isInsideGravityWell(
                        wellCenter, new Vec3(16.0, 64.0, -5.0), JeanGrey.GRAVITY_WELL_RADIUS, -1.5, 10.5),
                "超出 5.5 格水平半径的目标不应受影响");
        assertTrue(!JeanGreyTelekinesisMath.isInsideGravityWell(
                        wellCenter, new Vec3(10.0, 76.0, -5.0), JeanGrey.GRAVITY_WELL_RADIUS, -1.5, 10.5),
                "超出顶部高度 10.5 格的目标不应受影响");

        Vec3 airUp = JeanGreyTelekinesisMath.gravityWellAirVelocity(new Vec3(0.6, 0.45, -0.5));
        assertTrue(airUp.y <= -0.52 && airUp.y >= -0.85, "空中上升目标应被立即下压至 -0.52~-0.85");
        assertTrue(Math.abs(airUp.x) < 0.6 && Math.abs(airUp.z) < 0.5, "空中水平动量应被平滑阻尼");

        Vec3 groundJump = JeanGreyTelekinesisMath.gravityWellGroundVelocity(new Vec3(0.2, 0.42, -0.1));
        assertNear(groundJump.y, 0.0, 1.0E-8, "地面起跳速度应被清零抑制");
        assertNear(groundJump.x, 0.2, 1.0E-8, "地面水平移动速度分量不应被归零锁死");

        assertNear(JeanGreyTelekinesisMath.gravityWellFadeAlpha(0.0, 96.0), 0.0, 1.0E-6, "重压场 0 刻淡入起点为 0");
        assertNear(JeanGreyTelekinesisMath.gravityWellFadeAlpha(40.0, 96.0), 1.0, 1.0E-6, "重压场中段保持满权重 1.0");
        assertNear(JeanGreyTelekinesisMath.gravityWellFadeAlpha(96.0, 96.0), 0.0, 1.0E-6, "重压场结束时平滑归零");

        // 5. Palladium 能力配置契约校验
        Path powerFile = Path.of("src/main/resources/data/xgeneration/palladium/powers/jean_grey.json");
        assertTrue(Files.exists(powerFile), "琴·葛蕾 Palladium 能力文件必须存在");
        JsonObject power = JsonParser.parseString(Files.readString(powerFile, StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject abilities = power.getAsJsonObject("abilities");
        assertTrue(abilities.has("attack_mode"), "必须包含一技能 attack_mode");
        JsonObject switcher = abilities.getAsJsonObject("attack_mode");
        assertTrue("xgeneration:jean_grey_mode".equals(switcher.get("type").getAsString()), "一技能使用同步的三态形态");
        assertTrue("palladium:action".equals(switcher.getAsJsonObject("conditions").getAsJsonArray("enabling")
                .get(0).getAsJsonObject().get("type").getAsString()), "一技能按次循环");
        assertTrue(abilities.has("mind_scramble"), "必须包含二技能 mind_scramble");
        assertTrue(abilities.has("gravity_well"), "必须包含三技能 gravity_well");
        assertTrue(abilities.getAsJsonObject("mind_scramble").get("list_index").getAsInt() == 1, "mind_scramble 应位于第 2 格（list_index=1）");
        assertTrue(abilities.getAsJsonObject("gravity_well").get("list_index").getAsInt() == 2, "gravity_well 应位于第 3 格（list_index=2）");
    }
}
