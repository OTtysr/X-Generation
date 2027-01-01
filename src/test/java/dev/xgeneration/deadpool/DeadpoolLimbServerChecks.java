package dev.xgeneration.deadpool;

import java.lang.reflect.Method;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

/**
 * 死侍肢体破坏服务端纯逻辑回归：断肢阈值触发/不触发、左右手映射、断臂封锁、切换与退出清理。
 */
public final class DeadpoolLimbServerChecks {
    private DeadpoolLimbServerChecks() {}

    public static void main(String[] args) throws Exception {
        checkSeverThresholdAndCounterexamples();
        checkHandMappingAndArmBlocking();
        checkSwitchAndLogoutCleanup();
        checkServerEventHandlersPresent();
        System.out.println("DeadpoolLimbServerChecks PASS");
    }

    private static void checkSeverThresholdAndCounterexamples() {
        // 应触发：四肢血量到达 28% 阈值（伤害 72%）。
        assertTrue("arm.atThreshold", DeadpoolLimbDamage.isSevered(Deadpool.Limb.LEFT_ARM, DeadpoolLimbDamage.SEVERED));
        assertTrue("leg.atThreshold", DeadpoolLimbDamage.isSevered(Deadpool.Limb.RIGHT_LEG, 0.95F));
        assertTrue("server.arm.atThreshold", Deadpool.isSeveredHp(Deadpool.Limb.RIGHT_ARM, Deadpool.SEVERED_HP));
        assertEq("server.severedHp", Deadpool.SEVERED_HP, 5.6F);

        // 不触发反例：阈值略低、头/躯干、未到 28% 血量。
        assertFalse("arm.belowThreshold", DeadpoolLimbDamage.isSevered(Deadpool.Limb.LEFT_ARM, 0.719F));
        assertFalse("server.arm.aboveThresholdHp", Deadpool.isSeveredHp(Deadpool.Limb.LEFT_ARM, 5.61F));
        assertFalse("torso.neverSevered", DeadpoolLimbDamage.isSevered(Deadpool.Limb.TORSO, 1.0F));
        assertFalse("head.neverSevered", Deadpool.isSeveredHp(Deadpool.Limb.HEAD, 0.0F));
        assertTrue("isArm", DeadpoolLimbDamage.isArm(Deadpool.Limb.RIGHT_ARM));
        assertFalse("leg.isNotArm", DeadpoolLimbDamage.isArm(Deadpool.Limb.RIGHT_LEG));
        assertTrue("isLeg", DeadpoolLimbDamage.isLeg(Deadpool.Limb.LEFT_LEG));
    }

    private static void checkHandMappingAndArmBlocking() {
        assertEq("rightHanded.main", Deadpool.handFor(Deadpool.Limb.RIGHT_ARM, HumanoidArm.RIGHT), InteractionHand.MAIN_HAND);
        assertEq("rightHanded.off", Deadpool.handFor(Deadpool.Limb.LEFT_ARM, HumanoidArm.RIGHT), InteractionHand.OFF_HAND);
        assertEq("leftHanded.main", Deadpool.handFor(Deadpool.Limb.LEFT_ARM, HumanoidArm.LEFT), InteractionHand.MAIN_HAND);
        assertEq("leftHanded.off", Deadpool.handFor(Deadpool.Limb.RIGHT_ARM, HumanoidArm.LEFT), InteractionHand.OFF_HAND);
        assertEq("nonArm.hand", Deadpool.handFor(Deadpool.Limb.TORSO, HumanoidArm.RIGHT), null);
        assertEq("rightHanded.limb", Deadpool.limbForHand(true, InteractionHand.MAIN_HAND), Deadpool.Limb.RIGHT_ARM);
        assertEq("rightHanded.offLimb", Deadpool.limbForHand(true, InteractionHand.OFF_HAND), Deadpool.Limb.LEFT_ARM);
        assertEq("leftHanded.limb", Deadpool.limbForHand(false, InteractionHand.MAIN_HAND), Deadpool.Limb.LEFT_ARM);
        assertEq("leftHanded.offLimb", Deadpool.limbForHand(false, InteractionHand.OFF_HAND), Deadpool.Limb.RIGHT_ARM);

        // 应封锁：能力生效且对应手臂已断离。
        assertTrue("block.rightSevered", Deadpool.blocksArmAction(true, Deadpool.Limb.RIGHT_ARM, Deadpool.SEVERED_HP));
        assertTrue("block.leftSevered", Deadpool.blocksArmAction(true, Deadpool.Limb.LEFT_ARM, 0.0F));
        // 不封锁反例：能力已切走、血量未到阈值、非手臂。
        assertFalse("allow.powerSwitchedOff", Deadpool.blocksArmAction(false, Deadpool.Limb.RIGHT_ARM, Deadpool.SEVERED_HP));
        assertFalse("allow.armAboveThreshold", Deadpool.blocksArmAction(true, Deadpool.Limb.RIGHT_ARM, 5.61F));
        assertFalse("allow.torso", Deadpool.blocksArmAction(true, Deadpool.Limb.TORSO, 0.0F));
    }

