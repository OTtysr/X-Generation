package dev.xgeneration.storm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The bounded, server-side portion of the rain combo that conducts via actual water cells. */
final class StormConductiveWater {
    static final int STEPS=4, CELL_BUDGET=96;
    static final double BELOW_ANCHOR=1;

    private StormConductiveWater() {}

    record Contact(Vec3 impact,Vec3 point,BlockPos cell) {}
    record Route(Contact contact,Vec3[] points,int steps) {}
    private record Cell(BlockPos pos,double height,double minY,double maxY) {
        Vec3 witness() { return new Vec3(pos.getX()+.5,minY,pos.getZ()+.5); }
    }
    private record Node(Cell cell,Node parent,int depth) {}

    static Contact trace(ServerLevel level,ServerPlayer caster,Vec3 anchor,Vec3 eye,Vec3 end) {
        Cell own=cell(level,anchor,BlockPos.containing(eye));
        if (own!=null && within(eye,anchor) && eye.y>=own.minY && eye.y<=own.maxY)
            return new Contact(eye,eye,own.pos);
        if (eye.distanceToSqr(end)<1e-8 || !loadedBetween(level,eye,end)) return null;
        var hit=level.clip(new ClipContext(eye,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.WATER,caster));
        if (hit.getType()!=HitResult.Type.BLOCK || !within(hit.getLocation(),anchor)) return null;
        Cell reached=cell(level,anchor,hit.getBlockPos());
        if (reached==null) return null;
        Vec3 at=hit.getLocation();
        Vec3 inside=new Vec3(
                Mth.clamp(at.x,reached.pos.getX()+.015,reached.pos.getX()+.985),
                Mth.clamp(at.y,reached.minY,reached.maxY),
                Mth.clamp(at.z,reached.pos.getZ()+.015,reached.pos.getZ()+.985));
        return within(inside,anchor) ? new Contact(at,inside,reached.pos) : null;
    }

    static Contact immersion(ServerLevel level,Vec3 anchor,AABB box) {
        Vec3 middle=box.getCenter();
        int x=Mth.floor(middle.x), z=Mth.floor(middle.z), feet=Mth.floor(box.minY+.03);
        // Check feet/legs first, then the nearby wetted cells of a wider mob.
        int high=Math.min(Mth.floor(box.maxY-.01),feet+2);
        Contact best=null; double score=Double.POSITIVE_INFINITY;
        for (int y=feet;y<=high;y++) for (int i=x-1;i<=x+1;i++) for (int j=z-1;j<=z+1;j++) {
            Cell cell=cell(level,anchor,new BlockPos(i,y,j));
            if (cell==null) continue;
            Contact point=overlap(cell,box,anchor);
            if (point!=null && point.point.distanceToSqr(middle)<score) {
                score=point.point.distanceToSqr(middle);
                best=point;
            }
        }
        return best;
    }

    static class Network {
        private final Map<BlockPos,Node> reached;
        private final Vec3 anchor;
        private final Contact source;

        Network(Map<BlockPos,Node> reached,Vec3 anchor,Contact source) {
            this.reached=reached;
            this.anchor=anchor;
            this.source=source;
        }

        Route route(AABB box) {
            Node nearest=null; Contact at=null; double distance=Double.POSITIVE_INFINITY;
            for (Node node:reached.values()) {
                Contact found=overlap(node.cell,box,anchor);
                if (found==null) continue;
                double sq=found.point.distanceToSqr(source.point);
                if (sq>StormConductiveRain.JUMP_RANGE*StormConductiveRain.JUMP_RANGE) continue;
                if (nearest==null || node.depth<nearest.depth || node.depth==nearest.depth
                        && (sq<distance || sq==distance && node.cell.pos.asLong()<nearest.cell.pos.asLong())) {
                    nearest=node;
                    at=found;
                    distance=sq;
                }
            }
            if (nearest==null) return null;
            List<Vec3> path=new ArrayList<>(STEPS+3);
            path.add(at.point);
            for (Node n=nearest;n!=null;n=n.parent) path.add(n.cell.witness());
            path.add(source.point);
            java.util.Collections.reverse(path);
            return new Route(at,path.toArray(Vec3[]::new),nearest.depth);
        }
    }

