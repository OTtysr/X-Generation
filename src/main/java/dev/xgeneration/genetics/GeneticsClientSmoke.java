package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class GeneticsClientSmoke {
    static final boolean TEST=Boolean.getBoolean("xgeneration.clientSmoke");
    public static final AtomicInteger failed=new AtomicInteger(),checks=new AtomicInteger();
    static volatile boolean busy;
    public static volatile BlockPos editor,fossil;
    static volatile BlockPos magnetoFossil;
    static String world; public static String shot;
    static int tick;
    public static void check(String s,boolean result){
        checks.incrementAndGet();if(!result)failed.incrementAndGet();
        System.out.println("[SURVEY-QA] "+(result?"PASS ":"FAIL ")+s);
    }
    public static void server(Minecraft mc,Consumer<ServerPlayer> work){
        var server=mc.getSingleplayerServer();var id=mc.player.getUUID();busy=true;
        server.execute(()->{
            try{work.accept(server.getPlayerList().getPlayer(id));}
            catch(Exception ex){check(ex.toString(),false);ex.printStackTrace();}
            finally{busy=false;}
        });
    }
    static void setup(ServerPlayer p){
        var level=p.serverLevel();level.setDayTime(6000);
        var plains=level.registryAccess().registryOrThrow(Registries.BIOME).getHolderOrThrow(Biomes.PLAINS).value();
        var spawns=plains.getMobSettings().getMobs(MobCategory.CREATURE).unwrap();
        check("plains has Jean only and no legacy sample mobs or eggs",
            spawns.stream().filter(s->XGeneration.ID.equals(ForgeRegistries.ENTITY_TYPES.getKey(s.type).getNamespace()))
                .allMatch(s->s.type==dev.xgeneration.jean.JeanNpc.TYPE.get())
            &&spawns.stream().anyMatch(s->s.type==dev.xgeneration.jean.JeanNpc.TYPE.get()&&s.minCount==1&&s.maxCount==1)
            && java.util.Arrays.stream(GeneSurvey.Lineage.values()).allMatch(gene->
                !ForgeRegistries.ENTITY_TYPES.containsKey(XGeneration.id("wild_"+gene.id))
                && !ForgeRegistries.ITEMS.containsKey(XGeneration.id("wild_"+gene.id+"_spawn_egg"))));
        check("exactly one paired fossil feature is attached to plains",plains.getGenerationSettings().features().stream()
           .flatMap(net.minecraft.core.HolderSet::stream).filter(h->h.unwrapKey().map(k->k.location().equals(XGeneration.id("mutant_fossil"))).orElse(false)).count()==1);
        var generated=level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
        check("native configured and placed fossil data loaded",generated.get(XGeneration.id("mutant_fossil"))!=null);
        if(Boolean.getBoolean("xgeneration.expectOriginal")){
            check("original Supervillains registry still contains its armor",
                net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(new net.minecraft.resources.ResourceLocation("supervillains","magneto_head")));
        }
        editor=p.blockPosition().above(6);fossil=editor.east(2);
        for(int x=-5;x<=5;x++)for(int z=-5;z<=5;z++)level.setBlockAndUpdate(editor.offset(x,-1,z),Blocks.STONE.defaultBlockState());
        var feet=Vec3.atBottomCenterOf(editor.north(3)).add(-.55,0,-.3);
        p.connection.teleport(feet.x,feet.y,feet.z,-9,10);
        p.getInventory().selected=0;
        var editorStack=new ItemStack(Genetics.BLOCK_ITEM.get());
        p.getInventory().setItem(0,editorStack);
        var support=editor.below();
        var place=new net.minecraft.world.item.context.BlockPlaceContext(p,InteractionHand.MAIN_HAND,editorStack,
            new BlockHitResult(Vec3.atCenterOf(support).add(0,.5,0),Direction.UP,support,false));
        var placed=((net.minecraft.world.item.BlockItem)editorStack.getItem()).place(place);
        var machine=Genetics.EDITOR.get();
        check("placing the editor item creates a working three-wide two-high structure",
            placed.consumesAction() && java.util.stream.Stream.of(editor,editor.above(),editor.east(),editor.west())
                .allMatch(b->level.getBlockState(b).is(machine)) && editorStack.isEmpty());
        var blocked=editor.south(3);
        level.setBlockAndUpdate(blocked.east(),Blocks.IRON_BLOCK.defaultBlockState());
        var rejectedStack=new ItemStack(Genetics.BLOCK_ITEM.get());
        p.getInventory().setItem(0,rejectedStack);
        var blockedSupport=blocked.below();
        var blockedResult=((net.minecraft.world.item.BlockItem)rejectedStack.getItem()).place(
            new net.minecraft.world.item.context.BlockPlaceContext(p,InteractionHand.MAIN_HAND,rejectedStack,
                new BlockHitResult(Vec3.atCenterOf(blockedSupport).add(0,.5,0),Direction.UP,blockedSupport,false)));
        check("placement refuses a blocked side without replacing it or consuming the machine",
            !blockedResult.consumesAction() && rejectedStack.getCount()==1 && level.isEmptyBlock(blocked)
                && level.getBlockState(blocked.east()).is(Blocks.IRON_BLOCK));
        level.removeBlock(blocked.east(),false);
        level.setBlockAndUpdate(fossil,GeneSurvey.FOSSIL.get().defaultBlockState());
        magnetoFossil=editor.west(2);
        level.setBlockAndUpdate(magnetoFossil,GeneSurvey.FOSSIL.get().defaultBlockState());
        p.getInventory().setItem(0,new ItemStack(GeneSurvey.COLLECTOR.get()));
        p.getInventory().setItem(1,new ItemStack(Genetics.STORAGE.get()));p.getInventory().setItem(2,new ItemStack(Genetics.STORAGE.get()));
        for(var gene:GeneSurvey.Lineage.values()){
            p.getInventory().add(new ItemStack(gene.primary,2));
            p.getInventory().add(new ItemStack(gene.secondary));
        }
        check("fixed lineage fossil recipes are absent",java.util.Arrays.stream(GeneSurvey.Lineage.values())
            .noneMatch(gene->level.getRecipeManager().byKey(XGeneration.id("fossil_"+gene.id+"_sample")).isPresent()));
    }
    static void block(Minecraft mc,BlockPos pos){
        mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(pos),Direction.NORTH,pos,false));
    }
    static int samples(Minecraft mc,GeneSurvey.Lineage gene){return mc.player.getInventory().items.stream().filter(st->GeneSurvey.sampleType(st)==gene).mapToInt(ItemStack::getCount).sum();}
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent e){
        if(e.phase!=TickEvent.Phase.END||shot==null)return;
        var mc=Minecraft.getInstance();String s=shot;shot=null;
        Screenshot.grab(mc.gameDirectory,s+".png",mc.getMainRenderTarget(),msg->System.out.println("[SURVEY-QA] "+msg.getString()));
    }
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent ev){
        if(!TEST||ev.phase!=TickEvent.Phase.END||busy)return;
        var mc=Minecraft.getInstance();
        if(world==null&&mc.screen instanceof AccessibilityOnboardingScreen){mc.options.onboardAccessibility=false;mc.setScreen(new TitleScreen());}
        if(Boolean.getBoolean("xgeneration.storageUpgrade")){GeneStorageSmoke.upgrade(mc);return;}
        if(Boolean.getBoolean("xgeneration.fossilUpgrade")){FossilSmoke.upgrade(mc);return;}
        if(world==null&&mc.screen instanceof TitleScreen){
            world="SurveyQA-"+UUID.randomUUID();
            if(!mc.isWindowActive())org.lwjgl.glfw.GLFW.glfwFocusWindow(mc.getWindow().getWindow());
            mc.options.pauseOnLostFocus=false;mc.options.tutorialStep=TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(world,new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                    new WorldOptions(1541,false,false),r->r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.NORMAL).createWorldDimensions());
            return;
        }
        if(mc.player==null||mc.getSingleplayerServer()==null||!world.equals(mc.getSingleplayerServer().getWorldData().getLevelName()))return;
        if(Boolean.getBoolean("xgeneration.fossilSmoke")){FossilSmoke.run(mc,++tick);return;}
        if(Boolean.getBoolean("xgeneration.xavierSmoke")){dev.xgeneration.xavier.XavierSmoke.run(mc,++tick);return;}
        GeneStorageSmoke.run(mc,++tick);
    }
    static void observeWorld(ServerPlayer p){
        var level=p.serverLevel();int count=0,scanned=0;
        var section=p.chunkPosition();
        for(int x=-8;x<=8;x++)for(int z=-8;z<=8;z++){
            var c=level.getChunkSource().getChunkNow(section.x+x,section.z+z);
            if(c==null)continue;
            for(int u=0;u<16;u++)for(int v=0;v<16;v++){
                int y=c.getHeight(Heightmap.Types.WORLD_SURFACE,u,v);
                BlockPos pos=new BlockPos(c.getPos().getMinBlockX()+u,y,c.getPos().getMinBlockZ()+v);
                if(c.getBlockState(pos).is(GeneSurvey.FOSSIL_CLUE.get())){
                    for(int depth=2;depth<=4;depth++){
                        if(c.getBlockState(pos.below(depth)).is(GeneSurvey.FOSSIL.get())){count++;break;}
                    }
                }
                scanned++;
            }
        }
        System.out.println("[SURVEY-QA] observed natural fossils="+count+" columns="+scanned);
        check("explored natural world generates a clue above a buried fossil",count>0);
    }
}
