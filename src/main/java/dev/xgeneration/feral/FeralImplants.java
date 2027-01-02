package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.LogicalSide;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.ForgeRegistries;
import net.threetag.palladium.power.PowerUtil;

public final class FeralImplants {
    public static final ResourceLocation POWER = XGeneration.id("feral");
    public static final String MATERIAL = "XGenerationFeralMaterial";
    private static final TagKey<Item> INGOTS = TagKey.create(Registries.ITEM, new ResourceLocation("forge", "ingots"));
    private static final TagKey<Item> GOLD = TagKey.create(Registries.ITEM, new ResourceLocation("forge", "ingots/gold"));
    private static final TagKey<Item> EXTRAS = TagKey.create(Registries.ITEM, XGeneration.id("implant_materials"));
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_implants"), () -> "7", "7"::equals, "7"::equals);
    private static final byte FB_HOT_IGNITE = 1, FB_HOT_HIT = 2, FB_VIB_ABSORB = 3, FB_VIB_RELEASE = 4;
    private static final net.minecraft.core.particles.DustParticleOptions HOT_DUST =
        new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(1.0f, 0.36f, 0.08f), 1.25f);
    private static final net.minecraft.core.particles.DustParticleOptions VIB_DUST =
        new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.58f, 0.25f, 1.0f), 1.2f);
    private static final net.minecraft.core.particles.DustParticleOptions VIB_CYAN =
        new net.minecraft.core.particles.DustParticleOptions(new org.joml.Vector3f(0.28f, 0.88f, 1.0f), 1.05f);

    private static final java.util.Map<ServerPlayer,Rage> RAGE = new java.util.WeakHashMap<>();
    private record Rage(int end, int next) {}
    private static final java.util.Map<ServerPlayer, Charge> CHARGES = new java.util.WeakHashMap<>();
    private record Charge(float energy, int expires) {}
    private static final java.util.Map<ServerPlayer,Integer> VIBRANIUM_COOLDOWN = new java.util.WeakHashMap<>();
    public static final int CHARGE_WINDOW = 120, VIBRANIUM_LOCKOUT = 40;
    static final float CHARGE_MAX = 8f, RELEASE_MAX = 8f;
    private static final UUID FERAL_SWIM_ID = UUID.fromString("1a438c89-5200-4806-897d-097b4717c6b2");
    private static final ResourceKey<DamageType> BACKLASH =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("vibranium_backlash"));
    private static final UUID FERAL_SPEED_ID = UUID.fromString("763982d9-958e-4b71-abae-59b3cf040237");
    private static final AttributeModifier FERAL_HEALTH = new AttributeModifier(
        UUID.fromString("20197199-a43e-4850-b188-10716b35a526"), "xgeneration.feral_health", 20,
        AttributeModifier.Operation.ADDITION);
    public static final TagKey<DamageType> FERAL_RESISTED =
        TagKey.create(Registries.DAMAGE_TYPE, XGeneration.id("feral_resisted"));
    private FeralImplants() {}

    static void register() {
        CHANNEL.registerMessage(0, Visual.class, Visual::encode, Visual::decode, Visual::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, DownedStatus.class, DownedStatus::encode, DownedStatus::decode, DownedStatus::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4, QuietHealth.class, QuietHealth::encode, QuietHealth::decode, QuietHealth::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(5, ImplantFeedback.class, ImplantFeedback::encode, ImplantFeedback::decode, ImplantFeedback::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        FeralDowned.register();
        FeralClimb.register();
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener(FeralImplants::onLivingHurt);
        bus.addListener(EventPriority.LOWEST, FeralImplants::onDamage);
        bus.addListener(FeralImplants::onPlayerTick);
        bus.addListener(FeralImplants::onClone);
        bus.addListener(FeralImplants::onTracking);
        bus.addListener(FeralImplants::onLogin);
        bus.addListener(FeralImplants::onRespawn);
        bus.addListener(FeralImplants::onDimension);
    }

    public static boolean hasPower(Player p) { return PowerUtil.hasPower(p, POWER); }

    public static boolean valid(ItemStack item) {
        if (item.isEmpty()) return false;
        var id = ForgeRegistries.ITEMS.getKey(item.getItem());
        if (id == null) return false;
        if (id.getNamespace().equals("minecraft")) return item.is(Items.GOLD_INGOT) || item.is(Items.DIAMOND) || item.is(Items.NETHERITE_INGOT);
        return item.is(INGOTS) || item.is(EXTRAS)
            || item.getItem().builtInRegistryHolder().tags().anyMatch(tag ->
                tag.location().getNamespace().equals("forge") && tag.location().getPath().startsWith("ingots/"))
            || id.getPath().endsWith("_ingot")
            || id.getPath().startsWith("ingot_");
    }

    public static ResourceLocation material(Player p) {
        return read(p.getPersistentData());
    }

    /** Magnetic mass of the active player's bonded skeleton, not their stored gene sample or claw pose. */
    public static final int MAX_IMPLANT_WEIGHT = FeralWeight.MAX;
    public static int activeImplantWeight(Player p) {
        if (p == null) return 0;
        ResourceLocation id = material(p);
        if (id == null || !hasPower(p) || !ForgeRegistries.ITEMS.containsKey(id)) return 0;
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item != null && valid(item.getDefaultInstance()) ? FeralWeight.weight(id) : 0;
    }

    public static void loadSample(ServerPlayer player, CompoundTag tag) {
        set(player, read(tag));
    }

    private static ResourceLocation read(CompoundTag tag) {
        if (tag == null) return null;
        String value = tag.getString(MATERIAL);
        return value.isBlank() ? null : ResourceLocation.tryParse(value);
    }

    public static void saveSample(ItemStack cell, ResourceLocation material) {
        cell.removeTagKey(MATERIAL);
        if (material != null) cell.getOrCreateTag().putString(MATERIAL, material.toString());
    }

    static boolean implant(ServerPlayer player, ItemStack stack) {
        if (!hasPower(player) || material(player) != null || !valid(stack)) return false;
        set(player, ForgeRegistries.ITEMS.getKey(stack.getItem()));
        return true;
    }

    private static void set(ServerPlayer p, ResourceLocation id) {
        RAGE.remove(p);
        clearVibranium(p);
        if (id == null) p.getPersistentData().remove(MATERIAL);
        else p.getPersistentData().putString(MATERIAL, id.toString());
        sync(p);
    }

    private static void sync(ServerPlayer p) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new Visual(p.getUUID(), material(p), hot(p)));
    }

    private static void onClone(PlayerEvent.Clone event) {
        var id = material(event.getOriginal());
        if (id != null) event.getEntity().getPersistentData().putString(MATERIAL, id.toString());
    }
    private static void onLogin(PlayerEvent.PlayerLoggedInEvent e) { if (e.getEntity() instanceof ServerPlayer p) sync(p); }
    private static void onRespawn(PlayerEvent.PlayerRespawnEvent e) { if (e.getEntity() instanceof ServerPlayer p) sync(p); }
    private static void onDimension(PlayerEvent.PlayerChangedDimensionEvent e) {
        if (e.getEntity() instanceof ServerPlayer p) { clearVibranium(p); sync(p); }
    }
    private static void onTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer watcher && event.getTarget() instanceof ServerPlayer target)
            CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), new Visual(target.getUUID(), material(target), hot(target)));
    }

    private static boolean isGold(ResourceLocation id) {
        if (id.equals(new ResourceLocation("minecraft", "gold_ingot"))) return true;
        var item = ForgeRegistries.ITEMS.getValue(id);
        return item != null && item.builtInRegistryHolder().is(GOLD);
    }

    private static boolean adamantium(ResourceLocation id) {
        return id != null && (id.getPath().contains("adamantium") || id.getPath().contains("admantium"));
    }
    private static boolean hot(ServerPlayer p) {
        Rage rage = RAGE.get(p);
        return rage != null && p.tickCount < rage.end && adamantium(material(p));
    }
    static int rageHit(ServerPlayer p, net.minecraft.world.entity.LivingEntity target) {
        if (!adamantium(material(p))) return 0;
        Rage rage = RAGE.get(p);
        var world = p.serverLevel();
        if ((rage == null || p.tickCount >= rage.next) && p.getHealth() <= p.getMaxHealth() * .4f) {
            RAGE.put(p, new Rage(p.tickCount + 120, p.tickCount + 500));
            sync(p);
            p.displayClientMessage(ImplantChamber.message("hot_claws"), true);
            // 艾德曼热爪点燃瞬间：炽热金属轰鸣 + 炙烤嘶鸣 + 火星爆散 + 镜头热浪脉冲
            world.playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.BLAZE_SHOOT,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.78f, 0.72f);
            world.playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.FIRE_EXTINGUISH,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.55f, 1.55f);
            world.playSound(null, p.blockPosition(), FeralClawVfx.METAL_EXTEND.get(),
                net.minecraft.sounds.SoundSource.PLAYERS, 0.75f, 0.85f);
            world.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME,
                p.getX(), p.getY(.58), p.getZ(), 18, .35, .35, .35, .07);
            world.sendParticles(net.minecraft.core.particles.ParticleTypes.LAVA,
                p.getX(), p.getY(.58), p.getZ(), 6, .25, .25, .25, .05);
            world.sendParticles(HOT_DUST,
                p.getX(), p.getY(.58), p.getZ(), 14, .32, .32, .32, .05);
            sendFeedback(p, FB_HOT_IGNITE, 1.0f);
        }
        if (!hot(p)) return 0;
        target.setSecondsOnFire(3);
        // 艾德曼热爪命中：灼烧嘶鸣 + 炽热金属切入 + 火星飞溅 + 镜头/爪部顿挫
        double tx = target.getX(), ty = target.getY(.58), tz = target.getZ();
        world.playSound(null, tx, ty, tz, net.minecraft.sounds.SoundEvents.FIRE_EXTINGUISH,
            net.minecraft.sounds.SoundSource.PLAYERS, 0.62f, 1.38f + p.getRandom().nextFloat() * 0.25f);
        world.playSound(null, tx, ty, tz, FeralClawVfx.METAL_IMPACT.get(),
            net.minecraft.sounds.SoundSource.PLAYERS, 0.68f, 1.16f);
        world.playSound(null, tx, ty, tz, net.minecraft.sounds.SoundEvents.FIRECHARGE_USE,
            net.minecraft.sounds.SoundSource.PLAYERS, 0.36f, 1.32f);
        world.sendParticles(net.minecraft.core.particles.ParticleTypes.FLAME, tx, ty, tz, 10, .25, .25, .25, .08);
        world.sendParticles(net.minecraft.core.particles.ParticleTypes.LAVA, tx, ty, tz, 4, .18, .18, .18, .05);
        world.sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE, tx, ty, tz, 6, .22, .22, .22, .04);
        world.sendParticles(HOT_DUST, tx, ty, tz, 8, .24, .24, .24, .05);
        sendFeedback(p, FB_HOT_HIT, 1.0f);
        return 2;
    }
    static void tickRage(ServerPlayer p) {
        Rage rage = RAGE.get(p);
        if (rage == null) return;
        if (rage.end > 0 && p.tickCount >= rage.end) {
            RAGE.put(p, new Rage(0,rage.next));
            sync(p);
            p.serverLevel().playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.FIRE_EXTINGUISH,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.42f, 1.25f);
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE,
                p.getX(), p.getY(.55), p.getZ(), 8, .25, .25, .25, .03);
        } else if (hot(p) && FeralAbility.clawsOut(p) && p.tickCount % 5 == 0) {
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.SMALL_FLAME,
                p.getX(),p.getY(.55),p.getZ(),3,.25,.2,.25,.015);
            if (p.tickCount % 15 == 0) {
                p.serverLevel().playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.CAMPFIRE_CRACKLE,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.35f, 1.3f);
            }
        }
        if (p.tickCount >= rage.next) RAGE.remove(p);
    }
    private static final float ADAMANTIUM_WITHOUT_BLOCK_HARDNESS = 80f;

    static float meleeBonus(Player player) {
        var id = material(player);
        if (id == null || isGold(id)) return 0;
        float hardness = clawHardness(player, id);
        // Smooth progression for ores and storage blocks without letting extreme hardness values one-shot mobs.
        return Math.min(8f, (float) (Math.log1p(hardness) / Math.log(2)));
    }

    static float clawHardness(Player player, ResourceLocation material) {
        String name = material.getPath();
        if (name.endsWith("_ingot")) name = name.substring(0, name.length() - 6);
        else if (name.startsWith("ingot_")) name = name.substring(6);
        if (name.isEmpty()) return 0;

        var blocks = ForgeRegistries.BLOCKS;
        var sameModBlock = new ResourceLocation(material.getNamespace(), name + "_block");
        var block = blocks.getValue(sameModBlock);
        if (block != null) {
            float hardness = blockHardness(player, block);
            if (hardness > 0) return hardness;
        }
        var blockTags = blocks.tags();
        if (blockTags != null) {
            var storage = blockTags.getTag(TagKey.create(Registries.BLOCK,
                new ResourceLocation("forge", "storage_blocks/" + name)));
            // Honor an equivalent tagged storage block even when its registry name differs.
            double hardness = storage.stream().mapToDouble(b -> blockHardness(player, b))
                .filter(h -> h > 0).min().orElse(0);
            if (hardness > 0) return (float) hardness;
        }
        // The built-in pure alloy is an ingot only. Unknown ingots without a block get no invented bonus.
        return material.equals(XGeneration.id("adamantium_ingot")) ? ADAMANTIUM_WITHOUT_BLOCK_HARDNESS : 0;
    }

    private static float blockHardness(Player player, net.minecraft.world.level.block.Block block) {
        var state = block.defaultBlockState();
        float hardness = state.getDestroySpeed(player.level(), player.blockPosition());
        return Float.isFinite(hardness) && hardness > 0 ? hardness : 0;
    }

    private static void onLivingHurt(LivingHurtEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !hasPower(p)) return;
        var source = event.getSource();
        if (!source.is(BACKLASH) && !source.is(DamageTypeTags.IS_FIRE) && source.is(FERAL_RESISTED)) {
            event.setAmount(event.getAmount() * .80f);
        }

        var id = material(p);
        if (id == null) return;
        if (vibranium(id) && source.is(DamageTypeTags.IS_PROJECTILE)) {
            event.setAmount(event.getAmount() * .80f);
            p.serverLevel().playSound(null, p.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.65f, 1.45f);
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
                p.getX(), p.getY(.6), p.getZ(), 5, .28, .28, .28, .08);
            p.serverLevel().sendParticles(VIB_DUST,
                p.getX(), p.getY(.6), p.getZ(), 4, .25, .25, .25, .04);
        }
        if (!isGold(id)) return;
        if (source.is(DamageTypes.LAVA)) event.setAmount(event.getAmount() * 1.50f);
        else if (source.is(DamageTypeTags.IS_FIRE) || source.is(DamageTypes.HOT_FLOOR))
            event.setAmount(event.getAmount() * 1.25f);
    }

    public static boolean vibranium(ResourceLocation id) {
        return id != null && id.getPath().contains("vibranium");
    }

    private static void onDamage(LivingDamageEvent event) {
        if (!(event.getAmount() > 0)) return;
        var source = event.getSource();
        if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() instanceof ServerPlayer attacker
                && hasPower(attacker) && FeralAbility.clawsOut(attacker) && !FeralPounce.resolvingFangHit(attacker) && !FeralClawSweep.secondary(attacker,event.getEntity(),source) && vibranium(material(attacker))) {
            var charge = CHARGES.get(attacker);
            if (charge != null && attacker.tickCount < charge.expires()) {
                CHARGES.remove(attacker);
                float release=Math.min(charge.energy(),RELEASE_MAX);
                float ratio=net.minecraft.util.Mth.clamp(release/RELEASE_MAX, 0.35f, 1.0f);
                event.setAmount(event.getAmount() + release);
                var target = event.getEntity();
                var world = attacker.serverLevel();
                double tx = target.getX(), ty = target.getY(.55), tz = target.getZ();
                // 振金动能释放：音爆重击 + 紫青动能波纹 + 强力击退 + 镜头冲击反馈
                world.sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM, tx, ty, tz, 1, 0, 0, 0, 0);
                world.sendParticles(VIB_DUST, tx, ty, tz, 16, .35, .35, .35, .12);
                world.sendParticles(VIB_CYAN, tx, ty, tz, 10, .30, .30, .30, .10);
                world.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK, tx, ty, tz, 12, .28, .28, .28, .18);
                world.playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.WARDEN_SONIC_BOOM,
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.55f + 0.45f * ratio, 1.18f - 0.22f * ratio);
                world.playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 0.65f);
                world.playSound(null, target.blockPosition(), FeralClawVfx.METAL_IMPACT.get(),
                    net.minecraft.sounds.SoundSource.PLAYERS, 0.85f, 0.9f);
                double dx = attacker.getX() - tx, dz = attacker.getZ() - tz;
                if (dx * dx + dz * dz > 1.0E-4D) {
                    target.knockback(0.55D + 0.75D * ratio, dx, dz);
                    target.hurtMarked = true;
                }
                sendFeedback(attacker, FB_VIB_RELEASE, ratio);
                attacker.displayClientMessage(vibraniumMessage("release", amount(release)).withStyle(ChatFormatting.AQUA), true);
            }
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || source.is(BACKLASH)
                || source.is(DamageTypeTags.IS_FIRE) || source.is(DamageTypeTags.IS_FALL)
                || !source.is(FERAL_RESISTED) || !vibranium(material(player))
                || !hasPower(player) || FeralDowned.isDown(player)) return;
        expireVibranium(player);
        if (player.tickCount < VIBRANIUM_COOLDOWN.getOrDefault(player,0)) return;
        var existing = CHARGES.get(player);
        float stored=existing==null?0:existing.energy();
        float absorbed = vibraniumAbsorption(player.getHealth(),event.getAmount(),stored);
        if(absorbed<=0)return;
        // Only absorb what fits in the meter. A full meter is not another damage shield.
        event.setAmount(event.getAmount()-absorbed);
        var next = new Charge(Math.min(CHARGE_MAX,stored+absorbed),
            existing == null ? player.tickCount + CHARGE_WINDOW : existing.expires());
        CHARGES.put(player, next);
        // 振金动能吸收：紫青能量波纹 + 共振音调随蓄能升高 + 沉稳阻尼镜头微震
        float ratio = net.minecraft.util.Mth.clamp(next.energy() / CHARGE_MAX, 0.25f, 1.0f);
        var world = player.serverLevel();
        world.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_CLUSTER_HIT,
            net.minecraft.sounds.SoundSource.PLAYERS, 0.65f + 0.35f * ratio, 0.75f + 0.55f * ratio);
        world.playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.RESPAWN_ANCHOR_CHARGE,
            net.minecraft.sounds.SoundSource.PLAYERS, 0.32f * ratio, 1.3f + 0.4f * ratio);
        world.sendParticles(VIB_DUST, player.getX(), player.getY(.55), player.getZ(), 10, .35, .35, .35, .05);
        world.sendParticles(VIB_CYAN, player.getX(), player.getY(.55), player.getZ(), 6, .30, .30, .30, .06);
        world.sendParticles(net.minecraft.core.particles.ParticleTypes.ELECTRIC_SPARK,
            player.getX(), player.getY(.55), player.getZ(), 6, .32, .32, .32, .08);
        sendFeedback(player, FB_VIB_ABSORB, ratio);
        showCharge(player, next);
    }

    // Post-armor damage: only the part that would enter the last ten hearts is eligible.
    public static float vibraniumAbsorption(float health,float damage,float stored) {
        if (!Float.isFinite(damage) || damage<=0) return 0;
        float eligible=Math.max(0,damage-Math.max(0,health-20f));
        return Math.max(0,Math.min(CHARGE_MAX-stored,eligible*.4f));
    }

    static void clearVibranium(ServerPlayer player){
        CHARGES.remove(player);
        VIBRANIUM_COOLDOWN.remove(player);
    }

    private static void expireVibranium(ServerPlayer player){
        var charge=CHARGES.get(player);
        if(charge==null || player.tickCount<charge.expires())return;
        CHARGES.remove(player);
        int until=charge.expires()+VIBRANIUM_LOCKOUT;
        if(player.tickCount<until){
            VIBRANIUM_COOLDOWN.put(player,until);
            player.serverLevel().playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_BREAK,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.5f, 0.6f);
            player.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.SMOKE,
                player.getX(), player.getY(.55), player.getZ(), 6, .25, .25, .25, .03);
            player.displayClientMessage(vibraniumMessage("dissipated").withStyle(ChatFormatting.GRAY),true);
        }
    }

    private static void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof ServerPlayer player)) return;
        boolean active = player.isAlive() && !player.isSpectator() && hasPower(player);
        var health = player.getAttribute(Attributes.MAX_HEALTH);
        if (health != null) {
            var saved = health.getModifier(FERAL_HEALTH.getId());
            // Replace the old +6 modifier on existing saves; keep the stable UUID.
            if (saved != null && (!active || saved.getAmount() != FERAL_HEALTH.getAmount())) {
                health.removeModifier(FERAL_HEALTH);
                saved = null;
                if (!active && player.getHealth() > player.getMaxHealth()) player.setHealth(player.getMaxHealth());
            }
            // Save the attribute with the player so relogging above 20 HP never truncates their health.
            if (active && saved == null) health.addPermanentModifier(FERAL_HEALTH);
        }
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            double bonus=active?FeralWeight.bonusPercent(material(player))/100d:0;
            var old=speed.getModifier(FERAL_SPEED_ID);
            if(old!=null && (bonus==0 || Double.compare(old.getAmount(),bonus)!=0)){
                speed.removeModifier(FERAL_SPEED_ID);
                old=null;
            }
            if(bonus>0 && old==null)speed.addTransientModifier(new AttributeModifier(FERAL_SPEED_ID,
                "xgeneration.feral_speed",bonus,AttributeModifier.Operation.MULTIPLY_TOTAL));
        }
        boolean down=FeralDowned.isDown(player);
        var swim=player.getAttribute(net.minecraftforge.common.ForgeMod.SWIM_SPEED.get());
        if(swim!=null){
            double bonus=active && !down && player.isInWater() && !player.isInLava()
                ? FeralWeight.swimPercent(FeralWeight.weight(material(player)))/100d : 0;
            var old=swim.getModifier(FERAL_SWIM_ID);
            if(old!=null && Double.compare(old.getAmount(),bonus)!=0){
                swim.removeModifier(FERAL_SWIM_ID);
                old=null;
            }
            if(bonus!=0 && old==null)swim.addTransientModifier(new AttributeModifier(FERAL_SWIM_ID,
                "xgeneration.feral_swim",bonus,AttributeModifier.Operation.MULTIPLY_TOTAL));
        }
        if (!active || down || !vibranium(material(player))) { clearVibranium(player); return; }
        if(VIBRANIUM_COOLDOWN.getOrDefault(player,0)<=player.tickCount) VIBRANIUM_COOLDOWN.remove(player);
        expireVibranium(player);
        var charge = CHARGES.get(player);
        if(charge!=null && (charge.expires()-player.tickCount)%20==0)showCharge(player,charge);
    }

    private static void showCharge(ServerPlayer player, Charge charge) {
        int seconds = Math.max(1, (charge.expires() - player.tickCount + 19) / 20);
        player.displayClientMessage(vibraniumMessage("charge", amount(charge.energy()), seconds)
            .withStyle(seconds <= 2 ? ChatFormatting.RED : ChatFormatting.AQUA), true);
    }

    private static net.minecraft.network.chat.MutableComponent vibraniumMessage(String key, Object... args) {
        return Component.translatable("message.xgeneration.feral.vibranium." + key, args);
    }

    private static String amount(float value) { return String.format(java.util.Locale.ROOT, "%.1f", value); }


    static void syncDowned(ServerPlayer player, boolean down) {
        if(down) clearVibranium(player);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player), new DownedStatus(player.getUUID(), down));
    }

    static void sendDowned(ServerPlayer watcher, ServerPlayer target, boolean down) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), new DownedStatus(target.getUUID(), down));
    }

    private record DownedStatus(UUID player, boolean down) {
        void encode(FriendlyByteBuf buf) { buf.writeUUID(player); buf.writeBoolean(down); }
        static DownedStatus decode(FriendlyByteBuf buf) { return new DownedStatus(buf.readUUID(), buf.readBoolean()); }
        static void handle(DownedStatus packet, java.util.function.Supplier<NetworkEvent.Context> context) {
            var ctx = context.get();
            ctx.enqueueWork(() -> FeralDowned.syncClient(packet.player, packet.down));
            ctx.setPacketHandled(true);
        }
    }

    private static void sendFeedback(ServerPlayer player, byte kind, float intensity) {
        if (player == null || player.connection == null || player.isRemoved()) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new ImplantFeedback(kind, intensity));
    }

    private record ImplantFeedback(byte kind, float intensity) {
        void encode(FriendlyByteBuf b) { b.writeByte(kind).writeFloat(intensity); }
        static ImplantFeedback decode(FriendlyByteBuf b) { return new ImplantFeedback(b.readByte(), b.readFloat()); }
        static void handle(ImplantFeedback msg, java.util.function.Supplier<NetworkEvent.Context> context) {
            var ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT, () -> () -> {
                switch (msg.kind) {
                    case FB_HOT_IGNITE -> FeralCombatClient.hotClawIgniteFeedback();
                    case FB_HOT_HIT -> FeralCombatClient.hotClawHitFeedback();
                    case FB_VIB_ABSORB -> FeralCombatClient.vibraniumAbsorbFeedback(msg.intensity);
                    case FB_VIB_RELEASE -> FeralCombatClient.vibraniumReleaseFeedback(msg.intensity);
                }
            }));
            ctx.setPacketHandled(true);
        }
    }

    static void syncQuietHealth(ServerPlayer player,float health){
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new QuietHealth(health));
    }

    private record QuietHealth(float health) {
        void encode(FriendlyByteBuf b){b.writeFloat(health);}
        static QuietHealth decode(FriendlyByteBuf b){return new QuietHealth(b.readFloat());}
        static void handle(QuietHealth packet,java.util.function.Supplier<NetworkEvent.Context> context){
            var ctx=context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> FeralClient.syncQuietHealth(packet.health)));
            ctx.setPacketHandled(true);
        }
    }


    private record Visual(UUID player, ResourceLocation material, boolean hot) {
        void encode(FriendlyByteBuf buf) {
            buf.writeUUID(player);
            buf.writeBoolean(material != null);
            if (material != null) buf.writeResourceLocation(material);
            buf.writeBoolean(hot);
        }
        static Visual decode(FriendlyByteBuf buf) {
            return new Visual(buf.readUUID(), buf.readBoolean() ? buf.readResourceLocation() : null, buf.readBoolean());
        }
        static void handle(Visual packet, java.util.function.Supplier<NetworkEvent.Context> context) {
            var ctx = context.get();
            if (ctx.getDirection().getReceptionSide() == LogicalSide.CLIENT) {
                ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                    () -> () -> FeralClient.syncMaterial(packet.player, packet.material, packet.hot)));
            }
            ctx.setPacketHandled(true);
        }
    }
}
