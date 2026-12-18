package dev.xgeneration.storm;

import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server-owned, charged aerial dash. Existing flight settings are never modified. */
final class StormThunderDash {
    private static final Map<ServerPlayer, Dash> ACTIVE = new WeakHashMap<>();
    private static final double DRAIN_PER_TICK = .9;
    private static final double EPSILON = .0001;
    private static final int TRAIL_INTERVAL = 2;
    private static final Set<RelativeMovement> KEEP_LOOK = Set.of(RelativeMovement.X_ROT, RelativeMovement.Y_ROT);

    private static final class Dash {
        final ServerLevel level;
        final double speed;
        final float damage;
        final float visualCharge;
        Vec3 last, trailHead;
        long nextTrailFx;
        boolean liftAtLaunch;
        boolean launched;

        Dash(ServerPlayer player, int chargeTicks) {
            level = player.serverLevel();
            double charge = Math.max(0, Math.min(StormRight.THUNDER_LIMIT, chargeTicks)) / (double) StormRight.THUNDER_LIMIT;
            speed = .90 + .65 * charge;
            damage = (float) (6 + 8 * charge);
            visualCharge = (float) charge;
            last = player.position();
            trailHead = player.getBoundingBox().getCenter();
            nextTrailFx = level.getGameTime();
            liftAtLaunch = player.onGround();
        }
    }

    private StormThunderDash() {}

    static boolean active(ServerPlayer player) {
        return ACTIVE.containsKey(player);
    }

