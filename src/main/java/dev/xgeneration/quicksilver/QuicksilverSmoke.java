package dev.xgeneration.quicksilver;

import dev.xgeneration.XGeneration;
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
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.UUID;

/** Opt-in live integrated-client QA suite for Quicksilver (-PquicksilverQA). Excluded from release JAR. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverSmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.quicksilverQA");
    private static String world;
    private static int ticks;
    private static volatile String pendingShot;
    private static volatile Runnable pendingClientAction;
    private static volatile boolean done;

    private static Zombie btTarget;
    private static Arrow frozenArrow;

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
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(
                world,
                new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(5150, false, false),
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

            // 1. Grant Quicksilver X-Gene & verify Palladium power + 6 abilities
            SuperpowerUtil.addSuperpower(p, XGeneration.id("quicksilver"));
            var power = PowerManager.getInstance(level).getPower(XGeneration.id("quicksilver"));
            check("gene_power_loaded", Quicksilver.worn(p) && power != null && power.getAbilities().size() == 6);
            check("egg_registered", MutantMobs.QUICKSILVER_EGG.get() != null && Genetics.PROFILES.contains(XGeneration.id("quicksilver")));

            // 2. Spawn 2 Quicksilver NPCs side-by-side: goggles-up (calm) & goggles-down (alternate)
            MutantMob.QuicksilverMob qsUp = MutantMobs.QUICKSILVER.get().create(level);
            MutantMob.QuicksilverMob qsDown = MutantMobs.QUICKSILVER.get().create(level);
            qsUp.moveTo(-0.4, -60.0, 3.8, 180.0f, 0.0f);
            qsUp.setYHeadRot(180.0f); qsUp.yBodyRot = 180.0f;
            qsDown.moveTo(1.4, -60.0, 3.8, 180.0f, 0.0f);
            qsDown.setYHeadRot(180.0f); qsDown.yBodyRot = 180.0f;
            qsDown.setAlternate(true);
            level.addFreshEntity(qsUp);
            level.addFreshEntity(qsDown);

            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Quicksilver.GOGGLES.get()));
            p.getInventory().add(new ItemStack(Quicksilver.GOGGLES.get()));
            p.getInventory().add(new ItemStack(MutantMobs.QUICKSILVER_EGG.get()));
        }

        if (t == 52) {
            pendingShot = "quicksilver-npc-lineup.png";
        }

        if (t == 64) {
            // 3. Test Speed Gears 0 -> 1 -> 2 -> 3 & verify attribute modifier
            double baseSpeed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
            QuicksilverAbility.triggerSkillForTest(p, 0, false); // DASH
            QuicksilverAbility.triggerSkillForTest(p, 0, false); // SONIC
            QuicksilverAbility.triggerSkillForTest(p, 0, false); // SUPERSONIC
            double machSpeed = p.getAttributeValue(Attributes.MOVEMENT_SPEED);
            check("speed_gears", QuicksilverAbility.getGear(p) == Quicksilver.Gear.SUPERSONIC && machSpeed > baseSpeed + 0.25);

            // Switch to 3rd-person front camera to inspect optional 3D goggles & headphones on player head!
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 78) {
            pendingShot = "quicksilver-goggles-closeup.png";
        }

        if (t == 90) {
            // 4. Bullet Time ("Time in a Bottle") test: frozen mob + suspended arrow + delayed hit stacking!
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
            p.connection.teleport(28.5, -60.0, 0.5, 0.0f, 4.0f);

            btTarget = EntityType.ZOMBIE.create(level);
            btTarget.moveTo(28.5, -60.0, 5.8, 180.0f, 0.0f);
            btTarget.setNoAi(false);
            level.addFreshEntity(btTarget);

            frozenArrow = new Arrow(level, 26.8, -58.4, 7.6);
            frozenArrow.setDeltaMovement(0.0, 0.02, -1.6);
            level.addFreshEntity(frozenArrow);

            QuicksilverAbility.setMomentum(p, 85.0f);
            QuicksilverAbility.triggerSkillForTest(p, 5, false); // Activate Bullet Time!
            check("bullet_time_active", QuicksilverAbility.isInBulletTime(p));
        }

        if (t == 98) {
            // Confirm arrow is suspended mid-air and land a melee hit + Rapid Blitz during Bullet Time
            check("arrow_suspended", frozenArrow != null && frozenArrow.isAlive() && frozenArrow.getDeltaMovement().length() < 0.12);
            float hpBefore = btTarget.getHealth();
            btTarget.hurt(level.damageSources().playerAttack(p), 6.0f);
            btTarget.hurt(level.damageSources().playerAttack(p), 6.0f);
            QuicksilverAbility.triggerSkillForTest(p, 1, false); // Rapid Blitz stacks hits too!
            check("delayed_hits_stacked", QuicksilverAbility.delayedHitCount(p) >= 2 && btTarget.getHealth() == hpBefore);
        }

        if (t == 106) {
            pendingShot = "quicksilver-bullet-time.png";
        }

        if (t == 114) {
            // End Bullet Time -> simultaneous delayed detonation!
            QuicksilverAbility.triggerSkillForTest(p, 5, false);
            check("bullet_time_detonated", !QuicksilverAbility.isInBulletTime(p) && (!btTarget.isAlive() || btTarget.getHealth() < btTarget.getMaxHealth()));

            // 5. Phase Vibration intangibility test
            QuicksilverAbility.triggerSkillForTest(p, 3, false);
            p.setHealth(p.getMaxHealth());
            p.hurt(level.damageSources().generic(), 8.0f);
            check("phase_intangible", QuicksilverAbility.isPhasing(p) && p.getHealth() == p.getMaxHealth());

            // 6. Sonic Vortex + Mach Slam spectacle & non-destructive check
            p.connection.teleport(55.5, -60.0, 0.5, 0.0f, 8.0f);
            QuicksilverAbility.setMomentum(p, 100.0f);
            QuicksilverAbility.triggerSkillForTest(p, 2, false); // Vortex
            QuicksilverAbility.triggerSkillForTest(p, 4, false); // Mach Slam
            QuicksilverFx.broadcastFx(level, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(), new Vec3(54.0, -60.0, 4.5), Vec3.ZERO, 155f, 1.0f, 30);
            QuicksilverFx.broadcastFx(level, QuicksilverFx.FxKind.AFTERIMAGE, p.getId(), new Vec3(57.0, -60.0, 4.5), Vec3.ZERO, 205f, 1.0f, 30);
            QuicksilverFx.broadcastFx(level, QuicksilverFx.FxKind.BLITZ_STREAK, p.getId(), new Vec3(54.0, -59.0, 4.5), new Vec3(57.0, -59.0, 4.5), 180f, 0.35f, 24);
            QuicksilverFx.broadcastFx(level, QuicksilverFx.FxKind.VORTEX_CYCLONE, p.getId(), new Vec3(55.5, -60.0, 5.5), Vec3.ZERO, 0f, 5.5f, 24);
            QuicksilverFx.broadcastFx(level, QuicksilverFx.FxKind.MACH_CONES, p.getId(), new Vec3(55.5, -60.0, 5.5), Vec3.ZERO, 0f, 7.0f, 24);
        }

        if (t == 124) {
            pendingShot = "quicksilver-sonic-vfx.png";
        }

        if (t == 140) {
            boolean intact = true;
            for (int dx = -6; dx <= 6; dx++) {
                for (int dz = -6; dz <= 6; dz++) {
                    if (level.getBlockState(new BlockPos(55 + dx, -61, 5 + dz)).isAir()) {
                        intact = false;
                    }
                }
            }
            check("non_destructive", intact);
            System.out.println("QuicksilverQA ALL PASS");
            done = true;
        }
    }

    private static void check(String name, boolean ok) {
        System.out.println("QuicksilverQA " + name + "=" + (ok ? "PASS" : "FAIL"));
        if (!ok) throw new IllegalStateException("QuicksilverQA failed: " + name);
    }
}
