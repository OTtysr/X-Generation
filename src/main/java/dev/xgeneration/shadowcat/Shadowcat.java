package dev.xgeneration.shadowcat;

import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

/** Server-authoritative phase sessions. No gamemode, flight permission or noPhysics flag is modified. */
public final class Shadowcat {
    public static final ResourceLocation ID=XGeneration.id("shadowcat");
    public static final int MAX_ENERGY=100, LEVEL_TWO_ENERGY=200, MIN_START=10, START_COST=2, LEASE=14;
    private static final int TICKS_PER_SECOND=20;
    private static final String DATA="xgeneration.shadowcat.phase", ANCHOR="recovery";
    private static final String ENERGY="energy", CAPACITY="energy_capacity", DRAIN_REMAINDER="energy_drain_remainder";
    private static final double EPS=.0001;
    static final byte OFF=0, HOLD=1, TOGGLE=2, PASSENGER=3, RECOVERY=4;
    private static final int LATCH_WINDOW=14; // 6 client ticks + room for ordinary network jitter.
    private static final Map<ServerPlayer,Phase> PHASES=new WeakHashMap<>();
    private static final Map<ServerPlayer,Integer> SENT=new WeakHashMap<>();
    private Shadowcat() {}
    private static final class Phase {
        final ResourceKey<Level> dimension; final UUID owner; byte mode; final int request; final long opened;
        final ArrayDeque<Vec3> clearPoints=new ArrayDeque<>();
        final Vec3 origin; long until; boolean settling;
        Vec3 lastSample, entry;
        BlockPos firstSolid,lastSolid;
        Phase(ServerPlayer p, UUID owner, byte mode, int request) {
            this.owner=owner;this.mode=mode;this.request=request;dimension=p.level().dimension();origin=p.position();
            clearPoints.addFirst(p.position());lastSample=p.position();opened=p.level().getGameTime();until=opened+LEASE;
        }
    }
    public static void init(IEventBus unused) {
        ShadowcatNet.register();
        var f=MinecraftForge.EVENT_BUS;
        f.addListener(Shadowcat::tick); f.addListener(Shadowcat::tracking);
        f.addListener(Shadowcat::logout); f.addListener(Shadowcat::login); f.addListener(Shadowcat::dimension);
        f.addListener(EventPriority.HIGHEST,Shadowcat::attack);
        f.addListener(EventPriority.HIGHEST,Shadowcat::melee);
        f.addListener(EventPriority.HIGHEST,Shadowcat::projectile);
        f.addListener(EventPriority.HIGHEST,Shadowcat::useItem);
        f.addListener(EventPriority.HIGHEST,Shadowcat::useBlock);
        f.addListener(EventPriority.HIGHEST,Shadowcat::dig);
        f.addListener(EventPriority.HIGHEST,Shadowcat::death);
        f.addListener(EventPriority.NORMAL,ShadowcatPhysique::fall);
    }
    public static boolean powered(Player p){return PowerUtil.hasPower(p,ID)||SuperpowerUtil.getSuperpowerIds(p).contains(ID);}
    public static boolean active(Player p){return p.level().isClientSide?ShadowcatNet.clientActive(p):p instanceof ServerPlayer s&&PHASES.containsKey(s);}
    public static boolean isPassenger(ServerPlayer p){var s=PHASES.get(p);return s!=null&&s.owner!=null;}
    public static boolean isPassengerOf(ServerPlayer rider,ServerPlayer owner){
        var s=PHASES.get(rider);
        return s!=null&&!s.settling&&owner.getUUID().equals(s.owner)&&s.dimension.equals(rider.level().dimension());
    }
    public static boolean isOwnerActive(ServerPlayer p){var s=PHASES.get(p);return s!=null&&!s.settling&&s.owner==null;}
    public static boolean toggled(Player p){
        return p.level().isClientSide ? ShadowcatNet.clientToggled(p) : p instanceof ServerPlayer s&&mode(s)==TOGGLE;
    }
    private static byte mode(ServerPlayer p){
        var s=PHASES.get(p);return s==null ? OFF : s.settling ? RECOVERY : s.mode;
    }
    private static CompoundTag read(Player p){return p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(DATA);}
    private static CompoundTag edit(Player p){
        var n=p.getPersistentData();if(!n.contains(Player.PERSISTED_NBT_TAG,10))n.put(Player.PERSISTED_NBT_TAG,new CompoundTag());
        var k=n.getCompound(Player.PERSISTED_NBT_TAG);if(!k.contains(DATA,10))k.put(DATA,new CompoundTag());return k.getCompound(DATA);
    }
    public static int maxEnergy(Player p){return ShadowcatProgress.level(p)>=2?LEVEL_TWO_ENERGY:MAX_ENERGY;}
    /** Solo channel rate; the server applies the live linked-player multiplier separately. */
    public static int drainPerSecond(Player p){return ShadowcatProgress.level(p)>=2?8:10;}
    public static int energy(Player p){
        int max=maxEnergy(p);
        if(p.level().isClientSide)return Mth.clamp(ShadowcatNet.clientEnergy(p),0,max);
        var n=read(p);
        if(!n.contains(ENERGY))return max;
        int stored=n.getInt(ENERGY);
        if(max==LEVEL_TWO_ENERGY&&n.getInt(CAPACITY)<LEVEL_TWO_ENERGY){
            // Old saves and the natural upgrade both preserve the amount already spent.
            // A value already over the old cap is already in the larger range.
            int migrated=stored>MAX_ENERGY?Mth.clamp(stored,0,max):max-MAX_ENERGY+Mth.clamp(stored,0,MAX_ENERGY);
            var updated=edit(p);
            updated.putInt(CAPACITY,LEVEL_TWO_ENERGY);updated.putInt(ENERGY,migrated);
            return migrated;
        }
        return Mth.clamp(stored,0,max);
    }
    private static void energy(ServerPlayer p,int amount){
        int max=maxEnergy(p);var data=edit(p);
        if(max==LEVEL_TWO_ENERGY)data.putInt(CAPACITY,LEVEL_TWO_ENERGY);
        data.putInt(ENERGY,Mth.clamp(amount,0,max));
    }
    private static int phaseDrain(ServerPlayer p){
        int remaining=energy(p);var data=edit(p);
        // Use the owner plus every currently valid, consented link after tether cleanup.
        // Carry fractional drain through casts, detachments and saves so rapid partner
        // changes cannot dodge a partial point. Long math also covers multi-point ticks.
        long subjects=ShadowcatProgress.level(p)>=2?1L+Math.max(0,ShadowcatPassenger.passengerCount(p)):1L;
        long credit=Mth.clamp(data.getInt(DRAIN_REMAINDER),0,TICKS_PER_SECOND-1)+subjects*drainPerSecond(p);
        data.putInt(DRAIN_REMAINDER,(int)(credit%TICKS_PER_SECOND));
        long debit=credit/TICKS_PER_SECOND;
        if(debit>0){remaining=(int)Math.max(0L,remaining-debit);energy(p,remaining);}
        return remaining;
    }
    private static boolean eligible(ServerPlayer p){
        return p.isAlive()&&!p.isRemoved()&&!p.isSpectator()&&!p.isPassenger()&&!p.isSleeping();
    }
    public static void start(ServerPlayer p){start(p,0);}
    static void start(ServerPlayer p,int request){begin(p,request);}
    static void latch(ServerPlayer p,int request){
        var s=PHASES.get(p);
        if(s==null||s.settling||s.owner!=null||s.mode!=HOLD||request==0||s.request!=request)return;
        long now=p.level().getGameTime();
        if(!s.dimension.equals(p.level().dimension())||!eligible(p)||!powered(p)||energy(p)<=0||
           now>s.until||now-s.opened>LATCH_WINDOW){
            release(p,s);return;
        }
        // A short tap changes mode in place: no second stamina charge, crossing reset or passenger handshake.
        s.mode=TOGGLE;s.until=now+LEASE;
        ShadowcatNet.phase(p,TOGGLE,request);
    }
    /** Gives the owning client one unconditional safe exit on interruption, without affecting its own passenger status. */
    public static void cancel(ServerPlayer p){
        var s=PHASES.get(p);if(s!=null&&s.owner==null&&!s.settling)release(p,s);
    }
    private static void begin(ServerPlayer p,int request){
        if(!eligible(p)||p.isVehicle()||PHASES.containsKey(p)||!powered(p)||energy(p)<MIN_START||!clear(p,p.position()))return;
        energy(p,energy(p)-START_COST);
        ShadowcatDive.reset(p);
        PHASES.put(p,new Phase(p,null,HOLD,request)); p.stopUsingItem();
        ShadowcatPhysique.refresh(p,true);
        ShadowcatNet.phase(p,HOLD,request);sync(p);
        if(ShadowcatProgress.level(p)>=2)ShadowcatPassenger.start(p);
    }
    public static void input(ServerPlayer p,boolean held){
        var s=PHASES.get(p);if(s==null||s.owner!=null||s.settling)return;
        if(held)s.until=p.level().getGameTime()+LEASE;
        else if(s.mode==HOLD)release(p,s);
    }
    private static void release(ServerPlayer p,Phase s){ sample(p,s);stop(p,s,true); }
    public static boolean beginPassenger(ServerPlayer p,ServerPlayer owner){
        var leader=PHASES.get(owner);
        if(p==owner||!eligible(p)||p.isVehicle()||p.level()!=owner.level()||PHASES.containsKey(p)||
            p.distanceToSqr(owner)>9||!clear(p,p.position())||leader==null||leader.owner!=null||leader.settling||
            !eligible(owner)||owner.isVehicle()||!leader.dimension.equals(owner.level().dimension())||
            owner.level().getGameTime()>leader.until||!powered(owner)||ShadowcatProgress.level(owner)<2||energy(owner)<=0)return false;
        // Mid-phase handoff always records the rider's own current clear position.
        // The leader's safety history and the time/energy of their cast stay intact.
        ShadowcatDive.reset(p);
        PHASES.put(p,new Phase(p,owner.getUUID(),PASSENGER,0));p.stopUsingItem();
        ShadowcatPhysique.refresh(p,powered(p));ShadowcatNet.phase(p,PASSENGER);
        return true;
    }
    public static void endPassenger(ServerPlayer p){var s=PHASES.get(p);if(s!=null&&s.owner!=null)stop(p,s,true);}
    /** Raw queries deliberately do not use the phased player's collision filter. */
    private static AABB box(ServerPlayer p,Vec3 pos){return p.getBoundingBox().move(pos.subtract(p.position())).deflate(EPS);}
    public static boolean canOccupy(ServerPlayer p,Vec3 pos){
        if(!Double.isFinite(pos.x)||!Double.isFinite(pos.y)||!Double.isFinite(pos.z))return false;
        var b=box(p,pos);var l=p.serverLevel();
        return b.minY>=l.getMinBuildHeight()&&b.maxY<=l.getMaxBuildHeight()&&
            b.minX>=l.getWorldBorder().getMinX()&&b.maxX<=l.getWorldBorder().getMaxX()&&
            b.minZ>=l.getWorldBorder().getMinZ()&&b.maxZ<=l.getWorldBorder().getMaxZ()&&
            l.hasChunksAt(BlockPos.containing(b.minX,b.minY,b.minZ),BlockPos.containing(b.maxX,b.maxY,b.maxZ));
    }
    private static boolean clear(ServerPlayer p,Vec3 pos){
        return canOccupy(p,pos)&&!p.level().getBlockCollisions(null,box(p,pos)).iterator().hasNext();
    }
    public static boolean insideSolid(Player p){
        return p.level().getBlockCollisions(null,p.getBoundingBox().deflate(EPS)).iterator().hasNext();
    }
    private static BlockPos intersected(ServerPlayer p){
        var b=box(p,p.position());var level=p.serverLevel();
        for(var pos:BlockPos.betweenClosed(Mth.floor(b.minX)-1,Mth.floor(b.minY)-1,Mth.floor(b.minZ)-1,
                Mth.floor(b.maxX)+1,Mth.floor(b.maxY)+1,Mth.floor(b.maxZ)+1)){
            if(!level.hasChunkAt(pos))continue;
            var state=level.getBlockState(pos);
            if(state.isAir())continue;
            var shape=state.getCollisionShape(level,pos);
            for(AABB part: shape.toAabbs())if(part.move(pos).intersects(b))return pos.immutable();
        }return null;
    }
    private static void resetCrossing(Phase s){s.entry=null;s.firstSolid=null;s.lastSolid=null;}
    private static boolean crossed(Vec3 old,Vec3 now,BlockPos first){
        if(first==null||old==null)return false;
        // Exiting through the face we entered never grants progression.
        return (old.x<=first.getX()+EPS&&now.x>=first.getX()+1-EPS)||
               (old.x>=first.getX()+1-EPS&&now.x<=first.getX()+EPS)||
               (old.z<=first.getZ()+EPS&&now.z>=first.getZ()+1-EPS)||
               (old.z>=first.getZ()+1-EPS&&now.z<=first.getZ()+EPS);
    }
    private static void sample(ServerPlayer p,Phase s){
        Vec3 here=p.position();
        if(here.distanceToSqr(s.lastSample)>16){resetCrossing(s);if(clear(p,here)){s.clearPoints.clear();s.clearPoints.addFirst(here);edit(p).remove(ANCHOR);}} // Disregard unrelated teleports for training.
        s.lastSample=here;
        if(!canOccupy(p,here))return;
        if(clear(p,here)){
            if(s.owner==null&&crossed(s.entry,here,s.firstSolid)){
                ShadowcatProgress.recordCrossing(p,s.firstSolid,s.lastSolid==null?s.firstSolid:s.lastSolid);
            }
            if(s.firstSolid!=null)edit(p).remove(ANCHOR);
            resetCrossing(s);
            if(s.clearPoints.peekFirst().distanceToSqr(here)>.005){
                s.clearPoints.addFirst(here);if(s.clearPoints.size()>40)s.clearPoints.removeLast();
            }
        } else {
            var hit=intersected(p);
            if(hit!=null){
                if(s.firstSolid==null){
                    s.entry=s.clearPoints.peekFirst();s.firstSolid=hit;saveAnchor(p,s.entry);
                }
                s.lastSolid=hit;
            }
        }
    }
    private static void saveAnchor(ServerPlayer p,Vec3 pos){
        var n=new CompoundTag();n.putString("dim",p.level().dimension().location().toString());
        n.putDouble("x",pos.x);n.putDouble("y",pos.y);n.putDouble("z",pos.z);edit(p).put(ANCHOR,n);
    }
    private static void restoreLogin(ServerPlayer p){
        var n=read(p).getCompound(ANCHOR);
        if(n.isEmpty())return;
        if(!p.level().dimension().location().toString().equals(n.getString("dim"))||clear(p,p.position())){edit(p).remove(ANCHOR);return;}
        var q=new Vec3(n.getDouble("x"),n.getDouble("y"),n.getDouble("z"));
        var s=new Phase(p,null,RECOVERY,0);s.clearPoints.clear();s.clearPoints.addFirst(q);s.settling=true;
        PHASES.put(p,s);stop(p,s,true);
        if(PHASES.containsKey(p))ShadowcatNet.phase(p,RECOVERY);
    }
    private static Vec3 fallback(ServerPlayer p,Phase s){
        for(var v:s.clearPoints)if(clear(p,v))return v;
        if(clear(p,s.origin))return s.origin;
        // Terrain can change during a hold. Search near the last safe point, not through
        // an unvisited wall to its far side; never load new chunks for the search.
        var f=s.clearPoints.peekFirst();if(f==null)return null;
        for(int r=0;r<=3;r++)for(int dy=0;dy<=4;dy++)for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
            var q=f.add(dx,dy,dz);if(clear(p,q))return q;
        }
        // If construction sealed all previous footholds, use a nearby loaded surface.
        // Avoid forced chunk loads and unsafe water/lava drop-offs in this emergency fallback.
        ServerLevel world=p.serverLevel();
        for(int r=0;r<=8;r++)for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
            int x=Mth.floor(f.x)+dx,z=Mth.floor(f.z)+dz;
            if(!world.hasChunkAt(new BlockPos(x,world.getMinBuildHeight(),z)))continue;
            int y=world.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,x,z);
            BlockPos floor=new BlockPos(x,y-1,z);
            if(y<=world.getMinBuildHeight() || !world.getFluidState(floor).isEmpty() ||
                    !world.getBlockState(floor).isFaceSturdy(world,floor,net.minecraft.core.Direction.UP))continue;
            Vec3 q=new Vec3(x+.5,y,z+.5);if(clear(p,q))return q;
        }
        return null;
    }
    private static void stop(ServerPlayer p,Phase s,boolean resolve){
        if(PHASES.get(p)!=s)return;
        boolean wasSettling=s.settling;
        s.settling=true;ShadowcatDive.reset(p);
        if(s.owner==null)ShadowcatPassenger.stop(p);
        if(resolve&&p.isAlive()&&p.level().dimension().equals(s.dimension)&&!clear(p,p.position())){
            var v=fallback(p,s);
            if(v==null){
                // Never materialize inside a blocked safety anchor. Retry without combat immunity.
                if(!wasSettling)ShadowcatNet.phase(p,RECOVERY);
                return;
            }
            p.connection.teleport(v.x,v.y,v.z,p.getYRot(),p.getXRot());p.setDeltaMovement(Vec3.ZERO);
        }
        PHASES.remove(p);edit(p).remove(ANCHOR);
        ShadowcatPhysique.refresh(p,powered(p));ShadowcatNet.phase(p,OFF);
    }
    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        var s=PHASES.get(p);boolean owner=powered(p);
        ShadowcatPhysique.refresh(p,owner);
        if(s!=null) {
            if(!s.dimension.equals(p.level().dimension())||!p.isAlive()){stop(p,s,false);return;}
            if(s.settling){if(p.tickCount%4==0)stop(p,s,true);return;}
            if(!eligible(p)||!canOccupy(p,p.position())){stop(p,s,true);return;}
            if(s.owner!=null) {
                ServerPlayer leader=p.server.getPlayerList().getPlayer(s.owner);
                if(leader==null||leader.level()!=p.level()||!isOwnerActive(leader)){stop(p,s,true);return;}
                sample(p,s);return;
            }
            if(!owner||p.level().getGameTime()>s.until||energy(p)<=0){stop(p,s,true);return;}
            ShadowcatDive.observe(p,s.lastSample);
            sample(p,s);
            ShadowcatPassenger.tick(p);
            if(phaseDrain(p)==0){stop(p,s,true);sync(p);return;}
        } else if(owner&&p.tickCount%4==0&&energy(p)<maxEnergy(p))energy(p,energy(p)+1);
        if(owner)sync(p);
        else if(SENT.remove(p)!=null)ShadowcatNet.meter(p,MAX_ENERGY,0);
    }
    private static void sync(ServerPlayer p){
        int energy=energy(p),progress=ShadowcatProgress.count(p),packed=energy|(progress<<8);
        if(SENT.getOrDefault(p,-1)!=packed){SENT.put(p,packed);ShadowcatNet.meter(p,energy,progress);}
    }
    private static void tracking(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer v&&e.getTarget() instanceof ServerPlayer p&&active(p))ShadowcatNet.track(v,p,mode(p));
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            var s=PHASES.get(p);if(s!=null)stop(p,s,true);PHASES.remove(p);SENT.remove(p);ShadowcatDive.reset(p);
        }
    }
    private static void login(PlayerEvent.PlayerLoggedInEvent e){
        if(e.getEntity() instanceof ServerPlayer p){restoreLogin(p);ShadowcatPhysique.refresh(p,powered(p));SENT.remove(p);}
    }
    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p){var s=PHASES.get(p);if(s!=null)stop(p,s,false);SENT.remove(p);}
    }
    private static void death(LivingDeathEvent e){
        if(e.getEntity() instanceof ServerPlayer p){var s=PHASES.get(p);if(s!=null)stop(p,s,false);}
    }
    // A trapped recovery retry is never blanket combat immunity.
    private static boolean combatPhase(Player p){
        if(!(p instanceof ServerPlayer s))return active(p);
        var phase=PHASES.get(s);return phase!=null&&!phase.settling;
    }
    private static void attack(LivingAttackEvent e){
        var source=e.getSource();
        if(source.getEntity() instanceof Player attacker&&active(attacker)){e.setCanceled(true);return;}
        if(e.getEntity() instanceof Player p&&active(p)&&!source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)&&
          (source.is(net.minecraft.world.damagesource.DamageTypes.IN_WALL)||combatPhase(p)&&
            (source.getEntity()!=null||source.is(DamageTypeTags.IS_PROJECTILE)||source.is(DamageTypeTags.IS_EXPLOSION))))e.setCanceled(true);
    }
    private static void melee(AttackEntityEvent e){if(active(e.getEntity()))e.setCanceled(true);}
    private static void projectile(ProjectileImpactEvent e){
        if(e.getRayTraceResult() instanceof net.minecraft.world.phys.EntityHitResult h&&h.getEntity() instanceof Player p&&combatPhase(p))
            e.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
    }
    private static void useItem(PlayerInteractEvent.RightClickItem e){if(active(e.getEntity()))e.setCanceled(true);}
    private static void useBlock(PlayerInteractEvent.RightClickBlock e){if(active(e.getEntity()))e.setCanceled(true);}
    private static void dig(PlayerInteractEvent.LeftClickBlock e){if(active(e.getEntity()))e.setCanceled(true);}
}
