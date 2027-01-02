package dev.xgeneration.weapon;

import java.util.List;
import java.util.UUID;
import javax.annotation.Nullable;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * 镀铬破片手雷投掷物：抛物线 + 落地反弹/滚动 + 3 秒引信 + 范围衰减爆炸/击退/自伤减免。
 */
public final class GrenadeEntity extends Entity {
    private int fuseTicks;
    private boolean exploded;
    private int bounceCooldown;
    private float prevSpinDeg;
    private float spinDeg;
    private float prevTiltDeg;
    private float tiltDeg;
    @Nullable
    private UUID ownerUuid;

    public GrenadeEntity(EntityType<? extends GrenadeEntity> type, Level level) {
        super(type, level);
    }

    public void setOwner(Player player) {
        this.ownerUuid = player.getUUID();
    }

    @Nullable
    public Player owner() {
        return ownerUuid == null ? null : level().getPlayerByUUID(ownerUuid);
    }

    /** 以视线方向投出（带上抛补偿）。 */
    public void launch(Vec3 look) {
        launch(look, Vec3.ZERO);
    }

    /** 以视线方向投出并继承投掷者部分水平移速，跑动投掷更跟手。 */
    public void launch(Vec3 look, Vec3 shooterVel) {
        Vec3 dir = look.lengthSqr() > 1e-6 ? look.normalize() : new Vec3(0.0, 0.0, 1.0);
        Vec3 carry = shooterVel == null ? Vec3.ZERO : new Vec3(shooterVel.x * 0.35, Math.max(0.0, shooterVel.y) * 0.15, shooterVel.z * 0.35);
        setDeltaMovement(
            dir.x * GrenadeFeel.THROW_SPEED + carry.x,
            dir.y * GrenadeFeel.THROW_SPEED + GrenadeFeel.THROW_UP_BIAS + carry.y,
            dir.z * GrenadeFeel.THROW_SPEED + carry.z);
    }

    public float interpolatedSpinDeg(float partialTick) {
        return net.minecraft.util.Mth.lerp(partialTick, prevSpinDeg, spinDeg);
    }

    public float interpolatedTiltDeg(float partialTick) {
        return net.minecraft.util.Mth.lerp(partialTick, prevTiltDeg, tiltDeg);
    }

    /** 平滑吸收服务端位置同步，避免覆盖客户端连续抛物线预测产生 10Hz 顿挫。 */
    @Override
    public void lerpTo(double x, double y, double z, float yRot, float xRot, int lerpSteps, boolean teleport) {
        Vec3 current = position();
        double distSqr = current.distanceToSqr(x, y, z);
        if (teleport || distSqr > 0.36) {
            setPos(x, y, z);
        } else if (distSqr > 1.0E-4) {
            setPos(
                net.minecraft.util.Mth.lerp(0.35, current.x, x),
                net.minecraft.util.Mth.lerp(0.35, current.y, y),
                net.minecraft.util.Mth.lerp(0.35, current.z, z));
        }
    }

    public int fuseTicks() {
        return fuseTicks;
    }

    @Override
    protected void defineSynchedData() {
    }

    @Override
    public boolean isPickable() {
        return false;
    }

