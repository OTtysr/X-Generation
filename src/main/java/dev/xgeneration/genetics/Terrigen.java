package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.*;
import net.minecraft.world.level.block.state.properties.*;
import net.minecraft.world.phys.*;
import net.minecraft.world.phys.shapes.*;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.*;
import java.util.*;

public final class Terrigen {
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(ForgeRegistries.BLOCKS,XGeneration.ID);
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES=DeferredRegister.create(ForgeRegistries.ENTITY_TYPES,XGeneration.ID);
    private static final DeferredRegister<BlockEntityType<?>> TILES=DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES,XGeneration.ID);
    public static final RegistryObject<Block> ORE=BLOCKS.register("terrigen_ore",
        ()->new DropExperienceBlock(BlockBehaviour.Properties.of().strength(4,4).sound(SoundType.DEEPSLATE).requiresCorrectToolForDrops(),
            net.minecraft.util.valueproviders.UniformInt.of(1,3)));
    static final RegistryObject<ChamberShell> SHELL=BLOCKS.register("terrigen_shell",ChamberShell::new);
    public static final RegistryObject<Block> FRAME=BLOCKS.register("kree_frame",
        ()->new Block(BlockBehaviour.Properties.of().strength(4,10).sound(SoundType.METAL)));
    public static final RegistryObject<Block> CHAMBER=BLOCKS.register("terrigen_chamber",
        ()->new Block(BlockBehaviour.Properties.of().strength(5,12).sound(SoundType.AMETHYST).lightLevel(s->13)));
    public static final RegistryObject<Sublimator> MACHINE=BLOCKS.register("terrigen_sublimator",Sublimator::new);
    public static final RegistryObject<BlockEntityType<SublimationCore>> CORE=TILES.register("terrigen_core",
        ()->BlockEntityType.Builder.of(SublimationCore::new,MACHINE.get()).build(null));
    public static final RegistryObject<Item> CRYSTAL=ITEMS.register("terrigen_crystal",()->new Crystal(new Item.Properties()));
    public static final RegistryObject<Item> ORE_ITEM=ITEMS.register("terrigen_ore",()->new BlockItem(ORE.get(),new Item.Properties()));
    public static final RegistryObject<Item> MACHINE_ITEM=ITEMS.register("terrigen_sublimator",()->new BlockItem(MACHINE.get(),new Item.Properties()));
    public static final RegistryObject<EntityType<Mist>> MIST=ENTITIES.register("terrigen_mist",
        ()->EntityType.Builder.<Mist>of(Mist::new,MobCategory.MISC).sized(6,2.4f).clientTrackingRange(8).updateInterval(10).build(XGeneration.id("terrigen_mist").toString()));

    public static void register(IEventBus bus){BLOCKS.register(bus);ITEMS.register(bus);ENTITIES.register(bus);TILES.register(bus);}
    public static void fillTab(CreativeModeTab.Output out){out.accept(ORE_ITEM.get());out.accept(CRYSTAL.get());}
    static final class Crystal extends Item{
        Crystal(Properties p){super(p);}

        @Override public InteractionResult useOn(net.minecraft.world.item.context.UseOnContext context){
            Level level = context.getLevel();
            Player player = context.getPlayer();
            if (player instanceof ServerPlayer user && level.getBlockState(context.getClickedPos()).is(CHAMBER.get())
                    && !player.isSpectator()) {
                return startChamber(user,context.getClickedPos(),context.getHand());
            }
            if (level.isClientSide && level.getBlockState(context.getClickedPos()).is(CHAMBER.get()))
                return InteractionResult.SUCCESS;
            if (player == null || player.isSpectator()
                    || !level.getBlockState(context.getClickedPos()).is(Blocks.AMETHYST_BLOCK))
                return InteractionResult.PASS;
            if (level instanceof ServerLevel server && !player.getCooldowns().isOnCooldown(this)) {
                player.getCooldowns().addCooldown(this, 100);
                BlockPos lab = locateLab(server, context.getClickedPos());
                player.displayClientMessage(lab == null
                    ? Component.translatable("message.xgeneration.kree_silent")
                    : Component.translatable("message.xgeneration.kree_echo",lab.getX(),lab.getY(),lab.getZ()), false);
                server.playSound(null,context.getClickedPos(),SoundEvents.AMETHYST_BLOCK_CHIME,
                    SoundSource.BLOCKS,1f,lab == null ? .6f : 1.3f);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }

        static BlockPos locateLab(ServerLevel level, BlockPos origin){
            if (!level.dimension().equals(Level.OVERWORLD)) return null;
            var registry=level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.STRUCTURE);
            var entry=registry.getHolder(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.STRUCTURE,XGeneration.id("kree_lab")));
            if (entry.isEmpty()) return null;
            var result=level.getChunkSource().getGenerator().findNearestMapStructure(level,
                net.minecraft.core.HolderSet.direct(entry.get()),origin,3,false);
            if (result==null) return null;
            var start=level.getChunk(result.getFirst().getX() >> 4,result.getFirst().getZ() >> 4,
                net.minecraft.world.level.chunk.ChunkStatus.STRUCTURE_STARTS).getStartForStructure(entry.get().value());
            return start==null || !start.isValid() ? null : start.getBoundingBox().getCenter();
        }
        @Override public void appendHoverText(ItemStack item,Level level,List<Component> tooltip,TooltipFlag flag){
            tooltip.add(Component.translatable("tooltip.xgeneration.terrigen_crystal").withStyle(net.minecraft.ChatFormatting.GRAY));
            tooltip.add(Component.translatable("tooltip.xgeneration.kree_echo").withStyle(net.minecraft.ChatFormatting.AQUA));
        }
    }
    static boolean intact(Level level,BlockPos floor){
        if (!level.getBlockState(floor).is(CHAMBER.get())) return false;
        var lid=level.getBlockState(floor.above(4));
        if(lid.is(SHELL.get())){
            for(int i=1;i<=3;i++) if(!level.isEmptyBlock(floor.above(i))) return false;
            return ChamberShell.complete(level,floor,lid);
        }
        // Labs generated before the dedicated shell retain their original iron-frame check.
        if (!lid.is(Blocks.SEA_LANTERN)) return false;
        for (int y=1;y<=3;y++) {
            if (!level.isEmptyBlock(floor.above(y))) return false;
            for (int x : new int[]{-1,1}) for (int z : new int[]{-1,1})
            {
                var pillar=level.getBlockState(floor.offset(x,y,z));
                if (!pillar.is(FRAME.get()) && !pillar.is(Blocks.IRON_BLOCK)) return false;
            }
        }
        return true;
    }

    static InteractionResult startChamber(ServerPlayer user,BlockPos floor,InteractionHand hand){
        ServerLevel level=user.serverLevel();
        String error=null;
        if (!intact(level,floor)) error="damaged";
        else if (!user.blockPosition().equals(floor.above())) error="enter";
        else if (Genetics.active(user)!=null) error="immune";
        else if (!level.getEntitiesOfClass(Mist.class,new AABB(floor).inflate(3),
                m->m.chamber() && floor.equals(m.floor)).isEmpty()) error="busy";
        if (error!=null) {
            user.displayClientMessage(Component.translatable("message.xgeneration.chamber."+error),true);
            return InteractionResult.CONSUME;
        }
        Mist cloud=MIST.get().create(level);
        if (cloud!=null){
            cloud.floor=floor.immutable();
            cloud.subject=user.getUUID();
            cloud.hand=hand;
            cloud.getEntityData().set(Mist.CONFINED,true);
            cloud.setPos(floor.getX()+.5,floor.getY()+2.25,floor.getZ()+.5);
            if(level.addFreshEntity(cloud))
                level.playSound(null,floor,SoundEvents.BEACON_ACTIVATE,SoundSource.BLOCKS,.65f,1.4f);
        }
        return InteractionResult.CONSUME;
    }

    public static final class SublimationCore extends BlockEntity{
        private long began=-1;
        SublimationCore(BlockPos p,BlockState s){super(CORE.get(),p,s);}
        public long began(){return began;}
        void begin(long time){
            began=time;setChanged();
            if(level!=null)level.sendBlockUpdated(worldPosition,getBlockState(),getBlockState(),Block.UPDATE_CLIENTS);
        }
        @Override public void load(CompoundTag tag){super.load(tag);began=tag.contains("Begin")?tag.getLong("Begin"):-1;}
        @Override protected void saveAdditional(CompoundTag tag){super.saveAdditional(tag);tag.putLong("Begin",began);}
        @Override public CompoundTag getUpdateTag(){return saveWithoutMetadata();}
        @Override public ClientboundBlockEntityDataPacket getUpdatePacket(){return ClientboundBlockEntityDataPacket.create(this);}
    }
    public static final class Sublimator extends HorizontalDirectionalBlock implements EntityBlock {
        public static final BooleanProperty ACTIVE=BlockStateProperties.LIT;
        public static final BooleanProperty UPPER=BooleanProperty.create("upper");
        public static final IntegerProperty PHASE=IntegerProperty.create("phase",0,2);
        public static final int CHARGE_TICKS=34;
        private static final VoxelShape LOWER_SHAPE=Shapes.or(box(1,0,1,15,8,15),box(3,8,3,13,16,13));
        private static final VoxelShape UPPER_SHAPE=Shapes.or(box(3,0,3,13,7.5,13),box(5,7.5,5,11,10,11));
        Sublimator(){
            super(BlockBehaviour.Properties.of().strength(3,6).sound(SoundType.METAL).noOcclusion()
                .pushReaction(net.minecraft.world.level.material.PushReaction.BLOCK)
                .lightLevel(state->state.getValue(ACTIVE)?7:0));
            registerDefaultState(stateDefinition.any().setValue(FACING,Direction.NORTH).setValue(ACTIVE,false)
                .setValue(UPPER,false).setValue(PHASE,0));
        }
        @Override protected void createBlockStateDefinition(StateDefinition.Builder<Block,BlockState> b){b.add(FACING,ACTIVE,UPPER,PHASE);}
        @Override public BlockState getStateForPlacement(BlockPlaceContext c){
            var pos=c.getClickedPos().above();var world=c.getLevel();
            var s=defaultBlockState().setValue(FACING,c.getHorizontalDirection().getOpposite());
            return world.isInWorldBounds(pos)&&world.getWorldBorder().isWithinBounds(pos)&&world.isEmptyBlock(pos)
                &&world.isUnobstructed(s.setValue(UPPER,true),pos,CollisionContext.empty())?s:null;
        }
        @Override public void setPlacedBy(Level l,BlockPos pos,BlockState state,LivingEntity p,ItemStack stack){
            if(!l.isClientSide&&l.isEmptyBlock(pos.above()))l.setBlockAndUpdate(pos.above(),state.setValue(UPPER,true));
        }
        @Override public BlockState rotate(BlockState s,Rotation r){return s.setValue(FACING,r.rotate(s.getValue(FACING)));}
        @Override public BlockState mirror(BlockState s,Mirror m){return rotate(s,m.getRotation(s.getValue(FACING)));}
        @Override public VoxelShape getShape(BlockState s,BlockGetter l,BlockPos p,CollisionContext c){return s.getValue(UPPER)?UPPER_SHAPE:LOWER_SHAPE;}
        @Override public RenderShape getRenderShape(BlockState state){return state.getValue(UPPER)?RenderShape.INVISIBLE:RenderShape.MODEL;}
        @Override public BlockEntity newBlockEntity(BlockPos pos,BlockState state){return state.getValue(UPPER)?null:new SublimationCore(pos,state);}
        @Override public void onRemove(BlockState s,Level l,BlockPos pos,BlockState next,boolean moving){
            if(!next.is(this)&&!l.isClientSide){
                boolean upper=s.getValue(UPPER);BlockPos here=upper?pos.below():pos.above();
                var neighbor=l.getBlockState(here);
                if(neighbor.is(this)&&neighbor.getValue(UPPER)!=upper&&neighbor.getValue(FACING)==s.getValue(FACING))l.removeBlock(here,false);
            }
            super.onRemove(s,l,pos,next,moving);
        }
        private boolean hasOutlet(Level l,BlockPos pos,BlockState state){
            var top=l.getBlockState(pos.above());
            return ((top.is(this)&&top.getValue(UPPER)&&top.getValue(FACING)==state.getValue(FACING)) || top.isAir())
                && l.getBlockState(pos.above(2)).getCollisionShape(l,pos.above(2)).isEmpty();
        }
        @Override public InteractionResult use(BlockState s,Level l,BlockPos pos,Player player,InteractionHand hand,BlockHitResult hit){
            ItemStack in=player.getItemInHand(hand);
            if(!in.is(CRYSTAL.get())||player.isSpectator())return InteractionResult.PASS;
            if(s.getValue(UPPER)){
                pos=pos.below();s=l.getBlockState(pos);
                if(!s.is(this)||s.getValue(UPPER))return InteractionResult.PASS;
            }
            if(l instanceof ServerLevel server){
                if(s.getValue(ACTIVE)){
                    player.displayClientMessage(Component.translatable("message.xgeneration.terrigen.busy"),true);
                    return InteractionResult.CONSUME;
                }
                if(!hasOutlet(l,pos,s)){
                    player.displayClientMessage(Component.translatable("message.xgeneration.terrigen.blocked"),true);
                    return InteractionResult.CONSUME;
                }
                // Retrofit the upper part on the first cycle of an alpha.8 placed block.
                if(l.isEmptyBlock(pos.above())) {
                    BlockState tower=defaultBlockState().setValue(UPPER,true).setValue(FACING,s.getValue(FACING));
                    if(!l.isInWorldBounds(pos.above())||!l.isUnobstructed(tower,pos.above(),CollisionContext.empty()))return InteractionResult.CONSUME;
                    l.setBlockAndUpdate(pos.above(),tower);
                }
                if(!player.getAbilities().instabuild)in.shrink(1);
                server.setBlockAndUpdate(pos,s.setValue(ACTIVE,true).setValue(PHASE,1));
                if(server.getBlockEntity(pos) instanceof SublimationCore core)core.begin(server.getGameTime());
                server.scheduleTick(pos,this,CHARGE_TICKS);
                server.playSound(null,pos,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.BLOCKS,.85f,.7f);
            }
            return InteractionResult.sidedSuccess(l.isClientSide);
        }
        @Override public void tick(BlockState s,ServerLevel l,BlockPos p,RandomSource r){
            if(!s.getValue(ACTIVE)||s.getValue(UPPER))return;
            if(s.getValue(PHASE)!=1){l.setBlockAndUpdate(p,s.setValue(ACTIVE,false).setValue(PHASE,0));return;}
            if(!hasOutlet(l,p,s)){l.scheduleTick(p,this,20);return;}
            Mist cloud=MIST.get().create(l);
            if(cloud==null){l.scheduleTick(p,this,20);return;}
            cloud.setPos(p.getX()+.5,p.getY()+1.79,p.getZ()+.5);
            if(!l.addFreshEntity(cloud)){l.scheduleTick(p,this,20);return;}
            l.setBlockAndUpdate(p,s.setValue(PHASE,2));l.scheduleTick(p,this,Mist.LIFETIME);
            l.playSound(null,p,SoundEvents.BREWING_STAND_BREW,SoundSource.BLOCKS,.54f,1.28f);
        }
    }
    public static final class Mist extends Entity{
        public static final int LIFETIME=160,EXPOSURE=16;
        private static final EntityDataAccessor<Integer> CLOCK=SynchedEntityData.defineId(Mist.class,EntityDataSerializers.INT);
        private static final EntityDataAccessor<Boolean> CONFINED=SynchedEntityData.defineId(Mist.class,EntityDataSerializers.BOOLEAN);
        private UUID subject;
        private BlockPos floor;
        private InteractionHand hand;
        public boolean chamber(){return entityData.get(CONFINED);}
        private int elapsed;
        private final Set<UUID> processed=new HashSet<>();
        private final Map<UUID,Integer> exposure=new HashMap<>();
        public Mist(EntityType<?> type,Level level){super(type,level);noPhysics=true;setNoGravity(true);}
        @Override protected void defineSynchedData(){entityData.define(CLOCK,0);entityData.define(CONFINED,false);}
        public float clock(float partial){return Math.max(tickCount+partial,entityData.get(CLOCK)+partial);}
        public static float spread(float age){return Math.min(1, .18f+age*.029f);}
        @Override public void tick(){
            super.tick();
            if(!(level() instanceof ServerLevel server))return;
            if(++elapsed>=LIFETIME){discard();return;}
            if((elapsed&15)==0)entityData.set(CLOCK,elapsed);
            if (chamber()){tickChamber(server);return;}
            float radius=2.85f*spread(elapsed);
            var center=position();
            var bounds=new AABB(center.x-radius,center.y-1.18,center.z-radius,center.x+radius,center.y+1.6,center.z+radius);
            Set<UUID> inside=new HashSet<>();
            for(var p:server.getEntitiesOfClass(ServerPlayer.class,bounds,Player::isAlive)){
                UUID uuid=p.getUUID();
                if(p.isSpectator()||processed.contains(uuid))continue;
                var chest=p.position().add(0,p.getBbHeight()*.57,0);
                double dx=chest.x-center.x,dz=chest.z-center.z;
                if(dx*dx+dz*dz>radius*radius||Math.abs(chest.y-center.y)>1.27
                    ||blockedView(server,center,chest))continue;
                inside.add(uuid);
                if(exposure.merge(uuid,1,Integer::sum)<EXPOSURE)continue;
                exposure.remove(uuid);processed.add(uuid);
                if(Genetics.active(p)!=null)continue;
                var pool=Genetics.INHUMAN_PROFILES;
                var profile=pool.get(random.nextInt(pool.size()));
                if(Genetics.activate(p,profile)){
                    p.displayClientMessage(Component.translatable("message.xgeneration.terrigen.awakened",Genetics.name(profile)),true);
                    p.playSound(SoundEvents.AMETHYST_BLOCK_RESONATE,.8f,1.15f);
                }else p.displayClientMessage(Component.translatable("message.xgeneration.terrigen.no_slot"),true);
            }
            exposure.keySet().removeIf(uuid->!inside.contains(uuid));
        }
        // No crystal is reserved. Recheck the same hand and consume only after successful activation.
        private void tickChamber(ServerLevel level){
            if (!(level.getPlayerByUUID(subject) instanceof ServerPlayer p) || !p.isAlive() || p.isSpectator()
                    || !p.blockPosition().equals(floor.above()) || !p.getItemInHand(hand).is(CRYSTAL.get())
                    || Genetics.active(p)!=null || !intact(level,floor)){
                discard();
                return;
            }
            if(elapsed%10==0) p.displayClientMessage(Component.translatable("message.xgeneration.chamber.progress",elapsed),true);
            if(elapsed<100)return;
            var pool=Genetics.INHUMAN_PROFILES;
            var profile=pool.get(random.nextInt(pool.size()));
            if(Genetics.activate(p,profile)){
                if(!p.getAbilities().instabuild)p.getItemInHand(hand).shrink(1);
                p.displayClientMessage(Component.translatable("message.xgeneration.terrigen.awakened",Genetics.name(profile)),true);
                level.playSound(null,floor,SoundEvents.BEACON_POWER_SELECT,SoundSource.BLOCKS,1f,1.25f);
            }else p.displayClientMessage(Component.translatable("message.xgeneration.terrigen.no_slot"),true);
            discard();
        }
        private boolean blockedView(ServerLevel server,Vec3 from,Vec3 to){
            BlockPos source=BlockPos.containing(from.x,from.y-1,from.z);
            var trace=new ClipContext(from,to,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,this){
                @Override public VoxelShape getBlockShape(BlockState state,BlockGetter level,BlockPos at){
                    // The nozzle that emits the cloud cannot shield a player from its own mist.
                    return at.equals(source.above())&&state.is(MACHINE.get())?Shapes.empty():super.getBlockShape(state,level,at);
                }
            };
            return server.clip(trace).getType()!=HitResult.Type.MISS;
        }
        @Override protected void readAdditionalSaveData(CompoundTag tag){
            if(tag.hasUUID("Subject")){
                subject=tag.getUUID("Subject");
                floor=BlockPos.of(tag.getLong("Floor"));
                hand=tag.getBoolean("Offhand")?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND;
                entityData.set(CONFINED,true);
            }
            elapsed=tag.getInt("Elapsed");
            entityData.set(CLOCK,elapsed);
            for(Tag t:tag.getList("Processed",Tag.TAG_INT_ARRAY))processed.add(NbtUtils.loadUUID(t));
        }
        @Override protected void addAdditionalSaveData(CompoundTag tag){
            if(chamber()){
                tag.putUUID("Subject",subject);
                tag.putLong("Floor",floor.asLong());
                tag.putBoolean("Offhand",hand==InteractionHand.OFF_HAND);
            }
            tag.putInt("Elapsed",elapsed);ListTag list=new ListTag();
            for(var id:processed)list.add(NbtUtils.createUUID(id));tag.put("Processed",list);
        }
        @Override public Packet<ClientGamePacketListener> getAddEntityPacket(){return NetworkHooks.getEntitySpawningPacket(this);}
    }
}
