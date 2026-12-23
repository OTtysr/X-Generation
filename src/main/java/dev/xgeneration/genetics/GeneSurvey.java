package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;


public final class GeneSurvey {
    public static final String SAMPLE="XGeneSample";
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    private static final DeferredRegister<Block> BLOCKS=DeferredRegister.create(ForgeRegistries.BLOCKS,XGeneration.ID);

    public enum Lineage {
        APOCALYPSE("apocalypse",Items.AMETHYST_SHARD,Items.GOLD_INGOT,false),
        MAGNETO("magneto",Items.IRON_INGOT,Items.REDSTONE,false),
        PHOENIX("phoenix",Items.EMERALD,Items.AMETHYST_SHARD,false),
        XAVIER("xavier",Items.AMETHYST_SHARD,Items.QUARTZ,false),
        CYCLOPS("cyclops",Items.REDSTONE,Items.AMETHYST_SHARD,false),
        STORM("storm",Items.COPPER_INGOT,Items.FEATHER,false),
        MAGIK("magik",Items.ENDER_PEARL,Items.AMETHYST_SHARD,false),
        ICEMAN("iceman",Items.PACKED_ICE,Items.SNOWBALL,false),
        SHADOWCAT("shadowcat",Items.CHORUS_FRUIT,Items.AMETHYST_SHARD,false),
        QUICKSILVER("quicksilver",Items.IRON_INGOT,Items.FEATHER,false),
        BLACK_BOLT("black_bolt",Items.IRON_INGOT,Items.AMETHYST_SHARD,true),
        SCARLET_WITCH("scarlet_witch",Items.REDSTONE,Items.GLOWSTONE_DUST,false),
        DEADPOOL("deadpool",Items.IRON_INGOT,Items.RED_DYE,false),
        BLACK_KING("black_king",Items.GOLD_INGOT,Items.REDSTONE,false),
        WHITE_QUEEN("white_queen",Items.QUARTZ,Items.AMETHYST_SHARD,false),
        MISTER_SINISTER("mister_sinister",Items.EMERALD,Items.REDSTONE,false);
        public final String id;
        public final ResourceLocation power;
        public final Item primary,secondary;
        public final boolean inhuman;
        Lineage(String id,Item primary,Item secondary,boolean inhuman){this.id=id;this.primary=primary;this.secondary=secondary;this.inhuman=inhuman;power=XGeneration.id(id);}
        public static Lineage of(ResourceLocation id){for(var e:values())if(e.power.equals(id))return e;return null;}
        public static Lineage[] mutantPool(){return java.util.Arrays.stream(values()).filter(l->!l.inhuman&&!dev.xgeneration.RetiredCharacters.power(l.power)).toArray(Lineage[]::new);}
    }

