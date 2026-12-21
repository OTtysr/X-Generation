package dev.xgeneration.hulk;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 浩克主动四技能（{@code gamma_roar}）：伽马怒吼。
 *
 * <p>仰天咆哮释放绿色伽马辐射波，震退并削弱周围敌人（虚弱/减速），
 * 同时自身进入 10 秒狂怒增益（力量 II、抗性提升 I、速度 I）。
 */
public final class GammaRoar {
    /**
     * 怒吼冷却时间（360 tick = 18.0 秒）。
     */
    private static final int ROAR_COOLDOWN_TICKS = 360;

    /**
     * 怒吼动作总时长（20 tick = 1.0 秒），第 6 tick 爆发冲击波。
     */
    private static final int ROAR_DURATION_TICKS = 20;
    private static final int ROAR_PULSE_TICK = 6;

    /**
     * 狂怒增益持续时长（200 tick = 10.0 秒）。
     */
    private static final int RAGE_DURATION_TICKS = 200;

    /**
     * 怒吼冲击波半径与数值。
     */
    private static final double ROAR_RADIUS = 8.5;
    private static final float ROAR_DAMAGE = 8.0F;
    private static final double ROAR_KNOCKBACK = 1.65;
    private static final double ROAR_VERTICAL_POP = 0.38;

    /**
     * 狂暴增益期间周身微弱深红能量粒子配色。
     */
    private static final DustParticleOptions GAMMA_AURA =
        new DustParticleOptions(new Vector3f(0.92F, 0.16F, 0.12F), 1.15F);

    /**
     * 服务端按玩家 UUID 保存的怒吼与狂怒状态。
     */
    private static final Map<UUID, RoarState> STATES = new ConcurrentHashMap<>();

    private GammaRoar() {
    }

    /**
     * 注册服务端伽马怒吼事件监听。
     */
    public static void register() {
        MinecraftForge.EVENT_BUS.addListener(GammaRoar::onPlayerTick);
        MinecraftForge.EVENT_BUS.addListener(GammaRoar::onPlayerLoggedOut);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) {
            return;
        }
        RoarState state = STATES.computeIfAbsent(player.getUUID(), ignored -> new RoarState());
        if (state.cooldownTicks > 0) {
            state.cooldownTicks--;
        }
        if (state.rageTicks > 0) {
            state.rageTicks--;
            if (GammaCombat.isFullyTransformed(player) && state.rageTicks % 3 == 0) {
                player.serverLevel().sendParticles(
                    GAMMA_AURA,
                    player.getX(), player.getY() + 1.1, player.getZ(),
                    3, 0.48, 0.72, 0.48, 0.02
                );
            }
        }

