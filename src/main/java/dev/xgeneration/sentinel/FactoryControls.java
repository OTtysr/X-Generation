package dev.xgeneration.sentinel;

import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.Genetics;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.joml.Vector3f;

import java.util.UUID;

/**
 * Sentinel Factory interactive machinery:
 *  - Reinforced blast-resistant Sentinel Dock & Service Console with 3 clear visual states (standby / active / disabled)
 *  - Pre-places a dormant (lights-off, head-bowed) Heavy Sentinel directly on the dock facing the main entrance
 *  - Detects survival/adventure intruders (8 blocks, or 12 blocks for X-Gene mutants) and awakens the Sentinel with alarm audio/VFX
 *  - Service console permanently powers down the dormant Sentinel and locks the dock offline with steam/shutdown feedback
 */
public final class FactoryControls {
    public enum Status implements StringRepresentable {
        STANDBY("standby"),
        ACTIVE("active"),
        DISABLED("disabled");

        private final String name;
        Status(String name) { this.name = name; }
        @Override public String getSerializedName() { return name; }
    }

    public static final EnumProperty<Status> STATUS = EnumProperty.create("status", Status.class);

    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, XGeneration.ID);
    public static final RegistryObject<Block> PAD = BLOCKS.register("sentinel_dock", Dock::new);
    public static final RegistryObject<Block> PANEL = BLOCKS.register("factory_console", Console::new);
    private static final RegistryObject<BlockEntityType<DockEntity>> TYPE = ENTITIES.register("sentinel_dock",
        () -> BlockEntityType.Builder.of(DockEntity::new, PAD.get()).build(null));

    private static final DustParticleOptions ALARM_DUST = new DustParticleOptions(new Vector3f(1.0f, 0.14f, 0.22f), 1.3f);
    private static final DustParticleOptions CYAN_DUST = new DustParticleOptions(new Vector3f(0.18f, 0.86f, 0.96f), 1.15f);

    public static void register(IEventBus bus) {
        FactoryStructure.TYPES.register(bus);
        BLOCKS.register(bus);
        ENTITIES.register(bus);
    }

    private static final class Dock extends Block implements EntityBlock {
        Dock() {
            super(Properties.of().strength(25.0f, 1200.0f).sound(SoundType.NETHERITE_BLOCK)
                .requiresCorrectToolForDrops().pushReaction(PushReaction.BLOCK)
                .lightLevel(s -> switch (s.getValue(STATUS)) {
                    case ACTIVE -> 15;
                    case STANDBY -> 10;
                    case DISABLED -> 3;
                }));
            registerDefaultState(stateDefinition.any().setValue(STATUS, Status.STANDBY));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(STATUS);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return new DockEntity(pos, state);
        }

        @Override
        public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            if (level.isClientSide || type != TYPE.get()) return null;
            return (world, pos, block, be) -> {
                if (world.getGameTime() % 10 == 0 && world instanceof ServerLevel server && be instanceof DockEntity dock) {
                    tickDock(server, pos, block, dock);
                }
            };
        }
    }

    private static final class DockEntity extends BlockEntity {
        UUID guardUuid;

        DockEntity(BlockPos pos, BlockState state) {
            super(TYPE.get(), pos, state);
        }

        @Override
        protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            if (guardUuid != null) tag.putUUID("GuardUuid", guardUuid);
        }

        @Override
        public void load(CompoundTag tag) {
            super.load(tag);
            guardUuid = tag.hasUUID("GuardUuid") ? tag.getUUID("GuardUuid") : null;
        }
    }

    /** Finds the linked service console at (+-11 horizontal, +2 up) across all 4 structure rotations. */
    private static BlockPos findLinkedConsole(Level level, BlockPos dockPos) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos candidate = dockPos.above(2).relative(dir, 11);
            if (level.hasChunkAt(candidate) && level.getBlockState(candidate).is(PANEL.get())) {
                return candidate;
            }
        }
        return null;
    }

    /** Determines the facing yaw toward the central entrance based on dock -> console orientation. */
    private static float entranceFacingYaw(Level level, BlockPos dockPos) {
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            BlockPos candidate = dockPos.above(2).relative(dir, 11);
            if (level.hasChunkAt(candidate) && level.getBlockState(candidate).is(PANEL.get())) {
                return dir.getCounterClockWise().toYRot();
            }
        }
        return 180.0f;
    }

    private static HeavySentinel resolveGuard(ServerLevel level, BlockPos dockPos, DockEntity be) {
        if (be.guardUuid != null && level.getEntity(be.guardUuid) instanceof HeavySentinel hs && hs.isAlive()) {
            return hs;
        }
        var nearby = level.getEntitiesOfClass(HeavySentinel.class,
            new AABB(dockPos.above()).inflate(3.5, 4.0, 3.5), HeavySentinel::isAlive);
        if (!nearby.isEmpty()) {
            be.guardUuid = nearby.get(0).getUUID();
            be.setChanged();
            return nearby.get(0);
        }
        return null;
    }

    private static HeavySentinel ensureDormantGuard(ServerLevel level, BlockPos pos, DockEntity be) {
        HeavySentinel existing = resolveGuard(level, pos, be);
        if (existing != null) return existing;

        HeavySentinel guard = HeavySentinel.TYPE.get().create(level);
        if (guard == null) return null;
        float yaw = entranceFacingYaw(level, pos);
        guard.moveTo(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, yaw, 0.0f);
        guard.yBodyRot = yaw;
        guard.yHeadRot = yaw;
        if (!level.noCollision(guard) || !level.isUnobstructed(guard)) return null;
        guard.guard(pos.above(), 12, true);
        if (level.addFreshEntity(guard)) {
            be.guardUuid = guard.getUUID();
            be.setChanged();
            return guard;
        }
        return null;
    }

    static void tickDock(ServerLevel level, BlockPos pos, BlockState state, DockEntity be) {
        if (!state.is(PAD.get()) || state.getValue(STATUS) != Status.STANDBY) return;

        // 1. Pre-place a dormant Heavy Sentinel standing ominously on the assembly pad
        HeavySentinel guard = ensureDormantGuard(level, pos, be);

        // If the pre-placed dormant sentinel was attacked and woke up on its own, sync dock to ACTIVE
        if (guard != null && !guard.dormant() && !guard.permanentlyDisabled()) {
            markActivated(level, pos, null, false);
            return;
        }

        // 2. Scan for survival/adventure intruders (mutants detected up to 12 blocks; normal players 8 blocks)
        Player intruder = level.getNearestPlayer(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5, 12.0,
            e -> e instanceof Player p && p.isAlive() && !p.isCreative() && !p.isSpectator()
                && p.getY() >= pos.getY() + 0.8 && p.getY() < pos.getY() + 8.5
                && (Genetics.active(p) != null
                    || p.distanceToSqr(pos.getX() + 0.5, pos.getY() + 1.0, pos.getZ() + 0.5) <= 64.0));
        if (intruder == null) return;

        // Ensure sentinel exists if space was previously blocked and is now cleared
        if (guard == null) {
            guard = ensureDormantGuard(level, pos, be);
            if (guard == null) return;
        }

        guard.lookAt(EntityAnchorArgument.Anchor.EYES, intruder.getEyePosition());
        guard.yBodyRot = guard.getYRot();
        guard.alert();
        guard.setTarget(intruder);
        markActivated(level, pos, intruder, Genetics.active(intruder) != null);
    }

    private static void markActivated(ServerLevel level, BlockPos dockPos, Player intruder, boolean mutant) {
        level.setBlockAndUpdate(dockPos, PAD.get().defaultBlockState().setValue(STATUS, Status.ACTIVE));
        BlockPos console = findLinkedConsole(level, dockPos);
        if (console != null) {
            level.setBlockAndUpdate(console, PANEL.get().defaultBlockState().setValue(STATUS, Status.ACTIVE));
        }
        level.playSound(null, dockPos, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1.35f, mutant ? 0.62f : 0.78f);
        level.playSound(null, dockPos, SoundEvents.PISTON_EXTEND, SoundSource.BLOCKS, 1.0f, 0.75f);
        level.sendParticles(ALARM_DUST, dockPos.getX() + 0.5, dockPos.getY() + 1.4, dockPos.getZ() + 0.5, 28, 1.4, 0.8, 1.4, 0.06);
        level.sendParticles(ParticleTypes.SMOKE, dockPos.getX() + 0.5, dockPos.getY() + 1.2, dockPos.getZ() + 0.5, 14, 1.1, 0.4, 1.1, 0.03);
        if (intruder != null) {
            intruder.displayClientMessage(Component.translatable(
                mutant ? "message.xgeneration.factory.alarm_mutant" : "message.xgeneration.factory.alarm"), true);
            if (mutant && intruder instanceof net.minecraft.server.level.ServerPlayer sp) {
                MutantAlert.addExposure(sp, 40.0f, true);
            }
        }
    }

    private static final class Console extends Block {
        Console() {
            super(Properties.of().strength(25.0f, 1200.0f).sound(SoundType.NETHERITE_BLOCK)
                .requiresCorrectToolForDrops().pushReaction(PushReaction.BLOCK)
                .lightLevel(s -> switch (s.getValue(STATUS)) {
                    case STANDBY -> 12;
                    case ACTIVE -> 10;
                    case DISABLED -> 2;
                }));
            registerDefaultState(stateDefinition.any().setValue(STATUS, Status.STANDBY));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(STATUS);
        }

        @Override
        public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                     InteractionHand hand, BlockHitResult hit) {
            if (player.isSpectator()) return InteractionResult.PASS;
            if (!level.isClientSide && level instanceof ServerLevel srv) {
                if (state.getValue(STATUS) == Status.STANDBY) {
                    // Fixed template offset (+-11 horizontal, -2 down); supports all 4 rotations
                    for (Direction dir : Direction.Plane.HORIZONTAL) {
                        BlockPos dockPos = pos.below(2).relative(dir, 11);
                        if (!srv.hasChunkAt(dockPos)) continue;
                        BlockState dockState = srv.getBlockState(dockPos);
                        if (!dockState.is(PAD.get()) || dockState.getValue(STATUS) != Status.STANDBY) continue;

                        if (srv.getBlockEntity(dockPos) instanceof DockEntity be) {
                            HeavySentinel guard = resolveGuard(srv, dockPos, be);
                            if (guard != null && guard.dormant()) {
                                guard.disablePermanently();
                            }
                        }
                        srv.setBlockAndUpdate(dockPos, PAD.get().defaultBlockState().setValue(STATUS, Status.DISABLED));
                        srv.setBlockAndUpdate(pos, PANEL.get().defaultBlockState().setValue(STATUS, Status.DISABLED));
                        srv.playSound(null, pos, SoundEvents.LEVER_CLICK, SoundSource.BLOCKS, 1.0f, 0.85f);
                        srv.playSound(null, pos, SoundEvents.BEACON_DEACTIVATE, SoundSource.BLOCKS, 1.15f, 0.9f);
                        srv.sendParticles(CYAN_DUST, pos.getX() + 0.5, pos.getY() + 0.6, pos.getZ() + 0.5, 16, 0.35, 0.35, 0.35, 0.04);
                        srv.sendParticles(ParticleTypes.CLOUD, dockPos.getX() + 0.5, dockPos.getY() + 1.5, dockPos.getZ() + 0.5, 18, 1.2, 0.8, 1.2, 0.04);
                        player.displayClientMessage(Component.translatable("message.xgeneration.factory.disabled"), true);
                        return InteractionResult.CONSUME;
                    }
                }
                srv.playSound(null, pos, SoundEvents.DISPENSER_FAIL, SoundSource.BLOCKS, 0.85f, 0.7f);
                player.displayClientMessage(Component.translatable("message.xgeneration.factory.offline"), true);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
