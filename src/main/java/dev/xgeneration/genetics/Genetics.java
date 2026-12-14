package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import dev.xgeneration.feral.FeralImplants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.*;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.SuperpowerUtil;
import java.util.List;

public final class Genetics {
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(ForgeRegistries.BLOCKS,XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    private static final DeferredRegister<MenuType<?>> MENUS=DeferredRegister.create(ForgeRegistries.MENU_TYPES,XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES=DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES,XGeneration.ID);
    public static final RegistryObject<Block> EDITOR=BLOCKS.register("gene_editor",Editor::new);
    public static final RegistryObject<Item> BLOCK_ITEM=ITEMS.register("gene_editor",()->new BlockItem(EDITOR.get(),new Item.Properties()));
    public static final RegistryObject<Item> STORAGE=ITEMS.register("gene_storage",()->new Storage(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<BlockEntityType<StorageBay>> BAY=BLOCK_ENTITIES.register("gene_storage_bay",
        ()->BlockEntityType.Builder.of(StorageBay::new,EDITOR.get()).build(null));
    public static final RegistryObject<MenuType<GeneMenu>> MENU=MENUS.register("gene_editor",()->IForgeMenuType.create(GeneMenu::new));
    public static final int LEFT_BAY = 0, RIGHT_BAY = 1;
    public static final int ACTION_APPLY = 64, ACTION_EXTRACT = 65;
    public static final List<ResourceLocation> PROFILES=List.of(
        XGeneration.id("apocalypse"),XGeneration.id("magneto"),XGeneration.id("phoenix"),XGeneration.id("xavier"),XGeneration.id("cyclops"),XGeneration.id("quicksilver"),XGeneration.id("black_bolt"),XGeneration.id("scarlet_witch"));
    /** Dedicated Inhuman pool awakened by Terrigenesis (Kree Terrigen Chamber & legacy Sublimator). */
    public static final List<ResourceLocation> INHUMAN_PROFILES=List.of(
        XGeneration.id("black_bolt"));
    public static void register(IEventBus bus){BLOCKS.register(bus);ITEMS.register(bus);MENUS.register(bus);BLOCK_ENTITIES.register(bus);GeneSurvey.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(Genetics::remapSyringe);}
    private static void remapSyringe(MissingMappingsEvent e){
        for(var mapping:e.getMappings(Registries.ITEM,XGeneration.ID))
            if(mapping.getKey().equals(XGeneration.id("gene_syringe")))mapping.remap(STORAGE.get());
    }
    public static Component name(ResourceLocation id){return Component.translatable("suit.xgeneration."+id.getPath());}
    private static boolean installedGene(ResourceLocation id){return PROFILES.contains(id)||FeralImplants.POWER.equals(id);}
    public static ItemStack freshFeralSample(){
        var cell=new ItemStack(STORAGE.get());
        cell.getOrCreateTag().putString(Storage.SAMPLE,FeralImplants.POWER.toString());
        return cell;
    }
    public static ResourceLocation active(Player p){
        return SuperpowerUtil.getSuperpowerIds(p).stream().filter(Genetics::installedGene).findFirst().orElse(null);
    }
    static boolean activate(ServerPlayer p,ResourceLocation profile){
        if(!installedGene(profile)||p.isSpectator()||!p.isAlive())return false;
        var pm=PowerManager.getInstance(p.level());
        if(pm.getPower(profile)==null)return false;
        var old=List.copyOf(SuperpowerUtil.getSuperpowerIds(p));
        if(old.contains(profile))return false;
        // Replacing a gene frees only the old X Generation slot; never overwrite another addon.
        for(var id:old)if(installedGene(id))SuperpowerUtil.removeSuperpower(p,id);
        if(SuperpowerUtil.addSuperpower(p,profile))return true;
        for(var id:old)if(installedGene(id))SuperpowerUtil.addSuperpower(p,id);
        return false;
    }
    public static final class Editor extends HorizontalDirectionalBlock implements EntityBlock {
        // Part 0 keeps saves made before the workstation upgrade usable without
        // generating parts over the player's existing adjacent blocks.
        public static final IntegerProperty PART=IntegerProperty.create("part",0,4);
        private static final int LEGACY=0, BASE=1, TOP=2, RACK=3, COMPUTER=4;

        Editor(){
            super(Properties.of().strength(3.5f,7).sound(SoundType.DEEPSLATE).noOcclusion()
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK));
            registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(PART,LEGACY));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b){b.add(FACING,PART);}

        private static Direction outward(Direction facing,int part) {
            return part==TOP?Direction.UP:part==RACK?facing.getClockWise():facing.getCounterClockWise();
        }
        private static BlockPos base(BlockState state,BlockPos here) {
            int part=state.getValue(PART);
            return part<=BASE?here:here.relative(outward(state.getValue(FACING),part).getOpposite());
        }
        private static VoxelShape boxFor(Direction facing,double a,double b,double c,double x,double y,double z){
            return switch(facing){
                case EAST -> box(16-z,b,a,16-c,y,x);
                case SOUTH -> box(16-x,b,16-z,16-a,y,16-c);
                case WEST -> box(c,b,16-x,z,y,16-a);
                default -> box(a,b,c,x,y,z);
            };
        }
        @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
            Direction f=state.getValue(FACING);
            return switch(state.getValue(PART)){
                case TOP -> Shapes.or(boxFor(f,0,0,5,16,8,16),boxFor(f,1,8,8,15,15,16));
                case RACK -> Shapes.or(boxFor(f,0,0,0,9,6,13),
                    boxFor(f,1.75,4,6,8.7,12.2,10.4),boxFor(f,2,6,10.4,8,14,14));
                case COMPUTER -> Shapes.or(boxFor(f,5,0,0,16,1,12),boxFor(f,7,1,6,14,8,12),
                    boxFor(f,6,8,2,15,10,12),boxFor(f,6,10,6,15,16,12));
                default -> Shapes.or(boxFor(f,0,0,0,16,2,16),boxFor(f,0,2,0,16,8,12),boxFor(f,0,8,2,16,16,14));
            };
        }
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){
            return state.getValue(PART)<=BASE?new StorageBay(pos,state):null;
        }
        static StorageBay bay(Level l,BlockPos pos){
            return l.getBlockEntity(pos) instanceof StorageBay b?b:null;
        }
        private StorageBay ensureBay(Level l,BlockPos origin){
            var current=bay(l,origin);
            if(current!=null)return current;
            var state=l.getBlockState(origin);
            if(l.isClientSide||!state.is(this)||state.getValue(PART)>BASE)return null;
            var made=new StorageBay(origin,state);
            l.setBlockEntity(made);
            return made;
        }
        public static int clickedSocket(BlockState state,BlockPos origin,BlockHitResult hit){
            // Facing the workstation front, clockwise points to the player's left:
            // outer-left (15/16) is LEFT_BAY (target/encode), inner-right (11/16) is RIGHT_BAY (return).
            var leftAxis=state.getValue(FACING).getClockWise();
            var delta=hit.getLocation().subtract(net.minecraft.world.phys.Vec3.atCenterOf(origin));
            return delta.x*leftAxis.getStepX()+delta.z*leftAxis.getStepZ()>=13.0/16?LEFT_BAY:RIGHT_BAY;
        }
        @Override public RenderShape getRenderShape(BlockState s){
            return s.getValue(PART)>BASE?RenderShape.INVISIBLE:RenderShape.MODEL;
        }
        @Override public BlockState getStateForPlacement(BlockPlaceContext ctx){
            var facing=ctx.getHorizontalDirection().getOpposite();
            var state=defaultBlockState().setValue(FACING,facing).setValue(PART,BASE);
            var level=ctx.getLevel();
            for(int part=TOP;part<=COMPUTER;part++){
                var pos=ctx.getClickedPos().relative(outward(facing,part));
                if(!level.isInWorldBounds(pos)||!level.getWorldBorder().isWithinBounds(pos)
                    ||!level.isEmptyBlock(pos)||!level.isUnobstructed(state.setValue(PART,part),pos,CollisionContext.empty()))return null;
            }
            return state;
        }
        @Override public void setPlacedBy(Level level,BlockPos pos,BlockState state,LivingEntity placer,ItemStack stack){
            if(state.getValue(PART)!=BASE)return;
            for(int part=TOP;part<=COMPUTER;part++){
                var target=pos.relative(outward(state.getValue(FACING),part));
                level.setBlock(target,state.setValue(PART,part),Block.UPDATE_ALL);
            }
        }
        @Override public void onRemove(BlockState state,Level level,BlockPos pos,BlockState next,boolean moving){
            if(!next.is(this)&&!level.isClientSide&&state.getValue(PART)<=BASE&&bay(level,pos)!=null)
                bay(level,pos).dropAll(level,pos);
            if(!next.is(this)&&!level.isClientSide&&state.getValue(PART)!=LEGACY){
                int part=state.getValue(PART);
                var facing=state.getValue(FACING);
                // Only the directly broken block drops its item. The other parts are
                // removed without drops, and never touch a neighbouring workstation.
                if(part==BASE){
                    for(int i=TOP;i<=COMPUTER;i++){
                        var other=pos.relative(outward(facing,i));
                        if(level.getBlockState(other)==state.setValue(PART,i))level.removeBlock(other,false);
                    }
                }else{
                    var origin=base(state,pos);
                    if(level.getBlockState(origin)==state.setValue(PART,BASE))level.removeBlock(origin,false);
                }
            }
            super.onRemove(state,level,pos,next,moving);
        }
        @Override public BlockState rotate(BlockState state,Rotation r){return state.setValue(FACING,r.rotate(state.getValue(FACING)));}
        @Override public BlockState mirror(BlockState state,Mirror m){return rotate(state,m.getRotation(state.getValue(FACING)));}
        @Override public InteractionResult use(BlockState state,Level l,BlockPos pos,Player p,InteractionHand hand,BlockHitResult hit){
            if(p.isSpectator())return InteractionResult.PASS;
            var origin=base(state,pos);
            int part=state.getValue(PART);
            if(part>BASE&&l.getBlockState(origin)!=state.setValue(PART,BASE))return InteractionResult.PASS;
            var held=p.getItemInHand(hand);
            boolean rack=part==RACK;
            // Preserve the upgrade path for alpha.4 single-block workstations with no side hitbox.
            boolean legacy=part==LEGACY;
            if((rack||legacy)&& (held.is(STORAGE.get())||(held.isEmpty()&&p.isShiftKeyDown()))){
                if(!l.isClientSide&&p instanceof ServerPlayer sp){
                    var bay=ensureBay(l,origin);
                    if(bay!=null){
                        int i=legacy?0:clickedSocket(state,origin,hit);
                        if(held.is(STORAGE.get())){
                            if(bay.get(i).isEmpty()){
                                // Filled items are unique and never cloned even in creative mode.
                                bay.put(i,held.split(1));
                                sp.getInventory().setChanged();
                                sp.displayClientMessage(Component.translatable("message.xgeneration.genetics.docked",i+1),true);
                            }else sp.displayClientMessage(Component.translatable("message.xgeneration.genetics.occupied"),true);
                        }else{
                            var stack=bay.get(i);
                            if(!stack.isEmpty()){
                                bay.put(i,ItemStack.EMPTY);
                                if(!sp.getInventory().add(stack))sp.drop(stack,false);
                            }
                        }
                    }
                }
                return InteractionResult.sidedSuccess(l.isClientSide);
            }
            if(p instanceof ServerPlayer sp&&ensureBay(l,origin)!=null){
                var provider=new SimpleMenuProvider((id,inventory,player)->new GeneMenu(id,inventory,origin),
                    Component.translatable("block.xgeneration.gene_editor"));
                NetworkHooks.openScreen(sp,provider,origin);
            }
            return InteractionResult.sidedSuccess(l.isClientSide);
        }
    }
    public static final class StorageBay extends BlockEntity implements Container {
        private final net.minecraft.core.NonNullList<ItemStack> cells=net.minecraft.core.NonNullList.withSize(2,ItemStack.EMPTY);
        StorageBay(BlockPos pos,BlockState state){super(BAY.get(),pos,state);}
        public ItemStack get(int i){return cells.get(i);}
        private void put(int i,ItemStack stack){setItem(i,stack);}
        @Override public int getContainerSize(){return cells.size();}
        @Override public int getMaxStackSize(){return 1;}
        @Override public ItemStack getItem(int i){return cells.get(i);}
        @Override public boolean isEmpty(){return cells.stream().allMatch(ItemStack::isEmpty);}
        @Override public ItemStack removeItem(int i,int count){
            var removed=ContainerHelper.removeItem(cells,i,count);
            if(!removed.isEmpty())sync();
            return removed;
        }
        @Override public ItemStack removeItemNoUpdate(int i){return cells.set(i,ItemStack.EMPTY);}
        @Override public void setItem(int i,ItemStack stack){cells.set(i,stack);sync();}
        @Override public boolean stillValid(Player p){return Container.stillValidBlockEntity(this,p);}
        @Override public void clearContent(){cells.clear();sync();}
        private void sync(){
            setChanged();
            if(level!=null&&!level.isClientSide)level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
        }
        private void dropAll(Level l,BlockPos p){
            for(int i=0;i<2;i++){
                var stack=cells.set(i,ItemStack.EMPTY);
                if(!stack.isEmpty())Containers.dropItemStack(l,p.getX()+.5,p.getY()+.5,p.getZ()+.5,stack);
            }
        }
        @Override public void load(CompoundTag tag){super.load(tag);cells.clear();ContainerHelper.loadAllItems(tag,cells);}
        @Override protected void saveAdditional(CompoundTag tag){super.saveAdditional(tag);ContainerHelper.saveAllItems(tag,cells);}
        @Override public CompoundTag getUpdateTag(){return saveWithoutMetadata();}
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    }
    public static final class GeneMenu extends AbstractContainerMenu {
        private final BlockPos pos;
        public GeneMenu(int id,Inventory inv,FriendlyByteBuf buf){this(id,inv,buf.readBlockPos());}
        static final int BAY_X=17, BAY_Y=42, BAY_GAP=99;
        static final int INV_X=216, INV_Y=151, INV_DX=16, INV_DY=18, HOTBAR_Y=207;
        public GeneMenu(int id,Inventory inv,BlockPos pos){
            super(MENU.get(),id);
            this.pos=pos;
            Container cells=inv.player.level().isClientSide ? new SimpleContainer(2) : bay(inv.player);
            if(cells==null)cells=new SimpleContainer(2);
            for(int i=0;i<2;i++){
                final boolean returning=i==RIGHT_BAY;
                addSlot(new Slot(cells,i,BAY_X+i*BAY_GAP,BAY_Y){
                    @Override public int getMaxStackSize(){return 1;}
                    @Override public boolean mayPlace(ItemStack stack){
                        return stack.is(STORAGE.get())&&(!returning||Storage.sample(stack)==null);
                    }
                });
            }
            for(int row=0;row<3;row++)for(int col=0;col<9;col++)
                addSlot(new Slot(inv,9+row*9+col,INV_X+col*INV_DX,INV_Y+row*INV_DY));
            for(int col=0;col<9;col++)addSlot(new Slot(inv,col,INV_X+col*INV_DX,HOTBAR_Y));
        }
        public StorageBay bay(Player p){return Editor.bay(p.level(),pos);}
        @Override public boolean stillValid(Player p){return stillValid(ContainerLevelAccess.create(p.level(),pos),p,EDITOR.get());}
        @Override public void clicked(int slot,int button,ClickType type,Player player){
            if(type==ClickType.CLONE&&slot>=0&&slot<2)return;
            super.clicked(slot,button,type,player);
        }
        @Override public ItemStack quickMoveStack(Player p,int index){
            if(index<0||index>=slots.size())return ItemStack.EMPTY;
            var slot=getSlot(index);
            if(!slot.hasItem())return ItemStack.EMPTY;
            var stack=slot.getItem();
            var original=stack.copy();
            if(index<2){
                if(!moveItemStackTo(stack,2,slots.size(),true))return ItemStack.EMPTY;
            }else if(stack.is(STORAGE.get())){
                boolean moved=Storage.sample(stack)==null&&moveItemStackTo(stack,RIGHT_BAY,RIGHT_BAY+1,false);
                if(!moved&&!moveItemStackTo(stack,LEFT_BAY,LEFT_BAY+1,false))return ItemStack.EMPTY;
            }else return ItemStack.EMPTY;
            if(stack.isEmpty())slot.set(ItemStack.EMPTY);else slot.setChanged();
            slot.onTake(p,stack);
            return original;
        }
        @Override public boolean clickMenuButton(Player p,int button){
            if(!(p instanceof ServerPlayer server)||!stillValid(p)||!p.isAlive()||p.isSpectator()||button<0)return false;
            int i=button%2;
            int action=button/2;
            var bay=bay(p);
            if(bay==null)return false;
            if(action<PROFILES.size()){
                var cell=bay.get(i);
                if(!cell.is(STORAGE.get()))return false;
                var gene=GeneSurvey.Lineage.of(PROFILES.get(action));
                if(gene==null||!craft(server,gene,cell)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.missing"),true);
                    return false;
                }
                bay.sync();
                server.displayClientMessage(Component.translatable("message.xgeneration.genetics.crafted",name(gene.power)),true);
            }else if(action==ACTION_APPLY){
                // Left bay holds the target gene to obtain; if the player already holds an X-gene,
                // the right bay must hold an empty storage to receive the current gene during the swap.
                var left=bay.get(LEFT_BAY);
                var targetId=left.is(STORAGE.get())?Storage.sample(left):null;
                var currentId=active(p);
                if(targetId==null||targetId.equals(currentId)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.unavailable"),true);
                    return false;
                }
                ItemStack right=bay.get(RIGHT_BAY);
                if(currentId!=null&&(!right.is(STORAGE.get())||Storage.sample(right)!=null)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.need_return_bay"),true);
                    return false;
                }
                var priorMaterial=FeralImplants.POWER.equals(currentId)?FeralImplants.material(p):null;
                if(!activate(server,targetId)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.unavailable"),true);
                    return false;
                }
                if(FeralImplants.POWER.equals(targetId)) FeralImplants.loadSample(server,left.getTag());
                else if(FeralImplants.POWER.equals(currentId)) FeralImplants.loadSample(server,null);
                left.removeTagKey(Storage.SAMPLE);
                left.removeTagKey(FeralImplants.MATERIAL);
                if(currentId!=null){
                    right.getOrCreateTag().putString(Storage.SAMPLE,currentId.toString());
                    FeralImplants.saveSample(right,priorMaterial);
                    bay.sync();
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.swapped",name(targetId),name(currentId)),true);
                }else{
                    bay.sync();
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.applied",name(targetId)),true);
                }
            }else if(action==ACTION_EXTRACT){
                var id=active(p);
                var dest=bay.get(RIGHT_BAY);
                if(!dest.is(STORAGE.get())||Storage.sample(dest)!=null)dest=bay.get(i);
                if(!dest.is(STORAGE.get())||Storage.sample(dest)!=null||id==null||!SuperpowerUtil.removeSuperpower(p,id))return false;
                dest.getOrCreateTag().putString(Storage.SAMPLE,id.toString());
                FeralImplants.saveSample(dest,FeralImplants.POWER.equals(id)?FeralImplants.material(p):null);
                if(FeralImplants.POWER.equals(id)) FeralImplants.loadSample(server,null);
                bay.sync();
                server.displayClientMessage(Component.translatable("message.xgeneration.genetics.extracted",name(id)),true);
            }else return false;
            return true;
        }
    }
    private static int slot(Inventory inv,java.util.function.Predicate<ItemStack> valid,int count){
        for(int i=0;i<inv.items.size();i++)if(inv.items.get(i).getCount()>=count&&valid.test(inv.items.get(i)))return i;
        return -1;
    }
    private static int availableCount(Inventory inv,Item item){
        return inv.items.stream().filter(st->st.is(item)).mapToInt(ItemStack::getCount).sum();
    }
    static boolean canCraft(Player p,GeneSurvey.Lineage gene,ItemStack cell){
        var inv=p.getInventory();
        return slot(inv,st->GeneSurvey.sampleType(st)==gene,1)>=0&&cell.is(STORAGE.get())&&Storage.sample(cell)==null
          &&availableCount(inv,gene.primary)>=2&&availableCount(inv,gene.secondary)>=1;
    }
    private static void take(Inventory inv,Item item,int count){
        for(var s:inv.items){
            if(count<=0)break;
            if(s.is(item)){int n=Math.min(count,s.getCount());s.shrink(n);count-=n;}
        }
    }
    private static boolean craft(ServerPlayer p,GeneSurvey.Lineage gene,ItemStack cell){
        if(!canCraft(p,gene,cell))return false;
        var inv=p.getInventory();
        int sample=slot(inv,st->GeneSurvey.sampleType(st)==gene,1);
        inv.items.get(sample).shrink(1);
        take(inv,gene.primary,2);take(inv,gene.secondary,1);
        cell.getOrCreateTag().putString(Storage.SAMPLE,gene.power.toString());
        inv.setChanged();p.inventoryMenu.broadcastChanges();
        return true;
    }
    public static final class Storage extends Item {
        static final String SAMPLE="XGeneSample";
        Storage(Properties p){super(p);}
        public static ResourceLocation sample(ItemStack stack){
            var tag=stack.getTag();var id=tag==null?null:ResourceLocation.tryParse(tag.getString(SAMPLE));
            return id!=null&&installedGene(id)?id:null;
        }
        @Override public Component getName(ItemStack stack){
            var id=sample(stack);
            return id==null?super.getName(stack):Component.translatable("item.xgeneration.gene_storage.loaded",name(id));
        }
        @Override public void appendHoverText(ItemStack stack,Level level,List<Component> tip,TooltipFlag flag){
            tip.add(Component.translatable("item.xgeneration.gene_storage.tip").withStyle(net.minecraft.ChatFormatting.GRAY));
            if(FeralImplants.POWER.equals(sample(stack))){
                String material=stack.getTag().getString(FeralImplants.MATERIAL);
                var materialId=material.isEmpty()?null:ResourceLocation.tryParse(material);
                var item=materialId==null?null:ForgeRegistries.ITEMS.getValue(materialId);
                tip.add((materialId==null?Component.translatable("item.xgeneration.feral_sample.bone"):
                    Component.translatable("item.xgeneration.feral_sample.bound",item==null?material:item.getDescription()))
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
            }
        }
    }
}
