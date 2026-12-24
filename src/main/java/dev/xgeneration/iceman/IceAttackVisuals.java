package dev.xgeneration.iceman;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

/** Server entry points for Photon visuals. No renderer or Photon client classes are resolved here. */
final class IceAttackVisuals {
    private IceAttackVisuals() {}

    static void skillCue(net.minecraft.server.level.ServerPlayer p, int cue) {
        ServerLevel level=p.serverLevel();
        var sound=switch(cue) {
            case 0 -> net.minecraft.sounds.SoundEvents.SNOW_STEP;
            case 1 -> net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME;
            case 2, 4 -> net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP;
            case 3 -> net.minecraft.sounds.SoundEvents.GLASS_BREAK;
            default -> net.minecraft.sounds.SoundEvents.SNOW_BREAK;
        };
        float volume=switch(cue){case 1 -> .70f;case 2 -> .50f;case 4 -> .34f;default -> .40f;};
        float pitch=switch(cue){case 0 -> 1.22f; case 1 -> .91f;case 2 -> 1.31f;case 3 -> 1.54f;default -> 1.13f;};
        level.playSound(null,p.blockPosition(),sound,net.minecraft.sounds.SoundSource.PLAYERS,volume,pitch);
        if(cue==4) return; // Spray already has a long-lived native emitter.
        Vec3 at=p.position().add(0,(cue==1||cue==3) ? p.getBbHeight()*.54 : .03,0);
        IceStatus.sendFX(level,12,at,at,Iceman.iceForm(p),p.getId(),cue);
    }

    static void spray(ServerLevel level, Vec3 from, Vec3 to, boolean advanced, int caster, float focus) {
        if (from.distanceToSqr(to) >= .0025) IceStatus.sendFX(level, 0, from, to, advanced, caster, focus);
    }

    static void impact(ServerLevel level, Vec3 at, boolean advanced) {
        IceStatus.sendFX(level, 2, at, at, advanced, 0, .4f);
    }

    static void freeze(ServerLevel level, Vec3 at) {
        IceStatus.sendFX(level, 4, at, at, true, 0, 1f);
    }

    static void groundPunch(ServerLevel level, Vec3 center, boolean advanced, int caster, float scale, Vec3 end) {
        IceStatus.sendFX(level, 6, center, end, advanced, caster, scale);
    }

    static void surgeImpact(ServerLevel level, Vec3 actualContact, int caster, float scale) {
        IceStatus.sendFX(level, 20, actualContact, actualContact, true, caster, scale);
    }

    static void wallPieceShatter(ServerLevel level, Vec3 center, Vec3 along, float scale, int caster) {
        IceStatus.sendFX(level,10,center,center.add(along),true,caster,scale);
        level.playSound(null,net.minecraft.core.BlockPos.containing(center),
                net.minecraft.sounds.SoundEvents.GLASS_BREAK,net.minecraft.sounds.SoundSource.BLOCKS,.80f,.85f);
    }

    static void wallPieceChip(ServerLevel level, Vec3 center, Vec3 along, float scale, int caster) {
        IceStatus.sendFX(level,11,center,center.add(along),true,caster,scale);
        level.playSound(null,net.minecraft.core.BlockPos.containing(center),
                net.minecraft.sounds.SoundEvents.GLASS_HIT,net.minecraft.sounds.SoundSource.BLOCKS,.45f,1.1f);
    }

    static void shieldCrack(ServerLevel level, Vec3 center, Vec3 normal, float radius, int stage) {
        IceStatus.sendFX(level,18,center,center.add(normal),true,0,radius);
        level.playSound(null,net.minecraft.core.BlockPos.containing(center),
                net.minecraft.sounds.SoundEvents.GLASS_HIT,net.minecraft.sounds.SoundSource.BLOCKS,
                .38f+.08f*stage,1.34f-.12f*stage);
    }

    static void shieldShatter(ServerLevel level, Vec3 center, Vec3 normal, float radius, int caster) {
        IceStatus.sendFX(level,9,center,center.add(normal),true,caster,radius);
        level.playSound(null,net.minecraft.core.BlockPos.containing(center),
                net.minecraft.sounds.SoundEvents.GLASS_BREAK,net.minecraft.sounds.SoundSource.BLOCKS,1.0f,.79f);
    }

    static void shieldFlash(ServerLevel level, Vec3 center, Vec3 normal, float radius, int caster) {
        IceStatus.sendFX(level,8,center,center.add(normal),true,caster,radius);
        level.playSound(null,net.minecraft.core.BlockPos.containing(center),
                net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,net.minecraft.sounds.SoundSource.BLOCKS,.52f,1.28f);
    }

    static void arcHands(ServerLevel level, Vec3 handsCenter, Vec3 towardCenter, int caster) {
        IceStatus.sendFX(level, 7, handsCenter, towardCenter, true, caster, .4f);
    }

    static void wallCrest(ServerLevel level, Vec3 center, Vec3 tangent, boolean advanced, int caster) {
        IceStatus.sendFX(level, 5, center, center.add(tangent), advanced, caster, .4f);
    }

    static void wall(ServerLevel level, Vec3 center, Vec3 tangent, boolean advanced, int caster) {
        IceStatus.sendFX(level, 3, center, center.add(tangent), advanced, caster, .4f);
    }
}
