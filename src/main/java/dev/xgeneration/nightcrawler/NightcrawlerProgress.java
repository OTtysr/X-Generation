package dev.xgeneration.nightcrawler;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.util.context.DataContext;

public final class NightcrawlerProgress {
    public static final int TEAM_AT=50, CAP_AT=100, START_CAP=100, MAX_CAP=200;
    private static final String USES="xgeneration.nightcrawler_teleport_uses";
    private static final DeferredRegister<ConditionSerializer> CONDITIONS=
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final Serializer SERIALIZER=new Serializer();
    private static final Map<ServerPlayer,Integer> SHOWN=new WeakHashMap<>();
    static { CONDITIONS.register("nightcrawler_team_unlocked",()->SERIALIZER); }
    private NightcrawlerProgress(){}

    static void init(IEventBus mod){
        CONDITIONS.register(mod);
        MinecraftForge.EVENT_BUS.addListener(NightcrawlerProgress::clonePlayer);
        MinecraftForge.EVENT_BUS.addListener(NightcrawlerProgress::dimension);
    }
    public static int count(ServerPlayer p){
        return Mth.clamp(p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG).getInt(USES),0,CAP_AT);
    }
    /** Native mastery floors: 50 successful casts = level 2, 100 = level 3. */
    public static int heroXp(ServerPlayer p){return count(p)*2;}
    /** Command-only progression edit. Odd XP is retained by the cumulative XP ledger. */
    public static void setHeroXp(ServerPlayer p,int xp,boolean preserve){
        int n=Mth.clamp(xp,0,CAP_AT*2)/2;
        if(preserve)n=Math.max(count(p),n);
        put(p,n);
        invalidate(p);
        publish(p);
        NightcrawlerRush.invalidateDisplay(p);
        NightcrawlerMotion.status(p,0,NightcrawlerRush.energy(p));
    }
    public static int cap(ServerPlayer p){return capForCount(count(p));}
    public static int capForCount(int count){return count>=CAP_AT?MAX_CAP:START_CAP;}
    public static boolean team(ServerPlayer p){return count(p)>=TEAM_AT;}
    private static void put(ServerPlayer p,int amount){
        CompoundTag owner=p.getPersistentData();
        if(!owner.contains(Player.PERSISTED_NBT_TAG,Tag.TAG_COMPOUND))owner.put(Player.PERSISTED_NBT_TAG,new CompoundTag());
        owner.getCompound(Player.PERSISTED_NBT_TAG).putInt(USES,amount);
    }
    private static void clonePlayer(PlayerEvent.Clone e){
        if(e.getOriginal() instanceof ServerPlayer from&&e.getEntity() instanceof ServerPlayer to&&count(from)>0)
            put(to,count(from));
    }
    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            invalidate(p);
            NightcrawlerRush.invalidateDisplay(p);
        }
    }
    static void completed(ServerPlayer p){
        int n=count(p);
        if(n>=CAP_AT)return;
        put(p,++n);
        publish(p);
        if(n==TEAM_AT||n==CAP_AT)
            p.displayClientMessage(Component.translatable(n==TEAM_AT?"message.xgeneration.nightcrawler.team_unlocked":"message.xgeneration.nightcrawler.cap_unlocked"),true);
    }
    static void invalidate(ServerPlayer p){SHOWN.remove(p);}
    static void publish(ServerPlayer p){
        int count=count(p);
        Integer prior=SHOWN.put(p,count);
        if(prior==null||prior!=count)NightcrawlerMotion.status(p,3,count);
    }
    private static final class Serializer extends ConditionSerializer{
        @Override public Condition make(JsonObject json){
            return new Condition(){
                @Override public boolean active(DataContext context){
                    return context.getPlayer() instanceof ServerPlayer p&&team(p);
                }
                @Override public ConditionSerializer getSerializer(){return SERIALIZER;}
            };
        }
        @Override public String getDocumentationDescription(){return "Unlocks Nightcrawler's group teleport after 50 successful teleport casts.";}
    }
}