    public static final RegistryObject<Item> COLLECTOR=ITEMS.register("gene_collector",()->new Item(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> RAW_SAMPLE=ITEMS.register("raw_mutant_sample",()->new Item(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Fossil> FOSSIL=BLOCKS.register("mutant_fossil",Fossil::new);
    public static final RegistryObject<FossilClue> FOSSIL_CLUE=BLOCKS.register("mutant_fossil_clue",FossilClue::new);
    public static final RegistryObject<Item> FOSSIL_ITEM=ITEMS.register("mutant_fossil",()->new BlockItem(FOSSIL.get(),new Item.Properties()));

    public static void register(IEventBus bus){
        BLOCKS.register(bus);ITEMS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(GeneSurvey::remapSurveyEntries);
    }
    private static void remapSurveyEntries(MissingMappingsEvent event){
        for(var m:event.getMappings(net.minecraft.core.registries.Registries.ITEM,XGeneration.ID)){
            if(m.getKey().equals(XGeneration.id("gene_sample")))m.remap(RAW_SAMPLE.get());
            if(m.getKey().equals(XGeneration.id("sample_extractor")))m.ignore();
        }
        for(var gene:Lineage.values()){
            var oldId=XGeneration.id("fossil_"+gene.id);
            for(var mapping:event.getMappings(net.minecraft.core.registries.Registries.BLOCK,XGeneration.ID))
                if(mapping.getKey().equals(oldId))mapping.remap(FOSSIL.get());
            for(var mapping:event.getMappings(net.minecraft.core.registries.Registries.ITEM,XGeneration.ID))
                if(mapping.getKey().equals(oldId))mapping.remap(FOSSIL_ITEM.get());
        }
        // The six retired alpha.4 mob/egg IDs remain ignored, never converted into samples.
        for(String path:java.util.List.of("wild_apocalypse","wild_magneto","wild_phoenix")){
            var oldId=XGeneration.id(path);
            for(var mapping:event.getMappings(net.minecraft.core.registries.Registries.ENTITY_TYPE,XGeneration.ID))
                if(mapping.getKey().equals(oldId))mapping.ignore();
            for(var mapping:event.getMappings(net.minecraft.core.registries.Registries.ITEM,XGeneration.ID))
                if(mapping.getKey().equals(XGeneration.id(oldId.getPath()+"_spawn_egg")))mapping.ignore();
        }
    }
    public static ItemStack sample(Lineage gene){
        var stack=new ItemStack(RAW_SAMPLE.get());stack.getOrCreateTag().putString(SAMPLE,gene.power.toString());return stack;
    }
    public static Lineage sampleType(ItemStack item){
        if(!item.is(RAW_SAMPLE.get())||item.getTag()==null)return null;
        return Lineage.of(ResourceLocation.tryParse(item.getTag().getString(SAMPLE)));
    }
    static boolean canAnalyse(ItemStack stack){
        return stack.is(RAW_SAMPLE.get())||dev.xgeneration.beast.BeastHuman.sample(stack);
    }
    private static void deliverRaw(ServerPlayer p){
        var sample=new ItemStack(RAW_SAMPLE.get());
        if(!p.getInventory().add(sample))p.drop(sample,false);
        p.getCooldowns().addCooldown(COLLECTOR.get(),12);
        p.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.85f,1.25f);
        p.displayClientMessage(Component.translatable("item.xgeneration.raw_mutant_sample"),true);
    }
    public static void fillTab(CreativeModeTab.Output out){
        out.accept(COLLECTOR.get());
        out.accept(FOSSIL_ITEM.get());
        out.accept(RAW_SAMPLE.get());
        out.accept(Genetics.ACTIVATOR.get());
    }
    // Loose surface fragments only: no block item, sample, or collector interaction.
    public static final class FossilClue extends Block {
        private static final VoxelShape OUTLINE=box(1,0,1,15,2.5,15);

        FossilClue(){
            super(Properties.of().instabreak().sound(SoundType.BONE_BLOCK).noCollission().noOcclusion()
                .replaceable().noLootTable().pushReaction(PushReaction.DESTROY));
        }
        @Override public VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext ctx){
            return OUTLINE;
        }
        @Override public boolean canSurvive(BlockState state,LevelReader level,BlockPos pos){
            BlockPos support=pos.below();
            return level.getBlockState(support).isFaceSturdy(level,support,Direction.UP);
        }
        @Override public BlockState updateShape(BlockState state,Direction side,BlockState neighbor,LevelAccessor level,BlockPos pos,BlockPos neighborPos){
            if(side==Direction.DOWN&&!canSurvive(state,level,pos))return Blocks.AIR.defaultBlockState();
            return super.updateShape(state,side,neighbor,level,pos,neighborPos);
        }
    }

    public static final class Fossil extends Block {
        Fossil(){super(Properties.of().strength(1.4f).sound(SoundType.STONE).noOcclusion());}
        @Override public net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state,net.minecraft.world.level.BlockGetter level,BlockPos pos,net.minecraft.world.phys.shapes.CollisionContext ctx){
            return box(0,0,0,16,3,16);
        }
        @Override public boolean canSurvive(BlockState state,net.minecraft.world.level.LevelReader level,BlockPos pos){
            return level.getBlockState(pos.below()).isFaceSturdy(level,pos.below(),net.minecraft.core.Direction.UP);
        }
        @Override public InteractionResult use(BlockState state,Level level,BlockPos pos,Player p,InteractionHand hand,BlockHitResult hit){
            if(!p.getItemInHand(hand).is(COLLECTOR.get())||p.isSpectator())return InteractionResult.PASS;
            if(p instanceof ServerPlayer server&&!p.getCooldowns().isOnCooldown(COLLECTOR.get())&&level.removeBlock(pos,false)){
                deliverRaw(server);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
