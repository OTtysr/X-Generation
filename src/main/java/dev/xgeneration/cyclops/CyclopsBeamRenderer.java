package dev.xgeneration.cyclops;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Volumetric 3D complement to CyclopsPhotonFx (Photon Unreal Bloom beams & particles):
 *  - Double-sided 3D core volumes + camera-facing ribbons (guaranteed bold in 1st person from every look angle)
 *  - Traveling volumetric shockwave rings along high-power beams
 *  - Smooth 3D expanding spherical heat-pressure dome for Thermal Vent (replaces awkward flat lines)
 *  - Curved volumetric crescent wavefront for Wide-Angle Sweep
 *  - Live 3-bounce Ricochet Geometry preview polyline & 3D Tactical Lock bracket
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class CyclopsBeamRenderer {
    private static final List<ActiveBeam> BEAMS=new ArrayList<>();
    private static ClientLevel activeWorld;

    private record ActiveBeam(CyclopsFx.Kind kind,ResourceLocation dim,int ownerId,CyclopsBeamOwner.Owner owner,
                              List<Vec3> points,CyclopsBeamPath.Segment firedFirst,float radius,long startTick,
                              int duration,int gearPercent) {}

    private CyclopsBeamRenderer() {}

    private static void switchWorld(ClientLevel level){
        if(activeWorld==level)return;
        BEAMS.clear();CyclopsPhotonFx.clear();activeWorld=level;
    }

    static void receive(CyclopsFx.BeamPacket pkt) {
        ClientLevel level=Minecraft.getInstance().level;
        if(level==null || !level.dimension().location().equals(pkt.dim()))return;
        switchWorld(level);
        CyclopsBeamOwner.Owner owner=CyclopsBeamOwner.capture(level,pkt.ownerId());
        if(owner==null && pkt.kind()!=CyclopsFx.Kind.VENT_RING)return;
        // A fired ricochet is a cast-time world path, not a new direction
        // recomputed after the caster looks or moves away.
        CyclopsBeamPath.Segment first=pkt.kind()==CyclopsFx.Kind.RICOCHET && pkt.points().size()>=2
                ? CyclopsBeamPath.anchored(owner,pkt.points().get(0),pkt.points().get(1),1f):null;
        CyclopsPhotonFx.onPacket(level,pkt,owner,first);
        if(pkt.kind()==CyclopsFx.Kind.BEAM || pkt.kind()==CyclopsFx.Kind.VISOR_OFF)
            BEAMS.removeIf(b->b.ownerId==pkt.ownerId() &&
                    (b.kind==CyclopsFx.Kind.BEAM || b.kind==CyclopsFx.Kind.VISOR_OFF));
        if(BEAMS.size()>=48)BEAMS.remove(0);
        BEAMS.add(new ActiveBeam(pkt.kind(),pkt.dim(),pkt.ownerId(),owner,pkt.points(),first,
                pkt.radius(),level.getGameTime(),Math.max(2,pkt.durationTicks()),pkt.gearPercent()));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut e) {
        BEAMS.clear();
        CyclopsPhotonFx.clear();
        activeWorld=null;
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderLevelStageEvent e) {
        if (e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level=mc.level;
        switchWorld(level);
        if(level==null)return;

        long now = level.getGameTime();
        float pt = e.getPartialTick();
        ResourceLocation curDim = level.dimension().location();

        Iterator<ActiveBeam> it = BEAMS.iterator();
        while (it.hasNext()) {
            ActiveBeam b = it.next();
            if(!b.dim.equals(curDim) || now-b.startTick>=b.duration ||
                    (b.kind!=CyclopsFx.Kind.VENT_RING && (b.owner==null || !b.owner.valid()))){
                it.remove();
            }
        }

        boolean showRicochetPreview = CyclopsClient.aimingRicochet && mc.player != null && Cyclops.hasVisor(mc.player);
        Entity lockedEnt = CyclopsClient.lockedEntityId > 0 ? level.getEntity(CyclopsClient.lockedEntityId) : null;
        if (BEAMS.isEmpty() && !showRicochetPreview && !(lockedEnt instanceof LivingEntity)) return;

        Vec3 cam = e.getCamera().getPosition();
        PoseStack pose = e.getPoseStack();
        var buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = ShaderCompat.lightBuffer(buffers);

        pose.pushPose();
        pose.translate(-cam.x, -cam.y, -cam.z);
        Matrix4f mat = pose.last().pose();
        float time = now + pt;

        // 1. Volumetric 3D beam cores, shock rings, crescent sweep wave & spherical thermal vent dome
        for (ActiveBeam b : BEAMS) {
            float age = (now - b.startTick) + pt;
            float prog = Mth.clamp(age / b.duration, 0.0f, 1.0f);
            float fade = b.kind == CyclopsFx.Kind.BEAM || b.kind == CyclopsFx.Kind.VISOR_OFF
                ? 1.0f - prog * 0.25f
                : 1.0f - prog * prog;

            switch (b.kind) {
                case BEAM, VISOR_OFF, LANCE, RECOIL_PULSE -> {
                    if (b.points.size() >= 2) {
                        var ray=(b.kind==CyclopsFx.Kind.BEAM || b.kind==CyclopsFx.Kind.VISOR_OFF)
                                ? CyclopsBeamPath.continuous(b.owner,b.points.get(0),b.points.get(1),pt)
                                : CyclopsBeamPath.anchored(b.owner,b.points.get(0),b.points.get(1),pt);
                        if(ray!=null){
                            float pulse=1f+.08f*Mth.sin(time*1.6f),r=b.radius*pulse;
                            drawVolumetricBeam(mat,vc,cam,ray.from(),ray.to(),ray.right(),r,fade,time,
                                    b.kind==CyclopsFx.Kind.LANCE,b.kind==CyclopsFx.Kind.VISOR_OFF);
                            drawShockRings(mat,vc,ray.from(),ray.to(),ray.right(),r,fade,time,
                                    b.kind==CyclopsFx.Kind.VISOR_OFF?7:3);
                        }
                    }
                }
                case RICOCHET -> {
                    for (int i = 0; i < b.points.size() - 1; i++) {
                        var ray=i==0 && b.firedFirst!=null?b.firedFirst:
                                CyclopsBeamPath.fixed(b.points.get(i),b.points.get(i+1),null);
                        float mult=1f+i*.14f;
                        drawVolumetricBeam(mat,vc,cam,ray.from(),ray.to(),ray.right(),b.radius*mult,fade,time+i*2f,false,false);
                    }
                }
                case WIDE_SWEEP -> {
                    if (b.points.size() >= 2) {
                        var sweep=CyclopsBeamPath.sweep(b.owner,b.points.get(0),b.points.get(1),prog,pt);
                        if(sweep!=null)drawWideSweepCrescent(mat,vc,b.owner,sweep,fade);
                    }
                }
                case VENT_RING -> {
                    if (!b.points.isEmpty()) {
                        // True 3D smooth expanding translucent heat-pressure dome (zero weird flat lines!)
                        float eased = 1.0f - (1.0f - prog) * (1.0f - prog);
                        float rad = Math.max(0.75f, b.radius * (0.20f + 0.85f * eased));
                        drawThermalDome(mat, vc, b.points.get(0).add(0, -0.55, 0), rad, fade);
                    }
                }
            }
        }

        // 2. Live 3D 3-bounce Ricochet Geometry Preview Polyline while holding Slot 3
        if (showRicochetPreview) {
            var owner=CyclopsBeamOwner.capture(level,mc.player.getId());
            var anchor=CyclopsBeamPath.anchor(owner,pt);
            Vec3 look=anchor==null?mc.player.getViewVector(pt).normalize():anchor.forward();
            Vec3 eye=anchor==null?mc.player.getEyePosition(pt):anchor.origin();
            LivingEntity locked = lockedEnt instanceof LivingEntity liv && liv.isAlive() ? liv : null;
            List<Vec3> preview = CyclopsAbility.computeRicochetPath(level, mc.player, eye, look, locked);
            float pulse = 0.55f + 0.25f * Mth.sin(time * 0.5f);
            for (int i = 0; i < preview.size() - 1; i++) {
                Vec3 a = preview.get(i), c = preview.get(i + 1);
                drawRibbon(mat, vc, cam, a, c, 0.055f, 1.0f, 0.24f, 0.72f, 0.65f * pulse);
                drawRibbon(mat, vc, cam, a, c, 0.022f, 1.0f, 0.90f, 0.97f, 0.92f * pulse);
                if (i < preview.size() - 2) {
                    drawRing(mat, vc, c, c.subtract(a).normalize(), 0.36f, 0.07f, 1.0f, 0.34f, 0.78f, 0.88f * pulse);
                }
            }
        }

        // 3. Tactical Lock 3D Ruby-Quartz Target Bracket
        if (lockedEnt instanceof LivingEntity liv && liv.isAlive()) {
            Vec3 center = liv.getPosition(pt).add(0, liv.getBbHeight() * 0.55, 0);
            float r = Math.max(0.65f, liv.getBbWidth() * 0.85f);
            float bob = Mth.sin(time * 0.24f) * 0.08f;
            drawRing(mat, vc, center.add(0, bob, 0), new Vec3(0, 1, 0), r, 0.08f, 1.0f, 0.20f, 0.68f, 0.85f);
            drawRing(mat, vc, center.add(0, bob, 0), new Vec3(0, 1, 0), r * 0.88f, 0.035f, 1.0f, 0.84f, 0.95f, 0.92f);
        }

        pose.popPose();
        buffers.endBatch(ShaderCompat.lightning());
    }

    /**
     * Iconic Cyclops flat horizontal visor-slit optic beam (扁平宽幅矩形激光带, NOT a round cylinder!):
     * Starts at true visor-slit aspect ratio (wide horizontally, razor-thin vertically) and expands
     * into a crisp beveled horizontal ruby-quartz energy sheet with 3 nested luminous layers.
     */
    private static void drawVolumetricBeam(Matrix4f mat,VertexConsumer vc,Vec3 cam,Vec3 from,Vec3 to,Vec3 eyeRight,
                                          float radius,float fade,float time,boolean lance,boolean ult) {
        Vec3 delta = to.subtract(from);
        if (delta.lengthSqr() < 1e-4) return;
        Minecraft mc = Minecraft.getInstance();
        boolean fp = mc.options.getCameraType().isFirstPerson() && cam.distanceToSqr(from) < 1.5;

        float flicker = 1.0f + 0.05f * Mth.sin(time * 2.4f);
        float scale = fp ? 0.58f : 1.0f;

        // Visor-slit origin dimensions (matches 3D ruby visor slit: wide horizontally, thin vertically!)
        float startW = (ult ? 0.34f : (lance ? 0.16f : 0.23f)) * (fp ? 0.72f : 1.0f);
        float startH = (ult ? 0.085f : (lance ? 0.025f : 0.040f)) * (fp ? 0.65f : 1.0f);

        // Far end dimensions: unmistakably WIDE flat horizontal energy sheet (aspect ~4.2 : 1!)
        float endW = Math.max(startW * 1.15f, radius * (ult ? 1.55f : (lance ? 0.70f : 1.25f)) * scale) * flicker;
        float endH = Math.max(startH * 1.15f, radius * (ult ? 0.36f : (lance ? 0.14f : 0.24f)) * scale) * flicker;

        // Layer 1: Soft outer magenta-pink aura blade
        drawSlitPrism(mat, vc, from, to, eyeRight, startW * 1.26f, startH * 1.75f, endW * 1.32f, endH * 1.70f,
            1.00f, 0.10f, 0.58f, 0.34f * fade);
        // Layer 2: Vivid neon hot-pink horizontal beam sheet
        drawSlitPrism(mat, vc, from, to, eyeRight, startW, startH, endW, endH,
            1.00f, 0.34f, 0.76f, 0.72f * fade);
        // Layer 3: Incandescent white-pink razor core slit
        drawSlitPrism(mat, vc, from, to, eyeRight, startW * 0.76f, startH * 0.44f, endW * 0.74f, endH * 0.42f,
            1.00f, 0.91f, 0.98f, 0.96f * fade);
    }

    /** Draws a tapered 3D flat rectangular visor-slit beam prism (wide along right, thin along up). */
    private static void drawSlitPrism(Matrix4f mat,VertexConsumer vc,Vec3 a,Vec3 b,Vec3 eyeRight,
                                      float w0, float h0, float w1, float h1,
                                      float r, float g, float bl, float alpha) {
        Vec3 delta = b.subtract(a);
        if (delta.lengthSqr() < 1e-5 || alpha <= 1e-3f) return;
        Vec3 fwd=delta.normalize();
        Vec3 right=CyclopsBeamPath.right(fwd,eyeRight);
        Vec3 up=right.cross(fwd).normalize();

        // 4 corners at start (a) and 4 corners at end (b)
        Vec3 aTL = a.subtract(right.scale(w0)).add(up.scale(h0));
        Vec3 aTR = a.add(right.scale(w0)).add(up.scale(h0));
        Vec3 aBR = a.add(right.scale(w0)).subtract(up.scale(h0));
        Vec3 aBL = a.subtract(right.scale(w0)).subtract(up.scale(h0));

        Vec3 bTL = b.subtract(right.scale(w1)).add(up.scale(h1));
        Vec3 bTR = b.add(right.scale(w1)).add(up.scale(h1));
        Vec3 bBR = b.add(right.scale(w1)).subtract(up.scale(h1));
        Vec3 bBL = b.subtract(right.scale(w1)).subtract(up.scale(h1));

        // Top, Bottom, Left, Right faces (all double-sided so visible from any angle including 1st person)
        drawDoubleSidedQuad(mat, vc, aTL, aTR, bTR, bTL, r, g, bl, alpha);
        drawDoubleSidedQuad(mat, vc, aBL, aBR, bBR, bBL, r, g, bl, alpha);
        drawDoubleSidedQuad(mat, vc, aTL, aBL, bBL, bTL, r, g, bl, alpha * 0.9f);
        drawDoubleSidedQuad(mat, vc, aTR, aBR, bBR, bTR, r, g, bl, alpha * 0.9f);
        // Horizontal mid-plane energy sheet for extra fullness from oblique angles
        Vec3 aL = a.subtract(right.scale(w0)), aR = a.add(right.scale(w0));
        Vec3 bL = b.subtract(right.scale(w1)), bR = b.add(right.scale(w1));
        drawDoubleSidedQuad(mat, vc, aL, aR, bR, bL, r, g, bl, alpha * 0.85f);
    }

    /** Traveling flat horizontal slit shockwave frames racing along the flat optic beam (NOT round rings!). */
    private static void drawShockRings(Matrix4f mat,VertexConsumer vc,Vec3 from,Vec3 to,Vec3 eyeRight,
                                       float radius, float fade, float time, int count) {
        Vec3 delta = to.subtract(from);
        double len = delta.length();
        if (len < 2.0) return;
        Vec3 fwd=delta.scale(1.0/len);
        Vec3 right=CyclopsBeamPath.right(fwd,eyeRight);
        Vec3 up=right.cross(fwd).normalize();

        for (int i = 0; i < count; i++) {
            double phase = ((time * 0.18 + (double) i / count) % 1.0);
            Vec3 pos = from.add(fwd.scale(1.2 + phase * Math.min(len - 1.2, 42.0)));
            float halfW = radius * (0.95f + (float) phase * 0.85f);
            float halfH = radius * (0.24f + (float) phase * 0.22f);
            float thick = Math.max(0.05f, radius * 0.14f);
            float alpha = (float) Math.sin(phase * Math.PI) * 0.62f * fade;
            drawSlitFrame(mat, vc, pos, right, up, halfW, halfH, thick, 1.0f, 0.34f, 0.76f, alpha);
        }
    }

    /** Draws a sleek flat horizontal rectangular energy pulse frame perpendicular to the beam. */
    private static void drawSlitFrame(Matrix4f mat, VertexConsumer vc, Vec3 c, Vec3 right, Vec3 up,
                                      float hw, float hh, float t, float r, float g, float bl, float alpha) {
        if (alpha <= 1e-3f) return;
        float iw = Math.max(0.02f, hw - t), ih = Math.max(0.01f, hh - t * 0.65f);
        Vec3 oTL = c.subtract(right.scale(hw)).add(up.scale(hh));
        Vec3 oTR = c.add(right.scale(hw)).add(up.scale(hh));
        Vec3 oBR = c.add(right.scale(hw)).subtract(up.scale(hh));
        Vec3 oBL = c.subtract(right.scale(hw)).subtract(up.scale(hh));

        Vec3 iTL = c.subtract(right.scale(iw)).add(up.scale(ih));
        Vec3 iTR = c.add(right.scale(iw)).add(up.scale(ih));
        Vec3 iBR = c.add(right.scale(iw)).subtract(up.scale(ih));
        Vec3 iBL = c.subtract(right.scale(iw)).subtract(up.scale(ih));

        drawDoubleSidedQuad(mat, vc, oTL, oTR, iTR, iTL, r, g, bl, alpha);
        drawDoubleSidedQuad(mat, vc, iBL, iBR, oBR, oBL, r, g, bl, alpha);
        drawDoubleSidedQuad(mat, vc, oTL, iTL, iBL, oBL, r, g, bl, alpha);
        drawDoubleSidedQuad(mat, vc, iTR, oTR, oBR, iBR, r, g, bl, alpha);
    }

    /**
     * Wide-Angle Sweep (Slot 4):
     *  - ONE crisp flat horizontal visor-slit beam sweeping smoothly from -34 deg to +34 deg
     *  - ONE seamless translucent glowing crimson light-sheet afterimage trailing behind the beam
     *  - ZERO multi-ray forks!
     */
    private static void drawWideSweepCrescent(Matrix4f mat,VertexConsumer vc,CyclopsBeamOwner.Owner owner,
                                             CyclopsBeamPath.Sweep sweep,float fade) {
        Vec3 from=sweep.head().from();
        double maxLen=sweep.reach();
        if(maxLen<.5)return;
        Vec3 forward=sweep.baseForward(),right=sweep.baseRight();
        Vec3 up=right.cross(forward).normalize();
        double headDeg=sweep.angle(),tailDeg=Math.max(-34.0,headDeg-38.0);
        // The model already performs the head sweep, so use the same head
        // segment as the Photon core rather than applying the turn twice.
        Vec3 headTip=sweep.head().to(),eyeRight=sweep.head().right();
        drawSlitPrism(mat,vc,from,headTip,eyeRight,.24f,.055f,.85f,.16f,1f,.18f,.68f,.58f*fade);
        drawSlitPrism(mat,vc,from,headTip,eyeRight,.18f,.025f,.52f,.07f,1f,.91f,.98f,.94f*fade);

        // 2. Seamless continuous glowing ruby-quartz light-sheet wake trailing behind the sweeping beam
        if (headDeg > tailDeg + 1.0) {
            int segs = 16;
            for (int i = 0; i < segs; i++) {
                double t0 = (double) i / segs;
                double t1 = (double) (i + 1) / segs;
                double a0 = Math.toRadians(Mth.lerp(t0, tailDeg, headDeg));
                double a1 = Math.toRadians(Mth.lerp(t1, tailDeg, headDeg));
                Vec3 d0 = forward.scale(Math.cos(a0)).add(right.scale(Math.sin(a0))).normalize();
                Vec3 d1 = forward.scale(Math.cos(a1)).add(right.scale(Math.sin(a1))).normalize();

                // Fades smoothly from 0 at tail edge to bright ruby right behind the sweeping beam!
                float wakeA = (float) Math.pow((t0 + t1) * 0.5, 1.6) * 0.42f * fade;
                Vec3 origin=sweep.origin();
                Vec3 far0=CyclopsBeamPath.clip(owner,origin,origin.add(d0.scale(maxLen)));
                Vec3 far1=CyclopsBeamPath.clip(owner,origin,origin.add(d1.scale(maxLen)));
                double near=Math.max(.35,sweep.nearClip());
                Vec3 near0=origin.add(d0.scale(Math.min(near,origin.distanceTo(far0))));
                Vec3 near1=origin.add(d1.scale(Math.min(near,origin.distanceTo(far1))));

                drawDoubleSidedQuad(mat, vc, near0, far0, far1, near1, 1.0f, 0.20f, 0.68f, wakeA);
                // Soft vertical glow curtain along the outer sweeping arc
                Vec3 top0 = far0.add(up.scale(0.28)), bot0 = far0.subtract(up.scale(0.28));
                Vec3 top1 = far1.add(up.scale(0.28)), bot1 = far1.subtract(up.scale(0.28));
                drawDoubleSidedQuad(mat, vc, bot0, top0, top1, bot1, 1.0f, 0.34f, 0.78f, wakeA * 1.1f);
            }
        }
    }

    /**
     * Smooth 3D expanding translucent spherical thermal-pressure dome for Thermal Vent (散热排压).
     * Completely replaces flat polygonal lines with an organic 3D energy/heat-wave dome!
     */
    private static void drawThermalDome(Matrix4f mat, VertexConsumer vc, Vec3 baseCenter, float radius, float fade) {
        if (radius <= 0.1f || fade <= 0.01f) return;
        // Outer warm-crimson pressurized heat dome + inner incandescent soft white-pink shell
        drawDomeShell(mat, vc, baseCenter, radius, 1.00f, 0.22f, 0.68f, 0.32f * fade);
        drawDomeShell(mat, vc, baseCenter, radius * 0.88f, 1.00f, 0.78f, 0.92f, 0.22f * fade);
    }

    private static void drawDomeShell(Matrix4f mat, VertexConsumer vc, Vec3 center, float radius,
                                      float r, float g, float bl, float alpha) {
        int latSteps = 8;
        int lonSteps = 24;
        for (int lat = 0; lat < latSteps; lat++) {
            double phi0 = (Math.PI * 0.52) * lat / latSteps;
            double phi1 = (Math.PI * 0.52) * (lat + 1) / latSteps;
            double y0 = Math.sin(phi0) * radius;
            double y1 = Math.sin(phi1) * radius;
            double r0 = Math.cos(phi0) * radius;
            double r1 = Math.cos(phi1) * radius;

            // Soft fresnel-like fade: strongest around base/mid wave, gossamer soft at top zenith
            float bandAlpha0 = alpha * (float) Math.pow(Math.cos(phi0), 0.55);
            float bandAlpha1 = alpha * (float) Math.pow(Math.cos(phi1), 0.55);

            for (int lon = 0; lon < lonSteps; lon++) {
                double t0 = (Math.PI * 2.0 * lon) / lonSteps;
                double t1 = (Math.PI * 2.0 * (lon + 1)) / lonSteps;

                Vec3 p00 = center.add(Math.cos(t0) * r0, y0, Math.sin(t0) * r0);
                Vec3 p01 = center.add(Math.cos(t1) * r0, y0, Math.sin(t1) * r0);
                Vec3 p11 = center.add(Math.cos(t1) * r1, y1, Math.sin(t1) * r1);
                Vec3 p10 = center.add(Math.cos(t0) * r1, y1, Math.sin(t0) * r1);

                // Emit both sides so dome looks seamless from inside (1st person!) and outside (3rd person!)
                vc.vertex(mat, (float) p00.x, (float) p00.y, (float) p00.z).color(r, g, bl, bandAlpha0).endVertex();
                vc.vertex(mat, (float) p01.x, (float) p01.y, (float) p01.z).color(r, g, bl, bandAlpha0).endVertex();
                vc.vertex(mat, (float) p11.x, (float) p11.y, (float) p11.z).color(r, g, bl, bandAlpha1).endVertex();
                vc.vertex(mat, (float) p10.x, (float) p10.y, (float) p10.z).color(r, g, bl, bandAlpha1).endVertex();

                vc.vertex(mat, (float) p10.x, (float) p10.y, (float) p10.z).color(r, g, bl, bandAlpha1).endVertex();
                vc.vertex(mat, (float) p11.x, (float) p11.y, (float) p11.z).color(r, g, bl, bandAlpha1).endVertex();
                vc.vertex(mat, (float) p01.x, (float) p01.y, (float) p01.z).color(r, g, bl, bandAlpha0).endVertex();
                vc.vertex(mat, (float) p00.x, (float) p00.y, (float) p00.z).color(r, g, bl, bandAlpha0).endVertex();
            }
        }
    }

    /** Camera-facing double-sided luminous ribbon — guaranteed visible straight ahead in 1st person. */
    private static void drawRibbon(Matrix4f mat, VertexConsumer vc, Vec3 cam, Vec3 a, Vec3 b,
                                   float halfWidth, float r, float g, float bl, float alpha) {
        Vec3 delta = b.subtract(a);
        if (delta.lengthSqr() < 1e-5 || halfWidth <= 1e-4f || alpha <= 1e-3f) return;
        Vec3 dir = delta.normalize();
        Vec3 toCam = a.subtract(cam);
        Vec3 side = toCam.cross(dir);
        if (side.lengthSqr() < 1e-6) {
            Vec3 ref = Math.abs(dir.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
            side = dir.cross(ref);
        }
        side = side.normalize().scale(halfWidth);

        Vec3 p00 = a.add(side), p01 = a.subtract(side);
        Vec3 p11 = b.subtract(side), p10 = b.add(side);
        drawDoubleSidedQuad(mat, vc, p00, p01, p11, p10, r, g, bl, alpha);
    }

    private static void drawRing(Matrix4f mat, VertexConsumer vc, Vec3 center, Vec3 normal,
                                 float radius, float thickness, float r, float g, float bl, float alpha) {
        if (radius <= 0.02f || alpha <= 1e-3f) return;
        Vec3 axis = normal.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : normal.normalize();
        Vec3 ref = Math.abs(axis.y) > 0.96 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = axis.cross(ref).normalize();
        Vec3 v = axis.cross(u).normalize();
        float inner = Math.max(0.01f, radius - thickness);
        int segs = 16;

        for (int i = 0; i < segs; i++) {
            double a0 = (Math.PI * 2.0 * i) / segs;
            double a1 = (Math.PI * 2.0 * (i + 1)) / segs;
            Vec3 d0 = u.scale(Math.cos(a0)).add(v.scale(Math.sin(a0)));
            Vec3 d1 = u.scale(Math.cos(a1)).add(v.scale(Math.sin(a1)));
            drawDoubleSidedQuad(mat, vc,
                center.add(d0.scale(inner)), center.add(d0.scale(radius)),
                center.add(d1.scale(radius)), center.add(d1.scale(inner)),
                r, g, bl, alpha);
        }
    }

    private static void drawDoubleSidedQuad(Matrix4f mat, VertexConsumer vc,
                                            Vec3 p0, Vec3 p1, Vec3 p2, Vec3 p3,
                                            float r, float g, float bl, float alpha) {
        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, alpha).endVertex();

        vc.vertex(mat, (float) p3.x, (float) p3.y, (float) p3.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p2.x, (float) p2.y, (float) p2.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p1.x, (float) p1.y, (float) p1.z).color(r, g, bl, alpha).endVertex();
        vc.vertex(mat, (float) p0.x, (float) p0.y, (float) p0.z).color(r, g, bl, alpha).endVertex();
    }
}
