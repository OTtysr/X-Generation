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
import net.minecraft.sounds.SoundEvent;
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
 * Quicksilver wind abilities with custom smooth OGG audio and rich 3D spiral VFX:
 * 1. Right-Click Arm-Spin Cyclone: zero damage, knocks back / launches foes & projectiles, extinguishes fire,
 *    and fixes player movement to a slower speed independent of gear.
 * 2. Skill 2 Orbit Tornado: wide 5.2-block sprint circle (~0.2s = 4t per loop -> +0.5s = +10t duration);
 *    12-block tornado lifts entities and surface blocks, and orbiting blocks deal collision damage to entities.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class QuicksilverVortex {
    public static final int ORBIT_LOOP_TICKS = 4;        // ~0.2s per full circle
    public static final int TORNADO_TICKS_PER_LOOP = 10; // +0.5s tornado duration per circle
    public static final int MAX_TORNADO_TICKS = 160;     // 8.0s cap
    public static final double ORBIT_RADIUS = 5.2;
    public static final double TORNADO_PULL_RADIUS = 12.0;
    public static final double ARM_VORTEX_RANGE = 14.5;  // Flash-style long twin hand funnels
    public static final float BLOCK_HIT_DAMAGE = 4.5f;

    /** Gear-scaled tornado size multiplier (Gear 1: 0.75x .. Gear 6: 2.05x towering ~30-block tornado). */
    public static float tornadoScaleForGear(int gearTier) {
        return switch (Mth.clamp(gearTier, 1, 6)) {
            case 1 -> 0.75f;
            case 2 -> 0.95f;
            case 3 -> 1.15f;
            case 4 -> 1.40f;
            case 5 -> 1.70f;
            default -> 2.05f;
        };
    }

    public static double orbitRadiusForGear(int gearTier) {
        return 3.8 + 0.65 * Mth.clamp(gearTier, 1, 6);
    }

    private static final class Sfx {
        static final SoundEvent ARM_VORTEX = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.arm_vortex"));
        static final SoundEvent TORNADO_LOOP = SoundEvent.createVariableRangeEvent(XGeneration.id("quicksilver.tornado_loop"));
    }
    private static final UUID VORTEX_SLOW_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7709");
    private static final AttributeModifier VORTEX_SLOW_MOD = new AttributeModifier(
            VORTEX_SLOW_UUID, "quicksilver.arm_vortex_slow", -0.35D, AttributeModifier.Operation.MULTIPLY_TOTAL);

    private static final Set<UUID> ARM_VORTEX = ConcurrentHashMap.newKeySet();
    private static final Map<UUID, OrbitRun> ORBITS = new HashMap<>();
    private static final List<Tornado> TORNADOES = new ArrayList<>();
    private static int nextTornadoId = 1;

    private static final class OrbitRun {
        final Tornado tornado;
        double angle;
        int loopTick;
        OrbitRun(Tornado tornado, double angle) { this.tornado = tornado; this.angle = angle; }
    }

    private static final class Tornado {
        final int id;
        final ServerLevel level;
        final UUID ownerId;
        final Vec3 center;
        int remainingTicks;
        float scale;
        int age;
        final List<OrbitBlock> blocks = new ArrayList<>();

        Tornado(ServerLevel level, UUID ownerId, Vec3 center, int initialTicks, float scale) {
            this.id = nextTornadoId++;
            this.level = level;
            this.ownerId = ownerId;
            this.center = center;
            this.remainingTicks = initialTicks;
            this.scale = scale;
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

        boolean armOn = ARM_VORTEX.contains(id);
        if (armOn && (!canVortex(p) || !p.getMainHandItem().isEmpty())) {
            ARM_VORTEX.remove(id);
            armOn = false;
        }
        syncVortexSlow(p, armOn);
        if (armOn) tickArmVortex(p);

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
        Vec3 eye = p.getEyePosition().add(0.0, -0.25, 0.0);
        Vec3 look = p.getLookAngle().normalize();

        // Visual cone is rendered cleanly via Photon BeamEmitter in QuicksilverPhotonVfx (no snowball cloud spam)
        if (p.tickCount % 10 == 0) {
            lvl.playSound(null, p.blockPosition(), Sfx.ARM_VORTEX, SoundSource.PLAYERS, 0.48f, 1.0f);
        }

        // Knockback & launch entities/projectiles along Flash-style long 14.5-block twin funnels (ZERO damage)
        AABB coneBox = new AABB(eye, eye.add(look.scale(ARM_VORTEX_RANGE))).inflate(3.6);
        for (Entity target : lvl.getEntities(p, coneBox, ent -> ent.isAlive() && !ent.isSpectator())) {
            Vec3 to = target.getBoundingBox().getCenter().subtract(eye);
            double dist = to.length();
            if (dist < 0.2 || dist > ARM_VORTEX_RANGE) continue;
            Vec3 dir = to.scale(1.0 / dist);
            if (dir.dot(look) < 0.48) continue;

            if (target.isOnFire()) target.clearFire();
            double falloff = Mth.clamp(1.18 - dist / (ARM_VORTEX_RANGE + 1.0), 0.25, 1.0);
            if (target instanceof Projectile proj) {
                proj.setDeltaMovement(look.scale(1.35 * falloff).add(0.0, 0.28 * falloff, 0.0));
                proj.hurtMarked = true;
            } else if (target instanceof LivingEntity || target instanceof ItemEntity) {
                Vec3 push = look.scale(0.60 * falloff).add(0.0, 0.28 * falloff, 0.0);
                Vec3 cur = target.getDeltaMovement();
                target.setDeltaMovement(cur.x * 0.45 + push.x, Math.max(cur.y * 0.5, 0.0) + push.y, cur.z * 0.45 + push.z);
                target.hurtMarked = true;
                target.fallDistance = 0f;
            }
        }

        // Extinguish fire blocks inside twin wind funnels
        if (p.tickCount % 2 == 0) {
            BlockPos min = BlockPos.containing(coneBox.minX, coneBox.minY, coneBox.minZ);
            BlockPos max = BlockPos.containing(coneBox.maxX, coneBox.maxY, coneBox.maxZ);
            for (BlockPos bp : BlockPos.betweenClosed(min, max)) {
                BlockState st = lvl.getBlockState(bp);
                if (!st.is(Blocks.FIRE) && !st.is(Blocks.SOUL_FIRE)) continue;
                Vec3 to = Vec3.atCenterOf(bp).subtract(eye);
                double d = to.length();
                if (d <= ARM_VORTEX_RANGE && (d < 0.5 || to.scale(1.0 / d).dot(look) >= 0.44)) {
                    lvl.setBlockAndUpdate(bp, Blocks.AIR.defaultBlockState());
                    lvl.sendParticles(ParticleTypes.SMOKE, bp.getX() + 0.5, bp.getY() + 0.3, bp.getZ() + 0.5, 3, 0.15, 0.1, 0.15, 0.02);
                    lvl.playSound(null, bp, SoundEvents.FIRE_EXTINGUISH, SoundSource.BLOCKS, 0.30f, 1.35f);
                }
            }
        }
    }

    private static void tickOrbitRun(ServerPlayer p) {
        UUID id = p.getUUID();
        ServerLevel lvl = p.serverLevel();
        int tier = Quicksilver.gear(p).tier;
        float scale = tornadoScaleForGear(tier);
        double orbitR = orbitRadiusForGear(tier);
        OrbitRun run = ORBITS.get(id);
        if (run == null || run.tornado.level != lvl || run.tornado.remainingTicks <= 0
                || run.tornado.center.distanceToSqr(p.position()) > Math.max(144.0, (orbitR * 2.5) * (orbitR * 2.5))) {
            Vec3 flatLook = p.getLookAngle().multiply(1.0, 0.0, 1.0);
            if (flatLook.lengthSqr() < 1e-4) flatLook = new Vec3(0, 0, 1);
            else flatLook = flatLook.normalize();
            Vec3 center = p.position().add(flatLook.scale(orbitR));
            Tornado t = new Tornado(lvl, id, center, TORNADO_TICKS_PER_LOOP, scale);
            TORNADOES.add(t);
            double startAngle = Math.atan2(p.getZ() - center.z, p.getX() - center.x);
            run = new OrbitRun(t, startAngle);
            ORBITS.put(id, run);
        } else {
            // Allow scaling up live if the player shifts to a higher gear while orbiting
            run.tornado.scale = Math.max(run.tornado.scale, scale);
        }

        // Advance 1 full circle every ORBIT_LOOP_TICKS (4 ticks = 0.2s); client drives smooth LocalPlayer orbit
        run.angle += (Math.PI * 2.0) / ORBIT_LOOP_TICKS;
        run.loopTick++;
        if (run.loopTick >= ORBIT_LOOP_TICKS) {
            run.loopTick = 0;
            run.tornado.remainingTicks = Math.min(MAX_TORNADO_TICKS, run.tornado.remainingTicks + TORNADO_TICKS_PER_LOOP);
        }
        p.fallDistance = 0f;
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || TORNADOES.isEmpty()) return;
        Iterator<Tornado> it = TORNADOES.iterator();
        while (it.hasNext()) {
            Tornado t = it.next();
            if (--t.remainingTicks <= 0) {
                QuicksilverNet.broadcastTornado(t.level, t.id, t.center, 0, t.scale);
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
        float sc = t.scale;

        if (t.age == 1 || t.age % 4 == 0) {
            QuicksilverNet.broadcastTornado(lvl, t.id, c, t.remainingTicks, sc);
        }
        if (t.age % 18 == 1) {
            lvl.playSound(null, BlockPos.containing(c), Sfx.TORNADO_LOOP, SoundSource.PLAYERS,
                    Mth.clamp(0.48f + 0.16f * sc, 0.45f, 0.85f), Mth.clamp(1.12f - 0.14f * sc, 0.72f, 1.15f));
        }

        // Pull and swirl nearby entities upward (radius & height scale dynamically with gear!)
        double pullR = TORNADO_PULL_RADIUS * sc;
        double pullH = 14.5 * sc;
        AABB box = new AABB(c.x - pullR, c.y - 2.0, c.z - pullR, c.x + pullR, c.y + pullH, c.z + pullR);
        List<LivingEntity> victims = new ArrayList<>();
        for (Entity ent : lvl.getEntities((Entity) null, box, ent -> ent.isAlive() && !ent.isSpectator()
                && !ent.getUUID().equals(t.ownerId) && !(ent instanceof FallingBlockEntity))) {
            Vec3 rel = ent.position().subtract(c);
            double horiz = Math.hypot(rel.x, rel.z);
            if (horiz > pullR) continue;
            if (ent instanceof LivingEntity le) victims.add(le);
            if (ent instanceof LivingEntity || ent instanceof ItemEntity) {
                double rx = horiz > 1e-4 ? rel.x / horiz : 1.0;
                double rz = horiz > 1e-4 ? rel.z / horiz : 0.0;
                double strength = Mth.clamp(1.15 - horiz / (pullR + 1.5), 0.25, 1.0);
                double pull = Mth.clamp((horiz - 1.6 * sc) * 0.16, -0.15, 0.50) * strength;
                double vx = -rx * pull - rz * (0.50 * Math.min(1.45, sc) * strength);
                double vz = -rz * pull + rx * (0.50 * Math.min(1.45, sc) * strength);
                double vy = rel.y < (10.5 * sc) ? 0.22 * strength : -0.05;
                ent.setDeltaMovement(vx, vy, vz);
                ent.hurtMarked = true;
            }
        }

        // Lift safe surface blocks across gear-scaled footprint
        int maxBlocks = Mth.clamp(Math.round(8 * sc), 5, 16);
        if (t.age % 4 == 0 && t.blocks.size() < maxBlocks
                && lvl.getGameRules().getBoolean(GameRules.RULE_MOBGRIEFING)) {
            tryLiftBlock(t);
        }

        ServerPlayer owner = lvl.getServer().getPlayerList().getPlayer(t.ownerId);
        Iterator<OrbitBlock> bit = t.blocks.iterator();
        while (bit.hasNext()) {
            OrbitBlock ob = bit.next();
            if (!ob.entity.isAlive()) { bit.remove(); continue; }
            ob.angle += 0.54;
            ob.height = Mth.clamp(ob.height + 0.10 * sc, 1.1, 11.5 * sc);
            ob.radius = (1.3 + ob.height * 0.30) * Mth.clamp(sc * 0.85, 0.75, 1.65);
            double nx = c.x + Math.cos(ob.angle) * ob.radius;
            double ny = c.y + ob.height;
            double nz = c.z + Math.sin(ob.angle) * ob.radius;
            ob.entity.time = 1;
            ob.entity.setDeltaMovement((nx - ob.entity.getX()) * 0.78, (ny - ob.entity.getY()) * 0.65, (nz - ob.entity.getZ()) * 0.78);
            ob.entity.hurtMarked = true;

            AABB hitBox = ob.entity.getBoundingBox().inflate(0.65);
            for (LivingEntity victim : victims) {
                if (!victim.isAlive() || !hitBox.intersects(victim.getBoundingBox())) continue;
                var src = owner != null ? lvl.damageSources().playerAttack(owner) : lvl.damageSources().fallingBlock(ob.entity);
                victim.hurt(src, BLOCK_HIT_DAMAGE);
                lvl.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, ob.state),
                        victim.getX(), victim.getY() + victim.getBbHeight() * 0.5, victim.getZ(), 10, 0.25, 0.25, 0.25, 0.12);
                lvl.playSound(null, victim.blockPosition(), ob.state.getSoundType().getBreakSound(), SoundSource.BLOCKS, 0.70f, 1.0f);
                ob.entity.discard();
                bit.remove();
                break;
            }
        }
    }

    private static void tryLiftBlock(Tornado t) {
        ServerLevel lvl = t.level;
        var rng = lvl.getRandom();
        double maxR = 6.5 * t.scale;
        for (int tries = 0; tries < 8; tries++) {
            double a = rng.nextDouble() * Math.PI * 2.0;
            double r = 1.4 + rng.nextDouble() * maxR;
            BlockPos bp = BlockPos.containing(t.center.x + Math.cos(a) * r, t.center.y - 0.5, t.center.z + Math.sin(a) * r);
            if (lvl.isEmptyBlock(bp)) bp = bp.below();
            BlockState st = lvl.getBlockState(bp);
            if (st.isAir() || !lvl.isEmptyBlock(bp.above()) || st.hasBlockEntity() || !st.getFluidState().isEmpty()) continue;
            float hard = st.getDestroySpeed(lvl, bp);
            if (hard < 0f || hard > 2.5f) continue;

            FallingBlockEntity fbe = FallingBlockEntity.fall(lvl, bp, st);
            fbe.dropItem = false;
            fbe.time = 1;
            t.blocks.add(new OrbitBlock(fbe, st, a, 1.2, r));
            return;
        }
    }

    private static void releaseBlocks(Tornado t) {
        for (OrbitBlock ob : t.blocks) {
            if (!ob.entity.isAlive()) continue;
            ob.entity.dropItem = true;
            Vec3 out = ob.entity.position().subtract(t.center).multiply(1, 0, 1);
            if (out.lengthSqr() > 1e-4) out = out.normalize();
            ob.entity.setDeltaMovement(out.x * 0.55, 0.30, out.z * 0.55);
            ob.entity.hurtMarked = true;
        }
        t.blocks.clear();
    }

    private static void clear(UUID id) { ARM_VORTEX.remove(id); ORBITS.remove(id); }
    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clear(e.getEntity().getUUID()); }
    @SubscribeEvent public static void onClone(PlayerEvent.Clone e) { clear(e.getOriginal().getUUID()); }
}
