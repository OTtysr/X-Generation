package dev.xgeneration.sunspot;

import java.util.Map;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.PlayerHalo;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.threetag.palladium.power.ability.AbilityUtil;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
public final class SunspotLayer extends RenderLayer<AbstractClientPlayer,PlayerModel<AbstractClientPlayer>> {
    private static final ResourceLocation POWER=XGeneration.id("sunspot");
    private static final Map<AbstractClientPlayer,Transition> START=SunspotLifeState.newMap();
    private SunspotLayer(PlayerRenderer renderer){super(renderer);}

    @SubscribeEvent public static void layers(EntityRenderersEvent.AddLayers event){
        for(String skin:event.getSkins())if(event.getSkin(skin) instanceof PlayerRenderer renderer)
            renderer.addLayer(new SunspotLayer(renderer));
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Animation {
        @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent event){
            if(event.phase!=TickEvent.Phase.END || !(event.player instanceof AbstractClientPlayer player))return;
            if(!player.isAlive() || player.isSpectator()){START.remove(player);return;}
            boolean active=AbilityUtil.isEnabled(player,POWER,"black_form");
            Transition state=START.get(player);
            if(state==null && !active)return;
            if(state==null){state=new Transition();START.put(player,state);}
            state.previous=state.current;
            state.current=Mth.clamp(state.current+(active?1:-1),0,18);
            if(state.previous==0 && state.current==0)START.remove(player);
        }
    }

    private static final class Transition { int previous,current; }

    public static int phase(AbstractClientPlayer player){
        Transition state=START.get(player);
        if(state==null)return 0;
        float t=Mth.lerp(net.minecraft.client.Minecraft.getInstance().getFrameTime(),state.previous,state.current)/18f;
        return Math.round(256*t*t*(3-2*t));
    }

    @Override public void render(PoseStack pose,MultiBufferSource buffers,int light,AbstractClientPlayer player,
            float swing,float amount,float pt,float age,float yaw,float pitch){
        float height=phase(player)/8f;
        if(height<=0 || player.isInvisible() || FirstPersonMode.isFirstPersonPass())return;
        Transition state=START.get(player);
        SunspotOrbs.render(pose,buffers,player.tickCount+pt,height/32f,state.previous>state.current,SolarFireClient.sparkAura(player,pt));
        var model=getParentModel();
        SolarFireClient.sampleModelPalms(pose,player,model,pt);
        SunspotFlightQa.renderedOrdinaryModel(player,model);
        var out=ShaderCompat.lightBuffer(buffers);
        float chargeBoost=Math.min(1.5f,SolarFireClient.sunIntensity(player));
        float pulse=(.9f+.1f*Mth.sin(age*(.28f+.14f*chargeBoost)))*Math.min(1,height/4)*(1f+.28f*chargeBoost);
        // The charcoal body keeps its silhouette. Sparking adds a broad, layered
        // corona with a warm-white inner edge; overcharge warning changes the
        // silhouette glow, not the whole scene, to a low-frequency molten red.
        float spark=SolarFireClient.sparkAura(player,pt);
        float danger=SolarFireClient.dangerAura(player,pt);
        float warning=danger>0f?.34f+.62f*SolarFireClient.dangerPulse(player,pt):0f;
        // Pads are world-block dimensions, not model pixels. Keeping the expanded
        // Sparking rim narrow lets the separate solid black spheres read clearly.
        float shellMul=(1f+.32f*Math.min(1.2f,chargeBoost))*(1f-.46f*spark);
        float rimPulse=pulse*(1f-.22f*spark);
        int outer=SolarFireClient.sparkingColor(SolarFireClient.sparkingColor(0xff4908,0xff8e0e,spark),0xff231c,warning);
        int middle=SolarFireClient.sparkingColor(SolarFireClient.sparkingColor(0xff7412,0xffbf23,spark),0xff3c20,warning);
        int inner=SolarFireClient.sparkingColor(SolarFireClient.sparkingColor(0xff981c,0xffee8a,spark),0xff6349,warning);
        int edge=SolarFireClient.sparkingColor(SolarFireClient.sparkingColor(0xffdc61,0xfffce0,spark),0xffaa87,warning);

        for(ModelPart part:new ModelPart[]{model.head,model.body,model.leftArm,model.rightArm,model.leftLeg,model.rightLeg}){
            int bottom=part==model.head?24:part==model.leftLeg || part==model.rightLeg?0:12;
            float fraction=Mth.clamp((height-bottom)/(bottom==24?8f:12f),0,1);
            if(!part.visible || fraction<=0)continue;
            String bone=part==model.rightArm?"rightArm":part==model.leftArm?"leftArm":
                    part==model.rightLeg?"rightLeg":part==model.leftLeg?"leftLeg":null;
            Float actionBend=bone!=null?SolarCombatClient.activeBend(player,bone):null;
            var bend=actionBend==null && bone!=null && Helper.isBendEnabled() && player instanceof IAnimatedPlayer animated
                    ?animated.playerAnimator_getAnimation().getBend(bone):null;
            float axis=actionBend!=null?0f:(bend==null?0:bend.getLeft());
            float fold=actionBend!=null?actionBend:(bend==null?0:bend.getRight());
            // A deep behind-skin offset sends ankle edges through the floor in a high camera view.
            float depth=part==model.leftLeg || part==model.rightLeg?.17f:.62f;
            part.visit(pose,(stack,path,index,cube)->{
                var matrix=stack.pose();
                PlayerHalo.articulatedShell(out,matrix,cube,.126f*shellMul,Math.min(255,(int)(15f*rimPulse)),outer,fraction,axis,fold,depth);
                PlayerHalo.articulatedShell(out,matrix,cube,.085f*shellMul,Math.min(255,(int)(37f*rimPulse)),middle,fraction,axis,fold,depth);
                PlayerHalo.articulatedShell(out,matrix,cube,.056f*shellMul,Math.min(255,(int)(83f*rimPulse)),inner,fraction,axis,fold,depth);
                PlayerHalo.articulatedShell(out,matrix,cube,.039f*shellMul,Math.min(255,(int)(178f*rimPulse)),edge,fraction,axis,fold,depth);
            });
        }
    }
}
