package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.RelativeMovement;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** The caster carries a temporary storm; only server observations can pull, bind or hurt targets. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class StormAvatar {
    static final double ENERGY_PER_TICK=.40, OUTER_RADIUS=12, INNER_RADIUS=4;
    private static final int KEEP_TIMEOUT=12;
    private static final double OUTER_SQR=OUTER_RADIUS*OUTER_RADIUS, INNER_SQR=INNER_RADIUS*INNER_RADIUS;
    private static final int MAX_SCAN=64, MAX_OUTER=18, MAX_CAPTIVES=8, PULL_INTERVAL=4, FX_INTERVAL=12;
    private static final float DAMAGE=4f;
    private static final double MAX_ORBIT_STEP=1.25, ORBIT_RATE=.153, EPS=1.0e-5;
    private static final Set<RelativeMovement> KEEP_LOOK=Set.of(RelativeMovement.Y_ROT,RelativeMovement.X_ROT);
    private static final EntityTypeTest<Entity,LivingEntity> LIVING=EntityTypeTest.forClass(LivingEntity.class);
    private static final Map<ServerPlayer,Avatar> ACTIVE=new WeakHashMap<>();
    private static final Map<Entity,Captive> PINNED=new IdentityHashMap<>();

    private static final class Avatar {
        final ServerLevel level;
        final long started;
        long lastKeep,lastPaid;
        final Map<LivingEntity,Captive> captives=new LinkedHashMap<>();
        final StormAvatarDebris debris=new StormAvatarDebris();
        Vec3 previous;

        Avatar(ServerPlayer p) {
            level=p.serverLevel();
            started=level.getGameTime();
            lastKeep=lastPaid=started;
            previous=p.position();
        }
    }

    private record Captive(Avatar avatar,double angle,double radius,double lift,long caughtAt) {}

    private StormAvatar() {}

    private static boolean canChannel(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && Storm.powered(p)
                && !pinned(p) && !Storm.charging(p) && !StormThunderDash.active(p)
                && !StormParalysis.active(p) && !dev.xgeneration.magik.Magik.gripped(p)
                && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p)
                && !p.isPassenger() && !p.isVehicle() && !p.isSleeping() && !p.isFallFlying()
                && p.containerMenu==p.inventoryMenu;
    }

    static boolean start(ServerPlayer p) {
        if(!canChannel(p) || !p.serverLevel().hasChunkAt(p.blockPosition()))return false;

        if(active(p)) {
            keep(p);
            return false;
        }
        clear(p);
        // Reserve the first tick only; the same game tick cannot be charged twice.
        if(!StormEnergy.spend(p,ENERGY_PER_TICK)) {
            p.displayClientMessage(Component.translatable("hud.xgeneration.storm.avatar_energy"),true);
            return false;
        }
        var avatar=new Avatar(p);
        ACTIVE.put(p,avatar);
        emit(p,avatar,StormInfusionFx.Kind.AVATAR_START,0);
        return true;
    }

    static void keep(ServerPlayer p) {
        var avatar=ACTIVE.get(p);
        // A late heartbeat cannot resurrect a finished or disconnected cast.
        if(avatar!=null && valid(p,avatar))avatar.lastKeep=avatar.level.getGameTime();
    }

    static boolean active(ServerPlayer p) {
        Avatar avatar=ACTIVE.get(p);
        return avatar!=null && valid(p,avatar);
    }

    /** Read only on the server thread; movement hooks must not consult shared state on a client. */
    public static boolean pinned(Entity target) {
        if(target.level().isClientSide() || target.isRemoved() || !target.isAlive())return false;
        Captive captive=PINNED.get(target);
        return captive!=null && target.level()==captive.avatar.level && heartbeat(captive.avatar);
    }

    static void clear(ServerPlayer p) {
        Avatar avatar=ACTIVE.remove(p);
        if(avatar==null)return;
        for(LivingEntity target:avatar.captives.keySet()) release(target,avatar);
        avatar.captives.clear();
        avatar.debris.clear();
        if(p.level()==avatar.level) emit(p,avatar,StormInfusionFx.Kind.AVATAR_END,1);
    }

    private static boolean heartbeat(Avatar a) {
        long now=a.level.getGameTime();
        return now>=a.started && now-a.lastKeep<=KEEP_TIMEOUT;
    }

    private static boolean valid(ServerPlayer p,Avatar a) {
        return p.level()==a.level && heartbeat(a) && canChannel(p);
    }

    private static void emit(ServerPlayer p,Avatar a,StormInfusionFx.Kind kind,float phase) {
        StormInfusionFx.emit(a.level,kind,p.getId(),p.position(),p.getDeltaMovement(),phase);
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if(event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p))return;
        var avatar=ACTIVE.get(p);
        if(avatar==null)return;
        if(!valid(p,avatar) || !p.serverLevel().hasChunkAt(p.blockPosition())
                || avatar.previous.distanceToSqr(p.position())>64) {
            // Actual dimension changes or abrupt teleports must not tow trapped players.
            clear(p);
            return;
        }
        avatar.previous=p.position();
        long now=avatar.level.getGameTime();
        if(now>avatar.lastPaid) {
            if(!StormEnergy.spend(p,ENERGY_PER_TICK)) {
                // Remove a fractional remainder without granting an unpaid gameplay tick.
                double remaining=StormEnergy.available(p);
                if(remaining>0 && remaining<=StormEnergy.quote(p,ENERGY_PER_TICK))
                    StormEnergy.spendExact(p,remaining);
                clear(p);
                return;
            }
            avatar.lastPaid=now;
        }
        int age=(int)(now-avatar.started);
        Vec3 center=p.position().add(0,.9,0);
        for(var it=avatar.captives.entrySet().iterator();it.hasNext();) {
            var entry=it.next();
            var victim=entry.getKey();
            if(!eligible(p,victim) || !canOrbit(victim) || !loaded(avatar.level,victim.getBoundingBox())
                    || victim.getBoundingBox().getCenter().distanceToSqr(center)>OUTER_SQR) {
                release(victim,avatar);
                it.remove();
            } else orbit(p,victim,entry.getValue(),now);
        }
        if(age%PULL_INTERVAL==0) pullAndDamage(p,avatar,center,age);
        avatar.debris.tick(p,center,OUTER_RADIUS);
        if(age>0 && age%FX_INTERVAL==0)emit(p,avatar,StormInfusionFx.Kind.AVATAR_PULSE,
                (float)(StormEnergy.available(p)/StormEnergy.capacity(p)));
    }

    private static void pullAndDamage(ServerPlayer owner,Avatar avatar,Vec3 center,int age) {
        var candidates=new ArrayList<LivingEntity>();
        avatar.level.getEntities(LIVING,new AABB(center,center).inflate(OUTER_RADIUS),
                target->eligible(owner,target)
                        && target.getBoundingBox().getCenter().distanceToSqr(center)<=OUTER_SQR,
                candidates,MAX_SCAN);
        candidates.sort(Comparator.comparingDouble(e->e.getBoundingBox().getCenter().distanceToSqr(center)));
        // Already captive entities remain in their orbit even out of sight of the caster;
        // force and new damage do not go through solid terrain.
        int seen=0;
        for(LivingEntity target:candidates) {
            Vec3 targetCenter=target.getBoundingBox().getCenter();
            if(!visible(owner,owner.getEyePosition(),targetCenter))continue;
            if(++seen>MAX_OUTER)break;
            double dist=targetCenter.distanceToSqr(center);
            if(dist<=INNER_SQR && avatar.captives.size()<MAX_CAPTIVES && !pinned(target)
                    && canOrbit(target) && !(target instanceof ServerPlayer other && active(other))) {
                capture(owner,avatar,target);
            } else if(!pinned(target) && canOrbit(target)) {
                // Add bounded velocity and let normal collision handle targets outside the eye.
                Vec3 current=target.getDeltaMovement();
                Vec3 toward=center.subtract(targetCenter);
                Vec3 horizontal=new Vec3(toward.x,0,toward.z).normalize();
                double pull=.14+.11*(1-Mth.clamp((Math.sqrt(dist)-INNER_RADIUS)/(OUTER_RADIUS-INNER_RADIUS),0,1));
                double y=Mth.clamp(current.y*.62+toward.y*.085,-.26,.24);
                target.setDeltaMovement(current.x*.70+horizontal.x*pull,y,current.z*.70+horizontal.z*pull);
                target.hurtMarked=true;
            }
            if(age>0 && age%20==0) target.hurt(owner.damageSources().indirectMagic(owner,owner),DAMAGE);
        }
    }

    private static boolean eligible(ServerPlayer owner,LivingEntity target) {
        return target.level()==owner.level() && !target.isRemoved() && !target.isInvulnerable()
                && Storm.valid(owner,target)
                && (!(target instanceof OwnableEntity pet) || !owner.getUUID().equals(pet.getOwnerUUID()))
                && (!(target instanceof Player) || owner.getServer().isPvpAllowed());
    }

    private static boolean canOrbit(LivingEntity victim) {
        return !victim.isPassenger() && !victim.isVehicle() && victim.getBbWidth()<=3f && victim.getBbHeight()<=3.5f;
    }

    private static void capture(ServerPlayer owner,Avatar avatar,LivingEntity target) {
        int slot=avatar.captives.size();
        Vec3 off=target.position().subtract(owner.position());
        double angle=Math.atan2(off.z,off.x);
        if(off.horizontalDistanceSqr()<.20)angle+=slot*2.399963;
        double radius=Mth.clamp(off.horizontalDistance(),1.5,2.9);
        double lift=1.35+(slot%3)*.43;
        var captive=new Captive(avatar,angle,radius,lift,avatar.level.getGameTime());
        avatar.captives.put(target,captive);
        PINNED.put(target,captive);
        freeze(target);
    }

    private static void orbit(ServerPlayer owner,LivingEntity target,Captive captive,long now) {
        double age=now-captive.caughtAt;
        double angle=captive.angle+age*ORBIT_RATE;
        Vec3 desired=owner.position().add(Math.cos(angle)*captive.radius,
                captive.lift+Math.sin(angle*1.8)*.32,Math.sin(angle)*captive.radius);
        Vec3 delta=desired.subtract(target.position());
        if(delta.lengthSqr()>MAX_ORBIT_STEP*MAX_ORBIT_STEP)delta=delta.normalize().scale(MAX_ORBIT_STEP);
        freeze(target);
        if(delta.lengthSqr()<EPS) {
            settleView(target,now);
            return;
        }
        var level=captive.avatar.level;
        if(!clearStep(level,target,delta)) {
            // Near a wall prefer vertical travel or a single unblocked lateral component;
            // never teleport around the obstruction or switch noclip on.
            var y=new Vec3(0,delta.y,0);
            var x=new Vec3(delta.x,0,0);
            var z=new Vec3(0,0,delta.z);
            Vec3 side=Math.abs(delta.x)>=Math.abs(delta.z)?x:z;
            Vec3 other=side==x?z:x;
            if(clearStep(level,target,side))delta=side;
            else if(clearStep(level,target,other))delta=other;
            else if(clearStep(level,target,y))delta=y;
            else {
                settleView(target,now);
                return;
            }
        }
        Vec3 to=target.position().add(delta);
        if(Math.abs(delta.y)>EPS)target.setOnGround(false);
        if(target instanceof ServerPlayer player) {
            player.connection.teleport(to.x,to.y,to.z,player.getYRot(),player.getXRot(),KEEP_LOOK);
        } else target.setPos(to);
    }

    private static void settleView(LivingEntity target,long now) {
        // A blocked orbit still owns the server position; keep local anticipation
        // from visually walking away when no swept step was possible for several ticks.
        if(now%5==0 && target instanceof ServerPlayer player) {
            player.connection.teleport(player.getX(),player.getY(),player.getZ(),
                    player.getYRot(),player.getXRot(),KEEP_LOOK);
        }
    }

    private static void freeze(LivingEntity entity) {
        boolean moving=entity.getDeltaMovement().lengthSqr()>EPS;
        entity.xxa=0;
        entity.yya=0;
        entity.zza=0;
        entity.setDeltaMovement(Vec3.ZERO);
        entity.resetFallDistance();
        if(moving)entity.hurtMarked=true;
    }

    private static void release(LivingEntity target,Avatar avatar) {
        var captive=PINNED.get(target);
        if(captive!=null && captive.avatar==avatar) {
            PINNED.remove(target);
            if(!target.isRemoved() && target.level()==avatar.level)freeze(target);
        }
    }

    private static void detach(LivingEntity target) {
        var captive=PINNED.get(target);
        if(captive==null)return;
        captive.avatar.captives.remove(target);
        release(target,captive.avatar);
    }

    private static boolean clearStep(ServerLevel level,LivingEntity target,Vec3 step) {
        if(step.lengthSqr()<EPS)return false;
        AABB swept=target.getBoundingBox().expandTowards(step).deflate(EPS);
        return loaded(level,swept) && level.getWorldBorder().isWithinBounds(swept)
                && !level.getBlockCollisions(target,swept).iterator().hasNext()
                && level.getBlockStates(swept).noneMatch(state->!state.getFluidState().isEmpty());
    }

    private static boolean visible(ServerPlayer owner,Vec3 from,Vec3 to) {
        return loaded(owner.serverLevel(),new AABB(from,to))
                && owner.serverLevel().clip(new ClipContext(from,to,ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,owner)).getType()==HitResult.Type.MISS;
    }

    private static boolean loaded(ServerLevel level,AABB box) {
        int minX=Mth.floor(box.minX)>>4,maxX=Mth.floor(box.maxX)>>4;
        int minZ=Mth.floor(box.minZ)>>4,maxZ=Mth.floor(box.maxZ)>>4;
        for(int x=minX;x<=maxX;x++)for(int z=minZ;z<=maxZ;z++)if(!level.hasChunk(x,z))return false;
        return true;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void mitigate(LivingDamageEvent event) {
        if(event.getEntity() instanceof ServerPlayer p && active(p) && event.getAmount()>0
                && !event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            // After armor, enchantments and absorption, halve the actual health loss.
            event.setAmount(event.getAmount()*.50f);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void death(LivingDeathEvent event) {
        if(event.getEntity().level().isClientSide())return;
        if(event.getEntity() instanceof ServerPlayer player)clear(player);
        detach(event.getEntity());
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer player) { clear(player); detach(player); }
    }

    @SubscribeEvent
    public static void dimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if(event.getEntity() instanceof ServerPlayer player) { clear(player); detach(player); }
    }
}
