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

    @SubscribeEvent(priority = net.minecraftforge.eventbus.api.EventPriority.LOWEST)
    public static void damaged(net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (event.getAmount() <= 0) return;
        if (event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                && event.getSource().getDirectEntity() instanceof ServerPlayer attacker && canSlash(attacker)) {
            boolean secondary=FeralClawSweep.secondary(attacker,event.getEntity(),event.getSource());
            boolean bonus=FangFrenzy.consumeHeal(attacker,event.getEntity(),event.getSource());
            // Pounce handles its own heal exactly once, using the damage marker consumed above.
            if(!secondary&&!FeralPounce.active(attacker))attacker.heal(bonus?2f:1f);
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
            p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.RAVAGER_ROAR, SoundSource.PLAYERS, 1f, 1.25f);
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,
                    p.getX(), p.getY() + 1, p.getZ(), 24, .45, .15, .45, .25);
            for (LivingEntity t : p.serverLevel().getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(5),
                    t -> targetable(p, t) && t.distanceToSqr(p) <= 25 && p.hasLineOfSight(t))) {
                if (MinecraftForge.EVENT_BUS.post(new AttackEntityEvent(p, t))) continue;
                t.knockback(1, p.getX() - t.getX(), p.getZ() - t.getZ());
                t.hurtMarked = true;
                t.addEffect(new MobEffectInstance(MobEffects.WEAKNESS, 80), p);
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
