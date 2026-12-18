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
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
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
        FROST(0x87f7ff, 14, SoundEvents.GLASS_PLACE),
        WIND(0x72f1c1, 10, SoundEvents.PLAYER_ATTACK_SWEEP),
        LIGHTNING(0xffdb66, 10, SoundEvents.TRIDENT_THUNDER),
        INFUSED(0x8acfff, 10, SoundEvents.TRIDENT_THUNDER);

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
            XGeneration.id("storm_input"), () -> "14", "14"::equals, "14"::equals);
    private static final Map<ServerPlayer,State> STATES=new WeakHashMap<>();
    static final int FIRE=-1, RELEASE=-2, CANCEL=-3, INFUSE=-8;
    static final int RIGHT_PRESS=-4, RIGHT_KEEP=-5, RIGHT_RELEASE=-6, RIGHT_CANCEL=-7;
    static final int RECHARGE_PRESS=-9, RECHARGE_KEEP=-10, RECHARGE_RELEASE=-11, AVATAR=-12, AVATAR_KEEP=-13, AVATAR_RELEASE=-14;
    // Raise both hands before the first draw from the vanilla cloud deck.
    static final int RECHARGE_WARMUP=30;
    private static final int RECHARGE_TIMEOUT=12, RECHARGE_LIGHTNING_INTERVAL=14;
    private static final int LEFT_START=4, LEFT_HELD=5, LEFT_RELEASE=6, LEFT_CANCEL=7, LEFT_TAP=8;
    static final int MAX_CHARGE=50;
    static int blades(long ticks) { return 1+(int)(Math.min(MAX_CHARGE,Math.max(0,ticks))*4/MAX_CHARGE); }
    private static class State {
        Weather mode=Weather.FROST, priorMode=Weather.FROST;
        boolean infused;
        int syncEnergy=-1, syncWeather=-1;
        boolean syncInfused,syncDashing,syncRecharging,syncAscending;
        long rechargeStart=-1,rechargeKeep,rechargeFirstGain=-1,lastRechargeRelease=Long.MIN_VALUE;
        double rechargeTravelTarget=Double.NaN;
        boolean rechargeTraveling() { return rechargeStart>=0 && Double.isFinite(rechargeTravelTarget); }
        int meleeTarget=-1;
        long meleeAt;
        float meleeStrength;
        long frostEnergyTick=Long.MIN_VALUE, toggledAt=Long.MIN_VALUE;
        long next, charging=-1, frostStart=-1, pulse;
        int[] arc=new int[0];
        final List<Flight> shots=new ArrayList<>();
    }

    public static final class WeatherAbility extends Ability {}

    public static void init(IEventBus bus) {
        DeferredRegister<Ability> abilities=DeferredRegister.create(Ability.REGISTRY.getRegistryKey(),XGeneration.ID);
        abilities.register("storm_weather", WeatherAbility::new);
        abilities.register(bus);
        WeatherEffects.register(bus);
        StormParalysis.register(bus);
        INPUT.registerMessage(3, ChargeState.class, (msg,b)->{
            b.writeResourceLocation(msg.dimension());
            b.writeVarInt(msg.player());
            b.writeByte(msg.energy());
            b.writeBoolean(msg.infused());
            b.writeByte(msg.weather());
            b.writeBoolean(msg.dashing());
            b.writeBoolean(msg.recharging());
            b.writeBoolean(msg.ascending());
        }, b->new ChargeState(b.readResourceLocation(), b.readVarInt(), b.readUnsignedByte(),
                b.readBoolean(), b.readUnsignedByte(), b.readBoolean(), b.readBoolean(), b.readBoolean()), (msg,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,()->()->acceptCharge(msg)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        StormFx.register(INPUT);
        StormInfusionFx.register(INPUT);
        INPUT.registerMessage(0, Integer.class, (i,b)->b.writeByte(i), b->(int)b.readByte(), (i,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->handle(c.getSender(),i));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    private record ChargeState(ResourceLocation dimension,int player,int energy,boolean infused,int weather,boolean dashing,boolean recharging,boolean ascending) {}

    private static void acceptCharge(ChargeState msg) {
        var level=net.minecraft.client.Minecraft.getInstance().level;
        if (level!=null && level.dimension().location().equals(msg.dimension()))
            StormControls.acceptChargeState(msg.player(),msg.energy(),msg.infused(),msg.weather(),
                    msg.dashing(),msg.recharging(),msg.ascending());
    }

    private static ChargeState snapshot(ServerPlayer p,State state,int energy) {
        boolean traveling=state.rechargeTraveling();
        return new ChargeState(p.level().dimension().location(),p.getId(),energy,state.infused,
                state.mode.ordinal(),StormThunderDash.active(p),state.rechargeStart>=0 && !traveling,traveling);
    }

    private static void sync(ServerPlayer p,State state) {
        int energy=StormEnergy.percentage(p), mode=state.mode.ordinal();
        boolean dashing=StormThunderDash.active(p), ascending=state.rechargeTraveling();
        boolean recharging=state.rechargeStart>=0 && !ascending;
        boolean changed=state.syncWeather!=mode || state.syncInfused!=state.infused
                || state.syncDashing!=dashing || state.syncRecharging!=recharging || state.syncAscending!=ascending;
        // Send energy only to its owner. Peers need only visual state.
        if (state.syncEnergy!=energy || changed || p.tickCount%40==0) {
            INPUT.send(PacketDistributor.PLAYER.with(()->p),snapshot(p,state,energy));
        }
        if (changed || ((dashing || recharging || ascending) && p.tickCount%8==0) || (state.infused && p.tickCount%40==0)) {
            INPUT.send(PacketDistributor.TRACKING_ENTITY.with(()->p),snapshot(p,state,0));
        }
        state.syncEnergy=energy;
        state.syncWeather=mode;
        state.syncInfused=state.infused;
        state.syncDashing=dashing;
        state.syncRecharging=recharging;
        state.syncAscending=ascending;
    }

    @SubscribeEvent
    public static void trackDash(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer target) {
            State state=STATES.get(target);
            if (state!=null && powered(target)) INPUT.send(PacketDistributor.PLAYER.with(()->observer),
                    snapshot(target,state,0));
        }
    }

    static void send(int command) { INPUT.sendToServer(command); }

    static boolean charging(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.rechargeStart>=0 && powered(p);
    }

    static boolean rechargeTraveling(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.rechargeTraveling() && powered(p);
    }

    static long lastRechargeRelease(ServerPlayer p) {
        State state=STATES.get(p);
        return state==null ? Long.MIN_VALUE : state.lastRechargeRelease;
    }

    static boolean infused(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.infused && powered(p);
    }

    static Weather mode(ServerPlayer p) {
        State state=STATES.get(p);
        return state==null ? Weather.FROST : state.mode;
    }

    static boolean powered(Player p) {
        return p!=null && p.isAlive() && !p.isSpectator() && SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }

    @SubscribeEvent
    public static void preventMelee(AttackEntityEvent event) {
        Player p=event.getEntity();
        if (!(p instanceof ServerPlayer server) || !powered(p) || StormParalysis.active(p)) return;
        State state=STATES.get(server);
        if (state==null || state.mode!=Weather.INFUSED || StormThunderDash.active(server)) {
            event.setCanceled(true);
            return;
        }
        // One primary target per vanilla swing. The natural sweep gets no extra lightning proc.
        if (valid(p,event.getTarget())) {
            state.meleeAt=p.level().getGameTime();
            state.meleeTarget=event.getTarget().getId();
            state.meleeStrength=p.getAttackStrengthScale(.5f);
        }
    }

    @SubscribeEvent
    public static void thunderMelee(net.minecraftforge.event.entity.living.LivingHurtEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer p)
                || event.getSource().getDirectEntity()!=p
                || !event.getSource().is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
                || mode(p)!=Weather.INFUSED || StormParalysis.active(p)) return;
        State state=STATES.get(p);
        LivingEntity first=event.getEntity();
        if (state==null || state.meleeAt!=p.level().getGameTime() || state.meleeTarget!=first.getId()) return;
        state.meleeTarget=-1;
        if (!StormEnergy.spend(p,3)) return;
        float strength=state.meleeStrength*state.meleeStrength;
        event.setAmount(event.getAmount()+3*strength);
        LivingEntity second=nearby(p,first,Set.of(first));
        if (second!=null) second.hurt(p.damageSources().indirectMagic(p,p),1.5f*strength);
        Vec3 primary=first.getBoundingBox().getCenter();
        StormInfusionFx.emit(p.serverLevel(),StormInfusionFx.Kind.MELEE,p.getId(),
                p.getEyePosition().add(0,-.48,0),primary,strength);
        if(second!=null) StormInfusionFx.emit(p.serverLevel(),StormInfusionFx.Kind.CHAIN,p.getId(),
                primary,second.getBoundingBox().getCenter(),strength);
    }

    static boolean valid(Player p, Entity e) {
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
        updateFlight(p);
        State state=STATES.get(p);
        if (!powered(p)) {
            if (state!=null) reset(p);
            else StormInfusionSpeed.clear(p);
            return;
        }
        if (state==null) {
            state=new State();
            STATES.put(p,state);
        }
        StormInfusionSpeed.update(p,state.infused);
        if (StormParalysis.active(p)) {
            StormRight.interrupt(p);
            StormThunderDash.stop(p);
            endRecharge(state);
        }
        tickRecharge(p,state);
        StormThunderDash.tick(p);
        StormRight.tick(p);
        sync(p,state);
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
        if (state.charging<0 && state.frostStart<0 && state.arc.length==0) return;
        if (!ready(p) || StormParalysis.active(p) || p.level().getGameTime()-state.pulse>10) stop(p,state);
    }

    private static final ResourceLocation OVERWORLD_SKY=ResourceLocation.tryParse("minecraft:overworld");
    static final double RECHARGE_CLOUD_HEIGHT=192;
    static final double RECHARGE_MIN_Y=RECHARGE_CLOUD_HEIGHT-12, RECHARGE_MAX_Y=RECHARGE_CLOUD_HEIGHT-8;
    private static final double RECHARGE_TRAVEL_Y=(RECHARGE_MIN_Y+RECHARGE_MAX_Y)*.5;

    static boolean inRechargeDimension(Player p) {
        return p!=null && OVERWORLD_SKY.equals(p.level().dimensionType().effectsLocation());
    }

    private static boolean withinRechargeBand(Player p) {
        return p.getY()>=RECHARGE_MIN_Y && p.getY()<=RECHARGE_MAX_Y;
    }

    static boolean nearRechargeClouds(Player p) {
        // The altitude gate is independent of the client's cloud rendering settings.
        return inRechargeDimension(p) && withinRechargeBand(p)
                && !p.level().getBlockCollisions(p,p.getBoundingBox().move(0,-.16,0)).iterator().hasNext();
    }

    private static boolean canHoldRecharge(ServerPlayer p) {
        return inRechargeDimension(p) && !p.isInWaterOrBubble() && !p.isInLava()
                && !p.isSleeping() && !p.isPassenger() && !p.isVehicle() && !p.isFallFlying()
                && p.containerMenu==p.inventoryMenu && !StormParalysis.active(p)
                && !dev.xgeneration.magik.Magik.gripped(p)
                && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p) && !StormThunderDash.active(p);
    }

    private static void endRecharge(State state) {
        state.rechargeStart=-1;
        state.rechargeTravelTarget=Double.NaN;
        state.rechargeFirstGain=-1;
    }

    private static void blockedRecharge(ServerPlayer p) {
        p.displayClientMessage(net.minecraft.network.chat.Component.translatable("hud.xgeneration.storm.recharge_blocked"),true);
    }

    private static void tickRecharge(ServerPlayer p,State state) {
        if(state.rechargeStart<0)return;
        long now=p.serverLevel().getGameTime(), age=now-state.rechargeStart;
        if(age<0 || now-state.rechargeKeep>RECHARGE_TIMEOUT || !canHoldRecharge(p)) {
            endRecharge(state);
            return;
        }
        StormChargeLock.tick(p);
        if(state.rechargeTraveling()) {
            if(!p.getAbilities().mayfly) {
                endRecharge(state);
                return;
            }
            var progress=StormRechargeTravel.step(p,state.rechargeTravelTarget,age);
            // Do not publish flight while the client is still grounded: vanilla deselects
            // regular flight automatically on ground. Use the existing permission once
            // the server has actually moved the player, including after a stray toggle.
            if(progress!=StormRechargeTravel.Progress.BLOCKED && !p.getAbilities().flying) {
                p.getAbilities().flying=true;
                p.onUpdateAbilities();
            }
            switch(progress) {
                case BLOCKED -> { blockedRecharge(p); endRecharge(state); return; }
                case MOVING -> { return; }
                case ARRIVED -> {
                    if(!nearRechargeClouds(p)) { blockedRecharge(p); endRecharge(state); return; }
                    state.rechargeTravelTarget=Double.NaN;
                    // Publish the transition before the first strike, even on the same tick.
                    sync(p,state);
                }
            }
        } else if(!nearRechargeClouds(p)) {
            endRecharge(state);
            return;
        }
        if(age<RECHARGE_WARMUP)return;
        if(!StormEnergy.recharge(p)) {
            endRecharge(state);
            return;
        }
        if(state.rechargeFirstGain<0)state.rechargeFirstGain=now;
        if((now-state.rechargeFirstGain)%RECHARGE_LIGHTNING_INTERVAL==0) {
            ServerLevel level=p.serverLevel();
            // Render a strike without spawning a LightningBolt (no fire, damage, or entity conversion).
            StormInfusionFx.emit(level,StormInfusionFx.Kind.RECHARGE_HIT,p.getId(),
                    p.getEyePosition().add(0,-.34,0),p.getLookAngle(),
                    (float)(StormEnergy.available(p)/StormEnergy.MAX));
            level.playSound(null,p.blockPosition(),SoundEvents.LIGHTNING_BOLT_IMPACT,SoundSource.PLAYERS,.55f,1.22f);
            level.playSound(null,p.blockPosition(),SoundEvents.TRIDENT_THUNDER,SoundSource.PLAYERS,.34f,1.55f);
        }
        if(StormEnergy.available(p)>=StormEnergy.MAX)endRecharge(state);
    }

    private static void reset(ServerPlayer p) {
        State old=STATES.remove(p);
        StormInfusionSpeed.clear(p);
        StormRight.clear(p);
        StormThunderDash.stop(p);
        if (old!=null) {
            stop(p,old);
            old.infused=false;
            endRecharge(old);
            old.mode=old.priorMode;
            sync(p,old);
        }
        StormCastNet.signal(p,LEFT_CANCEL);
    }

    @SubscribeEvent
    public static void leave(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && STATES.containsKey(p)) reset(p);
    }

    @SubscribeEvent
    public static void changeLevel(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && STATES.containsKey(p)) reset(p);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void die(LivingDeathEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && STATES.containsKey(p)) reset(p);
    }

    private static final String FLIGHT_GRANT="XGenerationStormFlight";
    private static final Set<ServerPlayer> AIRBORNE=Collections.newSetFromMap(new WeakHashMap<>());

    private static void updateFlight(ServerPlayer p) {
        boolean active=powered(p);
        var abilities=p.getAbilities();
        var data=p.getPersistentData();
        // Remember ownership across saves. Never revoke pre-existing flight.
        if (active && !p.isCreative() && !abilities.mayfly) {
            data.putBoolean(FLIGHT_GRANT,true);
            abilities.mayfly=true;
            p.onUpdateAbilities();
        } else if ((!active || p.isCreative()) && data.getBoolean(FLIGHT_GRANT)) {
            data.remove(FLIGHT_GRANT);
            if (!p.isCreative() && !p.isSpectator()) {
                abilities.flying=false;
                abilities.mayfly=false;
                p.onUpdateAbilities();
            }
        }
        if (active && abilities.flying && !p.isPassenger() && !p.onGround()) {
            p.fallDistance=0;
            if (AIRBORNE.add(p) || p.tickCount%10==0) StormFx.flight(p,true);
        } else if (AIRBORNE.remove(p)) StormFx.flight(p,false);
    }

    private static boolean ready(Player p) {
        return p.getMainHandItem().isEmpty() && !p.isUsingItem() && !p.isSleeping();
    }

    static void handle(ServerPlayer p,int command) {
        if (command==AVATAR_RELEASE) { StormAvatar.clear(p); return; }
        if (command==AVATAR_KEEP) { StormAvatar.keep(p); return; }
        if (!powered(p)) return;
        State state=STATES.computeIfAbsent(p,k->new State());
        long time=p.serverLevel().getGameTime();
        if (command==AVATAR) {
            if (state.rechargeStart<0 && !StormThunderDash.active(p) && StormAvatar.start(p)) {
                stop(p,state);
                StormRight.interrupt(p);
                sync(p,state);
            }
            return;
        }
        if ((StormAvatar.active(p) || StormAvatar.pinned(p)) && command!=RECHARGE_RELEASE) return;
        if (command==RECHARGE_RELEASE || command==RECHARGE_KEEP || command==RECHARGE_PRESS) {
            if(command==RECHARGE_RELEASE) {
                state.lastRechargeRelease=time;
                endRecharge(state);
            } else if(command==RECHARGE_KEEP) {
                if(state.rechargeStart>=0 && time-state.rechargeKeep<=RECHARGE_TIMEOUT)state.rechargeKeep=time;
            } else if(state.rechargeStart<0 && canHoldRecharge(p) && StormEnergy.available(p)<StormEnergy.MAX) {
                boolean travel=!withinRechargeBand(p);
                if(travel && (!p.getAbilities().mayfly || !StormRechargeTravel.clearRoute(p,RECHARGE_TRAVEL_Y))) {
                    blockedRecharge(p);
                    return;
                }
                if(!travel && !nearRechargeClouds(p))return;
                stop(p,state);
                StormRight.interrupt(p);
                state.rechargeStart=state.rechargeKeep=time;
                state.rechargeFirstGain=-1;
                state.rechargeTravelTarget=travel ? RECHARGE_TRAVEL_Y : Double.NaN;
                StormChargeLock.tick(p);
            }
            sync(p,state);
            return;
        }
        if (state.rechargeStart>=0) return;
        if (StormParalysis.active(p)) {
            StormRight.interrupt(p);
            StormThunderDash.stop(p);
            stop(p,state);
            return;
        }
        if (command==INFUSE) {
            if (state.toggledAt==time || p.isSleeping() || (!state.infused && !StormEnergy.spend(p,15))) return;
            state.toggledAt=time;
            stop(p,state);
            StormRight.interrupt(p);
            StormThunderDash.stop(p);
            if (!state.infused) {
                state.priorMode=state.mode;
                state.mode=Weather.INFUSED;
            } else state.mode=state.priorMode;
            state.infused=!state.infused;
            StormInfusionSpeed.update(p,state.infused);
            if(state.infused)StormInfusionFx.emit(p.serverLevel(),StormInfusionFx.Kind.AURA_ON,
                    p.getId(),p.position(),p.getLookAngle(),1f);
            p.serverLevel().playSound(null,p.blockPosition(),SoundEvents.TRIDENT_THUNDER,
                    SoundSource.PLAYERS,.45f,state.infused ? 1.6f : .85f);
            sync(p,state);
            return;
        }
        if (StormThunderDash.active(p)) return;
        if (command>=0) {
            if (command>=Weather.values().length) return;
            Weather nextMode=Weather.values()[command];
            if (state.infused ? nextMode!=Weather.LIGHTNING && nextMode!=Weather.INFUSED : nextMode==Weather.INFUSED) return;
            if (state.mode!=nextMode) {
                stop(p,state);
                StormRight.interrupt(p);
                state.mode=nextMode;
                sync(p,state);
            }
            p.displayClientMessage(net.minecraft.network.chat.Component.translatable(state.mode.key()),true);
            return;
        }
        if (command>=RIGHT_CANCEL && command<=RIGHT_PRESS) {
            StormRight.handle(p,state.mode,command);
            return;
        }
        ServerLevel level=p.serverLevel();
        long now=level.getGameTime();
        if (command==CANCEL || !ready(p)) {
            stop(p,state);
            return;
        }
        Weather mode=state.mode;
        if (mode==Weather.INFUSED) return; // This mode uses ordinary melee, never a remote cast.
        int count=0;
        if (mode==Weather.WIND) {
            if (command==FIRE) {
                boolean starting=state.charging<0;
                if (starting) {
                    if (now<state.next || !StormEnergy.spend(p,2)) return;
                    state.charging=now;
                }
                state.pulse=now;
                StormFx.charge(p,(int)Math.min(MAX_CHARGE,now-state.charging));
                StormCastNet.signal(p,starting ? LEFT_START : LEFT_HELD);
                return;
            }
            if (command!=RELEASE || state.charging<0) return;
            count=blades(now-state.charging);
            stopGameplay(p,state);
        } else if (command==RELEASE) {
            stop(p,state,LEFT_RELEASE);
            return;
        } else if (command!=FIRE) return;
        if (mode==Weather.LIGHTNING) {
            LivingEntity target=aim(p);
            if (target==null) { stop(p,state); return; }
            boolean strike=now>=state.next;
            boolean starting=state.arc.length==0;
            if (!strike && starting) return;
            if (strike) {
                if (!StormEnergy.spend(p,4)) { stop(p,state); return; }
                state.next=now+mode.delay;
                level.playSound(null,target.blockPosition(),mode.sound,SoundSource.PLAYERS,.38f,1.2f);
                if(state.infused)StormInfusionFx.emit(level,StormInfusionFx.Kind.THUNDER_LANCE,p.getId(),
                        p.getEyePosition().add(0,-.35,0),target.getBoundingBox().getCenter(),.8f);
            }
            if (strike || state.arc[0]!=target.getId()) state.arc=chain(p,target,strike,5);
            state.pulse=now;
            StormFx.arc(p,state.arc);
            StormCastNet.signal(p,starting ? LEFT_START : LEFT_HELD);
            return;
        }
        if (now<state.next) return;
        if (mode==Weather.WIND) {
            if (!StormEnergy.spend(p,count*1.3)) { StormCastNet.signal(p,LEFT_CANCEL); return; }
            state.next=now+mode.delay;
            launch(p,state,count);
            StormCastNet.signal(p,LEFT_RELEASE);
            return;
        }
        LivingEntity target=aim(p);
        if (target==null) { stop(p,state); return; }
        if (state.frostEnergyTick==now) return;
        if (!StormEnergy.spend(p,.45)) { stop(p,state); return; }
        state.frostEnergyTick=now;
        boolean starting=state.frostStart<0;
        if(starting) {
            state.frostStart=now;
            level.playSound(null,p.blockPosition(),mode.sound,SoundSource.PLAYERS,.38f,1.2f);
        }
        state.pulse=now;
        long age=now-state.frostStart;
        StormFx.fx(level,StormFx.Kind.FROST,p.getId(),p.position(),new Vec3(target.getId(),age,0));
        if((age+1)*FROST_SPEED>=p.getEyePosition().distanceTo(target.getBoundingBox().getCenter()))
            WeatherEffects.chill(target,p);
        StormCastNet.signal(p,starting ? LEFT_START : LEFT_HELD);
    }

    static final double FROST_SPEED=.85;

    private static void stop(ServerPlayer p,State state) {
        stop(p,state,LEFT_CANCEL);
    }

    private static void stop(ServerPlayer p,State state,int animation) {
        boolean active=state.charging>=0 || state.frostStart>=0 || state.arc.length>0;
        stopGameplay(p,state);
        if (active) StormCastNet.signal(p,animation);
    }

    private static void stopGameplay(ServerPlayer p,State state) {
        if(state.frostStart>=0) {
            state.frostStart=-1;
            StormFx.fx(p.serverLevel(),StormFx.Kind.FROST,p.getId(),p.position(),new Vec3(-1,0,0));
        }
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

    private static LivingEntity nearby(ServerPlayer p,LivingEntity from,Set<LivingEntity> hit) {
        return p.serverLevel().getEntitiesOfClass(LivingEntity.class,from.getBoundingBox().inflate(5),
                e->!hit.contains(e) && valid(p,e) && from.distanceToSqr(e)<=25 && from.hasLineOfSight(e))
                .stream().min(Comparator.comparingDouble(e->from.distanceToSqr(e))).orElse(null);
    }

    private static int[] chain(ServerPlayer p,LivingEntity first,boolean strike,int maxHops) {
        int[] path=new int[6];
        int count=0;
        Set<LivingEntity> hit=new HashSet<>();
        LivingEntity current=first;
        float damage=6;
        for (int hop=0;hop<=maxHops;hop++) {
            hit.add(current);
            path[count++]=current.getId();
            if (!strike || !current.hurt(p.damageSources().indirectMagic(p,p),damage)) break;
            StormRight.mark(p,current);
            if (hop==maxHops) break;
            var next=nearby(p,current,hit);
            if (next==null) break;
            current=next;
            damage*=.5f;
        }
        return Arrays.copyOf(path,count);
    }

}
