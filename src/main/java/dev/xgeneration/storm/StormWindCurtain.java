package dev.xgeneration.storm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A server-owned held projectile curtain. It is a surface, not an entity or block. */
final class StormWindCurtain {
    // DURATION is the reference length used by the authored opening motion, not a hold cap.
    static final int DURATION=20, LEASE_TICKS=12, COST=12;
    private static final int REARM_TICKS=8, DRAIN_STEP=5, DRAIN_COST=2;
    static final double HALF_WIDTH=1.28, MIN_HEIGHT=.12, MAX_HEIGHT=2.15;
    static final double CENTER_DEPTH=1.28, EDGE_INSET=.42;
    private static final double CURVE=EDGE_INSET/(HALF_WIDTH*HALF_WIDTH);
    private static final double EPSILON=.00001;
    private static final int MAX_CANDIDATES=24;
    private static final EntityTypeTest<Entity,AbstractArrow> ARROWS=EntityTypeTest.forClass(AbstractArrow.class);
    // A bounced projectile never skims through (and charges) multiple curtains.
    private static final Set<AbstractArrow> BENT=Collections.newSetFromMap(new WeakHashMap<>());
    private boolean active,pressed;
    private long expires,nextAt,nextDrain,nextSound;

    static double depth(double side) { return depth(side,HALF_WIDTH); }
    static double depth(double side,double halfWidth) { return CENTER_DEPTH-EDGE_INSET*side*side/(halfWidth*halfWidth); }
    static double halfWidth(boolean upgraded) { return upgraded ? 1.68 : HALF_WIDTH; }

    int ticks(long now) { return active ? (int)Math.max(0,Math.min(LEASE_TICKS,expires-now)) : 0; }

    boolean start(ServerPlayer owner,long now) {
        if (pressed) return false;
        // Even a denied press must release before trying again. KEEP cannot create a new shield.
        pressed=true;
        if (now<nextAt || owner.containerMenu!=owner.inventoryMenu || !StormEnergy.spend(owner,COST)) return false;
        active=true;
        expires=now+LEASE_TICKS;
        nextDrain=now+(StormProgression.isLevelTwo(owner) ? 7 : DRAIN_STEP);
        nextSound=now;
        StormWindFeedback.curtainStart(owner);
        return true;
    }

    void keep(long now) {
        if (pressed && ticks(now)>0) expires=now+LEASE_TICKS;
    }

    boolean release(ServerPlayer owner,long now) {
        pressed=false;
        return stop(owner,now);
    }

    boolean stop(ServerPlayer owner,long now) {
        if (!active) return false;
        active=false;
        expires=0;
        nextAt=now+REARM_TICKS;
        StormWindFeedback.curtainStop(owner);
        return true;
    }

    void clear() {
        active=pressed=false;
        expires=0;
    }

    private boolean maintain(ServerPlayer owner,long now) {
        if (!active) return false;
        if (ticks(now)==0 || !pressed || owner.containerMenu!=owner.inventoryMenu) {
            stop(owner,now);
            return false;
        }
        if (now>=nextDrain) {
            if (!StormEnergy.spend(owner,DRAIN_COST)) {
                stop(owner,now);
                return false;
            }
            nextDrain=now+(StormProgression.isLevelTwo(owner) ? 7 : DRAIN_STEP);
        }
        return true;
    }

    void tick(ServerPlayer owner,long now) {
        if (!maintain(owner,now)) return;
        var frame=Frame.from(owner);
        Vec3 center=frame.origin.add(frame.forward.scale(CENTER_DEPTH));
        // The impact listener backs up this bounded early query for unusually fast direct hits.
        AABB area=new AABB(center,center).inflate(4.5,3.3,4.5);
        var arrows=new ArrayList<AbstractArrow>(MAX_CANDIDATES);
        owner.serverLevel().getEntities(ARROWS,area,arrow->incoming(owner,arrow)
                && frame.cross(arrow.position(),arrow.getDeltaMovement())!=null,arrows,MAX_CANDIDATES);
        for (var arrow:arrows) intercept(owner,frame,arrow,now);
    }

