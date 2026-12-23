package dev.xgeneration.storm;

import dev.xgeneration.client.ShaderCompat;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Random;

@Mod.EventBusSubscriber(modid = "xgeneration", bus = Mod.EventBusSubscriber.Bus.MOD)
public final class StormRightFx {
    private static final String PROTOCOL = "17";
    private static final double VIEW_DISTANCE = 72;
    private static SimpleChannel channel;
    private static final int BLIZZARD = 0, TORNADO = 1, CHARGE = 2, STRIKE = 3, SHATTER = 4, THROW = 5;

    private StormRightFx() {}

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent ignored) {
        channel = NetworkRegistry.newSimpleChannel(new ResourceLocation("xgeneration", "storm_right_fx"),
                () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);
        channel.registerMessage(0, Message.class, Message::encode, Message::decode, (msg, context) -> {
            var ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.accept(msg)));
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        channel.registerMessage(1, Gust.class, Gust::encode, Gust::decode, (msg, context) -> {
            var ctx = context.get();
            ctx.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> Client.acceptGust(msg)));
            ctx.setPacketHandled(true);
        }, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        StormReturningBladeFx.register(channel);
        StormGroundFogNet.register(channel);
        StormReverseVortexFx.register(channel);
        StormConductiveRainFx.register(channel);
    }

    static void emitGust(ServerPlayer owner, Vec3 origin, Vec3 direction, float visualRange, boolean hit) {
        emitGust(owner,origin,direction,visualRange,hit,false);
    }

    static void emitGust(ServerPlayer owner, Vec3 origin, Vec3 direction, float visualRange, boolean hit, boolean cold) {
        if (channel == null || !finite(origin) || !finite(direction) || direction.lengthSqr() < .01
                || !Float.isFinite(visualRange)) return;
        ServerLevel level = owner.serverLevel();
        channel.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                origin.x, origin.y, origin.z, VIEW_DISTANCE, level.dimension())),
                new Gust(level.dimension().location(), owner.getId(), origin, direction.normalize(),
                        Mth.clamp(visualRange, .08f, 8.3f), hit, cold));
    }

    private record Gust(ResourceLocation dimension, int owner, Vec3 origin, Vec3 direction, float range, boolean hit, boolean cold) {
        static void encode(Gust msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.dimension);
            buf.writeVarInt(msg.owner);
            buf.writeDouble(msg.origin.x).writeDouble(msg.origin.y).writeDouble(msg.origin.z);
            buf.writeFloat((float) msg.direction.x).writeFloat((float) msg.direction.y).writeFloat((float) msg.direction.z);
            buf.writeFloat(msg.range).writeBoolean(msg.hit).writeBoolean(msg.cold);
        }

        static Gust decode(FriendlyByteBuf buf) {
            return new Gust(buf.readResourceLocation(), buf.readVarInt(),
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()),
                    new Vec3(buf.readFloat(), buf.readFloat(), buf.readFloat()), buf.readFloat(), buf.readBoolean(), buf.readBoolean());
        }
    }

    static void emit(ServerLevel level, int kind, Vec3 pos, float size) {
        if (channel == null || kind < BLIZZARD || kind > THROW || !finite(pos) || !Float.isFinite(size)) return;
        float radius = clampSize(kind, size);
        channel.send(PacketDistributor.NEAR.with(() -> new PacketDistributor.TargetPoint(
                pos.x, pos.y, pos.z, VIEW_DISTANCE, level.dimension())),
                new Message(level.dimension().location(), kind, pos, radius));
    }

    static int thunderTier(float visualSize) {
        return visualSize>=5.5f ? 3 : visualSize>=3.5f ? 2 : 1;
    }

    private static float clampSize(int kind, float size) {
        // Blizzard particles and spirals use the server field radius, not the narrower bounds of other effects.
        return Mth.clamp(size, .3f, kind == BLIZZARD ? 12f : 8f);
    }

    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private record Message(ResourceLocation dimension, int kind, Vec3 pos, float size) {
        static void encode(Message msg, FriendlyByteBuf buf) {
            buf.writeResourceLocation(msg.dimension);
            buf.writeByte(msg.kind).writeDouble(msg.pos.x).writeDouble(msg.pos.y).writeDouble(msg.pos.z).writeFloat(msg.size);
        }

        static Message decode(FriendlyByteBuf buf) {
            return new Message(buf.readResourceLocation(), buf.readUnsignedByte(),
                    new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readFloat());
        }
    }

    // Registered independently on the client; no common event handler loads client classes on a server.
    @Mod.EventBusSubscriber(modid = "xgeneration", value = Dist.CLIENT)
    public static final class Client {
        private static final double THUNDER_VISUAL_SCALE = 1.5;
        private static final ResourceLocation PHOTON_TAIL = ResourceLocation.tryParse("photon:textures/particle/kila_tail.png");
        private static final ParticleOptions ICE = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.ICE.defaultBlockState());
        private static final ParticleOptions LEAF = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.OAK_LEAVES.defaultBlockState());
        private static final ParticleOptions STONE = new BlockParticleOption(ParticleTypes.BLOCK, Blocks.GRAVEL.defaultBlockState());
        private static final ParticleOptions FROST = new DustParticleOptions(new Vector3f(.66f, .9f, 1f), .75f);
        private static final ParticleOptions WIND = new DustParticleOptions(new Vector3f(.43f, .88f, .76f), .78f);
        private static final ParticleOptions STATIC = new DustParticleOptions(new Vector3f(.66f, .58f, .97f), .85f);
        private static final ParticleOptions GOLD_STATIC = new DustParticleOptions(new Vector3f(1f,.72f,.22f), .88f);
        private static final ArrayDeque<Pulse> pulses = new ArrayDeque<>();
        private static final int MAX_PULSES = 30, MAX_PARTICLES = 72, MAX_EMITTERS = 3;
        private static ClientLevel world;
        private static long budgetTick = Long.MIN_VALUE;
        private static int particles, emitters;

        private record Pulse(Message msg, long tick, int life, long seed) {}

        private static long nextRoll,nextFlash;
        static void illuminate(ClientLevel level,Vec3 at){
            useLevel(level);
            if(level.getGameTime()<nextFlash || Minecraft.getInstance().options.hideLightningFlash().get()
                || !level.canSeeSky(net.minecraft.core.BlockPos.containing(at).above()))return;
            nextFlash=level.getGameTime()+12;
            level.setSkyFlashTime(3);
        }
        static float returnStroke(double age){
            if(Minecraft.getInstance().options.hideLightningFlash().get())return 0;
            return .84f*Math.max(0,1-Math.abs((float)age-3.6f)/1.65f);
        }
        private static void thunder(Minecraft mc,Vec3 at,int tier){
            var listener=mc.gameRenderer.getMainCamera().getPosition();
            double distance=listener.distanceTo(at);
            float far=Mth.clamp((float)(distance/VIEW_DISTANCE),0,1);
            // Keep the initial crack local. One low roll per cluster of simultaneous strikes.
            if(distance<18)world.playLocalSound(at.x,at.y,at.z,net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_IMPACT,
                net.minecraft.sounds.SoundSource.PLAYERS,.9f+.1f*tier,1.12f-.06f*tier,false);
            if(world.getGameTime()<nextRoll)return;
            nextRoll=world.getGameTime()+8;
            illuminate(world,at);
            // Vanilla positional falloff uses a 16-block radius for quiet sounds. Compress only
            // the sound position so a distant roll stays directional and remains audible.
            var source=listener.lerp(at,.18);
            var roll=new net.minecraft.client.resources.sounds.SimpleSoundInstance(
                net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER,net.minecraft.sounds.SoundSource.WEATHER,
                (.62f+.09f*tier)*(1-.45f*far),1.04f-.46f*far+world.random.nextFloat()*.06f,
                net.minecraft.util.RandomSource.create(),source.x,source.y,source.z);
            mc.getSoundManager().playDelayed(roll,Math.max(1,(int)Math.round(distance/4)));
        }
        private static void useLevel(ClientLevel level) {
            if (world == level) return;
            world = level;
            nextRoll=nextFlash=0;
            pulses.clear();
            budgetTick = Long.MIN_VALUE;
        }

        private static void acceptGust(Gust msg) {
            Minecraft mc = Minecraft.getInstance();
            var level = mc.level;
            if (level == null || mc.player == null || !level.dimension().location().equals(msg.dimension)
                    || msg.owner < 0 || !finite(msg.origin) || !finite(msg.direction)
                    || msg.direction.lengthSqr() < .01 || !Float.isFinite(msg.range)
                    || mc.player.distanceToSqr(msg.origin) > VIEW_DISTANCE * VIEW_DISTANCE) return;
            StormWindShoveFx.accept(level, msg.owner, msg.origin, msg.direction.normalize(),
                    Mth.clamp(msg.range, .08f, 8.3f), msg.hit, msg.cold);
        }

        private static void accept(Message msg) {
            Minecraft mc = Minecraft.getInstance();
            useLevel(mc.level);
            if (world == null || mc.player == null || !world.dimension().location().equals(msg.dimension)
                    || msg.kind < BLIZZARD || msg.kind > THROW || !finite(msg.pos) || !Float.isFinite(msg.size)
                    || mc.player.distanceToSqr(msg.pos) > VIEW_DISTANCE * VIEW_DISTANCE) return;
            long time = world.getGameTime();
            if (budgetTick != time) {
                budgetTick = time;
                particles = 0;
                emitters = 0;
            }
            if (msg.kind == CHARGE) StormLightningMarker.lock(world,msg.pos,thunderTier(msg.size));
            else if (msg.kind == STRIKE) {
                StormLightningMarker.strike(world,msg.pos,thunderTier(msg.size));
                thunder(mc,msg.pos,thunderTier(msg.size));
            }
            Message m = new Message(msg.dimension, msg.kind, msg.pos, clampSize(msg.kind, msg.size));
            int life = switch (m.kind) {
                case BLIZZARD -> 6;
                case TORNADO -> 4;
                case CHARGE -> 5;
                case STRIKE -> thunderTier(m.size)==3 ? 13 : 11;
                default -> 7;
            };
            long seed = time * 1237L + Double.doubleToLongBits(m.pos.x * .31 + m.pos.z * .17) + m.kind;
            if (pulses.size() == MAX_PULSES) pulses.removeFirst();
            pulses.addLast(new Pulse(m, time, life, seed));
            spawn(m, time, new Random(seed));
        }

        private static void particle(ParticleOptions kind, Vec3 p, Vec3 v) {
            if (particles >= MAX_PARTICLES) return;
            ++particles;
            world.addParticle(kind, p.x, p.y, p.z, v.x, v.y, v.z);
        }

        private static void spawn(Message m, long time, Random rng) {
            float r = m.size;
            Vec3 p = m.pos;
            double spin = time * .34;
            switch (m.kind) {
                case BLIZZARD -> {
                    // Thin drifting snow along the edge shows the enlarged field without suggesting an ice prison.
                    for (int i = 0; i < 20; ++i) {
                        boolean rim = i >= 14;
                        double a = spin + (rim ? (i - 14) * Math.PI / 3 : i * 2.4);
                        double rr = r * (rim ? .98 : .16 + .70 * Math.sqrt((i + .5) / 14.0));
                        double h = rim ? .16 : (i % 7) * .25;
                        Vec3 at = p.add(Math.cos(a) * rr, .16 + h, Math.sin(a) * rr);
                        Vec3 v = new Vec3(-Math.sin(a) * .09, .012 + .008 * i % .05, Math.cos(a) * .09);
                        particle(!rim && i % 3 == 0 ? FROST : ParticleTypes.SNOWFLAKE, at, v);
                    }
                }
                case TORNADO -> {
                    Vec3 foot = foot(p);
                    boolean grounded = grounded(foot);
                    for (int i = 0; i < 22 && particles < MAX_PARTICLES; i++) {
                        boolean dust = grounded && i < 5;
                        double u = dust ? rng.nextDouble() * .12 : i >= 18 ? .95 + rng.nextDouble() * .05 : rng.nextDouble();
                        double a = spin + i * 2.4 + rng.nextDouble() * .5;
                        double radius = dust ? r * (.25 + rng.nextDouble() * .53)
                                : funnelRadius(r,u) * (.55 + rng.nextDouble() * .55);
                        Vec3 at = axis(foot,r,u,time).add(radius*Math.cos(a),0,radius*Math.sin(a));
                        Vec3 speed = new Vec3(-Math.sin(a),0,Math.cos(a)).scale(.09 + u*.08)
                                .add(-Math.cos(a)*.055,dust?.055:.10, -Math.sin(a)*.055);
                        if (i % 6 == 0 && grounded) {
                            particle(i == 0 ? STONE : LEAF,at,speed);
                            continue;
                        }
                        particles++;
                        var cloud = Minecraft.getInstance().particleEngine.createParticle(ParticleTypes.CLOUD,
                                at.x,at.y,at.z,speed.x,speed.y,speed.z);
                        if (cloud != null) {
                            float shade = .33f + rng.nextFloat()*.28f;
                            cloud.setColor(shade,dust?shade*.87f:shade*1.13f,dust?shade*.69f:shade*1.26f);
                            cloud.scale((float)(dust?1.65:1.25+u*2.3));
                            cloud.setLifetime(dust?10:14);
                        }
                    }
                }
                case CHARGE -> {
                    int tier=thunderTier(r);
                    for (int i=0;i<(tier==3?17:tier==2?13:10);++i) {
                        double a = rng.nextDouble() * Math.PI * 2, rr = Math.sqrt(rng.nextDouble()) * r * .8 * THUNDER_VISUAL_SCALE;
                        Vec3 at = p.add(Math.cos(a) * rr, cloudHeight(r) + rng.nextDouble() * .6, Math.sin(a) * rr);
                        particle(tier==3 && i%4==1 ? GOLD_STATIC
                                        : i%3==0 ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.LARGE_SMOKE,
                                at, new Vec3(Math.cos(a) * .02, .014, Math.sin(a) * .02));
                    }
                }
                case STRIKE, SHATTER, THROW -> {
                    int tier=m.kind==STRIKE ? thunderTier(r) : 1;
                    int count=m.kind==STRIKE ? (tier==3?34:tier==2?24:18) : 10;
                    double burstScale=m.kind==STRIKE ? THUNDER_VISUAL_SCALE*(tier==3?1.60:tier==2?1.22:1) : 1;
                    for (int i = 0; i < count; ++i) {
                        double a = rng.nextDouble() * Math.PI * 2, speed = .07 + rng.nextDouble() * .15;
                        ParticleOptions type = m.kind == SHATTER ? (i % 2 == 0 ? ICE : FROST)
                                : m.kind==THROW ? (i%3==0 ? LEAF : WIND)
                                : tier==3 && i%4==1 ? GOLD_STATIC : i%3==0 ? ParticleTypes.ELECTRIC_SPARK : STATIC;
                        particle(type, p.add(Math.cos(a) * .38 * burstScale, .1 + rng.nextDouble() * .5 * burstScale, Math.sin(a) * .38 * burstScale),
                                new Vec3(Math.cos(a) * speed, .08 + rng.nextDouble() * .12, Math.sin(a) * speed));
                    }
                    photon(p.add(0, .2, 0), m.kind);
                }
                default -> { }
            }
        }

        private static void photon(Vec3 p, int kind) {
            if (emitters >= MAX_EMITTERS) return;
            ++emitters;
            ParticleEmitter emitter = new ParticleEmitter();
            ParticleConfig c = emitter.config;
            c.setDuration(6);
            c.setLooping(false);
            c.setMaxParticles(8);
            c.setStartLifetime(new RandomConstant(5, 9, false));
            c.setStartSpeed(new RandomConstant(.14f, .4f, true));
            c.setStartSize(new NumberFunction3(.14f, .14f, .14f));
            int argb = kind == SHATTER ? 0xbf71eaff : kind == THROW ? 0xa853ffd2 : 0xc28c9bff;
            c.setStartColor(new Color(argb));
            c.emission.setEmissionRate(new Constant(0));
            EmissionSetting.Burst b = new EmissionSetting.Burst();
            b.time = 0;
            b.setCount(new Constant(6));
            b.cycles = 1;
            b.probability = 1;
            c.emission.setBursts(List.of(b));
            Sphere shape = new Sphere();
            shape.setRadius(.23f);
            c.shape.setShape(shape);
            c.renderer.setBloomEffect(false);
            c.renderer.setLayer(RendererSetting.Layer.Translucent);
            c.lights.setEnable(true);
            c.material.setMaterial(new TextureMaterial(PHOTON_TAIL));
            c.material.setDepthTest(true);
            c.material.setDepthMask(false);
            c.material.setCull(false);
            BlendMode bm = c.material.getBlendMode();
            bm.setEnableBlend(true);
            bm.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
            bm.setDstColorFactor(GlStateManager.DestFactor.ONE);
            bm.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
            bm.setDstAlphaFactor(GlStateManager.DestFactor.ONE);
            bm.setBlendFunc(BlendMode.BlendFuc.ADD);
            ClientLevel effectWorld = world;
            IEffect effect = () -> effectWorld;
            emitter.emmit(effect, new Vector3f((float)p.x, (float)p.y, (float)p.z), null, null);
        }

        // Forge uses the nested class's simple name when generating its event listener.
        @SubscribeEvent
        public static void renderRightCastEffects(RenderLevelStageEvent event) {
            if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || ShaderCompat.shadowPass()) return;
            Minecraft mc = Minecraft.getInstance();
            useLevel(mc.level);
            if (world == null || pulses.isEmpty()) return;
            long time = world.getGameTime();
            float pt = event.getPartialTick();
            pulses.removeIf(p -> time - p.tick >= p.life);
            if (pulses.isEmpty()) return;
            var type = ShaderCompat.lightning();
            var buffers = mc.renderBuffers().bufferSource();
            Draw draw = new Draw(ShaderCompat.lightBuffer(buffers, type), event.getPoseStack().last().pose(), event.getCamera().getPosition());
            for (Pulse p : pulses) {
                if (p.msg.pos.distanceToSqr(draw.camera) <= VIEW_DISTANCE * VIEW_DISTANCE)
                    draw.effect(p, time - p.tick + pt);
            }
            buffers.endBatch(type);
        }

        // Anchor the skirt to nearby terrain without stretching an airborne vortex to ground.
        private static Vec3 foot(Vec3 p) {
            var hit = world.clip(new net.minecraft.world.level.ClipContext(p,p.add(0,-2.5,0),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER,
                    net.minecraft.world.level.ClipContext.Fluid.NONE,null));
            return hit.getType()==net.minecraft.world.phys.HitResult.Type.MISS ? p : hit.getLocation().add(0,.05,0);
        }

        private static boolean grounded(Vec3 p) {
            return !world.isEmptyBlock(net.minecraft.core.BlockPos.containing(p.add(0,-.12,0)));
        }

        private static double funnelRadius(double r,double u) {
            return r*(.105+.23*u+.32*u*u+.38*Math.pow(u,9));
        }

        private static Vec3 axis(Vec3 foot,double r,double u,double time) {
            double bend = r*.12*Math.sin(u*Math.PI);
            return foot.add(bend*Math.sin(time*.06+u*5),u*r*1.95,bend*Math.cos(time*.06+u*5));
        }

        private static double cloudHeight(float size) {
            return 5 + size * .68;
        }

        private record Draw(VertexConsumer out, Matrix4f pose, Vec3 camera) {
            private void point(Vec3 p, int rgb, int opacity) {
                Vec3 q = p.subtract(camera);
                out.vertex(pose, (float)q.x, (float)q.y, (float)q.z)
                        .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, opacity).endVertex();
            }

            private void streak(Vec3 a, Vec3 b, double width, int rgb, int opacity) {
                if (opacity <= 1 || a.distanceToSqr(camera) < .64 || b.distanceToSqr(camera) < .64) return;
                Vec3 d = b.subtract(a);
                Vec3 side = d.cross(a.subtract(camera)).normalize();
                if (side.lengthSqr() < .01) side = d.cross(new Vec3(0, 1, 0)).normalize();
                Vec3 s = side.scale(width);
                point(a.add(s), rgb, opacity);
                point(a.subtract(s), rgb, opacity);
                point(b.subtract(s), rgb, opacity);
                point(b.add(s), rgb, opacity);
            }

            private void tornado(Vec3 center,float r,double time,float fade) {
                Vec3 base = foot(center);
                boolean dust = grounded(base);
                int steps = camera.distanceToSqr(base)>900 ? 28 : 54;
                for(int n=0;n<(dust?22:17);n++) {
                    boolean skirt=n>=17, cloud=n>=12 && !skirt, thin=n%3==0;
                    Vec3 prev=null;
                    for(int i=0;i<=steps;i++) {
                        double v=i/(double)steps;
                        double u=skirt?.015+.17*v:cloud?.84+.16*v:v;
                        double a=n*2.4+time*(skirt?.32:cloud?.085:.19)+(skirt?4:cloud?5:13)*v;
                        double radius=skirt?r*(.96-.81*v):funnelRadius(r,u)*(.88+.13*Math.sin(n*3.7)+.05*Math.sin(a*3+time*.1));
                        if(thin) radius*=1.19;
                        Vec3 next=axis(base,r,u,time).add(radius*Math.cos(a),.09*Math.sin(a*2+n),radius*Math.sin(a));
                        if(prev!=null) {
                            double taper=Math.sin(Math.PI*v);
                            double width=thin?.023:skirt?.16:.10+.24*u;
                            int color=skirt?0xcfb99c:thin?0x99ffe8:0xa0bdd0;
                            streak(prev,next,width*taper,color,(int)((thin?127:36)*fade*taper));
                        }
                        prev=next;
                    }
                }
            }

            private void spiral(Vec3 p, float r, double t, float fade, long seed) {
                for (int n = 0; n < 3; ++n) {
                    Vec3 last = null;
                    for (int i = 0; i <= 21; ++i) {
                        double u = i / 21., theta = u * 6.2 + n * Math.PI * 2 / 3 + (seed % 29) * .018 + t * .17;
                        double rr = r * (.17 + .83 * u);
                        double y = .20 + u * 1.4 + Math.sin(theta * 2) * .13;
                        Vec3 next = p.add(Math.cos(theta) * rr, y, Math.sin(theta) * rr);
                        if (last != null) {
                            int alpha = (int)(96 * fade * Math.sin(Math.PI * (u * .85 + .08)));
                            streak(last, next, .033, 0xa7e7ff, alpha);
                        }
                        last = next;
                    }
                }
            }

            private void bolt(Vec3 from,Vec3 to,long seed,float fade,boolean fat,int tier,boolean gold) {
                Random rng = new Random(seed);
                double gain=tier==3?1.78:tier==2?1.26:1.0;
                if (gold) gain*=.82;
                int halo=gold?0xb76819:0x745cff, trace=gold?0xffc343:0xa4bcff, core=gold?0xffeeaa:0xf5faff;
                Vec3 prev = from;
                int steps = fat ? 14 : 8;
                for (int i = 1; i <= steps; ++i) {
                    Vec3 p = from.lerp(to, i / (double)steps);
                    if (i < steps) {
                        double amp=(fat?.61:.37)*THUNDER_VISUAL_SCALE*Math.sqrt(gain);
                        p = p.add((rng.nextDouble() - .5) * amp, (rng.nextDouble() - .5) * amp,
                                (rng.nextDouble() - .5) * amp);
                    }
                    streak(prev,p,(fat?.16:.073)*THUNDER_VISUAL_SCALE*gain,halo,(int)(94*fade));
                    streak(prev,p,(fat?.071:.027)*THUNDER_VISUAL_SCALE*gain,trace,(int)(212*fade));
                    streak(prev,p,(fat?.025:.011)*THUNDER_VISUAL_SCALE*gain,core,(int)(255*fade));
                    if (fat && i%3==1 && i<steps-1) {
                        // Separate seed keeps the channel fixed while its branches fade.
                        Random fork=new Random(seed+7919L*i);
                        double angle=i*2.4+fork.nextDouble();
                        double length=(2.2+fork.nextDouble()*2.4)*Math.sqrt(gain);
                        Vec3 tip=p;
                        for(int j=0;j<6;j++){
                            double taper=1-j/6d;
                            double turn=angle+(fork.nextDouble()-.5)*1.55;
                            Vec3 next=tip.add(Math.cos(turn)*length/6,-(.18+fork.nextDouble()*.36),Math.sin(turn)*length/6);
                            if(next.y<to.y)break;
                            streak(tip,next,.084*taper*gain,halo,(int)(95*fade));
                            streak(tip,next,.033*taper*gain,tier==3 && i%2==1?0xffdf88:0xbddfff,(int)(240*fade));
                            streak(tip,next,.013*taper*gain,core,(int)(250*fade));
                            if(j==2)streak(next,next.add(-Math.sin(turn)*.84,-.65,Math.cos(turn)*.84),
                                    .018*gain,trace,(int)(172*fade));
                            tip=next;
                        }
                    }
                    prev = p;
                }
            }

            private void impactAfterarcs(Vec3 contact,double size,double time,double angle,double fade,int tier) {
                // Quickly kick out jagged spokes at the impact point, then let the sparks die before a second flash.
                double spread=Math.min(size,tier==3?5.6:tier==2?3.9:3)*(.13+.54*(1-Math.pow(1-Mth.clamp(time/7,0,1),2)));
                Vec3 center=contact.add(0,.10,0);
                double strength=fade*fade;
                int spokes=contact.distanceToSqr(camera)>28*28 ? (tier==3?8:5) : tier==3?13:tier==2?10:8;
                double width=tier==3?1.36:tier==2?1.15:1.0;
                for (int i=0;i<spokes;i++) {
                    double a=angle+i*Math.PI*2/spokes+.17*Math.sin(7.1*i+angle);
                    double length=spread*(.72+.28*Math.cos(i*1.91+angle));
                    Vec3 bend=center.add(Math.cos(a)*length*.46,.04+.16*(i%3)/3.0,Math.sin(a)*length*.46);
                    double zig=a+(i%2==0?.25:-.25);
                    Vec3 tip=center.add(Math.cos(zig)*length,.01,Math.sin(zig)*length);
                    streak(center,bend,.095*width,tier==3 && i%3==1?0xcf7d23:0x9670ff,(int)(140*strength));
                    streak(center,bend,.036*width,0xfff1cf,(int)(228*strength));
                    streak(bend,tip,.033*width,i%2==0?0xb3bfff:0xffd98b,(int)(182*strength));
                }
            }

            private void effect(Pulse pulse, float t) {
                Message m = pulse.msg;
                float fade = Mth.clamp(1 - t / pulse.life, 0, 1);
                double angle = pulse.seed % 71 * .13;
                Vec3 p = m.pos;
                switch (m.kind) {
                    case BLIZZARD -> spiral(p, m.size, t, fade, pulse.seed);
                    case TORNADO -> tornado(p, m.size, pulse.tick + (double)t, Math.min(t/2, 2-t/2));
                    case CHARGE -> {
                        Vec3 c = p.add(0, cloudHeight(m.size), 0);
                        double spread = m.size * .68 * THUNDER_VISUAL_SCALE;
                        Vec3 from = c.add(Math.cos(angle) * spread, 0, Math.sin(angle) * spread);
                        Vec3 to = c.add(Math.cos(angle+2.2) * spread, -.55, Math.sin(angle+2.2) * spread);
                        int tier=thunderTier(m.size);
                        bolt(from,to,pulse.seed,fade*.78f,false,tier,false);
                        if (tier==3) bolt(c.add(0,.14,0),to.add(0,.26,0),pulse.seed+829L,fade*.62f,false,tier,true);
                    }
                    case STRIKE -> {
                        int tier=thunderTier(m.size);
                        float boltLife=Mth.clamp(1-t/(tier==3?8f:7f),0,1);
                        double height=(cloudHeight(m.size)+1.8)*THUNDER_VISUAL_SCALE;
                        if (boltLife>0) {
                            // Brief return stroke along the same channel, with no extra hit or sound.
                            float strength=Math.max(boltLife*boltLife,returnStroke(t));
                            bolt(p.add(.75*Math.cos(angle),height,.75*Math.sin(angle)),p.add(0,.07,0),
                                    pulse.seed,strength,true,tier,false);
                            if (tier>=2) {
                                Vec3 root=p.add(Math.cos(angle+1.67)*(tier==3?2.50:1.42),height*.81,
                                        Math.sin(angle+1.67)*(tier==3?2.50:1.42));
                                bolt(root,p.add(0,.76,0),pulse.seed+758L,strength*(tier==3?.78f:.52f),false,tier,tier==3);
                            }
                            if (tier==3) {
                                Vec3 root=p.add(Math.cos(angle-1.16)*2.07,height*.68,Math.sin(angle-1.16)*2.07);
                                bolt(root,p.add(0,.34,0),pulse.seed+2371L,strength*.67f,false,tier,false);
                            }
                        }
                        impactAfterarcs(p,m.size,t,angle,fade,tier);
                    }
                    case SHATTER, THROW -> {
                        double r = Math.min(3, m.size) * (.16 + t * .18);
                        Vec3 last = p.add(r, .13, 0);
                        int rgb = m.kind == SHATTER ? 0xc3f8ff : 0x80e9ca;
                        for (int i = 1; i <= 14; ++i) {
                            double a = i * Math.PI * 2 / 14;
                            Vec3 q = p.add(Math.cos(a)*r, .13 + .05*Math.sin(a*4), Math.sin(a)*r);
                            streak(last, q,.04,rgb,(int)(154*fade));
                            last = q;
                        }
                    }
                    default -> { }
                }
            }
        }
    }
}
