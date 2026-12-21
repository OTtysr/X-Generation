package dev.xgeneration.hulk;

import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浩克主动二技能（{@code gamma_slam}）：砸地。
 *
 * <p>地面释放时短暂蓄势高举双拳后猛砸脚下引发大范围冲击波；
 * 空中释放时则高速砸向准星指向的位置，落地或撞墙瞬间触发更强的震地冲击波。
 */
public final class GammaSlam {
    /**
     * 砸地动作状态常量，供客户端 {@code GammaBodyClient} 驱动专属动作混合。
     */
    public static final int PHASE_NONE = 0;
    public static final int PHASE_WINDUP = 1;
    public static final int PHASE_DIVING = 2;
    public static final int PHASE_IMPACT = 3;

    /**
     * 砸地冷却时间（40 tick = 2.0 秒）。
     */
    private static final int SLAM_COOLDOWN_TICKS = 40;

    /**
     * 地面起手高举双拳时长（6 tick = 0.3 秒）。
     */
    private static final int WINDUP_TICKS = 6;

    /**
     * 空中俯冲最长持续时长（30 tick = 1.5 秒），防止朝天空释放时无限飞行。
     */
    private static final int MAX_DIVE_TICKS = 30;

    /**
     * 砸地冲击定帧时长（8 tick = 0.4 秒）。
     */
    private static final int IMPACT_TICKS = 8;

    /**
     * 空中砸地落点射线最长检测距离（格）。
     */
    private static final double AERIAL_MAX_RANGE = 32.0;

    /**
     * 空中俯冲速度（格/tick）。
     */
    private static final double DIVE_SPEED = 2.45;

    /**
     * 空中砸地允许的最浅向下视线分量（避免平视或朝天释放变成飞行位移）。
     */
    private static final double MIN_DOWNWARD_LOOK_Y = -0.15;

    /**
     * 服务端按玩家 UUID 保存的砸地运行时状态。
     */
    private static final Map<UUID, SlamState> STATES = new ConcurrentHashMap<>();

    private GammaSlam() {
    }

