package dev.xgeneration.sunspot;

import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.util.context.DataContext;

/** Native Powers unlock state is evaluated by the server and synced by Palladium. */
final class SolarMasteryCondition extends Condition {
    @Override public boolean active(DataContext context) {
        return context.getPlayer() instanceof ServerPlayer player && SolarFire.mastered(player);
    }
    @Override public ConditionSerializer getSerializer() { return SolarFire.MASTERY.get(); }

    static final class Serializer extends ConditionSerializer {
        @Override public Condition make(JsonObject json) { return new SolarMasteryCondition(); }
        @Override public String getDocumentationDescription() { return "Requires level two of Sunspot's solar training."; }
    }
}
