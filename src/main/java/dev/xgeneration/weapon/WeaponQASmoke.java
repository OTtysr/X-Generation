package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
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
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Opt-in integrated-client QA for gatling + frag grenade (-Dxgeneration.weaponSmokeQA=true, Gradle -PweaponSmokeQA). Independent from WeaponQa so both harnesses never start two worlds in one run. Excluded from release JAR. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class WeaponQASmoke {
    private static final boolean ENABLED = Boolean.getBoolean("xgeneration.weaponSmokeQA");
    private static String world;
    private static int ticks;
    private static volatile String pendingShot;
    private static volatile Runnable pendingClientAction;
    private static volatile boolean done;

    private static final List<String> FAILS = new ArrayList<>();
    private static final List<String> NOTES = new ArrayList<>();
    private static boolean holdWindow;
    private static int fireStartTick;
    private static int lastAmmo = -1;
    private static int plateauRun;
    private static int longestOverheatPause;
    private static int shotsSeen;
    private static Zombie target;
    private static int ammoBeforeReload;
    private static double baseSpeed;
    private static Zombie nearZombie;
    private static Zombie farZombie;
    private static Zombie outsideZombie;
    private static double nearStartX;
    private static double nearStartZ;
    private static double playerHealthAtExplosion;
    private static boolean throwResolved;
    private static UUID thrownId;
    private static double thrownStartZ;
    private static boolean sawBounce;
    private static boolean sawFall;
    private static double thrownMaxZ;
    private static volatile boolean clientNamesChecked;
    private static volatile boolean clientNamesOk;

    private WeaponQASmoke() {
    }

    private static void check(String name, boolean condition) {
        String line = (condition ? "PASS " : "FAIL ") + name;
        System.out.println("[WEAPON-QA] " + line);
        if (!condition) FAILS.add(name);
    }

    private static void note(String text) {
        System.out.println("[WEAPON-QA] NOTE " + text);
        NOTES.add(text);
    }

    @SubscribeEvent
    public static void client(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (world == null && mc.screen instanceof AccessibilityOnboardingScreen) {
            mc.setScreen(new TitleScreen());
        }
        if (world == null && mc.screen instanceof TitleScreen) {
            world = "WeaponQA-" + UUID.randomUUID();
            mc.options.pauseOnLostFocus = false;
            mc.options.hideGui = false;
            mc.options.tutorialStep = net.minecraft.client.tutorial.TutorialSteps.NONE;
            mc.createWorldOpenFlows().createFreshLevel(
                world,
                new LevelSettings(world, GameType.SURVIVAL, false, Difficulty.NORMAL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                new WorldOptions(9001, false, false),
                r -> r.registryOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).createWorldDimensions()
            );
        }
        if (mc.player != null && mc.screen == null && !mc.isWindowActive()) {
            mc.setWindowActive(true);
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
            level.getGameRules().getRule(GameRules.RULE_DAYLIGHT).set(false, event.getServer());
            level.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, event.getServer());
            p.connection.teleport(0.5, -60.0, 0.5, 0.0F, 4.0F);
            p.getInventory().clearContent();
            p.getInventory().items.set(0, new ItemStack(Gatling.ITEM.get()));
            p.getInventory().items.set(1, new ItemStack(Grenade.ITEM.get(), 2));
            p.getInventory().selected = 0;
            p.setHealth(20.0F);
            pendingClientAction = () -> Minecraft.getInstance().options.setCameraType(CameraType.FIRST_PERSON);

            check("items_registered", Gatling.ITEM.get() != null && Grenade.ITEM.get() != null && Grenade.ENTITY.get() != null);
            boolean rebuilt = CreativeModeTabs.tryRebuildTabContents(net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS, true, level.registryAccess());
            boolean gatlingTab = false;
            boolean grenadeTab = false;
            boolean gatlingSearch = false;
            boolean grenadeSearch = false;
            for (CreativeModeTab tab : CreativeModeTabs.allTabs()) {
                boolean inTabG = tab.getDisplayItems().stream().anyMatch(s -> s.is(Gatling.ITEM.get()));
                boolean inTabN = tab.getDisplayItems().stream().anyMatch(s -> s.is(Grenade.ITEM.get()));
                if (inTabG) gatlingTab = true;
                if (inTabN) grenadeTab = true;
                if (tab == CreativeModeTabs.searchTab()) {
                    gatlingSearch = inTabG;
                    grenadeSearch = inTabN;
                }
            }
            check("creative_tab_gatling", gatlingTab);
            check("creative_tab_grenade", grenadeTab);
            note("rebuilt=" + rebuilt + " search_tab_gatling=" + gatlingSearch + " search_tab_grenade=" + grenadeSearch
                + " tabs=" + CreativeModeTabs.allTabs().size());
        }

        if (t == 39) {
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                String g = new ItemStack(Gatling.ITEM.get()).getHoverName().getString();
                String n = new ItemStack(Grenade.ITEM.get()).getHoverName().getString();
                System.out.println("[WEAPON-QA] NOTE client_names=" + g + " / " + n);
                clientNamesOk = (g.contains("加特林") || g.toLowerCase().contains("gatling"))
                    && (n.contains("手雷") || n.toLowerCase().contains("grenade"));
                clientNamesChecked = true;
            };
        }

        if (t == 42) {
            target = spawnZombie(level, 0.5, -60.0, 9.5);
            p.connection.teleport(0.5, -60.0, 0.5, 0.0F, 4.0F);
        }

        if (t == 50) {
            pendingShot = "weaponqa-gatling-hip.png";
        }

        if (t == 54) {
            fireStartTick = t;
            lastAmmo = -1;
            plateauRun = 0;
            longestOverheatPause = 0;
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                mc.options.keyAttack.setDown(true);
                mc.options.keyUse.setDown(false);
            };
        }
        if (t >= 54 && t <= 222) {
            holdWindow = true;
            ItemStack stack = p.getMainHandItem();
            int ammo = Gatling.ammo(stack);
            if (t == fireStartTick + 6) {
                check("gatling_spinup_delay", ammo == GatlingFeel.MAGAZINE_SIZE);
                note("ammo after 6 ticks of hold=" + ammo);
            }
            if (t == fireStartTick + 30) {
                check("gatling_firing_started", ammo < GatlingFeel.MAGAZINE_SIZE);
                note("ammo after 30 ticks of hold=" + ammo);
                check("gatling_target_hit", target != null && target.getHealth() < 20.0F);
            }
            if (ammo < lastAmmo) shotsSeen += lastAmmo - ammo;
            if (lastAmmo >= 0 && ammo == lastAmmo && ammo > 0) {
                plateauRun++;
                longestOverheatPause = Math.max(longestOverheatPause, plateauRun);
            } else {
                plateauRun = 0;
            }
            lastAmmo = ammo;
            if (t == 96) pendingShot = "weaponqa-gatling-fire.png";
        }
        if (t == 110) {
            check("gatling_killed_target", target != null && (!target.isAlive() || target.isDeadOrDying()));
        }
        if (t == 223) {
            holdWindow = false;
            pendingClientAction = () -> Minecraft.getInstance().options.keyAttack.setDown(false);
            int ammoLeft = Gatling.ammo(p.getMainHandItem());
            boolean firedEnough = ammoLeft < 80 && ammoLeft > 0;
            check("gatling_overheat_stops_with_ammo_left", longestOverheatPause >= 40 && firedEnough);
            note("shotsSeen=" + shotsSeen + " longestOverheatPause=" + longestOverheatPause
                + " ammo=" + ammoLeft);
        }

        if (t == 232) {
            baseSpeed = p.getAttribute(Attributes.MOVEMENT_SPEED) == null
                ? 0.1 : p.getAttribute(Attributes.MOVEMENT_SPEED).getValue();
        }
        if (t == 236) {
            pendingClientAction = () -> Minecraft.getInstance().options.keyUse.setDown(true);
        }
        if (t == 240) {
            double adsSpeed = p.getAttribute(Attributes.MOVEMENT_SPEED) == null
                ? 0.1 : p.getAttribute(Attributes.MOVEMENT_SPEED).getValue();
            check("gatling_ads_slows_movement", adsSpeed < baseSpeed * 0.8);
            note("speed base=" + baseSpeed + " ads=" + adsSpeed);
        }
        if (t == 246) {
            pendingShot = "weaponqa-gatling-ads.png";
        }
        if (t == 250) {
            pendingClientAction = () -> Minecraft.getInstance().options.keyUse.setDown(false);
        }
        if (t == 256) {
            double offSpeed = p.getAttribute(Attributes.MOVEMENT_SPEED) == null
                ? 0.1 : p.getAttribute(Attributes.MOVEMENT_SPEED).getValue();
            check("gatling_ads_speed_restored", Math.abs(offSpeed - baseSpeed) < 1e-4);
        }
        if (t == 260) {
            ammoBeforeReload = Gatling.ammo(p.getMainHandItem());
            Gatling.handleReload(p);
            check("gatling_reload_keeps_ammo_until_end", Gatling.ammo(p.getMainHandItem()) == ammoBeforeReload);
        }
        if (t == 310) {
            check("gatling_reload_refills", ammoBeforeReload < GatlingFeel.MAGAZINE_SIZE
                && Gatling.ammo(p.getMainHandItem()) == GatlingFeel.MAGAZINE_SIZE);
            note("ammoBeforeReload=" + ammoBeforeReload);

            // 手雷爆炸：距离衰减、自伤倍率、击退与范围外免疫
            p.getInventory().selected = 1;
            p.connection.teleport(20.5, -60.0, -2.0, 0.0F, 0.0F);
            p.setHealth(20.0F);
            nearZombie = spawnZombie(level, 20.5, -60.0, 3.0);
            outsideZombie = spawnZombie(level, 24.5, -60.0, 0.5);
            farZombie = spawnZombie(level, 20.5, -60.0, 12.5);
            nearStartX = nearZombie == null ? 0 : nearZombie.getX();
            nearStartZ = nearZombie == null ? 0 : nearZombie.getZ();
            GrenadeEntity entity = new GrenadeEntity(Grenade.ENTITY.get(), level);
            entity.setOwner(p);
            entity.setPos(20.5, -59.8, 0.5);
            level.addFreshEntity(entity);
            check("grenade_entity_spawned", entity.isAlive());
        }
        if (t == 376) {
            float lossSelf = 20.0F - p.getHealth();
            check("grenade_self_damage_reduced", lossSelf > 0.5F && lossSelf < 6.0F && p.isAlive());
            float nearLoss = nearZombie == null ? 0 : 20.0F - nearZombie.getHealth();
            float edgeLoss = outsideZombie == null ? 0 : 20.0F - outsideZombie.getHealth();
            float farLoss = farZombie == null ? 0 : 20.0F - farZombie.getHealth();
            check("grenade_damage_near", nearLoss > 4.0F && nearLoss < 13.0F);
            check("grenade_damage_falloff", edgeLoss > 0.5F && edgeLoss < nearLoss);
            check("grenade_outside_radius_safe", farLoss == 0.0F);
            double moved = nearZombie == null ? 0
                : Math.hypot(nearZombie.getX() - nearStartX, nearZombie.getZ() - nearStartZ);
            check("grenade_knockback_moves_target", moved > 0.15);
            note("lossSelf=" + lossSelf + " near=" + nearLoss + " edge=" + edgeLoss + " far=" + farLoss + " moved=" + moved);
            if (nearZombie != null) nearZombie.discard();
            if (outsideZombie != null) outsideZombie.discard();
            if (farZombie != null) farZombie.discard();
        }

        if (t == 380) {
            // 手雷手持与投掷动画截图（客户端切换快捷栏槽同步）
            p.connection.teleport(40.5, -60.0, 0.5, 0.0F, 0.0F);
            p.getInventory().selected = 1;
            pendingClientAction = () -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null) mc.player.getInventory().selected = 1;
            };
        }
        if (t == 386) {
            pendingShot = "weaponqa-grenade-idle.png";
        }
        if (t == 390) {
            pendingClientAction = dev.xgeneration.weapon.client.GrenadeClient::onThrow;
        }
        if (t == 394) {
            pendingShot = "weaponqa-grenade-throw.png";
        }
        if (t == 400) {
            ItemStack stack = p.getInventory().items.get(1);
            int before = stack.getCount();
            InteractionResultHolder<ItemStack> result = stack.use(level, p, InteractionHand.MAIN_HAND);
            throwResolved = result.getResult().consumesAction();
            check("grenade_use_consumes_one", before == 2 && stack.getCount() == 1);
            check("grenade_use_result", throwResolved);
            check("grenade_cooldown_applied", p.getCooldowns().isOnCooldown(Grenade.ITEM.get()));
            GrenadeEntity thrown = null;
            for (GrenadeEntity candidate : level.getEntitiesOfClass(GrenadeEntity.class,
                p.getBoundingBox().inflate(4.0))) {
                thrown = candidate;
                break;
            }
            check("grenade_throw_spawns_entity", thrown != null);
            if (thrown != null) {
                thrownId = thrown.getUUID();
                thrownStartZ = p.getZ();
                thrownMaxZ = thrown.getZ();
                double speed = thrown.getDeltaMovement().length();
                check("grenade_throw_velocity", speed > 1.0 && thrown.getDeltaMovement().z > 0.9);
                note("throwSpeed=" + speed);
            }
        }
        if (thrownId != null && t > 400 && t < 482) {
            GrenadeEntity thrown = null;
            for (GrenadeEntity candidate : level.getEntitiesOfClass(GrenadeEntity.class, p.getBoundingBox().inflate(80.0))) {
                if (candidate.getUUID().equals(thrownId)) {
                    thrown = candidate;
                    break;
                }
            }
            if (thrown != null) {
                thrownMaxZ = Math.max(thrownMaxZ, thrown.getZ());
                double vy = thrown.getDeltaMovement().y;
                if (vy < -0.01) sawFall = true;
                if (sawFall && vy > 0.01) sawBounce = true;
            }
        }
        if (t == 420) {
            check("grenade_travels_forward", thrownMaxZ - thrownStartZ > 4.0);
            check("grenade_bounces_after_fall", sawFall && sawBounce);
            note("thrownDz=" + (thrownMaxZ - thrownStartZ) + " sawFall=" + sawFall + " sawBounce=" + sawBounce);
        }
        if (t == 470) {
            boolean removed = true;
            for (GrenadeEntity candidate : level.getEntitiesOfClass(GrenadeEntity.class, p.getBoundingBox().inflate(120.0))) {
                if (candidate.getUUID().equals(thrownId)) {
                    removed = false;
                    break;
                }
            }
            check("grenade_fuse_explodes_and_removes", removed);
            check("client_localized_names", clientNamesChecked && clientNamesOk);
            for (String note : NOTES) System.out.println("[WEAPON-QA] FINAL NOTE " + note);
            if (FAILS.isEmpty()) {
                System.out.println("WEAPON_QA PASS");
            } else {
                System.out.println("WEAPON_QA FAIL count=" + FAILS.size() + " " + FAILS);
            }
            done = true;
        }
    }

    private static String healthPos(Zombie zombie) {
        if (zombie == null) return "null";
        return String.format(java.util.Locale.ROOT, "hp=%.2f pos=(%.2f,%.2f,%.2f) vel=(%.2f,%.2f,%.2f)",
            zombie.getHealth(), zombie.getX(), zombie.getY(), zombie.getZ(),
            zombie.getDeltaMovement().x, zombie.getDeltaMovement().y, zombie.getDeltaMovement().z);
    }

    private static Zombie spawnZombie(ServerLevel level, double x, double y, double z) {
        Zombie zombie = EntityType.ZOMBIE.create(level);
        if (zombie == null) return null;
        zombie.moveTo(x, y, z, 180.0F, 0.0F);
        zombie.setPersistenceRequired();
        zombie.setHealth(20.0F);
        zombie.addEffect(new net.minecraft.world.effect.MobEffectInstance(
            net.minecraft.world.effect.MobEffects.FIRE_RESISTANCE, 1200, 0, false, false));
        zombie.addEffect(new net.minecraft.world.effect.MobEffectInstance(
            net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 1200, 250, false, false));
        level.addFreshEntity(zombie);
        return zombie;
    }
}
