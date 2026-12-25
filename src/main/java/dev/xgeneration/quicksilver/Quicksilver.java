package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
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
import net.minecraft.core.BlockPos;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Quicksilver's four speed gears. Gear speed is server-authoritative. */
public final class Quicksilver {
    public static final ResourceLocation POWER = XGeneration.id("quicksilver");
    private static final UUID SPEED_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7701");
    private static final UUID STEP_MOD_UUID = UUID.fromString("6f48c9a1-2e54-4f88-a2b7-9c12015a7702");
    private static final AttributeModifier STEP_MOD = new AttributeModifier(
            STEP_MOD_UUID, "quicksilver.step", 0.50D, AttributeModifier.Operation.ADDITION);
    private static final Map<UUID, Gear> GEARS = new ConcurrentHashMap<>();

    private Quicksilver() {}

    /**
     * Seven speed gears. Gear 1 is ordinary player speed; gears 2-7 are
     * 2x / 4x / 7x / 10x / 14x / 20x vanilla sprint.
     * Vanilla sprint is a +30% multiplier, so a base-speed bonus of 0.1*(mult-1)
     * gives exactly that sprint multiplier while holding sprint.
     */
    public enum Gear {
        NORMAL(0, "normal", 0.0),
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

        public Component label() {
            return Component.translatable("hud.xgeneration.quicksilver.gear." + id);
        }
    }

    public static void init() {
        QuicksilverNet.register();
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(Quicksilver::onPlayerTick);
        forge.addListener(Quicksilver::onLoggedIn);
        forge.addListener(Quicksilver::onClone);
        forge.addListener(Quicksilver::onChangedDimension);
        forge.addListener(Quicksilver::onLoggedOut);
    }

    public static boolean powered(Entity entity) {
        if (!(entity instanceof LivingEntity living)) return false;
        return PowerUtil.hasPower(living, POWER) || SuperpowerUtil.getSuperpowerIds(living).contains(POWER);
    }

    public static Gear gear(ServerPlayer player) {
        return GEARS.getOrDefault(player.getUUID(), Gear.NORMAL);
    }

    public static void cycle(ServerPlayer player, int delta) {
        if (player == null || !player.isAlive() || player.isSpectator() || !powered(player)) return;
        Gear next = gear(player).step(Mth.clamp(delta, -1, 1));
        setGear(player, next, true);
    }

    public static void setGear(ServerPlayer player, Gear gear, boolean feedback) {
        if (player == null || gear == null) return;
        GEARS.put(player.getUUID(), gear);
        applyGear(player, gear);
        QuicksilverNet.sync(player, gear);
        if (feedback) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.PLAYERS,
                    0.45f, 1.15f + gear.tier * 0.12f);
        }
    }

    private static void applyGear(ServerPlayer player, Gear gear) {
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.removeModifier(SPEED_MOD_UUID);
            if (gear.speedBonus > 0.0) {
                speed.addTransientModifier(new AttributeModifier(SPEED_MOD_UUID,
                        "quicksilver.gear", gear.speedBonus, AttributeModifier.Operation.ADDITION));
            }
        }
        // All gears except gear 1 clear a one-block ledge: vanilla step 0.6 + 0.5 = 1.1.
        AttributeInstance step = player.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (step != null) {
            step.removeModifier(STEP_MOD_UUID);
            if (gear.ordinal() >= Gear.STRIDE.ordinal()) step.addTransientModifier(STEP_MOD);
        }
    }

    /** Water surface block under the player's feet (source height check), or null. */
    public static BlockPos findWaterSurface(Level level, Player player) {
        if (level == null || player == null || player.isUnderWater()) return null;
        BlockPos feet = BlockPos.containing(player.getX(), player.getY() + 0.1, player.getZ());
        if (level.getFluidState(feet).is(FluidTags.WATER)
                && !level.getFluidState(feet.above()).is(FluidTags.WATER)) return feet;
        BlockPos below = BlockPos.containing(player.getX(), player.getY() - 0.15, player.getZ());
        if (level.getFluidState(below).is(FluidTags.WATER)
                && !level.getFluidState(below.above()).is(FluidTags.WATER)) return below;
        return null;
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!powered(player)) {
            if (GEARS.remove(player.getUUID()) != null) {
                AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
                if (speed != null) speed.removeModifier(SPEED_MOD_UUID);
                AttributeInstance step = player.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
                if (step != null) step.removeModifier(STEP_MOD_UUID);
            }
            return;
        }
        // Reassert on first tick after login/respawn and clean any stale transient modifier.
        Gear gear = GEARS.computeIfAbsent(player.getUUID(), k -> Gear.NORMAL);
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            boolean has = speed.getModifier(SPEED_MOD_UUID) != null;
            if (gear.speedBonus > 0.0 && !has) applyGear(player, gear);
            else if (gear.speedBonus == 0.0 && has) speed.removeModifier(SPEED_MOD_UUID);
        }
        AttributeInstance step = player.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get());
        if (step != null) {
            boolean wanted = gear.ordinal() >= Gear.STRIDE.ordinal();
            if ((step.getModifier(STEP_MOD_UUID) != null) != wanted) {
                if (wanted) step.addTransientModifier(STEP_MOD);
                else step.removeModifier(STEP_MOD_UUID);
            }
        }
        // Gear 3+ can skim the water surface instead of sinking (client tick keeps it flat).
        if (gear.ordinal() >= Gear.DASH.ordinal() && !player.isShiftKeyDown()) {
            BlockPos water = findWaterSurface(player.level(), player);
            if (water != null && player.getDeltaMovement().y <= 0.05) {
                player.setOnGround(true);
                player.fallDistance = 0f;
            }
        }
    }

    private static void onLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            GEARS.put(p.getUUID(), Gear.NORMAL);
            applyGear(p, Gear.NORMAL);
            QuicksilverNet.sync(p, Gear.NORMAL);
        }
    }

    private static void onClone(PlayerEvent.Clone event) {
        GEARS.remove(event.getOriginal().getUUID());
        if (event.getEntity() instanceof ServerPlayer p) {
            applyGear(p, Gear.NORMAL);
            QuicksilverNet.sync(p, Gear.NORMAL);
        }
    }

    private static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            Gear gear = gear(p);
            applyGear(p, gear);
            QuicksilverNet.sync(p, gear);
        }
    }

    private static void onLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        GEARS.remove(event.getEntity().getUUID());
    }
}