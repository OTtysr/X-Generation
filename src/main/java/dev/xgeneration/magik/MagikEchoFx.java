package dev.xgeneration.magik;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Server emits the two phases from the same immutable strike snapshot. */
final class MagikEchoFx {
    private MagikEchoFx() {}
    static void visual(ServerLevel level,Vec3 origin,Vec3 forward,int style,boolean release,boolean dark){
        boolean heavy=style!=1;
        MagikNet.vfx(level,release?MagikNet.VfxKind.ECHO_CUT:MagikNet.VfxKind.ECHO_RIFT,
                origin,forward,1f,dark,style);
        level.playSound(null,origin.x,origin.y+.92,origin.z,
                !release?SoundEvents.AMETHYST_BLOCK_CHIME:heavy?SoundEvents.TRIDENT_RIPTIDE_1:SoundEvents.PLAYER_ATTACK_SWEEP,
                SoundSource.PLAYERS,release?(heavy?.65f:.43f):(heavy?.46f:.36f),
                release?(heavy?.76f:1.30f):(dark?.71f:.89f));
    }
}
