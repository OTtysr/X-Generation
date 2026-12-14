package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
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
        QUICKSILVER("quicksilver",Items.IRON_INGOT,Items.FEATHER,false),
        BLACK_BOLT("black_bolt",Items.IRON_INGOT,Items.AMETHYST_SHARD,true),
        SCARLET_WITCH("scarlet_witch",Items.REDSTONE,Items.GLOWSTONE_DUST,false);
        public final String id;
        public final ResourceLocation power;
        public final Item primary,secondary;
        public final boolean inhuman;
        Lineage(String id,Item primary,Item secondary,boolean inhuman){this.id=id;this.primary=primary;this.secondary=secondary;this.inhuman=inhuman;power=XGeneration.id(id);}
        public static Lineage of(ResourceLocation id){for(var e:values())if(e.power.equals(id))return e;return null;}
        public static Lineage[] mutantPool(){return java.util.Arrays.stream(values()).filter(l->!l.inhuman).toArray(Lineage[]::new);}
    }

    public static final RegistryObject<Item> COLLECTOR=ITEMS.register("gene_collector",()->new Item(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> EXTRACTOR=ITEMS.register("sample_extractor",()->new SampleExtractor(new Item.Properties().stacksTo(1)));
    public static final RegistryObject<Item> SAMPLE_ITEM=ITEMS.register("gene_sample",()->new Sample(new Item.Properties().stacksTo(16)));
    public static final RegistryObject<Fossil> FOSSIL=BLOCKS.register("mutant_fossil",Fossil::new);
    public static final RegistryObject<Item> FOSSIL_ITEM=ITEMS.register("mutant_fossil",()->new BlockItem(FOSSIL.get(),new Item.Properties()));

    public static void register(IEventBus bus){
        BLOCKS.register(bus);ITEMS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(GeneSurvey::remapSurveyEntries);
    }
    private static void remapSurveyEntries(MissingMappingsEvent event){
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
        var stack=new ItemStack(SAMPLE_ITEM.get());stack.getOrCreateTag().putString(SAMPLE,gene.power.toString());return stack;
    }
    public static Lineage sampleType(ItemStack item){
        if(!item.is(SAMPLE_ITEM.get())||item.getTag()==null)return null;
        return Lineage.of(ResourceLocation.tryParse(item.getTag().getString(SAMPLE)));
    }
    private static void deliver(ServerPlayer p,Lineage gene){
        var sample=sample(gene);
        if(!p.getInventory().add(sample))p.drop(sample,false);
        p.getCooldowns().addCooldown(COLLECTOR.get(),12);
        p.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.85f,1.25f);
        p.displayClientMessage(Component.translatable("message.xgeneration.genetics.surveyed",Genetics.name(gene.power)),true);
    }
    public static void fillTab(CreativeModeTab.Output out){
        out.accept(COLLECTOR.get());
        out.accept(EXTRACTOR.get());
        out.accept(FOSSIL_ITEM.get());
    }
    private static final class SampleExtractor extends Item {
        SampleExtractor(Properties prop){super(prop);}
        @Override public InteractionResult interactLivingEntity(ItemStack stack,Player player,net.minecraft.world.entity.LivingEntity target,InteractionHand hand){
            if(!(target instanceof dev.xgeneration.mutant.MutantNpc mutant)||player.isSpectator()||!target.isAlive())return InteractionResult.PASS;
            if(player instanceof ServerPlayer server&&!player.getCooldowns().isOnCooldown(this)){
                var gene=mutant.geneLineage();
                var sample=sample(gene);
                if(!server.getInventory().add(sample))server.drop(sample,false);
                server.getCooldowns().addCooldown(this,16);
                server.playSound(SoundEvents.AMETHYST_BLOCK_CHIME,.85f,1.35f);
                server.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,
                    target.getX(),target.getY()+target.getBbHeight()*0.6,target.getZ(),8,0.28,0.32,0.28,0.02);
                server.displayClientMessage(Component.translatable("message.xgeneration.genetics.surveyed",Genetics.name(gene.power)),true);
            }
            return InteractionResult.sidedSuccess(player.level().isClientSide);
        }
        @Override public void appendHoverText(ItemStack stack,Level level,java.util.List<Component> tip,TooltipFlag flag){
            tip.add(Component.translatable("tooltip.xgeneration.sample_extractor").withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    }
    private static final class Sample extends Item {
        Sample(Properties prop){super(prop);}
        @Override public Component getName(ItemStack stack){
            var gene=sampleType(stack);
            return gene==null?super.getName(stack):Component.translatable("item.xgeneration.gene_sample.profile",Genetics.name(gene.power));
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
                var pool=Lineage.mutantPool();
                deliver(server,pool[level.getRandom().nextInt(pool.length)]);
            }
            return InteractionResult.sidedSuccess(level.isClientSide);
        }
    }
}
