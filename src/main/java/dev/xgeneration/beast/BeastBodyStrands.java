package dev.xgeneration.beast;

/** Local model pixels. Each root is embedded in its own animated muscle or calf. */
final class BeastBodyStrands {
    private BeastBodyStrands() {}

    // Fitted surface offsets at selected rows for the .78 bare muscle form.
    // Torso: height, front, rear, change along the front to the next tuft tip.
    private static final float[][] CHEST = {
        {.45f,.21f,.09f,.44f}, {1.78f,.63f,.28f,.12f}, {3.05f,.69f,.30f,-.32f},
        {4.50f,.31f,.24f,-.04f}, {5.87f,.21f,.15f,-.08f}
    };
    // Arm: height, outside, front, rear, outward slope over one lock.
    private static final float[][] ARM = {
        {-1.33f,.29f,.24f,.21f,.32f}, {-.12f,.56f,.46f,.41f,-.13f},
        {1.18f,.40f,.42f,.35f,.01f}, {2.48f,.36f,.46f,.36f,-.20f},
        {4.12f,.14f,.14f,.17f,.20f}, {5.47f,.31f,.29f,.26f,-.07f},
        {6.88f,.21f,.20f,.18f,-.16f}, {8.15f,.07f,.07f,.06f,-.03f}
    };

    // Deterministic variation keeps roots still when the camera or frame rate changes.
    private static float variation(int seed) {
        int h=seed*0x9e3779b9;
        return ((h^(h>>>16))&255)/255f-.5f;
    }

    static void torso(BeastSoftFur fur,boolean openCoat) {
        for(int face=-1;face<=1;face+=2) for(int row=0;row<CHEST.length;row++) {
            float[] r=CHEST[row];
            for(int col=0;col<8;col++) {
                if(openCoat&&(face>0||col<3||col>4))continue;
                int id=100+(face+1)*24+row*8+col;
                float noise=variation(id);
                float x=col-3.5f+noise*.26f;
                float across=Math.abs(x);
                float profile=across>3?.54f:across>2?.88f:across>1?.95f:.70f;
                float z=1.91f+profile*r[face<0?1:2];
                float slope=face<0?r[3]:(row==0?.20f:-.04f);
                // The collar fans toward the sternum; the back flows out over the shoulder blades.
                float sweep=x*(face<0?-.13f:.09f);
                float y=r[0]+noise*.78f;
                fur.lock(4+(id&3),x*BeastSilhouette.waistScale(y,BeastSilhouette.MUSCLE_BLEND),y,
                    face*z*BeastSilhouette.waistDepthScale(y,BeastSilhouette.MUSCLE_BLEND),
                    sweep+noise*.23f,1.74f+noise*.87f,face*(.32f+slope*profile),
                    0,0,face,1.17f+noise*.22f,.18f,id);
            }
        }
    }

    static void arm(BeastSoftFur fur,boolean right,boolean slim,boolean bracers,boolean forearmOnly) {
        int side=right?-1:1;
        int width=slim?3:4;
        for(int row=(forearmOnly?5:0);row<(bracers?3:ARM.length);row++) {
            float[] r=ARM[row];
            int base=(right?200:300)+row*12;
            for(int col=0;col<4;col++) {
                int id=base+col;
                float noise=variation(id);
                float z=(col-1.5f)*(1+r[3]*.4f)+noise*.20f;
                fur.lock(4+(id&3),side*(width-1.09f+r[1]),r[0]+noise*.64f,z,
                    side*(.38f+r[4]),1.67f+noise*.78f,.23f+noise*.3f,
                    side,0,0,1.25f+noise*.2f,.22f,id);
            }
            for(int face=-1;face<=1;face+=2) for(int col=0;col<width;col++) {
                int id=base+4+(face+1)*2+col;
                float noise=variation(id);
                float x=col-.5f+noise*.23f;
                x+=Math.max(0,x-.22f)*r[1]/(width-1.22f);
                fur.lock(4+(id&3),side*x,r[0]+noise*.72f,face*(1.91f+r[face<0?2:3]),
                    side*(.12f+noise*.31f),1.65f+noise*.77f,face*(.32f+r[4]*.8f),
                    0,0,face,1.21f+noise*.22f,.17f,id);
            }
        }
    }

    static void leg(BeastSoftFur fur,boolean right,boolean boots,boolean pants,boolean shinGuard,boolean coatTails,boolean longTrousers) {
        int side=right?-1:1;
        // No inner seam or overlap onto the shorts.
        for(int face=-1;face<=1;face++) for(int row=0;row<(boots?1:5);row++) for(int col=0;col<4;col++) {
            if((coatTails&&row==0)||(pants&&row<3)||(shinGuard&&row==2))continue;
            int id=(right?400:500)+(face+1)*20+row*4+col;
            float noise=variation(id);
            float along=col-1.5f+noise*.31f;
            float y=4.31f+row*1.47f+noise*.80f;
            // A equipped trouser leg covers the calf; only ankle fur should show past its hem.
            if((longTrousers&&y<9.1f)||(!fur.gray()&&y<4.1f))continue;
            float length=1.59f+noise*.63f;
            if(face==0)
                fur.lock(4+(id&3),side*(2*BeastSilhouette.legX(y)-.05f),y,along,side*.31f,length,.26f+noise*.25f,
                    side,0,0,1.13f,.18f,id);
            else
                fur.lock(4+(id&3),along,y,face*(BeastSilhouette.legZ(y,face)-.05f),side*.12f+noise*.32f,length,face*.27f,
                    0,0,face,1.12f,.14f,id);
        }
    }
}
