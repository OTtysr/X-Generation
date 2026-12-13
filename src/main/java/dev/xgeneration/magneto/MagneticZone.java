package dev.xgeneration.magneto;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.xgeneration.XGeneration;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.wither.WitherBoss;
import net.minecraft.world.entity.monster.ElderGuardian;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.common.Tags;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import org.joml.Vector3f;

import java.util.*;

/** A temporary, server-owned field; nothing is placed in the world or added to inventories. */
final class MagneticZone {
    private static final DeferredRegister<EntityType<?>> TYPES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, XGeneration.ID);
    private static final RegistryObject<EntityType<Pillar>> PILLAR = TYPES.register("magneto_pillar",
            () -> EntityType.Builder.<Pillar>of(Pillar::new, MobCategory.MISC)
                    .sized(.9F, 3F).noSave().noSummon().clientTrackingRange(8).updateInterval(1)
                    .build(XGeneration.id("magneto_pillar").toString()));
    private static final String TIMER = "XGenerationMagnetoZoneUntil";
    private static final int LIFE = 240, COOLDOWN = 480, HOLD = 6, LIMIT = 20;
    private static final double R = 8, HALF_BASE = R * Math.sqrt(3) / 2;
    private static final Vec3[] CORNERS = {
            new Vec3(0, 0, R), new Vec3(-HALF_BASE, 0, -R/2), new Vec3(HALF_BASE, 0, -R/2)
    };
    private static final DustParticleOptions FIELD = new DustParticleOptions(new Vector3f(.67f,.21f,.97f),1.25f);
    private static final Map<UUID, Zone> ACTIVE = new HashMap<>();

    private MagneticZone() {}

    static void register(IEventBus bus) { TYPES.register(bus); }

    private static final class Zone {
        final ServerLevel level;
        final long expires;
        final List<Pillar> towers = new ArrayList<>(3);
        final Map<UUID, Captive> trapped = new LinkedHashMap<>();
        final Set<UUID> exempt = new HashSet<>();
        Vec3 center;
        long pressed = -1;

        Zone(ServerLevel level, Vec3 center) {
            this.level = level;
            this.center = center;
            this.expires = level.getGameTime() + LIFE;
        }

        boolean intact() {
            if (level.getGameTime() >= expires || towers.size() != 3) return false;
            for (Pillar tower : towers)
                if (!tower.isAlive() || level.getEntity(tower.getUUID()) != tower) return false;
            return true;
        }

        void remove() {
            towers.forEach(Entity::discard);
            trapped.clear();
            exempt.clear();
        }
    }

    private static final class Captive {
        long nextShock, nextStrike;
        Vec3 safe;
        Captive(Mob m, long now) { safe = m.position(); nextStrike = now + 20; }
    }

    static int remaining(ServerPlayer p) {
        if (ACTIVE.containsKey(p.getUUID())) return 0; // don't suppress follow-up input
        return (int)Math.max(0, Math.min(COOLDOWN,
                p.getPersistentData().getLong(TIMER) - p.server.overworld().getGameTime()));
    }

    static void clear(ServerPlayer p) {
        Zone z = ACTIVE.remove(p.getUUID());
        if (z != null) z.remove();
    }

    /** Other skills may take a captive out without the next scan snapping it straight back. */
    static void free(Entity entity) {
        for (Zone z : ACTIVE.values()) {
            if (z.level != entity.level()) continue;
            if (z.trapped.remove(entity.getUUID()) != null || inside(z.center, entity.position()))
                z.exempt.add(entity.getUUID());
        }
    }

    static void press(ServerPlayer p) {
        Zone z = ACTIVE.get(p.getUUID());
        if (z != null) {
            if (z.level != p.level() || !z.intact()) clear(p);
            else if (z.pressed < 0) z.pressed = z.level.getGameTime();
            return;
        }
        if (!p.isAlive() || p.isSpectator() || remaining(p) != 0) return;
        ServerLevel level = p.serverLevel();
        Vec3 center = aim(p,null);
        if (center == null || !loaded(level, bounds(center))) return;
        z = new Zone(level, center);
        for (Vec3 corner : CORNERS) {
            Pillar tower = new Pillar(PILLAR.get(), level);
            tower.owner = p.getUUID();
            tower.expiry = z.expires;
            tower.setPos(center.add(corner));
            if (!passable(level, tower, Vec3.ZERO)) { z.remove(); return; }
            z.towers.add(tower);
        }
        for (Pillar tower : z.towers) {
            if (!level.addFreshEntity(tower)) { z.remove(); return; }
        }
        ACTIVE.put(p.getUUID(), z);
        p.getPersistentData().putLong(TIMER, p.server.overworld().getGameTime() + COOLDOWN);
        capture(p, z);
        sound(level, center, 1.4f);
        outline(z);
    }

    static void release(ServerPlayer p) {
        Zone z = ACTIVE.get(p.getUUID());
        if (z == null || z.pressed < 0) return; // releasing initial cast keeps the field
        if (z.level != p.level() || !z.intact() || !p.isAlive() || p.isSpectator()) {
            clear(p);
            return;
        }
        long held = z.level.getGameTime() - z.pressed;
        z.pressed = -1;
        if (held >= HOLD) return;
        // Decouple first; no lingering tether on launched mobs, even if another effect fires.
        List<UUID> ids = List.copyOf(z.trapped.keySet());
        clear(p);
        Vec3 direction = p.getLookAngle().normalize().scale(1.75).add(0,.28,0);
        for (UUID id : ids) {
            if (z.level.getEntity(id) instanceof Mob m && eligible(p, m) && inReach(z,m)) {
                m.hurt(p.damageSources().indirectMagic(p,p), 12F);
                if (m.isAlive()) move(m, direction);
            }
        }
        sound(z.level,z.center,.65f);
    }

    static void tick(ServerPlayer p) {
        Zone z = ACTIVE.get(p.getUUID());
        if (z == null) return;
        if (z.level != p.level() || !p.isAlive() || p.isSpectator() || !z.intact()
                || p.distanceToSqr(z.center) > 64*64 || !loaded(z.level,bounds(z.center))) {
            clear(p);
            return;
        }
        long now = z.level.getGameTime();
        if ((now & 3) == 0) capture(p,z);
        for (UUID id : List.copyOf(z.trapped.keySet())) {
            Captive captive = z.trapped.get(id);
            if (captive == null) continue;
            if (!(z.level.getEntity(id) instanceof Mob m) || !eligible(p,m) || !inReach(z,m)) {
                z.trapped.remove(id);
                continue;
            }
            Pillar near = nearest(z,m.position());
            if (inside(z.center,m.position())) {
                captive.safe = m.position();
            } else {
                // A hard edge without teleporting through a new obstruction.
                Vec3 back = captive.safe.subtract(m.position());
                if (back.lengthSqr() <= 4 && passable(z.level,m,back)) m.setPos(captive.safe);
                Vec3 inner = near.position().lerp(z.center,.18);
                double y = Math.max(z.center.y,Math.min(z.center.y+7,m.getY()));
                Vec3 pull = new Vec3(inner.x,y,inner.z).subtract(m.position()).normalize().scale(.85);
                if (now >= captive.nextShock) {
                    captive.nextShock = now+20;
                    m.hurt(p.damageSources().indirectMagic(p,p),6F);
                    z.level.sendParticles(ParticleTypes.ELECTRIC_SPARK,m.getX(),m.getEyeY(),m.getZ(),6,.2,.2,.2,.05);
                }
                if (m.isAlive()) move(m,pull);
            }
            // Melee fallback for hostile mobs: a non-living post can't be selected by vanilla target goals.
            // Never replace their real target or goals. Mobs with AI disabled cannot swing.
            if (m.isAlive() && !m.isNoAi() && now >= captive.nextStrike &&
                    m.distanceToSqr(near) < 2.6*2.6 && m.hasLineOfSight(near)) {
                captive.nextStrike = now + 20;
                double strength = m.getAttribute(Attributes.ATTACK_DAMAGE) == null
                        ? 3 : m.getAttributeValue(Attributes.ATTACK_DAMAGE);
                m.swing(InteractionHand.MAIN_HAND);
                near.hurt(m.damageSources().mobAttack(m), (float)Math.max(1,Math.min(12,strength)));
                if (!near.isAlive()) { clear(p); return; }
            }
        }
        if (z.pressed >= 0 && now-z.pressed >= HOLD) {
            Vec3 target = aim(p,z);
            if (target != null) drag(z,target);
        }
        if (now%6 == 0) outline(z);
    }

    private static void capture(ServerPlayer p, Zone z) {
        z.exempt.removeIf(id -> !(z.level.getEntity(id) instanceof Mob m) || !inside(z.center,m.position()));
        if (z.trapped.size() >= LIMIT) return;
        List<Mob> candidates = z.level.getEntitiesOfClass(Mob.class,bounds(z.center),
                m -> eligible(p,m) && !z.exempt.contains(m.getUUID()) && !z.trapped.containsKey(m.getUUID())
                        && inside(z.center,m.position()));
        candidates.sort(Comparator.comparingDouble(m -> m.distanceToSqr(z.center)));
        for (Mob m : candidates) {
            if (z.trapped.size() >= LIMIT) break;
            if (ACTIVE.values().stream().anyMatch(o -> o != z && o.trapped.containsKey(m.getUUID()))) continue;
            if (z.level.clip(new ClipContext(z.center.add(0,1,0),m.getBoundingBox().getCenter(),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType() == HitResult.Type.MISS)
                z.trapped.put(m.getUUID(),new Captive(m,z.level.getGameTime()));
        }
    }

    private static boolean eligible(ServerPlayer p, Mob m) {
        return m instanceof Enemy && m.isAlive() && !m.isInvulnerable() && !m.isSpectator()
                && !m.isPassenger() && !m.isVehicle() && !m.isAlliedTo(p) && !p.isAlliedTo(m)
                && !m.getPersistentData().contains("VenomMinion") && !MagneticHand.holding(m) && !MagneticCurtain.controls(m)
                && !(m instanceof OwnableEntity owned && owned.getOwnerUUID()!=null)
                && !(m instanceof TamableAnimal pet && pet.isTame())
                && !(m instanceof EnderDragon || m instanceof WitherBoss || m instanceof Warden || m instanceof ElderGuardian)
                && m.getMaxHealth() < 150 && !m.getType().is(Tags.EntityTypes.BOSSES);
    }

    static boolean inside(Vec3 center, Vec3 at) {
        double x = Math.abs(at.x-center.x), y = at.y-center.y, z = at.z-center.z;
        return y >= -.6 && y <= 10 && z >= -R/2 - 1e-6 && z <= R + 1e-6
                && x <= (R-z)/Math.sqrt(3) + 1e-6;
    }

    private static boolean inReach(Zone z, Mob m) {
        return bounds(z.center).inflate(2.5).contains(m.position());
    }

    private static AABB bounds(Vec3 c) {
        return new AABB(c.x-HALF_BASE-1,c.y-1,c.z-R/2-1,c.x+HALF_BASE+1,c.y+10,c.z+R+1);
    }

    private static Pillar nearest(Zone z, Vec3 at) {
        Pillar best = z.towers.get(0);
        for (Pillar tower : z.towers) if (tower.distanceToSqr(at) < best.distanceToSqr(at)) best = tower;
        return best;
    }

    private static Vec3 aim(ServerPlayer p, Zone dragging) {
        ServerLevel level = p.serverLevel();
        Vec3 eye = p.getEyePosition(), end = eye.add(p.getLookAngle().scale(32));
        if (!loaded(level,new AABB(eye,end).inflate(.1))) return null;
        BlockHitResult hit = level.clip(new ClipContext(eye,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
        Vec3 stop = hit.getLocation();
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(level,p,eye,stop,new AABB(eye,stop).inflate(1),
                e -> e instanceof Mob mob && mob instanceof Enemy && mob.isAlive() && !mob.isAlliedTo(p)
                        && (dragging == null || !dragging.trapped.containsKey(mob.getUUID())));
        if (entity != null) return entity.getEntity().position().add(0,.04,0);
        if (hit.getType() == HitResult.Type.MISS)
            return p.position().add(p.getLookAngle().scale(12)).add(0,.04,0);
        return stop.add(0,.04,0);
    }

    private static void drag(Zone z, Vec3 target) {
        Vec3 delta = target.subtract(z.center);
        if (delta.lengthSqr() < .0001) return;
        if (delta.lengthSqr() > .45*.45) delta = delta.normalize().scale(.45);
        if (!loaded(z.level, bounds(z.center.add(delta)))) return;
        // Check ALL swept boxes before moving even the first passenger or pillar.
        for (Pillar tower : z.towers) if (!passable(z.level,tower,delta)) return;
        for (UUID id : z.trapped.keySet()) {
            if (!(z.level.getEntity(id) instanceof Mob m) || !passable(z.level,m,delta)) return;
        }
        z.center = z.center.add(delta);
        for (Pillar tower : z.towers) tower.setPos(tower.position().add(delta));
        for (var entry : z.trapped.entrySet()) {
            if (!(z.level.getEntity(entry.getKey()) instanceof Mob m)) continue;
            m.setPos(m.position().add(delta));
            entry.getValue().safe = entry.getValue().safe.add(delta);
            m.fallDistance = 0;
        }
    }

    private static boolean passable(ServerLevel level, Entity e, Vec3 delta) {
        AABB box = e.getBoundingBox().expandTowards(delta).deflate(.001);
        return loaded(level,box) && box.minY >= level.getMinBuildHeight() && box.maxY < level.getMaxBuildHeight()
                && level.getWorldBorder().isWithinBounds(box) && level.noCollision(e,box);
    }

    private static boolean loaded(ServerLevel level, AABB box) {
        // hasChunkAt is a presence test; don't ask for the actual chunk on a miss.
        int x0 = ((int)Math.floor(box.minX))>>4, x1 = ((int)Math.floor(box.maxX))>>4;
        int z0 = ((int)Math.floor(box.minZ))>>4, z1 = ((int)Math.floor(box.maxZ))>>4;
        for (int x = x0; x <= x1; x++) for (int z = z0; z <= z1; z++)
            if (!level.hasChunkAt(new BlockPos(x<<4,level.getMinBuildHeight(),z<<4))) return false;
        return true;
    }

    private static void move(Mob mob, Vec3 velocity) {
        mob.setDeltaMovement(velocity);
        mob.hurtMarked = true;
        mob.fallDistance = 0;
    }

    private static void sound(ServerLevel level,Vec3 at,float pitch) {
        level.playSound(null,at.x,at.y,at.z,SoundEvents.ANVIL_LAND,SoundSource.PLAYERS,.65f,pitch);
    }

    private static void outline(Zone z) {
        for (int i=0;i<3;i++) {
            Vec3 a=z.towers.get(i).position(), b=z.towers.get((i+1)%3).position();
            for (int j=0;j<10;j++) {
                Vec3 at=a.lerp(b,j*.1);
                z.level.sendParticles(FIELD,at.x,at.y+.4,at.z,1,0,0,0,0);
            }
        }
    }

    public static final class Pillar extends Entity {
        UUID owner;
        long expiry;
        float health = 30;
        Pillar(EntityType<? extends Pillar> type, Level level) {
            super(type,level);
            setNoGravity(true);
        }

        @Override protected void defineSynchedData() {}
        @Override protected void readAdditionalSaveData(CompoundTag tag) {}
        @Override protected void addAdditionalSaveData(CompoundTag tag) {}
        @Override public boolean isPickable() { return isAlive(); }
        @Override public Packet<ClientGamePacketListener> getAddEntityPacket() {
            return NetworkHooks.getEntitySpawningPacket(this);
        }
        @Override public void tick() {
            super.tick();
            if (!(level() instanceof ServerLevel s)) return;
            Zone z = ACTIVE.get(owner);
            if (s.getGameTime() >= expiry || z == null || z.level != s || !z.towers.contains(this)) discard();
        }
        @Override public boolean hurt(DamageSource source, float damage) {
            if (!(level() instanceof ServerLevel s) || !isAlive() || !(damage > 0)
                    || !(source.getEntity() instanceof Mob mob) || !(mob instanceof Enemy)) return false;
            Zone z = ACTIVE.get(owner);
            if (z == null || !z.towers.contains(this)) return false;
            health -= damage;
            s.sendParticles(ParticleTypes.ELECTRIC_SPARK,getX(),getY()+1.5,getZ(),8,.3,.8,.3,.05);
            if (health <= 0) {
                ACTIVE.remove(owner,z);
                z.remove();
                sound(s,position(),.5f);
            }
            return true;
        }
    }

    @Mod.EventBusSubscriber(modid=XGeneration.ID, value=Dist.CLIENT, bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Client {
        @SubscribeEvent public static void renderers(EntityRenderersEvent.RegisterRenderers e) {
            e.registerEntityRenderer(PILLAR.get(),Renderer::new);
        }
        private static final class Renderer extends EntityRenderer<Pillar> {
            private final BlockRenderDispatcher blocks;
            Renderer(EntityRendererProvider.Context context) {
                super(context);
                blocks = context.getBlockRenderDispatcher();
            }
            @Override public ResourceLocation getTextureLocation(Pillar entity) {
                return TextureAtlas.LOCATION_BLOCKS;
            }
            @Override public void render(Pillar entity,float yaw,float partial,PoseStack poses,
                                         MultiBufferSource buffers,int light) {
                piece(Blocks.IRON_BLOCK,0,.84f,.32f,poses,buffers,light);
                piece(Blocks.POLISHED_DEEPSLATE,.32f,.54f,2.36f,poses,buffers,light);
                piece(Blocks.IRON_BLOCK,2.68f,.84f,.32f,poses,buffers,light);
                for (int k=0;k<3;k++) piece(Blocks.AMETHYST_BLOCK,.65f+.75f*k,.64f,.16f,poses,buffers,light);
                super.render(entity,yaw,partial,poses,buffers,light);
            }
            private void piece(Block block,float y,float width,float height,PoseStack poses,
                               MultiBufferSource buffers,int light) {
                poses.pushPose();
                poses.translate(-width*.5,y,-width*.5);
                poses.scale(width,height,width);
                blocks.renderSingleBlock(block.defaultBlockState(),poses,buffers,light,OverlayTexture.NO_OVERLAY);
                poses.popPose();
            }
        }
    }
}
