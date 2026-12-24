package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.DragonFireball;
import net.minecraft.world.entity.projectile.Fireball;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * 掌中黑日 / 元气弹 (Mini-Sun / Solar Spirit Bomb).
 * Raise both straight arms to condense light & energy into a black-core golden-corona sun,
 * then hurl it forward where it linearly dims nearby lights, pulls foes/fireballs,
 * and can be punched (Haymaker spike) or shot (dual-hand plasma beams) into a Super-Nova!
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarMiniSun {
    private SolarMiniSun() {}

    private static final AtomicInteger NEXT_ID = new AtomicInteger(1);

    private static final int MIN_ENERGY = 16;
    private static final int CHARGE_FULL_TICKS = 50;   // 2.5s to full charge
    private static final int AUTO_LAUNCH_TICKS = 96;   // 4.8s max hold before auto-throw
    private static final int THROW_ANIM_TICKS = 9;
    private static final int COOLDOWN_TICKS = 44;      // 2.2s
    private static final int FLIGHT_MAX_TICKS = 110;   // 5.5s
    private static final double CHARGE_DRAIN_RADIUS = 8.0;
    private static final double FLIGHT_DRAIN_RADIUS = 5.5;

    private static final class ChargeState {
        int id;
        int ticks;
        float extraPower;
        float extraSize;
        boolean prevHeld;
        int cooldown;
        long lastSoundTick = -100;
        long lastScanTick = -100;
    }

    private static final class Orb {
        final int id;
        final UUID ownerId;
        final ServerLevel level;
        final float charge;
        final float ownerPowerMul;
        Vec3 pos;
        Vec3 prevPos;
        Vec3 vel;
        float extraPower;
        float extraSize;
        float fedCharge;
        boolean spiked;
        int age;
        int maxLife;
        long lastScanTick = -100;
        long lastBurnTick = -100;

        Orb(int id, UUID ownerId, ServerLevel level, Vec3 pos, Vec3 vel,
            float charge, float extraPower, float extraSize, float ownerPowerMul) {
            this.id = id;
            this.ownerId = ownerId;
            this.level = level;
            this.pos = pos;
            this.prevPos = pos;
            this.vel = vel;
            this.charge = charge;
            this.extraPower = extraPower;
            this.extraSize = extraSize;
            this.ownerPowerMul = ownerPowerMul;
            this.maxLife = FLIGHT_MAX_TICKS;
        }

        float radius() {
            return Mth.clamp(Mth.lerp(charge, 0.36f, 1.02f) + extraSize, 0.34f, 1.68f);
        }

        float intensity() {
            return Mth.clamp(charge + extraPower * 0.55f + fedCharge * 1.15f + (spiked ? 0.35f : 0f), 0f, 2.2f);
        }
    }

    private static final Map<ServerPlayer, ChargeState> CHARGING = SunspotLifeState.newMap();
    private static final List<Orb> ORBS = new ArrayList<>();

    static boolean charging(ServerPlayer p) {
        ChargeState s = CHARGING.get(p);
        return s != null && s.id > 0;
    }

    private static Vec3 overheadPos(ServerPlayer p, float radius) {
        return p.position().add(0, p.getBbHeight() + 0.55 + radius * 1.08, 0);
    }

    private static void syncOrb(ServerLevel level, int id, int ownerId, boolean alive, boolean isCharging,
                                Vec3 pos, Vec3 vel, float radius, float charge, float intensity) {
        SolarFire.syncMiniSun(level, id, ownerId, alive, isCharging, pos, vel, radius, charge, intensity);
    }

    private static int absorbAreaLights(ServerPlayer p, ServerLevel level, Vec3 center,
                                        double radius, int maxBlocks, long now, List<Vec3> drainOut) {
        BlockPos origin = BlockPos.containing(center);
        int r = (int) Math.ceil(radius);
        double rSqr = radius * radius;
        int dimmed = 0;
        boolean orbTick = (now % 4 == 0);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dy = -Math.min(5, r); dy <= Math.min(5, r); dy++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dx = -r; dx <= r; dx++) {
                    if (dimmed >= maxBlocks) return dimmed;
                    double dSqr = dx * dx + dy * dy + dz * dz;
                    if (dSqr > rSqr) continue;
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (!level.hasChunkAt(cursor)) continue;
                    BlockState st = level.getBlockState(cursor);
                    if (st.isAir()) continue;
                    if (SunspotDimming.drainStep(p, level, cursor, st, 2, Math.sqrt(dSqr), now)) {
                        dimmed++;
                        if (orbTick && drainOut != null && drainOut.size() < 8) {
                            drainOut.add(Vec3.atCenterOf(cursor));
                        }
                    }
                }
            }
        }
        return dimmed;
    }

    private static int swallowFireProjectiles(ServerLevel level, ServerPlayer owner, Vec3 center,
                                              double radius, List<Vec3> drainOut) {
        int swallowed = 0;
        AABB box = new AABB(center, center).inflate(radius);
        for (var proj : level.getEntitiesOfClass(AbstractHurtingProjectile.class, box, e ->
                e.isAlive() && e.getOwner() != owner
                        && (e instanceof Fireball || e instanceof DragonFireball || e instanceof WitherSkull))) {
            if (proj.position().distanceToSqr(center) > radius * radius) continue;
            if (drainOut != null && drainOut.size() < 8) drainOut.add(proj.position());
            proj.discard();
            swallowed++;
        }
        for (var arrow : level.getEntitiesOfClass(AbstractArrow.class, box, e ->
                e.isAlive() && e.isOnFire() && e.getOwner() != owner && !e.onGround())) {
            if (arrow.position().distanceToSqr(center) > radius * radius) continue;
            arrow.clearFire();
            if (drainOut != null && drainOut.size() < 8) drainOut.add(arrow.position());
            swallowed++;
        }
        return swallowed;
    }

    private static void launch(ServerPlayer p, ChargeState s) {
        ServerLevel level = p.serverLevel();
        int id = s.id;
        float charge = Mth.clamp((float) s.ticks / CHARGE_FULL_TICKS, 0.14f, 1.0f);
        float radius = Mth.clamp(Mth.lerp(charge, 0.36f, 1.02f) + s.extraSize, 0.34f, 1.68f);
        Vec3 start = overheadPos(p, radius);
        Vec3 look = p.getLookAngle().normalize();
        double speed = Mth.lerp(charge, 0.86, 0.48);
        Vec3 vel = look.scale(speed);
        float powerMul = SolarAbsorption.power(p);

        Orb orb = new Orb(id, p.getUUID(), level, start, vel, charge, s.extraPower, s.extraSize, powerMul);
        ORBS.add(orb);

        s.id = 0;
        s.ticks = 0;
        s.extraPower = 0;
        s.extraSize = 0;
        s.cooldown = COOLDOWN_TICKS;

        SolarCombat.syncActionExternal(p, SolarCombat.ACTION_MINISUN_THROW, THROW_ANIM_TICKS, Math.round(charge * 100));
        syncOrb(level, orb.id, p.getId(), true, false, orb.pos, orb.vel, orb.radius(), orb.charge, orb.intensity());
        level.playSound(null, p.blockPosition(), SoundEvents.FIRECHARGE_USE, SoundSource.PLAYERS, 1.15f, 0.58f);
        level.playSound(null, p.blockPosition(), SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.55f, 1.35f - 0.45f * charge);
    }

    /** Called from SolarCombat.executeHaymaker — punch your own flying Mini-Sun to spike it straight into foes! */
    static boolean tryPunchSpike(ServerPlayer p) {
        Vec3 eye = p.getEyePosition();
        Vec3 look = p.getLookAngle().normalize();
        Orb best = null;
        double bestDist = Double.MAX_VALUE;
        for (Orb o : ORBS) {
            if (o.level != p.serverLevel() || !o.ownerId.equals(p.getUUID())) continue;
            Vec3 to = o.pos.subtract(eye);
            double dist = to.length();
            double reach = 4.6 + o.radius();
            if (dist > reach) continue;
            double dot = dist < 0.05 ? 1.0 : to.scale(1.0 / dist).dot(look);
            if (dot < 0.42) continue;
            if (dist < bestDist) {
                bestDist = dist;
                best = o;
            }
        }
        if (best == null) return false;
        best.vel = look.scale(1.42);
        best.spiked = true;
        best.extraPower = Math.min(1.35f, best.extraPower + 0.45f);
        best.extraSize = Math.min(0.62f, best.extraSize + 0.16f);
        best.maxLife = Math.max(best.maxLife, best.age + 60);
        syncOrb(best.level, best.id, p.getId(), true, false, best.pos, best.vel, best.radius(), best.charge, best.intensity());
        SolarFire.syncCombatFx(p, SolarCombat.FX_PUNCH, best.pos, look, 1.35f);
        best.level.playSound(null, BlockPos.containing(best.pos), SoundEvents.ANVIL_LAND,
                SoundSource.PLAYERS, 0.7f, 0.65f);
        best.level.playSound(null, BlockPos.containing(best.pos), SoundEvents.GENERIC_EXPLODE,
                SoundSource.PLAYERS, 0.75f, 1.2f);
        return true;
    }

    /** Called from SolarFire.fire — shoot a flying Mini-Sun with plasma beams to supercharge & detonate mid-air! */
    static void tryBeamCharge(ServerPlayer p, Vec3 start, Vec3 dir, double reach) {
        if (ORBS.isEmpty()) return;
        ServerLevel level = p.serverLevel();
        Vec3 end = start.add(dir.scale(reach));
        List<Orb> toDetonate = null;
        for (Orb o : ORBS) {
            if (o.level != level || !o.ownerId.equals(p.getUUID())) continue;
            double hitR = o.radius() + 0.72;
            Vec3 toOrb = o.pos.subtract(start);
            double proj = Mth.clamp(toOrb.dot(dir), 0.0, reach);
            Vec3 closest = start.add(dir.scale(proj));
            if (closest.distanceToSqr(o.pos) > hitR * hitR) continue;
            // Ensure no wall blocks the beam before hitting the Mini-Sun.
            BlockHitResult wall = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            if (wall.getType() == HitResult.Type.BLOCK && wall.getLocation().distanceToSqr(start) < proj * proj) continue;

            o.fedCharge += 0.11f;
            o.extraPower = Math.min(1.45f, o.extraPower + 0.10f);
            o.extraSize = Math.min(0.65f, o.extraSize + 0.045f);
            o.pos = o.pos.add(dir.scale(0.04)); // subtle kickback while pumping energy in
            level.playSound(null, BlockPos.containing(o.pos), SoundEvents.BEACON_AMBIENT,
                    SoundSource.PLAYERS, 0.45f, 1.25f + o.fedCharge);
            if (o.fedCharge >= 0.55f) {
                if (toDetonate == null) toDetonate = new ArrayList<>();
                toDetonate.add(o);
            } else {
                syncOrb(level, o.id, p.getId(), true, false, o.pos, o.vel, o.radius(), o.charge, o.intensity());
            }
        }
        if (toDetonate != null) {
            for (Orb o : toDetonate) {
                if (ORBS.remove(o)) detonate(o, p, true);
            }
        }
    }

    private static void detonate(Orb o, ServerPlayer owner, boolean superNova) {
        ServerLevel level = o.level;
        syncOrb(level, o.id, owner != null ? owner.getId() : -1, false, false, o.pos, Vec3.ZERO, 0f, 0f, 0f);

        float superMul = superNova ? 1.45f : (o.spiked ? 1.25f : 1.0f);
        float blastRadius = Mth.clamp((4.2f + o.charge * 4.6f + o.extraPower * 2.5f) * superMul, 4.2f, 13.0f);
        float baseDmg = Mth.clamp((10.0f + o.charge * 22.0f + o.extraPower * 14.0f) * superMul * (1f + o.ownerPowerMul), 10f, 75f);

        DamageSource src = owner != null ? SolarFire.damageSource(owner) : level.damageSources().magic();
        AABB area = new AABB(o.pos, o.pos).inflate(blastRadius);
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area,
                e -> owner != null ? SolarAim.eligible(owner, e) : e.isAlive())) {
            double dist = target.getBoundingBox().getCenter().distanceTo(o.pos);
            if (dist > blastRadius) continue;
            float falloff = 1f - 0.62f * (float) (dist / blastRadius);
            target.hurt(src, baseDmg * falloff);
            target.setSecondsOnFire(superNova ? 5 : 4);
            Vec3 away = target.getBoundingBox().getCenter().subtract(o.pos);
            double len = Math.max(0.05, away.length());
            double kb = (0.85 + 0.95 * falloff) * superMul;
            target.setDeltaMovement(away.x / len * kb, Math.max(0.32, away.y / len * kb + 0.35), away.z / len * kb);
            target.hurtMarked = true;
        }

        SolarFire.syncMiniSunBurst(level, o.pos, blastRadius, superNova);
        level.sendParticles(ParticleTypes.EXPLOSION_EMITTER, o.pos.x, o.pos.y, o.pos.z, superNova ? 2 : 1, 0.3, 0.3, 0.3, 0);
        level.sendParticles(ParticleTypes.FLAME, o.pos.x, o.pos.y, o.pos.z, superNova ? 85 : 50,
                blastRadius * 0.25, blastRadius * 0.25, blastRadius * 0.25, 0.22);
        BlockPos bp = BlockPos.containing(o.pos);
        level.playSound(null, bp, SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, superNova ? 2.2f : 1.7f, superNova ? 0.58f : 0.72f);
        level.playSound(null, bp, SoundEvents.ANVIL_LAND, SoundSource.PLAYERS, 0.6f, 0.45f);
        level.playSound(null, bp, SoundEvents.BEACON_DEACTIVATE, SoundSource.PLAYERS, 0.9f, 0.65f);
    }

    @SubscribeEvent
    public static void playerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        // Level loss cancels through the idle cleanup below; it is not a key release that launches the sun.
        boolean powered = SolarFlight.powered(p) && SolarFire.mastered(p);
        boolean held = powered && SolarFire.holdingMiniSun(p);
        ChargeState s = CHARGING.get(p);

        if (s == null && !held) return;
        if (s == null) {
            s = new ChargeState();
            CHARGING.put(p, s);
        }

        if (!p.isAlive() || p.isSpectator() || !powered) {
            if (s.id > 0) {
                syncOrb(level, s.id, p.getId(), false, true, p.position(), Vec3.ZERO, 0f, 0f, 0f);
                s.id = 0;
                SolarCombat.syncActionExternal(p, SolarCombat.ACTION_NONE, 0, 0);
            }
            s.ticks = 0;
            s.extraPower = 0;
            s.extraSize = 0;
            s.prevHeld = held;
            return;
        }

        if (s.cooldown > 0) s.cooldown--;
        boolean edge = held && !s.prevHeld;
        boolean released = !held && s.prevHeld;
        s.prevHeld = held;

        if (edge && s.id == 0 && s.cooldown <= 0 && !SolarAbsorption.absorbing(p) && !SolarCombat.busy(p)
                && SolarFire.availableHands(p) != 0 && SolarFire.energy(p) >= MIN_ENERGY) {
            s.id = NEXT_ID.getAndIncrement();
            s.ticks = 0;
            s.extraPower = 0;
            s.extraSize = 0;
            s.lastSoundTick = now;
            s.lastScanTick = now - 2;
            SolarFire.spendEnergy(p, MIN_ENERGY);
            SolarCombat.syncActionExternal(p, SolarCombat.ACTION_MINISUN_CHARGE, AUTO_LAUNCH_TICKS, 0);
            level.playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.55f, 0.65f);
        }

        if (s.id > 0) {
            s.ticks++;
            // Overdrive makes charging free & fuels an even fiercer sun!
            if (s.ticks % 2 == 0 && s.ticks <= CHARGE_FULL_TICKS && SolarAbsorption.power(p) <= 0.01f) {
                if (SolarFire.energy(p) > 0) SolarFire.spendEnergy(p, 1);
            }
            // Linearly drink light from nearby vanilla & modded light blocks into the rising Mini-Sun!
            if (now - s.lastScanTick >= 2) {
                s.lastScanTick = now;
                List<Vec3> drainPoints = new ArrayList<>();
                Vec3 center = overheadPos(p, Mth.lerp(Mth.clamp((float) s.ticks / CHARGE_FULL_TICKS, 0f, 1f), 0.36f, 1.02f) + s.extraSize);
                int dimmed = absorbAreaLights(p, level, center, CHARGE_DRAIN_RADIUS, 10, now, drainPoints);
                int swallowed = swallowFireProjectiles(level, p, center, 6.0, drainPoints);
                if (dimmed > 0 || swallowed > 0) {
                    s.extraPower = Math.min(0.85f, s.extraPower + dimmed * 0.012f + swallowed * 0.14f);
                    s.extraSize = Math.min(0.38f, s.extraSize + dimmed * 0.005f + swallowed * 0.06f);
                    if (!drainPoints.isEmpty()) SolarFire.syncDrainFx(p, drainPoints);
                }
            }
            if (now - s.lastSoundTick >= 16) {
                s.lastSoundTick = now;
                float pitch = 0.65f + 0.75f * Mth.clamp((float) s.ticks / CHARGE_FULL_TICKS, 0f, 1f);
                level.playSound(null, p.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.42f, pitch);
            }

            float charge = Mth.clamp((float) s.ticks / CHARGE_FULL_TICKS, 0f, 1f);
            float radius = Mth.clamp(Mth.lerp(charge, 0.36f, 1.02f) + s.extraSize, 0.34f, 1.68f);
            float intensity = Mth.clamp(charge + s.extraPower * 0.55f, 0f, 1.9f);
            syncOrb(level, s.id, p.getId(), true, true, overheadPos(p, radius), Vec3.ZERO, radius, charge, intensity);

            if (released || s.ticks >= AUTO_LAUNCH_TICKS) {
                launch(p, s);
            }
        }
    }

    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || ORBS.isEmpty()) return;
        var server = event.getServer();

        Iterator<Orb> it = ORBS.iterator();
        while (it.hasNext()) {
            Orb o = it.next();
            long now = o.level.getGameTime();
            ServerPlayer owner = server.getPlayerList().getPlayer(o.ownerId);
            if (owner == null || !owner.isAlive()) {
                syncOrb(o.level, o.id, -1, false, false, o.pos, Vec3.ZERO, 0f, 0f, 0f);
                it.remove();
                continue;
            }
            o.age++;
            o.prevPos = o.pos;
            Vec3 next = o.pos.add(o.vel);
            float rad = o.radius();

            // Solid block impact check.
            BlockHitResult hit = o.level.clip(new ClipContext(o.pos, next,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
            if (hit.getType() == HitResult.Type.BLOCK) {
                o.pos = hit.getLocation().subtract(o.vel.normalize().scale(Math.min(0.45, rad * 0.35)));
                it.remove();
                detonate(o, owner, o.fedCharge > 0.25f);
                continue;
            }
            o.pos = next;

            // Linearly dim lanterns/torches/modded lights as the Mini-Sun glides past!
            if (now - o.lastScanTick >= 2) {
                o.lastScanTick = now;
                int dimmed = absorbAreaLights(owner, o.level, o.pos, FLIGHT_DRAIN_RADIUS, 8, now, null);
                int swallowed = swallowFireProjectiles(o.level, owner, o.pos, rad + 4.0, null);
                if (dimmed > 0 || swallowed > 0) {
                    o.extraPower = Math.min(1.45f, o.extraPower + dimmed * 0.015f + swallowed * 0.16f);
                    o.extraSize = Math.min(0.65f, o.extraSize + dimmed * 0.006f + swallowed * 0.07f);
                }
            }

            // Gravity pull + scorching aura around the flying Mini-Sun.
            double pullRadius = rad + 4.6;
            boolean burnTick = now - o.lastBurnTick >= 10;
            if (burnTick) o.lastBurnTick = now;
            boolean hitCore = false;
            AABB box = new AABB(o.pos, o.pos).inflate(pullRadius);
            DamageSource src = SolarFire.damageSource(owner);
            for (LivingEntity e : o.level.getEntitiesOfClass(LivingEntity.class, box, t -> SolarAim.eligible(owner, t))) {
                Vec3 toCenter = o.pos.subtract(e.getBoundingBox().getCenter());
                double dist = toCenter.length();
                if (dist > pullRadius) continue;
                if (o.age >= 4 && dist <= rad + Math.max(0.25, e.getBbWidth() * 0.45)) {
                    hitCore = true;
                }
                double strength = (1.0 - dist / pullRadius) * (0.08 + 0.08 * o.charge);
                if (dist > 0.35) {
                    e.setDeltaMovement(e.getDeltaMovement().add(toCenter.scale(strength / dist)));
                    e.hurtMarked = true;
                }
                if (burnTick) {
                    e.hurt(src, (1.5f + 1.5f * o.charge) * (1f + o.ownerPowerMul));
                    e.setSecondsOnFire(2);
                }
            }

            if (hitCore || o.age >= o.maxLife) {
                it.remove();
                detonate(o, owner, o.fedCharge > 0.25f);
                continue;
            }
            syncOrb(o.level, o.id, owner.getId(), true, false, o.pos, o.vel, o.radius(), o.charge, o.intensity());
        }
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        if (event.isWasDeath() && event.getOriginal() instanceof ServerPlayer original) {
            ChargeState s = CHARGING.remove(original);
            if (s != null && s.id > 0) {
                syncOrb(original.serverLevel(), s.id, original.getId(), false, true,
                        original.position(), Vec3.ZERO, 0f, 0f, 0f);
            }
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            ChargeState s = CHARGING.remove(p);
            if (s != null && s.id > 0) {
                syncOrb(p.serverLevel(), s.id, p.getId(), false, true, p.position(), Vec3.ZERO, 0f, 0f, 0f);
            }
            ORBS.removeIf(o -> o.ownerId.equals(p.getUUID()));
        }
    }

    @SubscribeEvent
    public static void dimChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            ChargeState s = CHARGING.remove(p);
            if (s != null && s.id > 0) {
                syncOrb(p.serverLevel(), s.id, p.getId(), false, true, p.position(), Vec3.ZERO, 0f, 0f, 0f);
            }
        }
    }
}
