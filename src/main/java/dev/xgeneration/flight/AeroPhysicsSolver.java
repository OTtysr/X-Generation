package dev.xgeneration.flight;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * Original, deterministic Minecraft character controller. One update is one 20 Hz
 * game tick, in blocks/tick. Gravity and drag affect inertial velocity; the
 * camera is a steering request, never an unpowered source of speed.
 */
public final class AeroPhysicsSolver {
    public record StepResult(
            FlightSnapshot snapshot,
            Vec3 velocity,
            boolean triggeredFlap,
            boolean triggeredUpdraft,
            boolean triggeredBrake,
            boolean triggeredBurst,
            boolean suppressFallDamage
    ) {}

    private AeroPhysicsSolver() {}

    public static StepResult step(
            FlightProfile p,
            FlightSnapshot prev,
            Vec3 currentVel,
            FlightInput in,
            boolean onGround,
            boolean inFluid,
            FlightMode mode,
            float dtSeconds
    ) {
        int ticks = prev.tickCount() + 1;
        int flapCd = Math.max(0, prev.flapCooldown() - 1);
        int burstCd = Math.max(0, prev.burstCooldown() - 1);
        int updraftCd = Math.max(0, prev.updraftCooldown() - 1);
        int burstLeft = Math.max(0, prev.burstRemaining() - 1);

        boolean triggeredFlap = false;
        boolean triggeredUpdraft = false;
        boolean triggeredBrake = false;
        boolean triggeredBurst = false;

        Vec3 look = lookVec(in.pitchDeg(), in.yawDeg());
        Vec3 flatForward = flatForward(in.yawDeg());
        Vec3 right = new Vec3(-flatForward.z, 0.0, flatForward.x);

        Attitude body = attitude(p, prev, currentVel, in);
        Vec3 vel = currentVel;
        FlightState state = prev.state();
        float diveEnergy = prev.diveEnergy();
        float flapPulse = Math.max(0f, prev.flapPulse() - 0.09f);

        // Swimming / submerged cleanly returns to ground/non-flying state.
        if (inFluid) {
            FlightSnapshot snap = buildSnapshot(
                    FlightState.GROUND, vel, in, prev, mode, p,
                    0f, 0f, 0f, 0f, 0f, 0f, 0f,
                    0, flapCd, burstCd, updraftCd, ticks, body);
            return new StepResult(snap, vel, false, false, false, false, false);
        }

        // Ground handling & Wind Born style Updraft takeoff (sneak + jump).
        if (onGround) {
            if (p.allowUpdraft() && in.sneaking() && in.jumpPressed() && updraftCd == 0) {
                state = FlightState.TAKEOFF;
                vel = flatForward.scale(p.updraftForward()).add(0.0, p.updraftUp(), 0.0);
                updraftCd = p.updraftCooldownTicks();
                flapCd = Math.max(flapCd, Math.min(8, p.flapCooldownTicks()));
                flapPulse = 1.0f;
                diveEnergy = 0f;
                triggeredUpdraft = true;
            } else {
                state = FlightState.GROUND;
                diveEnergy = Math.max(0f, diveEnergy - 0.15f);
                FlightSnapshot snap = buildSnapshot(
                        state, vel, in, prev, mode, p,
                        flapPhaseStep(prev.flapPhase(), 0.02f, flapPulse),
                        ease(prev.spread(), 0.0f, 0.22f),
                        ease(prev.sweepBack(), 0.0f, 0.25f),
                        ease(prev.brakeBlend(), 0.0f, 0.25f),
                        ease(prev.hoverBlend(), 0.0f, 0.25f),
                        flapPulse, diveEnergy,
                        0, flapCd, burstCd, updraftCd, ticks, body);
                return new StepResult(snap, vel, false, false, false, false, false);
            }
        } else if (!state.isAirborne()) {
            // Holding the original ground jump into the air starts the wings too.
            if (in.jumpPressed() || in.jumpHeld()) {
                state = FlightState.POWERED;
                if (p.allowFlap() && flapCd == 0) {
                    vel = vel.add(body.axis().scale(0.10)).add(0.0, p.flapUp() * 0.40, 0.0);
                    flapCd = p.flapCooldownTicks();
                    flapPulse = 1.0f;
                    triggeredFlap = true;
                }
            } else {
                FlightSnapshot snap = buildSnapshot(
                        FlightState.GROUND, vel, in, prev, mode, p,
                        prev.flapPhase(),
                        ease(prev.spread(), 0.0f, 0.18f),
                        ease(prev.sweepBack(), 0.0f, 0.20f),
                        ease(prev.brakeBlend(), 0.0f, 0.20f),
                        ease(prev.hoverBlend(), 0.0f, 0.20f),
                        flapPulse, diveEnergy,
                        0, flapCd, burstCd, updraftCd, ticks, body);
                return new StepResult(snap, vel, false, false, false, false, false);
            }
        }

        boolean fast = in.forward() > 0.1f && in.sprinting() && !in.brakeHeld();
        boolean drive = p.allowFlap() && (in.forward() > 0.08f || in.jumpHeld()) && !in.brakeHeld();
        boolean poweredStroke = drive && state != FlightState.BURST;
        if (poweredStroke && flapCd == 0 && !triggeredUpdraft) {
            flapCd = Math.max(3, p.flapCooldownTicks() - (fast ? 3 : 0));
            flapPulse = 1f;
            triggeredFlap = true;
        }

        if (p.allowBurst() && in.burstPressed() && burstCd == 0) {
            state = FlightState.BURST;
            burstLeft = p.burstDurationTicks();
            burstCd = p.burstCooldownTicks();
            // The character launches where their shoulders point, not through a camera snap.
            vel = vel.scale(0.45).add(body.axis().scale(p.burstSpeed() * 0.72)).add(0, p.burstUp(), 0);
            flapPulse = 1f;
            triggeredBurst = true;
        }

        if (state == FlightState.BURST && burstLeft > 0 && (!in.brakeHeld() || triggeredBurst)) {
            vel = vel.lerp(body.axis().scale(p.burstSpeed()), 0.34);
        } else if (triggeredUpdraft || (state == FlightState.TAKEOFF && !drive && !in.brakeHeld() && vel.y > 0.2)) {
            vel = vel.add(0.0, -p.gravityAccel() * 0.85, 0.0);
        } else if (p.allowBrake() && in.brakeHeld()) {
            boolean wasHover = state == FlightState.HOVER;
            boolean settle = wasHover || (Math.hypot(vel.x, vel.z) < p.precisionSpeed()
                    && Math.abs(vel.y) < p.precisionSpeed() * 1.08);
            if (!settle || !p.allowHover()) {
                triggeredBrake = prev.state() != FlightState.BRAKE && prev.state() != FlightState.HOVER;
                state = FlightState.BRAKE;
                double blend = 0.62 + 0.38 * prev.brakeBlend();
                double factor = 1.0 - p.brakeDecel() * blend;
                vel = new Vec3(vel.x * factor, vel.y * (1.0 - p.brakeDecel() * (0.82 + blend * 0.55)), vel.z * factor);
                if (!p.allowHover()) vel = vel.add(0,-p.gravityAccel() * 0.35,0);
            } else {
                state = FlightState.HOVER;
                // Enter hover with a cushioned hand-over rather than an instant full-strength stop.
                vel = stepHover(vel, flatForward, right, in, p, wasHover ? prev.hoverBlend() : 0f);
            }
        } else if (state == FlightState.HOVER && !drive) {
            vel = stepHover(vel, flatForward, right, in, p, prev.hoverBlend());
        } else {
            vel = flyWings(p, vel, body, in, drive, fast, diveEnergy, flapPulse);
            boolean wasDiving = prev.state() == FlightState.DIVE;
            boolean diving = body.pitch() > (wasDiving ? 20f : 32f)
                    && vel.y < (wasDiving ? -0.025 : -0.07);
            state = diving ? FlightState.DIVE : (fast ? FlightState.SPRINT
                    : drive ? FlightState.POWERED : FlightState.GLIDE);
            if (diving && currentVel.y < -0.07 && vel.y < -0.07) {
                diveEnergy = Math.min(1f,diveEnergy + (float)(Math.min(-currentVel.y,-vel.y) * p.diveAccel()));
            } else if (vel.y > 0 && body.pitch() < -5) {
                diveEnergy = Math.max(0f, diveEnergy - (float)(0.012 + vel.y * 0.10));
            } else {
                diveEnergy = Math.max(0f, diveEnergy - 0.004f);
            }
            // A spent climb gives a real, recoverable sink, not an automatic hover.
            // The separated entry/recovery bands keep posture stable near the boundary.
            double pathPitch = Math.toDegrees(Math.atan2(-vel.y, Math.hypot(vel.x,vel.z)));
            double pitchLag = pathPitch - body.pitch();
            boolean spent = vel.length() < p.stallThreshold()*0.84 && vel.y < 0.03;
            boolean highNose = body.pitch() < -24 && pitchLag > 27
                    && vel.length() < p.minGlideSpeed()*1.20;
            if (prev.state() == FlightState.STALL) {
                boolean recovered = drive && vel.length() > p.stallThreshold()*1.05
                        || body.pitch() > -7 && vel.length() > p.minGlideSpeed()*1.14;
                if (!recovered) state = FlightState.STALL;
            } else if (!drive && !diving && (spent || highNose)) state = FlightState.STALL;
        }
        if (state == FlightState.HOVER || state == FlightState.BRAKE || state == FlightState.BURST)
            diveEnergy = Math.max(0f, diveEnergy - 0.025f);

        // Compute normalized wing/pose animation signals.
        float speedF = (float) vel.length();
        float targetSpread = switch (state) {
            case GROUND -> 0f;
            case TAKEOFF -> 0.95f;
            case GLIDE -> 0.82f;
            case POWERED -> 0.98f;
            case SPRINT -> 0.72f;
            case STALL -> 0.94f;
            case DIVE -> 0.55f;
            case BRAKE -> 1.0f;
            case HOVER -> 0.92f;
            case BURST -> 0.70f;
        };
        float targetSweep = state == FlightState.DIVE
                ? Mth.clamp((speedF - (float) p.minGlideSpeed()) / Math.max(0.1f, (float) (p.maxDiveSpeed() - p.minGlideSpeed())), 0.25f, 1.0f)
                : (state == FlightState.BURST ? 0.78f : state == FlightState.SPRINT ? 0.53f : 0.0f);
        float targetBrake = state == FlightState.BRAKE ? 1.0f : 0.0f;
        float targetHover = state == FlightState.HOVER ? 1.0f : 0.0f;

        float phaseSpeed = switch (state) {
            case HOVER -> 0.085f;
            case TAKEOFF -> 0.11f;
            case BRAKE -> 0.045f;
            case BURST -> 0.07f;
            case DIVE -> 0.015f;
            case GLIDE -> 0.024f;
            case POWERED -> 0.070f;
            case SPRINT -> 0.098f;
            case STALL -> 0.035f;
            case GROUND -> 0.0f;
        };

        float spread = ease(prev.spread(), targetSpread, 0.20f);
        float sweepBack = ease(prev.sweepBack(), targetSweep, 0.18f);
        float brakeBlend = ease(prev.brakeBlend(), targetBrake, 0.24f);
        float hoverBlend = ease(prev.hoverBlend(), targetHover, 0.20f);
        float flapPhase = flapPhaseStep(prev.flapPhase(), phaseSpeed, flapPulse);

        FlightSnapshot snap = buildSnapshot(
                state, vel, in, prev, mode, p,
                flapPhase, spread, sweepBack, brakeBlend, hoverBlend, flapPulse, diveEnergy,
                burstLeft, flapCd, burstCd, updraftCd, ticks, body);

        return new StepResult(snap, vel, triggeredFlap, triggeredUpdraft, triggeredBrake, triggeredBurst, true);
    }

