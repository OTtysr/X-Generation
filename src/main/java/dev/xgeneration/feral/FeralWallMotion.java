package dev.xgeneration.feral;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Geometry and paths use real voxel collision shapes, never a guessed full cube. */
final class FeralWallMotion {
    static final double BRAKE_THRESHOLD=.38;
    private FeralWallMotion() {}

    static boolean fangClimbing(Player p){
        return FangCombat.canSlash(p);
    }

    static boolean beastClimbing(Player p){
        return !fangClimbing(p) && dev.xgeneration.beast.Beast.appearance(p);
    }

    static double climbTarget(boolean fang,boolean climbing,boolean descending){
        return (descending?-.132:climbing?.191:0)*(fang?1.4:1);
    }

    static double sidewaysTarget(boolean fang,boolean beast,int sideways){
        return sideways*(fang?.115*1.4:beast?.149:.115);
    }

    static boolean eligible(Player p) {
        return (fangClimbing(p)||FeralAbility.clawsOut(p)||dev.xgeneration.beast.Beast.canUseWall(p)) && !p.getAbilities().flying && !p.isFallFlying() && !p.isPassenger()
            && !p.onClimbable() && !p.isInWater() && !p.isInLava();
    }

    static Direction wall(Player p) {
        if(!eligible(p))return null;
        return wall(p,null);
    }

    static Direction wall(Player p,Direction preferred) {
        if(!eligible(p))return null;
        Direction facing=p.getDirection();
        Vec3 view=p.getLookAngle();
        for(Direction d:new Direction[]{preferred,facing,facing.getClockWise(),facing.getCounterClockWise()}) {
            if(d==null)continue;
            boolean heldByBeast=d==preferred&&beastClimbing(p);
            if(!heldByBeast&&d!=facing&&view.x*d.getStepX()+view.z*d.getStepZ()<.36)continue;
            if(stillAgainst(p,d))return d;
        }
        return null;
    }

    static boolean stillAgainst(Player p,Direction face) {
        if(face==null||!eligible(p))return false;
        var box=p.getBoundingBox();
        var mid=new AABB(box.minX+.025,box.minY+.15,box.minZ+.025,box.maxX-.025,box.minY+1.42,box.maxZ-.025);
        return solid(p,mid.move(face.getStepX()*.24,0,face.getStepZ()*.24));
    }

    static double brakeStep(double speed){
        // Keep the incoming momentum for the first contact, then shed it over
        // several ticks. Starting from a higher fall always means a longer skid.
        return Math.max(0,speed*.81-.052);
    }

    private static boolean solid(Player p,AABB box) {
        return p.level().getBlockCollisions(p,box).iterator().hasNext();
    }

    record Ledge(Direction direction,double x,double y,double z) {}

    static Ledge findLedge(Player p,Direction dir) {
        if(dir==null)return null;
        var body=p.getBoundingBox();
        var side=dir.getClockWise();
        // Counter corners and gaps with a very small lateral search, never a long snap.
        for(double sideOffset:new double[]{0,-.18,.18}) {
            double dx=dir.getStepX()*.72+side.getStepX()*sideOffset;
            double dz=dir.getStepZ()*.72+side.getStepZ()*sideOffset;
            var target=body.move(dx,0,dz);
            var scan=new AABB(target.minX,target.minY+.10,target.minZ,target.maxX,target.minY+.92,target.maxZ);
            double top=-Double.MAX_VALUE;
            for(var shape:p.level().getBlockCollisions(p,scan))
                for(AABB piece:shape.toAabbs())
                    if(piece.maxY>p.getY()+.10 && piece.maxY<=p.getY()+.90)top=Math.max(top,piece.maxY);
            if(top< p.getY())continue;
            double rise=top+.035-p.getY();
            if(!clear(p,body,0,rise,0) || !clear(p,body.move(0,rise,0),dx,0,dz))continue;
            if(!supported(p,target,top) || !twoGrips(p,dir,side,top,p.getX()+side.getStepX()*sideOffset,p.getZ()+side.getStepZ()*sideOffset))continue;
            return new Ledge(dir,p.getX()+dx,top+.035,p.getZ()+dz);
        }
        return null;
    }

    private static boolean twoGrips(Player p,Direction face,Direction side,double top,double x,double z) {
        double front=p.getBbWidth()*.5+.09;
        for(double hand:new double[]{-.19,.19}){
            double gx=x+face.getStepX()*front+side.getStepX()*hand;
            double gz=z+face.getStepZ()*front+side.getStepZ()*hand;
            // Each palm needs a real piece of wall immediately below the edge.
            if(!solid(p,new AABB(gx-.075,top-.23,gz-.075,gx+.075,top-.035,gz+.075)))return false;
        }
        return true;
    }

    private static boolean supported(Player p,AABB landing,double top) {
        for(double x:new double[]{landing.minX+.065,landing.maxX-.065})
            for(double z:new double[]{landing.minZ+.065,landing.maxZ-.065})
                if(!solid(p,new AABB(x-.025,top-.08,z-.025,x+.025,top+.003,z+.025)))return false;
        return true;
    }

    private static boolean clear(Player p,AABB origin,double x,double y,double z) {
        for(int i=1;i<=4;i++)if(!p.level().noCollision(p,origin.move(x*i*.25,y*i*.25,z*i*.25)))return false;
        return true;
    }

    static boolean mantle(Player p,Ledge target) {
        var body=p.getBoundingBox();
        double dx=target.x-p.getX(),dz=target.z-p.getZ(),dy=target.y-p.getY();
        double speed=fangClimbing(p)?1.4:1;
        if(dy>.012 && p.getY()<target.y-.012){
            double y=Math.min(dy+.013,(.075+dy*.36)*speed);
            if(!clear(p,body,0,y,0))return false;
            p.setDeltaMovement(0,y,0);
            return true;
        }
        double distance=Math.sqrt(dx*dx+dz*dz);
        if(distance<.075)return false;
        if(!supported(p,body.move(dx,0,dz),target.y-.035))return false;
        double step=Math.min(distance,(.075+distance*.23)*speed)/distance;
        if(!clear(p,body,dx*step,0,dz*step))return false;
        p.setDeltaMovement(dx*step,Math.max(.015,Math.min(.085,dy+.045)),dz*step);
        return true;
    }

    static void grip(Player p,Direction wall,double climbSpeed,double sidewaysSpeed) {
        var tangent=wall.getClockWise();
        double push=.075;
        double lateral=sidewaysSpeed;
        double y=climbSpeed;
        p.setDeltaMovement(new Vec3(wall.getStepX()*push+tangent.getStepX()*lateral,
            y,wall.getStepZ()*push+tangent.getStepZ()*lateral));
        p.resetFallDistance();
    }
}
