package dev.xgeneration.feral;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;

final class FeralRecovery {
    // Four quanta per displayed point; a burst costs half of the full bar.
    static final int UNITS_PER_POINT=4, CAP=12*UNITS_PER_POINT;
    private static final int KILL_GAIN=12, BURST_COST=CAP / 2, BURST_HEALS=8, BURST_STEP=3, PASSIVE_STEP=20, RECHARGE_STEP=80;
    private static final String ENERGY="XGenerationFeralRecovery";
    private static final Map<ServerPlayer, State> STATES=new WeakHashMap<>();

    private FeralRecovery(){}

    static void register(){
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,FeralRecovery::kill);
        MinecraftForge.EVENT_BUS.addListener(FeralRecovery::tick);
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,FeralRecovery::combat);
    }

    static int energy(ServerPlayer p){return Mth.clamp(p.getPersistentData().getInt(ENERGY),0,CAP);}

    static boolean active(ServerPlayer p){var s=STATES.get(p);return s!=null && s.burstLeft>0;}

    static boolean spend(ServerPlayer p,int amount){
        int current=energy(p);
        if(amount<=0 || current<amount)return false;
        charge(p,current-amount);
        p.displayClientMessage(Component.translatable("message.xgeneration.feral.energy.spent",amount/UNITS_PER_POINT),true);
        postponeRecharge(p);
        return true;
    }

    private static void charge(ServerPlayer p,int amount){
        p.getPersistentData().putInt(ENERGY,Mth.clamp(amount,0,CAP));
    }

    private static void kill(LivingDeathEvent event){
        if(!(event.getEntity() instanceof Enemy) || !(event.getSource().getEntity() instanceof ServerPlayer p)
            || !p.isAlive() || p.isSpectator() || !FeralImplants.hasPower(p))return;
        charge(p,energy(p)+KILL_GAIN);
    }

    private static void combat(LivingDamageEvent event){
        if(event.getAmount()<=0)return;
        if(event.getEntity() instanceof ServerPlayer target) postponeRecharge(target);
        if(event.getSource().getEntity() instanceof ServerPlayer attacker) postponeRecharge(attacker);
    }

    private static void postponeRecharge(ServerPlayer p){
        if(FeralImplants.hasPower(p))
            STATES.computeIfAbsent(p,k->new State()).nextEnergy=p.tickCount+RECHARGE_STEP;
    }

    static void burst(ServerPlayer p){
        if(FeralDowned.isDown(p))return;
        var s=STATES.computeIfAbsent(p,k->new State());
        if(s.burstLeft>0)return;
        if(p.getHealth()>=p.getMaxHealth()){notice(p,"full");return;}
        int available=energy(p);
        if(available<BURST_COST){notice(p,"empty");return;}
        charge(p,available-BURST_COST);
        s.burstLeft=BURST_HEALS;
        s.nextBurst=p.tickCount+BURST_STEP;
    }

    static void deferPassive(ServerPlayer p,int ticks){
        var state=STATES.computeIfAbsent(p,k->new State());
        state.nextPassive=Math.max(state.nextPassive,p.tickCount+ticks);
    }

    private static void tick(TickEvent.PlayerTickEvent event){
        if(event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p))return;
        boolean hasPower=FeralImplants.hasPower(p);
        if(!hasPower || !p.isAlive() || p.isSpectator()){
            if(STATES.remove(p)!=null)FeralImplants.syncRecovery(p,-1,false);
            if(!hasPower && p.tickCount>40)p.getPersistentData().remove(ENERGY);
            return;
        }
        var s=STATES.computeIfAbsent(p,k->new State());
        int e=energy(p);
        if(FeralDowned.isDown(p)){
            s.burstLeft=0;
            s.nextPassive=p.tickCount+PASSIVE_STEP;
            s.nextEnergy=p.tickCount+RECHARGE_STEP;
            if(s.sent!=e || s.sentActive){FeralImplants.syncRecovery(p,e,false);s.sent=e;s.sentActive=false;}
            return;
        }
        if(p.getHealth()>=p.getMaxHealth())s.burstLeft=0;
        if(s.burstLeft>0){
            s.nextEnergy=p.tickCount+RECHARGE_STEP;
            if(p.tickCount>=s.nextBurst){
                s.nextBurst=p.tickCount+BURST_STEP;
                p.heal(1f);
                if(p.getHealth()>=p.getMaxHealth())s.burstLeft=0;
                else s.burstLeft--;
            }
            s.nextPassive=p.tickCount+PASSIVE_STEP;
        }else if(p.getHealth()<p.getMaxHealth()){
            if(s.nextPassive==0)s.nextPassive=p.tickCount+PASSIVE_STEP;
            if(p.tickCount>=s.nextPassive){
                p.heal(1f);
                s.nextPassive=p.tickCount+PASSIVE_STEP;
            }
        }else s.nextPassive=0;
        boolean healing=s.burstLeft>0;
        if(!healing){
            if(s.nextEnergy==0)s.nextEnergy=p.tickCount+RECHARGE_STEP;
            if(p.tickCount>=s.nextEnergy){
                if(e<CAP){e=Math.min(CAP,e+4);charge(p,e);}
                s.nextEnergy=p.tickCount+RECHARGE_STEP;
            }
        }
        if(s.sent!=e || s.sentActive!=healing){
            FeralImplants.syncRecovery(p,e,healing);
            s.sent=e;
            s.sentActive=healing;
        }
    }

    private static void notice(ServerPlayer p,String key){
        p.displayClientMessage(Component.translatable("message.xgeneration.feral.recovery."+key),true);
    }

    private static final class State{
        int sent=-1,nextBurst,burstLeft,nextPassive,nextEnergy;
        boolean sentActive;
    }
}
