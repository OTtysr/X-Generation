package dev.xgeneration.iceman.client;

import com.mojang.blaze3d.platform.NativeImage;

/** One cached, opaque ice skin for both player and hand renders; equipment stays on vanilla layers. */
public final class IceAppearance {
    private IceAppearance() {}

    // The light face, mid-blue body and dark stepped seams echo ice and packed ice.
    // Ten opaque base tones, with hard edges in the authored arrays below.
    private static final int[] ICE = {
        0x253D69, 0x3A6096, 0x527AB3, 0x668AC1, 0x779CD2,
        0x8DB0E5, 0xA4C6F4, 0xBDD9FC, 0xD6ECFF, 0xF0F8FF
    };
    private static final String[] CHEST = {
        "98665567", "87655567", "66555556", "65554446",
        "65544456", "65444556", "64445566", "64555566",
        "65555666", "65556667", "65556667", "54445556"
    };
    private static final String[] BACK = {
        "87766567", "77655566", "66555556", "66554446",
        "65544446", "65444456", "64555556", "64555666",
        "65555666", "65556667", "55556667", "54445556"
    };
    private static final String[] ARM = {
        "9876", "8766", "7666", "6655", "6555", "6545",
        "6545", "6555", "6655", "7656", "8656", "6556"
    };
    private static final String[] LEG = {
        "7665", "6665", "6555", "6555", "6545", "6445",
        "6445", "6456", "6556", "7667", "8767", "6556"
    };
    private static final String[] SIDE = {
        "8765", "7665", "6655", "6554", "6544", "6444",
        "6445", "6455", "6555", "6566", "7666", "6555"
    };
    public static boolean recolor(NativeImage image, boolean slim, int stage) {
        int size = image.getWidth();
        if (size < 64 || size % 64 != 0 || image.getHeight() != size) return false;
        if (stage >= IceMorphClient.STAGES) return recolor(image,slim);
        int unit = size / 64;
        // A fully recoloured target is blended into the original skin, including its outer layers.
        try (NativeImage target = new NativeImage(size,size,false)) {
            target.copyFrom(image);
            recolor(target,slim);
            int arm = slim ? 3 : 4;
            float progress = stage / (float)IceMorphClient.STAGES;
            reveal(image,target,unit,0,0,8,8,8,3,progress);
            reveal(image,target,unit,32,0,8,8,8,3,progress);
            reveal(image,target,unit,16,16,8,12,4,2,progress);
            reveal(image,target,unit,16,32,8,12,4,2,progress);
            reveal(image,target,unit,40,16,arm,12,4,0,progress);
            reveal(image,target,unit,40,32,arm,12,4,0,progress);
            reveal(image,target,unit,32,48,arm,12,4,0,progress);
            reveal(image,target,unit,48,48,arm,12,4,0,progress);
            reveal(image,target,unit,0,16,4,12,4,1,progress);
            reveal(image,target,unit,0,32,4,12,4,1,progress);
            reveal(image,target,unit,16,48,4,12,4,1,progress);
            reveal(image,target,unit,0,48,4,12,4,1,progress);
        }
        return true;
    }

    private static void reveal(NativeImage skin,NativeImage ice,int n,int u,int v,int w,int h,int d,
                               int part,float progress) {
        int[][] faces = {{u+d,v,w,d},{u+d+w,v,w,d},{u,v+d,d,h},{u+d,v+d,w,h},
                         {u+d+w,v+d,d,h},{u+2*d+w,v+d,w,h}};
        for (int face=0;face<6;face++) {
            int[] f=faces[face];
            for (int y=0;y<f[3];y++) for (int x=0;x<f[2];x++) {
                float height=face==0?1:face==1?0:1-y/(float)(h-1);
                float slant=(((x*3+y+part*2)%7)-3)*.009f;
                float onset=switch (part) {
                    case 0 -> .025f + .43f*height; // fingers to shoulders
                    case 1 -> .16f + .40f*height; // boots to hips
                    case 2 -> .42f + .24f*height; // waist to chest
                    default -> .66f + .23f*height; // jaw to crown
                };
                float blend=Math.max(0,Math.min(1,(progress-onset-slant)/.113f));
                if (blend == 0) continue;
                for (int dy=0;dy<n;dy++) for (int dx=0;dx<n;dx++) {
                    int px=(f[0]+x)*n+dx, py=(f[1]+y)*n+dy;
                    int a=skin.getPixelRGBA(px,py), b=ice.getPixelRGBA(px,py);
                    // Removed clothing layers fade in alpha without flashing black.
                    int alpha=Math.round((a>>>24)*(1-blend)+(b>>>24)*blend);
                    float tint=(b>>>24)==0?0:blend;
                    int pixel=alpha<<24;
                    for (int shift=0;shift<24;shift+=8)
                        pixel|=Math.round(((a>>>shift)&255)*(1-tint)+((b>>>shift)&255)*tint)<<shift;
                    skin.setPixelRGBA(px,py,pixel);
                }
            }
        }
    }

