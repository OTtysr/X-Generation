package dev.xgeneration.nightcrawler;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.SwordItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;

public final class NightcrawlerRush {
    public static final int CAP=100,COST=25,BLINK_COST=5,RUSH_COOLDOWN=7;
    public static final double REACH=12;
    private static final String ENERGY="xgeneration.nightcrawler_energy",READY="xgeneration.nightcrawler_rush";
    private static final Map<ServerPlayer,Trip> TRIPS=new WeakHashMap<>();
    private static final Map<ServerPlayer,Integer> SHOWN=new WeakHashMap<>();
    private static final Map<ServerPlayer,Long> REGEN=new WeakHashMap<>();
    private static final class Trip{
        final ServerLevel world; final LivingEntity target; final long start;
        final Vec3 origin,velocity; final float yaw,pitch,fall;
        boolean struck;
        Trip(ServerPlayer p,LivingEntity target){
            world=p.serverLevel();this.target=target;start=world.getGameTime();
            origin=p.position();velocity=p.getDeltaMovement();yaw=p.getYRot();pitch=p.getXRot();fall=p.fallDistance;
        }
    }
    private NightcrawlerRush(){}
    static void register(){MinecraftForge.EVENT_BUS.addListener(NightcrawlerRush::tick);}
    static boolean busy(ServerPlayer p){return TRIPS.containsKey(p);}
    public static boolean handFree(Player p){
        var stack=p.getMainHandItem();
        return stack.isEmpty()||stack.getItem() instanceof SwordItem;
    }
    public static LivingEntity target(Player p){
        var hit=findAimed(p,REACH);
        return hostile(p,hit)?hit:null;
    }
    static LivingEntity findAimed(Player p,double range){
        var w=p.level();
        var eye=p.getEyePosition();var direction=p.getLookAngle();
        var end=w.clip(new ClipContext(eye,eye.add(direction.scale(range)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
        double nearest=eye.distanceToSqr(end);
        LivingEntity chosen=null;
        for(var e:w.getEntitiesOfClass(LivingEntity.class,p.getBoundingBox().expandTowards(direction.scale(range)).inflate(.75),
                 e->e!=p&&e.isAlive()&&e.isPickable()&&!e.isSpectator())){
            // Respect the first entity hit, including neutral mobs and teammates in front.
            var hit=e.getBoundingBox().inflate(.12).clip(eye,end);
            if(hit.isPresent()&&eye.distanceToSqr(hit.get())<nearest){
                nearest=eye.distanceToSqr(hit.get());chosen=e;
            }
        }
        return chosen;
    }

    static boolean hostile(Player p,LivingEntity e){
        if(e==null||!e.isAlive()||e.isSpectator()||p.isAlliedTo(e))return false;
        if(e instanceof Enemy)return true;
        // Empty-hand crouch-clicking another Nightcrawler is reserved for joining their group.
        return e instanceof Player q&&!(p.getMainHandItem().isEmpty()&&Nightcrawler.powered(q))&&p.canHarmPlayer(q)
            &&(!(p instanceof ServerPlayer s)||s.getServer().isPvpAllowed());
    }
    public static int energy(ServerPlayer p){
        return p.getPersistentData().contains(ENERGY)?Mth.clamp(p.getPersistentData().getInt(ENERGY),0,NightcrawlerProgress.cap(p)):NightcrawlerProgress.cap(p);
    }
    static void invalidateDisplay(ServerPlayer p){SHOWN.remove(p);}
    private static void publish(ServerPlayer p,int charge){
        Integer previous=SHOWN.put(p,charge);
        if(previous==null||previous!=charge)NightcrawlerMotion.status(p,0,charge);
    }

    static void pay(ServerPlayer p,int amount,int delay){
        int remaining=Math.max(0,energy(p)-amount);
        p.getPersistentData().putInt(ENERGY,remaining);
        REGEN.put(p,p.level().getGameTime()+delay);
        publish(p,remaining);
    }

    public static boolean start(ServerPlayer p){
        if(NightcrawlerSting.target(p)!=null||!p.isShiftKeyDown()||!handFree(p)||!Nightcrawler.canCast(p)||!Nightcrawler.ready(p,READY))return false;
        LivingEntity enemy=target(p);
        if(enemy==null)return false;
        int charge=energy(p);
        if(charge<COST){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.rush_energy",COST),true);
            return false;
        }
        Vec3 forward=Vec3.directionFromRotation(0,enemy.getYRot());
        double spacing=Math.max(1.18,enemy.getBbWidth()*.5+p.getBbWidth()*.5+.27);
        Vec3 destination=null;
        double left=forward.x*(p.getZ()-enemy.getZ())-forward.z*(p.getX()-enemy.getX())>=0?1:-1;
        for(double angle:new double[]{0,left*.86,-left*.86,left*1.46,-left*1.46}){
            Vec3 hint=enemy.position().subtract(forward.yRot((float)angle).scale(spacing));
            Vec3 spot=Nightcrawler.nearSurface(p,hint,enemy.getY(),0);
            if(spot==null||p.position().distanceToSqr(spot)>14*14)continue;
            Vec3 radial=spot.subtract(enemy.position()).multiply(1,0,1).normalize();
            if(radial.dot(forward)>.035)continue;
            destination=Nightcrawler.approved(p,spot);
            if(destination!=null)break;
        }
        if(destination==null){
            p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.no_landing"),true);
            return false;
        }
        var trip=new Trip(p,enemy);
        NightcrawlerAgility.clearGrip(p);
        TRIPS.put(p,trip);
        pay(p,COST,35);
        Nightcrawler.spend(p,READY,RUSH_COOLDOWN);
        Vec3 aim=enemy.getEyePosition().subtract(destination.add(0,p.getEyeHeight(),0));
        Nightcrawler.move(p,destination,(float)(Mth.atan2(-aim.x,aim.z)*180/Math.PI),
            (float)(-Mth.atan2(aim.y,aim.horizontalDistance())*180/Math.PI),true);
        NightcrawlerProgress.completed(p);
        return true;
    }

    private static void tick(TickEvent.PlayerTickEvent e){
        if(e.phase!=TickEvent.Phase.END||!(e.player instanceof ServerPlayer p))return;
        long now=p.level().getGameTime();
        Trip trip=TRIPS.get(p);
        if(trip!=null){
            if(!p.isAlive()||trip.world!=p.level()){
                TRIPS.remove(p);
            }else{
                long age=now-trip.start;
                if(age>=2&&!trip.struck&&age<=5){
                    trip.struck=true;
                    LivingEntity target=trip.target;
                    if(target.level()==p.level()&&hostile(p,target)&&target.distanceToSqr(p)<10
                        &&p.hasLineOfSight(target)){
                        p.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
                        if(target.hurt(p.damageSources().playerAttack(p),6f)){
                            trip.world.sendParticles(ParticleTypes.SWEEP_ATTACK,target.getX(),target.getY()+target.getBbHeight()*.56,target.getZ(),1,0,0,0,0);
                            trip.world.playSound(null,target.blockPosition(),SoundEvents.PLAYER_ATTACK_SWEEP,SoundSource.PLAYERS,.70f,1.24f);
                        }
                    }
                }
                if(age>=6){
                    TRIPS.remove(p);
                    Vec3 home=trip.origin;
                    boolean exact=Nightcrawler.canReturn(p,home);
                    if(!exact){
                        home=null;
                        for(Vec3 d:new Vec3[]{new Vec3(.68,0,0),new Vec3(-.68,0,0),new Vec3(0,0,.68),new Vec3(0,0,-.68)}){
                            Vec3 candidate=Nightcrawler.nearSurface(p,trip.origin.add(d),trip.origin.y,0);
                            if(candidate!=null){home=candidate;break;}
                        }
                    }
                    if(home!=null){
                        Nightcrawler.move(p,home,trip.yaw,trip.pitch,true);
                        if(exact){
                            p.setDeltaMovement(trip.velocity);
                            p.fallDistance=trip.fall;
                        }
                    }else p.displayClientMessage(Component.translatable("message.xgeneration.nightcrawler.return_blocked"),true);
                }
            }
        }
        if(!Nightcrawler.powered(p)){SHOWN.remove(p);NightcrawlerProgress.invalidate(p);REGEN.remove(p);return;}
        int charge=energy(p);
        if(charge<NightcrawlerProgress.cap(p)&&now>=REGEN.getOrDefault(p,0L)){
            charge++;p.getPersistentData().putInt(ENERGY,charge);
            REGEN.put(p,now+5);
        }
        NightcrawlerProgress.publish(p);
        publish(p,charge);
    }
}