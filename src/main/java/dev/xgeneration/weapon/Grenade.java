package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.GrenadeClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.stats.Stats;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * 镀铬破片手雷：右键拔环蓄力并在前挥出手瞬间同步抛出独立投掷物实体
 * （双端预测抛物线/反弹/滚动/引信爆炸），冷却 0.9 秒，可堆叠 16。
 */
public final class Grenade {
    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(net.minecraft.core.registries.Registries.ITEM, XGeneration.ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("frag_grenade", FragGrenadeItem::new);
    public static final RegistryObject<EntityType<GrenadeEntity>> ENTITY = ENTITIES.register("frag_grenade",
        () -> EntityType.Builder.<GrenadeEntity>of(GrenadeEntity::new, MobCategory.MISC)
            .sized(0.4F, 0.4F)
            .clientTrackingRange(8)
            .updateInterval(1)
            .setShouldReceiveVelocityUpdates(true)
            .build("frag_grenade"));

    /** 服务端待出手队列：键为玩家 UUID，值为应实际抛出手雷的服务端游戏刻（与动画前挥出手帧对齐）。 */
    private static final Map<UUID, PendingThrow> PENDING_THROWS = new ConcurrentHashMap<>();

    private record PendingThrow(long releaseTick, InteractionHand hand) {}

    private Grenade() {
    }

    /** 注册物品、投掷物实体类型与服务端出手驱动事件（主模组构造期间）。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        ENTITIES.register(modBus);
        MinecraftForge.EVENT_BUS.register(GrenadeEvents.class);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GrenadeClient.register(modBus));
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    private static void spawnThrownGrenade(ServerPlayer player, InteractionHand hand) {
        Level level = player.level();
        Vec3 look = player.getLookAngle();
        boolean rightSide = (player.getMainArm() == net.minecraft.world.entity.HumanoidArm.RIGHT)
            == (hand == InteractionHand.MAIN_HAND);
        Vec3 spawn = WeaponMuzzle.worldMuzzle(player, 0.52, rightSide ? 0.24 : -0.24, -0.06);
        GrenadeEntity entity = new GrenadeEntity(ENTITY.get(), level);
        entity.setOwner(player);
        entity.setPos(spawn.x, spawn.y, spawn.z);
        entity.launch(look, player.getDeltaMovement());
        level.addFreshEntity(entity);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.SNOWBALL_THROW, SoundSource.PLAYERS, 0.78F, 1.08F);
    }

    /** 物品本体：右键拔环并预约前挥出手，禁用同类堆叠变动引起的重举抖动。 */
    public static final class FragGrenadeItem extends Item {
        private FragGrenadeItem() {
            super(new Item.Properties().stacksTo(GrenadeFeel.MAX_STACK).rarity(Rarity.UNCOMMON));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(GrenadeClient.extension()));
        }

        @Override
        public boolean shouldCauseReequipAnimation(ItemStack oldStack, ItemStack newStack, boolean slotChanged) {
            if (!slotChanged && oldStack.is(this) && newStack.is(this)) {
                return false;
            }
            return super.shouldCauseReequipAnimation(oldStack, newStack, slotChanged);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player.getCooldowns().isOnCooldown(this)) {
                return InteractionResultHolder.fail(stack);
            }
            if (level.isClientSide) {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> GrenadeClient::onThrow);
                return InteractionResultHolder.consume(stack);
            }
            if (player instanceof ServerPlayer serverPlayer) {
                if (PENDING_THROWS.containsKey(serverPlayer.getUUID())) {
                    return InteractionResultHolder.fail(stack);
                }
                level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.52F, 1.85F);
                PENDING_THROWS.put(
                    serverPlayer.getUUID(),
                    new PendingThrow(level.getGameTime() + GrenadeFeel.THROW_WINDUP_END, hand));
                if (!player.getAbilities().instabuild) {
                    stack.shrink(1);
                }
                player.getCooldowns().addCooldown(this, GrenadeFeel.THROW_COOLDOWN_TICKS);
                player.awardStat(Stats.ITEM_USED.get(this));
            }
            return InteractionResultHolder.consume(stack);
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.frag_grenade.desc"));
        }
    }

    /** 服务端每刻检查并完成到点的手雷出手，死亡/离场/切维度时清理队列。 */
    public static final class GrenadeEvents {
        private GrenadeEvents() {}

        @SubscribeEvent
        public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
            if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
            PendingThrow pending = PENDING_THROWS.get(player.getUUID());
            if (pending == null) return;
            if (!player.isAlive() || player.isSpectator()) {
                PENDING_THROWS.remove(player.getUUID(), pending);
                return;
            }
            if (player.level().getGameTime() >= pending.releaseTick()) {
                PENDING_THROWS.remove(player.getUUID(), pending);
                spawnThrownGrenade(player, pending.hand());
            }
        }

        @SubscribeEvent
        public static void onDeath(LivingDeathEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) PENDING_THROWS.remove(player.getUUID());
        }

        @SubscribeEvent
        public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) PENDING_THROWS.remove(player.getUUID());
        }

        @SubscribeEvent
        public static void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) PENDING_THROWS.remove(player.getUUID());
        }
    }
}
