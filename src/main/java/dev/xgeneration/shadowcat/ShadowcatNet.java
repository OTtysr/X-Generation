package dev.xgeneration.shadowcat;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** The client reports button edges, never a movement, stamina, destination or passenger. */
public final class ShadowcatNet {
    private ShadowcatNet() {}
    private static final String VERSION="6";
    private static final int BASE_STAMINA=100, MAX_SYNC_STAMINA=200;
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("shadowcat"),()->VERSION,VERSION::equals,VERSION::equals);
    private record Input(byte action,int request) {}
    private record Changed(int actor, UUID uuid, net.minecraft.resources.ResourceLocation dimension, byte mode, int request) {}
    private record Meter(int energy,int progress) {}
    public static void register() {
        CHANNEL.registerMessage(0,Input.class,(m,b)->{
            b.writeByte(m.action);
            if(m.action==2||m.action==3)b.writeInt(m.request);
            else if(m.action==5)b.writeByte(m.request);
            else if(m.action==6)b.writeVarInt(m.request);
        },b->{
            byte action=b.readByte();
            int value=switch(action){case 2,3->b.readInt();case 5->b.readByte();case 6->b.readVarInt();default->0;};
            return new Input(action,value);
        },(m,ctx)->{
            var c=ctx.get();var p=c.getSender();
            if(p!=null)c.enqueueWork(()->{switch(m.action) {
                case 0 -> Shadowcat.input(p,false); case 1 -> Shadowcat.input(p,true); case 2 -> Shadowcat.start(p,m.request);
                case 3 -> Shadowcat.latch(p,m.request);case 4 -> Shadowcat.cancel(p);
                case 5 -> {if(m.request>=-1&&m.request<=2)ShadowcatDive.serverIntent(p,m.request);}
                case 6 -> {if(m.request>=0)ShadowcatPassenger.click(p,m.request);}
                default -> { }
            }});
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Changed.class,(m,b)->{
            b.writeVarInt(m.actor);b.writeUUID(m.uuid);b.writeResourceLocation(m.dimension);b.writeByte(m.mode);b.writeInt(m.request);
        },b->new Changed(b.readVarInt(),b.readUUID(),b.readResourceLocation(),b.readByte(),b.readInt()),(m,ctx)->{
            var c=ctx.get();c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.changed(m)));
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2,Meter.class,(m,b)->{b.writeByte(m.energy);b.writeVarInt(m.progress);},
            b->new Meter(b.readUnsignedByte(),b.readVarInt()),(m,ctx)->{
                var c=ctx.get();c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.meter(m)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    public static void sendStart(){sendStart(0);}
    public static void sendStart(int request){CHANNEL.sendToServer(new Input((byte)2,request));}
    public static void sendInput(boolean held){CHANNEL.sendToServer(new Input((byte)(held?1:0),0));}
    public static void sendLatch(int request){CHANNEL.sendToServer(new Input((byte)3,request));}
    public static void sendCancel(){CHANNEL.sendToServer(new Input((byte)4,0));}
    /** Direction intents only; server derives eligibility, velocity and final collision. */
    public static void sendVertical(int keys){
        if(keys>=-1&&keys<=2)CHANNEL.sendToServer(new Input((byte)5,keys));
    }
    /** Report a native use-key edge with its picked player, not claimed reach or consent. */
    public static void sendGrabClick(int target){
        if(target>=0)CHANNEL.sendToServer(new Input((byte)6,target));
    }
    public static boolean clientOwnedPhase(Player p){
        if(!p.level().isClientSide)return false;
        byte mode=Client.mode(p);return mode==Shadowcat.HOLD||mode==Shadowcat.TOGGLE;
    }
    private static Changed packet(ServerPlayer p,byte mode,int request) {
        return new Changed(p.getId(),p.getUUID(),p.level().dimension().location(),mode,request);
    }
    static void phase(ServerPlayer p,byte mode){phase(p,mode,0);}
    static void phase(ServerPlayer p,byte mode,int request) {
        // The token acknowledges a client's button edge only; it never affects authority/eligibility.
        // Render watchers only need mode. The owner alone receives its input token.
        if(request!=0){
            CHANNEL.send(PacketDistributor.PLAYER.with(()->p),packet(p,mode,request));
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),packet(p,mode,0));
        }else CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),packet(p,mode,0));
    }
    static void track(ServerPlayer viewer,ServerPlayer p,byte mode){
        CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),packet(p,mode,0));
    }
    static void meter(ServerPlayer p,int energy,int progress) {
        // Meter uses one unsigned byte; both tier capacities fit without a wire change.
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Meter(stamina(energy),progress));
    }
    private static int stamina(int energy){return Math.max(0,Math.min(MAX_SYNC_STAMINA,energy));}
    public static boolean clientActive(Player p){return p.level().isClientSide&&Client.mode(p)!=Shadowcat.OFF;}
    public static boolean clientToggled(Player p){return p.level().isClientSide&&Client.mode(p)==Shadowcat.TOGGLE;}
    public static int clientPhaseRequest(Player p){return p.level().isClientSide?Client.request(p):0;}
    public static int clientPhaseStarts(Player p){return p.level().isClientSide?Client.starts(p):0;}
    public static int clientProgress(Player p){return p.level().isClientSide?Client.progress(p):0;}
    public static int clientEnergy(Player p){return p.level().isClientSide?Client.energy(p):0;}
    private static final class Client {
        private static final Map<UUID,Changed> ACTIVE=new HashMap<>();
        private static Level world;
        private static Meter lastMeter=new Meter(BASE_STAMINA,0);
        private static int starts;
        static void ensure(Level level){
            if(world!=level){world=level;ACTIVE.clear();lastMeter=new Meter(BASE_STAMINA,0);starts=0;}
        }
        static void changed(Changed m){
            var mc=net.minecraft.client.Minecraft.getInstance();
            var level=mc.level;ensure(level);
            if(level==null||!level.dimension().location().equals(m.dimension))return;
            var previous=m.mode!=Shadowcat.OFF?ACTIVE.put(m.uuid,m):ACTIVE.remove(m.uuid);
            if(m.mode!=Shadowcat.OFF&&m.mode!=Shadowcat.RECOVERY&&mc.player!=null&&
                m.actor==mc.player.getId()&&m.uuid.equals(mc.player.getUUID())&&
                (previous==null||previous.actor!=m.actor||previous.request!=m.request))starts++;
        }
        static byte mode(Player p){
            ensure(p.level());var state=ACTIVE.get(p.getUUID());
            return state!=null&&state.actor==p.getId()?state.mode:Shadowcat.OFF;
        }
        static void meter(Meter m){
            ensure(net.minecraft.client.Minecraft.getInstance().level);
            // Publish stamina and the progression that selects its cap together.
            lastMeter=new Meter(stamina(m.energy),Math.max(0,Math.min(ShadowcatProgress.REQUIRED,m.progress)));
        }
        static int request(Player p){
            ensure(p.level());var state=ACTIVE.get(p.getUUID());return state!=null&&state.actor==p.getId()?state.request:0;
        }
        static int starts(Player p){ensure(p.level());return starts;}
        static int progress(Player p){ensure(p.level());return lastMeter.progress;}
        static int energy(Player p){ensure(p.level());return lastMeter.energy;}
    }
}
