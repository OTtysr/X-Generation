package dev.xgeneration.magik;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.emitter.IParticleEmitter;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Dot;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.lowdragmc.photon.client.gameobject.particle.TileParticle;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.List;

/** Client-only world-space Photon effects for Limbo Echo. No entity attachment or screen-space pass. */
final class MagikEchoPhoton {
    private static final ResourceLocation SEAM = XGeneration.id("textures/vfx/echo_seam.png");
    private static final ResourceLocation SPARK = XGeneration.id("textures/vfx/echo_spark.png");
    private static final Vec3 UP = new Vec3(0, 1, 0);

    private MagikEchoPhoton() {}

    /** Origin is the snapshotted feet position. The phase and variant are specified by the server. */
    static void play(ClientLevel level, Vec3 origin, Vec3 direction, boolean heavy, boolean release, boolean dark, int variant) {
        if (level == null || Minecraft.getInstance().level != level || !finite(origin)) return;
        if (Minecraft.getInstance().getCameraEntity() != null
                && Minecraft.getInstance().getCameraEntity().distanceToSqr(origin) > 64.0 * 64.0) return;
        Vec3 forward = horizontal(direction);
        Vec3 right = forward.cross(UP);
        MagikEchoShards.add(level, origin, forward, release, dark, variant);
        boolean direct = variant == 2;
        boolean gold = direct || variant == 0 || (variant != 1 && heavy);

        if (!release) {
            MagikEchoArc.addRift(level,origin.add(0,1.02,0),forward,right,variant,dark);
            preCue(level, origin.add(0, 1.02, 0), forward, right, gold, dark);
            return;
        }
        MagikEchoArc.add(level,origin.add(0,1.02,0),forward,right,variant,dark);
        strike(level, origin.add(0, 1.02, 0), forward, right, gold, direct, dark);
    }

    private static void preCue(ClientLevel level, Vec3 center, Vec3 forward, Vec3 right, boolean heavy, boolean dark) {
        float yaw = (float) Math.toDegrees(Math.atan2(forward.x, forward.z));
        float height = heavy ? 0.96f : 0.80f;
        int vivid = dark ? 0xDDEA72FF : 0xDDC77AFF;
        int edge = dark ? 0x7DB636AF : 0x7D8752E9;

        // Two slim, intersecting vertical planes retain a readable slit edge-on.
        ParticleEmitter face = create(SEAM, 1, height, 0, false, 14, 14,
                0x32B56EEF, vivid, edge, 0x005E2FB8);
        face.config.setStartSize(new NumberFunction3(heavy ? 0.24f : 0.19f, height, 0.04f));
        face.config.setStartRotation(new NumberFunction3(0, yaw, -10));
        launch(level, face, center);
        ParticleEmitter side = create(SEAM, 1, height, 0, false, 12, 12,
                0x20AC50EA, 0x6B9E58E8, 0x419044E1, 0x00552DAB);
        side.config.setStartSize(new NumberFunction3(heavy ? 0.15f : 0.12f, height * 0.90f, 0.04f));
        side.config.setStartRotation(new NumberFunction3(0, yaw + 90.0f, -5));
        launch(level, side, center);

        ParticleEmitter sparks = create(SPARK, 8, 0.066f, 1, true, 8, 13,
                0x70EBB9FF, 0xCEA46CFF, 0x65965CE8, 0x00582EAF);
        sparks.config.shape.setShape(new RiftMotes(right, forward));
        launch(level, sparks, center);
    }

