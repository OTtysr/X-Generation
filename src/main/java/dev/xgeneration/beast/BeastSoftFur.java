package dev.xgeneration.beast;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.xgeneration.XGeneration;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;

/** One draw context per player render. All lock coordinates use current bone-local model pixels. */
public final class BeastSoftFur {
    private static final RenderType TYPE = RenderType.entityCutoutNoCull(
            XGeneration.id("textures/entity/beast/soft_fur.png"));
    private static final RenderType GRAY_TYPE=RenderType.entityCutoutNoCull(XGeneration.id("textures/entity/beast/gray_soft_fur.png"));
    private final boolean gray;
    boolean gray(){return gray;}
    private final PoseStack pose;
    private final MultiBufferSource buffers;
    private final int light, overlay, segments;
    private final float time, motion, lift, turn;

    public BeastSoftFur(PoseStack pose, MultiBufferSource buffers, int light, int overlay,
                        AbstractClientPlayer player, float partial) {
        this.pose = pose;
        this.gray=Beast.gray(player);
        this.buffers = buffers;
        this.light = light;
        this.overlay = overlay;
        double distance = Minecraft.getInstance().gameRenderer.getMainCamera()
                .getPosition().distanceToSqr(player.position());
        segments = distance < 144 ? 4 : distance < 576 ? 2 : distance < 1600 ? 1 : 0;
        time = player.tickCount + partial + (player.getId() & 127) * 0.31f;
        motion = Mth.clamp(player.walkAnimation.speed(partial), 0f, 1f);
        lift = Mth.clamp((float)(player.getY() - player.yo), -0.6f, 0.6f);
        turn = Mth.clamp(Mth.wrapDegrees(player.yHeadRot - player.yHeadRotO) / 50f, -1f, 1f);
    }

    /** 0..3 navy, 4..7 blue. Direction is root-to-tip displacement; bend is midspan lift. */
    public void lock(int tile, float x, float y, float z, float dx, float dy, float dz,
                     float nx, float ny, float nz, float width, float bend, int seed) {
        if (segments == 0 || width <= 0) return;
        if (!gray) {
            // A low, swept pile instead of standing ribbons. Vary trim lengths between
            // neighbouring locks to break up repeated boundaries on the mesh.
            float jitter=((seed*73&127)/127f)-.5f;
            boolean head=tile<4;
            boolean shoulder=!head&&y<2.55f;
            float normal=dx*nx+dy*ny+dz*nz;
            float trim=(head?.83f:shoulder?.87f:.73f)+jitter*.24f;
            float rise=(head?.38f:shoulder?.52f:.36f);
            dx=(dx-normal*nx)*trim+normal*nx*rise;
            dy=(dy-normal*ny)*trim+normal*ny*rise;
            dz=(dz-normal*nz)*trim+normal*nz*rise;
            if(head&&ny<=0f&&y<-6.1f) {
                dy*=.60f;
                dz+=.52f;
            }
            width*=head?.92f:.86f;
            bend*=head?.51f:.57f;
            if (shoulder&&segments>=2) {
                // A shorter under-lock starts slightly across the grain, rather than
                // directly behind the main card, and shares the same embedded root plane.
                float offset=jitter*.70f+.27f;
                drawLock(tile,x+(ny*dz-nz*dy)*offset*.48f,
                        y+(nz*dx-nx*dz)*offset*.48f,z+(nx*dy-ny*dx)*offset*.48f,
                        dx*.68f,dy*.76f,dz*.68f,nx,ny,nz,width*.58f,bend*.66f,seed+241);
            }
        }
        drawLock(tile,x,y,z,dx,dy,dz,nx,ny,nz,width,bend,seed);
    }

    private void drawLock(int tile,float x,float y,float z,float dx,float dy,float dz,
                          float nx,float ny,float nz,float width,float bend,int seed) {
        float len = Mth.sqrt(dx*dx + dy*dy + dz*dz);
        float n = Mth.sqrt(nx*nx + ny*ny + nz*nz);
        if (len < 0.001f || n < 0.001f) return;
        nx /= n; ny /= n; nz /= n;
        float ax = ny*dz - nz*dy, ay = nz*dx - nx*dz, az = nx*dy - ny*dx;
        float span = Mth.sqrt(ax*ax + ay*ay + az*az);
        if (span < 0.001f) {
            // Radial tufts have no unique tangent: use a stable perpendicular.
            if (Math.abs(ny) < 0.9f) { ax = nz; ay = 0; az = -nx; }
            else { ax = 0; ay = -nz; az = ny; }
            span = Mth.sqrt(ax*ax + ay*ay + az*az);
        }
        ax /= span; ay /= span; az /= span;
        float phase = (seed & 255) * 2.39996f;
        float sway = len * (0.023f * Mth.sin(time*0.106f + phase)
                + motion*0.073f * Mth.sin(time*0.51f + phase*0.13f)
                - (tile < 4 ? 0.10f*turn : 0f));
        float flutter = len * (0.012f + 0.034f*motion) * Mth.cos(time*0.28f + phase);
        if(!gray) { sway*=.72f; flutter*=.69f; }
        // Inset half a texel to isolate each 32px tile.
        float u = ((tile & 3)*32 + 0.5f)/128f, v = ((tile & 4)*8 + 0.5f)/64f;
        float u1 = u + 31f/128f;
        PoseStack.Pose frame = pose.last();
        VertexConsumer out = buffers.getBuffer(gray?GRAY_TYPE:TYPE);
        float px = x, py = y, pz = z, pw = width*0.5f, pv = v;
        for (int i = 1; i <= segments; i++) {
            float t = (float)i/segments;
            // Fixed root, compliant tips. The mask supplies fine individual filament ends.
            float bow = 4f*bend*t*(1f-t) + flutter*t*t;
            float drift = sway*t*t;
            float qx = x + dx*t + nx*bow + ax*drift;
            float qy = y + dy*t + ny*bow + ay*drift + 0.13f*len*lift*t*t;
            float qz = z + dz*t + nz*bow + az*drift;
            float qw = width*0.5f*(1f - 0.48f*t*t), qv = v + t*31f/64f;
            vertex(out, frame, px-ax*pw, py-ay*pw, pz-az*pw, u, pv, nx,ny,nz);
            vertex(out, frame, qx-ax*qw, qy-ay*qw, qz-az*qw, u, qv, nx,ny,nz);
            vertex(out, frame, qx+ax*qw, qy+ay*qw, qz+az*qw, u1,qv, nx,ny,nz);
            vertex(out, frame, px+ax*pw, py+ay*pw, pz+az*pw, u1,pv, nx,ny,nz);
            px = qx; py = qy; pz = qz; pw = qw; pv = qv;
        }
    }

    private void vertex(VertexConsumer out, PoseStack.Pose frame, float x, float y, float z,
                        float u, float v, float nx, float ny, float nz) {
        out.vertex(frame.pose(), x/16f, y/16f, z/16f).color(gray?255:215,gray?255:229,gray?255:244,255).uv(u,v)
                .overlayCoords(overlay).uv2(light).normal(frame.normal(), nx,ny,nz).endVertex();
    }
}
