package dev.xgeneration.phoenixfive;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Depth-tested glowing scars, deliberately not a camera-origin beam. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class PhoenixCrossClient {
    private static final int MAX_OWNERS = 12;
    private static final int MAX_POINTS = 100;
    private static final int PREVIEW_LIFE = 88;
    private static final int BURST_LIFE = 45;
    private static final int WING_EMBER_LIFE = 24;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final Vec3 EAST = new Vec3(1, 0, 0);
    private static final Vec3 SOUTH = new Vec3(0, 0, 1);
    private static final int RED = 0xf13a12, AMBER = 0xff962a, GOLD = 0xffc965, WHITE = 0xffefb2;
    // White texel on the existing energy atlas. Gradients come from vertex alpha, not texture tiling.
    private static final float U = 64.5f / 128f, V = 48.5f / 128f;
    private static final RenderType TYPE = RenderType.entityTranslucentEmissive(
        XGeneration.id("textures/vfx/energy_beam.png"), false);
    private static final RenderType UNDER = RenderType.entityNoOutline(
        XGeneration.id("textures/vfx/energy_beam.png"));
    private static final MultiBufferSource.BufferSource UNDER_BUFFERS =
        MultiBufferSource.immediate(new BufferBuilder(32768));
    private static final MultiBufferSource.BufferSource BUFFERS =
        MultiBufferSource.immediate(new BufferBuilder(65536));
    private static final Map<Integer, Cross> ACTIVE = new LinkedHashMap<>();
    private static ClientLevel ownerLevel;

    private record Cross(List<Vec3> first, List<Vec3> second, Vec3 intersection,
                         boolean erupt, long ageOrigin, long updated, long armOrigin) {
        Vec3 junction() { return intersection; }
    }

    private PhoenixCrossClient() {}

    public static void receive(List<Vec3> first, List<Vec3> second, Vec3 intersection, boolean erupt) {
        receive(-1, first, second, intersection, erupt);
    }

    /** The extra overload permits independent snapshots if the network layer has the caster ID. */
    public static void receive(int owner, List<Vec3> first, List<Vec3> second, Vec3 intersection, boolean erupt) {
        Minecraft mc = Minecraft.getInstance();
        if (!mc.isSameThread()) {
            mc.execute(() -> receive(owner, first, second, intersection, erupt));
            return;
        }
        ClientLevel level = mc.level;
        if (!onLevel(level)) return;
        if ((first == null || first.isEmpty()) && (second == null || second.isEmpty())) {
            ACTIVE.remove(owner);
            return;
        }
        List<Vec3> a = copy(first), b = copy(second);
        if (a.isEmpty() && b.isEmpty()) return;
        long now = level.getGameTime();
        Cross previous = ACTIVE.remove(owner);
        long origin = erupt || previous == null || previous.erupt ? now : previous.ageOrigin;
        long armed = !erupt && finite(intersection)
            ? previous != null && !previous.erupt && previous.armOrigin >= 0 ? previous.armOrigin : now : -1;
        ACTIVE.put(owner, new Cross(a, b, finite(intersection) ? intersection : null, erupt, origin, now, armed));
        if (ACTIVE.size() > MAX_OWNERS) ACTIVE.remove(ACTIVE.keySet().iterator().next());
    }

    /** True while this caster is tracing or bursting, without granting Wrath's gameplay state. */
    public static boolean showWings(int ownerId) {
        ClientLevel level = Minecraft.getInstance().level;
        if (!onLevel(level)) return false;
        Cross cross = ACTIVE.get(ownerId);
        return cross != null
            && level.getGameTime() - cross.updated < (cross.erupt ? WING_EMBER_LIFE : PREVIEW_LIFE);
    }

    private static boolean finite(Vec3 p) {
        return p != null && Double.isFinite(p.x) && Double.isFinite(p.y) && Double.isFinite(p.z);
    }

    private static List<Vec3> copy(List<Vec3> input) {
        if (input == null || input.isEmpty()) return List.of();
        List<Vec3> out = new ArrayList<>(Math.min(input.size(), MAX_POINTS));
        // Preserve both ends when a source samples more densely than the renderer budget.
        int count = Math.min(input.size(), MAX_POINTS);
        for (int i = 0; i < count; i++) {
            int index = count == 1 ? 0 : (int) ((long) i * (input.size() - 1) / (count - 1));
            Vec3 p = input.get(index);
            if (finite(p) && (out.isEmpty() || p.distanceToSqr(out.get(out.size() - 1)) > 1e-5)) out.add(p);
        }
        return List.copyOf(out);
    }

    private static boolean onLevel(ClientLevel level) {
        if (ownerLevel != level) {
            ACTIVE.clear();
            ownerLevel = level;
        }
        return level != null;
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        ACTIVE.clear();
        ownerLevel = null;
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        ClientLevel level = Minecraft.getInstance().level;
        if (!onLevel(level)) return;
        long now = level.getGameTime();
        ACTIVE.values().removeIf(cross -> now - cross.updated >= (cross.erupt ? BURST_LIFE : PREVIEW_LIFE));
    }


    @SubscribeEvent
    public static void onRender(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()
            || !onLevel(Minecraft.getInstance().level) || ACTIVE.isEmpty()) return;
        long now = ownerLevel.getGameTime();
        Vec3 eye = e.getCamera().getPosition();
        PoseStack.Pose pose = e.getPoseStack().last();
        // Lit smoke/dark fissure pass and emissive flame pass are fully completed separately.
        Draw shade = new Draw(pose, UNDER_BUFFERS.getBuffer(UNDER), eye, false);
        for (Cross c : ACTIVE.values()) {
            if (!nearEffect(c, eye)) continue;
            float age = Math.max(0, now - c.ageOrigin + e.getPartialTick());
            float fade = life(c.erupt, age, now - c.updated);
            ground(shade, c.first, c.erupt, age, fade);
            ground(shade, c.second, c.erupt, age, fade);
            if (c.junction() != null && c.erupt && age > 5)
                soot(shade, c.junction(), age, fade);
        }
        UNDER_BUFFERS.endBatch(UNDER);

        Draw d = new Draw(pose, BUFFERS.getBuffer(TYPE), eye, true);
        for (Cross c : ACTIVE.values()) {
            if (!nearEffect(c, eye)) continue;
            float age = Math.max(0, now - c.ageOrigin + e.getPartialTick());
            float armed = c.armOrigin >= 0 ? Math.max(0, now - c.armOrigin + e.getPartialTick()) : -1;
            float fade = life(c.erupt, age, now - c.updated);
            Vec3 junction = c.junction();
            if (!c.erupt) {
                preview(d, c.first, age, fade, 0);
                preview(d, c.second, age, fade, 2);
                if (junction != null && armed >= 0) focus(d, junction, c.first, c.second, armed, fade);
            } else {
                // Both ignite on the same server tick. The visible impulse follows the authored marks outward.
                eruptLine(d, c.first, junction != null ? junction : middle(c.first), age, 0);
                eruptLine(d, c.second, junction != null ? junction : middle(c.second), age, 3);
                if (junction != null) {
                    PhoenixCrossCorona.drawCameraLocal(d.vertices(), pose.pose(), pose.normal(), junction, eye, age, true);
                    PhoenixCrossWave.draw(d.vertices(), pose.pose(), pose.normal(), junction, eye, age, true);
                    releaseSeal(d, junction, age);
                } else {
                    minorBloom(d, middle(c.first), age);
                    minorBloom(d, middle(c.second), age);
                }
            }
        }
        BUFFERS.endBatch(TYPE);
    }

    private static boolean nearEffect(Cross c, Vec3 at) {
        Vec3 a = c.first.isEmpty() ? (c.second.isEmpty() ? null : c.second.get(0)) : c.first.get(0);
        return a != null && a.distanceToSqr(at) < 104 * 104;
    }

    private static float life(boolean erupt, float age, float unsynced) {
        return erupt ? 1f - smooth(25, BURST_LIFE, age)
                     : 1f - smooth(PREVIEW_LIFE-13, PREVIEW_LIFE, unsynced);
    }

    private static float smooth(float begin, float end, float t) {
        float x = Mth.clamp((t-begin)/(end-begin),0,1);
        return x*x*(3f-2f*x);
    }

    private static Vec3 middle(List<Vec3> line) {
        if (line.isEmpty()) return null;
        int i=line.size()/2;
        return line.size()%2 == 0 ? line.get(i-1).lerp(line.get(i),.5) : line.get(i);
    }

    private static void minorBloom(Draw d, Vec3 at, float age) {
        if (at==null) return;
        PhoenixCrossCorona.drawCameraLocal(d.vertices(), d.pose().pose(), d.pose().normal(), at, d.cam(), age, false);
        PhoenixCrossWave.draw(d.vertices(), d.pose().pose(), d.pose().normal(), at, d.cam(), age, false);
    }

    private static void ground(Draw d, List<Vec3> line, boolean erupted, float age, float fade) {
        if (fade<.01f) return;
        for (int i=1;i<line.size();i++) {
            Vec3 a=line.get(i-1).add(0,.045,0), b=line.get(i).add(0,.045,0);
            Vec3 sa=side(line,i-1), sb=side(line,i);
            float fadeOut=erupted ? 1f-smooth(34,45,age) : 1f;
            double spread=erupted ? .76 + .29*smooth(1,8,age): .32;
            bands(d,a,b,sa,sb,spread,0x291622,.48f*fadeOut*fade,.48f*fadeOut*fade);
            bands(d,a.add(0,.004,0),b.add(0,.004,0),sa,sb,spread*.37,0x220a11,.65f*fadeOut*fade,.65f*fadeOut*fade);
        }
    }

    private static void preview(Draw d, List<Vec3> line, float age, float fade, int seed) {
        if (line.size()==1) { ember(d,line.get(0).add(0,.06,0),.14,AMBER,.65f*fade); return; }
        for (int i=1;i<line.size();i++) {
            Vec3 a=line.get(i-1).add(0,.055,0), b=line.get(i).add(0,.055,0);
            Vec3 sa=side(line,i-1), sb=side(line,i);
            Vec3 aVert=tangent(line,i-1).cross(sa).normalize(), bVert=tangent(line,i).cross(sb).normalize();
            float pulse=.65f+.35f*Mth.sin(age*.14f+i*.9f+seed);
            float tail=i>=line.size()-2 ? 1f : .73f;
            bands(d,a,b,sa,sb,.235,0xc13019,.38f*fade,.38f*fade);
            bands(d,a,b,sa,sb,.107,AMBER,.78f*tail*fade,.78f*tail*fade);
            bands(d,a,b,aVert,bVert,.065,GOLD,.64f*tail*fade,.64f*tail*fade);
            if (i%3==1) ember(d,a.lerp(b,.4).add(0,.12+(age%8)*.028,0),.055,AMBER,.49f*fade*pulse);
        }
    }

    private static void eruptLine(Draw d, List<Vec3> line, Vec3 center, float age, int seed) {
        if (line.size()<2 || center==null) return;
        for (int i=1;i<line.size();i++) {
            Vec3 a=line.get(i-1).add(0,.065,0), b=line.get(i).add(0,.065,0);
            Vec3 sa=side(line,i-1), sb=side(line,i);
            Vec3 av=tangent(line,i-1).cross(sa).normalize(), bv=tangent(line,i).cross(sb).normalize();
            Vec3 mid=a.lerp(b,.5);
            float delay=(float)Math.min(4.0,mid.distanceTo(center)*.31);
            float local=age-delay;
            if (local<0) {
                bands(d,a,b,sa,sb,.18,AMBER,.56f,.56f);
                continue;
            }
            float flash=(1f-smooth(2,12,local))*(.54f+.46f*smooth(0,1.6f,local));
            float after=1f-smooth(11,41,local);
            double width=.10+.70*flash+.19*after;
            bands(d,a,b,sa,sb,width,0xd22915,.70f*flash+.20f*after,.70f*flash+.20f*after);
            bands(d,a.add(0,.012,0),b.add(0,.012,0),sa,sb,width*.53,0xff6c20,.86f*flash+.28f*after,.86f*flash+.28f*after);
            bands(d,a.add(0,.028,0),b.add(0,.028,0),sa,sb,width*.22,GOLD,.88f*flash+.31f*after,.88f*flash+.31f*after);
            bands(d,a,b,av,bv,.055f+.28f*flash,WHITE,.91f*flash+.09f*after,.91f*flash+.09f*after);
            if (local<20) {
                int n=Mth.clamp((int)Math.ceil(a.distanceTo(b)*1.75),1,7);
                for (int k=0;k<n;k++) {
                    float factor=(k+.46f)/n;
                    Vec3 p=a.lerp(b,factor);
                    Vec3 side=sa.lerp(sb,factor).normalize();
                    double h=hash(i*31+k*7+seed*117+5);
                    float r=(float)(.44+h*.56);
                    float build=smooth(.2f,4.2f,local);
                    float fall=1f-smooth(6,18,local);
                    double vertical=(.42+1.9*h+1.4*Math.exp(-p.distanceTo(center)*.22))*build*fall;
                    if (vertical>.06) jet(d,p,side,vertical,.18+.31*flash*r, local,i*8+k+seed*27,flash,fall);
                }
            }
            if ((i+seed)%2==0 && local>3 && local<34) {
                double f=hash(i*121+seed*15);
                double rad=local*(.038+.024*f);
                Vec3 p=mid.add(sa.scale((f-.45)*rad)).add(0,.15+local*(.031+.11*f)-.0015*local*local,0);
                Vec3 end=p.add(sa.scale(.21*(f-.4))).add(0,.23+.25*f,0);
                Vec3 c=end.subtract(p).cross(p.subtract(d.cam)).normalize();
                bands(d,p,end,c,c,.028+f*.023,f>.64?GOLD:RED,.84f*after,.04f);
            }
        }
    }

    /** Each plume is a small cross-shaped 3-D flame ribbon, with a cooler trailing point. */
    private static void jet(Draw d,Vec3 start,Vec3 side,double height,double width,
                            float age,int seed,float hot,float fall) {
        Vec3 along=UP.cross(side).normalize();
        double curl=Math.sin(seed*1.73+age*.37);
        Vec3 join=start.add(side.scale(.14*curl)).add(0,height*.40,0);
        Vec3 top=join.add(along.scale(.26+.15*curl)).add(side.scale(.19*curl)).add(0,height*.6,0);
        for (Vec3 a : new Vec3[]{side,along}) {
            feather(d,start,join,top,a,width,RED,.69f*fall);
            feather(d,start.add(0,.035,0),join,top,a,width*.55,AMBER,.86f*fall);
            feather(d,start.add(0,.07,0),join,top,a,width*.23,GOLD,(.53f+.47f*hot)*fall);
        }
    }

    private static void feather(Draw d, Vec3 a,Vec3 b,Vec3 c,Vec3 side,double w,int rgb,float a0) {
        Vec3 s0=side.scale(w), s1=side.scale(w*.63);
        Vec3 normal=b.subtract(a).cross(side).normalize();
        d.quad(a.subtract(s0), a.add(s0), b.add(s1), b.subtract(s1), normal, rgb,a0*.66f,a0*.66f,a0,a0);
        d.quad(b.subtract(s1), b.add(s1), c, c, normal, rgb,a0,a0,0f,0f);
    }

    private static void focus(Draw d, Vec3 at,List<Vec3> a,List<Vec3> b,float t,float fade) {
        float charge=smooth(0,6,t)*fade;
        Vec3 p=at.add(0,.17,0);
        ring(d,p,2.58-.92*charge,.061,GOLD,.64f*fade,t*.08,5, .20);
        ring(d,p,1.46-.56*charge,.028,AMBER,.70f*fade,-t*.10,7,.25);
        ring(d,p,2.85,.065,0x9d4028,.52f*fade,0,16,.58);
        Vec3 left=crossingAxis(a,at,EAST), right=crossingAxis(b,at,SOUTH);
        axis(d,p,left,.92+.44*charge,.46f*charge);
        axis(d,p,right,.92+.44*charge,.46f*charge);
        for (int i=0;i<16;i++) {
            double phi=6.283185307*i/16.0, radius=2.35-1.90*charge;
            Vec3 q=p.add(Math.cos(phi)*radius,.17+.55*hash(i),Math.sin(phi)*radius);
            Vec3 tail=q.lerp(p,.22);
            Vec3 s=q.subtract(tail).cross(q.subtract(d.cam)).normalize();
            bands(d,q,tail,s,s,.026, i%3==0?WHITE:AMBER, 0f,.68f*fade);
        }
        ember(d,p.add(0,.2,0),.20+.35*charge,GOLD,.91f*charge);
    }

    private static void releaseSeal(Draw d, Vec3 at,float age) {
        float peak=1f-smooth(1,9,age);
        float stayed=1f-smooth(12,41,age);
        Vec3 p=at.add(0,.19,0);
        float radius=2.7f + 1.22f*smooth(0,10,age);
        ring(d,p,radius,.082,0xff6b2a,.60f*stayed,age*.021,12,.31);
        ring(d,p.add(0,.22,0),1.3+1.8*smooth(0,9,age),.05,GOLD,.78f*peak,-age*.08,6,.25);
        ring(d,p,1.8+1.28*smooth(1,23,age),.036,RED,.42f*stayed,-age*.03,18,.53);
    }

    private static void ring(Draw d,Vec3 p,double r,double w,int rgb,float a,double phase,int glyphs,double gap) {
        if (a<.012f) return;
        double outer=r+w, inner=Math.max(.05,r-w);
        int sub=5;
        for(int i=0;i<glyphs;i++) {
            for(int j=0;j<sub;j++) {
                double t0=6.283185307*(i+(1-gap)*j/sub)/glyphs+phase;
                double t1=6.283185307*(i+(1-gap)*(j+1)/sub)/glyphs+phase;
                Vec3 v0=p.add(Math.cos(t0)*inner,0,Math.sin(t0)*inner);
                Vec3 v1=p.add(Math.cos(t0)*outer,0,Math.sin(t0)*outer);
                Vec3 v2=p.add(Math.cos(t1)*outer,0,Math.sin(t1)*outer);
                Vec3 v3=p.add(Math.cos(t1)*inner,0,Math.sin(t1)*inner);
                float aa=a*(.68f+.32f*(float)Math.sin(Math.PI*(j+.5)/sub));
                d.quad(v0,v1,v2,v3,UP,rgb,aa,aa,aa,aa);
            }
        }
    }

    private static void soot(Draw d,Vec3 center,float age,float fade) {
        float strength=smooth(5,15,age)*(1f-smooth(27,45,age))*fade;
        if (strength<.015f) return;
        for (int i=0;i<18;i++) {
            double a=i*2.39996;
            double r=.12+hash(i*41+3)*age*.092;
            double y=(.017+hash(i*23+6)*.055)*age;
            Vec3 p=center.add(Math.cos(a)*r,y,Math.sin(a)*r);
            Vec3 s=UP.cross(p.subtract(d.cam)).normalize();
            bands(d,p,p.add(0,.34+hash(i*9+55)*.57,0),s,s,.08+age*.014,
                i%3==0 ? 0x48222d : 0x211a29,.22f*strength,0f);
        }
    }

    private static double hash(int i) {
        int k=i*0x45d9f3b;
        k=(k^(k>>>16))*0x45d9f3b;
        return (k&65535)/65535.0;
    }

    private static Vec3 tangent(List<Vec3> points,int i) {
        Vec3 t=points.get(Math.min(points.size()-1,i+1)).subtract(points.get(Math.max(0,i-1)));
        if (t.lengthSqr()<1e-6) {
            int n=i<points.size()-1 ? i+1 : i-1;
            t=points.get(n).subtract(points.get(i)).scale(n>i ? 1 : -1);
        }
        return t.lengthSqr()>=1e-6?t.normalize():EAST;
    }

    private static Vec3 side(List<Vec3> points,int i) {
        Vec3 s=UP.cross(tangent(points,i));
        return s.lengthSqr()>=1e-6?s.normalize():EAST;
    }

    private static Vec3 crossingAxis(List<Vec3> points,Vec3 center,Vec3 fallback) {
        if(points.size()<2)return fallback;
        int closest=0;
        for(int i=1;i<points.size();i++)
            if(points.get(i).distanceToSqr(center)<points.get(closest).distanceToSqr(center))closest=i;
        return tangent(points,closest);
    }

    private static void axis(Draw d,Vec3 origin,Vec3 axis,double r,float a){
        Vec3 s=UP.cross(axis).normalize();
        if(s.lengthSqr()<1e-6)s=EAST;
        for(int sign:new int[]{-1,1}) {
            Vec3 end=origin.add(axis.scale(r*sign));
            bands(d,origin,end,s,s,.23,RED,a*.58f,0);
            bands(d,origin,end,s,s,.087,WHITE,a*.95f,0);
        }
    }

    private static void ember(Draw d,Vec3 p,double size,int rgb,float a) {
        Vec3 s=UP.cross(p.subtract(d.cam)).normalize();
        if(s.lengthSqr()<1e-6)s=EAST;
        bands(d,p.add(0,-size,0),p,s,s,size*.31,rgb,0,a);
        bands(d,p,p.add(0,size,0),s,s,size*.31,rgb,a,0);
    }

    private static void bands(Draw d,Vec3 a,Vec3 b,Vec3 sa,Vec3 sb,double w,int rgb,float f,float t){
        if(sa.lengthSqr()<1e-7||sb.lengthSqr()<1e-7)return;
        Vec3 n=b.subtract(a).cross(sa).normalize(), ao=sa.scale(w),bo=sb.scale(w);
        d.quad(a.subtract(ao),b.subtract(bo),b,a,n,rgb,0,0,t,f);
        d.quad(a,b,b.add(bo),a.add(ao),n,rgb,f,t,0,0);
    }

    private record Draw(PoseStack.Pose pose, VertexConsumer vertices, Vec3 cam, boolean glow) {
        void quad(Vec3 a,Vec3 b,Vec3 c,Vec3 d,Vec3 n,int rgb,float aa,float bb,float cc,float dd) {
            vertex(a,n,rgb,aa); vertex(b,n,rgb,bb); vertex(c,n,rgb,cc); vertex(d,n,rgb,dd);
        }
        void vertex(Vec3 p,Vec3 n,int rgb,float a) {
            Vec3 loc=p.subtract(cam);
            // Depth-tested geometry + local falloff, never a viewport flash.
            float near=Mth.clamp((float)((loc.lengthSqr()-.60)/4.4),0,1);
            int opacity=Math.round(255f*Mth.clamp(a*near,0,glow?.94f:.74f));
            vertices.vertex(pose.pose(),(float)loc.x,(float)loc.y,(float)loc.z)
                .color(rgb>>16&255,rgb>>8&255,rgb&255,opacity).uv(U,V)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(glow?LightTexture.FULL_BRIGHT:LightTexture.pack(10,10))
                .normal(pose.normal(),(float)n.x,(float)n.y,(float)n.z).endVertex();
        }
    }
}
