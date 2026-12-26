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
        XGeneration.id("feral_implants"), () -> "6", "6"::equals, "6"::equals);

    private static final java.util.Map<ServerPlayer,Rage> RAGE = new java.util.WeakHashMap<>();
    private record Rage(int end, int next) {}
    private static final java.util.Map<ServerPlayer, Charge> CHARGES = new java.util.WeakHashMap<>();
    private record Charge(float energy, int expires) {}
    private static final java.util.Map<ServerPlayer,Integer> VIBRANIUM_COOLDOWN = new java.util.WeakHashMap<>();
    static final int CHARGE_WINDOW = 120, VIBRANIUM_LOCKOUT = 40;
    static final float CHARGE_MAX = 8f, RELEASE_MAX = 8f;
    private static final UUID FERAL_SWIM_ID = UUID.fromString("1a438c89-5200-4806-897d-097b4717c6b2");
    private static final ResourceKey<DamageType> BACKLASH =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("vibranium_backlash"));
    private static final UUID FERAL_SPEED_ID = UUID.fromString("763982d9-958e-4b71-abae-59b3cf040237");
    private static final AttributeModifier FERAL_HEALTH = new AttributeModifier(
        UUID.fromString("20197199-a43e-4850-b188-10716b35a526"), "xgeneration.feral_health", 20,
        AttributeModifier.Operation.ADDITION);
    private static final TagKey<DamageType> FERAL_RESISTED =
        TagKey.create(Registries.DAMAGE_TYPE, XGeneration.id("feral_resisted"));
    private FeralImplants() {}

    static void register() {
        CHANNEL.registerMessage(0, Visual.class, Visual::encode, Visual::decode, Visual::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, RecoveryStatus.class, RecoveryStatus::encode, RecoveryStatus::decode, RecoveryStatus::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, DownedStatus.class, DownedStatus::encode, DownedStatus::decode, DownedStatus::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3, BurnStatus.class, BurnStatus::encode, BurnStatus::decode, BurnStatus::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4, QuietHealth.class, QuietHealth::encode, QuietHealth::decode, QuietHealth::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(5, ImpactStatus.class, ImpactStatus::encode, ImpactStatus::decode, ImpactStatus::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        FeralImpact.register();
        FeralDowned.register();
        FeralBurn.register();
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
        if ((rage == null || p.tickCount >= rage.next) && p.getHealth() <= p.getMaxHealth() * .4f) {
            RAGE.put(p, new Rage(p.tickCount + 120, p.tickCount + 500));
            sync(p);
            p.displayClientMessage(ImplantChamber.message("hot_claws"), true);
        }
        if (!hot(p)) return 0;
        target.setSecondsOnFire(3);
        return 2;
    }
    static void tickRage(ServerPlayer p) {
        Rage rage = RAGE.get(p);
        if (rage == null) return;
        if (rage.end > 0 && p.tickCount >= rage.end) {
            RAGE.put(p, new Rage(0,rage.next));
            sync(p);
        } else if (hot(p) && FeralAbility.clawsOut(p) && p.tickCount % 5 == 0) {
            p.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.SMALL_FLAME,
                p.getX(),p.getY(.55),p.getZ(),3,.25,.2,.25,.015);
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
        }
        if (!isGold(id)) return;
        if (source.is(DamageTypes.LAVA)) event.setAmount(event.getAmount() * 1.50f);
        else if (source.is(DamageTypeTags.IS_FIRE) || source.is(DamageTypes.HOT_FLOOR))
            event.setAmount(event.getAmount() * 1.25f);
    }

    static boolean vibranium(ResourceLocation id) {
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
                event.setAmount(event.getAmount() + release);
                var target = event.getEntity();
                attacker.serverLevel().sendParticles(net.minecraft.core.particles.ParticleTypes.SONIC_BOOM,
                    target.getX(), target.getY(.55), target.getZ(), 1, 0, 0, 0, 0);
                attacker.serverLevel().playSound(null, target.blockPosition(), net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,
                    net.minecraft.sounds.SoundSource.PLAYERS, 1f, .7f);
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
        showCharge(player, next);
    }

    // Post-armor damage: only the part that would enter the last ten hearts is eligible.
    static float vibraniumAbsorption(float health,float damage,float stored) {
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

    static void syncRecovery(ServerPlayer player,int energy,boolean healing) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new RecoveryStatus(energy,healing));
    }

    static void syncDowned(ServerPlayer player, boolean down) {
        if(down) clearVibranium(player);
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> player), new DownedStatus(player.getUUID(), down));
    }

    static void sendDowned(ServerPlayer watcher, ServerPlayer target, boolean down) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), new DownedStatus(target.getUUID(), down));
    }

    static void syncBurn(ServerPlayer p, int heat, boolean impact) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p), new BurnStatus(p.getUUID(),heat,impact));
    }

    static void sendBurn(ServerPlayer watcher, ServerPlayer p, int heat) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher), new BurnStatus(p.getUUID(),heat,false));
    }

    private record BurnStatus(UUID player, int heat, boolean impact) {
        void encode(FriendlyByteBuf b) { b.writeUUID(player); b.writeByte(heat); b.writeBoolean(impact); }
        static BurnStatus decode(FriendlyByteBuf b) { return new BurnStatus(b.readUUID(),b.readUnsignedByte(),b.readBoolean()); }
        static void handle(BurnStatus m, java.util.function.Supplier<NetworkEvent.Context> supplier) {
            var context=supplier.get();
            context.enqueueWork(() -> FeralBurn.receive(m.player,m.heat,m.impact));
            context.setPacketHandled(true);
        }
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

    static void syncQuietHealth(ServerPlayer player,float health){
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),new QuietHealth(health));
    }

    static void syncImpact(ServerPlayer p,float fall){
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),new ImpactStatus(p.getUUID(),fall));
    }

    static void sendImpact(ServerPlayer watcher,ServerPlayer p,float fall){
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> watcher),new ImpactStatus(p.getUUID(),fall));
    }

    private record ImpactStatus(UUID player,float fall){
        void encode(FriendlyByteBuf b){b.writeUUID(player);b.writeFloat(fall);}
        static ImpactStatus decode(FriendlyByteBuf b){return new ImpactStatus(b.readUUID(),b.readFloat());}
        static void handle(ImpactStatus packet,java.util.function.Supplier<NetworkEvent.Context> context){
            var ctx=context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> FeralImpact.syncClient(packet.player,packet.fall)));
            ctx.setPacketHandled(true);
        }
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

    private record RecoveryStatus(int energy,boolean healing) {
        void encode(FriendlyByteBuf buf){buf.writeByte(energy+1);buf.writeBoolean(healing);}
        static RecoveryStatus decode(FriendlyByteBuf buf){return new RecoveryStatus(buf.readUnsignedByte()-1,buf.readBoolean());}
        static void handle(RecoveryStatus packet,java.util.function.Supplier<NetworkEvent.Context> context){
            var ctx=context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> FeralClient.syncRecovery(packet.energy,packet.healing)));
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
