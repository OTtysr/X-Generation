package dev.xgeneration.nightcrawler;

import dev.xgeneration.XGeneration;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;
import net.threetag.palladium.power.ability.AbilityInstance;
import org.joml.Vector3f;

public final class Nightcrawler extends Ability {
    public static final net.minecraft.resources.ResourceLocation ID=XGeneration.id("nightcrawler");
    public static final double RANGE=18;
    private static final DeferredRegister<Ability> ABILITIES=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);

    public static void init(IEventBus bus){
        ABILITIES.register("nightcrawler_rescue",Nightcrawler::new);
        ABILITIES.register("nightcrawler_blink",Blink::new);
        ABILITIES.register("nightcrawler_sting",NightcrawlerSting::new);
        ABILITIES.register(bus);
        NightcrawlerProgress.init(bus);
        NightcrawlerTeam.register();
        NightcrawlerAgility.register();
        NightcrawlerRush.register();
        NightcrawlerSting.register();
        NightcrawlerMotion.register();
    }
    public static boolean powered(Player p){
        return PowerUtil.hasPower(p,ID)||SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }
    @Override public void firstTick(LivingEntity e,AbilityInstance entry,IPowerHolder holder,boolean enabled){
        if(enabled&&e instanceof ServerPlayer p)NightcrawlerTeam.rescue(p);
    }

    private static final String BLINK_READY="xgeneration.nightcrawler_blink_ready";
    private static final class Blink extends Ability {
        @Override public void firstTick(LivingEntity e,AbilityInstance entry,IPowerHolder holder,boolean enabled){
            if(enabled&&e instanceof ServerPlayer p)blink(p);
        }
    }

    public static boolean blink(ServerPlayer p){
        if(!canCast(p)||!ready(p,BLINK_READY))return false;
        if(NightcrawlerRush.energy(p)<NightcrawlerRush.BLINK_COST){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.rush_energy",NightcrawlerRush.BLINK_COST),true);
            return false;
        }
        LivingEntity pinned=NightcrawlerSting.target(p);
        LivingEntity target=pinned==null?NightcrawlerRush.findAimed(p,12):null;
        Vec3 dst=null;
        if(target==null){
            dst=ground(p,aim(p,RANGE));
        }else{
            Vec3 facing=Vec3.directionFromRotation(0,target.getYRot());
            double space=Math.max(1.15,(target.getBbWidth()+p.getBbWidth())*.5+.26);
            for(double angle:new double[]{0,-.39,.39}){
                var hint=target.position().subtract(facing.yRot((float)angle).scale(space));
                dst=nearSurface(p,hint,target.getY(),0);
                if(dst!=null)break;
            }
        }
        if(dst!=null)dst=approved(p,dst);
        if(dst==null){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.no_landing"),true);
            return false;
        }
        Vec3 passenger=pinned==null?null:NightcrawlerSting.passengerSpot(p,pinned,dst);
        if(pinned!=null&&(passenger==null||!NightcrawlerSting.approvePassenger(pinned,passenger))){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.sting_no_landing"),true);
            return false;
        }
        float yaw=p.getYRot(),pitch=p.getXRot();
        if(target!=null){
            var aim=target.getEyePosition().subtract(dst.add(0,p.getEyeHeight(),0));
            yaw=(float)(Mth.atan2(-aim.x,aim.z)*180/Math.PI);
            pitch=(float)(-Mth.atan2(aim.y,aim.horizontalDistance())*180/Math.PI);
        }
        NightcrawlerRush.pay(p,NightcrawlerRush.BLINK_COST,17);
        spend(p,BLINK_READY,9);
        NightcrawlerAgility.clearGrip(p);
        move(p,dst,yaw,pitch,true);
        if(pinned!=null)NightcrawlerSting.transport(p,pinned,passenger);
        NightcrawlerProgress.completed(p);
        return true;
    }

    static boolean canCast(ServerPlayer p){
        return p.connection!=null&&p.isAlive()&&!p.isSpectator()&&!p.isPassenger()&&!p.isVehicle()
            &&!p.isSleeping()&&powered(p)&&!NightcrawlerRush.busy(p)&&!NightcrawlerSting.locked(p);
    }

    static boolean ready(ServerPlayer p,String key){
        return p.getPersistentData().getLong(key)<=p.serverLevel().getGameTime();
    }
    static void spend(ServerPlayer p,String key,int ticks){
        p.getPersistentData().putLong(key,p.serverLevel().getGameTime()+ticks);
    }

    static BlockHitResult aim(ServerPlayer p,double reach){
        Vec3 eye=p.getEyePosition();
        return p.serverLevel().clip(new ClipContext(eye,eye.add(p.getLookAngle().scale(reach)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
    }

    static Vec3 ground(ServerPlayer p,BlockHitResult block){
        if(block.getType()!=HitResult.Type.BLOCK)return null;
        Direction face=block.getDirection();
        Vec3 nudged=block.getLocation().add(Vec3.atLowerCornerOf(face.getNormal()).scale(face==Direction.UP?.035:p.getBbWidth()*.5+.08));
        return nearSurface(p,nudged,nudged.y,.16);
    }

    static Vec3 approved(ServerPlayer p,Vec3 to){
        var event=new net.minecraftforge.event.entity.EntityTeleportEvent.EnderEntity(p,to.x,to.y,to.z);
        if(net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(event))return null;
        // Do not allow teleport listeners to redirect us into unverified or unsupported space.
        if(to.distanceToSqr(event.getTarget())>.000001)return null;
        return valid(p,to)?to:null;
    }

    static void move(ServerPlayer p,Vec3 dest,float yaw,float pitch,boolean fullFx){
        var origin=p.position();
        p.connection.teleport(dest.x,dest.y,dest.z,yaw,pitch);
        p.setDeltaMovement(Vec3.ZERO);
        p.hurtMarked=true;
        p.resetFallDistance();
        if(fullFx){
            NightcrawlerMotion.blink(p);
            puff(p.serverLevel(),origin,1);
            puff(p.serverLevel(),dest,1.12f);
        }else{
            p.serverLevel().sendParticles(INK,origin.x,origin.y+.8,origin.z,10,.27,.43,.27,.005);
            p.serverLevel().sendParticles(VIOLET,dest.x,dest.y+.8,dest.z,12,.27,.43,.27,.01);
        }
    }

    static Vec3 nearSurface(ServerPlayer p,Vec3 spot,double y,double offset){
        ServerLevel w=p.serverLevel();
        double start=y+.53;
        for(int attempt=0;attempt<(offset>0?5:1);attempt++){
            double x=spot.x+(attempt==1?-offset:attempt==2?offset:0);
            double z=spot.z+(attempt==3?-offset:attempt==4?offset:0);
            var top=new Vec3(x,start,z);
            if(!w.hasChunkAt(BlockPos.containing(top)))continue;
            var floor=w.clip(new ClipContext(top,top.add(0,-2.8,0),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if(floor.getType()!=HitResult.Type.BLOCK||floor.getDirection()!=Direction.UP)continue;
            var surface=w.getBlockState(floor.getBlockPos());
            if(surface.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||surface.is(net.minecraft.world.level.block.Blocks.CAMPFIRE)
                ||surface.is(net.minecraft.world.level.block.Blocks.SOUL_CAMPFIRE)||surface.is(net.minecraft.world.level.block.Blocks.CACTUS))continue;
            Vec3 to=floor.getLocation().add(0,.015,0);
            if(valid(p,to))return to;
        }
        return null;
    }
    static boolean valid(ServerPlayer p,Vec3 to){
        var w=p.serverLevel();
        if(p.position().distanceToSqr(to)<.36||p.position().distanceToSqr(to)>RANGE*RANGE)return false;
        AABB body=p.getDimensions(Pose.STANDING).makeBoundingBox(to).deflate(.002);
        if(!w.getWorldBorder().isWithinBounds(body)||to.y<w.getMinBuildHeight()+1||body.maxY>=w.getMaxBuildHeight()
            ||!w.noCollision(p,body)||w.containsAnyLiquid(body)
            ||!w.getEntities(p,body,e->e instanceof LivingEntity&&e.isAlive()&&!e.isSpectator()).isEmpty())return false;
        // A clear line to the destination AND its headspace: no blinking through a wall or ceiling.
        Vec3 eye=p.getEyePosition();
        for(double y:new double[]{.14,.88,1.62}){
            Vec3 arrival=to.add(0,y,0);
            if(w.clip(new ClipContext(eye,arrival,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()!=HitResult.Type.MISS)return false;
        }
        return true;
    }

    static boolean canReturn(ServerPlayer p,Vec3 at){
        var w=p.serverLevel();
        var box=p.getDimensions(p.getPose()).makeBoundingBox(at).deflate(.002);
        return w.hasChunkAt(BlockPos.containing(at))&&w.getWorldBorder().isWithinBounds(box)
            &&at.y>w.getMinBuildHeight()&&box.maxY<w.getMaxBuildHeight()&&w.noCollision(p,box)
            &&!w.containsAnyLiquid(box)&&w.getEntities(p,box,e->e instanceof LivingEntity&&e.isAlive()&&!e.isSpectator()).isEmpty();
    }

    private static final DustParticleOptions INK=new DustParticleOptions(new Vector3f(.15f,.044f,.24f),1.55f);
    private static final DustParticleOptions VIOLET=new DustParticleOptions(new Vector3f(.64f,.17f,.88f),1.03f);
    private static void puff(ServerLevel w,Vec3 at,float pitch){
        w.playSound(null,at.x,at.y+.85,at.z,SoundEvents.ENDERMAN_TELEPORT,SoundSource.PLAYERS,.58f,pitch*.83f);
        w.playSound(null,at.x,at.y+.85,at.z,SoundEvents.FIREWORK_ROCKET_BLAST,SoundSource.PLAYERS,.44f,pitch*.75f);
        w.sendParticles(ParticleTypes.LARGE_SMOKE,at.x,at.y+.94,at.z,19,.37,.53,.37,.047);
        w.sendParticles(INK,at.x,at.y+.97,at.z,35,.42,.53,.42,.018);
        w.sendParticles(VIOLET,at.x,at.y+1.02,at.z,20,.48,.50,.48,.014);
        w.sendParticles(ParticleTypes.REVERSE_PORTAL,at.x,at.y+1.06,at.z,15,.32,.43,.32,.095);
    }
}