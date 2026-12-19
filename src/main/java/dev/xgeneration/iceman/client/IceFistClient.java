package dev.xgeneration.iceman.client;

import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.Iceman;
import dev.xgeneration.mixin.VanillaHandInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.animal.horse.AbstractHorse;
import net.minecraft.world.entity.npc.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.level.block.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Only the human form claims an empty-handed crouch-use press for charging the right fist. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class IceFistClient {
    private static LocalPlayer local;
    private static boolean claimed;
    private static int sprintSyncTick = Integer.MIN_VALUE;

    private IceFistClient() {}

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        var mc = Minecraft.getInstance();
        updatePlayer(mc.player);
        if (mc.screen != null || !mc.options.keyUse.isDown()) claimed = false;
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void use(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isUseItem() || event.isCanceled()) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        updatePlayer(player);
        if (player == null || mc.level == null || mc.screen != null || mc.getConnection() == null
            || !player.isAlive() || player.isSpectator() || player.isPassenger() || player.isUsingItem()
            || !mc.options.keyShift.isDown() || !Iceman.powered(player) || Iceman.iceForm(player)
            || !player.getMainHandItem().isEmpty()) return;
        InteractionHand rightSlot = player.getMainArm() == HumanoidArm.RIGHT
            ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        // Leave off-hand items alone: arbitrary items can implement their own right-click action.
        if (!player.getItemInHand(rightSlot).isEmpty() || !player.getOffhandItem().isEmpty()
            || prefersVanillaInteraction(mc)) return;
        if (!claimed && IceStatus.clientIcedFist(player)) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!claimed) {
            claimed = true;
            IceStatus.sendFistCharge();
        }
    }

    private static void updatePlayer(LocalPlayer player) {
        if (local == player) return;
        local = player;
        claimed = false;
        sprintSyncTick = Integer.MIN_VALUE;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void sprintAttack(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack() || event.isCanceled() || event.getHand() != InteractionHand.MAIN_HAND) return;
        var mc = Minecraft.getInstance();
        var player = mc.player;
        var connection = mc.getConnection();
        if (player == null || connection == null || mc.screen != null || !player.isAlive() || player.isSpectator()
            || !player.isSprinting() || !mc.options.keyUp.isDown() || !player.input.hasForwardImpulse()
            || mc.options.keyShift.isDown() || player.isShiftKeyDown() || player.isPassenger()
            || player.isFallFlying() || player.getAbilities().flying || player.isUsingItem()
            || !player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty()
            || !Iceman.powered(player) || !IceStatus.clientIcedFist(player)) return;
        if (!(mc.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof LivingEntity target)
            || target == player || !target.isAlive() || target.isSpectator() || player.isAlliedTo(target)
            || (target instanceof Player other && !player.canHarmPlayer(other))) return;
        updatePlayer(player);
        if (sprintSyncTick == player.tickCount) return;
        sprintSyncTick = player.tickCount;
        // A successful server hit clears sprint; the local mob prediction need not.
        // Reassert the player's real sprint before vanilla queues this normal attack.
        connection.send(new ServerboundPlayerCommandPacket(player, ServerboundPlayerCommandPacket.Action.START_SPRINTING));
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public static void showRightOffHand(RenderHandEvent event) {
        // Vanilla normally hides the empty secondary hand. Left-handed players'
        // literal right fist is secondary, so draw that original arm explicitly.
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (event.isCanceled() || event.getHand() != InteractionHand.OFF_HAND || !event.getItemStack().isEmpty()
            || player == null || player.isInvisible() || player.getMainArm() != HumanoidArm.LEFT
            || !IceStatus.clientIcedFist(player)) return;
        var pose = event.getPoseStack();
        pose.pushPose();
        try {
            var invoker = (VanillaHandInvoker) mc.getEntityRenderDispatcher().getItemInHandRenderer();
            invoker.xgeneration$renderPlayerArm(pose, event.getMultiBufferSource(), event.getPackedLight(),
                event.getEquipProgress(), event.getSwingProgress(), HumanoidArm.RIGHT);
            event.setCanceled(true);
        } finally {
            pose.popPose();
        }
    }

    private static boolean prefersVanillaInteraction(Minecraft mc) {
        if (mc.hitResult instanceof EntityHitResult hit) {
            return !(hit.getEntity() instanceof Mob) || hit.getEntity() instanceof AbstractVillager
                || hit.getEntity() instanceof AbstractHorse;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        var state = mc.level.getBlockState(hit.getBlockPos());
        var b = state.getBlock();
        return state.hasBlockEntity() || b instanceof DoorBlock || b instanceof TrapDoorBlock
            || b instanceof FenceGateBlock || b instanceof ButtonBlock || b instanceof LeverBlock
            || b instanceof CraftingTableBlock || b instanceof AnvilBlock || b instanceof BedBlock
            || b instanceof CakeBlock || b instanceof NoteBlock || b instanceof FlowerPotBlock
            || b instanceof SweetBerryBushBlock || b == Blocks.CAVE_VINES || b == Blocks.CAVE_VINES_PLANT;
    }
}
