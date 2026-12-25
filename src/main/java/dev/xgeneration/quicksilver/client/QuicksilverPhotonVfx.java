package dev.xgeneration.quicksilver.client;

import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamConfig;
import com.lowdragmc.photon.client.gameobject.emitter.beam.BeamEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.xgeneration.XGeneration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/**
 * Photon (com.lowdragmc.photon) 3D VFX for Quicksilver:
 * - Right-Click Arm-Spin Cyclone: realistic misty gray-white swirling air vortex bands (normal alpha, no neon bloom).
 * - Skill 2 Orbit Tornado: realistic towering storm-gray misty funnel with dusty base & S-curve sway.
 * - Skill 3 Bullet Time Domain: 24-segment silver horizon ring (caster-only).
 * - Gear 2+ Wall-Running: subtle Photon slipstream ribbons.
 * (No VFX on crouch-start per user preference.)
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPhotonVfx {
    private static final ResourceLocation WIND_MIST = XGeneration.id("textures/vfx/quicksilver_wind_mist.png");
    private static final ResourceLocation WHITE_BEAM = XGeneration.id("textures/vfx/quicksilver_white_beam.png");

    private static final int CONE_STRANDS = 6, CONE_SEGS = 10;
    private static final int TORNADO_STRANDS = 10, TORNADO_SEGS = 14;
    private static final int BT_RING_SEGS = 24;
    private static final int WALL_STRANDS = 2;

    private static ClientLevel lastLevel;
    private static final List<BeamEmitter> CONE_BEAMS = new ArrayList<>();
    private static final List<BeamEmitter> BT_RING_BEAMS = new ArrayList<>();
    private static final List<BeamEmitter> WALL_BEAMS = new ArrayList<>();
    private static final Map<Integer, TornadoRig> TORNADO_RIGS = new HashMap<>();

    private static final class TornadoRig {
        Vec3 center;
        int ticksLeft;
        final List<BeamEmitter> beams = new ArrayList<>();
        TornadoRig(Vec3 center, int ticksLeft) { this.center = center; this.ticksLeft = ticksLeft; }
    }

    private QuicksilverPhotonVfx() {}

    public static void syncTornado(int id, double x, double y, double z, int ticksLeft) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (ticksLeft <= 0) { removeTornado(id); return; }
        TornadoRig rig = TORNADO_RIGS.get(id);
        if (rig == null) {
            rig = new TornadoRig(new Vec3(x, y, z), ticksLeft);
            TORNADO_RIGS.put(id, rig);
            spawnTornadoBeams(mc.level, id, rig);
        } else {
            rig.center = new Vec3(x, y, z);
            rig.ticksLeft = ticksLeft;
        }
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) { clearAll(); return; }
        if (mc.level != lastLevel) { clearAll(); lastLevel = mc.level; }
        int pid = mc.player.getId();

        togglePool(QuicksilverPowersClient.isArmVortexing(mc.player), CONE_BEAMS, () -> spawnConeBeams(mc.level, pid));
        togglePool(QuicksilverPowersClient.isBulletTimeActive(), BT_RING_BEAMS, () -> spawnBulletTimeRing(mc.level, pid));
        togglePool(QuicksilverPowersClient.isWallRunning(mc.player), WALL_BEAMS, () -> spawnWallBeams(mc.level, pid));

        Iterator<Map.Entry<Integer, TornadoRig>> it = TORNADO_RIGS.entrySet().iterator();
        while (it.hasNext()) {
            TornadoRig rig = it.next().getValue();
            if (--rig.ticksLeft <= 0) { destroyBeams(rig.beams); it.remove(); }
        }
    }

    private static void togglePool(boolean active, List<BeamEmitter> pool, Runnable spawner) {
        if (active && pool.isEmpty()) spawner.run();
        else if (!active && !pool.isEmpty()) destroyBeams(pool);
    }

    /** Realistic misty swirling air-funnel cone ahead of Quicksilver's spinning hands. */
    private static void spawnConeBeams(ClientLevel level, int playerId) {
        for (int s = 0; s < CONE_STRANDS; s++) {
            boolean outer = (s % 2 == 0);
            int rgb = outer ? 0x00CFD6DE : 0x009AA3AE;
            for (int seg = 0; seg < CONE_SEGS; seg++) {
                BeamEmitter beam = createMistRibbon(0.28f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                beam.emmit(new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)
                                || !QuicksilverPowersClient.isArmVortexing(p)) { hideBeam(obj, beam); return; }
                        Vec3 eye = p.getEyePosition(pt).add(0.0, -0.26, 0.0);
                        Vec3 look = p.getViewVector(pt).normalize();
                        Vec3 right = look.cross(new Vec3(0, 1, 0));
                        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
                        Vec3 up = right.cross(look).normalize();
                        double t = (level.getGameTime() + pt) * 0.85;
                        double p0 = (double) segment / CONE_SEGS, p1 = (double) (segment + 1) / CONE_SEGS;
                        setSegment(obj, beam,
                                conePoint(eye, look, right, up, t, strand, p0, outer),
                                conePoint(eye, look, right, up, t, strand, p1, outer));
                        double pm = (p0 + p1) * 0.5;
                        w.setNumber((float) (0.20 + 0.42 * pm));
                        int alpha = Mth.clamp((int) ((outer ? 115.0 : 145.0) * Math.sin(pm * Math.PI)), 0, 255);
                        c.setNumber((alpha << 24) | rgb);
                    }
                }, new Vector3f(0, -1000, 0), null, null);
                CONE_BEAMS.add(beam);
            }
        }
    }

    private static Vec3 conePoint(Vec3 eye, Vec3 look, Vec3 right, Vec3 up, double t, int strand, double p, boolean outer) {
        double dist = 0.5 + p * 8.2;
        double radius = (outer ? 0.34 : 0.22) + p * (outer ? 2.25 : 1.55);
        double ang = t + p * 8.0 + strand * (Math.PI * 2.0 / CONE_STRANDS);
        return eye.add(look.scale(dist)).add(right.scale(Math.cos(ang) * radius)).add(up.scale(Math.sin(ang) * radius));
    }

    /** Realistic atmospheric storm tornado: dense overlapping smoky gray-white mist funnel with natural S-sway. */
    private static void spawnTornadoBeams(ClientLevel level, int tornadoId, TornadoRig rig) {
        for (int s = 0; s < TORNADO_STRANDS; s++) {
            boolean innerCore = (s < 4);
            boolean dustCollar = (s >= 8);
            int rgb = dustCollar ? 0x009B968B : (innerCore ? 0x007E8794 : 0x00C6CED8);
            for (int seg = 0; seg < TORNADO_SEGS; seg++) {
                BeamEmitter beam = createMistRibbon(0.75f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                beam.emmit(new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        TornadoRig cur = TORNADO_RIGS.get(tornadoId);
                        if (cur == null || cur.ticksLeft <= 0) { hideBeam(obj, beam); return; }
                        double time = level.getGameTime() + pt;
                        double p0 = (double) segment / TORNADO_SEGS, p1 = (double) (segment + 1) / TORNADO_SEGS;
                        setSegment(obj, beam,
                                funnelPoint(cur.center, time, strand, p0, innerCore, dustCollar),
                                funnelPoint(cur.center, time, strand, p1, innerCore, dustCollar));
                        double pm = (p0 + p1) * 0.5;
                        float fade = Mth.clamp(cur.ticksLeft / 12.0f, 0f, 1f);
                        float width = dustCollar ? (float) (0.75 + 0.65 * (1.0 - pm))
                                : (float) ((innerCore ? 0.65 : 0.90) + pm * 1.15);
                        w.setNumber(width * fade);
                        double env = dustCollar ? Math.pow(1.0 - pm, 0.8) : Math.sin(pm * Math.PI);
                        int baseA = innerCore ? 165 : (dustCollar ? 140 : 120);
                        c.setNumber((Mth.clamp((int) (baseA * env * fade), 0, 255) << 24) | rgb);
                    }
                }, toVec3f(rig.center), null, null);
                rig.beams.add(beam);
            }
        }
    }

    private static Vec3 funnelPoint(Vec3 center, double time, int strand, double p, boolean innerCore, boolean dustCollar) {
        double h = dustCollar ? (0.15 + p * 4.2) : (0.2 + p * 14.2);
        // Classic tornado funnel curve: tight vortex base widening exponentially into upper storm cloud
        double r = dustCollar ? (1.1 + p * 2.2)
                : ((innerCore ? 0.55 : 0.95) + Math.pow(p, 1.55) * (innerCore ? 3.2 : 5.2));
        // Subtle organic S-bend sway of a real tornado funnel
        double swayX = Math.sin(p * 3.8 + time * 0.09) * 0.55 * p;
        double swayZ = Math.cos(p * 3.4 + time * 0.08) * 0.55 * p;
        double ang = time * (innerCore ? 0.68 : 0.50) + p * 11.5 + strand * (Math.PI * 2.0 / TORNADO_STRANDS);
        return new Vec3(center.x + swayX + Math.cos(ang) * r, center.y + h, center.z + swayZ + Math.sin(ang) * r);
    }

    private static void spawnBulletTimeRing(ClientLevel level, int playerId) {
        for (int seg = 0; seg < BT_RING_SEGS; seg++) {
            boolean white = (seg % 2 == 0);
            BeamEmitter beam = createGlowRibbon(0.14f);
            Constant w = (Constant) beam.getConfig().getWidth();
            Color c = (Color) beam.getConfig().getColor();
            final int segment = seg;
            beam.emmit(new IEffect() {
                @Override public Level getLevel() { return level; }
                @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                    if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)
                            || !QuicksilverPowersClient.isBulletTimeActive()) { hideBeam(obj, beam); return; }
                    float alpha01 = QuicksilverPowersClient.bulletTimeAlpha();
                    double r = QuicksilverPowersClient.bulletTimeRadius();
                    Vec3 base = p.getPosition(pt);
                    double spin = (level.getGameTime() + pt) * 0.012;
                    double a0 = spin + (Math.PI * 2.0 * segment) / BT_RING_SEGS;
                    double a1 = spin + (Math.PI * 2.0 * (segment + 1)) / BT_RING_SEGS;
                    setSegment(obj, beam,
                            new Vec3(base.x + Math.cos(a0) * r, base.y + 0.45, base.z + Math.sin(a0) * r),
                            new Vec3(base.x + Math.cos(a1) * r, base.y + 0.45, base.z + Math.sin(a1) * r));
                    w.setNumber(0.16f * alpha01);
                    c.setNumber((Mth.clamp((int) (175 * alpha01), 0, 255) << 24) | (white ? 0x00D8F2FF : 0x007AC8FF));
                }
            }, new Vector3f(0, -1000, 0), null, null);
            BT_RING_BEAMS.add(beam);
        }
    }

    private static void spawnWallBeams(ClientLevel level, int playerId) {
        for (int s = 0; s < WALL_STRANDS; s++) {
            BeamEmitter beam = createMistRibbon(0.14f);
            final int side = s == 0 ? -1 : 1;
            beam.emmit(new IEffect() {
                @Override public Level getLevel() { return level; }
                @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                    if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)) { hideBeam(obj, beam); return; }
                    Direction face = QuicksilverPowersClient.wallRunFace(p);
                    if (face == null) { hideBeam(obj, beam); return; }
                    Vec3 pos = p.getPosition(pt);
                    Vec3 n = new Vec3(face.getStepX(), 0, face.getStepZ());
                    Vec3 t = new Vec3(-n.z, 0, n.x);
                    Vec3 head = pos.add(n.scale(0.32)).add(t.scale(side * 0.25)).add(0, 0.45, 0);
                    setSegment(obj, beam, head, head.add(0, -2.4, 0));
                }
            }, new Vector3f(0, -1000, 0), null, null);
            WALL_BEAMS.add(beam);
        }
    }

    /** Realistic non-blooming atmospheric mist ribbon (normal alpha blending). */
    private static BeamEmitter createMistRibbon(float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(1.6f));
        cfg.setColor(new Color(0x99C4CCD6));
        cfg.lights.setEnable(false);
        cfg.renderer.setBloomEffect(false);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(WIND_MIST));
        setNormalAlpha(cfg.material);
        return beam;
    }

    /** Subtle glowing silver ribbon used only for the caster's Bullet Time boundary ring. */
    private static BeamEmitter createGlowRibbon(float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(2.0f));
        cfg.setColor(new Color(0xAA90D8FF));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setBloomColor(0xFF4FAEFF);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(WHITE_BEAM));
        setAdditive(cfg.material);
        return beam;
    }

    private static void setNormalAlpha(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static void setAdditive(MaterialSetting m) {
        m.setCull(false);
        m.setDepthTest(true);
        m.setDepthMask(false);
        BlendMode bm = m.getBlendMode();
        bm.setEnableBlend(true);
        bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        bm.setDstColorFactor(GlStateManager.DestFactor.ONE);
        bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
        bm.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static void setSegment(IFXObject obj, BeamEmitter beam, Vec3 a, Vec3 b) {
        obj.updatePos(toVec3f(a));
        beam.getConfig().getEnd().set((float) (b.x - a.x), (float) (b.y - a.y), (float) (b.z - a.z));
    }

    private static void hideBeam(IFXObject obj, BeamEmitter beam) {
        obj.updatePos(new Vector3f(0, -1000, 0));
        beam.getConfig().getEnd().set(0, 0, 0);
    }

    private static void removeTornado(int id) {
        TornadoRig rig = TORNADO_RIGS.remove(id);
        if (rig != null) destroyBeams(rig.beams);
    }

    private static void clearAll() {
        destroyBeams(CONE_BEAMS);
        destroyBeams(BT_RING_BEAMS);
        destroyBeams(WALL_BEAMS);
        for (TornadoRig rig : TORNADO_RIGS.values()) destroyBeams(rig.beams);
        TORNADO_RIGS.clear();
    }

    private static void destroyBeams(List<BeamEmitter> beams) {
        for (BeamEmitter b : beams) {
            if (b != null) try { b.remove(true); } catch (RuntimeException ignored) {}
        }
        beams.clear();
    }

    private static Vector3f toVec3f(Vec3 v) { return new Vector3f((float) v.x, (float) v.y, (float) v.z); }

    @SubscribeEvent public static void onLogout(PlayerEvent.PlayerLoggedOutEvent e) { clearAll(); }
    @SubscribeEvent public static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { clearAll(); }
}
