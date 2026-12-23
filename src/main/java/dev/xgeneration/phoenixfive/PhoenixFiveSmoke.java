package dev.xgeneration.phoenixfive;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.platform.NativeImage;
import dev.xgeneration.XGeneration;
import dev.xgeneration.cyclops.Cyclops;
import dev.xgeneration.genetics.GeneSurvey;
import dev.xgeneration.genetics.Genetics;
import dev.xgeneration.genetics.XGene;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.PowerManager;
import net.threetag.palladium.power.SuperpowerUtil;

import java.io.File;
import java.util.Arrays;
import java.util.UUID;

/**
 * Live automated QA & visual screenshot verification for Phoenix Cyclops v2 (-PphoenixFiveQA):
 * Verifies every passive & skill + captures 4 screenshots of Normal form, Ricochet/Suppress,
 * 100% Dark Phoenix (DarkPhoenixCyclops.bbmodel), and Phoenix's Embrace / Wrath!
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class PhoenixFiveSmoke {
    private static final boolean ON = Boolean.getBoolean("xgeneration.phoenixFiveQA");
    private static boolean created, done;
    private static int ticks;
    private static volatile String pendingShot;
    private static volatile Runnable pendingClientAction;

    private static PhoenixForceEntity bird;
    private static Husk targetA, targetB, suppressTarget, comboTarget, embraceTarget;

    private PhoenixFiveSmoke() {}

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Client {
        @SubscribeEvent
        public static void tick(TickEvent.ClientTickEvent e) {
            if (!ON || e.phase != TickEvent.Phase.END) return;
            Minecraft mc = Minecraft.getInstance();
            if (!created && mc.screen instanceof TitleScreen) {
                created = true;
                String name = "PhoenixV2QA-" + UUID.randomUUID();
                mc.createWorldOpenFlows().createFreshLevel(
                    name,
                    new LevelSettings(name, GameType.SURVIVAL, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                    new WorldOptions(1L, false, false),
                    r -> r.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions()
                );
            }
            if (pendingClientAction != null) {
                Runnable r = pendingClientAction;
                pendingClientAction = null;
                r.run();
            }
            if (pendingShot != null && mc.player != null) {
                String f = pendingShot;
                pendingShot = null;
                String expected = System.getProperty("xgeneration.qaShaderExpected");
                if (expected != null && f.startsWith("phoenix-shader-first-person")) {
                    check("shader_pack_state_" + expected, ShaderCompat.shaderPackActive() == Boolean.parseBoolean(expected));
                }
                try (NativeImage img = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                    File out = new File(mc.gameDirectory, "screenshots/" + f);
                    out.getParentFile().mkdirs();
                    img.writeToFile(out);
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }
            if (done) mc.stop();
        }
    }

    @SubscribeEvent
    public static void server(TickEvent.ServerTickEvent e) {
        if (!ON || e.phase != TickEvent.Phase.END || done) return;
        var players = e.getServer().getPlayerList().getPlayers();
        if (players.isEmpty()) return;
        ServerPlayer p = players.get(0);
        ServerLevel lvl = p.serverLevel();
        int t = ++ticks;

        if (t == 36) {
            lvl.setDayTime(6000);
            lvl.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, e.getServer());
            p.connection.teleport(0.5, -60.0, 0.5, 0.0f, 0.0f);

            var retired = java.util.List.of("apocalypse", "magneto", "phoenix", "xavier", "quicksilver", "scarlet_witch");
            var manager = PowerManager.getInstance(lvl);
            check("retired_powers_and_gene_pool", retired.stream().map(XGeneration::id)
                .allMatch(id -> manager.getPower(id) == null && !XGene.isXGenePower(id) && !Genetics.PROFILES.contains(id))
                && java.util.List.of("cyclops", "feral", "black_bolt", "phoenix_cyclops").stream().map(XGeneration::id)
                .allMatch(id -> manager.getPower(id) != null));

            boolean blocked = true;
            for (String name : java.util.List.of("apocalypse", "magneto", "jean_grey", "xavier", "quicksilver", "scarlet_witch")) {
                var kind = net.minecraftforge.registries.ForgeRegistries.ENTITY_TYPES.getValue(XGeneration.id(name));
                var npc = kind == null ? null : kind.create(lvl);
                if (npc == null) {
                    blocked = false;
                } else {
                    npc.setPos(p.getX(), p.getY(), p.getZ() + 4);
                    if (lvl.addFreshEntity(npc)) {
                        npc.discard();
                        blocked = false;
                    }
                }
            }
            check("retired_npcs_blocked", blocked);

            var before = java.util.List.copyOf(SuperpowerUtil.getSuperpowerIds(p));
            var legacy = new java.util.ArrayList<>(before);
            legacy.add(XGeneration.id("phoenix"));
            legacy.add(XGeneration.id("quicksilver"));
            legacy.add(Cyclops.POWER_ID);
            SuperpowerUtil.setSuperpowerIds(p, legacy);
            dev.xgeneration.RetiredCharacters.migratePlayer(new net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedInEvent(p));
            var kept = SuperpowerUtil.getSuperpowerIds(p);
            var oldStorage = new net.minecraft.world.item.ItemStack(Genetics.STORAGE.get());
            oldStorage.getOrCreateTag().putString("XGeneSample", "xgeneration:phoenix");
            check("retired_old_ids_filtered_storage_preserved", kept.contains(Cyclops.POWER_ID)
                && kept.stream().noneMatch(dev.xgeneration.RetiredCharacters::power)
                && XGeneration.id("phoenix").equals(Genetics.Storage.sample(oldStorage)));
            SuperpowerUtil.setSuperpowerIds(p, before);

            var table = XGeneration.id("tailoring_table");
            var cloth = XGeneration.id("tailoring_cloth");
            var pigment = XGeneration.id("tailoring_pigment");
            var recipes = lvl.getRecipeManager();
            check("experimental_tailoring_removed",
                !net.minecraftforge.registries.ForgeRegistries.BLOCKS.containsKey(table)
                && !net.minecraftforge.registries.ForgeRegistries.MENU_TYPES.containsKey(table)
                && java.util.List.of(table, cloth, pigment).stream().allMatch(id ->
                    !net.minecraftforge.registries.ForgeRegistries.ITEMS.containsKey(id) && recipes.byKey(id).isEmpty()));
            check("previous_suit_recipes_restored", java.util.List.of("colossus/classic", "cyclops/classic_helmet",
                "nightcrawler/classic_tailoring", "wolverine/classic").stream().map(XGeneration::id)
                .allMatch(id -> recipes.byKey(id).isPresent()));

            // 1. Verify exclusive non-craftable gene + 5 power entries + cosmetic suits grant NO superpowers!
            var power = PowerManager.getInstance(lvl).getPower(PhoenixFive.POWER_ID);
            boolean exclusive = !Genetics.PROFILES.contains(PhoenixFive.POWER_ID)
                && !Genetics.INHUMAN_PROFILES.contains(PhoenixFive.POWER_ID)
                && Arrays.stream(GeneSurvey.Lineage.values()).noneMatch(l -> l.power.equals(PhoenixFive.POWER_ID))
                && XGene.isXGenePower(PhoenixFive.POWER_ID);
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(PhoenixCyclopsSuits.PHOENIX_HELMET.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(PhoenixCyclopsSuits.PHOENIX_CHESTPLATE.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new net.minecraft.world.item.ItemStack(PhoenixCyclopsSuits.PHOENIX_LEGGINGS.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(PhoenixCyclopsSuits.PHOENIX_BOOTS.get()));
            boolean suitGrantsNoPower = !Cyclops.worn(p) && !PhoenixFive.worn(p);
            check("exclusive_gene_and_cosmetic_suit_no_power", exclusive && suitGrantsNoPower && power != null && power.getAbilities().size() == 5);

            // 2. Cyclops -> Phoenix Force summon & fusion replacement
            SuperpowerUtil.addSuperpower(p, Cyclops.POWER_ID);
            boolean summoned = PhoenixFive.summonPhoenixForce(lvl, p, new Vec3(0.5, -60.0, 12.0));
            var birds = lvl.getEntitiesOfClass(PhoenixForceEntity.class, p.getBoundingBox().inflate(40.0));
            bird = birds.isEmpty() ? null : birds.get(0);
            check("phoenix_force_summon", summoned && bird != null && bird.isAlive());
        }

        if (t == 42) {
            boolean bonded = bird != null && bird.forceBondNow(p);
            check("cyclops_fusion_trigger", bonded);
        }

        if (t == 46) {
            check("cyclops_replaced_by_phoenix", !Cyclops.worn(p) && PhoenixFive.worn(p));

            // 3. Miss test: firing laser at empty sky MUST NOT increase Rage!
            p.connection.teleport(0.5, -60.0, 0.5, 0.0f, -45.0f);
            float rageBeforeMiss = PhoenixCyclopsAbility.getRage(p);
            PhoenixCyclopsAbility.triggerContinuousLaserForTest(p);
            check("miss_gives_zero_rage", Math.abs(PhoenixCyclopsAbility.getRage(p) - rageBeforeMiss) < 0.001f);

            // 4. Auto-Ricochet (15%) off block/entity + Charged Cannon (2.5s = 100%, 5.0s = 150%)!
            p.connection.teleport(24.5, -60.0, 0.5, 0.0f, 2.0f);
            lvl.setBlockAndUpdate(new BlockPos(24, -59, 8), Blocks.STONE.defaultBlockState());
            targetA = EntityType.HUSK.create(lvl);
            targetA.setPos(27.5, -60.0, 8.5);
            targetA.setNoAi(true);
            lvl.addFreshEntity(targetA);
            float hpBefore = targetA.getHealth();
            PhoenixCyclopsAbility.triggerContinuousLaserForTest(p);
            check("block_ricochet_15_percent_and_rage",
                targetA.getHealth() < hpBefore && PhoenixCyclopsAbility.getRage(p) > 0.5f);

            // Test 2.5s vs 5.0s Charged Cannon exact damage scaling!
            Husk dummy25 = EntityType.HUSK.create(lvl);
            dummy25.setPos(24.5, -60.0, 5.5);
            dummy25.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(200.0);
            dummy25.setHealth(200.0f);
            dummy25.setNoAi(true);
            lvl.addFreshEntity(dummy25);
            PhoenixCyclopsAbility.setRageForTest(p, 0f);
            PhoenixCyclopsAbility.triggerChargedCannonForTest(p, 50); // 2.5s = 100% normal!
            float dmg25 = 200.0f - dummy25.getHealth();

            Husk dummy50 = EntityType.HUSK.create(lvl);
            dummy50.setPos(24.5, -60.0, 5.5);
            dummy50.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(200.0);
            dummy50.setHealth(200.0f);
            dummy50.setNoAi(true);
            lvl.addFreshEntity(dummy50);
            PhoenixCyclopsAbility.setRageForTest(p, 0f);
            PhoenixCyclopsAbility.triggerChargedCannonForTest(p, 100); // 5.0s = 150%!
            float dmg50 = 200.0f - dummy50.getHealth();
            dummy25.discard();
            dummy50.discard();
            targetA.discard();
            check("charged_cannon_2_5s_vs_5s_plus50", dmg25 > 7.5f && dmg50 >= dmg25 * 1.45f);

            // Pose for Screenshot 1: Normal Form + exact laser_charged_fire Blockbench animation (3rd-person back shows full pose + tapered cannon beam!)
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 54) {
            PhoenixCyclopsAbility.triggerChargedCannonForTest(p, 100);
        }

        if (t == 57) {
            pendingShot = "phoenix-v2-normal-cannon.png";
        }

        if (t == 62) {
            // 5. Skill 1 + Jump: Suppressing Laser (-95% speed & cannot attack for 2s!)
            p.connection.teleport(48.5, -60.0, 0.5, 0.0f, 4.0f);
            suppressTarget = EntityType.HUSK.create(lvl);
            suppressTarget.setPos(48.5, -60.0, 7.5);
            lvl.addFreshEntity(suppressTarget);
            PhoenixCyclopsAbility.triggerSuppressForTest(p);
            boolean hasSup = suppressTarget.hasEffect(PhoenixFive.SUPPRESSED.get());
            float hpBeforeSupAtk = p.getHealth();
            suppressTarget.doHurtTarget(p); // Must be blocked by Suppressed!
            check("suppress_debuff_and_attack_lock", hasSup && Math.abs(p.getHealth() - hpBeforeSupAtk) < 0.01f);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 66) {
            pendingShot = "phoenix-v2-suppress-ricochet.png";
        }

        if (t == 72) {
            if (suppressTarget != null) suppressTarget.discard();

            // 6. Skill 2: Cosmic Fire + 1.8.9 10-Hit Combo with 5% max-HP finisher!
            comboTarget = EntityType.HUSK.create(lvl);
            comboTarget.setPos(48.5, -60.0, 3.5);
            comboTarget.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH).setBaseValue(500.0);
            comboTarget.setHealth(500.0f);
            comboTarget.setNoAi(true);
            lvl.addFreshEntity(comboTarget);
            PhoenixCyclopsAbility.triggerCosmicFireForTest(p);
            float hpHit9 = 0f, hpHit10 = 0f;
            for (int hit = 1; hit <= 10; hit++) {
                float before = comboTarget.getHealth();
                PhoenixCyclopsAbility.triggerComboHitForTest(p, comboTarget);
                float dealt = before - comboTarget.getHealth();
                if (hit == 9) hpHit9 = dealt;
                if (hit == 10) hpHit10 = dealt;
            }
            // 10th hit includes +5% of 500 = +25 bonus damage!
            check("cosmic_fire_10hit_5pct_finisher",
                PhoenixCyclopsAbility.getCosmicFireTicks(p) > 0 && hpHit10 >= hpHit9 + 20.0f);
            comboTarget.discard();

            // 7. Skill 3 Normal: Phoenix's Gentleness (drains rage -> heals & cleanses!)
            PhoenixCyclopsAbility.setRageForTest(p, 50.0f);
            p.setHealth(10.0f);
            p.addEffect(new MobEffectInstance(MobEffects.POISON, 100, 0));
            PhoenixCyclopsAbility.triggerGentlenessStepForTest(p, 20);
            check("phoenix_gentleness_heal_and_cleanse",
                p.getHealth() > 13.0f && !p.hasEffect(MobEffects.POISON) && PhoenixCyclopsAbility.getRage(p) < 35.0f);

            // 8. Skill 3 + Jump: Phoenix's Wrath (+50% Rage -> 100% DARK PHOENIX FORM! + 2x Laser range & full cannon power!)
            PhoenixCyclopsAbility.setRageForTest(p, 55.0f);
            p.setHealth(p.getMaxHealth());
            PhoenixCyclopsAbility.triggerWrathForTest(p);
            check("phoenix_wrath_triggers_dark_phoenix",
                PhoenixCyclopsAbility.isDarkPhoenix(p) && PhoenixCyclopsAbility.getWrathTicks(p) > 100 && p.getAbilities().mayfly);

            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
        }

        if (t == 76) {
            pendingShot = "phoenix-shader-first-person-burst.png";
        }
        if (t == 78) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 80) {
            pendingShot = "phoenix-v2-dark-phoenix.png";
        }

        if (t == 96) {
            // 9. Verify Dark Phoenix half-HP drain works & stops cleanly at 50% HP!
            check("dark_phoenix_half_hp_drain", p.getHealth() < p.getMaxHealth() && p.getHealth() >= p.getMaxHealth() * 0.5f - 0.1f);

            // 10. Skill 3 + Sneak: Phoenix's Embrace (forced 5s skyward lock, 0 damage, refreshes ALL skills!)
            p.connection.teleport(76.5, -60.0, 0.5, 0.0f, 0.0f);
            embraceTarget = EntityType.HUSK.create(lvl);
            embraceTarget.setPos(76.5, -60.0, 4.5);
            float embHp = embraceTarget.getHealth();
            lvl.addFreshEntity(embraceTarget);
            PhoenixCyclopsAbility.triggerEmbraceForTest(p);
            check("phoenix_embrace_unbreakable_0dmg",
                PhoenixCyclopsAbility.getEmbraceTicks(p) >= 95 && Math.abs(embraceTarget.getHealth() - embHp) < 0.01f);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        if (t == 103) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);
        }
        if (t == 108) {
            pendingShot = "phoenix-shader-first-person-embrace.png";
        }
        if (t == 112) {
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }
        if (t == 116) {
            // Verify both player and embraced target lifted high into the sky!
            check("phoenix_embrace_sky_lift", p.getY() > -56.0 && embraceTarget != null && embraceTarget.getY() > -56.0);
            pendingShot = "phoenix-v2-embrace.png";
        }

        if (t == 120) {
            // Equip Classic Cyclops cosmetic suit for final visual verification shot!
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(dev.xgeneration.cyclops.CyclopsSuits.piece(dev.xgeneration.cyclops.CyclopsSuits.Style.CLASSIC,net.minecraft.world.item.ArmorItem.Type.HELMET)));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(dev.xgeneration.cyclops.CyclopsSuits.piece(dev.xgeneration.cyclops.CyclopsSuits.Style.CLASSIC,net.minecraft.world.item.ArmorItem.Type.CHESTPLATE)));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new net.minecraft.world.item.ItemStack(dev.xgeneration.cyclops.CyclopsSuits.piece(dev.xgeneration.cyclops.CyclopsSuits.Style.CLASSIC,net.minecraft.world.item.ArmorItem.Type.LEGGINGS)));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(dev.xgeneration.cyclops.CyclopsSuits.piece(dev.xgeneration.cyclops.CyclopsSuits.Style.CLASSIC,net.minecraft.world.item.ArmorItem.Type.BOOTS)));
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }

        if (t == 124) {
            pendingShot = "cyclops-cosmetic-suit.png";
        }

        if (t == 128) {
            pendingClientAction = () -> {
                var mc = Minecraft.getInstance();
                var me = mc.player;
                if (me == null || mc.level == null) throw new IllegalStateException("No local aiming player");
                float oldYaw = me.getYRot(), oldPitch = me.getXRot();
                try {
                    me.setXRot(0f);
                    me.setYRot(0f);
                    var a = PhoenixLiveAim.localFrame(mc.level, me, 0.2f, false, false);
                    me.setYRot(90f);
                    var b = PhoenixLiveAim.localFrame(mc.level, me, 0.2f, false, false);
                    var wrath = PhoenixLiveAim.localFrame(mc.level, me, 0.2f, true, false);
                    check("laser_follows_fresh_local_yaw_between_server_ticks",
                        Math.abs(a.direction().dot(b.direction())) < .01
                            && b.direction().dot(me.getViewVector(1f)) > .999
                            && wrath.direction().dot(b.direction()) > .999);
                    check("local_laser_target_turns_with_view",
                        a.target().subtract(a.eye()).normalize().dot(a.direction()) > .995
                            && b.target().subtract(b.eye()).normalize().dot(b.direction()) > .995);
                    me.setXRot(82f);
                    var down = PhoenixLiveAim.localFrame(mc.level, me, 0.2f, true, false);
                    check("laser_visual_ray_stops_at_ground",
                        down.distance() < 30.0 && down.distance() > 0.25
                            && down.target().y < down.eye().y - 0.25);
                } finally {
                    me.setYRot(oldYaw);
                    me.setXRot(oldPitch);
                }
            };
        }
        if (t == 132) {
            // Unworn for several real ticks: reset former Rage and flight so this shot uses gold wings.
            SuperpowerUtil.removeSuperpower(p, PhoenixFive.POWER_ID);
        }
        if (t == 138) {
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(PhoenixCyclopsSuits.PHOENIX_HELMET.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(PhoenixCyclopsSuits.PHOENIX_CHESTPLATE.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(PhoenixCyclopsSuits.PHOENIX_LEGGINGS.get()));
            p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(PhoenixCyclopsSuits.PHOENIX_BOOTS.get()));
            SuperpowerUtil.addSuperpower(p, PhoenixFive.POWER_ID);
            p.connection.teleport(76.5, -60.0, 0.5, 0.0f, 0.0f);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }
        if (t == 146) {
            PhoenixCyclopsAbility.triggerWrathForTest(p);
            check("normal_gold_wing_state", PhoenixCyclopsAbility.getWrathTicks(p) > 100
                && !PhoenixCyclopsAbility.isDarkPhoenix(p));
        }
        if (t == 159) pendingClientAction = () -> Minecraft.getInstance().options.hideGui = true;
        if (t == 161) {
            pendingShot = "phoenix-golden-wildfire-day.png";
        }
        if (t == 166) {
            pendingClientAction = () -> {
                var mc = Minecraft.getInstance();
                mc.options.setCameraType(CameraType.FIRST_PERSON);
                mc.player.setYRot(0f);
                mc.player.setXRot(4f);
            };
            var eye = p.getEyePosition();
            PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.WRATH_CONTINUOUS_LASER, p.getId(),
                eye, eye.add(0, -3, 60), 2.4f, false);
        }
        if (t == 168) {
            pendingShot = "phoenix-live-aim-before-turn.png";
        }
        if (t == 169) {
            pendingClientAction = () -> Minecraft.getInstance().player.setYRot(55f);
        }
        if (t == 170) {
            pendingShot = "phoenix-live-aim-after-turn.png";
        }
        if (t == 175) {
            lvl.setDayTime(16900);
            p.connection.teleport(p.getX(), p.getY(), p.getZ(), 0f, -5f);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.THIRD_PERSON_FRONT);
        }
        if (t == 202) {
            pendingShot = "phoenix-golden-wildfire-night.png";
        }
        if (t == 210) {
            System.out.println("PHOENIX_FIVE_V2_QA_DONE");
            done = true;
        }
    }

    private static void check(String name, boolean ok) {
        System.out.println("PHOENIX_FIVE_V2_QA " + name + "=" + (ok ? "PASS" : "FAIL"));
        if (!ok) throw new IllegalStateException("Phoenix Five v2 QA failed: " + name);
    }
}
