package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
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
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

public final class ImplantChamber {
    public static final int METAL = 8, WATER = 4;
    static final int TIME = 100;
    static final int BEGIN = 0;
    static final int SLOT_COUNT = 2, WATER_SLOT = 1;
    static final int CAPACITY = WATER * ChamberWater.BUCKET;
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
        private static final VoxelShape FLOOR = box(0, 0, 0, 16, 2, 16);
        ChamberBlock() { super(Properties.of().strength(3.5f, 6).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK)); }
        @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
        @Override public VoxelShape getCollisionShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) { return FLOOR; }
        @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Tank(pos, state); }
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
            return level.isClientSide ? null : createTickerHelper(type, TANK.get(), Tank::tick);
        }

        @Override public InteractionResult use(BlockState state, Level l, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit) {
            if (player.isSpectator() || hand != InteractionHand.MAIN_HAND) return InteractionResult.PASS;
            if (player instanceof ServerPlayer server && l.getBlockEntity(pos) instanceof Tank t) {
                if (t.running()) server.displayClientMessage(message("busy"), true);
                else NetworkHooks.openScreen(server, new SimpleMenuProvider((id, inv, p) -> new Menu(id, inv, pos, t),
                    Component.translatable("block.xgeneration.implant_chamber")), pos);
            }
            return InteractionResult.sidedSuccess(l.isClientSide);
        }
        @Override public void onRemove(BlockState old, Level level, BlockPos pos, BlockState next, boolean moving) {
            if (!old.is(next.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof Tank tank)
                Containers.dropContents(level, pos, tank.inventory);
            super.onRemove(old, level, pos, next, moving);
        }
    }

    public static final class Tank extends BlockEntity {
        final SimpleContainer inventory = new SimpleContainer(SLOT_COUNT);
        private int ticks, water, fillDelay;
        private UUID patient;
        Tank(BlockPos pos, BlockState state) {
            super(TANK.get(), pos, state);
            inventory.addListener(c -> setChanged());
        }
        boolean running() { return patient != null; }
        boolean ready() {
            return water >= CAPACITY && FeralImplants.valid(inventory.getItem(0))
                && inventory.getItem(0).getCount() >= METAL;
        }
        private void fillWater() {
            if (water >= CAPACITY) return;
            if (fillDelay > 0) { fillDelay--; return; }
            var input = inventory.getItem(WATER_SLOT);
            if (input.isEmpty() || input.is(Items.BUCKET)) return;
            var transfer = ChamberWater.drain(input, CAPACITY - water);
            if (transfer == null) return;
            water += transfer.amount();
            inventory.setItem(WATER_SLOT, transfer.container());
            fillDelay = 7;
            setChanged();
        }
        boolean begin(ServerPlayer p) {
            if (running()) return deny(p, "busy");
            if (!FeralImplants.hasPower(p)) return deny(p, "no_gene");
            if (FeralImplants.material(p) != null) return deny(p, "locked");
            if (!ready()) return deny(p, "missing");
            double x = worldPosition.getX() + .5, y = worldPosition.getY() + .125, z = worldPosition.getZ() + .5;
            if (p.isPassenger() || p.isSleeping() || !p.isAlive() || !p.level().noCollision(p,
                p.getDimensions(net.minecraft.world.entity.Pose.STANDING).makeBoundingBox(x, y, z))) return deny(p, "obstructed");
            patient = p.getUUID();
            ticks = 0;
            p.closeContainer();
            p.connection.teleport(x,y,z,p.getYRot(),p.getXRot());
            p.setDeltaMovement(0,0,0);
            p.displayClientMessage(message("started"), true);
            return true;
        }
        private static boolean deny(ServerPlayer player, String id) {
            player.displayClientMessage(message(id), true);
            return false;
        }
        private static void tick(Level level, BlockPos pos, BlockState state, Tank tank) {
            if (!(level instanceof ServerLevel server)) return;
            if (!tank.running()) { tank.fillWater(); return; }
            var p = server.getPlayerByUUID(tank.patient);
            if (!(p instanceof ServerPlayer player) || !player.isAlive() || player.isSpectator()
                || !FeralImplants.hasPower(player) || FeralImplants.material(player) != null || !tank.ready()
                || Math.abs(player.getY() - pos.getY() - .125) > .65
                || Math.abs(player.getX() - pos.getX() - .5) > .47 || Math.abs(player.getZ() - pos.getZ() - .5) > .47) {
                tank.patient = null;
                if (p instanceof ServerPlayer sp) sp.displayClientMessage(message("cancelled"), true);
                return;
            }
            if (++tank.ticks % 5 == 0)
                server.sendParticles(ParticleTypes.BUBBLE_POP, pos.getX()+.5, pos.getY()+.85, pos.getZ()+.5, 10, .25,.45,.25,.04);
            if (tank.ticks < TIME) return;
            var ingot = tank.inventory.getItem(0);
            if (FeralImplants.implant(player, ingot)) {
                var id = FeralImplants.material(player);
                var materialName = FeralImplants.vibranium(id)
                    ? Component.translatable("material.xgeneration.vibranium") : ingot.getHoverName().copy();
                tank.inventory.removeItem(0, METAL);
                tank.water = 0;
                tank.fillDelay = 0;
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
        }
        @Override public void load(CompoundTag tag) {
            super.load(tag);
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
        }
        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putInt("WaterMb", water);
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
                        : FeralImplants.material(invPlayer) != null ? 2 : tank.ready() ? 3 : 0;
                }
                @Override public void set(int data) { mode=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return water(); }
                @Override public void set(int data) { water=data; }
            });
        }
        private int mode, water;
        int mode() { return mode; }
        int water() { return tank == null ? water : tank.water; }
        private boolean busy() { return tank == null ? mode == 4 : tank.running(); }
        @Override public boolean stillValid(Player p) {
            return !p.isSpectator() && (tank == null || p.level().getBlockEntity(pos) == tank
                && stillValid(ContainerLevelAccess.create(p.level(), pos), p, BLOCK.get()));
        }
        @Override public boolean clickMenuButton(Player p, int id) {
            return id == BEGIN && tank != null && p instanceof ServerPlayer sp && stillValid(p) && tank.begin(sp);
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
