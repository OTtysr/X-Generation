package dev.xgeneration.iceman.client;

import com.lowdragmc.lowdraglib.utils.GradientColor;
import com.lowdragmc.photon.client.fx.IEffect;
import com.lowdragmc.photon.client.gameobject.IFXObject;
import com.lowdragmc.photon.client.gameobject.emitter.data.EmissionSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.MaterialSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.RendererSetting;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.BlendMode;
import com.lowdragmc.photon.client.gameobject.emitter.data.material.TextureMaterial;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.Constant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.NumberFunction3;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.RandomConstant;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Color;
import com.lowdragmc.photon.client.gameobject.emitter.data.number.color.Gradient;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Box;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Cone;
import com.lowdragmc.photon.client.gameobject.emitter.data.shape.Sphere;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleConfig;
import com.lowdragmc.photon.client.gameobject.emitter.particle.ParticleEmitter;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.logging.LogUtils;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.slf4j.Logger;

/** Client-only Photon frost particles. No laser geometry, projectile trails or gameplay edits. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class IcePhoton {
    private static final Logger LOG = LogUtils.getLogger();
    private static final ResourceLocation POWDER = XGeneration.id("textures/fx/ice_cracked_spray_powder.png");
    private static final ResourceLocation GRAINS = XGeneration.id("textures/fx/ice_cracked_spray_grains.png");
    private static final ResourceLocation SHARD = XGeneration.id("textures/fx/ice_cracked_spray_shard.png");
    private static final ResourceLocation SHIELD_PLATE = XGeneration.id("textures/fx/ice_shield_plate.png");
    private static final ResourceLocation MIST = XGeneration.id("textures/fx/ice_pixel_hit_mist.png");
    private static final Vec3 UP = new Vec3(0,1,0), ACROSS = new Vec3(1,0,0);
    private static final int MAX_SPRAYS = 24, MAX_GLIDE_JETS = 10, MAX_BURSTS = 72;
    private static final float DEFAULT_FOCUS = .4f;
    private static final Map<Integer,Spray> SPRAYS = new LinkedHashMap<>();
    private static final Map<Integer,GlideJet> GLIDE_JETS = new LinkedHashMap<>();
    private static final ArrayDeque<ParticleEmitter> BURSTS = new ArrayDeque<>();
    private static final int[] EMISSIONS = new int[19];
    private static final ArrayDeque<StompWake> STOMP_WAKES = new ArrayDeque<>();
    private static ClientLevel world;

    private IcePhoton() {}

    public static void play(int kind, Vec3 from, Vec3 to, boolean advanced, int sourceId) {
        play(kind,from,to,advanced,sourceId,DEFAULT_FOCUS);
    }

    /** Client packets: 0 spray, 2 impact, 3 wall seed, 4 freeze contact, 5 raised wall edge. */
    public static void play(int kind, Vec3 from, Vec3 to, boolean advanced, int sourceId, float focus) {
        ClientLevel level = Minecraft.getInstance().level;
        switchWorld(level);
        if (level == null || !finite(from)) return;
        switch (kind) {
            case 0 -> {
                if (finite(to) && from.distanceToSqr(to) > .0025 && from.distanceToSqr(to) < 32*32)
                    spray(level,sourceId,from,to,advanced,
                        Float.isFinite(focus) ? Mth.clamp(focus,0,1) : DEFAULT_FOCUS);
            }
            case 2 -> hit(level,from,advanced);
            case 3 -> wallSeed(level,from,finite(to) ? to.subtract(from) : Vec3.ZERO,advanced);
            case 4 -> surfaceFrost(level,from,advanced);
            case 5 -> wallCrest(level,from,finite(to) ? to.subtract(from) : Vec3.ZERO,advanced);
            case 6,20 -> {
                boolean surge=kind==20; // explicit authoritative fist impact, even for late tracking observers
                float scale=Float.isFinite(focus)?Mth.clamp(focus,1,1.65f):1;
                IceStompPose.confirmGroundImpact(sourceId,surge,scale);
                IcePunchFloor.strike(level,from,advanced,sourceId,scale,to,surge);
                groundPunch(level,from,advanced,surge,scale);
                // Skill 3 has real forward crystal groups. Do not spawn a fictitious
                // radial wake behind the player. Keep the original heel stomp unchanged.
                if(!surge){
                    if (STOMP_WAKES.size() >= 12) STOMP_WAKES.removeFirst();
                    STOMP_WAKES.addLast(new StompWake(from,advanced,scale,level.getGameTime()));
                }
            }
            case 21 -> { if(finite(to)) IcePunchFloor.surgePulse(level,from,to,sourceId,focus); }
            case 7 -> { if (finite(to)) arcHands(level,from,to,sourceId); }
            case 8 -> { if (finite(to)) shieldFlash(level,from,to.subtract(from),focus); }
            case 9 -> { if (finite(to)) shieldShatter(level,from,to.subtract(from),focus); }
            case 10, 11 -> { if (finite(to)) wallPieceBreak(level,from,to.subtract(from),focus,kind==10); }
            case 12 -> {
                if (Float.isFinite(focus)) {
                    if ((int)focus == 1) IceMorphClient.begin(level,sourceId);
                    skillCue(level,from,(int)focus);
                }
            }
            case 13 -> shellShatter(level,from,finite(to) ? to.subtract(from) : Vec3.ZERO,focus);
            case 14 -> fistCharge(level,from,sourceId);
            case 15 -> sprintFistImpact(level,from,finite(to) ? to.subtract(from) : Vec3.ZERO,focus);
            case 16 -> bodyShatter(level,from,finite(to) ? to.subtract(from) : Vec3.ZERO,sourceId,focus);
            case 17 -> {
                IceCushionPose.begin(sourceId);
                emergencyFall(level,from,finite(to) ? to : null,sourceId,focus);
            }
            case 18 -> { if (finite(to)) shieldCrack(level,from,to.subtract(from),focus); }
            default -> { }
        }
    }

    /** Server-driven client lifetime; the fading motes after release do not count as a cast. */
    public static boolean isSpraying(int sourceId) {
        ClientLevel level = Minecraft.getInstance().level;
        Spray spray = SPRAYS.get(sourceId);
        return spray != null && spray.level == level && level.getGameTime() <= spray.until && spray.alive();
    }

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ClientLevel level = Minecraft.getInstance().level;
        switchWorld(level);
        if (level == null) return;
        long now = level.getGameTime();
        SPRAYS.values().removeIf(spray -> {
            if (now <= spray.until && spray.alive()) return false;
            spray.stop(false);
            return true;
        });
        BURSTS.removeIf(emitter -> !emitter.isAlive());
        STOMP_WAKES.removeIf(wake -> wake.tick(level,now));
        tickGlideJets(level);
    }

    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        switchWorld(null);
    }

    private static void switchWorld(ClientLevel current) {
        if (current == world) return;
        SPRAYS.values().forEach(spray -> spray.stop(true));
        GLIDE_JETS.values().forEach(jet -> jet.stop(true));
        BURSTS.forEach(emitter -> emitter.remove(true));
        SPRAYS.clear();
        GLIDE_JETS.clear();
        BURSTS.clear();
        STOMP_WAKES.clear();
        IceMorphClient.switchWorld(current);
        world = current;
    }

    private static void spray(ClientLevel level, int id, Vec3 from, Vec3 to, boolean advanced, float focus) {
        long now = level.getGameTime();
        Spray active = SPRAYS.get(id);
        if (active != null) {
            if (active.advanced == advanced && active.alive()) {
                active.refresh(from,to,focus,now);
                return;
            }
            active.stop(true);
            SPRAYS.remove(id);
        }
        if (SPRAYS.size() >= MAX_SPRAYS) {
            var oldest = SPRAYS.entrySet().iterator();
            oldest.next().getValue().stop(true);
            oldest.remove();
        }
        Spray spray = new Spray(level,id,advanced,from,to,focus,now);
        try {
            spray.start();
            SPRAYS.put(id,spray);
            EMISSIONS[0]++;
        } catch (RuntimeException error) {
            spray.stop(true);
            LOG.warn("Could not start Iceman's Photon frost spray",error);
        }
    }

    private static boolean flyingJetAllowed(Player rider, Player viewer, ClientLevel level) {
        return rider != null && viewer != null && rider.level() == level && rider.isAlive()
                && !rider.isSpectator() && !rider.isPassenger() && !rider.isUsingItem()
                && rider.distanceToSqr(viewer) < 54*54
                && IceStatus.clientGliding(rider) && !IceStatus.clientSpraying(rider);
    }

    private static void tickGlideJets(ClientLevel level) {
        Player viewer = Minecraft.getInstance().player;
        GLIDE_JETS.values().removeIf(jet -> {
            if (level.getEntity(jet.rider.getId()) == jet.rider
                    && flyingJetAllowed(jet.rider,viewer,level) && jet.alive()) return false;
            jet.stop(false);
            return true;
        });
        if (viewer == null) return;
        // Always keep the casting player's own hands within the particle budget.
        if (flyingJetAllowed(viewer,viewer,level)) refreshGlideJet(viewer,level,true);
        for (Player other : level.players()) {
            if (other != viewer && flyingJetAllowed(other,viewer,level)) refreshGlideJet(other,level,false);
        }
    }

    private static void refreshGlideJet(Player rider, ClientLevel level, boolean local) {
        GlideJet jet = GLIDE_JETS.get(rider.getId());
        if (jet != null) {
            jet.refresh();
            return;
        }
        if (GLIDE_JETS.size() >= MAX_GLIDE_JETS) {
            if (!local) return;
            var oldest = GLIDE_JETS.entrySet().iterator();
            oldest.next().getValue().stop(true);
            oldest.remove();
        }
        jet = new GlideJet(level,rider);
        try {
            jet.start();
            GLIDE_JETS.put(rider.getId(),jet);
        } catch (RuntimeException error) {
            jet.stop(true);
            LOG.warn("Could not start Iceman's Photon glide nozzle",error);
        }
    }

    /** Tracks the left palm to the ice under the feet; does not affect propulsion or damage. */
    private static final class GlideJet implements IEffect {
        final ClientLevel level;
        final Player rider;
        final long started;
        final ParticleEmitter stream, flakes, contact;
        private final IEffect contactAnchor;
        private float range = -1;
        private int primed = -1;
        private boolean first, reachesDeck;

        GlideJet(ClientLevel level, Player rider) {
            this.level=level;
            this.rider=rider;
            this.started=level.getGameTime();
            this.contactAnchor=new IEffect() {
                @Override public Level getLevel() { return level; }
                @Override public void updateFXObjectTick(IFXObject object) { placeContact(object,1); }
                @Override public void updateFXObjectFrame(IFXObject object,float partial) { placeContact(object,partial); }
            };
            stream=flowing("xgeneration_ice_glide_stream",GRAINS,124,13,4,7,
                    .041f,.158f,0xD7D8F3FF,0xC098DAFB,0x0064B1E8);
            flakes=flowing("xgeneration_ice_glide_flakes",SHARD,42,4,4,7,
                    .029f,.104f,0xF1E8FAFF,0xC0A6DAFD,0x0053A2DA);
            contact=flowing("xgeneration_ice_glide_deck_contact",POWDER,32,3,4,6,
                    .061f,.152f,0x9BDDF6FF,0x87AEE8FF,0x0068AED5);
            scope(contact,.282f,.078f,76,1.30f,6,.43f,.058f,.156f);
        }

        void start() {
            refresh();
            Outlet o=pose(1);
            Quaternionf q=new Quaternionf().rotationTo(UP.toVector3f(),o.axis.toVector3f());
            stream.emmit(this,o.at.toVector3f(),q,null);
            flakes.emmit(this,o.at.toVector3f(),q,null);
            contact.emmit(contactAnchor,landing(o).toVector3f(),new Quaternionf(),null);
        }

        void refresh() {
            boolean isNear=near(rider.getId());
            Outlet o=pose(1);
            int intro=(int)Mth.clamp(level.getGameTime()-started,0,5);
            var hit=level.clip(new ClipContext(o.at,o.at.add(o.axis.scale(o.range)),
                    ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,rider));
            float reach=hit.getType() == HitResult.Type.BLOCK
                    ? Math.max(0,(float)o.at.distanceTo(hit.getLocation())-.032f) : o.range;
            // Direct contact with the nearby real floor also looks natural during lift-off.
            boolean touches = reach >= o.range-.061f;
            if (primed == intro && first == isNear && reachesDeck == touches
                    && Math.abs(reach-range) < .041f && ((reach >= .14f) == (range >= .14f))) return;
            first=isNear;
            reachesDeck=touches;
            range=reach;
            primed=intro;
            int rate=reach < .14f || intro == 0 ? 0 : Math.min(first ? 13 : 17,3+intro*3);
            charge(stream,rate,4,7);
            charge(flakes,rate==0 ? 0 : Math.min(first ? 4 : 5,Math.max(1,rate/3)),4,7);
            charge(contact,touches && intro >= 2 && rate > 0 ? (first ? 3 : 4) : 0,4,6);
            float fill=Mth.clamp(reach/.71f,.26f,1);
            float mouth=(first ? .041f : .061f)*fill;
            // A packed cold stream, not bloom or a screen-sized fog. Even the larger grains
            // are scoped to the clipped palm-to-front-boot interval.
            scope(stream,reach,mouth,first ? 5.0f : 8.5f,8.9f,7,
                    .67f,.042f*fill,(first ? .162f : .209f)*fill);
            scope(flakes,reach,mouth*.83f,first ? 4.4f : 6.9f,9.2f,7,
                    .73f,.027f*fill,(first ? .092f : .122f)*fill);
        }

        private Outlet pose(float partial) {
            Vec3 forward=rider.getViewVector(partial).normalize();
            Vec3 heading=Vec3.directionFromRotation(0,rider.getViewYRot(partial));
            Vec3 right=new Vec3(-heading.z,0,heading.x).normalize();
            Vec3 up=right.cross(forward).normalize();
            Vec3 feet=rider.getPosition(partial);
            // Anatomy never mirrors the nozzle. The contact does track the mirrored lead
            // boot, level along horizontal travel so pitch cannot send the frost below the deck.
            double lead = rider.getMainArm() == HumanoidArm.RIGHT ? .12 : -.12;
            Vec3 deck=feet.add(heading.scale(.32)).add(right.scale(lead)).add(0,-.020,0);
            float t=Mth.clamp((level.getGameTime()-started+partial+.45f)*.17f,0,1);
            double extend=t*t*(3-2*t);
            Vec3 left;
            if (near(rider.getId()) && Minecraft.getInstance().getCameraEntity() == rider) {
                left=glidePalm(rider.getEyePosition(partial),forward,right,up,extend,true,
                        rider.getMainArm() == HumanoidArm.RIGHT);
            } else {
                // The rendered arm belongs to the torso; a turn of the head cannot put it behind the hip.
                float bodyYaw=Mth.rotLerp(partial,rider.yBodyRotO,rider.yBodyRot);
                Vec3 bodyForward=Vec3.directionFromRotation(0,bodyYaw);
                Vec3 bodyRight=new Vec3(-bodyForward.z,0,bodyForward.x);
                left=glidePalm(feet,bodyForward,bodyRight,UP,extend,false,false);
            }
            Vec3 delta=deck.subtract(left);
            double length=delta.length();
            return new Outlet(left,length > .01 ? delta.scale(1/length) : UP.scale(-1),(float)length);
        }

        private static Vec3 landing(Outlet o) {
            // Spawn the very small contact dust in the air just above the ice deck.
            return o.at.add(o.axis.scale(o.range)).add(0,.040,0);
        }

        @Override public Level getLevel() { return level; }

        @Override public void updateFXObjectTick(IFXObject object) { place(object,1); }

        @Override public void updateFXObjectFrame(IFXObject object,float partial) { place(object,partial); }

        private void place(IFXObject object, float partial) {
            Outlet o=pose(partial);
            object.updatePos(o.at.toVector3f());
            object.updateRotation(new Quaternionf().rotationTo(UP.toVector3f(),o.axis.toVector3f()));
        }

        private void placeContact(IFXObject object,float partial) {
            object.updatePos(landing(pose(partial)).toVector3f());
        }

        boolean alive() { return stream.isAlive() && flakes.isAlive() && contact.isAlive(); }

        void stop(boolean immediate) {
            for (ParticleEmitter emitter : new ParticleEmitter[]{stream,flakes,contact}) {
                emitter.remove(immediate);
                if (!immediate && emitter.isAlive()) remember(emitter);
            }
        }
    }

    /** The glide nozzle always sits just below the anatomical left wrist, never the lead boot. */
    static Vec3 glidePalm(Vec3 origin, Vec3 forward, Vec3 right, Vec3 up,
                         double extend, boolean firstPerson, boolean offhand) {
        if (firstPerson) {
            // IceSurfPose raises the offhand from farther down on a right-handed player.
            double lower=Mth.lerp(extend,.52,.505)+(offhand ? .61*(1-extend) : 0);
            return origin.subtract(right.scale(Mth.lerp(extend,.71,.393)))
                    .subtract(up.scale(lower)).add(forward.scale(Mth.lerp(extend,1.10,1.058)));
        }
        return origin.subtract(right.scale(Mth.lerp(extend,.35,.286)))
                .add(up.scale(Mth.lerp(extend,.78,.73)))
                .add(forward.scale(Mth.lerp(extend,.024,.197)));
    }

    private static final class Spray implements IEffect {
        final ClientLevel level;
        final int id;
        final boolean advanced;
        final ParticleEmitter plume, flow, shards;
        final ParticleEmitter[] emitters;
        Vec3 from,to;
        long until;
        float focus;
        float configuredRange = -1, configuredFocus = -1;
        boolean configuredNear, configuredEmission;

        Spray(ClientLevel level, int id, boolean advanced, Vec3 from, Vec3 to, float focus, long now) {
            this.level = level;
            this.id = id;
            this.advanced = advanced;
            this.from = from;
            this.to = to;
            this.focus = focus;
            this.until = now+5;
            plume = flowing("xgeneration_ice_spray_plume",POWDER,advanced ? 114 : 100,advanced ? 9 : 8,
                6,10,.17f,.37f,0x9EF4FEFF,0xB1D5F4FF,0x0078B4E9);
            flow = flowing("xgeneration_ice_spray_flow",GRAINS,advanced ? 292 : 256,advanced ? 15 : 13,
                9,16,.061f,.252f,0xA2EDF9FF,0xB8C1E9FF,0x005DA7DB);
            shards = flowing("xgeneration_ice_spray_shards",SHARD,advanced ? 82 : 70,advanced ? 5 : 4,
                6,12,.034f,.128f,0xEDF1FDFF,0xD0B5ECFF,0x004D8AC1);
            emitters = new ParticleEmitter[]{plume,flow,shards};
        }

        void refresh(Vec3 from, Vec3 to, float focus, long now) {
            this.from = from;
            this.to = to;
            this.focus = focus;
            this.until = now+5;
            adjust(pose(1));
        }

        void start() {
            Outlet outlet = pose(1);
            adjust(outlet);
            Quaternionf rotation = new Quaternionf().rotationTo(UP.toVector3f(),outlet.axis.toVector3f());
            for (ParticleEmitter emitter : emitters)
                emitter.emmit(this,outlet.at.toVector3f(),rotation,null);
        }

        boolean alive() { return plume.isAlive() && flow.isAlive() && shards.isAlive(); }

        void stop(boolean immediate) {
            for (ParticleEmitter emitter : emitters) {
                emitter.remove(immediate);
                if (!immediate && emitter.isAlive()) remember(emitter);
            }
        }

        private void adjust(Outlet outlet) {
            boolean first = near(id);
            float range = outlet.range;
            boolean emit = range > .024f;
            if (emit == configuredEmission && first == configuredNear && Math.abs(range-configuredRange) < .11f
                    && Math.abs(focus-configuredFocus) < .001f) return;
            int plumeLife = 8 + Math.round(focus*5);
            int flowLife = 14 + Math.round(focus*4);
            int shardLife = 10 + Math.round(focus*3);
            if (emit != configuredEmission || Math.abs(focus-configuredFocus) >= .001f) {
                // Narrow focus travels as a pressurized stream. At wide focus use more,
                // slower grains that hang in the expanded cone for a thicker frost cloud.
                charge(plume,(advanced ? 9 : 8)+Math.round(4*focus),6,plumeLife);
                charge(flow,(advanced ? 15 : 13)+Math.round(10*focus),8,flowLife);
                charge(shards,(advanced ? 5 : 4)+Math.round(4*focus),6,shardLife);
            }
            if (!emit) for (ParticleEmitter emitter : emitters)
                emitter.config.emission.setEmissionRate(new Constant(0));
            configuredEmission = emit;
            configuredNear = first;
            configuredRange = range;
            configuredFocus = focus;
            float fit = Mth.clamp(range/1.6f,.26f,1f);
            float thinner = first ? .77f : 1;
            float nozzle = first ? Mth.lerp(focus,.071f,.153f) : Mth.lerp(focus,.103f,.218f);
            float flare = first ? Mth.lerp(focus,12,32) : Mth.lerp(focus,15,38);
            scope(plume,range,fit*nozzle,flare,Mth.lerp(focus,9.8f,7.7f),plumeLife,
                Mth.lerp(focus,.57f,.41f),.144f*thinner*fit,Mth.lerp(focus,.315f,.391f)*thinner*fit);
            // The main streams use the exact same linearly changing half-angle as gameplay.
            float angle = Mth.lerp(focus,4,19);
            float jet = first ? Mth.lerp(focus,.056f,.126f) : Mth.lerp(focus,.087f,.185f);
            scope(flow,range,fit*jet,angle,Mth.lerp(focus,35,24),flowLife,
                Mth.lerp(focus,.71f,.38f),.055f*fit,Mth.lerp(focus,.196f,.318f)*fit);
            float flakes = first ? .111f : .143f;
            scope(shards,range,fit*jet*.85f,angle,Mth.lerp(focus,27,20),shardLife,
                Mth.lerp(focus,.63f,.39f),.030f*fit,(flakes+.021f*focus)*fit);
        }

        private Outlet pose(float partial) {
            if (!(level.getEntity(id) instanceof Player owner) || !owner.isAlive())
                return new Outlet(from,UP,0);
            Vec3 eye = owner.getEyePosition(partial);
            Vec3 look = owner.getViewVector(partial).normalize();
            boolean first = near(id) && Minecraft.getInstance().getCameraEntity() == owner;
            Vec3 hand = forwardSprayOutlet(eye,look,IceSprayPose.outlet(owner,partial,first),to);
            if (hand == null) return new Outlet(eye,look,0);
            Vec3 d = to.subtract(hand);
            double length = d.length();
            return new Outlet(hand,d.scale(1/length),(float)length);
        }

        @Override public Level getLevel() { return level; }

        @Override public void updateFXObjectTick(IFXObject object) {
            place(object,1);
        }

        @Override public void updateFXObjectFrame(IFXObject object, float partial) {
            place(object,partial);
        }

        private void place(IFXObject object, float partial) {
            Outlet outlet = pose(partial);
            if (object == plume) adjust(outlet);
            object.updatePos(outlet.at.toVector3f());
            object.updateRotation(new Quaternionf().rotationTo(UP.toVector3f(),outlet.axis.toVector3f()));
        }
    }

    /** A late endpoint can't draw the jet sideways or backward through the player. */
    static Vec3 forwardSprayOutlet(Vec3 eye, Vec3 look, Vec3 palm, Vec3 end) {
        if (!finite(eye) || !finite(look) || !finite(palm) || !finite(end)) return null;
        Vec3 forward = look.normalize(), delta = end.subtract(eye);
        double ahead = delta.dot(forward);
        if (ahead <= .035 || ahead*ahead < delta.lengthSqr()*.70) return null;
        Vec3 offset = palm.subtract(eye);
        double depth = offset.dot(forward);
        // When the wall is closer than the wrist, move the nozzle inward but keep the accepted impact.
        double safeDepth = ahead - Math.min(.12,ahead*.35);
        Vec3 start = depth <= .025 || offset.lengthSqr() > 4
            ? eye.add(forward.scale(Math.min(.08,safeDepth)))
            : eye.add(offset.scale(Math.min(1,safeDepth/depth)));
        return end.subtract(start).dot(forward) > .012 ? start : null;
    }

    private record Outlet(Vec3 at, Vec3 axis, float range) {}

    private static boolean near(int id) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && mc.player.getId() == id && mc.options.getCameraType().isFirstPerson();
    }

    private static ParticleEmitter flowing(String name, ResourceLocation texture, int cap,int rate,
        int minLife,int maxLife,float minSize,float maxSize,int first,int mid,int last) {
        ParticleEmitter emitter = new ParticleEmitter();
        emitter.setName(name);
        ParticleConfig config = emitter.config;
        config.setDuration(20);
        config.setLooping(true);
        config.setMaxParticles(cap);
        config.setParallelUpdate(false);
        config.setParallelRendering(false);
        config.setStartLifetime(new RandomConstant(minLife,maxLife,false));
        size(config,minSize,maxSize);
        config.setStartColor(new Color(0xFFFFFFFF));
        config.setStartRotation(new NumberFunction3(new Constant(0),new Constant(0),new RandomConstant(-175,175,true)));
        config.setSimulationSpace(ParticleConfig.Space.World);
        config.shape.setShape(new Cone());
        config.emission.setEmissionRate(new Constant(rate));
        config.colorOverLifetime.setEnable(true);
        config.colorOverLifetime.setColor(gradient(first,mid,last));
        config.lights.setEnable(true);
        config.renderer.setLayer(RendererSetting.Layer.Translucent);
        material(config.material,texture,false);
        return emitter;
    }

    private static void charge(ParticleEmitter emitter,int rate,int minLife,int maxLife) {
        emitter.config.emission.setEmissionRate(new Constant(rate));
        emitter.config.setStartLifetime(new RandomConstant(minLife,maxLife,false));
    }

    private static void scope(ParticleEmitter emitter,float range,float radius,float angle,float speed,int life,
                              float speedFloor,float minSize,float maxSize) {
        ParticleConfig config = emitter.config;
        Cone volume = (Cone)config.shape.getShape();
        volume.setRadius(radius);
        volume.setAngle(angle);
        // Photon emits a normalized 0.05-unit velocity scaled by start speed.
        // Fit the moving particles to the clipped travel distance, even against a close wall.
        float cap = Math.min(speed,Math.max(.06f,(range-radius)*18.4f/life));
        config.setStartSpeed(new RandomConstant(cap*speedFloor,cap,true));
        size(config,minSize,maxSize);
    }

    private static void size(ParticleConfig config,float min,float max) {
        config.setStartSize(new NumberFunction3(new RandomConstant(min,max,true),
            new RandomConstant(min,max,true),new Constant(max)));
    }

    private static void hit(ClientLevel level, Vec3 at, boolean advanced) {
        ParticleEmitter chips = burst("xgeneration_ice_hit_shards",SHARD,advanced ? 15 : 10,8,14,
            .072f,advanced ? .155f : .120f,.95f,2.32f,0xF8F2FCFF,0xD3A5DFFE,0x005692C8,false);
        sphere(chips,.15f);
        chips.config.physics.setEnable(true);
        chips.config.physics.setHasCollision(false);
        chips.config.physics.setGravity(new Constant(.19f));
        submit(level,chips,at.add(0,.035,0),null);
        ParticleEmitter vapour = burst("xgeneration_ice_hit_mist",MIST,advanced ? 4 : 3,7,11,
            .20f,.36f,.34f,.66f,0x4DD0EEFF,0x49A4D9F4,0x0065AADD,false);
        sphere(vapour,.12f);
        submit(level,vapour,at,null);
        EMISSIONS[2]++;
    }

    private static void wallSeed(ClientLevel level, Vec3 center, Vec3 along, boolean advanced) {
        StrokeVisual stroke = strokeVisual(along);
        float gatherSpeed = (float)(stroke.span/.30);
        ParticleEmitter seeds = burst("xgeneration_ice_wall_seed",SHARD,advanced ? 6 : 4,4,6,
            .018f,.046f,-.98f*gatherSpeed,-.44f*gatherSpeed,0xF6ECFCFF,0xBAADEBFA,0x006FADDB,false);
        Sphere gather = new Sphere();
        gather.setRadius(.46f);
        gather.setRadiusThickness(.69f);
        seeds.config.shape.setShape(gather);
        seeds.config.shape.setScale(new NumberFunction3((float)(stroke.span*.92),.041f,
            (float)Math.min(.15,stroke.span*.49)));
        // Only seed the footprint. There is no client timer that implies it will grow.
        submit(level,seeds,center.add(stroke.tangent.scale(stroke.span*.13)).add(0,.028,0),stroke.turn());
        EMISSIONS[3]++;
    }

    private static void wallCrest(ClientLevel level, Vec3 point, Vec3 along, boolean advanced) {
        StrokeVisual stroke = strokeVisual(along);
        int count = advanced && stroke.span >= .24 ? 3 : 2;
        ParticleEmitter chips = burst("xgeneration_ice_wall_crest",SHARD,count,4,7,
            .022f,.057f,.20f,.49f,0xF3EAFBFF,0xC4AEE9FC,0x006295C8,false);
        chips.config.shape.setShape(new Box());
        chips.config.shape.setScale(new NumberFunction3((float)(stroke.span*.83),.026f,
            (float)Math.min(.093,stroke.span*.37)));
        // The packet is the visible crest height already reached by the server. Short,
        // slow-moving grains do not predict a future height or float up a phantom wall.
        submit(level,chips,point.add(0,.014,0),stroke.turn());
        EMISSIONS[5]++;
    }

    private static StrokeVisual strokeVisual(Vec3 along) {
        double length = along.horizontalDistance();
        boolean hasSpan = Double.isFinite(length) && length > .015;
        double span = hasSpan ? Mth.clamp(length,.12,.48) : .28;
        Vec3 tangent = hasSpan ? new Vec3(along.x/length,0,along.z/length) : ACROSS;
        return new StrokeVisual(span,tangent);
    }

    private record StrokeVisual(double span, Vec3 tangent) {
        Quaternionf turn() {
            // Yaw only: drawing in the opposite direction never flips the vertical axis.
            return new Quaternionf().rotationY((float)-Math.atan2(tangent.z,tangent.x));
        }
    }

    private static void surfaceFrost(ClientLevel level, Vec3 contact, boolean advanced) {
        // One sparse frozen-contact puff, never a continuous emitter or a persistent fog.
        ParticleEmitter dust = burst("xgeneration_ice_surface_frost",GRAINS,advanced ? 6 : 4,7,11,
            .11f,.23f,.58f,1.05f,0xB5F6FDFF,0x78C0E6FA,0x00619BD0,false);
        sphere(dust,.18f);
        submit(level,dust,contact.add(0,.055,0),null);
        EMISSIONS[4]++;
    }

    private static void groundPunch(ClientLevel level,Vec3 center,boolean advanced,boolean surge,float scale) {
        float charge=surge?Mth.clamp((scale-1f)/.65f,0f,1f):0f;
        float mass=surge?1.16f+.39f*charge:1f;
        // One crisp, concentrated contact from the real server event. The held
        // fist empties here; the later forward groups supply their own location cues.
        ParticleEmitter chips=burst("xgeneration_ice_stomp_impact_chips",SHARD,
                (advanced?38:29)+(surge?12+Math.round(18*charge):0),surge?5:8,surge?11:15,
                .039f*mass,.15f*mass,1.25f*mass,2.75f*mass,
                0xFAF5FDFF,0xAF91DFFF,0x005EACE4,false);
        sphere(chips, .30f*mass);
        chips.config.shape.setScale(new NumberFunction3(.48f,.085f,.48f));
        if(surge){
            chips.config.physics.setEnable(true);
            chips.config.physics.setHasCollision(false);
            chips.config.physics.setGravity(new Constant(.14f));
        }
        submit(level,chips,center.add(0,.075,0),null);
        ParticleEmitter frost=burst("xgeneration_ice_stomp_impact_frost",GRAINS,
                (advanced?29:22)+(surge?6+Math.round(14*charge):0),surge?4:8,surge?9:12,
                .12f*mass,.29f*mass,.65f*mass,1.56f*mass,
                0xC2E3F8FF,0x849AD7EE,0x00509EC8,false);
        sphere(frost, .38f*mass);
        frost.config.shape.setScale(new NumberFunction3(.62f,.10f,.62f));
        submit(level,frost,center.add(0,.053,0),null);
        if(surge){
            // A tight upward crown of sharp ice fragments marks the precise
            // fist-floor collision, not a second terrain wave.
            var crown=burst("xgeneration_ice_surge_fist_snap",SHARD,8+Math.round(10*charge),4,8,
                    .043f*mass,.121f*mass,2.2f*mass,4.0f*mass,
                    0xF8EFFBFF,0xC7B3E5FF,0x006198BE,false);
            Cone cone=new Cone();
            cone.setRadius(.12f+.07f*charge);
            cone.setAngle(58);
            crown.config.shape.setShape(cone);
            crown.config.physics.setEnable(true);
            crown.config.physics.setHasCollision(false);
            crown.config.physics.setGravity(new Constant(.18f));
            submit(level,crown,center.add(0,.08,0),null);
        }
        EMISSIONS[6]++;
    }
    /** Overlapping twin jets: the visible meeting point seeds the arc's actual frost band. */
    private static final class StompWake {
        final Vec3 origin;
        final boolean advanced;
        final float scale;
        final long start;
        int wave;

        StompWake(Vec3 origin,boolean advanced,float scale,long start) {
            this.origin=origin; this.advanced=advanced;
            this.scale=scale; this.start=start;
        }

        boolean tick(ClientLevel level,long now) {
            if (wave>=3 || now-start>15) return true;
            int[] ticks={0,4,8};
            if (now-start<ticks[wave]) return false;
            double[] radii=advanced ? new double[]{.92,1.89,3.0} : new double[]{.82,1.38,2.05};
            int count=wave==2?10:wave==1?8:6;
            double r=radii[wave]*(1+(scale-1)*(wave==0?.32:wave==1?.76:1));
            for(int i=0;i<count;i++){
                double heading=Math.PI*2*i/count+wave*.19;
                Vec3 out=new Vec3(Math.cos(heading),0,Math.sin(heading));
                Vec3 at=origin.add(out.scale(r));
                if(!level.hasChunkAt(net.minecraft.core.BlockPos.containing(at)))continue;
                var ray=level.clip(new net.minecraft.world.level.ClipContext(at.add(0,.88,0),
                        at.add(0,-.95,0),net.minecraft.world.level.ClipContext.Block.COLLIDER,
                        net.minecraft.world.level.ClipContext.Fluid.NONE,Minecraft.getInstance().player));
                if(ray.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK ||
                        ray.getDirection()!=net.minecraft.core.Direction.UP)continue;
                var burst=burst("xgeneration_ice_stomp_outward_wave",wave==2?SHARD:GRAINS,4,5,9,
                        .06f,.16f,.65f,1.5f,0xF4E8FBFF,0xB8A9DDF7,0x00598EBB,false);
                sphere(burst,.095f);
                burst.config.shape.setScale(new NumberFunction3(.15f,.04f,.15f));
                submit(level,burst,ray.getLocation().add(0,.060,0),null);
            }
            EMISSIONS[13]++;
            return ++wave>=3;
        }
    }

    private static void skillCue(ClientLevel level,Vec3 center,int cue) {
        if(cue<0||cue>3)return;
        String name=switch(cue){case 0->"trail_gather";case 1->"form_crystallize";case 2->"flight_lift";default->"form_dissolve";};
        boolean body=cue==1||cue==3;
        float radius=body?.47f:cue==2?.38f:.32f;
        var burst=burst("xgeneration_ice_"+name,cue==1?SHARD:GRAINS,
                cue==1?25:cue==2?19:12,6,12,.075f,.18f,.82f,1.86f,
                0xEDEBFAFF,0xADABDFF8,0x00699CC1,false);
        sphere(burst,radius);
        burst.config.shape.setScale(new NumberFunction3(radius,body?.78f:cue==2?.24f:.08f,radius));
        submit(level,burst,center,null);
        EMISSIONS[12]++;
    }

    private static void arcHands(ClientLevel level, Vec3 handsCenter, Vec3 target, int sourceId) {
        Vec3 forward = target.subtract(handsCenter);
        if (forward.lengthSqr() < .04 || forward.lengthSqr() > 36) return;
        var mc = Minecraft.getInstance();
        Vec3 normal=forward.normalize();
        Vec3 side;
        if (normal.horizontalDistanceSqr()<.0001 && level.getEntity(sourceId) instanceof LivingEntity caster) {
            // Directly overhead: keep left and right attached to the caster's yaw.
            Vec3 heading=Vec3.directionFromRotation(0,caster.getViewYRot(mc.getFrameTime()));
            side=new Vec3(-heading.z,0,heading.x);
        } else {
            side=ShieldPlane.of(normal).right().scale(-1);
        }
        Vec3 targetSide=side;
        if (mc.player!=null && mc.player.getId()==sourceId && mc.options.getCameraType().isFirstPerson()) {
            // Match the rendered first-person palms; the wall's world position still comes from the server.
            Vec3 view=mc.player.getViewVector(mc.getFrameTime()).normalize();
            Vec3 heading=Vec3.directionFromRotation(0,mc.player.getViewYRot(mc.getFrameTime()));
            Vec3 lateral=new Vec3(-heading.z,0,heading.x);
            Vec3 up=lateral.cross(view).normalize();
            Vec3 origin=mc.player.getEyePosition(mc.getFrameTime()).add(view.scale(.72)).subtract(up.scale(.25));
            if (origin.distanceToSqr(handsCenter)<1.10 && origin.distanceToSqr(target)>.14) {
                handsCenter=origin;
                side=lateral;
            }
        }
        for (int i : new int[]{-1,1}) {
            Vec3 hand=handsCenter.add(side.scale(i*.28));
            Vec3 meet=target.add(targetSide.scale(i*.10));
            Vec3 axis=meet.subtract(hand);
            if (axis.lengthSqr()<.09) continue;
            float speed=(float) Mth.clamp(axis.length()*2.45,2.2,6.4);
            Quaternionf turn=new Quaternionf().rotationTo(UP.toVector3f(),axis.normalize().toVector3f());
            ParticleEmitter crystals=burst("xgeneration_ice_arc_palm",GRAINS,22,6,10,
                    .056f,.167f,speed*.65f,speed,0xECF6FDFF,0xCEACDDF8,0x005884AB,false);
            Cone crystalJet=new Cone();
            crystalJet.setRadius(.054f);
            crystalJet.setAngle(10);
            crystals.config.shape.setShape(crystalJet);
            submit(level,crystals,hand,turn);
            ParticleEmitter powder=burst("xgeneration_ice_arc_palm_powder",POWDER,11,6,10,
                    .12f,.246f,speed*.56f,speed*.86f,0xADEDFBFF,0x9FC4ECFA,0x005D99BE,false);
            Cone mistJet=new Cone();
            mistJet.setRadius(.059f);
            mistJet.setAngle(14);
            powder.config.shape.setShape(mistJet);
            submit(level,powder,hand,turn);
        }
        // Local cold vapor pools where the two streams hit, never as a ground-start effect.
        ParticleEmitter cloud=burst("xgeneration_ice_arc_convergence",POWDER,7,5,9,
                .20f,.34f,.48f,.94f,0x8FD9F5FF,0x64AADCF5,0x00689CBD,false);
        sphere(cloud,.135f);
        cloud.config.shape.setScale(new NumberFunction3(.28f,.22f,.13f));
        submit(level,cloud,target,null);
        EMISSIONS[7]++;
    }

    /** One planar pulse as a new shield appears; the actual round body grows independently. */
    private static void shieldFlash(ClientLevel level, Vec3 center, Vec3 direction, float radius) {
        if (!Float.isFinite(radius) || direction.lengthSqr()<.01) return;
        ShieldPlane plane=ShieldPlane.of(direction);
        Vec3 normal=plane.normal();
        float rim=Mth.clamp(radius,.16f,.90f);
        for (int i=0;i<10;i++) {
            double angle=2*Math.PI*i/10;
            Vec3 radial=plane.radial(angle);
            Vec3 at=center.add(radial.scale(rim*.84)).add(normal.scale(-.025));
            var spark=burst("xgeneration_ice_round_rim_flash",SHARD,3,5,9,
                    .042f,.11f,1.25f,2.05f,0xFFF4FDFF,0xCE9BDBFF,0x0058A4D0,false);
            Cone jet=new Cone();
            jet.setRadius(.065f);
            jet.setAngle(20);
            spark.config.shape.setShape(jet);
            Vec3 velocity=radial.subtract(normal.scale(.12)).normalize();
            submit(level,spark,at,new Quaternionf().rotationTo(UP.toVector3f(),velocity.toVector3f()));
        }
        ParticleEmitter halo=burst("xgeneration_ice_round_rim_mist",POWDER,11,7,12,
                .12f,.27f,.50f,1.36f,0xA0E8FAFF,0x85AFE0F8,0x005B8FC3,false);
        sphere(halo,.26f);
        halo.config.shape.setScale(new NumberFunction3(.48f,.48f,.48f));
        submit(level,halo,center,null);
        EMISSIONS[8]++;
    }

    /** Chip off a few small fragments only when a new fracture stage appears. */
    private static void shieldCrack(ClientLevel level, Vec3 center, Vec3 direction, float radius) {
        if (!Float.isFinite(radius) || direction.lengthSqr()<.01) return;
        ShieldPlane plane=ShieldPlane.of(direction);
        float size=Mth.clamp(radius,.16f,1.70f);
        var chips=burst("xgeneration_ice_round_crack",SHARD,9,5,9,
                .032f,.082f,.62f,1.7f,0xDCEBFAFF,0xAC9FD5F3,0x005C87A8,false);
        chips.config.shape.setShape(new Box());
        chips.config.shape.setScale(new NumberFunction3(size,size*.85f,.10f));
        chips.config.physics.setEnable(true);
        chips.config.physics.setHasCollision(false);
        chips.config.physics.setGravity(new Constant(.16f));
        submit(level,chips,center,plane.rotation());
        EMISSIONS[18]++;
    }

    /** Large bright chunks leave the struck plate, then fall and dissolve. */
    private static void shieldShatter(ClientLevel level, Vec3 center, Vec3 direction, float radius) {
        if (!Float.isFinite(radius) || direction.lengthSqr()<.01) return;
        ShieldPlane plane=ShieldPlane.of(direction);
        Vec3 normal=plane.normal();
        float outer=Mth.clamp(radius,.16f,1.70f);
        for (int i=0;i<7;i++) {
            double angle=2*Math.PI*i/7+.24;
            Vec3 radial=plane.radial(angle);
            float offset=outer*(.41f+.11f*(i%4));
            Vec3 at=center.add(radial.scale(offset));
            boolean plate=i%2==0;
            float scale=.48f+.52f*Math.min(1,outer);
            ParticleEmitter chunk=burst("xgeneration_ice_round_shatter",plate?SHIELD_PLATE:SHARD,plate?3:6,
                    plate?10:7,plate?18:12,(plate?.17f:.05f)*scale,(plate?.34f:.14f)*scale,
                    1.78f,4.2f,0xFFF3FCFF,0xD5AFDEFC,0x00618EAE,false);
            Cone fan=new Cone();
            fan.setRadius(.095f);
            fan.setAngle(31);
            chunk.config.shape.setShape(fan);
            chunk.config.physics.setEnable(true);
            chunk.config.physics.setHasCollision(false);
            chunk.config.physics.setGravity(new Constant(.19f));
            Vec3 outward=radial.add(normal.scale(i%2==0 ? .54 : -.54)).normalize();
            submit(level,chunk,at,new Quaternionf().rotationTo(UP.toVector3f(),outward.toVector3f()));
        }
        ParticleEmitter powder=burst("xgeneration_ice_round_shatter_cloud",POWDER,16,9,14,
                .22f,.44f,.61f,1.55f,0xA9DFF3FF,0x72B5DEF7,0x006598BE,false);
        sphere(powder,.39f);
        submit(level,powder,center,null);
        EMISSIONS[9]++;
    }

    /** A hit chips only the struck panel; the larger burst marks the newly opened gap. */
    private static void wallPieceBreak(ClientLevel level, Vec3 center, Vec3 along, float scale, boolean shattered) {
        if (!Float.isFinite(scale)) return;
        StrokeVisual stroke=strokeVisual(along);
        float height=Mth.clamp(scale,.12f,2f);
        var fragments=burst(shattered?"xgeneration_ice_wall_panel_shatter":"xgeneration_ice_wall_panel_chips",
                SHARD,shattered?17:5,shattered?8:5,shattered?14:9,
                shattered?.053f:.037f,shattered?.16f:.093f,shattered?1.34f:.74f,shattered?3.28f:1.38f,
                0xFFF1FCFF,0xC1A9DEF6,0x006796BD,false);
        fragments.config.shape.setShape(new Box());
        fragments.config.shape.setScale(new NumberFunction3((float)(stroke.span*.80),
                shattered?Math.max(.14f,height*.68f):.16f,.12f));
        fragments.config.physics.setEnable(true);
        fragments.config.physics.setHasCollision(false);
        fragments.config.physics.setGravity(new Constant(.15f));
        submit(level,fragments,center,stroke.turn());
        if (shattered) {
            var dust=burst("xgeneration_ice_wall_panel_shatter_frost",POWDER,8,6,10,
                    .15f,.26f,.65f,1.12f,0xA9E3F6FF,0x6EA6D5F1,0x005987AE,false);
            sphere(dust,.15f);
            dust.config.shape.setScale(new NumberFunction3((float)stroke.span,.22f,.15f));
            submit(level,dust,center,stroke.turn());
        }
        EMISSIONS[shattered?10:11]++;
    }

        /** A close melee hit cracks the coat into small outward-moving splinters, not a screen flash. */
    private static void shellShatter(ClientLevel level, Vec3 hit, Vec3 push, float width) {
        float scale = Float.isFinite(width) ? Mth.clamp(width,.5f,1.40f) : .9f;
        Vec3 axis = push.normalize();
        boolean directional = axis.lengthSqr() > .1;
        var shards = burst("xgeneration_ice_shell_shatter_shards",SHARD,18+Math.round(7*scale),7,12,
                .052f,.119f+.033f*scale,1.52f,3.65f,
                0xFAEEFBFF,0xD0A8E4FF,0x00598ECC,false);
        if (directional) {
            var fan = new Cone();
            fan.setAngle(55f);
            fan.setRadius(.112f+.086f*scale);
            shards.config.shape.setShape(fan);
        } else {
            sphere(shards,.17f+.09f*scale);
        }
        shards.config.physics.setEnable(true);
        shards.config.physics.setHasCollision(false);
        shards.config.physics.setGravity(new Constant(.15f));
        Quaternionf turn = directional ? new Quaternionf().rotationTo(UP.toVector3f(),axis.toVector3f()) : null;
        submit(level,shards,hit.add(axis.scale(.068)),turn);

        var powder = burst("xgeneration_ice_shell_shatter_powder",POWDER,6+Math.round(4*scale),5,8,
                .087f,.155f+.047f*scale,.59f,1.33f,
                0x91D8F5FF,0x74B6E8FE,0x0062A9D8,false);
        sphere(powder,.125f+.051f*scale);
        powder.config.shape.setScale(new NumberFunction3(.89f,.65f,.89f));
        submit(level,powder,hit.add(axis.scale(.028)),null);
        EMISSIONS[14]++; // Internal index 13 remains reserved for the existing stomp wake.
    }

    /** Tiny local-space snaps stay attached to the newly iced right fist as its owner moves. */
    private static void fistCharge(ClientLevel level, Vec3 at, int source) {
        FistChargeAnchor hand = new FistChargeAnchor(level,at,source);
        var snaps = burst("xgeneration_ice_fist_charge_rime",GRAINS,10,4,7,
                .021f,.061f,.34f,.91f,0xE7E6F9FF,0xACB8E7FF,0x0069A8D5,false);
        sphere(snaps,.067f);
        snaps.config.setSimulationSpace(ParticleConfig.Space.Local);
        snaps.emmit(hand,hand.position(1).toVector3f(),null,null);
        remember(snaps);

        var chips = burst("xgeneration_ice_fist_charge_chips",SHARD,5,3,6,
                .023f,.049f,.52f,1.12f,0xF5EDF9FF,0xAC97DFFA,0x004D9AC8,false);
        sphere(chips,.048f);
        chips.config.setSimulationSpace(ParticleConfig.Space.Local);
        chips.emmit(hand,hand.position(1).toVector3f(),null,null);
        remember(chips);
        EMISSIONS[15]++;
    }

    private static final class FistChargeAnchor implements IEffect {
        final ClientLevel level;
        final Vec3 fallback;
        final int source;
        final LivingEntity actor;
        final double localRight, localUp, localForward;

        FistChargeAnchor(ClientLevel level,Vec3 at,int source) {
            this.level=level;
            this.fallback=at;
            this.source=source;
            this.actor=level.getEntity(source) instanceof LivingEntity living ? living : null;
            if (actor == null) {
                localRight=.34;
                localUp=1;
                localForward=.20;
            } else {
                Vec3 heading=Vec3.directionFromRotation(0,actor.getViewYRot(1));
                Vec3 right=new Vec3(-heading.z,0,heading.x).normalize();
                Vec3 d=at.subtract(actor.position());
                localRight=Mth.clamp(d.dot(right),.18,.67);
                localUp=Mth.clamp(d.y,.58,1.31);
                localForward=Mth.clamp(d.dot(heading),-.20,.69);
            }
        }

        Vec3 position(float partial) {
            if (actor == null || actor.isRemoved() || !actor.isAlive()) return fallback;
            Vec3 heading=Vec3.directionFromRotation(0,actor.getViewYRot(partial));
            Vec3 right=new Vec3(-heading.z,0,heading.x).normalize();
            if (near(source)) {
                Vec3 forward=actor.getViewVector(partial).normalize();
                Vec3 up=right.cross(forward).normalize();
                // Vanilla right palm. The anatomical side is fixed even if dominance is left.
                return actor.getEyePosition(partial).add(right.scale(.71)).subtract(up.scale(.52))
                        .add(forward.scale(1.10));
            }
            return actor.getPosition(partial).add(right.scale(localRight)).add(0,localUp,0)
                    .add(heading.scale(localForward));
        }

        @Override public Level getLevel() { return level; }

        @Override public void updateFXObjectTick(IFXObject object) { object.updatePos(position(1).toVector3f()); }

        @Override public void updateFXObjectFrame(IFXObject object,float partial) {
            object.updatePos(position(partial).toVector3f());
        }
    }

    /** The accepted sprint hit sends one forceful fan and a short cool impact pulse. */
    private static void sprintFistImpact(ClientLevel level,Vec3 hit,Vec3 push,float width) {
        float scale=Float.isFinite(width) ? Mth.clamp(width,.56f,1.40f) : .85f;
        Vec3 axis=push.normalize();
        boolean directional=axis.lengthSqr()>.1;
        var splinters=burst("xgeneration_ice_sprint_fist_shards",SHARD,24+Math.round(8*scale),6,12,
                .061f,.137f+.037f*scale,1.86f,4.34f,0xF6E3FAFF,0xD298DCFF,0x0056A5DD,false);
        if (directional) {
            Cone v=new Cone();
            v.setAngle(46f);
            v.setRadius(.098f+.105f*scale);
            splinters.config.shape.setShape(v);
        } else {
            sphere(splinters,.16f+.07f*scale);
        }
        splinters.config.physics.setEnable(true);
        splinters.config.physics.setHasCollision(false);
        splinters.config.physics.setGravity(new Constant(.17f));
        Quaternionf turn=directional ? new Quaternionf().rotationTo(UP.toVector3f(),axis.toVector3f()) : null;
        submit(level,splinters,hit.add(axis.scale(.080)),turn);

        var viewer=Minecraft.getInstance().player;
        float clear=viewer!=null && viewer.getEyePosition().distanceToSqr(hit)<.70 ? .74f : 1f;
        var pulse=burst("xgeneration_ice_sprint_fist_pulse",POWDER,8+Math.round(4*scale),4,8,
                .082f*clear,(.171f+.038f*scale)*clear,.69f,1.74f,
                0xB5D9F4FF,0x82ADEDFF,0x0061ABE0,false);
        sphere(pulse,.142f+.063f*scale);
        pulse.config.shape.setScale(new NumberFunction3(.82f,.68f,.82f));
        submit(level,pulse,hit.add(axis.scale(.105)),null);
        EMISSIONS[16]++;
    }

    /** The whole ice body breaks in two heights, with a brief soft fracture haze between them. */
    private static void bodyShatter(ClientLevel level,Vec3 center,Vec3 push,int source,float width) {
        float scale=Float.isFinite(width) ? Mth.clamp(width,.64f,1.16f) : .84f;
        var mc=Minecraft.getInstance();
        boolean own=near(source);
        boolean close=own || mc.player!=null && mc.options.getCameraType().isFirstPerson()
                && mc.player.getEyePosition().distanceToSqr(center)<1.50;
        float clear=close ? .71f : 1f;
        Vec3 axis=push.normalize();
        if (own && axis.horizontalDistanceSqr()>.01) {
            // Visible low in the player's own view; do not throw a white sheet into the camera.
            axis=new Vec3(axis.x,-.18,axis.z).normalize();
        }
        Vec3 high=center.add(axis.scale(.06)).add(0,.27+.088*scale,0);
        Vec3 low=center.subtract(axis.scale(.035)).add(0,-.32-.105*scale,0);
        var plates=burst("xgeneration_ice_body_shatter_plates",SHARD,
                (close ? 10 : 16)+Math.round(4*scale),8,13,
                .095f*clear,(.223f+.031f*scale)*clear,1.54f,3.42f,
                close ? 0xC5D6F4FF : 0xF1E3F9FF,0xB296D9FD,0x0053A9D5,false);
        // Broader plate silhouettes than the small shards used for a melee ice-shell hit.
        plates.config.setStartSize(new NumberFunction3(
                new RandomConstant(.134f*clear,(.274f+.031f*scale)*clear,true),
                new RandomConstant(.091f*clear,(.206f+.021f*scale)*clear,true),new Constant(.19f*clear)));
        Quaternionf turn=null;
        if (axis.lengthSqr()>.1) {
            var cone=new Cone();
            cone.setAngle(close ? 64f : 57f);
            cone.setRadius(.163f+.105f*scale);
            plates.config.shape.setShape(cone);
            turn=new Quaternionf().rotationTo(UP.toVector3f(),axis.toVector3f());
        } else {
            sphere(plates,.241f);
        }
        plates.config.physics.setEnable(true);
        plates.config.physics.setHasCollision(false);
        plates.config.physics.setGravity(new Constant(.108f));
        submit(level,plates,high,turn);

        var chunks=burst("xgeneration_ice_body_shatter_chunks",SHARD,
                13+Math.round(5*scale),6,11,.051f*clear,(.118f+.034f*scale)*clear,
                1.10f,2.93f,0xF0DCF7FF,0xBC91CFF5,0x004F8CC3,false);
        sphere(chunks,.184f+.098f*scale);
        chunks.config.shape.setScale(new NumberFunction3(1.05f,.61f,1.05f));
        chunks.config.physics.setEnable(true);
        chunks.config.physics.setHasCollision(false);
        chunks.config.physics.setGravity(new Constant(.16f));
        submit(level,chunks,low,null);

        var frost=burst("xgeneration_ice_body_shatter_frost",POWDER,
                (close ? 6 : 9)+Math.round(3*scale),4,8,
                .099f*clear,(.198f+.043f*scale)*clear,.58f,1.39f,
                close ? 0x60D9F7FF : 0x91DDF7FF,0x6AAADDF8,0x006BA4D1,false);
        sphere(frost,.197f+.063f*scale);
        frost.config.shape.setScale(new NumberFunction3(.81f,.71f,.81f));
        submit(level,frost,center.add(0,-.028,0),null);
        EMISSIONS[17]++;
    }

    /** A brief braking burst under the body, followed by a small ground-hugging recoil. */
    private static void emergencyFall(ClientLevel level,Vec3 origin,Vec3 supplied,int source,float focus) {
        float strength = Float.isFinite(focus) ? Mth.clamp(focus,0,1) : .4f;
        boolean own = near(source);
        Vec3 raw = supplied != null ? supplied : origin.add(0,-.96,0);
        if (raw.y >= origin.y-.04 || raw.distanceToSqr(origin) > 9) raw=origin.add(0,-.96,0);
        // The server gives a point .14 below the feet. Use the actual floor when
        // tracked locally; otherwise place the rebound just above those feet.
        Vec3 surface=raw.add(0,.162,0);
        Entity actor=level.getEntity(source);
        if (actor != null) {
            var hit=level.clip(new ClipContext(origin,raw,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,actor));
            if (hit.getType() == HitResult.Type.BLOCK && hit.getDirection() == net.minecraft.core.Direction.UP)
                surface=hit.getLocation().add(0,.022,0);
        }
        Vec3 ray=surface.subtract(origin);
        double length=ray.length();
        if (ray.y < -.055 && length > .075) {
            int life=7;
            int count=(own ? 23 : 34)+Math.round(5*strength);
            float span=(float)Math.min(length,2.7);
            float taper=Mth.clamp(span/.56f,.32f,1);
            var jet=burst("xgeneration_ice_emergency_fall_jet",GRAINS,count,4,life,
                    .059f*taper,(own ? .141f : .184f)*taper,.74f,2.7f,
                    own ? 0xCDD5F5FF : 0xF2EDFAFF,0xC2AEE6FF,0x0055A1DA,false);
            jet.config.shape.setShape(new Cone());
            scope(jet,span,.096f*taper,own ? 11 : 17,7.2f,life,.68f,.059f*taper,
                    (own ? .141f : .184f)*taper);
            submit(level,jet,origin,new Quaternionf().rotationTo(UP.toVector3f(),ray.normalize().toVector3f()));
        }

        int dustCount=(own ? 10 : 17)+Math.round(4*strength);
        var recoil=burst("xgeneration_ice_emergency_fall_recoil",POWDER,dustCount,5,9,
                own ? .082f : .112f,own ? .169f : .237f,.80f,1.79f,
                own ? 0x74D2F2FF : 0xB0DFF9FF,0x79ABE6FA,0x0064A6D5,false);
        var fan = new Cone();
        fan.setRadius(own ? .091f : .136f);
        fan.setAngle(80);
        recoil.config.shape.setShape(fan);
        recoil.config.shape.setScale(new NumberFunction3(1.05f,.36f,1.05f));
        var bounce = new EmissionSetting.Burst();
        bounce.time = 2;
        bounce.setCount(new Constant(dustCount));
        bounce.cycles = 1;
        bounce.probability = 1;
        recoil.config.setDuration(5);
        recoil.config.emission.setBursts(java.util.List.of(bounce));
        submit(level,recoil,surface,null);
        EMISSIONS[18]++;
    }

    private static ParticleEmitter burst(String name, ResourceLocation texture, int count, int minLife, int maxLife,
        float minSize, float maxSize, float minSpeed, float maxSpeed, int first, int mid, int last, boolean additive) {
        ParticleEmitter emitter = new ParticleEmitter();
        emitter.setName(name);
        ParticleConfig config = emitter.config;
        config.setDuration(3);
        config.setLooping(false);
        config.setMaxParticles(count+1);
        config.setStartLifetime(new RandomConstant(minLife,maxLife,false));
        config.setStartSize(new NumberFunction3(new RandomConstant(minSize,maxSize,true),
            new RandomConstant(minSize,maxSize,true),new Constant(maxSize)));
        config.setStartSpeed(new RandomConstant(minSpeed,maxSpeed,true));
        config.setStartColor(new Color(0xFFFFFFFF));
        config.setStartRotation(new NumberFunction3(new Constant(0),new Constant(0),new RandomConstant(-60,60,true)));
        config.setSimulationSpace(ParticleConfig.Space.World);
        config.emission.setEmissionRate(new Constant(0));
        EmissionSetting.Burst event = new EmissionSetting.Burst();
        event.time = 0;
        event.setCount(new Constant(count));
        event.cycles = 1;
        event.probability = 1;
        config.emission.setBursts(java.util.List.of(event));
        config.colorOverLifetime.setEnable(true);
        config.colorOverLifetime.setColor(gradient(first,mid,last));
        config.lights.setEnable(true);
        config.renderer.setLayer(RendererSetting.Layer.Translucent);
        material(config.material,texture,additive);
        return emitter;
    }

    private static void sphere(ParticleEmitter emitter, float radius) {
        Sphere volume = new Sphere();
        volume.setRadius(radius);
        volume.setRadiusThickness(1);
        emitter.config.shape.setShape(volume);
    }

    private static void submit(ClientLevel level, ParticleEmitter emitter, Vec3 at, Quaternionf turn) {
        emitter.emmit(() -> level,at.toVector3f(),turn,null);
        remember(emitter);
    }

    private static void remember(ParticleEmitter emitter) {
        while (BURSTS.size() >= MAX_BURSTS) BURSTS.removeFirst().remove(true);
        BURSTS.addLast(emitter);
    }

    private static void material(MaterialSetting setting, ResourceLocation texture, boolean additive) {
        setting.setMaterial(new TextureMaterial(texture));
        setting.setCull(false);
        setting.setDepthTest(true);
        setting.setDepthMask(false);
        BlendMode blend = setting.getBlendMode();
        blend.setEnableBlend(true);
        blend.setSrcColorFactor(GlStateManager.SourceFactor.SRC_ALPHA);
        blend.setDstColorFactor(additive ? GlStateManager.DestFactor.ONE : GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setSrcAlphaFactor(GlStateManager.SourceFactor.ONE);
        blend.setDstAlphaFactor(additive ? GlStateManager.DestFactor.ONE : GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
        blend.setBlendFunc(BlendMode.BlendFuc.ADD);
    }

    private static Gradient gradient(int... stops) {
        Gradient result = new Gradient();
        GradientColor color = result.getGradientColor();
        color.getAP().clear();
        color.getRP().clear();
        color.getGP().clear();
        color.getBP().clear();
        for (int i = 0; i < stops.length; i++) {
            float time = (float)i / (stops.length-1);
            int argb = stops[i];
            color.addAlpha(time,(argb >>> 24)/255f);
            color.addRGB(time,(argb >>> 16 & 255)/255f,(argb >>> 8 & 255)/255f,(argb & 255)/255f);
        }
        return result;
    }

    private static boolean finite(Vec3 v) {
        return v != null && Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }
}
