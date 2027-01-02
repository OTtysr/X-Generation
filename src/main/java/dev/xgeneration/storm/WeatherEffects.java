package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.living.*;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.*;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class WeatherEffects {
    private static final DeferredRegister<MobEffect> EFFECTS=DeferredRegister.create(ForgeRegistries.MOB_EFFECTS,XGeneration.ID);
    private static final class Status extends MobEffect {
        Status(int color) { super(MobEffectCategory.HARMFUL,color); }
    }

    static final RegistryObject<MobEffect> ICE=EFFECTS.register("biting_frost",()->new Status(0x65eaff)
            .addAttributeModifier(Attributes.MOVEMENT_SPEED,"e161acb8-295b-45b1-9c76-e16738832c60",
                    -.65,AttributeModifier.Operation.MULTIPLY_TOTAL));
    // Keep the old registry ID on blizzard ice so saved freezes can still shatter.
    static final RegistryObject<MobEffect> CHILL=EFFECTS.register("frostbite",()->new Status(0x92dcff)
            .addAttributeModifier(Attributes.MOVEMENT_SPEED,"13670fd6-3d53-434a-973f-a3e5d27a0d59",
                    -.30,AttributeModifier.Operation.MULTIPLY_TOTAL)
            .addAttributeModifier(Attributes.ATTACK_SPEED,"1de74951-6681-42f1-804d-262a8d099d77",
                    -.20,AttributeModifier.Operation.MULTIPLY_TOTAL));
    private static final int CHILL_DURATION=2*20, CHILL_PULSE=20;
    private static final int CHILL_POINTS_PER_TIER=4, CHILL_MAX_TIER=3;
    private static final Map<LivingEntity,Chill> CHILLS=new WeakHashMap<>();
    private static final class Chill {
        final MobEffectInstance effect;
        final java.util.UUID caster;
        long normalUntil;
        int tick, progression;
        Chill(MobEffectInstance effect,java.util.UUID caster,long normalUntil) {
            this.effect=effect;
            this.caster=caster;
            this.normalUntil=normalUntil;
        }
    }

    static void chill(LivingEntity target,ServerPlayer player) {
        applyChill(target,player,true);
    }

    static void chillFromBlizzard(LivingEntity target,ServerPlayer player) {
        applyChill(target,player,false);
    }

    private static void applyChill(LivingEntity target,ServerPlayer player,boolean normalRate) {
        target.addEffect(new MobEffectInstance(CHILL.get(),CHILL_DURATION,0,false,false,true),player);
        var effect=target.getEffect(CHILL.get());
        if(effect==null) return;
        var state=CHILLS.get(target);
        if(state==null || state.effect!=effect) {
            state=new Chill(effect,player.getUUID(),Long.MIN_VALUE);
            CHILLS.put(target,state);
        }
        // Both sources refresh the same status and hit clock, but Blizzard does not extend normal growth.
        if(normalRate) state.normalUntil=target.level().getGameTime()+CHILL_DURATION;
    }

    @SubscribeEvent
    public static void chillMining(net.minecraftforge.event.entity.player.PlayerEvent.BreakSpeed event) {
        if(event.getEntity().hasEffect(CHILL.get())) event.setNewSpeed(event.getNewSpeed()*.30f);
    }

    private static void tickChill(LivingEntity target,ServerLevel level) {
        var effect=target.getEffect(CHILL.get());
        if(effect==null || !target.isAlive()) {
            if(!CHILLS.isEmpty()) CHILLS.remove(target);
            return;
        }
        var state=CHILLS.get(target);
        if(state==null || state.effect!=effect) {
            state=new Chill(effect,null,Long.MAX_VALUE);
            CHILLS.put(target,state);
        }
        int damage=1+state.progression/CHILL_POINTS_PER_TIER;
        if(state.tick%10==0) StormFx.fx(level,StormFx.Kind.RIME,target.getId(),target.position(),new Vec3(damage,0,0));
        if(++state.tick<CHILL_PULSE) return;
        state.tick=0;
        // Two normal pulses or four Blizzard-only pulses per tier, capped at two hearts per hit.
        int increase=level.getGameTime()<=state.normalUntil ? 2 : 1;
        state.progression=Math.min(CHILL_MAX_TIER*CHILL_POINTS_PER_TIER,state.progression+increase);
        Entity caster=state.caster==null?null:level.getPlayerByUUID(state.caster);
        target.hurt(caster==null?target.damageSources().magic():target.damageSources().indirectMagic(caster,caster),damage);
    }

    static final RegistryObject<MobEffect> BLEED=EFFECTS.register("wind_bleeding",()->new Status(0xbd1835));
    private static final ResourceKey<DamageType> COLD=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("storm_cold"));
    private static final ResourceKey<DamageType> BLOOD=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("storm_bleed"));
    private static final String THAW="XGenerationStormThawUntil";
    private static final int MOVEMENT_PULSE_INTERVAL=10;
    private static final int BLIZZARD_CRACK_INTERVAL=10;
    private static final Map<LivingEntity,Activity> ACTIVITY=new WeakHashMap<>();

    static void register(IEventBus bus) { EFFECTS.register(bus); }

    private static final class Activity {
        Vec3 last;
        double distance;
        int cracks;
        long coldAt, walkedAt, blizzardCrackAt;
        boolean acted;
        Activity(LivingEntity e) { last=e.position(); }
    }

    static void freeze(LivingEntity e) {
        long now=e.level().getGameTime();
        if (e.hasEffect(ICE.get()) || now<e.getPersistentData().getLong(THAW)) return;
        var effect=new MobEffectInstance(ICE.get(),-1,0,false,false,true);
        if (!e.addEffect(effect)) return;
        var state=ACTIVITY.computeIfAbsent(e,Activity::new);
        state.cracks=0;
        state.distance=0;
        state.coldAt=now+30;
        state.blizzardCrackAt=0;
        ((ServerLevel)e.level()).getChunkSource().broadcast(e,new ClientboundUpdateMobEffectPacket(e.getId(),effect));
    }

    // Shared by the right-click finishers; do not damage or replay a removed freeze.
    static boolean shatterNow(LivingEntity e) {
        return shatterNow(e,true);
    }

    static boolean shatterNow(LivingEntity e,boolean rightClickFx) {
        return shatter(e,rightClickFx);
    }

    static void crackFromBlizzard(LivingEntity e) {
        if (!(e.level() instanceof ServerLevel level) || !e.isAlive() || !e.hasEffect(ICE.get())) return;
        Activity state=ACTIVITY.computeIfAbsent(e,Activity::new);
        long now=level.getGameTime();
        if (now<state.blizzardCrackAt) return;
        state.blizzardCrackAt=now+BLIZZARD_CRACK_INTERVAL;
        if (++state.cracks>=3) shatterNow(e);
    }

    private static boolean shatter(LivingEntity e,boolean rightClickFx) {
        if (!(e.level() instanceof ServerLevel level) || !e.isAlive() || !e.removeEffect(ICE.get())) return false;
        e.getPersistentData().putLong(THAW,level.getGameTime()+60);
        if (rightClickFx) StormRightFx.emit(level,4,e.getBoundingBox().getCenter(),1.35f);
        else StormFx.burst(level,StormFx.Kind.SHATTER,e);
        level.playSound(null,e.blockPosition(),SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,1,.8f);
        hurt(e,COLD,e.getMaxHealth()*.20f);
        return true;
    }

    private static final ResourceKey<DamageType> BLADE=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("wind_blade"));
    static boolean blade(ServerPlayer p,LivingEntity victim) {
        var type=p.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(BLADE);
        Vec3 velocity=victim.getDeltaMovement();
        boolean hit=victim.hurt(new DamageSource(type,p),3);
        if (hit) victim.setDeltaMovement(velocity);
        return hit;
    }

    static void bleed(LivingEntity e) {
        e.addEffect(new MobEffectInstance(BLEED.get(),120,0,false,false,true));
        ACTIVITY.computeIfAbsent(e,Activity::new);
    }

    @SubscribeEvent
    public static void remove(MobEffectEvent.Remove event) {
        LivingEntity e=event.getEntity();
        if (event.getEffect()==ICE.get() && e.level() instanceof ServerLevel level)
            level.getChunkSource().broadcast(e,new ClientboundRemoveMobEffectPacket(e.getId(),ICE.get()));
    }

    @SubscribeEvent
    public static void jump(LivingEvent.LivingJumpEvent event) {
        var e=event.getEntity();
        if (e.hasEffect(ICE.get())) e.setDeltaMovement(e.getDeltaMovement().multiply(1,.25,1));
        action(e);
    }

    private static void action(LivingEntity e) {
        if (!e.level().isClientSide && (e.hasEffect(ICE.get()) || e.hasEffect(BLEED.get())))
            ACTIVITY.computeIfAbsent(e,Activity::new).acted=true;
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void damage(LivingDamageEvent event) {
        var source=event.getSource();
        // Neither status may feed itself or trigger the other one.
        if (event.getAmount()<=0 || source.is(COLD) || source.is(BLOOD)) return;
        action(event.getEntity());
        if (source.getEntity() instanceof LivingEntity attacker) action(attacker);
    }

    private static void hurt(LivingEntity e,ResourceKey<DamageType> key,float points) {
        var type=e.level().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(key);
        var access=(dev.xgeneration.forge.mixin.StormDamageAccessor)e;
        int cooldown=e.invulnerableTime;
        float previous=access.xgeneration$getPreviousHit();
        try {
            e.hurt(new DamageSource(type),points);
        } finally {
            e.invulnerableTime=cooldown;
            access.xgeneration$setPreviousHit(previous);
        }
    }

    @SubscribeEvent
    public static void tick(LivingEvent.LivingTickEvent event) {
        LivingEntity e=event.getEntity();
        if (!(e.level() instanceof ServerLevel level)) return;
        tickChill(e,level);
        boolean frozen=e.hasEffect(ICE.get()), bleeding=e.hasEffect(BLEED.get());
        if (!e.isAlive() || (!frozen && !bleeding)) {
            ACTIVITY.remove(e);
            return;
        }
        long now=level.getGameTime();
        Activity a=ACTIVITY.computeIfAbsent(e,Activity::new);
        boolean acted=a.acted;
        a.acted=false;
        double step=e.position().subtract(a.last).horizontalDistance();
        a.last=e.position();
        if (step>.001) a.distance+=step;
        boolean moved=step>.001 && a.distance>=.5 && now>=a.walkedAt;
        if (moved) {
            a.distance=0;
            // Wind-driven movement (including a tornado) cannot repeatedly pulse
            // bleed just because a target crosses several blocks in one tick.
            a.walkedAt=now+MOVEMENT_PULSE_INTERVAL;
        }
        if (frozen) {
            if (a.coldAt==0) a.coldAt=now+30;
            if ((acted || moved) && ++a.cracks>=3) {
                shatter(e,false);
            } else if (now>=a.coldAt) {
                a.coldAt=now+30;
                hurt(e,COLD,e.getMaxHealth()*.05f);
            }
        }
        if (bleeding && e.isAlive() && (acted || moved)) {
            hurt(e,BLOOD,2);
            StormFx.burst(level,StormFx.Kind.BLOOD,e);
        }
    }
}
