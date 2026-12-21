package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Vex;
import net.minecraft.world.entity.projectile.EvokerFangs;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/** A short action lock, with no changes to movement or unarmed attacks. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class StormParalysis {
    private static final int DURATION = 30;
    private static final Set<LivingEntity> REPLICATED=Collections.newSetFromMap(new WeakHashMap<>());
    private static final DeferredRegister<MobEffect> EFFECTS =
            DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, XGeneration.ID);
    private static final RegistryObject<MobEffect> EFFECT =
            EFFECTS.register("paralysis", ParalysisEffect::new);

    private static final class ParalysisEffect extends MobEffect {
        ParalysisEffect() {
            super(MobEffectCategory.HARMFUL, 0x8bd8ff);
        }
    }

    private StormParalysis() {}

    static void register(IEventBus bus) {
        EFFECTS.register(bus);
    }

    public static boolean active(LivingEntity entity) {
        return entity != null && EFFECT.isPresent() && entity.hasEffect(EFFECT.get());
    }

    static int visualTicks(LivingEntity entity) {
        if (!EFFECT.isPresent()) return 0;
        MobEffectInstance instance=entity.getEffect(EFFECT.get());
        return instance==null ? 0 : instance.isInfiniteDuration() ? DURATION : Math.max(0,instance.getDuration());
    }

    static void apply(LivingEntity target) {
        apply(target,DURATION);
    }

    static void apply(LivingEntity target,int duration) {
        if (duration<=0 || target.level().isClientSide() || !target.isAlive()) return;
        var current=target.getEffect(EFFECT.get());
        boolean refreshed=(current==null || current.getDuration()>=0 && current.getDuration()<duration)
                && target.addEffect(new MobEffectInstance(EFFECT.get(),duration,0,false,true,true));
        if (refreshed && target.level() instanceof ServerLevel level) {
            MobEffectInstance accepted=target.getEffect(EFFECT.get());
            if (accepted!=null) {
                // Vanilla updates the affected player and passengers, not ordinary tracking viewers.
                // Use the existing effect packet, without echoing to the affected player's own connection.
                level.getChunkSource().broadcast(target,new ClientboundUpdateMobEffectPacket(target.getId(),accepted));
                REPLICATED.add(target);
            }
        }
        if (active(target) && target.isUsingItem()) target.stopUsingItem();
    }

    @SubscribeEvent
    public static void clearVisualOnEarlyRemoval(LivingEvent.LivingTickEvent event) {
        LivingEntity target=event.getEntity();
        if (target.level() instanceof ServerLevel level && REPLICATED.contains(target) && !active(target)) {
            REPLICATED.remove(target);
            level.getChunkSource().broadcast(target,new ClientboundRemoveMobEffectPacket(target.getId(),EFFECT.get()));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void itemUseStart(LivingEntityUseItemEvent.Start event) {
        if (active(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void itemUseTick(LivingEntityUseItemEvent.Tick event) {
        if (active(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void itemUseStop(LivingEntityUseItemEvent.Stop event) {
        if (active(event.getEntity())) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void attackWithItem(AttackEntityEvent event) {
        if (active(event.getEntity()) && !event.getEntity().getMainHandItem().isEmpty()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mineWithTool(PlayerInteractEvent.LeftClickBlock event) {
        if (active(event.getEntity()) && !event.getItemStack().isEmpty()) event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void rightClickItem(PlayerInteractEvent.RightClickItem event) {
        denyHeldItem(event);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void rightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        denyHeldItem(event);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interactEntity(PlayerInteractEvent.EntityInteract event) {
        denyHeldItem(event);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void interactEntitySpecific(PlayerInteractEvent.EntityInteractSpecific event) {
        denyHeldItem(event);
    }

    private static void denyHeldItem(PlayerInteractEvent event) {
        if (active(event.getEntity()) && !event.getItemStack().isEmpty()) {
            event.setCancellationResult(InteractionResult.FAIL);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void mobWeaponAttack(LivingAttackEvent event) {
        var source = event.getSource();
        if (source.getEntity() instanceof Mob attacker && source.getDirectEntity() == attacker
                && active(attacker) && (!attacker.getMainHandItem().isEmpty() || source.is(DamageTypes.SONIC_BOOM))) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void rangedCast(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide() || event.loadedFromDisk()) return;
        var entity = event.getEntity();
        if ((entity instanceof Projectile projectile
                && projectile.getOwner() instanceof LivingEntity shooter && active(shooter))
                || (entity instanceof EvokerFangs fangs && active(fangs.getOwner()))
                || (entity instanceof Vex vex && active(vex.getOwner()))) {
            event.setCanceled(true);
        }
    }
}
