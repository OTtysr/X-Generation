package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import java.util.EnumSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

final class FossilSmoke {
    static volatile BlockPos nativeTarget;
    static boolean requested, inspected, finished;
    static void check(String s, boolean condition){GeneticsClientSmoke.check("Fossil: "+s,condition);}
    static void init(ServerPlayer p){
        GeneticsClientSmoke.setup(p);
        var l=p.serverLevel();
        var at=GeneticsClientSmoke.editor.north(1);
        nativeTarget=at;
        l.setBlockAndUpdate(at,GeneSurvey.FOSSIL.get().defaultBlockState());
        var pick=new ItemStack(Items.NETHERITE_PICKAXE);
        pick.enchant(net.minecraft.world.item.enchantment.Enchantments.BLOCK_EFFICIENCY,5);
        p.getInventory().setItem(0,pick);
        p.getInventory().selected=0;
    }
    static void repeat(ServerPlayer p){
        var l=p.serverLevel();
        var at=GeneticsClientSmoke.editor.south(4);
        var kinds=EnumSet.noneOf(GeneSurvey.Lineage.class);
        boolean exactlyOne=true;
        for(int i=0;i<80;i++){
            l.setBlockAndUpdate(at,GeneSurvey.FOSSIL.get().defaultBlockState());
            boolean broke=p.gameMode.destroyBlock(at);
            var drops=l.getEntitiesOfClass(ItemEntity.class,new AABB(at).inflate(1));
            exactlyOne &= broke && l.isEmptyBlock(at) && drops.size()==1 && drops.get(0).getItem().getCount()==1
                && GeneSurvey.sampleType(drops.get(0).getItem())!=null;
            for(var drop:drops){
                var kind=GeneSurvey.sampleType(drop.getItem());
                if(kind!=null)kinds.add(kind);
                drop.discard();
            }
        }
        check("80 successful breaks each dropped exactly one valid sample",exactlyOne);
        check("every one of the four lineages dropped",kinds.size()==4);
    }
    static int samples(Minecraft mc){return java.util.Arrays.stream(GeneSurvey.Lineage.values()).mapToInt(g->GeneticsClientSmoke.samples(mc,g)).sum();}
    static void finish(Minecraft mc){
        if(finished)return;
        finished=true;
        System.out.println("[SURVEY-QA] DONE checks="+GeneticsClientSmoke.checks+" failed="+GeneticsClientSmoke.failed);
        mc.stop();
    }
    static void run(Minecraft mc,int tick){
        switch(tick){
            case 22 -> GeneticsClientSmoke.server(mc,FossilSmoke::init);
            // Press and release through the normal player-action packets. The harness
            // does not synthesize GLFW events, so a local gameMode call is otherwise
            // aborted on the next client tick when it sees the real mouse released.
            case 45 -> mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,nativeTarget,Direction.NORTH,1));
            case 108 -> mc.getConnection().send(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,nativeTarget,Direction.NORTH,2));
            case 125 -> GeneticsClientSmoke.server(mc,p->{
                var l=p.serverLevel();
                var drops=l.getEntitiesOfClass(ItemEntity.class,new AABB(nativeTarget).inflate(1.3), i->GeneSurvey.sampleType(i.getItem())!=null);
                int carried=p.getInventory().items.stream().filter(s->GeneSurvey.sampleType(s)!=null).mapToInt(ItemStack::getCount).sum();
                System.out.println("[FOSSIL-NATIVE] server state="+l.getBlockState(nativeTarget)+" drops="+drops.size()+" carried="+carried+" player="+p.position());
                check("ordinary survival input mines a sample directly",l.isEmptyBlock(nativeTarget) &&
                    drops.stream().mapToInt(i->i.getItem().getCount()).sum()+carried==1);
                drops.forEach(ItemEntity::discard);
                p.getInventory().items.replaceAll(st->GeneSurvey.sampleType(st)!=null?ItemStack.EMPTY:st);
                repeat(p);
                p.getInventory().setItem(0,new ItemStack(GeneSurvey.COLLECTOR.get()));
            });
            case 142,160 -> GeneticsClientSmoke.block(mc,GeneticsClientSmoke.magnetoFossil);
            case 177 -> {
                check("collector consumed one fossil and cannot yield a second sample",samples(mc)==1&&mc.level.isEmptyBlock(GeneticsClientSmoke.magnetoFossil));
                CreativeModeTabs.tryRebuildTabContents(mc.player.connection.enabledFeatures(),true,mc.level.registryAccess());
                var items=mc.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.CREATIVE_MODE_TAB)
                    .get(XGeneration.id("main")).getDisplayItems();
                check("creative X-Generation tab shows exactly one fossil",
                    items.stream().filter(i->i.getItem() instanceof net.minecraft.world.item.BlockItem b && b.getBlock() instanceof GeneSurvey.Fossil).count()==1);
                GeneticsClientSmoke.server(mc,GeneticsClientSmoke::observeWorld);
            }
            case 185 -> finish(mc);
        }
    }
    static void upgrade(Minecraft mc){
        if(!requested&&mc.screen instanceof TitleScreen title){
            requested=true;
            mc.options.pauseOnLostFocus=false;
            mc.createWorldOpenFlows().loadLevel(title,"FossilUpgradeQA");
            return;
        }
        // This is an isolated copy of the old save. Proceed through Forge's normal
        // experimental-dimension confirmation, not through any missing-registry dialog.
        if(requested&&mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen confirm
            && confirm.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents title
            && "selectWorld.backupQuestion.experimental".equals(title.getKey())){
            confirm.children().stream().filter(e->e instanceof net.minecraft.client.gui.components.Button)
                .map(e->(net.minecraft.client.gui.components.Button)e)
                .filter(b->b.active&&b.getMessage().equals(net.minecraft.network.chat.CommonComponents.GUI_PROCEED))
                .findFirst().ifPresent(b->b.onPress());
            return;
        }
        if(!requested||mc.player==null||mc.getSingleplayerServer()==null)return;
        if(!inspected){
            inspected=true;
            GeneticsClientSmoke.server(mc,p->{
                var l=p.serverLevel();
                var origin=BlockPos.of(p.getPersistentData().getLong("FossilFixture"));
                boolean blocks=true,items=true;
                for(var g:GeneSurvey.Lineage.values()){
                    int i=g.ordinal();
                    var pos=origin.east(i);
                    blocks &= l.getBlockState(pos).is(GeneSurvey.FOSSIL.get());
                    var stack=p.getInventory().getItem(i);
                    items &= stack.is(GeneSurvey.FOSSIL_ITEM.get()) && stack.getCount()==i+1;
                }
                check("all four real alpha.13 world blocks load as the unified fossil",blocks);
                check("all four alpha.13 legacy inventory stacks became the same item with counts intact",items);
                check("preexisting Xavier sample stays unchanged",GeneSurvey.sampleType(p.getInventory().getItem(4))==GeneSurvey.Lineage.XAVIER);
                p.getInventory().setItem(5,new ItemStack(Items.NETHERITE_PICKAXE));
                p.getInventory().selected=5;
                var pos=origin.east(3);
                boolean broke=p.gameMode.destroyBlock(pos);
                var drops=l.getEntitiesOfClass(ItemEntity.class,new AABB(pos).inflate(.65));
                check("a migrated fossil breaks into a single legal sample in the old save",broke && l.isEmptyBlock(pos) && drops.size()==1 && GeneSurvey.sampleType(drops.get(0).getItem())!=null);
            });
        }else if(!GeneticsClientSmoke.busy)finish(mc);
    }
}
