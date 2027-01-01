package dev.xgeneration.deadpool.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.deadpool.DeadpoolLimbDamage;
import dev.xgeneration.deadpool.DeadpoolSuits;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import org.joml.Vector3f;

/**
 * 死侍六肢体真体素破坏、流血粒子与缓慢再生视觉状态管理。
 *
 * <p>受伤部位通过 {@link DeadpoolVoxelBody} 以真实 3D 体素网格挖空血肉、暴露白骨并流淌鲜血；
 * 完好部位保持原版整块骨骼零开销渲染。恢复过程中（被动缓慢自愈 / 一技能定向快修），
 * 创口边缘会持续生长粉红再生肉芽逐体素填回并伴随再生微粒。
 */
public final class DeadpoolDamageRenderer {
    private static final int LIMBS = Deadpool.Limb.values().length;
    private static final Map<Integer, LimbState> STATES = new HashMap<>();

    private static final BlockParticleOption BLOOD_DRIP_BLOCK =
        new BlockParticleOption(ParticleTypes.FALLING_DUST, Blocks.RED_CONCRETE.defaultBlockState());
    private static final BlockParticleOption FLESH_CHUNK_BLOCK =
        new BlockParticleOption(ParticleTypes.BLOCK, Blocks.NETHER_WART_BLOCK.defaultBlockState());
    private static final DustParticleOptions BLOOD_DROP =
        new DustParticleOptions(new Vector3f(0.72F, 0.025F, 0.035F), 0.78F);
    private static final DustParticleOptions BLOOD_SPLASH =
        new DustParticleOptions(new Vector3f(0.84F, 0.03F, 0.04F), 1.05F);
    private static final DustParticleOptions REGEN_MIST =
        new DustParticleOptions(new Vector3f(0.95F, 0.36F, 0.44F), 0.68F);

    private static final boolean[] SAVED_PLAYER_SKIP = new boolean[LIMBS];
    private static final boolean[] SAVED_SECOND_SKIP = new boolean[LIMBS];
    private static final boolean[] HIDDEN_PLAYER_LIMB = new boolean[LIMBS];
    private static boolean playerHiddenAny;

    private static boolean handHidden;
    private static boolean savedHandSkip;
    private static boolean savedSleeveSkip;

    private static RenderType dollSolidType;

    private DeadpoolDamageRenderer() {}

    private static final class LimbState {
        final float[] visual = new float[LIMBS];
        final float[] prevVisual = new float[LIMBS];
        final float[] target = new float[LIMBS];
        final int[] ticksSinceHurt = new int[LIMBS];
        int fastHealLimb = -1;
        int downedState = Deadpool.DOWNED_NONE;
        int idleTicks;
    }

