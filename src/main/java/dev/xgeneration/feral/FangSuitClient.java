package dev.xgeneration.feral;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import java.io.Reader;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.util.BedrockModelUtil;

/** Authored, per-face Bedrock meshes on native humanoid anchors, matching their Blockbench projects. */
@Mod.EventBusSubscriber(modid=XGeneration.ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
public final class FangSuitClient {
    private record Fit(FangSuits.Style style,EquipmentSlot slot,boolean slim) {}
    private static final Map<FangSuits.Style,LayerDefinition> LAYERS=new EnumMap<>(FangSuits.Style.class);
    private static final Map<Fit,HumanoidModel<LivingEntity>> ARMOR=new HashMap<>(), HANDS=new HashMap<>();

    private FangSuitClient(){}

    private static boolean slim(Entity wearer){
        return wearer instanceof AbstractClientPlayer player && "slim".equals(player.getModelName());
    }

    @SubscribeEvent public static void registerReload(RegisterClientReloadListenersEvent event){
        event.registerReloadListener((ResourceManagerReloadListener)FangSuitClient::reload);
    }

    private static void reload(ResourceManager manager){
        LAYERS.clear();
        ARMOR.clear();
        HANDS.clear();
        for(var style:FangSuits.Style.values()){
            var file=XGeneration.id("geo/armor/fang/"+style.key+".geo.json");
            try(Reader reader=manager.openAsReader(file)){
                JsonObject geo=JsonParser.parseReader(reader).getAsJsonObject();
                adaptCoordinates(geo);
                LayerDefinition layer=BedrockModelUtil.parseAsLayerDefinition(geo);
                // Validate required subtrees on reload, never during the player's render pass.
                var test=layer.bakeRoot();
                test.getChild("body");
                test.getChild("right_arm");test.getChild("left_arm");
                test.getChild("right_leg").getChild("right_boot");
                test.getChild("left_leg").getChild("left_boot");
                if(manager.getResource(FangSuits.texture(style)).isEmpty())throw new IllegalArgumentException("Missing Fang suit atlas");
                LAYERS.put(style,layer);
            }catch(RuntimeException|java.io.IOException ex){
                LogUtils.getLogger().error("Cannot load Fang suit {}",file,ex);
            }
        }
    }

    private static void set(JsonArray a,int i,float value){
        a.set(i,new com.google.gson.JsonPrimitive(value));
    }

    private static void reverse(JsonObject obj,String key,int axis){
        if(obj.has(key)){
            JsonArray a=obj.getAsJsonArray(key);
            set(a,axis,-a.get(axis).getAsFloat());
        }
    }

    private static void adaptCoordinates(JsonObject geo){
        // Same authored Gecko/Blockbench convention as the existing Magneto outfits:
        // anatomical right arm +5 in the file, -5 on the native humanoid. Palladium converts Y.
        var bones=geo.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
        for(JsonElement element:bones){
            JsonObject bone=element.getAsJsonObject();
            reverse(bone,"pivot",0);
            reverse(bone,"rotation",1);reverse(bone,"rotation",2);
            if(!bone.has("cubes"))continue;
            for(JsonElement entry:bone.getAsJsonArray("cubes")){
                JsonObject cube=entry.getAsJsonObject();
                var origin=cube.getAsJsonArray("origin");
                set(origin,0,-origin.get(0).getAsFloat()-cube.getAsJsonArray("size").get(0).getAsFloat());
                reverse(cube,"pivot",0);
                reverse(cube,"rotation",1);reverse(cube,"rotation",2);
            }
        }
    }

    public static IClientItemExtensions extension(){
        return new IClientItemExtensions(){
            @Override public HumanoidModel<?> getHumanoidArmorModel(LivingEntity wearer,ItemStack stack,
                                                                      EquipmentSlot slot,HumanoidModel<?> original){
                if(!(stack.getItem() instanceof FangSuits.Piece piece) || piece.getEquipmentSlot()!=slot
                        || !LAYERS.containsKey(piece.style))return original;
                var model=ARMOR.computeIfAbsent(new Fit(piece.style,slot,slim(wearer)),FangSuitClient::bake);
                if(slot==EquipmentSlot.FEET){
                    // Standalone boots cover the optional pants skin layer. Reset both paths each render.
                    boolean barePants=wearer instanceof AbstractClientPlayer && wearer.getItemBySlot(EquipmentSlot.LEGS).isEmpty();
                    for(ModelPart leg:List.of(model.leftLeg,model.rightLeg)){
                        var shoe=leg.getChild("artwork");
                        shoe.xScale=barePants?1.185f:1.075f;
                        shoe.yScale=barePants?1.05f:1.026f;
                        shoe.zScale=barePants?1.145f:1.08f;
                        shoe.y=6f*(1f-shoe.yScale);
                    }
                }
                return model;
            }
        };
    }

    // The parent must be empty since Forge replaces its pose/scales from the wearer model.
    // Keep the modest clothing fit on the child so it survives that pose copy.
    private static ModelPart anchor(ModelPart artwork,float sx,float sy,float sz,float cx,float cy){
        artwork.setPos(cx*(1-sx),cy*(1-sy),0);
        artwork.xScale=sx;artwork.yScale=sy;artwork.zScale=sz;
        return new ModelPart(List.of(),Map.of("artwork",artwork));
    }

    private static ModelPart empty(){return new ModelPart(List.of(),Map.of());}

    private static HumanoidModel<LivingEntity> bake(Fit fit){
        var geo=LAYERS.get(fit.style()).bakeRoot();
        Map<String,ModelPart> parts=new HashMap<>();
        for(String key:List.of("head","hat","body","right_arm","left_arm","right_leg","left_leg"))parts.put(key,empty());
        if(fit.slot()==EquipmentSlot.CHEST){
            parts.put("body",anchor(geo.getChild("body"),1.027f,1.015f,1.04f,0,6));
            for(boolean right:new boolean[]{true,false}){
                String key=right?"right_arm":"left_arm";
                float width=fit.slim()?.75f:1f;
                var arm=geo.getChild(key);
                parts.put(key,anchor(arm,width*1.043f,1.015f,1.043f,right?-1:1,4));
                // Keep the inside edge at the shoulder on three-pixel (Alex/slim) arms.
                if(fit.slim())arm.x+=right?.5f:-.5f;
            }
        }else if(fit.slot()==EquipmentSlot.LEGS || fit.slot()==EquipmentSlot.FEET){
            for(boolean right:new boolean[]{true,false}){
                String key=right?"right_leg":"left_leg",shoe=right?"right_boot":"left_boot";
                var leg=geo.getChild(key);
                if(fit.slot()==EquipmentSlot.FEET){
                    // Boot retains its authored pivot relative to the native leg; no trousers in this pass.
                    leg=new ModelPart(List.of(),Map.of(shoe,leg.getChild(shoe)));
                    parts.put(key,anchor(leg,1.075f,1.026f,1.08f,0,6));
                }else{
                    leg.getChild(shoe).visible=false;
                    parts.put(key,anchor(leg,1.045f,1.015f,1.045f,0,6));
                }
            }
        }
        // Head and hat are always empty. The wearer's skin/hair and external headgear remain native.
        return new HumanoidModel<>(new ModelPart(List.of(),parts));
    }

    private static boolean equipped(AbstractClientPlayer player,EquipmentSlot slot){
        return player.getItemBySlot(slot).getItem() instanceof FangSuits.Piece piece
                && piece.getEquipmentSlot()==slot && LAYERS.containsKey(piece.style);
    }

    public static void coverSkinLayers(AbstractClientPlayer player,PlayerModel<?> model){
        // Vanilla has already reset visibility for this exact player; don't force any layer back on.
        if(equipped(player,EquipmentSlot.CHEST)){
            model.jacket.visible=false;
            model.rightSleeve.visible=false;
            model.leftSleeve.visible=false;
        }
        if(equipped(player,EquipmentSlot.LEGS)){
            model.rightPants.visible=false;
            model.leftPants.visible=false;
        }
    }

    public static void hand(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
                            ModelPart original,boolean right){
        ItemStack stack=player.getItemBySlot(EquipmentSlot.CHEST);
        if(!original.visible || player.isInvisible() || player.isSpectator()
                || !(stack.getItem() instanceof FangSuits.Piece piece) || piece.getEquipmentSlot()!=EquipmentSlot.CHEST
                || !LAYERS.containsKey(piece.style))return;
        var model=HANDS.computeIfAbsent(new Fit(piece.style,EquipmentSlot.CHEST,slim(player)),FangSuitClient::bake);
        var arm=right?model.rightArm:model.leftArm;
        arm.copyFrom(original);
        arm.visible=true;
        // The native hand geometry still renders beneath the suit, and its existing talons
        // keep their own distal y=10 anchor. This is a matching sleeve/glove, not a new hand.
        var vertices=ItemRenderer.getArmorFoilBuffer(buffers,
                RenderType.armorCutoutNoCull(FangSuits.texture(piece.style)),false,stack.hasFoil());
        arm.render(pose,vertices,light,OverlayTexture.NO_OVERLAY);
    }
}
