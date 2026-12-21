package dev.xgeneration.storm;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** A stationary, short-lived fog volume, with no weather, entity or block mutations. */
final class StormGroundFog {
    static final double COST=20.0;
    static final int COOLDOWN=280;
    private static final int UPDATE_TICKS=10;

    private final ServerLevel level;
    private final int owner;
    private final Vec3 center, anchor;
    private final long castId, expires;
    private final boolean elite;
    private long nextUpdate;
    private boolean deployed;

    private StormGroundFog(ServerPlayer player,Vec3 feet,long now) {
        level=player.serverLevel();
        owner=player.getId();
        // The volume and intake both share the immutable cast-time position, on ground or in air.
        center=feet;
        anchor=feet.add(0,1.05,0);
        castId=now;
        elite=StormProgression.isLevelTwo(player);
        expires=now+StormGroundFogNet.duration(elite);
        nextUpdate=now+UPDATE_TICKS;
    }

    /** Snapshot the caster's position; no supporting block is needed, even over the void. */
    static StormGroundFog atCaster(ServerPlayer player,long now) {
        if (!player.isAlive() || player.isRemoved() || player.isSpectator()) return null;
        ServerLevel level=player.serverLevel();
        Vec3 feet=player.position();
        if (!Double.isFinite(feet.x) || !Double.isFinite(feet.y) || !Double.isFinite(feet.z)
                || feet.y<level.getMinBuildHeight()-64.0) return null;
        BlockPos pos=BlockPos.containing(feet);
        if (!level.getWorldBorder().isWithinBounds(pos)
                || !level.getChunkSource().hasChunk(pos.getX()>>4,pos.getZ()>>4)) return null;
        // A caster can be higher than build height. Only reject actual submersion in a loaded block.
        if (!level.isOutsideBuildHeight(pos)) {
            var fluid=level.getFluidState(pos);
            if (!fluid.isEmpty() && feet.y<pos.getY()+fluid.getHeight(level,pos)) return null;
        }
        return new StormGroundFog(player,feet,now);
    }

    void begin() {
        send(StormGroundFogNet.duration(elite));
        StormWindFeedback.fog(level,anchor,false);
    }

    /** Reannounce the same center for observers who entered range after the cast. */
    boolean tick(long now) {
        if (now>=expires) {
            stop();
            return true;
        }
        if (!deployed && now>=castId+StormGroundFogNet.GATHER_TICKS) {
            deployed=true;
            StormWindFeedback.fog(level,anchor,true);
        }
        if (now>=nextUpdate) {
            send((int)(expires-now));
            nextUpdate=now+UPDATE_TICKS;
        }
        return false;
    }

    void stop() { send(0); }

    private void send(int ticksLeft) {
        StormGroundFogNet.emit(level,owner,center,anchor,castId,ticksLeft,elite);
    }
}
