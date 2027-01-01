package dev.xgeneration.hulk;

import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.client.CrimsonRubyClient;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.SuperpowerUtil;

/**
 * 邪神红宝石：背包中持有该物品即获得红坦克（伽马）能力，失去即移除。
 */
public final class CrimsonRuby {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("crimson_ruby", RubyItem::new);

    private CrimsonRuby() {
    }

    public static void register(IEventBus modBus) {
        ITEMS.register(modBus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(CrimsonRuby::onPlayerTick);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(CrimsonRuby::onPlayerLoggedIn);
    }

    /** 背包（含快捷栏与副手）中是否存在邪神红宝石。 */
    public static boolean inInventory(net.minecraft.world.entity.player.Player player) {
        var inventory = player.getInventory();
        if (inventory == null) return false;
        for (ItemStack stack : inventory.items) {
            if (stack.is(ITEM.get())) return true;
        }
        return inventory.offhand.stream().anyMatch(stack -> stack.is(ITEM.get()));
    }

    /** 服务端按背包宝石状态同步红坦克超能力，并清理不合规的专属装备。 */
    public static void syncPower(net.minecraft.server.level.ServerPlayer player) {
        boolean has = inInventory(player);
        boolean powered = SuperpowerUtil.hasSuperpower(player, GammaPower.POWER_ID);
        if (has && !powered) {
            SuperpowerUtil.addSuperpower(player, GammaPower.POWER_ID);
        } else if (!has && powered) {
            SuperpowerUtil.removeSuperpower(player, GammaPower.POWER_ID);
        }
        JuggernautSuits.enforceRestriction(player);
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof net.minecraft.server.level.ServerPlayer player)) {
            return;
        }
        syncPower(player);
    }

    private static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer player) {
            syncPower(player);
        }
    }

    public static final class RubyItem extends Item {
        private RubyItem() {
            super(new Item.Properties().stacksTo(1));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(CrimsonRubyClient.extension()));
        }
    }
}
