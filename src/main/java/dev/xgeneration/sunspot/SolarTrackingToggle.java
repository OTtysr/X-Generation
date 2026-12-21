package dev.xgeneration.sunspot;

import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.condition.ToggleCondition;
import net.threetag.palladium.power.IPowerHolder;
import net.threetag.palladium.power.Power;
import net.threetag.palladium.power.ability.AbilityConfiguration;
import net.threetag.palladium.power.ability.AbilityInstance;

final class SolarTrackingToggle extends ToggleCondition {
    SolarTrackingToggle(){super(0,AbilityConfiguration.KeyType.KEY_BIND,false,true);}
    @Override public void onKeyPressed(LivingEntity entity,AbilityInstance ability,Power power,IPowerHolder holder){
        if(entity.isShiftKeyDown()){
            if(entity instanceof ServerPlayer p)SolarFire.toggleTracking(p);
            return;
        }
        super.onKeyPressed(entity,ability,power,holder);
    }
    @Override public ConditionSerializer getSerializer(){return SolarFire.TOGGLE.get();}
    static final class Serializer extends ToggleCondition.Serializer {
        @Override public Condition make(JsonObject json){return new SolarTrackingToggle();}
        @Override public String getDocumentationDescription(){return "Toggle Black Form, or toggle tracking when sneaking.";}
    }
}
