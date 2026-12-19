package dev.xgeneration.storm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Ground-anchored wind field: gather on hold, then release once. Continuous orbit, block collision feedback and a final launch. No block edits. */
final class StormReverseVortex {
    static final int GATHER=18, COOLDOWN=320;
    static final double RANGE=20;
    private static final int LEASE=14, FIRST_ELECTRIC_PULSE=7, ELECTRIC_PULSE_BEAT=20, ELECTRIC_TARGETS=16;
    private static final float ELECTRIC_DAMAGE=2f;
    private static final double COLUMN_CROWN=.93;
    private final ServerLevel level;
    private final int owner;
    private final Vec3 anchor;
    private final long start;
    private final boolean upgraded;
    private final boolean fanMode;
    private StormVortexFan fan;
    private Vec3 fanGatherCenter,fanGatherHeading;
    private long lease, launched=-1, electricUntil=-1, nextElectric, nextElectricPulse=-1;
    private int chargeTicks,duration;
    private double radius,height,spin;
    private boolean fullCue;
    private boolean readyCue, stopped, cold;
    private final Map<UUID,Capture> caught=new HashMap<>();
    private final Set<UUID> icedCaptures=new HashSet<>();
    private static final class Capture { long lastLift,nextHit; Vec3 wind=Vec3.ZERO; Capture(long now){lastLift=now;} }

    private StormReverseVortex(ServerPlayer caster,Vec3 anchor,long now) {
        this(caster,anchor,now,false);
    }

    private StormReverseVortex(ServerPlayer caster,Vec3 anchor,long now,boolean fanMode) {
        level=caster.serverLevel();
        owner=caster.getId();
        this.anchor=anchor;
        start=now;
        upgraded=StormProgression.isLevelTwo(caster);
        this.fanMode=fanMode;
        lease=now+LEASE;
    }

