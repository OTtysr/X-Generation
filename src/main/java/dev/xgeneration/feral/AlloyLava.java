package dev.xgeneration.feral;

import net.minecraft.tags.FluidTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;

/** Lava-only container adapter; the furnace owns the real volume and pour timer. */
final class AlloyLava {
    private AlloyLava(){}

    record Transfer(int amount,ItemStack container){}

    static boolean isLava(FluidStack stack){
        return stack!=null && !stack.isEmpty() && stack.getFluid().is(FluidTags.LAVA);
    }

    static boolean isVolcanite(ItemStack stack){
        return stack!=null && !stack.isEmpty()
            && AlloyFurnace.VOLCANITE.equals(net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.getItem()));
    }

    static boolean acceptsContainer(ItemStack stack){
        if(stack.isEmpty()) return false;
        if(stack.is(Items.LAVA_BUCKET) || isVolcanite(stack)) return true;
        var handler=FluidUtil.getFluidHandler(stack.copyWithCount(1)).orElse(null);
        return handler!=null && !simulate(handler,AlloyFurnace.LAVA_BUCKET_MB).isEmpty();
    }

    static Transfer drainContainer(ItemStack stack,int room){
        if(stack.isEmpty() || room<=0) return null;
        // 熔岩护符放入燃料槽后保留物品，持续向熔炉补充岩浆。
        if(isVolcanite(stack)) return new Transfer(Math.min(AlloyFurnace.LAVA_BUCKET_MB,room),stack);
        // Preserve vanilla's legacy full bucket and empty bucket return, even on a top-up.
        if(stack.is(Items.LAVA_BUCKET)) return new Transfer(AlloyFurnace.LAVA_BUCKET_MB,new ItemStack(Items.BUCKET));
        int limit=Math.min(AlloyFurnace.LAVA_BUCKET_MB,room);
        var handler=FluidUtil.getFluidHandler(stack.copyWithCount(1)).orElse(null);
        if(handler==null) return null;
        FluidStack quote=simulate(handler,limit);
        if(quote.isEmpty()) return null;
        FluidStack paid=handler.drain(quote.copy(),FluidAction.EXECUTE);
        if(!validDrain(paid,quote) || paid.getAmount()!=quote.getAmount()) return null;
        ItemStack container=handler.getContainer();
        return container!=null && container.getCount()<=1 ? new Transfer(paid.getAmount(),container) : null;
    }

    private static FluidStack simulate(IFluidHandlerItem handler,int limit){
        FluidStack request=new FluidStack(Fluids.LAVA,limit);
        FluidStack drained=handler.drain(request,FluidAction.SIMULATE);
        if(validDrain(drained,request)) return drained;
        // Other mods can intentionally register lava-like fluids under the lava tag.
        for(int tank=0,tanks=Math.min(16,handler.getTanks());tank<tanks;tank++){
            FluidStack offered=handler.getFluidInTank(tank);
            if(!isLava(offered)) continue;
            request=new FluidStack(offered,limit);
            drained=handler.drain(request,FluidAction.SIMULATE);
            if(validDrain(drained,request)) return drained;
        }
        return FluidStack.EMPTY;
    }

    private static boolean validDrain(FluidStack actual,FluidStack requested){
        return isLava(actual) && actual.isFluidEqual(requested) && actual.getAmount()<=requested.getAmount();
    }
}
