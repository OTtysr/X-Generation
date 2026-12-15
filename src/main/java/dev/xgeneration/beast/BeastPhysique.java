package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class BeastPhysique {
    // Forge adds this attribute to the vanilla 0.6-block player step.
    private static final AttributeModifier STEP = new AttributeModifier(
        UUID.fromString("fb770be4-26bc-41ad-b54e-57f79466fd70"), "Beast stride",
        0.15D, AttributeModifier.Operation.ADDITION);
    private static final AttributeModifier BRACE = new AttributeModifier(
        UUID.fromString("79c476e5-b055-47d8-ae1a-d6dde51be1fe"), "Beast stability",
        0.20D, AttributeModifier.Operation.ADDITION);

    private BeastPhysique() {}

    @SubscribeEvent
    public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        boolean active = player.isAlive() && !player.isSpectator() && Beast.powered(player);
        sync(player.getAttribute(ForgeMod.STEP_HEIGHT_ADDITION.get()), STEP, active);
        sync(player.getAttribute(Attributes.KNOCKBACK_RESISTANCE), BRACE, active);
    }

    private static void sync(AttributeInstance attribute, AttributeModifier modifier, boolean active) {
        if (attribute == null || attribute.hasModifier(modifier) == active) return;
        if (active) attribute.addTransientModifier(modifier);
        else attribute.removeModifier(modifier.getId());
    }
}