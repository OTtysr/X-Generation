package dev.xgeneration.beast;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class BeastWallKick {
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("beast_kick"), () -> "1", "1"::equals, "1"::equals);
    private static final Map<Player, Integer> SERVER_LOCK = new WeakHashMap<>();
    private static final Map<Player, Integer> CLIENT_LOCK = new WeakHashMap<>();
    private record Kick() {}
    private record Motion(int entityId,long start,boolean sweep) {}

    static void pose(ServerPlayer p,boolean sweep){
        CHANNEL.send(net.minecraftforge.network.PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Motion(p.getId(),p.serverLevel().getGameTime(),sweep));
    }

    private BeastWallKick() {}

    public static void register() {
        CHANNEL.registerMessage(0, Kick.class, (message, buffer) -> {}, buffer -> new Kick(),
            (message, context) -> {
                var ctx = context.get();
                ctx.enqueueWork(() -> kick(ctx.getSender()));
                ctx.setPacketHandled(true);
            }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1,Motion.class,(m,b)->{
            b.writeVarInt(m.entityId());b.writeLong(m.start());b.writeBoolean(m.sweep());
        },b->new Motion(b.readVarInt(),b.readLong(),b.readBoolean()),(m,context)->{
            var ctx=context.get();
            ctx.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Input.pose(m)));
            ctx.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    // Temporarily disable the climbable speed clamp while pushing off.
    public static boolean releasing(Player player) {
        var lock = player.level().isClientSide ? CLIENT_LOCK : SERVER_LOCK;
        Integer until = lock.get(player);
        if (until == null) return false;
        if (player.tickCount < until) return true;
        lock.remove(player);
        return false;
    }

    private static void kick(ServerPlayer p) {
        if (p == null || releasing(p) || !Beast.canClimb(p)) return;
        SERVER_LOCK.put(p, p.tickCount + 8);
        // Reverse the same horizontal probe that confirmed contact, including corners.
        Vec3 away = Vec3.directionFromRotation(0, p.getYRot()).scale(-.68);
        p.setDeltaMovement(away.add(0, .58, 0));
        p.hurtMarked = true;
        p.fallDistance = 0;
        p.serverLevel().playSound(null, p.blockPosition(), SoundEvents.PLAYER_ATTACK_SWEEP,
            SoundSource.PLAYERS, .45f, 1.35f);
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
    public static final class Input {
        private static boolean held, airborne;
        private static void pose(Motion m){
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=null) BeastActionPose.start(level.getEntity(m.entityId()),m.start(),m.sweep());
        }

        @SubscribeEvent
        public static void onTick(TickEvent.ClientTickEvent event) {
            if (event.phase != TickEvent.Phase.END) return;
            var mc = net.minecraft.client.Minecraft.getInstance();
            boolean jump = mc.options.keyJump.isDown();
            boolean pressed = jump && !held;
            held = jump;
            var p = mc.player;
            boolean wasAirborne=airborne;
            airborne=p!=null&&!p.onGround();
            if (!pressed || !wasAirborne || mc.screen != null || mc.isPaused() || p == null ||
                releasing(p) || !Beast.canClimb(p)) return;
            CLIENT_LOCK.put(p, p.tickCount + 8);
            CHANNEL.sendToServer(new Kick());
        }
    }
}
