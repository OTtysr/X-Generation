package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** Persistent, server-recorded Storm mastery. The wire format is only an owner-facing receipt. */
@Mod.EventBusSubscriber(modid=XGeneration.ID, bus=Mod.EventBusSubscriber.Bus.FORGE)
public final class StormProgression {
    static final int FLIGHT_SECONDS=90, FLIGHT_TICKS=FLIGHT_SECONDS*20, WIND_HITS=24, LIGHTNING_HITS=24;
    static final int OVERLOAD_POINTS=50, SPARKING_TICKS=60*20;
    private static final String KEY="xgeneration.storm.mastery", FLIGHT="flight", WIND="wind", LIGHTNING="lightning";
    private static final String OVERLOAD="overload", SPARKING="sparking";
    private static final double MIN_STEP_SQR=.028*.028, MAX_STEP_SQR=3.2*3.2;
    private static final String VERSION="2";
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
            XGeneration.id("storm_mastery"),()->VERSION,VERSION::equals,VERSION::equals);
    private static final WeakHashMap<ServerPlayer,Session> SESSIONS=new WeakHashMap<>();
    private static final Progress EMPTY=new Progress(0,0,0,0,false);
    private static final Overflow NO_OVERFLOW=new Overflow(0,false);

    private StormProgression() {}

    record Progress(int flight,int wind,int lightning,double overload,boolean sparkingUnlocked) {
        boolean complete() { return flight>=FLIGHT_TICKS && wind>=WIND_HITS && lightning>=LIGHTNING_HITS; }

        int level() { return !complete() ? 1 : sparkingUnlocked ? 3 : 2; }
        int seconds() { return flight/20; }
        int overflowPoints() { return (int)Math.floor(overload); }
    }

    record Overflow(double accepted,boolean sparked) {}

    private record Receipt(ResourceLocation dimension,UUID owner,int id,Progress progress) {}

    private static final class Session {
        Level flightLevel;
        Vec3 flightPos;
        long flightAt=Long.MIN_VALUE, windAt=Long.MIN_VALUE, lightningAt=Long.MIN_VALUE;
        Progress sent;
    }

    public static boolean isLevelTwo(Player p) { return p!=null && progress(p).complete(); }

    public static boolean levelOne(Player p) { return !isLevelTwo(p); }

    public static boolean isLevelThree(Player p) { return level(p)==3; }

    public static int level(Player p) { return progress(p).level(); }

    static Progress progress(Player p) {
        if (p==null) return EMPTY;
        if (p.level().isClientSide) return Client.progress(p);
        CompoundTag stats=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(KEY);
        return checked(stats.getInt(FLIGHT),stats.getInt(WIND),stats.getInt(LIGHTNING),
                stats.getDouble(OVERLOAD),stats.getBoolean(SPARKING));
    }

    /** Cumulative, native mastery XP for the administrative hero XP command. */
    public static int heroXp(ServerPlayer p) {
        return cumulativeXp(progress(p));
    }

    static int cumulativeXp(Progress current) {
        if (current.complete()) {
            if (current.sparkingUnlocked) return 200;
            return 100+(int)Math.floor(current.overload*100.0/OVERLOAD_POINTS);
        }
        // All three challenges are required: do not average away a missing challenge.
        return Math.min(current.flight*100/FLIGHT_TICKS,
                Math.min(current.wind*100/WIND_HITS,current.lightning*100/LIGHTNING_HITS));
    }

    /**
     * Map the command onto real saved counters, not a second mastery system. An additive
     * award must not erase progress the player has already earned in another challenge.
     * Exact awards permit administrative demotion. Mastery itself never starts Sparking.
     */
    public static void setHeroXp(ServerPlayer p,int xp,boolean preserve) {
        if (p==null) return;
        Progress before=progress(p);
        int target=Mth.clamp(xp,0,200);
        if (preserve) target=Math.max(target,cumulativeXp(before));
        int first=Math.min(100,target);
        // Ceiling keeps each discrete challenge at or above the requested XP. The
        // 1800-tick flight meter can represent each exact first-stage percentage.
        int flight=(first*FLIGHT_TICKS+99)/100;
        int wind=(first*WIND_HITS+99)/100;
        int lightning=(first*LIGHTNING_HITS+99)/100;
        boolean unlocked=target==200;
        double overload=target>=100 && !unlocked ? (target-100)*OVERLOAD_POINTS/100.0 : 0;
        if (preserve) {
            flight=Math.max(flight,before.flight);
            wind=Math.max(wind,before.wind);
            lightning=Math.max(lightning,before.lightning);
            // Lv3 players can still charge a repeat Sparking cycle; don't erase it on add.
            if (before.complete() && (!unlocked || before.sparkingUnlocked))
                overload=Math.max(overload,before.overload);
        }
        var root=p.getPersistentData();
        CompoundTag persisted=root.getCompound(Player.PERSISTED_NBT_TAG),stats=persisted.getCompound(KEY);
        stats.putInt(FLIGHT,flight);
        stats.putInt(WIND,wind);
        stats.putInt(LIGHTNING,lightning);
        stats.putBoolean(SPARKING,unlocked);
        if (overload>0) stats.putDouble(OVERLOAD,overload);
        else stats.remove(OVERLOAD);
        persisted.put(KEY,stats);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
        Session session=SESSIONS.get(p);
        if (session!=null) session.sent=null; // refresh through the normal owner packet next tick
    }

    private static Progress checked(int flight,int wind,int lightning,double overload,boolean unlocked) {
        boolean eligible=flight>=FLIGHT_TICKS && wind>=WIND_HITS && lightning>=LIGHTNING_HITS;
        double safe=eligible && Double.isFinite(overload) && overload>=0 && overload<OVERLOAD_POINTS ? overload : 0;
        return new Progress(Mth.clamp(flight,0,FLIGHT_TICKS),Mth.clamp(wind,0,WIND_HITS),
                Mth.clamp(lightning,0,LIGHTNING_HITS),safe,eligible && unlocked);
    }

    /** Called only by the authorized cloud-transfer path after the ordinary bar has accepted its share. */
    static Overflow recordCloudOverflow(ServerPlayer caster,double offered) {
        if (!Double.isFinite(offered) || offered<=0) return NO_OVERFLOW;
        var root=caster.getPersistentData();
        CompoundTag persisted=root.getCompound(Player.PERSISTED_NBT_TAG),stats=persisted.getCompound(KEY);
        Progress before=checked(stats.getInt(FLIGHT),stats.getInt(WIND),stats.getInt(LIGHTNING),
                stats.getDouble(OVERLOAD),stats.getBoolean(SPARKING));
        if (!before.complete()) return NO_OVERFLOW;
        double need=OVERLOAD_POINTS-before.overload;
        double accepted=Math.min(offered,need);
        double total=before.overload+accepted;
        // A final fractional sum may round to the exact cap even when offered is a fraction below need.
        boolean sparked=accepted>=need || total>=OVERLOAD_POINTS;
        if (sparked) {
            stats.putBoolean(SPARKING,true);
            stats.remove(OVERLOAD);
        } else stats.putDouble(OVERLOAD,total);
        persisted.put(KEY,stats);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
        return new Overflow(accepted,sparked);
    }

    /** Report once per server tick while a Storm-owned flight lease is powered and not hovering. */
    public static void recordFlight(ServerPlayer p,boolean activelyFlying) {
        if (p==null) return;
        Session s=SESSIONS.computeIfAbsent(p,key->new Session());
        long now=p.level().getGameTime();
        if (!activelyFlying || !p.isAlive() || p.onGround() || p.isPassenger() || p.isFallFlying()
                || p.isCreative() || p.isSpectator() || !Storm.powered(p)) {
            s.flightPos=null;
            s.flightLevel=null;
            s.flightAt=Long.MIN_VALUE;
            return;
        }
        if (s.flightLevel==p.level() && s.flightAt==now) return;
        Vec3 at=p.position();
        if (s.flightLevel==p.level() && s.flightAt==now-1 && s.flightPos!=null) {
            double step=s.flightPos.distanceToSqr(at);
            if (step>=MIN_STEP_SQR && step<=MAX_STEP_SQR) increment(p,FLIGHT,FLIGHT_TICKS);
        }
        s.flightLevel=p.level();
        s.flightAt=now;
        s.flightPos=at;
    }

    /** One successful wind attack input, never one entry per target. */
    public static void recordWind(ServerPlayer p) {
        if (p==null || !Storm.powered(p)) return;
        Session s=SESSIONS.computeIfAbsent(p,key->new Session());
        long now=p.level().getGameTime();
        if (s.windAt==now) return;
        s.windAt=now;
        increment(p,WIND,WIND_HITS);
    }

    /** One paid lightning pulse that actually damages a valid target, including conductive paths. */
    public static void recordLightning(ServerPlayer p) {
        if (p==null || !Storm.powered(p)) return;
        Session s=SESSIONS.computeIfAbsent(p,key->new Session());
        long now=p.level().getGameTime();
        if (s.lightningAt==now) return;
        s.lightningAt=now;
        increment(p,LIGHTNING,LIGHTNING_HITS);
    }

    private static void increment(ServerPlayer player,String key,int cap) {
        var root=player.getPersistentData();
        CompoundTag persisted=root.getCompound(Player.PERSISTED_NBT_TAG);
        CompoundTag stats=persisted.getCompound(KEY);
        int value=Math.max(0,stats.getInt(key));
        if (value>=cap) return;
        stats.putInt(key,value+1);
        persisted.put(KEY,stats);
        root.put(Player.PERSISTED_NBT_TAG,persisted);
    }

    @SubscribeEvent
    public static void retainedAfterClone(PlayerEvent.Clone event) {
        if (!(event.getEntity() instanceof ServerPlayer)) return;
        CompoundTag old=event.getOriginal().getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if (!old.contains(KEY,Tag.TAG_COMPOUND)) return;
        CompoundTag data=event.getEntity().getPersistentData();
        CompoundTag persisted=data.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.put(KEY,old.getCompound(KEY).copy());
        data.put(Player.PERSISTED_NBT_TAG,persisted);
    }

    @SubscribeEvent
    public static void ownerSync(TickEvent.PlayerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)
                || p.connection==null || !Storm.powered(p)) return;
        // Round the HUD sample to displayed seconds, but save every actual flying tick.
        Progress full=progress(p);
        Progress shown=new Progress(full.seconds()*20,full.wind,full.lightning,full.overflowPoints(),full.sparkingUnlocked);
        Session s=SESSIONS.computeIfAbsent(p,key->new Session());
        if (shown.equals(s.sent) && p.tickCount%100!=0) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),
                new Receipt(p.level().dimension().location(),p.getUUID(),p.getId(),shown));
        s.sent=shown;
    }

    @SubscribeEvent
    public static void changedLevel(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) SESSIONS.remove(p);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) SESSIONS.remove(p);
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID, bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void setup(FMLCommonSetupEvent event) {
            CHANNEL.registerMessage(0,Receipt.class,(msg,buf)->{
                buf.writeResourceLocation(msg.dimension);
                buf.writeUUID(msg.owner);
                buf.writeVarInt(msg.id);
                buf.writeVarInt(msg.progress.flight);
                buf.writeVarInt(msg.progress.wind);
                buf.writeVarInt(msg.progress.lightning);
                buf.writeByte(msg.progress.overflowPoints());
                buf.writeBoolean(msg.progress.sparkingUnlocked);
            },buf->new Receipt(buf.readResourceLocation(),buf.readUUID(),buf.readVarInt(),
                    checked(buf.readVarInt(),buf.readVarInt(),buf.readVarInt(),buf.readUnsignedByte(),buf.readBoolean())),(msg,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(msg)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        }
    }

    private static final class Client {
        private static Level world;
        private static Player owner;
        private static Progress last=EMPTY;

        static void accept(Receipt receipt) {
            var mc=net.minecraft.client.Minecraft.getInstance();
            var p=mc.player;
            if (p==null || mc.level==null || p.getId()!=receipt.id || !p.getUUID().equals(receipt.owner)
                    || !mc.level.dimension().location().equals(receipt.dimension)) return;
            world=mc.level;
            owner=p;
            last=receipt.progress;
        }

        static Progress progress(Player actor) {
            return actor==owner && actor.level()==world ? last : EMPTY;
        }
    }
}
