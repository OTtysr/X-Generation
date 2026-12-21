package dev.xgeneration.storm;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.dimension.BuiltinDimensionTypes;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A fixed local Lv2 weather cast, or a read-only intake session during actual world rain. */
final class StormLevelTwoWeather {
    static final int LIFE=2*60*20, CHARGE_TICKS=50, CHARGE_LEASE=12, APPROACH_TICKS=9;
    static final int NATURAL_SNAPSHOT_TICKS=60;
    static final double RADIUS=160, NATURAL_VIEW_RADIUS=64, DRAIN_PER_TICK=1.05;
    // Measured from the actual cloud tile underside to the player's eye, not from the storm anchor.
    static final double DOWN_REACH=80.0, ABSORB_HORIZONTAL_REACH=2.5, CLOSE_REACH=3.15;
    static final int MIN_CLOUD_CAPACITY=32, MAX_CLOUD_CAPACITY=46, MAX_CLOUD_RESERVES=256;
    static final int CHARGE_CANCEL=0, CHARGE_HOLD=1, CHARGE_COMPLETE=2;
    private static final int FIELD_BEAT=20, CHARGE_BEAT=5, LOCAL_RESERVE_NEAR=5, NATURAL_RESERVE_NEAR=6;
    private static final double SIDE_REACH=2.35, MAX_STEP_SQR=16, EPS=.000001;

    private final ServerLevel level;
    private final int owner;
    private final Vec3 anchor;
    private final long castId,expires;
    private final boolean natural;
    private Vec3 naturalCenter;
    private boolean naturalPublished;
    private long nextField;
    private long chargeStarted=-1,chargeLease,nextCharge,lastDrawTick=Long.MIN_VALUE;
    private int selectedCloud=-1;
    private long selectedNaturalTile;
    private Vec3 checkpoint,lastCloud;
    private boolean stopped;
    private final Map<Integer,Double> reserves=new HashMap<>();
    private final Map<Long,Double> naturalReserves=new HashMap<>();

    private record Cloud(int key,long physical,Vec3 point) {}

    private StormLevelTwoWeather(ServerPlayer caster,Vec3 anchor,long now,boolean natural) {
        level=caster.serverLevel();
        owner=caster.getId();
        this.anchor=anchor;
        this.natural=natural;
        naturalCenter=anchor;
        castId=now;
        expires=natural?Long.MAX_VALUE:now+LIFE;
        nextField=now+FIELD_BEAT;
    }

    static StormLevelTwoWeather atCaster(ServerPlayer caster,long now) {
        return atAnchor(caster,caster.position(),now);
    }

    /** The supplied anchor is a position in the caster's current level (not a teleport destination). */
    static StormLevelTwoWeather atAnchor(ServerPlayer caster,Vec3 anchor,long now) {
        ServerLevel level=caster.serverLevel();
        if (!participant(caster) || !StormProgression.isLevelTwo(caster) || !canonicalClouds(level)
                || anchor==null || !finite(anchor)) return null;
        BlockPos p=BlockPos.containing(anchor);
        if (level.isOutsideBuildHeight(p) || !level.getWorldBorder().isWithinBounds(p) || !level.hasChunkAt(p))
            return null;
        return new StormLevelTwoWeather(caster,anchor,now,false);
    }

    static StormLevelTwoWeather atNaturalRain(ServerPlayer caster,long now) {
        ServerLevel level=caster.serverLevel();
        if (!participant(caster) || !StormProgression.isLevelTwo(caster) || !nativeRain(level)
                || !acceptsAltitude(caster.getEyeY()) || !naturalExposed(level,caster.getEyePosition())) return null;
        return new StormLevelTwoWeather(caster,caster.position(),now,true);
    }

    private static boolean nativeRain(Level level) {
        return canonicalClouds(level) && (level.isRaining() || level.isThundering());
    }