        boolean transformed = GammaCombat.isFullyTransformed(player);
        boolean keyDown = transformed && SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID)
            && AbilityUtil.isEnabled(player, GammaPower.POWER_ID, "gamma_roar");
        boolean pressed = keyDown && !state.prevKeyDown;
        state.prevKeyDown = keyDown;

        if (!transformed || !player.isAlive() || player.isSpectator()) {
            if (state.roaring) {
                endRoar(player, state);
            }
            return;
        }

        if (pressed && !state.roaring && !player.isPassenger()
            && !GammaSlam.isSlamming(player) && !GammaCharge.isCharging(player)) {
            if (state.cooldownTicks > 0) {
                int remainSec = Math.max(1, (state.cooldownTicks + 19) / 20);
                player.displayClientMessage(Component.literal("§c深红怒吼冷却中 §7(" + remainSec + "s)"), true);
            } else {
                startRoar(player, state);
            }
        }

        if (state.roaring) {
            tickRoar(player, state);
        }
    }

    private static void startRoar(ServerPlayer player, RoarState state) {
        state.roaring = true;
        state.roarTicks = 0;
        state.pulsed = false;
        state.cooldownTicks = ROAR_COOLDOWN_TICKS;
        Vec3 v = player.getDeltaMovement();
        player.setDeltaMovement(v.x * 0.25, v.y, v.z * 0.25);
        player.hurtMarked = true;
        GammaCombat.syncRoaring(player, true);
    }

    private static void tickRoar(ServerPlayer player, RoarState state) {
        state.roarTicks++;
        if (player.onGround()) {
            Vec3 v = player.getDeltaMovement();
            if (Math.hypot(v.x, v.z) > 0.02) {
                player.setDeltaMovement(v.x * 0.35, v.y, v.z * 0.35);
                player.hurtMarked = true;
            }
        }
        if (!state.pulsed && state.roarTicks >= ROAR_PULSE_TICK) {
            state.pulsed = true;
            emitRoarWave(player, state);
        }
        if (state.roarTicks >= ROAR_DURATION_TICKS) {
            endRoar(player, state);
        }
    }

    private static void emitRoarWave(ServerPlayer player, RoarState state) {
        ServerLevel level = player.serverLevel();
        Vec3 center = player.position();

        // 自身获得狂怒增益（力量 II / 抗性 I / 速度 I）。
        state.rageTicks = RAGE_DURATION_TICKS;
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_BOOST, RAGE_DURATION_TICKS, 1, false, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.DAMAGE_RESISTANCE, RAGE_DURATION_TICKS, 0, false, false, true));
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, RAGE_DURATION_TICKS, 0, false, false, true));
        player.displayClientMessage(Component.literal("§c深红怒吼！进入狂暴状态 §7(10s)"), true);

        // 震退并削弱周围敌人。
        AABB area = new AABB(
            center.x - ROAR_RADIUS, center.y - 3.0, center.z - ROAR_RADIUS,
            center.x + ROAR_RADIUS, center.y + 4.5, center.z + ROAR_RADIUS
        );
        List<LivingEntity> targets = level.getEntitiesOfClass(
            LivingEntity.class,
            area,
            e -> e.isAlive() && !e.isSpectator() && e != player
        );
        for (LivingEntity target : targets) {
            Vec3 diff = target.position().subtract(center);
            double dist = Math.hypot(diff.x, diff.z);
            if (dist > ROAR_RADIUS) {
                continue;
            }
            target.hurt(level.damageSources().playerAttack(player), ROAR_DAMAGE);
            target.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 120, 1));
            target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 100, 1));
            double kx = dist > 0.001 ? diff.x / dist : 0.0;
            double kz = dist > 0.001 ? diff.z / dist : 0.0;
            Vec3 tv = target.getDeltaMovement();
            target.setDeltaMovement(
                tv.x * 0.25 + kx * ROAR_KNOCKBACK,
                Math.max(tv.y, ROAR_VERTICAL_POP),
                tv.z * 0.25 + kz * ROAR_KNOCKBACK
            );
            target.hurtMarked = true;
        }

        // 双层咆哮音效与 Photon 荧光辐射波/冲天光束（移除旧原版音爆与尘埃环避免重叠）。
        GammaVfx.broadcast(level, GammaVfx.VFX_GAMMA_ROAR, center.x, center.y + 0.35, center.z, 1.0F);
        level.playSound(
            null, center.x, center.y + 1.2, center.z,
            SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 1.35F, 0.58F
        );
        level.playSound(
            null, center.x, center.y + 1.2, center.z,
            SoundEvents.WARDEN_ROAR, SoundSource.PLAYERS, 0.85F, 0.78F
        );
    }

    private static void endRoar(ServerPlayer player, RoarState state) {
        state.roaring = false;
        state.roarTicks = 0;
        state.pulsed = false;
        GammaCombat.syncRoaring(player, false);
    }

    private static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        STATES.remove(event.getEntity().getUUID());
    }

    private static final class RoarState {
        private boolean prevKeyDown;
        private boolean roaring;
        private int roarTicks;
        private boolean pulsed;
        private int cooldownTicks;
        private int rageTicks;
    }
}