    // Intent (camera + keys), body attitude, and world velocity are deliberately separate.
    // Minecraft convention: pitch positive down, yaw positive to the player's right.
    // Bank is negative into a right-hand turn. All feedback uses one fixed simulation tick.
    private record Attitude(float pitch, float yaw, float bank) {
        Vec3 axis() { return Vec3.directionFromRotation(pitch, yaw); }
    }

    private static Attitude attitude(FlightProfile p, FlightSnapshot prev, Vec3 vel, FlightInput in) {
        if (!prev.isFlying()) return new Attitude(in.pitchDeg(), in.yawDeg(), 0f);
        boolean precision = in.brakeHeld() || (prev.state() == FlightState.HOVER
                && in.forward() <= 0.08 && !in.jumpHeld());
        double n = Mth.clamp(vel.length() / p.sprintSpeed(), 0.0, 1.15);
        float stick = Mth.clamp(in.strafe(), -1f, 1f);
        float yawError = Mth.wrapDegrees(in.yawDeg() - prev.yawDeg());
        double turnLimit = p.turnDegreesPerTick() * (2.7 / (0.95 + 1.85*n*n));
        double bankCap = p.bankLimitDeg();
        double rollIntent = -stick * 0.99 - Mth.clamp(yawError / 58.0, -1.0, 1.0)
                * (0.78 - 0.69*Math.abs(stick));
        double rollTarget = precision ? 0.0 : Mth.clamp(rollIntent, -1.0, 1.0) * bankCap;
        float bank = chase(prev.bankDeg(), rollTarget, precision ? 6.0 : 5.1, 0.24);
        double cameraPull = Mth.clamp(yawError * 0.40, -turnLimit, turnLimit)
                * (1.0 - 0.92 * Math.abs(stick));
        // Banking is a continuing turn rate, not a fixed lateral offset relative to the camera.
        // A held bank should carve an arc that can be released mid-corner. The mouse
        // still gets full heading response; only constant rudder/wing pressure is capped.
        double bankTurn = -Math.sin(Math.toRadians(bank)) * turnLimit * (0.22 + 0.39*Math.abs(stick));
        double yawStep = precision ? Mth.clamp(yawError * 0.36, -18.0, 18.0)
                : Mth.clamp(cameraPull + bankTurn, -turnLimit, turnLimit);
        float yaw = Mth.wrapDegrees((float)(prev.yawDeg() + yawStep));

        double climb = in.jumpHeld() && !precision ? 32.0 : 0.0;
        double desiredPitch = Mth.clamp(in.pitchDeg() - climb - (precision ? 0.0 : Math.max(0.0,-in.forward())*7.5),
                -83.0, 83.0);
        if (prev.state() == FlightState.STALL && !precision && !in.jumpHeld() && in.forward()<=0.08)
            desiredPitch = Math.max(14.0, desiredPitch + 16.0);
        if (precision) desiredPitch *= 0.28;
        float pitch = chase(prev.pitchDeg(), desiredPitch, 10.5 - Math.min(n,1.0)*4.0, 0.36);
        return new Attitude(pitch, yaw, bank);
    }

