package dev.xgeneration.feral;

import java.util.function.BooleanSupplier;
import net.minecraftforge.energy.EnergyStorage;

/** A persistent Forge Energy input with spending reserved for the chamber itself. */
final class ChamberEnergy extends EnergyStorage {
    private final BooleanSupplier liveServer;
    private final Runnable changed;

    ChamberEnergy(int capacity, int maximumInput, BooleanSupplier liveServer, Runnable changed) {
        super(capacity, maximumInput, 0);
        this.liveServer = liveServer;
        this.changed = changed;
    }

    @Override public int receiveEnergy(int maximum, boolean simulate) {
        if (maximum <= 0 || !liveServer.getAsBoolean()) return 0;
        int received = super.receiveEnergy(maximum, simulate);
        if (received > 0 && !simulate) changed.run();
        return received;
    }

    boolean spend(int amount) {
        if (amount <= 0 || amount > energy || !liveServer.getAsBoolean()) return false;
        energy -= amount;
        changed.run();
        return true;
    }

    void restore(int stored) { energy = Math.max(0, Math.min(capacity, stored)); }
}
