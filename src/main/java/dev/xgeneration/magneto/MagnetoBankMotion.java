package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.living.LivingKnockBackEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Movement guards only for channeling the personal reserve; does not change attributes or teleport. */
@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class MagnetoBankMotion {
    private MagnetoBankMotion() {}

    static void brace(ServerPlayer p) {
        // Preserve an already-paid magnetic hover. This callback cannot start, renew or pay for flight.
        MagnetoFlightController.onBanking(p);
        p.xxa=0;
        p.zza=0;
        p.setSprinting(false);
        var v=p.getDeltaMovement();
        // A powerless / gliding player still falls. Never teleport or reset fallDistance here.
        double nextY=MagnetoFlightController.bankHovering(p)?0:Math.min(0,v.y);
        if (v.x!=0 || v.z!=0 || v.y!=nextY) p.setDeltaMovement(0,nextY,0);
    }

    /** Keep vanilla validation and looking. Hold altitude only while a previously powered flight pays for it. */
    public static ServerboundMovePlayerPacket filter(ServerPlayer p,ServerboundMovePlayerPacket packet) {
        if (!MagneticGather.bankingMovementLocked(p)) return packet;
        boolean hover=MagnetoFlightController.bankHovering(p);
        // A stale predicted landing from DESCEND shouldn't end a real paid hover after we refused its Y.
        boolean ground=hover?p.onGround():packet.isOnGround();
        if (!packet.hasPosition()) {
            if (ground==packet.isOnGround()) return packet;
            return packet.hasRotation()
                ? new ServerboundMovePlayerPacket.Rot(packet.getYRot(p.getYRot()),packet.getXRot(p.getXRot()),ground)
                : new ServerboundMovePlayerPacket.StatusOnly(ground);
        }
        double x=packet.getX(p.getX()), y=packet.getY(p.getY()), z=packet.getZ(p.getZ());
        // Never sanitize a malformed packet that vanilla would otherwise reject.
        if (!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)) return packet;
        double nextY=hover?p.getY():Math.min(y,p.getY());
        if (x==p.getX() && z==p.getZ() && y==nextY && ground==packet.isOnGround()) return packet;
        if (packet.hasRotation()) return new ServerboundMovePlayerPacket.PosRot(p.getX(),nextY,p.getZ(),
                packet.getYRot(p.getYRot()),packet.getXRot(p.getXRot()),ground);
        return new ServerboundMovePlayerPacket.Pos(p.getX(),nextY,p.getZ(),ground);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void jumped(LivingEvent.LivingJumpEvent e) {
        if (e.getEntity() instanceof ServerPlayer p && MagneticGather.bankingMovementLocked(p)) brace(p);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void hurt(LivingDamageEvent e) {
        if (e.getAmount()>0 && e.getEntity() instanceof ServerPlayer p && MagneticGather.bankingMovementLocked(p))
            MagneticGather.release(p);
    }

    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void knockback(LivingKnockBackEvent e) {
        // Release before vanilla applies the outside impulse. Do not cancel or scale it.
        if (e.getStrength()>0 && e.getEntity() instanceof ServerPlayer p && MagneticGather.bankingMovementLocked(p))
            MagneticGather.release(p);
    }
}