    private static float chase(float old, double target, double limit, double gain) {
        return (float)(old + Mth.clamp((target-old)*gain, -limit, limit));
    }

    private static Vec3 flyWings(FlightProfile p, Vec3 velocity, Attitude body, FlightInput in,
                                 boolean drive, boolean fast, float reserve, float pulse) {
        double speed = velocity.length(), g = p.gravityAccel();
        Vec3 axis = body.axis();
        Vec3 heading = speed > 1e-5 ? velocity.scale(1.0 / speed) : axis;
        double horiz = Math.hypot(heading.x, heading.z);
        double pathPitch = Math.toDegrees(Math.atan2(-heading.y, horiz));
        double incidence = pathPitch - body.pitch();
        double incidenceStall = Mth.clamp((Math.abs(incidence) - 24.0)/42.0, 0.0, 1.0);
        double slowStall = Mth.clamp((1.5*p.minGlideSpeed()-speed) / Math.max(0.04,p.minGlideSpeed()*0.9), 0.0, 1.0)
                * Mth.clamp((-body.pitch()-14.0)/34.0, 0.0, 1.0);
        double stall = Math.max(incidenceStall,slowStall);
        double ratio = speed / Math.max(0.01, p.cruiseSpeed());
        double norm = Mth.clamp(speed / p.sprintSpeed(),0.0,1.4);
        double bank = Math.toRadians(body.bank());
        double headingError = Math.acos(Mth.clamp(heading.dot(axis),-1.0,1.0));
        // Recover heading quickly at walking speeds; at high speed both the body and
        // the velocity need room to turn. Stored dive energy improves pull-up authority only.
        double grip = p.turnDegreesPerTick() * (2.0 / (0.72 + 1.70*norm*norm))
                * (1.0 - 0.42*stall)
                * (1.0 + (incidence>2.0 ? reserve*p.pullUpLift()*5.0 : 0.0));
        Vec3 steered = turnTowards(heading, axis, Math.toRadians(grip));

        // W supplies thrust continuously rather than merely raising a cruise floor.
        // Space leans the body into a powered climb. Wingbeat phase modulates the thrust.
        double wanted = fast ? p.sprintSpeed() : p.cruiseSpeed() * (in.forward() > 0.08 ? 1.0 : 0.84);
        double aid = drive ? Math.min(Math.max(0.0,wanted-speed),
                p.poweredAcceleration() * (fast ? 1.65 : 1.0) * (0.80 + 0.35*pulse)) : 0.0;
        double before = speed + aid;
        Vec3 powered = steered.scale(speed).add(axis.scale(aid));
        if (powered.lengthSqr() > 1e-10) steered = powered.normalize();

        double q = Mth.clamp(ratio*ratio,0.0,1.5);
        double wingSupport = g*q*Mth.clamp(0.92 + incidence*0.019, 0.20, 1.4)
                *(1.0-0.74*stall);
        // Project the wing's banked up-vector across the actual flight path. A fast
        // level wing supports weight; a bank trades some lift for curvature.
        Vec3 bodyRight = new Vec3(-Math.cos(Math.toRadians(body.yaw())),0,-Math.sin(Math.toRadians(body.yaw())));
        Vec3 up = axis.cross(bodyRight).scale(-1).normalize(); // local +Y when yaw/pitch are zero
        Vec3 wingUp = up.scale(Math.cos(bank)).add(bodyRight.scale(-Math.sin(bank)));
        Vec3 sideLift = wingUp.subtract(steered.scale(wingUp.dot(steered)));
        Vec3 redirected = steered.scale(before).add(sideLift.scale(wingSupport));
        if (redirected.lengthSqr()>1e-12) redirected=redirected.normalize().scale(before);
        Vec3 falling=redirected.add(0,-g,0);
        double magnitude=falling.length();
        if (magnitude<1e-8) return Vec3.ZERO;
        Vec3 dir=falling.scale(1.0/magnitude);
        // Preserve vertical flight-path inertia in a pull-up. The shoulders can pitch
        // first; a fast gliding body must spend height before the trajectory curves up.
        // Do not slow mouse/torso tracking, yaw response, gravity or precision hover.
        if (speed > p.minGlideSpeed() && body.pitch() < pathPitch - 0.5) {
            double nextPath = Math.toDegrees(Math.atan2(-dir.y, Math.hypot(dir.x,dir.z)));
            double pullRate = (drive ? 7.6 : 4.8) / (0.83 + 0.75*norm*norm);
            pullRate *= (1.0 + 0.17*reserve) * (1.0 - 0.36*stall);
            double limited = Math.max(nextPath, pathPitch - pullRate);
            if (limited > nextPath + 1e-5) {
                double course = Math.atan2(-dir.x, dir.z);
                double slope = Math.toRadians(limited), flat = Math.cos(slope);
                dir = new Vec3(-Math.sin(course)*flat,-Math.sin(slope),Math.cos(course)*flat);
            }
        }
        double gy=g*dir.y;
        double budget=Math.sqrt(before*before+gy*gy)-gy;
        double spreadBrake = Math.max(0,-in.forward())*0.085;
        double drag=p.passiveDrag()+Math.min(1.0,headingError/0.95)*p.turnDrag()*0.62
                +q*0.002+0.035*stall+spreadBrake;
        return dir.scale(Math.min(p.maxDiveSpeed(), Math.min(magnitude,budget)*(1.0-drag)));
    }

