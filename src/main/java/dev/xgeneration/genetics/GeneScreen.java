package dev.xgeneration.genetics;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import dev.xgeneration.XGeneration;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.threetag.palladium.util.context.DataContext;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class GeneScreen extends AbstractContainerScreen<Genetics.GeneMenu> {
    private final dev.xgeneration.EnergyGaugeMotion energyGauge=new dev.xgeneration.EnergyGaugeMotion();
    private float displayedEnergy, displayedBrew, displayedScan;
    private boolean wasScanning;
    private dev.xgeneration.EnergyGaugeMotion scanGauge=new dev.xgeneration.EnergyGaugeMotion();
    private boolean wasBrewing;
    private dev.xgeneration.EnergyGaugeMotion brewGauge=new dev.xgeneration.EnergyGaugeMotion();
    // Frosted Acrylic Glass (translucent panels) + 100% opaque foreground controls/icons/text/models
    private static final int GLASS_OUTER_BORDER = 0x8A9AA8B8;
    private static final int GLASS_INNER_HIGHLIGHT = 0xCCFFFFFF;
    private static final int GLASS_TINT_TOP = 0x8AF4F7FB;
    private static final int GLASS_TINT_BOTTOM = 0x9EE6ECF4;
    private static final int GLASS_SHEEN_TOP = 0x26FFFFFF;
    private static final int GLASS_SHEEN_BOTTOM = 0x00FFFFFF;
    private static final int GLASS_DIVIDER = 0x60BDC8D4;

    private static final int CARD_BG = 0x76FFFFFF;
    private static final int CARD_HOVER = 0x96FFFFFF;
    private static final int CARD_SELECTED = 0xB0E6F3FC;
    private static final int CARD_BORDER = 0x90CBD5E0;
    private static final int PREVIEW_CARD_BG = 0x6AFFFFFF;
    private static final int PREVIEW_STAGE_BG = 0x50F8FAFD;

    // 100% opaque foreground colors
    private static final int ACCENT_BLUE = 0xFF0067C0;
    private static final int ACCENT_BLUE_HOVER = 0xFF005A9E;
    private static final int BTN_WHITE = 0xFFFFFFFF;
    private static final int BTN_WHITE_HOVER = 0xFFF2F5F8;
    private static final int BTN_WHITE_BORDER = 0xFFB8C4D0;
    private static final int BTN_DISABLED_BG = 0xFFDDE2E8;
    private static final int BTN_DISABLED_BORDER = 0xFFC5CDD6;
    private static final int BTN_DISABLED_TEXT = 0xFF7D8792;
    private static final int PILL_LOADED_BG = 0xFFE3F2FD;
    private static final int PILL_LOADED_BORDER = 0xFF90CAF9;
    private static final int SKILL_TILE_BG = 0xFFFFFFFF;
    private static final int SKILL_TILE_HOVER = 0xFFEBF4FC;
    private static final int SKILL_TILE_BORDER = 0xFFB8C4D0;
    private static final int TEXT_PRIMARY = 0xFF15191F;
    private static final int TEXT_MUTED = 0xFF4F5A66;
    private static final int COUNT_OK = 0xFF107C10;
    private static final int COUNT_MISSING = 0xFFC42B1C;
    private static final int CLOSE_HOVER = 0xFFC42B1C;

    private static final int LEFT_X = 12;
    private static final int LEFT_W = 192;
    private static final int SLOT_Y = 37;
    private static final int SLOT_W = 93;
    private static final int SLOT_H = 26;
    private static final int SLOT_GAP = 6;
    private static final int LIST_Y = 69;
    private static final int LIST_H = 121;
    private static final int CARD_H = 28;
    private static final int CARD_STEP = 31;
    private static final int BTN_Y = 204;
    private static final int BTN_H = 20;

    private static final int RIGHT_X = 212;
    private static final int RIGHT_W = 152;
    private static final int PREVIEW_Y = 37;
    private static final int PREVIEW_H = 187;
    private static final int PREVIEW_STAGE_H = 56;
    private static final int SKILL_SIZE = 16;
    private static final int SKILL_GAP = 2;
    private static final int SKILL_Y = PREVIEW_Y + PREVIEW_STAGE_H + 30;

    private static final float DEFAULT_YAW = 142.0f;
    private static final float DEFAULT_PITCH = -30.0f;

    private static TextureTarget blurStep1;
    private static TextureTarget blurStep2;
    private static ResourceLocation acrylicNoiseTex;

    private static final int PANEL=0xFF182835, EDGE=0xFF355062, LIGHT=0xFFC8DBE5, FAINT=0xFF849DAE;
    private static final int GREEN=0xFF91FBB2, AMBER=0xFFFFAD68, INK=0xFF132C3F;

    public GeneScreen(Genetics.GeneMenu menu,Inventory inv,Component title){
        super(menu,inv,title);
        imageWidth=330;imageHeight=208;titleLabelX=12;titleLabelY=6;
    }
    @SubscribeEvent public static void setup(FMLClientSetupEvent e){
        e.enqueueWork(()->{
            MenuScreens.register(Genetics.MENU.get(),GeneScreen::new);
            net.minecraft.client.renderer.item.ItemProperties.register(
                Genetics.SERUM.get(),XGeneration.id("fill"),
                (stack,level,entity,seed)->BloodSyringe.fillLevel(stack));
            net.minecraft.client.renderer.item.ItemProperties.register(
                Genetics.ACTIVATOR.get(),XGeneration.id("fill"),
                (stack,level,entity,seed)->Genetics.activatorPurity(stack)/100.0F);
            net.minecraft.client.renderer.item.ItemProperties.register(
                dev.xgeneration.beast.BeastHuman.ANTIDOTE.get(),XGeneration.id("fill"),
                (stack,level,entity,seed)->dev.xgeneration.beast.BeastHuman.antidoteIntegrity(stack)/100.0F);
            net.minecraft.client.renderer.item.ItemProperties.register(
                Genetics.SYRINGE.get(),XGeneration.id("draw"),
                (stack,level,entity,seed)->BloodSyringe.drawProgress(stack,entity));
        });
    }
    @SubscribeEvent public static void itemColors(net.minecraftforge.client.event.RegisterColorHandlersEvent.Item e){
        e.register((stack,tint)->tint==0?BloodSyringe.liquidColor(stack):0xFFFFFF,Genetics.SERUM.get());
        e.register((stack,tint)->tint==0?lerpRgb(0x5B736C,0x36E8D0,Genetics.activatorPurity(stack)/100.0F):0xFFFFFF,
            Genetics.ACTIVATOR.get());
        e.register((stack,tint)->tint==0?lerpRgb(0x5A6F8E,0x2D7BE8,dev.xgeneration.beast.BeastHuman.antidoteIntegrity(stack)/100.0F):0xFFFFFF,
            dev.xgeneration.beast.BeastHuman.ANTIDOTE.get());
        e.register((stack,tint)->tint==0?0x3B6EE8:0xFFFFFF,dev.xgeneration.beast.BeastHuman.CATALYST.get());
    }
    private static int lerpRgb(int a,int b,float t){
        float f=Math.max(0f,Math.min(1f,t));
        int r=Math.round(((a>>16)&255)*(1f-f)+((b>>16)&255)*f);
        int g=Math.round(((a>>8)&255)*(1f-f)+((b>>8)&255)*f);
        int bl=Math.round((a&255)*(1f-f)+(b&255)*f);
        return (r<<16)|(g<<8)|bl;
    }

    private ItemStack cell(int slot){return menu.getSlot(slot).getItem();}
    private boolean fur(){return dev.xgeneration.beast.BeastHuman.sample(cell(Genetics.LAB_BAY));}
    private boolean permittedFur(){
        return !fur()||minecraft!=null&&minecraft.player!=null
            &&dev.xgeneration.beast.BeastHuman.canAnalyseFur(cell(Genetics.LAB_BAY),minecraft.player);
    }
    private GeneAnalysis analysis(){return GeneAnalysis.read(cell(Genetics.LAB_BAY));}
    private boolean raw(){return !menu.storageMode()&&GeneSurvey.canAnalyse(cell(Genetics.LAB_BAY));}
    private ResourceLocation current(){return minecraft==null||minecraft.player==null?null:Genetics.active(minecraft.player);}
    private boolean emptyStorage(ItemStack stack){return stack.is(Genetics.STORAGE.get())&&Genetics.Storage.sample(stack)==null;}
    private boolean canApply(){
        var id=Genetics.Storage.sample(cell(0));var own=current();
        if(Genetics.retired(id))return false;
        return menu.powered()&&menu.energyAvailable()>=Genetics.STORAGE_COST&&menu.storageMode()&&id!=null&&!id.equals(own)&&(own==null||emptyStorage(cell(1)));
    }
    private boolean canExtract(){return menu.powered()&&menu.energyAvailable()>=Genetics.STORAGE_COST&&menu.storageMode()&&menu.hasGene()&&(emptyStorage(cell(0))||emptyStorage(cell(1)));}
    private boolean canScan(GeneAnalysis a){return raw()&&permittedFur()&&!a.scanned()&&!menu.brewing()&&!menu.scanning()&&menu.powered()&&menu.energyAvailable()>=Genetics.SCAN_COST;}
    private boolean canRescan(GeneAnalysis a){return raw()&&permittedFur()&&a.scanned()&&!a.done()&&(!fur()||!a.coreTooDamaged())&&!menu.brewing()&&!menu.scanning()&&menu.powered()&&menu.energyAvailable()>=Genetics.RESCAN_COST;}
    private static Component msg(String key,Object...args){return Component.translatable("gui.xgeneration.lab."+key,args);}
    private static boolean hit(double x,double y,int bx,int by,int w,int h){return x>=bx&&x<bx+w&&y>=by&&y<by+h;}
    private int px(GeneAnalysis a,int id){return 20+(a.pointX(id)-16)*136/174;}
    private int py(GeneAnalysis a,int id){return 68+(a.pointY(id)-103)*99/82;}
    private int edgeX(GeneAnalysis a,int i){var e=a.edge(i);return (px(a,e[0])+px(a,e[1]))/2;}
    private int edgeY(GeneAnalysis a,int i){var e=a.edge(i);return (py(a,e[0])+py(a,e[1]))/2;}
    private static double distance(double x,double y,int ax,int ay){return (x-ax)*(x-ax)+(y-ay)*(y-ay);}
    private int hovered(GeneAnalysis a,double x,double y){
        double nearest=Double.POSITIVE_INFINITY;int selected=-1;
        for(int i=0;i<GeneAnalysis.LINKS;i++)if(a.canEdit(i)){
            double d=distance(x,y,edgeX(a,i),edgeY(a,i));
            if(d<=28&&d<nearest){nearest=d;selected=GeneAnalysis.CUT_BASE+i;}
        }
        for(int i=1;i<GeneAnalysis.NODES;i++)if(a.alive(i)){
            double d=distance(x,y,px(a,i),py(a,i));
            if(d<=49&&d<nearest){nearest=d;selected=GeneAnalysis.REMOVE_BASE+i;}
        }
        return selected;
    }
    private void click(int n){if(minecraft!=null&&minecraft.gameMode!=null)minecraft.gameMode.handleInventoryButtonClick(menu.containerId,n);}
    @Override public boolean mouseClicked(double mx,double my,int button){
        double x=mx-leftPos,y=my-topPos;
        if(button!=0)return super.mouseClicked(mx,my,button);
        if(hit(x,y,imageWidth-22,0,22,20)){onClose();return true;}
        var a=analysis();
        if(hit(x,y,39,30,125,22)){
            if(canScan(a)){click(GeneAnalysis.SCAN);return true;}
            if(canRescan(a)){click(GeneAnalysis.RESCAN);return true;}
            if(menu.scanning())return true;
        }
        if(hit(x,y,176,88,116,20)&&menu.canBottle()){click(GeneAnalysis.BOTTLE);return true;}
        if(hit(x,y,10,183,74,18)&&canApply()){click(Genetics.ACTION_APPLY*2);return true;}
        if(hit(x,y,88,183,76,18)&&canExtract()){
            click(Genetics.ACTION_EXTRACT*2+(emptyStorage(cell(1))?1:0));return true;
        }
        if(raw()&&a.scanned()&&!a.done()&&(!fur()||!a.coreTooDamaged())&&permittedFur()&&!menu.brewing()&&!menu.scanning()&&menu.powered()&&menu.energyAvailable()>=Genetics.EDIT_COST&&menu.getCarried().isEmpty()){
            int action=hovered(a,x,y);
            if(action>=0){click(action);return true;}
        }
        return super.mouseClicked(mx,my,button);
    }

    @Override protected void renderBg(GuiGraphics g,float partial,int mx,int my){
        drawGlassWindow(g,leftPos,topPos,imageWidth,imageHeight,mx,my);
        g.pose().pushPose();g.pose().translate(leftPos,topPos,0);
        drawRoundedPanel(g,171,28,151,85,0xDDEFF7FB,0xFFB5C9DA);
        drawRoundedPanel(g,171,117,151,85,0x99ECF4F9,0xFFA9BED0);
        if(menu.storageMode()){
            for(int i=0;i<2;i++)drawRoundedPanel(g,10+i*78,29,75,29,0xDCF6FBFF,0xFFB3C8D8);
            drawOutline(g,14,35,18,18,0xFFA0BDCF);
            drawOutline(g,92,35,18,18,0xFFA0BDCF);
            drawRoundedPanel(g,10,65,154,109,0xBFF1F7FC,0xFFB5C9DA);
        }else{
            drawRoundedPanel(g,10,29,24,24,0xE5F1F7FC,0xFFB2C7D8);
            drawOutline(g,14,33,18,18,0xFFA0BDCF);
            drawRoundedPanel(g,10,57,154,120,0xDDE6F1FA,0xFF9AB7CF);
            g.fill(11,58,163,60,0x88B7D8EC);
            for(int y=65;y<174;y+=8)for(int x=16;x<161;x+=8)g.fill(x,y,x+1,y+1,0x508DAFC6);
            drawRoundedPanel(g,298,88,21,20,0xDDE0EDF8,0xFF91AEC4);
            if(cell(Genetics.BOTTLE_BAY).isEmpty()){
                g.hLine(305,311,92,0xFF7999AD);g.vLine(306,92,97,0xFF7999AD);
                g.vLine(310,92,97,0xFF7999AD);drawOutline(g,304,97,9,7,0xFF7999AD);
            }
            drawRoundedPanel(g,98,181,65,21,0xCFEAF3F8,0xFFA8BDCD);
            drawOutline(g,145,183,18,18,0xFF89A7BD);
            if(cell(Genetics.WATER_BAY).isEmpty()){
                drawOutline(g,150,189,8,7,0xFF7999AD);
                g.hLine(150,157,187,0xFF7999AD);
            }
            g.fill(102,196,142,198,0xFFB4C9D9);
            int waterWidth=40*menu.waterMb()/Genetics.WATER_CAPACITY;
            if(waterWidth>0)g.fill(102,196,102+waterWidth,198,0xFF3C91C7);
            var a=analysis();
            if(raw()&&a.scanned()&&!menu.scanning())graph(g,a,mx-leftPos,my-topPos);
        }
        for(int r=0;r<3;r++)for(int c=0;c<9;c++)drawOutline(g,175+c*16,131+r*17,18,18,0xFFA8BDCD);
        for(int c=0;c<9;c++)drawOutline(g,175+c*16,185,18,18,0xFFA8BDCD);
        drawRoundedPanel(g,322,29,7,173,0xE5E5EFF6,0xFF89A7BD);
        int height=Math.round(169*displayedEnergy/Genetics.ENERGY_CAPACITY);
        if(height>0){
            g.fillGradient(324,200-height,327,200,0xFF79E0F2,0xFF287FB7);
            g.fill(324,200-height,325,200,0x80D6FAFF);
        }
        g.pose().popPose();
    }
    private void graph(GuiGraphics g,GeneAnalysis a,int mx,int my){
        boolean blood=BloodSyringe.filled(cell(Genetics.LAB_BAY));
        int selected=hovered(a,mx,my);
        for(var e:a.spine())if(a.alive(e[0])&&a.alive(e[1])){
            int lineColor=blood?GeneAnalysis.BLOOD_FACTOR_DARK[GeneAnalysis.bloodFactorOfNode(e[0])]
                :(e[0]<8?0xFF579082:0xFFAC7A5A);
            line(g,px(a,e[0]),py(a,e[0]),px(a,e[1]),py(a,e[1]),lineColor);
        }
        for(int i=0;i<GeneAnalysis.LINKS;i++){
            var e=a.edge(i);boolean enabled=a.canEdit(i),linked=a.linked(i),repair=a.bypass(i);
            if(!enabled&&!linked)continue;
            int x=edgeX(a,i),y=edgeY(a,i);
            if(linked)line(g,px(a,e[0]),py(a,e[0]),px(a,e[1]),py(a,e[1]),repair?0xFF609FC7:0xFFC0774F);
            if(enabled){
                if(selected==GeneAnalysis.CUT_BASE+i)drawOutline(g,x-5,y-5,11,11,0xFF426F95);
                g.fill(x-3,y-3,x+4,y+4,repair?0xFF74BCE5:0xFFF0A273);
                g.hLine(x-2,x+2,y,INK);if(repair)g.vLine(x,y-3,y+3,INK);
            }
        }
        for(int i=0;i<GeneAnalysis.NODES;i++)if(a.alive(i)){
            int x=px(a,i),y=py(a,i);
            if(selected==GeneAnalysis.REMOVE_BASE+i)drawOutline(g,x-8,y-8,17,17,0xFF426F95);
            if(blood){
                int f=GeneAnalysis.bloodFactorOfNode(i);
                int topColor=GeneAnalysis.BLOOD_FACTOR_LIGHT[f];
                int botColor=GeneAnalysis.BLOOD_FACTOR_DARK[f];
                for(int dy=-6;dy<=6;dy++){
                    int r=(int)Math.sqrt(36-dy*dy);
                    g.fill(x-r,y+dy,x+r+1,y+dy+1,dy<0?topColor:botColor);
                }
                if(i==0)drawOutline(g,x-3,y-3,7,7,INK);
                else g.fill(x-2,y-2,x+1,y,GeneAnalysis.BLOOD_FACTOR_SPEC[f]);
                continue;
            }
            boolean green=i<8;
            int tint=green?0xFF91D5AF:0xFFF0A273;
            for(int dy=-6;dy<=6;dy++){
                int r=green?(int)Math.sqrt(36-dy*dy):6-Math.abs(dy);
                g.fill(x-r,y+dy,x+r+1,y+dy+1,dy<0?tint:green?0xFF4C967B:0xFFCF7C54);
            }
            if(i==0)drawOutline(g,x-3,y-3,7,7,INK);
            else if(green)g.fill(x-2,y-2,x+1,y,0xFFDDFFED);
            else g.fill(x,y-2,x+1,y+3,0xFF854530);
        }
    }
    private static void line(GuiGraphics g,int x,int y,int x2,int y2,int color){
        int n=Math.max(Math.abs(x2-x),Math.abs(y2-y));
        for(int k=0;k<=n;k++){
            int px=x+(x2-x)*k/Math.max(1,n),py=y+(y2-y)*k/Math.max(1,n);
            g.fill(px,py,px+1,py+1,color);
        }
    }
    private void button(GuiGraphics g,int x,int y,int w,int h,Component label,boolean enabled){
        drawRoundedPanel(g,x,y,w,h,enabled?0xFF167098:0xFFE0E8EC,enabled?0xFF0C5E83:0xFFBACAD3);
        centered(g,label,x,y+(h-8)/2,w,enabled?0xFFFFFFFF:0xFF627788);
    }
    private void centered(GuiGraphics g,Component c,int x,int y,int w,int color){
        String trimmed=font.plainSubstrByWidth(c.getString(),w-5);
        g.drawString(font,trimmed,x+(w-font.width(trimmed))/2,y,color,false);
    }
    private void lineOf(GuiGraphics g,Component label,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(label.getString(),w),x,y,color,false);
    }
    private void gauge(GuiGraphics g,int y,Component label,int percent,int color){
        lineOf(g,label,216,y,144,TEXT_PRIMARY);
        g.fill(216,y+10,360,y+15,0xFFA4B6C2);
        g.fill(216,y+10,216+144*percent/100,y+15,color);
    }
    @Override protected void renderLabels(GuiGraphics g,int mx,int my){
        g.drawString(font,title,12,6,TEXT_PRIMARY,false);
        g.drawString(font,Component.translatable("container.inventory"),176,120,TEXT_MUTED,false);
        if(menu.storageMode()){
            for(int i=0;i<2;i++){
                int x=35+i*78;
                var id=Genetics.Storage.sample(cell(i));
                lineOf(g,msg(i==0?"load":"return"),x,33,48,TEXT_PRIMARY);
                lineOf(g,id==null?msg(cell(i).isEmpty()?"empty":"blank"):Genetics.name(id),x,44,48,TEXT_MUTED);
            }
            var own=current();
            var target=Genetics.Storage.sample(cell(0));
            lineOf(g,msg("rack_title"),178,35,137,TEXT_PRIMARY);
            lineOf(g,own==null?msg("dormant"):msg("active",Genetics.name(own)),178,51,137,TEXT_PRIMARY);
            lineOf(g,target==null?msg("rack_empty"):msg("rack_target",Genetics.name(target)),178,67,137,TEXT_MUTED);
            g.drawWordWrap(font,msg("rack_description"),17,74,140,TEXT_PRIMARY);
            g.drawWordWrap(font,msg("rack_description_2"),17,103,140,TEXT_MUTED);
            button(g,10,183,74,18,msg(own==null?"apply":"swap"),canApply());
            button(g,88,183,76,18,msg("extract"),canExtract());
            return;
        }
        var a=analysis();
        var blood=cell(Genetics.LAB_BAY);
        if(BloodSyringe.filled(blood)){
            boolean scanned=a.scanned()&&!menu.scanning();
            boolean ready=scanned||BloodSyringe.analyzed(blood);
            if(menu.scanning())scanBar(g);
            else button(g,39,30,125,22,msg(a.scanned()?"reset":"scan"),a.scanned()?canRescan(a):canScan(a));
            if(!scanned)centered(g,msg(menu.scanning()?"scan_status":"start"),10,115,154,TEXT_MUTED);
            if(scanned){
                String specimen=String.format(java.util.Locale.ROOT,"%02X-%02X",a.morphology()+1,a.pattern()+1);
                lineOf(g,msg("specimen_id",specimen),12,183,95,TEXT_MUTED);
                lineOf(g,msg("segments",a.survivingNodes()),12,193,83,TEXT_PRIMARY);
            }else lineOf(g,msg("awaiting"),12,183,150,TEXT_MUTED);
            lineOf(g,msg("water_short",menu.waterMb()*100/Genetics.WATER_CAPACITY),102,185,42,TEXT_MUTED);
            lineOf(g,msg("donor",blood.getTag().getString("DonorName")),176,31,140,TEXT_PRIMARY);
            if(!ready){
                lineOf(g,blood.getHoverName(),176,46,140,TEXT_MUTED);
            }else{
                int[] factors=a.effectiveBloodFactors(blood.getTag().getIntArray("Factors"));
                for(int i=0;i<4;i++){
                    int y=42+i*11;
                    int barColor=GeneAnalysis.BLOOD_FACTOR_BAR[i];
                    g.fill(176,y+1,179,y+7,barColor);
                    lineOf(g,msg("factor_"+i),181,y,57,factors[i]==0?TEXT_MUTED:TEXT_PRIMARY);
                    g.fill(240,y+2,290,y+7,0xFFB4C9D9);
                    int fillW=Math.round(50f*factors[i]/100f);
                    if(fillW>0)g.fill(240,y+2,240+fillW,y+7,barColor);
                    String pct=factors[i]+"%";
                    g.drawString(font,pct,317-font.width(pct),y,factors[i]==0?TEXT_MUTED:TEXT_PRIMARY,false);
                }
            }
            if(menu.brewing())brewBar(g);
            else if(cell(Genetics.BOTTLE_BAY).is(Genetics.SERUM.get())){
                button(g,176,88,116,20,msg("serum_ready"),false);
            }else button(g,176,88,116,20,msg("bottle"),menu.canBottle());
            return;
        }
        boolean scanned=raw()&&a.scanned()&&!menu.scanning();
        if(menu.scanning())scanBar(g);
        else button(g,39,30,125,22,msg(a.scanned()?"reset":"scan"),a.scanned()?canRescan(a):canScan(a));
        if(!scanned)centered(g,msg(menu.scanning()?"scan_status":raw()?"start":"insert"),10,115,154,TEXT_MUTED);
        if(scanned){
            String specimen=String.format(java.util.Locale.ROOT,"%02X-%02X",a.morphology()+1,a.pattern()+1);
            lineOf(g,msg("specimen_id",specimen),12,183,95,TEXT_MUTED);
            lineOf(g,msg("segments",a.survivingNodes()),12,193,83,TEXT_PRIMARY);
        }else lineOf(g,msg("awaiting"),12,183,150,TEXT_MUTED);
        lineOf(g,msg("water_short",menu.waterMb()*100/Genetics.WATER_CAPACITY),102,185,42,TEXT_MUTED);
        boolean antidoteReady=cell(Genetics.BOTTLE_BAY).is(dev.xgeneration.beast.BeastHuman.ANTIDOTE.get());
        if(fur()||antidoteReady){
            int integrity=antidoteReady?dev.xgeneration.beast.BeastHuman.antidoteIntegrity(cell(Genetics.BOTTLE_BAY)):a.furIntegrity();
            lineOf(g,antidoteReady||a.done()?msg("fur_recipe"):msg("fur_round",a.round(),GeneAnalysis.FUR_ROUNDS),178,34,137,TEXT_PRIMARY);
            terminalMeter(g,49,msg("integrity_short"),integrity,0xFF568FBD);
            if(antidoteReady||a.done()){
                boolean withLabOutfit=menu.brewing()?menu.brewDuration()==Genetics.LAB_BREW_TICKS
                    :minecraft!=null&&dev.xgeneration.beast.BeastHuman.wearingLabOutfit(minecraft.player);
                int good=antidoteReady?dev.xgeneration.beast.BeastHuman.antidoteSuccess(cell(Genetics.BOTTLE_BAY))
                    :dev.xgeneration.beast.BeastHuman.antidoteSuccess(integrity,withLabOutfit);
                lineOf(g,msg("fur_odds",good,100-good),178,72,137,TEXT_MUTED);
            }
            if(scanned&&!antidoteReady&&a.coreTooDamaged())lineOf(g,msg("fur_unusable"),178,72,137,TEXT_MUTED);
            if(menu.brewing())brewBar(g);
            else button(g,176,88,116,20,msg(antidoteReady?"fur_brew_ready":"bottle"),!antidoteReady&&menu.canBottle());
            return;
        }
        lineOf(g,msg("readout"),178,34,135,TEXT_PRIMARY);
        terminalMeter(g,46,msg("purity_short"),scanned?a.purity():0,0xFF4FAD93);
        terminalMeter(g,60,msg("integrity_short"),scanned?a.integrity():0,0xFF568FBD);
        if(a.ready()&&scanned){
            int chance=GeneAnalysis.successBasis(a.purity());
            lineOf(g,msg("success_short",GeneAnalysis.percent(chance)),178,76,69,0xFF21744E);
            lineOf(g,msg("death_short",GeneAnalysis.percent(10000-chance)),248,76,69,0xFFAA533A);
        }else lineOf(g,msg(scanned?"invalid":"awaiting"),178,76,138,TEXT_MUTED);
        if(menu.brewing())brewBar(g);
        else if(cell(Genetics.BOTTLE_BAY).is(Genetics.ACTIVATOR.get())){
            button(g,176,88,116,20,msg("brew_ready"),false);
        }else if(cell(Genetics.BOTTLE_BAY).is(Genetics.SERUM.get())){
            button(g,176,88,116,20,msg("serum_ready"),false);
        }else button(g,176,88,116,20,msg("bottle"),menu.canBottle());
    }
    private void scanBar(GuiGraphics g){
        float ratio=Mth.clamp(displayedScan/Genetics.SCAN_TICKS,0f,1f);
        drawRoundedPanel(g,39,30,125,22,0xFFE7EFF6,0xFF96ADC0);
        if(ratio>0){
            g.pose().pushPose();
            try{
                g.pose().translate(41,32,0);
                g.pose().scale(ratio,1,1);
                g.fillGradient(0,0,121,18,0xFF97D8DE,0xFF59B6C8);
            }finally{g.pose().popPose();}
        }
        int dots=1+Mth.floor(displayedScan/6f)%3;
        centered(g,menu.powered()?msg("scan_running","·".repeat(dots)):msg("scan_paused"),39,37,125,TEXT_PRIMARY);
    }

    private void brewBar(GuiGraphics g){
        float progress=Mth.clamp(displayedBrew/menu.brewDuration(),0f,1f);
        drawRoundedPanel(g,176,88,116,20,0xFFE7EFF6,0xFF96ADC0);
        if(progress>0){
            g.pose().pushPose();
            try{
                g.pose().translate(178,90,0);
                g.pose().scale(progress,1,1);
                g.fillGradient(0,0,112,16,0xFF97D8DE,0xFF59B6C8);
            }finally{g.pose().popPose();}
        }
        boolean paused=!menu.brewCanRun();
        centered(g,msg(paused?"brew_paused":"brew_progress",Mth.floor(progress*100)),176,94,116,TEXT_PRIMARY);
    }

    private void terminalMeter(GuiGraphics g,int y,Component label,int p,int tint){
        g.drawString(font,label,178,y,TEXT_MUTED,false);
        String v=p+"%";
        g.drawString(font,v,315-font.width(v),y,TEXT_PRIMARY,false);
        g.fill(178,y+9,315,y+12,0xFFBACDDB);
        if(p>0)g.fill(178,y+9,178+137*p/100,y+12,tint);
    }
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        long now=System.nanoTime();
        displayedEnergy=energyGauge.sample(menu.energyStored(),now);
        boolean brewing=menu.brewing();
        if(brewing&&!wasBrewing)brewGauge=new dev.xgeneration.EnergyGaugeMotion();
        displayedBrew=brewing?brewGauge.sample(menu.brewProgress(),now):0;
        wasBrewing=brewing;
        boolean scanning=menu.scanning();
        if(scanning&&!wasScanning)scanGauge=new dev.xgeneration.EnergyGaugeMotion();
        displayedScan=scanning?scanGauge.sample(menu.scanProgress(),now):0;
        wasScanning=scanning;
        super.render(g,x,y,partial);
        renderTooltip(g,x,y);
        if(!menu.storageMode()&&hit(x-leftPos,y-topPos,98,181,65,21)
            &&(cell(Genetics.WATER_BAY).isEmpty()||!hit(x-leftPos,y-topPos,146,184,16,16)))
            g.renderTooltip(font,msg("water_amount",menu.waterMb(),Genetics.WATER_CAPACITY),x,y);
        if(!menu.storageMode()&&hit(x-leftPos,y-topPos,176,88,116,20)&&raw()&&analysis().ready()&&!menu.brewing()){
            if(!cell(Genetics.BOTTLE_BAY).is(net.minecraft.world.item.Items.GLASS_BOTTLE))
                g.renderTooltip(font,msg("insert_bottle"),x,y);
            else if(menu.waterMb()<Genetics.BREW_WATER)g.renderTooltip(font,msg("need_water",Genetics.BREW_WATER),x,y);
            else if(menu.energyAvailable()<Genetics.BREW_ENERGY)g.renderTooltip(font,msg("need_power",Genetics.BREW_ENERGY),x,y);
            else if(!menu.canBottle()&&!menu.scanning())g.renderTooltip(font,msg(fur()?"fur_owner":"reagents"),x,y);
        }
        if(hit(x-leftPos,y-topPos,322,29,8,173))g.renderTooltip(font,msg("energy_amount",Math.round(displayedEnergy),Genetics.ENERGY_CAPACITY),x,y);
    }

    private static ResourceLocation noiseTexture() {
        if (acrylicNoiseTex == null) {
            int size = 64;
            NativeImage img = new NativeImage(NativeImage.Format.RGBA, size, size, false);
            Random rng = new Random(0x5847454EL);
            for (int py = 0; py < size; py++) {
                for (int px = 0; px < size; px++) {
                    int lum = rng.nextBoolean() ? 255 : 212;
                    int alpha = 7 + rng.nextInt(12);
                    int abgr = (alpha << 24) | (lum << 16) | (lum << 8) | lum;
                    img.setPixelRGBA(px, py, abgr);
                }
            }
            acrylicNoiseTex = Minecraft.getInstance().getTextureManager().register("xgeneration_acrylic_noise", new DynamicTexture(img));
        }
        return acrylicNoiseTex;
    }

    private static TextureTarget ensureTarget(TextureTarget target, int w, int h) {
        if (target == null || target.width != w || target.height != h) {
            if (target != null) target.destroyBuffers();
            target = new TextureTarget(w, h, false, Minecraft.ON_OSX);
        }
        target.setFilterMode(GL11.GL_LINEAR);
        RenderSystem.bindTexture(target.getColorTextureId());
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        return target;
    }

    private static void renderFrostedBackdrop(GuiGraphics g, int x, int y, int w, int h) {
        var minecraft = Minecraft.getInstance();
        int screenWidth = g.guiWidth(), screenHeight = g.guiHeight();
        if (minecraft == null || screenWidth <= 0 || screenHeight <= 0) return;
        RenderTarget main = minecraft.getMainRenderTarget();
        int mw = main.width;
        int mh = main.height;
        if (mw <= 0 || mh <= 0) return;

        g.flush();

        int w1 = Math.max(2, mw / 5);
        int h1 = Math.max(2, mh / 5);
        int w2 = Math.max(2, mw / 14);
        int h2 = Math.max(2, mh / 14);
        blurStep1 = ensureTarget(blurStep1, w1, h1);
        blurStep2 = ensureTarget(blurStep2, w2, h2);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blurStep1.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, mw, mh, 0, 0, w1, h1, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, blurStep1.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, blurStep2.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, w1, h1, 0, 0, w2, h2, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);

        main.bindWrite(false);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, main.frameBufferId);

        g.fill(0, 0, screenWidth, screenHeight, 0x26000000);
        g.flush();

        int ix0 = x + 1, iy0 = y + 1, ix1 = x + w - 1, iy1 = y + h - 1;
        float u0 = (float) ix0 / (float) screenWidth;
        float u1 = (float) ix1 / (float) screenWidth;
        float v0 = 1.0f - (float) iy0 / (float) screenHeight;
        float v1 = 1.0f - (float) iy1 / (float) screenHeight;
        float du = 0.75f / (float) w2;
        float dv = 0.75f / (float) h2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, blurStep2.getColorTextureId());
        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);

        Matrix4f mat = g.pose().last().pose();
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0, v0, u1, v1, 1.0f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 - dv, u1 - du, v1 - dv, 0.28f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 - dv, u1 + du, v1 - dv, 0.25f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 - du, v0 + dv, u1 - du, v1 + dv, 0.22f);
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, u0 + du, v0 + dv, u1 + du, v1 + dv, 0.20f);

        RenderSystem.setShaderTexture(0, noiseTexture());
        float nu = (ix1 - ix0) / 64.0f;
        float nv = (iy1 - iy0) / 64.0f;
        blitBlurQuad(mat, ix0, iy0, ix1, iy1, 0.0f, 0.0f, nu, nv, 1.0f);

        RenderSystem.setShaderColor(1.0f, 1.0f, 1.0f, 1.0f);
        RenderSystem.enableDepthTest();
    }

    private static void blitBlurQuad(Matrix4f mat, int x0, int y0, int x1, int y1,
                                     float u0, float v0, float u1, float v1, float alpha) {
        var buf = Tesselator.getInstance().getBuilder();
        buf.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        buf.vertex(mat, x0, y1, 0).uv(u0, v1).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x1, y1, 0).uv(u1, v1).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x1, y0, 0).uv(u1, v0).color(1f, 1f, 1f, alpha).endVertex();
        buf.vertex(mat, x0, y0, 0).uv(u0, v0).color(1f, 1f, 1f, alpha).endVertex();
        BufferUploader.drawWithShader(buf.end());
    }
    public static void drawGlassWindow(GuiGraphics g,int x,int y,int w,int h,int mx,int my){
        // 1. Real-time frosted glass blur of the world behind the window
        renderFrostedBackdrop(g, x, y, w, h);

        // 2. Soft drop shadow + translucent acrylic glass tint & specular highlight frame
        g.fill(x + 2, y + h, x + w + 2, y + h + 3, 0x28000000);
        g.fill(x + w, y + 3, x + w + 2, y + h, 0x24000000);
        g.fillGradient(x + 1, y + 1, x + w - 1, y + h - 1, GLASS_TINT_TOP, GLASS_TINT_BOTTOM);
        g.fillGradient(x + 1, y + 1, x + w - 1, y + 54, GLASS_SHEEN_TOP, GLASS_SHEEN_BOTTOM);
        drawOutline(g, x + 1, y + 1, w - 2, h - 2, GLASS_INNER_HIGHLIGHT);
        drawRoundedBorder(g, x, y, w, h, GLASS_OUTER_BORDER);

        // Top title bar separator & opaque minimal window controls (-, [], x)
        g.fill(x + 2, y + 19, x + w - 2, y + 20, GLASS_DIVIDER);
        int closeX = x + w - 22;
        boolean closeHover = hit(mx, my, closeX, y + 1, 21, 18);
        if (closeHover) {
            g.fill(closeX, y + 1, x + w - 1, y + 19, CLOSE_HOVER);
        }
        g.fill(x + w - 57, y + 10, x + w - 49, y + 11, TEXT_MUTED);
        drawOutline(g, x + w - 39, y + 6, 8, 8, TEXT_MUTED);
        int xColor = closeHover ? 0xFFFFFFFF : TEXT_MUTED;
        for (int k = 0; k < 7; k++) {
            g.fill(closeX + 7 + k, y + 7 + k, closeX + 8 + k, y + 8 + k, xColor);
            g.fill(closeX + 13 - k, y + 7 + k, closeX + 14 - k, y + 8 + k, xColor);
        }
    }

    public static void drawRoundedPanel(GuiGraphics g, int x, int y, int w, int h, int fill, int border) {
        g.fill(x + 1, y + 1, x + w - 1, y + h - 1, fill);
        drawRoundedBorder(g, x, y, w, h, border);
    }

    private static void drawRoundedBorder(GuiGraphics g, int x, int y, int w, int h, int border) {
        g.fill(x + 1, y, x + w - 1, y + 1, border);
        g.fill(x + 1, y + h - 1, x + w - 1, y + h, border);
        g.fill(x, y + 1, x + 1, y + h - 1, border);
        g.fill(x + w - 1, y + 1, x + w, y + h - 1, border);
    }

    private static void drawOutline(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private static void drawDashedBox(GuiGraphics g, int x, int y, int w, int h, int color) {
        for (int dx = 0; dx < w; dx += 4) {
            int len = Math.min(2, w - dx);
            g.fill(x + dx, y, x + dx + len, y + 1, color);
            g.fill(x + dx, y + h - 1, x + dx + len, y + h, color);
        }
        for (int dy = 0; dy < h; dy += 4) {
            int len = Math.min(2, h - dy);
            g.fill(x, y + dy, x + 1, y + dy + len, color);
            g.fill(x + w - 1, y + dy, x + w, y + dy + len, color);
        }
    }
}
