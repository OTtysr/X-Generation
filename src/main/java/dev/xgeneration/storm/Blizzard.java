package dev.xgeneration.storm;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Server-owned, bounded field active while Storm holds the frost cast. */
final class Blizzard {
    private static final double RADIUS=9;
    private static final int PULSE=5, MAX_TARGETS=96;
    private static final Map<ServerPlayer,Field> FIELDS=new WeakHashMap<>();

    private static final class Field {
        final ServerLevel level;
        final Vec3 center;
        final AABB bounds;
        final long startedAt;

        Field(ServerLevel level,Vec3 center) {
            this.level=level;
            this.center=center;
            this.bounds=new AABB(center,center).inflate(RADIUS);
            this.startedAt=level.getGameTime();
        }

        boolean contains(ServerPlayer owner,LivingEntity e) {
            return e.level()==level && Storm.valid(owner,e) && center.distanceToSqr(e.position())<=RADIUS*RADIUS;
        }

        void pulse(ServerPlayer owner) {
            int affected=0;
            for (LivingEntity target:level.getEntitiesOfClass(LivingEntity.class,bounds,e->contains(owner,e))) {
                // Reapply the same status, without immediate damage or a separate freeze/slow.
                WeatherEffects.chillFromBlizzard(target,owner);
                if (++affected>=MAX_TARGETS) break;
            }
            StormRightFx.emit(level,0,center,(float)RADIUS);
        }
    }

    private Blizzard() {}

    static void cast(ServerPlayer p,Vec3 center) {
        if (!p.isAlive() || !Double.isFinite(center.x) || !Double.isFinite(center.y) || !Double.isFinite(center.z)) return;
        Field field=new Field(p.serverLevel(),center);
        FIELDS.put(p,field);
        field.pulse(p);
    }

    static void tick(ServerPlayer p) {
        Field field=FIELDS.get(p);
        if (field==null) return;
        long age=field.level.getGameTime()-field.startedAt;
        if (p.level()!=field.level || !p.isAlive() || age<0) {
            clear(p);
            return;
        }
        if (age>0 && age%PULSE==0) field.pulse(p);
    }

    static void clear(ServerPlayer p) {
        FIELDS.remove(p);
    }
}
