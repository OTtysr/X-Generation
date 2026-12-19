package dev.xgeneration.storm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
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
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** The ground link uses the same exposed collision tops as the local rain splashes. */
final class StormConductiveGround {
    static final int STEPS=4, CELL_BUDGET=96;
    static final double PATCH_DEPTH=.82;
    private static final double MAX_STEP=.55, FOOT_GAP=.17, DRAW_LIFT=.045;
    private static final Direction[] SIDES={Direction.NORTH,Direction.EAST,Direction.SOUTH,Direction.WEST};

    private StormConductiveGround() {}

    record Contact(Vec3 impact,Vec3 point,BlockPos support) {}
    record Route(Contact contact,Vec3[] points,int steps) {}
    private record Tile(int x,int z) {
        Tile next(Direction d) { return new Tile(x+d.getStepX(),z+d.getStepZ()); }
    }
    private record Top(BlockPos support,double y,Vec3 point) {}
    private record Node(Top top,Node previous,int steps) {}

    static Contact strike(ServerLevel level,ServerPlayer caster,Vec3 anchor,Vec3 clippedEnd,BlockHitResult hit) {
        if (hit==null || hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP || hit.isInside()
                || hit.getLocation().distanceToSqr(clippedEnd)>1e-8) return null;
        Vec3 aim=hit.getLocation();
        Top actual=surface(level,caster,anchor,aim.x,aim.z);
        if (actual==null || !actual.support.equals(hit.getBlockPos()) || Math.abs(actual.y-aim.y)>.045) return null;
        Top tile=surface(level,caster,anchor,actual.support.getX()+.5,actual.support.getZ()+.5);
        return alongTile(level,caster,anchor,tile,actual) ? new Contact(aim,actual.point,actual.support) : null;
    }

    static Contact standing(ServerLevel level,ServerPlayer caster,Vec3 anchor,LivingEntity entity) {
        if (!grounded(entity)) return null;
        var feet=entity.getBoundingBox();
        if (!exposedCenter(level,caster,anchor,feet)) return null;
        Vec3 middle=feet.getCenter();
        int x=Mth.floor(middle.x), z=Mth.floor(middle.z);
        Contact best=null; double distance=Double.POSITIVE_INFINITY;
        for (int i=x-1;i<=x+1;i++) for (int j=z-1;j<=z+1;j++) {
            Top tile=surface(level,caster,anchor,i+.5,j+.5);
            Contact point=footContact(level,caster,anchor,tile,feet);
            if (point==null) continue;
            double sq=point.point.distanceToSqr(new Vec3(middle.x,feet.minY,middle.z));
            if (sq<distance) { best=point; distance=sq; }
        }
        return best;
    }

    static final class Network {
        private final ServerLevel level;
        private final ServerPlayer caster;
        private final Vec3 anchor;
        private final Contact source;
        private final Map<Tile,Node> nodes;

        private Network(ServerLevel level,ServerPlayer caster,Vec3 anchor,Contact source,Map<Tile,Node> nodes) {
            this.level=level; this.caster=caster; this.anchor=anchor; this.source=source; this.nodes=nodes;
        }

        Route route(LivingEntity entity) {
            if (!grounded(entity) || !exposedCenter(level,caster,anchor,entity.getBoundingBox())) return null;
            Node nearest=null; Contact at=null; double distance=Double.POSITIVE_INFINITY;
            for (Node node:nodes.values()) {
                Contact found=footContact(level,caster,anchor,node.top,entity.getBoundingBox());
                if (found==null) continue;
                double sq=found.point.distanceToSqr(source.point);
                if (sq>StormConductiveRain.JUMP_RANGE*StormConductiveRain.JUMP_RANGE) continue;
                if (nearest==null || node.steps<nearest.steps || node.steps==nearest.steps
                        && (sq<distance || sq==distance && node.top.support.asLong()<nearest.top.support.asLong())) {
                    nearest=node;
                    at=found;
                    distance=sq;
                }
            }
            if (nearest==null) return null;
            List<Vec3> path=new ArrayList<>(STEPS+3);
            path.add(at.point);
            for (Node n=nearest;n!=null;n=n.previous) path.add(n.top.point);
            path.add(source.point);
            Collections.reverse(path);
            return new Route(at,path.toArray(Vec3[]::new),nearest.steps);
        }
    }

    static Network search(ServerLevel level,ServerPlayer caster,Vec3 anchor,Contact source) {
        if (source==null) return null;
        Tile initial=new Tile(source.support.getX(),source.support.getZ());
        Top start=surface(level,caster,anchor,initial.x+.5,initial.z+.5);
        Top contact=surface(level,caster,anchor,source.point.x,source.point.z);
        if (contact==null || !contact.support.equals(source.support) || Math.abs(contact.point.y-source.point.y)>.045
                || !alongTile(level,caster,anchor,start,contact)) return null;
        Map<Tile,Node> reached=new HashMap<>();
        Map<Tile,Top> tops=new HashMap<>();
        Set<Tile> inspected=new HashSet<>();
        ArrayDeque<Tile> pending=new ArrayDeque<>();
        reached.put(initial,new Node(start,null,0)); tops.put(initial,start);
        inspected.add(initial); pending.add(initial);
        while (!pending.isEmpty()) {
            Tile tile=pending.removeFirst();
            Node node=reached.get(tile);
            if (node.steps>=STEPS) continue;
            for (Direction face:SIDES) {
                Tile next=tile.next(face);
                if (reached.containsKey(next)) continue;
                Top top=tops.get(next);
                if (!inspected.contains(next)) {
                    if (inspected.size()>=CELL_BUDGET) continue;
                    inspected.add(next);
                    top=surface(level,caster,anchor,next.x+.5,next.z+.5);
                    if (top!=null) tops.put(next,top);
                }
                if (top==null || !connected(level,caster,anchor,node.top,top,face)) continue;
                reached.put(next,new Node(top,node,node.steps+1));
                pending.addLast(next);
            }
        }
        return new Network(level,caster,anchor,source,reached);
    }

