package dev.xgeneration.storm;

import java.util.Set;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.phys.AABB;

/** Collision-checked movement of regular Storm flight, independent of client steering. */
final class StormRechargeTravel {
    private static final Set<RelativeMovement> KEEP_VIEW=Set.of(RelativeMovement.Y_ROT,RelativeMovement.X_ROT);
    private static final double EPS=1.0e-5, MAX_STEP=2.15;
    enum Progress { MOVING, ARRIVED, BLOCKED }

    private StormRechargeTravel() {}

    static boolean clearRoute(ServerPlayer player,double targetY) {
        if(!validStartHeight(player,player.getY()) || !Double.isFinite(targetY)
                || targetY<player.level().getMinBuildHeight()+1
                || targetY>=player.level().getMaxBuildHeight()-3) return false;
        // Also make sure the feet and the space up to the cloud deck are clear at rest.
        return clear(player,standBox(player).expandTowards(0,targetY-player.getY(),0))
                && openDeck(player,targetY);
    }

    static Progress step(ServerPlayer player,double targetY,long age) {
        double y=player.getY();
        if(!validStartHeight(player,y) || !Double.isFinite(targetY))return Progress.BLOCKED;
        double remaining=Math.abs(targetY-y);
        if(remaining<EPS)return openDeck(player,targetY) ? Progress.ARRIVED : Progress.BLOCKED;
        double speed=Math.min(MAX_STEP,Math.min(.30+.20*age,.32+.55*Math.sqrt(remaining)));
        double step=Math.copySign(Math.min(remaining,speed),targetY-y);
        double nextY=remaining<=speed ? targetY : y+step;
        // Recheck each swept step against blocks and fluids that changed since takeoff.
        if(!clear(player,standBox(player).expandTowards(0,nextY-y,0))
                || (nextY==targetY && !openDeck(player,targetY))) return Progress.BLOCKED;
        player.setOnGround(false);
        player.resetFallDistance();
        player.connection.teleport(player.getX(),nextY,player.getZ(),player.getYRot(),player.getXRot(),KEEP_VIEW);
        return nextY==targetY ? Progress.ARRIVED : Progress.MOVING;
    }

    private static boolean validStartHeight(ServerPlayer player,double y) {
        // Bound route scans even after administrative teleports beyond the build volume.
        return Double.isFinite(y) && y>=player.level().getMinBuildHeight()-8
                && y<=player.level().getMaxBuildHeight()+64;
    }

    private static AABB standBox(ServerPlayer player) {
        AABB standing=player.getDimensions(Pose.STANDING).makeBoundingBox(player.position());
        AABB current=player.getBoundingBox();
        return new AABB(Math.min(standing.minX,current.minX),Math.min(standing.minY,current.minY),
                Math.min(standing.minZ,current.minZ),Math.max(standing.maxX,current.maxX),
                Math.max(standing.maxY,current.maxY),Math.max(standing.maxZ,current.maxZ));
    }

    private static boolean openDeck(ServerPlayer player,double targetY) {
        AABB at=standBox(player).move(0,targetY-player.getY(),0).expandTowards(0,-.16,0);
        double extend=Math.max(0,Storm.RECHARGE_CLOUD_HEIGHT-at.maxY);
        return clear(player,at.expandTowards(0,extend,0));
    }

    private static boolean clear(ServerPlayer player,AABB swept) {
        // Floor contact at takeoff is normal; ignore exact faces but not real obstacles.
        AABB bounds=swept.deflate(EPS);
        return !player.level().getBlockCollisions(player,bounds).iterator().hasNext()
                && player.level().getBlockStates(bounds).noneMatch(b->!b.getFluidState().isEmpty());
    }
}
