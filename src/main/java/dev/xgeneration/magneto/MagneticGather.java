package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.entity.PartEntity;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/** The second Magneto skill. Only server-removed world material can become a transient charge. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticGather {
    public static final int CAPACITY = 300, ADVANCED_CAPACITY = 600, NATURAL_CAST_LIMIT = 12;
    private static final int MOVING_TICKS = 40;
    private static final int NATURAL_WITH_METAL_STEP = 16;
    private static final int COLLECTION_STEP = 4, BLOCK_POINTS = 8, COOLDOWN = 60;
    private static final int MAX_BALL_TICKS = 20;
    // This is only a missing-callback fail-safe, not a duration or cooldown for a held cast.
    private static final int STALE_CAST_TICKS = 8, STALE_ITEM_TICKS = 2, MAX_ITEM_FLIGHT_TICKS = 32;
    private static final int BLOCK_SCAN_INTERVAL = 10, BLOCK_PROBES_PER_PULSE = 18, BLOCK_SOURCES_PER_PULSE = 2;
    private static final int MAX_DROP_CANDIDATES = 40;
    private static final double EXTERNAL_SHIFT_SQR = .82 * .82;
    private static final double ORB_CONTACT_SQR = .17 * .17;
    private static final double FLIGHT_SPEED = .67;
    private static final String ITEM_FLIGHT = "xgeneration:magneto_gather_flight";
    private static final EntityTypeTest<Entity,ItemEntity> ITEMS = EntityTypeTest.forClass(ItemEntity.class);
    private static final String READY = "xgeneration:magneto_gather_ready";
    private static final Map<UUID, Cast> CASTS = new HashMap<>();
    private static final Map<UUID, Cast> DROP_LOCKS = new HashMap<>();
    private static final Map<UUID, BallFlight> BALLS = new HashMap<>();
    private static int shotSerial;

    private static final class Cast {
        final ServerLevel world;
        final int ownerId, capacity;
        int movingTicks;
        long movementSample = Long.MIN_VALUE, orbLeaseUntil = Long.MIN_VALUE;
        Vec3 lastFeet, scanCenter;
        double sourceRange;
        MagnetoGatherOrbSync.Form form = MagnetoGatherOrbSync.Form.GATHERING;
        long lastHoldTick, nextCollect, nextBlockScan, nextNaturalTrickle;
        int mass, naturalMass, blockCursor, naturalCursor;
        boolean preferDrop, committingVolley;
        BlockPos lastBlockProbe, lastNaturalProbe;
        final List<BlockPos> blocks = new ArrayList<>(), naturalBlocks = new ArrayList<>();
        final Map<BlockPos, Long> deniedBlocks = new HashMap<>();
        DropCharge pending;
        UUID deniedDrop;
        long denyUntil;

        Cast(ServerPlayer player) {
            ownerId = player.getId();
            int rank = MagnetoProgression.level(player);
            capacity = rank >= 2 ? ADVANCED_CAPACITY : CAPACITY;
            sourceRange = MagneticGatherRange.radius(rank);
            lastFeet = player.position();
            world = player.serverLevel();
            lastHoldTick = world.getGameTime();
            nextCollect = lastHoldTick;
        }
    }

    private static final class DropCharge {
        final ItemEntity drop;
        final ItemStack snapshot;
        final Vec3 origin, sourceCenter;
        final int value, travelTicks;
        final double maxStep;
        final long started;
        Vec3 lastPosition;
        long lastMotion = Long.MIN_VALUE;

        DropCharge(ServerPlayer actor, ItemEntity drop, int value, long clock,Cast cast) {
            this.drop = drop;
            snapshot = drop.getItem().copy();
            origin = lastPosition = drop.position();
            sourceCenter = drop.getBoundingBox().getCenter();
            this.value = value;
            started = clock;
            boolean boosted = toOrb(cast) && cast.capacity == ADVANCED_CAPACITY;
            maxStep = boosted ? .79 : FLIGHT_SPEED;
            double length = drop.getBoundingBox().getCenter().distanceTo(MagnetoGatherFx.collectPoint(actor,1,toOrb(cast)));
            int weightDelay = Math.min(5,(value - 1)/14);
            int nativeTicks = Math.max(6,Math.min(18, 4 + (int)Math.ceil(1.65*length) + weightDelay));
            travelTicks = boosted ? Math.max(4,(nativeTicks*3+3)/4) : nativeTicks;
        }
    }

    private static final class BallFlight {
        final UUID caster;
        final int entityId, id, mass, capacity;
        final ServerLevel world;
        final Vec3 origin, direction;
        final double speed;
        Vec3 position;
        double remaining;
        long lastTick;
        int age;

        BallFlight(ServerPlayer actor, int id, int mass, int capacity, Vec3 origin, Vec3 direction, double range) {
            caster = actor.getUUID();
            entityId = actor.getId();
            world = actor.serverLevel();
            this.id = id;
            this.mass = mass;
            this.capacity = capacity;
            this.origin = position = origin;
            this.direction = direction;
            remaining = range;
            speed = 1.15 + .35*Math.min(mass,CAPACITY)/CAPACITY;
            lastTick = world.getGameTime();
        }
    }

    /** Read-only server snapshot, also useful for testing that release never hurts at a distance instantly. */
    public record FlightView(int id, int mass, Vec3 origin, Vec3 position, Vec3 velocity, int age) {}

    public static FlightView activeFlight(ServerPlayer actor) {
        var ball = BALLS.get(actor.getUUID());
        return ball == null || ball.entityId != actor.getId() || ball.world != actor.serverLevel() ? null
            : new FlightView(ball.id, ball.mass, ball.origin, ball.position, ball.direction.scale(ball.speed), ball.age);
    }

    private record BlockSource(BlockPos pos, BlockState material,int credited) {}
    private record Debit(int removed,int credited) {}

    private MagneticGather() {}

    public static boolean begin(ServerPlayer actor) {
        if (!usable(actor) || MagnetoPreview.isInterceptHeld(actor) || remainingCooldown(actor) > 0) return false;
        var old = CASTS.get(actor.getUUID());
        if (old != null) {
            if (valid(actor, old)) {
                if (extracting(old)) return true; // native duplicate is not a fresh movement grant
                if (old.form != MagnetoGatherOrbSync.Form.HELD) return false;
                old.form = bankForm(old);
                old.lastHoldTick = old.world.getGameTime();
                old.lastFeet = actor.position();
                old.movementSample = Long.MIN_VALUE;
                old.movingTicks = 0;
                old.naturalMass = 0;
                MagnetoBankMotion.brace(actor);
                display(actor,old);
                return true;
            }
            cancel(actor);
            if (remainingCooldown(actor) > 0) return false;
        }
        var cast = new Cast(actor);
        CASTS.put(actor.getUUID(),cast);
        MagnetoBankMotion.brace(actor);
        display(actor,cast);
        return true;
    }

    /** Called only through the native held ability. The watchdog does not advance gathering. */
    public static boolean tick(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        if (cast == null) return false;
        long now = cast.world.getGameTime();
        if (!valid(actor, cast)) {
            cancel(actor);
            return false;
        }
        if (!extracting(cast)) return true;
        syncSourceRange(actor,cast);
        cast.lastHoldTick = now;
        if (toOrb(cast) && now >= cast.orbLeaseUntil) {
            setOrbGathering(actor,false);
            if (!stillCasting(actor,cast) || !extracting(cast)) return true;
        }
        // Preparing a regional block selection must not drain the material being highlighted.
        if (!toOrb(cast) && cast.mass==0 && MagnetoBlockControl.selecting(actor)) {
            resetDrop(cast);
            MagnetoBlockControl.preview(actor,false);
            return true;
        }
        MagnetoBlockControl.clearPreview(actor);
        if (toOrb(cast)) {
            if (movementEndedGather(actor,cast,now)) return release(actor);
        } else {
            // Banked movement is held in place, not charged against the orb's walking budget.
            MagnetoBankMotion.brace(actor);
            cast.lastFeet = actor.position();
        }
        if (now < cast.nextCollect) {
            advanceFlight(actor, cast, now);
            if (!stillCasting(actor,cast)) return false;
            display(actor,cast);
            return true;
        }
        cast.nextCollect = now + COLLECTION_STEP;

        if (cast.pending != null && !sameDrop(actor, cast, cast.pending)) resetDrop(cast);
        if (space(actor,cast) > 0) {
            // Reserve real capacity for the pending unit, without counting it as charge.
            // Alternating successful categories prevents a stack or a vein monopolizing the field.
            boolean workedMetal = false;
            if (cast.preferDrop) {
                if (advanceDrop(actor, cast)) { cast.preferDrop = false; workedMetal = true; }
                else if (stillCasting(actor,cast) && collectBlocks(actor, cast, now)) { cast.preferDrop = true; workedMetal = true; }
            } else {
                if (collectBlocks(actor, cast, now)) { cast.preferDrop = true; workedMetal = true; }
                else if (stillCasting(actor,cast) && advanceDrop(actor, cast)) { cast.preferDrop = false; workedMetal = true; }
            }
            // An occasional trace even among metals; never replaces a metal pulse
            // and cannot spend the space reserved for a real item still in flight.
            if (stillCasting(actor,cast) && (!workedMetal || now >= cast.nextNaturalTrickle))
                collectNatural(actor,cast,now);
        }
        if (!stillCasting(actor,cast)) return false;
        // Fresh real material gets first claim; never spend a unit reserved for an in-flight drop.
        if (stillCasting(actor,cast) && toOrb(cast)) injectReserve(actor,cast);
        advanceFlight(actor, cast, now);
        if (!stillCasting(actor,cast)) return false;
        display(actor,cast);
        return true;
    }

    private static boolean movementEndedGather(ServerPlayer actor,Cast cast,long now) {
        Vec3 feet = actor.position(), old = cast.lastFeet;
        cast.lastFeet = feet;
        // Mouse-look, jumping straight up, idle jitter and duplicate native ticks don't spend walking time.
        double x = feet.x-old.x, z = feet.z-old.z;
        if (x*x+z*z < .0001 || cast.movementSample == now) return false;
        cast.movementSample = now;
        return cast.capacity == CAPACITY || ++cast.movingTicks >= MOVING_TICKS;
    }

    private static boolean collectBlocks(ServerPlayer actor, Cast cast, long now) {
        int reserved = cast.pending == null ? 0 : cast.pending.value;
        int points = toOrb(cast) && cast.capacity == ADVANCED_CAPACITY ? 12 : BLOCK_POINTS;
        int budget = Math.min(points, space(actor,cast) - reserved);
        if (budget <= 0 || !actor.mayBuild()) return false;
        Vec3 center = sourceCenter(actor);
        if (needsBlockScan(cast,center,now)) refreshBlocks(cast, center, now);

        var paid = new ArrayList<BlockSource>(BLOCK_SOURCES_PER_PULSE);
        int count = cast.blocks.size();
        int probes = Math.min(count, BLOCK_PROBES_PER_PULSE);
        for (int n = 0; n < probes && budget > 0 && stillCasting(actor,cast); n++) {
            BlockPos at = cast.blocks.get(cast.blockCursor);
            cast.blockCursor = (cast.blockCursor + 1) % count;
            cast.lastBlockProbe = at;
            if (now < cast.deniedBlocks.getOrDefault(at,Long.MIN_VALUE)
                    || !safeBlock(actor,cast,at,center) || !blockVisible(cast.world,actor,at)) continue;
            var reserve = MagneticBlockMass.peek(cast.world,at);
            if (reserve.capacity() <= 0 || reserve.remaining() <= 1) continue;
            var material = cast.world.getBlockState(at);
            // Give the first source a half pulse when peers may share it. All sources
            // together share a single route- and level-specific budget per four ticks.
            int requested = paid.isEmpty() && count > 1 ? Math.min(budget,points/2) : budget;
            var debit = takeBlock(actor, cast, at, requested);
            if (debit.removed() <= 0) {
                cast.deniedBlocks.put(at,now+20);
                continue;
            }
            paid.add(new BlockSource(at,material,debit.credited()));
            budget -= debit.removed();
            if (paid.size() >= BLOCK_SOURCES_PER_PULSE) break;
        }
        if (budget > 0 && paid.size() == 1 && stillCasting(actor,cast)) {
            // An isolated usable block gets a full pulse, even if protected or occluded
            // neighbors were in the scan. Visuals below still emit once for each source.
            var source = paid.get(0);
            if (safeBlock(actor,cast,source.pos(),sourceCenter(actor)) && blockVisible(cast.world,actor,source.pos())) {
                var extra = takeBlock(actor, cast, source.pos(), budget);
                paid.set(0,new BlockSource(source.pos(),source.material(),source.credited()+extra.credited()));
            }
        }
        if (stillCasting(actor,cast)) {
            for (var source : paid) {
                var reserve = MagneticBlockMass.peek(cast.world,source.pos());
                MagnetoGatherFx.pullBlock(cast.world, actor, source.pos(), source.material(),
                    reserve.remaining(), reserve.capacity(),toOrb(cast),paidAirWeight(actor,cast,source.credited()));
            }
        }
        return !paid.isEmpty();
    }

    private static boolean collectNatural(ServerPlayer actor, Cast cast, long now) {
        int reserved = cast.pending == null ? 0 : cast.pending.value;
        if (cast.naturalMass >= NATURAL_CAST_LIMIT || space(actor,cast)-reserved <= 0 || !actor.mayBuild()) return false;
        Vec3 center = sourceCenter(actor);
        if (needsBlockScan(cast,center,now)) refreshBlocks(cast,center,now);
        int count = cast.naturalBlocks.size();
        for (int n=0; n<Math.min(count,BLOCK_PROBES_PER_PULSE) && stillCasting(actor,cast); n++) {
            var pos = cast.naturalBlocks.get(cast.naturalCursor);
            cast.naturalCursor = (cast.naturalCursor+1)%count;
            cast.lastNaturalProbe = pos;
            if (now < cast.deniedBlocks.getOrDefault(pos,Long.MIN_VALUE)
                    || !sourceInRange(cast.sourceRange,center,pos)
                    || !cast.world.hasChunkAt(pos) || !cast.world.getWorldBorder().isWithinBounds(pos)) continue;
            var material = cast.world.getBlockState(pos);
            if (MagnetoNaturalMass.capacity(material) <= 1 || !blockVisible(cast.world,actor,pos)) continue;
            var before = MagneticBlockMass.peekNatural(cast.world,pos);
            if (before.remaining() <= 1) continue;

            // Re-read the authoritative rank and position immediately before a paid debit.
            if (!sourceInRange(liveSourceRange(actor),sourceCenter(actor),pos)) continue;
            if (MagneticBlockMass.drainNatural(actor,pos) <= 0) {
                cast.deniedBlocks.put(pos,now+20);
                continue;
            }
            if (!stillCasting(actor,cast)) return false;
            cast.naturalMass++;
            int credited=creditPaid(actor,cast,1);
            cast.nextNaturalTrickle = now+NATURAL_WITH_METAL_STEP;
            var after = MagneticBlockMass.peekNatural(cast.world,pos);
            MagnetoGatherFx.pullNaturalBlock(cast.world,actor,pos,material,after.remaining(),after.capacity(),toOrb(cast),paidAirWeight(actor,cast,credited));
            return true;
        }
        return false;
    }

    private static Debit takeBlock(ServerPlayer actor, Cast cast, BlockPos pos, int request) {
        if (!stillCasting(actor,cast) || !sourceInRange(liveSourceRange(actor),sourceCenter(actor),pos))
            return new Debit(0,0);
        int used = MagneticBlockMass.drain(actor,pos,request);
        return new Debit(used,used > 0 && stillCasting(actor,cast) ? creditPaid(actor,cast,used) : 0);
    }

    // Presentation metadata only: paid world source, independently owned personal reserve and airborne self-bank.
    private static int paidAirWeight(ServerPlayer p,Cast cast,int credit) {
        return credit>0 && !toOrb(cast) && !p.onGround() && MagnetoFlightController.bankHovering(p) ? credit : 0;
    }

    static double liveSourceRange(ServerPlayer actor) {
        return MagneticGatherRange.radius(MagnetoProgression.level(actor));
    }

    private static boolean sourceInRange(double range,Vec3 center,BlockPos source) {
        return MagneticGatherRange.contains(range,center.x,center.y,center.z,
            source.getX()+.5,source.getY()+.5,source.getZ()+.5);
    }

    private static void syncSourceRange(ServerPlayer actor,Cast cast) {
        double range = liveSourceRange(actor);
        if (range == cast.sourceRange) return;
        cast.sourceRange = range;
        // The same held cast can progress or down-rank. Start fresh nearest-first
        // instead of inheriting a cursor in the old radius. Actual item eligibility
        // rechecks live range on every movement tick (and again on arrival).
        cast.scanCenter = null;
        cast.nextBlockScan = Long.MIN_VALUE;
        cast.lastBlockProbe = cast.lastNaturalProbe = null;
        cast.blockCursor = cast.naturalCursor = 0;
        if (cast.pending != null && !usableDrop(actor,cast,cast.pending.drop)) resetDrop(cast);
    }

    private static boolean needsBlockScan(Cast cast,Vec3 center,long now) {
        return now >= cast.nextBlockScan || cast.scanCenter == null
            || !MagneticGatherRange.cacheCovers(cast.scanCenter.x,cast.scanCenter.y,cast.scanCenter.z,
                center.x,center.y,center.z);
    }

    private static void refreshBlocks(Cast cast, Vec3 center, long now) {
        cast.nextBlockScan = now + BLOCK_SCAN_INTERVAL;
        cast.scanCenter = center;
        cast.deniedBlocks.entrySet().removeIf(e -> e.getValue() <= now);
        cast.blocks.clear();
        cast.naturalBlocks.clear();
        final double reach = cast.sourceRange + MagneticGatherRange.SCAN_PADDING;
        final double reachSqr = reach*reach;
        final int minX = Mth.ceil(center.x-reach-.5), maxX = Mth.floor(center.x+reach-.5);
        final int minZ = Mth.ceil(center.z-reach-.5), maxZ = Mth.floor(center.z+reach-.5);
        final int floor = cast.world.getMinBuildHeight(), roof = cast.world.getMaxBuildHeight()-1;
        final boolean natural = cast.naturalMass < NATURAL_CAST_LIMIT;
        var at = new BlockPos.MutableBlockPos();
        // One material classification per immutable state per refresh, not per
        // terrain cell. Do not retain this beyond the scan (tag reloads stay live).
        var kinds = new IdentityHashMap<BlockState,Integer>();
        // Traverse loaded chunk columns once, then just the actual cached sphere.
        // No call that loads/generates chunks is made by this scan. Sorting uses
        // primitive squared distance, avoiding per-comparison Vec3 allocations.
        for (int cx=minX>>4;cx<=maxX>>4;cx++) for (int cz=minZ>>4;cz<=maxZ>>4;cz++) {
            var chunk=cast.world.getChunkSource().getChunkNow(cx,cz);
            if (chunk == null) continue;
            for (int x=Math.max(minX,cx<<4); x<=Math.min(maxX,(cx<<4)+15); x++) {
                double dx=x+.5-center.x;
                for (int z=Math.max(minZ,cz<<4); z<=Math.min(maxZ,(cz<<4)+15); z++) {
                    double dz=z+.5-center.z;
                    double dySqr=reachSqr-dx*dx-dz*dz;
                    if (dySqr < 0 || !cast.world.getWorldBorder().isWithinBounds(at.set(x,floor,z))) continue;
                    double dy=Math.sqrt(dySqr);
                    int minY=Math.max(floor,Mth.ceil(center.y-dy-.5));
                    int maxY=Math.min(roof,Mth.floor(center.y+dy-.5));
                    for (int y=minY;y<=maxY;y++) {
                        at.set(x,y,z);
                        var state=chunk.getBlockState(at);
                        if (state.hasBlockEntity() || state.isAir()) continue;
                        Integer kind=kinds.get(state);
                        if (kind==null) {
                            kind=MagnetoMetal.isMetal(state) ? 1
                                : natural && MagnetoNaturalMass.capacity(state)>1 ? 2 : 0;
                            kinds.put(state,kind);
                        }
                        if (kind==1) cast.blocks.add(at.immutable());
                        else if (kind==2) cast.naturalBlocks.add(at.immutable());
                    }
                }
            }
        }
        var order = Comparator.comparingDouble((BlockPos pos) -> MagneticGatherRange.distanceSqr(
            center.x,center.y,center.z,pos.getX()+.5,pos.getY()+.5,pos.getZ()+.5))
            .thenComparingInt(BlockPos::getY).thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ);
        cast.blocks.sort(order);
        cast.naturalBlocks.sort(order);
        cast.blockCursor = scanCursor(cast.blocks, cast.lastBlockProbe, cast.blockCursor);
        cast.naturalCursor = scanCursor(cast.naturalBlocks, cast.lastNaturalProbe, cast.naturalCursor);
    }

    private static int scanCursor(List<BlockPos> list, BlockPos lastProbe, int previousCursor) {
        if (list.isEmpty()) return 0;
        int index = list.indexOf(lastProbe);
        return (index >= 0 ? index+1 : previousCursor)%list.size();
    }

    private static boolean safeBlock(ServerPlayer actor,Cast cast, BlockPos at, Vec3 center) {
        if (!sourceInRange(Math.min(cast.sourceRange,liveSourceRange(actor)),center,at)
                || !cast.world.hasChunkAt(at) || !cast.world.getWorldBorder().isWithinBounds(at)) return false;
        var state = cast.world.getBlockState(at);
        return !state.hasBlockEntity() && !state.isAir() && MagnetoMetal.isMetal(state);
    }

    private static boolean blockVisible(ServerLevel level, ServerPlayer actor, BlockPos at) {
        Vec3 eye = actor.getEyePosition(), center = Vec3.atCenterOf(at), direction = eye.subtract(center);
        if (seesBlock(level,actor,at,eye,center)) return true;
        // Try the faces turned toward the player too, for legitimate partial exposure.
        // The samples remain inside the target's own cube; an intervening wall wins.
        double x = Math.max(-.27,Math.min(.27,direction.x)), y = Math.max(-.27,Math.min(.27,direction.y));
        double z = Math.max(-.27,Math.min(.27,direction.z));
        return Math.abs(direction.x) > .5 && seesBlock(level,actor,at,eye,center.add(Math.copySign(.43,direction.x),y,z))
            || Math.abs(direction.y) > .5 && seesBlock(level,actor,at,eye,center.add(x,Math.copySign(.43,direction.y),z))
            || Math.abs(direction.z) > .5 && seesBlock(level,actor,at,eye,center.add(x,y,Math.copySign(.43,direction.z)));
    }

    private static boolean seesBlock(ServerLevel level, ServerPlayer actor, BlockPos at, Vec3 from, Vec3 to) {
        if (!loadedRay(level,from,to)) return false;
        var hit = level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
        return hit.getType() == HitResult.Type.MISS || hit.getBlockPos().equals(at);
    }

    private static Vec3 sourceCenter(ServerPlayer actor) {
        return actor.getBoundingBox().getCenter();
    }

    private static boolean stillCasting(ServerPlayer actor, Cast cast) {
        return extracting(cast) && CASTS.get(actor.getUUID()) == cast && valid(actor,cast);
    }

    private static boolean advanceDrop(ServerPlayer actor, Cast cast) {
        DropCharge pending = cast.pending;
        if (pending != null && !sameDrop(actor,cast,pending)) {
            resetDrop(cast);
            pending = null;
        }
        if (pending == null) pending = selectDrop(actor,cast);
        // A collection pulse chooses/reserves a real drop, then native motion advances
        // every tick. No quantized waypoint or provisional mass counter can stall it.
        return pending != null;
    }

    private static void advanceFlight(ServerPlayer actor, Cast cast, long now) {
        var pending = cast.pending;
        if (pending == null || pending.lastMotion == now) return;
        pending.lastMotion = now;
        if (!sameDrop(actor,cast,pending)) {
            resetDrop(cast);
            return;
        }
        if (now-pending.started > MAX_ITEM_FLIGHT_TICKS) {
            cast.deniedDrop = pending.drop.getUUID();
            cast.denyUntil = now + 16;
            resetDrop(cast);
            return;
        }
        var drop = pending.drop;
        Vec3 orb = MagnetoGatherFx.collectPoint(actor,1,toOrb(cast));
        Vec3 center = drop.getBoundingBox().getCenter();
        if (center.distanceToSqr(orb) <= ORB_CONTACT_SQR) {
            arrive(actor,cast,pending,orb);
            return;
        }
        double phase = Math.max(0,Math.min(1,(now-pending.started+1)/(double)pending.travelTicks));
        double t = phase * phase * (3-2*phase);
        Vec3 origin = pending.origin.add(0,center.y-drop.getY(),0);
        Vec3 flightPoint = origin.lerp(orb,t);
        Vec3 arched = flightPoint.add(0,.56*Math.sin(Math.PI*t),0);
        if (!moveItem(cast.world,pending,center,arched) &&
                !moveItem(cast.world,pending,center,flightPoint)) {
            resetDrop(cast);
            return;
        }
    }

    private static boolean moveItem(ServerLevel world, DropCharge pending, Vec3 center, Vec3 destination) {
        var drop = pending.drop;
        Vec3 offset = destination.subtract(center);
        double distance = offset.length();
        if (!Double.isFinite(distance)) return false;
        if (distance < .002) {
            if (drop.getDeltaMovement().lengthSqr() > .000004) {
                drop.setDeltaMovement(Vec3.ZERO);
                drop.hasImpulse = true;
            }
            return true;
        }
        Vec3 delta = distance > pending.maxStep ? offset.scale(pending.maxStep/distance) : offset;
        Vec3 position = drop.position().add(delta);
        var pos = BlockPos.containing(position);
        AABB swept = drop.getBoundingBox().expandTowards(delta).deflate(.018);
        if (!world.hasChunkAt(pos) || !loadedBox(world,swept.inflate(1.0)) || !world.getWorldBorder().isWithinBounds(swept)
                || !clear(world,drop,center,center.add(delta))
                || world.getBlockCollisions(drop,swept).iterator().hasNext()
                || world.getFluidState(pos).is(FluidTags.LAVA) || world.getBlockState(pos).is(BlockTags.FIRE)) return false;
        // Do not teleport between collection pulses. Both server and client move the real
        // ItemEntity using its native velocity, after the server checks each swept step.
        if (delta.y > .02) drop.setOnGround(false);
        drop.setDeltaMovement(delta);
        drop.hasImpulse = true;
        pending.lastPosition = drop.position();
        return true;
    }

    private static void arrive(ServerPlayer actor, Cast cast, DropCharge pending, Vec3 orb) {
        var drop = pending.drop;
        // One last native protection/ownership check at the palm, including changes
        // that occurred during flight. Forge listeners can move or remove the entity.
        if (ForgeEventFactory.onItemPickup(drop,actor) < 0) {
            cast.deniedDrop = drop.getUUID();
            cast.denyUntil = cast.world.getGameTime()+24;
            resetDrop(cast);
            return;
        }
        if (!stillCasting(actor,cast) || cast.pending != pending || !sameDrop(actor,cast,pending)
                || drop.getBoundingBox().getCenter().distanceToSqr(MagnetoGatherFx.collectPoint(actor,1,toOrb(cast))) > ORB_CONTACT_SQR) {
            resetDrop(cast);
            return;
        }
        var paid = pending.snapshot.copyWithCount(1);
        var rest = pending.snapshot.copy();
        rest.shrink(1);
        if (rest.isEmpty()) {
            drop.getPersistentData().remove(ITEM_FLIGHT);
            drop.discard();
        } else {
            drop.setItem(rest);
        }
        resetDrop(cast);
        int credited=creditPaid(actor,cast,pending.value);
        MagnetoGatherFx.arriveItem(cast.world,actor,orb,paid,toOrb(cast),pending.sourceCenter,paidAirWeight(actor,cast,credited));
    }

    private static DropCharge selectDrop(ServerPlayer actor, Cast cast) {
        AABB area = actor.getBoundingBox().inflate(cast.sourceRange);
        var drops = new ArrayList<ItemEntity>(MAX_DROP_CANDIDATES);
        cast.world.getEntities(ITEMS, area, drop -> usableDrop(actor, cast, drop)
            && MagnetoMetal.isMetal(drop.getItem()), drops, MAX_DROP_CANDIDATES);
        drops.sort(Comparator.comparingDouble((ItemEntity e) -> e.distanceToSqr(actor)).thenComparingInt(Entity::getId));
        long now = cast.world.getGameTime();
        for (var drop : drops) {
            if (DROP_LOCKS.containsKey(drop.getUUID()) || now < cast.denyUntil && drop.getUUID().equals(cast.deniedDrop)) continue;
            int value = itemPoints(drop.getItem());
            if (value <= 0 || value > space(actor,cast) || !ownsDrop(actor, drop)
                    || !clear(cast.world, actor, actor.getEyePosition(), drop.getBoundingBox().getCenter())) continue;
            var pending = new DropCharge(actor,drop,value,now,cast);
            // A claim must allow extraction at the original drop too, before it can move
            // to a differently protected area around the caster.
            if (ForgeEventFactory.onItemPickup(drop, actor) < 0) {
                cast.deniedDrop = drop.getUUID();
                cast.denyUntil = now + 24;
                continue;
            }
            if (!stillCasting(actor,cast)) return null;
            if (DROP_LOCKS.containsKey(drop.getUUID()) || !usableDrop(actor,cast,drop)
                    || !ItemStack.matches(pending.snapshot,drop.getItem()) || !ownsDrop(actor,drop)
                    || !clear(cast.world,actor,actor.getEyePosition(),drop.getBoundingBox().getCenter())) continue;
            DROP_LOCKS.put(drop.getUUID(), cast);
            cast.pending = pending;
            holdItem(actor,pending);
            return pending;
        }
        return null;
    }

    private static boolean sameDrop(ServerPlayer actor, Cast cast, DropCharge pending) {
        var drop = pending.drop;
        return DROP_LOCKS.get(drop.getUUID()) == cast && usableDrop(actor, cast, drop)
            && drop.position().distanceToSqr(pending.lastPosition) <= EXTERNAL_SHIFT_SQR
            && pending.value <= space(actor,cast) && ItemStack.matches(pending.snapshot, drop.getItem())
            && magneticOwner(actor,drop) && ownsTarget(actor,drop)
            && clear(cast.world, actor, actor.getEyePosition(), drop.getBoundingBox().getCenter());
    }

    private static boolean usableDrop(ServerPlayer actor, Cast cast, ItemEntity drop) {
        return !drop.isRemoved() && drop.level() == cast.world
            && inDropRange(actor,drop)
            && cast.world.hasChunkAt(drop.blockPosition()) && cast.world.getWorldBorder().isWithinBounds(drop.blockPosition());
    }

    private static boolean inDropRange(ServerPlayer actor,ItemEntity drop) {
        Vec3 center=sourceCenter(actor), source=drop.getBoundingBox().getCenter();
        return MagneticGatherRange.contains(liveSourceRange(actor),center.x,center.y,center.z,source.x,source.y,source.z);
    }

    private static void resetDrop(Cast cast) {
        DropCharge pending = cast.pending;
        if (pending != null) {
            DROP_LOCKS.remove(pending.drop.getUUID(),cast);
            cast.pending = null;
            var drop = pending.drop;
            if (!drop.isRemoved()) restoreItem(drop, drop.position().distanceToSqr(pending.lastPosition) <= EXTERNAL_SHIFT_SQR);
        }
    }

    private static boolean ownsDrop(ServerPlayer actor, ItemEntity drop) {
        if (drop.getPersistentData().contains(ITEM_FLIGHT)) return false;
        var data = itemData(drop);
        UUID id = actor.getUUID();
        if (data.hasUUID("Owner") && !id.equals(data.getUUID("Owner"))) return false;
        int delay = data.getShort("PickupDelay");
        if (delay == Short.MAX_VALUE) return false;
        return delay <= 0 || data.hasUUID("Thrower") && id.equals(data.getUUID("Thrower"));
    }

    private static boolean ownsTarget(ServerPlayer actor, ItemEntity drop) {
        var data = itemData(drop);
        return !data.hasUUID("Owner") || data.getUUID("Owner").equals(actor.getUUID());
    }

    private static CompoundTag itemData(ItemEntity drop) {
        // ItemEntity.getOwner() resolves the thrower, not the possibly offline pickup target.
        var data = new CompoundTag();
        drop.addAdditionalSaveData(data);
        return data;
    }

    private static boolean magneticOwner(ServerPlayer actor, ItemEntity drop) {
        var flight = drop.getPersistentData().getCompound(ITEM_FLIGHT);
        return flight.hasUUID("caster") && flight.getUUID("caster").equals(actor.getUUID());
    }

    private static void holdItem(ServerPlayer actor, DropCharge pending) {
        var drop = pending.drop;
        var state = new CompoundTag();
        state.putUUID("caster",actor.getUUID());
        state.putString("world",actor.level().dimension().location().toString());
        state.putDouble("x",pending.origin.x);
        state.putDouble("y",pending.origin.y);
        state.putDouble("z",pending.origin.z);
        Vec3 velocity = drop.getDeltaMovement();
        state.putDouble("vx",velocity.x);
        state.putDouble("vy",velocity.y);
        state.putDouble("vz",velocity.z);
        state.putShort("delay",itemData(drop).getShort("PickupDelay"));
        state.putBoolean("gravityOff",drop.isNoGravity());
        // Recover a normally saved item if its chunk unloads mid-flight or the game
        // stops unexpectedly. This does not create a second entity or reserve real mass.
        drop.getPersistentData().put(ITEM_FLIGHT,state);
        drop.setNeverPickUp();
        drop.setNoGravity(true);
        drop.setDeltaMovement(Vec3.ZERO);
        drop.hasImpulse = drop.hurtMarked = true;
    }

    private static void restoreItem(ItemEntity drop, boolean returnToOrigin) {
        var data = drop.getPersistentData();
        if (!data.contains(ITEM_FLIGHT)) return;
        var state = data.getCompound(ITEM_FLIGHT);
        data.remove(ITEM_FLIGHT);
        if (!(drop.level() instanceof ServerLevel world) || !state.hasUUID("caster")) return;
        drop.setNoGravity(state.getBoolean("gravityOff"));
        // Do not override a different pickup delay an external mod applied during flight.
        if (itemData(drop).getShort("PickupDelay") == Short.MAX_VALUE)
            drop.setPickUpDelay(state.getShort("delay"));
        Vec3 origin = new Vec3(state.getDouble("x"),state.getDouble("y"),state.getDouble("z"));
        boolean home = returnToOrigin && world.dimension().location().toString().equals(state.getString("world"))
            && safeReturn(world,drop,origin);
        if (home) drop.setPos(origin.x,origin.y,origin.z);
        Vec3 velocity = home ? new Vec3(state.getDouble("vx"),state.getDouble("vy"),state.getDouble("vz")) : Vec3.ZERO;
        drop.setDeltaMovement(Double.isFinite(velocity.lengthSqr()) ? velocity : Vec3.ZERO);
        drop.hasImpulse = drop.hurtMarked = true;
    }

    private static boolean safeReturn(ServerLevel world,ItemEntity drop,Vec3 origin) {
        if (!Double.isFinite(origin.lengthSqr())) return false;
        var pos = BlockPos.containing(origin);
        var box = drop.getBoundingBox().move(origin.subtract(drop.position())).deflate(.018);
        return world.hasChunkAt(pos) && loadedBox(world,box.inflate(1.0)) && world.getWorldBorder().isWithinBounds(box)
            && !world.getFluidState(pos).is(FluidTags.LAVA)
            && !world.getBlockCollisions(drop,box).iterator().hasNext();
    }

    private static int itemPoints(ItemStack stack) {
        if (!MagnetoMetal.isMetal(stack)) return 0;
        var key = ForgeRegistries.ITEMS.getKey(stack.getItem());
        String id = key == null ? "" : key.getPath();
        if (id.contains("nugget")) return 3;
        if (id.endsWith("_block") || id.startsWith("block_of_")) return 72;
        if (id.startsWith("raw_") || id.endsWith("_ore")) return 8;
        if (stack.isDamageableItem()) return 16;
        return 12;
    }

    private static boolean toOrb(Cast cast) {
        return cast.form == MagnetoGatherOrbSync.Form.ORB_GATHERING;
    }
    private static boolean extracting(Cast cast) {
        return toOrb(cast) || cast.form == MagnetoGatherOrbSync.Form.GATHERING || cast.form == MagnetoGatherOrbSync.Form.BANK_WITH_ORB;
    }
    /** Exact, server-owned channel state; no attribute, player data or timer outlives this form. */
    public static boolean bankingMovementLocked(ServerPlayer actor) {
        if (actor == null) return false;
        Cast cast = CASTS.get(actor.getUUID());
        return cast != null && !(cast.mass==0 && MagnetoBlockControl.selecting(actor)) && (cast.form == MagnetoGatherOrbSync.Form.GATHERING
                || cast.form == MagnetoGatherOrbSync.Form.BANK_WITH_ORB)
            && valid(actor,cast) && MagnetoPreview.gatherAvailable(actor);
    }

    private static MagnetoGatherOrbSync.Form bankForm(Cast cast) {
        return cast.mass > 0 ? MagnetoGatherOrbSync.Form.BANK_WITH_ORB : MagnetoGatherOrbSync.Form.GATHERING;
    }
    private static int space(ServerPlayer actor,Cast cast) {
        return cast.capacity - (toOrb(cast) ? cast.mass : MagneticReserve.balance(actor,cast.capacity));
    }
    private static int creditPaid(ServerPlayer actor,Cast cast,int paid) {
        if (paid <= 0) return 0;
        if (toOrb(cast)) {
            boolean first = cast.mass == 0;
            int credited=Math.min(cast.capacity-cast.mass,paid);
            cast.mass += credited;
            if (first && cast.mass > 0) MagnetoGatherFx.formFromBank(actor);
            return credited;
        } else return MagneticReserve.credit(actor,cast.capacity,paid);
    }
    private static void injectReserve(ServerPlayer actor,Cast cast) {
        int free = space(actor,cast) - (cast.pending == null ? 0 : cast.pending.value);
        int max = Math.min(cast.capacity == ADVANCED_CAPACITY ? 2 : 1,free);
        if (max <= 0) return;
        int paid = MagneticReserve.withdrawUpTo(actor,cast.capacity,max);
        if (paid == 0) return;
        creditPaid(actor,cast,paid);
        MagnetoGatherFx.injectBank(actor,paid);
        MagnetoGatherFx.bankFeed(actor,paid);
    }

    /** Ending extraction leaves the saved bank untouched. It never creates or fires a shape. */
    public static boolean release(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        if (cast == null) return false;
        boolean ok = valid(actor,cast);
        if (!ok || (extracting(cast) && cast.mass == 0)) cancel(actor);
        else if (extracting(cast)) {
            cast.form = MagnetoGatherOrbSync.Form.HELD;
            cast.orbLeaseUntil = Long.MIN_VALUE;
            resetDrop(cast);
            display(actor,cast);
        }
        return ok;
    }

    /** A verified held Attack selects the destination of future pulses. Edges never themselves pay or fire. */
    public static boolean setOrbGathering(ServerPlayer actor,boolean down) {
        Cast cast = CASTS.get(actor.getUUID());
        if (cast == null || !extracting(cast)) return false;
        if (down) {
            if (!valid(actor,cast) || remainingCooldown(actor) != 0 || MagnetoPreview.isInterceptHeld(actor)
                    || !MagnetoPreview.gatherAvailable(actor)) return false;
            cast.orbLeaseUntil = cast.world.getGameTime()+12;
            if (toOrb(cast)) return true;
            // A bank interrupt or external displacement before this edge never counts as orb movement.
            cast.lastFeet = actor.position();
            cast.form = MagnetoGatherOrbSync.Form.ORB_GATHERING;
        } else {
            if (!toOrb(cast)) return false;
            if (movementEndedGather(actor,cast,cast.world.getGameTime())) return release(actor);
            cast.orbLeaseUntil = Long.MIN_VALUE;
            cast.form = bankForm(cast);
            MagnetoBankMotion.brace(actor);
        }
        // Changing destinations doesn't restart the pulse clock or grant extra movement time.
        resetDrop(cast);
        display(actor,cast);
        return true;
    }

    private static void display(ServerPlayer actor,Cast cast) {
        MagnetoGatherFx.orb(actor,cast.mass,cast.capacity,cast.form);
    }

    static boolean retained(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast != null && cast.mass > 0 && !extracting(cast) && valid(actor,cast);
    }

    /** Only an existing positive charge may be shaped. No action creates or credits material. */
    private static Cast actionable(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast != null && !extracting(cast) && !cast.committingVolley && cast.mass > 0
            && valid(actor,cast) && remainingCooldown(actor) == 0
            && !MagnetoPreview.isInterceptHeld(actor) && MagnetoPreview.gatherAvailable(actor) ? cast : null;
    }

    public static boolean useShield(ServerPlayer actor) {
        Cast cast = actionable(actor);
        if (cast == null || cast.form != MagnetoGatherOrbSync.Form.HELD) return false;
        cast.form = MagnetoGatherOrbSync.Form.SHIELD;
        resetDrop(cast);
        display(actor,cast);
        MagnetoGatherShield.transform(actor,true);
        return true;
    }

    /** Distinct, expected-form commands: replaying a fold can never become a shot. */
    public static boolean attackHeld(ServerPlayer actor,boolean expectedShield) {
        Cast cast = actionable(actor);
        if (cast == null || cast.form != (expectedShield ? MagnetoGatherOrbSync.Form.SHIELD : MagnetoGatherOrbSync.Form.HELD)
                || (!expectedShield && actor.isShiftKeyDown())) return false;
        if (expectedShield) {
            cast.form = MagnetoGatherOrbSync.Form.HELD;
            display(actor,cast);
            MagnetoGatherShield.transform(actor,false);
            return true;
        }
        BallFlight ball = prepareBall(actor,cast.mass,cast.capacity);
        if (ball == null || !CASTS.remove(actor.getUUID(),cast)) return false;
        // Commit before publishing or playing sounds; external event listeners may be reentrant.
        finish(actor,cast,true);
        removeBall(actor.getUUID());
        BALLS.put(ball.caster,ball);
        MagnetoGatherFx.launch(ball.world,actor,ball.id,ball.origin,ball.mass,ball.capacity);
        return true;
    }

    /** Count derives only from this shape's already-paid mass, never from the personal reserve or level. */
    public static int spikeCount(int mass) {
        return mass <= 0 ? 0 : 1 + Math.min(4,(mass-1)/120);
    }

    /** Independent, expected-form crouch actions. A duplicate cannot revert the shape or fire it. */
    public static boolean toggleSpikes(ServerPlayer actor,boolean expectedSpikes) {
        Cast cast = actionable(actor);
        if (cast == null || !actor.isShiftKeyDown()
                || cast.form != (expectedSpikes ? MagnetoGatherOrbSync.Form.SPIKES : MagnetoGatherOrbSync.Form.HELD)) return false;
        cast.form = expectedSpikes ? MagnetoGatherOrbSync.Form.HELD : MagnetoGatherOrbSync.Form.SPIKES;
        display(actor,cast);
        if (!expectedSpikes) MagnetoSpikeAudio.form(actor,spikeCount(cast.mass));
        return true;
    }

    /** Release crouch, then use a new ordinary attack: commit the existing shape exactly once. */
    public static boolean fireSpikes(ServerPlayer actor) {
        Cast cast = actionable(actor);
        if (cast == null || actor.isShiftKeyDown() || cast.form != MagnetoGatherOrbSync.Form.SPIKES) return false;
        // Publishing creates a volley only after all checks succeed; block any reentrant shape input.
        cast.committingVolley = true;
        try {
            if (!MagnetoSpikeVolley.launch(actor,cast.mass,cast.capacity)) return false;
            if (CASTS.remove(actor.getUUID(),cast)) finish(actor,cast,true);
            return true;
        } finally {
            cast.committingVolley = false;
        }
    }

    public static int shieldMass(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast != null && cast.form == MagnetoGatherOrbSync.Form.SHIELD && actionable(actor) == cast ? cast.mass : 0;
    }

    /** A guarded hit spends from the one real pool. No terrain debits or cooldown on break. */
    public static boolean spendShield(ServerPlayer actor,int amount) {
        Cast cast = actionable(actor);
        if (cast == null || cast.form != MagnetoGatherOrbSync.Form.SHIELD || amount <= 0) return false;
        cast.mass -= Math.min(cast.mass,amount);
        if (cast.mass == 0) cancel(actor);
        else display(actor,cast);
        return true;
    }

    public static void cancel(ServerPlayer actor) {
        Cast cast = CASTS.remove(actor.getUUID());
        if (cast != null) finish(actor, cast, false);
    }

    private static void finish(ServerPlayer actor, Cast cast, boolean fired) {
        resetDrop(cast);
        if (fired)
            actor.getPersistentData().putLong(READY, actor.server.overworld().getGameTime() + MagnetoProgression.cooldownTicks(actor,COOLDOWN));
        MagnetoGatherFx.clear(actor);
    }

    private record BurstContact(Entity body, Vec3 point) {}

    private record BallTrace(Vec3 point, Entity body, BlockHitResult wall) {
        boolean contact() { return body != null || wall != null; }
    }

    private static BallFlight prepareBall(ServerPlayer actor, int mass, int capacity) {
        // Release and vanilla movement/rotation share a server queue. This camera
        // probe sets direction, not a locked victim: the actual orb has to get there.
        ServerLevel world = actor.serverLevel();
        Vec3 eye = actor.getEyePosition(), look = actor.getLookAngle().normalize();
        if (!finite(eye) || !finite(look) || look.lengthSqr() < .99 || !safePoint(world, eye)) return null;
        double range = 12 + 7.0 * Math.min(CAPACITY,mass)/CAPACITY;
        Vec3 far = loadedEnd(world, eye, look, range);
        Vec3 aim = traceBall(world, actor, eye, far).point();
        Vec3 hand = MagnetoGatherFx.palm(actor, 1);
        if (!finite(hand)) return null;
        Vec3 toHand = hand.subtract(eye);
        double arm = toHand.length();
        if (arm > 1.0e-4) {
            Vec3 armDir = toHand.scale(1.0/arm);
            Vec3 near = loadedEnd(world, eye, armDir, arm);
            var muzzleWall = world.clip(new ClipContext(eye, near,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
            // Never spawn beyond a wall just because the visual palm is offset from the eye.
            hand = muzzleWall.getType() == HitResult.Type.BLOCK
                ? eye.add(armDir.scale(Math.max(0,eye.distanceTo(muzzleWall.getLocation()) - .025))) : near;
        }
        var direction = aim.subtract(hand).normalize();
        if (direction.lengthSqr() < .99) direction = look;
        Vec3 offset = hand.subtract(eye);
        double along = offset.dot(direction);
        // Limit the palm-corrected ray to the original eye-centered range.
        double reach = Math.sqrt(Math.max(0, range*range - offset.lengthSqr() + along*along)) - along;
        if (reach <= 1.0e-4 || !safePoint(world, hand)) return null;
        if (shotSerial == Integer.MAX_VALUE) shotSerial = 0;
        return new BallFlight(actor, ++shotSerial, mass, capacity, hand, direction, reach);
    }

    private static BallTrace traceBall(ServerLevel world, ServerPlayer actor, Vec3 from, Vec3 to) {
        var wall = world.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, actor));
        boolean block = wall.getType() == HitResult.Type.BLOCK;
        var body = firstBody(world, actor, from, wall.getLocation(), block);
        return body == null ? new BallTrace(wall.getLocation(), null, block ? wall : null)
            : new BallTrace(body.point(), body.body(), null);
    }

    private static void advanceBall(BallFlight ball, ServerPlayer actor) {
        long clock = ball.world.getGameTime();
        if (clock <= ball.lastTick) return;
        ball.lastTick = clock;
        ball.age++;
        Vec3 previous = ball.position;
        double step = Math.min(ball.speed, ball.remaining);
        Vec3 next = loadedEnd(ball.world, previous, ball.direction, step);
        double traveled = previous.distanceTo(next);
        BallTrace trace = traceBall(ball.world, actor, previous, next);
        ball.position = trace.point();
        ball.remaining -= traveled;
        boolean done = trace.contact() || ball.age >= MAX_BALL_TICKS || ball.remaining < 1.0e-5
            || traveled < step - 1.0e-5;
        if (!done) {
            MagnetoGatherFx.flightStep(ball.world, ball.entityId, ball.caster, ball.id, previous,
                ball.position, ball.mass, ball.capacity);
            return;
        }
        // Remove before dispatching native damage hooks; their callbacks can be reentrant.
        if (!BALLS.remove(ball.caster, ball)) return;
        boolean applied = trace.body() != null && hitBody(actor, ball, trace.body());
        if ((applied || trace.wall() != null) && validFlightActor(actor,ball)) MagnetoProgression.recordGatherHit(actor);
        MagnetoGatherFx.impact(ball.world, ball.entityId, ball.caster, ball.id, previous, ball.position,
            ball.direction, ball.mass, ball.capacity, trace.contact(), applied, MagnetoImpactSurface.sample(ball.world,trace.wall()));
    }

    private static boolean orbTarget(ServerPlayer actor, LivingEntity victim) {
        if (victim == actor || !victim.isAlive() || victim.isSpectator() || victim.isInvulnerable()
                || actor.isAlliedTo(victim) || victim.isAlliedTo(actor) || MagnetoThrall.alliedTo(actor,victim)) return false;
        if (victim instanceof Player player)
            return !player.isCreative() && actor.server.isPvpAllowed() && actor.canHarmPlayer(player) && player.canHarmPlayer(actor);
        return victim instanceof Mob;
    }

    private static boolean hitBody(ServerPlayer actor, BallFlight ball, Entity body) {
        Entity target = body instanceof PartEntity<?> part ? part.getParent() : body;
        if (!(target instanceof LivingEntity victim) || !validFlightActor(actor, ball)
                || !orbTarget(actor, victim)
                || MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(actor, victim))
                || !validFlightActor(actor, ball) || !body.isAlive() || !victim.isAlive()
                || body.level() != ball.world || victim.level() != ball.world
                || !orbTarget(actor, victim)) return false;
        // Damage the actual part, but measure the parent for multipart creatures.
        // Vanilla hurt() alone may report success after Forge cancels health loss.
        float health = victim.getHealth(), absorption = victim.getAbsorptionAmount();
        float damage = 2.5f + 9f*Math.min(ball.mass,CAPACITY)/CAPACITY
            + 4f*Math.max(0,ball.mass-CAPACITY)/(ADVANCED_CAPACITY-CAPACITY);
        boolean hurt = body.hurt(actor.damageSources().thrown(actor, actor), damage)
            && (victim.getHealth() < health || victim.getAbsorptionAmount() < absorption);
        // The orb always deals its normal hit first: a lethal, blocked or canceled hit cannot recruit.
        if (hurt && victim.isAlive() && victim.level() == ball.world && validFlightActor(actor, ball))
            MagnetoThrall.tryConvert(actor, victim);
        return hurt;
    }

    private static boolean validFlightActor(ServerPlayer actor, BallFlight ball) {
        return actor != null && actor.getId() == ball.entityId && actor.serverLevel() == ball.world
            && actor.server.getPlayerList().getPlayer(ball.caster) == actor && MagnetoPreview.hasMagneticPower(actor);
    }

    private static void removeBall(UUID caster) {
        var ball = BALLS.remove(caster);
        if (ball != null)
            MagnetoGatherFx.cancelFlight(ball.world, ball.entityId, ball.caster, ball.id, ball.position, ball.mass, ball.capacity);
    }

    private static BurstContact firstBody(ServerLevel world, ServerPlayer actor, Vec3 eye, Vec3 stop,
                                          boolean solidStop) {
        double wallDistance = eye.distanceToSqr(stop);
        if (wallDistance < 1.0e-10) return null;
        double nearest = Double.POSITIVE_INFINITY;
        BurstContact result = null;
        var bodies = world.getEntities(actor, new AABB(eye, stop).inflate(1), e ->
            e.isAlive() && e.isPickable() && !e.isSpectator() && !(e instanceof ItemEntity)
            && (e.getRootVehicle() != actor.getRootVehicle() || e.canRiderInteract()));
        for (Entity body : bodies) {
            AABB box = body.getBoundingBox();
            Vec3 point = contact(box, eye, stop);
            if (point == null) {
                // Match normal per-entity crosshair padding, not ProjectileUtil's
                // fixed .30b expansion. Padded contact cannot hit around a solid edge.
                float padding = body.getPickRadius();
                if (!Float.isFinite(padding) || padding <= 0) continue;
                point = contact(box.inflate(Math.min(1, padding)), eye, stop);
                if (point == null) continue;
                var realEdge = new Vec3(Mth.clamp(point.x, box.minX, box.maxX),
                    Mth.clamp(point.y, box.minY, box.maxY), Mth.clamp(point.z, box.minZ, box.maxZ));
                Vec3 edgeDelta = realEdge.subtract(eye);
                double edgeLength = edgeDelta.length();
                if ((edgeLength > 1.0e-5 && loadedEnd(world, eye, edgeDelta.scale(1/edgeLength), edgeLength)
                        .distanceToSqr(realEdge) > 1.0e-10) || !clear(world, actor, eye, realEdge)) continue;
            }
            double distance = eye.distanceToSqr(point);
            if ((solidStop && distance >= wallDistance - 1.0e-8) || distance > nearest
                    || (distance == nearest && result != null && body.getId() >= result.body().getId())) continue;
            result = new BurstContact(body, point);
            nearest = distance;
        }
        // Keep the first visible body as the impact even when it is a harmless bystander.
        return result;
    }

    private static Vec3 contact(AABB box, Vec3 start, Vec3 end) {
        return box.contains(start) ? start : box.clip(start, end).orElse(null);
    }

    static boolean hostileMob(ServerPlayer actor, Mob mob) {
        return mob.isAlive() && !mob.isSpectator()
            && (mob instanceof Enemy || mob.getType().getCategory() == MobCategory.MONSTER || mob.getTarget() == actor)
            && !mob.isInvulnerable() && !actor.isAlliedTo(mob) && !mob.isAlliedTo(actor)
            && !(mob instanceof OwnableEntity owned && owned.getOwnerUUID() != null);
    }

    private static boolean finite(Vec3 point) {
        return Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    private static boolean safePoint(ServerLevel level, Vec3 point) {
        return safeCell(level, BlockPos.containing(point));
    }

    private static boolean safeCell(ServerLevel level, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos);
    }

    static Vec3 loadedEnd(ServerLevel level, Vec3 from, Vec3 direction, double range) {
        if (range <= 0 || !finite(direction) || !safePoint(level, from)) return from;
        Vec3 desired = from.add(direction.scale(range));
        // Walk every touched voxel rather than sampling; even a diagonal grazing
        // an unloaded chunk must not make the collision trace load that chunk.
        BlockPos unsafe = BlockGetter.traverseBlocks(from, desired, level,
            (world, cell) -> safeCell(world, cell) ? null : cell.immutable(), world -> null);
        if (unsafe == null) return desired;
        var edge = new AABB(unsafe).inflate(1.0e-7).clip(from, desired);
        return edge.isEmpty() ? from : from.add(direction.scale(Math.max(0,from.distanceTo(edge.get()) - 1.0e-4)));
    }

    private static boolean loadedRay(ServerLevel level,Vec3 from,Vec3 to) {
        if (!finite(from) || !finite(to) || !safePoint(level,from) || !safePoint(level,to)) return false;
        // Loaded endpoints alone are not enough: a diagonal segment can graze
        // an unloaded intervening chunk. Avoid invoking world.clip in that case.
        return from.distanceToSqr(to)<.000001 || BlockGetter.traverseBlocks(from,to,level,
            (world,cell) -> safeCell(world,cell) ? null : cell.immutable(),world -> null)==null;
    }

    private static boolean loadedBox(ServerLevel world,AABB box) {
        // Collision checks may touch the adjacent chunk even with the drop's
        // center safely loaded. Reject such movement/return without loading it.
        for (int x=Mth.floor(box.minX)>>4;x<=Mth.floor(box.maxX)>>4;x++)
            for (int z=Mth.floor(box.minZ)>>4;z<=Mth.floor(box.maxZ)>>4;z++)
                if (world.getChunkSource().getChunkNow(x,z)==null) return false;
        return true;
    }

    private static boolean clear(ServerLevel level, Entity actor, Vec3 from, Vec3 to) {
        if (!loadedRay(level,from,to)) return false;
        if (from.distanceToSqr(to) < .000001) return true;
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor))
            .getType() == HitResult.Type.MISS;
    }

    private static boolean usable(ServerPlayer actor) {
        return MagnetoPreview.hasMagneticPower(actor) && !actor.isSleeping()
            && actor.containerMenu == actor.inventoryMenu
            && actor.server.getPlayerList().getPlayer(actor.getUUID()) == actor;
    }
    private static boolean valid(ServerPlayer actor, Cast cast) {
        return actor.getId() == cast.ownerId && actor.serverLevel() == cast.world && usable(actor);
    }

    /** Capacity snapshot paired with heldMass; zero when there is no usable shape. */
    public static MagnetoGatherOrbSync.Form currentForm(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast == null || !valid(actor,cast) ? MagnetoGatherOrbSync.Form.CLEAR : cast.form;
    }

    public static int activeCapacity(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast == null || !valid(actor,cast) ? 0 : cast.capacity;
    }

    public static int heldMass(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast == null || !valid(actor, cast) ? 0 : cast.mass;
    }

    public static boolean active(ServerPlayer actor) {
        Cast cast = CASTS.get(actor.getUUID());
        return cast != null && valid(actor, cast);
    }

    public static int remainingCooldown(ServerPlayer actor) {
        return (int)Math.max(0L,Math.min(COOLDOWN,
            actor.getPersistentData().getLong(READY) - actor.server.overworld().getGameTime()));
    }

    @SubscribeEvent public static void recoverItem(EntityJoinLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof ItemEntity drop
                && drop.getPersistentData().contains(ITEM_FLIGHT)) restoreItem(drop,true);
    }

    @SubscribeEvent public static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) { cancel(actor); removeBall(actor.getUUID()); }
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) { cancel(actor); removeBall(actor.getUUID()); }
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer actor) { cancel(actor); removeBall(actor.getUUID()); }
    }
    @SubscribeEvent public static void watchdog(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (!BALLS.isEmpty()) {
            // Snapshot for reentrant Forge attack callbacks (death/world change may cancel a flight).
            for (var ball : List.copyOf(BALLS.values())) {
                if (ball.world.getServer() != event.getServer() || BALLS.get(ball.caster) != ball) continue;
                var owner = event.getServer().getPlayerList().getPlayer(ball.caster);
                if (validFlightActor(owner, ball)) advanceBall(ball, owner); else removeBall(ball.caster);
            }
        }
        if (CASTS.isEmpty()) return;
        var it = CASTS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Cast cast = entry.getValue();
            if (cast.world.getServer() != event.getServer()) continue;
            var player = event.getServer().getPlayerList().getPlayer(entry.getKey());
            long now = cast.world.getGameTime();
            long silent = now-cast.lastHoldTick;
            if (player != null && valid(player,cast) && MagnetoPreview.gatherAvailable(player)) {
                if (!extracting(cast)) {
                    // No scanning or item movement while the player holds an already gathered shape.
                    display(player,cast);
                    continue;
                }
                if (silent > STALE_CAST_TICKS && cast.mass > 0) {
                    // A lost native release edge can stop collection, but cannot destroy a paid shape.
                    release(player);
                    continue;
                }
                if (silent <= STALE_CAST_TICKS) {
                    // Already-credited mass remains available during a brief server-pipeline gap.
                    // A loose item must not keep its last pushed velocity during that gap.
                    if (silent > STALE_ITEM_TICKS) resetDrop(cast);
                    continue;
                }
            }
            it.remove();
            if (player != null) finish(player, cast, false); else resetDrop(cast);
        }
    }
    @SubscribeEvent public static void stopping(ServerStoppingEvent event) {
        BALLS.values().removeIf(ball -> ball.world.getServer() == event.getServer());
        CASTS.values().removeIf(cast -> {
            if (cast.world.getServer() != event.getServer()) return false;
            resetDrop(cast);
            return true;
        });
    }
}
