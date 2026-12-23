package dev.xgeneration.storm;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import dev.xgeneration.storm.Storm.Weather;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.PalladiumKeyMappings;
import net.threetag.palladium.client.screen.AbilityBarRenderer.Position;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class StormControls {
    private static final int COMBAT_SLOT=0, WEATHER_SLOT=1, CURTAIN_SLOT=2, STORM_AREA_SLOT=3, VORTEX_SLOT=4;
    private static final int SWITCH_WAIT=15, WEATHER_OPEN_TICKS=5;
    private static final int CURTAIN_PULSE_TICKS=4, CURTAIN_MAX_LEASE_TICKS=12, CURTAIN_ACK_LIMIT=24;
    private static final int DRILL_PULSE_TICKS=4;
    private static final int TAP_WINDOW=9, TAP_MAX_HOLD=7, SECOND_HOLD=3, FLIGHT_ACK_WAIT=30;
    private static final int FLIGHT_UP=1, FLIGHT_GLIDE=2, FLIGHT_HOVER=3, RESUME_EDGE_GRACE=8;
    private static final Map<Integer,Integer> FLIGHT_FX=new HashMap<>();
    private static final Map<Integer,Long> CURTAIN_END_TICK=new HashMap<>();
    private static final Set<Integer> LEVEL_TWO_RENDER=new HashSet<>();
    private static final Set<Integer> FLIGHT_LIGHTNING_RENDER=new HashSet<>();
    private static final Set<Integer> FLIGHT_BOOST_RENDER=new HashSet<>();
    static final int EYE_POWERED=Storm.EYE_POWERED, EYE_WEATHER_ARCS=Storm.EYE_WEATHER_ARCS;
    private static final int EYE_VISUAL_LEASE=65, MAX_EYE_SNAPSHOTS=512;
    private static final Map<Integer,EyeSnapshot> EYE_RENDER=new HashMap<>();
    static final int SPARKING_TICKS=StormProgression.SPARKING_TICKS;
    static final int OVERFLOW_BREAKTHROUGH_TICKS=20;
    private static int cloudOverflowPoints;
    private static long cloudOverflowUntil,cloudBreakthroughUntil;
    private static final Map<Integer,Long> SPARK_END=new HashMap<>();
    private record EyeSnapshot(int flags,long until) {}
    private static final ResourceLocation WIND_GLYPH=XGeneration.id("textures/gui/storm/wind.png");
    private static final ResourceLocation LIGHTNING_GLYPH=XGeneration.id("textures/gui/storm/lightning.png");
    private static final int RAIL_WIDTH=5, RAIL_HEIGHT=78, RAIL_GAP=10, GLYPH_SIZE=12, GLYPH_TEXTURE=16;
    private static ClientLevel scene;
    private static Player owner;
    private static Weather weather=Weather.WIND;
    private static boolean combat, combatLatched, weatherLatched, curtainLatched, stormAreaLatched;
    private static boolean curtainHeld, curtainAcknowledged, curtainSpent;
    private static boolean vortexHeld,vortexLatched;
    private static int vortexPulse;
    private static int curtainPulse, curtainAckAge;
    private static boolean attackLatched, leftActive, channeling, rightLatched, rightUseHeld, vanillaMining, windUseConsumed;
    private static boolean cycloneDrillQueued, cycloneDrillHeld, selfGustQueued;
    private static long selfGustMotionUntil;
    private static int cycloneDrillPulse;
    private static int energy=100, energyCapacity=100, remainingFlight=StormLevelOneFlight.MAX_TICKS, pending;
    private static int charge=-1, leftPulse, rightPulse, weatherHold;
    private static boolean aimingLightning, lightningAimAccepted;
    private static boolean jumpLatched, firstJumpPress, secondJumpPress, flightHeld, hoverLowerSent;
    private static boolean awaitingFlightResume, bufferedResumeEdge, predictingVertical, predictedLevelTwo, boostInputSent;
    private static int boostInputBeat;
    private static double predictedY;
    private static int tapWindow, jumpHold, flightPulse, flightLeaseAge, awaitingHoverTicks;
    private static EnergyGauge lastEnergyGauge;
    private static FlightGauge lastFlightGauge;
    private static ModeGlyph lastModeGlyph;

    private StormControls() {}

    record EnergyGauge(int left,int top,int right,int bottom,int fillTop,int screenWidth) {}
    record FlightGauge(int left,int top,int right,int bottom,int fillTop,int phase) {}
    record ModeGlyph(int left,int top,int size,Weather mode) {}

    static EnergyGauge lastEnergyGauge() { return lastEnergyGauge; }
    static FlightGauge lastFlightGauge() { return lastFlightGauge; }
    static ModeGlyph lastModeGlyph() { return lastModeGlyph; }

    private static void clearGauges() {
        lastEnergyGauge=null;
        lastFlightGauge=null;
        lastModeGlyph=null;
    }

    private static boolean abilityDown(int slot) { return PalladiumKeyMappings.ABILITY_KEYS[slot].isDown(); }

    private static void refresh(Minecraft mc) {
        if (scene==mc.level && owner==mc.player) return;
        if (scene!=null) for (int id:FLIGHT_BOOST_RENDER) {
            if (scene.getEntity(id) instanceof Player actor) StormPalladiumBoost.end(actor);
        }
        StormPalladiumBoost.end(owner);
        FLIGHT_FX.clear();
        CURTAIN_END_TICK.clear();
        LEVEL_TWO_RENDER.clear();
        FLIGHT_LIGHTNING_RENDER.clear();
        FLIGHT_BOOST_RENDER.clear();
        EYE_RENDER.clear();
        SPARK_END.clear();
        cloudOverflowPoints=0;
        cloudOverflowUntil=cloudBreakthroughUntil=0;
        scene=mc.level;
        owner=mc.player;
        boostInputSent=false;
        boostInputBeat=0;
        energy=energyCapacity=100;
        remainingFlight=StormLevelOneFlight.MAX_TICKS;
        clearGauges();
        weather=Weather.WIND;
        combat=false;
        pending=weatherHold=0;
        clearCasts();
        selfGustMotionUntil=0;
        forgetFlightGesture(mc.options.keyJump.isDown());
        clearResumeBuffer();
        flightHeld=hoverLowerSent=awaitingFlightResume=predictingVertical=predictedLevelTwo=false;
        predictedY=0;
        flightPulse=flightLeaseAge=0;
        combatLatched=abilityDown(COMBAT_SLOT);
        weatherLatched=abilityDown(WEATHER_SLOT);
        curtainLatched=abilityDown(CURTAIN_SLOT);
        stormAreaLatched=abilityDown(STORM_AREA_SLOT);
        vortexHeld=false;
        vortexLatched=abilityDown(VORTEX_SLOT);
        vortexPulse=0;
        clearCurtainInput();
        attackLatched=mc.options.keyAttack.isDown();
        rightLatched=mc.options.keyUse.isDown();
    }

    /** The client displays server-approved mode, flight budget and flight pose. */
    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,false);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,levelTwo,false);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo,boolean boosting) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,levelTwo,boosting,0);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo,boolean boosting,
                                         int eyeGlow) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,levelTwo,boosting,eyeGlow,0);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo,boolean boosting,
                                         int eyeGlow,int sparks) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,levelTwo,boosting,eyeGlow,sparks,100);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo,boolean boosting,
                                         int eyeGlow,int sparks,int capacity) {
        acceptChargeState(playerId,points,infused,modeOrdinal,dashing,recharging,ascending,combatActive,flightTicks,
                flying,gliding,hovering,curtainTicks,lightningAiming,levelTwo,boosting,eyeGlow,sparks,capacity,0,0);
    }

    public static void acceptChargeState(int playerId,int points,boolean infused,int modeOrdinal,
                                         boolean dashing,boolean recharging,boolean ascending,
                                         boolean combatActive,int flightTicks,boolean flying,boolean gliding,boolean hovering,
                                         int curtainTicks,boolean lightningAiming,boolean levelTwo,boolean boosting,
                                         int eyeGlow,int sparks,int capacity,int overflow,int overflowFlags) {
        Minecraft mc=Minecraft.getInstance();
        refresh(mc);
        if (scene==null) return;
        if (levelTwo && LEVEL_TWO_RENDER.size()<512) LEVEL_TWO_RENDER.add(playerId);
        else if (!levelTwo) LEVEL_TWO_RENDER.remove(playerId);
        int eyes=levelTwo && (eyeGlow&EYE_POWERED)!=0 ? eyeGlow&(EYE_POWERED|EYE_WEATHER_ARCS):0;
        if (eyes==0) EYE_RENDER.remove(playerId);
        else if (EYE_RENDER.containsKey(playerId) || EYE_RENDER.size()<MAX_EYE_SNAPSHOTS)
            EYE_RENDER.put(playerId,new EyeSnapshot(eyes,scene.getGameTime()+EYE_VISUAL_LEASE));
        if (!levelTwo || sparks<=0 || sparks>SPARKING_TICKS) SPARK_END.remove(playerId);
        else if (SPARK_END.containsKey(playerId) || SPARK_END.size()<MAX_EYE_SNAPSHOTS) {
            long now=scene.getGameTime(),end=now+sparks;
            Long before=SPARK_END.get(playerId);
            SPARK_END.put(playerId,before!=null && before>now ? Math.min(before,end) : end);
        }
        boolean startingFlight=flying && !gliding && !hovering && !FLIGHT_FX.containsKey(playerId);
        if (gliding || flying || hovering) FLIGHT_FX.put(playerId,gliding?FLIGHT_GLIDE:hovering?FLIGHT_HOVER:FLIGHT_UP);
        else FLIGHT_FX.remove(playerId);
        if (combatActive && levelTwo && !gliding && (flying || hovering) && modeOrdinal==Weather.LIGHTNING.ordinal()) {
            if (FLIGHT_LIGHTNING_RENDER.size()<512) FLIGHT_LIGHTNING_RENDER.add(playerId);
        } else FLIGHT_LIGHTNING_RENDER.remove(playerId);
        boolean nativeBoost=combatActive && levelTwo && !gliding && (flying || hovering) && boosting;
        if (nativeBoost) {
            if (FLIGHT_BOOST_RENDER.size()<512) FLIGHT_BOOST_RENDER.add(playerId);
        } else FLIGHT_BOOST_RENDER.remove(playerId);
        syncPalladiumBoost(playerId,nativeBoost);
        if (curtainTicks>0)
            CURTAIN_END_TICK.put(playerId,scene.getGameTime()+Math.min(curtainTicks,CURTAIN_MAX_LEASE_TICKS));
        else CURTAIN_END_TICK.remove(playerId);
        if (owner==null || owner.getId()!=playerId) return;
        if (startingFlight && combatActive && !owner.onGround() && !owner.isCreative()
                && !owner.isSpectator() && owner.getAbilities().flying
                && Float.compare(owner.getAbilities().getFlyingSpeed(),StormLevelOneFlight.flightSpeed(levelTwo))==0) {
            // Only after the server approves takeoff. Keep local strafe and forward momentum.
            Vec3 v=owner.getDeltaMovement();
            owner.setDeltaMovement(v.x,StormLevelOneFlight.catchFallY(v.y),v.z);
            owner.fallDistance=0;
        }
        if (curtainHeld) {
            if (curtainTicks>0) curtainAcknowledged=true;
            else if (curtainAcknowledged) curtainSpent=true; // Keep the input latched until real release.
        }
        energyCapacity=levelTwo && capacity==150 ? 150 : 100;
        energy=Math.max(0,Math.min(energyCapacity,points));
        long now=scene.getGameTime();
        cloudOverflowPoints=levelTwo ? Mth.clamp(overflow,0,StormProgression.OVERLOAD_POINTS) : 0;
        cloudOverflowUntil=levelTwo && (overflowFlags&Storm.OVERFLOW_INTAKE)!=0 ? now+7 : 0;
        if (!levelTwo || sparks<=0 || sparks>SPARKING_TICKS) cloudBreakthroughUntil=0;
        else if ((overflowFlags&Storm.OVERFLOW_BREAKTHROUGH)!=0)
            cloudBreakthroughUntil=now+OVERFLOW_BREAKTHROUGH_TICKS;
        remainingFlight=Math.max(0,Math.min(StormLevelOneFlight.MAX_TICKS,flightTicks));
        // Mode is a server-owned preference, independent of whether casting is armed.
        Weather next=modeOrdinal==Weather.LIGHTNING.ordinal()?Weather.LIGHTNING
                :modeOrdinal==Weather.WIND.ordinal()?Weather.WIND:weather;
        if (combatActive!=combat || next!=weather) {
            if (pending>0 && owner.isAlive()) playStateFeedback(combatActive,next);
            if (next!=weather) {
                stopCurtain(mc);
                // A held key belongs to the mode in which its press started.
                curtainLatched=abilityDown(CURTAIN_SLOT);
                stormAreaLatched=abilityDown(STORM_AREA_SLOT);
            }
            clearCasts();
            attackLatched=mc.options.keyAttack.isDown();
            rightLatched=mc.options.keyUse.isDown();
            pending=0;
        }
        combat=combatActive;
        weather=next;
        StormModeHud.sync(owner,weather==Weather.LIGHTNING);
        lightningAimAccepted=aimingLightning && lightningAiming && combat && weather==Weather.LIGHTNING;
    }

    // An accepted local input gets one confirmation. Initial state syncs and remote changes stay silent.
    private static void playStateFeedback(boolean active,Weather mode) {
        SoundEvent cue;
        float volume,pitch;
        if (!active) {
            cue=SoundEvents.FIRE_EXTINGUISH; volume=.33f; pitch=.86f;
        } else if (mode==Weather.LIGHTNING) {
            cue=SoundEvents.TRIDENT_THUNDER; volume=combat?.29f:.35f; pitch=combat?1.46f:1.18f;
        } else {
            cue=SoundEvents.PHANTOM_FLAP; volume=combat?.53f:.68f; pitch=combat?1.55f:1.10f;
        }
        scene.playLocalSound(owner.getX(),owner.getEyeY(),owner.getZ(),cue,SoundSource.PLAYERS,volume,pitch,false);
    }

    static void acceptSelfGust(ResourceLocation dimension,int playerId,Vec3 velocity) {
        Minecraft mc=Minecraft.getInstance();
        refresh(mc);
        if (scene==null || owner==null || owner.getId()!=playerId || !owner.isAlive()
                || !scene.dimension().location().equals(dimension)) return;
        owner.setDeltaMovement(velocity);
        if (velocity.y>0) owner.setOnGround(false);
        selfGustMotionUntil=scene.getGameTime()+StormSelfGust.MOTION_GRACE_TICKS;
        predictingVertical=false;
        StormImpactFeedback.windKick(playerId,.62f,true);
    }

    /** For the owning client only: late arc samples cannot outrun a local release or menu. */
    static boolean localLightningVisualAllowed() {
        Minecraft mc=Minecraft.getInstance();
        return channeling && combat && weather==Weather.LIGHTNING && pending==0
                && owner==mc.player && scene==mc.level && mc.options.keyAttack.isDown()
                && accessible(mc) && leftReady();
    }

    static boolean lightningAimActive() {
        Minecraft mc=Minecraft.getInstance();
        return lightningAimAccepted && aimingLightning && combat && weather==Weather.LIGHTNING && pending==0
                && owner==mc.player && scene==mc.level && mc.getCameraEntity()==owner
                && mc.options.keyUse.isDown() && !mc.options.hideGui && accessible(mc) && rightReady();
    }

    /** Local instantaneous reticle; uses the same collision ray as the authoritative release. */
    static Vec3 lightningPreviewPoint(float partial) {
        if (!lightningAimActive()) return null;
        float t=Mth.clamp(partial,0f,1f);
        return Storm.lightningPoint(owner,owner.getEyePosition(t),owner.getViewVector(t));
    }

    static int flightFxState(Player player) {
        return player!=null && player.level()==scene && player.isAlive()
                ? FLIGHT_FX.getOrDefault(player.getId(),0):0;
    }

    static boolean visualLevelTwo(Player player) {
        return player!=null && player.level()==scene
                && (LEVEL_TWO_RENDER.contains(player.getId()) || StormProgression.isLevelTwo(player));
    }

    static boolean flightLightningVisual(Player player) {
        if (player==null || player.level()!=scene || !player.isAlive() || player.onGround()) return false;
        int flight=flightFxState(player);
        return (flight==FLIGHT_UP || flight==FLIGHT_HOVER) && FLIGHT_LIGHTNING_RENDER.contains(player.getId());
    }

    static boolean flightBoostVisual(Player player) {
        if (player==null || player.level()!=scene || !player.isAlive() || player.onGround()
                || player.isSpectator() || player.isCreative()) return false;
        int flight=flightFxState(player);
        return (flight==FLIGHT_UP || flight==FLIGHT_HOVER) && FLIGHT_BOOST_RENDER.contains(player.getId());
    }

    static int eyeGlowState(Player player) {
        if (player==null || player.level()!=scene || !player.isAlive() || player.isRemoved()
                || player.isSpectator() || player.isCreative()) return 0;
        EyeSnapshot eyes=EYE_RENDER.get(player.getId());
        return eyes!=null && scene.getGameTime()<eyes.until ? eyes.flags : 0;
    }

    static int sparkFxTicks(Player player) {
        if (player==null || player.level()!=scene || !player.isAlive() || player.isRemoved()
                || player.isSpectator() || player.isCreative()) return 0;
        long now=scene.getGameTime();
        return (int)Math.max(0,Math.min(SPARKING_TICKS,SPARK_END.getOrDefault(player.getId(),now)-now));
    }

    private static boolean overflowOwner(Player player) {
        return player!=null && player==owner && player.level()==scene && player.isAlive() && !player.isRemoved()
                && !player.isSpectator() && !player.isCreative();
    }

    static int overflowFxPoints(Player player) {
        if (!overflowOwner(player)) return 0;
        return overflowFxBreakthroughTicks(player)>0 ? StormProgression.OVERLOAD_POINTS : cloudOverflowPoints;
    }

    static boolean overflowFxActive(Player player) {
        return overflowOwner(player) && scene.getGameTime()<cloudOverflowUntil;
    }

    static int overflowFxBreakthroughTicks(Player player) {
        if (!overflowOwner(player)) return 0;
        return (int)Math.max(0,Math.min(OVERFLOW_BREAKTHROUGH_TICKS,cloudBreakthroughUntil-scene.getGameTime()));
    }

    static int curtainTicks(Player player) {
        if (player==null || player.level()!=scene || !player.isAlive()) return 0;
        long now=scene.getGameTime();
        long end=CURTAIN_END_TICK.getOrDefault(player.getId(),now);
        return (int)Math.max(0,Math.min(CURTAIN_MAX_LEASE_TICKS,end-now));
    }

    // Legacy render entry points are still referenced by retained development FX/tests;
    // none of these states can be activated by the level-one controls or server.
    public static boolean infused(Player player) { return false; }
    public static boolean dashing(Player player) { return false; }
    public static boolean recharging(Player player) { return false; }
    public static boolean ascending(Player player) { return false; }
    public static boolean rechargeAction(Player player) { return false; }

    private static void syncPalladiumBoost(int id,boolean requested) {
        if (scene==null || !(scene.getEntity(id) instanceof Player actor)) return;
        if (!requested || actor.onGround() || !actor.isAlive() || actor.isCreative() || actor.isSpectator()) {
            StormPalladiumBoost.end(actor);
        } else if (StormPalladiumBoost.begin(actor) && actor==owner) {
            // The owned snapshot is independent of Palladium's toggle packet, whose STOP clears vanilla flight.
            actor.getAbilities().flying=false;
        }
    }

    @SubscribeEvent
    public static void leaveTracking(EntityLeaveLevelEvent event) {
        if (event.getLevel()==scene && event.getEntity() instanceof Player p) {
            StormPalladiumBoost.end(p);
            FLIGHT_FX.remove(p.getId());
            CURTAIN_END_TICK.remove(p.getId());
            LEVEL_TWO_RENDER.remove(p.getId());
            FLIGHT_LIGHTNING_RENDER.remove(p.getId());
            FLIGHT_BOOST_RENDER.remove(p.getId());
            EYE_RENDER.remove(p.getId());
            SPARK_END.remove(p.getId());
        }
    }

    private static boolean accessible(Minecraft mc) {
        return mc.getConnection()!=null && scene!=null && mc.screen==null && mc.isWindowActive() && owner!=null
                && owner.isAlive() && !owner.isSpectator() && Storm.powered(owner) && !StormParalysis.active(owner);
    }

    private static boolean leftReady() {
        return owner!=null && owner.getMainHandItem().isEmpty()
                && !owner.isUsingItem() && !owner.isSleeping();
    }

    private static boolean rightReady() { return leftReady() && owner.getOffhandItem().isEmpty(); }

    private static void clearCurtainInput() {
        curtainHeld=curtainAcknowledged=curtainSpent=false;
        curtainPulse=curtainAckAge=0;
    }

    private static void stopCurtain(Minecraft mc) {
        if (curtainHeld && mc.getConnection()!=null) Storm.send(Storm.WIND_CURTAIN_RELEASE);
        clearCurtainInput();
    }

    private static void holdCurtain(boolean newPress) {
        if (newPress) {
            curtainHeld=true;
            curtainAcknowledged=curtainSpent=false;
            curtainPulse=curtainAckAge=0;
            Storm.send(Storm.WIND_CURTAIN);
            return;
        }
        if (!curtainHeld || curtainSpent) return;
        if (!curtainAcknowledged && ++curtainAckAge>=CURTAIN_ACK_LIMIT) {
            // Refused starts need not send an acknowledgement. Stop renewing, but still
            // send RELEASE on key-up and do not re-arm a still-physical hold.
            curtainSpent=true;
            return;
        }
        if (++curtainPulse>=CURTAIN_PULSE_TICKS) {
            curtainPulse=0;
            Storm.send(Storm.WIND_CURTAIN_KEEP);
        }
    }

    private static void clearCasts() {
        leftActive=channeling=cycloneDrillQueued=cycloneDrillHeld=selfGustQueued=false;
        cycloneDrillPulse=0;
        aimingLightning=lightningAimAccepted=rightUseHeld=vanillaMining=windUseConsumed=false;
        charge=-1;
        leftPulse=rightPulse=0;
    }

    private static void stopLeft(Minecraft mc,int command) {
        if ((charge>=0 || channeling) && mc.getConnection()!=null) Storm.send(command);
        charge=-1;
        channeling=false;
        leftPulse=0;
    }

    private static void stopRight(Minecraft mc,int command) {
        if (rightUseHeld && mc.getConnection()!=null) Storm.send(command);
        rightUseHeld=aimingLightning=lightningAimAccepted=false;
        rightPulse=0;
    }

    private static void stopCycloneDrill(Minecraft mc,boolean release) {
        if (cycloneDrillHeld && mc.getConnection()!=null)
            Storm.send(release?Storm.CYCLONE_DRILL_RELEASE:Storm.CYCLONE_DRILL_CANCEL);
        cycloneDrillQueued=cycloneDrillHeld=false;
        cycloneDrillPulse=0;
    }

    private static void updateCycloneDrill(Minecraft mc,boolean attackDown) {
        if (!cycloneDrillQueued && !cycloneDrillHeld) return;
        if (weather!=Weather.WIND || !leftReady() || !mc.options.keyShift.isDown()) {
            stopCycloneDrill(mc,false);
        } else if (cycloneDrillQueued) {
            cycloneDrillQueued=false;
            if (attackDown) {
                // Vanilla has now sent its sneak update. The server times the charge.
                cycloneDrillHeld=true;
                cycloneDrillPulse=0;
                Storm.send(Storm.CYCLONE_DRILL);
            }
        } else if (!attackDown) {
            stopCycloneDrill(mc,true);
        } else if (++cycloneDrillPulse>=DRILL_PULSE_TICKS) {
            cycloneDrillPulse=0;
            Storm.send(Storm.CYCLONE_DRILL_KEEP);
        }
    }

    private static void cancelCasts(Minecraft mc) {
        selfGustQueued=false;
        stopLeft(mc,Storm.CANCEL);
        stopRight(mc,Storm.RIGHT_CANCEL);
        stopCycloneDrill(mc,false);
        leftActive=false;
    }

    private static void forgetFlightGesture(boolean down) {
        jumpLatched=down;
        firstJumpPress=secondJumpPress=false;
        tapWindow=jumpHold=0;
    }

    private static boolean canControlFlight(Minecraft mc) {
        return accessible(mc) && combat && !owner.isCreative() && !owner.isVehicle()
                && !owner.isPassenger() && !owner.isSleeping() && !owner.isFallFlying()
                && !owner.isInWaterOrBubble() && !owner.isInLava() && !owner.onClimbable();
    }

    private static void finishFlightHold(Minecraft mc) {
        if (flightHeld && mc.getConnection()!=null) Storm.send(Storm.FLIGHT_RELEASE);
        flightHeld=awaitingFlightResume=false;
        flightPulse=flightLeaseAge=0;
    }

    private static void clearResumeBuffer() {
        awaitingHoverTicks=0;
        bufferedResumeEdge=false;
    }

    private static void startFlightHold(boolean resuming) {
        forgetFlightGesture(true);
        clearResumeBuffer();
        flightHeld=true;
        awaitingFlightResume=resuming;
        flightPulse=flightLeaseAge=0;
        Storm.send(Storm.FLIGHT_START);
    }

    // In midair the second edge catches a fall immediately. Ground takeoff still requires a hold. Vanilla still owns the first jump,
    // and Storm never sends requests for players whose flight already comes from another provider.
    private static void flightInput(Minecraft mc,boolean focused) {
        boolean jumpDown=mc.options.keyJump.isDown();
        if (!canControlFlight(mc)) {
            finishFlightHold(mc);
            forgetFlightGesture(jumpDown || !focused);
            clearResumeBuffer();
            hoverLowerSent=false;
            return;
        }
        int phase=flightFxState(owner);
        if (phase!=FLIGHT_HOVER) hoverLowerSent=false;
        if (flightHeld) {
            if (phase==FLIGHT_UP) awaitingFlightResume=false;
            // A resume START may still be in flight while the last snapshot says HOVER.
            // A quick release must still go to the server after START, without waiting for the ACK.
            if (!jumpDown || phase==FLIGHT_GLIDE || phase==FLIGHT_HOVER && !awaitingFlightResume
                    || ++flightLeaseAge>=FLIGHT_ACK_WAIT && phase!=FLIGHT_UP) {
                finishFlightHold(mc);
                forgetFlightGesture(jumpDown);
                if (!jumpDown && phase==FLIGHT_UP) awaitingHoverTicks=RESUME_EDGE_GRACE;
            } else if (++flightPulse>=4) {
                flightPulse=0;
                Storm.send(Storm.FLIGHT_KEEP);
            }
            return;
        }
        if (phase!=0 || owner.getAbilities().mayfly) {
            boolean unlimited=visualLevelTwo(owner);
            if (phase==FLIGHT_HOVER && (!hoverLowerSent || unlimited)) {
                if (mc.options.keyShift.isDown()) {
                    if (!unlimited) {
                        hoverLowerSent=true;
                        Storm.send(Storm.FLIGHT_LOWER);
                    }
                } else if (jumpDown && (!jumpLatched || bufferedResumeEdge)) {
                    startFlightHold(true);
                    return;
                }
            }
            if (phase==FLIGHT_UP && awaitingHoverTicks>0 && --awaitingHoverTicks>0) {
                // Preserve a real fresh edge while RELEASE is in transit, not a pre-existing held key.
                if (!jumpDown || mc.options.keyShift.isDown()) bufferedResumeEdge=false;
                else if (!jumpLatched) bufferedResumeEdge=true;
            } else clearResumeBuffer();
            forgetFlightGesture(jumpDown);
            return;
        }

        clearResumeBuffer();
        if (tapWindow>0) tapWindow--;
        if (jumpDown && !jumpLatched) {
            secondJumpPress=tapWindow>0;
            firstJumpPress=!secondJumpPress;
            jumpHold=tapWindow=0;
        } else if (!jumpDown && jumpLatched) {
            tapWindow=firstJumpPress && jumpHold<=TAP_MAX_HOLD?TAP_WINDOW:0;
            firstJumpPress=secondJumpPress=false;
            jumpHold=0;
        }
        jumpLatched=jumpDown;
        if (jumpDown && (firstJumpPress || secondJumpPress) && ++jumpHold>=(owner.onGround()?SECOND_HOLD:1) && secondJumpPress) {
            startFlightHold(false);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void flightMovement(MovementInputUpdateEvent event) {
        var p=Minecraft.getInstance().player;
        if (p==null || event.getEntity()!=p) return;
        int phase=flightFxState(p);
        if (phase==0 || p.isCreative() || p.isSpectator() || p.onGround() || p.isSleeping()
                || p.isPassenger() || p.isFallFlying() || p.isInWaterOrBubble() || p.isInLava()
                || p.onClimbable() || StormParalysis.active(p)) {
            predictingVertical=false;
            return;
        }
        if (StormPalladiumBoost.active(p) || StormPalladiumBoost.foreignActive(p)) {
            predictingVertical=false;
            return; // The native controller needs unchanged Jump/Shift input and owns this motion.
        }
        if (p.level().getGameTime()<selfGustMotionUntil) {
            predictingVertical=false;
            return; // Preserve the accepted impulse while normal collision and flight continue.
        }
        var input=event.getInput();
        boolean dive=input.shiftKeyDown;
        boolean pendingHover=phase==FLIGHT_UP && awaitingHoverTicks>0 && !flightHeld;
        boolean unlimited=phase!=FLIGHT_GLIDE && visualLevelTwo(p);
        boolean absorbing=unlimited && StormLevelTwoWeatherFx.Client.absorbing(p);
        if (!unlimited && phase==FLIGHT_UP && !dive && !pendingHover) {
            predictingVertical=false;
            return; // Level one's ordinary ascent and all horizontal steering remain vanilla.
        }

        var velocity=p.getDeltaMovement();
        boolean vanillaFlying=p.getAbilities().flying;
        if (predictingVertical && predictedLevelTwo && phase==FLIGHT_GLIDE) {
            // The server revokes the Lv2 grant before glide and clamps its measured Y.
            // Don't carry a boosted climb/dive sample into the slower fallback.
            predictedY=StormLevelOneFlight.initialGlideY(velocity.y);
        } else if (!predictingVertical) {
            double initialY=vanillaFlying?velocity.y/.6:velocity.y;
            double riseCap=phase==FLIGHT_GLIDE?.045:.24;
            predictedY=unlimited ? StormLevelOneFlight.initialLevelTwoY(initialY)
                    : Mth.clamp(initialY,-StormLevelOneFlight.DIVE_SPEED,riseCap);
            predictingVertical=true;
        }
        predictedLevelTwo=unlimited;
        if (unlimited) {
            double target=StormLevelOneFlight.levelTwoTarget(dive,phase==FLIGHT_UP && !pendingHover,absorbing);
            predictedY=StormLevelOneFlight.stepLevelTwoY(predictedY,target);
        } else if (phase==FLIGHT_GLIDE || dive) {
            double target=dive?-StormLevelOneFlight.DIVE_SPEED:-StormLevelOneFlight.GLIDE_SPEED;
            predictedY=StormLevelOneFlight.stepY(predictedY,target);
        } else predictedY=0; // hover or the preceding release while its acknowledgement is in transit

        input.jumping=false;
        // LocalPlayer adds vanilla downward input after this event. Cancel only that contribution;
        // keep the crouch bit for the server and let vanilla own all horizontal motion.
        double sneakDelta=vanillaFlying && dive?3*p.getAbilities().getFlyingSpeed():0;
        double drag=absorbing ? StormLevelOneFlight.ABSORB_HORIZONTAL_DRAG : 1;
        p.setDeltaMovement(velocity.x*drag,predictedY+sneakDelta,velocity.z*drag);
        p.fallDistance=0;
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase!=TickEvent.Phase.END) return;
        Minecraft mc=Minecraft.getInstance();
        refresh(mc);
        if (scene!=null && scene.getGameTime()%20==0) {
            long now=scene.getGameTime();
            EYE_RENDER.values().removeIf(eyes->now>=eyes.until);
            SPARK_END.values().removeIf(end->now>=end);
        }
        // A tracking snapshot may precede the client entity's creation.
        for (int id:FLIGHT_BOOST_RENDER)
            if (scene!=null && scene.getEntity(id) instanceof Player p && !StormPalladiumBoost.active(p))
                syncPalladiumBoost(id,true);
        boolean focused=mc.screen==null && mc.isWindowActive();
        StormModeHud.sync(owner,weather==Weather.LIGHTNING);
        flightInput(mc,focused);
        flightBoostInput(mc,focused);
        boolean combatDown=abilityDown(COMBAT_SLOT), weatherDown=abilityDown(WEATHER_SLOT);
        boolean combatPressed=focused && combatDown && !combatLatched;
        boolean curtainDown=abilityDown(CURTAIN_SLOT);
        boolean curtainPressed=focused && curtainDown && !curtainLatched;
        boolean areaDown=abilityDown(STORM_AREA_SLOT), areaPressed=focused && areaDown && !stormAreaLatched;
        combatLatched=!focused || combatDown;
        curtainLatched=!focused || curtainDown;
        stormAreaLatched=!focused || areaDown;
        if (!curtainDown || !focused) stopCurtain(mc);
        if (!focused) {
            weatherLatched=true;
            weatherHold=0;
        } else if (!weatherDown) {
            weatherLatched=false;
            weatherHold=0;
        }
        boolean attackDown=mc.options.keyAttack.isDown(), useDown=mc.options.keyUse.isDown();
        if (!attackDown) attackLatched=vanillaMining=false;
        if (!useDown) rightLatched=windUseConsumed=false;
        if (pending>0) pending--;
        boolean vortexBusy=updateReverseVortex(mc,focused && accessible(mc) && combat
                && pending==0 && !combatPressed && !weatherDown && weather==Weather.WIND && rightReady());

        if (!accessible(mc)) {
            stopCurtain(mc);
            if (weatherDown) weatherLatched=true;
            weatherHold=0;
            cancelCasts(mc);
            attackLatched=attackDown;
            return;
        }
        if (pending==0 && combatPressed) {
            stopCurtain(mc);
            cancelCasts(mc);
            attackLatched=attackDown;
            rightLatched=useDown;
            weatherLatched=weatherDown;
            pending=SWITCH_WAIT;
            Storm.send(Storm.COMBAT_TOGGLE);
            return;
        }
        if (pending!=0 || !combat) {
            selfGustQueued=false;
            stopCycloneDrill(mc,false);
            stopCurtain(mc);
            if (weatherDown) weatherLatched=true;
            weatherHold=0;
            return;
        }
        if (weatherDown && !weatherLatched && ++weatherHold>=WEATHER_OPEN_TICKS) {
            weatherLatched=true;
            weatherHold=0;
            stopCurtain(mc);
            cancelCasts(mc);
            mc.setScreen(new Wheel());
            return;
        }
        if (rightUseHeld) {
            if (!rightReady()) stopRight(mc,Storm.RIGHT_CANCEL);
            else if (!useDown) stopRight(mc,Storm.RIGHT_RELEASE);
            else if ((aimingLightning || StormProgression.isLevelTwo(owner)) && ++rightPulse>=4) {
                rightPulse=0;
                Storm.send(Storm.RIGHT_KEEP);
            }
        }
        if (vortexBusy) return;
        if (weather==Weather.WIND) {
            holdCurtain(curtainPressed);
            if (areaPressed) Storm.send(Storm.GROUND_FOG);
        } else {
            stopCurtain(mc);
            if (weather==Weather.LIGHTNING) {
                if (curtainPressed) Storm.send(Storm.ROLLING_THUNDERCLOUD);
                if (areaPressed) Storm.send(Storm.CONDUCTIVE_RAIN);
            }
        }
        updateCycloneDrill(mc,attackDown);
        if (selfGustQueued) {
            selfGustQueued=false;
            // ClientTick.END is after LocalPlayer sent this tick's vanilla sneak and aim packets.
            if (weather==Weather.WIND && mc.options.keyShift.isDown() && rightReady())
                Storm.send(Storm.WIND_SELF_GUST);
        }

        if (leftActive) {
            if (!leftReady()) {
                stopLeft(mc,Storm.CANCEL);
                leftActive=false;
                attackLatched=attackDown;
            } else if (!attackDown) {
                stopLeft(mc,Storm.RELEASE);
                leftActive=false;
            } else {
                updateLeft(mc);
            }
        }

    }

    private static void flightBoostInput(Minecraft mc,boolean focused) {
        int phase=flightFxState(owner);
        boolean requested=focused && canControlFlight(mc) && visualLevelTwo(owner)
                && (phase==FLIGHT_UP || phase==FLIGHT_HOVER) && !owner.onGround()
                && mc.options.keySprint.isDown() && mc.options.keyUp.isDown() && !mc.options.keyShift.isDown();
        if (!requested) {
            if (boostInputSent && mc.getConnection()!=null) {
                if (owner!=null && (flightBoostVisual(owner) || StormPalladiumBoost.active(owner))) owner.setSprinting(false);
                Storm.send(Storm.FLIGHT_BOOST_RELEASE);
            }
            boostInputSent=false;
            boostInputBeat=0;
            return;
        }
        if (!boostInputSent || --boostInputBeat<=0) {
            Storm.send(Storm.FLIGHT_BOOST_KEEP);
            boostInputSent=true;
            boostInputBeat=4;
        }
    }

    static boolean gatheringVortexInput() { return vortexHeld && abilityDown(VORTEX_SLOT); }

    private static boolean updateReverseVortex(Minecraft mc,boolean eligible) {
        boolean down=abilityDown(VORTEX_SLOT);
        boolean press=down && !vortexLatched;
        vortexLatched=down;
        if (!eligible || !down) {
            if (vortexHeld && mc.getConnection()!=null)
                Storm.send(eligible ? Storm.VORTEX_RELEASE : Storm.VORTEX_CANCEL);
            vortexHeld=false;
            return false;
        }
        if (press) {
            cancelCasts(mc);
            stopCurtain(mc);
            vortexHeld=true;
            vortexPulse=0;
            Storm.send(Storm.VORTEX_START);
        } else if (vortexHeld && ++vortexPulse>=4) {
            vortexPulse=0;
            Storm.send(Storm.VORTEX_KEEP);
        }
        if (vortexHeld) {
            // No held attack should become an accidental second cast when the key is released.
            attackLatched=mc.options.keyAttack.isDown();
            rightLatched=mc.options.keyUse.isDown();
        }
        return vortexHeld;
    }

    private static void updateLeft(Minecraft mc) {
        if (weather==Weather.WIND) {
            if (charge<0) {
                charge=0;
                Storm.send(Storm.FIRE);
            } else if (++charge%4==0) Storm.send(Storm.FIRE);
            return;
        }

        if (!channeling) {
            channeling=true;
            leftPulse=Storm.LIGHTNING_KEEP_TICKS;
            Storm.send(Storm.FIRE);
            return;
        }
        if (--leftPulse<=0) {
            leftPulse=Storm.LIGHTNING_KEEP_TICKS;
            Storm.send(Storm.LIGHTNING_KEEP);
        }
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void weatherClick(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft mc=Minecraft.getInstance();
        refresh(mc);
        if (!accessible(mc) || !combat) return;
        if (event.isAttack()) {
            // Fix the action on the press edge: changing sneak or the target while held
            // must not convert a charge/mining hold into a drill (or a drill back to charge).
            boolean fresh=!attackLatched;
            attackLatched=true;
            if (vanillaMining || !leftReady()) return;
            if (pending==0 && fresh && !leftActive) {
                if (weather==Weather.WIND && mc.options.keyShift.isDown()) {
                    cycloneDrillQueued=true;
                } else {
                    // Standing wind mode can still mine a nearby solid block normally.
                    if (weather==Weather.WIND && mc.hitResult instanceof BlockHitResult hit
                            && hit.getType()==HitResult.Type.BLOCK && Storm.aim(owner)==null) {
                        vanillaMining=true;
                        return;
                    }
                    leftActive=true;
                    updateLeft(mc);
                }
            }
            event.setCanceled(true);
            event.setSwingHand(false);
        } else if (event.isUseItem() && event.getHand()==InteractionHand.MAIN_HAND) {
            if ((aimingLightning || windUseConsumed) && rightReady()) {
                event.setCanceled(true);
                event.setSwingHand(false);
                return;
            }
            if (rightLatched || pending!=0 || !rightReady()) return;
            rightLatched=true;
            if (weather==Weather.WIND && mc.options.keyShift.isDown()) {
                selfGustQueued=windUseConsumed=true;
                event.setCanceled(true);
                event.setSwingHand(false);
                return;
            }
            // Keep normal close interactions with players, passive mobs and usable blocks.
            if (mc.hitResult instanceof EntityHitResult hit && !(hit.getEntity() instanceof Enemy)) return;
            if (mc.hitResult instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
                var state=scene.getBlockState(hit.getBlockPos());
                if (state.hasBlockEntity() || state.getMenuProvider(scene,hit.getBlockPos())!=null
                        || !state.isCollisionShapeFullBlock(scene,hit.getBlockPos())) return;
            }
            rightUseHeld=true;
            aimingLightning=weather==Weather.LIGHTNING;
            lightningAimAccepted=false;
            windUseConsumed=!aimingLightning;
            rightPulse=0;
            Storm.send(Storm.RIGHT_PRESS);
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    @SubscribeEvent
    public static void hud(RenderGuiOverlayEvent.Post event) {
        if (event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type()) return;
        clearGauges();
        Minecraft mc=Minecraft.getInstance();
        if (mc.screen!=null || mc.options.hideGui || mc.player==null || !Storm.powered(mc.player)) return;
        var g=event.getGuiGraphics();
        int width=event.getWindow().getGuiScaledWidth(), height=event.getWindow().getGuiScaledHeight();
        drawStatus(g,width,height,flightFxState(mc.player));
        if (!combat) return;
        int center=width/2;
        if (charge>=0) {
            int y=height/2+16;
            for (int i=0;i<5;i++) {
                int x=center-29+i*12;
                g.fill(x,y,x+10,y+4,i<Storm.blades(charge)?0xff72f1c1:0x990d2132);
            }
            g.fill(center-29,y+6,center-29+58*Math.min(Storm.MAX_CHARGE,charge)/Storm.MAX_CHARGE,y+7,0xffffffff);
        }
        if (lightningAimAccepted) {
            var hint=Component.translatable("hud.xgeneration.storm.aim_lightning");
            g.drawCenteredString(mc.font,hint,center,height/2+15,0xff000000|Weather.LIGHTNING.rgb);
        }
    }

    private static void drawStatus(GuiGraphics g,int width,int height,int flight) {
        Position pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
        boolean energyVisible=pos!=Position.HIDDEN;
        boolean top=pos==Position.TOP_LEFT || pos==Position.TOP_RIGHT;
        boolean left=pos==Position.TOP_LEFT || pos==Position.BOTTOM_LEFT;
        if (width<45 || height<72) return;

        // Stop above Palladium's bottom indicator. Flight and glyph stay right independently of energy.
        int h=Math.min(RAIL_HEIGHT,height-62), y=top?29:height-h-30, bottom=y+h;
        int rightRail=1+HudEnergyAnchor.rightX(width,height,y-1,h+2,RAIL_WIDTH+2,width-34);
        int flightX=energyVisible && !left?rightRail-RAIL_GAP:rightRail;
        if (energyVisible) drawEnergy(g,width,left?27:rightRail,y,bottom);
        if (flight!=0 && !StormProgression.isLevelTwo(owner)) drawFlight(g,flightX,y,bottom,flight);
        if (combat) drawModeGlyph(g,width,height,left?27:rightRail,y,left);
    }

    private static void drawEnergy(GuiGraphics g,int width,int x,int y,int bottom) {
        int h=bottom-y, fillTop=bottom-(h*energy+energyCapacity-1)/energyCapacity;
        int accent=combat?0xff000000|weather.rgb:0xff69c7ff;
        drawRail(g,x,y,bottom,fillTop,0xd56396c3,0xd31b2b43,accent,0xff2861ab,0xffdef4ff);
        StormOverflowHud.draw(g,owner,x,y,RAIL_WIDTH,bottom,fillTop,accent);
        lastEnergyGauge=new EnergyGauge(x,y,x+RAIL_WIDTH,bottom,fillTop,width);
    }

    private static void drawFlight(GuiGraphics g,int x,int y,int bottom,int phase) {
        int duration=StormLevelOneFlight.MAX_TICKS;
        int amount=phase==FLIGHT_GLIDE?0:remainingFlight;
        int fillTop=bottom-((bottom-y)*amount+duration-1)/duration;
        int rim=phase==FLIGHT_GLIDE?0xb67f8ba6:0xe3bda8ed;
        int bright=phase==FLIGHT_HOVER?0xffddd3ff:remainingFlight<=30?0xffffca88:0xffd1baff;
        int deep=phase==FLIGHT_HOVER?0xff7b68bd:remainingFlight<=30?0xffad645f:0xff7054b1;
        drawRail(g,x,y,bottom,fillTop,rim,0xe0251e40,bright,deep,0xfff3ebff);
        lastFlightGauge=new FlightGauge(x,y,x+RAIL_WIDTH,bottom,fillTop,phase);
    }

    private static void drawRail(GuiGraphics g,int x,int y,int bottom,int fillTop,int rim,int socket,
                                 int bright,int deep,int cap) {
        g.fill(x-1,y-1,x+RAIL_WIDTH+1,bottom+1,rim);
        g.fill(x,y,x+RAIL_WIDTH,bottom,socket);
        if (fillTop<bottom) {
            g.fillGradient(x,fillTop,x+RAIL_WIDTH,bottom,bright,deep);
            g.fill(x,fillTop,x+RAIL_WIDTH,fillTop+1,cap);
        }
    }

    private static void drawModeGlyph(GuiGraphics g,int width,int height,int energyX,int railTop,boolean left) {
        int y=Math.max(1,Math.min(height-GLYPH_SIZE-1,railTop-GLYPH_SIZE-3));
        int centered=Math.max(1,Math.min(width-GLYPH_SIZE-1,energyX+Math.floorDiv(RAIL_WIDTH-GLYPH_SIZE,2)));
        // Center above the energy rail, except where a top-right ability header needs clearance.
        int safe=left?centered:HudEnergyAnchor.rightX(width,height,y,GLYPH_SIZE,GLYPH_SIZE,
                Math.min(centered,width-(y<28?52:24)-GLYPH_SIZE));
        int x=Math.max(1,Math.min(safe,centered));
        var image=weather==Weather.WIND?WIND_GLYPH:LIGHTNING_GLYPH;
        g.blit(image,x,y,GLYPH_SIZE,GLYPH_SIZE,0,0,GLYPH_TEXTURE,GLYPH_TEXTURE,GLYPH_TEXTURE,GLYPH_TEXTURE);
        lastModeGlyph=new ModeGlyph(x,y,GLYPH_SIZE,weather);
    }

    static final class Wheel extends Screen {
        private static final Weather[] MODES={Weather.WIND,Weather.LIGHTNING};
        private int radius;

        Wheel() { super(Component.translatable("ability.xgeneration.storm.weather_switch")); }
        @Override public boolean isPauseScreen() { return false; }

        @Override protected void init() {
            radius=Math.max(25,Math.min(72,Math.min(width,height)/2-22));
        }

        @Override public void tick() {
            if (minecraft==null || !minecraft.isWindowActive() || !combat || owner==null
                    || !owner.isAlive() || !Storm.powered(owner) || StormParalysis.active(owner)) onClose();
        }

        int selected(double x,double y) {
            double dx=x-width/2., dy=y-height/2.;
            if (Math.hypot(dx,dy)<radius*.32 || Math.abs(dx)<1) return -1;
            return dx<0?0:1;
        }

        private boolean confirmAtPointer() {
            var mouse=minecraft.mouseHandler;
            var window=minecraft.getWindow();
            return commit(selected(mouse.xpos()*width/window.getScreenWidth(),mouse.ypos()*height/window.getScreenHeight()));
        }

        boolean commit(int index) {
            if (index>=0 && index<MODES.length && MODES[index]!=weather && combat && owner!=null
                    && owner.isAlive() && Storm.powered(owner) && !StormParalysis.active(owner)
                    && minecraft.getConnection()!=null && minecraft.isWindowActive()) {
                pending=SWITCH_WAIT;
                Storm.send(MODES[index].ordinal());
            }
            onClose();
            return true;
        }

        @Override public void onClose() {
            weatherLatched=attackLatched=rightLatched=true;
            weatherHold=0;
            super.onClose();
        }

        @Override public boolean keyReleased(int key,int scan,int mods) {
            if (PalladiumKeyMappings.ABILITY_KEYS[WEATHER_SLOT].matches(key,scan)) return confirmAtPointer();
            return super.keyReleased(key,scan,mods);
        }

        @Override public boolean mouseReleased(double x,double y,int button) {
            if (PalladiumKeyMappings.ABILITY_KEYS[WEATHER_SLOT].matchesMouse(button)) return commit(selected(x,y));
            return super.mouseReleased(x,y,button);
        }

        @Override public boolean mouseClicked(double x,double y,int button) {
            if (button==0 && !PalladiumKeyMappings.ABILITY_KEYS[WEATHER_SLOT].matchesMouse(button))
                return commit(selected(x,y));
            return super.mouseClicked(x,y,button);
        }

        private void arc(GuiGraphics g,int index,double inner,double outer,int color) {
            var mesh=Tesselator.getInstance().getBuilder();
            mesh.begin(VertexFormat.Mode.TRIANGLE_STRIP,DefaultVertexFormat.POSITION_COLOR);
            double center=index==0?-Math.PI/2:Math.PI/2;
            for (int j=0;j<=24;j++) {
                double angle=center+(j/24.-.5)*(Math.PI-.055);
                for (double r : new double[]{outer,inner}) {
                    mesh.vertex(g.pose().last().pose(),(float)(width/2.+r*Math.sin(angle)),
                            (float)(height/2.-r*Math.cos(angle)),0).color(color).endVertex();
                }
            }
            BufferUploader.drawWithShader(mesh.end());
        }

        @Override public void render(GuiGraphics g,int mouseX,int mouseY,float delta) {
            int active=selected(mouseX,mouseY), cx=width/2, cy=height/2;
            // Do not veil the world outside the wheel. Color lives in thin edges and the glyphs.
            g.flush();
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.disableCull();
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            try {
                double inner=radius*.32;
                for (int i=0;i<MODES.length;i++) {
                    boolean selected=i==active;
                    int color=MODES[i].rgb;
                    double outer=radius+(selected?2.0:0.0);
                    arc(g,i,inner,outer,selected?0x5813181a:0x30161a1d);
                    arc(g,i,outer-(selected?1.25:1),outer,selected?0xe7000000|color:0x6297a2a6);
                    if (selected) arc(g,i,inner,inner+.8,0x85000000|color);
                }
            } finally {
                RenderSystem.enableCull();
                RenderSystem.disableBlend();
            }

            int iconSize=radius<45?12:16;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            try {
                for (int i=0;i<MODES.length;i++) {
                    int x=cx+(int)(radius*.65*(i==0?-1:1));
                    ResourceLocation image=i==0?WIND_GLYPH:LIGHTNING_GLYPH;
                    g.blit(image,x-iconSize/2,cy-iconSize-1,iconSize,iconSize,0,0,
                            GLYPH_TEXTURE,GLYPH_TEXTURE,GLYPH_TEXTURE,GLYPH_TEXTURE);
                }
            } finally {
                RenderSystem.disableBlend();
            }
            for (int i=0;i<MODES.length;i++) {
                var label=Component.translatable(i==0?"ability.xgeneration.storm.wind":"ability.xgeneration.storm.lightning");
                int x=cx+(int)(radius*.65*(i==0?-1:1));
                g.drawCenteredString(font,label,x,cy+3,active==i?0xff000000|MODES[i].rgb:0xfff0f2f2);
            }
            // Keep both lines above the wheel and clear of the vanilla hearts/hotbar.
            int titleY=Math.max(2,cy-radius-25);
            int helpY=Math.max(titleY+11,cy-radius-13);
            g.drawCenteredString(font,title,cx,titleY,0xffffffff);
            g.drawCenteredString(font,Component.translatable(active<0?"weather.xgeneration.cancel"
                    :"hud.xgeneration.storm.weather_pick"),cx,helpY,0xffedf0ef);
        }
    }
}
