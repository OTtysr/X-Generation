package dev.xgeneration.magneto;

/** No Minecraft client needed; verifies the raw weight contract used by the server-side grip. */
public final class MagnetoTargetMassChecks {
    public static void main(String... args) {
        int checks = 0;
        for (int skeleton = -1; skeleton <= 8; skeleton++) {
            for (int armor = -1; armor <= 5; armor++) {
                int clippedArmor = Math.max(0, Math.min(4, armor));
                check(MagnetoTargetMass.combine(skeleton, false, armor) == Math.max(0, Math.min(7, skeleton)) + clippedArmor);
                check(MagnetoTargetMass.combine(skeleton, true, armor) == 7 + clippedArmor);
                checks += 2;
            }
        }
        System.out.println("OK " + checks + " magnetic body/equipment weight combinations");
    }
    private static void check(boolean ok) { if (!ok) throw new AssertionError("magnetic weight mismatch"); }
}
