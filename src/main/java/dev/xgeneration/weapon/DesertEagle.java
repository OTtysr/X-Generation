package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import net.minecraft.world.entity.HumanoidArm;
import dev.xgeneration.weapon.client.DesertEagleClient;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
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

/**
 * 镀铬沙漠之鹰：左键半自动射击（服务端射线判定 + 弹道/命中粒子 + 分层枪声），
 * 右键瞄准（客户端 FOV/枪模收束），R 换弹（三段节拍），命中/击杀/爆头回传命中标记。
 */
public final class DesertEagle {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(net.minecraft.core.registries.Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("desert_eagle", EagleItem::new);

    public static final String AMMO_KEY = "Ammo";
    public static final String RELOAD_END_KEY = "ReloadEnd";
    private static final String NEXT_SHOT_KEY = "xgeneration.desert_eagle.next_shot";

    private DesertEagle() {
    }

    /** 在主模组构造期间注册物品、网络与事件。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        DesertEagleNet.register();
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    /** 读取弹匣余弹；未写过 NBT 的新物品视为满弹。 */
    public static int ammo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(AMMO_KEY) ? tag.getInt(AMMO_KEY) : DesertEagleFeel.MAGAZINE_SIZE;
    }

    private static void setAmmo(ServerPlayer player, ItemStack stack, int ammo) {
        stack.getOrCreateTag().putInt(AMMO_KEY, Math.max(0, Math.min(DesertEagleFeel.MAGAZINE_SIZE, ammo)));
        player.getInventory().setChanged();
    }

