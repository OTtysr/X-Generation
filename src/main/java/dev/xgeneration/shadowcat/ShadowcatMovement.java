package dev.xgeneration.shadowcat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** State-aware phase movement. World geometry, noPhysics and vanilla reach are never mutated. */
public final class ShadowcatMovement {
    private static final double EPS = 1.0E-6;
    private static final double MAX_HORIZONTAL_MOVE = 1.25;
    private static final TagKey<Block> IMPASSABLE = TagKey.create(Registries.BLOCK,
            new ResourceLocation("xgeneration", "shadowcat_phase_immune"));

    private ShadowcatMovement() {}

    /** A null result means the move must continue through the original vanilla resolver. */
    public static Vec3 resolve(Player player, AABB box, Vec3 motion) {
        double directed=verticalForMotion(player,box,motion.y);
        if (motion.horizontalDistanceSqr() <= EPS * EPS && !Double.isFinite(directed)) return null;
        if (motion.horizontalDistanceSqr() > MAX_HORIZONTAL_MOVE * MAX_HORIZONTAL_MOVE ||
                (!Double.isFinite(directed) && Math.abs(motion.y)>3.0)) return null;
        Level level = player.level();
        WorldBorder border = level.getWorldBorder();
        if (box.minX < border.getMinX() - EPS || box.maxX > border.getMaxX() + EPS
                || box.minZ < border.getMinZ() - EPS || box.maxZ > border.getMaxZ() + EPS) return null;
        // The vanilla border voxel shape rounds coordinates to block edges. Clamp the
        // phased move to the actual border, even if its center or size is fractional.
        double borderX = boundAxis(motion.x, border.getMinX() - box.minX, border.getMaxX() - box.maxX);
        double borderZ = boundAxis(motion.z, border.getMinZ() - box.minZ, border.getMaxZ() - box.maxZ);
        double candidateY=Double.isFinite(directed)?directed:motion.y;
        AABB sweep = box.expandTowards(borderX, candidateY, borderZ).inflate(EPS);
        if (!areaLoaded(level, sweep)) return null;

        // Resolve Y before X/Z. Only authenticated vertical motion can ignore ordinary
        // shapes on Y; entities and protected block geometry are always retained.
        List<VoxelShape> horizontal = new ArrayList<>(level.getEntityCollisions(player, sweep));
        addImpassable(player, sweep, horizontal);
        List<VoxelShape> vertical = new ArrayList<>(horizontal);
        if (!Double.isFinite(directed) && Math.abs(candidateY)>EPS)
            level.getBlockCollisions(player,box.expandTowards(0,candidateY,0)).forEach(vertical::add);
        double dy = Shapes.collide(Direction.Axis.Y,box,vertical,candidateY);
        AABB shifted = box.move(0, dy, 0);
        double dx = borderX;
        double dz = borderZ;
        if (Math.abs(dx) < Math.abs(dz)) {
            dz = Shapes.collide(Direction.Axis.Z, shifted, horizontal, dz);
            shifted = shifted.move(0, 0, dz);
            dx = Shapes.collide(Direction.Axis.X, shifted, horizontal, dx);
        } else {
            dx = Shapes.collide(Direction.Axis.X, shifted, horizontal, dx);
            shifted = shifted.move(dx, 0, 0);
            dz = Shapes.collide(Direction.Axis.Z, shifted, horizontal, dz);
        }
        return new Vec3(dx, dy, dz);
    }

    /** Allow a wall intersection only after server movement has resolved to that exact point. */
    public static boolean acceptedPhaseIntersection(Player player, AABB before, double x, double y, double z) {
        if (Math.abs(x - player.getX()) > EPS || Math.abs(y - player.getY()) > EPS
                || Math.abs(z - player.getZ()) > EPS) return false;
        Vec3 motion = new Vec3(x - before.getCenter().x, y - before.minY, z - before.getCenter().z);
        Vec3 resolved = resolve(player, before, motion);
        if (resolved == null || resolved.distanceToSqr(motion) > EPS * EPS) return false;
        // Shapes.collide only prevents new intersections; keep that guarantee for solids not
        // covered by phasing, including a modded entity that moved into the target this tick.
        AABB target = player.getBoundingBox().deflate(EPS);
        List<VoxelShape> protectedShapes = new ArrayList<>(player.level().getEntityCollisions(player, target));
        addImpassable(player, target, protectedShapes);
        VoxelShape oldShape = Shapes.create(before.deflate(EPS));
        for (VoxelShape protectedShape : protectedShapes) {
            if (!Shapes.joinIsNotEmpty(protectedShape, oldShape, BooleanOp.AND)
                    && Shapes.joinIsNotEmpty(protectedShape, Shapes.create(target), BooleanOp.AND)) return false;
        }
        return true;
    }

    /** NaN means vanilla; a real number is the greatest safe requested Y displacement. */
    public static double verticalForMotion(Player player,AABB box,double requested){
        if(!Double.isFinite(requested)||Math.abs(requested)<=EPS)return Double.NaN;
        int dir=ShadowcatDive.direction(player);
        if(dir!=0&&Math.signum(requested)==dir){
            double controlled=controlledVertical(player,box,requested);
            if(Double.isFinite(controlled))return controlled;
        }
        return ordinaryOverlap(player,box)?0:Double.NaN;
    }

    /**
     * A rider inherits direction only, not the leader's phase geometry. Their body must
     * have its own connected ordinary collision interval and avoid all protected shapes.
     */
    public static double resolveFollowerVertical(net.minecraft.server.level.ServerPlayer rider,AABB before,double requested){
        if(!Shadowcat.isPassenger(rider)||Math.abs(requested)>ShadowcatDive.STEP+EPS)return Double.NaN;
        return controlledVertical(rider,before,requested);
    }

