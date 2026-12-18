package dev.xgeneration.shadowcat;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.entity.living.LivingHurtEvent;

/** Small normal-body bonuses; phase traversal is never accelerated by the ground modifier. */
final class ShadowcatPhysique {
    static final UUID GROUND_SPEED=UUID.fromString("fc243fb5-a6f4-4756-ba19-5a7292b6bbce");
    static final UUID EXTRA_HEART=UUID.fromString("db98c2f2-3910-439c-9170-c55cf7bf8ac5");
    private static final double LEVEL_ONE_GROUND=.05, LEVEL_TWO_GROUND=.10, LEVEL_TWO_HEALTH=2;
    private static final float LEVEL_ONE_FALL=.80f, LEVEL_TWO_FALL=.65f;
    private ShadowcatPhysique(){}

    static void refresh(ServerPlayer p,boolean powered){
        int level=eligible(p,powered)?ShadowcatProgress.level(p):0;
        boolean grounded=level>0&&p.onGround()&&!Shadowcat.active(p)&&!p.isInWaterOrBubble()&&!p.isInLava()
            &&!p.onClimbable()&&!p.isPassenger()&&!p.isFallFlying()&&!p.getAbilities().flying;
        double stride=grounded?(level>=2?LEVEL_TWO_GROUND:LEVEL_ONE_GROUND):0;
        update(p.getAttribute(Attributes.MOVEMENT_SPEED),GROUND_SPEED,"Shadowcat ground agility",stride,
            AttributeModifier.Operation.MULTIPLY_TOTAL,false);

        // Vanilla restores saved attributes before reading Health. Persist only this
        // fixed-ID capacity so healing to 21–22 HP survives relog; refresh at login
        // and on the server tick immediately removes it if tier/power was lost.
        boolean changed=update(p.getAttribute(Attributes.MAX_HEALTH),EXTRA_HEART,"Shadowcat conditioning",
            level>=2?LEVEL_TWO_HEALTH:0,AttributeModifier.Operation.ADDITION,true);
        // Never refill as the power is gained/upgraded. On removal discard only the
        // extra points that no longer fit the new maximum; leave regular health alone.
        if(changed&&level<2&&p.getHealth()>p.getMaxHealth())p.setHealth(p.getMaxHealth());
    }

    private static boolean eligible(ServerPlayer p,boolean powered){
        return powered&&p.isAlive()&&!p.isRemoved()&&!p.isSpectator();
    }
    private static boolean update(AttributeInstance attribute,UUID uuid,String name,double amount,
                                  AttributeModifier.Operation operation,boolean permanent){
        if(attribute==null)return false;
        var previous=attribute.getModifier(uuid);
        if(previous==null&&amount==0)return false;
        if(previous!=null&&amount==previous.getAmount()&&operation==previous.getOperation())return false;
        if(previous!=null)attribute.removeModifier(uuid);
        if(amount!=0){
            var modifier=new AttributeModifier(uuid,name,amount,operation);
            if(permanent)attribute.addPermanentModifier(modifier);
            else attribute.addTransientModifier(modifier);
        }
        return true;
    }
    static void fall(LivingHurtEvent event){
        if(!(event.getEntity() instanceof ServerPlayer p)||!event.getSource().is(DamageTypes.FALL)||
           !eligible(p,Shadowcat.powered(p)))return;
        event.setAmount(event.getAmount()*(ShadowcatProgress.level(p)>=2?LEVEL_TWO_FALL:LEVEL_ONE_FALL));
    }
}
