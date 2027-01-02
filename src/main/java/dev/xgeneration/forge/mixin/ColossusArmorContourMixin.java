package dev.xgeneration.forge.mixin;

import dev.xgeneration.colossus.Colossus;
import dev.xgeneration.colossus.ColossusAutoArmor;
import dev.xgeneration.colossus.ColossusSuits;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(HumanoidArmorLayer.class)
abstract class ColossusArmorContourMixin {
    @Inject(method="getArmorModelHook",at=@At("RETURN"),cancellable=true,remap=false)
    private void xgeneration$contourChestplate(LivingEntity wearer,ItemStack stack,EquipmentSlot slot,HumanoidModel<?> fallback,CallbackInfoReturnable<Model> ci){
        if(stack.getItem() instanceof dev.xgeneration.hulk.JuggernautSuits.Piece)return;
        if(!(wearer instanceof Player p)||!(ci.getReturnValue() instanceof HumanoidModel<?> model))return;
        if(dev.xgeneration.feral.FangPhysique.appearance(p)){
            Model fitted=dev.xgeneration.feral.FangArmorFit.fit(model,fallback,slot);
            if(fitted!=model)ci.setReturnValue(fitted);
            return;
        }
        float gamma=dev.xgeneration.hulk.client.GammaBodyClient.armorFactor(p);
        if(gamma>0f){
            // His head is still the wearer's real 8x8 skin head. The native helmet already
            // tracks this animated anchor, including the hat layer and custom visors.
            if(slot!=EquipmentSlot.HEAD)ci.setReturnValue(ColossusAutoArmor.forJuggernaut(model,p,gamma));
            return;
        }
        float blend=Colossus.form(p,Minecraft.getInstance().getFrameTime());
        if(blend<=0&&dev.xgeneration.beast.Beast.appearance(p)&&!p.isInvisible()){
            // Headgear follows the fitted head transform without warping visors or masks.
            if(slot==EquipmentSlot.CHEST||slot==EquipmentSlot.LEGS||slot==EquipmentSlot.FEET)
                ci.setReturnValue(ColossusAutoArmor.forBeast(model,p));
            return;
        }
        if(slot!=EquipmentSlot.CHEST||stack.getItem() instanceof ColossusSuits.Piece)return;
        if(blend>.20f)ci.setReturnValue(new ColossusAutoArmor(model,(blend-.20f)/.80f,p,stack.getItem()));
    }
}
