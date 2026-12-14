package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import dev.xgeneration.sentinel.HeavySentinel;
import net.minecraft.core.particles.ParticleTypes;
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
import net.minecraft.world.entity.monster.Enemy;
import net.minecraftforge.common.MinecraftForge;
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
    private static final IntegerProperty SLOT = (IntegerProperty) new IntegerProperty("slot").configurable("Feral skill slot");

    public FeralAbility() {
        withProperty(SLOT, 0);
    }

    public static void init(IEventBus bus) {
        ABILITIES.register("feral_power", FeralAbility::new);
        ABILITIES.register(bus);
        CONDITIONS.register(bus);
        MinecraftForge.EVENT_BUS.addListener(FeralAbility::onMelee);
        FeralJump.register();
        FeralRecovery.register();
        FeralPounce.register();
    }

    static boolean clawsOut(LivingEntity player) {
        return player.isAlive() && !player.isSpectator() && !FeralDowned.isDown(player) && player.getMainHandItem().isEmpty()
            && AbilityUtil.isEnabled(player, POWER, "claws");
    }

    private static void onMelee(LivingHurtEvent event) {
        var source = event.getSource();
        if (!source.is(DamageTypes.PLAYER_ATTACK) || !(source.getDirectEntity() instanceof ServerPlayer player)
                || !clawsOut(player) || event.getAmount() <= 0) return;
        var target = event.getEntity();
        event.setAmount(event.getAmount() + 5 + FeralImplants.meleeBonus(player) + FeralImplants.rageHit(player,target));
        player.serverLevel().sendParticles(ParticleTypes.SWEEP_ATTACK, target.getX(), target.getY(.55),
            target.getZ(), 1, 0, 0, 0, 0);
    }

    @Override
    public void firstTick(LivingEntity entity, AbilityInstance ability, IPowerHolder holder, boolean enabled) {
        if (!enabled || !(entity instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator() || FeralDowned.isDown(player)) return;
        switch (ability.getProperty(SLOT)) {
            case 0 -> {
                if (!player.getMainHandItem().isEmpty()) return;
                if (!player.getAbilities().invulnerable && player.getHealth()>1) {
                    float health=Math.max(1f,player.getHealth()-1f);
                    player.setHealth(health);
                    // Sync quietly before vanilla sees the reduction and starts a hurt flash.
                    FeralImplants.syncQuietHealth(player,health);
                    FeralRecovery.deferPassive(player,14);
                }
                clawsSound(player, true);
            }
            case 2 -> sense(player);
            case 3 -> FeralRecovery.burst(player);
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
