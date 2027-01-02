package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraft.sounds.SoundSource;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class FeralClawVfx {
    private record Swing(long tick, boolean right) {}
    private static final Map<ServerPlayer,Swing> LAST = new WeakHashMap<>();
    private record SprintSample(net.minecraft.server.level.ServerLevel level,double x,double z,long tick,long movedAt) {}
    private static final Map<ServerPlayer,SprintSample> SPRINT = new WeakHashMap<>();
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
        XGeneration.id("feral_claw_vfx"), ()->"9", "9"::equals, "9"::equals);

    private FeralClawVfx() {}

    private static final DeferredRegister<SoundEvent> SOUNDS =
        DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, XGeneration.ID);
    private static final Supplier<SoundEvent> METAL_SWIPE = sound("feral.metal_swipe");
    static final Supplier<SoundEvent> METAL_EXTEND = sound("feral.metal_extend");
    static final Supplier<SoundEvent> METAL_RETRACT = sound("feral.metal_retract");
    static final Supplier<SoundEvent> METAL_SPIN = sound("feral.metal_spin");
    static final Supplier<SoundEvent> METAL_POUNCE = sound("feral.metal_pounce");
    static final Supplier<SoundEvent> METAL_IMPACT = sound("feral.metal_impact");

    private static Supplier<SoundEvent> sound(String name) {
        return SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(XGeneration.id(name)));
    }

    static void register(net.minecraftforge.eventbus.api.IEventBus bus) {
        SOUNDS.register(bus);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.addListener(FeralClawVfx::sampleSprint);
        CHANNEL.registerMessage(0, Request.class, (m,b)->{}, b->new Request(), Request::handle,
            Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(1, Slash.class, Slash::encode, Slash::decode, Slash::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(2, Recovery.class, Recovery::encode, Recovery::decode, Recovery::handle,
            Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    public static void syncRecovery(ServerPlayer owner, boolean waiting) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->owner), new Recovery(owner.getId(),waiting));
    }

    private record Recovery(int player, boolean waiting) {
        void encode(FriendlyByteBuf b){b.writeVarInt(player);b.writeBoolean(waiting);}
        static Recovery decode(FriendlyByteBuf b){return new Recovery(b.readVarInt(),b.readBoolean());}
        static void handle(Recovery m, Supplier<NetworkEvent.Context> supplier){
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralClawVfxClient.recovery(m.player,m.waiting));
            ctx.setPacketHandled(true);
        }
    }

    static void request() {
        CHANNEL.sendToServer(new Request());
    }

    public static void beastSlash(ServerPlayer p,boolean right,boolean cross){
        beastSlash(p,right,cross,0);
    }

    public static void beastSlash(ServerPlayer p,boolean right,boolean cross,float reach){
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
            new Slash(p.getId(),p.getYRot(),p.getXRot(),right,cross,true,false,false,false,reach,0));
    }

    private static boolean groundedSprint(ServerPlayer p){
        return p.isSprinting()&&p.onGround()&&!p.isPassenger()&&!p.isInWaterOrBubble()&&!p.isInLava()&&!p.getAbilities().flying;
    }

    private static void sampleSprint(net.minecraftforge.event.TickEvent.PlayerTickEvent event){
        if(event.phase!=net.minecraftforge.event.TickEvent.Phase.END||!(event.player instanceof ServerPlayer p))return;
        if(!groundedSprint(p)){SPRINT.remove(p);return;}
        var level=p.serverLevel();long now=level.getGameTime();
        var old=SPRINT.get(p);long moved=Long.MIN_VALUE;
        if(old!=null&&old.level==level&&now>=old.tick&&now-old.tick<=2){
            double dx=p.getX()-old.x,dz=p.getZ()-old.z, distance=dx*dx+dz*dz;
            // Position packets currently apply server motion without updating xo or deltaMovement.
            if(distance<=4.0)moved=distance>.0025?now:old.movedAt;
        }
        SPRINT.put(p,new SprintSample(level,p.getX(),p.getZ(),now,moved));
    }

    private static boolean beastSprintSwing(ServerPlayer p){
        if(!groundedSprint(p))return false;
        var sample=SPRINT.get(p);
        if(sample==null||sample.level!=p.serverLevel())return false;
        long now=p.serverLevel().getGameTime();
        if(now<sample.tick||now-sample.tick>2)return false;
        double dx=p.getX()-sample.x,dz=p.getZ()-sample.z,distance=dx*dx+dz*dz;
        return distance>.0025&&distance<=4.0 || sample.movedAt!=Long.MIN_VALUE&&now>=sample.movedAt&&now-sample.movedAt<=1;
    }

    record Style(boolean right,boolean running) {}

    /** Both normal Entity attack and validated air attack share the exact same server swing sequence. */
    static Style clawSwing(ServerPlayer p,boolean fang,float sweepReach){
        long now=p.serverLevel().getGameTime();
        var last=LAST.get(p);
        boolean right=last==null||!last.right;
        boolean running=fang?beastSprintSwing(p):p.isSprinting();
        // Authoritative animation origin only. Do not overload running: the existing
        // running flag is also used for normal strike arc geometry and damage.
        boolean quadOrigin=fang && (FangQuadruped.active(p) || FangQuadruped.flightPhase(p)!=0);
        LAST.put(p,new Swing(now,right));
        if (!fang && FeralImplants.material(p) != null) {
            p.serverLevel().playSound(null, p.getX(), p.getEyeY()-.16, p.getZ(), METAL_SWIPE.get(),
                SoundSource.PLAYERS, .78f, right ? 1.04f : .97f);
        } else {
            p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),SoundEvents.PLAYER_ATTACK_SWEEP,
                    SoundSource.PLAYERS,fang?.7f:.64f,right?(fang?1.14f:1.28f):(fang?1.02f:1.16f));
            if(!fang)p.serverLevel().playSound(null,p.getX(),p.getEyeY()-.16,p.getZ(),SoundEvents.TRIDENT_THROW,
                    SoundSource.PLAYERS,.25f,right?1.63f:1.47f);
        }
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new Slash(p.getId(),p.getYRot(),p.getXRot(),right,running,fang,false,fang,quadOrigin,0,sweepReach));
        return new Style(right,running);
    }

    private record Request() {
        private static void handle(Request m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            var p=ctx.getSender();
            if(p!=null)ctx.enqueueWork(()->{
                if(dev.xgeneration.storm.StormParalysis.active(p))return;
                boolean fang=FangCombat.canSlash(p);
                boolean beast=dev.xgeneration.beast.Beast.appearance(p);
                // Wolverine and Fang entity hits enter through Player.attack, not this old VFX request.
                // A request for either role is an air intent, validated against the server's actual aim.
                if(fang||!beast&&FeralAbility.clawsOut(p)){
                    if(FeralClawSweep.eligible(p)&&p instanceof FeralClawSweep.AirAccess access)
                        access.xgeneration$airClawSweep();
                    return;
                }
                if(!beast||!dev.xgeneration.beast.Beast.usesBareSlash(p)||!p.getOffhandItem().isEmpty()||p.isUsingItem()
                        ||FeralSpin.active(p)||FeralPounce.active(p)||FeralClimb.gripping(p)||p.containerMenu!=p.inventoryMenu)return;
                long now=p.serverLevel().getGameTime();
                var last=LAST.get(p);
                if(last!=null&&now>=last.tick&&now-last.tick<4)return;
                boolean right=last==null||!last.right,running=beastSprintSwing(p);
                LAST.put(p,new Swing(now,right));
                CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                        new Slash(p.getId(),p.getYRot(),p.getXRot(),right,running,true,true,false,false,0,0));
            });
            ctx.setPacketHandled(true);
        }
    }

    private record Slash(int entity,float yaw,float pitch,boolean right,boolean running,boolean beast,boolean basic,boolean fang,boolean quadOrigin,float reach,float sweepReach) {
        void encode(FriendlyByteBuf b){b.writeVarInt(entity).writeFloat(yaw).writeFloat(pitch).writeBoolean(right).writeBoolean(running).writeBoolean(beast).writeBoolean(basic).writeBoolean(fang).writeBoolean(quadOrigin).writeFloat(reach).writeFloat(sweepReach);}
        static Slash decode(FriendlyByteBuf b){return new Slash(b.readVarInt(),b.readFloat(),b.readFloat(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readBoolean(),b.readFloat(),b.readFloat());}
        static void handle(Slash m, Supplier<NetworkEvent.Context> supplier) {
            var ctx=supplier.get();
            ctx.enqueueWork(()->FeralClawVfxClient.slash(m.entity,m.yaw,m.pitch,m.right,m.running,m.beast,m.basic,m.fang,m.quadOrigin,m.reach,m.sweepReach));
            ctx.setPacketHandled(true);
        }
    }
}