    /** Weather gate for wind, independent of the stronger physical sky-exposure rule for absorption. */
    static boolean naturalRainBiome(Level level,BlockPos pos) {
        return nativeRain(level) && level.getWorldBorder().isWithinBounds(pos) && level.hasChunkAt(pos)
                && level.getBiome(pos).value().getPrecipitationAt(pos)==Biome.Precipitation.RAIN;
    }

    /** The biome and an outside column must both report real precipitation, not artificial weather. */
    static boolean naturalExposed(Level level,Vec3 point) {
        if (!nativeRain(level) || !finite(point)) return false;
        BlockPos pos=BlockPos.containing(point);
        return !level.isOutsideBuildHeight(pos) && level.getWorldBorder().isWithinBounds(pos)
                && level.hasChunkAt(pos) && level.canSeeSky(pos)
                && level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING,pos).getY()<=pos.getY()
                && level.getBiome(pos).value().getPrecipitationAt(pos)==Biome.Precipitation.RAIN;
    }

    boolean coversCaster(ServerPlayer caster,long now) {
        return coversWeatherAt(caster,caster.getEyePosition(),now);
    }

    boolean coversWeatherAt(ServerPlayer caster,Vec3 observer,long now) {
        return !natural && active(caster,now) && finite(observer) && inside(observer,0);
    }

    private static boolean participant(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator();
    }

    private static boolean canonicalClouds(Level level) {
        return level.dimensionType().hasSkyLight()
                && level.dimensionType().effectsLocation().equals(BuiltinDimensionTypes.OVERWORLD_EFFECTS);
    }

    void begin() {
        if (natural) return;
        field(LIFE,castId);
        level.playSound(null,anchor.x,anchor.y+2,anchor.z,SoundEvents.WEATHER_RAIN,SoundSource.WEATHER,.62f,.96f);
    }

    boolean charging() { return chargeStarted>=0; }

    int cloudCapacity(int key) {
        if (key<0 || key>0xffff || !StormLevelTwoCloudMap.opaque(key&255,key>>>8)) return 0;
        long v=level.getSeed()^((key+1L)*0x9E3779B97F4A7C15L);
        v=(v^(v>>>30))*0xBF58476D1CE4E5B9L;
        v=(v^(v>>>27))*0x94D049BB133111EBL;
        return MIN_CLOUD_CAPACITY+Math.floorMod(v^(v>>>31),MAX_CLOUD_CAPACITY-MIN_CLOUD_CAPACITY+1);
    }

    double cloudRemaining(int key) {
        Double left=reserves.get(key);
        return left!=null?left:cloudCapacity(key);
    }

    private double remaining(int key,long physical) {
        return natural?naturalReserves.getOrDefault(physical,(double)cloudCapacity(key)):cloudRemaining(key);
    }

    double naturalCloudRemaining(int tileX,int tileZ,long now) {
        return remaining(tileKey(tileX,tileZ),physicalNaturalTile(tileX,tileZ,now));
    }

    private int fraction(int key,long physical) {
        int capacity=cloudCapacity(key);
        double left=remaining(key,physical);
        return capacity<=0 || left<=EPS ? 0 : Mth.clamp((int)Math.ceil(left*255/capacity),1,255);
    }

    boolean startCharge(ServerPlayer caster,long now,boolean flying) {
        if (charging() || !flying || !active(caster,now)
                || (StormEnergy.available(caster)>=StormEnergy.capacity(caster)-EPS && !Storm.canCloudOverload(caster,now)))
            return false;
        Cloud cloud=nearCloud(caster,now,-1);
        if (cloud==null) return false;
        selectedCloud=cloud.key;
        selectedNaturalTile=cloud.physical;
        chargeStarted=now;
        chargeLease=now+CHARGE_LEASE;
        nextCharge=now+CHARGE_BEAT;
        checkpoint=caster.position();
        lastCloud=cloud.point;
        lastDrawTick=Long.MIN_VALUE;
        if (natural) {
            naturalCenter=caster.position();
            naturalPublished=true;
            publishField(now);
        }
        charge(lastCloud,1,CHARGE_HOLD);
        return true;
    }

    void keepCharge(ServerPlayer caster,long now) {
        if (charging() && now<chargeLease && active(caster,now))
            chargeLease=now+CHARGE_LEASE;
    }

    void releaseCharge(ServerPlayer caster,long now) {
        if (!charging() || caster.getId()!=owner || caster.serverLevel()!=level) return;
        cancel();
        if (active(caster,now)) publishField(now);
    }

    /** Finishes a local cast at its deadline, or a natural session when the real rain ends. */
    boolean tick(ServerPlayer caster,long now,boolean flying) {
        if (!active(caster,now)) { stop(now); return true; }
        if (natural) naturalCenter=caster.position();
        if (charging()) {
            Cloud cloud=!flying || now>=chargeLease || checkpoint.distanceToSqr(caster.position())>MAX_STEP_SQR
                    ? null : nearCloud(caster,now,selectedCloud);
            if (cloud==null) {
                cancel();
                publishField(now);
            } else {
                checkpoint=caster.position();
                lastCloud=cloud.point;
                long age=now-chargeStarted;
                double left=remaining(selectedCloud,selectedNaturalTile);
                if (age>=APPROACH_TICKS && now>lastDrawTick && left>EPS) {
                    lastDrawTick=now;
                    double gained=Storm.receiveCloudEnergy(caster,this,now,Math.min(DRAIN_PER_TICK,left));
                    if (gained>0) {
                        left=Math.max(0,left-gained);
                        if (natural) naturalReserves.put(selectedNaturalTile,left<=EPS?0:left);
                        else reserves.put(selectedCloud,left<=EPS?0:left);
                    }
                }
                if (left<=EPS || Storm.cloudSparkedThisTick(caster,this,now)
                        || (StormEnergy.available(caster)>=StormEnergy.capacity(caster)-EPS
                        && !Storm.canContinueCloudOverload(caster,this,now))) {
                    charge(lastCloud,CHARGE_TICKS,CHARGE_COMPLETE);
                    stopHold();
                    publishField(now);
                    level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),
                            SoundEvents.TRIDENT_THUNDER,SoundSource.PLAYERS,.37f,1.45f);
                } else if (now>=nextCharge) {
                    charge(lastCloud,(int)Mth.clamp(age,1,CHARGE_TICKS),CHARGE_HOLD);
                    nextCharge=now+CHARGE_BEAT;
                }
            }
        }
        if (now>=nextField && (!natural || naturalPublished && acceptsAltitude(caster.getEyeY())))
            publishField(now);
        return false;
    }

    private void publishField(long now) {
        if (!natural || naturalPublished) field(natural?NATURAL_SNAPSHOT_TICKS:(int)(expires-now),now);
        nextField=now+FIELD_BEAT;
    }

    void stop(long now) {
        if (stopped) return;
        cancel();
        stopped=true;
        if (!natural || naturalPublished) field(0,now);
    }

    private void cancel() {
        if (!charging()) return;
        charge(lastCloud,0,CHARGE_CANCEL);
        stopHold();
    }

    private void stopHold() {
        chargeStarted=-1;
        chargeLease=nextCharge=0;
        lastDrawTick=Long.MIN_VALUE;
        selectedCloud=-1;
        selectedNaturalTile=0;
        checkpoint=lastCloud=null;
    }

    private boolean active(ServerPlayer caster,long now) {
        return !stopped && now>=castId && now<expires && participant(caster) && caster.getId()==owner
                && caster.serverLevel()==level && StormProgression.isLevelTwo(caster)
                && (!natural || nativeRain(level));
    }

    /** Both the server admission and client preview measure down from the real sky-tile underside. */
    static boolean acceptsAltitude(double y) {
        return y>=StormLevelTwoCloudMap.BASE_Y-DOWN_REACH
                && y<=StormLevelTwoCloudMap.BASE_Y+StormLevelTwoCloudMap.HEIGHT+CLOSE_REACH;
    }

    private Cloud nearCloud(ServerPlayer caster,long now,int latched) {
        Vec3 eye=caster.getEyePosition();
        if (!finite(eye) || !acceptsAltitude(eye.y)
                || (natural ? !naturalExposed(level,eye) : !inside(eye,0))) return null;
        double drift=StormLevelTwoCloudMap.drift(now,0);
        int cx=StormLevelTwoCloudMap.tileX(eye.x,drift),cz=StormLevelTwoCloudMap.tileZ(eye.z);
        Cloud closest=null;
        double best=Double.POSITIVE_INFINITY;
        for (int x=cx-1;x<=cx+1;x++) for (int z=cz-1;z<=cz+1;z++) {
            int key=tileKey(x,z);
            long physical=natural?physicalNaturalTile(x,z,now):0;
            if (latched>=0 && (key!=latched || natural && physical!=selectedNaturalTile)) continue;
            Vec3 point=absorbPoint(eye,x,z,drift);
            if (point==null || remaining(key,physical)<=EPS) continue;
            double distance=eye.distanceToSqr(point);
            if (distance>best || (!natural && !inside(point,0)) || !clear(caster,eye,point)
                    || natural && !naturalExposed(level,point)) continue;
            closest=new Cloud(key,physical,point);
            best=distance;
        }
        return closest;
    }

    /** Geometry shared with the client preview, before checking reserve, field and line of sight. */
    static Vec3 absorbPoint(Vec3 eye,int tileX,int tileZ,double drift) {
        if (!finite(eye) || !Double.isFinite(drift) || !StormLevelTwoCloudMap.opaque(tileX,tileZ)) return null;
        double low=StormLevelTwoCloudMap.BASE_Y,high=low+StormLevelTwoCloudMap.HEIGHT;
        if (!acceptsAltitude(eye.y)) return null;
        double sx=StormLevelTwoCloudMap.lowerX(tileX,drift),sz=StormLevelTwoCloudMap.lowerZ(tileZ);
        double size=StormLevelTwoCloudMap.CELL;
        double x=Mth.clamp(eye.x,sx+.085,sx+size-.085),z=Mth.clamp(eye.z,sz+.085,sz+size-.085);
        boolean fromBelow=eye.y<low;
        double dx=(fromBelow?x:Mth.clamp(eye.x,sx,sx+size))-eye.x;
        double dz=(fromBelow?z:Mth.clamp(eye.z,sz,sz+size))-eye.z;
        double horizontal=fromBelow?ABSORB_HORIZONTAL_REACH:SIDE_REACH;
        if (dx*dx+dz*dz>horizontal*horizontal) return null;
        Vec3 point=new Vec3(x,Mth.clamp(eye.y+.34,low+.24,high-.24),z);
        return fromBelow || eye.distanceToSqr(point)<=CLOSE_REACH*CLOSE_REACH ? point : null;
    }

    private boolean inside(Vec3 p,double padding) {
        double x=p.x-anchor.x,z=p.z-anchor.z,r=RADIUS+padding;
        return x*x+z*z<=r*r;
    }

    private boolean clear(ServerPlayer caster,Vec3 from,Vec3 to) {
        BlockPos a=BlockPos.containing(from),b=BlockPos.containing(to);
        if (level.isOutsideBuildHeight(a) || level.isOutsideBuildHeight(b)
                || !level.getWorldBorder().isWithinBounds(a) || !level.getWorldBorder().isWithinBounds(b)) return false;
        for (int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for (int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster)).getType()
                ==HitResult.Type.MISS;
    }

    private static boolean finite(Vec3 p) {
        return p!=null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private void field(int remaining,long now) {
        if (natural) {
            int[] packed=remaining<=0?new int[0]:naturalSnapshot(naturalCenter,now);
            StormLevelTwoWeatherFx.field(level,owner,castId,naturalCenter,remaining,packed,true);
            return;
        }
        // FIELD is horizontally scoped, regardless of flight altitude. The actual reserve map is
        // never truncated: each viewer receives the physically relevant subset for this refresh.
        for (ServerPlayer viewer:level.players()) {
            Vec3 position=viewer.position();
            if (!inside(position,0)) continue;
            int[] packed=remaining<=0?new int[0]:localSnapshot(position,now);
            StormLevelTwoWeatherFx.fieldFor(level,viewer,owner,castId,anchor,remaining,packed);
        }
    }

    int[] localSnapshot(Vec3 viewer,long now) {
        if (natural || reserves.isEmpty()) return new int[0];
        double drift=StormLevelTwoCloudMap.drift(now,0);
        int vx=StormLevelTwoCloudMap.tileX(viewer.x,drift),vz=StormLevelTwoCloudMap.tileZ(viewer.z);
        int ax=StormLevelTwoCloudMap.tileX(anchor.x,drift),az=StormLevelTwoCloudMap.tileZ(anchor.z);
        int d=LOCAL_RESERVE_NEAR, side=d*2+1, count=0;
        int[] packed=new int[2*side*side]; // 242 maximum, independent of total depleted cells in R160.
        for (int z=vz-d;z<=vz+d;z++) for (int x=vx-d;x<=vx+d;x++) {
            int key=tileKey(x,z);
            if (reserves.containsKey(key)) packed[count++]=(key<<8)|fraction(key,0);
        }
        // Shared distant thunder picks around the original center still see its true reserve.
        for (int z=az-d;z<=az+d;z++) for (int x=ax-d;x<=ax+d;x++) {
            if (Math.abs(x-vx)<=d && Math.abs(z-vz)<=d) continue;
            int key=tileKey(x,z);
            if (reserves.containsKey(key)) packed[count++]=(key<<8)|fraction(key,0);
        }
        return Arrays.copyOf(packed,count);
    }

    private int[] naturalSnapshot(Vec3 center,long now) {
        if (naturalReserves.isEmpty()) return new int[0];
        int tx=StormLevelTwoCloudMap.tileX(center.x,StormLevelTwoCloudMap.drift(now,0));
        int tz=StormLevelTwoCloudMap.tileZ(center.z);
        int d=NATURAL_RESERVE_NEAR, side=d*2+1, count=0;
        int[] packed=new int[side*side];
        // The renderer only needs the nearby native texture indices, not all world-positioned reserves.
        for (int z=tz-d;z<=tz+d;z++) for (int x=tx-d;x<=tx+d;x++) {
            long physical=physicalNaturalTile(x,z,now);
            if (!naturalReserves.containsKey(physical)) continue;
            int key=tileKey(x,z);
            packed[count++]=(key<<8)|fraction(key,physical);
        }
        return Arrays.copyOf(packed,count);
    }

    private static int tileKey(int x,int z) { return (z&255)<<8 | (x&255); }

    static long physicalNaturalTile(int x,int z,long now) {
        // The renderer wraps drift by an exact 256 cells. Unwrap this along X for physical identity.
        long phase=Math.floorDiv(now,StormLevelTwoCloudMap.DRIFT_TICKS);
        long worldX=x+phase*StormLevelTwoCloudMap.FACE;
        return (worldX<<32)|(z&0xffffffffL);
    }

    private void charge(Vec3 cloud,int progress,int event) {
        if (cloud!=null && selectedCloud>=0)
            StormLevelTwoWeatherFx.charge(level,owner,castId,natural?naturalCenter:anchor,cloud,progress,event,
                    selectedCloud,fraction(selectedCloud,selectedNaturalTile),natural);
    }
}