    /** Bounded shortest-arc step. Exact 180-degree reversals choose a deterministic
     * horizontal turn rather than normalizing a zero vector or flipping the velocity. */
    private static Vec3 turnTowards(Vec3 from, Vec3 to, double limit) {
        double dot = Mth.clamp(from.dot(to), -1.0, 1.0);
        if (dot >= Math.cos(limit)) return to;
        Vec3 tangent = to.subtract(from.scale(dot));
        if (tangent.lengthSqr() < 1e-10) {
            tangent = new Vec3(from.z, 0.0, -from.x);
            if (tangent.lengthSqr() < 1e-10) tangent = new Vec3(1.0, 0.0, 0.0);
        }
        return from.scale(Math.cos(limit)).add(tangent.normalize().scale(Math.sin(limit))).normalize();
    }

    /**
     * Preserves parallel sliding momentum when brushing past a wall/ceiling instead of
     * stopping dead or storing ghost velocity into the block.
     */
    public static Vec3 clampBlockedVelocity(Vec3 planned, Vec3 actualMoved, FlightProfile p) {
        double eps = 1.0e-4;
        boolean hitX = Math.abs(planned.x - actualMoved.x) > eps;
        boolean hitY = Math.abs(planned.y - actualMoved.y) > eps;
        boolean hitZ = Math.abs(planned.z - actualMoved.z) > eps;
        double x = hitX ? 0.0 : planned.x * (hitZ ? p.wallSlideFactor() : 1.0);
        double y = hitY ? 0.0 : planned.y;
        double z = hitZ ? 0.0 : planned.z * (hitX ? p.wallSlideFactor() : 1.0);
        return new Vec3(x, y, z);
    }

