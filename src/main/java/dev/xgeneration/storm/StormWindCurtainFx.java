package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Draws the server-authorized wind curtain only; collision is entirely server-owned. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormWindCurtainFx {
    private static final int RELEASE_TICKS = 4;
    private static final int MAX_VISIBLE = 14;
    private static final double VIEW_SQR = 42 * 42;
    private static final int MIST = 0xD7D8D4, SMOKE = 0x747672, LIGHT = 0xFFF8E9;
    private static final int STORM_EDGE=0x405973, STORM_GLOW=0xD9FAF8, STORM_SURGE=0x81AFC7;
    private static final int FROST_EDGE=0x688AAB, FROST_GLOW=0xE4F7FF, FROST_MIST=0xADD6EB;
    private static final RenderType AIR = CurtainMaterial.createType();
    private static final Map<AbstractClientPlayer, Window> WINDOWS = new HashMap<>();
    private static ClientLevel scene;

    private static final class Window {
        final long start;
        long release = Long.MIN_VALUE, seen, coldAt=Long.MIN_VALUE;
        boolean cold;

        Window(long start) { this.start = start; }
    }

    private record Panel(Vec3 feet, Vec3 forward, Vec3 side,double halfWidth,boolean elite,boolean cold) {
        int edge() { return cold ? FROST_EDGE : elite ? STORM_EDGE : SMOKE; }
        int crest() { return cold ? FROST_GLOW : elite ? STORM_GLOW : LIGHT; }
        int mist() { return cold ? FROST_MIST : elite ? STORM_SURGE : MIST; }

        Vec3 point(double lateral, double height) { return point(lateral,height,0); }

        Vec3 point(double lateral, double height, double lift) {
            double x = Mth.clamp(lateral, -1.0, 1.0) * halfWidth;
            return feet.add(side.scale(x)).add(forward.scale(StormWindCurtain.depth(x,halfWidth)+lift))
                    .add(0, Mth.clamp(height, StormWindCurtain.MIN_HEIGHT, StormWindCurtain.MAX_HEIGHT), 0);
        }
    }

    private StormWindCurtainFx() {}

    private static boolean visible(AbstractClientPlayer player, Vec3 camera) {
        return player.isAlive() && !player.isInvisible() && !player.isSpectator()
                && !player.isPassenger() && player.distanceToSqr(camera) < VIEW_SQR;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc = Minecraft.getInstance();
        if (scene != mc.level) {
            scene = mc.level;
            WINDOWS.clear();
        }
        if (scene == null || mc.player == null) return;
        Vec3 camera = event.getCamera().getPosition();
        float pt = event.getPartialTick();
        long tick = scene.getGameTime();
        double now = tick + pt;
        Matrix4f matrix = event.getPoseStack().last().pose();
        var buffers = mc.renderBuffers().bufferSource();
        var passMaterial = ShaderCompat.lightType(AIR);
        VertexConsumer out = null;
        int drawn = 0, detailed = 0;
        boolean fullDetail=mc.options.particles().get()==ParticleStatus.ALL;
        for (var player : scene.players()) {
            if (!visible(player, camera)) continue;
            boolean held = StormControls.curtainTicks(player) > 0;
            Window w = WINDOWS.get(player);
            if (w == null && !held) continue;
            if (w == null) {
                w = new Window(tick);
                WINDOWS.put(player, w);
            }
            w.seen = tick;
            if (held && tick>=w.coldAt) {
                w.coldAt=tick+8;
                w.cold=StormColdGust.local(scene,player.blockPosition(),BlockPos.containing(player.getEyePosition()));
            }
            if (held) w.release = Long.MIN_VALUE;
            else if (w.release == Long.MIN_VALUE) w.release = tick;
            double tail = held ? 1 : Mth.clamp(1 - (now - w.release) / RELEASE_TICKS, 0, 1);
            if (tail <= 0) {
                WINDOWS.remove(player);
                continue;
            }
            double age = now - w.start;
            if (out == null) out = ShaderCompat.lightBuffer(buffers, passMaterial);
            double gain = Mth.clamp((age + .55) / 2.65, 0, 1) * tail;
            float yaw = Mth.rotLerp(pt, player.yRotO, player.getYRot());
            Vec3 forward = Vec3.directionFromRotation(0, yaw);
            boolean upgraded=StormControls.visualLevelTwo(player), far=player.distanceToSqr(camera)>15*15;
            boolean elite=upgraded && fullDetail && !far && detailed<4;
            if (elite) detailed++;
            Panel surface = new Panel(player.getPosition(pt).subtract(camera), forward,
                    new Vec3(forward.z, 0, -forward.x),StormWindCurtain.halfWidth(upgraded),elite,w.cold);
            draw(out, matrix, surface, age, gain, far);
            if (++drawn >= MAX_VISIBLE) break;
        }
        if (out != null) buffers.endBatch(passMaterial);
        WINDOWS.entrySet().removeIf(entry -> entry.getValue().seen != tick || entry.getKey().isRemoved());
    }

    private static void draw(VertexConsumer out, Matrix4f matrix, Panel panel, double age, double gain,
                             boolean far) {
        int n = far ? 7 : 12;
        double phase = age * .48;
        if (panel.elite) stormShear(out,matrix,panel,phase,gain);
        // The broad center is intentionally empty. It is a wind deflection, not opaque armor.
        belt(out, matrix, panel, -.97, .97, .34, .15, -.065, phase, n, gain, true);
        belt(out, matrix, panel, -.93, .93, 2.02, .095, .075, -phase * .78, n, gain * .82, true);
        for (int sign : new int[]{-1, 1}) {
            sideFlow(out, matrix, panel, sign, phase, n, gain);
            if (!far) {
                double shift = Math.sin(phase * .72 + sign) * .065;
                belt(out, matrix, panel, sign * .98, sign * .55 + shift, .97 + shift,
                        .073, -.22 * sign, phase + sign, 6, gain * .72, false);
                belt(out, matrix, panel, sign * .98, sign * .70 - shift, 1.58 + shift,
                        .055, -.12 * sign, phase + 1.8 * sign, 6, gain * .53, false);
            }
        }
        if (panel.cold && !far) frostSpecks(out,matrix,panel,age,gain);
        // Wind races outward from the lower center at cast, then breaks around the edge.
        double spread = Mth.clamp(age / 6.0, 0, 1);
        if (age < 11) {
            double fade = gain * Mth.clamp((11 - age) / 8.0, 0, 1);
            for (int s : new int[]{-1, 1}) {
                double inner = s * (.10 + .40 * spread), outer = s * (.59 + .38 * spread);
                belt(out, matrix, panel, inner, outer, .68 + .20 * spread, .092,
                        .19, phase - s, n, fade, true);
            }
        }
    }

    private static void frostSpecks(VertexConsumer out,Matrix4f matrix,Panel panel,double age,double gain) {
        for (int i=0;i<8;i++) {
            double phase=age/(6.8+i%3*.8)+i*.381, t=phase-Math.floor(phase);
            int sign=(i&1)==0 ? -1 : 1;
            double u=sign*(.41+.55*t), y=.30+(i/2)*.45+.11*t;
            Vec3 a=panel.point(u-sign*.14,y-.025,.027),b=panel.point(u,y,.050);
            Vec3 span=new Vec3(0,.031+(i%3)*.012,0);
            int alpha=(int)(138*gain*Math.sin(Math.PI*t));
            feather(out,matrix,a,b,a.subtract(span),b.subtract(span),a.add(span),b.add(span),0,alpha,FROST_GLOW);
        }
    }

    private static void stormShear(VertexConsumer out, Matrix4f matrix, Panel panel, double phase, double gain) {
        // Split layered pressure sheets along the flanks rather than blacking out the center.
        for (int side : new int[]{-1,1}) for (int band=0;band<2;band++) for (int i=0;i<9;i++) {
            double a=i/9.0,b=(i+1)/9.0;
            double u0=side*(.19+.80*a),u1=side*(.19+.80*b);
            double curve0=Math.sin(phase*.62+a*4.8+side*2+band), curve1=Math.sin(phase*.62+b*4.8+side*2+band);
            double y0=.54+band*.63+.48*a*a+.075*curve0, y1=.54+band*.63+.48*b*b+.075*curve1;
            double taper0=Math.sin(Math.PI*a),taper1=Math.sin(Math.PI*b);
            double d0=.09+.15*a+.025*curve0,d1=.09+.15*b+.025*curve1;
            double w0=.033+(.10+.14*a)*taper0,w1=.033+(.10+.14*b)*taper1;
            Vec3 p0=panel.point(u0,y0,d0),p1=panel.point(u1,y1,d1);
            Vec3 lower0=panel.point(u0,y0-w0,d0-.025),lower1=panel.point(u1,y1-w1,d1-.025);
            Vec3 upper0=panel.point(u0,y0+w0,d0+.04),upper1=panel.point(u1,y1+w1,d1+.04);
            int a0=(int)(gain*taper0*(109+29*curve0)),a1=(int)(gain*taper1*(109+29*curve1));
            feather(out,matrix,p0,p1,lower0,lower1,upper0,upper1,a0,a1,panel.cold?FROST_EDGE:STORM_EDGE);
            feather(out,matrix,p0,p1,p0.lerp(lower0,.44),p1.lerp(lower1,.44),
                    p0.lerp(upper0,.63),p1.lerp(upper1,.63),a0*3/4,a1*3/4,panel.cold?FROST_MIST:STORM_SURGE);
        }
    }

    private static void belt(VertexConsumer out, Matrix4f matrix, Panel panel, double from, double to,
                             double baseY, double width, double curl, double phase, int n, double gain,
                             boolean strong) {
        for (int i = 0; i < n; i++) {
            double a = (double) i / n, b = (double) (i + 1) / n;
            double u0 = from + (to - from) * a, u1 = from + (to - from) * b;
            double end0 = Math.sin(Math.PI * a), end1 = Math.sin(Math.PI * b);
            double y0 = baseY + curl * u0 * u0 + .035 * Math.sin(u0 * 3.2 - phase);
            double y1 = baseY + curl * u1 * u1 + .035 * Math.sin(u1 * 3.2 - phase);
            double w0 = width * (.18 + .82 * end0), w1 = width * (.18 + .82 * end1);
            Vec3 c0 = panel.point(u0, y0), c1 = panel.point(u1, y1);
            Vec3 left0 = panel.point(u0, y0 - w0), left1 = panel.point(u1, y1 - w1);
            Vec3 right0 = panel.point(u0, y0 + w0), right1 = panel.point(u1, y1 + w1);
            int alpha0 = (int) ((strong ? 171 : 145) * gain * end0);
            int alpha1 = (int) ((strong ? 171 : 145) * gain * end1);
            feather(out, matrix, c0, c1, left0, left1, right0, right1, alpha0 * 5 / 6, alpha1 * 5 / 6, panel.edge());
            feather(out, matrix, c0, c1, c0.lerp(left0, .54), c1.lerp(left1, .54),
                    c0.lerp(right0, .54), c1.lerp(right1, .54), alpha0, alpha1, strong ? panel.crest() : panel.mist());
        }
    }

    private static void sideFlow(VertexConsumer out, Matrix4f matrix, Panel panel, int sign, double phase,
                                 int n, double gain) {
        for (int i = 0; i < n; i++) {
            double a = (double) i / n, b = (double) (i + 1) / n;
            double u0 = sign * (.87 + .055 * Math.sin(6 * a - phase));
            double u1 = sign * (.87 + .055 * Math.sin(6 * b - phase));
            double end0 = Math.sin(Math.PI * a), end1 = Math.sin(Math.PI * b);
            double y0 = .31 + 1.72 * a, y1 = .31 + 1.72 * b;
            double w0 = .09 * (.21 + .79 * end0), w1 = .09 * (.21 + .79 * end1);
            Vec3 c0 = panel.point(u0, y0), c1 = panel.point(u1, y1);
            Vec3 inner0 = panel.point(u0 - w0, y0), inner1 = panel.point(u1 - w1, y1);
            Vec3 outer0 = panel.point(u0 + w0, y0), outer1 = panel.point(u1 + w1, y1);
            int alpha0 = (int) (162 * gain * end0), alpha1 = (int) (162 * gain * end1);
            feather(out, matrix, c0, c1, inner0, inner1, outer0, outer1, alpha0, alpha1, panel.edge());
            feather(out, matrix, c0, c1, c0.lerp(inner0, .56), c1.lerp(inner1, .56),
                    c0.lerp(outer0, .56), c1.lerp(outer1, .56), alpha0, alpha1, panel.crest());
        }
    }

    private static void feather(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, Vec3 left0, Vec3 left1,
                                Vec3 right0, Vec3 right1, int aa, int ab, int color) {
        vertex(out, matrix, left0, 0, color); vertex(out, matrix, left1, 0, color);
        vertex(out, matrix, b, ab, color); vertex(out, matrix, a, aa, color);
        vertex(out, matrix, a, aa, color); vertex(out, matrix, b, ab, color);
        vertex(out, matrix, right1, 0, color); vertex(out, matrix, right0, 0, color);
    }

    private static void vertex(VertexConsumer out, Matrix4f matrix, Vec3 point, int alpha, int color) {
        out.vertex(matrix, (float) point.x, (float) point.y, (float) point.z)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
    }

    private static final class CurtainMaterial extends RenderType {
        private CurtainMaterial() {
            super("storm_wind_curtain_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType createType() {
            return create("xgeneration_storm_wind_curtain", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    768, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
