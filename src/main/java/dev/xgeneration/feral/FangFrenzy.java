package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.ability.AbilityInstance;

/** Fang's temporary frenzy, independent of Wolverine and the normal four-hit claw combo. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class FangFrenzy {
    public static final int COST=30, DURATION=160, COOLDOWN=400;
    private static final String READY="XGenerationFangFrenzyReady";
    private static final Map<ServerPlayer,Run> ACTIVE=new WeakHashMap<>();
    private static final Map<ServerPlayer,AbilityInstance> ENTRIES=new WeakHashMap<>();
    private static final Map<ServerPlayer,Hit> HITS=new WeakHashMap<>();

    private static final AttributeModifier MOVE=new AttributeModifier(
            UUID.fromString("65fff8c2-785f-4bce-9f6d-7dcb68721f50"),"Fang frenzy speed",.25,AttributeModifier.Operation.MULTIPLY_TOTAL);
    private static final AttributeModifier ATTACK=new AttributeModifier(
            UUID.fromString("d8208c4f-ff5e-4c77-868b-bb5a2408ba3c"),"Fang frenzy attack speed",.25,AttributeModifier.Operation.MULTIPLY_TOTAL);

    private record Run(ServerLevel world,long until,AbilityInstance ability) {}
    private static final class Hit {
        final LivingEntity target;
        final DamageSource source;
        final boolean pounce;
        boolean consumed;
        Hit(LivingEntity target,DamageSource source,boolean pounce){
            this.target=target;this.source=source;this.pounce=pounce;
        }
    }

    private FangFrenzy(){}

    private static long now(ServerPlayer p){return p.server.overworld().getGameTime();}

    private static boolean valid(ServerPlayer p){
        return p!=null && !p.isRemoved() && !p.isSleeping() && FangCombat.canSlash(p)
                && !dev.xgeneration.storm.StormParalysis.active(p);
    }

    public static boolean active(ServerPlayer p){
        if(p==null)return false;
        var run=ACTIVE.get(p);
        return run!=null && run.world==p.serverLevel() && now(p)<run.until && valid(p);
    }

    public static int remaining(ServerPlayer p){
        return active(p)?(int)(ACTIVE.get(p).until-now(p)):0;
    }

    public static int cooldown(ServerPlayer p){
        return p==null?0:(int)Math.max(0,Math.min(COOLDOWN,p.getPersistentData().getLong(READY)-now(p)));
    }

    static boolean canActivate(ServerPlayer p){
        return valid(p) && !FeralPounce.active(p) && !active(p) && cooldown(p)==0
                && p.containerMenu==p.inventoryMenu && FangEnergy.energy(p)>=COST;
    }

    static boolean start(ServerPlayer p,AbilityInstance ability){
        if(!"berserk".equals(ability.id) || !ability.isUnlocked() || !canActivate(p) || !FangEnergy.spend(p,COST))return false;
        long time=now(p);
        // This NBT is just the recovery deadline: a reconnect or power regrant can't renew a spent cast.
        p.getPersistentData().putLong(READY,time+COOLDOWN);
        ACTIVE.put(p,new Run(p.serverLevel(),time+DURATION,ability));
        ENTRIES.put(p,ability);
        modifiers(p,true);
        ability.startActivationTimer(p,DURATION);
        ability.startCooldown(p,COOLDOWN);
        var world=p.serverLevel();
        boolean lv2=FangProgression.isLevelTwo(p);
        world.playSound(null,p.blockPosition(),SoundEvents.WOLF_GROWL,SoundSource.PLAYERS,1.0f,lv2?.55f:.65f);
        world.playSound(null,p.blockPosition(),SoundEvents.RAVAGER_ROAR,SoundSource.PLAYERS,0.45f,lv2?1.2f:1.35f);
        world.sendParticles(new DustParticleOptions(new org.joml.Vector3f(.78f,.10f,.05f),lv2?1.25f:1.0f),
                p.getX(),p.getY()+p.getBbHeight()*.64,p.getZ(),lv2?22:15,.38,.42,.38,.05);
        FangProgression.sendFrenzyStart(p,lv2);
        return true;
    }

    static void bind(ServerPlayer p,AbilityInstance ability){
        if(ENTRIES.put(p,ability)==ability)return;
        var run=ACTIVE.get(p);
        if(run!=null && run.ability!=ability)stop(p);
        int left=cooldown(p);
        if(left>0 && ability.cooldown<left)ability.startCooldown(p,left);
    }

    static void tick(ServerPlayer p){
        if(active(p))modifiers(p,true);
        else if(ACTIVE.containsKey(p))stop(p);
        else modifiers(p,false);
        if(!PowerUtil.hasPower(p,FangCombat.POWER))ENTRIES.remove(p);
    }

    private static void modifiers(ServerPlayer p,boolean add){
        modify(p,Attributes.MOVEMENT_SPEED,MOVE,add);
        modify(p,Attributes.ATTACK_SPEED,ATTACK,add);
    }

    private static void modify(ServerPlayer p,Attribute attribute,AttributeModifier modifier,boolean add){
        var instance=p.getAttribute(attribute);
        if(instance==null)return;
        boolean present=instance.hasModifier(modifier);
        if(add && !present)instance.addTransientModifier(modifier);
        else if(!add && present)instance.removeModifier(modifier);
    }

    private static void stop(ServerPlayer p){
        var run=ACTIVE.remove(p);
        modifiers(p,false);
        if(run!=null && p.connection!=null && !p.isRemoved() && PowerUtil.hasPower(p,FangCombat.POWER)
                && ENTRIES.get(p)==run.ability)run.ability.startActivationTimer(p,0);
    }

    /** Marker scoped to the existing primary hurt call, so sweep and other superhero abilities don't earn extra healing. */
    public static boolean primaryHit(Player actor,Entity target,DamageSource source,BooleanSupplier attack){
        if(!(actor instanceof ServerPlayer p) || !(target instanceof LivingEntity victim)
                || !eligibleHit(p,victim,source))return attack.getAsBoolean();
        var marker=new Hit(victim,source,false);
        var previous=HITS.put(p,marker);
        try{return attack.getAsBoolean();}
        finally{restore(p,previous);}
    }

    // Return the original pounce's heal amount scaled by level, plus frenzy bonus only when its exact positive damage event was seen.
    static int pounceHit(ServerPlayer p,LivingEntity target,DamageSource source,float amount){
        boolean lv2=FangProgression.isLevelTwo(p);
        int baseHeal=FangProgression.pounceLifesteal(p,false);
        int frenzyHeal=FangProgression.pounceLifesteal(p,true);
        if(!eligibleHit(p,target,source)){
            boolean landed=target.hurt(source,amount);
            if(landed)FangProgression.recordProgress(p,3);
            return landed?baseHeal:0;
        }
        var marker=new Hit(target,source,true);
        var previous=HITS.put(p,marker);
        try{
            boolean landed=target.hurt(source,amount);
            if(landed){
                FangProgression.recordProgress(p,3);
                if(marker.consumed)FangProgression.sendFrenzyHit(p,lv2,true);
            }
            return landed?(marker.consumed?frenzyHeal:baseHeal):0;
        }finally{restore(p,previous);}
    }

    private static void restore(ServerPlayer p,Hit previous){
        if(previous==null)HITS.remove(p);
        else HITS.put(p,previous);
    }

    private static boolean eligibleHit(ServerPlayer p,LivingEntity target,DamageSource source){
        return active(p) && source.is(DamageTypes.PLAYER_ATTACK)
                && source.getEntity()==p && source.getDirectEntity()==p
                && FeralPounce.validTarget(p,target) && !p.isAlliedTo(target) && target.isAttackable()
                && !(target instanceof ArmorStand) && (!(target instanceof Player other) || !other.isCreative());
    }

    // Called from the existing lowest-priority positive LivingDamageEvent handler.
    static boolean consumeHeal(ServerPlayer p,LivingEntity target,DamageSource source){
        var hit=HITS.get(p);
        if(hit==null || hit.consumed || hit.target!=target || hit.source!=source || !eligibleHit(p,target,source))return false;
        hit.consumed=true;
        return !hit.pounce;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST,receiveCanceled=true)
    public static void death(LivingDeathEvent e){
        if(e.getEntity() instanceof ServerPlayer p && (!e.isCanceled() || FeralDowned.isDown(p)))stop(p);
    }

    @SubscribeEvent
    public static void dimension(PlayerEvent.PlayerChangedDimensionEvent e){
        if(e.getEntity() instanceof ServerPlayer p)stop(p);
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent e){
        if(e.getEntity() instanceof ServerPlayer p){
            stop(p);ENTRIES.remove(p);HITS.remove(p);
        }
    }

    @SubscribeEvent
    public static void clonePlayer(PlayerEvent.Clone e){
        if(!(e.getEntity() instanceof ServerPlayer next))return;
        var old=e.getOriginal().getPersistentData();
        if(old.contains(READY,Tag.TAG_ANY_NUMERIC))next.getPersistentData().putLong(READY,old.getLong(READY));
        modifiers(next,false);
    }
}