    /** 接收服务端同步的某实体六肢体血量、快修目标与趴地复苏状态；检测到新受伤时立即喷溅血珠与碎肉块。 */
    public static void accept(int entityId, float[] hp, int activeFastHealLimb, int downedState) {
        LimbState state = STATES.computeIfAbsent(entityId, id -> new LimbState());
        state.idleTicks = 0;
        var level = Minecraft.getInstance().level;
        Player targetPlayer = level != null && level.getEntity(entityId) instanceof Player p ? p : null;
        boolean canSever = Deadpool.canLoseLimbs(targetPlayer);
        Deadpool.Limb[] limbs = Deadpool.Limb.values();
        for (int i = 0; i < limbs.length && i < hp.length; i++) {
            float prevTarget = state.target[i];
            float nextTarget = 1.0F - Mth.clamp(hp[i], 0.0F, limbs[i].max()) / limbs[i].max();
            if (!canSever && DeadpoolLimbDamage.isExtremity(limbs[i])) {
                // Keep the complete skeleton even at zero limb HP, including after a gene switch.
                float limit = DeadpoolLimbDamage.SEVERED - .001F;
                nextTarget = Math.min(nextTarget, limit);
                state.visual[i] = Math.min(state.visual[i], limit);
                state.prevVisual[i] = Math.min(state.prevVisual[i], limit);
            }
            state.target[i] = nextTarget;
            if (nextTarget > prevTarget + 0.005F) {
                state.ticksSinceHurt[i] = 0;
            }
            if (targetPlayer != null && nextTarget > prevTarget + 0.045F && Deadpool.usesLimbDamage(targetPlayer)) {
                boolean justSevered = canSever && DeadpoolLimbDamage.isExtremity(limbs[i])
                    && prevTarget < DeadpoolLimbDamage.SEVERED && nextTarget >= DeadpoolLimbDamage.SEVERED;
                spawnImpactSplatter(targetPlayer, limbs[i], nextTarget - prevTarget, justSevered);
            }
        }
        int prevDowned = state.downedState;
        state.fastHealLimb = activeFastHealLimb >= 0 && activeFastHealLimb < limbs.length ? activeFastHealLimb : -1;
        state.downedState = (downedState == Deadpool.DOWNED_HEALING || downedState == Deadpool.DOWNED_RECHARGING)
            ? downedState : Deadpool.DOWNED_NONE;
        if (canSever && targetPlayer != null && prevDowned == Deadpool.DOWNED_NONE && state.downedState != Deadpool.DOWNED_NONE) {
            // 倒地瞬间喷出大量血肉块与血粒。
            DeadpoolGoreEffects.spawnFleshGibs(targetPlayer.getX(), targetPlayer.getY() + 0.45D, targetPlayer.getZ(), 12, 1.25F);
        }
    }

    public static void accept(int entityId, float[] hp, int activeFastHealLimb) {
        accept(entityId, hp, activeFastHealLimb, Deadpool.DOWNED_NONE);
    }

