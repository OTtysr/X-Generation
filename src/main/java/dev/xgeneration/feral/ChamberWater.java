package dev.xgeneration.feral;

import dev.xgeneration.XGeneration;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;

public final class ChamberWater {
    static final int BUCKET = 1000;
    private static final TagKey<Item> REUSABLE =
        TagKey.create(Registries.ITEM, new ResourceLocation(XGeneration.ID, "implant_water_sources"));

    public record Transfer(int amount, ItemStack container) {}

    public static boolean acceptsContainer(ItemStack item, int needed) {
        if (needed <= 0 || item.isEmpty()) return false;
        if (item.is(Items.WATER_BUCKET)) return needed >= BUCKET;
        if (item.is(REUSABLE)) return true;
        var handler = FluidUtil.getFluidHandler(item.copyWithCount(1)).orElse(null);
        if (handler == null) return false;
        var water = handler.drain(request(needed), FluidAction.SIMULATE);
        return !water.isEmpty() && water.getFluid() == Fluids.WATER && water.getAmount() <= Math.min(BUCKET, needed);
    }

    public static Transfer drainContainer(ItemStack item, int needed) {
        if (item.isEmpty() || needed <= 0) return null;
        if (item.is(Items.WATER_BUCKET))
            return needed >= BUCKET ? new Transfer(BUCKET, new ItemStack(Items.BUCKET)) : null;
        if (item.is(REUSABLE)) return new Transfer(Math.min(BUCKET, needed), item);
        return drainCapability(item, needed);
    }

    static boolean accepts(ItemStack item, int needed) {
        if (needed <= 0 || item.isEmpty()) return false;
        if (item.is(Items.WATER_BUCKET) || item.is(REUSABLE)) return true;
        var handler = FluidUtil.getFluidHandler(item.copyWithCount(1)).orElse(null);
        return handler != null && !handler.drain(request(needed), FluidAction.SIMULATE).isEmpty();
    }

    static Transfer drain(ItemStack item, int needed) {
        if (item.isEmpty() || needed <= 0) return null;
        int amount = Math.min(BUCKET, needed);
        if (item.is(REUSABLE)) return new Transfer(amount, item);
        if (item.is(Items.WATER_BUCKET)) return new Transfer(amount, new ItemStack(Items.BUCKET));
        return drainCapability(item, needed);
    }

    private static Transfer drainCapability(ItemStack item, int needed) {
        int amount = Math.min(BUCKET, needed);
        var handler = FluidUtil.getFluidHandler(item.copyWithCount(1)).orElse(null);
        if (handler == null) return null;
        var simulated = handler.drain(request(needed), FluidAction.SIMULATE);
        if (simulated.isEmpty() || simulated.getFluid() != Fluids.WATER || simulated.getAmount() > amount) return null;
        var drained = handler.drain(new FluidStack(simulated, simulated.getAmount()), FluidAction.EXECUTE);
        return drained.isEmpty() || drained.getFluid() != Fluids.WATER || drained.getAmount() > amount
            ? null : new Transfer(drained.getAmount(), handler.getContainer());
    }

    private static FluidStack request(int needed) { return new FluidStack(Fluids.WATER, Math.min(BUCKET, needed)); }
}
