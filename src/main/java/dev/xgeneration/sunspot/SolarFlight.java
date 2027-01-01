package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.XGeneration;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Server-owned flight entitlement, sprint lifetime and shared solar-energy cost. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class SolarFlight {
    static final int ENERGY_PER_TICK = 1;
    private static final int INPUT_TIMEOUT_TICKS = 12;
    private static final String GRANT = "XGenerationSunspotFlight";
    private static final String LEGACY_SPEED = "XGenerationSunspotBoost";
    private static final Map<ServerPlayer, Sprint> SPRINTS = SunspotLifeState.newMap();
    private static final Map<ServerPlayer, Integer> SHOWN = SunspotLifeState.newMap();

    private static final Map<ServerPlayer, Drive> DRIVES = SunspotLifeState.newMap();

    private static final class Drive {
        PalmThrust requested = PalmThrust.OFF, shown = PalmThrust.OFF;
        int refreshed;
    }

    private static final class Sprint {
        long lastInput;
        boolean exhausted;
    }

    private SolarFlight() {}

    public static boolean powered(Player p) {
        return p != null && p.isAlive() && !p.isSpectator() && SolarFire.blackForm(p)
                && !dev.xgeneration.jeangrey.JeanGreyPsychicSkills.isGravitySuppressed(p);
    }

    /** A legitimate flight already active independently of the Blackout intake. */
    static boolean activeHover(Player p) {
        return powered(p) && p.getAbilities().mayfly && p.getAbilities().flying
                && !p.onGround() && !p.isPassenger() && !p.isSleeping()
                && !p.isSwimming() && !p.isFallFlying();
    }

    public static boolean canBoost(Player p) {
        if (p instanceof ServerPlayer sp && SolarAbsorption.absorbing(sp)) return false;
        return activeHover(p);
    }

    static boolean canThrust(Player p) {
        if (p.onGround()) return false;
        if (p instanceof ServerPlayer sp && SolarAbsorption.absorbing(sp)) return false;
        return powered(p) && !p.isPassenger() && !p.isSleeping() && !p.isUsingItem()
                && !p.isSwimming() && !p.isFallFlying() && SolarFire.enabled(p);
    }

    static void inputThrust(ServerPlayer p, PalmThrust request) {
        if (p == null) return;
        if (!request.active() && !DRIVES.containsKey(p)) return;
        Drive drive = DRIVES.computeIfAbsent(p, ignored -> new Drive());
        drive.requested = request;
        drive.refreshed = p.tickCount;
    }

    private static boolean drive(ServerPlayer p) {
        Drive drive = DRIVES.get(p);
        if (drive == null) return false;
        PalmThrust thrust = PalmThrust.OFF;
        if (drive.requested.active() && p.tickCount - drive.refreshed <= 7 && canThrust(p)
                && p.containerMenu == p.inventoryMenu) {
            int hands = drive.requested.hands() & SolarFire.availableHands(p) & ~SolarFire.firingHands(p);
            if (hands != 0 && SolarFire.spendEnergy(p, ENERGY_PER_TICK)) {
                thrust = drive.requested.withHands(hands);
                p.fallDistance = 0;
            }
        }
        if (!thrust.active() || !thrust.equals(drive.shown) || p.tickCount % 4 == 0) {
            SolarFire.syncThrust(p, thrust);
            drive.shown = thrust;
        }
        if (!thrust.active()) DRIVES.remove(p);
        return thrust.active();
    }

    static void input(ServerPlayer p, boolean selected, boolean moving) {
        if (p == null) return;
        if (!selected || !moving || !canBoost(p)) {
            SPRINTS.remove(p);
            return;
        }
        // Client reports active intent only. Eligibility and the energy debit are server-owned.
        SPRINTS.computeIfAbsent(p, ignored -> new Sprint()).lastInput = p.serverLevel().getGameTime();
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        if (updateGrant(p)) p.onUpdateAbilities();

        // Active absorption keeps a previously valid hover, but is never a boost.
        boolean channeling = SolarAbsorption.absorbing(p);
        boolean flying = activeHover(p);
        Sprint sprint = SPRINTS.get(p);
        if (!flying || channeling || (sprint != null && p.serverLevel().getGameTime() - sprint.lastInput > INPUT_TIMEOUT_TICKS)) {
            SPRINTS.remove(p);
            sprint = null;
        }
        if (channeling) {
            SPRINTS.remove(p);
            sprint = null;
            if (DRIVES.remove(p) != null) SolarFire.syncThrust(p, PalmThrust.OFF);
        }
        boolean boosted = false;
        boolean driving = drive(p);
        if (sprint != null && !sprint.exhausted) {
            // A powered sprint and palm thrust share the same movement debit.
            boosted = driving || SolarFire.spendEnergy(p, ENERGY_PER_TICK);
            sprint.exhausted = !boosted;
        }

        int mode = flying ? (boosted ? 2 : 1) : 0;
        int previous = SHOWN.getOrDefault(p, 0);
        if (mode != previous || (mode != 0 && p.tickCount % 10 == 0)) {
            SolarFire.syncFlightPose(p, mode);
            if (mode == 0) SHOWN.remove(p);
            else SHOWN.put(p, mode);
        }
    }

    private static boolean updateGrant(ServerPlayer p) {
        var data = p.getPersistentData();
        var abilities = p.getAbilities();
        // Do not claim or revoke flight the current game mode or another mod already provides.
        if (p.isCreative() || p.isSpectator()) {
            data.remove(GRANT);
            return false;
        }
        if (!powered(p)) return revokeGrant(p);
        if (SolarAbsorption.absorbing(p)) {
            // Keep an existing airborne grant so the pilot can hover during intake.
            // Never give or activate a flight grant in the middle of a ground/falling cast.
            return activeHover(p) ? false : revokeGrant(p);
        }
        if (abilities.mayfly) return false;
        data.putBoolean(GRANT, true);
        abilities.mayfly = true;
        return true;
    }

    private static boolean revokeGrant(ServerPlayer p) {
        var data = p.getPersistentData();
        if (!data.getBoolean(GRANT)) return false;
        data.remove(GRANT);
        if (p.isCreative() || p.isSpectator()) return false;
        var abilities = p.getAbilities();
        boolean changed = abilities.flying || abilities.mayfly;
        abilities.flying = false;
        abilities.mayfly = false;
        return changed;
    }

    /** Restore the prior build's temporary speed only if nobody else changed it since. */
    private static boolean restoreLegacySpeed(ServerPlayer p) {
        var data = p.getPersistentData();
        if (!data.contains(LEGACY_SPEED, Tag.TAG_COMPOUND)) return false;
        var receipt = data.getCompound(LEGACY_SPEED);
        data.remove(LEGACY_SPEED);
        float base = receipt.getFloat("base");
        if (!Float.isFinite(base) || base <= 0
                || Float.compare(p.getAbilities().getFlyingSpeed(), receipt.getFloat("boost")) != 0) return false;
        p.getAbilities().setFlyingSpeed(base);
        return true;
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && restoreLegacySpeed(p)) p.onUpdateAbilities();
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            SPRINTS.remove(p);
            DRIVES.remove(p);
            SHOWN.remove(p);
            restoreLegacySpeed(p);
        }
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            SPRINTS.remove(p);
            DRIVES.remove(p);
            // Normal hover may continue in the new world. Sprint always requires a fresh input.
            if (SHOWN.remove(p) != null) SolarFire.syncFlightPose(p, 0);
            if (restoreLegacySpeed(p)) p.onUpdateAbilities();
        }
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer p) {
            int mode = SHOWN.getOrDefault(p, 0);
            if (mode != 0 && activeHover(p)) SolarFire.syncFlightPoseTo(observer, p,
                    SolarAbsorption.absorbing(p) ? 1 : mode);
        }
    }
}
