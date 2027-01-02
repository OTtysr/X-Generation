package dev.xgeneration.magneto;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.util.context.DataContext;

/** Native mastery counters come from successful server-side skill outcomes or admin XP. Powers owns the actual unlocked marker. */
public final class MagnetoProgression {
    public static final int REFLECT_REQUIRED=4, HIT_REQUIRED=8, THIRD_RETURNS=12, THIRD_HITS=24;
    public static final String MARKER="magneto_level_two";
    private static final String DATA="xgeneration.magneto.mastery", REFLECT="returns", HIT="impacts";
    private static final DeferredRegister<ConditionSerializer> CONDITIONS=
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final Serializer MASTERED=new Serializer();
    private static final Map<ServerPlayer,Session> SESSIONS=new WeakHashMap<>();
    private static final SimpleChannel CHANNEL=NetworkRegistry.newSimpleChannel(
        XGeneration.id("magneto_mastery"),()->"1","1"::equals,"1"::equals);
    private static final Progress EMPTY=new Progress(0,0);
    static {CONDITIONS.register("magneto_mastered",()->MASTERED);}
    private MagnetoProgression() {}

    public record Progress(int returns,int impacts) {
        public Progress { returns=Math.max(0,Math.min(THIRD_RETURNS,returns)); impacts=Math.max(0,Math.min(THIRD_HITS,impacts)); }
        public boolean complete(){return returns>=REFLECT_REQUIRED && impacts>=HIT_REQUIRED;}
        public int rank(){return returns>=THIRD_RETURNS && impacts>=THIRD_HITS?3:complete()?2:1;}
        int cooldown(int base) {
            if(base<=0)return 0;
            return rank()==3?(int)Math.max(1,(base*2L+4)/5):complete()?(int)Math.max(1,(base*3L+4)/5):base;
        }
    }
    private record Receipt(ResourceLocation world,int actor,UUID owner,Progress earned) {}
    private static final class Session {
        long reflectAt=Long.MIN_VALUE,hitAt=Long.MIN_VALUE;
        Receipt sent;
    }