    static StormReverseVortex aim(ServerPlayer caster,long now) {
        var level=caster.serverLevel();
        Vec3 start=caster.getEyePosition(), end=start.add(caster.getLookAngle().scale(RANGE));
        if (!loaded(level,start,end)) return null;
        var hit=clip(level,caster,start,end);
        if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP) {
            // For a level aim, look for a nearby floor directly below the first surface, never behind it.
            // For an open horizon, place the wind at a comfortable distance in front instead of doing nothing.
            Vec3 seed=hit.getType()==HitResult.Type.BLOCK
                    ? hit.getLocation().add(Vec3.atLowerCornerOf(hit.getDirection().getNormal()).scale(.10))
                    : start.add(caster.getLookAngle().scale(11));
            if (!loaded(level,start,seed)) return null;
            hit=clip(level,caster,seed.add(0,.06,0),seed.add(0,-7,0));
            if (hit.getType()!=HitResult.Type.BLOCK || hit.getDirection()!=Direction.UP) return null;
        }
        Vec3 at=hit.getLocation().add(0,.06,0);
        return level.getWorldBorder().isWithinBounds(BlockPos.containing(at))
                ? new StormReverseVortex(caster,at,now) : null;
    }

    static StormReverseVortex aimFan(ServerPlayer caster,long now) {
        return Storm.vortexFanWeather(caster,now) && StormVortexFan.canGather(caster)
                ? new StormReverseVortex(caster,caster.position(),now,true) : null;
    }

    void begin() {
        if (!fanMode) {
            StormReverseVortexFx.emit(level,owner,anchor,start,upgraded);
            gustParticles(0,false);
        } else if (level.getEntity(owner) instanceof ServerPlayer caster) promoteFanGather(caster,0);
        level.playSound(null,anchor.x,anchor.y,anchor.z,SoundEvents.PHANTOM_FLAP,SoundSource.PLAYERS,.66f,.81f);
    }

    private void promoteFanGather(ServerPlayer caster,long age) {
        fanGatherCenter=StormVortexFan.gatherCenter(caster);
        fanGatherHeading=StormVortexFan.heading(caster);
        int progress=Mth.clamp((int)(100L*StormReverseVortexSize.ticks(age)/StormReverseVortexSize.MAX_CHARGE),1,100);
        StormVortexFanFx.gather(level,owner,start,fanGatherCenter,fanGatherHeading,progress);
    }

    private void finishFanGather() {
        if (fanGatherCenter==null) return;
        StormVortexFanFx.gather(level,owner,start,fanGatherCenter,fanGatherHeading,0);
        fanGatherCenter=fanGatherHeading=null;
    }

    boolean gathering() { return launched<0 && !stopped; }
    Vec3 anchor() { return anchor; }
    double visualCrownHeight() { return height+1.65; }

    boolean live(ServerPlayer caster,long now) {
        return !fanMode && !stopped && launched>=0 && now>=launched && now<launched+duration
                && caster.getId()==owner && caster.serverLevel()==level;
    }
    long castId() { return start; }

    int duration() { return duration; }

    boolean electrified() { return electricTicksLeft(level.getGameTime())>0; }

    int electricTicksLeft(long now) {
        return stopped || launched<0 ? 0 : (int)Math.max(0,electricUntil-now);
    }

    boolean keep(ServerPlayer caster,long now) {
        if (!gathering() || now>=lease || fanMode && !held(caster,now)) return false;
        lease=now+LEASE;
        return true;
    }

    boolean launch(ServerPlayer caster,long now) {
        if (!gathering() || !held(caster,now) || now-start<GATHER) return false;
        int charged=StormReverseVortexSize.ticks(now-start);
        if (fanMode) {
            StormVortexFan release=StormVortexFan.prepare(caster,start,now,charged);
            if (release==null || !StormEnergy.spend(caster,StormReverseVortexSize.cost(charged))) return false;
            launched=now;
            chargeTicks=charged;
            duration=StormVortexFan.LIFE;
            fan=release;
            finishFanGather();
            fan.begin(caster);
            return true;
        }
        if (!StormEnergy.spend(caster,StormReverseVortexSize.cost(charged))) return false;
        launched=now;
        chargeTicks=charged;
        cold=StormColdGust.local(caster);
        radius=StormReverseVortexSize.radius(charged,upgraded);
        height=StormReverseVortexSize.height(charged,upgraded);
        duration=StormReverseVortexSize.duration(charged,upgraded);
        spin=StormReverseVortexSize.spin(charged);
        StormReverseVortexFx.launch(level,owner,anchor,start,chargeTicks,upgraded);
        level.playSound(null,anchor.x,anchor.y,anchor.z,SoundEvents.TRIDENT_RIPTIDE_2,SoundSource.PLAYERS,.95f,.71f);
        level.playSound(null,anchor.x,anchor.y,anchor.z,SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.78f,.86f);
        return true;
    }

    boolean tick(ServerPlayer caster,long now) {
        if (stopped) return true;
        if (caster.serverLevel()!=level || !caster.isAlive()) { stop(); return true; }
        if (gathering()) {
            if (!held(caster,now)) { stop(); return true; }
            if (now>start && (now-start)%4==0) {
                if (fanMode) promoteFanGather(caster,now-start);
                else gustParticles(now-start,false);
            }
            if (!fanMode && (now-start)%20==0 && now>start)
                StormReverseVortexFx.emit(level,owner,anchor,start,upgraded);
            if (!readyCue && now-start>=GATHER) {
                readyCue=true;
                level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),SoundEvents.CROSSBOW_QUICK_CHARGE_1,
                        SoundSource.PLAYERS,.40f,1.47f);
            }
            if (!fullCue && now-start>=StormReverseVortexSize.MAX_CHARGE) {
                fullCue=true;
                level.playSound(null,caster.getX(),caster.getEyeY(),caster.getZ(),SoundEvents.CROSSBOW_LOADING_END,
                        SoundSource.PLAYERS,.45f,1.24f);
            }
            return false;
        }
        if (fan!=null) return fan.tick(caster,now);
        long age=now-launched;
        if (!support(caster)) { stop(); return true; }
        if (age>=duration) { finale(caster,now); stop(); return true; }
        pull(caster,age,now);
        if (stopped || !caster.isAlive() || caster.serverLevel()!=level) { stop(); return true; }
        if (now<electricUntil && now>=nextElectricPulse) {
            nextElectricPulse=now+ELECTRIC_PULSE_BEAT;
            electricalPulse(caster,column(age),now);
            if (stopped) return true; // Other world hooks can revoke the caster's power during hurt().
        }
        if (age%4==0) gustParticles(age,true);
        if (now==electricUntil || age%20==0 && age>0) syncActive(now);
        return false;
    }

    private void syncActive(long now) {
        StormReverseVortexFx.updateActive(level,owner,anchor,start,(int)(launched+duration-now),chargeTicks,
                electricTicksLeft(now),upgraded);
    }

    // Endpoints are the physical primary hand ray clipped by the server. The loose suction
    // ring cannot feed weather. This query is separate from the existing paid 20t zap.
    Vec3 strikeContact(ServerPlayer caster,Vec3 from,Vec3 to,long now) {
        if (fanMode || stopped || launched<0 || caster.getId()!=owner || caster.serverLevel()!=level
                || !caster.isAlive() || !finite(from) || !finite(to)) return null;
        long age=now-launched;
        if (age<0 || age>=duration || from.distanceToSqr(to)<1e-10) return null;
        Vec3 delta=to.subtract(from);
        double t=columnContact(from.subtract(anchor),delta,age);
        return Double.isFinite(t) && support(caster) ? from.add(delta.scale(t)) : null;
    }

    boolean tryElectrify(ServerPlayer caster,Vec3 from,Vec3 to,long now,boolean alreadyPaid) {
        if (stopped || launched<0 || now<nextElectric) return false;
        long refreshedUntil=Math.min(launched+duration,now+StormReverseVortexSize.ELECTRIC_TICKS);
        if (refreshedUntil<=electricUntil) return false; // A capped timer does not spend again.
        Vec3 strike=strikeContact(caster,from,to,now);
        if (strike==null || !alreadyPaid && !StormEnergy.spend(caster,Storm.LIGHTNING_COST)) return false;
        boolean awaken=now>=electricUntil;
        electricUntil=refreshedUntil;
        nextElectric=now+StormReverseVortexSize.ELECTRIC_RECHARGE_TICKS;
        // Recharging an already active field cannot move its scheduled pulse.
        if (awaken) nextElectricPulse=Math.max(nextElectricPulse,now+FIRST_ELECTRIC_PULSE);
        syncActive(now);
        if (awaken)
            level.playSound(null,strike.x,strike.y,strike.z,SoundEvents.TRIDENT_THUNDER,SoundSource.PLAYERS,.50f,1.34f);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK,strike.x,strike.y,strike.z,awaken?8:4,.21,.24,.21,.055);
        return true;
    }

    private record Column(double xScale,double radiusScale,double base,double vertical,double seed,long age) {
        double u(double y) { return (y-base)/vertical; }
        double x(double u) { return xScale*StormReverseVortexSize.modelSpineX(seed,age,u); }
        double z(double u) { return xScale*StormReverseVortexSize.modelSpineZ(seed,age,u); }
        double r(double u) { return radiusScale*StormReverseVortexSize.modelWall(u); }

        boolean contains(Vec3 point) {
            double u=u(point.y);
            if (u<0 || u>COLUMN_CROWN) return false;
            double dx=point.x-x(u), dz=point.z-z(u), r=r(u);
            return dx*dx+dz*dz<=r*r;
        }
    }

    private Column column(long age) {
        double rise=.10+.90*smooth(age/13d), stop=smooth((duration-age)/16d);
        double sx=radius/StormReverseVortexSize.MODEL_RADIUS, sy=height/StormReverseVortexSize.MODEL_HEIGHT;
        double vertical=(.71+7.84*rise)*(.74+.26*stop)*sy;
        return new Column(sx,sx*(.50+.50*rise),.078*sy,vertical,StormReverseVortexSize.seedAngle(owner,start),age);
    }

    private void electricalPulse(ServerPlayer caster,Column column,long now) {
        StormVortexThunder.pulse(level,anchor,height,now);
        AABB bounds=new AABB(anchor.x-radius,anchor.y+column.base,anchor.z-radius,
                anchor.x+radius,anchor.y+column.base+column.vertical*COLUMN_CROWN,anchor.z+radius);
        var damage=new DamageSource(caster.damageSources().lightningBolt().typeHolder(),caster);
        var candidates=new ArrayList<LivingEntity>(ELECTRIC_TARGETS);
        level.getEntities(EntityTypeTest.forClass(LivingEntity.class),bounds,e->Storm.valid(caster,e)
                && column.contains(e.getBoundingBox().getCenter().subtract(anchor)),candidates,ELECTRIC_TARGETS);
        Vec3 contact=null;
        for (LivingEntity target:candidates) {
            if (stopped || !caster.isAlive() || caster.serverLevel()!=level) return;
            Vec3 body=target.getBoundingBox().getCenter();
            if (!Storm.valid(caster,target) || !column.contains(body.subtract(anchor))) continue;
            double u=column.u(body.y-anchor.y);
            Vec3 spine=new Vec3(anchor.x+column.x(u),body.y,anchor.z+column.z(u));
            // Pulse travels out from the real center at body height, not through cover or from the caster.
            if (loaded(level,spine,body) && clip(level,caster,spine,body).getType()==HitResult.Type.MISS
                    && target.hurt(damage,ELECTRIC_DAMAGE) && !stopped
                    && (contact==null || body.distanceToSqr(caster.position())<contact.distanceToSqr(caster.position())))
                contact=body;
        }
        if (contact!=null && !stopped)
            StormVortexThunder.contact(level,owner,start,contact,now,Storm.sparkingTicks(caster)>0?3:2,true);
    }

    private double columnContact(Vec3 from,Vec3 delta,long age) {
        var column=column(age);
        double first=Double.POSITIVE_INFINITY;
        // Piecewise swept frusta follow the same taper and curving spine as the renderer.
        // The outer loose dust and the last fading wisps are not solid column geometry.
        for (int band=0;band<12;band++) {
            double u0=band*COLUMN_CROWN/12,u1=(band+1)*COLUMN_CROWN/12;
            double bottom=column.base+column.vertical*u0, top=column.base+column.vertical*u1;
            double lo=0,hi=1;
            if (Math.abs(delta.y)<1e-9) {
                if (from.y<bottom || from.y>top) continue;
            } else {
                double t0=(bottom-from.y)/delta.y,t1=(top-from.y)/delta.y;
                lo=Math.max(0,Math.min(t0,t1));
                hi=Math.min(1,Math.max(t0,t1));
                if (hi<lo) continue;
            }
            if (lo>=first) continue;
            double a=Mth.clamp(column.u(from.y+delta.y*lo),u0,u1);
            double b=Mth.clamp(column.u(from.y+delta.y*hi),u0,u1);
            double ax=from.x+delta.x*lo-column.x(a), az=from.z+delta.z*lo-column.z(a);
            double bx=from.x+delta.x*hi-column.x(b), bz=from.z+delta.z*hi-column.z(b);
            double ra=column.r(a), rb=column.r(b);
            double local=firstWithin(ax,az,ra,bx-ax,bz-az,rb-ra);
            if (Double.isFinite(local)) first=Math.min(first,Mth.lerp(local,lo,hi));
        }
        return first;
    }

    // On one frustum band, offset from the spine and radius are linear along the ray.
    // If the quadratic reaches the body, bisect the interval to get the first contact.
    private static double firstWithin(double x,double z,double r,double vx,double vz,double vr) {
        double c=x*x+z*z-r*r;
        if (c<=1e-8) return 0;
        double a=vx*vx+vz*vz-vr*vr,b=2*(x*vx+z*vz-r*vr);
        double hi=a>1e-10 ? Mth.clamp(-b/(2*a),0,1) : 1;
        if ((a*hi+b)*hi+c>1e-8) return Double.POSITIVE_INFINITY;
        double lo=0;
        for (int i=0;i<16;i++) {
            double mid=(lo+hi)*.5;
            if ((a*mid+b)*mid+c<=1e-8) hi=mid;
            else lo=mid;
        }
        return hi;
    }

    private static double smooth(double value) {
        double t=Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }

    private static boolean finite(Vec3 point) {
        return point!=null && Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    private boolean held(ServerPlayer caster,long now) {
        return caster.serverLevel()==level && now<lease
                && (fanMode ? Storm.vortexFanWeather(caster,now) && StormVortexFan.canGather(caster)
                : support(caster));
    }

    private boolean support(ServerPlayer caster) {
        return level.hasChunkAt(BlockPos.containing(anchor)) && level.getWorldBorder().isWithinBounds(BlockPos.containing(anchor))
                && clip(level,caster,anchor.add(0,.12,0),anchor.add(0,-.38,0)).getType()==HitResult.Type.BLOCK;
    }

    private void pull(ServerPlayer caster,long age,long now) {
        double scale=radius/StormReverseVortexSize.MODEL_RADIUS;
        AABB bounds=new AABB(anchor.x-radius,anchor.y-.3,anchor.z-radius,
                anchor.x+radius,anchor.y+height,anchor.z+radius);
        caught.values().removeIf(e->now-e.lastLift>12);
        double ramp=Math.min(1,age/12.0);
        int considered=0;
        for (LivingEntity e:level.getEntitiesOfClass(LivingEntity.class,bounds,target->Storm.valid(caster,target)
                && !target.isPassenger() && !target.isVehicle())) {
            if (++considered>32) break;
            Vec3 foot=e.position();
            double dx=anchor.x-foot.x,dz=anchor.z-foot.z;
            double d=Math.sqrt(dx*dx+dz*dz);
            if (d>radius || foot.y<anchor.y-.6 || foot.y>anchor.y+height) continue;
            Capture state=caught.get(e.getUUID());
            if (state!=null && now-state.lastLift<=4) collision(caster,e,state,now);
            if ((age&1)!=0 || !e.isAlive()) continue;
            Vec3 body=e.getBoundingBox().getCenter(), center=new Vec3(anchor.x,body.y,anchor.z);
            if (!loaded(level,body,center)) continue;
            boolean clear=clip(level,caster,body,center).getType()==HitResult.Type.MISS;
            // Cover prevents an initial catch, but walls do not erase a target already tumbling nearby.
            if (!clear && (state==null || d>=5.0*scale)) continue;
            double resist=resistance(e);
            double gain=ramp*(1-resist)*Mth.clamp((radius-d)/(2.2*scale),.16,1);
            if (gain<.005) continue;

            boolean inside=d<(state==null?3.9:5.0)*scale;
            boolean captured=inside && clear && state==null && caught.size()<48;
            if (captured) {
                state=new Capture(now);
                caught.put(e.getUUID(),state);
            }
            inside&=state!=null;
            Vec3 vel=e.getDeltaMovement();
            double ux=d<.04?1:dx/d,uz=d<.04?0:dz/d,tx=-uz,tz=ux;
            double radial=vel.x*ux+vel.z*uz,tangent=vel.x*tx+vel.z*tz;
            double dy=foot.y-anchor.y;
            double orbit=(1.42+1.24*Mth.clamp(dy/height,0,1))*scale;
            double approach=Mth.clamp((d-orbit)*.20,-.16,inside?.29:.24);
            double pushIn=Mth.clamp(approach-radial,-.14,.17)*gain*(clear?1:.43);
            // Scale velocity for radius as well as speed, so the bigger field actually orbits faster.
            double roundTarget=Math.min(inside?.88:.37,(inside?.39:.16)*spin*radius/StormReverseVortexSize.MIN_RADIUS);
            double round=Mth.clamp(roundTarget-tangent,-.13,.16*Math.min(1.38,spin))*gain;
            double y=vel.y;
            if (inside) {
                double targetY=(5.15+1.05*Math.sin(age*.12+e.getId()*.71))*height/StormReverseVortexSize.MODEL_HEIGHT;
                double desired=Mth.clamp((targetY-dy)*.25+.10,-.31,.43);
                y=Mth.lerp(.82*gain,vel.y,desired);
                if (Math.abs(y)>.04) e.fallDistance=0;
                state.lastLift=now;
            }
            Vec3 induced=new Vec3(vel.x+pushIn*ux+round*tx,y,vel.z+pushIn*uz+round*tz);
            if (inside) state.wind=induced;
            move(e,induced);
            if (captured && cold && icedCaptures.size()<256 && !icedCaptures.contains(e.getUUID())
                    && frostColumnClear(caster,center) && icedCaptures.add(e.getUUID())) {
                StormColdGust.apply(caster,e);
            }
        }
    }

    private void collision(ServerPlayer caster,LivingEntity entity,Capture capture,long now) {
        if (now<capture.nextHit || (!entity.horizontalCollision && !entity.verticalCollision)) return;
        var box=entity.getBoundingBox().deflate(.015);
        Vec3 impulse=capture.wind;
        boolean wall=entity.horizontalCollision && impulse.horizontalDistanceSqr()>.16*.16
                && level.getBlockCollisions(entity,box.move(impulse.x*1.65,0,impulse.z*1.65)).iterator().hasNext();
        boolean ceiling=entity.verticalCollision && !entity.onGround() && impulse.y>.17
                && level.getBlockCollisions(entity,box.move(0,.30,0)).iterator().hasNext();
        if (!wall && !ceiling) return;
        capture.nextHit=now+16;
        if (!entity.hurt(caster.damageSources().flyIntoWall(),2f)) return;
        Vec3 at=entity.getBoundingBox().getCenter();
        if (cold && !stopped && caster.serverLevel()==level
                && at.distanceToSqr(anchor)<(radius+height+1)*(radius+height+1)) {
            Vec3 core=new Vec3(anchor.x,at.y,anchor.z);
            if (frostColumnClear(caster,core) && loaded(level,core,at)
                    && clip(level,caster,core,at).getType()==HitResult.Type.MISS)
                StormColdGust.apply(caster,entity);
        }
        if (!stopped && caster.serverLevel()==level)
            StormVortexThunder.contact(level,owner,start,at,now,Storm.sparkingTicks(caster)>0?3:1,now<electricUntil);
        level.playSound(null,at.x,at.y,at.z,SoundEvents.PLAYER_ATTACK_KNOCKBACK,SoundSource.PLAYERS,.58f,.85f);
        level.sendParticles(ParticleTypes.POOF,at.x,at.y,at.z,5,.18,.24,.18,.07);
    }

    private boolean frostColumnClear(ServerPlayer caster,Vec3 core) {
        // A horizontal target ray alone would allow the frost to skip over a roof above the wind eye.
        Vec3 foot=anchor.add(0,.18,0);
        return loaded(level,foot,core)
                && (foot.distanceToSqr(core)<1e-8 || clip(level,caster,foot,core).getType()==HitResult.Type.MISS);
    }

    private void finale(ServerPlayer caster,long now) {
        int tossed=0;
        for (var entry:caught.entrySet()) {
            if (now-entry.getValue().lastLift>7 || !(level.getEntity(entry.getKey()) instanceof LivingEntity e)
                    || !Storm.valid(caster,e) || e.isPassenger() || e.isVehicle()) continue;
            Vec3 foot=e.position(), body=e.getBoundingBox().getCenter();
            double dx=foot.x-anchor.x,dz=foot.z-anchor.z,d=Math.sqrt(dx*dx+dz*dz);
            if (d>5*radius/StormReverseVortexSize.MODEL_RADIUS || foot.y<anchor.y-.5 || foot.y>anchor.y+height) continue;
            if (!loaded(level,body,body.add(0,2,0))) continue;
            double gain=1-resistance(e);
            if (gain<.04) continue;
            Vec3 drift=new Vec3(dx,0,dz).normalize();
            Vec3 kick=new Vec3(drift.x*.38-drift.z*.22,1.13,drift.z*.38+drift.x*.22).scale(gain);
            e.fallDistance=0;
            move(e,kick);
            tossed++;
        }
        if (tossed>0) {
            level.playSound(null,anchor.x,anchor.y,anchor.z,SoundEvents.TRIDENT_RIPTIDE_2,SoundSource.PLAYERS,1.0f,.89f);
            // A short updraft puff marks the actual release, not a second hitbox.
            for(int i=0;i<16;i++) {
                double a=i*Math.PI/8;
                double x=Math.cos(a),z=Math.sin(a);
                level.sendParticles(ParticleTypes.CLOUD,anchor.x+x*1.6,anchor.y+1.4,anchor.z+z*1.6,0,
                        x*.14,.52,z*.14,1);
            }
        }
    }

    private static double resistance(LivingEntity e) {
        return Mth.clamp(e.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE),0,1);
    }

    private static void move(LivingEntity e,Vec3 velocity) {
        e.setDeltaMovement(velocity);
        e.hasImpulse=true;
        if (e instanceof ServerPlayer) e.hurtMarked=true;
    }

    // A few ordinary particles are a second visible layer, independent of custom render pipelines.
    private void gustParticles(long age,boolean active) {
        double gain=active ? Math.min(1,(age+2)/15.0)*Math.min(1,(duration-age)/16.0) : 1;
        int count=active?15:3;
        for(int i=0;i<count;i++) {
            double u=i/(double)count;
            double angle=age*(active?.29*spin:.15)+i*2.399963+u*6.7;
            double c=Math.cos(angle),s=Math.sin(angle);
            double r=active?(1.2+4.8*u)*gain:7.2-5.9*((age*.025+u)%1);
            double visualRadius=(active?radius:StormReverseVortexSize.radius(age,upgraded))/StormReverseVortexSize.MODEL_RADIUS;
            Vec3 pt=anchor.add(c*r*visualRadius,active?.12+u*height*gain:.22+.26*u,s*r*visualRadius);
            double radial=active?-.075:-.24, tangent=active?.39*Math.min(1.32,spin):.10;
            var particle=active ? (i%4==0?ParticleTypes.CLOUD:ParticleTypes.SMOKE)
                    : ParticleTypes.SMOKE;
            level.sendParticles(particle,pt.x,pt.y,pt.z,0,
                    radial*c-tangent*s,active?.16+.21*u:-.013,radial*s+tangent*c,1);
        }
    }

    void stop() {
        if (stopped) return;
        stopped=true;
        if (!fanMode) StormReverseVortexFx.stop(level,owner,anchor,start);
        else {
            finishFanGather();
            if (fan!=null) fan.stop();
        }
    }

    private static BlockHitResult clip(ServerLevel level,ServerPlayer caster,Vec3 a,Vec3 b) {
        return level.clip(new ClipContext(a,b,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
    }

    private static boolean loaded(ServerLevel level,Vec3 a,Vec3 b) {
        BlockPos p=BlockPos.containing(a), q=BlockPos.containing(b);
        if (!level.getWorldBorder().isWithinBounds(p) || !level.getWorldBorder().isWithinBounds(q)) return false;
        for(int x=Math.min(p.getX(),q.getX())>>4;x<=(Math.max(p.getX(),q.getX())>>4);x++)
            for(int z=Math.min(p.getZ(),q.getZ())>>4;z<=(Math.max(p.getZ(),q.getZ())>>4);z++)
                if (!level.getChunkSource().hasChunk(x,z)) return false;
        return true;
    }
}
