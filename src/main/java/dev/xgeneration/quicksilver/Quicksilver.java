package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

/** Server-authoritative Quicksilver Speedforce toggle (Skill 1), 6 speed gears, water-skim & wall-running (Gear 2+). */
public final class Quicksilver {
    public static final ResourceLocation POWER = XGeneration.id("quicksilver");
    public static final String SPEEDFORCE_ABILITY = "speedforce";
    public static final String ORBIT_TORNADO_ABILITY = "orbit_tornado";
    public static final String BULLET_TIME_ABILITY = "bullet_time";
    private static final UUID SPEED_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7701");
    private static final UUID STEP_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7702");
    private static final AttributeModifier STEP_MOD = new AttributeModifier(
            STEP_MOD_UUID, "quicksilver.step", 0.50D, AttributeModifier.Operation.ADDITION);
    public static final int ENERGY_MAX = 1000;
    public static final int ENERGY_RESUME_MIN = 50;
    public static final int DRAIN_ARM_VORTEX = 3;
    public static final int DRAIN_ORBIT_TORNADO = 5;
    public static final int REGEN_PER_TICK = 9;
    private static final int REGEN_DELAY_TICKS = 12;

    private static final Map<UUID, Gear> GEARS = new ConcurrentHashMap<>();
    private static final Map<UUID, EnergyState> ENERGIES = new ConcurrentHashMap<>();

    private static final class EnergyState {
        int energy = ENERGY_MAX;
        int lastSynced = -1;
        boolean lastDraining;
        boolean exhausted;
        long regenAfter;
        double lastX, lastZ, moved;
        boolean hasLast;
    }

    private Quicksilver() {}

    public enum Gear {
        STRIDE(1, "stride", 0.10),
        DASH(2, "dash", 0.30),
        SONIC(3, "sonic", 0.60),
        SUPERSONIC(4, "supersonic", 0.90),
        HYPER(5, "hyper", 1.30),
        BLITZ(6, "blitz", 1.90);

        public final int tier;
        public final String id;
        public final double speedBonus;

        Gear(int tier, String id, double speedBonus) {
            this.tier = tier;
            this.id = id;
            this.speedBonus = speedBonus;
        }

        public Gear step(int delta) {
            Gear[] all = values();
            return all[Math.floorMod(ordinal() + delta, all.length)];
        }

        public static Gear byOrdinal(int ordinal) {
            Gear[] all = values();
            return all[Mth.clamp(ordinal, 0, all.length - 1)];
        }

        public double wallRunSpeed() { return 0.34 + 0.11 * Mth.clamp(tier, 4, 6); }

        public Component label() {
            return Component.translatable("hud.xgeneration.quicksilver.gear." + id);
        }
    }

