package dev.xgeneration.iceman;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;

/** Authoritative ownership/expiry for breaking the temporary, non-status frost coating. */
public final class IceShatter {
    static final int LIFE = 38, ELITE_SPRAY_LIFE = 52;
    private static final float BONUS = 2.0f;
    private static final Map<LivingEntity,Coat> COATS = new WeakHashMap<>();
    private record Coat(UUID owner,ResourceKey<Level> world,long expires) {}
    private IceShatter() {}

    static void coat(ServerPlayer caster,LivingEntity target) {
        coat(caster,target,LIFE);
    }

    static void coatFromSpray(ServerPlayer caster,LivingEntity target,boolean elite) {
        coat(caster,target,elite ? ELITE_SPRAY_LIFE : LIFE);
    }

    private static void coat(ServerPlayer caster,LivingEntity target,int duration) {
        var world=target.level();
        COATS.put(target,new Coat(caster.getUUID(),world.dimension(),world.getGameTime()+duration));
        IceStatus.freezeShell(target,duration);
    }

    /** Other cold powers may borrow the visual without creating a shatter or mastery coat. */
    public static void showBriefShell(LivingEntity target,int duration) {
        if (!(target.level() instanceof ServerLevel world) || !target.isAlive() || duration<=0) return;
        Coat existing=COATS.get(target);
        // Every normal Iceman shell is backed by a live coat. Do not send a shortening packet.
        if (existing!=null && world.dimension().equals(existing.world()) && world.getGameTime()<existing.expires())
            return;
        IceStatus.freezeShell(target,Math.min(duration,LIFE-1));
    }

    static void tick(TickEvent.ServerTickEvent e) {
        if(e.phase!=TickEvent.Phase.END || (e.getServer().getTickCount()&31)!=0 || COATS.isEmpty()) return;
        COATS.entrySet().removeIf(entry -> {
            var target=entry.getKey();
            var coat=entry.getValue();
            return target==null || !target.isAlive() || target.level().dimension()!=coat.world() ||
                target.level().getGameTime()>=coat.expires();
        });
    }

    /** From exactly Player.attack's primary Entity.hurt; not spell/spray, arrows or sweep hits. */
    public static boolean primaryMelee(Player actor,Entity entity,DamageSource source,float damage) {
        if (!(actor instanceof ServerPlayer player) || !(entity instanceof LivingEntity target) ||
                source.getEntity()!=player || source.getDirectEntity()!=player || damage<=0)
            return entity.hurt(source,damage);
        if (IceHumanFist.chargedReady(player,target)) return IceHumanFist.chargedHit(player,target,source,damage);
        Coat coat=COATS.get(target);
        if (coat==null || !coat.owner().equals(player.getUUID()) || coat.expires()<=target.level().getGameTime()
                || coat.world()!=target.level().dimension() || !Iceman.powered(player) || !IceCombat.canDamage(player,target))
            return target.hurt(source,damage);

        float before=target.getHealth()+target.getAbsorptionAmount();
        boolean hit=target.hurt(source,damage+BONUS);
        if (!hit || target.getHealth()+target.getAbsorptionAmount()>=before) return hit;

        COATS.remove(target,coat);
        IceStatus.freezeShell(target,0);
        Vec3 out=target.position().subtract(player.position()).multiply(1,0,1).normalize();
        if (out.lengthSqr()<.001) out=Vec3.directionFromRotation(0,player.getYRot());
        if(target.isAlive()){
            double resistance=1-Mth.clamp(target.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE),0,1);
            if(resistance>0) {
                target.push(out.x*.24*resistance,.035*resistance,out.z*.24*resistance);
                target.hurtMarked=true;
            }
        }
        var world=player.serverLevel();
        Vec3 at=target.position().add(0,target.getBbHeight()*.56,0);
        world.playSound(null,target.blockPosition(),SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,.70f,1.26f);
        IceStatus.sendFX(world,13,at,at.add(out),true,target.getId(),Mth.clamp(target.getBbWidth(),.70f,1.40f));
        return true;
    }
}