package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Real, single-owner blocks. Display/physics handles may disappear; they never own the material. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagnetoBlockEscrow {
    private MagnetoBlockEscrow() {}
    public enum Shape { CUBE, SPHERE }
    public record Piece(UUID id, BlockPos origin, BlockState state, int remaining, int capacity) {}
    /** Current token is returned only for an accepted, nonterminal hit. Never reuse the prior token for wear. */
    public record ImpactResult(boolean applied, boolean shattered, Piece piece) {}
    private static final ImpactResult REJECTED = new ImpactResult(false,false,null);
    private static final ImpactResult SHATTERED = new ImpactResult(true,true,null);
    private record Pick(MagneticBlockMass.Reserve reserve, boolean natural) {}
    private static final TagKey<Block> IMMOVABLE = TagKey.create(Registries.BLOCK, XGeneration.id("magneto/immovable"));
    private static final int LOW_MASS = 60, MAX_PENDING = 8192, MAX_OWNER = 4*7*7*7;
    private static final String KEY = "xgeneration_magneto_block_escrow";
    private static final ThreadLocal<Boolean> BUSY = ThreadLocal.withInitial(() -> false);
    private static final class Entry {
        final UUID owner;
        Piece piece; // Only applyImpact may advance the immutable token; recovery always reads this version.
        final boolean natural;
        boolean held;
        BlockPos thrownAt; // Non-null after launch, including recovery after a restart.
        Entry(UUID owner, Piece piece, boolean natural, boolean held) {
            this.owner=owner; this.piece=piece; this.natural=natural; this.held=held;
        }
    }
    private static final class Journal extends SavedData {
        final LinkedHashMap<UUID,Entry> byId = new LinkedHashMap<>();
        final Set<Long> origins = new HashSet<>();
        // Preserve entries from missing/changed mod registries instead of returning AIR or dropping their escrow.
        final ListTag unavailable = new ListTag();
        int retryCursor;
        void add(Entry e) { byId.put(e.piece.id(),e); origins.add(e.piece.origin().asLong()); setDirty(); }
        void done(Entry e) { byId.remove(e.piece.id()); origins.remove(e.piece.origin().asLong()); setDirty(); }
        long forOwner(UUID owner) { return byId.values().stream().filter(e->e.owner.equals(owner)).count(); }
        static Journal read(CompoundTag tag) {
            var j = new Journal();
            for (Tag raw : tag.getList("pieces",Tag.TAG_COMPOUND)) {
                CompoundTag t=(CompoundTag)raw;
                try {
                    var pos=BlockPos.of(t.getLong("origin"));
                    var s=NbtUtils.readBlockState(BuiltInRegistries.BLOCK.asLookup(),t.getCompound("state"));
                    var p=new Piece(t.getUUID("id"),pos,s,t.getInt("left"),t.getInt("cap"));
                    if (s.isAir() || p.remaining() < 1 || p.capacity() < p.remaining()
                            || j.origins.contains(pos.asLong()) || j.byId.containsKey(p.id())) {
                        j.unavailable.add(t.copy()); continue;
                    }
                    var entry=new Entry(t.getUUID("owner"),p,t.getBoolean("natural"),false);
                    if(t.contains("thrownAt",Tag.TAG_LONG))entry.thrownAt=BlockPos.of(t.getLong("thrownAt"));
                    j.add(entry);
                } catch (RuntimeException ex) { j.unavailable.add(t.copy()); }
            }
            return j;
        }
        @Override public CompoundTag save(CompoundTag out) {
            var list = unavailable.copy();
            for (Entry e : byId.values()) {
                var t=new CompoundTag(); var p=e.piece;
                t.putUUID("id",p.id()); t.putUUID("owner",e.owner); t.putLong("origin",p.origin().asLong());
                t.put("state",NbtUtils.writeBlockState(p.state())); t.putInt("left",p.remaining());
                if(e.thrownAt!=null)t.putLong("thrownAt",e.thrownAt.asLong());
                t.putInt("cap",p.capacity()); t.putBoolean("natural",e.natural); list.add(t);
            }
            out.put("pieces",list); return out;
        }
    }
    private static Journal journal(ServerLevel l) {
        return l.getDataStorage().computeIfAbsent(Journal::read,Journal::new,KEY);
    }
    static boolean canUse(ServerPlayer p, ServerLevel l, BlockPos pos) {
        return p != null && p.serverLevel()==l && p.mayBuild() && !p.isSpectator()
                && l.isInWorldBounds(pos) && l.hasChunkAt(pos) && l.getWorldBorder().isWithinBounds(pos)
                && l.mayInteract(p,pos) && !p.blockActionRestricted(l,pos,p.gameMode.getGameModeForPlayer());
    }
    private static boolean safeShape(ServerLevel l, BlockPos pos, BlockState s) {
        if (s.isAir() || s.hasBlockEntity() || l.getBlockEntity(pos)!=null || !s.getFluidState().isEmpty()
                || s.is(IMMOVABLE) || s.is(Blocks.BEDROCK) || s.is(Blocks.REINFORCED_DEEPSLATE)
                || s.getBlock() instanceof GameMasterBlock || s.getBlock() instanceof BedBlock
                || s.getBlock() instanceof DoorBlock || s.getBlock() instanceof DoublePlantBlock
                || s.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) || s.hasProperty(BlockStateProperties.BED_PART)
                || s.hasProperty(BlockStateProperties.EXTENDED) || s.hasProperty(BlockStateProperties.PISTON_TYPE)
                || s.getProperties().stream().anyMatch(p -> p.getName().equals("part") || p.getName().equals("multiblock"))) return false;
        float hardness=s.getDestroySpeed(l,pos);
        return hardness >= 0 && Float.isFinite(hardness);
    }
    static boolean smash(ServerPlayer p,ServerLevel l,BlockPos pos,BlockState state,float hardness) {
        if(!canUse(p,l,pos) || l.getBlockState(pos)!=state || !safeShape(l,pos,state)
                || !(hardness>state.getDestroySpeed(l,pos))) return false;
        // Use the same Forge break hooks, drops and tool rules as a player breaking the block.
        return p.gameMode.destroyBlock(pos) && l.getBlockState(pos)!=state;
    }
    private static Pick quality(ServerLevel l, BlockPos pos, int rank) {
        var s=l.getBlockState(pos);
        if (!safeShape(l,pos,s)) return null;
        var q=MagneticBlockMass.peek(l,pos);
        boolean natural=q.remaining()==0;
        if (natural) q=MagneticBlockMass.peekNatural(l,pos);
        return q.remaining()>0 && (rank>=2 || q.remaining()<=LOW_MASS) ? new Pick(q,natural) : null;
    }
    private static boolean clearChunks(ServerLevel l, BlockPos a, BlockPos b) {
        for(int x=Math.min(a.getX()>>4,b.getX()>>4); x<=Math.max(a.getX()>>4,b.getX()>>4); x++)
            for(int z=Math.min(a.getZ()>>4,b.getZ()>>4); z<=Math.max(a.getZ()>>4,b.getZ()>>4); z++)
                if(!l.hasChunk(x,z)) return false;
        return true;
    }
    private static boolean sees(ServerPlayer p,BlockPos pos) {
        ServerLevel l=p.serverLevel();
        Vec3 eye=p.getEyePosition(), center=Vec3.atCenterOf(pos);
        int reach=MagnetoControlMath.selectionRange(MagnetoProgression.level(p));
        if(eye.distanceToSqr(center)>(reach+.87)*(reach+.87) || !clearChunks(l,BlockPos.containing(eye),pos)) return false;
        var clip=l.clip(new ClipContext(eye,center,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        if (clip.getType()==HitResult.Type.BLOCK && clip.getBlockPos().equals(pos)) return true;
        // A shallow downward ray to a cube's *center* can hit the previous cube, even though
        // its TOP is plainly visible. Probe only actual viewer-facing shape faces, just inside.
        var shape=l.getBlockState(pos).getShape(l,pos);
        if (shape.isEmpty()) return false;
        var bounds=shape.bounds().move(pos);
        Vec3 mid=bounds.getCenter();
        double pad=.001;
        for(Direction d:Direction.values()) {
            Vec3 end=switch(d) {
                case UP -> eye.y>=bounds.maxY ? new Vec3(mid.x,bounds.maxY-pad,mid.z) : null;
                case DOWN -> eye.y<=bounds.minY ? new Vec3(mid.x,bounds.minY+pad,mid.z) : null;
                case EAST -> eye.x>=bounds.maxX ? new Vec3(bounds.maxX-pad,mid.y,mid.z) : null;
                case WEST -> eye.x<=bounds.minX ? new Vec3(bounds.minX+pad,mid.y,mid.z) : null;
                case SOUTH -> eye.z>=bounds.maxZ ? new Vec3(mid.x,mid.y,bounds.maxZ-pad) : null;
                case NORTH -> eye.z<=bounds.minZ ? new Vec3(mid.x,mid.y,bounds.minZ+pad) : null;
            };
            if(end==null || eye.distanceToSqr(end)>reach*reach) continue;
            clip=l.clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
            if(clip.getType()==HitResult.Type.BLOCK && clip.getBlockPos().equals(pos)) return true;
        }
        return false;
    }
    private static int radiusFor(int width,int rank) {
        return (Math.max(1,Math.min(width<=0?3:width,rank>=2?7:3))-1)/2;
    }
    private static boolean insideVolume(BlockPos p,BlockPos center,int radius,Shape shape) {
        int dx=p.getX()-center.getX(),dy=p.getY()-center.getY(),dz=p.getZ()-center.getZ();
        if(Math.abs(dx)>radius || Math.abs(dy)>radius || Math.abs(dz)>radius) return false;
        return shape==Shape.CUBE || dx*dx+dy*dy+dz*dz<=radius*radius;
    }
    public static List<BlockPos> preview(ServerPlayer p,BlockPos seed,Direction face,int width,int rank) {
        return preview(p,seed,face,width,rank,Shape.CUBE);
    }
    /** A cube starts at the hit face and extends inward; a sphere is centered ON the targeted block. Walk only
     * through connected, eligible cells IN the exact mask, away from the hit surface. Do not ray-test
     * each interior voxel: the front face itself is what occludes legitimate deeper terrain.
     * Claim vetoes are authoritative during commit, not 343 synthetic break events every preview. */
    public static List<BlockPos> preview(ServerPlayer p,BlockPos seed,Direction face,int width,int rank,Shape shape) {
        if(p==null || seed==null || face==null || shape==null || rank<1 || !p.isAlive() || BUSY.get()) return List.of();
        var l=p.serverLevel();
        if(!canUse(p,l,seed) || !sees(p,seed)) return List.of();
        var j=journal(l);
        int room=Math.min(MAX_PENDING-j.unavailable.size()-j.byId.size(),MAX_OWNER-(int)j.forOwner(p.getUUID()));
        int radius=radiusFor(width,rank),budget=MagneticReserve.amount(p);
        if(room<1 || budget<1) return List.of();
        var center=shape==Shape.SPHERE ? seed : seed.relative(face.getOpposite(),radius);
        var found=new ArrayList<BlockPos>(); var seen=new HashSet<Long>(); var queue=new ArrayDeque<BlockPos>();
        queue.add(seed.immutable()); seen.add(seed.asLong());
        while(!queue.isEmpty() && budget>0) {
            var pos=queue.remove();
            if(!canUse(p,l,pos) || j.origins.contains(pos.asLong())) continue;
            var q=quality(l,pos,rank);
            if(q==null) continue;
            int cost=MagnetoBlockControl.unitCost(q.reserve().remaining(),q.natural());
            if(cost<1 || cost>budget) continue;
            found.add(pos); budget-=cost;
            if(found.size()>room) return List.of(); // escrow capacity is never a silently clipped selection
            for(Direction d:Direction.values()) {
                var n=pos.relative(d);
                if(insideVolume(n,center,radius,shape) && seen.add(n.asLong())) queue.add(n);
            }
        }
        return List.copyOf(found);
    }
    public static List<Piece> grab(ServerPlayer p,BlockPos seed,Direction face,int width,int rank) {
        return grab(p,seed,face,width,rank,Shape.CUBE);
    }
    public static List<Piece> grab(ServerPlayer p,BlockPos seed,Direction face,int width,int rank,Shape shape) {
        var plan=preview(p,seed,face,width,rank,shape);
        if(plan.isEmpty()) return List.of();
        var l=p.serverLevel(); var j=journal(l); var out=new ArrayList<Piece>();
        var unvisited=new HashSet<>(plan); var queue=new ArrayDeque<BlockPos>();
        queue.add(seed.immutable()); unvisited.remove(seed);
        int spent=0;
        BUSY.set(true);
        try {
            while(!queue.isEmpty()) {
                var pos=queue.remove();
                if(!p.isAlive() || l!=p.serverLevel()) break;
                if(!canUse(p,l,pos) || j.origins.contains(pos.asLong())) continue;
                var state=l.getBlockState(pos);
                if(quality(l,pos,rank)==null) continue;
                var permission=new BlockEvent.BreakEvent(l,pos,state,p);
                permission.setExpToDrop(0);
                if(MinecraftForge.EVENT_BUS.post(permission) || l.getBlockState(pos)!=state || !canUse(p,l,pos)) continue;
                var q=quality(l,pos,rank);
                if(q==null || j.origins.contains(pos.asLong())) continue;
                int cost=MagnetoBlockControl.unitCost(q.reserve().remaining(),q.natural());
                if(cost<1 || cost>MagneticReserve.amount(p)-spent) continue;
                var piece=new Piece(UUID.randomUUID(),pos.immutable(),state,q.reserve().remaining(),q.reserve().capacity());
                var e=new Entry(p.getUUID(),piece,q.natural(),true);
                j.add(e);
                boolean removed=l.setBlock(pos,Blocks.AIR.defaultBlockState(),Block.UPDATE_ALL|Block.UPDATE_SUPPRESS_DROPS);
                if(!removed) { j.done(e); continue; }
                out.add(piece); spent+=cost;
                // Advance only through successfully captured cells. An unbroken barrier of air, bedrock,
                // boxes or claim vetoes cannot provide a route into unrelated terrain behind it.
                for(Direction d:Direction.values()) {
                    var next=pos.relative(d);
                    if(unvisited.remove(next)) queue.add(next);
                }
            }
        } finally { BUSY.remove(); }
        return List.copyOf(out);
    }
    private static Entry find(ServerLevel l,Piece p) {
        if(l==null || p==null) return null;
        var e=journal(l).byId.get(p.id());
        return e!=null && e.piece.equals(p) ? e : null;
    }
    /** Exact post-commit pre-debit price; a nearly depleted metallic block is not a natural trace block. */
    public static int energyCost(ServerLevel l,Piece p) {
        var e=find(l,p);
        return e==null ? 0 : MagnetoBlockControl.unitCost(e.piece.remaining(),e.natural);
    }
    static void trackThrow(ServerLevel l,Piece piece,BlockPos at){
        var e=find(l,piece);
        if(e==null || at.equals(e.thrownAt))return;
        e.thrownAt=at;
        journal(l).setDirty();
    }
    public static boolean valid(ServerLevel l,Piece p) {
        var e=find(l,p); return e!=null && e.held && (e.thrownAt!=null || l.hasChunkAt(e.piece.origin()));
    }
    private static boolean canSet(ServerLevel l,ServerPlayer p,BlockPos pos,Entry e) {
        if(!canUse(p,l,pos) || !l.getBlockState(pos).isAir() || !l.getFluidState(pos).isEmpty()
                || l.getBlockEntity(pos)!=null || l.captureBlockSnapshots || l.restoringBlockSnapshots) return false;
        if((e.thrownAt!=null || !pos.equals(e.piece.origin())) && journal(l).origins.contains(pos.asLong())) return false;
        // Placement/survival queries may inspect neighbours; never cross an unloaded edge.
        if(!clearChunks(l,pos.offset(-1,0,-1),pos.offset(1,0,1))) return false;
        var s=e.piece.state();
        if(!s.canSurvive(l,pos) || s.getBlock() instanceof FallingBlock && FallingBlock.isFree(l.getBlockState(pos.below()))
                || !l.isUnobstructed(s,pos,CollisionContext.empty())) return false;
        return MagneticBlockMass.canReattach(l,pos,e.natural,e.piece.remaining(),e.piece.capacity());
    }

    /** Stage through native Forge snapshots: claims see the actual candidate state and the air it replaced.
     * No client notification, neighbour update, onPlace, drops or quality calculation precedes the veto. */
    private static boolean place(ServerLevel l,ServerPlayer p,BlockPos pos,Entry e) {
        if(!canSet(l,p,pos,e)) return false;
        var state=e.piece.state(); var old=l.getBlockState(pos);
        int start=l.capturedBlockSnapshots.size();
        boolean changed;
        BlockSnapshot snap;
        l.captureBlockSnapshots=true;
        try {
            changed=l.setBlock(pos,state,Block.UPDATE_ALL|Block.UPDATE_SUPPRESS_DROPS);
            if(!changed || l.capturedBlockSnapshots.size()!=start+1) {
                if(changed && l.getBlockState(pos)==state) l.setBlock(pos,old,Block.UPDATE_CLIENTS|Block.UPDATE_SUPPRESS_DROPS);
                return false;
            }
            snap=l.capturedBlockSnapshots.get(start);
        } finally {
            l.captureBlockSnapshots=false;
            if(l.capturedBlockSnapshots.size()>start) l.capturedBlockSnapshots.subList(start,l.capturedBlockSnapshots.size()).clear();
        }
        boolean approved=false;
        try {
            approved=!ForgeEventFactory.onBlockPlace(p,snap,Direction.UP) && l.getBlockState(pos)==state
                && canUse(p,l,pos) && MagneticBlockMass.canReattach(l,pos,e.natural,e.piece.remaining(),e.piece.capacity());
        } finally {
            // A claim veto or throwing event handler cannot leave an unaccounted full-mass block behind.
            if(!approved && l.getBlockState(pos)==state) {
                l.restoringBlockSnapshots=true;
                try { snap.restore(true,false); }
                finally { l.restoringBlockSnapshots=false; }
            }
        }
        if(!approved) return false;
        MagneticBlockMass.reattach(l,pos,state,e.natural,e.piece.remaining(),e.piece.capacity());
        journal(l).done(e);
        state.onPlace(l,pos,old,false);
        l.markAndNotifyBlock(pos,l.getChunkAt(pos),old,state,Block.UPDATE_ALL,512);
        return true;
    }
    private static void settle(ServerLevel l,ServerPlayer actor,Entry e,BlockPos target) {
        // Even reentrant cancellation must relinquish ownership. Otherwise a removed controller can
        // leave a held=true orphan which the normal retry pass will never restore until the next reload.
        e.held=false;
        if(BUSY.get()) return;
        BUSY.set(true);
        try {
            if(target!=null && !target.equals(e.piece.origin()) && actor!=null && actor.getUUID().equals(e.owner)
                    && place(l,actor,target,e)) return;
            if(e.thrownAt!=null){
                var at=e.thrownAt;
                if(!l.hasChunkAt(at))return;
                var stack=new net.minecraft.world.item.ItemStack(e.piece.state().getBlock());
                if(stack.isEmpty() || l.addFreshEntity(new net.minecraft.world.entity.item.ItemEntity(
                    l,at.getX()+.5,at.getY()+.5,at.getZ()+.5,stack)))journal(l).done(e);
                return;
            }
            if(actor==null || actor.serverLevel()!=l || !actor.getUUID().equals(e.owner))
                actor=l.getServer().getPlayerList().getPlayer(e.owner);
            if(actor!=null && actor.serverLevel()==l) place(l,actor,e.piece.origin(),e);
        } finally { BUSY.remove(); }
    }
    /** Geometry/actor/mass preflight, not a substitute for the actual Forge place veto.
     * A durable projectile must settle on a real supporting surface, not become a free-floating
     * block at the place it clipped a mob or brushed a wall. Origin restoration is deliberately separate. */
    public static boolean canLand(ServerPlayer actor,ServerLevel source,Piece p,BlockPos desiredAir) {
        if(actor==null || source==null || p==null || desiredAir==null) return false;
        var e=find(source,p);
        if(e==null || !e.held || !e.owner.equals(actor.getUUID()) || !canSet(source,actor,desiredAir,e)) return false;
        var below=desiredAir.below();
        return source.isInWorldBounds(below) && source.getBlockState(below).isFaceSturdy(source,below,Direction.UP);
    }
    public static void land(ServerPlayer actor,ServerLevel source,Piece p,BlockPos desiredAir) {
        var e=find(source,p);
        if(e!=null && e.held && actor!=null && actor.getUUID().equals(e.owner))
            settle(source,actor,e,canLand(actor,source,p,desiredAir)?desiredAir:null);
    }
    /** True exactly when nothing remains in escrow. Cancellation never proposes a new destination. */
    public static boolean restore(ServerPlayer actor,ServerLevel source,Piece p) {
        if(source==null || p==null) return false;
        var e=journal(source).byId.get(p.id());
        if(e==null) return true; // Already shattered or placed: never recreate it.
        if(!e.piece.origin().equals(p.origin()) || e.piece.state()!=p.state() || e.piece.capacity()!=p.capacity()
                || actor!=null && !actor.getUUID().equals(e.owner)) return false;
        // A late cancellation may carry the previous mass token. Restore only the ledger's current piece,
        // never the stale token's mass; this also prevents abandoning the updated entry without an owner.
        settle(source,actor,e,null);
        return find(source,p)==null;
    }
    public static boolean restore(ServerLevel source,Piece p) { return restore(null,source,p); }
    public static boolean restore(ServerPlayer actor,Piece p) {
        return actor!=null && restore(actor,actor.serverLevel(),p);
    }
    /** Undo lower supports first. A previously blocked or unsupported source remains in the durable
     * queue; nothing is silently substituted/placed elsewhere. Returns the number still pending. */
    public static int restoreGroup(ServerPlayer actor,ServerLevel source,List<Piece> pieces) {
        var ordered=new ArrayList<>(pieces);
        ordered.sort(Comparator.comparingInt(p->p.origin().getY()));
        int pending=0;
        for(var p:ordered) if(!restore(actor,source,p)) pending++;
        return pending;
    }
    /** Server-authoritative, one contact per current token. Never spawn loot or change unrelated blocks.
     * A partial hit updates the persisted owner entry in place, preserving id, state, origin and capacity.
     * No natural-material regen runs in custody; a surviving trace's normal native clock resumes on placement. */
    public static ImpactResult applyImpact(ServerPlayer actor,ServerLevel source,Piece current,int wear) {
        if(wear<1 || actor==null || source==null || source.getServer()==null || !source.getServer().isSameThread()
                || actor.serverLevel()!=source || !actor.isAlive() || actor.isSpectator() || BUSY.get()) return REJECTED;
        var e=find(source,current);
        if(e==null || !e.held || !e.owner.equals(actor.getUUID()) || e.thrownAt==null && !source.hasChunkAt(current.origin())) return REJECTED;
        var j=journal(source);
        if(wear>=current.remaining()) {
            j.done(e);
            return SHATTERED;
        }
        var next=new Piece(current.id(),current.origin(),current.state(),current.remaining()-wear,current.capacity());
        e.piece=next;
        j.setDirty();
        return new ImpactResult(true,false,next);
    }
    /** Legacy terminal contact through the same one-token ledger mutation. */
    public static boolean shatter(ServerPlayer actor,ServerLevel source,Piece p) {
        return applyImpact(actor,source,p,Integer.MAX_VALUE).shattered();
    }
    /** A source chunk unloading ends control; never issue tickets to continue moving a remote block. */
    @SubscribeEvent public static void unloaded(ChunkEvent.Unload ev) {
        if(!(ev.getLevel() instanceof ServerLevel l)) return;
        var chunk=ev.getChunk().getPos();
        for(var e:journal(l).byId.values()) {
            var pos=e.piece.origin();
            if(e.held && e.thrownAt==null && (pos.getX()>>4)==chunk.x && (pos.getZ()>>4)==chunk.z) e.held=false;
        }
    }
    /** Flights are ephemeral; every entry read on restart is pending, never an active duplicate projectile.
     * If the cell is occupied/protected or its owner is elsewhere the original remains in escrow. */
    @SubscribeEvent public static void recover(TickEvent.LevelTickEvent ev) {
        if(ev.phase!=TickEvent.Phase.END || !(ev.level instanceof ServerLevel l) || l.getGameTime()%20!=0) return;
        var j=journal(l);
        if(j.byId.isEmpty()) return;
        var entries=List.copyOf(j.byId.values());
        int n=Math.min(32,entries.size()), first=Math.floorMod(j.retryCursor,entries.size());
        j.retryCursor=(first+n)%entries.size();
        for(int i=0;i<n;i++) {
            var e=entries.get((first+i)%entries.size());
            if(e.held || !l.hasChunkAt(e.thrownAt==null?e.piece.origin():e.thrownAt)) continue;
            if(j.byId.get(e.piece.id())==e) settle(l,null,e,null);
        }
    }
}
