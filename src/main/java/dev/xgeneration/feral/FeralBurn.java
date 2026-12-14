package dev.xgeneration.feral;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;

final class FeralBurn {
    private static final String HEAT = "XGenerationFeralBurn";
    private static final Map<ServerPlayer, State> SERVER = new WeakHashMap<>();
    private static final Map<UUID, View> CLIENT = new HashMap<>();
    private static final long FLINCH_TIME = 480_000_000L;
    private static final class State { int nextImpact, lastFire; }
    private record View(int heat, long recentHit) {}

    static void register() {
        var bus=MinecraftForge.EVENT_BUS;
        bus.addListener(EventPriority.LOWEST,FeralBurn::damage);
        bus.addListener(EventPriority.HIGH,FeralBurn::death);
        bus.addListener(EventPriority.LOWEST,FeralBurn::heal);
        bus.addListener(FeralBurn::tick);
        bus.addListener(FeralBurn::track);
        bus.addListener(FeralBurn::login);
        bus.addListener(FeralBurn::respawn);
    }

    static int heat(ServerPlayer p) { return p.getPersistentData().getInt(HEAT); }

    static int visualHeat(UUID id) {
        var v=CLIENT.get(id);
        return v==null?0:v.heat;
    }

    static float hit(UUID id) {
        var v=CLIENT.get(id);
        return v==null?0:Math.max(0,1-(System.nanoTime()-v.recentHit)/(float)FLINCH_TIME);
    }

    static void receive(UUID id,int heat,boolean hit) {
        var old=CLIENT.get(id);
        long recent=hit?System.nanoTime():old==null?0:old.recentHit;
        if(heat==0 && recent==0)CLIENT.remove(id);
        else CLIENT.put(id,new View(heat,recent));
    }

    static void clearClient() { CLIENT.clear(); }

    private static boolean fire(DamageSource source) {
        return source.is(DamageTypeTags.IS_FIRE) || source.is(DamageTypes.LAVA) || source.is(DamageTypes.HOT_FLOOR);
    }

    private static void set(ServerPlayer p, int value, boolean impact) {
        int next=Math.max(0,Math.min(100,value));
        if(next==heat(p) && !impact)return;
        if(next==0)p.getPersistentData().remove(HEAT); else p.getPersistentData().putInt(HEAT,next);
        FeralImplants.syncBurn(p,next,impact);
    }

    private static void damage(LivingDamageEvent e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || !FeralImplants.hasPower(p) || e.getAmount()<=0)return;
        if(fire(e.getSource())){
            SERVER.computeIfAbsent(p,k->new State()).lastFire=p.tickCount;
            // Small fires can be out-healed; standing in lava injures tissue faster than passive healing can replace it.
            int added=e.getSource().is(DamageTypes.LAVA)?Math.round(e.getAmount()*6+10):Math.round(e.getAmount()*4+2);
            set(p,heat(p)+added,true);
        }
    }

    private static void death(LivingDeathEvent e) {
        if(e.getEntity() instanceof ServerPlayer p && FeralImplants.hasPower(p)
            && (e.getSource().is(DamageTypes.LAVA) || (p.isInLava() && fire(e.getSource())))) {
            SERVER.computeIfAbsent(p,k->new State()).lastFire=p.tickCount;
            set(p,100,true);
        }
    }

    static void downedHit(ServerPlayer p,DamageSource source,float amount) {
        if(amount<=0)return;
        var s=SERVER.computeIfAbsent(p,k->new State());
        if(p.tickCount<s.nextImpact)return;
        s.nextImpact=p.tickCount+(fire(source)?12:7);
        if(fire(source)){
            s.lastFire=p.tickCount;
            set(p,heat(p)+(source.is(DamageTypes.LAVA)?23:8),true);
        } else {
            set(p,heat(p),true);
        }
    }

    private static void heal(LivingHealEvent e) {
        if(!(e.getEntity() instanceof ServerPlayer p) || FeralDowned.isDown(p)
            || !FeralImplants.hasPower(p) || !Float.isFinite(e.getAmount()))return;
        float restored=Math.min(e.getAmount(),p.getMaxHealth()-p.getHealth());
        if(restored>0)set(p,heat(p)-Math.round(restored*6),false);
    }

    static void externalAid(ServerPlayer p,float amount) {
        if(!p.isInLava())set(p,heat(p)-Math.round(Math.min(amount,20f)*5),false);
    }

    private static void tick(TickEvent.PlayerTickEvent e) {
        if(e.phase!=TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)
            || !p.isAlive() || heat(p)==0)return;
        if(!FeralImplants.hasPower(p)){set(p,0,false);return;}
        var s=SERVER.get(p);
        if(!p.isInLava() && !p.isOnFire() && (s==null || p.tickCount-s.lastFire>=16) && p.tickCount%8==0)
            set(p,heat(p)-(FeralDowned.isDown(p)?3:2),false);
    }

    private static void track(PlayerEvent.StartTracking e) {
        if(e.getEntity() instanceof ServerPlayer viewer && e.getTarget() instanceof ServerPlayer target)
            FeralImplants.sendBurn(viewer,target,heat(target));
    }

    private static void login(PlayerEvent.PlayerLoggedInEvent e) {
        if(e.getEntity() instanceof ServerPlayer p) FeralImplants.syncBurn(p,heat(p),false);
    }

    private static void respawn(PlayerEvent.PlayerRespawnEvent e) {
        if(e.getEntity() instanceof ServerPlayer p) FeralImplants.syncBurn(p,0,false);
    }
}
