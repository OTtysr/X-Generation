package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoHeldClient;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** One tracker lease per actual projectile. Open-space orbits only need heartbeats; server
 * corrections are sampled during morphs or at walls, never translated into duplicate entities. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoHeldSync {
    private static final String VERSION="2";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_held_slot"),
            ()->VERSION,VERSION::equals,VERSION::equals);
    private static final Map<Projectile,State> LINKS=new WeakHashMap<>();
    private MagnetoHeldSync() {}
    @SubscribeEvent public static void commonSetup(FMLCommonSetupEvent e){
        e.enqueueWork(()->{
            CHANNEL.registerMessage(0,State.class,State::write,State::read,State::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            CHANNEL.registerMessage(1,Mode.class,Mode::write,Mode::read,Mode::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        });
    }
    static void bind(Projectile p,int casterId,UUID casterUuid,int slot){
        publish(p,new State(p.level().dimension().location(),p.getId(),p.getUUID(),casterId,casterUuid,slot,
            -1,0,Vec3.ZERO,false));
    }
    static void bindOrbit(Projectile p,int casterId,UUID casterUuid,int slot,long orbitStart){
        if(!(p.level().getEntity(casterId) instanceof ServerPlayer owner)||!casterUuid.equals(owner.getUUID()))return;
        long now=p.level().getGameTime();
        Vec3 relative=p.position().subtract(owner.getEyePosition());
        boolean off=relative.distanceToSqr(MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,slot,now))>.0004;
        publish(p,new State(p.level().dimension().location(),p.getId(),p.getUUID(),casterId,casterUuid,
            slot,orbitStart,now,relative,off));
    }
    private static void publish(Projectile p,State s){
        LINKS.put(p,s);CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),s);
    }
    static void pulse(Projectile p){
        if(Math.floorMod(p.level().getGameTime()+p.getId(),20)!=0)return;
        State s=LINKS.get(p);if(s!=null)CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),s);
    }
    static void orbitFrame(Projectile p,Vec3 theoretical,Vec3 actual){
        State s=LINKS.get(p);
        if(s==null||s.epoch<0||!(p.level().getEntity(s.casterId) instanceof ServerPlayer owner))return;
        long now=p.level().getGameTime();
        boolean off=actual.distanceToSqr(theoretical)>.0004;
        State next=new State(s.dimension,s.id,s.uuid,s.casterId,s.casterUuid,s.slot,s.epoch,now,
            actual.subtract(owner.getEyePosition()),off);
        LINKS.put(p,next); // Late trackers and mid-tick re-parking always see the most recent real position.
        if(off!=s.constrained||Math.floorMod(now+p.getId(),off?2:20)==0)
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),next);
    }
    static void clear(Projectile p){
        State s=LINKS.remove(p);
        if(s!=null&&!p.isRemoved())CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),
            new State(s.dimension,s.id,s.uuid,s.casterId,s.casterUuid,-1,-1,0,Vec3.ZERO,false));
    }
    /** A capture at ProjectileImpactEvent may be partway through a native arrow tick. */
    static void reparkAfterCapture(Projectile p){
        State s=LINKS.get(p);
        if(s==null||p.isRemoved()||!(p.level().getEntity(s.casterId) instanceof ServerPlayer owner)
            ||!owner.getUUID().equals(s.casterUuid))return;
        if(s.epoch<0){
            Vec3 point=MagnetoHeldLayout.slot(owner.getEyePosition(),owner.getLookAngle(),owner.getYRot(),s.slot);
            MagneticIntercept.pin(p,point,-owner.getYRot(),-owner.getXRot());
        }else{
            Vec3 d=MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,s.slot,s.sample+.04)
                .subtract(MagnetoInterceptPattern.orbitPosition(Vec3.ZERO,s.slot,s.sample-.04));
            MagneticIntercept.pin(p,owner.getEyePosition().add(s.relative),(float)Math.toDegrees(Math.atan2(d.x,d.z)),
                (float)Math.toDegrees(Math.atan2(d.y,d.horizontalDistance())));
        }
    }
    static void sendMode(ServerPlayer owner,boolean five){
        CHANNEL.send(PacketDistributor.PLAYER.with(()->owner),new Mode(owner.getUUID(),five));
    }
    @Mod.EventBusSubscriber(modid=XGeneration.ID)
    public static class Tracking {
        @SubscribeEvent public static void start(PlayerEvent.StartTracking e){
            if(e.getEntity() instanceof ServerPlayer observer&&e.getTarget() instanceof Projectile p){
                State s=LINKS.get(p);if(s!=null)CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),s);
            }
        }
    }
    private record Mode(UUID player,boolean five){
        void write(FriendlyByteBuf b){b.writeUUID(player);b.writeBoolean(five);}
        static Mode read(FriendlyByteBuf b){return new Mode(b.readUUID(),b.readBoolean());}
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                ()->()->MagnetoHeldClient.acceptMode(player,five)));ctx.setPacketHandled(true);
        }
    }
    private record State(ResourceLocation dimension,int id,UUID uuid,int casterId,UUID casterUuid,int slot,
                        long epoch,long sample,Vec3 relative,boolean constrained){
        void write(FriendlyByteBuf b){
            b.writeResourceLocation(dimension);b.writeVarInt(id);b.writeUUID(uuid);b.writeVarInt(casterId);
            b.writeUUID(casterUuid);b.writeByte(slot);b.writeBoolean(epoch>=0);
            if(epoch>=0){
                b.writeVarLong(epoch);b.writeVarLong(sample);b.writeFloat((float)relative.x);
                b.writeFloat((float)relative.y);b.writeFloat((float)relative.z);b.writeBoolean(constrained);
            }
        }
        static State read(FriendlyByteBuf b){
            var dimension=b.readResourceLocation();int id=b.readVarInt();var uuid=b.readUUID();
            int owner=b.readVarInt();var ownerUuid=b.readUUID();int slot=b.readByte();
            return b.readBoolean()?new State(dimension,id,uuid,owner,ownerUuid,slot,b.readVarLong(),b.readVarLong(),
                new Vec3(b.readFloat(),b.readFloat(),b.readFloat()),b.readBoolean()):
                new State(dimension,id,uuid,owner,ownerUuid,slot,-1,0,Vec3.ZERO,false);
        }
        void handle(Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            if(id>0&&casterId>0&&slot>=-1&&slot<32&&relative.lengthSqr()<256)
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(this)));
            ctx.setPacketHandled(true);
        }
    }
    private static final class Client{
        static void accept(State s){
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=null&&level.dimension().location().equals(s.dimension))
                MagnetoHeldClient.accept(s.id,s.uuid,s.casterId,s.casterUuid,s.slot,s.epoch,s.sample,s.relative,s.constrained);
        }
    }
}
