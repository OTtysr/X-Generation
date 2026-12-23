package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderNameTagEvent;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** World-space low bank plus camera-local terrain attenuation for accepted Storm fog volumes. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormGroundFogFx {
    private static final double BASE_RADIUS = StormGroundFogNet.RADIUS, HEIGHT = StormGroundFogNet.HEIGHT;
    private static final int MAX_ZONES = 40, DRAW_ZONES = 6, LEASE = 26;
    private static final double OWN_BANK_OPACITY = .27;
    private static final double GATHER_TICKS = StormGroundFogNet.GATHER_TICKS;
    private static final double TAU = Math.PI * 2, GOLDEN_ANGLE = 2.3999632297;
    private static final Vec3 UP = new Vec3(0, 1, 0), RIGHT = new Vec3(1, 0, 0);
    private static final RenderType BANK = FogMaterial.type();
    private static final MultiBufferSource.BufferSource BUFFER = MultiBufferSource.immediate(new BufferBuilder(32768));
    private static final Map<Integer, Zone> ZONES = new HashMap<>();
    private static ClientLevel world;

    private record Zone(int owner, Vec3 center, Vec3 anchor, long castId, long end, long seen,
                        double radius, int duration, boolean cold, boolean hostile) {}
    private record Sheet(Vec3 center, Vec3 across, Vec3 up, double rx, double ry,
                         double drift, double gain, int red, int green, int blue) {}

    private StormGroundFogFx() {}

    private static void useLevel(ClientLevel level) {
        if (world != level) {
            world = level;
            ZONES.clear();
        }
    }

    static void accept(StormGroundFogNet.Cue cue) {
        var mc = Minecraft.getInstance();
        useLevel(mc.level);
        Vec3 center = cue.center(), anchor = cue.anchor();
        if (world == null || mc.player == null || !world.dimension().location().equals(cue.dimension())
                || cue.owner() < 0 || cue.castId() < 0 || !finite(center) || !finite(anchor)
                || cue.ticksLeft() < 0 || cue.ticksLeft() > cue.duration()) return;
        Zone previous = ZONES.get(cue.owner());
        if (cue.ticksLeft() == 0) {
            if (previous != null && previous.castId == cue.castId()) ZONES.remove(cue.owner());
            return;
        }
        if (mc.player.distanceToSqr(center) > 56 * 56 || previous != null && previous.castId > cue.castId()) return;
        long now = world.getGameTime();
        if (previous == null && ZONES.size() >= MAX_ZONES) return;
        // A renewal confirms the same stationary field and never restarts its gathering motion.
        if (previous != null && previous.castId == cue.castId()) {
            ZONES.put(cue.owner(), new Zone(previous.owner, previous.center, previous.anchor, previous.castId,
                    previous.end, now, previous.radius, previous.duration, previous.cold, cue.hostile()));
        } else {
            // Sample the fixed cast site, not the observer or the caster after they have moved.
            Vec3 eye=center.add(0,1.62,0);
            if (world.getEntity(cue.owner()) instanceof LivingEntity caster && caster.distanceToSqr(center)<1)
                eye=caster.getEyePosition();
            boolean cold=StormColdGust.local(world,BlockPos.containing(center),BlockPos.containing(eye));
            ZONES.put(cue.owner(), new Zone(cue.owner(), center, anchor, cue.castId(), now + cue.ticksLeft(), now,
                    cue.radius(), cue.duration(), cold, cue.hostile()));
        }
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        useLevel(Minecraft.getInstance().level);
        if (world == null) return;
        long now = world.getGameTime();
        ZONES.values().removeIf(zone -> now >= zone.end || now - zone.seen >= LEASE);
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        useLevel(null);
    }

    private static double smooth(double x) {
        double u = Mth.clamp(x, 0, 1);
        return u * u * (3 - 2 * u);
    }

    private static double fade(Zone zone, double now) {
        return smooth((zone.end - now) / 15) * smooth((LEASE - (now - zone.seen)) / 6);
    }

    private static double lifetime(Zone zone, double now) {
        return smooth((zone.duration - (zone.end - now)) / 9) * fade(zone, now);
    }

    private static double radial(Vec3 point, Vec3 center) {
        return Math.hypot(point.x - center.x, point.z - center.z);
    }

    private static double cameraDensity(Vec3 eye, double now) {
        var viewer = Minecraft.getInstance().player;
        return cameraDensity(eye, now, viewer == null ? -1 : viewer.getId());
    }

    private static double cameraDensity(Vec3 eye, double now, int viewerId) {
        double density = 0;
        for (Zone zone : ZONES.values()) {
            if (zone.owner == viewerId) continue; // Only this owner's fog is transparent to the viewer.
            double radial = radial(eye, zone.center), y = eye.y - zone.center.y;
            if (radial >= zone.radius || y <= 0 || y >= HEIGHT) continue;
            double contour = smooth((zone.radius - radial) / (2.35 * zone.radius / BASE_RADIUS)) * smooth(y / .55) * smooth((HEIGHT - y) / 1.60);
            // Overlapping zones never add up to impossible blindness.
            density = Math.max(density, contour * lifetime(zone, now));
        }
        return density;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void hideEnemyFogNames(RenderNameTagEvent event) {
        var mc = Minecraft.getInstance();
        var viewer = mc.player;
        if (viewer == null || viewer.isSpectator() || !viewer.isAlive()
                || !(event.getEntity() instanceof net.minecraft.world.entity.player.Player target)
                || target == viewer || world == null || mc.level != world || ZONES.isEmpty()) return;
        // Coverage follows the viewer's eye, not the displaced third-person camera or target.
        double partial = event.getPartialTick();
        if (enemyFogCovers(viewer.getEyePosition((float)partial), world.getGameTime() + partial, viewer.getId())) {
            event.setResult(Event.Result.DENY);
        }
    }

    private static boolean enemyFogCovers(Vec3 eye, double now, int viewerId) {
        for (Zone zone : ZONES.values()) {
            if (!zone.hostile || zone.owner == viewerId || now >= zone.end || now - zone.seen >= LEASE
                    || now < zone.end - zone.duration + GATHER_TICKS) continue;
            double y = eye.y - zone.center.y;
            if (y > 0 && y < HEIGHT && radial(eye, zone.center) < zone.radius) return true;
        }
        return false;
    }

    private static boolean cameraEligible(Camera camera) {
        if (world == null || ZONES.isEmpty() || camera.getFluidInCamera() != FogType.NONE) return false;
        var block = camera.getBlockPosition();
        var fluid = world.getFluidState(block);
        if (!fluid.isEmpty() && camera.getPosition().y < block.getY() + fluid.getHeight(world, block)) return false;
        return !(camera.getEntity() instanceof LivingEntity living)
                || !living.hasEffect(MobEffects.BLINDNESS) && !living.hasEffect(MobEffects.DARKNESS);
    }

    private static double eventDensity(ViewportEvent event) {
        useLevel(Minecraft.getInstance().level);
        if (!cameraEligible(event.getCamera())) return 0;
        return cameraDensity(event.getCamera().getPosition(), world.getGameTime() + event.getPartialTick());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fogDistance(ViewportEvent.RenderFog event) {
        if (event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        double weight = eventDensity(event);
        if (weight <= .001) return;
        float priorFar = event.getFarPlaneDistance(), priorNear = event.getNearPlaneDistance();
        if (!Float.isFinite(priorFar) || !Float.isFinite(priorNear) || priorFar <= 4.4f) return;
        // Blend attenuation per block, not raw distance, so the soft boundaries are perceptible.
        float far = (float)(1 / Mth.lerp(weight, 1d / priorFar, 1d / 4.4));
        float near = priorNear < 0 ? priorNear
                : (float)(far * Mth.lerp(weight, Mth.clamp(priorNear / priorFar, 0, .99), .06));
        event.setNearPlaneDistance(Math.min(near, far - .05f));
        event.setFarPlaneDistance(far);
        event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void fogColor(ViewportEvent.ComputeFogColor event) {
        double weight = eventDensity(event);
        if (weight <= .001) return;
        float light = ambient(event.getCamera().getPosition());
        float tone = Mth.lerp(light, .33f, .76f);
        float blend = (float)(weight * .82);
        event.setRed(Mth.lerp(blend, event.getRed(), tone * .95f));
        event.setGreen(Mth.lerp(blend, event.getGreen(), tone));
        event.setBlue(Mth.lerp(blend, event.getBlue(), tone * 1.02f));
    }

    private static float ambient(Vec3 point) {
        return Mth.clamp(world.getMaxLocalRawBrightness(BlockPos.containing(point)) / 15f, 0, 1);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc = Minecraft.getInstance();
        useLevel(mc.level);
        if (world == null || ZONES.isEmpty() || mc.player == null) return;
        int viewerId = mc.player.getId();
        Vec3 camera = event.getCamera().getPosition();
        double now = world.getGameTime() + event.getPartialTick();
        var zones = new ArrayList<>(ZONES.values());
        zones.removeIf(zone -> fade(zone, now) <= .002
                || Math.min(zone.center.distanceToSqr(camera), zone.anchor.distanceToSqr(camera)) > 48 * 48);
        zones.sort(Comparator.comparingDouble(zone -> zone.center.distanceToSqr(camera)));
        if (zones.isEmpty()) return;
        var matrix = event.getPoseStack().last().pose();
        var passMaterial = ShaderCompat.lightType(BANK);
        var consumer = ShaderCompat.lightBuffer(BUFFER, passMaterial);
        try {
            for (int i = 0; i < Math.min(DRAW_ZONES, zones.size()); i++)
                drawZone(consumer, matrix, zones.get(i), camera, now, viewerId);
        } finally {
            BUFFER.endBatch(passMaterial);
        }
    }

    private static double bankOpacity(Zone zone, int viewerId) {
        return zone.owner == viewerId ? OWN_BANK_OPACITY : 1;
    }

    private static void drawZone(VertexConsumer out, Matrix4f matrix, Zone zone, Vec3 camera, double now, int viewerId) {
        double age = zone.duration - (zone.end - now);
        double scale=zone.radius/BASE_RADIUS;
        boolean own = zone.owner == viewerId;
        double gain = smooth((age - 1) / 18) * fade(zone, now) * bankOpacity(zone, viewerId);
        double cameraDist = zone.center.distanceToSqr(camera);
        double wisps = smooth((32 - Math.sqrt(cameraDist)) / 10);
        boolean low = cameraDist > 28 * 28;
        Vec3 look = camera.subtract(zone.center.add(0, 2.15, 0)).normalize();
        if (look.lengthSqr() < .01) look = new Vec3(0, 0, 1);
        Vec3 across = UP.cross(look).normalize();
        if (across.lengthSqr() < .01) across = RIGHT;
        Vec3 upwards = look.cross(across).normalize();
        // Reserve a slightly lower palette in caves; no emissive areas floating over the terrain.
        float light = ambient(zone.center.add(0, .75, 0));
        double heading = (zone.owner & 31) * .137;
        if (age >= 0 && age < GATHER_TICKS) drawGather(out, matrix, zone, camera, age, own, light, heading, low);
        if (gain <= .002) return;
        if (own) drawBoundary(out, matrix, zone, camera, across, upwards, age, gain, light, heading);
        for (int i = 0; i < 49; i++) {
            // Low dense bank, a raised middle, then a soft crest; retain the tall silhouette even at low detail.
            boolean body = i < 23, crest = i >= 39;
            double detail = body || (i & 1) == 0 ? 1 : wisps;
            if (detail <= .002) continue;
            double ring = body ? Math.sqrt(i / 22.0)
                    : crest ? .72 * Math.sqrt((i - 38) / 10.0) : .91 * Math.sqrt((i - 22) / 16.0);
            double theta = i * GOLDEN_ANGLE + heading + age * (body ? .006 : crest ? .016 : .011);
            double px = Math.cos(theta) * ring * 6.10 + .30 * Math.sin(heading + i * 1.21 + age * .043);
            double pz = Math.sin(theta) * ring * 6.10 + .28 * Math.cos(heading + i * .77 - age * .037);
            double noise = .5 + .5 * Math.sin(i * 2.47 + heading + age * .041);
            double height = body ? .82 + 1.42 * noise : crest ? 3.31 + 1.06 * noise : 1.97 + 1.47 * noise;
            Vec3 point = zone.center.add(px * scale, height, pz * scale);
            double rx = (body ? 3.20 : crest ? 2.36 : 2.74) - ring * .96 + noise * .34;
            double ry = body ? 1.03 + .66 * noise : crest ? .98 + .48 * noise : 1.06 + .54 * noise;
            double alpha = gain * (body ? .56 : crest ? .24 : .35) * (1 - .33 * ring)
                    * (body ? 1 : (.90 + .22 * noise) * detail)
                    * (own ? .63 + .37 * ring : 1);
            int gray = (int)Mth.lerp(light, 106 + 13 * noise, 184 + 20 * noise);
            Sheet sheet = new Sheet(point, across, upwards, rx * scale, ry,
                    theta * 1.31 + age * .049, alpha, gray - (zone.cold?13:5), gray + (zone.cold?5:3),
                    gray + (zone.cold?24:7));
            drawSheet(out, matrix, sheet, zone.center, camera, zone.radius, low ? 8 : 11);
        }
        if (zone.cold && !low) frostWisps(out,matrix,zone,camera,across,upwards,age,gain,wisps,light,heading);
    }

    private static void frostWisps(VertexConsumer out,Matrix4f matrix,Zone zone,Vec3 camera,
                                  Vec3 across,Vec3 up,double age,double gain,double detail,float ambient,double heading) {
        // A handful of snow grains drift on the bank, never a second opaque weather screen.
        for (int i=0;i<13;i++) {
            double clock=age/(16+i%4*3)+i*.381;
            double t=clock-Math.floor(clock);
            double alpha=gain*detail*smooth(t/.22)*smooth((1-t)/.30)*(.44+.33*ambient);
            if (alpha<.009) continue;
            double a=heading+i*GOLDEN_ANGLE+age*.021+t*.25;
            double r=zone.radius*(.47+.32*(.5+.5*Math.sin(i*4.327))+.08*t);
            double h=1.12+(i%6)*.53+.42*Math.sin(Math.PI*t);
            Vec3 q=zone.center.add(Math.cos(a)*r,h,Math.sin(a)*r).subtract(camera);
            alpha*=smooth((q.length()-.45)/1.11);
            int gray=(int)Mth.lerp(ambient,123,225);
            Vec3 longSide=across.scale(.10+.066*(i%3)).add(up.scale(.05*Math.sin(i*1.98)));
            Vec3 shortSide=up.scale(.019+.011*(i%3));
            mistVertex(out,matrix,q.subtract(longSide),0,gray,true);
            mistVertex(out,matrix,q.subtract(shortSide),(int)(255*alpha),gray,true);
            mistVertex(out,matrix,q.add(longSide),0,gray,true);
            mistVertex(out,matrix,q.add(shortSide),(int)(255*alpha),gray,true);
        }
    }

    // These separated, drifting wisps are a cue to the owner, not a solid outline or a screen overlay.
    private static void drawBoundary(VertexConsumer out, Matrix4f matrix, Zone zone, Vec3 camera,
                                     Vec3 across, Vec3 up, double age, double gain, float light, double heading) {
        for (int i = 0; i < 13; i++) {
            double noise = Math.sin(i * 2.49 + heading + age * .047);
            double angle = heading + i * TAU / 13 + .14 * noise + age * .005;
            double scale=zone.radius/BASE_RADIUS;
            double r = (BASE_RADIUS - 1.18 + .38 * noise) * scale;
            double height = .93 + .44 * noise + .45 * (i % 3);
            Vec3 pos = zone.center.add(r * Math.cos(angle), height, r * Math.sin(angle));
            int gray = (int)Mth.lerp(light, 132, 221);
            Sheet sheet = new Sheet(pos, across, up, (1.47 + .28 * noise) * scale, .64 + .16 * noise,
                    angle * 2.13 + age * .048, gain * (.58 + .14 * noise), gray - (zone.cold?12:4), gray,
                    gray + (zone.cold?22:4));
            drawSheet(out, matrix, sheet, zone.center, camera, zone.radius, 9);
        }
    }

    // Position on a soft spiral from the outside to the server's fixed cast-time position.
    private static double gatherRadius(double phase, double fieldRadius) {
        double p = Mth.clamp(phase, 0, 1);
        return Mth.lerp(.42 * p + .58 * smooth(p), fieldRadius * .97, .42);
    }

    private static Vec3 gatherPoint(Vec3 anchor, double fieldRadius, double angle, double startHeight, double phase) {
        double radius = gatherRadius(phase, fieldRadius);
        double theta = angle + .70 * phase + .16 * Math.sin(Math.PI * phase);
        double height = Mth.lerp(phase, startHeight, .03) + .28 * Math.sin(Math.PI * phase);
        return anchor.add(radius * Math.cos(theta), height, radius * Math.sin(theta));
    }

    private static void drawGather(VertexConsumer out, Matrix4f matrix, Zone zone, Vec3 camera,
                                   double age, boolean own, float light, double heading, boolean low) {
        int strands = low ? 9 : 14, steps = low ? 7 : 11;
        int gray = (int)Mth.lerp(light, 142, 232);
        for (int i = 0; i < strands; i++) {
            double delay = (i % 5) * .76;
            double clock = age - delay;
            if (clock <= 0) continue;
            double progress = Mth.clamp(clock / (GATHER_TICKS - 3.5), 0, 1);
            double fade = smooth(clock / 2.7) * smooth((GATHER_TICKS - age) / 4.4);
            double tail = Math.max(0, progress - .37);
            if (progress - tail < .01 || fade <= .002) continue;
            double angle = heading + (i + .16 * Math.sin(i * 4.37)) * TAU / strands;
            double startHeight = .42 + 1.66 * (.5 + .5 * Math.sin(i * 2.61 + heading));
            Vec3 prev = gatherPoint(zone.anchor, zone.radius, angle, startHeight, tail).subtract(camera);
            for (int j = 1; j <= steps; j++) {
                double u = (double)j / steps, v = (double)(j - 1) / steps;
                Vec3 next = gatherPoint(zone.anchor, zone.radius, angle, startHeight, Mth.lerp(u, tail, progress)).subtract(camera);
                Vec3 tangent = next.subtract(prev);
                Vec3 axis = tangent.cross(prev.add(next).scale(.5)).normalize();
                if (axis.lengthSqr() < .01) axis = tangent.cross(UP).normalize();
                if (axis.lengthSqr() < .01) axis = RIGHT;
                double wa = Math.sin(Math.PI * v), wb = Math.sin(Math.PI * u);
                Vec3 a = axis.scale((.10 + .34 * wa) * (1 - .39 * progress));
                Vec3 b = axis.scale((.10 + .34 * wb) * (1 - .39 * progress));
                double alpha = fade * (own ? .39 : .52);
                int aa = (int)(255 * alpha * wa * smooth((prev.length() - .38) / .72));
                int ab = (int)(255 * alpha * wb * smooth((next.length() - .38) / .72));
                mistVertex(out, matrix, prev.subtract(a), 0, gray, zone.cold);
                mistVertex(out, matrix, next.subtract(b), 0, gray, zone.cold);
                mistVertex(out, matrix, next, ab, gray, zone.cold);
                mistVertex(out, matrix, prev, aa, gray, zone.cold);
                mistVertex(out, matrix, prev, aa, gray, zone.cold);
                mistVertex(out, matrix, next, ab, gray, zone.cold);
                mistVertex(out, matrix, next.add(b), 0, gray, zone.cold);
                mistVertex(out, matrix, prev.add(a), 0, gray, zone.cold);
                prev = next;
            }
        }
    }

    private static void mistVertex(VertexConsumer out,Matrix4f matrix,Vec3 point,int alpha,int gray,boolean cold) {
        out.vertex(matrix, (float)point.x, (float)point.y, (float)point.z)
                .color(gray-(cold?13:5),gray,gray+(cold?21:5),alpha).endVertex();
    }

    private static void drawSheet(VertexConsumer out, Matrix4f matrix, Sheet sheet, Vec3 field, Vec3 camera, double fieldRadius, int sides) {
        for (int ring = 0; ring < 3; ring++) {
            double inner = ring / 3.0, outer = (ring + 1) / 3.0;
            for (int i = 0; i < sides; i++) {
                double a = TAU * i / sides, b = TAU * (i + 1) / sides;
                vertex(out, matrix, sheet, field, camera, fieldRadius, inner, a);
                vertex(out, matrix, sheet, field, camera, fieldRadius, outer, a);
                vertex(out, matrix, sheet, field, camera, fieldRadius, outer, b);
                vertex(out, matrix, sheet, field, camera, fieldRadius, inner, b);
            }
        }
    }

    private static void vertex(VertexConsumer out, Matrix4f matrix, Sheet sheet, Vec3 field, Vec3 camera,
                               double fieldRadius, double radius, double angle) {
        double w = 1 + .12 * Math.sin(angle * 3 + sheet.drift) + .09 * Math.cos(angle * 5 - sheet.drift * 1.5);
        Vec3 worldPoint = sheet.center.add(sheet.across.scale(radius * w * sheet.rx * Math.cos(angle)))
                .add(sheet.up.scale(radius * w * sheet.ry * Math.sin(angle)));
        double altitude = worldPoint.y - field.y;
        double edge = smooth((fieldRadius - radial(worldPoint, field)) / (1.28 * fieldRadius / BASE_RADIUS));
        double vertical = smooth((altitude + .04) / .39) * smooth((HEIGHT - altitude) / 1.1);
        double cameraGap = smooth((worldPoint.distanceTo(camera) - .26) / .70);
        double falloff = 1 - radius * radius;
        int alpha = (int)(255 * sheet.gain * edge * vertical * cameraGap * falloff * falloff);
        Vec3 point = worldPoint.subtract(camera);
        out.vertex(matrix, (float)point.x, (float)point.y, (float)point.z)
                .color(sheet.red, sheet.green, sheet.blue, alpha).endVertex();
    }

    private static final class FogMaterial extends RenderType {
        private FogMaterial() {
            super("storm_ground_fog_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType type() {
            return create("xgeneration_storm_ground_fog", DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS, 32768, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
