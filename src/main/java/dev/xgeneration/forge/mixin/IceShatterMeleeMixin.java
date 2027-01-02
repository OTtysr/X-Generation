package dev.xgeneration.forge.mixin;

import dev.xgeneration.feral.FangCombat;
import dev.xgeneration.feral.FangClawRecovery;
import dev.xgeneration.feral.FangFrenzy;
import dev.xgeneration.feral.FangProgression;
import dev.xgeneration.feral.FeralClawSweep;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Unique;
import dev.xgeneration.iceman.IceShatter;
import dev.xgeneration.iceman.IceHumanFist;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class IceShatterMeleeMixin implements FeralClawSweep.AirAccess {
    @Unique private int xgeneration$clawCount;
    @Unique private DamageSource xgeneration$lastClaw;
    @Unique private float xgeneration$actualCharge;

    @Redirect(method="attack(Lnet/minecraft/world/entity/Entity;)V", at=@At(value="INVOKE",
            target="Lnet/minecraft/world/entity/player/Player;getAttackStrengthScale(F)F"))
    private float xgeneration$clawStrength(Player player, float partial) {
        float charge=player.getAttackStrengthScale(partial);
        xgeneration$actualCharge=charge;
        if(!FangCombat.canSlash(player))return charge;
        xgeneration$prepareFang(player,charge);
        return xgeneration$clawCount<FangProgression.comboLimit(player)?1:charge;
    }

    @Unique private void xgeneration$prepareFang(Player player,float charge){
        int limit=FangProgression.comboLimit(player);
        if(charge>=1){
            xgeneration$clawCount=0;
            xgeneration$lastClaw=null;
        }
        if(charge>=1||xgeneration$clawCount>=limit)FangClawRecovery.update(player,xgeneration$clawCount>=limit);
    }

    @Unique private void xgeneration$advanceFang(Player actor,DamageSource source){
        int limit=FangProgression.comboLimit(actor);
        xgeneration$clawCount++;
        if(xgeneration$clawCount==limit&&actor instanceof ServerPlayer owner)FangClawRecovery.update(owner,true);
        xgeneration$lastClaw=xgeneration$clawCount<limit?source:null;
    }

    @Redirect(method="attack(Lnet/minecraft/world/entity/Entity;)V",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private boolean xgeneration$shatterPrimaryMelee(Entity target,DamageSource source,float amount) {
        Player actor=(Player)(Object)this;
        boolean fang=FangCombat.canSlash(actor),chain=fang&&xgeneration$clawCount<FangProgression.comboLimit(actor)&&target instanceof LivingEntity;
        var preceding=chain?xgeneration$lastClaw:null;
        var server=actor instanceof ServerPlayer p?p:null;
        FeralClawSweep.Swing swing=null;
        if(server!=null&&target instanceof LivingEntity&&FeralClawSweep.eligible(server)){
            // A validated MISS and an entity packet cannot both deal a second claw hit in the same tick.
            if(FeralClawSweep.airAlready(server))return false;
            swing=FeralClawSweep.beginPrimary(server,fang?chain:xgeneration$actualCharge>=.9f);
        }

        // This is still the native, full-damage primary; keep the existing Fang chain and Iceman hook.
        boolean hit;
        if(chain){
            var victim=(LivingEntity)target;
            hit=FeralClawSweep.chainHit(victim,preceding,()->FangFrenzy.primaryHit(actor,victim,source,
                    ()->victim.hurt(source,amount)));
        }else hit=FangFrenzy.primaryHit(actor,target,source,()->IceShatter.primaryMelee(actor,target,source,amount));

        if(hit&&swing!=null&&swing.reach()>0)
            FeralClawSweep.followUp(server,swing,target,source,preceding,chain?1:xgeneration$actualCharge);
        // Multiple hurt calls on this swing are still only one combo step.
        if(hit&&chain)xgeneration$advanceFang(actor,source);
        return hit;
    }

    @Override public void xgeneration$airClawSweep(){
        if(!((Object)this instanceof ServerPlayer p)||!FeralClawSweep.eligible(p))return;
        boolean fang=FangCombat.canSlash(p);
        float charge=p.getAttackStrengthScale(.5f);
        if(fang)xgeneration$prepareFang(p,charge);
        boolean chain=fang&&xgeneration$clawCount<FangProgression.comboLimit(p);
        var swing=FeralClawSweep.beginAir(p,fang?chain:charge>=.9f);
        if(swing==null)return;
        p.resetAttackStrengthTicker();
        if(swing.reach()<=0)return;
        var source=p.damageSources().playerAttack(p);
        boolean hit=FeralClawSweep.airHit(p,swing,source,chain?xgeneration$lastClaw:null,chain?1:charge);
        if(hit&&chain)xgeneration$advanceFang(p,source);
    }

    @Inject(method="attack(Lnet/minecraft/world/entity/Entity;)V",at=@At("RETURN"))
    private void xgeneration$iceFistAfterVanillaKnock(Entity target,CallbackInfo callback) {
        IceHumanFist.finish((Player)(Object)this,target);
    }
}