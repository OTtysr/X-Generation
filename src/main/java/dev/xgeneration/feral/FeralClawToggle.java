package dev.xgeneration.feral;

import com.google.gson.JsonObject;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.condition.ToggleCondition;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.Power;
import net.threetag.palladium.power.ability.AbilityConfiguration;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.context.DataContext;
import net.threetag.palladium.util.context.DataContextType;

final class FeralClawToggle extends ToggleCondition {
    FeralClawToggle() {
        super(0, AbilityConfiguration.KeyType.KEY_BIND, false, true);
    }

    @Override
    public void onKeyPressed(LivingEntity entity, AbilityInstance ability, Power power, IPowerHolder holder) {
        if (!ability.keyPressed && !entity.getMainHandItem().isEmpty()) {
            if (entity instanceof ServerPlayer player)
                player.displayClientMessage(Component.translatable("message.xgeneration.feral.empty_main_hand"), true);
            return;
        }
        super.onKeyPressed(entity, ability, power, holder);
    }

    @Override
    public boolean active(DataContext context) {
        if (context.get(DataContextType.ENTITY) instanceof LivingEntity entity && !entity.getMainHandItem().isEmpty()) {
            AbilityInstance ability = context.get(DataContextType.ABILITY);
            if (ability != null && !entity.level().isClientSide) ability.keyPressed = false;
            return false;
        }
        return super.active(context);
    }

    @Override
    public ConditionSerializer getSerializer() {
        return FeralAbility.CLAW_TOGGLE.get();
    }

    static final class Serializer extends ToggleCondition.Serializer {
        @Override
        public Condition make(JsonObject json) {
            return new FeralClawToggle();
        }

        @Override
        public String getDocumentationDescription() {
            return "Toggles feral claws; a held main-hand item blocks extension and retracts active claws.";
        }
    }
}
