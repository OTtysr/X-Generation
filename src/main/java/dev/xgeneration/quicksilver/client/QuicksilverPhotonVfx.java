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
 * Photon (com.lowdragmc.photon) 3D ribbon VFX for Quicksilver:
 * - Right-Click Arm-Spin Cyclone: 4 smooth glowing silver-cyan helical wind ribbons expanding from hands.
 * - Skill 2 Orbit Tornado: 6 towering glowing silver-cyan helical funnel ribbons (14 blocks tall).
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class QuicksilverPhotonVfx {
    private static final ResourceLocation WHITE_BEAM = XGeneration.id("textures/vfx/quicksilver_white_beam.png");
    private static final ResourceLocation PHOTON_LASER = ResourceLocation.tryBuild("photon", "textures/particle/laser.png");

    private static final int CONE_STRANDS = 4, CONE_SEGS = 10;
    private static final int TORNADO_STRANDS = 6, TORNADO_SEGS = 14;

    private static ClientLevel lastLevel;
    private static final List<BeamEmitter> CONE_BEAMS = new ArrayList<>();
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
        if (ticksLeft <= 0) {
            removeTornado(id);
            return;
        }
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

        // Manage Right-Click Photon wind-cone beams
        boolean coneOn = QuicksilverPowersClient.isArmVortexing(mc.player);
        if (coneOn && CONE_BEAMS.isEmpty()) {
            spawnConeBeams(mc.level, mc.player.getId());
        } else if (!coneOn && !CONE_BEAMS.isEmpty()) {
            clearCone();
        }

        // Expire Skill 2 Photon tornado rigs
        Iterator<Map.Entry<Integer, TornadoRig>> it = TORNADO_RIGS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            TornadoRig rig = entry.getValue();
            if (--rig.ticksLeft <= 0) {
                destroyBeams(rig.beams);
                it.remove();
            }
        }
    }

    private static void spawnConeBeams(ClientLevel level, int playerId) {
        for (int s = 0; s < CONE_STRANDS; s++) {
            boolean white = (s % 2 == 0);
            for (int seg = 0; seg < CONE_SEGS; seg++) {
                BeamEmitter beam = createRibbon(white, 0.08f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                IEffect fx = new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        if (!(level.getEntity(playerId) instanceof AbstractClientPlayer p)
                                || !QuicksilverPowersClient.isArmVortexing(p)) {
                            hideBeam(obj, beam);
                            return;
                        }
                        Vec3 eye = p.getEyePosition(pt).add(0.0, -0.26, 0.0);
                        Vec3 look = p.getViewVector(pt).normalize();
                        Vec3 right = look.cross(new Vec3(0, 1, 0));
                        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
                        Vec3 up = right.cross(look).normalize();

                        double t = (level.getGameTime() + pt) * 0.95;
                        double p0 = (double) segment / CONE_SEGS;
                        double p1 = (double) (segment + 1) / CONE_SEGS;
                        Vec3 a = conePoint(eye, look, right, up, t, strand, p0);
                        Vec3 b = conePoint(eye, look, right, up, t, strand, p1);
                        obj.updatePos(toVec3f(a));
                        beam.getConfig().getEnd().set((float) (b.x - a.x), (float) (b.y - a.y), (float) (b.z - a.z));

                        double pm = (p0 + p1) * 0.5;
                        w.setNumber((float) (0.065 + 0.085 * Math.sin(pm * Math.PI)));
                        int alpha = Mth.clamp((int) (220.0 * Math.sin(pm * Math.PI)), 0, 255);
                        c.setNumber((alpha << 24) | (white ? 0x00FFFFFF : 0x0090D8FF));
                    }
                };
                beam.emmit(fx, new Vector3f(0, -1000, 0), null, null);
                CONE_BEAMS.add(beam);
            }
        }
    }

    private static Vec3 conePoint(Vec3 eye, Vec3 look, Vec3 right, Vec3 up, double t, int strand, double p) {
        double dist = 0.55 + p * 8.0;
        double radius = 0.28 + p * 2.15;
        double ang = t + p * 7.5 + strand * (Math.PI * 2.0 / CONE_STRANDS);
        return eye.add(look.scale(dist))
                .add(right.scale(Math.cos(ang) * radius))
                .add(up.scale(Math.sin(ang) * radius));
    }

    private static void spawnTornadoBeams(ClientLevel level, int tornadoId, TornadoRig rig) {
        for (int s = 0; s < TORNADO_STRANDS; s++) {
            boolean white = (s % 2 == 0);
            for (int seg = 0; seg < TORNADO_SEGS; seg++) {
                BeamEmitter beam = createRibbon(white, 0.16f);
                Constant w = (Constant) beam.getConfig().getWidth();
                Color c = (Color) beam.getConfig().getColor();
                final int strand = s, segment = seg;
                IEffect fx = new IEffect() {
                    @Override public Level getLevel() { return level; }
                    @Override public void updateFXObjectFrame(IFXObject obj, float pt) {
                        TornadoRig cur = TORNADO_RIGS.get(tornadoId);
                        if (cur == null || cur.ticksLeft <= 0) { hideBeam(obj, beam); return; }
                        double t = (level.getGameTime() + pt) * 0.72;
                        double p0 = (double) segment / TORNADO_SEGS;
                        double p1 = (double) (segment + 1) / TORNADO_SEGS;
                        Vec3 a = funnelPoint(cur.center, t, strand, p0);
                        Vec3 b = funnelPoint(cur.center, t, strand, p1);
                        obj.updatePos(toVec3f(a));
                        beam.getConfig().getEnd().set((float) (b.x - a.x), (float) (b.y - a.y), (float) (b.z - a.z));

                        double pm = (p0 + p1) * 0.5;
                        float fade = Mth.clamp(cur.ticksLeft / 12.0f, 0f, 1f);
                        w.setNumber((float) ((0.14 + 0.22 * pm) * fade));
                        int alpha = Mth.clamp((int) (235.0 * Math.sin(pm * Math.PI) * fade), 0, 255);
                        c.setNumber((alpha << 24) | (white ? 0x00FFFFFF : 0x0088D4FF));
                    }
                };
                beam.emmit(fx, toVec3f(rig.center), null, null);
                rig.beams.add(beam);
            }
        }
    }

    private static Vec3 funnelPoint(Vec3 center, double t, int strand, double p) {
        double h = 0.25 + p * 14.0;
        double r = 0.95 + Math.pow(p, 1.15) * 4.85;
        double ang = t + p * 10.5 + strand * (Math.PI * 2.0 / TORNADO_STRANDS);
        return new Vec3(center.x + Math.cos(ang) * r, center.y + h, center.z + Math.sin(ang) * r);
    }

    private static BeamEmitter createRibbon(boolean white, float width) {
        BeamEmitter beam = new BeamEmitter();
        BeamConfig cfg = beam.getConfig();
        cfg.setDuration(72000);
        cfg.setLooping(false);
        cfg.setStartDelay(0);
        cfg.setWidth(new Constant(width));
        cfg.setEmitRate(new Constant(2.2f));
        cfg.setColor(new Color(white ? 0xFFFFFFFF : 0xFF90D8FF));
        cfg.lights.setEnable(true);
        cfg.renderer.setBloomEffect(true);
        cfg.renderer.setBloomColor(white ? 0xFFFFFFFF : 0xFF4FAEFF);
        cfg.renderer.setLayer(RendererSetting.Layer.Translucent);
        cfg.material.setMaterial(new TextureMaterial(white ? WHITE_BEAM : PHOTON_LASER));
        setAdditive(cfg.material);
        return beam;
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

    private static void hideBeam(IFXObject obj, BeamEmitter beam) {
        obj.updatePos(new Vector3f(0, -1000, 0));
        beam.getConfig().getEnd().set(0, 0, 0);
    }

    private static void removeTornado(int id) {
        TornadoRig rig = TORNADO_RIGS.remove(id);
        if (rig != null) destroyBeams(rig.beams);
    }

    private static void clearCone() { destroyBeams(CONE_BEAMS); }

    private static void clearAll() {
        clearCone();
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
