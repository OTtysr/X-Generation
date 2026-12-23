package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.client.ShaderCompat;
import dev.xgeneration.iceman.IceWallEntity;
import dev.xgeneration.iceman.IceTrailEntity;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** A visual-only, connected glaze on the actual top surfaces under a ground punch. */
@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT)
public final class IcePunchFloor {
    private static final ResourceLocation TEXTURE = XGeneration.id("textures/fx/ice_punch_floor.png");
    private static final RenderType GLAZE = RenderType.entityTranslucentCull(TEXTURE);
    private static final ArrayDeque<Patch> PATCHES = new ArrayDeque<>();
    private static final int MAX_PATCHES = 12, RESAMPLE_PERIOD = 4, MAX_FACES = 768;
    private static final double OFFSET = .014, MIN_SAMPLE = .008, MAX_STEP = .504;
    private static ClientLevel world;

    private IcePunchFloor() {}

    static void strike(ClientLevel level, Vec3 center, boolean advanced, int sourceId, float scale) {
        switchWorld(level);
        long now = level.getGameTime();
        for (Patch patch : PATCHES) {
            if (patch.source == sourceId && now - patch.start <= 2
                    && patch.center.distanceToSqr(center) < .0016) return;
        }
        double radius = (advanced ? 3.0 : 2.05)*scale + IceWallEntity.radialFront(advanced) + .14;
        Patch patch = new Patch(center, radius, now, sourceId);
        patch.refresh(level, now);
        while (PATCHES.size() >= MAX_PATCHES) PATCHES.removeFirst();
        PATCHES.addLast(patch);
    }

    private static void switchWorld(ClientLevel level) {
        if (level == world) return;
        PATCHES.clear();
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
        if (level == null || PATCHES.isEmpty()) return;
        long now = level.getGameTime();
        PATCHES.removeIf(p -> now - p.start >= IceWallEntity.LIFE);
        for (Patch patch : PATCHES) {
            if (now >= patch.nextRefresh) patch.refresh(level, now);
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES || PATCHES.isEmpty() || ShaderCompat.shadowPass()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.level != world) return;
        var buffers = mc.renderBuffers().bufferSource();
        Vec3 eye = event.getCamera().getPosition();
        PoseStack stack = event.getPoseStack();
        VertexConsumer vertices = null;
        for (Patch patch : PATCHES) {
            if (patch.faces.isEmpty() || eye.distanceToSqr(patch.center) > 62 * 62
                    || event.getFrustum() != null && !event.getFrustum().isVisible(patch.bounds)) continue;
            double age = world.getGameTime() - patch.start + event.getPartialTick();
            if (age < 0 || age >= IceWallEntity.LIFE) continue;
            if (vertices == null) vertices = buffers.getBuffer(GLAZE);
            double travel = smooth(age / 8.8);
            double wave = Mth.lerp(travel, .28, patch.radius + .32);
            double fade = smooth((IceWallEntity.LIFE - age) / 17);
            stack.pushPose();
            stack.translate(patch.center.x - eye.x, patch.center.y - eye.y, patch.center.z - eye.z);
            PoseStack.Pose pose = stack.last();
            for (Face face : patch.faces) {
                if (face.distanceSqr(patch.center.x,patch.center.z) < wave * wave) {
                    drawFace(vertices, pose, patch, face, wave, fade, age < 8.8);
                }
            }
            stack.popPose();
        }
        if (vertices != null) buffers.endBatch(GLAZE);
    }

    private static void drawFace(VertexConsumer out, PoseStack.Pose pose, Patch patch, Face face,
                                 double wave, double fade, boolean spreading) {
        // Subdivide for the leading soft edge only; settled cells use a single quad.
        int cols = spreading ? Math.max(1, Mth.ceil((face.x1 - face.x0) / .21)) : 1;
        int rows = spreading ? Math.max(1, Mth.ceil((face.z1 - face.z0) / .21)) : 1;
        double dx = (face.x1 - face.x0) / cols, dz = (face.z1 - face.z0) / rows;
        float y = (float)(face.y + OFFSET - patch.center.y);
        for (int iz = 0; iz < rows; iz++) for (int ix = 0; ix < cols; ix++) {
            double x0 = face.x0 + dx * ix, z0 = face.z0 + dz * iz;
            double x1 = ix == cols-1 ? face.x1 : x0 + dx, z1 = iz == rows-1 ? face.z1 : z0 + dz;
            if (spreading && distanceSqr(patch.center.x, patch.center.z, x0,z0,x1,z1) >= wave * wave) continue;
            point(out, pose, patch, face.light, x0,z0,y,wave,fade);
            point(out, pose, patch, face.light, x0,z1,y,wave,fade);
            point(out, pose, patch, face.light, x1,z1,y,wave,fade);
            point(out, pose, patch, face.light, x1,z0,y,wave,fade);
        }
    }

