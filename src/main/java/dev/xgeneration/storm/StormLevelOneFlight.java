package dev.xgeneration.storm;

import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Server-side double-jump-and-hold flight; the unbounded lease is earned at level two. */
final class StormLevelOneFlight {
    static final int MAX_TICKS=8*20;
    static final int HOVER_TICKS=30;
    static final float FLIGHT_SPEED=.032f, LEVEL_TWO_FLIGHT_SPEED=.041f;
    private static final int BOOST_FORWARD_TICKS=2, BOOST_INPUT_TIMEOUT=12;
    private static final double BOOST_MIN_STEP=.12, BOOST_MAX_STEP=1.20, BOOST_ALIGNMENT=.78;
    static final double GLIDE_SPEED=.13;
    private static final int HOLD_TIMEOUT=14;
    static final double DIVE_SPEED=.34;
    static final double DIVE_STEP=.045;
    static final double LEVEL_TWO_ASCENT=.46, LEVEL_TWO_DESCENT=.65, ABSORB_HORIZONTAL_DRAG=.88;
    private static final double LEVEL_TWO_ACCELERATION=.105, LEVEL_TWO_BRAKING=.165;
    private static final String LEGACY_GRANT="XGenerationStormFlight";
    private static final String GRANT="XGenerationStormLevelOneFlightSpeed";
    private static final String GRANT_SPEED="XGenerationStormGrantedFlightSpeed";

    private boolean initialized, owned, airborne, hovering, gliding, spent;
    private long launchAt, keepAt, hoverAt, motionAt=Long.MIN_VALUE;
    private long selfGustMotionUntil=Long.MIN_VALUE, boostSampleAt=Long.MIN_VALUE, boostInputUntil=Long.MIN_VALUE;
    private int remaining, forwardTicks;
    private Vec3 boostPosition;
    private double glideY, poweredDiveY, levelTwoY;
    private float grantedSpeed=FLIGHT_SPEED;
    private boolean poweredDive, levelTwo, levelTwoVertical, boosting;

    int remainingTicks() { return remaining; }
    boolean flying() { return airborne; }
    boolean hovering() { return hovering; }
    boolean gliding() { return gliding; }
    boolean inFlight() { return owned && airborne && !gliding; }
    boolean unlimited() { return inFlight() && levelTwo; }
    boolean boosting() { return boosting && unlimited(); }

    void keepBoostInput(ServerPlayer p,long now) {
        if (validBoostProvider(p) && eligible(p) && !p.onGround() && !p.isShiftKeyDown()
                && !p.isUsingItem()) boostInputUntil=now+BOOST_INPUT_TIMEOUT;
    }

    void releaseBoostInput(ServerPlayer p,long now) {
        boolean stopNativeSprint=boosting && now>=launchAt && matchingVanillaGrant(p);
        if (boosting) StormPalladiumBoost.end(p);
        clearBoost();
        if (stopNativeSprint && !StormPalladiumBoost.foreignActive(p)) {
            // Vanilla can keep sprinting when Ctrl is released and W is still held.
            p.setSprinting(false);
            if (!p.onGround() && eligible(p)) resumeOrdinaryFlight(p);
        }
    }

    void noteSelfGust(ServerPlayer p,long now) {
        selfGustMotionUntil=now+StormSelfGust.MOTION_GRACE_TICKS;
        poweredDive=levelTwoVertical=false;
        releaseBoostInput(p,now);
    }

    private boolean keepingSelfGustMotion(long now) { return now<selfGustMotionUntil; }

