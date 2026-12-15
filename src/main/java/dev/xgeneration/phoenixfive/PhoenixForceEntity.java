package dev.xgeneration.phoenixfive;

import dev.xgeneration.cyclops.Cyclops;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.threetag.palladium.power.SuperpowerUtil;

import java.util.UUID;

/**
 * Giant soaring 3D Cosmic Phoenix Force entity (PhoenixForce.bbmodel).
 * Lured by a High-Density Energy Source; Cyclops hosts gaze upward or right-click to fuse,
 * automatically replacing Cyclops X-Gene with Phoenix Cyclops!
 */
public final class PhoenixForceEntity extends Entity {
    private static final EntityDataAccessor<Boolean> DIVING =
        SynchedEntityData.defineId(PhoenixForceEntity.class, EntityDataSerializers.BOOLEAN);

    private Vec3 anchor = Vec3.ZERO;
    private UUID summonerId;
    private UUID bondingHostId;
    private int ageTicks;
    private int gazeTicks;

    public PhoenixForceEntity(EntityType<?> type, Level level) {
        super(type, level);
        this.noPhysics = true;
    }

    @Override
    protected void defineSynchedData() {
        this.entityData.define(DIVING, false);
    }

    public boolean isDiving() {
        return this.entityData.get(DIVING);
    }

    public void setAnchor(Vec3 pos, UUID summoner) {
        this.anchor = pos;
        this.summonerId = summoner;
    }

    @Override
    public boolean isPickable() {
        return true;
    }

    @Override
    public boolean hurt(DamageSource source, float amount) {
        return false;
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand) {
        if (level().isClientSide || hand != InteractionHand.MAIN_HAND) return InteractionResult.SUCCESS;
        if (!(player instanceof ServerPlayer sp)) return InteractionResult.PASS;
        if (tryStartBonding(sp)) return InteractionResult.SUCCESS;
        return InteractionResult.CONSUME;
    }

    public boolean tryStartBonding(ServerPlayer sp) {
        if (bondingHostId != null) return false;
        if (!Cyclops.worn(sp)) {
            sp.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.not_host"), true);
            return false;
        }
        this.bondingHostId = sp.getUUID();
        this.entityData.set(DIVING, true);
        sp.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.bonding_start"), true);
        level().playSound(null, blockPosition(), SoundEvents.BLAZE_SHOOT, SoundSource.PLAYERS, 1.5f, 0.7f);
        return true;
    }

    public boolean forceBondNow(ServerPlayer sp) {
        if (!Cyclops.worn(sp)) return false;
        completeBonding(sp);
        return true;
    }

