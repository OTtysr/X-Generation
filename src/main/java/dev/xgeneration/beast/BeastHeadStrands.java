package dev.xgeneration.beast;

/** Head-local pixels. Each row overlaps the next; roots stay fixed when the tips move. */
final class BeastHeadStrands {
    private BeastHeadStrands() {}

    static void render(BeastSoftFur fur,boolean openHeadgear) {
        int seed=701;
        for(int side=-1;side<=1;side+=2){
            if(!openHeadgear){
            for(int i=0;i<5;i++){
                float edge=i*.25f;
                float x=side*(.36f+i*.78f);
                fur.lock(seed&3,x,-6.18f-edge*.95f,-4.015f,
                    side*(.42f+edge*.45f),-2.42f+edge*.28f,.23f,
                    0,0,-1,1.18f,.39f,seed++);
                for(int row=0;row<5;row++){
                    float stagger=((seed*17)%13-6)*.026f;
                    float lift=.66f+edge*(.38f+row*.16f)+stagger;
                    fur.lock(seed&3,x+side*stagger,-8.015f,-3.92f+row*1.55f,
                        side*(.32f+edge*.97f),-lift,2.48f+stagger,
                        0,-1,0,1.27f,.58f,seed++);
                }
                // Hair at the back hugs the skull, falling towards the collar.
                for(int row=0;row<3;row++){
                    float z=4.015f+row*.011f;
                    float offset=((seed*19)%17-8)*.087f;
                    fur.lock(seed&3,x,-7.83f+row*2.22f+offset,z,
                        side*(edge-.4f)*.92f,3.05f+(seed%5)*.13f,.33f,
                        0,0,1,1.34f,.43f,seed++);
                }
            }
            for(int i=0;i<7;i++){
                float z=-3.65f+i*1.08f;
                fur.lock(seed&3,side*4.01f,-6.35f,z,
                    side*(.58f+i*.09f),-1.72f-i*.13f,1.74f,
                    side,0,0,1.44f,.43f,seed++);
                // Leave a window around the pointed ear.
                if(i>=4){
                    fur.lock(seed&3,side*4.02f,-6.42f,z,
                        side*.49f,3.42f,1.17f,side,0,0,1.42f,.36f,seed++);
                }
            }
            for(int i=0;i<4;i++){
                float z=-3.76f+i*.79f;
                fur.lock(seed&3,side*4.02f,-6.77f,z,
                    side*.38f,2.85f,.62f,side,0,0,1.1f,.29f,seed++);
                for(int row=0;row<2;row++){
                    fur.lock(seed&3,side*4.02f,-4.48f+row*1.96f,z,
                        side*(.43f+row*.41f),2.58f+(seed%3)*.16f,.77f,
                        side,0,0,1.17f,.4f,seed++);
                }
            }
            }
            // Cheek line frames the eyes without crossing the brows or fangs.
            for(int i=openHeadgear?1:0;i<3;i++){
                fur.lock(seed&3,side*(3.59f-.56f*i),-4.63f+1.31f*i,-4.02f,
                    side*(.61f+.28f*i),2.34f,-.12f,0,0,-1,1.08f,.32f,seed++);
            }
            for(int i=0;i<3;i++){
                fur.lock(seed&3,side*(.26f+.55f*i),-.71f,-4.71f,
                    side*(i*.19f-.09f),1.95f-i*.26f,.27f,
                    0,0,-1,.78f,.26f,seed++);
            }
        }
    }
}