    private static void strike(ClientLevel level, Vec3 center, Vec3 forward, Vec3 right,
                               boolean heavy, boolean direct, boolean dark) {
        int shell = heavy ? (dark ? 0xD8FFA16D : 0xD8FFD06C) : (dark ? 0xD8A998FF : 0xD886DCFF);
        int heat = heavy ? (dark ? 0x78F66B8C : 0x78FFA935) : (dark ? 0x78615DFF : 0x784EADFF);
        int core = heavy ? 0xDAFFF0B5 : 0xDAE1F5FF;
        int count = direct ? 21 : heavy ? 23 : 16;

        // The centerline bows forward as well as across: all sprites have real world positions.
        // Only glints drift after impact; neither crest nor seam ever follows the player.
        ParticleEmitter edge = create(SPARK, count, heavy ? 0.088f : 0.082f, 0, true, 6, 7,
                0x26000000 | (shell & 0xFFFFFF), shell, heat, shell & 0xFFFFFF);
        edge.config.shape.setShape(new SlashSamples(count, right, forward, heavy, direct, 0, false));
        launch(level, edge, center);

        ParticleEmitter spine = create(SPARK, count - 4, heavy ? 0.058f : 0.053f, 0, true, 5, 6,
                0x2F000000 | (core & 0xFFFFFF), core, 0x55000000 | (core & 0xFFFFFF), core & 0xFFFFFF);
        spine.config.shape.setShape(new SlashSamples(count - 4, right, forward, heavy, direct, 0.05, false));
        launch(level, spine, center);

        int moteCount = heavy ? 10 : 7;
        ParticleEmitter sparks = create(SPARK, moteCount, heavy ? 0.060f : 0.053f, 1, true, 7, 11,
                core, shell, heat, shell & 0xFFFFFF);
        sparks.config.shape.setShape(new SlashSamples(moteCount, right, forward, heavy, direct, 0.08, true));
        launch(level, sparks, center);
    }

    private static ParticleEmitter create(ResourceLocation texture, int count, float size, float speed,
                                          boolean billboard, int lifeMin, int lifeMax, int... palette) {
        ParticleEmitter emitter = new ParticleEmitter();
        ParticleConfig c = emitter.config;
        c.setDuration(2);
        c.setLooping(false);
        c.setMaxParticles(count);
        c.setSimulationSpace(ParticleConfig.Space.World);
        c.setParallelUpdate(false);
        c.setParallelRendering(false);
        c.setStartLifetime(lifeMin == lifeMax ? new Constant(lifeMin) : new RandomConstant(lifeMin, lifeMax, false));
        c.setStartSpeed(new Constant(speed));
        c.setStartSize(new NumberFunction3(size, size, size));
        c.setStartColor(new Color(0xFFFFFFFF));
        c.shape.setShape(new Dot());
        c.physics.setEnable(false);
        c.trails.setEnable(false);
        c.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst burst = new EmissionSetting.Burst();
        burst.time = 0;
        burst.setCount(new Constant(count));
        burst.cycles = 1;
        burst.probability = 1.0f;
        c.emission.setBursts(List.of(burst));

        c.renderer.setRenderMode(billboard ? RendererSetting.Particle.Mode.Billboard : RendererSetting.Particle.Mode.Vertical);
        c.renderer.setShade(false);
        c.renderer.setLayer(RendererSetting.Layer.Translucent);
        c.renderer.setBloomEffect(false);
        c.lights.setEnable(true);
        c.lights.setBlockLight(new Constant(15));
        c.lights.setSkyLight(new Constant(15));
        c.colorOverLifetime.setEnable(true);
        c.colorOverLifetime.setColor(gradient(palette));

        c.material.setMaterial(new TextureMaterial(texture));
        c.material.setCull(false);
        c.material.setDepthTest(true);
        c.material.setDepthMask(false);
        BlendMode blend = c.material.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        blend.setDstAlphaFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
        return emitter;
    }

    private static void launch(ClientLevel level, ParticleEmitter emitter, Vec3 center) {
        IEffect effect = () -> level;
        emitter.emmit(effect, vector(center), null, null);
    }

    /** Distinct instance per emitter/cast; emits the curved slash in an ordered 1–2 tick sweep. */
    private static final class SlashSamples extends Dot {
        private final int count;
        private final Vec3 right, forward;
        private final boolean heavy, direct, drifting;
        private final double inset;
        private int index;

        SlashSamples(int count, Vec3 right, Vec3 forward, boolean heavy, boolean direct, double inset, boolean drifting) {
            this.count = count;
            this.right = right;
            this.forward = forward;
            this.heavy = heavy;
            this.direct = direct;
            this.inset = inset;
            this.drifting = drifting;
        }

