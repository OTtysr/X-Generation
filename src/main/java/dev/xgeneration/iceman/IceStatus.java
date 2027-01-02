
package dev.xgeneration.iceman;

import dev.xgeneration.HudEnergyAnchor;
import dev.xgeneration.XGeneration;
import java.util.Optional;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundRemoveMobEffectPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateMobEffectPacket;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.resources.ResourceLocation;
import java.util.UUID;
import dev.xgeneration.forge.mixin.MagnetoLodgedArrowAccessor;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.threetag.palladium.PalladiumConfig;
import net.threetag.palladium.client.screen.AbilityBarRenderer;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;

public final class IceStatus {
    private static final String VERSION = "18";
    public static final byte SURGE_PRESS=0, SURGE_KEEP=1, SURGE_RELEASE=2, SURGE_CANCEL=3;
    /** The presentation uses the same bounded 60-tick hold as the new row sequence. */
    public static final int SURGE_CHARGE_TICKS = 60;
    private static final int SURGE_REFRESH = 3, SURGE_LEASE = 9;
    private static final net.minecraftforge.network.simple.SimpleChannel CHANNEL =
        NetworkRegistry.newSimpleChannel(XGeneration.id("ice_status"),()->VERSION,VERSION::equals,VERSION::equals);
    private static final int ARC_REFRESH = 5, ARC_LEASE = 12;
    private static final java.util.Map<ServerPlayer,Long> ARC_SENT = new java.util.WeakHashMap<>();
    private static final java.util.Map<ServerPlayer,Long> GLIDE_SENT = new java.util.WeakHashMap<>();
    private IceStatus() {}
    private record FlightInput(boolean held) {}
    private record BodyIntegrity(int actor,int stage) {}
    private record FistCharge() {}
    private record IcedFist(int actor,int ticks) {}
    private record FreezeShell(int target,int duration) {}
    private record FlightStart() {}
    private record IceGlide(int actor, boolean active) {}
    private record Update(int packed) {}
    private record CombatInput(byte phase, int focus) {}
    private record SurgeInput(byte phase) {}
    private record GroundPunch(int actor, long started, boolean surge) {}
    private record SurgeCharge(int actor, java.util.UUID owner, net.minecraft.resources.ResourceLocation world, int ticks) {}
    private record ArcChannel(int actor, boolean active) {}
    private record ArrowPin(ResourceLocation world,int arrow,UUID arrowUuid,int wall,UUID wallUuid,
                            long until,Vec3 point,Vec3 motion,float yaw,float pitch,boolean drop) {}
    private record FrostFX(int kind, Vec3 from, Vec3 to, boolean advanced, int source, float focus) {}
    static void register() {
        CHANNEL.registerMessage(0,Update.class,(u,b)->b.writeVarInt(u.packed()),b->new Update(b.readVarInt()),
            (u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.accept(u.packed())));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(1, CombatInput.class, (u,b)->{ b.writeByte(u.phase()); b.writeByte(u.focus()); },
            b->new CombatInput(b.readByte(),b.readUnsignedByte()),
            (u,ctx)->{
                var c=ctx.get();
                var sender=c.getSender();
                if(sender!=null)c.enqueueWork(()->IceCombat.input(sender,u.phase(),u.focus()));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(2, FrostFX.class, (v,b)->{
            b.writeByte(v.kind());
            writeVec(b,v.from()); writeVec(b,v.to());
            b.writeBoolean(v.advanced()); b.writeVarInt(v.source()); b.writeFloat(v.focus());
        }, b->new FrostFX(b.readUnsignedByte(),readVec(b),readVec(b),b.readBoolean(),b.readVarInt(),b.readFloat()),
            (v,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->Client.frostFX(v)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(3, GroundPunch.class,
            (u,b)->{b.writeVarInt(u.actor());b.writeVarLong(u.started());b.writeBoolean(u.surge());},
            b->new GroundPunch(b.readVarInt(),b.readVarLong(),b.isReadable() && b.readBoolean()),
            (u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->Client.beginPunch(u)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(4, ArcChannel.class,
            (u,b)->{b.writeVarInt(u.actor());b.writeBoolean(u.active());},
            b->new ArcChannel(b.readVarInt(),b.readBoolean()),
            (u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->Client.arcChanged(u.actor(),u.active())));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(5,FlightInput.class,(u,b)->b.writeBoolean(u.held()),
            b->new FlightInput(b.readBoolean()),(u,ctx)->{
                var c=ctx.get();
                var sender=c.getSender();
                if(sender!=null)c.enqueueWork(()->Iceman.flightInput(sender,u.held()));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(6,IceGlide.class,(u,b)->{b.writeVarInt(u.actor()); b.writeBoolean(u.active());},
            b->new IceGlide(b.readVarInt(),b.readBoolean()),(u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.glideChanged(u.actor(),u.active())));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(7,FlightStart.class,(u,b)->{},b->new FlightStart(),(u,ctx)->{
            var c=ctx.get();
            var sender=c.getSender();
            if(sender!=null)c.enqueueWork(()->Iceman.startFlightGesture(sender));
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(8,FreezeShell.class,(u,b)->{b.writeVarInt(u.target());b.writeByte(u.duration());},
            b->new FreezeShell(b.readVarInt(),b.readUnsignedByte()),(u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.freezeShell(u)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(9,FistCharge.class,(u,b)->{},b->new FistCharge(),(u,ctx)->{
            var c=ctx.get();
            var sender=c.getSender();
            if(sender!=null)c.enqueueWork(()->IceHumanFist.request(sender));
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(10,IcedFist.class,(u,b)->{b.writeVarInt(u.actor());b.writeVarInt(u.ticks());},
            b->new IcedFist(b.readVarInt(),b.readVarInt()),(u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.icedFist(u)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(11,BodyIntegrity.class,(u,b)->{b.writeVarInt(u.actor());b.writeByte(u.stage());},
            b->new BodyIntegrity(b.readVarInt(),b.readUnsignedByte()),(u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.bodyIntegrity(u)));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(12,SurgeCharge.class,(u,b)->{
            b.writeVarInt(u.actor()); b.writeUUID(u.owner()); b.writeResourceLocation(u.world()); b.writeByte(u.ticks());
        },b->new SurgeCharge(b.readVarInt(),b.readUUID(),b.readResourceLocation(),b.readByte()),(u,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.surgeChanged(u)));
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(13,ArrowPin.class,(u,b)->{
            b.writeResourceLocation(u.world()); b.writeVarInt(u.arrow()); b.writeUUID(u.arrowUuid());
            b.writeVarInt(u.wall()); b.writeUUID(u.wallUuid()); b.writeVarLong(u.until());
            writeVec(b,u.point()); writeVec(b,u.motion()); b.writeFloat(u.yaw()); b.writeFloat(u.pitch()); b.writeBoolean(u.drop());
        },b->new ArrowPin(b.readResourceLocation(),b.readVarInt(),b.readUUID(),b.readVarInt(),b.readUUID(),
                b.readVarLong(),readVec(b),readVec(b),b.readFloat(),b.readFloat(),b.readBoolean()),(u,ctx)->{
            var c=ctx.get();
            c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->Client.arrowPinChanged(u)));
            c.setPacketHandled(true);
        },Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(14,SurgeInput.class,(u,b)->b.writeByte(u.phase()),b->new SurgeInput(b.readByte()),
            (u,ctx)->{
                var c=ctx.get();
                var sender=c.getSender();
                if (sender!=null) c.enqueueWork(()->Iceman.surgeInput(sender,u.phase()));
                c.setPacketHandled(true);
            },Optional.of(NetworkDirection.PLAY_TO_SERVER));
    }
    private static void writeVec(FriendlyByteBuf b, Vec3 v) {
        b.writeDouble(v.x); b.writeDouble(v.y); b.writeDouble(v.z);
    }
    private static Vec3 readVec(FriendlyByteBuf b) {
        return new Vec3(b.readDouble(),b.readDouble(),b.readDouble());
    }
    private static ArrowPin arrowPinPacket(AbstractArrow arrow,IceWallEntity wall,long until,
                                           Vec3 point,float yaw,float pitch,boolean drop) {
        return new ArrowPin(arrow.level().dimension().location(),arrow.getId(),arrow.getUUID(),
                wall==null?-1:wall.getId(),wall==null?new UUID(0,0):wall.getUUID(),
                until,point,arrow.getDeltaMovement(),yaw,pitch,drop);
    }

    static void arrowPin(AbstractArrow arrow,IceWallEntity wall,long until,Vec3 point,float yaw,float pitch,boolean drop) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY.with(()->arrow),
                arrowPinPacket(arrow,wall,until,point,yaw,pitch,drop));
    }

    static void arrowPinTo(ServerPlayer observer,AbstractArrow arrow,IceWallEntity wall,long until,
                           Vec3 point,float yaw,float pitch,boolean drop) {
        if(observer.connection==null || observer.isRemoved())return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),
                arrowPinPacket(arrow,wall,until,point,yaw,pitch,drop));
    }

    public static boolean clientPinnedArrowTick(AbstractArrow arrow) {
        return arrow.level().isClientSide && Client.pinnedArrowTick(arrow);
    }

    static void sendFX(ServerLevel level, int kind, Vec3 from, Vec3 to, boolean advanced, int source, float focus) {
        Vec3 center = kind == 0 ? from.lerp(to,.5) : from;
        CHANNEL.send(PacketDistributor.NEAR.with(() ->
            new PacketDistributor.TargetPoint(center.x, center.y, center.z, 48, level.dimension())),
            new FrostFX(kind, from, to, advanced, source, focus));
    }
    static void freezeShell(net.minecraft.world.entity.LivingEntity target,int duration) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->target),new FreezeShell(target.getId(),duration));
    }

    /** Vanilla only delivers Player effect refreshes to the owner, not entity trackers. */
    static void bodyForm(ServerPlayer p,MobEffect body,MobEffectInstance active,ServerPlayer observer) {
        Packet<?> packet=active==null ? new ClientboundRemoveMobEffectPacket(p.getId(),body)
            : new ClientboundUpdateMobEffectPacket(p.getId(),active);
        if(observer==null) p.serverLevel().getChunkSource().broadcast(p,packet);
        else if(observer!=p && observer.connection!=null && observer.serverLevel()==p.serverLevel())
            observer.connection.send(packet);
    }

    static void bodyIntegrityFor(ServerPlayer observer,ServerPlayer p,int stage) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),new BodyIntegrity(p.getId(),stage));
    }

    static void bodyIntegrity(ServerPlayer p,int stage) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new BodyIntegrity(p.getId(),stage));
    }
    public static int clientBodyStage(Player p) {
        return p.level().isClientSide ? Client.bodyStage(p) : 12;
    }

    static void fist(ServerPlayer p,int ticks) {
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new IcedFist(p.getId(),ticks));
    }
    static void fistTo(ServerPlayer observer,ServerPlayer target,int ticks) {
        if(observer==target || observer.connection==null || observer.isRemoved() || ticks<=0) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(()->observer),
                new IcedFist(target.getId(),Math.min(IceHumanFist.CHARGE_LIFE,ticks)));
    }
    public static void sendFistCharge() { CHANNEL.sendToServer(new FistCharge()); }
    public static boolean clientIcedFist(Player p) {
        return p.level().isClientSide && Client.fistActive(p);
    }

    static void punch(ServerPlayer p,long start,boolean surge) {
        CHANNEL.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(
            p.getX(),p.getY(),p.getZ(),48,p.level().dimension())),new GroundPunch(p.getId(),start,surge));
    }
    /** Cancel a pending accepted strike without introducing another packet schema. */
    static void cancelPunch(ServerPlayer p) {
        punch(p,Long.MIN_VALUE,true);
    }

    /** Refresh the actual held charge, or stop immediately with -1. */
    public static void surgeCharge(ServerPlayer p,int ticks) {
        if(p.connection==null)return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),
                new SurgeCharge(p.getId(),p.getUUID(),p.level().dimension().location(),
                        ticks<0?-1:Math.min(SURGE_CHARGE_TICKS,ticks)));
    }

    /** -1 when inactive; otherwise a smooth [0,1] sample of the live held cast. */
    public static float clientSurgeCharge(Player p,float partialTick) {
        return p!=null && p.level().isClientSide ? Client.surgeProgress(p,partialTick) : -1;
    }

    public static boolean clientSurge(Player p) {
        return p!=null && p.level().isClientSide && Client.surgePunchActive(p);
    }
    public static float clientPunchProgress(Player p,float partial) {
        return p!=null && p.level().isClientSide ? Client.punchProgress(p,partial) : -1;
    }
    /** On the server thread, refresh only while the caster is committed to a wall. */
    public static void channelArc(ServerPlayer p, boolean active) {
        if (active) {
            long now=p.serverLevel().getGameTime();
            Long last=ARC_SENT.get(p);
            if (last!=null && now>=last && now-last<ARC_REFRESH) return;
            ARC_SENT.put(p,now);
        } else if (ARC_SENT.remove(p)==null) {
            return;
        }
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new ArcChannel(p.getId(),active));
    }
    public static boolean clientChannelingArc(Player p) {
        return p.level().isClientSide && Client.arcActive(p);
    }
    public static void channelGlide(ServerPlayer p,boolean active) {
        if (active) {
            long now=p.serverLevel().getGameTime();
            Long previous=GLIDE_SENT.get(p);
            if(previous!=null && now>=previous && now-previous<5) return;
            GLIDE_SENT.put(p,now);
        } else if(GLIDE_SENT.remove(p)==null) return;
        CHANNEL.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new IceGlide(p.getId(),active));
    }
    public static boolean clientGliding(Player player) {
        return player.level().isClientSide && Client.glideActive(player);
    }
    public static int clientFlightStarts() { return Client.flightStarts; }
    public static boolean clientFlightActive() { return (Client.packed & 2048) != 0; }
    public static void sendFlightInput(boolean held) { CHANNEL.sendToServer(new FlightInput(held)); }
    public static void sendFlightStart() { CHANNEL.sendToServer(new FlightStart()); }

    public static void sendSurgeInput(byte phase) {
        CHANNEL.sendToServer(new SurgeInput(phase));
    }

    public static void sendCombat(byte phase, int focus) {
        CHANNEL.sendToServer(new CombatInput(phase,Mth.clamp(focus,0,100)));
    }
    /** Preserve the original ice spray physics; only the ring presentation matches Sunspot. */
    public static float focusHalfAngle(float spread) { return 4 + .15f*Mth.clamp(spread,0,100); }
    public static float focusRange(float spread) { return 24 - .1f*Mth.clamp(spread,0,100); }
    public static float focusRadius(float spread) { return 9+25*Mth.clamp(spread/100f,0,1); }
    public static float easeFocus(float from,float target,float elapsedMs) {
        float t=1-Mth.clamp(elapsedMs/95f,0,1);
        return Mth.lerp(1-t*t*t,from,target);
    }
    public static float advanceFocus(float current, float target) {
        return current + Mth.clamp(target-current,-8,8);
    }
    public static boolean clientSpraying() { return Client.spraying(); }
    public static boolean clientSpraying(Player player) {
        return player.level().isClientSide && Client.spraying(player);
    }
    static void send(ServerPlayer p,int packed) {
        CHANNEL.send(PacketDistributor.PLAYER.with(()->p),new Update(packed));
    }
    // Keep the V15 VarInt layout through bit 23. The upper byte is missing ice-body durability,
    // in tenths, owner-only. Zero also means full for a server that sends only the old fields.
    static int packOwnerDetails(ServerPlayer p,int level,boolean form) {
        return (Mth.clamp(Iceman.masteryTrailSteps(p),0,15)<<13)
            | (Iceman.masteryWallBlocked(p)?1<<17:0)
            | (Mth.clamp(Iceman.eliteProjectileBlocks(p),0,3)<<18)
            | (Mth.clamp(Iceman.eliteFrozenTargets(p),0,15)<<20)
            | (form ? Mth.clamp(IceBodyGuard.missingDurabilityTenths(p,level),0,255)<<24 : 0);
    }
    public static int clientTrailSteps() { return (Client.packed>>>13)&15; }
    public static boolean clientProjectileBlocked() { return (Client.packed&(1<<17))!=0; }
    public static int clientMasteryProjectiles() { return (Client.packed>>>18)&3; }
    public static int clientMasteryFrozenTargets() { return (Client.packed>>>20)&15; }
    static int clientLevel() { return Client.currentLevel(); }
    static int clientCold() { return Client.currentCold(); }

    @Mod.EventBusSubscriber(modid=XGeneration.ID,value=Dist.CLIENT)
    public static final class Client {
        private static int packed;
        private record BodyCap(int stage,long until){}
        private static net.minecraft.client.multiplayer.ClientLevel shellWorld;
        private static final java.util.Map<Integer,BodyCap> BODY_CAPS=new java.util.LinkedHashMap<>();
        private static void bodyIntegrity(BodyIntegrity packet){
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=shellWorld){shellWorld=level;BODY_CAPS.clear();}
            if(level==null) return;
            long now=level.getGameTime();
            BODY_CAPS.values().removeIf(cap->cap.until()<=now);
            if (packet.stage()>=12){BODY_CAPS.remove(packet.actor());return;}
            if (BODY_CAPS.size()>=64 && !BODY_CAPS.containsKey(packet.actor()))
                BODY_CAPS.remove(BODY_CAPS.keySet().iterator().next());
            BODY_CAPS.put(packet.actor(),new BodyCap(Mth.clamp(packet.stage(),4,11),now+75));
        }
        private static int bodyStage(Player p){
            if(p.level()!=shellWorld) return 12;
            BodyCap cap=BODY_CAPS.get(p.getId());
            return cap==null || cap.until()<=p.level().getGameTime()?12:cap.stage();
        }
        private static net.minecraft.client.multiplayer.ClientLevel fistWorld;
        // Receipts belong to a particular client-side player incarnation, not a
        // reused entity ID. Keep the wire compatible and resolve that identity on receipt.
        private record FistReceipt(long end,boolean sawPower) {}
        private static final java.util.Map<Player,FistReceipt> FISTS=
                new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private static void icedFist(IcedFist packet) {
            var mc=net.minecraft.client.Minecraft.getInstance();
            var world=mc.level;
            if (world!=fistWorld){fistWorld=world;FISTS.clear();}
            if(world==null) return;
            long now=world.getGameTime();
            FISTS.entrySet().removeIf(entry->entry.getKey().isRemoved() ||
                    entry.getKey().level()!=world || entry.getValue().end()<=now);
            // Local and remote players both use the current actual world entity.
            if(!(world.getEntity(packet.actor()) instanceof Player actor)) return;
            if(packet.ticks()<=0){FISTS.remove(actor);return;}
            if(!actor.isAlive() || actor.isRemoved() || actor.isSpectator() || Iceman.iceForm(actor))return;
            if(FISTS.size()>=64 && !FISTS.containsKey(actor))FISTS.remove(FISTS.keySet().iterator().next());
            FISTS.put(actor,new FistReceipt(now+Math.min(IceHumanFist.CHARGE_LIFE,packet.ticks()),
                    Iceman.powered(actor)));
        }
        private static boolean fistActive(Player p) {
            if(p.level()!=fistWorld || fistWorld==null || fistWorld.getEntity(p.getId())!=p) return false;
            FistReceipt receipt=FISTS.get(p);
            if(receipt==null)return false;
            if(receipt.end()<=p.level().getGameTime() || !p.isAlive() || p.isRemoved() ||
                    p.isSpectator() || Iceman.iceForm(p)) {
                FISTS.remove(p);
                return false;
            }
            // Remote Palladium powers can arrive just after tracking starts. Wait
            // invisibly for that first sync, but never resurrect an admitted fist
            // after its owner loses the power; the local holder is already known.
            if(!Iceman.powered(p)) {
                if(receipt.sawPower() || p==net.minecraft.client.Minecraft.getInstance().player)FISTS.remove(p);
                return false;
            }
            if(!receipt.sawPower())FISTS.replace(p,receipt,new FistReceipt(receipt.end(),true));
            return true;
        }
        private static net.minecraft.client.multiplayer.ClientLevel glideWorld;
        private static final java.util.Map<Integer,Long> GLIDE_UNTIL=new java.util.HashMap<>();
        private static void glideChanged(int actor,boolean active) {
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level==null) return;
            if(level!=glideWorld){glideWorld=level;GLIDE_UNTIL.clear();}
            long now=level.getGameTime();
            GLIDE_UNTIL.values().removeIf(end -> end <= now);
            if(active) GLIDE_UNTIL.put(actor,now+12);
            else GLIDE_UNTIL.remove(actor);
        }
        private static boolean glideActive(Player p) {
            if(p.level()!=glideWorld || !p.isAlive() || !Iceman.iceForm(p)) return false;
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(p==mc.player && (mc.screen!=null || !mc.options.keyShift.isDown() || !dev.xgeneration.iceman.client.IceFlightClient.flightRequested() || !clientFlightActive())) return false;
            return GLIDE_UNTIL.getOrDefault(p.getId(),Long.MIN_VALUE)>p.level().getGameTime();
        }
        // A completed hold becomes a separate strike receipt. Bind to the same visible
        // actor instance rather than letting a reused player entity ID resurrect it.
        private static final java.util.Map<Player,GroundPunch> PUNCHES=
                new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private static net.minecraft.client.multiplayer.ClientLevel punchWorld;
        private record SurgePulse(int ticks,long receivedAt) {}
        private static net.minecraft.client.multiplayer.ClientLevel surgeWorld;
        // Entity IDs may be reused after respawn. A receipt belongs to the actual
        // current Player object, including for remote players, not the numeric ID.
        private static final java.util.Map<Player,SurgePulse> SURGE_CHARGES =
                new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private static final java.util.Map<Integer,Long> ARC_UNTIL=new java.util.HashMap<>();
        private static net.minecraft.client.multiplayer.ClientLevel arcWorld;

        private static final int MAX_ARROW_PINS=512;
        private static net.minecraft.client.multiplayer.ClientLevel arrowPinWorld;
        private record ClientArrowPin(ArrowPin wire,boolean sawWall) {}
        private static final java.util.Map<Integer,ClientArrowPin> ARROW_PINS=new java.util.HashMap<>();
        private static void attachArrowWorld(net.minecraft.client.multiplayer.ClientLevel world) {
            if(arrowPinWorld!=world) { arrowPinWorld=world; ARROW_PINS.clear(); }
        }
        private static boolean finite(Vec3 v) {
            return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
        }
        private static boolean magneticArrow(AbstractArrow arrow) {
            return arrow.isNoPhysics() ||
                    dev.xgeneration.magneto.client.MagnetoHeldClient.pose(arrow,0)!=null;
        }
        private static void arrowPinChanged(ArrowPin pin) {
            var world=net.minecraft.client.Minecraft.getInstance().level;
            attachArrowWorld(world);
            if(world==null || !world.dimension().location().equals(pin.world()) ||
                    pin.arrow()<=0 || !finite(pin.point()) || !finite(pin.motion()) ||
                    !Float.isFinite(pin.yaw()) || !Float.isFinite(pin.pitch()))return;
            var entity=world.getEntity(pin.arrow());
            if(entity!=null && (!(entity instanceof AbstractArrow) || !entity.getUUID().equals(pin.arrowUuid())))return;
            AbstractArrow arrow=entity instanceof AbstractArrow a?a:null;
            ClientArrowPin previous=ARROW_PINS.get(pin.arrow());
            if(pin.until()==0) {
                if(previous!=null && !previous.wire().arrowUuid().equals(pin.arrowUuid()))return;
                // Ignore only a mismatched known ice wall. A zero wall ID/UUID on
                // release is legal when its server-side entity has already gone.
                if(previous!=null && pin.wall()>0 && !previous.wire().wallUuid().equals(pin.wallUuid()))return;
                ARROW_PINS.remove(pin.arrow());
                if(arrow!=null) {
                    // External pickup/transfer clears the receipt only; Magneto
                    // owns the new position and velocity if it already took the shaft.
                    ungroundArrow(arrow);
                    if(pin.drop() && !magneticArrow(arrow)) {
                        placeArrow(arrow,pin.point(),pin.yaw(),pin.pitch());
                        arrow.setDeltaMovement(pin.motion());
                    }
                }
                return;
            }
            long now=world.getGameTime();
            if(pin.wall()<=0 || pin.until()<0 || pin.until()<now-4 ||
                    pin.until()>now+Math.max(IceWallEntity.LIFE,IceWallEntity.GROUND_WALL_LIFE)+40 || (arrow!=null && magneticArrow(arrow)))return;
            var wall=world.getEntity(pin.wall());
            if(wall!=null && (!(wall instanceof IceWallEntity) || !wall.getUUID().equals(pin.wallUuid())))return;
            boolean sawWall=wall instanceof IceWallEntity || previous!=null &&
                    previous.wire().wallUuid().equals(pin.wallUuid()) && previous.sawWall();
            if(ARROW_PINS.size()>=MAX_ARROW_PINS && !ARROW_PINS.containsKey(pin.arrow()))return;
            ARROW_PINS.put(pin.arrow(),new ClientArrowPin(pin,sawWall));
            if(arrow!=null) pinnedArrowTick(arrow);
        }
        private static void placeArrow(AbstractArrow arrow,Vec3 point,float yaw,float pitch) {
            arrow.setPos(point);
            arrow.setYRot(yaw); arrow.setXRot(pitch);
            arrow.setOldPosAndRot();
            arrow.xOld=point.x; arrow.yOld=point.y; arrow.zOld=point.z;
            arrow.shakeTime=0;
        }
        private static void ungroundArrow(AbstractArrow arrow) {
            var data=(MagnetoLodgedArrowAccessor)arrow;
            data.xgeneration$setInGround(false);
            data.xgeneration$setInGroundTime(0);
            arrow.shakeTime=0;
        }
        private static boolean pinnedArrowTick(AbstractArrow arrow) {
            if(arrow.level()!=arrowPinWorld || arrowPinWorld==null || ARROW_PINS.isEmpty())return false;
            ClientArrowPin receipt=ARROW_PINS.get(arrow.getId());
            if(receipt==null || !arrow.getUUID().equals(receipt.wire().arrowUuid()))return false;
            var pin=receipt.wire();
            if(arrow.isRemoved() || magneticArrow(arrow) || arrow.level().getGameTime()>pin.until()+4) {
                ARROW_PINS.remove(arrow.getId(),receipt);
                ungroundArrow(arrow);
                return false;
            }
            var wall=arrowPinWorld.getEntity(pin.wall());
            if(wall!=null && (!(wall instanceof IceWallEntity) || wall.isRemoved() || !wall.getUUID().equals(pin.wallUuid())) ||
                    wall==null && receipt.sawWall()) {
                ARROW_PINS.remove(arrow.getId(),receipt);
                ungroundArrow(arrow);
                return false;
            }
            // A tracker may receive the arrow before the wall entity itself.
            // The authoritative server receipt covers that ordering until the
            // actual wall identity arrives, its removal arrives, or its lease ends.
            if(wall instanceof IceWallEntity && !receipt.sawWall())
                ARROW_PINS.replace(arrow.getId(),receipt,new ClientArrowPin(pin,true));
            placeArrow(arrow,pin.point(),pin.yaw(),pin.pitch());
            arrow.setDeltaMovement(Vec3.ZERO);
            ((MagnetoLodgedArrowAccessor)arrow).xgeneration$setInGround(true);
            return true;
        }
        @SubscribeEvent public static void arrowPinCleanup(net.minecraftforge.event.TickEvent.ClientTickEvent event) {
            if(event.phase!=net.minecraftforge.event.TickEvent.Phase.END)return;
            var world=net.minecraft.client.Minecraft.getInstance().level;
            attachArrowWorld(world);
            if(world==null || ARROW_PINS.isEmpty())return;
            long now=world.getGameTime();
            ARROW_PINS.entrySet().removeIf(entry->{
                var pin=entry.getValue().wire();
                var ent=world.getEntity(entry.getKey());
                return ent!=null && (ent.isRemoved() || !ent.getUUID().equals(pin.arrowUuid()))
                        || ent==null && now>pin.until()+4;
            });
        }
        @SubscribeEvent public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) {
            packed=0;
            shellWorld=null;
            BODY_CAPS.clear();
            fistWorld=null;
            FISTS.clear();
            glideWorld=null;
            GLIDE_UNTIL.clear();
            punchWorld=null;
            PUNCHES.clear();
            surgeWorld=null;
            SURGE_CHARGES.clear();
            ARC_UNTIL.clear();
            arcWorld=null;
            attachArrowWorld(null);
            ARROW_PINS.clear();
        }
        private static void surgeChanged(SurgeCharge packet) {
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if(level!=surgeWorld){surgeWorld=level;SURGE_CHARGES.clear();}
            if(level==null || !level.dimension().location().equals(packet.world()))return;
            if(!(level.getEntity(packet.actor()) instanceof Player p) || !p.getUUID().equals(packet.owner()))return;
            if(packet.ticks()<0) {SURGE_CHARGES.remove(p);return;}
            if(packet.ticks()>SURGE_CHARGE_TICKS || !p.isAlive() || p.isRemoved())return;
            long now=level.getGameTime();
            SURGE_CHARGES.entrySet().removeIf(e->e.getKey().isRemoved() || e.getKey().level()!=level
                    || now-e.getValue().receivedAt()>=SURGE_LEASE);
            SURGE_CHARGES.put(p,new SurgePulse(packet.ticks(),now));
        }
        private static float surgeProgress(Player p,float partialTick) {
            if(p.level()!=surgeWorld || !p.isAlive() || p.isRemoved() || !Iceman.iceForm(p))return -1;
            SurgePulse receipt=SURGE_CHARGES.get(p);
            if(receipt==null)return -1;
            long age=p.level().getGameTime()-receipt.receivedAt();
            if(age<0 || age>=SURGE_LEASE)return -1;
            float partial=Float.isFinite(partialTick)?Mth.clamp(partialTick,0,1):0;
            // Interpolate only up to the next scheduled server charge refresh. A missed
            // heartbeat cannot invent a released strike or leave the animation latched.
            float elapsed=receipt.ticks()+Math.min(SURGE_REFRESH,age+partial);
            return Mth.clamp(elapsed/SURGE_CHARGE_TICKS,0,1);
        }
        private static void beginPunch(GroundPunch punch) {
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if (level!=punchWorld) { punchWorld=level; PUNCHES.clear(); }
            if (level==null || !(level.getEntity(punch.actor()) instanceof Player p)) return;
            if (punch.started()==Long.MIN_VALUE) {
                PUNCHES.remove(p);
                return;
            }
            if(!p.isAlive() || p.isRemoved())return;
            long now=level.getGameTime();
            int expiry=Math.max(Iceman.PUNCH_DURATION,Iceman.SURGE_DURATION);
            PUNCHES.entrySet().removeIf(entry -> entry.getKey().isRemoved() || entry.getKey().level()!=level
                    || now-entry.getValue().started()>=expiry);
            // Once the server accepts a released surge, charge and strike cannot
            // overlap even if the explicit stop arrived late.
            if(punch.surge())SURGE_CHARGES.remove(p);
            PUNCHES.put(p,new GroundPunch(punch.actor(),Math.min(now,punch.started()),punch.surge()));
        }
        private static GroundPunch validPunch(Player p) {
            if(p.level()!=punchWorld || !p.isAlive() || p.isRemoved() || p.isSpectator())return null;
            GroundPunch receipt=PUNCHES.get(p);
            if(receipt==null || (receipt.surge() && !Iceman.iceForm(p)))return null;
            long age=p.level().getGameTime()-receipt.started();
            int duration=receipt.surge()?Iceman.SURGE_DURATION:Iceman.PUNCH_DURATION;
            return age>=0 && age<duration?receipt:null;
        }
        private static boolean surgePunchActive(Player p) {
            GroundPunch receipt=validPunch(p);
            return receipt!=null && receipt.surge();
        }
        private static float punchProgress(Player p,float partial) {
            GroundPunch started=validPunch(p);
            if(started==null)return -1;
            float fraction=Float.isFinite(partial)?Mth.clamp(partial,0,1):0;
            float elapsed=p.level().getGameTime()-started.started()+fraction;
            int duration=started.surge()?Iceman.SURGE_DURATION:Iceman.PUNCH_DURATION;
            if (elapsed<0 || elapsed>=duration) return -1;
            return elapsed/duration;
        }
        private static void arcChanged(int actor,boolean active) {
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if (level==null) return;
            if (level!=arcWorld) { arcWorld=level; ARC_UNTIL.clear(); }
            long now=level.getGameTime();
            ARC_UNTIL.values().removeIf(end -> end<=now);
            if (active) ARC_UNTIL.put(actor,now+ARC_LEASE);
            else ARC_UNTIL.remove(actor);
        }
        private static boolean arcActive(Player p) {
            if (p.level()!=arcWorld || !p.isAlive()) return false;
            var mc=net.minecraft.client.Minecraft.getInstance();
            if (p==mc.player && (mc.screen!=null || !mc.options.keyUse.isDown())) return false;
            return ARC_UNTIL.getOrDefault(p.getId(),Long.MIN_VALUE)>p.level().getGameTime();
        }
        private static void freezeShell(FreezeShell u) {
            dev.xgeneration.iceman.client.IceFreezeShell.accept(u.target(),u.duration());
        }
        private static void frostFX(FrostFX v) {
            dev.xgeneration.iceman.client.IcePhoton.play(v.kind(), v.from(), v.to(), v.advanced(), v.source(), v.focus());
        }
        private static boolean spraying() { return (packed & 4096) != 0; }
        private static boolean spraying(Player player) {
            var mc=net.minecraft.client.Minecraft.getInstance();
            return player == mc.player ? spraying() : dev.xgeneration.iceman.client.IcePhoton.isSpraying(player.getId());
        }
        private static int flightStarts;
        private static void accept(int update) {
            if((packed&2048)==0 && (update&2048)!=0) flightStarts++;
            packed=update;
        }
        private static int currentLevel() { return Math.max(1,(packed>>9)&3); }
        private static int currentCold() { return packed==0?100:packed&255; }
        @SubscribeEvent public static void hud(RenderGuiOverlayEvent.Post event) {
            if(event.getOverlay()!=VanillaGuiOverlay.HOTBAR.type())return;
            var mc=net.minecraft.client.Minecraft.getInstance();
            if(mc.player==null || mc.options.hideGui || mc.screen!=null || mc.player.isSpectator() || packed==0 || !Iceman.powered(mc.player))return;
            var pos=PalladiumConfig.Client.ABILITY_BAR_POSITION.get();
            if(pos==AbilityBarRenderer.Position.HIDDEN)return;
            boolean left=pos==AbilityBarRenderer.Position.BOTTOM_LEFT||pos==AbilityBarRenderer.Position.TOP_LEFT;
            boolean top=pos==AbilityBarRenderer.Position.TOP_LEFT||pos==AbilityBarRenderer.Position.TOP_RIGHT;
            int sw=event.getWindow().getGuiScaledWidth(), sh=event.getWindow().getGuiScaledHeight();
            int h=Math.min(77,sh-52), w=6, y=top?30:sh-29-h;
            if(h<10)return;
            int x=left?27:HudEnergyAnchor.rightX(sw,sh,y,h,w,sw-33);
            var g=event.getGuiGraphics();
            boolean iceForm=Iceman.iceForm(mc.player);
            int bodyCapacity=(packed&256)!=0 && iceForm && mc.player.isAlive()
                ? IceBodyGuard.durabilityCapacity(currentLevel()) : 0;
            int cold=currentCold();
            g.fill(x-1,y-1,x+w+1,y+h+1,0xD0667487);
            g.fill(x,y,x+w,y+h,0xE01B2330);
            int full=Math.round(h*cold/(float)Iceman.maxCold(mc.player));
            if(full>0){
                int head=y+h-full;
                g.fillGradient(x,head,x+w,y+h,iceForm?0xFFE3FBFF:0xFFABEAFF,0xFF367DAF);
                g.fill(x,head,x+w,head+1,0xFFCFF8FF);
            }
            if(bodyCapacity>0) {
                int bodyX=left ? x+w+4 : x-8;
                drawBodyMeter(g,bodyX,y,h,bodyCapacity);
            }
        }

        private static void drawBodyMeter(net.minecraft.client.gui.GuiGraphics g,
                int x,int y,int h,int capacity) {
            int width=4, maxTenths=capacity*10;
            int tenths=Math.max(0,maxTenths-(packed>>>24));
            boolean low=tenths<=maxTenths/4;
            int rim=low ? 0xFF9F8FC8 : 0xFF7FCCBC;
            int bright=low ? 0xFFE5D8FF : 0xFFD9FFF9;
            int deep=low ? 0xFF6554AB : 0xFF398F88;
            g.fill(x-1,y-1,x+width+1,y+h+1,0xD04A686D);
            g.fill(x,y,x+width,y+h,0xE018282D);
            int full=tenths==0 ? 0 : Math.max(1,Math.round(h*tenths/(float)maxTenths));
            if(full>0) {
                int head=y+h-full;
                g.fillGradient(x,head,x+width,y+h,bright,deep);
                g.fill(x,head,x+width,head+1,bright);
            }

            // A small ice crystal distinguishes body durability from the cold supply.
            g.fill(x+1,y-8,x+3,y-2,rim);
            g.fill(x,y-7,x+4,y-3,bright);
            g.fill(x-1,y-6,x+5,y-4,rim);
            g.fill(x+1,y-7,x+3,y-4,bright);
        }
    }
}
