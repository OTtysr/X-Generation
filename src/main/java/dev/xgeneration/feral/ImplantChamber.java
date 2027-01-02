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
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

public final class ImplantChamber {
    public static final int METAL = 8, WATER = 4;
    static final int FILL_TICKS = 45, TIME = 125, DRAIN_TICKS = 30;
    public static final int TOTAL_TICKS = FILL_TICKS + TIME + DRAIN_TICKS;
    static final int DEADPOOL_FILL = 60, DEADPOOL_TIME = 480, DEADPOOL_DRAIN = 60;
    public static final int DEADPOOL_TOTAL_TICKS = DEADPOOL_FILL + DEADPOOL_TIME + DEADPOOL_DRAIN;
    static final int ENERGY_CAPACITY = 16_000, ENERGY_INPUT = 256, ENERGY_PER_TICK = 40;
    public static final int SURGERY_FE = TOTAL_TICKS * ENERGY_PER_TICK;

    /** 判定状态效果是否属于会对玩家造成伤害的负面效果（兼容原版剧毒、瞬间伤害、凋零及任意 MOD 伤害类药水）。 */
    static boolean isDamagingEffect(net.minecraft.world.effect.MobEffect effect) {
        if (effect == null || effect == net.minecraft.world.effect.MobEffects.HUNGER) return false;
        if (effect == net.minecraft.world.effect.MobEffects.POISON
            || effect == net.minecraft.world.effect.MobEffects.HARM
            || effect == net.minecraft.world.effect.MobEffects.WITHER) return true;
        if (effect.getCategory() != net.minecraft.world.effect.MobEffectCategory.HARMFUL) return false;
        if (effect.isInstantenous()) return true;
        for (int t = 1; t <= 60; t++) {
            if (effect.isDurationEffectTick(t, 0)) return true;
        }
        return false;
    }

    /** 判定物品是否为含伤害类效果的药水（用于死侍癌症改造手术）。 */
    static boolean isHarmfulPotion(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        for (var inst : net.minecraft.world.item.alchemy.PotionUtils.getMobEffects(stack)) {
            if (isDamagingEffect(inst.getEffect())) return true;
        }
        return false;
    }

    private static @Nullable ResourceLocation primaryHarmEffectId(ItemStack stack) {
        for (var inst : net.minecraft.world.item.alchemy.PotionUtils.getMobEffects(stack)) {
            if (isDamagingEffect(inst.getEffect())) {
                return ForgeRegistries.MOB_EFFECTS.getKey(inst.getEffect());
            }
        }
        return null;
    }

    /** 判定物品是否为含有效因子的基因因子血清瓶。 */
    static boolean isSerumBottle(ItemStack stack) {
        return dev.xgeneration.genetics.BloodSyringe.isSerum(stack)
            && dev.xgeneration.genetics.BloodSyringe.serumLiquidMb(stack) > 0;
    }

    /** 死侍改造手术成功率（大概率失败死亡：约 22%~45%，随自愈因子略微提高存活率）。 */
    public static float deadpoolSuccessChance(int healFactor) {
        return dev.xgeneration.deadpool.Deadpool.surgerySuccessChance(healFactor);
    }
    static final int SLOT_COUNT = 2, WATER_SLOT = 1;
    public static final int CAPACITY = WATER * ChamberWater.BUCKET;
    static final int POUR_PER_TICK=50, DRAIN_PER_TICK=120, POISON_MB=500, POISON_SAFE_MB=1000;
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
        private static final VoxelShape FLOOR = box(0,0,0,16,3,16);
        private static final VoxelShape LID = box(0,10,0,16,16,16);
        private static final VoxelShape NORTH = box(0,0,0,16,16,1.5);
        private static final VoxelShape SOUTH = box(0,0,14.5,16,16,16);
        private static final VoxelShape EAST = box(14.5,0,0,16,16,16);
        private static final VoxelShape WEST = box(0,0,0,1.5,16,16);
        private static final VoxelShape CLOSED = Shapes.or(NORTH,SOUTH,EAST,WEST);