    static void register(IEventBus bus) {
        CONDITIONS.register(bus);
        var forge=MinecraftForge.EVENT_BUS;
        forge.addListener(MagnetoProgression::clonePlayer);
        forge.addListener(MagnetoProgression::tick);
        forge.addListener(MagnetoProgression::logout);
        forge.addListener(MagnetoProgression::dimension);
        CHANNEL.registerMessage(0,Receipt.class,(m,b)->{
            b.writeResourceLocation(m.world);b.writeVarInt(m.actor);b.writeUUID(m.owner);
            b.writeByte(m.earned.returns);b.writeByte(m.earned.impacts);
        },b->new Receipt(b.readResourceLocation(),b.readVarInt(),b.readUUID(),
            new Progress(b.readUnsignedByte(),b.readUnsignedByte())),(m,s)->{
            var ctx=s.get();
            ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(m)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static Progress progress(ServerPlayer p){
        if(p==null)return EMPTY;
        CompoundTag t=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getCompound(DATA);
        return new Progress(t.getInt(REFLECT),t.getInt(HIT));
    }
    public static int level(ServerPlayer p){return progress(p).rank();}

    /** Cumulative admin XP: each complete native mastery stage is worth 100 XP. */
    public static int heroXp(ServerPlayer p){
        var earned=progress(p);
        if(!earned.complete()){
            return Math.min(earned.returns*100/REFLECT_REQUIRED,earned.impacts*100/HIT_REQUIRED);
        }
        return 100+Math.min((earned.returns-REFLECT_REQUIRED)*100/(THIRD_RETURNS-REFLECT_REQUIRED),
            (earned.impacts-HIT_REQUIRED)*100/(THIRD_HITS-HIT_REQUIRED));
    }

    /** Translate admin XP back into the real progression requirements, without simulating skill hits. */
    public static void setHeroXp(ServerPlayer p,int xp,boolean preserve){
        if(p==null)return;
        int target=Math.max(0,Math.min(200,xp));
        // Floor each metric so fractional admin XP cannot unlock a rank ahead of its boundary.
        int returns=target<=100?target*REFLECT_REQUIRED/100
            :REFLECT_REQUIRED+(target-100)*(THIRD_RETURNS-REFLECT_REQUIRED)/100;
        int impacts=target<=100?target*HIT_REQUIRED/100
            :HIT_REQUIRED+(target-100)*(THIRD_HITS-HIT_REQUIRED)/100;
        var before=progress(p);
        var next=new Progress(preserve?Math.max(before.returns,returns):returns,
            preserve?Math.max(before.impacts,impacts):impacts);
        persist(p,next);
        if(PowerUtil.hasPower(p,MagnetoPreview.POWER_ID)){
            send(p,next,SESSIONS.computeIfAbsent(p,ignored->new Session()),true);
        }
    }

    /** Client gates use Palladium's synchronized native unlocking result, never an input packet or client-only NBT. */
    public static boolean isLevelTwo(LivingEntity e){
        if(e instanceof ServerPlayer p)return level(p)>=2 && PowerUtil.hasPower(p,MagnetoPreview.POWER_ID);
        if(!(e instanceof Player) || !e.level().isClientSide)return false;
        return PowerManager.getPowerHandler(e).map(h->h.getPowerHolders().get(MagnetoPreview.POWER_ID))
            .map(h->h.getAbilities().get(MARKER)).map(a->a.isUnlocked()).orElse(false);
    }

    public static int cooldownTicks(ServerPlayer p,int base){
        return progress(p).cooldown(base);
    }

    public static void recordIntercept(ServerPlayer p){credit(p,true);}
    public static void recordGatherHit(ServerPlayer p){credit(p,false);}
    private static void credit(ServerPlayer p,boolean reflect){
        if(p==null || !MagnetoPreview.hasMagneticPower(p))return;
        var before=progress(p);
        if(reflect?before.returns>=THIRD_RETURNS:before.impacts>=THIRD_HITS)return;
        var session=SESSIONS.computeIfAbsent(p,ignored->new Session());
        long tick=p.server.overworld().getGameTime();
        if(reflect){if(session.reflectAt==tick)return;session.reflectAt=tick;}
        else {if(session.hitAt==tick)return;session.hitAt=tick;}
        var next=new Progress(before.returns+(reflect?1:0),before.impacts+(reflect?0:1));
        persist(p,next);
        send(p,next,session,true);
        if(next.rank()==3)p.displayClientMessage(Component.translatable("ability.xgeneration.magneto.mastery_three"),true);
        else if(!before.complete() && next.complete())p.displayClientMessage(Component.translatable("message.xgeneration.magneto.mastered"),true);
    }
    private static void persist(ServerPlayer p,Progress next){
        var root=p.getPersistentData();
        var persisted=root.getCompound(Player.PERSISTED_NBT_TAG);
        var mastery=persisted.getCompound(DATA);
        mastery.putInt(REFLECT,next.returns);mastery.putInt(HIT,next.impacts);
        persisted.put(DATA,mastery);root.put(Player.PERSISTED_NBT_TAG,persisted);
    }
    private static void clonePlayer(PlayerEvent.Clone e){
        if(!(e.getEntity() instanceof ServerPlayer to))return;
        var prior=e.getOriginal().getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        if(!prior.contains(DATA,Tag.TAG_COMPOUND))return;
        var root=to.getPersistentData();var persisted=root.getCompound(Player.PERSISTED_NBT_TAG);
        persisted.put(DATA,prior.getCompound(DATA).copy());root.put(Player.PERSISTED_NBT_TAG,persisted);
    }
    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p)||p.tickCount%20!=5)return;
        if(!PowerUtil.hasPower(p,MagnetoPreview.POWER_ID)){SESSIONS.remove(p);return;}
        var session=SESSIONS.computeIfAbsent(p,ignored->new Session());
        // Retry briefly after joining/respawning, in case the early packet preceded the local avatar.
        send(p,progress(p),session,p.tickCount<50 || p.tickCount%200==5);
    }
    private static void send(ServerPlayer p,Progress earned,Session session,boolean force){
        if(p.connection==null)return;
        var msg=new Receipt(p.level().dimension().location(),p.getId(),p.getUUID(),earned);
        if(!force && msg.equals(session.sent))return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),msg);session.sent=msg;
    }
    private static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p)SESSIONS.remove(p);
    }
    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)SESSIONS.remove(p);
    }
    private static final class Serializer extends ConditionSerializer {
        public Condition make(JsonObject json){
            int required=json.has("rank")?json.get("rank").getAsInt():2;
            return new Condition(){
                public boolean active(DataContext ctx){return ctx.getPlayer() instanceof ServerPlayer p && level(p)>=required;}
                public ConditionSerializer getSerializer(){return MASTERED;}
            };
        }
        public String getDocumentationDescription(){return "Master both magnetic interception and real gathering-orb hits.";}
    }
    public static final class Client {
        private static java.lang.ref.WeakReference<Player> owner=new java.lang.ref.WeakReference<>(null);
        private static Progress last=EMPTY;
        private static void accept(Receipt m){
            var mc=net.minecraft.client.Minecraft.getInstance();var p=mc.player;
            if(p==null||p.getId()!=m.actor||!p.getUUID().equals(m.owner)||!p.level().dimension().location().equals(m.world))return;
            owner=new java.lang.ref.WeakReference<>(p);last=m.earned;
        }
        public static Progress progress(Player p){return p!=null&&p==owner.get()?last:EMPTY;}
    }
}
