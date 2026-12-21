package dev.xgeneration.sunspot;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Predicate;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class SolarAim {
    private SolarAim(){}
    static final float MAX_SPLIT=2.5f;
    static final float MAX_MANUAL=1f; // Normalized turn: 1 is directly sideways (90 degrees per hand).
    static final float EDGE=1.45f;
    private static final double TRACK_SLOPE=.64;
    private static final Vec3 UP=new Vec3(0,1,0);
    record Ray(Vec3 direction,int target,boolean allowed){}
    record Plan(Ray left,Ray right,int shareableTarget,boolean manualRightHit){
        Plan(Ray left,Ray right,int shareableTarget){this(left,right,shareableTarget,false);}
        Plan(Ray left,Ray right){this(left,right,-1);}
        Ray ray(int slot){return slot==0?left:right;}
        int allowed(){return (left.allowed?SolarFire.LEFT:0)|(right.allowed?SolarFire.RIGHT:0);}
        boolean locked(){return left.target>=0||right.target>=0;}
        boolean shared(){return left.target>=0 && left.target==right.target;}
    }
    private record Candidate(int id,Vec3 direction,double x,double score){}
    static float radius(float focus){return 34f-25f*focus;}
    static Vec3 screenRight(float yaw){return Vec3.directionFromRotation(0,yaw+90);}
    static Vec3 rayRight(Vec3 look,float yaw){
        var right=look.cross(UP);
        return right.lengthSqr()<1e-6?screenRight(yaw):right.normalize();
    }
    static Vec3 manual(Vec3 look,float yaw,int slot,float turn){
        Vec3 side=screenRight(yaw).scale(slot==0?-1:1);
        if(turn>=MAX_MANUAL)return side;
        double angle=turn*Math.PI*.5;
        return look.scale(Math.cos(angle)).add(side.scale(Math.sin(angle))).normalize();
    }
    static Vec3 point(LivingEntity target,float partial){
        return target.getPosition(partial).add(0,target.getBbHeight()*.55,0);
    }
    static Vec3 liveDirection(Player p,int slot,float partial,SolarFire.JetAim aim){
        Vec3 view=p.getViewVector(partial);
        if(aim==null)return view;
        if(aim.manualSlope()>=0)return manual(view,p.getViewYRot(partial),slot,aim.manualSlope());
        if(p.level().getEntity(aim.target()) instanceof LivingEntity target){
            Vec3 delta=point(target,partial).subtract(p.getEyePosition(partial));
            if(delta.lengthSqr()>=1e-6)return delta.normalize();
        }
        return aim.direction();
    }
    static boolean eligible(Player p, LivingEntity e){
        return e!=p && e.isAlive() && !e.isSpectator() && e.isPickable() && !p.isAlliedTo(e)
                && (!(e instanceof Player other) || p.canHarmPlayer(other));
    }
    static Plan resolve(Player p,float focus,boolean tracking,boolean dual,float split,float slope,int requested,int hintL,int hintR){
        return resolve(p,focus,tracking,dual,split,slope,requested,hintL,hintR,null);
    }

    /** Only the local client has a viewport. On the server, equal hints request a shared lock. */
    static Plan resolve(Player p,float focus,boolean tracking,boolean dual,float split,float slope,int requested,int hintL,int hintR,
                        Predicate<LivingEntity> viewport){
        Vec3 look=p.getLookAngle();
        if(!tracking){
            // Both hands share the configured angle; the input mask decides which actually fires.
            float offset=slope;
            Vec3 left=manual(look,p.getYRot(),0,offset),right=manual(look,p.getYRot(),1,offset);
            boolean free=split>=1 && offset>0;
            boolean leftHit=free||SolarFire.hasTarget(p,left,focus);
            boolean rightHit=free||(offset==0?leftHit:SolarFire.hasTarget(p,right,focus));
            // An empty cone can still fire at wide split, but that is not a target cue.
            // Only the HUD asks for an extra physical check in that mode.
            boolean manualRightHit=viewport!=null
                    && (!free?rightHit:(requested&SolarFire.RIGHT)==0 && SolarFire.hasTarget(p,right,focus));
            if(requested!=0){
                leftHit&=(requested&SolarFire.LEFT)!=0;
                rightHit&=(requested&SolarFire.RIGHT)!=0;
            }
            return new Plan(new Ray(left,-1,leftHit),new Ray(right,-1,rightHit),-1,manualRightHit);
        }
        Vec3 eye=p.getEyePosition(),right=screenRight(p.getYRot()),up=right.cross(look);
        double reach=SolarFire.range(focus);
        var candidates=new ArrayList<Candidate>();
        double cone=dual?1.0:TRACK_SLOPE;
        var bounds=new AABB(eye,eye.add(look.scale(reach))).inflate(reach*cone+1);
        for(var entity:p.level().getEntitiesOfClass(LivingEntity.class,bounds,
                e->eligible(p,e) && e.isAttackable() && !e.isInvisibleTo(p) && !e.isAlliedTo(p))){
            Vec3 at=point(entity,1f),delta=at.subtract(eye);
            double depth=delta.dot(look);
            if(depth<=.001 || delta.lengthSqr()>reach*reach)continue;
            double x=delta.dot(right)/depth,y=delta.dot(up)/depth;
            if(x*x+y*y>cone*cone || (viewport!=null && !viewport.test(entity)))continue;
            var clip=p.level().clip(new ClipContext(eye,at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if(clip.getType()!=HitResult.Type.MISS)continue;
            candidates.add(new Candidate(entity.getId(),delta.normalize(),x,x*x+y*y+delta.lengthSqr()/reach/reach*.015));
        }
        // A single visible target is reachable by either trigger, regardless of screen side.
        // The firing mask still determines the actual emitters and energy cost.
        Candidate shareable=dual && viewport!=null && candidates.size()==1?candidates.get(0):null;
        int shareableTarget=shareable==null?-1:shareable.id;
        if(dual && requested!=0){
            Candidate shared=shareable;
            if(viewport==null && hintL>=0 && hintL==hintR){
                // A hint cannot add a target: this is the server's physical candidate list.
                for(var c:candidates)if(c.id==hintL){shared=c;break;}
            }
            if(shared!=null){
                Ray locked=ray(shared,look);
                return new Plan(locked,locked,shareableTarget);
            }
        }
        candidates.sort(Comparator.comparingDouble(Candidate::score).thenComparingInt(Candidate::id));
        Candidate a=pick(candidates,hintL,true),b=pick(candidates,hintR,false);
        if(!dual){
            if(requested==SolarFire.LEFT)b=null;
            else a=null; // Idle and ordinary single-ring presentation default to the right hand.
        }
        return new Plan(ray(a,look),ray(b,look),shareableTarget);
    }
    private static Candidate pick(ArrayList<Candidate> candidates,int id,boolean left){
        Candidate first=null;
        for(var c:candidates){
            // In the ordinary split assignment, a perfectly centered target goes right.
            if((c.x<0)!=left)continue;
            if(c.id==id)return c;
            if(first==null)first=c;
        }
        return first;
    }
    private static Ray ray(Candidate c,Vec3 fallback){
        return c==null?new Ray(fallback,-1,false):new Ray(c.direction,c.id,true);
    }
}
