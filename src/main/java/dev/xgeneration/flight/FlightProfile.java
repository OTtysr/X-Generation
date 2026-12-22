package dev.xgeneration.flight;

import dev.xgeneration.XGeneration;
import net.minecraft.resources.ResourceLocation;

/**
 * Data-driven flight profile describing aerodynamics, action impulses, banking, and capability flags.
 * Any flying character (Angel, Archangel, or future winged/gliding heroes) plugs in via a profile.
 */
public record FlightProfile(
        ResourceLocation id,
        // Aerodynamics
        double cruiseSpeed,
        double maxDiveSpeed,
        double minGlideSpeed,
        double stallThreshold,
        double gravityAccel,
        double diveAccel,
        double pullUpLift,
        double turnDrag,
        double brakeDecel,
        double hoverLift,
        double hoverMaxSpeed,
        double hoverDrag,
        double wallSlideFactor,
        double landingBounceDamp,
        // Original game-feel tuning at the fixed 20 Hz movement tick.
        double turnDegreesPerTick,
        double passiveDrag,
        double cruiseAssist,
        // Flapping / Updraft / Burst
        double flapForward,
        double flapUp,
        int flapCooldownTicks,
        double updraftUp,
        double updraftForward,
        int updraftCooldownTicks,
        double burstSpeed,
        double burstUp,
        int burstDurationTicks,
        int burstCooldownTicks,
        // Capabilities
        boolean allowHover,
        boolean allowBrake,
        boolean allowBurst,
        boolean allowFlap,
        boolean allowUpdraft,
        boolean stallToHover,
        // Camera banking & FOV
        float maxBankDeg,
        float aerobaticBankDeg,
        float maxFovBoost,
        float rollTimeConstant,
        float fovTimeConstant,
        // Optional resource hook (0 = pure cooldown mode)
        float staminaCostPerFlap
) {
    /** Gameplay units, not real aircraft calibration. Maintain existing data/constructor layout. */
    public double sprintSpeed() { return cruiseSpeed + (maxDiveSpeed - cruiseSpeed) * 0.66; }
    public double poweredAcceleration() { return cruiseAssist * 1.75; }
    public double bankLimitDeg() { return Math.min(58.0, 23.0 + 0.74 * aerobaticBankDeg); }
    public double precisionSpeed() { return hoverMaxSpeed * 0.70; }

    /** Preset for base Angel: agile, responsive turns, crisp air-brake to steady hover. */
    public static FlightProfile angel() {
        return builder(XGeneration.id("angel"))
                .cruiseSpeed(0.72)
                .maxDiveSpeed(1.65)
                .minGlideSpeed(0.32)
                .stallThreshold(0.24)
                .steering(8.0, 0.007, 0.022)
                .gravityAccel(0.036)
                .diveAccel(0.068)
                .pullUpLift(0.052)
                .turnDrag(0.016)
                .brakeDecel(0.20)
                .hoverLift(0.055)
                .hoverMaxSpeed(0.34)
                .hoverDrag(0.28)
                .wallSlideFactor(0.78)
                .landingBounceDamp(0.35)
                .flapForward(0.34)
                .flapUp(0.46)
                .flapCooldownTicks(11)
                .updraftUp(0.92)
                .updraftForward(0.26)
                .updraftCooldownTicks(20)
                .burstSpeed(1.32)
                .burstUp(0.14)
                .burstDurationTicks(7)
                .burstCooldownTicks(38)
                .maxBankDeg(15f)
                .aerobaticBankDeg(36f)
                .maxFovBoost(0.14f)
                .build();
    }

    /** Preset for Archangel: heavier metallic wings, faster dive top speed, stronger lunge burst. */
    public static FlightProfile archangel() {
        return builder(XGeneration.id("archangel"))
                .cruiseSpeed(0.84)
                .maxDiveSpeed(2.05)
                .minGlideSpeed(0.36)
                .stallThreshold(0.28)
                .steering(5.8, 0.006, 0.025)
                .gravityAccel(0.042)
                .diveAccel(0.082)
                .pullUpLift(0.056)
                .turnDrag(0.012)
                .brakeDecel(0.22)
                .hoverLift(0.058)
                .hoverMaxSpeed(0.38)
                .hoverDrag(0.26)
                .wallSlideFactor(0.82)
                .landingBounceDamp(0.40)
                .flapForward(0.40)
                .flapUp(0.50)
                .flapCooldownTicks(10)
                .updraftUp(1.02)
                .updraftForward(0.34)
                .updraftCooldownTicks(18)
                .burstSpeed(1.68)
                .burstUp(0.16)
                .burstDurationTicks(8)
                .burstCooldownTicks(32)
                .maxBankDeg(18f)
                .aerobaticBankDeg(42f)
                .maxFovBoost(0.15f)
                .build();
    }

    /**
     * Fork this exact tuning for another winged character. Only the identifier changes
     * unless a builder setter is used. This is a value operation: it neither registers a
     * power/provider nor opts the character into a particular body, wings, or camera rig.
     */
    public Builder derive(ResourceLocation newId) {
        return new Builder(java.util.Objects.requireNonNull(newId, "new flight profile id"), this);
    }

    public static Builder builder(ResourceLocation id) {
        return new Builder(id);
    }

    public static final class Builder {
        private final ResourceLocation id;
        private double cruiseSpeed = 0.72;
        private double maxDiveSpeed = 1.65;
        private double minGlideSpeed = 0.30;
        private double stallThreshold = 0.22;
        private double gravityAccel = 0.036;
        private double diveAccel = 0.068;
        private double pullUpLift = 0.050;
        private double turnDrag = 0.016;
        private double brakeDecel = 0.20;
        private double hoverLift = 0.055;
        private double hoverMaxSpeed = 0.34;
        private double hoverDrag = 0.28;
        private double wallSlideFactor = 0.78;
        private double landingBounceDamp = 0.35;
        private double turnDegreesPerTick = 7.0;
        private double passiveDrag = 0.007;
        private double cruiseAssist = 0.022;
        private double flapForward = 0.34;
        private double flapUp = 0.46;
        private int flapCooldownTicks = 11;
        private double updraftUp = 0.90;
        private double updraftForward = 0.24;
        private int updraftCooldownTicks = 20;
        private double burstSpeed = 1.30;
        private double burstUp = 0.14;
        private int burstDurationTicks = 7;
        private int burstCooldownTicks = 40;
        private boolean allowHover = true;
        private boolean allowBrake = true;
        private boolean allowBurst = true;
        private boolean allowFlap = true;
        private boolean allowUpdraft = true;
        private boolean stallToHover = true;
        private float maxBankDeg = 15f;
        private float aerobaticBankDeg = 36f;
        private float maxFovBoost = 0.085f;
        private float rollTimeConstant = 0.11f;
        private float fovTimeConstant = 0.14f;
        private float staminaCostPerFlap = 0f;

        private Builder(ResourceLocation id) {
            this.id = id;
        }

        private Builder(ResourceLocation id, FlightProfile source) {
            this(id);
            cruiseSpeed = source.cruiseSpeed();
            maxDiveSpeed = source.maxDiveSpeed();
            minGlideSpeed = source.minGlideSpeed();
            stallThreshold = source.stallThreshold();
            gravityAccel = source.gravityAccel();
            diveAccel = source.diveAccel();
            pullUpLift = source.pullUpLift();
            turnDrag = source.turnDrag();
            brakeDecel = source.brakeDecel();
            hoverLift = source.hoverLift();
            hoverMaxSpeed = source.hoverMaxSpeed();
            hoverDrag = source.hoverDrag();
            wallSlideFactor = source.wallSlideFactor();
            landingBounceDamp = source.landingBounceDamp();
            turnDegreesPerTick = source.turnDegreesPerTick();
            passiveDrag = source.passiveDrag();
            cruiseAssist = source.cruiseAssist();
            flapForward = source.flapForward();
            flapUp = source.flapUp();
            flapCooldownTicks = source.flapCooldownTicks();
            updraftUp = source.updraftUp();
            updraftForward = source.updraftForward();
            updraftCooldownTicks = source.updraftCooldownTicks();
            burstSpeed = source.burstSpeed();
            burstUp = source.burstUp();
            burstDurationTicks = source.burstDurationTicks();
            burstCooldownTicks = source.burstCooldownTicks();
            allowHover = source.allowHover();
            allowBrake = source.allowBrake();
            allowBurst = source.allowBurst();
            allowFlap = source.allowFlap();
            allowUpdraft = source.allowUpdraft();
            stallToHover = source.stallToHover();
            maxBankDeg = source.maxBankDeg();
            aerobaticBankDeg = source.aerobaticBankDeg();
            maxFovBoost = source.maxFovBoost();
            rollTimeConstant = source.rollTimeConstant();
            fovTimeConstant = source.fovTimeConstant();
            staminaCostPerFlap = source.staminaCostPerFlap();
        }

        public Builder cruiseSpeed(double v) { this.cruiseSpeed = v; return this; }
        public Builder maxDiveSpeed(double v) { this.maxDiveSpeed = v; return this; }
        public Builder minGlideSpeed(double v) { this.minGlideSpeed = v; return this; }
        public Builder stallThreshold(double v) { this.stallThreshold = v; return this; }
        public Builder gravityAccel(double v) { this.gravityAccel = v; return this; }
        public Builder diveAccel(double v) { this.diveAccel = v; return this; }
        public Builder pullUpLift(double v) { this.pullUpLift = v; return this; }
        public Builder turnDrag(double v) { this.turnDrag = v; return this; }
        public Builder brakeDecel(double v) { this.brakeDecel = v; return this; }
        public Builder hoverLift(double v) { this.hoverLift = v; return this; }
        public Builder hoverMaxSpeed(double v) { this.hoverMaxSpeed = v; return this; }
        public Builder hoverDrag(double v) { this.hoverDrag = v; return this; }
        public Builder wallSlideFactor(double v) { this.wallSlideFactor = v; return this; }
        public Builder landingBounceDamp(double v) { this.landingBounceDamp = v; return this; }
        public Builder steering(double degreesPerTick, double drag, double poweredAssist) {
            if (!(degreesPerTick > 0.0 && degreesPerTick <= 45.0 && drag >= 0.0 && drag < 1.0
                    && poweredAssist >= 0.0 && poweredAssist <= 1.0))
                throw new IllegalArgumentException("steering tuning is out of range");
            turnDegreesPerTick = degreesPerTick;
            passiveDrag = drag;
            cruiseAssist = poweredAssist;
            return this;
        }
        public Builder flapForward(double v) { this.flapForward = v; return this; }
        public Builder flapUp(double v) { this.flapUp = v; return this; }
        public Builder flapCooldownTicks(int v) { this.flapCooldownTicks = v; return this; }
        public Builder updraftUp(double v) { this.updraftUp = v; return this; }
        public Builder updraftForward(double v) { this.updraftForward = v; return this; }
        public Builder updraftCooldownTicks(int v) { this.updraftCooldownTicks = v; return this; }
        public Builder burstSpeed(double v) { this.burstSpeed = v; return this; }
        public Builder burstUp(double v) { this.burstUp = v; return this; }
        public Builder burstDurationTicks(int v) { this.burstDurationTicks = v; return this; }
        public Builder burstCooldownTicks(int v) { this.burstCooldownTicks = v; return this; }
        public Builder allowHover(boolean v) { this.allowHover = v; return this; }
        public Builder allowBrake(boolean v) { this.allowBrake = v; return this; }
        public Builder allowBurst(boolean v) { this.allowBurst = v; return this; }
        public Builder allowFlap(boolean v) { this.allowFlap = v; return this; }
        public Builder allowUpdraft(boolean v) { this.allowUpdraft = v; return this; }
        public Builder stallToHover(boolean v) { this.stallToHover = v; return this; }
        public Builder maxBankDeg(float v) { this.maxBankDeg = v; return this; }
        public Builder aerobaticBankDeg(float v) { this.aerobaticBankDeg = v; return this; }
        public Builder maxFovBoost(float v) { this.maxFovBoost = v; return this; }
        public Builder rollTimeConstant(float v) { this.rollTimeConstant = v; return this; }
        public Builder fovTimeConstant(float v) { this.fovTimeConstant = v; return this; }
        public Builder staminaCostPerFlap(float v) { this.staminaCostPerFlap = v; return this; }

        public FlightProfile build() {
            return new FlightProfile(
                    id,
                    cruiseSpeed, maxDiveSpeed, minGlideSpeed, stallThreshold,
                    gravityAccel, diveAccel, pullUpLift, turnDrag,
                    brakeDecel, hoverLift, hoverMaxSpeed, hoverDrag,
                    wallSlideFactor, landingBounceDamp, turnDegreesPerTick, passiveDrag, cruiseAssist,
                    flapForward, flapUp, flapCooldownTicks,
                    updraftUp, updraftForward, updraftCooldownTicks,
                    burstSpeed, burstUp, burstDurationTicks, burstCooldownTicks,
                    allowHover, allowBrake, allowBurst, allowFlap, allowUpdraft, stallToHover,
                    maxBankDeg, aerobaticBankDeg, maxFovBoost, rollTimeConstant, fovTimeConstant,
                    staminaCostPerFlap
            );
        }
    }
}
