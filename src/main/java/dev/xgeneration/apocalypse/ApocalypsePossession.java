package dev.xgeneration.apocalypse;

import dev.xgeneration.XGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.animal.IronGolem;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.common.Tags;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.*;
import net.minecraftforge.network.simple.SimpleChannel;
import java.util.*;
import java.util.function.Supplier;

/** Possession is a live link, not an entity conversion. The caster still uses normal player movement. */
@Mod.EventBusSubscriber(modid = XGeneration.ID)
public final class ApocalypsePossession {
    private enum Move {
        BLAZE("烈焰轰击"), GOLEM("铁拳挑飞"), ENDER("末影闪现"), BEAST("野性震荡");
        final String name;
        Move(String name) { this.name = name; }
        Component title() { return text(name().toLowerCase(Locale.ROOT),name); }
        static Move of(Mob m) {
            return m instanceof Blaze ? BLAZE : m instanceof IronGolem ? GOLEM
                    : m instanceof EnderMan ? ENDER : BEAST;
        }
    }
    private static final String LOAN = "xgeneration.apocalypse.blazeLoan";
    private static final Map<ServerPlayer, State> STATES = new IdentityHashMap<>();
    private static final Map<Entity,ServerPlayer> HOSTS = new IdentityHashMap<>();
    private static final class State {
        Mob host;
        Move stored;
        UUID former;
        long ready;
        boolean flying, noPhysics, forwarding;
    }

    static boolean occupied(Entity e) { return HOSTS.containsKey(e); }
    static boolean active(ServerPlayer p) {
        State s = STATES.get(p);
        return s != null && s.host != null;
    }

    private static Component text(String key,String fallback,Object... args) {
        return Component.translatableWithFallback("message.xgeneration.apocalypse.possession."+key,fallback,args);
    }

    private static void hint(ServerPlayer p,String key,String fallback,Object... args) {
        if (p.connection != null) p.displayClientMessage(text(key,fallback,args),true);
    }

    static boolean activate(ServerPlayer p) {
        if (!p.isAlive() || p.isSpectator() || p.isPassenger() || p.isVehicle() || p.isSleeping()) return false;
        State s = STATES.computeIfAbsent(p, k -> new State());
        if (s.host != null && !valid(p,s.host)) { clear(p); return false; }
        if (p.isShiftKeyDown()) {
            boolean boosted = s.host == null;
            Move move = boosted ? s.stored : Move.of(s.host);
            if (move == null) { hint(p,"empty","先瞄准生物入体，再按一次退出并保留招式"); return false; }
            long now = p.level().getGameTime();
            if (now < s.ready) { hint(p,"wait","%s · %s 刻",move.title(),s.ready-now); return false; }
            if (!cast(p,s.host,move,boosted)) {
                if (move == Move.ENDER) hint(p,"unsafe","前方没有安全落点");
                else hint(p,"miss","没有可攻击的敌人");
                return false;
            }
            if (boosted) { s.stored = null; s.former = null; }
            s.ready = now + 16;
            if (boosted) hint(p,"boost","强化 · %s",move.title());
            else hint(p,"cast","宿主 · %s",move.title());
            return true;
        }
        if (s.host != null) {
            s.stored = Move.of(s.host);
            s.former = s.host.getUUID();
            release(p,s);
            s.ready = 0;
            hint(p,"exit","已离体 · 潜行再按可释放一次强化%s",s.stored.title());
            return true;
        }
        Mob host = aim(p,28,true);
        if (host == null || !fits(p,host.position(),host,true)) {
            hint(p,"aim","瞄准 28 格内的普通生物，避开宠物、村民与首领");
            return false;
        }
        s.host = host;
        HOSTS.put(host,p);
        s.noPhysics=host.noPhysics;
        host.noPhysics=true; // Suppress contact pushes only while linked; flags are not saved.
        host.getNavigation().stop();
        host.setDeltaMovement(Vec3.ZERO);
        teleport(p,host.position());
        if (host instanceof Blaze) {
            var abilities = p.getAbilities();
            s.flying = abilities.flying;
            if (!abilities.mayfly) p.getPersistentData().putBoolean(LOAN,true);
            abilities.mayfly = abilities.flying = true;
            p.onUpdateAbilities();
        }
        sync(p,host);
        hint(p,"enter","已入体 · 潜行再按：%s · 单按离体",Move.of(host).title());
        return true;
    }

