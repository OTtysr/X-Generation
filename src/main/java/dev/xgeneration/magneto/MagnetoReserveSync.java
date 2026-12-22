package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import dev.xgeneration.magneto.client.MagnetoReserveClient;
import java.util.Map;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Private energy balance: only the holder gets receipt packets, never tracking players. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoReserveSync {
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("magneto_reserve"),
        ()->"1","1"::equals,"1"::equals);
    private static final Map<ServerPlayer,Session> SESSIONS=new WeakHashMap<>();
    private static final Set<ServerPlayer> DIRTY=Collections.newSetFromMap(new WeakHashMap<>());
    private static final class Session {
        Snapshot last;
        long bootstrapAt=Long.MIN_VALUE;
    }
    private MagnetoReserveSync(){}
    record Snapshot(ResourceLocation world,int actor,UUID owner,int amount,int capacity){
        boolean valid(){return world!=null && owner!=null && actor>=0 && (capacity==0||capacity==300||capacity==600) && amount>=0 && amount<=capacity;}
        void write(FriendlyByteBuf b){
            b.writeResourceLocation(world);b.writeVarInt(actor);b.writeUUID(owner);b.writeVarInt(amount);b.writeVarInt(capacity);
        }
        static Snapshot read(FriendlyByteBuf b){
            return new Snapshot(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readVarInt(),b.readVarInt());
        }
    }
    // Contains no owner, requested capacity, transfer or input; only re-sends the authenticated player's own state.
    private record Bootstrap(){}
    public static void requestOwnerSnapshot(){CHANNEL.sendToServer(new Bootstrap());}

    @Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup{
        @SubscribeEvent public static void register(FMLCommonSetupEvent event){event.enqueueWork(()->{
            CHANNEL.registerMessage(0,Snapshot.class,Snapshot::write,Snapshot::read,(msg,s)->{
                var ctx=s.get();
                if(msg.valid())ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->
                    MagnetoReserveClient.accept(msg.world,msg.actor,msg.owner,msg.amount,msg.capacity)));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
            CHANNEL.registerMessage(1,Bootstrap.class,(m,b)->{},b->new Bootstrap(),(msg,s)->{
                var ctx=s.get();ServerPlayer p=ctx.getSender();
                if(p!=null)ctx.enqueueWork(()->{
                    if(p.isRemoved() || p.server.getPlayerList().getPlayer(p.getUUID())!=p)return;
                    var session=SESSIONS.computeIfAbsent(p,k->new Session());
                    long now=p.server.overworld().getGameTime();
                    if(session.bootstrapAt!=Long.MIN_VALUE && now>=session.bootstrapAt && now-session.bootstrapAt<20)return;
                    session.bootstrapAt=now;publish(p,true);
                });
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        });}
    }

    /** Called after a real mutation of the personal bank, never for a change in orb mass. */
    static void changed(ServerPlayer p){if(p!=null)DIRTY.add(p);}

    /** Flush the owner's actual balance before broadcasting a shape change. Never derives bank from orb. */
    static void flushTransition(ServerPlayer p){
        if(p==null || p.connection==null || p.isRemoved())return;
        DIRTY.remove(p);
        publish(p,false);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void flushMutations(TickEvent.ServerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || DIRTY.isEmpty())return;
        for(ServerPlayer p:List.copyOf(DIRTY)){
            if(p.server!=e.getServer())continue;
            DIRTY.remove(p);
            if(!p.isRemoved() && p.server.getPlayerList().getPlayer(p.getUUID())==p)publish(p,false);
        }
    }

    private static void publish(ServerPlayer p,boolean force){
        if(p.connection==null)return;
        boolean enabled=MagnetoPreview.hasMagneticPower(p);
        Session session=SESSIONS.get(p);
        // People without the power do not get a permanent zero-state HUD or background packets.
        if(!enabled && session==null && !force)return;
        var snap=enabled
            ?new Snapshot(p.level().dimension().location(),p.getId(),p.getUUID(),MagneticReserve.amount(p),MagneticReserve.capacity(p))
            :new Snapshot(p.level().dimension().location(),p.getId(),p.getUUID(),0,0);
        if(!snap.valid() || !force && session!=null && snap.equals(session.last))return;
        if(session==null){session=new Session();SESSIONS.put(p,session);}
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),snap);session.last=snap;
    }
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase==TickEvent.Phase.END && e.player instanceof ServerPlayer p && (p.tickCount&1)==0)publish(p,false);
    }
    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent e){
        if(e.getEntity() instanceof ServerPlayer p)publish(p,false);
    }
    @SubscribeEvent public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p){SESSIONS.remove(p);publish(p,false);}
    }
    @SubscribeEvent public static void respawn(PlayerEvent.PlayerRespawnEvent e){
        if(e.getEntity() instanceof ServerPlayer p){SESSIONS.remove(p);publish(p,false);}
    }
    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){DIRTY.remove(p);SESSIONS.remove(p);}
    }
}