    /**
     * 注册服务端砸地技能事件监听。
     */
    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(GammaSlam::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaSlam::onPlayerLoggedOut);
    }

    /**
     * 判断玩家是否正处于空中砸地或刚砸地完成的免摔保护窗口内。
     */
    public static boolean hasFallProtection(Player player) {
        SlamState state = STATES.get(player.getUUID());
        return state != null && (state.phase == PHASE_DIVING || state.fallProtectTicks > 0);
    }

    /**
     * 判断玩家是否正处于砸地流程中（供冲撞等技能避免动作冲突）。
     */
    public static boolean isSlamming(Player player) {
        SlamState state = STATES.get(player.getUUID());
        return state != null && state.phase != PHASE_NONE;
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        SlamState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new SlamState());
        if (state.cooldownTicks > 0) {
            state.cooldownTicks--;
        }
        if (state.fallProtectTicks > 0) {
            state.fallProtectTicks--;
        }

        boolean transformed = GammaCombat.isFullyTransformed(player);
        boolean keyDown = transformed && SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID)
            && AbilityUtil.isEnabled(player, GammaPower.POWER_ID, "gamma_slam");
        boolean pressed = keyDown && !state.prevKeyDown;
        state.prevKeyDown = keyDown;

        if (!transformed || !player.isAlive() || player.isSpectator()) {
            if (state.phase != PHASE_NONE) {
                resetPhase(player, state);
            }
            return;
        }

        if (pressed && state.phase == PHASE_NONE && !player.isPassenger() && !player.isInWater()) {
            if (state.cooldownTicks > 0) {
                int remainSec = Math.max(1, (state.cooldownTicks + 19) / 20);
                player.displayClientMessage(Component.literal("§c红坦克砸地冷却中 §7(" + remainSec + "s)"), true);
            } else if (player.onGround()) {
                startGroundSlam(player, state);
            } else {
                startAerialSlam(player, state);
            }
        }

        switch (state.phase) {
            case PHASE_WINDUP -> tickWindup(player, state);
            case PHASE_DIVING -> tickDiving(player, state);
            case PHASE_IMPACT -> tickImpact(player, state);
            default -> {
            }
        }
    }

    private static void startGroundSlam(ServerPlayer player, SlamState state) {
        state.phase = PHASE_WINDUP;
        state.phaseTicks = 0;
        state.cooldownTicks = SLAM_COOLDOWN_TICKS;
        Vec3 v = player.getDeltaMovement();
        player.setDeltaMovement(v.x * 0.25, Math.max(v.y, 0.28), v.z * 0.25);
        player.hurtMarked = true;
        player.serverLevel().playSound(
            null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.IRON_GOLEM_ATTACK, SoundSource.PLAYERS, 0.85F, 0.55F
        );
        GammaCombat.syncSlamState(player, PHASE_WINDUP);
    }

    private static void startAerialSlam(ServerPlayer player, SlamState state) {
        Vec3 eyePos = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        // 仅允许朝脚下斜下方瞄准真实地面/方块表面，禁止平视、朝天或砸天花板。
        if (look.y >= MIN_DOWNWARD_LOOK_Y) {
            player.displayClientMessage(Component.literal("§c空中砸地需要朝地面瞄准"), true);
            return;
        }
        Vec3 rayEnd = eyePos.add(look.scale(AERIAL_MAX_RANGE));
        BlockHitResult hit = player.serverLevel().clip(new ClipContext(
            eyePos, rayEnd, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (hit.getType() != HitResult.Type.BLOCK
            || hit.getDirection() == Direction.DOWN
            || hit.getLocation().y > player.getY() + 0.1) {
            player.displayClientMessage(Component.literal("§c准星范围内没有可砸的地面"), true);
            return;
        }
        if (player.getAbilities().flying) {
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        state.targetPos = hit.getLocation();
        state.hasBlockTarget = true;

        Vec3 delta = state.targetPos.subtract(player.position());
        if (delta.lengthSqr() < 0.04) {
            executeSlam(player, 0.2F, true);
            enterImpact(player, state);
            return;
        }
        state.diveStart = player.position();
        state.diveDir = delta.normalize();
        state.phase = PHASE_DIVING;
        state.phaseTicks = 0;
        state.cooldownTicks = SLAM_COOLDOWN_TICKS;
        state.fallProtectTicks = MAX_DIVE_TICKS + 15;
        player.fallDistance = 0F;
        player.setDeltaMovement(state.diveDir.scale(DIVE_SPEED));
        player.hurtMarked = true;
        player.serverLevel().playSound(
            null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 0.9F, 0.55F
        );
        GammaCombat.syncSlamState(player, PHASE_DIVING);
    }

    private static void tickWindup(ServerPlayer player, SlamState state) {
        state.phaseTicks++;
        if (state.phaseTicks >= WINDUP_TICKS) {
            executeSlam(player, 0F, false);
            enterImpact(player, state);
        }
    }

    private static void tickDiving(ServerPlayer player, SlamState state) {
        state.phaseTicks++;
        player.fallDistance = 0F;

        ServerLevel level = player.serverLevel();
        level.sendParticles(
            ParticleTypes.CAMPFIRE_COSY_SMOKE,
            player.getX(), player.getY() + 1.0, player.getZ(),
            3, 0.3, 0.3, 0.3, 0.02
        );

        if (player.isInWater() || state.phaseTicks >= MAX_DIVE_TICKS) {
            // 入水或超时未触地时仅中止俯冲，不在半空凭空触发砸地冲击波。
            state.fallProtectTicks = 10;
            resetPhase(player, state);
            return;
        }

        boolean nearTarget = state.hasBlockTarget && player.position().distanceToSqr(state.targetPos) <= 2.56;
        boolean impacted = player.onGround()
            || player.horizontalCollision
            || player.verticalCollision
            || nearTarget;

        if (impacted) {
            Vec3 current = player.getDeltaMovement();
            player.setDeltaMovement(current.x * 0.2, Math.min(0.0, current.y * 0.15), current.z * 0.2);
            player.hurtMarked = true;
            player.fallDistance = 0F;
            state.fallProtectTicks = 15;
            double distance = state.diveStart == null ? 0.0 : player.position().distanceTo(state.diveStart);
            float bonus = Mth.clamp((float) (distance / 16.0), 0F, 1.0F);
            executeSlam(player, bonus, true);
            enterImpact(player, state);
            return;
        }

        // 持续沿瞄准方向推进，抵消重力下坠，确保空中砸地精准飞向准星所指位置。
        player.setDeltaMovement(state.diveDir.scale(DIVE_SPEED));
        player.hurtMarked = true;
    }

    private static void tickImpact(ServerPlayer player, SlamState state) {
        state.phaseTicks++;
        if (state.phaseTicks >= IMPACT_TICKS) {
            resetPhase(player, state);
        }
    }

    private static void enterImpact(ServerPlayer player, SlamState state) {
        state.phase = PHASE_IMPACT;
        state.phaseTicks = 0;
        GammaCombat.syncSlamState(player, PHASE_IMPACT);
    }

    private static void resetPhase(ServerPlayer player, SlamState state) {
        state.phase = PHASE_NONE;
        state.phaseTicks = 0;
        state.hasBlockTarget = false;
        state.targetPos = null;
        state.diveDir = null;
        state.diveStart = null;
        GammaCombat.syncSlamState(player, PHASE_NONE);
    }

    private static void executeSlam(ServerPlayer player, float bonus, boolean aerial) {
        ServerLevel level = player.serverLevel();
        Vec3 center = player.position();
        double radius = aerial ? Mth.lerp(bonus, 6.5F, 9.5F) : 6.0;
        float damage = aerial ? Mth.lerp(bonus, 20.0F, 34.0F) : 18.0F;
        double knockback = aerial ? Mth.lerp(bonus, 1.5F, 2.6F) : 1.35;
        double verticalPop = aerial ? Mth.lerp(bonus, 0.70F, 1.05F) : 0.65;

        AABB area = new AABB(
            center.x - radius, center.y - 3.0, center.z - radius,
            center.x + radius, center.y + 4.0, center.z + radius
        );
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            area,
            e -> e.isAlive() && !e.isSpectator() && e != player
        );
        for (LivingEntity target : targets) {
            Vec3 diff = target.position().subtract(center);
            double dist = Math.hypot(diff.x, diff.z);
            if (dist > radius) {
                continue;
            }
            float falloff = 1.0F - (float) (dist / (radius * 1.6));
            float dealt = Math.max(damage * 0.5F, damage * falloff);
            target.hurt(level.damageSources().playerAttack(player), dealt);

            double kx = dist > 0.001 ? diff.x / dist : 0.0;
            double kz = dist > 0.001 ? diff.z / dist : 0.0;
            Vec3 tv = target.getDeltaMovement();
            target.setDeltaMovement(
                tv.x * 0.25 + kx * knockback,
                Math.max(tv.y, verticalPop),
                tv.z * 0.25 + kz * knockback
            );
            target.hurtMarked = true;
        }

        // 震地音效与 Photon 泛光冲击波（不破坏地形方块，移除旧原版烟尘/爆炸粒子避免重叠）。
        float vfxScale = aerial ? Mth.lerp(bonus, 1.20F, 1.65F) : 1.0F;
        GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_SLAM, center.x, center.y + 0.15, center.z, vfxScale);
        level.playSound(
            null, center.x, center.y, center.z,
            SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS,
            aerial ? 1.15F + 0.35F * bonus : 1.0F, 0.52F
        );
        level.playSound(
            null, center.x, center.y, center.z,
            SoundEvents.ANVIL_LAND, SoundSource.PLAYERS,
            0.55F, 0.45F
        );
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }

    private static final class SlamState {
        private boolean prevKeyDown;
        private int phase;
        private int phaseTicks;
        private int cooldownTicks;
        private int fallProtectTicks;
        private boolean hasBlockTarget;
        private Vec3 targetPos;
        private Vec3 diveDir;
        private Vec3 diveStart;
    }
}
