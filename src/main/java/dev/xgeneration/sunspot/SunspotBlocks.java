package dev.xgeneration.sunspot;

import dev.xgeneration.XGeneration;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Truly extinguished (lightLevel = 0) torch and lantern variants created by
 * Sunspot's Blackout (吸光暗域). Can be relit with Flint & Steel or Fire Charge,
 * and drop the original vanilla torch/lantern item when broken.
 */
public final class SunspotBlocks {
    private SunspotBlocks() {}

    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, XGeneration.ID);

    public static final RegistryObject<Block> UNLIT_TORCH = BLOCKS.register("unlit_torch",
            () -> new UnlitTorchBlock(() -> Blocks.TORCH, () -> Items.TORCH));
    public static final RegistryObject<Block> UNLIT_WALL_TORCH = BLOCKS.register("unlit_wall_torch",
            () -> new UnlitWallTorchBlock(() -> Blocks.WALL_TORCH, () -> Items.TORCH));
    public static final RegistryObject<Block> UNLIT_SOUL_TORCH = BLOCKS.register("unlit_soul_torch",
            () -> new UnlitTorchBlock(() -> Blocks.SOUL_TORCH, () -> Items.SOUL_TORCH));
    public static final RegistryObject<Block> UNLIT_SOUL_WALL_TORCH = BLOCKS.register("unlit_soul_wall_torch",
            () -> new UnlitWallTorchBlock(() -> Blocks.SOUL_WALL_TORCH, () -> Items.SOUL_TORCH));
    public static final RegistryObject<Block> UNLIT_LANTERN = BLOCKS.register("unlit_lantern",
            () -> new UnlitLanternBlock(() -> Blocks.LANTERN, () -> Items.LANTERN));
    public static final RegistryObject<Block> UNLIT_SOUL_LANTERN = BLOCKS.register("unlit_soul_lantern",
            () -> new UnlitLanternBlock(() -> Blocks.SOUL_LANTERN, () -> Items.SOUL_LANTERN));

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
    }

    private static boolean isRelightTool(ItemStack stack) {
        return stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.FIRE_CHARGE);
    }

    private static void consumeRelightTool(Player player, InteractionHand hand, ItemStack stack) {
        if (player.getAbilities().instabuild) return;
        if (stack.is(Items.FLINT_AND_STEEL)) stack.hurtAndBreak(1, player, p -> p.broadcastBreakEvent(hand));
        else stack.shrink(1);
    }

    private static final class UnlitTorchBlock extends TorchBlock {
        private final Supplier<Block> litBlock;
        private final Supplier<Item> dropItem;

        UnlitTorchBlock(Supplier<Block> litBlock, Supplier<Item> dropItem) {
            super(BlockBehaviour.Properties.of().noCollission().instabreak()
                    .lightLevel(s -> 0).sound(SoundType.WOOD), ParticleTypes.SMOKE);
            this.litBlock = litBlock;
            this.dropItem = dropItem;
        }

        @Override
        public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource rng) {
            // Completely extinguished — no flame or glow!
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                     InteractionHand hand, BlockHitResult hit) {
            ItemStack stack = player.getItemInHand(hand);
            if (!isRelightTool(stack)) return InteractionResult.PASS;
            if (!level.isClientSide) {
                level.setBlock(pos, litBlock.get().defaultBlockState(), 3);
                level.playSound(null, pos, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
                consumeRelightTool(player, hand, stack);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
            return new ItemStack(dropItem.get());
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(new ItemStack(dropItem.get()));
        }
    }

    private static final class UnlitWallTorchBlock extends WallTorchBlock {
        private final Supplier<Block> litBlock;
        private final Supplier<Item> dropItem;

        UnlitWallTorchBlock(Supplier<Block> litBlock, Supplier<Item> dropItem) {
            super(BlockBehaviour.Properties.of().noCollission().instabreak()
                    .lightLevel(s -> 0).sound(SoundType.WOOD), ParticleTypes.SMOKE);
            this.litBlock = litBlock;
            this.dropItem = dropItem;
        }

        @Override
        public void animateTick(BlockState state, Level level, BlockPos pos, RandomSource rng) {
            // Completely extinguished — no flame or glow!
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                     InteractionHand hand, BlockHitResult hit) {
            ItemStack stack = player.getItemInHand(hand);
            if (!isRelightTool(stack)) return InteractionResult.PASS;
            if (!level.isClientSide) {
                level.setBlock(pos, litBlock.get().defaultBlockState().setValue(FACING, state.getValue(FACING)), 3);
                level.playSound(null, pos, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
                consumeRelightTool(player, hand, stack);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
            return new ItemStack(dropItem.get());
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(new ItemStack(dropItem.get()));
        }
    }

    private static final class UnlitLanternBlock extends LanternBlock {
        private final Supplier<Block> litBlock;
        private final Supplier<Item> dropItem;

        UnlitLanternBlock(Supplier<Block> litBlock, Supplier<Item> dropItem) {
            super(BlockBehaviour.Properties.of().mapColor(MapColor.METAL).forceSolidOn()
                    .requiresCorrectToolForDrops().strength(3.5f).sound(SoundType.LANTERN)
                    .lightLevel(s -> 0).noOcclusion());
            this.litBlock = litBlock;
            this.dropItem = dropItem;
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                     InteractionHand hand, BlockHitResult hit) {
            ItemStack stack = player.getItemInHand(hand);
            if (!isRelightTool(stack)) return InteractionResult.PASS;
            if (!level.isClientSide) {
                BlockState next = litBlock.get().defaultBlockState()
                        .setValue(HANGING, state.getValue(HANGING))
                        .setValue(WATERLOGGED, state.getValue(WATERLOGGED));
                level.setBlock(pos, next, 3);
                level.playSound(null, pos, SoundEvents.FLINTANDSTEEL_USE, SoundSource.BLOCKS, 1.0f, 1.0f);
                consumeRelightTool(player, hand, stack);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        @Override
        public ItemStack getCloneItemStack(BlockState state, HitResult target, BlockGetter level, BlockPos pos, Player player) {
            return new ItemStack(dropItem.get());
        }

        @Override
        public List<ItemStack> getDrops(BlockState state, LootParams.Builder builder) {
            return List.of(new ItemStack(dropItem.get()));
        }
    }
}