    private static void checkSwitchAndLogoutCleanup() {
        CompoundTag data = new CompoundTag();
        data.putFloat(Deadpool.limbKey(Deadpool.Limb.LEFT_ARM), 2.0F);
        data.putFloat(Deadpool.limbKey(Deadpool.Limb.RIGHT_LEG), 0.0F);
        data.putInt(Deadpool.FAST_HEAL_LIMB_KEY, Deadpool.Limb.LEFT_ARM.ordinal());
        data.putInt(Deadpool.FAST_HEAL_TICKS_KEY, 40);
        data.putFloat(Deadpool.ENERGY_KEY, 35.0F);
        data.putInt(Deadpool.DOWNED_KEY, Deadpool.DOWNED_RECHARGING);
        data.putString("unrelated", "keep");
        assertTrue("cleanup.detectsStoredState", Deadpool.hasStoredState(data));

        // 切换离开死侍或退出登录时清理所有肢体/能量/趴地/定向快修状态，保留其他模组数据。
        assertTrue("cleanup.changed", Deadpool.clearStoredState(data));
        assertFalse("cleanup.cleared", Deadpool.hasStoredState(data));
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            assertFalse("cleanup.limbKey." + limb.key, data.contains(Deadpool.limbKey(limb)));
        }
        assertFalse("cleanup.fastHealLimb", data.contains(Deadpool.FAST_HEAL_LIMB_KEY));
        assertFalse("cleanup.fastHealTicks", data.contains(Deadpool.FAST_HEAL_TICKS_KEY));
        assertFalse("cleanup.energy", data.contains(Deadpool.ENERGY_KEY));
        assertFalse("cleanup.downed", data.contains(Deadpool.DOWNED_KEY));
        assertEq("cleanup.unrelated", data.getString("unrelated"), "keep");

        // 幂等：第二次清理不报错、不重复标记脏状态。
        assertFalse("cleanup.idempotent", Deadpool.clearStoredState(data));
    }

    private static void checkServerEventHandlersPresent() throws Exception {
        assertSubscribed("onHurt", net.minecraftforge.event.entity.living.LivingHurtEvent.class);
        assertSubscribed("onInteract", PlayerInteractEvent.class);
        assertSubscribed("onAttack", AttackEntityEvent.class);
        assertSubscribed("logout", PlayerEvent.PlayerLoggedOutEvent.class);
        assertSubscribed("respawn", PlayerEvent.PlayerRespawnEvent.class);
    }

    private static void assertSubscribed(String name, Class<?> eventType) throws Exception {
        Method method = Deadpool.class.getDeclaredMethod(name, eventType);
        if (!method.isAnnotationPresent(SubscribeEvent.class)) {
            throw new AssertionError(name + " missing @SubscribeEvent");
        }
    }

    private static void assertTrue(String name, boolean value) {
        if (!value) throw new AssertionError(name + " expected true");
    }

    private static void assertFalse(String name, boolean value) {
        if (value) throw new AssertionError(name + " expected false");
    }

    private static void assertEq(String name, float actual, float expected) {
        if (Math.abs(actual - expected) > 0.001F) {
            throw new AssertionError(name + " expected " + expected + " got " + actual);
        }
    }

    private static void assertEq(String name, Object actual, Object expected) {
        if (actual == null ? expected != null : !actual.equals(expected)) {
            throw new AssertionError(name + " expected " + expected + " got " + actual);
        }
    }
}