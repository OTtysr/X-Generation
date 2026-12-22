package dev.xgeneration.flight.client;

import dev.xgeneration.flight.FlightState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.WalkAnimationState;

/** Honor the active body rig's gait ownership when the flight solver replaces vanilla travel. */
final class AngelAirborneGait {
    private AngelAirborneGait() {}

    static void settle(WalkAnimationState gait, ResourceLocation profile, FlightState state) {
        if (!state.isAirborne() || !FlightVisuals.forProfile(profile).body().stabilizeGait()) return;
        // setSpeed changes only the current sample; update copies it into the previous
        // sample too. Keeping the phase is intentional: vanilla owns it again on landing.
        gait.setSpeed(0f);
        gait.update(0f, 1f);
    }
}
