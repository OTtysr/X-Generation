package dev.xgeneration.sentinel;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

public final class FactoryControls {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, XGeneration.ID);
    public static final RegistryObject<Block> PAD = BLOCKS.register("sentinel_dock", Dock::new);
    public static final RegistryObject<Block> PANEL = BLOCKS.register("factory_console", Console::new);
    private static final RegistryObject<BlockEntityType<DockEntity>> TYPE = ENTITIES.register("sentinel_dock",
        () -> BlockEntityType.Builder.of(DockEntity::new, PAD.get()).build(null));

    public static void register(IEventBus bus) {
        FactoryStructure.TYPES.register(bus);
        BLOCKS.register(bus);
        ENTITIES.register(bus);
    }

    private static final class Dock extends Block implements EntityBlock {
        Dock() { super(Properties.copy(Blocks.IRON_BLOCK).pushReaction(PushReaction.BLOCK).lightLevel(s -> 12)); }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new DockEntity(pos, state);
        }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (level.isClientSide || type != TYPE.get()) return null;
            return (world, pos, block, be) -> {
                if (world.getGameTime() % 10 == 0 && world instanceof ServerLevel server)
                    activate(server, pos);
            };
        }
    }

    private static final class DockEntity extends BlockEntity {
        DockEntity(BlockPos pos, BlockState state) { super(TYPE.get(), pos, state); }
    }

    static void activate(ServerLevel level, BlockPos pos) {
        if (!level.getBlockState(pos).is(PAD.get())) return;
        var player = level.getNearestPlayer(pos.getX()+.5, pos.getY()+1, pos.getZ()+.5, 8,
            e -> e instanceof Player p && p.isAlive() && !p.isCreative() && !p.isSpectator()
                && p.getY() >= pos.getY()+.9 && p.getY() < pos.getY()+8);
        if (player == null) return;
        var guard = HeavySentinel.TYPE.get().create(level);
        if (guard == null) return;
        guard.moveTo(pos.getX()+.5, pos.getY()+1, pos.getZ()+.5, 0, 0);
        guard.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, player.getEyePosition());
        guard.yBodyRot = guard.getYRot();
        if (!level.noCollision(guard) || !level.isUnobstructed(guard)) return;
        guard.guard(pos.above(), 12, false);
        if (level.addFreshEntity(guard)) {
            level.setBlockAndUpdate(pos, Blocks.REDSTONE_BLOCK.defaultBlockState());
            player.displayClientMessage(Component.translatable("message.xgeneration.factory.alarm"), true);
        }
    }

    private static final class Console extends Block {
        Console() { super(Properties.copy(Blocks.IRON_BLOCK).pushReaction(PushReaction.BLOCK).lightLevel(s -> 12)); }
        @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                               InteractionHand hand, BlockHitResult hit) {
            if (player.isSpectator()) return InteractionResult.PASS;
            if (!level.isClientSide) {
                // Fixed offset in the template. Support all four rotations.
                for (Direction dir : Direction.Plane.HORIZONTAL) {
                    BlockPos dock = pos.below(2).relative(dir,11);
                    if (!level.hasChunkAt(dock) || !level.getBlockState(dock).is(PAD.get())) continue;
                    level.setBlockAndUpdate(dock, Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState());
                    level.setBlockAndUpdate(pos, Blocks.SEA_LANTERN.defaultBlockState());
                    player.displayClientMessage(Component.translatable("message.xgeneration.factory.disabled"), true);
                    return InteractionResult.CONSUME;
                }
                player.displayClientMessage(Component.translatable("message.xgeneration.factory.offline"), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
