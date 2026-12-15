package dev.xgeneration.colossus;

/** Alternating stance and swing phases for a rigid Minecraft leg. */
public final class ColossusChargeGait {
    private static final float CYCLE_TICKS=5.6f, STANCE=.60f;
    private static final float FRONT=-.47f, BACK=.40f;
    public record Step(float pitch,float lift) {}

    private ColossusChargeGait() {}

    public static Step step(float ticks,boolean supportFirst){
        float phase=Math.max(0,ticks)/CYCLE_TICKS+(supportFirst?.04f:.54f);
        phase-=(float)Math.floor(phase);
        if(phase<STANCE){
            float t=phase/STANCE;
            return new Step(FRONT+(BACK-FRONT)*t,0);
        }
        float t=(phase-STANCE)/(1-STANCE);
        float swing=t*t*(3-2*t);
        return new Step(BACK+(FRONT-BACK)*swing,.94f*(float)Math.sin(Math.PI*t));
    }
}
