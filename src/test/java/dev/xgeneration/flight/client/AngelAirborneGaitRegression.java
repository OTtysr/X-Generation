package dev.xgeneration.flight.client;

import dev.xgeneration.flight.FlightState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.WalkAnimationState;

/** Runnable against the real, Forge-mapped 1.20.1 WalkAnimationState, no mock or client launch. */
public final class AngelAirborneGaitRegression {
    private static final ResourceLocation ANGEL = new ResourceLocation("xgeneration", "angel");

    public static void main(String[] args) {
        for (String name : new String[]{"angel", "archangel"}) {
            ResourceLocation profile = new ResourceLocation("xgeneration", name);
            for (FlightState state : FlightState.values()) if (state.isAirborne()) {
                WalkAnimationState gait = sprint();
                float start = gait.position();
                AngelAirborneGait.settle(gait, profile, state);
                for (float t : new float[]{0f, 0.25f, 0.5f, 0.75f, 1f}) {
                    check(gait.speed(t) == 0f && gait.position(t) == start, "airborne blend");
                }
                AngelAirborneGait.settle(gait, profile, FlightState.GROUND);
                gait.update(0.8f, 0.4f);
                check(gait.speed() > 0.3f && gait.position() > start, "landing resumes vanilla gait");
            }
        }
        for (ResourceLocation other : new ResourceLocation[]{
                new ResourceLocation("xgeneration", "future_wings"), new ResourceLocation("other", "angel")})
            unchanged(other, FlightState.GLIDE);
        unchanged(ANGEL, FlightState.GROUND);
        System.out.println("PASS Angel airborne gait: 2 profiles x 6 flight states x 5 render samples; landing, ground and unrelated profiles");
    }

    private static void unchanged(ResourceLocation id, FlightState state) {
        WalkAnimationState gait=sprint();
        float before=gait.speed(0f), after=gait.speed(1f), pos=gait.position();
        AngelAirborneGait.settle(gait, id, state);
        check(before==gait.speed(0f) && after==gait.speed(1f) && pos==gait.position(), "untouched gait");
    }

    private static WalkAnimationState sprint() {
        WalkAnimationState gait = new WalkAnimationState();
        gait.update(0.7f, 1f);
        gait.update(1f, 1f);
        check(gait.speed(0f) != gait.speed(1f), "distinct incoming sprint frames");
        return gait;
    }
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
}