    /** Start is routed only in combat mode. Never lends vanilla flight before this validated request. */
    void start(ServerPlayer p,long now) {
        prepare(p);
        if(!eligible(p) || StormPalladiumBoost.foreignActive(p)) return;
        levelTwo=StormProgression.isLevelTwo(p);
        if(hovering) {
            var abilities=p.getAbilities();
            // The new Space press refreshes input only; flight keeps its original lease and deadline.
            if(owned && airborne && !gliding && !p.onGround() && !p.isShiftKeyDown()
                    && abilities.mayfly && Float.compare(abilities.getFlyingSpeed(),grantedSpeed)==0
                    && now>=hoverAt && (levelTwo || now-hoverAt<HOVER_TICKS)
                    && leaseActive(now)) {
                hovering=false;
                keepAt=now;
            }
            return;
        }
        if(airborne || gliding || spent || p.getAbilities().mayfly) return;

        // A fresh double-press may start this lease anywhere, including late in a free fall.
        // The spent flag, not time since takeoff, gates the next lease until landing.
        boolean takeOffFromGround=p.onGround();
        // Normally the first jump already lifted the player; handle an early second tap/landing at a low ceiling.
        if(takeOffFromGround) p.setOnGround(false);
        grant(p);
        airborne=spent=true;
        launchAt=keepAt=now;
        levelTwoVertical=false;
        remaining=MAX_TICKS;
        StormWindFeedback.flightLift(p,takeOffFromGround);
        p.fallDistance=0;
        if(takeOffFromGround) {
            Vec3 wind=p.getDeltaMovement();
            launchMotion(p,new Vec3(wind.x,Math.max(.22,wind.y),wind.z));
        } else {
            // Arrest a long fall once, without a horizontal motion packet or a second upward jump.
            setVerticalMotion(p,catchFallY(p.getDeltaMovement().y));
        }
    }

    void keep(ServerPlayer p,long now) {
        if(airborne && !hovering && leaseActive(now)) keepAt=now;
    }

    void releaseInput(ServerPlayer p,long now) {
        if(!airborne || hovering) return;
        if(!leaseActive(now) || !levelTwo && p.isShiftKeyDown()) {
            finishFlight(p,now);
            return;
        }
        beginHover(p,now);
    }

    void lower(ServerPlayer p,long now) {
        if(hovering && !levelTwo) finishFlight(p,now);
        else keep(p,now);
    }

    void tick(ServerPlayer p,boolean combatMode,long now) {
        tick(p,combatMode,now,false);
    }

    void tick(ServerPlayer p,boolean combatMode,long now,boolean absorbing) {
        prepare(p);
        var abilities=p.getAbilities();


        if(!p.isAlive() || p.isCreative() || p.isSpectator()) {
            clear(p);
            return;
        }
        if (StormPalladiumBoost.foreignActive(p)) {
            // A different power may fly with mayfly=false. Release only Storm's grant and motion.
            clear(p);
            return;
        }
        if(owned && (!abilities.mayfly || Float.compare(abilities.getFlyingSpeed(),grantedSpeed)!=0)) {
            // A game-mode/ability change or a different provider can take over. Never fight it.
            release(p);
            airborne=hovering=gliding=false;
            remaining=0;
            poweredDive=levelTwoVertical=false;
            clearBoost();
            spent=true;
        }
        if(!owned && abilities.mayfly) {
            // Flight we did not grant must never count, or disappear when Storm leaves combat.
            airborne=hovering=gliding=false;
            clearBoost();
            remaining=0;
            return;
        }

        boolean ground=p.onGround();
        if(ground && (!airborne || now-launchAt>=2)) {
            if (spent && (airborne || gliding)) StormWindFeedback.flightLand(p);
            release(p);
            airborne=hovering=gliding=spent=poweredDive=levelTwoVertical=false;
            clearBoost();
            remaining=0;
        }

        if(airborne) {
            levelTwo=StormProgression.isLevelTwo(p);
            if(!combatMode || !eligible(p) || !leaseActive(now)
                    || !levelTwo && hovering && (now-hoverAt>=HOVER_TICKS || p.isShiftKeyDown())) {
                finishFlight(p,now);
            } else {
                if(!hovering && now-keepAt>=HOLD_TIMEOUT) beginHover(p,now);
                remaining=levelTwo ? MAX_TICKS : MAX_TICKS-(int)(now-launchAt);
                observeBoost(p,now,absorbing);
                if (boosting()) {
                    // Only one flight controller at a time. Palladium now owns XYZ, hitbox and banking.
                    if (abilities.flying) {
                        abilities.flying=false;
                        p.onUpdateAbilities();
                    }
                    levelTwoVertical=false;
                } else if (!ground) resumeOrdinaryFlight(p);
                updateGrantedSpeed(p);
                p.fallDistance=0;
                // An authorized self-gust is a one-time velocity, not a new flight lease.
                if(!boosting() && !keepingSelfGustMotion(now)) {
                    if(levelTwo) applyLevelTwoVertical(p,now,absorbing);
                    else if(hovering) applyHover(p);
                    else applyPoweredDive(p,now);
                }
            }
        }
        if(gliding) {
            if(eligible(p) && !ground) continueGlide(p,now);
            else gliding=false;
        }
    }

