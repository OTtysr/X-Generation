package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.threetag.palladium.power.SuperpowerUtil;

final class TerrigenSmoke {
    static BlockPos machine;
    static final GeneSurvey.Lineage PRIOR=GeneSurvey.Lineage.PHOENIX;
    static int clouds(Minecraft mc){
        return mc.level.getEntitiesOfClass(Terrigen.Mist.class,new AABB(machine).inflate(8)).size();
    }
    static int held(Minecraft mc){
        var item=mc.player.getInventory().getItem(0);return item.is(Terrigen.CRYSTAL.get())?item.getCount():0;
    }
    static void move(ServerPlayer p,BlockPos to,float yaw,float pitch){
        var pt=Vec3.atBottomCenterOf(to);
        p.connection.teleport(pt.x,pt.y,pt.z,yaw,pitch);
    }
    static void setup(ServerPlayer p){
        var level=p.serverLevel();
        machine=GeneticsClientSmoke.editor;
        level.getEntitiesOfClass(ItemEntity.class,new AABB(machine).inflate(6),
            i->i.getItem().is(Genetics.BLOCK_ITEM.get())).forEach(ItemEntity::discard);
        move(p,machine.north(4),0,4);
        p.getInventory().selected=0;
        var place=new ItemStack(Terrigen.MACHINE_ITEM.get());
        p.getInventory().setItem(0,place);
        var support=machine.below();
        var result=((net.minecraft.world.item.BlockItem)place.getItem()).place(new net.minecraft.world.item.context.BlockPlaceContext(
            p,net.minecraft.world.InteractionHand.MAIN_HAND,place,
            new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(support).add(0,.5,0),net.minecraft.core.Direction.UP,support,false)));
        check("place a single item as a tower with a synced core and upper shell",result.consumesAction()&&place.isEmpty()
            &&level.getBlockState(machine.above()).is(Terrigen.MACHINE.get())
            &&level.getBlockState(machine.above()).getValue(Terrigen.Sublimator.UPPER)
            &&level.getBlockEntity(machine) instanceof Terrigen.SublimationCore);
        level.setBlockAndUpdate(machine.above(2),Blocks.IRON_BLOCK.defaultBlockState());
        p.getInventory().setItem(0,new ItemStack(Terrigen.CRYSTAL.get(),2));
        check("sublimator has a real crafting recipe",level.getRecipeManager().byKey(XGeneration.id("terrigen_sublimator")).orElseThrow().getResultItem(level.registryAccess()).is(Terrigen.MACHINE_ITEM.get()));
        check("Terrigen ore is attached to natural underground generation",level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE).get(XGeneration.id("terrigen_ore"))!=null);
        var c0=p.chunkPosition();int total=0;
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
            var c=level.getChunkSource().getChunkNow(c0.x+x,c0.z+z);
            if(c==null)continue;
            var q=new BlockPos.MutableBlockPos();
            for(int yy=-54;yy<=-12;yy++)for(int i=0;i<16;i++)for(int j=0;j<16;j++)
                if(c.getBlockState(q.set(c.getPos().getMinBlockX()+i,yy,c.getPos().getMinBlockZ()+j)).is(Terrigen.ORE.get()))total++;
        }
        System.out.println("[TERRIGEN-QA] natural ore blocks="+total);
        check("new overworld naturally contains Terrigen",total>0);
        var b=machine.east(4);
        level.setBlockAndUpdate(b,Terrigen.ORE.get().defaultBlockState());
        p.getInventory().setItem(6,new ItemStack(Items.IRON_PICKAXE));
        p.getInventory().selected=6;
        boolean destroyed=p.gameMode.destroyBlock(b);
        var drops=level.getEntitiesOfClass(ItemEntity.class,new AABB(b).inflate(1),i->i.getItem().is(Terrigen.CRYSTAL.get()));
        check("real iron pickaxe harvest drops Terrigen Crystal",destroyed&&drops.stream().mapToInt(i->i.getItem().getCount()).sum()==1);
        p.getInventory().selected=0;
    }
    static void check(String label,boolean result){GeneticsClientSmoke.check("Terrigen: "+label,result);}
    static void run(Minecraft mc,int t){
        switch(t){
            case 284 -> GeneticsClientSmoke.server(mc,TerrigenSmoke::setup);
            case 302 -> { mc.player.getInventory().selected=0; GeneticsClientSmoke.block(mc,machine); }
            case 315 -> {
                GeneticsClientSmoke.server(mc,p->{
                    var level=p.serverLevel();var stack=p.getInventory().getItem(0);
                    check("covered outlet does not consume crystal",stack.is(Terrigen.CRYSTAL.get())&&stack.getCount()==2
                        &&level.getEntitiesOfClass(Terrigen.Mist.class,new AABB(machine).inflate(8)).isEmpty());
                    level.removeBlock(machine.above(2),false);
                });
            }
            case 327 -> GeneticsClientSmoke.block(mc,machine);
            case 341 -> {
                mc.options.hideGui=true;mc.options.fov().set(51);
                check("client receives the charging phase and start time",
                    mc.level.getBlockState(machine).getValue(Terrigen.Sublimator.PHASE)==1
                    &&mc.level.getBlockEntity(machine) instanceof Terrigen.SublimationCore core&&core.began()>=0);
            }
            case 345 -> GeneticsClientSmoke.shot="xgen-tower-charging";
            case 349 -> GeneticsClientSmoke.block(mc,machine.above());
            case 353 -> GeneticsClientSmoke.server(mc,p->{
                var level=p.serverLevel();var stack=p.getInventory().getItem(0);
                check("charging consumes only one crystal, including on repeat interaction with upper part",
                    stack.is(Terrigen.CRYSTAL.get())&&stack.getCount()==1
                    &&level.getEntitiesOfClass(Terrigen.Mist.class,new AABB(machine).inflate(8)).isEmpty()
                    &&level.getBlockState(machine).getValue(Terrigen.Sublimator.PHASE)==1);
            });
            case 382 -> check("animation ends before one cloud vents from the tower",clouds(mc)==1&&mc.level.getBlockState(machine).getValue(Terrigen.Sublimator.PHASE)==2);
            case 395 -> GeneticsClientSmoke.shot="xgen-tower-venting";
            case 400 -> {
                mc.options.hideGui=false;mc.options.fov().set(70);
                GeneticsClientSmoke.server(mc,p->move(p,machine.north(),0,5));
            }
            case 432 -> {
                check("a player inside the cloud with Phoenix keeps the same gene",PRIOR.power.equals(Genetics.active(mc.player)));
                GeneticsClientSmoke.server(mc,p->SuperpowerUtil.removeSuperpower(p,PRIOR.power));
            }
            case 469 -> check("one exposure per cloud; clearing a gene inside the same cloud does not reroll",Genetics.active(mc.player)==null&&clouds(mc)==1);
            case 531 -> {
                check("first cloud expires and tower returns to idle",clouds(mc)==0&&!mc.level.getBlockState(machine).getValue(Terrigen.Sublimator.ACTIVE));
                GeneticsClientSmoke.block(mc,machine.above());
            }
            case 600 -> {
                var all=SuperpowerUtil.getSuperpowerIds(mc.player).stream().filter(Genetics.PROFILES::contains).toList();
                check("empty player in new mist gets exactly one existing X ability",all.size()==1&&held(mc)==0);
                System.out.println("[TERRIGEN-QA] granted="+all);
                GeneticsClientSmoke.server(mc,p->{
                    var level=p.serverLevel();p.getInventory().setItem(6,new ItemStack(Items.IRON_PICKAXE));
                    p.getInventory().selected=6;var removed=p.gameMode.destroyBlock(machine.above());
                    check("breaking the upper section removes both parts and drops only one machine",removed&&level.isEmptyBlock(machine)
                        &&level.isEmptyBlock(machine.above())&&level.getEntitiesOfClass(ItemEntity.class,new AABB(machine).inflate(3),
                        i->i.getItem().is(Terrigen.MACHINE_ITEM.get())).stream().mapToInt(i->i.getItem().getCount()).sum()==1);
                });
            }

        }
    }
}
