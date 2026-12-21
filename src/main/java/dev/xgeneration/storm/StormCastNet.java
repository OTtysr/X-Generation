package dev.xgeneration.storm;

import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/** Server-to-client animation cues only. The server owns all casting and damage logic. */
@Mod.EventBusSubscriber(modid = "xgeneration", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class StormCastNet {
    private static final String PROTOCOL = "2";
    private static final int START = 0, HELD = 1, RELEASE = 2, CANCEL = 3;
    private static final int LEFT_START = 4, LEFT_TAP = 8;
    static final int VORTEX_ANIM_START=9, VORTEX_ANIM_HOLD=10, VORTEX_ANIM_RELEASE=11, VORTEX_ANIM_CANCEL=12;
    private static final int HEARTBEAT_TICKS = 16;
    // Weak keys and independent ledgers so ending one input never silences the other.
    private static final Map<ServerPlayer, Long> RIGHT_CUES = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> LEFT_CUES = new WeakHashMap<>();
    private static final Map<ServerPlayer, Long> VORTEX_CUES = new WeakHashMap<>();
    private static SimpleChannel channel;

    private StormCastNet() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent ignored) {
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation("xgeneration", "storm_cast"),
                () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
        channel.registerMessage(0, Motion.class, Motion::encode, Motion::decode, (msg, context) -> {
            var ctx = context.get();
            if (msg.entityId >= 0 && validPhase(msg.phase)) {
                ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.accept(msg)));
            }
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    /** Called on the logical server thread at the accepted start/hold/end transitions. */
    static void signal(ServerPlayer p, int phase) {
        if (channel == null || p == null || p.getId() < 0 || !validPhase(phase)) return;
        // A frost tap has neither an active hold nor an end phase. Keep its accepted rate
        // unchanged and leave both hold ledgers intact.
        if (phase != LEFT_TAP) {
            boolean vortex=phase>=VORTEX_ANIM_START, left=phase>=LEFT_START;
            if (!acceptTransition(p, vortex ? VORTEX_CUES : left ? LEFT_CUES : RIGHT_CUES,
                    vortex ? phase-VORTEX_ANIM_START : left ? phase-LEFT_START : phase)) return;
        }
        channel.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
                new Motion(p.serverLevel().dimension().location(), p.getId(), phase));
    }

    private static boolean acceptTransition(ServerPlayer p, Map<ServerPlayer, Long> cues, int phase) {
        long now = p.serverLevel().getGameTime();
        Long last = cues.get(p);
        switch (phase) {
            case START -> {
                if (last != null) return false;
                cues.put(p, now);
                return true;
            }
            case HELD -> {
                if (last == null || (now >= last && now - last < HEARTBEAT_TICKS)) return false;
                cues.put(p, now);
                return true;
            }
            case RELEASE, CANCEL -> { return cues.remove(p) != null; }
            default -> { return false; }
        }
    }

    private static boolean validPhase(int phase) {
        return phase >= START && phase <= VORTEX_ANIM_CANCEL;
    }

    private record Motion(ResourceLocation dimension, int entityId, int phase) {
        static void encode(Motion m, FriendlyByteBuf buf) {
            buf.writeResourceLocation(m.dimension);
            buf.writeVarInt(m.entityId);
            buf.writeByte(m.phase);
        }

        static Motion decode(FriendlyByteBuf buf) {
            return new Motion(buf.readResourceLocation(), buf.readVarInt(), buf.readUnsignedByte());
        }
    }

    private static final class Client {
        private static void accept(Motion msg) {
            var level = Minecraft.getInstance().level;
            if (level == null || !level.dimension().location().equals(msg.dimension)) return;
            if (msg.phase>=VORTEX_ANIM_START) {
                // The wind action has a separate continuous pose; packet IDs and cast timing stay unchanged.
                StormCastAnimation.receiveVortex(msg.entityId,msg.phase-VORTEX_ANIM_START);
            } else {
                StormCastAnimation.receive(msg.entityId,msg.phase);
                StormOvercastClient.accept(msg.entityId,msg.phase);
            }
        }
    }
}
