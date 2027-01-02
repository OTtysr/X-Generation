package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import dev.xgeneration.forge.mixin.MagnetoLodgedArrowAccessor;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Lv2 widest flame only: melt ordinary moving Minecraft projectiles where they meet the emitted spray. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarSprayMelt {
    private SolarSprayMelt() {}

    // Broad spray uses the same range and angular spread as the ordinary damage rays.
    // Search additional approach space for projectiles that can cross the spray between ticks.
    // The additional space is only a search radius, not an effect radius.
    private static final double APPROACH = 24;
    private static final Map<ServerPlayer, Emission> EMISSIONS = SunspotLifeState.newMap();

    private record Emission(ServerLevel level, long paidTick, Vec3 origin, int hands, Vec3 left, Vec3 right) {}

    static void stop(ServerPlayer p) {
        EMISSIONS.remove(p);
    }

    /** Called only after SolarFire's validated plan and actual energy deduction. */
    static void onFire(ServerPlayer p, int hands, SolarAim.Plan plan, float focus, long now) {
        if (focus != 0f || hands == 0 || !SolarFire.mastered(p)) return;
        Emission emission = new Emission(p.serverLevel(), now, p.getEyePosition(), hands,
                plan.left().direction(), plan.right().direction());
        EMISSIONS.put(p, emission);
        sweep(p, emission, hands);
    }

    private static int validHands(ServerPlayer p, Emission emission, ServerLevel level) {
        long age = level.getGameTime() - emission.paidTick;
        // One paid fire packet covers at most the next native entity tick, not a lingering shield.
        if (emission.level != level || p.serverLevel() != level || age < 0 || age > 1
                || p.isRemoved() || p.isUsingItem() || !SolarFire.mastered(p)
                || SolarAbsorption.absorbing(p) || SolarCombat.busy(p)) return 0;
        return emission.hands & SolarFire.availableHands(p);
    }

    private static boolean meltable(ServerPlayer p, Projectile projectile) {
        if (!projectile.isAlive() || projectile.onGround()
                || projectile.getDeltaMovement().lengthSqr() <= 1e-8) return false;
        var type = projectile.getType();
        if (type != EntityType.ARROW && type != EntityType.SPECTRAL_ARROW
                && type != EntityType.SNOWBALL && type != EntityType.EGG) return false;
        if (projectile instanceof AbstractArrow arrow
                && ((MagnetoLodgedArrowAccessor) arrow).xgeneration$isInGround()) return false;
        Entity shooter = projectile.getOwner();
        return shooter == null || (shooter != p && !p.isAlliedTo(shooter) && !shooter.isAlliedTo(p)
                && !(shooter instanceof TamableAnimal pet && pet.isOwnedBy(p))
                && (!(shooter instanceof Player other) || p.canHarmPlayer(other)));
    }

    @SubscribeEvent public static void tick(TickEvent.LevelTickEvent event) {
        if (event.phase != TickEvent.Phase.START || !(event.level instanceof ServerLevel level)) return;
        for (var entry : EMISSIONS.entrySet()) {
            ServerPlayer p = entry.getKey();
            Emission emission = entry.getValue();
            if (p == null || emission.level != level) continue;
            int hands = validHands(p, emission, level);
            if (hands == 0) EMISSIONS.remove(p, emission);
            else sweep(p, emission, hands);
        }
    }

    private static void sweep(ServerPlayer p, Emission emission, int hands) {
        var level = emission.level;
        var bounds = new AABB(emission.origin, emission.origin).inflate(SolarFire.range(0) + APPROACH);
        for (var projectile : level.getEntitiesOfClass(Projectile.class, bounds, e -> meltable(p, e))) {
            Vec3 from = projectile.position(), to = from.add(projectile.getDeltaMovement());
            Vec3 contact = contact(p, emission, hands, projectile, from, to, true);
            if (contact != null) melt(level, projectile, contact);
        }
    }

    // Actual vanilla impacts also cover fast projectiles that begin beyond our nearby sweep query.
    // The hit location is the native collision-clipped segment endpoint.
    @SubscribeEvent(priority = EventPriority.NORMAL)
    public static void impact(ProjectileImpactEvent event) {
        Projectile shot = event.getProjectile();
        if (event.isCanceled() || event.getImpactResult() != ProjectileImpactEvent.ImpactResult.DEFAULT
                || !(shot.level() instanceof ServerLevel level)) return;
        Vec3 from = shot.position(), to = event.getRayTraceResult().getLocation();
        for (var entry : EMISSIONS.entrySet()) {
            ServerPlayer p = entry.getKey();
            if (p == null) continue;
            Emission emission = entry.getValue();
            int hands = validHands(p, emission, level);
            if (hands == 0 || !meltable(p, shot)) continue;
            Vec3 contact = contact(p, emission, hands, shot, from, to, false);
            if (contact == null) continue;
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.STOP_AT_CURRENT_NO_DAMAGE);
            melt(level, shot, contact);
            return;
        }
    }

    private static void melt(ServerLevel level, Projectile shot, Vec3 contact) {
        if (!shot.isAlive()) return;
        shot.discard();
        SolarMeltVisuals.emit(level, contact);
    }

    private static Vec3 contact(ServerPlayer p, Emission cast, int hands, Projectile shot,
                                Vec3 from, Vec3 to, boolean predictive) {
        double pad = Math.min(.3, Math.max(shot.getBbHeight(), shot.getBbWidth()) * .5);
        Vec3 left = (hands & SolarFire.LEFT) != 0
                ? visibleContact(p, cast, cast.left, from, to, pad) : null;
        Vec3 right = (hands & SolarFire.RIGHT) != 0
                ? visibleContact(p, cast, cast.right, from, to, pad) : null;
        Vec3 first = left == null ? right : right == null || from.distanceToSqr(left) <= from.distanceToSqr(right)
                ? left : right;
        if (first == null) return null;
        // Predicting the next short movement may not jump across terrain or a separate,
        // earlier native entity impact. Actual impact events already provide the clipped path.
        if (predictive && !pathReaches(shot, from, first)) return null;
        return first;
    }

    private static Vec3 visibleContact(ServerPlayer p, Emission cast, Vec3 direction, Vec3 from, Vec3 to, double pad) {
        double reach = SolarFire.range(0), spread = SolarFire.spread(0);
        double t = SolarSprayMeltMath.firstIntersection(cast.origin, direction, reach, spread, from, to, pad);
        if (!Double.isFinite(t)) return null;
        Vec3 delta = to.subtract(from);
        Vec3 at = from.add(delta.scale(t));
        if (clear(p, cast.level, cast.origin, at)) return at;
        // If the first overlap is shadowed by a wall, allow the moving projectile
        // to enter a visible part of the same cone later in this segment.
        double len = delta.length();
        if (len <= 1e-6 || !Double.isFinite(len)) return null;
        double step = .16 / len;
        // At most the diameter of the bounded spray needs checking.
        int max = (int) Math.ceil(2 * (reach + pad) / .16) + 1;
        for (int i = 1; i <= max && t < 1; i++) {
            t = Math.min(1, t + step);
            at = from.add(delta.scale(t));
            if (!Double.isFinite(SolarSprayMeltMath.firstIntersection(cast.origin, direction,
                    reach, spread, at, at, pad))) return null;
            if (clear(p, cast.level, cast.origin, at)) return at;
        }
        return null;
    }

    private static boolean pathReaches(Projectile projectile, Vec3 from, Vec3 to) {
        if (from.distanceToSqr(to) < 1e-10) return true;
        ServerLevel level = (ServerLevel) projectile.level();
        if (!clear(projectile, level, from, to)) return false;
        Entity shooter = projectile.getOwner();
        var hit = ProjectileUtil.getEntityHitResult(level, projectile, from, to, new AABB(from, to).inflate(1),
                e -> e != projectile && e != shooter && e.isAlive() && !e.isSpectator() && e.isPickable());
        return hit == null || hit.getLocation().distanceToSqr(from) >= to.distanceToSqr(from) - 1e-7;
    }

    private static boolean clear(Entity context, ServerLevel level, Vec3 from, Vec3 to) {
        // All candidates are near the bounded cone. Avoid implicitly loading chunks for visibility.
        BlockPos a = BlockPos.containing(from), b = BlockPos.containing(to);
        int x0 = Math.min(a.getX(), b.getX()) >> 4, x1 = Math.max(a.getX(), b.getX()) >> 4;
        int z0 = Math.min(a.getZ(), b.getZ()) >> 4, z1 = Math.max(a.getZ(), b.getZ()) >> 4;
        if (x1 - x0 > 8 || z1 - z0 > 8) return false;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (level.getChunkSource().getChunkNow(x, z) == null) return false;
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, context)).getType() == HitResult.Type.MISS;
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) stop(p);
    }

    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) stop(p);
    }

    @SubscribeEvent public static void clonePlayer(PlayerEvent.Clone event) {
        if (event.getOriginal() instanceof ServerPlayer p) stop(p);
    }
}
