package dev.xgeneration.angel;

import com.google.common.collect.MapMaker;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Server-owned short, straight character dash; normal world/body collision, no target steering or teleport. */
public final class AngelDashMotion {
    private AngelDashMotion() {}
    private static final double EPS=.0001;
    private static final Map<ServerPlayer,Run> RUNS=new MapMaker().weakKeys().makeMap();
    public record Plan(Vec3 direction,double range,double speed){}
    public record Step(Vec3 pos,LivingEntity hit,boolean blocked,boolean done,long token,double speed){}
    private static final class Run {
        final ServerLevel level;final Plan plan;final long token;final long created;
        Vec3 last;double left;long tick=Long.MIN_VALUE,ended=Long.MIN_VALUE;
        Run(ServerPlayer p,Plan plan,long token){
            this.plan=plan;this.token=token;level=p.serverLevel();created=level.getGameTime();last=p.position();left=plan.range;
        }
    }

    /** Server derives all parameters; no distance, aim target, momentum or boost is accepted from the owner. */
    public static Plan plan(Vec3 look,int heldTicks) {
        double n=look.length();
        if(!Double.isFinite(n)||n<1e-7)throw new IllegalArgumentException("Invalid Angel dash heading");
        double f=Math.min(AngelCombat.MAX_CHARGE,Math.max(0,heldTicks))/(double)AngelCombat.MAX_CHARGE;
        return new Plan(look.scale(1/n),11.0+11.5*f,1.65+.35*f);
    }
    public static Plan start(ServerPlayer p,int heldTicks,long token){
        Plan plan=plan(p.getLookAngle(),heldTicks);
        RUNS.put(p,new Run(p,plan,token));
        return plan;
    }
    /** At most one movement, bounded by the server tick budget. The caller handles damage and cue delivery. */
    public static Step step(ServerPlayer p,Predicate<LivingEntity> eligible) {
        Run r=RUNS.get(p);Vec3 pos=p.position();
        if(r==null)return new Step(pos,null,false,true,0,0);
        long now=p.serverLevel().getGameTime();
        if(r.ended!=Long.MIN_VALUE || !valid(p,r) || now-r.created>18 || pos.distanceToSqr(r.last)>.09) {
            end(p,r);return new Step(pos,null,false,true,r.token,0);
        }
        if(r.tick==now)return new Step(pos,null,false,false,r.token,0);
        r.tick=now; double requested=Math.min(r.left,r.plan.speed);Vec3 delta=r.plan.direction.scale(requested);
        AABB body=p.getBoundingBox(), sweep=body.expandTowards(delta);
        // Never force-load terrain; world border and solid voxel shapes win ties with targets.
        if(!r.level.hasChunksAt(BlockPos.containing(sweep.minX,sweep.minY,sweep.minZ),BlockPos.containing(sweep.maxX,sweep.maxY,sweep.maxZ))){
            end(p,r);return new Step(pos,null,false,true,r.token,0);
        }
        double block=Double.POSITIVE_INFINITY;
        var border=r.level.getWorldBorder();
        if(delta.x>EPS)block=Math.min(block,(border.getMaxX()-body.maxX)/delta.x);
        if(delta.x< -EPS)block=Math.min(block,(border.getMinX()-body.minX)/delta.x);
        if(delta.z>EPS)block=Math.min(block,(border.getMaxZ()-body.maxZ)/delta.z);
        if(delta.z< -EPS)block=Math.min(block,(border.getMinZ()-body.minZ)/delta.z);
        Vec3 center=body.getCenter();double hx=body.getXsize()*.5,hy=body.getYsize()*.5,hz=body.getZsize()*.5;
        for(VoxelShape shape:r.level.getBlockCollisions(p,sweep.inflate(EPS))){
            for(AABB box:shape.toAabbs()){
                block=Math.min(block,contact(center,delta,box.inflate(hx,hy,hz)));
            }
        }
        boolean wall=block<=1;double limit=Math.min(1,Math.max(0,block));LivingEntity hit=null;
        for(LivingEntity e:r.level.getEntitiesOfClass(LivingEntity.class,sweep.inflate(EPS),v->v!=p&&eligible.test(v))){
            AABB bounds=e.getBoundingBox();
            if(body.intersects(bounds)&&bounds.getCenter().subtract(center).dot(delta)<0)continue;
            double t=contact(center,delta,bounds.inflate(hx,hy,hz));
            if(t>=0 && t<=1 && t<block-1e-7 && (t<limit || t==limit&&(hit==null||e.getId()<hit.getId()))){
                limit=t;hit=e;
            }
        }
        Vec3 wanted=delta.scale(Math.max(0,limit-(wall||hit!=null?EPS/requested:0)));
        if(wanted.lengthSqr()>1e-12)p.move(MoverType.SELF,wanted);
        Vec3 actual=p.position().subtract(pos); double moved=actual.length();
        // An obstruction/movement restriction introduced after the sweep beats a preselected target.
        boolean clipped=actual.distanceToSqr(wanted)>1e-6;
        if(clipped)hit=null;
        r.last=p.position();r.left=Math.max(0,r.left-moved);
        p.setDeltaMovement(Vec3.ZERO);p.fallDistance=0;
        if(p.connection!=null)p.connection.resetPosition();
        boolean done=clipped||hit!=null||wall||r.left<EPS*2;
        if(done)end(p,r);
        return new Step(p.position(),hit,clipped||wall&&hit==null,done,r.token,hit!=null?r.plan.speed:moved);
    }
    /** Entry fraction for translating a point into an obstacle already expanded by body half extents. */
    static double contact(Vec3 origin,Vec3 step,AABB box) {
        double near=0,far=1;
        for(int k=0;k<3;k++){
            double p=k==0?origin.x:k==1?origin.y:origin.z,v=k==0?step.x:k==1?step.y:step.z;
            double lo=k==0?box.minX:k==1?box.minY:box.minZ,hi=k==0?box.maxX:k==1?box.maxY:box.maxZ;
            if(Math.abs(v)<1e-12){if(p<=lo+1e-8||p>=hi-1e-8)return Double.POSITIVE_INFINITY; continue;}
            double a=(lo-p)/v,b=(hi-p)/v;
            near=Math.max(near,Math.min(a,b));far=Math.min(far,Math.max(a,b));
            if(near>far||far<=1e-8)return Double.POSITIVE_INFINITY;
        }
        return near;
    }

    private static boolean valid(ServerPlayer p,Run r){return p.isAlive()&&!p.isRemoved()&&p.serverLevel()==r.level&&!p.isPassenger();}
    private static void end(ServerPlayer p,Run r){
        if(!valid(p,r)){RUNS.remove(p);return;}
        if(r.ended==Long.MIN_VALUE)r.ended=r.level.getGameTime();
    }
    public static void stop(ServerPlayer p){Run r=RUNS.get(p);if(r!=null)end(p,r);}
    /** While the server owns this short action, queued vanilla position packets cannot inject or undo a step. */
    public static boolean guardsPosition(ServerPlayer p) {
        Run r=RUNS.get(p);if(r==null)return false;
        long now=p.serverLevel().getGameTime();
        if(!valid(p,r)||now<r.created||now-r.created>50||r.ended!=Long.MIN_VALUE&&now-r.ended>25){RUNS.remove(p);return false;}
        return true;
    }
    /** ACK only releases the final fence, never starts, extends or otherwise alters an attack. */
    public static void ack(ServerPlayer p,long token){Run r=RUNS.get(p);if(r!=null&&r.ended!=Long.MIN_VALUE&&r.token==token){
        RUNS.remove(p);if(p.connection!=null)p.connection.resetPosition();
    }}
}
