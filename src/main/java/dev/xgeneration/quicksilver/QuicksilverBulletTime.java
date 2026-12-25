package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Skill 3 REAL Bullet Time (multiplayer-safe, gear-scaled, visibility-tiered):
 * - Non-player LivingEntities undergo true fractional tick-rate dilation via cancelable LivingTickEvent
 *   (slowing AI, attacks, head-turning, animation, falling, and fire — not just walking speed!).
 * - Projectiles crawl through mid-air with velocity & gravity dilation.
 * - Other Players (multiplayer) receive dynamic movement + attack-speed + airborne fall dilation + cinematic view.
 * - Visible targets (in frustum & unobstructed) get full gear-scaled dilation; occluded (behind walls/caves)
 *   or off-screen targets get mild dilation (mirroring MC visibility culling).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverBulletTime {
    public static final double RADIUS = 28.0;
    private static final double CLOSE_AWARE_RADIUS = 4.0;
    private static final double FOV_COS_THRESHOLD = 0.35; // ~140-degree forward cone
    private static final double OCCLUDED_SLOW_RATIO = 0.25;

    private static final class Sfx {
        static final SoundEvent BT_ON = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.bullet_time_on"));
        static final SoundEvent BT_OFF = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.bullet_time_off"));
    }
    private static final UUID BT_SLOW_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7713");
    private static final UUID BT_ATK_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7714");

    private static final Map<UUID, Double> ENTITY_TIME_SCALE = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> TICK_ACCUM = new HashMap<>();
    private static final Set<UUID> SLOWED_PLAYERS = new HashSet<>();
    private static final Set<UUID> ACTIVE_CASTERS = new HashSet<>();
    private static final Set<UUID> SYNCED_CLIENTS = new HashSet<>();

    private QuicksilverBulletTime() {}

    /** Full time-scale for visible targets inside Bullet Time, scaled by gear tier (1..6). */
    public static double visibleTimeScale(int gearTier) {
        return switch (Mth.clamp(gearTier, 1, 6)) {
            case 1 -> 0.55;
            case 2 -> 0.40;
            case 3 -> 0.26;
            case 4 -> 0.16;
            case 5 -> 0.09;
            default -> 0.04;
        };
    }

    /** Mild time-scale for occluded (behind walls/caves) or off-screen targets inside the domain. */
    public static double occludedTimeScale(int gearTier) {
        double vis = visibleTimeScale(gearTier);
        return 1.0 - (1.0 - vis) * OCCLUDED_SLOW_RATIO;
    }

    /** True fractional time-dilation: cancels non-player living ticks between fractional time steps! */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onLivingTick(LivingEvent.LivingTickEvent e) {
        LivingEntity living = e.getEntity();
        if (living.level().isClientSide || living instanceof Player) return;
        Double scale = ENTITY_TIME_SCALE.get(living.getUUID());
        if (scale == null || scale >= 0.99) return;

        double acc = TICK_ACCUM.getOrDefault(living.getUUID(), 0.0) + scale;
        if (acc < 1.0) {
            TICK_ACCUM.put(living.getUUID(), acc);
            // Suspend entity motion & pose cleanly between dilated ticks
            living.xo = living.getX();
            living.yo = living.getY();
            living.zo = living.getZ();
            living.yRotO = living.getYRot();
            living.xRotO = living.getXRot();
            living.yHeadRotO = living.yHeadRot;
            living.yBodyRotO = living.yBodyRot;
            e.setCanceled(true);
        } else {
            TICK_ACCUM.put(living.getUUID(), acc - 1.0);
        }
    }

    private static boolean isSeenByCaster(ServerPlayer caster, Entity target) {
        Vec3 eye = caster.getEyePosition();
        Vec3 center = target.getBoundingBox().getCenter();
        Vec3 to = center.subtract(eye);
        double dist = to.length();
        if (dist > RADIUS) return false;
        if (dist > CLOSE_AWARE_RADIUS) {
            Vec3 dir = to.scale(1.0 / dist);
            if (dir.dot(caster.getLookAngle().normalize()) < FOV_COS_THRESHOLD) return false;
        }
        var lvl = caster.level();
        if (lvl.clip(new ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).getType() == HitResult.Type.MISS) {
            return true;
        }
        return lvl.clip(new ClipContext(eye, target.getEyePosition(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).getType() == HitResult.Type.MISS;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        MinecraftServer server = e.getServer();
        if (server == null) return;

        Map<ServerLevel, List<ServerPlayer>> castersByLevel = new HashMap<>();
        Set<UUID> nowCasters = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isAlive() && !p.isSpectator() && Quicksilver.bulletTimeActive(p)) {
                castersByLevel.computeIfAbsent(p.serverLevel(), k -> new ArrayList<>()).add(p);
                nowCasters.add(p.getUUID());
                if (!ACTIVE_CASTERS.contains(p.getUUID())) {
                    p.serverLevel().playSound(null, p.blockPosition(), Sfx.BT_ON, SoundSource.PLAYERS, 0.70f, 1.0f);
                }
            } else if (ACTIVE_CASTERS.contains(p.getUUID())) {
                p.serverLevel().playSound(null, p.blockPosition(), Sfx.BT_OFF, SoundSource.PLAYERS, 0.55f, 1.0f);
            }
        }
        ACTIVE_CASTERS.clear();
        ACTIVE_CASTERS.addAll(nowCasters);

        Map<UUID, Double> nextScales = new HashMap<>();
        Set<UUID> slowedPlayersThisTick = new HashSet<>();
        Set<UUID> syncedThisTick = new HashSet<>();

        for (var entry : castersByLevel.entrySet()) {
            ServerLevel lvl = entry.getKey();
            List<ServerPlayer> casters = entry.getValue();

            Map<Entity, double[]> affected = new HashMap<>(); // [minScale, maxCinematic]
            for (ServerPlayer caster : casters) {
                int tier = Quicksilver.gear(caster).tier;
                float casterCine = (float) Mth.clamp(0.45 + (1.0 - visibleTimeScale(tier)) * 0.55, 0.45, 1.0);
                QuicksilverNet.sendBulletTime(caster, casterCine, 1.0f, (float) RADIUS, true);
                syncedThisTick.add(caster.getUUID());

                // Visible silver domain perimeter ring on the ground
                if (caster.tickCount % 2 == 0) {
                    double baseA = caster.tickCount * 0.08;
                    for (int i = 0; i < 12; i++) {
                        double a = baseA + i * (Math.PI / 6.0);
                        lvl.sendParticles(caster, ParticleTypes.END_ROD, false,
                                caster.getX() + Math.cos(a) * RADIUS, caster.getY() + 0.5,
                                caster.getZ() + Math.sin(a) * RADIUS, 1, 0.05, 0.25, 0.05, 0.0);
                    }
                }

                AABB box = caster.getBoundingBox().inflate(RADIUS);
                for (Entity ent : lvl.getEntities(caster, box, target -> target.isAlive() && !target.isSpectator())) {
                    if (nowCasters.contains(ent.getUUID())) continue;
                    if (ent.position().distanceToSqr(caster.position()) > RADIUS * RADIUS) continue;

                    boolean seen = isSeenByCaster(caster, ent);
                    double scale = seen ? visibleTimeScale(tier) : occludedTimeScale(tier);
                    double cine = seen ? casterCine * 0.90 : 0.25;
                    double[] cur = affected.get(ent);
                    if (cur == null) {
                        affected.put(ent, new double[]{scale, cine});
                    } else {
                        cur[0] = Math.min(cur[0], scale);
                        cur[1] = Math.max(cur[1], cine);
                    }
                }
            }

            for (var ae : affected.entrySet()) {
                Entity ent = ae.getKey();
                double scale = ae.getValue()[0];
                float cine = (float) ae.getValue()[1];

                if (ent instanceof Projectile proj) {
                    Vec3 v = proj.getDeltaMovement();
                    double factor = Mth.lerp(0.65, 1.0, scale);
                    double antiGrav = !proj.isNoGravity() ? (1.0 - scale) * 0.045 : 0.0;
                    proj.setDeltaMovement(v.x * factor, v.y * factor + antiGrav, v.z * factor);
                    proj.hurtMarked = true;
                } else if (ent instanceof ServerPlayer targetPlayer) {
                    applyPlayerSlow(targetPlayer, scale);
                    slowedPlayersThisTick.add(targetPlayer.getUUID());
                    if (!targetPlayer.onGround()) {
                        Vec3 v = targetPlayer.getDeltaMovement();
                        double damp = Mth.lerp(0.55, 1.0, scale);
                        targetPlayer.setDeltaMovement(v.x * damp, v.y * damp, v.z * damp);
                        targetPlayer.hurtMarked = true;
                    }
                    QuicksilverNet.sendBulletTime(targetPlayer, cine, (float) scale, (float) RADIUS, false);
                    syncedThisTick.add(targetPlayer.getUUID());
                } else if (ent instanceof LivingEntity) {
                    nextScales.put(ent.getUUID(), scale);
                }
            }
        }

        ENTITY_TIME_SCALE.clear();
        ENTITY_TIME_SCALE.putAll(nextScales);
        TICK_ACCUM.keySet().retainAll(nextScales.keySet());

        if (!SLOWED_PLAYERS.isEmpty()) {
            SLOWED_PLAYERS.removeIf(uuid -> {
                if (slowedPlayersThisTick.contains(uuid)) return false;
                ServerPlayer p = server.getPlayerList().getPlayer(uuid);
                if (p != null) removePlayerSlow(p);
                return true;
            });
        }
        SLOWED_PLAYERS.addAll(slowedPlayersThisTick);

        if (!SYNCED_CLIENTS.isEmpty()) {
            SYNCED_CLIENTS.removeIf(uuid -> {
                if (syncedThisTick.contains(uuid)) return false;
                ServerPlayer p = server.getPlayerList().getPlayer(uuid);
                if (p != null) QuicksilverNet.sendBulletTime(p, 0f, 1.0f, 0f, false);
                return true;
            });
        }
        SYNCED_CLIENTS.addAll(syncedThisTick);
    }

    private static void applyPlayerSlow(ServerPlayer p, double scale) {
        double amount = Mth.clamp(scale - 1.0, -0.96, 0.0);
        setMod(p.getAttribute(Attributes.MOVEMENT_SPEED), BT_SLOW_UUID, "quicksilver.bt_move", amount);
        setMod(p.getAttribute(Attributes.ATTACK_SPEED), BT_ATK_UUID, "quicksilver.bt_atk", amount * 0.85);
    }

    private static void setMod(AttributeInstance attr, UUID uuid, String name, double amount) {
        if (attr == null) return;
        AttributeModifier cur = attr.getModifier(uuid);
        if (cur != null && Math.abs(cur.getAmount() - amount) < 1e-4) return;
        attr.removeModifier(uuid);
        attr.addTransientModifier(new AttributeModifier(uuid, name, amount, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    private static void removePlayerSlow(ServerPlayer p) {
        AttributeInstance m = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (m != null) m.removeModifier(BT_SLOW_UUID);
        AttributeInstance a = p.getAttribute(Attributes.ATTACK_SPEED);
        if (a != null) a.removeModifier(BT_ATK_UUID);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) removePlayerSlow(p);
        UUID id = e.getEntity().getUUID();
        SLOWED_PLAYERS.remove(id);
        ACTIVE_CASTERS.remove(id);
        SYNCED_CLIENTS.remove(id);
    }
}
