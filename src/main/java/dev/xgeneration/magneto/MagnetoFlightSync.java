package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoFlightControls;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Input carries buttons, not coordinates, velocity, level or a client-selected flight mode. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoFlightSync {
    private MagnetoFlightSync() {}
    public static final int JUMP=1, SNEAK=2, FORWARD=4, BACK=8, LEFT=16, RIGHT=32, SPRINT=64, BEGIN=128;
    private static final String VERSION="3";
    private static final SimpleChannel NET=NetworkRegistry.newSimpleChannel(XGeneration.id("magnetic_flight"),
        ()->VERSION,VERSION::equals,VERSION::equals);
    private record Keys(int mask) {}
    private record Stop() {}
    private record Neutral() {}
    public record State(ResourceLocation dim,int id,UUID actor,int mode,int rank) {
        public State(ResourceLocation dim,int id,UUID actor,int mode,boolean advanced){
            this(dim,id,actor,mode,mode==0?0:advanced?2:1);
        }
        public boolean advanced(){return rank>=2;}
    }
    @SubscribeEvent public static void setup(FMLCommonSetupEvent event) {
        event.enqueueWork(()->{
            NET.registerMessage(0,Keys.class,(m,b)->b.writeByte(m.mask),b->new Keys(b.readUnsignedByte()),(m,s)->{
                var ctx=s.get();var p=ctx.getSender();
                if(p!=null)ctx.enqueueWork(()->MagnetoFlightController.input(p,m.mask));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
            NET.registerMessage(1,Stop.class,(m,b)->{},b->new Stop(),(m,s)->{
                var ctx=s.get();var p=ctx.getSender();
                if(p!=null)ctx.enqueueWork(()->MagnetoFlightController.stopInput(p));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
            NET.registerMessage(2,State.class,(m,b)->{
                b.writeResourceLocation(m.dim);b.writeVarInt(m.id);b.writeUUID(m.actor);b.writeByte(m.mode);b.writeByte(m.rank);
            },b->new State(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readUnsignedByte(),b.readUnsignedByte()),(m,s)->{
                var ctx=s.get();
                if(m.mode<=5&&m.id>=0&&(m.mode==0?m.rank==0:m.rank>=1&&m.rank<=3))ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->MagnetoFlightControls.accept(m)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            NET.registerMessage(3,Neutral.class,(m,b)->{},b->new Neutral(),(m,s)->{
                var ctx=s.get();var p=ctx.getSender();
                if(p!=null)ctx.enqueueWork(()->MagnetoFlightController.neutral(p));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        });
    }
    public static void keys(int mask){NET.sendToServer(new Keys(mask&255));}
    public static void stop(){NET.sendToServer(new Stop());}
    public static void neutral(){NET.sendToServer(new Neutral());}
    private static State state(ServerPlayer p,int mode,int rank){
        return new State(p.level().dimension().location(),p.getId(),p.getUUID(),mode,mode==0?0:rank);
    }
    public static void publish(ServerPlayer p,int mode,int rank) {
        if(p.connection!=null)NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),state(p,mode,rank));
    }
    public static void sendTo(ServerPlayer viewer,ServerPlayer p,int mode,int rank) {
        if(viewer.connection!=null)NET.send(PacketDistributor.PLAYER.with(()->viewer),state(p,mode,rank));
    }
    public static int clientMode(Player p){return p!=null&&p.level().isClientSide?MagnetoFlightControls.mode(p):0;}
    public static int clientRank(Player p){return p!=null&&p.level().isClientSide?MagnetoFlightControls.rank(p):0;}
    public static boolean clientAdvanced(Player p){return clientRank(p)>=2;}
}