    public static boolean ordinaryOverlap(Player p,AABB box){
        if(!areaLoaded(p.level(),box))return false;
        AABB inner=box.deflate(EPS);
        for(var part:ordinary(p,inner))if(part.intersects(inner))return true;
        return false;
    }

    static double controlledVertical(Player p,AABB box,double requested){
        if(!Double.isFinite(requested)||Math.abs(requested)<=EPS)return Double.NaN;
        Level level=p.level();var border=level.getWorldBorder();
        if(box.minY<level.getMinBuildHeight()-EPS||box.maxY>level.getMaxBuildHeight()+EPS||
           box.minX<border.getMinX()-EPS||box.maxX>border.getMaxX()+EPS||
           box.minZ<border.getMinZ()-EPS||box.maxZ>border.getMaxZ()+EPS)return Double.NaN;
        int sign=requested>0?1:-1;
        double span=Math.min(Math.abs(requested),ShadowcatDive.STEP);
        AABB sweep=box.expandTowards(0,sign*span,0).inflate(2*EPS);
        if(!areaLoaded(level,sweep))return Double.NaN;

        // Project real solid shapes onto configuration-space Y: the player is in
        // the wall exactly where a block would overlap this translated body box.
        var intervals=new ArrayList<Interval>(8);
        boolean inside=false,groundContact=false;
        for(var b:ordinary(p,sweep)){
            if(b.maxX<=box.minX+EPS||b.minX>=box.maxX-EPS||b.maxZ<=box.minZ+EPS||b.minZ>=box.maxZ-EPS)continue;
            boolean bodyOverlap=b.maxY>box.minY+EPS&&b.minY<box.maxY-EPS;
            inside|=bodyOverlap;
            if(sign<0&&b.maxY<=box.minY+EPS&&b.maxY>=box.minY-.035)groundContact=true;
            double start=sign>0?b.minY-box.maxY:box.minY-b.maxY;
            double end=sign>0?b.maxY-box.minY:box.maxY-b.minY;
            if(end>EPS&&start<span+EPS)intervals.add(new Interval(start,end));
        }
        if(!inside&&!groundContact)return Double.NaN;
        intervals.sort(Comparator.comparingDouble(Interval::start));
        double edge=Double.NaN;
        for(var interval:intervals){
            if(Double.isNaN(edge)){
                if(interval.start>(inside?EPS:.035+EPS))return Double.NaN;
                edge=interval.end;
            }else if(interval.start<=edge+EPS)edge=Math.max(edge,interval.end);
            else break; // Never jump a free interval to enter another surface.
        }
        if(!Double.isFinite(edge))return Double.NaN;
        double room=sign>0?level.getMaxBuildHeight()-box.maxY:box.minY-level.getMinBuildHeight();
        double motion=sign*Math.max(0,Math.min(Math.min(span,edge),room));
        if(Math.abs(motion)<=EPS)return 0;
        var barriers=new ArrayList<>(level.getEntityCollisions(p,sweep));
        addImpassable(p,sweep,barriers);
        VoxelShape initial=Shapes.create(box.deflate(EPS));
        for(var barrier:barriers)if(Shapes.joinIsNotEmpty(barrier,initial,BooleanOp.AND))return 0;
        return Shapes.collide(Direction.Axis.Y,box,barriers,motion);
    }

    private record Interval(double start,double end){}
    private static List<AABB> ordinary(Player p,AABB area){
        var found=new ArrayList<AABB>(8);Level level=p.level();
        var context=CollisionContext.of(p);
        for(var pos:BlockPos.betweenClosed(Mth.floor(area.minX)-1,Mth.floor(area.minY)-1,Mth.floor(area.minZ)-1,
                Mth.floor(area.maxX)+1,Mth.floor(area.maxY)+1,Mth.floor(area.maxZ)+1)){
            if(level.isOutsideBuildHeight(pos)||!level.hasChunkAt(pos))continue;
            var state=level.getBlockState(pos);
            if(state.isAir()||state.is(IMPASSABLE))continue;
            for(var bound:state.getCollisionShape(level,pos,context).toAabbs()){
                var box=bound.move(pos);
                if(box.intersects(area))found.add(box);
            }
        }
        return found;
    }

    private static double boundAxis(double movement, double toMin, double toMax) {
        if (movement > 0) return Math.min(movement, Math.max(0, toMax));
        if (movement < 0) return Math.max(movement, Math.min(0, toMin));
        return 0;
    }

    private static boolean areaLoaded(Level level, AABB area) {
        for (int x = Mth.floor(area.minX) >> 4; x <= Mth.floor(area.maxX) >> 4; x++) {
            for (int z = Mth.floor(area.minZ) >> 4; z <= Mth.floor(area.maxZ) >> 4; z++) {
                if (level.getChunkForCollisions(x, z) == null) return false;
            }
        }
        return true;
    }

    private static void addImpassable(Player player, AABB area, List<VoxelShape> into) {
        Level level = player.level();
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(area.minX)-1,
                Mth.floor(area.minY)-1, Mth.floor(area.minZ)-1, Mth.floor(area.maxX)+1,
                Mth.floor(area.maxY)+1, Mth.floor(area.maxZ)+1)) {
            if (!level.hasChunkAt(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.is(IMPASSABLE)) {
                VoxelShape shape = state.getCollisionShape(level, pos, CollisionContext.of(player));
                if (!shape.isEmpty()) into.add(shape.move(pos.getX(), pos.getY(), pos.getZ()));
            }
        }
    }
}
