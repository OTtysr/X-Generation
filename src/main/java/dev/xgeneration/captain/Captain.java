package dev.xgeneration.captain;

import dev.xgeneration.XGeneration;
import java.util.*;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.*;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import dev.xgeneration.r6.R6BoneCollider;
import net.minecraft.world.item.*;
import static dev.xgeneration.captain.CaptainAction.*;
import net.minecraft.world.phys.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.entity.player.*;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import net.minecraftforge.registries.*;
import net.threetag.palladium.power.SuperpowerUtil;

@Mod.EventBusSubscriber(modid=XGeneration.ID)
public final class Captain {
    private static final DeferredRegister<Item> ITEMS=DeferredRegister.create(ForgeRegistries.ITEMS,XGeneration.ID);
    public static final RegistryObject<Item> SHIELD=ITEMS.register("vibranium_shield",()->new Item(new Item.Properties().stacksTo(1).rarity(Rarity.EPIC)){
        @Override public void initializeClient(java.util.function.Consumer<net.minecraftforge.client.extensions.common.IClientItemExtensions> out){
            DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->out.accept(CaptainClient.extension()));
        }
    });
    private static final String PROTOCOL = "6-" + CaptainAction.mode().id();
    static final SimpleChannel NET = NetworkRegistry.newSimpleChannel(XGeneration.id("captain"),
        () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
    record Input(int keys){}
    record Frame(int id, CaptainAction action, int age, Vec3 point, boolean returning, int[] marks) {
        void write(FriendlyByteBuf b) {
            b.writeVarInt(id);
            b.writeEnum(action);
            b.writeVarInt(age);
            if (action == FLIGHT) {
                b.writeDouble(point.x).writeDouble(point.y).writeDouble(point.z);
                b.writeBoolean(returning);
            }
            if (action == AIM) b.writeVarIntArray(marks);
        }
        static Frame read(FriendlyByteBuf b) {
            int id = b.readVarInt();
            var action = b.readEnum(CaptainAction.class);
            int age = b.readVarInt();
            Vec3 point = action == FLIGHT ? new Vec3(b.readDouble(), b.readDouble(), b.readDouble()) : Vec3.ZERO;
            return new Frame(id, action, age, point, action == FLIGHT && b.readBoolean(),
                action == AIM ? b.readVarIntArray(3) : new int[0]);
        }
    }

    public static void register(IEventBus bus) {
        // Resolve bundled SDK tracks once, before any player's first shield interaction.
        CaptainAction.values();
        ITEMS.register(bus);
        NET.registerMessage(0, Input.class, (m,b) -> b.writeByte(m.keys), b -> new Input(b.readUnsignedByte()), (m,c) -> {
            var ctx = c.get();
            ctx.enqueueWork(() -> {
                ServerPlayer p = ctx.getSender();
                if (p != null && active(p)) STATES.computeIfAbsent(p, State::new).control.input(m.keys, p.tickCount);
            });
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        NET.registerMessage(1, Frame.class, Frame::write, Frame::read, (m,c) -> {
            var ctx = c.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CaptainClient.receive(m)));
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static boolean active(Player p) {
        return p != null && p.isAlive() && !p.isSpectator() && p.getMainHandItem().is(SHIELD.get())
            && SuperpowerUtil.getSuperpowerIds(p).contains(XGeneration.id("captain_america"));
    }

    private static final Map<ServerPlayer, State> STATES = new HashMap<>();
    @SubscribeEvent public static void attack(AttackEntityEvent e) {
        if (active(e.getEntity())) e.setCanceled(true);
    }

    @SubscribeEvent public static void defend(LivingAttackEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        Vec3 src = e.getSource().getSourcePosition();
        if (s == null || !active(p) || !s.control.action().guarding() || src == null
            || e.getSource().is(DamageTypeTags.BYPASSES_SHIELD)) return;
        if (src.subtract(p.position()).multiply(1, 0, 1).dot(p.getLookAngle()) > 0) {
            e.setCanceled(true);
            s.control.impact();
            s.sound(SoundEvents.SHIELD_BLOCK, .8f, 1);
        }
    }

    @SubscribeEvent public static void logout(PlayerEvent.PlayerLoggedOutEvent e) { STATES.remove(e.getEntity()); }
    @SubscribeEvent public static void clone(PlayerEvent.Clone e) { STATES.remove(e.getOriginal()); }
    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || !(e.player instanceof ServerPlayer p)) return;
        State s = STATES.get(p);
        if (s == null) return;
        if (!active(p) || s.world != p.level() || s.stack != p.getMainHandItem()) {
            s.sync(READY, 0);
            STATES.remove(p);
        } else s.tick();
    }

    private static final class State {
        final ServerPlayer p;
        final net.minecraft.world.level.Level world;
        final ItemStack stack;
        final ShieldControl control = new ShieldControl();
        final ShieldFlight flight;

        State(ServerPlayer player) {
            p = player;
            world = p.level();
            stack = p.getMainHandItem();
            flight = new ShieldFlight(p);
        }

        void sound(SoundEvent sound, float volume, float pitch) {
            world.playSound(null, p.blockPosition(), sound, SoundSource.PLAYERS, volume, pitch);
        }

        void sync(CaptainAction action, int age) {
            NET.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(() -> p),
                new Frame(p.getId(), action, age, flight.point, flight.returning, flight.targets()));
        }

        void strike(CaptainAction action, int age) {
            var boxes = action.timeline.collidersAt(age);
            if (!action.attack() || boxes.isEmpty()) return;
            // Keep the aimed reach. At point blank a target can be below the eye ray but touching the rim.
            LivingEntity victim = flight.ray(3.3, .4f);
            if (victim == null) {
                var local = frames(action.body(age), false).sample(boxes.get(0));
                if (p.getMainArm() == HumanoidArm.LEFT)
                    local = new R6BoneCollider.Obb(mirror(local.frame()), local.hx(), local.hy(), local.hz());
                var rim = R6BoneCollider.toWorld(local, ShieldFlight.root(p), .9375 / 16);
                victim = world.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(2), e -> {
                    var b = e.getBoundingBox();
                    return flight.target(e) && e.position().subtract(p.position()).dot(p.getLookAngle()) >= 0
                        && R6BoneCollider.intersects(rim, new R6BoneCollider.Aabb(b.minX,b.minY,b.minZ,b.maxX,b.maxY,b.maxZ));
                }).stream().min(Comparator.comparingDouble(e -> p.distanceToSqr(e))).orElse(null);
            }
            if (victim == null || !p.hasLineOfSight(victim)) return;
            if (action != CUT && victim.getLastHurtByMob() == p) victim.invulnerableTime = Math.min(10, victim.invulnerableTime);
            if (victim.hurt(p.damageSources().playerAttack(p), action == CUT ? 5 : action == REVERSE ? 7 : 9)) {
                sound(SoundEvents.SHIELD_BLOCK, .52f, action == BASH ? .68f : 1.36f);
                if (action == BASH) victim.knockback(1.3, p.getX() - victim.getX(), p.getZ() - victim.getZ());
            }
        }

        // Only the authoritative server tick consumes the SDK cues. Rendering never replays them.
        void events(CaptainAction action, int age) {
            if (age > action.duration) return;
            for (var cue : action.timeline.eventsBetween(age - 1, age)) {
                switch (cue.kind()) {
                    case SOUND -> {
                        var id = net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(cue.id().namespace(), cue.id().path());
                        var event = ForgeRegistries.SOUND_EVENTS.getValue(id);
                        if (event != null) sound(event, cue.volume().floatValue(), cue.pitch().floatValue());
                    }
                    case MARKER -> {
                        if (cue.id().path().equals("captain/contact")) strike(action, age);
                        if (action == CAST && cue.id().path().equals("captain/release")) {
                            flight.launch();
                            control.released(p.tickCount);
                        }
                    }
                    default -> {}
                }
            }
        }

        void tick() {
            var old = control.action();
            int now = p.tickCount;
            control.tick(now);
            if (old == FLIGHT && flight.advance(control.age(now))) control.caught(now);
            var action = control.action();
            int age = control.age(now);
            boolean marked = action == AIM && flight.mark();
            if (action == CAST && age == 0) flight.lock();
            if (action != AIM && action != CAST && action != FLIGHT) flight.clear();
            if (action != READY) events(action, age);
            action = control.action();
            if (old != action || marked || action == FLIGHT || (action != READY && age % 5 == 0))
                sync(action, control.age(now));
            if (control.disposable(now)) STATES.remove(p);
        }
    }
}
