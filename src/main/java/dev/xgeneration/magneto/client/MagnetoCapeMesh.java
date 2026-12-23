package dev.xgeneration.magneto.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.model.geom.ModelPart;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A light, texture-preserving cloth tessellation of the authored cape.
 *
 * <p>Capture is performed once when baking each suit (not each frame). ModelPart's
 * own renderer supplies the actual cube/child rotations, UV winding, front/back
 * textures and original normals. The root cape pose is intentionally excluded;
 * callers apply the body, artwork and cape transforms before invoking render.</p>
 *
 * <p>Coordinates are model pixels, y down and +z behind the wearer. Every face,
 * including its thin edge and lining, uses the same continuous deformation on the
 * same local coordinates. Coincident points are also interned in the mesh to
 * guarantee identical deformed vertices at shared joins.</p>
 */
public final class MagnetoCapeMesh {
    private static final float PATCH_SIZE = 1.9f;
    private static final int MAX_PATCHES = 24;
    private static final float D = .04f;
    private static final float EPSILON = .0001f;

    private record Point(float x, float y, float z) {}
    private record Key(int x, int y, int z) {
        Key(float x, float y, float z) {
            this(Math.round(x * 10000f), Math.round(y * 10000f), Math.round(z * 10000f));
        }
    }
    private record CaptureVertex(float x, float y, float z, float u, float v,
                                 float nx, float ny, float nz) {}
    private record SurfaceVertex(int point, float u, float v, float nx, float ny, float nz) {}

    private final Point[] points;
    /** Four consecutive entries per quad, preserving ModelPart's original winding. */
    private final SurfaceVertex[] surface;
    private final float minX, maxX, minY, maxY;
    /** Scratch buffers are reused on the client render thread, also for the glint pass. */
    private final float[] warped, cofactor;
    private final float[] sample = new float[3];

    private MagnetoCapeMesh(Point[] points, SurfaceVertex[] surface,
                            float minX, float maxX, float minY, float maxY) {
        this.points = points;
        this.surface = surface;
        this.minX = minX;
        this.maxX = maxX;
        this.minY = minY;
        this.maxY = maxY;
        this.warped = new float[points.length * 3];
        this.cofactor = new float[points.length * 9];
    }

    public int quadCount() { return surface.length / 4; }
    public int pointCount() { return points.length; }
    public float minX() { return minX; }
    public float maxX() { return maxX; }
    public float minY() { return minY; }
    public float maxY() { return maxY; }

