package dev.xgeneration.weapon;

import dev.xgeneration.XGeneration;
import dev.xgeneration.deadpool.Deadpool;
import dev.xgeneration.feral.FeralImplants;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class KatanaVibration {
    private static final String ENERGY = "xgeneration.katana_energy";
    private static final String UNTIL = "xgeneration.katana_until";

    private KatanaVibration() {}

    private static boolean vibranium(ItemStack stack) {
        return DeadpoolKatana.isKatana(stack)
            && FeralImplants.vibranium(ForgeRegistries.ITEMS.getKey(KatanaForge.material(stack)));
    }

    public static float charge(ItemStack stack, long now) {
        var tag = stack.getTag();
        if (tag == null || now >= tag.getLong(UNTIL) || !vibranium(stack)) return 0;
        return Math.max(0f, Math.min(8f, tag.getFloat(ENERGY)));
    }

    // Resolve before the limb system absorbs the remaining damage.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onHurt(LivingHurtEvent event) {
        if (event.getEntity().level().isClientSide || event.getAmount() <= 0) return;
        var source = event.getSource();
        if (source.is(DamageTypes.PLAYER_ATTACK) && source.getDirectEntity() instanceof ServerPlayer attacker
                && !DeadpoolKatana.canUseCombo(attacker)) {
            float bonus = charge(attacker.getMainHandItem(), attacker.level().getGameTime());
            if (bonus > 0 && event.getAmount() < 15f) event.setAmount(Math.min(15f, event.getAmount() + bonus));
        }
        if (!(event.getEntity() instanceof ServerPlayer player) || player.isCreative() || player.isSpectator()
                || Deadpool.isDowned(player) || !source.is(FeralImplants.FERAL_RESISTED)
                || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY) || source.is(DamageTypeTags.IS_FIRE)
                || source.is(DamageTypeTags.IS_FALL)) return;
        ItemStack sword = player.getMainHandItem();
        if (!vibranium(sword)) {
            sword = player.getOffhandItem();
            if (!vibranium(sword)) return;
        }
        long now = player.level().getGameTime();
        float stored = charge(sword, now);
        var tag = sword.getOrCreateTag();
        if (stored == 0 && tag.contains(UNTIL) && now < tag.getLong(UNTIL) + FeralImplants.VIBRANIUM_LOCKOUT) return;
        float absorbed = FeralImplants.vibraniumAbsorption(player.getHealth(), event.getAmount(), stored);
        if (absorbed <= 0) return;
        event.setAmount(event.getAmount() - absorbed);
        if (stored == 0) tag.putLong(UNTIL, now + FeralImplants.CHARGE_WINDOW);
        tag.putFloat(ENERGY, stored + absorbed);
        player.serverLevel().sendParticles(ParticleTypes.ELECTRIC_SPARK, player.getX(), player.getY(.6),
            player.getZ(), 6, .3, .2, .3, .04);
    }

    public static void hit(ServerPlayer player, InteractionHand hand, ItemStack sword, LivingEntity target) {
        float stored = charge(sword, player.level().getGameTime());
        if (stored > 0) {
            sword.removeTagKey(ENERGY);
            sword.removeTagKey(UNTIL);
            player.serverLevel().sendParticles(ParticleTypes.SONIC_BOOM, target.getX(), target.getY(.55),
                target.getZ(), 1, 0, 0, 0, 0);
            player.serverLevel().playSound(null, target.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME,
                SoundSource.PLAYERS, 1f, .7f);
        }
        sword.hurtAndBreak(DeadpoolKatanaFeel.hitWear(stored), player, p -> p.broadcastBreakEvent(hand));
    }
}
