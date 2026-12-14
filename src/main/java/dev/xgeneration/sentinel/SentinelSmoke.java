package dev.xgeneration.sentinel;

import java.util.UUID;
import dev.xgeneration.XGeneration;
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
public final class SentinelSmoke {
    private static final boolean FACTORY = Boolean.getBoolean("xgeneration.factoryQA");
    private static final boolean ENABLED = FACTORY || Boolean.getBoolean("xgeneration.sentinelQA");
    private static String world;
    private static HeavySentinel mob;
    private static int ticks;
    private static volatile int photo;
    private static volatile boolean done;
    private static boolean moved, hit, sawDeath;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) mc.setScreen(new TitleScreen());
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "SentinelQA-"+UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = true;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(world,
                new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(1541,FACTORY,false),r -> r.registryOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(FACTORY ? WorldPresets.NORMAL : WorldPresets.FLAT).createWorldDimensions());
        }
        if (photo != 0 && mc.player != null) {
            int frame = photo;
            photo = 0;
            Screenshot.grab(mc.gameDirectory, "sentinel-"+frame+".png",mc.getMainRenderTarget(), msg -> {});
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
        if (FACTORY) {
            factory(level,p,t);
            return;
        }
        if (t == 40) {
            level.setDayTime(6000);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false,event.getServer());
            p.connection.teleport(.5,-60,.5,0,-12);
            check("egg",HeavySentinel.EGG.get().getType(null) == HeavySentinel.TYPE.get());
            mob = HeavySentinel.TYPE.get().create(level);
            mob.moveTo(.5,-60,13.5,180,0);
            mob.guard(mob.blockPosition(),16,true);
            level.addFreshEntity(mob);
            check("collision",mob.getBbHeight()==6 && mob.getBbWidth()==3.5f && level.noCollision(mob));
        }
        if (t < 40) return;
        if (t == 85) {
            check("sleep",mob.dormant() && mob.getTarget()==null);
            mob.alert();
        }
        if (t == 115 || t == 160 || t == 205 || t == 235 || t == 282) photo=t;
        if (t > 115 && t < 258) {
            if (t % 10 == 0) System.out.println("SentinelQA t="+t+" distance="+mob.distanceTo(p)
                +" strike="+mob.strikeAge()+" health="+p.getHealth()+" navDone="+mob.getNavigation().isDone());
            moved |= mob.getZ()<11 && mob.getTarget()==p;
            hit |= p.getHealth()<20;
        }
        if (t == 258) {
            check("path",moved);
            check("melee",hit);
            p.connection.teleport(.5,-60,-10.5,0,-8);
        }
        if (t == 288) {
            check("boundary",mob.getTarget()==null);
            mob.hurt(level.damageSources().generic(),5);
            check("hurt",mob.hurtTime>0);
        }
        if (t == 305) mob.hurt(level.damageSources().generic(),1000);
        if (t > 305 && t < 325) sawDeath |= mob.deathTime>0;
        if (t == 320) photo=t;
        if (t == 340) {
            check("death",sawDeath && mob.isRemoved());
            System.out.println("SentinelQA DONE");
            done=true;
        }
    }

    private static void factory(net.minecraft.server.level.ServerLevel level, ServerPlayer p, int t) {
        BlockPos start = new BlockPos(0, 140, 0);
        BlockPos dock = start.offset(16,0,25);
        BlockPos panel = start.offset(27,2,25);
        if (t == 30) {
            p.setGameMode(GameType.CREATIVE);
            p.setNoGravity(true);
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
            level.setDayTime(3000);
            p.connection.teleport(-8,170,-31,-26,21);
            var structure = level.getStructureManager().getOrCreate(XGeneration.id("sentinel_factory"));
            check("template",structure.placeInWorld(level,start,start,
                new net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings(),level.random,2));
            check("dock",level.getBlockState(dock).is(FactoryControls.PAD.get()));
            check("console",level.getBlockState(panel).is(FactoryControls.PANEL.get()));
            var loot = level.getBlockEntity(start.offset(16,2,36));
            check("loot",loot instanceof net.minecraft.world.Container box && box.countItem(
                dev.xgeneration.genetics.Genetics.STORAGE.get())==1);
        }
        if (t == 220 || t == 110 || t == 190) photo=1000+t;
        if (t == 80) p.connection.teleport(16.5,141,15.5,0,-10);
        if (t == 120) {
            check("idle", level.getBlockState(dock).is(FactoryControls.PAD.get()));
            level.getBlockState(panel).use(level,p,net.minecraft.world.InteractionHand.MAIN_HAND,
                new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(panel),
                    net.minecraft.core.Direction.NORTH,panel,false));
            check("shutdown",level.getBlockState(dock).is(net.minecraft.world.level.block.Blocks.LIGHT_BLUE_STAINED_GLASS));
            p.setGameMode(GameType.SURVIVAL);
            p.setNoGravity(false);
            p.connection.teleport(16.5,141,18.5,0,-12);
        }
        if (t == 140) {
            check("bypass",level.getEntitiesOfClass(HeavySentinel.class,p.getBoundingBox().inflate(15)).isEmpty());
            level.setBlockAndUpdate(dock,FactoryControls.PAD.get().defaultBlockState());
        }
        if (t == 175) {
            check("one guard",level.getEntitiesOfClass(HeavySentinel.class,p.getBoundingBox().inflate(15)).size()==1);
            check("consumed",level.getBlockState(dock).is(net.minecraft.world.level.block.Blocks.REDSTONE_BLOCK));
        }
        if (t == 205) {
            p.setNoGravity(true);
            p.getAbilities().flying=true;
            p.onUpdateAbilities();
            p.connection.teleport(-5,165,-24,-26,14);
        }
        if (t == 265) photo=1265;
        if (t == 275) {
            p.setGameMode(GameType.CREATIVE);
            var id = XGeneration.id("sentinel_factory");
            var registry = level.registryAccess().registryOrThrow(Registries.STRUCTURE);
            var entry = registry.getHolderOrThrow(net.minecraft.resources.ResourceKey.create(Registries.STRUCTURE,id));
            var found = level.getChunkSource().getGenerator().findNearestMapStructure(level,
                net.minecraft.core.HolderSet.direct(entry),p.blockPosition(),12,false);
            check("locate",found!=null);
            if (found!=null) {
                var pos = found.getFirst();
                System.out.println("SentinelQA natural "+pos);
                // Locate returns the start chunk corner at Y=0, not a point inside the building.
                var generated = level.getChunkAt(pos).getStartForStructure(entry.value());
                check("worldgen",generated != null && generated.isValid());
                if (generated != null && generated.isValid()) {
                    var bb = generated.getBoundingBox();
                    System.out.println("SentinelQA bounds "+bb);
                    var piece = (net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece)generated.getPieces().get(0);
                    var rotation = piece.getRotation();
                    var origin = piece.getPosition();
                    var pad = origin.offset(new BlockPos(16,0,25).rotate(rotation));
                    level.getChunkAt(pad);
                    check("natural dock",level.getBlockState(pad).is(FactoryControls.PAD.get()));
                    var service = origin.offset(new BlockPos(27,2,25).rotate(rotation));
                    level.getChunkAt(service);
                    check("natural panel",level.getBlockState(service).is(FactoryControls.PANEL.get()));
                    boolean clear = true;
                    for (int x : new int[]{16,28}) for (int z=0;z<25;z++) {
                        int y = Math.max(0,Math.min(11,17-z));
                        var floor = origin.offset(new BlockPos(x,y,z).rotate(rotation));
                        level.getChunkAt(floor);
                        clear &= !level.isEmptyBlock(floor) && level.isEmptyBlock(floor.above()) && level.isEmptyBlock(floor.above(2));
                    }
                    check("walkways",clear);
                    var view = origin.offset(new BlockPos(-5,25,-24).rotate(rotation));
                    p.connection.teleport(view.getX()+.5,view.getY(),view.getZ()+.5,
                        -26+rotation.ordinal()*90,14);
                    return;
                }
            }
            done=true;
        }
        if (t == 450) photo=1450;
        if (t == 490) done=true;
    }

    private static void check(String name,boolean pass) {
        System.out.println("SentinelQA "+name+" "+(pass?"PASS":"FAIL"));
    }
}