    /** Collect all of a baked ModelPart's cape faces in its own unposed local frame. */
    public static MagnetoCapeMesh capture(ModelPart cape) {
        Capture sink = new Capture();
        float x = cape.x, y = cape.y, z = cape.z;
        float rx = cape.xRot, ry = cape.yRot, rz = cape.zRot;
        float sx = cape.xScale, sy = cape.yScale, sz = cape.zScale;
        boolean visible = cape.visible, skipDraw = cape.skipDraw;
        try {
            cape.setPos(0f, 0f, 0f);
            cape.setRotation(0f, 0f, 0f);
            cape.xScale = cape.yScale = cape.zScale = 1f;
            cape.visible = true;
            cape.skipDraw = false;
            cape.render(new PoseStack(), sink, 0, 0, 1f, 1f, 1f, 1f);
        } finally {
            cape.setPos(x, y, z);
            cape.setRotation(rx, ry, rz);
            cape.xScale = sx; cape.yScale = sy; cape.zScale = sz;
            cape.visible = visible;
            cape.skipDraw = skipDraw;
        }
        if (sink.vertices.isEmpty() || sink.vertices.size() % 4 != 0)
            throw new IllegalArgumentException("Missing or malformed cape ModelPart quads");

        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
        for (CaptureVertex v : sink.vertices) {
            if (!finite(v)) throw new IllegalArgumentException("Non-finite cape vertex");
            minX = Math.min(minX, v.x); maxX = Math.max(maxX, v.x);
            minY = Math.min(minY, v.y); maxY = Math.max(maxY, v.y);
        }
        if (maxX - minX <= EPSILON || maxY - minY <= EPSILON)
            throw new IllegalArgumentException("Collapsed cape dimensions");

        List<Point> points = new ArrayList<>();
        Map<Key, Integer> known = new HashMap<>();
        List<SurfaceVertex> result = new ArrayList<>();

        for (int i = 0; i < sink.vertices.size(); i += 4) {
            CaptureVertex a = sink.vertices.get(i), b = sink.vertices.get(i + 1);
            CaptureVertex c = sink.vertices.get(i + 2), d = sink.vertices.get(i + 3);
            float width = Math.max(distance(a,b), distance(d,c));
            float height = Math.max(distance(a,d), distance(b,c));
            // A resource may contain zero-thickness decoration. Keep its real surfaces,
            // but don't generate degenerate subdivisions on zero-area side faces.
            if (width < EPSILON || height < EPSILON) continue;
            int cols = divisions(width), rows = divisions(height);
            int stride = cols + 1;
            SurfaceVertex[] grid = new SurfaceVertex[(cols + 1) * (rows + 1)];
            for (int j = 0; j <= rows; j++) {
                for (int k = 0; k <= cols; k++) {
                    CaptureVertex v = bilinear(a, b, c, d, k/(float)cols, j/(float)rows);
                    Key key = new Key(v.x,v.y,v.z);
                    int p = known.computeIfAbsent(key, q -> {
                        points.add(new Point(v.x,v.y,v.z));
                        return points.size() - 1;
                    });
                    grid[j*stride+k] = new SurfaceVertex(p,v.u,v.v,v.nx,v.ny,v.nz);
                }
            }
            for (int j = 0; j < rows; j++) {
                for (int k = 0; k < cols; k++) {
                    result.add(grid[j*stride+k]);
                    result.add(grid[j*stride+k+1]);
                    result.add(grid[(j+1)*stride+k+1]);
                    result.add(grid[(j+1)*stride+k]);
                }
            }
        }
        if (result.isEmpty()) throw new IllegalArgumentException("No renderable cape faces");
        return new MagnetoCapeMesh(points.toArray(Point[]::new), result.toArray(SurfaceVertex[]::new),
                                    minX,maxX,minY,maxY);
    }