    private static boolean exposedCenter(ServerLevel level,ServerPlayer caster,Vec3 anchor,AABB feet) {
        // A body centered beneath a roof is sheltered even when an overhanging toe touches a wet neighbor.
        Vec3 middle=feet.getCenter();
        double dx=middle.x-anchor.x,dz=middle.z-anchor.z,y=feet.minY+.04;
        if (dx*dx+dz*dz>StormConductiveRain.RADIUS*StormConductiveRain.RADIUS
                || y<anchor.y-PATCH_DEPTH || y>=anchor.y+StormConductiveRain.HEIGHT) return false;
        Vec3 top=new Vec3(middle.x,anchor.y+StormConductiveRain.HEIGHT,middle.z);
        BlockPos pos=BlockPos.containing(top);
        return level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)
                && clear(level,caster,top,new Vec3(middle.x,y,middle.z));
    }

    private static boolean grounded(LivingEntity e) {
        return e.onGround() && !e.isSleeping() && !e.isFallFlying() && !e.isPassenger()
                && !(e instanceof Player player && player.getAbilities().flying);
    }

    private static Contact footContact(ServerLevel level,ServerPlayer caster,Vec3 anchor,Top tile,AABB feet) {
        if (tile==null || feet.minY<tile.y-.035 || feet.minY>tile.y+FOOT_GAP) return null;
        int x=tile.support.getX(),z=tile.support.getZ();
        double x0=Math.max(x+.025,feet.minX),x1=Math.min(x+.975,feet.maxX);
        double z0=Math.max(z+.025,feet.minZ),z1=Math.min(z+.975,feet.maxZ);
        if (x1<=x0 || z1<=z0) return null;
        double sx=Mth.clamp((feet.minX+feet.maxX)*.5,x0,x1), sz=Mth.clamp((feet.minZ+feet.maxZ)*.5,z0,z1);
        Top support=surface(level,caster,anchor,sx,sz);
        return alongTile(level,caster,anchor,tile,support)
                ? new Contact(support.point,support.point,support.support) : null;
    }

    private static boolean connected(ServerLevel level,ServerPlayer caster,Vec3 anchor,Top from,Top to,Direction side) {
        if (Math.abs(from.y-to.y)>MAX_STEP) return false;
        double dx=side.getStepX()*.475,dz=side.getStepZ()*.475;
        Top nearFrom=surface(level,caster,anchor,from.point.x+dx,from.point.z+dz);
        Top nearTo=surface(level,caster,anchor,to.point.x-dx,to.point.z-dz);
        if (!sameSurface(from,nearFrom) || !sameSurface(to,nearTo)) return false;
        // Rise on the low side, pass over the shared edge at the higher top, then settle.
        // A fence/overhang separated by a dry gap cannot be skipped as a valid step.
        double y=Math.max(from.y,to.y)+.073;
        Vec3 a=new Vec3(nearFrom.point.x,y,nearFrom.point.z), b=new Vec3(nearTo.point.x,y,nearTo.point.z);
        return alongTile(level,caster,anchor,from,nearFrom) && clear(level,caster,nearFrom.point,a)
                && clear(level,caster,a,b) && clear(level,caster,b,nearTo.point)
                && alongTile(level,caster,anchor,nearTo,to);
    }

    private static boolean alongTile(ServerLevel level,ServerPlayer caster,Vec3 anchor,Top a,Top b) {
        if (!sameSurface(a,b)) return false;
        int pieces=(int)Math.ceil(a.point.distanceTo(b.point)/.16);
        for (int i=1;i<pieces;i++) {
            Vec3 point=a.point.lerp(b.point,i/(double)pieces);
            if (!sameSurface(a,surface(level,caster,anchor,point.x,point.z))) return false;
        }
        return clear(level,caster,a.point,b.point);
    }

    private static boolean sameSurface(Top a,Top b) {
        return a!=null && b!=null && a.support.equals(b.support) && Math.abs(a.y-b.y)<.055;
    }

    private static Top surface(ServerLevel level,ServerPlayer caster,Vec3 anchor,double x,double z) {
        double dx=x-anchor.x,dz=z-anchor.z;
        if (dx*dx+dz*dz>StormConductiveRain.RADIUS*StormConductiveRain.RADIUS) return null;
        Vec3 top=new Vec3(x,anchor.y+StormConductiveRain.HEIGHT,z);
        Vec3 base=new Vec3(x,anchor.y-PATCH_DEPTH-.001,z);
        BlockPos at=BlockPos.containing(top);
        if (!level.getWorldBorder().isWithinBounds(at) || !level.getChunkSource().hasChunk(at.getX()>>4,at.getZ()>>4))
            return null;
        var hit=level.clip(new ClipContext(top,base,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,caster));
        if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP || hit.isInside()
                || !level.getFluidState(hit.getBlockPos()).isEmpty()) return null;
        double y=hit.getLocation().y;
        if (y<anchor.y-PATCH_DEPTH || y+.046>=top.y-.45) return null;
        return new Top(hit.getBlockPos(),y,new Vec3(x,y+DRAW_LIFT,z));
    }

    private static boolean clear(ServerLevel level,ServerPlayer caster,Vec3 from,Vec3 to) {
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.ANY,caster))
                .getType()==HitResult.Type.MISS;
    }
}
