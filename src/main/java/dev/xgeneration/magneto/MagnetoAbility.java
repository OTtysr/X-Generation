package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.property.PalladiumProperty;
import net.threetag.palladium.util.property.StringProperty;

import java.util.EnumMap;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** Palladium chooses the page and action. Only the release edge needs a separate key-state signal. */
public final class MagnetoAbility extends Ability {
    static final int SLOTS = 5;

    enum Power {
        POLARITY("magneto_polarity", MagneticPolarity::press, MagneticPolarity::release,
                MagneticPolarity::tick, MagneticPolarity::clear, MagneticPolarity::remaining),
        THRONE("magneto_throne", MagneticThrone::press, MagneticThrone::release,
                MagneticThrone::tick, MagneticThrone::clear, p -> 0),
        CURTAIN("magneto_curtain", MagneticCurtain::press, MagneticCurtain::release,
                MagneticCurtain::tick, MagneticCurtain::clear, MagneticCurtain::remaining),
        SWAP("magneto_swap", MagneticSwap::press, MagneticSwap::release,
                MagneticSwap::tick, MagneticSwap::clear, MagneticSwap::remaining),
        HAND("magneto_hand", MagneticHand::press, MagneticHand::release,
                MagneticHand::tick, MagneticHand::clear, MagneticHand::remaining),
        ZONE("magneto_zone", MagneticZone::press, MagneticZone::release,
                MagneticZone::tick, MagneticZone::clear, MagneticZone::remaining);

        final String id;
        final Consumer<ServerPlayer> press, release, tick, clear;
        final ToIntFunction<ServerPlayer> remaining;

        Power(String id, Consumer<ServerPlayer> press, Consumer<ServerPlayer> release,
              Consumer<ServerPlayer> tick, Consumer<ServerPlayer> clear, ToIntFunction<ServerPlayer> remaining) {
            this.id = id;
            this.press = press;
            this.release = release;
            this.tick = tick;
            this.clear = clear;
            this.remaining = remaining;
        }

        static Power byId(String id) {
            for (Power power : ALL) if (power.id.equals(id)) return power;
            return null;
        }

        int bit() { return 1 << (ordinal() % SLOTS); }
    }

    private static final Power[] ALL = Power.values();
    private static final DeferredRegister<Ability> REGISTRY =
            DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final PalladiumProperty<String> POWER =
            new StringProperty("power").configurable("Magneto power id");
    private static final Map<ServerPlayer, Input> INPUT = new WeakHashMap<>();

    private record Hold(long since, AbilityInstance ability) {}
    private static final class Input {
        final EnumMap<Power, Hold> holds = new EnumMap<>(Power.class);
        final EnumMap<Power, Long> shownUntil = new EnumMap<>(Power.class);
        final EnumMap<Power, Long> lastPress = new EnumMap<>(Power.class);
        int mask;
    }

    public MagnetoAbility() { withProperty(POWER, Power.POLARITY.id); }

    static void register(IEventBus bus) {
        REGISTRY.register("magneto_power", MagnetoAbility::new);
        REGISTRY.register(bus);
        var forge = MinecraftForge.EVENT_BUS;
        forge.addListener(MagnetoAbility::onPlayerTick);
        forge.addListener(MagnetoAbility::logout);
        forge.addListener(MagnetoAbility::dimension);
        forge.addListener(MagnetoAbility::death);
        forge.addListener(MagnetoAbility::stop);
    }

    private static boolean equipped(ServerPlayer p) {
        return p.isAlive() && !p.isRemoved() && !p.isSpectator() && Magneto.worn(p);
    }

    @Override public void init(AbilityInstance entry, LivingEntity entity) {
        if (!(entity instanceof ServerPlayer p)) return;
        Power power = Power.byId(entry.getProperty(POWER));
        if (power == null) return;
        int left = power.remaining.applyAsInt(p);
        if (left > 0) entry.startCooldown(p, left);
    }

    @Override public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if(dev.xgeneration.xavier.XavierAbility.restricted(entity))return;
        if (!enabled || !(entity instanceof ServerPlayer p) || !equipped(p)) return;
        Power power = Power.byId(entry.getProperty(POWER));
        if (power == null) return;
        Input input = INPUT.computeIfAbsent(p, ignored -> new Input());
        long now = p.level().getGameTime();
        if (input.holds.containsKey(power) || input.lastPress.getOrDefault(power, -1L) == now) return;
        input.lastPress.put(power, now);
        if (cooldown(p, power, input, entry, now)) return;
        input.holds.put(power, new Hold(now, entry));
        power.press.accept(p);
        cooldown(p, power, input, entry, now);
    }

    /** Called on the server thread. A key snapshot cannot start a skill or select a target. */
    static void keys(ServerPlayer p, int mask) {
        if (!equipped(p) || p.server.getPlayerList().getPlayer(p.getUUID()) != p) return;
        Input input = INPUT.computeIfAbsent(p, ignored -> new Input());
        int released = input.mask & ~mask;
        input.mask = mask;
        if (released != 0) for (Power power : ALL) {
            if ((released & power.bit()) != 0) end(p, input, power);
        }
    }

    private static void end(ServerPlayer p, Input input, Power power) {
        Hold hold = input.holds.remove(power);
        if (hold == null) return;
        power.release.accept(p);
        cooldown(p, power, input, hold.ability(), p.level().getGameTime());
    }

    private static boolean cooldown(ServerPlayer p, Power power, Input input, AbilityInstance entry, long now) {
        int left = power.remaining.applyAsInt(p);
        if (left <= 0) return false;
        if (input.shownUntil.getOrDefault(power, 0L) < now + left) {
            entry.startCooldown(p, left);
            input.shownUntil.put(power, now + left);
        }
        return true;
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        if (!equipped(p)) {
            clear(p);
            return;
        }
        Input input = INPUT.computeIfAbsent(p, ignored -> new Input());
        long now = p.level().getGameTime();
        for (Power power : ALL) {
            Hold hold = input.holds.get(power);
            if (hold != null) {
                // Allow packet/ability ordering skew for two ticks; faster taps still resolve.
                long age = now - hold.since();
                if ((age >= 2 && (input.mask & power.bit()) == 0) || age >= 120) end(p, input, power);
            }
            power.tick.accept(p);
        }
    }

    static void clear(ServerPlayer p) {
        if (INPUT.remove(p) == null) return;
        for (Power power : ALL) power.clear.accept(p);
    }

    private static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) clear(p);
    }

    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) clear(p);
    }

    private static void death(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) clear(p);
    }

    private static void stop(ServerStoppingEvent event) {
        for (ServerPlayer p : event.getServer().getPlayerList().getPlayers()) clear(p);
    }
}
