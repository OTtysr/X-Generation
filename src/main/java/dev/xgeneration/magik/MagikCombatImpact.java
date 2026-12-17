package dev.xgeneration.magik;

import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.phys.Vec3;

/** Small, client-side contact accent. It never creates light sources or a post-process. */
public final class MagikCombatImpact {
    private static final int PARTICLES_PER_TICK = 48;
    private static long budgetTick = Long.MIN_VALUE;
    private static int used;

    private MagikCombatImpact() {}

    public static void show(Vec3 at, Vec3 facing, boolean heavy, boolean dark, int variant) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        if (at.distanceToSqr(mc.gameRenderer.getMainCamera().getPosition()) > 32 * 32) return;

        long tick = mc.level.getGameTime();
        if (budgetTick != tick) {
            budgetTick = tick;
            used = 0;
        }
        ParticleStatus detail = mc.options.particles().get();
        int count = heavy ? 11 : variant == 2 ? 8 : 6;
        if (detail == ParticleStatus.MINIMAL) count = 2;
        else if (detail == ParticleStatus.DECREASED) count = (count + 1) / 2;
        count = Math.min(count, PARTICLES_PER_TICK - used);
        if (count <= 0) return;
        used += count;

        Vec3 forward = facing.normalize();
        if (forward.lengthSqr() < 0.001) forward = new Vec3(0, 0, 1);
        Vec3 upRef = Math.abs(forward.y) > 0.93 ? new Vec3(0, 0, 1) : new Vec3(0, 1, 0);
        Vec3 across = upRef.cross(forward).normalize();
        Vec3 up = forward.cross(across);

        double angle = heavy ? 0.35 : variant == 2 ? 1.08 : 0.68;
        if ((variant & 1) != 0) angle = -angle;
        Vec3 edge = across.scale(Math.cos(angle)).add(up.scale(Math.sin(angle)));
        Vec3 normal = up.scale(Math.cos(angle)).subtract(across.scale(Math.sin(angle)));
        Vec3 center = at.subtract(forward.scale(0.12));

        for (int i = 0; i < count; ++i) {
            // Alternate sides starting just outside the core, preserving symmetry at reduced detail.
            double u = (i % 2 == 0 ? 1 : -1) * (i / 2 + 0.8) / ((count + 1) / 2.0);
            double arc = 1 - u * u;
            Vec3 start = center.add(edge.scale((heavy ? 0.27 : 0.17) * u))
                .add(normal.scale(0.055 * arc));
            double streak = (heavy ? 0.15 : 0.11) * u;
            Vec3 velocity = edge.scale(streak).add(normal.scale(0.025 + 0.045 * arc))
                .add(forward.scale(0.04 + 0.012 * (i % 3)));

            boolean highlight = (i & 3) < 2;
            var spark = mc.particleEngine.createParticle(highlight ? ParticleTypes.END_ROD : ParticleTypes.CRIT,
                start.x, start.y, start.z, velocity.x, velocity.y, velocity.z);
            if (spark == null) continue;
            spark.setParticleSpeed(velocity.x, velocity.y, velocity.z);
            spark.setLifetime((heavy ? 7 : 5) + i % 3);
            spark.scale(heavy ? 0.64f : 0.49f);
            if (dark) {
                if (highlight) spark.setColor(1.0f, 0.64f, 0.86f);
                else spark.setColor(0.98f, 0.28f, 0.42f);
            } else if (heavy) {
                if (highlight) spark.setColor(1.0f, 0.90f, 0.55f);
                else spark.setColor(1.0f, 0.60f, 0.20f);
            } else {
                if (highlight) spark.setColor(0.56f, 0.89f, 1.0f);
                else spark.setColor(0.70f, 0.42f, 1.0f);
            }
        }
    }
}