    /** 每客户端刻推进视觉损伤平滑插值，并在世界空间生成真实重力滴血与缓慢再生微粒。 */
    public static void tick(float dtSec) {
        if (STATES.isEmpty()) return;
        var level = Minecraft.getInstance().level;
        int localId = Minecraft.getInstance().player == null ? -1 : Minecraft.getInstance().player.getId();
        Deadpool.Limb[] limbs = Deadpool.Limb.values();
        Iterator<Map.Entry<Integer, LimbState>> it = STATES.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, LimbState> entry = it.next();
            LimbState state = entry.getValue();
            int id = entry.getKey();
            Player player = level != null && level.getEntity(id) instanceof Player p ? p : null;
            boolean powered = player != null && player.isAlive() && !player.isInvisible() && Deadpool.usesLimbDamage(player);
            boolean feralFast = powered && dev.xgeneration.feral.FeralImplants.hasPower(player)
                && net.threetag.palladium.power.ability.AbilityUtil.isEnabled(
                    player, dev.xgeneration.feral.FeralImplants.POWER, "heal");

            for (int i = 0; i < LIMBS; i++) {
                state.prevVisual[i] = state.visual[i];
                if (state.ticksSinceHurt[i] < 200) state.ticksSinceHurt[i]++;
                boolean fast = state.fastHealLimb == i || state.downedState == Deadpool.DOWNED_HEALING || feralFast;
                state.visual[i] = DeadpoolLimbDamage.stepVisual(state.visual[i], state.target[i], dtSec, fast);
                if (powered) {
                    boolean healing = isLimbHealing(state, i);
                    tickLimbParticles(player, limbs[i], state.visual[i], healing, fast);
                }
            }
            if (powered && state.downedState != Deadpool.DOWNED_NONE) {
                tickDownedParticles(player, state.downedState);
            }
            if (level != null && id != localId && player == null) {
                if (++state.idleTicks > 400) it.remove();
            } else {
                state.idleTicks = 0;
            }
        }
    }

    /** 登出、重生或切换世界时清空视觉状态，避免残留。 */
    public static void reset() {
        STATES.clear();
        DeadpoolGoreEffects.clear();
        playerHiddenAny = false;
        handHidden = false;
    }

    public static float qaVisual(int entityId, int index) {
        LimbState state = STATES.get(entityId);
        return state == null ? 0.0F : state.visual[index];
    }

    public static float visualDamage(LivingEntity entity, Deadpool.Limb limb) {
        if (entity == null) return 0.0F;
        LimbState state = STATES.get(entity.getId());
        return state == null ? 0.0F : state.visual[limb.ordinal()];
    }

    public static float smoothVisualDamage(LivingEntity entity, Deadpool.Limb limb, float partialTick) {
        if (entity == null) return 0.0F;
        LimbState state = STATES.get(entity.getId());
        if (state == null) return 0.0F;
        int i = limb.ordinal();
        return Mth.lerp(partialTick, state.prevVisual[i], state.visual[i]);
    }

    public static float targetDamage(LivingEntity entity, Deadpool.Limb limb) {
        if (entity == null) return 0.0F;
        LimbState state = STATES.get(entity.getId());
        return state == null ? 0.0F : state.target[limb.ordinal()];
    }

    private static boolean isLimbHealing(LimbState state, int i) {
        if (state.downedState == Deadpool.DOWNED_HEALING) return true;
        if (state.fastHealLimb == i) return true;
        if (state.target[i] < state.visual[i] - 0.002F) return true;
        // 死侍具有常驻被动自愈：受伤约 0.9 秒后肉芽即持续在创缘缓慢生长，不再随离散回血闪烁消失。
        return state.visual[i] >= DeadpoolLimbDamage.TORN * 0.85F && state.ticksSinceHurt[i] >= 18;
    }

    public static boolean isHealing(LivingEntity entity, Deadpool.Limb limb) {
        if (entity == null) return false;
        LimbState state = STATES.get(entity.getId());
        return state != null && isLimbHealing(state, limb.ordinal());
    }

    public static boolean isFastHealing(LivingEntity entity, Deadpool.Limb limb) {
        if (entity == null) return false;
        LimbState state = STATES.get(entity.getId());
        return state != null && state.fastHealLimb == limb.ordinal();
    }

    public static boolean isLimbVoxelDamaged(LivingEntity entity, Deadpool.Limb limb) {
        return DeadpoolVoxelBody.isVoxelDamaged(visualDamage(entity, limb));
    }

    public static boolean isDowned(LivingEntity entity) {
        LimbState state = STATES.get(entity.getId());
        return state != null && state.downedState != Deadpool.DOWNED_NONE;
    }

    public static boolean isArmSevered(LivingEntity entity, boolean right) {
        if (!(entity instanceof Player player) || !Deadpool.canLoseLimbs(player)) return false;
        LimbState state = STATES.get(entity.getId());
        if (state == null) return false;
        Deadpool.Limb limb = DeadpoolLimbDamage.armLimb(right);
        return DeadpoolLimbDamage.isSevered(limb, state.target[limb.ordinal()]);
    }

    public static float limbScale(LivingEntity entity, Deadpool.Limb limb) {
        return DeadpoolLimbDamage.stumpFactor(limb, visualDamage(entity, limb));
    }

    public static boolean qaScalesApplied() {
        return playerHiddenAny;
    }

    /** 第三人称渲染前跳过已受损肢体的原版实心方块，改由真体素挖空模型绘制。 */
    public static void beginPlayer(AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model) {
        playerHiddenAny = false;
        if (!Deadpool.usesLimbDamage(player)) return;
        LimbState state = STATES.get(player.getId());
        if (state == null) return;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            int i = limb.ordinal();
            boolean damaged = DeadpoolVoxelBody.isVoxelDamaged(state.visual[i]);
            HIDDEN_PLAYER_LIMB[i] = damaged;
            if (!damaged) continue;
            ModelPart part = partFor(model, limb);
            SAVED_PLAYER_SKIP[i] = part.skipDraw;
            part.skipDraw = true;
            ModelPart second = secondLayerFor(model, limb);
            if (second != null) {
                SAVED_SECOND_SKIP[i] = second.skipDraw;
                second.skipDraw = true;
            }
            playerHiddenAny = true;
        }
    }

    /** 第三人称渲染结束后还原共享 PlayerModel 的 skipDraw，避免污染其他玩家。 */
    public static void endPlayer(PlayerModel<AbstractClientPlayer> model) {
        if (!playerHiddenAny) return;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            int i = limb.ordinal();
            if (!HIDDEN_PLAYER_LIMB[i]) continue;
            partFor(model, limb).skipDraw = SAVED_PLAYER_SKIP[i];
            ModelPart second = secondLayerFor(model, limb);
            if (second != null) second.skipDraw = SAVED_SECOND_SKIP[i];
            HIDDEN_PLAYER_LIMB[i] = false;
        }
        playerHiddenAny = false;
    }

    /** 第三人称绘制全部受损肢体的真体素缺损模型（自动兼容原皮与死侍 MCU 战衣）。 */
    public static void renderPlayerOverlay(AbstractClientPlayer player, PlayerModel<AbstractClientPlayer> model,
                                           PoseStack pose, MultiBufferSource buffers, int light, float partialTick) {
        if (!Deadpool.usesLimbDamage(player) || player.isInvisible()) return;
        LimbState state = STATES.get(player.getId());
        if (state == null) return;
        boolean slim = "slim".equals(player.getModelName());
        boolean wearingBoots = player.getItemBySlot(EquipmentSlot.FEET).getItem() instanceof DeadpoolSuits.Piece;
        int overlay = LivingEntityRenderer.getOverlayCoords(player, 0.0F);
        float timeSec = (player.tickCount + partialTick) * 0.05F;
        ResourceLocation skin = player.getSkinTextureLocation();

        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            int i = limb.ordinal();
            float damage = Mth.lerp(partialTick, state.prevVisual[i], state.visual[i]);
            if (!DeadpoolVoxelBody.isVoxelDamaged(damage)) continue;
            EquipmentSlot suitSlot = suitSlotFor(limb);
            ItemStack equipped = player.getItemBySlot(suitSlot);
            boolean useSuit = equipped.getItem() instanceof DeadpoolSuits.Piece;
            ResourceLocation wolverineSuitTex = null;
            if (!useSuit && equipped.getItem() instanceof dev.xgeneration.feral.WolverineSuits.Piece piece) {
                wolverineSuitTex = ResourceLocation.tryParse(piece.getArmorTexture(equipped, player, suitSlot, null));
            }
            ResourceLocation tex = useSuit
                ? DeadpoolSuitClient.texture(((DeadpoolSuits.Piece) equipped.getItem()).style, player, suitSlot)
                : skin;
            boolean healing = isLimbHealing(state, i);
            boolean fastHealing = state.fastHealLimb == i;
            boolean limbBoots = wearingBoots && (limb == Deadpool.Limb.LEFT_LEG || limb == Deadpool.Limb.RIGHT_LEG);
            DeadpoolVoxelBody.renderWorldLimb(pose, buffers, player, partFor(model, limb), limb, slim, tex, useSuit,
                wolverineSuitTex, limbBoots, damage, healing, fastHealing, timeSec, light, overlay);
        }
    }

    /** 第一人称开始渲染前隐藏已受损手臂的原版实心方块。 */
    public static void beginHand(AbstractClientPlayer player, ModelPart hand, ModelPart sleeve, boolean right) {
        handHidden = false;
        if (!Deadpool.usesLimbDamage(player)) return;
        Deadpool.Limb limb = DeadpoolLimbDamage.armLimb(right);
        if (!isLimbVoxelDamaged(player, limb)) return;
        savedHandSkip = hand.skipDraw;
        hand.skipDraw = true;
        if (sleeve != null) {
            savedSleeveSkip = sleeve.skipDraw;
            sleeve.skipDraw = true;
        }
        handHidden = true;
    }

    /** 第一人称还原 skipDraw 并绘制真体素缺损手臂（含露骨、流血与再生肉芽，自动兼容战衣袖筒）。 */
    public static void endHand(AbstractClientPlayer player, PoseStack pose, MultiBufferSource buffers, int light,
                               ModelPart hand, ModelPart sleeve, boolean right) {
        if (handHidden) {
            hand.skipDraw = savedHandSkip;
            if (sleeve != null) sleeve.skipDraw = savedSleeveSkip;
            handHidden = false;
        }
        if (!Deadpool.usesLimbDamage(player) || player.isInvisible()) return;
        LimbState state = STATES.get(player.getId());
        if (state == null) return;
        Deadpool.Limb limb = DeadpoolLimbDamage.armLimb(right);
        int i = limb.ordinal();
        float partialTick = Minecraft.getInstance().getFrameTime();
        float damage = Mth.lerp(partialTick, state.prevVisual[i], state.visual[i]);
        if (!DeadpoolVoxelBody.isVoxelDamaged(damage)) return;

        boolean slim = "slim".equals(player.getModelName());
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        boolean useSuit = chest.getItem() instanceof DeadpoolSuits.Piece;
        ResourceLocation wolverineSuitTex = null;
        if (!useSuit && chest.getItem() instanceof dev.xgeneration.feral.WolverineSuits.Piece piece) {
            wolverineSuitTex = ResourceLocation.tryParse(piece.getArmorTexture(chest, player, EquipmentSlot.CHEST, null));
        }
        ResourceLocation tex = useSuit
            ? DeadpoolSuitClient.texture(((DeadpoolSuits.Piece) chest.getItem()).style, player, EquipmentSlot.CHEST)
            : player.getSkinTextureLocation();
        boolean healing = state.fastHealLimb == i || state.target[i] < state.visual[i] - 0.002F;
        boolean fastHealing = state.fastHealLimb == i;
        float timeSec = (player.tickCount + partialTick) * 0.05F;
        DeadpoolVoxelBody.renderWorldLimb(pose, buffers, player, hand, limb, slim, tex, useSuit, wolverineSuitTex,
            false, damage, healing, fastHealing, timeSec, light, OverlayTexture.NO_OVERLAY);
    }

    /** 纸娃娃专用的无光照体素纯色（体素化原版骨白骷髅、血肉创壁与再生肉芽）渲染类型。 */
    public static RenderType dollSolidType() {
        if (dollSolidType == null) {
            dollSolidType = DollSolidRenderType.create("xgeneration_deadpool_doll_voxel", DeadpoolVoxelBody.WHITE_TEXTURE);
        }
        return dollSolidType;
    }

    private static final class DollSolidRenderType extends RenderType {
        private DollSolidRenderType() {
            super("xgeneration_deadpool_doll_voxel_base", DefaultVertexFormat.POSITION_TEX_COLOR,
                VertexFormat.Mode.QUADS, 256, false, true, () -> {}, () -> {});
        }

        static RenderType create(String name, ResourceLocation texture) {
            return RenderType.create(name,
                DefaultVertexFormat.POSITION_TEX_COLOR, VertexFormat.Mode.QUADS, 256, false, true,
                CompositeState.builder()
                    .setShaderState(new ShaderStateShard(GameRenderer::getPositionTexColorShader))
                    .setTextureState(new TextureStateShard(texture, false, false))
                    .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                    .setCullState(NO_CULL)
                    .setDepthTestState(LEQUAL_DEPTH_TEST)
                    .setWriteMaskState(COLOR_DEPTH_WRITE)
                    .createCompositeState(false));
        }
    }

    /** 盔甲渲染期间临时保存的部位可见性与断肢缩放状态，渲染结束立即恢复。 */
    public static final class ArmorState {
        final boolean[] hidden = new boolean[LIMBS];
        final boolean[] prevVisible = new boolean[LIMBS];
        boolean hatHidden;
        boolean prevHatVisible;
        final float[] prevScale = new float[LIMBS];
    }

    /**
     * 隐藏已进入体素战损的盔甲/战衣部位（涵盖金刚狼战衣、剑齿虎战衣及原版/MOD 装备），
     * 避免完整实心盔甲盖住底层的体素战损、血肉与骨骼；并对未隐藏的断肢残端做长度缩放。
     */
    public static ArmorState beginArmorPiece(LivingEntity entity, EquipmentSlot slot, HumanoidModel<?> model) {
        if (!(entity instanceof AbstractClientPlayer player) || !Deadpool.usesLimbDamage(player)) return null;
        // 死侍 MCU 战衣已由 DeadpoolSuitClient + DeadpoolVoxelBody 自行隐藏与挖空。
        if (model.getClass().getName().contains("DeadpoolSuitClient")) return null;
        LimbState state = STATES.get(player.getId());
        if (state == null) return null;
        ArmorState saved = null;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            if (!slotCoversLimb(slot, limb)) continue;
            float d = state.visual[limb.ordinal()];
            ModelPart part = armorPartFor(model, limb);
            if (part == null) continue;
            if (DeadpoolVoxelBody.isVoxelDamaged(d)) {
                if (saved == null) saved = new ArmorState();
                saved.hidden[limb.ordinal()] = true;
                saved.prevVisible[limb.ordinal()] = part.visible;
                part.visible = false;
                if (limb == Deadpool.Limb.HEAD && !saved.hatHidden) {
                    saved.hatHidden = true;
                    saved.prevHatVisible = model.hat.visible;
                    model.hat.visible = false;
                }
            } else if (DeadpoolLimbDamage.isExtremity(limb) && d >= DeadpoolLimbDamage.SEVERED) {
                if (saved == null) saved = new ArmorState();
                saved.prevScale[limb.ordinal()] = part.yScale;
                part.yScale *= DeadpoolLimbDamage.stumpFactor(limb, d);
            }
        }
        return saved;
    }

    public static void endArmorPiece(HumanoidModel<?> model, ArmorState saved) {
        if (saved == null || model == null) return;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            int i = limb.ordinal();
            ModelPart part = armorPartFor(model, limb);
            if (part == null) continue;
            if (saved.hidden[i]) part.visible = saved.prevVisible[i];
            if (saved.prevScale[i] != 0.0F) part.yScale = saved.prevScale[i];
        }
        if (saved.hatHidden) model.hat.visible = saved.prevHatVisible;
    }

    private static boolean slotCoversLimb(EquipmentSlot slot, Deadpool.Limb limb) {
        return switch (slot) {
            case HEAD -> limb == Deadpool.Limb.HEAD;
            case CHEST -> limb == Deadpool.Limb.TORSO || limb == Deadpool.Limb.LEFT_ARM || limb == Deadpool.Limb.RIGHT_ARM;
            case LEGS, FEET -> limb == Deadpool.Limb.LEFT_LEG || limb == Deadpool.Limb.RIGHT_LEG;
            default -> false;
        };
    }

    /** 供非死侍战衣的普通/原版盔甲在断肢时避免在缺失的四肢末端悬空显示靴子或残段。 */
    public static float[] armorScalesFor(LivingEntity entity, HumanoidModel<?> model) {
        if (!(entity instanceof AbstractClientPlayer player) || !Deadpool.usesLimbDamage(player)) return null;
        // 死侍 MCU 战衣已由 DeadpoolSuitClient + DeadpoolVoxelBody 做真体素挖空，不做缩放压扁。
        if (model.getClass().getName().contains("DeadpoolSuitClient")) return null;
        LimbState state = STATES.get(player.getId());
        if (state == null) return null;
        float[] saved = null;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            if (!DeadpoolLimbDamage.isExtremity(limb)) continue;
            float d = state.visual[limb.ordinal()];
            if (d < DeadpoolLimbDamage.SEVERED) continue;
            ModelPart part = armorPartFor(model, limb);
            if (part == null) continue;
            if (saved == null) saved = new float[LIMBS];
            saved[limb.ordinal()] = part.yScale;
            part.yScale *= DeadpoolLimbDamage.stumpFactor(limb, d);
        }
        return saved;
    }

    public static void restoreArmorScales(HumanoidModel<?> model, float[] saved) {
        if (saved == null || model == null) return;
        for (Deadpool.Limb limb : Deadpool.Limb.values()) {
            if (!DeadpoolLimbDamage.isExtremity(limb) || saved[limb.ordinal()] == 0.0F) continue;
            ModelPart part = armorPartFor(model, limb);
            if (part != null) part.yScale = saved[limb.ordinal()];
        }
    }

    private static void spawnImpactSplatter(Player player, Deadpool.Limb limb, float deltaDamage, boolean justSevered) {
        var level = player.level();
        double[] at = limbWorldPos(player, limb);
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int chunks = Mth.clamp((int) (10 + deltaDamage * 34.0F) + (justSevered ? 18 : 0), 10, 42);
        for (int i = 0; i < chunks; i++) {
            double ang = rng.nextDouble() * Math.PI * 2.0D;
            double spd = (0.10D + rng.nextDouble() * 0.24D) * (justSevered ? 1.45D : 1.0D);
            double vy = 0.08D + rng.nextDouble() * (justSevered ? 0.28D : 0.20D);
            level.addParticle(i % 3 == 0 ? BLOOD_SPLASH : FLESH_CHUNK_BLOCK,
                at[0] + (rng.nextDouble() - 0.5D) * 0.24D,
                at[1] + (rng.nextDouble() - 0.5D) * 0.24D,
                at[2] + (rng.nextDouble() - 0.5D) * 0.24D,
                Math.cos(ang) * spd, vy, Math.sin(ang) * spd);
        }
        // 喷出实体弹跳碎肉块；若本次导致断肢，飞出一截带白骨的 3D 断肢。
        if (!Deadpool.canLoseLimbs(player)) return;
        if (justSevered) {
            DeadpoolGoreEffects.spawnSeveredLimbChunk(at[0], at[1], at[2]);
        } else {
            DeadpoolGoreEffects.spawnFleshGibs(at[0], at[1], at[2], Mth.clamp((int) (3 + deltaDamage * 10.0F), 3, 9), 1.0F);
        }
    }

    private static void tickLimbParticles(Player player, Deadpool.Limb limb, float visual, boolean healing, boolean fast) {
        if (visual < 0.14F) return;
        var level = player.level();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        boolean severed = DeadpoolLimbDamage.isExtremity(limb) && visual >= DeadpoolLimbDamage.SEVERED;
        double[] at = limbWorldPos(player, limb);

        // 1. 断肢动脉脉动喷血粒子（随心跳节拍一阵一阵喷出抛物线血柱）。
        float pulse = Math.max(0.0F, Mth.sin(player.tickCount * 0.38F + limb.ordinal()));
        if (severed && pulse > 0.45F) {
            double yaw = Math.toRadians(player.yBodyRot);
            double side = (limb == Deadpool.Limb.RIGHT_ARM || limb == Deadpool.Limb.RIGHT_LEG) ? 1.0D : -1.0D;
            double dirX = -Math.cos(yaw) * side + (rng.nextDouble() - 0.5D) * 0.45D;
            double dirZ = -Math.sin(yaw) * side + (rng.nextDouble() - 0.5D) * 0.45D;
            for (int k = 0; k < 3; k++) {
                level.addParticle(k == 0 ? FLESH_CHUNK_BLOCK : BLOOD_SPLASH,
                    at[0], at[1], at[2],
                    dirX * (0.12D + rng.nextDouble() * 0.10D),
                    0.07D + rng.nextDouble() * 0.12D,
                    dirZ * (0.12D + rng.nextDouble() * 0.10D));
            }
        }

        // 2. 伤口持续往下大量滴落鲜血粒子。
        float dripChance = severed ? 0.85F : (0.24F + 0.52F * visual);
        if (rng.nextFloat() < dripChance) {
            int drops = visual > 0.55F ? 2 : 1;
            for (int d = 0; d < drops; d++) {
                level.addParticle(rng.nextFloat() < 0.65F ? BLOOD_DRIP_BLOCK : BLOOD_DROP,
                    at[0] + (rng.nextDouble() - 0.5D) * 0.22D,
                    at[1] + (rng.nextDouble() - 0.5D) * 0.18D,
                    at[2] + (rng.nextDouble() - 0.5D) * 0.22D,
                    (rng.nextDouble() - 0.5D) * 0.02D, -0.07D, (rng.nextDouble() - 0.5D) * 0.02D);
            }
        }

        // 3. 再生过程在创口周围飘出粉红再生血肉微粒。
        if (healing && rng.nextFloat() < (fast ? 0.65F : 0.16F)) {
            level.addParticle(REGEN_MIST,
                at[0] + (rng.nextDouble() - 0.5D) * 0.26D,
                at[1] + (rng.nextDouble() - 0.5D) * 0.24D,
                at[2] + (rng.nextDouble() - 0.5D) * 0.26D,
                0.0D, 0.025D, 0.0D);
        }
    }

    private static void tickDownedParticles(Player player, int downedState) {
        var level = player.level();
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (downedState == Deadpool.DOWNED_HEALING) {
            for (int k = 0; k < 2; k++) {
                level.addParticle(REGEN_MIST,
                    player.getX() + (rng.nextDouble() - 0.5D) * 0.95D,
                    player.getY() + 0.12D + rng.nextDouble() * 0.28D,
                    player.getZ() + (rng.nextDouble() - 0.5D) * 0.95D,
                    0.0D, 0.035D, 0.0D);
            }
        } else {
            for (int k = 0; k < 2; k++) {
                level.addParticle(k == 0 ? BLOOD_DRIP_BLOCK : BLOOD_DROP,
                    player.getX() + (rng.nextDouble() - 0.5D) * 0.90D,
                    player.getY() + 0.10D + rng.nextDouble() * 0.16D,
                    player.getZ() + (rng.nextDouble() - 0.5D) * 0.90D,
                    (rng.nextDouble() - 0.5D) * 0.03D, -0.02D, (rng.nextDouble() - 0.5D) * 0.03D);
            }
        }
    }

    private static double[] limbWorldPos(Player player, Deadpool.Limb limb) {
        double x = player.getX();
        double z = player.getZ();
        double yScale = player.isCrouching() ? 0.84D : 1.0D;
        double yaw = Math.toRadians(player.yBodyRot);
        double side = switch (limb) {
            case RIGHT_ARM -> 0.34D;
            case LEFT_ARM -> -0.34D;
            case RIGHT_LEG -> 0.14D;
            case LEFT_LEG -> -0.14D;
            default -> 0.0D;
        };
        double height = switch (limb) {
            case HEAD -> 1.56D;
            case TORSO -> 1.12D;
            case LEFT_ARM, RIGHT_ARM -> 1.04D;
            case LEFT_LEG, RIGHT_LEG -> 0.44D;
        };
        x += -Math.cos(yaw) * side;
        z += -Math.sin(yaw) * side;
        return new double[]{x, player.getY() + height * yScale, z};
    }

    private static EquipmentSlot suitSlotFor(Deadpool.Limb limb) {
        return switch (limb) {
            case HEAD -> EquipmentSlot.HEAD;
            case TORSO, LEFT_ARM, RIGHT_ARM -> EquipmentSlot.CHEST;
            case LEFT_LEG, RIGHT_LEG -> EquipmentSlot.LEGS;
        };
    }

    private static ModelPart partFor(PlayerModel<AbstractClientPlayer> model, Deadpool.Limb limb) {
        return switch (limb) {
            case HEAD -> model.head;
            case TORSO -> model.body;
            case LEFT_ARM -> model.leftArm;
            case RIGHT_ARM -> model.rightArm;
            case LEFT_LEG -> model.leftLeg;
            case RIGHT_LEG -> model.rightLeg;
        };
    }

    private static ModelPart secondLayerFor(PlayerModel<AbstractClientPlayer> model, Deadpool.Limb limb) {
        return switch (limb) {
            case HEAD -> model.hat;
            case TORSO -> model.jacket;
            case LEFT_ARM -> model.leftSleeve;
            case RIGHT_ARM -> model.rightSleeve;
            case LEFT_LEG -> model.leftPants;
            case RIGHT_LEG -> model.rightPants;
        };
    }

    private static ModelPart armorPartFor(HumanoidModel<?> model, Deadpool.Limb limb) {
        return switch (limb) {
            case LEFT_ARM -> model.leftArm;
            case RIGHT_ARM -> model.rightArm;
            case LEFT_LEG -> model.leftLeg;
            case RIGHT_LEG -> model.rightLeg;
            default -> null;
        };
    }
}
