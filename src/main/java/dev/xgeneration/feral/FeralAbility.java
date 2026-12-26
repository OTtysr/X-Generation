package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import dev.xgeneration.sentinel.HeavySentinel;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraftforge.common.ForgeMod;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.power.ability.AbilityUtil;
import net.threetag.palladium.util.property.IntegerProperty;

public final class FeralAbility extends Ability {
    static final ResourceLocation POWER = XGeneration.id("feral");
    private static final DeferredRegister<Ability> ABILITIES =
        DeferredRegister.create(Ability.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final DeferredRegister<ConditionSerializer> CONDITIONS =
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(), XGeneration.ID);
    static final net.minecraftforge.registries.RegistryObject<ConditionSerializer> CLAW_TOGGLE =
        CONDITIONS.register("feral_claw_toggle", FeralClawToggle.Serializer::new);
    static final net.minecraftforge.registries.RegistryObject<ConditionSerializer> FANG_FRENZY_ACTION =
        CONDITIONS.register("fang_frenzy_action", FangFrenzyCondition.Serializer::new);
    private static final IntegerProperty SLOT = (IntegerProperty) new IntegerProperty("slot").configurable("Feral skill slot");

    public FeralAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus bus) {
        ABILITIES.register("feral_power", FeralAbility::new);
        ABILITIES.register("fang_combat", FangCombat::new);
        ABILITIES.register(bus);
        CONDITIONS.register(bus);
        MinecraftForge.EVENT_BUS.addListener(FeralAbility::onMelee);
        MinecraftForge.EVENT_BUS.addListener(FeralAbility::onHealthTick);
        MinecraftForge.EVENT_BUS.addListener(FeralAbility::beforeHeal);
        FeralJump.register();
        FeralRecovery.register();
        FeralPounce.register();
        FeralSpin.register();
        FeralClawVfx.register();
        FangPhysique.register();
    }

    private static final String CLAW_DEBT = "xgeneration.clawDebt";
    private static final String CLAW_LAST_HP = "xgeneration.clawLastHp";
    private static final float CLAW_CAP = 4f;

    private static final AttributeModifier CLAW_REACH = new AttributeModifier(
            java.util.UUID.fromString("29cc9231-47de-42a5-b91f-98db0d45f17e"), "Claw reach", 1.25, AttributeModifier.Operation.ADDITION);

    private static void onHealthTick(TickEvent.PlayerTickEvent event) {
        if (event.phase == TickEvent.Phase.END && event.player instanceof ServerPlayer player) {
            observeHealth(player);
            var reach = player.getAttribute(ForgeMod.ENTITY_REACH.get());
            if (reach == null) return;
            boolean extended = clawsOut(player);
            if (extended && !reach.hasModifier(CLAW_REACH)) reach.addTransientModifier(CLAW_REACH);
            if (!extended && reach.hasModifier(CLAW_REACH)) reach.removeModifier(CLAW_REACH);
        }
    }

    private static void beforeHeal(LivingHealEvent event) {
        // Capture damage earlier in the same tick; the requested heal can still be cancelled.
        if (event.getEntity() instanceof ServerPlayer player) observeHealth(player);
    }

    private static float observeHealth(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.contains(CLAW_DEBT)) return 0f;
        float hp = player.getHealth();
        float gain = Math.max(0f, hp - data.getFloat(CLAW_LAST_HP));
        float debt = Math.max(0f, data.getFloat(CLAW_DEBT) - gain);
        if (debt == 0f) {
            data.remove(CLAW_DEBT);
            data.remove(CLAW_LAST_HP);
        } else {
            data.putFloat(CLAW_DEBT, debt);
            data.putFloat(CLAW_LAST_HP, hp);
        }
        return debt;
    }

    private static void chargeExtension(ServerPlayer player) {
        if (player.getAbilities().invulnerable) return;
        float debt = observeHealth(player);
        float hp = player.getHealth();
        float cost = Math.min(1f, Math.min(CLAW_CAP - debt, hp - 1f));
        if (cost <= 0f) return;
        player.setHealth(hp - cost);
        float health = player.getHealth();
        player.getPersistentData().putFloat(CLAW_DEBT, debt + (hp - health));
        player.getPersistentData().putFloat(CLAW_LAST_HP, health);
        // Sync quietly before vanilla sees the reduction and starts a hurt flash.
        FeralImplants.syncQuietHealth(player, health);
        FeralRecovery.deferPassive(player, 14);
    }

    static boolean clawsOut(LivingEntity player) {
        return player.isAlive() && !player.isSpectator() && !FeralDowned.isDown(player) && player.getMainHandItem().isEmpty()
            && AbilityUtil.isEnabled(player, POWER, "claws");
    }

    private static void onMelee(LivingHurtEvent event) {
        var source = event.getSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK) || !(source.getDirectEntity() instanceof ServerPlayer player)
                || !clawsOut(player) || FeralPounce.resolvingFangHit(player) || FeralClawSweep.secondary(player,event.getEntity(),source) || event.getAmount() <= 0) return;
        var target = event.getEntity();
        event.setAmount(event.getAmount() + 5 + FeralImplants.meleeBonus(player) + FeralImplants.rageHit(player,target));
    }

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator() || FeralDowned.isDown(player)) return;
        switch (ability.getProperty(SLOT)) {
            case 0 -> {
                if (!player.getMainHandItem().isEmpty()) return;
                chargeExtension(player);
                clawsSound(player, true);
            }
            case 2 -> sense(player);
            case 3 -> FeralRecovery.burst(player);
            case 4 -> FeralSpin.start(player);
        }
    }

    @Override
    public void lastTick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer player)) return;
        switch (ability.getProperty(SLOT)) {
            case 0 -> clawsSound(player, false);
        }
    }

    private static void clawsSound(ServerPlayer player, boolean extended) {
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.ARMOR_EQUIP_IRON,
            SoundSource.PLAYERS, .85f, extended ? 1.5f : .75f);
        player.displayClientMessage(Component.translatable(extended
            ? "message.xgeneration.feral.extend" : "message.xgeneration.feral.retract"), true);
    }

    private static void sense(ServerPlayer player) {
        var threats = player.serverLevel().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(20),
            mob -> mob.isAlive() && !mob.isAlliedTo(player) && player.distanceToSqr(mob) <= 400
                && (mob instanceof Enemy || mob instanceof HeavySentinel || mob.getTarget() == player));
        for (Mob mob : threats) {
            mob.addEffect(new MobEffectInstance(MobEffects.GLOWING, 120, 0, false, false), player);
        }
        player.displayClientMessage(Component.translatable("message.xgeneration.feral.sense", threats.size()), true);
        player.serverLevel().playSound(null, player.blockPosition(), SoundEvents.WOLF_GROWL, SoundSource.PLAYERS, .6f, .8f);
    }

    @Override
    public void tick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if (!(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator() || FeralDowned.isDown(player)) return;
        if (ability.getProperty(SLOT) == 3) FeralImplants.tickRage(player);
    }
}
