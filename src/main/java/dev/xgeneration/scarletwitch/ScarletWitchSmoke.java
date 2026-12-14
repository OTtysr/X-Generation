package dev.xgeneration.scarletwitch;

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

import java.util.Arrays;
import java.util.UUID;

/** Opt-in live integrated-client QA suite for Scarlet Witch (-PscarletWitchQA). Excluded from release JAR. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class ScarletWitchSmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.scarletWitchQA");
    private static String world;
    private static int ticks;
    private static volatile String pendingShot;
    private static volatile Runnable pendingClientAction;
    private static volatile boolean done;

    private static Zombie boltTarget;
    private static Zombie crushTarget;
    private static Zombie riftTarget;
    private static Zombie hexTarget;
    private static Arrow hostileArrow;
    private static Arrow hexArrow;
    private static BlockPos intactGlass;

    private ScarletWitchSmoke() {}

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.setScreen(new TitleScreen());
        }
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "ScarletWitchQA-" + UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(
                world,
                new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(8812, false, false),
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

            // 1. Grant Scarlet Witch X-Gene & verify 6 abilities + Mutant pool (NOT in Inhuman pool!)
            SuperpowerUtil.addSuperpower(p, XGeneration.id("scarlet_witch"));
            var power = PowerManager.getInstance(level).getPower(XGeneration.id("scarlet_witch"));
            boolean mutantOnly = Arrays.asList(GeneSurvey.Lineage.mutantPool()).contains(GeneSurvey.Lineage.SCARLET_WITCH)
                && !Genetics.INHUMAN_PROFILES.contains(XGeneration.id("scarlet_witch"));
            check("gene_power_loaded", ScarletWitch.worn(p) && power != null && power.getAbilities().size() == 6
                && mutantOnly && MutantMobs.SCARLET_WITCH_EGG.get() != null);

            // 2. Spawn 2 Scarlet Witch NPCs: Normal (left) & Chaos Form floating with glowing hand orbs (right)
            MutantMob.ScarletWitchMob wNorm = MutantMobs.SCARLET_WITCH.get().create(level);
            MutantMob.ScarletWitchMob wChaos = MutantMobs.SCARLET_WITCH.get().create(level);
            wNorm.moveTo(-0.7, -60.0, 4.2, 180.0f, 0.0f);
            wNorm.setYHeadRot(180.0f); wNorm.yBodyRot = 180.0f;
            wNorm.setNoAi(true);

            wChaos.moveTo(1.7, -59.5, 4.2, 180.0f, 0.0f);
            wChaos.setYHeadRot(180.0f); wChaos.yBodyRot = 180.0f;
            wChaos.setNoAi(true);
            wChaos.setNoGravity(true);
            wChaos.setAlternate(true);

            level.addFreshEntity(wNorm);
            level.addFreshEntity(wChaos);
            p.getInventory().add(new ItemStack(MutantMobs.SCARLET_WITCH_EGG.get()));
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
        }

        if (t == 52) {
            pendingShot = "scarlet-npc-lineup.png";
        }

        if (t == 64) {
            // 3. Scarlet Levitation + 3D Crown + Orbiting Hand Orbs + Rotating 3D Floor Rune Circle!
            ScarletWitchAbility.triggerSkillForTest(p, 2, false);
            p.connection.teleport(16.5, -57.2, 0.5, 0.0f, 8.0f);
            check("levitation_enabled", ScarletWitchAbility.isFlightEnabled(p) && p.getAbilities().mayfly);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 74) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 78) {
            pendingShot = "scarlet-levitation-overlay.png";
        }

        if (t == 88) {
            // 4. Chaos Bolts (x3 -> includes Double-Helix Beam!) + Chaos Mark + Runic Ward Projectile Hijack
            ScarletWitchAbility.triggerSkillForTest(p, 2, false); // turn off flight
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
            p.connection.teleport(34.5, -60.0, 0.5, 0.0f, 2.0f);

            boltTarget = EntityType.ZOMBIE.create(level);
            boltTarget.moveTo(34.5, -60.0, 8.5, 180.0f, 0.0f);
            boltTarget.setNoAi(true);
            level.addFreshEntity(boltTarget);

            hostileArrow = new Arrow(level, 34.5, -58.5, 5.8);
            hostileArrow.setDeltaMovement(0.0, 0.0, -0.5);
            level.addFreshEntity(hostileArrow);
        }

        if (t == 92) {
            ScarletWitchAbility.triggerSkillForTest(p, 0, false); // Bolt 1 -> marks target!
            check("chaos_mark_and_barrage",
                ScarletWitchAbility.isChaosMarked(boltTarget, level.getGameTime())
                    && boltTarget.getHealth() < boltTarget.getMaxHealth());
            ScarletWitchAbility.triggerSkillForTest(p, 3, false); // Runic Ward hijacks arrow!
            check("ward_projectile_hijack", hostileArrow.getOwner() == p && hostileArrow.getDeltaMovement().z > 0.5);
        }

        if (t == 98) {
            // 5. Telekinetic Grab + Reality Rift + Screenshot of Twin Rings & Black-Crimson Space Tear!
            p.connection.teleport(56.5, -60.0, 0.5, 0.0f, 2.0f);
            intactGlass = new BlockPos(56, -59, 9);
            level.setBlockAndUpdate(intactGlass, Blocks.GLASS.defaultBlockState());

            crushTarget = EntityType.ZOMBIE.create(level);
            crushTarget.moveTo(55.5, -60.0, 7.5, 180.0f, 0.0f);
            crushTarget.setNoAi(true);
            level.addFreshEntity(crushTarget);

            riftTarget = EntityType.ZOMBIE.create(level);
            riftTarget.moveTo(57.5, -60.0, 10.5, 180.0f, 0.0f);
            riftTarget.setNoAi(true);
            level.addFreshEntity(riftTarget);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 104) {
            ScarletWitchAbility.triggerSkillForTest(p, 1, false); // Grab both!
            ScarletWitchAbility.triggerSkillForTest(p, 4, false); // Start 7t gather -> Rift opens at t == 111
            check("telekinesis_grabbed", ScarletWitchAbility.heldCount(p) >= 1);
        }

        if (t == 116) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 119) {
            pendingShot = "scarlet-telekinesis-rift.png";
        }

        if (t == 124) {
            // Sneak+Press -> Reality Crush!
            ScarletWitchAbility.triggerSkillForTest(p, 1, true);
        }

        if (t == 150) {
            check("crush_and_rift_no_grief",
                (!crushTarget.isAlive() || crushTarget.getHealth() < crushTarget.getMaxHealth())
                    && (!riftTarget.isAlive() || riftTarget.getHealth() < riftTarget.getMaxHealth())
                    && level.getBlockState(intactGlass).is(Blocks.GLASS));

            // 6. THE HEX · Chaos Ascension (22-block 3D Crimson Hex Dome!) + Finale Detonation!
            p.connection.teleport(96.5, -60.0, 0.5, 0.0f, 5.0f);
            intactGlass = new BlockPos(96, -59, 6);
            level.setBlockAndUpdate(intactGlass, Blocks.GLASS.defaultBlockState());

            hexTarget = EntityType.ZOMBIE.create(level);
            hexTarget.moveTo(96.5, -60.0, 10.0, 180.0f, 0.0f);
            hexTarget.setNoAi(true);
            level.addFreshEntity(hexTarget);

            hexArrow = new Arrow(level, 96.5, -58.5, 12.0);
            hexArrow.setDeltaMovement(0.0, 0.0, -0.5);
            level.addFreshEntity(hexArrow);

            ScarletWitchAbility.triggerSkillForTest(p, 5, false); // Unleash The Hex!
            check("the_hex_active", ScarletWitchAbility.isInChaosForm(p));
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 160) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 164) {
            pendingShot = "scarlet-the-hex-dome.png";
        }

        if (t == 170) {
            // Confirm Hex dissolved hostile projectile & press Slot 5 again for "No More..." Finale!
            boolean dissolved = !hexArrow.isAlive();
            ScarletWitchAbility.triggerSkillForTest(p, 5, false);
            check("the_hex_finale_and_no_grief",
                dissolved && !ScarletWitchAbility.isInChaosForm(p)
                    && (!hexTarget.isAlive() || hexTarget.getHealth() < hexTarget.getMaxHealth())
                    && level.getBlockState(intactGlass).is(Blocks.GLASS));
            System.out.println("SCARLET_WITCH_QA_DONE");
            done = true;
        }
    }

    private static void check(String name, boolean ok) {
        System.out.println("SCARLET_WITCH_QA " + name + "=" + (ok ? "PASS" : "FAIL"));
        if (!ok) {
            throw new IllegalStateException("Scarlet Witch QA failed: " + name);
        }
    }
}