    static Network search(ServerLevel level,Vec3 anchor,Contact from) {
        Map<BlockPos,Node> reached=new HashMap<>();
        if (from==null) return null;
        Cell start=cell(level,anchor,from.cell);
        if (start==null || from.point.y<start.minY-.001 || from.point.y>start.maxY+.001) return null;
        Node root=new Node(start,null,0);
        reached.put(start.pos,root);
        ArrayDeque<Node> pending=new ArrayDeque<>();
        pending.add(root);
        Set<BlockPos> examined=new HashSet<>();
        examined.add(start.pos);
        Map<BlockPos,Cell> wet=new HashMap<>();
        wet.put(start.pos,start);
        while (!pending.isEmpty()) {
            Node current=pending.removeFirst();
            if (current.depth>=STEPS) continue;
            for (Direction face:Direction.values()) {
                BlockPos next=current.cell.pos.relative(face);
                if (reached.containsKey(next)) continue;
                Cell neighbor=wet.get(next);
                if (!examined.contains(next)) {
                    if (examined.size()>=CELL_BUDGET) continue;
                    examined.add(next);
                    neighbor=cell(level,anchor,next);
                    if (neighbor!=null) wet.put(next,neighbor);
                }
                if (neighbor==null || !connected(current.cell,neighbor,face)) continue;
                Node child=new Node(neighbor,current,current.depth+1);
                reached.put(next,child);
                pending.addLast(child);
            }
        }
        return new Network(reached,anchor,from);
    }

    private static boolean connected(Cell from,Cell to,Direction face) {
        // Adjacent horizontal fluid volumes share the face only with a common wet vertical band.
        if (face.getAxis()!=Direction.Axis.Y) return Math.min(from.maxY,to.maxY)>Math.max(from.minY,to.minY);
        Cell lower=face==Direction.UP ? from : to;
        // The vanilla height is exactly 1 when a column joins the water immediately above it.
        return lower.height>=.999;
    }

    private static Contact overlap(Cell cell,AABB box,Vec3 anchor) {
        double a=Math.max(cell.pos.getX()+.012,box.minX), b=Math.min(cell.pos.getX()+.988,box.maxX);
        double c=Math.max(cell.pos.getZ()+.012,box.minZ), d=Math.min(cell.pos.getZ()+.988,box.maxZ);
        double lo=Math.max(cell.minY,box.minY+.012), hi=Math.min(cell.maxY,box.maxY);
        if (b<=a || d<=c || hi<=lo) return null;
        Vec3 point=new Vec3((a+b)*.5,(lo+hi)*.5,(c+d)*.5);
        return within(point,anchor) ? new Contact(point,point,cell.pos) : null;
    }

    private static Cell cell(ServerLevel level,Vec3 anchor,BlockPos pos) {
        if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.getChunkSource().hasChunk(pos.getX()>>4,pos.getZ()>>4)) return null;
        double x=pos.getX()+.5-anchor.x, z=pos.getZ()+.5-anchor.z;
        if (x*x+z*z>StormConductiveRain.RADIUS*StormConductiveRain.RADIUS
                || pos.getY()+1<=anchor.y-BELOW_ANCHOR || pos.getY()>=anchor.y+StormConductiveRain.HEIGHT)
            return null;
        var state=level.getBlockState(pos);
        var fluid=state.getFluidState();
        if ((fluid.getType()!=Fluids.WATER && fluid.getType()!=Fluids.FLOWING_WATER)
                || !state.getCollisionShape(level,pos).isEmpty()) return null;
        double h=fluid.getHeight(level,pos);
        double lo=Math.max(pos.getY()+.025,anchor.y-BELOW_ANCHOR+.01);
        double hi=Math.min(pos.getY()+h-.018,anchor.y+StormConductiveRain.HEIGHT-.01);
        return hi>lo ? new Cell(pos,h,lo,hi) : null;
    }

    private static boolean within(Vec3 point,Vec3 anchor) {
        double x=point.x-anchor.x,z=point.z-anchor.z,dy=point.y-anchor.y;
        return dy>=-BELOW_ANCHOR && dy<=StormConductiveRain.HEIGHT
                && x*x+z*z<=StormConductiveRain.RADIUS*StormConductiveRain.RADIUS;
    }

    private static boolean loadedBetween(ServerLevel level,Vec3 from,Vec3 to) {
        BlockPos a=BlockPos.containing(from),b=BlockPos.containing(to);
        for(int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for(int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if(!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }
}
