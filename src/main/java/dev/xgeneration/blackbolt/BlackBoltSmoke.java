package dev.xgeneration.blackbolt;

import dev.xgeneration.XGeneration;
import dev.xgeneration.genetics.GeneSurvey;
import dev.xgeneration.genetics.Genetics;
import dev.xgeneration.mutant.MutantMob;
import dev.xgeneration.mutant.MutantMobs;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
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
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.UUID;

/** Opt-in live integrated-client QA suite for Black Bolt (-PblackBoltQA). Excluded from release JAR. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class BlackBoltSmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.blackBoltQA");
    private static String world;
    private static int ticks;
    private static volatile String pendingShot;
    private static volatile Runnable pendingClientAction;
    private static volatile boolean done;

    private static Zombie whisperTarget;
    private static Zombie fistTarget;
    private static Zombie beamTarget;
    private static Zombie chatShortTarget;
    private static Zombie chatFarTarget;
    private static Zombie roarTarget;
    private static Arrow hostileArrow;
    private static BlockPos intactCheckPos;

    private BlackBoltSmoke() {}

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.setScreen(new TitleScreen());
        }
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "BlackBoltQA-" + UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(
                world,
                new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(7104, false, false),
                r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
            );
        }
        if (pendingClientAction != null && mc.player != null) {
            Runnable act = pendingClientAction;
            pendingClientAction = null;
            act.run();
        }
        if (pendingShot != null && mc.player != null) {
            String name = pendingShot;
            pendingShot = null;
            Screenshot.grab(mc.gameDirectory, name, mc.getMainRenderTarget(), msg -> {});
        }
        if (done) mc.stop();
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || world == null
            || !world.equals(event.getServer().getWorldData().getLevelName())) return;
        ServerLevel level = event.getServer().overworld();
        if (level.players().isEmpty() || done) return;
        ServerPlayer p = level.players().get(0);
        int t = ++ticks;

        if (t == 35) {
            level.setDayTime(6000);
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            p.connection.teleport(0.5, -60.0, 0.5, 0.0f, 6.0f);

            // 1. Grant Black Bolt Inhuman power & verify Palladium power + 6 abilities (5 active + 1 passive chat voice)
            SuperpowerUtil.addSuperpower(p, XGeneration.id("black_bolt"));
            var power = PowerManager.getInstance(level).getPower(XGeneration.id("black_bolt"));
            check("gene_power_loaded", BlackBolt.worn(p) && power != null && power.getAbilities().size() == 6);

            // 2. Verify Terrigen Inhuman-only pool vs Mutant-only fossil pool
            boolean inhumanOnly = Genetics.INHUMAN_PROFILES.size() == 1
                && Genetics.INHUMAN_PROFILES.contains(XGeneration.id("black_bolt"));
            var mutantPool = java.util.Arrays.asList(GeneSurvey.Lineage.mutantPool());
            boolean fossilMutantsOnly = !mutantPool.contains(GeneSurvey.Lineage.BLACK_BOLT)
                && mutantPool.size() >= 6;
            check("inhuman_pool_split", inhumanOnly && fossilMutantsOnly && MutantMobs.BLACK_BOLT_EGG.get() != null);

            // 3. Spawn 2 Black Bolt NPCs side-by-side: folded wings (left) & hovering spread wings (right)
            MutantMob.BlackBoltMob bbFold = MutantMobs.BLACK_BOLT.get().create(level);
            MutantMob.BlackBoltMob bbFly = MutantMobs.BLACK_BOLT.get().create(level);
            bbFold.moveTo(-0.7, -60.0, 4.4, 180.0f, 0.0f);
            bbFold.setYHeadRot(180.0f); bbFold.yBodyRot = 180.0f;
            bbFold.setNoAi(true);
            bbFly.moveTo(1.7, -59.35, 4.4, 180.0f, 0.0f);
            bbFly.setYHeadRot(180.0f); bbFly.yBodyRot = 180.0f;
            bbFly.setNoAi(true);
            bbFly.setNoGravity(true);
            bbFly.setOnGround(false);
            bbFly.setAlternate(true);
            level.addFreshEntity(bbFold);
            level.addFreshEntity(bbFly);

            p.getInventory().add(new ItemStack(MutantMobs.BLACK_BOLT_EGG.get()));
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
        }

        if (t == 52) {
            pendingShot = "blackbolt-npc-lineup.png";
        }

        if (t == 64) {
            // 4. Toggle Anti-Gravity Flight & lift player mid-air -> verify 3D forehead tuning fork + spread wings on player skin!
            BlackBoltAbility.triggerSkillForTest(p, 2, 0f);
            p.connection.teleport(14.5, -56.5, 0.5, 0.0f, 4.0f);
            check("flight_toggled", BlackBoltAbility.isFlightEnabled(p) && p.getAbilities().mayfly);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 76) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 78) {
            pendingShot = "blackbolt-flight-wings.png";
        }

        if (t == 90) {
            // 5. Whisper cone: hurts enemy, shatters hostile arrow, zero block damage!
            BlackBoltAbility.triggerSkillForTest(p, 2, 0f); // turn off flight
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
            p.connection.teleport(32.5, -60.0, 0.5, 0.0f, 2.0f);

            intactCheckPos = new BlockPos(32, -59, 6);
            level.setBlockAndUpdate(intactCheckPos, Blocks.GLASS.defaultBlockState());

            whisperTarget = EntityType.ZOMBIE.create(level);
            whisperTarget.moveTo(32.5, -60.0, 7.5, 180.0f, 0.0f);
            whisperTarget.setNoAi(true);
            level.addFreshEntity(whisperTarget);

            hostileArrow = new Arrow(level, 32.5, -58.6, 5.2);
            hostileArrow.setDeltaMovement(0.0, 0.0, -0.4);
            level.addFreshEntity(hostileArrow);
        }

        if (t == 96) {
            BlackBoltAbility.triggerSkillForTest(p, 0, 0.85f);
        }

        if (t == 100) {
            check("whisper_hit_and_shatter",
                (!whisperTarget.isAlive() || whisperTarget.getHealth() < whisperTarget.getMaxHealth())
                    && !hostileArrow.isAlive()
                    && level.getBlockState(intactCheckPos).is(Blocks.GLASS));

            // 6. King's Fist + Tuning Fork Electron Beam + Length-Scaled Chat Sonic Wave (with 40-char cap!)
            p.connection.teleport(52.5, -60.0, 0.5, 0.0f, 2.0f);
            fistTarget = EntityType.ZOMBIE.create(level);
            fistTarget.moveTo(52.5, -60.0, 3.6, 180.0f, 0.0f);
            fistTarget.setNoAi(true);
            level.addFreshEntity(fistTarget);

            beamTarget = EntityType.ZOMBIE.create(level);
            beamTarget.moveTo(52.5, -60.0, 14.5, 180.0f, 0.0f);
            beamTarget.setNoAi(true);
            level.addFreshEntity(beamTarget);
        }

        if (t == 105) {
            BlackBoltAbility.triggerSkillForTest(p, 3, 0f); // Fork beam first (long range)
            BlackBoltAbility.triggerSkillForTest(p, 1, 0f); // King's Fist lunge
        }

        if (t == 110) {
            check("fist_and_beam",
                (!fistTarget.isAlive() || fistTarget.getHealth() < fistTarget.getMaxHealth())
                    && (!beamTarget.isAlive() || beamTarget.getHealth() < beamTarget.getMaxHealth()));

            // 6b. Chat Sonic Wave scaling & cap check (blank vs short vs medium vs 40-char cap vs 65-char over-cap)
            var blankStats = BlackBoltAbility.computeChatStats("     ");
            var shortStats = BlackBoltAbility.computeChatStats("哈");
            var medStats = BlackBoltAbility.computeChatStats("这是一段测试黑蝠王聊天声波缩放的句子");
            var capStats = BlackBoltAbility.computeChatStats("一二三四五六七八九十".repeat(4));
            var overStats = BlackBoltAbility.computeChatStats("一二三四五六七八九十".repeat(6) + "超越上限");
            boolean mathOk = blankStats.rawChars() == 0 && blankStats.damage() == 0f
                && shortStats.damage() < medStats.damage() && medStats.damage() < capStats.damage()
                && shortStats.range() < medStats.range() && medStats.range() < capStats.range()
                && capStats.capped() && overStats.capped()
                && overStats.effectiveChars() == BlackBoltAbility.CHAT_MAX_CHARS
                && overStats.damage() == capStats.damage()
                && overStats.range() == capStats.range();
            check("chat_wave_cap_math", mathOk);

            p.connection.teleport(64.5, -60.0, 0.5, 0.0f, 2.0f);
            chatShortTarget = EntityType.ZOMBIE.create(level);
            chatShortTarget.moveTo(64.5, -60.0, 5.5, 180.0f, 0.0f);
            chatShortTarget.setNoAi(true);
            level.addFreshEntity(chatShortTarget);

            chatFarTarget = EntityType.ZOMBIE.create(level);
            chatFarTarget.moveTo(64.5, -60.0, 22.5, 180.0f, 0.0f);
            chatFarTarget.setNoAi(true);
            level.addFreshEntity(chatFarTarget);
        }

        if (t == 114) {
            // Short 1-char message hits close target lightly (~6 dmg) and does NOT reach far target at 22 blocks
            BlackBoltAbility.triggerChatWhisperForTest(p, "哈");
            check("chat_short_range_bound",
                chatShortTarget.isAlive() && chatShortTarget.getHealth() < chatShortTarget.getMaxHealth()
                    && chatFarTarget.getHealth() == chatFarTarget.getMaxHealth());

            // Long 50-char capped message reaches 22 blocks and kills/heavily damages the far target!
            BlackBoltAbility.triggerChatWhisperForTest(p, "黑蝠王开口宣告全功率准声波测试消息超出四十字符上限仍然保持平稳封顶威力！");
        }

        if (t == 118) {
            check("chat_long_reaches_far",
                !chatFarTarget.isAlive() || chatFarTarget.getHealth() < chatFarTarget.getMaxHealth() - 18.0f);

            // 7. Destructive Roar ("ENOUGH") + live quasi-sonic ripple VFX screenshot!
            p.connection.teleport(76.5, -60.0, 0.5, 0.0f, 4.0f);
            intactCheckPos = new BlockPos(76, -59, 8);
            level.setBlockAndUpdate(intactCheckPos, Blocks.GLASS.defaultBlockState());

            roarTarget = EntityType.ZOMBIE.create(level);
            roarTarget.moveTo(76.5, -60.0, 12.5, 180.0f, 0.0f);
            roarTarget.setNoAi(true);
            level.addFreshEntity(roarTarget);

            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
            BlackBoltAbility.triggerSkillForTest(p, 4, 0f); // 16-tick inhale -> unleashes at t == 134
        }

        if (t == 136) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 139) {
            // Capture right in the middle of the propagating 32-block quasi-sonic ripple corridor!
            pendingShot = "blackbolt-sonic-vfx.png";
        }

        if (t == 150) {
            check("roar_hit_and_no_grief",
                (!roarTarget.isAlive() || roarTarget.getHealth() < roarTarget.getMaxHealth())
                    && level.getBlockState(intactCheckPos).is(Blocks.GLASS));
            System.out.println("BLACK_BOLT_QA_DONE");
            done = true;
        }
    }

    private static void check(String name, boolean ok) {
        System.out.println("BLACK_BOLT_QA " + name + "=" + (ok ? "PASS" : "FAIL"));
        if (!ok) {
            throw new IllegalStateException("Black Bolt QA failed: " + name);
        }
    }
}
