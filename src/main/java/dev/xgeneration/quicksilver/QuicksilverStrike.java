package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Server-owned right-click speedster strikes & dashes:
 * - Airborne with no target: instant single free dash per landing (range-capped).
 * - Ground / target-lock combo: first dash requires crouch-start charge (6..30 ticks -> 1..4 charges);
 *   holding/tapping right-click chains remaining charges within 2.5s.
 * - Tunnel-proof swept hit detection on BOTH target-lock dashes and free dashes.
 * - Resets vanilla i-frames on speedster combo punch + flanks close-range targets so consecutive hits
 *   on the same enemy always land cleanly.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverStrike {
    public static final double LOCK_RANGE = 14.0;
    private static final double REQUEST_RANGE = LOCK_RANGE + 2.0;
    public static final int CHARGE_MIN_TICKS = 6;
    public static final int CHARGE_MAX_TICKS = 30;
    private static final int COMBO_WINDOW_TICKS = 50;
    private static final int PUNCH_COOLDOWN = 4;

    private static double freeDashSpeed(int ordinal) {
        return 1.45 + 0.24 * Mth.clamp(ordinal, 0, 6);
    }

    private static int freeDashTicks(int ordinal) {
        return 4 + Mth.clamp(ordinal, 0, 6) / 3;
    }

    private static double maxFreeDashDist(int ordinal) {
        return 6.5 + 1.1 * Mth.clamp(ordinal, 0, 6);
    }

    private static int chargesForTicks(int heldTicks) {
        if (heldTicks < CHARGE_MIN_TICKS) return 0;
        if (heldTicks < 14) return 1;
        if (heldTicks < 22) return 2;
        if (heldTicks < CHARGE_MAX_TICKS) return 3;
        return 4;
    }

    private static final Map<UUID, Dash> DASHES = new HashMap<>();
    private static final Map<UUID, ChargeState> CHARGES = new HashMap<>();
    private static final Map<UUID, Long> NEXT_PUNCH = new HashMap<>();
    private static final Map<UUID, Boolean> AIR_USED = new HashMap<>();

    private static final class ChargeState {
        boolean charging;
        long chargeStartTick;
        int comboLeft;
        long comboExpireTick;
        int lastTargetId = -1;
        boolean flankRight;
    }

    private static final class Dash {
        final int targetId;
        final Vec3 startPos;
        Vec3 prevPos;
        final Vec3 fixedVel;
        final double chaseSpeed;
        final double maxDist;
        final long startTick;
        final int maxTicks;

        Dash(int targetId, Vec3 startPos, Vec3 fixedVel, double chaseSpeed, double maxDist, long startTick, int maxTicks) {
            this.targetId = targetId;
            this.startPos = startPos;
            this.prevPos = startPos;
            this.fixedVel = fixedVel;
            this.chaseSpeed = chaseSpeed;
            this.maxDist = maxDist;
            this.startTick = startTick;
            this.maxTicks = maxTicks;
        }
    }

    private QuicksilverStrike() {}

    public static void request(ServerPlayer p, byte kind, int targetId, Vec3 lookDir) {
        if (p == null || !p.isAlive() || p.isSpectator() || p.isPassenger() || !Quicksilver.powered(p)
                || Quicksilver.gear(p).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) return;
        if (dev.xgeneration.storm.StormParalysis.active(p)) return;
        switch (kind) {
            case 0 -> useComboCharge(p, targetId, lookDir);
            case 1 -> startAirFreeDash(p, lookDir);
            case 2 -> beginCharge(p);
            case 3 -> releaseCharge(p, targetId, lookDir);
            case 4 -> cancelCharge(p);
            default -> {}
        }
    }

    private static void syncCharge(ServerPlayer p, ChargeState cs, long now) {
        int held = cs.charging ? (int) Mth.clamp(now - cs.chargeStartTick, 0, CHARGE_MAX_TICKS) : 0;
        int winLeft = cs.comboLeft > 0 ? (int) Mth.clamp(cs.comboExpireTick - now, 0, COMBO_WINDOW_TICKS) : 0;
        QuicksilverNet.sendDashSync(p, (byte) 4, new Vec3(cs.charging ? 1.0 : 0.0, held, cs.comboLeft), winLeft);
    }

    private static void beginCharge(ServerPlayer p) {
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return;
        long now = p.level().getGameTime();
        ChargeState cs = CHARGES.computeIfAbsent(id, k -> new ChargeState());
        if (cs.charging) return;
        cs.charging = true;
        cs.chargeStartTick = now;
        p.stopUsingItem();
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER, SoundSource.PLAYERS, 0.45f, 1.35f);
        syncCharge(p, cs, now);
    }

    private static void cancelCharge(ServerPlayer p) {
        UUID id = p.getUUID();
        ChargeState cs = CHARGES.get(id);
        if (cs == null || !cs.charging) return;
        cs.charging = false;
        syncCharge(p, cs, p.level().getGameTime());
    }

    private static void releaseCharge(ServerPlayer p, int targetId, Vec3 lookDir) {
        UUID id = p.getUUID();
        long now = p.level().getGameTime();
        ChargeState cs = CHARGES.get(id);
        if (cs == null || !cs.charging) return;
        int held = (int) Mth.clamp(now - cs.chargeStartTick, 0, CHARGE_MAX_TICKS);
        cs.charging = false;
        int earned = chargesForTicks(held);
        if (earned <= 0) {
            syncCharge(p, cs, now);
            return;
        }
        cs.comboLeft = earned;
        cs.comboExpireTick = now + COMBO_WINDOW_TICKS;
        int resolvedTarget = resolveAssistTarget(p, cs, targetId, lookDir);
        boolean launched = launchDash(p, cs, resolvedTarget, lookDir, false);
        if (launched) {
            cs.comboLeft = Math.max(0, cs.comboLeft - 1);
            if (cs.comboLeft > 0) cs.comboExpireTick = now + COMBO_WINDOW_TICKS;
        }
        syncCharge(p, cs, now);
    }

    private static void useComboCharge(ServerPlayer p, int targetId, Vec3 lookDir) {
        UUID id = p.getUUID();
        long now = p.level().getGameTime();
        ChargeState cs = CHARGES.get(id);
        if (cs == null || cs.charging || cs.comboLeft <= 0 || now > cs.comboExpireTick) {
            if (cs != null && cs.comboLeft > 0) {
                cs.comboLeft = 0;
                cs.lastTargetId = -1;
                syncCharge(p, cs, now);
            }
            return;
        }
        int resolvedTarget = resolveAssistTarget(p, cs, targetId, lookDir);
        if (launchDash(p, cs, resolvedTarget, lookDir, false)) {
            cs.comboLeft--;
            if (cs.comboLeft > 0) cs.comboExpireTick = now + COMBO_WINDOW_TICKS;
            syncCharge(p, cs, now);
        }
    }

    /**
     * Server-side target assist: if client sent a valid target, use it; otherwise if in combo and
     * lastTarget is still nearby & visible, keep chaining it; otherwise pick the best enemy near the aim ray.
     */
    private static int resolveAssistTarget(ServerPlayer p, ChargeState cs, int requestedId, Vec3 lookDir) {
        if (requestedId >= 0) {
            Entity e = p.level().getEntity(requestedId);
            if (e instanceof LivingEntity le && validTarget(p, le)
                    && p.position().distanceTo(le.position()) <= REQUEST_RANGE) {
                return requestedId;
            }
        }
        Vec3 dir = (lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4)
                ? lookDir.normalize() : p.getLookAngle().normalize();
        Vec3 eye = p.getEyePosition();

        // Sticky combo re-target on the same enemy if still close & unobstructed.
        if (cs != null && cs.lastTargetId >= 0) {
            Entity prev = p.level().getEntity(cs.lastTargetId);
            if (prev instanceof LivingEntity le && validTarget(p, le)) {
                double d = p.position().distanceTo(le.position());
                if (d <= 6.5) return cs.lastTargetId;
                Vec3 toPrev = le.getBoundingBox().getCenter().subtract(eye).normalize();
                if (d <= LOCK_RANGE && dir.dot(toPrev) >= 0.55) return cs.lastTargetId;
            }
        }

        // Broad forward cone assist (cos 32 deg) so dashing while running locks reliably.
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
                p.getBoundingBox().inflate(LOCK_RANGE), cand -> validTarget(p, cand))) {
            Vec3 to = e.getBoundingBox().getCenter().subtract(eye);
            double dist = to.length();
            if (dist < 0.05 || dist > LOCK_RANGE) continue;
            double dot = to.scale(1.0 / dist).dot(dir);
            if (dot < 0.82 && !(dist <= 4.0 && dot >= 0.45)) continue;
            double score = (1.0 - dot) * 18.0 + dist * 0.35;
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best != null ? best.getId() : -1;
    }

    private static boolean launchDash(ServerPlayer p, ChargeState cs, int targetId, Vec3 lookDir, boolean airFree) {
        if (targetId >= 0) {
            return startTargetStrike(p, cs, targetId);
        }
        return startFreeDash(p, lookDir, airFree);
    }

    private static void startAirFreeDash(ServerPlayer p, Vec3 lookDir) {
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return;
        if (p.onGround()) return;
        if (Boolean.TRUE.equals(AIR_USED.get(id))) {
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
            return;
        }
        startFreeDash(p, lookDir, true);
    }

    private static boolean startTargetStrike(ServerPlayer p, ChargeState cs, int targetId) {
        long now = p.level().getGameTime();
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return false;
        if (now < NEXT_PUNCH.getOrDefault(id, 0L)) return false;
        Entity entity = p.level().getEntity(targetId);
        if (!(entity instanceof LivingEntity target) || !validTarget(p, target)) return false;
        Vec3 from = p.position().add(0, p.getBbHeight() * 0.5, 0);
        Vec3 to = target.position().add(0, target.getBbHeight() * 0.5, 0);
        double dist = from.distanceTo(to);
        if (dist > REQUEST_RANGE) return false;
        if (!clearPath(p, from, to)) return false;

        if (cs != null) cs.lastTargetId = targetId;

        // Close-range speed-blitz: already within 2.8 blocks -> zip to an unobstructed flank & punch immediately!
        if (dist <= 2.8) {
            zipFlankAndPunch(p, cs, target);
            return true;
        }

        Vec3 toTarget = to.subtract(from).normalize();
        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        double minSpeed = 1.60 + 0.35 * ord;
        double maxSpeed = 2.45 + 0.38 * ord;
        double speed = Mth.clamp(dist * 0.55, minSpeed, maxSpeed);
        int maxTicks = Mth.clamp(Mth.ceil(dist / Math.min(speed, 1.8)) + 3, 4, 12);
        Vec3 vel = toTarget.scale(speed);
        NEXT_PUNCH.put(id, now + PUNCH_COOLDOWN);
        DASHES.put(id, new Dash(targetId, p.position(), null, speed, LOCK_RANGE + 2.0, now, maxTicks));
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        QuicksilverNet.sendDashSync(p, (byte) 3, vel, maxTicks);
        return true;
    }

    /** Close-range speedster blitz: sidestep/flank around the target (if clear) and land an immediate punch. */
    private static void zipFlankAndPunch(ServerPlayer p, ChargeState cs, LivingEntity target) {
        Vec3 diff = target.position().subtract(p.position());
        Vec3 horiz = new Vec3(diff.x, 0, diff.z);
        Vec3 fwd = horiz.lengthSqr() > 1e-4 ? horiz.normalize() : p.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(-fwd.z, 0, fwd.x);
        boolean right = cs != null && (cs.flankRight = !cs.flankRight);
        double standoff = Math.max(1.25, target.getBbWidth() * 0.65 + 0.65);
        Vec3 candidate = target.position().subtract(fwd.scale(standoff * 0.65)).add(side.scale((right ? 1.0 : -1.0) * standoff * 0.75));
        Vec3 fromC = p.position().add(0, p.getBbHeight() * 0.5, 0);
        Vec3 candC = candidate.add(0, p.getBbHeight() * 0.5, 0);
        if (clearPath(p, fromC, candC) && p.serverLevel().noCollision(p, p.getBoundingBox().move(candidate.subtract(p.position())))) {
            p.teleportTo(candidate.x, candidate.y, candidate.z);
            p.serverLevel().sendParticles(ParticleTypes.CLOUD, candidate.x, candidate.y + 0.5, candidate.z, 4, 0.2, 0.2, 0.2, 0.02);
        }
        punch(p, target);
    }

    private static boolean startFreeDash(ServerPlayer p, Vec3 lookDir, boolean airFree) {
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return false;
        if (!p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
            return false;
        }
        Vec3 dir = lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4
                ? lookDir.normalize() : p.getLookAngle();
        if (dir.lengthSqr() < 1e-6) dir = new Vec3(0, 0, 1);
        dir = dir.normalize();
        Vec3 bodyCenter = p.position().add(0, p.getBbHeight() * 0.5, 0);
        if (!clearPath(p, bodyCenter, bodyCenter.add(dir.scale(0.85)))) return false;

        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        int ticks = freeDashTicks(ord);
        double maxDist = maxFreeDashDist(ord);
        Vec3 vel = dir.scale(freeDashSpeed(ord));
        long now = p.level().getGameTime();
        DASHES.put(id, new Dash(-1, p.position(), vel, 0, maxDist, now, ticks));
        if (airFree || !p.onGround() || dir.y > 0.12) {
            AIR_USED.put(id, true);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
        }
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        QuicksilverNet.sendDashSync(p, (byte) 0, vel, ticks);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.3, p.getZ(), 7, 0.25, 0.2, 0.25, 0.03);
        return true;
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
        long now = p.level().getGameTime();
        if (p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            AIR_USED.put(id, false);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 0);
        }

        ChargeState cs = CHARGES.get(id);
        if (cs != null) {
            if (!p.isAlive() || p.isSpectator() || !Quicksilver.powered(p)
                    || dev.xgeneration.storm.StormParalysis.active(p)
                    || Quicksilver.gear(p).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) {
                if (cs.charging || cs.comboLeft > 0) {
                    cs.charging = false;
                    cs.comboLeft = 0;
                    cs.lastTargetId = -1;
                    syncCharge(p, cs, now);
                }
            } else if (cs.charging) {
                Vec3 dm = p.getDeltaMovement();
                p.setDeltaMovement(0.0, Math.min(0.0, dm.y), 0.0);
                p.hurtMarked = true;
                int held = (int) (now - cs.chargeStartTick);
                if (held == CHARGE_MIN_TICKS || held == 14 || held == 22 || held == CHARGE_MAX_TICKS) {
                    p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP,
                            SoundSource.PLAYERS, 0.35f, 1.0f + chargesForTicks(held) * 0.18f);
                    p.serverLevel().sendParticles(ParticleTypes.ELECTRIC_SPARK,
                            p.getX(), p.getY() + 0.2, p.getZ(), 6, 0.35, 0.15, 0.35, 0.05);
                }
                if (held % 2 == 0) syncCharge(p, cs, now);
            } else if (cs.comboLeft > 0 && now > cs.comboExpireTick) {
                cs.comboLeft = 0;
                cs.lastTargetId = -1;
                syncCharge(p, cs, now);
            }
        }

        Dash dash = DASHES.get(id);
        if (dash == null) return;
        if (!p.isAlive() || p.isSpectator() || !Quicksilver.powered(p)
                || dev.xgeneration.storm.StormParalysis.active(p)
                || Quicksilver.gear(p).ordinal() < Quicksilver.Gear.STRIDE.ordinal()) {
            endDash(p, id, false);
            return;
        }

        Vec3 segStart = dash.prevPos.add(0, p.getBbHeight() * 0.5, 0);
        Vec3 segEnd = p.position().add(0, p.getBbHeight() * 0.5, 0);
        dash.prevPos = p.position();

        // Free dash: also auto-punch any visible enemy swept through during the dash!
        if (dash.targetId < 0) {
            LivingEntity swept = findSweptEnemy(p, segStart, segEnd);
            if (swept != null && now >= NEXT_PUNCH.getOrDefault(id, 0L)) {
                if (cs != null) cs.lastTargetId = swept.getId();
                punch(p, swept);
                endDash(p, id, true);
                return;
            }
            if (p.position().distanceTo(dash.startPos) >= dash.maxDist || p.horizontalCollision
                    || now - dash.startTick >= dash.maxTicks) {
                endDash(p, id, false);
                return;
            }
            if (!clearPath(p, segEnd, segEnd.add(dash.fixedVel))) {
                endDash(p, id, false);
                return;
            }
            p.stopUsingItem();
            p.setDeltaMovement(dash.fixedVel);
            p.fallDistance = 0f;
            p.hurtMarked = true;
            return;
        }

        // Target-lock dash: tunnel-proof swept hit detection along prevPos -> curPos!
        Entity entity = p.serverLevel().getEntity(dash.targetId);
        if (!(entity instanceof LivingEntity target) || !validTarget(p, target)) {
            endDash(p, id, false);
            return;
        }
        if ((sweptHit(segStart, segEnd, target) || inStrikeRange(p, target)) && canSee(p, target)) {
            punch(p, target);
            endDash(p, id, true);
            return;
        }
        if (p.position().distanceTo(dash.startPos) >= dash.maxDist || p.horizontalCollision
                || now - dash.startTick >= dash.maxTicks) {
            if (inLooseReach(p, target) && canSee(p, target)) punch(p, target);
            endDash(p, id, false);
            return;
        }
        Vec3 aim = target.position().add(0, target.getBbHeight() * 0.5, 0);
        if (!clearPath(p, segEnd, aim)) {
            endDash(p, id, false);
            return;
        }
        Vec3 diff = aim.subtract(segEnd);
        double rem = diff.length();
        Vec3 dir = rem > 1e-4 ? diff.scale(1.0 / rem) : p.getLookAngle();
        // Brake slightly as we arrive so we don't overshoot past the enemy.
        double stepSpeed = Math.min(dash.chaseSpeed, Math.max(0.85, rem * 0.85));
        Vec3 vel = dir.scale(stepSpeed);
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
    }

    private static boolean sweptHit(Vec3 a, Vec3 b, LivingEntity target) {
        AABB box = target.getBoundingBox().inflate(1.25);
        return box.contains(a) || box.contains(b) || box.clip(a, b).isPresent();
    }

    private static LivingEntity findSweptEnemy(ServerPlayer p, Vec3 a, Vec3 b) {
        AABB sweep = new AABB(a, b).inflate(1.25);
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class, sweep, cand -> validTarget(p, cand))) {
            if (!sweptHit(a, b, e)) continue;
            double d = a.distanceToSqr(e.getBoundingBox().getCenter());
            if (d < bestDist) {
                bestDist = d;
                best = e;
            }
        }
        return best;
    }

    private static void endDash(ServerPlayer p, UUID id, boolean struck) {
        if (!p.onGround() && !Boolean.TRUE.equals(AIR_USED.get(id))) {
            AIR_USED.put(id, true);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
        }
        DASHES.remove(id);
        if (!struck) {
            Vec3 v = p.getDeltaMovement();
            p.setDeltaMovement(v.x * 0.30, v.y * 0.30, v.z * 0.30);
            p.hurtMarked = true;
        }
    }

    private static void punch(ServerPlayer p, LivingEntity target) {
        int tier = Quicksilver.gear(p).tier;
        float damage = (float) (5.0 + tier * 0.9);
        p.swing(InteractionHand.MAIN_HAND, true);
        QuicksilverNet.sendDashSync(p, (byte) 2, Vec3.ZERO, 6);
        // Reset vanilla i-frames so rapid speedster combo hits on the same target always register!
        target.invulnerableTime = 0;
        boolean hurt = target.hurt(p.damageSources().playerAttack(p), damage);
        Vec3 flat = new Vec3(target.getX() - p.getX(), 0, target.getZ() - p.getZ());
        if (flat.lengthSqr() < 1e-4) flat = p.getLookAngle().multiply(1, 0, 1);
        Vec3 dir = flat.lengthSqr() > 1e-6 ? flat.normalize() : new Vec3(1, 0, 0);
        if (hurt) {
            // Light knockback so the target stays inside Quicksilver's combo chain instead of flying away.
            target.knockback(0.12, dir.x, dir.z);
            target.hurtMarked = true;
            ServerLevel level = p.serverLevel();
            double x = target.getX(), y = target.getY() + target.getBbHeight() * 0.58, z = target.getZ();
            level.sendParticles(ParticleTypes.CRIT, x, y, z, 12, 0.25, 0.28, 0.25, 0.16);
            level.sendParticles(ParticleTypes.SWEEP_ATTACK, x, y, z, 1, 0, 0, 0, 0);
            level.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS,
                    0.75f, 1.35f);
        }
        Vec3 v = p.getDeltaMovement();
        p.setDeltaMovement(v.x * 0.12, Math.max(-0.02, v.y * 0.12) + 0.04, v.z * 0.12);
        p.fallDistance = 0f;
        p.hurtMarked = true;
        NEXT_PUNCH.put(p.getUUID(), p.level().getGameTime() + PUNCH_COOLDOWN);
    }

    private static boolean inStrikeRange(ServerPlayer p, LivingEntity target) {
        double reach = 1.65 + target.getBbWidth() * 0.5;
        double dx = target.getX() - p.getX(), dz = target.getZ() - p.getZ();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        boolean verticalOverlap = p.getBoundingBox().maxY >= target.getBoundingBox().minY - 0.45
                && p.getBoundingBox().minY <= target.getBoundingBox().maxY + 0.55;
        return (horizontal <= reach && verticalOverlap)
                || p.getBoundingBox().inflate(0.65).intersects(target.getBoundingBox());
    }

    private static boolean inLooseReach(ServerPlayer p, LivingEntity target) {
        double reach = 2.6 + target.getBbWidth() * 0.5;
        return p.getEyePosition().distanceToSqr(target.position().add(0, target.getBbHeight() * 0.5, 0))
                <= reach * reach;
    }

    private static boolean clearPath(Player p, Vec3 from, Vec3 to) {
        BlockHitResult hit = p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.MISS;
    }

    private static boolean canSee(Player p, LivingEntity e) {
        if (!p.hasLineOfSight(e)) return false;
        Vec3 from = p.getEyePosition();
        return clearPath(p, from, e.getEyePosition()) || clearPath(p, from, e.getBoundingBox().getCenter());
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
        CHARGES.remove(id);
        NEXT_PUNCH.remove(id);
        AIR_USED.remove(id);
    }

    @SubscribeEvent
    public static void onClone(PlayerEvent.Clone event) {
        UUID id = event.getOriginal().getUUID();
        DASHES.remove(id);
        CHARGES.remove(id);
        NEXT_PUNCH.remove(id);
        AIR_USED.remove(id);
    }
}
