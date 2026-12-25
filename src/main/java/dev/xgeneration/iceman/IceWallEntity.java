package dev.xgeneration.iceman;

import dev.xgeneration.XGeneration;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Vector3f;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import net.minecraftforge.registries.RegistryObject;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Temporary collision and rendering, without a placed block or an item. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceWallEntity extends Entity {
    public static final int LIFE = 120, GROUND_WALL_LIFE = 180;
    public static final int CRYSTAL_BUILD_TICKS = 8, STROKE_SEED_TICKS = 3, RADIAL_RISE_TICKS = 5;
    public static final int SURGE_RISE_TICKS = 5;
    public static final double STROKE_HALF_THICKNESS = .08, STROKE_INITIAL_HEIGHT = .24;
    static final double STROKE_HEIGHT_STEP = .16;
    static final double HALF_THICKNESS = .125;
    public static final double SHIELD_SPIKE_PROTRUSION = .40;
    public static final double SHIELD_HALF_DEPTH=.11;
    public static final int MAX_SHIELD_DURABILITY=20;
    public static final int SHIELD_FRACTURE_STAGES=4;
    public static final float MAX_GROUND_WALL_HEALTH=8f;
    private static final Map<Level,Integer> ROUND_SHIELDS=new WeakHashMap<>();
    private static final Map<Level,Integer> RADIAL_SPIKES=new WeakHashMap<>();
    private static final int AXIS_X = 1, ADVANCED = 2, AXIS_Y = 4, SHORT_EDGE = 8, SEGMENT = 16, STROKE = 32;
    private static final int SHIELD = 64, SHIELD_NEGATIVE = 128;
    public static final RegistryObject<EntityType<IceWallEntity>> TYPE =
            RegistryObject.create(XGeneration.id("ice_wall_barrier"), ForgeRegistries.ENTITY_TYPES);
    private static final EntityDataAccessor<Byte> LAYOUT =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Optional<UUID>> OWNER =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.OPTIONAL_UUID);
    private static final EntityDataAccessor<Long> EXPIRY =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Vector3f> STROKE_DELTA =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Float> STROKE_HEIGHT =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.FLOAT);
    // x/z: outward bearing, length 1 for normal stomp or the synced surge width. y: final height.
    private static final EntityDataAccessor<Vector3f> RADIAL_PROFILE =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Byte> RADIAL_DELAY =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.BYTE);
    // One atomic metadata field keeps the actual collision bottom and top together.
    // Both are offsets above the anchor's grounded final base. Negative X is not an arc.
    private static final EntityDataAccessor<Vector3f> ARC_SPAN =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.VECTOR3);
    // X/Z bearing and Y radius. A positive radius distinguishes the round front shield.
    private static final EntityDataAccessor<Vector3f> ROUND_SHIELD =
            SynchedEntityData.defineId(IceWallEntity.class, EntityDataSerializers.VECTOR3);
    private static final EntityDataAccessor<Integer> SHIELD_DURABILITY =
            SynchedEntityData.defineId(IceWallEntity.class,EntityDataSerializers.INT);
    // The original X/Z+radius field remains intact. Zero means the original upright disc.
    private static final EntityDataAccessor<Float> SHIELD_NORMAL_Y =
            SynchedEntityData.defineId(IceWallEntity.class,EntityDataSerializers.FLOAT);
    private float groundWallHealth=MAX_GROUND_WALL_HEALTH;
    private boolean surgeCage;
    private boolean countedShield, countedRadial;
    @Nullable private List<AABB> shieldChords;
    private List<AABB> radialPrisms=List.of();
    private double lastRadialPrismHeight=-1;
    // Movement uses a higher-fidelity cache independently of projectile tracing.
    private double lastRadialMovementHeight=-1;
    @Nullable private AABB radialMovementBounds;
    @Nullable private List<RadialMovementGeometry.Strip> radialMovementBoxes;
    private double fromShieldRadius, toShieldRadius=-1;
    private long shieldVisualTick;
    private long lastStrokeRaise = Long.MIN_VALUE;
    private double fromArcBottom, fromArcTop, toArcBottom=-1, toArcTop;
    private long arcVisualTick;
    static final class RadialHits {
        final Set<UUID> hit = new HashSet<>();
        // Each surge round owns its own hit set. The shared map only identifies
        // the last actual successful source from this cast, not arbitrary hits.
        final Map<UUID,DamageSource> surgeHits;
        @Nullable final IceTerrain.SurgeCast surgeCast;
        final List<Vec3> admittedRoots=new ArrayList<>();

        RadialHits() { this(null,null); }
        RadialHits(Map<UUID,DamageSource> surgeHits) { this(surgeHits,null); }
        RadialHits(IceTerrain.SurgeCast cast) { this(cast.surgeHits,cast); }
        private RadialHits(Map<UUID,DamageSource> surgeHits,@Nullable IceTerrain.SurgeCast surgeCast) {
            this.surgeHits=surgeHits;
            this.surgeCast=surgeCast;
        }

        void strike(ServerPlayer owner, LivingEntity victim, float damage) {
            UUID id=victim.getUUID();
            if (!hit.add(id)) return;
            DamageSource source=owner.damageSources().playerAttack(owner);
            DamageSource previous=surgeHits==null?null:surgeHits.get(id);
            int cooldown=victim.invulnerableTime;
            // A new actual wave may deal full damage during its OWN preceding
            // row's vanilla hurt window. A successful intervening attack has a
            // different source object, even a melee strike by this same owner.
            boolean repeat=previous!=null && victim.getLastDamageSource()==previous && cooldown>10;
            if (repeat) victim.invulnerableTime=0;
            Vec3 beforeMotion=victim.getDeltaMovement();
            float beforeStompHealth=surgeHits==null ? victim.getHealth()+victim.getAbsorptionAmount() : 0;
            try {
                if (!victim.hurt(source,damage)) return;
                if (surgeHits==null) {
                    Vec3 away=victim.position().subtract(owner.position()).multiply(1,0,1);
                    if (away.lengthSqr()<.0001) away=Vec3.directionFromRotation(0,owner.getYRot());
                    victim.knockback(.82,-away.x,-away.z);
                    victim.hurtMarked=true;
                    if (Iceman.level(owner)>=2 && victim.isAlive() && victim.canFreeze()
                            && victim.getHealth()+victim.getAbsorptionAmount()<beforeStompHealth
                            && !victim.isAlliedTo(owner)) {
                        victim.setTicksFrozen(Math.max(victim.getTicksFrozen(),victim.getTicksRequiredToFreeze()+60));
                        victim.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                                net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN,40,3));
                        IceShatter.showBriefShell(victim,36);
                        IceAttackVisuals.freeze(owner.serverLevel(),victim.position());
                    }
                } else {
                    surgeHits.put(id,source);
                    // Keep normal damage and any ordinary combat feedback unless
                    // the actual nearby terrain accepted a real physical ice cage.
                    // Only then undo this hit's automatic ejection. Do not cancel
                    // the target's prior movement or apply any control effect.
                    if(surgeCast!=null && IceTerrain.trySurgeCage(owner,surgeCast,this,victim)
                            && victim.isAlive() && victim.level()==owner.level()){
                        victim.setDeltaMovement(beforeMotion);
                        victim.hurtMarked=true;
                        if(victim instanceof ServerPlayer player && player.connection!=null)
                            player.connection.send(new net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket(player));
                    }
                }
            } finally {
                // Never permanently erase the target's hurt immunity.
                if (repeat) victim.invulnerableTime=Math.max(cooldown,victim.invulnerableTime);
            }
        }
    }
    private RadialHits radialHits;
    private double lastRadialHitHeight;

    @SubscribeEvent
    public static void register(RegisterEvent event) {
        event.register(ForgeRegistries.Keys.ENTITY_TYPES, TYPE.getId(),
                () -> EntityType.Builder.<IceWallEntity>of(IceWallEntity::new, MobCategory.MISC)
                        .sized(3f, 2f).noSave().noSummon().fireImmune()
                        .clientTrackingRange(6).updateInterval(Integer.MAX_VALUE)
                        .build(TYPE.getId().toString()));
    }

    public IceWallEntity(EntityType<? extends IceWallEntity> type, Level level) {
        super(type, level);
        setNoGravity(true);
        noPhysics = true;
    }

    @Override protected void defineSynchedData() {
        entityData.define(LAYOUT, (byte) 0);
        entityData.define(OWNER, Optional.empty());
        entityData.define(EXPIRY, 0L);
        entityData.define(STROKE_DELTA, new Vector3f());
        entityData.define(STROKE_HEIGHT, 0f);
        entityData.define(RADIAL_PROFILE, new Vector3f());
        entityData.define(RADIAL_DELAY, (byte) 0);
        entityData.define(ARC_SPAN, new Vector3f(-1, 0, 0));
        entityData.define(ROUND_SHIELD, new Vector3f());
        entityData.define(SHIELD_DURABILITY, MAX_SHIELD_DURABILITY);
        entityData.define(SHIELD_NORMAL_Y, 0f);
    }

    void initialize(UUID owner, Direction.Axis normal, boolean advanced, double x, double y, double z) {
        prepare(normal, advanced, false, 0, x, y, z);
        activate(owner, level().getGameTime() + lifetimeTicks());
    }

    /** Compact one-grid-edge profile used when drawing with a beam. */
    void initializeSegment(UUID owner, Direction.Axis normal, boolean advanced, double x, double y, double z) {
        entityData.set(LAYOUT, (byte) (SEGMENT | (normal == Direction.Axis.X ? AXIS_X : 0)
                | (advanced ? ADVANCED : 0)));
        setPos(x, y, z);
        activate(owner, level().getGameTime() + lifetimeTicks());
    }

    void initializeStroke(UUID owner, boolean advanced, Vec3 center, Vec3 delta) {
        entityData.set(STROKE_DELTA, new Vector3f((float) delta.x, 0, (float) delta.z));
        entityData.set(STROKE_HEIGHT, (float) STROKE_INITIAL_HEIGHT);
        int axis = Math.abs(delta.z) > Math.abs(delta.x) ? AXIS_X : 0;
        entityData.set(LAYOUT, (byte) (SEGMENT | STROKE | axis | (advanced ? ADVANCED : 0)));
        setPos(center);
        activate(owner, level().getGameTime() + lifetimeTicks());
    }

    void initializeArcStroke(UUID owner, boolean advanced, Vec3 center, Vec3 delta, double bottom, double top) {
        setArcSpan(bottom, top, level().getGameTime());
        initializeStroke(owner, advanced, center, delta);
    }

    void initializeRoundShield(UUID owner,Vec3 center,Vec3 normal,double radius) {
        entityData.set(LAYOUT,(byte)(ADVANCED | (Math.abs(normal.x)>Math.abs(normal.z) ? AXIS_X : 0)));
        setPos(center);
        setShieldProfile(normal,radius,level().getGameTime());
        activate(owner,level().getGameTime()+LIFE);
    }

    void growRoundShield(double radius,long now) { setShieldProfile(shieldNormal(),radius,now); }

    private void setShieldProfile(Vec3 normal,double radius,long now) {
        lastStrokeRaise=now;
        entityData.set(SHIELD_NORMAL_Y,(float)normal.y);
        entityData.set(ROUND_SHIELD,new Vector3f((float)normal.x,(float)radius,(float)normal.z));
    }

    boolean mayGrowRoundShield(long now) { return lastStrokeRaise!=now && roundShield(); }

    void initializeRadial(UUID owner, boolean advanced, Vec3 center, Vec3 outward, float height, int delay,
                          RadialHits hits) {
        radialHits = hits;
        surgeCage=hits==null && radialWidthScale(outward)!=1;
        int axis = Math.abs(outward.x) > Math.abs(outward.z) ? AXIS_X : 0;
        entityData.set(LAYOUT, (byte) (axis | (advanced ? ADVANCED : 0)));
        entityData.set(RADIAL_DELAY, (byte) delay);
        entityData.set(RADIAL_PROFILE, new Vector3f((float) outward.x, height, (float) outward.z));
        setPos(center);
        activate(owner, level().getGameTime() + lifetimeTicks());
    }

    void prepareShield(Direction outward, boolean advanced, boolean shortEdge, double x, double y, double z) {
        int profile = SHIELD | (outward.getAxisDirection() == Direction.AxisDirection.NEGATIVE ? SHIELD_NEGATIVE : 0);
        prepare(outward.getAxis(), advanced, shortEdge, profile, x, y, z);
    }

    private void prepare(Direction.Axis normal, boolean advanced, boolean shortEdge, int profile,
                         double x, double y, double z) {
        int axis = switch (normal) {
            case X -> AXIS_X;
            case Y -> AXIS_Y;
            case Z -> 0;
        };
        entityData.set(LAYOUT, (byte) (profile | axis | (advanced ? ADVANCED : 0) | (shortEdge ? SHORT_EDGE : 0)));
        setPos(x, y, z);
    }

    void activate(UUID owner, long expiry) {
        entityData.set(EXPIRY, expiry);
        entityData.set(OWNER, Optional.of(owner));
    }

    public Direction.Axis normalAxis() {
        byte layout = entityData.get(LAYOUT);
        if ((layout & AXIS_Y) != 0) return Direction.Axis.Y;
        return (layout & AXIS_X) != 0 ? Direction.Axis.X : Direction.Axis.Z;
    }

    /** Outward-facing visual profile of a crouching shell, not part of collision. */
    @Nullable
    public Direction shieldFace() {
        int layout = entityData.get(LAYOUT);
        if ((layout & SHIELD) == 0) return null;
        boolean negative = (layout & SHIELD_NEGATIVE) != 0;
        return switch (normalAxis()) {
            case X -> negative ? Direction.WEST : Direction.EAST;
            case Y -> negative ? Direction.DOWN : Direction.UP;
            case Z -> negative ? Direction.NORTH : Direction.SOUTH;
        };
    }

    public boolean advanced() {
        return (entityData.get(LAYOUT) & ADVANCED) != 0;
    }

    public boolean segment() { return (entityData.get(LAYOUT) & SEGMENT) != 0; }

    public boolean stroke() { return (entityData.get(LAYOUT) & STROKE) != 0; }

    public boolean arcStroke() { return stroke() && entityData.get(ARC_SPAN).x >= 0; }

    /** Authoritative lower and upper offsets above the eventual floor. */
    public double arcBottom() { return arcStroke() ? entityData.get(ARC_SPAN).x : 0; }

    public double arcTop() { return arcStroke() ? entityData.get(ARC_SPAN).y : strokeHeight(); }

    /** Render-only interpolation; collision uses the received extents directly. */
    public double arcBottom(float partialTick) { return arcVisualBound(false,partialTick); }

    public double arcTop(float partialTick) { return arcVisualBound(true,partialTick); }

    private double arcVisualBound(boolean top, float partialTick) {
        if (!arcStroke()) return top ? strokeHeight() : 0;
        if (!level().isClientSide || toArcBottom<0) return top ? arcTop() : arcBottom();
        double blend=Mth.clamp(level().getGameTime()-arcVisualTick+partialTick,0,1);
        blend=blend*blend*(3-2*blend);
        return top ? Mth.lerp(blend,fromArcTop,toArcTop) : Mth.lerp(blend,fromArcBottom,toArcBottom);
    }

    private void syncArcVisual() {
        if (!level().isClientSide || !arcStroke()) return;
        fromArcBottom=arcVisualBound(false,0);
        fromArcTop=arcVisualBound(true,0);
        toArcBottom=arcBottom();
        toArcTop=arcTop();
        arcVisualTick=level().getGameTime();
    }

    public boolean roundShield() { return entityData.get(ROUND_SHIELD).y>0; }

    public int shieldDurability() { return roundShield() ? entityData.get(SHIELD_DURABILITY) : 0; }

    /** Derived on both sides from the existing synced durability, not a separate damage state. */
    public int shieldFractureStage() { return fractureStage(shieldDurability()); }

    private static int fractureStage(int durability) {
        int lost=MAX_SHIELD_DURABILITY-durability;
        return lost<=0 || durability<=0 ? 0 : 1+(lost-1)*SHIELD_FRACTURE_STAGES/MAX_SHIELD_DURABILITY;
    }

    /** Only explicitly approved gameplay damage wears down a round shield. */
    public boolean damageRoundShield(float amount) {
        if (!(level() instanceof ServerLevel level) || !roundShield() || isRemoved() || remainingTicks()==0 ||
                !Float.isFinite(amount) || amount<=0) return false;
        int previous=shieldDurability();
        int remaining=Math.max(0,previous-(int)Math.ceil(amount));
        entityData.set(SHIELD_DURABILITY,remaining);
        if (remaining>0) {
            int stage=fractureStage(remaining);
            if (stage>fractureStage(previous)) {
                IceAttackVisuals.shieldCrack(level,position(),shieldNormal(),(float)shieldRadius(),stage);
            }
            return false;
        }
        IceAttackVisuals.shieldShatter(level,position(),shieldNormal(),(float)shieldRadius(),0);
        discard();
        return true;
    }

    /** Replenish existing durability only; no radius or lifetime change and no resurrection. */
    public boolean repairRoundShield(int amount) {
        if (!(level() instanceof ServerLevel) || !roundShield() || isRemoved() || remainingTicks()==0 ||
                amount<=0 || shieldDurability()<=0) return false;
        int previous=shieldDurability();
        int next=previous+Math.min(amount,MAX_SHIELD_DURABILITY-previous);
        if (next<=previous) return false;
        entityData.set(SHIELD_DURABILITY,next);
        return true;
    }

    public double shieldRadius() { return entityData.get(ROUND_SHIELD).y; }

    public double shieldRadius(float partialTick) {
        if (!level().isClientSide || toShieldRadius<0) return shieldRadius();
        double t=Mth.clamp(level().getGameTime()-shieldVisualTick+partialTick,0,1);
        return Mth.lerp(t*t*(3-2*t),fromShieldRadius,toShieldRadius);
    }

    public Vec3 shieldNormal() {
        Vector3f profile=entityData.get(ROUND_SHIELD);
        return new Vec3(profile.x,entityData.get(SHIELD_NORMAL_Y),profile.z).normalize();
    }

    public AABB shieldProjectileBox() {
        return RoundShieldGeometry.projectileBox(position(),shieldNormal(),shieldRadius());
    }

    public void appendShieldCollisions(AABB volume,List<VoxelShape> shapes) {
        if (shieldChords==null) shieldChords=RoundShieldGeometry.chordBoxes(position(),shieldNormal(),shieldRadius());
        for (AABB chord:shieldChords) if (chord.intersects(volume)) shapes.add(Shapes.create(chord));
    }

    public static boolean hasRoundShields(Level level) {
        synchronized (ROUND_SHIELDS) { return ROUND_SHIELDS.containsKey(level); }
    }

    private void countRoundShield() {
        if (countedShield || !roundShield() || !isAddedToWorld()) return;
        countedShield=true;
        synchronized (ROUND_SHIELDS) { ROUND_SHIELDS.merge(level(),1,Integer::sum); }
    }

    public static boolean hasRadialSpikes(Level level) {
        synchronized(RADIAL_SPIKES){return RADIAL_SPIKES.containsKey(level);}
    }

    private void countRadialSpike() {
        if(countedRadial || !radial() || !isAddedToWorld())return;
        countedRadial=true;
        synchronized(RADIAL_SPIKES){RADIAL_SPIKES.merge(level(),1,Integer::sum);}
    }

    @Override public void onAddedToWorld() {
        super.onAddedToWorld();
        countRoundShield();
        countRadialSpike();
    }

    @Override public void onRemovedFromWorld() {
        if (countedShield) {
            countedShield=false;
            synchronized (ROUND_SHIELDS) {
                ROUND_SHIELDS.computeIfPresent(level(),(world,count)->count<=1 ? null : count-1);
            }
        }
        if(countedRadial){
            countedRadial=false;
            synchronized(RADIAL_SPIKES){
                RADIAL_SPIKES.computeIfPresent(level(),(world,count)->count<=1?null:count-1);
            }
        }
        super.onRemovedFromWorld();
    }

    public boolean radial() { return entityData.get(RADIAL_PROFILE).y > 0; }

    public double radialFullHeight() { return entityData.get(RADIAL_PROFILE).y; }

    public Vec3 radialNormal() {
        Vector3f profile = entityData.get(RADIAL_PROFILE);
        return new Vec3(profile.x, 0, profile.z).normalize();
    }

    /** Only the directional surge uses non-unit horizontal bearings. Unit stomp
     * float rounding is explicitly ignored so normal radial geometry is unchanged. */
    static double radialWidthScale(Vec3 profile) {
        double size=Math.hypot(profile.x,profile.z);
        if (!Double.isFinite(size) || Math.abs(size-1)<.0001) return 1;
        return Mth.clamp(size,.70,1.24);
    }

    private double radialWidthScale() {
        Vector3f profile=entityData.get(RADIAL_PROFILE);
        return radialWidthScale(new Vec3(profile.x,0,profile.z));
    }

    public double radialHeight(float partialTick) {
        long expiry = entityData.get(EXPIRY);
        if (!radial() || expiry == 0) return 0;
        double age = level().getGameTime() - (expiry - lifetimeTicks()) + partialTick - entityData.get(RADIAL_DELAY);
        // The same synced geometry profile selects the rise clock on the
        // renderer and authoritative hit/collision sides. The unit-bearing
        // stomp uses its own rise time.
        int rise=radialWidthScale()!=1 ? SURGE_RISE_TICKS : RADIAL_RISE_TICKS;
        double t = net.minecraft.util.Mth.clamp(age / rise, 0, 1);
        return radialFullHeight() * t * t * (3 - 2 * t);
    }

    public static double radialHalfWidth(boolean advanced) { return advanced ? .58 : .49; }
    public static double radialFront(boolean advanced) { return advanced ? .43 : .34; }
    public static double radialBack(boolean advanced) { return advanced ? .18 : .16; }

    public Vec3 strokeDelta() {
        Vector3f delta = entityData.get(STROKE_DELTA);
        return new Vec3(delta.x, 0, delta.z);
    }

    public double strokeHeight() {
        if (arcStroke()) return arcTop()-arcBottom();
        long expiry = entityData.get(EXPIRY);
        if (!stroke() || expiry == 0 || level().getGameTime() - (expiry - lifetimeTicks()) < STROKE_SEED_TICKS) return 0;
        return entityData.get(STROKE_HEIGHT);
    }

    boolean mayRaiseStroke(long gameTick) { return lastStrokeRaise != gameTick && strokeHeight() > 0; }

    void setStrokeHeight(float height, long gameTick) {
        lastStrokeRaise = gameTick;
        entityData.set(STROKE_HEIGHT, height);
    }

    void setArcSpan(double bottom, double top, long gameTick) {
        lastStrokeRaise=gameTick;
        entityData.set(ARC_SPAN, new Vector3f((float)bottom,(float)top,0));
    }

    @Nullable
    public UUID ownerId() {
        return entityData.get(OWNER).orElse(null);
    }

    public boolean isOwner(Entity other) {
        return other.getUUID().equals(ownerId());
    }

    public int lifetimeTicks() {
        return roundShield() || radial() || shieldFace()!=null ? LIFE : GROUND_WALL_LIFE;
    }

    public int remainingTicks() {
        long expiry = entityData.get(EXPIRY);
        int life=lifetimeTicks();
        return expiry == 0 ? life : (int) Math.max(0, Math.min(life, expiry - level().getGameTime()));
    }

    static AABB bounds(double x, double y, double z, Direction.Axis normal, boolean advanced) {
        return bounds(x, y, z, normal, advanced, false);
    }

    static AABB bounds(double x, double y, double z, Direction.Axis normal, boolean advanced, boolean shortEdge) {
        double halfWidth = (advanced ? 2.5 : 1.5) - (shortEdge ? 2 * HALF_THICKNESS : 0);
        double halfX = normal == Direction.Axis.X ? HALF_THICKNESS : halfWidth;
        double halfZ = normal == Direction.Axis.Z ? HALF_THICKNESS : halfWidth;
        double height = normal == Direction.Axis.Y ? 2 * HALF_THICKNESS : (advanced ? 3 : 2);
        return new AABB(x - halfX, y, z - halfZ, x + halfX, y + height, z + halfZ);
    }

    static AABB segmentBounds(double x, double y, double z, Direction.Axis normal, boolean advanced) {
        double hx = normal == Direction.Axis.X ? HALF_THICKNESS : .5;
        double hz = normal == Direction.Axis.Z ? HALF_THICKNESS : .5;
        return new AABB(x - hx, y, z - hz, x + hx, y + (advanced ? 3 : 2), z + hz);
    }

    static AABB strokeBounds(Vec3 center, Vec3 delta, double height) {
        double length = delta.horizontalDistance();
        double hx = Math.abs(delta.x) * .5, hz = Math.abs(delta.z) * .5;
        hx += length > .0001 ? STROKE_HALF_THICKNESS * Math.abs(delta.z) / length : STROKE_HALF_THICKNESS;
        hz += length > .0001 ? STROKE_HALF_THICKNESS * Math.abs(delta.x) / length : STROKE_HALF_THICKNESS;
        return new AABB(center.x - hx, center.y, center.z - hz,
                center.x + hx, center.y + Math.max(.001, height), center.z + hz);
    }

    static AABB radialBounds(Vec3 center, Vec3 outward, boolean advanced, double height) {
        return radialBounds(center,outward,advanced,height,1);
    }

    private static AABB radialBounds(Vec3 center, Vec3 outward, boolean advanced, double height,double widthScale) {
        Vec3 tangent=new Vec3(outward.z,0,-outward.x);
        double minX=Double.POSITIVE_INFINITY, minZ=minX, maxX=Double.NEGATIVE_INFINITY, maxZ=maxX;
        for (RadialShard shard:radialShards(center,advanced,height,widthScale)) {
            for (Vec3[] points:new Vec3[][]{shard.root,shard.knee,{shard.peak}}) {
                for (Vec3 v:points) {
                    double x=center.x+tangent.x*v.x+outward.x*v.z;
                    double z=center.z+tangent.z*v.x+outward.z*v.z;
                    minX=Math.min(minX,x); maxX=Math.max(maxX,x);
                    minZ=Math.min(minZ,z); maxZ=Math.max(maxZ,z);
                }
            }
        }
        return new AABB(minX,center.y,minZ,maxX,center.y+Math.max(.001,height),maxZ);
    }

    static AABB radialClearance(Vec3 center,Vec3 outward,boolean advanced,double maxHeight) {
        return radialClearance(center,outward,advanced,maxHeight,1);
    }

    static AABB radialClearance(Vec3 center,Vec3 outward,boolean advanced,double maxHeight,double widthScale) {
        // Every vertex is linear over growth. Union endpoints to include the whole sweep.
        return radialBounds(center,outward,advanced,0,widthScale)
                .minmax(radialBounds(center,outward,advanced,maxHeight,widthScale));
    }

    private List<AABB> radialCollisionPrisms() {
        double height=radialHeight(0);
        if (height<=.012) return List.of();
        if (height==lastRadialPrismHeight) return radialPrisms;
        Vec3 outward=radialNormal(), tangent=new Vec3(outward.z,0,-outward.x);
        var prisms=new ArrayList<AABB>();
        for (RadialShard shard:radialShards(height)) {
            double knee=shard.knee[0].y;
            addRadialPrisms(prisms,shard,tangent,outward,0,knee);
            addRadialPrisms(prisms,shard,tangent,outward,knee,shard.peak.y);
        }
        radialPrisms=List.copyOf(prisms);
        lastRadialPrismHeight=height;
        return radialPrisms;
    }

    private void addRadialPrisms(List<AABB> prisms,RadialShard shard,Vec3 tangent,Vec3 outward,double lo,double hi) {
        int slices=Math.max(1,(int)Math.ceil((hi-lo)/.20));
        for (int i=0;i<slices;i++) {
            double bottom=Mth.lerp(i/(double)slices,lo,hi), top=Mth.lerp((i+1)/(double)slices,lo,hi);
            double minX=Double.POSITIVE_INFINITY,minZ=minX,maxX=Double.NEGATIVE_INFINITY,maxZ=maxX;
            for (int j=0;j<shard.root.length;j++) {
                Vec3 a=strikeWorldPoint(crystalSection(shard,j,bottom),tangent,outward);
                Vec3 b=strikeWorldPoint(crystalSection(shard,j,top),tangent,outward);
                minX=Math.min(minX,Math.min(a.x,b.x)); maxX=Math.max(maxX,Math.max(a.x,b.x));
                minZ=Math.min(minZ,Math.min(a.z,b.z)); maxZ=Math.max(maxZ,Math.max(a.z,b.z));
            }
            prisms.add(new AABB(minX,getY()+bottom,minZ,maxX,getY()+top,maxZ));
        }
    }

    public void appendRadialCollisions(AABB volume,List<VoxelShape> shapes) {
        appendRadialCollisions(null,volume,shapes);
    }

    public void appendRadialCollisions(@Nullable Entity mover,AABB volume,List<VoxelShape> shapes) {
        // Even before the client's entity removal packet, an expired spike
        // is not an invisible collider. The caster remains able to pass.
        if(!radial() || !canBeCollidedWith() || remainingTicks()<=0 || (mover!=null && isOwner(mover)))return;
        double height=radialHeight(0);
        if(height<=.012)return;
        double width=radialWidthScale();
        if(height!=lastRadialMovementHeight || radialMovementBounds==null){
            lastRadialMovementHeight=height;
            radialMovementBounds=radialBounds(position(),radialNormal(),advanced(),height,width);
            radialMovementBoxes=null;
        }
        // A wide entity-section query may include distant spikes. Only
        // tessellate those whose currently visible geometry reaches this move.
        if(!radialMovementBounds.intersects(volume))return;
        if(radialMovementBoxes==null){
            Vec3 outward=radialNormal(),tangent=new Vec3(outward.z,0,-outward.x);
            var boxes=new ArrayList<RadialMovementGeometry.Strip>();
            for(RadialShard shard:radialShards(height)){
                double knee=shard.knee[0].y;
                // Split a fixed per-shard budget at its actual knee. Even very
                // tall spikes never omit their tips or exceed forty bands.
                int bands=Math.max(2,Math.min(RadialMovementGeometry.MAX_BANDS_PER_SHARD,
                        (int)Math.ceil(shard.peak.y/RadialMovementGeometry.HEIGHT_STEP)));
                int lower=Mth.clamp((int)Math.round(knee/shard.peak.y*bands),1,bands-1);
                addMovementBands(boxes,shard,tangent,outward,0,knee,lower);
                addMovementBands(boxes,shard,tangent,outward,knee,shard.peak.y,bands-lower);
            }
            radialMovementBoxes=List.copyOf(boxes);
        }
        // Only the directional skill traps actual overlapping living bodies.
        // Unit-width stomp continues allowing the original depenetration.
        AABB occupied=width!=1 && mover instanceof LivingEntity ? mover.getBoundingBox():null;
        for(RadialMovementGeometry.Strip strip:radialMovementBoxes)
            RadialMovementGeometry.append(strip,volume,occupied,shapes);
    }

    private void addMovementBands(List<RadialMovementGeometry.Strip> out,RadialShard shard,Vec3 tangent,Vec3 outward,
                                  double lo,double hi,int count){
        for(int i=0;i<count;i++){
            double lower=Mth.lerp(i/(double)count,lo,hi),upper=Mth.lerp((i+1)/(double)count,lo,hi);
            Vec3[] a=new Vec3[shard.root.length],b=new Vec3[shard.root.length];
            for(int j=0;j<a.length;j++){
                a[j]=strikeWorldPoint(crystalSection(shard,j,lower),tangent,outward);
                b[j]=strikeWorldPoint(crystalSection(shard,j,upper),tangent,outward);
            }
            RadialMovementGeometry.addBand(out,a,b);
        }
    }

    public AABB radialProjectileBox() {
        return new RadialRayBox(getBoundingBox(),radialCollisionPrisms());
    }

    private static final class RadialRayBox extends AABB {
        private final List<AABB> prisms;
        RadialRayBox(AABB broad,List<AABB> prisms) {
            super(broad.minX,broad.minY,broad.minZ,broad.maxX,broad.maxY,broad.maxZ);
            this.prisms=prisms;
        }
        @Override public AABB inflate(double amount) { return this; }
        @Override public boolean contains(Vec3 point) { return contains(point.x,point.y,point.z); }
        @Override public boolean contains(double x,double y,double z) {
            for (AABB prism:prisms) if (prism.contains(x,y,z)) return true;
            return false;
        }
        @Override public Optional<Vec3> clip(Vec3 from,Vec3 to) {
            Vec3 nearest=null;
            double distance=Double.POSITIVE_INFINITY;
            for (AABB prism:prisms) {
                if (prism.contains(from)) return Optional.of(from);
                Vec3 hit=prism.clip(from,to).orElse(null);
                if (hit!=null && from.distanceToSqr(hit)<distance) {
                    nearest=hit;
                    distance=from.distanceToSqr(hit);
                }
            }
            return Optional.ofNullable(nearest);
        }
    }

    /** Fractional ink follows only the explicit, synchronized height. */
    public double drawnHeight(float partialTick) {
        if (arcStroke()) return arcTop(partialTick)-arcBottom(partialTick);
        if (stroke()) return strokeHeight();
        double height = advanced() ? 3 : 2;
        if (!segment()) return height;
        long expiry = entityData.get(EXPIRY);
        double elapsed = expiry == 0 ? 0 : level().getGameTime() - (expiry - lifetimeTicks()) + partialTick;
        double t = net.minecraft.util.Mth.clamp(elapsed / CRYSTAL_BUILD_TICKS, 0, 1);
        return .0625 + (height - .0625) * t * t * (3 - 2 * t);
    }

    @Override protected AABB makeBoundingBox() {
        if (roundShield()) return RoundShieldGeometry.bounds(position(),shieldNormal(),shieldRadius());
        if (radial()) return radialBounds(position(), radialNormal(), advanced(), radialHeight(0),radialWidthScale());
        if (!segment()) return bounds(getX(), getY(), getZ(), normalAxis(), advanced(),
                (entityData.get(LAYOUT) & SHORT_EDGE) != 0);
        if (arcStroke()) return strokeBounds(position().add(0,arcBottom(),0),strokeDelta(),strokeHeight());
        if (stroke()) return strokeBounds(position(), strokeDelta(), drawnHeight(0));
        AABB finalBounds = segmentBounds(getX(), getY(), getZ(), normalAxis(), advanced());
        return new AABB(finalBounds.minX, finalBounds.minY, finalBounds.minZ,
                finalBounds.maxX, finalBounds.minY + drawnHeight(0), finalBounds.maxZ);
    }

    @Override public AABB getBoundingBoxForCulling() {
        if (roundShield()) return getBoundingBox().inflate(.13);
        if (radial()) return radialBounds(position(), radialNormal(), advanced(), radialFullHeight(),radialWidthScale());
        if (arcStroke()) return getBoundingBox().inflate(.15);
        if (stroke()) return strokeBounds(position(), strokeDelta(), advanced() ? 3 : 2);
        if (segment()) return segmentBounds(getX(), getY(), getZ(), normalAxis(), advanced());
        AABB bounds = super.getBoundingBoxForCulling();
        Direction outward = shieldFace();
        return outward == null ? bounds : bounds.expandTowards(outward.getStepX() * SHIELD_SPIKE_PROTRUSION,
                outward.getStepY() * SHIELD_SPIKE_PROTRUSION, outward.getStepZ() * SHIELD_SPIKE_PROTRUSION);
    }

    @Override public void onSyncedDataUpdated(EntityDataAccessor<?> accessor) {
        super.onSyncedDataUpdated(accessor);
        if (RADIAL_PROFILE.equals(accessor)) {
            lastRadialPrismHeight=-1;
            lastRadialMovementHeight=-1;
            radialMovementBounds=null;
            radialMovementBoxes=null;
            countRadialSpike();
        }
        if (ARC_SPAN.equals(accessor)) syncArcVisual();
        if (SHIELD_NORMAL_Y.equals(accessor)) shieldChords=null;
        if (ROUND_SHIELD.equals(accessor)) {
            shieldChords=null;
            if (level().isClientSide) {
                fromShieldRadius=shieldRadius(0);
                toShieldRadius=shieldRadius();
                shieldVisualTick=level().getGameTime();
            }
            countRoundShield();
        }
        if (ROUND_SHIELD.equals(accessor) || SHIELD_NORMAL_Y.equals(accessor) || LAYOUT.equals(accessor) || ((segment() || radial()) && EXPIRY.equals(accessor))
                || RADIAL_PROFILE.equals(accessor) || (radial() && RADIAL_DELAY.equals(accessor))
                || (stroke() && (STROKE_DELTA.equals(accessor) || STROKE_HEIGHT.equals(accessor) || ARC_SPAN.equals(accessor)))) {
            setBoundingBox(makeBoundingBox());
        }
    }

    @Override public boolean canBeCollidedWith() {
        return isAlive() && ownerId() != null && (!stroke() || strokeHeight() > .001)
                && (!radial() || radialHeight(0) > .012)
                && (level().isClientSide || remainingTicks() > 0);
    }

    @Override public boolean isPickable() { return canBeCollidedWith(); }
    @Override public boolean isPushable() { return false; }
    /** Non-unit radial profiles are the real third-skill spikes, including its small cages. */
    public boolean surgeRadial(){return radial() && radialWidthScale()!=1;}
    public boolean isSurgeCage(){return surgeCage;}
    @Override public boolean isAttackable() { return groundArcTarget() || surgeSpikeTarget(); }
    private boolean surgeSpikeTarget(){return surgeRadial() && canBeCollidedWith();}
    @Override public boolean isPushedByFluid() { return false; }
    @Override public boolean canChangeDimensions() { return false; }

    private boolean groundArcTarget() {
        return arcStroke() && !roundShield() && canBeCollidedWith();
    }

    /** Exact local-space prism for this panel, without empty AABB corners on diagonal arcs. */
    public Optional<Vec3> groundWallContact(Vec3 from, Vec3 to) {
        if (!groundArcTarget()) return Optional.empty();
        Vec3 delta=strokeDelta();
        double length=delta.horizontalDistance();
        if (length<=.001) return Optional.empty();
        Vec3 along=delta.scale(1/length), normal=new Vec3(-along.z,0,along.x);
        Vec3 relative=from.subtract(position()), end=to.subtract(position());
        Vec3 a=new Vec3(relative.dot(along),relative.y,relative.dot(normal));
        Vec3 b=new Vec3(end.dot(along),end.y,end.dot(normal));
        AABB panel=new AABB(-length*.5,arcBottom(),-STROKE_HALF_THICKNESS,
                            length*.5,arcTop(),STROKE_HALF_THICKNESS);
        if (panel.contains(a)) return Optional.of(from);
        return panel.clip(a,b).map(point->position().add(along.scale(point.x))
            .add(0,point.y,0).add(normal.scale(point.z)));
    }

    @Override public boolean hurt(DamageSource source, float amount) {
        if (!(source.getEntity() instanceof ServerPlayer attacker)
            || !source.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_ATTACK)
            || (!groundArcTarget() && !surgeSpikeTarget()) || attacker.isSpectator() || level()!=attacker.level()) return false;
        Vec3 eye=attacker.getEyePosition();
        Vec3 reach=eye.add(attacker.getLookAngle().scale(attacker.getEntityReach()));
        var solid=level().clip(new net.minecraft.world.level.ClipContext(eye,reach,
            net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,attacker));
        if(surgeSpikeTarget()){
            var contact=radialProjectileBox().clip(eye,solid.getLocation());
            return contact.isPresent() && damageSurgeSpike(amount,contact.get());
        }
        if (groundWallContact(eye,solid.getLocation()).isEmpty()) return false;
        return damageGroundWall(amount);
    }

    /** Real surge ice can be broken out of, but never an unseen bounding-box corner. */
    private boolean damageSurgeSpike(float amount,Vec3 contact){
        if(!(level() instanceof ServerLevel world) || !surgeSpikeTarget() || !Float.isFinite(amount) || amount<=0)
            return false;
        groundWallHealth=Math.max(0,groundWallHealth-amount);
        Vec3 normal=radialNormal();
        Vec3 across=new Vec3(normal.z,0,-normal.x).scale(.85*radialWidthScale());
        float scale=(float)Mth.clamp(radialHeight(0)*.48,.32,1.70);
        if(groundWallHealth<=0){
            IceAttackVisuals.wallPieceShatter(world,contact,across,scale,getId());
            discard();
        }else IceAttackVisuals.wallPieceChip(world,contact,across,scale,getId());
        return true;
    }

    /** Server-side damage for sources that have already traced an exact panel contact. */
    public boolean damageGroundWall(float amount) {
        if (!(level() instanceof ServerLevel world) || !groundArcTarget() || !Float.isFinite(amount) || amount<=0)
            return false;
        groundWallHealth=Math.max(0,groundWallHealth-amount);
        Vec3 center=position().add(0,(arcTop()+arcBottom())*.5,0);
        float scale=(float)Mth.clamp(strokeHeight(),.32,1.7);
        if (groundWallHealth<=0) {
            IceAttackVisuals.wallPieceShatter(world,center,strokeDelta(),scale,getId());
            discard();
        } else {
            IceAttackVisuals.wallPieceChip(world,center,strokeDelta(),scale,getId());
        }
        return true;
    }

    @Override public void tick() {
        super.tick();
        if(radial()){
            // Both local and server collision bounds follow the current
            // growth clock, including a client time correction downward.
            double height=Math.max(.001,radialHeight(0));
            if(Math.abs(getBoundingBox().getYsize()-height)>.00001)setBoundingBox(makeBoundingBox());
        }else if(segment()){
            double height=stroke()?strokeHeight():advanced()?3:2;
            if(getBoundingBox().getYsize()+.00001<height)setBoundingBox(makeBoundingBox());
        }
        if (!(level() instanceof ServerLevel world)) return;
        if (ownerId() == null) { discard(); return; }
        if (radial()) hitFromRisingSpikes(world);
        int remaining = remainingTicks();
        if (remaining == 9 || remaining == 5) meltDrips(world);
        if (remaining == 0) {
            AABB b = getBoundingBox();
            var mid = b.getCenter();
            if (roundShield()) {
                for (int i=0;i<3;i++) {
                    Vec3 at=discDrop();
                    world.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,at.x,at.y,at.z,1,.04,.04,.04,.013);
                }
            } else world.sendParticles(net.minecraft.core.particles.ParticleTypes.CLOUD,mid.x,
                    normalAxis()==Direction.Axis.Y?b.minY-.12:b.minY+.16,mid.z,
                    3, b.getXsize()*.19, .055, b.getZsize()*.19,.013);
            discard();
        }
    }

    private static final double[] PUNCH_RING_U = {0, .89, .79, -.05, -.92, -.74};
    private static final double[] PUNCH_RING_D = {1, .46, -.48, -1, -.45, .49};

    /** Positions in the shard's tangent/up/outward frame. Used by the mesh and the hit test. */
    public record RadialShard(Vec3[] root, Vec3[] knee, Vec3 peak) {}

    public List<RadialShard> radialShards(double height) {
        return radialShards(position(),advanced(),height,radialWidthScale());
    }

    private static List<RadialShard> radialShards(Vec3 center,boolean advanced,double height,double widthScale) {
        double span=radialHalfWidth(advanced)*widthScale, front=radialFront(advanced)*widthScale,
                back=radialBack(advanced)*widthScale;
        boolean varied=widthScale!=1;
        long seed=Double.doubleToLongBits(center.x)^Long.rotateLeft(Double.doubleToLongBits(center.z),22);
        var shapes = new ArrayList<RadialShard>(4);
        for (int part = 0; part < 4; part++) {
            boolean tallest = part == 0, frontShard = part == 3;
            double u = (part == 1 ? -.51 : part == 2 ? .52 : frontShard ? .09 : -.02) * span;
            double d = frontShard ? front * .48 : (front - back) * .14;
            double h = height * (tallest ? 1 : frontShard ? .47 : .76+.17*punchNoise(seed,part*7));
            double ru = span * (tallest ? .56 : frontShard ? .32 : .44);
            double rd = (front + back) * (frontShard ? .25 : .43);
            double lean=.405+.052*punchNoise(seed,part*11);
            double lateralLean=0;
            if(varied){
                lean*=.66+.58*punchNoise(seed,part*17+59);
                lateralLean=-.14+.28*punchNoise(seed,part*19+81);
            } else {
                // Keep broad bases interlocked while letting individual tips fan out.
                lean=.12+.54*punchNoise(seed,part*17+59);
                lateralLean=.54*(punchNoise(seed,part*19+81)-.5);
                ru*=1.05+.42*punchNoise(seed,part*31+51);
                if (!tallest) h*=.73+.34*punchNoise(seed,part*29+77);
            }
            // Restore the steep initial tip taper and thin crystal shoulders.
            double kneeY=h*(.49+.16*punchNoise(seed,part*13+4));
            double rootU=0, rootD=0;
            Vec3[] root=new Vec3[6], knee=new Vec3[6];
            for (int j = 0; j < 6; j++) {
                double wobble = .84 + .16 * punchNoise(seed,part*23+j);
                double a = PUNCH_RING_U[j]*ru*wobble, b = PUNCH_RING_D[j]*rd*wobble;
                double d0 = Mth.clamp(d+b,-back,front*.90), u0 = Mth.clamp(u+a,-span,span);
                double d1=Mth.clamp(d+b*(varied ? .69 : .9),-back,front)+kneeY*(varied ? lean : .27+.24*lean);
                double u1=Mth.clamp(u+a*(varied ? .72 : .94),-span,span);
                u1+=kneeY*lateralLean*(varied ? 1 : .28);
                root[j]=new Vec3(u0,0,d0);
                knee[j]=new Vec3(u1,kneeY,d1);
                rootU+=u0; rootD+=d0;
            }
            // Keep the planted cross section. Only the elevated sections travel outward.
            shapes.add(new RadialShard(root,knee,new Vec3(rootU/root.length+h*lateralLean,
                    h,rootD/root.length+h*lean)));
        }
        return shapes;
    }

    private static double punchNoise(long seed, int index) {
        long bits = seed + index * 0x9E3779B97F4A7C15L;
        bits = (bits ^ (bits >>> 30)) * 0xBF58476D1CE4E5B9L;
        bits = (bits ^ (bits >>> 27)) * 0x94D049BB133111EBL;
        return ((bits ^ (bits >>> 31)) & 127) / 127.0;
    }

    private void hitFromRisingSpikes(ServerLevel world) {
        RadialHits cast = radialHits;
        if (cast == null) return;
        double height = radialHeight(0);
        if (height > .012 && height > lastRadialHitHeight + .00001) {
            lastRadialHitHeight = height;
            ServerPlayer owner = world.getServer().getPlayerList().getPlayer(ownerId());
            if (owner != null && owner.level() == world && owner.isAlive() && !owner.isSpectator()) {
                boolean surge=cast.surgeHits!=null;
                var victims = world.getEntitiesOfClass(LivingEntity.class, getBoundingBox(),
                        e -> e.isAlive() && !e.isSpectator() && !cast.hit.contains(e.getUUID())
                                && IceCombat.canDamage(owner,e)
                                && (!surge || (!e.isAlliedTo(owner)
                                    && !(e instanceof net.minecraft.world.entity.TamableAnimal pet && pet.isOwnedBy(owner)))));
                if (!victims.isEmpty()) {
                    Vec3 outward = radialNormal(), tangent = new Vec3(outward.z,0,-outward.x);
                    List<RadialShard> shards = radialShards(height);
                    for (LivingEntity victim : victims) {
                        AABB body = victim.getBoundingBox();
                        // Only the ice currently rising and actually touching the body
                        // can hit. No invisible area pulse ahead of the visual pillars.
                        if (shards.stream().noneMatch(shard -> touchesShard(body,shard,tangent,outward))) continue;
                        if (surge && !surgeHitVisible(world,body,height)) continue;
                        cast.strike(owner,victim,advanced() ? 6f : 4f);
                    }
                }
            }
        }
        // Do not retain cast history or deal damage once growth ends.
        if (height >= radialFullHeight() - .00001) radialHits = null;
    }

    private boolean surgeHitVisible(ServerLevel world,AABB body,double height) {
        // The wave is autonomous after ground impact. Check terrain occlusion
        // from the actual rising shard root, NOT the owner's later position.
        Vec3 from=position().add(0,Math.min(.48,height*.5),0);
        Vec3 to=new Vec3(Mth.clamp(from.x,body.minX,body.maxX),
                Mth.clamp(from.y,body.minY,body.maxY),Mth.clamp(from.z,body.minZ,body.maxZ));
        if (from.distanceToSqr(to)<1e-8) return true;
        AABB path=new AABB(from,to).inflate(.002);
        if (!world.hasChunksAt(net.minecraft.core.BlockPos.containing(path.minX,path.minY,path.minZ),
                net.minecraft.core.BlockPos.containing(path.maxX,path.maxY,path.maxZ))) return false;
        return world.clip(new net.minecraft.world.level.ClipContext(from,to,
                net.minecraft.world.level.ClipContext.Block.COLLIDER,
                net.minecraft.world.level.ClipContext.Fluid.NONE,this)).getType()
                ==net.minecraft.world.phys.HitResult.Type.MISS;
    }

    private boolean touchesShard(AABB body, RadialShard shard, Vec3 tangent, Vec3 outward) {
        Vec3[] base = shard.root(), ridge = shard.knee();
        Vec3 apex = strikeWorldPoint(shard.peak(),tangent,outward);
        for (int j = 0; j < base.length; j++) {
            int k = (j+1)%base.length;
            Vec3 a = strikeWorldPoint(base[j],tangent,outward), b = strikeWorldPoint(base[k],tangent,outward);
            Vec3 c = strikeWorldPoint(ridge[k],tangent,outward), d = strikeWorldPoint(ridge[j],tangent,outward);
            if (triangleTouches(body,a,b,c) || triangleTouches(body,a,c,d) || triangleTouches(body,d,c,apex)) return true;
        }
        // A tiny entity can fit inside a crystal without touching a surface triangle.
        Vec3 relative = body.getCenter().subtract(position());
        double y = relative.y;
        if (y <= 0 || y >= shard.peak().y) return false;
        double u = relative.dot(tangent), d = relative.dot(outward);
        boolean positive = false, negative = false;
        for (int j = 0; j < base.length; j++) {
            int k = (j+1)%base.length;
            Vec3 a = crystalSection(shard,j,y), b = crystalSection(shard,k,y);
            double cross = (b.x-a.x)*(d-a.z)-(b.z-a.z)*(u-a.x);
            if (cross > .000001) positive = true;
            if (cross < -.000001) negative = true;
            if (positive && negative) return false;
        }
        return true;
    }

    private static Vec3 crystalSection(RadialShard shard, int index, double y) {
        Vec3 knee = shard.knee()[index];
        return y <= knee.y ? shard.root()[index].lerp(knee,y/knee.y)
                : knee.lerp(shard.peak(),(y-knee.y)/(shard.peak().y-knee.y));
    }

    private Vec3 strikeWorldPoint(Vec3 local, Vec3 tangent, Vec3 outward) {
        return position().add(tangent.x*local.x+outward.x*local.z,local.y,
                tangent.z*local.x+outward.z*local.z);
    }

    /** Triangle versus AABB (box normals, surface normal and edge cross axes). */
    private static boolean triangleTouches(AABB box, Vec3 a, Vec3 b, Vec3 c) {
        if (box.contains(a) || box.contains(b) || box.contains(c)) return true;
        if (Math.max(a.x,Math.max(b.x,c.x)) < box.minX || Math.min(a.x,Math.min(b.x,c.x)) > box.maxX
                || Math.max(a.y,Math.max(b.y,c.y)) < box.minY || Math.min(a.y,Math.min(b.y,c.y)) > box.maxY
                || Math.max(a.z,Math.max(b.z,c.z)) < box.minZ || Math.min(a.z,Math.min(b.z,c.z)) > box.maxZ) return false;
        Vec3 ab = b.subtract(a), bc = c.subtract(b), ca = a.subtract(c);
        if (separates(box,a,b,c,ab.cross(bc))) return false;
        for (Vec3 edge : new Vec3[]{ab,bc,ca}) {
            if (separates(box,a,b,c,new Vec3(0,edge.z,-edge.y))
                    || separates(box,a,b,c,new Vec3(-edge.z,0,edge.x))
                    || separates(box,a,b,c,new Vec3(edge.y,-edge.x,0))) return false;
        }
        return true;
    }

    private static boolean separates(AABB box, Vec3 a, Vec3 b, Vec3 c, Vec3 axis) {
        if (axis.lengthSqr() < 1e-16) return false;
        double center = box.getCenter().dot(axis);
        double extent = .5*(box.getXsize()*Math.abs(axis.x) + box.getYsize()*Math.abs(axis.y)
                + box.getZsize()*Math.abs(axis.z));
        double p = a.dot(axis), q = b.dot(axis), r = c.dot(axis);
        return Math.max(p,Math.max(q,r)) < center-extent-1e-9 || Math.min(p,Math.min(q,r)) > center+extent+1e-9;
    }

    private Vec3 discDrop() {
        Vec3 n=shieldNormal();
        double angle=random.nextDouble()*Math.PI*2, r=shieldRadius()*Math.sqrt(random.nextDouble());
        // Droplets start on the underside when the disc is above the caster.
        return position().add(RoundShieldGeometry.right(n).scale(Math.cos(angle)*r))
                .add(RoundShieldGeometry.up(n).scale(Math.sin(angle)*r))
                .add(n.scale((n.y>=0?-1:1)*SHIELD_HALF_DEPTH));
    }

    private void meltDrips(ServerLevel world) {
        if (roundShield()) {
            for (int i=0;i<3;i++) {
                Vec3 at=discDrop();
                world.sendParticles(net.minecraft.core.particles.ParticleTypes.FALLING_WATER,at.x,at.y,at.z,1,0,0,0,0);
            }
            return;
        }
        AABB b=getBoundingBox();
        boolean ceiling=normalAxis()==Direction.Axis.Y;
        // Cosmetic only: use falling particles, never place a water block.
        for(int i=0;i<(advanced()?3:2);i++){
            double x=net.minecraft.util.Mth.lerp(.12+.76*random.nextDouble(),b.minX,b.maxX);
            double z=net.minecraft.util.Mth.lerp(.12+.76*random.nextDouble(),b.minZ,b.maxZ);
            double y=ceiling?b.minY-.04:net.minecraft.util.Mth.lerp(.28+.64*random.nextDouble(),b.minY,b.maxY);
            if(normalAxis()==Direction.Axis.X)x=random.nextBoolean()?b.minX-.035:b.maxX+.035;
            if(normalAxis()==Direction.Axis.Z)z=random.nextBoolean()?b.minZ-.035:b.maxZ+.035;
            world.sendParticles(net.minecraft.core.particles.ParticleTypes.FALLING_WATER,x,y,z,1,0,0,0,0);
        }
    }

    @Override protected void readAdditionalSaveData(CompoundTag tag) {}
    @Override protected void addAdditionalSaveData(CompoundTag tag) {}
    @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
        return NetworkHooks.getEntitySpawningPacket(this);
    }
}
