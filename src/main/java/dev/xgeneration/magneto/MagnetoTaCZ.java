package dev.xgeneration.magneto;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.fml.ModList;

/** No hard linkage to an optional mod. Unknown kinetic layouts fail closed. */
public final class MagnetoTaCZ {
    public static final String CLASS_NAME = "com.tacz.guns.entity.EntityKineticBullet";
    static final double MAX_SPEED = 64;
    private static final String PINNED_AGE = "xgeneration:magneto_tacz_pinned_age";

    private record Layout(Field explosive, Field igniteEntity, Field igniteBlock, Field start, Field life) {}
    record Suspension(double traveled, double speed) {}

    private static final ClassValue<Layout> LAYOUTS = new ClassValue<>() {
        @Override protected Layout computeValue(Class<?> type) {
            if (!CLASS_NAME.equals(type.getName()) || !ModList.get().isLoaded("tacz")) return null;
            try {
                Class<?> hit = Class.forName("com.tacz.guns.util.TacHitResult", false, type.getClassLoader());
                type.getDeclaredMethod("onHitEntity", hit, Vec3.class, Vec3.class);
                return new Layout(field(type,"explosion",boolean.class), field(type,"igniteEntity",boolean.class),
                    field(type,"igniteBlock",boolean.class), field(type,"startPos",Vec3.class), field(type,"life",int.class));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                return null;
            }
        }
    };

    private MagnetoTaCZ() {}

    private static Field field(Class<?> type,String name,Class<?> exact) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        if (field.getType() != exact || Modifier.isStatic(field.getModifiers()) ||
            Modifier.isFinal(field.getModifiers()) || !field.trySetAccessible()) throw new NoSuchFieldException(name);
        return field;
    }

    static boolean matches(Projectile bullet) { return CLASS_NAME.equals(bullet.getClass().getName()); }

    static boolean eligible(Projectile bullet) {
        Layout layout = LAYOUTS.get(bullet.getClass());
        if (layout == null) return false;
        try {
            double speedSqr = bullet.getDeltaMovement().lengthSqr();
            return speedSqr > .035*.035 && speedSqr <= MAX_SPEED*MAX_SPEED &&
                !layout.explosive().getBoolean(bullet) && !layout.igniteEntity().getBoolean(bullet)
                && !layout.igniteBlock().getBoolean(bullet) && bullet.tickCount < layout.life().getInt(bullet)-1
                && layout.start().get(bullet) instanceof Vec3 once && Double.isFinite(once.lengthSqr());
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    static Suspension record(Projectile bullet, Vec3 interceptedAt) {
        Layout layout = LAYOUTS.get(bullet.getClass());
        if (layout == null) return null;
        try {
            if (!(layout.start().get(bullet) instanceof Vec3 start)) return null;
            double traveled = start.distanceTo(interceptedAt);
            return Double.isFinite(traveled) ? new Suspension(traveled,bullet.getDeltaMovement().length()) : null;
        } catch (IllegalAccessException ignored) { return null; }
    }

    static void markHeld(Projectile bullet) {
        bullet.getPersistentData().putInt(PINNED_AGE,bullet.tickCount);
        MagnetoTaCZSync.publish(bullet,true);
    }

    static void pingHeld(Projectile bullet) {
        if (Math.floorMod(bullet.level().getGameTime()+bullet.getId(),4) == 0)
            MagnetoTaCZSync.publish(bullet,true);
    }

    static boolean relaunch(Projectile bullet, Suspension before, Vec3 spawn, Vec3 direction) {
        Layout layout = LAYOUTS.get(bullet.getClass());
        try {
            // Preserve original TaCZ distance falloff instead of making the ricochet a fresh shot.
            if (layout == null) return false;
            layout.start().set(bullet, spawn.subtract(direction.scale(before.traveled())));
        } catch (IllegalAccessException ignored) { return false; }
        bullet.getPersistentData().remove(PINNED_AGE);
        bullet.setDeltaMovement(direction.scale(before.speed()));
        MagnetoTaCZSync.publish(bullet,false);
        return true;
    }

    static void extinguish(Projectile bullet) {
        bullet.getPersistentData().remove(PINNED_AGE);
        bullet.discard(); // No real pickup item, no impact damage, no manufactured entity.
    }

    public static boolean pauseTick(Projectile bullet) {
        if (!matches(bullet)) return false;
        if (bullet.level().isClientSide) return MagnetoTaCZSync.clientPause(bullet);
        var data = bullet.getPersistentData();
        if (data.contains(PINNED_AGE)) {
            // The level increments entity age before calling tick, outside TaCZ itself.
            bullet.tickCount = data.getInt(PINNED_AGE);
            return true;
        }
        return MagneticIntercept.captureKinetic(bullet);
    }
}
