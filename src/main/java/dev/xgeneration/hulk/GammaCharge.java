package dev.xgeneration.hulk;

import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浩克主动三技能（{@code gamma_charge}）：浩克冲撞。
 *
 * <p>向前高速猛冲，撞飞沿途所有生物并造成重击伤害；遇到一格高台阶自动跨越，
 * 撞上高墙则触发小范围肩撞震波收尾（不破坏地形方块）。
 */
public final class GammaCharge {
    /**
     * 冲撞冷却时间（60 tick = 3.0 秒）。
     */
    private static final int CHARGE_COOLDOWN_TICKS = 60;

    /**
     * 单次冲撞持续时长（14 tick = 0.7 秒）。
     */
    private static final int CHARGE_DURATION_TICKS = 14;

    /**
     * 冲撞水平速度（格/tick）。
     */
    private static final double CHARGE_SPEED = 1.35;

    /**
     * 冲撞撞击伤害与击飞参数。
     */
    private static final float HIT_DAMAGE = 16.0F;
    private static final double HIT_KNOCKBACK = 1.95;
    private static final double HIT_VERTICAL_POP = 0.55;

    /**
     * 撞墙震波参数。
     */
    private static final double WALL_SLAM_RADIUS = 4.5;
    private static final float WALL_SLAM_DAMAGE = 10.0F;

    /**
     * 服务端按玩家 UUID 保存的冲撞运行时状态。
     */
    private static final Map<UUID, ChargeState> STATES = new ConcurrentHashMap<>();

    private GammaCharge() {
    }

