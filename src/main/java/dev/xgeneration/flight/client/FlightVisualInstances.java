package dev.xgeneration.flight.client;

import com.google.common.collect.MapMaker;
import dev.xgeneration.XGeneration;
import dev.xgeneration.flight.FlightProfile;
import dev.xgeneration.flight.FlightRegistry;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Opt-in client animation clocks. One independent controller per concrete player and full
 * profile ID, including remote players and the local player while its mesh is not rendered.
 * Never retains a UUID or an Entity's numeric ID across tracking/respawn/world changes.
 * Factory and callbacks run on the client thread and must not modify gameplay.
 */
public final class FlightVisualInstances<T> {
    private static final Map<ResourceLocation,FlightVisualInstances<?>> REGISTERED = new ConcurrentHashMap<>();
    private static final Map<AbstractClientPlayer,FlightVisualInstances<?>> ACTIVE = new MapMaker().weakKeys().makeMap();
    private static ClientLevel world;

    private final ResourceLocation id;
    private final Supplier<T> create;
    private final BiConsumer<T,FlightVisuals.Frame> tick;
    private final Map<AbstractClientPlayer,T> actors = new MapMaker().weakKeys().makeMap();

    private FlightVisualInstances(ResourceLocation id,Supplier<T> create,BiConsumer<T,FlightVisuals.Frame> tick) {
        this.id=Objects.requireNonNull(id); this.create=Objects.requireNonNull(create); this.tick=Objects.requireNonNull(tick);
    }

    /** A null factory result means the corresponding authored resource is not ready. */
    public static <T> FlightVisualInstances<T> register(ResourceLocation id,Supplier<T> create,BiConsumer<T,FlightVisuals.Frame> tick) {
        var instances=new FlightVisualInstances<>(id,create,tick);
        if (REGISTERED.putIfAbsent(id,instances)!=null) throw new IllegalArgumentException("Duplicate animation controller: "+id);
        return instances;
    }

    /** Invalidate these controllers only; e.g. a new animation library was applied. */
    public void reset() { actors.clear(); }

    /** Resolved frame is supplied by the presentation layer. Repeated render passes reuse this actor. */
    public T forFrame(FlightVisuals.Frame frame) {
        AbstractClientPlayer player=frame.player();
        ClientLevel level=Minecraft.getInstance().level;
        if (level==null || player.level()!=level || player.isRemoved() || !player.isAlive() || player.isSpectator()
                || !id.equals(frame.profile().id())) return null;
        selectWorld(level);
        select(player,this);
        return forActor(player);
    }

    private T forActor(AbstractClientPlayer player) {
        T existing=actors.get(player);
        if (existing!=null) return existing;
        T fresh=create.get();
        if (fresh!=null) actors.put(player,fresh);
        return fresh;
    }

    private void tickActor(AbstractClientPlayer player,FlightProfile profile) {
        T actor=forActor(player);
        if (actor!=null) {
            var snap=player instanceof LocalPlayer local ? FlightClientState.localSnapshot(local) : FlightClientState.snapshotFor(player);
            tick.accept(actor,new FlightVisuals.Frame(player,profile,snap,0));
        }
    }

    private static void select(AbstractClientPlayer player,FlightVisualInstances<?> next) {
        var previous=ACTIVE.get(player);
        if (previous==next) return;
        if (previous!=null) previous.actors.remove(player);
        if (next==null) ACTIVE.remove(player);
        else ACTIVE.put(player,next);
    }
    private static void selectWorld(ClientLevel next) {
        if (world==next) return;
        clear(); world=next;
    }
    private static void clear() {
        REGISTERED.values().forEach(FlightVisualInstances::reset);
        ACTIVE.clear(); world=null;
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Events {
        private Events() {}
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
            if (e.phase!=TickEvent.Phase.END) return;
            var mc=Minecraft.getInstance();
            selectWorld(mc.level);
            if (mc.level==null || mc.isPaused() || REGISTERED.isEmpty()) return;
            for (AbstractClientPlayer player:mc.level.players()) {
                var profile=FlightRegistry.appearanceProfile(player);
                var controllers=profile==null ? null : REGISTERED.get(profile.id());
                select(player,controllers);
                if (controllers!=null) controllers.tickActor(player,profile);
            }
        }
        @SubscribeEvent public static void leave(EntityLeaveLevelEvent e) {
            if (e.getEntity() instanceof AbstractClientPlayer player) select(player,null);
        }
        @SubscribeEvent public static void disconnect(ClientPlayerNetworkEvent.LoggingOut e) { clear(); }
        @SubscribeEvent public static void unload(LevelEvent.Unload e) { if (e.getLevel()==world) clear(); }
    }
}
