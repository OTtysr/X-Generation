package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import dev.xgeneration.feral.FeralImplants;
import dev.xgeneration.feral.ChamberWater;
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
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.energy.IEnergyStorage;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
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
    public static final RegistryObject<Item> ACTIVATOR=ITEMS.register("x_gene_activator",()->new Activator(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Item> SYRINGE=ITEMS.register("syringe",()->new BloodSyringe(false));
    public static final RegistryObject<Item> BLOOD=ITEMS.register("feral_blood",()->new BloodSyringe(true));
    public static final RegistryObject<Item> SERUM=ITEMS.register("blood_serum",BloodSyringe.SerumItem::new);
    public static final RegistryObject<Item> STORAGE=ITEMS.register("gene_storage",()->new Storage(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<BlockEntityType<StorageBay>> BAY=BLOCK_ENTITIES.register("gene_storage_bay",
        ()->BlockEntityType.Builder.of(StorageBay::new,EDITOR.get()).build(null));
    public static final RegistryObject<MenuType<GeneMenu>> MENU=MENUS.register("gene_editor",()->IForgeMenuType.create(GeneMenu::new));
    public static final int LEFT_BAY = 0, RIGHT_BAY = 1, LAB_BAY = 2, BOTTLE_BAY = 3, WATER_BAY = 4, CELL_COUNT = 5;
    public static final int WATER_BUCKET_MB = 1000, WATER_CAPACITY = WATER_BUCKET_MB * 4, WATER_PER_TICK=50;
    public static final int ACTION_APPLY = 40, ACTION_EXTRACT = 41;
    public static final int ENERGY_CAPACITY=32000, BOOT_COST=1200, BOOT_TICKS=16, BREW_TICKS=100, LAB_BREW_TICKS=70;
    public static final int SCAN_TICKS=40;
    public static final int ON_TICKS=20*60, BREW_ENERGY=ENERGY_CAPACITY/5, BREW_WATER=WATER_CAPACITY/5;
    public static final int BREW_DRAW=BREW_ENERGY/BREW_TICKS, SCAN_COST=240, RESCAN_COST=80, EDIT_COST=48, STORAGE_COST=480;
    public static final List<ResourceLocation> PROFILES=List.of(
        XGeneration.id("cyclops"),XGeneration.id("black_bolt"),XGeneration.id("sunspot"),
        XGeneration.id("angel"),XGeneration.id("quicksilver"),XGeneration.id("fang"),XGeneration.id("deadpool"));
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
    static boolean retired(ResourceLocation id){return dev.xgeneration.RetiredCharacters.power(id);}
    private static boolean installedGene(ResourceLocation id){return PROFILES.contains(id)||FeralImplants.POWER.equals(id)||XGene.isXGenePower(id);}
    /** Single source for the actual preloaded creative-tab cells, also used by item viewers. */
    public static final List<ResourceLocation> CREATIVE_SAMPLE_POWERS=List.of(
        XGeneration.id("cyclops"),FeralImplants.POWER,XGeneration.id("colossus"),XGeneration.id("nightcrawler"),
        XGeneration.id("beast"),XGeneration.id("storm"),XGeneration.id("sunspot"),
        XGeneration.id("magneto"),XGeneration.id("iceman"),XGeneration.id("shadowcat"),
        XGeneration.id("angel"),XGeneration.id("quicksilver"),XGeneration.id("fang"),XGeneration.id("jean_grey"));
    public static List<ItemStack> creativeGeneSamples(){return CREATIVE_SAMPLE_POWERS.stream().map(Genetics::freshGeneSample).toList();}
    /** Read-only display identity, independent of whether a client has loaded all server power tags. */
    public static ResourceLocation storageDisplayProfile(ItemStack stack){
        if(!stack.is(STORAGE.get())||!stack.hasTag())return null;
        String raw=stack.getTag().getString(Storage.SAMPLE);
        return raw.isBlank()?null:ResourceLocation.tryParse(raw);
    }
    public static ItemStack activatorDose(int purity){
        var dose=new ItemStack(ACTIVATOR.get());
        dose.getOrCreateTag().putInt("XGenePurity",Math.max(1,Math.min(100,purity)));
        return dose;
    }
    public static int furAnalysisRounds(){return GeneAnalysis.FUR_ROUNDS;}
    public static ItemStack freshFeralSample(){return freshGeneSample(FeralImplants.POWER);}
    public static ItemStack freshGeneSample(ResourceLocation power){
        var cell=new ItemStack(STORAGE.get());
        cell.getOrCreateTag().putString(Storage.SAMPLE,power.toString());
        return cell;
    }
    public static ResourceLocation active(Player p){
        return SuperpowerUtil.getSuperpowerIds(p).stream().filter(Genetics::installedGene).findFirst().orElse(null);
    }
    static boolean activate(ServerPlayer p,ResourceLocation profile){
        profile=dev.xgeneration.beast.BeastHuman.entryStage(p,profile);
        if(profile==null||!installedGene(profile)||p.isSpectator()||!p.isAlive())return false;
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
        /** Resolves a contacted workstation section to its shared energy storage. */
        public static StorageBay powerTarget(Level level,BlockPos partPos,BlockState partState){
            if(!partState.is(EDITOR.get()))return null;
            BlockPos anchor=base(partState,partPos);
            if(!level.hasChunkAt(anchor))return null;
            var root=level.getBlockState(anchor);
            if(!root.is(EDITOR.get())||root.getValue(FACING)!=partState.getValue(FACING))return null;
            if(partState.getValue(PART)>BASE&&root.getValue(PART)!=BASE)return null;
            return bay(level,anchor);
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
        @Override public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level,BlockState state,BlockEntityType<T> kind){
            if(level.isClientSide||state.getValue(PART)>BASE||kind!=BAY.get())return null;
            return (world,pos,current,be)->{if(be instanceof StorageBay b)b.tick();};
        }
        @Override public InteractionResult use(BlockState state,Level l,BlockPos pos,Player p,InteractionHand hand,BlockHitResult hit){
            if(p.isSpectator())return InteractionResult.PASS;
            var origin=base(state,pos);
            int part=state.getValue(PART);
            if(part>BASE&&l.getBlockState(origin)!=state.setValue(PART,BASE))return InteractionResult.PASS;
            if(l.isClientSide)return InteractionResult.SUCCESS;
            if(!(p instanceof ServerPlayer sp))return InteractionResult.PASS;
            var bay=ensureBay(l,origin);
            if(bay==null)return InteractionResult.PASS;
            var held=p.getItemInHand(hand);
            boolean legacy=part==LEGACY;
            boolean rack=part==RACK||(legacy&&hit.getDirection()==state.getValue(FACING).getClockWise());
            boolean computer=part==COMPUTER||(legacy&&!rack);
            if(!rack&&!computer){
                sp.displayClientMessage(Component.translatable("gui.xgeneration.lab.use_computer"),true);
                return InteractionResult.CONSUME;
            }
            if(computer&&p.isShiftKeyDown()&&bay.online()){
                bay.switchOff();
                l.playSound(null,pos,net.minecraft.sounds.SoundEvents.BEACON_DEACTIVATE,net.minecraft.sounds.SoundSource.BLOCKS,.6f,1.4f);
                return InteractionResult.CONSUME;
            }
            if(!bay.online()){
                if(computer&&bay.bootRemaining()==0&&bay.startBoot()){
                    l.playSound(null,pos,net.minecraft.sounds.SoundEvents.BEACON_ACTIVATE,net.minecraft.sounds.SoundSource.BLOCKS,.7f,1.3f);
                }else if(bay.bootRemaining()>0)sp.displayClientMessage(Component.translatable("gui.xgeneration.lab.booting"),true);
                else if(computer)sp.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_power",BOOT_COST),true);
                else sp.displayClientMessage(Component.translatable("gui.xgeneration.lab.switch_on_first"),true);
                return InteractionResult.CONSUME;
            }
            if(rack&&(held.is(STORAGE.get())||(held.isEmpty()&&p.isShiftKeyDown()))){
                int i=legacy?0:clickedSocket(state,origin,hit);
                if(held.is(STORAGE.get())){
                    if(bay.get(i).isEmpty()){
                        bay.put(i,held.split(1));sp.getInventory().setChanged();
                        sp.displayClientMessage(Component.translatable("message.xgeneration.genetics.docked",i+1),true);
                    }else sp.displayClientMessage(Component.translatable("message.xgeneration.genetics.occupied"),true);
                }else{
                    var stack=bay.get(i);
                    if(!stack.isEmpty()){bay.put(i,ItemStack.EMPTY);if(!sp.getInventory().add(stack))sp.drop(stack,false);}
                }
                return InteractionResult.CONSUME;
            }
            if(bay.energyAvailable()==0){
                sp.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_power",1),true);
                return InteractionResult.CONSUME;
            }
            var provider=new SimpleMenuProvider((id,inventory,player)->new GeneMenu(id,inventory,origin,rack),
                Component.translatable(rack?"gui.xgeneration.lab.rack_title":"block.xgeneration.gene_editor"));
            NetworkHooks.openScreen(sp,provider,buf->{buf.writeBlockPos(origin);buf.writeBoolean(rack);});
            return InteractionResult.CONSUME;
        }
    }
    public static final class StorageBay extends BlockEntity implements Container {
        private final net.minecraft.core.NonNullList<ItemStack> cells=net.minecraft.core.NonNullList.withSize(CELL_COUNT,ItemStack.EMPTY);
        private final dev.xgeneration.LinearMachineEnergy charge=new dev.xgeneration.LinearMachineEnergy(ENERGY_CAPACITY,
            ()->!isRemoved()&&level!=null&&!level.isClientSide,()->level.getGameTime(),()->{setChanged();dirtyDisplay=true;});
        private LazyOptional<IEnergyStorage> energyCap=LazyOptional.of(()->charge);
        private boolean powered, brewActive, catalystCommitted, dirtyDisplay;
        private ItemStack scanInput=ItemStack.EMPTY, scanResult=ItemStack.EMPTY;
        private int scanTicks;
        private int boot, brewProgress, brewPurity, waterMb, brewDraw=BREW_DRAW, brewWaterRate;
        private long shutdownAt, waterSnapshotAt;
        private boolean wasViewed, brewLabOutfit;
        private int brewDuration=BREW_TICKS;
        private int queuedWater;
        public int energyStored(){return charge.getEnergyStored();}
        public int energyAvailable(){return charge.available();}
        public boolean online(){return powered&&boot==0;}
        public int waterMb(){return waterMb;}
        public float displayWaterMb(float partial){
            if(queuedWater==0||level==null||!level.isClientSide)return waterMb;
            float elapsed=Math.max(0,(level.getGameTime()-waterSnapshotAt)+partial);
            return waterMb+Math.min(queuedWater,WATER_PER_TICK*elapsed);
        }
        public int bootRemaining(){return boot;}
        public boolean brewing(){return brewActive;}
        public boolean scanning(){return !scanResult.isEmpty();}
        public int scanProgress(){return scanning()?scanTicks:-1;}
        private void startScan(ItemStack current,ItemStack analyzed){
            scanInput=current.copy();
            scanResult=analyzed;
            scanTicks=0;
            sync();
        }
        private void clearScan(){
            scanInput=ItemStack.EMPTY;
            scanResult=ItemStack.EMPTY;
            scanTicks=0;
            sync();
        }
        public int brewingProgress(){return brewProgress;}
        public boolean spend(int cost){return online()&&charge.reserve(cost);}
        private boolean startBoot(){
            if(powered||boot!=0||!charge.reserve(BOOT_COST))return false;
            boot=BOOT_TICKS;
            sync();
            return true;
        }
        private void switchOff(){powered=false;boot=0;shutdownAt=0;sync();}
        private void startBrew(int purity,boolean catalyst,boolean labOutfit){
            brewWaterRate=BREW_WATER/BREW_TICKS;
            brewLabOutfit=labOutfit;
            brewDuration=labOutfit?LAB_BREW_TICKS:BREW_TICKS;
            brewActive=true;brewProgress=0;brewPurity=purity;catalystCommitted=catalyst;brewDraw=BREW_DRAW;
            sync();
        }
        private int nextBrewCost(int total){
            return total*(brewProgress+1)/brewDuration-total*brewProgress/brewDuration;
        }
        private int brewEnergyNow(){return brewLabOutfit?nextBrewCost(BREW_ENERGY):brewDraw;}
        private int brewWaterNow(){return brewLabOutfit?nextBrewCost(BREW_WATER):brewWaterRate;}
        private boolean brewCanRun(){return brewActive&&online()&&waterMb>=brewWaterNow()&&energyAvailable()>=brewEnergyNow();}
        private boolean viewed(){
            for(var p:level.players()){
                if(p instanceof ServerPlayer sp&&sp.containerMenu instanceof GeneMenu m&&m.pos.equals(worldPosition)
                    &&sp.isAlive()&&!sp.isSpectator()&&m.stillValid(sp))return true;
            }
            return false;
        }
        private void tick(){
            long now=level.getGameTime();
            charge.settle();
            if(powered&&boot==0){
                boolean viewer=viewed();
                if(viewer||wasViewed||shutdownAt==0){
                    shutdownAt=now+ON_TICKS;
                    if(!viewer||!wasViewed||now%20==0)setChanged();
                }else if(now>=shutdownAt)switchOff();
                wasViewed=viewer;
            }
            if(queuedWater>0){
                int step=Math.min(queuedWater,WATER_PER_TICK);
                waterMb+=step;queuedWater-=step;
                setChanged();dirtyDisplay=true;
                if(queuedWater==0)sync();
            }
            if(online()&&queuedWater==0&&waterMb<WATER_CAPACITY&&!cells.get(WATER_BAY).isEmpty()){
                var pour=ChamberWater.drainContainer(cells.get(WATER_BAY),WATER_CAPACITY-waterMb);
                if(pour!=null){
                    queuedWater=pour.amount();
                    cells.set(WATER_BAY,pour.container());
                    sync();
                    level.playSound(null,worldPosition,net.minecraft.sounds.SoundEvents.BUCKET_EMPTY,
                        net.minecraft.sounds.SoundSource.BLOCKS,.65f,1.07f);
                }
            }
            if(boot>0){
                boot--;setChanged();
                if(boot==0){powered=true;shutdownAt=now+ON_TICKS;sync();}
                else dirtyDisplay=true;
            }
            if(scanning()){
                if(!ItemStack.matches(scanInput,cells.get(LAB_BAY)))clearScan();
                else if(online()){
                    scanTicks++;
                    setChanged();
                    if(scanTicks>=SCAN_TICKS){
                        cells.set(LAB_BAY,scanResult);
                        clearScan();
                        level.playSound(null,worldPosition,net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                            net.minecraft.sounds.SoundSource.BLOCKS,.45f,1.24f);
                    }
                }
            }
            if(brewCanRun()&&charge.spendTick(brewEnergyNow())){
                waterMb-=brewWaterNow();
                brewProgress++;
                if(brewProgress>=brewDuration){
                    var sample=cells.get(LAB_BAY);
                    boolean bloodSample=BloodSyringe.filled(sample);
                    var result=bloodSample
                        ?BloodSyringe.brewSerum(sample)
                        :(dev.xgeneration.beast.BeastHuman.sample(sample)
                            ?dev.xgeneration.beast.BeastHuman.brewAntidote(sample,GeneAnalysis.read(sample).furIntegrity(),brewLabOutfit)
                            :activatorDose(brewPurity));
                    cells.set(LAB_BAY,bloodSample?new ItemStack(SYRINGE.get()):ItemStack.EMPTY);
                    cells.set(BOTTLE_BAY,result);
                    brewProgress=0;brewActive=false;catalystCommitted=false;brewWaterRate=0;brewLabOutfit=false;brewDuration=BREW_TICKS;
                    sync();
                    level.playSound(null,worldPosition,net.minecraft.sounds.SoundEvents.BREWING_STAND_BREW,net.minecraft.sounds.SoundSource.BLOCKS,.75f,1.12f);
                }
            }
            if(dirtyDisplay&&(level.getGameTime()&3)==0)sync();
        }
        @Override public <T> LazyOptional<T> getCapability(Capability<T> cap,Direction side){
            if(cap==ForgeCapabilities.ENERGY)return energyCap.cast();
            return super.getCapability(cap,side);
        }
        @Override public void invalidateCaps(){super.invalidateCaps();energyCap.invalidate();}
        @Override public void reviveCaps(){super.reviveCaps();energyCap=LazyOptional.of(()->charge);}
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
            dirtyDisplay=false;
            setChanged();
            if(level!=null&&!level.isClientSide)level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
        }
        private void dropAll(Level l,BlockPos p){
            if(catalystCommitted)Containers.dropItemStack(l,p.getX()+.5,p.getY()+.5,p.getZ()+.5,new ItemStack(Items.AMETHYST_SHARD));
            for(int i=0;i<cells.size();i++){
                var stack=cells.set(i,ItemStack.EMPTY);
                if(!stack.isEmpty())Containers.dropItemStack(l,p.getX()+.5,p.getY()+.5,p.getZ()+.5,stack);
            }
        }
        @Override public void load(CompoundTag tag){
            super.load(tag);cells.clear();ContainerHelper.loadAllItems(tag,cells);
            scanInput=ItemStack.of(tag.getCompound("ScanInput"));
            scanResult=ItemStack.of(tag.getCompound("ScanResult"));
            scanTicks=Math.max(0,Math.min(SCAN_TICKS-1,tag.getInt("ScanProgress")));
            waterMb=Math.max(0,Math.min(WATER_CAPACITY,tag.getInt("SpecimenWaterMb")));
            queuedWater=Math.max(0,Math.min(WATER_CAPACITY-waterMb,tag.getInt("SpecimenPourMb")));
            waterSnapshotAt=tag.getLong("SpecimenWaterAt");
            charge.restore(tag.getInt("ForgeEnergy"),tag.getInt("PendingActionFE"));powered=tag.getBoolean("ConsoleOn");
            boot=Math.max(0,Math.min(BOOT_TICKS,tag.getInt("BootTicks")));
            shutdownAt=Math.max(0,tag.getLong("ConsoleShutdownAt"));
            brewActive=tag.getBoolean("Brewing");
            int savedDraw=tag.getInt("BrewFePerTick");
            brewDraw=brewActive&&(savedDraw==0||savedDraw==48)?48:BREW_DRAW;
            brewWaterRate=brewActive&&tag.getInt("BrewWaterPerTick")==BREW_WATER/BREW_TICKS?BREW_WATER/BREW_TICKS:0;
            brewLabOutfit=brewActive&&tag.getBoolean("BrewLabOutfit");
            brewDuration=brewLabOutfit?LAB_BREW_TICKS:BREW_TICKS;
            brewProgress=Math.max(0,Math.min(brewDuration-1,tag.getInt("BrewProgress")));
            brewPurity=Math.max(1,Math.min(100,tag.getInt("BrewPurity")));catalystCommitted=tag.getBoolean("BrewCatalyst");
        }
        @Override protected void saveAdditional(CompoundTag tag){
            super.saveAdditional(tag);ContainerHelper.saveAllItems(tag,cells);
            if(scanning()){
                tag.put("ScanInput",scanInput.save(new CompoundTag()));
                tag.put("ScanResult",scanResult.save(new CompoundTag()));
                tag.putInt("ScanProgress",scanTicks);
            }
            tag.putInt("SpecimenWaterMb",waterMb);
            tag.putInt("SpecimenPourMb",queuedWater);
            tag.putLong("SpecimenWaterAt",level==null?waterSnapshotAt:level.getGameTime());
            tag.putInt("PendingActionFE",charge.reserved());
            tag.putInt("ForgeEnergy",energyStored());tag.putBoolean("ConsoleOn",powered);tag.putInt("BootTicks",boot);
            tag.putBoolean("Brewing",brewActive);tag.putInt("BrewProgress",brewProgress);
            tag.putBoolean("BrewLabOutfit",brewLabOutfit);
            tag.putInt("BrewWaterPerTick",brewWaterRate);
            tag.putInt("BrewFePerTick",brewDraw);tag.putLong("ConsoleShutdownAt",shutdownAt);
            tag.putInt("BrewPurity",brewPurity);tag.putBoolean("BrewCatalyst",catalystCommitted);
        }
        @Override public CompoundTag getUpdateTag(){
            var tag=saveWithoutMetadata();
            tag.remove("ScanInput");tag.remove("ScanResult");tag.remove("ScanProgress");
            return tag;
        }
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    }
    public static final class GeneMenu extends AbstractContainerMenu {
        private final BlockPos pos;
        private final boolean storageMode;
        private final ContainerData machineData;
        public GeneMenu(int id,Inventory inv,FriendlyByteBuf buf){this(id,inv,buf.readBlockPos(),buf.readBoolean());}
        public GeneMenu(int id,Inventory inv,BlockPos pos){this(id,inv,pos,false);}
        public boolean storageMode(){return storageMode;}
        static final int BAY_X=15, BAY_Y=36, BAY_GAP=78;
        static final int LAB_X=15, LAB_Y=34, BOTTLE_X=300, BOTTLE_Y=90, WATER_X=146, WATER_Y=184;
        static final int INV_X=176, INV_Y=132, INV_DX=16, INV_DY=17, HOTBAR_Y=186;
        public GeneMenu(int id,Inventory inv,BlockPos pos,boolean storageMode){
            super(MENU.get(),id);
            this.storageMode=storageMode;
            this.pos=pos;
            var serverBay=inv.player.level().isClientSide?null:bay(inv.player);
            machineData=serverBay==null?new SimpleContainerData(12):new ContainerData(){
                @Override public int get(int i){return switch(i){
                    case 0 -> serverBay.energyStored();case 1 -> serverBay.brewingProgress();
                    case 2 -> serverBay.brewing()?1:0;case 3 -> serverBay.online()?1:0;case 4 -> serverBay.waterMb();case 5 -> serverBay.queuedWater;case 6 -> serverBay.energyAvailable();case 7 -> serverBay.scanProgress()+1;case 8 -> serverBay.brewDuration;case 9 -> serverBay.brewCanRun()?1:0;
                    case 10 -> storageMode && Genetics.active(inv.player)!=null?1:0;
                    case 11 -> !storageMode && canBrew(serverBay,inv.player)?1:0;
                    default -> 0;
                };}
                @Override public void set(int i,int value){}
                @Override public int getCount(){return 12;}
            };
            addDataSlots(machineData);
            Container cells=inv.player.level().isClientSide ? new SimpleContainer(CELL_COUNT) : bay(inv.player);
            if(cells==null)cells=new SimpleContainer(CELL_COUNT);
            for(int i=0;i<2;i++){
                final boolean returning=i==RIGHT_BAY;
                addSlot(new Slot(cells,i,BAY_X+i*BAY_GAP,BAY_Y){
                @Override public boolean isActive(){return storageMode;}
                @Override public boolean mayPickup(Player p){return storageMode;}
                    @Override public int getMaxStackSize(){return 1;}
                    @Override public boolean mayPlace(ItemStack stack){
                        return storageMode&&stack.is(STORAGE.get())&&(!returning||Storage.sample(stack)==null);
                    }
                });
            }
            addSlot(new Slot(cells,LAB_BAY,LAB_X,LAB_Y){
                @Override public boolean isActive(){return !storageMode;}
                @Override public boolean mayPickup(Player p){return !storageMode&&!brewing()&&!scanning();}
                @Override public int getMaxStackSize(){return 1;}
                @Override public boolean mayPlace(ItemStack stack){return !storageMode&&!brewing()&&!scanning()&&GeneSurvey.canAnalyse(stack)&&(!dev.xgeneration.beast.BeastHuman.sample(stack)
                    ||dev.xgeneration.beast.BeastHuman.canAnalyseFur(stack,inv.player));}
                @Override public void setChanged(){super.setChanged();if(container instanceof StorageBay b)b.sync();}
            });
            addSlot(new Slot(cells,BOTTLE_BAY,BOTTLE_X,BOTTLE_Y){
                @Override public boolean isActive(){return !storageMode;}
                @Override public boolean mayPickup(Player p){return !storageMode&&!brewing();}
                @Override public int getMaxStackSize(){return 1;}
                @Override public boolean mayPlace(ItemStack stack){return !storageMode&&!brewing()&&stack.is(Items.GLASS_BOTTLE);}
                @Override public void setChanged(){super.setChanged();if(container instanceof StorageBay b)b.sync();}
            });
            addSlot(new Slot(cells,WATER_BAY,WATER_X,WATER_Y){
                @Override public boolean isActive(){return !storageMode;}
                @Override public boolean mayPickup(Player p){return !storageMode;}
                @Override public int getMaxStackSize(){return 1;}
                @Override public boolean mayPlace(ItemStack stack){
                    return !storageMode&&powered()&&machineData.get(5)==0&&ChamberWater.acceptsContainer(stack,WATER_CAPACITY-waterMb());
                }
            });
            for(int row=0;row<3;row++)for(int col=0;col<9;col++)
                addSlot(new Slot(inv,9+row*9+col,INV_X+col*INV_DX,INV_Y+row*INV_DY));
            for(int col=0;col<9;col++)addSlot(new Slot(inv,col,INV_X+col*INV_DX,HOTBAR_Y));
        }
        // Eligibility is per viewer, even when several players share the same machine.
        private static boolean canBrew(StorageBay bay,Player p){
            if(!bay.online()||bay.brewing()||bay.scanning()||bay.energyAvailable()<BREW_ENERGY
                    ||bay.waterMb()<BREW_WATER||!bay.get(BOTTLE_BAY).is(Items.GLASS_BOTTLE))return false;
            var sample=bay.get(LAB_BAY);
            if(!GeneSurvey.canAnalyse(sample))return false;
            var lab=GeneAnalysis.read(sample);
            if(BloodSyringe.filled(sample))return lab.scanned()&&BloodSyringe.hasAnyFactor(sample);
            if(!lab.scanned()||!lab.ready())return false;
            if(dev.xgeneration.beast.BeastHuman.sample(sample))
                return dev.xgeneration.beast.BeastHuman.canAnalyseFur(sample,p);
            return lab.perfect()||p.getAbilities().instabuild||find(p.getInventory(),Items.AMETHYST_SHARD)>=0;
        }
        public boolean hasGene(){return machineData.get(10)!=0;}
        public boolean canBottle(){return machineData.get(11)!=0;}
        public int energyStored(){return machineData.get(0);}
        public int energyAvailable(){return machineData.get(6);}
        public int waterMb(){return machineData.get(4);}
        public int brewProgress(){return machineData.get(1);}
        public int brewDuration(){return machineData.get(8)==LAB_BREW_TICKS?LAB_BREW_TICKS:BREW_TICKS;}
        public boolean brewCanRun(){return machineData.get(9)!=0;}
        public int scanProgress(){return machineData.get(7)-1;}
        public boolean scanning(){return scanProgress()>=0;}
        public boolean brewing(){return machineData.get(2)!=0;}
        public boolean powered(){return machineData.get(3)!=0;}
        public StorageBay bay(Player p){return Editor.bay(p.level(),pos);}
        @Override public boolean stillValid(Player p){
            return p.level().isClientSide||(bay(p)!=null&&bay(p).online()&&stillValid(ContainerLevelAccess.create(p.level(),pos),p,EDITOR.get()));
        }
        @Override public void clicked(int slot,int button,ClickType type,Player player){
            if(slot>=0&&slot<CELL_COUNT&&(type==ClickType.CLONE||!getSlot(slot).isActive()))return;
            super.clicked(slot,button,type,player);
        }
        @Override public ItemStack quickMoveStack(Player p,int index){
            if(index<0||index>=slots.size())return ItemStack.EMPTY;
            var slot=getSlot(index);
            if(!slot.isActive()||!slot.hasItem()||!slot.mayPickup(p))return ItemStack.EMPTY;
            var stack=slot.getItem();
            var original=stack.copy();
            if(index<CELL_COUNT){
                if(!moveItemStackTo(stack,CELL_COUNT,slots.size(),true))return ItemStack.EMPTY;
            }else if(storageMode&&stack.is(STORAGE.get())){
                boolean moved=Storage.sample(stack)==null&&moveItemStackTo(stack,RIGHT_BAY,RIGHT_BAY+1,false);
                if(!moved&&!moveItemStackTo(stack,LEFT_BAY,LEFT_BAY+1,false))return ItemStack.EMPTY;
            }else if(!storageMode&&GeneSurvey.canAnalyse(stack)){
                if(!moveItemStackTo(stack,LAB_BAY,LAB_BAY+1,false))return ItemStack.EMPTY;
            }else if(!storageMode&&stack.is(Items.GLASS_BOTTLE)){
                if(!moveItemStackTo(stack,BOTTLE_BAY,BOTTLE_BAY+1,false))return ItemStack.EMPTY;
            }else if(!storageMode&&getSlot(WATER_BAY).mayPlace(stack)){
                if(!moveItemStackTo(stack,WATER_BAY,WATER_BAY+1,false))return ItemStack.EMPTY;
            }else return ItemStack.EMPTY;
            if(stack.isEmpty())slot.set(ItemStack.EMPTY);else slot.setChanged();
            slot.onTake(p,stack);
            return original;
        }
        @Override public boolean clickMenuButton(Player p,int button){
            if(!(p instanceof ServerPlayer server)||!stillValid(p)||!p.isAlive()||p.isSpectator()||button<0)return false;
            int action=button/2;
            var bay=bay(p);
            if(bay==null||!bay.online())return false;
            if(button>=GeneAnalysis.REMOVE_BASE && button<=GeneAnalysis.BOTTLE){
                return !storageMode&&analyse(server,bay,button);
            }else if(storageMode&&action==ACTION_APPLY){
                // Left bay holds the target gene to obtain; if the player already holds an X-gene,
                // the right bay must hold an empty storage to receive the current gene during the swap.
                var left=bay.get(LEFT_BAY);
                var targetId=left.is(STORAGE.get())?Storage.sample(left):null;
                var currentId=active(p);
                if(targetId==null||retired(targetId)||targetId.equals(currentId)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.unavailable"),true);
                    return false;
                }
                ItemStack right=bay.get(RIGHT_BAY);
                if(currentId!=null&&(!right.is(STORAGE.get())||Storage.sample(right)!=null)){
                    server.displayClientMessage(Component.translatable("message.xgeneration.genetics.need_return_bay"),true);
                    return false;
                }
                var priorMaterial=FeralImplants.POWER.equals(currentId)?FeralImplants.material(p):null;
                if(!requirePower(server,bay,STORAGE_COST))return false;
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
            }else if(storageMode&&action==ACTION_EXTRACT){
                var id=active(p);
                var dest=bay.get(RIGHT_BAY);
                if(!dest.is(STORAGE.get())||Storage.sample(dest)!=null)dest=bay.get(LEFT_BAY);
                if(!dest.is(STORAGE.get())||Storage.sample(dest)!=null||id==null||!requirePower(server,bay,STORAGE_COST)||!SuperpowerUtil.removeSuperpower(p,id))return false;
                dest.getOrCreateTag().putString(Storage.SAMPLE,id.toString());
                FeralImplants.saveSample(dest,FeralImplants.POWER.equals(id)?FeralImplants.material(p):null);
                if(FeralImplants.POWER.equals(id)) FeralImplants.loadSample(server,null);
                bay.sync();
                server.displayClientMessage(Component.translatable("message.xgeneration.genetics.extracted",name(id)),true);
            }else return false;
            return true;
        }
    }
    private static boolean requirePower(ServerPlayer p,StorageBay bay,int cost){
        if(bay.spend(cost))return true;
        p.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_power",cost),true);
        return false;
    }
    private static boolean analyse(ServerPlayer p,StorageBay bay,int button){
        var sample=bay.get(LAB_BAY);
        if(!GeneSurvey.canAnalyse(sample)||bay.brewing()||bay.scanning())return false;
        boolean blood=BloodSyringe.filled(sample);
        boolean fur=dev.xgeneration.beast.BeastHuman.sample(sample);
        if(fur&&!dev.xgeneration.beast.BeastHuman.canAnalyseFur(sample,p)){
            p.displayClientMessage(Component.translatable("gui.xgeneration.lab.fur_owner"),true);
            return false;
        }
        if(button==GeneAnalysis.SCAN||button==GeneAnalysis.RESCAN){
            var current=GeneAnalysis.read(sample);
            boolean rescanning=button==GeneAnalysis.RESCAN;
            if(rescanning?(!current.scanned()||current.done()||(fur&&current.coreTooDamaged())):current.scanned())return false;
            if(!requirePower(p,bay,rescanning?RESCAN_COST:SCAN_COST))return false;
            var result=sample.copy();
            var prepared=new GeneAnalysis(result);
            if(rescanning)prepared.resetForRescan();
            else{
                if(fur)dev.xgeneration.beast.BeastHuman.bindFurOnScan(result,p);
                prepared.scan(p);
                if(blood)result.getOrCreateTag().putBoolean("Analyzed",true);
            }
            bay.startScan(sample,result);
            p.containerMenu.broadcastChanges();
            return true;
        }
        var lab=new GeneAnalysis(sample);
        if(!lab.scanned())return false;
        if(button==GeneAnalysis.BOTTLE){
            if(blood?!BloodSyringe.hasAnyFactor(sample):!lab.ready())return false;
            var inv=p.getInventory();
            boolean noCatalyst=blood||fur||lab.perfect();
            int shard=noCatalyst?-1:find(inv,Items.AMETHYST_SHARD);
            if(!bay.get(BOTTLE_BAY).is(Items.GLASS_BOTTLE)||(!p.getAbilities().instabuild&&!noCatalyst&&shard<0)){
                p.displayClientMessage(Component.translatable("gui.xgeneration.lab.reagents"),true);
                return false;
            }
            if(bay.waterMb()<BREW_WATER){
                p.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_water",BREW_WATER),true);
                return false;
            }
            if(bay.energyAvailable()<BREW_ENERGY){
                p.displayClientMessage(Component.translatable("gui.xgeneration.lab.need_power",BREW_ENERGY),true);
                return false;
            }
            boolean catalyst=shard>=0&&!p.getAbilities().instabuild;
            if(catalyst){inv.getItem(shard).shrink(1);inv.setChanged();}
            bay.startBrew(lab.purity(),catalyst,fur&&dev.xgeneration.beast.BeastHuman.wearingLabOutfit(p));
        }else if(button>=GeneAnalysis.CUT_BASE&&button<GeneAnalysis.CUT_BASE+GeneAnalysis.LINKS){
            int link=button-GeneAnalysis.CUT_BASE;
            if(fur&&lab.coreTooDamaged()||!lab.canEdit(link)||!requirePower(p,bay,EDIT_COST)||!lab.cut(link))return false;
        }else if(button>GeneAnalysis.REMOVE_BASE&&button<GeneAnalysis.REMOVE_BASE+GeneAnalysis.NODES){
            int n=button-GeneAnalysis.REMOVE_BASE;
            if(fur&&(lab.done()||lab.coreTooDamaged())||!lab.alive(n)||!requirePower(p,bay,EDIT_COST)||!lab.remove(n))return false;
        }else return false;
        bay.sync();
        if(fur&&lab.advanceFurRound()){
            if(lab.done()){
                p.displayClientMessage(Component.translatable("gui.xgeneration.lab.fur_complete"),true);
            }else p.displayClientMessage(Component.translatable("gui.xgeneration.lab.fur_next",lab.round()),true);
            bay.sync();
        }
        p.containerMenu.broadcastChanges();
        return true;
    }
    private static int find(Inventory inv,Item item){
        for(int i=0;i<inv.items.size();i++)if(inv.getItem(i).is(item))return i;
        return -1;
    }

    private static final class Activator extends Item {
        Activator(Properties props){super(props);}
        @Override public int getUseDuration(ItemStack stack){return 18;}
        @Override public UseAnim getUseAnimation(ItemStack stack){return UseAnim.DRINK;}
        @Override public InteractionResultHolder<ItemStack> use(Level level,Player p,InteractionHand hand){
            var stack=p.getItemInHand(hand);
            if(p.isSpectator())return InteractionResultHolder.fail(stack);
            if(active(p)!=null||(!level.isClientSide&&XGene.hasXGene(p))){
                if(!level.isClientSide)p.displayClientMessage(Component.translatable("message.xgeneration.genetics.store_first"),true);
                return InteractionResultHolder.fail(stack);
            }
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(stack);
        }
        @Override public ItemStack finishUsingItem(ItemStack stack,Level world,LivingEntity entity){
            return entity instanceof ServerPlayer p?inject(p,stack,p.getRandom().nextFloat()):stack;
        }
        @Override public void appendHoverText(ItemStack stack,Level level,List<Component> tip,TooltipFlag flag){
            int purity=activatorPurity(stack),chance=GeneAnalysis.successBasis(purity);
            tip.add(Component.translatable("gui.xgeneration.lab.odds",purity,GeneAnalysis.percent(chance),GeneAnalysis.percent(10000-chance)).withStyle(net.minecraft.ChatFormatting.RED));
            tip.add(Component.translatable("gui.xgeneration.lab.inject_hint").withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }

    static int activatorPurity(ItemStack stack){
        var tag=stack.getTag();
        return tag!=null&&tag.contains("XGenePurity")?Math.max(1,Math.min(100,tag.getInt("XGenePurity"))):100;
    }

    private static void consumeDose(ServerPlayer p,ItemStack stack){
        if(p.getAbilities().instabuild)return;
        stack.shrink(1);
        var bottle=new ItemStack(Items.GLASS_BOTTLE);
        if(!p.getInventory().add(bottle))p.drop(bottle,false);
    }

    static ItemStack inject(ServerPlayer p,ItemStack stack,float rollChance){
        if(!stack.is(ACTIVATOR.get())||!p.isAlive()||p.isSpectator()||active(p)!=null||XGene.hasXGene(p))return stack;
        var pool=XGene.availablePowers(p.serverLevel());
        if(pool.isEmpty()){
            p.displayClientMessage(Component.translatable("message.xgeneration.genetics.no_pool"),true);
            return stack;
        }
        if(rollChance*10000>=GeneAnalysis.successBasis(activatorPurity(stack))){
            consumeDose(p,stack);
            var deathKey=net.minecraft.resources.ResourceKey.create(Registries.DAMAGE_TYPE,XGeneration.id("gene_rejection"));
            var type=p.serverLevel().registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(deathKey);
            var source=new net.minecraft.world.damagesource.DamageSource(type);
            p.hurt(source,Float.MAX_VALUE);
            return stack;
        }
            var roll=pool.get(p.getRandom().nextInt(pool.size()));
            if(!activate(p,roll))return stack;
            if(FeralImplants.POWER.equals(roll))FeralImplants.loadSample(p,null);
            consumeDose(p,stack);
            p.getCooldowns().addCooldown(ACTIVATOR.get(),25);
            p.playSound(net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP,.7f,1.25f);
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,p.getX(),p.getY()+1,p.getZ(),16,.25,.4,.25,.02);
            p.displayClientMessage(Component.translatable("message.xgeneration.genetics.awakened",name(dev.xgeneration.beast.BeastHuman.entryStage(p,roll))),true);
            return stack;
    }

    public static final class Storage extends Item {
        static final String SAMPLE="XGeneSample";
        Storage(Properties p){super(p);}
        public static ResourceLocation sample(ItemStack stack){
            var tag=stack.getTag();var id=tag==null?null:ResourceLocation.tryParse(tag.getString(SAMPLE));
            // Keep old encodings read-only and occupied; never overwrite them as empty storage.
            return id!=null&&(installedGene(id)||retired(id))?id:null;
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
