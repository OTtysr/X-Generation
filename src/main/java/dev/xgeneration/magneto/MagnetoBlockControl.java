package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.*;
import dev.xgeneration.magneto.MagnetoBlockEscrow.Shape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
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
    private static final double EDGE=.495;
    // A rank-three 7-wide formation may begin beyond its seed's 48-block ray.
    // Allow enough time to pull that legitimate remote formation into normal held range.
    private static final int REMOTE_APPROACH_TICKS=96;
    private static final double REMOTE_APPROACH_TETHER=58;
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
        boolean falling,launched;
        int burstAge;
        final Map<UUID,Vec3> fragments=new HashMap<>();
        double peakY;
        final Map<BlockPos,MagneticPlatformCell> cells=new HashMap<>();
        double mass;
        final Set<BlockPos> sources=new HashSet<>();
        final Set<UUID> contacts=new HashSet<>();
        boolean flying,returning;
        int age,power,returnDuration;
        final List<Vec3> path=new ArrayList<>();
        double[] pathLength;
        double meanRemaining,denseFraction,gravity;
        long chargeStart=-1, heartbeat=-1;
        double range,traveled;
        double distance=5;
        int pushUntil;
        boolean remoteApproach; // one-time block-only transit from a valid far selection
        int gripRemainder; // twentieths of a reserve point; per hold, never carried between players.
        LivingEntity captive;
        Group(ServerPlayer p,LivingEntity target){
            owner=p;level=p.serverLevel();captive=target;members=List.of();
            center=liftFrom=target.getBoundingBox().getCenter();liftNormal=Vec3.ZERO;
        }
        Group(ServerPlayer p,List<MagnetoBlockEscrow.Piece> pieces,Map<BlockPos,Float> hardness,Direction face){
            owner=p;level=p.serverLevel();liftNormal=new Vec3(face.getStepX(),face.getStepY(),face.getStepZ());
            Vec3 sum=Vec3.ZERO;
            for(var piece:pieces){sources.add(piece.origin());sum=sum.add(Vec3.atCenterOf(piece.origin()));}
            center=sum.scale(1d/pieces.size());liftFrom=center;
            members=new ArrayList<>(pieces.size());
            for(var piece:pieces){
                members.add(new Member(piece,Vec3.atCenterOf(piece.origin()).subtract(center),
                    hardness.getOrDefault(piece.origin(),piece.state().getDestroySpeed(level,piece.origin()))));
            }
            int rank=MagnetoProgression.level(p);
            int tether=MagnetoControlMath.blockHoldTether(rank);
            remoteApproach=rank>=3 && p.getEyePosition().distanceToSqr(center)>tether*tether;
            weigh();path.add(liftFrom);
        }
        void weigh(){
            meanRemaining=0;denseFraction=0;double integrity=0;
            for(var m:members){
                var p=m.piece;meanRemaining+=p.remaining();if(p.remaining()>60)denseFraction++;
                integrity+=p.remaining()/(double)Math.max(1,p.capacity());
            }
            int n=Math.max(1,members.size());meanRemaining/=n;denseFraction/=n;
            mass=physicalMass(this);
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
        // Rank-three captives still use the original entity-specific range.
        int maxDistance=g.captive==null?MagnetoControlMath.maxBlockHoldDistance(MagnetoProgression.level(p)):12;
        double next=Mth.clamp(g.distance+sign,2,maxDistance);
        if(next!=g.distance)g.pushUntil=g.age+14;
        g.distance=next;
        return true;
    }
    private static BlockHitResult target(ServerPlayer p){
        Vec3 eye=p.getEyePosition(),dir=p.getLookAngle().normalize();
        if(!Double.isFinite(eye.lengthSqr()+dir.lengthSqr())||dir.lengthSqr()<.9)return null;
        Vec3 end=MagneticGather.loadedEnd(p.serverLevel(),eye,dir,MagnetoControlMath.selectionRange(MagnetoProgression.level(p)));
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
    private static boolean allowed(ServerPlayer p,LivingEntity target){
        if(target==p || !target.isAlive() || target.level()!=p.level() || target.isSpectator()
            || target.isInvulnerable() || target.isPassenger() || target.isVehicle()
            || target.isAlliedTo(p) || p.isAlliedTo(target) || !p.hasLineOfSight(target))return false;
        if(target instanceof ServerPlayer other)return playerGripAllowed(p,other);
        return target instanceof Mob mob && !mob.isNoAi() && !(target instanceof net.minecraft.world.entity.boss.enderdragon.EnderDragon)
            && !(target instanceof net.minecraft.world.entity.boss.wither.WitherBoss)
            && !(target instanceof net.minecraft.world.entity.OwnableEntity pet && pet.getOwnerUUID()!=null);
    }
    // A player grip acts on the existing rank-3 PvP skill. Armor/implants change the load,
    // not ownership, eligibility of an ordinary player, or what a captured player can use.
    private static boolean playerGripAllowed(ServerPlayer p,ServerPlayer target){
        return p!=target && p.isAlive() && !p.isRemoved() && !p.isSpectator()
            && target.level()==p.level() && target.isAlive() && !target.isRemoved() && target.connection!=null
            && !target.isCreative() && !target.isSpectator() && !target.getAbilities().invulnerable && !target.isSleeping()
            && !target.isInvulnerableTo(p.damageSources().playerAttack(p))
            && !p.isAlliedTo(target) && !target.isAlliedTo(p) && p.server.isPvpAllowed()
            && p.canHarmPlayer(target) && target.canHarmPlayer(p);
    }
    private static boolean vetoed(ServerPlayer p,LivingEntity target){
        return net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.entity.player.AttackEntityEvent(p,target));
    }
    private static int playerLoad(LivingEntity target){return target instanceof ServerPlayer ? MagnetoTargetMass.weight(target) : 0;}
    static double gripResponse(int load){return 1d/(1d+.075d*Mth.clamp(load,0,11));}
    static int gripPerSecond(int load){return 10+2*Mth.clamp(load,0,11);}
    private static boolean grip(ServerPlayer p,LivingEntity target){
        if(!allowed(p,target) || GROUPS.values().stream().anyMatch(g->g.captive==target || g.captive==p || g.owner==target)
            || vetoed(p,target) || !canPrepare(p) || !allowed(p,target) || MagnetoProgression.level(p)<3)return false;
        int entryCost=1+playerLoad(target);
        if(MagneticReserve.spend(p,entryCost)!=entryCost)return false;
        MagneticGather.cancel(p);clearPreview(p);
        THROWS.remove(target.getUUID());
        var g=new Group(p,target);GROUPS.put(p.getUUID(),g);
        MagnetoBlockControlSync.grip(p,g.id,g.center);MagnetoBlockFeedback.grab(p,1);
        return true;
    }
    private static void pull(Group g){
        var p=g.owner;var target=g.captive;
        if(MagnetoProgression.level(p)<3 || !allowed(p,target)){cancel(p);return;}
        int load=playerLoad(target); // Re-evaluate on the server: unequipping metal or leaving steel form is immediate.
        int cost;
        if(target instanceof ServerPlayer){
            g.gripRemainder+=gripPerSecond(load);
            cost=g.gripRemainder/20;g.gripRemainder%=20;
        }else cost=g.age%2==0?1:0;
        if((cost>0 && MagneticReserve.spend(p,cost)!=cost) || MagneticReserve.amount(p)==0){cancel(p);return;}
        g.center=target.getBoundingBox().getCenter();
        var delta=p.getEyePosition().add(p.getLookAngle().scale(g.distance)).subtract(g.center);
        // Use vanilla movement collision, never teleport a captive through a wall.
        double response=gripResponse(load);
        Vec3 desired=delta.scale(Math.min(.42,1.2/Math.max(.01,delta.length()))*response).add(0,.08,0);
        // Bare captives retain the original movement exactly. A metal-heavy body has
        // a lower top pull speed and closes the gap to that speed more gradually.
        target.setDeltaMovement(load==0?desired:target.getDeltaMovement().lerp(desired,response));
        target.hurtMarked=true;target.fallDistance=0;
        if(target instanceof Mob mob)mob.getNavigation().stop();
        if(g.age%6==0)MagnetoBlockControlSync.grip(p,g.id,g.center);
    }
    public static boolean grab(ServerPlayer p){
        if(!canPrepare(p)||!edge(p))return false;
        if(MagnetoProgression.level(p)>=3){
            var result=net.minecraft.world.entity.projectile.ProjectileUtil.getEntityHitResult(p,p.getEyePosition(),
                p.getEyePosition().add(p.getLookAngle().scale(16)),p.getBoundingBox().expandTowards(p.getLookAngle().scale(16)).inflate(1),
                e->e instanceof LivingEntity && e.isPickable() && !e.isSpectator(),256);
            if(result!=null && p.hasLineOfSight(result.getEntity()))return grip(p,(LivingEntity)result.getEntity());
        }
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
        if(breakGrip(g))return false;
        var dir=p.getLookAngle().normalize();
        if(!Double.isFinite(dir.lengthSqr())||dir.lengthSqr()<.9)return false;
        if(g.captive!=null){
            if(!allowed(p,g.captive) || MagnetoProgression.level(p)<3 || MagneticReserve.amount(p)==0){cancel(p);return false;}
            if(g.captive instanceof ServerPlayer victim && (vetoed(p,victim) || !allowed(p,victim)
                    || GROUPS.get(p.getUUID())!=g || !available(p) || MagnetoProgression.level(p)<3)){
                if(GROUPS.get(p.getUUID())==g)cancel(p);
                return false;
            }
            double response=gripResponse(playerLoad(g.captive));
            g.captive.setDeltaMovement(dir.scale((1.1+ticks*.045)*response).add(0,.18*response,0));
            g.captive.hurtMarked=true;
            THROWS.put(g.captive.getUUID(),new Toss(p,g.captive,g.id,ticks));
            cancel(p);MagnetoImpactAudio.launch(g.level,g.center,ticks/40f);return true;
        }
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
        g.peakY=g.center.y;
        g.launched=true;g.power=ticks;g.range=MagnetoControlMath.range(ticks)*(MagnetoProgression.level(p)>=3?1.25:1);g.traveled=0;
        g.velocity=dir.scale(MagnetoControlMath.speed(ticks)*(MagnetoProgression.level(p)>=3?1.2:1));g.flying=true;g.age=0;
        trackThrow(g);
        snapshot(g);MagnetoBlockFeedback.release(p,g.members.size());return true;
    }
    public static boolean release(ServerPlayer p){
        // Returning existing custody is safe even if the native skill key was latched off on focus loss.
        // No target, flight, energy or new world location comes from this edge; escrow only restores origins.
        if(p==null || p.getServer()==null || !p.getServer().isSameThread() || !MagnetoPreview.controlUnlocked(p))return false;
        var g=GROUPS.get(p.getUUID());
        if(g==null || g.owner!=p || g.level!=p.serverLevel() || g.flying || g.returning)return false;
        if(breakGrip(g))return true;
        if(g.captive!=null){cancel(p);return true;}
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
    private static void trackThrow(Group g){
        for(var m:g.members)MagnetoBlockEscrow.trackThrow(g.level,m.piece,BlockPos.containing(g.center.add(m.offset)));
    }
    private static void clearCells(Group g){
        for(var cell:g.cells.values())cell.discard();
        g.cells.clear();
    }
    private static void platform(Group g){
        if(g.flying || g.returning){clearCells(g);return;}
        for(var member:g.members){
            var source=member.piece.origin();
            var center=g.center.add(member.offset);
            var cell=g.cells.get(source);
            if(cell==null || cell.isRemoved()){
                cell=new MagneticPlatformCell(g.owner,source,center);
                if(g.level.addFreshEntity(cell))g.cells.put(source,cell);
            }else cell.setPos(center.x,center.y-.5,center.z);
        }
    }
    private static boolean supported(Group g,LivingEntity body){
        if(body.isSpectator() || body instanceof ServerPlayer p && p.getAbilities().flying || body.isPassenger() || body.getDeltaMovement().y>.08)return false;
        var feet=body.getBoundingBox();
        for(var cell:g.cells.values()){
            var b=cell.getBoundingBox();
            if(Math.abs(b.maxY-feet.minY)<.055 && feet.maxX>b.minX && feet.minX<b.maxX && feet.maxZ>b.minZ && feet.minZ<b.maxZ){
                return true;
            }
        }
        return false;
    }
    private static void carry(Group g,Vec3 delta){
        if(delta.lengthSqr()<1e-9 || g.cells.isEmpty())return;
        var riders=new ArrayList<LivingEntity>();
        for(var body:g.level.getEntitiesOfClass(LivingEntity.class,new AABB(g.center,g.center).inflate(10))){
            if(supported(g,body))riders.add(body);
        }
        // Descending riders need the old surface out of their way before moving down.
        if(delta.y<0)platform(g);
        for(var body:riders){
            var expected=body.position().add(delta);
            body.move(net.minecraft.world.entity.MoverType.SELF,delta);
            if(body.position().distanceToSqr(expected)<1e-6)body.setOnGround(true);
            body.fallDistance=0;
            if(body instanceof ServerPlayer player)
                player.connection.teleport(player.getX(),player.getY(),player.getZ(),player.getYRot(),player.getXRot(),net.minecraft.world.entity.RelativeMovement.ROTATION);
        }
    }

    private static final class Dig {
        MagneticPlatformCell cell;
        long tick=Long.MIN_VALUE;
        float progress;
        net.minecraft.world.item.Item tool;
    }
    private static final Map<ServerPlayer,Dig> DIGS=new WeakHashMap<>();
    static void mine(ServerPlayer miner,int id){
        var level=miner.serverLevel();
        if(!(level.getEntity(id) instanceof MagneticPlatformCell cell) || !miner.isAlive() || miner.isUsingItem()
            || !(level.getEntity(cell.owner()) instanceof ServerPlayer owner) || owner==miner)return;
        var g=GROUPS.get(owner.getUUID());
        if(g==null || g.flying || g.returning || g.cells.get(cell.source())!=cell)return;
        var pos=cell.blockPosition();
        if(!MagnetoBlockEscrow.canUse(miner,level,pos))return;
        var eye=miner.getEyePosition();
        var end=eye.add(miner.getLookAngle().scale(miner.getAttributeValue(net.minecraftforge.common.ForgeMod.BLOCK_REACH.get())));
        var hit=cell.getBoundingBox().clip(eye,end);
        if(hit.isEmpty() || level.clip(new ClipContext(eye,hit.get(),ClipContext.Block.OUTLINE,ClipContext.Fluid.NONE,miner)).getType()!=HitResult.Type.MISS)return;
        for(var other:g.cells.values())if(other!=cell && other.getBoundingBox().clip(eye,hit.get()).isPresent())return;
        var m=g.members.stream().filter(x->x.piece.origin().equals(cell.source())).findFirst().orElse(null);
        if(m==null)return;
        var state=m.piece.state();var tool=miner.getMainHandItem();
        var dig=DIGS.computeIfAbsent(miner,k->new Dig());
        long now=level.getGameTime();
        if(dig.tick==now)return;
        if(dig.cell!=cell || dig.tick!=now-1 || dig.tool!=tool.getItem()){
            if(dig.cell!=null)dig.cell.stage(-1);
            dig.progress=0;dig.cell=cell;dig.tool=tool.getItem();
        }
        dig.tick=now;
        dig.progress+=miner.isCreative()?1:state.getDestroyProgress(miner,level,pos);
        if(dig.progress<1){cell.stage((int)(dig.progress*10));return;}
        dig.progress=0;cell.stage(-1);
        var event=new net.minecraftforge.event.level.BlockEvent.BreakEvent(level,pos,state,miner);
        if(net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(event) || GROUPS.get(owner.getUUID())!=g
            || g.flying || g.returning || !MagnetoBlockEscrow.shatter(owner,level,m.piece))return;
        g.cells.remove(cell.source());cell.discard();g.members.remove(m);
        MagnetoBlockControlSync.shatter(owner,g.id,m.piece.origin(),state,g.center.add(m.offset));
        if(g.members.isEmpty())cancel(owner);
        else {g.weigh();snapshot(g);}
        if(!miner.isCreative()){
            var used=tool.copy();
            boolean harvest=miner.hasCorrectToolForDrops(state);
            tool.mineBlock(level,state,pos,miner);
            if(harvest)state.getBlock().playerDestroy(level,miner,pos,state,null,used);
        }
    }
    private static void dispose(Group g){
        clearCells(g);
        int pending=MagnetoBlockEscrow.restoreGroup(g.owner,g.level,g.members.stream().map(Member::piece).toList());
        if(g.returning && pending>0 && g.owner.connection!=null && g.owner.serverLevel()==g.level)
            g.owner.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.xgeneration.magneto.block_return_pending",pending),true);
        MagnetoBlockControlSync.clear(g.owner,g.id);
    }
    private static void snapshot(Group g){
        platform(g);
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
    private record Contact(BlockPos pos,Member part,BlockState state) {}
    private static Stop sweep(Group g,Vec3 move,boolean entities,List<Contact> face){
        Stop best=new Stop(2,null,null,null,null);
        Stop belowWorld=null;
        if(move.lengthSqr()<1e-10)return best;
        for(var m:g.members){
            Vec3 a=g.center.add(m.offset),b=a.add(move);
            var sweep=new AABB(a,b).inflate(EDGE);
            if(!g.level.getWorldBorder().isWithinBounds(sweep)||sweep.maxY>g.level.getMaxBuildHeight())return new Stop(0,m,null,null,null);
            // A fast descent can cross both the bedrock surface and the build limit in one tick.
            if(sweep.minY<g.level.getMinBuildHeight())belowWorld=new Stop(0,m,null,null,null);
            int x0=Mth.floor(sweep.minX),x1=Mth.floor(sweep.maxX),z0=Mth.floor(sweep.minZ),z1=Mth.floor(sweep.maxZ);
            for(int x=x0>>4;x<=x1>>4;x++)for(int z=z0>>4;z<=z1>>4;z++)
                if(!g.level.hasChunk(x,z))return new Stop(0,m,null,null,null);
            for(var shape:g.level.getBlockCollisions(g.owner,sweep)){
                for(var bb:shape.toAabbs()){
                    double t=fraction(bb.inflate(EDGE),a,b);
                    if(t<=1 && t<=best.t){
                        var touch=a.add(move.scale(t));
                        var cell=BlockPos.containing(Mth.clamp(touch.x,bb.minX+1e-7,bb.maxX-1e-7),
                            Mth.clamp(touch.y,bb.minY+1e-7,bb.maxY-1e-7),Mth.clamp(touch.z,bb.minZ+1e-7,bb.maxZ-1e-7));
                        var state=g.level.getBlockState(cell);
                        if(face!=null){
                            if(t<best.t)face.clear();
                            face.add(new Contact(cell,m,state));
                        }
                        if(t<best.t || best.body!=null)best=new Stop(t,m,state,null,normal(touch,bb.inflate(EDGE),move));
                    }
                }
            }
            if(entities)for(var body:g.level.getEntitiesOfClass(LivingEntity.class,sweep,x->x!=g.owner && x.isAlive() && !x.isSpectator() && !g.contacts.contains(x.getUUID()))){
                double t=fraction(body.getBoundingBox().inflate(EDGE),a,b);
                if(t<=1 && t<best.t){
                    if(face!=null)face.clear();
                    best=new Stop(t,m,null,body,null);
                }
            }
        }
        return best.t>1 && belowWorld!=null?belowWorld:best;
    }
    // Only the first contact plane may break. A hard wall still stops the rest of the group.
    private static boolean smashFace(Group g,Stop stop,List<Contact> face){
        if(stop.surface==null || face==null)return false;
        boolean broken=false;
        var cleared=new HashSet<BlockPos>();
        for(var c:face){
            if(GROUPS.get(g.owner.getUUID())!=g)break;
            if(!cleared.contains(c.pos) && MagnetoBlockEscrow.smash(g.owner,g.level,c.pos,c.state,c.part.hardness)){
                cleared.add(c.pos);
                broken=true;
            }
        }
        return broken;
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
    private static Vec3 withinBlockTether(Group g,Vec3 move){
        // A legal max-distance wheel input can briefly overshoot with a heavy
        // formation's inertia. Stop that commanded sweep at the ordinary tether,
        // rather than dropping a group that the owner never left behind.
        if(g.remoteApproach || MagnetoProgression.level(g.owner)<3)return move;
        double radius=MagnetoControlMath.blockHoldTether(3),limit=radius*radius;
        Vec3 radial=g.center.subtract(g.owner.getEyePosition());
        double from=radial.lengthSqr(),a=move.lengthSqr();
        if(from>limit || radial.add(move).lengthSqr()<=limit || a<1e-12)return move;
        double b=radial.dot(move),disc=b*b-a*(from-limit);
        double fraction=(-b+Math.sqrt(Math.max(0,disc)))/a;
        return move.scale(Mth.clamp(fraction-.0001,0,1));
    }
    private static void follow(Group g,Vec3 goal){
        // A rider cannot chase their own eye position without a runaway feedback loop.
        if(supported(g,g.owner)){g.followVelocity=Vec3.ZERO;return;}
        Vec3 start=g.center;
        boolean boost=MagnetoPalladiumBoost.active(g.owner);
        Vec3 wish=capped(goal.subtract(start).scale(.30).add(boost?g.owner.getDeltaMovement():Vec3.ZERO),boost?3.5:1);
        double inertia=1+Math.min(1.2,g.mass*.18);
        var move=g.followVelocity.add(capped(wish.subtract(g.followVelocity).scale(.36/inertia),(boost?.48:.11)/inertia));
        for(int pass=0;pass<3 && move.lengthSqr()>1e-9;pass++){
            move=withinBlockTether(g,move);
            if(move.lengthSqr()<=1e-9)break;
            List<Contact> face=g.age<=g.pushUntil?new ArrayList<>():null;
            var stop=sweep(g,move,false,face);
            if(smashFace(g,stop,face)){
                if(GROUPS.get(g.owner.getUUID())!=g)return;
                MagnetoBlockControlSync.impact(g.owner,g.id,stop.part.piece.origin(),stop.surface,g.center.add(stop.part.offset));
                break;
            }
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
        carry(g,g.followVelocity);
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
        if(sweep(g,next.subtract(g.center),false,null).t<=1){cancel(g.owner);return;}
        g.center=next;snapshot(g);
        if(g.age>=g.returnDuration)cancel(g.owner);
    }
    private static boolean breakGrip(Group g){
        if(g.flying || g.returning || g.owner.serverLevel()!=g.level)return false;
        var center=g.captive==null?g.center:g.captive.getBoundingBox().getCenter();
        // Allow the initial lift from a distant block face to finish before enforcing hold range.
        double limit=g.captive==null && g.age<14?30:18;
        if(g.captive==null && MagnetoProgression.level(g.owner)>=3){
            int tether=MagnetoControlMath.blockHoldTether(3);
            if(g.remoteApproach && (g.age>=REMOTE_APPROACH_TICKS || g.owner.getEyePosition().distanceToSqr(center)<=tether*tether))
                g.remoteApproach=false;
            // Once the sheet reaches normal control distance it cannot reacquire the extended lease.
            limit=g.remoteApproach?REMOTE_APPROACH_TETHER:tether;
        }
        if(g.owner.getEyePosition().distanceToSqr(center)<=limit*limit)return false;
        if(g.captive!=null){
            // Releasing a player is never a fresh impulse, especially after a PvP/team change.
            if(!(g.captive instanceof ServerPlayer) && g.captive.level()==g.level){
                g.captive.setDeltaMovement(0,Math.min(0,g.captive.getDeltaMovement().y),0);
                g.captive.hurtMarked=true;
            }
            cancel(g.owner);
        }else{
            abortCharge(g.owner);
            g.flying=true;g.age=0;g.peakY=g.center.y;
            trackThrow(g);drop(g);
        }
        return true;
    }
    private static boolean safeGroup(Group g){
        var p=g.owner;
        return p.serverLevel()==g.level && MagnetoPreview.controlUnlocked(p) && !p.isSleeping() && (g.flying?Math.hypot(p.getX()-g.center.x,p.getZ()-g.center.z)<128:p.distanceToSqr(g.center)<80*80)
            && g.members.stream().allMatch(m->MagnetoBlockEscrow.valid(g.level,m.piece));
    }
    private static void advance(Group g){
        if(breakGrip(g))return;
        if(!safeGroup(g)){cancel(g.owner);return;}
        g.age++;
        if(g.returning){returning(g);return;}
        if(!g.flying){
            if(!available(g.owner)){
                abortCharge(g.owner);
                if(g.captive!=null){cancel(g.owner);return;}
                // Pausing controls does not relinquish the escrow. Refresh stationary poses often
                // enough for a late observer or the returning owner (client times ghosts out at 28t).
                if(g.age%8==0)snapshot(g);
                return;
            }
            if(g.chargeStart>=0){
                int ticks=chargeTicks(g.owner);
                if(ticks<0)abortCharge(g.owner);else MagnetoBlockControlSync.charge(g.owner,g.id,ticks);
            }
            if(g.captive!=null){pull(g);return;}
            Vec3 eye=g.owner.getEyePosition(),look=g.owner.getLookAngle().normalize();
            // A downrank takes effect on the next tick, not only on a later wheel detent.
            g.distance=Mth.clamp(g.distance,2,MagnetoControlMath.maxBlockHoldDistance(MagnetoProgression.level(g.owner)));
            var desired=MagneticGather.loadedEnd(g.level,eye,look,g.distance);
            var stop=g.level.clip(new ClipContext(eye,desired,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,g.owner));
            if(g.age>g.pushUntil && stop.getType()==HitResult.Type.BLOCK){
                // Pull the target back on the viewer-facing side; looking down must lift a floor tile,
                // not continuously push its center below the adjacent floor.
                desired=eye.add(look.scale(Math.max(.8,eye.distanceTo(stop.getLocation())-.88)));
            }
            // Draw the whole sheet away from the face it was actually pulled out of, then ease into aim.
            Vec3 lift=g.liftFrom.add(g.liftNormal.scale(.98*MagnetoControlMath.ease(g.age/8d)));
            Vec3 goal=lift.lerp(desired,MagnetoControlMath.ease((g.age-3)/10d));
            follow(g,goal);rememberCenter(g,false);snapshot(g);return;
        }
        if(!g.fragments.isEmpty()){scatter(g);return;}
        if(g.age>700){cancel(g.owner);return;}
        g.peakY=Math.max(g.peakY,g.center.y);
        g.velocity=g.velocity.add(0,-g.gravity,0);
        if(g.falling)g.velocity=new Vec3(0,Math.max(-2.7,g.velocity.y),0);
        double advance=g.falling?g.velocity.length():Math.min(g.velocity.length(),Math.max(0,g.range-g.traveled));
        Vec3 move=g.velocity.normalize().scale(advance);
        List<Contact> face=new ArrayList<>();
        var hit=sweep(g,move,true,face);
        if(hit.t<=1){
            if(hit.body==null && hit.surface==null){cancel(g.owner);return;} // void/border/unloaded, no impact or wear
            g.center=g.center.add(move.scale(Math.max(0,hit.t-.0001)));
            trackThrow(g);
            boolean crater=crater(g,hit,face);
            boolean broken=crater || !g.falling && smashFace(g,hit,face);
            if(GROUPS.get(g.owner.getUUID())!=g)return;
            if(broken)g.traveled+=advance*hit.t;
            impact(g,hit,broken,crater);
            // Settle into the new bowl without a second impact or sweeping past bedrock.
            if(crater && g.fragments.isEmpty() && GROUPS.get(g.owner.getUUID())==g)settle(g);
            return;
        }
        g.center=g.center.add(move);
        trackThrow(g);
        if(!g.falling){
            g.traveled+=advance;
            if(g.traveled>=g.range-1e-7)drop(g);
        }
        if((g.age&1)==0)snapshot(g);
    }
    private static boolean crater(Group g,Stop hit,List<Contact> face){
        if(hit.normal!=Direction.UP || g.velocity.y>-.8 || face.isEmpty())return false;
        double height=g.peakY-g.center.y;
        if(height<5)return false;

        double force=g.mass*(.35+.65*g.power/40d)*Math.min(1,Math.sqrt(height/28));
        return craterAt(g,face,force);
    }
    // Natural reserves measure trace magnetism (at most six), not physical weight.
    private static double physicalMass(Group g){
        double weight=0;
        for(var member:g.members){
            var piece=member.piece;
            weight+=MagnetoMetal.isMetal(piece.state())?piece.remaining()
                :60d*member.hardness*piece.remaining()/piece.capacity();
        }
        return Math.cbrt(weight/300d);
    }
    private static boolean craterAt(Group g,List<Contact> face,double force){
        if(force<.45)return false;

        // Start at the contact nearest the formation centre, never at an arbitrary corner.
        var first=Collections.min(face,Comparator.comparingDouble(c->c.pos.distToCenterSqr(g.center)));
        var at=first.pos;
        float hardness=first.part.hardness;
        if(!MagnetoBlockEscrow.smash(g.owner,g.level,at,first.state,hardness))return false;
        int radius=Math.min(6,2+(int)force),depth=Math.min(4,1+(int)(force*.85));
        var level=g.level;
        for(int x=-radius;x<=radius;x++)for(int z=-radius;z<=radius;z++){
            double fraction=1-(x*x+z*z)/(double)(radius*radius);
            if(fraction<=0)continue;
            int layers=(int)Math.ceil(depth*fraction);
            for(int y=0;y<layers;y++){
                if(x==0 && z==0 && y==0)continue;
                if(GROUPS.get(g.owner.getUUID())!=g)return true;
                var pos=at.offset(x,-y,z);
                if(!level.isInWorldBounds(pos)||!level.hasChunkAt(pos))break;
                var state=level.getBlockState(pos);
                if(state.isAir() || !MagnetoBlockEscrow.smash(g.owner,level,pos,state,hardness))break;
            }
        }
        var center=Vec3.atBottomCenterOf(at.above());
        level.playSound(null,at,SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,3f,.68f);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,center.x,center.y,center.z,1,0,0,0,0);
        var debris=new BlockParticleOption(ParticleTypes.BLOCK,first.state);
        for(int i=0;i<32;i++){
            double angle=i*Math.PI/16,dx=Math.cos(angle),dz=Math.sin(angle);
            level.sendParticles(debris,center.x+dx,center.y,center.z+dz,0,dx,.65+level.random.nextDouble(),dz,.45);
            level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,center.x+dx*radius*.8,center.y,center.z+dz*radius*.8,0,dx,.35,dz,.07);
        }
        return true;
    }
    private static void drop(Group g){
        g.falling=true;g.velocity=new Vec3(0,Math.min(0,g.velocity.y),0);snapshot(g);
    }
    private static boolean damageable(Group g,LivingEntity target){
        var owner=g.owner;
        if(target==owner || !target.isAlive() || target.isSpectator() || target.isInvulnerable()
            || target.isAlliedTo(owner) || owner.isAlliedTo(target))return false;
        if(target instanceof ServerPlayer p)return !p.isCreative() && owner.server.isPvpAllowed() && owner.canHarmPlayer(p);
        return target instanceof Mob && !(target instanceof net.minecraft.world.entity.OwnableEntity pet && pet.getOwnerUUID()!=null);
    }

    private static void shockwave(Group g,Stop hit,Vec3 spot,double speed){
        double radius=Math.min(5,1.25+.6*g.mass+g.power*.03);
        float damage=MagnetoControlMath.damage(g.members.size(),g.meanRemaining,g.power,speed);
        var bounds=new AABB(spot,spot);
        for(var m:g.members)bounds=bounds.minmax(new AABB(g.center.add(m.offset),g.center.add(m.offset)));
        boolean credited=false;
        for(var target:g.level.getEntitiesOfClass(LivingEntity.class,bounds.inflate(radius+1),e->damageable(g,e))){
            if(g.members.size()==1 && target!=hit.body)continue;
            // Distance to the closest occupied cell, so a wide sheet hits across its entire face.
            var box=target.getBoundingBox().inflate(.5);
            double best=Double.MAX_VALUE;
            Vec3 from=spot;
            for(var m:g.members){
                var point=g.center.add(m.offset);
                double d=box.distanceToSqr(point);
                if(d<best){best=d;from=point;}
            }
            var center=box.getCenter();
            if(target!=hit.body && (best>=radius*radius || g.level.clip(new ClipContext(from,center,
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,g.owner)).getType()!=HitResult.Type.MISS))continue;
            float fraction=target==hit.body?1f:1f-(float)(Math.sqrt(best)/radius);
            if(net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.entity.player.AttackEntityEvent(g.owner,target)))continue;
            if(GROUPS.get(g.owner.getUUID())!=g)return;
            if(!damageable(g,target) || target.level()!=g.level)continue;
            boolean hostile=target instanceof Mob mob && MagneticGather.hostileMob(g.owner,mob);
            float before=target.getHealth()+target.getAbsorptionAmount();
            if(!target.hurt(g.owner.damageSources().thrown(g.owner,g.owner),damage*fraction)
                || target.getHealth()+target.getAbsorptionAmount()>=before)continue;
            if(!credited && hostile){
                MagnetoProgression.recordGatherHit(g.owner);credited=true;
            }
            var push=center.subtract(g.center).multiply(1,0,1).normalize().scale(fraction*(.45+g.power*.016));
            target.push(push.x,.12+.38*fraction,push.z);target.hurtMarked=true;
        }
    }
    private static void scatter(Group g){
        for(var it=g.members.listIterator();it.hasNext();){
            var m=it.next();
            var v=g.fragments.get(m.piece.id());
            var center=g.center.add(m.offset);
            var box=new AABB(center,center).inflate(EDGE);
            var path=box.expandTowards(v);
            if(!g.level.hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),BlockPos.containing(path.maxX,path.maxY,path.maxZ))
                || !g.level.getWorldBorder().isWithinBounds(path) || path.minY<g.level.getMinBuildHeight() || path.maxY>g.level.getMaxBuildHeight())continue;
            var step=net.minecraft.world.entity.Entity.collideBoundingBox(g.owner,v,box,g.level,List.of());
            it.set(new Member(m.piece,m.offset.add(step),m.hardness));
            g.fragments.put(m.piece.id(),step.scale(.84).add(0,-.09,0));
        }
        trackThrow(g);
        if(++g.burstAge%2==0)snapshot(g);
        if(g.burstAge>=10)settle(g);
    }

    private static void impact(Group g,Stop hit,boolean broken,boolean crater){
        var struck=hit.part;Vec3 spot=g.center.add(struck.offset);double speed=g.velocity.length();
        snapshot(g);
        MagnetoBlockControlSync.impact(g.owner,g.id,struck.piece.origin(),struck.piece.state(),spot);
        MagnetoBlockFeedback.contact(g.level,spot,hit.surface==null?struck.piece.state():hit.surface,g.members.size());
        boolean burst=g.launched && g.members.size()>1;
        if(burst || hit.body!=null){
            if(hit.body!=null)g.contacts.add(hit.body.getUUID());
            shockwave(g,hit,spot,speed);
            if(burst && !crater){
                g.level.playSound(null,BlockPos.containing(spot),SoundEvents.GENERIC_EXPLODE,SoundSource.PLAYERS,1.6f,.95f-g.power*.008f);
                g.level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,spot.x,spot.y,spot.z,1,0,0,0,0);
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
        if(burst){
            for(var m:g.members){
                var r=g.level.random;
                var direction=m.offset.add(r.nextDouble()-.5,0,r.nextDouble()-.5).multiply(1,0,1).normalize();
                g.fragments.put(m.piece.id(),direction.scale(.24+.007*g.power+.22*r.nextDouble()).add(0,.16+.35*r.nextDouble(),0));
            }
            return;
        }
        if(broken)return; // Re-sweep from contact next tick, including any surviving obstacles.
        if(hit.normal==Direction.UP)settle(g);
        else drop(g); // creature, vertical wall, or ceiling: survivors lose propulsion, not airborne placement
    }
    private static void settle(Group g){
        if(!GROUPS.remove(g.owner.getUUID(),g))return;
        var anchor=g.members.get(0);
        BlockPos translation=BlockPos.containing(g.center.add(anchor.offset)).subtract(anchor.piece.origin());
        var ordered=new ArrayList<>(g.members);ordered.sort(Comparator.comparingInt(m->m.piece.origin().getY()));
        // The rim of a sphere can be several cells above its first contact. Settle each
        // column bottom-up to its own support, even at a cliff edge.
        for(var m:ordered){
            BlockPos dest=g.fragments.isEmpty()?m.piece.origin().offset(translation):BlockPos.containing(g.center.add(m.offset));
            while(dest.getY()>g.level.getMinBuildHeight() && g.level.isInWorldBounds(dest) && g.level.hasChunkAt(dest)
                    && g.level.isEmptyBlock(dest) && g.level.isEmptyBlock(dest.below())){
                if(!g.level.getEntitiesOfClass(LivingEntity.class,new AABB(dest).deflate(.001),
                        e->e.isAlive() && !e.isSpectator()).isEmpty())break;
                dest=dest.below();
            }
            BlockPos landing=null;
            for(var candidate:BlockPos.withinManhattan(dest,2,2,2)){
                if(!g.sources.contains(candidate) && MagnetoBlockEscrow.canLand(g.owner,g.level,m.piece,candidate)
                    && g.level.getEntitiesOfClass(LivingEntity.class,new AABB(candidate).deflate(.001),
                        e->e.isAlive() && !e.isSpectator()).isEmpty()){
                    landing=candidate.immutable();
                    break;
                }
            }
            MagnetoBlockEscrow.trackThrow(g.level,m.piece,dest);
            MagnetoBlockEscrow.land(g.owner,g.level,m.piece,landing);
        }
        MagnetoBlockControlSync.clear(g.owner,g.id);
    }
    private static final Map<UUID,Toss> THROWS=new HashMap<>();
    private static final class Toss {
        final ServerPlayer owner;
        final LivingEntity victim;
        final UUID id;
        final int charge;
        Vec3 velocity,position;
        int age;
        Toss(ServerPlayer owner,LivingEntity victim,UUID id,int charge){
            this.owner=owner;this.victim=victim;this.id=id;this.charge=charge;
            velocity=victim.getDeltaMovement();position=victim.position();
        }
        boolean finished(){
            var level=owner.serverLevel();
            if(++age>60 || !owner.isAlive() || owner.isRemoved() || !victim.isAlive() || victim.isRemoved()
                || victim.level()!=level || victim.isPassenger() || victim.isInWaterOrBubble() || victim.isInLava()
                || victim.isAlliedTo(owner) || victim instanceof ServerPlayer other && !playerGripAllowed(owner,other))return true;
            var moved=victim.position().subtract(position);
            if(moved.lengthSqr()>25)return true;
            var box=victim.getBoundingBox();
            // Test the face actually reached, not a future ray hit or a floor parallel to the throw.
            for(var side:Direction.values()){
                var normal=Vec3.atLowerCornerOf(side.getNormal());
                double speed=velocity.dot(normal);
                if(speed<.32 || moved.dot(normal)<-.01)continue;
                var probe=box.deflate(.005).move(normal.scale(.025));
                for(var shape:level.getBlockCollisions(victim,probe)){
                    var bb=shape.bounds();
                    var c=box.getCenter();
                    var hit=new Vec3(Mth.clamp(c.x,bb.minX,bb.maxX),Mth.clamp(c.y,bb.minY,bb.maxY),Mth.clamp(c.z,bb.minZ,bb.maxZ));
                    var pos=BlockPos.containing(hit.add(normal.scale(.002)));
                    var state=level.getBlockState(pos);
                    if(state.isAir())continue;
                    float power=charge/40f;
                    float damage=(float)Math.min(18,2+8*power+2.5*speed);
                    THROWS.remove(victim.getUUID(),this);
                    if(victim instanceof ServerPlayer other && (vetoed(owner,other)||!playerGripAllowed(owner,other)))return true;
                    victim.hurt(owner.damageSources().thrown(owner,owner),damage);
                    MagnetoBlockFeedback.slam(owner,id,hit,state,charge);
                    return true;
                }
            }
            if(charge>=16 && moved.lengthSqr()>.36){
                var c=box.getCenter();
                level.sendParticles(ParticleTypes.CLOUD,c.x,c.y,c.z,charge==40?4:1,.15,.18,.15,.025);
            }
            if(!(victim instanceof ServerPlayer) || moved.lengthSqr()>.001)
                velocity=victim instanceof ServerPlayer?moved:victim.getDeltaMovement();
            position=victim.position();
            return victim.onGround() && velocity.horizontalDistanceSqr()<.09;
        }
    }
    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent e){
        if(e.phase==TickEvent.Phase.END)DIGS.entrySet().removeIf(entry->{
            var d=entry.getValue();
            if(!d.cell.isRemoved() && d.cell.level().getGameTime()-d.tick<=1)return false;
            d.cell.stage(-1);return true;
        });
        if(e.phase==TickEvent.Phase.END)for(var t:List.copyOf(THROWS.values()))
            if(t.owner.server==e.getServer() && t.finished())THROWS.remove(t.victim.getUUID(),t);
        if(e.phase==TickEvent.Phase.END)for(var g:List.copyOf(GROUPS.values()))
            if(g.level.getServer()==e.getServer() && GROUPS.get(g.owner.getUUID())==g)advance(g);
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void death(LivingDeathEvent e){if(e.getEntity() instanceof ServerPlayer p){cancel(p);PREFS.remove(p);}}
    @SubscribeEvent public static void stop(ServerStoppingEvent e){
        for(var g:List.copyOf(GROUPS.values()))if(g.level.getServer()==e.getServer())cancel(g.owner);
        DIGS.clear();
        THROWS.values().removeIf(t->t.owner.server==e.getServer());
        PREFS.keySet().removeIf(p->p.getServer()==e.getServer());
    }
}
