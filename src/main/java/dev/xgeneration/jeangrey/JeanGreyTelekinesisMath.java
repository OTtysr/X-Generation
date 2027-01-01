package dev.xgeneration.jeangrey;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * 琴·葛蕾念力操控的纯数学计算工具。
 *
 * <p>仅依赖基础向量与标量运算，不包含客户端渲染类或服务端状态，
 * 供服务端控物物理、弹幕推进、动作曲线、客户端碎片渲染与单元测试共同复用。
 */
public final class JeanGreyTelekinesisMath {
    /** 预计算的 4×4×4 拼接晶格（按到中心距离由内向外排序，保证任意 1..64 块都紧贴中心拼接成团）。 */
    private static final double[][] STITCH_LATTICE = buildStitchLattice();

    private JeanGreyTelekinesisMath() {}

    private static double[][] buildStitchLattice() {
        double[][] cells = new double[JeanGrey.MAX_STORED_SHARDS][3];
        int n = 0;
        for (int ix = 0; ix < 4; ix++) {
            for (int iy = 0; iy < 4; iy++) {
                for (int iz = 0; iz < 4; iz++) {
                    cells[n][0] = ix - 1.5;
                    cells[n][1] = iy - 1.5;
                    cells[n][2] = iz - 1.5;
                    n++;
                }
            }
        }
        java.util.Arrays.sort(cells, (a, b) -> {
            // 优先按切比雪夫半径分层（先填满 2×2×2 核心，再 3×3×3，再 4×4×4），同层内按欧氏距离排序。
            double ra = Math.max(Math.abs(a[0]), Math.max(Math.abs(a[1]), Math.abs(a[2])));
            double rb = Math.max(Math.abs(b[0]), Math.max(Math.abs(b[1]), Math.abs(b[2])));
            int c = Double.compare(ra, rb);
            if (c != 0) return c;
            double da = a[0] * a[0] + a[1] * a[1] + a[2] * a[2];
            double db = b[0] * b[0] + b[1] * b[1] + b[2] * b[2];
            c = Double.compare(da, db);
            if (c != 0) return c;
            c = Double.compare(Math.abs(a[1]), Math.abs(b[1]));
            if (c != 0) return c;
            c = Double.compare(a[2], b[2]);
            if (c != 0) return c;
            return Double.compare(a[0], b[0]);
        });
        return cells;
    }

    /** 计算追加新碎片后的储存数量（不丢失已有弹药，上限 64）。 */
    public static int addStoredShards(int currentCount, int addedCount) {
        int cur = Math.max(0, Math.min(JeanGrey.MAX_STORED_SHARDS, currentCount));
        int add = Math.max(0, addedCount);
        return Math.min(JeanGrey.MAX_STORED_SHARDS, cur + add);
    }

    /** 返回拼接弹幕中单个碎片的基准渲染尺寸（格）。 */
    public static float assembledPieceScale(int totalCount) {
        return totalCount <= 1 ? 0.28F : 0.26F;
    }

