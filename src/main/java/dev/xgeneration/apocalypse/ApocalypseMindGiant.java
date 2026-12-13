package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.Tags;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.*;
import java.util.function.Supplier;

/** A mental projection: read only surface states; never remove, duplicate, or restore world blocks. */
public final class ApocalypseMindGiant {
    static final int OFF = 0, AIM = 1, LIFT = 2, SLAM = 3, FLIP = 4;
    static final int RISE_TICKS = 12, FALL_TICKS = 16, MAX_TILES = 37;
    private static final int WINDOW = 120, LIMIT = 16;
    private static final Map<UUID, Cast> ACTIVE = new HashMap<>();
    private static final Map<UUID, Cast> RIDING = new HashMap<>();
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            XGeneration.id("mind_giant"), () -> "1", "1"::equals, "1"::equals);

    private ApocalypseMindGiant() {}

    static void register() {
        CHANNEL.registerMessage(0, Frame.class, Frame::encode, Frame::decode, Frame::handle,
                Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    record Tile(int x, int y, int z, int state) {}
    record Frame(int owner, UUID uuid, ResourceLocation world, int stage, long started, Vec3 origin,
                 Vec3 destination, List<Tile> tiles) {
        void encode(FriendlyByteBuf out) {
            out.writeVarInt(owner); out.writeUUID(uuid); out.writeResourceLocation(world);
            out.writeByte(stage); out.writeLong(started);
            put(out, origin); put(out, destination);
            out.writeByte(tiles.size());
            for (Tile tile : tiles) {
                out.writeByte(tile.x); out.writeByte(tile.y); out.writeByte(tile.z); out.writeVarInt(tile.state);
            }
        }
        static Frame decode(FriendlyByteBuf in) {
            int id = in.readVarInt(); UUID uuid = in.readUUID(); ResourceLocation world = in.readResourceLocation();
            int phase = in.readUnsignedByte(); long time = in.readLong();
            Vec3 from = read(in), to = read(in);
            int n = in.readUnsignedByte();
            if (phase > FLIP || n > MAX_TILES) throw new IllegalArgumentException("Invalid terrain projection");
            List<Tile> cells = new ArrayList<>(n);
            for (int i = 0; i < n; i++) cells.add(new Tile(in.readByte(), in.readByte(), in.readByte(), in.readVarInt()));
            return new Frame(id, uuid, world, phase, time, from, to, List.copyOf(cells));
        }
        private static void put(FriendlyByteBuf out, Vec3 v) { out.writeDouble(v.x); out.writeDouble(v.y); out.writeDouble(v.z); }
        private static Vec3 read(FriendlyByteBuf in) { return new Vec3(in.readDouble(), in.readDouble(), in.readDouble()); }
        void handle(Supplier<NetworkEvent.Context> context) {
            NetworkEvent.Context ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> ApocalypseMindGiantClient.receive(this)));
            ctx.setPacketHandled(true);
        }

        // Shared by server movement and the client terrain renderer. Time is level ticks, not wall-time.
        Vec3 position(double time) {
            double age = Math.max(0, time - started);
            if (stage == LIFT) {
                double t = Math.min(1, age / RISE_TICKS);
                return origin.add(0, 6 * t * (2 - t), 0);
            }
            if (stage == SLAM || stage == FLIP) {
                double t = Math.min(1, age / FALL_TICKS);
                return origin.add(0,6,0).lerp(destination, t).add(0, 4 * 4 * t * (1 - t), 0);
            }
            return origin;
        }
        float angle(double time) {
            return stage == FLIP ? (float)(Math.PI * Mth.clamp((time - started) / 12d, 0, 1)) : 0;
        }
    }

    private static final class Cast {
        final ServerLevel level;
        final Map<UUID, Vec3> riders = new LinkedHashMap<>();
        Frame frame;
        Cast(ServerPlayer p) {
            level = p.serverLevel();
            frame = new Frame(p.getId(),p.getUUID(),level.dimension().location(),AIM,level.getGameTime(),
                    p.position(), p.position(), List.of());
        }
        void change(int stage, Vec3 origin, Vec3 end, List<Tile> tiles) {
            frame = new Frame(frame.owner, frame.uuid, frame.world, stage, level.getGameTime(), origin, end, tiles);
            send();
        }
        void send() {
            for (ServerPlayer viewer : level.players()) {
                if (viewer.connection != null && (frame.stage == OFF || viewer.getUUID().equals(frame.uuid)
                        || viewer.distanceToSqr(frame.origin) <= 96 * 96 || viewer.distanceToSqr(frame.destination) <= 96 * 96))
                    CHANNEL.send(PacketDistributor.PLAYER.with(() -> viewer), frame);
            }
        }
    }

    static boolean active(ServerPlayer p) {
        Cast c = ACTIVE.get(p.getUUID());
        return c != null && c.level == p.level();
    }

    static boolean carrying(Entity e) {
        Cast c = RIDING.get(e.getUUID());
        return c != null && c.level == e.level();
    }

    static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || p.isPassenger() || p.isSleeping()) { clear(p); return false; }
        Cast c = ACTIVE.get(p.getUUID());
        if (c != null && c.level != p.level()) { clear(p); return false; }
        if (c == null) {
            if (view(p).y - p.getEyeY() < 2) { hint(p, "心象巨神：头顶空间不足"); return false; }
            c = new Cast(p);
            ACTIVE.put(p.getUUID(), c);
            c.send();
            sound(c.level, p.position(), SoundEvents.BEACON_ACTIVATE, .6f);
            hint(p, "心象巨神 · 瞄准地面，再按一次举起地块");
            return true;
        }
        if (c.frame.stage == AIM) {
            BlockPos ground = aim(p);
            if (ground == null) { hint(p, "心象巨神：请瞄准视野内的实心地面"); return false; }
            List<Tile> tiles = snapshot(c.level, ground);
            if (tiles.isEmpty()) { hint(p, "心象巨神：这里没有可投影的地面"); return false; }
            Vec3 center = Vec3.atBottomCenterOf(ground.above());
            c.change(LIFT, center, center, tiles);
            capture(p,c);
            sound(c.level,center,SoundEvents.IRON_GOLEM_ATTACK,.65f);
            hint(p, "心象巨神 · 再按投向准星，潜行按下原地翻覆");
            return true;
        }
        if (c.frame.stage != LIFT) return false;
        if (c.level.getGameTime() - c.frame.started < RISE_TICKS) {
            hint(p, "地块正在升起"); return false;
        }
        boolean flip = p.isShiftKeyDown();
        BlockPos ground = flip ? null : aim(p);
        if (!flip && ground == null) { hint(p,"瞄准落点，或潜行翻覆"); return false; }
        Vec3 destination = flip ? c.frame.origin : Vec3.atBottomCenterOf(ground.above());
        if (destination.distanceToSqr(c.frame.origin) > 40 * 40) { hint(p,"落点不能离地块超过 40 格"); return false; }
        c.change(flip ? FLIP : SLAM, c.frame.origin, destination, c.frame.tiles);
        sound(c.level, c.frame.origin.add(0,6,0), SoundEvents.TRIDENT_THROW, .5f);
        return true;
    }

    static Vec3 view(net.minecraft.world.entity.player.Player p) {
        Vec3 eye = p.getEyePosition();
        Vec3 roof = eye.add(0, Math.max(0,Math.min(12, p.level().getMaxBuildHeight() - eye.y - 1)), 0);
        Vec3 clipped = p.level().clip(new ClipContext(eye, roof, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,p)).getLocation();
        Vec3 high = eye.add(0, Math.max(0, clipped.y - eye.y - .4), 0);
        // Stand behind the avatar so the caster can see the giant, not just the top of its helmet.
        Vec3 back = Vec3.directionFromRotation(0, p.getYRot()).scale(-1);
        Vec3 end = high.add(back.scale(5.35));
        if (!p.level().hasChunkAt(BlockPos.containing(end))
                || !p.level().getWorldBorder().isWithinBounds(BlockPos.containing(end))) return high;
        var rear = p.level().clip(new ClipContext(high, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,p));
        return high.add(back.scale(Math.max(0, high.distanceTo(rear.getLocation()) - .35)));
    }

    static float pitch(float xRot) { return Mth.clamp(xRot + 26.4f, 15f, 87f); }

    static BlockPos aim(net.minecraft.world.entity.player.Player p) {
        Vec3 eye = view(p);
        Vec3 dir = Vec3.directionFromRotation(pitch(p.getXRot()),p.getYRot());
        int reach = 48;
        for (int i = 1; i <= reach; i++) {
            BlockPos pos = BlockPos.containing(eye.add(dir.scale(i)));
            if (!p.level().hasChunkAt(pos) || !p.level().getWorldBorder().isWithinBounds(pos)) { reach = i-1; break; }
        }
        var hit = p.level().clip(new ClipContext(eye, eye.add(dir.scale(reach)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() == HitResult.Type.BLOCK ? hit.getBlockPos() : null;
    }

    /** At most 37 exposed full blocks. Never inspect block-entity data or reveal underground layers. */
    static List<Tile> snapshot(ServerLevel level, BlockPos anchor) {
        List<Tile> result = new ArrayList<>(MAX_TILES);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            if (x*x + z*z > 10) continue;
            BlockPos column = anchor.offset(x, 0, z);
            if (!level.hasChunkAt(column) || !level.getWorldBorder().isWithinBounds(column)) continue;
            for (int y = 2; y >= -2; y--) {
                BlockPos pos = column.offset(0,y,0);
                var state = level.getBlockState(pos);
                if (state.isAir() || state.getCollisionShape(level, pos).isEmpty()) continue;
                if (!state.hasBlockEntity() && state.getRenderShape() == RenderShape.MODEL
                        && state.getFluidState().isEmpty() && state.isCollisionShapeFullBlock(level,pos)
                        && level.getBlockState(pos.above()).getCollisionShape(level,pos.above()).isEmpty())
                    result.add(new Tile(x,y,z,Block.getId(state)));
                break;
            }
        }
        return List.copyOf(result);
    }

    private static boolean hostile(ServerPlayer p, Mob m) {
        return m.isAlive() && !m.isInvulnerable() && !m.isSpectator() && !m.isPassenger() && !m.isVehicle()
                && (m instanceof Enemy || m.getTarget() == p)
                && !p.isAlliedTo(m) && !m.isAlliedTo(p)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID()!=null)
                && !m.getPersistentData().contains("VenomMinion") && !ApocalypseHorsemen.isHorseman(m) && !ApocalypsePossession.occupied(m);
    }

    private static boolean boss(Mob m) {
        return m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden
                || m instanceof ElderGuardian || m.getMaxHealth() >= 150 || m.getType().is(Tags.EntityTypes.BOSSES);
    }

    private static void capture(ServerPlayer p, Cast c) {
        Vec3 center = c.frame.origin;
        List<Mob> nearby = c.level.getEntitiesOfClass(Mob.class, new AABB(center,center).inflate(4,4,4),
                m -> hostile(p,m) && !boss(m) && !carrying(m));
        nearby.sort(Comparator.comparingDouble(m -> m.distanceToSqr(center)));
        for (Mob m : nearby) {
            if (c.riders.size() >= LIMIT) break;
            Vec3 d = m.position().subtract(center);
            boolean onSlab = c.frame.tiles.stream().anyMatch(t -> Math.abs(d.x - t.x) <= .5
                    && Math.abs(d.z - t.z) <= .5 && Math.abs(d.y - t.y) <= .8);
            if (!onSlab || !safe(c.level, m, m.getBoundingBox().expandTowards(0,6,0))) continue;
            c.riders.put(m.getUUID(),d);
            RIDING.put(m.getUUID(),c);
            m.getNavigation().stop();
        }
    }

    static void tick(ServerPlayer p) {
        Cast c = ACTIVE.get(p.getUUID());
        if (c == null) return;
        if (p.level() != c.level || !p.isAlive() || p.isSpectator() || p.isPassenger() || p.isSleeping()
                || view(p).y - p.getEyeY() < 2 || p.distanceToSqr(c.frame.origin) > 60 * 60) {
            clear(p); return;
        }
        long now = c.level.getGameTime(), age = now - c.frame.started;
        boolean flying = c.frame.stage == FLIP || c.frame.stage == SLAM;
        if (!flying && age >= WINDOW) { clear(p); return; }
        if (age % 20 == 0) c.send(); // Refresh spectators entering tracking distance.
        if (c.frame.stage == AIM) return;
        Vec3 at = c.frame.position(now);
        boolean arrived = flying && age >= FALL_TICKS;
        var it = c.riders.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!(c.level.getEntity(entry.getKey()) instanceof Mob m) || !hostile(p,m) || boss(m)
                    || !carry(c, m, at, entry.getValue(), now, arrived)) {
                RIDING.remove(entry.getKey(),c);
                it.remove();
            }
        }
        if (arrived) {
            impact(p,c);
            clear(p);
        }
    }

    private static boolean safe(ServerLevel l, Mob m, AABB b) {
        AABB box = b.deflate(.001);
        return box.minY >= l.getMinBuildHeight() && box.maxY < l.getMaxBuildHeight()
                && l.hasChunksAt(BlockPos.containing(box.minX,box.minY,box.minZ),
                        BlockPos.containing(box.maxX,box.maxY,box.maxZ))
                && l.getWorldBorder().isWithinBounds(box)
                && !l.getBlockCollisions(m,box).iterator().hasNext();
    }

    private static boolean carry(Cast c, Mob m, Vec3 origin, Vec3 offset, long now, boolean arrived) {
        double a = c.frame.angle(now), cos = Math.cos(a), sin = Math.sin(a);
        double h = m.getBbHeight() * .5;
        Vec3 pos = origin.add(offset.x * cos - (offset.y+h) * sin,
                offset.x * sin + (offset.y+h) * cos - h, offset.z);
        if (arrived || (c.frame.stage == FLIP && now - c.frame.started >= 12))
            pos = new Vec3(pos.x, Math.max(pos.y, c.frame.destination.y), pos.z);
        Vec3 delta = pos.subtract(m.position());
        if (delta.lengthSqr() > 36 || !safe(c.level,m,m.getBoundingBox().expandTowards(delta))) return false;
        m.getNavigation().stop();
        m.setPos(pos);
        m.setDeltaMovement(Vec3.ZERO);
        m.fallDistance = 0;
        m.hurtMarked = true;
        return true;
    }

    private static void impact(ServerPlayer p, Cast c) {
        Vec3 at = c.frame.destination;
        var mobs = c.level.getEntitiesOfClass(Mob.class,new AABB(at,at).inflate(5.5,5,5.5), m -> hostile(p,m));
        mobs.sort(Comparator.comparingDouble(m -> m.distanceToSqr(at)));
        Set<UUID> damaged = new HashSet<>();
        for (Mob m : mobs) {
            if (damaged.size() >= 32) break;
            if (m.distanceToSqr(at) > 5.5*5.5 || !damaged.add(m.getUUID())) continue;
            Vec3 old = m.getDeltaMovement();
            boolean fixed = boss(m);
            float damage = c.riders.containsKey(m.getUUID()) ? 34f : 26f;
            m.hurt(p.damageSources().indirectMagic(p,p),damage);
            if (fixed) m.setDeltaMovement(old);
            else if (m.isAlive()) m.setDeltaMovement(m.position().subtract(at).normalize().scale(1.25).add(0,.65,0));
            m.hurtMarked = true;
        }
        sound(c.level,at,SoundEvents.GENERIC_EXPLODE,.6f);
        c.level.sendParticles(ParticleTypes.CLOUD,at.x,at.y+.35,at.z,52,2.5,.35,2.5,.18);
        c.level.sendParticles(ParticleTypes.ELECTRIC_SPARK,at.x,at.y+.7,at.z,30,2.8,.65,2.8,.25);
    }

    static void clear(ServerPlayer p) {
        Cast c = ACTIVE.remove(p.getUUID());
        if (c == null) return;
        c.riders.keySet().forEach(id -> RIDING.remove(id,c));
        c.riders.clear();
        c.change(OFF,Vec3.ZERO,Vec3.ZERO,List.of());
    }

    private static void hint(ServerPlayer p, String s) { p.displayClientMessage(Component.literal(s),true); }
    private static void sound(ServerLevel l, Vec3 pos, net.minecraft.sounds.SoundEvent s, float pitch) {
        l.playSound(null,pos.x,pos.y,pos.z,s,SoundSource.PLAYERS,1.1f,pitch);
    }
}