    public static void init() {
        QuicksilverNet.register();
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(Quicksilver::onPlayerTick);
        bus.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) {
                ENERGIES.put(p.getUUID(), new EnergyState());
                setGear(p, Gear.STRIDE, false);
                QuicksilverNet.sendEnergy(p, ENERGY_MAX, false);
            }
        });
        bus.addListener((PlayerEvent.Clone e) -> {
            GEARS.remove(e.getOriginal().getUUID());
            ENERGIES.remove(e.getOriginal().getUUID());
            if (e.getEntity() instanceof ServerPlayer p) {
                ENERGIES.put(p.getUUID(), new EnergyState());
                setGear(p, Gear.STRIDE, false);
                QuicksilverNet.sendEnergy(p, ENERGY_MAX, false);
            }
        });
        bus.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) {
                setGear(p, gear(p), false);
                EnergyState es = ENERGIES.computeIfAbsent(p.getUUID(), k -> new EnergyState());
                QuicksilverNet.sendEnergy(p, es.energy, es.lastDraining);
            }
        });
        bus.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            GEARS.remove(e.getEntity().getUUID());
            ENERGIES.remove(e.getEntity().getUUID());
        });
    }

    public static int bulletTimeDrainPerTick(int gearTier) {
        return 3 + Mth.clamp(gearTier, 1, 6) / 2;
    }

    public static boolean hasEnergy(ServerPlayer p) {
        if (p == null) return false;
        EnergyState es = ENERGIES.computeIfAbsent(p.getUUID(), k -> new EnergyState());
        return !es.exhausted && es.energy > 0;
    }

    public static int energy(ServerPlayer p) {
        return p == null ? 0 : ENERGIES.computeIfAbsent(p.getUUID(), k -> new EnergyState()).energy;
    }

    /** Consumes energy for continuous skills (Right-Click / Skill 2 / Skill 3). Returns true if enough energy remained. */
    public static boolean consumeEnergy(ServerPlayer p, int amount) {
        if (p == null || amount <= 0) return false;
        EnergyState es = ENERGIES.computeIfAbsent(p.getUUID(), k -> new EnergyState());
        if (es.exhausted || es.energy <= 0) return false;
        es.energy = Math.max(0, es.energy - amount);
        es.regenAfter = p.level().getGameTime() + REGEN_DELAY_TICKS;
        if (es.energy == 0) es.exhausted = true;
        return true;
    }

    public static boolean powered(Entity entity) {
        return entity instanceof LivingEntity l
                && (PowerUtil.hasPower(l, POWER) || SuperpowerUtil.getSuperpowerIds(l).contains(POWER));
    }

    /** True only when Quicksilver power is active AND Skill 1 (Speedforce) is toggled ON. */
    public static boolean speedforceActive(Entity entity) {
        return entity instanceof LivingEntity l && powered(l) && AbilityUtil.isEnabled(l, POWER, SPEEDFORCE_ABILITY);
    }

    public static boolean orbitTornadoActive(Entity entity) {
        return speedforceActive(entity) && entity instanceof LivingEntity l
                && AbilityUtil.isEnabled(l, POWER, ORBIT_TORNADO_ABILITY);
    }

    public static boolean bulletTimeActive(Entity entity) {
        return speedforceActive(entity) && entity instanceof LivingEntity l
                && AbilityUtil.isEnabled(l, POWER, BULLET_TIME_ABILITY);
    }

    public static Gear gear(ServerPlayer player) {
        return GEARS.getOrDefault(player.getUUID(), Gear.STRIDE);
    }

    public static void cycle(ServerPlayer player, int delta) {
        if (player != null && player.isAlive() && !player.isSpectator() && speedforceActive(player)) {
            setGear(player, gear(player).step(Mth.clamp(delta, -1, 1)), true);
        }
    }

    public static void setGear(ServerPlayer player, Gear gear, boolean feedback) {
        if (player == null || gear == null) return;
        GEARS.put(player.getUUID(), gear);
        syncAttributes(player, speedforceActive(player) ? gear : null, true);
        QuicksilverNet.sync(player, gear);
        if (feedback) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS, 0.45f, 1.15f + gear.tier * 0.12f);
        }
    }

    private static void syncAttributes(ServerPlayer p, Gear activeGear, boolean force) {
        AttributeInstance speed = p.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            boolean slowVortex = QuicksilverVortex.isArmVortexing(p);
            boolean want = activeGear != null && activeGear.speedBonus > 0.0 && !slowVortex;
            AttributeModifier cur = speed.getModifier(SPEED_MOD_UUID);
            if (force || want != (cur != null) || (want && Math.abs(cur.getAmount() - activeGear.speedBonus) > 1e-6)) {
                speed.removeModifier(SPEED_MOD_UUID);
                if (want) {
                    speed.addTransientModifier(new AttributeModifier(
                            SPEED_MOD_UUID, "quicksilver.gear", activeGear.speedBonus, AttributeModifier.Operation.ADDITION));
                }
            }
        }
        AttributeInstance step = p.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (step != null) {
            boolean want = activeGear != null;
            if (force || (step.getModifier(STEP_MOD_UUID) != null) != want) {
                step.removeModifier(STEP_MOD_UUID);
                if (want) step.addTransientModifier(STEP_MOD);
            }
        }
    }

    public static BlockPos findWaterSurface(Level level, Player player) {
        if (level == null || player == null || player.isUnderWater()) return null;
        for (double dy : new double[]{0.1, -0.15}) {
            BlockPos pos = BlockPos.containing(player.getX(), player.getY() + dy, player.getZ());
            if (level.getFluidState(pos).is(FluidTags.WATER)
                    && !level.getFluidState(pos.above()).is(FluidTags.WATER)) return pos;
        }
        return null;
    }

    /**
     * Feet height for running on the given water surface. Normally the water surface itself, but lifted to the top of
     * any shoreline/solid block the player's footprint overlaps so the feet never clip 0.04 into the shore (which
     * caused the "stuck feet" bug when stepping from water onto land). Returns NaN when even the lifted spot is blocked.
     */
    public static double waterSkimY(Level level, Entity entity, BlockPos water) {
        if (level == null || entity == null || water == null) return Double.NaN;
        double feet = water.getY() + 0.96;
        if (level.noCollision(entity, entity.getBoundingBox().move(0.0, feet - entity.getY(), 0.0))) return feet;
        double shoreTop = water.getY() + 1.0;
        if (level.noCollision(entity, entity.getBoundingBox().move(0.0, shoreTop - entity.getY(), 0.0))) return shoreTop;
        return Double.NaN;
    }

    /**
     * Detects a runnable vertical wall (>=2 blocks tall) directly ahead of the player for Gear 2+ wall-running.
     * Returns the horizontal Direction pointing FROM player INTO the wall, or null if no runnable wall is present.
     */
    public static Direction findWallRunFace(Level level, Player player) {
        if (level == null || player == null || player.isInWater() || player.isShiftKeyDown()
                || player.getAbilities().flying || player.isFallFlying() || player.isPassenger()) return null;
        Vec3 look = player.getLookAngle().multiply(1.0, 0.0, 1.0);
        if (look.lengthSqr() < 1e-4) return null;
        Direction face = Direction.getNearest(look.x, 0.0, look.z);
        if (face.getAxis() != Direction.Axis.Y && hasRunnableWall(level, player, face)) {
            return face;
        }
        // Diagonal look fallback: keep latched to the adjacent wall when running obliquely
        if (Math.abs(look.x) > 0.2 && Math.abs(look.z) > 0.2) {
            Direction alt = Math.abs(look.x) > Math.abs(look.z)
                    ? Direction.getNearest(0.0, 0.0, look.z)
                    : Direction.getNearest(look.x, 0.0, 0.0);
            if (alt.getAxis() != Direction.Axis.Y && hasRunnableWall(level, player, alt)) {
                return alt;
            }
        }
        return null;
    }

    private static boolean hasRunnableWall(Level level, Player player, Direction face) {
        double probe = player.getBbWidth() * 0.5 + 0.32;
        BlockPos lower = BlockPos.containing(player.getX() + face.getStepX() * probe,
                player.getY() + 0.35, player.getZ() + face.getStepZ() * probe);
        BlockPos upper = lower.above();
        boolean lowerSolid = !level.getBlockState(lower).getCollisionShape(level, lower).isEmpty();
        boolean upperSolid = !level.getBlockState(upper).getCollisionShape(level, upper).isEmpty();
        return lowerSolid && upperSolid;
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        if (!powered(p)) {
            if (GEARS.remove(p.getUUID()) != null) syncAttributes(p, null, true);
            ENERGIES.remove(p.getUUID());
            return;
        }
        // Energy regeneration & client sync
        EnergyState es = ENERGIES.computeIfAbsent(p.getUUID(), k -> new EnergyState());
        es.moved = es.hasLast ? Math.hypot(p.getX() - es.lastX, p.getZ() - es.lastZ) : 0.0;
        es.lastX = p.getX();
        es.lastZ = p.getZ();
        es.hasLast = true;
        long now = p.level().getGameTime();
        boolean draining = now < es.regenAfter;
        if (!draining && es.energy < ENERGY_MAX) {
            es.energy = Math.min(ENERGY_MAX, es.energy + REGEN_PER_TICK);
            if (es.exhausted && es.energy >= ENERGY_RESUME_MIN) es.exhausted = false;
        }
        if (es.lastSynced < 0 || Math.abs(es.energy - es.lastSynced) >= 4
                || es.energy == 0 || es.energy == ENERGY_MAX || draining != es.lastDraining) {
            es.lastSynced = es.energy;
            es.lastDraining = draining;
            QuicksilverNet.sendEnergy(p, es.energy, draining);
        }

        Gear gear = GEARS.computeIfAbsent(p.getUUID(), k -> Gear.STRIDE);
        if (!speedforceActive(p)) {
            syncAttributes(p, null, false);
            return;
        }
        syncAttributes(p, gear, false);
        if (gear.ordinal() >= Gear.SUPERSONIC.ordinal() && !p.isShiftKeyDown()) {
            // Only when actually running (moving/sprinting): standing still must NOT keep walking on water.
            boolean running = p.isSprinting() || es.moved > 0.10;
            if (running) {
                BlockPos water = findWaterSurface(p.level(), p);
                if (water != null && p.getDeltaMovement().y <= 0.05) {
                    double skimY = waterSkimY(p.level(), p, water);
                    if (!Double.isNaN(skimY) && Math.abs(p.getY() - skimY) <= 0.45) {
                        p.setOnGround(true);
                        p.fallDistance = 0f;
                    }
                }
            }
            if (findWallRunFace(p.level(), p) != null && p.getDeltaMovement().y > -0.15) {
                p.fallDistance = 0f;
            }
        }
    }
}
