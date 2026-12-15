package dev.xgeneration;

import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import net.minecraftforge.energy.EnergyStorage;

/** Input-only FE storage. Multiple connections share one input budget per world tick. */
public final class LinearMachineEnergy extends EnergyStorage {
    public static final int INPUT_PER_TICK=120, ACTION_DRAW_PER_TICK=80;
    private final BooleanSupplier accepting;
    private final LongSupplier clock;
    private final Runnable changed;
    private long lastInput=Long.MIN_VALUE;
    private int receivedThisTick, reserved;

    public LinearMachineEnergy(int capacity,BooleanSupplier accepting,LongSupplier clock,Runnable changed){
        super(capacity,INPUT_PER_TICK,0);
        this.accepting=accepting;
        this.clock=clock;
        this.changed=changed;
    }
    @Override public int receiveEnergy(int requested,boolean simulate){
        if(requested<=0||!accepting.getAsBoolean())return 0;
        long now=clock.getAsLong();
        int used=now==lastInput?receivedThisTick:0;
        int received=Math.min(requested,Math.min(maxReceive-used,capacity-energy));
        if(received>0&&!simulate){
            lastInput=now;receivedThisTick=used+received;
            energy+=received;changed.run();
        }
        return received;
    }
    public int available(){return energy-reserved;}
    public int reserved(){return reserved;}
    public boolean reserve(int amount){
        if(amount<=0||amount>available()||!accepting.getAsBoolean())return false;
        reserved+=amount;
        changed.run();
        return true;
    }
    /** Gradually settle prepaid actions; this must run only once per machine tick. */
    public void settle(){
        if(reserved==0)return;
        int used=Math.min(reserved,ACTION_DRAW_PER_TICK);
        energy-=used;reserved-=used;
        changed.run();
    }
    /** Ongoing jobs already consume in fixed per-tick increments. */
    public boolean spendTick(int amount){
        if(amount<=0||amount>available()||!accepting.getAsBoolean())return false;
        energy-=amount;changed.run();
        return true;
    }
    public void restore(int stored,int pending){
        energy=Math.max(0,Math.min(capacity,stored));
        reserved=Math.max(0,Math.min(energy,pending));
    }
}