package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Quicksilver wind abilities:
 * 1. Right-Click Arm-Spin Cyclone: zero damage, knocks back / launches foes & projectiles, extinguishes fire,
 *    and fixes player movement to a slower speed independent of gear.
 * 2. Skill 2 Orbit Tornado: sprint in rapid circles (~0.2s = 4t per loop -> +0.5s = +10t tornado duration);
 *    tornado lifts entities and surface blocks, and orbiting blocks deal collision damage to entities.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverVortex {
    public static final int ORBIT_LOOP_TICKS = 4;        // ~0.2s per full circle
    public static final int TORNADO_TICKS_PER_LOOP = 10; // +0.5s tornado duration per circle
    public static final int MAX_TORNADO_TICKS = 140;     // 7.0s cap
    public static final double ORBIT_RADIUS = 3.2;
    public static final float BLOCK_HIT_DAMAGE = 4.5f;
    private static final int MAX_ORBIT_BLOCKS = 6;

    private static final UUID VORTEX_SLOW_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7709");
    private static final AttributeModifier VORTEX_SLOW_MOD = new AttributeModifier(
            VORTEX_SLOW_UUID, "quicksilver.arm_vortex_slow", -0.35D, AttributeModifier.Operation.MULTIPLY_TOTAL);

    private static final Set<UUID> ARM_VORTEX = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, OrbitRun> ORBITS = new HashMap<>();
    private static final List<Tornado> TORNADOES = new ArrayList<>();

    private static final class OrbitRun {
        final Tornado tornado;
        double angle;
        int loopTick;
        OrbitRun(Tornado tornado, double angle) { this.tornado = tornado; this.angle = angle; }
    }

    private static final class Tornado {
        final ServerLevel level;
        final UUID ownerId;
        final Vec3 center;
        int remainingTicks;
        int age;
        final List<OrbitBlock> blocks = new ArrayList<>();

        Tornado(ServerLevel level, UUID ownerId, Vec3 center, int initialTicks) {
            this.level = level;
            this.ownerId = ownerId;
            this.center = center;
            this.remainingTicks = initialTicks;
        }
    }

    private static final class OrbitBlock {
        final FallingBlockEntity entity;
        final BlockState state;
        double angle, height, radius;

        OrbitBlock(FallingBlockEntity entity, BlockState state, double angle, double height, double radius) {
            this.entity = entity;
            this.state = state;
            this.angle = angle;
            this.height = height;
            this.radius = radius;
        }
    }

    private QuicksilverVortex() {}

    public static void setArmVortex(ServerPlayer p, boolean active) {
        if (p == null) return;
        if (active && canVortex(p) && p.getMainHandItem().isEmpty()) {
            ARM_VORTEX.add(p.getUUID());
        } else {
            ARM_VORTEX.remove(p.getUUID());
        }
    }

    public static boolean isArmVortexing(Player p) {
        return p != null && ARM_VORTEX.contains(p.getUUID());
    }

    private static boolean canVortex(ServerPlayer p) {
        return p != null && p.isAlive() && !p.isSpectator() && !p.isPassenger()
                && Quicksilver.speedforceActive(p) && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        UUID id = p.getUUID();

        // 1. Right-Click Arm-Spin Cyclone
        boolean armOn = ARM_VORTEX.contains(id);
        if (armOn && (!canVortex(p) || !p.getMainHandItem().isEmpty())) {
            ARM_VORTEX.remove(id);
            armOn = false;
        }
        syncVortexSlow(p, armOn);
        if (armOn) tickArmVortex(p);

        // 2. Skill 2 Orbit Tornado
        boolean orbitOn = canVortex(p) && Quicksilver.orbitTornadoActive(p) && !armOn;
        if (orbitOn) {
            tickOrbitRun(p);
        } else {
            ORBITS.remove(id);
        }
    }

    private static void syncVortexSlow(ServerPlayer p, boolean slow) {
        AttributeInstance speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        boolean has = speed.getModifier(VORTEX_SLOW_UUID) != null;
        if (slow && !has) speed.addTransientModifier(VORTEX_SLOW_MOD);
        else if (!slow && has) speed.removeModifier(VORTEX_SLOW_UUID);
    }

    private static void tickArmVortex(ServerPlayer p) {
        ServerLevel lvl = p.serverLevel();
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle().normalize();
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        if (right.lengthSqr() < 1e-4) right = new Vec3(1, 0, 0);
        else right = right.normalize();
        Vec3 up = right.cross(look).normalize();

        // Spiraling silver-white vortex rings ahead of the player
        double phase = p.tickCount * 1.35;
        for (int i = 0; i < 4; i++) {
            double dist = 1.4 + i * 1.5;
            double r = 0.55 + i * 0.36;
            double a = phase + i * 1.4;
            Vec3 pt = eye.add(look.scale(dist))
                    .add(right.scale(Math.cos(a) * r))
                    .add(up.scale(Math.sin(a) * r));
            lvl.sendParticles(ParticleTypes.CLOUD, pt.x, pt.y, pt.z, 1, 0.08, 0.08, 0.08, 0.03);
            if (i % 2 == 0) {
                lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, pt.x, pt.y, pt.z, 1, 0.05, 0.05, 0.05, 0.04);
            }
        }
        if (p.tickCount % 6 == 0) {
            lvl.playSound(null, p.blockPosition(), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.32f, 1.55f);
        }

        // Knockback & launch entities/projectiles (ZERO damage) + extinguish burning entities
        AABB coneBox = new AABB(eye, eye.add(look.scale(8.5))).inflate(3.2);
        for (Entity target : lvl.getEntities(p, coneBox, ent -> ent.isAlive() && !ent.isSpectator())) {
            Vec3 to = target.getBoundingBox().getCenter().subtract(eye);
            double dist = to.length();
            if (dist < 0.2 || dist > 8.5) continue;
            Vec3 dir = to.scale(1.0 / dist);
            if (dir.dot(look) < 0.45) continue;

            if (target.isOnFire()) target.clearFire();
            double falloff = Mth.clamp(1.15 - dist / 9.0, 0.25, 1.0);
            if (target instanceof Projectile proj) {
                proj.setDeltaMovement(look.scale(1.25 * falloff).add(0.0, 0.25 * falloff, 0.0));
                proj.hurtMarked = true;
            } else if (target instanceof LivingEntity || target instanceof ItemEntity) {
                Vec3 push = look.scale(0.52 * falloff).add(0.0, 0.24 * falloff, 0.0);
                Vec3 cur = target.getDeltaMovement();
                target.setDeltaMovement(cur.x * 0.45 + push.x, Math.max(cur.y * 0.5, 0.0) + push.y, cur.z * 0.45 + push.z);
                target.hurtMarked = true;
                target.fallDistance = 0f;
            }
        }

        // Extinguish fire blocks inside wind cone
        if (p.tickCount % 2 == 0) {
            BlockPos min = BlockPos.containing(coneBox.minX, coneBox.minY, coneBox.minZ);
            BlockPos max = BlockPos.containing(coneBox.maxX, coneBox.maxY, coneBox.maxZ);
            for (BlockPos bp : BlockPos.betweenClosed(min, max)) {
                BlockState st = lvl.getBlockState(bp);
                if (!st.is(Blocks.FIRE) && !st.is(Blocks.SOUL_FIRE)) continue;
                Vec3 to = Vec3.atCenterOf(bp).subtract(eye);
                double d = to.length();
                if (d <= 8.5 && (d < 0.5 || to.scale(1.0 / d).dot(look) >= 0.40)) {
                    lvl.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                    lvl.sendParticles(ParticleTypes.SMOKE, bp.getX() + 0.5, bp.getY() + 0.3, bp.getZ() + 0.5, 3, 0.15, 0.1, 0.15, 0.02);
                    lvl.playSound(null, bp, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.35f, 1.4f);
                }
            }
        }
    }

    private static void tickOrbitRun(ServerPlayer p) {
        UUID id = p.getUUID();
        ServerLevel lvl = p.serverLevel();
        OrbitRun run = ORBITS.get(id);
        if (run == null || run.tornado.level != lvl || run.tornado.remainingTicks <= 0
                || run.tornado.center.distanceToSqr(p.position()) > 64.0) {
            Vec3 flatLook = p.getLookAngle().multiply(1.0, 0.0, 1.0);
            if (flatLook.lengthSqr() < 1e-4) flatLook = new Vec3(0, 0, 1);
            else flatLook = flatLook.normalize();
            Vec3 center = p.position().add(flatLook.scale(ORBIT_RADIUS));
            Tornado t = new Tornado(lvl, id, center, TORNADO_TICKS_PER_LOOP);
            TORNADOES.add(t);
            double startAngle = Math.atan2(p.getZ() - center.z, p.getX() - center.x);
            run = new OrbitRun(t, startAngle);
            ORBITS.put(id, run);
        }

        // Advance 1 full circle every ORBIT_LOOP_TICKS (4 ticks = 0.2s)
        run.angle += (Math.PI * 2.0) / ORBIT_LOOP_TICKS;
        run.loopTick++;
        if (run.loopTick >= ORBIT_LOOP_TICKS) {
            run.loopTick = 0;
            run.tornado.remainingTicks = Math.min(MAX_TORNADO_TICKS, run.tornado.remainingTicks + TORNADO_TICKS_PER_LOOP);
        }

        double tx = run.tornado.center.x + Math.cos(run.angle) * ORBIT_RADIUS;
        double tz = run.tornado.center.z + Math.sin(run.angle) * ORBIT_RADIUS;
        Vec3 desired = new Vec3(tx - p.getX(), 0.0, tz - p.getZ());
        Vec3 cur = p.getDeltaMovement();
        p.setSprinting(true);
        p.setDeltaMovement(desired.x * 0.88, Math.max(cur.y, 0.0), desired.z * 0.88);
        p.fallDistance = 0f;
        p.hurtMarked = true;

        lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, p.getX(), p.getY() + 0.6, p.getZ(), 4, 0.2, 0.3, 0.2, 0.08);
        lvl.sendParticles(ParticleTypes.CLOUD, p.getX(), p.getY() + 0.2, p.getZ(), 2, 0.15, 0.1, 0.15, 0.03);
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || TORNADOES.isEmpty()) return;
        Iterator<Tornado> it = TORNADOES.iterator();
        while (it.hasNext()) {
            Tornado t = it.next();
            if (--t.remainingTicks <= 0) {
                releaseBlocks(t);
                it.remove();
                continue;
            }
            tickTornado(t);
        }
    }

    private static void tickTornado(Tornado t) {
        t.age++;
        ServerLevel lvl = t.level;
        Vec3 c = t.center;

        // Funnel visual particles
        for (int layer = 0; layer < 5; layer++) {
            double h = 0.5 + layer * 1.8;
            double r = 0.65 + layer * 0.55;
            double a = t.age * 0.85 + layer * 1.3;
            double px = c.x + Math.cos(a) * r, pz = c.z + Math.sin(a) * r;
            lvl.sendParticles(ParticleTypes.CLOUD, px, c.y + h, pz, 2, 0.18, 0.15, 0.18, 0.04);
            if (layer % 2 == 0) {
                lvl.sendParticles(ParticleTypes.ELECTRIC_SPARK, px, c.y + h, pz, 1, 0.1, 0.1, 0.1, 0.05);
            }
        }
        if (t.age % 8 == 0) {
            lvl.playSound(null, BlockPos.containing(c), SoundEvents.ELYTRA_FLYING, SoundSource.PLAYERS, 0.55f, 0.9f);
        }

        // Pull and swirl nearby entities upward
        AABB box = new AABB(c.x - 6.5, c.y - 1.5, c.z - 6.5, c.x + 6.5, c.y + 9.5, c.z + 6.5);
        List<LivingEntity> victims = new ArrayList<>();
        for (Entity ent : lvl.getEntities((Entity) null, box, ent -> ent.isAlive() && !ent.isSpectator()
                && !ent.getUUID().equals(t.ownerId) && !(ent instanceof FallingBlockEntity))) {
            Vec3 rel = ent.position().subtract(c);
            double horiz = Math.hypot(rel.x, rel.z);
            if (horiz > 6.5) continue;
            if (ent instanceof LivingEntity le) victims.add(le);
            if (ent instanceof LivingEntity || ent instanceof ItemEntity) {
                double rx = horiz > 1e-4 ? rel.x / horiz : 1.0;
                double rz = horiz > 1e-4 ? rel.z / horiz : 0.0;
                double pull = Mth.clamp((horiz - 1.4) * 0.14, -0.15, 0.35);
                double vx = -rx * pull - rz * 0.42;
                double vz = -rz * pull + rx * 0.42;
                double vy = rel.y < 6.5 ? 0.18 : -0.05;
                ent.setDeltaMovement(vx, vy, vz);
                ent.hurtMarked = true;
            }
        }

        // Periodically lift safe surface blocks into the tornado funnel
        if (t.age % 5 == 0 && t.blocks.size() < MAX_ORBIT_BLOCKS
                && lvl.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            tryLiftBlock(t);
        }

        // Orbit lifted blocks & deal impact damage when colliding with entities
        ServerPlayer owner = lvl.getServer().getPlayerList().getPlayer(t.ownerId);
        Iterator<OrbitBlock> bit = t.blocks.iterator();
        while (bit.hasNext()) {
            OrbitBlock ob = bit.next();
            if (!ob.entity.isAlive()) { bit.remove(); continue; }
            ob.angle += 0.58;
            ob.height = Mth.clamp(ob.height + 0.08, 1.0, 6.8);
            ob.radius = 1.1 + ob.height * 0.30;
            double nx = c.x + Math.cos(ob.angle) * ob.radius;
            double ny = c.y + ob.height;
            double nz = c.z + Math.sin(ob.angle) * ob.radius;
            ob.entity.time = 1; // keep alive in-flight
            ob.entity.setDeltaMovement((nx - ob.entity.getX()) * 0.75, (ny - ob.entity.getY()) * 0.65, (nz - ob.entity.getZ()) * 0.75);
            ob.entity.hurtMarked = true;

            AABB hitBox = ob.entity.getBoundingBox().inflate(0.55);
            boolean hit = false;
            for (LivingEntity victim : victims) {
                if (!victim.isAlive() || !hitBox.intersects(victim.getBoundingBox())) continue;
                var src = owner != null ? lvl.damageSources().playerAttack(owner) : lvl.damageSources().fallingBlock(ob.entity);
                victim.hurt(src, BLOCK_HIT_DAMAGE);
                lvl.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ob.state),
                        victim.getX(), victim.getY() + victim.getBbHeight() * 0.5, victim.getZ(), 10, 0.25, 0.25, 0.25, 0.12);
                lvl.playSound(null, victim.blockPosition(), ob.state.getSoundType().getBreakSound(), SoundSource.BLOCKS, 0.75f, 1.0f);
                ob.entity.discard();
                bit.remove();
                hit = true;
                break;
            }
            if (hit) continue;
        }
    }

    private static void tryLiftBlock(Tornado t) {
        ServerLevel lvl = t.level;
        var rng = lvl.getRandom();
        for (int tries = 0; tries < 6; tries++) {
            double a = rng.nextDouble() * Math.PI * 2.0;
            double r = 1.5 + rng.nextDouble() * 3.5;
            BlockPos bp = BlockPos.containing(t.center.x + Math.cos(a) * r, t.center.y - 0.5, t.center.z + Math.sin(a) * r);
            // Find topmost solid block near ground height
            if (lvl.isEmptyBlock(bp)) bp = bp.below();
            BlockState st = lvl.getBlockState(bp);
            if (st.isAir() || !lvl.isEmptyBlock(bp.above()) || st.hasBlockEntity() || !st.getFluidState().isEmpty()) continue;
            float hard = st.getDestroySpeed(lvl, bp);
            if (hard < 0f || hard > 2.5f) continue;

            FallingBlockEntity fbe = FallingBlockEntity.fall(lvl, bp, st);
            fbe.dropItem = false;
            fbe.time = 1;
            t.blocks.add(new OrbitBlock(fbe, st, a, 1.1, r));
            return;
        }
    }

    private static void releaseBlocks(Tornado t) {
        for (OrbitBlock ob : t.blocks) {
            if (!ob.entity.isAlive()) continue;
            ob.entity.dropItem = true;
            Vec3 out = ob.entity.position().subtract(t.center).multiply(1, 0, 1);
            if (out.lengthSqr() > 1e-4) out = out.normalize();
            ob.entity.setDeltaMovement(out.x * 0.45, 0.25, out.z * 0.45);
            ob.entity.hurtMarked = true;
        }
        t.blocks.clear();
    }

    private static void clear(UUID id) { ARM_VORTEX.remove(id); ORBITS.remove(id); }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity().getUUID()); }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone e) { clear(e.getOriginal().getUUID()); }
}
