package dev.xgeneration.storm.client;

import dev.xgeneration.client.PalladiumCapeCompat.Motion;
import org.joml.Vector3f;
import java.util.Arrays;

/** Deterministic cloth geometry regression using sampled-pose shapes, not a live addon instance. */
public final class StormCapeCompatChecks {
    private static int checks;
    private static void check(boolean value, String message) {
        checks++;
        if (!value) throw new AssertionError(message);
    }
    private static Vector3f[] grid(int nx, int ny, int side) {
        Vector3f[] out=new Vector3f[(nx+1)*(ny+1)];
        for(int j=0;j<=ny;j++)for(int i=0;i<=nx;i++){
            float u=(float)i/nx,t=(float)j/ny;
            float x=side==0?(u*2-1)*(.24f+.14f*t):side*(.15f+.40f*(1-u)+.12f*t);
            float y=(side==0?0:.10f*(1-u))+1.25f*t;
            out[j*(nx+1)+i]=new Vector3f(x,y,.17f+.20f*t);
        }
        return out;
    }
    private static Motion motion(float bend,float sway,float clearance,float flare) {
        float[] pitch=new float[12], side=new float[12];
        Arrays.fill(pitch,bend); Arrays.fill(side,sway);
        return new Motion(pitch,side,.3f,clearance,flare,flare);
    }
    public static void main(String[] args) {
        for(int side : new int[]{-1,0,1}) {
            int nx=side==0?6:4,ny=8;
            var rest=grid(nx,ny,side);
            var absent=grid(nx,ny,side);
            StormSuitClient.deformCapeRows(absent,nx,ny,side,false,0,null);
            for(int i=0;i<rest.length;i++)check(rest[i].equals(absent[i]),"absent fallback");
            var invalid=grid(nx,ny,side);
            StormSuitClient.deformCapeRows(invalid,nx,ny,side,false,0,motion(Float.NaN,0,1,0));
            for(int i=0;i<rest.length;i++)check(rest[i].equals(invalid[i]),"invalid fallback");
            for(boolean flight:new boolean[]{false,true})for(float bend:new float[]{0,.4f,1.4f})for(float wall:new float[]{.05f,.4f,1.65f}){
                var moved=grid(nx,ny,side);
                StormSuitClient.deformCapeRows(moved,nx,ny,side,flight,flight?.65f:0,motion(bend,.35f,wall,.4f));
                for(int i=0;i<=nx;i++)check(moved[i].equals(rest[i]),"unchanged attachment");
                for(int j=1;j<=ny;j++)for(int i=0;i<=nx;i++){
                    Vector3f v=moved[j*(nx+1)+i],a=moved[i];
                    check(Float.isFinite(v.x)&&Float.isFinite(v.y)&&Float.isFinite(v.z),"finite");
                    check(v.z>=a.z-1e-5f&&v.z<=a.z+wall+1e-5f,"wall clearance");
                    check(side==0||side*v.x>0,"wing not crossing body");
                    check(v.y>=moved[(j-1)*(nx+1)+i].y,"rows never turn backwards");
                }
            }
            var loose=grid(nx,ny,side); var tight=grid(nx,ny,side);
            StormSuitClient.deformCapeRows(loose,nx,ny,side,false,0,motion(1.3f,0,1.65f,0));
            StormSuitClient.deformCapeRows(tight,nx,ny,side,false,0,motion(.1f,0,1.65f,0));
            check(loose[loose.length-1].z>tight[tight.length-1].z+.1f,"external pitch changes hem");
        }
        System.out.println("Storm cape compatibility: "+checks+" assertions passed");
    }
}