    private static boolean finite(CaptureVertex v) {
        return Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z)
                && Float.isFinite(v.u) && Float.isFinite(v.v)
                && Float.isFinite(v.nx) && Float.isFinite(v.ny) && Float.isFinite(v.nz);
    }

    private static int divisions(float length) {
        return Math.max(1, Math.min(MAX_PATCHES, (int)Math.ceil(length / PATCH_SIZE)));
    }

    private static float distance(CaptureVertex a,CaptureVertex b) {
        float x = a.x-b.x, y = a.y-b.y, z = a.z-b.z;
        return (float)Math.sqrt(x*x+y*y+z*z);
    }

    private static float mix(float a,float b,float t) {
        if (t == 0f) return a;
        if (t == 1f) return b;
        return a + (b-a)*t;
    }

    private static float bilinear(float a,float b,float c,float d,float s,float t) {
        return mix(mix(a,b,s),mix(d,c,s),t);
    }

    private static CaptureVertex bilinear(CaptureVertex a,CaptureVertex b,CaptureVertex c,
                                           CaptureVertex d,float s,float t) {
        return new CaptureVertex(
                bilinear(a.x,b.x,c.x,d.x,s,t),bilinear(a.y,b.y,c.y,d.y,s,t),
                bilinear(a.z,b.z,c.z,d.z,s,t),
                bilinear(a.u,b.u,c.u,d.u,s,t),bilinear(a.v,b.v,c.v,d.v,s,t),
                bilinear(a.nx,b.nx,c.nx,d.nx,s,t),bilinear(a.ny,b.ny,c.ny,d.ny,s,t),
                bilinear(a.nz,b.nz,c.nz,d.nz,s,t));
    }

    private static float unit(float f) { return Math.min(1f,Math.max(0f,f)); }

    private void deform(MagnetoCapeMotion.State state,float x,float y,float z,float[] dest) {
        float u = unit((x-minX)/(maxX-minX)), v = unit((y-minY)/(maxY-minY));
        MagnetoCapeMotion.deform(state,x,y,z,u,v,dest);
    }

    private void calculateWarp(MagnetoCapeMotion.State state) {
        // Update deformed positions once per unique point. Normals use the inverse
        // transpose differential of the shared cloth warp, so the finer patches
        // shade continuously instead of looking like a row of separate hard plates.
        for (int i = 0; i < points.length; i++) {
            Point p = points[i];
            deform(state,p.x,p.y,p.z,sample);
            float x = sample[0], y = sample[1], z = sample[2];
            int j = i*3;
            warped[j] = x; warped[j+1] = y; warped[j+2] = z;

            // One-sided steps at the true mesh boundary keep normalized fractions
            // inside [0,1] (in particular the anchored shoulder v=0).
            float dx = p.x + D <= maxX ? D : -D;
            float dy = p.y + D <= maxY ? D : -D;
            deform(state,p.x+dx,p.y,p.z,sample);
            float ax = (sample[0]-x)/dx, ay = (sample[1]-y)/dx, az = (sample[2]-z)/dx;
            deform(state,p.x,p.y+dy,p.z,sample);
            float bx = (sample[0]-x)/dy, by = (sample[1]-y)/dy, bz = (sample[2]-z)/dy;
            deform(state,p.x,p.y,p.z+D,sample);
            float cx = (sample[0]-x)/D, cy = (sample[1]-y)/D, cz = (sample[2]-z)/D;

            int k = i*9;
            // J cofactor columns: B×C, C×A, A×B; normalization removes det scaling.
            cofactor[k] = by*cz-bz*cy; cofactor[k+1] = bz*cx-bx*cz; cofactor[k+2] = bx*cy-by*cx;
            cofactor[k+3] = cy*az-cz*ay; cofactor[k+4] = cz*ax-cx*az; cofactor[k+5] = cx*ay-cy*ax;
            cofactor[k+6] = ay*bz-az*by; cofactor[k+7] = az*bx-ax*bz; cofactor[k+8] = ax*by-ay*bx;
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) {
                warped[j] = p.x; warped[j+1] = p.y; warped[j+2] = p.z;
            }
        }
    }

    /**
     * Submit exactly the same format and packed light/overlay as vanilla armor.
     * No custom shader, framebuffer, texture resampling or global render state.
     */
    public void render(PoseStack pose, VertexConsumer out, int light, int overlay,
                       float red,float green,float blue,float alpha, MagnetoCapeMotion.State state) {
        if (state == null) state = MagnetoCapeMotion.State.REST;
        calculateWarp(state);
        var transform = pose.last();
        for (SurfaceVertex s : surface) {
            int p = s.point*3, k = s.point*9;
            float nx = cofactor[k]*s.nx + cofactor[k+3]*s.ny + cofactor[k+6]*s.nz;
            float ny = cofactor[k+1]*s.nx + cofactor[k+4]*s.ny + cofactor[k+7]*s.nz;
            float nz = cofactor[k+2]*s.nx + cofactor[k+5]*s.ny + cofactor[k+8]*s.nz;
            float length = (float)Math.sqrt(nx*nx+ny*ny+nz*nz);
            if (!Float.isFinite(length) || length < EPSILON) {
                nx = s.nx; ny = s.ny; nz = s.nz;
            } else {
                nx /= length; ny /= length; nz /= length;
            }
            out.vertex(transform.pose(),warped[p]/16f,warped[p+1]/16f,warped[p+2]/16f)
                .color(red,green,blue,alpha).uv(s.u,s.v)
                .overlayCoords(overlay).uv2(light)
                .normal(transform.normal(),nx,ny,nz).endVertex();
        }
    }

    /** ModelPart's ordinary emitted vertices are already UV normalized. */
    private static final class Capture implements VertexConsumer {
        private final List<CaptureVertex> vertices = new ArrayList<>();
        private float x,y,z,u,v,nx,ny,nz;

        @Override public VertexConsumer vertex(double x,double y,double z) {
            this.x = (float)(x*16.0); this.y = (float)(y*16.0); this.z = (float)(z*16.0);
            return this;
        }
        @Override public VertexConsumer uv(float u,float v) { this.u=u; this.v=v; return this; }
        @Override public VertexConsumer normal(float x,float y,float z) {
            nx=x;ny=y;nz=z;return this;
        }
        @Override public VertexConsumer color(int r,int g,int b,int a) { return this; }
        @Override public VertexConsumer overlayCoords(int u,int v) { return this; }
        @Override public VertexConsumer uv2(int u,int v) { return this; }
        @Override public void defaultColor(int r,int g,int b,int a) {}
        @Override public void unsetDefaultColor() {}
        @Override public void endVertex() { vertices.add(new CaptureVertex(x,y,z,u,v,nx,ny,nz)); }
    }
}