    private void prepare(ServerPlayer p) {
        if(initialized) return;
        initialized=true;
        cleanUnownedGrant(p);
    }

    private static boolean eligible(ServerPlayer p) {
        return p.isAlive() && !p.isCreative() && !p.isSpectator()
                && !p.isPassenger() && !p.isVehicle() && !p.isSleeping()
                && !p.isFallFlying() && !p.isInWaterOrBubble() && !p.isInLava() && !p.onClimbable()
                && !StormParalysis.active(p)
                && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p)
                && !dev.xgeneration.jeangrey.JeanGreyPsychicSkills.isGravitySuppressed(p);
    }

    private boolean leaseActive(long now) {
        return now>=launchAt && (levelTwo || now-launchAt<MAX_TICKS);
    }

    private void applyLevelTwoVertical(ServerPlayer p,long now,boolean absorbing) {
        if(motionAt==now) return;
        motionAt=now;
        if(!levelTwoVertical) levelTwoY=initialLevelTwoY(p.getDeltaMovement().y);
        levelTwoVertical=true;
        levelTwoY=stepLevelTwoY(levelTwoY,levelTwoTarget(p.isShiftKeyDown(),!hovering,absorbing));
        if(absorbing) {
            // A gentle drag slows the existing glide without pinning the player inside the cloud.
            Vec3 motion=p.getDeltaMovement();
            p.setDeltaMovement(motion.x*ABSORB_HORIZONTAL_DRAG,levelTwoY,motion.z*ABSORB_HORIZONTAL_DRAG);
        } else setVerticalMotion(p,levelTwoY);
    }

    private void beginHover(ServerPlayer p,long now) {
        hovering=true;
        hoverAt=now;
        if(!levelTwo && !keepingSelfGustMotion(now)) applyHover(p);
    }

    private void applyHover(ServerPlayer p) {
        poweredDive=false;
        setVerticalMotion(p,0);
    }

    private void applyPoweredDive(ServerPlayer p,long now) {
        if(!p.isShiftKeyDown()) {
            if(poweredDive) setVerticalMotion(p,0);
            poweredDive=false;
            return;
        }
        if(!poweredDive) poweredDiveY=initialGlideY(p.getDeltaMovement().y);
        poweredDive=true;
        if(motionAt!=now) {
            motionAt=now;
            poweredDiveY=stepY(poweredDiveY,-DIVE_SPEED);
        }
        setVerticalMotion(p,poweredDiveY);
    }

    private void finishFlight(ServerPlayer p,long now) {
        clearBoost();
        airborne=hovering=poweredDive=levelTwoVertical=false;
        remaining=0;
        release(p);
        if(!p.onGround() && eligible(p)) {
            gliding=true;
            glideY=initialGlideY(p.getDeltaMovement().y);
            motionAt=now-1;
        }
    }

    private void continueGlide(ServerPlayer p,long now) {
        p.fallDistance=0;
        if(keepingSelfGustMotion(now)) {
            // Track natural motion for the handoff without overwriting the burst.
            glideY=initialGlideY(p.getDeltaMovement().y);
            return;
        }
        if(motionAt==now) return;
        motionAt=now;
        glideY=stepY(glideY,p.isShiftKeyDown() ? -DIVE_SPEED : -GLIDE_SPEED);
        setVerticalMotion(p,glideY);
    }

    static double catchFallY(double velocity) { return Math.max(-GLIDE_SPEED,velocity); }

    static double initialGlideY(double velocity) {
        return Math.max(-DIVE_SPEED,Math.min(.045,velocity));
    }

    static double stepY(double current,double target) {
        return current>target ? Math.max(target,current-DIVE_STEP) : Math.min(target,current+DIVE_STEP);
    }

    static float flightSpeed(boolean levelTwo) { return levelTwo ? LEVEL_TWO_FLIGHT_SPEED : FLIGHT_SPEED; }

    static double initialLevelTwoY(double velocity) {
        return Math.max(-LEVEL_TWO_DESCENT,Math.min(LEVEL_TWO_ASCENT,velocity));
    }

    static double levelTwoTarget(boolean crouching,boolean climbing,boolean absorbing) {
        return crouching ? -LEVEL_TWO_DESCENT : climbing && !absorbing ? LEVEL_TWO_ASCENT : 0;
    }

    static double stepLevelTwoY(double current,double target) {
        // Faster braking for a released Space, a stationary absorb, or reversing the climb.
        double step=target==0 || current*target<0 ? LEVEL_TWO_BRAKING : LEVEL_TWO_ACCELERATION;
        return current>target ? Math.max(target,current-step) : Math.min(target,current+step);
    }

    private static void setVerticalMotion(ServerPlayer p,double y) {
        // The client predicts this Y curve; a motion packet would overwrite predicted movement
        // in all three axes and cause visible correction jitter.
        Vec3 motion=p.getDeltaMovement();
        p.setDeltaMovement(motion.x,y,motion.z);
    }

    private static void launchMotion(ServerPlayer p,Vec3 wind) {
        p.setDeltaMovement(wind);
        if(p.connection!=null) p.connection.send(new ClientboundSetEntityMotionPacket(p.getId(),wind));
    }

    private void grant(ServerPlayer p) {
        var a=p.getAbilities();
        p.getPersistentData().putFloat(GRANT,a.getFlyingSpeed());
        owned=true;
        a.mayfly=a.flying=true;
        setGrantedSpeed(p,flightSpeed(levelTwo));
    }

    private boolean matchingVanillaGrant(ServerPlayer p) {
        var a=p.getAbilities();
        return owned && p.isAlive() && !p.isCreative() && !p.isSpectator()
                && a.mayfly && Float.compare(a.getFlyingSpeed(),grantedSpeed)==0;
    }

    private boolean validBoostProvider(ServerPlayer p) {
        return unlimited() && matchingVanillaGrant(p)
                && (boosting ? StormPalladiumBoost.active(p) : p.getAbilities().flying);
    }

    private void resumeOrdinaryFlight(ServerPlayer p) {
        if (matchingVanillaGrant(p) && !StormPalladiumBoost.foreignActive(p) && !p.getAbilities().flying) {
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
        }
    }

    private void observeBoost(ServerPlayer p,long now,boolean absorbing) {
        if (!validBoostProvider(p) || p.onGround() || p.isShiftKeyDown() || p.isUsingItem()
                || absorbing || levelTwoVertical && levelTwoY<-.12 || keepingSelfGustMotion(now)
                || now>=boostInputUntil) {
            releaseBoostInput(p,now);
            return;
        }
        if (boosting) {
            // After admission, steep camera pitch/rolling belong to Palladium, not the initial flat test.
            if (!p.isSprinting()) releaseBoostInput(p,now);
            return;
        }
        if (boostSampleAt==now) return;
        Vec3 pos=p.position();
        Vec3 before=boostSampleAt==now-1 ? boostPosition : null;
        boostPosition=pos;
        boostSampleAt=now;
        // Remote ServerPlayers' received movement is positional; getDeltaMovement() alone can be stale.
        if (!p.isSprinting() || before==null) {
            forwardTicks=0;
            boosting=false;
            return;
        }
        Vec3 step=pos.subtract(before);
        Vec3 forward=Vec3.directionFromRotation(0,p.getYRot());
        if (!forwardBoostStep(step,forward)) {
            forwardTicks=0;
            boosting=false;
            return;
        }
        forwardTicks=Math.min(BOOST_FORWARD_TICKS,forwardTicks+1);
        if (forwardTicks>=BOOST_FORWARD_TICKS) {
            boosting=StormPalladiumBoost.begin(p);
            if (!boosting) forwardTicks=0;
        }
    }

    static boolean forwardBoostStep(Vec3 step,Vec3 forward) {
        double speedSqr=step.horizontalDistanceSqr();
        return speedSqr>=BOOST_MIN_STEP*BOOST_MIN_STEP && speedSqr<=BOOST_MAX_STEP*BOOST_MAX_STEP
                && Math.abs(step.y)<=1.1
                && step.x*forward.x+step.z*forward.z>=Math.sqrt(speedSqr)*BOOST_ALIGNMENT;
    }

    private void clearBoost() {
        boosting=false;
        forwardTicks=0;
        boostSampleAt=boostInputUntil=Long.MIN_VALUE;
        boostPosition=null;
    }

    // Reuse the actual vanilla survival flight scalar and its authoritative abilities packet.
    // This changes the horizontal acceleration on owner and server without multiplying velocity.
    private void updateGrantedSpeed(ServerPlayer p) {
        float wanted=flightSpeed(levelTwo);
        if(Float.compare(wanted,grantedSpeed)!=0) setGrantedSpeed(p,wanted);
    }

    private void setGrantedSpeed(ServerPlayer p,float speed) {
        grantedSpeed=speed;
        p.getPersistentData().putFloat(GRANT_SPEED,speed);
        p.getAbilities().setFlyingSpeed(speed);
        p.onUpdateAbilities();
    }

    private void release(ServerPlayer p) {
        if(!owned) return;
        StormPalladiumBoost.end(p);
        owned=false;
        releaseSavedGrant(p);
    }

    void clear(ServerPlayer p) {
        release(p);
        airborne=hovering=gliding=spent=poweredDive=levelTwo=levelTwoVertical=false;
        clearBoost();
        remaining=0;
        motionAt=selfGustMotionUntil=Long.MIN_VALUE;
    }

    /** The former permanent survival grant can survive in old player saves. */
    static void cleanLegacyGrant(ServerPlayer p) {
        var data=p.getPersistentData();
        if(!data.getBoolean(LEGACY_GRANT)) return;
        data.remove(LEGACY_GRANT);
        var abilities=p.getAbilities();
        if(!p.isCreative() && !p.isSpectator() && (abilities.mayfly || abilities.flying)) {
            abilities.mayfly=abilities.flying=false;
            p.onUpdateAbilities();
        }
    }

    /** Call only before creating a State or after dropping the previous State. */
    static void cleanUnownedGrant(ServerPlayer p) {
        cleanLegacyGrant(p);
        StormPalladiumBoost.end(p);
        releaseSavedGrant(p);
    }

    private static void releaseSavedGrant(ServerPlayer p) {
        var data=p.getPersistentData();
        if(!data.contains(GRANT,Tag.TAG_FLOAT)) {
            data.remove(GRANT_SPEED);
            return;
        }
        float previous=data.getFloat(GRANT);
        // Old persisted leases predate the rank speed and only ever granted the Lv1 scalar.
        float expected=data.contains(GRANT_SPEED,Tag.TAG_FLOAT) ? data.getFloat(GRANT_SPEED) : FLIGHT_SPEED;
        data.remove(GRANT);
        data.remove(GRANT_SPEED);
        var abilities=p.getAbilities();
        // If another provider already changed this scalar, don't revoke its grant.
        if(Float.compare(abilities.getFlyingSpeed(),expected)!=0) return;
        abilities.setFlyingSpeed(Float.isFinite(previous) && previous>=0 ? previous : .05f);
        if(!p.isCreative() && !p.isSpectator()) abilities.mayfly=abilities.flying=false;
        p.onUpdateAbilities();
    }
}
