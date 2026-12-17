package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.Ability;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class Storm {
    public enum Weather {
        FOG(0xc8d6e5, 12, SoundEvents.FIRE_EXTINGUISH),
        FROST(0x87f7ff, 14, SoundEvents.GLASS_PLACE),
        WIND(0x72f1c1, 10, SoundEvents.PLAYER_ATTACK_SWEEP),
        LIGHTNING(0xffdb66, 10, SoundEvents.TRIDENT_THUNDER);

        final int rgb, delay;
        final SoundEvent sound;

        Weather(int rgb, int delay, SoundEvent sound) {
            this.rgb=rgb;
            this.delay=delay;
            this.sound=sound;
        }

        String key() { return "weather.xgeneration."+name().toLowerCase(Locale.ROOT); }
    }

    static final ResourceLocation ID=XGeneration.id("storm");
    private static final SimpleChannel INPUT=NetworkRegistry.newSimpleChannel(
            XGeneration.id("storm_input"), () -> "4", "4"::equals, "4"::equals);
    private static final Map<ServerPlayer,State> STATES=new WeakHashMap<>();
    static final int FIRE=-1, RELEASE=-2, CANCEL=-3;
    static final int MAX_CHARGE=50;
    static int blades(long ticks) { return 1+(int)(Math.min(MAX_CHARGE,Math.max(0,ticks))*4/MAX_CHARGE); }
    private static class State {
        Weather mode=Weather.FOG;
        long next, charging=-1, pulse;
        int[] arc=new int[0];
        final List<Flight> shots=new ArrayList<>();
    }

    public static final class WeatherAbility extends Ability {}

    public static void init(IEventBus bus) {
        DeferredRegister<Ability> abilities=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
        abilities.register("storm_weather", WeatherAbility::new);
        abilities.register(bus);
        WeatherEffects.register(bus);
        StormFx.register(INPUT);
        INPUT.registerMessage(0, Integer.class, (i,b)->b.writeByte(i), b->(int)b.readByte(), (i,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->handle(c.getSender(),i));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    static void send(int command) { INPUT.sendToServer(command); }

    static boolean powered(Player p) {
        return p!=null && p.isAlive() && !p.isSpectator() && SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }

    @SubscribeEvent
    public static void preventMelee(AttackEntityEvent event) {
        if (powered(event.getEntity())) event.setCanceled(true);
    }

    private static boolean valid(Player p, Entity e) {
        return e instanceof LivingEntity && e!=p && e.isAlive() && e.isPickable() && !e.isSpectator()
                && !p.isAlliedTo(e) && !(e instanceof TamableAnimal pet && pet.isOwnedBy(p))
                && (!(e instanceof Player other) || (!other.isCreative() && p.canHarmPlayer(other)));
    }

    static LivingEntity aim(Player p) {
        Vec3 start=p.getEyePosition(), ray=p.getLookAngle().scale(32);
        var level=p.level();
        Vec3 end=level.clip(new ClipContext(start,start.add(ray),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getLocation();
        var hit=ProjectileUtil.getEntityHitResult(level,p,start,end,
                p.getBoundingBox().expandTowards(end.subtract(start)).inflate(1),e->valid(p,e),.1f);
        return hit==null ? null : (LivingEntity)hit.getEntity();
    }

    @SubscribeEvent
    public static void validateCharge(net.minecraftforge.event.TickEvent.PlayerTickEvent event) {
        if (event.phase!=net.minecraftforge.event.TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        State state=STATES.get(p);
        if (state==null) return;
        if (!state.shots.isEmpty()) {
            if (!powered(p)) state.shots.clear();
            else {
                // Apply bleeding after this tick's collisions: blades landing together
                // must not proc the wound they are still creating.
                Set<LivingEntity> wounded=new HashSet<>();
                state.shots.removeIf(shot->shot.tick(p,wounded));
                wounded.forEach(WeatherEffects::bleed);
            }
        }
        if (state.charging<0 && state.arc.length==0) return;
        if (!powered(p) || !ready(p) || p.level().getGameTime()-state.pulse>10) stop(p,state);
    }

    private static boolean ready(Player p) {
        return p.getMainHandItem().isEmpty() && !p.isUsingItem() && !p.isSleeping();
    }

    static void handle(ServerPlayer p,int command) {
        if (!powered(p)) return;
        State state=STATES.computeIfAbsent(p,k->new State());
        if (command>=0 && command<Weather.values().length) {
            stop(p,state);
            state.mode=Weather.values()[command];
            p.displayClientMessage(net.minecraft.network.chat.Component.translatable(state.mode.key()),true);
            return;
        }
        ServerLevel level=p.serverLevel();
        long now=level.getGameTime();
        if (command==CANCEL || !ready(p)) {
            stop(p,state);
            return;
        }
        Weather mode=state.mode;
        int count=0;
        if (mode==Weather.WIND) {
            if (command==FIRE) {
                if (state.charging<0) {
                    if (now<state.next) return;
                    state.charging=now;
                }
                state.pulse=now;
                StormFx.charge(p,(int)Math.min(MAX_CHARGE,now-state.charging));
                return;
            }
            if (command!=RELEASE || state.charging<0) return;
            count=blades(now-state.charging);
            stop(p,state);
        } else if (command!=FIRE) return;
        if (mode==Weather.LIGHTNING) {
            LivingEntity target=aim(p);
            if (target==null) { stop(p,state); return; }
            boolean strike=now>=state.next;
            if (!strike && state.arc.length==0) return;
            if (strike) {
                state.next=now+mode.delay;
                level.playSound(null,target.blockPosition(),mode.sound,SoundSource.PLAYERS,.38f,1.2f);
            }
            if (strike || state.arc[0]!=target.getId()) state.arc=chain(p,target,strike);
            state.pulse=now;
            StormFx.arc(p,state.arc);
            return;
        }
        if (now<state.next) return;
        if (mode==Weather.WIND) {
            state.next=now+mode.delay;
            launch(p,state,count);
            return;
        }
        LivingEntity target=aim(p);
        if (target==null) return;
        state.next=now+mode.delay;
        Vec3 at=target.getBoundingBox().getCenter();
        Vec3 start=p.getEyePosition().add(0,-.28,0);
        level.playSound(null,at.x,at.y,at.z,mode.sound,SoundSource.PLAYERS,.38f,1.2f);
        StormFx.fx(level,StormFx.Kind.valueOf(mode.name()),p.getId(),start,at);
        switch (mode) {
            case FOG -> WeatherEffects.fog(target);
            case FROST -> WeatherEffects.freeze(target);
            default -> throw new IllegalStateException();
        }
    }

    private static void stop(ServerPlayer p,State state) {
        if (state.charging>=0) StormFx.charge(p,-1);
        if (state.arc.length>0) {
            state.arc=new int[0];
            StormFx.arc(p,state.arc);
        }
        state.charging=-1;
    }

    static Vec3 rack(Vec3 eye,float yaw,int slot) {
        Vec3 forward=Vec3.directionFromRotation(0,yaw);
        Vec3 right=forward.cross(new Vec3(0,1,0));
        int side=slot==0?0:slot%2==1?-1:1;
        double angle=side*((slot+1)/2)*.72;
        return eye.subtract(forward.scale(.87)).add(right.scale(1.8*Math.sin(angle)))
                .add(0,1.6*Math.cos(angle)-.18,0);
    }

    // Use the actual reticle intersection, including the surface of nearby blocks.
    static Vec3 windGoal(Player p, Vec3 eye, Vec3 view) {
        Vec3 end=p.level().clip(new ClipContext(eye,eye.add(view.scale(32)),
                ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getLocation();
        var hit=ProjectileUtil.getEntityHitResult(p,eye,end,new AABB(eye,end).inflate(1),
                e->valid(p,e),eye.distanceToSqr(end));
        return hit==null ? end : hit.getLocation();
    }

    private static int serial;
    private static void launch(ServerPlayer p,State state,int count) {
        var level=p.serverLevel();
        Vec3 eye=p.getEyePosition();
        Vec3 goal=windGoal(p,eye,p.getLookAngle());
        level.playSound(null,p.blockPosition(),Weather.WIND.sound,SoundSource.PLAYERS,.7f,1.4f);
        for (int i=0;i<count;i++) {
            Vec3 start=rack(eye,p.getYRot(),i);
            var wall=level.clip(new ClipContext(eye,start,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if (wall.getType()!=HitResult.Type.MISS) {
                StormFx.fx(level,StormFx.Kind.IMPACT,++serial,eye,wall.getLocation());
                continue;
            }
            Flight shot=new Flight(++serial,level,start,goal.subtract(start).normalize().scale(1.65));
            state.shots.add(shot);
            StormFx.fx(level,StormFx.Kind.WIND,shot.id,start,shot.velocity);
        }
    }

    private static final class Flight {
        final int id;
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        final Vec3 velocity;
        Vec3 pos;
        int age;

        Flight(int id,ServerLevel level,Vec3 origin,Vec3 velocity) {
            this.id=id;
            dimension=level.dimension();
            pos=origin;
            this.velocity=velocity;
        }

        boolean tick(ServerPlayer p,Set<LivingEntity> wounded) {
            ServerLevel level=p.serverLevel();
            if (dimension!=level.dimension()) return true;
            var wall=level.clip(new ClipContext(pos,pos.add(velocity),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            Vec3 end=wall.getLocation();
            var hit=ProjectileUtil.getEntityHitResult(level,p,pos,end,new AABB(pos,end).inflate(.5),
                    e->valid(p,e),.22f);
            if (hit!=null) {
                var victim=(LivingEntity)hit.getEntity();
                if (WeatherEffects.blade(p,victim)) wounded.add(victim);
                end=hit.getLocation();
            }
            if (hit!=null || wall.getType()!=HitResult.Type.MISS || ++age>=21) {
                StormFx.fx(level,StormFx.Kind.IMPACT,id,pos,end);
                return true;
            }
            pos=end;
            return false;
        }
    }

    private static int[] chain(ServerPlayer p,LivingEntity first,boolean strike) {
        int[] path=new int[6];
        int count=0;
        Set<LivingEntity> hit=new HashSet<>();
        LivingEntity current=first;
        float damage=6;
        for (int hop=0;hop<=5;hop++) {
            hit.add(current);
            path[count++]=current.getId();
            if (!strike || !current.hurt(p.damageSources().indirectMagic(p,p),damage) || hop==5) break;
            LivingEntity from=current;
            var next=p.serverLevel().getEntitiesOfClass(LivingEntity.class,from.getBoundingBox().inflate(5),
                    e->!hit.contains(e) && valid(p,e) && from.distanceToSqr(e)<=25 && from.hasLineOfSight(e))
                    .stream().min(Comparator.comparingDouble(e->from.distanceToSqr(e))).orElse(null);
            if (next==null) break;
            current=next;
            damage*=.5f;
        }
        return Arrays.copyOf(path,count);
    }

}
