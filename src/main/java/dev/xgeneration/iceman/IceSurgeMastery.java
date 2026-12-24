package dev.xgeneration.iceman;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.util.context.DataContext;

/** Server-owned mastery condition for the native third skill slot. */
final class IceSurgeMastery extends Condition {
    private static final DeferredRegister<ConditionSerializer> CONDITIONS =
        DeferredRegister.create(ConditionSerializer.REGISTRY.getRegistryKey(), XGeneration.ID);
    private static final RegistryObject<ConditionSerializer> MASTERY =
        CONDITIONS.register("iceman_mastered", Serializer::new);

    static void register(IEventBus bus) { CONDITIONS.register(bus); }

    @Override public boolean active(DataContext context) {
        return context.getPlayer() instanceof ServerPlayer p && Iceman.level(p) >= 2;
    }

    @Override public ConditionSerializer getSerializer() { return MASTERY.get(); }

    private static final class Serializer extends ConditionSerializer {
        @Override public Condition make(JsonObject json) { return new IceSurgeMastery(); }
        @Override public String getDocumentationDescription() {
            return "Unlocks Iceman's third ability at level two.";
        }
    }
}
