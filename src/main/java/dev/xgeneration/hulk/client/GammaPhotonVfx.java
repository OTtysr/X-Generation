package dev.xgeneration.hulk.client;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.lowdraglib.utils.curve.ExplicitCubicBezierCurve2;
import com.lowdragmc.photon.client.fx.FX;
import com.lowdragmc.photon.client.fx.FXEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.curve.Curve;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.curve.ECBCurves;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Circle;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Cone;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import dev.xgeneration.XGeneration;
import dev.xgeneration.hulk.GammaVfx;
import dev.xgeneration.hulk.Hulk;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec2;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * 基于 Photon 1.1.17 粒子引擎的浩克全技能泛光特效实现（砸地、冲撞、伽马怒吼、蓄力拳）。
 */
final class GammaPhotonVfx {
    private static final ResourceLocation TEX_RING = ResourceLocation.tryBuild("photon", "textures/particle/ring.png");
    private static final ResourceLocation TEX_SMOKE = ResourceLocation.tryBuild("photon", "textures/particle/smoke.png");
    private static final ResourceLocation TEX_SPARK = ResourceLocation.tryBuild("photon", "textures/particle/kila_tail.png");
    private static final ResourceLocation TEX_LASER = ResourceLocation.tryBuild("photon", "textures/particle/laser.png");

    private static FX gammaSlamFx;
    private static FX gammaChargeHitFx;
    private static FX gammaRoarFx;
    private static FX gammaPunchFx;

    private GammaPhotonVfx() {
    }

    /**
     * 向公共侧 {@link GammaVfx} 注册基于 Photon 的客户端特效播放入口。
     */
    static void register() {
        GammaVfx.setClientHandler(GammaPhotonVfx::play);
    }

