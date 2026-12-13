package dev.xgeneration.apocalypse;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraftforge.common.ForgeMod;

import java.util.UUID;
import java.util.function.Supplier;

/**
 * Independent of the short-lived mind arena. Forge sends ENTITY_REACH (including
 * transient modifier UUIDs) both on tracking start and on changes. Using it as
 * the form flag avoids a second packet stream and entity-id caches on clients.
 * Leave normal collision and aim intact: transformation must be safe indoors.
 */
public final class ApocalypseGiantForm {
    private ApocalypseGiantForm() {}

    private record Bonus(Supplier<Attribute> attribute, UUID id, double amount) {
        Bonus(Supplier<Attribute> attribute, String id, double amount) {
            this(attribute, UUID.fromString(id), amount);
        }

        boolean present(Player p) {
            var instance = p.getAttribute(attribute.get());
            return instance != null && instance.getModifier(id) != null;
        }

        void apply(ServerPlayer p, boolean enable) {
            var instance = p.getAttribute(attribute.get());
            if (instance == null) return;
            if (!enable) {
                instance.removeModifier(id);
            } else if (instance.getModifier(id) == null) {
                instance.addTransientModifier(new AttributeModifier(id, "Apocalypse giant form",
                        amount, AttributeModifier.Operation.ADDITION));
            }
        }
    }

    private static final Bonus REACH = new Bonus(ForgeMod.ENTITY_REACH, "01ce4c6d-8ad3-51fe-a9e1-62676faec5de", 3);
    private static final Bonus HEALTH = new Bonus(() -> Attributes.MAX_HEALTH, "bd3aa2f1-c3a3-5d9e-a614-e3489a0e0897", 30);
    private static final Bonus[] BONUSES = {
            REACH, HEALTH,
            new Bonus(ForgeMod.BLOCK_REACH, "08a1ffc5-dee1-56e4-aca9-92a09cba5307", 2),
            new Bonus(() -> Attributes.ATTACK_DAMAGE, "c7c6b598-50f9-56b1-8945-99a6b1473d7e", 8),
            new Bonus(() -> Attributes.KNOCKBACK_RESISTANCE, "25e773bb-49cf-555b-b428-4b3c347630cd", .5),
            new Bonus(ForgeMod.STEP_HEIGHT_ADDITION, "ef6ca810-cced-514e-ace2-fa2cb14eadf1", .5)
    };

    public static boolean active(Player p) { return p != null && REACH.present(p); }
    public static boolean active(ServerPlayer p) { return active((Player) p); }

    static boolean activate(ServerPlayer p) {
        if (active(p)) {
            clear(p);
            p.displayClientMessage(Component.translatable("message.xgeneration.apocalypse.giant_off"), true);
            return true;
        }
        if (!p.isAlive() || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p)
                || p.getAttribute(ForgeMod.ENTITY_REACH.get()) == null) return false;
        change(p, true);
        p.displayClientMessage(Component.translatable("message.xgeneration.apocalypse.giant_on"), true);
        return true;
    }

    private static void change(ServerPlayer p, boolean enable) {
        // Preserve the health ratio in both directions. Toggling is not a heal.
        float before = p.getMaxHealth(), hp = p.getHealth();
        for (Bonus bonus : BONUSES) bonus.apply(p, enable);
        if (hp > 0 && before > 0 && before != p.getMaxHealth()) {
            p.setHealth((float) ((double) hp * p.getMaxHealth() / before));
        }
    }

    static void tick(ServerPlayer p) {
        if (active(p) && (!p.isAlive() || p.isRemoved() || p.isSpectator() || !Apocalypse.worn(p))) clear(p);
    }

    static void clear(ServerPlayer p) {
        if (active(p)) ApocalypseMindGiant.clear(p);
        change(p, false);
    }
}