    private static boolean valid(ServerPlayer p,Mob m) {
        return p.isAlive() && !p.isSpectator() && !p.isPassenger() && !p.isSleeping()
                && m.isAlive() && !m.isRemoved() && m.level()==p.level() && !m.isPassenger()
                && !m.isVehicle() && p.distanceToSqr(m) < 64;
    }

    static void tick(ServerPlayer p) {
        State s=STATES.get(p);
        if (s==null || s.host==null) return;
        Mob m=s.host;
        if (!valid(p,m) || !fits(p,p.position(),m,false)) {
            release(p,s);
            hint(p,"lost","宿主连接中断");
            return;
        }
        follow(p,m);
        if (p.tickCount%20==0) {
            sync(p,m);
            p.serverLevel().sendParticles(ParticleTypes.REVERSE_PORTAL,p.getX(),p.getY()+.7,p.getZ(),6,.3,.6,.3,.02);
        }
    }

    private static void follow(ServerPlayer p,Mob m) {
        m.setPos(p.position());
        m.setYRot(p.getYRot());
        m.setYHeadRot(p.getYHeadRot());
        m.setYBodyRot(p.getYRot());
        m.setXRot(p.getXRot());
        m.setDeltaMovement(Vec3.ZERO);
        m.fallDistance=0;
    }

    // Pause the real host on the server without writing permanent NoAI/NoGravity flags into saves.
    @SubscribeEvent public static void pause(LivingEvent.LivingTickEvent event) {
        if (!event.getEntity().level().isClientSide && occupied(event.getEntity())) event.setCanceled(true);
    }

    // Two overlapping hitboxes must not multiply damage. Area and environmental sources
    // already hit the player. Direct non-self strikes on the host use normal player defenses.
    @SubscribeEvent public static void relay(LivingAttackEvent event) {
        if (event.getEntity().level().isClientSide) return;
        ServerPlayer p=HOSTS.get(event.getEntity());
        if (p==null) return;
        State s=STATES.get(p);
        if (s==null || s.host!=event.getEntity() || !valid(p,s.host)) return;
        event.setCanceled(true);
        var src=event.getSource();
        if (s.forwarding || src.getEntity()==p || src.getEntity()==s.host || src.getDirectEntity()==null
                || src.is(DamageTypeTags.IS_EXPLOSION) || p.distanceToSqr(s.host)>9) return;
        s.forwarding=true;
        try { p.hurt(src,event.getAmount()); }
        finally { s.forwarding=false; }
    }

    @SubscribeEvent public static void preventSelfAttack(AttackEntityEvent event) {
        if (event.getEntity() instanceof ServerPlayer p && active(p) && STATES.get(p).host==event.getTarget())
            event.setCanceled(true);
    }

    static void clear(ServerPlayer p) {
        State s=STATES.remove(p);
        if (s!=null && s.host!=null) release(p,s);
    }

