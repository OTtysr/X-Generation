package dev.xgeneration.flight;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

/** Common-side, startup-only registry. Providers must make the same decision on server, owner and observers. */
public final class FlightRegistry {
    private record Entry(int priority, Predicate<Player> predicate, FlightProfile profile) {}
    private static final Comparator<Entry> ORDER = Comparator.comparingInt(Entry::priority).reversed()
            .thenComparing(entry -> entry.profile().id());
    private static final Map<ResourceLocation, FlightProfile> PROFILES = new ConcurrentHashMap<>();
    private static volatile List<Entry> providers = List.of();

    private FlightRegistry() {}

    public static void registerProfile(FlightProfile profile) { canonical(profile); }

    private static FlightProfile canonical(FlightProfile profile) {
        Objects.requireNonNull(profile, "flight profile");
        var id = Objects.requireNonNull(profile.id(), "flight profile ID");
        FlightProfile existing = PROFILES.putIfAbsent(id, profile);
        if (existing == null) return profile;
        if (!existing.equals(profile)) throw new IllegalArgumentException("Conflicting flight profile: " + id);
        return existing;
    }

    public static Optional<FlightProfile> findProfile(ResourceLocation id) {
        return Optional.ofNullable(PROFILES.get(id));
    }

    /**
     * Bind a synchronized ownership/availability condition. Higher priority takes precedence;
     * equal priorities with distinct profiles break ties by ResourceLocation order.
     * An ID always names one immutable definition; multiple equivalent registrations share it.
     */
    public static synchronized void registerProvider(int priority, FlightProfile profile, Predicate<Player> active) {
        Objects.requireNonNull(active, "flight provider");
        Entry entry = new Entry(priority, active, canonical(profile));
        if (providers.contains(entry)) return;
        var updated = new ArrayList<>(providers);
        updated.add(entry);
        updated.sort(ORDER);
        providers = List.copyOf(updated);
    }

    /** Bind an already-defined Palladium power (not an inventory item, new gene, or extra grant). */
    public static void registerPower(int priority, FlightProfile profile, ResourceLocation powerId) {
        registerProvider(priority, profile, new HeldPower(Objects.requireNonNull(powerId, "power ID")));
    }

    private record HeldPower(ResourceLocation id) implements Predicate<Player> {
        @Override public boolean test(Player player) { return hasPower(player, id); }
    }

    /** Query Palladium's persistent, tracking-and-self-synchronized native ownership list. */
    public static boolean hasPower(Player player, ResourceLocation id) {
        if (player == null || id == null) return false;
        var held = net.threetag.palladium.power.SuperpowerUtil.getSuperpowerIds(player);
        return held != null && held.contains(id)
                && net.threetag.palladium.power.PowerManager.getInstance(player.level()).getPower(id) != null;
    }

    public static FlightProfile activeProfile(Player player) {
        if (player == null || player.getAbilities().flying || player.isFallFlying() || player.isPassenger()) {
            return null;
        }
        // Palladium may own boosted flight without setting vanilla abilities.flying.
        // Only an active native flight type yields motion; a stored or merely held power does not.
        if (player instanceof net.threetag.palladium.entity.PalladiumPlayerExtension extension) {
            var handler = extension.palladium$getFlightHandler();
            if (handler != null && handler.getFlightType().isNotNull()) return null;
        }
        return appearanceProfile(player);
    }

    /** Identity may still be displayed while another system owns the player's movement. */
    public static FlightProfile appearanceProfile(Player player) {
        if (player == null || !player.isAlive() || player.isSpectator()) return null;
        for (Entry entry : providers) if (entry.predicate().test(player)) return entry.profile();
        return null;
    }
}
