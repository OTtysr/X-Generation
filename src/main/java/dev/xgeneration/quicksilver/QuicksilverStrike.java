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
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Server-owned Left-Click speedster 4-dash combo (no charge windup):
 * Hold Left-Click to fire up to 4 consecutive dashes/strikes, followed by a recovery cooldown.
 * Strictly range-capped (14 blocks lock, 7.6..13.1 blocks free dash), air-free-dash limited until landing,
 * tunnel-proof swept hits, close-range flank-blitz, and strict wall line-of-sight.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverStrike {
    public static final double LOCK_RANGE = 14.0;
    public static final int MAX_COMBO_DASHES = 4;
    public static final int RECOVERY_TICKS = 16; // 0.8s post-combo recovery after all 4 dashes
    private static final double REQUEST_RANGE = LOCK_RANGE + 2.0;
    private static final int COMBO_IDLE_RESET_TICKS = 24;
    private static final int PUNCH_COOLDOWN = 4;

    private static final Map<UUID, Dash> DASHES = new HashMap<>();
    private static final Map<UUID, ComboState> COMBOS = new HashMap<>();
    private static final Map<UUID, Long> NEXT_PUNCH = new HashMap<>();
    private static final Map<UUID, Boolean> AIR_USED = new HashMap<>();

    private static final class ComboState {
        int remaining = MAX_COMBO_DASHES;
        long recoveryUntil;
        long resetAt;
        int lastTargetId = -1;
        boolean flankRight;
    }

    private static final class Dash {
        final int targetId, maxTicks;
        final Vec3 startPos, fixedVel;
        final double chaseSpeed, maxDist;
        final long startTick;
        Vec3 prevPos;

        Dash(int targetId, Vec3 startPos, Vec3 fixedVel, double chaseSpeed, double maxDist, long startTick, int maxTicks) {
            this.targetId = targetId;
            this.startPos = this.prevPos = startPos;
            this.fixedVel = fixedVel;
            this.chaseSpeed = chaseSpeed;
            this.maxDist = maxDist;
            this.startTick = startTick;
            this.maxTicks = maxTicks;
        }
    }

    private QuicksilverStrike() {}

    private static double freeDashSpeed(int ord) { return 1.45 + 0.24 * Mth.clamp(ord, 0, 6); }
    private static int freeDashTicks(int ord) { return 4 + Mth.clamp(ord, 0, 6) / 3; }
    private static double maxFreeDashDist(int ord) { return 6.5 + 1.1 * Mth.clamp(ord, 0, 6); }

    private static boolean canAct(ServerPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isPassenger() && Quicksilver.powered(p)
                && Quicksilver.gear(p).ordinal() >= Quicksilver.Gear.STRIDE.ordinal()
                && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    /** kind=0: hold-left-click dash/strike (up to 4 in a row, then RECOVERY_TICKS cooldown). */
    public static void request(ServerPlayer p, byte kind, int targetId, Vec3 lookDir) {
        if (kind != 0 || !canAct(p)) return;
        UUID id = p.getUUID();
        if (DASHES.containsKey(id)) return;
        long now = p.level().getGameTime();
        ComboState cs = COMBOS.computeIfAbsent(id, k -> new ComboState());
        if (now < cs.recoveryUntil) {
            syncCombo(p, cs, now);
            return;
        }
        if (cs.remaining <= 0 || (cs.remaining < MAX_COMBO_DASHES && now >= cs.resetAt)) {
            cs.remaining = MAX_COMBO_DASHES;
            cs.lastTargetId = -1;
        }
        int resolved = resolveAssistTarget(p, cs, targetId, lookDir);
        boolean launched = resolved >= 0 ? startTargetStrike(p, cs, resolved) : startFreeDash(p, lookDir);
        if (launched) {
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
        Vec3 dir = (lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4)
                ? lookDir.normalize() : p.getLookAngle().normalize();
        Vec3 eye = p.getEyePosition();

        if (cs.lastTargetId >= 0 && p.level().getEntity(cs.lastTargetId) instanceof LivingEntity prev
                && validTarget(p, prev)) {
            double d = p.position().distanceTo(prev.position());
            if (d <= 6.5 || (d <= LOCK_RANGE && dir.dot(prev.getBoundingBox().getCenter().subtract(eye).normalize()) >= 0.55)) {
                return cs.lastTargetId;
            }
        }
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
                p.getBoundingBox().inflate(LOCK_RANGE), c -> validTarget(p, c))) {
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

        if (dist <= 2.8) {
            zipFlankAndPunch(p, cs, target);
            return true;
        }
        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        double speed = Mth.clamp(dist * 0.55, 1.60 + 0.35 * ord, 2.45 + 0.38 * ord);
        int maxTicks = Mth.clamp(Mth.ceil(dist / Math.min(speed, 1.8)) + 3, 4, 12);
        Vec3 vel = to.subtract(from).normalize().scale(speed);
        NEXT_PUNCH.put(id, now + PUNCH_COOLDOWN);
        DASHES.put(id, new Dash(targetId, p.position(), null, speed, LOCK_RANGE + 2.0, now, maxTicks));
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
            p.serverLevel().sendParticles(ParticleTypes.CLOUD, cand.x, cand.y + 0.5, cand.z, 4, 0.2, 0.2, 0.2, 0.02);
        }
        punch(p, target);
    }

    private static boolean startFreeDash(ServerPlayer p, Vec3 lookDir) {
        UUID id = p.getUUID();
        if (!p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
            return false;
        }
        Vec3 dir = (lookDir != null && Double.isFinite(lookDir.x) && lookDir.lengthSqr() > 1e-4) ? lookDir : p.getLookAngle();
        dir = dir.lengthSqr() < 1e-6 ? new Vec3(0, 0, 1) : dir.normalize();
        Vec3 c = bodyCenter(p);
        if (!clearPath(p, c, c.add(dir.scale(0.85)))) return false;

        int ord = Mth.clamp(Quicksilver.gear(p).ordinal(), 0, 6);
        int ticks = freeDashTicks(ord);
        Vec3 vel = dir.scale(freeDashSpeed(ord));
        DASHES.put(id, new Dash(-1, p.position(), vel, 0, maxFreeDashDist(ord), p.level().getGameTime(), ticks));
        if (!p.onGround() || dir.y > 0.12) {
            AIR_USED.put(id, true);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
        }
        applyImpulse(p, vel);
        QuicksilverNet.sendDashSync(p, (byte) 0, vel, ticks);
        p.serverLevel().sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.3, p.getZ(), 7, 0.25, 0.2, 0.25, 0.03);
        return true;
    }

    private static void applyImpulse(ServerPlayer p, Vec3 vel) {
        p.stopUsingItem();
        p.setDeltaMovement(vel);
        p.fallDistance = 0f;
        p.hurtMarked = true;
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (!(event.player instanceof ServerPlayer p)) return;
        UUID id = p.getUUID();
        if (event.phase == TickEvent.Phase.START) {
            Dash active = DASHES.get(id);
            if (active != null && active.targetId < 0 && p.isAlive()) {
                p.setDeltaMovement(active.fixedVel);
                p.fallDistance = 0f;
            }
            return;
        }
        if (event.phase != TickEvent.Phase.END) return;
        long now = p.level().getGameTime();
        if (p.onGround() && Boolean.TRUE.equals(AIR_USED.get(id))) {
            AIR_USED.put(id, false);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 0);
        }
        ComboState cs = COMBOS.get(id);
        if (cs != null && cs.remaining < MAX_COMBO_DASHES && now >= cs.recoveryUntil && now >= cs.resetAt && !DASHES.containsKey(id)) {
            cs.remaining = MAX_COMBO_DASHES;
            cs.lastTargetId = -1;
            syncCombo(p, cs, now);
        }

        Dash dash = DASHES.get(id);
        if (dash == null) return;
        if (!canAct(p)) { endDash(p, id, false); return; }

        Vec3 segStart = dash.prevPos.add(0, p.getBbHeight() * 0.5, 0), segEnd = bodyCenter(p);
        dash.prevPos = p.position();

        if (dash.targetId < 0) {
            LivingEntity swept = findSweptEnemy(p, segStart, segEnd);
            if (swept != null && now >= NEXT_PUNCH.getOrDefault(id, 0L)) {
                if (cs != null) cs.lastTargetId = swept.getId();
                punch(p, swept);
                endDash(p, id, true);
                return;
            }
            if (p.position().distanceTo(dash.startPos) >= dash.maxDist || p.horizontalCollision
                    || now - dash.startTick >= dash.maxTicks || !clearPath(p, segEnd, segEnd.add(dash.fixedVel))) {
                endDash(p, id, false);
                return;
            }
            applyImpulse(p, dash.fixedVel);
            return;
        }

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
            if (inLooseReach(p, target) && canSee(p, target)) punch(p, target);
            endDash(p, id, false);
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
        if (!p.onGround() && !Boolean.TRUE.equals(AIR_USED.get(id))) {
            AIR_USED.put(id, true);
            QuicksilverNet.sendDashSync(p, (byte) 1, Vec3.ZERO, 1);
        }
        DASHES.remove(id);
        if (!struck) {
            p.setDeltaMovement(p.getDeltaMovement().scale(0.30));
            p.hurtMarked = true;
        }
    }

    private static void punch(ServerPlayer p, LivingEntity target) {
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
            double x = target.getX(), y = target.getY() + target.getBbHeight() * 0.58, z = target.getZ();
            lvl.sendParticles(ParticleTypes.CRIT, x, y, z, 12, 0.25, 0.28, 0.25, 0.16);
            lvl.sendParticles(ParticleTypes.SWEEP_ATTACK, x, y, z, 1, 0, 0, 0, 0);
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

    private static LivingEntity findSweptEnemy(ServerPlayer p, Vec3 a, Vec3 b) {
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (LivingEntity e : p.serverLevel().getEntitiesOfClass(LivingEntity.class,
                new AABB(a, b).inflate(1.25), c -> validTarget(p, c))) {
            if (!sweptHit(a, b, e)) continue;
            double d = a.distanceToSqr(e.getBoundingBox().getCenter());
            if (d < bestDist) { bestDist = d; best = e; }
        }
        return best;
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

    /** Suppress vanilla bare-handed punch on Gear 2+ so Left-Click dash/strike never double-hits. */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onVanillaAttack(AttackEntityEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && canAct(p) && p.getMainHandItem().isEmpty() && !p.isShiftKeyDown()) {
            e.setCanceled(true);
        }
    }

    private static void clear(UUID id) { DASHES.remove(id); COMBOS.remove(id); NEXT_PUNCH.remove(id); AIR_USED.remove(id); }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity().getUUID()); }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone e) { clear(e.getOriginal().getUUID()); }
}
