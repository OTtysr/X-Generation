package dev.xgeneration;

import dev.xgeneration.hulk.JuggernautSuits;
import dev.xgeneration.magneto.MagnetoSuits;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * 跨角色共享的防心灵感应头盔判定工具。
 *
 * <p>统一识别万磁王全套头盔、红坦克全套头盔以及兼容的磁屏头盔注册 ID，
 * 供琴·葛蕾及其他心灵感应角色共同复用，避免各自维护硬编码白名单。
 */
public final class PsychicShield {
    private PsychicShield() {}

    /**
     * 判断生物头部是否佩戴了可免疫心灵感应/精神干扰的防心灵头盔。
     *
     * @param entity 待检测的生物，可为 {@code null}
     * @return 佩戴防心灵头盔时返回 {@code true}
     */
    public static boolean isMindShielded(LivingEntity entity) {
        if (entity == null) {
            return false;
        }
        ItemStack head = entity.getItemBySlot(EquipmentSlot.HEAD);
        if (head.isEmpty()) {
            return false;
        }
        Item item = head.getItem();
        if (item instanceof MagnetoSuits.Piece piece && piece.getType() == ArmorItem.Type.HELMET) {
            return true;
        }
        if (item instanceof JuggernautSuits.Piece piece && piece.getType() == ArmorItem.Type.HELMET) {
            return true;
        }
        return isMindShieldHelmetId(ForgeRegistries.ITEMS.getKey(item));
    }

    /**
     * 纯物品注册 ID 判定辅助（供兼容兜底与离线单元测试复用）。
     */
    public static boolean isMindShieldHelmetId(ResourceLocation id) {
        if (id == null) {
            return false;
        }
        String ns = id.getNamespace();
        String path = id.getPath();
        if ("xgeneration".equals(ns)) {
            return "magneto_head".equals(path)
                    || (path.startsWith("magneto_suit_") && path.endsWith("_helmet"))
                    || (path.startsWith("juggernaut_") && path.endsWith("_helmet"));
        }
        if ("supervillains".equals(ns)) {
            return "magneto_head".equals(path) || "juggernaut_helmet".equals(path);
        }
        return false;
    }
}
