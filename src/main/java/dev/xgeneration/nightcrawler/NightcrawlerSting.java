package dev.xgeneration.nightcrawler;

import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.EntityTeleportEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;

public final class NightcrawlerSting extends Ability {
    public static final int HOLD=20, COST=20, COOLDOWN=60;
    public static final double REACH=4.25;
    private static final String READY="xgeneration.nightcrawler_sting";
    private static final Map<ServerPlayer,Pin> BY_CASTER=new HashMap<>();
    private static final Map<LivingEntity,Pin> BY_VICTIM=new HashMap<>();
    private record Pin(ServerPlayer caster,LivingEntity victim,ServerLevel level,Vec3 at,long until) {}

    static void register(){
        var bus=MinecraftForge.EVENT_BUS;
        bus.<LivingEvent.LivingTickEvent>addListener(EventPriority.HIGH,NightcrawlerSting::onLivingTick);
        bus.addListener(EventPriority.HIGH,NightcrawlerSting::attack);
        bus.addListener(EventPriority.HIGH,NightcrawlerSting::interact);
        bus.addListener(EventPriority.HIGH,NightcrawlerSting::useItem);
        bus.addListener(NightcrawlerSting::removed);
        bus.addListener(NightcrawlerSting::death);
    }

    @Override public void firstTick(LivingEntity e,AbilityInstance instance,IPowerHolder holder,boolean enabled){
        if(enabled&&e instanceof ServerPlayer player)start(player);
    }

    private static boolean enemy(ServerPlayer p,LivingEntity e){
        if(e==null||e==p||!e.isAlive()||e.isSpectator()||e.isInvulnerable()||e.isPassenger()||e.isVehicle()
            ||e.isSleeping()||p.isAlliedTo(e)||e.getBbWidth()>2.5f||e.getBbHeight()>5f)return false;
        if(e instanceof ServerPlayer q)return !q.isCreative()&&q.connection!=null&&p.getServer().isPvpAllowed()&&p.canHarmPlayer(q);
        return e instanceof Enemy;
    }

    public static boolean start(ServerPlayer p){
        if(!Nightcrawler.canCast(p)||!Nightcrawler.ready(p,READY)||BY_CASTER.containsKey(p))return false;
        LivingEntity victim=NightcrawlerRush.findAimed(p,REACH);
        if(!enemy(p,victim)||p.distanceToSqr(victim)>26||BY_VICTIM.containsKey(victim)){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.sting_target"),true);
            return false;
        }
        if(NightcrawlerRush.energy(p)<COST){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.rush_energy",COST),true);
            return false;
        }
        Vec3 before=victim.position();
        if(!victim.hurt(p.damageSources().playerAttack(p),4f))return false;
        NightcrawlerRush.pay(p,COST,30);
        Nightcrawler.spend(p,READY,COOLDOWN);
        var w=p.serverLevel();
        w.playSound(null,victim.blockPosition(),SoundEvents.PLAYER_ATTACK_STRONG,SoundSource.PLAYERS,.72f,1.33f);
        w.sendParticles(ParticleTypes.CRIT,victim.getX(),victim.getY()+victim.getBbHeight()*.57,victim.getZ(),11,.19,.22,.19,.10);
        if(!victim.isAlive()||victim.level()!=w)return true;
        var pin=new Pin(p,victim,w,before,w.getGameTime()+HOLD);
        BY_CASTER.put(p,pin);
        BY_VICTIM.put(victim,pin);
        freeze(pin);
        NightcrawlerMotion.sting(p,victim.getId());
        if(victim instanceof ServerPlayer other)NightcrawlerMotion.status(other,2,HOLD);
        return true;
    }

    private static boolean active(Pin pin){
        return pin!=null&&pin.level.getGameTime()<pin.until&&pin.caster.level()==pin.level&&pin.victim.level()==pin.level
            &&pin.caster.isAlive()&&!pin.caster.isSpectator()&&!pin.caster.isPassenger()&&Nightcrawler.powered(pin.caster)
            &&enemy(pin.caster,pin.victim)&&pin.caster.distanceToSqr(pin.victim)<=5.5*5.5;
    }

    public static boolean locked(LivingEntity e){
        return !e.level().isClientSide&&active(BY_VICTIM.get(e));
    }

    static LivingEntity target(ServerPlayer p){
        var pin=BY_CASTER.get(p);
        if(active(pin))return pin.victim;
        if(pin!=null)release(pin);
        return null;
    }

    private static void freeze(Pin pin){
        var e=pin.victim;
        e.stopUsingItem();
        if(e instanceof Mob mob){mob.getNavigation().stop();mob.getMoveControl().strafe(0,0);}
        if(e.position().distanceToSqr(pin.at)>.0004){
            if(e instanceof ServerPlayer p&&p.connection!=null){
                if(e.position().distanceToSqr(pin.at)>.012)
                    p.connection.teleport(pin.at.x,pin.at.y,pin.at.z,p.getYRot(),p.getXRot());
            }else e.setPos(pin.at);
        }
        if(e.getDeltaMovement().lengthSqr()>1e-8){
            e.setDeltaMovement(Vec3.ZERO);
            e.hurtMarked=true;
        }
    }

