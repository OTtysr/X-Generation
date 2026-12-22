package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.*;
import dev.xgeneration.magneto.MagnetoBlockEscrow.Shape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Actual block custody stays in persistent escrow; this transient controller owns only formation and input. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoBlockControl {
    private static final double EDGE=.495, RANGE=24;
    private static final Map<UUID,Group> GROUPS=new HashMap<>();
    private static final Map<ServerPlayer,Prefs> PREFS=new WeakHashMap<>();
    private static final Set<UUID> COMMITTING=new HashSet<>();

    private MagnetoBlockControl() {}
    private static final class Prefs {
        int width=3;
        long wheel=Long.MIN_VALUE, edge=Long.MIN_VALUE, chargeEdge=Long.MIN_VALUE, previewAt=Long.MIN_VALUE;
        boolean preview;
        Shape shape=Shape.CUBE;
        long sizingUntil=-1;
    }
    private record Member(MagnetoBlockEscrow.Piece piece,Vec3 offset,float hardness) {}
    private static final class Group {
        final UUID id=UUID.randomUUID();
        final ServerPlayer owner;
        final ServerLevel level;
        final List<Member> members;
        final Vec3 liftFrom,liftNormal;
        Vec3 center,velocity=Vec3.ZERO,followVelocity=Vec3.ZERO;
        boolean falling;
        final Set<UUID> contacts=new HashSet<>();
        boolean flying,returning;
        int age,power,returnDuration;
        final List<Vec3> path=new ArrayList<>();
        double[] pathLength;
        double meanRemaining,denseFraction,gravity;
        long chargeStart=-1, heartbeat=-1;
        double range,traveled;
        double distance=5;
        Group(ServerPlayer p,List<MagnetoBlockEscrow.Piece> pieces,Map<BlockPos,Float> hardness,Direction face){
            owner=p;level=p.serverLevel();liftNormal=new Vec3(face.getStepX(),face.getStepY(),face.getStepZ());
            Vec3 sum=Vec3.ZERO;
            for(var piece:pieces) sum=sum.add(Vec3.atCenterOf(piece.origin()));
            center=sum.scale(1d/pieces.size());liftFrom=center;
            members=new ArrayList<>(pieces.size());
            for(var piece:pieces){
                members.add(new Member(piece,Vec3.atCenterOf(piece.origin()).subtract(center),
                    hardness.getOrDefault(piece.origin(),piece.state().getDestroySpeed(level,piece.origin()))));
            }
            weigh();path.add(liftFrom);
        }
        void weigh(){
            meanRemaining=0;denseFraction=0;double integrity=0;
            for(var m:members){
                var p=m.piece;meanRemaining+=p.remaining();if(p.remaining()>60)denseFraction++;
                integrity+=p.remaining()/(double)Math.max(1,p.capacity());
            }
            int n=Math.max(1,members.size());meanRemaining/=n;denseFraction/=n;
            gravity=MagnetoControlMath.gravity(meanRemaining,denseFraction,integrity/n);
        }
    }
    private static Prefs prefs(ServerPlayer p){return PREFS.computeIfAbsent(p,unused->new Prefs());}
    public static boolean active(ServerPlayer p){return p!=null && GROUPS.containsKey(p.getUUID());}
    public static boolean isHolding(ServerPlayer p){return active(p) && !GROUPS.get(p.getUUID()).flying && !GROUPS.get(p.getUUID()).returning;}
    public static boolean isFlying(ServerPlayer p){return active(p) && GROUPS.get(p.getUUID()).flying;}
    public static boolean isFalling(ServerPlayer p){return isFlying(p) && GROUPS.get(p.getUUID()).falling;}
    public static boolean isReturning(ServerPlayer p){return active(p) && GROUPS.get(p.getUUID()).returning;}
    public static double gravityPerTick(ServerPlayer p){return active(p)?GROUPS.get(p.getUUID()).gravity:0;}
    public static int selectedWidth(ServerPlayer p){return MagnetoControlMath.width(prefs(p).width,MagnetoProgression.level(p));}
    public static int selectedCount(ServerPlayer p){return selectedWidth(p);} // public compatibility: selector detent
    public static int selectableCells(ServerPlayer p){return MagnetoBlockControlSync.previewSlots(selectedWidth(p),selectedShape(p)==Shape.SPHERE);}
    public static double distance(ServerPlayer p){return active(p)?GROUPS.get(p.getUUID()).distance:5;}
    public static List<Vec3> centers(ServerPlayer p){
        var g=GROUPS.get(p.getUUID());if(g==null)return List.of();
        return g.members.stream().map(m->g.center.add(m.offset)).toList();
    }
    static int unitCost(int remaining){return MagnetoControlMath.unitCost(remaining);}
    static int unitCost(int remaining,boolean natural){return natural?1:unitCost(remaining);}
    private static boolean available(ServerPlayer p){
        return p!=null && p.getServer()!=null && p.getServer().isSameThread() && !p.isSleeping()
            && MagnetoPreview.gatherAvailable(p) && !MagnetoPreview.isInterceptHeld(p);
    }
    private static boolean canPrepare(ServerPlayer p){
        return available(p) && !active(p) && !COMMITTING.contains(p.getUUID()) && MagnetoPreview.gatherHeld(p)
            && MagneticGather.heldMass(p)==0 && MagneticGather.activeFlight(p)==null
            && MagneticGather.remainingCooldown(p)==0 && MagneticGather.currentForm(p)!=MagnetoGatherOrbSync.Form.ORB_GATHERING;
    }
    private static boolean wheel(ServerPlayer p,int sign){
        if(sign!=1 && sign!=-1)return false;
        var pref=prefs(p);long now=p.serverLevel().getGameTime();
        if(pref.wheel==now)return false;
        pref.wheel=now;return true;
    }
    private static boolean edge(ServerPlayer p){
        var pref=prefs(p);long now=p.serverLevel().getGameTime();
        if(pref.edge==now)return false;
        pref.edge=now;return true;
    }
    public static Shape selectedShape(ServerPlayer p){return prefs(p).shape;}
    static boolean selecting(ServerPlayer p){
        return p.isShiftKeyDown() || prefs(p).sizingUntil>=p.serverLevel().getGameTime();
    }
    static void sizePreview(ServerPlayer p,boolean enabled){
        prefs(p).sizingUntil=enabled?p.serverLevel().getGameTime()+8:-1;
        if(!selecting(p))clearPreview(p);
    }
    static boolean adjustShape(ServerPlayer p,int sign){
        if(!canPrepare(p)||!p.isShiftKeyDown()||!wheel(p,sign))return false;
        var pref=prefs(p);
        pref.shape=pref.shape==Shape.CUBE?Shape.SPHERE:Shape.CUBE;
        preview(p,true);return true;
    }
    public static boolean adjustCount(ServerPlayer p,int sign){
        if(!canPrepare(p)||p.isShiftKeyDown()||!selecting(p)||!wheel(p,sign))return false;
        var pref=prefs(p);pref.width=MagnetoControlMath.width(selectedWidth(p)+2*sign,MagnetoProgression.level(p));
        preview(p,true);return true;
    }
    public static boolean adjustDistance(ServerPlayer p,int sign){
        if(!available(p)||!isHolding(p)||!wheel(p,sign))return false;
        var g=GROUPS.get(p.getUUID());
        g.distance=Mth.clamp(g.distance+sign,2,12);
        return true;
    }
    private static BlockHitResult target(ServerPlayer p){
        Vec3 eye=p.getEyePosition(),dir=p.getLookAngle().normalize();
        if(!Double.isFinite(eye.lengthSqr()+dir.lengthSqr())||dir.lengthSqr()<.9)return null;
        Vec3 end=MagneticGather.loadedEnd(p.serverLevel(),eye,dir,RANGE);
        var hit=p.serverLevel().clip(new ClipContext(eye,end,ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,p));
        return hit.getType()==HitResult.Type.BLOCK?hit:null;
    }
    /** Called only for native skill-two while crouching and not feeding an orb. */
    static void preview(ServerPlayer p,boolean force){
        if(!canPrepare(p)||!selecting(p)){clearPreview(p);return;}
        var pref=prefs(p);long now=p.serverLevel().getGameTime();
        if(!force && pref.preview && now-pref.previewAt<5)return;
        pref.preview=true;pref.previewAt=now;
        var hit=target(p);int width=selectedWidth(p),rank=MagnetoProgression.level(p);
        var candidates=hit==null?List.<BlockPos>of():MagnetoBlockEscrow.preview(p,hit.getBlockPos(),hit.getDirection(),width,rank,selectedShape(p));
        MagnetoBlockControlSync.preview(p,width,pref.shape==Shape.SPHERE,candidates);
    }
    static void clearPreview(ServerPlayer p){
        var pref=PREFS.get(p);if(pref==null||!pref.preview)return;
        pref.preview=false;
        MagnetoBlockControlSync.preview(p,0,List.of());
    }
    public static boolean grab(ServerPlayer p){
        if(!canPrepare(p)||!edge(p))return false;
        var hit=target(p);if(hit==null)return false;
        var pos=hit.getBlockPos();var face=hit.getDirection();
        int width=selectedWidth(p),rank=MagnetoProgression.level(p);
        var source=p.serverLevel();
        var preview=MagnetoBlockEscrow.preview(p,pos,face,width,rank,selectedShape(p));
        if(preview.isEmpty())return false;
        int estimate=0;var hardness=new HashMap<BlockPos,Float>();
        for(var cell:preview){
            hardness.put(cell,source.getBlockState(cell).getDestroySpeed(source,cell));
            var mass=MagneticBlockMass.peek(source,cell);
            boolean natural=mass.remaining()==0;
            if(natural)mass=MagneticBlockMass.peekNatural(source,cell);
            estimate+=unitCost(mass.remaining(),natural);
        }
        if(MagneticReserve.amount(p)<estimate)return false; // never remove a block just to test the balance
        if(!COMMITTING.add(p.getUUID()))return false;
        try {
            var pieces=MagnetoBlockEscrow.grab(p,pos,face,width,rank,selectedShape(p));
            if(pieces.isEmpty())return false;
            int cost=pieces.stream().mapToInt(piece->MagnetoBlockEscrow.energyCost(source,piece)).sum();
            if(p.serverLevel()!=source || !available(p) || active(p) || !MagnetoPreview.gatherHeld(p)
                || MagneticGather.heldMass(p)!=0 || MagneticReserve.spend(p,cost)!=cost){
                pieces.forEach(piece->MagnetoBlockEscrow.restore(source,piece));return false;
            }
            MagneticGather.cancel(p); // unbank only, no paid sphere present
            clearPreview(p);
            var g=new Group(p,pieces,hardness,face);GROUPS.put(p.getUUID(),g);
            snapshot(g);MagnetoBlockFeedback.grab(p,pieces.size());return true;
        } finally {COMMITTING.remove(p.getUUID());}
    }
    private static boolean fresh(Group g,long now){return g.chargeStart>=0 && now>=g.chargeStart && now-g.heartbeat<=12;}
    public static int chargeTicks(ServerPlayer p){
        var g=p==null?null:GROUPS.get(p.getUUID());
        if(g==null || g.flying || !fresh(g,g.level.getGameTime()))return -1;
        return MagnetoControlMath.charge(g.level.getGameTime()-g.chargeStart);
    }
    public static double flightRange(ServerPlayer p){
        var g=p==null?null:GROUPS.get(p.getUUID());return g==null||!g.flying?0:g.range;
    }
    public static boolean beginCharge(ServerPlayer p){
        if(!available(p)||!isHolding(p))return false;
        var g=GROUPS.get(p.getUUID());long now=g.level.getGameTime();
        var pref=prefs(p);
        if(fresh(g,now)||pref.chargeEdge==now)return false;
        pref.chargeEdge=now; // independent of grabbing on the same server tick
        g.chargeStart=g.heartbeat=now;MagnetoBlockControlSync.charge(p,g.id,0);return true;
    }
    public static boolean keepCharge(ServerPlayer p){
        if(!available(p)||!isHolding(p))return false;
        var g=GROUPS.get(p.getUUID());long now=g.level.getGameTime();
        if(!fresh(g,now)){abortCharge(p);return false;}
        g.heartbeat=now;return true;
    }
    public static boolean abortCharge(ServerPlayer p){
        var g=p==null?null:GROUPS.get(p.getUUID());
        if(g==null || g.chargeStart<0)return false;
        g.chargeStart=g.heartbeat=-1;MagnetoBlockControlSync.charge(p,g.id,-1);return true;
    }
    /** A release without a live server-owned press never launches. Held ticks cannot be supplied by a packet. */
    public static boolean fire(ServerPlayer p){
        if(!available(p)||!isHolding(p))return false;
        int ticks=chargeTicks(p);
        if(ticks<0){abortCharge(p);return false;}
        var g=GROUPS.get(p.getUUID());
        var dir=p.getLookAngle().normalize();
        if(!Double.isFinite(dir.lengthSqr())||dir.lengthSqr()<.9)return false;
        // Converge from the actual current center toward the reticle, not an offset parallel ray.
        Vec3 eye=p.getEyePosition(),end=MagneticGather.loadedEnd(g.level,eye,dir,42);
        var wall=g.level.clip(new ClipContext(eye,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        var aim=wall.getType()==HitResult.Type.MISS?end:wall.getLocation();
        // A mob under the reticle is a direction hint only: contact and damage are swept during flight.
        double closest=eye.distanceToSqr(aim);
        for(var e:g.level.getEntitiesOfClass(LivingEntity.class,new AABB(eye,aim).inflate(.5), x->x!=p && x.isAlive() && !x.isSpectator())){
            var box=e.getBoundingBox().inflate(.1);var hit=box.clip(eye,aim);
            if(hit.isPresent() && eye.distanceToSqr(hit.get())<closest){
                aim=hit.get();closest=eye.distanceToSqr(aim);
            }
        }
        Vec3 delta=aim.subtract(g.center);
        if(delta.dot(dir)>.25)dir=delta.normalize();
        abortCharge(p);
        g.power=ticks;g.range=MagnetoControlMath.range(ticks);g.traveled=0;
        g.velocity=dir.scale(MagnetoControlMath.speed(ticks));g.flying=true;g.age=0;
        snapshot(g);MagnetoBlockFeedback.release(p,g.members.size());return true;
    }
    public static boolean release(ServerPlayer p){
        // Returning existing custody is safe even if the native skill key was latched off on focus loss.
        // No target, flight, energy or new world location comes from this edge; escrow only restores origins.
        if(p==null || p.getServer()==null || !p.getServer().isSameThread() || !MagnetoPreview.controlUnlocked(p))return false;
        var g=GROUPS.get(p.getUUID());
        if(g==null || g.owner!=p || g.level!=p.serverLevel() || g.flying || g.returning)return false;
        // A new right click may legitimately follow grab on the very same server tick.
        // Phase transitions, rather than a shared input throttle, prevent a second return.
        abortCharge(p);clearPreview(p);
        rememberCenter(g,true);
        g.returning=true;g.age=0;
        g.pathLength=new double[g.path.size()];
        for(int i=1;i<g.path.size();i++)g.pathLength[i]=g.pathLength[i-1]+g.path.get(i).distanceTo(g.path.get(i-1));
        g.returnDuration=Mth.clamp((int)Math.ceil(5+g.pathLength[g.path.size()-1]/1.6),6,16);
        snapshot(g);return true;
    }
    public static void cancel(ServerPlayer p){
        abortCharge(p);var g=GROUPS.remove(p.getUUID());clearPreview(p);
        if(g!=null)dispose(g);
    }
    private static void dispose(Group g){
        int pending=MagnetoBlockEscrow.restoreGroup(g.owner,g.level,g.members.stream().map(Member::piece).toList());
        if(g.returning && pending>0 && g.owner.connection!=null && g.owner.serverLevel()==g.level)
            g.owner.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.xgeneration.magneto.block_return_pending",pending),true);
        MagnetoBlockControlSync.clear(g.owner,g.id);
    }
    private static void snapshot(Group g){
        var parts=new ArrayList<MagnetoBlockControlSync.Part>(g.members.size());
        for(var m:g.members)parts.add(new MagnetoBlockControlSync.Part(m.piece.origin(),m.piece.state(),g.center.add(m.offset),m.piece.remaining(),m.piece.capacity()));
        if(g.returning)MagnetoBlockControlSync.returning(g.owner,g.id,parts);
        else MagnetoBlockControlSync.snapshot(g.owner,g.id,g.flying,parts);
    }

    private record Stop(double t,Member part,BlockState surface,LivingEntity body,Direction normal) {}
    private static double fraction(AABB box,Vec3 a,Vec3 b){
        return MagnetoControlMath.contact(a.x,a.y,a.z,b.x-a.x,b.y-a.y,b.z-a.z,box.minX,box.minY,box.minZ,box.maxX,box.maxY,box.maxZ);
    }
    /** Swept block-volume Minkowski expansion against true voxel shapes; never sample past a thin wall. */
    private static Stop sweep(Group g,Vec3 move,boolean entities){
        Stop best=new Stop(2,null,null,null,null);
        if(move.lengthSqr()<1e-10)return best;
        for(var m:g.members){
            Vec3 a=g.center.add(m.offset),b=a.add(move);
            var sweep=new AABB(a,b).inflate(EDGE);
            if(!g.level.getWorldBorder().isWithinBounds(sweep)||sweep.minY<g.level.getMinBuildHeight()||sweep.maxY>g.level.getMaxBuildHeight())return new Stop(0,m,null,null,null);
            int x0=Mth.floor(sweep.minX),x1=Mth.floor(sweep.maxX),z0=Mth.floor(sweep.minZ),z1=Mth.floor(sweep.maxZ);
            for(int x=x0>>4;x<=x1>>4;x++)for(int z=z0>>4;z<=z1>>4;z++)
                if(!g.level.hasChunk(x,z))return new Stop(0,m,null,null,null);
            for(var shape:g.level.getBlockCollisions(g.owner,sweep)){
                for(var bb:shape.toAabbs()){
                    double t=fraction(bb.inflate(EDGE),a,b);
                    if(t<=1 && (t<best.t || (t==best.t && best.body!=null))){
                        var touch=a.add(move.scale(t));
                        var cell=BlockPos.containing(Mth.clamp(touch.x,bb.minX+1e-7,bb.maxX-1e-7),
                            Mth.clamp(touch.y,bb.minY+1e-7,bb.maxY-1e-7),Mth.clamp(touch.z,bb.minZ+1e-7,bb.maxZ-1e-7));
                        best=new Stop(t,m,g.level.getBlockState(cell),null,normal(touch,bb.inflate(EDGE),move));
                    }
                }
            }
            if(entities)for(var body:g.level.getEntitiesOfClass(LivingEntity.class,sweep,x->x!=g.owner && x.isAlive() && !x.isSpectator() && !g.contacts.contains(x.getUUID()))){
                double t=fraction(body.getBoundingBox().inflate(EDGE),a,b);
                if(t<=1 && t<best.t)best=new Stop(t,m,null,body,null);
            }
        }
        return best;
    }
    private static Direction normal(Vec3 at,AABB box,Vec3 movement){
        double x=movement.x==0?Double.MAX_VALUE:Math.abs((movement.x>0?box.minX:box.maxX)-at.x);
        double y=movement.y==0?Double.MAX_VALUE:Math.abs((movement.y>0?box.minY:box.maxY)-at.y);
        double z=movement.z==0?Double.MAX_VALUE:Math.abs((movement.z>0?box.minZ:box.maxZ)-at.z);
        if(y<=x+1e-8 && y<=z+1e-8)return movement.y<0?Direction.UP:Direction.DOWN;
        if(x<z)return movement.x>0?Direction.WEST:Direction.EAST;
        return movement.z>0?Direction.NORTH:Direction.SOUTH;
    }
    private static Vec3 capped(Vec3 v,double length){
        double n=v.length();return n>length?v.scale(length/n):v;
    }
    private static void follow(Group g,Vec3 goal){
        Vec3 start=g.center;
        boolean boost=MagnetoPalladiumBoost.active(g.owner);
        Vec3 wish=capped(goal.subtract(start).scale(.30).add(boost?g.owner.getDeltaMovement():Vec3.ZERO),boost?3.5:1);
        var move=g.followVelocity.add(capped(wish.subtract(g.followVelocity).scale(.36),boost?.48:.11));
        for(int pass=0;pass<3 && move.lengthSqr()>1e-9;pass++){
            var stop=sweep(g,move,false);
            if(stop.t>1){g.center=g.center.add(move);break;}
            g.center=g.center.add(move.scale(Math.max(0,stop.t-.0001)));
            if(stop.normal==null)break;
            move=move.scale(1-stop.t);
            move=switch(stop.normal.getAxis()){
                case X -> new Vec3(0,move.y,move.z);
                case Y -> new Vec3(move.x,0,move.z);
                case Z -> new Vec3(move.x,move.y,0);
            };
        }
        g.followVelocity=g.center.subtract(start);
    }
    /** Keep a bounded reverse route rather than sliding the formation through a fresh building on cancel. */
    private static void rememberCenter(Group g,boolean force){
        var path=g.path;var last=path.get(path.size()-1);
        if(last.distanceToSqr(g.center)<(force?1e-12:.045))return;
        path.add(g.center);
        if(path.size()>96){
            int remove=1;double error=Double.MAX_VALUE;
            for(int i=1;i<path.size()-1;i++){
                var a=path.get(i-1);var b=path.get(i);var c=path.get(i+1);
                double extra=a.distanceTo(b)+b.distanceTo(c)-a.distanceTo(c);
                if(extra<error){error=extra;remove=i;}
            }
            path.remove(remove);
        }
    }
    private static void returning(Group g){
        double u=Math.min(1,g.age/(double)g.returnDuration),s=u*u*(3-2*u);
        var path=g.path;var lengths=g.pathLength;
        double at=lengths[lengths.length-1]*(1-s);
        int i=1;while(i<lengths.length && lengths[i]<at)i++;
        Vec3 next=i>=path.size()?g.liftFrom:path.get(i-1).lerp(path.get(i),Mth.clamp(
            (at-lengths[i-1])/Math.max(1e-12,lengths[i]-lengths[i-1]),0,1));
        // Return is cosmetic, never attacks, places in transit, breaks obstacles or teleports an actor.
        if(sweep(g,next.subtract(g.center),false).t<=1){cancel(g.owner);return;}
        g.center=next;snapshot(g);
        if(g.age>=g.returnDuration)cancel(g.owner);
    }
    private static boolean safeGroup(Group g){
        var p=g.owner;
        return p.serverLevel()==g.level && MagnetoPreview.controlUnlocked(p) && !p.isSleeping() && (g.flying?Math.hypot(p.getX()-g.center.x,p.getZ()-g.center.z)<128:p.distanceToSqr(g.center)<80*80)
            && g.members.stream().allMatch(m->MagnetoBlockEscrow.valid(g.level,m.piece));
    }
    private static void advance(Group g){
        if(!safeGroup(g)){cancel(g.owner);return;}
        g.age++;
        if(g.returning){returning(g);return;}
        if(!g.flying){
            if(!available(g.owner)){
                abortCharge(g.owner);
                // Pausing controls does not relinquish the escrow. Refresh stationary poses often
                // enough for a late observer or the returning owner (client times ghosts out at 28t).
                if(g.age%8==0)snapshot(g);
                return;
            }
            if(g.chargeStart>=0){
                int ticks=chargeTicks(g.owner);
                if(ticks<0)abortCharge(g.owner);else MagnetoBlockControlSync.charge(g.owner,g.id,ticks);
            }
            Vec3 eye=g.owner.getEyePosition(),look=g.owner.getLookAngle().normalize();
            var desired=MagneticGather.loadedEnd(g.level,eye,look,g.distance);
            var stop=g.level.clip(new ClipContext(eye,desired,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,g.owner));
            if(stop.getType()==HitResult.Type.BLOCK){
                // Pull the target back on the viewer-facing side; looking down must lift a floor tile,
                // not continuously push its center below the adjacent floor.
                desired=eye.add(look.scale(Math.max(.8,eye.distanceTo(stop.getLocation())-.88)));
            }
            // Draw the whole sheet away from the face it was actually pulled out of, then ease into aim.
            Vec3 lift=g.liftFrom.add(g.liftNormal.scale(.98*MagnetoControlMath.ease(g.age/8d)));
            Vec3 goal=lift.lerp(desired,MagnetoControlMath.ease((g.age-3)/10d));
            follow(g,goal);rememberCenter(g,false);snapshot(g);return;
        }
        if(g.age>700){cancel(g.owner);return;}
        g.velocity=g.velocity.add(0,-g.gravity,0);
        if(g.falling)g.velocity=new Vec3(0,Math.max(-2.7,g.velocity.y),0);
        double advance=g.falling?g.velocity.length():Math.min(g.velocity.length(),Math.max(0,g.range-g.traveled));
        Vec3 move=g.velocity.normalize().scale(advance);
        var hit=sweep(g,move,true);
        if(hit.t<=1){
            if(hit.body==null && hit.surface==null){cancel(g.owner);return;} // void/border/unloaded, no impact or wear
            g.center=g.center.add(move.scale(Math.max(0,hit.t-.0001)));
            impact(g,hit);return;
        }
        g.center=g.center.add(move);
        if(!g.falling){
            g.traveled+=advance;
            if(g.traveled>=g.range-1e-7)drop(g);
        }
        if((g.age&1)==0)snapshot(g);
    }
    private static void drop(Group g){
        g.falling=true;g.velocity=new Vec3(0,Math.min(0,g.velocity.y),0);snapshot(g);
    }
    private static void impact(Group g,Stop hit){
        var struck=hit.part;Vec3 spot=g.center.add(struck.offset);double speed=g.velocity.length();
        snapshot(g);
        MagnetoBlockControlSync.impact(g.owner,g.id,struck.piece.origin(),struck.piece.state(),spot);
        MagnetoBlockFeedback.contact(g.level,spot,hit.surface==null?struck.piece.state():hit.surface,g.members.size());
        if(hit.body!=null){
            // A creature stops the assembly and causes wear even if PvP, a shield or another mod vetoes damage.
            // Never count the same body repeatedly while survivors subsequently fall past it.
            g.contacts.add(hit.body.getUUID());
            if(hit.body instanceof Mob mob && MagneticGather.hostileMob(g.owner,mob)
                    && !net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.entity.player.AttackEntityEvent(g.owner,mob))
                    && GROUPS.get(g.owner.getUUID())==g && safeGroup(g) && mob.level()==g.level && MagneticGather.hostileMob(g.owner,mob)){
                float hp=mob.getHealth(),abs=mob.getAbsorptionAmount();
                float force=MagnetoControlMath.damage(g.members.size(),g.meanRemaining,g.falling?0:g.power,speed);
                if(mob.hurt(g.owner.damageSources().thrown(g.owner,g.owner),force)
                        && (mob.getHealth()<hp || mob.getAbsorptionAmount()<abs))
                    MagnetoProgression.recordGatherHit(g.owner);
            }
        }
        if(GROUPS.get(g.owner.getUUID())!=g)return;
        if(!safeGroup(g)){cancel(g.owner);return;}
        var lost=new ArrayList<MagnetoBlockControlSync.Part>();
        int groupSize=g.members.size();
        for(var iter=g.members.listIterator();iter.hasNext();){
            var m=iter.next();var p=m.piece;
            int wear=MagnetoControlMath.wear(m.hardness,p.remaining(),p.capacity(),g.falling?0:g.power,speed,
                m.offset.distanceTo(struck.offset),g.denseFraction,p.origin().asLong()^p.state().getBlock().getDescriptionId().hashCode());
            var result=MagnetoBlockEscrow.applyImpact(g.owner,g.level,p,wear);
            if(!result.applied())continue;
            if(result.shattered()){
                Vec3 center=g.center.add(m.offset);
                lost.add(new MagnetoBlockControlSync.Part(p.origin(),p.state(),center,0,p.capacity()));
                iter.remove();
            }else iter.set(new Member(result.piece(),m.offset,m.hardness)); // escrow is authoritative; never reuse a stale token
        }
        if(!lost.isEmpty()){
            MagnetoBlockControlSync.shatter(g.owner,g.id,lost);
            for(var part:lost)MagnetoBlockFeedback.shatter(g.level,part.center(),part.state(),groupSize);
        }
        if(GROUPS.get(g.owner.getUUID())!=g)return;
        if(g.members.isEmpty()){GROUPS.remove(g.owner.getUUID(),g);MagnetoBlockControlSync.clear(g.owner,g.id);return;}
        g.weigh();snapshot(g);
        if(hit.normal==Direction.UP)settle(g);
        else drop(g); // creature, vertical wall, or ceiling: survivors lose propulsion, not airborne placement
    }
    private static void settle(Group g){
        if(!GROUPS.remove(g.owner.getUUID(),g))return;
        var anchor=g.members.get(0);
        BlockPos translation=BlockPos.containing(g.center.add(anchor.offset)).subtract(anchor.piece.origin());
        var ordered=new ArrayList<>(g.members);ordered.sort(Comparator.comparingInt(m->m.piece.origin().getY()));
        // The rim of a sphere can be several cells above its first contact. Settle each
        // column bottom-up within the maximum selection height, without crossing obstacles.
        for(var m:ordered){
            BlockPos dest=m.piece.origin().offset(translation);
            for(int fall=0;fall<6 && g.level.isInWorldBounds(dest) && g.level.hasChunkAt(dest)
                    && g.level.isEmptyBlock(dest) && g.level.isEmptyBlock(dest.below());fall++){
                if(!g.level.getEntitiesOfClass(LivingEntity.class,new AABB(dest).deflate(.001),
                        e->e.isAlive() && !e.isSpectator()).isEmpty())break;
                dest=dest.below();
            }
            if(g.owner.serverLevel()!=g.level || !MagnetoBlockEscrow.canLand(g.owner,g.level,m.piece,dest)
                || !g.level.getEntitiesOfClass(LivingEntity.class,new AABB(dest).deflate(.001),e->e.isAlive() && !e.isSpectator()).isEmpty()){
                MagnetoBlockEscrow.restore(g.level,m.piece);
            }else MagnetoBlockEscrow.land(g.owner,g.level,m.piece,dest);
        }
        MagnetoBlockControlSync.clear(g.owner,g.id);
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase==TickEvent.Phase.END)for(var g:List.copyOf(GROUPS.values()))
            if(g.level.getServer()==e.getServer() && GROUPS.get(g.owner.getUUID())==g)advance(g);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void death(LivingDeathEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void stop(ServerStoppingEvent e){
        for(var g:List.copyOf(GROUPS.values()))if(g.level.getServer()==e.getServer())cancel(g.owner);
        PREFS.keySet().removeIf(p->p.getServer()==e.getServer());
    }
}
