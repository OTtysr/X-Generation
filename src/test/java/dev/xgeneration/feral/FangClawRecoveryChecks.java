package dev.xgeneration.feral;

/** Pure HUD visibility check. Does not simulate server hit acceptance or packet delivery. */
public final class FangClawRecoveryChecks {
    private static int assertions;

    private static void expect(boolean hidden, boolean claws, boolean waitingForFifth, float charge, String label) {
        boolean actual = FangClawRecovery.shouldHide(claws, waitingForFifth, charge);
        if (actual != hidden) throw new AssertionError(label + ": charge=" + charge + ", actual hidden=" + actual);
        assertions++;
    }

    public static void main(String[] args) {
        for (float charge : new float[]{0f, 0.2f, 0.5f, 0.99f, 1f}) {
            expect(true, true, false, charge, "four-hit burst available");
            expect(charge >= 1f, true, true, charge, "fourth hit confirmed; waiting for fifth");
            expect(false, false, false, charge, "non-claw HUD remains vanilla");
            expect(false, false, true, charge, "leaving claws with stale confirmation remains vanilla");
        }
        expect(true, true, true, 1f, "hide immediately on full recharge without waiting for sync");
        expect(true, true, false, 0.05f, "new burst after reset hides again");
        System.out.println("PASS: " + assertions + " Fang claw HUD visibility assertions");
    }
}
