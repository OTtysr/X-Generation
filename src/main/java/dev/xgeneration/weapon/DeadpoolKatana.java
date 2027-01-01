package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.weapon.client.DeadpoolKatanaClient;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;
import org.joml.Vector3f;

/**
 * 死侍武士刀：支持单持左键斩击与双持独立左右手攻击（双持时左键挥左手，右键挥右手），
 * 服务端权威扇形横扫命中判定、连段切换、断臂与趴地状态联动校验以及多人第三人称动作广播。
 */
public final class DeadpoolKatana {
    private static final DeferredRegister<Item> ITEMS =
        DeferredRegister.create(net.minecraft.core.registries.Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("deadpool_katana", KatanaItem::new);

    private static final String NEXT_LEFT_KEY = "xgeneration.deadpool_katana.next_left";
    private static final String NEXT_RIGHT_KEY = "xgeneration.deadpool_katana.next_right";
    private static final String NEXT_ANY_KEY = "xgeneration.deadpool_katana.next_any";
    private static final String LAST_HAND_KEY = "xgeneration.deadpool_katana.last_hand";
    private static final DustParticleOptions BLOOD_SLASH =
        new DustParticleOptions(new Vector3f(0.68F, 0.04F, 0.04F), 1.05F);

    private DeadpoolKatana() {}

    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        DeadpoolKatanaNet.register();
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    public static boolean isKatana(ItemStack stack) {
        return stack != null && !stack.isEmpty() && stack.is(ITEM.get());
    }

    public static boolean isDualWielding(Player player) {
        return player != null && isKatana(player.getMainHandItem()) && isKatana(player.getOffhandItem());
    }

    public static boolean isHoldingAny(Player player) {
        return player != null && (isKatana(player.getMainHandItem()) || isKatana(player.getOffhandItem()));
    }

    /** 将物理左右手映射为该玩家对应的主手/副手（兼容左撇子设置）。 */
    public static InteractionHand handForPhysicalSide(Player player, boolean physicalRight) {
        boolean mainIsRight = player == null || player.getMainArm() == HumanoidArm.RIGHT;
        return (physicalRight == mainIsRight) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
    }

    /** 服务端处理物理左手或右手的武士刀挥砍请求。 */
    public static void handleSlash(ServerPlayer player, boolean physicalRight, int rawCombo) {
        if (player == null || !player.isAlive() || player.isSpectator()) return;
        // 死侍联动：趴地复苏或对应手臂已断离时禁止该手挥刀。
        if (Deadpool.powered(player)) {
            if (Deadpool.isDowned(player)) return;
            Deadpool.Limb arm = physicalRight ? Deadpool.Limb.RIGHT_ARM : Deadpool.Limb.LEFT_ARM;
            if (Deadpool.blocksArmAction(true, arm, Deadpool.current(player, arm))) return;
        }

        InteractionHand hand = handForPhysicalSide(player, physicalRight);
        if (!isKatana(player.getItemInHand(hand))) return;

        long now = player.level().getGameTime();
        CompoundTag data = player.getPersistentData();
        String handKey = physicalRight ? NEXT_RIGHT_KEY : NEXT_LEFT_KEY;
        if (now < data.getLong(handKey) || now < data.getLong(NEXT_ANY_KEY)) return;

        boolean alternating = data.contains(LAST_HAND_KEY) && data.getBoolean(LAST_HAND_KEY) != physicalRight;
        data.putLong(handKey, now + DeadpoolKatanaFeel.HAND_COOLDOWN_TICKS);
        data.putLong(NEXT_ANY_KEY, now + DeadpoolKatanaFeel.CROSS_HAND_STAGGER_TICKS);
        data.putBoolean(LAST_HAND_KEY, physicalRight);

        int combo = DeadpoolKatanaFeel.clampCombo(rawCombo);
        boolean critical = player.fallDistance > 0.0F && !player.onGround() && !player.onClimbable() && !player.isInWater();
        float dmg = DeadpoolKatanaFeel.damage(combo, critical);

        Level level = player.level();
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 reachEnd = eye.add(look.scale(DeadpoolKatanaFeel.REACH));

        // 收集准星直指及挥砍扇形内的有效目标，按距离排序并做视线遮挡校验。
        AABB search = new AABB(eye, reachEnd).inflate(1.6);
        List<Candidate> candidates = new ArrayList<>();
        for (Entity e : level.getEntities(player, search,
            ent -> ent instanceof LivingEntity && ent != player && ent.isAlive()
                && ent.isPickable() && !ent.isSpectator())) {
            LivingEntity living = (LivingEntity) e;
            AABB box = living.getBoundingBox().inflate(0.28);
            Optional<Vec3> direct = box.clip(eye, reachEnd);
            Vec3 hitPos;
            double dist;
            if (direct.isPresent()) {
                hitPos = direct.get();
                dist = eye.distanceTo(hitPos);
            } else {
                Vec3 center = box.getCenter();
                Vec3 to = center.subtract(eye);
                dist = to.length();
                if (dist > DeadpoolKatanaFeel.REACH + 0.35 || dist < 1.0E-4) continue;
                double cos = to.normalize().dot(look);
                if (cos < DeadpoolKatanaFeel.CONE_COS) continue;
                hitPos = center;
            }
            if (!hasLineOfSight(level, player, eye, hitPos)) continue;
            candidates.add(new Candidate(living, hitPos, dist, direct.isPresent()));
        }
        candidates.sort(Comparator.comparing((Candidate c) -> !c.direct).thenComparingDouble(c -> c.dist));

        boolean hitAny = false;
        boolean killedAny = false;
        int hits = 0;
        Vec3 knockDir = new Vec3(look.x, 0.0, look.z);
        if (knockDir.lengthSqr() > 1.0E-6) knockDir = knockDir.normalize();

        for (Candidate c : candidates) {
            if (hits >= DeadpoolKatanaFeel.MAX_TARGETS) break;
            LivingEntity target = c.target;
            // 双持左右手交替斩击时清除无敌帧，保证左右连斩双段都能扎实吃满伤害。
            if (alternating) {
                target.invulnerableTime = 0;
            } else if (target.invulnerableTime > 2) {
                target.invulnerableTime = 2;
            }
            boolean hurt = target.hurt(player.damageSources().playerAttack(player), dmg);
            if (!hurt) continue;
            hits++;
            hitAny = true;
            player.setLastHurtMob(target);
            if (knockDir.lengthSqr() > 1.0E-6) {
                double kb = combo == 2 ? 0.48 : 0.32;
                target.push(knockDir.x * kb, combo == 2 ? 0.16 : 0.10, knockDir.z * kb);
            }
            if (target.isDeadOrDying() || !target.isAlive()) killedAny = true;

            if (level instanceof ServerLevel sl) {
                sl.sendParticles(ParticleTypes.CRIT, c.hitPos.x, c.hitPos.y, c.hitPos.z,
                    combo == 2 ? 10 : 6, 0.18, 0.18, 0.18, 0.22);
                sl.sendParticles(BLOOD_SLASH, c.hitPos.x, c.hitPos.y, c.hitPos.z,
                    8, 0.20, 0.20, 0.20, 0.05);
            }
        }

        // 刀风粒子与清爽金属破空/斩击音效。
        if (level instanceof ServerLevel sl) {
            Vec3 slashSpot = eye.add(look.scale(1.65)).add(0.0, -0.18, 0.0);
            sl.sendParticles(ParticleTypes.SWEEP_ATTACK, slashSpot.x, slashSpot.y, slashSpot.z,
                1, 0.0, 0.0, 0.0, 0.0);
        }
        float pitchOffset = (physicalRight ? 0.06F : -0.05F) + (combo == 2 ? -0.10F : combo * 0.05F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.62F, 1.28F + pitchOffset);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.TRIDENT_THROW, SoundSource.PLAYERS, 0.20F, 1.78F + pitchOffset);
        if (hitAny) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PLAYER_ATTACK_CRIT, SoundSource.PLAYERS, 0.70F, 1.18F + pitchOffset * 0.5F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS, 0.22F, 1.88F);
        }

        if (level instanceof ServerLevel sl) {
            for (ServerPlayer viewer : sl.players()) {
                if (viewer.distanceToSqr(player) <= 48.0 * 48.0) {
                    DeadpoolKatanaNet.sendBroadcast(viewer, player.getId(), physicalRight, combo, hitAny, killedAny);
                }
            }
        }
    }

    private static boolean hasLineOfSight(Level level, Player player, Vec3 start, Vec3 end) {
        BlockHitResult clip = level.clip(new ClipContext(
            start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return clip.getType() == HitResult.Type.MISS
            || clip.getLocation().distanceToSqr(start) >= start.distanceToSqr(end) - 0.16;
    }

    private record Candidate(LivingEntity target, Vec3 hitPos, double dist, boolean direct) {}

    public static final class KatanaItem extends Item {
        private KatanaItem() {
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(DeadpoolKatanaClient.extension()));
        }

        @Override
        public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
            return !player.isCreative();
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.deadpool_katana.desc"));
        }
    }

    /** 抑制原版近战/方块交互，确保双持时左键专注左手挥刀、右键专注右手挥刀且无双倍判定。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class KatanaEvents {
        private KatanaEvents() {}

        @SubscribeEvent
        public static void onAttackEntity(AttackEntityEvent event) {
            Player p = event.getEntity();
            if (isDualWielding(p) || isKatana(p.getMainHandItem())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
            Player p = event.getEntity();
            if (isDualWielding(p) || isKatana(p.getMainHandItem())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
            Player p = event.getEntity();
            if (isDualWielding(p) || (isKatana(p.getOffhandItem()) && p.getMainHandItem().isEmpty())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onRightClickEntity(PlayerInteractEvent.EntityInteract event) {
            Player p = event.getEntity();
            if (isDualWielding(p) || (isKatana(p.getOffhandItem()) && p.getMainHandItem().isEmpty())) {
                event.setCanceled(true);
            }
        }
    }
}
