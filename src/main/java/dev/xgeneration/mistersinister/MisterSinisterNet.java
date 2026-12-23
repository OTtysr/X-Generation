package dev.xgeneration.mistersinister;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** 仅向本人同步六个肢体的当前生命值，供左上角 HUD 显示。 */
public final class MisterSinisterNet {
    private MisterSinisterNet() {}

    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("mister_sinister"), () -> VERSION, VERSION::equals, VERSION::equals);

    private record Sync(float[] hp) {}

    public static void register() {
        CHANNEL.registerMessage(0, Sync.class, (m, buf) -> {
            for (float value : m.hp) buf.writeFloat(value);
        }, buf -> {
            float[] hp = new float[MisterSinister.Limb.values().length];
            for (int i = 0; i < hp.length; i++) hp[i] = buf.readFloat();
            return new Sync(hp);
        }, (m, ctx) -> {
            var c = ctx.get();
            c.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                () -> () -> dev.xgeneration.mistersinister.client.MisterSinisterClient.accept(m.hp)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sync(ServerPlayer player) {
        float[] hp = new float[MisterSinister.Limb.values().length];
        for (MisterSinister.Limb limb : MisterSinister.Limb.values()) hp[limb.ordinal()] = MisterSinister.current(player, limb);
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new Sync(hp));
    }
}