    @Override
    public boolean isAttackable() {
        return false;
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide) {
            // 客户端同步跑同一套物理步进，保证 60/144fps 帧间插值丝滑无顿挫。
            stepPhysics(false);
            Vec3 v = getDeltaMovement();
            double spd = v.length();
            prevSpinDeg = spinDeg;
            prevTiltDeg = tiltDeg;
            if (spd > GrenadeFeel.STOP_SPEED) {
                spinDeg = (spinDeg + (float) Math.min(34.0, 6.0 + spd * 34.0)) % 360.0F;
                tiltDeg = (tiltDeg + (float) Math.min(28.0, spd * 26.0)) % 360.0F;
            }
            if (tickCount % 2 == 0) {
                level().addParticle(ParticleTypes.SMOKE, getX(), getY() + 0.28, getZ(),
                    (random.nextDouble() - 0.5) * 0.02, 0.035, (random.nextDouble() - 0.5) * 0.02);
            }
            if (tickCount % 5 == 0) {
                level().addParticle(ParticleTypes.FLAME, getX(), getY() + 0.30, getZ(),
                    (random.nextDouble() - 0.5) * 0.02, 0.02, (random.nextDouble() - 0.5) * 0.02);
            }
            if (tickCount % 14 == 0) {
                level().playLocalSound(getX(), getY(), getZ(), SoundEvents.FIRE_AMBIENT, SoundSource.PLAYERS,
                    0.22F, 1.65F, false);
            }
            return;
        }
        if (exploded) return;
        fuseTicks++;
        if (fuseTicks >= GrenadeFeel.FUSE_TICKS) {
            explode();
            return;
        }
        if (bounceCooldown > 0) bounceCooldown--;
        stepPhysics(true);
    }

    private void stepPhysics(boolean serverSide) {
        Vec3 vel = getDeltaMovement();
        vel = new Vec3(vel.x * GrenadeFeel.AIR_DRAG, vel.y * GrenadeFeel.AIR_DRAG - GrenadeFeel.GRAVITY,
            vel.z * GrenadeFeel.AIR_DRAG);
        Vec3 before = position();
        move(MoverType.SELF, vel);
        Vec3 after = position();
        double dx = after.x - before.x;
        double dy = after.y - before.y;
        double dz = after.z - before.z;
        double vx = vel.x;
        double vy = vel.y;
        double vz = vel.z;
        boolean bounced = false;
        if (Math.abs(dx - vx) > 1e-4) {
            vx = -vx * GrenadeFeel.BOUNCE_RESTITUTION;
            bounced = true;
        }
        if (Math.abs(dz - vz) > 1e-4) {
            vz = -vz * GrenadeFeel.BOUNCE_RESTITUTION;
            bounced = true;
        }
        if (Math.abs(dy - vy) > 1e-4) {
            if (vy < 0.0) {
                if (-vy > GrenadeFeel.FLOOR_BOUNCE_SOUND_MIN) {
                    double reflected = GrenadeFeel.bounceVertical(vy);
                    if (reflected > 0.0) {
                        vy = reflected;
                        bounced = true;
                    } else {
                        vy = 0.0;
                    }
                    vx *= GrenadeFeel.GROUND_FRICTION;
                    vz *= GrenadeFeel.GROUND_FRICTION;
                } else {
                    vy = 0.0;
                    double speed = Math.hypot(vx, vz);
                    double friction = GrenadeFeel.groundFriction(speed);
                    vx *= friction;
                    vz *= friction;
                }
            } else {
                vy = -vy * GrenadeFeel.BOUNCE_RESTITUTION;
                bounced = true;
            }
        }
        if (Math.hypot(vx, vz) < GrenadeFeel.STOP_SPEED && Math.abs(vy) < GrenadeFeel.STOP_SPEED) {
            vx = 0.0;
            vz = 0.0;
            if (vy < 0.0) vy = 0.0;
        }
        setDeltaMovement(vx, vy, vz);
        if (serverSide && bounced && bounceCooldown <= 0) {
            bounceCooldown = 3;
            double impact = Math.abs(dy - vel.y);
            float volume = (float) Math.max(0.18, Math.min(0.85, 0.25 + impact * 0.9));
            level().playSound(null, getX(), getY(), getZ(), SoundEvents.STONE_HIT, SoundSource.PLAYERS, volume, 1.25F);
        }
    }

    /** 爆炸：范围伤害衰减、遮挡折减、自伤倍率、击退与粒子音效（不破坏地形）。 */
    private void explode() {
        if (exploded || level().isClientSide) return;
        exploded = true;
        if (!(level() instanceof ServerLevel serverLevel)) {
            discard();
            return;
        }
        Vec3 center = position().add(0.0, 0.2, 0.0);
        Player owner = owner();
        double radius = GrenadeFeel.BLAST_RADIUS;
        AABB area = new AABB(center.x - radius, center.y - radius, center.z - radius,
            center.x + radius, center.y + radius, center.z + radius);
        List<LivingEntity> targets = serverLevel.getEntitiesOfClass(LivingEntity.class, area,
            e -> e.isAlive() && !e.isSpectator());
        for (LivingEntity target : targets) {
            Vec3 targetCenter = target.position().add(0.0, target.getBbHeight() * 0.5, 0.0);
            double dist = targetCenter.distanceTo(center);
            if (dist > radius) continue;
            boolean covered = false;
            if (dist > 0.6) {
                BlockHitResult wall = serverLevel.clip(new ClipContext(center, targetCenter,
                    ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this));
                if (wall.getType() == HitResult.Type.BLOCK) {
                    double wallDist = wall.getLocation().distanceTo(center);
                    if (wallDist < dist - 0.65) covered = true;
                }
            }
            boolean self = owner != null && target == owner;
            float damage = GrenadeFeel.damageAt(dist, self, covered);
            if (damage > 0.01F) {
                target.invulnerableTime = 0;
                DamageSource source = serverLevel.damageSources().explosion(this, owner);
                target.hurt(source, damage);
            }
            double kb = GrenadeFeel.knockbackAt(dist, covered);
            if (kb > 0.001) {
                Vec3 diff = targetCenter.subtract(center);
                Vec3 dir = diff.lengthSqr() > 1e-4 ? diff.normalize() : new Vec3(0.0, 1.0, 0.0);
                double lift = Math.max(GrenadeFeel.UP_LIFT * GrenadeFeel.falloff(dist), Math.max(0.0, dir.y) * 0.35);
                Vec3 current = target.getDeltaMovement();
                target.setDeltaMovement(current.x * 0.35 + dir.x * kb, Math.max(current.y, 0.0) + lift,
                    current.z * 0.35 + dir.z * kb);
                target.hurtMarked = true;
            }
        }

        serverLevel.playSound(null, center.x, center.y, center.z, SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 1.0F, 0.88F);
        serverLevel.playSound(null, center.x, center.y, center.z, SoundEvents.FIREWORK_ROCKET_LARGE_BLAST, SoundSource.PLAYERS, 0.95F, 0.72F);
        serverLevel.playSound(null, center.x, center.y, center.z, SoundEvents.GRAVEL_BREAK, SoundSource.PLAYERS, 0.85F, 0.55F);
        serverLevel.sendParticles(ParticleTypes.EXPLOSION_EMITTER, center.x, center.y + 0.2, center.z, 1, 0.0, 0.0, 0.0, 0.0);
        serverLevel.sendParticles(ParticleTypes.EXPLOSION, center.x, center.y + 0.2, center.z, 6, 1.6, 1.0, 1.6, 0.0);
        serverLevel.sendParticles(ParticleTypes.LARGE_SMOKE, center.x, center.y + 0.3, center.z, 28, 1.8, 1.1, 1.8, 0.06);
        serverLevel.sendParticles(ParticleTypes.FLAME, center.x, center.y + 0.3, center.z, 20, 1.4, 0.9, 1.4, 0.10);
        serverLevel.sendParticles(ParticleTypes.CRIT, center.x, center.y + 0.3, center.z, 30, 1.8, 1.2, 1.8, 0.45);
        serverLevel.sendParticles(ParticleTypes.POOF, center.x, center.y + 0.2, center.z, 12, 1.5, 0.9, 1.5, 0.08);
        discard();
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        fuseTicks = tag.getInt("Fuse");
        exploded = tag.getBoolean("Exploded");
        if (tag.hasUUID("Owner")) ownerUuid = tag.getUUID("Owner");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putInt("Fuse", fuseTicks);
        tag.putBoolean("Exploded", exploded);
        if (ownerUuid != null) tag.putUUID("Owner", ownerUuid);
    }
}
