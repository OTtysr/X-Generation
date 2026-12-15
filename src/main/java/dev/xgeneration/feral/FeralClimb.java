package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

final class FeralClimb {
    static final int FRONT_HANG = 7;
    private record Grip(int until, byte mode, int pullUntil) {}
    private static final Map<ServerPlayer, Grip> GRIPS = new WeakHashMap<>();
    private static final Map<UUID, Byte> REMOTE = new HashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_climb"), () -> "4", "4"::equals, "4"::equals);

    static void register() {
        CHANNEL.registerMessage(0, Intent.class, Intent::encode, Intent::decode, Intent::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, RenderState.class, RenderState::encode, RenderState::decode, RenderState::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        MinecraftForge.EVENT_BUS.addListener(FeralClimb::tick);
        MinecraftForge.EVENT_BUS.addListener(FeralClimb::watch);
    }

    static boolean gripping(ServerPlayer p) { return GRIPS.containsKey(p); }

    static boolean canGrip(Player p) { return FeralWallMotion.wall(p)!=null; }

    static void sendIntent(int mode) { CHANNEL.sendToServer(new Intent((byte)mode)); }

    static boolean visual(Player p) { return mode(p)!=0; }

    static byte mode(Player p) { return FeralDowned.isDown(p)?0:REMOTE.getOrDefault(p.getUUID(),(byte)0); }

    static void clearClient() { REMOTE.clear(); }

    private static void stop(ServerPlayer p) {
        if (GRIPS.remove(p)!=null)
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new RenderState(p.getUUID(),(byte)0));
    }

    private static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        var until=GRIPS.get(p);
        if (until==null) return;
        if (p.tickCount>=until.until || !canGrip(p) && !(until.mode==5 && p.tickCount<until.pullUntil && !FeralDowned.isDown(p) && FeralWallMotion.eligible(p))) stop(p);
        else p.resetFallDistance();
    }

    private static void watch(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer watcher && e.getTarget() instanceof ServerPlayer p) {
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),new RenderState(p.getUUID(),GRIPS.getOrDefault(p,new Grip(0,(byte)0,0)).mode));
        }
    }

    private record Intent(byte mode) {
        void encode(FriendlyByteBuf buf) { buf.writeByte(mode); }
        static Intent decode(FriendlyByteBuf buf) { return new Intent(buf.readByte()); }
        static void handle(Intent message, java.util.function.Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            var p=ctx.getSender();
            if (p!=null) ctx.enqueueWork(() -> {
                var prior=GRIPS.get(p);
                boolean finishing=message.mode==5 && prior!=null && (prior.mode!=5 || p.tickCount<prior.pullUntil) && FeralWallMotion.eligible(p) && !FeralDowned.isDown(p);
                if (message.mode<1 || message.mode>FRONT_HANG || !canGrip(p) && !finishing) { stop(p); return; }
                int pullUntil=message.mode!=5?0:prior!=null && prior.mode==5?prior.pullUntil:p.tickCount+18;
                GRIPS.put(p,new Grip(p.tickCount+10,message.mode,pullUntil));
                p.resetFallDistance();
                if (prior==null || prior.mode!=message.mode)
                    CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),new RenderState(p.getUUID(),message.mode));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record RenderState(UUID who, byte mode) {
        void encode(FriendlyByteBuf buf) { buf.writeUUID(who); buf.writeByte(mode); }
        static RenderState decode(FriendlyByteBuf buf) { return new RenderState(buf.readUUID(),buf.readByte()); }
        static void handle(RenderState message, java.util.function.Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            ctx.enqueueWork(() -> {
                if (message.mode!=0) REMOTE.put(message.who,message.mode); else REMOTE.remove(message.who);
            });
            ctx.setPacketHandled(true);
        }
    }
}
