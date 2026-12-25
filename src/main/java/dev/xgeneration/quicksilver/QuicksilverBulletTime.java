package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Skill 3 Bullet Time (multiplayer-safe, gear-scaled, visibility-tiered):
 * - Creates a large circular domain (28-block radius) around each active Quicksilver caster.
 * - Slowdown scales dynamically with the caster's current Speedforce gear (1..6).
 * - Visible (in-frustum & unobstructed) entities receive full slowdown; occluded (behind walls/caves)
 *   or off-screen/behind-the-back entities receive mild slowdown (mirroring MC visibility culling).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverBulletTime {
    public static final double RADIUS = 28.0;
    private static final double CLOSE_AWARE_RADIUS = 4.0;
    private static final double FOV_COS_THRESHOLD = 0.35; // ~140-degree forward cone
    private static final double OCCLUDED_SLOW_RATIO = 0.25;

    private static final UUID BT_SLOW_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7713");
    private static final Set<UUID> SLOWED_LIVING = new HashSet<>();
    private static final Set<UUID> SYNCED_CLIENTS = new HashSet<>();

    private QuicksilverBulletTime() {}

    /** Full slowdown multiplier for visible targets inside Bullet Time, scaled by gear tier (1..6). */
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

    /** Mild slowdown multiplier for occluded (walled-off/cave) or off-screen targets inside the domain. */
    public static double occludedTimeScale(int gearTier) {
        double vis = visibleTimeScale(gearTier);
        return 1.0 - (1.0 - vis) * OCCLUDED_SLOW_RATIO;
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
        // Wall / cave occlusion check
        var lvl = caster.level();
        if (lvl.clip(new ClipContext(eye, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).getType() == HitResult.Type.MISS) {
            return true;
        }
        Vec3 tEye = target.getEyePosition();
        return lvl.clip(new ClipContext(eye, tEye, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster)).getType() == HitResult.Type.MISS;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        MinecraftServer server = e.getServer();
        if (server == null) return;

        Map<ServerLevel, List<ServerPlayer>> castersByLevel = new HashMap<>();
        Set<UUID> activeCasters = new HashSet<>();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) {
            if (p.isAlive() && !p.isSpectator() && Quicksilver.bulletTimeActive(p)) {
                castersByLevel.computeIfAbsent(p.serverLevel(), k -> new ArrayList<>()).add(p);
                activeCasters.add(p.getUUID());
            }
        }

        Set<UUID> slowedThisTick = new HashSet<>();
        Set<UUID> syncedThisTick = new HashSet<>();

        for (var entry : castersByLevel.entrySet()) {
            ServerLevel lvl = entry.getKey();
            List<ServerPlayer> casters = entry.getValue();

            // Best (strongest) time-scale per affected entity across all casters in this dimension
            Map<Entity, double[]> affected = new HashMap<>(); // [minScale, maxCinematic]
            for (ServerPlayer caster : casters) {
                int tier = Quicksilver.gear(caster).tier;
                float casterCine = (float) Mth.clamp(0.45 + (1.0 - visibleTimeScale(tier)) * 0.55, 0.45, 1.0);
                QuicksilverNet.sendBulletTime(caster, casterCine, 1.0f, (float) RADIUS, true);
                syncedThisTick.add(caster.getUUID());

                // Subtle silver perimeter particles around domain edge
                if (caster.tickCount % 3 == 0) {
                    double baseA = caster.tickCount * 0.14;
                    for (int i = 0; i < 6; i++) {
                        double a = baseA + i * (Math.PI / 3.0);
                        lvl.sendParticles(caster, ParticleTypes.ELECTRIC_SPARK, false,
                                caster.getX() + Math.cos(a) * RADIUS, caster.getY() + 0.8,
                                caster.getZ() + Math.sin(a) * RADIUS, 1, 0.1, 0.3, 0.1, 0.0);
                    }
                }

                AABB box = caster.getBoundingBox().inflate(RADIUS);
                for (Entity ent : lvl.getEntities(caster, box, target -> target.isAlive() && !target.isSpectator())) {
                    if (activeCasters.contains(ent.getUUID())) continue; // another active Bullet Time caster stays fast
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

            // Apply dynamic slowdown to all affected mobs, players, and projectiles
            for (var ae : affected.entrySet()) {
                Entity ent = ae.getKey();
                double scale = ae.getValue()[0];
                float cine = (float) ae.getValue()[1];

                if (ent instanceof Projectile proj) {
                    Vec3 v = proj.getDeltaMovement();
                    double factor = Mth.lerp(0.35, 1.0, scale);
                    proj.setDeltaMovement(v.scale(factor));
                    proj.hurtMarked = true;
                } else if (ent instanceof LivingEntity living) {
                    applySlowModifier(living, scale);
                    slowedThisTick.add(living.getUUID());
                    if (!(living instanceof ServerPlayer)) {
                        Vec3 v = living.getDeltaMovement();
                        double damp = Mth.lerp(0.55, 1.0, scale);
                        living.setDeltaMovement(v.x * damp, v.y > 0 ? v.y * damp : Math.max(v.y, -0.08 - 0.35 * scale), v.z * damp);
                        living.hurtMarked = true;
                    } else {
                        ServerPlayer targetPlayer = (ServerPlayer) living;
                        QuicksilverNet.sendBulletTime(targetPlayer, cine, (float) scale, (float) RADIUS, false);
                        syncedThisTick.add(targetPlayer.getUUID());
                    }
                }
            }
        }

        // Clean up entities that left all Bullet Time domains
        if (!SLOWED_LIVING.isEmpty()) {
            SLOWED_LIVING.removeIf(uuid -> {
                if (slowedThisTick.contains(uuid)) return false;
                for (ServerLevel lvl : server.getAllLevels()) {
                    Entity ent = lvl.getEntity(uuid);
                    if (ent instanceof LivingEntity living) removeSlowModifier(living);
                }
                return true;
            });
        }
        SLOWED_LIVING.addAll(slowedThisTick);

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

    private static void applySlowModifier(LivingEntity living, double scale) {
        AttributeInstance speed = living.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        double amount = Mth.clamp(scale - 1.0, -0.96, 0.0);
        AttributeModifier cur = speed.getModifier(BT_SLOW_UUID);
        if (cur != null && Math.abs(cur.getAmount() - amount) < 1e-4) return;
        speed.removeModifier(BT_SLOW_UUID);
        speed.addTransientModifier(new AttributeModifier(
                BT_SLOW_UUID, "quicksilver.bullet_time", amount, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    private static void removeSlowModifier(LivingEntity living) {
        AttributeInstance speed = living.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(BT_SLOW_UUID);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) removeSlowModifier(p);
        SLOWED_LIVING.remove(e.getEntity().getUUID());
        SYNCED_CLIENTS.remove(e.getEntity().getUUID());
    }
}
