package dev.xgeneration.beast;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;

final class BeastMeleeTarget {
    private BeastMeleeTarget(){}

    static boolean canHit(ServerPlayer attacker,LivingEntity target){
        if(target==attacker||!target.isAlive()||target.isSpectator()||!target.isAttackable()
            ||!attacker.hasLineOfSight(target))return false;
        // Vanilla's PvP and scoreboard rules already handle friendly fire.
        // Do not reject a teammate when their scoreboard team allows it.
        if(target instanceof Player player)
            return !player.isCreative()&&attacker.canHarmPlayer(player)&&player.canHarmPlayer(attacker);
        if(target instanceof ArmorStand||attacker.isAlliedTo(target)||target.isAlliedTo(attacker))return false;
        return !(target instanceof OwnableEntity owned&&attacker.getUUID().equals(owned.getOwnerUUID()));
    }
}