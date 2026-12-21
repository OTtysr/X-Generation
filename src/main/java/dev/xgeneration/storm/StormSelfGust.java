package dev.xgeneration.storm;

import java.util.Optional;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

/** One server-approved self impulse. There is no hit scan, damage or target knockback. */
final class StormSelfGust {
    static final int MOTION_GRACE_TICKS=5;
    static final double SPEED=1.08;
    private static SimpleChannel channel;

    private StormSelfGust() {}

    static boolean canLaunch(ServerPlayer p) {
        return p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.isVehicle() && !p.isFallFlying()
                && !dev.xgeneration.magik.Magik.gripped(p) && !dev.xgeneration.nightcrawler.NightcrawlerSting.locked(p);
    }

    static Vec3 recoil(Vec3 look) { return look.normalize().scale(-SPEED); }

    static void launch(ServerPlayer p,Vec3 view) {
        Vec3 motion=recoil(view);
        p.setDeltaMovement(motion);
        p.hasImpulse=true;
        if (motion.y>0) p.setOnGround(false);
        // Update the owner once, without a teleport or a second vanilla motion update.
        if (channel!=null) channel.send(PacketDistributor.PLAYER.with(()->p),
                new Motion(p.level().dimension().location(),p.getId(),motion));

        var level=p.serverLevel();
        Vec3 origin=p.getEyePosition().add(0,-.32,0);
        StormWindFeedback.gust(p,origin,view,true);
        Vec3 end=level.clip(new ClipContext(origin,origin.add(view.scale(7)),ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,p)).getLocation();
        StormRightFx.emitGust(p,origin,view,(float)origin.distanceTo(end),false);
    }

    static void register(SimpleChannel shared) {
        channel=shared;
        shared.registerMessage(5,Motion.class,Motion::encode,Motion::decode,(msg,context)-> {
            var ctx=context.get();
            if (msg.valid()) ctx.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->StormControls.acceptSelfGust(msg.dimension,msg.player,msg.velocity)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    private record Motion(ResourceLocation dimension,int player,Vec3 velocity) {
        private static void encode(Motion msg,FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.dimension);
            buf.writeVarInt(msg.player);
            buf.writeFloat((float)msg.velocity.x);
            buf.writeFloat((float)msg.velocity.y);
            buf.writeFloat((float)msg.velocity.z);
        }

        private static Motion decode(FriendlyByteBuf buf) {
            return new Motion(buf.readResourceLocation(),buf.readVarInt(),
                    new Vec3(buf.readFloat(),buf.readFloat(),buf.readFloat()));
        }

        private boolean valid() {
            double speedSquared=velocity.lengthSqr();
            return player>=0 && speedSquared>0 && speedSquared<=(SPEED+.01)*(SPEED+.01);
        }
    }
}