    private static void point(VertexConsumer out, PoseStack.Pose pose, Patch patch, int light,
                              double x, double z, float y, double wave, double fade) {
        double px = x - patch.center.x, pz = z - patch.center.z;
        double natural = smooth((wave - Math.sqrt(px * px + pz * pz)) / .29);
        float u = (float)(.5 + px / (2 * patch.radius)), v = (float)(.5 + pz / (2 * patch.radius));
        // Whole-cast orientation is stable across block edges and steps.
        switch (patch.rotation) {
            case 1 -> { float t = u; u = v; v = 1 - t; }
            case 2 -> { u = 1 - u; v = 1 - v; }
            case 3 -> { float t = u; u = 1 - v; v = t; }
            default -> { }
        }
        int alpha = (int)Math.round(255 * fade * natural);
        out.vertex(pose.pose(), (float)px, y, (float)pz).color(255,255,255,alpha)
                .uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(pose.normal(),0,1,0).endVertex();
    }

    /** Project onto exact voxel-shape top rectangles and keep only the connected floor. */
    private static List<Face> sample(ClientLevel level, Patch patch) {
        var faces = new ArrayList<Face>();
        double side = patch.radius, x = patch.center.x, y = patch.center.y, z = patch.center.z;
        int x0 = Mth.floor(x - side), x1 = Mth.floor(x + side);
        int z0 = Mth.floor(z - side), z1 = Mth.floor(z + side);
        for (int bz = z0; bz <= z1; bz++) for (int bx = x0; bx <= x1; bx++) {
            if (distanceSqr(x,z,bx,bz,bx+1,bz+1) >= side * side
                    || !level.hasChunkAt(new BlockPos(bx,Mth.floor(y),bz))) continue;
            sampleColumn(level, patch, faces, bx, bz);
            if (faces.size() > MAX_FACES) return List.of(); // Pathological multipart terrain: skip a cosmetic only.
        }
        int root = -1;
        double best = .24;
        for (int i = 0; i < faces.size(); i++) {
            Face candidate = faces.get(i);
            double dy = candidate.y - y;
            if (Math.abs(dy) > .52) continue;
            double score = candidate.distanceSqr(x,z) + 1.5 * dy * dy;
            if (score < best) {
                best = score;
                root = i;
            }
        }
        if (root == -1) return List.of();
        boolean[] contained = new boolean[faces.size()];
        var connected = new ArrayList<Face>();
        var edges = new ArrayDeque<Integer>();
        contained[root] = true;
        edges.add(root);
        while (!edges.isEmpty()) {
            Face next = faces.get(edges.removeFirst());
            connected.add(next);
            for (int i = 0; i < faces.size(); i++) {
                if (!contained[i] && next.joins(faces.get(i))) {
                    contained[i] = true;
                    edges.addLast(i);
                }
            }
        }
        return connected;
    }

