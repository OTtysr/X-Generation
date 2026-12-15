package dev.xgeneration.colossus;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.event.entity.ProjectileImpactEvent.ImpactResult;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;

final class ColossusArrowDeflection {
    private static final String DEFLECTED="xgeneration.colossusDeflected";
    // Measure on contact, in blocks per game tick, after vanilla flight drag.
    private static final double PENETRATION_SPEED=2.85;
    private ColossusArrowDeflection(){}
    static void register(IEventBus bus){
        bus.addListener(EventPriority.LOWEST,ColossusArrowDeflection::onImpact);
        bus.addListener(EventPriority.LOWEST,ColossusArrowDeflection::fallbackDamage);
    }

    private static void onImpact(ProjectileImpactEvent e){
        if(e.getImpactResult()!=ImpactResult.DEFAULT
            ||!(e.getProjectile() instanceof AbstractArrow arrow)||arrow instanceof ThrownTrident
            ||!(arrow.level() instanceof ServerLevel world)||!(e.getRayTraceResult() instanceof EntityHitResult hit))return;
        if(arrow.getPersistentData().getBoolean(DEFLECTED)){
            // A bounced shaft may land or be picked up, but cannot damage another entity on the rebound.
            e.setImpactResult(ImpactResult.SKIP_ENTITY);
            return;
        }
        if(!(hit.getEntity() instanceof ServerPlayer p)||!p.isAlive()||p.isSpectator()||!Colossus.steel(p))return;
        if(!isSlow(arrow))return;
        var motion=arrow.getDeltaMovement();
        var from=arrow.position();
        var hull=p.getBoundingBox().inflate(.26);
        var contact=hull.clip(from,from.add(motion)).orElse(from);
        Vec3 offset=contact.subtract(hull.getCenter());
        double height=(hull.maxY-hull.minY)*.5;
        Vec3 normal=offset.multiply(1,offset.y*offset.y>height*height*.69?1:.24,1).normalize();
        if(normal.lengthSqr()<.001||motion.dot(normal)>=-.001)normal=motion.normalize().scale(-1);
        if(normal.lengthSqr()<.001)normal=Vec3.directionFromRotation(0,p.getYRot());
        Vec3 bounced=motion.subtract(normal.scale(2*motion.dot(normal))).normalize();
        if(bounced.lengthSqr()<.001)bounced=normal;
        var movement=bounced.scale(Mth.clamp(motion.length()*.34,.24,.92)).add(0,.10,0);
        var clear=contact.add(normal.scale(.10));
        e.setImpactResult(ImpactResult.SKIP_ENTITY);
        arrow.getPersistentData().putBoolean(DEFLECTED,true);
        arrow.setCritArrow(false);
        arrow.setPos(clear.x,clear.y,clear.z);
        arrow.setDeltaMovement(movement);
        arrow.hasImpulse=true;arrow.hurtMarked=true;
        world.playSound(null,contact.x,contact.y,contact.z,SoundEvents.SHIELD_BLOCK,SoundSource.PLAYERS,.70f,
            .94f+world.random.nextFloat()*.16f);
        world.sendParticles(ParticleTypes.ELECTRIC_SPARK,contact.x,contact.y,contact.z,8,.11,.14,.11,.11);
    }

    private static boolean isSlow(AbstractArrow arrow){
        return arrow.getDeltaMovement().lengthSqr()<PENETRATION_SPEED*PENETRATION_SPEED;
    }
    private static void fallbackDamage(LivingAttackEvent e){
        if(e.getEntity().level().isClientSide
           ||!(e.getSource().getDirectEntity() instanceof AbstractArrow arrow)||arrow instanceof ThrownTrident)return;
        if(arrow.getPersistentData().getBoolean(DEFLECTED)
           ||e.getEntity() instanceof ServerPlayer p&&Colossus.steel(p)&&isSlow(arrow))e.setCanceled(true);
    }
}
