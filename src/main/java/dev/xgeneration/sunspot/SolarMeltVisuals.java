package dev.xgeneration.sunspot;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Brief impact-local thermal breakup cue for a genuinely consumed projectile. */
final class SolarMeltVisuals {
    private SolarMeltVisuals() {}

    static void emit(ServerLevel level, Vec3 impact) {
        if (!Double.isFinite(impact.x) || !Double.isFinite(impact.y) || !Double.isFinite(impact.z)) return;
        // A small hot core breaks into a handful of orange embers and drifting ash.
        // They originate at the actual point of disappearance, not at the player's body.
        level.sendParticles(ParticleTypes.SMALL_FLAME, impact.x, impact.y, impact.z,
                7, 0.075, 0.075, 0.075, 0.055);
        level.sendParticles(ParticleTypes.SMOKE, impact.x, impact.y, impact.z,
                4, 0.065, 0.040, 0.065, 0.025);
        level.sendParticles(ParticleTypes.ASH, impact.x, impact.y, impact.z,
                5, 0.100, 0.085, 0.100, 0.025);
        // Reuse the vanilla extinguish cue: short, restrained, and positioned at the melt.
        level.playSound(null, impact.x, impact.y, impact.z, SoundEvents.FIRE_EXTINGUISH,
                SoundSource.PLAYERS, 0.30f, 1.12f);
    }
}