    private static Vec3 stepHover(Vec3 vel, Vec3 flatForward, Vec3 right, FlightInput in, FlightProfile p, float entryBlend) {
        Vec3 intent = flatForward.scale(in.forward()).add(right.scale(in.strafe()));
        if (intent.lengthSqr()>1.0) intent=intent.normalize();
        Vec3 desiredHoriz=intent.scale(p.precisionSpeed());
        double descent=Mth.clamp((in.pitchDeg()-28.0)/45.0,0.0,1.0)*Math.max(0f,in.forward());
        double lift = in.jumpHeld() ? 0.75 : -descent*0.65;
        // Cushion hover entry: start with gentle damping and tighten as hoverBlend settles.
        float cushion = Mth.clamp(entryBlend, 0f, 1f);
        boolean neutral = intent.lengthSqr()<0.001 && !in.jumpHeld();
        double response = neutral ? 0.10 + 0.35 * cushion : 0.08 + 0.24 * cushion;
        // Residual momentum bleeds off smoothly during the cushion instead of snapping to zero.
        return vel.lerp(new Vec3(desiredHoriz.x,lift*p.precisionSpeed(),desiredHoriz.z), response);
    }

    private static FlightSnapshot buildSnapshot(
            FlightState state, Vec3 vel, FlightInput in, FlightSnapshot prev,
            FlightMode mode, FlightProfile p,
            float flapPhase, float spread, float sweepBack, float brakeBlend, float hoverBlend,
            float flapPulse, float diveEnergy,
            int burstLeft, int flapCd, int burstCd, int updraftCd, int ticks, Attitude body
    ) {
        float speed = (float) vel.length();
        return new FlightSnapshot(
                state, speed, (float) vel.y, body.pitch(), body.yaw(), state.isAirborne() ? body.bank() : 0f,
                flapPhase, spread, sweepBack, brakeBlend, hoverBlend, flapPulse, diveEnergy,
                burstLeft, flapCd, burstCd, updraftCd, ticks
        );
    }

    private static Vec3 lookVec(float pitchDeg, float yawDeg) {
        return Vec3.directionFromRotation(pitchDeg, yawDeg);
    }

    private static Vec3 flatForward(float yawDeg) {
        return Vec3.directionFromRotation(0f, yawDeg);
    }

    private static float flapPhaseStep(float prev, float speed, float pulse) {
        float next = prev + speed + pulse * 0.06f;
        return next >= 1f ? next - 1f : next;
    }

    private static float ease(float value, float target, float rate) {
        return value + (target - value) * rate;
    }
}
