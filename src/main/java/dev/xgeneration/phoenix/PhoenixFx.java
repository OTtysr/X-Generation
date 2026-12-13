package dev.xgeneration.phoenix;

import dev.xgeneration.XGeneration;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.Optional;
import java.util.List;
import java.util.function.Supplier;

/** Visual-only cues reconstructed locally. No client packet changes skill results. */
final class PhoenixFx {
    enum Kind {
        SPACE, LOCK, STEP, CONTROL, THROW, IMPACT, ENMITY, SHIELD, REFLECT,
        CHAIN, FIRE, COLLAPSE, INWARD, DESCENT, FORM, REBIRTH, CLEAR, CONTROL_CLEAR, VISUAL
    }
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("phoenix_fx"),()->"3","3"::equals,"3"::equals);
    static void register(){
        CHANNEL.registerMessage(0,Cue.class,Cue::write,Cue::read,Cue::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    static boolean finite(Vec3 v){return Double.isFinite(v.x)&&Double.isFinite(v.y)&&Double.isFinite(v.z);}
    static void point(ServerPlayer p,Kind type,Vec3 at,double size){send(p,type,at,at,size,0);}
    static void track(ServerPlayer p,Kind type,int hold){send(p,type,p.position(),p.position(),1,hold);}
    static void send(ServerPlayer p,Kind type,Vec3 a,Vec3 b,double size,int hold){
        send(p,type,a,b,size,hold,List.of());
    }
    static void send(ServerPlayer p,Kind type,Vec3 a,Vec3 b,double size,int hold,List<Integer> targets){
        if(!finite(a)||!finite(b)||!Double.isFinite(size))return;
        var level=p.serverLevel();
        Cue c=new Cue(type,level.dimension().location(),p.getId(),a,b,(float)Math.max(.1,Math.min(196,size)),Math.max(0,Math.min(1200,hold)),List.copyOf(targets));
        Vec3 middle=a.lerp(b,.5);
        double radius=Math.min(220,Math.max(112,size+36));
        for(var player:level.players())
            if(player.connection!=null&&(player==p||player.distanceToSqr(middle)<=radius*radius))
                CHANNEL.send(PacketDistributor.PLAYER.with(()->player),c);
    }
    static void fromMob(net.minecraft.world.entity.LivingEntity mob,Kind kind,Vec3 a,Vec3 b,double size,int hold,List<Integer> targets){
        if(!(mob.level() instanceof net.minecraft.server.level.ServerLevel level)||!finite(a)||!finite(b)||!Double.isFinite(size))return;
        Cue cue=new Cue(kind,level.dimension().location(),mob.getId(),a,b,(float)Math.max(.1,Math.min(32,size)),Math.max(0,Math.min(100,hold)),List.copyOf(targets));
        Vec3 middle=a.lerp(b,.5);
        for(var player:level.players())if(player.connection!=null&&player.distanceToSqr(middle)<=80*80)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->player),cue);
    }
    record Cue(Kind kind,ResourceLocation dim,int entity,Vec3 a,Vec3 b,float size,int hold,List<Integer> targets){
        Cue(Kind k,ResourceLocation d,int id,Vec3 a,Vec3 b,float s,int h){this(k,d,id,a,b,s,h,List.of());}
        void write(FriendlyByteBuf b0){
            b0.writeEnum(kind).writeResourceLocation(dim).writeVarInt(entity);
            point(b0,a);point(b0,b);b0.writeFloat(size);b0.writeVarInt(hold);b0.writeCollection(targets,FriendlyByteBuf::writeVarInt);
        }
        static Cue read(FriendlyByteBuf b){
            return new Cue(b.readEnum(Kind.class),b.readResourceLocation(),b.readVarInt(),
                new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),new Vec3(b.readDouble(),b.readDouble(),b.readDouble()),
                b.readFloat(),b.readVarInt(),List.copyOf(b.readCollection(FriendlyByteBuf.limitValue(java.util.ArrayList::new,96),FriendlyByteBuf::readVarInt)));
        }
        private static void point(FriendlyByteBuf b,Vec3 a){b.writeDouble(a.x).writeDouble(a.y).writeDouble(a.z);}
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->{
                PhoenixEffects.receive(this);
            }));
            ctx.setPacketHandled(true);
        }
    }
}
