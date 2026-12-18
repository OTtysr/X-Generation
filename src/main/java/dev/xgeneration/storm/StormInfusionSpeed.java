package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Normal movement while Thunder Infusion is enabled; never changes flight grants or skill movement. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class StormInfusionSpeed {
    static final float FLIGHT_FACTOR=1.20f;
    static final double MOVEMENT_BONUS=.20;
    private static final String RECEIPT="XGenerationStormInfusionFlightSpeed";
    private static final UUID MOVEMENT_ID=UUID.fromString("828b8454-ff1f-4145-a3fc-a465c70cd96a");
    private static final AttributeModifier MOVEMENT=new AttributeModifier(MOVEMENT_ID,
            "xgeneration.storm_infusion_movement",MOVEMENT_BONUS,AttributeModifier.Operation.MULTIPLY_TOTAL);
    private static final Map<ServerPlayer,Flight> FLIGHT=new WeakHashMap<>();
    private static final Flight YIELDED=new Flight(null);

    private record Speed(float base,float applied) {}
    private record Flight(Speed owned) {}

    private StormInfusionSpeed() {}

    static void update(ServerPlayer p,boolean infused) {
        if(!infused || p.isSpectator()) {
            clear(p);
            return;
        }

        // Vanilla powered flight gets its own speed; this is the normal movement attribute.
        var walk=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(walk!=null && walk.getModifier(MOVEMENT_ID)==null)walk.addTransientModifier(MOVEMENT);

        float current=p.getAbilities().getFlyingSpeed();
        var existing=FLIGHT.get(p);
        if(existing!=null) {
            if(existing.owned!=null && Float.compare(current,existing.owned.applied)!=0) {
                // Another mod changed the same scalar. Yield until the next toggle, with no tug-of-war.
                p.getPersistentData().remove(RECEIPT);
                FLIGHT.put(p,YIELDED);
            }
            return;
        }

        // A hard stop may have serialized the ability value before normal logout cleanup.
        var previous=takeReceipt(p);
        float base=previous!=null && Float.compare(current,previous.applied)==0?previous.base:current;
        float desired=base*FLIGHT_FACTOR;
        if(!valid(base) || !valid(desired) || Float.compare(base,desired)==0) {
            FLIGHT.put(p,YIELDED);
            return;
        }
        var owned=new Speed(base,desired);
        FLIGHT.put(p,new Flight(owned));
        CompoundTag receipt=new CompoundTag();
        receipt.putFloat("base",base);
        receipt.putFloat("applied",desired);
        p.getPersistentData().put(RECEIPT,receipt);
        setFlightSpeed(p,desired,true);
    }

    static void clear(ServerPlayer p) { clear(p,true); }

    private static void clear(ServerPlayer p,boolean sync) {
        var walk=p.getAttribute(Attributes.MOVEMENT_SPEED);
        if(walk!=null && walk.getModifier(MOVEMENT_ID)!=null)walk.removeModifier(MOVEMENT_ID);
        var local=FLIGHT.remove(p);
        var saved=takeReceipt(p);
        restoreIfOwned(p,local==null?saved:local.owned,sync);
    }

    private static void restoreIfOwned(ServerPlayer p,Speed speed,boolean sync) {
        if(speed!=null && Float.compare(p.getAbilities().getFlyingSpeed(),speed.applied)==0)
            setFlightSpeed(p,speed.base,sync);
    }

    private static void setFlightSpeed(ServerPlayer p,float speed,boolean sync) {
        var abilities=p.getAbilities();
        if(Float.compare(abilities.getFlyingSpeed(),speed)==0)return;
        abilities.setFlyingSpeed(speed);
        if(sync)p.onUpdateAbilities();
    }

    private static boolean valid(float speed) { return Float.isFinite(speed) && speed>=0; }

    private static Speed readReceipt(ServerPlayer p) {
        var data=p.getPersistentData();
        if(!data.contains(RECEIPT,Tag.TAG_COMPOUND))return null;
        var receipt=data.getCompound(RECEIPT);
        if(!receipt.contains("base",Tag.TAG_FLOAT) || !receipt.contains("applied",Tag.TAG_FLOAT))return null;
        float base=receipt.getFloat("base"), applied=receipt.getFloat("applied");
        return valid(base) && valid(applied)?new Speed(base,applied):null;
    }

    private static Speed takeReceipt(ServerPlayer p) {
        var result=readReceipt(p);
        p.getPersistentData().remove(RECEIPT);
        return result;
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if(event.getEntity() instanceof ServerPlayer p)clear(p);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if(event.getEntity() instanceof ServerPlayer p)clear(p,false);
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone event) {
        if(!(event.getOriginal() instanceof ServerPlayer prior)
                || !(event.getEntity() instanceof ServerPlayer next))return;
        var local=FLIGHT.get(prior);
        var inherited=local==null?readReceipt(prior):local.owned;
        clear(next);
        if(inherited!=null && Float.compare(prior.getAbilities().getFlyingSpeed(),inherited.applied)==0)
            restoreIfOwned(next,inherited,true);
        // The old player's connection may already be handing off to the replacement.
        clear(prior,false);
    }
}
