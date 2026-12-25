package dev.xgeneration.iceman;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import javax.annotation.Nullable;

/** Server-only placement. Scheduled block ticks, not player state, own the melt lifecycle. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceTerrain {
    private static final int TRAIL_BUDGET = 96, FROST_BUDGET = 54;
    private static final Set<Block> GROUND = Set.of(Blocks.GRASS_BLOCK, Blocks.DIRT, Blocks.COARSE_DIRT,
            Blocks.ROOTED_DIRT, Blocks.PODZOL, Blocks.MYCELIUM, Blocks.SAND, Blocks.RED_SAND, Blocks.GRAVEL,
            Blocks.STONE, Blocks.GRANITE, Blocks.DIORITE, Blocks.ANDESITE, Blocks.DEEPSLATE, Blocks.TUFF,
            Blocks.SANDSTONE, Blocks.RED_SANDSTONE, Blocks.TERRACOTTA, Blocks.SNOW_BLOCK, Blocks.END_STONE);
    private static Block waterIce, film, wall;
    // Only short-lived timestamps, never a strong reference to an entity or a level.
    private static final Map<ServerPlayer, ArrayDeque<Long>> SHEET_BUDGETS = new WeakHashMap<>();
    private static final Map<ServerPlayer, ArrayDeque<Long>> FROST_BUDGETS = new WeakHashMap<>();

    private IceTerrain() {}

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        // Saved worlds from the preview may still have scheduled temporary blocks.
        // New casts do not place these or write any other block.
        event.register(ForgeRegistries.Keys.BLOCKS, blocks -> {
            // Expose the original source like a waterlogged block. Breaking or exploding this
            // block restores that source, too. Neither the land film nor the wall contains water.
            waterIce = new TemporaryIce(.5f) {
                @Override public FluidState getFluidState(BlockState state) {
                    return Fluids.WATER.getSource(false);
                }
            };
            film = new TemporaryIce(.12f) {
                private static final VoxelShape LAYER = Block.box(0, 0, 0, 16, 2, 16);
                @Override public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext ctx) {
                    return LAYER;
                }
            };
            wall = new IceWall();
            blocks.register(XGeneration.id("temporary_ice"), waterIce);
            blocks.register(XGeneration.id("ice_film"), film);
            blocks.register(XGeneration.id("ice_wall"), wall);
        });
    }

    public static boolean isTrail(BlockState state) {
        return state.getBlock() == waterIce || state.getBlock() == film;
    }

    public static boolean isWall(BlockState state) {
        return state.getBlock() == wall;
    }

    /** True only on the real walkable ice surface, on either logical side. */
    public static boolean onTrail(Player player) {
        return footing(player, false) != null;
    }

    @Nullable
    private static IceTrailEntity footing(Player player, boolean ownOnly) {
        if (!player.isAlive() || player.isSpectator()) return null;
        AABB body = player.getBoundingBox();
        double y = body.minY;
        // Own pose updates can briefly lag onGround while crossing the liquid/ice seam.
        if (!player.onGround() && player.getDeltaMovement().y > .0001) return null;
        AABB probe = new AABB(body.minX + .0001, y - .018, body.minZ + .0001,
                body.maxX - .0001, y + .005, body.maxZ - .0001);
        IceTrailEntity closest = null;
        double distance = Double.MAX_VALUE;
        for (IceTrailEntity ice : player.level().getEntitiesOfClass(IceTrailEntity.class, probe, sheet -> {
            double gap = y - sheet.getBoundingBox().maxY;
            return sheet.canBeCollidedWith() && gap >= -.005 && gap <= .018
                    && (!ownOnly || sheet.ownedBy(player));
        })) {
            double dx = player.getX() - ice.getX(), dz = player.getZ() - ice.getZ();
            double next = dx * dx + dz * dz;
            if (next < distance) {
                closest = ice;
                distance = next;
            }
        }
        return closest;
    }

    /** Keep only the existing ice around its creator. Crouching/off never makes new ice. */
    public static boolean hold(ServerPlayer player, boolean advanced) {
        if (!canBuild(player) || !player.onGround()) return false;
        IceTrailEntity support = footing(player, true);
        return support != null && holdArea(player, support, advanced, false, true, null,
                player.serverLevel().getGameTime());
    }

    private static boolean holdArea(ServerPlayer player, IceTrailEntity support, boolean advanced, boolean expand,
                                    boolean round, @Nullable ArrayDeque<Long> budget, long now) {
        double y = support.water() ? support.getBoundingBox().maxY : support.getY();
        BlockPos center = BlockPos.containing(support.getX(), y, support.getZ());
        // A path that already exists can stay beneath its owner even after ice form ends.
        boolean allowed = advanced || !support.water();
        if (!sheet(player,center,allowed,budget,now,true,false,IceTrailEntity.WATER_VISUAL_CENTER)) return false;
        if (round) {
            for (Direction direction : Direction.Plane.HORIZONTAL) {
                sheet(player,center.relative(direction),allowed,budget,now,true,expand,IceTrailEntity.WATER_VISUAL_SUPPORT);
            }
        }
        return true;
    }

    public static boolean trail(ServerPlayer player, boolean advanced) {
        Vec3 motion = player.position().subtract(player.xo, player.yo, player.zo);
        if (motion.horizontalDistanceSqr() < .0001) motion = player.getDeltaMovement();
        return trail(player, advanced, motion);
    }

    /** Sweep actual movement, then lead the feet without ever placing an unsupported plate. */
    public static boolean trail(ServerPlayer player, boolean advanced, Vec3 movement) {
        ServerLevel level = player.serverLevel();
        BlockPos feet = player.blockPosition();
        if (!canBuild(player) || !level.hasChunkAt(feet)) return false;
        if (level.getBlockState(feet) == Blocks.WATER.defaultBlockState()) feet = feet.above();

        long now = level.getGameTime();
        var budget = SHEET_BUDGETS.computeIfAbsent(player, p -> new ArrayDeque<>());
        while (!budget.isEmpty() && budget.peekFirst() <= now) budget.removeFirst();
        double speed = movement.horizontalDistance();
        boolean stationary = speed < .055;
        IceTrailEntity support = player.onGround() ? footing(player, true) : null;
        boolean supported = support != null && holdArea(player, support, advanced,
                stationary && (advanced || support.water()), stationary, budget, now);
        if (speed < .01 || !Double.isFinite(speed)) return supported;

        Vec3 direction = new Vec3(movement.x / speed, 0, movement.z / speed);
        boolean airborne = !player.onGround() && !player.isInWater();
        // Sample frequently enough to keep fast/diagonal jumps from skipping whole cells.
        double back = Math.min(1.6, speed);
        double lookAhead = (advanced ? 2.55 : 1.75) + Math.min(3, speed * 3.5) + (airborne ? .45 : 0);
        int samples = (int) Math.ceil((back + lookAhead) / .4);
        int depth = airborne ? 2 : 1;
        var visited = new LinkedHashSet<BlockPos>();
        BlockPos widen = null;
        for (int i = 0; i <= samples; i++) {
            double travel = -back + (back + lookAhead) * i / samples;
            BlockPos column = BlockPos.containing(player.getX() + direction.x * travel, feet.getY(),
                    player.getZ() + direction.z * travel);
            if (!visited.add(column)) continue;
            if (!level.hasChunkAt(column)) {
                if (travel >= 0) break;
                continue;
            }
            BlockPos landing = landingCell(player, column, depth, advanced);
            if (landing == null) continue;
            supported |= sheet(player,landing,advanced,budget,now,false,true,IceTrailEntity.waterRoute(direction));
            if (widen == null && travel > .65) widen = landing;
        }
        // The center line gets first use of the budget, even while sprint-jumping.
        if (advanced && widen != null && budget.size() < TRAIL_BUDGET * 3 / 4) {
            int sideX = (int) Math.round(-direction.z), sideZ = (int) Math.round(direction.x);
            sheet(player,widen.offset(sideX,0,sideZ),true,budget,now,false,true,IceTrailEntity.WATER_VISUAL_SUPPORT);
            sheet(player,widen.offset(-sideX,0,-sideZ),true,budget,now,false,true,IceTrailEntity.WATER_VISUAL_SUPPORT);
        }
        return supported;
    }

    @Nullable
    private static BlockPos landingCell(ServerPlayer player, BlockPos column, int depth, boolean advanced) {
        ServerLevel level = player.serverLevel();
        for (int down = 0; down <= depth; down++) {
            BlockPos feet = column.below(down);
            if (level.isOutsideBuildHeight(feet) || !level.getBlockState(feet).isAir()) return null;
            BlockPos below = feet.below();
            BlockState floor = level.getBlockState(below);
            if (floor == Blocks.WATER.defaultBlockState()
                    || (advanced && GROUND.contains(floor.getBlock()) && !floor.hasBlockEntity()
                        && floor.isCollisionShapeFullBlock(level, below))) return feet;
            if (!floor.isAir()) return null;
        }
        return null;
    }

    private static boolean sheet(ServerPlayer player, BlockPos feet, boolean advanced, @Nullable ArrayDeque<Long> budget,
                                 long now, boolean renew, boolean create, int waterVisual) {
        ServerLevel level = player.serverLevel();
        if (!openCell(player, feet)) return false;
        BlockPos below = feet.below();
        BlockState floor = level.getBlockState(below);
        boolean water = floor == Blocks.WATER.defaultBlockState();
        if (!water && (!advanced || !GROUND.contains(floor.getBlock()) || floor.hasBlockEntity()
                || !floor.isCollisionShapeFullBlock(level, below))) return false;

        double x = feet.getX() + .5, z = feet.getZ() + .5;
        double y = feet.getY() - (water ? IceTrailEntity.THICKNESS : 0);
        long expiry = now + IceTrailEntity.LIFE;
        AABB box = new AABB(x - .5, y, z - .5, x + .5, y + IceTrailEntity.THICKNESS, z + .5);
        for (IceTrailEntity ice : level.getEntitiesOfClass(IceTrailEntity.class, box, candidate -> candidate.canBeCollidedWith()
                && candidate.getX() == x && candidate.getZ() == z && candidate.getY() == y)) {
            if (ice.ownedBy(player)) {
                if (renew) ice.keepAlive(expiry);
                if (waterVisual!=IceTrailEntity.WATER_VISUAL_SUPPORT) ice.waterVisual(waterVisual);
            }
            return true;
        }
        if (!create || budget == null || budget.size() >= TRAIL_BUDGET) return false;
        AABB collision = box.deflate(.000001);
        if (level.getBlockCollisions(player, collision).iterator().hasNext()
                || !level.getEntities((Entity) null, collision, IceTerrain::spaceOccupant).isEmpty()) return false;

        // The permission event can veto the non-block cast. The snapshot is never
        // applied and the supported block or original source liquid stays put.
        BlockPos protectedPos = water ? below : feet;
        if (!player.mayInteract(level, protectedPos) || ForgeEventFactory.onBlockPlace(player,
                BlockSnapshot.create(level.dimension(), level, protectedPos), Direction.UP)) return false;
        if (!level.getBlockState(feet).isAir() || level.getBlockState(below) != floor
                || !level.getEntities((Entity) null, collision, IceTerrain::spaceOccupant).isEmpty()) return false;
        var tile = IceTrailEntity.TYPE.get().create(level);
        if (tile == null) return false;
        tile.initialize(player.getUUID(), water, expiry, x, y, z);
        tile.waterVisual(waterVisual);
        if (!level.addFreshEntity(tile)) return false;
        budget.addLast(expiry);
        return true;
    }

    /** Visible ground/water frost inside the spray cone, never supporting or obstructing anyone. */
    public static void sprayFrost(ServerPlayer player, Vec3 from, Vec3 end, float spread) {
        if (!canBuild(player) || !Float.isFinite(spread)) return;
        Vec3 ray = end.subtract(from);
        double distance = ray.length();
        if (!Double.isFinite(distance) || distance < .18) return;
        double length = Math.min(distance, 18.0);
        Vec3 line = ray.scale(length / distance);
        double maxRadius = Math.max(.65, Math.min(2.75, spread));
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        var budget = FROST_BUDGETS.computeIfAbsent(player, p -> new ArrayDeque<>());
        while (!budget.isEmpty() && budget.peekFirst() <= now) budget.removeFirst();
        int capacity = Math.min(8, FROST_BUDGET - budget.size());
        if (capacity <= 0) return;

        int samples = Math.max(2, Math.min(10, (int) Math.ceil(length / 1.65)));
        int phase = Math.floorMod(now / 8, samples);
        var columns = new LinkedHashSet<BlockPos>();
        // Take one wide sweep across the length first. Later passes fill the rim,
        // rather than spending all available stamps around the beam origin.
        for (int ring = 0; ring <= (int) Math.ceil(maxRadius); ring++) {
            for (int step = 0; step < samples; step++) {
                double t = .13 + .86 * ((step + phase) % samples) / (samples - 1);
                Vec3 point = from.add(line.scale(t));
                double radius = maxRadius * (.48 + .52 * t);
                for (int x = -ring; x <= ring; x++) {
                    for (int z = -ring; z <= ring; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) != ring || x * x + z * z > radius * radius) continue;
                        columns.add(BlockPos.containing(point.x + x, point.y + .16, point.z + z));
                    }
                }
            }
        }
        var checked = new LinkedHashSet<BlockPos>();
        int probes = 0;
        boolean emitted = false;
        for (BlockPos column : columns) {
            if (++probes > 64) break;
            BlockPos surface = frostSurface(level, column);
            if (surface == null || !checked.add(surface)) continue;
            if (stampFrost(player, from, surface, now)) {
                if (!emitted) {
                    IceAttackVisuals.freeze(level, Vec3.atBottomCenterOf(surface).add(0, .02, 0));
                    emitted = true;
                }
                budget.addLast(now + IceTrailEntity.LIFE);
                if (--capacity == 0) break;
            }
        }
    }

    /** Tight spray frosts the actual, visible full-block top it strikes, not the surrounding cone. */
    static void sprayFloorSpot(ServerPlayer player, Vec3 from, BlockHitResult hit) {
        if (!canBuild(player) || hit.getType() != HitResult.Type.BLOCK || hit.isInside()
                || hit.getDirection() != Direction.UP) return;
        ServerLevel level = player.serverLevel();
        BlockPos floor = hit.getBlockPos();
        if (!level.hasChunkAt(floor)) return;
        BlockState state = level.getBlockState(floor);
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty()
                || !state.isCollisionShapeFullBlock(level, floor)) return;
        long now = level.getGameTime();
        var budget = FROST_BUDGETS.computeIfAbsent(player, p -> new ArrayDeque<>());
        while (!budget.isEmpty() && budget.peekFirst() <= now) budget.removeFirst();
        if (budget.size() >= FROST_BUDGET) return;
        BlockPos air = floor.above();
        if (stampFrost(player, from, air, now)) {
            budget.addLast(now + IceTrailEntity.LIFE);
            IceAttackVisuals.freeze(level, Vec3.atBottomCenterOf(air).add(0, .02, 0));
        }
    }

    @Nullable
    private static BlockPos frostSurface(ServerLevel level, BlockPos column) {
        if (!level.hasChunkAt(column)) return null;
        for (int down = 0; down <= 4; down++) {
            BlockPos air = column.below(down);
            if (level.isOutsideBuildHeight(air) || !level.getBlockState(air).isAir()) return null;
            BlockPos ground = air.below();
            BlockState floor = level.getBlockState(ground);
            if (floor == Blocks.WATER.defaultBlockState()
                    || (GROUND.contains(floor.getBlock()) && !floor.hasBlockEntity()
                        && floor.getFluidState().isEmpty() && floor.isCollisionShapeFullBlock(level, ground))) {
                return level.getBlockState(air.above()).isAir() ? air : null;
            }
            if (!floor.isAir()) return null;
        }
        return null;
    }

    private static boolean stampFrost(ServerPlayer player, Vec3 from, BlockPos air, long now) {
        ServerLevel level = player.serverLevel();
        BlockPos ground = air.below();
        if (!openCell(player, air) || !player.mayInteract(level, ground)) return false;
        BlockState original = level.getBlockState(ground);
        boolean water = original == Blocks.WATER.defaultBlockState();
        double top = water ? ground.getY() + original.getFluidState().getHeight(level, ground) + .015
                : air.getY() + .018;
        Vec3 tip = new Vec3(air.getX() + .5, top, air.getZ() + .5);
        AABB tile = new AABB(tip.x - .5, top - .25, tip.z - .5, tip.x + .5, top + .21, tip.z + .5);
        if (!level.getEntitiesOfClass(IceTrailEntity.class, tile,
                ice -> ice.active() && !ice.flight() && ice.getX() == tip.x && ice.getZ() == tip.z).isEmpty()) return false;

        AABB sight = new AABB(from, tip).inflate(.002);
        if (!level.hasChunksAt(BlockPos.containing(sight.minX, sight.minY, sight.minZ),
                BlockPos.containing(sight.maxX, sight.maxY, sight.maxZ))
                || level.clip(new ClipContext(from, tip, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    .getType() != HitResult.Type.MISS) return false;
        for (IceWallEntity wall : level.getEntitiesOfClass(IceWallEntity.class, sight, IceWallEntity::canBeCollidedWith)) {
            AABB pane = wall.getBoundingBox();
            if (pane.contains(from) || pane.clip(from, tip).isPresent()) return false;
        }

        BlockPos protectedPos = water ? ground : air;
        if (ForgeEventFactory.onBlockPlace(player, BlockSnapshot.create(level.dimension(), level, protectedPos), Direction.UP)
                || !level.getBlockState(air).isAir() || !level.getBlockState(air.above()).isAir()
                || level.getBlockState(ground) != original) return false;
        IceTrailEntity ice = IceTrailEntity.TYPE.get().create(level);
        if (ice == null) return false;
        ice.initializeFrost(player.getUUID(), water, now + IceTrailEntity.LIFE,
                tip.x, top - IceTrailEntity.THICKNESS, tip.z);
        return level.addFreshEntity(ice);
    }

    /** A spray aimed into a real exposed side leaves a thin decal, never another wall. */
    public static void sprayWallFrost(ServerPlayer player, Vec3 from, BlockHitResult hit, float spread) {
        if (!canBuild(player) || from == null || hit == null || hit.getType() != HitResult.Type.BLOCK
                || hit.isInside() || !hit.getDirection().getAxis().isHorizontal() || !Float.isFinite(spread)
                || !Double.isFinite(from.x + from.y + from.z)) return;
        ServerLevel level = player.serverLevel();
        Direction face = hit.getDirection();
        BlockPos first = hit.getBlockPos();
        if (!wallFrostSupport(player, first, face)) return;
        long now = level.getGameTime();
        var budget = FROST_BUDGETS.computeIfAbsent(player, p -> new ArrayDeque<>());
        while (!budget.isEmpty() && budget.peekFirst() <= now) budget.removeFirst();
        int capacity = Math.min(8, FROST_BUDGET - budget.size());
        if (capacity <= 0) return;

        Vec3 origin = hit.getLocation();
        double radius = Math.max(.40, Math.min(2.75, spread));
        Direction tangent = face.getAxis() == Direction.Axis.X ? Direction.SOUTH : Direction.EAST;
        var spots = new ArrayList<BlockPos>();
        spots.add(first);
        // The wall may extend horizontally or vertically, but never around a corner
        // or onto a face hidden by another block.
        int reach = (int) Math.ceil(radius);
        for (int x = -reach; x <= reach; x++) for (int y = -reach; y <= reach; y++) {
            if (x == 0 && y == 0) continue;
            BlockPos at = first.relative(tangent, x).above(y);
            if (wallFrostCenter(at,face).distanceToSqr(origin) <= radius*radius) spots.add(at);
        }
        spots.sort(java.util.Comparator.comparingDouble(at -> wallFrostCenter(at,face).distanceToSqr(origin)));
        boolean emitted = false;
        for (BlockPos at : spots) {
            if (!stampWallFrost(player, from, at, face, now)) continue;
            if (!emitted) {
                IceAttackVisuals.freeze(level, wallFrostCenter(at,face));
                emitted = true;
            }
            budget.addLast(now + IceTrailEntity.LIFE);
            if (--capacity == 0) break;
        }
    }

    private static Vec3 wallFrostCenter(BlockPos at, Direction face) {
        return Vec3.atCenterOf(at).add(.512 * face.getStepX(), 0, .512 * face.getStepZ());
    }

    private static boolean wallFrostSupport(ServerPlayer player, BlockPos at, Direction face) {
        ServerLevel level = player.serverLevel();
        if (!openCell(player, at.relative(face)) || level.isOutsideBuildHeight(at) || !level.hasChunkAt(at)
                || !player.mayInteract(level, at)) return false;
        BlockState state = level.getBlockState(at);
        return !state.hasBlockEntity() && state.getFluidState().isEmpty()
                && state.isFaceSturdy(level, at, face);
    }

    private static boolean stampWallFrost(ServerPlayer player, Vec3 from, BlockPos at, Direction face, long now) {
        ServerLevel level = player.serverLevel();
        if (!wallFrostSupport(player, at, face)) return false;
        Vec3 center = wallFrostCenter(at, face);
        AABB tile = IceTrailEntity.wallFrostBounds(center, face);
        if (!level.getEntitiesOfClass(IceTrailEntity.class, tile, overlay -> overlay.active()
                && overlay.wallFrost() && overlay.frostFace() == face).isEmpty()) return false;
        AABB sight = new AABB(from, center).inflate(.002);
        if (!level.hasChunksAt(BlockPos.containing(sight.minX, sight.minY, sight.minZ),
                BlockPos.containing(sight.maxX, sight.maxY, sight.maxZ))
                || level.clip(new ClipContext(from, center, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    .getType() != HitResult.Type.MISS) return false;
        for (IceWallEntity wall : level.getEntitiesOfClass(IceWallEntity.class, sight, IceWallEntity::canBeCollidedWith)) {
            AABB pane = wall.getBoundingBox();
            if (pane.contains(from) || pane.clip(from, center).isPresent()) return false;
        }
        if (ForgeEventFactory.onBlockPlace(player,
                BlockSnapshot.create(level.dimension(), level, at.relative(face)), face)
                || !wallFrostSupport(player, at, face)) return false;
        IceTrailEntity ice = IceTrailEntity.TYPE.get().create(level);
        if (ice == null) return false;
        ice.initializeWallFrost(player.getUUID(), face, now + IceTrailEntity.LIFE, center);
        return level.addFreshEntity(ice);
    }

    /** Flight wake only: no support, pick, damage, push or changes to the landscape. */
    public static void flight(ServerPlayer player, Vec3 previous) {
        if (!player.isAlive() || player.isSpectator() || player.onGround() || player.isInWater() || player.isInLava()) return;
        ServerLevel level = player.serverLevel();
        Vec3 start = previous.add(0, -.18, 0), end = player.position().add(0, -.18, 0);
        Vec3 delta = end.subtract(start);
        double distance = delta.lengthSqr();
        if (!Double.isFinite(distance) || distance < .0064 || distance > 12.25) return;
        AABB extent = IceTrailEntity.flightBounds(start, delta);
        if (!level.hasChunksAt(BlockPos.containing(extent.minX, extent.minY, extent.minZ),
                BlockPos.containing(extent.maxX, extent.maxY, extent.maxZ))
                || level.getBlockCollisions(player, extent).iterator().hasNext()) return;
        IceTrailEntity tile = IceTrailEntity.TYPE.get().create(level);
        if (tile == null) return;
        tile.initializeFlight(start, delta, level.getGameTime() + IceTrailEntity.FLIGHT_LIFE, player.getId());
        level.addFreshEntity(tile);
    }

    private static boolean spaceOccupant(Entity entity) {
        return !entity.isSpectator() && !entity.isRemoved()
                && (!(entity instanceof IceTrailEntity sheet) || (!sheet.flight() && !sheet.frost()));
    }

    /** A walkable dry sheet raises the soles by 1/8 block but still sits on real ground. */
    static boolean groundedDryTrail(ServerPlayer player) {
        IceTrailEntity sheet=footing(player,false);
        return sheet!=null && backedDryTrail(player,sheet)
                && strokeGround(player,new Vec3(player.getX(),sheet.getY(),player.getZ()));
    }

    private static boolean backedDryTrail(ServerPlayer player, IceTrailEntity sheet) {
        return !sheet.water() && sheet.canBeCollidedWith() && strokeGround(player,sheet.position());
    }

    /** Foot stomp: small inner ice first, then two outward waves. No placed blocks. */
    public static boolean spikeRing(ServerPlayer player, boolean advanced, Vec3 center) {
        return spikeRing(player,advanced,center,1.0);
    }

    /** Same stomp waves, with bounded extra reach for a confirmed falling impact. */
    public static boolean spikeRing(ServerPlayer player, boolean advanced, Vec3 center, double scale) {
        if (!canBuild(player) || center == null || !Double.isFinite(center.x + center.y + center.z)
                || center.distanceToSqr(player.position()) > 25) return false;
        ServerLevel level = player.serverLevel();
        Vec3 origin = spikeFloor(player, center.x, center.y, center.z);
        if (origin == null) return false;
        int mastery=Iceman.level(player);
        int outer=mastery==1 ? 7 : mastery==2 ? 14 : 22;
        int[] counts={mastery==1 ? 3 : mastery==2 ? 4 : 6,outer,outer};
        double strength=Double.isFinite(scale) ? Math.max(1,Math.min(1.65,scale)) : 1;
        double boost=strength-1;
        double[] radii={
            (advanced ? .92 : .82)*(1+.32*boost),
            advanced ? 1.55 : 1.32,
            (advanced ? 3.0 : 2.05)*strength*(.7+.1*mastery)
        };
        double heightScale=(mastery==1 ? .65 : mastery==2 ? .85 : 1)*(1+.55*boost);
        double[] lows=advanced ? new double[]{.57,2.65,3.0} : new double[]{.40,2.55,2.65};
        double[] ranges=advanced ? new double[]{.76,1.15,2.05} : new double[]{.62,.95,1.7};
        double heading=Math.toRadians(player.getYRot())+Math.PI/(outer*2.0);
        double[] phase={.19,Math.PI/counts[1],0};
        var hits = new IceWallEntity.RadialHits();
        var wave = new java.util.HashSet<IceWallEntity>();
        for (int tier=0;tier<counts.length;tier++) {
            for (int i=0;i<counts[tier];i++) {
                double spacing=Math.PI*2/counts[tier];
                double angle=heading+phase[tier]+spacing*(i+(level.random.nextDouble()-.5)*.23);
                Vec3 outward=new Vec3(Math.cos(angle),0,Math.sin(angle));
                double scatter=tier==0 ? .14 : tier==1 ? .19 : .44;
                Vec3 point=origin.add(outward.scale(radii[tier]+(level.random.nextDouble()*2-1)*scatter));
                Vec3 base=spikeFloor(player,point.x,origin.y,point.z);
                if (base==null || !stompLaneSupported(player,origin,base)) continue;
                float height=(float)((lows[tier]+ranges[tier]*Math.pow(level.random.nextDouble(),1.6))*heightScale);
                spawnSpike(player,origin,base,outward,advanced,height,tier*2+(i&1),hits,wave);
            }
        }
        if (wave.isEmpty()) return false;
        double radius=advanced ? 3.25 : 2.6;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class,player.getBoundingBox().inflate(radius,1,radius))) {
            if (!target.isSpectator() && IceCombat.canDamage(player,target)
                    && target.distanceToSqr(origin)<=radius*radius && player.hasLineOfSight(target))
                hits.strike(player,target,advanced ? 6f : 4f);
        }
        return true;
    }

    // The original seven spreading waves, now emitted one round at a time
    // after real fist contact instead of pre-creating delayed entities.
    public static final int SURGE_ROWS=7, ROW_TICKS=3;
    public static final double ROW_SPACING=1.32, FIRST_ROW=1.55;
    public static final int SURGE_PULSES=SURGE_ROWS, SURGE_PULSE_TICKS=ROW_TICKS;
    public static final double SURGE_MAX_REACH=FIRST_ROW+(SURGE_ROWS-1)*ROW_SPACING;

    /** One ground-strike wave: stable impact origin, direction, procedural seed and shared hit history. */
    static final class SurgeCast {
        final ServerLevel world;
        final java.util.UUID owner;
        final Vec3 origin, forward, across;
        final long seed;
        final Map<java.util.UUID,net.minecraft.world.damagesource.DamageSource> surgeHits=new java.util.HashMap<>();
        Vec3 impactPoint;
        final Set<IceWallEntity> wave=new java.util.HashSet<>();
        final List<Vec3> roots=new ArrayList<>();
        final Set<java.util.UUID> cageTargets=new java.util.HashSet<>();
        final Set<IceWallEntity> cageSpikes=new java.util.HashSet<>();
        final Map<java.util.UUID,SurgeCage> cages=new java.util.HashMap<>();
        int lastStep=-1;

        private SurgeCast(ServerPlayer player,Vec3 origin,Vec3 forward){
            world=player.serverLevel(); owner=player.getUUID();
            this.origin=origin; this.forward=forward;
            across=new Vec3(-forward.z,0,forward.x);
            seed=world.random.nextLong();
        }
    }

    @Nullable
    static SurgeCast beginSurge(ServerPlayer player) {
        if (!canBuild(player) || !player.onGround() || player.getAbilities().flying
                || player.isFallFlying() || player.isPassenger() || player.isInWater() || player.isInLava()
                || player.isSleeping()) return null;
        Vec3 origin=spikeFloor(player,player.getX(),player.getY(),player.getZ());
        if (origin==null) return null;
        return new SurgeCast(player,origin,Vec3.directionFromRotation(0,player.getYRot()));
    }

    /** The fist hits the actual supported surface, not a guessed Y above a cliff or inside a step. */
    static Vec3 surgeImpactPoint(ServerPlayer player, SurgeCast cast) {
        // Freeze the real fist contact as the stable floor-effect origin.
        if(cast.impactPoint!=null)return cast.impactPoint;
        Vec3 expected=cast.origin.add(cast.forward.scale(.85));
        Vec3 floor=spikeFloor(player,expected.x,expected.y,expected.z);
        if(floor==null || !stompLaneSupported(player,cast.origin,floor))return cast.impactPoint=cast.origin;
        Vec3 from=cast.origin.add(0,.71,0), to=floor.add(0,.36,0);
        AABB sight=new AABB(from,to).inflate(.002);
        if(!cast.world.hasChunksAt(BlockPos.containing(sight.minX,sight.minY,sight.minZ),
                BlockPos.containing(sight.maxX,sight.maxY,sight.maxZ))
                || cast.world.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,player)).getType()!=HitResult.Type.MISS)return cast.impactPoint=cast.origin;
        return cast.impactPoint=floor;
    }

    static double surgeReach(int step) {
        double progress=Math.max(0,Math.min(SURGE_PULSES-1,step))/(double)(SURGE_PULSES-1);
        return FIRST_ROW+(SURGE_MAX_REACH-FIRST_ROW)*progress;
    }

    /**
     * Advance only the current front. Every root is supported and independently
     * admitted. No later cluster is pre-created or queued by this method.
     */
    static boolean surgePulse(ServerPlayer player,SurgeCast cast,int step) {
        if (cast==null || step<0 || step>=SURGE_PULSES || step<=cast.lastStep
                || player.serverLevel()!=cast.world || !player.getUUID().equals(cast.owner)
                || !canBuild(player) || !strokeGround(player,cast.origin)) return false;
        // A successfully grounded punch releases an autonomous wave. The fixed
        // origin, not the owner's later movement or look, owns each new pulse.
        cast.lastStep=step;
        RandomSource rng=RandomSource.create(cast.seed+step*0x9E3779B97F4A7C15L);
        double progress=step/(double)(SURGE_PULSES-1);
        double reach=surgeReach(step);
        // Restore the initial 3/3/5/5/5/7/7 thin-spike fans. Distinct advancing
        // rounds are preserved, but roots, heights and headings are staggered.
        int half=1+(step+1)/3, count=half*2+1;
        double spine=((step&1)==0?-.11:.11)+(rng.nextDouble()*2-1)*.22;
        int sideSign=rng.nextBoolean()?1:-1;
        double minSpacing=.54;
        Vec3 first=null;
        double front=0, halfWidth=.65;
        var hits=new IceWallEntity.RadialHits(cast);
        for(int n=0;n<count;n++){
            int lane=n==0?0:sideSign*((n+1)/2)*(n%2==1?1:-1);
            // Small irregular offsets are bounded well below the 1.32-block
            // advance. Near to far remains monotonic even on an uneven edge.
            for(int attempt=0;attempt<6;attempt++){
                double side=lane*1.05+spine+(rng.nextDouble()*2-1)*.23;
                double distance=reach+(rng.nextDouble()*2-1)*(.20+.06*progress)
                        +.11*Math.sin(lane*2.17+step*1.31);
                Vec3 point=cast.origin.add(cast.forward.scale(distance)).add(cast.across.scale(side));
                Vec3 base=spikeFloor(player,point.x,cast.origin.y,point.z);
                if(base==null || !stompLaneSupported(player,cast.origin,base))continue;
                if(cast.roots.stream().anyMatch(root->root.distanceToSqr(base)<minSpacing*minSpacing))continue;

                // The initial thin, sharp, faceted silhouette: grow primarily
                // in HEIGHT, not width. Keep the central peak and satellites
                // irregular instead of turning clusters into rocky towers.
                double height=1.58+6.55*progress+(rng.nextDouble()*2-1)*(.35+.32*progress)-.16*Math.abs(lane);
                if(lane!=0)height*=.79+.21*rng.nextDouble();
                float peakHeight=(float)Math.max(1.10,Math.min(8.8,height));
                double scatter=(rng.nextDouble()*2-1)*.46+.14*lane/half;
                Vec3 bearing=cast.forward.yRot((float)Math.max(-.62,Math.min(.62,scatter)));
                // Non-unit magnitudes retain the initial tapered surge
                // profile and the faster climb; regular stomp remains unit-width.
                double width=rng.nextBoolean()?.77+.20*rng.nextDouble():1.04+.18*rng.nextDouble();
                Vec3 profile=new Vec3((float)(bearing.x*width),0,(float)(bearing.z*width));
                Vec3 outward=profile.normalize();
                double widthScale=IceWallEntity.radialWidthScale(profile);
                if(!spawnSpike(player,cast.origin,base,outward,profile,widthScale,true,peakHeight,0,hits,cast.wave))continue;
                cast.roots.add(base);
                hits.admittedRoots.add(base);
                if(first==null)first=base;
                // The floor follows only the actual ADMITTED basal footprint,
                // never the much farther elevated peaks or unspawned rows.
                AABB footprint=IceWallEntity.radialClearance(base,outward,true,0,widthScale);
                for(double x:new double[]{footprint.minX,footprint.maxX})
                    for(double z:new double[]{footprint.minZ,footprint.maxZ}){
                        Vec3 offset=new Vec3(x-cast.origin.x,0,z-cast.origin.z);
                        front=Math.max(front,offset.dot(cast.forward)+.16);
                        halfWidth=Math.max(halfWidth,Math.abs(offset.dot(cast.across))+.16);
                    }
                break;
            }
        }
        if(first==null)return false;
        Vec3 contact=surgeImpactPoint(player,cast);
        double contactAlong=contact.subtract(cast.origin).dot(cast.forward);
        Vec3 floorEnd=cast.origin.add(cast.forward.scale(Math.max(contactAlong+.25,front)));
        floorEnd=new Vec3(floorEnd.x,contact.y,floorEnd.z);
        // One receipt per real wave. The client connects these successive
        // extents on real terrain, rather than planting blocks or predicting.
        IceStatus.sendFX(cast.world,21,contact,floorEnd,true,player.getId(),(float)Math.min(6,halfWidth));
        // One compact breaking cue per actual round. The initial punch
        // already provides the heavy contact; don't stack a second transient.
        cast.world.sendParticles(net.minecraft.core.particles.ParticleTypes.SNOWFLAKE,
                first.x,first.y+.18,first.z,7+(int)(5*progress),.25+.22*progress,.18,.25+.22*progress,.07);
        if(step>0){
            cast.world.sendParticles(new net.minecraft.core.particles.BlockParticleOption(
                            net.minecraft.core.particles.ParticleTypes.BLOCK,Blocks.PACKED_ICE.defaultBlockState()),
                    first.x,first.y+.20,first.z,4+(int)(4*progress),.22+.18*progress,.12,.22+.18*progress,.095);
            BlockPos at=BlockPos.containing(first);
            cast.world.playSound(null,at,net.minecraft.sounds.SoundEvents.GLASS_BREAK,
                    net.minecraft.sounds.SoundSource.BLOCKS,
                    (float)(.36+.20*progress),(float)(1.03-.31*progress+rng.nextFloat()*.13));
            if(step%3==0)cast.world.playSound(null,at,net.minecraft.sounds.SoundEvents.STONE_BREAK,
                    net.minecraft.sounds.SoundSource.BLOCKS,(float)(.22+.18*progress),.67f);
        }
        return true;
    }

    private static void spawnSpike(ServerPlayer player,Vec3 origin,Vec3 base,Vec3 outward,
                                   boolean advanced,float height,int delay,IceWallEntity.RadialHits hits,
                                   java.util.Set<IceWallEntity> wave) {
        // Keep the defensive ring usable under a two- or three-block ceiling.
        if (height>1.95f && player.level().getBlockCollisions(player,IceWallEntity.radialBounds(base,outward,advanced,height)).iterator().hasNext()) {
            height=height>2.95f && !player.level().getBlockCollisions(player,IceWallEntity.radialBounds(base,outward,advanced,2.95)).iterator().hasNext()
                    ? 2.95f : 1.95f;
        }
        spawnSpike(player,origin,base,outward,outward,1,advanced,height,delay,hits,wave);
    }

    private static boolean spawnSpike(ServerPlayer player,Vec3 origin,Vec3 base,Vec3 outward,Vec3 profile,
                                   double widthScale,boolean advanced,float height,int delay,IceWallEntity.RadialHits hits,
                                   java.util.Set<IceWallEntity> wave) {
        if(!canSpawnSpike(player,origin,base,outward,widthScale,advanced,height,wave,true))return false;
        return spawnPreparedSpike(player,base,profile,advanced,height,delay,hits,wave)!=null;
    }

    private static boolean canSpawnSpike(ServerPlayer player,Vec3 origin,Vec3 base,Vec3 outward,
                                         double widthScale,boolean advanced,float height,
                                         java.util.Set<IceWallEntity> wave,boolean probeClaims){
        ServerLevel level=player.serverLevel();
        AABB box=IceWallEntity.radialClearance(base,outward,advanced,height,widthScale);
        var border=level.getWorldBorder();
        if (box.minX<border.getMinX() || box.maxX>border.getMaxX() ||
                box.minZ<border.getMinZ() || box.maxZ>border.getMaxZ()) return false;
        Vec3 laneStart=origin.add(0,.71,0), laneEnd=base.add(0,.36,0);
        AABB sight=new AABB(laneStart,laneEnd).inflate(.002);
        if (!level.hasChunksAt(BlockPos.containing(sight.minX,sight.minY,sight.minZ),
                BlockPos.containing(sight.maxX,sight.maxY,sight.maxZ)) ||
                level.clip(new ClipContext(laneStart,laneEnd,ClipContext.Block.COLLIDER,
                        ClipContext.Fluid.NONE,player)).getType()!=HitResult.Type.MISS) return false;
        boolean screened=level.getEntitiesOfClass(IceWallEntity.class,sight,
                wall->!wave.contains(wall) && wall.canBeCollidedWith()).stream().anyMatch(wall->{
                    AABB exact=wall.roundShield() ? wall.shieldProjectileBox() :
                            wall.radial() ? wall.radialProjectileBox() : wall.getBoundingBox();
                    return exact.contains(laneStart) || exact.clip(laneStart,laneEnd).isPresent();
                });
        return !screened && spikeSectorOpen(player,base,outward,advanced,widthScale,box,wave,probeClaims);
    }

    @Nullable
    private static IceWallEntity spawnPreparedSpike(ServerPlayer player,Vec3 base,Vec3 profile,
                                                     boolean advanced,float height,int delay,
                                                     @Nullable IceWallEntity.RadialHits hits,
                                                     java.util.Set<IceWallEntity> wave){
        ServerLevel level=player.serverLevel();
        IceWallEntity barrier=IceWallEntity.TYPE.get().create(level);
        if (barrier==null) return null;
        barrier.initializeRadial(player.getUUID(),advanced,base,profile,height,delay,hits);
        if (!level.addFreshEntity(barrier)) return null;
        wave.add(barrier);
        return barrier;
    }

    private record CageSpike(Vec3 base,Vec3 outward,Vec3 profile,double width,float height) {}
    private record SurgeCage(LivingEntity target,Vec3 feet,Set<IceWallEntity> sides) {
        boolean stillSurrounds(LivingEntity victim){
            return target==victim && Math.abs(victim.getY()-feet.y)<.80
                    && victim.position().subtract(feet).horizontalDistanceSqr()<.45*.45
                    && sides.stream().filter(w->w.isAlive() && w.remainingTicks()>0).count()>=3;
        }
    }

    /**
     * An actually hit, surviving grounded enemy can acquire a few *physical*
     * surrounding spikes. No target status, position lock, or artificial wall.
     * Reuse nearby real spikes when possible; the added spikes have no damage
     * tracker and expire/break like the rest of the temporary surge.
     */
    static boolean trySurgeCage(ServerPlayer owner,SurgeCast cast,IceWallEntity.RadialHits round,
                                LivingEntity victim){
        if(cast==null || round==null
                || !canBuild(owner) || owner.serverLevel()!=cast.world || victim.level()!=cast.world
                || !victim.isAlive() || victim.isSpectator() || !IceCombat.canDamage(owner,victim)
                || victim instanceof net.minecraft.world.entity.TamableAnimal pet && pet.isOwnedBy(owner)
                || victim.getBbWidth()>1.5f || victim.getBbHeight()>3.2f)return false;
        SurgeCage prior=cast.cages.get(victim.getUUID());
        if(prior!=null)return prior.stillSurrounds(victim); // Never re-create a cage after an escape.
        if(cast.cageTargets.size()>=3)return false;
        AABB body=victim.getBoundingBox();
        Vec3 feet=spikeFloor(owner,victim.getX(),body.minY,victim.getZ());
        if(feet==null || Math.abs(feet.y-body.minY)>.34 || !stompLaneSupported(owner,cast.origin,feet))return false;
        // The target must stand next to a root actually admitted by THIS round,
        // not merely touch the far end of a tall leaning tip in the air.
        if(round.admittedRoots.stream().noneMatch(root->Math.abs(root.y-feet.y)<=.65
                && root.subtract(feet).horizontalDistanceSqr()<1.22*1.22))return false;
        if(!cast.cageTargets.add(victim.getUUID()))return false;
        ServerLevel world=cast.world;
        AABB clearBody=body.inflate(.055,0,.055);
        double phase=.09*Math.sin(cast.seed+victim.getUUID().getLeastSignificantBits());
        var planned=new ArrayList<CageSpike>(4);
        var existing=new java.util.HashSet<IceWallEntity>();
        for(int side=0;side<4;side++){
            double angle=side*Math.PI*.5+phase+.055*Math.sin(side*2.71+phase);
            Vec3 outward=new Vec3(Math.cos(angle),0,Math.sin(angle));
            double width=.88+.035*Math.sin(side*3.9+phase);
            Vec3 profile=outward.scale(width);
            // The target's actual horizontal box determines the clearance.
            // The thin base stays just outside it; the tapered peak leans AWAY.
            double support=.5*(body.getXsize()*Math.abs(outward.x)+body.getZsize()*Math.abs(outward.z));
            double radius=support+IceWallEntity.radialBack(true)*width+.105;
            float height=(float)Mth.clamp(victim.getBbHeight()+.48+.11*Math.sin(side*2.4),1.85,3.2);
            CageSpike candidate=null;
            for(int adjust=0;adjust<3;adjust++){
                Vec3 expected=feet.add(outward.scale(radius+adjust*.11));
                Vec3 root=spikeFloor(owner,expected.x,feet.y,expected.z);
                if(root==null || Math.abs(root.y-feet.y)>.50
                        || !stompLaneSupported(owner,cast.origin,root))continue;
                AABB box=IceWallEntity.radialClearance(root,outward,true,height,width);
                if(box.intersects(clearBody))continue;
                IceWallEntity nearby=cast.wave.stream().filter(w->w.isAlive() && w.radial()
                        && w.radialFullHeight()>=victim.getBbHeight()*.76
                        && w.position().distanceToSqr(root)<.39*.39).findFirst().orElse(null);
                if(nearby!=null){existing.add(nearby);break;}
                // Never put a new cage spike through the owner, a teammate, pet,
                // protected actor, or bystander. A blocked side stays a real gap.
                if(!world.getEntitiesOfClass(LivingEntity.class,box.inflate(.015),
                        living->living.isAlive() && !living.isSpectator()).isEmpty())continue;
                candidate=new CageSpike(root,outward,profile,width,height);
                break;
            }
            if(candidate!=null && canSpawnSpike(owner,cast.origin,candidate.base,candidate.outward,
                    candidate.width,true,candidate.height,cast.wave,true))planned.add(candidate);
        }
        if(existing.size()+planned.size()<3)return false;
        // Claim handlers might have changed the terrain while checking another
        // side. Recheck without a second claim event before adding anything.
        planned.removeIf(spike->!canSpawnSpike(owner,cast.origin,spike.base,spike.outward,spike.width,
                        true,spike.height,cast.wave,false)
                || !world.getEntitiesOfClass(LivingEntity.class,
                    IceWallEntity.radialClearance(spike.base,spike.outward,true,spike.height,spike.width).inflate(.015),
                    living->living.isAlive() && !living.isSpectator()).isEmpty());
        if(existing.size()+planned.size()<3)return false;
        var added=new ArrayList<IceWallEntity>(4);
        for(CageSpike spike:planned){
            IceWallEntity ice=spawnPreparedSpike(owner,spike.base,spike.profile,true,spike.height,0,null,cast.wave);
            if(ice!=null)added.add(ice);
        }
        if(existing.size()+added.size()<3){
            // A spawn veto must not leave a spurious isolated extra spike behind.
            for(IceWallEntity ice:added){cast.wave.remove(ice);ice.discard();}
            return false;
        }
        cast.cageSpikes.addAll(added);
        existing.addAll(added);
        cast.cages.put(victim.getUUID(),new SurgeCage(victim,feet,Set.copyOf(existing)));
        return true;
    }

    /** The traveling front can climb a low step, but never reappears beyond a broken floor. */
    private static boolean stompLaneSupported(ServerPlayer player,Vec3 origin,Vec3 base) {
        int steps=(int)Math.ceil(origin.subtract(base).horizontalDistance()/.39);
        double previous=origin.y;
        for (int i=1;i<steps;i++) {
            Vec3 sample=origin.lerp(base,i/(double)steps);
            Vec3 floor=spikeFloor(player,sample.x,sample.y,sample.z);
            if (floor==null || Math.abs(floor.y-sample.y)>.58 || Math.abs(floor.y-previous)>.65) return false;
            previous=floor.y;
        }
        return Math.abs(base.y-previous)<=.65;
    }

    @Nullable
    private static Vec3 spikeFloor(ServerPlayer player, double x, double y, double z) {
        ServerLevel level = player.serverLevel();
        if (!level.hasChunkAt(BlockPos.containing(x,y,z))) return null;
        var hit = level.clip(new ClipContext(new Vec3(x,y+1.2,z),new Vec3(x,y-1.12,z),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.isInside() || hit.getDirection() != Direction.UP) return null;
        Vec3 floor = hit.getLocation();
        return Math.abs(floor.y-y) <= 1.02 && strokeGround(player,floor) ? floor : null;
    }

    private static boolean spikeSectorOpen(ServerPlayer player, Vec3 base, Vec3 outward, boolean advanced,
                                           double widthScale,AABB box,java.util.Set<IceWallEntity> wave,boolean probeClaims) {
        ServerLevel level = player.serverLevel();
        Vec3 tangent = new Vec3(-outward.z,0,outward.x);
        double span = IceWallEntity.radialHalfWidth(advanced)*.79*widthScale;
        Vec3 rim = outward.scale(IceWallEntity.radialFront(advanced)*.74*widthScale);
        Vec3 back = outward.scale(-IceWallEntity.radialBack(advanced)*.82*widthScale);
        if (!strokeGround(player,base) || !strokeGround(player,base.add(tangent.scale(-span)))
                || !strokeGround(player,base.add(tangent.scale(span)))
                || !strokeGround(player,base.add(rim)) || !strokeGround(player,base.add(back))) return false;

        AABB inner = box.deflate(.000001);
        BlockPos min = BlockPos.containing(inner.minX,inner.minY,inner.minZ);
        BlockPos max = BlockPos.containing(inner.maxX,inner.maxY,inner.maxZ);
        if (!level.hasChunksAt(min,max) || level.getBlockCollisions(player,inner).iterator().hasNext()
                || !level.getEntities(player,inner,entity -> !wave.contains(entity) && spaceOccupant(entity)
                    // Thin dry ice over actual ground is part of the floor, not an obstructing wall.
                    && !(entity instanceof IceTrailEntity sheet && backedDryTrail(player,sheet))
                    && (!(entity instanceof LivingEntity actor) || !actor.isAlive()
                        || !IceCombat.canDamage(player,actor))).isEmpty()) return false;
        for (BlockPos at : BlockPos.betweenClosed(min, max)) {
            if (!strokeCell(player,at)) return false;
            if (probeClaims && ForgeEventFactory.onBlockPlace(player,
                    BlockSnapshot.create(level.dimension(),level,at),Direction.UP)) return false;
        }
        // Recheck once without posting another probe if another listener changed the world.
        return !probeClaims || spikeSectorOpen(player,base,outward,advanced,widthScale,box,wave,false);
    }

    /** The short-range wall retains its straight-ahead line-of-sight check. */
    public static boolean wall(ServerPlayer player, boolean advanced) {
        if (!canBuild(player)) return false;
        ServerLevel level = player.serverLevel();
        Direction facing = player.getDirection();
        BlockPos feet = player.blockPosition();
        for (int i = 1; i < 3; i++) {
            BlockPos line = feet.relative(facing, i).above();
            if (!level.hasChunkAt(line) || !level.getBlockState(line).getCollisionShape(level, line).isEmpty()) return false;
        }
        return spawnWall(player, advanced, feet.relative(facing, 3), facing);
    }

    /** Cast on the ground hit by the server ray. Base is the first air cell above that hit. */
    public static boolean wallAt(ServerPlayer player, boolean advanced, BlockPos base) {
        if (!canBuild(player)) return false;
        ServerLevel level = player.serverLevel();
        BlockPos ground = base.below();
        // The caller checks ray visibility and range. Verify the target has a sturdy
        // upper face so the bottom of the panel meets the top of the terrain.
        if (level.isOutsideBuildHeight(ground) || !level.hasChunkAt(ground) || !player.mayInteract(level, ground)
                || !level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)) return false;
        return spawnWall(player, advanced, base, player.getDirection());
    }

    /**
     * Draw exactly one horizontal grid edge, centered between the two selected
     * floor cells. Endpoints are their first air cells, not blocks to replace.
     */
    public static boolean wallSegment(ServerPlayer player, boolean advanced, BlockPos from, BlockPos to) {
        if (!canBuild(player) || from.getY() != to.getY() || from.distManhattan(to) != 1) return false;
        ServerLevel level = player.serverLevel();
        Direction.Axis normal = from.getX() != to.getX() ? Direction.Axis.Z : Direction.Axis.X;
        double x = (from.getX() + (double) to.getX() + 1.0) * .5;
        double y = from.getY();
        double z = (from.getZ() + (double) to.getZ() + 1.0) * .5;
        AABB panel = IceWallEntity.segmentBounds(x, y, z, normal, advanced);
        var border = level.getWorldBorder();
        if (panel.minX < border.getMinX() || panel.maxX > border.getMaxX()
                || panel.minZ < border.getMinZ() || panel.maxZ > border.getMaxZ()) return false;

        var ends = List.of(from, to);
        int height = advanced ? 3 : 2;
        if (!openSegment(player, panel, ends, normal, height)) return false;
        for (BlockPos end : ends) {
            for (int row = 0; row < height; row++) {
                BlockPos at = end.above(row);
                if (!openCell(player, at) || ForgeEventFactory.onBlockPlace(player,
                        BlockSnapshot.create(level.dimension(), level, at), Direction.UP)) return false;
            }
        }
        if (!openSegment(player, panel, ends, normal, height)) return false;
        var barrier = IceWallEntity.TYPE.get().create(level);
        if (barrier == null) return false;
        barrier.initializeSegment(player.getUUID(), normal, advanced, x, y, z);
        return level.addFreshEntity(barrier);
    }

    private static boolean openSegment(ServerPlayer player, AABB panel, List<BlockPos> ends,
                                       Direction.Axis normal, int height) {
        ServerLevel level = player.serverLevel();
        for (BlockPos end : ends) {
            BlockPos ground = end.below();
            if (level.isOutsideBuildHeight(ground) || !level.hasChunkAt(ground) || !player.mayInteract(level, ground)
                    || !level.getBlockState(ground).isFaceSturdy(level, ground, Direction.UP)) return false;
            for (int row = 0; row < height; row++) if (!openCell(player, end.above(row))) return false;
        }
        AABB interior = panel.deflate(.000001);
        if (level.getBlockCollisions(player, interior).iterator().hasNext()) return false;
        for (Entity occupant : level.getEntities(player, interior, IceTerrain::spaceOccupant)) {
            if (!(occupant instanceof IceWallEntity ice)
                    || !ice.segment() || !ice.isOwner(player) || ice.normalAxis() == normal) return false;
            // Two perpendicular edges only overlap their tiny corner square.
            // Sharing the actual endpoint, same height and creator is required.
            if (ends.stream().noneMatch(end -> isEndpointOf(ice, end))) return false;
        }
        return true;
    }

    private static boolean isEndpointOf(IceWallEntity ice, BlockPos point) {
        if (ice.getY() != point.getY()) return false;
        double x = point.getX() + .5, z = point.getZ() + .5;
        AABB box = ice.getBoundingBox();
        return switch (ice.normalAxis()) {
            case X -> x == ice.getX() && (z == box.minZ || z == box.maxZ);
            case Z -> z == ice.getZ() && (x == box.minX || x == box.maxX);
            case Y -> false;
        };
    }

    /** A short, exact cursor mark on a ground plane, represented only by an entity. */
    public static boolean wallStroke(ServerPlayer player, boolean advanced, Vec3 from, Vec3 to) {
        return placeStroke(player, advanced, from, to) != null;
    }

    @Nullable
    public static IceWallEntity placeStroke(ServerPlayer player, boolean advanced, Vec3 from, Vec3 to) {
        return placeStroke(player, advanced, from, to, -1, IceWallEntity.STROKE_INITIAL_HEIGHT);
    }

    @Nullable
    static IceWallEntity placeArcStroke(ServerPlayer player, Vec3 from, Vec3 to, double bottom, double top) {
        if (!Double.isFinite(bottom+top) || bottom<0 || top<=bottom || top>2) return null;
        return placeStroke(player, true, from, to, bottom, top);
    }

    @Nullable
    private static IceWallEntity placeStroke(ServerPlayer player, boolean advanced, Vec3 from, Vec3 to,
                                             double arcBottom, double initialTop) {
        if (!canBuild(player) || from == null || to == null
                || !Double.isFinite(from.x + from.y + from.z + to.x + to.y + to.z)
                || Math.abs(from.y - to.y) > .01) return null;
        Vec3 delta = new Vec3(to.x - from.x, 0, to.z - from.z);
        double length = delta.horizontalDistance();
        if (length < .04 || length > .49) return null;
        Vec3 center = from.add(delta.scale(.5));
        ServerLevel level = player.serverLevel();
        // The cast reserves no cells and changes no blocks. Check clear space above its
        // supported base too, so the floating beginning isn't created inside an obstacle.
        AABB volume = IceWallEntity.strokeBounds(center, delta, initialTop);
        var border = level.getWorldBorder();
        if (volume.minX < border.getMinX() || volume.maxX > border.getMaxX()
                || volume.minZ < border.getMinZ() || volume.maxZ > border.getMaxZ()) return null;

        // Check the actual line (including the ends), not only its two block columns.
        for (int i = 0; i <= 4; i++) if (!strokeGround(player, from.add(delta.scale(i * .25)))) return null;
        Vec3 eye = player.getEyePosition(), target = center.add(0, arcBottom>=0 ? (arcBottom+initialTop)*.5 : .025, 0);
        AABB sight = new AABB(eye, target).inflate(.002);
        if (!level.hasChunksAt(BlockPos.containing(sight.minX, sight.minY, sight.minZ),
                    BlockPos.containing(sight.maxX, sight.maxY, sight.maxZ))
                || level.clip(new ClipContext(eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player))
                    .getType() != HitResult.Type.MISS) return null;

        AABB interior = volume.deflate(.000001);
        BlockPos min = BlockPos.containing(interior.minX, interior.minY, interior.minZ);
        BlockPos max = BlockPos.containing(interior.maxX, interior.maxY, interior.maxZ);
        if (!strokeSpace(player, center, delta, interior)) return null;
        for (BlockPos at : BlockPos.betweenClosed(min, max)) {
            if (!strokeCell(player, at) || ForgeEventFactory.onBlockPlace(player,
                    BlockSnapshot.create(level.dimension(), level, at), Direction.UP)) return null;
        }
        // Events can modify the world. Never commit against a newly blocked volume.
        for (int i = 0; i <= 4; i++) if (!strokeGround(player, from.add(delta.scale(i * .25)))) return null;
        if (!strokeSpace(player, center, delta, interior)) return null;
        IceWallEntity barrier = IceWallEntity.TYPE.get().create(level);
        if (barrier == null) return null;
        if (arcBottom>=0) {
            barrier.initializeArcStroke(player.getUUID(), advanced, center, delta, arcBottom, initialTop);
        } else {
            barrier.initializeStroke(player.getUUID(), advanced, center, delta);
        }
        return level.addFreshEntity(barrier) ? barrier : null;
    }

    /** Read-only preflight for a connector. Each real segment is rechecked, including Forge hooks, on spawn. */
    static boolean arcJoinClear(ServerPlayer player,Vec3 from,Vec3 to,double impact,double half) {
        if (!canBuild(player) || Math.abs(from.y-to.y)>.01) return false;
        Vec3 delta=to.subtract(from);
        double len=delta.horizontalDistance();
        if (!Double.isFinite(len) || len<.04 || len>.49) return false;
        Vec3 center=from.lerp(to,.5), eye=player.getEyePosition(), target=center.add(0,impact,0);
        AABB volume=IceWallEntity.strokeBounds(center,delta,impact+half).deflate(.000001);
        ServerLevel level=player.serverLevel();
        var border=level.getWorldBorder();
        if (volume.minX<border.getMinX() || volume.maxX>border.getMaxX() ||
                volume.minZ<border.getMinZ() || volume.maxZ>border.getMaxZ() ||
                eye.distanceToSqr(target)>19) return false;
        for (int i=0;i<=4;i++) if (!strokeGround(player,from.lerp(to,i*.25))) return false;
        if (!strokeSpace(player,center,delta,volume)) return false;
        AABB sight=new AABB(eye,target).inflate(.002);
        if (!level.hasChunksAt(BlockPos.containing(sight.minX,sight.minY,sight.minZ),
                BlockPos.containing(sight.maxX,sight.maxY,sight.maxZ)) ||
                level.clip(new ClipContext(eye,target,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player))
                        .getType()!=HitResult.Type.MISS) return false;
        BlockPos min=BlockPos.containing(volume.minX,volume.minY,volume.minZ);
        BlockPos max=BlockPos.containing(volume.maxX,volume.maxY,volume.maxZ);
        for (BlockPos at:BlockPos.betweenClosed(min,max)) if (!strokeCell(player,at)) return false;
        return true;
    }

    /** Raise only the authorized portion of an existing cursor mark. No target is queued. */
    public static boolean raiseStroke(ServerPlayer player, IceWallEntity stroke, double requestedHeight) {
        ServerLevel level = player.serverLevel();
        long now = level.getGameTime();
        if (!canBuild(player) || stroke == null || !stroke.stroke() || stroke.arcStroke() || stroke.level() != level
                || !stroke.isOwner(player) || stroke.isRemoved() || stroke.remainingTicks() == 0
                || !stroke.mayRaiseStroke(now) || !Double.isFinite(requestedHeight)) return false;
        double previous = stroke.strokeHeight();
        float next = (float) Math.min(Math.min(stroke.advanced() ? 3 : 2, requestedHeight),
                previous + IceWallEntity.STROKE_HEIGHT_STEP);
        if (next - previous < .0005) return false;

        Vec3 center = stroke.position(), delta = stroke.strokeDelta();
        if (!strokeGround(player, center) || !strokeGround(player, center.add(delta.scale(.5)))
                || !strokeGround(player, center.subtract(delta.scale(.5)))) return false;
        AABB full = IceWallEntity.strokeBounds(center, delta, next);
        double oldTop = center.y + previous;
        AABB slice = new AABB(full.minX + .000001, oldTop + .000001, full.minZ + .000001,
                full.maxX - .000001, full.maxY - .000001, full.maxZ - .000001);
        BlockPos min = BlockPos.containing(slice.minX, slice.minY, slice.minZ);
        BlockPos max = BlockPos.containing(slice.maxX, slice.maxY, slice.maxZ);
        int lastRow = net.minecraft.util.Mth.floor(oldTop - .000001);
        if (!strokeSpace(player, center, delta, slice, stroke)) return false;
        for (BlockPos at : BlockPos.betweenClosed(min, max)) {
            if (!strokeCell(player, at)) return false;
            // Existing cells were checked on creation or when the crest first
            // entered them. Only a newly covered cell needs a new Forge probe.
            if (at.getY() > lastRow && ForgeEventFactory.onBlockPlace(player,
                    BlockSnapshot.create(level.dimension(), level, at), Direction.UP)) return false;
        }
        if (!strokeSpace(player, center, delta, slice, stroke)) return false;
        stroke.setStrokeHeight(next, now);
        return true;
    }

    /** Advance only a held cast's real visible band; neither edge can grow through a block or actor. */
    static boolean growArcStroke(ServerPlayer player, IceWallEntity arc, double targetTop) {
        ServerLevel level=player.serverLevel();
        long now=level.getGameTime();
        if (!canBuild(player) || !arc.arcStroke() || arc.level()!=level || !arc.isOwner(player) ||
                arc.isRemoved() || arc.remainingTicks()==0 || !arc.mayRaiseStroke(now) ||
                !Double.isFinite(targetTop)) return false;
        Vec3 center=arc.position(), delta=arc.strokeDelta();
        if (!strokeGround(player,center) || !strokeGround(player,center.add(delta.scale(.5))) ||
                !strokeGround(player,center.subtract(delta.scale(.5)))) return false;

        double bottom=arc.arcBottom(), top=arc.arcTop();
        double lower=Math.max(0,bottom-.115), upper=Math.min(Math.min(targetTop,2),top+.115);
        if (bottom-lower<.0005 || !arcGrowthSlice(player,arc,center,delta,lower,bottom,bottom,top)) lower=bottom;
        if (upper-top<.0005 || !arcGrowthSlice(player,arc,center,delta,top,upper,bottom,top)) upper=top;
        if (lower==bottom && upper==top) return false;
        arc.setArcSpan(lower,upper,now);
        return true;
    }

    private static boolean arcGrowthSlice(ServerPlayer player, IceWallEntity arc, Vec3 base, Vec3 delta,
                                          double minY, double maxY, double oldBottom, double oldTop) {
        ServerLevel level=player.serverLevel();
        AABB slice=IceWallEntity.strokeBounds(base.add(0,minY,0),delta,maxY-minY).deflate(.000001);
        if (!strokeSpace(player,base,delta,slice,arc)) return false;
        BlockPos min=BlockPos.containing(slice.minX,slice.minY,slice.minZ);
        BlockPos max=BlockPos.containing(slice.maxX,slice.maxY,slice.maxZ);
        int first=net.minecraft.util.Mth.floor(base.y+oldBottom+.000001);
        int last=net.minecraft.util.Mth.floor(base.y+oldTop-.000001);
        for (BlockPos at:BlockPos.betweenClosed(min,max)) {
            if (!strokeCell(player,at) || ((at.getY()<first || at.getY()>last) &&
                    ForgeEventFactory.onBlockPlace(player,BlockSnapshot.create(level.dimension(),level,at),Direction.UP)))
                return false;
        }
        return strokeSpace(player,base,delta,slice,arc);
    }

    @Nullable
    static IceWallEntity placeRoundShield(ServerPlayer player,Vec3 feet,Vec3 center,Vec3 normal,double radius,boolean lifted) {
        if (!roundShieldOpen(player,feet,center,normal,radius,null,0,true,lifted) ||
                !roundShieldOpen(player,feet,center,normal,radius,null,0,false,lifted)) return null;
        IceWallEntity wall=IceWallEntity.TYPE.get().create(player.serverLevel());
        if (wall==null) return null;
        wall.initializeRoundShield(player.getUUID(),center,normal,radius);
        return player.serverLevel().addFreshEntity(wall) ? wall : null;
    }

    static boolean growRoundShield(ServerPlayer player,Vec3 feet,IceWallEntity wall,double radius,boolean lifted) {
        long now=player.serverLevel().getGameTime();
        if (wall.isRemoved() || wall.level()!=player.serverLevel() || !wall.isOwner(player) ||
                !wall.mayGrowRoundShield(now) || radius-wall.shieldRadius()<.0005) return false;
        Vec3 center=wall.position(), normal=wall.shieldNormal();
        double previous=wall.shieldRadius();
        if (!roundShieldOpen(player,feet,center,normal,radius,wall,previous,true,lifted) ||
                !roundShieldOpen(player,feet,center,normal,radius,wall,previous,false,lifted)) return false;
        wall.growRoundShield(radius,now);
        return true;
    }

    private static boolean roundShieldOpen(ServerPlayer player,Vec3 feet,Vec3 center,Vec3 normal,double radius,
                                           @Nullable IceWallEntity self,double previous,boolean permissions,boolean lifted) {
        if (!canBuild(player) || !Double.isFinite(center.x+center.y+center.z+radius) ||
                radius<=0 || radius>1.67 || !Double.isFinite(normal.lengthSqr()) ||
                Math.abs(normal.lengthSqr()-1)>.0001 || center.distanceToSqr(player.getEyePosition())>2.7*2.7 ||
                player.position().distanceToSqr(feet)>2.25) return false;
        ServerLevel level=player.serverLevel();
        if (!lifted) {
            Vec3 bearing=new Vec3(normal.x,0,normal.z);
            if (bearing.lengthSqr()<1e-9) bearing=Vec3.directionFromRotation(0,player.getYRot());
            else bearing=bearing.normalize();
            // Gate on the original forward footprint, not the tilted disc's center.
            Double support=arcSurface(player,feet,feet.add(bearing.scale(IceCombat.ARC_DEPTH)),bearing);
            if (support==null || Double.isFinite(support)) return false;
        }
        AABB bounds=RoundShieldGeometry.bounds(center,normal,radius);
        var border=level.getWorldBorder();
        if (bounds.minX<border.getMinX() || bounds.maxX>border.getMaxX() ||
                bounds.minZ<border.getMinZ() || bounds.maxZ>border.getMaxZ()) return false;
        BlockPos min=BlockPos.containing(bounds.minX,bounds.minY,bounds.minZ);
        BlockPos max=BlockPos.containing(bounds.maxX,bounds.maxY,bounds.maxZ);
        Vec3 eye=player.getEyePosition();
        AABB sight=new AABB(eye,center);
        if (!level.hasChunksAt(min,max) || !level.hasChunksAt(
                BlockPos.containing(sight.minX,sight.minY,sight.minZ),
                BlockPos.containing(sight.maxX,sight.maxY,sight.maxZ)) ||
                level.clip(new ClipContext(eye,center,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player))
                        .getType()!=HitResult.Type.MISS) return false;

        for (VoxelShape shape:level.getBlockCollisions(player,bounds.deflate(.000001))) {
            for (AABB box:shape.toAabbs()) {
                if (RoundShieldGeometry.touches(center,normal,radius,box)) return false;
            }
        }
        for (Entity occupant:level.getEntities(player,bounds,IceTerrain::spaceOccupant)) {
            if (occupant!=self && RoundShieldGeometry.touches(center,normal,radius,occupant.getBoundingBox()))
                return false;
        }
        for (BlockPos at:BlockPos.betweenClosed(min,max)) {
            AABB cell=new AABB(at);
            if (!RoundShieldGeometry.touches(center,normal,radius,cell)) continue;
            if (!strokeCell(player,at) || (permissions && !RoundShieldGeometry.touches(center,normal,previous,cell) &&
                    ForgeEventFactory.onBlockPlace(player,BlockSnapshot.create(level.dimension(),level,at),Direction.UP)))
                return false;
        }
        return true;
    }

    /**
     * Interpret the intended forward footprint, not the caster's footing. A real nearby
     * solid top selects the grounded wall even if placement there will later be denied.
     * NaN is verified open support; null means the terrain wasn't available to check.
     */
    @Nullable
    static Double arcSurface(ServerPlayer player,Vec3 feet,Vec3 target,Vec3 normal) {
        ServerLevel level=player.serverLevel();
        Vec3 side=new Vec3(-normal.z,0,normal.x);
        double low=feet.y-.70, high=feet.y+1.02, nearby=Double.NaN;
        for (double offset:new double[]{0,-.26,.26}) {
            double x=target.x+side.x*offset, z=target.z+side.z*offset;
            int columnX=net.minecraft.util.Mth.floor(x), columnZ=net.minecraft.util.Mth.floor(z);
            if (!level.hasChunkAt(BlockPos.containing(x,feet.y,z))) return null;
            double top=Double.NaN;
            for (int y=net.minecraft.util.Mth.floor(low)-1;y<=net.minecraft.util.Mth.floor(high);y++) {
                BlockPos at=new BlockPos(columnX,y,columnZ);
                if (level.isOutsideBuildHeight(at)) continue;
                BlockState state=level.getBlockState(at);
                for (AABB shape:state.getCollisionShape(level,at).toAabbs()) {
                    // Fluids and temporary entity ice have no native collision top.
                    double height=y+shape.maxY, localX=x-columnX, localZ=z-columnZ;
                    if (height<low-.002 || height>high+.002 || shape.getXsize()<.17 || shape.getZsize()<.17 ||
                            localX<shape.minX-.0002 || localX>shape.maxX+.0002 ||
                            localZ<shape.minZ-.0002 || localZ>shape.maxZ+.0002) continue;
                    if (!Double.isFinite(top) || height>top) top=height;
                }
            }
            if (Double.isFinite(top)) {
                if (offset==0) return top;
                if (!Double.isFinite(nearby) || Math.abs(top-feet.y)<Math.abs(nearby-feet.y)) nearby=top;
            }
        }
        return nearby;
    }

    static boolean arcFooting(ServerPlayer player, Vec3 anchor) {
        if (!canBuild(player)) return false;
        if (strokeGround(player,anchor)) return true;
        // Top of a dry walkable trail is 1/8 above the native floor. Check that the
        // anchored feet actually touch the sheet and the sheet is still backed here.
        double half=player.getBbWidth()*.5-.001;
        AABB soles=new AABB(anchor.x-half,anchor.y-.018,anchor.z-half,
                anchor.x+half,anchor.y+.005,anchor.z+half);
        for (IceTrailEntity sheet:player.serverLevel().getEntitiesOfClass(IceTrailEntity.class,soles)) {
            double gap=anchor.y-sheet.getBoundingBox().maxY;
            if (gap>=-.005 && gap<=.018 && backedDryTrail(player,sheet) &&
                    strokeGround(player,new Vec3(anchor.x,sheet.getY(),anchor.z))) return true;
        }
        return false;
    }

    private static boolean strokeGround(ServerPlayer player, Vec3 point) {
        ServerLevel level = player.serverLevel();
        // A ray exactly on a block edge can be reported by either of its supporting faces.
        for (double dx : STROKE_EDGE_PROBE) for (double dz : STROKE_EDGE_PROBE) {
            BlockPos at = BlockPos.containing(point.x + dx, point.y - .002, point.z + dz);
            if (level.isOutsideBuildHeight(at) || !level.hasChunkAt(at) || !player.mayInteract(level, at)) continue;
            BlockState state = level.getBlockState(at);
            if (state.hasBlockEntity() || !state.getFluidState().isEmpty()) continue;
            double x = point.x - at.getX(), z = point.z - at.getZ();
            for (AABB shape : state.getCollisionShape(level, at).toAabbs()) {
                if (Math.abs(at.getY() + shape.maxY - point.y) > .011
                        || shape.getXsize() < .17 || shape.getZsize() < .17) continue;
                if (x >= shape.minX - .0002 && x <= shape.maxX + .0002
                        && z >= shape.minZ - .0002 && z <= shape.maxZ + .0002) return true;
            }
        }
        return false;
    }

    private static final double[] STROKE_EDGE_PROBE = {0, -.0001, .0001};

    private static boolean strokeCell(ServerPlayer player, BlockPos at) {
        ServerLevel level = player.serverLevel();
        if (level.isOutsideBuildHeight(at) || !level.hasChunkAt(at) || !player.mayInteract(level, at)) return false;
        BlockState state = level.getBlockState(at);
        return !state.hasBlockEntity() && state.getFluidState().isEmpty();
    }

    private static boolean strokeSpace(ServerPlayer player, Vec3 center, Vec3 delta, AABB volume) {
        return strokeSpace(player, center, delta, volume, null);
    }

    private static boolean strokeSpace(ServerPlayer player, Vec3 center, Vec3 delta, AABB volume,
                                       @Nullable IceWallEntity self) {
        ServerLevel level = player.serverLevel();
        if (!level.hasChunksAt(BlockPos.containing(volume.minX, volume.minY, volume.minZ),
                BlockPos.containing(volume.maxX, volume.maxY, volume.maxZ))
                || level.getBlockCollisions(player, volume).iterator().hasNext()) return false;
        for (Entity occupant : level.getEntities(player, volume, IceTerrain::spaceOccupant)) {
            if (occupant == self) continue;
            // A dry sheet sharing the wall's real supporting plane is floor dressing.
            // Do not exempt water sheets, floating ice or a sheet on a different level.
            if (occupant instanceof IceTrailEntity sheet && Math.abs(sheet.getY()-center.y)<.011 &&
                    backedDryTrail(player,sheet)) continue;
            if (!(occupant instanceof IceWallEntity wall) || !wall.stroke() || !wall.isOwner(player)) return false;
            Vec3 adjacent = wall.strokeDelta();
            if (!strokePlanarOverlap(center, delta, wall.position(), adjacent)) continue;
            if (Math.abs(wall.getY() - center.y) > .01
                    || !strokeJoint(center, delta, wall.position(), adjacent)) return false;
        }
        return true;
    }

    private static boolean strokePlanarOverlap(Vec3 a, Vec3 ad, Vec3 b, Vec3 bd) {
        Vec3 u = ad.normalize(), v = bd.normalize();
        Vec3 un = new Vec3(-u.z, 0, u.x), vn = new Vec3(-v.z, 0, v.x);
        double thickness = IceWallEntity.STROKE_HALF_THICKNESS;
        Vec3 gap = b.subtract(a);
        for (Vec3 axis : new Vec3[]{u, un, v, vn}) {
            double support = .5 * (Math.abs(axis.dot(ad)) + Math.abs(axis.dot(bd)))
                    + thickness * (Math.abs(axis.dot(un)) + Math.abs(axis.dot(vn)));
            if (Math.abs(gap.dot(axis)) >= support - .00001) return false;
        }
        return true;
    }

    private static boolean strokeJoint(Vec3 a, Vec3 ad, Vec3 b, Vec3 bd) {
        Vec3 u = ad.normalize(), v = bd.normalize();
        for (int as : new int[]{-1, 1}) for (int bs : new int[]{-1, 1}) {
            if (a.add(ad.scale(as * .5)).distanceToSqr(b.add(bd.scale(bs * .5))) > .0016) continue;
            // Parallel retracing from a shared point isn't a new crack.
            if (u.dot(v) * as * bs < .94) return true;
        }
        return false;
    }

    /** Owner-aware barrier; this never changes a block state. */
    private static boolean spawnWall(ServerPlayer player, boolean advanced, BlockPos base, Direction facing) {
        ServerLevel level = player.serverLevel();
        Direction side = facing.getClockWise();
        Direction.Axis normal = facing.getAxis();
        AABB panel = IceWallEntity.bounds(base.getX() + .5, base.getY(), base.getZ() + .5, normal, advanced);
        if (!openPanel(player, panel, base, side, advanced)) return false;

        int radius = advanced ? 2 : 1, height = advanced ? 3 : 2;
        for (int x = -radius; x <= radius; x++) {
            for (int y = 0; y < height; y++) {
                BlockPos pos = base.relative(side, x).above(y);
                if (!openCell(player, pos)) return false;
                // Use Forge's pre-placement protection check (as for Frost Walker), but
                // only spawn the entity; the snapshot is never written to the world.
                if (ForgeEventFactory.onBlockPlace(player, BlockSnapshot.create(level.dimension(), level, pos),
                        Direction.UP)) return false;
            }
        }
        // A protection listener may have put a block/entity in the space.
        if (!openPanel(player, panel, base, side, advanced)) return false;
        IceWallEntity barrier = IceWallEntity.TYPE.get().create(level);
        if (barrier == null) return false;
        barrier.initialize(player.getUUID(), normal, advanced, panel.getCenter().x, base.getY(), panel.getCenter().z);
        return level.addFreshEntity(barrier);
    }

    private static boolean openPanel(ServerPlayer player, AABB panel, BlockPos base, Direction side, boolean advanced) {
        ServerLevel level = player.serverLevel();
        var border = level.getWorldBorder();
        if (panel.minX < border.getMinX() || panel.maxX > border.getMaxX()
                || panel.minZ < border.getMinZ() || panel.maxZ > border.getMaxZ()) return false;
        int radius = advanced ? 2 : 1, height = advanced ? 3 : 2;
        for (int x = -radius; x <= radius; x++) {
            for (int y = 0; y < height; y++) {
                if (!openCell(player, base.relative(side, x).above(y))) return false;
            }
        }
        return level.getEntities(player, panel.deflate(.000001), IceTerrain::spaceOccupant).isEmpty();
    }

    private static boolean openCell(ServerPlayer player, BlockPos pos) {
        ServerLevel level = player.serverLevel();
        return !level.isOutsideBuildHeight(pos) && level.hasChunkAt(pos) && player.mayInteract(level, pos)
                && level.getBlockState(pos).isAir() && level.getBlockEntity(pos) == null;
    }

    private static boolean canBuild(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && player.mayBuild()
                && !player.serverLevel().captureBlockSnapshots;
    }

    // Kept only so old saved, scheduled block walls can decode and melt.
    private static final class IceWall extends TemporaryIce {
        // The axis is the wall normal, not the left-to-right direction.
        private static final EnumProperty<Direction.Axis> NORMAL = BlockStateProperties.HORIZONTAL_AXIS;
        private static final VoxelShape X_NORMAL = Block.box(6, 0, 0, 10, 16, 16);
        private static final VoxelShape Z_NORMAL = Block.box(0, 0, 6, 16, 16, 10);

        IceWall() {
            super(1.15f);
            // Older saves without an axis decode using this default.
            registerDefaultState(stateDefinition.any().setValue(NORMAL, Direction.Axis.Z));
        }

        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> states) {
            states.add(NORMAL);
        }

        @Override public VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext ctx) {
            return state.getValue(NORMAL) == Direction.Axis.X ? X_NORMAL : Z_NORMAL;
        }

        @Override public BlockState rotate(BlockState state, Rotation rotation) {
            return switch (rotation) {
                case CLOCKWISE_90, COUNTERCLOCKWISE_90 -> state.setValue(NORMAL,
                        state.getValue(NORMAL) == Direction.Axis.X ? Direction.Axis.Z : Direction.Axis.X);
                default -> state;
            };
        }

        @Override public boolean skipRendering(BlockState state, BlockState adjacent, Direction side) {
            Direction.Axis normal = state.getValue(NORMAL);
            return adjacent.is(this) && adjacent.getValue(NORMAL) == normal && side.getAxis() != normal;
        }
    }

    private static class TemporaryIce extends HalfTransparentBlock {
        TemporaryIce(float hardness) {
            super(Properties.of().mapColor(MapColor.ICE).strength(hardness).sound(SoundType.GLASS)
                    .friction(.95f).noOcclusion().noLootTable().pushReaction(PushReaction.BLOCK)
                    .isValidSpawn((state, level, pos, type) -> false));
        }

        @Override public void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (level.getBlockState(pos) != state) return;
            level.setBlockAndUpdate(pos, state.getFluidState().createLegacyBlock());
        }

    }
}