    private static void sampleColumn(ClientLevel level, Patch patch, ArrayList<Face> result, int bx, int bz) {
        double y = patch.center.y, bottom = y - 1.02, top = y + 1.02;
        double r = patch.radius;
        double x0 = Math.max(bx, patch.center.x - r);
        double z0 = Math.max(bz, patch.center.z - r);
        double x1 = Math.min(bx + 1, patch.center.x + r), z1 = Math.min(bz + 1, patch.center.z + r);
        if (x1-x0 < MIN_SAMPLE || z1-z0 < MIN_SAMPLE) return;

        var surfaces = new ArrayList<Surface>();
        var xCuts = new TreeSet<Double>();
        var zCuts = new TreeSet<Double>();
        xCuts.add(x0);
        xCuts.add(x1);
        zCuts.add(z0);
        zCuts.add(z1);
        // One extra below preserves collision shapes more than a block high. Tall
        // occluders above the band still suppress any hidden floor underneath them.
        for (int by = Mth.floor(bottom) - 1; by <= Mth.floor(top); by++) {
            BlockPos pos = new BlockPos(bx, by, bz);
            var state = level.getBlockState(pos);
            if (state.isAir()) continue;
            if (!state.getFluidState().isEmpty()) {
                surfaces.add(new Surface(x0,z0,x1,z1,by+1,false));
                continue;
            }
            boolean support = !state.hasBlockEntity() && state.getRenderShape() != RenderShape.INVISIBLE;
            for (AABB box : state.getCollisionShape(level,pos).toAabbs()) {
                double height = by + box.maxY;
                double sx0 = Math.max(x0, bx+box.minX), sz0 = Math.max(z0, bz+box.minZ);
                double sx1 = Math.min(x1, bx+box.maxX), sz1 = Math.min(z1, bz+box.maxZ);
                if (height < bottom || sx1-sx0 < MIN_SAMPLE || sz1-sz0 < MIN_SAMPLE) continue;
                boolean valid = support && height <= top && box.getXsize() >= .17 && box.getZsize() >= .17;
                surfaces.add(new Surface(sx0,sz0,sx1,sz1,height,valid));
                xCuts.add(sx0);
                xCuts.add(sx1);
                zCuts.add(sz0);
                zCuts.add(sz1);
            }
        }
        if (surfaces.isEmpty()) return;
        // The cut grid makes even stair treads render without overhang or stretching.
        Double[] xs = xCuts.toArray(Double[]::new), zs = zCuts.toArray(Double[]::new);
        if ((long)xs.length * zs.length > 500) return;
        for (int iz = 1; iz < zs.length; iz++) for (int ix = 1; ix < xs.length; ix++) {
            double xa=xs[ix-1], xb=xs[ix], za=zs[iz-1], zb=zs[iz];
            if (xb-xa < MIN_SAMPLE || zb-za < MIN_SAMPLE
                    || distanceSqr(patch.center.x,patch.center.z,xa,za,xb,zb) >= r*r) continue;
            double mx = (xa + xb) * .5, mz = (za + zb) * .5;
            Surface upper = null;
            for (Surface face : surfaces) {
                if (face.contains(mx,mz) && (upper == null || face.y > upper.y
                        || (face.y == upper.y && !face.support))) upper = face;
            }
            if (upper == null || !upper.support) continue;
            int natural = LevelRenderer.getLightColor(level, BlockPos.containing(mx, upper.y + .039, mz));
            int light = LightTexture.pack(Math.max(5, LightTexture.block(natural)), LightTexture.sky(natural));
            result.add(new Face(xa,za,xb,zb,upper.y,light));
        }
    }

    // A water core, a wall coat and an airborne ribbon must never disappear when a stomp is nearby.
    // This compositor changes only submitted vertices; the trail entity and its expiry remain authoritative.
    private static final int ALPHA_GRID=128;
    private static volatile byte[] glazeAlpha;

    static void reloadCoverage(ResourceManager resources) {
        try (var input=resources.open(TEXTURE); NativeImage img=NativeImage.read(input)) {
            byte[] tex=new byte[ALPHA_GRID*ALPHA_GRID];
            for (int z=0; z<ALPHA_GRID; z++) for (int x=0; x<ALPHA_GRID; x++)
                tex[x+ALPHA_GRID*z]=(byte)(img.getPixelRGBA((2*x+1)*img.getWidth()/(2*ALPHA_GRID),
                        (2*z+1)*img.getHeight()/(2*ALPHA_GRID)) >>> 24);
            glazeAlpha=tex;
        } catch (java.io.IOException | RuntimeException ignored) {
            glazeAlpha=null; // Fall back to a soft radial edge if the resource pack provides no readable PNG.
        }
    }

    static final class TrailCover {
        final float[] cover = new float[81]; // Shared boundary vertices of 8x8 subtiles, not whole block toggles.
        float remaining(double u, double v) {
            double x=Mth.clamp(u*8,0,8), z=Mth.clamp(v*8,0,8);
            int i=Math.min(7,(int)x), j=Math.min(7,(int)z), k=i+9*j;
            return 1f-(float)Mth.lerp2(x-i,z-j,cover[k],cover[k+1],cover[k+9],cover[k+10]);
        }
        long hidden() {
            long bits=0;
            for (int z=0; z<8; z++) for (int x=0; x<8; x++) {
                int k=x+9*z;
                if (cover[k]>=1 && cover[k+1]>=1 && cover[k+9]>=1 && cover[k+10]>=1)
                    bits|=1L<<(x+8*z);
            }
            return bits;
        }
    }

    static long trailMask(IceTrailEntity sheet,float partial) {
        TrailCover cover=trailCover(sheet,partial);
        return cover==null ? 0L : cover.hidden();
    }

