package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceStatus;
import dev.xgeneration.iceman.IceTrailEntity;
import java.io.IOException;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceTrailRenderer extends EntityRenderer<IceTrailEntity> {
    private static final ResourceLocation TEXTURE = XGeneration.id("textures/fx/ice_trail_surface.png");
    private static final ResourceLocation WATER_TEXTURE = XGeneration.id("dynamic/iceman/opaque_frost_trail");
    private static final RenderType ICE = RenderType.entityTranslucent(TEXTURE, false);
    private static final RenderType RIME = RenderType.entityTranslucent(XGeneration.id("textures/fx/ice_trail_rime.png"), false);
    private static final RenderType WALL_FROST_MATERIAL = RenderType.entityTranslucentCull(TEXTURE);
    private static final RenderType FROST_CRYSTALS = RenderType.entityTranslucentCull(
            XGeneration.id("textures/fx/ice_crystal_facets.png"));
    private static final RenderType WATER_ICE = RenderType.entityCutoutNoCull(WATER_TEXTURE, false);
    private static final RenderType WATER_FEATHER = WaterFeatherMaterial.forTexture(WATER_TEXTURE);
    private static final double EDGE=.125, JOIN_HEIGHT=1.0/64, TILE=2;
    private static final double WATER_CORE=.54, WATER_RIM=.10;
    // Deliberately asymmetric pixel terraces. None of the corners is a rounded cap.
    private static final int[] WATER_PATCH={
        0b0011100,0b0111100,0b1111110,0b1111111,0b0111111,0b0111110,0b0011000
    };
    private static final double[] WATER_STEP_AT={0,.37,.65,1};
    private static final double[] WATER_STEP_LOW={.87,1,1}, WATER_STEP_HIGH={1,.84,1};
    private static final RenderType FLIGHT_ICE = RenderType.entityTranslucentCull(TEXTURE);
    private static final RenderType FLIGHT_POWDER = RenderType.entityTranslucent(
            XGeneration.id("textures/fx/ice_grains.png"), false);
    private static final double[] RIBBON_FRACTION = {0,.16,.39,.64,.86,1};
    private static final double[] RIBBON_WIDTH = {-1,-.86,-.62,-.31,0,.31,.62,.86,1};
    private static final float[] RIBBON_ALPHA = {.085f,.65f,.94f,1,1,1,.94f,.65f,.085f};
    private static final Vec3 FLOOR_U = new Vec3(1,0,0), FLOOR_V = new Vec3(0,0,1), FLOOR_NORMAL = new Vec3(0,1,0);

    public IceTrailRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(IceTrailEntity.TYPE.get(), IceTrailRenderer::new);
    }

    @SubscribeEvent
    public static void reload(net.minecraftforge.client.event.RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((net.minecraft.server.packs.resources.ResourceManagerReloadListener) IcePunchFloor::reloadCoverage);
    }

    @Override
    public boolean shouldRender(IceTrailEntity sheet, Frustum frustum, double x,double y,double z) {
        if (super.shouldRender(sheet,frustum,x,y,z)) return true;
        // Expand frustum checks for the snow forks and live slab, not gameplay collision.
        if (!sheet.flight() || !sheet.shouldRender(x,y,z)) return false;
        if (frustum.isVisible(sheet.getBoundingBoxForCulling().inflate(1.52,.64,1.52))) return true;
        return sheet.remainingTicks() >= 14 && sheet.flightOwnerId() >= 0
                && sheet.level().getEntity(sheet.flightOwnerId()) instanceof Player rider
                && IceStatus.clientGliding(rider)
                && frustum.isVisible(rider.getBoundingBox().inflate(1.16,.38,1.16));
    }

    @Override
    public ResourceLocation getTextureLocation(IceTrailEntity sheet) {
        return sheet.water() && !sheet.frost() ? WATER_TEXTURE : TEXTURE;
    }

    @Override
    public void render(IceTrailEntity sheet, float yaw, float partial, PoseStack poses,
                       MultiBufferSource buffers, int packedLight) {
        if (!sheet.active()) return;
        if (sheet.flight()) {
            ribbon(sheet,partial,poses.last(),buffers,packedLight);
            return;
        }
        if (sheet.wallFrost()) {
            Direction face=sheet.frostFace();
            Vec3 exposed=sheet.position().add(.035*face.getStepX(),0,.035*face.getStepZ());
            wallCoat(sheet,partial,poses.last(),buffers,surfaceLight(sheet,BlockPos.containing(exposed),packedLight));
            return;
        }
        AABB box = sheet.getBoundingBox();
        if (box.getXsize() <= 0 || box.getZsize() <= 0) return;

        boolean frost = sheet.frost(), water = sheet.water() && !frost, groundFrost = frost && !sheet.water();
        // A sheet's origin may sit in the supporting block or water. Light the
        // visible ice face from just outside, with vanilla sky/block light only.
        var above=BlockPos.containing(sheet.getX(),box.maxY+.035,sheet.getZ());
        int light=surfaceLight(sheet,above,packedLight);
        float reveal = Mth.clamp(.56f + (sheet.tickCount + partial)*.24f, 0, 1);
        float tail = Mth.clamp((sheet.remainingTicks() - partial)/(frost ? 14f : 10f), 0, 1);
        float melt = frost ? tail*tail : .48f + .52f*tail;
        // Spray frost is a thin translucent glaze, even on water. Only actual
        // walking surfaces use the fully filled opaque water material.
        int opacity = Math.round((groundFrost ? 218 : frost ? 174 : 189)*reveal*melt);
        var p=sheet.position();
        var m=poses.last();
        float y=(float)(box.maxY-p.y);
        if (water) {
            compactWater(sheet,box,partial,m,buffers,y,reveal*melt,light);
            return;
        }
        IcePunchFloor.TrailCover stomp=IcePunchFloor.trailCover(sheet,partial);
        long hidden=stomp==null ? 0L : stomp.hidden();
        if (hidden==-1L) return;
        int neighbors=connections(sheet,box);
        double[] x=cuts(box.minX,box.maxX,EDGE), z=cuts(box.minZ,box.maxZ,EDGE);
        double uBase=Math.floor(box.minX/TILE)*TILE, vBase=Math.floor(box.minZ/TILE)*TILE;
        var out=buffers.getBuffer(ICE);
        int red=groundFrost ? 219 : 230, green=groundFrost ? 249 : 244;
        int cells=stomp==null ? 3 : 8;
        for (int row=0;row<cells;row++) for (int col=0;col<cells;col++) {
            if (stomp!=null && (hidden & (1L<<(col+8*row)))!=0) continue;
            for (int i=0;i<4;i++) {
                int gx=col+(i==1 || i==2 ? 1 : 0), gz=row+(i<2 ? 1 : 0);
                double vx=stomp==null ? x[gx] : Mth.lerp(gx*.125,box.minX,box.maxX);
                double vz=stomp==null ? z[gz] : Mth.lerp(gz*.125,box.minZ,box.maxZ);
                int sideX=gx==0 ? 0 : gx==cells ? 3 : 1, sideZ=gz==0 ? 0 : gz==cells ? 3 : 1;
                float visible=stomp==null ? 1 : 1-stomp.cover[gx+9*gz];
                int alpha=Math.round(opacity*coverage(neighbors,sideX,sideZ)*visible);
                sheetVertex(out,m,p,vx,vz,y,(float)((vx-uBase)/TILE),
                        (float)((vz-vBase)/TILE),red,green,255,alpha,light);
            }
        }
        int rimAlpha=Math.round(opacity*(groundFrost ? .89f : .82f));
        rimeBorder(buffers,m,neighbors,p,new Vec3(0,y,0),FLOOR_U,FLOOR_V,FLOOR_NORMAL,rimAlpha,light,stomp);
        // Dry sprayed ground grows little crystals, just as an existing frosted wall does.
        // Walkable trails, water glaze and flight still keep their smooth silhouettes.
        if (groundFrost) frostCrystals(sheet,Direction.UP,1,0,y,partial,tail,m,buffers,light,stomp);
        super.render(sheet,yaw,partial,poses,buffers,packedLight);
    }

    /** Vertical Frost: one outward face with a feathered frozen rim, not a freestanding panel. */
    private static int surfaceLight(IceTrailEntity sheet,BlockPos at,int fallback) {
        return sheet.level().hasChunkAt(at) ? LevelRenderer.getLightColor(sheet.level(),at) : fallback;
    }

    private static void wallCoat(IceTrailEntity sheet, float partial, PoseStack.Pose pose,
                                 MultiBufferSource buffers, int light) {
        Direction face = sheet.frostFace();
        int rightX = face.getStepZ(), rightZ = -face.getStepX();
        Vec3 center = sheet.position();
        int neighbors = 0;
        var adjacent = sheet.level().getEntitiesOfClass(IceTrailEntity.class,
                sheet.getBoundingBox().inflate(JOIN_HEIGHT),
                other -> other != sheet && other.active() && other.wallFrost() && other.frostFace() == face);
        for (IceTrailEntity other : adjacent) {
            Vec3 gap = other.position().subtract(center);
            if (Math.abs(gap.x * face.getStepX() + gap.z * face.getStepZ()) > JOIN_HEIGHT) continue;
            int u = (int)Math.round(gap.x * rightX + gap.z * rightZ);
            int v = (int)Math.round(gap.y);
            if (Math.abs(u) <= 1 && Math.abs(v) <= 1 && (u != 0 || v != 0)) neighbors |= bit(u, v);
        }

        var out = buffers.getBuffer(WALL_FROST_MATERIAL);
        float reveal = Mth.clamp(.47f + (sheet.tickCount + partial)*.23f, 0, 1);
        float tail = Mth.clamp((sheet.remainingTicks() - partial)/14f, 0, 1);
        int alpha = Math.round(203*reveal*tail*tail);
        double[] edge = cuts(-.5, .5, .192);
        double worldU = center.x * rightX + center.z * rightZ;
        double uBase = Math.floor((worldU-.5)/TILE)*TILE;
        double vBase = Math.floor((center.y-.5)/TILE)*TILE;
        for (int row = 0; row < 3; row++) for (int col = 0; col < 3; col++) {
            for (int i = 0; i < 4; i++) {
                int u = col + (i == 1 || i == 2 ? 1 : 0);
                int v = row + (i >= 2 ? 1 : 0);
                float x = (float)edge[u], y = (float)edge[v];
                float coverage = coverage(neighbors,u,v);
                out.vertex(pose.pose(), x*rightX, y, x*rightZ)
                        .color(234,247,255,Math.round(alpha*coverage))
                        .uv((float)((worldU+x-uBase)/TILE),1f-(float)((center.y+y-vBase)/TILE))
                        .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                        .normal(pose.normal(),face.getStepX(),0,face.getStepZ()).endVertex();
            }
        }
        rimeBorder(buffers,pose,neighbors,center,Vec3.ZERO,new Vec3(rightX,0,rightZ),FLOOR_NORMAL,
                new Vec3(face.getStepX(),0,face.getStepZ()),Math.round(alpha*.78f),light,null);
        frostCrystals(sheet,face,rightX,rightZ,0,partial,tail,pose,buffers,light,null);
    }

    // A scattered face-wide layout, not a ring around the impact.
    private static final float[][] WALL_SEEDS = {
            {-.30f,-.25f}, {.24f,-.23f}, {-.06f,.25f}, {-.31f,.14f}, {.13f,.10f}, {.01f,-.08f}, {.30f,.30f}
    };
    private static final float[][] GROUND_SEEDS = {
            {-.19f,.16f}, {.23f,-.20f}, {.03f,.32f}, {-.12f,-.08f}, {.32f,.17f}
    };
    private static final float[] PENT_X = {1f,.309017f,-.809017f,-.809017f,.309017f};
    private static final float[] PENT_Y = {0f,.951057f,.587785f,-.587785f,-.951057f};

    private record ShardPoint(float u,float v,float d) {}

    /** Attached bevels and sharply pointed tips that grow along the actual outward normal. */
    private static void frostCrystals(IceTrailEntity sheet, Direction face, int rightX, int rightZ, float surfaceY,
                                      float partial, float tail, PoseStack.Pose pose, MultiBufferSource buffers, int light, IcePunchFloor.TrailCover stomp) {
        long seed = Math.round(sheet.getX()*2) * 73428767L
                ^ Math.round(sheet.getY()*2) * 912931L
                ^ Math.round(sheet.getZ()*2) * 16991283L ^ face.get3DDataValue() * 7949L;
        float age = sheet.tickCount + partial;
        boolean floor = face == Direction.UP;
        float[][] roots = floor ? GROUND_SEEDS : WALL_SEEDS;
        int count = floor ? 3 + Math.min(2,(int)(3*shardNoise(seed,91))) : roots.length;
        int tallCount = floor ? 2 : 3;
        var out = buffers.getBuffer(FROST_CRYSTALS);
        for (int i = 0; i < count; i++) {
            int key = i * 13;
            boolean tall = i < tallCount;
            float delay = tall ? i*.65f : .85f + (i-tallCount)*.65f;
            float time = Mth.clamp((age-delay)/(6.2f+2.2f*shardNoise(seed,key)),0,1);
            if (time <= .02f) continue;
            float grow = time*(2-time);
            float l = shardNoise(seed,key+1);
            float peak = floor ? (tall ? .17f+.12f*l : .07f+.083f*l)
                    : (tall ? .30f+.17f*l : .11f+.13f*l);
            float length = peak * grow * (.28f+.72f*tail);
            float radius = (tall ? .083f+.03f*shardNoise(seed,key+2) : .047f+.029f*shardNoise(seed,key+2))
                    * (.42f+.58f*grow) * (floor ? .84f : 1);
            float u = roots[i][0]+(shardNoise(seed,key+3)-.5f)*.115f;
            float v = roots[i][1]+(shardNoise(seed,key+4)-.5f)*.115f;
            float leanU = (shardNoise(seed,key+5)-.5f)*length*(floor ? .47f : .64f);
            float leanV = (shardNoise(seed,key+6)-.36f)*length*(floor ? .39f : .54f);
            float roll = shardNoise(seed,key+7)*Mth.TWO_PI;
            float cos = Mth.cos(roll), sin = Mth.sin(roll);
            float aspect = .73f+.34f*shardNoise(seed,key+8);
            float shoulder = length*(.31f+.24f*shardNoise(seed,key+9));
            int coreAlpha = floor ? (tall ? 238 : 227) : (tall ? 221 : 207);
            float visible=stomp==null ? 1 : stomp.remaining(.5+u,.5-v);
            int alpha = Math.round(coreAlpha * tail * (.49f+.51f*grow)*visible);
            if (alpha==0) continue;

            ShardPoint[] base = new ShardPoint[5], ridge = new ShardPoint[5];
            for (int j = 0; j < 5; j++) {
                float a = PENT_X[j]*cos-PENT_Y[j]*sin, b = PENT_X[j]*sin+PENT_Y[j]*cos;
                float facetWidth = radius*(.86f+.23f*shardNoise(seed,key+9+j));
                base[j] = new ShardPoint(u+a*facetWidth, v+b*facetWidth*aspect, .0015f);
                ridge[j] = new ShardPoint(u+leanU*.40f+a*facetWidth*.80f,
                        v+leanV*.40f+b*facetWidth*aspect*.80f, shoulder);
            }
            ShardPoint apex = new ShardPoint(u+leanU,v+leanV,length);
            for (int j = 0; j < 5; j++) {
                int k = (j+1)%5;
                shardFace(out,pose,face,rightX,rightZ,surfaceY,base[j],base[k],ridge[k],ridge[j],false,alpha,light);
                shardFace(out,pose,face,rightX,rightZ,surfaceY,ridge[j],ridge[k],apex,apex,true,alpha,light);
            }
        }
    }

    private static float shardNoise(long seed, int index) {
        long x = seed + index * 0x9E3779B97F4A7C15L;
        x = (x ^ x >>> 30) * 0xBF58476D1CE4E5B9L;
        x = (x ^ x >>> 27) * 0x94D049BB133111EBL;
        return ((x ^ x >>> 31) & 1023)/1023f;
    }

    private static void shardFace(com.mojang.blaze3d.vertex.VertexConsumer out, PoseStack.Pose pose,
                                  Direction face, int rightX, int rightZ, float surfaceY, ShardPoint a, ShardPoint b,
                                  ShardPoint c, ShardPoint d, boolean tip, int alpha, int light) {
        float u1=b.u-a.u, v1=b.v-a.v, d1=b.d-a.d;
        float u2=c.u-a.u, v2=c.v-a.v, d2=c.d-a.d;
        float nu=v1*d2-d1*v2, nv=d1*u2-u1*d2, nd=u1*v2-v1*u2;
        float n=Mth.sqrt(nu*nu+nv*nv+nd*nd);
        if (n < .000001f) return;
        nu/=n; nv/=n; nd/=n;
        boolean floor = face == Direction.UP;
        float nx=rightX*nu+face.getStepX()*nd, ny=floor ? nd : nv;
        float nz=floor ? -nv : rightZ*nu+face.getStepZ()*nd;
        float glint=Mth.clamp(.53f+.49f*ny+.24f*nu+(floor ? .20f*nv : .20f*nd),0,1);
        int red=Math.round(floor ? 183+66*glint : 139+99*glint);
        int green=Math.round(floor ? 232+23*glint : 200+46*glint);
        int blue=floor ? 255 : Math.round(244+11*glint);
        if (floor) {
            // Soften diffuse face shadows the way light scatters through thin blue ice.
            ny += .36f;
            float lit = Mth.sqrt(nx*nx+ny*ny+nz*nz);
            nx /= lit;
            ny /= lit;
            nz /= lit;
        }
        float low=tip ? .52f : 1, high=tip ? 0 : .52f;
        shardVertex(out,pose,face,rightX,rightZ,surfaceY,a,.03f,low,nx,ny,nz,red,green,blue,alpha,light);
        shardVertex(out,pose,face,rightX,rightZ,surfaceY,b,.97f,low,nx,ny,nz,red,green,blue,alpha,light);
        shardVertex(out,pose,face,rightX,rightZ,surfaceY,c,tip ? .50f : .97f,high,nx,ny,nz,
                tip ? Math.min(255,red+22) : red,tip ? Math.min(255,green+11) : green,blue,alpha,light);
        shardVertex(out,pose,face,rightX,rightZ,surfaceY,d,tip ? .50f : .03f,high,nx,ny,nz,
                tip ? Math.min(255,red+22) : red,tip ? Math.min(255,green+11) : green,blue,alpha,light);
    }

    private static void shardVertex(com.mojang.blaze3d.vertex.VertexConsumer out, PoseStack.Pose pose,
                                    Direction face, int rightX, int rightZ, float surfaceY, ShardPoint point, float u, float v,
                                    float nx, float ny, float nz, int r, int g, int b, int alpha, int light) {
        boolean floor = face == Direction.UP;
        // +X / -Z / +Y is a right-handed frame: the floor mesh has the same
        // outward face winding as the wall mesh, rather than flipping inside out.
        float x = point.u*rightX+point.d*face.getStepX();
        float y = floor ? surfaceY+point.d : point.v;
        float z = floor ? -point.v : point.u*rightZ+point.d*face.getStepZ();
        out.vertex(pose.pose(),x,y,z)
                .color(r,g,b,alpha).uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light).normal(pose.normal(),nx,ny,nz).endVertex();
    }

    /** A broken white glint painted just inside an exposed edge, never at an internal join. */
    private static void rimeBorder(MultiBufferSource buffers, PoseStack.Pose pose, int neighbors,
                                   Vec3 worldCenter, Vec3 localCenter, Vec3 uAxis, Vec3 vAxis,
                                   Vec3 normal, int opacity, int light, IcePunchFloor.TrailCover stomp) {
        boolean south = (neighbors & bit(0,1)) == 0, north = (neighbors & bit(0,-1)) == 0;
        boolean east = (neighbors & bit(1,0)) == 0, west = (neighbors & bit(-1,0)) == 0;
        if (!(north || south || east || west) || opacity <= 0) return;
        var out = buffers.getBuffer(RIME);
        double uPhase = worldCenter.dot(uAxis), vPhase = worldCenter.dot(vAxis);
        if (north) rimeEdge(out,pose,localCenter,uAxis,vAxis,normal,true,-1,-.5,.5,uPhase,opacity,light,stomp);
        if (south) rimeEdge(out,pose,localCenter,uAxis,vAxis,normal,true,1,-.5,.5,uPhase,opacity,light,stomp);
        // Longitudinal edges trim where the crosswise strip already occupies that corner.
        double start = north ? -.418 : -.5, finish = south ? .418 : .5;
        if (west) rimeEdge(out,pose,localCenter,uAxis,vAxis,normal,false,-1,start,finish,vPhase,opacity,light,stomp);
        if (east) rimeEdge(out,pose,localCenter,uAxis,vAxis,normal,false,1,start,finish,vPhase,opacity,light,stomp);
    }

    private static void rimeEdge(com.mojang.blaze3d.vertex.VertexConsumer out, PoseStack.Pose pose, Vec3 center,
                                 Vec3 uAxis, Vec3 vAxis, Vec3 normal, boolean alongU, int sign,
                                 double start, double finish, double phase, int alpha, int light, IcePunchFloor.TrailCover stomp) {
        double base = Math.floor((phase+start)/TILE)*TILE;
        int sections=stomp==null ? 1 : 8;
        for (int seg=0; seg<sections; seg++) for (int i = 0; i < 4; i++) {
            double along = Mth.lerp((seg+(i==1 || i==2 ? 1 : 0))/(double)sections,start,finish);
            boolean inner = i >= 2;
            double across = sign*(inner ? .418 : .499);
            double u = alongU ? along : across, v = alongU ? across : along;
            Vec3 point = center.add(uAxis.scale(u)).add(vAxis.scale(v)).add(normal.scale(.0019));
            int visibleAlpha=stomp==null ? alpha : Math.round(alpha*stomp.remaining(.5+u,.5+v));
            out.vertex(pose.pose(),(float)point.x,(float)point.y,(float)point.z)
                    .color(249,254,255,visibleAlpha).uv((float)((phase+along-base)/TILE),inner ? 1f : 0f)
                    .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                    .normal(pose.normal(),(float)normal.x,(float)normal.y,(float)normal.z).endVertex();
        }
    }

    /** Draw a narrow route; the extra footing cells never submit a sheet-sized opaque quad. */
    private static void compactWater(IceTrailEntity sheet,AABB box,float partial,PoseStack.Pose pose,
                                     MultiBufferSource buffers,float y,float fade,int light) {
        Vec3 origin=sheet.position();
        boolean support=sheet.visualWaterSupportOnly();
        // Tile metadata hides extra supports, but make a small pad for feet actually
        // standing there (e.g. walking onto the shoulder of someone else's trail).
        Vec3 rider=null;
        for (Player actor:sheet.level().players()) {
            if (actor.isSpectator() || !actor.onGround() || Math.abs(actor.getY()-box.maxY)>.13 ||
                    actor.getX()<box.minX || actor.getX()>=box.maxX ||
                    actor.getZ()<box.minZ || actor.getZ()>=box.maxZ) continue;
            rider=actor.getPosition(partial);
            break;
        }
        if (support && rider==null) return;
        Vec3[] arms=support ? new Vec3[2] : waterArms(sheet,box);
        boolean linked=arms[0]!=null || arms[1]!=null;
        double core=linked ? WATER_CORE : .39;
        Vec3 center=!linked && rider!=null
                ? new Vec3(Mth.clamp(rider.x,box.minX+.08,box.maxX-.08),origin.y,
                           Mth.clamp(rider.z,box.minZ+.08,box.maxZ-.08))
                : origin;
        var textures=Minecraft.getInstance().getTextureManager();
        if (!(textures.getTexture(WATER_TEXTURE,null) instanceof OpaqueIceTexture))
            textures.register(WATER_TEXTURE,new OpaqueIceTexture());

        Vec3 along=arms[1]!=null ? arms[1].normalize() :
                arms[0]!=null ? arms[0].normalize().scale(-1) : new Vec3(0,0,1);
        Vec3 across=new Vec3(along.z,0,-along.x);
        var solid=buffers.getBuffer(WATER_ICE);
        waterPatch(solid,pose,origin,center,across,along,y,core,arms,light,255,false);
        waterSteps(solid,pose,origin,center,y,core,arms,light,255,false);

        // The transparent pixels never write depth, so native water can still
        // show at the edge in the translucent world pass.
        var feather=buffers.getBuffer(WATER_FEATHER);
        int alpha=Math.round(152*fade);
        waterPatch(feather,pose,origin,center,across,along,y,core,arms,light,alpha,true);
        waterSteps(feather,pose,origin,center,y,core,arms,light,alpha,true);
    }

    private static boolean patchCell(int x,int z) {
        return x>=0 && x<7 && z>=0 && z<7 && (WATER_PATCH[z]&(1<<x))!=0;
    }

    private static void waterPatch(VertexConsumer out,PoseStack.Pose pose,Vec3 origin,Vec3 center,Vec3 across,
                                  Vec3 along,float y,double core,Vec3[] arms,int light,int alpha,boolean fringe) {
        double pixel=core*2/7;
        for (int z=0;z<7;z++) for (int x=0;x<7;x++) {
            if (!patchCell(x,z)) continue;
            Vec3 a=center.add(across.scale(-core+x*pixel)).add(along.scale(-core+z*pixel));
            Vec3 b=a.add(across.scale(pixel)), d=a.add(along.scale(pixel)), c=b.add(along.scale(pixel));
            if (!fringe) {
                waterQuad(out,pose,origin,y,a,b,c,d,255,255,255,255,light);
                continue;
            }
            if (!patchCell(x,z-1)) waterPatchEdge(out,pose,origin,y,a,b,along.scale(-1),arms,alpha,light);
            if (!patchCell(x+1,z)) waterPatchEdge(out,pose,origin,y,b,c,across,arms,alpha,light);
            if (!patchCell(x,z+1)) waterPatchEdge(out,pose,origin,y,c,d,along,arms,alpha,light);
            if (!patchCell(x-1,z)) waterPatchEdge(out,pose,origin,y,d,a,across.scale(-1),arms,alpha,light);
        }
    }

    private static void waterPatchEdge(VertexConsumer out,PoseStack.Pose pose,Vec3 origin,float y,
                                       Vec3 a,Vec3 b,Vec3 normal,Vec3[] arms,int alpha,int light) {
        for (Vec3 arm:arms) if (arm!=null && normal.dot(arm)>.26) return;
        Vec3 outside=normal.scale(WATER_RIM);
        waterQuad(out,pose,origin,y,a,b,b.add(outside),a.add(outside),alpha,alpha,0,0,light);
    }

    private static void waterSteps(VertexConsumer out,PoseStack.Pose pose,Vec3 origin,Vec3 center,float y,
                                  double core,Vec3[] arms,int light,int alpha,boolean fringe) {
        boolean mirror=((Mth.floor(origin.x)^Mth.floor(origin.z))&1)!=0;
        for (Vec3 arm:arms) {
            if (arm==null) continue;
            Vec3 side=new Vec3(-arm.z,0,arm.x).normalize();
            for (int step=0;step<WATER_STEP_LOW.length;step++) {
                Vec3 start=center.add(arm.scale(WATER_STEP_AT[step]));
                Vec3 end=center.add(arm.scale(WATER_STEP_AT[step+1]));
                double low=core*(mirror ? WATER_STEP_HIGH[step] : WATER_STEP_LOW[step]);
                double high=core*(mirror ? WATER_STEP_LOW[step] : WATER_STEP_HIGH[step]);
                Vec3 left=side.scale(-low), right=side.scale(high);
                if (!fringe) {
                    waterQuad(out,pose,origin,y,start.add(left),end.add(left),end.add(right),start.add(right),
                            255,255,255,255,light);
                } else {
                    Vec3 outerLeft=side.scale(-low-WATER_RIM), outerRight=side.scale(high+WATER_RIM);
                    waterQuad(out,pose,origin,y,start.add(left),end.add(left),end.add(outerLeft),
                            start.add(outerLeft),alpha,alpha,0,0,light);
                    waterQuad(out,pose,origin,y,start.add(right),end.add(right),end.add(outerRight),
                            start.add(outerRight),alpha,alpha,0,0,light);
                }
            }
        }
    }

    private static Vec3[] waterArms(IceTrailEntity sheet,AABB box) {
        Vec3 center=sheet.position();
        var next=sheet.level().getEntitiesOfClass(IceTrailEntity.class,box.inflate(.62,JOIN_HEIGHT,.62),
                other->other!=sheet && other.active() && other.water() && !other.frost() &&
                    !other.visualWaterSupportOnly() && Math.abs(other.getBoundingBox().maxY-box.maxY)<JOIN_HEIGHT);
        Vec3 guide=sheet.visualWaterDirection();
        if (guide.lengthSqr()<.5 && !next.isEmpty()) {
            IceTrailEntity nearest=next.get(0);
            for (IceTrailEntity other:next) {
                double distance=other.position().distanceToSqr(center), best=nearest.position().distanceToSqr(center);
                if (distance<best || distance==best && other.getId()<nearest.getId()) nearest=other;
            }
            Vec3 delta=nearest.position().subtract(center);
            guide=new Vec3(delta.x,0,delta.z).normalize();
        }
        Vec3[] arms=new Vec3[2];
        double[] score={.48,.48};
        for (IceTrailEntity other:next) {
            Vec3 delta=new Vec3(other.getX()-center.x,0,other.getZ()-center.z);
            double length=delta.horizontalDistance();
            if (length<.90 || length>1.43) continue;
            double dot=delta.dot(guide)/length;
            int side=dot>=0 ? 1 : 0;
            double merit=Math.abs(dot)-.20*(length-1);
            if (merit>score[side]) { score[side]=merit; arms[side]=delta.scale(.5); }
        }
        return arms;
    }

    private static void waterQuad(VertexConsumer out,PoseStack.Pose pose,Vec3 center,float y,Vec3 a,Vec3 b,Vec3 c,Vec3 d,
                                  int aa,int ab,int ac,int ad,int light) {
        double u=Math.floor(center.x/TILE)*TILE, v=Math.floor(center.z/TILE)*TILE;
        sheetVertex(out,pose,center,a.x,a.z,y,(float)((a.x-u)/TILE),(float)((a.z-v)/TILE),230,244,255,aa,light);
        sheetVertex(out,pose,center,b.x,b.z,y,(float)((b.x-u)/TILE),(float)((b.z-v)/TILE),230,244,255,ab,light);
        sheetVertex(out,pose,center,c.x,c.z,y,(float)((c.x-u)/TILE),(float)((c.z-v)/TILE),230,244,255,ac,light);
        sheetVertex(out,pose,center,d.x,d.z,y,(float)((d.x-u)/TILE),(float)((d.z-v)/TILE),230,244,255,ad,light);
    }

    private static void sheetVertex(VertexConsumer out,PoseStack.Pose pose,Vec3 center,double x,double z,float y,
                                    float u,float v,int r,int g,int b,int alpha,int light) {
        out.vertex(pose.pose(),(float)(x-center.x),y,(float)(z-center.z)).color(r,g,b,alpha).uv(u,v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(pose.normal(),0,1,0).endVertex();
    }

    private static final class WaterFeatherMaterial extends RenderType {
        private WaterFeatherMaterial() {
            super("xgeneration_water_feather_base",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,
                    256,false,false,()->{},()->{});
        }

        static RenderType forTexture(ResourceLocation texture) {
            return create("xgeneration_water_feather",DefaultVertexFormat.NEW_ENTITY,VertexFormat.Mode.QUADS,
                    256,true,true,CompositeState.builder()
                            .setShaderState(RENDERTYPE_ENTITY_TRANSLUCENT_SHADER)
                            .setTextureState(new TextureStateShard(texture,false,false))
                            .setTransparencyState(TRANSLUCENT_TRANSPARENCY).setCullState(NO_CULL)
                            .setLightmapState(LIGHTMAP).setOverlayState(OVERLAY)
                            .setWriteMaskState(COLOR_WRITE).createCompositeState(false));
        }
    }

    private static final class OpaqueIceTexture extends SimpleTexture {
        OpaqueIceTexture() { super(TEXTURE); }

        @Override
        protected TextureImage getTextureImage(ResourceManager manager) {
            // Force the walking layer over water to remain solid even if a resource pack
            // makes the shared translucent ice artwork unusually transparent.
            TextureImage src = super.getTextureImage(manager);
            try {
                src.getImage().applyToAllPixels(pixel -> (pixel >>> 24) == 0
                    ? 0xffe3c89e : pixel | 0xff000000);
            } catch (IOException ignored) {
                // Let SimpleTexture report the original resource error and use its fallback.
            }
            return src;
        }
    }

    private static void ribbon(IceTrailEntity sheet, float partial, PoseStack.Pose pose,
                               MultiBufferSource buffers, int light) {
        Vec3 d = sheet.flightDelta(), world = sheet.position();
        double length = d.length();
        if (length < .001 || !Double.isFinite(length)) return;
        Vec3 forward = d.horizontalDistanceSqr() > .000001
                ? new Vec3(d.x,0,d.z).normalize() : new Vec3(0,0,1);
        Vec3 side = new Vec3(-forward.z,0,forward.x), normal = side.cross(d).normalize();
        float age = sheet.tickCount+partial;
        float reveal = Mth.clamp(.57f+age*.22f,0,1);
        float melt = Mth.clamp((sheet.remainingTicks()-partial)/8f,0,1);
        float fade = reveal*melt;
        if (fade <= .008f) return;

        boolean open = flightWakeClear(sheet,world,d);
        // Large sculpted wake in free air; the old narrow profile still fits through gaps.
        double speed = Mth.clamp((length-.12)/1.38,0,1);
        double width = open ? (.84+.08*speed)*(.77+.23*melt) : .357;
        double[] widths = new double[RIBBON_FRACTION.length];
        Vec3[][] crest = new Vec3[RIBBON_FRACTION.length][RIBBON_WIDTH.length];
        Vec3[][] belly = new Vec3[RIBBON_FRACTION.length][RIBBON_WIDTH.length];
        for (int row=0;row<RIBBON_FRACTION.length;row++) {
            double t = RIBBON_FRACTION[row];
            widths[row] = width * (1 + (open ? .068 : .025)*Math.sin(Math.PI*t));
            for (int col=0;col<RIBBON_WIDTH.length;col++) {
                double lane = RIBBON_WIDTH[col], a = Math.abs(lane);
                Vec3 upper = wakePoint(d,side,t,lane,widths[row],open);
                double thickness = open ? (.047+.107*(1-a))*(.55+.45*melt) : .035;
                crest[row][col] = upper;
                belly[row][col] = upper.subtract(normal.scale(thickness));
            }
        }
        double uBase = Math.floor((world.x-.32*world.y)/TILE)*TILE;
        double vBase = Math.floor((world.z+.37*world.y)/TILE)*TILE;
        var ice = buffers.getBuffer(FLIGHT_ICE);
        for (int face=0;face<2;face++) {
            boolean top = face == 0;
            Vec3[][] mesh = top ? crest : belly;
            Vec3 n = top ? normal : normal.scale(-1);
            for (int row=0;row<RIBBON_FRACTION.length-1;row++) {
                for (int col=0;col<RIBBON_WIDTH.length-1;col++) for (int corner=0;corner<4;corner++) {
                    int c = top ? corner : 3-corner;
                    int rail = col + (c == 1 || c == 2 ? 1 : 0);
                    int t = row + (c >= 2 ? 1 : 0);
                    double lane = Math.abs(RIBBON_WIDTH[rail]);
                    float edge = RIBBON_ALPHA[rail], join = t == 0 || t == RIBBON_FRACTION.length-1 ? .94f : 1;
                    int red = (int)(top ? 220+21*lane : 164+52*lane);
                    int green = (int)(top ? 246+7*lane : 207+37*lane);
                    int alpha = Math.round((top ? 229 : 204)*fade*edge*join);
                    wakeIceVertex(ice,pose,mesh[t][rail],n,world,uBase,vBase,red,green,255,alpha,light);
                }
            }
        }

        if (open) for (int edge=0;edge<2;edge++) {
            int rail = edge == 0 ? 0 : RIBBON_WIDTH.length-1;
            Vec3 n = side.scale(edge == 0 ? -1 : 1);
            for (int row=0;row<RIBBON_FRACTION.length-1;row++) for (int corner=0;corner<4;corner++) {
                int c = edge == 0 ? corner : 3-corner;
                int at = row + (c == 1 || c == 2 ? 1 : 0);
                Vec3 p = (c < 2 ? crest : belly)[at][rail];
                wakeIceVertex(ice,pose,p,n,world,uBase,vBase,201,235,255,Math.round(74*fade),light);
            }
        }

        // Frost flowing backward in thin tracked strips, leaving the center of view clear.
        if (open) {
            var rims = buffers.getBuffer(RIME);
            double drift = age*.073 + (world.dot(forward)*.38 % 1);
            for (int sign=-1;sign<=1;sign+=2) {
                for (int row=0;row<RIBBON_FRACTION.length-1;row++) for (int corner=0;corner<4;corner++) {
                    int at = row + (corner >= 2 ? 1 : 0);
                    double t = RIBBON_FRACTION[at];
                    boolean outside = corner == 1 || corner == 2;
                    double lane = sign*(outside ? .977 : .61);
                    Vec3 p = wakePoint(d,side,t,lane,widths[at],true).add(normal.scale(.0035));
                    int alpha = Math.round((outside ? 132 : 193)*fade*
                            (t < .01 || t > .99 ? .77f : 1));
                    wakeVertex(rims,pose,p,normal,(float)(drift+t*length*.55),outside ? 0 : 1,
                            239,250,255,alpha,light);
                }
            }
        }

        if (open) {
            long seed = Double.doubleToLongBits(world.x) ^ Long.rotateLeft(Double.doubleToLongBits(world.z),29)
                    ^ Long.rotateLeft(Double.doubleToLongBits(world.y),13);
            surfWake(d,side,world,width,age,fade,pose,buffers,light);
            wakeFins(d,forward,side,width,speed,seed,pose,buffers,fade,melt,light);
            wakePowder(d,forward,side,width,age,seed,pose,buffers,fade,light);
        }
        leadingSlab(sheet,partial,d,forward,side,open,pose,buffers,light);
    }

    private static final double[] SURF_LENGTH = {-1.01,-.78,-.41,-.13,.18,.49,.67};
    private static final double[] SURF_WIDTH = {.70,.84,.79,.73,.66,.50,.23};
    private static final double[] SURF_DROP = {.144,.091,.027,.018,.018,.034,.095};
    private static final double[] SURF_UNDER = {.084,.169,.259,.285,.273,.193,.071};
    private static final double[] SURF_LANES = {-1,-.82,-.40,0,.40,.82,1};
    private static final double[] WAKE_T = {0,.21,.46,.73,1};

    /** Exactly one tracked segment draws the live sculpted ice under this rider's feet. */
    private static void leadingSlab(IceTrailEntity sheet, float partial, Vec3 d, Vec3 forward, Vec3 side,
                                    boolean open, PoseStack.Pose pose, MultiBufferSource buffers, int light) {
        int source = sheet.flightOwnerId(), fresh = sheet.remainingTicks();
        if (source < 0 || fresh < 14 || !(sheet.level().getEntity(source) instanceof Player rider)
                || !IceStatus.clientGliding(rider)) return;
        Vec3 feet = rider.getPosition(partial), world = sheet.position(), end = world.add(d);
        // Bound extrapolation after teleport/respawn or if the tracking update is late.
        if (feet.distanceToSqr(end.add(0,.18,0)) > 8.2) return;
        AABB local = new AABB(feet,feet).inflate(3.35,3.4,3.35);
        if (!sheet.level().getEntitiesOfClass(IceTrailEntity.class,local,other -> {
            if (other == sheet || !other.active() || !other.flight() || other.flightOwnerId() != source) return false;
            int left = other.remainingTicks();
            return left > fresh || left == fresh && other.getId() > sheet.getId();
        }).isEmpty()) return;

        Vec3 origin = feet.subtract(world);
        AABB shapeCheck = new AABB(feet.x-.89,feet.y-.49,feet.z-.89,feet.x+.89,feet.y+.02,feet.z+.89);
        boolean roomy = open && !sheet.level().getBlockCollisions(rider,shapeCheck).iterator().hasNext();
        double size = roomy ? 1 : .68;
        double depthScale = roomy ? 1 : .61;
        double rise = Mth.clamp(d.y/Math.max(.46,d.horizontalDistance()),-.19,.21);
        int rows = SURF_LENGTH.length, columns = SURF_LANES.length;
        Vec3[][] upper = new Vec3[rows][columns], lower = new Vec3[rows][columns];
        for (int row=0;row<rows;row++) {
            double t = SURF_LENGTH[row], span = SURF_WIDTH[row]*size;
            double asym = (row%3-1)*.023*size;
            for (int col=0;col<columns;col++) {
                double lane = SURF_LANES[col], outer = Math.abs(lane);
                // The stance deck stays level directly below both shoes, then slopes into the old wake.
                double y = -SURF_DROP[row] + (row <= 1 || row >= rows-2 ? .76*t*rise : 0)
                        - .028*outer*outer;
                y = Math.min(y,-.013);
                Vec3 center = origin.add(forward.scale(t*size));
                upper[row][col] = center.add(side.scale(span*lane+asym)).add(0,y,0);
                // The lower ice is bevelled, not an opaque rectangular board.
                lower[row][col] = center.add(forward.scale(-.031*size))
                        .add(side.scale(span*.84*lane+asym))
                        .add(0,y-SURF_UNDER[row]*(.86-.19*outer)*depthScale,0);
            }
        }

        double uBase = Math.floor((world.x-.32*world.y)/TILE)*TILE;
        double vBase = Math.floor((world.z+.37*world.y)/TILE)*TILE;
        var ice = buffers.getBuffer(FLIGHT_ICE);
        for (int layer=0;layer<2;layer++) {
            boolean top = layer == 0;
            Vec3[][] model = top ? upper : lower;
            for (int row=0;row<rows-1;row++) for (int col=0;col<columns-1;col++) {
                Vec3 a=model[row][col], b=model[row][col+1], c=model[row+1][col+1], e=model[row+1][col];
                surfFacet(ice,pose,a,b,c,e,top ? FLOOR_NORMAL : FLOOR_NORMAL.scale(-1),
                        world,uBase,vBase,top ? 234 : 200,top,light);
            }
        }
        for (int band=0;band<2;band++) {
            int col = band == 0 ? 0 : columns-1;
            Vec3 outward = side.scale(band == 0 ? -1 : 1);
            for (int row=0;row<rows-1;row++) {
                surfFacet(ice,pose,upper[row][col],upper[row+1][col],lower[row+1][col],lower[row][col],
                        outward,world,uBase,vBase,219,false,light);
            }
            int row = band == 0 ? 0 : rows-1;
            outward = forward.scale(band == 0 ? -1 : 1);
            for (int i=0;i<columns-1;i++) {
                surfFacet(ice,pose,upper[row][i],upper[row][i+1],lower[row][i+1],lower[row][i],
                        outward,world,uBase,vBase,band == 0 ? 181 : 229,false,light);
            }
        }

        // Pale frosted lips and a little fine fracture grit define the front and both rails.
        var rime = buffers.getBuffer(RIME);
        for (int band=0;band<2;band++) {
            int outside = band == 0 ? 0 : columns-1, inside = band == 0 ? 1 : columns-2;
            for (int row=0;row<rows-1;row++) for (int k=0;k<4;k++) {
                int at = row + (k >= 2 ? 1 : 0);
                boolean rim = k == 1 || k == 2;
                Vec3 point = upper[at][rim ? outside : inside].add(0,.0035,0);
                wakeVertex(rime,pose,point,FLOOR_NORMAL,(float)(.9+SURF_LENGTH[at]*.72),rim ? 0 : 1,
                        245,253,255,rim ? 229 : 198,light);
            }
        }
    }

    private static void surfFacet(VertexConsumer out, PoseStack.Pose pose, Vec3 a,Vec3 b,Vec3 c,Vec3 d,Vec3 face,
                                  Vec3 world, double uBase,double vBase,int alpha,boolean top,int light) {
        Vec3 n=b.subtract(a).cross(c.subtract(a)).normalize();
        if (n.dot(face) < 0) {
            Vec3 swap=b; b=d; d=swap;
            n=n.scale(-1);
        }
        double blue = Mth.clamp(.59+.31*n.y+.10*n.x,0,1);
        int r=(int)(top ? 227+25*blue : 167+62*blue), g=(int)(top ? 246+9*blue : 209+43*blue);
        n=n.add(0,.24,0).normalize();
        wakeIceVertex(out,pose,a,n,world,uBase,vBase,r,g,255,alpha,light);
        wakeIceVertex(out,pose,b,n,world,uBase,vBase,r,g,255,alpha,light);
        wakeIceVertex(out,pose,c,n,world,uBase,vBase,r,g,255,alpha,light);
        wakeIceVertex(out,pose,d,n,world,uBase,vBase,r,g,255,alpha,light);
    }

    /** Two rising, split snow banks trail the slab rather than widening the sheet again. */
    private static void surfWake(Vec3 d, Vec3 side, Vec3 world, double width, float age,float fade,
                                 PoseStack.Pose pose, MultiBufferSource buffers, int light) {
        double split = Mth.clamp((age-1.2)/7.5,0,1);
        // New sections remain low at contact. Their forks crest and gently thin behind the rider.
        double swell = .10+.34*split;
        double phaseA = world.x*.64+world.z*.71+world.y*.30;
        double phaseUV = phaseA*.36-Math.floor(phaseA*.36);
        double uBase = Math.floor((world.x-.32*world.y)/TILE)*TILE;
        double vBase = Math.floor((world.z+.37*world.y)/TILE)*TILE;
        var ice = buffers.getBuffer(ICE);
        for (int sign=-1;sign<=1;sign+=2) for (int bank=0;bank<2;bank++) {
            for (int row=0;row<WAKE_T.length-1;row++) for (int rail=0;rail<2;rail++) {
                for (int k=0;k<4;k++) {
                    double t=WAKE_T[row+(k>=2 ? 1:0)];
                    int across=rail+(k==1 || k==2 ? 1:0);
                    double phase = phaseA+t*(d.x*.64+d.z*.71+d.y*.3)+sign*.89+bank*.71;
                    double sweep = .55+.45*Math.sin(phase*2.9);
                    double peel = .08+split*.23 + sweep*.08;
                    double offset = bank==0 ? .65+across*.255+peel*(across/2.0)
                            : .99+across*.133+peel*(1.02+across*.34);
                    double h = across==1 ? swell*(bank == 0 ? .74+.26*sweep : .46+.32*sweep) : -.051;
                    Vec3 point = d.scale(t).add(side.scale(sign*width*offset)).add(0,h,0);
                    Vec3 normal = new Vec3(side.x*sign*.36,.92,side.z*sign*.36).normalize();
                    int a = Math.round((across==1 ? (bank==0 ? 182 : 142) : across==0 ? 71 : 28)*fade);
                    wakeIceVertex(ice,pose,point,normal,world,uBase,vBase,across==1?242:208,246,255,a,light);
                }
            }
        }
        var snow=buffers.getBuffer(RIME);
        for (int sign=-1;sign<=1;sign+=2) for (int row=0;row<WAKE_T.length-1;row++) {
            for (int k=0;k<4;k++) {
                double t=WAKE_T[row+(k>=2 ? 1:0)];
                boolean outer=k==1 || k==2;
                double phase=phaseA+t*(d.x*.64+d.z*.71+d.y*.3)+sign*.89;
                double sweep=.55+.45*Math.sin(phase*2.9), peel=.08+split*.23+sweep*.08;
                double across=outer ? 1.065 : .895;
                double h=swell*(.74+.26*sweep)*(outer ? .75 : 1)+.009;
                Vec3 p = d.scale(t).add(side.scale(sign*width*(across+peel*.5))).add(0,h,0);
                wakeVertex(snow,pose,p,FLOOR_NORMAL,
                        (float)(phaseUV+t*d.length()*.40+age*.051),outer ? 0 : 1,
                        246,253,255,Math.round((outer ? 147 : 214)*fade),light);
            }
        }
    }

    private static boolean flightWakeClear(IceTrailEntity sheet, Vec3 start, Vec3 delta) {
        AABB air = new AABB(start,start.add(delta)).inflate(1.83,.62,1.83);
        return sheet.level().hasChunksAt(BlockPos.containing(air.minX,air.minY,air.minZ),
                    BlockPos.containing(air.maxX,air.maxY,air.maxZ))
                && !sheet.level().getBlockCollisions(sheet,air).iterator().hasNext();
    }

    private static Vec3 wakePoint(Vec3 d, Vec3 side, double t, double lane, double width, boolean open) {
        double a = Math.abs(lane);
        double crown = open ? .045*(1-a) - .116*a*a : .023*(1-a);
        return d.scale(t).add(side.scale(lane*width)).add(0,crown,0);
    }

    private static void wakeIceVertex(VertexConsumer out, PoseStack.Pose pose, Vec3 p, Vec3 n,
                                      Vec3 world, double uBase, double vBase, int r,int g,int b,int a,int light) {
        wakeVertex(out,pose,p,n,(float)((world.x+p.x-.32*(world.y+p.y)-uBase)/TILE),
                (float)((world.z+p.z+.37*(world.y+p.y)-vBase)/TILE),r,g,b,a,light);
    }

    /** Four angular fins fall back from the two margins of the flowing ice, never above the feet. */
    private static void wakeFins(Vec3 d, Vec3 forward, Vec3 side, double width, double speed, long seed,
                                 PoseStack.Pose pose, MultiBufferSource buffers, float fade,float melt,int light) {
        var out = buffers.getBuffer(FROST_CRYSTALS);
        for (int i=0;i<4;i++) {
            int key = 11*i;
            int sign = ((i+(int)(seed&1))&1) == 0 ? 1 : -1;
            double t = .14+.205*i+(shardNoise(seed,key)-.5)*.15;
            double lane = sign*width*(.49+.19*shardNoise(seed,key+1));
            double span = (.078+.071*shardNoise(seed,key+2))*(.63+.37*melt);
            double heel = (.17+.22*shardNoise(seed,key+3)+speed*.14)*(.45+.55*melt);
            double fall = (.095+.135*shardNoise(seed,key+4))*(.57+.43*melt);
            Vec3 origin = d.scale(t).add(side.scale(lane)).add(0,-.075-.041*shardNoise(seed,key+5),0);
            Vec3 tip = origin.subtract(forward.scale(heel)).add(side.scale(sign*.13*melt)).add(0,-fall,0);
            Vec3 hip = origin.add(origin.subtract(tip).scale(.13));
            Vec3[] root = {origin.add(side.scale(span)), hip.add(0,.015,0),
                    origin.subtract(side.scale(span*.71)), origin.subtract(forward.scale(span*.77)).add(0,-.057,0)};
            int opacity = Math.round(213*fade*(.79f+.21f*shardNoise(seed,key+6)));
            float phase = shardNoise(seed,key+7)*.45f;
            for (int face=0;face<root.length;face++) {
                Vec3 a=root[face], b=root[(face+1)%root.length];
                Vec3 n = b.subtract(a).cross(tip.subtract(a)).normalize();
                Vec3 outward = a.add(b).scale(.5).subtract(origin).add(0,-.019,0);
                if (n.dot(outward) < 0) {
                    Vec3 swap=a; a=b; b=swap;
                    n=n.scale(-1);
                }
                n = n.add(0,.24,0).normalize();
                int r = (int)(193+53*(.5+.5*n.y)), g = (int)(232+19*(.5+.5*n.y));
                wakeVertex(out,pose,a,n,phase,.96f,r,g,255,opacity,light);
                wakeVertex(out,pose,b,n,phase+.43f,.96f,r,g,255,opacity,light);
                wakeVertex(out,pose,tip,n,phase+.21f,.25f,243,252,255,opacity,light);
                wakeVertex(out,pose,tip,n,phase+.21f,.25f,243,252,255,opacity,light);
            }
        }
    }

    /** Loose snow rises beside and drifts behind each already tracked 20-tick segment. */
    private static void wakePowder(Vec3 d, Vec3 forward, Vec3 side, double width, float age, long seed,
                                    PoseStack.Pose pose, MultiBufferSource buffers, float fade,int light) {
        var out = buffers.getBuffer(FLIGHT_POWDER);
        for (int i=0;i<5;i++) {
            int key=107+13*i, sign=((i+(int)(seed&1))&1)==0 ? 1 : -1;
            double t=.14+.17*i+shardNoise(seed,key)*.13;
            double tail=Mth.clamp((age-.55*i)/15.5,0,1);
            double lift=-.14+.33*tail+.095*shardNoise(seed,key+2);
            Vec3 at=d.scale(t).subtract(forward.scale(.12+.39*tail)).add(
                    side.scale(sign*width*(.53+.39*shardNoise(seed,key+3)+.32*tail))).add(0,lift,0);
            Vec3 x=side.scale(.112+.094*shardNoise(seed,key+4)+.091*tail);
            Vec3 y=forward.scale(.115+.103*tail).add(0,.100+.058*tail,0);
            Vec3 n=x.cross(y).normalize();
            int alpha=Math.round((104+51*shardNoise(seed,key+5))*fade*(float)(.95-.62*tail));
            for(int c=0;c<4;c++){
                Vec3 p=at.add(c==1||c==2 ? x : x.scale(-1)).add(c<2 ? y.scale(-1) : y);
                wakeVertex(out,pose,p,n,c==1||c==2 ? 1 : 0,c<2 ? 1 : 0,223,246,255,alpha,light);
            }
        }
    }

    private static void wakeVertex(VertexConsumer out, PoseStack.Pose pose, Vec3 p, Vec3 n, float u,float v,
                                   int r,int g,int b,int a,int light) {
        out.vertex(pose.pose(),(float)p.x,(float)p.y,(float)p.z).color(r,g,b,a).uv(u,v)
                .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(pose.normal(),(float)n.x,(float)n.y,(float)n.z).endVertex();
    }

    private static double[] cuts(double min, double max, double border) {
        double edge = Math.min(border,(max-min)*.25);
        return new double[]{min,min+edge,max-edge,max};
    }

    private static int connections(IceTrailEntity sheet, AABB box) {
        int centerX = Mth.floor((box.minX+box.maxX)*.5);
        int centerZ = Mth.floor((box.minZ+box.maxZ)*.5);
        int mask = 0;
        // A very small halo includes edge and corner neighbors, but not the next row of tiles.
        var nearby = sheet.level().getEntitiesOfClass(IceTrailEntity.class,
            box.inflate(JOIN_HEIGHT,JOIN_HEIGHT,JOIN_HEIGHT),
            other -> other != sheet && other.active() && !other.flight()
                    && !other.wallFrost() && other.frost() == sheet.frost());
        for (IceTrailEntity other : nearby) {
            var b = other.getBoundingBox();
            if (Math.abs(b.maxY-box.maxY) > JOIN_HEIGHT) continue;
            int dx = Mth.floor((b.minX+b.maxX)*.5)-centerX;
            int dz = Mth.floor((b.minZ+b.maxZ)*.5)-centerZ;
            if (Math.abs(dx)<=1 && Math.abs(dz)<=1 && (dx!=0 || dz!=0)) mask |= bit(dx,dz);
        }
        return mask;
    }

    private static int bit(int dx,int dz) { return 1 << ((dz+1)*3 + dx+1); }

    private static float coverage(int neighbors, int x, int z) {
        int dx = x == 0 ? -1 : x == 3 ? 1 : 0;
        int dz = z == 0 ? -1 : z == 3 ? 1 : 0;
        if (dx == 0 && dz == 0) return 1;
        boolean alongX = dx != 0 && (neighbors & bit(dx,0)) != 0;
        boolean alongZ = dz != 0 && (neighbors & bit(0,dz)) != 0;
        if (dx == 0 || dz == 0) return alongX || alongZ ? 1 : .28f;
        // All touching sheets calculate the same corner opacity. A true exterior
        // corner rounds away; diagonal neighbors can still visually meet at their tips.
        boolean diagonal = (neighbors & bit(dx,dz)) != 0;
        int cells = 1 + (alongX?1:0) + (alongZ?1:0) + (diagonal?1:0);
        return switch (cells) {
            case 4 -> 1;
            case 3 -> .70f;
            case 2 -> !alongX && !alongZ ? .58f : .28f;
            default -> 0;
        };
    }
}
