package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;

/** Authoritative charge-action guards and the synced client movement freeze. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class StormChargeLock {
    private StormChargeLock() {}

    public static boolean active(Entity entity) {
        return entity instanceof ServerPlayer p && Storm.charging(p);
    }

    public static boolean freezeMovement(Entity entity) {
        if (entity instanceof ServerPlayer p) return active(p);
        return entity instanceof Player p && p.level().isClientSide()
                && Boolean.TRUE.equals(DistExecutor.unsafeCallWhenOn(
                        Dist.CLIENT, () -> () -> StormControls.rechargeAction(p)));
    }

    static void tick(ServerPlayer p) {
        if (!active(p)) return;
        // Remove velocity/input without a teleport: the movement hooks also reject
        // movement from the network and collision/knockback paths during the charge.
        p.xxa=0;
        p.yya=0;
        p.zza=0;
        p.setSprinting(false);
        // Keep existing flight enabled. During a recharge both movement paths pin
        // position; zero the actual velocity so release cannot replay stored motion.
        boolean significantImpulse=p.getDeltaMovement().lengthSqr()>.02;
        p.setDeltaMovement(Vec3.ZERO);
        if (significantImpulse) p.hurtMarked=true;
        if (p.isUsingItem()) p.stopUsingItem();
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void attack(AttackEntityEvent e) {
        if (active(e.getEntity())) e.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void directPlayerDamage(LivingAttackEvent e) {
        // Some melee integrations skip Player.attack(). Do not touch incoming damage
        // or persistently summoned effects that were launched before charging.
        var source=e.getSource();
        if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity()==source.getEntity()
                && active(source.getEntity())) e.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void jump(LivingEvent.LivingJumpEvent e) {
        if (active(e.getEntity())) e.getEntity().setDeltaMovement(Vec3.ZERO);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void startUse(LivingEntityUseItemEvent.Start e) {
        if (active(e.getEntity())) e.setCanceled(true);
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void releaseUse(LivingEntityUseItemEvent.Stop e) {
        if (active(e.getEntity())) e.setCanceled(true);
    }

    private static void denyInteraction(PlayerInteractEvent e) {
        if (active(e.getEntity())) {
            e.setCancellationResult(InteractionResult.FAIL);
            e.setCanceled(true);
        }
    }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void mine(PlayerInteractEvent.LeftClickBlock e) { denyInteraction(e); }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void useBlock(PlayerInteractEvent.RightClickBlock e) { denyInteraction(e); }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void useItem(PlayerInteractEvent.RightClickItem e) { denyInteraction(e); }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void useEntity(PlayerInteractEvent.EntityInteract e) { denyInteraction(e); }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void useEntitySpecific(PlayerInteractEvent.EntityInteractSpecific e) { denyInteraction(e); }

    @SubscribeEvent(priority=EventPriority.HIGHEST)
    public static void newProjectile(EntityJoinLevelEvent e) {
        if (!e.getLevel().isClientSide() && !e.loadedFromDisk()
                && e.getEntity() instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && active(projectile.getOwner())) e.setCanceled(true);
    }
}
