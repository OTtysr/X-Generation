package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Server-owned right-click speedster strikes:
 * - Locked target: dash straight to the enemy and punch. Repeatable while held,
 *   unrestricted by the air-dash budget.
 * - No target: dash toward the crosshair (including skyward), usable once per landing.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverStrike {
    public static final double LOCK_RANGE = 32.0;
    private static final double REQUEST_RANGE = LOCK_RANGE + 4.0;
    /** Free dash speed in blocks/tick per gear ordinal (gear 1 original speed still gets a punchy dash). */
    private static double freeDashSpeed(int ordinal) {
        return 2.0 + 0.6 * Mth.clamp(ordinal, 0, 6);
    }

    private static int freeDashTicks(int ordinal) {
        return 5 + Mth.clamp(ordinal, 0, 6) / 2;
    }

    private static double punchCooldown(int ordinal) {
        return Math.max(4, PUNCH_COOLDOWN - Mth.clamp(ordinal, 0, 6) / 2);
    }
    private static final int PUNCH_COOLDOWN = 8;

    private static final Map<UUID, Dash> DASHES = new HashMap<>();
    private static final Map<UUID, Long> NEXT_PUNCH = new HashMap<>();
    private static final Map<UUID, Boolean> AIR_USED = new HashMap<>();

    private static final class Dash {
        final int targetId;
        final Vec3 fixedVel;
        final double chaseSpeed;
        final long startTick;
        final int maxTicks;

        Dash(int targetId, Vec3 fixedVel, double chaseSpeed, long startTick, int maxTicks) {
            this.targetId = targetId;
            this.fixedVel = fixedVel;
            this.chaseSpeed = chaseSpeed;
            this.startTick = startTick;
            this.maxTicks = maxTicks;
        }
    }

    private QuicksilverStrike() {}

    public static void request(ServerPlayer p, byte kind, int targetId, Vec3 lookDir) {
        if (p == null || !p.isAlive() || p.isSpectator() || p.isPassenger() || !Quicksilver.powered(p)
                || Quicksilver.gear(p).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) return;
        if (dev.xgeneration.storm.StormParalysis.active(p)) return;
        if (kind == 0) startTargetStrike(p, targetId);
        else if (kind == 1) startFreeDash(p, lookDir);
    }

    private static void startTargetStrike(ServerPlayer p, int targetId) {
        long now = p.level().getGameTime();
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return;
        if (now < NEXT_PUNCH.getOrDefault(id, 0L)) return;
        Entity entity = p.level().getEntity(targetId);
        if (!(entity instanceof LivingEntity target) || !validTarget(p, target)) return;
        double dist = p.position().add(0, p.getBbHeight() * 0.5, 0)
                .distanceTo(target.position().add(0, target.getBbHeight() * 0.5, 0));
        if (dist > REQUEST_RANGE || dist < 1e-3) return;
        // Also require target roughly within the player's view cone so packets cannot hit behind them.
        Vec3 toTarget = target.position().add(0, target.getBbHeight() * 0.5, 0).subtract(p.getEyePosition()).normalize();
        if (p.getLookAngle().dot(toTarget) < 0.35 && dist > 4.0) return;

        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        double minSpeed = 1.6 + 0.55 * ord;
        double maxSpeed = 2.8 + 0.65 * ord;
        double speed = Mth.clamp(dist * 0.45, minSpeed, maxSpeed);
        int maxTicks = Mth.clamp(Mth.ceil(dist / Math.min(speed, 2.0)) + 4, 6, 22);
        Vec3 vel = toTarget.scale(speed);
        NEXT_PUNCH.put(id, now + (long) punchCooldown(ord));
        DASHES.put(id, new Dash(targetId, null, speed, now, maxTicks));
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        QuicksilverNet.sendDashSync(p, (byte) 0, vel, maxTicks);
    }

    private static void startFreeDash(ServerPlayer p, Vec3 lookDir) {
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return;
        if (!p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
            return;
        }
        Vec3 dir = lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4
                ? lookDir.normalize() : p.getLookAngle();
        if (dir.lengthSqr() < 1e-6) dir = new Vec3(0, 0, 1);
        dir = dir.normalize();
        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        int ticks = freeDashTicks(ord);
        Vec3 vel = dir.scale(freeDashSpeed(ord));
        long now = p.level().getGameTime();
        DASHES.put(id, new Dash(-1, vel, 0, now, ticks));
        AIR_USED.put(id, true);
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        QuicksilverNet.sendDashSync(p, (byte) 0, vel, ticks);
        QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.3, p.getZ(), 8, 0.25, 0.2, 0.25, 0.03);
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (!(event.player instanceof ServerPlayer p)) return;
        if (event.phase == TickEvent.Phase.START) {
            Dash active = DASHES.get(p.getUUID());
            if (active != null && active.targetId < 0 && p.isAlive()) {
                p.setDeltaMovement(active.fixedVel);
                p.fallDistance = 0f;
            }
            return;
        }
        if (event.phase != TickEvent.Phase.END) return;
        UUID id = p.getUUID();
        if (p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            AIR_USED.put(id, false);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 0);
        }
        Dash dash = DASHES.get(id);
        if (dash == null) return;
        long now = p.level().getGameTime();
        if (!p.isAlive() || p.isSpectator() || !Quicksilver.powered(p)
                || dev.xgeneration.storm.StormParalysis.active(p)
                || Quicksilver.gear(p).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) {
            endDash(p, id, false);
            return;
        }
        if (dash.targetId < 0) {
            if (now - dash.startTick >= dash.maxTicks) {
                endDash(p, id, false);
                return;
            }
            p.stopUsingItem();
            p.setDeltaMovement(dash.fixedVel);
            p.fallDistance = 0f;
            p.hurtMarked = true;
            return;
        }

        Entity entity = p.serverLevel().getEntity(dash.targetId);
        if (!(entity instanceof LivingEntity target) || !validTarget(p, target)) {
            endDash(p, id, false);
            return;
        }
        if (inStrikeRange(p, target)) {
            punch(p, target);
            endDash(p, id, true);
            return;
        }
        if (now - dash.startTick >= dash.maxTicks) {
            if (inLooseReach(p, target)) punch(p, target);
            endDash(p, id, false);
            return;
        }
        Vec3 aim = target.position().add(0, target.getBbHeight() * 0.5, 0);
        Vec3 origin = p.position().add(0, p.getBbHeight() * 0.5, 0);
        Vec3 diff = aim.subtract(origin);
        Vec3 dir = diff.lengthSqr() > 1e-6 ? diff.normalize() : p.getLookAngle();
        Vec3 vel = dir.scale(dash.chaseSpeed);
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
    }


    private static void endDash(ServerPlayer p, UUID id, boolean struck) {
        DASHES.remove(id);
        if (!struck) {
            Vec3 v = p.getDeltaMovement();
            p.setDeltaMovement(v.x * 0.35, v.y * 0.35, v.z * 0.35);
            p.hurtMarked = true;
        }
    }

    private static void punch(ServerPlayer p, LivingEntity target) {
        int tier = Quicksilver.gear(p).tier;
        float damage = (float) (7.0 + tier * 1.4);
        p.swing(InteractionHand.MAIN_HAND, true);
        boolean hurt = target.hurt(p.damageSources().playerAttack(p), damage);
        Vec3 flat = new Vec3(target.getX() - p.getX(), 0, target.getZ() - p.getZ());
        if (flat.lengthSqr() < 1e-4) flat = p.getLookAngle().multiply(1, 0, 1);
        Vec3 dir = flat.lengthSqr() > 1e-6 ? flat.normalize() : new Vec3(1, 0, 0);
        if (hurt) {
            target.knockback(0.26, dir.x, dir.z);
            target.hurtMarked = true;
            ServerLevel level = p.serverLevel();
            double x = target.getX(), y = target.getY() + target.getBbHeight() * 0.58, z = target.getZ();
            level.sendParticles(ParticleTypes.CRIT, x, y, z, 14, 0.28, 0.3, 0.28, 0.18);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, x, y, z, 1, 0, 0, 0, 0);
            level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_NODAMAGE, SoundSource.PLAYERS,
                    0.6f, 1.25f);
        }
        Vec3 v = p.getDeltaMovement();
        p.setDeltaMovement(v.x * 0.22, Math.max(-0.04, v.y * 0.2) + 0.06, v.z * 0.22);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        NEXT_PUNCH.put(p.getUUID(), p.level().getGameTime() + (long) punchCooldown(Quicksilver.gear(p).ordinal()));
    }

    private static boolean inStrikeRange(ServerPlayer p, LivingEntity target) {
        double reach = 1.25 + target.getBbWidth() * 0.5;
        double dx = target.getX() - p.getX(), dz = target.getZ() - p.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        boolean verticalOverlap = p.getBoundingBox().maxY >= target.getBoundingBox().minY - 0.25
                && p.getBoundingBox().minY <= target.getBoundingBox().maxY + 0.35;
        return (horizontal <= reach && verticalOverlap)
                || p.getBoundingBox().inflate(0.4).intersects(target.getBoundingBox());
    }

    private static boolean inLooseReach(ServerPlayer p, LivingEntity target) {
        double reach = 2.4 + target.getBbWidth() * 0.5;
        return p.getEyePosition().distanceToSqr(target.position().add(0, target.getBbHeight() * 0.5, 0))
                <= reach * reach;
    }

    private static boolean canSee(net.minecraft.world.entity.player.Player p, LivingEntity e) {
        Vec3 from = p.getEyePosition();
        Vec3[] points = {
                e.getEyePosition(),
                e.getBoundingBox().getCenter(),
                new Vec3(e.getX(), e.getY() + 0.35, e.getZ())
        };
        for (Vec3 to : points) {
            BlockHitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (hit.getType() == HitResult.Type.MISS || hit.getLocation().distanceToSqr(to) < 0.25) return true;
        }
        return false;
    }
    private static boolean validTarget(ServerPlayer p, LivingEntity e) {
        if (e == null || e == p || !e.isAlive() || e.isRemoved() || e.isSpectator()
                || !e.isPickable() || e.isInvulnerable() || e.isInvisible()) return false;
        if (e instanceof ArmorStand || p.isAlliedTo(e) || p.isPassengerOfSameVehicle(e)) return false;
        if (e instanceof TamableAnimal t && t.getOwnerUUID() != null && t.getOwnerUUID().equals(p.getUUID())) return false;
        if (!canSee(p, e)) return false;
        if (e instanceof Player q) {
            if (q.isCreative() || !p.canHarmPlayer(q)) return false;
            if (p.getServer() != null && !p.getServer().isPvpAllowed()) return false;
        }
        return true;
    }

    @SubscribeEvent
    public static void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        Player p = event.getEntity();
        if (Quicksilver.powered(p) && !p.isShiftKeyDown()) {
            event.setCanceled(true);
            }
    }

    @SubscribeEvent
    public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        Player p = event.getEntity();
        if (Quicksilver.powered(p) && !p.isShiftKeyDown()) {
            event.setCanceled(true);
            event.setUseBlock(net.minecraftforge.eventbus.api.Event.Result.DENY);
            event.setUseItem(net.minecraftforge.eventbus.api.Event.Result.DENY);
        }
    }
    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        DASHES.remove(id);
        NEXT_PUNCH.remove(id);
        AIR_USED.remove(id);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        UUID id = event.getOriginal().getUUID();
        DASHES.remove(id);
        NEXT_PUNCH.remove(id);
        AIR_USED.remove(id);
    }
}
