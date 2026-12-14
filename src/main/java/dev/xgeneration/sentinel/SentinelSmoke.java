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
    private static String world;
    private static HeavySentinel mob;
    private static int ticks;
    private static volatile int photo;
    private static volatile boolean done;
    private static boolean moved, hit, sawDeath;

    @SubscribeEvent public static void client(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("xgeneration.sentinelQA") || event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) mc.setScreen(new TitleScreen());
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "SentinelQA-"+UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = true;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(world,
                new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.NORMAL,true,new GameRules(),WorldDataConfiguration.DEFAULT),
                new WorldOptions(1541,false,false),r -> r.registryOrThrow(Registries.WORLD_PRESET)
                    .getOrThrow(WorldPresets.FLAT).createWorldDimensions());
        }
        if (photo != 0 && mc.player != null) {
            int frame = photo;
            photo = 0;
            Screenshot.grab(mc.gameDirectory, "sentinel-"+frame+".png",mc.getMainRenderTarget(), msg -> {});
        }
        if (done) mc.stop();
    }

    @SubscribeEvent public static void server(TickEvent.ServerTickEvent event) {
        if (!Boolean.getBoolean("xgeneration.sentinelQA") || event.phase != TickEvent.Phase.END || world == null
                || !world.equals(event.getServer().getWorldData().getLevelName())) return;
        var level = event.getServer().overworld();
        if (level.players().isEmpty() || done) return;
        ServerPlayer p = level.players().get(0);
        int t = ++ticks;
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

    private static void check(String name,boolean pass) {
        System.out.println("SentinelQA "+name+" "+(pass?"PASS":"FAIL"));
    }
}
