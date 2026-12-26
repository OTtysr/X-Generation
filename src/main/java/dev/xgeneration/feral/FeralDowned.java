package dev.xgeneration.feral;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.threetag.palladium.power.PowerUtil;

final class FeralDowned {
    static final int DURATION = 400;
    private static final String TIMER = "XGenerationFeralDowned";
    private static final int FANG_RECOVERIES = 2;
    private static final String FANG_USED = "XGenerationFangRecoveriesUsed";
    private static final String FANG_DOWNED = "XGenerationFangDowned";
    private static final Set<UUID> CLIENT = new HashSet<>();
    private static final Map<ServerPlayer, Anchor> ANCHORS = new WeakHashMap<>();
    private static final Map<ServerPlayer, Integer> PROTECTED = new WeakHashMap<>();

    private record Anchor(double x, double z, Pose previousPose) {}

    private FeralDowned() {}

    static void register() {
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(EventPriority.LOWEST, FeralDowned::onDeath);
        bus.addListener(EventPriority.LOWEST, FeralDowned::onHeal);
        bus.addListener(FeralDowned::onAttack);
        bus.addListener(FeralDowned::onTick);
        bus.addListener(FeralDowned::onSwing);
        bus.addListener(FeralDowned::onUse);
        bus.addListener(FeralDowned::onUseEntity);
        bus.addListener(FeralDowned::onUseEntitySpecific);
        bus.addListener(FeralDowned::onUseBlock);
        bus.addListener(FeralDowned::onBreak);
        bus.addListener(FeralDowned::onItemUseStart);
        bus.addListener(FeralDowned::onItemUseFinishTick);
        bus.addListener(FeralDowned::onLogin);
        bus.addListener(FeralDowned::onClone);
        bus.addListener(FeralDowned::onRespawn);
        bus.addListener(FeralDowned::onDimension);
        bus.addListener(FeralDowned::onTracking);
    }

    static boolean isDown(LivingEntity entity) {
        return entity instanceof ServerPlayer p ? remaining(p) > 0
            : entity.level().isClientSide && CLIENT.contains(entity.getUUID());
    }

    static void syncClient(UUID uuid, boolean down) {
        if (down) CLIENT.add(uuid); else CLIENT.remove(uuid);
    }

    static void clearClient() { CLIENT.clear(); }

    static int remaining(ServerPlayer p) { return p.getPersistentData().getInt(TIMER); }

    private static boolean normalDeath(DamageSource source) {
        // Keep admin kill and the void as escape routes rather than trapping a player outside the world.
        return source.is(DamageTypes.GENERIC_KILL) || source.is(DamageTypes.FELL_OUT_OF_WORLD);
    }

    private static boolean canWolverineRecover(ServerPlayer p) {
        return !p.isSpectator() && FeralImplants.hasPower(p) && FeralImplants.material(p) != null;
    }

    private static boolean hasFang(ServerPlayer p) {
        return !p.isSpectator() && PowerUtil.hasPower(p, FangCombat.POWER);
    }

    static int fangRecoveriesUsed(ServerPlayer p) {
        return Math.max(0, Math.min(FANG_RECOVERIES, p.getPersistentData().getInt(FANG_USED)));
    }

    private static boolean fangDowned(ServerPlayer p) {
        return p.getPersistentData().getBoolean(FANG_DOWNED);
    }

    private static boolean canContinue(ServerPlayer p) {
        // Keep the role that started this particular collapse, even with stacked powers.
        return fangDowned(p) ? hasFang(p) : canWolverineRecover(p);
    }

    private static void onDeath(LivingDeathEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if (normalDeath(event.getSource())) {
            if (remaining(p) > 0) finish(p, false);
            return;
        }
        if (remaining(p) > 0) {
            if (!canContinue(p)) {
                finish(p, false);
                return;
            }
            event.setCanceled(true);
            p.setHealth(1);
            return;
        }

        // Fang's natural regeneration does not require a skeleton implant.
        // If both roles are present, Fang's finite recovery takes precedence.
        boolean fang = hasFang(p);
        if (fang) {
            int used = fangRecoveriesUsed(p);
            if (used >= FANG_RECOVERIES) return;
            // Consume the opportunity now, so disconnecting or removing the power
            // during a collapse cannot refund a recovery.
            p.getPersistentData().putInt(FANG_USED, used + 1);
            p.getPersistentData().putBoolean(FANG_DOWNED, true);
        } else {
            if (!canWolverineRecover(p)) return;
            p.getPersistentData().remove(FANG_DOWNED);
        }
        event.setCanceled(true);
        p.setHealth(1);
        p.getPersistentData().putInt(TIMER, DURATION);
        lock(p);
        FeralImplants.syncDowned(p, true);
        notice(p, "timer", 20);
    }

    private static void lock(ServerPlayer p) {
        ANCHORS.computeIfAbsent(p, ignored -> new Anchor(p.getX(), p.getZ(),
            p.getForcedPose() == Pose.SWIMMING ? null : p.getForcedPose()));
        p.stopRiding();
        p.stopUsingItem();
        p.setSprinting(false);
        p.setForcedPose(Pose.SWIMMING);
        p.setPose(Pose.SWIMMING);
        p.setDeltaMovement(0, Math.min(0, p.getDeltaMovement().y), 0);
        p.resetFallDistance();
    }

