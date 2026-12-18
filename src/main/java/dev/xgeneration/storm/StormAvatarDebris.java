package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-owned storm debris and steering. No real terrain or projectile ownership changes. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class StormAvatarDebris {
    private static final int MAX_SHARDS=15, MAX_SHOT=12, SHARD_TICKS=45, SHOT_TICKS=25;
    private static final int MAX_HIT_TARGETS=64, MAX_SCAN=32, HIT_REPEAT=9;
    private static final double SHARD_STEP=1.75, EPS=1.0e-6;
    private static final Map<Projectile,Guard> GUARDED=new WeakHashMap<>();

    private final ArrayList<Fragment> blocks=new ArrayList<>();
    private final Map<Projectile,Capture> projectiles=new LinkedHashMap<>();
    private final Map<LivingEntity,Long> damaged=new LinkedHashMap<>();
    private ServerLevel level;

    private record Fragment(Shard view,long born,double ring,double angle,float size) {}
    private record Capture(long expiry,double ring,double lift) {}
    private record Guard(WeakReference<ServerPlayer> caster,ServerLevel level,long expires) {}

    StormAvatarDebris() {}

    int blockCount() { return blocks.size(); }
    int projectileCount() { return projectiles.size(); }

    void tick(ServerPlayer caster,Vec3 center,double radius) {
        var world=caster.serverLevel();
        if(level!=world) {
            clear();
            level=world;
        }
        if(!caster.isAlive() || caster.isSpectator() || !finite(center)
                || !Double.isFinite(radius) || !world.hasChunkAt(BlockPos.containing(center))) {
            clear();
            return;
        }

        long now=world.getGameTime();
        double reach=Mth.clamp(radius,1,12);
        damaged.entrySet().removeIf(e->e.getValue()<=now || e.getKey().isRemoved());
        if(now%2==0 && blocks.size()<MAX_SHARDS)pullBlock(caster,center,reach,now);
        for(var it=blocks.iterator();it.hasNext();) {
            var fragment=it.next();
            if(fragment.view.isRemoved() || now-fragment.born>=SHARD_TICKS
                    || !moveBlock(caster,fragment,center,reach,now)) {
                fragment.view.discard();
                it.remove();
            }
        }
        sweepShots(caster,center,reach,now);
    }

    void clear() {
        for(Fragment fragment:blocks)fragment.view.discard();
        blocks.clear();
        // Projectiles are actual gameplay entities. Leave them moving normally on
        // their final tangent; do not replace, kill, duplicate or turn off gravity.
        projectiles.clear();
        damaged.clear();
        level=null;
    }

    private void pullBlock(ServerPlayer caster,Vec3 center,double reach,long now) {
        var random=caster.getRandom();
        for(int attempt=0;attempt<6;attempt++) {
            double angle=random.nextDouble()*Math.PI*2;
            double radius=(.25+.67*random.nextDouble())*reach;
            int x=Mth.floor(center.x+Math.cos(angle)*radius);
            int z=Mth.floor(center.z+Math.sin(angle)*radius);
            int y0=Math.min(level.getMaxBuildHeight()-2,Mth.floor(center.y)+1);
            if(!level.hasChunkAt(new BlockPos(x,y0,z)))continue;
            int bottom=Math.max(level.getMinBuildHeight(),y0-10);
            for(int y=y0;y>=bottom;y--){
                var cell=new BlockPos(x,y,z);
                var block=level.getBlockState(cell);
                if(!ordinary(block) || !block.isCollisionShapeFullBlock(level,cell)
                        || !level.getBlockState(cell.above()).getCollisionShape(level,cell.above()).isEmpty())
                    continue;
                Vec3 start=new Vec3(x+.5,y+1.32,z+.5);
                if(start.distanceToSqr(center)>Math.pow(reach+2,2) || !visible(caster,center,start))break;
                float size=.34f+random.nextFloat()*.32f;
                var view=new Shard(level,block,start,size,now+SHARD_TICKS);
                if(level.addFreshEntity(view))
                    blocks.add(new Fragment(view,now,.39+.38*random.nextDouble(),angle,size));
                return;
            }
        }
    }

    private static boolean ordinary(BlockState block) {
        return !block.isAir() && !block.hasBlockEntity() && block.getFluidState().isEmpty()
                && (block.is(BlockTags.BASE_STONE_OVERWORLD) || block.is(BlockTags.BASE_STONE_NETHER)
                || block.is(BlockTags.DIRT) || block.is(BlockTags.SAND) || block.is(BlockTags.TERRACOTTA)
                || block.is(BlockTags.PLANKS) || block.is(BlockTags.WOOL)
                || block.is(Blocks.GRAVEL) || block.is(Blocks.END_STONE) || block.is(Blocks.SNOW_BLOCK));
    }

    private boolean moveBlock(ServerPlayer caster,Fragment fragment,Vec3 center,double reach,long now) {
        Vec3 from=fragment.view.position();
        long age=now-fragment.born;
        double angle=fragment.angle+age*(.22+.12*fragment.ring);
        double ring=reach*fragment.ring*(1+.11*Math.sin(age*.20+fragment.angle));
        Vec3 goal=center.add(Math.cos(angle)*ring,.35+1.30*Math.sin(age*.18+fragment.angle),Math.sin(angle)*ring);
        Vec3 next=from.add(limit(goal.subtract(from),SHARD_STEP));
        if(from.distanceToSqr(center)>Math.pow(reach+11,2) || !loaded(level,from,next))return false;
        var wall=level.clip(new ClipContext(from,next,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,caster));
        Vec3 travel=wall.getType()==HitResult.Type.MISS?next:wall.getLocation();
        double width=fragment.size*.50;
        var path=new AABB(from,travel).inflate(width);
        LivingEntity selected=null;
        double first=Double.POSITIVE_INFINITY;
        if(travel.distanceToSqr(from)>.01 && damaged.size()<MAX_HIT_TARGETS) {
            for(var target:level.getEntitiesOfClass(LivingEntity.class,path,e->
                    Storm.valid(caster,e) && !protectedFrom(caster,e) && !damaged.containsKey(e))) {
                var targetBox=target.getBoundingBox().inflate(width);
                var hit=targetBox.clip(from,travel);
                double along=targetBox.contains(from)?0.:hit.map(from::distanceToSqr).orElse(Double.POSITIVE_INFINITY);
                if(along<first && visible(caster,from,target.getBoundingBox().getCenter())) {
                    selected=target;
                    first=along;
                }
            }
        }
        if(selected!=null) {
            damaged.put(selected,now+HIT_REPEAT);
            selected.hurt(caster.damageSources().thrown(fragment.view,caster),
                    3.0f+(float)Math.min(1.5,from.distanceTo(travel)));
            return false;
        }
        if(wall.getType()!=HitResult.Type.MISS)return false;
        fragment.view.setPos(next);
        fragment.view.setYRot((float)(angle*57.29578+age*14));
        fragment.view.setXRot((float)(28*Math.sin(age*.29+fragment.angle)));
        return true;
    }

    private void sweepShots(ServerPlayer caster,Vec3 center,double reach,long now) {
        if(projectiles.size()<MAX_SHOT && now%2==0) {
            var area=new AABB(center,center).inflate(reach);
            var targets=level.getEntitiesOfClass(Projectile.class,area,p->catchable(p)
                    && p.distanceToSqr(center)<=reach*reach && !projectiles.containsKey(p))
                    .stream().sorted(Comparator.comparingDouble(p->p.distanceToSqr(center))).limit(MAX_SCAN).toList();
            for(var shot:targets) {
                if(projectiles.size()>=MAX_SHOT)break;
                var guard=GUARDED.get(shot);
                if(guard!=null && guard.level==level && guard.expires>=now)continue;
                if(!visible(caster,center,shot.position()))continue;
                double ring=Mth.clamp(shot.position().subtract(center).horizontalDistance()*.72,1.15,reach*.71+1);
                projectiles.put(shot,new Capture(now+SHOT_TICKS,ring,.10+caster.getRandom().nextDouble()*1.4));
            }
        }
        for(var it=projectiles.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            var shot=entry.getKey();
            var captured=entry.getValue();
            if(!catchable(shot) || shot.level()!=level || now>=captured.expiry
                    || shot.distanceToSqr(center)>Math.pow(reach+2,2)) {
                it.remove();
                continue;
            }
            Vec3 delta=shot.position().subtract(center);
            Vec3 flat=delta.multiply(1,0,1);
            Vec3 radial=flat.lengthSqr()<EPS?new Vec3(1,0,0):flat.normalize();
            Vec3 tangent=new Vec3(-radial.z,0,radial.x);
            Vec3 nativeMotion=shot.getDeltaMovement();
            double swirl=Mth.clamp(nativeMotion.length()*.65,.85,1.95);
            double pull=Mth.clamp((flat.length()-captured.ring)*.24,-.45,.75);
            double rise=Mth.clamp((captured.lift-delta.y)*.23,-.35,.40);
            Vec3 wind=tangent.scale(swirl).subtract(radial.scale(pull)).add(0,rise,0);
            Vec3 movement=limit(nativeMotion.scale(.48).add(wind.scale(.52)),2.35);
            if(!loaded(level,shot.position(),shot.position().add(movement))) {
                it.remove();
                continue;
            }
            shot.setDeltaMovement(movement);
            shot.hasImpulse=true;
            GUARDED.put(shot,new Guard(new WeakReference<>(caster),level,now+7));
        }
    }

    private static boolean catchable(Projectile p) {
        if(p.isRemoved() || !finite(p.getDeltaMovement()) || p.getDeltaMovement().lengthSqr()<.025)return false;
        if(p.getType()==EntityType.ARROW || p.getType()==EntityType.SPECTRAL_ARROW)
            return p instanceof AbstractArrow a && !a.isNoPhysics();
        // Never steer pearls, fireworks, potions, tridents or modded explosive projectile classes.
        return p.getType()==EntityType.SNOWBALL || p.getType()==EntityType.EGG;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void projectileImpact(ProjectileImpactEvent event) {
        var shot=event.getProjectile();
        if(!(shot.level() instanceof ServerLevel world)
                || !(event.getRayTraceResult() instanceof EntityHitResult hit)
                || event.getImpactResult()!=ProjectileImpactEvent.ImpactResult.DEFAULT)return;
        var guard=GUARDED.get(shot);
        if(guard==null || guard.level!=world)return;
        var caster=guard.caster.get();
        if(caster==null || caster.isRemoved() || caster.serverLevel()!=world
                || world.getGameTime()>guard.expires) {
            GUARDED.remove(shot);
            return;
        }

        var target=hit.getEntity();
        if(protectedFrom(caster,target)) {
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
            return;
        }

        // Arrows keep *all* vanilla impact logic. Light throwables get one managed
        // entity impact instead of layering extra damage on top of a native hit.
        if(shot.getType()!=EntityType.SNOWBALL && shot.getType()!=EntityType.EGG)return;
        if(!Storm.valid(caster,target))return;
        event.setImpactResult(ProjectileImpactEvent.ImpactResult.STOP_AT_CURRENT_NO_DAMAGE);
        GUARDED.remove(shot);
        target.hurt(caster.damageSources().thrown(shot,caster),3.0f);
        world.broadcastEntityEvent(shot,(byte)3);
        shot.discard();
    }

    private static boolean protectedFrom(ServerPlayer caster,Entity target) {
        return target==caster || caster.isAlliedTo(target) || target.isAlliedTo(caster)
                || target instanceof net.minecraft.world.entity.TamableAnimal pet && pet.isOwnedBy(caster)
                || target instanceof Player p && (p.isCreative() || !caster.canHarmPlayer(p));
    }

    private boolean visible(ServerPlayer caster,Vec3 from,Vec3 to) {
        return loaded(level,from,to)
                && level.clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,caster)).getType()==HitResult.Type.MISS;
    }

    private static boolean finite(Vec3 point) {
        return Double.isFinite(point.x) && Double.isFinite(point.y) && Double.isFinite(point.z);
    }

    private static Vec3 limit(Vec3 delta,double speed) {
        return delta.lengthSqr()>speed*speed?delta.normalize().scale(speed):delta;
    }

    private static boolean loaded(ServerLevel level,Vec3 from,Vec3 to) {
        if(!finite(from) || !finite(to))return false;
        for(int x=Mth.floor(Math.min(from.x,to.x)-.36)>>4;x<=Mth.floor(Math.max(from.x,to.x)+.36)>>4;x++)
            for(int z=Mth.floor(Math.min(from.z,to.z)-.36)>>4;z<=Mth.floor(Math.max(from.z,to.z)+.36)>>4;z++)
                if(!level.hasChunkAt(new BlockPos(x<<4,0,z<<4)))return false;
        return true;
    }

    private static final class Shard extends Display.BlockDisplay {
        final long expires;

        Shard(ServerLevel world,BlockState original,Vec3 position,float size,long expires) {
            super(EntityType.BLOCK_DISPLAY,world);
            this.expires=expires;
            CompoundTag data=new CompoundTag();
            data.put("block_state",NbtUtils.writeBlockState(original));
            CompoundTag transform=new CompoundTag();
            transform.put("scale",floats(size,size,size));
            transform.put("translation",floats(-size/2,-size/2,-size/2));
            transform.put("left_rotation",floats(0,0,0,1));
            transform.put("right_rotation",floats(0,0,0,1));
            data.put("transformation",transform);
            readAdditionalSaveData(data);
            setNoGravity(true);
            setPos(position);
        }

        @Override public boolean shouldBeSaved() { return false; }

        @Override public void tick() {
            super.tick();
            if(level().getGameTime()>=expires)discard();
        }

        private static ListTag floats(float... values) {
            ListTag list=new ListTag();
            for(float f:values)list.add(FloatTag.valueOf(f));
            return list;
        }
    }
}