    private static void onLivingTick(LivingEvent.LivingTickEvent event){
        if(event.getEntity().level().isClientSide)return;
        var e=event.getEntity();
        var pin=BY_VICTIM.get(e);
        if(pin!=null){
            if(active(pin)&&pin.caster.hasLineOfSight(e))freeze(pin);
            else release(pin);
        }
        if(e instanceof ServerPlayer p){
            pin=BY_CASTER.get(p);
            if(pin!=null&&!active(pin))release(pin);
        }
    }

    private static void attack(LivingAttackEvent e){
        if(e.getSource().getEntity() instanceof LivingEntity attacker
            &&e.getSource().getDirectEntity()==attacker&&locked(attacker))e.setCanceled(true);
    }

    private static void interact(PlayerInteractEvent e){
        if(e.isCancelable()&&locked(e.getEntity()))e.setCanceled(true);
    }

    private static void useItem(LivingEntityUseItemEvent.Start e){
        if(locked(e.getEntity()))e.setCanceled(true);
    }

    private static void removed(EntityLeaveLevelEvent e){
        if(e.getLevel() instanceof ServerLevel&&e.getEntity() instanceof LivingEntity living)releaseBoth(living);
    }
    private static void death(LivingDeathEvent e){
        if(!e.getEntity().level().isClientSide)releaseBoth(e.getEntity());
    }
    private static void releaseBoth(LivingEntity e){
        release(BY_VICTIM.get(e));
        if(e instanceof ServerPlayer p)release(BY_CASTER.get(p));
    }
    private static void release(Pin pin){
        if(pin==null)return;
        BY_CASTER.remove(pin.caster,pin);
        BY_VICTIM.remove(pin.victim,pin);
        NightcrawlerMotion.sting(pin.caster,0);
        if(pin.victim instanceof ServerPlayer other)NightcrawlerMotion.status(other,2,0);
    }

    static Vec3 passengerSpot(ServerPlayer caster,LivingEntity victim,Vec3 leader){
        if(target(caster)!=victim)return null;
        var world=caster.serverLevel();
        double radius=(caster.getBbWidth()+victim.getBbWidth())*.5+.28;
        var reserved=caster.getDimensions(Pose.STANDING).makeBoundingBox(leader).inflate(.10);
        Vec3 ahead=leader.subtract(caster.position()).multiply(1,0,1).normalize();
        if(ahead.lengthSqr()<.1)ahead=Vec3.directionFromRotation(0,caster.getYRot());
        for(double ring:new double[]{radius,radius+.50}){
            for(int i=0;i<8;i++){
                Vec3 look=ahead.yRot((float)((i%2==0?1:-1)*((i+1)/2)*Math.PI*.25));
                Vec3 hint=leader.add(look.scale(ring)).add(0,.64,0);
                if(!world.hasChunkAt(BlockPos.containing(hint)))continue;
                var floor=world.clip(new ClipContext(hint,hint.add(0,-1.30,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,victim));
                if(floor.getType()!=HitResult.Type.BLOCK||floor.getDirection()!=Direction.UP)continue;
                var surface=world.getBlockState(floor.getBlockPos());
                if(surface.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||surface.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                    ||surface.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)||surface.is(net.minecraft.world.level.block.Blocks.CACTUS))continue;
                Vec3 at=floor.getLocation().add(0,.015,0);
                AABB box=victim.getDimensions(Pose.STANDING).makeBoundingBox(at).deflate(.002);
                if(reserved.intersects(box)||!world.getWorldBorder().isWithinBounds(box)||box.maxY>=world.getMaxBuildHeight()
                    ||!world.noCollision(victim,box)||world.containsAnyLiquid(box)||!world.getEntities(victim,box,e->e instanceof LivingEntity&&e.isAlive()&&!e.isSpectator()).isEmpty())continue;
                Vec3 pathStart=leader.add(0,.38,0);
                if(world.clip(new ClipContext(pathStart,at.add(0,.38,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,victim)).getType()!=HitResult.Type.MISS)continue;
                return at;
            }
        }
        return null;
    }

    static boolean approvePassenger(LivingEntity victim,Vec3 at){
        var event=new EntityTeleportEvent.EnderEntity(victim,at.x,at.y,at.z);
        return !MinecraftForge.EVENT_BUS.post(event)&&at.distanceToSqr(event.getTarget())<=.000001;
    }
    static void transport(ServerPlayer caster,LivingEntity victim,Vec3 at){
        var pin=BY_CASTER.get(caster);
        if(pin==null||pin.victim!=victim)return;
        if(victim instanceof ServerPlayer p)Nightcrawler.move(p,at,p.getYRot(),p.getXRot(),false);
        else{
            victim.teleportTo(at.x,at.y,at.z);
            victim.setDeltaMovement(Vec3.ZERO);
            victim.resetFallDistance();
            victim.hurtMarked=true;
            pin.level.sendParticles(ParticleTypes.REVERSE_PORTAL,at.x,at.y+.8,at.z,15,.22,.42,.22,.055);
        }
        // The blink moves the pin along with both characters; it does not extend the original timer.
        var moved=new Pin(caster,victim,pin.level,at,pin.until);
        BY_CASTER.put(caster,moved);
        BY_VICTIM.put(victim,moved);
    }
}
