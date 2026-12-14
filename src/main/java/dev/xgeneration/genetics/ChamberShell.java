package dev.xgeneration.genetics;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Clockwise ring from the open front. Slot 8 is reused by the central lid. */
final class ChamberShell extends HorizontalDirectionalBlock {
    static final IntegerProperty PART = IntegerProperty.create("part",0,23);
    private static final int[] X = {0,1,1,1,0,-1,-1,-1};
    private static final int[] Z = {-1,-1,0,1,1,1,0,-1};

    ChamberShell() {
        super(Properties.of().strength(4,10).sound(SoundType.METAL).noOcclusion()
            .lightLevel(state -> state.getValue(PART)==8 ? 15 : 5));
        registerDefaultState(defaultBlockState().setValue(FACING,Direction.NORTH).setValue(PART,0));
    }

    @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b) {
        b.add(FACING,PART);
    }

    @Override public BlockState rotate(BlockState s,Rotation r) {
        return s.setValue(FACING,r.rotate(s.getValue(FACING)));
    }

    @Override public BlockState mirror(BlockState s,Mirror mirror) {
        if (mirror==Mirror.NONE) return s;
        int i=s.getValue(PART);
        return rotate(s,mirror.getRotation(s.getValue(FACING))).setValue(PART,i/8*8+(8-i%8)%8);
    }

    static boolean complete(BlockGetter level,BlockPos floor,BlockState lid) {
        if(lid.getValue(PART)!=8) return false;
        Direction front=lid.getValue(FACING);
        for(int i=0;i<24;i++){
            if(i==8) continue;
            BlockPos target=floor.above(1+i/8).relative(front,-Z[i%8]).relative(front.getClockWise(),X[i%8]);
            if(!level.getBlockState(target).equals(lid.setValue(PART,i))) return false;
        }
        return level.getBlockState(floor.above(2).relative(front)).isAir();
    }

    @Override public VoxelShape getShape(BlockState s,BlockGetter level,BlockPos pos,CollisionContext context) {
        int part=s.getValue(PART);
        if(part==8) return box(0,0,0,16,6,16);
        if(part==0) return box(0,0,0,16,4,16);
        if(part==16) return box(0,10,0,16,16,16);
        // Keep the standing area open and the camera clear of the side walls.
        int index=(part%8+2*s.getValue(FACING).get2DDataValue()+4)%8;
        int x=X[index],z=Z[index];
        int inset=(x*z==0)?5:1;
        return box(x==1?inset:0,0,z==1?inset:0,x==-1?16-inset:16,16,z==-1?16-inset:16);
    }
}
