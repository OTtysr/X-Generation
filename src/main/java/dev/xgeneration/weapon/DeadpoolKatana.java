package dev.xgeneration.weapon;

import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.Multimap;
import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.magneto.MagnetoTaCZ;
import dev.xgeneration.weapon.client.DeadpoolKatanaClient;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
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
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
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

    public static final RegistryObject<Item> TEMPLATE = ITEMS.register("katana_template", () -> new Item(new Item.Properties()) {
        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.katana_blade.desc").withStyle(net.minecraft.ChatFormatting.GRAY));
        }
    });
    public static final RegistryObject<Item> HILT = ITEMS.register("katana_hilt", PartItem::new);
    public static final RegistryObject<Item> BLADE = ITEMS.register("katana_blade", PartItem::new);

    private static final String NEXT_LEFT_KEY = "xgeneration.deadpool_katana.next_left";
    private static final String NEXT_RIGHT_KEY = "xgeneration.deadpool_katana.next_right";
    private static final String NEXT_ANY_KEY = "xgeneration.deadpool_katana.next_any";
    private static final String LAST_HAND_KEY = "xgeneration.deadpool_katana.last_hand";
    private static final String DEFLECT_UNTIL_KEY = "xgeneration.deadpool_katana.deflect_until";
    private static final String FATIGUE_KEY = "xgeneration.deadpool_katana.fatigue";
    private static final String LAST_SWING_TICK_KEY = "xgeneration.deadpool_katana.last_swing_tick";
    private static final DustParticleOptions BLOOD_SLASH =
        new DustParticleOptions(new Vector3f(0.68F, 0.04F, 0.04F), 1.05F);

    private DeadpoolKatana() {}

    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        KatanaForge.register(modBus);
        DeadpoolKatanaNet.register();
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(TEMPLATE.get());
        output.accept(HILT.get());
        output.accept(BLADE.get());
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

    /** 只有持有死侍能力的玩家才能使用武士刀连击与双持独立斩击；其他玩家按普通近战武器结算。 */
    public static boolean canUseCombo(Player player) {
        return Deadpool.powered(player);
    }

    /** 将物理左右手映射为该玩家对应的主手/副手（兼容左撇子设置）。 */
    public static InteractionHand handForPhysicalSide(Player player, boolean physicalRight) {
        boolean mainIsRight = player == null || player.getMainArm() == HumanoidArm.RIGHT;
        return (physicalRight == mainIsRight) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
    }

    /** 服务端处理物理左手或右手的武士刀挥砍请求。 */
    public static void handleSlash(ServerPlayer player, boolean physicalRight, int rawCombo) {
        if (player == null || !player.isAlive() || player.isSpectator() || !canUseCombo(player)) return;
        // 死侍联动：趴地复苏或对应手臂已断离时禁止该手挥刀。
        if (Deadpool.isDowned(player)) return;
        Deadpool.Limb arm = physicalRight ? Deadpool.Limb.RIGHT_ARM : Deadpool.Limb.LEFT_ARM;
        if (Deadpool.blocksArmAction(true, arm, Deadpool.current(player, arm))) return;

        InteractionHand hand = handForPhysicalSide(player, physicalRight);
        if (!isKatana(player.getItemInHand(hand))) return;

        // XG ModEngine 0.26.0: route Deadpool's katana strikes through the authoritative
        // GAS AbilityController + Flow v2 cutAt combo + server bone-OBB hit frames.
        if (Deadpool.powered(player)) {
            long now = player.level().getGameTime();
            if (isDualWielding(player)) {
                player.getPersistentData().putLong(DEFLECT_UNTIL_KEY, now + DeadpoolKatanaFeel.DEFLECT_WINDOW_TICKS);
            }
            dev.xgeneration.deadpool.engine.DeadpoolEngine.handleClientIntent(
                player,
                dev.xgeneration.deadpool.engine.DeadpoolKit.ABILITY_KATANA_COMBO,
                dev.xgengine.ability.AbilityController.Input.PRESS
            );
            return;
        }

        long now = player.level().getGameTime();
        CompoundTag data = player.getPersistentData();
        String handKey = physicalRight ? NEXT_RIGHT_KEY : NEXT_LEFT_KEY;
        if (now < data.getLong(handKey) || now < data.getLong(NEXT_ANY_KEY)) return;

        boolean alternating = data.contains(LAST_HAND_KEY) && data.getBoolean(LAST_HAND_KEY) != physicalRight;
        long lastSwingTick = data.getLong(LAST_SWING_TICK_KEY);
        long elapsedTicks = lastSwingTick > 0L ? Math.max(0L, now - lastSwingTick) : 1000L;
        int fatigue = DeadpoolKatanaFeel.nextFatigue(data.getInt(FATIGUE_KEY), elapsedTicks);
        data.putInt(FATIGUE_KEY, fatigue);
        data.putLong(LAST_SWING_TICK_KEY, now);
        // 服务端留 1 刻网络抖动容差，防止客户端合法连招被 1 刻延迟误吞。
        int weight = KatanaForge.weight(player.getItemInHand(hand));
        int handCd = Math.max(1, DeadpoolKatanaFeel.handCooldownTicks(fatigue, weight) - 1);
        int anyCd = Math.max(1, DeadpoolKatanaFeel.crossHandStaggerTicks(fatigue, weight) - 1);
        data.putLong(handKey, now + handCd);
        data.putLong(NEXT_ANY_KEY, now + anyCd);
        data.putBoolean(LAST_HAND_KEY, physicalRight);
        if (isDualWielding(player)) {
            data.putLong(DEFLECT_UNTIL_KEY, now + DeadpoolKatanaFeel.DEFLECT_WINDOW_TICKS);
        }

        int combo = DeadpoolKatanaFeel.clampCombo(rawCombo);
        boolean critical = player.fallDistance > 0.0F && !player.onGround() && !player.onClimbable() && !player.isInWater();
        float dmg = DeadpoolKatanaFeel.damage(combo, critical, KatanaForge.bonus(player.getItemInHand(hand)));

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

        ItemStack sword = player.getItemInHand(hand);
        float charge = KatanaVibration.charge(sword, player.level().getGameTime());
        LivingEntity firstHit = null;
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
            float strike = hitAny ? dmg : Math.min(15f, dmg + charge);
            boolean hurt = target.hurt(player.damageSources().playerAttack(player), strike);
            if (!hurt) continue;
            if (!hitAny) firstHit = target;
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
            KatanaVibration.hit(player, hand, sword, firstHit);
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

    /**
     * 尝试用死侍双持武士刀的挥砍动作格挡一颗枪械子弹。
     * 命中概率与正面扇区均由 {@link DeadpoolKatanaFeel#shouldDeflectBullet} 统一判定；
     * 格挡成功时播放金属弹开音效与火星粒子并返回 {@code true}。
     */
    public static boolean tryDeflectBullet(LivingEntity target, Vec3 shooterOrigin, Vec3 hitPos) {
        if (!(target instanceof ServerPlayer defender) || !defender.isAlive() || defender.isSpectator()) return false;
        // 1. Authoritative 0.26.0 GUARD OBB check (also sets deadpool_deflect_parried for cutAt riposte!).
        if (dev.xgeneration.deadpool.engine.DeadpoolEngine.tryDeflectWithGuardObb(defender, hitPos)) {
            Vec3 sparkAt = hitPos != null ? hitPos : defender.getEyePosition().add(defender.getViewVector(1.0F).scale(0.8));
            spawnDeflectFx(defender, sparkAt);
            return true;
        }
        long now = defender.level().getGameTime();
        boolean inWindow = now <= defender.getPersistentData().getLong(DEFLECT_UNTIL_KEY);
        Vec3 look = defender.getViewVector(1.0F);
        Vec3 toShooter = shooterOrigin != null ? shooterOrigin.subtract(defender.getEyePosition()) : look;
        boolean frontArc = DeadpoolKatanaFeel.canDeflectAngle(look.x, look.z, toShooter.x, toShooter.z);
        float roll = ThreadLocalRandom.current().nextFloat();
        if (!DeadpoolKatanaFeel.shouldDeflectBullet(
                canUseCombo(defender), isDualWielding(defender), Deadpool.isDowned(defender),
                inWindow, frontArc, roll)) {
            return false;
        }
        Vec3 sparkAt = hitPos != null ? hitPos : defender.getEyePosition().add(look.scale(0.8));
        spawnDeflectFx(defender, sparkAt);
        return true;
    }

    private static void spawnDeflectFx(ServerPlayer defender, Vec3 at) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (defender.level() instanceof ServerLevel sl) {
            sl.sendParticles(ParticleTypes.ELECTRIC_SPARK, at.x, at.y, at.z, 8, 0.16, 0.16, 0.16, 0.25);
            sl.sendParticles(ParticleTypes.CRIT, at.x, at.y, at.z, 6, 0.14, 0.14, 0.14, 0.28);
            sl.playSound(null, at.x, at.y, at.z, SoundEvents.SHIELD_BLOCK, SoundSource.PLAYERS,
                0.55F, 1.65F + rng.nextFloat() * 0.30F);
            sl.playSound(null, at.x, at.y, at.z, SoundEvents.ANVIL_PLACE, SoundSource.PLAYERS,
                0.20F, 1.85F + rng.nextFloat() * 0.30F);
        }
    }

    /** 判定伤害源是否来自枪械子弹（覆盖 TaCZ 与常见枪械模组的实体子弹及远程子弹伤害）。 */
    static boolean isBulletDamage(DamageSource source) {
        if (source == null || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || source.is(DamageTypeTags.IS_EXPLOSION) || source.is(DamageTypeTags.IS_FIRE)) {
            return false;
        }
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile proj) {
            String cls = proj.getClass().getName();
            if (MagnetoTaCZ.CLASS_NAME.equals(cls)) return true;
            String lowerCls = cls.toLowerCase(Locale.ROOT);
            if (lowerCls.contains("bullet") || lowerCls.contains("pellet") || lowerCls.contains("shell")) return true;
            var id = ForgeRegistries.ENTITY_TYPES.getKey(proj.getType());
            if (id != null) {
                String path = id.getPath().toLowerCase(Locale.ROOT);
                if (path.contains("bullet") || path.contains("pellet") || path.contains("ammo")) return true;
            }
        }
        if (source.is(DamageTypeTags.IS_PROJECTILE)) {
            String msg = source.getMsgId();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                return lower.contains("bullet") || lower.contains("tacz") || lower.contains("gun");
            }
        }
        return false;
    }

    private static boolean hasLineOfSight(Level level, Player player, Vec3 start, Vec3 end) {
        BlockHitResult clip = level.clip(new ClipContext(
            start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return clip.getType() == HitResult.Type.MISS
            || clip.getLocation().distanceToSqr(start) >= start.distanceToSqr(end) - 0.16;
    }

    private record Candidate(LivingEntity target, Vec3 hitPos, double dist, boolean direct) {}

    private static class PartItem extends Item {
        PartItem() {
            this(new Item.Properties().stacksTo(1));
        }

        PartItem(Item.Properties properties) {
            super(properties);
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(DeadpoolKatanaClient.extension()));
        }

        @Override
        public Optional<net.minecraft.world.inventory.tooltip.TooltipComponent> getTooltipImage(ItemStack stack) {
            Item material = KatanaForge.material(stack);
            return material == net.minecraft.world.item.Items.AIR ? Optional.empty() : Optional.of(new AlloyTooltip(material));
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            if (!isKatana(stack) && KatanaForge.material(stack) == net.minecraft.world.item.Items.AIR)
                tooltip.add(Component.translatable(getDescriptionId() + ".desc"));
        }
    }

    public record AlloyTooltip(Item material) implements net.minecraft.world.inventory.tooltip.TooltipComponent {}

    public static final class KatanaItem extends PartItem {
        private KatanaItem() {
            super(new Item.Properties().durability(DeadpoolKatanaFeel.durability(4)).rarity(Rarity.EPIC));
        }

        @Override
        public int getMaxDamage(ItemStack stack) {
            return DeadpoolKatanaFeel.durability(KatanaForge.weight(stack));
        }

        @Override
        public boolean hurtEnemy(ItemStack stack, LivingEntity target, LivingEntity attacker) {
            if (attacker instanceof ServerPlayer player) {
                KatanaVibration.hit(player, InteractionHand.MAIN_HAND, stack, target);
            }
            return true;
        }

        @Override
        public Multimap<Attribute, AttributeModifier> getAttributeModifiers(EquipmentSlot slot, ItemStack stack) {
            if (slot != EquipmentSlot.MAINHAND) return super.getAttributeModifiers(slot, stack);
            ImmutableMultimap.Builder<Attribute, AttributeModifier> builder = ImmutableMultimap.builder();
            builder.put(Attributes.ATTACK_DAMAGE, new AttributeModifier(
                BASE_ATTACK_DAMAGE_UUID, "Weapon modifier", 6.0D + KatanaForge.bonus(stack), AttributeModifier.Operation.ADDITION));
            builder.put(Attributes.ATTACK_SPEED, new AttributeModifier(
                BASE_ATTACK_SPEED_UUID, "Weapon modifier", DeadpoolKatanaFeel.attackSpeed(KatanaForge.weight(stack)) - 4.0D, AttributeModifier.Operation.ADDITION));
            return builder.build();
        }

        @Override
        public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
            return !player.isCreative();
        }

    }

    /** 仅对死侍抑制原版近战/方块交互，确保双持连击无双倍判定；普通玩家保留原版武器攻击与交互。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class KatanaEvents {
        private KatanaEvents() {}

        @SubscribeEvent(priority = EventPriority.HIGH)
        public static void onBulletAttack(LivingAttackEvent event) {
            if (event.getEntity().level().isClientSide || !(event.getEntity() instanceof ServerPlayer defender)) return;
            DamageSource source = event.getSource();
            if (!isBulletDamage(source)) return;
            Entity direct = source.getDirectEntity();
            Entity attacker = source.getEntity();
            Vec3 origin = direct != null ? direct.position()
                : (attacker != null ? attacker.getEyePosition() : source.getSourcePosition());
            Vec3 hitAt = direct != null ? direct.position()
                : defender.getEyePosition().add(defender.getViewVector(1.0F).scale(0.75));
            if (tryDeflectBullet(defender, origin, hitAt)) {
                event.setCanceled(true);
                if (direct instanceof Projectile proj && proj.isAlive()) {
                    proj.discard();
                }
            }
        }

        @SubscribeEvent
        public static void onAttackEntity(AttackEntityEvent event) {
            Player p = event.getEntity();
            if (!canUseCombo(p)) return;
            if (isDualWielding(p) || isKatana(p.getMainHandItem())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
            Player p = event.getEntity();
            if (!canUseCombo(p)) return;
            if (isDualWielding(p) || isKatana(p.getMainHandItem())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
            Player p = event.getEntity();
            if (!canUseCombo(p)) return;
            if (isDualWielding(p) || (isKatana(p.getOffhandItem()) && p.getMainHandItem().isEmpty())) {
                event.setCanceled(true);
            }
        }

        @SubscribeEvent
        public static void onRightClickEntity(PlayerInteractEvent.EntityInteract event) {
            Player p = event.getEntity();
            if (!canUseCombo(p)) return;
            if (isDualWielding(p) || (isKatana(p.getOffhandItem()) && p.getMainHandItem().isEmpty())) {
                event.setCanceled(true);
            }
        }
    }
}
