package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.Tag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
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
import net.threetag.palladium.power.PowerUtil;

/** Fang's own persistent stamina, independent of Wolverine's recovery reserve. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class FangEnergy {
    public static final int CAP=100, POUNCE_COST=25;
    private static final int RECOVERY_DELAY=60, RECOVERY_INTERVAL=4;
    private static final String KEY="XGenerationFangEnergy";
    private static final Map<ServerPlayer,Session> SESSIONS=new WeakHashMap<>();
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(XGeneration.id("fang_energy"),
            ()->"1","1"::equals,"1"::equals);

    private FangEnergy(){}

    private static class Session {
        long nextRecharge, resendAt;
        Snapshot last;
        Session(long now){nextRecharge=now+RECOVERY_DELAY;}
    }

    private static boolean hasPower(ServerPlayer p){return PowerUtil.hasPower(p,FangCombat.POWER);}
    private static long now(ServerPlayer p){return p.server.overworld().getGameTime();}

    // An absent value means a newly acquired power, not an empty bank.
    public static int energy(ServerPlayer p){
        if(p==null || !hasPower(p))return 0;
        var data=p.getPersistentData();
        return data.contains(KEY,Tag.TAG_ANY_NUMERIC)?Mth.clamp(data.getInt(KEY),0,CAP):CAP;
    }

    private static void write(ServerPlayer p,int amount){p.getPersistentData().putInt(KEY,Mth.clamp(amount,0,CAP));}

    /** Debit exactly once, on the server, only after launch preconditions have been accepted. */
    public static boolean spend(ServerPlayer p,int amount){
        if(p==null || p.getServer()==null || !p.getServer().isSameThread() || amount<=0 || amount>CAP
                || !hasPower(p) || !p.isAlive() || p.isSpectator() || FeralDowned.isDown(p))return false;
        int balance=energy(p);
        if(balance<amount)return false;
        write(p,balance-amount);
        long now=now(p);
        var session=SESSIONS.computeIfAbsent(p,k->new Session(now));
        session.nextRecharge=now+RECOVERY_DELAY;
        publish(p,session,balance-amount,now);
        return true;
    }

    private static void postpone(ServerPlayer p){
        if(!hasPower(p))return;
        long now=now(p);
        SESSIONS.computeIfAbsent(p,k->new Session(now)).nextRecharge=now+RECOVERY_DELAY;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void combat(LivingDamageEvent e){
        if(e.getAmount()<=0)return;
        if(e.getEntity() instanceof ServerPlayer target)postpone(target);
        if(e.getSource().getEntity() instanceof ServerPlayer attacker)postpone(attacker);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p))return;
        long now=now(p);
        if(!hasPower(p)){
            var prior=SESSIONS.remove(p);
            if(prior!=null)publish(p,prior,-1,now);
            // Keep the saved balance; removing and re-adding the power cannot refill it.
            return;
        }
        var session=SESSIONS.computeIfAbsent(p,k->new Session(now));
        int balance=energy(p);
        if(!p.getPersistentData().contains(KEY,Tag.TAG_ANY_NUMERIC))write(p,balance);
        if(!p.isAlive() || p.isSpectator()){
            session.nextRecharge=now+RECOVERY_DELAY;
            publish(p,session,-1,now);
            return;
        }
        if(FeralDowned.isDown(p) || FeralPounce.active(p) || FangFrenzy.active(p)){
            // Do not charge while a pounce or frenzy is active, or the player is down.
            session.nextRecharge=now+RECOVERY_DELAY;
        }else if(balance<CAP && now>=session.nextRecharge){
            balance++;
            write(p,balance);
            session.nextRecharge=now+RECOVERY_INTERVAL;
        }
        publish(p,session,balance,now);
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone e){
        if(!(e.getEntity() instanceof ServerPlayer to))return;
        var from=e.getOriginal().getPersistentData();
        // Preserve the bank over an actual respawn and End return; dying cannot refill it.
        if(from.contains(KEY,Tag.TAG_ANY_NUMERIC))write(to,from.getInt(KEY));
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p)SESSIONS.remove(p);
    }

    private static void publish(ServerPlayer p,Session session,int balance,long now){
        if(p.connection==null || p.isRemoved())return;
        var snapshot=new Snapshot(p.serverLevel().dimension().location(),p.getId(),p.getUUID(),balance);
        // A low-rate refresh while active catches the first valid player/world after respawn or login.
        if(snapshot.equals(session.last) && (balance<0 || now<session.resendAt))return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),snapshot);
        session.last=snapshot;
        session.resendAt=now+40;
    }

    private record Snapshot(ResourceLocation world,int actor,UUID owner,int balance){
        private void encode(FriendlyByteBuf b){b.writeResourceLocation(world).writeVarInt(actor).writeUUID(owner).writeVarInt(balance);}
        private static Snapshot decode(FriendlyByteBuf b){return new Snapshot(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readVarInt());}
        private static void handle(Snapshot msg,java.util.function.Supplier<net.minecraftforge.network.NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            if(msg.actor>=0 && msg.balance>=-1 && msg.balance<=CAP){
                ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->
                        FangEnergyHud.accept(msg.world,msg.actor,msg.owner,msg.balance)));
            }
            ctx.setPacketHandled(true);
        }
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup{
        @SubscribeEvent public static void register(FMLCommonSetupEvent event){
            event.enqueueWork(()->{CHANNEL.registerMessage(0,Snapshot.class,Snapshot::encode,Snapshot::decode,
                    Snapshot::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));});
        }
    }
}
