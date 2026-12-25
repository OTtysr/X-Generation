package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Server-owned Quicksilver combat & crouch-start burst:
 * - Left-Click (kind=0): entity-only 6-dash target strike combo + 16t post-combo recovery.
 * - Sneak+Space (kind=1 hold, kind=2 release, kind=3 cancel): capped crouch-start charge -> explosive burst sprint
 *   in the release direction with decaying speed and decaying turn resistance.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverStrike {
    public static final double LOCK_RANGE = 14.0;
    public static final int MAX_COMBO_DASHES = 6;
    public static final int RECOVERY_TICKS = 16; // 0.8s post-combo recovery
    public static final int STRIKE_IMMUNE_TICKS = 10; // ±0.5s invulnerability around Left-Click strike impact
    public static final int MAX_CHARGE_TICKS = 30; // 1.5s charge cap
    public static final int MIN_CHARGE_TICKS = 4;
    // PvP (player target) left-click: no strike invulnerability, no assist stickiness, no homing — the dash commits
    // to where the target stood when left-click was pressed, so a moving player can sidestep it.
    private static final double REQUEST_RANGE = LOCK_RANGE + 2.0;
    private static final class Sfx {
        static final SoundEvent BURST_LAUNCH = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.burst_launch"));
    }
    private static final int COMBO_IDLE_RESET_TICKS = 24;
    private static final int PUNCH_COOLDOWN = 4;

    private static final Map<UUID, Dash> DASHES = new HashMap<>();
    private static final Map<UUID, ComboState> COMBOS = new HashMap<>();
    private static final Map<UUID, Long> NEXT_PUNCH = new HashMap<>();
    private static final Map<UUID, Long> CHARGE_START = new HashMap<>();
    private static final Map<UUID, Burst> BURSTS = new HashMap<>();
    private static final Map<UUID, StrikeGuard> GUARDS = new HashMap<>();

    record DeferredHit(DamageSource source, float amount, long expireTick) {}

    static final class StrikeGuard {
        ServerLevel level;
        long immuneUntil = Long.MIN_VALUE;
        boolean replaying;
        final List<DeferredHit> deferred = new ArrayList<>();

        boolean isImmune(long now) { return now <= immuneUntil; }

        void defer(DamageSource source, float amount, long now) {
            deferred.add(new DeferredHit(source, amount, now + STRIKE_IMMUNE_TICKS));
        }

        void onImpact(long now) {
            immuneUntil = Math.max(immuneUntil, now + STRIKE_IMMUNE_TICKS);
            deferred.clear();
        }

        List<DeferredHit> pollExpired(long now) {
            if (deferred.isEmpty()) return List.of();
            List<DeferredHit> due = null;
            var it = deferred.iterator();
            while (it.hasNext()) {
                var h = it.next();
                if (now >= h.expireTick()) {
                    it.remove();
                    if (due == null) due = new ArrayList<>();
                    due.add(h);
                }
            }
            return due == null ? List.of() : due;
        }
    }

    private static final class ComboState {
        int remaining = MAX_COMBO_DASHES;
        long recoveryUntil, resetAt;
        int lastTargetId = -1;
        boolean flankRight;
    }

    private static final class Dash {
        final int targetId, maxTicks;
        final Vec3 startPos;
        final double chaseSpeed, maxDist;
        final long startTick;
        /** PvP dash: true when the target was a player — flies a straight line to the cast-time position, no homing. */
        final boolean playerTarget;
        final Vec3 frozenVel;
        Vec3 prevPos;

        Dash(int targetId, Vec3 startPos, double chaseSpeed, double maxDist, long startTick, int maxTicks) {
            this(targetId, startPos, chaseSpeed, maxDist, startTick, maxTicks, false, Vec3.ZERO);
        }

        Dash(int targetId, Vec3 startPos, double chaseSpeed, double maxDist, long startTick, int maxTicks,
             boolean playerTarget, Vec3 frozenVel) {
            this.targetId = targetId;
            this.startPos = this.prevPos = startPos;
            this.chaseSpeed = chaseSpeed;
            this.maxDist = maxDist;
            this.startTick = startTick;
            this.maxTicks = maxTicks;
            this.playerTarget = playerTarget;
            this.frozenVel = frozenVel;
        }
    }

    private static final class Burst {
        Vec3 dir;
        final double peakSpeed;
        final int totalTicks;
        int ticksLeft;

        Burst(Vec3 dir, double peakSpeed, int totalTicks) {
            this.dir = dir;
            this.peakSpeed = peakSpeed;
            this.totalTicks = totalTicks;
            this.ticksLeft = totalTicks;
        }
    }

    private QuicksilverStrike() {}

    public static double burstPeakSpeed(int gearOrd, float charge01) {
        int ord = Mth.clamp(gearOrd, 1, 6);
        float c = Mth.clamp(charge01, 0f, 1f);
        return (2.2 + 0.55 * ord) * (0.65 + 0.75 * c);
    }

    public static int burstDuration(float charge01) {
        return Math.round(Mth.lerp(Mth.clamp(charge01, 0f, 1f), 20f, 44f));
    }

    /** Turn authority in rad/tick: heavily resisted at burst start (decay=1), loosening as burst decays (decay->0). */
    public static double burstMaxTurnRad(double decay) {
        double d = Mth.clamp(decay, 0.0, 1.0);
        return Mth.lerp(1.0 - d, 0.018, 0.16);
    }

    /** Shared horizontal burst steering step used by both server and client to stay in sync. */
    public static Vec3 stepBurstDir(Vec3 curDir, Vec3 desiredDir, double decay) {
        double curYaw = Math.atan2(curDir.z, curDir.x);
        double wantYaw = Math.atan2(desiredDir.z, desiredDir.x);
        double diff = wantYaw - curYaw;
        while (diff > Math.PI) diff -= Math.PI * 2.0;
        while (diff < -Math.PI) diff += Math.PI * 2.0;
        double maxTurn = burstMaxTurnRad(decay);
        double nextYaw = curYaw + Mth.clamp(diff, -maxTurn, maxTurn);
        return new Vec3(Math.cos(nextYaw), 0.0, Math.sin(nextYaw));
    }

    public static double burstSpeedAt(double peakSpeed, double decay) {
        double d = Mth.clamp(decay, 0.0, 1.0);
        return peakSpeed * (0.38 + 0.62 * d);
    }

    private static boolean canPowerAct(ServerPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isPassenger()
                && Quicksilver.speedforceActive(p) && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    private static boolean canStrike(ServerPlayer p) { return canPowerAct(p); }

    /**
     * kind=0: Left-Click entity-only target strike (up to 6 in a row, then RECOVERY_TICKS cooldown).
     * kind=1: Begin/hold crouch-start charge (Sneak+Space on ground).
     * kind=2: Release crouch-start -> launch burst sprint along lookDir.
     * kind=3: Cancel crouch-start charge.
     */
    public static void request(ServerPlayer p, byte kind, int targetId, Vec3 lookDir) {
        if (!canPowerAct(p)) return;
        UUID id = p.getUUID();
        long now = p.level().getGameTime();
        switch (kind) {
            case 1 -> {
                if (p.onGround() && !p.isInWater() && !p.getAbilities().flying && !DASHES.containsKey(id)) {
                    BURSTS.remove(id);
                    CHARGE_START.putIfAbsent(id, now);
                }
            }
            case 2 -> releaseChargeBurst(p, id, now, lookDir);
            case 3 -> CHARGE_START.remove(id);
            case 0 -> requestEntityStrike(p, id, now, targetId, lookDir);
            default -> {}
        }
    }

    private static void releaseChargeBurst(ServerPlayer p, UUID id, long now, Vec3 lookDir) {
        Long started = CHARGE_START.remove(id);
        if (started == null || p.isInWater() || p.getAbilities().flying) return;
        int held = (int) Mth.clamp(now - started, 0, MAX_CHARGE_TICKS);
        if (held < MIN_CHARGE_TICKS) return;

        Vec3 raw = (lookDir != null && Double.isFinite(lookDir.x) && Double.isFinite(lookDir.z))
                ? new Vec3(lookDir.x, 0.0, lookDir.z)
                : p.getLookAngle().multiply(1.0, 0.0, 1.0);
        if (raw.lengthSqr() < 1e-6) raw = new Vec3(0.0, 0.0, 1.0);
        Vec3 dir = raw.normalize();

        float charge01 = Mth.clamp((float) held / MAX_CHARGE_TICKS, 0.15f, 1.0f);
        double peak = burstPeakSpeed(Quicksilver.gear(p).tier, charge01);
        int ticks = burstDuration(charge01);

        BURSTS.put(id, new Burst(dir, peak, ticks));
        p.setSprinting(true);
        // Strictly horizontal launch (never skyward!)
        applyImpulse(p, new Vec3(dir.x * peak, Math.min(0.0, p.getDeltaMovement().y), dir.z * peak));
        QuicksilverNet.sendDashSync(p, (byte) 5, dir.scale(peak), ticks);
        p.serverLevel().playSound(null, p.blockPosition(), Sfx.BURST_LAUNCH, SoundSource.PLAYERS, 0.72f, 0.95f + charge01 * 0.25f);
    }

    private static void requestEntityStrike(ServerPlayer p, UUID id, long now, int targetId, Vec3 lookDir) {
        if (!canStrike(p) || DASHES.containsKey(id) || CHARGE_START.containsKey(id)) return;
        ComboState cs = COMBOS.computeIfAbsent(id, k -> new ComboState());
        if (now < cs.recoveryUntil) { syncCombo(p, cs, now); return; }
        if (cs.remaining <= 0 || (cs.remaining < MAX_COMBO_DASHES && now >= cs.resetAt)) {
            cs.remaining = MAX_COMBO_DASHES;
            cs.lastTargetId = -1;
        }
        int resolved = resolveAssistTarget(p, cs, targetId, lookDir);
        if (resolved < 0) return; // Entity-only: never free-dash into empty air/space
        BURSTS.remove(id);
        if (startTargetStrike(p, cs, resolved)) {
            cs.remaining--;
            if (cs.remaining <= 0) {
                cs.recoveryUntil = now + RECOVERY_TICKS;
                cs.lastTargetId = -1;
            } else {
                cs.resetAt = now + COMBO_IDLE_RESET_TICKS;
            }
            syncCombo(p, cs, now);
        }
    }

    private static void syncCombo(ServerPlayer p, ComboState cs, long now) {
        int recLeft = (int) Mth.clamp(cs.recoveryUntil - now, 0, RECOVERY_TICKS);
        QuicksilverNet.sendDashSync(p, (byte) 4, new Vec3(0.0, recLeft, cs.remaining), recLeft);
    }

    private static int resolveAssistTarget(ServerPlayer p, ComboState cs, int requestedId, Vec3 lookDir) {
        if (requestedId >= 0 && p.level().getEntity(requestedId) instanceof LivingEntity le
                && validTarget(p, le) && p.position().distanceTo(le.position()) <= REQUEST_RANGE) {
            return requestedId;
        }
        // PvP: players get NO aim-assist and NO sticky last-target lock — the attacker must actually aim at them again.
        if (requestedId >= 0 && p.level().getEntity(requestedId) instanceof Player) return -1;
        Vec3 dir = (lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4)
                ? lookDir.normalize() : p.getLookAngle().normalize();
        Vec3 eye = p.getEyePosition();

        if (cs.lastTargetId >= 0 && p.level().getEntity(cs.lastTargetId) instanceof LivingEntity prev
                && !(prev instanceof Player) && validTarget(p, prev)) {
            double d = p.position().distanceTo(prev.position());
            if (d <= 6.5 || (d <= LOCK_RANGE && dir.dot(prev.getBoundingBox().getCenter().subtract(eye).normalize()) >= 0.55)) {
                return cs.lastTargetId;
            }
        }
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
                p.getBoundingBox().inflate(LOCK_RANGE), c -> validTarget(p, c) && !(c instanceof Player))) {
            Vec3 to = e.getBoundingBox().getCenter().subtract(eye);
            double dist = to.length();
            if (dist < 0.05 || dist > LOCK_RANGE) continue;
            double dot = to.scale(1.0 / dist).dot(dir);
            if (dot < 0.82 && !(dist <= 4.0 && dot >= 0.45)) continue;
            double score = (1.0 - dot) * 18.0 + dist * 0.35;
            if (score < bestScore) { bestScore = score; best = e; }
        }
        return best != null ? best.getId() : -1;
    }

    private static boolean startTargetStrike(ServerPlayer p, ComboState cs, int targetId) {
        long now = p.level().getGameTime();
        UUID id = p.getUUID();
        if (now < NEXT_PUNCH.getOrDefault(id, 0L)) return false;
        if (!(p.level().getEntity(targetId) instanceof LivingEntity target) || !validTarget(p, target)) return false;
        Vec3 from = bodyCenter(p), to = bodyCenter(target);
        double dist = from.distanceTo(to);
        if (dist > REQUEST_RANGE || !clearPath(p, from, to)) return false;
        cs.lastTargetId = targetId;
        boolean playerTarget = target instanceof Player;

        if (dist <= 2.8) {
            if (playerTarget) {
                // PvP: no flank teleport / guaranteed poke. Only a legitimately in-reach punch lands; otherwise dash in.
                if (inStrikeRange(p, target) && canSee(p, target)) {
                    punch(p, target);
                    return true;
                }
            } else {
                zipFlankAndPunch(p, cs, target);
                return true;
            }
        }
        int ord = Mth.clamp(Quicksilver.gear(p).tier, 1, 6);
        double speed = Mth.clamp(dist * 0.55, 1.60 + 0.35 * ord, 2.45 + 0.38 * ord);
        int maxTicks = Mth.clamp(Mth.ceil(dist / Math.min(speed, 1.8)) + 3, 4, 12);
        Vec3 vel = to.subtract(from).normalize().scale(speed);
        NEXT_PUNCH.put(id, now + PUNCH_COOLDOWN);
        // PvP: "to" was sampled at the instant left-click was used and is NEVER re-aimed, so the target can sidestep.
        DASHES.put(id, new Dash(targetId, p.position(), speed, playerTarget ? dist + 2.0 : LOCK_RANGE + 2.0,
                now, maxTicks, playerTarget, vel));
        applyImpulse(p, vel);
        QuicksilverNet.sendDashSync(p, (byte) 3, vel, maxTicks);
        return true;
    }

    private static void zipFlankAndPunch(ServerPlayer p, ComboState cs, LivingEntity target) {
        Vec3 diff = target.position().subtract(p.position());
        Vec3 horiz = new Vec3(diff.x, 0, diff.z);
        Vec3 fwd = horiz.lengthSqr() > 1e-4 ? horiz.normalize() : p.getLookAngle().multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(-fwd.z, 0, fwd.x);
        boolean right = (cs.flankRight = !cs.flankRight);
        double standoff = Math.max(1.25, target.getBbWidth() * 0.65 + 0.65);
        Vec3 cand = target.position().subtract(fwd.scale(standoff * 0.65)).add(side.scale((right ? 1.0 : -1.0) * standoff * 0.75));
        if (clearPath(p, bodyCenter(p), cand.add(0, p.getBbHeight() * 0.5, 0))
                && p.serverLevel().noCollision(p, p.getBoundingBox().move(cand.subtract(p.position())))) {
            p.teleportTo(cand.x, cand.y, cand.z);
        }
        punch(p, target);
    }

    private static void applyImpulse(ServerPlayer p, Vec3 vel) {
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        UUID id = p.getUUID();
        long now = p.level().getGameTime();

        // Settle any pre-impact deferred hits whose 0.5s window elapsed without a Left-Click strike landing
        StrikeGuard guard = GUARDS.get(id);
        if (guard != null) {
            if (guard.level != p.serverLevel()) {
                guard.deferred.clear();
                guard.level = p.serverLevel();
            } else if (!guard.deferred.isEmpty()) {
                for (var h : guard.pollExpired(now)) {
                    if (p.isAlive() && !p.isRemoved()) {
                        guard.replaying = true;
                        try { p.hurt(h.source(), h.amount()); }
                        finally { guard.replaying = false; }
                    }
                }
            }
            if (guard.deferred.isEmpty() && !guard.isImmune(now)) GUARDS.remove(id);
        }

        // Crouch-start charging hold: keep grounded (Photon renders the coiling energy rings)
        Long chargeStart = CHARGE_START.get(id);
        if (chargeStart != null) {
            if (!canPowerAct(p) || !p.onGround() || p.isInWater() || p.getAbilities().flying) {
                CHARGE_START.remove(id);
            } else {
                Vec3 v = p.getDeltaMovement();
                p.setDeltaMovement(0.0, Math.min(0.0, v.y), 0.0);
                p.hurtMarked = true;
            }
        }

        // Explosive burst sprint with decaying speed & decaying turn resistance (strictly horizontal!)
        Burst burst = BURSTS.get(id);
        if (burst != null) {
            if (!canPowerAct(p) || p.horizontalCollision || p.isInWater() || p.isShiftKeyDown() || burst.ticksLeft <= 0) {
                BURSTS.remove(id);
                QuicksilverNet.sendDashSync(p, (byte) 5, Vec3.ZERO, 0);
            } else {
                double decay = (double) burst.ticksLeft / burst.totalTicks;
                Vec3 want = p.getLookAngle().multiply(1.0, 0.0, 1.0);
                if (want.lengthSqr() > 1e-6) burst.dir = stepBurstDir(burst.dir, want.normalize(), decay);
                double spd = burstSpeedAt(burst.peakSpeed, decay);
                Vec3 cur = p.getDeltaMovement();
                p.setSprinting(true);
                p.setDeltaMovement(burst.dir.x * spd, Math.min(0.0, cur.y), burst.dir.z * spd);
                p.fallDistance = 0f;
                p.hurtMarked = true;
                if (--burst.ticksLeft <= 0) BURSTS.remove(id);
            }
        }

        ComboState cs = COMBOS.get(id);
        if (cs != null && cs.remaining < MAX_COMBO_DASHES && now >= cs.recoveryUntil && now >= cs.resetAt && !DASHES.containsKey(id)) {
            cs.remaining = MAX_COMBO_DASHES;
            cs.lastTargetId = -1;
            syncCombo(p, cs, now);
        }

        Dash dash = DASHES.get(id);
        if (dash == null) return;
        if (!canStrike(p)) { endDash(p, id, false); return; }

        Vec3 segStart = dash.prevPos.add(0, p.getBbHeight() * 0.5, 0), segEnd = bodyCenter(p);
        dash.prevPos = p.position();

        if (!(p.serverLevel().getEntity(dash.targetId) instanceof LivingEntity target) || !validTarget(p, target)) {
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
            if (dash.playerTarget) {
                // PvP: only a genuinely in-reach hit lands — no loose-reach forgiveness at the end of the dash.
                if (inStrikeRange(p, target) && canSee(p, target)) punch(p, target);
            } else if (inLooseReach(p, target) && canSee(p, target)) {
                punch(p, target);
            }
            endDash(p, id, false);
            return;
        }
        if (dash.playerTarget) {
            // Straight-line commitment toward the cast-time spot (no re-aiming): a moving player can sidestep it.
            applyImpulse(p, dash.frozenVel);
            return;
        }
        Vec3 aim = bodyCenter(target);
        if (!clearPath(p, segEnd, aim)) { endDash(p, id, false); return; }
        Vec3 diff = aim.subtract(segEnd);
        double rem = diff.length();
        Vec3 dir = rem > 1e-4 ? diff.scale(1.0 / rem) : p.getLookAngle();
        applyImpulse(p, dir.scale(Math.min(dash.chaseSpeed, Math.max(0.85, rem * 0.85))));
    }

    private static void endDash(ServerPlayer p, UUID id, boolean struck) {
        DASHES.remove(id);
        if (!struck) {
            p.setDeltaMovement(p.getDeltaMovement().scale(0.30));
            p.hurtMarked = true;
        }
    }

    private static void punch(ServerPlayer p, LivingEntity target) {
        long now = p.level().getGameTime();
        // PvP: left-clicking another PLAYER never grants strike invulnerability (±0.5s guard stays PvE-only).
        if (!(target instanceof Player)) {
            StrikeGuard guard = GUARDS.computeIfAbsent(p.getUUID(), k -> new StrikeGuard());
            guard.level = p.serverLevel();
            guard.onImpact(now); // forgive pre-0.5s deferred hits & grant post-0.5s invulnerability
        }

        float damage = (float) (5.0 + Quicksilver.gear(p).tier * 0.9);
        p.swing(InteractionHand.MAIN_HAND, true);
        QuicksilverNet.sendDashSync(p, (byte) 2, Vec3.ZERO, 6);
        target.invulnerableTime = 0; // speedster flurry bypasses vanilla 10-tick hit i-frames
        if (target.hurt(p.damageSources().playerAttack(p), damage)) {
            Vec3 flat = new Vec3(target.getX() - p.getX(), 0, target.getZ() - p.getZ());
            if (flat.lengthSqr() < 1e-4) flat = p.getLookAngle().multiply(1, 0, 1);
            Vec3 dir = flat.lengthSqr() > 1e-6 ? flat.normalize() : new Vec3(1, 0, 0);
            target.knockback(0.12, dir.x, dir.z);
            target.hurtMarked = true;
            ServerLevel lvl = p.serverLevel();
            lvl.playSound(null, target.blockPosition(), SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.75f, 1.35f);
        }
        Vec3 v = p.getDeltaMovement();
        applyImpulse(p, new Vec3(v.x * 0.12, Math.max(-0.02, v.y * 0.12) + 0.04, v.z * 0.12));
        NEXT_PUNCH.put(p.getUUID(), p.level().getGameTime() + PUNCH_COOLDOWN);
    }

    private static Vec3 bodyCenter(Entity e) { return e.position().add(0, e.getBbHeight() * 0.5, 0); }
    private static boolean sweptHit(Vec3 a, Vec3 b, LivingEntity t) {
        AABB box = t.getBoundingBox().inflate(1.25);
        return box.contains(a) || box.contains(b) || box.clip(a, b).isPresent();
    }

    private static boolean inStrikeRange(ServerPlayer p, LivingEntity t) {
        double reach = 1.65 + t.getBbWidth() * 0.5;
        double horiz = Math.hypot(t.getX() - p.getX(), t.getZ() - p.getZ());
        boolean vOverlap = p.getBoundingBox().maxY >= t.getBoundingBox().minY - 0.45
                && p.getBoundingBox().minY <= t.getBoundingBox().maxY + 0.55;
        return (horiz <= reach && vOverlap) || p.getBoundingBox().inflate(0.65).intersects(t.getBoundingBox());
    }

    private static boolean inLooseReach(ServerPlayer p, LivingEntity t) {
        double reach = 2.6 + t.getBbWidth() * 0.5;
        return p.getEyePosition().distanceToSqr(bodyCenter(t)) <= reach * reach;
    }

    private static boolean clearPath(Player p, Vec3 from, Vec3 to) {
        return p.level().clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p)).getType() == HitResult.Type.MISS;
    }

    private static boolean canSee(Player p, LivingEntity e) {
        return p.hasLineOfSight(e) && (clearPath(p, p.getEyePosition(), e.getEyePosition())
                || clearPath(p, p.getEyePosition(), e.getBoundingBox().getCenter()));
    }

    private static boolean validTarget(ServerPlayer p, LivingEntity e) {
        if (e == null || e == p || !e.isAlive() || e.isRemoved() || e.isSpectator()
                || !e.isPickable() || e.isInvulnerable() || e.isInvisible()
                || e instanceof ArmorStand || p.isAlliedTo(e) || p.isPassengerOfSameVehicle(e)) return false;
        if (e instanceof TamableAnimal t && p.getUUID().equals(t.getOwnerUUID())) return false;
        if (e instanceof Player q && (q.isCreative() || !p.canHarmPlayer(q)
                || (p.getServer() != null && !p.getServer().isPvpAllowed()))) return false;
        return canSee(p, e);
    }

    /** ±0.5s invulnerability around Left-Click strike impact (predictive pre-0.5s deferral + post-0.5s immunity). */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onPlayerAttacked(LivingAttackEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        if (e.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        UUID id = p.getUUID();
        long now = p.serverLevel().getGameTime();
        StrikeGuard guard = GUARDS.get(id);
        if (guard != null) {
            if (guard.replaying) return;
            if (guard.level == p.serverLevel() && guard.isImmune(now)) {
                e.setCanceled(true);
                return;
            }
        }
        if (canPredictStrikeImpact(p, id, now)) {
            if (guard == null) guard = GUARDS.computeIfAbsent(id, k -> new StrikeGuard());
            guard.level = p.serverLevel();
            guard.defer(e.getSource(), e.getAmount(), now);
            e.setCanceled(true);
        }
    }

    private static boolean canPredictStrikeImpact(ServerPlayer p, UUID id, long now) {
        if (!canStrike(p) || !p.getMainHandItem().isEmpty() || CHARGE_START.containsKey(id)) return false;
        Dash dash = DASHES.get(id);
        if (dash != null) return !dash.playerTarget; // dashing at a player = zero invulnerability
        ComboState cs = COMBOS.get(id);
        if (cs != null && cs.recoveryUntil - now >= STRIKE_IMMUNE_TICKS) return false;
        // Only nearby PvE targets count as "about to strike": players nearby never trigger predictive invulnerability.
        return !p.serverLevel().getEntitiesOfClass(LivingEntity.class,
                p.getBoundingBox().inflate(LOCK_RANGE), c -> validTarget(p, c) && !(c instanceof Player)).isEmpty();
    }

    /** Suppress vanilla bare-handed punch on Gear 2+ when attacking an entity so Left-Click combo never double-hits. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onVanillaAttack(AttackEntityEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && canStrike(p) && p.getMainHandItem().isEmpty() && !p.isShiftKeyDown()) {
            e.setCanceled(true);
        }
    }

    private static void clear(UUID id) {
        DASHES.remove(id); COMBOS.remove(id); NEXT_PUNCH.remove(id);
        CHARGE_START.remove(id); BURSTS.remove(id); GUARDS.remove(id);
    }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity().getUUID()); }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone e) { clear(e.getOriginal().getUUID()); }
}
