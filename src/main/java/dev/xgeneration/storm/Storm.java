package dev.xgeneration.storm;

import dev.xgeneration.XGeneration;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.sounds.*;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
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
    private static final String SAVED_WEATHER="XGenerationStormWeather";
    private static final SimpleChannel INPUT=NetworkRegistry.newSimpleChannel(
            XGeneration.id("storm_input"), () -> "30", "30"::equals, "30"::equals);
    private static final Map<ServerPlayer,State> STATES=new WeakHashMap<>();
    static final int FIRE=-1, RELEASE=-2, CANCEL=-3, INFUSE=-8;
    static final int RIGHT_PRESS=-4, RIGHT_KEEP=-5, RIGHT_RELEASE=-6, RIGHT_CANCEL=-7;
    static final int RECHARGE_PRESS=-9, RECHARGE_KEEP=-10, RECHARGE_RELEASE=-11, AVATAR=-12, AVATAR_KEEP=-13, AVATAR_RELEASE=-14;
    static final int COMBAT_TOGGLE=-15;
    static final int FLIGHT_START=-16, FLIGHT_KEEP=-17, FLIGHT_RELEASE=-18, FLIGHT_LOWER=-19;
    static final int WIND_CURTAIN=-20, WIND_CURTAIN_KEEP=-21, WIND_CURTAIN_RELEASE=-22;
    static final int CYCLONE_DRILL=-23, CYCLONE_DRILL_KEEP=-24, CYCLONE_DRILL_RELEASE=-25, CYCLONE_DRILL_CANCEL=-26;
    static final int GROUND_FOG=-27, WIND_SELF_GUST=-28, LIGHTNING_KEEP=-29, ROLLING_THUNDERCLOUD=-30;
    static final int VORTEX_START=-31, VORTEX_KEEP=-32, VORTEX_RELEASE=-33, VORTEX_CANCEL=-34;
    static final int CONDUCTIVE_RAIN=-35, FLIGHT_BOOST_KEEP=-39, FLIGHT_BOOST_RELEASE=-40;
    static final int LIGHTNING_COST=4, LIGHTNING_KEEP_TICKS=4;
    static final int EYE_POWERED=1, EYE_WEATHER_ARCS=2;
    static final int OVERFLOW_INTAKE=1, OVERFLOW_BREAKTHROUGH=2;
    private static final int EYE_WEATHER_BEAT=5;
    static final double LIGHTNING_RANGE=8.0, LIGHTNING_RANGE_TWO=10.0;
    private static final int LIGHTNING_LEASE=12, LIGHTNING_VISUAL_TICKS=2;
    private static final int[] EMPTY_ARC=new int[0];
    static final int CYCLONE_DRILL_CHARGE_TICKS=12;
    private static final int DRILL_CHARGE_LEASE_TICKS=10, DRILL_CHARGE_CUE_TICKS=10;
    // Kept for disabled legacy visuals and the historical smoke fixture.
    static final int RECHARGE_WARMUP=30;
    static final double RECHARGE_CLOUD_HEIGHT=192;
    static final double RECHARGE_MIN_Y=RECHARGE_CLOUD_HEIGHT-12, RECHARGE_MAX_Y=RECHARGE_CLOUD_HEIGHT-8;
    static final double FROST_SPEED=.85;

    private static final int LEFT_START=4, LEFT_HELD=5, LEFT_RELEASE=6, LEFT_CANCEL=7;
    private static final int RIGHT_START_ANIM=0, RIGHT_HELD_ANIM=1, RIGHT_RELEASE_ANIM=2, RIGHT_CANCEL_ANIM=3;
    private static final int RIGHT_TIMEOUT=12, RIGHT_COOLDOWN=20, WIND_GUST_COST=6, STRIKE_DELAY=8;
    static final int MAX_CHARGE=50;
    static int blades(long ticks) { return 1+(int)(Math.min(MAX_CHARGE,Math.max(0,ticks))*4/MAX_CHARGE); }
    private static long windChargeVisual(Player p,long actual) {
        return StormProgression.isLevelTwo(p) ? actual*MAX_CHARGE/42 : actual;
    }

    private static class State {
        Weather mode;
        boolean combat;
        int syncEnergy=-1, syncEnergyCapacity=-1, syncWeather=-1, syncFlightTicks=-1, syncCurtainTicks,syncEyeGlow;
        boolean syncCombat,syncFlying,syncGliding,syncHovering,syncLightningAiming,syncLevelTwo,syncBoosting;
        long nextEyeWeather=Long.MIN_VALUE;
        boolean eyeWeather,syncSparking,syncOverflowIntake;
        int syncOverflowPoints=-1;
        long sparkingUntil,lastCloudOverflow=Long.MIN_VALUE;
        long nextCombatToggle,nextWeatherToggle,nextCycloneDrill;
        long drillChargeStart=-1,drillChargeExpires,drillChargeNextCue;
        long next,charging=-1,pulse;
        long nextRight,rightHeld=-1,rightPulse;
        PendingStrike strike;
        StormCycloneDrill cycloneDrill;
        StormGroundFog groundFog;
        StormRollingCloud rollingCloud;
        StormConductiveRain conductiveRain;
        StormLevelTwoWeather stormTwo,naturalStorm,cloudIntake;
        boolean rightCloudGesture;
        final StormConvergenceState convergence=new StormConvergenceState();
        long convergencePreview=-1,nextConvergenceCue;
        Vec3 convergenceAnchor;
        StormReverseVortex reverseVortex;
        long nextVortex, nextVortexAttempt;
        long nextGroundFog,nextRollingCloud,nextConductiveRain;
        boolean lightningHeld;
        long lightningExpires,nextLightningVisual,nextLightningContact;
        BlockPos lightningContact;
        int[] arc=EMPTY_ARC;
        final List<Flight> shots=new ArrayList<>();
        final StormLevelOneFlight flight=new StormLevelOneFlight();
        final StormWindCurtain curtain=new StormWindCurtain();

        State(ServerPlayer player) { mode=savedWeather(player); }
    }

    private record PendingStrike(ServerLevel level,Vec3 point,Vec3 sight,long at,float radius,float visuals) {}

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
            b.writeBoolean(msg.combatActive());
            b.writeVarInt(msg.flightTicks());
            b.writeBoolean(msg.flying());
            b.writeBoolean(msg.gliding());
            b.writeBoolean(msg.hovering());
            b.writeByte(msg.curtainTicks());
            b.writeBoolean(msg.lightningAiming());
            b.writeBoolean(msg.levelTwo());
            b.writeBoolean(msg.boosting());
            b.writeByte(msg.eyeGlow());
            b.writeVarInt(msg.sparkTicks());
            b.writeByte(msg.energyCapacity());
            b.writeByte(msg.overflowPoints());
            b.writeByte(msg.overflowFlags());
        }, b->new ChargeState(b.readResourceLocation(), b.readVarInt(), b.readUnsignedByte(),
                b.readBoolean(), b.readUnsignedByte(), b.readBoolean(), b.readBoolean(), b.readBoolean(),
                b.readBoolean(), b.readVarInt(), b.readBoolean(), b.readBoolean(), b.readBoolean(),
                b.readUnsignedByte(), b.readBoolean(), b.readBoolean(), b.readBoolean(), b.readUnsignedByte(),
                b.readVarInt(), b.readUnsignedByte(), b.readUnsignedByte(), b.readUnsignedByte()), (msg,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                    net.minecraftforge.api.distmarker.Dist.CLIENT,()->()->acceptCharge(msg)));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        StormFx.register(INPUT);
        StormInfusionFx.register(INPUT);
        StormSelfGust.register(INPUT);
        INPUT.registerMessage(0, Integer.class, (i,b)->b.writeByte(i), b->(int)b.readByte(), (i,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->handle(c.getSender(),i));
            c.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    private record ChargeState(ResourceLocation dimension,int player,int energy,boolean infused,int weather,
                               boolean dashing,boolean recharging,boolean ascending,boolean combatActive,
                               int flightTicks,boolean flying,boolean gliding,boolean hovering,int curtainTicks,
                               boolean lightningAiming,boolean levelTwo,boolean boosting,int eyeGlow,int sparkTicks,int energyCapacity,
                               int overflowPoints,int overflowFlags) {}

    private static void acceptCharge(ChargeState msg) {
        var level=net.minecraft.client.Minecraft.getInstance().level;
        if (level!=null && level.dimension().location().equals(msg.dimension()))
            StormControls.acceptChargeState(msg.player(),msg.energy(),msg.infused(),msg.weather(),
                    msg.dashing(),msg.recharging(),msg.ascending(),msg.combatActive(),msg.flightTicks(),
                    msg.flying(),msg.gliding(),msg.hovering(),msg.curtainTicks(),msg.lightningAiming(),
                    msg.levelTwo(),msg.boosting(),msg.eyeGlow(),msg.sparkTicks(),msg.energyCapacity(),
                    msg.overflowPoints(),msg.overflowFlags());
    }

    private static boolean lightningAiming(State state) {
        return state.combat && state.mode==Weather.LIGHTNING && state.rightHeld>=0;
    }

    private static boolean boosting(State state) {
        return state.combat && state.flight.boosting() && !chargingCloud(state);
    }

    private static int eyeGlowState(ServerPlayer p,State state,boolean levelTwo) {
        if (!levelTwo || STATES.get(p)!=state || !p.isAlive() || p.isRemoved()
                || p.isCreative() || p.isSpectator()) return 0;
        boolean stormFlight=state.combat && state.flight.unlimited() && !p.onGround()
                && (p.getAbilities().flying || state.flight.boosting());
        long now=p.serverLevel().getGameTime();
        if (now>=state.nextEyeWeather) {
            state.nextEyeWeather=now+EYE_WEATHER_BEAT;
            Vec3 eye=p.getEyePosition();
            state.eyeWeather=StormLevelTwoWeather.naturalRainBiome(p.serverLevel(),p.blockPosition())
                    || localWeatherForEyes(p,state,eye,now);
        }
        return state.eyeWeather ? EYE_POWERED|EYE_WEATHER_ARCS : stormFlight ? EYE_POWERED : 0;
    }

    private static boolean localWeatherForEyes(ServerPlayer p,State state,Vec3 eye,long now) {
        if (state.stormTwo!=null && state.stormTwo.coversWeatherAt(p,eye,now)) return true;
        // Only existing Storm state in this level can authorize another caster's field.
        for (var other:STATES.entrySet()) {
            ServerPlayer caster=other.getKey();
            if (caster==null || caster==p || caster.serverLevel()!=p.serverLevel()) continue;
            StormLevelTwoWeather field=other.getValue().stormTwo;
            if (field!=null && field.coversWeatherAt(caster,eye,now)) return true;
        }
        return false;
    }

    private static ChargeState snapshot(ServerPlayer p,State state,int energy,boolean owner) {
        boolean levelTwo=StormProgression.isLevelTwo(p);
        return snapshot(p,state,energy,owner,levelTwo,eyeGlowState(p,state,levelTwo),sparkingTicks(p),0,0);
    }

    private static ChargeState snapshot(ServerPlayer p,State state,int energy,boolean owner,boolean levelTwo,int eyes,int sparks,
                                        int overflow,int overflowFlags) {
        return new ChargeState(p.level().dimension().location(),p.getId(),energy,false,state.mode.ordinal(),
                false,false,false,state.combat,state.flight.remainingTicks(),state.flight.flying(),state.flight.gliding(),
                state.flight.hovering(),state.curtain.ticks(p.serverLevel().getGameTime()),
                owner && lightningAiming(state),levelTwo,boosting(state),eyes,sparks,(int)StormEnergy.capacity(p),
                owner?overflow:0,owner?overflowFlags:0);
    }

    private static void sync(ServerPlayer p,State state) {
        int energy=StormEnergy.points(p),capacity=(int)StormEnergy.capacity(p);
        int mode=state.mode.ordinal(),ticks=state.flight.remainingTicks();
        boolean flying=state.flight.flying(),gliding=state.flight.gliding(),hovering=state.flight.hovering();
        StormProgression.Progress mastery=StormProgression.progress(p);
        boolean levelTwo=mastery.complete(),boosting=boosting(state);
        int eyes=eyeGlowState(p,state,levelTwo);
        if (p.isCreative() || p.isSpectator()) state.sparkingUntil=0;
        int sparks=sparkingTicks(p);
        boolean sparking=sparks>0;
        long now=p.serverLevel().getGameTime();
        boolean overflowIntake=levelTwo && !sparking && state.rightCloudGesture && chargingCloud(state)
                && state.lastCloudOverflow!=Long.MIN_VALUE && now-state.lastCloudOverflow<=2;
        boolean breakthrough=sparking && !state.syncSparking && state.lastCloudOverflow==now;
        int overflow=levelTwo ? mastery.overflowPoints() : 0;
        int overflowFlags=(overflowIntake?OVERFLOW_INTAKE:0)|(breakthrough?OVERFLOW_BREAKTHROUGH:0);
        boolean overflowUpdate=state.syncOverflowIntake!=overflowIntake || breakthrough
                || state.syncOverflowPoints!=overflow && (!overflowIntake || p.tickCount%4==0)
                || overflowIntake && p.tickCount%4==0;
        boolean visualChanged=state.syncWeather!=mode || state.syncCombat!=state.combat || state.syncEyeGlow!=eyes
                || state.syncSparking!=sparking
                || state.syncLevelTwo!=levelTwo || state.syncBoosting!=boosting
                || state.syncFlying!=flying || state.syncGliding!=gliding || state.syncHovering!=hovering;
        int curtain=state.curtain.ticks(p.serverLevel().getGameTime());
        boolean curtainUpdate=(state.syncCurtainTicks>0)!=(curtain>0)
                || (curtain>0 && p.tickCount%4==0);
        boolean aiming=lightningAiming(state);
        // Energy, flight countdown and authorized Lightning aim are owner-only.
        boolean clockUpdate=state.syncFlightTicks!=ticks && (ticks==0 || p.tickCount%5==0);
        if (state.syncEnergy!=energy || state.syncEnergyCapacity!=capacity || visualChanged || clockUpdate || curtainUpdate
                || overflowUpdate || state.syncLightningAiming!=aiming || p.tickCount%40==0 || (sparking && p.tickCount%20==0)) {
            state.syncFlightTicks=ticks;
            state.syncLightningAiming=aiming;
            state.syncOverflowIntake=overflowIntake;
            state.syncOverflowPoints=overflow;
            INPUT.send(PacketDistributor.PLAYER.with(()->p),snapshot(p,state,energy,true,levelTwo,eyes,sparks,overflow,overflowFlags));
        }
        if (visualChanged || curtainUpdate || ((flying || gliding || hovering) && p.tickCount%20==0)
                || (eyes!=0 && p.tickCount%40==0) || (sparking && p.tickCount%20==0)) {
            state.syncCurtainTicks=curtain;
            INPUT.send(PacketDistributor.TRACKING_ENTITY.with(()->p),snapshot(p,state,0,false,levelTwo,eyes,sparks,0,0));
        }
        state.syncEnergy=energy;
        state.syncEnergyCapacity=capacity;
        state.syncWeather=mode;
        state.syncCombat=state.combat;
        state.syncFlying=flying;
        state.syncGliding=gliding;
        state.syncHovering=hovering;
        state.syncLevelTwo=levelTwo;
        state.syncBoosting=boosting;
        state.syncEyeGlow=eyes;
        state.syncSparking=sparking;
    }

    @SubscribeEvent
    public static void trackDash(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer observer && event.getTarget() instanceof ServerPlayer target) {
            State state=STATES.get(target);
            if (state!=null && powered(target)) INPUT.send(PacketDistributor.PLAYER.with(()->observer),
                    snapshot(target,state,0,false));
        }
    }

    static void send(int command) { INPUT.sendToServer(command); }

    // Level 1 never enters these legacy states (old network commands are not handled).
    static boolean charging(ServerPlayer p) { return false; }
    static boolean rechargeTraveling(ServerPlayer p) { return false; }
    static long lastRechargeRelease(ServerPlayer p) { return Long.MIN_VALUE; }
    static boolean infused(ServerPlayer p) { return false; }

    static boolean inRechargeDimension(Player p) {
        return p!=null && ResourceLocation.tryParse("minecraft:overworld").equals(p.level().dimensionType().effectsLocation());
    }

    static boolean nearRechargeClouds(Player p) {
        return inRechargeDimension(p) && p.getY()>=RECHARGE_MIN_Y && p.getY()<=RECHARGE_MAX_Y
                && !p.level().getBlockCollisions(p,p.getBoundingBox().move(0,-.16,0)).iterator().hasNext();
    }

    private static Weather savedWeather(ServerPlayer p) {
        var data=p.getPersistentData().getCompound(Player.PERSISTED_NBT_TAG);
        return "lightning".equals(data.getString(SAVED_WEATHER)) ? Weather.LIGHTNING : Weather.WIND;
    }

    private static void saveWeather(ServerPlayer p,Weather selected) {
        // Persist only the element choice; combat and its transient actions are never saved.
        var root=p.getPersistentData();
        var data=root.getCompound(Player.PERSISTED_NBT_TAG);
        data.putString(SAVED_WEATHER,selected==Weather.LIGHTNING ? "lightning" : "wind");
        root.put(Player.PERSISTED_NBT_TAG,data);
    }

    static Weather mode(ServerPlayer p) {
        State state=STATES.get(p);
        return state==null ? savedWeather(p) : state.mode;
    }

    static boolean combatActive(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.combat && powered(p);
    }

    static int flightTicks(ServerPlayer p) {
        State state=STATES.get(p);
        return state==null ? 0 : state.flight.remainingTicks();
    }

    static boolean gliding(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.flight.gliding();
    }

    static boolean hovering(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.flight.hovering();
    }

    static boolean cycloneDrillActive(ServerPlayer p) {
        State state=STATES.get(p);
        return state!=null && state.cycloneDrill!=null;
    }

    static int curtainTicks(ServerPlayer p) {
        State state=STATES.get(p);
        return state==null || !state.combat || !powered(p) ? 0 : state.curtain.ticks(p.serverLevel().getGameTime());
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void curtainImpact(ProjectileImpactEvent event) {
        if (event.getImpactResult()!=ProjectileImpactEvent.ImpactResult.DEFAULT
                || !(event.getProjectile() instanceof AbstractArrow arrow)
                || !(event.getRayTraceResult() instanceof EntityHitResult hit)
                || !(hit.getEntity() instanceof ServerPlayer p)
                || arrow.level()!=p.level() || curtainTicks(p)==0 || StormParalysis.active(p) || p.isSleeping()) return;
        State state=STATES.get(p);
        if (state.curtain.interceptImpact(p,arrow,p.serverLevel().getGameTime()))
            event.setImpactResult(ProjectileImpactEvent.ImpactResult.SKIP_ENTITY);
    }

    static boolean powered(Player p) {
        return p!=null && p.isAlive() && !p.isSpectator() && SuperpowerUtil.getSuperpowerIds(p).contains(ID);
    }

    @SubscribeEvent
    public static void preventMelee(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && combatActive(p) && ready(p)
                && !StormParalysis.active(p) && valid(p,event.getTarget())) event.setCanceled(true);
    }

    static boolean valid(Player p, Entity e) {
        return e instanceof LivingEntity && e!=p && e.isAlive() && e.isPickable() && !e.isSpectator()
                && !p.isAlliedTo(e) && !(e instanceof TamableAnimal pet && pet.isOwnedBy(p))
                && (!(e instanceof Player other) || (!other.isCreative() && p.canHarmPlayer(other)));
    }

    private record AimSight(Vec3 end,LivingEntity target,BlockHitResult surface) {}

    static double lightningRange(Entity owner) {
        return owner instanceof Player p && StormProgression.isLevelTwo(p) ? LIGHTNING_RANGE_TWO : LIGHTNING_RANGE;
    }

    static boolean lightningReachContains(Vec3 eye,Entity target) {
        return target.getBoundingBox().distanceToSqr(eye)<=LIGHTNING_RANGE*LIGHTNING_RANGE;
    }

    static boolean lightningReachContains(Player owner,Vec3 eye,Entity target) {
        double range=lightningRange(owner);
        return target.getBoundingBox().distanceToSqr(eye)<=range*range;
    }

    private static AimSight aimSight(Player p,Vec3 start,Vec3 ray,boolean shortLightning) {
        var level=p.level();
        var block=level.clip(new ClipContext(start,start.add(ray),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p));
        Vec3 end=block.getLocation();
        var hit=ProjectileUtil.getEntityHitResult(level,p,start,end,
                p.getBoundingBox().expandTowards(end.subtract(start)).inflate(1),
                e->valid(p,e) && (!shortLightning || lightningReachContains(p,start,e)),.1f);
        return hit==null ? new AimSight(end,null,block.getType()==HitResult.Type.BLOCK ? block : null)
                : new AimSight(hit.getLocation(),(LivingEntity)hit.getEntity(),null);
    }

    static LivingEntity aim(Player p) { return aimSight(p,p.getEyePosition(),p.getLookAngle().scale(32),false).target; }

    @SubscribeEvent
    public static void validateCharge(net.minecraftforge.event.TickEvent.PlayerTickEvent event) {
        if (event.phase!=net.minecraftforge.event.TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)) return;
        StormLevelOneFlight.cleanLegacyGrant(p);
        State state=STATES.get(p);
        if (state==null) StormLevelOneFlight.cleanUnownedGrant(p);
        if (!powered(p)) {
            if (state!=null) reset(p);
            else StormInfusionSpeed.clear(p);
            return;
        }
        if (state==null) {
            state=new State(p);
            STATES.put(p,state);
        }
        long now=p.serverLevel().getGameTime();
        tickCycloneDrillCharge(p,state,now);
        // A cast fog patch has its own lifetime, even after switching element or disarming combat.
        if (state.groundFog!=null && state.groundFog.tick(now)) state.groundFog=null;
        // A launched cloud completes its own lifetime independently of later mode switches.
        if (state.rollingCloud!=null && state.rollingCloud.tick(p,now)) state.rollingCloud=null;
        if (state.conductiveRain!=null && state.conductiveRain.tick(p,now)) state.conductiveRain=null;
        boolean paralyzed=StormParalysis.active(p);
        if (state.reverseVortex!=null) {
            boolean gathering=state.reverseVortex.gathering();
            if (gathering && !vortexReady(p,state) || state.reverseVortex.tick(p,now)) {
                state.reverseVortex.stop();
                state.reverseVortex=null;
                if (gathering) StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_CANCEL);
            }
        }
        state.flight.tick(p,state.combat && !paralyzed,now,chargingCloud(state));
        StormProgression.recordFlight(p,state.flight.flying() && !state.flight.hovering() && !p.onGround());
        // Decide passive recovery before cloud ticks, so a breakthrough never adds a second credit.
        StormEnergy.tickPassive(p,state.combat,chargingCloud(state));
        if (state.stormTwo!=null && state.stormTwo.tick(p,now,stormTwoFlight(p,state))) state.stormTwo=null;
        if (state.naturalStorm!=null && state.naturalStorm.tick(p,now,stormTwoFlight(p,state))) state.naturalStorm=null;
        if (!state.combat || state.mode!=Weather.WIND || paralyzed || p.isSleeping()) state.curtain.stop(p,now);
        else state.curtain.tick(p,now);
        if (!state.combat) {
            sync(p,state);
            return;
        }
        if (paralyzed || p.isSleeping()) cancelCasts(p,state);
        else {
            tickRight(p,state,now);
            tickLightningHold(p,state,now);
            if (state.cycloneDrill!=null && state.cycloneDrill.tick(p)) state.cycloneDrill=null;
            if (!state.shots.isEmpty()) {
                // Blades arriving together must not proc the wound they are still creating.
                Set<LivingEntity> wounded=new HashSet<>();
                state.shots.removeIf(shot->shot.tick(p,wounded));
                wounded.forEach(WeatherEffects::bleed);
            }
            if (state.charging>=0 && (!ready(p) || now-state.pulse>10)) stop(p,state);
        }
        sync(p,state);
    }

    private static void reset(ServerPlayer p) {
        State state=STATES.remove(p);
        StormLevelOneFlight.cleanLegacyGrant(p);
        StormInfusionSpeed.clear(p);
        StormAvatar.clear(p);
        StormThunderDash.stop(p);
        if (state==null) {
            StormLevelOneFlight.cleanUnownedGrant(p);
            return;
        }
        cancelCasts(p,state);
        if (state.groundFog!=null) state.groundFog.stop();
        if (state.rollingCloud!=null) state.rollingCloud.stop();
        if (state.conductiveRain!=null) state.conductiveRain.stop();
        if (state.stormTwo!=null) state.stormTwo.stop(p.serverLevel().getGameTime());
        if (state.naturalStorm!=null) state.naturalStorm.stop(p.serverLevel().getGameTime());
        if (state.reverseVortex!=null) state.reverseVortex.stop();
        state.flight.clear(p);
        state.curtain.clear();
        state.combat=false;
        sync(p,state);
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

    private static boolean ready(Player p) {
        return p.getMainHandItem().isEmpty() && !p.isUsingItem() && !p.isSleeping();
    }

    static void handle(ServerPlayer p,int command) {
        if (p==null) return;
        if (command==WIND_CURTAIN_RELEASE) {
            State state=STATES.get(p);
            if (state!=null && state.curtain.release(p,p.serverLevel().getGameTime())) sync(p,state);
            return;
        }
        if (command<=FLIGHT_START && command>=FLIGHT_LOWER) {
            handleFlight(p,command);
            return;
        }
        if (command<=CYCLONE_DRILL && command>=CYCLONE_DRILL_CANCEL) {
            State state=STATES.get(p);
            if (state!=null) handleCycloneDrill(p,state,command,p.serverLevel().getGameTime());
            return;
        }
        if (!powered(p)) return;
        State state=STATES.computeIfAbsent(p,State::new);
        long time=p.serverLevel().getGameTime();
        if (command==FLIGHT_BOOST_KEEP || command==FLIGHT_BOOST_RELEASE) {
            if (command==FLIGHT_BOOST_RELEASE) {
                state.flight.releaseBoostInput(p,time);
                sync(p,state);
            } else if (state.combat && !StormParalysis.active(p) && !chargingCloud(state)) {
                state.flight.keepBoostInput(p,time);
            }
            return;
        }
        if (command>=RIGHT_CANCEL && command<=RIGHT_PRESS && handleCloudRight(p,state,command,time)) return;
        if (command==COMBAT_TOGGLE) {
            if (time<state.nextCombatToggle || (!state.combat && (p.isSleeping() || StormParalysis.active(p)))) return;
            state.nextCombatToggle=time+4;
            cancelCasts(p,state);
            state.combat=!state.combat;
            if (!state.combat) {
                state.curtain.stop(p,time);
                if (state.stormTwo!=null) state.stormTwo.releaseCharge(p,time);
            }
            StormLevelOneFlight.cleanLegacyGrant(p);
            state.flight.tick(p,state.combat && !StormParalysis.active(p),time);
            sync(p,state);
            return;
        }
        if (command<=VORTEX_START && command>=VORTEX_CANCEL) {
            if (command==VORTEX_START && state.rightCloudGesture) return;
            handleReverseVortex(p,state,command,time);
            return;
        }
        if (!state.combat || StormParalysis.active(p) || p.isSleeping()) return;
        if (chargingCloud(state)) return;
        if (state.reverseVortex!=null && state.reverseVortex.gathering()
                && command!=Weather.WIND.ordinal() && command!=Weather.LIGHTNING.ordinal()) return;

        if (command==GROUND_FOG) {
            if (state.mode!=Weather.WIND || !p.isAlive() || p.isSpectator() || p.isUsingItem()
                    || p.containerMenu!=p.inventoryMenu || state.groundFog!=null || time<state.nextGroundFog) return;
            StormGroundFog fog=StormGroundFog.atCaster(p,time);
            if (fog==null || !StormEnergy.spend(p,StormGroundFog.COST)) return;
            state.nextGroundFog=time+StormGroundFog.COOLDOWN;
            state.groundFog=fog;
            fog.begin();
            sync(p,state);
            return;
        }
        if (command==CONDUCTIVE_RAIN) {
            if (state.mode!=Weather.LIGHTNING || !p.isAlive() || p.isSpectator() || p.isUsingItem()
                    || p.containerMenu!=p.inventoryMenu || state.conductiveRain!=null
                    || time<state.nextConductiveRain) return;
            StormConductiveRain rain=StormConductiveRain.atCaster(p,time);
            if (rain==null || !StormEnergy.spend(p,StormConductiveRain.COST)) return;
            state.conductiveRain=rain;
            state.nextConductiveRain=time+StormConductiveRain.COOLDOWN;
            if (state.reverseVortex!=null && state.reverseVortex.live(p,time)
                    && rain.coversWindEye(p,state.reverseVortex.anchor(),time))
                rain.setCloudAbove(state.reverseVortex.anchor(),state.reverseVortex.visualCrownHeight());
            rain.begin();
            sync(p,state);
            return;
        }
        if (command==ROLLING_THUNDERCLOUD) {
            if (state.mode!=Weather.LIGHTNING || p.isUsingItem() || p.containerMenu!=p.inventoryMenu
                    || state.rollingCloud!=null || time<state.nextRollingCloud) return;
            StormRollingCloud cloud=StormRollingCloud.atCaster(p,time);
            if (cloud==null || !StormEnergy.spend(p,StormRollingCloud.COST)) return;
            state.rollingCloud=cloud;
            state.nextRollingCloud=time+StormRollingCloud.COOLDOWN;
            cloud.begin();
            sync(p,state);
            return;
        }
        if (command==WIND_CURTAIN) {
            if (state.mode==Weather.WIND && state.curtain.start(p,time)) sync(p,state);
            return;
        }
        if (command==WIND_CURTAIN_KEEP) {
            if (state.mode==Weather.WIND) state.curtain.keep(time);
            return;
        }
        if (command==Weather.WIND.ordinal() || command==Weather.LIGHTNING.ordinal()) {
            Weather requested=Weather.values()[command];
            if (time<state.nextWeatherToggle || state.mode==requested) return;
            state.nextWeatherToggle=time+4;
            cancelCasts(p,state);
            state.mode=requested;
            if (requested!=Weather.WIND) state.curtain.release(p,time);
            saveWeather(p,requested);
            sync(p,state);
            return;
        }
        if (command==WIND_SELF_GUST || command>=RIGHT_CANCEL && command<=RIGHT_PRESS) {
            handleRight(p,state,command,time);
            return;
        }
        if (state.mode==Weather.LIGHTNING && (command==FIRE || command==RELEASE
                || command==CANCEL || command==LIGHTNING_KEEP)) {
            handleLightningHold(p,state,command,time);
            return;
        }
        // Only the two level-one ordinals above are accepted; retired inputs are ignored.
        if (command!=FIRE && command!=RELEASE && command!=CANCEL) return;
        long now=time;
        if (command==CANCEL || !ready(p)) {
            stop(p,state);
            return;
        }
        Weather mode=state.mode;
        int count=0;
        if (mode==Weather.WIND) {
            if (command==FIRE) {
                boolean starting=state.charging<0;
                if (starting) {
                    if (now<state.next || !StormEnergy.spend(p,2)) return;
                    state.charging=now;
                    StormWindFeedback.charge(p,false,false);
                }
                state.pulse=now;
                StormFx.charge(p,(int)Math.min(MAX_CHARGE,windChargeVisual(p,now-state.charging)));
                StormCastNet.signal(p,starting ? LEFT_START : LEFT_HELD);
                return;
            }
            if (command!=RELEASE || state.charging<0) return;
            count=blades(windChargeVisual(p,now-state.charging));
            stopGameplay(p,state);
        } else if (command==RELEASE) {
            stop(p,state,LEFT_RELEASE);
            return;
        } else if (command!=FIRE) return;

        if (now<state.next || mode!=Weather.WIND) return;
        if (!StormEnergy.spend(p,count*1.3)) { StormCastNet.signal(p,LEFT_CANCEL); return; }
        state.next=now+mode.delay;
        launch(p,state,count);
        StormCastNet.signal(p,LEFT_RELEASE);
    }

    private static boolean chargingCloud(State state) {
        return state.cloudIntake!=null && state.cloudIntake.charging()
                || state.stormTwo!=null && state.stormTwo.charging()
                || state.naturalStorm!=null && state.naturalStorm.charging();
    }

    private static boolean stormTwoReady(ServerPlayer p,State state) {
        return state.combat && StormProgression.isLevelTwo(p) && p.isAlive() && !p.isSpectator()
                && !StormParalysis.active(p) && rightReady(p);
    }

    private static boolean stormTwoFlight(ServerPlayer p,State state) {
        return stormTwoReady(p,state) && state.flight.inFlight() && state.flight.unlimited()
                && !p.isShiftKeyDown() && !p.onGround();
    }

    static int sparkingTicks(ServerPlayer caster) {
        State state=STATES.get(caster);
        if (state==null || !caster.isAlive() || caster.isRemoved() || caster.isCreative() || caster.isSpectator()) return 0;
        if (!StormProgression.isLevelThree(caster)) { state.sparkingUntil=0; return 0; }
        long left=state.sparkingUntil-caster.serverLevel().getGameTime();
        return (int)Math.max(0,Math.min(StormProgression.SPARKING_TICKS,left));
    }

    static boolean canCloudOverload(ServerPlayer caster,long now) {
        State state=STATES.get(caster);
        return state!=null && now>=state.sparkingUntil && !caster.isCreative() && !caster.isRemoved()
                && powered(caster) && stormTwoFlight(caster,state);
    }

    static boolean canContinueCloudOverload(ServerPlayer caster,StormLevelTwoWeather source,long now) {
        State state=STATES.get(caster);
        return state!=null && state.rightCloudGesture && state.cloudIntake==source && canCloudOverload(caster,now);
    }

    /** Debit the weather tile for precisely what the base bar and its authorized overflow accept. */
    static double receiveCloudEnergy(ServerPlayer caster,StormLevelTwoWeather source,long now,double offered) {
        State state=STATES.get(caster);
        if (state==null || !state.rightCloudGesture || state.cloudIntake!=source) return 0;
        double base=StormEnergy.receive(caster,offered);
        if (!(offered>base) || state.lastCloudOverflow==now || StormEnergy.available(caster)<StormEnergy.capacity(caster)-1.0E-7
                || !canCloudOverload(caster,now)) {
            if (base>0) StormCloudChargeFeedback.accepted(caster,false,false);
            return base;
        }
        StormProgression.Overflow overflow=StormProgression.recordCloudOverflow(caster,offered-base);
        if (overflow.accepted()>0) state.lastCloudOverflow=now;
        if (overflow.sparked()) state.sparkingUntil=now+StormProgression.SPARKING_TICKS;
        double accepted=base+overflow.accepted();
        if (accepted>0) StormCloudChargeFeedback.accepted(caster,overflow.accepted()>0,overflow.sparked());
        return accepted;
    }

    static boolean cloudSparkedThisTick(ServerPlayer caster,StormLevelTwoWeather source,long now) {
        State state=STATES.get(caster);
        return state!=null && state.rightCloudGesture && state.cloudIntake==source && state.lastCloudOverflow==now
                && state.sparkingUntil-now==StormProgression.SPARKING_TICKS;
    }

    /**
     * Arbitrate the whole press on the authoritative server. A hold accepted as cloud
     * intake never turns into a gust or targeted lightning as the cell depletes.
     */
    private static boolean handleCloudRight(ServerPlayer p,State state,int command,long now) {
        if (state.rightCloudGesture) {
            if (command==RIGHT_RELEASE || command==RIGHT_CANCEL) releaseCloudRight(p,state,now);
            else if (command==RIGHT_KEEP && state.cloudIntake!=null) {
                if (stormTwoFlight(p,state)) state.cloudIntake.keepCharge(p,now);
                else state.cloudIntake.releaseCharge(p,now); // Consume release even after interrupted intake.
            }
            return true;
        }
        if (command!=RIGHT_PRESS || state.rightHeld>=0
                || state.reverseVortex!=null && state.reverseVortex.gathering()
                || !stormTwoFlight(p,state)) return false;
        // A local storm keeps its original priority and finite pool inside its footprint.
        boolean local=state.stormTwo!=null && state.stormTwo.coversCaster(p,now);
        StormLevelTwoWeather intake=local?state.stormTwo:state.naturalStorm;
        if (intake==null && !local) intake=StormLevelTwoWeather.atNaturalRain(p,now);
        if (intake==null || !intake.startCharge(p,now,true)) return false;
        if (!local) state.naturalStorm=intake;
        state.cloudIntake=intake;
        state.flight.releaseBoostInput(p,now);
        state.rightCloudGesture=true;
        stop(p,state);
        stopCycloneDrillCharge(p,state);
        state.curtain.stop(p,now);
        sync(p,state);
        return true;
    }

    private static void releaseCloudRight(ServerPlayer p,State state,long now) {
        if (!state.rightCloudGesture) return;
        state.rightCloudGesture=false;
        if (state.cloudIntake!=null) state.cloudIntake.releaseCharge(p,now);
        state.cloudIntake=null;
    }

    static int drillChargeTicks(Player p) {
        return StormProgression.isLevelTwo(p) ? 9 : CYCLONE_DRILL_CHARGE_TICKS;
    }

    private static boolean lightningHoldReady(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && ready(p) && p.containerMenu==p.inventoryMenu
                && StormEnergy.canSpend(p,LIGHTNING_COST);
    }

    private static void handleLightningHold(ServerPlayer p,State state,int command,long now) {
        if (command==RELEASE) {
            stop(p,state,LEFT_RELEASE);
            return;
        }
        if (command==CANCEL || !lightningHoldReady(p)) {
            stop(p,state);
            return;
        }
        if (state.lightningHeld && now>=state.lightningExpires) stop(p,state);
        if (command==LIGHTNING_KEEP) {
            // Renew only an existing hold. Refused or exhausted presses cannot re-arm.
            if (state.lightningHeld) state.lightningExpires=now+LIGHTNING_LEASE;
            return;
        }
        if (command!=FIRE || state.lightningHeld) return;
        state.lightningHeld=true;
        state.lightningExpires=now+LIGHTNING_LEASE;
        state.nextLightningVisual=now;
        StormLightningFeedback.start(p);
        StormCastNet.signal(p,LEFT_START);
        tickLightningHold(p,state,now);
    }

    private static void tickLightningHold(ServerPlayer p,State state,long now) {
        if (!state.lightningHeld) return;
        if (now>=state.lightningExpires || !state.combat || state.mode!=Weather.LIGHTNING || !lightningHoldReady(p)) {
            stop(p,state);
            return;
        }
        if (now<state.nextLightningVisual) return;
        state.nextLightningVisual=now+LIGHTNING_VISUAL_TICKS;
        Vec3 eye=p.getEyePosition();
        var sight=aimSight(p,eye,p.getLookAngle().normalize().scale(lightningRange(p)),true);
        LivingEntity target=sight.target;
        StormConductiveRain rain=state.conductiveRain;
        boolean readyPulse=now>=state.next;
        // Actual water takes the visible beam between pulses as well; only the paid/accepted branch below can hurt.
        Vec3 physicalEnd=rain!=null && (readyPulse || target==null) ? lightningComboEnd(p,eye,sight.end) : null;
        var water=physicalEnd==null ? null : rain.waterContact(p,eye,physicalEnd,now);
        var floor=!readyPulse || physicalEnd==null || water!=null || target!=null ? null
                : rain.floorContact(p,physicalEnd,sight.surface,now);
        boolean strike=target!=null && readyPulse;
        boolean surfaceStrike=false;
        boolean showsWater=target==null && water!=null;
        Vec3 handEnd=showsWater ? water.impact() : sight.end;
        if (strike) {
            if (!StormEnergy.spend(p,LIGHTNING_COST)) {
                stop(p,state);
                return;
            }
            state.next=now+Weather.LIGHTNING.delay;
            StormLightningFeedback.hit(p.serverLevel(),sight.end,StormFx.sparkingLightning(p));
            // Capture the directly struck body before hurt(): a lethal hit can still conduct.
            var relay=rain==null ? null : rain.relayFrom(p,target,water,now);
            int[] hits=chain(p,state,target,2,eye,relay==null?null:rain,relay,now);
            if (!state.lightningHeld) return; // Damage hooks may have cancelled the hold.
            state.arc=hits;
        } else if (target==null) {
            state.arc=EMPTY_ARC;
            if (readyPulse && (water!=null || floor!=null)) {
                java.util.function.BooleanSupplier live=()->state.lightningHeld && state.combat
                        && state.mode==Weather.LIGHTNING && state.conductiveRain==rain;
                surfaceStrike=water!=null ? rain.tryWaterStrike(p,eye,water,now,live)
                        : rain.tryFloorStrike(p,eye,floor,now,live);
                if (surfaceStrike) {
                    StormProgression.recordLightning(p);
                    state.next=now+Weather.LIGHTNING.delay;
                    handEnd=water!=null ? water.impact() : floor.impact();
                }
                if (!state.lightningHeld) return;
            }
        } else if (state.arc.length==0 || state.arc[0]!=target.getId()) {
            state.arc=new int[]{target.getId()};
        } else {
            state.arc=keepVisibleLightningLinks(p,eye,target,state.arc);
        }
        boolean paid=strike || surfaceStrike;
        if (state.reverseVortex!=null && !state.reverseVortex.gathering()) {
            // Share the paid hand pulse; neither relay paths nor cosmetic strays can feed a vortex.
            Vec3 comboEnd=(surfaceStrike || showsWater) ? handEnd
                    : physicalEnd!=null ? physicalEnd : lightningComboEnd(p,eye,sight.end);
            if ((paid || now>=state.next) && state.reverseVortex.tryElectrify(p,eye,comboEnd,now,paid) && !paid)
                state.next=now+Weather.LIGHTNING.delay;
            sampleConvergence(p,state,rain,eye,comboEnd,now);
        } else clearConvergence(p,state);
        // Surface ticks are purely cosmetic and audible only on new contact, never per visual update.
        var surface=surfaceStrike || showsWater ? null : sight.surface;
        if (surface==null) state.lightningContact=null;
        else if (!surface.getBlockPos().equals(state.lightningContact) && now>=state.nextLightningContact) {
            state.nextLightningContact=now+10;
            state.lightningContact=surface.getBlockPos();
            StormLightningFeedback.contact(p.serverLevel(),surface);
        }
        StormFx.arc(p,state.arc,handEnd,strike);
        StormCastNet.signal(p,LEFT_HELD);
    }

    private static void sampleConvergence(ServerPlayer p,State state,StormConductiveRain rain,Vec3 eye,Vec3 end,long now) {
        var vortex=state.reverseVortex;
        var level=p.serverLevel();
        if (state.stormTwo!=null || !StormProgression.isLevelTwo(p) || rain==null
                || state.conductiveRain!=rain || !rain.coversWindEye(p,vortex.anchor(),now)
                || !level.dimensionType().hasSkyLight() || !level.dimensionType().effectsLocation()
                    .equals(net.minecraft.world.level.dimension.BuiltinDimensionTypes.OVERWORLD_EFFECTS)) {
            clearConvergence(p,state);
            return;
        }
        if (vortex.electricTicksLeft(now)==0 || vortex.strikeContact(p,eye,end,now)==null) {
            state.convergence.miss(now);
            if (state.convergence.began()<0) clearConvergence(p,state);
            return;
        }
        int ticks=state.convergence.hit(now,level.dimension(),vortex.castId(),rain.castId(),vortex.anchor());
        long began=state.convergence.began();
        boolean newPreview=state.convergencePreview!=began;
        if (newPreview) {
            clearConvergencePreview(p,state);
            state.convergencePreview=began;
            state.convergenceAnchor=vortex.anchor();
        }
        if (state.convergence.ready()) {
            var formed=StormLevelTwoWeather.atAnchor(p,vortex.anchor(),now);
            if (formed!=null) {
                StormLevelTwoWeatherFx.buildup(level,p.getId(),began,vortex.anchor(),
                        StormConvergenceState.REQUIRED_TICKS);
                state.stormTwo=formed;
                formed.begin();
                state.convergencePreview=-1;
                state.convergenceAnchor=null;
                state.nextConvergenceCue=0;
                state.convergence.reset();
            } else clearConvergence(p,state);
            return;
        }
        if (newPreview || now>=state.nextConvergenceCue) {
            StormLevelTwoWeatherFx.buildup(level,p.getId(),began,state.convergenceAnchor,Math.max(1,ticks));
            state.nextConvergenceCue=now+6;
        }
    }

    private static void clearConvergence(ServerPlayer p,State state) {
        state.convergence.reset();
        clearConvergencePreview(p,state);
    }

    private static void clearConvergencePreview(ServerPlayer p,State state) {
        if (state.convergencePreview>=0 && state.convergenceAnchor!=null)
            StormLevelTwoWeatherFx.buildup(p.serverLevel(),p.getId(),state.convergencePreview,state.convergenceAnchor,0);
        state.convergencePreview=-1;
        state.convergenceAnchor=null;
        state.nextConvergenceCue=0;
    }

    private static Vec3 lightningComboEnd(ServerPlayer p,Vec3 eye,Vec3 end) {
        // The regular enemy strike ignores allies. A real living body still stops the combo path.
        var firstBody=ProjectileUtil.getEntityHitResult(p.level(),p,eye,end,
                p.getBoundingBox().expandTowards(end.subtract(eye)).inflate(1),
                e->e instanceof LivingEntity && e.isAlive() && e.isPickable() && !e.isSpectator(),.1f);
        return firstBody==null ? end : firstBody.getLocation();
    }

    private static boolean cycloneDrillChargeAllowed(ServerPlayer p,State state) {
        return state.combat && state.mode==Weather.WIND && state.charging<0 && state.cycloneDrill==null
                && p.isAlive() && !p.isSpectator() && p.isShiftKeyDown() && !StormParalysis.active(p)
                && ready(p) && p.containerMenu==p.inventoryMenu && powered(p);
    }

    private static void drillChargeCue(ServerPlayer p,int kind) {
        StormReturningBladeFx.emit(p,kind,p.getEyePosition(),p.getLookAngle());
    }

    private static void stopCycloneDrillCharge(ServerPlayer p,State state) {
        if (state.drillChargeStart<0) return;
        state.drillChargeStart=-1;
        state.drillChargeExpires=state.drillChargeNextCue=0;
        drillChargeCue(p,StormReturningBladeFx.CHARGE_STOP);
    }

    private static void tickCycloneDrillCharge(ServerPlayer p,State state,long now) {
        if (state.drillChargeStart<0) return;
        if (now>=state.drillChargeExpires || !cycloneDrillChargeAllowed(p,state)) {
            stopCycloneDrillCharge(p,state);
            return;
        }
        if (now>=state.drillChargeNextCue) {
            long readyAt=state.drillChargeStart+drillChargeTicks(p);
            if (now>=readyAt && state.drillChargeNextCue<=readyAt) StormWindFeedback.charge(p,true,true);
            drillChargeCue(p,now>=readyAt ? StormReturningBladeFx.CHARGE_READY : StormReturningBladeFx.CHARGE_WINDUP);
            state.drillChargeNextCue=now>=readyAt ? now+DRILL_CHARGE_CUE_TICKS
                    : Math.min(readyAt,now+DRILL_CHARGE_CUE_TICKS);
        }
    }

    private static void handleCycloneDrill(ServerPlayer p,State state,int command,long now) {
        if (command==CYCLONE_DRILL_CANCEL) {
            stopCycloneDrillCharge(p,state);
            return;
        }
        if (!cycloneDrillChargeAllowed(p,state)) {
            stopCycloneDrillCharge(p,state);
            return;
        }
        if (state.drillChargeStart>=0 && now>=state.drillChargeExpires) stopCycloneDrillCharge(p,state);
        switch (command) {
            case CYCLONE_DRILL -> {
                if (state.drillChargeStart>=0 || now<state.nextCycloneDrill
                        || !StormEnergy.canSpend(p,StormCycloneDrill.COST)) return;
                state.drillChargeStart=now;
                state.drillChargeExpires=now+DRILL_CHARGE_LEASE_TICKS;
                state.drillChargeNextCue=now+DRILL_CHARGE_CUE_TICKS;
                StormWindFeedback.charge(p,true,false);
                drillChargeCue(p,StormReturningBladeFx.CHARGE_WINDUP);
            }
            case CYCLONE_DRILL_KEEP -> {
                if (state.drillChargeStart>=0) state.drillChargeExpires=now+DRILL_CHARGE_LEASE_TICKS;
            }
            case CYCLONE_DRILL_RELEASE -> {
                if (state.drillChargeStart<0) return;
                boolean charged=now-state.drillChargeStart>=drillChargeTicks(p);
                stopCycloneDrillCharge(p,state);
                // Releasing too soon (or losing the available energy) cannot trigger a shot or cooldown.
                if (!charged || now<state.nextCycloneDrill || !StormEnergy.spend(p,StormCycloneDrill.COST)) return;
                state.nextCycloneDrill=now+StormCycloneDrill.COOLDOWN;
                state.cycloneDrill=StormCycloneDrill.launch(p); // Takes the live aim, not the start pose.
                sync(p,state);
            }
            default -> {}
        }
    }

    private static void handleFlight(ServerPlayer p,int command) {
        State state=STATES.get(p);
        if (state==null || !powered(p)) return;
        long now=p.serverLevel().getGameTime();
        boolean flying=state.flight.flying(),hovering=state.flight.hovering(),gliding=state.flight.gliding();
        switch (command) {
            case FLIGHT_START -> {
                if (!state.combat || StormParalysis.active(p) || p.isSleeping()
                        || p.containerMenu!=p.inventoryMenu) return;
                state.flight.start(p,now);
            }
            case FLIGHT_KEEP -> state.flight.keep(p,now);
            case FLIGHT_RELEASE -> state.flight.releaseInput(p,now);
            case FLIGHT_LOWER -> state.flight.lower(p,now);
            default -> { return; }
        }
        // Send transition edges immediately, not one redundant packet per heartbeat.
        if (flying!=state.flight.flying() || hovering!=state.flight.hovering() || gliding!=state.flight.gliding())
            sync(p,state);
    }

    private static boolean rightReady(ServerPlayer p) {
        return ready(p) && p.getOffhandItem().isEmpty() && p.containerMenu==p.inventoryMenu;
    }

    private static void handleRight(ServerPlayer p,State state,int command,long now) {
        if (command==RIGHT_CANCEL || !rightReady(p)) {
            stopRightFromInput(p,state,RIGHT_CANCEL_ANIM);
            return;
        }
        if (command==WIND_SELF_GUST) {
            if (state.mode!=Weather.WIND || !p.isShiftKeyDown() || now<state.nextRight
                    || !StormSelfGust.canLaunch(p)) return;
            Vec3 view=p.getLookAngle().normalize();
            if (!(view.lengthSqr()>.99) || !StormEnergy.spend(p,WIND_GUST_COST)) return;
            state.nextRight=now+RIGHT_COOLDOWN;
            state.flight.noteSelfGust(p,now);
            StormSelfGust.launch(p,view);
            sync(p,state);
            return;
        }
        if (state.mode==Weather.WIND) {
            if (command!=RIGHT_PRESS || now<state.nextRight || !StormEnergy.spend(p,WIND_GUST_COST)) return;
            state.nextRight=now+RIGHT_COOLDOWN;
            gust(p);
            return;
        }
        if (command==RIGHT_PRESS) {
            if (state.rightHeld>=0 || now<state.nextRight || state.strike!=null) return;
            state.rightHeld=state.rightPulse=now;
            StormLightningFeedback.aim(p);
            StormCastNet.signal(p,RIGHT_START_ANIM);
            sync(p,state);
            return;
        }
        if (state.rightHeld<0) return;
        if (now-state.rightPulse>RIGHT_TIMEOUT) {
            stopRightFromInput(p,state,RIGHT_CANCEL_ANIM);
            return;
        }
        if (command==RIGHT_KEEP) {
            state.rightPulse=now;
        } else if (command==RIGHT_RELEASE) {
            Vec3 point=lightningPoint(p);
            if (point==null || !StormEnergy.spend(p,8)) { stopRightFromInput(p,state,RIGHT_CANCEL_ANIM); return; }
            Vec3 sight=point.add(p.getEyePosition().subtract(point).normalize().scale(.17)).add(0,.10,0);
            float radius=StormProgression.isLevelTwo(p) ? 4f : 3f;
            // This size is only for the client art, latched once when the strike is accepted.
            float visuals=StormFx.sparkingLightning(p) ? 6.2f : radius;
            state.strike=new PendingStrike(p.serverLevel(),point,sight,now+STRIKE_DELAY,radius,visuals);
            StormRightFx.emit(p.serverLevel(),2,point,visuals);
            StormLightningFeedback.commit(p,point);
            state.nextRight=now+RIGHT_COOLDOWN;
            stopRightFromInput(p,state,RIGHT_RELEASE_ANIM);
        }
    }

    private static void tickRight(ServerPlayer p,State state,long now) {
        if (state.rightHeld>=0) {
            if (!rightReady(p) || now-state.rightPulse>RIGHT_TIMEOUT) stopRight(p,state,RIGHT_CANCEL_ANIM);
            else {
                long age=now-state.rightHeld;
                if (age>0 && age%16==0) StormCastNet.signal(p,RIGHT_HELD_ANIM);
            }
        }
        PendingStrike strike=state.strike;
        if (strike==null) return;
        if (strike.level!=p.serverLevel()) { state.strike=null; return; }
        if (now<strike.at) return;
        state.strike=null;
        if (!strike.level.hasChunkAt(BlockPos.containing(strike.point))) return;
        StormRightFx.emit(strike.level,3,strike.point,strike.visuals);
        StormLightningFeedback.land(strike.level,strike.point,strike.visuals>=5.5f);
        strike.level.getEntitiesOfClass(LivingEntity.class,new AABB(strike.point,strike.point).inflate(strike.radius),
                e->valid(p,e) && e.getBoundingBox().getCenter().distanceToSqr(strike.point)<=strike.radius*strike.radius)
                .stream().sorted(Comparator.comparingDouble(e->e.distanceToSqr(strike.point))).limit(16)
                .filter(e->strike.level.clip(new ClipContext(strike.sight,e.getBoundingBox().getCenter(),
                        ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS)
                .forEach(e->{ if (e.hurt(p.damageSources().indirectMagic(p,p),7f)) StormProgression.recordLightning(p); });
    }

    private static void gust(ServerPlayer p) {
        ServerLevel level=p.serverLevel();
        Vec3 eye=p.getEyePosition(),view=p.getLookAngle();
        Vec3 origin=eye.add(0,-.32,0);
        boolean cold=StormColdGust.local(p);
        boolean upgraded=StormProgression.isLevelTwo(p);
        double reach=upgraded ? 8.3 : 7;
        StormWindFeedback.gust(p,origin,view,false);
        AABB area=new AABB(eye,eye.add(view.scale(reach))).inflate(upgraded ? 4.7 : 3.5);
        var targets=level.getEntitiesOfClass(LivingEntity.class,area,e->valid(p,e)
                && e.getBoundingBox().getCenter().distanceToSqr(eye)<=reach*reach)
                .stream().sorted(Comparator.comparingDouble(e->e.distanceToSqr(eye))).limit(24)
                .filter(e->{
                    Vec3 offset=e.getBoundingBox().getCenter().subtract(eye);
                    double depth=offset.dot(view);
                    double width=upgraded ? .74+depth*.50 : .60+depth*.43;
                    return depth>=0 && offset.subtract(view.scale(depth)).lengthSqr()<=width*width
                            && p.hasLineOfSight(e);
                }).limit(12).toList();
        for (var e:targets) {
            Vec3 originalMotion=e.getDeltaMovement();
            boolean landed=e.hurt(p.damageSources().playerAttack(p),2f);
            if (landed) {
                StormProgression.recordWind(p);
                if (cold) StormColdGust.apply(p,e);
            }
            // Vanilla hurt has its own knockback. Keep only the established gust impulse.
            e.setDeltaMovement(originalMotion);
            Vec3 push=new Vec3(e.getX()-p.getX(),0,e.getZ()-p.getZ()).normalize().scale(.92);
            e.push(push.x,.16,push.z);
            e.hurtMarked=true;
        }
        var impact=level.clip(new ClipContext(origin,origin.add(view.scale(reach)),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p));
        Vec3 end=impact.getLocation();
        if (!targets.isEmpty())
            StormWindFeedback.gustContact(level,targets.get(0).getBoundingBox().getCenter(),true);
        else if (impact.getType()!=HitResult.Type.MISS)
            StormWindFeedback.gustContact(level,end.subtract(view.scale(.08)),false);
        StormRightFx.emitGust(p,origin,view,(float)origin.distanceTo(end),!targets.isEmpty(),cold);
    }

    private static Vec3 lightningPoint(ServerPlayer p) {
        return lightningPoint(p,p.getEyePosition(),p.getLookAngle());
    }

    /** Shared preview/commit geometry; only the server may commit a strike. */
    static Vec3 lightningPoint(Player p,Vec3 eye,Vec3 look) {
        Vec3 tip=eye.add(look.scale(32));
        var level=p.level();
        var block=level.clip(new ClipContext(eye,tip,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        Vec3 end=block.getLocation();
        var entity=ProjectileUtil.getEntityHitResult(p,eye,end,new AABB(eye,end).inflate(1),
                e->valid(p,e),eye.distanceToSqr(end));
        Vec3 point=entity==null ? (block.getType()==HitResult.Type.MISS ? null : end) : entity.getLocation();
        return point!=null && level.hasChunkAt(BlockPos.containing(point)) ? point : null;
    }

    private static void stopRightFromInput(ServerPlayer p,State state,int animation) {
        boolean wasAiming=lightningAiming(state);
        stopRight(p,state,animation);
        if (wasAiming) sync(p,state);
    }

    private static void stopRight(ServerPlayer p,State state,int animation) {
        if (state.rightHeld>=0) StormCastNet.signal(p,animation);
        state.rightHeld=-1;
    }

    private static boolean vortexReady(ServerPlayer p,State state) {
        return state.mode==Weather.WIND && state.combat && p.isAlive() && !p.isSpectator()
                && !StormParalysis.active(p) && rightReady(p);
    }

    static boolean vortexFanWeather(ServerPlayer p,long now) {
        if (!StormProgression.isLevelTwo(p)) return false;
        State state=STATES.get(p);
        return state!=null && state.stormTwo!=null && state.stormTwo.coversCaster(p,now)
                || StormLevelTwoWeather.naturalRainBiome(p.serverLevel(),p.blockPosition());
    }

    private static void handleReverseVortex(ServerPlayer p,State state,int command,long now) {
        if (command==VORTEX_START) {
            if (!vortexReady(p,state) || state.reverseVortex!=null || now<state.nextVortex || now<state.nextVortexAttempt)
                return;
            state.nextVortexAttempt=now+5;
            StormReverseVortex field=vortexFanWeather(p,now)
                    ? StormReverseVortex.aimFan(p,now) : StormReverseVortex.aim(p,now);
            if (field==null) return;
            cancelCasts(p,state);
            state.curtain.stop(p,now);
            state.reverseVortex=field;
            field.begin();
            StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_START);
            return;
        }
        StormReverseVortex field=state.reverseVortex;
        if (field==null || !field.gathering()) return;
        if (command==VORTEX_KEEP && vortexReady(p,state) && field.keep(p,now)) {
            StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_HOLD);
        } else if (command==VORTEX_RELEASE && vortexReady(p,state) && field.launch(p,now)) {
            state.nextVortex=now+StormReverseVortex.COOLDOWN;
            StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_RELEASE);
            sync(p,state);
        } else {
            field.stop();
            state.reverseVortex=null;
            StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_CANCEL);
        }
    }

    private static void cancelCasts(ServerPlayer p,State state) {
        releaseCloudRight(p,state,p.serverLevel().getGameTime());
        if (state.reverseVortex!=null && state.reverseVortex.gathering()) {
            state.reverseVortex.stop();
            state.reverseVortex=null;
            StormCastNet.signal(p,StormCastNet.VORTEX_ANIM_CANCEL);
        }
        stopCycloneDrillCharge(p,state);
        stop(p,state);
        stopRight(p,state,RIGHT_CANCEL_ANIM);
        state.strike=null;
        if (state.cycloneDrill!=null) {
            state.cycloneDrill.stop(p);
            state.cycloneDrill=null;
        }
        for (Flight shot:state.shots) {
            if (p.serverLevel().dimension().equals(shot.dimension))
                StormFx.fx(p.serverLevel(),StormFx.Kind.IMPACT,shot.id,shot.pos,shot.pos);
        }
        state.shots.clear();
        StormRight.clear(p);
    }

    private static void stop(ServerPlayer p,State state) {
        stop(p,state,LEFT_CANCEL);
    }

    private static void stop(ServerPlayer p,State state,int animation) {
        boolean active=state.charging>=0 || state.lightningHeld || state.arc.length>0;
        stopGameplay(p,state);
        if (active) StormCastNet.signal(p,animation);
    }

    private static void stopGameplay(ServerPlayer p,State state) {
        if (state.convergencePreview>=0 || state.convergence.began()>=0) clearConvergence(p,state);
        if (state.charging>=0) StormFx.charge(p,-1);
        if (state.lightningHeld || state.arc.length>0) {
            state.lightningHeld=false;
            state.lightningExpires=state.nextLightningVisual=0;
            state.lightningContact=null;
            state.arc=EMPTY_ARC;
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
        level.playSound(null,p.blockPosition(),Weather.WIND.sound,SoundSource.PLAYERS,.63f,1.3f);
        level.playSound(null,p.blockPosition(),SoundEvents.TRIDENT_THROW,SoundSource.PLAYERS,.30f,1.37f);
        boolean cold=StormColdGust.local(p);
        for (int i=0;i<count;i++) {
            Vec3 start=rack(eye,p.getYRot(),i);
            var wall=level.clip(new ClipContext(eye,start,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if (wall.getType()!=HitResult.Type.MISS) {
                StormFx.fx(level,StormFx.Kind.IMPACT,++serial,eye,wall.getLocation());
                continue;
            }
            double speed=StormProgression.isLevelTwo(p) ? 1.82 : 1.65;
            Flight shot=new Flight(++serial,level,start,goal.subtract(start).normalize().scale(speed),cold);
            state.shots.add(shot);
            StormFx.fx(level,StormFx.Kind.WIND,shot.id,start,shot.velocity);
        }
    }

    private static final class Flight {
        final int id;
        final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension;
        final Vec3 velocity;
        final boolean cold;
        Vec3 pos;
        int age;


        Flight(int id,ServerLevel level,Vec3 origin,Vec3 velocity,boolean cold) {

            this.id=id;
            dimension=level.dimension();
            pos=origin;
            this.velocity=velocity;
            this.cold=cold;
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
                boolean frost=cold && clearFrostContact(p,victim,hit.getLocation());
                if (WeatherEffects.blade(p,victim)) {
                    wounded.add(victim);
                    StormProgression.recordWind(p);
                    StormWindFeedback.bladeContact(p,hit.getLocation());
                    if (frost) StormColdGust.apply(p,victim);
                }
                end=hit.getLocation();
            }
            if (hit!=null || wall.getType()!=HitResult.Type.MISS || ++age>=21) {
                StormFx.fx(level,StormFx.Kind.IMPACT,id,pos,end);
                return true;
            }
            pos=end;
            return false;
        }

        private boolean clearFrostContact(ServerPlayer p,LivingEntity victim,Vec3 hit) {
            AABB b=victim.getBoundingBox();
            Vec3 body=new Vec3(Mth.clamp(hit.x,b.minX,b.maxX),Mth.clamp(hit.y,b.minY,b.maxY),
                    Mth.clamp(hit.z,b.minZ,b.maxZ));
            return StormColdGust.clearBladeContact(p,hit.subtract(velocity.normalize().scale(.028)),body);
        }
    }

    private static boolean lightningLinkAllowed(ServerPlayer p,Vec3 eye,LivingEntity from,LivingEntity to) {
        return valid(p,to) && lightningReachContains(p,eye,to)
                && from.distanceToSqr(to)<=25 && from.hasLineOfSight(to);
    }

    private static LivingEntity nearby(ServerPlayer p,LivingEntity from,Set<LivingEntity> hit,Vec3 eye,int[] rainHits) {
        return p.serverLevel().getEntitiesOfClass(LivingEntity.class,from.getBoundingBox().inflate(5),
                e->!rainHit(rainHits,e.getId()) && !hit.contains(e) && lightningLinkAllowed(p,eye,from,e))
                .stream().min(Comparator.comparingDouble(e->from.distanceToSqr(e))).orElse(null);
    }

    private static boolean rainHit(int[] rainHits,int entity) {
        for (int id:rainHits) if (id==entity) return true;
        return false;
    }

    private static int[] keepVisibleLightningLinks(ServerPlayer p,Vec3 eye,LivingEntity primary,int[] path) {
        // Keep the existing targets between paid strikes, but drop a chain suffix that leaves reach.
        int count=1;
        LivingEntity from=primary;
        while (count<path.length) {
            if (!(p.serverLevel().getEntity(path[count]) instanceof LivingEntity next)
                    || !lightningLinkAllowed(p,eye,from,next)) break;
            count++;
            from=next;
        }
        return count==path.length ? path : Arrays.copyOf(path,count);
    }

    public static final class ArcDamage extends net.minecraft.world.damagesource.DamageSource {
        ArcDamage(ServerPlayer caster) {
            super(caster.damageSources().indirectMagic(caster,caster).typeHolder(),caster,caster);
        }
    }

    private static int[] chain(ServerPlayer p,State state,LivingEntity first,int maxHops,Vec3 eye,
                               StormConductiveRain wetField,StormConductiveRain.Relay wetFrom,long now) {
        int[] path=new int[6];
        int[] rainHits=EMPTY_ARC;
        int count=0;
        Set<LivingEntity> hit=new HashSet<>();
        LivingEntity current=first;
        float damage=6;
        for (int hop=0;hop<=maxHops;hop++) {
            hit.add(current);
            path[count++]=current.getId();
            if (!current.hurt(new ArcDamage(p),damage)) break;
            if (hop==0) StormProgression.recordLightning(p);
            if (!state.lightningHeld) break;
            if (hop==0 && wetField!=null && state.conductiveRain==wetField) {
                // Reserve every extra hop that actually landed; all other normal links stay eligible.
                rainHits=wetField.tryChain(p,eye,wetFrom,first.getId(),now,
                        ()->state.lightningHeld && state.combat && state.mode==Weather.LIGHTNING
                                && state.conductiveRain==wetField);
                if (!state.lightningHeld) break;
            }
            if (hop==maxHops) break;
            var next=nearby(p,current,hit,eye,rainHits);
            if (next==null) break;
            current=next;
            damage*=.5f;
        }
        return Arrays.copyOf(path,count);
    }

}
