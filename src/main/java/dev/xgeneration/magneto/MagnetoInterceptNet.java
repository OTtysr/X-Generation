package dev.xgeneration.magneto;

import dev.xgeneration.XGeneration;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

/** Only an input edge crosses the wire; aim, ammunition and timing are server owned. */
public final class MagnetoInterceptNet {
    private static final String VERSION = "10";
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("magneto_intercept_input"), () -> VERSION, VERSION::equals, VERSION::equals);

    private MagnetoInterceptNet() {}

    static void register() {
        // The packet ID is the entire action; never accept requested mass, hit, shield shape or aim.
        var toServer=Optional.of(NetworkDirection.PLAY_TO_SERVER);
        CHANNEL.registerMessage(28,SelectVolley.class,(m,b)->{},b->new SelectVolley(),(m,s)->block(s,MagnetoPreview::armVolleySelection),toServer);
        CHANNEL.registerMessage(29,CrouchUse.class,(m,b)->{},b->new CrouchUse(),(m,s)->block(s,MagnetoPreview::orbitFromInput),toServer);
        CHANNEL.registerMessage(13, CountUp.class, (m,b)->{}, b->new CountUp(), (m,s)->block(s,p->MagnetoBlockControl.adjustCount(p,1)),toServer);
        CHANNEL.registerMessage(14, CountDown.class, (m,b)->{}, b->new CountDown(), (m,s)->block(s,p->MagnetoBlockControl.adjustCount(p,-1)),toServer);
        CHANNEL.registerMessage(15, Farther.class, (m,b)->{}, b->new Farther(), (m,s)->block(s,p->MagnetoBlockControl.adjustDistance(p,1)),toServer);
        CHANNEL.registerMessage(16, Nearer.class, (m,b)->{}, b->new Nearer(), (m,s)->block(s,p->MagnetoBlockControl.adjustDistance(p,-1)),toServer);
        CHANNEL.registerMessage(17, Lift.class, (m,b)->{}, b->new Lift(), (m,s)->block(s,p->decision(p,MagnetoBlockControl.grab(p))),toServer);
        CHANNEL.registerMessage(18, Hurl.class, (m,b)->{}, b->new Hurl(), (m,s)->block(s,p->decision(p,MagnetoBlockControl.fire(p))),toServer);
        CHANNEL.registerMessage(19, SetDown.class, (m,b)->{}, b->new SetDown(), (m,s)->block(s,p->decision(p,MagnetoBlockControl.release(p))),toServer);
        CHANNEL.registerMessage(24, NextShape.class,(m,b)->{}, b->new NextShape(),(m,s)->block(s,p->MagnetoBlockControl.adjustShape(p,1)),toServer);
        CHANNEL.registerMessage(25, PreviousShape.class,(m,b)->{}, b->new PreviousShape(),(m,s)->block(s,p->MagnetoBlockControl.adjustShape(p,-1)),toServer);
        CHANNEL.registerMessage(26, SizeSelecting.class,(m,b)->{}, b->new SizeSelecting(),(m,s)->block(s,p->MagnetoBlockControl.sizePreview(p,true)),toServer);
        CHANNEL.registerMessage(27, EndSizeSelect.class,(m,b)->{}, b->new EndSizeSelect(),(m,s)->block(s,p->MagnetoBlockControl.sizePreview(p,false)),toServer);
        CHANNEL.registerMessage(21, ArmThrow.class, (m,b)->{}, b->new ArmThrow(), (m,s)->block(s,p->decision(p,MagnetoBlockControl.beginCharge(p))),toServer);
        CHANNEL.registerMessage(22, SustainThrow.class, (m,b)->{}, b->new SustainThrow(), (m,s)->block(s,MagnetoBlockControl::keepCharge),toServer);
        CHANNEL.registerMessage(23, AbortThrow.class, (m,b)->{}, b->new AbortThrow(), (m,s)->block(s,MagnetoBlockControl::abortCharge),toServer);
        CHANNEL.registerMessage(20,BlockRejected.class,(m,b)->{b.writeResourceLocation(m.dimension());b.writeVarInt(m.id());},
            b->new BlockRejected(b.readResourceLocation(),b.readVarInt()),(m,s)->{
                var ctx=s.get();
                ctx.enqueueWork(()->net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(net.minecraftforge.api.distmarker.Dist.CLIENT,
                    ()->()->dev.xgeneration.magneto.client.MagnetoBlockControlInput.rejected(m.dimension(),m.id())));
                ctx.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(10, SpreadSpikes.class,(m,b)->{},b->new SpreadSpikes(),(m,s)->gatherEdge(s,3),toServer);
        CHANNEL.registerMessage(11, RejoinBall.class,(m,b)->{},b->new RejoinBall(),(m,s)->gatherEdge(s,4),toServer);
        CHANNEL.registerMessage(12, LaunchSpikes.class,(m,b)->{},b->new LaunchSpikes(),(m,s)->gatherEdge(s,5),toServer);
        CHANNEL.registerMessage(7, ChargeStart.class,(m,b)->{},b->new ChargeStart(),(m,s)->charge(s,true),toServer);
        CHANNEL.registerMessage(8, ChargeKeepAlive.class,(m,b)->{},b->new ChargeKeepAlive(),(m,s)->charge(s,true),toServer);
        CHANNEL.registerMessage(9, ChargeStop.class,(m,b)->{},b->new ChargeStop(),(m,s)->charge(s,false),toServer);
        CHANNEL.registerMessage(6, Retrieve.class,(m,b)->{},b->new Retrieve(),
            (m,s)->{
                var ctx=s.get();
                var player=ctx.getSender();
                if(player!=null)ctx.enqueueWork(()->MagnetoPreview.retrieveFromInput(player));
                ctx.setPacketHandled(true);
            },toServer);
        CHANNEL.registerMessage(3, Deploy.class,(m,b)->{},b->new Deploy(),
            (m,s)->gatherEdge(s,0),toServer);
        CHANNEL.registerMessage(4, Restore.class,(m,b)->{},b->new Restore(),
            (m,s)->gatherEdge(s,1),toServer);
        CHANNEL.registerMessage(5, Launch.class,(m,b)->{},b->new Launch(),
            (m,s)->gatherEdge(s,2),toServer);
        CHANNEL.registerMessage(0, Fire.class, Fire::encode, Fire::decode, Fire::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Suspend.class, Suspend::encode, Suspend::decode, Suspend::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2, Resume.class, Resume::encode, Resume::decode, Resume::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }

    private static final java.util.Map<net.minecraft.server.level.ServerPlayer,Integer> LAST_BLOCK_REJECTION=new java.util.WeakHashMap<>();
    /** A denial disarms prediction but never triggers an action. Bound replies to one per server tick. */
    private static void decision(net.minecraft.server.level.ServerPlayer p,boolean ok) {
        if(!ok && p.connection!=null && !java.util.Objects.equals(LAST_BLOCK_REJECTION.put(p,p.tickCount),p.tickCount))
            CHANNEL.send(net.minecraftforge.network.PacketDistributor.PLAYER.with(()->p),
                new BlockRejected(p.level().dimension().location(),p.getId()));
    }
    private record BlockRejected(net.minecraft.resources.ResourceLocation dimension, int id) {}
    private record NextShape() {}
    private record PreviousShape() {}
    private record SizeSelecting() {}
    private record EndSizeSelect() {}
    public static void changeBlockShape(int step) {
        if(step==1) CHANNEL.sendToServer(new NextShape());
        if(step==-1) CHANNEL.sendToServer(new PreviousShape());
    }
    // Snapshots/selection, not sprinting movement. Holding the configured Sprint key while stationary is valid.
    public static void selectingSize(boolean selecting) {
        if(selecting) CHANNEL.sendToServer(new SizeSelecting());
        else CHANNEL.sendToServer(new EndSizeSelect());
    }
    private record CountUp() {}
    private record CountDown() {}
    private record Farther() {}
    private record Nearer() {}
    private record Lift() {}
    private record Hurl() {}
    private record ArmThrow() {}
    private record SustainThrow() {}
    private record AbortThrow() {}
    private record SetDown() {}

    // A detent is a unit intent, never an arbitrary requested count, position or distance.
    public static void changeBlockCount(int step) {
        if(step==1) CHANNEL.sendToServer(new CountUp());
        if(step==-1) CHANNEL.sendToServer(new CountDown());
    }
    public static void changeBlockDistance(int step) {
        if(step==1) CHANNEL.sendToServer(new Farther());
        if(step==-1) CHANNEL.sendToServer(new Nearer());
    }
    public static void liftBlocks(){CHANNEL.sendToServer(new Lift());}
    public static void startBlockThrow(){CHANNEL.sendToServer(new ArmThrow());}
    public static void sustainBlockThrow(){CHANNEL.sendToServer(new SustainThrow());}
    public static void abortBlockThrow(){CHANNEL.sendToServer(new AbortThrow());}
    public static void throwBlocks(){CHANNEL.sendToServer(new Hurl());}
    public static void returnBlocks(){CHANNEL.sendToServer(new SetDown());}

    private static void block(Supplier<NetworkEvent.Context> source,
                              java.util.function.Consumer<net.minecraft.server.level.ServerPlayer> action) {
        var ctx=source.get();
        var actor=ctx.getSender();
        if(actor!=null) ctx.enqueueWork(()->action.accept(actor));
        ctx.setPacketHandled(true);
    }

    private record SelectVolley() {}
    private record CrouchUse() {}
    public static void selectVolleyMode(){CHANNEL.sendToServer(new SelectVolley());}
    public static void sendOrbit(){CHANNEL.sendToServer(new CrouchUse());}
    private record Retrieve() {}
    public static void sendRetrieve(){CHANNEL.sendToServer(new Retrieve());}

    private record ChargeStart() {}
    private record ChargeKeepAlive() {}
    private record ChargeStop() {}
    public static void startOrbCharge(){CHANNEL.sendToServer(new ChargeStart());}
    public static void keepOrbCharge(){CHANNEL.sendToServer(new ChargeKeepAlive());}
    public static void stopOrbCharge(){CHANNEL.sendToServer(new ChargeStop());}

    private static void charge(Supplier<NetworkEvent.Context> source,boolean down) {
        var ctx=source.get();
        var player=ctx.getSender();
        if(player!=null)ctx.enqueueWork(()->MagnetoPreview.gatherChargeFromInput(player,down));
        ctx.setPacketHandled(true);
    }
    private record SpreadSpikes() {}
    private record RejoinBall() {}
    private record LaunchSpikes() {}
    public static void spreadGatherSpikes(){CHANNEL.sendToServer(new SpreadSpikes());}
    public static void rejoinGatherBall(){CHANNEL.sendToServer(new RejoinBall());}
    public static void launchGatherSpikes(){CHANNEL.sendToServer(new LaunchSpikes());}

    private record Deploy() {}
    private record Restore() {}
    private record Launch() {}

    public static void deployGatherShield(){CHANNEL.sendToServer(new Deploy());}
    public static void restoreGatherBall(){CHANNEL.sendToServer(new Restore());}
    public static void launchGatherBall(){CHANNEL.sendToServer(new Launch());}

    private static void gatherEdge(Supplier<NetworkEvent.Context> source,int edge) {
        var context=source.get();
        var player=context.getSender();
        if(player!=null)context.enqueueWork(()->MagnetoPreview.gatherActionFromInput(player,edge));
        context.setPacketHandled(true);
    }

    public static void sendFire() {
        CHANNEL.sendToServer(new Fire());
    }

    public static void sendSuspend() {
        CHANNEL.sendToServer(new Suspend());
    }

    public static void sendResume() {
        CHANNEL.sendToServer(new Resume());
    }

    private record Suspend() {
        private void encode(FriendlyByteBuf ignored) {}
        private static Suspend decode(FriendlyByteBuf ignored) { return new Suspend(); }

        private void handle(Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            var player = context.getSender();
            if (player != null) context.enqueueWork(() -> MagnetoPreview.suspendFromInput(player));
            context.setPacketHandled(true);
        }
    }

    private record Resume() {
        private void encode(FriendlyByteBuf ignored) {}
        private static Resume decode(FriendlyByteBuf ignored) { return new Resume(); }

        private void handle(Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            var player = context.getSender();
            if (player != null) context.enqueueWork(() -> MagnetoPreview.resumeFromInput(player));
            context.setPacketHandled(true);
        }
    }

    private record Fire() {
        private void encode(FriendlyByteBuf ignored) {}
        private static Fire decode(FriendlyByteBuf ignored) { return new Fire(); }

        private void handle(Supplier<NetworkEvent.Context> supplier) {
            NetworkEvent.Context context = supplier.get();
            var player = context.getSender();
            if (player != null) context.enqueueWork(() -> MagnetoPreview.fireFromInput(player));
            context.setPacketHandled(true);
        }
    }
}
