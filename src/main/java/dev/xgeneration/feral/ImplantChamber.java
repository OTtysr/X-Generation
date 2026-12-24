package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import org.jetbrains.annotations.Nullable;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

public final class ImplantChamber {
    public static final int METAL = 8, WATER = 4;
    static final int FILL_TICKS = 36, TIME = 100, DRAIN_TICKS = 24;
    public static final int TOTAL_TICKS = FILL_TICKS + TIME + DRAIN_TICKS;
    static final int ENERGY_CAPACITY = 16_000, ENERGY_INPUT = 256, ENERGY_PER_TICK = 50;
    public static final int SURGERY_FE = TOTAL_TICKS * ENERGY_PER_TICK;
    static final int SLOT_COUNT = 2, WATER_SLOT = 1;
    public static final int CAPACITY = WATER * ChamberWater.BUCKET;
    static final int POUR_PER_TICK=50;
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, XGeneration.ID);
    public static final RegistryObject<Block> BLOCK = BLOCKS.register("implant_chamber", ChamberBlock::new);
    public static final RegistryObject<Item> ITEM = ITEMS.register("implant_chamber", () -> new BlockItem(BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> ADAMANTIUM = ITEMS.register("adamantium_ingot", () -> new Item(new Item.Properties()));
    public static void fillTab(CreativeModeTab.Output output) { output.accept(ITEM.get()); output.accept(ADAMANTIUM.get()); }
    public static final RegistryObject<BlockEntityType<Tank>> TANK = TILES.register("implant_chamber",
        () -> BlockEntityType.Builder.of(Tank::new, BLOCK.get()).build(null));
    public static final RegistryObject<MenuType<Menu>> MENU = MENUS.register("implant_chamber", () -> IForgeMenuType.create(Menu::new));

    private ImplantChamber() {}
    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        TILES.register(bus);
        MENUS.register(bus);
        FeralImplants.register();
    }

    static Component message(String key) { return Component.translatable("message.xgeneration.implant." + key); }


    static final class ChamberBlock extends BaseEntityBlock {
        static final IntegerProperty SECTION = IntegerProperty.create("section", 0, 2);
        static final BooleanProperty OPEN = BlockStateProperties.OPEN;
        static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
        private static final VoxelShape FLOOR = box(0, 0, 0, 16, 2, 16);
        private static final VoxelShape LID = box(0, 14, 0, 16, 16, 16);
        private static final VoxelShape WALL = Shapes.or(
            box(0, 0, 0, 1.25, 16, 16), box(14.75, 0, 0, 16, 16, 16),
            box(1.25, 0, 0, 14.75, 16, 1.25), box(1.25, 0, 14.75, 14.75, 16, 16));

        ChamberBlock() {
            super(Properties.of().strength(3.5f, 6).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
            registerDefaultState(stateDefinition.any().setValue(SECTION, 0).setValue(OPEN, true).setValue(FACING, Direction.NORTH));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> states) {
            states.add(SECTION, OPEN, FACING);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext ctx) {
            var level = ctx.getLevel();
            var pos = ctx.getClickedPos();
            if (pos.getY() + 2 >= level.getMaxBuildHeight() ||
                !level.getBlockState(pos.above()).canBeReplaced() || !level.getBlockState(pos.above(2)).canBeReplaced()) return null;
            return defaultBlockState().setValue(FACING, ctx.getHorizontalDirection().getOpposite());
        }
        @Override public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                                        @Nullable LivingEntity placer, ItemStack stack) {
            super.setPlacedBy(level,pos,state,placer,stack);
            if (!level.isClientSide && state.getValue(SECTION) == 0) assemble(level,pos,state);
        }
        @Override public BlockState rotate(BlockState state, Rotation rot) {
            return state.setValue(FACING, rot.rotate(state.getValue(FACING)));
        }
        @Override public BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state,mirror.getRotation(state.getValue(FACING)));
        }
        static boolean assemble(Level level, BlockPos base, BlockState state) {
            if (base.getY() + 2 >= level.getMaxBuildHeight()) return false;
            for (int n=1; n<=2; n++) {
                var upper = level.getBlockState(base.above(n));
                if (!section(upper,n) && !upper.canBeReplaced()) return false;
            }
            for (int n=1; n<=2; n++) {
                var pos=base.above(n);
                if (!section(level.getBlockState(pos),n))
                    level.setBlockAndUpdate(pos,state.setValue(SECTION,n));
            }
            return true;
        }
        private static boolean section(BlockState state, int n) {
            return state.getBlock() instanceof ChamberBlock && state.getValue(SECTION) == n;
        }
        static boolean closed(Level level, BlockPos base) {
            var head=level.getBlockState(base.above(2));
            return section(head,2) && !head.getValue(OPEN);
        }
        static void hatch(Level level, BlockPos base, boolean open) {
            var top=base.above(2);
            var state=level.getBlockState(top);
            if (!section(state,2) || state.getValue(OPEN)==open) return;
            level.setBlockAndUpdate(top,state.setValue(OPEN,open));
            level.playSound(null,top,open?SoundEvents.IRON_TRAPDOOR_OPEN:SoundEvents.IRON_TRAPDOOR_CLOSE,
                SoundSource.BLOCKS,.8f,.88f);
        }
        @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
        @Override public VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return switch (s.getValue(SECTION)) {
                case 0 -> Shapes.or(FLOOR,WALL);
                case 2 -> s.getValue(OPEN) ? WALL : Shapes.or(WALL,LID);
                default -> WALL;
            };
        }
        @Override public VoxelShape getCollisionShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            return getShape(s,l,p,c);
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
            return state.getValue(SECTION) == 0 ? new Tank(pos,state) : null;
        }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            return level.isClientSide || state.getValue(SECTION) != 0 ? null : createTickerHelper(type,TANK.get(),Tank::tick);
        }
        @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                               InteractionHand hand, BlockHitResult hit) {
            if (player.isSpectator() || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
            if (player instanceof ServerPlayer sp) {
                int segment = state.getValue(SECTION);
                var base = pos.below(segment);
                if (!(level.getBlockEntity(base) instanceof Tank t)) return InteractionResult.PASS;
                if (segment == 2) {
                    t.useHatch(sp);
                } else if (t.running()) {
                    sp.displayClientMessage(message("busy"),true);
                } else {
                    if (!assemble(level,base,level.getBlockState(base))) sp.displayClientMessage(message("headroom"),true);
                    NetworkHooks.openScreen(sp,new SimpleMenuProvider((id, inv, p) -> new Menu(id,inv,base,t),
                        Component.translatable("block.xgeneration.implant_chamber")),base);
                }
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override public void playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
            int segment=state.getValue(SECTION);
            if (!level.isClientSide && segment>0 && section(level.getBlockState(pos.below(segment)),0))
                level.destroyBlock(pos.below(segment), !player.isCreative(), player);
            super.playerWillDestroy(level,pos,state,player);
        }
        @Override public void onRemove(BlockState old, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!old.is(next.getBlock()) && !level.isClientSide) {
                int segment = old.getValue(SECTION);
                var base=pos.below(segment);
                if (segment==0 && level.getBlockEntity(pos) instanceof Tank tank)
                    Containers.dropContents(level,pos,tank.inventory);
                for (int n=0; n<=2; n++) {
                    var neighbor=base.above(n);
                    if (n!=segment && section(level.getBlockState(neighbor),n)) level.removeBlock(neighbor,false);
                }
            }
            super.onRemove(old,level,pos,next,moving);
        }
    }


    public static final class Tank extends BlockEntity {
        final SimpleContainer inventory = new SimpleContainer(SLOT_COUNT);
        private int ticks, water, queuedWater;
        private UUID patient;
        private boolean reopenOnLoad;
        private final dev.xgeneration.LinearMachineEnergy reservoir = new dev.xgeneration.LinearMachineEnergy(ENERGY_CAPACITY,
            () -> !isRemoved() && level != null && !level.isClientSide, () -> level.getGameTime(), this::setChanged);
        private LazyOptional<IEnergyStorage> energyCapability = LazyOptional.of(() -> reservoir);
        private long visualStart = -1;
        Tank(BlockPos pos, BlockState state) {
            super(TANK.get(), pos, state);
            inventory.addListener(c -> setChanged());
        }
        // The lower casing is the power inlet; the two upper sections have no block entity.
        @Override public <T> LazyOptional<T> getCapability(Capability<T> capability, @Nullable Direction side) {
            if (!isRemoved() && capability == ForgeCapabilities.ENERGY) return energyCapability.cast();
            return super.getCapability(capability, side);
        }

        @Override public void invalidateCaps() {
            super.invalidateCaps();
            energyCapability.invalidate();
        }

        @Override public void reviveCaps() {
            super.reviveCaps();
            energyCapability = LazyOptional.of(() -> reservoir);
        }

        private int charge() { return reservoir.getEnergyStored(); }
        private boolean powered() { return charge() >= SURGERY_FE; }
        private boolean spendForTick() { return reservoir.spendTick(ENERGY_PER_TICK); }

        boolean running() { return patient != null; }
        boolean ready() {
            return water >= CAPACITY && FeralImplants.valid(inventory.getItem(0))
                && inventory.getItem(0).getCount() >= METAL;
        }
        private void fillWater() {
            if (water >= CAPACITY) return;
            if(queuedWater==0){
                var input=inventory.getItem(WATER_SLOT);
                if(input.isEmpty()||input.is(Items.BUCKET))return;
                var transfer=ChamberWater.drain(input,CAPACITY-water);
                if(transfer==null)return;
                queuedWater=transfer.amount();
                inventory.setItem(WATER_SLOT,transfer.container());
            }
            int pour=Math.min(POUR_PER_TICK,queuedWater);
            queuedWater-=pour;
            water+=pour;
            setChanged();
        }

        boolean inside(Player p) {
            var base=worldPosition;
            return p.level()==level && p.isAlive() && !p.isSpectator() &&
                Math.abs(p.getX()-base.getX()-.5)<.46 && Math.abs(p.getZ()-base.getZ()-.5)<.46 &&
                p.getY()>=base.getY()+.09 && p.getY()<base.getY()+.66;
        }
        void useHatch(ServerPlayer p) {
            if (level==null) return;
            boolean in = inside(p);
            var occupants=level.getEntitiesOfClass(Player.class,new AABB(worldPosition).expandTowards(0,2,0),this::inside);
            if (ChamberBlock.closed(level,worldPosition)) {
                if (running() && !p.getUUID().equals(patient)) { deny(p,"busy"); return; }
                if (!in && !occupants.isEmpty()) { deny(p,"busy"); return; }
                if (running()) {
                    patient=null;
                    syncWaterVisual(-1);
                    p.displayClientMessage(message("cancelled"),true);
                }
                ChamberBlock.hatch(level,worldPosition,true);
                if (in) leave(p);
                return;
            }
            if (!in && !occupants.isEmpty() || occupants.size()>1) { deny(p,"hatch_occupied"); return; }
            ChamberBlock.hatch(level,worldPosition,false);
            if (in && !begin(p)) ChamberBlock.hatch(level,worldPosition,true);
        }
        boolean begin(ServerPlayer p) {
            if (running()) return deny(p,"busy");
            if (level==null || !ChamberBlock.closed(level,worldPosition) || !inside(p)) return deny(p,"hatch_required");
            if (p.isPassenger() || p.isSleeping()) return deny(p,"obstructed");
            if (!FeralImplants.hasPower(p)) return deny(p,"no_gene");
            if (FeralImplants.material(p) != null) return deny(p,"locked");
            if (!ready()) return deny(p,"missing");
            if (!powered()) return deny(p,"no_power");
            patient = p.getUUID();
            ticks = 0;
            setChanged();
            syncWaterVisual(level.getGameTime());
            level.playSound(null,worldPosition,SoundEvents.BUCKET_EMPTY,SoundSource.BLOCKS,.6f,.8f);
            p.closeContainer();
            p.setDeltaMovement(0,0,0);
            p.displayClientMessage(message("filling"), true);
            return true;
        }
        void leave(ServerPlayer p) {
            if (level==null) return;
            for (int dy : new int[]{0,1,2,3}) {
                for (Direction side : Direction.Plane.HORIZONTAL) {
                    var exit=worldPosition.relative(side).above(dy);
                    double x=exit.getX()+.5,z=exit.getZ()+.5;
                    var bb=p.getDimensions(Pose.STANDING).makeBoundingBox(x,exit.getY(),z);
                    if (level.hasChunkAt(exit) && level.noCollision(p,bb) &&
                        level.getBlockState(exit.below()).isFaceSturdy(level,exit.below(),Direction.UP) &&
                        level.getFluidState(exit).isEmpty() && level.getFluidState(exit.below()).isEmpty()) {
                        p.connection.teleport(x,exit.getY(),z,p.getYRot(),p.getXRot());
                        p.setDeltaMovement(0,0,0);
                        p.fallDistance=0;
                        return;
                    }
                }
            }
            // The patient is not teleported into an obstructed or unsupported space.
            p.displayClientMessage(message("exit_blocked"),true);
        }

        private static boolean deny(ServerPlayer player, String id) {
            player.displayClientMessage(message(id), true);
            return false;
        }
        private static void tick(Level level, BlockPos pos, BlockState state, Tank tank) {
            if (!(level instanceof ServerLevel server)) return;
            if (tank.reopenOnLoad) {
                // An unloaded cycle is not resumed. Do not leave a closed hatch or a ghost water fill.
                tank.reopenOnLoad = false;
                ChamberBlock.hatch(server,pos,true);
                tank.setChanged();
            }
            if (!tank.running()) { tank.fillWater(); return; }
            var p = server.getPlayerByUUID(tank.patient);
            if (!(p instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()
                || !FeralImplants.hasPower(player) || FeralImplants.material(player) != null || !tank.ready()
                || !tank.inside(player) || !ChamberBlock.closed(server,pos)) {
                tank.patient = null;
                tank.syncWaterVisual(-1);
                ChamberBlock.hatch(server,pos,true);
                if (p instanceof ServerPlayer sp) {
                    sp.displayClientMessage(message("cancelled"),true);
                    if (tank.inside(sp)) tank.leave(sp);
                }
                return;
            }
            if (!tank.spendForTick()) {
                tank.patient = null;
                tank.syncWaterVisual(-1);
                ChamberBlock.hatch(server,pos,true);
                player.displayClientMessage(message("no_power"),true);
                tank.leave(player);
                return;
            }
            int elapsed=++tank.ticks;
            if (elapsed==FILL_TICKS) player.displayClientMessage(message("started"),true);
            if (elapsed==FILL_TICKS+TIME) {
                player.displayClientMessage(message("draining"),true);
                server.playSound(null,pos,SoundEvents.BUCKET_FILL,SoundSource.BLOCKS,.65f,.83f);
            }
            float fill=waterFraction(elapsed);
            if (elapsed % 5 == 0 && fill > .05f)
                server.sendParticles(ParticleTypes.BUBBLE_POP,pos.getX()+.5,.32+fill*1.65+pos.getY(),pos.getZ()+.42,
                    8,.25,.06,.23,.023);
            if (elapsed < TOTAL_TICKS) return;
            var ingot = tank.inventory.getItem(0);
            if (FeralImplants.implant(player, ingot)) {
                var id = FeralImplants.material(player);
                var materialName = FeralImplants.vibranium(id)
                    ? Component.translatable("material.xgeneration.vibranium") : ingot.getHoverName().copy();
                tank.inventory.removeItem(0, METAL);
                tank.water = 0;
                tank.queuedWater = 0;
                tank.setChanged();
                server.playSound(null, pos, SoundEvents.ANVIL_USE, SoundSource.BLOCKS, .7f, 1.25f);
                var format = net.minecraft.ChatFormatting.AQUA;
                player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 65, 15));
                player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(
                    message("permanent").copy().withStyle(net.minecraft.ChatFormatting.WHITE)));
                player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(
                    Component.translatable("message.xgeneration.implant.complete", materialName)
                        .withStyle(format, net.minecraft.ChatFormatting.BOLD)));
            }
            tank.patient = null;
            tank.syncWaterVisual(-1);
            ChamberBlock.hatch(server,pos,true);
            tank.leave(player);
        }

        private void syncWaterVisual(long startedAt) {
            visualStart=startedAt;
            setChanged();
            if (level instanceof ServerLevel server) {
                var state=getBlockState();
                server.sendBlockUpdated(worldPosition,state,state,Block.UPDATE_CLIENTS);
            }
        }

        static float waterFraction(float age) {
            if (age<=0 || age>=TOTAL_TICKS) return 0;
            if (age<FILL_TICKS) return age/FILL_TICKS;
            if (age<FILL_TICKS+TIME) return 1;
            return (TOTAL_TICKS-age)/DRAIN_TICKS;
        }

        float visualWater(float partial) {
            return visualStart<0 || level==null ? 0 : waterFraction(level.getGameTime()-visualStart+partial);
        }

        @Override public CompoundTag getUpdateTag() {
            var tag=new CompoundTag();
            tag.putLong("VisualWaterStart",visualStart);
            return tag;
        }
        @Override public void handleUpdateTag(CompoundTag tag) {
            visualStart=tag.contains("VisualWaterStart")?tag.getLong("VisualWaterStart"):-1;
        }
        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet) {
            if (packet.getTag()!=null) handleUpdateTag(packet.getTag());
        }
        @Override public AABB getRenderBoundingBox() {
            return new AABB(worldPosition).expandTowards(0,2,0);
        }

        @Override public void load(CompoundTag tag) {
            super.load(tag);
            reservoir.restore(tag.getInt("EnergyFe"),0);
            reopenOnLoad = tag.getBoolean("CycleActive");
            boolean legacy = !tag.contains("WaterMb");
            var list = NonNullList.withSize(legacy ? WATER + 1 : SLOT_COUNT, ItemStack.EMPTY);
            ContainerHelper.loadAllItems(tag, list);
            inventory.setItem(0, list.get(0));
            water = Mth.clamp(tag.getInt("WaterMb"), 0, CAPACITY);
            if (legacy) {
                int emptyBuckets = 0;
                for (int i = 1; i < list.size(); i++) {
                    var item = list.get(i);
                    if (item.is(Items.WATER_BUCKET)) {
                        water += ChamberWater.BUCKET;
                        emptyBuckets++;
                    } else if (item.is(Items.BUCKET)) emptyBuckets += item.getCount();
                }
                inventory.setItem(WATER_SLOT, emptyBuckets == 0 ? ItemStack.EMPTY : new ItemStack(Items.BUCKET, emptyBuckets));
            } else inventory.setItem(WATER_SLOT, list.get(WATER_SLOT));
            queuedWater=Mth.clamp(tag.getInt("QueuedWaterMb"),0,CAPACITY-water);
        }
        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putInt("WaterMb", water);
            if(queuedWater>0)tag.putInt("QueuedWaterMb",queuedWater);
            tag.putInt("EnergyFe", charge());
            tag.putBoolean("CycleActive", running() || reopenOnLoad);
            var list = NonNullList.withSize(SLOT_COUNT, ItemStack.EMPTY);
            for (int i = 0; i < SLOT_COUNT; i++) list.set(i, inventory.getItem(i));
            ContainerHelper.saveAllItems(tag, list);
        }
    }

    public static final class Menu extends AbstractContainerMenu {
        private final BlockPos pos;
        private final Tank tank;

        public Menu(int id, Inventory inv, FriendlyByteBuf buf) { this(id, inv, buf.readBlockPos(), null); }
        Menu(int id, Inventory inv, BlockPos pos, Tank tank) {
            super(MENU.get(), id);
            this.pos = pos;
            this.tank = tank;
            var inputs = tank == null ? new SimpleContainer(SLOT_COUNT) : tank.inventory;
            var invPlayer = inv.player;
            addSlot(new Slot(inputs, 0, 54, 41) {
                @Override public boolean mayPlace(ItemStack s) { return !busy() && FeralImplants.valid(s); }
                @Override public boolean mayPickup(Player p) { return !busy(); }
            });
            addSlot(new Slot(inputs, WATER_SLOT, 108, 41) {
                @Override public boolean mayPlace(ItemStack s) { return !busy() && ChamberWater.accepts(s, CAPACITY-water()); }
                @Override public boolean mayPickup(Player p) { return !busy(); }
                @Override public int getMaxStackSize() { return 1; }
            });
            for (int y=0;y<3;y++) for (int x=0;x<9;x++) addSlot(new Slot(inv, 9+x+y*9, 8+x*18, 108+y*18));
            for (int x=0;x<9;x++) addSlot(new Slot(inv, x, 8+x*18, 166));
            addDataSlot(new DataSlot() {
                @Override public int get() {
                    return tank == null ? mode : tank.running() ? 4 : !FeralImplants.hasPower(invPlayer) ? 1
                        : FeralImplants.material(invPlayer) != null ? 2 : !tank.powered() ? 5 : tank.ready() ? 3 : 0;
                }
                @Override public void set(int data) { mode=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return water(); }
                @Override public void set(int data) { water=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return charge(); }
                @Override public void set(int data) { charge=data; }
            });
        }
        private int mode, water, charge;
        int charge() { return tank == null ? charge : tank.charge(); }
        int mode() { return mode; }
        int water() { return tank == null ? water : tank.water; }
        private boolean busy() { return tank == null ? mode == 4 : tank.running(); }
        @Override public boolean stillValid(Player p) {
            return !p.isSpectator() && (tank == null || p.level().getBlockEntity(pos) == tank
                && stillValid(ContainerLevelAccess.create(p.level(), pos), p, BLOCK.get()));
        }
        @Override public ItemStack quickMoveStack(Player player, int index) {
            if (busy() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
            var slot = slots.get(index);
            if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
            var stack = slot.getItem();
            var copy = stack.copy();
            boolean moved = index < SLOT_COUNT ? moveItemStackTo(stack,SLOT_COUNT,slots.size(),true) :
                ChamberWater.accepts(stack, CAPACITY-water()) ? moveItemStackTo(stack,WATER_SLOT,SLOT_COUNT,false) :
                FeralImplants.valid(stack) && moveItemStackTo(stack,0,1,false);
            if (!moved) return ItemStack.EMPTY;
            if (stack.isEmpty()) slot.set(ItemStack.EMPTY); else slot.setChanged();
            slot.onTake(player, stack);
            return copy;
        }
    }
}
