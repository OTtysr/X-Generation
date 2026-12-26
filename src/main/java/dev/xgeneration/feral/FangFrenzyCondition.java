package dev.xgeneration.feral;

import com.google.gson.JsonObject;
import net.minecraft.server.level.ServerPlayer;
import net.threetag.palladium.condition.ActionCondition;
import net.threetag.palladium.condition.Condition;
import net.threetag.palladium.condition.ConditionSerializer;
import net.threetag.palladium.power.ability.AbilityConfiguration;
import net.threetag.palladium.power.ability.AbilityInstance;
import net.threetag.palladium.util.context.DataContext;
import net.threetag.palladium.util.context.DataContextType;

/** Native action binding with a server-validated initial press and an active countdown. */
final class FangFrenzyCondition extends ActionCondition {
    FangFrenzyCondition(){
        super(0,AbilityConfiguration.KeyType.KEY_BIND,false,true);
    }

    @Override public boolean active(DataContext context){
        AbilityInstance entry=context.get(DataContextType.ABILITY);
        if(!(context.getLivingEntity() instanceof ServerPlayer player) || entry==null || !"berserk".equals(entry.id))return false;
        return FangFrenzy.active(player) || entry.keyPressed && FangFrenzy.canActivate(player);
    }

    @Override public ConditionSerializer getSerializer(){
        return FeralAbility.FANG_FRENZY_ACTION.get();
    }

    static final class Serializer extends ActionCondition.Serializer {
        @Override public Condition make(JsonObject json){return new FangFrenzyCondition();}
        @Override public String getDocumentationDescription(){
            return "Activates Fang frenzy only when the server accepts its energy cost and cooldown.";
        }
    }
}
