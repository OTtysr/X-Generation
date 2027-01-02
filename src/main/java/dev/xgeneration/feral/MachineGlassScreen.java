package dev.xgeneration.feral;

import dev.xgeneration.genetics.GeneScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;

abstract class MachineGlassScreen<T extends AbstractContainerMenu> extends AbstractContainerScreen<T> {
    static final int INK=0xff15191f, MUTED=0xff4f5a66, BLUE=0xff0067c0, AMBER=0xff8b450a;
    MachineGlassScreen(T menu,Inventory inv,Component title){super(menu,inv,title);}

    @Override public boolean mouseClicked(double x,double y,int button){
        if(button==0 && isHovering(imageWidth-22,1,21,18,x,y)){
            Minecraft.getInstance().getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance
                .forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK,1f));
            onClose();
            return true;
        }
        return super.mouseClicked(x,y,button);
    }

    void glass(GuiGraphics g,int mx,int my){
        GeneScreen.drawGlassWindow(g,leftPos,topPos,imageWidth,imageHeight,mx,my);
    }

    void card(GuiGraphics g,int x,int y,int w,int h){
        GeneScreen.drawRoundedPanel(g,leftPos+x,topPos+y,w,h,0x76ffffff,0x90cbd5e0);
    }

    void drawSlots(GuiGraphics g,int mx,int my,int highlighted){
        for(var slot:menu.slots){
            int x=leftPos+slot.x,y=topPos+slot.y;
            boolean focused=isHovering(slot.x,slot.y,16,16,mx,my);
            int border=focused||slot.index==highlighted?BLUE:0x9699adbc;
            g.fill(x-1,y-1,x+17,y+17,border);
            g.fill(x,y,x+16,y+16,focused?0xffe2f1ff:0xddedf4fa);
        }
    }

    void fluidGauge(GuiGraphics g,int dx,int dy,int w,int h,float amount,int capacity,boolean hot){
        int x=leftPos+dx,y=topPos+dy,r=x+w,b=y+h;
        g.fill(x-1,y-1,r+1,b+1,0xff7892a5);
        g.fill(x,y,r,b,0xffd8e6ef);
        g.fill(x+1,y+1,r-1,b-1,0xffa8c3d5);
        g.fill(x+1,y+1,x+3,b-1,0xffc5d9e6);
        g.fill(r-3,y+1,r-1,b-1,0xff8ba9bf);
        int inner=h-2;
        float exact=Math.max(0,Math.min(inner,amount*inner/capacity));
        int filled=(int)exact;
        int faint=Math.round((exact-filled)*255);
        if(faint>0)g.fill(x+1,b-2-filled,r-1,b-1-filled,(faint<<24)|(hot?0xffde75:0x97e3ff));
        if(filled<=0)return;
        int surface=b-1-filled;
        g.fillGradient(x+1,surface,r-1,b-1,hot?0xffffa33b:0xff3aabf3,hot?0xffd64009:0xff136ab8);
        g.fill(x+2,surface,x+3,b-1,hot?0x66fff2a1:0x669ceaff);
        g.fill(r-3,surface,r-1,b-1,hot?0x66a52b09:0x66245393);
        g.fill(x+1,surface,r-1,surface+1,hot?0xffffde75:0xff97e3ff);
    }

    void fluidGaugeColored(GuiGraphics g,int dx,int dy,int w,int h,float amount,int capacity,int rgb24){
        if(rgb24==0){fluidGauge(g,dx,dy,w,h,amount,capacity,false);return;}
        int x=leftPos+dx,y=topPos+dy,r=x+w,b=y+h;
        g.fill(x-1,y-1,r+1,b+1,0xff7892a5);
        g.fill(x,y,r,b,0xffd8e6ef);
        g.fill(x+1,y+1,r-1,b-1,0xffa8c3d5);
        g.fill(x+1,y+1,x+3,b-1,0xffc5d9e6);
        g.fill(r-3,y+1,r-1,b-1,0xff8ba9bf);
        int inner=h-2;
        float exact=Math.max(0,Math.min(inner,amount*inner/capacity));
        int filled=(int)exact;
        int cr=(rgb24>>16)&255, cg=(rgb24>>8)&255, cb=rgb24&255;
        int topCol=0xff000000|(Math.min(255,cr+36)<<16)|(Math.min(255,cg+36)<<8)|Math.min(255,cb+36);
        int botCol=0xff000000|((cr*3/4)<<16)|((cg*3/4)<<8)|(cb*3/4);
        int surfCol=0xff000000|(Math.min(255,cr+72)<<16)|(Math.min(255,cg+72)<<8)|Math.min(255,cb+72);
        int faint=Math.round((exact-filled)*255);
        if(faint>0)g.fill(x+1,b-2-filled,r-1,b-1-filled,(faint<<24)|(surfCol&0xffffff));
        if(filled<=0)return;
        int surface=b-1-filled;
        g.fillGradient(x+1,surface,r-1,b-1,topCol,botCol);
        g.fill(x+2,surface,x+3,b-1,0x55ffffff);
        g.fill(r-3,surface,r-1,b-1,0x44000000);
        g.fill(x+1,surface,r-1,surface+1,surfCol);
    }

    static final class GlassButton extends Button {
        GlassButton(int x,int y,int w,int h,Component title,OnPress press){super(x,y,w,h,title,press,DEFAULT_NARRATION);}
        @Override protected void renderWidget(GuiGraphics g,int mx,int my,float partial){
            int fill=active?(isHoveredOrFocused()?0xff005a9e:BLUE):0xffdde2e8;
            int frame=active?fill:0xffc5cdd6;
            GeneScreen.drawRoundedPanel(g,getX(),getY(),getWidth(),getHeight(),fill,frame);
            g.drawCenteredString(Minecraft.getInstance().font,getMessage(),getX()+getWidth()/2,
                getY()+(getHeight()-8)/2,active?0xffffffff:0xff7d8792);
        }
    }
}
