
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
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraft.network.chat.Component;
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
    private static final String VERSION = "15";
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
    private record GroundPunch(int actor, long started) {}
    private record ArcChannel(int actor, boolean active) {}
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
            (u,b)->{b.writeVarInt(u.actor());b.writeVarLong(u.started());},
            b->new GroundPunch(b.readVarInt(),b.readVarLong()),
            (u,ctx)->{
                var c=ctx.get();
                c.enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    ()->()->Client.beginPunch(u.actor(),u.started())));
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
    }
    private static void writeVec(FriendlyByteBuf b, Vec3 v) {
        b.writeDouble(v.x); b.writeDouble(v.y); b.writeDouble(v.z);
    }
    private static Vec3 readVec(FriendlyByteBuf b) {
        return new Vec3(b.readDouble(),b.readDouble(),b.readDouble());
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
    public static void sendFistCharge() { CHANNEL.sendToServer(new FistCharge()); }
    public static boolean clientIcedFist(Player p) {
        return p.level().isClientSide && Client.fistActive(p);
    }

    static void punch(ServerPlayer p,long start) {
        CHANNEL.send(PacketDistributor.NEAR.with(()->new PacketDistributor.TargetPoint(
            p.getX(),p.getY(),p.getZ(),48,p.level().dimension())),new GroundPunch(p.getId(),start));
    }
    public static float clientPunchProgress(Player p,float partial) {
        return p.level().isClientSide ? Client.punchProgress(p,partial) : -1;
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

    public static void sendCombat(byte phase, int focus) {
        CHANNEL.sendToServer(new CombatInput(phase,Mth.clamp(focus,0,100)));
    }
    public static float focusHalfAngle(float focus) { return 4 + .15f*Mth.clamp(focus,0,100); }
    public static float focusRange(float focus) { return 24 - .1f*Mth.clamp(focus,0,100); }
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
        private static final java.util.Map<Integer,Long> FISTS=new java.util.LinkedHashMap<>();
        private static void icedFist(IcedFist packet) {
            var world=net.minecraft.client.Minecraft.getInstance().level;
            if (world!=fistWorld){fistWorld=world;FISTS.clear();}
            if(world==null) return;
            long now=world.getGameTime();
            FISTS.values().removeIf(end -> end<=now);
            if(packet.ticks()<=0){FISTS.remove(packet.actor());return;}
            if(FISTS.size()>=64 && !FISTS.containsKey(packet.actor())) FISTS.remove(FISTS.keySet().iterator().next());
            FISTS.put(packet.actor(),now+Math.min(IceHumanFist.CHARGE_LIFE,packet.ticks()));
        }
        private static boolean fistActive(Player p) {
            return p.isAlive() && !Iceman.iceForm(p) && p.level()==fistWorld &&
                FISTS.getOrDefault(p.getId(),Long.MIN_VALUE)>p.level().getGameTime();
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
        private static final java.util.Map<Integer,Long> PUNCHES=new java.util.HashMap<>();
        private static net.minecraft.client.multiplayer.ClientLevel punchWorld;
        private static final java.util.Map<Integer,Long> ARC_UNTIL=new java.util.HashMap<>();
        private static net.minecraft.client.multiplayer.ClientLevel arcWorld;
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
            ARC_UNTIL.clear();
            arcWorld=null;
        }
        private static void beginPunch(int actor,long start) {
            var level=net.minecraft.client.Minecraft.getInstance().level;
            if (level==null) return;
            if (level!=punchWorld) { punchWorld=level; PUNCHES.clear(); }
            long now=level.getGameTime();
            PUNCHES.entrySet().removeIf(entry -> now-entry.getValue()>=Iceman.PUNCH_DURATION);
            PUNCHES.put(actor,Math.min(now,start));
        }
        private static float punchProgress(Player p,float partial) {
            if (p.level()!=punchWorld) return -1;
            Long started=PUNCHES.get(p.getId());
            if (started==null) return -1;
            float elapsed=p.level().getGameTime()-started+partial;
            if (elapsed<0 || elapsed>=Iceman.PUNCH_DURATION) return -1;
            return elapsed/Iceman.PUNCH_DURATION;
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
            var label=Component.literal(cold+"/"+Iceman.maxCold(mc.player));
            int labelSide=left ? x+9 : x-3;
            if(bodyCapacity>0) {
                int bodyX=left ? x+w+4 : x-8;
                labelSide=left ? bodyX+7 : bodyX-3;
                drawBodyMeter(g,mc.font,bodyX,y,h,bodyCapacity,left,labelSide);
            }
            g.drawString(mc.font,label,left?labelSide:labelSide-mc.font.width(label),y+h-9,0xFFCFE6F5,true);
        }

        private static void drawBodyMeter(net.minecraft.client.gui.GuiGraphics g,net.minecraft.client.gui.Font font,
                int x,int y,int h,int capacity,boolean left,int labelSide) {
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
            String value=Integer.toString(tenths/10);
            if(tenths%10!=0) value+="."+(tenths%10);
            var label=Component.literal(value+"/"+capacity);
            g.drawString(font,label,left?labelSide:labelSide-font.width(label),y+h-20,bright,true);
        }
    }
}
