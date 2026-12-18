package dev.xgeneration.iceman;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;

/** Last-resort ice spray for an otherwise fatal impact, not general fall protection. */
final class IceFallCushion {
    private IceFallCushion() {}

    static void register() {
        MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST,IceFallCushion::finalDamage);
    }

    private static void finalDamage(LivingDamageEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isAlive() ||
                !event.getSource().is(DamageTypes.FALL) || !IceBodyGuard.canCushion(player)) return;
        // Forge posts LivingDamageEvent after normal armor, enchantment and absorption
        // reductions. Do not guess lethality from the fall distance or undo those costs.
        float health=player.getHealth();
        if (!(event.getAmount()>=health)) return;
        event.setAmount(health-Math.min(health,2f));

        var level=player.serverLevel();
        Vec3 from=new Vec3(player.getX(),player.getY(.53),player.getZ());
        Vec3 contact=player.position().add(0,-.14,0);
        IceStatus.sendFX(level,17,from,contact,true,player.getId(),.4f);
        level.playSound(null,player.blockPosition(),SoundEvents.GLASS_PLACE,SoundSource.PLAYERS,.78f,1.25f);
    }
}
