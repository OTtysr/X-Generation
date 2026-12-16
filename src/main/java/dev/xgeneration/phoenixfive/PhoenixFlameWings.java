package dev.xgeneration.phoenixfive;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/** The supplied left-wing contour and fire filaments mapped to a banked, animated surface. */
final class PhoenixFlameWings {
    private static final int U = 24, V = 25;
    private static final double ROOT_U = 13.0 / 425.0, ROOT_V = 108.0 / 428.0;
    private static final Vec3 DOWN = new Vec3(0,-.10,0);

    private PhoenixFlameWings() {}

    static void draw(VertexConsumer body, VertexConsumer glow, Matrix4f mat, Matrix3f norm,
                     Vec3 root, Vec3 outward, Vec3 back, Vec3 camera, float time,
                     boolean wrath, boolean dark, boolean localBack, float sidePhase) {
        double distance = root.distanceToSqr(camera);
        if (distance > 64.0*64.0) return;
        double size = wrath ? 1 : .87;
        double phase = time*.205 + sidePhase;
        int us = distance > 32*32 ? 14 : U, vs = distance > 32*32 ? 14 : V;
        float gain = localBack ? .90f : 1f;
        Vec3[][] pts = new Vec3[us+1][vs+1];
        for (int i=0;i<=us;i++) for (int j=0;j<=vs;j++) {
            pts[i][j]=surface(root,outward,back,i/(double)us,j/(double)vs,phase,size);
        }
        Vec3 behind=back.scale(.22*size).add(DOWN.scale(size));
        for(int i=0;i<us;i++){
            float ur=uv(1-i/(float)us), ul=uv(1-(i+1)/(float)us);
            for(int j=0;j<vs;j++){
                Vec3 a=pts[i][j], b=pts[i+1][j], c=pts[i+1][j+1], d=pts[i][j+1];
                float near=Mth.clamp(((float)a.add(b).add(c).add(d).scale(.25).distanceToSqr(camera)-.48f)/1.1f,0,1);
                if(near < .01f) continue;
                float vt=uv(j/(float)vs), vb=uv((j+1)/(float)vs);
                float alpha=gain*near;
                // A copper-toned volume behind the central bright sheet, not a camera-facing decal.
                if (j >= vs*.24 && j <= vs*.89) {
                    PhoenixFiveVfx.quadTex(body,mat,norm,a.add(behind),b.add(behind),c.add(behind),d.add(behind),
                        ur,vt,ul,vb,1f,.51f,.30f,alpha*.36f);
                }
                PhoenixFiveVfx.quadTex(glow,mat,norm,a,b,c,d,ur,vt,ul,vb,1f,dark?.97f:1f,dark?.88f:1f,alpha);
            }
        }
    }

    private static float uv(float a) {return (.5f+511*a)/512f;}

    private static Vec3 surface(Vec3 root,Vec3 out,Vec3 back,double u,double v,double phase,double size) {
        // The left wing was cropped from x=0..361, y=115..543. Horizontal ranges and the curled
        // hook are directly present in the UV alpha; only the depth and flame motion are synthetic.
        double freeEdge = Mth.clamp((v-.08)/.55,0,1);
        double tailMotion = freeEdge*u*(.115*Math.sin(phase-u*7+v*2.4)+.07*Math.sin(phase*1.41-v*8));
        double depth = .12 + 1.05*u*u + .46*u*Math.sin(v*Math.PI)
            + .18*u*freeEdge*Math.sin(phase-u*3.5+v*8);
        double x = (u-ROOT_U)*(4.89*425/361) + tailMotion*.29;
        double y = (ROOT_V-v)*5.41 + tailMotion;
        return root.add(out.scale(x*size)).add(0,y*size,0).add(back.scale(depth*size));
    }
}
