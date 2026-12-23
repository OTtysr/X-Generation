package dev.xgeneration.angel;

import dev.xgeneration.angel.client.AngelHeldInput;
import java.lang.reflect.Method;
import java.util.Arrays;

/** Standalone request-edge tests for the new ground heavy bind. Does not touch a registry or world. */
public final class AngelHeavyInputCheck {
    static void check(boolean pass, String msg) { if (!pass) throw new AssertionError(msg); }
    public static void main(String[] args) {
        AngelHeldInput input = new AngelHeldInput();
        check(input.poll(10, false, true, false) == AngelCombat.Action.HEAVY_SLASH, "ground primary Use must request heavy");
        check(input.poll(11, false, true, false) == null, "held Use must not repeat heavy");
        input.confirm(AngelCombat.Cue.HEAVY_SLASH, 10, 10);
        check(input.poll(11, false, false, false) == null, "cooldown");
        check(input.poll(46, false, true, false) == AngelCombat.Action.HEAVY_SLASH, "fresh press after cooldown");
        input.confirm(AngelCombat.Cue.HEAVY_SLASH, 46, 46);
        input.reset();
        check(input.poll(47, false, true, true) == AngelCombat.Action.CHARGE_BEGIN, "airborne press still goes to charge");
        check(input.poll(51, false, false, true) == AngelCombat.Action.CHARGE_RELEASE, "release must stay airborne dash");
        check(input.poll(52, false, true, false) == null, "consumed press cannot trigger heavy after landing");
        input.reset();
        input.poll(60, false, true, false);
        check(input.suspend(false, true), "opening a screen cancels an unconfirmed heavy, not letting it fire later");
        input.reset();
        check(input.poll(70, true, false, false) == AngelCombat.Action.BUFFET, "light attack does not need Use");
        input.confirm(AngelCombat.Cue.BUFFET_GROUND, 70, 70);
        check(input.poll(82, true, false, false) == AngelCombat.Action.BUFFET, "light attack repeats while Attack is held");
        System.out.println("PASS ground heavy edge, held no-repeat, cooldown, menu cancel, airborne charge preserved, light repeated");
    }
}
