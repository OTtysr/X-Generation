package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.ShotgunClient;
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
 * 镀铬泵动霰弹枪：左键单发齐射 9 颗弹丸（服务端逐颗射线判定 + 距离衰减 + 重型分层枪声），
 * 右键抵肩瞄准（客户端 FOV/枪模收束、弹丸散布收紧），R 逐发装填（每 12 刻塞入一发，开火可打断并保留已装弹药）。
 */
public final class Shotgun {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("shotgun", ShotgunItem::new);

    public static final String AMMO_KEY = "Ammo";
    public static final String RELOAD_END_KEY = "ReloadEnd";
    private static final String NEXT_SHOT_KEY = "xgeneration.shotgun.next_shot";

    private Shotgun() {
    }

    /** 在主模组构造期间注册物品、网络与事件。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        ShotgunNet.register();
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    /** 读取弹仓余弹；未写过 NBT 的新物品视为满弹。 */
    public static int ammo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(AMMO_KEY) ? tag.getInt(AMMO_KEY) : ShotgunFeel.MAGAZINE_SIZE;
    }

    private static void setAmmo(ServerPlayer player, ItemStack stack, int ammo) {
        stack.getOrCreateTag().putInt(AMMO_KEY, Math.max(0, Math.min(ShotgunFeel.MAGAZINE_SIZE, ammo)));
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

    /** 服务端处理开火请求（左键单发）。 */
    public static void handleFire(ServerPlayer player, boolean ads) {
        if (player == null || player.isSpectator() || !isHolding(player)) return;
        ItemStack stack = player.getMainHandItem();
        Level level = player.level();
        long now = level.getGameTime();
        if (now < player.getPersistentData().getLong(NEXT_SHOT_KEY)) return;

        CompoundTag tag = stack.getOrCreateTag();
        int ammo = ammo(stack);
        if (tag.getLong(RELOAD_END_KEY) > now) {
            if (ammo <= 0) return; // 空仓正在装填：继续装填，不打断
            tag.remove(RELOAD_END_KEY); // 有弹时开火打断装填，已装入的弹药保留
        }
        if (ammo <= 0) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 1.05F);
            startReload(player, stack);
            return;
        }
        player.getPersistentData().putLong(NEXT_SHOT_KEY, now + ShotgunFeel.FIRE_COOLDOWN_TICKS);
        setAmmo(player, stack, ammo - 1);

        boolean moving = player.getDeltaMovement().horizontalDistanceSqr() > 0.012 || !player.onGround();
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 start = player.getEyePosition();
        float spread = ShotgunFeel.spreadDegrees(ads, moving);
        Vec3 muzzle = WeaponMuzzle.worldMuzzle(player, 1.24, 0.34, 0.04);
        ServerLevel serverLevel = level instanceof ServerLevel sl ? sl : null;

        double[] endX = new double[ShotgunFeel.PELLETS];
        double[] endY = new double[ShotgunFeel.PELLETS];
        double[] endZ = new double[ShotgunFeel.PELLETS];
        int[] endFlags = new int[ShotgunFeel.PELLETS];
        int totalFlags = 0;

        for (int pellet = 0; pellet < ShotgunFeel.PELLETS; pellet++) {
            Vec3 dir = DesertEagle.spreadDirection(look, spread, player.getRandom());
            Vec3 end = start.add(dir.scale(ShotgunFeel.RANGE));

            BlockHitResult blockHit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            double nearest = ShotgunFeel.RANGE;
            Vec3 hitPos = end;
            int flags = 0;
            if (blockHit.getType() != HitResult.Type.MISS) {
                nearest = blockHit.getLocation().distanceTo(start);
                hitPos = blockHit.getLocation();
                flags |= ShotgunNet.FLAG_HIT_BLOCK;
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
                flags &= ~ShotgunNet.FLAG_HIT_BLOCK;
                if (!DeadpoolKatana.tryDeflectBullet(target, player.getEyePosition(), hitPos)) {
                    boolean headshot = hitPos.y >= target.getEyeY() - 0.12;
                    target.invulnerableTime = 0;
                    boolean hurt = target.hurt(player.damageSources().playerAttack(player), ShotgunFeel.damage(headshot, nearest));
                    if (hurt) {
                        flags |= ShotgunNet.FLAG_HIT_ENTITY;
                        if (headshot) flags |= ShotgunNet.FLAG_HEADSHOT;
                        if (target.isDeadOrDying() || !target.isAlive()) flags |= ShotgunNet.FLAG_KILL;
                        player.setLastHurtMob(target);
                    }
                }
            }

            if (serverLevel != null && flags != 0) {
                if ((flags & ShotgunNet.FLAG_HIT_ENTITY) != 0) {
                    serverLevel.sendParticles(ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 8, 0.14, 0.14, 0.14, 0.22);
                } else if ((flags & ShotgunNet.FLAG_HIT_BLOCK) != 0) {
                    var facing = blockHit.getDirection();
                    Vec3 normal = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
                    Vec3 puff = hitPos.add(normal.scale(0.08));
                    serverLevel.sendParticles(ParticleTypes.CRIT, puff.x, puff.y, puff.z, 5, 0.08, 0.08, 0.08, 0.16);
                    serverLevel.sendParticles(ParticleTypes.SMOKE, puff.x, puff.y, puff.z, 3, 0.06, 0.06, 0.06, 0.02);
                }
            }

            endX[pellet] = hitPos.x;
            endY[pellet] = hitPos.y;
            endZ[pellet] = hitPos.z;
            endFlags[pellet] = flags;
            totalFlags |= flags;
        }

        if (serverLevel != null) {
            serverLevel.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 6, 0.05, 0.05, 0.05, 0.035);
            serverLevel.sendParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 12, 0.08, 0.08, 0.10, 0.035);
            serverLevel.sendParticles(ParticleTypes.CRIT, muzzle.x, muzzle.y, muzzle.z, 5, 0.07, 0.07, 0.07, 0.22);
        }

        // 重型分层枪声：低频爆响 + 宽频推冲 + 枪机金属声。
        float variation = (player.getRandom().nextFloat() - 0.5F) * 0.06F;
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.55F, 1.15F + variation);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.80F, 0.80F + variation);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.75F, 1.00F + variation);

        ShotgunNet.sendState(player, ammo - 1, 0);
        if (serverLevel != null) {
            for (ServerPlayer viewer : serverLevel.players()) {
                if (viewer.distanceToSqr(player) <= 96.0 * 96.0) {
                    for (int pellet = 0; pellet < ShotgunFeel.PELLETS; pellet++) {
                        ShotgunNet.sendFx(viewer, endX[pellet], endY[pellet], endZ[pellet], endFlags[pellet]);
                    }
                }
            }
        }
    }

    /** 服务端处理换弹请求（R）：开始逐发装填。 */
    public static void handleReload(ServerPlayer player) {
        if (player == null || player.isSpectator() || !isHolding(player)) return;
        startReload(player, player.getMainHandItem());
    }

    private static boolean startReload(ServerPlayer player, ItemStack stack) {
        long now = player.level().getGameTime();
        CompoundTag tag = stack.getOrCreateTag();
        if (tag.getLong(RELOAD_END_KEY) > now) return false;
        int ammo = ammo(stack);
        if (ammo >= ShotgunFeel.MAGAZINE_SIZE) {
            ShotgunNet.sendState(player, ammo, 0);
            return false;
        }
        tag.putLong(RELOAD_END_KEY, now + ShotgunFeel.SHELL_LOAD_TICKS);
        player.getInventory().setChanged();
        Level level = player.level();
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.42F, 0.95F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.38F, 0.78F);
        ShotgunNet.sendState(player, ammo, ShotgunFeel.SHELL_LOAD_TICKS);
        return true;
    }

    /** 物品本体：提示操作方式、客户端渲染扩展、服务端逐发装填计时。 */
    public static final class ShotgunItem extends Item {
        private ShotgunItem() {
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(ShotgunClient.extension()));
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.shotgun.ammo", ammo(stack), ShotgunFeel.MAGAZINE_SIZE));
            tooltip.add(Component.translatable("item.xgeneration.shotgun.desc"));
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
            CompoundTag tag = stack.getTag();
            if (tag == null) return;
            long end = tag.getLong(RELOAD_END_KEY);
            long now = level.getGameTime();
            if (end <= 0 || now < end) return;
            int ammo = ammo(stack);
            if (ammo >= ShotgunFeel.MAGAZINE_SIZE) {
                tag.remove(RELOAD_END_KEY);
                ShotgunNet.sendState(player, ammo, 0);
                return;
            }
            ammo++;
            tag.putInt(AMMO_KEY, ammo);
            player.getInventory().setChanged();
            float pitch = 1.45F + player.getRandom().nextFloat() * 0.12F;
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.32F, pitch);
            if (ammo < ShotgunFeel.MAGAZINE_SIZE) {
                tag.putLong(RELOAD_END_KEY, now + ShotgunFeel.SHELL_LOAD_TICKS);
                ShotgunNet.sendState(player, ammo, ShotgunFeel.SHELL_LOAD_TICKS);
            } else {
                tag.remove(RELOAD_END_KEY);
                level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 1.15F);
                ShotgunNet.sendState(player, ammo, 0);
            }
        }
    }

    /** 手持时抑制原版左键挖矿/近战与右键方块交互，避免与射击/瞄准输入冲突。 */
    @Mod.EventBusSubscriber(modid = XGeneration.ID)
    public static final class ShotgunEvents {
        private ShotgunEvents() {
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
