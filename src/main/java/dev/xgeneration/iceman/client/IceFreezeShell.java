package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.SheepFurModel;
import net.minecraft.client.model.SlimeModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Sheep;
import net.minecraft.world.entity.monster.Slime;
import net.minecraft.world.item.ArmorItem;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;

/** A tracked, temporary coating on the animated model. It has no collision or gameplay state. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class IceFreezeShell {
    private static final Map<Integer, Mark> MARKS = new LinkedHashMap<>();
    private static final int MAX_MARKS = 124, PENDING_TICKS = 8;
    private static final float BUILD_TICKS = 4, FADE_TICKS = 10;
    private static final RenderType ICE = RenderType.entityTranslucentCull(
            XGeneration.id("textures/fx/ice_entity_rime.png"));
    private static ClientLevel world;

    private IceFreezeShell() {}

    /** Accepts only the server's presentation lifetime; a refresh doesn't restart the build. */
    public static void accept(int entityId, int durationTicks) {
        var level = Minecraft.getInstance().level;
        switchWorld(level);
        if (level == null || entityId < 0) return;
        if (durationTicks <= 0) {
            MARKS.remove(entityId);
            return;
        }
        Entity target = level.getEntity(entityId);
        if (target != null && (!(target instanceof LivingEntity) || !target.isAlive())) return;
        long now = level.getGameTime();
        long until = now + Math.min(180,durationTicks);
        Mark mark = MARKS.get(entityId);
        if (mark != null && now < mark.until && (mark.target == null || mark.target == target)) {
            // A weaker spray or ice fist can replace a mastered shell with a shorter coat.
            mark.until = until;
            if (target instanceof LivingEntity living) mark.target = living;
            return;
        }
        MARKS.remove(entityId);
        if (MARKS.size() >= MAX_MARKS) {
            var oldest = MARKS.entrySet().iterator();
            oldest.next();
            oldest.remove();
        }
        MARKS.put(entityId,new Mark(now,until,target instanceof LivingEntity living ? living : null));
    }

    private static void switchWorld(ClientLevel level) {
        if (world == level) return;
        MARKS.clear();
        world = level;
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        switchWorld(null);
    }

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        ClientLevel level = Minecraft.getInstance().level;
        switchWorld(level);
        if (level == null || MARKS.isEmpty()) return;
        long now = level.getGameTime();
        MARKS.entrySet().removeIf(entry -> {
            Mark mark = entry.getValue();
            if (now >= mark.until) return true;
            Entity tracked = level.getEntity(entry.getKey());
            if (mark.target != null) return tracked != mark.target || !mark.target.isAlive();
            if (tracked instanceof LivingEntity living && living.isAlive()) {
                mark.target = living;
                return false;
            }
            return tracked != null || now-mark.start > PENDING_TICKS;
        });
    }

    private static final class Mark {
        final long start;
        long until;
        LivingEntity target;

        Mark(long start, long until, LivingEntity target) {
            this.start = start;
            this.until = until;
            this.target = target;
        }
    }

    @Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class RegisterLayers {
        @SubscribeEvent
        public static void addLayers(EntityRenderersEvent.AddLayers event) {
            // Cover real wool and jelly outlines rather than the smaller vanilla inner models.
            OuterModels outer = new OuterModels(
                    new SheepFurModel<>(event.getEntityModels().bakeLayer(ModelLayers.SHEEP_FUR)),
                    new SlimeModel<>(event.getEntityModels().bakeLayer(ModelLayers.SLIME_OUTER)));
            Set<EntityRenderer<?>> installed = Collections.newSetFromMap(new IdentityHashMap<>());
            for (String skin : event.getSkins()) add(event.getPlayerSkin(skin),installed,outer);
            for (EntityType<?> type : ForgeRegistries.ENTITY_TYPES.getValues()) {
                add(event.getEntityRenderer(type),installed,outer);
            }
        }

        private static void add(EntityRenderer<?> renderer, Set<EntityRenderer<?>> installed, OuterModels outer) {
            if (renderer instanceof LivingEntityRenderer<?,?> living && installed.add(renderer)) addLiving(living,outer);
        }

        private static <T extends LivingEntity, M extends EntityModel<T>> void addLiving(
                LivingEntityRenderer<T,M> renderer, OuterModels outer) {
            renderer.addLayer(new ShellLayer<>(renderer,outer));
        }
    }

    private record OuterModels(SheepFurModel<Sheep> wool, SlimeModel<Slime> slime) {}

    private static final class ShellLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T,M> {
        private final OuterModels outer;

        ShellLayer(LivingEntityRenderer<T,M> parent, OuterModels outer) {
            super(parent);
            this.outer = outer;
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int packedLight, T actor,
                           float walk, float gait, float partial, float age, float yaw, float pitch) {
            if (MARKS.isEmpty() || actor.level() != world || !actor.isAlive() || actor.isSpectator()
                    || actor.isInvisible()) return;
            Mark mark = MARKS.get(actor.getId());
            if (mark == null || mark.target != null && mark.target != actor) return;
            long now = actor.level().getGameTime();
            if (now >= mark.until) return;
            mark.target = actor;

            float build = ease((now-mark.start+partial+.35f)/BUILD_TICKS);
            float thaw = ease((mark.until-now-partial)/FADE_TICKS);
            float strength = (.34f+.66f*build)*thaw;
            if (strength <= .018f) return;
            float armorRoom = 0;
            for (var equipment : actor.getArmorSlots()) {
                if (equipment.getItem() instanceof ArmorItem) { armorRoom = .016f; break; }
            }
            float width = Math.min(.052f,Mth.clamp(actor.getBbWidth()*.034f,.010f,.038f)+armorRoom)
                    *(.49f+.51f*build)*(.67f+.33f*thaw);
            int packedIceLight = LightTexture.pack(Math.max(7,LightTexture.block(packedLight)),LightTexture.sky(packedLight));
            float alpha = .68f*strength;
            // Model UVs, not world-space noise, keep the crack network attached to moving limbs.
            int seed = actor.getUUID().hashCode();
            var glaze = new GlazeVertices(buffers.getBuffer(ICE),width,(seed&31)/32f,((seed>>>5)&31)/32f);
            if (actor instanceof Sheep sheep && !sheep.isSheared()) {
                renderOuter(outer.wool,sheep,pose,glaze,packedIceLight,walk,gait,partial,age,yaw,pitch,alpha);
            } else if (actor instanceof Slime slime && actor.getType() == EntityType.SLIME) {
                renderOuter(outer.slime,slime,pose,glaze,packedIceLight,walk,gait,partial,age,yaw,pitch,alpha);
            } else {
                // This is the very same model already posed by its renderer. No second setup.
                getParentModel().renderToBuffer(pose,glaze,packedIceLight,OverlayTexture.NO_OVERLAY,
                        .89f,.978f,1,alpha);
            }
        }

        private <S extends LivingEntity> void renderOuter(EntityModel<S> alternate, S actor, PoseStack pose,
                VertexConsumer glaze,int light,float walk,float gait,float partial,float age,float yaw,float pitch,float alpha) {
            alternate.attackTime=getParentModel().attackTime;
            alternate.riding=getParentModel().riding;
            alternate.young=getParentModel().young;
            alternate.prepareMobModel(actor,walk,gait,partial);
            alternate.setupAnim(actor,walk,gait,age,yaw,pitch);
            alternate.renderToBuffer(pose,glaze,light,OverlayTexture.NO_OVERLAY,.89f,.978f,1,alpha);
        }
    }

    private static float ease(float value) {
        float t = Mth.clamp(value,0,1);
        return t*t*(3-2*t);
    }

    /**
     * Move each animated surface a few hundredths of a block along its already
     * transformed normal. This follows individual limbs/heads and avoids fighting
     * the underlying skin's depth or stretching the whole mob away from its feet.
     */
    private static final class GlazeVertices implements VertexConsumer {
        private final VertexConsumer out;
        private final float thickness, seedU, seedV;
        private double x,y,z;
        private float u,v,nx,ny,nz;
        private int red=255,green=255,blue=255,alpha=255;
        private int overlayU,overlayV,lightU,lightV;

        GlazeVertices(VertexConsumer out,float thickness,float seedU,float seedV) {
            this.out=out;
            this.thickness=thickness;
            this.seedU=seedU;
            this.seedV=seedV;
        }

        @Override public VertexConsumer vertex(double x,double y,double z) {
            this.x=x; this.y=y; this.z=z; return this;
        }
        @Override public VertexConsumer color(int r,int g,int b,int a) {
            this.red=r; this.green=g; this.blue=b; this.alpha=a; return this;
        }
        @Override public VertexConsumer uv(float u,float v) {
            this.u=seedU+u*3.65f; this.v=seedV+v*3.65f; return this;
        }
        @Override public VertexConsumer overlayCoords(int u,int v) {
            this.overlayU=u; this.overlayV=v; return this;
        }
        @Override public VertexConsumer uv2(int u,int v) {
            this.lightU=u; this.lightV=v; return this;
        }
        @Override public VertexConsumer normal(float x,float y,float z) {
            this.nx=x; this.ny=y; this.nz=z; return this;
        }
        @Override public void endVertex() {
            float normalLength=Mth.sqrt(nx*nx+ny*ny+nz*nz);
            float step=normalLength>.0001f ? thickness/normalLength : 0;
            out.vertex(x+nx*step,y+ny*step,z+nz*step).color(red,green,blue,alpha).uv(u,v)
                    .overlayCoords(overlayU,overlayV).uv2(lightU,lightV).normal(nx,ny,nz).endVertex();
        }
        @Override public void defaultColor(int r,int g,int b,int a) { color(r,g,b,a); }
        @Override public void unsetDefaultColor() { color(255,255,255,255); }
    }
}
