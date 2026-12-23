package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** The same point that Thunderfall uses, marked in the world, not on the HUD. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormLightningMarker {
    private static final int MAX_LOCKS = 18, LOCK_LIFE = 10, BURST_LIFE = 7;
    private static final double TAU = Math.PI * 2;
    private static final int DARK = 0x4D3934, GOLD = 0xFFDE8B, LIGHT = 0xFFF3C5, STATIC = 0xDCD2FC;
    private static final int INDIGO = 0x332863, VIOLET = 0xA68CFF, CYAN = 0xBAE9FF, SILVER = 0xEDF6FF;
    private static final RenderType MARK = MarkerMaterial.createType();
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final Direction[] FACES = {Direction.UP, Direction.NORTH, Direction.SOUTH,
            Direction.EAST, Direction.WEST, Direction.DOWN};
    private static final ArrayDeque<Locked> LOCKS = new ArrayDeque<>();
    private static final ArrayDeque<Burst> BURSTS = new ArrayDeque<>();
    private static ClientLevel level;

    private record Sheet(Vec3 center, Vec3 normal, Vec3 x, Vec3 z) {
        Vec3 point(double u, double v, double depth) {
            return center.add(x.scale(u)).add(z.scale(v)).add(normal.scale(depth));
        }
        Vec3 radial(double angle, double r, double depth) {
            return point(Math.cos(angle) * r, Math.sin(angle) * r, depth);
        }
    }

    private record Locked(Vec3 target,Sheet sheet,long birth,int tier) {}
    private record Burst(Sheet sheet,long birth,int tier) {}

    private StormLightningMarker() {}

    private static void useLevel(ClientLevel current) {
        if (level == current) return;
        level = current;
        LOCKS.clear();
        BURSTS.clear();
    }

    static void lock(ClientLevel current,Vec3 target) { lock(current,target,1); }

    static void lock(ClientLevel current,Vec3 target,boolean upgraded) { lock(current,target,upgraded?2:1); }

    static void lock(ClientLevel current,Vec3 target,int tier) {
        useLevel(current);
        if (level == null) return;
        // A duplicate or legacy duplicate cue cannot make a second overdrawn ring.
        for (var lock : LOCKS) if (lock.target.distanceToSqr(target) < .0025) return;
        while (LOCKS.size() >= MAX_LOCKS) LOCKS.removeFirst();
        LOCKS.addLast(new Locked(target,sheet(level,Minecraft.getInstance().player,target),level.getGameTime(),tier));
    }

    static void strike(ClientLevel current,Vec3 target) { strike(current,target,1); }

    static void strike(ClientLevel current,Vec3 target,boolean upgraded) { strike(current,target,upgraded?2:1); }

    static void strike(ClientLevel current,Vec3 target,int tier) {
        useLevel(current);
        LOCKS.removeIf(lock -> lock.target.distanceToSqr(target) < .0025);
        if (tier>=2 && level!=null) {
            if (BURSTS.size()>=MAX_LOCKS) BURSTS.removeFirst();
            BURSTS.addLast(new Burst(sheet(level,Minecraft.getInstance().player,target),level.getGameTime(),tier));
        }
        StormImpactFeedback.lightningImpact(target,1f,tier==3);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc = Minecraft.getInstance();
        useLevel(mc.level);
        if (level == null || mc.player == null || mc.options.hideGui) return;
        float pt = event.getPartialTick();
        long tick = level.getGameTime();
        Vec3 preview = StormControls.lightningPreviewPoint(pt);
        Vec3 camera = event.getCamera().getPosition();
        LOCKS.removeIf(mark -> tick - mark.birth >= LOCK_LIFE);
        BURSTS.removeIf(burst -> tick-burst.birth>=BURST_LIFE);
        if (preview == null && LOCKS.isEmpty() && BURSTS.isEmpty()) return;
        var buffers = mc.renderBuffers().bufferSource();
        var passMaterial = ShaderCompat.lightType(MARK);
        var out = ShaderCompat.lightBuffer(buffers, passMaterial);
        Matrix4f matrix = event.getPoseStack().last().pose();
        if (preview != null) {
            boolean covered = false;
            for (var mark : LOCKS) if (mark.target.distanceToSqr(preview) < .04) {
                covered = true;
                break;
            }
            if (!covered) draw(out,matrix,sheet(level,mc.player,preview),camera,tick+pt,-1,
                    StormControls.sparkFxTicks(mc.player)>0 ? 3 : StormControls.visualLevelTwo(mc.player)?2:1);
        }
        for (var mark : LOCKS) {
            double age = tick - mark.birth + pt;
            if (age < 0 || age >= LOCK_LIFE || mark.target.distanceToSqr(camera) > 52 * 52) continue;
            draw(out,matrix,mark.sheet,camera,tick+pt,age,mark.tier);
        }
        for (var burst:BURSTS) if (burst.sheet.center.distanceToSqr(camera)<52*52)
            burst(out,matrix,burst.sheet,camera,tick-burst.birth+pt,burst.tier);
        buffers.endBatch(passMaterial);
    }

    private static Sheet sheet(ClientLevel world, AbstractClientPlayer caster, Vec3 actual) {
        // The strike can also hit a wall or an exposed creature. Keep the exact chosen point;
        // orient to the contacted collision face when present instead of projecting it away.
        Vec3 normal = UP;
        if (caster != null) {
            double best = .086 * .086;
            for (Direction face : FACES) {
                Vec3 axis = new Vec3(face.getStepX(), face.getStepY(), face.getStepZ());
                var hit = world.clip(new ClipContext(actual.add(axis.scale(.08)), actual.add(axis.scale(-.08)),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, caster));
                double distance = hit.getLocation().distanceToSqr(actual);
                if (hit.getType() == HitResult.Type.BLOCK && !hit.isInside() && hit.getDirection() == face
                        && distance < best) {
                    best = distance;
                    normal = axis;
                    if (distance < .000004) break;
                }
            }
        }
        Vec3 x = Math.abs(normal.y) > .5 ? new Vec3(1, 0, 0) : UP.cross(normal).normalize();
        return new Sheet(actual.add(normal.scale(.027)), normal, x, normal.cross(x));
    }

    private static void draw(VertexConsumer out,Matrix4f matrix,Sheet s,Vec3 camera,
                             double clock,double age,int tier) {
        boolean locked=age>=0, upgraded=tier>=2, sparking=tier==3;
        double pulse = .86 + .14 * Math.sin(clock * .34);
        double fade = locked ? Mth.clamp((LOCK_LIFE - age) / 3.6, 0, 1) : pulse;
        double radius=sparking?(locked?1.17:.94):upgraded?(locked?.83:.67):(locked?.59:.49);
        int alpha = (int) ((locked?218:157)*fade);
        int accent = upgraded?(locked?SILVER:CYAN):(locked?LIGHT:GOLD);
        int dark=upgraded?INDIGO:DARK;
        for (int quadrant = 0; quadrant < 4; quadrant++) {
            double base = quadrant * TAU / 4;
            double from = base + .19, to = base + 1.38;
            arc(out,matrix,s,camera,radius,from,to,sparking?.106:upgraded?.078:.052,dark,alpha*4/5,.001);
            arc(out,matrix,s,camera,radius,from+.019,to-.019,sparking?.053:upgraded?.036:.024,accent,alpha,.004);
            if (upgraded) {
                double feed=radius+.118+.032*Math.sin(clock*.49+quadrant*1.7);
                arc(out,matrix,s,camera,feed,base+.27,base+.63,.041,VIOLET,alpha*3/4,.009);
                arc(out,matrix,s,camera,radius-.13,base+.48,base+1.12,.021,CYAN,alpha/2,.005);
                if (sparking)
                    arc(out,matrix,s,camera,radius+.24,base+.76,base+1.30,.039,GOLD,alpha*4/5,.013);
            }
            // Four broken lightning teeth: hard angular turns, not an ice-spark texture.
            double a = base + .78;
            Vec3 p0 = s.radial(a - .035, radius + .005, .006);
            Vec3 p1 = s.radial(a + .075, radius + .115, .008);
            Vec3 p2 = s.radial(a - .063, radius + .105, .010);
            Vec3 p3 = s.radial(a + .015, radius + .238, .014);
            stroke(out,matrix,camera,s.normal,p0,p1,.030,.020,dark,alpha*3/4);
            stroke(out,matrix,camera,s.normal,p1,p2,.021,.018,dark,alpha*3/4);
            stroke(out,matrix,camera,s.normal,p2,p3,.024,.006,dark,alpha*3/4);
            stroke(out, matrix, camera, s.normal, p0.add(s.normal.scale(.004)), p1.add(s.normal.scale(.004)),
                    .014, .011, accent, alpha);
            stroke(out, matrix, camera, s.normal, p1.add(s.normal.scale(.004)), p2.add(s.normal.scale(.004)),
                    .010, .009, accent, alpha);
            stroke(out, matrix, camera, s.normal, p2.add(s.normal.scale(.004)), p3.add(s.normal.scale(.004)),
                    .012, .003, accent, alpha);
            // A small hollow diamond is the point itself; the ring isn't a fake full damage radius.
            double b = base + TAU / 4;
            stroke(out, matrix, camera, s.normal, s.radial(base, .088, .013), s.radial(b, .088, .013),
                    .013, .013, accent, alpha);
            if (locked && age < 6.8) {
                double p = age / 6.8;
                arc(out,matrix,s,camera,(upgraded?radius+.13:.72)+p*(sparking?.59:.41),
                        base+.31,base+.94,sparking?.032:.024,sparking?GOLD:upgraded?VIOLET:STATIC,
                        (int)(alpha*.49*(1-p)),.015);
            }
        }
    }

    private static void burst(VertexConsumer out,Matrix4f matrix,Sheet s,Vec3 camera,double age,int tier) {
        double t=Mth.clamp(age/BURST_LIFE,0,1),gain=(1-t)*(1-t);
        int alpha=(int)(188*gain);
        if (alpha<=1) return;
        boolean sparking=tier==3;
        double radius=(sparking?.89:.60)+(sparking?1.17:.88)*t;
        int sections=sparking?9:6;
        for (int i=0;i<sections;i++) {
            double a=i*TAU/sections+.12;
            arc(out,matrix,s,camera,radius,a,a+.47,.060,VIOLET,alpha,.024);
            arc(out,matrix,s,camera,radius,a+.03,a+.44,sparking?.032:.024,
                    sparking && i%3==1?GOLD:CYAN,alpha,.034);
            Vec3 root=s.radial(a+.19,radius-.08,.03), bend=s.radial(a+.10,radius+.12,.055);
            stroke(out,matrix,camera,s.normal,root,bend,.025,.014,i%2==0?CYAN:VIOLET,alpha);
            stroke(out,matrix,camera,s.normal,bend,s.radial(a+.24,radius+.22,.073),.014,.003,SILVER,alpha);
        }
    }

    private static void arc(VertexConsumer out, Matrix4f matrix, Sheet s, Vec3 cam, double r, double from, double to,
                            double width, int color, int alpha, double depth) {
        double a = from;
        for (int n = 1; n <= 7; n++) {
            double b = from + (to - from) * n / 7.0;
            Vec3 p = s.radial(a, r - width * .5, depth), q = s.radial(b, r - width * .5, depth);
            Vec3 v = s.radial(a, r + width * .5, depth), w = s.radial(b, r + width * .5, depth);
            vertex(out, matrix, cam, p, color, alpha);
            vertex(out, matrix, cam, q, color, alpha);
            vertex(out, matrix, cam, w, color, alpha);
            vertex(out, matrix, cam, v, color, alpha);
            a = b;
        }
    }

    private static void stroke(VertexConsumer out, Matrix4f matrix, Vec3 camera, Vec3 normal, Vec3 a, Vec3 b,
                               double start, double end, int color, int alpha) {
        Vec3 across = normal.cross(b.subtract(a)).normalize();
        Vec3 wa = across.scale(start), wb = across.scale(end);
        vertex(out, matrix, camera, a.subtract(wa), color, alpha);
        vertex(out, matrix, camera, b.subtract(wb), color, alpha);
        vertex(out, matrix, camera, b.add(wb), color, alpha);
        vertex(out, matrix, camera, a.add(wa), color, alpha);
    }

    private static void vertex(VertexConsumer out, Matrix4f matrix, Vec3 camera, Vec3 p, int color, int alpha) {
        Vec3 rel = p.subtract(camera);
        out.vertex(matrix, (float) rel.x, (float) rel.y, (float) rel.z)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
    }

    private static final class MarkerMaterial extends RenderType {
        private MarkerMaterial() {
            super("storm_lightning_marker_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType createType() {
            return create("xgeneration_storm_lightning_marker", DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS, 512, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
