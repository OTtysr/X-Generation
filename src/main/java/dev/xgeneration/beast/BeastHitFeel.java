package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class BeastHitFeel {
    private static final ThreadLocal<Boolean> SKILL=new ThreadLocal<>();
    private BeastHitFeel(){}

    static boolean skillHit(ServerPlayer p,LivingEntity target,float damage){
        Boolean prior=SKILL.get();
        SKILL.set(Boolean.TRUE);
        try { return target.hurt(p.damageSources().playerAttack(p),damage); }
        finally {if(prior==null)SKILL.remove();else SKILL.set(prior);}
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void hit(LivingDamageEvent e){
        if(e.getAmount()<=0||Boolean.TRUE.equals(SKILL.get())||!e.getSource().is(DamageTypes.PLAYER_ATTACK)
            ||!(e.getSource().getDirectEntity() instanceof ServerPlayer p)||!p.getMainHandItem().isEmpty()
            ||p.isSpectator()||!Beast.powered(p))return;
        var target=e.getEntity();
        float strength=Mth.clamp(e.getAmount()/3f,.25f,1f);
        var contact=target.getBoundingBox().getCenter().lerp(p.getEyePosition(),.17);
        var w=p.serverLevel();
        w.sendParticles(ParticleTypes.CRIT,contact.x,contact.y,contact.z,2+Math.round(5*strength),.18,.17,.18,.095);
        w.playSound(null,target,SoundEvents.RAVAGER_ATTACK,SoundSource.PLAYERS,.22f+.16f*strength,1.28f+.17f*strength);
        BeastWallKick.impact(p,Math.round(strength*100));
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static int remaining;
        private static float strength;

        static void impact(int amount){
            strength=Mth.clamp(amount/100f,0,1.48f);
            remaining=4;
        }

        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
            if(e.phase==TickEvent.Phase.END&&remaining>0)remaining--;
        }

        @SubscribeEvent public static void camera(ViewportEvent.ComputeCameraAngles e){
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(remaining<=0||mc.player==null||!mc.options.getCameraType().isFirstPerson()
                ||e.getCamera().getEntity()!=mc.player||!Beast.appearance(mc.player))return;
            float t=Mth.clamp((4-remaining+(float)e.getPartialTick())/4f,0,1);
            float fade=(1-t)*(1-t)*strength*mc.options.damageTiltStrength().get().floatValue();
            float sign=mc.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT?1:-1;
            e.setPitch(e.getPitch()+.74f*fade);
            e.setRoll(e.getRoll()+.45f*sign*fade);
        }
    }
}
