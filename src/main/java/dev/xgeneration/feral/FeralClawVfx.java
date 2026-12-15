package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

final class FeralClawVfx {
    private record Swing(long tick, boolean right) {}
    private static final Map<ServerPlayer,Swing> LAST = new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_claw_vfx"), ()->"3", "3"::equals, "3"::equals);

    private FeralClawVfx() {}

    static void register() {
        CHANNEL.registerMessage(0, Request.class, (m,b)->{}, b->new Request(), Request::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Slash.class, Slash::encode, Slash::decode, Slash::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void request() {
        CHANNEL.sendToServer(new Request());
    }

    private record Request() {
        private static void handle(Request m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{
                if(!FeralAbility.clawsOut(p) || !p.getOffhandItem().isEmpty() || p.isUsingItem() ||
                    FeralSpin.active(p) || FeralPounce.active(p) || FeralClimb.gripping(p) ||
                    p.containerMenu!=p.inventoryMenu) return;
                long now=p.serverLevel().getGameTime();
                var last=LAST.get(p);
                if(last!=null && now>=last.tick && now-last.tick<4)return;
                boolean running=p.isSprinting();
                boolean lastRight=last!=null && last.right;
                boolean right=!lastRight;
                // Ordinary and sprint slashes share one authoritative left/right sequence.
                LAST.put(p,new Swing(now,right));
                p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),
                    SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.64f,right?1.28f:1.16f);
                p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),
                    SoundEvents.TRIDENT_THROW,SoundSource.PLAYERS,.25f,right?1.63f:1.47f);
                CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                    new Slash(p.getId(),p.getYRot(),p.getXRot(),right,running));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record Slash(int entity,float yaw,float pitch,boolean right,boolean running) {
        void encode(FriendlyByteBuf b){b.writeVarInt(entity).writeFloat(yaw).writeFloat(pitch).writeBoolean(right).writeBoolean(running);}
        static Slash decode(FriendlyByteBuf b){return new Slash(b.readVarInt(),b.readFloat(),b.readFloat(),b.readBoolean(),b.readBoolean());}
        static void handle(Slash m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralClawVfxClient.slash(m.entity,m.yaw,m.pitch,m.right,m.running));
            ctx.setPacketHandled(true);
        }
    }
}