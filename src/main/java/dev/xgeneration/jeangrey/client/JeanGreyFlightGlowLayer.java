package dev.xgeneration.jeangrey.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.kosmx.playerAnim.api.firstPerson.FirstPersonMode;
import dev.kosmx.playerAnim.impl.Helper;
import dev.kosmx.playerAnim.impl.IAnimatedPlayer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.PlayerHalo;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.jeangrey.JeanGreyTelekinesisMath;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

/**
 * 琴·葛蕾念力飞行自身青色发光描边渲染层（兼容第三人称、多人他视角与 Oculus/Iris 光影）。
 *
 * <p>复用 {@link PlayerHalo#articulatedShell} 与 {@link ShaderCompat#lightBuffer}，
 * 沿玩家真实肢体轮廓与 {@code playerAnimator} 弯曲关节绘制四层柔光青色描边，
 * 并通过五次平滑步进曲线与外扩收敛过渡实现起飞渐显、悬停微息、加速提亮与落地柔和淡出，
 * 彻底避免开关式瞬间亮起/熄灭的僵硬感。
 */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class JeanGreyFlightGlowLayer extends RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>> {
    /** 起飞时描边从 0 平滑淡入至满强度所需的刻数（约 0.8 秒）。 */
    private static final float FADE_IN_STEP = 1.0F / 16.0F;
    /** 落地或结束飞行时描边从满强度柔和淡出至 0 所需的刻数（约 0.9 秒）。 */
    private static final float FADE_OUT_STEP = 1.0F / 18.0F;
    /** 键为玩家 UUID，值为当前平滑过渡中的描边强度与速度感知状态。 */
    private static final Map<UUID, GlowState> STATES = new ConcurrentHashMap<>();

    private JeanGreyFlightGlowLayer(PlayerRenderer renderer) {
        super(renderer);
    }

    /**
     * 在玩家模型层初始化阶段，为宽臂与细臂全部玩家渲染器挂载琴·葛蕾飞行描边层。
     */
    @SubscribeEvent
    public static void onAddLayers(EntityRenderersEvent.AddLayers event) {
        for (String skin : event.getSkins()) {
            if (event.getSkin(skin) instanceof PlayerRenderer renderer) {
                renderer.addLayer(new JeanGreyFlightGlowLayer(renderer));
            }
        }
    }

    private static final class GlowState {
        float prevProgress;
        float currProgress;
        float prevSpeedBoost;
        float currSpeedBoost;
    }

    /**
     * 客户端每刻推进所有琴·葛蕾玩家的飞行描边平滑淡入/淡出进度与轻柔青色灵能微粒。
     */
    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Ticker {
        private Ticker() {}

        @SubscribeEvent
        public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
            if (event.phase != TickEvent.Phase.END || !(event.player instanceof AbstractClientPlayer player)) {
                return;
            }
            UUID id = player.getUUID();
            if (!player.isAlive() || player.isRemoved() || player.isSpectator()) {
                STATES.remove(id);
                return;
            }
            boolean flying = JeanGreyClient.isFlying(player);
            GlowState state = STATES.get(id);
            if (state == null && !flying) {
                return;
            }
            if (state == null) {
                state = new GlowState();
                STATES.put(id, state);
            }
            state.prevProgress = state.currProgress;
            state.prevSpeedBoost = state.currSpeedBoost;
            state.currProgress = Mth.clamp(
                    state.currProgress + (flying ? FADE_IN_STEP : -FADE_OUT_STEP),
                    0.0F,
                    1.0F);

            double speed = Math.sqrt(
                    (player.getX() - player.xOld) * (player.getX() - player.xOld)
                            + (player.getY() - player.yOld) * (player.getY() - player.yOld)
                            + (player.getZ() - player.zOld) * (player.getZ() - player.zOld));
            float targetBoost = flying && speed < 4.0
                    ? Mth.clamp((float) ((speed - 0.08) / 0.45), 0.0F, 1.0F)
                    : 0.0F;
            state.currSpeedBoost = Mth.lerp(0.20F, state.currSpeedBoost, targetBoost);

            if (state.prevProgress <= 0.0F && state.currProgress <= 0.0F) {
                STATES.remove(id);
                return;
            }

            // 飞行或过渡期间在脚周散发极轻柔的青色念力微粒（随平滑进度渐变，不遮挡第一人称视野）。
            if (state.currProgress > 0.15F && player.tickCount % 3 == 0 && !player.isInvisible()) {
                float fade = JeanGreyTelekinesisMath.flightGlowTransition(state.currProgress);
                var rand = player.level().random;
                if (rand.nextFloat() <= 0.45F + 0.55F * fade) {
                    double angle = rand.nextDouble() * Math.PI * 2.0;
                    double radius = 0.28 + rand.nextDouble() * 0.22;
                    double px = player.getX() + Math.cos(angle) * radius;
                    double py = player.getY() + 0.12 + rand.nextDouble() * 0.65;
                    double pz = player.getZ() + Math.sin(angle) * radius;
                    float size = 0.45F + 0.30F * fade;
                    player.level().addParticle(
                            new DustParticleOptions(new Vector3f(0.10F, 0.92F, 1.0F), size),
                            px, py, pz,
                            0.0, 0.015, 0.0);
                }
            }
        }

        @SubscribeEvent
        public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
            STATES.clear();
        }
    }

    @Override
    public void render(
            PoseStack pose,
            MultiBufferSource buffers,
            int light,
            AbstractClientPlayer player,
            float swing,
            float amount,
            float partialTick,
            float age,
            float yaw,
            float pitch) {
        if (ShaderCompat.shadowPass() || player.isInvisible() || FirstPersonMode.isFirstPersonPass()) {
            return;
        }
        GlowState state = STATES.get(player.getUUID());
        if (state == null) {
            return;
        }
        float pt = Mth.clamp(partialTick, 0.0F, 1.0F);
        float rawProgress = Mth.clamp(Mth.lerp(pt, state.prevProgress, state.currProgress), 0.0F, 1.0F);
        if (rawProgress <= 0.002F) {
            return;
        }

        float alphaCurve = JeanGreyTelekinesisMath.flightGlowTransition(rawProgress);
        if (alphaCurve <= 0.002F) {
            return;
        }
        float padScale = JeanGreyTelekinesisMath.flightGlowPadScale(rawProgress);
        float speedBoost = Mth.lerp(pt, state.prevSpeedBoost, state.currSpeedBoost);
        float breath = 0.90F + 0.10F * Mth.sin(age * 0.22F);
        float intensity = alphaCurve * breath * (1.0F + 0.16F * speedBoost);

        int outerAlpha = Mth.clamp((int) (18.0F * intensity), 0, 255);
        int midAlpha = Mth.clamp((int) (48.0F * intensity), 0, 255);
        int innerAlpha = Mth.clamp((int) (104.0F * intensity), 0, 255);
        int edgeAlpha = Mth.clamp((int) (186.0F * intensity), 0, 255);
        if (edgeAlpha <= 1) {
            return;
        }

        // 与琴·葛蕾方块/生物念力描边保持统一的青色系光晕（#00E8FF 主色 + 冰青高光内缘）。
        final int outerColor = 0x00A8FF;
        final int midColor = 0x00E8FF;
        final int innerColor = 0x6EF7FF;
        final int edgeColor = 0xDCFFFF;

        var model = getParentModel();
        var out = ShaderCompat.lightBuffer(buffers);
        ModelPart[] parts = {
                model.head, model.body, model.leftArm, model.rightArm, model.leftLeg, model.rightLeg
        };
        for (ModelPart part : parts) {
            if (!part.visible) {
                continue;
            }
            String bone = part == model.rightArm ? "rightArm"
                    : part == model.leftArm ? "leftArm"
                    : part == model.rightLeg ? "rightLeg"
                    : part == model.leftLeg ? "leftLeg"
                    : null;
            var bend = bone != null && Helper.isBendEnabled() && player instanceof IAnimatedPlayer animated
                    ? animated.playerAnimator_getAnimation().getBend(bone)
                    : null;
            float axis = bend == null ? 0.0F : bend.getLeft();
            float fold = bend == null ? 0.0F : bend.getRight();
            // 双腿使用更浅的后退深度，防止落地淡出期间脚踝边缘光穿透地面。
            float depth = (part == model.leftLeg || part == model.rightLeg) ? 0.17F : 0.62F;
            part.visit(pose, (stack, path, index, cube) -> {
                var matrix = stack.pose();
                if (outerAlpha > 0) {
                    PlayerHalo.articulatedShell(out, matrix, cube, 0.088F * padScale, outerAlpha, outerColor, 1.0F, axis, fold, depth);
                }
                if (midAlpha > 0) {
                    PlayerHalo.articulatedShell(out, matrix, cube, 0.058F * padScale, midAlpha, midColor, 1.0F, axis, fold, depth);
                }
                if (innerAlpha > 0) {
                    PlayerHalo.articulatedShell(out, matrix, cube, 0.036F * padScale, innerAlpha, innerColor, 1.0F, axis, fold, depth);
                }
                PlayerHalo.articulatedShell(out, matrix, cube, 0.021F * padScale, edgeAlpha, edgeColor, 1.0F, axis, fold, depth);
            });
        }
    }
}
