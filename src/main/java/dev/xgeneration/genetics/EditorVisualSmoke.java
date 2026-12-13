package dev.xgeneration.genetics;

import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
public final class EditorVisualSmoke {
    private static boolean measured, capture;
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e) {
        if (!GeneticsClientSmoke.TEST || e.phase != TickEvent.Phase.END || measured || GeneticsClientSmoke.tick < 53) return;
        var mc=Minecraft.getInstance();
        var pos=GeneticsClientSmoke.editor;
        if(mc.level==null || pos==null) return;
        var state=mc.level.getBlockState(pos);
        if(!state.is(Genetics.EDITOR.get()))return;
        measured=true;
        var renderer=mc.getBlockRenderer();
        var model=renderer.getBlockModel(state);
        var glass=RenderType.translucent();
        int solid=0, translucent=0;
        float minX=Float.MAX_VALUE,maxX=-Float.MAX_VALUE,maxY=-Float.MAX_VALUE;
        for (var layer:model.getRenderTypes(state,RandomSource.create(43),ModelData.EMPTY)) {
            var quads=model.getQuads(state,null,RandomSource.create(43),ModelData.EMPTY,layer);
            if (layer==glass) translucent+=quads.size(); else solid+=quads.size();
            for(var quad:quads){
                var vs=quad.getVertices();int stride=vs.length/4;
                for (int k=0;k<vs.length;k+=stride){
                    float x=Float.intBitsToFloat(vs[k]);float y=Float.intBitsToFloat(vs[k+1]);
                    minX=Math.min(minX,x);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);
                }
            }
        }
        GeneticsClientSmoke.check("editor bakes full workstation and one separately blended double-sided pane",solid>500 && translucent==2 && maxY>1.5f && maxX-minX>1.5f);
        System.out.printf(java.util.Locale.ROOT,"[SURVEY-QA] editor solid=%d glass=%d width=%.2f height=%.2f%n",solid,translucent,maxX-minX,maxY);
        var east=state.setValue(HorizontalDirectionalBlock.FACING,Direction.EAST);
        var eastModel=renderer.getBlockModel(east);
        var nq=model.getQuads(state,null,RandomSource.create(43),ModelData.EMPTY,glass);
        var eq=eastModel.getQuads(east,null,RandomSource.create(43),ModelData.EMPTY,glass);
        GeneticsClientSmoke.check("facing rotation rotates the glass and machine geometry",nq.size()==2 && eq.size()==2 && !java.util.Arrays.equals(nq.get(0).getVertices(),eq.get(0).getVertices()));
        capture=true;
    }
    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent e){
        if(e.phase!=TickEvent.Phase.END || !capture)return;capture=false;
        var mc=Minecraft.getInstance();
        Screenshot.grab(mc.gameDirectory,"xgen-workstation-in-game.png",mc.getMainRenderTarget(),msg->System.out.println("[SURVEY-QA] "+msg.getString()));
    }
}
