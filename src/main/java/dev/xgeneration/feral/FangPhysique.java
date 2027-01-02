package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import dev.xgeneration.beast.Beast;
import dev.xgeneration.beast.BeastHuman;
import dev.xgeneration.colossus.Colossus;
import dev.xgeneration.hulk.GammaPower;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

/** Fang's natural physique and its server-approved, space-safe collision size. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class FangPhysique {
    public static final float WIDTH=1.10f, HEIGHT=1.10f;
    public static final float BODY_X=1.13f, BODY_Z=1.10f;
    public static final float ARM_X=1.22f, ARM_Z=1.25f, ARM_SPREAD=.53f;
    public static final float LEG_X=1.13f, LEG_Z=1.12f, LEG_SPREAD=.18f;
    public static final float HEAD_X=.94f, HEAD_Y=.96f, HEAD_Z=.96f;

    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("fang_physique"),
            ()->"1","1"::equals,"1"::equals);
    private static final Map<ServerPlayer,State> SERVER=new WeakHashMap<>();
    private static final Map<Player,Boolean> CLIENT=new WeakHashMap<>();
    private static final class State {
        ServerLevel world;
        boolean sized;
        int nextTry, resend;
        State(ServerLevel world){this.world=world;}
    }

    private FangPhysique(){}

    private static boolean otherForm(Player p){
        return GammaPower.getProgress(p)>0 || Colossus.form(p,1)>0 || Beast.powered(p) || BeastHuman.active(p);
    }

    public static boolean appearance(Player p){
        return p!=null && (!(p instanceof ServerPlayer server)||server.gameMode!=null) && p.isAlive() && !p.isSpectator()
                && (PowerUtil.hasPower(p,FangCombat.POWER)||SuperpowerUtil.getSuperpowerIds(p).contains(FangCombat.POWER))
                && FangProgression.isLevelTwo(p)
                && !otherForm(p);
    }

    /** Only the accepted server flag controls physical size; local collision guesses don't grow players. */
    public static boolean sized(Player p){
        // Forge fires Size during Entity construction, before even ServerPlayer.gameMode exists.
        // A new player cannot have an accepted Fang state yet; check that first on either side.
        if(p==null)return false;
        if(p instanceof ServerPlayer server){
            var state=SERVER.get(server);
            if(state==null||!state.sized||server.gameMode==null||state.world!=server.serverLevel())return false;
        }else if(!CLIENT.containsKey(p))return false;
        return p.isAlive() && !p.isSpectator() && !otherForm(p);
    }

    private static EntityDimensions target(Player p){
        return p.getDimensions(p.getPose()).scale(WIDTH,HEIGHT);
    }

    private static boolean fits(ServerPlayer p){
        return !p.level().getBlockCollisions(p,target(p).makeBoundingBox(p.position()).deflate(.001)).iterator().hasNext();
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p))return;
        boolean wanted=appearance(p);
        State state=SERVER.get(p);
        if(!wanted&&state==null)return;
        if(state==null){state=new State(p.serverLevel());SERVER.put(p,state);}
        boolean moved=state.world!=p.serverLevel();
        if(moved){state.world=p.serverLevel();state.nextTry=0;}
        boolean accepted=state.sized;
        if(!wanted)accepted=false;
        else if(state.sized || moved || p.tickCount>=state.nextTry){
            accepted=fits(p);
            if(!accepted)state.nextTry=p.tickCount+10;
        }
        if(state.sized&&accepted&&!matchesTarget(p)){
            // A later pose/mod sizing event may have superseded the previous snapshot.
            accepted=false;state.nextTry=p.tickCount+20;
        }
        if(accepted!=state.sized || moved){
            state.sized=accepted;
            p.refreshDimensions();
            // Another mod can own the Size event. Do not claim a stacked expansion if it was not applied.
            if(state.sized){
                if(!matchesTarget(p)){
                    state.sized=false;state.nextTry=p.tickCount+20;
                    p.refreshDimensions();
                }
            }
            publish(p,state);
        }else if(wanted && p.tickCount>=state.resend){
            // Late tracking or a local player replacement can recover without a dependency on packet ordering.
            publish(p,state);
        }
        if(!wanted)SERVER.remove(p);
    }

    private static boolean matchesTarget(Player p){
        var dims=target(p);
        return Math.abs(p.getBbWidth()-dims.width)<=.002f && Math.abs(p.getBbHeight()-dims.height)<=.002f;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void size(EntityEvent.Size e){
        if(!(e.getEntity() instanceof Player p)||!sized(p))return;
        var base=p.getDimensions(e.getPose());
        var current=e.getNewSize();
        // Never multiply the bounds of an independently transformed character or custom mod size.
        if(Math.abs(current.width-base.width)>.0001f || Math.abs(current.height-base.height)>.0001f)return;
        e.setNewSize(current.scale(WIDTH,HEIGHT));
        e.setNewEyeHeight(e.getNewEyeHeight()*HEIGHT);
    }

    private static Sync snapshot(ServerPlayer p,boolean sized){
        return new Sync(p.serverLevel().dimension().location(),p.getId(),p.getUUID(),sized);
    }

    private static void publish(ServerPlayer p,State state){
        if(p.connection!=null&&!p.isRemoved()){
            CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),snapshot(p,state.sized));
            state.resend=p.tickCount+40;
        }
    }

    @SubscribeEvent
    public static void tracking(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer p)
            CHANNEL.send(PacketDistributor.PLAYER.with(()->viewer),snapshot(p,sized(p)));
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p)SERVER.remove(p);
    }

    static void receive(Player p,boolean accepted){
        boolean old=CLIENT.containsKey(p);
        if(accepted)CLIENT.put(p,Boolean.TRUE);else CLIENT.remove(p);
        if(old!=accepted || accepted&&sized(p)&&!matchesTarget(p))p.refreshDimensions();
    }

    static void clearClient(){CLIENT.clear();}

    private record Sync(ResourceLocation world,int actor,UUID owner,boolean sized){
        void encode(FriendlyByteBuf b){b.writeResourceLocation(world).writeVarInt(actor).writeUUID(owner).writeBoolean(sized);}
        static Sync decode(FriendlyByteBuf b){return new Sync(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readBoolean());}
        static void handle(Sync msg,java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            if(msg.actor>=0)ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->
                    FangPhysiqueClient.accept(msg.world,msg.actor,msg.owner,msg.sized)));
            ctx.setPacketHandled(true);
        }
    }

    /** Explicit startup registration follows FeralClawVfx/FeralPounce before Forge locks networking. */
    static void register(){
        CHANNEL.registerMessage(0,Sync.class,Sync::encode,Sync::decode,Sync::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
}
