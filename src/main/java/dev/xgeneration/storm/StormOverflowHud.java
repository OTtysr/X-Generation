package dev.xgeneration.storm;

import java.lang.ref.WeakReference;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;

/** Owner-only meter accent. Progress comes from accepted overflow, never from input or charge pose. */
final class StormOverflowHud {
    private static WeakReference<Player> last=new WeakReference<>(null);
    private static double time=Double.NaN;
    private static float shown;

    private StormOverflowHud() {}

    static void draw(GuiGraphics g,Player actor,int x,int y,int w,int bottom,int filled,int normalAccent) {
        if (actor==null || actor!=Minecraft.getInstance().player) return;
        float pt=Mth.clamp(Minecraft.getInstance().getFrameTime(),0f,1f);
        double clock=actor.tickCount+pt;
        double dt=last.get()==actor && Double.isFinite(time) ? Mth.clamp(clock-time,0,2) : 0;
        if (dt==0 && (last.get()!=actor || clock<time)) shown=0;
        if (last.get()!=actor) last=new WeakReference<>(actor);
        time=clock;

        boolean active=StormControls.overflowFxActive(actor);
        int breakthrough=StormControls.overflowFxBreakthroughTicks(actor);
        if (!active && breakthrough<=0) { shown=0;return; }
        float points=Mth.clamp(StormControls.overflowFxPoints(actor)/(float)StormProgression.OVERLOAD_POINTS,0,1);
        float target=active ? .07f+.93f*points : 0f;
        shown=Mth.lerp((float)(1-Math.exp(-.32*dt)),shown,target);
        float age=20-breakthrough+pt;
        float burst=breakthrough>0 ? 1-smooth((age-1.5f)/17f) : 0;
        float red=Math.max(shown,burst);
        if (red<=.008f) return;

        // Existing meter rectangle and dynamic Palladium position; no extra text or persistent warning.
        float ember=(float)(.5+.5*Math.sin(clock*.76+1.35*Math.sin(clock*.29)));
        float bright=smooth(red);
        int core=mix(normalAccent,mix(0xffee3432,0xffff8a67,ember*.57f),bright);
        int deep=mix(0xff2861ab,mix(0xff6c1028,0xffb91c34,ember*.36f),red);
        int edge=mix(0xd56396c3,mix(0xefc3273f,0xfaff8473,ember*.46f),red);
        g.fill(x-1,y-1,x+w+1,y,edge);
        g.fill(x-1,bottom,x+w+1,bottom+1,edge);
        g.fill(x-1,y,x,bottom,edge);
        g.fill(x+w,y,x+w+1,bottom,edge);
        if (filled<bottom) {
            g.fillGradient(x,filled,x+w,bottom,core,deep);
            g.fill(x,filled,x+w,filled+1,mix(0xffdef4ff,0xffffbdab,bright));
            float run=(float)(clock*.091-Math.floor(clock*.091));
            int height=bottom-filled;
            if (height>4) {
                int trail=bottom-2-(int)((height-3)*run);
                int vivid=Mth.clamp((int)(86*red*(.55f+.45f*ember)),0,255);
                g.fill(x,trail,x+w,trail+1,vivid<<24|0xffb2a0);
            }
        }
        if (breakthrough>0) {
            float pulse=smooth((age+.4f)/2.1f)*(1f-smooth((age-2.35f)/7f));
            int white=(int)(219*pulse)<<24|0xfff0e7;
            int rose=(int)(118*pulse)<<24|0xff493e;
            if (pulse>.015f) {
                g.fill(x-1,y-1,x+w+1,y,white);
                g.fill(x-1,bottom,x+w+1,bottom+1,white);
                g.fill(x-2,y,x-1,bottom,rose);
                g.fill(x+w+1,y,x+w+2,bottom,rose);
            }
        }
    }

    private static int mix(int from,int to,float ratio) {
        int a=(int)Mth.lerp(ratio,from>>>24,to>>>24);
        int r=(int)Mth.lerp(ratio,from>>16&255,to>>16&255);
        int g=(int)Mth.lerp(ratio,from>>8&255,to>>8&255);
        int b=(int)Mth.lerp(ratio,from&255,to&255);
        return a<<24|r<<16|g<<8|b;
    }

    private static float smooth(float x) { float t=Mth.clamp(x,0,1);return t*t*(3-2*t); }
}
