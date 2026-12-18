package dev.xgeneration.shadowcat;

import dev.xgeneration.XGeneration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The phased owner can tag nearby players, each with an independent safe return path. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ShadowcatPassenger {
    private static final TagKey<Block> IMMUNE = TagKey.create(Registries.BLOCK, XGeneration.id("shadowcat_phase_immune"));
    private static final int DOUBLE_CLICK_TICKS = 10;
    private static final int RELEASE_GRACE_TICKS = 40;
    private static final double REACH = 2.5;
    private static final double REACH_SQ = REACH * REACH;
    private record Pending(ServerPlayer target, long pressedAt, boolean trackAim) {}
    private static final Map<ServerPlayer, Pending> PENDING = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> RELEASE_GRACE = new WeakHashMap<>();
    private static final Map<ServerPlayer, Group> GROUPS = new WeakHashMap<>();
    private static final class Group {
        final LinkedHashMap<ServerPlayer, Link> riders = new LinkedHashMap<>();
        Vec3 lastOwner;
        Group(ServerPlayer owner) { lastOwner = owner.position(); }
    }
    private static final class Link {
        final Vec3 offset;
        boolean releasedSneak;
        Link(ServerPlayer owner, ServerPlayer rider) {
            this.offset = rider.position().subtract(owner.position());
            this.releasedSneak = !rider.isShiftKeyDown();
        }
    }
    private ShadowcatPassenger() {}

    private static boolean ready(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && p.connection != null && !p.isSpectator()
                && !p.isSleeping() && !p.isPassenger() && !p.isVehicle();
    }
    private static boolean canInitiate(ServerPlayer owner) {
        return ready(owner) && Shadowcat.isOwnerActive(owner) && Shadowcat.powered(owner)
                && ShadowcatProgress.level(owner) == 2 && owner.isShiftKeyDown();
    }
    private static boolean canGrab(ServerPlayer owner, ServerPlayer rider) {
        return rider != null && rider != owner && ready(rider) && rider.level() == owner.level()
                && !Shadowcat.active(rider) && owner.distanceToSqr(rider) <= REACH_SQ && owner.hasLineOfSight(rider)
                && owner.serverLevel().getGameTime() >= RELEASE_GRACE.getOrDefault(rider, Long.MIN_VALUE);
    }

    private static void consume(PlayerInteractEvent event) {
        if (!Shadowcat.active(event.getEntity())) return;
        // Both event variants can be emitted for a single click. Neither counts toward the
        // gesture: the owning client supplies only physical USE presses via ShadowcatNet.
        event.setCancellationResult(event.getLevel().isClientSide ? InteractionResult.CONSUME : InteractionResult.FAIL);
        event.setCanceled(true);
    }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interact(PlayerInteractEvent.EntityInteract event) { consume(event); }
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interactAt(PlayerInteractEvent.EntityInteractSpecific event) { consume(event); }

    /** Server resolves the client hit ID, then validates actual proximity, facing and sight. */
    public static boolean click(ServerPlayer owner, int entityId) {
        var target = entityId > 0 ? owner.serverLevel().getEntity(entityId) : null;
        if (target instanceof ServerPlayer rider && aimingAt(owner, rider)) return click(owner, rider, true);
        PENDING.remove(owner);
        return false;
    }
    private static boolean aimingAt(ServerPlayer owner, ServerPlayer rider) {
        // Modest margin for rotation packets arriving one tick after a mouse press.
        // The true range and solid-block LOS are still checked by canGrab.
        Vec3 eye = owner.getEyePosition();
        var box = rider.getBoundingBox().inflate(.25);
        return box.contains(eye) || box.clip(eye, eye.add(owner.getLookAngle().scale(REACH + .45))).isPresent();
    }

    /** Validated gameplay helper for server-side inputs that already resolved a target. */
    public static boolean click(ServerPlayer owner, ServerPlayer rider) { return click(owner, rider, false); }

    /** Counts just the distinct server-side press, not hands, variants or held-button repeats. */
    private static boolean click(ServerPlayer owner, ServerPlayer rider, boolean trackAim) {
        if (!canInitiate(owner) || !canGrab(owner, rider)) {
            PENDING.remove(owner);
            return false;
        }
        long now = owner.serverLevel().getGameTime();
        var pending = PENDING.get(owner);
        if (pending != null && pending.pressedAt() == now) {
            // A duplicate or two packets in one server tick cannot complete the gesture.
            if (pending.target() != rider) PENDING.remove(owner);
            return false;
        }
        if (pending == null || pending.target() != rider || now < pending.pressedAt()
                || now - pending.pressedAt() > DOUBLE_CLICK_TICKS) {
            PENDING.put(owner, new Pending(rider, now, trackAim));
            return false;
        }
        PENDING.remove(owner);
        if (!Shadowcat.beginPassenger(rider, owner)) return false;
        var group = GROUPS.computeIfAbsent(owner, Group::new);
        group.riders.put(rider, new Link(owner, rider));
        return true;
    }

    /** A fresh phase starts with no uncompleted button gesture from the previous phase. */
    public static void start(ServerPlayer owner) { PENDING.remove(owner); }

    /** Immutable order in which the owner tagged companions. */
    public static List<ServerPlayer> partners(ServerPlayer owner) {
        var group = GROUPS.get(owner);
        if (group == null) return List.of();
        return group.riders.keySet().stream().filter(rider -> Shadowcat.isPassengerOf(rider, owner)).toList();
    }
    public static ServerPlayer partner(ServerPlayer owner) {
        var group = GROUPS.get(owner);
        if (group != null) for (ServerPlayer rider : group.riders.keySet()) {
            if (Shadowcat.isPassengerOf(rider, owner)) return rider;
        }
        return null;
    }
    /** Called after tick(owner) for energy billing; stale or settled phase sources never count. */
    public static int passengerCount(ServerPlayer owner) {
        var group = GROUPS.get(owner);
        int count = 0;
        if (group != null) for (ServerPlayer rider : group.riders.keySet()) {
            if (Shadowcat.isPassengerOf(rider, owner)) count++;
        }
        return count;
    }
    public static void tick(ServerPlayer owner) {
        var pending = PENDING.get(owner);
        if (pending != null && (!canInitiate(owner) || !canGrab(owner, pending.target())
                || pending.trackAim() && !aimingAt(owner, pending.target())
                || owner.serverLevel().getGameTime() - pending.pressedAt() > DOUBLE_CLICK_TICKS))
            PENDING.remove(owner);
        var group = GROUPS.get(owner);
        if (group == null) return;
        Vec3 now = owner.position();
        // Owner cancellation, dimension changes and discontinuous moves release everyone.
        // Never drag someone through an unrelated teleport.
        if (!ready(owner) || !Shadowcat.isOwnerActive(owner) || ShadowcatProgress.level(owner) != 2
                || now.distanceToSqr(group.lastOwner) > 2.25) { stop(owner); return; }
        double ownerDy = now.y - group.lastOwner.y;
        // Only a server-accepted phase step authorizes carrying riders through floor or ceiling.
        boolean vertical = Math.abs(ownerDy) > 1.0e-6 && ShadowcatDive.ownerDisplaced(owner, ownerDy);
        group.lastOwner = now;
        var links = group.riders.entrySet().iterator();
        while (links.hasNext()) {
            var entry = links.next();
            ServerPlayer rider = entry.getKey();
            if (follow(owner, rider, entry.getValue(), now, vertical ? ownerDy : 0)) continue;
            links.remove();
            release(owner, rider);
        }
        if (group.riders.isEmpty()) GROUPS.remove(owner);
    }
    private static boolean follow(ServerPlayer owner, ServerPlayer rider, Link link, Vec3 now, double verticalDy) {
        if (!ready(rider) || owner.level() != rider.level() || !Shadowcat.isPassengerOf(rider, owner)) return false;
        if (!rider.isShiftKeyDown()) link.releasedSneak = true;
        if (rider.isShiftKeyDown() && link.releasedSneak) {
            RELEASE_GRACE.put(rider, rider.serverLevel().getGameTime() + RELEASE_GRACE_TICKS);
            return false;
        }

        Vec3 target = now.add(link.offset);
        if (rider.position().distanceToSqr(target) > 4.0 || !reachable(rider, target, verticalDy)) return false;
        if (rider.position().distanceToSqr(target) > 0.0004) {
            rider.connection.teleport(target.x, target.y, target.z, rider.getYRot(), rider.getXRot(), RelativeMovement.ROTATION);
            if (verticalDy != 0) rider.setDeltaMovement(Vec3.ZERO);
            rider.resetFallDistance();
        }
        return true;
    }
    // The two paths are parallel, not identical. Resolve the passenger's own sweep too: a
    // protected wall or a low ceiling beside Kitty must not become a way into a restricted room.
    private static boolean reachable(ServerPlayer rider, Vec3 target, double verticalDy) {
        if (!Shadowcat.canOccupy(rider, target)) return false;
        AABB box = rider.getBoundingBox();
        Vec3 delta = target.subtract(rider.position());
        AABB end = box.move(delta).deflate(1.0e-6);
        var level = rider.serverLevel();
        for (BlockPos pos : BlockPos.betweenClosed(
                BlockPos.containing(end.minX - 1, end.minY - 1, end.minZ - 1),
                BlockPos.containing(end.maxX + 1, end.maxY + 1, end.maxZ + 1))) {
            if (!level.hasChunkAt(pos)) continue;
            var state = level.getBlockState(pos);
            if (!state.is(IMMUNE)) continue;
            for (AABB part : state.getCollisionShape(level, pos, CollisionContext.of(rider)).toAabbs()) {
                if (part.move(pos).intersects(end)) return false;
            }
        }
        if (verticalDy != 0 && Math.abs(delta.y) > 1.0e-6) {
            if (delta.y * verticalDy < 0) return false;
            double allowedY = ShadowcatMovement.resolveFollowerVertical(rider, box, delta.y);
            if (!Double.isFinite(allowedY) || Math.abs(allowedY - delta.y) > 1.0e-5) return false;
            // For a mixed diagonal step, validate the same Y-then-X/Z sweep as normal phase.
            Vec3 horizontal = new Vec3(delta.x, 0, delta.z);
            if (horizontal.lengthSqr() <= 1.0e-12) return true;
            Vec3 allowed = ShadowcatMovement.resolve(rider, box.move(0, allowedY, 0), horizontal);
            return allowed != null && allowed.distanceToSqr(horizontal) < 1.0e-10;
        }
        if (delta.horizontalDistanceSqr() > 1.0e-12) {
            Vec3 allowed = ShadowcatMovement.resolve(rider, box, delta);
            return allowed != null && allowed.distanceToSqr(delta) < 1.0e-10;
        }
        if (Math.abs(delta.y) < 1.0e-6) return true;
        AABB sweep = box.expandTowards(delta);
        var shapes = new java.util.ArrayList<>(level.getEntityCollisions(rider, sweep));
        level.getBlockCollisions(rider, sweep).forEach(shapes::add);
        return Math.abs(Shapes.collide(Direction.Axis.Y, box, shapes, delta.y) - delta.y) < 1.0e-5;
    }

    /** Each rider is resolved against their own clear location, never the owner's or another rider's. */
    private static void release(ServerPlayer owner, ServerPlayer rider) {
        if (Shadowcat.isPassengerOf(rider, owner)) Shadowcat.endPassenger(rider);
    }
    public static void stop(ServerPlayer owner) {
        PENDING.remove(owner);
        var group = GROUPS.remove(owner);
        if (group != null) for (ServerPlayer rider : group.riders.keySet()) release(owner, rider);
    }
    private static void forget(ServerPlayer p) {
        PENDING.entrySet().removeIf(e -> e.getValue().target() == p);
        stop(p);
        for (ServerPlayer owner : List.copyOf(GROUPS.keySet())) {
            var group = GROUPS.get(owner);
            if (group == null || group.riders.remove(p) == null) continue;
            if (group.riders.isEmpty()) GROUPS.remove(owner);
            release(owner, p);
        }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) forget(p);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) forget(p);
    }
    @SubscribeEvent(priority = EventPriority.LOWEST) public static void death(LivingDeathEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) forget(p);
    }
}
