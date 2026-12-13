package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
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
import java.util.function.Predicate;

public final class ApocalypseAbility extends Ability {
    private static final int GIANT_COOLDOWN = 200;
    private enum Power {
        MIND_GIANT("mind_giant", ApocalypseMindGiant::activate, ApocalypseMindGiant::tick, ApocalypseMindGiant::clear),
        SAND("sand_edict", ApocalypseSand::activate, ApocalypseSand::tick, ApocalypseSand::clear),
        POSSESSION("possession", ApocalypsePossession::activate, ApocalypsePossession::tick, ApocalypsePossession::clear),
        HORSEMEN("horsemen", ApocalypseHorsemen::activate, ApocalypseHorsemen::tick, ApocalypseHorsemen::clear),
        RITUAL("ritual", ApocalypseRitual::activate, ApocalypseRitual::tick, ApocalypseRitual::clear),
        BEAM("beam", ApocalypseBeam::activate, ApocalypseBeam::tick, ApocalypseBeam::clear),
        TREMOR("tremor", ApocalypseTremor::activate, ApocalypseTremor::tick, ApocalypseTremor::clear);

        final String id;
        final Predicate<ServerPlayer> press;
        final Consumer<ServerPlayer> tick, clear;

        Power(String id, Predicate<ServerPlayer> press, Consumer<ServerPlayer> tick, Consumer<ServerPlayer> clear) {
            this.id = id;
            this.press = press;
            this.tick = tick;
            this.clear = clear;
        }
    }

    private static final Power[] POWERS = Power.values();
    private static final class Casts {
        final EnumMap<Power, Long> last = new EnumMap<>(Power.class);
        final EnumMap<Power, Long> shown = new EnumMap<>(Power.class);
        final EnumMap<Power, AbilityInstance> entries = new EnumMap<>(Power.class);
        long giantReadyAt;
        boolean mindActive;
        long formReadyAt;
    }
    private static final Map<ServerPlayer,Casts> CASTS = new WeakHashMap<>();
    private static final DeferredRegister<Ability> REGISTRY =
            DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final PalladiumProperty<String> POWER = new StringProperty("power").configurable("Apocalypse action id");

    public ApocalypseAbility() { withProperty(POWER, Power.MIND_GIANT.id); }

    static void register(IEventBus mod) {
        REGISTRY.register("apocalypse_power", ApocalypseAbility::new);
        REGISTRY.register(mod);
        var events = MinecraftForge.EVENT_BUS;
        events.addListener(ApocalypseAbility::onPlayerTick);
        events.addListener(ApocalypseAbility::onLogout);
        events.addListener(ApocalypseAbility::onDimension);
        events.addListener(EventPriority.LOWEST, ApocalypseAbility::onDeath);
        events.addListener(ApocalypseAbility::onStop);
    }

    private static Power power(AbilityInstance entry) {
        String id = entry.getProperty(POWER);
        for (Power action : POWERS) if (action.id.equals(id)) return action;
        return null;
    }

    private static boolean available(ServerPlayer player) {
        return player.isAlive() && !player.isRemoved() && !player.isSpectator() && Apocalypse.worn(player);
    }

    @Override public void init(AbilityInstance entry, LivingEntity entity) {
        if (!(entity instanceof ServerPlayer player) || !available(player)) return;
        Power action = power(entry);
        if (action == null) return;
        Casts casts = CASTS.computeIfAbsent(player, ignored -> new Casts());
        casts.entries.put(action, entry);
    }

    @Override public void firstTick(LivingEntity entity, AbilityInstance entry, IPowerHolder holder, boolean enabled) {
        if(dev.xgeneration.xavier.XavierAbility.restricted(entity))return;
        if (!enabled || !(entity instanceof ServerPlayer player) || !available(player)) return;
        Power action = power(entry);
        if (action == null) return;
        Casts casts = CASTS.computeIfAbsent(player, ignored -> new Casts());
        casts.entries.put(action, entry);
        long now = player.level().getGameTime();
        if (casts.last.getOrDefault(action, Long.MIN_VALUE) == now) return;
        casts.last.put(action, now);
        if ((action == Power.MIND_GIANT || action == Power.BEAM || action == Power.TREMOR)
                && ApocalypsePossession.active(player)
                || action == Power.POSSESSION && ApocalypseGiantForm.active(player)) {
            player.displayClientMessage(Component.translatable("message.xgeneration.apocalypse.forms_conflict"), true);
            return;
        }
        if (action == Power.MIND_GIANT) {
            if (ApocalypseMindGiant.active(player)) {
                ApocalypseMindGiant.activate(player);
            } else if (player.isShiftKeyDown()) {
                if (!ApocalypseGiantForm.active(player)) {
                    player.displayClientMessage(Component.translatable("message.xgeneration.apocalypse.need_giant"), true);
                } else if (now < casts.giantReadyAt) {
                    player.displayClientMessage(Component.translatable("message.xgeneration.apocalypse.mind_cooldown",
                            (casts.giantReadyAt - now + 19) / 20), true);
                } else if (ApocalypseMindGiant.activate(player)) {
                    casts.mindActive = true;
                }
            } else if (now >= casts.formReadyAt && ApocalypseGiantForm.activate(player)) {
                // Brief debounce only, never a timer on giant form.
                casts.formReadyAt = now + 5;
            }
            return;
        }
        if (cooldown(player, casts, action) > 0) {
            syncCooldown(player, casts, action);
            return;
        }
        action.press.test(player);
        syncCooldown(player, casts, action);
    }

    private static int cooldown(ServerPlayer player, Casts casts, Power action) {
        return switch (action) {
            case SAND -> ApocalypseSand.remaining(player);
            case HORSEMEN -> ApocalypseHorsemen.remaining(player);
            case BEAM -> ApocalypseBeam.remaining(player);
            case TREMOR -> ApocalypseTremor.remaining(player);
            default -> 0;
        };
    }

    private static void syncCooldown(ServerPlayer player, Casts casts, Power action) {
        AbilityInstance entry = casts.entries.get(action);
        int remaining = cooldown(player, casts, action);
        long end = player.level().getGameTime() + remaining;
        if (entry != null && remaining > 0 && casts.shown.getOrDefault(action, 0L) < end) {
            entry.startCooldown(player, remaining);
            casts.shown.put(action, end);
        }
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        if (!available(player)) { clear(player); return; }
        Casts casts = CASTS.computeIfAbsent(player, ignored -> new Casts());
        ApocalypseGiantForm.tick(player);
        for (Power action : POWERS) action.tick.accept(player);
        boolean active = ApocalypseMindGiant.active(player);
        if (casts.mindActive && !active) casts.giantReadyAt = player.level().getGameTime() + GIANT_COOLDOWN;
        casts.mindActive = active;
        for (Power action : POWERS) if (action != Power.MIND_GIANT) syncCooldown(player, casts, action);
    }

    private static void clear(ServerPlayer player) {
        if (CASTS.remove(player) == null) return;
        ApocalypseGiantForm.clear(player);
        for (Power action : POWERS) action.clear.accept(player);
    }

    private static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    private static void onDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    private static void onDeath(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) clear(player);
    }

    private static void onStop(ServerStoppingEvent event) {
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) clear(player);
    }
}