    /**
     * 注册服务端浩克冲撞事件监听。
     */
    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(GammaCharge::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaCharge::onPlayerLoggedOut);
    }

    /**
     * 判断玩家是否正处于冲撞或冲撞结束后的短时免摔保护窗口内。
     */
    public static boolean hasFallProtection(Player player) {
        ChargeState state = STATES.get(player.getUUID());
        return state != null && (state.rushing || state.fallProtectTicks > 0);
    }

    /**
     * 判断玩家是否正在冲撞中（供砸地等技能避免状态冲突）。
     */
    public static boolean isCharging(Player player) {
        ChargeState state = STATES.get(player.getUUID());
        return state != null && state.rushing;
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        ChargeState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new ChargeState());
        if (state.cooldownTicks > 0) {
            state.cooldownTicks--;
        }
        if (state.fallProtectTicks > 0) {
            state.fallProtectTicks--;
        }

        boolean transformed = GammaCombat.isFullyTransformed(player);
        boolean keyDown = transformed && SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID)
            && AbilityUtil.isEnabled(player, GammaPower.POWER_ID, "gamma_charge");
        boolean pressed = keyDown && !state.prevKeyDown;
        state.prevKeyDown = keyDown;

        if (!transformed || !player.isAlive() || player.isSpectator()) {
            if (state.rushing) {
                endCharge(player, state, false);
            }
            return;
        }

        if (pressed && !state.rushing && !player.isPassenger() && !player.isInWater() && !GammaSlam.isSlamming(player)) {
            if (state.cooldownTicks > 0) {
                int remainSec = Math.max(1, (state.cooldownTicks + 19) / 20);
                player.displayClientMessage(Component.literal("§c红坦克冲撞冷却中 §7(" + remainSec + "s)"), true);
            } else {
                startCharge(player, state);
            }
        }

        if (state.rushing) {
            tickCharge(player, state);
        }
    }

    private static void startCharge(ServerPlayer player, ChargeState state) {
        Vec3 look = player.getLookAngle();
        double hLen = Math.hypot(look.x, look.z);
        if (hLen < 0.001) {
            float yawRad = player.getYRot() * Mth.DEG_TO_RAD;
            state.dirX = -Math.sin(yawRad);
            state.dirZ = Math.cos(yawRad);
        } else {
            state.dirX = look.x / hLen;
            state.dirZ = look.z / hLen;
        }
        state.rushing = true;
        state.rushTicks = 0;
        state.cooldownTicks = CHARGE_COOLDOWN_TICKS;
        state.fallProtectTicks = CHARGE_DURATION_TICKS + 12;
        state.hitIds.clear();

        if (player.getAbilities().flying) {
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        player.fallDistance = 0F;
        player.setDeltaMovement(state.dirX * CHARGE_SPEED, Math.max(player.getDeltaMovement().y, 0.08), state.dirZ * CHARGE_SPEED);
        player.hurtMarked = true;

        ServerLevel level = player.serverLevel();
        level.playSound(
            null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 0.70F, 0.68F
        );
        GammaCombat.syncChargeRush(player, true);
    }

    private static void tickCharge(ServerPlayer player, ChargeState state) {
        if (player.isInWater() || player.isPassenger() || GammaSlam.isSlamming(player)) {
            endCharge(player, state, false);
            return;
        }
        state.rushTicks++;
        player.fallDistance = 0F;

        // 允许小幅度转向，既保持重型直线冲锋感又方便微调避开障碍。
        Vec3 look = player.getLookAngle();
        double hLen = Math.hypot(look.x, look.z);
        if (hLen > 0.001) {
            double lx = look.x / hLen;
            double lz = look.z / hLen;
            double nx = state.dirX * 0.86 + lx * 0.14;
            double nz = state.dirZ * 0.86 + lz * 0.14;
            double nLen = Math.hypot(nx, nz);
            if (nLen > 0.001) {
                state.dirX = nx / nLen;
                state.dirZ = nz / nLen;
            }
        }

        // 碰撞检测：一格台阶自动跨越；两格及以上实墙触发肩撞震波收尾。
        double vy = player.getDeltaMovement().y;
        if (player.horizontalCollision) {
            if (canStepUp(player, state.dirX, state.dirZ)) {
                vy = 0.44;
            } else {
                triggerWallSlam(player, state);
                endCharge(player, state, true);
                return;
            }
        } else if (player.onGround()) {
            vy = Math.min(vy, 0.05);
        }

        // 撞飞沿途所有生物（每个生物在单次冲撞中仅结算一次伤害）。
        sweepEntities(player, state);

        // 脚底扬尘与冲锋拖尾粒子。
        ServerLevel level = player.serverLevel();
        BlockPos below = BlockPos.containing(player.getX(), player.getY() - 0.35, player.getZ());
        BlockState ground = level.getBlockState(below);
        if (!ground.isAir()) {
            BlockParticleOption dust = new BlockParticleOption(ParticleTypes.BLOCK, ground);
            level.sendParticles(dust, player.getX(), player.getY() + 0.2, player.getZ(), 4, 0.4, 0.15, 0.4, 0.08);
        }
        level.sendParticles(
            ParticleTypes.CAMPFIRE_COSY_SMOKE,
            player.getX() - state.dirX * 0.6, player.getY() + 0.8, player.getZ() - state.dirZ * 0.6,
            2, 0.28, 0.35, 0.28, 0.02
        );

        if (state.rushTicks >= CHARGE_DURATION_TICKS) {
            endCharge(player, state, false);
            return;
        }
        player.setDeltaMovement(state.dirX * CHARGE_SPEED, vy, state.dirZ * CHARGE_SPEED);
        player.hurtMarked = true;
    }

    private static boolean canStepUp(ServerPlayer player, double dirX, double dirZ) {
        ServerLevel level = player.serverLevel();
        BlockPos ahead = BlockPos.containing(player.getX() + dirX * 1.15, player.getY(), player.getZ() + dirZ * 1.15);
        boolean blockOneHigh = !level.getBlockState(ahead).getCollisionShape(level, ahead).isEmpty();
        boolean clearAbove1 = level.getBlockState(ahead.above()).getCollisionShape(level, ahead.above()).isEmpty();
        boolean clearAbove2 = level.getBlockState(ahead.above(2)).getCollisionShape(level, ahead.above(2)).isEmpty();
        return blockOneHigh && clearAbove1 && clearAbove2;
    }

    private static void sweepEntities(ServerPlayer player, ChargeState state) {
        ServerLevel level = player.serverLevel();
        AABB sweep = player.getBoundingBox().inflate(1.15, 0.35, 1.15);
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            sweep,
            e -> e.isAlive() && !e.isSpectator() && e != player && !state.hitIds.contains(e.getId())
        );
        for (LivingEntity target : targets) {
            state.hitIds.add(target.getId());
            target.hurt(level.damageSources().playerAttack(player), HIT_DAMAGE);
            Vec3 tv = target.getDeltaMovement();
            target.setDeltaMovement(
                tv.x * 0.2 + state.dirX * HIT_KNOCKBACK,
                Math.max(tv.y, HIT_VERTICAL_POP),
                tv.z * 0.2 + state.dirZ * HIT_KNOCKBACK
            );
            target.hurtMarked = true;

            level.playSound(
                null, target.getX(), target.getY(), target.getZ(),
                SoundEvents.IRON_GOLEM_ATTACK, SoundSource.PLAYERS, 1.0F, 0.58F
            );
            GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_CHARGE_HIT,
                target.getX(), target.getY() + target.getBbHeight() * 0.5, target.getZ(), 0.95F);
        }
    }

    private static void triggerWallSlam(ServerPlayer player, ChargeState state) {
        ServerLevel level = player.serverLevel();
        Vec3 impact = new Vec3(player.getX() + state.dirX * 0.9, player.getY() + 1.0, player.getZ() + state.dirZ * 0.9);
        AABB area = new AABB(
            impact.x - WALL_SLAM_RADIUS, impact.y - 2.5, impact.z - WALL_SLAM_RADIUS,
            impact.x + WALL_SLAM_RADIUS, impact.y + 3.0, impact.z + WALL_SLAM_RADIUS
        );
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            area,
            e -> e.isAlive() && !e.isSpectator() && e != player
        );
        for (LivingEntity target : targets) {
            Vec3 diff = target.position().subtract(impact);
            double dist = Math.hypot(diff.x, diff.z);
            if (dist > WALL_SLAM_RADIUS) {
                continue;
            }
            target.hurt(level.damageSources().playerAttack(player), WALL_SLAM_DAMAGE);
            double kx = dist > 0.001 ? diff.x / dist : state.dirX;
            double kz = dist > 0.001 ? diff.z / dist : state.dirZ;
            Vec3 tv = target.getDeltaMovement();
            target.setDeltaMovement(tv.x * 0.25 + kx * 1.2, Math.max(tv.y, 0.55), tv.z * 0.25 + kz * 1.2);
            target.hurtMarked = true;
        }
        GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_CHARGE_HIT, impact.x, impact.y, impact.z, 1.35F);
        level.playSound(
            null, impact.x, impact.y, impact.z,
            SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.95F, 0.58F
        );
        level.playSound(
            null, impact.x, impact.y, impact.z,
            SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.50F, 0.50F
        );
    }

    private static void endCharge(ServerPlayer player, ChargeState state, boolean wallHit) {
        state.rushing = false;
        state.rushTicks = 0;
        state.hitIds.clear();
        Vec3 v = player.getDeltaMovement();
        if (wallHit) {
            player.setDeltaMovement(-state.dirX * 0.25, Math.min(v.y, 0.12), -state.dirZ * 0.25);
        } else {
            player.setDeltaMovement(v.x * 0.42, v.y, v.z * 0.42);
        }
        player.hurtMarked = true;
        state.fallProtectTicks = Math.max(state.fallProtectTicks, 10);
        GammaCombat.syncChargeRush(player, false);
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }

    private static final class ChargeState {
        private boolean prevKeyDown;
        private boolean rushing;
        private int rushTicks;
        private int cooldownTicks;
        private int fallProtectTicks;
        private double dirX;
        private double dirZ;
        private final Set<Integer> hitIds = new HashSet<>();
    }
}
