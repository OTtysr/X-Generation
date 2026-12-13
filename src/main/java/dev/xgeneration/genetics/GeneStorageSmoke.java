package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class GeneStorageSmoke {
    static BlockPos rack;
    static boolean upgradeStarted,upgradeFinished;
    static final GeneSurvey.Lineage MAG=GeneSurvey.Lineage.MAGNETO, PHO=GeneSurvey.Lineage.PHOENIX;
    static void check(String s,boolean b){GeneticsClientSmoke.check("Storage: "+s,b);}
    static BlockPos base(){return GeneticsClientSmoke.editor;}
    static Genetics.StorageBay bay(Minecraft mc){return Genetics.Editor.bay(mc.level,base());}
    static BlockHitResult hit(Minecraft mc,int i){
        Direction front=mc.level.getBlockState(base()).getValue(HorizontalDirectionalBlock.FACING);
        Direction axis=front.getClockWise();
        var at=Vec3.atCenterOf(base()).add(Vec3.atLowerCornerOf(axis.getNormal()).scale((11+4*i)/16.0));
        return new BlockHitResult(new Vec3(at.x,base().getY()+.5,at.z),front,rack,false);
    }
    static void dock(Minecraft mc,int hotbar,int index){
        mc.player.getInventory().selected=hotbar;mc.gameMode.useItemOn(mc.player,InteractionHand.MAIN_HAND,hit(mc,index));
    }
    static void press(Minecraft mc,int button){
        if(mc.screen instanceof GeneScreen){
            mc.gameMode.handleInventoryButtonClick(mc.player.containerMenu.containerId,button);
        } else check("gene editor is open for button "+button,false);
    }
    static void upgrade(Minecraft mc){
        if(!upgradeStarted&&mc.screen instanceof net.minecraft.client.gui.screens.TitleScreen title){
            upgradeStarted=true;
            mc.options.pauseOnLostFocus=false;
            mc.createWorldOpenFlows().loadLevel(title,"StorageUpgradeQA");
            return;
        }
        if(upgradeStarted&&mc.screen instanceof net.minecraft.client.gui.screens.ConfirmScreen confirm
            &&confirm.getTitle().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t
            &&"selectWorld.backupQuestion.experimental".equals(t.getKey())){
            confirm.children().stream().filter(e->e instanceof net.minecraft.client.gui.components.Button)
                .map(e->(net.minecraft.client.gui.components.Button)e)
                .filter(b->b.active&&b.getMessage().equals(net.minecraft.network.chat.CommonComponents.GUI_PROCEED))
                .findFirst().ifPresent(b->b.onPress());
            return;
        }
        if(!upgradeStarted||upgradeFinished||mc.player==null||mc.getSingleplayerServer()==null)return;
        upgradeFinished=true;
        GeneticsClientSmoke.server(mc,p->{
            var l=p.serverLevel();
            var pos=BlockPos.of(p.getPersistentData().getLong("LegacyStorageEditor"));
            var empty=p.getInventory().getItem(0);
            var filled=p.getInventory().getItem(1);
            check("legacy empty X Generation needle maps to a blank storage device",
                empty.is(Genetics.STORAGE.get())&&Genetics.Storage.sample(empty)==null);
            check("legacy filled X Generation needle maps and keeps its Xavier gene",
                filled.is(Genetics.STORAGE.get())&&GeneSurvey.Lineage.XAVIER.power.equals(Genetics.Storage.sample(filled)));
            var state=l.getBlockState(pos);
            var facing=state.getValue(HorizontalDirectionalBlock.FACING);
            var right=facing.getClockWise();
            var rackPos=pos.relative(right);
            var point=Vec3.atCenterOf(pos).add(Vec3.atLowerCornerOf(right.getNormal()).scale(11/16.0));
            p.getInventory().selected=1;
            l.getBlockState(rackPos).use(l,p,InteractionHand.MAIN_HAND,new BlockHitResult(point,facing,rackPos,false));
            var bay=Genetics.Editor.bay(l,pos);
            check("pre-existing three-wide editor initializes storage on first use without replacing its parts",
                bay!=null&&GeneSurvey.Lineage.XAVIER.power.equals(Genetics.Storage.sample(bay.get(0)))&&p.getInventory().getItem(1).isEmpty()
                &&l.getBlockState(pos.above()).is(Genetics.EDITOR.get()));
            mc.execute(()->{
                System.out.println("[SURVEY-QA] DONE checks="+GeneticsClientSmoke.checks+" failed="+GeneticsClientSmoke.failed);
                mc.stop();
            });
        });
    }
    static void run(Minecraft mc,int n){
        switch(n){
            case 19 -> GeneticsClientSmoke.server(mc,p->{
                GeneticsClientSmoke.setup(p);
                var origin=base();
                var f=p.level().getBlockState(origin).getValue(HorizontalDirectionalBlock.FACING);
                rack=origin.relative(f.getClockWise());
                p.getInventory().clearContent();
                p.getInventory().setItem(0,new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(1,new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(2,new ItemStack(Genetics.STORAGE.get()));
                p.getInventory().setItem(3,GeneSurvey.sample(MAG));
                p.getInventory().setItem(4,new ItemStack(MAG.primary,2));
                p.getInventory().setItem(5,new ItemStack(MAG.secondary));
                p.getInventory().setItem(6,GeneSurvey.sample(PHO));
                p.getInventory().setItem(7,new ItemStack(PHO.primary,2));
                p.getInventory().setItem(8,new ItemStack(PHO.secondary));
            });
            case 46 -> {
                check("new editor bays visually start empty and are synced",bay(mc)!=null&&bay(mc).get(0).isEmpty()&&bay(mc).get(1).isEmpty());
                check("old needle is absent and no needle recipe remains",
                    !net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(XGeneration.id("gene_syringe"))
                    && mc.level.getRecipeManager().byKey(XGeneration.id("gene_syringe")).isEmpty()
                    && mc.level.getRecipeManager().byKey(XGeneration.id("gene_storage")).isPresent());
                GeneticsClientSmoke.shot="gene-storage-rack-empty";
            }
            case 55 -> dock(mc,0,0);
            case 65 -> {
                check("right-click on rack installs only the correct first slot",
                    bay(mc).get(0).is(Genetics.STORAGE.get())&&bay(mc).get(1).isEmpty()&&mc.player.getInventory().getItem(0).isEmpty());
                dock(mc,2,0);
            }
            case 74 -> {
                check("occupied rack refuses a second storage and does not consume it",mc.player.getInventory().getItem(2).is(Genetics.STORAGE.get()));
                dock(mc,1,1);
            }
            case 84 -> {
                check("second slot installs independently",bay(mc).get(1).is(Genetics.STORAGE.get())&&mc.player.getInventory().getItem(1).isEmpty());
                GeneticsClientSmoke.shot="gene-storage-rack-loaded";
                mc.player.getInventory().selected=0;
                GeneticsClientSmoke.block(mc,base());
            }
            case 95 -> {
                check("editor opens from chamber",mc.screen instanceof GeneScreen);
                press(mc,2);
            }
            case 106 -> {
                check("encoding consumes the right sample and costs without granting the gene",
                    MAG.power.equals(Genetics.Storage.sample(bay(mc).get(0)))&&GeneticsClientSmoke.samples(mc,MAG)==0&&Genetics.active(mc.player)==null
                    &&mc.player.getInventory().items.stream().noneMatch(st->st.is(MAG.primary)||st.is(MAG.secondary)));
                press(mc,8);
            }
            case 117 -> {
                check("applying grants Magneto and leaves the docked module reusable",MAG.power.equals(Genetics.active(mc.player))&&
                    bay(mc).get(0).is(Genetics.STORAGE.get())&&Genetics.Storage.sample(bay(mc).get(0))==null);
                press(mc,10);
            }
            case 128 -> {
                check("editor stores the active gene into an empty docked module",Genetics.active(mc.player)==null&&MAG.power.equals(Genetics.Storage.sample(bay(mc).get(0))));
                press(mc,5);
            }
            case 144 -> {
                check("other bay encodes independently",PHO.power.equals(Genetics.Storage.sample(bay(mc).get(1)))&&MAG.power.equals(Genetics.Storage.sample(bay(mc).get(0))));
                GeneticsClientSmoke.shot="gene-storage-menu";
                GeneticsClientSmoke.server(mc,p->{
                    var lev=p.serverLevel();
                    var old=Genetics.Editor.bay(lev,base());
                    var restored=new Genetics.StorageBay(base(),lev.getBlockState(base()));
                    restored.load(old.saveWithoutMetadata());
                    check("both stored profiles survive block-entity save and load",MAG.power.equals(Genetics.Storage.sample(restored.get(0)))&&PHO.power.equals(Genetics.Storage.sample(restored.get(1))));
                });
            }
            case 154 -> {
                mc.player.closeContainer();
                mc.options.keyShift.setDown(true);
            }
            case 161 -> dock(mc,0,0);
            case 172 -> {
                mc.options.keyShift.setDown(false);
                check("sneak-use retrieves only that module with its stored gene",
                    bay(mc).get(0).isEmpty()&&PHO.power.equals(Genetics.Storage.sample(bay(mc).get(1)))&&
                    mc.player.getInventory().items.stream().anyMatch(st->st.is(Genetics.STORAGE.get())&&MAG.power.equals(Genetics.Storage.sample(st))));
                GeneticsClientSmoke.server(mc,p->{
                    var l=p.serverLevel();
                    p.getInventory().setItem(0,new ItemStack(Items.NETHERITE_PICKAXE));
                    p.getInventory().selected=0;
                    boolean broke=p.gameMode.destroyBlock(rack);
                    var drops=l.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new net.minecraft.world.phys.AABB(base()).inflate(4));
                    long machines=drops.stream().filter(e->e.getItem().is(Genetics.BLOCK_ITEM.get())).count();
                    long stored=drops.stream().filter(e->e.getItem().is(Genetics.STORAGE.get())&&PHO.power.equals(Genetics.Storage.sample(e.getItem()))).count();
                    check("breaking side drops machine and occupied module exactly once",broke&&l.isEmptyBlock(base())&&machines==1&&stored==1);
                });
            }
            case 182 -> {
                System.out.println("[SURVEY-QA] DONE checks="+GeneticsClientSmoke.checks+" failed="+GeneticsClientSmoke.failed);
                mc.stop();
            }
        }
    }
}