    boolean interceptImpact(ServerPlayer owner,AbstractArrow arrow,long now) {
        return maintain(owner,now) && intercept(owner,Frame.from(owner),arrow,now);
    }

    private boolean intercept(ServerPlayer owner,Frame frame,AbstractArrow arrow,long now) {
        if (!incoming(owner,arrow)) return false;
        Vec3 old=arrow.getDeltaMovement();
        Vec3 from=arrow.position(),at=frame.cross(from,old);
        if (at==null || owner.serverLevel().clip(new ClipContext(from,at,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,arrow)).getType()!=HitResult.Type.MISS) return false;

        double lateral=old.dot(frame.left),side=at.subtract(frame.origin).dot(frame.left);
        double sign=Math.abs(lateral)>EPSILON ? Math.copySign(1,lateral)
                : Math.abs(side)>.035 ? Math.copySign(1,side) : (arrow.getId()&1)==0 ? 1 : -1;
        double pace=Math.max(.32,Math.min(.96,old.length()*.58));
        // Send arrows along the tangent in a compatible lateral direction. No outward
        // normal component and no targeting the shooter; preserve downward/upward sign.
        Vec3 bent=frame.left.scale(sign*pace).add(0,Math.max(-.24,Math.min(.24,old.y*.35)),0);
        BENT.add(arrow);
        arrow.setPos(at.add(frame.forward.scale(.055)));
        arrow.setDeltaMovement(bent);
        arrow.hasImpulse=true;
        arrow.hurtMarked=true;
        if (now>=nextSound) {
            nextSound=now+5;
            StormWindFeedback.curtainBlock(owner.serverLevel(),at,bent);
        }
        return true;
    }

    private static boolean incoming(ServerPlayer owner,AbstractArrow arrow) {
        if (!arrow.isAlive() || arrow.isNoPhysics() || arrow.shakeTime>0 || BENT.contains(arrow)) return false;
        Vec3 velocity=arrow.getDeltaMovement();
        double speed=velocity.lengthSqr();
        if (!(speed>.0064) || !Double.isFinite(speed)) return false;
        Entity shooter=arrow.getOwner();
        return shooter!=owner && (shooter==null || !owner.isAlliedTo(shooter))
                && !(shooter instanceof TamableAnimal pet && pet.isOwnedBy(owner))
                && (!(shooter instanceof Player player) || (!player.isCreative() && owner.canHarmPlayer(player)));
    }

    private record Frame(Vec3 origin,Vec3 forward,Vec3 left,double width) {
        static Frame from(ServerPlayer owner) {
            Vec3 forward=Vec3.directionFromRotation(0,owner.getYRot());
            return new Frame(owner.position(),forward,new Vec3(forward.z,0,-forward.x),
                    halfWidth(StormProgression.isLevelTwo(owner)));
        }

        Vec3 cross(Vec3 from,Vec3 velocity) {
            double normal=velocity.dot(forward);
            if (!(normal<-.045)) return null;
            Vec3 offset=from.subtract(origin);
            double side=offset.dot(left),sideSpeed=velocity.dot(left);
            // Solve plane-distance polynomial for the entering intersection with the curved surface.
            double curve=EDGE_INSET/(width*width);
            double c=offset.dot(forward)-depth(side,width);
            double a=curve*sideSpeed*sideSpeed;
            double b=normal+2*curve*side*sideSpeed;
            if (!(c>=0)) return null;
            double t;
            if (a<EPSILON) {
                if (!(b<-EPSILON)) return null;
                t=-c/b;
            } else {
                double disc=b*b-4*a*c;
                if (!(b<0 && disc>EPSILON)) return null;
                t=2*c/(-b+Math.sqrt(disc));
            }
            if (!(t>=0 && t<=1)) return null;
            double u=side+sideSpeed*t,y=offset.y+velocity.y*t;
            if (!(Math.abs(u)<=width && y>=MIN_HEIGHT && y<=MAX_HEIGHT)) return null;
            return from.add(velocity.scale(t));
        }
    }
}
