package dev.xgeneration.magneto;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** Positional, server-confirmed cues for real blocks. Never tied to scroll or interpolation frames. */
public final class MagnetoBlockFeedback {
    private MagnetoBlockFeedback() {}
    private record Mark(long tick, Vec3 at) {}
    private static final Map<ServerLevel, ArrayDeque<Mark>> contacts = new WeakHashMap<>();

    // A 7x7 mixed-material sheet gets at most TWO distinct break sounds near the impact.
    // Never retain World/BlockEntity/player data in the per-level recent-event window.
    private record Crack(long tick, Vec3 at, SoundEvent voice) {}
    private static final Map<ServerLevel, ArrayDeque<Crack>> cracks = new WeakHashMap<>();

    public static void shatter(ServerLevel level, Vec3 at, BlockState material, int groupSize) {
        if (groupSize < 1 || material == null || material.isAir() || at == null) return;
        BlockPos pos = BlockPos.containing(at);
        if (!level.hasChunkAt(pos)) return;
        var nativeSound = material.getSoundType(level, pos, null);
        SoundEvent voice = nativeSound.getBreakSound();
        long now = level.getGameTime();
        var recent = cracks.computeIfAbsent(level, ignored -> new ArrayDeque<>());
        while (!recent.isEmpty() && now - recent.peekFirst().tick() >= 7) recent.removeFirst();
        int near = 0;
        for (var prev : recent) {
            if (prev.at().distanceToSqr(at) > 144) continue;
            if (prev.voice() == voice || ++near >= 2) return;
        }
        if (recent.size() >= 48) return;
        recent.addLast(new Crack(now, at, voice));
        float weight = weight(groupSize), gain = (near == 0 ? .62f : .36f) + .15f*weight;
        play(level, at, voice, gain * Mth.clamp(nativeSound.getVolume(), .32f, 1.18f),
                Mth.clamp(nativeSound.getPitch() * (1.02f - .22f*weight), .52f, 1.64f));
    }

    public static void grab(ServerPlayer p, int count) {
        if (count < 1) return;
        float mass = weight(count);
        Vec3 at = p.getEyePosition().add(p.getLookAngle().scale(1.2));
        play(p.serverLevel(), at, SoundEvents.CHAIN_HIT, .29f + .12f * mass, 1.28f - .24f * mass);
        play(p.serverLevel(), at, SoundEvents.AMETHYST_BLOCK_CHIME, .16f + .06f * mass, .84f - .15f * mass);
    }

    /** Once for the volley, not once per block. */
    public static void release(ServerPlayer p, int count) {
        if (count < 1) return;
        float mass = weight(count);
        Vec3 at = p.getEyePosition().add(p.getLookAngle().scale(1.2));
        MagnetoImpactAudio.launch(p.serverLevel(), at, mass);
    }

    /** A sheet of adjacent contacts gets one local material sound, not a boom for each piece. */
    public static void contact(ServerLevel level, Vec3 at, BlockState state, int count) {
        if (count < 1 || at == null || state == null) return;
        long now = level.getGameTime();
        ArrayDeque<Mark> recent = contacts.computeIfAbsent(level, ignored -> new ArrayDeque<>());
        while (!recent.isEmpty() && now - recent.peekFirst().tick >= 6) recent.removeFirst();
        for (Mark m : recent) if (m.at.distanceToSqr(at) < 64) return;
        if (recent.size() >= 64) return;
        recent.addLast(new Mark(now, at));
        BlockPos pos = BlockPos.containing(at);
        if (!level.hasChunkAt(pos)) return;
        var sound = state.getSoundType(level, pos, null);
        float mass = weight(count);
        play(level, at, sound.getHitSound(), (.49f + .24f * mass) * Mth.clamp(sound.getVolume(), .3f, 1.2f),
                Mth.clamp(sound.getPitch() * (1.01f - .21f * mass), .55f, 1.55f));
    }

    static void slam(ServerPlayer owner,java.util.UUID id,Vec3 at,BlockState state,int charge){
        var level=owner.serverLevel();
        float power=charge/40f;
        contact(level,at,state,1+charge);
        play(level,at,SoundEvents.PLAYER_ATTACK_STRONG,.55f+power,1.3f-.65f*power);
        level.sendParticles(new net.minecraft.core.particles.BlockParticleOption(ParticleTypes.BLOCK,state),
            at.x,at.y,at.z,8+charge,.18,.18,.18,.1+.32*power);
        if(charge>=16)level.sendParticles(ParticleTypes.CRIT,at.x,at.y,at.z,charge/2,.28,.3,.28,.3);
        if(charge==40){
            play(level,at,SoundEvents.GENERIC_EXPLODE,1.1f,.72f);
            level.sendParticles(ParticleTypes.EXPLOSION,at.x,at.y,at.z,1,0,0,0,0);
        }
        MagnetoBlockControlSync.slam(owner,id,Math.round(charge*Math.max(0,1-(float)owner.position().distanceTo(at)/56)));
    }
    private static float weight(int n) { return Mth.sqrt(Mth.clamp((n - 1) / 48.0f, 0f, 1f)); }
    private static void play(ServerLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch);
    }
}
