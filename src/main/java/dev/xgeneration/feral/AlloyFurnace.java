package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;

public final class AlloyFurnace {
    private static final DeferredRegister<Block> BLOCKS = DeferredRegister.create(ForgeRegistries.BLOCKS, XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(ForgeRegistries.MENU_TYPES, XGeneration.ID);
    public static final RegistryObject<Block> BLOCK = BLOCKS.register("alloy_furnace", FurnaceBlock::new);
    public static final RegistryObject<Block> ORE = BLOCKS.register("alien_metal_ore", () -> new Block(
        BlockBehaviour.Properties.of().strength(4f,6f).requiresCorrectToolForDrops()));
    public static final RegistryObject<Block> ADAMANTIUM_BLOCK = BLOCKS.register("adamantium_block", () -> new Block(
        BlockBehaviour.Properties.of().strength(8f, 30f).sound(net.minecraft.world.level.block.SoundType.METAL)
            .requiresCorrectToolForDrops()));
    public static final RegistryObject<Item> ADAMANTIUM_BLOCK_ITEM = ITEMS.register("adamantium_block",
        () -> new BlockItem(ADAMANTIUM_BLOCK.get(), new Item.Properties()));
    public static final RegistryObject<Item> FURNACE_ITEM = ITEMS.register("alloy_furnace", () -> new BlockItem(BLOCK.get(),new Item.Properties()));
    public static final RegistryObject<Item> ORE_ITEM = ITEMS.register("alien_metal_ore", () -> new BlockItem(ORE.get(), new Item.Properties()) {
        @Override public void appendHoverText(ItemStack stack, Level level,
                java.util.List<Component> lines, net.minecraft.world.item.TooltipFlag flag) {
            lines.add(Component.translatable("tooltip.xgeneration.alien_ore.origin").withStyle(net.minecraft.ChatFormatting.GRAY));
            lines.add(Component.translatable("tooltip.xgeneration.alien_ore.find").withStyle(net.minecraft.ChatFormatting.DARK_AQUA));
        }
    });
    public static final RegistryObject<Item> ALIEN = ITEMS.register("alien_metal", () -> new Item(new Item.Properties()) {
        @Override public void appendHoverText(ItemStack stack, Level level,
                java.util.List<Component> lines, net.minecraft.world.item.TooltipFlag flag) {
            lines.add(Component.translatable("tooltip.xgeneration.alien_metal.origin").withStyle(net.minecraft.ChatFormatting.GRAY));
            lines.add(Component.translatable("tooltip.xgeneration.alien_metal.use").withStyle(net.minecraft.ChatFormatting.DARK_AQUA));
        }
    });
    public static final RegistryObject<BlockEntityType<Furnace>> FURNACE = ENTITIES.register("alloy_furnace",
        () -> BlockEntityType.Builder.of(Furnace::new,BLOCK.get()).build(null));
    public static final RegistryObject<MenuType<Menu>> MENU = MENUS.register("alloy_furnace", () -> IForgeMenuType.create(Menu::new));
    static final int ALIEN_IN=0, IRON_IN=1, VIB_IN=2, FUEL=3, OUT=4, SIZE=5, TIME=320, YIELD=2;
    static final int LAVA_BUCKET_MB=1000, LAVA_CAPACITY=4*LAVA_BUCKET_MB;
    private static final net.minecraft.resources.ResourceLocation VIBRANIUM = new net.minecraft.resources.ResourceLocation("palladium","vibranium_ingot");
    private AlloyFurnace(){}
    public static void register(IEventBus bus){ BLOCKS.register(bus); ITEMS.register(bus); ENTITIES.register(bus); MENUS.register(bus); }
    public static void fillTab(CreativeModeTab.Output out){out.accept(FURNACE_ITEM.get());out.accept(ORE_ITEM.get());out.accept(ALIEN.get());out.accept(ADAMANTIUM_BLOCK_ITEM.get());}

    private static boolean matches(int slot,ItemStack item){
        return switch(slot){
            case ALIEN_IN -> item.is(ALIEN.get());
            case IRON_IN -> item.is(Items.IRON_INGOT);
            case VIB_IN -> VIBRANIUM.equals(ForgeRegistries.ITEMS.getKey(item.getItem()));
            case FUEL -> item.is(Items.LAVA_BUCKET);
            default -> false;
        };
    }

    private static final class FurnaceBlock extends BaseEntityBlock {
        FurnaceBlock(){
            super(BlockBehaviour.Properties.of().strength(4f,6f).requiresCorrectToolForDrops().sound(SoundType.STONE)
                .lightLevel(s -> s.getValue(BlockStateProperties.LIT) ? 13 : 0));
            registerDefaultState(stateDefinition.any().setValue(BlockStateProperties.HORIZONTAL_FACING,Direction.NORTH)
                .setValue(BlockStateProperties.LIT,false));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> builder){
            builder.add(BlockStateProperties.HORIZONTAL_FACING,BlockStateProperties.LIT);
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext context){
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING,context.getHorizontalDirection().getOpposite());
        }
        @Override public BlockState rotate(BlockState state,Rotation r){
            return state.setValue(BlockStateProperties.HORIZONTAL_FACING,r.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
        @Override public BlockState mirror(BlockState state,Mirror m){
            return rotate(state,m.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
        @Override public RenderShape getRenderShape(BlockState state){return RenderShape.MODEL;}
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return new Furnace(pos,state);}
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> type){
            return level.isClientSide ? null : createTickerHelper(type,FURNACE.get(),Furnace::tick);
        }
        @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player p,InteractionHand hand,BlockHitResult hit){
            if(p.isSpectator())return InteractionResult.PASS;
            if(p instanceof ServerPlayer sp && level.getBlockEntity(pos) instanceof Furnace furnace)
                NetworkHooks.openScreen(sp,new SimpleMenuProvider((id,inv,ignored)->new Menu(id,inv,pos,furnace),
                    Component.translatable("block.xgeneration.alloy_furnace")),pos);
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
        @Override public void onRemove(BlockState old,Level level,BlockPos pos,BlockState next,boolean moving){
            if(!old.is(next.getBlock())&&!level.isClientSide&&level.getBlockEntity(pos) instanceof Furnace f)
                Containers.dropContents(level,pos,f.items);
            super.onRemove(old,level,pos,next,moving);
        }
    }

    public static final class Furnace extends BlockEntity {
        final SimpleContainer items = new SimpleContainer(SIZE);
        // Recover a limited amount of FE from heat while an alloy batch is running.
        static final int HEAT_FE_PER_TICK = 120;
        private static final Direction[] OUTPUT_FACES = Direction.values();
        static final int FE_PER_LAVA_BUCKET=12000;
        int remaining, lava, generatorFe, exported;
        Furnace(BlockPos pos,BlockState state){
            super(FURNACE.get(),pos,state);
            items.addListener(c -> setChanged());
        }
        private boolean fits(){
            var s=items.getItem(OUT);
            return s.isEmpty() || s.is(ImplantChamber.ADAMANTIUM.get()) && s.getCount()+YIELD<=s.getMaxStackSize();
        }
        private boolean hasInputs(){
            for(int i=ALIEN_IN;i<=VIB_IN;i++)if(!matches(i,items.getItem(i)))return false;
            return true;
        }
        private static void tick(Level level,BlockPos pos,BlockState state,Furnace f){
            final int previousExport=f.exported;
            f.exported=0;
            boolean changed=false;
            if(f.remaining==0){
                if(f.lava<=LAVA_CAPACITY-LAVA_BUCKET_MB&&matches(FUEL,f.items.getItem(FUEL))){
                    f.lava+=LAVA_BUCKET_MB;
                    f.items.setItem(FUEL,new ItemStack(Items.BUCKET));
                    changed=true;
                }
                if(f.hasInputs()){
                    if(f.lava>=LAVA_CAPACITY&&f.fits()){
                        f.lava-=LAVA_CAPACITY;
                        f.remaining=TIME;
                        changed=true;
                    }
                }else if(f.generatorFe>0||f.lava>=LAVA_BUCKET_MB){
                    int available=f.generatorFe==0?FE_PER_LAVA_BUCKET:f.generatorFe;
                    f.exported=distributeHeatPower(level,pos,Math.min(HEAT_FE_PER_TICK,available));
                    if(f.exported>0){
                        if(f.generatorFe==0)f.lava-=LAVA_BUCKET_MB;
                        f.generatorFe=available-f.exported;
                        changed=true;
                    }
                }
            }else if(f.hasInputs()&&f.fits()){
                f.exported=distributeHeatPower(level,pos,HEAT_FE_PER_TICK);
                changed=true;
                if(--f.remaining==0){
                    for(int i=ALIEN_IN;i<=VIB_IN;i++)f.items.removeItem(i,1);
                    var stack=f.items.getItem(OUT);
                    f.items.setItem(OUT,new ItemStack(ImplantChamber.ADAMANTIUM.get(),stack.getCount()+YIELD));
                }
            }else{f.remaining=0;changed=true;}
            boolean lit=f.remaining>0||f.exported>0;
            if(state.getValue(BlockStateProperties.LIT)!=lit)level.setBlock(pos,state.setValue(BlockStateProperties.LIT,lit),Block.UPDATE_CLIENTS);
            if(changed||f.exported!=previousExport)f.setChanged();
        }
        private static int distributeHeatPower(Level level, BlockPos pos, int maximum) {
            int budget = maximum;
            int first = (int) Math.floorMod(level.getGameTime(), OUTPUT_FACES.length);
            for (int i = 0; i < OUTPUT_FACES.length && budget > 0; i++) {
                Direction face = OUTPUT_FACES[(first + i) % OUTPUT_FACES.length];
                BlockPos neighborPos = pos.relative(face);
                if (!level.hasChunkAt(neighborPos)) continue;
                BlockEntity neighbor = level.getBlockEntity(neighborPos);
                if(neighbor==null){
                    var contact=level.getBlockState(neighborPos);
                    if(contact.is(dev.xgeneration.genetics.Genetics.EDITOR.get()))
                        neighbor=dev.xgeneration.genetics.Genetics.Editor.powerTarget(level,neighborPos,contact);
                    else if(contact.is(ImplantChamber.BLOCK.get())){
                        var anchor=neighborPos.below(contact.getValue(ImplantChamber.ChamberBlock.SECTION));
                        if(level.hasChunkAt(anchor)&&level.getBlockEntity(anchor) instanceof ImplantChamber.Tank tank
                            &&tank.getBlockState().getValue(ImplantChamber.ChamberBlock.FACING)==contact.getValue(ImplantChamber.ChamberBlock.FACING))
                            neighbor=tank;
                    }
                }
                if (neighbor == null) continue;
                IEnergyStorage input = neighbor.getCapability(ForgeCapabilities.ENERGY, face.getOpposite()).orElse(null);
                if (input != null && input.canReceive()) {
                    budget -= Math.max(0, Math.min(budget, input.receiveEnergy(budget, false)));
                }
            }
            return maximum-budget;
        }
        @Override public void load(CompoundTag tag){
            super.load(tag);
            remaining=Math.max(0,Math.min(TIME,tag.getInt("Remaining")));
            lava=Math.max(0,Math.min(LAVA_CAPACITY,tag.getInt("LavaMb")));
            generatorFe=Math.max(0,Math.min(FE_PER_LAVA_BUCKET,tag.getInt("GeneratorFe")));
            var content=net.minecraft.core.NonNullList.withSize(SIZE,ItemStack.EMPTY);
            ContainerHelper.loadAllItems(tag,content);
            for(int i=0;i<SIZE;i++)items.setItem(i,content.get(i));
        }
        @Override protected void saveAdditional(CompoundTag tag){
            super.saveAdditional(tag);
            tag.putInt("Remaining",remaining);
            tag.putInt("LavaMb",lava);
            tag.putInt("GeneratorFe",generatorFe);
            var content=net.minecraft.core.NonNullList.withSize(SIZE,ItemStack.EMPTY);
            for(int i=0;i<SIZE;i++)content.set(i,items.getItem(i));
            ContainerHelper.saveAllItems(tag,content);
        }
    }

    public static final class Menu extends AbstractContainerMenu {
        private final BlockPos pos;
        private final Furnace furnace;
        private int remaining, lava, exported;
        public Menu(int id,Inventory inv,FriendlyByteBuf buf){this(id,inv,buf.readBlockPos(),null);}
        Menu(int id,Inventory inv,BlockPos pos,Furnace furnace){
            super(MENU.get(),id);
            this.pos=pos;this.furnace=furnace;
            var cells=furnace==null?new SimpleContainer(SIZE):furnace.items;
            for(int i=0;i<SIZE;i++){
                int slot=i;
                addSlot(new Slot(cells,i,34+29*i,45){
                    @Override public boolean mayPlace(ItemStack stack){return !busy()&&(slot!=FUEL||lava()<=LAVA_CAPACITY-LAVA_BUCKET_MB)&&matches(slot,stack);}
                    @Override public boolean mayPickup(Player p){return slot>=FUEL||!busy();}
                    @Override public int getMaxStackSize(){return slot==FUEL?1:super.getMaxStackSize();}
                });
            }
            for(int y=0;y<3;y++)for(int x=0;x<9;x++)addSlot(new Slot(inv,9+y*9+x,8+x*18,101+y*18));
            for(int x=0;x<9;x++)addSlot(new Slot(inv,x,8+x*18,159));
            addDataSlot(new DataSlot(){
                @Override public int get(){return time();}
                @Override public void set(int t){remaining=t;}
            });
            addDataSlot(new DataSlot(){
                @Override public int get(){return lava();}
                @Override public void set(int amount){lava=amount;}
            });
            addDataSlot(new DataSlot(){
                @Override public int get(){return exported();}
                @Override public void set(int rate){exported=rate;}
            });
        }
        int time(){return furnace==null?remaining:furnace.remaining;}
        int exported(){return furnace==null?exported:furnace.exported;}
        int lava(){return furnace==null?lava:furnace.lava;}
        boolean busy(){return time()>0;}
        @Override public boolean stillValid(Player p){
            return !p.isSpectator()&&(furnace==null||p.level().getBlockEntity(pos)==furnace
                &&stillValid(ContainerLevelAccess.create(p.level(),pos),p,BLOCK.get()));
        }
        @Override public ItemStack quickMoveStack(Player p,int index){
            if(index<0||index>=slots.size())return ItemStack.EMPTY;
            var slot=getSlot(index);
            if(!slot.hasItem()||!slot.mayPickup(p))return ItemStack.EMPTY;
            var stack=slot.getItem();
            var original=stack.copy();
            boolean moved=false;
            if(index<SIZE)moved=moveItemStackTo(stack,SIZE,slots.size(),true);
            else for(int i=0;i<OUT;i++)if(matches(i,stack)){moved=moveItemStackTo(stack,i,i+1,false);break;}
            if(!moved)return ItemStack.EMPTY;
            if(stack.isEmpty())slot.set(ItemStack.EMPTY);else slot.setChanged();
            slot.onTake(p,stack);
            return original;
        }
    }
}
