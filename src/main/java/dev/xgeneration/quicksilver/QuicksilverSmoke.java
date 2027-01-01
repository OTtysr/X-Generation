package dev.xgeneration.quicksilver;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.GammaPower;
import dev.xgeneration.quicksilver.client.QuicksilverPowersClient;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.client.PalladiumKeyMappings;
import net.threetag.palladium.power.SuperpowerUtil;
import net.threetag.palladium.power.ability.AbilityUtil;

/**
 * Opt-in live integrated-client QA & video capture suite (-PquicksilverQA). Excluded from release JAR.
 * Verifies: (1) Quicksilver water-running animation, (2) Quicksilver ~90 deg wall-running pose,
 * (3) Juggernaut (+40 / 60 HP, 3 health bars).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverSmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.quicksilverQA");
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static String world;
    private static int ticks;
    private static int frameIndex;
    private static boolean recording;
    private static volatile boolean done;
    private static volatile Runnable pendingClientAction;
    private static Path framesDir;
    private static ExecutorService ioPool;

    private static boolean sawWaterSkim;
    private static boolean sawWallRun;
    private static float maxHealthSeen;

    private QuicksilverSmoke() {}

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.setScreen(new TitleScreen());
        }
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "QuicksilverQA-" + UUID.randomUUID();
            framesDir = mc.gameDirectory.toPath().resolve("frames");
            try {
                Files.createDirectories(framesDir);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
            ioPool = Executors.newSingleThreadExecutor();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(
                world,
                new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(7104, false, false),
                r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
            );
        }
        if (pendingClientAction != null && mc.player != null) {
            Runnable act = pendingClientAction;
            pendingClientAction = null;
            act.run();
        }
        if (recording && !done && mc.player != null && mc.level != null) {
            if (QuicksilverPowersClient.isWallRunning(mc.player)) {
                sawWallRun = true;
            }
            if (Quicksilver.findWaterSurface(mc.level, mc.player) != null
                    && Quicksilver.speedforceActive(mc.player)
                    && mc.player.getDeltaMovement().horizontalDistance() > 0.1) {
                sawWaterSkim = true;
            }
            NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget());
            Path out = framesDir.resolve(String.format("frame_%04d.png", frameIndex++));
            ioPool.submit(() -> {
                try (img) {
                    img.writeToFile(out);
                } catch (IOException e) {
                    LOGGER.error("Failed to write QA frame {}", out, e);
                }
            });
        }
        if (done) {
            mc.options.keyUp.setDown(false);
            mc.options.keySprint.setDown(false);
            if (ioPool != null) {
                ioPool.shutdown();
                try {
                    ioPool.awaitTermination(15, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            mc.stop();
        }
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || world == null
            || !world.equals(event.getServer().getWorldData().getLevelName())) return;
        ServerLevel level = event.getServer().overworld();
        if (level.players().isEmpty() || done) return;
        ServerPlayer p = level.players().get(0);
        int t = ++ticks;

        if (t == 30) {
            level.setDayTime(6000);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            buildTestArena(level);

            SuperpowerUtil.addSuperpower(p, Quicksilver.POWER);
            Quicksilver.setGear(p, Quicksilver.Gear.SUPERSONIC, false);
            p.connection.teleport(0.5, -60.0, 5.0, 0.0f, 8.0f);
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                recording = true;
            };
        }

        if (t == 35) {
            pendingClientAction = () -> {
                KeyMapping skill1 = PalladiumKeyMappings.ABILITY_KEYS[0];
                KeyMapping.click(skill1.getKey());
                skill1.setDown(true);
            };
        }

        if (t == 38) {
            pendingClientAction = () -> PalladiumKeyMappings.ABILITY_KEYS[0].setDown(false);
        }

        if (t == 42) {
            check("speedforce_active", Quicksilver.speedforceActive(p));
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            };
        }

        if (t == 112) {
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
            };
        }

        // Phase 2: Wall running straight into wall, then smoothly steering diagonally up-right
        if (t == 116) {
            p.connection.teleport(0.5, -60.0, 46.0, 0.0f, -15.0f);
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                mc.options.keyUp.setDown(true);
                mc.options.keySprint.setDown(true);
                if (mc.player != null) mc.player.setSprinting(true);
            };
        }

        if (t >= 142 && t <= 160) {
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.setYRot(mc.player.getYRot() + 1.8f);
            };
        }

        if (t == 172) {
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.keyUp.setDown(false);
                mc.options.keySprint.setDown(false);
            };
        }

        // Phase 3: Juggernaut (+40 max health -> 60 HP, 3 health bars)
        if (t == 176) {
            SuperpowerUtil.removeSuperpower(p, Quicksilver.POWER);
            SuperpowerUtil.addSuperpower(p, GammaPower.POWER_ID);
            p.connection.teleport(0.5, -60.0, 5.0, 0.0f, 6.0f);
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                KeyMapping skill1 = PalladiumKeyMappings.ABILITY_KEYS[0];
                KeyMapping.click(skill1.getKey());
                skill1.setDown(true);
            };
        }

        if (t == 179) {
            pendingClientAction = () -> PalladiumKeyMappings.ABILITY_KEYS[0].setDown(false);
        }

        if (t == 184) {
            p.setHealth(p.getMaxHealth());
            maxHealthSeen = p.getMaxHealth();
            check("gamma_transform_active", AbilityUtil.isEnabled(p, GammaPower.POWER_ID, "gamma_transform"));
            check("juggernaut_max_health_60", Math.abs(maxHealthSeen - 60.0f) < 1e-4f);
        }

        if (t == 240) {
            check("water_skim_seen", sawWaterSkim);
            check("wall_run_seen", sawWallRun);
            LOGGER.info("PASS QuicksilverSmoke (waterSkim={}, wallRun={}, juggernautMaxHealth={})",
                    sawWaterSkim, sawWallRun, maxHealthSeen);
            done = true;
        }
    }

    private static void buildTestArena(ServerLevel level) {
        // Water channel from z=10..42, x=-3..3
        for (int z = 9; z <= 43; z++) {
            for (int x = -4; x <= 4; x++) {
                BlockPos pos = new BlockPos(x, -61, z);
                boolean border = (x == -4 || x == 4 || z == 9 || z == 43);
                level.setBlock(pos, border ? Blocks.STONE_BRICKS.defaultBlockState() : Blocks.WATER.defaultBlockState(), 2);
            }
        }
        // Tall vertical wall at z=52, x=-5..5, y=-60..-38 with alternating stripes
        for (int y = -60; y <= -38; y++) {
            var block = ((y & 3) == 0) ? Blocks.PRISMARINE_BRICKS.defaultBlockState() : Blocks.QUARTZ_BRICKS.defaultBlockState();
            for (int x = -5; x <= 5; x++) {
                level.setBlock(new BlockPos(x, y, 52), block, 2);
            }
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) {
            done = true;
            throw new AssertionError("QuicksilverSmoke FAIL: " + name);
        }
    }
}
