package dev.xgeneration.nightcrawler;

import java.util.UUID;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingJumpEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

public final class NightcrawlerAgility {
    private static final UUID STRIDE=UUID.fromString("80567b10-e0e3-48b6-b61d-74a3da03a8e2");
    private static final UUID HANDS=UUID.fromString("565cb381-8649-4de1-9d03-fb75d162caef");
    public static final int HOLD_TICKS=30;
    public static final int SIDE=1,JUMP_OFF=3,FRONT=4,BACKFLIP=5;
    private static final java.util.Map<ServerPlayer,Grip> GRIPS=new java.util.WeakHashMap<>();
    private static final class Grip{
        Direction wall; Vec3 anchor; long started;
        int mode,side; boolean used,done;
    }
    private NightcrawlerAgility(){}
    static void register(){
        var bus=MinecraftForge.EVENT_BUS;
        bus.addListener(NightcrawlerAgility::tick);
        bus.addListener(NightcrawlerAgility::jump);
        bus.addListener(NightcrawlerAgility::fall);
        bus.addListener(NightcrawlerAgility::tracking);
    }
    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        updateGrip(p);
        if(p.tickCount%5!=0)return;
        boolean active=p.isAlive()&&!p.isSpectator()&&Nightcrawler.powered(p);
        adjust(p.getAttribute(Attributes.MOVEMENT_SPEED),STRIDE,"nightcrawler agility",.15,active);
        adjust(p.getAttribute(Attributes.ATTACK_SPEED),HANDS,"nightcrawler reflexes",.18,active);
    }
    private static void adjust(AttributeInstance a,UUID id,String name,double amount,boolean active){
        if(a==null)return;
        if(active&&a.getModifier(id)==null)a.addTransientModifier(new AttributeModifier(id,name,amount,AttributeModifier.Operation.MULTIPLY_TOTAL));
        else if(!active&&a.getModifier(id)!=null)a.removeModifier(id);
    }
    private static void jump(LivingJumpEvent e){
        if(e.getEntity() instanceof Player p&&Nightcrawler.powered(p)&&!p.isInWaterOrBubble())
            p.setDeltaMovement(p.getDeltaMovement().add(0,.085,0));
    }
    private static void fall(LivingHurtEvent e){
        if(e.getEntity() instanceof ServerPlayer p&&Nightcrawler.powered(p)
            &&e.getSource().is(net.minecraft.world.damagesource.DamageTypes.FALL))
            e.setAmount(e.getAmount()*.25f);
    }

    public static int mode(ServerPlayer p){
        var g=GRIPS.get(p);return g==null?0:g.mode;
    }

    private static boolean canGrip(ServerPlayer p){
        return !p.onGround()&&p.isShiftKeyDown()&&!p.isInWaterOrBubble()&&!p.isInLava()
            &&!p.isFallFlying()&&!p.getAbilities().flying&&!p.onClimbable()&&Nightcrawler.canCast(p);
    }

    private static boolean touches(ServerPlayer p,Direction toward){
        if(toward==null)return false;
        Vec3 axis=Vec3.atLowerCornerOf(toward.getNormal());
        var body=p.getBoundingBox();
        var band=new net.minecraft.world.phys.AABB(body.minX+.015,body.minY+.33,body.minZ+.015,
            body.maxX-.015,body.minY+1.38,body.maxZ-.015);
        return p.serverLevel().getBlockCollisions(p,band.expandTowards(axis.scale(.33))).iterator().hasNext();
    }

    private static Direction findWall(ServerPlayer p){
        Direction near=null;double score=-2;
        for(Direction d:Direction.Plane.HORIZONTAL)if(touches(p,d)){
            double aim=p.getLookAngle().dot(Vec3.atLowerCornerOf(d.getNormal()));
            if(aim>score){near=d;score=aim;}
        }
        return near;
    }
    public static int stance(Direction wall,float view,int previous){
        float turn=Math.abs(net.minecraft.util.Mth.wrapDegrees(view-wall.toYRot()));
        return turn<(previous==FRONT?61:previous==SIDE?44:52)?FRONT:SIDE;
    }

    private static void change(ServerPlayer p,Grip g,int value){
        if(g.mode==value)return;
        g.mode=value;NightcrawlerMotion.status(p,1,value);
        NightcrawlerMotion.wall(p,value,g.wall,g.side);
    }

    static void clearGrip(ServerPlayer p){
        var g=GRIPS.get(p);
        if(g==null)return;
        change(p,g,0);
        g.wall=null;g.anchor=null;
    }

    private static void updateGrip(ServerPlayer p){
        var g=GRIPS.get(p);
        if(p.onGround()||p.isInWaterOrBubble()||!p.isAlive()||!Nightcrawler.powered(p)){
            if(g!=null){change(p,g,0);GRIPS.remove(p);}
            return;
        }
        long now=p.level().getGameTime();
        if(g!=null&&g.used&&now-g.started>=HOLD_TICKS){
            g.done=true;clearGrip(p);return;
        }
        if(!canGrip(p)){clearGrip(p);return;}
        Direction wall=g!=null&&touches(p,g.wall)?g.wall:findWall(p);
        if(wall==null){clearGrip(p);return;}
        if(g==null){g=new Grip();GRIPS.put(p,g);}
        if(g.done)return;
        boolean reattach=g.wall!=wall||g.mode==0;
        if(reattach){
            g.wall=wall;g.anchor=p.position();g.side=wallSide(wall,p.getYRot());
            if(!g.used){g.used=true;g.started=now;}
        }
        int pose=stance(wall,p.getYRot(),g.mode);
        int nextSide=wallSide(wall,p.getYRot());
        float turn=Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot()-wall.toYRot()));
        // At the rear wrap, hold the same side rather than oscillate as the camera crosses 180 degrees.
        if(pose==SIDE&&g.mode==SIDE&&g.side!=nextSide&&turn<156){
            g.side=nextSide;NightcrawlerMotion.wall(p,SIDE,g.wall,g.side);
        }else if(reattach||pose!=g.mode)g.side=nextSide;
        change(p,g,pose);
        if(g.anchor!=null&&p.position().distanceToSqr(g.anchor)<.16)p.setPos(g.anchor.x,g.anchor.y,g.anchor.z);
        p.setDeltaMovement(Vec3.ZERO);
        p.resetFallDistance();
    }

    public static int wallSide(Direction wall,float yaw){
        float left=Math.abs(net.minecraft.util.Mth.wrapDegrees(wall.toYRot()+90-yaw));
        float right=Math.abs(net.minecraft.util.Mth.wrapDegrees(wall.toYRot()-90-yaw));
        return left<=right?1:-1;
    }
    private static void tracking(net.minecraftforge.event.entity.player.PlayerEvent.StartTracking e){
        if(!(e.getEntity() instanceof ServerPlayer viewer)||!(e.getTarget() instanceof ServerPlayer target))return;
        var g=GRIPS.get(target);
        if(g!=null&&g.mode!=0&&g.wall!=null)NightcrawlerMotion.wallTo(viewer,target,g.mode,g.wall,g.side);
    }

    public static Vec3 backflipVelocity(Direction wall){
        return Vec3.atLowerCornerOf(wall.getNormal()).scale(-.64).add(0,.56,0);
    }

    public static Vec3 aimedVelocity(Direction wall,Vec3 aim){
        Vec3 into=Vec3.atLowerCornerOf(wall.getNormal());
        Vec3 look=aim.normalize();
        Vec3 plane=look.multiply(.73,0,.73);
        double normal=plane.dot(into);
        // Preserve the aim's tangent and pitch, but reserve clearance from the solid wall.
        if(normal>-.24)plane=plane.subtract(into.scale(normal+.24));
        return plane.add(0,net.minecraft.util.Mth.clamp(.20+look.y*.67,-.40,.76),0);
    }

    public static boolean wallKick(ServerPlayer p){
        var g=GRIPS.get(p);
        if(g==null||(g.mode!=SIDE&&g.mode!=FRONT)||g.done||!canGrip(p)||!touches(p,g.wall)
            ||p.level().getGameTime()-g.started>=HOLD_TICKS)return false;
        Vec3 axis=Vec3.atLowerCornerOf(g.wall.getNormal());
        Vec3 point=p.position().add(axis.scale(.38)).add(0,.90,0);
        Direction wall=g.wall;
        boolean flip=stance(wall,p.getYRot(),g.mode)==FRONT;
        clearGrip(p);
        NightcrawlerMotion.wall(p,flip?BACKFLIP:JUMP_OFF,wall,g.side);
        g.done=true;
        p.setDeltaMovement(flip?backflipVelocity(wall):aimedVelocity(wall,p.getLookAngle()));
        p.hurtMarked=true;
        p.resetFallDistance();
        p.serverLevel().sendParticles(ParticleTypes.CLOUD,point.x,point.y,point.z,7,.12,.21,.12,.025);
        p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.PLAYER_ATTACK_KNOCKBACK,SoundSource.PLAYERS,.46f,1.36f);
        return true;
    }
}