        @Override
        public void nextPosVel(TileParticle particle, IParticleEmitter emitter, Vector3f position,
                               Vector3f rotation, Vector3f scale) {
            double ratio = Math.min(index++, count - 1) / (double) Math.max(1, count - 1);
            double t = 2.0 * ratio - 1.0;
            double theta = t * (direct ? 1.21 : heavy ? 1.30 : 1.23);
            double s = Math.sin(theta);
            double bulge = Math.cos(theta) - Math.cos(direct ? 1.21 : heavy ? 1.30 : 1.23);
            Vec3 shift;
            if (direct) {
                shift = forward.scale(1.03 + 0.74 * bulge - inset)
                        .add(right.scale(0.06 + 0.57 * bulge + 0.17 * s - inset))
                        .add(0, 0.22 + 1.02 * s, 0);
            } else {
                double radius = heavy ? 1.53 : 0.90;
                shift = right.scale(radius * s)
                        .add(forward.scale((heavy ? 0.74 : 0.62) + (heavy ? 0.98 : 0.64) * bulge - inset))
                        .add(0, (heavy ? 0.36 : 0.18) * s + 0.37 * bulge - inset, 0);
            }
            if (drifting) {
                double jitter = (particle.getRandomSource().nextFloat() - 0.5) * 0.12;
                shift = shift.add(right.scale(jitter)).add(0, jitter * 0.85, 0);
                particle.setInternalVelocity(vector(forward.scale(0.023 + Math.abs(jitter) * 0.2)
                        .add(right.scale(s * 0.018)).add(0, 0.007 + Math.abs(jitter) * 0.17, 0)));
            } else {
                particle.setInternalVelocity(new Vector3f());
            }
            particle.setLocalPos(vector(shift).add(position), true);
            particle.setDelay(Math.min(heavy ? 2 : 1, (int) (ratio * (heavy ? 3 : 2))));
        }
    }

    private static final class RiftMotes extends Dot {
        private final Vec3 right, forward;

        RiftMotes(Vec3 right, Vec3 forward) {
            this.right = right;
            this.forward = forward;
        }

        @Override
        public void nextPosVel(TileParticle particle, IParticleEmitter emitter, Vector3f position,
                               Vector3f rotation, Vector3f scale) {
            var random = particle.getRandomSource();
            double side = (random.nextFloat() - 0.5) * 0.27;
            double depth = (random.nextFloat() - 0.5) * 0.11;
            double y = (random.nextFloat() - 0.5) * 1.26;
            particle.setLocalPos(vector(right.scale(side).add(forward.scale(depth)).add(0, y, 0)).add(position), true);
            particle.setInternalVelocity(vector(right.scale(side * 0.10).add(0, 0.013 + random.nextFloat() * 0.018, 0)));
        }
    }

    private static Gradient gradient(int[] palette) {
        Gradient g = new Gradient();
        GradientColor c = g.getGradientColor();
        c.getAP().clear();
        c.getRP().clear();
        c.getGP().clear();
        c.getBP().clear();
        for (int i = 0; i < palette.length; i++) {
            int rgba = palette[i];
            float time = i / (float) (palette.length - 1);
            c.addAlpha(time, (rgba >>> 24) / 255.0f);
            c.addRGB(time, (rgba >> 16 & 255) / 255.0f, (rgba >> 8 & 255) / 255.0f, (rgba & 255) / 255.0f);
        }
        return g;
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static Vec3 horizontal(Vec3 v) {
        if (!finite(v)) return new Vec3(0, 0, 1);
        Vec3 flat = new Vec3(v.x, 0, v.z);
        return flat.horizontalDistanceSqr() < 1.0e-6 ? new Vec3(0, 0, 1) : flat.normalize();
    }

    private static Vector3f vector(Vec3 v) {
        return new Vector3f((float) v.x, (float) v.y, (float) v.z);
    }
}
