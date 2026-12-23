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

/** Ephemeral tracker-bound berth identity, never an extra projectile or a client gameplay input. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class MagnetoHeldSync {
    private static final String VERSION="1";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_held_slot"),
            ()->VERSION,VERSION::equals,VERSION::equals);
    private static final Map<Projectile,State> LINKS=new WeakHashMap<>();
    private MagnetoHeldSync() {}
    @SubscribeEvent
    public static void commonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(()->{CHANNEL.registerMessage(0,State.class,State::write,State::read,State::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));});
    }
    static void bind(Projectile p,int casterId,UUID casterUuid,int slot) {
        State s=new State(p.level().dimension().location(),p.getId(),p.getUUID(),casterId,casterUuid,slot);
        LINKS.put(p,s);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),s);
    }
    static void pulse(Projectile p) {
        if (Math.floorMod(p.level().getGameTime()+p.getId(),20)!=0) return;
        State s=LINKS.get(p);
        if(s!=null) CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),s);
    }
    static void clear(Projectile p) {
        State s=LINKS.remove(p);
        if(s!=null && !p.isRemoved()) CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->p),s.cleared());
    }
    /** A capture at ProjectileImpactEvent can be partway through a vanilla tick. Undo any
     * stale motion/rotation that native code wrote after that impact callback. */
    static void reparkAfterCapture(Projectile p) {
        State s=LINKS.get(p);
        if(s==null || p.isRemoved() || !(p.level().getEntity(s.casterId()) instanceof ServerPlayer caster)
                || !caster.getUUID().equals(s.casterUuid())) return;
        Vec3 point=MagnetoHeldLayout.slot(caster.getEyePosition(),caster.getLookAngle(),caster.getYRot(),s.slot());
        MagneticIntercept.pin(p,point,-caster.getYRot(),-caster.getXRot());
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID)
    public static class Tracking {
        @SubscribeEvent
        public static void start(PlayerEvent.StartTracking e) {
            if(e.getEntity() instanceof ServerPlayer observer && e.getTarget() instanceof Projectile p) {
                State s=LINKS.get(p);
                if(s!=null) CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),s);
            }
        }
    }
    private static final class Client {
        static void accept(State s) {
            var world=net.minecraft.client.Minecraft.getInstance().level;
            if(world!=null && world.dimension().location().equals(s.dimension()))
                MagnetoHeldClient.accept(s.id(),s.uuid(),s.casterId(),s.casterUuid(),s.slot());
        }
    }
    private record State(ResourceLocation dimension,int id,UUID uuid,int casterId,UUID casterUuid,int slot) {
        void write(FriendlyByteBuf b) { b.writeResourceLocation(dimension);b.writeVarInt(id); b.writeUUID(uuid);b.writeVarInt(casterId);b.writeUUID(casterUuid);b.writeByte(slot); }
        static State read(FriendlyByteBuf b) {return new State(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readVarInt(),b.readUUID(),b.readByte());}
        State cleared(){return new State(dimension,id,uuid,casterId,casterUuid,-1);}
        void handle(Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            if(id>0 && casterId>0 && slot>=-1 && slot<32) {
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        ()->()->Client.accept(this)));
            }
            ctx.setPacketHandled(true);
        }
    }
}
