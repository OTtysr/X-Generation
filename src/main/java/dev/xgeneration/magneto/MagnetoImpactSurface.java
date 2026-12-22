package dev.xgeneration.magneto;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

/** The surface that stopped a magnetic orb, not the block adjacent to its contact point.
 *  State ID, face and quantised hardness are cosmetic snapshots; clients never decide a hit. */
public record MagnetoImpactSurface(int stateId,int firmnessByte,Direction face,BlockPos pos) {
    public static final MagnetoImpactSurface NONE = new MagnetoImpactSurface(-1,0,null,null);

    public boolean block() { return stateId >= 0; }
    public float firmness() { return firmnessByte / 255f; }
    public BlockState state() { return Block.stateById(stateId); }

    boolean valid() {
        return block() ? firmnessByte >= 0 && firmnessByte <= 255 && face != null && pos != null : equals(NONE);
    }

    static MagnetoImpactSurface sample(ServerLevel level,BlockHitResult hit) {
        if (hit == null || !level.hasChunkAt(hit.getBlockPos())) return NONE;
        BlockPos pos = hit.getBlockPos();
        BlockState state = level.getBlockState(pos);
        var reserve = MagneticBlockMass.peek(level,pos);
        // A drained metal block already has reduced mining hardness; reflect that without draining it again.
        float hardness = reserve.capacity() > 0 ? reserve.hardness() : state.getDestroySpeed(level,pos);
        return new MagnetoImpactSurface(Block.getId(state),quantize(hardness),hit.getDirection(),pos.immutable());
    }

    // Dirt .5 -> .20, stone 1.5 -> .43, iron 5 -> .71, obsidian 50 -> .96.
    // Negative native hardness means unbreakable; modded extreme values must not amplify FX without bound.
    static int quantize(float hardness) {
        if (Float.isNaN(hardness)) return 128;
        if (hardness < 0 || !Float.isFinite(hardness)) return 255;
        return (int)Math.round(255.0*hardness / (2.0+hardness));
    }

    void write(FriendlyByteBuf out) {
        out.writeVarInt(stateId);
        out.writeByte(firmnessByte);
        out.writeByte(face.get3DDataValue());
        out.writeBlockPos(pos);
    }
    static MagnetoImpactSurface read(FriendlyByteBuf in) {
        int stateId = in.readVarInt(), q = in.readUnsignedByte(), side = in.readUnsignedByte();
        if (stateId < 0 || side > 5) throw new IllegalArgumentException("Invalid magnetic contact surface");
        return new MagnetoImpactSurface(stateId,q,Direction.from3DDataValue(side),in.readBlockPos());
    }
}
