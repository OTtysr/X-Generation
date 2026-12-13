package dev.xgeneration.phoenix;

import com.google.gson.JsonObject;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.threetag.palladium.documentation.JsonDocumentationBuilder;
import net.threetag.palladium.util.context.DataContext;
import net.threetag.palladium.util.icon.IIcon;
import net.threetag.palladium.util.icon.IconSerializer;

/** Wraps the existing item icon, so the digits follow Palladium's positioning and pages. */
record PhoenixCooldownIcon(IIcon base) implements IIcon {
    private static final DeferredRegister<IconSerializer> REG=DeferredRegister.create(
        IconSerializer.REGISTRY.getRegistryKey(),XGeneration.ID);
    private static final Serializer CODEC=new Serializer();
    static void register(IEventBus bus){
        REG.register("phoenix_cooldown",()->CODEC);
        REG.register(bus);
    }
    @Override public IconSerializer<PhoenixCooldownIcon> getSerializer(){return CODEC;}

    @OnlyIn(Dist.CLIENT)
    @Override public void draw(Minecraft mc,GuiGraphics g,DataContext context,int x,int y,int width,int height){
        base.draw(mc,g,context,x,y,width,height);
        var i=context.getAbility();
        if(i==null||mc.screen!=null||context.getLivingEntity()!=mc.player||i.cooldown<=0||i.maxCooldown<=0)return;
        var text=Integer.toString((i.cooldown+19)/20);
        var pose=g.pose();pose.pushPose();
        try{
            // Above the item render, centered high enough to keep the key label visible below.
            pose.translate(x+width*.50,y+height*.30,300);
            float scale=.85f;
            pose.scale(scale,scale,1);
            int half=(mc.font.width(text)+1)/2;
            g.fill(-half-2,-2,half+2,9,0xC8151820);
            g.drawString(mc.font,text,-half,0,0xFFF3F6FF,true);
        }finally{pose.popPose();}
    }

    private static final class Serializer extends IconSerializer<PhoenixCooldownIcon>{
        @Override public PhoenixCooldownIcon fromJSON(JsonObject json){
            return new PhoenixCooldownIcon(IconSerializer.parseJSON(json.get("base")));
        }
        @Override public PhoenixCooldownIcon fromNBT(CompoundTag tag){
            return new PhoenixCooldownIcon(IconSerializer.parseNBT(tag.getCompound("base")));
        }
        @Override public JsonObject toJSON(PhoenixCooldownIcon icon){
            var json=new JsonObject();json.add("base",IconSerializer.serializeJSON(icon.base));return json;
        }
        @Override public CompoundTag toNBT(PhoenixCooldownIcon icon){
            var tag=new CompoundTag();tag.put("base",IconSerializer.serializeNBT(icon.base));return tag;
        }
        @Override public void generateDocumentation(JsonDocumentationBuilder docs){
            docs.setTitle("Phoenix Cooldown Icon").setDescription("An ordinary icon with the current ability cooldown in seconds.");
        }
    }
}
