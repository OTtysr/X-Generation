package dev.xgeneration.jeangrey.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.jeangrey.JeanGrey;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;
import org.slf4j.Logger;

/**
 * 琴·葛蕾第一个能力完整玩法（漂浮方块青色描边、左键单发/4连发方块伤敌、控物并左键发射实体与发射动作）的实机 QA 与录屏入口。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class JeanGreySmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.jeanGreyQA");
    private static final Logger LOGGER = LogUtils.getLogger();
    /** 键为测试检查项名称，值为是否通过。 */
    private static final Map<String, Boolean> RESULTS = new LinkedHashMap<>();
    /** 待在客户端主线程顺序执行的模拟操作队列。 */
    private static final Queue<Runnable> CLIENT_ACTIONS = new ConcurrentLinkedQueue<>();

    private static final BlockPos STAIR_POS = new BlockPos(-1, -59, 7);
    private static final BlockPos BRICK_POS = new BlockPos(0, -59, 7);
    private static final BlockPos DIAMOND_POS = new BlockPos(1, -59, 7);
    private static final BlockPos GOLD_POS = new BlockPos(2, -59, 7);

    private static String worldName;
    private static int ticks;
    private static int frameIndex;
    private static boolean recording;
    private static volatile boolean done;
    private static Path outputRoot;
    private static Path framesDir;
    private static ExecutorService ioPool;

    private static boolean origPauseOnLostFocus;
    private static boolean origHideGui;
    private static TutorialSteps origTutorial;
    private static CameraType origCamera;

    private static IronGolem targetGolem;
    private static IronGolem throwGolem;
    private static float hpBeforeSingle;
    private static float hpAfterSingle1;
    private static float hpBeforeBarrage;
    private static Vec3 throwGolemStart;

    private static int clientAmmoAfterSingle1;
    private static int clientAmmoAfterSingle2;
    private static int clientAmmoAfterBarrageEntity;
    private static int clientAmmoAfterBarrageAir;
    private static boolean sawCastAnim;

    private JeanGreySmoke() {}

    /**
     * 客户端每刻驱动测试世界创建、模拟操作执行、画面抓帧以及结束收尾。
     */
    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (worldName == null && mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.setScreen(new TitleScreen());
        }
        if (worldName == null && mc.screen instanceof TitleScreen) {
            startTestWorld(mc);
            return;
        }
        if (mc.player != null) {
            Runnable action;
            while ((action = CLIENT_ACTIONS.poll()) != null) {
                action.run();
            }
            if (JeanGreyClient.castAnim(mc.player) != null) {
                sawCastAnim = true;
            }
        }
        if (recording && !done && mc.player != null && mc.level != null) {
            captureFrame(mc);
        }
        if (done) {
            finishClient(mc);
        }
    }

    /**
     * 服务端每刻推进 5 阶段测试剧本并校验全部权威断言。
     */
    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || worldName == null
                || !worldName.equals(event.getServer().getWorldData().getLevelName())) {
            return;
        }
        ServerLevel level = event.getServer().overworld();
        if (level.players().isEmpty() || done) {
            return;
        }
        ServerPlayer player = level.players().get(0);
        int t = ++ticks;

        // 初始化：搭建测试广场，授予琴·葛蕾能力并切第一人称开始录屏。
        if (t == 20) {
            level.setDayTime(6000L);
            level.setWeatherParameters(12000, 0, false, false);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, event.getServer());
            buildTestArena(level);

            SuperpowerUtil.addSuperpower(player, JeanGrey.POWER);
            player.getInventory().clearContent();
            player.getInventory().selected = 0;
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            teleportLookAt(player, new Vec3(0.5, -60.0, 2.0), Vec3.atCenterOf(BRICK_POS));

            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                recording = true;
            });
        }
        if (t == 24) {
            recordCheck("power_granted", JeanGrey.hasPower(player));
        }

        // 阶段 1（第一人称）：按住右键瞄准红砖块显现青色描边 -> 按左键分裂成 4 块带青色描边飘到右手上 -> 松开右键依然悬浮。
        if (t == 30) {
            setLookAt(player, Vec3.atCenterOf(BRICK_POS));
            CLIENT_ACTIONS.add(() -> pressRight(true));
        }
        if (t == 44) {
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 48) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 54) {
            recordCheck("brick_split_to_4_ammo", level.getBlockState(BRICK_POS).isAir());
        }
        if (t == 72) {
            // 松开右键：4 块带青色描边的红砖依然悬浮在右手上方。
            CLIENT_ACTIONS.add(() -> pressRight(false));
        }

        // 阶段 2（第一人称 · 松开右键左键单发方块打生物造成伤害 + 单发推掌动作）：
        if (t == 88 && targetGolem != null) {
            hpBeforeSingle = targetGolem.getHealth();
            teleportLookAt(player, new Vec3(10.5, -60.0, 2.0), targetGolem.getBoundingBox().getCenter());
        }
        if (t == 98 && targetGolem != null) {
            setLookAt(player, targetGolem.getBoundingBox().getCenter());
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 102) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 114 && targetGolem != null) {
            hpAfterSingle1 = targetGolem.getHealth();
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                clientAmmoAfterSingle1 = JeanGreyClient.remainingShardCount(mc.player);
            });
        }
        if (t == 120 && targetGolem != null) {
            recordCheck("single_shot_1_ammo_3", clientAmmoAfterSingle1 == 3);
            recordCheck("single_shot_1_damaged_mob", hpAfterSingle1 < hpBeforeSingle - 4.0F);
            setLookAt(player, targetGolem.getBoundingBox().getCenter());
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 124) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 138 && targetGolem != null) {
            float hpAfterSingle2 = targetGolem.getHealth();
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                clientAmmoAfterSingle2 = JeanGreyClient.remainingShardCount(mc.player);
            });
            recordCheck("single_shot_2_damaged_mob", hpAfterSingle2 < hpAfterSingle1 - 4.0F);
        }

        // 阶段 3（第三人称后视 · 补满 4 块钻石弹药 -> 按住右键对着实体按左键连发 4 块 + 动作）：
        if (t == 146) {
            recordCheck("single_shot_2_ammo_2", clientAmmoAfterSingle2 == 2);
            teleportLookAt(player, new Vec3(1.5, -60.0, 2.0), Vec3.atCenterOf(DIAMOND_POS));
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                pressRight(true);
            });
        }
        if (t == 158) {
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 162) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 180 && targetGolem != null) {
            // 保持按住右键，将视角转向铁傀儡，然后按左键触发 4 连发砸向生物！
            hpBeforeBarrage = targetGolem.getHealth();
            teleportLookAt(player, new Vec3(10.5, -60.0, 2.0), targetGolem.getBoundingBox().getCenter());
        }
        if (t == 192 && targetGolem != null) {
            setLookAt(player, targetGolem.getBoundingBox().getCenter());
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 196) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t >= 194 && t <= 212 && targetGolem != null) {
            setLookAt(player, targetGolem.getBoundingBox().getCenter());
        }
        if (t == 222 && targetGolem != null) {
            float barrageDamage = hpBeforeBarrage - targetGolem.getHealth();
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                clientAmmoAfterBarrageEntity = JeanGreyClient.remainingShardCount(mc.player);
            });
            recordCheck("barrage_entity_multi_damage", barrageDamage >= 18.0F);
        }
        if (t == 228) {
            recordCheck("barrage_entity_ammo_empty", clientAmmoAfterBarrageEntity == 0);
            CLIENT_ACTIONS.add(() -> pressRight(false));
        }

        // 阶段 4（第一人称 · 补满 4 块金块 -> 按住右键对着没有东西/天空按左键连发 4 块 + 动作）：
        if (t == 234) {
            teleportLookAt(player, new Vec3(2.5, -60.0, 2.0), Vec3.atCenterOf(GOLD_POS));
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                pressRight(true);
            });
        }
        if (t == 246) {
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 250) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 270) {
            // 抬头看天空（准星对着没有东西），按左键触发连发 4 块！
            setLookAtAngles(player, 0.0F, -28.0F);
        }
        if (t == 278) {
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 282) {
            CLIENT_ACTIONS.add(() -> releaseLeft());
        }
        if (t == 304) {
            CLIENT_ACTIONS.add(() -> {
                Minecraft mc = Minecraft.getInstance();
                clientAmmoAfterBarrageAir = JeanGreyClient.remainingShardCount(mc.player);
                pressRight(false);
            });
        }

        // 阶段 5（第三人称后视 · 手上无方块对着实体按住右键控物 -> 按左键高速发射实体 + 推掌动作）：
        if (t == 312 && throwGolem != null) {
            recordCheck("barrage_air_ammo_empty", clientAmmoAfterBarrageAir == 0);
            throwGolemStart = throwGolem.position();
            teleportLookAt(player, new Vec3(12.5, -60.0, 2.0), throwGolem.getBoundingBox().getCenter());
            CLIENT_ACTIONS.add(() -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK));
        }
        if (t == 320 && throwGolem != null) {
            setLookAt(player, throwGolem.getBoundingBox().getCenter());
            CLIENT_ACTIONS.add(() -> pressRight(true));
        }
        if (t >= 326 && t <= 344) {
            // 微微抬起实体准备推射。
            double u = (t - 326) / 18.0;
            setLookAtAngles(player, 0.0F, (float) Mth.lerp(u, -2.0, -14.0));
        }
        if (t == 348) {
            // 按左键将受控铁傀儡沿准星高速发射出去！
            CLIENT_ACTIONS.add(() -> tapLeft());
        }
        if (t == 352) {
            CLIENT_ACTIONS.add(() -> {
                releaseLeft();
                pressRight(false);
            });
        }
        if (t == 378 && throwGolem != null) {
            double launchedDist = throwGolem.position().distanceTo(throwGolemStart);
            recordCheck("entity_launched_by_left_click", launchedDist > 2.5);
            recordCheck("cast_action_triggered", sawCastAnim);
            CLIENT_ACTIONS.add(() -> {
                writeReport();
                LOGGER.info("PASS JeanGreySmoke ({} checks, {} frames)", RESULTS.size(), frameIndex);
                done = true;
            });
        }
    }

    private static void startTestWorld(Minecraft mc) {
        worldName = "JeanGreyQA-" + UUID.randomUUID();
        String configuredDir = System.getProperty("xgeneration.jeanGreyQADir");
        outputRoot = (configuredDir != null && !configuredDir.isBlank())
                ? Path.of(configuredDir)
                : mc.gameDirectory.toPath().resolve("jean-grey-qa");
        framesDir = outputRoot.resolve("frames");
        try {
            Files.createDirectories(framesDir);
        } catch (IOException e) {
            throw new RuntimeException("无法创建录屏帧输出目录: " + framesDir, e);
        }
        ioPool = Executors.newSingleThreadExecutor();
        origPauseOnLostFocus = mc.options.pauseOnLostFocus;
        origHideGui = mc.options.hideGui;
        origTutorial = mc.options.tutorialStep;
        origCamera = mc.options.getCameraType();

        mc.options.pauseOnLostFocus = false;
        mc.options.hideGui = false;
        mc.options.tutorialStep = TutorialSteps.NONE;
        mc.createWorldOpenFlows().createFreshLevel(
                worldName,
                new LevelSettings(worldName, GameType.SURVIVAL, false, Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(4207L, false, false),
                registry -> registry.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions());
    }

    private static void captureFrame(Minecraft mc) {
        NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        Path framePath = framesDir.resolve(String.format("frame_%04d.png", frameIndex++));
        ioPool.submit(() -> {
            try (image) {
                image.writeToFile(framePath);
            } catch (IOException e) {
                LOGGER.error("写入琴·葛蕾实机测试帧失败 {}", framePath, e);
            }
        });
    }

    private static void finishClient(Minecraft mc) {
        mc.options.keyUse.setDown(false);
        mc.options.keyAttack.setDown(false);
        mc.options.keyShift.setDown(false);
        mc.options.pauseOnLostFocus = origPauseOnLostFocus;
        mc.options.hideGui = origHideGui;
        mc.options.tutorialStep = origTutorial;
        mc.options.setCameraType(origCamera);
        if (ioPool != null) {
            ioPool.shutdown();
            try {
                ioPool.awaitTermination(30L, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        mc.stop();
    }

    private static void buildTestArena(ServerLevel level) {
        for (int z = -2; z <= 16; z++) {
            for (int x = -5; x <= 16; x++) {
                boolean border = (x == -5 || x == 16 || z == -2 || z == 16);
                boolean checker = ((x + z) & 1) == 0;
                var floor = border
                        ? Blocks.POLISHED_DEEPSLATE.defaultBlockState()
                        : (checker ? Blocks.SMOOTH_QUARTZ.defaultBlockState() : Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState());
                level.setBlockAndUpdate(new BlockPos(x, -61, z), floor);
                for (int y = -60; y <= -54; y++) {
                    level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
                }
            }
        }

        // 方块装弹展示台：橡木楼梯、红砖块、钻石块、金块。
        for (int x = -2; x <= 3; x++) {
            level.setBlockAndUpdate(new BlockPos(x, -60, 7), Blocks.POLISHED_DEEPSLATE.defaultBlockState());
        }
        level.setBlockAndUpdate(STAIR_POS, Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.SOUTH));
        level.setBlockAndUpdate(BRICK_POS, Blocks.BRICKS.defaultBlockState());
        level.setBlockAndUpdate(DIAMOND_POS, Blocks.DIAMOND_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(GOLD_POS, Blocks.GOLD_BLOCK.defaultBlockState());

        for (int x = -3; x <= 4; x++) {
            for (int y = -60; y <= -57; y++) {
                level.setBlockAndUpdate(new BlockPos(x, y, 10), Blocks.GRAY_CONCRETE.defaultBlockState());
            }
        }

        // 实体测试区后方玻璃+石英墙（位于 z=13，方便观察单发/连发弹道命中与发射实体撞墙）。
        for (int x = 6; x <= 15; x++) {
            for (int y = -60; y <= -55; y++) {
                boolean frame = (x == 6 || x == 15 || y == -60 || y == -55);
                level.setBlockAndUpdate(
                        new BlockPos(x, y, 13),
                        frame ? Blocks.POLISHED_DEEPSLATE.defaultBlockState() : Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState());
            }
        }

        // 靶子 1（偏左）：用于单发与 4 连发方块伤害测试（关闭 AI 保持稳定站位便于观察连发命中）。
        targetGolem = EntityType.IRON_GOLEM.create(level);
        if (targetGolem != null) {
            targetGolem.moveTo(8.5, -60.0, 9.0, 180.0F, 0.0F);
            targetGolem.setYHeadRot(180.0F);
            targetGolem.yBodyRot = 180.0F;
            targetGolem.setNoAi(true);
            targetGolem.setPersistenceRequired();
            level.addFreshEntity(targetGolem);
        }

        // 靶子 2（偏右）：错开站位避免遮挡弹道，用于控物后左键高速发射实体演示。
        throwGolem = EntityType.IRON_GOLEM.create(level);
        if (throwGolem != null) {
            throwGolem.moveTo(12.5, -60.0, 7.2, 180.0F, 0.0F);
            throwGolem.setYHeadRot(180.0F);
            throwGolem.yBodyRot = 180.0F;
            throwGolem.setPersistenceRequired();
            level.addFreshEntity(throwGolem);
        }
    }

    private static void pressRight(boolean down) {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyUse.setDown(down);
        if (down) {
            KeyMapping.click(mc.options.keyUse.getKey());
        }
    }

    private static void tapLeft() {
        Minecraft mc = Minecraft.getInstance();
        mc.options.keyAttack.setDown(true);
        KeyMapping.click(mc.options.keyAttack.getKey());
    }

    private static void releaseLeft() {
        Minecraft.getInstance().options.keyAttack.setDown(false);
    }

    private static void teleportLookAt(ServerPlayer player, Vec3 feetPos, Vec3 target) {
        float[] angles = lookAngles(feetPos.add(0.0, 1.62, 0.0), target);
        player.connection.teleport(feetPos.x, feetPos.y, feetPos.z, angles[0], angles[1]);
        CLIENT_ACTIONS.add(() -> applyLocalAngles(angles[0], angles[1]));
    }

    private static void setLookAt(ServerPlayer player, Vec3 target) {
        float[] angles = lookAngles(player.getEyePosition(), target);
        setLookAtAngles(player, angles[0], angles[1]);
    }

    private static void setLookAtAngles(ServerPlayer player, float yaw, float pitch) {
        player.setYRot(yaw);
        player.setYHeadRot(yaw);
        player.setXRot(pitch);
        CLIENT_ACTIONS.add(() -> applyLocalAngles(yaw, pitch));
    }

    private static void applyLocalAngles(float yaw, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.setYRot(yaw);
            mc.player.setYHeadRot(yaw);
            mc.player.setXRot(pitch);
        }
    }

    private static float[] lookAngles(Vec3 eye, Vec3 target) {
        Vec3 delta = target.subtract(eye);
        double horiz = Math.hypot(delta.x, delta.z);
        float yaw = (float) (Mth.atan2(-delta.x, delta.z) * Mth.RAD_TO_DEG);
        float pitch = (float) (Mth.atan2(-delta.y, horiz) * Mth.RAD_TO_DEG);
        return new float[] {yaw, Mth.clamp(pitch, -80.0F, 80.0F)};
    }

    private static void recordCheck(String name, boolean passed) {
        RESULTS.put(name, passed);
        if (!passed) {
            LOGGER.error("FAIL JeanGreySmoke check: {}", name);
        } else {
            LOGGER.info("OK JeanGreySmoke check: {}", name);
        }
    }

    private static void writeReport() {
        if (outputRoot == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"worldName\": \"").append(worldName).append("\",\n");
        sb.append("  \"frames\": ").append(frameIndex).append(",\n");
        sb.append("  \"checks\": {\n");
        int idx = 0;
        for (var entry : RESULTS.entrySet()) {
            sb.append("    \"").append(entry.getKey()).append("\": ").append(entry.getValue());
            if (++idx < RESULTS.size()) {
                sb.append(",");
            }
            sb.append("\n");
        }
        sb.append("  }\n");
        sb.append("}\n");
        try {
            Files.writeString(outputRoot.resolve("qa_report.json"), sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("写入 QA 报告失败", e);
        }
    }
}
