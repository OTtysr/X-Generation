package dev.xgeneration.deadpool;

import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.client.DeadpoolClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;

/**
 * Temporary QA for Deadpool limb hit routing + paper-doll HUD.
 * Enabled only with {@code -Dxgeneration.deadpoolQA=<output dir>}.
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class DeadpoolQa {
    private static final String OUTPUT = System.getProperty("xgeneration.deadpoolQA", "").trim();
    private static final UUID[] PLAYER = new UUID[1];
    private static int stage, stageTicks;
    private static boolean done;
    private static volatile boolean serverDone;
    private static volatile String serverReport = "";

    private DeadpoolQa() {}

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (OUTPUT.isBlank() || done || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        var player = mc.player;
        MinecraftServer server = mc.getSingleplayerServer();
        if (player == null || server == null || mc.screen != null || player.tickCount < 15) return;
        try {
            Path dir = Path.of(OUTPUT);
            Files.createDirectories(dir);
            if (stage == 0) {
                PLAYER[0] = player.getUUID();
                stage = 1;
                stageTicks = 0;
                server.execute(() -> serverSide(server, PLAYER[0]));
                return;
            }
            ++stageTicks;
            if (stage == 1) {
                if (!serverDone) {
                    if (stageTicks > 200) finish(dir, mc, "server checks timeout");
                    return;
                }
                if (!Deadpool.powered(player)) {
                    if (stageTicks > 200) finish(dir, mc, "power sync timeout");
                    return;
                }
                if (stageTicks < 25) return;
                screenshot(mc, dir.resolve("deadpool-full.png"));
                stage = 2;
                stageTicks = 0;
                server.execute(() -> setInjured(server, PLAYER[0]));
                return;
            }
            if (stage == 2) {
                if (stageTicks < 14) return;
                screenshot(mc, dir.resolve("deadpool-injured.png"));
                server.execute(() -> {
                    ServerPlayer sp = server.getPlayerList().getPlayer(PLAYER[0]);
                    if (sp == null) return;
                    sp.setInvulnerable(false);
                    for (Deadpool.Limb limb : Deadpool.Limb.values()) {
                        sp.getPersistentData().remove("xgeneration.deadpool.limb." + limb.key);
                    }
                    DeadpoolNet.sync(sp);
                });
                finish(dir, mc, "");
            }
        } catch (Exception ex) {
            LogUtils.getLogger().error("Deadpool QA failed", ex);
            done = true;
        }
    }

    private static void screenshot(Minecraft mc, Path target) throws Exception {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(target);
        }
    }

    private static void finish(Path dir, Minecraft mc, String error) throws Exception {
        StringBuilder text = new StringBuilder(serverReport);
        if (!error.isEmpty()) text.append("error=").append(error).append('\n');
        text.append("client.powered=").append(Deadpool.powered(mc.player)).append('\n');
        text.append("client.hpTorso=").append(DeadpoolClient.qaHp(Deadpool.Limb.TORSO.ordinal())).append('\n');
        text.append("client.hpRightArm=").append(DeadpoolClient.qaHp(Deadpool.Limb.RIGHT_ARM.ordinal())).append('\n');
        text.append("client.hpRightLeg=").append(DeadpoolClient.qaHp(Deadpool.Limb.RIGHT_LEG.ordinal())).append('\n');
        Files.writeString(dir.resolve("qa-result.txt"), text.toString());
        done = true;
    }

    private static void setInjured(MinecraftServer server, UUID id) {
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p == null) return;
        float[] hp = new float[Deadpool.Limb.values().length];
        hp[Deadpool.Limb.HEAD.ordinal()] = 20f;
        hp[Deadpool.Limb.TORSO.ordinal()] = 14f;
        hp[Deadpool.Limb.LEFT_ARM.ordinal()] = 9f;
        hp[Deadpool.Limb.RIGHT_ARM.ordinal()] = 3f;
        hp[Deadpool.Limb.LEFT_LEG.ordinal()] = 12f;
        hp[Deadpool.Limb.RIGHT_LEG.ordinal()] = 1f;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            p.getPersistentData().putFloat("xgeneration.deadpool.limb." + limb.key, hp[limb.ordinal()]);
        }
        DeadpoolNet.sync(p);
    }

    private static void serverSide(MinecraftServer server, UUID id) {
        StringBuilder out = new StringBuilder();
        boolean[] allOk = {true};
        try {
            ServerPlayer p = server.getPlayerList().getPlayer(id);
            if (p == null) throw new IllegalStateException("no server player");
            ServerLevel level = p.serverLevel();
            SuperpowerUtil.addSuperpower(p, Deadpool.ID);
            var data = p.getPersistentData();
            for (Deadpool.Limb limb : Deadpool.Limb.values()) {
                data.remove("xgeneration.deadpool.limb." + limb.key);
            }
            p.setYRot(0f);
            p.setYHeadRot(0f);
            p.yBodyRot = 0f;
            p.yBodyRotO = 0f;
            p.setXRot(0f);
            p.setInvulnerable(true);
            DeadpoolNet.sync(p);

            Vec3 base = p.position();
            // 本地 yaw=0 面向 +Z：右侧 = -X，左侧 = +X。
            expect(out, allOk, "point.head", Deadpool.limbAtPoint(p, base.add(0.0, 1.65, 0.0)), Deadpool.Limb.HEAD);
            expect(out, allOk, "point.torso", Deadpool.limbAtPoint(p, base.add(0.0, 1.0, 0.0)), Deadpool.Limb.TORSO);
            expect(out, allOk, "point.rightArm", Deadpool.limbAtPoint(p, base.add(-0.30, 1.0, 0.0)), Deadpool.Limb.RIGHT_ARM);
            expect(out, allOk, "point.leftArm", Deadpool.limbAtPoint(p, base.add(0.30, 1.0, 0.0)), Deadpool.Limb.LEFT_ARM);
            expect(out, allOk, "point.rightLeg", Deadpool.limbAtPoint(p, base.add(-0.10, 0.3, 0.0)), Deadpool.Limb.RIGHT_LEG);
            expect(out, allOk, "point.leftLeg", Deadpool.limbAtPoint(p, base.add(0.10, 0.3, 0.0)), Deadpool.Limb.LEFT_LEG);

            expect(out, allOk, "ray.head", Deadpool.limbFromLocalRay(new double[]{0.0, 1.65, 1.5}, new double[]{0.0, 0.0, -1.0}), Deadpool.Limb.HEAD);
            expect(out, allOk, "ray.torso", Deadpool.limbFromLocalRay(new double[]{0.0, 1.0, 1.5}, new double[]{0.0, 0.0, -1.0}), Deadpool.Limb.TORSO);
            expect(out, allOk, "ray.rightArm", Deadpool.limbFromLocalRay(new double[]{0.35, 1.0, 1.5}, new double[]{0.0, 0.0, -1.0}), Deadpool.Limb.RIGHT_ARM);
            expect(out, allOk, "ray.leftLeg", Deadpool.limbFromLocalRay(new double[]{-0.10, 0.3, 1.5}, new double[]{0.0, 0.0, -1.0}), Deadpool.Limb.LEFT_LEG);

            // 非玩家近战方向分布
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            int[] right = distribution(lx -> Deadpool.meleeFromLocal(lx, 0.0, 0.0, rng), 1.5, 400);
            boolean rightOnly = right[3] + right[5] == 400; // RIGHT_ARM + RIGHT_LEG
            out.append("melee.right.rightArm=").append(right[3]).append(" rightLeg=").append(right[5])
                .append(" rightOnly=").append(rightOnly).append('\n');
            allOk[0] &= rightOnly && right[3] > 0 && right[5] > 0;

            int[] left = distribution(lx -> Deadpool.meleeFromLocal(lx, 0.0, 0.0, rng), -1.5, 400);
            boolean leftOnly = left[2] + left[4] == 400; // LEFT_ARM + LEFT_LEG
            out.append("melee.left.leftArm=").append(left[2]).append(" leftLeg=").append(left[4])
                .append(" leftOnly=").append(leftOnly).append('\n');
            allOk[0] &= leftOnly && left[2] > 0 && left[4] > 0;

            int[] front = distribution(lx -> Deadpool.meleeFromLocal(0.0, 0.0, 1.5, rng), 0.0, 400);
            boolean frontOnly = front[0] + front[1] + front[2] + front[3] == 400;
            out.append("melee.front.torso=").append(front[1]).append(" leftArm=").append(front[2])
                .append(" rightArm=").append(front[3]).append(" frontOnly=").append(frontOnly).append('\n');
            allOk[0] &= frontOnly && front[1] > 120;

            int[] back = distribution(lx -> Deadpool.meleeFromLocal(0.0, 0.0, -1.5, rng), 0.0, 400);
            out.append("melee.back.torso=").append(back[1]).append(" head=").append(back[0])
                .append(" legs=").append(back[4] + back[5]).append(" arms=").append(back[2] + back[3]).append('\n');
            allOk[0] &= back[1] > 160 && back[0] > 0 && back[4] + back[5] > 0;

            int[] above = distribution(lx -> Deadpool.meleeFromLocal(0.0, 1.0, 0.0, rng), 0.0, 200);
            boolean aboveOnly = above[0] + above[1] == 200;
            out.append("melee.above.head=").append(above[0]).append(" torso=").append(above[1]).append(" aboveOnly=").append(aboveOnly).append('\n');
            allOk[0] &= aboveOnly && above[0] >= 140;

            int[] below = distribution(lx -> Deadpool.meleeFromLocal(0.0, -1.0, 0.0, rng), 0.0, 200);
            boolean belowOnly = below[4] + below[5] == 200;
            out.append("melee.below.legs=").append(below[4] + below[5]).append(" belowOnly=").append(belowOnly).append('\n');
            allOk[0] &= belowOnly;

            // 非玩家生物近战：僵尸在右侧 → 右臂/右腿
            Zombie zombie = EntityType.ZOMBIE.create(level);
            if (zombie != null) {
                zombie.setPos(base.x - 1.2, base.y, base.z);
                int mobRight = 0;
                for (int i = 0; i < 120; i++) {
                    Deadpool.Limb limb = Deadpool.chooseLimb(p, level.damageSources().mobAttack(zombie));
                    if (limb == Deadpool.Limb.RIGHT_ARM || limb == Deadpool.Limb.RIGHT_LEG) mobRight++;
                }
                out.append("choose.mobRight.rightLimbs=").append(mobRight).append("/120\n");
                allOk[0] &= mobRight == 120;
            }

            // 远程箭矢：落点精确肢体
            Arrow armArrow = new Arrow(level, base.x - 0.30, base.y + 1.0 - 0.25, base.z);
            Arrow headArrow = new Arrow(level, base.x, base.y + 1.65 - 0.25, base.z);
            Arrow legArrow = new Arrow(level, base.x + 0.08, base.y + 0.3 - 0.25, base.z);
            expect(out, allOk, "choose.arrow.rightArm", Deadpool.chooseLimb(p, level.damageSources().arrow(armArrow, null)), Deadpool.Limb.RIGHT_ARM);
            expect(out, allOk, "choose.arrow.head", Deadpool.chooseLimb(p, level.damageSources().arrow(headArrow, null)), Deadpool.Limb.HEAD);
            expect(out, allOk, "choose.arrow.leftLeg", Deadpool.chooseLimb(p, level.damageSources().arrow(legArrow, null)), Deadpool.Limb.LEFT_LEG);

            // 玩家近战：准星指向哪条肢体就打哪条
            FakePlayer fake = FakePlayerFactory.getMinecraft(level);
            Vec3 eye = new Vec3(base.x, base.y + 1.62, base.z + 2.5);
            aim(fake, eye, new Vec3(base.x - 0.35, base.y + 1.05, base.z));
            expect(out, allOk, "choose.playerAim.rightArm", Deadpool.chooseLimb(p, level.damageSources().playerAttack(fake)), Deadpool.Limb.RIGHT_ARM);
            aim(fake, eye, new Vec3(base.x, base.y + 1.65, base.z));
            expect(out, allOk, "choose.playerAim.head", Deadpool.chooseLimb(p, level.damageSources().playerAttack(fake)), Deadpool.Limb.HEAD);
            aim(fake, eye, new Vec3(base.x, base.y + 1.0, base.z));
            expect(out, allOk, "choose.playerAim.torso", Deadpool.chooseLimb(p, level.damageSources().playerAttack(fake)), Deadpool.Limb.TORSO);
            aim(fake, eye, new Vec3(base.x + 0.10, base.y + 0.35, base.z));
            expect(out, allOk, "choose.playerAim.leftLeg", Deadpool.chooseLimb(p, level.damageSources().playerAttack(fake)), Deadpool.Limb.LEFT_LEG);

            out.append("all.ok=").append(allOk[0]).append('\n');
        } catch (Throwable t) {
            out.append("serverError=").append(t).append('\n');
            LogUtils.getLogger().error("Deadpool QA server side failed", t);
        }
        serverReport = out.toString();
        serverDone = true;
    }

    @FunctionalInterface
    private interface Sampler {
        Deadpool.Limb sample(double value);
    }

    private static int[] distribution(Sampler sampler, double value, int trials) {
        int[] counts = new int[Deadpool.Limb.values().length];
        for (int i = 0; i < trials; i++) counts[sampler.sample(value).ordinal()]++;
        return counts;
    }

    private static void aim(FakePlayer fake, Vec3 eye, Vec3 target) {
        double dx = target.x - eye.x;
        double dy = target.y - eye.y;
        double dz = target.z - eye.z;
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horizontal));
        fake.setPos(eye.x, eye.y - fake.getEyeHeight(), eye.z);
        fake.setYRot(yaw);
        fake.setYHeadRot(yaw);
        fake.setXRot(pitch);
    }

    private static void expect(StringBuilder out, boolean[] allOk, String key, Object actual, Object expected) {
        boolean ok = String.valueOf(actual).equals(String.valueOf(expected));
        allOk[0] &= ok;
        out.append(key).append('=').append(actual).append(ok ? " ok" : " EXPECTED " + expected).append('\n');
    }
}