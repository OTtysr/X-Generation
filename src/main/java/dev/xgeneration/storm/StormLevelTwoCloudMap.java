package dev.xgeneration.storm;

import java.io.IOException;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The pinned 1.20.1 vanilla cloud silhouette and the same world-space cell transform as LevelRenderer. */
public final class StormLevelTwoCloudMap {
    public static final int FACE=256, DRIFT_TICKS=102400;
    public static final double CELL=12d, Z_OFFSET=.33f*12d, BASE_Y=192.33d, HEIGHT=4d;
    private static final byte[] OCCUPIED=readMask();

    private StormLevelTwoCloudMap() {}

    private static byte[] readMask() {
        // A single occupancy bit per cell, no client texture/rendering dependency on dedicated servers.
        try (var in=StormLevelTwoCloudMap.class.getResourceAsStream(
                "/assets/xgeneration/storm/vanilla_cloud_mask_1_20_1.bin")) {
            if (in==null) return new byte[0];
            byte[] data=in.readNBytes(FACE*FACE/8+1);
            return data.length==FACE*FACE/8 ? data : new byte[0];
        } catch (IOException e) {
            return new byte[0];
        }
    }

    public static int nativeTicks(long gameTime) { return Math.floorMod(gameTime,DRIFT_TICKS); }

    public static double drift(long gameTime,float partial) {
        return (nativeTicks(gameTime)+partial)*.03f;
    }

    public static boolean opaque(int tileX,int tileZ) {
        if (OCCUPIED.length==0) return false;
        int bit=Math.floorMod(tileZ,FACE)*FACE+Math.floorMod(tileX,FACE);
        return (OCCUPIED[bit>>>3]&(1<<(bit&7)))!=0;
    }

    public static int tileX(double worldX,double drift) { return Mth.floor((worldX+drift)/CELL); }

    public static int tileZ(double worldZ) { return Mth.floor((worldZ+Z_OFFSET)/CELL); }

    public static double lowerX(int x,double drift) { return x*CELL-drift; }

    public static double lowerZ(int z) { return z*CELL-Z_OFFSET; }

    public static Vec3 center(int x,int z,double drift) {
        return new Vec3(lowerX(x,drift)+CELL*.5,BASE_Y+HEIGHT*.5,lowerZ(z)+CELL*.5);
    }
}