    private static void release(ServerPlayer p,State s) {
        Mob m=s.host;
        s.host=null;
        HOSTS.remove(m);
        m.noPhysics=s.noPhysics;
        if (m instanceof Blaze) {
            boolean borrowed = p.getPersistentData().getBoolean(LOAN);
            p.getPersistentData().remove(LOAN);
            if (!p.isSpectator()) {
                if (borrowed && !p.isCreative()) p.getAbilities().mayfly=false;
                p.getAbilities().flying=s.flying && p.getAbilities().mayfly;
                if (p.connection!=null) p.onUpdateAbilities();
                if (!p.getAbilities().flying && !p.onGround() && p.isAlive())
                    p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING,80,0,false,false));
            }
        }
        sync(p,null);
        // Step out beside the live host if there's room. Never relocate on logout/death/other dimension.
        if (!STATES.containsKey(p) || !valid(p,m)) return;
        for (int offset:new int[]{180,90,-90,0}) {
            Vec3 dest=m.position().add(Vec3.directionFromRotation(0,p.getYRot()+offset).scale(1.4+m.getBbWidth()/2));
            if (fits(p,dest,null,true) && floor(p,dest) && visible(p,dest.add(0,p.getEyeHeight(),0))) {
                teleport(p,dest);
                return;
            }
        }
    }

    @SubscribeEvent public static void recover(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer p) || !p.getPersistentData().getBoolean(LOAN)) return;
        p.getPersistentData().remove(LOAN);
        if (!p.isCreative() && !p.isSpectator()) {
            p.getAbilities().mayfly=p.getAbilities().flying=false;
            p.onUpdateAbilities();
            if (!p.onGround()) p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING,80,0,false,false));
        }
    }

    private static boolean boss(Mob m) {
        return m instanceof Warden || m instanceof ElderGuardian || m.getMaxHealth()>=150
                || m.getType().is(Tags.EntityTypes.BOSSES);
    }
    private static boolean allowed(ServerPlayer p,Mob m,boolean enter) {
        if (!m.isAlive() || m.isInvulnerable() || m.isSpectator() || occupied(m) || ApocalypseHorsemen.isHorseman(m)
                || m.isAlliedTo(p) || p.isAlliedTo(m) || m instanceof OwnableEntity o && o.getOwnerUUID()!=null
                || m.getPersistentData().contains("VenomMinion")) return false;
        if (!enter) {
            // The caster can step out directly behind a hostile body. Its own echo
            // must pass through it to reach the newly aimed enemy.
            State state = STATES.get(p);
            if (state != null && state.host == null && m.getUUID().equals(state.former)) return false;
            return m instanceof Enemy || m.getTarget()==p;
        }
        return !boss(m) && !m.isVehicle() && !m.isPassenger() && !m.isSleeping()
                && !(m instanceof net.minecraft.world.entity.npc.AbstractVillager)
                && !(m instanceof net.minecraft.world.entity.animal.horse.AbstractHorse h && h.isTamed())
                && !(m instanceof IronGolem g && g.isPlayerCreated()) && m.getBbWidth()<=3 && m.getBbHeight()<=4;
    }

    private static Mob aim(ServerPlayer p,int range,boolean enter) {
        Vec3 eye=p.getEyePosition(),end=eye.add(p.getLookAngle().scale(range));
        var hit=ProjectileUtil.getEntityHitResult(p.level(),p,eye,end,new AABB(eye,end).inflate(1),
                e -> e instanceof Mob m && allowed(p,m,enter));
        return hit!=null && hit.getEntity() instanceof Mob m && visible(p,m.getBoundingBox().getCenter()) ? m : null;
    }

    private static boolean visible(ServerPlayer p,Vec3 point) {
        return loaded(p,new AABB(p.getEyePosition(),point)) && p.level().clip(new ClipContext(
                p.getEyePosition(),point,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    private static boolean loaded(ServerPlayer p,AABB box) {
        return p.level().hasChunksAt(BlockPos.containing(box.minX,box.minY,box.minZ),
                BlockPos.containing(box.maxX,box.maxY,box.maxZ));
    }
    private static boolean floor(ServerPlayer p,Vec3 pos) {
        return p.level().getBlockCollisions(p,p.getBoundingBox().move(pos.subtract(p.position())).move(0,-.3,0))
                .iterator().hasNext();
    }
    private static boolean fits(ServerPlayer p,Vec3 dest,Mob host,boolean entering) {
        var level=p.serverLevel();
        AABB box=p.getBoundingBox().move(dest.subtract(p.position()));
        if (host!=null) box=box.minmax(host.getBoundingBox().move(dest.subtract(host.position())));
        box=box.deflate(.001);
        BlockPos min=BlockPos.containing(box.minX,box.minY-.05,box.minZ),max=BlockPos.containing(box.maxX,box.maxY,box.maxZ);
        if (box.minY<level.getMinBuildHeight() || box.maxY>=level.getMaxBuildHeight() || !loaded(p,box.inflate(1))
                || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)
                || level.getBlockCollisions(p,box).iterator().hasNext()) return false;
        if (!entering) return true;
        if (level.containsAnyLiquid(box) || !level.getEntities(p,box,e -> e!=host && e instanceof LivingEntity
                && !e.isSpectator() && e.isAlive()).isEmpty()) return false;
        for (var at:BlockPos.betweenClosed(min,max)) {
            var b=level.getBlockState(at);
            if (b.is(Blocks.FIRE)||b.is(Blocks.SOUL_FIRE)||b.is(Blocks.LAVA)||b.is(Blocks.CACTUS)
                    ||b.is(Blocks.MAGMA_BLOCK)||b.is(Blocks.POWDER_SNOW)||b.is(Blocks.CAMPFIRE)||b.is(Blocks.SOUL_CAMPFIRE)
                    ||b.is(Blocks.END_PORTAL)||b.is(Blocks.END_GATEWAY)||b.is(Blocks.NETHER_PORTAL)) return false;
        }
        return true;
    }

    private static void teleport(ServerPlayer p,Vec3 pos) {
        p.connection.teleport(pos.x,pos.y,pos.z,p.getYRot(),p.getXRot());
        p.setDeltaMovement(Vec3.ZERO);
        p.hurtMarked=true;
        p.fallDistance=0;
        p.serverLevel().sendParticles(ParticleTypes.PORTAL,pos.x,pos.y+1,pos.z,36,.4,.75,.4,.3);
        p.level().playSound(null,p.blockPosition(),SoundEvents.ENDERMAN_TELEPORT,SoundSource.PLAYERS,.8f,.75f);
    }

    private static boolean cast(ServerPlayer p,Mob host,Move move,boolean boosted) {
        var level=p.serverLevel();
        Vec3 eye=p.getEyePosition(),look=p.getLookAngle();
        if (move==Move.ENDER) {
            for (int d=boosted?32:16;d>=3;d--) {
                Vec3 sample=eye.add(look.scale(d));
                if (!loaded(p,new AABB(eye,sample)) || !visible(p,sample)) continue;
                for (int dy=0;dy<=4;dy++) {
                    Vec3 dest=Vec3.atBottomCenterOf(BlockPos.containing(sample).below(dy));
                    if (!fits(p,dest,host,true) || !floor(p,dest) || !visible(p,dest.add(0,p.getEyeHeight(),0))) continue;
                    teleport(p,dest);
                    if (host!=null) follow(p,host);
                    if (boosted) strike(p,dest,5,18,.8);
                    return true;
                }
            }
            return false;
        }
        if (move==Move.BLAZE) {
            Mob enemy=aim(p,boosted?40:28,false);
            Vec3 end=enemy==null ? eye.add(look.scale(boosted?40:28)) : enemy.getBoundingBox().getCenter();
            if (!loaded(p,new AABB(eye,end))) return false;
            if (enemy==null) {
                var block=level.clip(new ClipContext(eye,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
                if (block.getType()==HitResult.Type.MISS) return false;
                end=block.getLocation().subtract(look.scale(.12));
            }
            // Three/five converging trails, one area hit. No terrain ignition or projectile ownership leak.
            for (int i=boosted?-2:-1;i<=(boosted?2:1);i++) {
                Vec3 start=eye.add(Vec3.directionFromRotation(0,p.getYRot()+90).scale(.65*i));
                int steps=(int)Math.ceil(start.distanceTo(end)*1.4);
                for (int j=1;j<steps;j++) {
                    Vec3 at=start.lerp(end,(double)j/steps);
                    level.sendParticles(ParticleTypes.FLAME,at.x,at.y,at.z,1,.035,.035,.035,.005);
                }
            }
            level.sendParticles(ParticleTypes.LAVA,end.x,end.y,end.z,boosted?38:16,.75,.55,.75,.08);
            level.playSound(null,p.blockPosition(),SoundEvents.BLAZE_SHOOT,SoundSource.PLAYERS,1,.8f);
            strike(p,end,boosted?6:3.5,boosted?32:16,.46);
            return true;
        }
        boolean golem=move==Move.GOLEM;
        Vec3 center=p.position().add(Vec3.directionFromRotation(0,p.getYRot()).scale(golem?2:0));
        double r=boosted?6:3.8;
        if (!strike(p,center,r,golem?(boosted?32:18):(boosted?24:12),golem?(boosted?2.15:1.35):.45))
            return false;
        level.playSound(null,p.blockPosition(),golem?SoundEvents.IRON_GOLEM_ATTACK:SoundEvents.RAVAGER_ROAR,
                SoundSource.PLAYERS,1,1);
        if (host instanceof IronGolem) level.broadcastEntityEvent(host,(byte)4);
        for (int i=0;i<40;i++) {
            double a=Math.PI*i/20;
            level.sendParticles(ParticleTypes.CRIT,center.x+r*Math.cos(a),center.y+.25,center.z+r*Math.sin(a),
                    2,.08,.15,.08,.05);
        }
        return true;
    }

    private static boolean strike(ServerPlayer p,Vec3 point,double radius,float damage,double up) {
        boolean hit=false;
        int n=0;
        for (Mob m:p.level().getEntitiesOfClass(Mob.class,new AABB(point,point).inflate(radius),
                m -> allowed(p,m,false))) {
            if (m.getBoundingBox().getCenter().distanceTo(point)>radius || !visible(p,m.getBoundingBox().getCenter())
                    || !m.hurt(p.damageSources().playerAttack(p),damage)) continue;
            hit=true;
            if (!boss(m) && !m.isPassenger() && !m.isVehicle()) {
                Vec3 push=m.position().subtract(p.position()).multiply(1,0,1).normalize().scale(up>1?.4:1.15);
                m.setDeltaMovement(push.add(0,up,0));
                m.hurtMarked=true;
            }
            if (++n==24) break;
        }
        return hit;
    }

    // The client only needs the two real render IDs. It cannot request or choose a host via this channel.
    private static final SimpleChannel LINK=NetworkRegistry.newSimpleChannel(
            XGeneration.id("apocalypse_vessel"),()->"1","1"::equals,"1"::equals);
    static void register() {
        LINK.registerMessage(0,Pair.class,Pair::write,Pair::read,Pair::handle,Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }
    private record Pair(int player,int host) {
        void write(FriendlyByteBuf b) { b.writeVarInt(player); b.writeVarInt(host); }
        static Pair read(FriendlyByteBuf b) { return new Pair(b.readVarInt(),b.readVarInt()); }
        void handle(Supplier<NetworkEvent.Context> ctx) {
            ctx.get().enqueueWork(()->DistExecutor.unsafeRunWhenOn(Dist.CLIENT,()->()->ApocalypseVesselClient.accept(player,host)));
            ctx.get().setPacketHandled(true);
        }
    }
    private static void sync(ServerPlayer p,Mob host) {
        if (p.connection!=null && !(p instanceof net.minecraftforge.common.util.FakePlayer))
            LINK.send(PacketDistributor.TRACKING_ENTITY_AND_SELF.with(()->p),new Pair(p.getId(),host==null?-1:host.getId()));
    }
}
