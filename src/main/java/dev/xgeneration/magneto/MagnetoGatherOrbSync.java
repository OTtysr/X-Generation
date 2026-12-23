package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoGatherOrbClient;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Tracker-only visual state, with no C2S action or authority. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoGatherOrbSync {
    private static final String VERSION="5";
    public enum Form { CLEAR, GATHERING, HELD, SHIELD, ORB_GATHERING, BANK_WITH_ORB, SPIKES;
        public boolean emptyAllowed() { return this==GATHERING || this==ORB_GATHERING; }
        public boolean gathering() { return emptyAllowed() || this==BANK_WITH_ORB; }
    }
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_mass_orb"),
        () -> VERSION, VERSION::equals, VERSION::equals);

    private MagnetoGatherOrbSync() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            CHANNEL.registerMessage(0,State.class,State::write,State::read,State::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        });
    }

    static void publish(ServerPlayer actor,int mass,int cap,Form form,int peak) {
        State state=State.of(actor,mass,cap,form,peak);
        if (actor.connection!=null && state.valid())
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> actor),state);
    }

    static void sendTo(ServerPlayer viewer,ServerPlayer actor,int mass,int cap,Form form,int peak) {
        // A stop-tracking event can occur as the actor is moving to a different level.
        State state=new State(viewer.level().dimension().location(),actor.getId(),actor.getUUID(),mass,cap,form,peak,form==Form.SPIKES?MagnetoGatherFx.spikeSeed(actor):0);
        if (viewer.connection!=null && state.valid())
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer),state);
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID)
    public static final class Tracking {
        @SubscribeEvent public static void begin(PlayerEvent.StartTracking event) {
            if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer actor
                    && actor!=viewer && actor.serverLevel()==viewer.serverLevel())
                MagnetoGatherFx.sendCurrent(viewer,actor);
        }
        @SubscribeEvent public static void end(PlayerEvent.StopTracking event) {
            if (event.getEntity() instanceof ServerPlayer viewer && event.getTarget() instanceof ServerPlayer actor
                    && actor!=viewer && MagnetoGatherFx.hasDisplay(actor))
                sendTo(viewer,actor,0,0,Form.CLEAR,0);
        }
    }

    record State(ResourceLocation level,int id,UUID caster,int mass,int capacity,Form form,int peak,long seed) {
        static State of(ServerPlayer actor,int mass,int cap,Form form,int peak) {
            return new State(actor.level().dimension().location(),actor.getId(),actor.getUUID(),mass,cap,form,peak,form==Form.SPIKES?MagnetoGatherFx.spikeSeed(actor):0);
        }
        boolean valid() {
            if(id<0||form==null||(form!=Form.SPIKES && seed!=0))return false;
            if(form==Form.SHIELD ? peak<mass || peak>capacity : peak!=0)return false;
            return form==Form.CLEAR ? capacity==0 && mass==0
                : capacity>0 && capacity<=4096 && mass>=0 && mass<=capacity && (form!=Form.GATHERING || mass==0) && (mass>0 || form.emptyAllowed());
        }
        void write(FriendlyByteBuf buf) {
            buf.writeResourceLocation(level);buf.writeVarInt(id);buf.writeUUID(caster);
            buf.writeVarInt(mass);buf.writeVarInt(capacity);buf.writeByte(form.ordinal());buf.writeVarInt(peak);if(form==Form.SPIKES)buf.writeLong(seed);
        }
        static State read(FriendlyByteBuf buf) {
            var dimension=buf.readResourceLocation();int id=buf.readVarInt();var uuid=buf.readUUID();
            int mass=buf.readVarInt(), cap=buf.readVarInt(), kind=buf.readUnsignedByte();
            Form[] kinds=Form.values();
            Form form=kind<kinds.length?kinds[kind]:null;
            int peak=buf.readVarInt();
            return new State(dimension,id,uuid,mass,cap,form,peak,form==Form.SPIKES?buf.readLong():0);
        }
        void handle(Supplier<NetworkEvent.Context> source) {
            NetworkEvent.Context ctx=source.get();
            if (valid()) ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> {
                    var current=net.minecraft.client.Minecraft.getInstance().level;
                    if(current!=null && current.dimension().location().equals(level))
                        MagnetoGatherOrbClient.accept(id,caster,mass,capacity,form,peak,seed);
                }));
            ctx.setPacketHandled(true);
        }
    }
}
