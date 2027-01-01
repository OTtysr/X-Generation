package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.GrenadeClient;
import java.util.List;
import net.minecraft.network.chat.Component;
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
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * 镀铬破片手雷：右键投掷独立投掷物实体（抛物线/反弹/引信爆炸），冷却 0.9 秒，可堆叠 16。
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
            .updateInterval(2)
            .build("frag_grenade"));

    private Grenade() {
    }

    /** 注册物品与投掷物实体类型（主模组构造期间）。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        ENTITIES.register(modBus);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GrenadeClient.register(modBus));
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    /** 物品本体：右键投掷、冷却与提示。 */
    public static final class FragGrenadeItem extends Item {
        private FragGrenadeItem() {
            super(new Item.Properties().stacksTo(GrenadeFeel.MAX_STACK).rarity(Rarity.UNCOMMON));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(GrenadeClient.extension()));
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (player.getCooldowns().isOnCooldown(this)) {
                return InteractionResultHolder.fail(stack);
            }
            if (level.isClientSide) {
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> GrenadeClient::onThrow);
                return InteractionResultHolder.success(stack);
            }
            Vec3 look = player.getLookAngle();
            Vec3 spawn = player.getEyePosition().add(look.scale(0.35)).add(0.0, -0.18, 0.0);
            GrenadeEntity entity = new GrenadeEntity(ENTITY.get(), level);
            entity.setOwner(player);
            entity.setPos(spawn.x, spawn.y, spawn.z);
            entity.launch(look);
            level.addFreshEntity(entity);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.SNOWBALL_THROW, SoundSource.PLAYERS, 0.75F, 1.15F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 1.8F);
            if (!player.getAbilities().instabuild) {
                stack.shrink(1);
            }
            player.getCooldowns().addCooldown(this, GrenadeFeel.THROW_COOLDOWN_TICKS);
            player.awardStat(Stats.ITEM_USED.get(this));
            return InteractionResultHolder.success(stack);
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.frag_grenade.desc"));
        }
    }
}
