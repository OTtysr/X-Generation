package dev.xgeneration.feral;

/** Run with the project's test runtime classpath: dev.xgeneration.feral.ChamberEnergyChecks. */
public final class ChamberEnergyChecks {
    public static void main(String... args) {
        var dirty = new java.util.concurrent.atomic.AtomicInteger();
        var live = new java.util.concurrent.atomic.AtomicBoolean(true);
        var energy = new ChamberEnergy(16_000, 256, live::get, dirty::incrementAndGet);
        check(energy.canReceive() && !energy.canExtract(), "input-only capability");
        check(energy.receiveEnergy(1000,true)==256 && energy.getEnergyStored()==0 && dirty.get()==0,
            "simulate does not modify or dirty storage");
        check(energy.receiveEnergy(1000,false)==256 && energy.getEnergyStored()==256 && dirty.get()==1,
            "real transfer respects input limit and persists");
        check(energy.receiveEnergy(-200,false)==0 && energy.extractEnergy(256,false)==0
            && energy.getEnergyStored()==256, "capability cannot discharge");
        check(!energy.spend(257) && energy.getEnergyStored()==256, "shortage does not drain partially");
        check(energy.spend(50) && energy.getEnergyStored()==206 && dirty.get()==2, "one tick consumes and persists");
        energy.restore(999_999);
        check(energy.getEnergyStored()==16_000 && energy.receiveEnergy(1,false)==0, "restored values clamp to capacity");
        energy.restore(-99);
        check(energy.getEnergyStored()==0, "legacy or invalid stored energy starts empty");
        energy.restore(8_000);
        for(int i=0;i<160;i++) check(energy.spend(50), "fully charged cycle tick "+i);
        check(!energy.spend(50), "exactly one procedure drains 8,000 FE");
        live.set(false);
        check(energy.receiveEnergy(256,false)==0, "stale capability cannot fill an unloaded chamber");
        System.out.println("Chamber FE checks passed");
    }

    private static void check(boolean pass, String message) {
        if(!pass) throw new AssertionError(message);
    }
}
