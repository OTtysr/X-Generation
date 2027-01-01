package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.weapon.client.GatlingClient;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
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
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.RegistryObject;

/**
 * 镀铬六管加特林：按住左键预热升速后持续射击（服务端权威转速/射速/过热/射线判定），
 * 右键瞄准减速（收窄散布、降低移速与 FOV），R 换弹（45 刻弹箱节拍）。
 *
 * <p>六管旋转、后坐、声音与粒子为每发同帧反馈；所有数值集中在 {@link GatlingFeel}。</p>
 */
public final class Gatling {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(net.minecraft.core.registries.Registries.ITEM, XGeneration.ID);

    public static final RegistryObject<Item> ITEM = ITEMS.register("gatling", GatlingItem::new);

    public static final String AMMO_KEY = "Ammo";
    public static final String RELOAD_END_KEY = "ReloadEnd";

    private static final UUID ADS_SPEED_ID = UUID.fromString("b7e0f4a2-5f8c-4c3d-9a1e-6f2b8d4c7a10");
    private static final Map<UUID, SpinState> STATES = new ConcurrentHashMap<>();

    private Gatling() {
    }

    /** 注册物品与网络通道（主模组构造期间）。 */
    public static void init(IEventBus modBus) {
        ITEMS.register(modBus);
        GatlingNet.register();
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(Gatling.GatlingEvents.class);
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> GatlingClient.register(modBus));
    }

    public static void fillTab(CreativeModeTab.Output output) {
        output.accept(ITEM.get());
    }

    /** 读取弹链余弹；未写过 NBT 的新物品视为满弹。 */
    public static int ammo(ItemStack stack) {
        CompoundTag tag = stack.getTag();
        return tag != null && tag.contains(AMMO_KEY) ? tag.getInt(AMMO_KEY) : GatlingFeel.MAGAZINE_SIZE;
    }

    private static void setAmmo(ServerPlayer player, ItemStack stack, int ammo) {
        stack.getOrCreateTag().putInt(AMMO_KEY, Math.max(0, Math.min(GatlingFeel.MAGAZINE_SIZE, ammo)));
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

    /** 服务端每刻模拟：转速、连续射击、过热散热、瞄准减速与状态同步。 */
    private static void serverTick(ServerPlayer player) {
        UUID id = player.getUUID();
        long now = player.level().getGameTime();
        boolean holding = isHolding(player) && !player.isSpectator() && !player.isDeadOrDying();
        SpinState state = STATES.get(id);
        if (!holding) {
            removeAdsModifier(player);
            if (state == null) return;
            state.trigger = false;
            state.ads = false;
            state.spin = Math.max(0.0F, state.spin - GatlingFeel.SPIN_DOWN_PER_TICK);
            if (state.overheated) {
                float elapsed = now - state.overheatStart;
                if (elapsed >= GatlingFeel.OVERHEAT_VENT_TICKS) {
                    state.overheated = false;
                    state.heat = GatlingFeel.OVERHEAT_RESIDUAL_HEAT;
                } else {
                    state.heat = GatlingFeel.ventHeat(GatlingFeel.OVERHEAT_THRESHOLD, elapsed);
                }
            } else {
                state.heat = GatlingFeel.coolHeat(state.heat, now - state.lastShotTick);
            }
            if (state.spin <= 0.0F && state.heat <= 0.0F && !state.overheated) {
                STATES.remove(id, state);
            }
            return;
        }
        if (state == null) {
            state = new SpinState();
            STATES.put(id, state);
        }
        ItemStack stack = player.getMainHandItem();
        if (state.trigger && now - state.lastPacketTick > 25L) state.trigger = false;

        // 瞄准减速：服务端属性修正，切换物品/死亡/松开右键时移除。
        if (state.ads) addAdsModifier(player);
        else removeAdsModifier(player);

        boolean reloading = reloading(stack, now);
        if (state.overheated) {
            float elapsed = now - state.overheatStart;
            if (elapsed >= GatlingFeel.OVERHEAT_VENT_TICKS) {
                state.overheated = false;
                state.heat = GatlingFeel.OVERHEAT_RESIDUAL_HEAT;
            } else {
                state.heat = GatlingFeel.ventHeat(GatlingFeel.OVERHEAT_THRESHOLD, elapsed);
            }
        } else {
            state.heat = GatlingFeel.coolHeat(state.heat, now - state.lastShotTick);
        }

        boolean canSpin = state.trigger && !state.overheated && !reloading;
        float beforeSpin = state.spin;
        state.spin = GatlingFeel.advanceSpin(state.spin, canSpin, state.overheated);
        if (beforeSpin <= 0.0F && state.spin > 0.0F) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PISTON_EXTEND, SoundSource.PLAYERS, 0.35F, 1.35F);
        }

        int ammo = ammo(stack);
        if (state.trigger && !state.overheated && !reloading) {
            if (ammo <= 0) {
                if (startReload(player, stack)) {
                    syncState(player, stack, state, now);
                    return;
                }
            } else {
                float rate = GatlingFeel.roundsPerSecond(state.spin);
                if (rate > 0.0F) {
                    state.accumulator += rate / 20.0F;
                    int guard = 0;
                    while (state.accumulator >= 1.0F && ammo > 0 && !state.overheated && guard++ < 2) {
                        state.accumulator -= 1.0F;
                        if (state.accumulator > 1.0F) state.accumulator = 0.0F;
                        ammo--;
                        fireShot(player, state);
                        state.heat = GatlingFeel.addShotHeat(state.heat);
                        state.lastShotTick = now;
                        state.shotIndex++;
                        if (GatlingFeel.isOverheated(state.heat)) {
                            state.overheated = true;
                            state.overheatStart = now;
                            state.accumulator = 0.0F;
                            state.heat = GatlingFeel.OVERHEAT_THRESHOLD;
                            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                                SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.8F, 1.05F);
                            break;
                        }
                    }
                    if (state.accumulator > 1.0F) state.accumulator = 0.0F;
                    setAmmo(player, stack, ammo);
                    if (ammo <= 0 && state.trigger) {
                        startReload(player, stack);
                    }
                }
            }
        } else {
            state.accumulator = 0.0F;
        }

        // 旋转电机声：转速越高音调越高、越密。
        if (state.spin > 0.05F && now % 4L == 0L) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PISTON_CONTRACT, SoundSource.PLAYERS,
                0.08F + 0.12F * state.spin, 1.0F + 0.75F * state.spin);
        }
        if (state.spin <= 0.0F && beforeSpin > 0.0F && state.heat <= 0.0F && !state.overheated) {
            player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.PISTON_CONTRACT, SoundSource.PLAYERS, 0.28F, 0.85F);
        }

        if (now - state.lastStateSent >= 2L) syncState(player, stack, state, now);
    }

    private static void syncState(ServerPlayer player, ItemStack stack, SpinState state, long now) {
        state.lastStateSent = now;
        int reloadRemaining = 0;
        CompoundTag tag = stack.getTag();
        if (tag != null && tag.getLong(RELOAD_END_KEY) > now) {
            reloadRemaining = (int) Math.min(Integer.MAX_VALUE, tag.getLong(RELOAD_END_KEY) - now);
        }
        GatlingNet.sendState(player, ammo(stack), reloadRemaining, state.heat, state.overheated, state.spin);
    }

    /** 单发射击：散布按当前转速/瞄准/移动计算，射线判定实体与方块并广播弹道结果。 */
    private static void fireShot(ServerPlayer player, SpinState state) {
        Level level = player.level();
        boolean moving = player.getDeltaMovement().horizontalDistanceSqr() > 0.012 || !player.onGround();
        Vec3 look = player.getViewVector(1.0F).normalize();
        Vec3 start = player.getEyePosition();
        float spread = GatlingFeel.spreadDegrees(state.ads, moving, state.spin);
        Vec3 dir = DesertEagle.spreadDirection(look, spread, player.getRandom());
        Vec3 end = start.add(dir.scale(GatlingFeel.RANGE));

        BlockHitResult blockHit = level.clip(new ClipContext(start, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        double nearest = GatlingFeel.RANGE;
        Vec3 hitPos = end;
        int flags = 0;
        if (blockHit.getType() != HitResult.Type.MISS) {
            nearest = blockHit.getLocation().distanceTo(start);
            hitPos = blockHit.getLocation();
            flags |= GatlingNet.FLAG_HIT_BLOCK;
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
            flags &= ~GatlingNet.FLAG_HIT_BLOCK;
            if (!DeadpoolKatana.tryDeflectBullet(target, player.getEyePosition(), hitPos)) {
                boolean headshot = hitPos.y >= target.getEyeY() - 0.12;
                target.invulnerableTime = 0;
                boolean hurt = target.hurt(player.damageSources().playerAttack(player), GatlingFeel.damage(headshot));
                if (hurt) {
                    flags |= GatlingNet.FLAG_HIT_ENTITY;
                    if (headshot) flags |= GatlingNet.FLAG_HEADSHOT;
                    if (target.isDeadOrDying() || !target.isAlive()) flags |= GatlingNet.FLAG_KILL;
                    player.setLastHurtMob(target);
                }
            }
        }

        Vec3 muzzle = WeaponMuzzle.worldMuzzle(player, 1.45, 0.38, 0.14);

        if (level instanceof ServerLevel serverLevel) {
            // 高射速下只在隔发/隔三发时补一层薄烟与火星，避免粒子在镜头前堆成墙。
            if ((state.shotIndex & 1) == 0) {
                serverLevel.sendParticles(ParticleTypes.SMOKE, muzzle.x, muzzle.y, muzzle.z, 1, 0.04, 0.04, 0.05, 0.10);
            }
            if (state.shotIndex % 3 == 0) {
                serverLevel.sendParticles(ParticleTypes.FLAME, muzzle.x, muzzle.y, muzzle.z, 1, 0.01, 0.01, 0.01, 0.08);
                serverLevel.sendParticles(ParticleTypes.CRIT, muzzle.x, muzzle.y, muzzle.z, 1, 0.03, 0.03, 0.03, 0.22);
            }
            if ((flags & GatlingNet.FLAG_HIT_ENTITY) != 0) {
                serverLevel.sendParticles(ParticleTypes.CRIT, hitPos.x, hitPos.y, hitPos.z, 4, 0.10, 0.10, 0.10, 0.18);
            } else if ((flags & GatlingNet.FLAG_HIT_BLOCK) != 0) {
                var facing = blockHit.getDirection();
                Vec3 normal = new Vec3(facing.getStepX(), facing.getStepY(), facing.getStepZ());
                Vec3 puff = hitPos.add(normal.scale(0.08));
                serverLevel.sendParticles(ParticleTypes.CRIT, puff.x, puff.y, puff.z, 2, 0.07, 0.07, 0.07, 0.12);
                serverLevel.sendParticles(ParticleTypes.SMOKE, puff.x, puff.y, puff.z, 1, 0.05, 0.05, 0.05, 0.06);
            }
            for (ServerPlayer viewer : serverLevel.players()) {
                if (viewer.distanceToSqr(player) <= 96.0 * 96.0) {
                    GatlingNet.sendFx(viewer, hitPos.x, hitPos.y, hitPos.z, flags);
                }
            }
        }

        // 分层枪声：高频爆响 + 低频体 + 金属机件；由密到疏随转速自然叠加。
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.24F, 1.12F + player.getRandom().nextFloat() * 0.16F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.10F, 1.9F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(),
            SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.15F, 1.75F);
    }

    /** 服务端接收扳机/瞄准状态。 */
    public static void handleFireState(ServerPlayer player, boolean holdingFire, boolean ads) {
        if (player == null || !isHolding(player) || player.isSpectator() || player.isDeadOrDying()) return;
        SpinState state = STATES.computeIfAbsent(player.getUUID(), k -> new SpinState());
        state.trigger = holdingFire;
        state.ads = ads;
        state.lastPacketTick = player.level().getGameTime();
    }

    /** 服务端处理换弹请求（R）。 */
    public static void handleReload(ServerPlayer player) {
        if (player == null || player.isSpectator() || !isHolding(player)) return;
        ItemStack stack = player.getMainHandItem();
        startReload(player, stack);
    }

    private static boolean startReload(ServerPlayer player, ItemStack stack) {
        long now = player.level().getGameTime();
        CompoundTag tag = stack.getOrCreateTag();
        if (tag.contains(RELOAD_END_KEY) && tag.getLong(RELOAD_END_KEY) > now) return false;
        int ammo = ammo(stack);
        SpinState state = STATES.get(player.getUUID());
        if (ammo >= GatlingFeel.MAGAZINE_SIZE) {
            if (state != null) syncState(player, stack, state, now);
            return false;
        }
        tag.putLong(RELOAD_END_KEY, now + GatlingFeel.RELOAD_TICKS);
        player.getInventory().setChanged();
        if (state != null) {
            state.accumulator = 0.0F;
        }
        Level level = player.level();
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_OPEN, SoundSource.PLAYERS, 0.65F, 0.95F);
        level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.45F, 0.85F);
        if (state != null) syncState(player, stack, state, now);
        return true;
    }

    private static void addAdsModifier(ServerPlayer player) {
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null || speed.getModifier(ADS_SPEED_ID) != null) return;
        speed.addTransientModifier(new AttributeModifier(ADS_SPEED_ID, "xgeneration.gatling_ads",
            -GatlingFeel.ADS_MOVE_SLOW, AttributeModifier.Operation.MULTIPLY_BASE));
    }

    private static void removeAdsModifier(ServerPlayer player) {
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null && speed.getModifier(ADS_SPEED_ID) != null) {
            speed.removeModifier(ADS_SPEED_ID);
        }
    }

    /** 每名玩家独立的加特林运行状态。 */
    private static final class SpinState {
        boolean trigger;
        boolean ads;
        float spin;
        double accumulator;
        long lastPacketTick;
        long lastShotTick;
        long lastStateSent;
        int shotIndex;
        float heat;
        boolean overheated;
        long overheatStart;
    }

    /** 物品本体：弹药/换弹 NBT、操作提示、服务端完成换弹装填。 */
    public static final class GatlingItem extends Item {
        private GatlingItem() {
            super(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC));
        }

        @Override
        public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> consumer) {
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> consumer.accept(GatlingClient.extension()));
        }

        @Override
        public void appendHoverText(ItemStack stack, Level level, List<Component> tooltip, TooltipFlag flag) {
            tooltip.add(Component.translatable("item.xgeneration.gatling.ammo", ammo(stack), GatlingFeel.MAGAZINE_SIZE));
            tooltip.add(Component.translatable("item.xgeneration.gatling.desc"));
        }

        @Override
        public void inventoryTick(ItemStack stack, Level level, Entity entity, int slotId, boolean isSelected) {
            if (level.isClientSide || !(entity instanceof ServerPlayer player)) return;
            CompoundTag tag = stack.getTag();
            if (tag == null) return;
            long end = tag.getLong(RELOAD_END_KEY);
            if (end <= 0 || level.getGameTime() < end) return;
            tag.putInt(AMMO_KEY, GatlingFeel.MAGAZINE_SIZE);
            tag.remove(RELOAD_END_KEY);
            player.getInventory().setChanged();
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.IRON_TRAPDOOR_CLOSE, SoundSource.PLAYERS, 0.6F, 1.25F);
            level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK, SoundSource.PLAYERS, 0.5F, 1.35F);
            SpinState state = STATES.get(player.getUUID());
            if (state != null) {
                state.accumulator = 0.0F;
                syncState(player, stack, state, level.getGameTime());
            }
        }
    }

    /** 服务端每刻驱动与交互拦截。 */
    public static final class GatlingEvents {
        private GatlingEvents() {
        }

        @SubscribeEvent
        public static void onPlayerTick(TickEvent.PlayerTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            if (!(event.player instanceof ServerPlayer player)) return;
            if (player.level().isClientSide) return;
            serverTick(player);
        }

        @SubscribeEvent
        public static void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
            if (isHolding(event.getEntity())) event.setCanceled(true);
        }

        @SubscribeEvent
        public static void onAttackEntity(AttackEntityEvent event) {
            if (isHolding(event.getEntity())) event.setCanceled(true);
        }

        @SubscribeEvent
        public static void onLogout(net.minecraftforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) {
                STATES.remove(player.getUUID());
                removeAdsModifier(player);
            }
        }

        @SubscribeEvent
        public static void onRespawn(net.minecraftforge.event.entity.player.PlayerEvent.PlayerRespawnEvent event) {
            if (event.getEntity() instanceof ServerPlayer player) {
                STATES.remove(player.getUUID());
                removeAdsModifier(player);
            }
        }
    }
}
