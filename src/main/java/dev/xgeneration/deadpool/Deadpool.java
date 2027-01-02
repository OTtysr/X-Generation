package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.SuperpowerUtil;
import org.joml.Vector3f;

/**
 * 死侍（Deadpool）模块入口与肢体系统。
 * 伤害按命中部位落到独立肢体生命值，肢体每 3 秒缓慢自愈 1 点，
 * 并支持通过一技能指定单一部位进入快速恢复状态。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class Deadpool {
    /** 死侍能力注册 ID。 */
    public static final ResourceLocation ID = new ResourceLocation(XGeneration.ID, "deadpool");
    /** 一技能「定向快速自愈」在 Palladium 能力表中的键名。 */
    public static final String FAST_HEAL_ABILITY = "limb_fast_heal";
    /** 三技能「战术八向翻滚」在 Palladium 能力表中的键名。 */
    public static final String COMBAT_ROLL_ABILITY = "combat_roll";
    /** 单个肢体的最大独立生命值。 */
    public static final float MAX_LIMB_HP = 20.0F;
    /** 常规被动缓慢自愈的间隔（刻）。 */
    public static final int REGEN_INTERVAL = 60;
    /** 金刚狼与剑齿虎常规被动肉体自愈的间隔（刻）：每 1 秒恢复 1 点，比死侍（60 刻）快 3 倍。 */
    public static final int FERAL_REGEN_INTERVAL = 20;
    /** 金刚狼按住自愈技能时每刻回复的本体与各肢体生命值（10.0 HP/秒）。 */
    public static final float FERAL_HEAL_PER_TICK = 0.50F;
    /** 死侍自愈能量上限。 */
    public static final float MAX_ENERGY = 100.0F;
    /** 启动一技能定向快修所需的最低能量。 */
    public static final float MIN_FAST_HEAL_ENERGY = 4.0F;
    /** 一技能定向快修期间每刻消耗的能量（15/秒，满能量约可持续 6.6 秒并快速修复 ~33 点肢体血量）。 */
    public static final float FAST_HEAL_ENERGY_DRAIN = 0.75F;
    /** 未启用快修时每刻自然回复的能量（5/秒，20 秒由空回满）。 */
    public static final float ENERGY_REGEN_PER_TICK = 0.25F;
    /** 金刚狼未启用自愈时每刻自然回复的能量（7/秒，约 14.3 秒由空回满）。 */
    public static final float FERAL_ENERGY_REGEN_PER_TICK = 0.35F;
    /** 濒死趴地自愈状态：正常 / 急速耗能回血 / 能量归零等待回满。 */
    public static final int DOWNED_NONE = 0;
    public static final int DOWNED_HEALING = 1;
    public static final int DOWNED_RECHARGING = 2;
    /** 趴地复苏期间急速消耗能量的速度（每刻 2.0 = 40/秒，满能量约 2.5 秒耗完）。 */
    public static final float DOWNED_ENERGY_DRAIN = 2.0F;
    /** 趴地复苏时每消耗 1 点能量回复的本体血量（满 100 能量恰回 19 点：1→20 满血；能量不足则需等待回满再补一次）。 */
    public static final float DOWNED_HP_PER_ENERGY = 0.19F;
    /** 趴地等待能量回满时的充能速度（每刻 1.0 = 20/秒，5 秒由空回满再开启下一轮急速回血）。 */
    public static final float DOWNED_ENERGY_REGEN = 1.0F;
    /** 四肢生命值降到该值及以下时真实断离：与客户端 {@link DeadpoolLimbDamage#SEVERED} 阈值一致。 */
    public static final float SEVERED_HP = DeadpoolLimbDamage.severedHp(MAX_LIMB_HP);
    private static final DustParticleOptions BLOOD_BRIGHT = new DustParticleOptions(new Vector3f(0.66F, 0.03F, 0.03F), 1.15F);
    private static final DustParticleOptions BLOOD_DARK = new DustParticleOptions(new Vector3f(0.30F, 0.008F, 0.012F), 1.35F);
    private static final DustParticleOptions REVIVE_MIST = new DustParticleOptions(new Vector3f(0.96F, 0.34F, 0.42F), 0.95F);
    static final String KEY_PREFIX = "xgeneration.deadpool.limb.";
    static final String FAST_HEAL_LIMB_KEY = "xgeneration.deadpool.fast_heal_limb";
    static final String FAST_HEAL_TICKS_KEY = "xgeneration.deadpool.fast_heal_ticks";
    static final String ENERGY_KEY = "xgeneration.deadpool.energy";
    static final String DOWNED_KEY = "xgeneration.deadpool.downed";
    public static final String SERUM_FACTORS_KEY = "xgeneration.deadpool.serum_factors";
    private static final String SURGERY_ACTIVE_UNTIL_KEY = "xgeneration.deadpool.surgery_until";
    private static final java.util.UUID SERUM_DAMAGE_UUID = java.util.UUID.fromString("8d21a8e2-45be-49f8-8c7b-4f8d22e91f01");
    private static final java.util.UUID SERUM_HEALTH_UUID = java.util.UUID.fromString("8d21a8e2-45be-49f8-8c7b-4f8d22e91f02");
    private static final java.util.UUID SERUM_SPEED_UUID = java.util.UUID.fromString("8d21a8e2-45be-49f8-8c7b-4f8d22e91f03");
    private static final java.util.UUID SERUM_ATK_SPEED_UUID = java.util.UUID.fromString("8d21a8e2-45be-49f8-8c7b-4f8d22e91f04");

    /**
     * 死侍六肢体枚举，用于服务端独立生命值存储、命中判定、快速恢复目标以及客户端纸娃娃渲染与选区。
     * <ul>
     *   <li>{@link #HEAD}：头部，对应模型顶部区域。</li>
     *   <li>{@link #TORSO}：躯干，对应模型中段核心区域。</li>
     *   <li>{@link #LEFT_ARM}：左臂，对应玩家自身左侧手臂（正面纸娃娃画面右侧）。</li>
     *   <li>{@link #RIGHT_ARM}：右臂，对应玩家自身右侧手臂（正面纸娃娃画面左侧）。</li>
     *   <li>{@link #LEFT_LEG}：左腿，对应玩家自身左侧腿部（正面纸娃娃画面右侧）。</li>
     *   <li>{@link #RIGHT_LEG}：右腿，对应玩家自身右侧腿部（正面纸娃娃画面左侧）。</li>
     * </ul>
     * 枚举顺序同时作为网络同步数组与包围盒表的索引顺序，请勿随意重排。
     */
    public enum Limb {
        HEAD("head"), TORSO("torso"), LEFT_ARM("left_arm"),
        RIGHT_ARM("right_arm"), LEFT_LEG("left_leg"), RIGHT_LEG("right_leg");

        /** 肢体持久化与翻译键后缀。 */
        public final String key;

        Limb(String key) {
            this.key = key;
        }

        /** 返回该肢体的最大生命值上限。 */
        public float max() {
            return MAX_LIMB_HP;
        }

        /** 返回该肢体名称对应的本地化翻译键。 */
        public String translationKey() {
            return "hud.xgeneration.deadpool.limb." + key;
        }
    }

    private Deadpool() {}

    public static void init(IEventBus modBus) {
        DeadpoolNet.register();
        DeadpoolRackNet.register();
        DeadpoolIllness.register(modBus);
        dev.xgeneration.deadpool.engine.DeadpoolEngine.init();
    }

    public static boolean powered(Player player) {
        return player != null && SuperpowerUtil.getSuperpowerIds(player).contains(ID);
    }

    public static boolean usesLimbRecovery(Player player) {
        if (player == null) return false;
        var powers = SuperpowerUtil.getSuperpowerIds(player);
        return powers.contains(ID) || powers.contains(dev.xgeneration.feral.FeralImplants.POWER);
    }

    private static boolean hasFang(Player player) {
        return SuperpowerUtil.getSuperpowerIds(player).contains(dev.xgeneration.feral.FangCombat.POWER);
    }

    public static boolean usesLimbDamage(Player player) {
        return player != null && (usesLimbRecovery(player) || hasFang(player));
    }

    public static boolean spendEnergy(ServerPlayer player, float cost) {
        if (!player.isAlive() || isDowned(player) || !usesLimbRecovery(player) || cost <= 0) return false;
        float available = energy(player);
        if (available + 0.0001F < cost) return false;
        storeEnergy(player, available - cost);
        DeadpoolNet.sync(player);
        return true;
    }

    public static float current(ServerPlayer player, Limb limb) {
        var data = player.getPersistentData();
        String key = KEY_PREFIX + limb.key;
        return data.contains(key) ? Mth.clamp(data.getFloat(key), 0f, limb.max()) : limb.max();
    }

    private static void store(ServerPlayer player, Limb limb, float hp) {
        player.getPersistentData().putFloat(KEY_PREFIX + limb.key, Mth.clamp(hp, 0f, limb.max()));
    }

    private static void reset(ServerPlayer player) {
        clearStoredState(player.getPersistentData());
    }

    static String limbKey(Limb limb) {
        return KEY_PREFIX + limb.key;
    }

    /** 读取玩家当前服务端自愈能量（0~{@link #MAX_ENERGY}，缺省满能量）。 */
    public static float energy(ServerPlayer player) {
        var data = player.getPersistentData();
        return data.contains(ENERGY_KEY) ? Mth.clamp(data.getFloat(ENERGY_KEY), 0.0F, MAX_ENERGY) : MAX_ENERGY;
    }

    private static void storeEnergy(ServerPlayer player, float value) {
        player.getPersistentData().putFloat(ENERGY_KEY, Mth.clamp(value, 0.0F, MAX_ENERGY));
    }

    /** 读取玩家当前趴地复苏阶段（{@link #DOWNED_NONE} / {@link #DOWNED_HEALING} / {@link #DOWNED_RECHARGING}）。 */
    public static int downedState(ServerPlayer player) {
        if (player == null) return DOWNED_NONE;
        int state = player.getPersistentData().getInt(DOWNED_KEY);
        return (state == DOWNED_HEALING || state == DOWNED_RECHARGING) ? state : DOWNED_NONE;
    }

    public static boolean isDowned(ServerPlayer player) {
        return downedState(player) != DOWNED_NONE;
    }

    private static void setDownedState(ServerPlayer player, int state) {
        if (state == DOWNED_NONE) {
            player.getPersistentData().remove(DOWNED_KEY);
            if (player.getForcedPose() == Pose.SWIMMING) {
                player.setForcedPose(null);
            }
        } else {
            player.getPersistentData().putInt(DOWNED_KEY, state);
            player.setForcedPose(Pose.SWIMMING);
        }
    }

    /** 玩家持久化数据里是否残留任意死侍肢体、能量、趴地复苏或定向快修状态。 */
    public static boolean hasStoredState(CompoundTag data) {
        if (data == null) return false;
        if (data.contains(FAST_HEAL_LIMB_KEY) || data.contains(FAST_HEAL_TICKS_KEY)
            || data.contains(ENERGY_KEY) || data.contains(DOWNED_KEY)) return true;
        for (Limb limb : Limb.values()) {
            if (data.contains(limbKey(limb))) return true;
        }
        return false;
    }

    /** 清理全部死侍肢体、能量、趴地复苏与定向快修状态；返回是否实际移除了内容。 */
    public static boolean clearStoredState(CompoundTag data) {
        if (data == null) return false;
        boolean changed = hasStoredState(data);
        for (Limb limb : Limb.values()) data.remove(limbKey(limb));
        data.remove(FAST_HEAL_LIMB_KEY);
        data.remove(FAST_HEAL_TICKS_KEY);
        data.remove(ENERGY_KEY);
        data.remove(DOWNED_KEY);
        return changed;
    }

    /**
     * 读取玩家当前正在快速恢复的肢体索引；未处于快速恢复状态时返回 {@code -1}。
     *
     * @param player 服务端玩家
     * @return 肢体枚举序号，或 {@code -1}
     */
    public static int fastHealLimbOrdinal(ServerPlayer player) {
        var data = player.getPersistentData();
        if (!data.contains(FAST_HEAL_LIMB_KEY) || data.getInt(FAST_HEAL_TICKS_KEY) <= 0) return -1;
        int ordinal = data.getInt(FAST_HEAL_LIMB_KEY);
        return ordinal >= 0 && ordinal < Limb.values().length ? ordinal : -1;
    }

    /**
     * 为玩家指定一个受伤肢体启动快速恢复状态，并立即同步客户端 HUD。
     * 若该肢体已满血，则清除当前快速恢复目标。
     *
     * @param player 服务端玩家
     * @param limb   目标肢体
     * @return 成功进入或切换至快速恢复状态时返回 {@code true}
     */
    public static boolean startFastHeal(ServerPlayer player, Limb limb) {
        if (player == null || limb == null || !player.isAlive() || player.isSpectator()
            || !canLoseLimbs(player) || isDowned(player)) {
            return false;
        }
        if (current(player, limb) >= limb.max()) {
            if (fastHealLimbOrdinal(player) != -1) {
                clearFastHeal(player);
                DeadpoolNet.sync(player);
            }
            return false;
        }
        // 能量不足时无法开启定向快修。
        if (energy(player) < MIN_FAST_HEAL_ENERGY) {
            if (fastHealLimbOrdinal(player) != -1) {
                clearFastHeal(player);
                DeadpoolNet.sync(player);
            }
            return false;
        }
        var data = player.getPersistentData();
        data.putInt(FAST_HEAL_LIMB_KEY, limb.ordinal());
        // 最长维持 120 刻（6 秒），期间每 4 刻恢复 1 点生命并持续消耗能量，满血或能量耗尽时提前结束。
        data.putInt(FAST_HEAL_TICKS_KEY, 120);
        DeadpoolNet.sync(player);
        dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerFastHealAction(player);
        return true;
    }

    private static void clearFastHeal(ServerPlayer player) {
        var data = player.getPersistentData();
        data.remove(FAST_HEAL_LIMB_KEY);
        data.remove(FAST_HEAL_TICKS_KEY);
    }

    /** 带能量消耗的单刻快修推进结果。 */
    static record EnergyHealStep(float hp, float energy, int remainingTicks, boolean active, boolean changed) {}

    /**
     * 按单刻推进指定肢体的快速恢复并扣除自愈能量：每刻扣 {@link #FAST_HEAL_ENERGY_DRAIN}，
     * 每 4 刻回复 1.0F 生命，满血、超时或能量归零时立即结束。
     */
    static EnergyHealStep stepFastHealWithEnergy(float currentHp, float maxHp, int remainingTicks, float currentEnergy) {
        float clampedEnergy = Mth.clamp(currentEnergy, 0.0F, MAX_ENERGY);
        if (remainingTicks <= 0 || currentHp >= maxHp || clampedEnergy <= 0.001F) {
            boolean wasActive = remainingTicks > 0;
            return new EnergyHealStep(Mth.clamp(currentHp, 0.0F, maxHp), clampedEnergy, 0, false, wasActive);
        }
        float nextEnergy = Math.max(0.0F, clampedEnergy - FAST_HEAL_ENERGY_DRAIN);
        FastHealStep heal = stepFastHeal(currentHp, maxHp, remainingTicks);
        boolean exhausted = nextEnergy <= 0.001F;
        boolean active = heal.active() && !exhausted;
        int nextTicks = active ? heal.remainingTicks() : 0;
        return new EnergyHealStep(heal.hp(), nextEnergy, nextTicks, active,
            heal.changed() || exhausted || Math.abs(nextEnergy - clampedEnergy) > 0.001F);
    }

    /** 写入通过武器 X 实验舱注入的四种金刚狼基因因子（0..100）：0=自愈、1=感官、2=肌肉强化、3=神经强化。 */
    public static void applySerumFactors(ServerPlayer player, int[] factors) {
        if (player == null || factors == null || factors.length < 4) return;
        int[] clamped = new int[4];
        for (int i = 0; i < 4; i++) clamped[i] = Mth.clamp(factors[i], 0, 100);
        player.getPersistentData().putIntArray(SERUM_FACTORS_KEY, clamped);
        syncSerumAttributes(player, true);
    }

    /** 读取死侍的四种基因因子；未通过手术直接赋予死侍能力时返回原版死侍基线 {15, 0, 0, 0}。 */
    public static int[] serumFactors(ServerPlayer player) {
        if (player == null) return new int[]{15, 0, 0, 0};
        var data = player.getPersistentData();
        if (!data.contains(SERUM_FACTORS_KEY)) return new int[]{15, 0, 0, 0};
        int[] stored = data.getIntArray(SERUM_FACTORS_KEY);
        if (stored.length < 4) return new int[]{15, 0, 0, 0};
        return new int[]{
            Mth.clamp(stored[0], 0, 100),
            Mth.clamp(stored[1], 0, 100),
            Mth.clamp(stored[2], 0, 100),
            Mth.clamp(stored[3], 0, 100)
        };
    }

    /** 纯函数：根据自愈因子容量（实验舱 0~20%）计算死侍被动肢体自愈间隔（刻）。15% 对应原版 60 刻，20% 为 42 刻。 */
    public static int deadpoolRegenIntervalFor(int healFactor) {
        int f = Mth.clamp(healFactor, 0, 100);
        if (f <= 15) return Math.round(90.0F - 30.0F * (f / 15.0F));
        return Math.max(25, Math.round(60.0F - 18.0F * ((f - 15) / 5.0F)));
    }

    /** 纯函数：根据自愈因子容量（实验舱 0~20%）计算死侍自愈能量每刻自然回复量。15% 对应原版 0.25F，20% 为 0.32F。 */
    public static float deadpoolEnergyRegenFor(int healFactor) {
        int f = Mth.clamp(healFactor, 0, 100);
        if (f <= 15) return 0.15F + 0.10F * (f / 15.0F);
        return Math.min(0.45F, 0.25F + 0.07F * ((f - 15) / 5.0F));
    }

    /** 纯函数：根据自愈因子容量（实验舱 0~20%）计算死侍倒地复苏速度倍率（0.75× ~ 1.25×）。 */
    public static float deadpoolReviveRateFor(int healFactor) {
        int f = Mth.clamp(healFactor, 0, 20);
        return 0.75F + 0.50F * (f / 20.0F);
    }

    /** 死侍改造手术成功率（默认含 500 mB 伤害药水基准）。 */
    public static float surgerySuccessChance(int healFactor) {
        return surgerySuccessChance(healFactor, 500);
    }

    /**
     * 死侍改造手术成功率：自愈因子（0~20%）与伤害药水含量均可提高觉醒成功率（仍有失败死亡风险，上限 80%）。
     */
    public static float surgerySuccessChance(int healFactor, int harmMb) {
        float base = 0.20F + 0.18F * (Mth.clamp(healFactor, 0, 20) / 20.0F);
        float harmBonus = 0.36F * Math.min(1.0F, Math.max(0, harmMb) / 3000.0F);
        return Mth.clamp(base + harmBonus, 0.15F, 0.80F);
    }

    /**
     * 死侍手术过程伤害倍率：伤害药水越多手术伤害越剧烈；普通水含量越高，对手术伤害的缓冲减弱越明显。
     */
    public static float surgeryDamageScale(int plainWaterMb, int harmMb) {
        float waterMitigation = 1.0F - 0.60F * (Mth.clamp(plainWaterMb, 0, 4000) / 4000.0F);
        float harmAmplify = 0.85F + 1.15F * (Mth.clamp(harmMb, 0, 3500) / 3500.0F);
        return waterMitigation * harmAmplify;
    }

    /** 实验舱四项因子各自的吸收上限：自愈 20%、感官 2%、肌肉强化 8%、神经强化 7%。 */
    public static final int[] CHAMBER_MAX_FACTORS = {20, 2, 8, 7};
    /** 实验舱单因子最高上限（自愈 20%）。 */
    public static final int CHAMBER_MAX_SINGLE_FACTOR = 20;
    /** 实验舱四项因子总吸收上限（严格不超过 20%）。 */
    public static final int CHAMBER_MAX_TOTAL_FACTORS = 20;

    /**
     * 在实验舱内混入新倒入的血清因子：
     * <ul>
     *   <li>实验舱单次吸收效率有限且受各自上限（自愈 20%、感官 2%、肌肉 8%、神经 7%）与总上限 20% 约束；</li>
     *   <li>含量高的一方会大幅稀释其余较弱因子；</li>
     *   <li>感官因子（索引 1）极其脆弱，只要有其他因子更高就会被大概率严重稀释。</li>
     * </ul>
     */
    public static int[] mixSerumFactors(int[] current, int[] added) {
        int[] out = new int[4];
        int max = 0;
        for (int i = 0; i < 4; i++) {
            int c = (current != null && i < current.length) ? Math.max(0, current[i]) : 0;
            int a = (added != null && i < added.length) ? Math.max(0, added[i]) : 0;
            out[i] = c + Math.round(a * 0.50F);
            if (out[i] > max) max = out[i];
        }
        if (max <= 0) return out;
        int sum = 0;
        for (int i = 0; i < 4; i++) {
            if (out[i] < max && out[i] > 0) {
                double gap = (double) (max - out[i]) / max;
                double keep = Math.pow(Math.max(0.05D, 1.0D - 0.65D * gap), 1.35D);
                // 感官因子更容易被高含量因子稀释淘汰
                if (i == 1) keep *= Math.max(0.15D, 1.0D - 0.60D * gap);
                out[i] = (int) Math.floor(out[i] * keep);
            }
            out[i] = Math.min(CHAMBER_MAX_FACTORS[i], out[i]);
            sum += out[i];
        }
        if (sum > CHAMBER_MAX_TOTAL_FACTORS) {
            double[] weights = new double[4];
            double wSum = 0.0D;
            for (int i = 0; i < 4; i++) {
                weights[i] = out[i] > 0 ? Math.pow(out[i], 1.30D) : 0.0D;
                wSum += weights[i];
            }
            if (wSum > 0.0D) {
                int assigned = 0;
                int maxIdx = 0;
                for (int i = 0; i < 4; i++) {
                    out[i] = Math.min(CHAMBER_MAX_FACTORS[i], (int) Math.floor(weights[i] / wSum * CHAMBER_MAX_TOTAL_FACTORS));
                    assigned += out[i];
                    if (out[i] > out[maxIdx]) maxIdx = i;
                }
                if (assigned < CHAMBER_MAX_TOTAL_FACTORS) {
                    out[maxIdx] = Math.min(CHAMBER_MAX_FACTORS[maxIdx], out[maxIdx] + (CHAMBER_MAX_TOTAL_FACTORS - assigned));
                }
            }
        }
        for (int i = 0; i < 4; i++) out[i] = Mth.clamp(out[i], 0, CHAMBER_MAX_FACTORS[i]);
        return out;
    }

    /** 手术进行中按进度（0~1）逐步生效舱内基因因子（自愈回血、感官短距高亮、肌肉/神经属性渐增）。 */
    public static void applySurgeryProgress(ServerPlayer player, int[] factors, float progress) {
        if (player == null || factors == null || factors.length < 4) return;
        player.getPersistentData().putLong(SURGERY_ACTIVE_UNTIL_KEY, player.level().getGameTime() + 15L);
        float p = Mth.clamp(progress, 0.0F, 1.0F);
        double muscleRatio = (Math.min(CHAMBER_MAX_FACTORS[2], Math.max(0, factors[2])) / (double) CHAMBER_MAX_FACTORS[2]) * p;
        double neuralRatio = (Math.min(CHAMBER_MAX_FACTORS[3], Math.max(0, factors[3])) / (double) CHAMBER_MAX_FACTORS[3]) * p;
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE,
            SERUM_DAMAGE_UUID, "xgeneration.deadpool.muscle_damage", 3.2D * muscleRatio,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH,
            SERUM_HEALTH_UUID, "xgeneration.deadpool.muscle_health", 6.0D * muscleRatio,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED,
            SERUM_SPEED_UUID, "xgeneration.deadpool.neural_speed", 0.18D * neuralRatio,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED,
            SERUM_ATK_SPEED_UUID, "xgeneration.deadpool.neural_attack_speed", 0.20D * neuralRatio,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL);
        if (factors[0] > 0 && p >= 0.20F && player.isAlive() && player.getHealth() < player.getMaxHealth()) {
            player.heal(0.35F * p * (Math.min(20, factors[0]) / 20.0F));
        }
        if (factors[1] > 0 && p >= 0.40F && !player.isSpectator()) {
            double radius = 6.0D + 6.0D * p * (Math.min(CHAMBER_MAX_FACTORS[1], factors[1]) / (double) CHAMBER_MAX_FACTORS[1]);
            var threats = player.serverLevel().getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                player.getBoundingBox().inflate(radius),
                mob -> mob.isAlive() && !mob.isAlliedTo(player) && player.distanceToSqr(mob) <= radius * radius
                    && (mob instanceof net.minecraft.world.entity.monster.Enemy || mob.getTarget() == player));
            for (var mob : threats) {
                mob.addEffect(new MobEffectInstance(MobEffects.GLOWING, 25, 0, false, false), player);
            }
        }
    }

    /** 手术中途取消或失败时，清除手术期间临时叠加的基因属性。 */
    public static void clearSurgeryProgress(ServerPlayer player) {
        if (player == null) return;
        player.getPersistentData().remove(SURGERY_ACTIVE_UNTIL_KEY);
        if (!powered(player)) syncSerumAttributes(player, false);
    }

    private static void syncSerumAttributes(ServerPlayer player, boolean activeDeadpool) {
        int[] f = activeDeadpool ? serumFactors(player) : new int[]{0, 0, 0, 0};
        double muscleRatio = Math.min(CHAMBER_MAX_FACTORS[2], f[2]) / (double) CHAMBER_MAX_FACTORS[2];
        double neuralRatio = Math.min(CHAMBER_MAX_FACTORS[3], f[3]) / (double) CHAMBER_MAX_FACTORS[3];
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE,
            SERUM_DAMAGE_UUID, "xgeneration.deadpool.muscle_damage",
            activeDeadpool ? 3.2D * muscleRatio : 0.0D,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.MAX_HEALTH,
            SERUM_HEALTH_UUID, "xgeneration.deadpool.muscle_health",
            activeDeadpool ? 6.0D * muscleRatio : 0.0D,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED,
            SERUM_SPEED_UUID, "xgeneration.deadpool.neural_speed",
            activeDeadpool ? 0.18D * neuralRatio : 0.0D,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL);
        applyModifier(player, net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_SPEED,
            SERUM_ATK_SPEED_UUID, "xgeneration.deadpool.neural_attack_speed",
            activeDeadpool ? 0.20D * neuralRatio : 0.0D,
            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.MULTIPLY_TOTAL);
        if (!activeDeadpool && player.getHealth() > player.getMaxHealth()) {
            player.setHealth(player.getMaxHealth());
        }
    }

    private static void applyModifier(ServerPlayer player, net.minecraft.world.entity.ai.attributes.Attribute attr,
                                      java.util.UUID id, String name, double amount,
                                      net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation op) {
        var inst = player.getAttribute(attr);
        if (inst == null) return;
        var existing = inst.getModifier(id);
        if (amount <= 1.0E-4D) {
            if (existing != null) inst.removeModifier(id);
            return;
        }
        if (existing != null && Math.abs(existing.getAmount() - amount) < 1.0E-4D) return;
        if (existing != null) inst.removeModifier(id);
        inst.addTransientModifier(new net.minecraft.world.entity.ai.attributes.AttributeModifier(id, name, amount, op));
    }

    /** 返回被动肢体自愈间隔（刻）：金刚狼与剑齿虎恢复更快，死侍保持默认节奏。 */
    static int limbRegenInterval(boolean feralOrFang) {
        return feralOrFang ? FERAL_REGEN_INTERVAL : REGEN_INTERVAL;
    }

    /** 未启用快修时每刻平滑回复能量。 */
    static float stepPassiveEnergyRegen(float currentEnergy) {
        return stepPassiveEnergyRegen(currentEnergy, false);
    }

    /** 未启用快修时每刻平滑回复能量；金刚狼拥有更快的能量回复速度。 */
    static float stepPassiveEnergyRegen(float currentEnergy, boolean feral) {
        float e = Mth.clamp(currentEnergy, 0.0F, MAX_ENERGY);
        float rate = feral ? FERAL_ENERGY_REGEN_PER_TICK : ENERGY_REGEN_PER_TICK;
        return e >= MAX_ENERGY ? MAX_ENERGY : Math.min(MAX_ENERGY, e + rate);
    }

    /** 死侍濒死趴地复苏的单刻纯状态结果。 */
    static record DownedStep(float health, float energy, int nextState, float limbHealGain, boolean revived) {}

    /**
     * 推进一帧趴地自愈循环：
     * <ul>
     *   <li>{@link #DOWNED_HEALING}：急速消耗能量（{@link #DOWNED_ENERGY_DRAIN}/刻）把本体血量与六肢体推向满血；
     *       若血量已满则立刻起身复苏；若能量先耗尽而血量未满，则转入 {@link #DOWNED_RECHARGING}；</li>
     *   <li>{@link #DOWNED_RECHARGING}：保持趴地等待能量条回满至 {@link #MAX_ENERGY}，一旦回满立即再次切回
     *       {@link #DOWNED_HEALING} 补满剩余血条。</li>
     * </ul>
     */
    static DownedStep stepDownedRevive(float health, float maxHealth, float energy, int state) {
        float hp = Mth.clamp(health, 1.0F, maxHealth);
        float en = Mth.clamp(energy, 0.0F, MAX_ENERGY);
        if (hp >= maxHealth - 0.01F) {
            return new DownedStep(maxHealth, en, DOWNED_NONE, 0.0F, true);
        }
        if (state == DOWNED_RECHARGING) {
            float nextEn = Math.min(MAX_ENERGY, en + DOWNED_ENERGY_REGEN);
            int nextState = nextEn >= MAX_ENERGY - 0.001F ? DOWNED_HEALING : DOWNED_RECHARGING;
            return new DownedStep(hp, nextEn, nextState, 0.0F, false);
        }
        // DOWNED_HEALING
        if (en <= 0.001F) {
            return new DownedStep(hp, 0.0F, DOWNED_RECHARGING, 0.0F, false);
        }
        float missingHp = maxHealth - hp;
        float energyNeeded = missingHp / DOWNED_HP_PER_ENERGY;
        float spend = Math.min(en, Math.min(DOWNED_ENERGY_DRAIN, energyNeeded));
        float nextEn = Math.max(0.0F, en - spend);
        float nextHp = Math.min(maxHealth, hp + spend * DOWNED_HP_PER_ENERGY);
        float limbGain = spend * 0.28F;
        if (nextHp >= maxHealth - 0.01F) {
            return new DownedStep(maxHealth, nextEn, DOWNED_NONE, Math.max(limbGain, MAX_LIMB_HP), true);
        }
        if (nextEn <= 0.001F) {
            return new DownedStep(nextHp, 0.0F, DOWNED_RECHARGING, limbGain, false);
        }
        return new DownedStep(nextHp, nextEn, DOWNED_HEALING, limbGain, false);
    }

    /**
     * 快速恢复单刻推进的纯状态结果。
     *
     * @param hp             推进后的肢体生命值
     * @param remainingTicks 剩余快速恢复刻数（为 0 表示结束）
     * @param active         快速恢复是否仍在进行
     * @param changed        生命值或激活状态是否发生变化（用于触发同步）
     */
    static record FastHealStep(float hp, int remainingTicks, boolean active, boolean changed) {}

    /** 该肢体的服务端血量是否已经处于真实断离状态（仅四肢有效）。 */
    public static boolean isSeveredHp(Limb limb, float hp) {
        return limb != null && DeadpoolLimbDamage.isExtremity(limb) && hp <= SEVERED_HP;
    }

    /** 金刚狼的骨架始终完整，即使同时拥有死侍能力。 */
    public static boolean canLoseLimbs(Player player) {
        return powered(player) && !dev.xgeneration.feral.FeralImplants.hasPower(player) && !hasFang(player);
    }

    public static boolean isSevered(ServerPlayer player, Limb limb) {
        return player != null && isSeveredHp(limb, current(player, limb)) && canLoseLimbs(player);
    }

    /** 返回指定模型左右手臂对应的交互手，非手臂返回 {@code null}。 */
    public static InteractionHand handFor(Limb limb, HumanoidArm mainArm) {
        if (!DeadpoolLimbDamage.isArm(limb)) return null;
        boolean rightLimb = limb == Limb.RIGHT_ARM;
        boolean mainRight = mainArm != HumanoidArm.LEFT;
        return rightLimb == mainRight ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
    }

    /** 返回指定主手朝向与交互手对应的模型手臂。 */
    static Limb limbForHand(boolean mainRight, InteractionHand hand) {
        boolean right = (hand == InteractionHand.MAIN_HAND) == mainRight;
        return right ? Limb.RIGHT_ARM : Limb.LEFT_ARM;
    }

    private static Limb limbForHand(ServerPlayer player, InteractionHand hand) {
        return limbForHand(player.getMainArm() != HumanoidArm.LEFT, hand);
    }

    /** 能力生效且对应手臂已断离时，脚/手动作应被服务端拒绝。 */
    public static boolean blocksArmAction(boolean powered, Limb limb, float hp) {
        return powered && DeadpoolLimbDamage.isArm(limb) && isSeveredHp(limb, hp);
    }

    /** 断肢瞬间：弹出对应手部物品、喷溅血肉粒子并播放断裂音效。 */
    private static void onSevered(ServerPlayer player, Limb limb) {
        dropHandItem(player, limb);
        double[] at = limbPosition(player, limb);
        ServerLevel level = player.serverLevel();
        level.sendParticles(BLOOD_BRIGHT, at[0], at[1], at[2], 36, 0.22D, 0.26D, 0.22D, 0.18D);
        level.sendParticles(BLOOD_DARK, at[0], at[1], at[2], 24, 0.26D, 0.30D, 0.26D, 0.12D);
        level.playSound(null, at[0], at[1], at[2], SoundEvents.PLAYER_HURT, SoundSource.PLAYERS, 0.9F, 0.55F);
        level.playSound(null, at[0], at[1], at[2], SoundEvents.SLIME_BLOCK_BREAK, SoundSource.PLAYERS, 0.5F, 0.6F);
    }

    private static void dropHandItem(ServerPlayer player, Limb limb) {
        InteractionHand hand = handFor(limb, player.getMainArm());
        if (hand == null) return;
        ItemStack stack = player.getItemInHand(hand);
        if (stack.isEmpty()) return;
        player.setItemInHand(hand, ItemStack.EMPTY);
        ItemEntity item = new ItemEntity(player.level(), player.getX(), player.getY() + 1.05D, player.getZ(), stack.copy());
        item.setPickUpDelay(40);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        item.setDeltaMovement((rng.nextDouble() - 0.5D) * 0.22D, 0.28D, (rng.nextDouble() - 0.5D) * 0.22D);
        player.level().addFreshEntity(item);
        player.getInventory().setChanged();
        player.containerMenu.broadcastChanges();
    }

    /** 估算断肢在玩家本地空间中的世界坐标，用于血雾与滴血粒子。 */
    private static double[] limbPosition(ServerPlayer player, Limb limb) {
        double x = player.getX();
        double z = player.getZ();
        double y = player.getY() + (DeadpoolLimbDamage.isArm(limb) ? 1.05D : 0.48D);
        if (DeadpoolLimbDamage.isArm(limb)) {
            double yaw = Math.toRadians(player.getYRot());
            double side = limb == Limb.RIGHT_ARM ? 1.0D : -1.0D;
            // 玩家本地 +x（右侧）在世界坐标中为 (-cos(yaw), -sin(yaw))。
            x += -Math.cos(yaw) * 0.32D * side;
            z += -Math.sin(yaw) * 0.32D * side;
        }
        return new double[]{x, y, z};
    }

    @SubscribeEvent
    public static void onInteract(PlayerInteractEvent event) {
        if (event.getLevel().isClientSide || event.getHand() == null) return;
        if (!(event.getEntity() instanceof ServerPlayer player) || !usesLimbRecovery(player)) return;
        if (isDowned(player)) {
            event.setCanceled(true);
            return;
        }
        Limb arm = limbForHand(player, event.getHand());
        if (blocksArmAction(canLoseLimbs(player), arm, current(player, arm))) event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (event.getEntity().level().isClientSide) return;
        if (!(event.getEntity() instanceof ServerPlayer player) || !usesLimbRecovery(player)) return;
        if (isDowned(player)) {
            event.setCanceled(true);
            return;
        }
        Limb arm = limbForHand(player, InteractionHand.MAIN_HAND);
        if (blocksArmAction(canLoseLimbs(player), arm, current(player, arm))) event.setCanceled(true);
    }

    /** 趴地复苏期间免疫普通伤害（虚空与 /kill 等穿透无敌的伤害仍正常生效，防止卡死）。 */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onAttackedWhileDowned(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!usesLimbRecovery(player) || !isDowned(player)) return;
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        event.setCanceled(true);
    }

    /**
     * 拦截死侍致命伤害：不直接死亡，而是倒地趴在原地进入自愈复苏流程——
     * 立即急速消耗能量条回满血；若首轮能量不足未回满，则趴地等能量回满后再补满血条并起身。
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDeath(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!usesLimbRecovery(player) || player.isSpectator() || player.isCreative()) return;
        if (event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        // 实验舱内金属灌注致死不触发趴地复苏（避免横趴卡进 1×1 舱壁，必须靠按住自愈撑过去）
        if (dev.xgeneration.feral.ImplantChamber.activeChamberBase(player) != null) return;
        event.setCanceled(true);
        player.setHealth(1.0F);
        player.clearFire();
        clearFastHeal(player);
        player.setDeltaMovement(0.0D, Math.min(0.0D, player.getDeltaMovement().y), 0.0D);
        player.hurtMarked = true;
        int initialState = energy(player) > 0.01F ? DOWNED_HEALING : DOWNED_RECHARGING;
        setDownedState(player, initialState);
        ServerLevel level = player.serverLevel();
        level.sendParticles(BLOOD_BRIGHT, player.getX(), player.getY() + 0.35D, player.getZ(), 28, 0.32D, 0.14D, 0.32D, 0.08D);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.PLAYER_HURT, SoundSource.PLAYERS, 0.9F, 0.65F);
        DeadpoolNet.sync(player);
    }

    /** 新玩家开始追踪另一名死侍时，单独补发当前六肢体状态，供第三人称/旁观渲染断肢。 */
    @SubscribeEvent
    public static void startTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer tracker && event.getTarget() instanceof ServerPlayer tracked) {
            if (tracker != tracked && usesLimbDamage(tracked)) DeadpoolNet.syncTo(tracker, tracked);
        }
    }

    /**
     * 按单刻推进指定肢体的快速恢复计算：每 4 刻回复 1.0F 生命，满血或超时后自动结束。
     *
     * @param currentHp      当前肢体生命值
     * @param maxHp          该肢体最大生命值
     * @param remainingTicks 当前剩余快速恢复刻数
     * @return 单刻推进后的状态结果
     */
    static FastHealStep stepFastHeal(float currentHp, float maxHp, int remainingTicks) {
        if (remainingTicks <= 0) {
            return new FastHealStep(Mth.clamp(currentHp, 0.0F, maxHp), 0, false, false);
        }
        if (currentHp >= maxHp) {
            return new FastHealStep(maxHp, 0, false, true);
        }
        int nextTicks = remainingTicks - 1;
        float nextHp = currentHp;
        boolean healed = false;
        // 每 4 刻回复 1 点（约 5 HP/秒，空血到满血约 4 秒），比常规 3 秒 1 点快 15 倍。
        if (nextTicks % 4 == 0) {
            nextHp = Math.min(maxHp, currentHp + 1.0F);
            healed = nextHp > currentHp;
        }
        boolean done = nextHp >= maxHp || nextTicks <= 0;
        return new FastHealStep(nextHp, done ? 0 : nextTicks, !done, healed || done);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onHurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer player)) return;
        if (!usesLimbDamage(player) || player.isSpectator() || player.isCreative()) return;
        DamageSource source = event.getSource();
        if (source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        // 实验舱内金属灌注：保留可见的皮肉损伤与血花反馈，但限制肢体血量下限（>= 7.0F，约 65% 伤损上限），
        // 不会把头与四肢体素完全蚀空；同时不吸走本体伤害，必须按住自愈技能对抗致死扣血。
        if (dev.xgeneration.feral.ImplantChamber.activeChamberBase(player) != null) {
            float chamberAmount = event.getAmount();
            if (chamberAmount > 0f) {
                Limb target = Limb.values()[player.getRandom().nextInt(Limb.values().length)];
                float minHp = MAX_LIMB_HP * 0.35F;
                float cur = current(player, target);
                float next = Math.max(minHp, cur - chamberAmount * 0.85F);
                if (next < cur) {
                    store(player, target, next);
                    DeadpoolNet.sync(player);
                }
            }
            return;
        }
        if (isDowned(player)) {
            event.setCanceled(true);
            return;
        }
        float amount = event.getAmount();
        if (amount <= 0f) return;
        if (hasFang(player)) {
            dev.xgeneration.feral.FangCombat.recordInjury(player);
        }
        Limb limb = chooseLimb(player, source);
        float hp = current(player, limb);
        float absorbed = Math.min(hp, amount);
        float nextHp = hp - absorbed;
        store(player, limb, nextHp);
        float remaining = amount - absorbed;
        boolean changed = absorbed > 0f;
        if (absorbed > 0f && DeadpoolLimbDamage.isExtremity(limb) && hp > SEVERED_HP && nextHp <= SEVERED_HP && canLoseLimbs(player)) {
            onSevered(player, limb);
        }
        // 四肢已被打空（0 血）后，溢出伤害优先传导至躯干，避免持续砍打空血手脚时躯干始终完好无损。
        if (remaining > 0f && DeadpoolLimbDamage.isExtremity(limb)) {
            float torsoHp = current(player, Limb.TORSO);
            if (torsoHp > 0f) {
                float torsoAbsorbed = Math.min(torsoHp, remaining);
                store(player, Limb.TORSO, torsoHp - torsoAbsorbed);
                remaining -= torsoAbsorbed;
                changed = true;
            }
        }
        event.setAmount(remaining);
        if (changed) {
            DeadpoolNet.sync(player);
        }
    }

    /** 本地肢体包围盒（模型像素：x=受击者右侧为正，y=向上，z=受击者前方为正），顺序与 Limb 枚举一致。 */
    private static final float[][] LIMB_BOXES = {
        {-4f, 24f, -4f, 4f, 32f, 4f},   // HEAD
        {-4f, 12f, -2f, 4f, 24f, 2f},   // TORSO
        {-8f, 12f, -2f, -4f, 24f, 2f},  // LEFT_ARM
        {4f, 12f, -2f, 8f, 24f, 2f},    // RIGHT_ARM
        {-4f, 0f, -2f, 0f, 12f, 2f},    // LEFT_LEG
        {0f, 0f, -2f, 4f, 12f, 2f},     // RIGHT_LEG
    };
    /** 玩家模型 1 像素对应的世界尺寸（模型 32 px 高，实体渲染缩放 15/16）。 */
    private static final float MODEL_PIXEL = 0.9375F / 16.0F;
    private static final double AIM_REACH = 8.0D;

    static Limb chooseLimb(ServerPlayer player, DamageSource source) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (source.is(DamageTypeTags.IS_FALL)) return rng.nextBoolean() ? Limb.LEFT_LEG : Limb.RIGHT_LEG;
        if (source.is(DamageTypeTags.IS_EXPLOSION)) return Limb.values()[rng.nextInt(Limb.values().length)];

        Entity direct = source.getDirectEntity();
        Entity attacker = source.getEntity();
        boolean projectile = source.is(DamageTypeTags.IS_PROJECTILE)
            || (direct != null && direct != attacker && direct != player);
        if (projectile) {
            // 远程：命中点精确落到肢体（箭矢等弹体用碰撞盒中心作为落点）。
            if (direct != null) {
                Vec3 impact = direct.position().add(0.0D, direct.getBbHeight() * 0.5D, 0.0D);
                Limb hit = limbAtPoint(player, impact);
                if (hit != null) return hit;
            }
            double roll = rng.nextDouble();
            if (roll < 0.25) return Limb.HEAD;
            if (roll < 0.70) return Limb.TORSO;
            return rng.nextBoolean() ? Limb.LEFT_ARM : Limb.RIGHT_ARM;
        }
        if (attacker instanceof Player && attacker != player) {
            // 玩家近战：按准星视线（实际打到的肢体）判定，不按攻击者站位猜测。
            Limb aimed = limbFromLook(player, (Player) attacker);
            if (aimed != null) return aimed;
            return meleeDirectional(player, (Player) attacker, rng);
        }
        if (attacker instanceof LivingEntity living && attacker != player) {
            // 非玩家近战：按攻击者相对受击者的方向（侧方优先同侧肢体）。
            return meleeDirectional(player, living, rng);
        }
        return Limb.TORSO;
    }

    /** 生物近战：根据攻击者相对受击者的本地方向加权选肢体。 */
    private static Limb meleeDirectional(ServerPlayer victim, LivingEntity attacker, ThreadLocalRandom rng) {
        double dy = attacker.getEyeY() - victim.getEyeY();
        double[] local = toLocal(victim, attacker.position());
        return meleeFromLocal(local[0], dy, local[2], rng);
    }

    static Limb meleeFromLocal(double lx, double dy, double lz, ThreadLocalRandom rng) {
        double horizontal = Math.sqrt(lx * lx + lz * lz);
        if (dy > 0.55D) return rng.nextDouble() < 0.8D ? Limb.HEAD : Limb.TORSO;
        if (dy < -0.55D) {
            if (horizontal > 1e-3D && Math.abs(lx) / horizontal >= 0.4D) return lx > 0 ? Limb.RIGHT_LEG : Limb.LEFT_LEG;
            return rng.nextBoolean() ? Limb.LEFT_LEG : Limb.RIGHT_LEG;
        }
        if (horizontal < 1e-3D) return Limb.TORSO;
        double lateral = lx / horizontal;
        double forward = lz / horizontal;
        if (Math.abs(lateral) >= 0.866D) {
            // 攻击者在正侧方（±60° 以外）：命中同侧手臂/腿（右 → 右臂/右腿）。
            boolean right = lateral > 0;
            if (rng.nextDouble() < 0.62D) return right ? Limb.RIGHT_ARM : Limb.LEFT_ARM;
            return right ? Limb.RIGHT_LEG : Limb.LEFT_LEG;
        }
        double roll = rng.nextDouble();
        if (forward >= 0) {
            // 正面（±60° 内）：以躯干为主（62%），其余偏向攻击者所在一侧手臂。
            if (roll < 0.62D) return Limb.TORSO;
            if (Math.abs(lateral) >= 0.25D) {
                return lateral > 0 ? Limb.RIGHT_ARM : Limb.LEFT_ARM;
            }
            return roll < 0.81D ? Limb.LEFT_ARM : Limb.RIGHT_ARM;
        }
        // 背后：躯干为主（60%），少量头/腿/手臂。
        if (roll < 0.60D) return Limb.TORSO;
        if (roll < 0.78D) return rng.nextBoolean() ? Limb.LEFT_LEG : Limb.RIGHT_LEG;
        if (roll < 0.90D) return Limb.HEAD;
        return rng.nextBoolean() ? Limb.LEFT_ARM : Limb.RIGHT_ARM;
    }

    /** 玩家近战：把准星视线转换到受击者本地空间，与六个肢体包围盒求最近交点。 */
    static Limb limbFromLook(ServerPlayer victim, Player attacker) {
        double[] origin = toLocal(victim, attacker.getEyePosition());
        double[] direction = directionToLocal(victim, attacker.getViewVector(1.0F));
        if (direction[0] * direction[0] + direction[1] * direction[1] + direction[2] * direction[2] < 1e-6D) return null;
        return limbFromLocalRay(origin, direction);
    }

    static Limb limbFromLocalRay(double[] origin, double[] direction) {
        double best = AIM_REACH;
        Limb hit = null;
        for (Limb limb : Limb.values()) {
            float[] box = LIMB_BOXES[limb.ordinal()];
            double t = rayBox(origin, direction,
                box[0] * MODEL_PIXEL, box[1] * MODEL_PIXEL, box[2] * MODEL_PIXEL,
                box[3] * MODEL_PIXEL, box[4] * MODEL_PIXEL, box[5] * MODEL_PIXEL);
            if (t >= 0.0D && t < best) {
                best = t;
                hit = limb;
            }
        }
        return hit;
    }

    /** 远程弹体落点分类：按高度分头/躯干-手臂/腿，再按左右偏移区分左右肢体。 */
    static Limb limbAtPoint(ServerPlayer victim, Vec3 point) {
        if (!victim.getBoundingBox().inflate(1.0D).contains(point)) return null;
        double[] local = toLocal(victim, point);
        double x = local[0] / MODEL_PIXEL;
        double y = local[1] / MODEL_PIXEL;
        if (y >= 23.0D) return Limb.HEAD;
        if (y >= 11.5D) {
            if (x >= 3.5D) return Limb.RIGHT_ARM;
            if (x <= -3.5D) return Limb.LEFT_ARM;
            return Limb.TORSO;
        }
        return x >= 0.0D ? Limb.RIGHT_LEG : Limb.LEFT_LEG;
    }

    /**
     * 世界坐标 → 受击者本地坐标：x 为受击者右侧、y 为模型高度（潜行时按 1.5/1.8 压扁）、z 为受击者前方。
     * yaw=0 时面向 +Z，forward=(-sin,cos)，right=(-cos,-sin)。
     */
    private static double[] toLocal(LivingEntity frame, Vec3 point) {
        double dx = point.x - frame.getX();
        double dy = point.y - frame.getY();
        double dz = point.z - frame.getZ();
        double yaw = Math.toRadians(frame.getYRot());
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        double x = -dx * cos - dz * sin;
        double z = -dx * sin + dz * cos;
        return new double[]{x, dy / heightScale(frame), z};
    }

    private static double[] directionToLocal(LivingEntity frame, Vec3 direction) {
        double yaw = Math.toRadians(frame.getYRot());
        double sin = Math.sin(yaw), cos = Math.cos(yaw);
        double x = -direction.x * cos - direction.z * sin;
        double z = -direction.x * sin + direction.z * cos;
        return new double[]{x, direction.y / heightScale(frame), z};
    }

    private static double heightScale(LivingEntity entity) {
        return entity.isCrouching() ? 1.5D / 1.8D : 1.0D;
    }

    /** 射线与 AABB 相交（slab 法），返回最近进入距离 t；不相交返回 -1。 */
    private static double rayBox(double[] origin, double[] direction,
                                 double minX, double minY, double minZ,
                                 double maxX, double maxY, double maxZ) {
        double tMin = 0.0D;
        double tMax = AIM_REACH;
        double[] o = origin;
        double[] d = direction;
        double[] mins = {minX, minY, minZ};
        double[] maxs = {maxX, maxY, maxZ};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1e-7D) {
                if (o[axis] < mins[axis] || o[axis] > maxs[axis]) return -1.0D;
                continue;
            }
            double t1 = (mins[axis] - o[axis]) / d[axis];
            double t2 = (maxs[axis] - o[axis]) / d[axis];
            if (t1 > t2) {
                double swap = t1;
                t1 = t2;
                t2 = swap;
            }
            if (t1 > tMin) tMin = t1;
            if (t2 < tMax) tMax = t2;
            if (tMin > tMax) return -1.0D;
        }
        return tMin;
    }

    private static boolean recoverLimbs(ServerPlayer player, boolean feral) {
        int interval = feral ? FERAL_REGEN_INTERVAL
            : (powered(player) ? deadpoolRegenIntervalFor(serumFactors(player)[0]) : REGEN_INTERVAL);
        boolean dirty = false;
        if (player.level().getGameTime() % interval == 0) {
            for (Limb limb : Limb.values()) {
                float hp = current(player, limb);
                if (hp < limb.max()) {
                    store(player, limb, Math.min(limb.max(), hp + 1.0F));
                    dirty = true;
                }
            }
        }
        return dirty;
    }

    public static void restoreLimbs(ServerPlayer player) {
        for (Limb limb : Limb.values()) store(player, limb, limb.max());
        DeadpoolNet.sync(player);
    }

    @SubscribeEvent
    public static void regen(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        boolean recovery = usesLimbRecovery(player);
        if (player.isAlive() && !recovery && hasFang(player)) {
            // Fang keeps its own stamina and limited revivals.
            var data = player.getPersistentData();
            boolean changed = data.contains(DOWNED_KEY) || data.contains(FAST_HEAL_LIMB_KEY) || data.contains(ENERGY_KEY);
            if (changed) {
                if (data.contains(DOWNED_KEY) && player.getForcedPose() == Pose.SWIMMING) player.setForcedPose(null);
                clearFastHeal(player);
                data.remove(DOWNED_KEY);
                data.remove(ENERGY_KEY);
            }
            if (recoverLimbs(player, true) || changed) DeadpoolNet.sync(player);
            return;
        }
        if (!player.isAlive() || !recovery) {
            if (!player.isAlive() || player.level().getGameTime() > player.getPersistentData().getLong(SURGERY_ACTIVE_UNTIL_KEY)) {
                syncSerumAttributes(player, false);
            }
            if (player.getForcedPose() == Pose.SWIMMING && player.getPersistentData().contains(DOWNED_KEY)) {
                player.setForcedPose(null);
            }
            boolean changed = clearStoredState(player.getPersistentData());
            if (changed && player.isAlive()) DeadpoolNet.sync(player);
            return;
        }
        boolean isDeadpool = powered(player);
        syncSerumAttributes(player, isDeadpool);
        int[] factors = isDeadpool ? serumFactors(player) : null;
        // 感官因子（极难继承，上限 2%）：短距离直觉感知周围敌对威胁并短暂高亮（6~12 格）。
        if (isDeadpool && factors[1] > 0 && player.tickCount % 20 == 0 && !player.isSpectator()) {
            double radius = 6.0D + 6.0D * (Math.min(CHAMBER_MAX_FACTORS[1], factors[1]) / (double) CHAMBER_MAX_FACTORS[1]);
            var threats = player.serverLevel().getEntitiesOfClass(net.minecraft.world.entity.Mob.class,
                player.getBoundingBox().inflate(radius),
                mob -> mob.isAlive() && !mob.isAlliedTo(player) && player.distanceToSqr(mob) <= radius * radius
                    && (mob instanceof net.minecraft.world.entity.monster.Enemy || mob.getTarget() == player));
            for (var mob : threats) {
                mob.addEffect(new MobEffectInstance(MobEffects.GLOWING, 25, 0, false, false), player);
            }
        }

        // 濒死趴地复苏状态：强制趴在原地，急速耗能回满血；若能量先空则等回满再补满血条，满血后起身。
        int downed = downedState(player);
        if (downed != DOWNED_NONE) {
            player.setForcedPose(Pose.SWIMMING);
            player.setSprinting(false);
            Vec3 vel = player.getDeltaMovement();
            if (Math.abs(vel.x) > 1e-4D || Math.abs(vel.z) > 1e-4D || vel.y > 0.0D) {
                player.setDeltaMovement(0.0D, Math.min(0.0D, vel.y), 0.0D);
                player.hurtMarked = true;
            }
            if (player.isOnFire()) player.clearFire();

            DownedStep step = stepDownedRevive(player.getHealth(), player.getMaxHealth(), energy(player), downed);
            player.setHealth(step.health());
            storeEnergy(player, step.energy());
            if (step.limbHealGain() > 0.0F) {
                for (Limb limb : Limb.values()) {
                    float hp = current(player, limb);
                    if (hp < limb.max()) {
                        store(player, limb, Math.min(limb.max(), hp + step.limbHealGain()));
                    }
                }
            }
            if (step.revived()) {
                setDownedState(player, DOWNED_NONE);
                player.invulnerableTime = 20;
                ServerLevel level = player.serverLevel();
                level.sendParticles(REVIVE_MIST, player.getX(), player.getY() + 0.8D, player.getZ(), 24, 0.35D, 0.45D, 0.35D, 0.04D);
                level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.7F, 1.25F);
                DeadpoolNet.sync(player);
            } else {
                if (step.nextState() != downed) {
                    setDownedState(player, step.nextState());
                    DeadpoolNet.sync(player);
                } else if (player.tickCount % 2 == 0) {
                    DeadpoolNet.sync(player);
                }
            }
            return;
        }

        boolean dirty = false;
        boolean energySyncDue = false;
        int fastOrdinal = fastHealLimbOrdinal(player);
        boolean feral = dev.xgeneration.feral.FeralImplants.hasPower(player);
        if (feral && fastOrdinal >= 0) {
            clearFastHeal(player);
            fastOrdinal = -1;
            dirty = true;
        }
        boolean held = feral && !player.isSpectator() && net.threetag.palladium.power.ability.AbilityUtil
            .isEnabled(player, dev.xgeneration.feral.FeralImplants.POWER, "heal");
        boolean healed = false;
        if (held && energy(player) >= FAST_HEAL_ENERGY_DRAIN) {
            float before = player.getHealth();
            if (before < player.getMaxHealth()) player.heal(FERAL_HEAL_PER_TICK);
            healed = player.getHealth() > before;
            for (Limb limb : Limb.values()) {
                float hp = current(player, limb);
                if (hp >= limb.max()) continue;
                store(player, limb, Math.min(limb.max(), hp + FERAL_HEAL_PER_TICK));
                healed = true;
            }
        }
        if (healed) {
            storeEnergy(player, energy(player) - FAST_HEAL_ENERGY_DRAIN);
            dirty = true;
        } else if (fastOrdinal >= 0) {
            Limb target = Limb.values()[fastOrdinal];
            var data = player.getPersistentData();
            float prevHp = current(player, target);
            float prevEnergy = energy(player);
            EnergyHealStep step = stepFastHealWithEnergy(
                prevHp, target.max(), data.getInt(FAST_HEAL_TICKS_KEY), prevEnergy);
            store(player, target, step.hp());
            storeEnergy(player, step.energy());
            if (step.active()) {
                data.putInt(FAST_HEAL_TICKS_KEY, step.remainingTicks());
            } else {
                clearFastHeal(player);
                dirty = true;
            }
            if (Math.abs(step.hp() - prevHp) > 0.001F || !step.active()
                || player.tickCount % 2 == 0 || step.energy() <= 0.001F) {
                energySyncDue = true;
            }
            dirty |= step.changed() && energySyncDue;
        } else {
            float prevEnergy = energy(player);
            if (prevEnergy < MAX_ENERGY) {
                float nextEnergy = (!feral && isDeadpool)
                    ? Math.min(MAX_ENERGY, prevEnergy + deadpoolEnergyRegenFor(factors[0]))
                    : stepPassiveEnergyRegen(prevEnergy, feral);
                storeEnergy(player, nextEnergy);
                if (nextEnergy >= MAX_ENERGY || player.tickCount % 2 == 0) {
                    dirty = true;
                }
            }
        }
        dirty |= recoverLimbs(player, feral || hasFang(player));
        if (player.level().getGameTime() % 8L == 0L) {
            boolean leftLeg = isSevered(player, Limb.LEFT_LEG);
            boolean rightLeg = isSevered(player, Limb.RIGHT_LEG);
            if (leftLeg || rightLeg) {
                // 失去一条腿明显拖慢，双腿俱断进一步拖慢；不显示图标与粒子。
                player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 15,
                    leftLeg && rightLeg ? 1 : 0, false, false, false));
            }
        }
        if (player.tickCount % 10 == 0) {
            for (Limb limb : Limb.values()) {
                if (isSevered(player, limb)) {
                    double[] at = limbPosition(player, limb);
                    player.serverLevel().sendParticles(BLOOD_DARK, at[0], at[1], at[2], 1, 0.04D, 0.04D, 0.04D, 0.015D);
                }
            }
        }
        if (dirty) DeadpoolNet.sync(player);
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (usesLimbDamage(player)) DeadpoolNet.sync(player);
            else clearStoredState(player.getPersistentData());
        }
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (player.getForcedPose() == Pose.SWIMMING && player.getPersistentData().contains(DOWNED_KEY)) {
                player.setForcedPose(null);
            }
            clearStoredState(player.getPersistentData());
        }
    }

    @SubscribeEvent
    public static void cloneSerum(PlayerEvent.Clone event) {
        var old = event.getOriginal().getPersistentData();
        if (old.contains(SERUM_FACTORS_KEY)) {
            event.getEntity().getPersistentData().putIntArray(SERUM_FACTORS_KEY, old.getIntArray(SERUM_FACTORS_KEY));
        }
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            if (player.getForcedPose() == Pose.SWIMMING) player.setForcedPose(null);
            reset(player);
            DeadpoolNet.sync(player);
        }
    }
}