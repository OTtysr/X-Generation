package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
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

/** TaCZ does not stream vanilla server motion updates; synchronize only parked or released projectiles. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoTaCZSync {
    private static final String VERSION = "1";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_tacz_motion"),
        () -> VERSION, VERSION::equals, VERSION::equals);
    private static final String CLIENT_HELD = "xgeneration:magneto_tacz_client_hold";
    private MagnetoTaCZSync() {}

    @SubscribeEvent
    public static void commonSetup(FMLCommonSetupEvent e) {
        e.enqueueWork(() -> {
            CHANNEL.registerMessage(0, State.class, State::write, State::read, State::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        });
    }

    static void publish(Projectile entity, boolean paused) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(() -> entity), new State(entity.getId(), entity.getUUID(), paused,
            entity.tickCount, entity.position(), entity.getDeltaMovement(), entity.getXRot(), entity.getYRot()));
    }

    static boolean clientPause(Projectile entity) {
        var data = entity.getPersistentData();
        if (!data.contains(CLIENT_HELD)) return false;
        entity.tickCount = data.getInt(CLIENT_HELD);
        return true;
    }

    private record State(int id, UUID uuid, boolean paused, int age, Vec3 pos, Vec3 velocity, float xRot, float yRot) {
        void write(FriendlyByteBuf out) {
            out.writeVarInt(id); out.writeUUID(uuid); out.writeBoolean(paused); out.writeVarInt(age);
            out.writeDouble(pos.x);out.writeDouble(pos.y);out.writeDouble(pos.z);
            out.writeDouble(velocity.x);out.writeDouble(velocity.y);out.writeDouble(velocity.z);
            out.writeFloat(xRot);out.writeFloat(yRot);
        }
        static State read(FriendlyByteBuf in) {
            return new State(in.readVarInt(),in.readUUID(),in.readBoolean(),in.readVarInt(),
                new Vec3(in.readDouble(),in.readDouble(),in.readDouble()),new Vec3(in.readDouble(),in.readDouble(),in.readDouble()),
                in.readFloat(),in.readFloat());
        }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.accept(this)));
            context.setPacketHandled(true);
        }
    }

    private static final class Client {
        static void accept(State msg) {
            var level = Minecraft.getInstance().level;
            if (level == null || !(level.getEntity(msg.id()) instanceof Projectile projectile)
                    || !projectile.getUUID().equals(msg.uuid()) || !MagnetoTaCZ.matches(projectile)) return;
            if (msg.paused()) projectile.getPersistentData().putInt(CLIENT_HELD,msg.age());
            else projectile.getPersistentData().remove(CLIENT_HELD);
            projectile.tickCount=msg.age();
            projectile.setPos(msg.pos().x,msg.pos().y,msg.pos().z);
            projectile.setXRot(msg.xRot()); projectile.setYRot(msg.yRot());
            projectile.xRotO=msg.xRot();projectile.yRotO=msg.yRot();
            projectile.setDeltaMovement(msg.velocity());
        }
    }
}
