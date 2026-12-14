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
import net.minecraftforge.common.extensions.IForgeMenuType;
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
    public static final RegistryObject<Item> FURNACE_ITEM = ITEMS.register("alloy_furnace", () -> new BlockItem(BLOCK.get(),new Item.Properties()));
    public static final RegistryObject<Item> ORE_ITEM = ITEMS.register("alien_metal_ore", () -> new BlockItem(ORE.get(),new Item.Properties()));
    public static final RegistryObject<Item> ALIEN = ITEMS.register("alien_metal", () -> new Item(new Item.Properties()));
    public static final RegistryObject<BlockEntityType<Furnace>> FURNACE = ENTITIES.register("alloy_furnace",
        () -> BlockEntityType.Builder.of(Furnace::new,BLOCK.get()).build(null));
    public static final RegistryObject<MenuType<Menu>> MENU = MENUS.register("alloy_furnace", () -> IForgeMenuType.create(Menu::new));
    static final int ALIEN_IN=0, IRON_IN=1, VIB_IN=2, FUEL=3, OUT=4, SIZE=5, TIME=320, YIELD=2;
    static final int LAVA_BUCKET_MB=1000, LAVA_CAPACITY=4*LAVA_BUCKET_MB;
    private static final net.minecraft.resources.ResourceLocation VIBRANIUM = new net.minecraft.resources.ResourceLocation("palladium","vibranium_ingot");
    private AlloyFurnace(){}
    public static void register(IEventBus bus){ BLOCKS.register(bus); ITEMS.register(bus); ENTITIES.register(bus); MENUS.register(bus); }
    public static void fillTab(CreativeModeTab.Output out){out.accept(FURNACE_ITEM.get());out.accept(ORE_ITEM.get());out.accept(ALIEN.get());}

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
        int remaining, lava;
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
            if(f.remaining==0){
                if(f.lava<=LAVA_CAPACITY-LAVA_BUCKET_MB&&matches(FUEL,f.items.getItem(FUEL))){
                    f.lava+=LAVA_BUCKET_MB;
                    f.items.setItem(FUEL,new ItemStack(Items.BUCKET));
                }
                if(!f.hasInputs()||f.lava<LAVA_CAPACITY||!f.fits())return;
                f.lava-=LAVA_CAPACITY;
                f.remaining=TIME;
            }else if(f.hasInputs()&&f.fits()){
                if(--f.remaining==0){
                    for(int i=ALIEN_IN;i<=VIB_IN;i++)f.items.removeItem(i,1);
                    var stack=f.items.getItem(OUT);
                    f.items.setItem(OUT,new ItemStack(ImplantChamber.ADAMANTIUM.get(),stack.getCount()+YIELD));
                }
            }else{f.remaining=0;}
            boolean lit=f.remaining>0;
            if(state.getValue(BlockStateProperties.LIT)!=lit)level.setBlock(pos,state.setValue(BlockStateProperties.LIT,lit),Block.UPDATE_CLIENTS);
            f.setChanged();
        }
        @Override public void load(CompoundTag tag){
            super.load(tag);
            remaining=Math.max(0,Math.min(TIME,tag.getInt("Remaining")));
            lava=Math.max(0,Math.min(LAVA_CAPACITY,tag.getInt("LavaMb")));
            var content=net.minecraft.core.NonNullList.withSize(SIZE,ItemStack.EMPTY);
            ContainerHelper.loadAllItems(tag,content);
            for(int i=0;i<SIZE;i++)items.setItem(i,content.get(i));
        }
        @Override protected void saveAdditional(CompoundTag tag){
            super.saveAdditional(tag);
            tag.putInt("Remaining",remaining);
            tag.putInt("LavaMb",lava);
            var content=net.minecraft.core.NonNullList.withSize(SIZE,ItemStack.EMPTY);
            for(int i=0;i<SIZE;i++)content.set(i,items.getItem(i));
            ContainerHelper.saveAllItems(tag,content);
        }
    }

    public static final class Menu extends AbstractContainerMenu {
        private final BlockPos pos;
        private final Furnace furnace;
        private int remaining, lava;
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
        }
        int time(){return furnace==null?remaining:furnace.remaining;}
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
