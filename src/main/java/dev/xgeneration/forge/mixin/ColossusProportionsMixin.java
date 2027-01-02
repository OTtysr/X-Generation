package dev.xgeneration.forge.mixin;

import dev.xgeneration.colossus.Colossus;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
abstract class ColossusProportionsMixin {
    @Unique private float[][] xgeneration$prior;
    @Unique private boolean[] xgeneration$oldSkip;
    @Unique private dev.xgeneration.nightcrawler.NightcrawlerWallPose.Offsets xgeneration$nightPose;
    @Unique private dev.xgeneration.beast.BeastActionPose.Offsets xgeneration$beastPose;
    @Unique private dev.xgeneration.beast.BeastSilhouette.Fit xgeneration$beastSilhouette;
    @Unique private dev.xgeneration.feral.FangBodyFit.Fit xgeneration$fangFit;
    @Unique private ModelPart[] xgeneration$steelParts(){
        PlayerModel<?> m=(PlayerModel<?>)(Object)this;
        return new ModelPart[]{m.head,m.hat,m.body,m.jacket,m.rightArm,m.rightSleeve,m.leftArm,m.leftSleeve,m.rightLeg,m.rightPants,m.leftLeg,m.leftPants};
    }
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void xgeneration$solarFireArms(LivingEntity e,float a,float b,float c,float d,float f,CallbackInfo ci){
        if(e instanceof net.minecraft.client.player.AbstractClientPlayer p)
            dev.xgeneration.sunspot.SunspotFlightPose.applyModelPose((PlayerModel<?>)(Object)this,p);
        dev.xgeneration.sunspot.SolarFireClient.applySprayPose((PlayerModel<?>)(Object)this,e);
        dev.xgeneration.sunspot.SolarCombatClient.applyModelPose((PlayerModel<?>)(Object)this,e);
    }
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("HEAD"))
    private void xgeneration$restoreForm(LivingEntity e,float a,float b,float c,float d,float f,CallbackInfo ci){
        if(xgeneration$fangFit!=null){xgeneration$fangFit.restore();xgeneration$fangFit=null;}
        dev.xgeneration.sunspot.SolarCombatClient.resetPivots((PlayerModel<?>)(Object)this);
        if(xgeneration$beastSilhouette!=null){xgeneration$beastSilhouette.restore();xgeneration$beastSilhouette=null;}
        if(xgeneration$beastPose!=null){xgeneration$beastPose.restore();xgeneration$beastPose=null;}
        if(xgeneration$nightPose!=null){xgeneration$nightPose.restore();xgeneration$nightPose=null;}
        if(xgeneration$oldSkip!=null){
            var old=xgeneration$steelParts();
            for(int i=2;i<old.length;i++)old[i].skipDraw=xgeneration$oldSkip[i];
            xgeneration$oldSkip=null;
        }
        if(xgeneration$prior==null)return;
        var parts=xgeneration$steelParts();
        for(int i=0;i<parts.length;i++){
            var p=parts[i];float[] old=xgeneration$prior[i];
            p.x=old[0];p.y=old[1];p.z=old[2];p.xScale=old[3];p.yScale=old[4];p.zScale=old[5];
        }
        xgeneration$prior=null;
    }
    @Inject(method="setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V",at=@At("TAIL"))
    private void xgeneration$heavyForm(LivingEntity e,float a,float b,float c,float d,float f,CallbackInfo ci){
        if(!(e instanceof Player player))return;
        float amount=Colossus.form(player,net.minecraft.client.Minecraft.getInstance().getFrameTime());
        if(amount<=0){
            if(dev.xgeneration.feral.FangPhysique.appearance(player)){
                var model=(PlayerModel<?>)(Object)this;
                xgeneration$nightPose=dev.xgeneration.nightcrawler.NightcrawlerWallPose.apply(model,player);
                // The R6 bridge accepts only unscaled native anchors. Third-person fit now
                // happens after the engine pose is applied, before the body and equipment draw.
                if(dev.xgeneration.feral.WolverineHandRenderScope.active())
                    xgeneration$fangFit=dev.xgeneration.feral.FangBodyFit.apply(model,player);
                return;
            }
            xgeneration$beastPose=dev.xgeneration.beast.BeastActionPose.apply((PlayerModel<?>)(Object)this,player);
            if(dev.xgeneration.beast.Beast.appearance(player)&&!player.isInvisible()){
                var model=(PlayerModel<?>)(Object)this;
                xgeneration$beastSilhouette=dev.xgeneration.beast.BeastSilhouette.apply(model,player);
                var chest=player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
                var leggings=player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS);
                boolean coat=dev.xgeneration.beast.BeastSuits.is(chest,dev.xgeneration.beast.BeastSuits.Style.LAB_COAT);
                boolean xSuit=dev.xgeneration.beast.BeastSuits.is(chest,dev.xgeneration.beast.BeastSuits.Style.X_SUIT);
                boolean torso=chest.isEmpty()||coat||xSuit;
                boolean arms=chest.isEmpty()||coat||xSuit
                    ||dev.xgeneration.beast.BeastSilhouette.vanillaOpenArms(chest);
                boolean legs=leggings.isEmpty()||dev.xgeneration.beast.BeastSuits.is(leggings,dev.xgeneration.beast.BeastSuits.Style.X_SUIT)
                    ||dev.xgeneration.beast.BeastSuits.is(leggings,dev.xgeneration.beast.BeastSuits.Style.FIELD_TROUSERS);
                var fitted=xgeneration$steelParts();
                xgeneration$oldSkip=new boolean[fitted.length];
                for(int k=2;k<fitted.length;k++){
                    xgeneration$oldSkip[k]=fitted[k].skipDraw;
                    if(k<4?torso:k<8?arms:legs)fitted[k].skipDraw=true;
                }
            } else {
                xgeneration$beastSilhouette=dev.xgeneration.beast.BeastSilhouette.applyHuman((PlayerModel<?>)(Object)this,player);
                xgeneration$nightPose=dev.xgeneration.nightcrawler.NightcrawlerWallPose.apply((PlayerModel<?>)(Object)this,player);
            }
            return;
        }
        var chest=player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST);
        if(amount>.20f&&!player.isInvisible()){
            boolean fittedTorso=chest.isEmpty()||chest.getItem() instanceof dev.xgeneration.colossus.ColossusSuits.Piece;
            boolean fittedHips=player.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.LEGS).isEmpty();
            if(fittedTorso||fittedHips){
                var fitted=xgeneration$steelParts();
                xgeneration$oldSkip=new boolean[fitted.length];
                for(int k=2;k<fitted.length;k++){
                    xgeneration$oldSkip[k]=fitted[k].skipDraw;
                    if(k<8?fittedTorso:fittedHips)fitted[k].skipDraw=true;
                }
            }
        }
        dev.xgeneration.colossus.ColossusStompPose.apply((PlayerModel<?>)(Object)this,player);
        dev.xgeneration.colossus.ColossusClient.animatePunch((PlayerModel<?>)(Object)this,player);
        dev.xgeneration.colossus.ColossusClient.animateGuard((PlayerModel<?>)(Object)this,player);

        var parts=xgeneration$steelParts();
        xgeneration$prior=new float[parts.length][];
        for(int i=0;i<parts.length;i++){
            var p=parts[i];
            xgeneration$prior[i]=new float[]{p.x,p.y,p.z,p.xScale,p.yScale,p.zScale};
            if(i<2){
                // Restore part of the head volume that the taller steel body used to dwarf.
                p.xScale*=(1+.075f*amount)/Colossus.scaleAt(Colossus.WIDTH,amount);
                p.zScale*=(1+.075f*amount)/Colossus.scaleAt(Colossus.WIDTH,amount);
                p.yScale*=(1+.13f*amount)/Colossus.scaleAt(Colossus.HEIGHT,amount);
            }else if(i<4){
                p.xScale*=1+.075f*amount;
                p.zScale*=1+.10f*amount;
                p.yScale*=1+.035f*amount;
            }else if(i<8){
                p.x+=(i<6?-.25f:.25f)*amount;
                p.xScale*=1+.075f*amount;
                p.zScale*=1+.115f*amount;
            }else{
                // Length gained in the torso is taken from the top of the legs; feet stay on the ground.
                p.y+=.42f*amount;
                p.yScale*=1-.035f*amount;
                p.x+=(i<10?-.13f:.13f)*amount;
                p.xScale*=1-.018f*amount;
                p.zScale*=1+.075f*amount;
            }
        }
        dev.xgeneration.colossus.ColossusClient.animateCharge((PlayerModel<?>)(Object)this,player);
    }
}