    public static boolean isReloading(ItemStack stack, long gameTime) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.getLong(RELOAD_END_KEY) > gameTime;
    }

    private static boolean reloading(ItemStack stack, long gameTime) {
        return isReloading(stack, gameTime);
    }

    public static boolean isHolding(Player player) {
        return player != null && player.getMainHandItem().is(ITEM.get());
    }

    public static boolean dual(Player player) {
        return isHolding(player) && player.getOffhandItem().is(ITEM.get());
    }

    private static boolean usable(ServerPlayer player, boolean off) {
        if (player == null || !player.isAlive() || player.isSpectator() || !isHolding(player)
                || (off && !dual(player))) return false;
        if (!Deadpool.powered(player)) return true;
        boolean right = (player.getMainArm() == HumanoidArm.RIGHT) != off;
        return !Deadpool.isDowned(player) && !Deadpool.isSevered(player,
            right ? Deadpool.Limb.RIGHT_ARM : Deadpool.Limb.LEFT_ARM);
    }

    public static void handleFire(ServerPlayer player, boolean ads, boolean off) {
        if (!usable(player, off)) return;
        ItemStack stack = off ? player.getOffhandItem() : player.getMainHandItem();
        long now = player.level().getGameTime();
        if (reloading(stack, now)) return;
        String timer = off ? NEXT_SHOT_KEY + ".off" : NEXT_SHOT_KEY;
        if (now < player.getPersistentData().getLong(timer)) return;
        boolean isDual = dual(player);
        ads &= !isDual;

        int ammo = ammo(stack);
        if (ammo <= 0) {
            Level level = player.level();
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 1.55F);
            startReload(player, stack);
            return;
        }
        // 服务端预留 1 刻网络抖动容差，防止客户端正常节奏连射被吞发导致无声无弹。
        int cooldown = Math.max(1, DesertEagleFeel.fireCooldownTicks(isDual) - 1);
        player.getPersistentData().putLong(timer, now + cooldown);
        setAmmo(player, stack, ammo - 1);

        boolean moving = player.getDeltaMovement().horizontalDistanceSqr() > 0.012 || !player.onGround();
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 start = player.getEyePosition();
        float spread = DesertEagleFeel.spreadDegrees(ads, moving);
        Vec3 dir = spreadDirection(look, spread, player.getRandom());
        Vec3 end = start.add(dir.scale(DesertEagleFeel.RANGE));

        Level level = player.level();
        BlockHitResult blockHit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double nearest = DesertEagleFeel.RANGE;
        Vec3 hitPos = end;
        int flags = 0;
        if (blockHit.getType() != HitResult.Type.MISS) {
            nearest = blockHit.getLocation().distanceTo(start);
            hitPos = blockHit.getLocation();
            flags |= DesertEagleNet.FLAG_HIT_BLOCK;
        }

        LivingEntity target = null;
        Vec3 targetHit = null;
        AABB search = new AABB(start, end).inflate(0.6);
        for (Entity entity : level.getEntities(player, search,
            e -> e instanceof LivingEntity && e != player && e.isPickable() && !e.isSpectator())) {
            Optional<Vec3> clip = entity.getBoundingBox().inflate(0.05).clip(start, end);
            if (clip.isEmpty()) continue;
            double distance = clip.get().distanceTo(start);
            if (distance >= nearest) continue;
            nearest = distance;
            target = (LivingEntity) entity;
            targetHit = clip.get();
        }

        if (target != null) {
            hitPos = targetHit;
            flags &= ~DesertEagleNet.FLAG_HIT_BLOCK;
            if (!DeadpoolKatana.tryDeflectBullet(target, player.getEyePosition(), hitPos)) {
                boolean headshot = hitPos.y >= target.getEyeY() - 0.12;
                target.invulnerableTime = 0;
                boolean hurt = target.hurt(player.damageSources().playerAttack(player), DesertEagleFeel.damage(headshot));
                if (hurt) {
                    flags |= DesertEagleNet.FLAG_HIT_ENTITY;
                    if (headshot) flags |= DesertEagleNet.FLAG_HEADSHOT;
                    if (target.isDeadOrDying() || !target.isAlive()) flags |= DesertEagleNet.FLAG_KILL;
                    player.setLastHurtMob(target);
                }
            }
        }

        Vec3 muzzle = WeaponMuzzle.worldMuzzle(player, 0.96, off ? -0.34 : 0.34, 0.02);
        Vec3 eject = WeaponMuzzle.worldMuzzle(player, 0.56, off ? -0.44 : 0.44, 0.00);

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 2, 0.015, 0.015, 0.015, 0.02);
            serverLevel.sendParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 5, 0.04, 0.04, 0.05, 0.025);
            serverLevel.sendParticles(ParticleTypes.CRIT, muzzle.x, muzzle.y, muzzle.z, 3, 0.04, 0.04, 0.04, 0.16);
            serverLevel.sendParticles(ParticleTypes.SMOKE, eject.x, eject.y, eject.z, 2, 0.03, 0.03, 0.03, 0.015);
            if ((flags & DesertEagleNet.FLAG_HIT_ENTITY) != 0) {
                serverLevel.sendParticles(ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 10, 0.12, 0.12, 0.12, 0.2);
            } else if ((flags & DesertEagleNet.FLAG_HIT_BLOCK) != 0) {
                var facing = blockHit.getDirection();
                Vec3 normal = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
                Vec3 puff = hitPos.add(normal.scale(0.08));
                serverLevel.sendParticles(ParticleTypes.CRIT, puff.x, puff.y, puff.z, 6, 0.08, 0.08, 0.08, 0.14);
                serverLevel.sendParticles(ParticleTypes.SMOKE, puff.x, puff.y, puff.z, 4, 0.06, 0.06, 0.06, 0.02);
            }
        }

        // 分层枪声：射手本机在开火瞬间直播防卡音/丢音，服务端向周围其他玩家广播 3D 枪声。
        float jitter = (player.getRandom().nextFloat() - 0.5F) * 0.10F;
        level.playSound(player, player.getX(), player.getY(), player.getZ(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.34F, 1.85F + jitter);
        level.playSound(player, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.55F, 0.80F + jitter * 0.8F);
        level.playSound(player, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.68F, 1.52F + jitter);

        DesertEagleNet.sendState(player, stack, ammo - 1, 0);
        if (isDual) {
            dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerDualGunAction(player, false);
        }
        if (level instanceof ServerLevel serverLevel) {
            for (ServerPlayer viewer : serverLevel.players()) {
                if (viewer.distanceToSqr(player) <= 96.0 * 96.0) {
                    DesertEagleNet.sendFx(viewer, player.getId(), off, hitPos.x, hitPos.y, hitPos.z, flags);
                }
            }
        }
    }

    /** 服务端处理换弹请求（R）。 */
    public static void handleReload(ServerPlayer player) {
        if (usable(player, false)) startReload(player, player.getMainHandItem());
        if (usable(player, true)) startReload(player, player.getOffhandItem());
    }

    private static boolean startReload(ServerPlayer player, ItemStack stack) {
        long now = player.level().getGameTime();
        CompoundTag tag = stack.getOrCreateTag();
        if (tag.contains(RELOAD_END_KEY) && tag.getLong(RELOAD_END_KEY) > now) return false;
        int ammo = ammo(stack);
        if (ammo >= DesertEagleFeel.MAGAZINE_SIZE) {
            DesertEagleNet.sendState(player, stack, ammo, 0);
            return false;
        }
        tag.putLong(RELOAD_END_KEY, now + DesertEagleFeel.RELOAD_TICKS);
        player.getInventory().setChanged();
        Level level = player.level();
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.55F, 1.35F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.40F, 0.9F);
        DesertEagleNet.sendState(player, stack, ammo, DesertEagleFeel.RELOAD_TICKS);
        if (dual(player)) {
            dev.xgeneration.deadpool.engine.DeadpoolEngine.triggerDualGunAction(player, true);
        }
        return true;
    }

    /** 以视线为轴、在圆锥内取随机方向；散布角为最大半角（度）。 */
    static Vec3 spreadDirection(Vec3 look, float spreadDeg, net.minecraft.util.RandomSource random) {
        if (spreadDeg <= 0.0F) return look;
        Vec3 upRef = Math.abs(look.y) > 0.94 ? new Vec3(1.0, 0.0, 0.0) : new Vec3(0.0, 1.0, 0.0);
        Vec3 right = look.cross(upRef).normalize();
        Vec3 up = right.cross(look).normalize();
        double rad = Math.toRadians(spreadDeg);
        double yaw = Math.tan(rad * clampGaussian(random.nextGaussian()));
        double pitch = Math.tan(rad * 0.7 * clampGaussian(random.nextGaussian()));
        return look.add(right.scale(yaw)).add(up.scale(pitch)).normalize();
    }

    private static double clampGaussian(double value) {
        return Math.max(-1.8, Math.min(1.8, value * 0.75));
    }

    /** 物品本体：禁用爆炸破坏、提示操作方式、服务端完成换弹装填。 */
    public static final class EagleItem extends Item {
        private EagleItem() {
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(DesertEagleClient.extension()));
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.desert_eagle.ammo", ammo(stack), DesertEagleFeel.MAGAZINE_SIZE));
            tooltip.add(Component.translatable("item.xgeneration.desert_eagle.desc"));
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
            CompoundTag tag = stack.getTag();
            if (tag == null) return;
            long end = tag.getLong(RELOAD_END_KEY);
            if (end <= 0 || level.getGameTime() < end) return;
            tag.putInt(AMMO_KEY, DesertEagleFeel.MAGAZINE_SIZE);
            tag.remove(RELOAD_END_KEY);
            player.getInventory().setChanged();
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.55F, 1.65F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.50F, 1.35F);
            DesertEagleNet.sendState(player, stack, DesertEagleFeel.MAGAZINE_SIZE, 0);
        }
    }

    /** 手持时抑制原版左键挖矿/近战与右键方块交互，避免与射击/瞄准输入冲突。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class DesertEagleEvents {
        private DesertEagleEvents() {
        }

        @SubscribeEvent
        public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
            if (isHolding(event.getEntity())) event.setCanceled(true);
        }

        @SubscribeEvent
        public static void onAttackEntity(AttackEntityEvent event) {
            if (isHolding(event.getEntity())) event.setCanceled(true);
        }
    }
}
