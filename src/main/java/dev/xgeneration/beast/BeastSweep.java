package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

public final class BeastSweep extends Ability {
    public static final int COOLDOWN=60;
    public static final int END=27;
    private static final String READY="xgeneration.beast.sweep_ready";
    private static final double RANGE=2.8;
    private static final net.minecraft.world.entity.ai.attributes.AttributeModifier HOLD=
        new net.minecraft.world.entity.ai.attributes.AttributeModifier(java.util.UUID.fromString("661ee9ac-7186-4e6a-a17a-5b082fcc7421"),
            "Beast combo contact",1,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
    private static final int[] FRAMES={4,10,16,22};
    private static final float[] DAMAGE={3.0f,3.0f,4.0f,6.0f};
    private static final Map<ServerPlayer,Combo> ACTIVE=new WeakHashMap<>();
    private static final class Combo {
        final net.minecraft.server.level.ServerLevel level;
        final long start;
        int step;
        Combo(ServerPlayer p){level=p.serverLevel();start=level.getGameTime();}
    }

    static void register(){MinecraftForge.EVENT_BUS.addListener(BeastSweep::followThrough);}
    static boolean active(ServerPlayer p){return ACTIVE.containsKey(p);}

    @Override public void firstTick(LivingEntity e,AbilityInstance entry,IPowerHolder holder,boolean enabled){
        if(enabled&&e instanceof ServerPlayer p)sweep(p);
    }

    private static boolean usable(ServerPlayer p){
        return p.isAlive()&&!p.isSpectator()&&p.onGround()&&!p.isPassenger()&&!p.isSleeping()
            &&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.getAbilities().flying
            &&p.getMainHandItem().isEmpty()&&p.getOffhandItem().isEmpty()
            &&Beast.blue(p)&&!Beast.pouncing(p);
    }

    public static boolean sweep(ServerPlayer p){
        if(!usable(p)||active(p))return false;
        long now=p.serverLevel().getGameTime();
        if(p.getPersistentData().getLong(READY)>now)return false;
        p.getPersistentData().putLong(READY,now+COOLDOWN);
        ACTIVE.put(p,new Combo(p));
        BeastWallKick.pose(p,true);
        return true;
    }

    private static void followThrough(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        Combo combo=ACTIVE.get(p);
        if(combo==null)return;
        long age=p.serverLevel().getGameTime()-combo.start;
        if(!usable(p)||combo.level!=p.serverLevel()||age>=END){ACTIVE.remove(p);return;}
        if(combo.step<FRAMES.length&&age>=FRAMES[combo.step])strike(p,combo.step++);
    }

    private static void strike(ServerPlayer p,int step){
        var level=p.serverLevel();
        var forward=Vec3.directionFromRotation(0,p.getYRot());
        final boolean finishing=step==FRAMES.length-1;
        level.playSound(null,p,SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,
            finishing?.90f:.63f,finishing?.84f:(step%2==0?1.06f:1.22f));
        dev.xgeneration.feral.FeralClawVfx.beastSlash(p,step%2!=0,true);
        var damage=level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE)
            .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("beast_combo")));
        var source=new DamageSource(damage,p);
        var candidates=level.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().inflate(RANGE),t->eligible(p,t,forward));
        candidates.sort(Comparator.comparingDouble(p::distanceToSqr));
        int hits=0;
        for(var target:candidates){
            // Let each claw land in place. Knockback belongs to the final swipe.
            var resistance=target.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.KNOCKBACK_RESISTANCE);
            boolean added=resistance!=null&&!resistance.hasModifier(HOLD);
            if(added)resistance.addTransientModifier(HOLD);
            boolean landed;
            try{landed=target.hurt(source,DAMAGE[step]);}
            finally{if(added)resistance.removeModifier(HOLD.getId());}
            if(!landed)continue;
            if(finishing)target.knockback(.60,p.getX()-target.getX(),p.getZ()-target.getZ());
            level.sendParticles(ParticleTypes.CRIT,target.getX(),target.getY(.55),target.getZ(),
                finishing?8:3,.18,.19,.18,.09);
            if(++hits==3)break;
        }
        if(hits>0)level.playSound(null,p,SoundEvents.PLAYER_ATTACK_STRONG,SoundSource.PLAYERS,finishing?.77f:.44f,finishing?.85f:1.08f);
    }

    private static boolean eligible(ServerPlayer p,LivingEntity target,Vec3 forward){
        if(!BeastMeleeTarget.canHit(p,target))return false;
        var box=target.getBoundingBox();
        double x=net.minecraft.util.Mth.clamp(p.getX(),box.minX,box.maxX)-p.getX();
        double z=net.minecraft.util.Mth.clamp(p.getZ(),box.minZ,box.maxZ)-p.getZ();
        double centerY=p.getY(.50);
        if(x*x+z*z>RANGE*RANGE||centerY<box.minY-1.15||centerY>box.maxY+1.15)return false;
        var aim=target.position().subtract(p.position()).multiply(1,0,1);
        return aim.lengthSqr()<.004||aim.normalize().dot(forward)>=.48;
    }
}