    private static void finish(ServerPlayer p, boolean recovered) {
        p.getPersistentData().remove(TIMER);
        p.getPersistentData().remove(FANG_DOWNED);
        var anchor = ANCHORS.remove(p);
        if (p.getForcedPose() == Pose.SWIMMING) p.setForcedPose(anchor == null ? null : anchor.previousPose());
        p.resetFallDistance();
        FeralImplants.syncDowned(p, false);
        if (recovered) {
            p.setHealth(p.getMaxHealth());
            PROTECTED.put(p, p.tickCount + 25);
            notice(p, "up");
        }
    }

    private static void onTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        var until = PROTECTED.get(p);
        if (until != null && until <= p.tickCount) PROTECTED.remove(p);
        int left = remaining(p);
        if (left <= 0) return;
        if (!p.isAlive() || !canContinue(p)) { finish(p, false); return; }
        if (left == 1) { finish(p, true); return; }
        p.getPersistentData().putInt(TIMER, left - 1);
        lock(p);
        var anchor = ANCHORS.get(p);
        double dx = p.getX() - anchor.x(), dz = p.getZ() - anchor.z();
        if (dx * dx + dz * dz > .05) {
            p.connection.teleport(anchor.x(), p.getY(), anchor.z(), p.getYRot(), p.getXRot());
        }
        if ((left - 1) % 20 == 0) notice(p, "timer", (left - 1) / 20);
    }

    private static void onAttack(LivingAttackEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || normalDeath(event.getSource())) return;
        if (remaining(p) > 0) {
            if (!fangDowned(p)) FeralBurn.downedHit(p,event.getSource(),event.getAmount());
            event.setCanceled(true);
        } else if (PROTECTED.getOrDefault(p, 0) > p.tickCount) event.setCanceled(true);
    }

    private static void onHeal(LivingHealEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || remaining(p) <= 0) return;
        event.setCanceled(true);
        float amount = event.getAmount();
        // Vanilla hunger healing grants 1 HP per pulse. Don't let a full food bar rescue a downed player.
        // A regeneration potion can help with its smaller pulses; an instant-heal potion grants 4/8 HP.
        if (!Float.isFinite(amount) || amount <= 0 || (amount <= 1 && !p.hasEffect(MobEffects.REGENERATION))) return;
        if (!fangDowned(p)) FeralBurn.externalAid(p,amount);
        int remaining = Math.max(1, remaining(p) - Math.round(Math.min(20f, amount) * 20));
        p.getPersistentData().putInt(TIMER, remaining);
        if (remaining == 1) finish(p, true);
        else notice(p, "timer", (remaining + 19) / 20);
    }

    private static void onSwing(AttackEntityEvent e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onUse(PlayerInteractEvent.RightClickItem e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onUseEntity(PlayerInteractEvent.EntityInteract e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onUseEntitySpecific(PlayerInteractEvent.EntityInteractSpecific e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onUseBlock(PlayerInteractEvent.RightClickBlock e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onBreak(BlockEvent.BreakEvent e) { if (isDown(e.getPlayer())) e.setCanceled(true); }
    private static void onItemUseStart(LivingEntityUseItemEvent.Start e) { if (isDown(e.getEntity())) e.setCanceled(true); }
    private static void onItemUseFinishTick(LivingEntityUseItemEvent.Tick e) { if (isDown(e.getEntity())) e.setCanceled(true); }

    private static void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && remaining(p) > 0) {
            lock(p);
            FeralImplants.syncDowned(p, true);
        }
    }

    private static void onClone(PlayerEvent.Clone e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        var data = p.getPersistentData();
        var original = e.getOriginal().getPersistentData();
        if (e.isWasDeath()) {
            // A genuine new life is the only reset of the two natural recoveries.
            data.remove(FANG_USED);
            data.remove(FANG_DOWNED);
            data.remove(TIMER);
        } else {
            // The End exit may clone a living player. Preserve the count and
            // active Fang collapse on that path, just as on logout/dimensions.
            int used = Math.max(0, Math.min(FANG_RECOVERIES, original.getInt(FANG_USED)));
            if (used > 0) data.putInt(FANG_USED, used); else data.remove(FANG_USED);
            if (original.getBoolean(FANG_DOWNED) && original.getInt(TIMER) > 0) {
                data.putBoolean(FANG_DOWNED, true);
                data.putInt(TIMER, original.getInt(TIMER));
            } else data.remove(FANG_DOWNED);
        }
    }

    private static void onRespawn(PlayerEvent.PlayerRespawnEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        if (remaining(p) > 0) lock(p);
        // Same player UUID across respawn: explicitly clear a stale old-life client pose.
        FeralImplants.syncDowned(p, remaining(p) > 0);
    }

    private static void onDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && remaining(p) > 0) {
            ANCHORS.remove(p);
            lock(p);
            FeralImplants.syncDowned(p, true);
        }
    }

    private static void onTracking(PlayerEvent.StartTracking e) {
        if (e.getEntity() instanceof ServerPlayer watcher && e.getTarget() instanceof ServerPlayer target)
            FeralImplants.sendDowned(watcher, target, remaining(target) > 0);
    }

    private static void notice(ServerPlayer p, String key, Object... args) {
        p.displayClientMessage(Component.translatable("message.xgeneration.feral.downed." + key, args)
            .withStyle(key.equals("up") ? ChatFormatting.GREEN : ChatFormatting.GOLD), true);
    }
}