    /**
     * 计算第 {@code index} 块碎片在 {@code totalCount} 块拼接体中的局部紧密偏移坐标（格，以质心为原点）。
     * 相邻块面贴面紧拼，消除空隙；对 1..64 任意数量均严格居中。
     */
    public static Vec3 assembledShardOffset(int index, int totalCount, float pieceScale) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        int idx = Mth.clamp(index, 0, n - 1);
        if (n == 1) {
            return Vec3.ZERO;
        }
        // 对 2..4 块使用紧凑平铺/2×2 构型，避免从 2×2×2 挑出对角点显得松散。
        double[][] pts;
        if (n <= 4) {
            pts = new double[][] {
                {-0.5, 0.0, -0.5},
                {0.5, 0.0, -0.5},
                {-0.5, 0.0, 0.5},
                {0.5, 0.0, 0.5}
            };
        } else {
            pts = STITCH_LATTICE;
        }
        double mx = 0.0;
        double my = 0.0;
        double mz = 0.0;
        for (int i = 0; i < n; i++) {
            mx += pts[i][0];
            my += pts[i][1];
            mz += pts[i][2];
        }
        mx /= n;
        my /= n;
        mz /= n;
        double step = Math.max(0.05, pieceScale * 0.985);
        return new Vec3((pts[idx][0] - mx) * step, (pts[idx][1] - my) * step, (pts[idx][2] - mz) * step);
    }

    /** 返回拼接弹幕整体的三维半尺寸（格），用于渲染整体青色发光轮廓框。 */
    public static Vec3 assembledHalfExtents(int totalCount, float pieceScale) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        double halfPiece = pieceScale * 0.5;
        if (n == 1) {
            return new Vec3(halfPiece, halfPiece, halfPiece);
        }
        double maxX = 0.0;
        double maxY = 0.0;
        double maxZ = 0.0;
        for (int i = 0; i < n; i++) {
            Vec3 off = assembledShardOffset(i, n, pieceScale);
            maxX = Math.max(maxX, Math.abs(off.x));
            maxY = Math.max(maxY, Math.abs(off.y));
            maxZ = Math.max(maxZ, Math.abs(off.z));
        }
        return new Vec3(maxX + halfPiece, maxY + halfPiece, maxZ + halfPiece);
    }

    /** 拼接弹幕的命中检测膨胀半径（格）。 */
    public static double assembledHitRadius(int totalCount) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        return 0.22 + 0.14 * Math.cbrt(n);
    }

    /** 拼接弹幕撞击时的范围冲击波半径（格；单块无溅射，64 块最高 3.6 格）。 */
    public static double assembledSplashRadius(int totalCount) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        if (n <= 1) {
            return 0.0;
        }
        return Mth.clamp(0.60 + 0.75 * Math.cbrt(n), 1.2, 3.6);
    }

    /** 拼接弹幕的发射初速（格/刻）：块数越多越厚重沉稳，仍保持迅猛直线冲击力。 */
    public static double assembledLaunchSpeed(int totalCount) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        if (n <= 1) {
            return 1.75;
        }
        double frac = Math.cbrt(n - 1.0) / Math.cbrt(JeanGrey.MAX_STORED_SHARDS - 1.0);
        return Mth.lerp(frac, 1.72, 1.46);
    }

    /** 计算拼接弹幕直接命中的总伤害（基于平均硬度与拼接块数平滑递增）。 */
    public static float calculateAssembledDamage(float averageHardness, int totalCount) {
        int n = Mth.clamp(totalCount, 1, JeanGrey.MAX_STORED_SHARDS);
        float single = calculateShardDamage(averageHardness);
        if (n == 1) {
            return single;
        }
        return single * (1.0F + 1.15F * (float) Math.pow(n - 1.0, 0.58));
    }

    /**
     * 计算右键体素流分解后的可见微体素块数量：
     * 1 块碎片分解为 12 个微体素（即 1 个完整方块 = 4 块碎片 = 48 个微体素），
     * 满 64 块储弹时封顶 320 个微体素，兼顾饱满体素密度与高帧率渲染。
     */
    public static int voxelSwarmCount(int shardCount) {
        int n = Mth.clamp(shardCount, 0, JeanGrey.MAX_STORED_SHARDS);
        if (n == 0) {
            return 0;
        }
        if (n <= 12) {
            return n * 12;
        }
        return Math.min(320, 144 + (int) Math.round((n - 12) * (176.0 / 52.0)));
    }

    /** 计算右键体素洪流单次接触结算伤害（每 6 刻一次，随储弹数量与平均硬度平滑递增）。 */
    public static float calculateVoxelSwarmDamage(float averageHardness, int shardCount) {
        int n = Mth.clamp(shardCount, 1, JeanGrey.MAX_STORED_SHARDS);
        float hardnessFactor = calculateShardDamage(averageHardness) / 5.5F;
        float countFactor = 1.0F + 0.55F * (float) Math.pow(n - 1.0, 0.50);
        return 1.4F * hardnessFactor * countFactor;
    }

    /** 计算右键体素洪流的接触碰撞半径（格）。 */
    public static double voxelSwarmHitRadius(int shardCount) {
        int n = Mth.clamp(shardCount, 1, JeanGrey.MAX_STORED_SHARDS);
        return 0.36 + 0.09 * Math.cbrt(n);
    }

    /**
     * 判断形态二右键地形提拉是否已达到上限（±4 格）且玩家继续向同一方向超拉，
     * 触发将提拉出的地形块直接震碎收集为体素弹药。
     */
    public static boolean isTerrainOverPulled(double signedAxisDelta, int committedStep) {
        if (!Double.isFinite(signedAxisDelta) || Math.abs(committedStep) < JeanGrey.TERRAIN_PULL_MAX_HEIGHT) {
            return false;
        }
        if (Math.signum(signedAxisDelta) != Math.signum(committedStep)) {
            return false;
        }
        final double overPullThreshold = (JeanGrey.TERRAIN_PULL_MAX_HEIGHT + 0.75) * 0.72;
        return Math.abs(signedAxisDelta) >= overPullThreshold;
    }

    /**
     * 计算形态二体素块在待机状态下围绕玩家身体旋转的 3D 轨道偏移（三层错落斜环，半径 1.08~1.65 格，
     * 第一人称下不贴脸遮挡准星，第三人称呈现环绕周身的立体体素星环）。
     */
    public static Vec3 bodyOrbitVoxelOffset(int voxelIndex, int voxelCount, double worldTimeTicks) {
        int count = Math.max(1, voxelCount);
        int band = Math.floorMod(voxelIndex, 3);
        // 用黄金分割扰动让每颗体素在环带内错落铺开，避免规则等距显得呆板。
        double jitter = ((voxelIndex * 37) % 100) / 100.0;
        double baseRadius;
        double speed;
        double tiltRad;
        double baseY;
        if (band == 0) {
            baseRadius = 1.16 + jitter * 0.28;
            speed = 0.032;
            tiltRad = Math.toRadians(14.0);
            baseY = 0.02;
        } else if (band == 1) {
            baseRadius = 1.28 + jitter * 0.34;
            speed = -0.025;
            tiltRad = Math.toRadians(-22.0);
            baseY = 0.16;
        } else {
            baseRadius = 1.10 + jitter * 0.36;
            speed = 0.021;
            tiltRad = Math.toRadians(27.0);
            baseY = -0.14;
        }
        double angle = worldTimeTicks * speed + (voxelIndex * Math.PI * 2.0) / count + band * 1.15 + jitter * 0.45;
        double lx = Math.cos(angle) * baseRadius;
        double lz = Math.sin(angle) * baseRadius;
        double bob = Math.sin(worldTimeTicks * 0.075 + voxelIndex * 0.91) * 0.09;
        double cosT = Math.cos(tiltRad);
        double sinT = Math.sin(tiltRad);
        double ry = lz * sinT + baseY + bob;
        double rz = lz * cosT;
        return new Vec3(lx, ry, rz);
    }

    /** 形态二体素块围绕玩家周身时，阻挡一枚敌方投掷物所消耗的储弹量（普通箭矢/雪球 4 块，重型火球/三叉戟 6 块）。 */
    public static int voxelShieldBlockCost(boolean heavyProjectile) {
        return heavyProjectile ? 6 : 4;
    }

    /** 形态二周身体素护盾的主动拦截半径（格，略大于周身星环外缘）。 */
    public static double voxelShieldRadius() {
        return 2.15;
    }

    /**
     * 判断一枚飞行中的投掷物是否正朝玩家周身体素护盾飞来（或已深入护盾内圈），
     * 避免误拦静止插地箭矢或背离玩家飞远的投掷物。
     */
    public static boolean shouldVoxelShieldIntercept(Vec3 playerCenter, Vec3 projPos, Vec3 projVel) {
        if (playerCenter == null || projPos == null || projVel == null) {
            return false;
        }
        double speedSqr = projVel.lengthSqr();
        if (speedSqr < 1.0E-4) {
            return false;
        }
        Vec3 toPlayer = playerCenter.subtract(projPos);
        double distSqr = toPlayer.lengthSqr();
        double maxR = voxelShieldRadius();
        if (distSqr > maxR * maxR) {
            return false;
        }
        return distSqr <= 1.25 * 1.25 || projVel.dot(toPlayer) > 0.0;
    }

    /** 形态二主动按住右键展开体素护盾时，挡住一次攻击所消耗的储弹量（按伤害缩放，范围 2..10）。 */
    public static int voxelActiveShieldDamageCost(float blockedDamage) {
        if (!Float.isFinite(blockedDamage) || blockedDamage <= 0.0F) {
            return 2;
        }
        return Mth.clamp((int) Math.ceil(blockedDamage * 0.75F), 2, 10);
    }

    /** 形态二主动按住右键展开体素护盾时，挡住投掷物的减半消耗（普通 2 块，重型 3 块）。 */
    public static int voxelActiveShieldProjectileCost(boolean heavyProjectile) {
        return heavyProjectile ? 3 : 2;
    }

    /**
     * 计算形态二右键「体素护盾」中第 {@code k} 颗微体素在视线局部空间 {@code (right, up, forward)} 的曲面盾牌坐标。
     * 采用黄金角涡旋晶格均匀排布为略微内弯的球面穹盾，兼顾完整正面防护与晶格透视视野。
     */
    public static Vec3 voxelShieldLocalOffset(int voxelIndex, int voxelCount, double worldTimeTicks) {
        int count = Math.max(1, voxelCount);
        int idx = Mth.clamp(voxelIndex, 0, count - 1);
        double maxRadius = 0.88 + 0.42 * Mth.clamp((count - 48.0) / (320.0 - 48.0), 0.0, 1.0);
        double r = Math.sqrt((idx + 0.5) / count);
        double angle = idx * 2.399963229728653 + worldTimeTicks * 0.018;
        double localRight = Math.cos(angle) * r * maxRadius;
        double localUp = Math.sin(angle) * r * maxRadius * 1.06;
        // 边缘向玩家侧微弯包覆（凹面盾牌），形成厚重立体的正面防线。
        double localForward = -(r * r) * 0.42;
        return new Vec3(localRight, localUp, localForward);
    }

    /** 计算单帧体素洪流头节点向目标准星平滑追踪后的新位置（单步限速，保证急甩鼠标时形成优雅弯折拖尾）。 */
    public static Vec3 stepVoxelSwarmHead(Vec3 currentHead, Vec3 targetPoint) {
        if (currentHead == null) {
            return targetPoint;
        }
        Vec3 delta = targetPoint.subtract(currentHead);
        double dist = delta.length();
        if (dist < 1.0E-5) {
            return targetPoint;
        }
        double step = Math.min(dist, Math.max(0.28, dist * 0.44));
        step = Math.min(step, 2.35);
        return currentHead.add(delta.scale(step / dist));
    }

    /**
     * 计算多层级储存碎片（0..63）围绕右手锚点的轨道偏移：
     * 0..3 为经典近手 4 块内环；4..15 为中层斜倾灵能环；16..35 与 36..63 为外层立体光环。
     */
    public static Vec3 storedShardHoverOffset(int index, double worldTimeTicks, double orbitScale) {
        if (index < JeanGrey.SPLIT_SHARD_COUNT) {
            return shardHoverOffset(index, worldTimeTicks, orbitScale);
        }
        double safeScale = Math.max(0.25, Double.isFinite(orbitScale) ? orbitScale : 1.0);
        int ring;
        int idxInRing;
        int ringCapacity;
        double radius;
        double speed;
        double tiltRad;
        if (index < 16) {
            ring = 1;
            idxInRing = index - 4;
            ringCapacity = 12;
            radius = 0.36 * safeScale;
            speed = -0.068;
            tiltRad = Math.toRadians(26.0);
        } else if (index < 36) {
            ring = 2;
            idxInRing = index - 16;
            ringCapacity = 20;
            radius = 0.52 * safeScale;
            speed = 0.052;
            tiltRad = Math.toRadians(-30.0);
        } else {
            ring = 3;
            idxInRing = index - 36;
            ringCapacity = 28;
            radius = 0.68 * safeScale;
            speed = -0.042;
            tiltRad = Math.toRadians(18.0);
        }
        double angle = worldTimeTicks * speed + (idxInRing * Math.PI * 2.0) / ringCapacity + ring * 0.7;
        double localX = Math.cos(angle) * radius;
        double localZ = Math.sin(angle) * radius;
        double bob = Math.sin(worldTimeTicks * 0.11 + index * 0.85) * 0.032 * safeScale;
        double cosT = Math.cos(tiltRad);
        double sinT = Math.sin(tiltRad);
        double rotY = localZ * sinT + bob;
        double rotZ = localZ * cosT;
        return new Vec3(localX, rotY, rotZ);
    }

    /**
     * 将实体念力控制距离钳制在合理区间内。
     *
     * <p>示例：{@code double safe = JeanGreyTelekinesisMath.clampHoldDistance(distance);}
     *
     * @param distance 原始控制距离（格）
     * @return 钳制后的安全控制距离（2.5 至 18.0 格）
     */
    public static double clampHoldDistance(double distance) {
        if (!Double.isFinite(distance)) {
            return 5.0;
        }
        return Mth.clamp(distance, 2.5, 18.0);
    }

    /**
     * 计算实体念力牵引时的下一刻速度向量。
     *
     * <p>使用比例阻尼追踪目标悬停点并叠加重力抵消，
     * 避免实体过冲、剧烈抖动或直接瞬移穿墙。
     * 示例：{@code Vec3 nextVel = JeanGreyTelekinesisMath.computeControlVelocity(pos, vel, goal);}
     *
     * @param currentCenter 实体当前包围盒中心坐标
     * @param currentVelocity 实体当前速度向量
     * @param targetCenter 目标悬停中心坐标
     * @return 平滑阻尼后的期望速度向量
     */
    public static Vec3 computeControlVelocity(Vec3 currentCenter, Vec3 currentVelocity, Vec3 targetCenter) {
        final double proportionalGain = 0.34;
        final double maxPullSpeed = 1.15;
        final double gravityOffset = 0.075;
        final double blendFactor = 0.58;

        Vec3 delta = targetCenter.subtract(currentCenter);
        Vec3 desired = delta.scale(proportionalGain);
        double speed = desired.length();
        if (speed > maxPullSpeed) {
            desired = desired.scale(maxPullSpeed / speed);
        }
        // 在追踪速度上叠加微弱重力补偿，使实体松手前平稳悬停而不必修改持久 noGravity 标志。
        Vec3 suspendedDesired = desired.add(0.0, gravityOffset, 0.0);
        return currentVelocity.lerp(suspendedDesired, blendFactor);
    }

    /**
     * 根据方块起点到右手悬停锚点的距离计算碎片飞行的平滑耗时（游戏刻）。
     *
     * <p>示例：{@code double ticks = JeanGreyTelekinesisMath.flightDurationTicks(8.0);}
     *
     * @param distance 起点到右手锚点的直线距离（格）
     * @return 飞行持续时间（10.0 至 18.0 刻）
     */
    public static double flightDurationTicks(double distance) {
        if (!Double.isFinite(distance) || distance <= 0.0) {
            return 10.0;
        }
        return Mth.clamp(10.0 + distance * 0.42, 10.0, 18.0);
    }

    /**
     * 从 4 位碎片存活掩码中选出下一个待发射的槽位序号（0 至 3）。
     *
     * <p>示例：{@code int slot = JeanGreyTelekinesisMath.nextRemainingSlot(0b1110);}
     *
     * @param shardMask 低 4 位表示对应碎片是否存在
     * @return 最小可用槽位序号；无可用碎片时返回 {@code -1}
     */
    public static int nextRemainingSlot(int shardMask) {
        int masked = shardMask & 0xF;
        if (masked == 0) {
            return -1;
        }
        return Integer.numberOfTrailingZeros(masked);
    }

    /**
     * 按方块原始硬度计算单块念力碎片命中生物时的伤害值。
     *
     * <p>示例：{@code float dmg = JeanGreyTelekinesisMath.calculateShardDamage(2.0F);}
     *
     * @param blockHardness 方块破坏硬度（非负）
     * @return 位于 {@code [5.0F, 7.0F]} 的单发伤害点数
     */
    public static float calculateShardDamage(float blockHardness) {
        if (!Float.isFinite(blockHardness) || blockHardness <= 0.0F) {
            return 5.0F;
        }
        // 常规方块约 5.0~5.6 伤害，较硬矿石/黑曜石平滑递增至封顶 7.0。
        float bonus = Math.min(2.0F, (float) Math.sqrt(blockHardness) * 0.45F);
        return 5.0F + bonus;
    }

    /**
     * 计算念力方块弹幕单刻推进后的新速度（施加极轻重力与阻尼，服务端与客户端共享同一弹道方程）。
     *
     * <p>示例：{@code Vec3 next = JeanGreyTelekinesisMath.projectileStepVelocity(vel);}
     *
     * @param currentVelocity 当前速度向量（格/刻）
     * @return 下一刻速度向量
     */
    public static Vec3 projectileStepVelocity(Vec3 currentVelocity) {
        return currentVelocity.scale(0.992).add(0.0, -0.014, 0.0);
    }

    /**
     * 计算单发发射方块或发射实体时的右手前推发力曲线值。
     *
     * <p>前 2.5 刻迅速前冲达峰值 1.0，随后 7.5 刻平滑弹性回收至 0.0。
     * 示例：{@code float thrust = JeanGreyTelekinesisMath.castSingleCurve(ageTicks);}
     *
     * @param ageTicks 自触发动作起经过的连续刻数
     * @return 位于 {@code [0.0F, 1.0F]} 的动作强度
     */
    public static float castSingleCurve(float ageTicks) {
        final float duration = 10.0F;
        final float peakTime = 2.5F;
        if (ageTicks <= 0.0F || ageTicks >= duration) {
            return 0.0F;
        }
        if (ageTicks < peakTime) {
            float u = ageTicks / peakTime;
            return 1.0F - (1.0F - u) * (1.0F - u);
        }
        float v = (ageTicks - peakTime) / (duration - peakTime);
        float inv = 1.0F - v;
        return inv * inv * (3.0F - 2.0F * inv);
    }

    /**
     * 计算连发 4 块方块时的整体架势权重与单次脉冲强度。
     *
     * <p>返回长度为 2 的数组：{@code [stanceWeight, pulseStrength]}，
     * 前者控制持续 17 刻的连发释放架势，后者按每 3 刻一次输出四段干脆前推脉冲。
     * 示例：{@code float[] anim = JeanGreyTelekinesisMath.castBarrageCurve(ageTicks);}
     *
     * @param ageTicks 自连发开始起经过的连续刻数
     * @return 长度为 2 的数组 {@code [架势权重, 脉冲强度]}，均位于 {@code [0.0F, 1.0F]}
     */
    public static float[] castBarrageCurve(float ageTicks) {
        final float totalDuration = 17.0F;
        if (ageTicks <= 0.0F || ageTicks >= totalDuration) {
            return new float[] {0.0F, 0.0F};
        }
        float stance;
        if (ageTicks < 2.0F) {
            stance = ageTicks / 2.0F;
        } else if (ageTicks > 13.0F) {
            float tail = (totalDuration - ageTicks) / 4.0F;
            stance = tail * tail * (3.0F - 2.0F * tail);
        } else {
            stance = 1.0F;
        }
        // 在 0..12 刻内每 3 刻形成 1 次干脆点射脉冲（共 4 次）。
        float pulse = 0.0F;
        if (ageTicks < 12.0F) {
            float local = ageTicks % 3.0F;
            pulse = local < 1.0F ? local : Math.max(0.0F, 1.0F - (local - 1.0F) * 0.5F);
        }
        return new float[] {Mth.clamp(stance, 0.0F, 1.0F), Mth.clamp(pulse, 0.0F, 1.0F)};
    }

    /**
     * 计算 Fresh Animations 风格的非对称呼吸波形（吸气轻快、呼气缓沉），避免机械正弦感。
     *
     * <p>示例：{@code float breath = JeanGreyTelekinesisMath.asymmetricBreathWave(phaseRad);}
     *
     * @param phaseRad 连续相位角（弧度）
     * @return 位于 {@code [-1.0F, 1.0F]} 的自然呼吸波形值
     */
    public static float asymmetricBreathWave(float phaseRad) {
        if (!Float.isFinite(phaseRad)) {
            return 0.0F;
        }
        // 通过相移嵌套 sin(t - sin(t)/3) 构造不对称呼吸节奏，使手臂与胸腔起伏更具重量感。
        return Mth.sin(phaseRad - Mth.sin(phaseRad) / 3.0F);
    }

    /**
     * 计算对着方块按左键分裂抓取时的三段发力与回拉曲线。
     *
     * <p>返回长度为 3 的数组 {@code [stance, snap, pullBack]}：
     * {@code stance} 控制 12 刻总动作包络；{@code snap} 在前 2.2 刻形成干脆的裂解发力脉冲；
     * {@code pullBack} 在 1.5 至 12 刻形成向肩侧回拉并缓震承接碎片的曲线。
     * 示例：{@code float[] grab = JeanGreyTelekinesisMath.castSplitGrabCurve(ageTicks);}
     *
     * @param ageTicks 自触发分裂抓取起经过的连续刻数
     * @return 长度为 3 的数组 {@code [总包络, 裂解瞬发, 回拉承接]}，均位于 {@code [0.0F, 1.0F]}
     */
    public static float[] castSplitGrabCurve(float ageTicks) {
        final float totalDuration = 12.0F;
        if (!Float.isFinite(ageTicks) || ageTicks <= 0.0F || ageTicks >= totalDuration) {
            return new float[] {0.0F, 0.0F, 0.0F};
        }
        float stance;
        if (ageTicks < 1.5F) {
            stance = ageTicks / 1.5F;
        } else if (ageTicks > 8.5F) {
            float tail = (totalDuration - ageTicks) / 3.5F;
            stance = tail * tail * (3.0F - 2.0F * tail);
        } else {
            stance = 1.0F;
        }

        // 前段 0..2.8 刻手腕瞬时发力扣裂方块，峰值位于 1.4 刻。
        float snap = 0.0F;
        if (ageTicks < 2.8F) {
            float u = ageTicks / 2.8F;
            snap = Mth.sin(u * Mth.PI);
        }

        // 中后段 1.4..12.0 刻平滑回拉收肘，约 4.8 刻达回拉极值，随后以平滑步进缓冲落位接住碎片。
        float pullBack = 0.0F;
        if (ageTicks > 1.4F) {
            float pullPeak = 4.8F;
            if (ageTicks <= pullPeak) {
                float u = (ageTicks - 1.4F) / (pullPeak - 1.4F);
                pullBack = u * u * (3.0F - 2.0F * u);
            } else {
                float v = (ageTicks - pullPeak) / (totalDuration - pullPeak);
                float inv = 1.0F - v;
                pullBack = inv * inv * (3.0F - 2.0F * inv);
            }
        }
        return new float[] {
                Mth.clamp(stance, 0.0F, 1.0F),
                Mth.clamp(snap, 0.0F, 1.0F),
                Mth.clamp(pullBack, 0.0F, 1.0F)
        };
    }

    /**
     * 计算单发发射方块时的完整三通道动力学分量（爆发前推、后摇弹性回弹、极短腕部蓄劲）。
     *
     * <p>复用 {@link #castSingleCurve(float)} 作为核心前推曲线，补充前摇微蓄与后摇弹性回弹。
     * 示例：{@code float[] single = JeanGreyTelekinesisMath.castSingleProfile(ageTicks);}
     *
     * @param ageTicks 自单发触发起经过的连续刻数
     * @return 长度为 3 的数组 {@code [前推爆发, 后摇回弹, 腕部轻蓄]}
     */
    public static float[] castSingleProfile(float ageTicks) {
        final float duration = 10.0F;
        if (!Float.isFinite(ageTicks) || ageTicks <= 0.0F || ageTicks >= duration) {
            return new float[] {0.0F, 0.0F, 0.0F};
        }
        float thrust = castSingleCurve(ageTicks);
        // 0..1.5 刻极短手腕轻蓄，增加单发甩指的发力起点质感。
        float windup = ageTicks < 1.5F ? Mth.sin((ageTicks / 1.5F) * Mth.PI) : 0.0F;
        // 2.8..9.5 刻叠加温和阻尼回弹，使手臂推完后自然回落不僵硬。
        float recoil = 0.0F;
        if (ageTicks > 2.8F && ageTicks < 9.5F) {
            float v = (ageTicks - 2.8F) / 6.7F;
            recoil = Mth.sin(v * Mth.PI) * (1.0F - v * 0.45F);
        }
        return new float[] {
                Mth.clamp(thrust, 0.0F, 1.0F),
                Mth.clamp(recoil, 0.0F, 1.0F),
                Mth.clamp(windup, 0.0F, 1.0F)
        };
    }

    /**
     * 计算左键高速发射受控实体时的重推掌四通道曲线（总包络、蓄力后拉、爆发重推、沉稳回弹）。
     *
     * <p>相较单发方块更具蓄势与推送重量感，总时长 14 刻。
     * 示例：{@code float[] launch = JeanGreyTelekinesisMath.castEntityThrowCurve(ageTicks);}
     *
     * @param ageTicks 自发射受控实体起经过的连续刻数
     * @return 长度为 4 的数组 {@code [总包络, 蓄力回拉, 爆发重推, 后摇回弹]}
     */
    public static float[] castEntityThrowCurve(float ageTicks) {
        final float totalDuration = 14.0F;
        if (!Float.isFinite(ageTicks) || ageTicks <= 0.0F || ageTicks >= totalDuration) {
            return new float[] {0.0F, 0.0F, 0.0F, 0.0F};
        }
        float stance;
        if (ageTicks < 1.6F) {
            stance = ageTicks / 1.6F;
        } else if (ageTicks > 9.5F) {
            float tail = (totalDuration - ageTicks) / 4.5F;
            stance = tail * tail * (3.0F - 2.0F * tail);
        } else {
            stance = 1.0F;
        }

        // 0..2.8 刻明显回拉蓄劲（峰值约 1.5 刻），体现推动完整生物所需的念力张力。
        float windup = 0.0F;
        if (ageTicks < 2.8F) {
            float u = ageTicks / 2.8F;
            windup = Mth.sin(u * Mth.PI);
        }

        // 1.8..13.0 刻全力前推，4.5 刻到达爆发峰值，随后平滑衰减。
        float thrust = 0.0F;
        if (ageTicks > 1.8F && ageTicks < 13.0F) {
            float peak = 4.5F;
            if (ageTicks <= peak) {
                float u = (ageTicks - 1.8F) / (peak - 1.8F);
                thrust = 1.0F - (1.0F - u) * (1.0F - u);
            } else {
                float v = (ageTicks - peak) / (13.0F - peak);
                float inv = 1.0F - v;
                thrust = inv * inv * (3.0F - 2.0F * inv);
            }
        }

        // 5.2..13.5 刻沉稳弹性回弹收势。
        float recoil = 0.0F;
        if (ageTicks > 5.2F && ageTicks < 13.5F) {
            float v = (ageTicks - 5.2F) / 8.3F;
            recoil = Mth.sin(v * Mth.PI) * (1.0F - v * 0.35F);
        }
        return new float[] {
                Mth.clamp(stance, 0.0F, 1.0F),
                Mth.clamp(windup, 0.0F, 1.0F),
                Mth.clamp(thrust, 0.0F, 1.0F),
                Mth.clamp(recoil, 0.0F, 1.0F)
        };
    }

    /**
     * 按实际装弹数计算节奏感连发 4 块碎片的多通道动作曲线。
     *
     * <p>每 3 刻对应服务端 1 次真实发射，支持 1 至 4 块剩余弹药自动收尾不空打；
     * 返回 {@code [总架势权重, 当前脉冲强度, 交替弧线摆向, 终拍强化]}。
     * 示例：{@code float[] b = JeanGreyTelekinesisMath.castBarrageProfile(ageTicks, 4);}
     *
     * @param ageTicks 自连发开始起经过的连续刻数
     * @param shotCount 本次连发实际包含的碎片数（自动钳制在 1 至 4）
     * @return 长度为 4 的数组 {@code [架势权重, 脉冲强度, 交替摆向(-1..1), 终拍强化(0..1)]}
     */
    public static float[] castBarrageProfile(float ageTicks, int shotCount) {
        int shots = Mth.clamp(shotCount, 1, JeanGrey.SPLIT_SHARD_COUNT);
        float fireWindow = shots * 3.0F;
        float totalDuration = fireWindow + 6.0F;
        if (!Float.isFinite(ageTicks) || ageTicks <= 0.0F || ageTicks >= totalDuration) {
            return new float[] {0.0F, 0.0F, 0.0F, 0.0F};
        }
        float stance;
        if (ageTicks < 1.8F) {
            stance = ageTicks / 1.8F;
        } else if (ageTicks > fireWindow) {
            float tail = (totalDuration - ageTicks) / 6.0F;
            stance = tail * tail * (3.0F - 2.0F * tail);
        } else {
            stance = 1.0F;
        }

        float pulse = 0.0F;
        float beatSwing = 0.0F;
        float climax = 0.0F;
        if (ageTicks < fireWindow) {
            int beat = Math.min(shots - 1, (int) (ageTicks / 3.0F));
            float local = ageTicks - beat * 3.0F;
            // 快起慢落单拍脉冲：前 0.9 刻快速前冲，后 2.1 刻平滑微收准备下一拍。
            if (local < 0.9F) {
                float u = local / 0.9F;
                pulse = 1.0F - (1.0F - u) * (1.0F - u);
            } else {
                float v = (local - 0.9F) / 2.1F;
                float inv = 1.0F - v;
                pulse = inv * inv;
            }
            // 为每一拍分配错落的弧线偏摆，最后一拍回归居中强化前推收尾。
            if (beat == shots - 1) {
                climax = pulse;
                beatSwing = 0.0F;
            } else {
                float dir = (beat % 2 == 0) ? 1.0F : -1.0F;
                beatSwing = dir * pulse;
            }
        }
        return new float[] {
                Mth.clamp(stance, 0.0F, 1.0F),
                Mth.clamp(pulse, 0.0F, 1.0F),
                Mth.clamp(beatSwing, -1.0F, 1.0F),
                Mth.clamp(climax, 0.0F, 1.0F)
        };
    }

    /**
     * 返回第 {@code index} 块碎片在原方块内的初始象限中心偏移。
     *
     * <p>4 块碎片按正四面体式错落象限排布于原方块内，确保分裂瞬间
     * 呈现完整方块裂解为 4 块的立体视觉。
     * 示例：{@code Vec3 offset = JeanGreyTelekinesisMath.shardOriginOffset(0);}
     *
     * @param index 碎片序号（0 至 3，超界自动取模）
     * @return 相对原方块中心的初始偏移向量（格）
     */
    public static Vec3 shardOriginOffset(int index) {
        int slot = Math.floorMod(index, JeanGrey.SPLIT_SHARD_COUNT);
        return switch (slot) {
            case 0 -> new Vec3(-0.24, 0.24, -0.24);
            case 1 -> new Vec3(0.24, 0.24, 0.24);
            case 2 -> new Vec3(0.24, -0.24, -0.24);
            default -> new Vec3(-0.24, -0.24, 0.24);
        };
    }

    /**
     * 计算第 {@code index} 块碎片围绕右手上方锚点的实时悬浮偏移。
     *
     * <p>4 块碎片沿水平环形轨道以 90 度相位差缓慢公转，并叠加温和的垂直波浪起伏。
     * 示例：{@code Vec3 hover = JeanGreyTelekinesisMath.shardHoverOffset(1, worldTime, 1.0);}
     *
     * @param index 碎片序号（0 至 3）
     * @param worldTimeTicks 连续客户端时间（游戏刻 + 帧插值）
     * @param orbitScale 轨道缩放系数（第一人称适当收敛，第三人称使用 {@code 1.0}）
     * @return 相对右手悬浮中心的偏移向量（格）
     */
    public static Vec3 shardHoverOffset(int index, double worldTimeTicks, double orbitScale) {
        int slot = Math.floorMod(index, JeanGrey.SPLIT_SHARD_COUNT);
        double safeScale = Math.max(0.25, Double.isFinite(orbitScale) ? orbitScale : 1.0);
        final double orbitRadius = 0.21 * safeScale;
        final double angularSpeed = 0.085;
        final double bobAmplitude = 0.036 * safeScale;
        final double bobSpeed = 0.14;

        double angle = worldTimeTicks * angularSpeed + slot * (Math.PI * 0.5);
        double bob = Math.sin(worldTimeTicks * bobSpeed + slot * (Math.PI * 0.5)) * bobAmplitude;
        // 交替错开少许基础高度，避免 4 块碎片在侧视视角完全重合。
        double layerY = ((slot % 2 == 0) ? 0.024 : -0.024) * safeScale;
        return new Vec3(Math.cos(angle) * orbitRadius, layerY + bob, Math.sin(angle) * orbitRadius);
    }

    /**
     * 计算某块分裂碎片在任意时刻的连续 3D 世界坐标。
     *
     * <p>前段执行短暂的裂解外扩，随后沿带轻微上扬弧度的平滑曲线飞向右手上方轨道，
     * 抵达后稳定维持在右手上方的公转悬浮位置。
     * 示例：{@code Vec3 pos = JeanGreyTelekinesisMath.shardWorldPosition(0, blockCenter, handPos, 6.0, 12.0, time, 1.0);}
     *
     * @param index 碎片序号（0 至 3）
     * @param blockCenter 原方块中心世界坐标
     * @param handAnchor 右手上方悬浮锚点世界坐标
     * @param elapsedTicks 自方块分裂起经过的连续刻数
     * @param flightTicks 飞往右手的持续刻数
     * @param worldTimeTicks 当前连续世界时间
     * @param orbitScale 右手悬停轨道的缩放系数
     * @return 碎片当前世界坐标
     */
    public static Vec3 shardWorldPosition(
            int index,
            Vec3 blockCenter,
            Vec3 handAnchor,
            double elapsedTicks,
            double flightTicks,
            double worldTimeTicks,
            double orbitScale) {
        Vec3 hoverGoal = handAnchor.add(shardHoverOffset(index, worldTimeTicks, orbitScale));
        double safeDuration = Math.max(1.0, flightTicks);
        if (elapsedTicks >= safeDuration) {
            return hoverGoal;
        }
        Vec3 originOffset = shardOriginOffset(index);
        Vec3 startPos = blockCenter.add(originOffset);
        double progress = Mth.clamp(elapsedTicks / safeDuration, 0.0, 1.0);

        // 三次平滑步进曲线，使起步柔和、收尾平稳落入右手轨道。
        double smooth = progress * progress * (3.0 - 2.0 * progress);
        // 裂解外扩脉冲：在前半程先沿各象限方向轻轻爆开再聚拢飞向右手。
        double burstEnvelope = Math.sin(progress * Math.PI) * (1.0 - progress * 0.45);
        Vec3 burstPush = originOffset.scale(1.35 * burstEnvelope);
        // 弧线抬升：避免地面方块直接拖擦地表飞过来。
        double arcLift = Math.sin(progress * Math.PI) * (0.32 + 0.08 * Math.floorMod(index, JeanGrey.SPLIT_SHARD_COUNT));
        return startPos.lerp(hoverGoal, smooth).add(burstPush).add(0.0, arcLift, 0.0);
    }

    /**
     * 计算第 {@code index} 块碎片的温和自转欧拉角（角度制：X 俯仰、Y 偏航、Z 翻滚）。
     *
     * <p>示例：{@code float[] rot = JeanGreyTelekinesisMath.shardRotationDegrees(0, worldTime);}
     *
     * @param index 碎片序号（0 至 3）
     * @param worldTimeTicks 连续客户端时间
     * @return 长度为 3 的角度数组 {@code [rotX, rotY, rotZ]}
     */
    public static float[] shardRotationDegrees(int index, double worldTimeTicks) {
        int slot = Math.floorMod(index, JeanGrey.SPLIT_SHARD_COUNT);
        float phase = slot * 90.0F;
        float rotX = (float) ((worldTimeTicks * (2.6 + slot * 0.45) + phase) % 360.0);
        float rotY = (float) ((worldTimeTicks * (3.4 + slot * 0.35) + phase * 1.5) % 360.0);
        float rotZ = (float) (Math.sin(worldTimeTicks * 0.09 + slot) * 18.0);
        return new float[] {rotX, rotY, rotZ};
    }

    /**
     * 根据鼠标拖动在锚点距离处产生的垂直拉升高度计算目标提拉档位（0 至 {@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT}）。
     *
     * <p>包含防误触死区（0.65 格）与平滑分档步长（0.8 格/档），非有限值或向下拖动返回 0。
     * 示例：{@code int step = JeanGreyTelekinesisMath.terrainPullStep(1.6);}
     *
     * @param liftY 拖动相对初始锚点的垂直位移（格）
     * @return 位于 {@code [0, TERRAIN_PULL_MAX_HEIGHT]} 的目标提拉档位
     */
    public static int terrainPullStep(double liftY) {
        return Math.max(0, terrainPullSignedStep(liftY));
    }

    /**
     * 根据鼠标沿锁定轴向产生的有符号拖动位移计算双向提拉/回缩档位（-{@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT} 至 +{@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT}）。
     *
     * <p>采用 0.72 格/档的紧凑步长使拖动响应更顺手；正值表示沿轴正方向拉出/推移，负值表示反向或向内收缩。
     * 示例：{@code int signed = JeanGreyTelekinesisMath.terrainPullSignedStep(-1.5);}
     *
     * @param signedDelta 相对初始锚点沿主轴的有符号位移（格）
     * @return 位于 {@code [-TERRAIN_PULL_MAX_HEIGHT, TERRAIN_PULL_MAX_HEIGHT]} 的有符号目标档位
     */
    public static int terrainPullSignedStep(double signedDelta) {
        final double stepSpan = 0.72;
        if (!Double.isFinite(signedDelta)) {
            return 0;
        }
        double abs = Math.abs(signedDelta);
        if (abs < stepSpan) {
            return 0;
        }
        int mag = Mth.clamp((int) Math.floor((abs + 1.0E-9) / stepSpan), 1, JeanGrey.TERRAIN_PULL_MAX_HEIGHT);
        return signedDelta < 0.0 ? -mag : mag;
    }

    /**
     * 从三维鼠标拖动位移向量中选出主导提拉轴向（X、Y 或 Z）。
     *
     * <p>使用 0.28 格轻灵敏死区，消除起手卡顿感同时防止点击抖动误选轴向；向量非法或未越过死区时返回 {@code null}。
     * 示例：{@code Direction.Axis axis = JeanGreyTelekinesisMath.terrainDragAxis(delta);}
     *
     * @param delta 三维拖动位移向量（格）
     * @return 主导坐标轴；未越过死区时返回 {@code null}
     */
    public static Direction.Axis terrainDragAxis(Vec3 delta) {
        return resolveTerrainDragAxis(delta, null, false);
    }

    /**
     * 动态解析并纠偏当前地形拖动主轴：
     * <ul>
     *   <li>尚未实际提交格数时，允许极低滞回（1.15 倍 + 0.08 格）即时切换轴向，彻底解决起手微滑被锁死在错误方向的问题；</li>
     *   <li>已提交格数后，当另一轴向拖动量明显占优（1.35 倍 + 0.45 格）时也允许平滑转弯换轴。</li>
     * </ul>
     *
     * @param delta 投影到点击面后的三维位移向量
     * @param currentAxis 当前已选轴向，可为 {@code null}
     * @param hasCommitted 本次轴向是否已实际提交过至少 1 格移动
     * @return 解析后的当前应生效主轴；未跨过起手死区时返回 {@code currentAxis}
     */
    public static Direction.Axis resolveTerrainDragAxis(Vec3 delta, Direction.Axis currentAxis, boolean hasCommitted) {
        final double lockDeadzone = 0.28;
        if (delta == null
                || !Double.isFinite(delta.x)
                || !Double.isFinite(delta.y)
                || !Double.isFinite(delta.z)) {
            return currentAxis;
        }
        double ax = Math.abs(delta.x);
        double ay = Math.abs(delta.y);
        double az = Math.abs(delta.z);
        double bestMag;
        Direction.Axis bestAxis;
        if (ay >= ax && ay >= az) {
            bestAxis = Direction.Axis.Y;
            bestMag = ay;
        } else if (ax >= az) {
            bestAxis = Direction.Axis.X;
            bestMag = ax;
        } else {
            bestAxis = Direction.Axis.Z;
            bestMag = az;
        }
        if (bestMag < lockDeadzone) {
            return currentAxis;
        }
        if (currentAxis == null || bestAxis == currentAxis) {
            return bestAxis;
        }
        double curMag = switch (currentAxis) {
            case X -> ax;
            case Y -> ay;
            case Z -> az;
        };
        double switchThreshold = hasCommitted ? (curMag * 1.35 + 0.45) : (curMag * 1.15 + 0.08);
        return bestMag > switchThreshold ? bestAxis : currentAxis;
    }

    /**
     * 将鼠标在屏幕空间的横向/纵向拖动量映射到所点击方块面的两个正交切向坐标轴上。
     *
     * <p>规则：
     * <ul>
     *   <li>点击竖直侧面（东/西/南/北面）：上下拖动映射到 Y 轴，左右拖动映射到该面的水平切向轴（与屏幕左右一致）；</li>
     *   <li>点击顶面：上下拖动映射到玩家水平正前/后方，左右拖动映射到玩家水平左/右方；</li>
     *   <li>点击底面：上下拖动映射到视线在底面的前后方向，左右拖动映射到玩家水平左/右方。</li>
     * </ul>
     *
     * @param hitFace 准星命中的方块面
     * @param horizontalFacing 玩家当前水平朝向（东/西/南/北）
     * @param rightAmt 鼠标相对初始视线向右的拖动距离（格，左负右正）
     * @param upAmt 鼠标相对初始视线向上的拖动距离（格，下负上正）
     * @return 仅包含该面两个切向轴分量的三维位移向量
     */
    public static Vec3 resolveFaceDragVector(
            Direction hitFace, Direction horizontalFacing, double rightAmt, double upAmt) {
        if (hitFace == null || horizontalFacing == null
                || !Double.isFinite(rightAmt) || !Double.isFinite(upAmt)) {
            return Vec3.ZERO;
        }
        if (hitFace.getAxis() == Direction.Axis.Y) {
            Direction safeForward = horizontalFacing.getAxis().isHorizontal() ? horizontalFacing : Direction.NORTH;
            Direction safeRight = safeForward.getClockWise();
            Direction verticalMapped = hitFace == Direction.UP ? safeForward : safeForward.getOpposite();
            double dx = verticalMapped.getStepX() * upAmt + safeRight.getStepX() * rightAmt;
            double dz = verticalMapped.getStepZ() * upAmt + safeRight.getStepZ() * rightAmt;
            return new Vec3(dx, 0.0, dz);
        }
        Direction faceRight = hitFace.getCounterClockWise();
        return new Vec3(faceRight.getStepX() * rightAmt, upAmt, faceRight.getStepZ() * rightAmt);
    }

    /**
     * 计算 3×3 波浪式地形在连续拖动量下，指定切平面相对列的平滑连续偏移（格）。
     *
     * <p>中心列无滞后实时跟手，四邻域滞后 0.65 格起势，对角列滞后 1.35 格起势，
     * 使整个 3×3 隆起呈现有机波浪而非生硬同步跳格。
     *
     * @param du 切平面第一正交轴偏移
     * @param dv 切平面第二正交轴偏移
     * @param signedContinuous 中心列的连续有符号拖动偏移（格）
     * @return 该列的平滑连续偏移（格）
     */
    public static double terrainColumnContinuousOffset(int du, int dv, double signedContinuous) {
        if (!Double.isFinite(signedContinuous)) {
            return 0.0;
        }
        int chebyshev = Math.max(Math.abs(du), Math.abs(dv));
        if (chebyshev > 1) {
            return 0.0;
        }
        double clamped = Mth.clamp(signedContinuous, -JeanGrey.TERRAIN_PULL_MAX_HEIGHT, JeanGrey.TERRAIN_PULL_MAX_HEIGHT);
        double abs = Math.abs(clamped);
        int manhattan = Math.abs(du) + Math.abs(dv);
        double lag = manhattan == 0 ? 0.0 : (manhattan == 1 ? 0.65 : 1.35);
        double mag = Math.max(0.0, abs - lag);
        return clamped < 0.0 ? -mag : mag;
    }

    /**
     * 计算三次缓出曲线 {@code 1 - (1 - t)^3}，用于地形块滑入/下沉落位的丝滑减速收尾。
     *
     * @param progress 归一化进度（自动钳制至 {@code [0, 1]}）
     * @return 平滑缓出进度值
     */
    public static float terrainEaseOutCubic(float progress) {
        if (!Float.isFinite(progress) || progress <= 0.0F) {
            return 0.0F;
        }
        if (progress >= 1.0F) {
            return 1.0F;
        }
        float inv = 1.0F - progress;
        return 1.0F - inv * inv * inv;
    }

    /**
     * 执行一阶阻尼弹簧平滑逼近，用于消除鼠标微小抖动并让地形与描边如丝般跟手。
     *
     * @param current 当前平滑值
     * @param target 目标值
     * @param alpha 逼近系数（自动钳制在 {@code [0, 1]}）
     * @return 更新后的平滑值
     */
    public static double terrainSmoothSpring(double current, double target, double alpha) {
        if (!Double.isFinite(current) || !Double.isFinite(target)) {
            return 0.0;
        }
        double safeAlpha = Double.isFinite(alpha) ? Mth.clamp(alpha, 0.0, 1.0) : 0.0;
        return current + (target - current) * safeAlpha;
    }

    /**
     * 计算 3×3 阶梯地形在任意方向双向拖动时，指定切平面相对列应达到的有符号位移格数。
     *
     * @param du 切平面第一正交轴偏移
     * @param dv 切平面第二正交轴偏移
     * @param signedStep 当前有符号档位（自动钳制在 [-TERRAIN_PULL_MAX_HEIGHT, TERRAIN_PULL_MAX_HEIGHT]）
     * @return 该列应达到的有符号位移格数
     */
    public static int terrainColumnTargetShift(int du, int dv, int signedStep) {
        int sign = Integer.signum(signedStep);
        if (sign == 0) {
            return 0;
        }
        return sign * terrainColumnTargetRise(du, dv, Math.abs(signedStep));
    }

    /**
     * 计算 3×3 阶梯地形隆起模型中指定相对列在给定提拉档位下应达到的抬升格数。
     *
     * <p>中心列（0, 0）随档位同步抬升，四邻域（曼哈顿距离 1）滞后 1 格，
     * 对角列（曼哈顿距离 2）滞后 2 格，超出 3×3 范围返回 0，保证形态自然且单次总抬升格数有严格上限。
     * 示例：{@code int rise = JeanGreyTelekinesisMath.terrainColumnTargetRise(1, 0, 3);}
     *
     * @param dx 相对锚点的 X 列偏移
     * @param dz 相对锚点的 Z 列偏移
     * @param step 当前提拉档位（自动钳制在 0 至 {@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT}）
     * @return 该列应抬升的方块格数（0 至 {@link JeanGrey#TERRAIN_PULL_MAX_HEIGHT}）
     */
    public static int terrainColumnTargetRise(int dx, int dz, int step) {
        int clampedStep = Mth.clamp(step, 0, JeanGrey.TERRAIN_PULL_MAX_HEIGHT);
        int chebyshev = Math.max(Math.abs(dx), Math.abs(dz));
        if (chebyshev > 1 || clampedStep <= 0) {
            return 0;
        }
        int manhattan = Math.abs(dx) + Math.abs(dz);
        return Math.max(0, clampedStep - manhattan);
    }

    /**
     * 琴·葛蕾念力飞行的 8 向 + 悬停动作枚举（左/左前/左后通过镜像复用右/右前/右后关键帧片段）。
     */
    public enum FlightDirection {
        HOVER("jean_grey_flight_hover", false, 0.0),
        FORWARD("jean_grey_flight_forward", false, 0.0),
        FORWARD_RIGHT("jean_grey_flight_forward_right", false, 45.0),
        RIGHT("jean_grey_flight_right", false, 90.0),
        BACKWARD_RIGHT("jean_grey_flight_backward_right", false, 135.0),
        BACKWARD("jean_grey_flight_backward", false, 180.0),
        BACKWARD_LEFT("jean_grey_flight_backward_right", true, -135.0),
        LEFT("jean_grey_flight_right", true, -90.0),
        FORWARD_LEFT("jean_grey_flight_forward_right", true, -45.0);

        private final String clipName;
        private final boolean mirrored;
        private final double centerDeg;

        FlightDirection(String clipName, boolean mirrored, double centerDeg) {
            this.clipName = clipName;
            this.mirrored = mirrored;
            this.centerDeg = centerDeg;
        }

        /** 返回该方向绑定的基础 {@code player_animation} 片段名。 */
        public String clipName() {
            return clipName;
        }

        /** 返回播放该方向时是否需要对基础片段做左右镜像反转。 */
        public boolean mirrored() {
            return mirrored;
        }

        /** 返回该方向在水平局部坐标系中的中心方位角（度，前为 0°、右为 +90°、左为 -90°）。 */
        public double centerDeg() {
            return centerDeg;
        }
    }

    /**
     * 将世界空间水平位移转换为角色身体局部坐标系中的 {@code [localForward, localRight]} 分量。
     *
     * @param dx 世界 X 方向位移
     * @param dz 世界 Z 方向位移
     * @param bodyYawDeg 玩家身体偏航角（角度制，与 Minecraft {@code yBodyRot} 一致）
     * @return 长度为 2 的数组 {@code [前向分量, 右向分量]}
     */
    public static double[] worldDeltaToLocalHorizontal(double dx, double dz, float bodyYawDeg) {
        if (!Double.isFinite(dx) || !Double.isFinite(dz) || !Float.isFinite(bodyYawDeg)) {
            return new double[] {0.0, 0.0};
        }
        double yawRad = bodyYawDeg * Mth.DEG_TO_RAD;
        double sin = Math.sin(yawRad);
        double cos = Math.cos(yawRad);
        double forward = -dx * sin + dz * cos;
        double right = -dx * cos - dz * sin;
        return new double[] {forward, right};
    }

    /**
     * 根据角色局部水平移动分量解析当前 8 向飞行方向或悬停态（含起止滞回与扇区边界防抖）。
     *
     * @param localForward 局部前向速度/输入分量（前正后负）
     * @param localRight 局部右向速度/输入分量（右正左负）
     * @param previous 上一帧飞行方向，可为 {@code null}
     * @return 解析后的当前 {@link FlightDirection}
     */
    public static FlightDirection resolveFlightDirection(
            double localForward, double localRight, FlightDirection previous) {
        if (!Double.isFinite(localForward) || !Double.isFinite(localRight)) {
            return FlightDirection.HOVER;
        }
        double speed = Math.hypot(localForward, localRight);
        boolean wasMoving = previous != null && previous != FlightDirection.HOVER;
        double threshold = wasMoving ? 0.025 : 0.045;
        if (speed < threshold) {
            return FlightDirection.HOVER;
        }
        double angleDeg = Math.toDegrees(Math.atan2(localRight, localForward));
        // 若上一帧已处于某一方向扇区且当前角仍在其边界 +5° 滞回带内，保持该方向避免斜向边缘抖动。
        if (wasMoving) {
            double diffPrev = Math.abs(Mth.wrapDegrees((float) (angleDeg - previous.centerDeg())));
            if (diffPrev <= 27.5) {
                return previous;
            }
        }
        if (angleDeg >= -22.5 && angleDeg < 22.5) {
            return FlightDirection.FORWARD;
        }
        if (angleDeg >= 22.5 && angleDeg < 67.5) {
            return FlightDirection.FORWARD_RIGHT;
        }
        if (angleDeg >= 67.5 && angleDeg < 112.5) {
            return FlightDirection.RIGHT;
        }
        if (angleDeg >= 112.5 && angleDeg < 157.5) {
            return FlightDirection.BACKWARD_RIGHT;
        }
        if (angleDeg >= 157.5 || angleDeg < -157.5) {
            return FlightDirection.BACKWARD;
        }
        if (angleDeg >= -157.5 && angleDeg < -112.5) {
            return FlightDirection.BACKWARD_LEFT;
        }
        if (angleDeg >= -112.5 && angleDeg < -67.5) {
            return FlightDirection.LEFT;
        }
        return FlightDirection.FORWARD_LEFT;
    }

    /**
     * 对玩家骨骼名称执行左右镜像映射（{@code rightArm <-> leftArm}、{@code rightLeg <-> leftLeg}）。
     *
     * @param boneName 原始骨骼名称
     * @return 镜像后的骨骼名称
     */
    public static String mirrorBoneName(String boneName) {
        if (boneName == null) {
            return null;
        }
        return switch (boneName) {
            case "rightArm" -> "leftArm";
            case "leftArm" -> "rightArm";
            case "rightLeg" -> "leftLeg";
            case "leftLeg" -> "rightLeg";
            default -> boneName;
        };
    }

    /**
     * 计算琴·葛蕾飞行自身发光描边的五次平滑过渡曲线（起点与终点的一阶、二阶导数均为 0，杜绝僵硬开关感）。
     *
     * @param progress 线性过渡进度（自动钳制在 {@code [0, 1]}）
     * @return 平滑过渡后的不透明度权重（{@code [0, 1]}）
     */
    public static float flightGlowTransition(float progress) {
        if (!Float.isFinite(progress) || progress <= 0.0F) {
            return 0.0F;
        }
        if (progress >= 1.0F) {
            return 1.0F;
        }
        return progress * progress * progress * (progress * (progress * 6.0F - 15.0F) + 10.0F);
    }

    /**
     * 计算琴·葛蕾飞行自身发光描边随淡入淡出扩张/收敛的轮廓厚度比例（0.52 → 1.0）。
     *
     * @param progress 线性过渡进度（自动钳制在 {@code [0, 1]}）
     * @return 轮廓外扩缩放系数（{@code [0.52, 1.0]}）
     */
    public static float flightGlowPadScale(float progress) {
        float eased = terrainEaseOutCubic(progress);
        return 0.52F + 0.48F * eased;
    }

    /**
     * 为「心灵错乱」选择被强制错开的快捷栏槽位（0..8），确保一定与当前槽位不同且不丢弃物品。
     *
     * @param currentSlot 目标玩家当前选中的快捷栏槽位
     * @param seed 非负或任意整型随机种子
     * @return 合法且不等于当前槽位的新槽位索引（0..8）
     */
    public static int pickSlippedHotbarSlot(int currentSlot, int seed) {
        int cur = Math.floorMod(currentSlot, 9);
        int step = 1 + Math.floorMod(seed, 8);
        return (cur + step) % 9;
    }

    /**
     * 计算「心灵错乱」作用于受害者客户端时的克制镜头微倾角（度，峰值约 ±3.5°）。
     */
    public static float mindScrambleCameraRollDeg(double worldTimeTicks, float intensity) {
        if (!Double.isFinite(worldTimeTicks) || !Float.isFinite(intensity) || intensity <= 0.0F) {
            return 0.0F;
        }
        float clamped = Mth.clamp(intensity, 0.0F, 1.0F);
        double wave = Math.sin(worldTimeTicks * 0.24) * 0.72 + Math.sin(worldTimeTicks * 0.41 + 1.3) * 0.28;
        return (float) (wave * 3.5 * clamped);
    }

    /**
     * 判断实体位置是否位于「念力重压场」圆柱作用范围内。
     *
     * @param center 重压场基准中心
     * @param entityPos 实体位置（脚底或包围盒中心）
     * @param radius 水平作用半径（格）
     * @param minYOffset 相对基准中心的最低高度偏移（通常为负值）
     * @param maxYOffset 相对基准中心的最高高度偏移（覆盖低空飞行目标）
     */
    public static boolean isInsideGravityWell(
            Vec3 center, Vec3 entityPos, double radius, double minYOffset, double maxYOffset) {
        if (center == null || entityPos == null || !Double.isFinite(radius) || radius <= 0.0) {
            return false;
        }
        double dy = entityPos.y - center.y;
        if (dy < minYOffset || dy > maxYOffset) {
            return false;
        }
        double dx = entityPos.x - center.x;
        double dz = entityPos.z - center.z;
        return dx * dx + dz * dz <= radius * radius;
    }

    /**
     * 计算处于「念力重压场」内的空中目标下一刻被压向地面的速度向量。
     * 水平动量受阻尼（保留 84% 避免瞬间卡死），竖直速度平滑下压至 -0.52 ~ -0.85 格/刻。
     */
    public static Vec3 gravityWellAirVelocity(Vec3 currentVel) {
        Vec3 v = currentVel == null ? Vec3.ZERO : currentVel;
        double nx = v.x * 0.84;
        double nz = v.z * 0.84;
        double ny = Math.max(-0.85, Math.min(v.y - 0.14, -0.52));
        return new Vec3(nx, ny, nz);
    }

    /**
     * 计算处于「念力重压场」内的地面目标被抑制起跳后的速度向量（仅抹去向上起跳速度，不锁死移动与出招）。
     */
    public static Vec3 gravityWellGroundVelocity(Vec3 currentVel) {
        Vec3 v = currentVel == null ? Vec3.ZERO : currentVel;
        double ny = v.y > 0.02 ? 0.0 : v.y;
        return new Vec3(v.x, ny, v.z);
    }

    /**
     * 计算「念力重压场」淡入（前 8 刻）与淡出（末 12 刻）的不透明度权重（0..1）。
     */
    public static float gravityWellFadeAlpha(double ageTicks, double totalDurationTicks) {
        if (!Double.isFinite(ageTicks) || !Double.isFinite(totalDurationTicks) || totalDurationTicks <= 0.0) {
            return 0.0F;
        }
        if (ageTicks <= 0.0 || ageTicks >= totalDurationTicks) {
            return 0.0F;
        }
        double fadeIn = Mth.clamp(ageTicks / 8.0, 0.0, 1.0);
        double fadeOut = Mth.clamp((totalDurationTicks - ageTicks) / 12.0, 0.0, 1.0);
        return (float) Math.min(fadeIn, fadeOut);
    }
}