    static boolean start(ServerPlayer player, int chargeTicks) {
        if (active(player) || !ready(player) || !Float.isFinite(player.getYRot())) return false;
        Dash dash = new Dash(player, chargeTicks);
        ACTIVE.put(player, dash);
        if (Float.isFinite(player.getXRot())) {
            StormInfusionFx.emit(dash.level, StormInfusionFx.Kind.DASH_START, player.getId(),
                    dash.trailHead, player.getLookAngle(), dash.visualCharge);
        }
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.TRIDENT_RIPTIDE_2,
                SoundSource.PLAYERS, .7f, 1.3f);
        return true;
    }

    static void stop(ServerPlayer player) {
        Dash dash = ACTIVE.remove(player);
        if (dash != null && dash.launched && player.level() == dash.level
                && player.position().distanceToSqr(dash.last) < 4) {
            player.setDeltaMovement(Vec3.ZERO);
            player.hurtMarked = true;
            player.resetFallDistance();
        }
    }

    private static boolean ready(ServerPlayer player) {
        return Storm.powered(player) && Storm.infused(player) && !StormParalysis.active(player) && !player.isRemoved() && !player.isShiftKeyDown() && !player.isPassenger()
                && !player.isVehicle() && !player.isSleeping() && !player.isFallFlying()
                && !player.isInWaterOrBubble() && !player.isInLava();
    }

    static void tick(ServerPlayer player) {
        Dash dash = ACTIVE.get(player);
        if (dash == null) return;
        Vec3 feet = player.position();
        if (player.level() != dash.level || !ready(player) || feet.distanceToSqr(dash.last) >= 4
                || !StormEnergy.spend(player, DRAIN_PER_TICK)) {
            stop(player);
            return;
        }

        // Re-read yaw AND pitch on every server tick. Charge sets speed, not heading.
        Vec3 heading = player.getLookAngle();
        if (!Double.isFinite(heading.x) || !Double.isFinite(heading.y) || !Double.isFinite(heading.z)) {
            stop(player);
            return;
        }
        double lift = !dash.launched && dash.liftAtLaunch && heading.y>=-.05 ? .34 : 0;
        // Keep a horizontal dash airborne even if client gravity nudges the player between steps.
        double correction = Math.max(-.3,Math.min(.3,dash.last.y-feet.y));
        Vec3 motion = heading.scale(dash.speed).add(0,lift+correction,0);
        AABB body = player.getBoundingBox(), swept = body.expandTowards(motion);
        if (!loaded(dash.level, swept)
                || !dash.level.getWorldBorder().isWithinBounds(swept)
                || swept.minY < dash.level.getMinBuildHeight() || swept.maxY >= dash.level.getMaxBuildHeight()) {
            stop(player);
            return;
        }

        Vec3 center = body.getCenter();
        double limit = Double.POSITIVE_INFINITY;
        for (var shape : dash.level.getBlockCollisions(player, swept.deflate(EPSILON))) {
            for (AABB block : shape.toAabbs()) {
                limit = Math.min(limit, entry(center, motion, expand(block, body)));
            }
        }

        LivingEntity hit = null;
        for (LivingEntity target : dash.level.getEntitiesOfClass(LivingEntity.class, swept.inflate(EPSILON),
                e -> e != player && e.isAlive() && e.isPickable() && !e.isSpectator())) {
            AABB targetBox = target.getBoundingBox();
            if (targetBox.getCenter().subtract(center).dot(heading) <= 0) continue;
            double t = entry(center, motion, expand(targetBox, body));
            // Cover wins ties; the frontmost entity only is contacted.
            if (t < limit) {
                hit = target;
                limit = t;
            }
        }

        double traveled = Math.min(1, Math.max(0, limit - EPSILON / motion.length()));
        if (traveled > EPSILON) {
            Vec3 end = feet.add(motion.scale(traveled));
            // A server-authoritative continuous step. Relative rotation preserves free look.
            player.connection.teleport(end.x, end.y, end.z, player.getYRot(), player.getXRot(), KEEP_LOOK);
            player.setDeltaMovement(Vec3.ZERO);
            player.resetFallDistance();
            dash.last = end;
            dash.launched = true;
            long now = dash.level.getGameTime();
            if (now >= dash.nextTrailFx) {
                Vec3 next = center.add(end.subtract(feet));
                Vec3 previous = center.subtract(dash.trailHead);
                // Bridge normal two-tick samples. At a sharp turn, don't draw a diagonal
                // wake across the corner the player actually steered around.
                Vec3 origin = previous.lengthSqr() <= .00001
                        || (previous.lengthSqr() <= 9 && previous.normalize().dot(heading) >= .72)
                        ? dash.trailHead : center;
                StormInfusionFx.emit(dash.level, StormInfusionFx.Kind.DASH_STEP, player.getId(),
                        origin, next, dash.visualCharge);
                dash.trailHead = next;
                dash.nextTrailFx = now + TRAIL_INTERVAL;
            }
        }

        if (hit != null) {
            if (Storm.valid(player, hit) && (!(hit instanceof Player) || player.server.isPvpAllowed())) {
                var source = player.damageSources().indirectMagic(player, player);
                if (!hit.isInvulnerableTo(source)) {
                    hit.hurt(source, dash.damage);
                    if (hit.isAlive()) StormParalysis.apply(hit);
                }
                Vec3 impact = hit.getBoundingBox().getCenter();
                StormInfusionFx.emit(dash.level, StormInfusionFx.Kind.DASH_HIT, player.getId(),
                        impact, heading, dash.visualCharge);
                dash.level.playSound(null, hit.blockPosition(), SoundEvents.TRIDENT_THUNDER,
                        SoundSource.PLAYERS, .45f, 1.6f);
            }
            stop(player);
        } else if (limit <= 1) {
            Vec3 impact = center.add(motion.scale(limit)).add(heading.scale(.18));
            StormInfusionFx.emit(dash.level, StormInfusionFx.Kind.DASH_HIT, player.getId(),
                    impact, heading, dash.visualCharge);
            stop(player);
        }
    }

    private static boolean loaded(ServerLevel level, AABB box) {
        return level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ),
                BlockPos.containing(box.maxX, box.maxY, box.maxZ));
    }

    private static AABB expand(AABB obstacle, AABB body) {
        // Sweep the player's center against a shape expanded by the player's half-extents.
        return obstacle.inflate(body.getXsize() * .5, body.getYsize() * .5, body.getZsize() * .5);
    }

    private static double entry(Vec3 origin, Vec3 delta, AABB obstacle) {
        // Slab intersection on the finite motion segment, handling starting overlap and t=0 contacts.
        double near = 0, far = 1;
        for (int axis = 0; axis < 3; axis++) {
            double min = axis == 0 ? obstacle.minX : axis == 1 ? obstacle.minY : obstacle.minZ;
            double max = axis == 0 ? obstacle.maxX : axis == 1 ? obstacle.maxY : obstacle.maxZ;
            double position = axis == 0 ? origin.x : axis == 1 ? origin.y : origin.z;
            double speed = axis == 0 ? delta.x : axis == 1 ? delta.y : delta.z;
            if (Math.abs(speed) < 1.e-9) {
                if (position <= min + 1.e-8 || position >= max - 1.e-8) return Double.POSITIVE_INFINITY;
                continue;
            }
            double a = (min - position) / speed, b = (max - position) / speed;
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
            if (near > far || far <= 0) return Double.POSITIVE_INFINITY;
        }
        return near;
    }
}
