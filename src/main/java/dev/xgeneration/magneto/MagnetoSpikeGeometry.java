package dev.xgeneration.magneto;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Shared body-ring locations and crosshair-plane impact distribution. Every position denotes a tip. */
public final class MagnetoSpikeGeometry {
    private MagnetoSpikeGeometry(){}
    private static final double TAU=2*Math.PI;
    public static int pieceMass(int total,int index,int count){
        if(total<1||count<1||count>5||index<0||index>=count)return 0;
        return total/count+(index<total%count?1:0);
    }
    public static double range(int mass){return 16+Math.min(600,Math.max(0,mass))*.01;}
    private static Vec3 right(float yaw){
        double a=Math.toRadians(yaw);return new Vec3(-Math.cos(a),0,-Math.sin(a));
    }
    public static Vec3 orbitCenter(LivingEntity actor,float partial){
        return actor.getPosition(partial).add(0,actor.getBbHeight()*.72,0);
    }
    // Hash only the identity/formation/lane. Game time, frame rate and camera position cannot jitter a live shape.
    private static long mix(long n){
        n=(n^(n>>>30))*0xbf58476d1ce4e5b9L;
        n=(n^(n>>>27))*0x94d049bb133111ebL;
        return n^(n>>>31);
    }
    private static double sample(long seed,int i){return (mix(seed+i*0x9e3779b97f4a7c15L)>>>11)*0x1.0p-53;}
    private static long actorSeed(LivingEntity actor,long formation){
        var u=actor.getUUID();return mix(formation^u.getMostSignificantBits()^Long.rotateLeft(u.getLeastSignificantBits(),21));
    }
    // Stable thin cylinder, not a single flat hoop. The angular and vertical strata keep up to five
    // pieces visibly separate; global azimuth, local jitter, height tier and radius all vary per formation.
    private static Vec3 slot(Vec3 feet,double h,float yaw,int i,int n,long seed,double turn,double lift){
        n=Mth.clamp(n,1,5);i=Mth.clamp(i,0,n-1);
        double slotAngle=TAU/n;
        double global=sample(seed,0)*TAU;
        double jitter=(sample(seed,4+i*5)-.5)*.38;
        double theta=global+(i+jitter)*slotAngle+turn;
        double radius=1.10+.30*sample(seed,5+i*5);
        int offset=Math.min(n-1,(int)(sample(seed,1)*n));
        int tier=Math.floorMod(offset+(sample(seed,2)<.5?i:-i),n);
        double fraction=(tier+.13+.74*sample(seed,6+i*5))/n;
        double height=h*(.48+.76*fraction)+lift;
        double y=Math.toRadians(yaw);
        return feet.add(0,height,0).add(right(yaw).scale(radius*Math.cos(theta)))
            .add(-Math.sin(y)*radius*Math.sin(theta),0,Math.cos(y)*radius*Math.sin(theta));
    }
    public static Vec3 orbitTip(Vec3 feet,double height,float yaw,int i,int count){
        return slot(feet,height,yaw,i,count,0L,0,0);
    }
    // Do not force-load a neighboring column for a wall check or render a tip through the world border.
    private static Vec3 safeLoaded(Level w,Vec3 start,Vec3 to){
        var delta=to.subtract(start);double n=delta.length();if(n<1.e-8)return start;
        if(w instanceof ServerLevel sw)return MagneticGather.loadedEnd(sw,start,delta.scale(1/n),n);
        BlockPos unsafe=BlockGetter.traverseBlocks(start,to,w,(level,cell)->
            level.hasChunkAt(cell)&&level.getWorldBorder().isWithinBounds(cell)?null:cell.immutable(),level->null);
        if(unsafe==null)return to;
        var front=new AABB(unsafe).inflate(1.e-7).clip(start,to);
        return !w.hasChunkAt(BlockPos.containing(start))||!w.getWorldBorder().isWithinBounds(BlockPos.containing(start))||front.isEmpty()
            ?start:start.add(delta.scale(Math.max(0.,start.distanceTo(front.get())-.0001)/n));
    }
    public static Vec3 heldTip(LivingEntity actor,float partial,int i,int count){
        return heldTip(actor,partial,i,count,actor instanceof net.minecraft.server.level.ServerPlayer player
            ?MagnetoGatherFx.spikeSeed(player):0L);
    }
    public static Vec3 heldTip(LivingEntity actor,float partial,int i,int count,long formation){
        long seed=actorSeed(actor,formation);
        var feet=actor.getPosition(partial);
        float yaw=Mth.rotLerp(partial,actor.yBodyRotO,actor.yBodyRot);
        var eye=actor.getEyePosition(partial);
        var look=actor.getViewVector(partial).normalize();
        double height=actor.getBbHeight();
        // If a wall cuts the nominal slot, first try curved detours within its own sector instead
        // of pulling every obstructed needle into the player's face. All clients use the same order.
        double side=(sample(seed,7+i*5)<.5?-1:1)*Math.min(.38,TAU/Math.max(count,1)*.20);
        Vec3 best=eye;
        for(int attempt=0;attempt<8;attempt++){
            double turn=switch(attempt){case 1,3->side;case 2,4->-side;case 6->side*1.55;case 7->-side*1.55;default->0;};
            double lift=switch(attempt){case 3,4->.31;case 5->.48;case 6,7->-.22;default->0;};
            var candidate=slot(feet,height,yaw,i,count,seed,turn,lift);
            var safe=clipped(actor,eye,candidate);
            if(safe.distanceToSqr(eye)>best.distanceToSqr(eye))best=safe;
            if(safe.distanceToSqr(candidate)>.000001)continue;
            // Reserve the shaft as well as its tip; a tip in air with the entire rear in rock is not a valid slot.
            var rear=candidate.subtract(look.scale(.77));
            var box=new AABB(candidate,rear).inflate(.081);
            if(box.intersects(actor.getBoundingBox()))continue;
            if(!actor.level().getBlockCollisions(actor,box).iterator().hasNext())return candidate;
        }
        // No open slot in a confined tunnel. Remain on the visible, loaded side; never place behind a wall.
        return best;
    }
    private static Vec3 clipped(LivingEntity actor,Vec3 eye,Vec3 desired){
        Vec3 end=safeLoaded(actor.level(),eye,desired);
        if(eye.distanceToSqr(end)<1.e-8)return eye;
        var contact=actor.level().clip(new ClipContext(eye,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
        if(contact.getType()!=HitResult.Type.BLOCK)return end;
        Vec3 to=contact.getLocation().subtract(eye);double length=to.length();
        return length<.095?eye:eye.add(to.scale((length-.095)/length));
    }
    /** Range of the actual crosshair point: an occluding surface or pickable body stops the eye ray.
     * No lock-on; only the REAL per-piece sweep, from the ring around the caster, ever awards damage. */
    public static double aimDistance(LivingEntity actor,float partial,double maximum){
        Vec3 eye=actor.getEyePosition(partial),look=actor.getViewVector(partial).normalize();
        Vec3 limit=safeLoaded(actor.level(),eye,eye.add(look.scale(maximum)));
        if(eye.distanceToSqr(limit)<1.e-8)return 0.;
        Vec3 end=actor.level().clip(new ClipContext(eye,limit,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor)).getLocation();
        double min=eye.distanceToSqr(end);
        for(var b:actor.level().getEntities(actor,new AABB(eye,end).inflate(.01),e->e.isAlive()&&e.isPickable()
                &&!e.isSpectator()&&!(e instanceof ItemEntity)&&(e.getRootVehicle()!=actor.getRootVehicle()||e.canRiderInteract()))){
            var box=b.getBoundingBox();
            if(box.contains(eye))return 0.;
            var clip=box.clip(eye,end);
            if(clip.isPresent())min=Math.min(min,eye.distanceToSqr(clip.get()));
        }
        return Math.sqrt(min);
    }
    /** Pick uniformly spaced points in the plane perpendicular to the player's gaze, not world XZ.
     * A single spike aims dead center. With no crosshair target, sample the same disc at full range. */
    public static Vec3 volleyDirection(Vec3 origin,Vec3 eye,Vec3 look,float viewYaw,int index,int count,double aimDistance){
        Vec3 axis=look.normalize();
        if(axis.lengthSqr()<.99)return new Vec3(0,0,1);
        // Never aim back through the caster at point-blank range if a muzzle starts ahead of the reticle.
        double dist=Math.max(1.35,aimDistance);
        Vec3 target=eye.add(axis.scale(dist));
        if(count>1){
            Vec3 r=right(viewYaw);
            r=r.subtract(axis.scale(r.dot(axis))).normalize();
            if(r.lengthSqr()<.99)r=(Math.abs(axis.y)<.8?new Vec3(0,1,0):new Vec3(0,0,1)).cross(axis).normalize();
            Vec3 up=r.cross(axis).normalize();
            double theta=Math.toRadians(25)+TAU*index/count;
            double radius=Mth.clamp(dist*.042,.07,.90);
            target=target.add(r.scale(radius*Math.cos(theta))).add(up.scale(radius*Math.sin(theta)));
        }
        Vec3 dir=target.subtract(origin).normalize();
        return dir.lengthSqr()<.99?axis:dir;
    }
    public static float length(int mass){return (float)(.45+.35*Math.sqrt(Math.min(120,Math.max(0,mass))/120.));}
    public static float halfWidth(int mass){return (float)(.04+.057*Math.sqrt(Math.min(120,Math.max(0,mass))/120.));}
    static float damage(int mass,int priorTargets){
        float base=2.2f+4f*Math.min(120,Math.max(0,mass))/120f;
        return base*(priorTargets==0?1f:priorTargets==1?.70f:.45f);
    }
}