        ChamberBlock() {
            super(Properties.of().strength(3.5f, 6).sound(SoundType.METAL).noOcclusion().pushReaction(PushReaction.BLOCK));
            registerDefaultState(stateDefinition.any().setValue(SECTION, 0).setValue(OPEN, false).setValue(FACING, Direction.NORTH));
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
                if (!section(level.getBlockState(pos),n) || level.getBlockState(pos).getValue(OPEN)!=state.getValue(OPEN))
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
        static void hatch(Level level,BlockPos base,boolean open) {
            boolean changed=false;
            for (int n=0;n<3;n++) {
                var pos=base.above(n);
                var state=level.getBlockState(pos);
                if (section(state,n) && state.getValue(OPEN)!=open) {
                    level.setBlockAndUpdate(pos,state.setValue(OPEN,open));
                    changed=true;
                }
            }
            if (changed) level.playSound(null,base,open?SoundEvents.IRON_TRAPDOOR_OPEN:SoundEvents.IRON_TRAPDOOR_CLOSE,
                SoundSource.BLOCKS,.8f,.88f);
        }
        @Override public RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
        @Override public VoxelShape getShape(BlockState s, BlockGetter l, BlockPos p, CollisionContext c) {
            VoxelShape walls=!s.getValue(OPEN) ? CLOSED : switch(s.getValue(FACING)) {
                case NORTH -> Shapes.or(SOUTH,EAST,WEST);
                case SOUTH -> Shapes.or(NORTH,EAST,WEST);
                case EAST -> Shapes.or(NORTH,SOUTH,WEST);
                default -> Shapes.or(NORTH,SOUTH,EAST);
            };
            return switch(s.getValue(SECTION)) {
                case 0 -> Shapes.or(FLOOR,walls);
                case 2 -> Shapes.or(LID,walls);
                default -> walls;
            };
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
                var base = pos.below(state.getValue(SECTION));
                if (!(level.getBlockEntity(base) instanceof Tank t)) return InteractionResult.PASS;
                if (!assemble(level,base,level.getBlockState(base))) {
                    sp.displayClientMessage(message("headroom"),true);
                } else if (state.getValue(SECTION)==2) {
                    NetworkHooks.openScreen(sp,new SimpleMenuProvider((id, inv, p) -> new Menu(id,inv,base,t),
                        Component.translatable("block.xgeneration.implant_chamber")),base);
                } else if (!t.running()) {
                    boolean open=closed(level,base);
                    if (!open && t.occupied(null)) sp.displayClientMessage(message("busy"),true);
                    else hatch(level,base,open);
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


    static final float WATER_FLOOR=.25f, WATER_FULL=2.15f;

    // One waterline for the renderer, camera and Forge breathing. No fluid escapes the casing.
    public static double waterDepth(Level level, double x, double y, double z) {
        if (!BLOCK.isPresent()) return 0;
        var pos=BlockPos.containing(x,y,z);
        var state=level.getBlockState(pos);
        if (!state.is(BLOCK.get()) || state.getValue(ChamberBlock.OPEN)
                || Math.abs(x-pos.getX()-.5)>.398 || Math.abs(z-pos.getZ()-.5)>.398) return 0;
        var base=pos.below(state.getValue(ChamberBlock.SECTION));
        if (!(level.getBlockEntity(base) instanceof Tank tank)) return 0;
        float fill=tank.visualWater(0);
        return fill>0 ? Math.max(0,base.getY()+WATER_FLOOR+(WATER_FULL-WATER_FLOOR)*fill-y) : 0;
    }

    /** 若玩家正处于实验舱密闭实验过程中，返回该实验舱底部方块坐标，否则返回 {@code null}。 */
    public static @Nullable BlockPos activeChamberBase(Player player) {
        if (player == null || !BLOCK.isPresent()) return null;
        var level = player.level();
        var pos = player.blockPosition();
        var state = level.getBlockState(pos);
        if (!state.is(BLOCK.get()) || state.getValue(ChamberBlock.OPEN)) return null;
        var base = pos.below(state.getValue(ChamberBlock.SECTION));
        if (!(level.getBlockEntity(base) instanceof Tank tank)) return null;
        return player.getUUID().equals(tank.patient) ? base : null;
    }

    public static final class Tank extends BlockEntity {
        final SimpleContainer inventory = new SimpleContainer(SLOT_COUNT);
        private int ticks, water, queuedWater;
        private int serumMb, wasteMb, poisonMb;
        private int harmColor = 0x4E9331;
        private @Nullable ResourceLocation harmEffectId;
        private final java.util.LinkedHashMap<String, Integer> harmPotions = new java.util.LinkedHashMap<>();
        private boolean deadpoolCycle, draining;
        private int fluidColor;
        private final int[] serumFactors = new int[4];
        private int suffocationHits, shockHits;
        private UUID patient, reserved;
        private long deadline;
        private boolean reopenOnLoad;
        private final dev.xgeneration.LinearMachineEnergy reservoir = new dev.xgeneration.LinearMachineEnergy(ENERGY_CAPACITY,
            () -> !isRemoved() && level != null && !level.isClientSide, () -> level.getGameTime(), this::setChanged);
        private LazyOptional<IEnergyStorage> energyCapability = LazyOptional.of(() -> reservoir);
        private long visualStart = -1;
        private boolean doorInit, lastDoorOpen;
        private long doorStartTick = -1000L;
        private float doorStartVal;
        Tank(BlockPos pos, BlockState state) {
            super(TANK.get(), pos, state);
            inventory.addListener(c -> setChanged());
        }
        /** 客户端平滑开门进度（0.0 = 紧闭，1.0 = 完全打开，14 刻缓动过渡）。 */
        float doorOpenFraction(float partial) {
            boolean open = getBlockState().getValue(ChamberBlock.OPEN);
            if (level == null) return open ? 1.0F : 0.0F;
            long now = level.getGameTime();
            if (!doorInit) {
                doorInit = true;
                lastDoorOpen = open;
                doorStartVal = open ? 1.0F : 0.0F;
                doorStartTick = now - 100L;
                return doorStartVal;
            }
            if (open != lastDoorOpen) {
                float cur = evalDoor(now, partial);
                lastDoorOpen = open;
                doorStartVal = cur;
                doorStartTick = now;
            }
            return evalDoor(now, partial);
        }
        private float evalDoor(long now, float partial) {
            float target = lastDoorOpen ? 1.0F : 0.0F;
            float elapsed = (now - doorStartTick) + partial;
            float t = Mth.clamp(elapsed / 14.0F, 0.0F, 1.0F);
            float ease = t * t * (3.0F - 2.0F * t);
            return Mth.lerp(ease, doorStartVal, target);
        }
        int fluidColor() { return hasDeadpoolMix() && water > 0 ? fluidColor : 0; }
        boolean hasDeadpoolMix() { return serumMb > 0 || wasteMb > 0 || poisonMb > 0; }
        int serumMb() { return serumMb; }
        int wasteMb() { return wasteMb; }
        int poisonMb() { return poisonMb; }
        int serumFactor(int i) { return i >= 0 && i < 4 ? serumFactors[i] : 0; }
        java.util.Map<String, Integer> harmPotions() { return java.util.Collections.unmodifiableMap(harmPotions); }
        // Power enters at the foot of the chamber.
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


        boolean running() { return patient != null || reserved != null; }
        boolean ready() {
            return !draining && !hasDeadpoolMix() && water >= CAPACITY && FeralImplants.valid(inventory.getItem(0))
                && inventory.getItem(0).getCount() >= METAL;
        }
        boolean deadpoolReady() {
            return !draining && water >= CAPACITY && serumMb > 0 && poisonMb > 0;
        }
        private void clearSerum() {
            serumMb = 0;
            wasteMb = 0;
            poisonMb = 0;
            harmColor = 0x4E9331;
            harmEffectId = null;
            harmPotions.clear();
            fluidColor = 0;
            java.util.Arrays.fill(serumFactors, 0);
        }
        void drainAll() {
            if (running() || draining) return;
            if (water <= 0 && queuedWater <= 0 && !hasDeadpoolMix()) return;
            queuedWater = 0;
            if (water <= 0) {
                clearSerum();
                setChanged();
                if (level instanceof ServerLevel server) {
                    var st = getBlockState();
                    server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
                }
                return;
            }
            draining = true;
            setChanged();
            if (level instanceof ServerLevel server) {
                server.playSound(null, worldPosition, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, .50f, 1.0f);
            }
        }
        private void recomputeFluidColor() {
            if (serumMb <= 0 && wasteMb <= 0 && poisonMb <= 0) { fluidColor = 0; return; }
            int plain = Math.max(0, (water + queuedWater) - serumMb - wasteMb - poisonMb);
            int total = serumMb + wasteMb + poisonMb + plain;
            if (total <= 0) { fluidColor = 0; return; }
            int sc = dev.xgeneration.genetics.BloodSyringe.blendFactorColor(serumFactors);
            int wsc = 0x6E6A58;
            int pc = harmColor;
            int wc = 0x5292C6;
            int r = (((sc >> 16) & 255) * serumMb + ((wsc >> 16) & 255) * wasteMb + ((pc >> 16) & 255) * poisonMb + ((wc >> 16) & 255) * plain) / total;
            int g = (((sc >> 8) & 255) * serumMb + ((wsc >> 8) & 255) * wasteMb + ((pc >> 8) & 255) * poisonMb + ((wc >> 8) & 255) * plain) / total;
            int b = ((sc & 255) * serumMb + (wsc & 255) * wasteMb + (pc & 255) * poisonMb + (wc & 255) * plain) / total;
            fluidColor = (Math.min(255, r) << 16) | (Math.min(255, g) << 8) | Math.min(255, b);
        }
        private void fillWater() {
            if (draining) {
                int drop = Math.min(DRAIN_PER_TICK, water);
                if (drop > 0) {
                    int prev = water;
                    water -= drop;
                    if (prev > 0 && water > 0) {
                        float ratio = water / (float) prev;
                        serumMb = Math.round(serumMb * ratio);
                        wasteMb = Math.round(wasteMb * ratio);
                        poisonMb = Math.round(poisonMb * ratio);
                    }
                    if (level instanceof ServerLevel server && (water == 0 || level.getGameTime() % 6 == 0)) {
                        float pitch = 0.95f + 0.30f * (1.0f - water / (float) CAPACITY);
                        server.playSound(null, worldPosition, SoundEvents.BUCKET_EMPTY, SoundSource.BLOCKS, .22f, pitch);
                    }
                }
                if (water <= 0) {
                    water = 0;
                    draining = false;
                    clearSerum();
                    if (level instanceof ServerLevel server) {
                        var st = getBlockState();
                        server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
                    }
                }
                setChanged();
                return;
            }
            if (water >= CAPACITY) return;
            if(queuedWater==0){
                var input=inventory.getItem(WATER_SLOT);
                if(input.isEmpty()||input.is(Items.BUCKET)||input.is(Items.GLASS_BOTTLE))return;
                if(isSerumBottle(input)){
                    int mb = Math.min(CAPACITY - water, dev.xgeneration.genetics.BloodSyringe.serumLiquidMb(input));
                    if(mb <= 0) return;
                    int[] f = dev.xgeneration.genetics.BloodSyringe.serumFactors(input);
                    int beforeSum = 0, rawSum = 0;
                    for (int i = 0; i < 4; i++) {
                        beforeSum += serumFactors[i];
                        rawSum += serumFactors[i] + Math.round(f[i] * 0.50F);
                    }
                    int[] mixed = dev.xgeneration.deadpool.Deadpool.mixSerumFactors(serumFactors, f);
                    int gained = 0;
                    for (int i = 0; i < 4; i++) gained += Math.max(0, mixed[i] - serumFactors[i]);
                    int expectedGain = Math.max(1, rawSum - beforeSum);
                    float absorbRatio = Math.min(1.0F, gained / (float) expectedGain);
                    int effMb = Math.round(mb * absorbRatio);
                    int overflowMb = mb - effMb;
                    System.arraycopy(mixed, 0, serumFactors, 0, 4);
                    serumMb += effMb;
                    wasteMb += overflowMb;
                    queuedWater = mb;
                    recomputeFluidColor();
                    inventory.setItem(WATER_SLOT, new ItemStack(Items.GLASS_BOTTLE));
                    setChanged();
                    if (level instanceof ServerLevel server) {
                        var st = getBlockState();
                        server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
                    }
                }else if(isHarmfulPotion(input)){
                    int mb = Math.min(CAPACITY - water, POISON_MB);
                    if(mb <= 0) return;
                    int pColor = net.minecraft.world.item.alchemy.PotionUtils.getColor(input) & 0xFFFFFF;
                    if (poisonMb <= 0) {
                        harmColor = pColor;
                    } else {
                        int nextTotal = poisonMb + mb;
                        int hr = (((harmColor >> 16) & 255) * poisonMb + ((pColor >> 16) & 255) * mb) / nextTotal;
                        int hg = (((harmColor >> 8) & 255) * poisonMb + ((pColor >> 8) & 255) * mb) / nextTotal;
                        int hb = ((harmColor & 255) * poisonMb + (pColor & 255) * mb) / nextTotal;
                        harmColor = (Math.min(255, hr) << 16) | (Math.min(255, hg) << 8) | Math.min(255, hb);
                    }
                    var eid = primaryHarmEffectId(input);
                    if (eid != null) {
                        harmEffectId = eid;
                        harmPotions.merge(eid.toString(), mb, Integer::sum);
                    }
                    poisonMb += mb;
                    queuedWater = mb;
                    recomputeFluidColor();
                    inventory.setItem(WATER_SLOT, new ItemStack(Items.GLASS_BOTTLE));
                    setChanged();
                    if (level instanceof ServerLevel server) {
                        var st = getBlockState();
                        server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
                    }
                }else{
                    var transfer=ChamberWater.drain(input,CAPACITY-water);
                    if(transfer==null)return;
                    if(water == 0) clearSerum();
                    queuedWater=transfer.amount();
                    recomputeFluidColor();
                    inventory.setItem(WATER_SLOT,transfer.container());
                    if (hasDeadpoolMix() && level instanceof ServerLevel server) {
                        var st = getBlockState();
                        server.sendBlockUpdated(worldPosition, st, st, Block.UPDATE_CLIENTS);
                    }
                }
            }
            int pour=Math.min(POUR_PER_TICK,queuedWater);
            queuedWater-=pour;
            water+=pour;
            setChanged();
        }

        boolean inside(Player p) {
            var bb=p.getBoundingBox();
            double x=worldPosition.getX(),y=worldPosition.getY(),z=worldPosition.getZ();
            return p.level()==level && bb.minX>=x+.09374 && bb.maxX<=x+.90626
                && bb.minZ>=z+.09374 && bb.maxZ<=z+.90626 && bb.minY>=y+.18 && bb.maxY<=y+2.625;
        }

        boolean occupied(@Nullable Player allowed) {
            return !level.getEntitiesOfClass(LivingEntity.class,new AABB(worldPosition).expandTowards(0,2,0),
                e -> e!=allowed && e.isAlive() && !e.isSpectator()).isEmpty();
        }

        boolean reserve(ServerPlayer p) {
            if (running() || !p.isAlive()) return false;
            if (inside(p)) return deny(p,"busy");
            boolean wantDeadpool = hasDeadpoolMix();
            if (wantDeadpool) {
                if (!dev.xgeneration.deadpool.DeadpoolIllness.hasCancer(p)) return deny(p, "need_cancer");
                if (dev.xgeneration.deadpool.Deadpool.powered(p)) return deny(p, "already_deadpool");
                if (!deadpoolReady()) return deny(p, "missing_deadpool");
                if (!powered()) return deny(p, "no_power");
                deadpoolCycle = true;
                suffocationHits = 0;
                shockHits = 0;
                ChamberBlock.hatch(level, worldPosition, true);
                reserved = p.getUUID();
                deadline = level.getGameTime() + DEADPOOL_TOTAL_TICKS;
                syncWaterVisual(-1);
                return true;
            }
            if (!FeralImplants.hasPower(p)) return deny(p,"no_gene");
            if (FeralImplants.material(p)!=null) return deny(p,"locked");
            if (!ready()) return deny(p,"missing");
            if (!powered()) return deny(p,"no_power");
            deadpoolCycle = false;
            ChamberBlock.hatch(level,worldPosition,true);
            reserved=p.getUUID();
            deadline=level.getGameTime()+TOTAL_TICKS;
            syncWaterVisual(-1);
            return true;
        }

        int secondsLeft() {
            if (level==null) return 0;
            return (int)Math.max(0,Math.min(35,(deadline-level.getGameTime()+19)/20));
        }

        void enter(ServerPlayer p) {
            reserved=null;
            patient=p.getUUID();
            ticks=0;
            suffocationHits=0;
            shockHits=0;
            deadline=level.getGameTime()+(deadpoolCycle?DEADPOOL_TOTAL_TICKS:TOTAL_TICKS);
            double cx = worldPosition.getX() + 0.5, cy = worldPosition.getY() + 0.19, cz = worldPosition.getZ() + 0.5;
            float outYaw = getBlockState().getValue(ChamberBlock.FACING).toYRot();
            p.setDeltaMovement(0.0, 0.0, 0.0);
            p.connection.teleport(cx, cy, cz, outYaw, 0.0F);
            ChamberBlock.hatch(level,worldPosition,false);
            syncWaterVisual(level.getGameTime());
            level.playSound(null,worldPosition,SoundEvents.BUCKET_EMPTY,SoundSource.BLOCKS,.6f,.8f);
        }

        void release() {
            if (deadpoolCycle && patient != null && level instanceof ServerLevel server
                    && server.getPlayerByUUID(patient) instanceof ServerPlayer sp) {
                dev.xgeneration.deadpool.Deadpool.clearSurgeryProgress(sp);
            }
            patient=null;
            reserved=null;
            deadline=0;
            deadpoolCycle=false;
            suffocationHits=0;
            shockHits=0;
            syncWaterVisual(-1);
            ChamberBlock.hatch(level,worldPosition,true);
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
            int remaining=(int)(tank.deadline-level.getGameTime());
            if (tank.reserved!=null) {
                var owner=server.getPlayerByUUID(tank.reserved) instanceof ServerPlayer sp ? sp : null;
                if (remaining<=0 || owner==null || !owner.isAlive() || owner.isSpectator()) {
                    tank.release();
                    if (owner!=null) owner.displayClientMessage(message("cancelled"),true);
                } else if (!owner.isPassenger() && !owner.isSleeping() && tank.inside(owner) && !tank.occupied(owner)) {
                    tank.enter(owner);
                }
                return;
            }
            var player=server.getPlayerByUUID(tank.patient) instanceof ServerPlayer sp ? sp : null;
            if (player==null || !player.isAlive() || player.isSpectator()
                    || !tank.inside(player) || !ChamberBlock.closed(server,pos)) {
                if (tank.deadpoolCycle && player != null && !player.isAlive()) {
                    // 手术中途因窒息/电击/药水伤害死亡，同样视为改造失败：清除癌症并留下 3 天后遗症
                    dev.xgeneration.deadpool.Deadpool.clearSurgeryProgress(player);
                    dev.xgeneration.deadpool.DeadpoolIllness.clearCancer(player);
                    dev.xgeneration.deadpool.DeadpoolIllness.applySequela(player);
                    tank.water = 0;
                    tank.queuedWater = 0;
                    tank.clearSerum();
                    tank.setChanged();
                } else if (!tank.deadpoolCycle && player != null && !player.isAlive()) {
                    // 金刚狼金属注入实验中途撑不住死亡：同样消耗本次投入的金属锭与储水
                    tank.inventory.removeItem(0, METAL);
                    tank.water = 0;
                    tank.queuedWater = 0;
                    tank.setChanged();
                } else if (player!=null) {
                    player.displayClientMessage(message("cancelled"),true);
                }
                tank.release();
                return;
            }
            // 实验进行中：将受试者牢牢固定在实验舱正中央，无法移动或跳跃
            double cx = pos.getX() + 0.5, cy = pos.getY() + 0.19, cz = pos.getZ() + 0.5;
            player.setDeltaMovement(0.0, 0.0, 0.0);
            player.fallDistance = 0.0F;
            player.setSprinting(false);
            if (player.distanceToSqr(cx, cy, cz) > 0.0025) {
                player.connection.teleport(cx, cy, cz, player.getYRot(), player.getXRot());
            }
            if (tank.deadpoolCycle) {
                int total = DEADPOOL_TOTAL_TICKS;
                int elapsed = Math.min(total, Math.max(0, total - Math.max(0, remaining)));
                int energyStep = Math.max(0, (elapsed * SURGERY_FE / total) - (tank.ticks * SURGERY_FE / total));
                if (!dev.xgeneration.deadpool.DeadpoolIllness.hasCancer(player)
                        || dev.xgeneration.deadpool.Deadpool.powered(player)
                        || !tank.deadpoolReady()
                        || (energyStep > 0 && !tank.reservoir.spendTick(energyStep))) {
                    player.displayClientMessage(message("cancelled"), true);
                    tank.release();
                    return;
                }
                if (tank.ticks < DEADPOOL_FILL + DEADPOOL_TIME && elapsed >= DEADPOOL_FILL + DEADPOOL_TIME) {
                    server.playSound(null, pos, SoundEvents.BUCKET_FILL, SoundSource.BLOCKS, .65f, .83f);
                }
                tank.ticks = elapsed;
                float fill = deadpoolWaterFraction(elapsed);
                if (elapsed % 5 == 0 && fill > .05f) {
                    server.sendParticles(ParticleTypes.BUBBLE_POP, pos.getX() + .5, .25 + fill * 1.9 + pos.getY(), pos.getZ() + .5,
                        10, .25, .08, .23, .03);
                }
                // 折磨阶段：持续触发窒息、高压电击与药水伤害，同时舱内基因因子随进度逐步生效
                if (elapsed >= DEADPOOL_FILL && elapsed < DEADPOOL_FILL + DEADPOOL_TIME) {
                    float progress = Mth.clamp((elapsed - DEADPOOL_FILL) / (float) DEADPOOL_TIME, 0.0F, 1.0F);
                    if ((elapsed - DEADPOOL_FILL) % 10 == 0) {
                        dev.xgeneration.deadpool.Deadpool.applySurgeryProgress(player, tank.serumFactors, progress);
                    }
                    int plainWater = Math.max(0, tank.water - tank.serumMb - tank.wasteMb - tank.poisonMb);
                    float dmgScale = dev.xgeneration.deadpool.Deadpool.surgeryDamageScale(plainWater, tank.poisonMb);
                    player.setAirSupply(0);
                    if ((elapsed - DEADPOOL_FILL) % 35 == 10) {
                        tank.suffocationHits++;
                        float drownDmg = Math.max(0.4F, 1.5F * dmgScale);
                        if (tank.poisonMb > POISON_SAFE_MB || player.getHealth() > 2.0F) {
                            player.hurt(server.damageSources().drown(), drownDmg);
                        }
                        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.DARKNESS, 45, 0, false, false));
                        player.displayClientMessage(message("deadpool_suffocate"), true);
                    }
                    if (elapsed >= DEADPOOL_FILL + 80 && (elapsed - DEADPOOL_FILL) % 50 == 25) {
                        tank.shockHits++;
                        float shockDmg = Math.max(0.4F, 1.5F * dmgScale);
                        if (tank.poisonMb > POISON_SAFE_MB || player.getHealth() > 2.0F) {
                            player.hurt(server.damageSources().lightningBolt(), shockDmg);
                        }
                        server.sendParticles(ParticleTypes.ELECTRIC_SPARK, pos.getX() + .5, pos.getY() + 1.15, pos.getZ() + .5,
                            26, .28, .65, .28, .18);
                        server.playSound(null, pos, SoundEvents.LIGHTNING_BOLT_IMPACT, SoundSource.BLOCKS, .45f, 1.45f);
                        player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.CONFUSION, 65, 0, false, false));
                        player.displayClientMessage(message("deadpool_shock"), true);
                    }
                    // 伤害药水刺激脉冲：提高最终觉醒率，但显著加重手术过程中的创伤（普通水可缓冲）
                    if (tank.poisonMb > 0 && (elapsed - DEADPOOL_FILL) % 45 == 18) {
                        float harmDmg = Math.max(0.35F, (0.75F + 1.35F * Math.min(1.0F, tank.poisonMb / 2000.0F)) * dmgScale);
                        if (tank.poisonMb > POISON_SAFE_MB || player.getHealth() > 2.0F) {
                            player.hurt(server.damageSources().magic(), harmDmg);
                        }
                        var eff = tank.harmEffectId != null ? ForgeRegistries.MOB_EFFECTS.getValue(tank.harmEffectId) : null;
                        if (eff != null && !eff.isInstantenous()) {
                            int amp = tank.poisonMb >= 2500 ? 1 : 0;
                            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(eff, 50, amp, false, true));
                        }
                        if (tank.poisonMb > POISON_SAFE_MB) {
                            player.displayClientMessage(message("deadpool_overdose"), true);
                        }
                    }
                }
                if (elapsed < total) return;
                // 手术终点：消耗舱内基因血清与剧毒药水混合液，按高失败率判定死侍觉醒或死亡。
                int[] injected = tank.serumFactors.clone();
                int usedPoison = tank.poisonMb;
                boolean qualified = tank.suffocationHits >= 3 && tank.shockHits >= 3;
                boolean survived = qualified && server.random.nextFloat()
                    < dev.xgeneration.deadpool.Deadpool.surgerySuccessChance(injected[0], usedPoison);
                tank.water = 0;
                tank.queuedWater = 0;
                tank.clearSerum();
                tank.setChanged();
                tank.release();
                if (survived) {
                    dev.xgeneration.deadpool.DeadpoolIllness.clearCancer(player);
                    net.threetag.palladium.power.SuperpowerUtil.addSuperpower(player, dev.xgeneration.deadpool.Deadpool.ID);
                    dev.xgeneration.deadpool.Deadpool.applySerumFactors(player, injected);
                    player.setHealth(player.getMaxHealth());
                    server.playSound(null, pos, SoundEvents.TOTEM_USE, SoundSource.BLOCKS, .75f, 1.05f);
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 70, 15));
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(
                        Component.translatable("message.xgeneration.implant.deadpool_factors",
                            injected[0], injected[1], injected[2], injected[3]).withStyle(net.minecraft.ChatFormatting.GRAY)));
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(
                        message("deadpool_success").copy().withStyle(net.minecraft.ChatFormatting.RED, net.minecraft.ChatFormatting.BOLD)));
                } else {
                    dev.xgeneration.deadpool.Deadpool.clearSurgeryProgress(player);
                    dev.xgeneration.deadpool.DeadpoolIllness.clearCancer(player);
                    dev.xgeneration.deadpool.DeadpoolIllness.applySequela(player);
                    server.playSound(null, pos, SoundEvents.WITHER_DEATH, SoundSource.BLOCKS, .6f, 1.2f);
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket(5, 70, 15));
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket(
                        message("deadpool_sequela").copy().withStyle(net.minecraft.ChatFormatting.GRAY)));
                    player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket(
                        message("deadpool_failed").copy().withStyle(net.minecraft.ChatFormatting.DARK_RED, net.minecraft.ChatFormatting.BOLD)));
                    player.hurt(server.damageSources().genericKill(), Float.MAX_VALUE);
                }
                return;
            }
            int duration=(int)Math.max(1,tank.deadline-tank.visualStart);
            int elapsed=TOTAL_TICKS-Math.max(0,remaining)*TOTAL_TICKS/duration;
            int cost=(elapsed-tank.ticks)*ENERGY_PER_TICK;
            if (!FeralImplants.hasPower(player) || FeralImplants.material(player)!=null || !tank.ready() || (cost>0 && !tank.reservoir.spendTick(cost))) {
                player.displayClientMessage(message("cancelled"),true);
                tank.release();
                return;
            }
            if (tank.ticks<FILL_TICKS+TIME && elapsed>=FILL_TICKS+TIME)
                server.playSound(null,pos,SoundEvents.BUCKET_FILL,SoundSource.BLOCKS,.65f,.83f);
            tank.ticks=elapsed;
            float fill=waterFraction(elapsed);
            if (elapsed % 5 == 0 && fill > .05f)
                server.sendParticles(ParticleTypes.BUBBLE_POP,pos.getX()+.5,.25+fill*1.9+pos.getY(),pos.getZ()+.5,
                    8,.25,.06,.23,.023);
            // 金属注入核心阶段：每 0.5 秒造成 3.5 点穿甲剧痛（共约 42 点，不按住自愈技能必死；持续按住自愈可扛过）
            if (elapsed >= FILL_TICKS && elapsed < FILL_TICKS + TIME && (elapsed - FILL_TICKS) % 10 == 5) {
                player.invulnerableTime = 0;
                player.hurt(server.damageSources().magic(), 3.5F);
                server.sendParticles(ParticleTypes.FLAME, pos.getX() + .5, pos.getY() + 1.15, pos.getZ() + .5,
                    12, .24, .55, .24, .03);
                server.sendParticles(ParticleTypes.ELECTRIC_SPARK, pos.getX() + .5, pos.getY() + 1.15, pos.getZ() + .5,
                    10, .24, .55, .24, .12);
                server.playSound(null, pos, SoundEvents.LAVA_EXTINGUISH, SoundSource.BLOCKS, .32f, 1.25f);
                if (player.getHealth() <= 8.0F) {
                    server.playSound(null, pos, SoundEvents.WARDEN_HEARTBEAT, SoundSource.PLAYERS, .65f, 1.15f);
                }
                player.displayClientMessage(message("feral_agony"), true);
            }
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
            tank.release();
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

        static float deadpoolWaterFraction(float age) {
            if (age<=0 || age>=DEADPOOL_TOTAL_TICKS) return 0;
            if (age<DEADPOOL_FILL) return age/DEADPOOL_FILL;
            if (age<DEADPOOL_FILL+DEADPOOL_TIME) return 1;
            return (DEADPOOL_TOTAL_TICKS-age)/DEADPOOL_DRAIN;
        }

        float visualWater(float partial) {
            if (visualStart<0 || level==null) return 0;
            if (deadpoolCycle) return deadpoolWaterFraction(level.getGameTime()-visualStart+partial);
            return waterFraction((level.getGameTime()-visualStart+partial)*TOTAL_TICKS/Math.max(1,deadline-visualStart));
        }

        @Override public CompoundTag getUpdateTag() {
            var tag=new CompoundTag();
            tag.putLong("Deadline",deadline);
            tag.putLong("VisualWaterStart",visualStart);
            tag.putBoolean("DeadpoolCycle",deadpoolCycle);
            tag.putInt("SerumMb",serumMb);
            tag.putInt("WasteMb",wasteMb);
            tag.putInt("PoisonMb",poisonMb);
            tag.putInt("FluidColor",fluidColor);
            tag.putInt("WaterMb",water);
            if(patient!=null)tag.putUUID("Patient",patient);
            if(!harmPotions.isEmpty()){
                var map=new CompoundTag();
                harmPotions.forEach(map::putInt);
                tag.put("HarmPotions",map);
            }
            return tag;
        }
        @Override public void handleUpdateTag(CompoundTag tag) {
            deadline=tag.getLong("Deadline");
            visualStart=tag.contains("VisualWaterStart")?tag.getLong("VisualWaterStart"):-1;
            deadpoolCycle=tag.getBoolean("DeadpoolCycle");
            serumMb=tag.getInt("SerumMb");
            wasteMb=tag.getInt("WasteMb");
            poisonMb=tag.getInt("PoisonMb");
            fluidColor=tag.getInt("FluidColor");
            if(tag.contains("WaterMb"))water=tag.getInt("WaterMb");
            patient=tag.hasUUID("Patient")?tag.getUUID("Patient"):null;
            harmPotions.clear();
            if(tag.contains("HarmPotions")){
                var map=tag.getCompound("HarmPotions");
                for(String k:map.getAllKeys()){
                    int v=map.getInt(k);
                    if(v>0)harmPotions.put(k,v);
                }
            }
        }
        @Override public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket() {
            return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
        }
        @Override public void onDataPacket(net.minecraft.network.Connection connection,
                net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket packet) {
            if (packet.getTag()!=null) handleUpdateTag(packet.getTag());
        }
        @Override public AABB getRenderBoundingBox() {
            return new AABB(worldPosition).expandTowards(0,2,0).inflate(0.55,0,0.55);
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
            int totalCap = water + queuedWater;
            serumMb = totalCap > 0 ? Mth.clamp(tag.getInt("SerumMb"), 0, totalCap) : 0;
            wasteMb = totalCap > 0 ? Mth.clamp(tag.getInt("WasteMb"), 0, Math.max(0, totalCap - serumMb)) : 0;
            poisonMb = totalCap > 0 ? Mth.clamp(tag.getInt("PoisonMb"), 0, Math.max(0, totalCap - serumMb - wasteMb)) : 0;
            harmColor = tag.contains("HarmColor") ? (tag.getInt("HarmColor") & 0xFFFFFF) : 0x4E9331;
            harmEffectId = tag.contains("HarmEffect") ? ResourceLocation.tryParse(tag.getString("HarmEffect")) : null;
            harmPotions.clear();
            if (poisonMb > 0) {
                if (tag.contains("HarmPotions")) {
                    var map = tag.getCompound("HarmPotions");
                    for (String k : map.getAllKeys()) {
                        int v = map.getInt(k);
                        if (v > 0) harmPotions.put(k, v);
                    }
                } else if (harmEffectId != null) {
                    harmPotions.put(harmEffectId.toString(), poisonMb);
                }
            }
            int[] savedFactors=tag.getIntArray("SerumFactors");
            for(int i=0;i<4;i++) serumFactors[i]=(serumMb>0 && i<savedFactors.length)?Mth.clamp(savedFactors[i],0,100):0;
            recomputeFluidColor();
        }
        @Override protected void saveAdditional(CompoundTag tag) {
            super.saveAdditional(tag);
            tag.putInt("WaterMb", water);
            if(queuedWater>0)tag.putInt("QueuedWaterMb",queuedWater);
            if(serumMb>0){
                tag.putInt("SerumMb",serumMb);
                tag.putIntArray("SerumFactors",serumFactors);
            }
            if(wasteMb>0)tag.putInt("WasteMb",wasteMb);
            if(poisonMb>0){
                tag.putInt("PoisonMb",poisonMb);
                tag.putInt("HarmColor",harmColor);
                if(harmEffectId!=null)tag.putString("HarmEffect",harmEffectId.toString());
                if(!harmPotions.isEmpty()){
                    var map=new CompoundTag();
                    harmPotions.forEach(map::putInt);
                    tag.put("HarmPotions",map);
                }
            }
            if(fluidColor!=0)tag.putInt("FluidColor",fluidColor);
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
                @Override public boolean mayPlace(ItemStack s) {
                    if (busy() || (tank != null && tank.draining) || water() >= CAPACITY) return false;
                    if (isSerumBottle(s) || isHarmfulPotion(s)) return true;
                    return ChamberWater.accepts(s, CAPACITY-water());
                }
                @Override public boolean mayPickup(Player p) { return !busy(); }
                @Override public int getMaxStackSize() { return 1; }
            });
            for (int y=0;y<3;y++) for (int x=0;x<9;x++) addSlot(new Slot(inv, 9+x+y*9, 8+x*18, 108+y*18));
            for (int x=0;x<9;x++) addSlot(new Slot(inv, x, 8+x*18, 166));
            addDataSlot(new DataSlot() {
                @Override public int get() {
                    if (tank == null) return mode;
                    if (tank.running()) return 4;
                    if (tank.hasDeadpoolMix()) {
                        if (!dev.xgeneration.deadpool.DeadpoolIllness.hasCancer(invPlayer)) return 6;
                        if (dev.xgeneration.deadpool.Deadpool.powered(invPlayer)) return 2;
                        if (!tank.powered()) return 5;
                        return tank.deadpoolReady() ? 3 : 0;
                    }
                    return !FeralImplants.hasPower(invPlayer) ? 1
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
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? seconds : tank.secondsLeft(); }
                @Override public void set(int data) { seconds=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? colorHi : ((tank.fluidColor() >> 12) & 0xFFF); }
                @Override public void set(int data) { colorHi=data & 0xFFF; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? colorLo : (tank.fluidColor() & 0xFFF); }
                @Override public void set(int data) { colorLo=data & 0xFFF; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? serumMb : tank.serumMb(); }
                @Override public void set(int data) { serumMb=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? wasteMb : tank.wasteMb(); }
                @Override public void set(int data) { wasteMb=data; }
            });
            addDataSlot(new DataSlot() {
                @Override public int get() { return tank==null ? poisonMb : tank.poisonMb(); }
                @Override public void set(int data) { poisonMb=data; }
            });
            for (int fi = 0; fi < 4; fi++) {
                final int idx = fi;
                addDataSlot(new DataSlot() {
                    @Override public int get() { return tank==null ? factors[idx] : tank.serumFactor(idx); }
                    @Override public void set(int data) { factors[idx]=data; }
                });
            }
        }
        private int mode, water, charge, seconds, colorHi, colorLo, serumMb, wasteMb, poisonMb;
        private final int[] factors = new int[4];
        BlockPos pos() { return pos; }
        int fluidColor() { return tank == null ? ((colorHi << 12) | colorLo) : tank.fluidColor(); }
        int serumMb() { return tank == null ? serumMb : tank.serumMb(); }
        int wasteMb() { return tank == null ? wasteMb : tank.wasteMb(); }
        int poisonMb() { return tank == null ? poisonMb : tank.poisonMb(); }
        int serumFactor(int i) { return tank == null ? (i >= 0 && i < 4 ? factors[i] : 0) : tank.serumFactor(i); }
        int secondsLeft() { return seconds; }
        int charge() { return tank == null ? charge : tank.charge(); }
        int mode() { return mode; }
        int water() { return tank == null ? water : tank.water; }
        private boolean busy() { return tank == null ? mode == 4 : tank.running(); }
        @Override public boolean stillValid(Player p) {
            return !p.isSpectator() && (tank == null || p.level().getBlockEntity(pos) == tank
                && stillValid(ContainerLevelAccess.create(p.level(), pos), p, BLOCK.get()));
        }
        @Override public boolean clickMenuButton(Player player,int id) {
            if (!(player instanceof ServerPlayer sp) || tank == null || !stillValid(sp)) return false;
            if (id == 0) return tank.reserve(sp);
            if (id == 1) { tank.drainAll(); return true; }
            return false;
        }

        @Override public ItemStack quickMoveStack(Player player, int index) {
            if (busy() || index < 0 || index >= slots.size()) return ItemStack.EMPTY;
            var slot = slots.get(index);
            if (!slot.hasItem() || !slot.mayPickup(player)) return ItemStack.EMPTY;
            var stack = slot.getItem();
            var copy = stack.copy();
            boolean moved = index < SLOT_COUNT ? moveItemStackTo(stack,SLOT_COUNT,slots.size(),true) :
                (isSerumBottle(stack) || isHarmfulPotion(stack) || ChamberWater.accepts(stack, CAPACITY-water())) ? moveItemStackTo(stack,WATER_SLOT,SLOT_COUNT,false) :
                FeralImplants.valid(stack) && moveItemStackTo(stack,0,1,false);
            if (!moved) return ItemStack.EMPTY;
            if (stack.isEmpty()) slot.set(ItemStack.EMPTY); else slot.setChanged();
            slot.onTake(player, stack);
            return copy;
        }
    }
}
