package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundTeleportEntityPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Steel Throne. All casts, resource consumption and collision checks run on the logical server. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class MagneticThrone {
    private static final int HOLD = 7, CAPACITY = 6, REFILL = 40, SHIELD = 80, WALL = 120;
    private static final String ENERGY = "XGenerationThroneCharge";
    private static final String FLIGHT_LOAN = "XGenerationThroneFlightLoan";
    private static final DustParticleOptions GLOW = new DustParticleOptions(new Vector3f(.82f, .17f, 1f), .9f);
    private static final Map<UUID, State> ACTIVE = new HashMap<>();

    private MagneticThrone() {}

    private static final class State {
        final ServerLevel level;
        final List<Wall> walls = new ArrayList<>(2);
        final List<Ram> rams = new ArrayList<>(2);
        long down = -1, nextCast;
        boolean sneaking, handled, granted, previousFlying;
        Plate platform, shield;

        State(ServerPlayer p) { level = p.serverLevel(); }
    }

    static void press(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator()) return;
        State s = ACTIVE.computeIfAbsent(p.getUUID(), id -> new State(p));
        long now = p.serverLevel().getGameTime();
        if (s.level != p.serverLevel() || s.down >= 0 || now < s.nextCast) return;
        s.down = now;
        s.sneaking = p.isShiftKeyDown();
        s.handled = false;
    }

    static void release(ServerPlayer p) {
        State s = ACTIVE.get(p.getUUID());
        if (s == null || s.down < 0) return;
        if (!p.isAlive() || p.isSpectator() || s.level != p.serverLevel()) { clear(p); return; }
        long now = s.level.getGameTime();
        if (!s.handled) {
            if (now - s.down >= HOLD) hold(p, s);
            else if (s.sneaking) ram(p, s);
            else toggleFlight(p, s);
        }
        finishPress(s, now);
    }

    private static void finishPress(State s, long now) {
        if (s.shield != null) { s.shield.close(); s.shield = null; }
        s.down = -1;
        s.nextCast = now + 3;
    }

    private static void hold(ServerPlayer p, State s) {
        s.handled = true;
        if (s.sneaking) {
            placeWall(p, s);
        } else if (spend(p)) {
            s.shield = new Plate(s.level, 2.65f, 1.36f, .12f);
            showShield(p, s);
        }
    }

    static void tick(ServerPlayer p) {
        State s = ACTIVE.get(p.getUUID());
        if (s == null) return;
        if (p.serverLevel() != s.level || !p.isAlive() || p.isSpectator()) { clear(p); return; }
        long now = s.level.getGameTime();
        if (s.down >= 0) {
            long age = now - s.down;
            if (!s.handled && age >= HOLD) hold(p, s);
            if (age >= HOLD + SHIELD) finishPress(s, now); // Includes a lost key-up packet.
            else if (s.shield != null) showShield(p, s);
        }
        if (s.platform != null) {
            if (!p.getAbilities().mayfly || !p.getAbilities().flying || p.isPassenger()) {
                land(p, s);
            } else {
                p.fallDistance = 0;
                s.platform.show(p.position().add(0, -.10, 0), p.getYRot());
                if (now % 5 == 0) sparks(s.level, p.position(), .78, .08, .78);
            }
        }
        for (Iterator<Wall> it = s.walls.iterator(); it.hasNext();) {
            Wall wall = it.next();
            if (now >= wall.expires || !loaded(s.level, wall.box)) {
                wall.plate.close(); it.remove();
            } else wall.block(p);
        }
        for (Iterator<Ram> it = s.rams.iterator(); it.hasNext();) {
            Ram ram = it.next();
            if (!ram.advance(p)) { ram.plate.close(); it.remove(); }
        }
        if (s.down < 0 && s.platform == null && s.walls.isEmpty() && s.rams.isEmpty() && now >= s.nextCast)
            ACTIVE.remove(p.getUUID());
    }

    static void clear(ServerPlayer p) {
        State s = ACTIVE.remove(p.getUUID());
        if (s == null) return;
        if (s.shield != null) s.shield.close();
        for (Wall w : s.walls) w.plate.close();
        for (Ram r : s.rams) r.plate.close();
        if (s.platform != null) land(p, s);
    }

    private static void toggleFlight(ServerPlayer p, State s) {
        if (s.platform != null) { land(p, s); return; }
        if (p.isPassenger() || p.isSleeping() || p.isFallFlying()) return;
        var a = p.getAbilities();
        s.previousFlying = a.flying;
        s.granted = !a.mayfly;
        if (s.granted) p.getPersistentData().putBoolean(FLIGHT_LOAN, true);
        a.mayfly = true;
        a.flying = true;
        p.onUpdateAbilities();
        p.fallDistance = 0;
        if (p.onGround()) {
            p.setDeltaMovement(p.getDeltaMovement().add(0, .35, 0));
            p.hurtMarked = true;
        }
        s.platform = new Plate(s.level, 1.9f, .14f, 1.65f);
        s.platform.show(p.position().add(0, -.10, 0), p.getYRot());
        sound(p, 1.3f);
    }

    private static void land(ServerPlayer p, State s) {
        s.platform.close();
        s.platform = null;
        var a = p.getAbilities();
        // Never revoke pre-existing permission or a later creative/spectator transition.
        if (s.granted && !p.isCreative() && !p.isSpectator()) {
            a.mayfly = false;
            a.flying = false;
        } else if (!s.granted && !s.previousFlying && !p.isSpectator()) {
            a.flying = false;
        }
        s.granted = false;
        p.getPersistentData().remove(FLIGHT_LOAN);
        p.onUpdateAbilities();
        if (!a.flying && p.isAlive() && !p.onGround() && !p.isSpectator()) {
            p.fallDistance = 0;
            p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false));
        }
    }

    @SubscribeEvent
    public static void recoverAfterRestart(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !p.getPersistentData().getBoolean(FLIGHT_LOAN)) return;
        // A crash can save both mayfly and our loan marker without invoking the logout handler.
        p.getPersistentData().remove(FLIGHT_LOAN);
        if (p.isCreative() || p.isSpectator() || ACTIVE.containsKey(p.getUUID())) return;
        p.getAbilities().mayfly = false;
        p.getAbilities().flying = false;
        p.onUpdateAbilities();
        p.fallDistance = 0;
        if (!p.onGround()) p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 60, 0, false, false));
    }

    @SubscribeEvent
    public static void unload(LevelEvent.Unload event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        for (UUID id : new ArrayList<>(ACTIVE.keySet())) {
            State s = ACTIVE.get(id);
            if (s == null || s.level != level) continue;
            ServerPlayer owner = level.getServer().getPlayerList().getPlayer(id);
            if (owner != null) { clear(owner); continue; }
            ACTIVE.remove(id);
            if (s.platform != null) s.platform.close();
            if (s.shield != null) s.shield.close();
            for (Wall wall : s.walls) wall.plate.close();
            for (Ram ram : s.rams) ram.plate.close();
        }
    }

    // Lazy token bucket. Changing equipment cannot refresh the pool or delay replenishment.
    private static boolean spend(ServerPlayer p) {
        CompoundTag data = p.getPersistentData();
        long now = p.serverLevel().getGameTime();
        long debt = Math.max(0, Math.min((long)CAPACITY * REFILL, data.getLong(ENERGY) - now));
        if (debt > (CAPACITY - 1L) * REFILL) {
            p.displayClientMessage(Component.literal("钢铁王座 · 0/" + CAPACITY), true);
            return false;
        }
        data.putLong(ENERGY, now + debt + REFILL);
        int left = CAPACITY - 1 - (int)((debt + REFILL - 1) / REFILL);
        p.displayClientMessage(Component.literal("钢铁王座 · " + left + "/" + CAPACITY), true);
        sound(p, .8f + left * .08f);
        return true;
    }

    private static Vec3 forward(ServerPlayer p) { return Vec3.directionFromRotation(0, p.getYRot()); }

    private static void showShield(ServerPlayer p, State s) {
        Vec3 center = p.position().add(0, .72, 0).add(forward(p).scale(1.5));
        s.shield.show(center, p.getYRot());
    }

    @SubscribeEvent
    public static void shieldExplosion(ExplosionEvent.Detonate e) {
        if (!(e.getLevel() instanceof ServerLevel level)) return;
        Vec3 source = e.getExplosion().getPosition();
        // Remove only the bearer, before vanilla adds both damage and knockback.
        e.getAffectedEntities().removeIf(entity -> {
            if (!(entity instanceof ServerPlayer p)) return false;
            State s = ACTIVE.get(p.getUUID());
            if (s == null || s.shield == null || s.level != level || !p.isAlive() || p.isSpectator()) return false;
            Vec3 delta = source.subtract(p.position().add(0, 1, 0));
            if (delta.lengthSqr() < .01 || forward(p).dot(delta.normalize()) < .5) return false;
            sparks(level, p.position().add(0, 1, 0).add(forward(p).scale(1.5)), 1, 1, 1);
            return true;
        });
    }

    private static void placeWall(ServerPlayer p, State s) {
        Vec3 eye = p.getEyePosition(), view = p.getLookAngle();
        if (!loaded(s.level, new AABB(eye, eye.add(view.scale(12))))) return;
        Vec3 hit = s.level.clip(new ClipContext(eye, eye.add(view.scale(12)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, p)).getLocation();
        Vec3 normal = forward(p);
        boolean acrossX = Math.abs(normal.z) >= Math.abs(normal.x);
        double distance = Math.min(8, eye.distanceTo(hit) - .45);
        for (; distance > 1.6; distance -= .5) {
            Vec3 aim = eye.add(view.scale(distance));
            Vec3 center = new Vec3(aim.x, Math.max(aim.y, p.getY() + 1.51), aim.z);
            AABB box = new AABB(center, center).inflate(acrossX ? 2.5 : .11, 1.49, acrossX ? .11 : 2.5);
            if (!loaded(s.level, box) || !s.level.noCollision(box)
                    || !s.level.getEntitiesOfClass(LivingEntity.class, box).isEmpty()) continue;
            if (!spend(p)) return;
            if (s.walls.size() >= 2) s.walls.remove(0).plate.close();
            Wall wall = new Wall(box, acrossX, new Plate(s.level, 5, 3, .20f), s.level.getGameTime() + WALL);
            s.walls.add(wall);
            wall.plate.show(center, acrossX ? 0 : 90);
            return;
        }
    }

    private record Wall(AABB box, boolean acrossX, Plate plate, long expires) {
        void block(ServerPlayer p) {
            Vec3 center = box.getCenter();
            if (p.tickCount % 5 == 0) plate.show(center, acrossX ? 0 : 90);
            // Resolve intrusions against the *entry* side. No block edits, retries or teleporting through solids.
            AABB near = box.inflate(acrossX ? 0 : 1.6, 0, acrossX ? 1.6 : 0);
            int count = 0;
            for (LivingEntity enemy : p.serverLevel().getEntitiesOfClass(LivingEntity.class, near, e -> hostile(p, e))) {
                if (++count > 32) break;
                if (boss(enemy)) continue;
                double old = acrossX ? enemy.zo - center.z : enemy.xo - center.x;
                double at = acrossX ? enemy.getZ() - center.z : enemy.getX() - center.x;
                double side = old == 0 ? Math.copySign(1, at) : Math.signum(old);
                double correction = enemy.getBbWidth() * .5 + .13 - side * at;
                if (correction <= 0 || correction > 2.5) continue;
                Vec3 out = acrossX ? new Vec3(0, 0, side) : new Vec3(side, 0, 0);
                enemy.move(MoverType.SELF, out.scale(correction));
                Vec3 velocity = enemy.getDeltaMovement();
                enemy.setDeltaMovement(velocity.add(out.scale(Math.max(0, .12 - velocity.dot(out)))));
                enemy.hurtMarked = true;
            }
        }
    }

    private static void ram(ServerPlayer p, State s) {
        if (s.rams.size() >= 2 || !spend(p)) return;
        Vec3 point = p.position().add(0, 1.18, 0);
        s.rams.add(new Ram(point, forward(p), p.getYRot(), new Plate(s.level, 5, 2.2f, .18f)));
    }

    private static final class Ram {
        final Vec3 start, direction, right;
        final float yaw;
        final Plate plate;
        final Set<UUID> hits = new HashSet<>();
        final Set<UUID> pushed = new HashSet<>();
        int age;
        boolean stopped;

        Ram(Vec3 start, Vec3 direction, float yaw, Plate plate) {
            this.start = start; this.direction = direction; this.yaw = yaw; this.plate = plate;
            this.right = new Vec3(-direction.z, 0, direction.x);
        }

        boolean advance(ServerPlayer p) {
            ServerLevel level = p.serverLevel();
            if (++age > 19) return false;
            Vec3 from = start.add(direction.scale((age - 1) * 1.6));
            Vec3 to = from.add(direction.scale(1.6));
            if (age <= 10 && !stopped) {
                if (!loaded(level, new AABB(start, to).inflate(2.6, 1.15, 2.6))
                        || !open(level, p, from, to)) {
                    stopped = true;
                    plate.close();
                }
            }
            if (age <= 10 && !stopped) {
                plate.show(to, yaw);
                AABB sweep = new AABB(from, to).inflate(2.6, 1.1, 2.6);
                for (LivingEntity e : level.getEntitiesOfClass(LivingEntity.class, sweep, mob -> hostile(p, mob))) {
                    if (hits.size() >= 24) break;
                    Vec3 rel = e.getBoundingBox().getCenter().subtract(from);
                    double along = rel.dot(direction), side = rel.dot(right);
                    if (along < -.05 || along > 1.65 || Math.abs(side) > 2.5 + .5 * e.getBbWidth()
                            || hits.contains(e.getUUID()) || !open(level, p, start, e.getBoundingBox().getCenter())) continue;
                    hits.add(e.getUUID());
                    boolean fixed = boss(e);
                    Vec3 priorMotion = e.getDeltaMovement();
                    boolean landed = e.hurt(p.damageSources().indirectMagic(p, p), 12f);
                    if (fixed) e.setDeltaMovement(priorMotion);
                    if (landed && !fixed && e.isAlive()) {
                        MagneticZone.free(e);
                        e.setDeltaMovement(direction.scale(1.65).add(0, .26, 0));
                        e.hurtMarked = true;
                        pushed.add(e.getUUID());
                    }
                }
                if (age == 10) plate.close();
            }
            for (Iterator<UUID> it = pushed.iterator(); it.hasNext();) {
                if (!(level.getEntity(it.next()) instanceof LivingEntity e) || !hostile(p, e)) { it.remove(); continue; }
                if (e.horizontalCollision && e.getDeltaMovement().dot(direction) < .2) {
                    e.hurt(p.damageSources().indirectMagic(p, p), 22f);
                    sparks(level, e.getBoundingBox().getCenter(), .35, .35, .35);
                    it.remove();
                }
            }
            return (!stopped && age < 10) || !pushed.isEmpty();
        }
    }

    private static boolean open(ServerLevel level, ServerPlayer p, Vec3 from, Vec3 to) {
        return level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p))
                .getType() == HitResult.Type.MISS;
    }

    private static boolean hostile(ServerPlayer p, LivingEntity e) {
        return e instanceof Mob m && (m instanceof Enemy || m.getTarget() == p)
                && e.isAlive() && !e.isInvulnerable() && !e.isSpectator() && !e.isPassenger() && !e.isVehicle()
                && !p.isAlliedTo(e) && !e.isAlliedTo(p)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID() != null)
                && !m.getPersistentData().contains("VenomMinion")
                && !MagneticCurtain.controls(m) && !MagneticHand.holding(m);
    }

    private static boolean boss(LivingEntity e) {
        return e instanceof ElderGuardian || e.getType().is(Tags.EntityTypes.BOSSES) || e.getMaxHealth() >= 150f;
    }

    private static boolean loaded(ServerLevel level, AABB box) {
        return level.getWorldBorder().isWithinBounds(box)
                && level.hasChunksAt(BlockPos.containing(box.minX, box.minY, box.minZ),
                                     BlockPos.containing(box.maxX, box.maxY, box.maxZ));
    }

    private static void sparks(ServerLevel level, Vec3 pos, double dx, double dy, double dz) {
        level.sendParticles(GLOW, pos.x, pos.y, pos.z, 7, dx, dy, dz, 0);
    }

    private static void sound(ServerPlayer p, float pitch) {
        p.serverLevel().playSound(null, p.getX(), p.getY(), p.getZ(), SoundEvents.IRON_GOLEM_REPAIR,
                SoundSource.PLAYERS, .65f, pitch);
    }

    /** Client-only vanilla block displays: never registered in the level, saved to a chunk or dropped as items. */
    private static final class Plate {
        private final Display.BlockDisplay display;
        private final ServerLevel level;
        private final Set<ServerPlayer> viewers = new HashSet<>();

        Plate(ServerLevel level, float width, float height, float depth) {
            this.level = level;
            display = EntityType.BLOCK_DISPLAY.create(level);
            if (display == null) return;
            CompoundTag tag = display.saveWithoutId(new CompoundTag());
            tag.put("block_state", NbtUtils.writeBlockState(Blocks.IRON_BLOCK.defaultBlockState()));
            CompoundTag transform = new CompoundTag();
            transform.put("scale", floats(width, height, depth));
            transform.put("translation", floats(-width / 2, -height / 2, -depth / 2));
            transform.put("left_rotation", floats(0, 0, 0, 1));
            transform.put("right_rotation", floats(0, 0, 0, 1));
            tag.put("transformation", transform);
            display.load(tag);
        }

        private static ListTag floats(float... data) {
            ListTag tag = new ListTag();
            for (float f : data) tag.add(FloatTag.valueOf(f));
            return tag;
        }

        void show(Vec3 location, float yaw) {
            if (display == null) return;
            boolean moved = !display.position().equals(location) || display.getYRot() != yaw;
            display.setPos(location);
            display.setYRot(yaw);
            viewers.removeIf(v -> {
                if (!v.isRemoved() && v.serverLevel() == level && v.distanceToSqr(location) <= 56 * 56) return false;
                if (!v.isRemoved() && v.connection != null)
                    v.connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
                return true;
            });
            for (ServerPlayer viewer : level.players()) {
                if (viewer.connection == null || viewer.isRemoved()
                        || (!viewers.contains(viewer) && viewer.distanceToSqr(location) > 48 * 48)) continue;
                if (viewers.add(viewer)) {
                    viewer.connection.send(new ClientboundAddEntityPacket(display));
                    var metadata = display.getEntityData().getNonDefaultValues();
                    if (metadata != null) viewer.connection.send(new ClientboundSetEntityDataPacket(display.getId(), metadata));
                } else if (moved) viewer.connection.send(new ClientboundTeleportEntityPacket(display));
            }
        }

        void close() {
            if (display == null) return;
            for (ServerPlayer viewer : viewers)
                if (!viewer.isRemoved() && viewer.connection != null)
                    viewer.connection.send(new ClientboundRemoveEntitiesPacket(display.getId()));
            viewers.clear();
        }
    }
}
