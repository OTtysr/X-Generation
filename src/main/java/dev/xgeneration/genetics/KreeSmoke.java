package dev.xgeneration.genetics;

import java.util.UUID;
import dev.xgeneration.XGeneration;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.*;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opt-in integrated server test, excluded from the distributable. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class KreeSmoke {
    private static final boolean ENABLED=Boolean.getBoolean("xgeneration.kreeQA");
    private static String world;
    private static volatile int ticks;
    private static volatile int photo;
    private static volatile boolean done;
    private static BlockPos center;
    private static float yaw;
    private static BlockPos core;
    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) mc.setScreen(new TitleScreen());
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "KreeQA-"+UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = true;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(world,
                new LevelSettings(world,GameType.CREATIVE,false,Difficulty.PEACEFUL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(1541,true,false),r -> r.registryOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(WorldPresets.NORMAL).createWorldDimensions());
        }
        if(ticks>585 && ticks<660)mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_FRONT);
        if (photo != 0 && mc.player != null) {
            int frame = photo;
            photo = 0;
            Screenshot.grab(mc.gameDirectory, "kree-"+frame+".png",mc.getMainRenderTarget(), msg -> {});
        }
        if (done) mc.stop();
    }

    @SubscribeEvent public static void server(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || world == null
                || !world.equals(event.getServer().getWorldData().getLevelName())) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty() || done) return;
        ServerPlayer p = level.players().get(0);
        int t = ++ticks;

        if (t==40) {
            var probe=p.blockPosition().below();
            level.setBlockAndUpdate(probe,Blocks.AMETHYST_BLOCK.defaultBlockState());
            p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(Terrigen.CRYSTAL.get()));
            use(p,probe);
            check("resonance",p.getCooldowns().isOnCooldown(Terrigen.CRYSTAL.get()) && p.getMainHandItem().getCount()==1);
            center=Terrigen.Crystal.locateLab(level,p.blockPosition());
            check("locate",center!=null);
            if(center==null){done=true;return;}
            System.out.println("KreeQA "+center);
            p.setGameMode(GameType.SPECTATOR);
            p.connection.teleport(center.getX()+.5,center.getY(),center.getZ()+.5,0,0);
        }
        if(t==230){
            int books=0,ore=0,crystals=0,towers=0;
            for(BlockPos q:BlockPos.betweenClosed(center.offset(-19,-6,-19),center.offset(19,6,19))){
                var state=level.getBlockState(q);
                if(state.is(Terrigen.ORE.get()))ore++;
                if(state.is(Terrigen.CHAMBER.get()))core=q.immutable();
                if(state.is(Terrigen.MACHINE.get()))towers++;
                if(level.getBlockEntity(q) instanceof net.minecraft.world.level.block.entity.LecternBlockEntity desk
                    && desk.getBook().is(net.minecraft.world.item.Items.WRITTEN_BOOK))books++;
                if(level.getBlockEntity(q) instanceof net.minecraft.world.level.block.entity.BarrelBlockEntity barrel){
                    for(int i=0;i<barrel.getContainerSize();i++){
                        var item=barrel.getItem(i);
                        if(item.is(Terrigen.CRYSTAL.get()))crystals+=item.getCount();
                    }

                }
            }
            check("archive="+books,books==3);
            check("ore="+ore,ore>=4);
            check("vault="+crystals,crystals>=2 && crystals<=4);
            check("no tower",towers==0);
            check("chamber",core!=null && Terrigen.intact(level,core));
            if(core==null){done=true;return;}
            var lid=level.getBlockState(core.above(4));
            check("shell",lid.is(Terrigen.SHELL.get()));
            check("clearance",level.noCollision(new net.minecraft.world.phys.AABB(core.above()).deflate(.15).expandTowards(0,1,0)));
            for(var d:Direction.Plane.HORIZONTAL){
                if(level.isEmptyBlock(core.above(2).relative(d)))yaw=d.getOpposite().toYRot();
            }
            System.out.println("KreeQA core "+core+" yaw "+yaw);
            move(p,-11);
        }
        if(t==340 || t==470)photo=t;
        if(t==360)move(p,-6);
        var hand=net.minecraft.world.InteractionHand.MAIN_HAND;
        if(t==490){
            p.setGameMode(GameType.SURVIVAL);
            p.setItemInHand(hand,new net.minecraft.world.item.ItemStack(Terrigen.CRYSTAL.get(),2));
            use(p,core);
            check("outside",level.getEntitiesOfClass(Terrigen.Mist.class,new net.minecraft.world.phys.AABB(core).inflate(4)).isEmpty());
            enter(p);
        }
        if(t==510 || t==570)use(p,core);
        if(t==540)move(p,-3);
        if(t==560){
            check("interrupted",p.getItemInHand(hand).getCount()==2 && Genetics.active(p)==null);
            enter(p);
        }
        if(t==625)photo=t;
        if(t==690){
            check("awakened",Genetics.active(p)!=null);
            check("cost",p.getItemInHand(hand).getCount()==1);
            use(p,core);
            check("immune",level.getEntitiesOfClass(Terrigen.Mist.class,new net.minecraft.world.phys.AABB(core).inflate(4)).isEmpty());
            done=true;
        }
    }
    static void use(ServerPlayer p,BlockPos pos){
        var hit=new BlockHitResult(Vec3.atCenterOf(pos).add(0,.5,0),Direction.UP,pos,false);
        p.getMainHandItem().useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,hit));
    }
    static void enter(ServerPlayer p){
        p.connection.teleport(core.getX()+.5,core.getY()+1,core.getZ()+.5,yaw+180,0);
    }
    static void move(ServerPlayer p,int distance){
        var d=net.minecraft.core.Direction.fromYRot(yaw);
        p.connection.teleport(center.getX()+.5+d.getStepX()*distance,center.getY()-2,
            center.getZ()+.5+d.getStepZ()*distance,yaw,9);
    }
    static void check(String label,boolean ok){
        System.out.println("KreeQA "+label+(ok?" PASS":" FAIL"));
    }
}
