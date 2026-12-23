package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoSpikeClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Server-authoritative cosmetic snapshots only. Never accepts targets, mass, hits or coordinates from a client. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoSpikeSync {
    private static final int MAX=32,VIEW=48;
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_spike_fx"),
        ()->"1","1"::equals,"1"::equals);
    public enum Kind{LAUNCH,STEP,PIERCE,STOP,BLOCK,CANCEL}
    public record Cue(Kind kind,int volleyId,UUID caster,int casterId,int index,int count,int mass,
                      Vec3 previous,Vec3 current,Vec3 direction){
        public boolean valid(){
            if(kind==null||volleyId<=0||caster==null||casterId<0||count<1||count>5||index<0||index>=count
                ||mass<1||mass>120||!pos(previous)||!pos(current)||direction==null)return false;
            double d=direction.lengthSqr();
            return d>.98&&d<1.02&&previous.distanceToSqr(current)<=3*3;
        }
        private static boolean pos(Vec3 p){return p!=null&&Math.abs(p.x)<=3.01e7&&Math.abs(p.y)<=3.01e7&&Math.abs(p.z)<=3.01e7;}
        private void write(FriendlyByteBuf b){
            b.writeByte(kind.ordinal());b.writeVarInt(volleyId);b.writeUUID(caster);b.writeVarInt(casterId);
            b.writeByte(index);b.writeByte(count);b.writeByte(mass);
            b.writeDouble(previous.x);b.writeDouble(previous.y);b.writeDouble(previous.z);
            b.writeDouble(current.x);b.writeDouble(current.y);b.writeDouble(current.z);
            b.writeFloat((float)direction.x);b.writeFloat((float)direction.y);b.writeFloat((float)direction.z);
        }
        private static Cue read(FriendlyByteBuf b){
            int k=b.readUnsignedByte();var kinds=Kind.values();
            return new Cue(k<kinds.length?kinds[k]:null,b.readVarInt(),b.readUUID(),b.readVarInt(),b.readUnsignedByte(),
                b.readUnsignedByte(),b.readUnsignedByte(),new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),
                new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),new Vec3(b.readFloat(),b.readFloat(),b.readFloat()));
        }
    }
    public record Frame(ResourceLocation dimension,List<Cue> cues){
        public Frame{cues=List.copyOf(cues);}
        void write(FriendlyByteBuf b){
            if(cues.isEmpty()||cues.size()>MAX)throw new IllegalArgumentException("Magneto spike frame bound");
            b.writeResourceLocation(dimension);b.writeByte(cues.size());for(Cue c:cues)c.write(b);
        }
        static Frame read(FriendlyByteBuf b){
            var dim=b.readResourceLocation();int n=b.readUnsignedByte();
            if(n<1||n>MAX)throw new IllegalArgumentException("Magneto spike frame bound");
            var list=new ArrayList<Cue>(n);
            for(int i=0;i<n;i++){Cue c=Cue.read(b);if(c.valid())list.add(c);}
            return new Frame(dim,List.copyOf(list));
        }
    }
    static void send(ServerLevel world,List<Cue> cues){
        if(cues.isEmpty())return;
        for(var p:world.players()){
            if(p.connection==null)continue;
            var near=cues.stream().filter(c->c.valid()&&(c.previous.distanceToSqr(p.position())<=VIEW*VIEW
                ||c.current.distanceToSqr(p.position())<=VIEW*VIEW)).limit(MAX).toList();
            if(!near.isEmpty())CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Frame(world.dimension().location(),near));
        }
    }
    @SubscribeEvent public static void setup(FMLCommonSetupEvent event){event.enqueueWork(()->{
        CHANNEL.registerMessage(0,Frame.class,Frame::write,Frame::read,(msg,s)->{
            var ctx=s.get();ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->{
                var level=net.minecraft.client.Minecraft.getInstance().level;
                if(level!=null&&level.dimension().location().equals(msg.dimension())&&!msg.cues().isEmpty())MagnetoSpikeClient.accept(msg);
            }));ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));});}
    private MagnetoSpikeSync(){}
}
