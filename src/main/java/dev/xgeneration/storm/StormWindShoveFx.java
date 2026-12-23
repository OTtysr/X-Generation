package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.kosmx.playerAnim.api.TransformType;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.api.layered.IAnimation;
import dev.kosmx.playerAnim.core.util.Vec3f;
import dev.kosmx.playerAnim.minecraftApi.PlayerAnimationFactory;
import dev.xgeneration.XGeneration;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import net.minecraft.client.ParticleStatus;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.joml.Matrix4f;

/** Authoritative wind-shove cue: geometry, a single pushing arm, and a shared owner-only pulse. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class StormWindShoveFx {
    private static final int LIFE = 10, MAX_WAVES = 18, POSE_END = 9;
    private static final int GRAY = 0x60635F, PALE = 0xFDF8EA, FROST_SHADE=0x7395a7, FROST_WHITE=0xf3fcff;
    private static final int SURGE_SHADE=0x415976, SURGE_MIST=0xD6F9F7, MAX_FROST_PER_TICK=36;
    private static final RenderType AIR = PressureMaterial.createType();
    private static final ArrayDeque<Wave> WAVES = new ArrayDeque<>();
    private static ClientLevel level;
    private static long frostTick=Long.MIN_VALUE;
    private static int frostParticles;

    private record Wave(int owner, Vec3 root, Vec3 forward, Vec3 side, Vec3 up, float range,
                        boolean hit, boolean cold, boolean upgraded, long birth) {
        Vec3 at(double distance, double across, double height) {
            return root.add(forward.scale(Mth.clamp(distance, .03, range)))
                    .add(side.scale(across)).add(up.scale(height));
        }
    }

    private StormWindShoveFx() {}

    private static void useLevel(ClientLevel current) {
        if (level == current) return;
        level = current;
        WAVES.clear();
        frostTick=Long.MIN_VALUE;
        frostParticles=0;
    }

    static void accept(ClientLevel current, int owner, Vec3 root, Vec3 forward, float range, boolean hit, boolean cold) {
        useLevel(current);
        if (level == null) return;
        Vec3 side = new Vec3(forward.z, 0, -forward.x);
        side = side.lengthSqr() < .001 ? new Vec3(1, 0, 0) : side.normalize();
        Vec3 up = forward.cross(side).normalize();
        boolean upgraded=level.getEntity(owner) instanceof Player actor && StormControls.visualLevelTwo(actor);
        var wave = new Wave(owner, root, forward, side, up, range, hit, cold, upgraded, level.getGameTime());
        while (WAVES.size() >= MAX_WAVES) WAVES.removeFirst();
        WAVES.addLast(wave);
        StormImpactFeedback.windKick(owner,hit ? .70f : .48f,false);
        if (cold) frost(wave);
    }

    private static void frost(Wave wave) {
        var mc=Minecraft.getInstance();
        if (mc.player==null || mc.player.distanceToSqr(wave.root)>20*20) return;
        // One soft ice tick near the moving crest; the original cast's wind sound is unchanged.
        Vec3 sound=wave.at(wave.range*.57,0,.08);
        level.playLocalSound(sound.x,sound.y,sound.z,SoundEvents.AMETHYST_BLOCK_HIT,
                SoundSource.PLAYERS,.22f,1.27f,true);
        if (wave.birth!=frostTick) {
            frostTick=wave.birth;
            frostParticles=0;
        }
        int count=switch(mc.options.particles().get()) {
            case ALL -> 13;
            case DECREASED -> 7;
            default -> 3;
        };
        if (wave.range<1) count=Math.min(count,5);
        for (int i=0;i<count && frostParticles<MAX_FROST_PER_TICK;i++) {
            double f=(i+.42)/count, drift=Math.sin(i*2.399963+wave.birth*.45);
            double y=.17*Math.cos(i*3.27+wave.birth*.52);
            Vec3 p=wave.at(wave.range*(.15+.77*f),drift*(.13+.42*f),y);
            Vec3 v=wave.forward.scale(.10+.11*f).add(wave.side.scale(drift*.051)).add(0,-.023,0);
            var snow=mc.particleEngine.createParticle(ParticleTypes.SNOWFLAKE,p.x,p.y,p.z,v.x,v.y,v.z);
            frostParticles++;
            if (snow!=null) {
                snow.setLifetime(8+(i%5));
                snow.scale(.44f+(i%4)*.08f);
                snow.setColor(.90f,.97f,1f);
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
        var mc = Minecraft.getInstance();
        useLevel(mc.level);
        if (level == null || WAVES.isEmpty()) return;
        long now = level.getGameTime();
        WAVES.removeIf(wave -> now - wave.birth >= LIFE);
        if (WAVES.isEmpty()) return;
        Vec3 camera = event.getCamera().getPosition();
        var buffers = mc.renderBuffers().bufferSource();
        var passMaterial = ShaderCompat.lightType(AIR);
        var sink = ShaderCompat.lightBuffer(buffers, passMaterial);
        Matrix4f matrix = event.getPoseStack().last().pose();
        boolean reduced = mc.options.particles().get() != ParticleStatus.ALL;
        int detailed=0;
        for (Wave wave : WAVES) {
            double age = now - wave.birth + event.getPartialTick();
            double rangeToEye = wave.root.distanceToSqr(camera);
            if (age >= 0 && age < LIFE && rangeToEye <= 54 * 54) {
                boolean lite=reduced || rangeToEye>19*19;
                boolean elite=wave.upgraded && !lite && detailed<4;
                if (elite) detailed++;
                draw(sink,matrix,wave,camera,age,lite,elite);
            }
        }
        buffers.endBatch(passMaterial);
    }

    private static void draw(VertexConsumer out, Matrix4f matrix, Wave wave, Vec3 camera, double age, boolean reduced, boolean elite) {
        double t = age / LIFE;
        double eased = 1 - (1 - t) * (1 - t);
        double depth = wave.range * (.10 + .89 * eased);
        double fade = Mth.clamp(.55 + age * .25, 0, 1) * (1 - t) * (1 - .36 * t);
        // Pressure travels forward along the real shot, bowing back at the two ends.
        double space = Math.min(1, wave.range * 1.02);
        double reach = (.40 + (.29 + .05 * (wave.hit ? 1 : 0)) * depth) * space * (wave.range>7.001f ? 1.21 : 1);
        int steps = reduced ? 14 : 23;
        if (elite) stormFoam(out,matrix,wave,camera,age,depth,reach,fade,space);
        crest(out, matrix, wave, camera, depth, reach, .04, .090 + .055 * eased,
                age, (int) ((wave.hit ? 217 : 191) * fade), steps,elite);
        crest(out, matrix, wave, camera, depth - (.22 + .38 * eased), reach * .88, -.33 - .10 * eased,
                .050 + .025 * eased, age + 2.1, (int) (128 * fade), steps,elite);
        if (wave.hit && age < 6.4)
            crest(out, matrix, wave, camera, depth - .12, reach * 1.07, .36, .054, age - 1,
                    (int) (149 * fade * (1 - age / 6.4)), steps,elite);
        int strips = reduced ? 5 : 9;
        for (int i = 0; i < strips; i++) {
            double u = (i + .4) / strips * 2 - 1;
            double tilt = (i % 3 - 1) * .22;
            double s = Mth.clamp(depth - .13 - .16 * (i % 3), .05, wave.range);
            double length = (.34 + depth * .13 + .15 * (i % 3)) * space;
            Vec3 tail = wave.at(s - length, reach * u * .54, tilt * .72);
            Vec3 middle = wave.at(s - length * .44, reach * u * .79, tilt + .09 * Math.sin(age * .46 + i));
            Vec3 tip = wave.at(s, reach * u, tilt - .02).add(wave.side.scale(.12 * u));
            int alpha = (int) ((wave.hit ? 177 : 149) * fade * (.73 + .27 * Math.cos(i * .84)));
            stroke(out, matrix, camera, tail, middle, .008, .043, 0, alpha,wave.cold,elite);
            stroke(out, matrix, camera, middle, tip, .043, .008, alpha, 0,wave.cold,elite);
        }
    }

    private static void stormFoam(VertexConsumer out,Matrix4f matrix,Wave wave,Vec3 camera,
                                  double age,double depth,double reach,double fade,double space) {
        // The staggered secondary crests shear away behind the first thrust.
        crest(out,matrix,wave,camera,depth-.48*space,reach*1.054,-.18,.13*space,
                age+2.5,(int)(114*fade),13,true);
        crest(out,matrix,wave,camera,depth-.84*space,reach*.82,-.49,.102*space,
                age-.63,(int)(99*fade),11,true);
        for (int side : new int[]{-1,1}) for (int s=0;s<3;s++) {
            double u=side*(.53+s*.16), h=-.42+s*.22;
            double length=(.46+depth*.19)*space;
            double d=depth-(.33+.12*s)*space;
            Vec3 tail=wave.at(d-length,reach*u*.46,h*.61);
            Vec3 middle=wave.at(d-length*.42,reach*u*.79,h+.10*Math.sin(age*.54+s));
            Vec3 tip=wave.at(d,reach*u*.99,h-.07);
            int gain=(int)((142-s*14)*fade);
            stroke(out,matrix,camera,tail,middle,.009,.076*space,0,gain,wave.cold,true);
            stroke(out,matrix,camera,middle,tip,.076*space,.009,gain,0,wave.cold,true);
        }
    }

    private static void crest(VertexConsumer out, Matrix4f matrix, Wave wave, Vec3 camera, double depth,
                              double reach, double height, double width, double phase, int alpha, int steps,boolean elite) {
        for (int i = 0; i < steps; i++) {
            double a = -1 + 2 * (double) i / steps, b = -1 + 2 * (double) (i + 1) / steps;
            Vec3 v0 = crestPoint(wave, depth, reach, height, phase, a);
            Vec3 v1 = crestPoint(wave, depth, reach, height, phase, b);
            double l0 = Math.max(0, 1 - a * a), l1 = Math.max(0, 1 - b * b);
            double turn0 = .68 + .32 * Math.sin(phase * .57 + a * 6);
            double turn1 = .68 + .32 * Math.sin(phase * .57 + b * 6);
            int aa = (int) (alpha * Math.sqrt(l0) * turn0), ab = (int) (alpha * Math.sqrt(l1) * turn1);
            band(out, matrix, camera, v0, v1, wave.up.scale(width * (.24 + .76 * l0)),
                    wave.up.scale(width * (.24 + .76 * l1)), aa, ab,wave.cold,elite);
        }
    }

    private static Vec3 crestPoint(Wave wave, double depth, double reach, double height, double phase, double u) {
        double sweep = Math.min(depth * .27, .44 + reach * .39);
        double curl = .12 * u * u + .041 * Math.sin(phase * .73 + 8 * u);
        return wave.at(depth - sweep * u * u, reach * u, height + curl);
    }

    private static void stroke(VertexConsumer out, Matrix4f matrix, Vec3 camera, Vec3 a, Vec3 b,
                               double wa, double wb, int aa, int ab,boolean cold,boolean elite) {
        Vec3 width = b.subtract(a).cross(a.add(b).scale(.5).subtract(camera)).normalize();
        if (width.lengthSqr() > .001) band(out, matrix, camera, a, b, width.scale(wa), width.scale(wb), aa, ab,cold,elite);
    }

    private static void band(VertexConsumer out, Matrix4f matrix, Vec3 camera, Vec3 a, Vec3 b,
                             Vec3 edgeA, Vec3 edgeB, int aa, int ab,boolean cold,boolean elite) {
        Vec3 va = a.subtract(camera), vb = b.subtract(camera);
        aa = (int) (aa * Mth.clamp((va.length() - .32) / 1.22, 0, 1));
        ab = (int) (ab * Mth.clamp((vb.length() - .32) / 1.22, 0, 1));
        if (aa <= 1 && ab <= 1) return;
        feather(out, matrix, va, vb, edgeA, edgeB, aa * 4 / 5, ab * 4 / 5, elite ? SURGE_SHADE : cold ? FROST_SHADE : GRAY);
        feather(out, matrix, va, vb, edgeA.scale(.53), edgeB.scale(.53), aa, ab, cold ? FROST_WHITE : elite ? SURGE_MIST : PALE);
    }

    private static void feather(VertexConsumer out, Matrix4f matrix, Vec3 a, Vec3 b, Vec3 da, Vec3 db,
                                int aa, int ab, int color) {
        vertex(out, matrix, a.subtract(da), 0, color);
        vertex(out, matrix, b.subtract(db), 0, color);
        vertex(out, matrix, b, ab, color);
        vertex(out, matrix, a, aa, color);
        vertex(out, matrix, a, aa, color);
        vertex(out, matrix, b, ab, color);
        vertex(out, matrix, b.add(db), 0, color);
        vertex(out, matrix, a.add(da), 0, color);
    }

    private static void vertex(VertexConsumer out, Matrix4f matrix, Vec3 p, int alpha, int color) {
        out.vertex(matrix, (float) p.x, (float) p.y, (float) p.z)
                .color(color >> 16 & 255, color >> 8 & 255, color & 255, alpha).endVertex();
    }

    static float poseAge(AbstractClientPlayer p, float pt) {
        if (level == null || p.level() != level) return -1;
        for (var iter = WAVES.descendingIterator(); iter.hasNext();) {
            var wave = iter.next();
            if (wave.owner == p.getId()) return level.getGameTime() - wave.birth + pt;
        }
        return -1;
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void setup(FMLClientSetupEvent event) {
            PlayerAnimationFactory.ANIMATION_DATA_FACTORY.registerFactory(XGeneration.id("storm_wind_shove_pose"),
                    43, Palm::new);
        }
    }

    private record Palm(AbstractClientPlayer player) implements IAnimation {
        @Override public boolean isActive() {
            float age = poseAge(player, 0);
            return player.isAlive() && !player.isSpectator() && !player.isSleeping() && age >= 0 && age < POSE_END;
        }

        @Override public void setupAnim(float delta) {}
        @Override public FirstPersonMode getFirstPersonMode(float delta) { return FirstPersonMode.VANILLA; }

        @Override public Vec3f get3DTransform(String part, TransformType type, float delta, Vec3f base) {
            boolean right = player.getMainArm() == HumanoidArm.RIGHT;
            if (type != TransformType.ROTATION || FirstPersonMode.isFirstPersonPass()
                    || !(right ? "rightArm" : "leftArm").equals(part) || player.isUsingItem()) return base;
            float age = poseAge(player, delta);
            if (age < 0 || age >= POSE_END) return base;
            float side = right ? 1 : -1;
            if (age < 1.65f) return blend(base, smooth(age / 1.65f), -.32f, .12f * side, .58f * side);
            if (age < 3.6f) {
                float push = smooth((age - 1.65f) / 1.95f);
                return new Vec3f(Mth.lerp(push, -.32f, -1.48f), Mth.lerp(push, .12f, .048f) * side,
                        Mth.lerp(push, .58f, .17f) * side);
            }
            return blend(base, 1 - smooth((age - 3.6f) / (POSE_END - 3.6f)),
                    -1.48f, .048f * side, .17f * side);
        }
    }

    private static Vec3f blend(Vec3f base, float w, float x, float y, float z) {
        return new Vec3f(Mth.lerp(w, base.getX(), x), Mth.lerp(w, base.getY(), y), Mth.lerp(w, base.getZ(), z));
    }

    private static float smooth(float t) {
        t = Mth.clamp(t, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static final class PressureMaterial extends RenderType {
        private PressureMaterial() {
            super("storm_wind_shove_base", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    256, false, false, () -> {}, () -> {});
        }

        static RenderType createType() {
            return create("xgeneration_storm_wind_shove", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
                    1024, false, true, CompositeState.builder()
                            .setShaderState(new ShaderStateShard(GameRenderer::getPositionColorShader))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setDepthTestState(LEQUAL_DEPTH_TEST).setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }
    }
}
