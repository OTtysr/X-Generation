package dev.xgeneration.deadpool;

import dev.xgeneration.XGeneration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class DeadpoolIllness {
    private static final String FOOD="xgeneration.risk_food", STAGE="xgeneration.cancer", TIME="xgeneration.cancer_ticks";
    private static final String SEQUELA_KEY="xgeneration.sequela_ticks";
    private static final UUID PENALTY=UUID.fromString("249af377-e170-47f8-8b65-0048eac3ad41");
    private static final UUID SEQUELA_PENALTY=UUID.fromString("5e41c78a-9b34-4a22-91f0-6c1b30d84e92");
    static final int INTERVAL=2*60*20;
    /** 手术失败后遗症持续时间：游戏内 3 天（3 × 24000 = 72000 刻）。 */
    public static final int SEQUELA_TICKS=3*24_000;

    private static final DeferredRegister<MobEffect> EFFECTS =
            DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, XGeneration.ID);
    public static final RegistryObject<MobEffect> CANCER =
            EFFECTS.register("cancer", CancerEffect::new);
    public static final RegistryObject<MobEffect> SEQUELA =
            EFFECTS.register("surgery_sequela", SequelaEffect::new);

    private static final class CancerEffect extends MobEffect {
        CancerEffect() {
            super(MobEffectCategory.HARMFUL, 0x5A1E2E);
        }

        @Override
        public List<ItemStack> getCurativeItems() {
            // 牛奶等常规治疗物品无法清除癌症状态；仅能通过死侍改造手术或 /effect clear 移除。
            return Collections.emptyList();
        }
    }

    private static final class SequelaEffect extends MobEffect {
        SequelaEffect() {
            super(MobEffectCategory.HARMFUL, 0x7A7484);
        }

        @Override
        public List<ItemStack> getCurativeItems() {
            // 手术后遗症无法用牛奶清除，需随游戏内 3 天自然恢复或 /effect clear。
            return Collections.emptyList();
        }
    }

    private DeadpoolIllness() {}

    static void register(IEventBus modBus) {
        EFFECTS.register(modBus);
    }

    static boolean develops(int meals, int roll) {
        return meals>=100 && roll==0;
    }

    /** 玩家是否拥有任意超能力（排除纯装备挂载的死侍腰带工具能力）。 */
    public static boolean hasSuperpower(net.minecraft.world.entity.player.Player p) {
        if (p == null) return false;
        for (var id : net.threetag.palladium.power.SuperpowerUtil.getSuperpowerIds(p)) {
            if (!DeadpoolRack.BELT_POWER.equals(id)) return true;
        }
        return false;
    }

    /** 玩家当前是否身患癌症（持有 {@code xgeneration:cancer} 状态效果或持久化阶段 > 0）。 */
    public static boolean hasCancer(net.minecraft.world.entity.player.Player p) {
        if (p == null || hasSuperpower(p)) return false;
        if (CANCER.isPresent() && p.hasEffect(CANCER.get())) return true;
        return p.getPersistentData().getInt(STAGE) > 0;
    }

    /** 清除玩家的癌症状态效果及负面属性惩罚（死侍改造成功后调用）。 */
    public static void clearCancer(ServerPlayer p) {
        if (p == null) return;
        clearDataAndPenalty(p);
        if (CANCER.isPresent() && p.hasEffect(CANCER.get())) {
            p.removeEffect(CANCER.get());
        }
    }

    private static void clearDataAndPenalty(ServerPlayer p) {
        var data = p.getPersistentData();
        data.remove(STAGE);
        data.remove(TIME);
        for (Attribute attr : new Attribute[]{Attributes.MAX_HEALTH, Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE}) {
            var inst = p.getAttribute(attr);
            if (inst != null) inst.removeModifier(PENALTY);
        }
    }

    /** 施加 3 个游戏日的手术失败后遗症（极度虚弱且跑不快，死亡重生后仍持续）。 */
    public static void applySequela(ServerPlayer p) {
        if (p == null) return;
        p.getPersistentData().putInt(SEQUELA_KEY, SEQUELA_TICKS);
        if (p.isAlive()) {
            syncSequela(p, SEQUELA_TICKS);
        }
    }

    /** 清除手术失败后遗症及负面属性惩罚。 */
    public static void clearSequela(ServerPlayer p) {
        if (p == null) return;
        clearSequelaDataAndPenalty(p);
        if (SEQUELA.isPresent() && p.hasEffect(SEQUELA.get())) {
            p.removeEffect(SEQUELA.get());
        }
    }

    private static void clearSequelaDataAndPenalty(ServerPlayer p) {
        p.getPersistentData().remove(SEQUELA_KEY);
        for (Attribute attr : new Attribute[]{Attributes.MAX_HEALTH, Attributes.MOVEMENT_SPEED, Attributes.ATTACK_DAMAGE}) {
            var inst = p.getAttribute(attr);
            if (inst != null) inst.removeModifier(SEQUELA_PENALTY);
        }
    }

    private static void applySequelaAttributes(ServerPlayer p) {
        reduceWith(p, Attributes.ATTACK_DAMAGE, SEQUELA_PENALTY, "xgeneration.surgery_sequela", 0.40);
        reduceWith(p, Attributes.MOVEMENT_SPEED, SEQUELA_PENALTY, "xgeneration.surgery_sequela", 0.32);
        reduceWith(p, Attributes.MAX_HEALTH, SEQUELA_PENALTY, "xgeneration.surgery_sequela", 0.20);
        if (p.getHealth() > p.getMaxHealth()) p.setHealth(p.getMaxHealth());
    }

    private static void syncSequela(ServerPlayer p, int ticksLeft) {
        if (ticksLeft <= 0) {
            clearSequelaDataAndPenalty(p);
            return;
        }
        applySequelaAttributes(p);
        if (SEQUELA.isPresent()) {
            MobEffectInstance cur = p.getEffect(SEQUELA.get());
            if (cur == null || Math.abs(cur.getDuration() - ticksLeft) > 40) {
                p.addEffect(new MobEffectInstance(SEQUELA.get(), ticksLeft, 0, false, false, true));
            }
        }
    }

    private static void syncEffect(ServerPlayer p, int stage) {
        if (!CANCER.isPresent() || stage <= 0) return;
        int amp = Math.max(0, Math.min(99, stage - 1));
        MobEffectInstance cur = p.getEffect(CANCER.get());
        if (cur == null) {
            p.addEffect(new MobEffectInstance(CANCER.get(), MobEffectInstance.INFINITE_DURATION, amp, false, false, true));
        } else if (cur.getAmplifier() < amp) {
            int dur = cur.isInfiniteDuration() ? MobEffectInstance.INFINITE_DURATION : cur.getDuration();
            p.addEffect(new MobEffectInstance(CANCER.get(), dur, amp, cur.isAmbient(), cur.isVisible(), cur.showIcon()));
        }
    }

    @SubscribeEvent
    public static void eaten(LivingEntityUseItemEvent.Finish event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if (hasSuperpower(p)) return;
        var food=event.getItem();
        if (!food.is(Items.ROTTEN_FLESH) && !food.is(Items.SPIDER_EYE)) return;
        var data=p.getPersistentData();
        if (hasCancer(p)) return;
        int meals=data.getInt(FOOD)+1;
        data.putInt(FOOD,meals);
        if (meals<100) return;
        if (develops(meals,p.getRandom().nextInt(1000))) {
            data.putInt(STAGE,1);
            syncEffect(p,1);
            update(p,1);
        }
    }

    @SubscribeEvent
    public static void effectAdded(MobEffectEvent.Added event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        MobEffectInstance inst = event.getEffectInstance();
        if (inst == null) return;
        if (CANCER.isPresent() && inst.getEffect() == CANCER.get()) {
            if (hasSuperpower(p)) {
                clearCancer(p);
                return;
            }
            int targetStage = Math.max(1, Math.min(100, inst.getAmplifier() + 1));
            var data = p.getPersistentData();
            int curStage = data.getInt(STAGE);
            if (targetStage > curStage) {
                data.putInt(STAGE, targetStage);
                update(p, targetStage);
            } else if (curStage > 0) {
                update(p, curStage);
            }
        } else if (SEQUELA.isPresent() && inst.getEffect() == SEQUELA.get()) {
            int dur = inst.isInfiniteDuration() ? SEQUELA_TICKS : Math.max(1, inst.getDuration());
            p.getPersistentData().putInt(SEQUELA_KEY, dur);
            // 仅同步属性惩罚，禁止在 MobEffectEvent.Added 回调中再次调用 addEffect 引发递归栈溢出
            applySequelaAttributes(p);
        }
    }

    @SubscribeEvent
    public static void effectRemoved(MobEffectEvent.Remove event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        if (CANCER.isPresent() && event.getEffect() == CANCER.get()) {
            clearDataAndPenalty(p);
        } else if (SEQUELA.isPresent() && event.getEffect() == SEQUELA.get()) {
            clearSequelaDataAndPenalty(p);
        }
    }

    @SubscribeEvent
    public static void effectExpired(MobEffectEvent.Expired event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        MobEffectInstance inst = event.getEffectInstance();
        if (inst == null) return;
        if (CANCER.isPresent() && inst.getEffect() == CANCER.get()) {
            clearDataAndPenalty(p);
        } else if (SEQUELA.isPresent() && inst.getEffect() == SEQUELA.get()) {
            clearSequelaDataAndPenalty(p);
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase!=TickEvent.Phase.END || !(event.player instanceof ServerPlayer p)
                || !p.isAlive() || p.isSpectator()) return;
        var data=p.getPersistentData();
        int seq = data.getInt(SEQUELA_KEY);
        if (seq > 0) {
            seq--;
            if (seq <= 0) {
                clearSequela(p);
            } else {
                data.putInt(SEQUELA_KEY, seq);
                if (p.tickCount % 20 == 0) syncSequela(p, seq);
            }
        }
        int stage=data.getInt(STAGE);
        if (hasSuperpower(p)) {
            if (stage > 0 || (CANCER.isPresent() && p.hasEffect(CANCER.get()))) {
                clearCancer(p);
            }
            return;
        }
        if (CANCER.isPresent()) {
            MobEffectInstance inst = p.getEffect(CANCER.get());
            if (inst != null) {
                int effStage = Math.max(1, Math.min(100, inst.getAmplifier() + 1));
                if (stage < effStage) {
                    stage = effStage;
                    data.putInt(STAGE, stage);
                    update(p, stage);
                }
            } else if (stage > 0) {
                // 兼容旧存档里仅有 NBT 阶段的数据，自动补挂状态效果。
                syncEffect(p, stage);
            }
        }
        if (stage<=0) return;
        // 中晚期癌症偶发反胃（阶段越高发作越频繁、持续越久）
        if (stage >= 30 && p.tickCount % 40 == 0) {
            float late = Math.min(1.0F, (stage - 25) / 75.0F);
            int chance = Math.max(10, Math.round(45.0F - 32.0F * late));
            if (!p.hasEffect(net.minecraft.world.effect.MobEffects.CONFUSION) && p.getRandom().nextInt(chance) == 0) {
                int dur = 100 + Math.round(100.0F * late);
                p.addEffect(new MobEffectInstance(net.minecraft.world.effect.MobEffects.CONFUSION, dur, 0, true, false, false));
            }
        }
        if (stage>=100) return;
        int time=data.getInt(TIME)+1;
        if (time>=INTERVAL) {
            time=0;
            data.putInt(STAGE,++stage);
            syncEffect(p,stage);
            update(p,stage);
        }
        data.putInt(TIME,time);
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        var old=event.getOriginal().getPersistentData();
        var data=event.getEntity().getPersistentData();
        for (var key:new String[]{FOOD,STAGE,TIME,SEQUELA_KEY}) if (old.contains(key)) data.putInt(key,old.getInt(key));
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            int stage = p.getPersistentData().getInt(STAGE);
            if (stage > 0) {
                syncEffect(p, stage);
                update(p, stage);
            }
            int seq = p.getPersistentData().getInt(SEQUELA_KEY);
            if (seq > 0) syncSequela(p, seq);
        }
    }

    @SubscribeEvent
    public static void respawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) {
            int stage = p.getPersistentData().getInt(STAGE);
            if (stage > 0) {
                syncEffect(p, stage);
                update(p, stage);
            }
            int seq = p.getPersistentData().getInt(SEQUELA_KEY);
            if (seq > 0) syncSequela(p, seq);
        }
    }

    private static void update(ServerPlayer p,int stage) {
        if (stage<=0) return;
        double severity=Math.min(stage,100)/100.0;
        reduceWith(p,Attributes.MAX_HEALTH,PENALTY,"xgeneration.cancer",.5*severity);
        reduceWith(p,Attributes.MOVEMENT_SPEED,PENALTY,"xgeneration.cancer",.3*severity);
        reduceWith(p,Attributes.ATTACK_DAMAGE,PENALTY,"xgeneration.cancer",.4*severity);
        if (p.getHealth()>p.getMaxHealth()) p.setHealth(p.getMaxHealth());
    }

    private static void reduceWith(ServerPlayer p,Attribute attribute,UUID id,String name,double amount) {
        var value=p.getAttribute(attribute);
        if (value==null) return;
        value.removeModifier(id);
        value.addTransientModifier(new AttributeModifier(id,name,-amount,AttributeModifier.Operation.MULTIPLY_TOTAL));
    }
}
