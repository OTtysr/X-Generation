package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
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
 * Skill 3 Bullet Time (multiplayer-safe, smooth zero-stutter, gear-scaled, visibility-tiered, caster-only visuals):
 * - Smoothly slows mobs, other players, and projectiles without canceling ticks (zero entity twitching/stiffness!).
 * - Time scale is ~half of the initial version (Gear 1: 0.30 .. Gear 6: 0.035), dynamically tracking gear changes.
 * - Occluded (behind walls/caves) or off-screen targets receive milder slowdown.
 * - Domain ring, filter, and cinematic camera are shown ONLY to the Quicksilver caster.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverBulletTime {
    public static final double RADIUS = 28.0;
    private static final double CLOSE_AWARE_RADIUS = 4.0;
    private static final double FOV_COS_THRESHOLD = 0.35;
    private static final double OCCLUDED_SLOW_RATIO = 0.28;

    private static final class Sfx {
        static final SoundEvent BT_ON = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.bullet_time_on"));
        static final SoundEvent BT_OFF = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.bullet_time_off"));
    }
    private static final UUID BT_SLOW_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7713");
    private static final UUID BT_ATK_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7714");

    private static final Set<UUID> SLOWED_LIVING = new HashSet<>();
    private static final Set<UUID> ACTIVE_CASTERS = new HashSet<>();

    private QuicksilverBulletTime() {}

    /** Balanced smooth Bullet Time scale for visible targets (~half of initial version), scaled by gear (1..6). */
    public static double visibleTimeScale(int gearTier) {
        return switch (Mth.clamp(gearTier, 1, 6)) {
            case 1 -> 0.30;
            case 2 -> 0.22;
            case 3 -> 0.15;
            case 4 -> 0.10;
            case 5 -> 0.06;
            default -> 0.035;
        };
    }

    /** Milder time-scale for occluded (behind walls/caves) or off-screen targets inside the domain. */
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
            int drain = Quicksilver.bulletTimeDrainPerTick(Quicksilver.gear(p).tier);
            if (p.isAlive() && !p.isSpectator() && Quicksilver.bulletTimeActive(p) && Quicksilver.consumeEnergy(p, drain)) {
                castersByLevel.computeIfAbsent(p.serverLevel(), k -> new ArrayList<>()).add(p);
                nowCasters.add(p.getUUID());
                if (!ACTIVE_CASTERS.contains(p.getUUID())) {
                    p.serverLevel().playSound(null, p.blockPosition(), Sfx.BT_ON, SoundSource.PLAYERS, 0.70f, 1.0f);
                }
            } else if (ACTIVE_CASTERS.contains(p.getUUID())) {
                // Smooth fade-out: sends target=0 so client eases letterbox/tint/FOV/ring out gracefully
                QuicksilverNet.sendBulletTime(p, 0f, 1.0f, 0f, false);
                p.serverLevel().playSound(null, p.blockPosition(), Sfx.BT_OFF, SoundSource.PLAYERS, 0.55f, 1.0f);
            }
        }
        ACTIVE_CASTERS.clear();
        ACTIVE_CASTERS.addAll(nowCasters);

        Set<UUID> slowedThisTick = new HashSet<>();

        for (var entry : castersByLevel.entrySet()) {
            ServerLevel lvl = entry.getKey();
            List<ServerPlayer> casters = entry.getValue();

            Map<Entity, Double> affected = new HashMap<>();
            for (ServerPlayer caster : casters) {
                int tier = Quicksilver.gear(caster).tier;
                float casterCine = (float) Mth.clamp(0.50 + (1.0 - visibleTimeScale(tier)) * 0.50, 0.50, 1.0);
                // Caster-ONLY ring, filter & cinematic camera! Other players never receive this packet.
                QuicksilverNet.sendBulletTime(caster, casterCine, (float) visibleTimeScale(tier), (float) RADIUS, true);

                AABB box = caster.getBoundingBox().inflate(RADIUS);
                for (Entity ent : lvl.getEntities(caster, box, target -> target.isAlive() && !target.isSpectator())) {
                    if (nowCasters.contains(ent.getUUID())) continue;
                    if (ent.position().distanceToSqr(caster.position()) > RADIUS * RADIUS) continue;
                    double scale = isSeenByCaster(caster, ent) ? visibleTimeScale(tier) : occludedTimeScale(tier);
                    affected.merge(ent, scale, Math::min);
                }
            }

            // Smooth, zero-stutter time dilation on mobs, other players, and projectiles
            for (var ae : affected.entrySet()) {
                Entity ent = ae.getKey();
                double scale = ae.getValue();

                if (ent instanceof Projectile proj) {
                    Vec3 v = proj.getDeltaMovement();
                    double factor = Mth.clamp(0.20 + scale * 0.80, 0.22, 0.85);
                    double antiGrav = !proj.isNoGravity() ? (1.0 - scale) * 0.042 : 0.0;
                    proj.setDeltaMovement(v.x * factor, v.y * factor + antiGrav, v.z * factor);
                    proj.hurtMarked = true;
                } else if (ent instanceof LivingEntity living) {
                    applySlowModifiers(living, scale);
                    slowedThisTick.add(living.getUUID());
                    if (living instanceof Mob mob) {
                        mob.getNavigation().setSpeedModifier(Math.max(0.05, scale));
                    }
                    // Smooth airborne & horizontal momentum damping (no tick cancellation -> zero twitch!)
                    Vec3 v = living.getDeltaMovement();
                    double horizDamp = Mth.lerp(0.45, 1.0, scale);
                    double vy = v.y;
                    if (!living.onGround()) {
                        vy = vy > 0 ? vy * horizDamp : Math.max(vy, -0.06 - 0.30 * scale);
                    }
                    if (!(living instanceof ServerPlayer) || !living.onGround()) {
                        living.setDeltaMovement(v.x * horizDamp, vy, v.z * horizDamp);
                        living.hurtMarked = true;
                    }
                }
            }
        }

        if (!SLOWED_LIVING.isEmpty()) {
            SLOWED_LIVING.removeIf(uuid -> {
                if (slowedThisTick.contains(uuid)) return false;
                for (ServerLevel lvl : server.getAllLevels()) {
                    Entity ent = lvl.getEntity(uuid);
                    if (ent instanceof LivingEntity living) removeSlowModifiers(living);
                }
                return true;
            });
        }
        SLOWED_LIVING.addAll(slowedThisTick);
    }

    private static void applySlowModifiers(LivingEntity living, double scale) {
        double amount = Mth.clamp(scale - 1.0, -0.965, 0.0);
        setMod(living.getAttribute(Attributes.MOVEMENT_SPEED), BT_SLOW_UUID, "quicksilver.bt_move", amount);
        setMod(living.getAttribute(Attributes.ATTACK_SPEED), BT_ATK_UUID, "quicksilver.bt_atk", amount * 0.85);
    }

    private static void setMod(AttributeInstance attr, UUID uuid, String name, double amount) {
        if (attr == null) return;
        AttributeModifier cur = attr.getModifier(uuid);
        if (cur != null && Math.abs(cur.getAmount() - amount) < 1e-4) return;
        attr.removeModifier(uuid);
        attr.addTransientModifier(new AttributeModifier(uuid, name, amount, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    private static void removeSlowModifiers(LivingEntity living) {
        AttributeInstance m = living.getAttribute(Attributes.MOVEMENT_SPEED);
        if (m != null) m.removeModifier(BT_SLOW_UUID);
        AttributeInstance a = living.getAttribute(Attributes.ATTACK_SPEED);
        if (a != null) a.removeModifier(BT_ATK_UUID);
        if (living instanceof Mob mob) mob.getNavigation().setSpeedModifier(1.0);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) removeSlowModifiers(p);
        UUID id = e.getEntity().getUUID();
        SLOWED_LIVING.remove(id);
        ACTIVE_CASTERS.remove(id);
    }
}
