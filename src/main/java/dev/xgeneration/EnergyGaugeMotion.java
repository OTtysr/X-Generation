package dev.xgeneration;

/** Render a straight transition between successive world-tick readings. */
public final class EnergyGaugeMotion {
    private static final double TICK_NS=50_000_000.0;
    private int target=-1;
    private float start;
    private long changedAt;
    public float sample(int latest,long time){
        if(target<0||Math.abs(target-latest)>LinearMachineEnergy.INPUT_PER_TICK*6){
            target=latest;start=latest;changedAt=time;
        }else if(latest!=target){
            start=displayed(time);target=latest;changedAt=time;
        }
        return displayed(time);
    }
    private float displayed(long time){
        float elapsed=(float)Math.max(0,Math.min(1,(time-changedAt)/TICK_NS));
        return start+(target-start)*elapsed;
    }
}