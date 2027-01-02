package dev.xgeneration.iceman;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.MagneticIntercept;
import dev.xgeneration.forge.mixin.MagnetoLodgedArrowAccessor;
import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Holds the original vanilla arrow in an actual temporary ice surface. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class IceProjectilePins {
    private static final Map<AbstractArrow,Pin> PINS=new MapMaker().weakKeys().makeMap();
    private record Pin(WeakReference<IceWallEntity> wall,Vec3 point,float yaw,float pitch,long until) {}
    private IceProjectilePins() {}

    static boolean vanillaArrow(Projectile projectile) {
        return projectile instanceof AbstractArrow &&
                (projectile.getType()==EntityType.ARROW || projectile.getType()==EntityType.SPECTRAL_ARROW);
    }

    public static boolean isPinned(AbstractArrow arrow) { return !arrow.level().isClientSide && PINS.containsKey(arrow); }

    /** The Level ProjectileUtil overload reports the entity anchor, not the ray contact.
     * Reuse the exact same live ice geometry and reject any intervening terrain. */
    @Nullable static Vec3 contact(Projectile projectile,IceWallEntity wall) {
        if (!(projectile.level() instanceof ServerLevel world) || wall.level()!=world || !wall.canBeCollidedWith())
            return null;
        Vec3 from=projectile.position(), motion=projectile.getDeltaMovement(), to=from.add(motion);
        if (!finite(from) || !finite(motion) || !finite(to)) return null;
        AABB shape=wall.roundShield()?wall.shieldProjectileBox():wall.radial()?wall.radialProjectileBox():wall.getBoundingBox();
        Optional<Vec3> contact=wall.arcStroke() && !wall.radial() && !wall.roundShield()
                ? wall.groundWallContact(from,to)
                : shape.contains(from)?Optional.of(from):shape.clip(from,to);
        Vec3 at=contact.orElse(null);
        if (at==null || !finite(at)) return null;
        if (at.distanceToSqr(from)>1e-10) {
            AABB path=new AABB(from,at).inflate(.001);
            if (!world.hasChunksAt(BlockPos.containing(path.minX,path.minY,path.minZ),
                    BlockPos.containing(path.maxX,path.maxY,path.maxZ))) return null;
            HitResult solid=world.clip(new ClipContext(from,at,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,projectile));
            if (solid.getType()!=HitResult.Type.MISS && solid.getLocation().distanceToSqr(from)+1e-7<at.distanceToSqr(from))
                return null;
        }
        return at;
    }

    private static boolean finite(Vec3 value) {
        return Double.isFinite(value.x)&&Double.isFinite(value.y)&&Double.isFinite(value.z);
    }

    static boolean pin(AbstractArrow arrow,IceWallEntity wall,Vec3 contact) {
        if (!vanillaArrow(arrow) || arrow.level().isClientSide || arrow.isRemoved() || arrow.isNoPhysics() ||
                MagneticIntercept.pausesNativeArrow(arrow) || !wall.canBeCollidedWith() || wall.level()!=arrow.level()) return false;
        if (PINS.containsKey(arrow)) return true;
        Vec3 velocity=arrow.getDeltaMovement();
        if (!finite(velocity) || !finite(contact)) return false;
        Vec3 dir=velocity.normalize();
        float yaw=arrow.getYRot(),pitch=arrow.getXRot();
        if (velocity.lengthSqr()>1e-10) {
            yaw=(float)Math.toDegrees(Math.atan2(dir.x,dir.z));
            pitch=(float)Math.toDegrees(Math.atan2(dir.y,dir.horizontalDistance()));
        }
        // Follow vanilla's small offset toward the incoming shaft. It may be picked up
        // normally (or retrieved as a lodged arrow by Magneto), never cloned or reflected.
        Vec3 point=contact.subtract(dir.scale(.035));
        Pin pin=new Pin(new WeakReference<>(wall),point,yaw,pitch,wall.level().getGameTime()+wall.remainingTicks());
        PINS.put(arrow,pin);
        arrow.setCritArrow(false);
        arrow.setPierceLevel((byte)0);
        park(arrow,pin);
        arrow.hasImpulse=true;
        IceStatus.arrowPin(arrow,wall,pin.until,pin.point,pin.yaw,pin.pitch,false);
        return true;
    }

    private static void park(AbstractArrow arrow,Pin pin) {
        // Native inGround is intentionally retained: the existing pickup and magnetic
        // retrieval paths operate on this same original arrow. Native ticking is paused
        // only while the ice wall exists, not forever and not for ordinary lodged arrows.
        MagnetoLodgedArrowAccessor access=(MagnetoLodgedArrowAccessor)arrow;
        access.xgeneration$setInGround(true);
        access.xgeneration$setInGroundTime(0);
        arrow.shakeTime=0;
        if (arrow.position().distanceToSqr(pin.point)>1e-12) arrow.setPos(pin.point);
        arrow.setDeltaMovement(Vec3.ZERO);
        arrow.setYRot(pin.yaw);arrow.setXRot(pin.pitch);
        arrow.yRotO=pin.yaw;arrow.xRotO=pin.pitch;
        arrow.xo=pin.point.x;arrow.yo=pin.point.y;arrow.zo=pin.point.z;
    }

    /** Existing arrow tick hook. True means there is still a real embedded ice surface. */
    public static boolean beforeNativeTick(AbstractArrow arrow) {
        if (arrow.level().isClientSide) return false;
        Pin pin=PINS.get(arrow);
        if (pin==null || !keep(arrow,pin)) return false;
        park(arrow,pin);
        return true;
    }

    /** Forge's SKIP_ENTITY still runs the rest of the capture-tick's vanilla update. */
    public static void afterNativeTick(AbstractArrow arrow) {
        if (arrow.level().isClientSide) return;
        Pin pin=PINS.get(arrow);
        if (pin!=null && keep(arrow,pin)) park(arrow,pin);
    }

    private static boolean keep(AbstractArrow arrow,Pin pin) {
        if (arrow.isRemoved()) { PINS.remove(arrow,pin);return false; }
        // Magneto's actual retrieval clears inGround and owns flight again. Never
        // overwrite that projectile's movement or other powers' no-physics state.
        if (MagneticIntercept.pausesNativeArrow(arrow) || arrow.isNoPhysics() ||
                !((MagnetoLodgedArrowAccessor)arrow).xgeneration$isInGround()) {
            release(arrow,pin,false);return false;
        }
        IceWallEntity wall=pin.wall.get();
        if (wall==null || wall.level()!=arrow.level() || !wall.canBeCollidedWith() ||
                arrow.level().getGameTime()>=pin.until) {
            release(arrow,pin,true);return false;
        }
        return true;
    }

    private static void release(AbstractArrow arrow,Pin pin,boolean drop) {
        if (!PINS.remove(arrow,pin) || arrow.isRemoved()) return;
        if (drop) {
            MagnetoLodgedArrowAccessor access=(MagnetoLodgedArrowAccessor)arrow;
            access.xgeneration$setInGround(false);access.xgeneration$setInGroundTime(0);
            arrow.shakeTime=0;
            // Remove the incoming momentum. The original gravity/owner/pickup survive.
            arrow.setDeltaMovement(0,-.04,0);
            arrow.hasImpulse=true;
        }
        IceStatus.arrowPin(arrow,pin.wall.get(),0,arrow.position(),arrow.getYRot(),arrow.getXRot(),drop);
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        // Also handles a wall's shatter or expiry when it ticks after the arrow.
        for (var entry:PINS.entrySet()) {
            AbstractArrow arrow=entry.getKey();
            if (arrow!=null) keep(arrow,entry.getValue());
        }
    }

    @SubscribeEvent public static void track(PlayerEvent.StartTracking event) {
        if (!(event.getEntity() instanceof ServerPlayer observer) || !(event.getTarget() instanceof AbstractArrow arrow)) return;
        Pin pin=PINS.get(arrow);
        if (pin!=null && keep(arrow,pin)) {
            IceWallEntity wall=pin.wall.get();
            if (wall!=null) IceStatus.arrowPinTo(observer,arrow,wall,pin.until,pin.point,pin.yaw,pin.pitch,false);
        }
    }
}