    private static void play(int type, double x, double y, double z, float scale) {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            return;
        }
        FX fx = resolveFx(type);
        if (fx == null) {
            return;
        }
        float safeScale = Math.max(0.25F, scale);
        try {
            WorldPosEffect effect = new WorldPosEffect(fx, level, x, y, z);
            effect.setScale(safeScale, safeScale, safeScale);
            effect.setAllowMulti(true);
            effect.start();
        } catch (RuntimeException failure) {
            Hulk.LOGGER.warn("播放 Photon 红坦克特效 {} 失败", type, failure);
        }
    }

    private static FX resolveFx(int type) {
        return switch (type) {
            case GammaVfx.VFX_GAMMA_SLAM -> {
                if (gammaSlamFx == null) {
                    gammaSlamFx = buildGammaSlamFx();
                }
                yield gammaSlamFx;
            }
            case GammaVfx.VFX_GAMMA_CHARGE_HIT -> {
                if (gammaChargeHitFx == null) {
                    gammaChargeHitFx = buildGammaChargeHitFx();
                }
                yield gammaChargeHitFx;
            }
            case GammaVfx.VFX_GAMMA_ROAR -> {
                if (gammaRoarFx == null) {
                    gammaRoarFx = buildGammaRoarFx();
                }
                yield gammaRoarFx;
            }
            case GammaVfx.VFX_GAMMA_PUNCH -> {
                if (gammaPunchFx == null) {
                    gammaPunchFx = buildGammaPunchFx();
                }
                yield gammaPunchFx;
            }
            default -> null;
        };
    }

    private static FX buildGammaSlamFx() {
        FX fx = new FX();
        fx.setFxLocation(XGeneration.id("gamma_slam"));

        ParticleEmitter ring = createBaseEmitter("slam_ring", TEX_RING, true, true, RendererSetting.Particle.Mode.Horizontal);
        ring.config.setDuration(20);
        ring.config.setStartLifetime(new Constant(16));
        ring.config.setStartSpeed(new Constant(0F));
        ring.config.setStartSize(new NumberFunction3(1.0F, 1.0F, 1.0F));
        setBursts(ring, burst(0, 1), burst(2, 1));
        setSizeCurve(ring, 0.9F, 9.0F);
        setGradient(ring,
            new float[] {0F, 0.30F, 0.75F, 1.0F},
            new float[] {0.95F, 0.88F, 0.42F, 0F},
            new float[][] {
                {1.00F, 0.86F, 0.68F},
                {0.98F, 0.24F, 0.14F},
                {0.68F, 0.10F, 0.08F},
                {0.32F, 0.04F, 0.04F}
            });
        fx.getMainFX().objects().add(ring);

        ParticleEmitter sparks = createBaseEmitter("slam_sparks", TEX_SPARK, true, true, RendererSetting.Particle.Mode.Billboard);
        sparks.config.setDuration(18);
        sparks.config.setStartLifetime(new RandomConstant(10, 20, false));
        sparks.config.setStartSpeed(new RandomConstant(0.28F, 0.62F, true));
        sparks.config.setStartSize(new NumberFunction3(
            new RandomConstant(0.22F, 0.42F, true),
            new RandomConstant(0.22F, 0.42F, true),
            new RandomConstant(0.22F, 0.42F, true)
        ));
        Cone cone = new Cone();
        cone.setAngle(65.0F);
        cone.setRadius(0.6F);
        sparks.config.shape.setShape(cone);
        sparks.config.forceOverLifetime.setEnable(true);
        sparks.config.forceOverLifetime.setForce(new NumberFunction3(0F, -0.032F, 0F));
        setBursts(sparks, burst(0, 44));
        setSizeCurve(sparks, 1.0F, 0.15F);
        setGradient(sparks,
            new float[] {0F, 0.45F, 1.0F},
            new float[] {1.0F, 0.88F, 0F},
            new float[][] {
                {1.00F, 0.84F, 0.50F},
                {1.00F, 0.30F, 0.12F},
                {0.58F, 0.08F, 0.06F}
            });
        fx.getMainFX().objects().add(sparks);

        ParticleEmitter dust = createBaseEmitter("slam_dust", TEX_SMOKE, false, false, RendererSetting.Particle.Mode.Billboard);
        dust.config.setDuration(24);
        dust.config.setStartLifetime(new RandomConstant(16, 26, false));
        dust.config.setStartSpeed(new RandomConstant(0.18F, 0.36F, true));
        dust.config.setStartSize(new NumberFunction3(
            new RandomConstant(0.9F, 1.5F, true),
            new RandomConstant(0.9F, 1.5F, true),
            new RandomConstant(0.9F, 1.5F, true)
        ));
        Circle circle = new Circle();
        circle.setRadius(1.0F);
        dust.config.shape.setShape(circle);
        setBursts(dust, burst(0, 26));
        setSizeCurve(dust, 0.8F, 1.9F);
        setGradient(dust,
            new float[] {0F, 0.40F, 1.0F},
            new float[] {0.62F, 0.42F, 0F},
            new float[][] {
                {0.68F, 0.36F, 0.32F},
                {0.48F, 0.28F, 0.26F},
                {0.28F, 0.18F, 0.18F}
            });
        fx.getMainFX().objects().add(dust);
        return fx;
    }

    private static FX buildGammaChargeHitFx() {
        FX fx = new FX();
        fx.setFxLocation(XGeneration.id("gamma_charge_hit"));

        ParticleEmitter burstRing = createBaseEmitter("charge_ring", TEX_RING, true, true, RendererSetting.Particle.Mode.Billboard);
        burstRing.config.setDuration(12);
        burstRing.config.setStartLifetime(new Constant(10));
        burstRing.config.setStartSpeed(new Constant(0F));
        burstRing.config.setStartSize(new NumberFunction3(1.0F, 1.0F, 1.0F));
        setBursts(burstRing, burst(0, 1));
        setSizeCurve(burstRing, 0.5F, 4.2F);
        setGradient(burstRing,
            new float[] {0F, 0.40F, 1.0F},
            new float[] {0.95F, 0.75F, 0F},
            new float[][] {
                {1.00F, 0.86F, 0.72F},
                {1.00F, 0.24F, 0.14F},
                {0.58F, 0.08F, 0.06F}
            });
        fx.getMainFX().objects().add(burstRing);

        ParticleEmitter sparks = createBaseEmitter("charge_sparks", TEX_SPARK, true, true, RendererSetting.Particle.Mode.Billboard);
        sparks.config.setDuration(14);
        sparks.config.setStartLifetime(new RandomConstant(8, 15, false));
        sparks.config.setStartSpeed(new RandomConstant(0.24F, 0.56F, true));
        sparks.config.setStartSize(new NumberFunction3(0.26F, 0.26F, 0.26F));
        Sphere sphere = new Sphere();
        sphere.setRadius(0.35F);
        sparks.config.shape.setShape(sphere);
        setBursts(sparks, burst(0, 28));
        setSizeCurve(sparks, 1.0F, 0.15F);
        setGradient(sparks,
            new float[] {0F, 1.0F},
            new float[] {1.0F, 0F},
            new float[][] {
                {1.00F, 0.78F, 0.46F},
                {0.88F, 0.14F, 0.10F}
            });
        fx.getMainFX().objects().add(sparks);
        return fx;
    }

    private static FX buildGammaRoarFx() {
        FX fx = new FX();
        fx.setFxLocation(XGeneration.id("gamma_roar"));

        ParticleEmitter wave = createBaseEmitter("roar_wave", TEX_RING, true, true, RendererSetting.Particle.Mode.Horizontal);
        wave.config.setDuration(24);
        wave.config.setStartLifetime(new Constant(20));
        wave.config.setStartSpeed(new Constant(0F));
        wave.config.setStartSize(new NumberFunction3(1.0F, 1.0F, 1.0F));
        setBursts(wave, burst(0, 1), burst(4, 1));
        setSizeCurve(wave, 0.8F, 11.5F);
        setGradient(wave,
            new float[] {0F, 0.30F, 0.75F, 1.0F},
            new float[] {0.95F, 0.88F, 0.42F, 0F},
            new float[][] {
                {1.00F, 0.76F, 0.62F},
                {0.98F, 0.18F, 0.14F},
                {0.72F, 0.08F, 0.08F},
                {0.34F, 0.04F, 0.04F}
            });
        fx.getMainFX().objects().add(wave);

        ParticleEmitter pillar = createBaseEmitter("roar_pillar", TEX_LASER, true, true, RendererSetting.Particle.Mode.VerticalBillboard);
        pillar.config.setDuration(20);
        pillar.config.setStartLifetime(new RandomConstant(14, 22, false));
        pillar.config.setStartSpeed(new RandomConstant(0.14F, 0.28F, true));
        pillar.config.setStartSize(new NumberFunction3(0.45F, 2.4F, 0.45F));
        Circle circle = new Circle();
        circle.setRadius(0.95F);
        pillar.config.shape.setShape(circle);
        pillar.config.forceOverLifetime.setEnable(true);
        pillar.config.forceOverLifetime.setForce(new NumberFunction3(0F, 0.022F, 0F));
        setBursts(pillar, burst(0, 18));
        setSizeCurve(pillar, 0.8F, 1.4F);
        setGradient(pillar,
            new float[] {0F, 0.40F, 1.0F},
            new float[] {0.88F, 0.65F, 0F},
            new float[][] {
                {1.00F, 0.72F, 0.56F},
                {0.96F, 0.18F, 0.14F},
                {0.48F, 0.06F, 0.06F}
            });
        fx.getMainFX().objects().add(pillar);

        ParticleEmitter motes = createBaseEmitter("roar_motes", TEX_SPARK, true, true, RendererSetting.Particle.Mode.Billboard);
        motes.config.setDuration(20);
        motes.config.setStartLifetime(new RandomConstant(14, 24, false));
        motes.config.setStartSpeed(new RandomConstant(0.26F, 0.64F, true));
        motes.config.setStartSize(new NumberFunction3(0.28F, 0.28F, 0.28F));
        Sphere sphere = new Sphere();
        sphere.setRadius(0.8F);
        motes.config.shape.setShape(sphere);
        setBursts(motes, burst(0, 52));
        setSizeCurve(motes, 1.0F, 0.12F);
        setGradient(motes,
            new float[] {0F, 0.50F, 1.0F},
            new float[] {1.0F, 0.85F, 0F},
            new float[][] {
                {1.00F, 0.80F, 0.58F},
                {0.98F, 0.20F, 0.14F},
                {0.48F, 0.06F, 0.06F}
            });
        fx.getMainFX().objects().add(motes);
        return fx;
    }

    private static FX buildGammaPunchFx() {
        FX fx = new FX();
        fx.setFxLocation(XGeneration.id("gamma_punch"));

        ParticleEmitter ring = createBaseEmitter("punch_ring", TEX_RING, true, true, RendererSetting.Particle.Mode.Billboard);
        ring.config.setDuration(10);
        ring.config.setStartLifetime(new Constant(9));
        ring.config.setStartSpeed(new Constant(0F));
        ring.config.setStartSize(new NumberFunction3(1.0F, 1.0F, 1.0F));
        setBursts(ring, burst(0, 1));
        setSizeCurve(ring, 0.4F, 3.8F);
        setGradient(ring,
            new float[] {0F, 0.35F, 1.0F},
            new float[] {0.95F, 0.72F, 0F},
            new float[][] {
                {1.00F, 0.86F, 0.66F},
                {1.00F, 0.26F, 0.14F},
                {0.62F, 0.08F, 0.06F}
            });
        fx.getMainFX().objects().add(ring);

        ParticleEmitter sparks = createBaseEmitter("punch_sparks", TEX_SPARK, true, true, RendererSetting.Particle.Mode.Billboard);
        sparks.config.setDuration(12);
        sparks.config.setStartLifetime(new RandomConstant(7, 13, false));
        sparks.config.setStartSpeed(new RandomConstant(0.22F, 0.52F, true));
        sparks.config.setStartSize(new NumberFunction3(0.24F, 0.24F, 0.24F));
        Sphere sphere = new Sphere();
        sphere.setRadius(0.25F);
        sparks.config.shape.setShape(sphere);
        setBursts(sparks, burst(0, 26));
        setSizeCurve(sparks, 1.0F, 0.15F);
        setGradient(sparks,
            new float[] {0F, 1.0F},
            new float[] {1.0F, 0F},
            new float[][] {
                {1.00F, 0.82F, 0.48F},
                {0.92F, 0.16F, 0.10F}
            });
        fx.getMainFX().objects().add(sparks);
        return fx;
    }

    private static ParticleEmitter createBaseEmitter(
        String name, ResourceLocation texture, boolean additive, boolean bloom,
        RendererSetting.Particle.Mode renderMode
    ) {
        ParticleEmitter emitter = new ParticleEmitter();
        emitter.setName(name);
        ParticleConfig cfg = emitter.config;
        cfg.setLooping(false);
        cfg.setMaxParticles(200);
        cfg.emission.setEmissionRate(new Constant(0F));

        cfg.material.setMaterial(new TextureMaterial(texture));
        cfg.material.setCull(false);
        cfg.material.setDepthMask(false);
        cfg.material.getBlendMode().setEnableBlend(true);
        if (additive) {
            cfg.material.getBlendMode().setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
            cfg.material.getBlendMode().setDstColorFactor(GlStateManager.DestFactor.ONE);
        } else {
            cfg.material.getBlendMode().setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
            cfg.material.getBlendMode().setDstColorFactor(GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        }

        cfg.renderer.setRenderMode(renderMode);
        cfg.renderer.setBloomEffect(bloom);
        cfg.lights.setEnable(true);
        cfg.lights.setSkyLight(new Constant(15));
        cfg.lights.setBlockLight(new Constant(15));
        return emitter;
    }

    private static EmissionSetting.Burst burst(int time, int count) {
        EmissionSetting.Burst b = new EmissionSetting.Burst();
        b.time = time;
        b.cycles = 1;
        b.interval = 1;
        b.probability = 1.0F;
        b.setCount(new Constant(count));
        return b;
    }

    private static void setBursts(ParticleEmitter emitter, EmissionSetting.Burst... bursts) {
        List<EmissionSetting.Burst> list = new ArrayList<>();
        for (EmissionSetting.Burst b : bursts) {
            list.add(b);
        }
        emitter.config.emission.setBursts(list);
    }

    private static void setSizeCurve(ParticleEmitter emitter, float startSize, float endSize) {
        float maxVal = Math.max(0.1F, Math.max(startSize, endSize));
        float y0 = startSize / maxVal;
        float y1 = endSize / maxVal;
        // Photon 的 Curve.get() 使用 lower/upper（而非 min/max）映射曲线值。
        Curve curve = new Curve(0F, maxVal, 0F, maxVal, startSize, "", "");
        ECBCurves curves = new ECBCurves();
        curves.clear();
        curves.add(new ExplicitCubicBezierCurve2(
            new Vec2(0F, y0),
            new Vec2(0.25F, y0 + (y1 - y0) * 0.55F),
            new Vec2(0.75F, y1),
            new Vec2(1.0F, y1)
        ));
        curve.setCurves(curves);
        emitter.config.sizeOverLifetime.setEnable(true);
        emitter.config.sizeOverLifetime.setSize(new NumberFunction3(curve, curve.copy(), curve.copy()));
    }

    private static void setGradient(ParticleEmitter emitter, float[] times, float[] alphas, float[][] rgbs) {
        Gradient gradient = new Gradient();
        GradientColor gc = gradient.getGradientColor();
        gc.getAP().clear();
        gc.getRP().clear();
        gc.getGP().clear();
        gc.getBP().clear();
        for (int i = 0; i < times.length; i++) {
            gc.addAlpha(times[i], alphas[i]);
            gc.addRGB(times[i], rgbs[i][0], rgbs[i][1], rgbs[i][2]);
        }
        emitter.config.colorOverLifetime.setEnable(true);
        emitter.config.colorOverLifetime.setColor(gradient);
    }

    /**
     * 在任意世界坐标播放一次 Photon 特效，不绑定方块状态。
     */
    private static final class WorldPosEffect extends FXEffect {
        private final double x;
        private final double y;
        private final double z;

        private WorldPosEffect(FX fx, Level level, double x, double y, double z) {
            super(fx, level);
            this.x = x;
            this.y = y;
            this.z = z;
        }

        @Override
        public void start() {
            this.runtime = this.fx.createRuntime();
            IFXObject root = this.runtime.getRoot();
            root.updatePos(new Vector3f((float) x, (float) y, (float) z).add(this.offset));
            root.updateRotation(this.rotation);
            root.updateScale(this.scale);
            this.runtime.emmit(this);
        }
    }
}
