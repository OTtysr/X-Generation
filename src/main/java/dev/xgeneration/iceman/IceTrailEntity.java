package dev.xgeneration.iceman;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import java.util.UUID;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import net.minecraftforge.registries.RegistryObject;

/** Temporary walkable ice sheet or a purely decorative flight ribbon. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceTrailEntity extends Entity {
    static final int LIFE = 100, FLIGHT_LIFE = 20;
    static final float THICKNESS = .125f;
    public static final double LIVE_SLAB_REACH_SQR = 8.2;
    private static final byte DRY = 1, WATER = 2, FLIGHT = 3, FROST_DRY = 4, FROST_WATER = 5, FROST_WALL = 6;
    public static final RegistryObject<EntityType<IceTrailEntity>> TYPE =
            RegistryObject.create(XGeneration.id("ice_trail_sheet"), ForgeRegistries.ENTITY_TYPES);
    private static final EntityDataAccessor<Byte> SURFACE =
            SynchedEntityData.defineId(IceTrailEntity.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Long> EXPIRY =
            SynchedEntityData.defineId(IceTrailEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Vector3f> FLIGHT_DELTA =
            SynchedEntityData.defineId(IceTrailEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Integer> FLIGHT_OWNER =
            SynchedEntityData.defineId(IceTrailEntity.class, EntityDataSerializers.INT);
    static final int WATER_VISUAL_DEFAULT=0, WATER_VISUAL_SUPPORT=1, WATER_VISUAL_CENTER=2;
    private static final int WATER_VISUAL_ROUTE=3;
    private static final EntityDataAccessor<Byte> WATER_VISUAL =
            SynchedEntityData.defineId(IceTrailEntity.class,EntityDataSerializers.BYTE);
    // Not needed for collision/rendering on the client, and never persisted.
    private UUID creator;

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.ENTITY_TYPES, TYPE.getId(),
                () -> EntityType.Builder.<IceTrailEntity>of(IceTrailEntity::new, MobCategory.MISC)
                        .sized(1f, THICKNESS).noSave().noSummon().fireImmune()
                        .clientTrackingRange(4).updateInterval(Integer.MAX_VALUE)
                        .build(TYPE.getId().toString()));
    }

    public IceTrailEntity(EntityType<? extends IceTrailEntity> type, Level level) {
        super(type, level);
        setNoGravity(true);
        noPhysics = true;
    }

    @Override protected void defineSynchedData() {
        entityData.define(SURFACE, (byte) 0);
        entityData.define(EXPIRY, 0L);
        entityData.define(FLIGHT_DELTA, new Vector3f());
        entityData.define(FLIGHT_OWNER,-1);
        entityData.define(WATER_VISUAL,(byte)WATER_VISUAL_DEFAULT);
    }

    void initialize(UUID owner, boolean water, long expiry, double x, double y, double z) {
        creator = owner;
        setPos(x, y, z);
        entityData.set(EXPIRY, expiry);
        entityData.set(SURFACE, water ? WATER : DRY);
    }

    /** Visual metadata only: native walkable support and lifetime do not use it. */
    void waterVisual(int mode) {
        if (!water() || frost() || mode==WATER_VISUAL_DEFAULT) return;
        int previous=Byte.toUnsignedInt(entityData.get(WATER_VISUAL));
        if (mode==WATER_VISUAL_SUPPORT && previous!=WATER_VISUAL_DEFAULT) return;
        if (previous>=WATER_VISUAL_ROUTE) return;
        if (mode!=previous) entityData.set(WATER_VISUAL,(byte)mode);
    }

    static int waterRoute(Vec3 dir) {
        return WATER_VISUAL_ROUTE+((int)Math.round(Math.atan2(dir.z,dir.x)/(Math.PI*.25))&7);
    }

    public boolean visualWaterSupportOnly() {
        return entityData.get(WATER_VISUAL)==WATER_VISUAL_SUPPORT;
    }

    public Vec3 visualWaterDirection() {
        int index=Byte.toUnsignedInt(entityData.get(WATER_VISUAL))-WATER_VISUAL_ROUTE;
        if (index<0 || index>7) return Vec3.ZERO;
        double angle=index*Math.PI*.25;
        return new Vec3(Math.cos(angle),0,Math.sin(angle));
    }

    void initializeFlight(Vec3 start, Vec3 delta, long expiry, int ownerId) {
        entityData.set(FLIGHT_OWNER,ownerId);
        setPos(start);
        entityData.set(FLIGHT_DELTA, new Vector3f((float) delta.x, (float) delta.y, (float) delta.z));
        entityData.set(EXPIRY, expiry);
        entityData.set(SURFACE, FLIGHT);
    }

    boolean ownedBy(Entity actor) { return actor.getUUID().equals(creator); }

    void keepAlive(long expiry) {
        // Preserve the whole 5s window without publishing an expiry update every tick.
        if (!flight() && expiry - entityData.get(EXPIRY) >= 5) entityData.set(EXPIRY, expiry);
    }

    public boolean flight() { return entityData.get(SURFACE) == FLIGHT; }

    public int flightOwnerId() { return entityData.get(FLIGHT_OWNER); }

    public Vec3 flightDelta() {
        Vector3f v = entityData.get(FLIGHT_DELTA);
        return new Vec3(v.x, v.y, v.z);
    }

    static AABB flightBounds(Vec3 start, Vec3 delta) {
        return new AABB(start, start.add(delta)).inflate(.38, .0625, .38);
    }

    @Override public AABB getBoundingBoxForCulling() {
        if (!flight()) return super.getBoundingBoxForCulling();
        Vec3 start = position(), delta = flightDelta();
        // Embeddium tests this box before calling the entity renderer. Include the
        // snow forks and the live slab here, never in the entity's collision box.
        AABB bounds = flightBounds(start, delta).inflate(1.52, .64, 1.52);
        int owner = flightOwnerId();
        if (owner < 0 || remainingTicks() < 14 || !(level().getEntity(owner) instanceof Player rider)
                || !IceStatus.clientGliding(rider)) return bounds;
        Vec3 end = start.add(delta).add(0, .18, 0);
        // Bound interpolated feet to the same attachment reach as leadingSlab;
        // a teleport must not briefly invalidate culling across the whole map.
        AABB reach = new AABB(end, end).inflate(Math.sqrt(LIVE_SLAB_REACH_SQR));
        AABB sweptFeet = new AABB(rider.getPosition(0), rider.position()).inflate(.001);
        if (!reach.intersects(sweptFeet)) return bounds;
        return bounds.minmax(sweptFeet.intersect(reach).inflate(1.52, .64, 1.52));
    }

    void initializeFrost(UUID owner, boolean water, long expiry, double x, double y, double z) {
        creator = owner;
        setPos(x, y, z);
        entityData.set(EXPIRY, expiry);
        entityData.set(SURFACE, water ? FROST_WATER : FROST_DRY);
    }

    void initializeWallFrost(UUID owner, Direction face, long expiry, Vec3 center) {
        creator = owner;
        entityData.set(EXPIRY, expiry);
        entityData.set(SURFACE, (byte) (FROST_WALL + face.get2DDataValue()));
        setPos(center);
    }

    public boolean wallFrost() {
        int mode = entityData.get(SURFACE);
        return mode >= FROST_WALL && mode < FROST_WALL + 4;
    }

    public Direction frostFace() {
        return wallFrost() ? Direction.from2DDataValue(entityData.get(SURFACE) - FROST_WALL) : Direction.UP;
    }

    static AABB wallFrostBounds(Vec3 center, Direction face) {
        double hx = face.getAxis() == Direction.Axis.X ? .004 : .5;
        double hz = face.getAxis() == Direction.Axis.Z ? .004 : .5;
        return new AABB(center.x-hx, center.y-.5, center.z-hz, center.x+hx, center.y+.5, center.z+hz);
    }

    @Override protected AABB makeBoundingBox() {
        return wallFrost() ? wallFrostBounds(position(), frostFace()) : super.makeBoundingBox();
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (SURFACE.equals(accessor)) setBoundingBox(makeBoundingBox());
    }

    public boolean frost() {
        byte mode = entityData.get(SURFACE);
        return mode == FROST_DRY || mode == FROST_WATER || wallFrost();
    }

    public boolean water() {
        byte mode = entityData.get(SURFACE);
        return mode == WATER || mode == FROST_WATER;
    }

    public int remainingTicks() {
        long expiry = entityData.get(EXPIRY);
        int lifetime = flight() ? FLIGHT_LIFE : LIFE;
        return expiry == 0 ? lifetime : (int) Math.max(0, Math.min(lifetime, expiry - level().getGameTime()));
    }

    public boolean active() {
        return entityData.get(SURFACE) != 0 && isAlive() && (level().isClientSide || remainingTicks() > 0);
    }

    @Override public boolean canBeCollidedWith() { return !flight() && !frost() && active(); }
    @Override public boolean isPickable() { return false; }
    @Override public boolean isPushable() { return false; }
    @Override public boolean isAttackable() { return false; }
    @Override public boolean isPushedByFluid() { return false; }
    @Override public boolean canChangeDimensions() { return false; }
    @Override public boolean hurt(DamageSource source, float amount) { return false; }

    @Override public void tick() {
        super.tick();
        if (level().isClientSide) return;
        if (!active()) {
            discard();
        } else if (wallFrost() && (tickCount + getId()) % 4 == 0) {
            Direction face = frostFace();
            BlockPos support = BlockPos.containing(position().add(
                    -.035 * face.getStepX(), 0, -.035 * face.getStepZ()));
            BlockPos outside = support.relative(face);
            if (!level().hasChunkAt(support) || !level().hasChunkAt(outside)
                    || !level().getBlockState(support).isFaceSturdy(level(), support, face)
                    || !level().getBlockState(outside).isAir()) discard();
        }
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