    public static boolean recolor(NativeImage image, boolean slim) {
        int size = image.getWidth();
        if (size < 64 || size % 64 != 0 || image.getHeight() != size) return false;
        int n = size / 64;
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            // Retain the player's face and hat/hair alpha, not the jacket or sleeve silhouettes.
            int pixel = y < 16*n ? head(image.getPixelRGBA(x,y), x/n, y/n) : 0;
            image.setPixelRGBA(x, y, pixel);
        }
        cube(image, n, 16, 16, 8, CHEST, BACK, false);
        cube(image, n, 40, 16, slim ? 3 : 4, ARM, SIDE, false);
        cube(image, n, 32, 48, slim ? 3 : 4, ARM, SIDE, true);
        cube(image, n, 0, 16, 4, LEG, SIDE, false);
        cube(image, n, 16, 48, 4, LEG, SIDE, true);
        return true;
    }

    private static int head(int src, int u, int v) {
        if ((src >>> 24) == 0) return 0;
        int luma = ((src & 255)*54 + ((src >>> 8) & 255)*183 + ((src >>> 16) & 255)*19) >> 8;
        int x = u & 7;
        boolean face = (u & 31) >= 8 && (u & 31) < 16 && v >= 8;
        // Keep facial contrast. Place the diagonal glint only on the crown and sides.
        // Keep facial features graded by original luminance; only add a shallow
        // square glint on the non-face planes so hair and transparent overlays survive.
        int row = v & 7;
        int light = face ? 0 : (v < 8 ? 10 : 0) + (x <= 1 && row <= 2 ? 16 : x <= 3 && row == 0 ? 8 : 0);
        int tone = Math.min(255, luma + light);
        int low = Math.min(8, tone * 9 / 255);
        int mix = tone * 9 - low * 255;
        int rgb = 0;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (ICE[low] >>> shift) & 255, b = (ICE[low+1] >>> shift) & 255;
            rgb |= (a + (b-a)*mix/255) << shift;
        }
        return abgr(rgb, src >>> 24);
    }

    // All body parts use 4-deep, 12-tall vanilla UV boxes. Slim arms use 3-wide caps and faces.
    private static void cube(NativeImage image, int n, int u, int v, int width,
                             String[] front, String[] back, boolean left) {
        for (int y = 0; y < 12; y++) {
            for (int x = 0; x < width; x++) {
                int col = left ? width-1-x : x;
                if (width == 3 && col == 2) col = 3;
                dot(image, n, u+4+x, v+4+y, crackTone(front, col, y));
                dot(image, n, u+8+width+x, v+4+y, crackTone(back, col, y));
                if (y < 4) {
                    dot(image, n, u+4+x, v+y, y < 1 || (col+y)%5 == 1 ? 8 : 6);
                    dot(image, n, u+4+width+x, v+y, y == 0 ? 4 : 3);
                }
            }
            for (int x = 0; x < 4; x++) {
                dot(image, n, u+x, v+4+y, Math.max(0,crackTone(SIDE, x, y)-(left ? 1 : 0)));
                dot(image, n, u+4+width+x, v+4+y, Math.max(0,crackTone(SIDE, 3-x, y)-(left ? 0 : 1)));
            }
        }
    }

    // A few deliberately placed one-pixel seams; leave most facets unbroken.
    private static int crackTone(String[] face, int x, int y) {
        int base = face[y].charAt(x) - '0';
        int seam = -1;
        if (face == CHEST && y >= 3 && y <= 7) seam = y <= 4 ? 6 : y <= 6 ? 5 : 4;
        if (face == BACK && y >= 4 && y <= 7) seam = y <= 5 ? 2 : 3;
        if (face == ARM && y >= 5 && y <= 7) seam = y <= 6 ? 1 : 2;
        if (face == LEG && y >= 7 && y <= 9) seam = y <= 8 ? 1 : 2;
        if (face == SIDE && y >= 7 && y <= 8) seam = 2;
        if (x == seam) return Math.max(2, base - 2);
        if (seam >= 0 && x == seam + 1 && ((y & 1) == 0)) return Math.min(8, base + 2);
        return base;
    }
    private static void dot(NativeImage image, int n, int u, int v, int tone) {
        int pixel = abgr(ICE[tone], 255);
        for (int y = v*n; y < (v+1)*n; y++) for (int x = u*n; x < (u+1)*n; x++)
            image.setPixelRGBA(x, y, pixel);
    }

    private static int abgr(int rgb, int alpha) {
        return (alpha << 24) | ((rgb & 255) << 16) | (rgb & 0xff00) | (rgb >>> 16);
    }
}