    @Override
    public void tick() {
        super.tick();
        ageTicks++;
        if (level().isClientSide) return;
        ServerLevel lvl = (ServerLevel) level();
        if (anchor.lengthSqr() < 0.01) anchor = position().subtract(0, 8, 0);

        if (ageTicks % 2 == 0) {
            lvl.sendParticles(ParticleTypes.FLAME, getX(), getY() + 0.5, getZ(), 4, 1.6, 0.8, 1.6, 0.03);
            lvl.sendParticles(ParticleTypes.END_ROD, getX(), getY() + 0.8, getZ(), 2, 1.2, 0.6, 1.2, 0.02);
        }

        if (bondingHostId != null) {
            ServerPlayer host = lvl.getServer().getPlayerList().getPlayer(bondingHostId);
            if (host == null || !host.isAlive() || host.level() != lvl) {
                bondingHostId = null;
                entityData.set(DIVING, false);
                return;
            }
            Vec3 target = host.position().add(0, 1.2, 0);
            Vec3 delta = target.subtract(position());
            double dist = delta.length();
            if (dist < 1.9) {
                completeBonding(host);
                return;
            }
            Vec3 step = delta.normalize().scale(Math.min(dist, 0.95));
            setPos(getX() + step.x, getY() + step.y, getZ() + step.z);
            float yaw = (float) (Mth.atan2(-step.x, step.z) * Mth.RAD_TO_DEG);
            setYRot(yaw);
            setXRot(22.0f);
            return;
        }

        // Majestic circular flight above anchor
        double angle = ageTicks * 0.045;
        double radius = 7.2;
        double tx = anchor.x + Math.cos(angle) * radius;
        double tz = anchor.z + Math.sin(angle) * radius;
        double ty = anchor.y + 8.5 + Math.sin(ageTicks * 0.08) * 1.1;
        Vec3 prev = position();
        setPos(Mth.lerp(0.18, prev.x, tx), Mth.lerp(0.18, prev.y, ty), Mth.lerp(0.18, prev.z, tz));
        Vec3 vel = position().subtract(prev);
        if (vel.horizontalDistanceSqr() > 1e-5) {
            setYRot((float) (Mth.atan2(-vel.x, vel.z) * Mth.RAD_TO_DEG));
            setXRot(0f);
        }

        // Gaze induction: nearby Cyclops host looking up at the Phoenix Force induces fusion automatically
        if (ageTicks > 30) {
            ServerPlayer nearest = null;
            double best = 30.0 * 30.0;
            for (ServerPlayer sp : lvl.players()) {
                if (!sp.isAlive() || !Cyclops.worn(sp)) continue;
                double d2 = sp.distanceToSqr(this);
                if (d2 < best) {
                    Vec3 toBird = position().subtract(sp.getEyePosition()).normalize();
                    if (sp.getLookAngle().normalize().dot(toBird) > 0.86) {
                        best = d2;
                        nearest = sp;
                    }
                }
            }
            if (nearest != null) {
                gazeTicks++;
                if (gazeTicks >= 20) {
                    tryStartBonding(nearest);
                }
            } else {
                gazeTicks = Math.max(0, gazeTicks - 1);
            }
        }

        if (ageTicks > 20 * 90) {
            lvl.sendParticles(ParticleTypes.FLAME, getX(), getY(), getZ(), 24, 1.5, 1.5, 1.5, 0.12);
            discard();
        }
    }

    private void completeBonding(ServerPlayer host) {
        ServerLevel lvl = host.serverLevel();
        SuperpowerUtil.removeSuperpower(host, Cyclops.POWER_ID);
        SuperpowerUtil.addSuperpower(host, PhoenixFive.POWER_ID);
        host.setHealth(host.getMaxHealth());
        host.displayClientMessage(Component.translatable("message.xgeneration.phoenix_five.bonded_first"), false);

        PhoenixFiveFx.broadcastBeam(lvl, PhoenixFiveFx.BeamType.DARK_TRANSFORM,
            host.position(), host.position().add(0, 12, 0), 1.5f, false);
        lvl.sendParticles(ParticleTypes.FLAME, host.getX(), host.getY() + 1.0, host.getZ(), 50, 1.2, 1.2, 1.2, 0.2);
        lvl.playSound(null, host.blockPosition(), SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 1.4f, 0.9f);
        lvl.playSound(null, host.blockPosition(), SoundEvents.GENERIC_EXPLODE, SoundSource.PLAYERS, 0.8f, 1.2f);
        discard();
    }

    @Override
    protected void readAdditionalSaveData(CompoundTag tag) {
        anchor = new Vec3(tag.getDouble("AX"), tag.getDouble("AY"), tag.getDouble("AZ"));
        ageTicks = tag.getInt("Age");
        if (tag.hasUUID("Summoner")) summonerId = tag.getUUID("Summoner");
    }

    @Override
    protected void addAdditionalSaveData(CompoundTag tag) {
        tag.putDouble("AX", anchor.x);
        tag.putDouble("AY", anchor.y);
        tag.putDouble("AZ", anchor.z);
        tag.putInt("Age", ageTicks);
        if (summonerId != null) tag.putUUID("Summoner", summonerId);
    }
}
