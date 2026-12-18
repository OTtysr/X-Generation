package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import dev.xgeneration.iceman.IceWallEntity;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = XGeneration.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class IceWallRenderer extends EntityRenderer<IceWallEntity> {
    private static final ResourceLocation TEXTURE = XGeneration.id("textures/block/ice_frost_sheet.png");
    // A barrier is one thin envelope. Render only outward-facing surfaces, so the front and
    // back do not double the ice's opacity. The roof uses the same geometry turned on its side.
    private static final RenderType SHEET = RenderType.entityTranslucentCull(TEXTURE);
    private static final ResourceLocation CRYSTAL_TEXTURE = XGeneration.id("textures/fx/ice_crystal_facets.png");
    private static final RenderType CRYSTALS = RenderType.entityTranslucentCull(CRYSTAL_TEXTURE);
    private static final RenderType DISC_RIME = RenderType.entityTranslucentCull(
            XGeneration.id("textures/fx/ice_trail_rime.png"));
    private static final RenderType DISC_FRACTURES = RenderType.entityTranslucentCull(
            XGeneration.id("textures/fx/ice_shield_fractures.png"));
    private static final Direction[] FACES = Direction.values();
    private static final double SHEET_TILE = 2.0;

    public IceWallRenderer(EntityRendererProvider.Context context) {
        super(context);
    }

    @SubscribeEvent
    public static void register(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(IceWallEntity.TYPE.get(), IceWallRenderer::new);
    }

    @Override
    public ResourceLocation getTextureLocation(IceWallEntity wall) {
        if (wall.roundShield()) return TEXTURE;
        return wall.segment() || wall.radial() || wall.arcStroke() ? CRYSTAL_TEXTURE : TEXTURE;
    }

    @Override
    public void render(IceWallEntity wall, float yaw, float partial, PoseStack poses,
                       MultiBufferSource buffers, int packedLight) {
        // The spawn packet and synced layout may arrive on adjacent client ticks.
        if (wall.ownerId() == null) return;
        var box = wall.getBoundingBox();
        if (box.getXsize() <= 0 || box.getYsize() <= 0 || box.getZsize() <= 0) return;

        float reveal = Mth.clamp(.26f + (wall.tickCount + partial)*.15f, 0, 1);
        // Follow the server expiry without leaving an invisible collider at the end.
        float melt = .48f + .52f*Mth.clamp((wall.remainingTicks() - partial)/10f, 0, 1);
        float fade = reveal*melt;
        int panelAlpha = Math.round(fade * (wall.advanced() ? 177 : 158));
        int edgeAlpha = Math.round(fade * (wall.advanced() ? 195 : 184));
        // Ice is lit by the terrain, not a uniform emissive blue glow. Sample
        // the current visible volume; a barrier's nominal entity eyes can sit above it.
        BlockPos surface=BlockPos.containing(box.getCenter());
        int light=wall.level().hasChunkAt(surface) ? LevelRenderer.getLightColor(wall.level(),surface) : packedLight;

        if (wall.roundShield()) {
            Vec3 normal = wall.shieldNormal();
            if (normal.lengthSqr() > .95) {
                // Place every layer of the disc in its fixed creation plane, not the camera plane.
                poses.pushPose();
                poses.mulPose(ShieldPlane.of(normal).rotation());
                roundShield(wall,partial,poses.last(),buffers,fade,light);
                poses.popPose();
            }
        } else if (wall.radial()) {
            radialSpikes(wall, partial, poses.last(), buffers, fade, light);
        } else if (wall.arcStroke()) {
            arcCrystal(wall,partial,box,poses.last(),buffers,
                    Math.round(fade*(wall.advanced() ? 207 : 189)),light);
        } else if (wall.segment()) {
            crystal(wall, partial, box, poses.last(), buffers,
                    Math.round(fade * (wall.advanced() ? 201 : 185)), light);
        } else {
            var out = buffers.getBuffer(SHEET);
            var m = poses.last();
            var pos = wall.position();
            var axis = wall.normalAxis();
            for (Direction side : FACES) face(out,m,box,pos,side,side.getAxis()==axis ? panelAlpha : edgeAlpha,light);
            Direction outward = wall.shieldFace();
            if (outward != null) shieldCrystals(wall, outward, partial, box, m, buffers, melt, light);
        }
        super.render(wall,yaw,partial,poses,buffers,packedLight);
    }

    private static final int DISC_SIDES = 64;
    private static final double[] DISC_U = new double[DISC_SIDES + 1], DISC_V = new double[DISC_SIDES + 1];
    private static final float[] DISC_BANDS = {0,.33f,.63f,.83f,.925f,.973f,1};
    private static final int[] DISC_OPACITY = {134,143,154,164,197,225,218};

    static {
        for (int i=0;i<=DISC_SIDES;i++) {
            double angle = (i % DISC_SIDES)*2*Math.PI/DISC_SIDES;
            DISC_U[i] = Math.cos(angle);
            DISC_V[i] = Math.sin(angle);
        }
    }

    /** A fixed world-space disc, not a view-facing sprite or a square with hidden corners. */
    private static void roundShield(IceWallEntity wall, float partial, PoseStack.Pose pose,
                                    MultiBufferSource buffers, float fade, int light) {
        double radius = Math.min(wall.shieldRadius(),wall.shieldRadius(partial));
        if (!(radius > .005)) return;
        // The pose already maps local X/Y to the disc and local Z to its normal.
        discFaces(buffers.getBuffer(SHEET),pose,radius,0,fade,light);

        // A real .1-block icy side lip is visible even if the shield is viewed edge-on.
        VertexConsumer out = buffers.getBuffer(CRYSTALS);
        for (int j=0;j<DISC_SIDES;j++) for (int c=0;c<4;c++) {
            int index = j + (c >= 2 ? 1 : 0);
            int side = c == 1 || c == 2 ? -1 : 1;
            double u = radius*DISC_U[index], v = radius*DISC_V[index];
            discPoint(out,pose,u,v,side*discDepth(1),(float)(index/16.0),side > 0 ? 0 : .29f,
                    (float)DISC_U[index],(float)DISC_V[index],0,215,247,255,Math.round(213*fade),light);
        }

        // Frost flakes trace the edge rather than an opaque luminous force-field ring.
        out = buffers.getBuffer(DISC_RIME);
        for (int side=1;side>=-1;side-=2) {
            for (int j=0;j<DISC_SIDES;j++) for (int corner=0;corner<4;corner++) {
                int c = side > 0 ? corner : 3-corner;
                int index = j + (c >= 2 ? 1 : 0);
                boolean outer = c == 1 || c == 2;
                double fraction = outer ? .997 : .922;
                discFacePoint(out,pose,radius,index,fraction,side,.002,
                        index/16f,outer ? 0 : 1,238,251,255,
                        Math.round((outer ? 211 : 149)*fade),light);
            }
        }
        int fractureStage = wall.shieldFractureStage();
        if (fractureStage > 0) {
            discFaces(buffers.getBuffer(DISC_FRACTURES),pose,radius,fractureStage,fade,light);
        }
    }

    private static void discFaces(VertexConsumer out, PoseStack.Pose pose, double radius,
                                  int fractureStage, float fade, int light) {
        int crackAlpha = Math.round(245*fade);
        for (int side=1;side>=-1;side-=2) {
            for (int band=0;band<DISC_BANDS.length-1;band++) {
                for (int j=0;j<DISC_SIDES;j++) {
                    for (int corner=0;corner<4;corner++) {
                        int c = side > 0 ? corner : 3-corner;
                        int index = j + (c >= 2 ? 1 : 0);
                        int ring = band + (c == 1 || c == 2 ? 1 : 0);
                        double r = DISC_BANDS[ring], u = r*DISC_U[index], v = r*DISC_V[index];
                        if (fractureStage > 0) {
                            // Four cumulative 64px masks. Half-texel padding keeps the other
                            // stages out; both sides share one fracture on the same ice sheet.
                            float texU = (float)((32+31.5*u)/64);
                            float texV = (float)((fractureStage-1+(32-31.5*v)/64)
                                    /IceWallEntity.SHIELD_FRACTURE_STAGES);
                            discFacePoint(out,pose,radius,index,r,side,.004,
                                    texU,texV,255,255,255,crackAlpha,light);
                        } else {
                            float frost = (float)Mth.clamp((r-.72)*3.8,0,1);
                            // A lightly scalloped glaze without making a jagged polygon edge.
                            float glint = (float)(r*(.5 + .5*DISC_V[(index*5+8) % DISC_SIDES]));
                            int red = Math.round(204 + 42*frost + 8*glint);
                            int green = Math.round(241 + 12*frost + 2*glint);
                            int alpha = Math.round(DISC_OPACITY[ring] * fade);
                            discFacePoint(out,pose,radius,index,r,side,0,
                                    (float)(.5+u*radius*.63),(float)(.5-v*radius*.63),
                                    red,green,255,alpha,light);
                        }
                    }
                }
            }
        }
    }

    /** Bowed at the front/back only within the physical slab thickness. */
    private static double discDepth(double fraction) {
        return IceWallEntity.SHIELD_HALF_DEPTH * (.46 + .53*(1-fraction*fraction));
    }

    private static void discFacePoint(VertexConsumer out, PoseStack.Pose pose, double shieldRadius,
                                      int index, double fraction, int side, double offset, float u, float v,
                                      int red, int green, int blue, int alpha, int light) {
        double cx = DISC_U[index], cy = DISC_V[index];
        double radius = shieldRadius*fraction;
        double slope = 1.06*IceWallEntity.SHIELD_HALF_DEPTH*fraction/Math.max(.16,shieldRadius);
        float nx = (float)(cx*slope);
        // Keep the original soft rime highlight in the same place on the sheet as it tilts.
        float ny = (float)(.24 + cy*slope);
        float nz = side;
        float length = Mth.sqrt(nx*nx+ny*ny+nz*nz);
        discPoint(out,pose,radius*cx,radius*cy,side*(discDepth(fraction)+offset),u,v,
                nx/length,ny/length,nz/length,red,green,blue,alpha,light);
    }

    private static void discPoint(VertexConsumer out, PoseStack.Pose pose, double x,double y,
                                  double depth, float u,float v,float nx,float ny,float nz,
                                  int red,int green,int blue,int alpha,int light) {
        out.vertex(pose.pose(),(float)x,(float)y,(float)depth)
                .color(red,green,blue,alpha).uv(u,v).overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light).normal(pose.normal(),nx,ny,nz).endVertex();
    }

    private static final int SIDES_PER_SHARD = 6;
    private static final double[] RING_U = {0, .89, .79, -.05, -.92, -.74};
    private static final double[] RING_V = {1, .46, -.48, -1, -.45, .49};

    /** Rounded arc of separate, outward flaring shard bundles, not a flat wall. */
    private static void radialSpikes(IceWallEntity wall, float partial, PoseStack.Pose pose,
                                     MultiBufferSource buffers, float fade, int light) {
        double height = wall.radialHeight(partial);
        if (height < .002) return;
        Vec3 outward = wall.radialNormal();
        Vec3 tangent = new Vec3(outward.z, 0, -outward.x);
        int alpha = Math.round(fade * (wall.advanced() ? 218 : 201));
        VertexConsumer out = buffers.getBuffer(CRYSTALS);
        CrystalVertex[] root = new CrystalVertex[SIDES_PER_SHARD], knee = new CrystalVertex[SIDES_PER_SHARD];

        // Keep the exact rising geometry the server uses for hits. Each crystal wraps
        // a continuous fractured skin; phase differs per shard, not per triangle.
        long seed = Double.doubleToLongBits(wall.getX()) ^ Long.rotateLeft(Double.doubleToLongBits(wall.getZ()), 27);
        int index = 0;
        for (IceWallEntity.RadialShard shard : wall.radialShards(height)) {
            float phaseU = (float)crystalNoise(seed, index * 2), phaseV = (float)crystalNoise(seed, index * 2 + 1);
            index++;
            for (int j = 0; j < SIDES_PER_SHARD; j++) {
                Vec3 base = shard.root()[j], raised = shard.knee()[j];
                float u = phaseU + j/(float)SIDES_PER_SHARD;
                root[j] = radialVertex(tangent,outward,base.x,base.y,base.z,u,phaseV,.78f);
                knee[j] = radialVertex(tangent,outward,raised.x,raised.y,raised.z,u,
                        phaseV - (float)(raised.y * .62),.20f);
            }
            Vec3 peak = shard.peak();
            for (int j = 0; j < SIDES_PER_SHARD; j++) {
                int k = (j+1) % SIDES_PER_SHARD;
                double uNormal = RING_U[j]+RING_U[k], dNormal = RING_V[j]+RING_V[k];
                float nx = (float)(tangent.x*uNormal+outward.x*dNormal);
                float nz = (float)(tangent.z*uNormal+outward.z*dNormal);
                CrystalVertex rightRoot = k == 0 ? root[k].wrapU() : root[k];
                CrystalVertex rightKnee = k == 0 ? knee[k].wrapU() : knee[k];
                CrystalVertex tip = radialVertex(tangent,outward,peak.x,peak.y,peak.z,
                        phaseU + (j+.5f)/SIDES_PER_SHARD,phaseV - (float)(peak.y*.62),.97f);
                facet(out,pose,root[j],rightRoot,rightKnee,nx,0,nz,alpha,light,true);
                facet(out,pose,root[j],rightKnee,knee[j],nx,0,nz,alpha,light,true);
                facet(out,pose,knee[j],rightKnee,tip,nx,.21f,nz,Math.min(235,alpha+10),light,true);
            }
        }
    }

    private static CrystalVertex radialVertex(Vec3 tangent, Vec3 normal, double u, double y, double d,
                                              float texU, float texV, float frost) {
        return new CrystalVertex((float)(tangent.x*u+normal.x*d),(float)y,
                (float)(tangent.z*u+normal.z*d),texU,texV,frost);
    }

    /** Ice crystals accrete across all five outward faces. The flat inside stays walkable. */
    private static void shieldCrystals(IceWallEntity wall, Direction outward, float partial, AABB box,
                                      PoseStack.Pose pose, MultiBufferSource buffers, float melt, int light) {
        Direction.Axis axis = outward.getAxis();
        boolean roof = axis == Direction.Axis.Y, positive = outward.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double surface = positive ? box.max(axis) : box.min(axis);
        double uMin = axis == Direction.Axis.X ? box.minZ : box.minX;
        double uMax = axis == Direction.Axis.X ? box.maxZ : box.maxX;
        double vMin = roof ? box.minZ : box.minY;
        double vMax = roof ? box.maxZ : box.maxY;
        int columns = wall.advanced() ? 5 : 3;
        int rows = roof ? columns : wall.advanced() ? 3 : 2;
        double du = (uMax - uMin) / columns, dv = (vMax - vMin) / rows;
        double elapsed = wall.lifetimeTicks() - wall.remainingTicks() + partial;
        long seed = Double.doubleToLongBits(wall.getX()) ^ Long.rotateLeft(Double.doubleToLongBits(wall.getZ()), 17)
                ^ Long.rotateLeft(Double.doubleToLongBits(wall.getY()), 31) ^ outward.ordinal() * 376613L;
        Vec3 origin = wall.position();
        var out = buffers.getBuffer(CRYSTALS);
        // Reuse the working rings across every shard on this panel.
        CrystalVertex[] root = new CrystalVertex[SIDES_PER_SHARD], shoulder = new CrystalVertex[SIDES_PER_SHARD];
        for (int j = 0; j < rows; j++) for (int i = 0; i < columns; i++) {
            int k = (j * columns + i) * 17;
            double u = uMin + (i + .30 + .40 * crystalNoise(seed, k)) * du;
            double v = vMin + (j + .32 + .36 * crystalNoise(seed, k + 1)) * dv;
            boolean rim = roof ? i == 0 || j == 0 || i == columns - 1 || j == rows - 1
                    : j == rows - 1 || i == 0 || i == columns - 1;
            // Strong outer peaks break up the silhouette; most are compact crystals.
            boolean peak = rim && ((i + j + outward.ordinal()) % 3 == 0);
            double wide = (peak ? .20 : .12) + .09 * crystalNoise(seed, k + 2);
            double tall = (roof ? .13 : .22) + (peak ? .09 : 0) + .10 * crystalNoise(seed, k + 3);
            double projection = peak ? .30 + .10 * crystalNoise(seed, k + 4)
                    : .095 + .107 * crystalNoise(seed, k + 4);
            double angle = roof ? Math.PI * 2 * crystalNoise(seed, k + 5)
                    : (.5 - crystalNoise(seed, k + 5)) * .82;
            double growth = shardGrowth(elapsed, .6 + 3.8 * crystalNoise(seed, k + 6) + (roof ? 1.2 : 0));
            if (growth > 0) {
                shieldShard(out, pose, outward, surface, origin, u, v, uMin, uMax, vMin, vMax,
                        wide, tall, projection, angle, growth, melt, seed, k, root, shoulder, light);
            }
            if ((i + 2 * j + outward.ordinal()) % 4 == 0) {
                double smallGrowth = shardGrowth(elapsed, 1.1 + 3.2 * crystalNoise(seed, k + 9));
                if (smallGrowth > 0) {
                    shieldShard(out, pose, outward, surface, origin,
                            u + (crystalNoise(seed, k + 10) < .5 ? -.25 : .25) * du, v - .25 * dv,
                            uMin, uMax, vMin, vMax, wide * .46, tall * .49, .069 + .06 * crystalNoise(seed, k + 11),
                            angle - .73, smallGrowth, melt, seed, k + 513, root, shoulder, light);
                }
            }
        }
    }

    private static double shardGrowth(double elapsed, double delay) {
        double t = Mth.clamp((elapsed - delay) / 8.6, 0, 1);
        return t * t * (3 - 2 * t);
    }

    private static void shieldShard(VertexConsumer out, PoseStack.Pose pose, Direction outward, double surface,
                                   Vec3 origin, double u, double v, double uMin, double uMax, double vMin, double vMax,
                                   double wide, double tall, double projection, double angle, double growth, float melt,
                                   long seed, int k, CrystalVertex[] root, CrystalVertex[] shoulder, int light) {
        if (growth < .004) return;
        Direction.Axis axis = outward.getAxis();
        double sign = outward.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : -1;
        double scale = (.20 + .80 * growth) * (.84 + .16 * melt);
        double leanU = (.5 - crystalNoise(seed, k + 7)) * .25 * growth;
        double leanV = (axis == Direction.Axis.Y ? (crystalNoise(seed, k + 8) - .45) * .24
                : .035 + crystalNoise(seed, k + 8) * .15) * growth;
        u = Mth.clamp(u, uMin + .04, uMax - .04);
        v = Mth.clamp(v, vMin + .04, vMax - .04);
        double peakU = Mth.clamp(u + leanU, uMin + .007, uMax - .007);
        double peakV = Mth.clamp(v + leanV, vMin + .007, vMax - .007);
        double height = Math.min(IceWallEntity.SHIELD_SPIKE_PROTRUSION, projection) * growth * (.74 + .26 * melt);
        double sin = Math.sin(angle), cos = Math.cos(angle);
        float phaseU = (float)crystalNoise(seed,k+12), phaseV = (float)crystalNoise(seed,k+14);
        for (int side = 0; side < SIDES_PER_SHARD; side++) {
            double ru = RING_U[side] * wide * scale, rv = RING_V[side] * tall * scale;
            double dx = ru * cos - rv * sin, dy = ru * sin + rv * cos;
            float textureU = phaseU + (float)(.27 * RING_U[side]);
            root[side] = shieldVertex(axis, surface - sign * .008, origin,
                    Mth.clamp(u + dx, uMin + .005, uMax - .005),
                    Mth.clamp(v + dy, vMin + .005, vMax - .005), textureU, phaseV+.21f, .44f);
            shoulder[side] = shieldVertex(axis, surface + sign * height * (.38 + .09 * RING_V[side]), origin,
                    Mth.clamp(u + .64 * dx + .29 * leanU, uMin + .007, uMax - .007),
                    Mth.clamp(v + .64 * dy + .29 * leanV, vMin + .007, vMax - .007), textureU, phaseV, .08f);
        }
        CrystalVertex center = shieldVertex(axis, surface, origin, u + .12 * leanU, v + .12 * leanV, phaseU, phaseV,0);
        CrystalVertex tip = shieldVertex(axis, surface + sign * height, origin, peakU, peakV,
                phaseU+.027f, phaseV-.23f, .91f);
        int alpha = (int)(melt * (86 + 112 * growth));
        for (int side = 0; side < SIDES_PER_SHARD; side++) {
            int next = (side + 1) % SIDES_PER_SHARD;
            CrystalVertex a = root[side], b = root[next], c = shoulder[next], d = shoulder[side];
            // Radial facet normals keep the outward geometry culled cleanly from the inside.
            float nx = (a.x + b.x) * .5f - center.x + outward.getStepX() * .026f;
            float ny = (a.y + b.y) * .5f - center.y + outward.getStepY() * .026f;
            float nz = (a.z + b.z) * .5f - center.z + outward.getStepZ() * .026f;
            facet(out, pose, a, b, c, nx, ny, nz, alpha - 20, light);
            facet(out, pose, a, c, d, nx, ny, nz, alpha - 20, light);
            facet(out, pose, d, c, tip, nx, ny, nz, alpha, light);
        }
    }

    private static CrystalVertex shieldVertex(Direction.Axis axis, double normal, Vec3 origin,
                                               double u, double v, float texU, float texV, float frost) {
        return new CrystalVertex((float)((axis == Direction.Axis.X ? normal : u) - origin.x),
                (float)((axis == Direction.Axis.Y ? normal : v) - origin.y),
                (float)((axis == Direction.Axis.Z ? normal : axis == Direction.Axis.X ? u : v) - origin.z),
                texU, texV, frost);
    }

    private static final double[] CREST_STATIONS = {0, .17, .36, .60, .82, 1};

    private record CrystalVertex(float x, float y, float z, float u, float v, float frost) {
        CrystalVertex wrapU() { return new CrystalVertex(x,y,z,u+1,v,frost); }
    }

    /** Global material coordinates keep a long dragged wall from restarting its pattern on each crumb. */
    private record WallUV(double u, double v, double sx, double sz) {
        static WallUV along(IceWallEntity wall, Vec3 tangent) {
            boolean majorX = Math.abs(tangent.x) >= Math.abs(tangent.z);
            double sx = majorX ? .69 : .12, sz = majorX ? .12 : .69;
            double u = wall.getX()*sx + wall.getZ()*sz, v = -wall.getY()*.67;
            return new WallUV(u-Math.floor(u),v-Math.floor(v),sx,sz);
        }
    }


    private static final float[] ARC_ROWS = {0,.075f,.49f,.925f,1};
    private static final float[] ARC_RIME = {.99f,.45f,.14f,.48f,1};
    private static final float[] ARC_HALF_DEPTH = {.036f,.061f,.077f,.060f,.035f};

    /** Ice condenses around the impact band, not upwards from the floor. */
    private static void arcCrystal(IceWallEntity wall, float partial, AABB box, PoseStack.Pose pose,
                                   MultiBufferSource buffers, int baseAlpha, int light) {
        Vec3 delta = wall.strokeDelta();
        double length = delta.horizontalDistance();
        if (length < .001) return;
        Vec3 tangent = delta.scale(1/length);

        // Retain the subtle interpolation only as far as the real current wall volume:
        // never draw a ribbon from the ground or paint beyond a collision crest.
        double bandBase = wall.arcBottom(partial), bandTop = bandBase + wall.drawnHeight(partial);
        double bottom = Math.max(bandBase,box.minY-wall.getY());
        double top = Math.min(bandTop,box.maxY-wall.getY());
        double height = top-bottom;
        if (height <= .003) return;

        WallUV material = WallUV.along(wall,tangent);
        double span = length + .012;
        int stations = CREST_STATIONS.length, rows = ARC_ROWS.length;
        CrystalVertex[][][] mesh = new CrystalVertex[2][stations][rows];
        long seed = Double.doubleToLongBits(wall.getX())
                ^ Long.rotateLeft(Double.doubleToLongBits(wall.getZ()),21);
        for (int i=0;i<stations;i++) {
            boolean join = i == 0 || i == stations-1;
            double lowerBite = join || i == 2 ? 0 : .022 + .057*crystalNoise(seed,i*7);
            double upperBite = join || i == 3 ? 0 : .018 + .066*crystalNoise(seed,i*7+1);
            for (int j=0;j<rows;j++) {
                double y = bottom + height*Mth.lerp(ARC_ROWS[j],lowerBite,1-upperBite);
                double ripple = join ? 0 : (crystalNoise(seed,i*7+2+j)-.5)*.009;
                for (int side=0;side<2;side++) {
                    int sign = side == 0 ? 1 : -1;
                    double depth = sign*Math.min(IceWallEntity.STROKE_HALF_THICKNESS,ARC_HALF_DEPTH[j]+ripple);
                    mesh[side][i][j] = vertex(tangent,span,CREST_STATIONS[i],y,depth,material,ARC_RIME[j]);
                }
            }
        }

        var out = buffers.getBuffer(CRYSTALS);
        float fresh = Mth.clamp((10f-wall.tickCount-partial)/10f,0,1);
        int edgeAlpha = Math.min(235,baseAlpha + 12 + Math.round(16*fresh));
        for (int side=0;side<2;side++) {
            int sign = side == 0 ? 1 : -1;
            float nx = (float)(-tangent.z*sign), nz = (float)(tangent.x*sign);
            for (int i=0;i<stations-1;i++) for (int j=0;j<rows-1;j++) {
                int ink = j == 0 || j == rows-2 ? edgeAlpha : Math.min(225,baseAlpha+Math.round(13*fresh));
                CrystalVertex a = mesh[side][i][j], b = mesh[side][i+1][j];
                CrystalVertex c = mesh[side][i+1][j+1], d = mesh[side][i][j+1];
                if ((side+i+j & 1) == 0) {
                    facet(out,pose,a,b,c,nx,0,nz,ink,light);
                    facet(out,pose,a,c,d,nx,0,nz,ink,light);
                } else {
                    facet(out,pose,a,b,d,nx,0,nz,ink,light);
                    facet(out,pose,b,c,d,nx,0,nz,ink,light);
                }
            }
        }
        // Both lips are capped. The lower one is visible from below, without a pillar.
        for (int lip=0;lip<2;lip++) {
            int j = lip == 0 ? 0 : rows-1;
            int normalY = lip == 0 ? -1 : 1;
            for (int i=0;i<stations-1;i++) {
                CrystalVertex a=mesh[0][i][j], b=mesh[0][i+1][j];
                CrystalVertex c=mesh[1][i+1][j], d=mesh[1][i][j];
                facet(out,pose,a,b,c,0,normalY,0,edgeAlpha,light);
                facet(out,pose,a,c,d,0,normalY,0,edgeAlpha,light);
            }
        }
        for (int end=0;end<2;end++) {
            int sign = end == 0 ? -1 : 1;
            if (joinedArcCap(wall,tangent,delta,sign,bottom,top,partial)) continue;
            float nx = (float)(tangent.x*sign), nz = (float)(tangent.z*sign);
            int i = end == 0 ? 0 : stations-1;
            for (int j=0;j<rows-1;j++) {
                CrystalVertex a=mesh[0][i][j], b=mesh[1][i][j];
                CrystalVertex c=mesh[1][i][j+1], d=mesh[0][i][j+1];
                facet(out,pose,a,b,c,nx,0,nz,edgeAlpha,light);
                facet(out,pose,a,c,d,nx,0,nz,edgeAlpha,light);
            }
        }
    }

    private static boolean joinedArcCap(IceWallEntity wall, Vec3 tangent, Vec3 delta, int sign,
                                        double bottom, double top, float partial) {
        Vec3 tip = wall.position().add(delta.scale(sign*.5));
        double y0 = wall.getY()+bottom, y1 = wall.getY()+top;
        AABB near = new AABB(tip.x-.052,y0,tip.z-.052,tip.x+.052,y1,tip.z+.052);
        return !wall.level().getEntitiesOfClass(IceWallEntity.class,near,adjacent -> {
            if (adjacent == wall || !adjacent.arcStroke() || adjacent.isRemoved()
                    || !wall.ownerId().equals(adjacent.ownerId())) return false;
            AABB adjacentBox = adjacent.getBoundingBox();
            double bandBottom = adjacent.getY()+adjacent.arcBottom(partial);
            double bandTop = bandBottom+adjacent.drawnHeight(partial);
            if (Math.max(bandBottom,adjacentBox.minY) > y0+.018
                    || Math.min(bandTop,adjacentBox.maxY) < y1-.018) return false;
            Vec3 line = adjacent.strokeDelta();
            if (Math.abs(line.normalize().dot(tangent)) < .79) return false;
            return nearArcTip(tip,adjacent.position().add(line.scale(.5)))
                    || nearArcTip(tip,adjacent.position().subtract(line.scale(.5)));
        }).isEmpty();
    }

    private static boolean nearArcTip(Vec3 a, Vec3 b) {
        double dx=a.x-b.x, dz=a.z-b.z;
        return dx*dx+dz*dz < .0006;
    }

    /** Beveled crystal ridges for thin drawn strokes. */
    private static void crystal(IceWallEntity wall, float partial, AABB box, PoseStack.Pose pose,
                                MultiBufferSource buffers, int baseAlpha, int light) {
        boolean stroke = wall.stroke(), alongX = wall.normalAxis() == Direction.Axis.Z;
        double height = wall.drawnHeight(partial);
        if (height <= .001) return; // The first three ticks of a cursor mark are particle-only.
        Vec3 delta = stroke ? wall.strokeDelta() : alongX ? new Vec3(1, 0, 0) : new Vec3(0, 0, 1);
        double length = delta.horizontalDistance();
        if (length < .001) return;
        Vec3 tangent = delta.scale(1 / length);
        double span = length + (stroke ? .012 : 0);
        double thickness = stroke ? .62 : 1;
        WallUV material = WallUV.along(wall,tangent);
        int size = CREST_STATIONS.length;
        // Front and back each have a knuckled center ridge and an irregular beveled crown.
        // Endpoint profiles are identical, letting turns and straight runs join cleanly.
        CrystalVertex[][][] mesh = new CrystalVertex[2][size][3];
        long seed = ((long) Mth.floor(wall.getX() * 2) * 3194897L) ^
                    ((long) Mth.floor(wall.getZ() * 2) * 4386941L) ^ (long) wall.getY();
        for (int i = 0; i < size; i++) {
            double u = CREST_STATIONS[i];
            boolean seam = i == 0 || i == size - 1;
            double crown = seam ? .935 : i == 3 ? 1.0 : .85 + .13 * crystalNoise(seed, i * 3);
            double ridge = seam ? .43 : .32 + .23 * crystalNoise(seed, i * 3 + 1);
            for (int side = 0; side < 2; side++) {
                double sign = side == 0 ? 1 : -1;
                double inset = seam ? .5 : crystalNoise(seed, i * 3 + 2 + side * 17);
                double bend = stroke && !seam ? (crystalNoise(seed, i * 2 + 27) - .5) * .026 : 0;
                mesh[side][i][0] = vertex(tangent, span, u, 0, sign * thickness * (.085 + .015 * inset), material,.76f);
                mesh[side][i][1] = vertex(tangent, span, u, height * ridge,
                        bend*.45 + sign * thickness * (.103 + .022 * inset), material,.13f);
                mesh[side][i][2] = vertex(tangent, span, u, height * crown,
                        bend + sign * thickness * (.036 + .025 * inset), material,.93f);
            }
        }

        var out = buffers.getBuffer(CRYSTALS);
        for (int side = 0; side < 2; side++) {
            int sign = side == 0 ? 1 : -1;
            for (int i = 0; i < size - 1; i++) {
                for (int y = 0; y < 2; y++) {
                    CrystalVertex a = mesh[side][i][y], b = mesh[side][i+1][y];
                    CrystalVertex c = mesh[side][i+1][y+1], d = mesh[side][i][y+1];
                    float nx = (float)(-tangent.z * sign), nz = (float)(tangent.x * sign);
                    // Alternating diagonals break tiles into different facets, not bands.
                    if ((i + y + side & 1) == 0) {
                        facet(out, pose, a, b, c, nx, 0, nz, baseAlpha, light);
                        facet(out, pose, a, c, d, nx, 0, nz, baseAlpha, light);
                    } else {
                        facet(out, pose, a, b, d, nx, 0, nz, baseAlpha, light);
                        facet(out, pose, b, c, d, nx, 0, nz, baseAlpha, light);
                    }
                }
            }
        }

        int edgeAlpha = Math.min(235, baseAlpha + 18);
        for (int i = 0; i < size - 1; i++) {
            CrystalVertex a = mesh[0][i][2], b = mesh[0][i+1][2];
            CrystalVertex c = mesh[1][i+1][2], d = mesh[1][i][2];
            facet(out, pose, a, b, c, 0, 1, 0, edgeAlpha, light);
            facet(out, pose, a, c, d, 0, 1, 0, edgeAlpha, light);
        }
        for (int end = 0; end < 2; end++) {
            int sign = end == 0 ? -1 : 1;
            Direction cap = alongX ? (sign < 0 ? Direction.WEST : Direction.EAST)
                    : (sign < 0 ? Direction.NORTH : Direction.SOUTH);
            if (stroke ? joinedStrokeCap(wall, tangent, delta, sign, partial) : joinedCap(wall, box, cap, partial)) continue;
            float nx = (float)(tangent.x * sign), nz = (float)(tangent.z * sign);
            int i = end == 0 ? 0 : size - 1;
            for (int y = 0; y < 2; y++) {
                CrystalVertex a = mesh[0][i][y], b = mesh[1][i][y];
                CrystalVertex c = mesh[1][i][y+1], d = mesh[0][i][y+1];
                facet(out, pose, a, b, c, nx, 0, nz, edgeAlpha, light);
                facet(out, pose, a, c, d, nx, 0, nz, edgeAlpha, light);
            }
        }
    }

    private static CrystalVertex vertex(Vec3 tangent, double span, double u, double y, double depth,
                                        WallUV material, float frost) {
        double along = (u - .5) * span;
        float x = (float)(tangent.x * along - tangent.z * depth);
        float z = (float)(tangent.z * along + tangent.x * depth);
        return new CrystalVertex(x,(float)y,z,
                (float)(material.u + x*material.sx + z*material.sz), (float)(material.v - y*.67), frost);
    }

    private static boolean joinedStrokeCap(IceWallEntity wall, Vec3 tangent, Vec3 delta, int end, float partial) {
        Vec3 point = wall.position().add(delta.scale(end * .5));
        AABB near = new AABB(point.x-.04, point.y, point.z-.04, point.x+.04, point.y+.16, point.z+.04);
        return !wall.level().getEntitiesOfClass(IceWallEntity.class, near, adjacent -> {
            if (adjacent == wall || !adjacent.stroke() || adjacent.arcStroke() || adjacent.isRemoved()
                    || !wall.ownerId().equals(adjacent.ownerId())
                    || adjacent.drawnHeight(partial) + .015 < wall.drawnHeight(partial)) return false;
            Vec3 line = adjacent.strokeDelta();
            if (Math.abs(line.normalize().dot(tangent)) < .95) return false;
            Vec3 middle = adjacent.position(), half = line.scale(.5);
            return point.distanceToSqr(middle.add(half)) < .0004
                    || point.distanceToSqr(middle.subtract(half)) < .0004;
        }).isEmpty();
    }

    private static double crystalNoise(long seed, int index) {
        long bits = seed + index * 0x9E3779B97F4A7C15L;
        bits = (bits ^ (bits >>> 30)) * 0xBF58476D1CE4E5B9L;
        bits = (bits ^ (bits >>> 27)) * 0x94D049BB133111EBL;
        return ((bits ^ (bits >>> 31)) & 127) / 127.0;
    }

    private static void facet(VertexConsumer out, PoseStack.Pose pose, CrystalVertex a, CrystalVertex b, CrystalVertex c,
                              float outwardX, float outwardY, float outwardZ, int alpha, int light) {
        facet(out,pose,a,b,c,outwardX,outwardY,outwardZ,alpha,light,false);
    }

    private static void facet(VertexConsumer out, PoseStack.Pose pose, CrystalVertex a, CrystalVertex b, CrystalVertex c,
                              float outwardX, float outwardY, float outwardZ, int alpha, int light, boolean scatter) {
        float x1 = b.x-a.x, y1 = b.y-a.y, z1 = b.z-a.z;
        float x2 = c.x-a.x, y2 = c.y-a.y, z2 = c.z-a.z;
        float nx = y1*z2-z1*y2, ny = z1*x2-x1*z2, nz = x1*y2-y1*x2;
        if (nx*outwardX + ny*outwardY + nz*outwardZ < 0) {
            CrystalVertex swap = b; b = c; c = swap;
            nx = -nx; ny = -ny; nz = -nz;
        }
        float length = Mth.sqrt(nx*nx + ny*ny + nz*nz);
        if (length < .00001f) return;
        nx /= length; ny /= length; nz /= length;
        // Opaque-looking rock facets receive only direct diffuse light. Scatter a little
        // skylight into the vertical spike faces without making the ice glow at night.
        if (scatter) {
            ny += .48f;
            float l = Mth.sqrt(nx*nx + ny*ny + nz*nz);
            nx /= l; ny /= l; nz /= l;
        }
        float sheen = Mth.clamp((float)Math.abs(nx*.55 + ny*.76 + nz*.36), 0, 1);
        int red = Math.round(201 + 54*sheen), green = Math.round(224 + 31*sheen);
        int blue = Math.round(246 + 9*sheen);
        // These renders use QUADS; a repeated third vertex gives one triangle.
        crystalVertex(out, pose, a, nx, ny, nz, red, green, blue, alpha, light);
        crystalVertex(out, pose, b, nx, ny, nz, red, green, blue, alpha, light);
        crystalVertex(out, pose, c, nx, ny, nz, red, green, blue, alpha, light);
        crystalVertex(out, pose, c, nx, ny, nz, red, green, blue, alpha, light);
    }

    private static void crystalVertex(VertexConsumer out, PoseStack.Pose pose, CrystalVertex v,
                                      float nx, float ny, float nz, int r, int g, int b, int alpha, int light) {
        // Pale silvery frost gathers at roots and tips without flattening the blue facets.
        int cr = Math.round(Mth.lerp(v.frost,r,255));
        int cg = Math.round(Mth.lerp(v.frost,g,255));
        int cb = Math.round(Mth.lerp(v.frost,b,255));
        out.vertex(pose.pose(), v.x, v.y, v.z)
                .color(cr,cg,cb,Math.min(242,Math.round(alpha*(1+.081f*v.frost))))
                .uv(v.u, v.v).overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                .normal(pose.normal(), nx, ny, nz).endVertex();
    }

    /** Suppress the dark, doubled internal cap where two straight drawn panels meet. */
    private static boolean joinedCap(IceWallEntity wall, AABB box, Direction side, float partial) {
        var axis = side.getAxis();
        boolean positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double end = positive ? box.max(axis) : box.min(axis);
        AABB neighbor = box.move(side.getStepX(),0,side.getStepZ()).deflate(.00001);
        return !wall.level().getEntitiesOfClass(IceWallEntity.class,neighbor, other -> {
            if (other == wall || !other.segment() || other.arcStroke() || other.isRemoved() ||
                other.normalAxis() != wall.normalAxis() || other.advanced() != wall.advanced() ||
                !wall.ownerId().equals(other.ownerId())) return false;
            var adjacent = other.getBoundingBox();
            return (positive ? adjacent.min(axis) : adjacent.max(axis)) == end &&
                other.getY() == wall.getY() && other.drawnHeight(partial) + .015 >= wall.drawnHeight(partial) &&
                (axis == Direction.Axis.X ? other.getZ() == wall.getZ() : other.getX() == wall.getX());
        }).isEmpty();
    }

    private static void face(VertexConsumer out, PoseStack.Pose m, AABB box, Vec3 origin,
                             Direction side, int alpha, int light) {
        var axis = side.getAxis();
        boolean positive = side.getAxisDirection() == Direction.AxisDirection.POSITIVE;
        double normal = positive ? box.max(axis) : box.min(axis);
        // A continuous, larger cracked-ice sheet across the protective surface. Thin edges
        // crop the same network of veins instead of repeating a tiled block border.
        double uMin = axis == Direction.Axis.X ? box.minZ : box.minX;
        double uMax = axis == Direction.Axis.X ? box.maxZ : box.maxX;
        double vMin = axis == Direction.Axis.Y ? box.minZ : box.minY;
        double vMax = axis == Direction.Axis.Y ? box.maxZ : box.maxY;
        // The frame (U,V) winds outward for +Z, -X and -Y. Flip for the opposite faces.
        boolean reverse = axis == Direction.Axis.Z ? !positive : positive;

        // Explicit two-block repeats keep the screen/free-standing skin seamless.
        for (int tileU = Mth.floor(uMin / SHEET_TILE); tileU * SHEET_TILE < uMax; tileU++) {
            double anchorU = tileU * SHEET_TILE;
            double u0 = Math.max(uMin,anchorU), u1 = Math.min(uMax,anchorU+SHEET_TILE);
            for (int tileV = Mth.floor(vMin / SHEET_TILE); tileV * SHEET_TILE < vMax; tileV++) {
                double anchorV = tileV * SHEET_TILE;
                double v0 = Math.max(vMin,anchorV), v1 = Math.min(vMax,anchorV+SHEET_TILE);
                for (int i = 0; i < 4; i++) {
                    int index = reverse ? i^1 : i;
                    double u = index == 1 || index == 2 ? u1 : u0;
                    double v = index >= 2 ? v1 : v0;
                    float x = (float)((axis == Direction.Axis.X ? normal : u)-origin.x);
                    float y = (float)((axis == Direction.Axis.Y ? normal : v)-origin.y);
                    float z = (float)((axis == Direction.Axis.Z ? normal :
                        axis == Direction.Axis.X ? u : v)-origin.z);
                    out.vertex(m.pose(),x,y,z).color(255,255,255,alpha)
                        .uv((float)((u-anchorU)/SHEET_TILE),1f-(float)((v-anchorV)/SHEET_TILE))
                        .overlayCoords(OverlayTexture.NO_OVERLAY).uv2(light)
                        .normal(m.normal(),side.getStepX(),side.getStepY(),side.getStepZ()).endVertex();
                }
            }
        }
    }
}
