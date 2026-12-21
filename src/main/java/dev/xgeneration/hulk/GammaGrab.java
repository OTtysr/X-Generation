package dev.xgeneration.hulk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

import javax.annotation.Nullable;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浩克主动一技能（{@code gamma_grab}）：抓取范围内的生物、树木或方块结构簇，
 * 再次按下投掷，长按则蓄力后朝准星方向猛烈扔出并在撞击时产生范围伤害与碎屑。
 */
public final class GammaGrab {
    /**
     * 投掷蓄力达到满蓄所需 tick（30 tick = 1.5 秒）。
     */
    private static final int MAX_THROW_CHARGE_TICKS = 30;

    /**
     * 服务端按玩家 UUID 保存当前抓取与蓄力投掷状态。
     */
    private static final Map<UUID, GrabState> STATES = new ConcurrentHashMap<>();

    /**
     * 跟踪飞行中的被投掷生物，落地或撞击其他生物时触发重击伤害。
     */
    private static final List<ThrownMob> THROWN_MOBS = new ArrayList<>();

    private GammaGrab() {
    }

    /**
     * 注册服务端抓取/投掷技能监听。
     */
    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(GammaGrab::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaGrab::onServerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaGrab::onPlayerLoggedOut);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        GrabState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new GrabState());
        boolean transformed = GammaCombat.isFullyTransformed(player);
        boolean keyDown = transformed && SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID)
            && AbilityUtil.isEnabled(player, GammaPower.POWER_ID, "gamma_grab");

        // 解除变身或死亡时安全释放当前抓取目标。
        if (!transformed || !player.isAlive()) {
            releaseSilently(player, state);
            state.prevKeyDown = false;
            return;
        }

        if (state.heldMob != null) {
            if (!state.heldMob.isAlive() || state.heldMob.isRemoved()) {
                state.heldMob = null;
            }
        }
        if (state.heldBlocks != null && state.heldBlocks.isRemoved()) {
            state.heldBlocks = null;
        }

        boolean holding = state.heldMob != null || state.heldBlocks != null;

        // 同步举物与投掷蓄力状态到客户端，驱动浩克高举双臂。
        state.holding = holding;
        state.throwCharge = state.throwCharging ? (state.throwChargeTicks / (float) MAX_THROW_CHARGE_TICKS) : 0F;
        if (state.holding != state.lastSyncedHolding || Math.abs(state.throwCharge - state.lastSyncedCharge) > 0.05F) {
            state.lastSyncedHolding = state.holding;
            state.lastSyncedCharge = state.throwCharge;
            GammaCombat.syncHoldingState(player, state.holding, state.throwCharge);
        }

        // 同步被举起的生物到玩家高举的双拳位置。
        if (state.heldMob != null && state.heldMob.isAlive() && !state.heldMob.isRemoved()) {
            Vec3 look = player.getLookAngle();
            double hLen = Math.hypot(look.x, look.z);
            double fx = hLen > 0.001 ? look.x / hLen : 0.0;
            double fz = hLen > 0.001 ? look.z / hLen : 0.0;
            state.heldMob.setNoGravity(true);
            state.heldMob.setPos(player.getX() + fx * 0.20, player.getY() + 2.86, player.getZ() + fz * 0.20);
            state.heldMob.setDeltaMovement(Vec3.ZERO);
            state.heldMob.fallDistance = 0F;
            state.heldMob.hurtMarked = true;
        }

        // 按下边缘触发抓取或开始蓄力投掷。
        if (keyDown && !state.prevKeyDown) {
            if (!holding) {
                if (tryGrab(player, state)) {
                    state.justGrabbed = true;
                }
            } else {
                state.throwCharging = true;
                state.throwChargeTicks = 0;
            }
        }

        // 按住期间累加投掷蓄力并展示百分比提示。
        if (keyDown && state.throwCharging && holding) {
            state.throwChargeTicks = Math.min(MAX_THROW_CHARGE_TICKS, state.throwChargeTicks + 1);
            float charge = state.throwChargeTicks / (float) MAX_THROW_CHARGE_TICKS;
            int pct = Math.round(charge * 100);
            String color = pct >= 100 ? "§c" : "§e";
            player.displayClientMessage(Component.literal("§c投掷蓄力 " + color + pct + "%"), true);
            if (player.tickCount % 4 == 0) {
                player.serverLevel().sendParticles(
                    pct >= 100 ? ParticleTypes.CRIT : ParticleTypes.HAPPY_VILLAGER,
                    player.getX(), player.getY() + 2.8, player.getZ(),
                    3, 0.45, 0.25, 0.45, 0.03
                );
            }
        }

        // 松开边缘：若是刚抓起的同一次按键则保持举起；否则朝准星发射出去。
        if (!keyDown && state.prevKeyDown) {
            if (state.justGrabbed) {
                state.justGrabbed = false;
            } else if (state.throwCharging && holding) {
                float charge = state.throwChargeTicks <= 4
                    ? 0F
                    : Mth.clamp((state.throwChargeTicks - 4) / (float) (MAX_THROW_CHARGE_TICKS - 4), 0F, 1.0F);
                performThrow(player, state, charge);
            }
            state.throwCharging = false;
            state.throwChargeTicks = 0;
        }

        state.prevKeyDown = keyDown;
    }

    private static boolean tryGrab(ServerPlayer player, GrabState state) {
        ServerLevel level = player.serverLevel();
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        Vec3 end = eye.add(look.scale(6.0));

        // 1. 优先抓取准星附近的生物（不含旁观者与自己）。
        AABB search = new AABB(eye, end).inflate(1.5);
        List<LivingEntity> mobs = level.getEntitiesOfClass(
            LivingEntity.class,
            search,
            e -> e != player && e.isAlive() && !e.isSpectator()
        );
        LivingEntity best = null;
        double bestDist = Double.POSITIVE_INFINITY;
        for (LivingEntity mob : mobs) {
            Vec3 toMob = mob.getBoundingBox().getCenter().subtract(eye);
            double proj = toMob.dot(look);
            if (proj < 0.0 || proj > 6.5) {
                continue;
            }
            double perp = toMob.subtract(look.scale(proj)).length();
            if (perp <= 1.8 && proj < bestDist) {
                bestDist = proj;
                best = mob;
            }
        }
        if (best != null) {
            state.heldMob = best;
            best.setNoGravity(true);
            level.playSound(null, best.getX(), best.getY(), best.getZ(),
                SoundEvents.PLAYER_ATTACK_STRONG, SoundSource.PLAYERS, 0.7F, 0.65F);
            player.displayClientMessage(Component.literal("§c已抓起目标！再按或长按 1 技能扔出"), true);
            return true;
        }

        // 2. 否则尝试抓起准星瞄准的整棵树或周边方块簇（跳过不可破坏方块与方块实体）。
        BlockHitResult hit = level.clip(new ClipContext(eye, eye.add(look.scale(6.5)),
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK) {
            return false;
        }
        BlockPos origin = hit.getBlockPos();
        BlockState originState = level.getBlockState(origin);
        // 若准星点到草、花等非实体植被，直接向下落到其正下方的实体方块。
        for (int i = 0; i < 3 && isSoftGroundCover(level, origin, originState); i++) {
            origin = origin.below();
            originState = level.getBlockState(origin);
        }
        if (!canGrabBlock(level, origin, originState)) {
            return false;
        }

        List<BlockPos> picked = originState.is(BlockTags.LOGS)
            ? collectTree(level, origin)
            : collectCluster(level, origin);
        if (picked.isEmpty()) {
            return false;
        }

        List<HulkThrownEntity.BlockEntry> entries = new ArrayList<>(picked.size());
        for (BlockPos pos : picked) {
            BlockState bs = level.getBlockState(pos);
            entries.add(new HulkThrownEntity.BlockEntry(
                pos.getX() - origin.getX(),
                pos.getY() - origin.getY(),
                pos.getZ() - origin.getZ(),
                bs
            ));
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }

        HulkThrownEntity thrown = HulkEntities.HULK_THROWN.get().create(level);
        if (thrown == null) {
            return false;
        }
        thrown.setBlocks(entries);
        thrown.setOwner(player);
        thrown.setPos(player.getX(), player.getY() + 2.86, player.getZ());
        level.addFreshEntity(thrown);
        state.heldBlocks = thrown;

        level.playSound(null, origin.getX() + 0.5, origin.getY() + 0.5, origin.getZ() + 0.5,
            SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.55F, 0.85F);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
            origin.getX() + 0.5, origin.getY() + 0.5, origin.getZ() + 0.5,
            10, 0.5, 0.4, 0.5, 0.05);
        player.displayClientMessage(Component.literal("§c已抓起 §e" + entries.size() + " §c个方块！再按或长按 1 技能扔出"), true);
        return true;
    }

    private static boolean isSoftGroundCover(ServerLevel level, BlockPos pos, BlockState state) {
        return !state.isAir()
            && state.getFluidState().isEmpty()
            && !state.is(BlockTags.LEAVES)
            && !state.blocksMotion();
    }

    private static boolean canGrabBlock(ServerLevel level, BlockPos pos, BlockState state) {
        if (state.isAir() || !state.getFluidState().isEmpty() || level.getBlockEntity(pos) != null) {
            return false;
        }
        // 排除草、花等非实体植被（保留树叶供整棵树抓取）。
        if (!state.blocksMotion() && !state.is(BlockTags.LEAVES)) {
            return false;
        }
        float speed = state.getDestroySpeed(level, pos);
        return speed >= 0F && speed < 50.0F;
    }

    private static List<BlockPos> collectTree(ServerLevel level, BlockPos start) {
        List<BlockPos> result = new ArrayList<>();
        Set<BlockPos> visited = new HashSet<>();
        Deque<BlockPos> queue = new ArrayDeque<>();
        queue.add(start);
        visited.add(start);
        int logs = 0;
        int leaves = 0;
        while (!queue.isEmpty() && result.size() < 48) {
            BlockPos pos = queue.poll();
            BlockState st = level.getBlockState(pos);
            if (!canGrabBlock(level, pos, st)) {
                continue;
            }
            boolean isLog = st.is(BlockTags.LOGS);
            boolean isLeaf = st.is(BlockTags.LEAVES);
            if (isLog && logs >= 24) {
                continue;
            }
            if (isLeaf && leaves >= 24) {
                continue;
            }
            if (!isLog && !isLeaf) {
                continue;
            }
            if (isLog) {
                logs++;
            } else {
                leaves++;
            }
            result.add(pos);
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        BlockPos next = pos.offset(dx, dy, dz);
                        if (Math.abs(next.getX() - start.getX()) > 4
                            || Math.abs(next.getZ() - start.getZ()) > 4
                            || Math.abs(next.getY() - start.getY()) > 10) {
                            continue;
                        }
                        if (visited.add(next)) {
                            queue.add(next);
                        }
                    }
                }
            }
        }
        return result;
    }

    private static List<BlockPos> collectCluster(ServerLevel level, BlockPos start) {
        List<BlockPos> result = new ArrayList<>();
        for (int dy = 0; dy <= 2; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (result.size() >= 16) {
                        return result;
                    }
                    BlockPos pos = start.offset(dx, dy, dz);
                    if (canGrabBlock(level, pos, level.getBlockState(pos))) {
                        result.add(pos);
                    }
                }
            }
        }
        return result;
    }

    private static void performThrow(ServerPlayer player, GrabState state, float charge) {
        Vec3 look = player.getLookAngle();
        if (state.heldBlocks != null) {
            state.heldBlocks.launch(look, charge);
            state.heldBlocks = null;
        }
        if (state.heldMob != null) {
            LivingEntity mob = state.heldMob;
            state.heldMob = null;
            mob.setNoGravity(false);
            double speed = Mth.lerp(charge, 1.55F, 3.15F);
            mob.setDeltaMovement(look.x * speed, look.y * speed + 0.25, look.z * speed);
            mob.hurtMarked = true;
            mob.fallDistance = 0F;
            THROWN_MOBS.add(new ThrownMob(mob, player.getUUID(), charge));
        }
        player.serverLevel().playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.9F, 0.62F - 0.12F * charge);
        if (charge >= 0.5F) {
            player.serverLevel().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.45F + 0.3F * charge, 0.72F);
        }
    }

    private static void releaseSilently(ServerPlayer player, GrabState state) {
        if (state.heldMob != null) {
            state.heldMob.setNoGravity(false);
            state.heldMob = null;
        }
        if (state.heldBlocks != null && !state.heldBlocks.isRemoved()) {
            state.heldBlocks.shatter(player.position(), 0F, player);
            state.heldBlocks = null;
        }
        state.throwCharging = false;
        state.throwChargeTicks = 0;
        state.justGrabbed = false;
        state.holding = false;
        state.throwCharge = 0F;
        if (state.lastSyncedHolding) {
            state.lastSyncedHolding = false;
            state.lastSyncedCharge = 0F;
            GammaCombat.syncHoldingState(player, false, 0F);
        }
    }

    private static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || THROWN_MOBS.isEmpty()) {
            return;
        }
        Iterator<ThrownMob> it = THROWN_MOBS.iterator();
        while (it.hasNext()) {
            ThrownMob entry = it.next();
            LivingEntity mob = entry.mob;
            entry.ticks++;
            if (!mob.isAlive() || mob.isRemoved() || entry.ticks > 120 || !(mob.level() instanceof ServerLevel level)) {
                it.remove();
                continue;
            }
            Player thrower = level.getPlayerByUUID(entry.thrower);
            boolean hitGround = entry.ticks > 4 && (mob.onGround() || mob.horizontalCollision || mob.verticalCollision);
            List<LivingEntity> others = level.getEntitiesOfClass(
                LivingEntity.class,
                mob.getBoundingBox().inflate(0.5),
                e -> e.isAlive() && e != mob && e != thrower && !e.isSpectator()
            );
            if (hitGround || !others.isEmpty()) {
                float damage = Mth.lerp(entry.charge, 10.0F, 26.0F);
                if (thrower != null) {
                    mob.hurt(level.damageSources().playerAttack(thrower), damage);
                } else {
                    mob.hurt(level.damageSources().generic(), damage);
                }
                for (LivingEntity other : level.getEntitiesOfClass(
                    LivingEntity.class, mob.getBoundingBox().inflate(2.4),
                    e -> e.isAlive() && e != mob && e != thrower && !e.isSpectator()
                )) {
                    if (thrower != null) {
                        other.hurt(level.damageSources().playerAttack(thrower), damage * 0.75F);
                    }
                    Vec3 push = other.position().subtract(mob.position());
                    double d = Math.hypot(push.x, push.z);
                    double kx = d > 0.001 ? push.x / d : 0.0;
                    double kz = d > 0.001 ? push.z / d : 0.0;
                    other.setDeltaMovement(kx * (0.9 + 0.8 * entry.charge), 0.45, kz * (0.9 + 0.8 * entry.charge));
                    other.hurtMarked = true;
                }
                level.playSound(null, mob.getX(), mob.getY(), mob.getZ(),
                    SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.7F, 0.68F);
                level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,
                    mob.getX(), mob.getY() + 0.2, mob.getZ(), 14, 0.6, 0.25, 0.6, 0.06);
                it.remove();
            }
        }
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GrabState state = STATES.remove(player.getUUID());
            if (state != null) {
                releaseSilently(player, state);
            }
        }
    }

    private static final class GrabState {
        @Nullable
        private LivingEntity heldMob;
        @Nullable
        private HulkThrownEntity heldBlocks;
        private boolean prevKeyDown;
        private boolean justGrabbed;
        private boolean throwCharging;
        private int throwChargeTicks;
        private boolean holding;
        private float throwCharge;
        private boolean lastSyncedHolding;
        private float lastSyncedCharge;
    }

    private static final class ThrownMob {
        private final LivingEntity mob;
        private final UUID thrower;
        private final float charge;
        private int ticks;

        private ThrownMob(LivingEntity mob, UUID thrower, float charge) {
            this.mob = mob;
            this.thrower = thrower;
            this.charge = charge;
        }
    }
}
