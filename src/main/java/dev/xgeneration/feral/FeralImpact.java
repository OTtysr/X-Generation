package dev.xgeneration.feral;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;

/** The still-unhealed portion of missing HP attributable to a fall. */
final class FeralImpact {
    private static final String FALL="XGenerationFeralFallHP", TOTAL="XGenerationFeralWoundHP";
    private static final Map<UUID,Float> VISIBLE=new HashMap<>();

    static void register(){
        var bus=MinecraftForge.EVENT_BUS;
        bus.addListener(EventPriority.LOWEST,FeralImpact::damage);
        bus.addListener(FeralImpact::tick);
        bus.addListener(FeralImpact::tracking);
        bus.addListener(FeralImpact::login);
        bus.addListener(FeralImpact::respawn);
        bus.addListener(FeralImpact::dimension);
    }

    static float fall(ServerPlayer p){return p.getPersistentData().getFloat(FALL);}
    static float visual(UUID p){return VISIBLE.getOrDefault(p,0f);}
    static void syncClient(UUID p,float amount){if(amount>0)VISIBLE.put(p,amount);else VISIBLE.remove(p);}
    static void clearClient(){VISIBLE.clear();}
    static float otherMissing(float total,float fall){return Math.max(0,total-Math.max(0,fall));}

    private static void set(ServerPlayer p,float fall,float total){
        var tag=p.getPersistentData();
        float prior=fall(p);
        if(fall<.015f){fall=0;tag.remove(FALL);tag.remove(TOTAL);}
        else {tag.putFloat(FALL,fall);tag.putFloat(TOTAL,total);}
        if(Math.abs(prior-fall)>.001f)FeralImplants.syncImpact(p,fall);
    }

    private static void update(ServerPlayer p,float missing){
        float f=fall(p);
        if(f<=0)return;
        if(!FeralImplants.hasPower(p)){set(p,0,0);return;}
        float expected=p.getPersistentData().getFloat(TOTAL);
        if(missing<expected && expected>0)f*=missing/expected;
        set(p,Math.min(f,missing),missing);
    }

    private static void damage(LivingDamageEvent e){
        if(!(e.getEntity() instanceof ServerPlayer p) || !FeralImplants.hasPower(p) || !(e.getAmount()>0))return;
        float missing=Math.max(0,p.getMaxHealth()-p.getHealth());
        update(p,missing);
        float loss=Math.min(p.getHealth(),e.getAmount());
        boolean fall=e.getSource().is(DamageTypeTags.IS_FALL) && !e.getSource().is(DamageTypes.STALAGMITE);
        set(p,fall(p)+(fall?loss:0),missing+loss);
    }

    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase==TickEvent.Phase.END && e.player instanceof ServerPlayer p && p.isAlive() && fall(p)>0)
            update(p,Math.max(0,p.getMaxHealth()-p.getHealth()));
    }
    private static void tracking(PlayerEvent.StartTracking e){
        if(e.getEntity() instanceof ServerPlayer w && e.getTarget() instanceof ServerPlayer p)
            FeralImplants.sendImpact(w,p,fall(p));
    }
    private static void login(PlayerEvent.PlayerLoggedInEvent e){
        if(e.getEntity() instanceof ServerPlayer p)FeralImplants.syncImpact(p,fall(p));
    }
    private static void respawn(PlayerEvent.PlayerRespawnEvent e){
        if(e.getEntity() instanceof ServerPlayer p){set(p,0,0);FeralImplants.syncImpact(p,0);}
    }
    private static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)FeralImplants.syncImpact(p,fall(p));
    }
}