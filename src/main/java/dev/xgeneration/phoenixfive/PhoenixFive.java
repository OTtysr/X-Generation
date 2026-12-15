package dev.xgeneration.phoenixfive;

import dev.xgeneration.XGeneration;
import dev.xgeneration.sentinel.MutantAlert;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeaconBlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import net.threetag.palladium.power.PowerUtil;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.List;

/**
 * Core registry for Phoenix Force & Phoenix Cyclops v2:
 *  - Exclusive non-craftable power xgeneration:phoenix_cyclops (obtained by luring & bonding Phoenix Force as Cyclops)
 *  - Cosmic Energy Core high-density lure item + Beacon activation lure
 *  - Suppressed MobEffect (-95% movement speed & unable to attack for 2s)
 */
public final class PhoenixFive {
    public static final ResourceLocation POWER_ID = XGeneration.id("phoenix_cyclops");
    public static final ResourceKey<DamageType> PHOENIX_FIRE_DAMAGE =
        ResourceKey.create(Registries.DAMAGE_TYPE, XGeneration.id("phoenix_five_fire"));

    private static final String SUPPRESS_SPEED_UUID = "9b2a17f4-51a2-49d0-a7d3-26e41c77f011";

    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, XGeneration.ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);
    private static final DeferredRegister<MobEffect> EFFECTS = DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, XGeneration.ID);

    public static final RegistryObject<MobEffect> SUPPRESSED = EFFECTS.register("suppressed", () ->
        new SuppressedEffect().addAttributeModifier(
            Attributes.MOVEMENT_SPEED,
            SUPPRESS_SPEED_UUID,
            -0.95,
            AttributeModifier.Operation.MULTIPLY_TOTAL
        ));

    public static final RegistryObject<EntityType<PhoenixForceEntity>> PHOENIX_FORCE = ENTITIES.register("phoenix_force",
        () -> EntityType.Builder.<PhoenixForceEntity>of(PhoenixForceEntity::new, MobCategory.MISC)
            .sized(3.2f, 2.2f)
            .fireImmune()
            .clientTrackingRange(16)
            .updateInterval(2)
            .build("phoenix_force"));

    public static final RegistryObject<Item> COSMIC_ENERGY_CORE = ITEMS.register("cosmic_energy_core",
        () -> new CosmicEnergyCoreItem(new Item.Properties().stacksTo(16).rarity(Rarity.EPIC).fireResistant()));

    public static final RegistryObject<Item> PHOENIX_FORCE_EGG = ITEMS.register("phoenix_force_spawn_egg",
        () -> new PhoenixForceSummonEgg(new Item.Properties().stacksTo(16).rarity(Rarity.EPIC).fireResistant()));

    private PhoenixFive() {}

    public static void init(IEventBus bus) {
        ITEMS.register(bus);
        ENTITIES.register(bus);
        EFFECTS.register(bus);
        PhoenixFiveFx.init();
        PhoenixCyclopsAbility.init(bus);
        MinecraftForge.EVENT_BUS.addListener(PhoenixFive::onRightClickBeacon);
        MinecraftForge.EVENT_BUS.addListener(PhoenixFive::onSuppressedAttack);
        MinecraftForge.EVENT_BUS.addListener(PhoenixFive::onSuppressedMobTick);
    }

    public static void fillTab(CreativeModeTab.Output out) {
        out.accept(COSMIC_ENERGY_CORE.get());
        out.accept(PHOENIX_FORCE_EGG.get());
    }

    public static boolean worn(LivingEntity entity) {
        if (entity == null) return false;
        return PowerUtil.hasPower(entity, POWER_ID) || SuperpowerUtil.getSuperpowerIds(entity).contains(POWER_ID);
    }

    public static DamageSource phoenixDamage(ServerLevel lvl, LivingEntity attacker) {
        var holder = lvl.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE).getHolderOrThrow(PHOENIX_FIRE_DAMAGE);
        return attacker != null ? new DamageSource(holder, attacker) : new DamageSource(holder);
    }

    /** Right-clicking an active Beacon with any High-Density Energy Source lures the Cosmic Phoenix Force. */
    private static void onRightClickBeacon(PlayerInteractEvent.RightClickBlock e) {
        if (e.getLevel().isClientSide || e.getHand() != InteractionHand.MAIN_HAND) return;
        if (!(e.getLevel() instanceof ServerLevel lvl) || !(e.getEntity() instanceof ServerPlayer sp)) return;
        BlockPos pos = e.getPos();
        if (!lvl.getBlockState(pos).is(Blocks.BEACON)) return;

        ItemStack stack = e.getItemStack();
        boolean validSource = stack.is(COSMIC_ENERGY_CORE.get())
            || stack.is(Items.NETHER_STAR)
            || stack.is(MutantAlert.SENTINEL_CORE.get());
        if (!validSource) return;

        boolean activeBeacon = lvl.getBlockEntity(pos) instanceof BeaconBlockEntity bbe
            && (!bbe.getBeamSections().isEmpty() || bbe.saveWithoutMetadata().getInt("Levels") > 0);
        if (!activeBeacon && !stack.is(COSMIC_ENERGY_CORE.get())) {
            sp.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.need_active_beacon"), true);
            return;
        }

        if (summonPhoenixForce(lvl, sp, Vec3.atBottomCenterOf(pos.above()))) {
            if (!sp.isCreative()) stack.shrink(1);
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.SUCCESS);
        }
    }

    /** Suppressed entities (-95% speed, unable to attack for 2s) cannot deal any melee/ranged attack! */
    private static void onSuppressedAttack(LivingAttackEvent e) {
        if (e.getSource().getEntity() instanceof LivingEntity attacker && attacker.hasEffect(SUPPRESSED.get())) {
            e.setCanceled(true);
        }
    }

    private static void onSuppressedMobTick(LivingEvent.LivingTickEvent e) {
        LivingEntity ent = e.getEntity();
        if (ent.level().isClientSide || !ent.hasEffect(SUPPRESSED.get())) return;
        if (ent instanceof Mob mob) {
            mob.setAggressive(false);
            mob.getNavigation().stop();
        }
        // Damp horizontal momentum heavily to reinforce the -95% suppression lock
        Vec3 v = ent.getDeltaMovement();
        ent.setDeltaMovement(v.x * 0.25, Math.min(v.y, 0.05), v.z * 0.25);
    }

    public static boolean summonPhoenixForce(ServerLevel lvl, ServerPlayer summoner, Vec3 anchor) {
        var existing = lvl.getEntitiesOfClass(PhoenixForceEntity.class,
            new AABB(anchor, anchor).inflate(48.0), PhoenixForceEntity::isAlive);
        if (!existing.isEmpty()) {
            summoner.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.already_here"), true);
            return false;
        }
        BlockPos top = BlockPos.containing(anchor);
        if (!lvl.canSeeSky(top) && !lvl.canSeeSky(top.above(2))) {
            summoner.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.need_sky"), true);
            return false;
        }
        PhoenixForceEntity bird = PHOENIX_FORCE.get().create(lvl);
        if (bird == null) return false;
        bird.setAnchor(anchor, summoner.getUUID());
        bird.moveTo(anchor.x, anchor.y + 11.0, anchor.z, summoner.getYRot(), 0.0f);
        lvl.addFreshEntity(bird);

        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.SUMMON_PILLAR,
            anchor, anchor.add(0.0, 28.0, 0.0), 1.4f, false);
        lvl.playSound(null, BlockPos.containing(anchor), SoundEvents.BEACON_POWER_SELECT, SoundSource.PLAYERS, 1.8f, 0.65f);
        lvl.playSound(null, BlockPos.containing(anchor), SoundEvents.ENDER_DRAGON_GROWL, SoundSource.PLAYERS, 1.0f, 1.35f);
        summoner.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.summoned"), false);
        return true;
    }

    private static final class SuppressedEffect extends MobEffect {
        SuppressedEffect() {
            super(MobEffectCategory.HARMFUL, 0xFF3A1C);
        }
    }

    public static final class CosmicEnergyCoreItem extends Item {
        public CosmicEnergyCoreItem(Properties props) {
            super(props);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level lvl, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (!lvl.isClientSide && lvl instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                Vec3 anchor = sp.position().add(sp.getLookAngle().multiply(1, 0, 1).normalize().scale(4.0));
                if (summonPhoenixForce(sl, sp, anchor)) {
                    if (!sp.isCreative()) stack.shrink(1);
                    return InteractionResultHolder.success(stack);
                }
            }
            return InteractionResultHolder.pass(stack);
        }

        @Override
        public void appendHoverText(ItemStack stack, Level lvl, List<Component> tips, TooltipFlag flag) {
            tips.add(Component.translatable("tooltip.xgeneration.cosmic_energy_core").withStyle(ChatFormatting.GOLD));
        }
    }

    public static final class PhoenixForceSummonEgg extends Item {
        public PhoenixForceSummonEgg(Properties props) {
            super(props);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(Level lvl, Player player, InteractionHand hand) {
            ItemStack stack = player.getItemInHand(hand);
            if (!lvl.isClientSide && lvl instanceof ServerLevel sl && player instanceof ServerPlayer sp) {
                Vec3 anchor = sp.position().add(sp.getLookAngle().multiply(1, 0, 1).normalize().scale(5.0));
                if (summonPhoenixForce(sl, sp, anchor)) {
                    if (!sp.isCreative()) stack.shrink(1);
                    return InteractionResultHolder.success(stack);
                }
            }
            return InteractionResultHolder.pass(stack);
        }

        @Override
        public void appendHoverText(ItemStack stack, Level lvl, List<Component> tips, TooltipFlag flag) {
            tips.add(Component.translatable("tooltip.xgeneration.phoenix_force_egg").withStyle(ChatFormatting.RED));
        }
    }
}
