package dev.xgeneration.flight.client;

import dev.xgeneration.flight.FlightInput;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * One tick of remappable pilot intent. Stick axes remain analog. Keyboard flight axes use the
 * rebound movement keys before vanilla reduces walking input to crouch speed; the flight solver
 * (not the vanilla sneak multiplier) supplies the actual precision-hover speed.
 */
final class FlightControlInputs {
    private static final int HOLD_TO_DEPLOY_TICKS = 5;
    private boolean previousJump;
    private int heldTicks;
    private boolean carryGroundSprint;

    void reset() {
        previousJump = carryGroundSprint = false;
        heldTicks = 0;
    }

    // A held key is ongoing intent, not a fresh launch edge when two owned profiles switch.
    void ignoreHeldJumpEdge(Minecraft mc, LocalPlayer p) {
        previousJump = mc.options.keyJump.isDown() || p.input != null && p.input.jumping;
    }

    FlightInput read(Minecraft mc, LocalPlayer p, boolean active, boolean burst) {
        if (mc.screen != null || !mc.isWindowActive()) {
            reset();
            return new FlightInput(false,false,false,false,0,0,false,false,p.getYRot(),p.getXRot());
        }
        var keys = mc.options;
        var input = p.input;
        boolean jump = keys.keyJump.isDown() || input != null && input.jumping;
        boolean press = jump && !previousJump;
        previousJump = jump;
        heldTicks = jump ? Math.min(heldTicks + 1, HOLD_TO_DEPLOY_TICKS) : 0;
        // A brief ordinary jump is still vanilla; a fresh midair press or a single held jump deploys.
        boolean drive = jump && (active || press || heldTicks >= HOLD_TO_DEPLOY_TICKS);
        boolean brake = keys.keyShift.isDown() || input != null && input.shiftKeyDown;
        float fwd = axis(input == null ? 0 : input.forwardImpulse, keys.keyUp.isDown(), keys.keyDown.isDown());
        // Minecraft's leftImpulse is positive towards the left. FlightInput.strafe is positive right.
        float right = axis(input == null ? 0 : -input.leftImpulse, keys.keyRight.isDown(), keys.keyLeft.isDown());
        boolean sprintKey = keys.keySprint.isDown(); // ToggleKeyMapping honors Minecraft's accessibility mode.
        if (!active) carryGroundSprint = p.isSprinting() && !sprintKey;
        if (fwd <= .05f || brake || sprintKey) carryGroundSprint = false;
        boolean fast = fwd > .05f && !brake && (sprintKey || carryGroundSprint);
        return new FlightInput(press, drive, brake, burst, fwd, right, brake, fast, p.getYRot(), p.getXRot());
    }

    static float axis(float analog, boolean positive, boolean negative) {
        if (positive || negative) return (positive ? 1 : 0) - (negative ? 1 : 0);
        return Float.isFinite(analog) ? Mth.clamp(analog, -1f, 1f) : 0f;
    }
}
