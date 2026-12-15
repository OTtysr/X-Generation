package dev.xgeneration.tailoring;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

public final class TailoringTable extends HorizontalDirectionalBlock {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(Registries.BLOCK, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, XGeneration.ID);
    public static final RegistryObject<Block> BLOCK = BLOCKS.register("tailoring_table", TailoringTable::new);
    public static final RegistryObject<Item> BLOCK_ITEM = ITEMS.register("tailoring_table", () -> new BlockItem(BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> CLOTH = ITEMS.register("tailoring_cloth", () -> new Item(new Item.Properties()));
    public static final RegistryObject<Item> PIGMENT = ITEMS.register("tailoring_pigment", () -> new Item(new Item.Properties()));
    public static final RegistryObject<MenuType<TailoringMenu>> MENU = MENUS.register("tailoring_table",
        () -> IForgeMenuType.create((id, inventory, data) -> new TailoringMenu(id, inventory)));

    // Bench top, foot rails, legs and sewing machine. North is the authored model direction.
    private static VoxelShape benchShape(Direction facing) {
        return Shapes.or(rotateBox(facing, -8, 16, 0, 24, 17, 16),
            rotateBox(facing, -4, 0, 0, -2, 2, 16),
            rotateBox(facing, 18, 0, 0, 20, 2, 16),
            rotateBox(facing, -4, 2, 6, -2, 16, 10),
            rotateBox(facing, 18, 2, 6, 20, 16, 10),
            rotateBox(facing, -7.25, 17, 5, 7, 24.5, 11));
    }

    private static VoxelShape rotateBox(Direction facing, double x1, double y1, double z1,
                                        double x2, double y2, double z2) {
        return switch (facing) {
            case EAST -> box(16-z2, y1, x1, 16-z1, y2, x2);
            case SOUTH -> box(16-x2, y1, 16-z2, 16-x1, y2, 16-z1);
            case WEST -> box(z1, y1, 16-x2, z2, y2, 16-x1);
            default -> box(x1, y1, z1, x2, y2, z2);
        };
    }

    private static final VoxelShape NORTH_SHAPE = benchShape(Direction.NORTH);
    private static final VoxelShape EAST_SHAPE = benchShape(Direction.EAST);
    private static final VoxelShape SOUTH_SHAPE = benchShape(Direction.SOUTH);
    private static final VoxelShape WEST_SHAPE = benchShape(Direction.WEST);

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case EAST -> EAST_SHAPE;
            case SOUTH -> SOUTH_SHAPE;
            case WEST -> WEST_SHAPE;
            default -> NORTH_SHAPE;
        };
    }

    private TailoringTable() {
        super(Properties.of().strength(2.5F).sound(SoundType.WOOD).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH));
    }

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        MENUS.register(bus);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    public BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    public BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit) {
        if (player instanceof ServerPlayer server) {
            NetworkHooks.openScreen(server, new SimpleMenuProvider(
                (id, inventory, ignored) -> new TailoringMenu(id, inventory, ContainerLevelAccess.create(level, pos)),
                Component.translatable("block.xgeneration.tailoring_table")), pos);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
