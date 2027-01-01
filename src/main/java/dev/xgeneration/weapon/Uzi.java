package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.UziClient;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.Registries;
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
 * 镀铬乌兹冲锋枪：按住左键全自动连射（600 RPM，服务端射线判定 + 距离衰减 + 分层枪声），
 * 右键瞄准（客户端 FOV/枪模收束、散布收紧），R 换弹（42 刻三段节拍：退弹匣→推新弹匣→拉机柄），
 * 命中/击杀/爆头回传命中标记。
 */
public final class Uzi {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("uzi", UziItem::new);

    public static final String AMMO_KEY = "Ammo";
    public static final String RELOAD_END_KEY = "ReloadEnd";
    private static final String NEXT_SHOT_KEY = "xgeneration.uzi.next_shot";

    private Uzi() {
    }

    /** 在主模组构造期间注册物品、网络与事件。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        UziNet.register();
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    /** 读取弹匣余弹；未写过 NBT 的新物品视为满弹。 */
    public static int ammo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(AMMO_KEY) ? tag.getInt(AMMO_KEY) : UziFeel.MAGAZINE_SIZE;
    }

    private static void setAmmo(ServerPlayer player, ItemStack stack, int ammo) {
        stack.getOrCreateTag().putInt(AMMO_KEY, Math.max(0, Math.min(UziFeel.MAGAZINE_SIZE, ammo)));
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

    /** 服务端处理开火请求（客户端按住左键每 2 刻提交一次）。 */
    public static void handleFire(ServerPlayer player, boolean ads) {
        if (player == null || player.isSpectator() || !isHolding(player)) return;
        ItemStack stack = player.getMainHandItem();
        Level level = player.level();
        long now = level.getGameTime();
        if (reloading(stack, now)) return;
        long nextShot = player.getPersistentData().getLong(NEXT_SHOT_KEY);
        if (now < nextShot) return;

        int ammo = ammo(stack);
        if (ammo <= 0) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 1.45F);
            startReload(player, stack);
            return;
        }
        player.getPersistentData().putLong(NEXT_SHOT_KEY, now + UziFeel.FIRE_COOLDOWN_TICKS);
        setAmmo(player, stack, ammo - 1);

        boolean moving = player.getDeltaMovement().horizontalDistanceSqr() > 0.012 || !player.onGround();
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 start = player.getEyePosition();
        float spread = UziFeel.spreadDegrees(ads, moving);
        Vec3 dir = DesertEagle.spreadDirection(look, spread, player.getRandom());
        Vec3 end = start.add(dir.scale(UziFeel.RANGE));

        BlockHitResult blockHit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double nearest = UziFeel.RANGE;
        Vec3 hitPos = end;
        int flags = 0;
        if (blockHit.getType() != HitResult.Type.MISS) {
            nearest = blockHit.getLocation().distanceTo(start);
            hitPos = blockHit.getLocation();
            flags |= UziNet.FLAG_HIT_BLOCK;
        }

        LivingEntity target = null;
        Vec3 targetHit = null;
        AABB search = new AABB(start, end).inflate(0.6);
        for (Entity entity : level.getEntities(player, search,
            e -> e instanceof LivingEntity && e != player && e.isPickable() && !e.isSpectator() && e.isAlive())) {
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
            flags &= ~UziNet.FLAG_HIT_BLOCK;
            if (!DeadpoolKatana.tryDeflectBullet(target, player.getEyePosition(), hitPos)) {
                boolean headshot = hitPos.y >= target.getEyeY() - 0.12;
                target.invulnerableTime = 0;
                boolean hurt = target.hurt(player.damageSources().playerAttack(player), UziFeel.damage(headshot, nearest));
                if (hurt) {
                    flags |= UziNet.FLAG_HIT_ENTITY;
                    if (headshot) flags |= UziNet.FLAG_HEADSHOT;
                    if (target.isDeadOrDying() || !target.isAlive()) flags |= UziNet.FLAG_KILL;
                    player.setLastHurtMob(target);
                }
            }
        }

        Vec3 muzzle = WeaponMuzzle.worldMuzzle(player, 1.00, 0.34, 0.04);
        Vec3 eject = WeaponMuzzle.worldMuzzle(player, 0.58, 0.44, 0.02);

        if (level instanceof ServerLevel serverLevel) {
            serverLevel.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 1, 0.012, 0.012, 0.012, 0.01);
            serverLevel.sendParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 2, 0.03, 0.03, 0.04, 0.02);
            serverLevel.sendParticles(ParticleTypes.CRIT, muzzle.x, muzzle.y, muzzle.z, 2, 0.03, 0.03, 0.03, 0.12);
            serverLevel.sendParticles(ParticleTypes.SMOKE, eject.x, eject.y, eject.z, 1, 0.02, 0.02, 0.02, 0.01);
            if ((flags & UziNet.FLAG_HIT_ENTITY) != 0) {
                serverLevel.sendParticles(ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 6, 0.10, 0.10, 0.10, 0.18);
            } else if ((flags & UziNet.FLAG_HIT_BLOCK) != 0) {
                var facing = blockHit.getDirection();
                Vec3 normal = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
                Vec3 puff = hitPos.add(normal.scale(0.08));
                serverLevel.sendParticles(ParticleTypes.CRIT, puff.x, puff.y, puff.z, 4, 0.06, 0.06, 0.06, 0.12);
                serverLevel.sendParticles(ParticleTypes.SMOKE, puff.x, puff.y, puff.z, 2, 0.05, 0.05, 0.05, 0.015);
            }
        }

        // 分层枪声：高频破空 + 中频爆响 + 机件循环，逐发轻微变调避免连射疲劳。
        float variation = (player.getRandom().nextFloat() - 0.5F) * 0.08F;
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.40F, 1.36F + variation);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.52F, 1.92F + variation);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.32F, 1.38F + variation);

        UziNet.sendState(player, ammo - 1, 0);
        if (level instanceof ServerLevel serverLevel) {
            for (ServerPlayer viewer : serverLevel.players()) {
                if (viewer.distanceToSqr(player) <= 96.0 * 96.0) {
                    UziNet.sendFx(viewer, hitPos.x, hitPos.y, hitPos.z, flags);
                }
            }
        }
    }

    /** 服务端处理换弹请求（R）。 */
    public static void handleReload(ServerPlayer player) {
        if (player == null || player.isSpectator() || !isHolding(player)) return;
        startReload(player, player.getMainHandItem());
    }

    private static boolean startReload(ServerPlayer player, ItemStack stack) {
        long now = player.level().getGameTime();
        CompoundTag tag = stack.getOrCreateTag();
        if (tag.getLong(RELOAD_END_KEY) > now) return false;
        int ammo = ammo(stack);
        if (ammo >= UziFeel.MAGAZINE_SIZE) {
            UziNet.sendState(player, ammo, 0);
            return false;
        }
        tag.putLong(RELOAD_END_KEY, now + UziFeel.RELOAD_TICKS);
        player.getInventory().setChanged();
        Level level = player.level();
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.52F, 1.28F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.38F, 0.85F);
        UziNet.sendState(player, ammo, UziFeel.RELOAD_TICKS);
        return true;
    }

    /** 物品本体：提示操作方式、客户端渲染扩展、服务端完成换弹装填。 */
    public static final class UziItem extends Item {
        private UziItem() {
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(UziClient.extension()));
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.uzi.ammo", ammo(stack), UziFeel.MAGAZINE_SIZE));
            tooltip.add(Component.translatable("item.xgeneration.uzi.desc"));
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
            CompoundTag tag = stack.getTag();
            if (tag == null) return;
            long end = tag.getLong(RELOAD_END_KEY);
            if (end <= 0 || level.getGameTime() < end) return;
            tag.putInt(AMMO_KEY, UziFeel.MAGAZINE_SIZE);
            tag.remove(RELOAD_END_KEY);
            player.getInventory().setChanged();
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.55F, 1.55F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.42F, 1.05F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.50F, 1.30F);
            UziNet.sendState(player, UziFeel.MAGAZINE_SIZE, 0);
        }
    }

    /** 手持时抑制原版左键挖矿/近战与右键方块交互，避免与射击/瞄准输入冲突。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class UziEvents {
        private UziEvents() {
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