    static TrailCover trailCover(IceTrailEntity sheet,float partial) {
        if (PATCHES.isEmpty() || sheet.level()!=world || sheet.water() || sheet.flight() || sheet.wallFrost()) return null;
        AABB tile=sheet.getBoundingBox();
        double base=sheet.frost() ? tile.maxY-.018 : tile.minY;
        long key=ChunkPos.asLong(Mth.floor(sheet.getX()),Mth.floor(sheet.getZ()));
        double time=world.getGameTime()+partial;
        Vec3 camera=Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        TrailCover mask=null;
        for (Patch p : PATCHES) {
            if (Math.abs(base-p.center.y)>1.04 || camera.distanceToSqr(p.center)>62*62) continue;
            var faces=p.columns.get(key);
            if (faces==null) continue;
            double age=time-p.start;
            if (age<0 || age>=IceWallEntity.LIFE) continue;
            double wave=Mth.lerp(smooth(age/8.8),.28,p.radius+.32);
            if (distanceSqr(p.center.x,p.center.z,tile.minX,tile.minZ,tile.maxX,tile.maxZ)>=wave*wave) continue;
            double fade=smooth((IceWallEntity.LIFE-age)/17);
            for (Face f : faces) {
                if (Math.abs(f.y-base)>.025) continue; // No hiding on another storey or unsupported terrain.
                for (int j=0; j<=8; j++) for (int i=0; i<=8; i++) {
                    double x=Mth.lerp(i*.125,tile.minX,tile.maxX), z=Mth.lerp(j*.125,tile.minZ,tile.maxZ);
                    if (x<f.x0-1e-6 || x>f.x1+1e-6 || z<f.z0-1e-6 || z>f.z1+1e-6) continue;
                    double dx=x-p.center.x,dz=z-p.center.z,d=Math.sqrt(dx*dx+dz*dz);
                    double edge=smooth((wave-d)/.29);
                    if (edge<=0) continue;
                    double u=.5+dx/(2*p.radius), v=.5+dz/(2*p.radius), a;
                    byte[] tex=glazeAlpha;
                    if (tex==null) a=smooth((p.radius-d)/(.16*p.radius));
                    else {
                        double tu=switch(p.rotation){case 1->v;case 2->1-u;case 3->1-v;default->u;};
                        double tv=switch(p.rotation){case 1->1-u;case 2->1-v;case 3->u;default->v;};
                        int ix=Mth.clamp((int)(tu*ALPHA_GRID),0,ALPHA_GRID-1), iz=Mth.clamp((int)(tv*ALPHA_GRID),0,ALPHA_GRID-1);
                        a=(tex[ix+ALPHA_GRID*iz]&255)/255.;
                    }
                    float take=(float)smooth(a*edge*fade/.52);
                    if (take>0) {
                        if (mask==null) mask=new TrailCover();
                        int k=i+9*j;
                        mask.cover[k]=Math.max(take,mask.cover[k]);
                    }
                }
            }
        }
        return mask;
    }

    private static double smooth(double v) {
        double t = Mth.clamp(v, 0, 1);
        return t*t*(3-2*t);
    }

    private static double distanceSqr(double x,double z,double x0,double z0,double x1,double z1) {
        double dx = Math.max(x0-x, Math.max(0,x-x1)), dz = Math.max(z0-z, Math.max(0,z-z1));
        return dx*dx + dz*dz;
    }

    private record Surface(double x0,double z0,double x1,double z1,double y,boolean support) {
        boolean contains(double x,double z) { return x>=x0 && x<=x1 && z>=z0 && z<=z1; }
    }

    private record Face(double x0,double z0,double x1,double z1,double y,int light) {
        double distanceSqr(double x, double z) { return IcePunchFloor.distanceSqr(x,z,x0,z0,x1,z1); }
        boolean joins(Face other) {
            if (Math.abs(y-other.y)>MAX_STEP) return false;
            double dx=Math.min(x1,other.x1)-Math.max(x0,other.x0);
            double dz=Math.min(z1,other.z1)-Math.max(z0,other.z0);
            // A single corner touching isn't enough to carry frost over a gap.
            return (Math.abs(dx)<1e-6 && dz>MIN_SAMPLE) || (Math.abs(dz)<1e-6 && dx>MIN_SAMPLE);
        }
    }

    private static final class Patch {
        final Vec3 center;
        final AABB bounds;
        final double radius;
        final int rotation, source;
        final long start;
        long nextRefresh;
        List<Face> faces = List.of();
        final Long2ObjectOpenHashMap<List<Face>> columns=new Long2ObjectOpenHashMap<>();

        Patch(Vec3 center, double radius, long start, int source) {
            this.center = center;
            this.radius = radius;
            this.start = start;
            this.source = source;
            this.rotation = (BlockPos.containing(center).hashCode() ^ source) & 3;
            this.bounds = new AABB(center.x-radius,center.y-1.04,center.z-radius,
                    center.x+radius,center.y+1.04,center.z+radius);
        }

        void refresh(ClientLevel level, long now) {
            faces = sample(level, this);
            columns.clear();
            for (Face f : faces) {
                long key=ChunkPos.asLong(Mth.floor((f.x0+f.x1)*.5),Mth.floor((f.z0+f.z1)*.5));
                var list=columns.get(key);
                if (list==null) { list=new ArrayList<>(); columns.put(key,list); }
                list.add(f);
            }
            nextRefresh = now + RESAMPLE_PERIOD;
        }
    }
}
