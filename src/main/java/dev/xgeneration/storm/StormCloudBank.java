package dev.xgeneration.storm;

/** Shared geometry so server-side bolt origins sit on the visible bottom of a real cloud cell. */
final class StormCloudBank {
    private StormCloudBank() {}
    static final int CELL=12, COLS=13, ROWS=11;
    private static final String[] BANK={
            "    11       ",
            "   1121  11  ",
            " 11222211211 ",
            "112223222221 ",
            " 122333322211",
            "112233332221 ",
            " 122233322211",
            " 12222322221 ",
            "  112222221  ",
            "11  12211 11 ",
            "    11       "
    };

    static int depth(int x,int z) {
        if (z<0 || z>=BANK.length || x<0 || x>=BANK[z].length()) return 0;
        char tile=BANK[z].charAt(x);
        return tile==' ' ? 0 : tile-'0';
    }

    static double bottomOffset(double dx,double dz) {
        int x=(int)Math.floor(dx/CELL+COLS*.5), z=(int)Math.floor(dz/CELL+ROWS*.5);
        int layers=depth(x,z);
        return layers>0 ? 6.7-2*layers : Double.NaN;
    }
}
