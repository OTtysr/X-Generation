package dev.xgeneration.captain;

import java.util.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import dev.xgeneration.r6.R6Transform;

import static dev.xgeneration.captain.CaptainAction.*;

/** Server-only disc path. Keep the real item in its slot even when the throw is interrupted. */
final class ShieldFlight {
    private static final int MAX_HITS = 3;
    private static final float DISC_PADDING = .28f;
    private final ServerPlayer owner;
    private final Deque<Integer> marks = new ArrayDeque<>();
    private final Set<Integer> struck = new HashSet<>();
    private Vec3 direction, aim;
    private int impacts;
    private boolean guided;
    private boolean landed;
    Vec3 point = Vec3.ZERO;
    boolean returning;

    ShieldFlight(ServerPlayer owner) { this.owner = owner; }

    boolean target(Entity e) {
        return e != owner && e instanceof LivingEntity && e.isAlive() && e.isPickable()
            && !e.isSpectator() && !owner.isAlliedTo(e) && (!(e instanceof Player other) || owner.canHarmPlayer(other));
    }

    private BlockHitResult wall(Vec3 a, Vec3 b) {
        return owner.level().clip(new ClipContext(a, b, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
    }

    LivingEntity ray(double reach, float padding) {
        Vec3 a = owner.getEyePosition();
        Vec3 b = wall(a, a.add(owner.getLookAngle().scale(reach))).getLocation();
        var hit = ProjectileUtil.getEntityHitResult(owner.level(), owner, a, b, new AABB(a,b).inflate(1), this::target, padding);
        return hit == null ? null : (LivingEntity) hit.getEntity();
    }

    int[] targets() { return marks.stream().mapToInt(Integer::intValue).toArray(); }
    void clear() { marks.clear(); }

    boolean mark() {
        if (marks.size() >= MAX_HITS) return false;
        LivingEntity entity = ray(32, .12f);
        if (entity == null || marks.contains(entity.getId())) return false;
        marks.addLast(entity.getId());
        owner.level().playSound(null, owner.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP,
            SoundSource.PLAYERS, .7f, 1 + marks.size() * .25f);
        return true;
    }

    void lock() {
        mark();
        aim = owner.getEyePosition().add(owner.getLookAngle().scale(32));
    }

    static R6Transform root(Player player) {
        // PlayerRenderer flips X and Y and rotates by 180 - body yaw before applying the player scale.
        return R6Transform.axisAngle(0, 1, 0, Math.toRadians(-player.yBodyRot))
            .compose(R6Transform.axisAngle(1, 0, 0, Math.PI))
            .withTranslation(player.getX(), player.getY() + 1.501 * .9375, player.getZ());
    }

    private Vec3 socket(CaptainAction move, int tick) {
        var local = CaptainPose.socket(move,tick,owner.getMainArm() == HumanoidArm.LEFT);
        var world = root(owner).compose(R6Transform.translation(
            local.tx() * .9375 / 16, local.ty() * .9375 / 16, local.tz() * .9375 / 16));
        return new Vec3(world.tx(), world.ty(), world.tz());
    }

    void launch() {
        Vec3 release = socket(CAST, CAST.duration);
        var obstruction = wall(owner.getEyePosition(), release);
        point = obstruction.getType() == HitResult.Type.MISS ? release : owner.getEyePosition();
        direction = aim.subtract(point).normalize();
        guided = !marks.isEmpty();
        returning = landed = false;
        impacts = 0;
        struck.clear();
    }

    private boolean eligible(Entity e) {
        return target(e) && !struck.contains(e.getId()) && (!guided || marks.getLast() == e.getId());
    }

    private EntityHitResult sweep(Vec3 stop, int age) {
        // A fully extended R6 arm can release inside a close target. Vanilla
        // AABB.clip only reports entry faces, so test that initial point once.
        if (age == 1) {
            var touching = owner.level().getEntities(owner, new AABB(point,point).inflate(DISC_PADDING), this::eligible)
                .stream().filter(e -> e.getBoundingBox().inflate(DISC_PADDING).contains(point)
                    && wall(point, e.getBoundingBox().getCenter()).getType() == HitResult.Type.MISS)
                .min(Comparator.comparingDouble(e -> e.getBoundingBox().getCenter().distanceToSqr(point)));
            if (touching.isPresent()) return new EntityHitResult(touching.get(), point);
        }
        return ProjectileUtil.getEntityHitResult(owner.level(), owner, point, stop,
            new AABB(point, stop).inflate(.6), this::eligible, DISC_PADDING);
    }

    /** One swept step. Present the last wrist-bound segment for one full tick before changing hands. */
    boolean advance(int age) {
        if (landed || age > 110) return true;
        if (age > 75 || point.distanceToSqr(owner.position()) > 48 * 48) returning = true;
        while (guided && !returning && !marks.isEmpty()) {
            Entity goal = owner.level().getEntity(marks.getLast());
            if (goal != null && target(goal)) {
                direction = goal.getBoundingBox().getCenter().subtract(point).normalize();
                break;
            }
            marks.removeLast();
        }
        if (guided && marks.isEmpty()) returning = true;
        if (returning) {
            Vec3 wrist = socket(CATCH, 0);
            Vec3 delta = wrist.subtract(point);
            landed = delta.lengthSqr() <= 2.1 * 2.1;
            point = landed ? wrist : point.add(delta.normalize().scale(2.1));
            return false;
        }

        Vec3 end = point.add(direction.scale(1.65));
        var block = wall(point, end);
        Vec3 stop = block.getLocation();
        var contact = sweep(stop, age);
        if (contact == null && block.getType() == HitResult.Type.MISS) {
            point = end;
            if (!guided && age >= 24 + impacts * 10) returning = true;
            return false;
        }
        if (contact != null) {
            var victim = contact.getEntity();
            point = contact.getLocation();
            struck.add(victim.getId());
            victim.hurt(owner.damageSources().playerAttack(owner), 9);
            if (!guided && impacts + 1 < MAX_HITS) {
                var nearby = owner.level().getEntitiesOfClass(LivingEntity.class, new AABB(point, point).inflate(9),
                    e -> target(e) && !struck.contains(e.getId()) &&
                        wall(point, e.getBoundingBox().getCenter()).getType() == HitResult.Type.MISS);
                var next = nearby.stream().min(Comparator.comparingDouble(e -> e.distanceToSqr(point))).orElse(null);
                direction = next == null ? direction.reverse() : next.getBoundingBox().getCenter().subtract(point).normalize();
            }
        } else {
            Vec3 n = Vec3.atLowerCornerOf(block.getDirection().getNormal());
            point = stop.add(n.scale(.03));
            direction = direction.subtract(n.scale(2 * direction.dot(n)));
        }
        if (guided) marks.removeLast();
        owner.level().playSound(null, point.x, point.y, point.z, SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 1, 1.4f);
        returning = ++impacts >= MAX_HITS || (guided && marks.isEmpty());
        return false;
    }
}
