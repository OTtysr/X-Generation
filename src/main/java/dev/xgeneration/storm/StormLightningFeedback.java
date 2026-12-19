package dev.xgeneration.storm;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Short, spatial transients; the held electric hum stays in StormLightningLoop. */
final class StormLightningFeedback {
    private StormLightningFeedback() {}

    static void start(ServerPlayer caster) {
        play(caster.serverLevel(),caster.getEyePosition(),SoundEvents.RESPAWN_ANCHOR_CHARGE,.29f,1.62f);
    }

    static void hit(ServerLevel level,Vec3 point,boolean sparking) {
        play(level,point,SoundEvents.TRIDENT_HIT,sparking?.62f:.50f,sparking?1.25f:1.42f);
    }

    static void contact(ServerLevel level,BlockHitResult surface) {
        Vec3 point=surface.getLocation().add(Vec3.atLowerCornerOf(surface.getDirection().getNormal()).scale(.08));
        play(level,point,SoundEvents.AMETHYST_BLOCK_HIT,.42f,1.63f);
        level.sendParticles(ParticleTypes.ELECTRIC_SPARK,point.x,point.y,point.z,4,.09,.09,.09,.035);
    }

    static void aim(ServerPlayer caster) {
        play(caster.serverLevel(),caster.getEyePosition(),SoundEvents.BEACON_POWER_SELECT,.19f,1.46f);
    }

    static void commit(ServerPlayer caster,Vec3 point) {
        play(caster.serverLevel(),caster.getEyePosition(),SoundEvents.TRIDENT_RIPTIDE_1,.30f,1.43f);
        play(caster.serverLevel(),point,SoundEvents.RESPAWN_ANCHOR_CHARGE,.32f,1.82f);
    }

    static void land(ServerLevel level,Vec3 point,boolean sparking) {
        play(level,point,SoundEvents.LIGHTNING_BOLT_IMPACT,sparking?1.16f:.95f,sparking?.94f:1.12f);
        play(level,point,SoundEvents.TRIDENT_THUNDER,sparking?.69f:.50f,sparking?.98f:1.19f);
    }

    private static void play(ServerLevel level,Vec3 at,SoundEvent sound,float volume,float pitch) {
        level.playSound(null,at.x,at.y,at.z,sound,SoundSource.PLAYERS,volume,pitch);
    }
}
