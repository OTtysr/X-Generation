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

    static final RegistryObject<MobEffect> FOG=EFFECTS.register("limited_sight",()->new Status(0xb3cce0));
    static final RegistryObject<MobEffect> ICE=EFFECTS.register("biting_frost",()->new Status(0x65eaff)
            .addAttributeModifier(Attributes.MOVEMENT_SPEED,"e161acb8-295b-45b1-9c76-e16738832c60",
                    -.65,AttributeModifier.Operation.MULTIPLY_TOTAL));
    static final RegistryObject<MobEffect> BLEED=EFFECTS.register("wind_bleeding",()->new Status(0xbd1835));
    private static final ResourceKey<DamageType> COLD=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("storm_cold"));
    private static final ResourceKey<DamageType> BLOOD=ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("storm_bleed"));
    private static final String THAW="XGenerationStormThawUntil";
    private static final Map<LivingEntity,Activity> ACTIVITY=new WeakHashMap<>();

    static void register(IEventBus bus) { EFFECTS.register(bus); }

    // 50 ticks at full strength, then open the fog smoothly to normal view.
    static void fog(LivingEntity e) {
        var old=e.getEffect(FOG.get());
        int stacks=old==null ? 0 : Math.min(7,old.getAmplifier()+1);
        e.addEffect(new MobEffectInstance(FOG.get(),110,stacks,false,false,true));
    }

    static float radius(MobEffectInstance effect,float far,float partial) {
        float initial=Math.min(far,Math.max(1,8-effect.getAmplifier()));
        float t=Math.max(0,Math.min(1,(60-effect.getDuration()+partial)/60f));
        return initial+(far-initial)*t*t;
    }

    private static final class Activity {
        Vec3 last;
        double distance;
        int cracks;
        long coldAt, walkedAt;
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
        ((ServerLevel)e.level()).getChunkSource().broadcast(e,new ClientboundUpdateMobEffectPacket(e.getId(),effect));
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
        var access=(dev.xgeneration.mixin.StormDamageAccessor)e;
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
        if (e instanceof Mob mob && mob.getTarget()!=null) {
            var fog=mob.getEffect(FOG.get());
            if (fog!=null && mob.distanceTo(mob.getTarget())>radius(fog,64,0)) {
                mob.setTarget(null);
                mob.getNavigation().stop();
            }
        }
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
            a.walkedAt=now+10;
        }
        if (frozen) {
            if (a.coldAt==0) a.coldAt=now+30;
            if ((acted || moved) && ++a.cracks>=3) {
                e.removeEffect(ICE.get());
                e.getPersistentData().putLong(THAW,now+60);
                StormFx.burst(level,StormFx.Kind.SHATTER,e);
                level.playSound(null,e.blockPosition(),SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,1,.8f);
                hurt(e,COLD,e.getMaxHealth()*.20f);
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
