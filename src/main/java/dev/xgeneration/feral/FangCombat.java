package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.threetag.palladium.power.ability.AbilityUtil;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class FangCombat extends Ability {
    public static final net.minecraft.resources.ResourceLocation POWER = XGeneration.id("fang");
    private static final Map<ServerPlayer, Integer> LAST_HURT = new WeakHashMap<>();

    private static final net.minecraft.core.particles.DustParticleOptions FRENZY_BLOOD =
            new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.76f, 0.04f, 0.05f), 1.15f);
    private static final net.minecraft.core.particles.DustParticleOptions ROAR_WAVE =
            new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.92f, 0.56f, 0.18f), 1.35f);

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void damaged(net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (event.getAmount() <= 0) return;
        if (event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                && event.getSource().getDirectEntity() instanceof ServerPlayer attacker && canSlash(attacker)) {
            boolean secondary=FeralClawSweep.secondary(attacker,event.getEntity(),event.getSource());
            boolean bonus=FangFrenzy.consumeHeal(attacker,event.getEntity(),event.getSource());
            boolean lv2=FangProgression.isLevelTwo(attacker);
            // Pounce handles its own heal exactly once, using the damage marker consumed above.
            if(!secondary&&!FeralPounce.active(attacker)){
                attacker.heal(FangProgression.lifesteal(attacker,bonus));
                FangProgression.recordProgress(attacker,bonus?2:1);
                var victim=event.getEntity();
                var world=attacker.serverLevel();
                if(bonus){
                    // 二技能嗜血狂暴开启后的攻击手感反馈：重撕裂音效 + 血雾爆散 + 客户端震动/顿挫
                    world.playSound(null,victim.getX(),victim.getY()+victim.getBbHeight()*0.55,victim.getZ(),
                            SoundEvents.PLAYER_ATTACK_CRIT,SoundSource.PLAYERS,0.85f,lv2?0.88f:0.96f);
                    world.playSound(null,victim.getX(),victim.getY()+victim.getBbHeight()*0.55,victim.getZ(),
                            SoundEvents.TRIDENT_HIT,SoundSource.PLAYERS,0.42f,lv2?1.08f:1.2f);
                    world.playSound(null,attacker.blockPosition(),SoundEvents.WOLF_GROWL,SoundSource.PLAYERS,
                            0.45f,1.25f+attacker.getRandom().nextFloat()*0.2f);
                    world.sendParticles(FRENZY_BLOOD,victim.getX(),victim.getY()+victim.getBbHeight()*0.58,victim.getZ(),
                            lv2?14:9,0.28,0.28,0.28,0.06);
                    world.sendParticles(net.minecraft.core.particles.ParticleTypes.CRIT,
                            victim.getX(),victim.getY()+victim.getBbHeight()*0.62,victim.getZ(),
                            lv2?8:5,0.24,0.24,0.24,0.16);
                    FangProgression.sendFrenzyHit(attacker,lv2,false);
                }else if(lv2){
                    // 二级吸血增强的轻微血雾反馈
                    world.sendParticles(FRENZY_BLOOD,victim.getX(),victim.getY()+victim.getBbHeight()*0.55,victim.getZ(),
                            5,0.2,0.2,0.2,0.04);
                }
            }
            if(event.getEntity().getHealth()<=event.getAmount()){
                FangProgression.recordProgress(attacker,4);
            }
        }
        if (event.getEntity() instanceof ServerPlayer p && PowerUtil.hasPower(p, POWER))
            recordInjury(p);
    }

    public static void recordInjury(ServerPlayer p) {
        LAST_HURT.put(p, p.tickCount);
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if("berserk".equals(ability.id) && entity instanceof ServerPlayer p)FangFrenzy.bind(p,ability);
        if (enabled && "recovery".equals(ability.id) && entity instanceof ServerPlayer p && p.tickCount % 20 == 0
                && p.isAlive() && !p.isSpectator() && !FeralDowned.isDown(p) && p.getHealth() < p.getMaxHealth()
                && p.tickCount - LAST_HURT.getOrDefault(p, -80) >= 80) p.heal(1);
    }

    private static final AttributeModifier DAMAGE = new AttributeModifier(
            java.util.UUID.fromString("444ae712-a286-415a-91c3-241f843c1fbb"), "Fang claws", 4, AttributeModifier.Operation.ADDITION);

    static boolean extended(LivingEntity p) {
        return p.isAlive() && !p.isSpectator() && !FeralDowned.isDown(p) && p.getMainHandItem().isEmpty()
                && AbilityUtil.isEnabled(p, POWER, "rend");
    }

    public static boolean canSlash(LivingEntity p) {
        return extended(p) && p.getOffhandItem().isEmpty() && !p.isUsingItem() && !p.isPassenger();
    }

    private static boolean ready(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isPassenger() && !FeralDowned.isDown(p)
                && p.getMainHandItem().isEmpty() && p.getOffhandItem().isEmpty();
    }

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer p)) return;
        if("berserk".equals(ability.id)){
            FangFrenzy.start(p,ability);
            return;
        }
        if(!ready(p) || FeralPounce.active(p))return;
        if ("roar".equals(ability.id)) {
            boolean lv2 = FangProgression.isLevelTwo(p);
            double radius = FangProgression.roarRadius(p);
            double radiusSqr = radius * radius;
            var world = p.serverLevel();
            // 多层震吼音效：低沉兽吼 + 冲击波爆鸣
            world.playSound(null, p.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, lv2 ? 1.2f : 1.0f, lv2 ? 0.92f : 1.2f);
            world.playSound(null, p.blockPosition(), SoundEvents.WOLF_GROWL, SoundSource.PLAYERS, 0.95f, lv2 ? 0.52f : 0.68f);
            world.playSound(null, p.blockPosition(), SoundEvents.WARDEN_SONIC_BOOM, SoundSource.PLAYERS, lv2 ? 0.42f : 0.25f, lv2 ? 1.25f : 1.48f);
            // 环形气浪冲击波粒子
            world.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                    p.getX(), p.getY() + 1.0, p.getZ(), lv2 ? 38 : 24, lv2 ? 0.75 : 0.45, 0.2, lv2 ? 0.75 : 0.45, lv2 ? 0.36 : 0.25);
            int ringSteps = lv2 ? 28 : 18;
            double ringR = lv2 ? 3.2 : 1.9;
            for (int i = 0; i < ringSteps; i++) {
                double ang = (Math.PI * 2.0 * i) / ringSteps;
                double rx = p.getX() + Math.cos(ang) * ringR;
                double rz = p.getZ() + Math.sin(ang) * ringR;
                world.sendParticles(ROAR_WAVE, rx, p.getY() + 0.95, rz, 2, 0.12, 0.12, 0.12, 0.08);
            }
            if (lv2) {
                world.sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM,
                        p.getX(), p.getY() + 1.15, p.getZ(), 1, 0, 0, 0, 0);
            }
            FangProgression.sendRoarFeedback(p, lv2);
            int hitCount = 0;
            for (LivingEntity t : world.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(radius),
                    t -> targetable(p, t) && t.distanceToSqr(p) <= radiusSqr && p.hasLineOfSight(t))) {
                if (MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p, t))) continue;
                t.knockback(lv2 ? 1.45 : 1.0, p.getX() - t.getX(), p.getZ() - t.getZ());
                t.hurtMarked = true;
                t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, lv2 ? 110 : 80), p);
                if (lv2) {
                    t.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 50, 0), p);
                }
                world.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                        t.getX(), t.getY() + t.getBbHeight() * 0.5, t.getZ(), 6, 0.25, 0.2, 0.25, 0.1);
                hitCount++;
            }
            if (hitCount > 0) {
                FangProgression.recordProgress(p, Math.min(8, hitCount * 2));
            }
        } else if ("rend".equals(ability.id)) {
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.ARMOR_EQUIP_LEATHER, SoundSource.PLAYERS, .8f, .7f);
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        FangFrenzy.tick(p);
        FangClawRecovery.tick(p);
        var damage = p.getAttribute(Attributes.ATTACK_DAMAGE);
        if (damage != null) {
            boolean active = canSlash(p);
            if (active && !damage.hasModifier(DAMAGE)) damage.addTransientModifier(DAMAGE);
            if (!active && damage.hasModifier(DAMAGE)) damage.removeModifier(DAMAGE);
        }
    }

    private static boolean targetable(ServerPlayer p, LivingEntity t) {
        return FeralPounce.validTarget(p, t) && t.isAttackable() && !(t instanceof ArmorStand)
                && !(t instanceof net.minecraft.world.entity.player.Player other && other.isCreative());
    }

}
